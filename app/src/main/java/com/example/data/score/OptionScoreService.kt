package com.example.data.score

import com.example.data.feed.live.AngelScripMasterStore
import com.example.data.local.OptionScoreDao
import com.example.data.local.OptionScoreEntity
import com.example.data.local.RiskReversalSampleEntity
import com.example.data.repository.MarketDataRepository
import com.example.domain.analysis.SessionCalendar
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.model.MarketSegment
import com.example.domain.options.ChainRefreshPlan
import com.example.domain.options.OptionChainEligibility
import com.example.domain.scan.ScanUniverse
import com.example.domain.score.CompositeScore
import com.example.domain.score.CompositeScoreEngine
import com.example.domain.score.SkewBaseline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Produces the composite option-chain read for an underlying and remembers it.
 *
 * This is the producer the scoring engine was written against and did not have: the engine is pure
 * arithmetic over a chain, and this is what fetches chains, feeds them in, and persists the result
 * together with the risk-reversal history the skew factor needs.
 *
 * Chains are expensive — about three API calls each — so nothing here decides *which* underlyings to
 * refresh. That is [ChainRefreshPlan]'s job, and the caller passes the plan's output in.
 */
@Singleton
class OptionScoreService @Inject constructor(
    private val marketDataRepository: MarketDataRepository,
    private val scripMasterStore: AngelScripMasterStore,
    private val dao: OptionScoreDao
) {

    /** Latest score per underlying, strongest bull first. */
    val scores: Flow<List<StoredScore>> =
        dao.observeScores().map { rows -> rows.map { it.toStored() } }

    /** A persisted score with its age, so a stale reading cannot pass for a live one. */
    data class StoredScore(
        val underlying: String,
        val expiry: String,
        val score: Int,
        val label: String,
        val strength: Int,
        val pcr: Double,
        val support: Double?,
        val resistance: Double?,
        val maxPain: Double?,
        val spot: Double,
        val daysToExpiry: Int,
        val strikeStep: Double,
        val expectedMove: Double,
        val breakdown: String,
        val missingFactors: List<String>,
        val updatedAtMillis: Long
    ) {
        /**
         * This row read back as a [CompositeScore], so the pure readers can be used on stored data.
         *
         * [CompositeScore.votes] is reconstructed from the persisted [breakdown] string rather
         * than stored directly, so factor-level readers such as
         * [com.example.domain.score.ChainSniper] see the same panel a live read would. The
         * reconstruction is lossy in one way only: [breakdown] renders each vote to two decimals
         * while the live value carries three, so a vote sitting exactly on a gate's boundary can
         * round across it. A row whose breakdown is blank or unparseable yields no votes, and the
         * factor-level readers decline rather than guess.
         */
        fun chainRead(): CompositeScore = CompositeScore(
            score = score,
            label = label,
            strength = strength,
            pcr = pcr,
            support = support,
            resistance = resistance,
            maxPain = maxPain,
            votes = CompositeScoreEngine.parseBreakdown(breakdown),
            missingFactors = missingFactors,
            breakdown = breakdown,
            spot = spot,
            strikeStep = strikeStep,
            expectedMove = expectedMove,
            daysToExpiry = daysToExpiry
        )

        fun ageMillis(nowMillis: Long): Long = max(0L, nowMillis - updatedAtMillis)

        /** True once the reading is older than [maxAgeMillis]; the default is four scan cycles. */
        fun isStale(nowMillis: Long, maxAgeMillis: Long = TimeUnit.MINUTES.toMillis(20)): Boolean =
            ageMillis(nowMillis) > maxAgeMillis
    }

    /**
     * The underlyings worth scoring, split into the ones refreshed every cycle and the rotating tail.
     *
     * Indices lead because they are what most setups trade and their chains move fastest. The tail
     * is every F&O stock the scrip master knows about, unioned with the offline seed so a cold start
     * still has something to work with.
     */
    /**
     * Resolves the exchange segment for an option-chain [underlying], honoring both the canonical
     * core sets in [ScanUniverse] and live MCX/BFO contract listings from the broker scrip master.
     */
    fun segmentFor(underlying: String): MarketSegment {
        val canonical = ScanUniverse.canonical(underlying)
        val fallback = ScanUniverse.defaultSegment(canonical)
        if (fallback != MarketSegment.NSE) return fallback
        if (canonical in scripMasterStore.optionUnderlyings(setOf("MCX"))) return MarketSegment.MCX
        if (canonical in scripMasterStore.optionUnderlyings(setOf("BFO"))) return MarketSegment.BSE
        return MarketSegment.NSE
    }

    fun candidates(watchlistSymbols: Collection<String> = emptyList()): Candidates {
        val known = scripMasterStore.optionUnderlyings()
        val indices = OptionChainEligibility.indexUnderlyings.toList()

        // Watchlist names that have a chain are refreshed every cycle too: the user is looking at
        // them, and a score they can see going stale is worse than one they never had.
        val watchlist = watchlistSymbols
            .mapNotNull { OptionChainEligibility.resolveUnderlyingForSymbol(it, known) }
            .filter { it !in indices }
            .distinct()

        // Always include the core MCX option underlyings alongside scrip-master & NSE F&O seeds so
        // evening MCX sessions (when NSE/BSE are closed) still refresh and score MCX chains even
        // before the user adds commodities to their watchlist or before the scrip master loads.
        val tail = (known + OptionChainEligibility.mcxUnderlyings + OptionChainEligibility.SEED_NSE_FO_STOCK_UNDERLYINGS)
            .filter { it !in indices && it !in watchlist }
            .distinct()
            .sorted()

        return Candidates(alwaysOn = indices + watchlist, rotating = tail)
    }

    data class Candidates(val alwaysOn: List<String>, val rotating: List<String>)

    /**
     * Scores every underlying the plan selected for this [cycle], returning what it managed.
     *
     * A failure on one underlying is recorded and skipped rather than abandoning the cycle: a stock
     * whose chain is thin or whose contracts have just rolled must not cost the indices their score.
     */
    suspend fun refreshCycle(
        cycle: Long,
        watchlistSymbols: Collection<String> = emptyList(),
        callBudget: Int = ChainRefreshPlan.DEFAULT_CALL_BUDGET,
        nowMillis: Long = System.currentTimeMillis()
    ): CycleResult {
        // Pre-flight Scrip Master once per cycle with a hard timeout so a slow/failing 45 MB
        // mobile download cannot stall every underlying sequentially.
        if (!scripMasterStore.isLoaded()) {
            val preload = withTimeoutOrNull(SCRIP_MASTER_PRELOAD_TIMEOUT_MS) {
                scripMasterStore.ensureLoaded()
            }
            if (preload == null || (preload.isFailure && !scripMasterStore.isLoaded())) {
                val reason = preload?.exceptionOrNull()?.message
                    ?.takeIf { it.isNotBlank() }
                    ?: "Timed out downloading Angel One Scrip Master on mobile network"
                return CycleResult(
                    requested = emptyList(),
                    scored = emptyMap(),
                    failed = emptyList(),
                    tailCoverageCycles = 0,
                    lastFailureReason = reason
                )
            }
        }

        val candidates = candidates(watchlistSymbols)
        val selected = ChainRefreshPlan.plan(
            alwaysOn = candidates.alwaysOn,
            rotating = candidates.rotating,
            cycle = cycle,
            callBudget = callBudget,
            // Only chains whose own market is trading are worth a call. Using segmentFor() ensures
            // MCX commodities (including mini/micro contracts from the scrip master) stay tradeable
            // during evening MCX hours while closed NSE/BSE chains are skipped.
            isTradeable = { underlying ->
                SessionCalendar.isMarketOpen(nowMillis, segmentFor(underlying))
            }
        )

        val scored = mutableMapOf<String, CompositeScore>()
        val failed = mutableListOf<String>()
        var firstFailureReason: String? = null
        var consecutiveSystemicFailures = 0

        for (underlying in selected) {
            val outcome = try {
                refreshWithDiagnostic(underlying, nowMillis)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }

            val value = outcome.getOrNull()
            if (value != null) {
                scored[underlying] = value
                consecutiveSystemicFailures = 0
            } else {
                failed += underlying
                val errMsg = outcome.exceptionOrNull()?.message?.trim().orEmpty()
                if (firstFailureReason == null && errMsg.isNotBlank()) {
                    firstFailureReason = errMsg
                }
                if (isSystemicBrokerFailure(errMsg)) {
                    consecutiveSystemicFailures++
                    if (scored.isEmpty() && consecutiveSystemicFailures >= MAX_CONSECUTIVE_SYSTEMIC_FAILURES) {
                        break
                    }
                } else {
                    consecutiveSystemicFailures = 0
                }
            }
        }

        return CycleResult(
            requested = selected,
            scored = scored,
            failed = failed,
            tailCoverageCycles = ChainRefreshPlan.cyclesToCoverTail(
                alwaysOnCount = candidates.alwaysOn.size,
                rotatingCount = candidates.rotating.size,
                callBudget = callBudget
            ),
            lastFailureReason = if (scored.isEmpty()) firstFailureReason else null
        )
    }

    data class CycleResult(
        val requested: List<String>,
        val scored: Map<String, CompositeScore>,
        val failed: List<String>,
        /** Cycles before the rotating tail is covered once, so staleness can be reported honestly. */
        val tailCoverageCycles: Int,
        /** First actionable broker/network error when a cycle fails to score any chains. */
        val lastFailureReason: String? = null
    )

    /**
     * Fetches one chain, scores it, and stores both the score and this run's risk reversal.
     *
     * Returns null when the chain cannot be read or carries too little to score — a thin chain
     * should leave the previous score standing rather than overwrite it with noise.
     */
    suspend fun refresh(underlying: String, nowMillis: Long = System.currentTimeMillis()): CompositeScore? =
        refreshWithDiagnostic(underlying, nowMillis).getOrNull()

    private suspend fun refreshWithDiagnostic(
        underlying: String,
        nowMillis: Long
    ): Result<CompositeScore> {
        val fetched = withTimeoutOrNull(PER_CHAIN_TIMEOUT_MS) {
            marketDataRepository.fetchLiveOptionChain(
                underlying = underlying,
                expiry = null,
                strikeWindow = ChainRefreshPlan.SCORING_STRIKE_WINDOW
            )
        } ?: return Result.failure(
            IllegalStateException("Timed out fetching $underlying option chain")
        )

        val snapshot = fetched.getOrElse { return Result.failure(it) }
        if (snapshot.rows.size < MIN_ROWS_TO_SCORE) {
            return Result.failure(
                IllegalStateException("Thin option chain for $underlying (${snapshot.rows.size} strikes)")
            )
        }

        val score = evaluate(snapshot, nowMillis)
            ?: return Result.failure(IllegalStateException("Unable to score $underlying option chain"))
        persist(snapshot, score, nowMillis)
        return Result.success(score)
    }

    /** The scoring itself, split out so it can be exercised against a snapshot with no broker. */
    suspend fun evaluate(snapshot: OptionChainSnapshot, nowMillis: Long): CompositeScore? {
        val rows = CompositeScoreEngine.fromSnapshot(snapshot)
        if (rows.isEmpty()) return null

        val spot = snapshot.spotPrice.toDouble()
        if (spot <= 0.0) return null

        val daysToExpiry = daysToExpiry(snapshot.expiry, nowMillis)
        val expectedMove = expectedMove(snapshot, spot, daysToExpiry)

        val samples = dao.recentRiskReversals(
            underlying = snapshot.underlying,
            expiry = snapshot.expiry,
            limit = SkewBaseline.MAX_SAMPLES
        )

        return CompositeScoreEngine.evaluate(
            rows = rows,
            spot = spot,
            pcr = snapshot.pcr,
            maxPain = snapshot.maxPainStrike?.toDouble(),
            daysToExpiry = daysToExpiry,
            expectedMove = expectedMove,
            skewBaseline = SkewBaseline.of(samples)
        )
    }

    private suspend fun persist(snapshot: OptionChainSnapshot, score: CompositeScore, nowMillis: Long) {
        dao.upsertScore(
            OptionScoreEntity(
                underlying = snapshot.underlying,
                expiry = snapshot.expiry,
                score = score.score,
                label = score.label,
                strength = score.strength,
                pcr = score.pcr,
                support = score.support,
                resistance = score.resistance,
                maxPain = score.maxPain,
                spot = snapshot.spotPrice.toDouble(),
                daysToExpiry = daysToExpiry(snapshot.expiry, nowMillis),
                strikeStep = score.strikeStep,
                expectedMove = score.expectedMove,
                breakdown = score.breakdown,
                missingFactors = score.missingFactors.joinToString(","),
                updatedAtMillis = nowMillis
            )
        )

        // Record this run's risk reversal whether or not the factor could vote yet: that is exactly
        // how the baseline gets built, and the first six runs contribute nothing else.
        val rows = CompositeScoreEngine.fromSnapshot(snapshot)
        val spot = snapshot.spotPrice.toDouble()
        val step = CompositeScoreEngine.strikeStep(rows)
        val distance = maxOf(2.0 * step, 0.5 * expectedMove(snapshot, spot, daysToExpiry(snapshot.expiry, nowMillis)))
        val rr = CompositeScoreEngine.riskReversal(rows, spot, distance)
        if (rr != null && rr.isFinite()) {
            dao.insertRiskReversal(
                RiskReversalSampleEntity(
                    underlying = snapshot.underlying,
                    expiry = snapshot.expiry,
                    riskReversal = rr,
                    observedAtMillis = nowMillis
                )
            )
            dao.trimRiskReversals(snapshot.underlying, snapshot.expiry, SkewBaseline.MAX_SAMPLES)
        }
    }

    /**
     * Expected move to expiry, from at-the-money implied volatility.
     *
     * `spot * iv * sqrt(dte / 365)` is the standard one-sigma estimate. It sizes the wall span and
     * the risk-reversal distance, so getting it roughly right matters more than precisely: too small
     * and the wall factor sees only the ATM strike, too large and it averages in strikes nobody is
     * trading. Falls back to a flat percentage of spot when the chain carries no ATM IV.
     */
    private fun expectedMove(snapshot: OptionChainSnapshot, spot: Double, daysToExpiry: Int): Double {
        val iv = snapshot.atmIvPercent?.takeIf { it > 0.0 }?.div(100.0)
            ?: return spot * FALLBACK_EXPECTED_MOVE_PCT
        val years = (daysToExpiry.coerceAtLeast(1)).toDouble() / 365.0
        val move = spot * iv * sqrt(years)
        return if (move.isFinite() && move > 0.0) move else spot * FALLBACK_EXPECTED_MOVE_PCT
    }

    private fun daysToExpiry(expiry: String, nowMillis: Long): Int {
        val expiryMillis = OptionGreeksCalculator.parseExpiryToMillis(expiry) ?: return DEFAULT_DTE
        val days = (expiryMillis - nowMillis).toDouble() / TimeUnit.DAYS.toMillis(1).toDouble()
        return when {
            !days.isFinite() -> DEFAULT_DTE
            days <= 0.0 -> 0
            else -> days.toInt().coerceAtMost(400)
        }
    }

    /** Drops risk-reversal samples older than the baseline can use. */
    suspend fun prune(nowMillis: Long = System.currentTimeMillis()) {
        dao.pruneSamplesBefore(nowMillis - TimeUnit.DAYS.toMillis(SAMPLE_RETENTION_DAYS))
    }

    private fun OptionScoreEntity.toStored(): StoredScore = StoredScore(
        underlying = underlying,
        expiry = expiry,
        score = score,
        label = label,
        strength = strength,
        pcr = pcr,
        support = support,
        resistance = resistance,
        maxPain = maxPain,
        spot = spot,
        daysToExpiry = daysToExpiry,
        strikeStep = strikeStep,
        expectedMove = expectedMove,
        breakdown = breakdown,
        missingFactors = missingFactors.split(",").filter { it.isNotBlank() },
        updatedAtMillis = updatedAtMillis
    )

    companion object {
        /**
         * Strikes a chain needs before it is worth scoring. Below this the wall and flow factors are
         * reading two or three strikes and the score is noise dressed as a number.
         */
        const val MIN_ROWS_TO_SCORE = 5

        /** Used when the chain reports no ATM IV: a plain 1% of spot. */
        const val FALLBACK_EXPECTED_MOVE_PCT = 0.01

        /** Assumed when an expiry label cannot be parsed — a weekly's worth of time. */
        const val DEFAULT_DTE = 7

        const val SAMPLE_RETENTION_DAYS = 7L

        private const val SCRIP_MASTER_PRELOAD_TIMEOUT_MS = 45_000L
        private const val PER_CHAIN_TIMEOUT_MS = 22_000L
        private const val MAX_CONSECUTIVE_SYSTEMIC_FAILURES = 2

        /**
         * Identifies broker-wide or network-wide errors where continuing to query remaining
         * underlyings sequentially would only burn time and rate limits.
         */
        internal fun isSystemicBrokerFailure(message: String?): Boolean {
            if (message.isNullOrBlank()) return false
            val lower = message.lowercase(Locale.US)
            return listOf(
                "credential",
                "login",
                "totp",
                "mpin",
                "unauthorized",
                "invalid token",
                "403",
                "429",
                "rate limit",
                "access denied",
                "timed out",
                "timeout",
                "scrip master",
                "unable to resolve",
                "failed to connect",
                "network",
                "socket",
                "temporarily unavailable",
                "cooldown"
            ).any { it in lower }
        }
    }
}
