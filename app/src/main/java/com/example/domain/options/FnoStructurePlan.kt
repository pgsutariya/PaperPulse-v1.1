package com.example.domain.options

import com.example.domain.score.CompositeScore
import com.example.domain.score.SetupProposals
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sqrt

/** How a view on an F&O underlying is expressed. */
enum class FnoStructure(val label: String) {
    /** Buy the at-the-money option. Defined risk, convex, pays theta. */
    LONG_OPTION("Buy option"),

    /** The futures contract. Linear, no theta, undefined risk. */
    FUTURES("Futures"),

    /** Sell the spread at a wall. Collects theta; wins while the wall holds. */
    CREDIT_SPREAD("Credit spread"),

    /** The chain does not describe a structure worth putting on. */
    NONE("No structure")
}

/**
 * Which structure to express a chain read with, and why.
 *
 * [direction] is the direction the **position** profits in, not the direction of the view: a short
 * call spread is `-1` even when the underlying read was neutral, because that is the side the P&L
 * actually sits on.
 */
data class FnoPlan(
    val structure: FnoStructure,
    val direction: Int,
    /** The strike sold, for [FnoStructure.CREDIT_SPREAD]. */
    val shortStrike: Double? = null,
    /** The protective strike bought one step beyond it. */
    val longStrike: Double? = null,
    /** Expected directional gain divided by expected decay over the hold. See [FnoStructurePlan]. */
    val decayCover: Double,
    val rationale: String,
    /** ATM strike for [FnoStructure.LONG_OPTION] (e.g. 24500.0). */
    val optionStrike: Double? = null,
    /** Option type for [FnoStructure.LONG_OPTION]: `"CE"` for bullish or `"PE"` for bearish. */
    val optionType: String? = null
) {
    val isActionable: Boolean get() = structure != FnoStructure.NONE
}

/**
 * Chooses between futures, a long option and a credit spread for a given chain read and holding
 * period.
 *
 * The decision that actually matters here is whether a long option's decay is paid for by the move
 * it is bought for, and that question has a closed form rather than a tuned threshold.
 *
 * Start from Brenner–Subrahmanyam: an at-the-money option is worth about `0.4 · S · σ · √T`. The
 * expected move is `S · σ · √T` by construction, so the ATM premium is about `0.4 · EM`. Premium
 * scales as `√T`, so `dP/dT = P / 2T`, and the decay over a hold of `h` is about `0.2 · EM · h/T`.
 * Over the same hold the underlying is expected to move `EM · √(h/T)`, and an ATM option's delta is
 * about `0.5`, so the premium gain is about `0.5 · EM · √(h/T)`. Dividing:
 *
 * ```
 * cover = 0.5·EM·√(h/T) / (0.2·EM·h/T) = 2.5 · √(T/h)
 * ```
 *
 * Every term in `EM` cancels, which is the useful part: the ratio depends only on how the option's
 * remaining life compares with how long it is held. At [MIN_DECAY_COVER] it bites below `T/h` of
 * 0.64 — in other words a long option is the wrong vehicle when it is held for longer than it has
 * left to live. That is not a hypothetical: a five-session swing entered on a weekly expiring
 * tomorrow fails it, and a forty-five minute scalp on the same weekly passes it by a factor of
 * nineteen. The intuition that "theta kills intraday option buyers" is not what the arithmetic
 * says, and the arithmetic is right — over an hour, theta on an ATM option is small next to a
 * one-sigma hourly move. What kills intraday option buyers is the spread and being wrong, neither
 * of which this function can see.
 *
 * Pure functions over a [CompositeScore]; no clock, no repository, no Android.
 */
object FnoStructurePlan {

    /**
     * ATM delta divided by half the ATM premium factor: `0.5 / (0.4 / 2)`.
     *
     * Named rather than inlined as 2.5 so the two approximations behind it stay visible.
     */
    const val DELTA_OVER_THETA = 2.5

    /**
     * Cover a long option must clear.
     *
     * `DELTA_OVER_THETA`, so that the gate lands exactly where its own stated rule says it should.
     * Since `cover = 2.5·√(T/h)`, a threshold of `2.5` rejects the option precisely when `T/h < 1`
     * — when the position would be held for longer than the option has left to live, which is the
     * rule this class describes and the one the behaviour should match.
     *
     * It was 2.0 first, reasoned as "the move must pay for decay twice over". That is a defensible
     * sentence, but it put the crossover at `T/h` of 0.64, so the code permitted buying an option
     * to hold for half again as long as it had left — which the prose already called wrong. Two
     * numbers for one rule is one too many; the derivation wins.
     */
    const val MIN_DECAY_COVER = DELTA_OVER_THETA

    /**
     * Beyond this many days to expiry a wall is not a credit-spread thesis.
     *
     * An open-interest wall describes where *this* expiry's writers are positioned, so it says
     * progressively less about price the further out the contract is. Seven days is the weekly
     * cycle, and the nearest expiry is the chain the scanner actually reads, so the gate says "the
     * current cycle" rather than measuring how well a wall predicts price at a distance.
     *
     * That distinction is the honest caveat here: unlike [MIN_DECAY_COVER] this number is not
     * derived from anything, and there is no historical chain data in the app to fit it against —
     * `option_scores` keeps one current row per underlying, not a series. It is left at the cycle
     * length rather than tuned to a guess, and the journal's per-tier record is what should move
     * it.
     */
    const val CREDIT_SPREAD_MAX_DTE = 7

    /** Score magnitude below which there is no directional view to express. */
    const val MIN_DIRECTIONAL_SCORE = SetupProposals.MIN_SCORE_FOR_CONFLUENCE

    /**
     * Expected directional gain over expected decay for an at-the-money option held [holdMinutes].
     *
     * Higher is better for the option buyer. See the class note for the derivation.
     */
    fun decayCover(daysToExpiry: Int, holdMinutes: Long, sessionMinutes: Long): Double {
        if (holdMinutes <= 0L || sessionMinutes <= 0L) return Double.POSITIVE_INFINITY
        val remaining = max(1, daysToExpiry).toDouble() * sessionMinutes
        return DELTA_OVER_THETA * sqrt(remaining / holdMinutes.toDouble())
    }

    /**
     * The structure for this read, held for [holdMinutes] of a [sessionMinutes] session.
     *
     * Futures are never gated on availability: every underlying with an option chain in the scanned
     * universe — the indices and the NSE F&O stocks alike, and MCX where the future *is* the
     * instrument — has a futures contract too, so a check would always pass.
     */
    fun plan(
        score: CompositeScore,
        holdMinutes: Long,
        sessionMinutes: Long
    ): FnoPlan {
        val cover = decayCover(score.daysToExpiry, holdMinutes, sessionMinutes)

        if (abs(score.score) < MIN_DIRECTIONAL_SCORE) return neutralPlan(score, cover)

        val direction = if (score.score > 0) 1 else -1
        return if (cover >= MIN_DECAY_COVER) {
            val optType = if (direction > 0) "CE" else "PE"
            val atmStrike = if (score.spot > 0.0 && score.strikeStep > 0.0) {
                round(score.spot / score.strikeStep) * score.strikeStep
            } else {
                null
            }
            val contractDesc = if (atmStrike != null) {
                "${trimZeros(atmStrike)} $optType (${optionWord(direction)})"
            } else {
                "${optionWord(direction)} ($optType)"
            }
            FnoPlan(
                structure = FnoStructure.LONG_OPTION,
                direction = direction,
                decayCover = cover,
                rationale = "Buy the ATM $contractDesc: " +
                    "the expected move covers decay ${fmt(cover)}x over the hold.",
                optionStrike = atmStrike,
                optionType = optType
            )
        } else {
            FnoPlan(
                structure = FnoStructure.FUTURES,
                direction = direction,
                decayCover = cover,
                rationale = "${sideWord(direction)} the future: held longer than the option has " +
                    "left to live, so the move only covers decay ${fmt(cover)}x — that is paying " +
                    "for time the trade cannot use."
            )
        }
    }

    /**
     * No directional view, so the only honest trade is the range the walls describe: sell the
     * nearer wall and collect theta while it holds.
     *
     * The nearer wall rather than the stronger one. It is the level price is most likely to reach,
     * which makes its premium the richest and the test of the thesis the soonest — a far wall pays
     * little and tells you nothing for days.
     */
    private fun neutralPlan(score: CompositeScore, cover: Double): FnoPlan {
        if (score.daysToExpiry > CREDIT_SPREAD_MAX_DTE) {
            return FnoPlan(
                structure = FnoStructure.NONE,
                direction = 0,
                decayCover = cover,
                rationale = "No directional read, and at ${score.daysToExpiry} days to expiry the " +
                    "walls are too far out to be a credit thesis."
            )
        }
        if (score.strikeStep <= 0.0 || score.spot <= 0.0) {
            return FnoPlan(
                structure = FnoStructure.NONE,
                direction = 0,
                decayCover = cover,
                rationale = "No directional read, and no usable strike geometry to build a spread from."
            )
        }

        // Only a wall price is on the inside of can be sold: spot already through it is not a wall.
        val callWall = score.resistance?.takeIf { it > score.spot }
        val putWall = score.support?.takeIf { it < score.spot }
        val shortStrike: Double = when {
            callWall != null && putWall != null ->
                if (callWall - score.spot <= score.spot - putWall) callWall else putWall
            callWall != null -> callWall
            putWall != null -> putWall
            else -> return FnoPlan(
                structure = FnoStructure.NONE,
                direction = 0,
                decayCover = cover,
                rationale = "No directional read, and price has already traded through every wall."
            )
        }

        val sellCall = shortStrike > score.spot
        val longStrike = if (sellCall) shortStrike + score.strikeStep else shortStrike - score.strikeStep
        val side = if (sellCall) "call" else "put"
        return FnoPlan(
            structure = FnoStructure.CREDIT_SPREAD,
            // A short call spread profits while price stays below its short strike, so its P&L sits
            // on the downside even though the underlying read was neutral.
            direction = if (sellCall) -1 else 1,
            shortStrike = shortStrike,
            longStrike = longStrike,
            decayCover = cover,
            rationale = "No directional read: sell the ${trimZeros(shortStrike)}/" +
                "${trimZeros(longStrike)} $side spread, the nearer wall, and collect theta while " +
                "it holds."
        )
    }

    private fun sideWord(direction: Int): String = if (direction > 0) "Buy" else "Sell"

    private fun optionWord(direction: Int): String = if (direction > 0) "call" else "put"

    private fun fmt(value: Double): String =
        if (value.isFinite()) String.format(Locale.US, "%.1f", value) else "∞"

    private fun trimZeros(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}
