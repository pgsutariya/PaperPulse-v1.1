package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class NeededVolumeConfig(
    /** Manual: "5-Minute, 15-Minute, 1-Hour". */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1
    ),
    val swingLeftBars: Int = 2,
    val swingRightBars: Int = 2,
    /** The unliquidated void must be real but narrow — "stalls just short" of the level. */
    val minGapAtrMultiple: Double = 0.05,
    val maxGapAtrMultiple: Double = 1.20,
    /** Entry window around the 50% Fibonacci retracement of the impulse. */
    val fibZoneAtrTolerance: Double = 0.45,
    /** Manual invalidation: "retracement penetrating beyond 61.8% Fib". */
    val maxRetracement: Double = 0.618,
    val stopBufferAtrMultiple: Double = 0.15,
    val maxBarsSinceImpulse: Int = 30
)

/**
 * **Needed Volume (NV) Liquidity Vacuum Strategy** — manual §4.4.
 *
 * When an aggressive expansion stalls *just short* of a structural swing extreme, the residual
 * unliquidated space is "Needed Volume". The unbreached level exerts a magnetic pull: the market
 * absorbs liquidity on a controlled pullback and then reprices violently to liquidate the remainder.
 *
 * Checklist:
 *  1. **Level mapping & gap detection** — a major swing extreme, an aggressive impulse toward it,
 *     and a stall that leaves an unfilled void. "The smaller the Needed Volume gap left behind at
 *     the swing extreme, the faster and more violent the subsequent return move will be."
 *  2. **Pullback zone** — the confluence of the impulse's 50% Fibonacci level with an SR interchange.
 *  3. **Entry** — the closing print of a localised Hammer or Engulfing confirmation in that zone.
 *
 * Invalidations enforced here: the market blowing clean through the level on the initial drive
 * (leaving no gap), and a retracement deeper than 61.8%.
 */
class NeededVolumeDetector(
    private val config: NeededVolumeConfig = NeededVolumeConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.NEEDED_VOLUME
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    private data class Vacuum(
        val side: TradeSide,
        val targetLevel: Double,
        val impulseExtreme: Double,
        val impulseOrigin: Double,
        val fiftyPercent: Double,
        val gap: Double,
        val impulseEndIndex: Int
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 20) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val vacuum = findVacuum(candles, avgRange, lastIdx) ?: return PatternDetectionResult()
        val isLong = vacuum.side == TradeSide.LONG

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.NEEDED_VOLUME,
            side = vacuum.side,
            high = maxOf(vacuum.targetLevel, vacuum.impulseExtreme),
            low = minOf(vacuum.targetLevel, vacuum.impulseExtreme),
            startTimeMillis = candles[vacuum.impulseEndIndex].timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = "Needed Volume gap (${ManualSetupSupport.fmt(vacuum.gap)})"
        )

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = listOf(zone))
        }

        // Price must be reacting in the 50% Fib / SR interchange confluence window.
        val tolerance = avgRange * config.fibZoneAtrTolerance
        val reachedZone = last.low <= vacuum.fiftyPercent + tolerance &&
            last.high >= vacuum.fiftyPercent - tolerance
        if (!reachedZone) return PatternDetectionResult(zones = listOf(zone))

        // Invalidation: retracement deeper than 61.8% of the impulse.
        val legHeight = abs(vacuum.impulseExtreme - vacuum.impulseOrigin)
        if (legHeight <= 0.0) return PatternDetectionResult(zones = listOf(zone))
        val deepest = if (isLong) {
            (vacuum.impulseExtreme - last.low) / legHeight
        } else {
            (last.high - vacuum.impulseExtreme) / legHeight
        }
        if (deepest > config.maxRetracement) return PatternDetectionResult(zones = listOf(zone))

        val confirmed = if (isLong) {
            InstitutionalCandleFilters.hasBullishConfirmation(candles, lastIdx)
        } else {
            InstitutionalCandleFilters.hasBearishConfirmation(candles, lastIdx)
        }
        if (!confirmed) return PatternDetectionResult(zones = listOf(zone))

        val buffer = avgRange * config.stopBufferAtrMultiple
        val entry = last.close
        val stop = if (isLong) last.low - buffer else last.high + buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult(zones = listOf(zone))

        // Manual: the take-profit sits directly at the unbreached swing extreme.
        val target1 = vacuum.targetLevel
        // Modest extension: the vacuum projected beyond the level it liquidates.
        val target2 = if (isLong) vacuum.targetLevel + vacuum.gap else vacuum.targetLevel - vacuum.gap

        val metrics = CandleQuality.analyze(last, avgRange)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.NEEDED_VOLUME,
            side = vacuum.side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(62, metrics, abs(target1 - entry) / risk),
            zone = zone,
            reasons = listOf(
                "Impulse stalled ${ManualSetupSupport.fmt(vacuum.gap)} short of the " +
                    "${if (isLong) "swing high" else "swing low"} ${ManualSetupSupport.fmt(vacuum.targetLevel)}, " +
                    "leaving an unliquidated Needed Volume void",
                "Pullback tagged the 50% Fib confluence ${ManualSetupSupport.fmt(vacuum.fiftyPercent)} " +
                    "(retracement ${String.format(java.util.Locale.US, "%.1f", deepest * 100)}%, within the 61.8% limit)",
                "${if (isLong) "Hammer / Bullish Engulfing" else "Shooting Star / Bearish Engulfing"} " +
                    "confirmation • SL behind the wick ${ManualSetupSupport.fmt(stop)} • TP at the " +
                    "unbreached level ${ManualSetupSupport.fmt(target1)}"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }

    /**
     * Finds the most recent impulse that drove toward a structural extreme and stalled short of it,
     * leaving a narrow unfilled void.
     */
    private fun findVacuum(candles: List<Candle>, avgRange: Double, lastIdx: Int): Vacuum? {
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        if (swings.isEmpty()) return null
        val minGap = avgRange * config.minGapAtrMultiple
        val maxGap = avgRange * config.maxGapAtrMultiple
        val earliest = (lastIdx - config.maxBarsSinceImpulse).coerceAtLeast(2)

        // Long setup: an older swing high was approached but never taken out.
        val priorHighs = swings.filter { it.type == SwingType.HIGH && it.index < lastIdx - 2 }
        for (level in priorHighs.sortedByDescending { it.index }) {
            val after = ((level.index + 1)..lastIdx).toList()
            if (after.isEmpty()) continue
            val reachIdx = after.filter { it >= earliest }.maxByOrNull { candles[it].high } ?: continue
            val impulseExtreme = candles[reachIdx].high
            val gap = level.price - impulseExtreme
            if (gap < minGap || gap > maxGap) continue
            // The level must never have been exceeded since it formed.
            if (after.any { candles[it].high > level.price }) continue
            val originIdx = (level.index..reachIdx).minByOrNull { candles[it].low } ?: continue
            val origin = candles[originIdx].low
            if (impulseExtreme - origin <= avgRange) continue
            return Vacuum(
                side = TradeSide.LONG,
                targetLevel = level.price,
                impulseExtreme = impulseExtreme,
                impulseOrigin = origin,
                fiftyPercent = (impulseExtreme + origin) / 2.0,
                gap = gap,
                impulseEndIndex = reachIdx
            )
        }

        // Short setup: an older swing low was approached but never taken out.
        val priorLows = swings.filter { it.type == SwingType.LOW && it.index < lastIdx - 2 }
        for (level in priorLows.sortedByDescending { it.index }) {
            val after = ((level.index + 1)..lastIdx).toList()
            if (after.isEmpty()) continue
            val reachIdx = after.filter { it >= earliest }.minByOrNull { candles[it].low } ?: continue
            val impulseExtreme = candles[reachIdx].low
            val gap = impulseExtreme - level.price
            if (gap < minGap || gap > maxGap) continue
            if (after.any { candles[it].low < level.price }) continue
            val originIdx = (level.index..reachIdx).maxByOrNull { candles[it].high } ?: continue
            val origin = candles[originIdx].high
            if (origin - impulseExtreme <= avgRange) continue
            return Vacuum(
                side = TradeSide.SHORT,
                targetLevel = level.price,
                impulseExtreme = impulseExtreme,
                impulseOrigin = origin,
                fiftyPercent = (impulseExtreme + origin) / 2.0,
                gap = gap,
                impulseEndIndex = reachIdx
            )
        }
        return null
    }
}
