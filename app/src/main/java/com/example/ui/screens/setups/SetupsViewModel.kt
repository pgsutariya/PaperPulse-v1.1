package com.example.ui.screens.setups

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.pattern.AutoPaperTradeCoordinator
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.scan.ScheduledScanRunner
import com.example.data.scan.SetupTrackerRepository
import com.example.data.score.OptionScoreService
import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.notifications.NotificationPreferences
import com.example.domain.options.FnoPlan
import com.example.domain.options.FnoStructure
import com.example.domain.options.FnoStructurePlan
import com.example.domain.options.HeroZeroPlan
import com.example.domain.options.HeroZeroPlanner
import com.example.domain.options.OptionChainEligibility
import com.example.domain.scan.ScanSchedule
import com.example.domain.scan.ScanUniverse
import com.example.domain.score.ChainConfluenceEvaluator
import com.example.domain.score.ChainConfluenceSummary
import com.example.domain.score.ChainSetupScope
import com.example.domain.score.ChainTierProposals
import com.example.domain.score.SetupBoard
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.SetupTracker
import com.example.domain.score.TierPolicies
import com.example.domain.score.TrackedSetup
import com.example.ui.components.formatSignalCurrencyPrice
import com.example.ui.components.formatTierValidTill
import com.example.ui.components.resolveLiveInstrument
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Locale
import javax.inject.Inject

/** Filter chips inside Data Dash's Signals tab covering all 6 option-chain tiers and F&O plans. */
enum class DataDashSignalFilter(val label: String) {
    ALL("All"),
    HERO_ZERO("Hero Zero"),
    TRADE("Trade"),
    INTRADAY("Intraday"),
    SCALP("Scalp"),
    SNIPER("Sniper"),
    SWING("Swing"),
    LONG_OPTION("Buy Option"),
    FUTURES("Futures"),
    CREDIT_SPREAD("Credit Spread");

    companion object {
        fun forTier(tier: SetupTier): DataDashSignalFilter = when (tier) {
            SetupTier.TRADE -> TRADE
            SetupTier.INTRADAY -> INTRADAY
            SetupTier.SCALP -> SCALP
            SetupTier.SNIPER -> SNIPER
            SetupTier.SWING -> SWING
            SetupTier.HERO_ZERO -> HERO_ZERO
        }
    }
}

/**
 * Purely option-chain / F&O signal row shown inside Data Dash's Signals tab.
 *
 * Covers all 5 option-chain tiers ([SetupTier.TRADE], [SetupTier.INTRADAY], [SetupTier.SCALP],
 * [SetupTier.SNIPER], [SetupTier.SWING]) plus standalone actionable [FnoStructurePlan] reads,
 * each enriched with factor-level [ChainConfluenceSummary].
 */
data class DataDashSignalItem(
    val id: String,
    val symbol: String,
    val underlying: String,
    val instrumentName: String? = null,
    val segment: MarketSegment,
    /** Positive = bullish, negative = bearish, 0 = neutral range (credit spread). */
    val direction: Int,
    val headline: String,
    /** Which of the 5 option-chain tiers generated this signal, or null for standalone F&O plans. */
    val tier: SetupTier? = null,
    /** True when backed by an armed/active [TrackedSetup] in [SetupTrackerRepository]. */
    val isTracked: Boolean = false,
    val trackedStatus: SetupStatus? = null,
    // Live streaming quote (from MarketDataRepository)
    val liveLtp: Double? = null,
    val dayChangePercent: Double? = null,
    // Validity (time window and/or price invalidation)
    val validTillText: String = "",
    // Entry / Stop / Target ladder (present on all 5 option-chain tiers)
    val triggerPrice: Double? = null,
    val stopLoss: Double? = null,
    /** Original armed stop-loss before cost-to-cost / target trailing. */
    val initialStopLoss: Double? = null,
    /** True when stop-loss has moved to entry (cost-to-cost) or beyond. */
    val isStopAtCost: Boolean = false,
    val target1: Double? = null,
    val target2: Double? = null,
    val target3: Double? = null,
    // Option-chain snapshot metrics & factor-level confluence
    val spotPrice: Double? = null,
    val supportWall: Double? = null,
    val resistanceWall: Double? = null,
    val maxPain: Double? = null,
    val pcr: Double? = null,
    val chainScore: Int? = null,
    val chainLabel: String? = null,
    val strength: Int? = null,
    val expiry: String? = null,
    val daysToExpiry: Int? = null,
    val chainConfluence: ChainConfluenceSummary = ChainConfluenceEvaluator.evaluate(null, 0),
    // F&O Structure Plans matched to this tier's horizon + Intraday & Positional reference plans
    val tierPlan: FnoPlan? = null,
    val intradayPlan: FnoPlan? = null,
    val positionalPlan: FnoPlan? = null,
    /** Dedicated expiry-day Hero Zero gamma breakout ticket (strike, est. premium, 2x/3x/5x ladder). */
    val heroZeroPlan: HeroZeroPlan? = null,
    val note: String = "",
    val timestampMillis: Long,
    val armedAtMillis: Long = timestampMillis,
    val triggeredAtMillis: Long? = null,
    val breakEvenAtMillis: Long? = null
) {
    val isSniper: Boolean get() = tier == SetupTier.SNIPER
    val isHeroZero: Boolean get() = tier == SetupTier.HERO_ZERO

    fun matches(filter: DataDashSignalFilter): Boolean = when (filter) {
        DataDashSignalFilter.ALL -> true
        DataDashSignalFilter.HERO_ZERO -> tier == SetupTier.HERO_ZERO
        DataDashSignalFilter.TRADE -> tier == SetupTier.TRADE
        DataDashSignalFilter.INTRADAY -> tier == SetupTier.INTRADAY
        DataDashSignalFilter.SCALP -> tier == SetupTier.SCALP
        DataDashSignalFilter.SNIPER -> tier == SetupTier.SNIPER
        DataDashSignalFilter.SWING -> tier == SetupTier.SWING
        DataDashSignalFilter.LONG_OPTION ->
            tierPlan?.structure == FnoStructure.LONG_OPTION ||
                intradayPlan?.structure == FnoStructure.LONG_OPTION ||
                positionalPlan?.structure == FnoStructure.LONG_OPTION
        DataDashSignalFilter.FUTURES ->
            tierPlan?.structure == FnoStructure.FUTURES ||
                intradayPlan?.structure == FnoStructure.FUTURES ||
                positionalPlan?.structure == FnoStructure.FUTURES
        DataDashSignalFilter.CREDIT_SPREAD ->
            tierPlan?.structure == FnoStructure.CREDIT_SPREAD ||
                intradayPlan?.structure == FnoStructure.CREDIT_SPREAD ||
                positionalPlan?.structure == FnoStructure.CREDIT_SPREAD
    }
}

/**
 * State for Data Dash: all 5 option-chain tiers (Trade, Intraday, Scalp, Sniper, Swing),
 * factor-level chain confluence, F&O Structure Plans, open/closed chain setups, and scored chains.
 */
data class SetupsUiState(
    val signals: List<DataDashSignalItem> = emptyList(),
    val selectedFilter: DataDashSignalFilter = DataDashSignalFilter.ALL,
    val open: List<TrackedSetup> = emptyList(),
    val journal: List<TrackedSetup> = emptyList(),
    val tierRows: List<SetupBoard.TierRow> = emptyList(),
    val signalCountByTier: Map<SetupTier, Int> = emptyMap(),
    val summary: SetupBoard.Summary = SetupBoard.Summary(
        openCount = 0,
        liveCount = 0,
        tally = SetupTracker.Tally(0, 0, 0, 0.0),
        expectancyR = null,
        worstOpenDrawdownR = null
    ),
    val scores: List<OptionScoreService.StoredScore> = emptyList(),
    val scoresByUnderlying: Map<String, OptionScoreService.StoredScore> = emptyMap(),
    val upcomingHeroZeroWatch: List<HeroZeroPlan> = emptyList(),
    val upcomingHeroZeroSignals: List<DataDashSignalItem> = emptyList(),
    val quotesBySymbol: Map<String, Instrument> = emptyMap(),
    val isScanning: Boolean = false,
    val scanStatusLabel: String? = null,
    val lastScanAtMillis: Long? = null,
    val sessionStatusLabel: String = ScanSchedule.statusLabel() ?: "Markets closed",
    val notificationPreferences: NotificationPreferences = NotificationPreferences.DEFAULT,
    val isLoaded: Boolean = false
) {
    val filteredSignals: List<DataDashSignalItem>
        get() = signals.filter { it.matches(selectedFilter) }

    /** True when no option-chain setup has ever been tracked. */
    val isEmpty: Boolean get() = open.isEmpty() && journal.isEmpty()
}

private data class SetupsControlState(
    val selectedFilter: DataDashSignalFilter = DataDashSignalFilter.ALL,
    val isScanning: Boolean = false,
    val scanStatusLabel: String? = null,
    val lastScanAtMillis: Long? = null
)

@HiltViewModel
class SetupsViewModel @Inject constructor(
    private val setupTracker: SetupTrackerRepository,
    optionScoreService: OptionScoreService,
    private val marketDataRepository: MarketDataRepository,
    private val prefsRepository: TradingPreferencesRepository,
    private val scheduledScanRunner: ScheduledScanRunner,
    private val autoPaperTradeCoordinator: AutoPaperTradeCoordinator
) : ViewModel() {

    private val controlState = MutableStateFlow(SetupsControlState())
    private val promotedBreakEvenIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val trailGuard = com.example.domain.score.SetupTrailGuard()
    private val ensuredUnderlyings = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    init {
        viewModelScope.launch(Dispatchers.Default) {
            runCatching { scheduledScanRunner.syncLiveTrackerNow() }
        }
    }

    val uiState: StateFlow<SetupsUiState> = combine(
        setupTracker.openSetups,
        setupTracker.closedSetups,
        optionScoreService.scores,
        marketDataRepository.instruments,
        controlState,
        prefsRepository.notificationPreferencesFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val open = values[0] as List<TrackedSetup>
        @Suppress("UNCHECKED_CAST")
        val closed = values[1] as List<TrackedSetup>
        @Suppress("UNCHECKED_CAST")
        val scores = values[2] as List<OptionScoreService.StoredScore>
        @Suppress("UNCHECKED_CAST")
        val instruments = values[3] as List<Instrument>
        val controls = values[4] as SetupsControlState
        val notifPrefs = values[5] as NotificationPreferences

        val quotesMap = instruments.associateBy { it.symbol.uppercase(Locale.US) }
        // Keep Data Dash strictly scoped to purely option-chain-generated setups across all 5 tiers.
        val rawChainOpen = open.filter { ChainSetupScope.isChainSetup(it) }
        val chainOpen = SetupBoard.openOrdered(
            rawChainOpen.map { ChainSetupScope.normalizeForDisplay(it) }
        )
        val chainClosed = SetupBoard.journalOrdered(
            closed.filter { ChainSetupScope.isChainSetup(it) }
                .map { ChainSetupScope.normalizeForDisplay(it) }
        )
        val orderedScores = SetupBoard.byConviction(scores) { it.score }
        val scoresMap = orderedScores.associateBy { it.underlying.uppercase(Locale.US) }

        val signalItems = buildDataDashSignals(
            openChainSetups = open,
            scores = orderedScores,
            quotesBySymbol = quotesMap
        )
        val countByTier = SetupTier.ordered.associateWith { tier ->
            signalItems.count { it.tier == tier }
        }

        val latestDataTimestamp = listOfNotNull(
            controls.lastScanAtMillis,
            orderedScores.maxOfOrNull { it.updatedAtMillis },
            chainOpen.maxOfOrNull { maxOf(it.armedAtMillis, it.triggeredAtMillis ?: 0L) },
            chainClosed.maxOfOrNull { it.closedAtMillis ?: it.armedAtMillis },
            signalItems.maxOfOrNull { it.timestampMillis }
        ).filter { it > 0L }.maxOrNull()

        SetupsUiState(
            signals = signalItems,
            selectedFilter = controls.selectedFilter,
            open = chainOpen,
            journal = chainClosed,
            // Show all 5 tiers: Trade, Intraday, Scalp, Sniper, Swing.
            tierRows = SetupBoard.tierRows(chainOpen, chainClosed),
            signalCountByTier = countByTier,
            summary = SetupBoard.summary(chainOpen, chainClosed),
            scores = orderedScores,
            scoresByUnderlying = scoresMap,
            upcomingHeroZeroWatch = buildUpcomingHeroZeroWatch(orderedScores),
            upcomingHeroZeroSignals = buildUpcomingHeroZeroSignalItems(orderedScores, quotesMap),
            quotesBySymbol = quotesMap,
            isScanning = controls.isScanning,
            scanStatusLabel = controls.scanStatusLabel,
            lastScanAtMillis = latestDataTimestamp,
            sessionStatusLabel = ScanSchedule.statusLabel() ?: "Markets closed",
            notificationPreferences = notifPrefs,
            isLoaded = true
        )
    }.conflate().flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SetupsUiState()
    )

    init {
        viewModelScope.launch(Dispatchers.IO) {
            uiState.collect { st ->
                if (!st.isLoaded) return@collect
                val quotesMap = st.quotesBySymbol
                val rawChainOpen = st.open
                val openChainIds = rawChainOpen.mapTo(HashSet(rawChainOpen.size)) { it.id }
                if (promotedBreakEvenIds.isNotEmpty()) promotedBreakEvenIds.retainAll(openChainIds)
                trailGuard.retainOpenIds(openChainIds)

                for (rawSetup in rawChainOpen) {
                    val displaySymbol = ChainSetupScope.displaySymbol(rawSetup.symbol)
                    val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(displaySymbol)
                        ?: displaySymbol.uppercase(Locale.US)
                    val livePrice = resolveLiveInstrument(displaySymbol, quotesMap, underlying)?.ltp?.toDouble()
                    if (livePrice == null || livePrice <= 0.0) continue

                    val pastT1WhileActive = rawSetup.status == SetupStatus.ACTIVE &&
                        rawSetup.direction * (livePrice - rawSetup.target1) >= 0.0
                    if (rawSetup.status == SetupStatus.AT_T1 || rawSetup.status == SetupStatus.AT_T2 || pastT1WhileActive) {
                        val trailed = SetupTracker.trailedStopAfterT1(rawSetup, livePrice)
                        if (trailGuard.tryAcquireTrail(rawSetup, trailed)) {
                            var ok = false
                            try {
                                setupTracker.trailStopAfterT1IfEligible(rawSetup, livePrice)
                                ok = true
                            } finally {
                                trailGuard.finishTrail(rawSetup.id, succeeded = ok)
                            }
                        }
                    } else if (rawSetup.status == SetupStatus.ACTIVE &&
                        rawSetup.breakEvenAtMillis == null &&
                        !promotedBreakEvenIds.contains(rawSetup.id) &&
                        isLiveBreakEvenReached(rawSetup, livePrice)
                    ) {
                        if (promotedBreakEvenIds.add(rawSetup.id)) {
                            runCatching {
                                setupTracker.promoteStopToCostIfEligible(rawSetup, livePrice)
                            }.onFailure {
                                promotedBreakEvenIds.remove(rawSetup.id)
                            }
                        }
                    }
                }

                if (quotesMap.isNotEmpty()) {
                    for (score in st.scores) {
                        val u = score.underlying.trim().uppercase(Locale.US)
                        if (u.isBlank()) continue
                        if (resolveLiveInstrument(u, quotesMap, u) == null && ensuredUnderlyings.add(u)) {
                            val seg = ScanUniverse.defaultSegment(u)
                            val fallbackSpot = score.spot.takeIf { it > 0.0 }
                            runCatching {
                                marketDataRepository.ensureInstrumentAvailable(
                                    symbol = u,
                                    preferredSegment = seg,
                                    fallbackPrice = fallbackSpot
                                )
                            }.onFailure {
                                ensuredUnderlyings.remove(u)
                            }
                        }
                    }
                }

                if (st.signals.isNotEmpty()) {
                    val candidates = st.signals.mapNotNull { sig ->
                        if (sig.direction == 0) return@mapNotNull null
                        val entry = sig.triggerPrice ?: sig.liveLtp ?: sig.spotPrice ?: return@mapNotNull null
                        val sl = sig.stopLoss ?: return@mapNotNull null
                        val t1 = sig.target1 ?: return@mapNotNull null
                        val conf = (sig.chainScore ?: sig.strength ?: 0).coerceIn(0, 100)
                        AutoPaperTradeCoordinator.AutoTradeCandidate(
                            candidateId = "datadash_${sig.id}",
                            symbol = sig.symbol,
                            segment = sig.segment,
                            isLong = sig.direction > 0,
                            entryPrice = entry,
                            stopLoss = sl,
                            target1 = t1,
                            confidenceScore = conf,
                            isSwing = sig.tier == SetupTier.SWING,
                            strategyTag = "AUTO_FNO_DATA_DASH_${sig.tier?.name ?: "PLAN"}"
                        )
                    }
                    if (candidates.isNotEmpty()) {
                        runCatching {
                            autoPaperTradeCoordinator.autoExecuteSetupCandidates(candidates, "FNO_DATA_DASH")
                        }
                    }
                }
                kotlinx.coroutines.delay(3_000L)
            }
        }
    }

    fun selectFilter(filter: DataDashSignalFilter) {
        controlState.value = controlState.value.copy(selectedFilter = filter)
    }

    fun updateNotificationPreferences(preferences: NotificationPreferences) {
        viewModelScope.launch {
            prefsRepository.updateNotificationPreferences(preferences)
        }
    }

    fun resetNotificationPreferences() {
        viewModelScope.launch {
            prefsRepository.resetNotificationPreferences()
        }
    }

    fun scanNow() {
        if (controlState.value.isScanning) return
        controlState.value = controlState.value.copy(
            isScanning = true,
            scanStatusLabel = "Refreshing option chains, 5 tiers & F&O plans…"
        )
        viewModelScope.launch {
            var summary = "Chain scan paused — check market feed connection and retry."
            try {
                val outcome = withTimeout(MANUAL_SCAN_UI_TIMEOUT_MS) {
                    withContext(Dispatchers.Default) {
                        scheduledScanRunner.runManualScan()
                    }
                }
                summary = when {
                    outcome.skipped ->
                        "No regular markets open right now — chain scan resumes at session open."
                    outcome.chainsScored == 0 && !outcome.errorMessage.isNullOrBlank() ->
                        formatScanError(outcome.errorMessage)
                    outcome.chainsScored == 0 ->
                        "Scored 0 chains — check Angel One connection or close Preview if using the same account."
                    else -> buildString {
                        append("Scored ${outcome.chainsScored} option chains")
                        if (outcome.setupsTracked > 0) append(" · ${outcome.setupsTracked} tier updates")
                    }
                }
            } catch (_: TimeoutCancellationException) {
                summary = "Scan timed out on slow mobile network — tap Scan Now to retry."
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                val msg = t.message?.takeIf { it.isNotBlank() }
                summary = if (msg != null) {
                    formatScanError(msg)
                } else {
                    "Chain scan paused — check market feed connection and retry."
                }
            } finally {
                controlState.value = controlState.value.copy(
                    isScanning = false,
                    scanStatusLabel = summary,
                    lastScanAtMillis = System.currentTimeMillis()
                )
            }
        }
    }

    companion object {
        private const val MANUAL_SCAN_UI_TIMEOUT_MS = 45_000L

        internal fun formatScanError(raw: String): String {
            val cleaned = raw.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
            val lower = cleaned.lowercase(Locale.US)
            return when {
                "403" in lower || "429" in lower || "rate limit" in lower || "access denied" in lower ->
                    "Angel One rate limit — if Preview is open with the same account, close Preview and retry."
                cleaned.length > 140 ->
                    cleaned.take(137) + "…"
                else -> cleaned
            }
        }
        internal fun buildDataDashSignals(
            openChainSetups: List<TrackedSetup>,
            scores: List<OptionScoreService.StoredScore>,
            quotesBySymbol: Map<String, Instrument> = emptyMap()
        ): List<DataDashSignalItem> {
            val scoreByUnderlying = scores.associateBy { it.underlying.uppercase(Locale.US) }
            val coveredUnderlyingTiers = mutableSetOf<Pair<String, SetupTier>>()
            val underlyingsWithTierSignals = mutableSetOf<String>()

            // 1. Live tracked option-chain setups across all 5 tiers (Trade, Intraday, Scalp, Sniper, Swing).
            val trackedItems = openChainSetups
                .filter { ChainSetupScope.isChainSetup(it) }
                .map { ChainSetupScope.normalizeForDisplay(it) }
                .map { setup ->
                    val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(setup.symbol)
                        ?: setup.symbol.uppercase(Locale.US)
                    val underlyingKey = underlying.uppercase(Locale.US)
                    coveredUnderlyingTiers += (underlyingKey to setup.tier)
                    underlyingsWithTierSignals += underlyingKey

                    val score = scoreByUnderlying[underlyingKey]
                    val segment = ScanUniverse.defaultSegment(underlying)
                    val (intradayPlan, positionalPlan) = score?.let { plansFor(it, segment) } ?: (null to null)
                    val tierPlan = score?.let { planForTier(it, setup.tier, segment) }
                    val direction = if (setup.isLong) 1 else -1
                    val confluence = score?.let {
                        ChainConfluenceEvaluator.evaluate(it.chainRead(), direction, tierPlan)
                    } ?: ChainConfluenceEvaluator.evaluateFromStoredScore(
                        compositeScore = setup.compositeScore,
                        strength = setup.strength,
                        direction = direction
                    )
                    val liveInst = resolveLiveInstrument(setup.symbol, quotesBySymbol, underlying)
                    val livePrice = liveInst?.ltp?.toDouble()
                    val effectiveStop = effectiveLiveStop(setup, livePrice)
                    val movedToCostLive = livePrice != null && (
                        isLiveBreakEvenReached(setup, livePrice) ||
                            (setup.status == SetupStatus.ACTIVE && setup.direction * (effectiveStop - setup.trigger) >= -1e-6)
                        )
                    val isStopAtCost = setup.isStopAtCostOrBetter || movedToCostLive
                    val validTill = formatTierValidTill(
                        tier = setup.tier,
                        armedAtMillis = setup.armedAtMillis,
                        triggeredAtMillis = setup.triggeredAtMillis,
                        segment = segment,
                        stopPrice = effectiveStop,
                        isLong = setup.isLong
                    )

                    val heroZeroPlan = if (setup.tier == SetupTier.HERO_ZERO && score != null) {
                        val sessionMinutes = SessionCalendar.regularSessionMinutes(segment)
                        HeroZeroPlanner.plan(
                            underlying = underlying,
                            expiry = score.expiry,
                            score = score.chainRead(),
                            sessionMinutes = sessionMinutes,
                            segment = segment,
                            directionOverride = direction
                        )
                    } else {
                        null
                    }

                    DataDashSignalItem(
                        id = "tracked_${setup.tier.name.lowercase(Locale.US)}_${setup.id}",
                        symbol = setup.symbol,
                        underlying = underlying,
                        instrumentName = liveInst?.displayName,
                        segment = segment,
                        direction = direction,
                        headline = setup.label.ifBlank { "${setup.tier.label} Option Chain Setup" },
                        tier = setup.tier,
                        isTracked = true,
                        trackedStatus = setup.status,
                        liveLtp = livePrice,
                        dayChangePercent = liveInst?.changePercent?.toDouble(),
                        validTillText = validTill,
                        triggerPrice = setup.trigger,
                        stopLoss = effectiveStop,
                        initialStopLoss = setup.initialStop,
                        isStopAtCost = isStopAtCost,
                        target1 = setup.target1,
                        target2 = setup.target2,
                        target3 = setup.target3,
                        spotPrice = score?.spot,
                        supportWall = score?.support,
                        resistanceWall = score?.resistance,
                        maxPain = score?.maxPain,
                        pcr = score?.pcr,
                        chainScore = setup.compositeScore ?: score?.score,
                        chainLabel = score?.label,
                        strength = setup.strength ?: score?.strength,
                        expiry = score?.expiry,
                        daysToExpiry = score?.daysToExpiry,
                        chainConfluence = confluence,
                        tierPlan = tierPlan,
                        intradayPlan = intradayPlan,
                        positionalPlan = positionalPlan,
                        heroZeroPlan = heroZeroPlan,
                        note = setup.note,
                        timestampMillis = setup.armedAtMillis,
                        armedAtMillis = setup.armedAtMillis,
                        triggeredAtMillis = setup.triggeredAtMillis,
                        breakEvenAtMillis = setup.breakEvenAtMillis
                    )
                }

            // 2. Live option-chain 5-tier signals derived directly from scored option chains for
            //    any (underlying, tier) not yet holding an open tracked setup.
            val projectedTierItems = mutableListOf<DataDashSignalItem>()
            val standalonePlanItems = mutableListOf<DataDashSignalItem>()

            for (score in scores) {
                val underlyingKey = score.underlying.uppercase(Locale.US)
                val segment = ScanUniverse.defaultSegment(score.underlying)
                val chainRead = score.chainRead()
                val (intradayPlan, positionalPlan) = plansFor(score, segment)
                val liveInst = resolveLiveInstrument(score.underlying, quotesBySymbol, score.underlying)

                val proposals = ChainTierProposals.proposeAll(chainRead, segment)
                var emittedAnyForUnderlying = underlyingKey in underlyingsWithTierSignals

                for (tier in SetupTier.ordered) {
                    val proposal = proposals[tier] ?: continue
                    if ((underlyingKey to tier) in coveredUnderlyingTiers) continue

                    emittedAnyForUnderlying = true
                    val tierPlan = planForTier(score, tier, segment)
                    val confluence = ChainConfluenceEvaluator.evaluate(chainRead, proposal.direction, tierPlan)
                    val validTill = formatTierValidTill(
                        tier = tier,
                        armedAtMillis = score.updatedAtMillis,
                        triggeredAtMillis = null,
                        segment = segment,
                        stopPrice = proposal.stop,
                        isLong = proposal.direction > 0
                    )

                    val heroZeroPlan = if (tier == SetupTier.HERO_ZERO) {
                        val sessionMinutes = SessionCalendar.regularSessionMinutes(segment)
                        HeroZeroPlanner.plan(
                            underlying = score.underlying,
                            expiry = score.expiry,
                            score = chainRead,
                            sessionMinutes = sessionMinutes,
                            segment = segment,
                            directionOverride = proposal.direction
                        )
                    } else {
                        null
                    }

                    projectedTierItems += DataDashSignalItem(
                        id = "chain_${underlyingKey}_${tier.name.lowercase(Locale.US)}",
                        symbol = score.underlying,
                        underlying = score.underlying,
                        instrumentName = liveInst?.displayName,
                        segment = segment,
                        direction = proposal.direction,
                        headline = proposal.label,
                        tier = tier,
                        isTracked = false,
                        trackedStatus = null,
                        liveLtp = liveInst?.ltp?.toDouble(),
                        dayChangePercent = liveInst?.changePercent?.toDouble(),
                        validTillText = validTill,
                        triggerPrice = proposal.trigger,
                        stopLoss = proposal.stop,
                        initialStopLoss = proposal.stop,
                        isStopAtCost = false,
                        target1 = proposal.target1,
                        target2 = proposal.target2,
                        target3 = proposal.target3,
                        spotPrice = score.spot,
                        supportWall = score.support,
                        resistanceWall = score.resistance,
                        maxPain = score.maxPain,
                        pcr = score.pcr,
                        chainScore = score.score,
                        chainLabel = score.label,
                        strength = score.strength,
                        expiry = score.expiry,
                        daysToExpiry = score.daysToExpiry,
                        chainConfluence = confluence,
                        tierPlan = tierPlan,
                        intradayPlan = intradayPlan,
                        positionalPlan = positionalPlan,
                        heroZeroPlan = heroZeroPlan,
                        note = ChainTierProposals.tierStrategySubtitle(tier),
                        timestampMillis = score.updatedAtMillis
                    )
                }

                // 3. Standalone actionable F&O Structure Plans (e.g., neutral-range Wall Credit Spreads
                //    or directional option/futures structures when no tier ladder was armed).
                if (!emittedAnyForUnderlying && (intradayPlan.isActionable || positionalPlan.isActionable)) {
                    val leadPlan = if (intradayPlan.isActionable) intradayPlan else positionalPlan
                    val direction = when {
                        score.score >= FnoStructurePlan.MIN_DIRECTIONAL_SCORE -> 1
                        score.score <= -FnoStructurePlan.MIN_DIRECTIONAL_SCORE -> -1
                        else -> leadPlan.direction
                    }
                    val confluence = ChainConfluenceEvaluator.evaluate(chainRead, direction, leadPlan)
                    val wallInvalidation = when {
                        direction > 0 && score.support != null ->
                            "Invalid < ${formatSignalCurrencyPrice(score.support, segment)}"
                        direction < 0 && score.resistance != null ->
                            "Invalid > ${formatSignalCurrencyPrice(score.resistance, segment)}"
                        score.support != null && score.resistance != null ->
                            "Walls ${formatSignalCurrencyPrice(score.support, segment)}–${formatSignalCurrencyPrice(score.resistance, segment)}"
                        else -> ""
                    }
                    val validTill = buildString {
                        if (score.expiry.isNotBlank()) {
                            append("Valid till ${score.expiry} (${score.daysToExpiry}d DTE)")
                        } else {
                            append("Valid for ${score.daysToExpiry}d DTE")
                        }
                        if (wallInvalidation.isNotBlank()) {
                            append(" · ")
                            append(wallInvalidation)
                        }
                    }

                    standalonePlanItems += DataDashSignalItem(
                        id = "fno_$underlyingKey",
                        symbol = score.underlying,
                        underlying = score.underlying,
                        instrumentName = liveInst?.displayName,
                        segment = segment,
                        direction = direction,
                        headline = headlineFor(score, leadPlan),
                        tier = null,
                        isTracked = false,
                        trackedStatus = null,
                        liveLtp = liveInst?.ltp?.toDouble(),
                        dayChangePercent = liveInst?.changePercent?.toDouble(),
                        validTillText = validTill,
                        spotPrice = score.spot,
                        supportWall = score.support,
                        resistanceWall = score.resistance,
                        maxPain = score.maxPain,
                        pcr = score.pcr,
                        chainScore = score.score,
                        chainLabel = score.label,
                        strength = score.strength,
                        expiry = score.expiry,
                        daysToExpiry = score.daysToExpiry,
                        chainConfluence = confluence,
                        tierPlan = leadPlan,
                        intradayPlan = intradayPlan,
                        positionalPlan = positionalPlan,
                        note = leadPlan.rationale,
                        timestampMillis = score.updatedAtMillis
                    )
                }
            }

            return trackedItems + projectedTierItems + standalonePlanItems
        }

        internal fun planForTier(
            score: OptionScoreService.StoredScore,
            tier: SetupTier,
            segment: MarketSegment
        ): FnoPlan {
            val sessionMinutes = SessionCalendar.regularSessionMinutes(segment)
            return FnoStructurePlan.plan(
                score = score.chainRead(),
                holdMinutes = TierPolicies[tier].holdHorizonMinutes(sessionMinutes),
                sessionMinutes = sessionMinutes
            )
        }

        internal fun plansFor(
            score: OptionScoreService.StoredScore,
            segment: MarketSegment
        ): Pair<FnoPlan, FnoPlan> {
            val sessionMinutes = SessionCalendar.regularSessionMinutes(segment)
            val read = score.chainRead()
            val intraday = FnoStructurePlan.plan(
                score = read,
                holdMinutes = TierPolicies[SetupTier.INTRADAY].holdHorizonMinutes(sessionMinutes),
                sessionMinutes = sessionMinutes
            )
            val positional = FnoStructurePlan.plan(
                score = read,
                holdMinutes = TierPolicies[SetupTier.SWING].holdHorizonMinutes(sessionMinutes),
                sessionMinutes = sessionMinutes
            )
            return intraday to positional
        }

        private fun headlineFor(score: OptionScoreService.StoredScore, leadPlan: FnoPlan): String =
            when (leadPlan.structure) {
                FnoStructure.LONG_OPTION -> {
                    val opt = if (leadPlan.direction > 0) "ATM Call" else "ATM Put"
                    "Buy $opt · ${score.label.lowercase(Locale.US)}"
                }
                FnoStructure.FUTURES -> {
                    val side = if (leadPlan.direction > 0) "Long" else "Short"
                    "$side Futures · ${score.label.lowercase(Locale.US)}"
                }
                FnoStructure.CREDIT_SPREAD -> {
                    val spreadSide = if (leadPlan.direction > 0) "Put" else "Call"
                    val strikes = if (leadPlan.shortStrike != null && leadPlan.longStrike != null) {
                        " ${trimZeros(leadPlan.shortStrike)}/${trimZeros(leadPlan.longStrike)}"
                    } else {
                        ""
                    }
                    "Short $spreadSide Spread$strikes"
                }
                FnoStructure.NONE -> "Chain ${score.label.lowercase(Locale.US)}"
            }

        /**
         * True when an already-triggered [SetupStatus.ACTIVE] setup's live price has reached its
         * tier's automatic break-even rule (50% of T1 or +0.5R for TRADE and SWING).
         */
        internal fun isLiveBreakEvenReached(setup: TrackedSetup, livePrice: Double): Boolean {
            if (setup.status != SetupStatus.ACTIVE || setup.breakEvenAtMillis != null || livePrice <= 0.0) {
                return false
            }
            val policy = TierPolicies[setup.tier]
            val bestR = maxOf(setup.mfe, setup.rAt(livePrice))
            val t1R = setup.rAt(setup.target1)
            val bestT1Progress = maxOf(
                setup.target1ProgressAt(livePrice),
                if (t1R > 1e-9) bestR / t1R else 0.0
            )
            return policy.shouldMoveStopToCost(mfeR = bestR, target1Progress = bestT1Progress)
        }

        private val monotonicStopBySetupId = java.util.concurrent.ConcurrentHashMap<String, Double>()

        internal fun clearMonotonicStopCache() {
            monotonicStopBySetupId.clear()
        }

        /**
         * Returns the effective live stop-loss for [setup] at [livePrice], strictly locked as a
         * one-way ratchet so the displayed trailing SL NEVER loosens when LTP fluctuates:
         * - For LONG: stop only moves UP, never drops back down on an LTP dip.
         * - For SHORT: stop only moves DOWN, never rises back up on an LTP bounce.
         * - After T1 (`AT_T1` / `AT_T2`, or `ACTIVE` once live price crosses T1): trails 0.5R behind
         *   the best price across all tiers as it moves.
         * - Before T1 (`ACTIVE`): moves to cost (entry) at 50% progress for TRADE, SWING, and HERO_ZERO.
         */
        internal fun effectiveLiveStop(setup: TrackedSetup, livePrice: Double?): Double {
            if (!setup.status.isOpen) {
                monotonicStopBySetupId.remove(setup.id)
                return setup.stop
            }
            val computed = if (livePrice == null || livePrice <= 0.0) {
                setup.stop
            } else {
                when (setup.status) {
                    SetupStatus.AT_T1, SetupStatus.AT_T2 -> SetupTracker.trailedStopAfterT1(setup, livePrice)
                    SetupStatus.ACTIVE -> {
                        val pastT1 = setup.direction * (livePrice - setup.target1) >= 0.0
                        when {
                            pastT1 -> SetupTracker.trailedStopAfterT1(setup, livePrice)
                            isLiveBreakEvenReached(setup, livePrice) ->
                                if (setup.direction > 0) maxOf(setup.stop, setup.trigger) else minOf(setup.stop, setup.trigger)
                            else -> setup.stop
                        }
                    }
                    else -> setup.stop
                }
            }
            val candidate = if (setup.direction > 0) maxOf(setup.stop, computed) else minOf(setup.stop, computed)
            val locked = monotonicStopBySetupId.compute(setup.id) { _, prev ->
                if (prev == null) {
                    candidate
                } else if (setup.direction > 0) {
                    maxOf(prev, candidate)
                } else {
                    minOf(prev, candidate)
                }
            } ?: candidate
            return locked
        }

        /**
         * Builds the "Next Expiry Hero Zero Radar" sorted by nearest upcoming expiry (`daysToExpiry >= 1`)
         * and strongest chain conviction so traders on non-expiry days can see which contracts expire next.
         */
        internal fun buildUpcomingHeroZeroWatch(
            scores: List<OptionScoreService.StoredScore>,
            limit: Int = 8
        ): List<HeroZeroPlan> = scores
            .filter { it.daysToExpiry > 0 && it.spot > 0.0 && it.expectedMove > 0.0 }
            .sortedWith(
                compareBy<OptionScoreService.StoredScore> { it.daysToExpiry }
                    .thenByDescending { kotlin.math.abs(it.score) }
            )
            .mapNotNull { score ->
                val segment = ScanUniverse.defaultSegment(score.underlying)
                val sessionMinutes = SessionCalendar.regularSessionMinutes(segment)
                HeroZeroPlanner.previewUpcoming(
                    underlying = score.underlying,
                    expiry = score.expiry,
                    score = score.chainRead(),
                    sessionMinutes = sessionMinutes,
                    segment = segment
                )
            }
            .take(limit)

        /**
         * Converts upcoming expiry Hero Zero previews into standard [DataDashSignalItem] cards
         * so Hero Zero uses the exact same signal card UI as Trade, Intraday, Scalp, Sniper, and Swing.
         */
        internal fun buildUpcomingHeroZeroSignalItems(
            scores: List<OptionScoreService.StoredScore>,
            quotesBySymbol: Map<String, Instrument> = emptyMap(),
            limit: Int = 20
        ): List<DataDashSignalItem> = scores
            .filter { it.daysToExpiry > 0 && it.spot > 0.0 && it.expectedMove > 0.0 }
            .sortedWith(
                compareBy<OptionScoreService.StoredScore> { it.daysToExpiry }
                    .thenByDescending { kotlin.math.abs(it.score) }
            )
            .mapNotNull { score ->
                val segment = ScanUniverse.defaultSegment(score.underlying)
                val sessionMinutes = SessionCalendar.regularSessionMinutes(segment)
                val chainRead = score.chainRead()
                val plan = HeroZeroPlanner.previewUpcoming(
                    underlying = score.underlying,
                    expiry = score.expiry,
                    score = chainRead,
                    sessionMinutes = sessionMinutes,
                    segment = segment
                ) ?: return@mapNotNull null

                val underlyingKey = score.underlying.uppercase(Locale.US)
                val liveInst = resolveLiveInstrument(score.underlying, quotesBySymbol, score.underlying)
                val (intradayPlan, positionalPlan) = plansFor(score, segment)
                val tierPlan = planForTier(score, SetupTier.HERO_ZERO, segment)
                val confluence = ChainConfluenceEvaluator.evaluate(chainRead, plan.direction, tierPlan)
                val sideVerb = if (plan.isBullish) "BUY" else "SELL"

                DataDashSignalItem(
                    id = "hero_zero_upcoming_${underlyingKey}_${plan.expiry}",
                    symbol = score.underlying,
                    underlying = score.underlying,
                    instrumentName = liveInst?.displayName,
                    segment = segment,
                    direction = plan.direction,
                    headline = "$sideVerb ${plan.contractLabel} · ${plan.archetype.label}",
                    tier = SetupTier.HERO_ZERO,
                    isTracked = false,
                    trackedStatus = null,
                    liveLtp = liveInst?.ltp?.toDouble(),
                    dayChangePercent = liveInst?.changePercent?.toDouble(),
                    validTillText = "Expiry ${plan.expiry} (${plan.daysToExpiry}d DTE) · ${plan.window.badge}",
                    triggerPrice = plan.breakoutTrigger,
                    stopLoss = plan.wallInvalidation,
                    initialStopLoss = plan.wallInvalidation,
                    isStopAtCost = false,
                    target1 = plan.target1Spot,
                    target2 = plan.target3Spot,
                    target3 = plan.target5Spot,
                    spotPrice = score.spot,
                    supportWall = score.support,
                    resistanceWall = score.resistance,
                    maxPain = score.maxPain,
                    pcr = score.pcr,
                    chainScore = score.score,
                    chainLabel = score.label,
                    strength = score.strength,
                    expiry = score.expiry,
                    daysToExpiry = score.daysToExpiry,
                    chainConfluence = confluence,
                    tierPlan = tierPlan,
                    intradayPlan = intradayPlan,
                    positionalPlan = positionalPlan,
                    heroZeroPlan = plan,
                    note = plan.catalyst,
                    timestampMillis = score.updatedAtMillis
                )
            }
            .take(limit)

        private fun trimZeros(value: Double): String =
            if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
    }
}
