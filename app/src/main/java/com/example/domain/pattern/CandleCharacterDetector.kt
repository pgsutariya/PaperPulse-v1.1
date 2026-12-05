package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class CandleCharacterConfig(
    /** Manual: "1-Minute, 5-Minute". */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M1,
        Timeframe.M3,
        Timeframe.M5,
        Timeframe.M15
    ),
    /** How far back to hunt for the historical character candle. */
    val historyLookback: Int = 120,
    /** The historical impulse must be at least this multiple of the average range to be "explosive". */
    val minImpulseAtrMultiple: Double = 2.5,
    /** Anatomical match tolerance on body and wick ratios. */
    val ratioTolerance: Double = 0.12,
    /** The repeat must not form inside chop: require this much recent directional travel. */
    val minTrendTravelAtrMultiple: Double = 1.2,
    val stopBufferAtrMultiple: Double = 0.12
)

/**
 * **Candle Character (CC) / Single Repeating Candlestick Strategy** — manual §3.4.
 *
 * Institutional execution algorithms leave repeatable footprints. When one specific candle
 * previously initiated an aggressive, unbroken impulse leg *without having its high or low
 * violated*, the manual says that candle is endowed with "positive character" or "negative
 * character". When that exact geometry prints again in an aligned trend, the same execution logic is
 * being deployed.
 *
 * Detection:
 *  1. **Historical baseline scan** — find a clean explosive impulse leg and the single candle that
 *     initiated it, recording its body-to-wick proportions.
 *  2. Verify that throughout that entire impulse wave, the initiating candle's high or low was never
 *     breached.
 *  3. **Character recognition** — the current candle reproduces that anatomy, in alignment with the
 *     prevailing trend.
 *
 * Invalidations enforced: formation inside a tight choppy band, and the opposite wick being broken
 * during formation. The take-profit is the exact vertical distance of the original impulse leg,
 * projected from the repeat candle's close.
 */
class CandleCharacterDetector(
    private val config: CandleCharacterConfig = CandleCharacterConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.CANDLE_CHARACTER
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    /** The anatomy and outcome of a candle that previously launched an unbroken impulse. */
    private data class Character(
        val side: TradeSide,
        val index: Int,
        val bodyRatio: Double,
        val upperWickRatio: Double,
        val lowerWickRatio: Double,
        val impulseDistance: Double
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 25) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        // Invalidation: never trade the repeat inside a tight, choppy consolidation band.
        val recent = candles.subList((lastIdx - 10).coerceAtLeast(0), lastIdx + 1)
        val travel = recent.maxOf { it.high } - recent.minOf { it.low }
        if (travel < avgRange * config.minTrendTravelAtrMultiple) return PatternDetectionResult()

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) return PatternDetectionResult()

        val lastMetrics = CandleQuality.analyze(last, avgRange)
        if (lastMetrics.range <= 0.0) return PatternDetectionResult()
        val isLong = InstitutionalCandleFilters.isBullish(last)
        val side = if (isLong) TradeSide.LONG else TradeSide.SHORT
        if (!TrendFilter.isAligned(candles, side, allowNeutral = true)) return PatternDetectionResult()

        val character = findMatchingCharacter(candles, avgRange, lastIdx, side, lastMetrics)
            ?: return PatternDetectionResult()

        val buffer = avgRange * config.stopBufferAtrMultiple
        val entry = last.close
        // Tucked tightly behind the single candle's own extreme.
        val stop = if (isLong) last.low - buffer else last.high + buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult()

        // The historical impulse distance projected forward from this close.
        val target1 = if (isLong) entry + character.impulseDistance else entry - character.impulseDistance
        val target2 = if (isLong) {
            entry + character.impulseDistance * 1.5
        } else {
            entry - character.impulseDistance * 1.5
        }

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.CANDLE_CHARACTER,
            side = side,
            high = last.high,
            low = last.low,
            startTimeMillis = last.timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = if (isLong) "Positive character candle" else "Negative character candle"
        )

        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.CANDLE_CHARACTER,
            side = side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(60, lastMetrics, abs(target1 - entry) / risk),
            zone = zone,
            reasons = listOf(
                "This candle reproduces the anatomy of the bar ${lastIdx - character.index} bars back " +
                    "that launched an unbroken ${ManualSetupSupport.fmt(character.impulseDistance)} impulse " +
                    "(body ${String.format(java.util.Locale.US, "%.2f", character.bodyRatio)}, " +
                    "wicks ${String.format(java.util.Locale.US, "%.2f", character.upperWickRatio)}/" +
                    "${String.format(java.util.Locale.US, "%.2f", character.lowerWickRatio)})",
                "That initiating candle's ${if (isLong) "low" else "high"} was never breached during the " +
                    "original wave, and this repeat prints in an aligned trend outside consolidation",
                "Entry at the close ${ManualSetupSupport.fmt(entry)} • SL behind the candle extreme " +
                    "${ManualSetupSupport.fmt(stop)} • TP = the measured historical leg " +
                    "${ManualSetupSupport.fmt(target1)}"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }

    /**
     * Finds a historical candle of the same direction and anatomy that launched an impulse whose
     * entire run left the initiating candle's protective extreme intact.
     */
    private fun findMatchingCharacter(
        candles: List<Candle>,
        avgRange: Double,
        lastIdx: Int,
        side: TradeSide,
        target: CandleMetrics
    ): Character? {
        val isLong = side == TradeSide.LONG
        val minImpulse = avgRange * config.minImpulseAtrMultiple
        val earliest = (lastIdx - config.historyLookback).coerceAtLeast(1)
        var best: Character? = null

        for (i in (lastIdx - 3) downTo earliest) {
            val c = candles[i]
            val directionMatches = if (isLong) {
                InstitutionalCandleFilters.isBullish(c)
            } else {
                InstitutionalCandleFilters.isBearish(c)
            }
            if (!directionMatches) continue

            val m = CandleQuality.analyze(c, avgRange)
            if (m.range <= 0.0) continue
            if (abs(m.bodyRatio - target.bodyRatio) > config.ratioTolerance) continue
            if (abs(m.upperWickRatio - target.upperWickRatio) > config.ratioTolerance) continue
            if (abs(m.lowerWickRatio - target.lowerWickRatio) > config.ratioTolerance) continue

            // Walk forward while the protective extreme survives, measuring the impulse.
            val protective = if (isLong) c.low else c.high
            var extreme = if (isLong) c.high else c.low
            var j = i + 1
            while (j <= lastIdx) {
                val f = candles[j]
                val breached = if (isLong) f.low < protective else f.high > protective
                if (breached) break
                extreme = if (isLong) maxOf(extreme, f.high) else minOf(extreme, f.low)
                j++
            }
            val distance = if (isLong) extreme - c.open else c.open - extreme
            if (distance < minImpulse) continue
            // The run must have ended before the current bar, so the leg is a completed precedent.
            if (j > lastIdx) continue

            val candidate = Character(
                side = side,
                index = i,
                bodyRatio = m.bodyRatio,
                upperWickRatio = m.upperWickRatio,
                lowerWickRatio = m.lowerWickRatio,
                impulseDistance = distance
            )
            if (best == null || candidate.impulseDistance > best.impulseDistance) {
                best = candidate
            }
        }
        return best
    }
}
