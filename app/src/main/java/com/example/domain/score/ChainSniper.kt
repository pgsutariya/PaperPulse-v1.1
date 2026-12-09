package com.example.domain.score

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Produces the one proposal the [SetupTier.SNIPER] tier was built for and never received.
 *
 * Every other tier is fed by [SetupProposals.fromSignals], which maps a pattern signal onto a
 * horizon. SNIPER does not fit that shape: its policy describes a *level* rather than a lean —
 * [EntryType.CONFIRMED], thirty minutes for the touch, `cancelOnFade = false` — so a pattern that
 * fires on a breakout is the wrong input. Until now `tierFor` could never return SNIPER, so the
 * tier existed in the table, in the UI and in the journal, and was always empty.
 *
 * The right input is the option chain. An open-interest wall is a price level with money defending
 * it: the strike where writers have the most to lose is where they are most likely to push back.
 * That is a limit-with-confirmation entry by construction — wait for price to come back to the
 * wall, and take the trade only once it turns away from it.
 *
 * So a sniper here is: **buy the put wall when the chain is bullish, sell the call wall when it is
 * bearish, and target the opposite wall.** Pure functions over a [CompositeScore]; no clock, no
 * repository, no Android.
 */
object ChainSniper {

    /**
     * Minimum |score| to arm a sniper.
     *
     * Deliberately stricter than [SetupProposals.MIN_SCORE_FOR_CONFLUENCE], which is the bar for
     * *annotating* a pattern setup with the chain's opinion. This is the bar for the chain being
     * the entire thesis, with no pattern behind it, so it sits at the engine's own BULLISH /
     * BEARISH boundary plus a margin.
     */
    const val MIN_SCORE = 30

    /**
     * Factors that must have a view at all before a level is armed.
     *
     * The score is a weighted mean, so two opinionated factors out of five can carry it past
     * [MIN_SCORE] while the other three sit neutral. That is a thin read to trade a level on with
     * no pattern behind it; three is a majority of the panel actually having a view.
     */
    const val MIN_OPINIONATED_FACTORS = 3

    /**
     * How many of those factors may point the other way.
     *
     * This replaced a gate on [CompositeScore.strength], which was a mistake worth recording.
     * Strength is `0.6·|score| + 0.4·agreement%`, so requiring `strength >= 50` imposed an
     * agreement requirement that moved with the score — 4 of 5 factors at a score of 30, but only
     * 2 of 5 at a score of 60 — and, worse, one that broke on the denominator. With the skew
     * baseline still unbuilt only four factors vote, 80% of four rounds up to *all four*, and the
     * tier went nearly dead for the first several scans of every underlying. That is the same
     * "empty tier" failure this producer exists to fix, arriving by a subtler route.
     *
     * Counting dissenters instead means the rule reads the same at any panel size and at any
     * score: at most one factor against. Four of five, three of four, two of three.
     */
    const val MAX_DISSENTING_FACTORS = 1

    /**
     * Fraction of a strike step the stop sits beyond the wall.
     *
     * Half a step puts it midway to the next strike: past the level writers are defending, but
     * short of the next one. A wall that merely gets wicked through does not stop the trade out,
     * while a decisive move to the next strike — which is what a real break looks like — does.
     */
    const val STOP_STRIKE_STEP_FRACTION = 0.5

    /**
     * Floor on the stop distance, as a fraction of the move expected during the waiting window.
     *
     * A cheap stock with 2.50-wide strikes and a 30-point expected range would otherwise get a
     * 1.25-point stop, which is inside the noise. This keeps the stop at least a quarter of the
     * move the chain itself expects over that horizon.
     */
    const val STOP_REACH_FLOOR_FRACTION = 0.25

    /**
     * How far price must turn back through the level before the entry fills, as a fraction of the
     * stop distance.
     *
     * The confirmation is paid for out of the trade's risk — risk is `confirm + stopDistance` — so
     * it has to be small or the stop it is protecting becomes meaningless. A quarter of the stop
     * costs 20% of the risk budget to establish that the level actually held.
     */
    const val CONFIRM_FRACTION_OF_STOP = 0.25

    /**
     * Targets stop short of the opposite wall by this much of the available room.
     *
     * The objective is a strike with size defending it, which is precisely where the move is most
     * likely to stall. Targeting the wall itself is asking to be filled last in the queue at the
     * one price the other side is working.
     */
    const val TARGET_PULLBACK = 0.9

    /** Ladder spacing across the usable room. The third target is the pulled-back wall. */
    const val T1_FRACTION = 0.4
    const val T2_FRACTION = 0.7

    /**
     * Reward-to-risk the full ladder must clear, or no setup is armed.
     *
     * A confirmed entry close to its wall can easily produce a tight stop and almost no room, which
     * reads as a wonderful risk figure and is actually a trade with nowhere to go.
     */
    const val MIN_REWARD_TO_RISK = 1.5

    /**
     * Scales [CompositeScore.expectedMove] — a to-expiry figure — down to the move expected over
     * [minutes].
     *
     * Volatility accrues in session time rather than clock time, so the remaining life is counted
     * as `daysToExpiry * sessionMinutes` and not in calendar hours. Scaling by √t is the usual
     * diffusion assumption; it is the same assumption the expected move itself was built on, so
     * using anything else here would make the two disagree.
     *
     * [daysToExpiry] is floored at 1: on expiry day there is still a session of trading left, and a
     * zero would divide the horizon away.
     */
    fun moveOver(expectedMove: Double, minutes: Long, daysToExpiry: Int, sessionMinutes: Long): Double {
        if (minutes <= 0L || sessionMinutes <= 0L) return 0.0
        val remaining = max(1, daysToExpiry).toDouble() * sessionMinutes
        return expectedMove * sqrt(minutes.toDouble() / remaining)
    }

    /**
     * The sniper proposal for this chain read, or null when the chain does not describe one.
     *
     * Null is the normal answer. A sniper needs a defended level that price is near but has not
     * reached, a measured objective on the other side, and a panel that agrees it is worth trading
     * a level with no pattern behind it — most chains, most of the time, have at least one of those
     * missing. Returning null rather than a weak setup is the point: [SetupTier.SNIPER] holds one
     * setup at a time, so arming a marginal one blocks the good one that comes an hour later.
     *
     * @param waitMinutes how long the tier gives price to come back to the level.
     * @param sessionMinutes length of the segment's regular session.
     */
    fun propose(
        score: CompositeScore,
        waitMinutes: Long,
        sessionMinutes: Long
    ): SetupTracker.Proposal? {
        if (abs(score.score) < MIN_SCORE) return null
        if (score.spot <= 0.0 || score.expectedMove <= 0.0) return null

        val direction = if (score.score > 0) 1 else -1

        // Agreement is judged from the votes themselves rather than from the blended strength
        // figure — see [MAX_DISSENTING_FACTORS]. A score read back from Room does carry votes:
        // OptionScoreService.StoredScore.chainRead reconstructs them from the persisted breakdown
        // string, so a stored row is checked on the same terms as a live one. A row whose
        // breakdown cannot be parsed yields no votes and declines here, which is the same
        // conservative answer this gives for missing geometry.
        val opinionated = score.votes.values.filter { abs(it) >= CompositeScoreEngine.OPINIONATED_VOTE }
        if (opinionated.size < MIN_OPINIONATED_FACTORS) return null
        if (opinionated.count { it * direction < 0.0 } > MAX_DISSENTING_FACTORS) return null

        // Bullish: the level is the put wall underneath, the objective the call wall above.
        val level = (if (direction > 0) score.support else score.resistance) ?: return null
        // No wall on the far side means no measured objective. Max pain is not substituted for it:
        // in a bullish chain max pain usually sits *below* spot, so it would hand back a target on
        // the wrong side of the entry dressed up as an upside objective.
        val objective = (if (direction > 0) score.resistance else score.support) ?: return null

        // Price has to be on the far side of the level with room to come back to it. At or through
        // the level there is nothing to wait for: that is a break, which is a different trade.
        if ((score.spot - level) * direction <= 0.0) return null

        val reach = moveOver(score.expectedMove, waitMinutes, score.daysToExpiry, sessionMinutes)
        if (reach <= 0.0) return null
        // A level further away than the chain's own expected move over the waiting window will not
        // be touched before the setup expires.
        if (abs(score.spot - level) > reach) return null

        val stopDistance = max(
            STOP_STRIKE_STEP_FRACTION * score.strikeStep,
            STOP_REACH_FLOOR_FRACTION * reach
        )
        if (stopDistance <= 0.0) return null

        val confirmPoints = CONFIRM_FRACTION_OF_STOP * stopDistance
        val entry = level + direction * confirmPoints
        val stop = level - direction * stopDistance
        val risk = abs(entry - stop)
        if (risk <= 0.0) return null

        val room = (objective - entry) * direction
        if (room <= 0.0) return null
        val usableRoom = TARGET_PULLBACK * room
        if (usableRoom < MIN_REWARD_TO_RISK * risk) return null

        return SetupTracker.Proposal(
            direction = direction,
            label = label(direction, level, score),
            // `trigger` is the level price must return to, not the fill: the tracker adds
            // `confirmPoints` in the trade's direction once the turn-back happens.
            trigger = level,
            stop = stop,
            target1 = entry + direction * T1_FRACTION * usableRoom,
            target2 = entry + direction * T2_FRACTION * usableRoom,
            target3 = entry + direction * usableRoom,
            entryType = EntryType.CONFIRMED,
            confirmPoints = confirmPoints,
            expiryDay = score.daysToExpiry <= 0,
            compositeScore = score.score,
            strength = score.strength
        )
    }

    private fun label(direction: Int, level: Double, score: CompositeScore): String {
        val side = if (direction > 0) "BUY" else "SELL"
        val wall = if (direction > 0) "put wall" else "call wall"
        return "$side $wall ${trimZeros(level)} · chain ${score.label.lowercase()}"
    }

    private fun trimZeros(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}
