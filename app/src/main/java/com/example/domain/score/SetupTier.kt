package com.example.domain.score

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import java.time.LocalTime

/**
 * How long a setup is given, by horizon.
 *
 * The same read can be a scalp or a positional trade depending only on how much time it is allowed,
 * so the tiers are run in parallel on one signal rather than chosen between.
 */
enum class SetupTier(val label: String) {
    /** Positional. May hold overnight, but only once T1 is booked. */
    TRADE("Trade"),

    /** Entered and closed inside the session. */
    INTRADAY("Intraday"),

    /** Short leash: fifteen minutes to trigger, forty-five in the trade. */
    SCALP("Scalp"),

    /** A limit at a level with confirmation: price must touch it and turn back through it. */
    SNIPER("Sniper"),

    /** Decided near the close, valid through the next session, held up to five. */
    SWING("Swing"),

    /** Expiry-day (0 DTE) high-convexity OTM gamma breakout trade. */
    HERO_ZERO("Hero Zero");

    companion object {
        /** Tiers in the order they are evaluated and shown. */
        val ordered: List<SetupTier> = listOf(TRADE, INTRADAY, SCALP, SNIPER, SWING, HERO_ZERO)
    }
}

/** How a setup is entered. */
enum class EntryType {
    /** Stop order: filled when price trades *through* the trigger in the signal's direction. */
    STOP,

    /** Limit order: filled when price trades *back* to the trigger. */
    LIMIT,

    /** Limit with confirmation: price must touch the level and then turn back through it. */
    CONFIRMED
}

/**
 * The rules one tier plays by.
 *
 * Times are held as minutes **relative to the session close**, not as wall-clock times. The source
 * dashboard hard-coded IST (square off 15:15, arm no later than 15:00), which is right for NSE and
 * wrong for every other segment the app scans: MCX closes at 23:30 and US equities at 16:00 local.
 * Expressed as offsets, one policy table covers all of them, and against a 15:30 close it reproduces
 * the original numbers exactly.
 */
data class TierPolicy(
    /** How long an untriggered setup waits before it expires; null means until the session ends. */
    val waitMinutes: Long?,
    /** How long a triggered setup may be held; null means the time rules below decide. */
    val maxHoldMinutes: Long?,
    /** Must be out by the square-off. */
    val sameDay: Boolean,
    /** No new setup in this tier for this long after one closes. */
    val cooldownMinutes: Long,
    /** Latest a setup may be armed, in minutes before the close. Negative means after it. */
    val armCutoffBeforeCloseMinutes: Long,
    /** Runs the signal must hold its direction before arming. */
    val armRuns: Int,
    /** ...and for how long, so extra manual runs cannot shorten the confirmation. */
    val armHoldMinutes: Long,
    /** Whether a waiting setup is cancelled when the bias goes neutral. */
    val cancelOnFade: Boolean = true,
    /** Profit, in R, that moves the stop to break-even. Null leaves the stop where it is. */
    val breakEvenAtR: Double? = null,
    /**
     * Fraction of the entry-to-T1 distance (e.g. `0.5` = 50% move toward T1) that moves the stop
     * to cost-to-cost (break-even). Null disables T1-progress break-even.
     */
    val breakEvenAtTarget1Fraction: Double? = null,
    /** Square off at the close unless T1 is already booked. */
    val overnightNeedsT1: Boolean = false,
    /** Armed within this many minutes of the close, a setup becomes same-day only. */
    val lateWithinMinutesOfClose: Long? = null,
    /** How long a touched [EntryType.CONFIRMED] level has to turn back. */
    val confirmWaitMinutes: Long? = null,
    /** Block re-arming for this long after an opposite signal cancels a setup. */
    val cancelCooldownMinutes: Long? = null,
    /** Sessions an untriggered setup stays valid for, beyond the one it was armed in. */
    val waitSessions: Int? = null,
    /** Sessions a triggered setup may be held for. */
    val maxSessions: Int? = null,
    /**
     * Whether untriggered setups expire at [SessionTimes.entryCutoffOnExpiry] (45 min before close)
     * on expiry day. Disabled for [SetupTier.HERO_ZERO], which targets late-session gamma moves.
     */
    val expireAtExpiryCutoff: Boolean = true
) {
    /** Latest arming time for a segment whose session closes at [close]. */
    fun armCutoff(close: LocalTime): LocalTime {
        if (armCutoffBeforeCloseMinutes < 0L) {
            val plusMinutes = -armCutoffBeforeCloseMinutes
            val maxSecondsBeforeMidnight = LocalTime.MAX.toSecondOfDay() - close.toSecondOfDay()
            if (plusMinutes * 60L >= maxSecondsBeforeMidnight) {
                return LocalTime.MAX
            }
        }
        return close.minusMinutes(armCutoffBeforeCloseMinutes)
    }

    /** The time from which a setup counts as armed late, or null when the tier has no such rule. */
    fun lateAfter(close: LocalTime): LocalTime? =
        lateWithinMinutesOfClose?.let { close.minusMinutes(it) }

    /**
     * Longest a triggered setup in this tier can be held, in minutes.
     *
     * [maxHoldMinutes] when the tier states one. Otherwise the tier is bounded by sessions rather
     * than by a clock, so it is [maxSessions] of them — and one session when even that is unset,
     * which covers TRADE and INTRADAY: both are out at the close unless T1 is already booked, so a
     * single session is the horizon to plan against rather than an open-ended one.
     *
     * Used by [com.example.domain.options.FnoStructurePlan] to ask whether an option bought for
     * this tier would be held for longer than it has left to live.
     */
    fun holdHorizonMinutes(sessionMinutes: Long): Long =
        maxHoldMinutes ?: ((maxSessions ?: 1).toLong() * sessionMinutes)

    /**
     * True when this tier trails its stop-loss to cost (entry) and the trade has progressed far
     * enough in its favour — either [breakEvenAtR] in R-multiples or [breakEvenAtTarget1Fraction]
     * of the entry-to-T1 distance.
     */
    fun shouldMoveStopToCost(mfeR: Double, target1Progress: Double): Boolean {
        val byR = breakEvenAtR != null && mfeR >= breakEvenAtR
        val byTarget1 = breakEvenAtTarget1Fraction != null && target1Progress >= breakEvenAtTarget1Fraction
        return byR || byTarget1
    }
}

/**
 * Session boundaries a tracker needs, derived from the segment rather than assumed.
 *
 * [squareOff] is fifteen minutes before the close — the last sensible moment to exit a same-day
 * position — and [entryCutoffOnExpiry] is forty-five minutes before it, after which an untriggered
 * expiry-day setup has no time left to work.
 *
 * [close] is the **regular** session close and stays that way now that
 * [com.example.domain.analysis.SessionCalendar] also models pre-open and post-close / extended
 * hours. Every time in here is an exit deadline, and an exit has to happen while there is a book to
 * exit into: a square-off pushed to the end of US after-hours (20:00 ET) or of an NSE closing
 * session (16:00 IST) would be filled against a fraction of the regular-session depth, which is
 * worse than being out on time. The extended boundaries are reachable from
 * [com.example.domain.analysis.SessionCalendar.extendedClose] for callers that want "is the venue
 * still accepting orders"; position management is deliberately not one of them.
 */
data class SessionTimes(
    val close: LocalTime,
    val squareOff: LocalTime,
    val entryCutoffOnExpiry: LocalTime
) {
    companion object {
        private const val SQUARE_OFF_LEAD_MINUTES = 15L
        private const val EXPIRY_ENTRY_LEAD_MINUTES = 45L

        fun forSegment(segment: MarketSegment?): SessionTimes {
            val close = SessionCalendar.sessionClose(segment)
            return SessionTimes(
                close = close,
                squareOff = close.minusMinutes(SQUARE_OFF_LEAD_MINUTES),
                entryCutoffOnExpiry = close.minusMinutes(EXPIRY_ENTRY_LEAD_MINUTES)
            )
        }

        /**
         * Instrument-aware session deadlines derived from the central [SessionCalendar] signal
         * close rules (NSE/BSE cash 15:30, equity F&O 15:45, expiring index deriv 15:30).
         */
        fun forInstrument(
            segment: MarketSegment?,
            instrumentType: InstrumentType = InstrumentType.STOCK,
            isExpiringIndexDerivative: Boolean = false
        ): SessionTimes {
            val close = SessionCalendar.signalSessionClose(
                segment = segment,
                instrumentType = instrumentType,
                isExpiringIndexDerivative = isExpiringIndexDerivative
            )
            return SessionTimes(
                close = close,
                squareOff = close.minusMinutes(SQUARE_OFF_LEAD_MINUTES),
                entryCutoffOnExpiry = close.minusMinutes(EXPIRY_ENTRY_LEAD_MINUTES)
            )
        }
    }
}

/** The tier policy table. */
object TierPolicies {

    private val policies: Map<SetupTier, TierPolicy> = mapOf(
        SetupTier.TRADE to TierPolicy(
            waitMinutes = null,
            maxHoldMinutes = null,
            sameDay = false,
            cooldownMinutes = 30,
            armCutoffBeforeCloseMinutes = 30,
            armRuns = 2,
            armHoldMinutes = 5,
            breakEvenAtR = 0.5,
            breakEvenAtTarget1Fraction = 0.5,
            overnightNeedsT1 = true,
            lateWithinMinutesOfClose = 120
        ),
        SetupTier.INTRADAY to TierPolicy(
            waitMinutes = 60,
            maxHoldMinutes = null,
            sameDay = true,
            cooldownMinutes = 20,
            armCutoffBeforeCloseMinutes = 60,
            armRuns = 2,
            armHoldMinutes = 5
        ),
        SetupTier.SCALP to TierPolicy(
            waitMinutes = 15,
            maxHoldMinutes = 45,
            sameDay = true,
            cooldownMinutes = 10,
            armCutoffBeforeCloseMinutes = 45,
            armRuns = 1,
            armHoldMinutes = 0
        ),
        SetupTier.SNIPER to TierPolicy(
            waitMinutes = 30,
            maxHoldMinutes = 60,
            sameDay = true,
            cooldownMinutes = 10,
            armCutoffBeforeCloseMinutes = 45,
            armRuns = 1,
            armHoldMinutes = 0,
            // A sniper is a level, not a lean: it is not cancelled when the bias cools, only when
            // the signal actually flips. The cooldown then stops it arming the other way at once.
            cancelOnFade = false,
            confirmWaitMinutes = 20,
            cancelCooldownMinutes = 15
        ),
        SetupTier.SWING to TierPolicy(
            waitMinutes = null,
            maxHoldMinutes = null,
            sameDay = false,
            cooldownMinutes = 30,
            // Armed in the last minute of the session, hence a negative lead: swings are decided on
            // the close, not during the day.
            armCutoffBeforeCloseMinutes = -1,
            armRuns = 1,
            armHoldMinutes = 0,
            cancelOnFade = false,
            breakEvenAtR = 0.5,
            breakEvenAtTarget1Fraction = 0.5,
            waitSessions = 1,
            maxSessions = 5
        ),
        SetupTier.HERO_ZERO to TierPolicy(
            waitMinutes = 25,
            maxHoldMinutes = 90,
            sameDay = true,
            cooldownMinutes = 15,
            // Expiry gamma squeezes regularly fire into the last 20-30 minutes before close.
            armCutoffBeforeCloseMinutes = 20,
            armRuns = 1,
            armHoldMinutes = 0,
            breakEvenAtR = 0.5,
            breakEvenAtTarget1Fraction = 0.5,
            expireAtExpiryCutoff = false
        )
    )

    operator fun get(tier: SetupTier): TierPolicy = policies.getValue(tier)

    /** Human-readable validity, for the setup notification. */
    fun validityLabel(tier: SetupTier): String = when (tier) {
        SetupTier.TRADE -> "until the close today"
        SetupTier.INTRADAY -> "60 min to trigger · square-off at the close"
        SetupTier.SCALP -> "15 min to trigger · max hold 45 min"
        SetupTier.SNIPER -> "30 min for the touch · max hold 60 min"
        SetupTier.SWING -> "next session · hold up to 5 sessions"
        SetupTier.HERO_ZERO -> "0d DTE expiry gamma · 25 min to trigger · square-off at close"
    }
}
