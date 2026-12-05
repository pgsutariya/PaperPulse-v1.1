package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class OpenCloseLevelConfig(
    /**
     * Manual: "4-Hour & 1-Hour (Primary for 1:10 RR); 5-Min/15-Min (Scalping)". The seam is mapped
     * and retested on the same series here, so the whole band is supported.
     */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1,
        Timeframe.H4
    ),
    /** Manual: the turn is defined by "two consecutive, solid red candles" (or green). */
    val turnCandles: Int = 2,
    /** Minimum run of clean candles leading into the turn. */
    val minApproachCandles: Int = 2,
    /** Each defining candle must carry at least this body-to-range ratio ("full, unmistakable bodies"). */
    val minBodyRatio: Double = 0.55,
    val maxBarsSinceSeam: Int = 120,
    /** How close price must come to the seam to count as a retest. */
    val retestAtrTolerance: Double = 0.35,
    val stopBufferAtrMultiple: Double = 0.20,
    /** Manual: asymmetric 1:10 target, with partials from 1:3. */
    val asymmetricRr: Double = 10.0
)

/**
 * **Open-Close Level (OCL) & MSNR Key Seams** — manual §5.1.
 *
 * From Major Support / Normal Resistance methodology. Unlike support and resistance drawn across
 * broad wick extremes, an OCL marks the high-density liquidity boundary where multi-candle
 * institutional momentum originated: the seam between the Open and Close boundaries of the two
 * solid candles that turned the swing.
 *
 *  - **Bearish OCL (resistance)** — a decisive swing high of clean consecutive green candles
 *    followed immediately by two consecutive solid red candles; the line is the seam across those
 *    two red bodies.
 *  - **Bullish OCL (support)** — the mirror, two consecutive solid green candles closing a run of
 *    red ones.
 *
 * The manual's exclusion rule is enforced strictly: *"Completely disqualify formations born from
 * neutral Marubozu candles, indecision dojis, or high-volatility news spikes. The candles defining
 * the OCL must have full, unmistakable bodies."*
 *
 * Targeting is deliberately asymmetric — the major originating structural swing extreme, which is
 * what produces the quoted 1:10 profiles, with partials banked from 1:3.
 */
class OpenCloseLevelDetector(
    private val config: OpenCloseLevelConfig = OpenCloseLevelConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.OCL
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    private data class Seam(
        /** Trade side taken when price returns to the seam. */
        val side: TradeSide,
        val seamPrice: Double,
        val bodyHigh: Double,
        val bodyLow: Double,
        val formedAtIndex: Int,
        /** Major originating structural extreme used as the asymmetric target. */
        val originExtreme: Double
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < config.turnCandles + config.minApproachCandles + 6) {
            return PatternDetectionResult()
        }

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val seam = findSeam(candles, avgRange, lastIdx) ?: return PatternDetectionResult()
        val isLong = seam.side == TradeSide.LONG

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.OCL,
            side = seam.side,
            high = seam.bodyHigh,
            low = seam.bodyLow,
            startTimeMillis = candles[seam.formedAtIndex].timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = if (isLong) "Bullish OCL (support seam)" else "Bearish OCL (resistance seam)"
        )

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = listOf(zone))
        }

        // Retest: price must reach the seam on this bar.
        val tolerance = avgRange * config.retestAtrTolerance
        val reached = last.low <= seam.seamPrice + tolerance && last.high >= seam.seamPrice - tolerance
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

        val target1 = seam.originExtreme
        val target2 = ManualSetupSupport.rrTarget(entry, risk, config.asymmetricRr, isLong)

        val metrics = CandleQuality.analyze(last, avgRange)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.OCL,
            side = seam.side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(66, metrics, abs(target1 - entry) / risk),
            zone = zone,
            isSecondEntry = true,
            reasons = listOf(
                "${if (isLong) "Bullish" else "Bearish"} OCL seam ${ManualSetupSupport.fmt(seam.seamPrice)} " +
                    "mapped across the Open/Close boundary of the two solid " +
                    "${if (isLong) "green" else "red"} candles that turned the swing",
                "Defining candles carry full bodies — no neutral Marubozu, doji or news spike in the " +
                    "formation",
                "Retest confirmed at ${ManualSetupSupport.fmt(entry)} • SL behind the reaction wick " +
                    "${ManualSetupSupport.fmt(stop)} • T1 at the originating structural extreme " +
                    "${ManualSetupSupport.fmt(target1)} • T2 asymmetric 1:10 " +
                    "${ManualSetupSupport.fmt(target2)} (bank partials from 1:3, then CTC)"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }

    /** Scans backwards for the most recent clean OCL formation that price has not since erased. */
    private fun findSeam(candles: List<Candle>, avgRange: Double, lastIdx: Int): Seam? {
        val earliest = (lastIdx - config.maxBarsSinceSeam)
            .coerceAtLeast(config.minApproachCandles + config.turnCandles)

        for (turnEnd in (lastIdx - 1) downTo earliest) {
            val turnStart = turnEnd - config.turnCandles + 1
            if (turnStart <= config.minApproachCandles) continue

            val turn = candles.subList(turnStart, turnEnd + 1)
            val allBearish = turn.all { InstitutionalCandleFilters.isBearish(it) }
            val allBullish = turn.all { InstitutionalCandleFilters.isBullish(it) }
            if (!allBearish && !allBullish) continue

            // "Full, unmistakable bodies", and none of the manual's disqualifying shapes.
            val clean = turn.all { c ->
                val m = CandleQuality.analyze(c, avgRange)
                m.bodyRatio >= config.minBodyRatio &&
                    !InstitutionalCandleFilters.isNeutralMarubozu(c, avgRange) &&
                    !InstitutionalCandleFilters.isAwarenessCandle(c, avgRange)
            }
            if (!clean) continue

            // The approach into the turn must be the opposite colour and equally deliberate.
            val approachBullish = allBearish
            val approachLength = InstitutionalCandleFilters.consecutiveRunLength(
                candles = candles,
                endIndexExclusive = turnStart,
                bullish = approachBullish
            )
            if (approachLength < config.minApproachCandles) continue

            // Seam: the shared Open/Close boundary between the two turning candles.
            val first = candles[turnStart]
            val second = candles[turnEnd]
            val seamPrice = (first.close + second.open) / 2.0
            val bodyHigh = turn.maxOf { InstitutionalCandleFilters.bodyHigh(it) }
            val bodyLow = turn.minOf { InstitutionalCandleFilters.bodyLow(it) }

            // Bearish turn -> resistance seam -> we sell the retest.
            val side = if (allBearish) TradeSide.SHORT else TradeSide.LONG

            // The seam must still be undisturbed: no body has closed through it since.
            val surrendered = ((turnEnd + 1) until lastIdx).any { i ->
                val c = candles[i]
                if (side == TradeSide.SHORT) {
                    InstitutionalCandleFilters.bodyLow(c) > bodyHigh
                } else {
                    InstitutionalCandleFilters.bodyHigh(c) < bodyLow
                }
            }
            if (surrendered) continue

            // Major originating structural extreme on the far side of the turn.
            val approachStart = (turnStart - approachLength).coerceAtLeast(0)
            val origin = if (side == TradeSide.SHORT) {
                (approachStart until turnStart).minOfOrNull { candles[it].low }
            } else {
                (approachStart until turnStart).maxOfOrNull { candles[it].high }
            } ?: continue

            return Seam(
                side = side,
                seamPrice = seamPrice,
                bodyHigh = bodyHigh,
                bodyLow = bodyLow,
                formedAtIndex = turnStart,
                originExtreme = origin
            )
        }
        return null
    }
}
