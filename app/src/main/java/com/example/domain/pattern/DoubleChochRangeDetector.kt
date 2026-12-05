package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class DoubleChochRangeConfig(
    /** Manual: "Timeframe Synchronization: Set chart to the 30-minute timeframe." */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1
    ),
    val swingLeftBars: Int = 2,
    val swingRightBars: Int = 2,
    /** The two CHoCH turns must be in "close temporal proximity". */
    val maxBarsBetweenChoch: Int = 30,
    val minBarsBetweenChoch: Int = 2,
    /** The measured accumulation height must be material. */
    val minRangeAtrMultiple: Double = 0.60,
    /** How close price must come to the projected boundary to count as a touch. */
    val boundaryAtrTolerance: Double = 0.40,
    val stopBufferAtrMultiple: Double = 0.18
)

/**
 * **Double CHoCH Date & Price Range Setup** — manual §5.5.
 *
 * Two Change of Character turns in close succession mean institutions are running a two-stage
 * accumulation or distribution cycle. The manual quantifies that cycle geometrically with the Date
 * and Price Range tool and projects its exhaustion point:
 *
 *  1. anchor the tool from the lowest point of **CHoCH Low 1** to the lowest point of
 *     **CHoCH Low 2**;
 *  2. lift that exact rectangular measurement and anchor its **bottom boundary to the peak of the
 *     subsequent Break of Structure (BOS) High**;
 *  3. the **top boundary of the projected box is the institutional exhaustion and reversal zone**.
 *
 * Entry is an exhaustion confirmation candle (Shooting Star, Evening Star or Bearish Engulfing)
 * touching that boundary, the stop sits just outside it, and the take-profit is the 50% Fibonacci
 * equilibrium of the originating structure. The bearish-accumulation mirror is also detected, where
 * two CHoCH highs project a floor beneath a BOS low and the exhaustion entry is long.
 */
class DoubleChochRangeDetector(
    private val config: DoubleChochRangeConfig = DoubleChochRangeConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.DOUBLE_CHOCH
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    private data class ProjectedRange(
        /** Side of the exhaustion trade taken at the projected boundary. */
        val side: TradeSide,
        /** The far boundary of the projected box: the exhaustion line. */
        val boundary: Double,
        val boxHigh: Double,
        val boxLow: Double,
        val measuredHeight: Double,
        val bosIndex: Int,
        /** 50% equilibrium of the originating structure — the take-profit. */
        val equilibrium: Double
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 25) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val projection = findProjection(candles, avgRange, lastIdx) ?: return PatternDetectionResult()
        val isLong = projection.side == TradeSide.LONG

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.DOUBLE_CHOCH,
            side = projection.side,
            high = projection.boxHigh,
            low = projection.boxLow,
            startTimeMillis = candles[projection.bosIndex].timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = "Double CHoCH projected exhaustion box"
        )

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = listOf(zone))
        }

        // Price must expand into the projected boundary on this bar.
        val tolerance = avgRange * config.boundaryAtrTolerance
        val touched = if (isLong) {
            last.low <= projection.boundary + tolerance
        } else {
            last.high >= projection.boundary - tolerance
        }
        if (!touched) return PatternDetectionResult(zones = listOf(zone))

        val confirmed = if (isLong) {
            InstitutionalCandleFilters.hasBullishConfirmation(candles, lastIdx)
        } else {
            InstitutionalCandleFilters.hasBearishConfirmation(candles, lastIdx)
        }
        if (!confirmed) return PatternDetectionResult(zones = listOf(zone))

        val buffer = avgRange * config.stopBufferAtrMultiple
        val entry = last.close
        // Just outside the projected box boundary.
        val stop = if (isLong) {
            minOf(projection.boundary, last.low) - buffer
        } else {
            maxOf(projection.boundary, last.high) + buffer
        }
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult(zones = listOf(zone))

        val target1 = projection.equilibrium
        val target2 = ManualSetupSupport.rrTarget(entry, risk, 3.0, isLong)

        val metrics = CandleQuality.analyze(last, avgRange)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.DOUBLE_CHOCH,
            side = projection.side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(61, metrics, abs(target1 - entry) / risk),
            zone = zone,
            reasons = listOf(
                "Two CHoCH turns measured ${ManualSetupSupport.fmt(projection.measuredHeight)} of " +
                    "accumulation; the box lifted onto the BOS extreme projects exhaustion at " +
                    "${ManualSetupSupport.fmt(projection.boundary)}",
                "Price expanded into the projected boundary and printed an exhaustion " +
                    "${if (isLong) "Hammer / Morning Star / Bullish Engulfing" else "Shooting Star / Evening Star / Bearish Engulfing"}",
                "Entry ${ManualSetupSupport.fmt(entry)} • SL just outside the box " +
                    "${ManualSetupSupport.fmt(stop)} • TP at the 50% equilibrium " +
                    "${ManualSetupSupport.fmt(target1)}"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }

    private fun findProjection(candles: List<Candle>, avgRange: Double, lastIdx: Int): ProjectedRange? {
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        if (swings.size < 3) return null
        val minHeight = avgRange * config.minRangeAtrMultiple

        val lows = swings.filter { it.type == SwingType.LOW }
        val highs = swings.filter { it.type == SwingType.HIGH }

        // Distribution cycle: two CHoCH lows, box lifted onto the BOS high, short the ceiling.
        for (i in lows.indices.reversed()) {
            for (j in (i - 1) downTo 0) {
                val low2 = lows[i]
                val low1 = lows[j]
                val spacing = low2.index - low1.index
                if (spacing < config.minBarsBetweenChoch || spacing > config.maxBarsBetweenChoch) continue
                val height = abs(low2.price - low1.price)
                if (height < minHeight) continue

                val bos = highs.filter { it.index > low2.index }.maxByOrNull { it.price } ?: continue
                val boundary = bos.price + height
                // The ceiling must still be ahead of price, not already blown through.
                if (((bos.index + 1) until lastIdx).any { candles[it].high > boundary }) continue

                val structureLow = minOf(low1.price, low2.price)
                return ProjectedRange(
                    side = TradeSide.SHORT,
                    boundary = boundary,
                    boxHigh = boundary,
                    boxLow = bos.price,
                    measuredHeight = height,
                    bosIndex = bos.index,
                    equilibrium = (boundary + structureLow) / 2.0
                )
            }
        }

        // Accumulation cycle mirror: two CHoCH highs, box dropped under the BOS low, buy the floor.
        for (i in highs.indices.reversed()) {
            for (j in (i - 1) downTo 0) {
                val high2 = highs[i]
                val high1 = highs[j]
                val spacing = high2.index - high1.index
                if (spacing < config.minBarsBetweenChoch || spacing > config.maxBarsBetweenChoch) continue
                val height = abs(high2.price - high1.price)
                if (height < minHeight) continue

                val bos = lows.filter { it.index > high2.index }.minByOrNull { it.price } ?: continue
                val boundary = bos.price - height
                if (boundary <= 0.0) continue
                if (((bos.index + 1) until lastIdx).any { candles[it].low < boundary }) continue

                val structureHigh = maxOf(high1.price, high2.price)
                return ProjectedRange(
                    side = TradeSide.LONG,
                    boundary = boundary,
                    boxHigh = bos.price,
                    boxLow = boundary,
                    measuredHeight = height,
                    bosIndex = bos.index,
                    equilibrium = (boundary + structureHigh) / 2.0
                )
            }
        }
        return null
    }
}
