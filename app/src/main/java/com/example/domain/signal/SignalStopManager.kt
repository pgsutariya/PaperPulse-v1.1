package com.example.domain.signal

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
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
    private val IST_TIME_SEC_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)
    private val IST_DATE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH)

    private data class MonotonicEntry(
        val entry: Double,
        val initialStop: Double,
        val isLong: Boolean,
        val armedAtMillis: Long,
        val progress: SignalStopProgress
    )

    private const val MAX_MONOTONIC_CACHE_ENTRIES = 400

    private val monotonicCache = ConcurrentHashMap<String, MonotonicEntry>()

    fun removeMonotonic(key: String) {
        monotonicCache.remove(key)
    }

    fun clearMonotonicCache() {
        monotonicCache.clear()
    }

    private fun pruneMonotonicCacheOverflow() {
        val excess = monotonicCache.size - MAX_MONOTONIC_CACHE_ENTRIES
        if (excess <= 0) return
        val iter = monotonicCache.keys.iterator()
        var removed = 0
        while (iter.hasNext() && removed < excess + 32) {
            iter.next()
            iter.remove()
            removed++
        }
    }

    /**
     * Stateful one-way ratchet wrapper around [evaluateTick] keyed by signal/setup id [key].
     * Guarantees that across live tick fluctuations (LTP moving up and down), the returned
     * `effectiveStop` and `bestPrice` NEVER loosen:
     * - LONG: stop only moves UP (never drops when LTP dips).
     * - SHORT: stop only moves DOWN (never rises when LTP bounces).
     */
    fun evaluateMonotonic(
        key: String,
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
        prevBestPrice: Double? = null,
        armedAtMillis: Long = 0L,
        minArmToTriggerGapMillis: Long = SignalTimingConfig.minArmToTriggerGapMillis,
        canTrigger: Boolean = true
    ): SignalStopProgress {
        val baseStop = if (initialStop > 0.0) initialStop else currentStop
        val sanitizedPrevTriggered = sanitizeTriggeredAt(prevTriggeredAtMillis, armedAtMillis)
        var result: SignalStopProgress? = null
        monotonicCache.compute(key) { _, existing ->
            val reusable = existing?.takeIf {
                it.isLong == isLong &&
                    abs(it.entry - entry) <= EPS &&
                    abs(it.initialStop - baseStop) <= EPS &&
                    // Do not carry trigger/progress state across a re-arm with a new armed timestamp.
                    (armedAtMillis <= 0L || it.armedAtMillis <= 0L || it.armedAtMillis == armedAtMillis) &&
                    // Never reuse a cached trigger timestamp that is at or before the current arm time.
                    (armedAtMillis <= 0L || it.progress.triggeredAtMillis == null || it.progress.triggeredAtMillis > armedAtMillis)
            }?.progress

            val mergedStop = if (reusable != null) {
                if (isLong) maxOf(currentStop, reusable.effectiveStop) else minOf(currentStop, reusable.effectiveStop)
            } else {
                currentStop
            }
            val mergedBest = when {
                prevBestPrice == null -> reusable?.bestPrice
                reusable?.bestPrice == null -> prevBestPrice
                isLong -> maxOf(prevBestPrice, reusable.bestPrice)
                else -> minOf(prevBestPrice, reusable.bestPrice)
            }
            val cachedTriggered = sanitizeTriggeredAt(reusable?.triggeredAtMillis, armedAtMillis)
            val mergedTriggeredAt = earliestNonNull(sanitizedPrevTriggered, cachedTriggered)
            val mergedBreakEvenAt = earliestNonNull(prevBreakEvenAtMillis, reusable?.breakEvenAtMillis)
            val mergedT1At = earliestNonNull(prevT1ReachedAtMillis, reusable?.t1ReachedAtMillis)

            val computed = evaluateTick(
                entry = entry,
                currentStop = mergedStop,
                initialStop = baseStop,
                target1 = target1,
                isLong = isLong,
                livePrice = livePrice,
                nowMillis = nowMillis,
                prevTriggeredAtMillis = mergedTriggeredAt,
                prevBreakEvenAtMillis = mergedBreakEvenAt,
                prevT1ReachedAtMillis = mergedT1At,
                prevBestPrice = mergedBest,
                armedAtMillis = armedAtMillis,
                minArmToTriggerGapMillis = minArmToTriggerGapMillis,
                canTrigger = canTrigger
            )
            result = computed
            MonotonicEntry(
                entry = entry,
                initialStop = baseStop,
                isLong = isLong,
                armedAtMillis = armedAtMillis,
                progress = computed
            )
        }
        if (monotonicCache.size > MAX_MONOTONIC_CACHE_ENTRIES) {
            pruneMonotonicCacheOverflow()
        }
        return result ?: evaluateTick(
            entry = entry,
            currentStop = currentStop,
            initialStop = baseStop,
            target1 = target1,
            isLong = isLong,
            livePrice = livePrice,
            nowMillis = nowMillis,
            prevTriggeredAtMillis = sanitizedPrevTriggered,
            prevBreakEvenAtMillis = prevBreakEvenAtMillis,
            prevT1ReachedAtMillis = prevT1ReachedAtMillis,
            prevBestPrice = prevBestPrice,
            armedAtMillis = armedAtMillis,
            minArmToTriggerGapMillis = minArmToTriggerGapMillis,
            canTrigger = canTrigger
        )
    }

    /** Drops any persisted or cached trigger timestamp that is not strictly after [armedAtMillis]. */
    private fun sanitizeTriggeredAt(triggeredAtMillis: Long?, armedAtMillis: Long): Long? {
        if (triggeredAtMillis == null) return null
        if (armedAtMillis > 0L && triggeredAtMillis <= armedAtMillis) return null
        return triggeredAtMillis
    }

    private fun earliestNonNull(a: Long?, b: Long?): Long? = when {
        a == null -> b
        b == null -> a
        else -> minOf(a, b)
    }

    /**
     * Evaluates a live price update against a directional signal and returns the ratcheted stop
     * state (never loosening an already-improved stop).
     *
     * When [armedAtMillis] > 0:
     * - Pre-arm or equal-to-arm ticks (`nowMillis <= armedAtMillis`) are ignored completely.
     * - Any existing [prevTriggeredAtMillis] `<= armedAtMillis` is rejected as invalid/stale.
     * - Price touches during the configurable minimum arm-to-trigger gap (default 30s, allowed
     *   30–60s) are ignored; a fresh tick after the gap that still meets the condition triggers.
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
        prevBestPrice: Double? = null,
        armedAtMillis: Long = 0L,
        minArmToTriggerGapMillis: Long = SignalTimingConfig.minArmToTriggerGapMillis,
        canTrigger: Boolean = true
    ): SignalStopProgress {
        val dir = if (isLong) 1.0 else -1.0
        val baseStop = if (initialStop > 0.0) initialStop else currentStop
        val risk = abs(entry - baseStop)
        val reward = dir * (target1 - entry)

        var triggeredAt = sanitizeTriggeredAt(prevTriggeredAtMillis, armedAtMillis)
        var breakEvenAt = prevBreakEvenAtMillis
        var t1ReachedAt = prevT1ReachedAtMillis
        var best = prevBestPrice
        var stop = currentStop

        val preArmTick = armedAtMillis > 0L && nowMillis <= armedAtMillis
        val gapElapsed = SignalTimingConfig.isArmToTriggerGapElapsed(
            armedAtMillis = armedAtMillis,
            nowMillis = nowMillis,
            gapMillis = minArmToTriggerGapMillis
        )

        if (!preArmTick && livePrice != null && livePrice > 0.0) {
            // Trigger as soon as price reaches or crosses entry (or starts within 0.25% of entry).
            val nearOrPastEntry = if (isLong) {
                livePrice >= entry * (1.0 - 0.0025)
            } else {
                livePrice <= entry * (1.0 + 0.0025)
            }
            if (triggeredAt == null && canTrigger && gapElapsed && nearOrPastEntry) {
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

    private val closedAtCache = ConcurrentHashMap<String, Long>()

    /**
     * Persists the first observed close timestamp for [key] so recompositions never overwrite it,
     * and avoids colliding on the exact same instant as [triggeredAtMillis] unless a later tick occurs.
     */
    fun resolveClosedAt(
        key: String,
        isClosed: Boolean,
        triggeredAtMillis: Long?,
        nowMillis: Long = System.currentTimeMillis()
    ): Long? {
        if (!isClosed) {
            closedAtCache.remove(key)
            return null
        }
        val existing = closedAtCache[key]
        if (existing != null) return existing
        if (closedAtCache.size >= MAX_MONOTONIC_CACHE_ENTRIES) {
            val victims = closedAtCache.entries
                .sortedBy { it.value }
                .take(closedAtCache.size - MAX_MONOTONIC_CACHE_ENTRIES + 50)
                .map { it.key }
            victims.forEach { closedAtCache.remove(it) }
        }
        return closedAtCache.computeIfAbsent(key) { nowMillis }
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
        validTillText: String? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): String = buildString {
        append("Armed ${formatIstTimestamp(armedAtMillis, nowMillis)}")
        val trigStr = triggeredAtMillis?.let { formatIstTimestamp(it, nowMillis) }
        val beStr = breakEvenAtMillis?.let { formatIstTimestamp(it, nowMillis) }
        val closeStr = closedAtMillis?.let { formatIstTimestamp(it, nowMillis) }
        trigStr?.let { append(" · Triggered $it") }
        if (beStr != null) {
            if (beStr == trigStr) {
                append(" · SL to cost (at fill)")
            } else {
                append(" · SL to cost $beStr")
            }
        }
        if (closeStr != null) {
            if (closeStr == trigStr) {
                append(" · Closed same bar")
            } else {
                append(" · Closed $closeStr")
            }
        }
        if (!validTillText.isNullOrBlank() && closedAtMillis == null) {
            val formatted = if (
                validTillText.startsWith("Valid", ignoreCase = true) ||
                validTillText.startsWith("Expiry", ignoreCase = true)
            ) validTillText else "Valid till $validTillText"
            append(" · $formatted")
        }
    }
}
