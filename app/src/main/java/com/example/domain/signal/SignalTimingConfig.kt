package com.example.domain.signal

/**
 * Single central configuration for signal arm-to-trigger timing.
 *
 * Enforces a configurable minimum gap between when a signal/setup is armed and the earliest
 * instant a fresh market tick or candle may trigger it. Kept in memory with strict clamping so no
 * database schema or persistence format change is required.
 */
object SignalTimingConfig {

    const val DEFAULT_MIN_ARM_TO_TRIGGER_SECONDS: Long = 30L
    const val MIN_ARM_TO_TRIGGER_SECONDS: Long = 30L
    const val MAX_ARM_TO_TRIGGER_SECONDS: Long = 60L

    private const val MILLIS_PER_SECOND = 1_000L

    @Volatile
    var minArmToTriggerSeconds: Long = DEFAULT_MIN_ARM_TO_TRIGGER_SECONDS
        private set

    val minArmToTriggerGapMillis: Long
        get() = minArmToTriggerSeconds * MILLIS_PER_SECOND

    /** Updates the configured minimum arm-to-trigger gap, clamped to [30, 60] seconds. */
    fun setMinArmToTriggerSeconds(seconds: Long) {
        minArmToTriggerSeconds = seconds.coerceIn(MIN_ARM_TO_TRIGGER_SECONDS, MAX_ARM_TO_TRIGGER_SECONDS)
    }

    /** Resets the configured minimum arm-to-trigger gap back to the 30-second default. */
    fun resetToDefault() {
        minArmToTriggerSeconds = DEFAULT_MIN_ARM_TO_TRIGGER_SECONDS
    }

    /** Clamps any supplied millisecond gap into the allowed [30s, 60s] range. */
    fun coerceGapMillis(gapMillis: Long): Long = gapMillis.coerceIn(
        MIN_ARM_TO_TRIGGER_SECONDS * MILLIS_PER_SECOND,
        MAX_ARM_TO_TRIGGER_SECONDS * MILLIS_PER_SECOND
    )

    /**
     * Returns true strictly when [nowMillis] is at or after [armedAtMillis] plus the coerced
     * [gapMillis] (guaranteed in [30s, 60s] and always strictly greater than [armedAtMillis]).
     */
    fun isArmToTriggerGapElapsed(
        armedAtMillis: Long,
        nowMillis: Long,
        gapMillis: Long = minArmToTriggerGapMillis
    ): Boolean {
        if (armedAtMillis <= 0L) return true
        if (nowMillis <= armedAtMillis) return false
        return nowMillis - armedAtMillis >= coerceGapMillis(gapMillis)
    }
}
