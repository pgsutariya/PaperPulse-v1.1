package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class BfvgTrapConfig(
    /** Manual: the resistance alignment and trap are read on the 1-minute chart. */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M1,
        Timeframe.M3,
        Timeframe.M5
    ),
    val swingLeftBars: Int = 2,
    val swingRightBars: Int = 2,
    /** Two peaks count as "an exact straight line" within this multiple of the average range. */
    val alignmentAtrTolerance: Double = 0.22,
    /** How far back the breakout may sit and still be a live trap. */
    val maxBarsSinceBreakout: Int = 25,
    val stopBufferAtrMultiple: Double = 0.18
)

/**
 * **Breakout Fair Value Gap (BFVG) 2-Point Resistance Trap** — manual §4.2.
 *
 * A trap-reversal model rather than a breakout model. Retail is trained to buy a breakout through
 * horizontal resistance that leaves a Fair Value Gap; the manual trades the failure of exactly that
 * expectation.
 *
 * Checklist:
 *  1. **Resistance alignment** — two distinct peaks aligned horizontally in an effectively straight
 *     line (mirrored for support).
 *  2. **Displacement & gap mapping** — an aggressive Marubozu breaks the line and leaves an
 *     imbalance between the wicks of Candle 1 and Candle 3 of the breakout sequence. "If the gap is
 *     exceedingly small, map the full body of the breakout candle."
 *  3. **Trap identification** — *"Do not buy inside the FVG."* The setup triggers **only** when
 *     price later breaches back down through the FVG box, trapping the breakout buyers.
 *
 * Targets are the manual's hierarchy: T1 the intermediate Break of Structure, T2 the swing extreme
 * where the original selling began, which is what produces the quoted 1:6 to 1:8+ profiles.
 */
class BfvgTrapDetector(
    private val config: BfvgTrapConfig = BfvgTrapConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.BFVG_TRAP
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    /** A mapped breakout imbalance that retail is positioned inside. */
    private data class BreakoutGap(
        /** Side of the *trap* trade, i.e. against the breakout. */
        val side: TradeSide,
        val gapHigh: Double,
        val gapLow: Double,
        val breakoutIndex: Int,
        val linePrice: Double,
        val originSwingPrice: Double
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 20) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val gap = findBreakoutGap(candles, avgRange, lastIdx) ?: return PatternDetectionResult()

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.BFVG_TRAP,
            side = gap.side,
            high = gap.gapHigh,
            low = gap.gapLow,
            startTimeMillis = candles[gap.breakoutIndex].timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = if (gap.side == TradeSide.SHORT) "Failed breakout FVG (bull trap)" else "Failed breakdown FVG (bear trap)"
        )

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = listOf(zone))
        }

        val isShortTrap = gap.side == TradeSide.SHORT
        // The trap fires when the body breaches clean through the gap against the breakout.
        val breached = if (isShortTrap) {
            InstitutionalCandleFilters.bodyLow(last) < gap.gapLow && last.close < gap.gapLow
        } else {
            InstitutionalCandleFilters.bodyHigh(last) > gap.gapHigh && last.close > gap.gapHigh
        }
        if (!breached) return PatternDetectionResult(zones = listOf(zone))

        val buffer = avgRange * config.stopBufferAtrMultiple
        val entry = last.close
        // Tight stop above/below the failed gap: retail's breakout extreme is now the invalidation.
        val stop = if (isShortTrap) gap.gapHigh + buffer else gap.gapLow - buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult(zones = listOf(zone))

        // T1: the intermediate BOS level, approximated by the nearest opposing swing in range.
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        val bos = if (isShortTrap) {
            swings.filter { it.type == SwingType.LOW && it.price < entry }.maxByOrNull { it.price }?.price
        } else {
            swings.filter { it.type == SwingType.HIGH && it.price > entry }.minByOrNull { it.price }?.price
        }
        val target1 = bos ?: ManualSetupSupport.rrTarget(entry, risk, 3.0, !isShortTrap)
        // T2 (terminal): the swing extreme where the original move began.
        val target2 = gap.originSwingPrice

        val metrics = CandleQuality.analyze(last, avgRange)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.BFVG_TRAP,
            side = gap.side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(66, metrics, abs(target1 - entry) / risk),
            zone = zone,
            reasons = listOf(
                "Two aligned ${if (isShortTrap) "resistance" else "support"} points at " +
                    "${ManualSetupSupport.fmt(gap.linePrice)} were broken by a displacement Marubozu " +
                    "leaving an FVG at ${ManualSetupSupport.fmt(gap.gapLow)}-${ManualSetupSupport.fmt(gap.gapHigh)}",
                "The breakout has now failed: price breached back through the gap, trapping " +
                    "${if (isShortTrap) "breakout buyers" else "breakdown sellers"}",
                "Entry ${ManualSetupSupport.fmt(entry)} • tight SL beyond the failed gap " +
                    "${ManualSetupSupport.fmt(stop)} • T1 ${ManualSetupSupport.fmt(target1)} (BOS) • " +
                    "T2 ${ManualSetupSupport.fmt(target2)} (origin swing)"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }

    /**
     * Locates the most recent two-point line break whose displacement candle left an imbalance that
     * price has not yet resolved.
     */
    private fun findBreakoutGap(
        candles: List<Candle>,
        avgRange: Double,
        lastIdx: Int
    ): BreakoutGap? {
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        if (swings.size < 2) return null
        val tolerance = avgRange * config.alignmentAtrTolerance
        val earliest = (lastIdx - config.maxBarsSinceBreakout).coerceAtLeast(3)

        // Upside trap: two aligned highs broken upward.
        val highs = swings.filter { it.type == SwingType.HIGH }
        for (i in highs.indices.reversed()) {
            for (j in (i - 1) downTo 0) {
                val a = highs[i]
                val b = highs[j]
                if (abs(a.price - b.price) > tolerance) continue
                val linePrice = maxOf(a.price, b.price)
                val gap = gapAfterLineBreak(
                    candles = candles,
                    fromIndex = maxOf(a.index + 1, earliest),
                    lastIdx = lastIdx,
                    linePrice = linePrice,
                    upward = true,
                    avgRange = avgRange
                ) ?: continue
                val origin = swings
                    .filter { it.type == SwingType.LOW && it.index < gap.first }
                    .minByOrNull { it.price }?.price ?: continue
                return BreakoutGap(
                    side = TradeSide.SHORT,
                    gapHigh = gap.third,
                    gapLow = gap.second,
                    breakoutIndex = gap.first,
                    linePrice = linePrice,
                    originSwingPrice = origin
                )
            }
        }

        // Downside trap: two aligned lows broken downward.
        val lows = swings.filter { it.type == SwingType.LOW }
        for (i in lows.indices.reversed()) {
            for (j in (i - 1) downTo 0) {
                val a = lows[i]
                val b = lows[j]
                if (abs(a.price - b.price) > tolerance) continue
                val linePrice = minOf(a.price, b.price)
                val gap = gapAfterLineBreak(
                    candles = candles,
                    fromIndex = maxOf(a.index + 1, earliest),
                    lastIdx = lastIdx,
                    linePrice = linePrice,
                    upward = false,
                    avgRange = avgRange
                ) ?: continue
                val origin = swings
                    .filter { it.type == SwingType.HIGH && it.index < gap.first }
                    .maxByOrNull { it.price }?.price ?: continue
                return BreakoutGap(
                    side = TradeSide.LONG,
                    gapHigh = gap.third,
                    gapLow = gap.second,
                    breakoutIndex = gap.first,
                    linePrice = linePrice,
                    originSwingPrice = origin
                )
            }
        }
        return null
    }

    /**
     * Finds a displacement candle after [fromIndex] that closes beyond [linePrice] and returns
     * `(breakoutIndex, gapLow, gapHigh)`.
     *
     * The gap is the three-candle wick imbalance; when that is negligible the manual says to map the
     * full body of the breakout candle instead.
     */
    private fun gapAfterLineBreak(
        candles: List<Candle>,
        fromIndex: Int,
        lastIdx: Int,
        linePrice: Double,
        upward: Boolean,
        avgRange: Double
    ): Triple<Int, Double, Double>? {
        for (i in fromIndex..(lastIdx - 1)) {
            val c = candles[i]
            val closedBeyond = if (upward) c.close > linePrice else c.close < linePrice
            if (!closedBeyond) continue
            if (!InstitutionalCandleFilters.qualifiesAsDisplacement(c, avgRange)) continue

            val prev = candles.getOrNull(i - 1) ?: continue
            val next = candles.getOrNull(i + 1) ?: continue
            val (rawLow, rawHigh) = if (upward) {
                prev.high to next.low
            } else {
                next.high to prev.low
            }
            val wickGap = rawHigh - rawLow
            return if (wickGap > avgRange * 0.08) {
                Triple(i, minOf(rawLow, rawHigh), maxOf(rawLow, rawHigh))
            } else {
                // Negligible imbalance: fall back to the breakout candle's body.
                Triple(
                    i,
                    InstitutionalCandleFilters.bodyLow(c),
                    InstitutionalCandleFilters.bodyHigh(c)
                )
            }
        }
        return null
    }
}
