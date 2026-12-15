package com.example.ui.screens.signals

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiConnectionStatus
import com.example.data.ai.AiMarketRepository
import com.example.data.alerts.AlertScannerService
import com.example.data.notifications.WebAudioCueEngine
import com.example.data.pattern.PatternSignalService
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.scan.ScheduledScanRunner
import com.example.data.scan.SetupTrackerRepository
import com.example.data.score.OptionScoreService
import com.example.data.signal.SignalRepository
import com.example.data.signal.SignalUiItem
import com.example.domain.alerts.AlertEvent
import com.example.domain.alerts.AlertRule
import com.example.domain.audio.AudioCueEvent
import com.example.domain.audio.AudioCueSettings
import com.example.domain.chart.LiquidityProfilerMarket
import com.example.domain.model.Instrument
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.WhaleOrderflowDetectorShared
import com.example.domain.options.OptionChainEligibility
import com.example.domain.score.ChainSetupScope
import com.example.domain.score.LiqDeltaSetupScope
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
import java.time.LocalDate
import java.time.YearMonth
import com.example.domain.engine.MarketClock
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.ProductType
import com.example.domain.model.ValidityType
import com.example.domain.notifications.NotificationPreferences
import com.example.domain.orderflow.AmdFrvpDeltaEngine
import com.example.domain.orderflow.AmdPocAnalysis
import com.example.domain.orderflow.AmdSetupStage
import com.example.domain.orderflow.OrderflowTapeRepository
import com.example.domain.signal.AiSignalSecondOpinion
import com.example.domain.signal.AiUiState
import com.example.domain.signal.InstrumentSignalPerformance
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
import com.example.ui.components.resolveLiveInstrument
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.screens.chart.FallbackCandleSynthesizer
import com.example.ui.screens.setups.SetupsViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class SignalsTab(val label: String) {
    ACTIVE("Active"),
    AMD_POC("AMD + POC"),
    QUANT_GROWTHVISTA("Quant & Growthvista"),
    SETUPS("Setups"),
    LIQ_DELTA_HTF("Liq Delta HTF"),
    WHALE_FOOTPRINT("Whale / Delta"),
    SCANNER("Scanner"),
    SAVED("Saved"),
    HISTORY("Performance"),
    VOLATILITY("Volatility"),
    ASTRO_EVENTS("Astro Alerts")
}

enum class HistorySubTab(val label: String) {
    BACKTESTER("Backtester"),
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
    val whaleFootprintTab: WhaleFootprintSignalsTabState = WhaleFootprintSignalsTabState()
)

@HiltViewModel
class SignalsViewModel @Inject constructor(
    private val signalRepository: SignalRepository,
    private val aiMarketRepository: AiMarketRepository,
    private val prefsRepository: TradingPreferencesRepository,
    private val patternSignalService: PatternSignalService,
    private val alertScannerService: AlertScannerService,
    private val orderflowTapeRepository: OrderflowTapeRepository,
    private val setupTrackerRepository: SetupTrackerRepository,
    private val scheduledScanRunner: ScheduledScanRunner,
    private val optionScoreService: OptionScoreService,
    private val webAudioCueEngine: WebAudioCueEngine
) : ViewModel() {

    private val _filters = MutableStateFlow(SignalsFilterState())
    private val _historySubTab = MutableStateFlow(HistorySubTab.BACKTESTER)
    private val _selectedId = MutableStateFlow<String?>(null)
    private val _isRefreshing = MutableStateFlow(false)
    private val _aiStates = MutableStateFlow<Map<String, AiUiState<AiSignalSecondOpinion>>>(emptyMap())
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
    @Volatile
    private var cachedInstruments: List<com.example.domain.model.Instrument> = emptyList()
    private val promotedPatternBreakEvenIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val promotedLiqDeltaBreakEvenIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val promotedWhaleBreakEvenIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    init {
        // Real-time Volatility & Strategy Backtester updater driven by live candles and active calibration
        viewModelScope.launch {
            computeAnalytics(forceHistoryFetch = true)
            while (true) {
                delay(4_000L)
                computeAnalytics(forceHistoryFetch = false)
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
            while (true) {
                delay(12_000L)
                scanAmdPocSetupsInternal(forceHistoryFetch = false)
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
        signalRepository.instrumentsFlow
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
        _patternSubTab,
        signalRepository.instrumentsFlow
    ) { open, closed, scores, subTab, liveInstruments ->
        // Strictly exclude option-chain (Data Dash), Liquidity Delta + HTF, and Whale Footprint setups.
        val rawPatternOpen = open.filter {
            !ChainSetupScope.isChainSetup(it) &&
                !LiqDeltaSetupScope.isLiqDeltaSetup(it) &&
                !WhaleFootprintSetupScope.isWhaleFootprintSetup(it)
        }
        val quotesMap = liveInstruments.associateBy { it.symbol.uppercase(java.util.Locale.US) }

        // Promote active pattern setups to cost-to-cost at 50% and trail post-T1 stops 0.5R behind best price.
        for (rawSetup in rawPatternOpen) {
            val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(rawSetup.symbol)
                ?: rawSetup.symbol.uppercase(java.util.Locale.US)
            val livePrice = resolveLiveInstrument(rawSetup.symbol, quotesMap, underlying)?.ltp?.toDouble()
            if (livePrice == null || livePrice <= 0.0) continue

            val pastT1WhileActive = rawSetup.status == SetupStatus.ACTIVE &&
                rawSetup.direction * (livePrice - rawSetup.target1) >= 0.0
            if (rawSetup.status == SetupStatus.AT_T1 || rawSetup.status == SetupStatus.AT_T2 || pastT1WhileActive) {
                val trailed = SetupTracker.trailedStopAfterT1(rawSetup, livePrice)
                if (rawSetup.direction * (trailed - rawSetup.stop) > 1e-6) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching {
                            setupTrackerRepository.trailStopAfterT1IfEligible(rawSetup, livePrice)
                        }
                    }
                }
            } else if (rawSetup.status == SetupStatus.ACTIVE &&
                rawSetup.breakEvenAtMillis == null &&
                !promotedPatternBreakEvenIds.contains(rawSetup.id) &&
                SetupsViewModel.isLiveBreakEvenReached(rawSetup, livePrice)
            ) {
                if (promotedPatternBreakEvenIds.add(rawSetup.id)) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching {
                            setupTrackerRepository.promoteStopToCostIfEligible(rawSetup, livePrice)
                        }.onFailure {
                            promotedPatternBreakEvenIds.remove(rawSetup.id)
                        }
                    }
                }
            }
        }

        val patternOpen = SetupBoard.openOrdered(rawPatternOpen)
        val patternClosed = SetupBoard.journalOrdered(
            closed.filter {
                !ChainSetupScope.isChainSetup(it) &&
                    !LiqDeltaSetupScope.isLiqDeltaSetup(it) &&
                    !WhaleFootprintSetupScope.isWhaleFootprintSetup(it)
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
    }

    private val liqDeltaTrackerFlow = combine(
        setupTrackerRepository.openSetups,
        setupTrackerRepository.closedSetups,
        optionScoreService.scores,
        _liqDeltaSubTab,
        signalRepository.instrumentsFlow
    ) { open, closed, scores, subTab, liveInstruments ->
        val rawLiqOpen = open.filter { LiqDeltaSetupScope.isLiqDeltaSetup(it) }
        val quotesMap = liveInstruments.associateBy { it.symbol.uppercase(java.util.Locale.US) }

        // Promote active Liquidity Delta + HTF setups to cost-to-cost at 50% and trail post-T1 stops 0.5R monotonically.
        for (rawSetup in rawLiqOpen) {
            val displaySym = LiqDeltaSetupScope.displaySymbol(rawSetup.symbol)
            val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(displaySym)
                ?: displaySym.uppercase(java.util.Locale.US)
            val livePrice = resolveLiveInstrument(displaySym, quotesMap, underlying)?.ltp?.toDouble()
            if (livePrice == null || livePrice <= 0.0) continue

            val pastT1WhileActive = rawSetup.status == SetupStatus.ACTIVE &&
                rawSetup.direction * (livePrice - rawSetup.target1) >= 0.0
            if (rawSetup.status == SetupStatus.AT_T1 || rawSetup.status == SetupStatus.AT_T2 || pastT1WhileActive) {
                val trailed = SetupTracker.trailedStopAfterT1(rawSetup, livePrice)
                if (rawSetup.direction * (trailed - rawSetup.stop) > 1e-6) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching {
                            setupTrackerRepository.trailStopAfterT1IfEligible(rawSetup, livePrice)
                        }
                    }
                }
            } else if (rawSetup.status == SetupStatus.ACTIVE &&
                rawSetup.breakEvenAtMillis == null &&
                !promotedLiqDeltaBreakEvenIds.contains(rawSetup.id) &&
                SetupsViewModel.isLiveBreakEvenReached(rawSetup, livePrice)
            ) {
                if (promotedLiqDeltaBreakEvenIds.add(rawSetup.id)) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching {
                            setupTrackerRepository.promoteStopToCostIfEligible(rawSetup, livePrice)
                        }.onFailure {
                            promotedLiqDeltaBreakEvenIds.remove(rawSetup.id)
                        }
                    }
                }
            }
        }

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
    }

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
        _whaleSubTab,
        signalRepository.instrumentsFlow
    ) { open, closed, scores, subTab, liveInstruments ->
        val rawWhaleOpen = open.filter { WhaleFootprintSetupScope.isWhaleFootprintSetup(it) }
        val quotesMap = liveInstruments.associateBy { it.symbol.uppercase(java.util.Locale.US) }

        for (rawSetup in rawWhaleOpen) {
            val displaySym = WhaleFootprintSetupScope.displaySymbol(rawSetup.symbol)
            val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(displaySym)
                ?: displaySym.uppercase(java.util.Locale.US)
            val livePrice = resolveLiveInstrument(displaySym, quotesMap, underlying)?.ltp?.toDouble()
            if (livePrice == null || livePrice <= 0.0) continue

            val pastT1WhileActive = rawSetup.status == SetupStatus.ACTIVE &&
                rawSetup.direction * (livePrice - rawSetup.target1) >= 0.0
            if (rawSetup.status == SetupStatus.AT_T1 || rawSetup.status == SetupStatus.AT_T2 || pastT1WhileActive) {
                val trailed = SetupTracker.trailedStopAfterT1(rawSetup, livePrice)
                if (rawSetup.direction * (trailed - rawSetup.stop) > 1e-6) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching {
                            setupTrackerRepository.trailStopAfterT1IfEligible(rawSetup, livePrice)
                        }
                    }
                }
            } else if (rawSetup.status == SetupStatus.ACTIVE &&
                rawSetup.breakEvenAtMillis == null &&
                !promotedWhaleBreakEvenIds.contains(rawSetup.id) &&
                SetupsViewModel.isLiveBreakEvenReached(rawSetup, livePrice)
            ) {
                if (promotedWhaleBreakEvenIds.add(rawSetup.id)) {
                    viewModelScope.launch(Dispatchers.IO) {
                        runCatching {
                            setupTrackerRepository.promoteStopToCostIfEligible(rawSetup, livePrice)
                        }.onFailure {
                            promotedWhaleBreakEvenIds.remove(rawSetup.id)
                        }
                    }
                }
            }
        }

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
    }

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

    private val patternSetupsFlow = combine(
        patternSignalService.signals,
        _selectedPatternFilter,
        patternSignalService.lastSkippedReason,
        _isScanningSetups,
        patternTrackerFlow
    ) { setups, filter, skippedReason, scanning, tracker ->
        PatternSetupsBundle(
            setups = setups,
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
        signalRepository.instrumentsFlow,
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
        signalRepository.instrumentsFlow,
        liqDeltaSignalsFlow,
        whaleFootprintSignalsFlow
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
        val quotesMap = liveInstruments.associateBy { it.symbol.uppercase(java.util.Locale.US) }

        val (records, stats, historySubTab) = historyTriple
        val filters = filterBundle.filters
        val astroCfg = filterBundle.astroConfig
        val calPrefs = filterBundle.calendarPrefs
        val rsiCfg = filterBundle.rsiFilterConfig
        val astroSnap = AstroTradingEngine.compute()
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
            SignalsTab.AMD_POC, SignalsTab.SETUPS, SignalsTab.LIQ_DELTA_HTF, SignalsTab.WHALE_FOOTPRINT, SignalsTab.SCANNER, SignalsTab.HISTORY, SignalsTab.VOLATILITY, SignalsTab.ASTRO_EVENTS -> emptyList()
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
        val filteredSignals = if (rsiCfg.enabled && !rsiCfg.bypassAll && filters.tab != SignalsTab.SAVED) {
            preRsiSignals.filter {
                (it.rsiZone != RsiZone.OVERBOUGHT && it.rsiZone != RsiZone.OVERSOLD) || it.rsiBypassed
            }
        } else {
            preRsiSignals
        }
        val filteredRecords = records.filter { rec ->
            matchesAssetCategory(rec.symbol, rec.segment, rec.instrumentType, rec.strategy, filters.assetCategory) &&
                (filters.strategy == null || rec.strategy == filters.strategy) &&
                (filters.direction == null || rec.direction == filters.direction) &&
                (filters.segment == null || rec.segment == filters.segment) &&
                (filters.confidence == null || rec.confidence == filters.confidence)
        }
        val filteredAccuracy = if (filteredRecords.size == records.size) {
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
        val instPerf = filteredRecords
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

        val selected = (active + saved).firstOrNull { it.signal.id == meta.selectedId }
        val selectedAi = selected?.let { meta.aiStates[it.signal.id] } ?: AiUiState.Idle
        val highAccCount = active.count { it.winProbabilityPercent >= 60 }
        val stockOptCount = active.count {
            matchesAssetCategory(it.signal.symbol, it.signal.segment, it.signal.instrumentType, it.signal.strategy, SignalAssetCategory.STOCK_OPTIONS)
        }
        val astroMatchCount = active.count {
            AstroTradingEngine.evaluateFilterMatch(astroSnap, it.signal.direction, astroCfg.copy(enabled = true)).passes
        }

        // Planetary & Lunar Event Calendar + Historical Volatility & Signal Performance Mapping
        val today = LocalDate.now()
        val perfMap = AstroEventCalendarEngine.buildPerformanceStats(records)
        val monthStart = calPrefs.displayedMonth.atDay(1).minusDays(7)
        val monthEnd = calPrefs.displayedMonth.atEndOfMonth().plusDays(7)
        val scanStart = if (monthStart.isBefore(today)) monthStart else today
        val horizonEnd = today.plusDays(95)
        val scanEnd = if (monthEnd.isAfter(horizonEnd)) monthEnd else horizonEnd
        val allAstroEvents = AstroEventCalendarEngine.scanEvents(scanStart, scanEnd, perfMap)
        val calendarCells = AstroEventCalendarEngine.buildMonthGrid(calPrefs.displayedMonth, today, allAstroEvents)
        val selectedDateSnap = AstroEventCalendarEngine.snapshotForDate(calPrefs.selectedDate)
        val selectedDateEvs = allAstroEvents.filter { it.date == calPrefs.selectedDate }
        val upcomingAll = allAstroEvents.filter { !it.date.isBefore(today) && !it.date.isAfter(today.plusDays(90)) }
        val upcomingFiltered = calPrefs.selectedCategory?.let { cat ->
            upcomingAll.filter { it.category == cat }
        } ?: upcomingAll
        val astroAlertsState = AstroAlertsUiState(
            today = today,
            displayedMonth = calPrefs.displayedMonth,
            selectedDate = calPrefs.selectedDate,
            selectedCategory = calPrefs.selectedCategory,
            calendarCells = calendarCells,
            selectedDateSnapshot = selectedDateSnap,
            selectedDateEvents = selectedDateEvs,
            upcomingEvents = upcomingFiltered,
            nextImminentEvent = upcomingAll.firstOrNull(),
            performanceStats = AstroEventCategory.entries.map { perfMap.getValue(it) },
            mutedEventIds = calPrefs.mutedEventIds,
            upcomingCount = upcomingAll.size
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
            isRunning = analytics.isLoading
        )

        SignalsUiState(
            filters = filters,
            historySubTab = historySubTab,
            astroFilterConfig = astroCfg,
            rsiFilterConfig = rsiCfg,
            rsiFilteredOutCount = rsiFilteredOutCount,
            items = filteredSignals,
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
            patternSetups = setupsBundle.setups,
            patternSetupsCount = setupsBundle.setups.size,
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
            whaleFootprintTab = whaleFootprintState
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SignalsUiState()
    )

    fun setTab(tab: SignalsTab) {
        _filters.update { it.copy(tab = tab) }
        when (tab) {
            SignalsTab.VOLATILITY, SignalsTab.HISTORY ->
                viewModelScope.launch { computeAnalytics(forceHistoryFetch = false) }
            SignalsTab.SETUPS -> {
                viewModelScope.launch(Dispatchers.Default) {
                    runCatching { scheduledScanRunner.syncLiveTrackerNow() }
                }
                if (uiState.value.patternSetups.isEmpty()) scanPatternSetups()
            }
            SignalsTab.LIQ_DELTA_HTF -> {
                viewModelScope.launch(Dispatchers.Default) {
                    runCatching { scheduledScanRunner.syncLiveTrackerNow() }
                }
                if (uiState.value.liqDeltaTab.setups.isEmpty()) scanLiqDeltaSetups()
            }
            SignalsTab.WHALE_FOOTPRINT -> {
                viewModelScope.launch(Dispatchers.Default) {
                    runCatching { scheduledScanRunner.syncLiveTrackerNow() }
                }
                if (uiState.value.whaleFootprintTab.setups.isEmpty()) scanWhaleFootprintSetups()
            }
            SignalsTab.AMD_POC ->
                if (_amdPocItems.value.isEmpty()) scanAmdPocSetups(forceHistoryFetch = true)
            else -> Unit
        }
    }

    fun setPatternSetupsSubTab(subTab: PatternSetupsSubTab) {
        _patternSubTab.value = subTab
        viewModelScope.launch(Dispatchers.Default) {
            runCatching { scheduledScanRunner.syncLiveTrackerNow() }
        }
    }

    fun setLiqDeltaSubTab(subTab: PatternSetupsSubTab) {
        _liqDeltaSubTab.value = subTab
        viewModelScope.launch(Dispatchers.Default) {
            runCatching { scheduledScanRunner.syncLiveTrackerNow() }
        }
    }

    fun setLiqDeltaMarketFilter(market: LiquidityProfilerMarket) {
        _liqDeltaMarketFilter.value = market
    }

    fun toggleLiqDeltaHtfOnly() {
        _liqDeltaHtfOnly.update { !it }
    }

    fun setWhaleFootprintSubTab(subTab: PatternSetupsSubTab) {
        _whaleSubTab.value = subTab
        viewModelScope.launch(Dispatchers.Default) {
            runCatching { scheduledScanRunner.syncLiveTrackerNow() }
        }
    }

    fun setWhaleFootprintFilter(filter: WhaleFootprintFilter) {
        _whaleFilter.value = filter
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
            val eligible = allInstruments
                .filter { inst ->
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

            val prevArmedByKey = _amdPocItems.value.associate { item ->
                "${item.analysis.symbol}_${item.timeframe.name}_${item.analysis.direction?.name ?: "NONE"}" to item.armedAtMillis
            }
            val nowMs = System.currentTimeMillis()
            val scanned = withContext(Dispatchers.Default) {
                eligible.mapNotNull { inst ->
                    if (forceHistoryFetch) {
                        runCatching { signalRepository.loadHistory(inst.symbol, tf, force = false) }
                    }
                    val fetched = signalRepository.getRecentCandles(inst.symbol, tf)
                    val candles = if (fetched.size >= 24) {
                        fetched
                    } else {
                        FallbackCandleSynthesizer.synthesize(inst.symbol, tf, inst, count = 90)
                    }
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
                }.sortedWith(
                    compareBy<AmdPocSignalScanItem> { stageSortOrder(it.analysis.stage) }
                        .thenByDescending { it.analysis.convictionScore }
                        .thenBy { priorityIndex[it.analysis.symbol.uppercase()] ?: Int.MAX_VALUE }
                )
            }
            _amdPocItems.value = scanned
            _amdPocLastScannedLabel.value = "${MarketClock.formatIstShortTime(System.currentTimeMillis())} IST"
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
            prefillValidity = validity.name
        )
    }

    fun scanPatternSetups() {
        if (_isScanningSetups.value) return
        viewModelScope.launch {
            _isScanningSetups.value = true
            try {
                val nowMs = System.currentTimeMillis()
                val allInstruments = signalRepository.instrumentsFlow.first()
                val openTargets = allInstruments
                    .filter { MarketClock.isExchangeOpenForSignals(it.segment, nowMs) }
                    .ifEmpty { allInstruments }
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
                                    nowMillis = nowMs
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
                    .filter { MarketClock.isExchangeOpenForSignals(it.segment, nowMs) }
                    .ifEmpty { allInstruments }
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
                                    nowMillis = nowMs
                                )
                            }
                        }
                    }
                    runCatching { scheduledScanRunner.syncLiveTrackerNow(System.currentTimeMillis()) }
                }
                _liqDeltaLastScannedLabel.value = "${MarketClock.formatIstShortTime(System.currentTimeMillis())} IST"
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
                    .filter { MarketClock.isExchangeOpenForSignals(it.segment, nowMs) }
                    .ifEmpty { allInstruments }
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
                                    nowMillis = nowMs
                                )
                            }
                        }
                    }
                    runCatching { scheduledScanRunner.syncLiveTrackerNow(System.currentTimeMillis()) }
                }
                _whaleLastScannedLabel.value = "${MarketClock.formatIstShortTime(System.currentTimeMillis())} IST"
            } finally {
                _isScanningWhale.value = false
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

    fun applyAutoCalibrationFromVolatility() {
        val recommended = _analyticsSnapshots.value.volatility.recommendedCalibration
        signalRepository.updateCalibrationConfig(recommended)
        viewModelScope.launch { computeAnalytics(forceHistoryFetch = false) }
    }

    fun applyCalibrationAndRescanSignals() {
        refreshSignals()
        _filters.update { it.copy(tab = SignalsTab.ACTIVE) }
    }

    fun openBacktesterFromVolatility() {
        _historySubTab.value = HistorySubTab.BACKTESTER
        _filters.update { it.copy(tab = SignalsTab.HISTORY) }
        viewModelScope.launch { computeAnalytics(forceHistoryFetch = false) }
    }

    fun openVolatilityFromBacktester() {
        _filters.update { it.copy(tab = SignalsTab.VOLATILITY) }
        viewModelScope.launch { computeAnalytics(forceHistoryFetch = false) }
    }

    private suspend fun computeAnalytics(forceHistoryFetch: Boolean) {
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

        val (volSnap, btSnap) = withContext(Dispatchers.Default) {
            val vol = VolatilityDashboardEngine.compute(symbol, tf, candles)
            val bt = StrategyBacktesterEngine.run(
                symbol = symbol,
                timeframe = tf,
                candles = candles,
                instrumentType = instType,
                calibration = calibration
            )
            vol to bt
        }
        _analyticsSnapshots.value = AnalyticsSnapshots(
            volatility = volSnap,
            backtest = btSnap,
            isLoading = false
        )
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
        _filters.update { it.copy(tab = SignalsTab.ACTIVE) }
        refreshSignals()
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
            prefillValidity = validity.name
        )
    }

    fun buildPrefilledOrderRoute(setup: PatternSignal, useTarget2: Boolean = false): InstrumentDetailRoute =
        PatternSetupRouteMapper.buildPrefilledOrderRoute(setup = setup, useTarget2 = useTarget2)

    fun buildPrefilledOrderRoute(setup: PatternSignal, targetIndex: Int): InstrumentDetailRoute =
        PatternSetupRouteMapper.buildPrefilledOrderRoute(setup = setup, targetIndex = targetIndex)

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
}
