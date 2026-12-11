package com.example.domain.score

import kotlin.math.abs

/** Where a tracked setup stands. */
enum class SetupStatus(val isOpen: Boolean, val isTriggered: Boolean) {
    /** Armed, waiting for the trigger. */
    WAITING(isOpen = true, isTriggered = false),

    /** In the trade, nothing booked. */
    ACTIVE(isOpen = true, isTriggered = true),

    /** T1 booked, stop moved to the entry. */
    AT_T1(isOpen = true, isTriggered = true),

    /** T2 booked, stop moved to T1, the runner is still out. */
    AT_T2(isOpen = true, isTriggered = true),

    /** The runner reached the final target. */
    WIN(isOpen = false, isTriggered = true),

    /** The runner was stopped at T1 after T2 was booked. Still a profit. */
    STOPPED_AT_T1(isOpen = false, isTriggered = true),

    /** The remainder was stopped at the entry after T1 was booked. */
    STOPPED_AT_COST(isOpen = false, isTriggered = true),

    /** The original stop was hit. */
    LOSS(isOpen = false, isTriggered = true),

    /** Closed by a time rule — square-off or max hold — wherever price happened to be. */
    TIME(isOpen = false, isTriggered = true),

    /** Never triggered before its time ran out. */
    EXPIRED(isOpen = false, isTriggered = false),

    /** The stop level broke before the entry filled, so there was no trade. */
    INVALIDATED(isOpen = false, isTriggered = false),

    /** The signal faded or flipped before the trigger. */
    CANCELLED(isOpen = false, isTriggered = false)
}

/**
 * One setup being followed from the moment it is armed to the moment it closes.
 *
 * Prices are plain doubles in the instrument's own units; [direction] is +1 for a long and -1 for a
 * short, so every comparison can be written once instead of twice.
 */
data class TrackedSetup(
    val id: String,
    val symbol: String,
    val tier: SetupTier,
    val direction: Int,
    val label: String,
    /** The entry. On a filled limit this is the price actually paid, not the level. */
    val trigger: Double,
    /** The live stop, which moves as targets are booked. */
    val stop: Double,
    /** The stop as armed. Risk, and therefore every R, is measured against this one. */
    val initialStop: Double,
    val target1: Double,
    val target2: Double,
    val target3: Double,
    val status: SetupStatus = SetupStatus.WAITING,
    val armedAtMillis: Long,
    val triggeredAtMillis: Long? = null,
    val t1AtMillis: Long? = null,
    val t2AtMillis: Long? = null,
    val closedAtMillis: Long? = null,
    /** When a [EntryType.CONFIRMED] level was first touched. */
    val touchedAtMillis: Long? = null,
    /** When the stop was moved to the entry by the break-even rule. */
    val breakEvenAtMillis: Long? = null,
    val entryType: EntryType = EntryType.STOP,
    /** Points price must turn back through the level before a [EntryType.CONFIRMED] entry fills. */
    val confirmPoints: Double = 0.0,
    /** The level originally quoted, kept when a fill shifts [trigger]. */
    val level: Double? = null,
    val expiryDay: Boolean = false,
    /** Best excursion in R since the entry. */
    val mfe: Double = 0.0,
    /** Worst excursion in R since the entry. */
    val mae: Double = 0.0,
    val exitPrice: Double? = null,
    val resultR: Double = 0.0,
    val note: String = "",
    /** Session dates this setup has been held through, for the swing tier's session cap. */
    val sessions: List<String> = emptyList(),
    /** Set once when an opposite signal arrives mid-trade, so it is only warned about once. */
    val opposingSignalNote: String? = null,
    val compositeScore: Int? = null,
    val strength: Int? = null
) {
    /** Distance from entry to the original stop: one R. */
    val riskDistance: Double get() = abs(trigger - initialStop)

    /** How far [price] is from the entry, in R, signed by the trade's direction. */
    fun rAt(price: Double): Double {
        val risk = riskDistance
        return if (risk <= 0.0) 0.0 else direction * (price - trigger) / risk
    }

    /**
     * Signed progress of [price] from [trigger] toward [target1] (`0.5` = 50% of the move to T1,
     * `1.0` = T1 reached).
     */
    fun target1ProgressAt(price: Double): Double {
        val targetDist = abs(target1 - trigger)
        return if (targetDist <= 1e-9) 0.0 else direction * (price - trigger) / targetDist
    }

    /** True once the live stop-loss has been moved to entry (cost-to-cost) or beyond. */
    val isStopAtCostOrBetter: Boolean
        get() = breakEvenAtMillis != null ||
            t1AtMillis != null ||
            t2AtMillis != null ||
            (status.isTriggered && direction * (stop - trigger) >= -1e-9)

    /** True when [price] is at or beyond [level] in the trade's favour. */
    fun reached(level: Double, price: Double): Boolean =
        if (direction > 0) price >= level else price <= level

    /** True when [price] is at or beyond [level] against the trade. */
    fun breached(level: Double, price: Double): Boolean =
        if (direction > 0) price <= level else price >= level

    /**
     * Net result in R for an exit at [price].
     *
     * The position is booked in three parts — half at T1, a quarter at T2, a quarter running to T3 —
     * so the result depends on how far up the ladder it got before this exit. Weighting each leg is
     * the whole point of a ladder: a trade that books T1 and is then stopped at cost is not a
     * scratch, and reporting it as one would make the tier look worse than it trades.
     */
    fun resultRFor(price: Double): Double = when {
        t1AtMillis == null -> rAt(price)
        t2AtMillis == null -> 0.5 * rAt(target1) + 0.5 * rAt(price)
        else -> 0.5 * rAt(target1) + 0.25 * rAt(target2) + 0.25 * rAt(price)
    }

    val isLong: Boolean get() = direction > 0

    /** "Trade BUY" / "Scalp SELL", with the tier's own name not repeated by the label. */
    val title: String
        get() {
            val prefix = tier.label
            val trimmed = if (label.uppercase().startsWith(prefix.uppercase() + " ")) {
                label.substring(prefix.length + 1)
            } else {
                label
            }
            return if (trimmed.isBlank()) prefix else "$prefix $trimmed"
        }
}
