package com.example.data.scan

import com.example.data.local.SetupTrackerDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.analysis.SessionCalendar
import com.example.domain.engine.MarketClock
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.score.SessionTimes
import com.example.domain.signal.SignalTimingConfig
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.SetupTracker
import com.example.domain.score.TierPolicies
import com.example.domain.score.TrackedSetup
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.round

/**
 * Loads the tracker's state for a symbol, advances it by one run, and writes the result back.
 *
 * The state machine itself is pure, so everything that could go wrong lives here: which session
 * clock the symbol runs on, and getting the state onto disk before the next run reads it. State is
 * persisted after *every* run, including runs that changed nothing, because a run that is lost takes
 * its price interval with it and the next run would judge stops against a range it never saw.
 */
@Singleton
class SetupTrackerRepository @Inject constructor(
    private val dao: SetupTrackerDao
) {

    /** Setups currently open, newest first. */
    val openSetups: Flow<List<TrackedSetup>> =
        dao.observeOpenSetups().map { rows -> rows.map { it.toDomain() } }

    /** Closed setups, newest first: the journal. */
    val closedSetups: Flow<List<TrackedSetup>> =
        dao.observeClosedSetups().map { rows -> rows.map { it.toDomain() } }

    suspend fun loadState(symbol: String): SetupTracker.SymbolState {
        val key = symbol.uppercase()
        val symbolRow = dao.getSymbolState(key)
        val openById = dao.getOpenSetups(key).associateBy { it.id }
        val tiers = dao.getTierStates(key).mapNotNull { row ->
            val tier = SetupTier.ordered.firstOrNull { it.name == row.tier } ?: return@mapNotNull null
            tier to row.toDomain(row.openSetupId?.let { openById[it]?.toDomain() })
        }.toMap()
        return SetupTracker.SymbolState(
            symbol = key,
            tiers = tiers,
            lastSpot = symbolRow?.lastSpot,
            lastDay = symbolRow?.lastDay ?: "",
            lastDayHigh = symbolRow?.lastDayHigh,
            lastDayLow = symbolRow?.lastDayLow,
            runs = symbolRow?.runs ?: 0L
        )
    }

    /**
     * Advances the symbol by one run and returns what happened.
     *
     * [spot] is the price this run observed; [dayHigh], [dayLow] and [dayOpen] come from the session
     * bar and let the tracker account for the range between runs rather than only the two prices it
     * sampled.
     */
    suspend fun run(
        symbol: String,
        segment: MarketSegment?,
        nowMillis: Long,
        spot: Double,
        dayHigh: Double? = null,
        dayLow: Double? = null,
        dayOpen: Double? = null,
        proposals: Map<SetupTier, SetupTracker.Proposal?>,
        expiryDate: LocalDate? = null,
        instrumentType: InstrumentType = InstrumentType.STOCK,
        isExpiringIndexDerivative: Boolean = false,
        minArmToTriggerGapMillis: Long = SignalTimingConfig.minArmToTriggerGapMillis
    ): SetupTracker.Update {
        val zone = SessionCalendar.zoneFor(segment)
        val times = SessionTimes.forInstrument(
            segment = segment,
            instrumentType = instrumentType,
            isExpiringIndexDerivative = isExpiringIndexDerivative
        )
        val sessionOpen = segment == null || MarketClock.isExchangeOpenForSignals(
            segment = segment,
            nowMillis = nowMillis,
            instrumentType = instrumentType,
            isExpiringIndexDerivative = isExpiringIndexDerivative
        )
        val loaded = loadState(symbol)
        val (interval, withInterval) = SetupTracker.interval(
            state = loaded,
            nowMillis = nowMillis,
            zone = zone,
            spot = spot,
            dayHigh = dayHigh,
            dayLow = dayLow,
            dayOpen = dayOpen
        )
        val update = SetupTracker.update(
            state = withInterval,
            nowMillis = nowMillis,
            zone = zone,
            times = times,
            interval = interval,
            proposals = proposals,
            expiryDate = expiryDate,
            minArmToTriggerGapMillis = minArmToTriggerGapMillis,
            canArm = sessionOpen,
            canTrigger = sessionOpen
        )
        persist(update)
        return update
    }

    private suspend fun persist(update: SetupTracker.Update) {
        val state = update.state
        // Closed rows first, then the open ones. A setup that closed on this run is in `closed` and
        // no longer in any tier, so the two sets cannot collide.
        val setups = update.closed.map { it.toEntity() } +
            state.tiers.values.mapNotNull { it.open?.toEntity() }
        if (setups.isNotEmpty()) dao.upsertSetups(setups)
        dao.upsertTierStates(
            state.tiers.map { (tier, tierState) -> tierState.toEntity(state.symbol, tier) }
        )
        dao.upsertSymbolState(state.toEntity())
    }

    /**
     * Immediately trails an open [SetupStatus.ACTIVE] setup's stop-loss to cost ([TrackedSetup.trigger])
     * when a live quote reaches the tier's break-even threshold (50% move to T1 or +0.5R for
     * [SetupTier.TRADE] and [SetupTier.SWING]). Persists the updated stop to Room so subsequent
     * scans and restarts preserve it.
     */
    suspend fun promoteStopToCostIfEligible(
        setup: TrackedSetup,
        livePrice: Double,
        nowMillis: Long = System.currentTimeMillis()
    ): TrackedSetup? {
        if (setup.status != SetupStatus.ACTIVE || setup.breakEvenAtMillis != null || livePrice <= 0.0) {
            return null
        }
        val policy = TierPolicies[setup.tier]
        val liveR = setup.rAt(livePrice)
        val bestR = round(max(setup.mfe, liveR) * 100.0) / 100.0
        val t1R = setup.rAt(setup.target1)
        val bestT1Progress = max(
            setup.target1ProgressAt(livePrice),
            if (t1R > 1e-9) bestR / t1R else 0.0
        )
        if (!policy.shouldMoveStopToCost(mfeR = bestR, target1Progress = bestT1Progress)) {
            return null
        }
        val updated = setup.copy(
            stop = setup.trigger,
            breakEvenAtMillis = nowMillis,
            mfe = bestR
        )
        dao.upsertSetups(listOf(updated.toEntity()))
        return updated
    }

    private val trailGuard = com.example.domain.score.SetupTrailGuard()

    /**
     * Immediately advances an open [SetupStatus.AT_T1] or [SetupStatus.AT_T2] setup's trailing
     * stop-loss (or an [SetupStatus.ACTIVE] setup whose live price has already crossed T1) to
     * 0.5R behind [livePrice] across all tiers when live price sets a new best.
     */
    suspend fun trailStopAfterT1IfEligible(
        setup: TrackedSetup,
        livePrice: Double
    ): TrackedSetup? {
        if (livePrice <= 0.0) return null
        val eligible = setup.status == SetupStatus.AT_T1 ||
            setup.status == SetupStatus.AT_T2 ||
            (setup.status == SetupStatus.ACTIVE && setup.direction * (livePrice - setup.target1) >= 0.0)
        if (!eligible) return null
        val newStop = SetupTracker.trailedStopAfterT1(setup, livePrice)
        if (!trailGuard.tryAcquireTrail(setup, newStop)) return null
        var committed = false
        return try {
            val bestR = round(max(setup.mfe, setup.rAt(livePrice)) * 100.0) / 100.0
            val updated = setup.copy(stop = newStop, mfe = bestR)
            dao.upsertSetups(listOf(updated.toEntity()))
            committed = true
            updated
        } finally {
            trailGuard.finishTrail(setup.id, succeeded = committed)
        }
    }

    /** Drops journal entries older than [retentionDays]. */
    suspend fun prune(nowMillis: Long = System.currentTimeMillis(), retentionDays: Long = 180) {
        dao.pruneClosedBefore(nowMillis - retentionDays * 24L * 60L * 60L * 1000L)
    }

    /** Wins, losses and net R over everything closed since [sinceMillis]. */
    suspend fun tallySince(sinceMillis: Long): SetupTracker.Tally =
        SetupTracker.tally(dao.closedSince(sinceMillis).map { it.toDomain() })
}
