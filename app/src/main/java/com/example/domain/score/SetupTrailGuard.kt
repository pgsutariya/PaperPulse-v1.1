package com.example.domain.score

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Prevents live tick storms and Room Flow feedback loops when trailing stops on open setups.
 *
 * Guarantees per setup ID:
 * - At most one in-flight Room write at a time.
 * - Sub-tick jitter (< 0.5% of 1R or < 1e-4) never triggers redundant SQLite writes.
 * - Consecutive trail writes for the same setup are rate-limited by [minIntervalMs].
 * - Internal tracking maps prune closed setup IDs via [retainOpenIds].
 */
class SetupTrailGuard(
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS
) {
    private val inFlightIds = ConcurrentHashMap.newKeySet<String>()
    private val lastAttemptedStop = ConcurrentHashMap<String, Double>()
    private val lastTrailMillis = ConcurrentHashMap<String, Long>()

    fun tryAcquireTrail(
        setup: TrackedSetup,
        candidateStop: Double,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (!candidateStop.isFinite() || candidateStop <= 0.0) return false
        val risk = abs(setup.trigger - setup.initialStop).coerceAtLeast(1e-6)
        val minStep = maxOf(1e-4, risk * 0.005)
        if (setup.direction * (candidateStop - setup.stop) <= minStep) return false

        val prevAttempt = lastAttemptedStop[setup.id]
        if (prevAttempt != null && setup.direction * (candidateStop - prevAttempt) <= minStep) {
            return false
        }
        val prevAt = lastTrailMillis[setup.id] ?: 0L
        if (nowMillis - prevAt < minIntervalMs) return false

        if (!inFlightIds.add(setup.id)) return false
        lastAttemptedStop[setup.id] = candidateStop
        lastTrailMillis[setup.id] = nowMillis
        return true
    }

    fun finishTrail(setupId: String, succeeded: Boolean) {
        inFlightIds.remove(setupId)
        if (!succeeded) {
            lastAttemptedStop.remove(setupId)
            lastTrailMillis.remove(setupId)
        }
    }

    fun retainOpenIds(openIds: Set<String>) {
        if (lastAttemptedStop.isNotEmpty()) {
            lastAttemptedStop.keys.retainAll(openIds)
        }
        if (lastTrailMillis.isNotEmpty()) {
            lastTrailMillis.keys.retainAll(openIds)
        }
    }

    fun trackedCount(): Int = lastAttemptedStop.size

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS: Long = 1_500L
    }
}
