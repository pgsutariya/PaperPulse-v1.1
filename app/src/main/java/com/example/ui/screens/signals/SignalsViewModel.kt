package com.example.ui.screens.signals

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiConnectionStatus
import com.example.data.ai.AiMarketRepository
import com.example.data.alerts.AlertScannerService
import com.example.data.notifications.WebAudioCueEngine
import com.example.data.pattern.AutoPaperTradeCoordinator
import com.example.data.pattern.AutoTradeExecutionLog
import com.example.data.pattern.PatternSignalService
import com.example.data.market.MarketIntelligenceRepository
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.scan.ScheduledScanRunner
import com.example.data.scan.SetupTrackerRepository
import com.example.data.score.OptionScoreService
import com.example.data.signal.SignalRepository
import com.example.data.signal.SignalUiItem
import com.example.domain.analysis.AdvancedIndicators
import com.example.domain.alerts.AlertEvent
import com.example.domain.alerts.AlertRule
import com.example.domain.audio.AudioCueEvent
import com.example.domain.audio.AudioCueSettings
import com.example.domain.chart.LiquidityProfilerMarket
import com.example.domain.model.Instrument
import com.example.domain.pattern.OptionScalpDetectorShared
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.WhaleOrderflowDetectorShared
import com.example.domain.options.OptionChainEligibility
import com.example.domain.score.ChainSetupScope
import com.example.domain.score.LiqDeltaSetupScope
import com.example.domain.score.OptionScalpSetupScope
import com.example.domain.score.SetupBoard
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.SetupTracker
import com.example.domain.score.WhaleFootprintSetupScope
import com.example.domain.analysis.AstroCalendarEvent
import com.example.domain.analysis.AstroCycleSnapshot
import com.example.domain.analysis.AstroEventCalendarEngine
import com.example.domain.analysis.AstroEventCategory
import com.example.domain.analysis.AstroTradingEngine
import com.example.domain.analysis.AstroTrendFilterConfig
import com.example.domain.analysis.DualStrategyBacktestSnapshot
import com.example.domain.analysis.LunarCycleFilter
import com.example.domain.analysis.PlanetaryAspectFilter
import com.example.domain.analysis.StrategyBacktesterEngine
import com.example.domain.analysis.StrategyCalibrationConfig
import com.example.domain.analysis.VolatilityDashboardEngine
import com.example.domain.analysis.VolatilityDashboardSnapshot
import com.example.domain.analysis.VrpScanRow
import com.example.domain.analysis.VrpSegmentFilter
import com.example.domain.analysis.VrpSignalBadge
import com.example.domain.analysis.VrpSignalFilterConfig
import com.example.domain.analysis.BreadthConfluenceBadge
import com.example.domain.analysis.BreadthFilterConfig
import com.example.domain.analysis.BreadthSnapshotBuilder
import com.example.domain.analysis.IndexBreadthAlignmentEngine
import com.example.domain.analysis.VrpTradeMode
import com.example.domain.analysis.VrpVolatilityEngine
import com.example.domain.analysis.MultiAssetVwapBandsEngine
import com.example.domain.analysis.VwapAssetGroup
import com.example.domain.analysis.VwapCandlestickConfluenceEngine
import com.example.domain.analysis.VwapConfirmedCandleSignal
import com.example.domain.analysis.VwapWatchlistScanner
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import com.example.domain.engine.MarketClock
import com.example.domain.model.AccountState
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderPlacementRequest
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderType
import com.example.domain.model.PaperBook
import com.example.domain.model.ProductType
import com.example.domain.model.RiskInputMode
import com.example.domain.model.ValidityType
import com.example.domain.notifications.NotificationPreferences
import com.example.domain.orderflow.AmdFrvpDeltaEngine
import com.example.domain.orderflow.AmdPocAnalysis
import com.example.domain.orderflow.AmdSetupStage
import com.example.domain.orderflow.OrderflowTapeRepository
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.AiSignalSecondOpinion
import com.example.domain.signal.AiUiState
import com.example.domain.signal.InstrumentSignalPerformance
import com.example.domain.signal.MtfConfluenceEvaluator
import com.example.domain.signal.MtfConfluenceResult
import com.example.domain.signal.MtfConfluenceStatus
import com.example.domain.signal.RsiScannerFilterConfig
import com.example.domain.signal.RsiZone
import com.example.domain.signal.SignalAccuracyStats
import com.example.domain.signal.SignalAssetCategory
import com.example.domain.signal.SignalConfidence
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalOutcome
import com.example.domain.signal.SignalRecord
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.Timeframe
import com.example.domain.signal.TradeSignal
import com.example.domain.strategy.AutoPaperTradeConfig
import com.example.domain.strategy.RiskGuardrailConfig
import com.example.ui.components.resolveLiveInstrument
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.screens.chart.FallbackCandleSynthesizer
import com.example.ui.screens.setups.SetupsViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class SignalsTab(val label: String) {
    ACTIVE("Active"),
    MICRO_SL("Micro SL"),
    GAMMA_BLAST("Blast"),
    AMD_POC("AMD + POC"),
    QUANT_GROWTHVISTA("Quant & Growthvista"),
    SETUPS("Setups"),
    VWAP_PRO("VWAP Pro"),
    TV_SUITE("TV Suite"),
    CPR_MOMENTUM("CPR + ATR"),
    MMC("MMC"),
    LIQ_DELTA_HTF("Liq Delta HTF"),
    WHALE_FOOTPRINT("Whale / Delta"),
    OPTION_SCALPER("Option Scalper"),
    SCANNER("Scanner"),
    SAVED("Saved"),
    HISTORY("Performance"),
    VOLATILITY("Volatility"),
    ASTRO_EVENTS("Astro Alerts"),
    LION_STOCKS("Lion Stocks"),
    SWING_SCANNERS("Swing Setups"),
    ZONEX("Zonex")
}

enum class HistorySubTab(val label: String) {
    BACKTESTER("Backtester"),
    OPEN_TIER_JOURNAL("Open · Tiers · Journal"),
    BY_INSTRUMENT("By Instrument"),
    SIGNAL_LOG("Signal Log")
}

enum class MinWinProbFilter(val label: String, val minPercent: Int) {
    PROB_60("60%+ Acc", 60),
    PROB_55("55%+ Acc", 55),
    PROB_50("50%+ Acc", 50),
    ALL("All", 0)
}

data class SignalsFilterState(
    val tab: SignalsTab = SignalsTab.ACTIVE,
    val assetCategory: SignalAssetCategory = SignalAssetCategory.ALL,
    val minWinProb: MinWinProbFilter = MinWinProbFilter.PROB_60,
    val strategy: SignalStrategy? = null,
    val direction: SignalDirection? = null,
    val segment: MarketSegment? = null,
    val confidence: SignalConfidence? = null
)

data class SignalsUiState(
    val filters: SignalsFilterState = SignalsFilterState(),
    val historySubTab: HistorySubTab = HistorySubTab.BACKTESTER,
    val astroFilterConfig: AstroTrendFilterConfig = AstroTrendFilterConfig(),
    val rsiFilterConfig: RsiScannerFilterConfig = RsiScannerFilterConfig(),
    val rsiFilteredOutCount: Int = 0,
    val items: List<SignalUiItem> = emptyList(),
    val openJournalSignals: List<SignalUiItem> = emptyList(),
    val historyRecords: List<SignalRecord> = emptyList(),
    val instrumentPerformance: List<InstrumentSignalPerformance> = emptyList(),
    val accuracyStats: SignalAccuracyStats = SignalAccuracyStats(),
    val activeCount: Int = 0,
    val quantGrowthvistaCount: Int = 0,
    val highAccuracyCount: Int = 0,
    val stockOptionsCount: Int = 0,
    val astroMatchedCount: Int = 0,
    val savedCount: Int = 0,
    val historyCount: Int = 0,
    val astroSnapshot: AstroCycleSnapshot = AstroTradingEngine.compute(),
    val astroAlerts: AstroAlertsUiState = AstroAlertsUiState(),
    val volatilityDashboard: VolatilityDashboardUiState = VolatilityDashboardUiState(),
    val strategyBacktester: StrategyBacktesterUiState = StrategyBacktesterUiState(),
    val signalNotificationsEnabled: Boolean = true,
    val notificationPreferences: NotificationPreferences = NotificationPreferences.DEFAULT,
    val selectedItem: SignalUiItem? = null,
    val selectedAiState: AiUiState<AiSignalSecondOpinion> = AiUiState.Idle,
    val aiConnectionStatus: AiConnectionStatus = AiConnectionStatus(),
    val isRefreshing: Boolean = false,
    val patternSetups: List<PatternSignal> = emptyList(),
    val patternSetupsCount: Int = 0,
    val selectedPatternFilter: PatternType? = null,
    val patternFeedSkippedReason: String? = null,
    val isScanningSetups: Boolean = false,
    val patternTracker: PatternSetupsTrackerUiState = PatternSetupsTrackerUiState(),
    val quotesBySymbol: Map<String, Instrument> = emptyMap(),
    val audioCueSettings: AudioCueSettings = AudioCueSettings.DEFAULT,
    val audioEngineStatus: String = "Web Audio API Ready",
    val alertScanner: AlertScannerUiState = AlertScannerUiState(),
    val amdPocTab: AmdPocSignalsTabState = AmdPocSignalsTabState(),
    val liqDeltaTab: LiquidityDeltaSignalsTabState = LiquidityDeltaSignalsTabState(),
    val whaleFootprintTab: WhaleFootprintSignalsTabState = WhaleFootprintSignalsTabState(),
    val optionScalperTab: OptionScalperSignalsTabState = OptionScalperSignalsTabState(),
    val strictMtfConfluence: Boolean = false,
    val mtfFilteredOutCount: Int = 0,
    val mtfConfluenceByKey: Map<String, MtfConfluenceResult> = emptyMap(),
    val quickRiskQtyByKey: Map<String, Int> = emptyMap(),
    val riskPerTradePercent: Double = RiskGuardrailConfig.DEFAULT.riskPerTradePercent,
    val autoPaperTradeConfig: AutoPaperTradeConfig = AutoPaperTradeConfig.DEFAULT,
    val autoTradeStatus: String? = null,
    val autoPlacedCount: Int = 0,
    val morningPlanState: AiUiState<String> = AiUiState.Idle,
    val vrpFilterConfig: VrpSignalFilterConfig = VrpSignalFilterConfig.DEFAULT,
    val vrpFilteredOutCount: Int = 0,
    val vrpBadgeByKey: Map<String, VrpSignalBadge> = emptyMap(),
    val vrpScanner: VrpScannerUiState = VrpScannerUiState(),
    val breadthFilterConfig: BreadthFilterConfig = BreadthFilterConfig.DEFAULT,
    val breadthFilteredOutCount: Int = 0,
    val breadthBadgeByKey: Map<String, BreadthConfluenceBadge> = emptyMap(),
    val cavemanFilterEnabled: Boolean = false,
    val cavemanFilteredOutCount: Int = 0,
    val cavemanGateByKey: Map<String, com.example.domain.caveman.CavemanGateResult> = emptyMap()
)

@HiltViewModel
class SignalsViewModel @Inject constructor(
    private val signalRepository: SignalRepository,
    private val aiMarketRepository: AiMarketRepository,
    private val prefsRepository: TradingPreferencesRepository,
    private val tradingRepository: TradingRepository,
    private val marketDataRepository: MarketDataRepository,
    private val marketIntelligenceRepository: MarketIntelligenceRepository,
    private val patternSignalService: PatternSignalService,
    private val autoPaperTradeCoordinator: AutoPaperTradeCoordinator,
    private val alertScannerService: AlertScannerService,
    private val orderflowTapeRepository: OrderflowTapeRepository,
    private val setupTrackerRepository: SetupTrackerRepository,
    private val scheduledScanRunner: ScheduledScanRunner,
    private val optionScoreService: OptionScoreService,
    private val webAudioCueEngine: WebAudioCueEngine
) : ViewModel() {

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _selectedTab = MutableStateFlow(SignalsTab.ACTIVE)
    val selectedTab: StateFlow<SignalsTab> = _selectedTab.asStateFlow()

    val pinnedTabKeys: StateFlow<Set<String>> = prefsRepository.pinnedSignalsTabsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TradingPreferencesRepository.DEFAULT_PINNED_SIGNALS_TABS
    )

    private val _vwapProTab = MutableStateFlow(VwapProSignalsTabState())
    val vwapProTab: StateFlow<VwapProSignalsTabState> = _vwapProTab.asStateFlow()
    private var vwapProScanJob: kotlinx.coroutines.Job? = null

    private val _tvSuiteTab = MutableStateFlow(TvSuiteSignalsTabState())
    val tvSuiteTab: StateFlow<TvSuiteSignalsTabState> = _tvSuiteTab.asStateFlow()
    private var tvSuiteScanJob: kotlinx.coroutines.Job? = null

    private val _cprTab = MutableStateFlow(CprMomentumTabState())
    val cprTab: StateFlow<CprMomentumTabState> = _cprTab.asStateFlow()
    private var cprScanJob: kotlinx.coroutines.Job? = null

    private val _mmcTab = MutableStateFlow(MmcTabState())
    val mmcTab: StateFlow<MmcTabState> = _mmcTab.asStateFlow()
    private var mmcScanJob: kotlinx.coroutines.Job? = null

    private val _filters = MutableStateFlow(SignalsFilterState())
    private val _historySubTab = MutableStateFlow(HistorySubTab.BACKTESTER)
    private val _selectedId = MutableStateFlow<String?>(null)
    private val _isRefreshing = MutableStateFlow(false)
    private val _aiStates = MutableStateFlow<Map<String, AiUiState<AiSignalSecondOpinion>>>(emptyMap())
    private val _morningPlanState = MutableStateFlow<AiUiState<String>>(AiUiState.Idle)
    private var morningPlanJob: kotlinx.coroutines.Job? = null
    private val _astroCalendarPrefs = MutableStateFlow(AstroCalendarPrefs())
    private val _analyticsPrefs = MutableStateFlow(AnalyticsPrefs())
    private val _analyticsSnapshots = MutableStateFlow(AnalyticsSnapshots())
    private val _selectedPatternFilter = MutableStateFlow<PatternType?>(null)
    private val _patternSubTab = MutableStateFlow(PatternSetupsSubTab.SIGNALS)
    private val _isScanningSetups = MutableStateFlow(false)
    private val _isScanningAlerts = MutableStateFlow(false)
    private val _amdPocPrefs = MutableStateFlow(AmdPocPrefs())
    private val _amdPocItems = MutableStateFlow<List<AmdPocSignalScanItem>>(emptyList())
    private val _isScanningAmdPoc = MutableStateFlow(false)
    private val _amdPocLastScannedLabel = MutableStateFlow("")
    private val _amdDeltaValidationEnabled = MutableStateFlow(true)
    private val _liqDeltaSubTab = MutableStateFlow(PatternSetupsSubTab.SIGNALS)
    private val _liqDeltaMarketFilter = MutableStateFlow(LiquidityProfilerMarket.AUTO)
    private val _liqDeltaHtfOnly = MutableStateFlow(false)
    private val _isScanningLiqDelta = MutableStateFlow(false)
    private val _liqDeltaLastScannedLabel = MutableStateFlow("")
    private val _whaleSubTab = MutableStateFlow(PatternSetupsSubTab.SIGNALS)
    private val _whaleFilter = MutableStateFlow(WhaleFootprintFilter.ALL)
    private val _isScanningWhale = MutableStateFlow(false)
    private val _whaleLastScannedLabel = MutableStateFlow("")
    private val _optionScalperSubTab = MutableStateFlow(PatternSetupsSubTab.SIGNALS)
    private val _optionScalperFilter = MutableStateFlow(OptionScalperFilter.ALL)
    private val _isScanningOptionScalper = MutableStateFlow(false)
    private val _optionScalperLastScannedLabel = MutableStateFlow("")
    private val _vrpScannerState = MutableStateFlow(VrpScannerUiState())
    private val cachedLiveIvBySymbol = java.util.concurrent.ConcurrentHashMap<String, Double>()
    @Volatile
    private var cachedInstruments: List<com.example.domain.model.Instrument> = emptyList()
    private val promotedPatternBreakEvenIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val promotedLiqDeltaBreakEvenIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val promotedWhaleBreakEvenIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val promotedOptionScalperBreakEvenIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val patternTrailGuard = com.example.domain.score.SetupTrailGuard()
    private val liqDeltaTrailGuard = com.example.domain.score.SetupTrailGuard()
    private val whaleTrailGuard = com.example.domain.score.SetupTrailGuard()
    private val optionScalperTrailGuard = com.example.domain.score.SetupTrailGuard()
    private val isComputingAnalytics = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile
    private var lastTrackerSyncMs: Long = 0L

    private fun syncTrackerThrottled(cooldownMs: Long = 30_000L) {
        val now = System.currentTimeMillis()
        if (now - lastTrackerSyncMs < cooldownMs) return
        lastTrackerSyncMs = now
        viewModelScope.launch(Dispatchers.Default) {
            runCatching { scheduledScanRunner.syncLiveTrackerNow() }
        }
    }

    @Volatile
    private var cachedAstroNowSnapshot: AstroCycleSnapshot? = null

    @Volatile
    private var cachedAstroNowAtMillis: Long = 0L

    @Volatile
    private var cachedAstroCalendarBase: CachedAstroCalendarBase? = null

    @Volatile
    private var cachedSelectedDateSnap: Pair<LocalDate, AstroCycleSnapshot>? = null

    private fun <T> Flow<T>.throttleLatest(windowMillis: Long): Flow<T> = channelFlow {
        var lastEmitAt = 0L
        collectLatest { item ->
            val wait = (lastEmitAt + windowMillis) - System.currentTimeMillis()
            if (wait > 0L) delay(wait)
            lastEmitAt = System.currentTimeMillis()
            send(item)
        }
    }

    private val throttledInstrumentsFlow: StateFlow<List<Instrument>> = signalRepository.instrumentsFlow
        .throttleLatest(1_200L)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList()
        )

    private fun isAppStarted(): Boolean = runCatching {
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }.getOrDefault(true)

    init {
        // Real-time Volatility & Strategy Backtester updater driven by live candles and active calibration
        viewModelScope.launch {
            computeAnalytics(forceHistoryFetch = true)
            while (isActive) {
                delay(4_000L)
                val tab = _filters.value.tab
                if (isAppStarted() && (tab == SignalsTab.VOLATILITY || tab == SignalsTab.HISTORY)) {
                    computeAnalytics(forceHistoryFetch = false)
                }
            }
        }
        // Sync global POC-retest delta validation toggle from Strategy Workbench / Chart
        viewModelScope.launch {
            prefsRepository.deltaValidationAtPocRetestFlow.collect { enabled ->
                if (_amdDeltaValidationEnabled.value != enabled) {
                    _amdDeltaValidationEnabled.value = enabled
                    if (_amdPocItems.value.isNotEmpty()) {
                        scanAmdPocSetupsInternal(forceHistoryFetch = false)
                    }
                }
            }
        }
        // Dedicated AMD + FRVP + POC Retest + Delta multi-market scanner
        viewModelScope.launch {
            scanAmdPocSetupsInternal(forceHistoryFetch = true)
            while (isActive) {
                delay(12_000L)
                if (isAppStarted() && _filters.value.tab == SignalsTab.AMD_POC) {
                    scanAmdPocSetupsInternal(forceHistoryFetch = false)
                }
            }
        }
        // Decoupled setup stop-to-cost & T1+ trailing stop promoter (never runs inside Flow combine lambdas)
        viewModelScope.launch(Dispatchers.Default) {
            combine(
                setupTrackerRepository.openSetups,
                throttledInstrumentsFlow
            ) { open, liveInstruments -> open to liveInstruments }
                .conflate()
                .collect { (open, liveInstruments) ->
                    if (!isAppStarted() || open.isEmpty() || liveInstruments.isEmpty()) return@collect
                    val quotesMap = liveInstruments.associateBy { it.symbol.uppercase(java.util.Locale.US) }
                    evaluateAndPersistSetupTrails(open, quotesMap)
                }
        }
        // Background Auto Paper-Trade forwarding for Active & Quant/Growthvista signals
        val quantAutoStrategies = setOf(
            SignalStrategy.GROWTHVISTA_CONFLUENCE,
            SignalStrategy.QUANT_DESK_ALPHA,
            SignalStrategy.DATA_DRIVEN_QUANT,
            SignalStrategy.QUANT_MEAN_REVERSION,
            SignalStrategy.QUANT_BREAKOUT
        )
        viewModelScope.launch(Dispatchers.Default) {
            signalRepository.activeSignals
                .conflate()
                .collect { active ->
                    if (!isAppStarted() || active.isEmpty()) return@collect
                    runCatching {
                        autoPaperTradeCoordinator.autoExecuteSignalItems(active, "ACTIVE")
                        val quant = active.filter { it.signal.strategy in quantAutoStrategies }
                        if (quant.isNotEmpty()) {
                            autoPaperTradeCoordinator.autoExecuteSignalItems(quant, "QUANT_GROWTHVISTA")
                        }
                    }
                    delay(2_500L)
                }
        }
        // Background Auto Paper-Trade forwarding for AMD + POC setups
        viewModelScope.launch(Dispatchers.Default) {
            _amdPocItems
                .collect { items ->
                    if (!isAppStarted() || items.isEmpty()) return@collect
                    runCatching {
                        autoPaperTradeCoordinator.autoExecuteAmdPocItems(items.map { it.analysis })
                    }
                    delay(2_500L)
                }
        }
        // Background Auto Paper-Trade forwarding for Scanner alert events
        viewModelScope.launch(Dispatchers.Default) {
            alertScannerService.events
                .conflate()
                .collect { events ->
                    if (!isAppStarted() || events.isEmpty()) return@collect
                    runCatching {
                        autoPaperTradeCoordinator.autoExecuteAlertEvents(events)
                    }
                    delay(2_500L)
                }
        }
    }

    private suspend fun evaluateAndPersistSetupTrails(
        open: List<com.example.domain.score.TrackedSetup>,
        quotesMap: Map<String, Instrument>
    ) = withContext(Dispatchers.IO) {
        val allOpenIds = open.mapTo(HashSet(open.size)) { it.id }
        promotedPatternBreakEvenIds.retainAll(allOpenIds)
        promotedLiqDeltaBreakEvenIds.retainAll(allOpenIds)
        promotedWhaleBreakEvenIds.retainAll(allOpenIds)
        promotedOptionScalperBreakEvenIds.retainAll(allOpenIds)
        patternTrailGuard.retainOpenIds(allOpenIds)
        liqDeltaTrailGuard.retainOpenIds(allOpenIds)
        whaleTrailGuard.retainOpenIds(allOpenIds)
        optionScalperTrailGuard.retainOpenIds(allOpenIds)

        for (rawSetup in open) {
            val isChain = ChainSetupScope.isChainSetup(rawSetup)
            if (isChain) continue
            val (displaySym, guard, promotedSet) = when {
                LiqDeltaSetupScope.isLiqDeltaSetup(rawSetup) -> Triple(
                    LiqDeltaSetupScope.displaySymbol(rawSetup.symbol),
                    liqDeltaTrailGuard,
                    promotedLiqDeltaBreakEvenIds
                )
                WhaleFootprintSetupScope.isWhaleFootprintSetup(rawSetup) -> Triple(
                    WhaleFootprintSetupScope.displaySymbol(rawSetup.symbol),
                    whaleTrailGuard,
                    promotedWhaleBreakEvenIds
                )
                OptionScalpSetupScope.isOptionScalpSetup(rawSetup) -> Triple(
                    OptionScalpSetupScope.displaySymbol(rawSetup.symbol),
                    optionScalperTrailGuard,
                    promotedOptionScalperBreakEvenIds
                )
                else -> Triple(rawSetup.symbol, patternTrailGuard, promotedPatternBreakEvenIds)
            }
            val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(displaySym)
                ?: displaySym.uppercase(java.util.Locale.US)
            val livePrice = resolveLiveInstrument(displaySym, quotesMap, underlying)?.ltp?.toDouble()
            if (livePrice == null || livePrice <= 0.0) continue

            val pastT1WhileActive = rawSetup.status == SetupStatus.ACTIVE &&
                rawSetup.direction * (livePrice - rawSetup.target1) >= 0.0
            if (rawSetup.status == SetupStatus.AT_T1 || rawSetup.status == SetupStatus.AT_T2 || pastT1WhileActive) {
                val trailed = SetupTracker.trailedStopAfterT1(rawSetup, livePrice)
                if (guard.tryAcquireTrail(rawSetup, trailed)) {
                    var ok = false
                    try {
                        setupTrackerRepository.trailStopAfterT1IfEligible(rawSetup, livePrice)
                        ok = true
                    } finally {
                        guard.finishTrail(rawSetup.id, succeeded = ok)
                    }
                }
            } else if (rawSetup.status == SetupStatus.ACTIVE &&
                rawSetup.breakEvenAtMillis == null &&
                !promotedSet.contains(rawSetup.id) &&
                SetupsViewModel.isLiveBreakEvenReached(rawSetup, livePrice)
            ) {
                if (promotedSet.add(rawSetup.id)) {
                    runCatching {
                        setupTrackerRepository.promoteStopToCostIfEligible(rawSetup, livePrice)
                    }.onFailure {
                        promotedSet.remove(rawSetup.id)
                    }
                }
            }
        }
    }

    private val selectionAndRefresh = combine(
        _selectedId,
        _isRefreshing,
        _aiStates,
        prefsRepository.configFlow,
        aiMarketRepository.connectionStatus,
        prefsRepository.audioCueSettingsFlow,
        webAudioCueEngine.engineStatus,
        prefsRepository.notificationPreferencesFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        MetaBits(
            selectedId = values[0] as String?,
            refreshing = values[1] as Boolean,
            aiStates = values[2] as Map<String, AiUiState<AiSignalSecondOpinion>>,
            signalNotificationsEnabled = (values[3] as com.example.domain.model.TradingConfig).signalNotificationsEnabled,
            aiStatus = values[4] as AiConnectionStatus,
            audioCueSettings = values[5] as AudioCueSettings,
            audioEngineStatus = values[6] as String,
            notificationPreferences = values[7] as NotificationPreferences
        )
    }

    private val historyFlow = combine(
        signalRepository.signalRecords,
        signalRepository.signalAccuracy,
        _historySubTab
    ) { records, stats, subTab -> Triple(records, stats, subTab) }

    private val filterAndAstroFlow = combine(
        _filters,
        signalRepository.astroFilterConfig,
        _astroCalendarPrefs,
        prefsRepository.rsiScannerFilterFlow
    ) { filters, astroCfg, calPrefs, rsiCfg ->
        FilterAndAstroBundle(
            filters = filters,
            astroConfig = astroCfg,
            calendarPrefs = calPrefs,
            rsiFilterConfig = rsiCfg
        )
    }

    private val analyticsFlow = combine(
        _analyticsPrefs,
        _analyticsSnapshots,
        signalRepository.calibrationConfig,
        throttledInstrumentsFlow
    ) { prefs, snaps, calCfg, instruments ->
        val symbols = instruments.map { it.symbol }.ifEmpty {
            listOf("RELIANCE", "TCS", "HDFCBANK", "NIFTY", "BANKNIFTY", "BTCUSDT")
        }
        val activeSym = if (prefs.symbol in symbols) prefs.symbol else symbols.first()
        AnalyticsCombined(
            selectedSymbol = activeSym,
            selectedTimeframe = prefs.timeframe,
            availableSymbols = symbols,
            volatilitySnapshot = snaps.volatility,
            backtestSnapshot = snaps.backtest,
            calibrationConfig = calCfg,
            isLoading = snaps.isLoading
        )
    }

    private val patternTrackerFlow = combine(
        setupTrackerRepository.openSetups,
        setupTrackerRepository.closedSetups,
        optionScoreService.scores,
        _patternSubTab
    ) { open, closed, scores, subTab ->
        // Strictly exclude option-chain (Data Dash), Liquidity Delta + HTF, Whale Footprint, and Option Scalper setups.
        val rawPatternOpen = open.filter {
            !ChainSetupScope.isChainSetup(it) &&
                !LiqDeltaSetupScope.isLiqDeltaSetup(it) &&
                !WhaleFootprintSetupScope.isWhaleFootprintSetup(it) &&
                !OptionScalpSetupScope.isOptionScalpSetup(it)
        }
        val patternOpen = SetupBoard.openOrdered(rawPatternOpen)
        val patternClosed = SetupBoard.journalOrdered(
            closed.filter {
                !ChainSetupScope.isChainSetup(it) &&
                    !LiqDeltaSetupScope.isLiqDeltaSetup(it) &&
                    !WhaleFootprintSetupScope.isWhaleFootprintSetup(it) &&
                    !OptionScalpSetupScope.isOptionScalpSetup(it)
            }
        )
        val tierRows = SetupBoard.tierRows(patternOpen, patternClosed)
            .filter { it.tier != SetupTier.SNIPER && it.tier != SetupTier.HERO_ZERO }
        PatternSetupsTrackerUiState(
            selectedSubTab = subTab,
            open = patternOpen,
            journal = patternClosed,
            tierRows = tierRows,
            summary = SetupBoard.summary(patternOpen, patternClosed),
            performance = computePatternSetupsPerformance(patternClosed),
            chainScoresByUnderlying = scores.associateBy { it.underlying.uppercase(java.util.Locale.US) }
        )
    }.conflate().flowOn(Dispatchers.Default)

    private val liqDeltaTrackerFlow = combine(
        setupTrackerRepository.openSetups,
        setupTrackerRepository.closedSetups,
        optionScoreService.scores,
        _liqDeltaSubTab
    ) { open, closed, scores, subTab ->
        val rawLiqOpen = open.filter { LiqDeltaSetupScope.isLiqDeltaSetup(it) }
        val liqOpen = SetupBoard.openOrdered(rawLiqOpen.map { LiqDeltaSetupScope.normalizeForDisplay(it) })
        val liqClosed = SetupBoard.journalOrdered(
            closed.filter { LiqDeltaSetupScope.isLiqDeltaSetup(it) }
                .map { LiqDeltaSetupScope.normalizeForDisplay(it) }
        )
        val tierRows = SetupBoard.tierRows(liqOpen, liqClosed)
            .filter { it.tier != SetupTier.SNIPER && it.tier != SetupTier.HERO_ZERO }
        PatternSetupsTrackerUiState(
            selectedSubTab = subTab,
            open = liqOpen,
            journal = liqClosed,
            tierRows = tierRows,
            summary = SetupBoard.summary(liqOpen, liqClosed),
            performance = computePatternSetupsPerformance(liqClosed),
            chainScoresByUnderlying = scores.associateBy { it.underlying.uppercase(java.util.Locale.US) }
        )
    }.conflate().flowOn(Dispatchers.Default)

    private val liqDeltaSignalsFlow = combine(
        patternSignalService.signals,
        _liqDeltaMarketFilter,
        _liqDeltaHtfOnly,
        _isScanningLiqDelta,
        patternSignalService.lastSkippedReason,
        _liqDeltaLastScannedLabel,
        liqDeltaTrackerFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val allSignals = values[0] as List<PatternSignal>
        val marketFilter = values[1] as LiquidityProfilerMarket
        val htfOnly = values[2] as Boolean
        val scanning = values[3] as Boolean
        val skipped = values[4] as String?
        val lastLabel = values[5] as String
        val tracker = values[6] as PatternSetupsTrackerUiState
        LiquidityDeltaSignalsTabState(
            setups = allSignals.filter { it.patternType == PatternType.LIQUIDITY_DELTA_HTF },
            marketFilter = marketFilter,
            htfConfluenceOnly = htfOnly,
            isScanning = scanning,
            feedSkippedReason = skipped,
            lastScannedLabel = lastLabel,
            tracker = tracker
        )
    }

    private val whaleTrackerFlow = combine(
        setupTrackerRepository.openSetups,
        setupTrackerRepository.closedSetups,
        optionScoreService.scores,
        _whaleSubTab
    ) { open, closed, scores, subTab ->
        val rawWhaleOpen = open.filter { WhaleFootprintSetupScope.isWhaleFootprintSetup(it) }
        val whaleOpen = SetupBoard.openOrdered(rawWhaleOpen.map { WhaleFootprintSetupScope.normalizeForDisplay(it) })
        val whaleClosed = SetupBoard.journalOrdered(
            closed.filter { WhaleFootprintSetupScope.isWhaleFootprintSetup(it) }
                .map { WhaleFootprintSetupScope.normalizeForDisplay(it) }
        )
        val tierRows = SetupBoard.tierRows(whaleOpen, whaleClosed)
            .filter { it.tier != SetupTier.SNIPER && it.tier != SetupTier.HERO_ZERO }
        PatternSetupsTrackerUiState(
            selectedSubTab = subTab,
            open = whaleOpen,
            journal = whaleClosed,
            tierRows = tierRows,
            summary = SetupBoard.summary(whaleOpen, whaleClosed),
            performance = computePatternSetupsPerformance(whaleClosed),
            chainScoresByUnderlying = scores.associateBy { it.underlying.uppercase(java.util.Locale.US) }
        )
    }.conflate().flowOn(Dispatchers.Default)

    private val whaleFootprintSignalsFlow = combine(
        patternSignalService.signals,
        _whaleFilter,
        _isScanningWhale,
        patternSignalService.lastSkippedReason,
        _whaleLastScannedLabel,
        whaleTrackerFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val allSignals = values[0] as List<PatternSignal>
        val filter = values[1] as WhaleFootprintFilter
        val scanning = values[2] as Boolean
        val skipped = values[3] as String?
        val lastLabel = values[4] as String
        val tracker = values[5] as PatternSetupsTrackerUiState
        WhaleFootprintSignalsTabState(
            setups = allSignals.filter { WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) },
            filter = filter,
            isScanning = scanning,
            feedSkippedReason = skipped,
            lastScannedLabel = lastLabel,
            tracker = tracker
        )
    }

    private val optionScalperTrackerFlow = combine(
        setupTrackerRepository.openSetups,
        setupTrackerRepository.closedSetups,
        optionScoreService.scores,
        _optionScalperSubTab
    ) { open, closed, scores, subTab ->
        val rawScalpOpen = open.filter { OptionScalpSetupScope.isOptionScalpSetup(it) }
        val scalpOpen = SetupBoard.openOrdered(rawScalpOpen.map { OptionScalpSetupScope.normalizeForDisplay(it) })
        val scalpClosed = SetupBoard.journalOrdered(
            closed.filter { OptionScalpSetupScope.isOptionScalpSetup(it) }
                .map { OptionScalpSetupScope.normalizeForDisplay(it) }
        )
        val tierRows = SetupBoard.tierRows(scalpOpen, scalpClosed)
            .filter { it.tier != SetupTier.SNIPER && it.tier != SetupTier.HERO_ZERO }
        PatternSetupsTrackerUiState(
            selectedSubTab = subTab,
            open = scalpOpen,
            journal = scalpClosed,
            tierRows = tierRows,
            summary = SetupBoard.summary(scalpOpen, scalpClosed),
            performance = computePatternSetupsPerformance(scalpClosed),
            chainScoresByUnderlying = scores.associateBy { it.underlying.uppercase(java.util.Locale.US) }
        )
    }.conflate().flowOn(Dispatchers.Default)

    private val optionScalperSignalsFlow = combine(
        patternSignalService.signals,
        _optionScalperFilter,
        _isScanningOptionScalper,
        patternSignalService.lastSkippedReason,
        _optionScalperLastScannedLabel,
        optionScalperTrackerFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val allSignals = values[0] as List<PatternSignal>
        val filter = values[1] as OptionScalperFilter
        val scanning = values[2] as Boolean
        val skipped = values[3] as String?
        val lastLabel = values[4] as String
        val tracker = values[5] as PatternSetupsTrackerUiState
        OptionScalperSignalsTabState(
            setups = allSignals.filter { OptionScalpDetectorShared.isOptionScalpPattern(it.patternType) },
            filter = filter,
            isScanning = scanning,
            feedSkippedReason = skipped,
            lastScannedLabel = lastLabel,
            tracker = tracker
        )
    }

    private val patternSetupsFlow = combine(
        patternSignalService.signals,
        _selectedPatternFilter,
        patternSignalService.lastSkippedReason,
        _isScanningSetups,
        patternTrackerFlow
    ) { setups, filter, skippedReason, scanning, tracker ->
        PatternSetupsBundle(
            setups = setups.filterNot { OptionScalpDetectorShared.isOptionScalpPattern(it.patternType) },
            selectedFilter = filter,
            skippedReason = skippedReason,
            isScanning = scanning,
            tracker = tracker
        )
    }

    private val alertScannerFlow = combine(
        alertScannerService.rules,
        alertScannerService.events,
        alertScannerService.lastSkippedReason,
        _isScanningAlerts,
        throttledInstrumentsFlow,
        prefsRepository.rsiScannerFilterFlow,
        alertScannerService.rsiFilteredCount
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val rules = values[0] as List<AlertRule>
        @Suppress("UNCHECKED_CAST")
        val events = values[1] as List<AlertEvent>
        val skipped = values[2] as String?
        val scanning = values[3] as Boolean
        @Suppress("UNCHECKED_CAST")
        val instruments = values[4] as List<Instrument>
        val rsiCfg = values[5] as RsiScannerFilterConfig
        val rsiFiltered = values[6] as Int
        AlertScannerUiState(
            rules = rules,
            events = events,
            segmentGateStatuses = alertScannerService.segmentGateSnapshot(),
            realDeltaSegments = MarketSegment.entries
                .filter { alertScannerService.segmentSupportsRealDelta(it) }
                .toSet(),
            availableSymbolsBySegment = instruments.associate { it.symbol.uppercase() to it.segment },
            lastSkippedReason = skipped,
            isScanning = scanning,
            rsiFilterConfig = rsiCfg,
            rsiFilteredCount = rsiFiltered
        )
    }

    private val amdPocFlow = combine(
        _amdPocPrefs,
        _amdPocItems,
        _isScanningAmdPoc,
        _amdPocLastScannedLabel,
        _amdDeltaValidationEnabled
    ) { prefs, items, scanning, lastLabel, deltaValidation ->
        AmdPocSignalsTabState(
            items = items,
            actionableCount = items.count { it.analysis.isActionable },
            marketFilter = prefs.marketFilter,
            timeframe = prefs.timeframe,
            actionableOnly = prefs.actionableOnly,
            deltaValidationEnabled = deltaValidation,
            deltaVetoedCount = items.count { it.analysis.retestDeltaVetoed },
            isScanning = scanning,
            lastScannedLabel = lastLabel
        )
    }

    private val disciplineAndAutoFlow = combine(
        prefsRepository.strictMtfConfluenceFlow,
        prefsRepository.autoPaperTradeConfigFlow,
        prefsRepository.riskGuardrailConfigFlow,
        tradingRepository.accountState,
        autoPaperTradeCoordinator.lastActionStatus,
        autoPaperTradeCoordinator.autoPlacedCount,
        autoPaperTradeCoordinator.executionLogs,
        _morningPlanState,
        prefsRepository.vrpSignalFilterConfigFlow,
        prefsRepository.activePaperBookFlow,
        _vrpScannerState,
        prefsRepository.breadthFilterConfigFlow,
        marketIntelligenceRepository.stocks,
        marketIntelligenceRepository.globalMarkets,
        prefsRepository.cavemanGateFilterEnabledFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        DisciplineAndAutoBundle(
            strictMtfConfluence = values[0] as Boolean,
            autoPaperTradeConfig = values[1] as AutoPaperTradeConfig,
            riskGuardrailConfig = values[2] as RiskGuardrailConfig,
            accountState = values[3] as AccountState,
            autoTradeStatus = values[4] as String?,
            autoPlacedCount = values[5] as Int,
            autoTradeLogs = values[6] as List<AutoTradeExecutionLog>,
            morningPlanState = values[7] as AiUiState<String>,
            vrpFilterConfig = values[8] as VrpSignalFilterConfig,
            activePaperBook = values[9] as PaperBook,
            vrpScanner = values[10] as VrpScannerUiState,
            breadthFilterConfig = values[11] as BreadthFilterConfig,
            nseStocks = values[12] as List<com.example.domain.market.StockMarketSnapshot>,
            globalQuotes = values[13] as List<com.example.domain.market.GlobalMarketQuote>,
            cavemanFilterEnabled = values[14] as Boolean
        )
    }

    val uiState: StateFlow<SignalsUiState> = combine(
        signalRepository.activeSignals,
        signalRepository.savedSignals,
        historyFlow,
        filterAndAstroFlow,
        selectionAndRefresh,
        analyticsFlow,
        patternSetupsFlow,
        alertScannerFlow,
        amdPocFlow,
        throttledInstrumentsFlow,
        liqDeltaSignalsFlow,
        whaleFootprintSignalsFlow,
        optionScalperSignalsFlow,
        disciplineAndAutoFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val active = values[0] as List<SignalUiItem>
        @Suppress("UNCHECKED_CAST")
        val saved = values[1] as List<SignalUiItem>
        @Suppress("UNCHECKED_CAST")
        val historyTriple = values[2] as Triple<List<SignalRecord>, SignalAccuracyStats, HistorySubTab>
        @Suppress("UNCHECKED_CAST")
        val filterBundle = values[3] as FilterAndAstroBundle
        val meta = values[4] as MetaBits
        val analytics = values[5] as AnalyticsCombined
        val setupsBundle = values[6] as PatternSetupsBundle
        val alertScannerState = values[7] as AlertScannerUiState
        val amdPocState = values[8] as AmdPocSignalsTabState
        @Suppress("UNCHECKED_CAST")
        val liveInstruments = values[9] as List<Instrument>
        val liqDeltaState = values[10] as LiquidityDeltaSignalsTabState
        val whaleFootprintState = values[11] as WhaleFootprintSignalsTabState
        val optionScalperState = values[12] as OptionScalperSignalsTabState
        val disciplineBundle = values[13] as DisciplineAndAutoBundle
        val quotesMap = liveInstruments.associateBy { it.symbol.uppercase(java.util.Locale.US) }

        val candlesBySymbolCache = HashMap<String, Map<Timeframe, List<com.example.domain.signal.Candle>>>()
        fun candlesFor(symbol: String): Map<Timeframe, List<com.example.domain.signal.Candle>> =
            candlesBySymbolCache.getOrPut(symbol.uppercase(java.util.Locale.US)) {
                signalRepository.getCandlesByTimeframe(symbol)
            }

        val (records, stats, historySubTab) = historyTriple
        val filters = filterBundle.filters
        val astroCfg = filterBundle.astroConfig
        val calPrefs = filterBundle.calendarPrefs
        val rsiCfg = filterBundle.rsiFilterConfig
        val nowMillis = System.currentTimeMillis()
        val astroSnap = cachedAstroNowSnapshot?.takeIf {
            nowMillis - cachedAstroNowAtMillis < 30_000L
        } ?: AstroTradingEngine.compute().also {
            cachedAstroNowSnapshot = it
            cachedAstroNowAtMillis = nowMillis
        }
        val quantGrowthvistaStrategies = setOf(
            SignalStrategy.GROWTHVISTA_CONFLUENCE,
            SignalStrategy.QUANT_DESK_ALPHA,
            SignalStrategy.DATA_DRIVEN_QUANT,
            SignalStrategy.QUANT_MEAN_REVERSION,
            SignalStrategy.QUANT_BREAKOUT
        )
        val quantGrowthvistaItems = active.filter { it.signal.strategy in quantGrowthvistaStrategies }
        val source = when (filters.tab) {
            SignalsTab.ACTIVE -> active
            SignalsTab.QUANT_GROWTHVISTA -> quantGrowthvistaItems
            SignalsTab.SAVED -> saved
            SignalsTab.MICRO_SL, SignalsTab.GAMMA_BLAST, SignalsTab.AMD_POC, SignalsTab.SETUPS, SignalsTab.VWAP_PRO, SignalsTab.TV_SUITE, SignalsTab.CPR_MOMENTUM, SignalsTab.MMC, SignalsTab.LIQ_DELTA_HTF, SignalsTab.WHALE_FOOTPRINT, SignalsTab.OPTION_SCALPER, SignalsTab.SCANNER, SignalsTab.HISTORY, SignalsTab.VOLATILITY, SignalsTab.ASTRO_EVENTS, SignalsTab.LION_STOCKS, SignalsTab.SWING_SCANNERS, SignalsTab.ZONEX -> emptyList()
        }
        val preRsiSignals = source.filter { item ->
            val sig = item.signal
            val astroOk = if (astroCfg.enabled) {
                AstroTradingEngine.evaluateFilterMatch(astroSnap, sig.direction, astroCfg).passes
            } else {
                true
            }
            val minProbOk = if (filters.tab == SignalsTab.QUANT_GROWTHVISTA) {
                true
            } else {
                item.winProbabilityPercent >= filters.minWinProb.minPercent
            }
            astroOk &&
                minProbOk &&
                matchesAssetCategory(sig.symbol, sig.segment, sig.instrumentType, sig.strategy, filters.assetCategory) &&
                (filters.strategy == null || sig.strategy == filters.strategy) &&
                (filters.direction == null || sig.direction == filters.direction) &&
                (filters.segment == null || sig.segment == filters.segment) &&
                (filters.confidence == null || sig.confidence == filters.confidence)
        }
        val rsiFilteredOutCount = if (filters.tab != SignalsTab.SAVED) {
            preRsiSignals.count {
                (it.rsiZone == RsiZone.OVERBOUGHT || it.rsiZone == RsiZone.OVERSOLD) && !it.rsiBypassed
            }
        } else {
            0
        }
        val afterRsiSignals = if (rsiCfg.enabled && !rsiCfg.bypassAll && filters.tab != SignalsTab.SAVED) {
            preRsiSignals.filter {
                (it.rsiZone != RsiZone.OVERBOUGHT && it.rsiZone != RsiZone.OVERSOLD) || it.rsiBypassed
            }
        } else {
            preRsiSignals
        }
        val mtfMap = HashMap<String, MtfConfluenceResult>()
        val vrpBadgeMap = HashMap<String, VrpSignalBadge>()
        val breadthBadgeMap = HashMap<String, BreadthConfluenceBadge>()
        val quickQtyMap = HashMap<String, Int>()
        val riskPct = disciplineBundle.riskGuardrailConfig.riskPerTradePercent
        val vrpCfg = disciplineBundle.vrpFilterConfig
        val cavemanGateMap = HashMap<String, com.example.domain.caveman.CavemanGateResult>()
        val cavemanEnabled = disciplineBundle.cavemanFilterEnabled
        val breadthCfg = disciplineBundle.breadthFilterConfig
        val needSetupEval = filters.tab == SignalsTab.SETUPS && setupsBundle.setups.isNotEmpty()
        val breadthBundle = if (afterRsiSignals.isNotEmpty() || needSetupEval) {
            BreadthSnapshotBuilder.build(
                instruments = liveInstruments,
                stocks = disciplineBundle.nseStocks,
                globals = disciplineBundle.globalQuotes,
                config = breadthCfg,
                nowMillis = nowMillis
            )
        } else {
            null
        }
        if (breadthBundle != null) {
            afterRsiSignals.forEach { item ->
            val sig = item.signal
            val cMap = candlesFor(sig.symbol)
            val mtf = MtfConfluenceEvaluator.evaluateForSymbol(
                directionIsLong = sig.direction == SignalDirection.LONG,
                candlesByTimeframe = cMap
            )
            mtfMap["signal:${sig.id}"] = mtf
            val vrpCandles = cMap[sig.timeframe] ?: cMap[Timeframe.M5] ?: cMap.values.firstOrNull().orEmpty()
            vrpBadgeMap["signal:${sig.id}"] = VrpVolatilityEngine.evaluateSignalBadge(
                directionIsLong = sig.direction == SignalDirection.LONG,
                segment = sig.segment,
                candles = vrpCandles,
                liveAtmIvPercent = cachedLiveIvBySymbol[sig.symbol.uppercase(java.util.Locale.US)],
                timeframe = sig.timeframe,
                config = vrpCfg
            )
            breadthBadgeMap["signal:${sig.id}"] = IndexBreadthAlignmentEngine.evaluateSignalBreadthBadge(
                symbol = sig.symbol,
                segment = sig.segment,
                directionIsLong = sig.direction == SignalDirection.LONG,
                bundle = breadthBundle,
                config = breadthCfg
            )
            val inst = quotesMap[sig.symbol.uppercase(java.util.Locale.US)]
            val capital = if (sig.segment.isUsdDenominated) {
                disciplineBundle.accountState.cryptoVirtualCapital.toDouble()
            } else {
                disciplineBundle.accountState.virtualCapital.toDouble()
            }
            quickQtyMap["signal:${sig.id}"] = AdvancedIndicators.positionSizeForRisk(
                capital = capital,
                riskPercent = riskPct,
                entry = sig.entryPrice.toDouble(),
                stopLoss = sig.stopLoss.toDouble(),
                lotSize = inst?.lotSize ?: 1
            )
            val gateQty = quickQtyMap["signal:${sig.id}"] ?: 0
            cavemanGateMap["signal:${sig.id}"] = com.example.domain.caveman.CavemanTradingEngine.evaluateGate(
                isLong = sig.direction == SignalDirection.LONG,
                segment = sig.segment,
                entryPrice = sig.entryPrice.toDouble(),
                stopLossPrice = sig.stopLoss.toDouble(),
                targetPrice = sig.target1.toDouble(),
                quantity = gateQty,
                capital = capital,
                candles = vrpCandles,
                reasons = sig.reasons,
                mtfResult = mtf,
                breadthBadge = breadthBadgeMap["signal:${sig.id}"],
                isOption = sig.instrumentType == InstrumentType.OPTIONS
            )
            }
        }
        if (needSetupEval && breadthBundle != null) {
            setupsBundle.setups.forEach { setup ->
                val cMap = candlesFor(setup.symbol)
                val mtf = MtfConfluenceEvaluator.evaluateForSymbol(
                    directionIsLong = setup.side == TradeSide.LONG,
                    candlesByTimeframe = cMap
                )
                mtfMap["setup:${setup.id}"] = mtf
                val vrpCandles = cMap[setup.timeframe] ?: cMap[Timeframe.M5] ?: cMap.values.firstOrNull().orEmpty()
                vrpBadgeMap["setup:${setup.id}"] = VrpVolatilityEngine.evaluateSignalBadge(
                    directionIsLong = setup.side == TradeSide.LONG,
                    segment = setup.segment,
                    candles = vrpCandles,
                    liveAtmIvPercent = cachedLiveIvBySymbol[setup.symbol.uppercase(java.util.Locale.US)],
                    timeframe = setup.timeframe,
                    config = vrpCfg
                )
                breadthBadgeMap["setup:${setup.id}"] = IndexBreadthAlignmentEngine.evaluateSignalBreadthBadge(
                    symbol = setup.symbol,
                    segment = setup.segment,
                    directionIsLong = setup.side == TradeSide.LONG,
                    bundle = breadthBundle,
                    config = breadthCfg
                )
                val inst = quotesMap[setup.symbol.uppercase(java.util.Locale.US)]
                val capital = if (setup.segment.isUsdDenominated) {
                    disciplineBundle.accountState.cryptoVirtualCapital.toDouble()
                } else {
                    disciplineBundle.accountState.virtualCapital.toDouble()
                }
                quickQtyMap["setup:${setup.id}"] = AdvancedIndicators.positionSizeForRisk(
                    capital = capital,
                    riskPercent = riskPct,
                    entry = setup.entryPrice,
                    stopLoss = setup.stopLoss,
                    lotSize = inst?.lotSize ?: 1
                )
            }
        }
        val mtfFilteredOutCount = if (disciplineBundle.strictMtfConfluence && filters.tab != SignalsTab.SAVED) {
            afterRsiSignals.count { mtfMap["signal:${it.signal.id}"]?.status != MtfConfluenceStatus.ALIGNED }
        } else {
            0
        }
        val afterMtfSignals = if (disciplineBundle.strictMtfConfluence && filters.tab != SignalsTab.SAVED) {
            afterRsiSignals.filter { mtfMap["signal:${it.signal.id}"]?.status == MtfConfluenceStatus.ALIGNED }
        } else {
            afterRsiSignals
        }
        val vrpFilteredOutCount = if (vrpCfg.enabled && filters.tab != SignalsTab.SAVED) {
            afterMtfSignals.count { vrpBadgeMap["signal:${it.signal.id}"]?.passesFilter == false }
        } else {
            0
        }
        val afterVrpSignals = if (vrpCfg.enabled && filters.tab != SignalsTab.SAVED) {
            afterMtfSignals.filter { vrpBadgeMap["signal:${it.signal.id}"]?.passesFilter != false }
        } else {
            afterMtfSignals
        }
        val breadthFilteredOutCount = if (breadthCfg.enabled && filters.tab != SignalsTab.SAVED) {
            afterVrpSignals.count { breadthBadgeMap["signal:${it.signal.id}"]?.passesFilter == false }
        } else {
            0
        }
        val afterBreadthSignals = if (breadthCfg.enabled && filters.tab != SignalsTab.SAVED) {
            afterVrpSignals.filter { breadthBadgeMap["signal:${it.signal.id}"]?.passesFilter != false }
        } else {
            afterVrpSignals
        }
        val cavemanFilteredOutCount = if (cavemanEnabled && filters.tab != SignalsTab.SAVED) {
            afterBreadthSignals.count { (cavemanGateMap["signal:${it.signal.id}"]?.passedCount ?: 0) < 6 }
        } else {
            0
        }
        val filteredSignals = if (cavemanEnabled && filters.tab != SignalsTab.SAVED) {
            afterBreadthSignals.filter { (cavemanGateMap["signal:${it.signal.id}"]?.passedCount ?: 0) >= 6 }
        } else {
            afterBreadthSignals
        }
        val displayedPatternSetups = if (needSetupEval) {
            setupsBundle.setups.filter { setup ->
                val mtfOk = !disciplineBundle.strictMtfConfluence || mtfMap["setup:${setup.id}"]?.status == MtfConfluenceStatus.ALIGNED
                val vrpOk = !vrpCfg.enabled || vrpBadgeMap["setup:${setup.id}"]?.passesFilter != false
                val brOk = !breadthCfg.enabled || breadthBadgeMap["setup:${setup.id}"]?.passesFilter != false
                mtfOk && vrpOk && brOk
            }
        } else {
            setupsBundle.setups
        }
        val isHistoryTab = filters.tab == SignalsTab.HISTORY
        val filteredRecords = if (isHistoryTab) {
            records.filter { rec ->
                matchesAssetCategory(rec.symbol, rec.segment, rec.instrumentType, rec.strategy, filters.assetCategory) &&
                    (filters.strategy == null || rec.strategy == filters.strategy) &&
                    (filters.direction == null || rec.direction == filters.direction) &&
                    (filters.segment == null || rec.segment == filters.segment) &&
                    (filters.confidence == null || rec.confidence == filters.confidence)
            }
        } else {
            emptyList()
        }
        val filteredAccuracy = if (!isHistoryTab || filteredRecords.size == records.size) {
            stats
        } else {
            SignalAccuracyStats(
                totalResolved = filteredRecords.size,
                t1Hits = filteredRecords.count { it.outcome == SignalOutcome.HIT_T1 },
                t2Hits = filteredRecords.count { it.outcome == SignalOutcome.HIT_T2 },
                slHits = filteredRecords.count { it.outcome == SignalOutcome.HIT_SL },
                expiredCount = filteredRecords.count { it.outcome == SignalOutcome.EXPIRED }
            )
        }
        val instPerf = if (isHistoryTab) {
            filteredRecords
                .groupBy { it.symbol }
                .map { (sym, list) ->
                    InstrumentSignalPerformance(
                        symbol = sym,
                        segment = list.first().segment,
                        totalSignals = list.size,
                        t1Hits = list.count { it.outcome == SignalOutcome.HIT_T1 },
                        t2Hits = list.count { it.outcome == SignalOutcome.HIT_T2 },
                        slHits = list.count { it.outcome == SignalOutcome.HIT_SL },
                        expiredCount = list.count { it.outcome == SignalOutcome.EXPIRED },
                        avgPnlPercent = if (list.isEmpty()) 0.0 else list.map { it.pnlPercent }.average()
                    )
                }
                .sortedWith(
                    compareByDescending<InstrumentSignalPerformance> { it.decidedCount > 0 }
                        .thenByDescending { it.accuracyPercent }
                        .thenByDescending { it.totalSignals }
                )
        } else {
            emptyList()
        }

        val selected = (active + saved).firstOrNull { it.signal.id == meta.selectedId }
        val selectedAi = selected?.let { meta.aiStates[it.signal.id] } ?: AiUiState.Idle
        val highAccCount = active.count { it.winProbabilityPercent >= 60 }
        val stockOptCount = active.count {
            matchesAssetCategory(it.signal.symbol, it.signal.segment, it.signal.instrumentType, it.signal.strategy, SignalAssetCategory.STOCK_OPTIONS)
        }
        val astroMatchCount = if (astroCfg.enabled || filters.tab == SignalsTab.ACTIVE || filters.tab == SignalsTab.QUANT_GROWTHVISTA) {
            active.count {
                AstroTradingEngine.evaluateFilterMatch(astroSnap, it.signal.direction, astroCfg.copy(enabled = true)).passes
            }
        } else {
            0
        }

        // Planetary & Lunar Event Calendar + Historical Volatility & Signal Performance Mapping (memoized)
        val today = LocalDate.now()
        val recordsKey = records.size to (records.firstOrNull()?.id ?: "")
        val existingBase = cachedAstroCalendarBase
        val astroBase = if (existingBase != null &&
            existingBase.today == today &&
            existingBase.displayedMonth == calPrefs.displayedMonth &&
            existingBase.recordsKey == recordsKey
        ) {
            existingBase
        } else {
            val perfMap = AstroEventCalendarEngine.buildPerformanceStats(records)
            val monthStart = calPrefs.displayedMonth.atDay(1).minusDays(7)
            val monthEnd = calPrefs.displayedMonth.atEndOfMonth().plusDays(7)
            val scanStart = if (monthStart.isBefore(today)) monthStart else today
            val horizonEnd = today.plusDays(95)
            val scanEnd = if (monthEnd.isAfter(horizonEnd)) monthEnd else horizonEnd
            val allAstroEvents = AstroEventCalendarEngine.scanEvents(scanStart, scanEnd, perfMap)
            val calendarCells = AstroEventCalendarEngine.buildMonthGrid(calPrefs.displayedMonth, today, allAstroEvents)
            val upcomingAll = allAstroEvents.filter { !it.date.isBefore(today) && !it.date.isAfter(today.plusDays(90)) }
            CachedAstroCalendarBase(
                today = today,
                displayedMonth = calPrefs.displayedMonth,
                recordsKey = recordsKey,
                allEvents = allAstroEvents,
                calendarCells = calendarCells,
                upcomingAll = upcomingAll,
                performanceStats = AstroEventCategory.entries.map { perfMap.getValue(it) }
            ).also { cachedAstroCalendarBase = it }
        }
        val selectedDateSnap = cachedSelectedDateSnap
            ?.takeIf { it.first == calPrefs.selectedDate }
            ?.second
            ?: AstroEventCalendarEngine.snapshotForDate(calPrefs.selectedDate).also {
                cachedSelectedDateSnap = calPrefs.selectedDate to it
            }
        val selectedDateEvs = astroBase.allEvents.filter { it.date == calPrefs.selectedDate }
        val upcomingFiltered = calPrefs.selectedCategory?.let { cat ->
            astroBase.upcomingAll.filter { it.category == cat }
        } ?: astroBase.upcomingAll
        val astroAlertsState = AstroAlertsUiState(
            today = today,
            displayedMonth = calPrefs.displayedMonth,
            selectedDate = calPrefs.selectedDate,
            selectedCategory = calPrefs.selectedCategory,
            calendarCells = astroBase.calendarCells,
            selectedDateSnapshot = selectedDateSnap,
            selectedDateEvents = selectedDateEvs,
            upcomingEvents = upcomingFiltered,
            nextImminentEvent = astroBase.upcomingAll.firstOrNull(),
            performanceStats = astroBase.performanceStats,
            mutedEventIds = calPrefs.mutedEventIds,
            upcomingCount = astroBase.upcomingAll.size
        )

        val volDashboardState = VolatilityDashboardUiState(
            selectedSymbol = analytics.selectedSymbol,
            selectedTimeframe = analytics.selectedTimeframe,
            availableSymbols = analytics.availableSymbols,
            snapshot = analytics.volatilitySnapshot,
            activeCalibration = analytics.calibrationConfig,
            isLoading = analytics.isLoading
        )
        val backtesterState = StrategyBacktesterUiState(
            selectedSymbol = analytics.selectedSymbol,
            selectedTimeframe = analytics.selectedTimeframe,
            availableSymbols = analytics.availableSymbols,
            snapshot = analytics.backtestSnapshot,
            isRunning = analytics.isLoading,
            autoTradeLogs = disciplineBundle.autoTradeLogs,
            autoTradeStatus = disciplineBundle.autoTradeStatus
        )

        SignalsUiState(
            filters = filters,
            historySubTab = historySubTab,
            astroFilterConfig = astroCfg,
            rsiFilterConfig = rsiCfg,
            rsiFilteredOutCount = rsiFilteredOutCount,
            items = filteredSignals,
            openJournalSignals = if (isHistoryTab) active else emptyList(),
            historyRecords = filteredRecords,
            instrumentPerformance = instPerf,
            accuracyStats = filteredAccuracy,
            activeCount = active.size,
            quantGrowthvistaCount = quantGrowthvistaItems.size,
            highAccuracyCount = highAccCount,
            stockOptionsCount = stockOptCount,
            astroMatchedCount = astroMatchCount,
            savedCount = saved.size,
            historyCount = records.size,
            astroSnapshot = astroSnap,
            astroAlerts = astroAlertsState,
            volatilityDashboard = volDashboardState,
            strategyBacktester = backtesterState,
            signalNotificationsEnabled = meta.signalNotificationsEnabled,
            notificationPreferences = meta.notificationPreferences,
            selectedItem = selected,
            selectedAiState = selectedAi,
            aiConnectionStatus = meta.aiStatus,
            isRefreshing = meta.refreshing,
            patternSetups = displayedPatternSetups,
            patternSetupsCount = displayedPatternSetups.size,
            selectedPatternFilter = setupsBundle.selectedFilter,
            patternFeedSkippedReason = setupsBundle.skippedReason,
            isScanningSetups = setupsBundle.isScanning,
            patternTracker = setupsBundle.tracker,
            quotesBySymbol = quotesMap,
            audioCueSettings = meta.audioCueSettings,
            audioEngineStatus = meta.audioEngineStatus,
            alertScanner = alertScannerState,
            amdPocTab = amdPocState,
            liqDeltaTab = liqDeltaState,
            whaleFootprintTab = whaleFootprintState,
            optionScalperTab = optionScalperState,
            strictMtfConfluence = disciplineBundle.strictMtfConfluence,
            mtfFilteredOutCount = mtfFilteredOutCount,
            mtfConfluenceByKey = mtfMap,
            quickRiskQtyByKey = quickQtyMap,
            riskPerTradePercent = riskPct,
            autoPaperTradeConfig = disciplineBundle.autoPaperTradeConfig,
            autoTradeStatus = disciplineBundle.autoTradeStatus,
            autoPlacedCount = disciplineBundle.autoPlacedCount,
            morningPlanState = disciplineBundle.morningPlanState,
            vrpFilterConfig = vrpCfg,
            vrpFilteredOutCount = vrpFilteredOutCount,
            vrpBadgeByKey = vrpBadgeMap,
            vrpScanner = disciplineBundle.vrpScanner.copy(
                targetBook = if (disciplineBundle.vrpScanner.rows.isEmpty()) disciplineBundle.activePaperBook
                else disciplineBundle.vrpScanner.targetBook
            ),
            breadthFilterConfig = breadthCfg,
            breadthFilteredOutCount = breadthFilteredOutCount,
            breadthBadgeByKey = breadthBadgeMap,
            cavemanFilterEnabled = cavemanEnabled,
            cavemanFilteredOutCount = cavemanFilteredOutCount,
            cavemanGateByKey = cavemanGateMap
        )
    }.conflate().flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SignalsUiState()
    )

    fun setTab(tab: SignalsTab) {
        _selectedTab.value = tab
        _filters.update { it.copy(tab = tab) }
        when (tab) {
            SignalsTab.VOLATILITY, SignalsTab.HISTORY ->
                viewModelScope.launch { computeAnalytics(forceHistoryFetch = false) }
            SignalsTab.SETUPS -> {
                syncTrackerThrottled()
                if (uiState.value.patternSetups.isEmpty()) scanPatternSetups()
            }
            SignalsTab.VWAP_PRO -> {
                if (_vwapProTab.value.rows.isEmpty()) scanVwapProSetups()
            }
            SignalsTab.TV_SUITE -> {
                if (_tvSuiteTab.value.items.isEmpty()) scanTvSuiteSetups()
            }
            SignalsTab.CPR_MOMENTUM -> {
                if (_cprTab.value.items.isEmpty()) scanCprMomentumSetups()
            }
            SignalsTab.MMC -> {
                if (_mmcTab.value.items.isEmpty()) scanMmcSetups()
            }
            SignalsTab.LIQ_DELTA_HTF -> {
                syncTrackerThrottled()
                if (uiState.value.liqDeltaTab.setups.isEmpty()) scanLiqDeltaSetups()
            }
            SignalsTab.WHALE_FOOTPRINT -> {
                syncTrackerThrottled()
                if (uiState.value.whaleFootprintTab.setups.isEmpty()) scanWhaleFootprintSetups()
            }
            SignalsTab.OPTION_SCALPER -> {
                syncTrackerThrottled()
                if (uiState.value.optionScalperTab.setups.isEmpty()) scanOptionScalperSetups()
            }
            SignalsTab.AMD_POC ->
                if (_amdPocItems.value.isEmpty()) scanAmdPocSetups(forceHistoryFetch = false)
            else -> Unit
        }
    }

    fun setPatternSetupsSubTab(subTab: PatternSetupsSubTab) {
        _patternSubTab.value = subTab
    }

    fun setLiqDeltaSubTab(subTab: PatternSetupsSubTab) {
        _liqDeltaSubTab.value = subTab
    }

    fun setLiqDeltaMarketFilter(market: LiquidityProfilerMarket) {
        _liqDeltaMarketFilter.value = market
    }

    fun toggleLiqDeltaHtfOnly() {
        _liqDeltaHtfOnly.update { !it }
    }

    fun setWhaleFootprintSubTab(subTab: PatternSetupsSubTab) {
        _whaleSubTab.value = subTab
    }

    fun setWhaleFootprintFilter(filter: WhaleFootprintFilter) {
        _whaleFilter.value = filter
    }

    fun setOptionScalperSubTab(subTab: PatternSetupsSubTab) {
        _optionScalperSubTab.value = subTab
    }

    fun setOptionScalperFilter(filter: OptionScalperFilter) {
        _optionScalperFilter.value = filter
    }

    fun updateAudioCueSettings(updated: AudioCueSettings) {
        viewModelScope.launch {
            prefsRepository.updateAudioCueSettings(updated)
        }
    }

    fun previewAudioCue(event: AudioCueEvent) {
        val current = uiState.value.audioCueSettings
        webAudioCueEngine.previewProfile(
            profile = current.profileFor(event),
            masterVolume = current.masterVolume
        )
    }

    fun resetAudioCueSettings() {
        viewModelScope.launch {
            prefsRepository.resetAudioCueSettings()
        }
    }

    fun setAmdMarketFilter(filter: AmdMarketFilter) {
        _amdPocPrefs.update { it.copy(marketFilter = filter) }
    }

    fun setAmdTimeframe(timeframe: Timeframe) {
        _amdPocPrefs.update { it.copy(timeframe = timeframe) }
        scanAmdPocSetups(forceHistoryFetch = true)
    }

    fun toggleAmdActionableOnly() {
        _amdPocPrefs.update { it.copy(actionableOnly = !it.actionableOnly) }
    }

    fun toggleAmdDeltaValidation() {
        val next = !_amdDeltaValidationEnabled.value
        _amdDeltaValidationEnabled.value = next
        viewModelScope.launch {
            prefsRepository.updateDeltaValidationAtPocRetest(next)
            scanAmdPocSetupsInternal(forceHistoryFetch = false)
        }
    }

    fun scanAmdPocSetups(forceHistoryFetch: Boolean = true) {
        if (_isScanningAmdPoc.value) return
        viewModelScope.launch {
            scanAmdPocSetupsInternal(forceHistoryFetch = forceHistoryFetch)
        }
    }

    private suspend fun scanAmdPocSetupsInternal(forceHistoryFetch: Boolean) {
        if (_isScanningAmdPoc.value) return
        _isScanningAmdPoc.value = true
        try {
            val tf = _amdPocPrefs.value.timeframe
            val deltaVetoEnabled = _amdDeltaValidationEnabled.value
            val allInstruments = signalRepository.instrumentsFlow.first()
            cachedInstruments = allInstruments
            val prioritySymbols = listOf(
                "NIFTY26NOVFUT", "BANKNIFTY26NOVFUT", "SENSEX26NOVFUT",
                "CRUDEOIL26NOVFUT", "GOLD26DECFUT", "SILVERM26DECFUT",
                "BTCUSDT-PERP", "ETHUSDT-PERP", "BTCUSDT", "ETHUSDT",
                "RELIANCE", "HDFCBANK", "TCS", "TATAMOTORS", "ICICIBANK", "INFY", "SBIN"
            )
            val priorityIndex = prioritySymbols.withIndex().associate { it.value to it.index }
            val nowMs = System.currentTimeMillis()
            val prevItemsByKey = _amdPocItems.value.associateBy { item ->
                "${item.analysis.symbol}_${item.timeframe.name}_${item.analysis.direction?.name ?: "NONE"}"
            }
            val eligible = allInstruments
                .filter { inst ->
                    MarketClock.isExchangeOpenForSignals(inst.segment, nowMs, inst.type) &&
                        AmdFrvpDeltaEngine.evaluateCompatibility(
                            symbol = inst.symbol,
                            segment = inst.segment,
                            instrumentType = inst.type,
                            availableInstruments = allInstruments
                        ).directChartingWorks
                }
                .sortedWith(
                    compareBy<com.example.domain.model.Instrument> {
                        priorityIndex[it.symbol.uppercase()] ?: Int.MAX_VALUE
                    }.thenBy { it.symbol }
                )
                .take(24)

            val prevArmedByKey = prevItemsByKey.mapValues { (_, item) -> item.armedAtMillis }
            val openSymbols = eligible.map { it.symbol.uppercase(Locale.US) }.toSet()
            val scanned = withContext(Dispatchers.Default) {
                val newlyScanned = eligible.mapNotNull { inst ->
                    if (forceHistoryFetch) {
                        runCatching { signalRepository.loadHistory(inst.symbol, tf, force = false) }
                    }
                    val fetched = signalRepository.getRecentCandles(inst.symbol, tf)
                    val isLiveIndian = inst.segment == MarketSegment.NSE ||
                        inst.segment == MarketSegment.BSE ||
                        inst.segment == MarketSegment.MCX
                    val candles = if (fetched.size >= 24 || isLiveIndian) {
                        fetched
                    } else {
                        FallbackCandleSynthesizer.synthesize(inst.symbol, tf, inst, count = 90)
                    }
                    if (candles.size < 24) return@mapNotNull null
                    val liveTrades = orderflowTapeRepository.tradesFor(inst.symbol).value
                    val analysis = AmdFrvpDeltaEngine.analyze(
                        symbol = inst.symbol,
                        segment = inst.segment,
                        instrumentType = inst.type,
                        candles = candles,
                        liveTrades = liveTrades,
                        availableInstruments = allInstruments,
                        rowCount = 28,
                        enableDeltaVeto = deltaVetoEnabled
                    )
                    if (analysis.stage == AmdSetupStage.NO_RANGE) {
                        null
                    } else {
                        val key = "${analysis.symbol}_${tf.name}_${analysis.direction?.name ?: "NONE"}"
                        AmdPocSignalScanItem(
                            analysis = analysis,
                            timeframe = tf,
                            armedAtMillis = prevArmedByKey[key] ?: nowMs
                        )
                    }
                }
                // Preserve only previously armed items whose original arm time was inside a valid session.
                val preservedClosed = _amdPocItems.value.filter { prev ->
                    prev.timeframe == tf &&
                        prev.analysis.symbol.uppercase(Locale.US) !in openSymbols &&
                        !MarketClock.isExchangeOpenForSignals(prev.analysis.segment, nowMs, prev.analysis.instrumentType) &&
                        MarketClock.isExchangeOpenForSignals(prev.analysis.segment, prev.armedAtMillis, prev.analysis.instrumentType)
                }
                (newlyScanned + preservedClosed).sortedWith(
                    compareBy<AmdPocSignalScanItem> { stageSortOrder(it.analysis.stage) }
                        .thenByDescending { it.analysis.convictionScore }
                        .thenBy { priorityIndex[it.analysis.symbol.uppercase()] ?: Int.MAX_VALUE }
                )
            }
            _amdPocItems.value = scanned
            if (eligible.isNotEmpty()) {
                _amdPocLastScannedLabel.value = "${MarketClock.formatIstShortTime(System.currentTimeMillis())} IST"
            }
        } finally {
            _isScanningAmdPoc.value = false
        }
    }

    private fun stageSortOrder(stage: AmdSetupStage): Int = when (stage) {
        AmdSetupStage.POC_RETEST_ENTRY -> 0
        AmdSetupStage.POC_RECLAIM -> 1
        AmdSetupStage.DISTRIBUTION -> 2
        AmdSetupStage.MANIPULATION_SWEEP -> 3
        AmdSetupStage.ACCUMULATION -> 4
        AmdSetupStage.INVALIDATED_DELTA_VETO -> 5
        AmdSetupStage.NO_RANGE -> 6
    }

    fun buildAmdFuturesOrderRoute(analysis: AmdPocAnalysis): InstrumentDetailRoute? {
        val dir = analysis.direction ?: return null
        val entry = analysis.entryPrice ?: return null
        val sl = analysis.stopLossPrice ?: return null
        val target = analysis.target2Price ?: analysis.target1Price ?: return null
        val scale = if (entry < 10.0) 4 else 2
        fun fmt(v: Double) = BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP).toPlainString()
        val execSymbol = analysis.compatibility.recommendedChartSymbol
            ?.takeIf { !analysis.compatibility.directChartingWorks }
            ?: analysis.symbol
        return InstrumentDetailRoute(
            symbol = execSymbol,
            prefillSide = if (dir == SignalDirection.LONG) OrderSide.BUY.name else OrderSide.SELL.name,
            prefillEntry = fmt(entry),
            prefillSl = fmt(sl),
            prefillTarget = fmt(target),
            prefillProduct = ProductType.INTRADAY.name,
            prefillValidity = ValidityType.DAY.name
        )
    }

    fun resolveAmdOptionOrderRoute(
        analysis: AmdPocAnalysis,
        strike: Int,
        optionType: String
    ): InstrumentDetailRoute {
        val allInsts = cachedInstruments
        val root = when {
            analysis.symbol.contains("BANKNIFTY", ignoreCase = true) -> "BANKNIFTY"
            analysis.symbol.contains("SENSEX", ignoreCase = true) -> "SENSEX"
            analysis.symbol.contains("NIFTY", ignoreCase = true) -> "NIFTY"
            analysis.symbol.contains("CRUDE", ignoreCase = true) -> "CRUDEOIL"
            analysis.symbol.contains("GOLD", ignoreCase = true) -> "GOLD"
            analysis.symbol.contains("BTC", ignoreCase = true) -> "BTC"
            analysis.symbol.contains("ETH", ignoreCase = true) -> "ETH"
            else -> analysis.symbol.removeSuffix("FUT")
        }
        val optMatch = allInsts.firstOrNull { inst ->
            inst.type == InstrumentType.OPTIONS &&
                inst.symbol.contains(root, ignoreCase = true) &&
                inst.optionType?.name.equals(optionType, ignoreCase = true) &&
                inst.strikePrice?.toInt() == strike
        } ?: allInsts.firstOrNull { inst ->
            inst.type == InstrumentType.OPTIONS &&
                inst.symbol.contains(root, ignoreCase = true) &&
                inst.optionType?.name.equals(optionType, ignoreCase = true)
        }
        if (optMatch != null) {
            return InstrumentDetailRoute(
                symbol = optMatch.symbol,
                prefillSide = OrderSide.BUY.name,
                prefillProduct = ProductType.INTRADAY.name,
                prefillValidity = ValidityType.DAY.name
            )
        }
        return buildAmdFuturesOrderRoute(analysis) ?: InstrumentDetailRoute(
            symbol = analysis.symbol,
            prefillSide = if (analysis.direction == SignalDirection.SHORT) OrderSide.SELL.name else OrderSide.BUY.name,
            prefillProduct = ProductType.INTRADAY.name,
            prefillValidity = ValidityType.DAY.name
        )
    }

    fun setPatternFilter(type: PatternType?) {
        _selectedPatternFilter.value = type
    }

    fun saveAlertRule(rule: AlertRule) {
        viewModelScope.launch {
            alertScannerService.saveRule(rule)
        }
    }

    fun toggleAlertRule(ruleId: String, enabled: Boolean) {
        viewModelScope.launch {
            alertScannerService.setRuleEnabled(ruleId, enabled)
        }
    }

    fun deleteAlertRule(ruleId: String) {
        viewModelScope.launch {
            alertScannerService.deleteRule(ruleId)
        }
    }

    fun clearAlertHistory() {
        viewModelScope.launch {
            alertScannerService.clearHistory()
        }
    }

    fun runAlertScannerNow() {
        if (_isScanningAlerts.value) return
        viewModelScope.launch {
            _isScanningAlerts.value = true
            try {
                withContext(Dispatchers.Default) {
                    alertScannerService.scanAllNow()
                }
            } finally {
                _isScanningAlerts.value = false
            }
        }
    }

    fun buildPrefilledOrderRoute(event: AlertEvent): InstrumentDetailRoute {
        val product = if (event.timeframe.isIntraday) ProductType.INTRADAY else ProductType.CARRY_FORWARD
        val validity = if (product == ProductType.CARRY_FORWARD) ValidityType.GTT else ValidityType.DAY
        return InstrumentDetailRoute(
            symbol = event.symbol,
            prefillSide = event.suggestedSide.name,
            prefillEntry = event.triggeredPrice.toPlainString(),
            prefillProduct = product.name,
            prefillValidity = validity.name,
            prefillStrategyTag = "ALERT_${event.ruleName.take(18)}"
        )
    }

    fun toggleStrictMtfConfluence(enabled: Boolean) {
        alertScannerService.updateStrictMtfConfluence(enabled)
        viewModelScope.launch {
            prefsRepository.updateStrictMtfConfluence(enabled)
            _messages.tryEmit(
                if (enabled) "Strict MTF Confluence ON (15m + 1H aligned only)"
                else "Strict MTF Confluence OFF"
            )
        }
    }

    fun toggleVrpSignalFilter(enabled: Boolean) {
        viewModelScope.launch {
            val cur = prefsRepository.getVrpSignalFilterConfig()
            prefsRepository.updateVrpSignalFilterConfig(cur.copy(enabled = enabled))
            _messages.tryEmit(
                if (enabled) "VRP/RV Filter ON (gap-heavy & unfavorable regimes gated)"
                else "VRP/RV Filter OFF"
            )
        }
    }

    fun toggleBreadthSignalFilter(enabled: Boolean) {
        viewModelScope.launch {
            val cur = prefsRepository.getBreadthFilterConfig()
            prefsRepository.updateBreadthFilterConfig(cur.copy(enabled = enabled))
            _messages.tryEmit(
                if (enabled) "Breadth/Driver Gate ON (narrow traps & BTC-only rallies gated)"
                else "Breadth/Driver Gate OFF"
            )
        }
    }

    fun toggleCavemanGateFilter(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.updateCavemanGateFilterEnabled(enabled)
            _messages.tryEmit(
                if (enabled) "Caveman Gate ON (showing setups passing ≥ 6/7 rules)"
                else "Caveman Gate OFF"
            )
        }
    }

    fun selectVrpMode(mode: VrpTradeMode) {
        _vrpScannerState.update { it.copy(tradeMode = mode) }
    }

    fun selectVrpSegment(segment: VrpSegmentFilter) {
        _vrpScannerState.update { it.copy(segmentFilter = segment) }
    }

    fun selectVrpRow(symbol: String) {
        _vrpScannerState.update { it.copy(selectedSymbol = symbol) }
    }

    fun selectVrpBook(book: PaperBook) {
        _vrpScannerState.update { it.copy(targetBook = book) }
        viewModelScope.launch {
            prefsRepository.updateActivePaperBook(book)
        }
    }

    fun runVrpScanner(forceLiveChains: Boolean = false) {
        if (_vrpScannerState.value.isScanning) return
        viewModelScope.launch {
            val tf = _analyticsPrefs.value.timeframe
            val cfg = prefsRepository.getVrpSignalFilterConfig()
            _vrpScannerState.update { it.copy(isScanning = true, timeframe = tf) }
            try {
                val universe = withContext(Dispatchers.Default) {
                    val all = cachedInstruments.ifEmpty { throttledInstrumentsFlow.value }
                    val bySeg = all.groupBy { it.segment }
                    val picks = mutableListOf<Instrument>()
                    picks += bySeg[MarketSegment.NSE].orEmpty().take(8)
                    picks += bySeg[MarketSegment.BSE].orEmpty().take(2)
                    picks += bySeg[MarketSegment.MCX].orEmpty().take(4)
                    picks += bySeg[MarketSegment.CRYPTO].orEmpty().take(5)
                    picks += bySeg[MarketSegment.FOREX].orEmpty().take(4)
                    if (picks.isEmpty()) all.take(18) else picks.distinctBy { it.symbol.uppercase(java.util.Locale.US) }
                }

                // Fetch live option-chain ATM IV for top Indian F&O candidates safely
                var liveIvHits = 0
                val chainsBySymbol = HashMap<String, com.example.domain.engine.OptionChainSnapshot>()
                val chainTargets = if (forceLiveChains) {
                    universe.filter { it.segment.isIndianExchange && OptionChainEligibility.hasOptionChain(it) }.take(6)
                } else {
                    emptyList()
                }
                for (inst in chainTargets) {
                    val chain = kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                        marketDataRepository.fetchLiveOptionChain(
                            underlying = inst.symbol,
                            strikeWindow = 6
                        ).getOrNull()
                    }
                    if (chain != null) {
                        chainsBySymbol[inst.symbol.uppercase(java.util.Locale.US)] = chain
                        chain.atmIvPercent?.takeIf { it.isFinite() && it > 0.5 }?.let { iv ->
                            cachedLiveIvBySymbol[inst.symbol.uppercase(java.util.Locale.US)] = iv
                            liveIvHits++
                        }
                    }
                }

                val rows = withContext(Dispatchers.Default) {
                    universe.map { inst ->
                        val rawCandles = signalRepository.getRecentCandles(inst.symbol, tf)
                        val isLiveIndian = inst.segment == MarketSegment.NSE ||
                            inst.segment == MarketSegment.BSE ||
                            inst.segment == MarketSegment.MCX
                        val candles = if (rawCandles.size >= 24 || isLiveIndian) rawCandles
                        else FallbackCandleSynthesizer.synthesize(inst.symbol, tf, inst, count = 64)
                        val chain = chainsBySymbol[inst.symbol.uppercase(java.util.Locale.US)]
                        VrpVolatilityEngine.evaluateSymbolForScanner(
                            symbol = inst.symbol,
                            segment = inst.segment,
                            timeframe = tf,
                            candles = candles,
                            optionChain = chain,
                            config = cfg,
                            lotSize = inst.lotSize
                        )
                    }.sortedWith(
                        compareByDescending<VrpScanRow> { it.hasLiveIv }
                            .thenByDescending { kotlin.math.abs(it.confidenceAdjustment) }
                            .thenByDescending { it.vol.rvAccelRatio }
                    )
                }

                _vrpScannerState.update { cur ->
                    cur.copy(
                        rows = rows,
                        selectedSymbol = cur.selectedSymbol?.takeIf { s -> rows.any { it.symbol == s } }
                            ?: rows.firstOrNull()?.symbol,
                        isScanning = false,
                        liveIvCount = rows.count { it.hasLiveIv },
                        lastScannedLabel = "${MarketClock.formatIstShortTime(System.currentTimeMillis())} IST"
                    )
                }
                if (forceLiveChains) {
                    _messages.tryEmit("VRP Scan ready: ${rows.size} assets ($liveIvHits live option IV)")
                }
            } catch (t: Throwable) {
                _vrpScannerState.update { it.copy(isScanning = false) }
                _messages.tryEmit("VRP Scan failed: ${t.message ?: "unexpected error"}")
            }
        }
    }

    fun executeVrpScannerOrder(row: VrpScanRow, book: PaperBook) {
        viewModelScope.launch {
            val side = if (row.trendDirection == "BEARISH") OrderSide.SELL else OrderSide.BUY
            val product = if (row.isHighGapWarning) ProductType.INTRADAY else ProductType.CARRY_FORWARD
            val req = OrderPlacementRequest(
                symbol = row.symbol,
                side = side,
                orderType = OrderType.MARKET,
                productType = product,
                quantity = row.lotSize.coerceAtLeast(1),
                validityType = if (product == ProductType.CARRY_FORWARD) ValidityType.GTT else ValidityType.DAY,
                strategyTag = "VRP_${row.regimeTag.name}",
                bookId = book.id
            )
            val result = tradingRepository.placeOrder(req)
            result.fold(
                onSuccess = {
                    _messages.tryEmit("Placed ${side.name} ${row.symbol} (${book.label} book)")
                },
                onFailure = { err ->
                    _messages.tryEmit("Order rejected: ${err.message ?: "check margin/session"}")
                }
            )
        }
    }

    fun updateAutoPaperTradeConfig(config: AutoPaperTradeConfig) {
        viewModelScope.launch {
            prefsRepository.updateAutoPaperTradeConfig(config)
            _messages.tryEmit(
                if (config.enabled) "Auto Paper-Trade ON (min ${config.minConfidenceScore}% conf)"
                else "Auto Paper-Trade OFF"
            )
        }
    }

    fun generateMorningTradePlan() {
        morningPlanJob?.cancel()
        morningPlanJob = viewModelScope.launch {
            val snapshotState = uiState.value
            val positions = runCatching { tradingRepository.positions.first() }.getOrDefault(emptyList())
            val account = runCatching { tradingRepository.accountState.first() }.getOrDefault(
                AccountState(BigDecimal("1000000"), BigDecimal("1000000"), BigDecimal.ZERO)
            )
            val instruments = snapshotState.quotesBySymbol.values.toList()
            val signals = snapshotState.items.map { it.signal }
            aiMarketRepository.streamMorningTradePlan(
                account = account,
                positions = positions,
                instruments = instruments,
                activeSignals = signals
            ).collect { st ->
                _morningPlanState.value = st
            }
        }
    }

    fun clearMorningTradePlan() {
        morningPlanJob?.cancel()
        _morningPlanState.value = AiUiState.Idle
    }

    fun quickRiskOrder(item: SignalUiItem) {
        val sig = item.signal
        viewModelScope.launch {
            val inst = signalRepository.getInstrumentSnapshot(sig.symbol)
                ?: run {
                    _messages.tryEmit("Instrument ${sig.symbol} not available for quick order")
                    return@launch
                }
            val account = tradingRepository.accountState.first()
            val guardrail = prefsRepository.getRiskGuardrailConfig()
            val capital = if (sig.segment.isUsdDenominated) {
                account.cryptoVirtualCapital.toDouble()
            } else {
                account.virtualCapital.toDouble()
            }
            val qty = AdvancedIndicators.positionSizeForRisk(
                capital = capital,
                riskPercent = guardrail.riskPerTradePercent,
                entry = sig.entryPrice.toDouble(),
                stopLoss = sig.stopLoss.toDouble(),
                lotSize = inst.lotSize
            )
            if (qty <= 0) {
                _messages.tryEmit("1 lot SL risk exceeds ${guardrail.riskPerTradePercent}% budget — open Ticket to review")
                return@launch
            }
            val side = if (sig.direction == SignalDirection.LONG) OrderSide.BUY else OrderSide.SELL
            val product = if (sig.strategy.prefersCarryForward && inst.supportsCarryForward) {
                ProductType.CARRY_FORWARD
            } else {
                ProductType.INTRADAY
            }
            val res = tradingRepository.placeOrder(
                OrderPlacementRequest(
                    symbol = inst.symbol,
                    side = side,
                    orderType = OrderType.MARKET,
                    productType = product,
                    quantity = qty,
                    slEnabled = true,
                    slMode = RiskInputMode.PRICE,
                    slValue = sig.stopLoss,
                    targetEnabled = true,
                    targetMode = RiskInputMode.PRICE,
                    targetValue = sig.target1,
                    validityType = ValidityType.DAY,
                    strategyTag = sig.strategy.shortLabel
                )
            )
            res.onSuccess {
                signalRepository.acceptSignal(sig.id)
                _messages.tryEmit("1-Tap ${side.name} $qty ${inst.symbol} placed (#${sig.strategy.shortLabel})")
            }.onFailure { err ->
                _messages.tryEmit(err.message ?: "1-Tap order failed")
            }
        }
    }

    fun quickRiskOrder(setup: PatternSignal) {
        viewModelScope.launch {
            val inst = signalRepository.getInstrumentSnapshot(setup.symbol)
                ?: run {
                    _messages.tryEmit("Instrument ${setup.symbol} not available for quick order")
                    return@launch
                }
            val account = tradingRepository.accountState.first()
            val guardrail = prefsRepository.getRiskGuardrailConfig()
            val capital = if (setup.segment.isUsdDenominated) {
                account.cryptoVirtualCapital.toDouble()
            } else {
                account.virtualCapital.toDouble()
            }
            val qty = AdvancedIndicators.positionSizeForRisk(
                capital = capital,
                riskPercent = guardrail.riskPerTradePercent,
                entry = setup.entryPrice,
                stopLoss = setup.stopLoss,
                lotSize = inst.lotSize
            )
            if (qty <= 0) {
                _messages.tryEmit("1 lot SL risk exceeds ${guardrail.riskPerTradePercent}% budget — open Ticket to review")
                return@launch
            }
            val scale = if (setup.entryPrice < 10.0) 4 else 2
            val side = if (setup.side == TradeSide.LONG) OrderSide.BUY else OrderSide.SELL
            val product = if (setup.timeframe.durationMillis >= Timeframe.H1.durationMillis && inst.supportsCarryForward) {
                ProductType.CARRY_FORWARD
            } else {
                ProductType.INTRADAY
            }
            val res = tradingRepository.placeOrder(
                OrderPlacementRequest(
                    symbol = inst.symbol,
                    side = side,
                    orderType = OrderType.MARKET,
                    productType = product,
                    quantity = qty,
                    slEnabled = true,
                    slMode = RiskInputMode.PRICE,
                    slValue = BigDecimal.valueOf(setup.stopLoss).setScale(scale, RoundingMode.HALF_UP),
                    targetEnabled = true,
                    targetMode = RiskInputMode.PRICE,
                    targetValue = BigDecimal.valueOf(setup.target1).setScale(scale, RoundingMode.HALF_UP),
                    validityType = ValidityType.DAY,
                    strategyTag = setup.patternType.shortLabel
                )
            )
            res.onSuccess {
                _messages.tryEmit("1-Tap ${side.name} $qty ${inst.symbol} placed (#${setup.patternType.shortLabel})")
            }.onFailure { err ->
                _messages.tryEmit(err.message ?: "1-Tap order failed")
            }
        }
    }

    fun scanPatternSetups() {
        if (_isScanningSetups.value) return
        viewModelScope.launch {
            _isScanningSetups.value = true
            try {
                val nowMs = System.currentTimeMillis()
                val allInstruments = signalRepository.instrumentsFlow.first()
                val openTargets = allInstruments
                    .filter { MarketClock.isExchangeOpenForSignals(it.segment, nowMs, it.type) }
                    .take(30)
                val scanTimeframes = listOf(
                    Timeframe.M5,
                    Timeframe.M15,
                    Timeframe.M30,
                    Timeframe.H1,
                    Timeframe.D1
                )
                withContext(Dispatchers.Default) {
                    for (inst in openTargets) {
                        for (tf in scanTimeframes) {
                            if (signalRepository.getRecentCandles(inst.symbol, tf).size < 20) {
                                runCatching { signalRepository.loadHistory(inst.symbol, tf, force = false) }
                            }
                            runCatching {
                                patternSignalService.evaluateClosedHistory(
                                    symbol = inst.symbol,
                                    segment = inst.segment,
                                    timeframe = tf,
                                    nowMillis = nowMs,
                                    instrumentType = inst.type
                                )
                            }
                        }
                    }
                    runCatching { scheduledScanRunner.syncLiveTrackerNow(System.currentTimeMillis()) }
                }
            } finally {
                _isScanningSetups.value = false
            }
        }
    }

    fun scanLiqDeltaSetups() {
        if (_isScanningLiqDelta.value) return
        viewModelScope.launch {
            _isScanningLiqDelta.value = true
            try {
                val nowMs = System.currentTimeMillis()
                val allInstruments = signalRepository.instrumentsFlow.first()
                cachedInstruments = allInstruments
                val prioritySymbols = listOf(
                    "NIFTY", "NIFTY 50", "BANKNIFTY", "SENSEX", "FINNIFTY",
                    "GOLD", "GOLDM", "SILVER", "SILVERM", "CRUDEOIL", "NATURALGAS", "COPPER",
                    "BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT",
                    "EURUSD", "GBPUSD", "USDJPY", "USDINR",
                    "RELIANCE", "HDFCBANK", "TCS", "ICICIBANK", "INFY", "SBIN", "TATAMOTORS"
                )
                val priorityIdx = prioritySymbols.withIndex().associate { it.value to it.index }
                val openTargets = allInstruments
                    .filter { MarketClock.isExchangeOpenForSignals(it.segment, nowMs, it.type) }
                    .sortedWith(
                        compareBy<Instrument> { priorityIdx[it.symbol.uppercase(java.util.Locale.US)] ?: Int.MAX_VALUE }
                            .thenBy { it.symbol }
                    )
                    .take(32)
                val scanTimeframes = listOf(
                    Timeframe.M5,
                    Timeframe.M15,
                    Timeframe.M30,
                    Timeframe.H1,
                    Timeframe.H4,
                    Timeframe.D1
                )
                withContext(Dispatchers.Default) {
                    for (inst in openTargets) {
                        for (tf in scanTimeframes) {
                            if (signalRepository.getRecentCandles(inst.symbol, tf).size < 30) {
                                runCatching { signalRepository.loadHistory(inst.symbol, tf, force = false) }
                            }
                            runCatching {
                                patternSignalService.evaluateClosedHistory(
                                    symbol = inst.symbol,
                                    segment = inst.segment,
                                    timeframe = tf,
                                    nowMillis = nowMs,
                                    instrumentType = inst.type
                                )
                            }
                        }
                    }
                    runCatching { scheduledScanRunner.syncLiveTrackerNow(System.currentTimeMillis()) }
                }
                if (openTargets.isNotEmpty()) {
                    _liqDeltaLastScannedLabel.value = "${MarketClock.formatIstShortTime(System.currentTimeMillis())} IST"
                }
            } finally {
                _isScanningLiqDelta.value = false
            }
        }
    }

    fun scanWhaleFootprintSetups() {
        if (_isScanningWhale.value) return
        viewModelScope.launch {
            _isScanningWhale.value = true
            try {
                val nowMs = System.currentTimeMillis()
                val allInstruments = signalRepository.instrumentsFlow.first()
                cachedInstruments = allInstruments
                val prioritySymbols = listOf(
                    "NIFTY", "NIFTY 50", "BANKNIFTY", "SENSEX", "FINNIFTY",
                    "GOLD", "GOLDM", "SILVER", "SILVERM", "CRUDEOIL", "NATURALGAS", "COPPER",
                    "BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT",
                    "EURUSD", "GBPUSD", "USDJPY", "USDINR",
                    "RELIANCE", "HDFCBANK", "TCS", "ICICIBANK", "INFY", "SBIN", "TATAMOTORS"
                )
                val priorityIdx = prioritySymbols.withIndex().associate { it.value to it.index }
                val openTargets = allInstruments
                    .filter { MarketClock.isExchangeOpenForSignals(it.segment, nowMs, it.type) }
                    .sortedWith(
                        compareBy<Instrument> { priorityIdx[it.symbol.uppercase(java.util.Locale.US)] ?: Int.MAX_VALUE }
                            .thenBy { it.symbol }
                    )
                    .take(32)
                val scanTimeframes = listOf(
                    Timeframe.M5,
                    Timeframe.M15,
                    Timeframe.M30,
                    Timeframe.H1,
                    Timeframe.H4,
                    Timeframe.D1
                )
                withContext(Dispatchers.Default) {
                    for (inst in openTargets) {
                        for (tf in scanTimeframes) {
                            if (signalRepository.getRecentCandles(inst.symbol, tf).size < 30) {
                                runCatching { signalRepository.loadHistory(inst.symbol, tf, force = false) }
                            }
                            runCatching {
                                patternSignalService.evaluateClosedHistory(
                                    symbol = inst.symbol,
                                    segment = inst.segment,
                                    timeframe = tf,
                                    nowMillis = nowMs,
                                    instrumentType = inst.type
                                )
                            }
                        }
                    }
                    runCatching { scheduledScanRunner.syncLiveTrackerNow(System.currentTimeMillis()) }
                }
                if (openTargets.isNotEmpty()) {
                    _whaleLastScannedLabel.value = "${MarketClock.formatIstShortTime(System.currentTimeMillis())} IST"
                }
            } finally {
                _isScanningWhale.value = false
            }
        }
    }

    fun scanOptionScalperSetups() {
        if (_isScanningOptionScalper.value) return
        viewModelScope.launch {
            _isScanningOptionScalper.value = true
            try {
                val nowMs = System.currentTimeMillis()
                val allInstruments = signalRepository.instrumentsFlow.first()
                cachedInstruments = allInstruments
                val prioritySymbols = listOf(
                    "NIFTY", "NIFTY 50", "BANKNIFTY", "SENSEX", "FINNIFTY", "MIDCPNIFTY",
                    "GOLD", "GOLDM", "CRUDEOIL", "SILVER", "SILVERM",
                    "RELIANCE", "HDFCBANK", "ICICIBANK", "SBIN", "TCS", "INFY", "TATAMOTORS",
                    "BTCUSDT", "ETHUSDT", "EURUSD", "USDINR"
                )
                val priorityIdx = prioritySymbols.withIndex().associate { it.value to it.index }
                val openTargets = allInstruments
                    .filter { MarketClock.isExchangeOpenForSignals(it.segment, nowMs, it.type) }
                    .sortedWith(
                        compareBy<Instrument> { priorityIdx[it.symbol.uppercase(java.util.Locale.US)] ?: Int.MAX_VALUE }
                            .thenBy { it.symbol }
                    )
                    .take(28)
                val scanTimeframes = listOf(
                    Timeframe.M3,
                    Timeframe.M1,
                    Timeframe.M5
                )
                withContext(Dispatchers.Default) {
                    for (inst in openTargets) {
                        for (tf in scanTimeframes) {
                            if (signalRepository.getRecentCandles(inst.symbol, tf).size < 28) {
                                runCatching { signalRepository.loadHistory(inst.symbol, tf, force = false) }
                            }
                            runCatching {
                                patternSignalService.evaluateClosedHistory(
                                    symbol = inst.symbol,
                                    segment = inst.segment,
                                    timeframe = tf,
                                    nowMillis = nowMs,
                                    instrumentType = inst.type
                                )
                            }
                        }
                    }
                    runCatching { scheduledScanRunner.syncLiveTrackerNow(System.currentTimeMillis()) }
                }
                if (openTargets.isNotEmpty()) {
                    _optionScalperLastScannedLabel.value = "${MarketClock.formatIstShortTime(System.currentTimeMillis())} IST"
                }
            } finally {
                _isScanningOptionScalper.value = false
            }
        }
    }

    fun setHistorySubTab(subTab: HistorySubTab) {
        _historySubTab.value = subTab
        if (subTab == HistorySubTab.BACKTESTER) {
            viewModelScope.launch { computeAnalytics(forceHistoryFetch = false) }
        }
    }

    fun selectAnalyticsSymbol(symbol: String) {
        _analyticsPrefs.update { it.copy(symbol = symbol) }
        viewModelScope.launch { computeAnalytics(forceHistoryFetch = true) }
    }

    fun selectAnalyticsTimeframe(timeframe: Timeframe) {
        _analyticsPrefs.update { it.copy(timeframe = timeframe) }
        viewModelScope.launch { computeAnalytics(forceHistoryFetch = true) }
    }

    fun refreshVolatilityAndBacktest(forceHistoryFetch: Boolean = true) {
        viewModelScope.launch { computeAnalytics(forceHistoryFetch = forceHistoryFetch) }
    }

    fun updateCalibrationConfig(config: StrategyCalibrationConfig) {
        signalRepository.updateCalibrationConfig(config)
        viewModelScope.launch { computeAnalytics(forceHistoryFetch = false) }
    }

    fun updateBacktestLookbackDays(days: Int) {
        val cur = signalRepository.calibrationConfig.value
        val next = cur.copy(oteFibConfig = cur.oteFibConfig.copy(lookbackDays = days.coerceIn(1, 30)).sanitized())
        updateCalibrationConfig(next)
    }

    fun applyAutoCalibrationFromVolatility() {
        val cur = signalRepository.calibrationConfig.value
        val recommended = _analyticsSnapshots.value.volatility.recommendedCalibration.copy(
            oteFibConfig = cur.oteFibConfig
        )
        signalRepository.updateCalibrationConfig(recommended)
        viewModelScope.launch { computeAnalytics(forceHistoryFetch = false) }
    }

    fun applyCalibrationAndRescanSignals() {
        refreshSignals()
        _selectedTab.value = SignalsTab.ACTIVE
        _filters.update { it.copy(tab = SignalsTab.ACTIVE) }
    }

    fun openBacktesterFromVolatility() {
        _historySubTab.value = HistorySubTab.BACKTESTER
        _selectedTab.value = SignalsTab.HISTORY
        _filters.update { it.copy(tab = SignalsTab.HISTORY) }
        viewModelScope.launch { computeAnalytics(forceHistoryFetch = false) }
    }

    fun openVolatilityFromBacktester() {
        _selectedTab.value = SignalsTab.VOLATILITY
        _filters.update { it.copy(tab = SignalsTab.VOLATILITY) }
        viewModelScope.launch { computeAnalytics(forceHistoryFetch = false) }
    }

    private suspend fun computeAnalytics(forceHistoryFetch: Boolean) {
        if (!isComputingAnalytics.compareAndSet(false, true)) return
        try {
            val prefs = _analyticsPrefs.value
            val symbol = prefs.symbol
            val tf = prefs.timeframe
            val calibration = signalRepository.calibrationConfig.value
            if (forceHistoryFetch) {
                _analyticsSnapshots.update { it.copy(isLoading = true) }
                runCatching { signalRepository.loadHistory(symbol, tf, force = false) }
            }
            val inst = signalRepository.getInstrumentSnapshot(symbol)
            val candles = signalRepository.getRecentCandles(symbol, tf)
            val instType = inst?.type ?: InstrumentType.STOCK
            val lookbackDays = calibration.oteFibConfig.lookbackDays.coerceIn(1, 30)
            val barsPerDay = when (tf) {
                Timeframe.M1 -> 375
                Timeframe.M3 -> 125
                Timeframe.M5 -> 75
                Timeframe.M15 -> 25
                Timeframe.M30 -> 13
                Timeframe.H1 -> 7
                Timeframe.H4 -> 3
                else -> 2
            }
            val targetBars = (barsPerDay * lookbackDays).coerceIn(90, 900)

            val (volSnap, btSnap) = withContext(Dispatchers.Default) {
                val seg = inst?.segment ?: MarketSegment.NSE
                val vrpCfg = prefsRepository.getVrpSignalFilterConfig()
                val vol = VolatilityDashboardEngine.compute(symbol, tf, candles, segment = seg)
                val backtestCandles = ensureMultiDayHistory(
                    base = candles,
                    symbol = symbol,
                    timeframe = tf,
                    instrument = inst,
                    targetBars = targetBars
                )
                val bt = StrategyBacktesterEngine.run(
                    symbol = symbol,
                    timeframe = tf,
                    candles = backtestCandles,
                    instrumentType = instType,
                    calibration = calibration,
                    segment = seg,
                    vrpConfig = vrpCfg
                )
                vol to bt
            }
            _analyticsSnapshots.value = AnalyticsSnapshots(
                volatility = volSnap,
                backtest = btSnap,
                isLoading = false
            )
        } finally {
            isComputingAnalytics.set(false)
        }
    }

    private fun ensureMultiDayHistory(
        base: List<com.example.domain.signal.Candle>,
        symbol: String,
        timeframe: Timeframe,
        instrument: Instrument?,
        targetBars: Int
    ): List<com.example.domain.signal.Candle> {
        if (base.size >= targetBars) return base.takeLast(targetBars)
        val isLiveIndian = instrument?.segment == MarketSegment.NSE ||
            instrument?.segment == MarketSegment.BSE ||
            instrument?.segment == MarketSegment.MCX
        if (isLiveIndian) return base
        if (base.isEmpty()) {
            return FallbackCandleSynthesizer.synthesize(symbol, timeframe, instrument, count = targetBars)
        }
        val needed = targetBars - base.size
        val stepMillis = timeframe.durationMillis.coerceAtLeast(60_000L)
        val firstBar = base.first()
        val syntheticHead = FallbackCandleSynthesizer.synthesize(
            symbol = symbol,
            timeframe = timeframe,
            instrument = instrument?.copy(
                ltp = BigDecimal.valueOf(firstBar.open),
                previousClose = BigDecimal.valueOf(firstBar.open * 0.992)
            ) ?: Instrument(
                symbol = symbol,
                displayName = symbol,
                segment = MarketSegment.NSE,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = BigDecimal.valueOf(firstBar.open),
                previousClose = BigDecimal.valueOf(firstBar.open * 0.992),
                dayHigh = BigDecimal.valueOf(firstBar.high),
                dayLow = BigDecimal.valueOf(firstBar.low),
                volume = firstBar.volume.toLong().coerceAtLeast(1L)
            ),
            count = needed + 1
        ).dropLast(1)
        val alignedHead = syntheticHead.mapIndexed { idx, bar ->
            val ts = firstBar.timestamp.toEpochMilli() - (needed - idx).toLong() * stepMillis
            bar.copy(timestamp = java.time.Instant.ofEpochMilli(ts))
        }
        return alignedHead + base
    }
    fun setAssetCategory(category: SignalAssetCategory) = _filters.update { it.copy(assetCategory = category) }
    fun setMinWinProbFilter(filter: MinWinProbFilter) = _filters.update { it.copy(minWinProb = filter) }
    fun setStrategyFilter(strategy: SignalStrategy?) = _filters.update {
        it.copy(strategy = if (it.strategy == strategy) null else strategy)
    }
    fun setDirectionFilter(direction: SignalDirection?) = _filters.update {
        it.copy(direction = if (it.direction == direction) null else direction)
    }
    fun setSegmentFilter(segment: MarketSegment?) = _filters.update {
        it.copy(segment = if (it.segment == segment) null else segment)
    }
    fun setConfidenceFilter(confidence: SignalConfidence?) = _filters.update {
        it.copy(confidence = if (it.confidence == confidence) null else confidence)
    }

    fun toggleAstroFilterEnabled(enabled: Boolean) {
        val next = signalRepository.astroFilterConfig.value.copy(enabled = enabled)
        signalRepository.updateAstroFilterConfig(next)
    }

    fun toggleRsiScannerFilter(enabled: Boolean) {
        val current = uiState.value.rsiFilterConfig
        updateRsiScannerConfig(current.copy(enabled = enabled))
    }

    fun toggleRsiBypassAll(bypassAll: Boolean) {
        val current = uiState.value.rsiFilterConfig
        updateRsiScannerConfig(current.copy(bypassAll = bypassAll))
    }

    fun setRsiScannerBand(oversold: Double, overbought: Double) {
        val current = uiState.value.rsiFilterConfig
        updateRsiScannerConfig(
            current.copy(
                enabled = true,
                oversoldThreshold = oversold,
                overboughtThreshold = overbought
            )
        )
    }

    fun updateRsiScannerConfig(updated: RsiScannerFilterConfig) {
        val previous = uiState.value.rsiFilterConfig
        val next = updated.sanitized()
        signalRepository.updateRsiFilterConfig(next)
        alertScannerService.updateRsiFilterConfig(next)
        viewModelScope.launch {
            prefsRepository.updateRsiScannerFilter(next)
            val relaxed = !next.enabled ||
                next.bypassAll && !previous.bypassAll ||
                next.period != previous.period ||
                next.oversoldThreshold < previous.oversoldThreshold ||
                next.overboughtThreshold > previous.overboughtThreshold ||
                (next.bypassHighConfidence && !previous.bypassHighConfidence) ||
                (next.bypassMeanReversionStrategies && !previous.bypassMeanReversionStrategies) ||
                (next.bypassSymbols - previous.bypassSymbols).isNotEmpty()
            if (relaxed) {
                refreshSignals()
            }
        }
    }

    fun setAstroLunarFilter(lunar: LunarCycleFilter) {
        val cur = signalRepository.astroFilterConfig.value
        signalRepository.updateAstroFilterConfig(cur.copy(enabled = true, lunarCycleFilter = lunar))
    }

    fun setAstroPlanetaryFilter(planetary: PlanetaryAspectFilter) {
        val cur = signalRepository.astroFilterConfig.value
        signalRepository.updateAstroFilterConfig(cur.copy(enabled = true, planetaryFilter = planetary))
    }

    fun toggleAstroAlignDirection() {
        val cur = signalRepository.astroFilterConfig.value
        signalRepository.updateAstroFilterConfig(cur.copy(enabled = true, alignSignalDirectionWithAstro = !cur.alignSignalDirectionWithAstro))
    }

    fun toggleAstroAvoidMercuryRx() {
        val cur = signalRepository.astroFilterConfig.value
        signalRepository.updateAstroFilterConfig(cur.copy(enabled = true, avoidMercuryRetrograde = !cur.avoidMercuryRetrograde))
    }

    fun setAstroMinTurningScore(score: Int) {
        val cur = signalRepository.astroFilterConfig.value
        signalRepository.updateAstroFilterConfig(cur.copy(enabled = true, minTurningPointScore = score))
    }

    fun applyAstroFiltersAndRescan() {
        val cur = signalRepository.astroFilterConfig.value
        if (!cur.enabled) {
            signalRepository.updateAstroFilterConfig(cur.copy(enabled = true))
        }
        refreshSignals()
    }

    fun previousAstroMonth() {
        _astroCalendarPrefs.update { cur ->
            val prev = cur.displayedMonth.minusMonths(1)
            cur.copy(displayedMonth = prev, selectedDate = prev.atDay(1))
        }
    }

    fun nextAstroMonth() {
        _astroCalendarPrefs.update { cur ->
            val next = cur.displayedMonth.plusMonths(1)
            cur.copy(displayedMonth = next, selectedDate = next.atDay(1))
        }
    }

    fun jumpAstroToday() {
        val today = LocalDate.now()
        _astroCalendarPrefs.update { cur ->
            cur.copy(displayedMonth = YearMonth.from(today), selectedDate = today)
        }
    }

    fun selectAstroDate(date: LocalDate) {
        _astroCalendarPrefs.update { cur ->
            cur.copy(displayedMonth = YearMonth.from(date), selectedDate = date)
        }
    }

    fun selectAstroEventCategory(category: AstroEventCategory?) {
        _astroCalendarPrefs.update { cur ->
            cur.copy(selectedCategory = if (cur.selectedCategory == category) null else category)
        }
    }

    fun toggleAstroEventAlert(eventId: String) {
        _astroCalendarPrefs.update { cur ->
            val nextMuted = if (eventId in cur.mutedEventIds) {
                cur.mutedEventIds - eventId
            } else {
                cur.mutedEventIds + eventId
            }
            cur.copy(mutedEventIds = nextMuted)
        }
    }

    fun applyAstroEventFilterToSignals(event: AstroCalendarEvent) {
        val cur = signalRepository.astroFilterConfig.value
        signalRepository.updateAstroFilterConfig(
            cur.copy(
                enabled = true,
                lunarCycleFilter = event.recommendedLunarFilter,
                planetaryFilter = event.recommendedPlanetaryFilter,
                avoidMercuryRetrograde = event.avoidMercuryRxRecommended
            )
        )
        _selectedTab.value = SignalsTab.ACTIVE
        _filters.update { it.copy(tab = SignalsTab.ACTIVE) }
        refreshSignals()
    }

    fun togglePinnedTab(tab: SignalsTab) {
        viewModelScope.launch {
            val current = pinnedTabKeys.value
            val key = tab.name
            val next = if (key in current) {
                if (current.size <= 1) current else current - key
            } else {
                current + key
            }
            prefsRepository.updatePinnedSignalsTabs(next)
        }
    }

    fun resetPinnedTabs() {
        viewModelScope.launch {
            prefsRepository.updatePinnedSignalsTabs(TradingPreferencesRepository.DEFAULT_PINNED_SIGNALS_TABS)
        }
    }

    fun toggleSignalNotifications(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.updateSignalNotificationsEnabled(enabled)
        }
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

    fun clearSignalHistory() {
        viewModelScope.launch {
            signalRepository.clearSignalHistory()
        }
    }

    fun selectSignal(item: SignalUiItem?) {
        _selectedId.value = item?.signal?.id
    }

    fun switchAiModel(modelName: String) {
        aiMarketRepository.switchActiveModel(modelName)
    }

    fun analyzeSignalWithAi(signal: TradeSignal) {
        viewModelScope.launch {
            _aiStates.update { it + (signal.id to AiUiState.Loading) }
            val instrument = signalRepository.getInstrumentSnapshot(signal.symbol)
            val candles = signalRepository.getRecentCandles(signal.symbol, signal.timeframe)
            val result = aiMarketRepository.analyzeTradeSignal(signal, instrument, candles)
            val nextState = result.fold(
                onSuccess = { AiUiState.Success(it) },
                onFailure = { AiUiState.Error(it.message ?: "AI analysis failed.") }
            )
            _aiStates.update { it + (signal.id to nextState) }
        }
    }

    fun acceptSignal(signalId: String) {
        viewModelScope.launch {
            signalRepository.acceptSignal(signalId)
        }
    }

    fun dismissSignal(signal: TradeSignal) {
        viewModelScope.launch {
            if (_selectedId.value == signal.id) {
                _selectedId.value = null
            }
            signalRepository.dismissSignal(signal)
        }
    }

    fun toggleSave(item: SignalUiItem) {
        viewModelScope.launch {
            signalRepository.toggleSaveSignal(item.signal, item.isSaved)
        }
    }

    fun refreshSignals() {
        viewModelScope.launch {
            _isRefreshing.value = true
            signalRepository.refreshAllSignals()
            _isRefreshing.value = false
        }
    }

    fun buildPrefilledOrderRoute(signal: TradeSignal, useTarget2: Boolean = false): InstrumentDetailRoute {
        val side = if (signal.direction == SignalDirection.LONG) OrderSide.BUY else OrderSide.SELL
        val product = if (signal.strategy.prefersCarryForward) ProductType.CARRY_FORWARD else ProductType.INTRADAY
        val validity = if (product == ProductType.CARRY_FORWARD) ValidityType.GTT else ValidityType.DAY
        val chosenTarget = if (useTarget2) signal.target2 else signal.target1
        return InstrumentDetailRoute(
            symbol = signal.symbol,
            prefillSide = side.name,
            prefillEntry = signal.entryPrice.toPlainString(),
            prefillSl = signal.stopLoss.toPlainString(),
            prefillTarget = chosenTarget.toPlainString(),
            prefillProduct = product.name,
            prefillValidity = validity.name,
            prefillStrategyTag = signal.strategy.shortLabel
        )
    }

    fun buildPrefilledOrderRoute(setup: PatternSignal, useTarget2: Boolean = false): InstrumentDetailRoute =
        PatternSetupRouteMapper.buildPrefilledOrderRoute(setup = setup, useTarget2 = useTarget2)

    fun buildPrefilledOrderRoute(setup: PatternSignal, targetIndex: Int): InstrumentDetailRoute =
        PatternSetupRouteMapper.buildPrefilledOrderRoute(setup = setup, targetIndex = targetIndex)

    fun setVwapProTimeframe(timeframe: Timeframe) {
        if (_vwapProTab.value.timeframe == timeframe) return
        _vwapProTab.update { it.copy(timeframe = timeframe) }
        scanVwapProSetups()
    }

    fun setVwapProGroup(group: VwapAssetGroup?) {
        _vwapProTab.update { it.copy(selectedGroup = group) }
    }

    fun toggleVwapProOnlySignals() {
        _vwapProTab.update { it.copy(onlyWithSignals = !it.onlyWithSignals) }
    }

    fun setVwapProSearchQuery(query: String) {
        _vwapProTab.update { it.copy(searchQuery = query) }
    }

    fun scanVwapProSetups() {
        vwapProScanJob?.cancel()
        val tf = _vwapProTab.value.timeframe
        _vwapProTab.update { it.copy(isScanning = true) }
        vwapProScanJob = viewModelScope.launch {
            val prefs = runCatching { prefsRepository.getVwapBandsPreferences() }
                .getOrNull()
                ?: com.example.domain.analysis.VwapBandsPreferences.DEFAULT
            val cfg = prefs.toEngineConfig()
            val nowMs = System.currentTimeMillis()
            val allInstruments = runCatching { signalRepository.instrumentsFlow.first() }.getOrNull().orEmpty()
            val (rows, candleSignals, scannedOpenCount) = withContext(Dispatchers.Default) {
                val openInstruments = allInstruments.filter {
                    MarketClock.isExchangeOpenForSignals(it.segment, nowMs, it.type)
                }
                val byGroup = openInstruments.groupBy { VwapAssetGroup.fromSegment(it.segment, it.symbol) }
                val candidates = VwapAssetGroup.entries.flatMap { group ->
                    byGroup[group].orEmpty().take(15)
                }.distinctBy { it.symbol.uppercase(Locale.US) }

                val scanRows = mutableListOf<com.example.domain.analysis.VwapScanRow>()
                val candleMap = mutableMapOf<String, VwapConfirmedCandleSignal>()

                for (inst in candidates) {
                    val bars = runCatching { signalRepository.getRecentCandles(inst.symbol, tf) }
                        .getOrNull().orEmpty()
                    if (bars.size < 25) continue
                    val row = runCatching {
                        VwapWatchlistScanner.scanInstrument(inst, bars, tf, cfg)
                    }.getOrNull() ?: continue
                    scanRows.add(row)

                    if (prefs.showConfirmedCandles) {
                        val latestCandleSig = runCatching {
                            val snap = MultiAssetVwapBandsEngine.compute(
                                candles = bars,
                                timeframe = tf,
                                segment = inst.segment,
                                symbol = inst.symbol,
                                config = cfg
                            )
                            VwapCandlestickConfluenceEngine.scan(
                                candles = bars,
                                vwapSnapshot = snap,
                                segment = inst.segment,
                                symbol = inst.symbol,
                                mult1 = cfg.mult1,
                                mult2 = cfg.mult2,
                                mult3 = cfg.mult3
                            ).lastOrNull()
                        }.getOrNull()
                        if (latestCandleSig != null) {
                            candleMap[inst.symbol.uppercase(Locale.US)] = latestCandleSig
                        }
                    }
                }
                val sorted = VwapWatchlistScanner.sortRows(scanRows).sortedWith(
                    compareByDescending<com.example.domain.analysis.VwapScanRow> { r ->
                        var bonus = r.priorityScore
                        if (candleMap.containsKey(r.symbol.uppercase(Locale.US))) bonus += 40
                        bonus
                    }.thenByDescending { kotlin.math.abs(it.zScore) }
                        .thenBy { it.symbol }
                )
                Triple(sorted, candleMap.toMap(), candidates.size)
            }
            _vwapProTab.update {
                it.copy(
                    isScanning = false,
                    rows = rows,
                    candleSignalsBySymbol = candleSignals,
                    config = cfg,
                    showConfirmedCandles = prefs.showConfirmedCandles,
                    lastScannedAtMillis = if (scannedOpenCount > 0) nowMs else it.lastScannedAtMillis
                )
            }
        }
    }

    fun buildPrefilledOrderRouteForVwap(
        symbol: String,
        isLong: Boolean,
        entry: Double,
        stopLoss: Double,
        target: Double,
        strategyTag: String,
        tickSize: Double
    ): InstrumentDetailRoute {
        val snapEntry = MultiAssetVwapBandsEngine.roundToTick(entry, tickSize)
        val snapSl = MultiAssetVwapBandsEngine.roundToTick(stopLoss, tickSize)
        val snapTarget = MultiAssetVwapBandsEngine.roundToTick(target, tickSize)
        fun fmtPrice(v: Double): String = String.format(Locale.US, "%.2f", v)
        return InstrumentDetailRoute(
            symbol = symbol,
            prefillSide = if (isLong) OrderSide.BUY.name else OrderSide.SELL.name,
            prefillEntry = fmtPrice(snapEntry),
            prefillSl = fmtPrice(snapSl),
            prefillTarget = fmtPrice(snapTarget),
            prefillProduct = ProductType.INTRADAY.name,
            prefillValidity = ValidityType.DAY.name,
            prefillStrategyTag = "VWAP $strategyTag"
        )
    }

    fun setTvSuiteTimeframe(timeframe: Timeframe) {
        if (_tvSuiteTab.value.timeframe == timeframe) return
        _tvSuiteTab.update { it.copy(timeframe = timeframe) }
        scanTvSuiteSetups()
    }

    fun setTvSuiteCategory(category: com.example.domain.analysis.TvSuiteCategory) {
        _tvSuiteTab.update { it.copy(selectedCategory = category) }
    }

    fun setTvSuiteSource(source: com.example.domain.analysis.TvSuiteSource?) {
        _tvSuiteTab.update { it.copy(selectedSource = source) }
    }

    fun setTvSuiteGroup(group: VwapAssetGroup?) {
        _tvSuiteTab.update { it.copy(selectedGroup = group) }
    }

    fun setTvSuiteDirection(direction: TvSuiteDirectionFilter) {
        _tvSuiteTab.update { it.copy(directionFilter = direction) }
    }

    fun toggleTvSuiteHighGradeOnly() {
        _tvSuiteTab.update { it.copy(highGradeOnly = !it.highGradeOnly) }
    }

    fun setTvSuiteSearchQuery(query: String) {
        _tvSuiteTab.update { it.copy(searchQuery = query) }
    }

    fun scanTvSuiteSetups() {
        tvSuiteScanJob?.cancel()
        val tf = _tvSuiteTab.value.timeframe
        _tvSuiteTab.update { it.copy(isScanning = true) }
        tvSuiteScanJob = viewModelScope.launch {
            val nowMs = System.currentTimeMillis()
            val allInstruments = runCatching { signalRepository.instrumentsFlow.first() }.getOrNull().orEmpty()
            val (scannedCount, sortedItems) = withContext(Dispatchers.Default) {
                val openInstruments = allInstruments.filter {
                    MarketClock.isExchangeOpenForSignals(it.segment, nowMs, it.type)
                }
                val byGroup = openInstruments.groupBy { VwapAssetGroup.fromSegment(it.segment, it.symbol) }
                val candidates = VwapAssetGroup.entries.flatMap { group ->
                    byGroup[group].orEmpty().take(12)
                }.distinctBy { it.symbol.uppercase(Locale.US) }

                val collected = mutableListOf<com.example.domain.analysis.TvSuiteSignalItem>()
                var scanned = 0
                for (inst in candidates) {
                    val bars = runCatching { signalRepository.getRecentCandles(inst.symbol, tf) }
                        .getOrNull().orEmpty()
                    if (bars.size < 30) continue
                    scanned++
                    val hits = runCatching {
                        com.example.domain.analysis.TvSuiteSignalScanner.scanInstrument(inst, bars, tf)
                    }.getOrNull().orEmpty()
                    collected.addAll(hits)
                }
                scanned to com.example.domain.analysis.TvSuiteSignalScanner.sortItems(collected)
            }
            _tvSuiteTab.update {
                it.copy(
                    isScanning = false,
                    scannedInstrumentsCount = scannedCount,
                    items = sortedItems,
                    lastScannedAtMillis = if (scannedCount > 0) nowMs else it.lastScannedAtMillis
                )
            }
        }
    }

    fun buildPrefilledOrderRouteForTvSuite(item: com.example.domain.analysis.TvSuiteSignalItem): InstrumentDetailRoute {
        val snapEntry = MultiAssetVwapBandsEngine.roundToTick(item.entryPrice, item.tickSize)
        val snapSl = MultiAssetVwapBandsEngine.roundToTick(item.stopLoss, item.tickSize)
        val snapTarget = MultiAssetVwapBandsEngine.roundToTick(item.target1, item.tickSize)
        fun fmtPrice(v: Double): String = String.format(Locale.US, "%.2f", v)
        return InstrumentDetailRoute(
            symbol = item.symbol,
            prefillSide = if (item.isLong) OrderSide.BUY.name else OrderSide.SELL.name,
            prefillEntry = fmtPrice(snapEntry),
            prefillSl = fmtPrice(snapSl),
            prefillTarget = fmtPrice(snapTarget),
            prefillProduct = ProductType.INTRADAY.name,
            prefillValidity = ValidityType.DAY.name,
            prefillStrategyTag = "${item.source.shortLabel} (${item.grade})"
        )
    }

    fun setCprTimeframe(timeframe: Timeframe) {
        if (_cprTab.value.timeframe == timeframe) return
        _cprTab.update { it.copy(timeframe = timeframe) }
        scanCprMomentumSetups()
    }

    fun toggleCprOnlyNarrow() {
        _cprTab.update { it.copy(config = it.config.copy(onlyNarrowCpr = !it.config.onlyNarrowCpr)) }
        scanCprMomentumSetups()
    }

    fun toggleCprUseVwap() {
        _cprTab.update { it.copy(config = it.config.copy(useVwapFilter = !it.config.useVwapFilter)) }
        scanCprMomentumSetups()
    }

    fun toggleCprMoveBeTp1() {
        _cprTab.update { it.copy(config = it.config.copy(moveBeAfterTp1 = !it.config.moveBeAfterTp1)) }
        scanCprMomentumSetups()
    }

    fun toggleCprActiveOnly() {
        _cprTab.update { it.copy(activeOnly = !it.activeOnly) }
    }

    fun setCprGroup(group: VwapAssetGroup?) {
        _cprTab.update { it.copy(selectedGroup = group) }
    }

    fun scanCprMomentumSetups() {
        cprScanJob?.cancel()
        val snap = _cprTab.value
        _cprTab.update { it.copy(isScanning = true) }
        cprScanJob = viewModelScope.launch {
            val nowMs = System.currentTimeMillis()
            val allInstruments = runCatching { signalRepository.instrumentsFlow.first() }.getOrNull().orEmpty()
            val (scannedCount, sortedItems) = withContext(Dispatchers.Default) {
                val openInstruments = allInstruments.filter {
                    MarketClock.isExchangeOpenForSignals(it.segment, nowMs, it.type)
                }
                val byGroup = openInstruments.groupBy { VwapAssetGroup.fromSegment(it.segment, it.symbol) }
                val candidates = VwapAssetGroup.entries.flatMap { group ->
                    byGroup[group].orEmpty().take(12)
                }.distinctBy { it.symbol.uppercase(Locale.US) }

                val collected = mutableListOf<com.example.domain.analysis.CprScanItem>()
                var scanned = 0
                for (inst in candidates) {
                    val bars = runCatching { signalRepository.getRecentCandles(inst.symbol, snap.timeframe) }
                        .getOrNull().orEmpty()
                    if (bars.size < 32) continue
                    scanned++
                    val item = runCatching {
                        com.example.domain.analysis.CprMomentumAtrEngine.evaluateInstrument(
                            instrument = inst,
                            candles = bars,
                            timeframe = snap.timeframe,
                            baseConfig = snap.config,
                            nowMs = nowMs
                        )
                    }.getOrNull()
                    if (item != null) collected.add(item)
                }
                scanned to com.example.domain.analysis.CprMomentumAtrEngine.sortItems(collected)
            }
            _cprTab.update {
                it.copy(
                    isScanning = false,
                    scannedInstrumentsCount = scannedCount,
                    items = sortedItems,
                    lastScannedAtMillis = if (scannedCount > 0) nowMs else it.lastScannedAtMillis
                )
            }
        }
    }

    fun buildPrefilledOrderRouteForCpr(item: com.example.domain.analysis.CprScanItem): InstrumentDetailRoute {
        val snapEntry = MultiAssetVwapBandsEngine.roundToTick(item.entryPrice, item.tickSize)
        val snapSl = MultiAssetVwapBandsEngine.roundToTick(item.activeSl, item.tickSize)
        val snapTarget = MultiAssetVwapBandsEngine.roundToTick(item.tp1, item.tickSize)
        val isLong = item.activeDirection?.isLong ?: (item.spotPrice >= item.cpr.pivot)
        fun fmtPrice(v: Double): String = String.format(Locale.US, "%.2f", v)
        return InstrumentDetailRoute(
            symbol = item.symbol,
            prefillSide = if (isLong) OrderSide.BUY.name else OrderSide.SELL.name,
            prefillEntry = fmtPrice(snapEntry),
            prefillSl = fmtPrice(snapSl),
            prefillTarget = fmtPrice(snapTarget),
            prefillProduct = ProductType.INTRADAY.name,
            prefillValidity = ValidityType.DAY.name,
            prefillStrategyTag = "CPR + ATR (${if (isLong) "CE" else "PE"})"
        )
    }

    fun setMmcMode(mode: com.example.domain.analysis.MmcTradingMode) {
        if (_mmcTab.value.mode == mode) return
        _mmcTab.update { it.copy(mode = mode) }
        scanMmcSetups()
    }

    fun setMmcGroup(group: VwapAssetGroup?) {
        _mmcTab.update { it.copy(selectedGroup = group) }
    }

    fun toggleMmcTriggeredOnly() {
        _mmcTab.update { it.copy(triggeredOnly = !it.triggeredOnly) }
    }

    fun toggleMmcGapismOnly() {
        _mmcTab.update { it.copy(gapismOnly = !it.gapismOnly) }
    }

    fun toggleMmcActiveWindowOnly() {
        _mmcTab.update { it.copy(activeWindowOnly = !it.activeWindowOnly) }
    }

    fun scanMmcSetups() {
        mmcScanJob?.cancel()
        val snap = _mmcTab.value
        _mmcTab.update { it.copy(isScanning = true) }
        mmcScanJob = viewModelScope.launch {
            val nowMs = System.currentTimeMillis()
            val allInstruments = runCatching { signalRepository.instrumentsFlow.first() }.getOrNull().orEmpty()
            val (scannedCount, sortedItems) = withContext(Dispatchers.Default) {
                val openInstruments = allInstruments.filter {
                    MarketClock.isExchangeOpenForSignals(it.segment, nowMs, it.type)
                }
                val byGroup = openInstruments.groupBy { VwapAssetGroup.fromSegment(it.segment, it.symbol) }
                val candidates = VwapAssetGroup.entries.flatMap { group ->
                    byGroup[group].orEmpty().take(12)
                }.distinctBy { it.symbol.uppercase(Locale.US) }

                val tf = snap.mode.defaultTimeframe
                val collected = mutableListOf<com.example.domain.analysis.MmcScanItem>()
                var scanned = 0
                for (inst in candidates) {
                    val bars = runCatching { signalRepository.getRecentCandles(inst.symbol, tf) }
                        .getOrNull().orEmpty()
                    if (bars.size < 25) continue
                    scanned++
                    val item = runCatching {
                        com.example.domain.analysis.MmcFrameworkEngine.evaluateInstrument(
                            instrument = inst,
                            candles = bars,
                            timeframe = tf,
                            mode = snap.mode,
                            nowMs = nowMs
                        )
                    }.getOrNull()
                    if (item != null) collected.add(item)
                }
                scanned to com.example.domain.analysis.MmcFrameworkEngine.sortItems(collected)
            }
            _mmcTab.update {
                it.copy(
                    isScanning = false,
                    scannedInstrumentsCount = scannedCount,
                    items = sortedItems,
                    lastScannedAtMillis = if (scannedCount > 0) nowMs else it.lastScannedAtMillis
                )
            }
            if (sortedItems.isNotEmpty()) {
                runCatching { autoPaperTradeCoordinator.autoExecuteMmcItems(sortedItems, nowMs) }
            }
        }
    }

    fun buildPrefilledOrderRouteForMmc(item: com.example.domain.analysis.MmcScanItem): InstrumentDetailRoute {
        val snapEntry = MultiAssetVwapBandsEngine.roundToTick(item.entryPrice, item.tickSize)
        val snapSl = MultiAssetVwapBandsEngine.roundToTick(item.hardSl, item.tickSize)
        val snapTarget = MultiAssetVwapBandsEngine.roundToTick(item.targetPrice, item.tickSize)
        val isLong = item.activeDirection?.isLong ?: (item.entryPrice >= item.hardSl)
        fun fmtPrice(v: Double): String = String.format(Locale.US, "%.2f", v)
        return InstrumentDetailRoute(
            symbol = item.symbol,
            prefillSide = if (isLong) OrderSide.BUY.name else OrderSide.SELL.name,
            prefillEntry = fmtPrice(snapEntry),
            prefillSl = fmtPrice(snapSl),
            prefillTarget = fmtPrice(snapTarget),
            prefillProduct = if (item.mode == com.example.domain.analysis.MmcTradingMode.SCALP_5M) {
                ProductType.INTRADAY.name
            } else {
                ProductType.CARRY_FORWARD.name
            },
            prefillValidity = ValidityType.DAY.name,
            prefillStrategyTag = "MMC ${item.mode.shortLabel} (${item.confluenceScore})"
        )
    }

    private fun matchesAssetCategory(
        symbol: String,
        segment: MarketSegment,
        instrumentType: InstrumentType,
        strategy: SignalStrategy,
        category: SignalAssetCategory
    ): Boolean {
        val upper = symbol.uppercase()
        val isIndexName = upper.contains("NIFTY") || upper.contains("SENSEX") || upper.contains("FINNIFTY") || upper.contains("MIDCP")
        return when (category) {
            SignalAssetCategory.ALL -> true
            SignalAssetCategory.STOCK ->
                (segment == MarketSegment.NSE || segment == MarketSegment.BSE) &&
                    instrumentType == InstrumentType.STOCK && !isIndexName
            SignalAssetCategory.STOCK_OPTIONS ->
                (segment == MarketSegment.NSE || segment == MarketSegment.BSE) &&
                    instrumentType == InstrumentType.OPTIONS && !isIndexName
            SignalAssetCategory.INDEX ->
                (segment == MarketSegment.NSE || segment == MarketSegment.BSE) && isIndexName
            SignalAssetCategory.FNO ->
                (segment == MarketSegment.NSE || segment == MarketSegment.BSE) &&
                    (instrumentType == InstrumentType.FUTURES || instrumentType == InstrumentType.OPTIONS)
            SignalAssetCategory.MCX ->
                segment == MarketSegment.MCX
            SignalAssetCategory.CRYPTO ->
                segment == MarketSegment.CRYPTO && instrumentType == InstrumentType.STOCK
            SignalAssetCategory.CRYPTO_FNO ->
                segment == MarketSegment.CRYPTO &&
                    (instrumentType == InstrumentType.FUTURES || instrumentType == InstrumentType.OPTIONS || upper.contains("PERP"))
            SignalAssetCategory.BTST_STBT ->
                strategy == SignalStrategy.BTST_STBT
        }
    }

    private data class AnalyticsPrefs(
        val symbol: String = "RELIANCE",
        val timeframe: Timeframe = Timeframe.M5
    )

    private data class AnalyticsSnapshots(
        val volatility: VolatilityDashboardSnapshot = VolatilityDashboardSnapshot(),
        val backtest: DualStrategyBacktestSnapshot = DualStrategyBacktestSnapshot(),
        val isLoading: Boolean = false
    )

    private data class AnalyticsCombined(
        val selectedSymbol: String,
        val selectedTimeframe: Timeframe,
        val availableSymbols: List<String>,
        val volatilitySnapshot: VolatilityDashboardSnapshot,
        val backtestSnapshot: DualStrategyBacktestSnapshot,
        val calibrationConfig: StrategyCalibrationConfig,
        val isLoading: Boolean
    )

    private data class AstroCalendarPrefs(
        val displayedMonth: YearMonth = YearMonth.now(),
        val selectedDate: LocalDate = LocalDate.now(),
        val selectedCategory: AstroEventCategory? = null,
        val mutedEventIds: Set<String> = emptySet()
    )

    private data class MetaBits(
        val selectedId: String?,
        val refreshing: Boolean,
        val aiStates: Map<String, AiUiState<AiSignalSecondOpinion>>,
        val signalNotificationsEnabled: Boolean,
        val aiStatus: AiConnectionStatus,
        val audioCueSettings: AudioCueSettings = AudioCueSettings.DEFAULT,
        val audioEngineStatus: String = "Web Audio API Ready",
        val notificationPreferences: NotificationPreferences = NotificationPreferences.DEFAULT
    )

    private data class PatternSetupsBundle(
        val setups: List<PatternSignal>,
        val selectedFilter: PatternType?,
        val skippedReason: String?,
        val isScanning: Boolean,
        val tracker: PatternSetupsTrackerUiState
    )

    private data class FilterAndAstroBundle(
        val filters: SignalsFilterState,
        val astroConfig: AstroTrendFilterConfig,
        val calendarPrefs: AstroCalendarPrefs,
        val rsiFilterConfig: RsiScannerFilterConfig
    )

    private data class AmdPocPrefs(
        val marketFilter: AmdMarketFilter = AmdMarketFilter.ALL,
        val timeframe: Timeframe = Timeframe.M5,
        val actionableOnly: Boolean = false
    )

    private data class DisciplineAndAutoBundle(
        val strictMtfConfluence: Boolean = false,
        val autoPaperTradeConfig: AutoPaperTradeConfig = AutoPaperTradeConfig.DEFAULT,
        val riskGuardrailConfig: RiskGuardrailConfig = RiskGuardrailConfig.DEFAULT,
        val accountState: AccountState = AccountState(BigDecimal("1000000"), BigDecimal("1000000"), BigDecimal.ZERO),
        val autoTradeStatus: String? = null,
        val autoPlacedCount: Int = 0,
        val autoTradeLogs: List<AutoTradeExecutionLog> = emptyList(),
        val morningPlanState: AiUiState<String> = AiUiState.Idle,
        val vrpFilterConfig: VrpSignalFilterConfig = VrpSignalFilterConfig.DEFAULT,
        val activePaperBook: PaperBook = PaperBook.MAIN,
        val vrpScanner: VrpScannerUiState = VrpScannerUiState(),
        val breadthFilterConfig: BreadthFilterConfig = BreadthFilterConfig.DEFAULT,
        val nseStocks: List<com.example.domain.market.StockMarketSnapshot> = emptyList(),
        val globalQuotes: List<com.example.domain.market.GlobalMarketQuote> = emptyList(),
        val cavemanFilterEnabled: Boolean = false
    )

    private data class CachedAstroCalendarBase(
        val today: LocalDate,
        val displayedMonth: YearMonth,
        val recordsKey: Pair<Int, String>,
        val allEvents: List<AstroCalendarEvent>,
        val calendarCells: List<com.example.domain.analysis.AstroCalendarDayCell>,
        val upcomingAll: List<AstroCalendarEvent>,
        val performanceStats: List<com.example.domain.analysis.AstroEventPerformanceStat>
    )
}
