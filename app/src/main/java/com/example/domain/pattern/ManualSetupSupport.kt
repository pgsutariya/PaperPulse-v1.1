package com.example.domain.pattern

import com.example.domain.signal.Candle
import java.util.Locale
import kotlin.math.abs

/**
 * Shared assembly helpers for the setups ported from the *Master Institutional Supply-Demand &
 * Price Action Trading Systems* manual.
 *
 * Centralises the geometry guards every setup needs — a non-zero risk distance and targets that
 * actually sit in the trade's direction — so an individual detector cannot accidentally emit an
 * inverted or zero-risk signal.
 */
internal object ManualSetupSupport {

    const val BULL_COLOR = "#26A69A"
    const val BEAR_COLOR = "#EF5350"

    /** Runner target in R when a setup does not name one of its own. */
    const val DEFAULT_T3_R_MULTIPLE = 4.0

    fun fmt(value: Double): String = String.format(Locale.US, "%.2f", value)

    fun zone(
        context: PatternDetectionContext,
        type: PatternType,
        side: TradeSide,
        high: Double,
        low: Double,
        startTimeMillis: Long,
        endTimeMillis: Long,
        label: String,
        isInvalidated: Boolean = false,
        invalidatedAtMillis: Long? = null,
        idSuffix: String = ""
    ): PatternZone = PatternZone(
        id = "${type.name}_${context.symbol}_${context.timeframe.name}_$startTimeMillis$idSuffix",
        symbol = context.symbol,
        segment = context.segment,
        timeframe = context.timeframe,
        patternType = type,
        side = side,
        high = maxOf(high, low),
        low = minOf(high, low),
        startTimeMillis = startTimeMillis,
        endTimeMillis = endTimeMillis,
        label = label,
        colorHex = if (side == TradeSide.LONG) BULL_COLOR else BEAR_COLOR,
        isInvalidated = isInvalidated,
        invalidatedAtMillis = invalidatedAtMillis
    )

    /**
     * Assembles a [PatternSignal], or returns `null` when the geometry is unusable: a non-positive
     * risk distance, or a primary target that does not sit beyond the entry in the trade direction.
     */
    fun signal(
        context: PatternDetectionContext,
        type: PatternType,
        side: TradeSide,
        barIndex: Int,
        candle: Candle,
        entry: Double,
        stop: Double,
        target1: Double,
        target2: Double,
        confidence: Int,
        reasons: List<String>,
        zone: PatternZone? = null,
        isSecondEntry: Boolean = false,
        idSuffix: String = "",
        /**
         * Runner target. Left null, it is derived from the trade's own risk distance at
         * [DEFAULT_T3_R_MULTIPLE] R, and never placed behind T2.
         */
        target3: Double? = null
    ): PatternSignal? {
        if (!entry.isFinite() || !stop.isFinite() || !target1.isFinite()) return null
        val isLong = side == TradeSide.LONG
        val risk = abs(entry - stop)
        if (risk <= 0.0) return null
        // The stop must sit on the losing side of the entry, and T1 on the winning side.
        if (isLong && (stop >= entry || target1 <= entry)) return null
        if (!isLong && (stop <= entry || target1 >= entry)) return null

        val safeTarget2 = if (target2.isFinite()) target2 else target1
        val derivedT3 = rrTarget(entry, risk, DEFAULT_T3_R_MULTIPLE, isLong)
        val candidateT3 = target3?.takeIf { it.isFinite() } ?: derivedT3
        // The runner must sit beyond T2, never between the entry and it.
        val safeTarget3 = if (isLong) maxOf(candidateT3, safeTarget2) else minOf(candidateT3, safeTarget2)
        val ts = candle.timestamp.toEpochMilli()
        return PatternSignal(
            id = "${type.name}_${context.symbol}_${context.timeframe.name}_${side.name}_$ts$idSuffix",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = type,
            side = side,
            barIndex = barIndex,
            signalTimestampMillis = ts,
            entryPrice = entry,
            stopLoss = stop,
            target1 = target1,
            target2 = safeTarget2,
            target3 = safeTarget3,
            riskDistance = risk,
            riskPercent = if (entry != 0.0) risk / abs(entry) * 100.0 else 0.0,
            confidenceScore = confidence.coerceIn(0, 100),
            isSecondEntry = isSecondEntry,
            zone = zone,
            reasons = reasons
        )
    }

    /** Risk-multiple target, clamped away from non-positive prices. */
    fun rrTarget(entry: Double, risk: Double, multiple: Double, isLong: Boolean): Double =
        if (isLong) entry + risk * multiple else maxOf(0.01, entry - risk * multiple)

    /**
     * Confidence baseline shared by the manual setups: a floor per setup family, nudged by the
     * conviction of the triggering candle.
     */
    fun confidence(base: Int, metrics: CandleMetrics, rewardMultiple: Double = 0.0): Int {
        var score = base
        score += when (metrics.grade) {
            CandleGrade.IMPULSE -> 12
            CandleGrade.SOLID -> 7
            CandleGrade.REJECTION -> 10
            CandleGrade.INDECISION -> -12
        }
        score += (rewardMultiple.coerceIn(0.0, 6.0) * 2).toInt()
        return score.coerceIn(0, 100)
    }
}
