package com.example.domain.score

import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sign

/** Direction a factor leans, in [-1, +1]. Null means the factor had no usable reading. */
typealias FactorVote = Double?

/** Headline read produced from one option-chain snapshot. */
data class CompositeScore(
    /** -100 (strongly bearish) to +100 (strongly bullish). */
    val score: Int,
    val label: String,
    /** 0-100 conviction: how strong the score is, and how much the factors agree with it. */
    val strength: Int,
    val pcr: Double,
    val support: Double?,
    val resistance: Double?,
    val maxPain: Double?,
    val votes: Map<String, Double>,
    /** Factors with no usable reading this run, e.g. skew before its baseline exists. */
    val missingFactors: List<String>,
    val breakdown: String,
    /**
     * The chain geometry the score was read from, carried along so a consumer does not have to
     * re-derive it from a snapshot it no longer holds.
     *
     * [ChainSniper] and [com.example.domain.options.FnoStructurePlan] both need the spot, the
     * strike step and the expected move alongside the walls, and the alternative — passing a score
     * and four loose doubles that have to agree with it — is how a level gets priced against the
     * wrong spot. Defaulted so that a test constructing a score by hand need only set what it
     * asserts on.
     *
     * [expectedMove] is a **to-expiry** figure, not a daily one: `spot * atmIv * sqrt(dte / 365)`.
     * Anything reasoning over a shorter horizon has to scale it down — see [ChainSniper.moveOver].
     */
    val spot: Double = 0.0,
    val strikeStep: Double = 0.0,
    val expectedMove: Double = 0.0,
    val daysToExpiry: Int = 0
)

/**
 * Composite option-chain read, ported from the NSE dashboard's `compute_analysis`.
 *
 * Five factors each vote in [-1, +1] and are combined by weight into a score in [-100, +100].
 * A factor with no usable reading is dropped and the remaining weights are renormalised, so a
 * missing skew baseline shrinks the panel rather than silently counting as neutral.
 *
 * Pure Kotlin over [OptionChainSnapshot]; no clock, no I/O, no Android.
 */
object CompositeScoreEngine {

    const val FACTOR_PCR = "pcr"
    const val FACTOR_WALLS = "walls"
    const val FACTOR_OI_FLOW = "oi_flow"
    const val FACTOR_SKEW = "skew"
    const val FACTOR_MAX_PAIN = "max_pain"

    /** Factor weights before the max-pain decay is applied. */
    val WEIGHTS: Map<String, Int> = mapOf(
        FACTOR_PCR to 25,
        FACTOR_WALLS to 20,
        FACTOR_OI_FLOW to 20,
        FACTOR_SKEW to 15,
        FACTOR_MAX_PAIN to 20
    )

    /**
     * PCR to vote, interpolated through these points rather than stepped between zones.
     *
     * The curve matters: with hard zone steps, a PCR drifting across 0.90 flips its vote between
     * 0 and -1 and swings the composite by about 25 points between two runs of an unchanged market.
     * Both tails bend back toward zero because an extreme PCR is a contrarian reading, not a
     * stronger one.
     */
    val PCR_CURVE: List<Pair<Double, Double>> = listOf(
        0.65 to 0.5,
        0.75 to -0.5,
        0.85 to -1.0,
        0.95 to 0.0,
        1.075 to 1.0,
        1.225 to 0.5,
        1.35 to -0.5
    )

    /** Risk-reversal change, in IV points, that counts as no change at all. */
    const val SKEW_DEADBAND = 0.5

    /** Risk-reversal change, in IV points, that earns a full vote. */
    const val SKEW_FULL = 2.0

    /** Spot within this percentage of max pain is pinned, not pulled. */
    /**
     * Vote magnitude at which a factor counts as having an opinion rather than sitting neutral.
     *
     * Shared with [ChainSniper], which gates on how many factors have a view and how many of them
     * disagree. Two definitions of "opinionated" would let the score's own agreement figure and the
     * sniper's dissent count describe different sets of factors.
     */
    const val OPINIONATED_VOTE = 0.2

    const val MAX_PAIN_DEADBAND_PCT = 0.15

    /** Percentage gap from max pain that earns a full vote. */
    const val MAX_PAIN_FULL_PCT = 0.5

    fun clamp(x: Double, lo: Double = -1.0, hi: Double = 1.0): Double = x.coerceIn(lo, hi)

    /** Votes are kept to three decimals, so a stored breakdown reads the same as it scored. */
    private fun round3(x: Double): Double = Math.round(x * 1000.0) / 1000.0

    /** Piecewise-linear PCR vote; flat beyond either end of the curve. */
    fun pcrVote(pcr: Double): Double {
        if (!pcr.isFinite()) return 0.0
        val pts = PCR_CURVE
        if (pcr <= pts.first().first) return pts.first().second
        if (pcr >= pts.last().first) return pts.last().second
        for (i in 0 until pts.size - 1) {
            val (x0, y0) = pts[i]
            val (x1, y1) = pts[i + 1]
            if (pcr in x0..x1) {
                val t = if (x1 == x0) 0.0 else (pcr - x0) / (x1 - x0)
                return y0 + (y1 - y0) * t
            }
        }
        return 0.0
    }

    /**
     * Put OI below spot against call OI above it, each strike weighted by closeness: full weight at
     * spot, fading to zero at [span].
     *
     * Weighting by distance is the point. Comparing the two single largest strikes lets a far-away
     * round number carry as much as the strike price is actually sitting on.
     */
    fun wallBalanceVote(rows: List<ChainView>, spot: Double, span: Double): FactorVote {
        if (span <= 0.0) return null
        var putWeighted = 0.0
        var callWeighted = 0.0
        for (r in rows) {
            val below = spot - r.strike
            if (below >= 0.0 && below < span) putWeighted += r.putOi * (1.0 - below / span)
            val above = r.strike - spot
            if (above >= 0.0 && above < span) callWeighted += r.callOi * (1.0 - above / span)
        }
        if (putWeighted <= 0.0 || callWeighted <= 0.0) return null
        return round3(clamp(ln(putWeighted / callWeighted) / ln(2.0)))
    }

    /**
     * Near-the-money build-up direction, read from OI change *and* premium change together.
     *
     * Counting every rise in open interest as "writing" cannot tell a buyer from a writer. Pairing
     * the OI change with the premium's direction separates them: calls gaining OI on a rising
     * premium are being bought, while puts gaining OI on a falling premium are being written.
     */
    fun oiFlowVote(rows: List<ChainView>): FactorVote {
        var net = 0.0
        var total = 0.0
        for (r in rows) {
            if (r.callOiChange != 0.0 && r.callPriceChange != 0.0) {
                net += abs(r.callOiChange) * sign(r.callPriceChange)
                total += abs(r.callOiChange)
            }
            if (r.putOiChange != 0.0 && r.putPriceChange != 0.0) {
                net -= abs(r.putOiChange) * sign(r.putPriceChange)
                total += abs(r.putOiChange)
            }
        }
        return if (total > 0.0) round3(clamp(net / total)) else null
    }

    /**
     * Risk reversal: out-of-the-money put IV minus call IV at equal distance from spot, a
     * 25-delta proxy. Null when either side has no usable IV.
     */
    fun riskReversal(rows: List<ChainView>, spot: Double, distance: Double): Double? {
        val put = ivNearest(rows, spot - distance) { it.putIv }
        val call = ivNearest(rows, spot + distance) { it.callIv }
        return if (put != null && call != null) put - call else null
    }

    /**
     * Skew vote from the risk reversal against its own recent baseline.
     *
     * Absolute skew is mostly a carry artefact, so only the *change* is read. The sign is inverted:
     * puts richening relative to calls is a bearish shift.
     */
    fun skewVote(riskReversal: Double?, baseline: Double?): FactorVote {
        if (riskReversal == null || baseline == null) return null
        val deviation = riskReversal - baseline
        if (abs(deviation) < SKEW_DEADBAND) return 0.0
        return round3(clamp(-deviation / SKEW_FULL))
    }

    /** Pull toward max pain, ignored while spot is effectively sitting on it. */
    fun maxPainVote(maxPain: Double?, spot: Double): FactorVote {
        if (maxPain == null || maxPain <= 0.0 || spot <= 0.0) return null
        val gapPct = (maxPain - spot) / spot * 100.0
        if (abs(gapPct) < MAX_PAIN_DEADBAND_PCT) return 0.0
        return clamp(gapPct / MAX_PAIN_FULL_PCT)
    }

    /**
     * Max pain only binds as expiry approaches, so its weight decays with days to expiry. On a
     * monthly contract three weeks out, pinning explains very little.
     */
    fun maxPainWeightFactor(daysToExpiry: Int): Double = when {
        daysToExpiry <= 1 -> 1.0
        daysToExpiry <= 3 -> 0.7
        daysToExpiry <= 5 -> 0.4
        else -> 0.2
    }

    /** Strike with the most call open interest above spot: the ceiling writers are defending. */
    fun resistanceWall(rows: List<ChainView>, spot: Double): Double? =
        rows.filter { it.strike >= spot && it.callOi > 0.0 }.maxByOrNull { it.callOi }?.strike

    /** Strike with the most put open interest below spot. */
    fun supportWall(rows: List<ChainView>, spot: Double): Double? =
        rows.filter { it.strike <= spot && it.putOi > 0.0 }.maxByOrNull { it.putOi }?.strike

    fun label(score: Int): String = when {
        score >= 60 -> "STRONG BULLISH"
        score >= 25 -> "BULLISH"
        score > -25 -> "NEUTRAL"
        score > -60 -> "BEARISH"
        else -> "STRONG BEARISH"
    }

    /**
     * Conviction in 0-100: 60% the score's own magnitude, 40% how many factors with an opinion
     * point the same way as the result.
     *
     * Agreement is counted separately on purpose. A score of +40 produced by four factors pulling
     * together is a different trade from the same +40 produced by two strong factors cancelling
     * two others, and the magnitude alone cannot tell them apart.
     */
    fun strength(score: Int, votes: Map<String, Double>): Int {
        val magnitude = abs(score).coerceAtMost(100).toDouble()
        val direction = when {
            score > 0 -> 1.0
            score < 0 -> -1.0
            else -> 0.0
        }
        val opinionated = votes.values.filter { abs(it) >= OPINIONATED_VOTE }
        val agreement = if (direction == 0.0 || opinionated.isEmpty()) {
            0.0
        } else {
            100.0 * opinionated.count { it * direction > 0 } / opinionated.size
        }
        return (0.6 * magnitude + 0.4 * agreement).toInt().coerceIn(0, 100)
    }

    /**
     * Combines the five factors.
     *
     * [skewBaseline] is the median of recent risk-reversal readings; null until enough runs exist,
     * which drops the skew factor rather than guessing at it. [expectedMove] sizes the wall span
     * and the risk-reversal distance.
     */
    fun evaluate(
        rows: List<ChainView>,
        spot: Double,
        pcr: Double,
        maxPain: Double?,
        daysToExpiry: Int,
        expectedMove: Double,
        skewBaseline: Double? = null
    ): CompositeScore {
        val wallSpan = maxOf(1.5 * expectedMove, 0.005 * spot)
        val step = strikeStep(rows)
        val rrDistance = maxOf(2.0 * step, 0.5 * expectedMove)
        val rr = riskReversal(rows, spot, rrDistance)

        val rawVotes: Map<String, FactorVote> = mapOf(
            FACTOR_PCR to pcrVote(pcr),
            FACTOR_WALLS to wallBalanceVote(rows, spot, wallSpan),
            FACTOR_OI_FLOW to oiFlowVote(rows),
            FACTOR_SKEW to skewVote(rr, skewBaseline),
            FACTOR_MAX_PAIN to maxPainVote(maxPain, spot)
        )

        val weights = WEIGHTS.mapValues { (name, w) ->
            if (name == FACTOR_MAX_PAIN) w * maxPainWeightFactor(daysToExpiry) else w.toDouble()
        }

        val used = rawVotes.filterValues { it != null }.mapValues { it.value!! }
        val totalWeight = used.keys.sumOf { weights[it] ?: 0.0 }
        val score = if (totalWeight > 0.0) {
            (100.0 * used.entries.sumOf { (k, v) -> (weights[k] ?: 0.0) * v } / totalWeight).roundToInt()
        } else {
            0
        }

        return CompositeScore(
            score = score,
            label = label(score),
            strength = strength(score, used),
            pcr = pcr,
            support = supportWall(rows, spot),
            resistance = resistanceWall(rows, spot),
            maxPain = maxPain,
            votes = used,
            missingFactors = rawVotes.filterValues { it == null }.keys.sorted(),
            breakdown = used.entries
                .sortedBy { WEIGHTS.keys.indexOf(it.key) }
                .joinToString(" · ") { (k, v) -> "$k ${fmtSigned(v)}" },
            spot = spot,
            strikeStep = step,
            expectedMove = expectedMove,
            daysToExpiry = daysToExpiry
        )
    }

    /** Most common gap between adjacent strikes; falls back to 1% of the first strike. */
    fun strikeStep(rows: List<ChainView>): Double {
        val strikes = rows.map { it.strike }.distinct().sorted()
        if (strikes.size < 2) return strikes.firstOrNull()?.times(0.01) ?: 1.0
        val gaps = strikes.zipWithNext { a, b -> b - a }.filter { it > 0.0 }
        if (gaps.isEmpty()) return strikes.first() * 0.01
        return gaps.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            ?: gaps.minOrNull()
            ?: 1.0
    }

    private fun ivNearest(rows: List<ChainView>, target: Double, pick: (ChainView) -> Double?): Double? =
        rows.filter { pick(it) != null && pick(it)!! > 0.0 }
            .minByOrNull { abs(it.strike - target) }
            ?.let(pick)

    private fun fmtSigned(v: Double): String = String.format(java.util.Locale.US, "%+.2f", v)

    /**
     * Parses a persisted [CompositeScore.breakdown] string (e.g. "pcr +0.75 · walls +0.60")
     * back into factor votes so stored option-chain reads keep factor-level confluence.
     */
    fun parseBreakdown(breakdown: String): Map<String, Double> {
        if (breakdown.isBlank()) return emptyMap()
        val parsed = LinkedHashMap<String, Double>()
        for (segment in breakdown.split("·")) {
            val parts = segment.trim().split(Regex("\\s+"))
            if (parts.size < 2) continue
            val key = parts[0].trim().lowercase(java.util.Locale.US)
            val value = parts[1].trim().toDoubleOrNull() ?: continue
            if (key in WEIGHTS && value.isFinite()) {
                parsed[key] = clamp(value)
            }
        }
        return parsed
    }

    /**
     * Flat view of one strike, so the engine stays testable without constructing full broker
     * quote objects. [fromSnapshot] adapts a live chain into it.
     */
    data class ChainView(
        val strike: Double,
        val callOi: Double = 0.0,
        val putOi: Double = 0.0,
        val callOiChange: Double = 0.0,
        val putOiChange: Double = 0.0,
        val callPriceChange: Double = 0.0,
        val putPriceChange: Double = 0.0,
        val callIv: Double? = null,
        val putIv: Double? = null
    )

    fun fromSnapshot(snapshot: OptionChainSnapshot): List<ChainView> =
        snapshot.rows.map { fromRow(it) }

    fun fromRow(row: OptionChainRow): ChainView = ChainView(
        strike = row.strikePrice.toDouble(),
        callOi = row.call?.openInterest?.toDouble() ?: 0.0,
        putOi = row.put?.openInterest?.toDouble() ?: 0.0,
        callOiChange = row.call?.oiChange?.toDouble() ?: 0.0,
        putOiChange = row.put?.oiChange?.toDouble() ?: 0.0,
        callPriceChange = row.call?.netChange?.toDouble() ?: 0.0,
        putPriceChange = row.put?.netChange?.toDouble() ?: 0.0,
        callIv = row.call?.greeks?.ivPercent,
        putIv = row.put?.greeks?.ivPercent
    )
}
