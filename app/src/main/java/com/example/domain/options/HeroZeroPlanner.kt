package com.example.domain.options

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.MarketSegment
import com.example.domain.score.ChainSniper
import com.example.domain.score.CompositeScore
import com.example.domain.score.CompositeScoreEngine
import com.example.domain.score.EntryType
import com.example.domain.score.SessionTimes
import com.example.domain.score.SetupTracker
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/** Expiry-day execution window relative to the exchange's regular session close. */
enum class HeroZeroWindow(val badge: String, val detail: String) {
    /** Final 60–15 min before close (e.g. 14:30–15:15 IST incl. 3 PM institutional candle). */
    GAMMA_BLAST(
        badge = "Prime Gamma Window",
        detail = "Peak gamma acceleration & short-covering window (final 60m before close)"
    ),
    /** 150–60 min before close (e.g. 13:00–14:30 IST afternoon OI crossover & range breakout). */
    OI_BREAKOUT(
        badge = "OI Breakout Window",
        detail = "Afternoon OI unwinding & intraday range breakout window"
    ),
    /** Earlier than 150 min before close (morning theta bleed zone; only ultra-high conviction). */
    THETA_WAIT(
        badge = "Theta Zone · High Bar",
        detail = "Morning theta decay zone — requires strong OI-wall squeeze (score 55+)"
    ),
    /** Non-expiry day preview for the nearest upcoming expiry contract. */
    UPCOMING_EXPIRY(
        badge = "Expiry Radar",
        detail = "Activates automatically on 0d DTE (Expiry Day)"
    )
}

/** Structural option-chain archetype driving a Hero Zero gamma breakout. */
enum class HeroZeroArchetype(val label: String) {
    SHORT_COVERING_SQUEEZE("OI Wall Short-Covering Squeeze"),
    PCR_EXTREME_TRAP("PCR Trap Short-Covering"),
    MAX_PAIN_BREAKAWAY("Max Pain Pin Breakaway"),
    GAMMA_MOMENTUM_BLAST("Expiry Gamma Momentum Blast")
}

/**
 * Structured expiry-day "Hero Zero" high-convexity gamma breakout plan derived from a scored
 * option chain ([CompositeScore]).
 *
 * Combines institutional expiry-day mechanics:
 * - OI-wall short-covering & trapped-writer detection
 * - Extreme PCR trap & Max Pain pin breakaway detection
 * - Segment-aware time-window scoring (avoiding morning theta bleed, prioritizing afternoon
 *   OI-crossover and final-hour / 3 PM gamma blast windows)
 * - 1–2 step OTM strike selection with Brenner–Subrahmanyam 0-DTE premium estimate & 2x/3x/5x ladder
 * - Hard capital cap (1–2% max risk, no averaging down) and pre-close square-off
 */
data class HeroZeroPlan(
    val underlying: String,
    val direction: Int,
    /** "CE" for bullish breakout, "PE" for bearish breakdown. */
    val optionType: String,
    val strike: Double,
    /** Ready-to-scan contract label, e.g. "NIFTY 24650 CE". */
    val contractLabel: String,
    val spot: Double,
    val breakoutTrigger: Double,
    val wallInvalidation: Double,
    val target1Spot: Double,
    val target2Spot: Double,
    val target3Spot: Double,
    val target4Spot: Double,
    val target5Spot: Double,
    /** Brenner–Subrahmanyam 0-DTE OTM estimate in option-premium points. */
    val estimatedOptionPremium: Double,
    val target1xPremium: Double,
    val target2xPremium: Double,
    val target3xPremium: Double,
    val target4xPremium: Double,
    val target5xPremium: Double,
    val daysToExpiry: Int,
    val expiry: String,
    /** True when the contract expires today (0 DTE) and the Hero Zero trade is live. */
    val isLiveExpiryDay: Boolean,
    val chainScore: Int,
    /** 0..100 Hero Zero quality score blending chain conviction, OI-wall squeeze, and time window. */
    val heroScore: Int,
    val archetype: HeroZeroArchetype,
    val window: HeroZeroWindow,
    val catalyst: String,
    val exitRule: String,
    val capitalRule: String = "Size 1–2% max risk capital · Move SL to cost at 50% of 1x · Trail 0.5R from 1x → 5x"
) {
    val isBullish: Boolean get() = direction > 0
}

/**
 * Pure option-chain Hero Zero trade planner & [SetupTracker.Proposal] generator.
 */
object HeroZeroPlanner {

    const val MIN_SCORE_PRIME = 38
    const val MIN_SCORE_THETA_ZONE = 55
    const val MIN_RR = 2.0
    const val T1_FRACTION = 0.45
    const val T2_FRACTION = 0.75

    private val TIME_HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)

    /** Determines the active expiry-day time window for [segment] at [nowMillis]. */
    fun windowFor(
        nowMillis: Long,
        segment: MarketSegment,
        daysToExpiry: Int
    ): HeroZeroWindow {
        if (daysToExpiry > 0) return HeroZeroWindow.UPCOMING_EXPIRY
        val zone = SessionCalendar.zoneFor(segment)
        val localTime = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalTime()
        val close = SessionCalendar.sessionClose(segment)
        val minsToClose = Duration.between(localTime, close).toMinutes()
        return when {
            minsToClose in 15L..65L -> HeroZeroWindow.GAMMA_BLAST
            minsToClose in 66L..150L -> HeroZeroWindow.OI_BREAKOUT
            minsToClose > 150L -> HeroZeroWindow.THETA_WAIT
            else -> HeroZeroWindow.GAMMA_BLAST
        }
    }

    /** Generates a live 0-DTE Hero Zero [SetupTracker.Proposal] for [SetupTracker]. */
    fun proposeSetup(
        score: CompositeScore,
        sessionMinutes: Long,
        segment: MarketSegment = MarketSegment.NSE,
        nowMillis: Long? = null
    ): SetupTracker.Proposal? {
        if (score.daysToExpiry > 0) return null
        if (score.spot <= 0.0 || score.expectedMove <= 0.0) return null

        val window = if (nowMillis != null) {
            windowFor(nowMillis, segment, score.daysToExpiry)
        } else {
            HeroZeroWindow.OI_BREAKOUT
        }
        val minScore = if (window == HeroZeroWindow.THETA_WAIT) MIN_SCORE_THETA_ZONE else MIN_SCORE_PRIME
        if (abs(score.score) < minScore) return null

        val direction = if (score.score > 0) 1 else -1
        if (!passesConfluence(score, direction)) return null

        val geometry = computeGeometry(score, direction, sessionMinutes, window) ?: return null
        val strike = selectHeroZeroStrike(score, direction, geometry.gammaMove, window)
        val optionType = if (direction > 0) "CE" else "PE"
        val archetype = classifyArchetype(score, direction)
        val shortTag = when (archetype) {
            HeroZeroArchetype.SHORT_COVERING_SQUEEZE -> "Wall Squeeze"
            HeroZeroArchetype.PCR_EXTREME_TRAP -> "PCR Trap"
            HeroZeroArchetype.MAX_PAIN_BREAKAWAY -> "MaxPain Break"
            HeroZeroArchetype.GAMMA_MOMENTUM_BLAST -> "Gamma Blast"
        }

        return SetupTracker.Proposal(
            direction = direction,
            label = "BUY ${trimZeros(strike)} $optionType Hero Zero · $shortTag",
            trigger = round2(geometry.trigger),
            stop = round2(geometry.stop),
            // 1x triggers post-T1 0.5R trailing stop; 3x books mid-runner; 5x is the final Hero target.
            target1 = round2(geometry.target1),
            target2 = round2(geometry.target3),
            target3 = round2(geometry.target5),
            entryType = EntryType.STOP,
            expiryDay = true,
            compositeScore = score.score,
            strength = score.strength
        )
    }

    /** Builds a full [HeroZeroPlan] for a live 0-DTE Hero Zero card. */
    fun plan(
        underlying: String,
        expiry: String,
        score: CompositeScore,
        sessionMinutes: Long,
        segment: MarketSegment = MarketSegment.NSE,
        nowMillis: Long = System.currentTimeMillis(),
        directionOverride: Int? = null
    ): HeroZeroPlan? {
        if (score.spot <= 0.0 || score.expectedMove <= 0.0) return null
        val direction = when {
            directionOverride != null && directionOverride != 0 -> if (directionOverride > 0) 1 else -1
            score.score > 0 -> 1
            score.score < 0 -> -1
            else -> return null
        }
        val window = windowFor(nowMillis, segment, score.daysToExpiry)
        val geometry = computeGeometry(score, direction, sessionMinutes, window) ?: return null
        return buildPlan(
            underlying = underlying,
            expiry = expiry,
            score = score,
            segment = segment,
            direction = direction,
            geometry = geometry,
            window = window,
            isLiveExpiryDay = score.daysToExpiry <= 0
        )
    }

    /**
     * Builds an Expiry Radar preview for an upcoming non-expiry chain (`daysToExpiry >= 1`) so
     * users inspecting the Hero Zero filter on non-expiry days see the nearest expiring contracts.
     */
    fun previewUpcoming(
        underlying: String,
        expiry: String,
        score: CompositeScore,
        sessionMinutes: Long,
        segment: MarketSegment = MarketSegment.NSE
    ): HeroZeroPlan? {
        if (score.daysToExpiry <= 0 || score.spot <= 0.0 || score.expectedMove <= 0.0) return null
        val direction = when {
            score.score > 0 -> 1
            score.score < 0 -> -1
            score.pcr >= 1.0 -> 1
            else -> -1
        }
        val geometry = computeGeometry(score, direction, sessionMinutes, HeroZeroWindow.UPCOMING_EXPIRY)
            ?: return null
        return buildPlan(
            underlying = underlying,
            expiry = expiry,
            score = score,
            segment = segment,
            direction = direction,
            geometry = geometry,
            window = HeroZeroWindow.UPCOMING_EXPIRY,
            isLiveExpiryDay = false
        )
    }

    private data class Geometry(
        val gammaMove: Double,
        val trigger: Double,
        val stop: Double,
        val target1: Double,
        val target2: Double,
        val target3: Double,
        val target4: Double,
        val target5: Double
    )

    private fun computeGeometry(
        score: CompositeScore,
        direction: Int,
        sessionMinutes: Long,
        window: HeroZeroWindow
    ): Geometry? {
        val horizon = if (window == HeroZeroWindow.GAMMA_BLAST) 45L else 90L
        val gammaMove = ChainSniper.moveOver(
            expectedMove = score.expectedMove,
            minutes = horizon,
            daysToExpiry = max(1, score.daysToExpiry),
            sessionMinutes = sessionMinutes
        )
        if (gammaMove <= 0.0) return null
        val step = effectiveStep(score)

        // Breakout trigger sits slightly ahead of spot (or right above/below a nearby OI wall
        // to capture trapped-writer short-covering acceleration).
        val oppositeWall = if (direction > 0) score.resistance else score.support
        val trigger = if (oppositeWall != null && (oppositeWall - score.spot) * direction in 0.0..(0.75 * step)) {
            oppositeWall + direction * (0.10 * step)
        } else {
            score.spot + direction * max(0.12 * gammaMove, 0.10 * step)
        }

        // Underlying invalidation sits behind the defended wall or tight 0.42x gamma move.
        val defendedWall = if (direction > 0) score.support else score.resistance
        val baseStopDist = max(0.42 * gammaMove, 0.35 * step)
        val stopDist = if (defendedWall != null && (trigger - defendedWall) * direction > 0.0) {
            min(abs(trigger - defendedWall) + 0.20 * step, baseStopDist * 1.25)
                .coerceAtLeast(0.30 * step)
        } else {
            baseStopDist
        }
        val stop = trigger - direction * stopDist
        val risk = abs(trigger - stop)
        if (risk <= 0.0) return null

        // Full 1x, 2x, 3x, 4x, 5x risk-multiple target ladder (1R → 5R) with dynamic 0.5R trailing SL.
        return Geometry(
            gammaMove = gammaMove,
            trigger = trigger,
            stop = stop,
            target1 = trigger + direction * 1.0 * risk,
            target2 = trigger + direction * 2.0 * risk,
            target3 = trigger + direction * 3.0 * risk,
            target4 = trigger + direction * 4.0 * risk,
            target5 = trigger + direction * 5.0 * risk
        )
    }

    private fun buildPlan(
        underlying: String,
        expiry: String,
        score: CompositeScore,
        segment: MarketSegment,
        direction: Int,
        geometry: Geometry,
        window: HeroZeroWindow,
        isLiveExpiryDay: Boolean
    ): HeroZeroPlan {
        val strike = selectHeroZeroStrike(score, direction, geometry.gammaMove, window)
        val optionType = if (direction > 0) "CE" else "PE"
        val contractLabel = "${underlying.uppercase(Locale.US)} ${trimZeros(strike)} $optionType"
        val estPremium = estimateZeroDteOtmPremium(
            spot = score.spot,
            strike = strike,
            gammaMove = geometry.gammaMove,
            strikeStep = effectiveStep(score),
            window = window
        )
        val archetype = classifyArchetype(score, direction)
        val heroScore = computeHeroScore(score, direction, archetype, window)
        val catalyst = buildCatalyst(score, direction, archetype, isLiveExpiryDay)
        val sqOff = SessionTimes.forSegment(segment).squareOff.format(TIME_HM)
        val exitRule = "Hard exit by $sqOff · SL to cost at 50% of 1x · Trail 0.5R as it moves 1x → 5x"
        return HeroZeroPlan(
            underlying = underlying.uppercase(Locale.US),
            direction = direction,
            optionType = optionType,
            strike = strike,
            contractLabel = contractLabel,
            spot = score.spot,
            breakoutTrigger = round2(geometry.trigger),
            wallInvalidation = round2(geometry.stop),
            target1Spot = round2(geometry.target1),
            target2Spot = round2(geometry.target2),
            target3Spot = round2(geometry.target3),
            target4Spot = round2(geometry.target4),
            target5Spot = round2(geometry.target5),
            estimatedOptionPremium = round2(estPremium),
            target1xPremium = round2(estPremium * 1.5),
            target2xPremium = round2(estPremium * 2.0),
            target3xPremium = round2(estPremium * 3.0),
            target4xPremium = round2(estPremium * 4.0),
            target5xPremium = round2(estPremium * 5.0),
            daysToExpiry = score.daysToExpiry,
            expiry = expiry,
            isLiveExpiryDay = isLiveExpiryDay,
            chainScore = score.score,
            heroScore = heroScore,
            archetype = archetype,
            window = window,
            catalyst = catalyst,
            exitRule = exitRule
        )
    }

    internal fun classifyArchetype(score: CompositeScore, direction: Int): HeroZeroArchetype {
        val step = effectiveStep(score)
        val squeezeWall = if (direction > 0) score.resistance else score.support
        val oiFlowAligned = score.votes[CompositeScoreEngine.FACTOR_OI_FLOW]?.let { it * direction > 0.0 } == true
        if (squeezeWall != null && (squeezeWall - score.spot) * direction in (-0.35 * step)..(1.0 * step)) {
            return HeroZeroArchetype.SHORT_COVERING_SQUEEZE
        }
        val pcrTrap = (direction > 0 && score.pcr in 0.01..0.75) || (direction < 0 && score.pcr >= 1.35)
        if (pcrTrap && oiFlowAligned) {
            return HeroZeroArchetype.PCR_EXTREME_TRAP
        }
        val mp = score.maxPain
        if (mp != null && (score.spot - mp) * direction >= 0.5 * step) {
            return HeroZeroArchetype.MAX_PAIN_BREAKAWAY
        }
        return HeroZeroArchetype.GAMMA_MOMENTUM_BLAST
    }

    internal fun computeHeroScore(
        score: CompositeScore,
        direction: Int,
        archetype: HeroZeroArchetype,
        window: HeroZeroWindow
    ): Int {
        var total = (abs(score.score) * 0.65).toInt()
        val votes = score.votes.ifEmpty { CompositeScoreEngine.parseBreakdown(score.breakdown) }
        val opinionated = votes.values.filter { abs(it) >= CompositeScoreEngine.OPINIONATED_VOTE }
        val agreeing = opinionated.count { it * direction > 0.0 }
        total += agreeing * 5
        total += when (archetype) {
            HeroZeroArchetype.SHORT_COVERING_SQUEEZE -> 14
            HeroZeroArchetype.PCR_EXTREME_TRAP -> 12
            HeroZeroArchetype.MAX_PAIN_BREAKAWAY -> 10
            HeroZeroArchetype.GAMMA_MOMENTUM_BLAST -> 6
        }
        total += when (window) {
            HeroZeroWindow.GAMMA_BLAST -> 15
            HeroZeroWindow.OI_BREAKOUT -> 10
            HeroZeroWindow.THETA_WAIT -> -5
            HeroZeroWindow.UPCOMING_EXPIRY -> 0
        }
        return total.coerceIn(0, 100)
    }

    /**
     * Picks the 1-step OTM strike in the prime final-hour gamma window (highest delta-flip speed)
     * or 1–2 steps OTM earlier in the afternoon when expected move is wide.
     */
    internal fun selectHeroZeroStrike(
        score: CompositeScore,
        direction: Int,
        gammaMove: Double,
        window: HeroZeroWindow = HeroZeroWindow.OI_BREAKOUT
    ): Double {
        val step = effectiveStep(score)
        val atm = round(score.spot / step) * step
        val stepsOtm = when {
            window == HeroZeroWindow.GAMMA_BLAST -> 1
            gammaMove >= 2.2 * step -> 2
            else -> 1
        }
        return atm + direction * stepsOtm * step
    }

    /**
     * Brenner–Subrahmanyam OTM approximation for a 0-DTE option:
     * ATM value decays faster in the final hour (`GAMMA_BLAST`), producing realistic low-ticket
     * OTM Hero Zero premiums while preserving relative strike-step scaling across NIFTY/BANKNIFTY/MCX.
     */
    internal fun estimateZeroDteOtmPremium(
        spot: Double,
        strike: Double,
        gammaMove: Double,
        strikeStep: Double,
        window: HeroZeroWindow = HeroZeroWindow.OI_BREAKOUT
    ): Double {
        val timeFactor = when (window) {
            HeroZeroWindow.GAMMA_BLAST -> 0.24
            HeroZeroWindow.OI_BREAKOUT -> 0.34
            HeroZeroWindow.THETA_WAIT -> 0.42
            HeroZeroWindow.UPCOMING_EXPIRY -> 0.32
        }
        val atmEst = timeFactor * max(gammaMove, strikeStep * 0.6)
        val otmDist = abs(strike - spot)
        val scale = max(gammaMove, strikeStep)
        val decayed = atmEst * exp(-0.95 * (otmDist / scale))
        val floor = max(spot * 0.00025, 1.0)
        return max(decayed, floor)
    }

    private fun buildCatalyst(
        score: CompositeScore,
        direction: Int,
        archetype: HeroZeroArchetype,
        isLiveExpiryDay: Boolean
    ): String {
        val parts = mutableListOf<String>()
        parts += if (isLiveExpiryDay) "0d DTE ${archetype.label}" else "${score.daysToExpiry}d DTE · ${archetype.label}"
        val squeezeWall = if (direction > 0) score.resistance else score.support
        if (squeezeWall != null) {
            val wallWord = if (direction > 0) "Call wall" else "Put wall"
            parts += "$wallWord ${trimZeros(squeezeWall)}"
        }
        score.maxPain?.let { parts += "MP ${trimZeros(it)}" }
        parts += "PCR ${String.format(Locale.US, "%.2f", score.pcr)}"
        return parts.joinToString(" · ")
    }

    private fun passesConfluence(score: CompositeScore, direction: Int): Boolean {
        val votes = score.votes.ifEmpty { CompositeScoreEngine.parseBreakdown(score.breakdown) }
        if (votes.isEmpty()) return score.strength >= 52
        val opinionated = votes.values.filter { abs(it) >= CompositeScoreEngine.OPINIONATED_VOTE }
        if (opinionated.size < 2) return false
        val dissenters = opinionated.count { it * direction < 0.0 }
        return dissenters <= 1
    }

    private fun effectiveStep(score: CompositeScore): Double =
        if (score.strikeStep > 0.0) score.strikeStep else max(score.spot * 0.005, 0.5)

    private fun round2(value: Double): Double = round(value * 100.0) / 100.0

    private fun trimZeros(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else String.format(Locale.US, "%.2f", value)
}
