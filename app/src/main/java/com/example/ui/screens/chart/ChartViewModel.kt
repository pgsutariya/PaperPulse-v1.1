package com.example.ui.screens.chart

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.ai.AiConnectionStatus
import com.example.data.ai.AiMarketRepository
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.SignalRepository
import com.example.domain.analysis.AdvancedIndicators
import com.example.domain.analysis.AiRenkoConfig
import com.example.domain.analysis.AmdState
import com.example.domain.analysis.ChartAnalysis
import com.example.domain.analysis.DetectedChartPattern
import com.example.domain.analysis.EmaCrossSetup
import com.example.domain.analysis.MarketAnalyzer
import com.example.domain.analysis.MdrState
import com.example.domain.analysis.RenkoPriceSource
import com.example.domain.analysis.SmcAnalyzer
import com.example.domain.chart.ChartIndicator
import com.example.domain.chart.ChartIndicatorPreset
import com.example.domain.depth.DepthCapability
import com.example.domain.depth.DepthSnapshot
import com.example.domain.depth.MarketDepthRepository
import com.example.domain.engine.OptionLegQuote
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.ProductType
import com.example.domain.model.ValidityType
import com.example.domain.options.OptionChainEligibility
import com.example.domain.options.SeededOptionChainGenerator
import com.example.domain.orderflow.CotAvailability
import com.example.domain.orderflow.DeltaCvdPoint
import com.example.domain.orderflow.FootprintAggregator
import com.example.domain.orderflow.FootprintBar
import com.example.domain.orderflow.FootprintColorPreset
import com.example.domain.orderflow.MarketProfileResult
import com.example.domain.orderflow.OrderflowDeltaEngine
import com.example.domain.orderflow.OrderflowSnapshot
import com.example.domain.orderflow.OrderflowTapeRepository
import com.example.domain.orderflow.OrderflowTradeEvent
import com.example.domain.orderflow.PowerTradeBar
import com.example.domain.orderflow.PowerTradesDetector
import com.example.domain.orderflow.ProfileCalculator
import com.example.domain.orderflow.VolumeProfileResult
import com.example.domain.signal.AiSignalSecondOpinion
import com.example.domain.signal.AiUiState
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.GrowthvistaConfluenceEngine
import com.example.domain.strategy.GrowthvistaConfluenceSnapshot
import com.example.domain.strategy.GrowthvistaSegment
import com.example.domain.strategy.GrowthvistaSignal
import com.example.domain.strategy.GrowthvistaStrategyEngine
import com.example.ui.components.OptionChainModalState
import com.example.ui.navigation.ChartRoute
import com.example.ui.navigation.InstrumentDetailRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import javax.inject.Inject

data class ChartOverlays(
    val chartPatterns: Boolean = true,
    val renkoSupertrend: Boolean = true,
    val volume: Boolean = true,
    val sma20: Boolean = true,
    val ema9: Boolean = false,
    val ema20: Boolean = false,
    val ema21: Boolean = false,
    val ema50: Boolean = false,
    val ema921: Boolean = false,
    val ema50200: Boolean = false,
    val bollinger: Boolean = false,
    val vwap: Boolean = false,
    val vwapBands: Boolean = false,
    val rsi: Boolean = false,
    val macd: Boolean = false,
    val atr: Boolean = false,
    val stochastic: Boolean = false,
    val htfShadow: Boolean = false,
    val pivots: Boolean = false,
    val smcZones: Boolean = false,
    val liquidity: Boolean = false,
    val structure: Boolean = false,
    val premiumDiscount: Boolean = false,
    val volumeProfile: Boolean = false,
    val divergences: Boolean = false,
    val setupLevels: Boolean = false,
    val redBar: Boolean = false,
    val firstRedRange: Boolean = false
) {
    companion object {
        fun fromPreset(preset: ChartIndicatorPreset): ChartOverlays = ChartOverlays(
            chartPatterns = preset.isEnabled(ChartIndicator.AI_PATTERNS),
            renkoSupertrend = preset.isEnabled(ChartIndicator.AI_RENKO_ST),
            volume = preset.isEnabled(ChartIndicator.VOLUME),
            sma20 = preset.isEnabled(ChartIndicator.SMA_20),
            ema9 = preset.isEnabled(ChartIndicator.EMA_9),
            ema20 = preset.isEnabled(ChartIndicator.EMA_20),
            ema21 = preset.isEnabled(ChartIndicator.EMA_21),
            ema50 = preset.isEnabled(ChartIndicator.EMA_50),
            ema921 = preset.isEnabled(ChartIndicator.EMA_9) && preset.isEnabled(ChartIndicator.EMA_21),
            ema50200 = false,
            bollinger = preset.isEnabled(ChartIndicator.BOLLINGER),
            vwap = preset.isEnabled(ChartIndicator.VWAP),
            rsi = preset.isEnabled(ChartIndicator.RSI),
            macd = preset.isEnabled(ChartIndicator.MACD),
            atr = preset.isEnabled(ChartIndicator.ATR),
            stochastic = preset.isEnabled(ChartIndicator.STOCHASTIC)
        )
    }
}

enum class OverlayKey(val label: String) {
    CHART_PATTERNS("AI Patterns"),
    RENKO_SUPERTREND("AI Renko ST"),
    VOLUME("Volume"),
    SMA_20("SMA 20"),
    EMA_9_21("EMA 9/21"),
    EMA_50_200("EMA 50/200"),
    BOLLINGER("Bollinger"),
    VWAP("VWAP"),
    VWAP_BANDS("VWAP Bands"),
    RED_BAR("Red Bar"),
    FIRST_RED_RANGE("1st Red Range"),
    HTF("HTF Shadow"),
    PIVOTS("Pivots/CPR"),
    SMC("OB/FVG/S&D"),
    LIQUIDITY("Liquidity"),
    STRUCTURE("BOS/CHoCH"),
    PD("Premium/Discount"),
    VP("Volume Profile"),
    DIVERGENCE("Divergences"),
    SETUP("Setup Levels")
}

enum class LowerPane(val label: String) {
    VOLUME("Volume + MA20"),
    RSI("RSI 14"),
    MACD("MACD"),
    ATR("ATR 7 / 14"),
    STOCHASTIC("Stochastic"),
    OBV("OBV"),
    ELDER("Elder Force 13"),
    DELTA("Delta / CVD")
}

data class FrameAmd(val timeframe: Timeframe, val amd: AmdState)
data class FrameMdr(val timeframe: Timeframe, val mdr: MdrState)

data class ChartUiState(
    val symbol: String = "",
    val instrument: Instrument? = null,
    val timeframe: Timeframe = Timeframe.M5,
    val higherTimeframe: Timeframe? = null,
    val analysis: ChartAnalysis? = null,
    val amdFrames: List<FrameAmd> = emptyList(),
    val mdrFrames: List<FrameMdr> = emptyList(),
    val overlays: ChartOverlays = ChartOverlays(),
    val activeIndicators: Set<ChartIndicator> = ChartIndicatorPreset.DEFAULT_ENABLED,
    val savedDefaultPreset: ChartIndicatorPreset = ChartIndicatorPreset.DEFAULT,
    val hasUnsavedPresetChanges: Boolean = false,
    val presetSavedFeedback: String? = null,
    val lowerPane: LowerPane = LowerPane.VOLUME,
    val visibleBars: Int = 120,
    val panBars: Int = 0,
    val isLoadingHistory: Boolean = false,
    val historyNote: String = "",
    val accountCapital: BigDecimal = BigDecimal.ZERO,
    val riskPercent: Double = 1.0,
    val isExpanded: Boolean = false,
    val measureMode: Boolean = false,
    val measureStartIndex: Int? = null,
    val measureEndIndex: Int? = null,
    val chartEngine: ChartEngineMode = ChartEngineMode.CANVAS,
    val tvChartStyle: TvChartStyle = TvChartStyle.CANDLES,
    val tvLogScale: Boolean = false,
    val tvMagnetCrosshair: Boolean = true,
    val tvZoomCommandSeq: Int = 0,
    val tvZoomDirection: Int = 0,
    val renkoConfig: AiRenkoConfig = AiRenkoConfig(),
    val selectedPattern: DetectedChartPattern? = null,
    val selectedPatternAiState: AiUiState<AiSignalSecondOpinion> = AiUiState.Idle,
    val aiChartState: AiUiState<AiSignalSecondOpinion> = AiUiState.Idle,
    val aiConnectionStatus: AiConnectionStatus = AiConnectionStatus(),
    val orderflow: OrderflowSnapshot = OrderflowSnapshot(),
    val footprintColorPreset: FootprintColorPreset = FootprintColorPreset.DELTA_INTENSITY,
    val isAnalyticalMode: Boolean = false,
    val showConfluenceSidePanel: Boolean = false,
    val growthvistaConfluence: GrowthvistaConfluenceSnapshot? = null,
    val growthvistaSignal: GrowthvistaSignal? = null,
    val optionChainModal: OptionChainModalState = OptionChainModalState(),
    val modalStatusMessage: String? = null
)

private data class OrderflowComputed(
    val footprintBars: List<FootprintBar> = emptyList(),
    val deltaCvdSeries: List<DeltaCvdPoint> = emptyList(),
    val volumeProfile: VolumeProfileResult = VolumeProfileResult.EMPTY,
    val marketProfile: MarketProfileResult = MarketProfileResult.EMPTY,
    val powerTrades: List<PowerTradeBar> = emptyList(),
    val isEstimated: Boolean = true
)

private data class ComputedFrame(
    val analysis: ChartAnalysis?,
    val amd: List<FrameAmd>,
    val mdr: List<FrameMdr>,
    val orderflow: OrderflowComputed = OrderflowComputed(),
    val growthvistaConfluence: GrowthvistaConfluenceSnapshot? = null,
    val growthvistaSignal: GrowthvistaSignal? = null
)

@HiltViewModel
class ChartViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketDataRepository: MarketDataRepository,
    tradingRepository: TradingRepository,
    private val tradingPreferencesRepository: TradingPreferencesRepository,
    private val signalRepository: SignalRepository,
    private val aiMarketRepository: AiMarketRepository,
    private val marketDepthRepository: MarketDepthRepository,
    private val orderflowTapeRepository: OrderflowTapeRepository
) : ViewModel() {

    private val route = savedStateHandle.toRoute<ChartRoute>()
    val symbol: String = route.symbol

    private val _timeframe = MutableStateFlow(
        route.timeframe?.let { name -> Timeframe.entries.firstOrNull { it.name == name } } ?: Timeframe.M5
    )
    private val _htf = MutableStateFlow(_timeframe.value.higherTimeframes.firstOrNull())
    private val initialIndicatorSet: Set<ChartIndicator> =
        if (route.analyticalMode) ChartIndicatorPreset.GROWTHVISTA_ANALYTICAL_ENABLED
        else ChartIndicatorPreset.DEFAULT_ENABLED
    private val _overlays = MutableStateFlow(ChartOverlays.fromPreset(ChartIndicatorPreset(initialIndicatorSet)))
    private val _activeIndicators = MutableStateFlow(initialIndicatorSet)
    private val _savedDefaultPreset = MutableStateFlow(ChartIndicatorPreset.DEFAULT)
    private val _presetSavedFeedback = MutableStateFlow<String?>(null)
    private val _pane = MutableStateFlow(if (route.analyticalMode) LowerPane.MACD else LowerPane.VOLUME)
    private val _visibleBars = MutableStateFlow(120)
    private val _pan = MutableStateFlow(0)
    private val _computed = MutableStateFlow(ComputedFrame(null, emptyList(), emptyList()))
    private val _loading = MutableStateFlow(false)
    private val _historyNote = MutableStateFlow("")
    private val _riskPercent = MutableStateFlow(1.0)
    private val _interactive = MutableStateFlow(InteractiveChartState())
    private val _aiChartState = MutableStateFlow<AiUiState<AiSignalSecondOpinion>>(AiUiState.Idle)
    private val _patternAiStates = MutableStateFlow<Map<String, AiUiState<AiSignalSecondOpinion>>>(emptyMap())
    private val _footprintPreset = MutableStateFlow(FootprintColorPreset.DELTA_INTENSITY)
    private val _showConfluenceSidePanel = MutableStateFlow(route.analyticalMode)
    private val _optionChainModal = MutableStateFlow(OptionChainModalState())
    private val _modalStatusMessage = MutableStateFlow<String?>(null)

    private var refreshJob: Job? = null
    private var optionChainJob: Job? = null

    private val viewSettings = combine(_timeframe, _htf, _overlays, _pane, _visibleBars) { tf, htf, ov, pane, bars ->
        ViewSettings(tf, htf, ov, pane, bars)
    }

    private val statusFlow = combine(_pan, _loading, _historyNote, _riskPercent, _interactive) { pan, loading, note, risk, inter ->
        StatusBits(pan, loading, note, risk, inter)
    }

    private val aiFlow = combine(_aiChartState, aiMarketRepository.connectionStatus, _patternAiStates) { aiState, conn, patMap ->
        Triple(aiState, conn, patMap)
    }

    private val presetFlow = combine(_activeIndicators, _savedDefaultPreset, _presetSavedFeedback) { active, saved, fb ->
        Triple(active, saved, fb)
    }

    private val liveOrderflowStreams = combine(
        marketDepthRepository.depthFor(symbol).onStart { emit(DepthSnapshot(symbol, emptyList(), emptyList())) },
        marketDepthRepository.observeCapabilities(),
        orderflowTapeRepository.tradesFor(symbol),
        _footprintPreset
    ) { depthSnap, caps, trades, fpPreset ->
        LiveOrderflowStreams(
            depthSnapshot = depthSnap.takeIf { it.bids.isNotEmpty() || it.asks.isNotEmpty() },
            capabilities = caps,
            recentTrades = trades,
            footprintPreset = fpPreset
        )
    }

    private val analyticalOverlayFlow = combine(
        _showConfluenceSidePanel,
        _optionChainModal,
        _modalStatusMessage
    ) { showPanel, ocModal, msg ->
        Triple(showPanel, ocModal, msg)
    }

    val uiState: StateFlow<ChartUiState> = combine(
        marketDataRepository.observeInstrument(symbol),
        tradingRepository.accountState,
        viewSettings,
        statusFlow,
        _computed,
        aiFlow,
        presetFlow,
        liveOrderflowStreams,
        analyticalOverlayFlow
    ) { values ->
        val inst = values[0] as Instrument?
        val account = values[1] as com.example.domain.model.AccountState
        val view = values[2] as ViewSettings
        val status = values[3] as StatusBits
        val computed = values[4] as ComputedFrame
        @Suppress("UNCHECKED_CAST")
        val aiTriple = values[5] as Triple<AiUiState<AiSignalSecondOpinion>, AiConnectionStatus, Map<String, AiUiState<AiSignalSecondOpinion>>>
        @Suppress("UNCHECKED_CAST")
        val presetTriple = values[6] as Triple<Set<ChartIndicator>, ChartIndicatorPreset, String?>
        val liveOf = values[7] as LiveOrderflowStreams
        @Suppress("UNCHECKED_CAST")
        val analyticalTriple = values[8] as Triple<Boolean, OptionChainModalState, String?>
        val selPatId = status.interactive.selectedPatternId
        val selectedPat = selPatId?.let { id ->
            computed.analysis?.chartPatterns?.firstOrNull { it.id == id }
        }
        val selectedPatAi = selectedPat?.let { aiTriple.third[it.id] } ?: AiUiState.Idle
        val segment = inst?.segment ?: MarketSegment.NSE
        val depthCap = liveOf.capabilities[segment] ?: marketDepthRepository.capabilityFor(segment)
        val hasTick = orderflowTapeRepository.hasTickFeed(segment)
        val orderflowSnapshot = OrderflowSnapshot(
            footprintBars = computed.orderflow.footprintBars,
            deltaCvdSeries = computed.orderflow.deltaCvdSeries,
            volumeProfile = computed.orderflow.volumeProfile,
            marketProfile = computed.orderflow.marketProfile,
            powerTrades = computed.orderflow.powerTrades,
            depthCapability = depthCap,
            depthSnapshot = if (depthCap.supportsDom) liveOf.depthSnapshot else null,
            hasTickFeed = hasTick,
            recentTrades = if (hasTick) liveOf.recentTrades else emptyList(),
            cotAvailability = CotAvailability.forSegment(segment),
            isOrderflowEstimated = computed.orderflow.isEstimated
        )
        ChartUiState(
            symbol = symbol,
            instrument = inst,
            timeframe = view.tf,
            higherTimeframe = view.htf,
            analysis = computed.analysis,
            amdFrames = computed.amd,
            mdrFrames = computed.mdr,
            overlays = view.overlays,
            activeIndicators = presetTriple.first,
            savedDefaultPreset = presetTriple.second,
            hasUnsavedPresetChanges = presetTriple.first != presetTriple.second.enabled,
            presetSavedFeedback = presetTriple.third,
            lowerPane = view.pane,
            visibleBars = view.bars,
            panBars = status.pan,
            isLoadingHistory = status.loading,
            historyNote = status.note,
            accountCapital = account.availableMargin,
            riskPercent = status.risk,
            isExpanded = status.interactive.isExpanded,
            measureMode = status.interactive.measureMode,
            measureStartIndex = status.interactive.measureStartIndex,
            measureEndIndex = status.interactive.measureEndIndex,
            chartEngine = status.interactive.chartEngine,
            tvChartStyle = status.interactive.tvChartStyle,
            tvLogScale = status.interactive.tvLogScale,
            tvMagnetCrosshair = status.interactive.tvMagnetCrosshair,
            tvZoomCommandSeq = status.interactive.tvZoomCommandSeq,
            tvZoomDirection = status.interactive.tvZoomDirection,
            renkoConfig = status.interactive.renkoConfig,
            selectedPattern = selectedPat,
            selectedPatternAiState = selectedPatAi,
            aiChartState = aiTriple.first,
            aiConnectionStatus = aiTriple.second,
            orderflow = orderflowSnapshot,
            footprintColorPreset = liveOf.footprintPreset,
            isAnalyticalMode = route.analyticalMode,
            showConfluenceSidePanel = analyticalTriple.first,
            growthvistaConfluence = computed.growthvistaConfluence,
            growthvistaSignal = computed.growthvistaSignal,
            optionChainModal = analyticalTriple.second,
            modalStatusMessage = analyticalTriple.third
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChartUiState(symbol = symbol))

    init {
        viewModelScope.launch {
            val initialPreset = tradingPreferencesRepository.chartIndicatorPresetFlow.first()
            _savedDefaultPreset.value = initialPreset
            if (route.analyticalMode) {
                applyGrowthvistaAnalyticalPreset(switchToFiveMinute = false)
            } else {
                applyIndicatorSetToLiveChart(initialPreset.enabled)
            }
            tradingPreferencesRepository.chartIndicatorPresetFlow.collect { saved ->
                _savedDefaultPreset.value = saved
            }
        }
        viewModelScope.launch {
            tradingPreferencesRepository.chartEngineFlow.collect { saved ->
                val mode = runCatching { ChartEngineMode.valueOf(saved) }.getOrDefault(ChartEngineMode.CANVAS)
                _interactive.update { cur ->
                    if (cur.chartEngine == mode) cur else cur.copy(chartEngine = mode)
                }
            }
        }
        val eligibleUnderlying = OptionChainEligibility.resolveUnderlyingForSymbol(symbol)
        if (eligibleUnderlying != null) {
            if (route.showOptionChainModal) {
                openOptionChainModal(eligibleUnderlying)
            } else if (route.analyticalMode) {
                prefetchOptionChainPcr(eligibleUnderlying)
            }
        }
        startRefreshLoop(loadHistoryFirst = true)
    }

    fun switchAiModel(modelName: String) {
        aiMarketRepository.switchActiveModel(modelName)
    }

    fun analyzeChartWithAi() {
        val current = uiState.value
        val analysis = current.analysis ?: return
        val summary = buildString {
            append("Trend: ${analysis.smc.trend.name}; ")
            append("Last Close: ${analysis.lastClose}; ")
            append("Regime: ${analysis.quant.regime}; ")
            analysis.smc.structureBreaks.lastOrNull()?.let {
                append("Last Break: ${it.label} @ ${it.level}; ")
            }
            analysis.smc.dealingRange?.let {
                append("Zone: ${it.zoneOf(analysis.lastClose)}; ")
            }
            append("Active Demand Zones: ${analysis.smc.activeDemand.size}, Supply Zones: ${analysis.smc.activeSupply.size}; ")
            append("Volume > MA20: ${analysis.volumeAboveMa}; ")
            append("Cumulative Delta: ${analysis.orderFlow.sessionCumDelta}")
        }
        viewModelScope.launch {
            _aiChartState.value = AiUiState.Loading
            val res = aiMarketRepository.analyzeChartStructure(
                symbol = symbol,
                timeframeLabel = current.timeframe.label,
                instrument = current.instrument,
                recentCandles = analysis.candles.takeLast(20),
                structureSummary = summary
            )
            _aiChartState.value = res.fold(
                onSuccess = { AiUiState.Success(it) },
                onFailure = { AiUiState.Error(it.message ?: "AI chart analysis failed.") }
            )
        }
    }

    fun setTimeframe(tf: Timeframe) {
        val segment = uiState.value.instrument?.segment
        if (!tf.isSupportedFor(segment)) {
            _historyNote.value = "${tf.label} requires tick feed (Crypto only)"
            return
        }
        if (tf == _timeframe.value) return
        _timeframe.value = tf
        _htf.value = tf.higherTimeframes.firstOrNull()
        _pan.value = 0
        startRefreshLoop(loadHistoryFirst = true)
    }

    fun setHigherTimeframe(htf: Timeframe?) {
        _htf.value = htf
        recomputeSoon()
    }

    /**
     * Toggles a single indicator for the live chart session ONLY without mutating the saved default preset.
     */
    fun toggleIndicator(indicator: ChartIndicator) {
        _presetSavedFeedback.value = null
        val updated = if (indicator in _activeIndicators.value) {
            _activeIndicators.value - indicator
        } else {
            _activeIndicators.value + indicator
        }
        applyIndicatorSetToLiveChart(updated, toggled = indicator)
    }

    /** Persists the currently active indicator selection as the new default preset in DataStore. */
    fun saveIndicatorsAsDefault() {
        val toSave = ChartIndicatorPreset(enabled = _activeIndicators.value)
        viewModelScope.launch {
            tradingPreferencesRepository.updateChartIndicatorPreset(toSave)
            _savedDefaultPreset.value = toSave
            _presetSavedFeedback.value = "Default preset saved (${toSave.enabled.size} indicators)."
        }
    }

    /** Resets both the live chart and persisted default preset back to the 4 default indicators. */
    fun resetIndicatorsToDefaultPreset() {
        val defaultPreset = ChartIndicatorPreset.DEFAULT
        applyIndicatorSetToLiveChart(defaultPreset.enabled)
        viewModelScope.launch {
            tradingPreferencesRepository.resetChartIndicatorPreset()
            _savedDefaultPreset.value = defaultPreset
            _presetSavedFeedback.value = "Reset to default preset (AI Patterns, AI Renko ST, Volume, SMA 20)."
        }
    }

    fun dismissPresetSavedFeedback() {
        _presetSavedFeedback.value = null
    }

    /** Applies Growthvista's 5-minute analytical suite (VWAP, 9/20 EMA, MACD, RSI, Volume). */
    fun applyGrowthvistaAnalyticalPreset(switchToFiveMinute: Boolean = true) {
        if (switchToFiveMinute && _timeframe.value != Timeframe.M5) {
            setTimeframe(Timeframe.M5)
        }
        applyIndicatorSetToLiveChart(ChartIndicatorPreset.GROWTHVISTA_ANALYTICAL_ENABLED)
        _pane.value = LowerPane.MACD
        _showConfluenceSidePanel.value = true
    }

    fun toggleConfluenceSidePanel() {
        _showConfluenceSidePanel.update { !it }
    }

    fun openOptionChainModal(explicitUnderlying: String? = null) {
        val underlying = explicitUnderlying
            ?: uiState.value.instrument?.let(OptionChainEligibility::resolveUnderlying)
            ?: OptionChainEligibility.resolveUnderlyingForSymbol(symbol)
            ?: return
        val existingSnap = _optionChainModal.value.snapshot
            ?.takeIf { it.underlying.equals(underlying, ignoreCase = true) }
        _optionChainModal.update {
            it.copy(
                isVisible = true,
                underlying = underlying,
                isLoading = existingSnap == null,
                errorMessage = null
            )
        }
        fetchOptionChainModalSnapshot(underlying = underlying, requestedExpiry = _optionChainModal.value.selectedExpiry)
    }

    fun dismissOptionChainModal() {
        _optionChainModal.update { it.copy(isVisible = false) }
    }

    fun selectOptionChainModalExpiry(expiry: String) {
        val underlying = _optionChainModal.value.underlying.ifBlank { return }
        _optionChainModal.update { it.copy(selectedExpiry = expiry, isLoading = true, errorMessage = null) }
        fetchOptionChainModalSnapshot(underlying = underlying, requestedExpiry = expiry)
    }

    fun refreshOptionChainModal() {
        val current = _optionChainModal.value
        val underlying = current.underlying.ifBlank { return }
        _optionChainModal.update { it.copy(isLoading = current.snapshot == null, errorMessage = null) }
        fetchOptionChainModalSnapshot(underlying = underlying, requestedExpiry = current.selectedExpiry)
    }

    fun selectOptionLegForAnalyticalChart(
        leg: OptionLegQuote,
        onOpenContractChart: (String) -> Unit,
        onOpenFallbackOrderTicket: (InstrumentDetailRoute) -> Unit
    ) {
        if (_optionChainModal.value.openingToken != null) return
        viewModelScope.launch {
            _optionChainModal.update { it.copy(openingToken = leg.symbolToken) }
            val added = marketDataRepository.addOptionLegToWatchlist(leg)
            _optionChainModal.update { it.copy(openingToken = null, isVisible = false) }
            added.onSuccess { inst ->
                onOpenContractChart(inst.symbol)
            }.onFailure {
                _modalStatusMessage.value = "Loaded ${leg.tradingSymbol} LTP ${leg.ltp.toPlainString()} into Order Ticket (connect live broker for option premium candles)."
                onOpenFallbackOrderTicket(
                    InstrumentDetailRoute(
                        symbol = symbol,
                        prefillSide = OrderSide.BUY.name,
                        prefillEntry = leg.ltp.toPlainString(),
                        prefillQuantity = leg.lotSize.coerceAtLeast(1).toString(),
                        prefillProduct = ProductType.INTRADAY.name
                    )
                )
            }
        }
    }

    fun buildGrowthvistaOrderRoute(): InstrumentDetailRoute {
        val sig = uiState.value.growthvistaSignal
        val conf = uiState.value.growthvistaConfluence
        return if (sig != null) {
            InstrumentDetailRoute(
                symbol = symbol,
                prefillSide = sig.side.name,
                prefillEntry = sig.entryPrice.toPlainString(),
                prefillSl = sig.stopLoss.toPlainString(),
                prefillTarget = sig.target1.toPlainString(),
                prefillProduct = ProductType.INTRADAY.name,
                prefillValidity = ValidityType.DAY.name
            )
        } else {
            InstrumentDetailRoute(
                symbol = symbol,
                prefillSide = (conf?.dominantSide ?: OrderSide.BUY).name,
                prefillProduct = ProductType.INTRADAY.name
            )
        }
    }

    fun clearModalStatusMessage() {
        _modalStatusMessage.value = null
    }

    private fun prefetchOptionChainPcr(underlying: String) {
        fetchOptionChainModalSnapshot(underlying = underlying, requestedExpiry = null, keepVisibility = true)
    }

    private fun fetchOptionChainModalSnapshot(
        underlying: String,
        requestedExpiry: String?,
        keepVisibility: Boolean = true
    ) {
        optionChainJob?.cancel()
        optionChainJob = viewModelScope.launch {
            val result = marketDataRepository.fetchLiveOptionChain(
                underlying = underlying,
                expiry = requestedExpiry,
                strikeWindow = 10
            )
            result.onSuccess { snap ->
                _optionChainModal.update { cur ->
                    cur.copy(
                        isVisible = if (keepVisibility) cur.isVisible else true,
                        underlying = underlying,
                        selectedExpiry = snap.expiry,
                        isLoading = false,
                        isSeededFallback = false,
                        errorMessage = null,
                        snapshot = snap
                    )
                }
                recomputeSoon()
            }.onFailure { err ->
                val seeded = SeededOptionChainGenerator.generateChain(
                    underlying = underlying,
                    requestedExpiry = requestedExpiry,
                    strikeCount = 24
                )
                _optionChainModal.update { cur ->
                    cur.copy(
                        isVisible = if (keepVisibility) cur.isVisible else true,
                        underlying = underlying,
                        selectedExpiry = seeded.expiry,
                        isLoading = false,
                        isSeededFallback = true,
                        errorMessage = err.message,
                        snapshot = seeded
                    )
                }
                recomputeSoon()
            }
        }
    }

    private fun applyIndicatorSetToLiveChart(
        indicators: Set<ChartIndicator>,
        toggled: ChartIndicator? = null
    ) {
        _activeIndicators.value = indicators
        _overlays.update { cur ->
            val ema9 = ChartIndicator.EMA_9 in indicators
            val ema20 = ChartIndicator.EMA_20 in indicators
            val ema21 = ChartIndicator.EMA_21 in indicators
            val ema50 = ChartIndicator.EMA_50 in indicators
            cur.copy(
                chartPatterns = ChartIndicator.AI_PATTERNS in indicators,
                renkoSupertrend = ChartIndicator.AI_RENKO_ST in indicators,
                volume = ChartIndicator.VOLUME in indicators,
                sma20 = ChartIndicator.SMA_20 in indicators,
                ema9 = ema9,
                ema20 = ema20,
                ema21 = ema21,
                ema50 = ema50,
                ema921 = ema9 && ema21,
                bollinger = ChartIndicator.BOLLINGER in indicators,
                vwap = ChartIndicator.VWAP in indicators,
                rsi = ChartIndicator.RSI in indicators,
                macd = ChartIndicator.MACD in indicators,
                atr = ChartIndicator.ATR in indicators,
                stochastic = ChartIndicator.STOCHASTIC in indicators
            )
        }
        val turnedOn = toggled != null && toggled in indicators
        when {
            turnedOn && toggled == ChartIndicator.RSI -> _pane.value = LowerPane.RSI
            turnedOn && toggled == ChartIndicator.MACD -> _pane.value = LowerPane.MACD
            turnedOn && toggled == ChartIndicator.ATR -> _pane.value = LowerPane.ATR
            turnedOn && toggled == ChartIndicator.STOCHASTIC -> _pane.value = LowerPane.STOCHASTIC
            turnedOn && toggled == ChartIndicator.VOLUME -> _pane.value = LowerPane.VOLUME
            toggled == null -> {
                _pane.value = when {
                    ChartIndicator.MACD in indicators && route.analyticalMode -> LowerPane.MACD
                    ChartIndicator.VOLUME in indicators -> LowerPane.VOLUME
                    ChartIndicator.RSI in indicators -> LowerPane.RSI
                    ChartIndicator.MACD in indicators -> LowerPane.MACD
                    ChartIndicator.ATR in indicators -> LowerPane.ATR
                    ChartIndicator.STOCHASTIC in indicators -> LowerPane.STOCHASTIC
                    else -> LowerPane.VOLUME
                }
            }
        }
    }

    fun toggleOverlay(key: OverlayKey) {
        _presetSavedFeedback.value = null
        _overlays.update { o ->
            when (key) {
                OverlayKey.CHART_PATTERNS -> {
                    val next = !o.chartPatterns
                    syncIndicatorFlag(ChartIndicator.AI_PATTERNS, next)
                    o.copy(chartPatterns = next)
                }
                OverlayKey.RENKO_SUPERTREND -> {
                    val next = !o.renkoSupertrend
                    syncIndicatorFlag(ChartIndicator.AI_RENKO_ST, next)
                    o.copy(renkoSupertrend = next)
                }
                OverlayKey.VOLUME -> {
                    val next = !o.volume
                    syncIndicatorFlag(ChartIndicator.VOLUME, next)
                    o.copy(volume = next)
                }
                OverlayKey.SMA_20 -> {
                    val next = !o.sma20
                    syncIndicatorFlag(ChartIndicator.SMA_20, next)
                    o.copy(sma20 = next)
                }
                OverlayKey.RED_BAR -> o.copy(redBar = !o.redBar)
                OverlayKey.FIRST_RED_RANGE -> o.copy(firstRedRange = !o.firstRedRange)
                OverlayKey.EMA_9_21 -> {
                    val next = !(o.ema921 || o.ema9 || o.ema21)
                    syncIndicatorFlag(ChartIndicator.EMA_9, next)
                    syncIndicatorFlag(ChartIndicator.EMA_21, next)
                    o.copy(ema9 = next, ema21 = next, ema921 = next)
                }
                OverlayKey.EMA_50_200 -> {
                    val next = !(o.ema50200 || o.ema50)
                    syncIndicatorFlag(ChartIndicator.EMA_50, next)
                    o.copy(ema50 = next, ema50200 = next)
                }
                OverlayKey.BOLLINGER -> {
                    val next = !o.bollinger
                    syncIndicatorFlag(ChartIndicator.BOLLINGER, next)
                    o.copy(bollinger = next)
                }
                OverlayKey.VWAP -> {
                    val next = !o.vwap
                    syncIndicatorFlag(ChartIndicator.VWAP, next)
                    o.copy(vwap = next)
                }
                OverlayKey.VWAP_BANDS -> o.copy(vwapBands = !o.vwapBands)
                OverlayKey.HTF -> o.copy(htfShadow = !o.htfShadow)
                OverlayKey.PIVOTS -> o.copy(pivots = !o.pivots)
                OverlayKey.SMC -> o.copy(smcZones = !o.smcZones)
                OverlayKey.LIQUIDITY -> o.copy(liquidity = !o.liquidity)
                OverlayKey.STRUCTURE -> o.copy(structure = !o.structure)
                OverlayKey.PD -> o.copy(premiumDiscount = !o.premiumDiscount)
                OverlayKey.VP -> o.copy(volumeProfile = !o.volumeProfile)
                OverlayKey.DIVERGENCE -> o.copy(divergences = !o.divergences)
                OverlayKey.SETUP -> o.copy(setupLevels = !o.setupLevels)
            }
        }
    }

    private fun syncIndicatorFlag(indicator: ChartIndicator, enabled: Boolean) {
        _activeIndicators.update { current ->
            if (enabled) current + indicator else current - indicator
        }
    }

    fun selectPattern(patternId: String?) {
        _interactive.update { cur ->
            val next = if (cur.selectedPatternId == patternId) null else patternId
            cur.copy(selectedPatternId = next)
        }
    }

    fun dismissPatternTooltip() {
        _interactive.update { it.copy(selectedPatternId = null) }
    }

    fun verifyPatternWithAi(pattern: DetectedChartPattern) {
        val current = uiState.value
        val analysis = current.analysis ?: return
        viewModelScope.launch {
            _patternAiStates.update { it + (pattern.id to AiUiState.Loading) }
            val res = aiMarketRepository.validateChartPattern(
                symbol = symbol,
                timeframeLabel = current.timeframe.label,
                instrument = current.instrument,
                pattern = pattern,
                recentCandles = analysis.candles.takeLast(20)
            )
            val next = res.fold(
                onSuccess = { AiUiState.Success(it) },
                onFailure = { AiUiState.Error(it.message ?: "AI pattern verification failed.") }
            )
            _patternAiStates.update { it + (pattern.id to next) }
        }
    }

    fun buildPatternOrderRoute(pattern: DetectedChartPattern): InstrumentDetailRoute {
        val scale = uiState.value.instrument?.tickSize?.scale()?.coerceAtLeast(2) ?: 2
        fun fmt(v: Double) = BigDecimal.valueOf(v).setScale(scale, java.math.RoundingMode.HALF_UP).toPlainString()
        val isLong = pattern.direction == SignalDirection.LONG
        val product = if (uiState.value.timeframe.isIntraday) ProductType.INTRADAY else ProductType.CARRY_FORWARD
        return InstrumentDetailRoute(
            symbol = symbol,
            prefillSide = if (isLong) OrderSide.BUY.name else OrderSide.SELL.name,
            prefillEntry = fmt(pattern.breakoutLevel),
            prefillSl = fmt(pattern.invalidationPrice),
            prefillTarget = fmt(pattern.targetPrice),
            prefillProduct = product.name,
            prefillValidity = if (product == ProductType.CARRY_FORWARD) ValidityType.GTT.name else ValidityType.DAY.name
        )
    }

    fun setLowerPane(pane: LowerPane) {
        _pane.value = pane
    }

    fun setFootprintColorPreset(preset: FootprintColorPreset) {
        _footprintPreset.value = preset
    }

    fun setChartEngine(mode: ChartEngineMode) {
        _interactive.update {
            it.copy(
                chartEngine = mode,
                measureMode = if (mode == ChartEngineMode.TRADINGVIEW) false else it.measureMode,
                measureStartIndex = if (mode == ChartEngineMode.TRADINGVIEW) null else it.measureStartIndex,
                measureEndIndex = if (mode == ChartEngineMode.TRADINGVIEW) null else it.measureEndIndex
            )
        }
        viewModelScope.launch {
            tradingPreferencesRepository.updateChartEngine(mode.name)
        }
    }

    fun setTvChartStyle(style: TvChartStyle) {
        _interactive.update { it.copy(tvChartStyle = style) }
    }

    fun toggleTvLogScale() {
        _interactive.update { it.copy(tvLogScale = !it.tvLogScale) }
    }

    fun toggleTvMagnetCrosshair() {
        _interactive.update { it.copy(tvMagnetCrosshair = !it.tvMagnetCrosshair) }
    }

    fun setRenkoBrickMultiplier(multiplier: Double) {
        val clamped = multiplier.coerceIn(0.30, 2.50)
        _interactive.update { it.copy(renkoConfig = it.renkoConfig.copy(brickSizeMultiplier = clamped)) }
        recomputeSoon()
    }

    fun setRenkoAtrSensitivity(sensitivity: Double) {
        val clamped = sensitivity.coerceIn(1.2, 4.5)
        _interactive.update { it.copy(renkoConfig = it.renkoConfig.copy(atrSensitivity = clamped)) }
        recomputeSoon()
    }

    fun setRenkoAtrPeriod(period: Int) {
        val clamped = period.coerceIn(5, 30)
        _interactive.update { it.copy(renkoConfig = it.renkoConfig.copy(atrPeriod = clamped)) }
        recomputeSoon()
    }

    fun toggleRenkoAdaptiveMode() {
        _interactive.update { it.copy(renkoConfig = it.renkoConfig.copy(adaptiveMode = !it.renkoConfig.adaptiveMode)) }
        recomputeSoon()
    }

    fun toggleRenkoPriceSource() {
        _interactive.update { current ->
            val next = if (current.renkoConfig.priceSource == RenkoPriceSource.CLOSE) {
                RenkoPriceSource.HLC3
            } else {
                RenkoPriceSource.CLOSE
            }
            current.copy(renkoConfig = current.renkoConfig.copy(priceSource = next))
        }
        recomputeSoon()
    }

    fun resetRenkoDefaults() {
        _interactive.update { it.copy(renkoConfig = AiRenkoConfig()) }
        recomputeSoon()
    }

    fun zoom(zoomIn: Boolean) {
        if (_interactive.value.chartEngine == ChartEngineMode.TRADINGVIEW) {
            _interactive.update {
                it.copy(
                    tvZoomCommandSeq = it.tvZoomCommandSeq + 1,
                    tvZoomDirection = if (zoomIn) 1 else -1
                )
            }
        } else {
            _visibleBars.update { bars ->
                (if (zoomIn) bars - 20 else bars + 20).coerceIn(25, 480)
            }
        }
    }

    fun zoomByScale(scaleFactor: Float) {
        if (scaleFactor <= 0f || !scaleFactor.isFinite()) return
        _visibleBars.update { bars ->
            (bars / scaleFactor).toInt().coerceIn(25, 480)
        }
    }

    fun panByBars(deltaBars: Int, totalCandles: Int) {
        val maxPan = (totalCandles - _visibleBars.value).coerceAtLeast(0)
        _pan.update { cur -> (cur + deltaBars).coerceIn(0, maxPan) }
    }

    fun setPan(bars: Int) {
        _pan.value = bars.coerceAtLeast(0)
    }

    fun toggleExpanded() {
        _interactive.update { it.copy(isExpanded = !it.isExpanded) }
    }

    fun toggleMeasureMode() {
        _interactive.update {
            if (it.measureMode) it.copy(measureMode = false, measureStartIndex = null, measureEndIndex = null)
            else it.copy(measureMode = true, measureStartIndex = null, measureEndIndex = null)
        }
    }

    fun onMeasureTap(candleIndex: Int) {
        _interactive.update { st ->
            when {
                st.measureStartIndex == null -> st.copy(measureStartIndex = candleIndex, measureEndIndex = candleIndex)
                st.measureEndIndex == null || st.measureEndIndex == st.measureStartIndex -> st.copy(measureEndIndex = candleIndex)
                else -> st.copy(measureStartIndex = candleIndex, measureEndIndex = candleIndex)
            }
        }
    }

    fun clearMeasure() {
        _interactive.update { it.copy(measureStartIndex = null, measureEndIndex = null) }
    }

    fun setRiskPercent(percent: Double) {
        _riskPercent.value = percent.coerceIn(0.1, 5.0)
    }

    fun reloadHistory() = startRefreshLoop(loadHistoryFirst = true, force = true)

    /** Builds a prefilled order ticket for a triggered/pending setup at the chosen R multiple. */
    fun buildOrderRoute(setup: EmaCrossSetup, ratio: Double): InstrumentDetailRoute? {
        val isLong = setup.direction == SignalDirection.LONG
        val entry = setup.entry ?: setup.triggerLevel
        val sl = setup.stopLoss ?: (setup.retestExtreme ?: return null)
        val risk = kotlin.math.abs(entry - sl)
        if (risk <= 0.0) return null
        val target = if (isLong) entry + risk * ratio else entry - risk * ratio
        if (target <= 0.0) return null
        val product = if (setup.style.strategy.prefersCarryForward) ProductType.CARRY_FORWARD else ProductType.INTRADAY
        val scale = uiState.value.instrument?.tickSize?.scale()?.coerceAtLeast(2) ?: 2
        fun fmt(v: Double) = BigDecimal.valueOf(v).setScale(scale, java.math.RoundingMode.HALF_UP).toPlainString()
        return InstrumentDetailRoute(
            symbol = symbol,
            prefillSide = if (isLong) OrderSide.BUY.name else OrderSide.SELL.name,
            prefillEntry = fmt(entry),
            prefillSl = fmt(sl),
            prefillTarget = fmt(target),
            prefillProduct = product.name,
            prefillValidity = if (product == ProductType.CARRY_FORWARD) ValidityType.GTT.name else ValidityType.DAY.name
        )
    }

    /** Fixed-fractional quantity for a setup using the account's available margin as capital. */
    fun suggestedQuantity(setup: EmaCrossSetup): Int {
        val state = uiState.value
        val inst = state.instrument ?: return 0
        val entry = setup.entry ?: setup.triggerLevel
        val sl = setup.stopLoss ?: setup.retestExtreme ?: return 0
        return AdvancedIndicators.positionSizeForRisk(
            capital = state.accountCapital.toDouble(),
            riskPercent = state.riskPercent,
            entry = entry,
            stopLoss = sl,
            lotSize = inst.lotSize
        )
    }

    private fun recomputeSoon() {
        viewModelScope.launch { recompute() }
    }

    private fun startRefreshLoop(loadHistoryFirst: Boolean, force: Boolean = false) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            if (loadHistoryFirst) {
                _loading.value = true
                val tf = _timeframe.value
                val res = signalRepository.loadHistory(symbol, tf, force = force)
                val htf = _htf.value
                // AMD frames need hourly+ history as well.
                listOf(Timeframe.H1, Timeframe.H4, Timeframe.D1).forEach { frame ->
                    if (frame != tf) signalRepository.loadHistory(symbol, frame)
                }
                if (htf != null && htf != tf) signalRepository.loadHistory(symbol, htf)
                _historyNote.value = when {
                    signalRepository.hasRealHistory(symbol, tf) -> "Real exchange history + live ticks"
                    res.isFailure -> "Simulated warm-up history (${res.exceptionOrNull()?.message ?: "no history source"}) + live ticks"
                    else -> "Live-built candles"
                }
                _loading.value = false
            }
            while (isActive) {
                recompute()
                delay(REFRESH_MS)
            }
        }
    }

    private suspend fun recompute() {
        val tf = _timeframe.value
        val htf = _htf.value
        val segment: MarketSegment? = signalRepository.getInstrumentSnapshot(symbol)?.segment
        val candles = signalRepository.getRecentCandles(symbol, tf)
        val h1 = signalRepository.getRecentCandles(symbol, Timeframe.H1)
        val h4 = signalRepository.getRecentCandles(symbol, Timeframe.H4)
        val d1 = signalRepository.getRecentCandles(symbol, Timeframe.D1)
        val ltfs = listOf(Timeframe.M1, Timeframe.M3, Timeframe.M5, Timeframe.M15).associateWith {
            signalRepository.getRecentCandles(symbol, it)
        }
        val renkoCfg = _interactive.value.renkoConfig
        val instrumentSnapshot = signalRepository.getInstrumentSnapshot(symbol)
        val liveTrades = orderflowTapeRepository.tradesFor(symbol).value
        val visibleLimit = _visibleBars.value
        val computed = withContext(Dispatchers.Default) {
            val analysis = runCatching {
                if (candles.size >= 30) {
                    MarketAnalyzer.analyze(
                        candles = candles,
                        timeframe = tf,
                        segment = segment,
                        higherTimeframe = htf,
                        renkoConfig = renkoCfg
                    )
                } else null
            }.getOrNull()
            val amd = listOf(Timeframe.H1 to h1, Timeframe.H4 to h4, Timeframe.D1 to d1)
                .filter { it.second.size >= 10 }
                .mapNotNull { (frame, list) -> runCatching { FrameAmd(frame, SmcAnalyzer.amd(list, frame, segment)) }.getOrNull() }
            val mdr = ltfs.entries
                .filter { it.value.size >= 30 }
                .mapNotNull { (frame, list) ->
                    runCatching {
                        val swings = AdvancedIndicators.swingPoints(list, 3, 3)
                        val atr = TechnicalIndicators.atr(list, 14)
                        val avgAtr = atr.filterNotNull().takeLast(50).average().takeIf { !it.isNaN() && it > 0.0 }
                            ?: list.takeLast(20).map { it.high - it.low }.average()
                        val fvgs = SmcAnalyzer.fairValueGaps(list, avgAtr * 0.1)
                        FrameMdr(frame, SmcAnalyzer.mdr(list, swings, fvgs, atr, segment, avgAtr))
                    }.getOrNull()
                }
            val visibleCandles = candles.takeLast(visibleLimit.coerceAtLeast(30))
            val orderflowComputed = runCatching {
                val priceScale = instrumentSnapshot?.tickSize?.scale()?.coerceIn(2, 4) ?: 2
                val priceStep = FootprintAggregator.suggestPriceStep(visibleCandles, instrumentSnapshot?.tickSize)
                val candleFootprints = FootprintAggregator.aggregateFromCandles(
                    candles = visibleCandles.takeLast(30),
                    priceStep = priceStep,
                    segment = segment
                )
                val liveTradeFootprints = if (liveTrades.isNotEmpty() && segment != null && orderflowTapeRepository.hasTickFeed(segment)) {
                    FootprintAggregator.aggregateTrades(
                        trades = liveTrades,
                        timeframe = tf,
                        priceStep = priceStep,
                        segment = segment
                    )
                } else {
                    emptyList()
                }
                val mergedFootprints = if (liveTradeFootprints.isEmpty()) {
                    candleFootprints
                } else {
                    val liveByStart = liveTradeFootprints.associateBy { it.barStartMillis }
                    val merged = (candleFootprints.filter { it.barStartMillis !in liveByStart } + liveTradeFootprints)
                        .sortedBy { it.barStartMillis }
                    merged
                }
                val deltaCvd = OrderflowDeltaEngine.computeFromCandles(visibleCandles, segment)
                val volumeProfile = ProfileCalculator.computeVolumeProfile(
                    candles = visibleCandles,
                    binCount = 18,
                    priceScale = priceScale
                )
                val marketProfile = ProfileCalculator.computeMarketProfileTpo(
                    candles = visibleCandles,
                    rowCount = 18,
                    priceScale = priceScale
                )
                val powerTrades = PowerTradesDetector.detect(
                    candles = visibleCandles,
                    priceScale = priceScale
                )
                val isEstimated = mergedFootprints.any { it.isAggressorEstimated } ||
                    deltaCvd.any { it.isEstimated }
                OrderflowComputed(
                    footprintBars = mergedFootprints,
                    deltaCvdSeries = deltaCvd,
                    volumeProfile = volumeProfile,
                    marketProfile = marketProfile,
                    powerTrades = powerTrades,
                    isEstimated = isEstimated
                )
            }.getOrDefault(OrderflowComputed())

            val livePcr = _optionChainModal.value.snapshot?.pcr
            val gvSegment = when {
                instrumentSnapshot?.type == InstrumentType.OPTIONS &&
                    (symbol.contains("NIFTY", ignoreCase = true) || symbol.contains("SENSEX", ignoreCase = true)) ->
                    GrowthvistaSegment.INDEX_OPTIONS
                instrumentSnapshot?.type == InstrumentType.OPTIONS -> GrowthvistaSegment.STOCK_OPTIONS
                instrumentSnapshot?.type == InstrumentType.FUTURES &&
                    (symbol.contains("NIFTY", ignoreCase = true) || symbol.contains("SENSEX", ignoreCase = true)) ->
                    GrowthvistaSegment.INDEX_FUTURES
                instrumentSnapshot?.type == InstrumentType.FUTURES -> GrowthvistaSegment.STOCK_FUTURES
                else -> GrowthvistaSegment.CASH_EQUITY
            }
            val confluence = runCatching {
                GrowthvistaConfluenceEngine.evaluateConfluence(
                    symbol = symbol,
                    candles = candles,
                    spotPcr = livePcr
                )
            }.getOrNull()
            val gvSignal = runCatching {
                GrowthvistaStrategyEngine.evaluate(
                    symbol = symbol,
                    segment = gvSegment,
                    candles = candles,
                    spotPcr = livePcr
                )
            }.getOrNull()

            ComputedFrame(
                analysis = analysis,
                amd = amd,
                mdr = mdr,
                orderflow = orderflowComputed,
                growthvistaConfluence = confluence,
                growthvistaSignal = gvSignal
            )
        }
        _computed.value = computed
    }

    private data class ViewSettings(
        val tf: Timeframe,
        val htf: Timeframe?,
        val overlays: ChartOverlays,
        val pane: LowerPane,
        val bars: Int
    )

    private data class InteractiveChartState(
        val isExpanded: Boolean = false,
        val measureMode: Boolean = false,
        val measureStartIndex: Int? = null,
        val measureEndIndex: Int? = null,
        val chartEngine: ChartEngineMode = ChartEngineMode.CANVAS,
        val tvChartStyle: TvChartStyle = TvChartStyle.CANDLES,
        val tvLogScale: Boolean = false,
        val tvMagnetCrosshair: Boolean = true,
        val tvZoomCommandSeq: Int = 0,
        val tvZoomDirection: Int = 0,
        val renkoConfig: AiRenkoConfig = AiRenkoConfig(),
        val selectedPatternId: String? = null
    )

    private data class StatusBits(
        val pan: Int,
        val loading: Boolean,
        val note: String,
        val risk: Double,
        val interactive: InteractiveChartState
    )

    private data class LiveOrderflowStreams(
        val depthSnapshot: DepthSnapshot?,
        val capabilities: Map<MarketSegment, DepthCapability>,
        val recentTrades: List<OrderflowTradeEvent>,
        val footprintPreset: FootprintColorPreset
    )

    companion object {
        private const val REFRESH_MS = 4_000L
    }
}
