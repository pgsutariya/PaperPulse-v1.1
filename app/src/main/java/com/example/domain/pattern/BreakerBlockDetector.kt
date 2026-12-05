package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe

data class BreakerBlockConfig(
    /** Manual: "5-Minute, 15-Minute, 1-Hour". */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1
    ),
    val swingLeftBars: Int = 2,
    val swingRightBars: Int = 2,
    /** How far back a block may sit and still be live. */
    val maxBarsSinceBlock: Int = 60,
    /** Stop buffer beyond the block boundary, as a multiple of the recent average range. */
    val stopBufferAtrMultiple: Double = 0.15,
    /** Manual: "1:3 to 1:6+ RR". Fallback ladder when no opposing liquidity pool is in range. */
    val fallbackRrT1: Double = 3.0,
    val fallbackRrT2: Double = 6.0
)

/**
 * **Breaker Block Confirmation Model** — manual §4.1.
 *
 * Complements [BlockDetector], which trades an order block that still *holds*. This detector trades
 * the inversion the manual describes: "when an established order block fails to hold price and is
 * completely violated by market displacement, institutional flow does not discard the level; it
 * inverts into a Breaker Block. Former demand converts into institutional supply; former supply
 * converts into institutional demand."
 *
 * Mapping follows the manual's widened block definition — the zone spans the displacement range
 * from the Green candle High to the Red candle Low of the turning formation (or the mirror), rather
 * than the single last opposite candle of textbook SMC.
 *
 * The confirmation rule is strict and non-negotiable: *"Never set blind limit orders inside an Order
 * Block or Breaker Block. Wait for price to retrace back into the block and print an authoritative
 * candlestick confirmation pattern: Inverse Bullish Engulfing, Hammer, or Morning Star for bullish
 * setups; Inverse Bearish Engulfing, Shooting Star, or Evening Star for bearish setups."*
 */
class BreakerBlockDetector(
    private val config: BreakerBlockConfig = BreakerBlockConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.BREAKER_BLOCK
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    /** An order block that has since been violated, so its polarity has flipped. */
    private data class InvertedBlock(
        /** Side of the *new* trade, i.e. the inverted polarity. */
        val side: TradeSide,
        val high: Double,
        val low: Double,
        val originIndex: Int,
        val violationIndex: Int
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 20) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(kotlin.math.abs(last.close) * 0.0005)

        val blocks = mapInvertedBlocks(candles, avgRange, lastIdx)
        if (blocks.isEmpty()) return PatternDetectionResult()

        val zones = blocks.map { block ->
            ManualSetupSupport.zone(
                context = context,
                type = PatternType.BREAKER_BLOCK,
                side = block.side,
                high = block.high,
                low = block.low,
                startTimeMillis = candles[block.originIndex].timestamp.toEpochMilli(),
                endTimeMillis = last.timestamp.toEpochMilli(),
                label = if (block.side == TradeSide.LONG) {
                    "Breaker Block (supply -> demand)"
                } else {
                    "Breaker Block (demand -> supply)"
                }
            )
        }

        // Newest inverted block wins; it holds the freshest institutional interest.
        val block = blocks.maxByOrNull { it.violationIndex }
            ?: return PatternDetectionResult(zones = zones)

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = zones)
        }

        // Price must be retracing into the block on this bar.
        val tapped = last.low <= block.high && last.high >= block.low
        if (!tapped) return PatternDetectionResult(zones = zones)

        val isLong = block.side == TradeSide.LONG
        val confirmed = if (isLong) {
            InstitutionalCandleFilters.hasBullishConfirmation(candles, lastIdx)
        } else {
            InstitutionalCandleFilters.hasBearishConfirmation(candles, lastIdx)
        }
        if (!confirmed) return PatternDetectionResult(zones = zones)

        val buffer = avgRange * config.stopBufferAtrMultiple
        val entry = last.close
        // Behind the extreme boundary of the block, or the confirmation wick, whichever is further.
        val stop = if (isLong) {
            minOf(block.low, last.low) - buffer
        } else {
            maxOf(block.high, last.high) + buffer
        }
        val risk = kotlin.math.abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult(zones = zones)

        // Manual: target the nearest structural BOS or opposing liquidity pool.
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        val pool = if (isLong) {
            swings.filter { it.type == SwingType.HIGH && it.price > entry }.minByOrNull { it.price }?.price
        } else {
            swings.filter { it.type == SwingType.LOW && it.price < entry }.maxByOrNull { it.price }?.price
        }
        val target1 = pool ?: ManualSetupSupport.rrTarget(entry, risk, config.fallbackRrT1, isLong)
        val target2 = ManualSetupSupport.rrTarget(entry, risk, config.fallbackRrT2, isLong)

        val metrics = CandleQuality.analyze(last, avgRange)
        val zone = zones.last()
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.BREAKER_BLOCK,
            side = block.side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(64, metrics, kotlin.math.abs(target1 - entry) / risk),
            zone = zone,
            isSecondEntry = true,
            reasons = listOf(
                "Order block ${ManualSetupSupport.fmt(block.low)}-${ManualSetupSupport.fmt(block.high)} was " +
                    "violated by a body close and has inverted into a Breaker Block " +
                    "(${if (isLong) "former supply, now demand" else "former demand, now supply"})",
                "Retrace into the block confirmed by " +
                    "${if (isLong) "Hammer / Bullish Engulfing / Morning Star" else "Shooting Star / Bearish Engulfing / Evening Star"} " +
                    "— never a blind limit order",
                "Entry on the confirmation close ${ManualSetupSupport.fmt(entry)} • SL behind the block " +
                    "boundary ${ManualSetupSupport.fmt(stop)} • T1 ${ManualSetupSupport.fmt(target1)} " +
                    "(${if (pool != null) "opposing liquidity pool" else "1:3 fallback"})"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = zones)
    }

    /**
     * Maps displacement order blocks at confirmed swing turns, then keeps only those a later body
     * close has driven clean through — those are the inverted Breaker Blocks.
     */
    private fun mapInvertedBlocks(
        candles: List<Candle>,
        avgRange: Double,
        lastIdx: Int
    ): List<InvertedBlock> {
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        if (swings.isEmpty()) return emptyList()
        val earliest = (lastIdx - config.maxBarsSinceBlock).coerceAtLeast(1)
        val out = mutableListOf<InvertedBlock>()

        for (swing in swings) {
            if (swing.index < earliest || swing.index >= lastIdx - 1) continue
            val pivot = candles[swing.index]
            val next = candles.getOrNull(swing.index + 1) ?: continue

            // The break away from the swing must be genuine displacement.
            if (!InstitutionalCandleFilters.qualifiesAsDisplacement(next, avgRange)) continue

            // Widened block definition: Green candle High to Red candle Low across the turn.
            val high = maxOf(pivot.high, next.high)
            val low = minOf(pivot.low, next.low)
            if (high - low <= 0.0) continue

            // Original polarity: a swing low is demand, a swing high is supply.
            val originalWasDemand = swing.type == SwingType.LOW

            var violationIndex: Int? = null
            for (i in (swing.index + 2)..lastIdx) {
                val c = candles[i]
                val brokeThrough = if (originalWasDemand) {
                    InstitutionalCandleFilters.bodyHigh(c) < low
                } else {
                    InstitutionalCandleFilters.bodyLow(c) > high
                }
                if (brokeThrough) { violationIndex = i; break }
            }
            val violated = violationIndex ?: continue
            if (violated >= lastIdx) continue

            out += InvertedBlock(
                // Polarity inverts: violated demand becomes supply (short), violated supply becomes demand.
                side = if (originalWasDemand) TradeSide.SHORT else TradeSide.LONG,
                high = high,
                low = low,
                originIndex = swing.index,
                violationIndex = violated
            )
        }
        return out
    }
}
