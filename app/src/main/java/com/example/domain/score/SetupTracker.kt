package com.example.domain.score

import com.example.domain.signal.SignalTimingConfig
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * Follows every armed setup from its trigger to its exit, one run at a time.
 *
 * The tracker is driven by polls, not by a tick stream, so between two runs it only knows the range
 * price covered, never the order it covered it in. Every ambiguous interval is therefore resolved
 * **against** the trade: if the trigger and the stop were both touched since the last run, the setup
 * is recorded as a loss. Assuming the favourable order instead would quietly inflate every statistic
 * the tracker produces, which is the one thing a journal must not do.
 *
 * Pure state in, pure state out: no clock, no storage, no Android. The caller supplies `nowMillis`
 * and persists the returned [SymbolState].
 */
object SetupTracker {

    /** Non-directional runs a waiting setup survives before the fade cancels it. */
    const val CANCEL_RUNS = 2

    /** ...and how long that fade must last. */
    const val CANCEL_MINUTES = 5L

    private const val MINUTE_MILLIS = 60_000L

    /** The price range covered since the previous run. */
    data class PriceInterval(
        val high: Double,
        val low: Double,
        val spot: Double,
        /** The session's open, when this is the first run of a new session: a gap fills here. */
        val gapOpen: Double? = null,
        /**
         * Fresh high/low observed on THIS run only (excludes carried-over `lastSpot` from a prior
         * poll inside an arm-to-trigger gap), used when evaluating waiting setup triggers.
         */
        val freshHigh: Double = high,
        val freshLow: Double = low
    )

    /** A setup the signal layer is offering this run. Null means the tier has no read. */
    data class Proposal(
        val direction: Int,
        val label: String,
        val trigger: Double,
        val stop: Double,
        val target1: Double,
        val target2: Double,
        val target3: Double,
        val entryType: EntryType = EntryType.STOP,
        val confirmPoints: Double = 0.0,
        /**
         * Which way the bias leans, which may be softer than [direction]. A waiting setup survives
         * while the lean still favours it, so "BUY" relaxing to "watch for a buy" is not a fade.
         */
        val lean: Int = direction,
        val expiryDay: Boolean = false,
        val compositeScore: Int? = null,
        val strength: Int? = null
    )

    /** Per-tier confirmation and cooldown state, plus the one open setup that tier may hold. */
    data class TierState(
        val streakDirection: Int = 0,
        val streakSinceMillis: Long = 0L,
        val streakRuns: Int = 0,
        val streakDay: String = "",
        val fadeSinceMillis: Long? = null,
        val fadeRuns: Int = 0,
        val cooldownUntilMillis: Long? = null,
        val open: TrackedSetup? = null
    )

    /** Everything the tracker remembers about one symbol between runs. */
    data class SymbolState(
        val symbol: String,
        val tiers: Map<SetupTier, TierState> = emptyMap(),
        val lastSpot: Double? = null,
        val lastDay: String = "",
        val lastDayHigh: Double? = null,
        val lastDayLow: Double? = null,
        /** Monotonic counter, so a caller can tell a fresh state from one that has run. */
        val runs: Long = 0L
    ) {
        fun tier(tier: SetupTier): TierState = tiers[tier] ?: TierState()
    }

    /** Something worth telling the user about. */
    sealed interface Event {
        val setup: TrackedSetup

        data class Armed(override val setup: TrackedSetup, val validity: String) : Event

        data class Triggered(override val setup: TrackedSetup) : Event

        /** [target] is 1, 2 or 3. */
        data class TargetBooked(
            override val setup: TrackedSetup,
            val target: Int,
            val price: Double,
            val r: Double
        ) : Event

        data class StopToCost(override val setup: TrackedSetup, val mfe: Double) : Event

        data class OpposingSignal(override val setup: TrackedSetup) : Event

        data class Closed(override val setup: TrackedSetup, val headline: String) : Event
    }

    data class Update(
        val state: SymbolState,
        val events: List<Event>,
        /** Setups that closed on this run. */
        val closed: List<TrackedSetup>
    )

    /**
     * Price range since the previous run.
     *
     * A poll only sees one price, so the range between two polls is the two spots plus whatever the
     * session's own high and low have added. The day's extremes are only folded in when they have
     * actually moved since the last run, otherwise the whole session's range would be re-applied to
     * a setup armed in its last five minutes and every stop would look hit.
     */
    fun interval(
        state: SymbolState,
        nowMillis: Long,
        zone: ZoneId,
        spot: Double,
        dayHigh: Double? = null,
        dayLow: Double? = null,
        dayOpen: Double? = null
    ): Pair<PriceInterval, SymbolState> {
        val today = dateOf(nowMillis, zone).toString()
        val sameDay = state.lastDay == today
        var high = spot
        var low = spot
        val freshHigh = spot
        val freshLow = spot
        if (sameDay && state.lastSpot != null) {
            high = max(high, state.lastSpot)
            low = min(low, state.lastSpot)
        }
        var gapOpen: Double? = null
        if (dayHigh != null && dayLow != null) {
            if (!sameDay) {
                high = max(high, dayHigh)
                low = min(low, dayLow)
                gapOpen = dayOpen
            } else {
                if (state.lastDayHigh != null && dayHigh > state.lastDayHigh) high = max(high, dayHigh)
                if (state.lastDayLow != null && dayLow < state.lastDayLow) low = min(low, dayLow)
            }
        }
        val next = state.copy(
            lastDay = today,
            lastSpot = spot,
            lastDayHigh = dayHigh,
            lastDayLow = dayLow
        )
        return PriceInterval(
            high = high,
            low = low,
            spot = spot,
            gapOpen = gapOpen,
            freshHigh = freshHigh,
            freshLow = freshLow
        ) to next
    }

    /**
     * Advances every open setup through [interval], then arms or cancels from this run's proposals.
     *
     * Order matters and follows the price: a setup is moved through the range it has already
     * travelled, then judged against the clock, and only then reconciled with the new signal. Arming
     * first would let a setup be created and immediately expired by rules about a run it never saw.
     */
    fun update(
        state: SymbolState,
        nowMillis: Long,
        zone: ZoneId,
        times: SessionTimes,
        interval: PriceInterval,
        proposals: Map<SetupTier, Proposal?>,
        expiryDate: LocalDate? = null,
        minArmToTriggerGapMillis: Long = SignalTimingConfig.minArmToTriggerGapMillis,
        canArm: Boolean = true,
        canTrigger: Boolean = true
    ): Update {
        val events = mutableListOf<Event>()
        val closed = mutableListOf<TrackedSetup>()
        val tiers = state.tiers.toMutableMap()

        for (tier in SetupTier.ordered) {
            val outcome = updateTier(
                symbol = state.symbol,
                tier = tier,
                tierState = state.tier(tier),
                nowMillis = nowMillis,
                zone = zone,
                times = times,
                interval = interval,
                proposal = proposals[tier],
                expiryDate = expiryDate,
                minArmToTriggerGapMillis = minArmToTriggerGapMillis,
                canArm = canArm,
                canTrigger = canTrigger
            )
            tiers[tier] = outcome.state
            events += outcome.events
            closed += outcome.closed
        }

        return Update(
            state = state.copy(tiers = tiers, runs = state.runs + 1),
            events = events,
            closed = closed
        )
    }

    // ------------------------------------------------------------------ one tier

    private data class TierOutcome(
        val state: TierState,
        val events: List<Event>,
        val closed: List<TrackedSetup>
    )

    private fun updateTier(
        symbol: String,
        tier: SetupTier,
        tierState: TierState,
        nowMillis: Long,
        zone: ZoneId,
        times: SessionTimes,
        interval: PriceInterval,
        proposal: Proposal?,
        expiryDate: LocalDate?,
        minArmToTriggerGapMillis: Long,
        canArm: Boolean,
        canTrigger: Boolean
    ): TierOutcome {
        val policy = TierPolicies[tier]
        val events = mutableListOf<Event>()
        val closedList = mutableListOf<TrackedSetup>()
        var open = tierState.open
        var cooldownUntil = tierState.cooldownUntilMillis

        fun record(setup: TrackedSetup) {
            closedList += setup
            events += Event.Closed(setup, headline(setup))
            if (setup.status.isTriggered) {
                cooldownUntil = nowMillis + policy.cooldownMinutes * MINUTE_MILLIS
            }
        }

        // 1. price, then 2. the clock.
        if (open != null) {
            val staleWait = open.status == SetupStatus.WAITING &&
                dateOf(open.armedAtMillis, zone) < dateOf(nowMillis, zone) &&
                policy.waitSessions == null
            if (staleWait) {
                record(closeSetup(open, SetupStatus.EXPIRED, nowMillis, null, "session ended without trigger"))
                open = null
            } else {
                val step = advance(open, interval, nowMillis, policy, minArmToTriggerGapMillis, canTrigger)
                events += step.events
                if (step.closed != null) {
                    record(step.closed)
                    open = null
                } else {
                    open = step.setup
                }
            }
        }

        if (open != null) {
            val step = timeRules(open, nowMillis, zone, times, policy, interval.spot, expiryDate)
            if (step.closed != null) {
                record(step.closed)
                open = null
            } else {
                open = step.setup
            }
        }

        // 3. the new signal: cancel what it contradicts, arm what it confirms.
        val direction = proposal?.direction ?: 0
        val today = dateOf(nowMillis, zone).toString()
        var streakDirection = tierState.streakDirection
        var streakSince = tierState.streakSinceMillis
        var streakRuns = tierState.streakRuns
        var streakDay = tierState.streakDay
        if (streakDirection != direction || streakDay != today || streakSince == 0L) {
            streakDirection = direction
            streakSince = nowMillis
            streakRuns = 0
            streakDay = today
        }
        streakRuns += 1
        val held = nowMillis - streakSince

        var fadeSince = tierState.fadeSinceMillis
        var fadeRuns = tierState.fadeRuns
        val lean = proposal?.lean ?: 0

        if (open != null && open.status == SetupStatus.WAITING) {
            val waiting = open
            if (lean == waiting.direction) {
                fadeSince = null
                fadeRuns = 0
            } else if (fadeSince == null) {
                fadeSince = nowMillis
                fadeRuns = 0
            }
            if (fadeSince != null) fadeRuns += 1

            val flipped = direction != 0 && direction == -waiting.direction
            val faded = policy.cancelOnFade && fadeSince != null && fadeRuns >= CANCEL_RUNS &&
                nowMillis - fadeSince >= CANCEL_MINUTES * MINUTE_MILLIS
            if (flipped) {
                record(closeSetup(waiting, SetupStatus.CANCELLED, nowMillis, null, "opposite signal"))
                open = null
                val cancelCooldown = policy.cancelCooldownMinutes
                if (cancelCooldown != null) {
                    // No instant re-arm the other way: that is how a flip-flop becomes two losses.
                    cooldownUntil = nowMillis + cancelCooldown * MINUTE_MILLIS
                }
            } else if (faded) {
                record(closeSetup(waiting, SetupStatus.CANCELLED, nowMillis, null, "bias turned neutral or opposite"))
                open = null
            }
            if (open == null) {
                fadeSince = null
                fadeRuns = 0
            }
        } else if (open != null && direction != 0 && direction == -open.direction && open.opposingSignalNote == null) {
            // Already in the trade: warn once and leave the levels alone. Closing on a signal flip
            // would override the stop the setup was sized against.
            val warned = open.copy(opposingSignalNote = "opposite signal at ${timeOf(nowMillis, zone)}")
            open = warned
            events += Event.OpposingSignal(warned)
        }

        // Read into a local: `cooldownUntil` is mutated by `record` above, which blocks a smart cast.
        val cooldown = cooldownUntil
        if (canArm &&
            proposal != null &&
            open == null &&
            direction != 0 &&
            streakRuns >= policy.armRuns &&
            held >= policy.armHoldMinutes * MINUTE_MILLIS &&
            (cooldown == null || nowMillis >= cooldown) &&
            timeOf(nowMillis, zone) < policy.armCutoff(times.close)
        ) {
            val armed = arm(symbol, tier, proposal, nowMillis)
            open = armed
            events += Event.Armed(armed, TierPolicies.validityLabel(tier))
        }

        return TierOutcome(
            state = TierState(
                streakDirection = streakDirection,
                streakSinceMillis = streakSince,
                streakRuns = streakRuns,
                streakDay = streakDay,
                fadeSinceMillis = fadeSince,
                fadeRuns = fadeRuns,
                cooldownUntilMillis = cooldownUntil,
                open = open
            ),
            events = events,
            closed = closedList
        )
    }

    private fun arm(symbol: String, tier: SetupTier, p: Proposal, nowMillis: Long): TrackedSetup =
        TrackedSetup(
            id = setupId(symbol, tier, nowMillis),
            symbol = symbol,
            tier = tier,
            direction = if (p.direction > 0) 1 else -1,
            label = p.label,
            trigger = p.trigger,
            stop = p.stop,
            initialStop = p.stop,
            target1 = p.target1,
            target2 = p.target2,
            target3 = p.target3,
            status = SetupStatus.WAITING,
            armedAtMillis = nowMillis,
            entryType = p.entryType,
            confirmPoints = p.confirmPoints,
            expiryDay = p.expiryDay,
            compositeScore = p.compositeScore,
            strength = p.strength
        )

    /** Stable within a run, distinct across runs and tiers. */
    private fun setupId(symbol: String, tier: SetupTier, nowMillis: Long): String =
        "${symbol.lowercase()}-${tier.name.lowercase()}-${nowMillis.toString(36)}"

    // ------------------------------------------------------------------ price

    private data class Step(val setup: TrackedSetup, val events: List<Event>, val closed: TrackedSetup?)

    private fun advance(
        setup: TrackedSetup,
        interval: PriceInterval,
        nowMillis: Long,
        policy: TierPolicy,
        minArmToTriggerGapMillis: Long = SignalTimingConfig.minArmToTriggerGapMillis,
        canTrigger: Boolean = true
    ): Step {
        var su = setup
        val events = mutableListOf<Event>()
        val long = setup.isLong
        val hi = interval.high
        val lo = interval.low
        val freshHi = interval.freshHigh
        val freshLo = interval.freshLow

        /** Price reached [level] in the trade's favour across the interval. */
        fun favoured(level: Double): Boolean = if (long) hi >= level else lo <= level

        /** Price reached [level] against the trade across the interval. */
        fun against(level: Double): Boolean = if (long) lo <= level else hi >= level

        /** Fresh tick/candle check used strictly for waiting setup triggers after the arm gap. */
        fun freshFavoured(level: Double): Boolean = if (long) freshHi >= level else freshLo <= level
        fun freshAgainst(level: Double): Boolean = if (long) freshLo <= level else freshHi >= level

        /** An overnight gap through a level fills at the open, not at the level. */
        fun fillPrice(level: Double): Double {
            val open = interval.gapOpen ?: return level
            val gappedThrough = if (long) open <= level else open >= level
            return if (gappedThrough) open else level
        }

        fun closing(status: SetupStatus, price: Double?, note: String = ""): Step =
            Step(su, events, closeSetup(su, status, nowMillis, price, note))

        // Enforce session gate and configurable minimum arm-to-trigger gap (default 30s, 30–60s).
        // Ignore all price touches during the gap (and outside the trading session) so nothing
        // triggers or latches a pre-gap/in-gap touch; only a fresh tick/candle after the gap triggers.
        if (su.status == SetupStatus.WAITING) {
            if (!canTrigger || !SignalTimingConfig.isArmToTriggerGapElapsed(su.armedAtMillis, nowMillis, minArmToTriggerGapMillis)) {
                return Step(su, events, null)
            }
        }

        // --- limit and confirmed entries: price has to come back to the level ---
        if (su.status == SetupStatus.WAITING && su.entryType != EntryType.STOP) {
            val confirm = su.confirmPoints
            if (su.touchedAtMillis == null) {
                if (!freshAgainst(su.trigger)) {
                    return if (freshFavoured(su.target2)) {
                        closing(SetupStatus.EXPIRED, null, "ran to target without coming back to the entry")
                    } else {
                        Step(su, events, null)
                    }
                }
                su = su.copy(touchedAtMillis = nowMillis)
                if (confirm <= 0.0) {
                    return fill(su, nowMillis, su.trigger, events, { freshAgainst(it) }, { fillPrice(it) }, "")
                }
                return if (freshAgainst(su.stop)) {
                    closing(SetupStatus.INVALIDATED, null, "price ran straight through the level — no entry")
                } else {
                    Step(su, events, null)
                }
            }
            if (freshAgainst(su.stop)) {
                return closing(SetupStatus.INVALIDATED, null, "level broke before price turned — no entry")
            }
            // The turn-back is judged from this run's price, not from the range: the range would
            // also contain the move that went on to break the level.
            if ((interval.spot - su.trigger) * su.direction >= confirm) {
                val entry = su.trigger + su.direction * confirm
                return fill(
                    su, nowMillis, entry, events,
                    { freshAgainst(it) }, { fillPrice(it) },
                    "turned back from the level"
                )
            }
            return Step(su, events, null)
        }

        // --- stop entries ---
        var justTriggered = false
        if (su.status == SetupStatus.WAITING) {
            val hitTrigger = freshFavoured(su.trigger)
            val hitStop = freshAgainst(su.stop)
            if (hitStop && !hitTrigger) {
                return closing(SetupStatus.INVALIDATED, null, "stop level reached before the trigger")
            }
            if (!hitTrigger) return Step(su, events, null)
            su = su.copy(status = SetupStatus.ACTIVE, triggeredAtMillis = nowMillis)
            justTriggered = true
            events += Event.Triggered(su)
            if (hitStop) {
                return closing(
                    SetupStatus.LOSS,
                    fillPrice(su.stop),
                    "trigger and stop touched in the same interval — worst case assumed"
                )
            }
        }

        val favouredExtreme = if (long) hi else lo
        if (!justTriggered) {
            val adverseExtreme = if (long) lo else hi
            su = su.copy(
                mfe = round2(max(su.mfe, su.rAt(favouredExtreme))),
                mae = round2(min(su.mae, su.rAt(adverseExtreme)))
            )
        }

        if (su.status == SetupStatus.ACTIVE) {
            if (against(su.stop)) {
                return if (su.breakEvenAtMillis != null) {
                    closing(SetupStatus.STOPPED_AT_COST, fillPrice(su.stop), "stopped at cost after the break-even move")
                } else {
                    closing(SetupStatus.LOSS, fillPrice(su.stop))
                }
            }
            if (favoured(su.target1)) {
                val bestOnT1 = if (long) max(su.target1, hi) else min(su.target1, lo)
                val mfeAtT1 = round2(max(su.mfe, su.rAt(bestOnT1)))
                val atT1Base = su.copy(status = SetupStatus.AT_T1, t1AtMillis = nowMillis, mfe = mfeAtT1)
                su = atT1Base.copy(stop = trailedStopAfterT1(atT1Base, bestOnT1))
                events += Event.TargetBooked(su, 1, su.target1, su.rAt(su.target1))
                if (!justTriggered && against(su.trigger)) {
                    return closing(
                        SetupStatus.STOPPED_AT_COST,
                        su.trigger,
                        "T1 and the entry touched in the same interval — worst case assumed"
                    )
                }
                return ladderFromT1(su, events, nowMillis, bestOnT1) { favoured(it) }
            }
            if (!justTriggered && su.breakEvenAtMillis == null) {
                val t1R = su.rAt(su.target1)
                val bestT1Progress = max(
                    su.target1ProgressAt(favouredExtreme),
                    if (t1R > 1e-9) su.mfe / t1R else 0.0
                )
                if (policy.shouldMoveStopToCost(mfeR = su.mfe, target1Progress = bestT1Progress)) {
                    // Takes effect from the NEXT run: the order of moves inside this interval is unknown,
                    // so the stop cannot be credited with a fill it may not have had.
                    su = su.copy(stop = su.trigger, breakEvenAtMillis = nowMillis)
                    events += Event.StopToCost(su, su.mfe)
                }
            }
            return Step(su, events, null)
        }

        if (su.status == SetupStatus.AT_T1) {
            if (against(su.stop)) {
                return closing(
                    SetupStatus.STOPPED_AT_COST,
                    fillPrice(su.stop),
                    "remainder stopped on 0.5R trailing stop"
                )
            }
            return ladderFromT1(su, events, nowMillis, favouredExtreme) { favoured(it) }
        }

        if (su.status == SetupStatus.AT_T2) {
            if (against(su.stop)) {
                return closing(
                    SetupStatus.STOPPED_AT_T1,
                    fillPrice(su.stop),
                    "runner stopped on 0.5R trailing stop"
                )
            }
            if (favoured(su.target3)) return closing(SetupStatus.WIN, su.target3)
            su = su.copy(stop = trailedStopAfterT1(su, favouredExtreme))
            return Step(su, events, null)
        }

        return Step(su, events, null)
    }

    /**
     * Books T2 and then T3 if the interval reached them, while trailing the protective stop
     * [POST_T1_TRAIL_R] (0.5R) behind the best price reached (never loosening, and never worse
     * than entry after T1 or T1 after T2).
     */
    private fun ladderFromT1(
        setup: TrackedSetup,
        events: MutableList<Event>,
        nowMillis: Long,
        bestPrice: Double,
        favoured: (Double) -> Boolean
    ): Step {
        var su = setup.copy(stop = trailedStopAfterT1(setup, bestPrice))
        if (!favoured(su.target2)) return Step(su, events, null)
        val atT2 = su.copy(status = SetupStatus.AT_T2, t2AtMillis = nowMillis)
        su = atT2.copy(stop = trailedStopAfterT1(atT2, bestPrice))
        events += Event.TargetBooked(su, 2, su.target2, su.rAt(su.target2))
        if (!favoured(su.target3)) return Step(su, events, null)
        return Step(su, events, closeSetup(su, SetupStatus.WIN, nowMillis, su.target3, ""))
    }

    /**
     * Fills a limit or confirmed entry at [price] and carries the ladder with it, so the targets keep
     * the point distances they were sized at rather than shrinking toward a better entry.
     *
     * The stop does not move, so a better entry buys a wider stop and a smaller R — which is what
     * actually happened, and leaves the recorded R honest.
     */
    private fun fill(
        setup: TrackedSetup,
        nowMillis: Long,
        price: Double,
        events: MutableList<Event>,
        against: (Double) -> Boolean,
        fillPrice: (Double) -> Double,
        note: String
    ): Step {
        val shift = price - setup.trigger
        var su = setup.copy(
            level = setup.level ?: setup.trigger,
            trigger = price,
            target1 = setup.target1 + shift,
            target2 = setup.target2 + shift,
            target3 = setup.target3 + shift,
            status = SetupStatus.ACTIVE,
            triggeredAtMillis = nowMillis
        )
        events += Event.Triggered(su)
        if (note.isBlank() && against(su.stop)) {
            return Step(
                su,
                events,
                closeSetup(
                    su,
                    SetupStatus.LOSS,
                    nowMillis,
                    fillPrice(su.stop),
                    "entry and stop touched in the same interval — worst case assumed"
                )
            )
        }
        // The order of moves inside the fill interval is unknown, so targets count from the next run.
        return Step(su, events, null)
    }

    // ------------------------------------------------------------------ the clock

    private fun timeRules(
        setup: TrackedSetup,
        nowMillis: Long,
        zone: ZoneId,
        times: SessionTimes,
        policy: TierPolicy,
        spot: Double,
        expiryDate: LocalDate?
    ): Step {
        val now = timeOf(nowMillis, zone)
        val today = dateOf(nowMillis, zone)
        val armedDate = dateOf(setup.armedAtMillis, zone)
        var su = setup

        fun closing(status: SetupStatus, price: Double?, note: String): Step =
            Step(su, emptyList(), closeSetup(su, status, nowMillis, price, note))

        // A swing waits across sessions, so it is not expired by the day simply ending.
        if (su.status == SetupStatus.WAITING && policy.waitSessions != null) {
            if (today > armedDate) {
                // The first session seen after arming is the one it is valid in; counting calendar
                // days instead would spend a Friday setup's validity on the weekend.
                if (su.sessions.isEmpty()) su = su.copy(sessions = listOf(today.toString()))
                val validThrough = su.sessions.first()
                if (today.toString() > validThrough || now >= times.close) {
                    return closing(SetupStatus.EXPIRED, null, "not triggered in the next session")
                }
            }
            return Step(su, emptyList(), null)
        }

        if (su.status == SetupStatus.WAITING) {
            if (su.expiryDay && policy.expireAtExpiryCutoff && now >= times.entryCutoffOnExpiry) {
                return closing(SetupStatus.EXPIRED, null, "expiry day — too late to enter")
            }
            val touched = su.touchedAtMillis
            val confirmWait = policy.confirmWaitMinutes
            val wait = policy.waitMinutes
            if (touched != null && confirmWait != null) {
                if (nowMillis - touched >= confirmWait * MINUTE_MILLIS) {
                    return closing(SetupStatus.EXPIRED, null, "touched the level but never turned back")
                }
            } else if (wait != null && nowMillis - su.armedAtMillis >= wait * MINUTE_MILLIS) {
                return closing(SetupStatus.EXPIRED, null, "not triggered within $wait min")
            }
            if (policy.sameDay && now >= times.squareOff) {
                return closing(SetupStatus.EXPIRED, null, "not triggered before the square-off")
            }
            if (now >= times.close || armedDate < today) {
                return closing(SetupStatus.EXPIRED, null, "session ended without trigger")
            }
            return Step(su, emptyList(), null)
        }

        val triggeredAt = su.triggeredAtMillis ?: su.armedAtMillis

        val maxSessions = policy.maxSessions
        if (maxSessions != null) {
            if (today.toString() !in su.sessions) su = su.copy(sessions = su.sessions + today.toString())
            if (su.sessions.size >= maxSessions && now >= times.squareOff) {
                return closing(SetupStatus.TIME, spot, "max hold $maxSessions sessions")
            }
            return Step(su, emptyList(), null)
        }

        val maxHold = policy.maxHoldMinutes
        if (maxHold != null && nowMillis - triggeredAt >= maxHold * MINUTE_MILLIS) {
            return closing(SetupStatus.TIME, spot, "max hold $maxHold min")
        }
        if ((policy.sameDay || su.expiryDay) && (now >= times.squareOff || armedDate < today)) {
            val note = if (su.expiryDay) "expiry-day square-off" else "square-off at ${times.squareOff}"
            return closing(SetupStatus.TIME, spot, note)
        }
        val lateAfter = policy.lateAfter(times.close)
        if (lateAfter != null && timeOf(su.armedAtMillis, zone) >= lateAfter && now >= times.squareOff) {
            // Armed close to the bell: there was never enough session left to reach T1, so it was a
            // same-day trade whatever its tier says.
            return closing(SetupStatus.TIME, spot, "square-off — armed late, same-day only")
        }
        if (policy.overnightNeedsT1 && now >= times.squareOff && su.t1AtMillis == null) {
            // A position held overnight with nothing booked gives back the whole move on a gap.
            return closing(SetupStatus.TIME, spot, "square-off — no overnight hold without T1")
        }
        if (expiryDate != null && !today.isBefore(expiryDate) && now >= times.squareOff) {
            return closing(SetupStatus.TIME, spot, "contract expiry square-off")
        }
        return Step(su, emptyList(), null)
    }

    // ------------------------------------------------------------------ helpers

    private fun closeSetup(
        setup: TrackedSetup,
        status: SetupStatus,
        nowMillis: Long,
        price: Double?,
        note: String
    ): TrackedSetup = setup.copy(
        status = status,
        closedAtMillis = nowMillis,
        exitPrice = price?.let { round2(it) },
        resultR = if (status.isTriggered && price != null) round2(setup.resultRFor(price)) else 0.0,
        note = note
    )

    /** One line describing a close, for a notification or a log row. */
    fun headline(setup: TrackedSetup): String {
        val r = String.format(java.util.Locale.US, "%+.2f", setup.resultR)
        val points = round(setup.resultR * setup.riskDistance).toInt()
        val what = when (setup.status) {
            SetupStatus.WIN -> "T3 hit — win"
            SetupStatus.STOPPED_AT_T1 ->
                if (setup.exitPrice != null && setup.direction * (setup.exitPrice - setup.target1) > 1e-6) {
                    "Runner stopped on 0.5R trail"
                } else {
                    "Runner stopped at T1"
                }
            SetupStatus.STOPPED_AT_COST -> when {
                setup.t1AtMillis == null -> "Stopped at cost"
                setup.exitPrice != null && setup.direction * (setup.exitPrice - setup.trigger) > 1e-6 ->
                    "Remainder stopped on 0.5R trail"
                else -> "Remainder stopped at the entry"
            }
            SetupStatus.LOSS -> "Stop hit — loss"
            SetupStatus.TIME -> "Time exit"
            SetupStatus.EXPIRED -> "Expired"
            SetupStatus.INVALIDATED -> "Invalidated"
            SetupStatus.CANCELLED -> "Cancelled"
            SetupStatus.WAITING, SetupStatus.ACTIVE, SetupStatus.AT_T1, SetupStatus.AT_T2 -> "Open"
        }
        return if (setup.status.isTriggered) {
            "${setup.title}: $what (${r}R · ${if (points >= 0) "+" else ""}$points pts)"
        } else {
            "${setup.title} setup ${what.lowercase()}" + if (setup.note.isBlank()) "" else " — ${setup.note}"
        }
    }

    /** Wins, losses and net R over a set of closed setups, for a tier or a day. */
    data class Tally(val wins: Int, val losses: Int, val scratches: Int, val netR: Double) {
        val triggered: Int get() = wins + losses + scratches
        val label: String
            get() = buildString {
                append("${wins}W ${losses}L")
                if (scratches > 0) append(" ${scratches}BE")
                append(String.format(java.util.Locale.US, " · %+.2fR", netR))
            }
    }

    fun tally(setups: List<TrackedSetup>): Tally {
        val triggered = setups.filter { it.status.isTriggered }
        var wins = 0
        var losses = 0
        var scratches = 0
        for (s in triggered) {
            when {
                // An exit within a tenth of an R of flat is neither a win nor a loss; calling it
                // either would flatter or punish a tier for noise.
                abs(s.resultR) < 0.1 -> scratches++
                s.resultR > 0 -> wins++
                else -> losses++
            }
        }
        return Tally(wins, losses, scratches, round2(triggered.sumOf { it.resultR }))
    }

    /** Distance behind best price (in R multiples) for the post-T1 trailing stop across all tiers. */
    const val POST_T1_TRAIL_R: Double = 0.5

    /**
     * Computes the post-T1 trailing stop placed [POST_T1_TRAIL_R] (0.5R) behind the best favourable
     * price reached so far. Never loosens [TrackedSetup.stop], and never sits worse than entry
     * after T1 (or T1 after T2).
     */
    internal fun trailedStopAfterT1(setup: TrackedSetup, bestPrice: Double): Double {
        val bestFromMfe = setup.trigger + setup.direction * setup.mfe * setup.riskDistance
        val peak = tighterStop(bestPrice, bestFromMfe, setup.direction)
        val trailDist = POST_T1_TRAIL_R * setup.riskDistance
        val candidate = round2(peak - setup.direction * trailDist)
        val floor = if (setup.t2AtMillis != null) {
            tighterStop(setup.trigger, setup.target1, setup.direction)
        } else {
            setup.trigger
        }
        val withFloor = tighterStop(candidate, floor, setup.direction)
        return tighterStop(setup.stop, withFloor, setup.direction)
    }

    private fun tighterStop(a: Double, b: Double, direction: Int): Double =
        if (direction > 0) max(a, b) else min(a, b)

    private fun round2(x: Double): Double = round(x * 100.0) / 100.0

    private fun dateOf(millis: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    private fun timeOf(millis: Long, zone: ZoneId): LocalTime =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalTime().withNano(0)
}
