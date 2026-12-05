package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class CentralZoneConfig(
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M1,
        Timeframe.M3,
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1,
        Timeframe.H4
    ),
    /** Manual: "a minimum of 3 consecutive green candles" (or red) forming the impulse. */
    val minImpulseCandles: Int = 3,
    /** How far back a formation may sit and still be tradable. */
    val maxBarsSinceZone: Int = 40,
    /** Minimum share of the impulse run that must be genuine displacement candles. */
    val minDisplacementShare: Double = 0.34,
    /** Target ladder: baseline leg projection, then the 2x extension the manual allows. */
    val extendedTargetMultiple: Double = 2.0
)

/**
 * **Central Zone Concept (CZC) / Central Order Block (COB)** — manual §3.1.
 *
 * Not to be confused with [CzcDetector], which implements a *Consolidation* Zone Continuation
 * (breakout of a tight 4–16 bar range). The manual's Central Zone Concept is a different setup:
 * it maps the single opposite-coloured candle that interrupts a one-sided impulse run, on the
 * thesis that the pause is institutional volume absorption mid-trend rather than at a swing
 * extreme.
 *
 * Detection, straight from the manual's checklist:
 *  1. **Candle qualification** — a minimum of 3 consecutive green candles (bullish setup) or red
 *     candles (bearish setup), interrupted by exactly *one* opposite-coloured candle.
 *  2. **Boundary construction** — the zone spans the High to the Low of that single opposite
 *     candle, extended forward in time.
 *  3. **Target projection** — the vertical distance of the initiating momentum leg is measured and
 *     projected forward from the box boundary.
 *
 * Execution, also from the manual:
 *  - *Continuation entry*: a later candle "breaks and closes its full body beyond the CZC box in
 *    the original trend direction". Stop-loss at that closing candle's low (longs) / high (shorts).
 *  - *Retest / mitigation tap entry*: price retraces into the box, wicks penetrate but bodies
 *    close outside, and a localised sweep candle (Hammer / Inverted Hammer) confirms. Stop-loss
 *    behind the opposite boundary of the box.
 *  - *Invalidation*: a body closure breaching the opposing side of the box.
 *
 * Purity gates per §7.3: the interrupting candle may not be a Neutral Marubozu, and the impulse
 * run must contain real displacement rather than narrow-range indecision.
 */
class CentralZoneDetector(
    private val config: CentralZoneConfig = CentralZoneConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.COB
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    /** One mapped Central Zone plus the impulse metrics needed for target projection. */
    private data class CentralZoneFormation(
        val side: TradeSide,
        val pauseIndex: Int,
        val runStartIndex: Int,
        val zoneHigh: Double,
        val zoneLow: Double,
        val impulseLeg: Double,
        val impulseCandles: Int,
        val breakoutIndex: Int?,
        val invalidatedAtIndex: Int?
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < config.minImpulseCandles + 3) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val formations = mapFormations(candles, avgRange, lastIdx)
        if (formations.isEmpty()) return PatternDetectionResult()

        val zones = formations.map { toZone(context, candles, it) }

        // Only the newest still-valid formation may fire on this bar.
        val active = formations
            .filter { it.invalidatedAtIndex == null }
            .maxByOrNull { it.pauseIndex }
            ?: return PatternDetectionResult(zones = zones)

        val signal = evaluateContinuationEntry(context, candles, active, avgRange, lastIdx)
            ?: evaluateRetestEntry(context, candles, active, avgRange, lastIdx)

        return PatternDetectionResult(
            signals = listOfNotNull(signal),
            zones = zones
        )
    }

    /** Walks the series and maps every qualifying Central Zone within the lookback window. */
    private fun mapFormations(
        candles: List<Candle>,
        avgRange: Double,
        lastIdx: Int
    ): List<CentralZoneFormation> {
        val out = mutableListOf<CentralZoneFormation>()
        val earliest = (lastIdx - config.maxBarsSinceZone).coerceAtLeast(config.minImpulseCandles)

        for (pauseIdx in earliest..lastIdx - 1) {
            val pause = candles[pauseIdx]
            val pauseBullish = InstitutionalCandleFilters.isBullish(pause)
            val pauseBearish = InstitutionalCandleFilters.isBearish(pause)
            if (!pauseBullish && !pauseBearish) continue

            // A bullish Central Zone is interrupted by a single RED candle, and vice versa.
            val side = if (pauseBearish) TradeSide.LONG else TradeSide.SHORT
            val runIsBullish = side == TradeSide.LONG

            val runLength = InstitutionalCandleFilters.consecutiveRunLength(
                candles = candles,
                endIndexExclusive = pauseIdx,
                bullish = runIsBullish
            )
            if (runLength < config.minImpulseCandles) continue

            // "a single opposite candle": the very next bar must not continue the interruption.
            val next = candles.getOrNull(pauseIdx + 1) ?: continue
            val nextIsOpposite =
                if (runIsBullish) InstitutionalCandleFilters.isBearish(next)
                else InstitutionalCandleFilters.isBullish(next)
            if (nextIsOpposite) continue

            // §7.3 purity: never map a zone from a Neutral Marubozu.
            if (InstitutionalCandleFilters.isNeutralMarubozu(pause, avgRange)) continue

            val runStart = pauseIdx - runLength
            val displacementCount = (runStart until pauseIdx).count {
                InstitutionalCandleFilters.qualifiesAsDisplacement(candles[it], avgRange)
            }
            if (displacementCount < Math.ceil(runLength * config.minDisplacementShare).toInt()) continue

            val zoneHigh = pause.high
            val zoneLow = pause.low
            if (zoneHigh - zoneLow <= 0.0) continue

            // Impulse leg: vertical price distance of the initiating momentum run preceding the
            // interrupting candle. Direction-agnostic magnitude, projected from the box boundary.
            val runCandles = candles.subList(runStart, pauseIdx)
            val impulseLeg = runCandles.maxOf { it.high } - runCandles.minOf { it.low }
            if (impulseLeg <= 0.0) continue

            var breakoutIndex: Int? = null
            var invalidatedAtIndex: Int? = null
            for (i in (pauseIdx + 1)..lastIdx) {
                val c = candles[i]
                val bodyHigh = InstitutionalCandleFilters.bodyHigh(c)
                val bodyLow = InstitutionalCandleFilters.bodyLow(c)
                if (side == TradeSide.LONG) {
                    if (breakoutIndex == null && bodyLow > zoneHigh) breakoutIndex = i
                    if (bodyHigh < zoneLow) { invalidatedAtIndex = i; break }
                } else {
                    if (breakoutIndex == null && bodyHigh < zoneLow) breakoutIndex = i
                    if (bodyLow > zoneHigh) { invalidatedAtIndex = i; break }
                }
            }

            out += CentralZoneFormation(
                side = side,
                pauseIndex = pauseIdx,
                runStartIndex = runStart,
                zoneHigh = zoneHigh,
                zoneLow = zoneLow,
                impulseLeg = impulseLeg,
                impulseCandles = runLength,
                breakoutIndex = breakoutIndex,
                invalidatedAtIndex = invalidatedAtIndex
            )
        }
        return out
    }

    /**
     * Continuation entry: the current bar is the first to close its **full body** beyond the box in
     * the trend direction. Stop-loss at that candle's own low (long) / high (short), per manual.
     */
    private fun evaluateContinuationEntry(
        context: PatternDetectionContext,
        candles: List<Candle>,
        formation: CentralZoneFormation,
        avgRange: Double,
        lastIdx: Int
    ): PatternSignal? {
        if (formation.breakoutIndex != lastIdx) return null
        val last = candles[lastIdx]
        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) return null

        val isLong = formation.side == TradeSide.LONG
        val entry = last.close
        val stop = if (isLong) last.low else last.high
        val risk = abs(entry - stop)
        if (risk <= 0.0) return null

        val boundary = if (isLong) formation.zoneHigh else formation.zoneLow
        val target1 = if (isLong) boundary + formation.impulseLeg else boundary - formation.impulseLeg
        val target2 = if (isLong) {
            boundary + formation.impulseLeg * config.extendedTargetMultiple
        } else {
            boundary - formation.impulseLeg * config.extendedTargetMultiple
        }
        // A target behind the entry would invert the trade; the leg projection is then unusable.
        if (isLong && target1 <= entry) return null
        if (!isLong && target1 >= entry) return null

        return buildSignal(
            context = context,
            formation = formation,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            isSecondEntry = false,
            avgRange = avgRange,
            reasons = listOf(
                "Central Zone ${if (isLong) "COB demand" else "COB supply"} mapped from the single " +
                    "${if (isLong) "red" else "green"} candle interrupting ${formation.impulseCandles} " +
                    "consecutive ${if (isLong) "green" else "red"} candles",
                "Continuation: full body closed beyond the box at ${fmt(entry)} • box " +
                    "${fmt(formation.zoneLow)}–${fmt(formation.zoneHigh)}",
                "Impulse leg ${fmt(formation.impulseLeg)} projected from the box boundary • " +
                    "T1 ${fmt(target1)} / T2 ${fmt(target2)} (2x)"
            )
        )
    }

    /**
     * Retest / mitigation tap: after the breakout, price retraces into the box, the wick penetrates
     * but the body closes back outside, and a localised sweep candle confirms. Stop-loss sits
     * behind the opposite boundary of the box.
     */
    private fun evaluateRetestEntry(
        context: PatternDetectionContext,
        candles: List<Candle>,
        formation: CentralZoneFormation,
        avgRange: Double,
        lastIdx: Int
    ): PatternSignal? {
        val breakout = formation.breakoutIndex ?: return null
        if (breakout >= lastIdx) return null
        val last = candles[lastIdx]
        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) return null

        val isLong = formation.side == TradeSide.LONG
        val bodyHigh = InstitutionalCandleFilters.bodyHigh(last)
        val bodyLow = InstitutionalCandleFilters.bodyLow(last)

        val tappedZone = last.low <= formation.zoneHigh && last.high >= formation.zoneLow
        if (!tappedZone) return null

        // Wick in, body out — "wicks penetrating the box, but bodies closing outside".
        val bodyHeldOutside = if (isLong) bodyLow >= formation.zoneLow else bodyHigh <= formation.zoneHigh
        if (!bodyHeldOutside) return null

        val sweepConfirmed = if (isLong) {
            InstitutionalCandleFilters.isHammer(last)
        } else {
            InstitutionalCandleFilters.isShootingStar(last)
        }
        if (!sweepConfirmed) return null

        val entry = last.close
        val buffer = avgRange * 0.15
        val stop = if (isLong) formation.zoneLow - buffer else formation.zoneHigh + buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return null

        val boundary = if (isLong) formation.zoneHigh else formation.zoneLow
        val target1 = if (isLong) boundary + formation.impulseLeg else boundary - formation.impulseLeg
        val target2 = if (isLong) {
            boundary + formation.impulseLeg * config.extendedTargetMultiple
        } else {
            boundary - formation.impulseLeg * config.extendedTargetMultiple
        }
        if (isLong && target1 <= entry) return null
        if (!isLong && target1 >= entry) return null

        return buildSignal(
            context = context,
            formation = formation,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            isSecondEntry = true,
            avgRange = avgRange,
            reasons = listOf(
                "Central Zone mitigation tap: wick penetrated the box, body closed back outside",
                "${if (isLong) "Hammer" else "Inverted Hammer / Shooting Star"} sweep confirmation at " +
                    "${fmt(entry)} • SL behind the opposite boundary ${fmt(stop)}",
                "Impulse leg ${fmt(formation.impulseLeg)} • T1 ${fmt(target1)} / T2 ${fmt(target2)} (2x)"
            )
        )
    }

    private fun buildSignal(
        context: PatternDetectionContext,
        formation: CentralZoneFormation,
        barIndex: Int,
        candle: Candle,
        entry: Double,
        stop: Double,
        target1: Double,
        target2: Double,
        isSecondEntry: Boolean,
        avgRange: Double,
        reasons: List<String>
    ): PatternSignal {
        val risk = abs(entry - stop)
        val ts = candle.timestamp.toEpochMilli()
        val metrics = CandleQuality.analyze(candle, avgRange)
        val confidence = confidenceFor(formation, metrics, isSecondEntry)
        return PatternSignal(
            id = "${PatternType.COB.name}_${context.symbol}_${context.timeframe.name}_" +
                "${formation.side.name}_${ts}_${if (isSecondEntry) "E2" else "E1"}",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.COB,
            side = formation.side,
            barIndex = barIndex,
            signalTimestampMillis = ts,
            entryPrice = entry,
            stopLoss = stop,
            target1 = target1,
            target2 = target2,
            riskDistance = risk,
            riskPercent = if (entry != 0.0) risk / abs(entry) * 100.0 else 0.0,
            confidenceScore = confidence,
            isSecondEntry = isSecondEntry,
            zone = toZone(context, context.closedCandles, formation),
            reasons = reasons
        )
    }

    private fun confidenceFor(
        formation: CentralZoneFormation,
        metrics: CandleMetrics,
        isSecondEntry: Boolean
    ): Int {
        var score = 55
        score += ((formation.impulseCandles - config.minImpulseCandles).coerceAtMost(4)) * 5
        score += when (metrics.grade) {
            CandleGrade.IMPULSE -> 15
            CandleGrade.SOLID -> 10
            CandleGrade.REJECTION -> if (isSecondEntry) 12 else 4
            CandleGrade.INDECISION -> 0
        }
        if (isSecondEntry) score += 5
        return score.coerceIn(0, 100)
    }

    private fun toZone(
        context: PatternDetectionContext,
        candles: List<Candle>,
        formation: CentralZoneFormation
    ): PatternZone {
        val startTs = candles[formation.pauseIndex].timestamp.toEpochMilli()
        val endTs = candles[candles.lastIndex].timestamp.toEpochMilli()
        val invalidatedTs = formation.invalidatedAtIndex?.let { candles[it].timestamp.toEpochMilli() }
        val isLong = formation.side == TradeSide.LONG
        return PatternZone(
            id = "${PatternType.COB.name}_${context.symbol}_${context.timeframe.name}_${startTs}",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.COB,
            side = formation.side,
            high = formation.zoneHigh,
            low = formation.zoneLow,
            startTimeMillis = startTs,
            endTimeMillis = invalidatedTs ?: endTs,
            label = if (isLong) "Central OB (demand)" else "Central OB (supply)",
            colorHex = if (isLong) "#26A69A" else "#EF5350",
            isInvalidated = formation.invalidatedAtIndex != null,
            invalidatedAtMillis = invalidatedTs
        )
    }

    private fun fmt(value: Double): String = String.format(java.util.Locale.US, "%.2f", value)
}
