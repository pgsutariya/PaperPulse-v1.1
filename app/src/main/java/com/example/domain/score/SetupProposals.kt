package com.example.domain.score

import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.Timeframe
import kotlin.math.abs

/**
 * Turns the detectors' output into the one proposal per tier that [SetupTracker] expects.
 *
 * The tiers are horizons, and a pattern's horizon is the timeframe it was found on, so the mapping
 * is by bar length rather than by pattern. Deriving it from [Timeframe.durationMillis] instead of
 * matching each constant means a new timeframe lands in a sensible tier on its own.
 */
object SetupProposals {

    fun tierFor(timeframe: Timeframe): SetupTier = when {
        timeframe.durationMillis <= Timeframe.M5.durationMillis -> SetupTier.SCALP
        timeframe.durationMillis <= Timeframe.M45.durationMillis -> SetupTier.INTRADAY
        timeframe.isIntraday -> SetupTier.TRADE
        else -> SetupTier.SWING
    }

    /**
     * One proposal per tier, taken from the most confident signal that tier received.
     *
     * A tier holds one setup at a time, so when several timeframes in the same tier fire together
     * something has to choose. Confidence is the detectors' own ranking, and preferring it keeps the
     * choice in the layer that actually knows the setups. Ties go to the longer bar, which has the
     * wider structure behind it.
     *
     * Tiers with contradictory signals are dropped: two detectors pointing opposite ways on the same
     * horizon is not a trade, and arming the louder one would turn a disagreement into a position.
     */
    /**
     * Does the option chain's read agree with a trade in [direction]?
     *
     * Only a score with some conviction counts: a composite of +8 is noise, and treating it as
     * confirmation would attach a reassuring label to nothing. Null when there is no usable score.
     *
     * Takes the bare number rather than a [CompositeScore] because that is what a [TrackedSetup]
     * keeps. There was briefly an overload taking the full score too, which made `chainAgreement
     * (null, dir)` ambiguous — two overloads differing only in a nullable parameter type are a trap
     * for every caller, so there is deliberately just the one.
     */
    fun chainAgreement(score: Int?, direction: Int): Boolean? {
        if (score == null || direction == 0) return null
        if (abs(score) < MIN_SCORE_FOR_CONFLUENCE) return null
        return (score > 0) == (direction > 0)
    }

    /**
     * Score magnitude below which the chain is treated as having no opinion. Matches the engine's
     * own NEUTRAL band, so the two never disagree about what "neutral" means.
     */
    const val MIN_SCORE_FOR_CONFLUENCE = 25

    /**
     * One proposal per tier, with [score] — the underlying's composite option-chain read — attached.
     *
     * The score is recorded on the setup and shown in its notification, but it does **not** veto a
     * proposal. A pattern setup has its own stop and its own invalidation; silently suppressing it
     * because an option-chain factor leans the other way would mean the journal no longer records
     * what the detectors actually found, and the user could never tell a suppressed setup from one
     * that never fired. Confluence is information for the person deciding, not a filter.
     */
    fun fromSignals(
        signals: List<PatternSignal>,
        score: CompositeScore? = null
    ): Map<SetupTier, Proposal?> {
        val byTier = signals.groupBy { tierFor(it.timeframe) }
        val result = mutableMapOf<SetupTier, Proposal?>()
        for (tier in SetupTier.ordered) {
            val candidates = byTier[tier].orEmpty()
            if (candidates.isEmpty()) {
                result[tier] = null
                continue
            }
            val directions = candidates.map { directionOf(it) }.distinct()
            if (directions.size > 1) {
                result[tier] = null
                continue
            }
            val best = candidates.maxWithOrNull(
                compareBy<PatternSignal> { it.confidenceScore }.thenBy { it.timeframe.durationMillis }
            ) ?: continue
            val proposalLabel = when (best.patternType) {
                com.example.domain.pattern.PatternType.LIQUIDITY_DELTA_HTF -> {
                    val meta = com.example.domain.pattern.LiquidityDeltaPatternDetector.parseMetadata(best)
                    "${meta.tagText} ${best.timeframe.label}"
                }
                com.example.domain.pattern.PatternType.WHALE_PIVOT ->
                    "WHALE PIVOT ${sideLabel(best.side)} ${best.timeframe.label}"
                com.example.domain.pattern.PatternType.DELTA_FLIP ->
                    "DELTA FLIP ${sideLabel(best.side)} ${best.timeframe.label}"
                com.example.domain.pattern.PatternType.VWAP_EMA9_21_RSI5_SCALP ->
                    "VWAP·9/21·RSI5 ${if (best.side == TradeSide.LONG) "CALL" else "PUT"} ${best.timeframe.label}"
                com.example.domain.pattern.PatternType.EMA11_PIVOT_SCALP ->
                    "11 EMA·PIVOT ${if (best.side == TradeSide.LONG) "CALL" else "PUT"} ${best.timeframe.label}"
                com.example.domain.pattern.PatternType.OTE_FIB_ENGULFING ->
                    "OTE FIB 618-79 ${sideLabel(best.side)} ${best.timeframe.label}"
                else ->
                    "${sideLabel(best.side)} ${best.patternType.shortLabel} ${best.timeframe.label}"
            }
            result[tier] = Proposal(
                direction = directionOf(best),
                label = proposalLabel,
                trigger = best.entryPrice,
                stop = best.stopLoss,
                target1 = best.target1,
                target2 = best.target2,
                target3 = best.target3,
                entryType = EntryType.STOP,
                compositeScore = score?.score,
                strength = score?.strength
            )
        }
        return result
    }

    private fun directionOf(signal: PatternSignal): Int =
        if (signal.side == TradeSide.LONG) 1 else -1

    private fun sideLabel(side: TradeSide): String =
        if (side == TradeSide.LONG) "BUY" else "SELL"
}

/** Alias so callers can write `Proposal` without reaching through the tracker. */
typealias Proposal = SetupTracker.Proposal
