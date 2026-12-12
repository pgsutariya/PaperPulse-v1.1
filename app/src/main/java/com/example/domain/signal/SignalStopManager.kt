package com.example.domain.signal

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Computed live stop-loss management state for any directional trade signal (Active Signals,
 * Quant & Growthvista, Saved Signals, and Pattern Setups), mirroring Data Dash's rules:
 *  - Moves SL cost-to-cost (to entry) once price reaches 50% of the move from entry to Target 1.
 *  - Trails SL dynamically 0.5R behind the best favorable price once Target 1 is reached.
 *  - Tracks Armed, Triggered, and SL-to-cost timestamps in IST.
 */
data class SignalStopProgress(
    val effectiveStop: Double,
    val initialStop: Double,
    val bestPrice: Double?,
    val triggeredAtMillis: Long?,
    val breakEvenAtMillis: Long?,
    val t1ReachedAtMillis: Long?,
    val isStopAtCost: Boolean,
    val isTrailing: Boolean
) {
    val isTriggered: Boolean get() = triggeredAtMillis != null
    val hasStopMoved: Boolean get() = abs(effectiveStop - initialStop) > 1e-6

    fun stopLabel(defaultLabel: String = "Stop"): String = when {
        isTrailing -> "Trail SL (-0.5R)"
        isStopAtCost -> "SL (Cost)"
        else -> defaultLabel
    }

    fun statusBadge(): String = when {
        isTrailing -> "T1 · Trail 0.5R"
        isStopAtCost -> "SL at Cost"
        isTriggered -> "In trade"
        else -> "Waiting"
    }
}

object SignalStopManager {

    const val BREAK_EVEN_PROGRESS_FRACTION = 0.50
    const val POST_T1_TRAIL_R = 0.50
    private const val EPS = 1e-6

    private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    private val IST_TIME_SEC_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
    private val IST_DATE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM, HH:mm", Locale.US)

    /**
     * Evaluates a live price update against a directional signal and returns the ratcheted stop
     * state (never loosening an already-improved stop).
     */
    fun evaluateTick(
        entry: Double,
        currentStop: Double,
        initialStop: Double,
        target1: Double,
        isLong: Boolean,
        livePrice: Double?,
        nowMillis: Long = System.currentTimeMillis(),
        prevTriggeredAtMillis: Long? = null,
        prevBreakEvenAtMillis: Long? = null,
        prevT1ReachedAtMillis: Long? = null,
        prevBestPrice: Double? = null
    ): SignalStopProgress {
        val dir = if (isLong) 1.0 else -1.0
        val baseStop = if (initialStop > 0.0) initialStop else currentStop
        val risk = abs(entry - baseStop)
        val reward = dir * (target1 - entry)

        var triggeredAt = prevTriggeredAtMillis
        var breakEvenAt = prevBreakEvenAtMillis
        var t1ReachedAt = prevT1ReachedAtMillis
        var best = prevBestPrice
        var stop = currentStop

        if (livePrice != null && livePrice > 0.0) {
            // Trigger as soon as price reaches or crosses entry (or starts within 0.25% of entry).
            val nearOrPastEntry = if (isLong) {
                livePrice >= entry * (1.0 - 0.0025)
            } else {
                livePrice <= entry * (1.0 + 0.0025)
            }
            if (triggeredAt == null && nearOrPastEntry) {
                triggeredAt = nowMillis
            }

            if (triggeredAt != null) {
                best = when {
                    best == null -> if (isLong) maxOf(entry, livePrice) else minOf(entry, livePrice)
                    isLong -> maxOf(best, livePrice)
                    else -> minOf(best, livePrice)
                }

                // 1. Move SL cost-to-cost at 50% progress toward T1.
                if (reward > EPS && dir * (best - entry) >= reward * BREAK_EVEN_PROGRESS_FRACTION - EPS) {
                    val costImproved = if (isLong) maxOf(stop, entry) else minOf(stop, entry)
                    if (dir * (costImproved - stop) > EPS || dir * (stop - entry) >= -EPS) {
                        stop = costImproved
                        if (breakEvenAt == null) {
                            breakEvenAt = nowMillis
                        }
                    }
                }

                // 2. Trail SL dynamically 0.5R behind best price once T1 is reached.
                val reachedT1 = t1ReachedAt != null || dir * (best - target1) >= -EPS
                if (reachedT1 && risk > EPS) {
                    if (t1ReachedAt == null) {
                        t1ReachedAt = nowMillis
                    }
                    if (breakEvenAt == null) {
                        breakEvenAt = nowMillis
                    }
                    val trailCandidate = best - dir * (POST_T1_TRAIL_R * risk)
                    val floorAtCost = if (isLong) maxOf(entry, trailCandidate) else minOf(entry, trailCandidate)
                    stop = if (isLong) maxOf(stop, floorAtCost) else minOf(stop, floorAtCost)
                }
            }
        }

        val isTrailing = t1ReachedAt != null || (triggeredAt != null && dir * (stop - entry) > EPS)
        val isStopAtCost = breakEvenAt != null || isTrailing ||
            (triggeredAt != null && dir * (stop - entry) >= -EPS && dir * (stop - baseStop) > EPS)

        return SignalStopProgress(
            effectiveStop = stop,
            initialStop = baseStop,
            bestPrice = best,
            triggeredAtMillis = triggeredAt,
            breakEvenAtMillis = breakEvenAt,
            t1ReachedAtMillis = t1ReachedAt,
            isStopAtCost = isStopAtCost,
            isTrailing = isTrailing
        )
    }

    fun formatIstTimestamp(millis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        if (millis <= 0L) return "—"
        val ts = Instant.ofEpochMilli(millis).atZone(IST_ZONE)
        val today = Instant.ofEpochMilli(nowMillis).atZone(IST_ZONE).toLocalDate()
        return if (ts.toLocalDate() == today) {
            "${ts.format(IST_TIME_SEC_FMT)} IST"
        } else {
            "${ts.format(IST_DATE_TIME_FMT)} IST"
        }
    }

    fun formatTimingLine(
        armedAtMillis: Long,
        triggeredAtMillis: Long?,
        breakEvenAtMillis: Long?,
        closedAtMillis: Long? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): String = buildString {
        append("Armed ${formatIstTimestamp(armedAtMillis, nowMillis)}")
        triggeredAtMillis?.let { append(" · Triggered ${formatIstTimestamp(it, nowMillis)}") }
        breakEvenAtMillis?.let { append(" · SL to cost ${formatIstTimestamp(it, nowMillis)}") }
        closedAtMillis?.let { append(" · Closed ${formatIstTimestamp(it, nowMillis)}") }
    }
}
