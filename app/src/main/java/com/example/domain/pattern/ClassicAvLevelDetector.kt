package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class ClassicAvLevelConfig(
    /** Manual: "1-Hour, 4-Hour" macro seams, retested on 5m/15m. */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1,
        Timeframe.H4,
        Timeframe.D1
    ),
    val swingLeftBars: Int = 3,
    val swingRightBars: Int = 3,
    /** The engulfing candle must terminate an extended run of at least this many bars. */
    val minTerminatedRun: Int = 3,
    /** Classic V requires a pronounced Turtle Soup sweep wick of at least this wick ratio. */
    val minTurtleSoupWickRatio: Double = 0.30,
    val maxBarsSinceLevel: Int = 200,
    val retestAtrTolerance: Double = 0.30,
    val stopBufferAtrMultiple: Double = 0.20,
    /** Manual: "1:10 to 1:13 Risk-to-Reward ratio". */
    val asymmetricRr: Double = 10.0
)

/**
 * **Classic A & Classic V Levels (Advanced MSNR Seams)** — manual §5.2.
 *
 * Higher-timeframe structural milestones marking where direction was reversed by violent
 * institutional absorption, leaving a benchmark that still produces outsized reactions when
 * retested days or weeks later.
 *
 *  - **Classic A (resistance seam)** — a prominent macro swing high where a sharp *Bearish
 *    Engulfing* candle terminated an extended bullish run. The level is that candle's Open/Close
 *    body boundary.
 *  - **Classic V (support seam)** — a prominent macro swing low where a sharp *Bullish Engulfing*
 *    candle, carrying a pronounced **Turtle Soup lower rejection wick** that swept prior sell stops,
 *    terminated an extended bearish run.
 *
 * Because price approaches a Classic A from below and a Classic V from above, the operative line is
 * the body boundary facing the approach; the full body is published as the zone so the chart shows
 * the whole seam.
 */
class ClassicAvLevelDetector(
    private val config: ClassicAvLevelConfig = ClassicAvLevelConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.CLASSIC_AV
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    private data class ClassicLevel(
        val side: TradeSide,
        val isClassicA: Boolean,
        /** Body boundary facing the retest approach. */
        val linePrice: Double,
        val bodyHigh: Double,
        val bodyLow: Double,
        val formedAtIndex: Int,
        /** Macro extreme where the counter-trend leg originated. */
        val macroExtreme: Double
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 20) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val level = findLevel(candles, avgRange, lastIdx) ?: return PatternDetectionResult()
        val isLong = level.side == TradeSide.LONG

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.CLASSIC_AV,
            side = level.side,
            high = level.bodyHigh,
            low = level.bodyLow,
            startTimeMillis = candles[level.formedAtIndex].timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = if (level.isClassicA) "Classic A (resistance seam)" else "Classic V (support seam)"
        )

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = listOf(zone))
        }

        val tolerance = avgRange * config.retestAtrTolerance
        val reached = last.low <= level.linePrice + tolerance && last.high >= level.linePrice - tolerance
        if (!reached) return PatternDetectionResult(zones = listOf(zone))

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

        val target1 = level.macroExtreme
        val target2 = ManualSetupSupport.rrTarget(entry, risk, config.asymmetricRr, isLong)

        val metrics = CandleQuality.analyze(last, avgRange)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.CLASSIC_AV,
            side = level.side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(68, metrics, abs(target1 - entry) / risk),
            zone = zone,
            isSecondEntry = true,
            reasons = listOf(
                "${if (level.isClassicA) "Classic A" else "Classic V"} seam " +
                    "${ManualSetupSupport.fmt(level.linePrice)} mapped across the Open/Close body " +
                    "boundary of the ${if (level.isClassicA) "Bearish" else "Bullish"} Engulfing candle " +
                    "that terminated the run" +
                    if (!level.isClassicA) " with a Turtle Soup sweep wick" else "",
                "Price returned to the benchmark and printed a localised " +
                    "${if (isLong) "bullish" else "bearish"} confirmation",
                "Entry ${ManualSetupSupport.fmt(entry)} • tight structural SL " +
                    "${ManualSetupSupport.fmt(stop)} • T1 at the macro origin " +
                    "${ManualSetupSupport.fmt(target1)} • T2 1:10 ${ManualSetupSupport.fmt(target2)}"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }

    private fun findLevel(candles: List<Candle>, avgRange: Double, lastIdx: Int): ClassicLevel? {
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        if (swings.isEmpty()) return null
        val earliest = (lastIdx - config.maxBarsSinceLevel).coerceAtLeast(config.minTerminatedRun + 1)

        for (swing in swings.sortedByDescending { it.index }) {
            if (swing.index < earliest || swing.index >= lastIdx) continue
            // The engulfing candle sits at, or immediately after, the macro pivot.
            for (engulfIdx in swing.index..minOf(swing.index + 2, lastIdx - 1)) {
                val prev = candles.getOrNull(engulfIdx - 1) ?: continue
                val current = candles[engulfIdx]
                if (InstitutionalCandleFilters.isNeutralMarubozu(current, avgRange)) continue

                if (swing.type == SwingType.HIGH && CandleQuality.isBearishEngulfing(prev, current)) {
                    // Must terminate an extended bullish run.
                    val run = InstitutionalCandleFilters.consecutiveRunLength(
                        candles = candles,
                        endIndexExclusive = engulfIdx,
                        bullish = true
                    )
                    if (run < config.minTerminatedRun) continue
                    val bodyLow = InstitutionalCandleFilters.bodyLow(current)
                    val bodyHigh = InstitutionalCandleFilters.bodyHigh(current)
                    // Still undisturbed: no body has accepted above the seam since.
                    if (((engulfIdx + 1) until lastIdx).any {
                            InstitutionalCandleFilters.bodyLow(candles[it]) > bodyHigh
                        }
                    ) continue
                    val origin = ((engulfIdx - run).coerceAtLeast(0) until engulfIdx)
                        .minOfOrNull { candles[it].low } ?: continue
                    return ClassicLevel(
                        side = TradeSide.SHORT,
                        isClassicA = true,
                        // Approached from below, so the lower body edge is the operative line.
                        linePrice = bodyLow,
                        bodyHigh = bodyHigh,
                        bodyLow = bodyLow,
                        formedAtIndex = engulfIdx,
                        macroExtreme = origin
                    )
                }

                if (swing.type == SwingType.LOW && CandleQuality.isBullishEngulfing(prev, current)) {
                    val run = InstitutionalCandleFilters.consecutiveRunLength(
                        candles = candles,
                        endIndexExclusive = engulfIdx,
                        bullish = false
                    )
                    if (run < config.minTerminatedRun) continue
                    // Classic V additionally demands the Turtle Soup sweep wick.
                    val m = CandleQuality.analyze(current, avgRange)
                    if (m.lowerWickRatio < config.minTurtleSoupWickRatio) continue
                    if (current.low >= prev.low) continue // must actually sweep prior sell stops
                    val bodyLow = InstitutionalCandleFilters.bodyLow(current)
                    val bodyHigh = InstitutionalCandleFilters.bodyHigh(current)
                    if (((engulfIdx + 1) until lastIdx).any {
                            InstitutionalCandleFilters.bodyHigh(candles[it]) < bodyLow
                        }
                    ) continue
                    val origin = ((engulfIdx - run).coerceAtLeast(0) until engulfIdx)
                        .maxOfOrNull { candles[it].high } ?: continue
                    return ClassicLevel(
                        side = TradeSide.LONG,
                        isClassicA = false,
                        // Approached from above, so the upper body edge is the operative line.
                        linePrice = bodyHigh,
                        bodyHigh = bodyHigh,
                        bodyLow = bodyLow,
                        formedAtIndex = engulfIdx,
                        macroExtreme = origin
                    )
                }
            }
        }
        return null
    }
}
