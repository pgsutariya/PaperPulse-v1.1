package com.example.domain.score

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.MarketSegment
import com.example.domain.options.FnoPlan
import com.example.domain.options.FnoStructure
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Isolates Data Dash's purely option-chain-generated 5-tier setups inside [SetupTracker] from
 * chart-pattern setups (Signals -> Setups) without requiring a Room schema migration.
 *
 * Chain-tracked setups are keyed in the tracker as `CHAIN:<UNDERLYING>`, while legacy SNIPER rows
 * stored without the prefix are still recognized as chain-driven setups.
 */
object ChainSetupScope {
    const val PREFIX = "CHAIN:"

    fun trackerKey(underlying: String): String =
        "$PREFIX${underlying.trim().uppercase(Locale.US)}"

    fun isChainSetup(setup: TrackedSetup): Boolean =
        setup.symbol.startsWith(PREFIX, ignoreCase = true) ||
            setup.tier == SetupTier.SNIPER ||
            setup.tier == SetupTier.HERO_ZERO

    fun displaySymbol(rawSymbol: String): String =
        if (rawSymbol.startsWith(PREFIX, ignoreCase = true)) {
            rawSymbol.substring(PREFIX.length)
        } else {
            rawSymbol
        }

    fun normalizeForDisplay(setup: TrackedSetup): TrackedSetup =
        if (setup.symbol.startsWith(PREFIX, ignoreCase = true)) {
            setup.copy(symbol = displaySymbol(setup.symbol))
        } else {
            setup
        }
}

/**
 * Isolates **Pradip-Universal Liquidity Delta + HTF** setups inside [SetupTracker] from general
 * Pattern Setups (`Signals -> Setups`) and Data Dash option-chain setups (`CHAIN:`) without
 * requiring a Room schema migration.
 *
 * Tracked rows are keyed in the tracker as `LIQDELTA:<SYMBOL>` and normalized back to `<SYMBOL>`
 * for UI display, quote lookups, notifications, and chart navigation.
 */
object LiqDeltaSetupScope {
    const val PREFIX = "LIQDELTA:"

    fun trackerKey(symbol: String): String =
        "$PREFIX${symbol.trim().uppercase(Locale.US)}"

    fun isLiqDeltaSetup(setup: TrackedSetup): Boolean =
        setup.symbol.startsWith(PREFIX, ignoreCase = true)

    fun displaySymbol(rawSymbol: String): String =
        if (rawSymbol.startsWith(PREFIX, ignoreCase = true)) {
            rawSymbol.substring(PREFIX.length)
        } else {
            rawSymbol
        }

    fun normalizeForDisplay(setup: TrackedSetup): TrackedSetup =
        if (setup.symbol.startsWith(PREFIX, ignoreCase = true)) {
            setup.copy(symbol = displaySymbol(setup.symbol))
        } else {
            setup
        }
}

/**
 * Isolates **Volume Footprint Whale Pivot & Delta Flip** setups inside [SetupTracker] from
 * general Pattern Setups (`Signals -> Setups`), Liquidity Delta + HTF (`LIQDELTA:`), and
 * Data Dash option-chain setups (`CHAIN:`) without requiring a Room schema migration.
 */
object WhaleFootprintSetupScope {
    const val PREFIX = "WHALEFP:"

    fun trackerKey(symbol: String): String =
        "$PREFIX${symbol.trim().uppercase(Locale.US)}"

    fun isWhaleFootprintSetup(setup: TrackedSetup): Boolean =
        setup.symbol.startsWith(PREFIX, ignoreCase = true)

    fun displaySymbol(rawSymbol: String): String =
        if (rawSymbol.startsWith(PREFIX, ignoreCase = true)) {
            rawSymbol.substring(PREFIX.length)
        } else {
            rawSymbol
        }

    fun normalizeForDisplay(setup: TrackedSetup): TrackedSetup =
        if (setup.symbol.startsWith(PREFIX, ignoreCase = true)) {
            setup.copy(symbol = displaySymbol(setup.symbol))
        } else {
            setup
        }
}

/**
 * Isolates **Option Scalper** (`VWAP + 9/21 EMA + RSI(5)` & `11 EMA + Pivot Reaction`) setups
 * inside [SetupTracker] so they have their own clean Armed / Active / Journal / Accuracy lifecycle
 * in `Signals -> Option Scalper` without requiring a Room schema migration.
 */
object OptionScalpSetupScope {
    const val PREFIX = "OPTSCALP:"

    fun trackerKey(symbol: String): String =
        "$PREFIX${symbol.trim().uppercase(Locale.US)}"

    fun isOptionScalpSetup(setup: TrackedSetup): Boolean =
        setup.symbol.startsWith(PREFIX, ignoreCase = true)

    fun displaySymbol(rawSymbol: String): String =
        if (rawSymbol.startsWith(PREFIX, ignoreCase = true)) {
            rawSymbol.substring(PREFIX.length)
        } else {
            rawSymbol
        }

    fun normalizeForDisplay(setup: TrackedSetup): TrackedSetup =
        if (setup.symbol.startsWith(PREFIX, ignoreCase = true)) {
            setup.copy(symbol = displaySymbol(setup.symbol))
        } else {
            setup
        }
}

/** How an option-chain read aligns with a trade or F&O structure direction. */
enum class ConfluenceAlignment(val label: String) {
    AGREES("Chain Agrees"),
    DISAGREES("Chain Disagrees"),
    NEUTRAL("Chain Neutral"),
    UNAVAILABLE("No Chain")
}

/**
 * Structured option-chain confluence summary attached to every tier (Trade, Intraday, Scalp,
 * Sniper, Swing) and every F&O Structure Plan.
 */
data class ChainConfluenceSummary(
    val alignment: ConfluenceAlignment,
    val score: Int? = null,
    val strength: Int? = null,
    val agreeingFactors: Int = 0,
    val opinionatedFactors: Int = 0,
    val dissentingFactors: Int = 0,
    val totalFactors: Int = 0,
    val factorDetails: String = "",
    val badgeText: String = "",
    val wallContext: String = ""
)

/**
 * Evaluates factor-level option-chain confluence for any directional setup or F&O Structure Plan.
 */
object ChainConfluenceEvaluator {

    fun evaluate(
        score: CompositeScore?,
        direction: Int,
        fnoPlan: FnoPlan? = null
    ): ChainConfluenceSummary {
        if (score == null) {
            return ChainConfluenceSummary(
                alignment = ConfluenceAlignment.UNAVAILABLE,
                badgeText = "No chain read"
            )
        }
        val votes = score.votes.ifEmpty { CompositeScoreEngine.parseBreakdown(score.breakdown) }
        val opinionated = votes.values.filter { abs(it) >= CompositeScoreEngine.OPINIONATED_VOTE }

        // For a neutral-range Credit Spread, chain neutrality (|score| < 25) plus a defended wall
        // IS the intended confluence rather than a lack of opinion.
        val isCreditSpread = fnoPlan?.structure == FnoStructure.CREDIT_SPREAD &&
            abs(score.score) < SetupProposals.MIN_SCORE_FOR_CONFLUENCE
        val alignment = if (isCreditSpread) {
            ConfluenceAlignment.AGREES
        } else {
            when (SetupProposals.chainAgreement(score.score, direction)) {
                true -> ConfluenceAlignment.AGREES
                false -> ConfluenceAlignment.DISAGREES
                null -> ConfluenceAlignment.NEUTRAL
            }
        }

        val checkDir = when {
            direction != 0 -> if (direction > 0) 1 else -1
            score.score > 0 -> 1
            score.score < 0 -> -1
            else -> 0
        }
        val agreeing = if (checkDir == 0) 0 else opinionated.count { it * checkDir > 0.0 }
        val dissenting = if (checkDir == 0) 0 else opinionated.count { it * checkDir < 0.0 }

        val signedScore = if (score.score > 0) "+${score.score}" else "${score.score}"
        val factorRatio = if (opinionated.isNotEmpty() && !isCreditSpread) {
            " · $agreeing/${opinionated.size} factors"
        } else {
            ""
        }
        val badgeText = when {
            isCreditSpread -> "Range Wall · Chain $signedScore · Str ${score.strength}"
            alignment == ConfluenceAlignment.AGREES ->
                "Chain $signedScore · Agrees$factorRatio"
            alignment == ConfluenceAlignment.DISAGREES ->
                "Chain $signedScore · Disagrees$factorRatio"
            else ->
                "Chain $signedScore · Neutral"
        }

        val factorDetails = votes.entries
            .sortedBy { CompositeScoreEngine.WEIGHTS.keys.indexOf(it.key) }
            .joinToString(" · ") { (k, v) -> "${prettyFactorName(k)} ${fmtSigned(v)}" }

        val wallContext = buildString {
            score.support?.let { append("Put Wall ${trimZeros(it)}") }
            score.resistance?.let {
                if (isNotEmpty()) append(" · ")
                append("Call Wall ${trimZeros(it)}")
            }
            score.maxPain?.let {
                if (isNotEmpty()) append(" · ")
                append("MP ${trimZeros(it)}")
            }
        }

        return ChainConfluenceSummary(
            alignment = alignment,
            score = score.score,
            strength = score.strength,
            agreeingFactors = agreeing,
            opinionatedFactors = opinionated.size,
            dissentingFactors = dissenting,
            totalFactors = votes.size,
            factorDetails = factorDetails,
            badgeText = badgeText,
            wallContext = wallContext
        )
    }

    fun evaluateFromStoredScore(
        compositeScore: Int?,
        strength: Int?,
        direction: Int
    ): ChainConfluenceSummary {
        if (compositeScore == null) {
            return ChainConfluenceSummary(
                alignment = ConfluenceAlignment.UNAVAILABLE,
                badgeText = "No chain read"
            )
        }
        val alignment = when (SetupProposals.chainAgreement(compositeScore, direction)) {
            true -> ConfluenceAlignment.AGREES
            false -> ConfluenceAlignment.DISAGREES
            null -> ConfluenceAlignment.NEUTRAL
        }
        val signedScore = if (compositeScore > 0) "+$compositeScore" else "$compositeScore"
        val statusWord = when (alignment) {
            ConfluenceAlignment.AGREES -> "Agrees"
            ConfluenceAlignment.DISAGREES -> "Disagrees"
            ConfluenceAlignment.NEUTRAL -> "Neutral"
            ConfluenceAlignment.UNAVAILABLE -> "N/A"
        }
        val strengthPart = strength?.let { " · Str $it" } ?: ""
        return ChainConfluenceSummary(
            alignment = alignment,
            score = compositeScore,
            strength = strength,
            badgeText = "Chain $signedScore · $statusWord$strengthPart"
        )
    }

    private fun prettyFactorName(key: String): String = when (key) {
        CompositeScoreEngine.FACTOR_PCR -> "PCR"
        CompositeScoreEngine.FACTOR_WALLS -> "Walls"
        CompositeScoreEngine.FACTOR_OI_FLOW -> "OI Flow"
        CompositeScoreEngine.FACTOR_SKEW -> "Skew"
        CompositeScoreEngine.FACTOR_MAX_PAIN -> "Max Pain"
        else -> key.uppercase(Locale.US)
    }

    private fun fmtSigned(v: Double): String = String.format(Locale.US, "%+.2f", v)

    private fun trimZeros(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else String.format(Locale.US, "%.2f", value)
}

/**
 * Pure option-chain / F&O 5-tier setup generator for Data Dash.
 *
 * Produces independent proposals for **Trade, Intraday, Scalp, Sniper, and Swing** directly from a
 * scored option chain ([CompositeScore]) without relying on chart-pattern detectors:
 * - [SetupTier.SCALP]: 45-min OI-flow & momentum breakout sized to short-horizon expected move.
 * - [SetupTier.INTRADAY]: Session wall-to-wall continuation guarded by the defended OI wall.
 * - [SetupTier.TRADE]: Value pullback toward the defended OI wall targeting the opposite wall.
 * - [SetupTier.SNIPER]: Defended OI wall touch + confirmed bounce ([ChainSniper]).
 * - [SetupTier.SWING]: Multi-session F&O expiry-cycle pullback sized to full to-expiry move.
 */
object ChainTierProposals {

    const val SCALP_MIN_SCORE = 25
    const val INTRADAY_MIN_SCORE = 25
    const val TRADE_MIN_SCORE = 30
    const val SWING_MIN_SCORE = 35

    const val SCALP_MIN_RR = 1.2
    const val INTRADAY_MIN_RR = 1.3
    const val TRADE_MIN_RR = 1.5
    const val SWING_MIN_RR = 1.6

    const val TARGET_PULLBACK = 0.92
    const val T1_FRACTION = 0.40
    const val T2_FRACTION = 0.70

    /** Generates option-chain proposals for all 6 tiers in [SetupTier.ordered]. */
    fun proposeAll(
        score: CompositeScore?,
        segment: MarketSegment,
        nowMillis: Long? = null
    ): Map<SetupTier, SetupTracker.Proposal?> {
        if (score == null) return SetupTier.ordered.associateWith { null }
        val sessionMinutes = SessionCalendar.regularSessionMinutes(segment)
        return mapOf(
            SetupTier.TRADE to proposeTrade(score, sessionMinutes),
            SetupTier.INTRADAY to proposeIntraday(score, sessionMinutes),
            SetupTier.SCALP to proposeScalp(score, sessionMinutes),
            SetupTier.SNIPER to proposeSniper(score, sessionMinutes),
            SetupTier.SWING to proposeSwing(score, sessionMinutes),
            SetupTier.HERO_ZERO to proposeHeroZero(score, sessionMinutes, segment, nowMillis)
        )
    }

    /** Short description of how Data Dash derives each tier from the option chain. */
    fun tierStrategySubtitle(tier: SetupTier): String = when (tier) {
        SetupTier.TRADE -> "Chain wall pullback · SL to cost at 50%"
        SetupTier.INTRADAY -> "Session OI wall-to-wall momentum"
        SetupTier.SCALP -> "45m OI-flow micro-breakout"
        SetupTier.SNIPER -> "Defended Put/Call wall confirmed bounce"
        SetupTier.SWING -> "Multi-session F&O swing · SL to cost at 50%"
        SetupTier.HERO_ZERO -> "0d DTE expiry gamma squeeze · 2x/3x/5x OTM"
    }

    fun proposeHeroZero(
        score: CompositeScore,
        sessionMinutes: Long,
        segment: MarketSegment = MarketSegment.NSE,
        nowMillis: Long? = null
    ): SetupTracker.Proposal? = com.example.domain.options.HeroZeroPlanner.proposeSetup(
        score = score,
        sessionMinutes = sessionMinutes,
        segment = segment,
        nowMillis = nowMillis
    )

    private fun proposeSniper(
        score: CompositeScore,
        sessionMinutes: Long
    ): SetupTracker.Proposal? {
        val waitMinutes = TierPolicies[SetupTier.SNIPER].waitMinutes ?: return null
        return ChainSniper.propose(
            score = score,
            waitMinutes = waitMinutes,
            sessionMinutes = sessionMinutes
        )
    }

    fun proposeScalp(
        score: CompositeScore,
        sessionMinutes: Long
    ): SetupTracker.Proposal? {
        if (abs(score.score) < SCALP_MIN_SCORE) return null
        if (!hasValidGeometry(score)) return null
        val direction = if (score.score > 0) 1 else -1
        if (!passesConfluenceGate(score, direction, minOpinionated = 2, maxDissenters = 1, minStrengthFallback = 45)) {
            return null
        }

        val scalpMove = ChainSniper.moveOver(score.expectedMove, 45L, score.daysToExpiry, sessionMinutes)
        if (scalpMove <= 0.0) return null
        val step = effectiveStep(score)

        // Small momentum trigger ahead of spot in the chain's direction.
        val triggerOffset = max(0.12 * scalpMove, 0.08 * step)
        val trigger = score.spot + direction * triggerOffset

        val baseStopDist = max(0.45 * scalpMove, 0.35 * step)
        val defendedWall = if (direction > 0) score.support else score.resistance
        val stop = if (defendedWall != null && (trigger - defendedWall) * direction > 0.0) {
            val wallStopDist = abs(trigger - defendedWall) + 0.25 * step
            val bounded = min(wallStopDist, baseStopDist * 1.35)
            trigger - direction * max(bounded, 0.30 * step)
        } else {
            trigger - direction * baseStopDist
        }

        val risk = abs(trigger - stop)
        if (risk <= 0.0) return null

        val oppositeWall = if (direction > 0) score.resistance else score.support
        val defaultRoom = max(2.2 * risk, 1.35 * scalpMove)
        val usableRoom = boundedRoom(trigger, direction, oppositeWall, defaultRoom)
        if (usableRoom < SCALP_MIN_RR * risk) return null

        val flowTag = if (score.votes[CompositeScoreEngine.FACTOR_OI_FLOW]?.let { it * direction > 0 } == true) {
            "OI flow"
        } else {
            "chain"
        }
        val side = if (direction > 0) "BUY" else "SELL"
        return SetupTracker.Proposal(
            direction = direction,
            label = "$side $flowTag scalp · ${score.label.lowercase(Locale.US)}",
            trigger = round2(trigger),
            stop = round2(stop),
            target1 = round2(trigger + direction * T1_FRACTION * usableRoom),
            target2 = round2(trigger + direction * T2_FRACTION * usableRoom),
            target3 = round2(trigger + direction * usableRoom),
            entryType = EntryType.STOP,
            expiryDay = score.daysToExpiry <= 0,
            compositeScore = score.score,
            strength = score.strength
        )
    }

    fun proposeIntraday(
        score: CompositeScore,
        sessionMinutes: Long
    ): SetupTracker.Proposal? {
        if (abs(score.score) < INTRADAY_MIN_SCORE) return null
        if (!hasValidGeometry(score)) return null
        val direction = if (score.score > 0) 1 else -1
        if (!passesConfluenceGate(score, direction, minOpinionated = 2, maxDissenters = 1, minStrengthFallback = 48)) {
            return null
        }

        val hourMove = ChainSniper.moveOver(score.expectedMove, 60L, score.daysToExpiry, sessionMinutes)
        val dayMove = ChainSniper.moveOver(score.expectedMove, sessionMinutes, score.daysToExpiry, sessionMinutes)
        if (hourMove <= 0.0 || dayMove <= 0.0) return null
        val step = effectiveStep(score)

        val trigger = score.spot + direction * max(0.15 * hourMove, 0.12 * step)
        val defendedWall = if (direction > 0) score.support else score.resistance
        val fallbackStopDist = max(0.55 * dayMove, 0.5 * step)
        val stopDist = if (defendedWall != null && (trigger - defendedWall) * direction > 0.0) {
            val toWall = abs(trigger - defendedWall) + 0.35 * step
            toWall.coerceIn(0.45 * step, max(0.85 * dayMove, 0.6 * step))
        } else {
            fallbackStopDist
        }
        val stop = trigger - direction * stopDist
        val risk = abs(trigger - stop)
        if (risk <= 0.0) return null

        val oppositeWall = if (direction > 0) score.resistance else score.support
        val defaultRoom = max(1.8 * risk, 1.05 * dayMove)
        val usableRoom = boundedRoom(trigger, direction, oppositeWall, defaultRoom)
        if (usableRoom < INTRADAY_MIN_RR * risk) return null

        val side = if (direction > 0) "BUY" else "SELL"
        val anchor = defendedWall?.let {
            val w = if (direction > 0) "put wall" else "call wall"
            "$w ${trimZeros(it)}"
        } ?: "chain flow"
        return SetupTracker.Proposal(
            direction = direction,
            label = "$side intraday · $anchor",
            trigger = round2(trigger),
            stop = round2(stop),
            target1 = round2(trigger + direction * T1_FRACTION * usableRoom),
            target2 = round2(trigger + direction * T2_FRACTION * usableRoom),
            target3 = round2(trigger + direction * usableRoom),
            entryType = EntryType.STOP,
            expiryDay = score.daysToExpiry <= 0,
            compositeScore = score.score,
            strength = score.strength
        )
    }

    fun proposeTrade(
        score: CompositeScore,
        sessionMinutes: Long
    ): SetupTracker.Proposal? {
        if (abs(score.score) < TRADE_MIN_SCORE) return null
        if (!hasValidGeometry(score)) return null
        val direction = if (score.score > 0) 1 else -1
        if (!passesConfluenceGate(score, direction, minOpinionated = 3, maxDissenters = 1, minStrengthFallback = 52)) {
            return null
        }

        val dayMove = ChainSniper.moveOver(score.expectedMove, sessionMinutes, score.daysToExpiry, sessionMinutes)
        if (dayMove <= 0.0) return null
        val step = effectiveStep(score)

        // Pullback limit entry toward the defended wall (or 25% of a session move back from spot).
        val defendedWall = if (direction > 0) score.support else score.resistance
        val pullbackDist = if (defendedWall != null && (score.spot - defendedWall) * direction > 0.0) {
            min(0.45 * abs(score.spot - defendedWall), 0.35 * dayMove)
        } else {
            0.25 * dayMove
        }
        val entry = score.spot - direction * max(pullbackDist, 0.15 * step)

        val stopDist = if (defendedWall != null && (entry - defendedWall) * direction > 0.0) {
            (abs(entry - defendedWall) + 0.50 * step).coerceIn(0.50 * step, max(1.0 * dayMove, 0.75 * step))
        } else {
            max(0.75 * dayMove, 0.50 * step)
        }
        val stop = entry - direction * stopDist
        val risk = abs(entry - stop)
        if (risk <= 0.0) return null

        val oppositeWall = if (direction > 0) score.resistance else score.support
        val defaultRoom = max(2.2 * risk, 1.35 * dayMove)
        val usableRoom = boundedRoom(entry, direction, oppositeWall, defaultRoom)
        if (usableRoom < TRADE_MIN_RR * risk) return null

        val side = if (direction > 0) "BUY" else "SELL"
        val wallTag = oppositeWall?.let { "target ${trimZeros(it)}" } ?: score.label.lowercase(Locale.US)
        return SetupTracker.Proposal(
            direction = direction,
            label = "$side chain pullback · $wallTag",
            trigger = round2(entry),
            stop = round2(stop),
            target1 = round2(entry + direction * T1_FRACTION * usableRoom),
            target2 = round2(entry + direction * T2_FRACTION * usableRoom),
            target3 = round2(entry + direction * usableRoom),
            entryType = EntryType.LIMIT,
            expiryDay = score.daysToExpiry <= 0,
            compositeScore = score.score,
            strength = score.strength
        )
    }

    fun proposeSwing(
        score: CompositeScore,
        sessionMinutes: Long
    ): SetupTracker.Proposal? {
        if (abs(score.score) < SWING_MIN_SCORE) return null
        if (score.daysToExpiry < 1) return null
        if (!hasValidGeometry(score)) return null
        val direction = if (score.score > 0) 1 else -1
        if (!passesConfluenceGate(score, direction, minOpinionated = 3, maxDissenters = 1, minStrengthFallback = 55)) {
            return null
        }

        val dayMove = ChainSniper.moveOver(score.expectedMove, sessionMinutes, score.daysToExpiry, sessionMinutes)
        val fiveSessionMove = ChainSniper.moveOver(score.expectedMove, 5L * sessionMinutes, score.daysToExpiry, sessionMinutes)
        if (dayMove <= 0.0 || fiveSessionMove <= 0.0) return null
        val step = effectiveStep(score)

        val defendedWall = if (direction > 0) score.support else score.resistance
        val pullbackDist = if (defendedWall != null && (score.spot - defendedWall) * direction > 0.0) {
            min(0.40 * abs(score.spot - defendedWall), 0.35 * dayMove)
        } else {
            0.30 * dayMove
        }
        val entry = score.spot - direction * max(pullbackDist, 0.20 * step)

        val stopDist = if (defendedWall != null && (entry - defendedWall) * direction > 0.0) {
            (abs(entry - defendedWall) + 0.75 * step).coerceIn(0.75 * step, max(1.25 * dayMove, step))
        } else {
            max(1.0 * dayMove, 0.75 * step)
        }
        val stop = entry - direction * stopDist
        val risk = abs(entry - stop)
        if (risk <= 0.0) return null

        val oppositeWall = if (direction > 0) score.resistance else score.support
        val cycleRoom = max(fiveSessionMove * 0.90, 2.4 * risk)
        val wallRoom = if (oppositeWall != null && (oppositeWall - entry) * direction > 0.0) {
            TARGET_PULLBACK * abs(oppositeWall - entry)
        } else {
            0.0
        }
        // Multi-session swing can aim for the wider of the cycle expected move or opposite wall.
        val usableRoom = max(wallRoom, cycleRoom)
        if (usableRoom < SWING_MIN_RR * risk) return null

        val side = if (direction > 0) "BUY" else "SELL"
        return SetupTracker.Proposal(
            direction = direction,
            label = "$side F&O cycle swing · ${score.daysToExpiry}d DTE",
            trigger = round2(entry),
            stop = round2(stop),
            target1 = round2(entry + direction * T1_FRACTION * usableRoom),
            target2 = round2(entry + direction * T2_FRACTION * usableRoom),
            target3 = round2(entry + direction * usableRoom),
            entryType = EntryType.LIMIT,
            expiryDay = false,
            compositeScore = score.score,
            strength = score.strength
        )
    }

    private fun hasValidGeometry(score: CompositeScore): Boolean =
        score.spot > 0.0 && score.expectedMove > 0.0

    private fun effectiveStep(score: CompositeScore): Double =
        if (score.strikeStep > 0.0) score.strikeStep else max(score.spot * 0.005, 0.5)

    private fun passesConfluenceGate(
        score: CompositeScore,
        direction: Int,
        minOpinionated: Int,
        maxDissenters: Int,
        minStrengthFallback: Int
    ): Boolean {
        val votes = score.votes.ifEmpty { CompositeScoreEngine.parseBreakdown(score.breakdown) }
        if (votes.isEmpty()) {
            return score.strength >= minStrengthFallback
        }
        val opinionated = votes.values.filter { abs(it) >= CompositeScoreEngine.OPINIONATED_VOTE }
        if (opinionated.size < minOpinionated) return false
        val dissenters = opinionated.count { it * direction < 0.0 }
        return dissenters <= maxDissenters
    }

    private fun boundedRoom(
        entry: Double,
        direction: Int,
        oppositeWall: Double?,
        defaultRoom: Double
    ): Double {
        if (oppositeWall != null && (oppositeWall - entry) * direction > 0.0) {
            return TARGET_PULLBACK * abs(oppositeWall - entry)
        }
        return defaultRoom
    }

    private fun round2(value: Double): Double = Math.round(value * 100.0) / 100.0

    private fun trimZeros(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else String.format(Locale.US, "%.2f", value)
}
