package com.example.ui.screens.chart

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.ai.AiConnectionStatus
import com.example.data.ai.AiMarketRepository
import com.example.data.alerts.AlertTriggerKind
import com.example.data.alerts.PriceAlert
import com.example.data.alerts.PriceAlertCondition
import com.example.data.alerts.PriceAlertRepository
import com.example.data.alerts.TriggeredPriceAlertEvent
import com.example.data.cache.PriceFreshness
import com.example.data.iceberg.IcebergOrderStore
import com.example.data.repository.MarketDataRepository
import com.example.domain.iceberg.DetectedIcebergMarker
import com.example.domain.iceberg.DomDepthSnapshot
import com.example.domain.iceberg.IcebergOrder
import com.example.domain.iceberg.IcebergOrderEngine
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.SignalRepository
import com.example.domain.analysis.AdvancedIndicators
import com.example.domain.analysis.AiRenkoConfig
import com.example.domain.analysis.AmdState
import com.example.domain.analysis.ChartAnalysis
import com.example.domain.analysis.DetectedChartPattern
import com.example.domain.analysis.EmaCrossSetup
import com.example.domain.analysis.FootprintConfig
import com.example.domain.analysis.FootprintDisplayMode
import com.example.domain.analysis.MarketAnalyzer
import com.example.domain.analysis.MdrState
import com.example.domain.analysis.RenkoPriceSource
import android.media.AudioManager
import android.media.ToneGenerator
import com.example.data.notifications.TradeNotificationManager
import com.example.domain.analysis.SmcAnalyzer
import com.example.domain.analysis.VwapAlertEvent
import com.example.domain.analysis.VwapAssetGroup
import com.example.domain.analysis.VwapBacktestEngine
import com.example.domain.analysis.VwapBacktestReport
import com.example.domain.analysis.VwapBandsConfig
import com.example.domain.analysis.VwapBandsPreferences
import com.example.domain.analysis.CandleFamilyBacktestStats
import com.example.domain.analysis.VwapCandlestickConfluenceEngine
import com.example.domain.analysis.VwapConfirmedCandleSignal
import com.example.domain.analysis.VwapExecutionPlan
import com.example.domain.analysis.VwapOptionChainConfluenceMapper
import com.example.domain.analysis.VwapPriceSource
import com.example.domain.analysis.VwapScanRow
import com.example.domain.analysis.VwapWallConfluenceResult
import com.example.domain.analysis.VwapWatchlistScanner
import com.example.domain.chart.BarReplayEngine
import com.example.domain.chart.BarReplayState
import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.ChartIndicator
import com.example.domain.chart.ChartIndicatorPreset
import com.example.domain.chart.EngineeredLiquidityAnalyzer
import com.example.domain.chart.EngineeredLiquidityOverlay
import com.example.domain.chart.FibonacciLevels
import com.example.domain.chart.LiquidityDeltaProfilerConfig
import com.example.domain.chart.LiquidityDeltaProfilerEngine
import com.example.domain.chart.LiquidityDeltaProfilerResult
import com.example.domain.chart.PivotLevelsCalculator
import com.example.domain.chart.Range26Calculator
import com.example.domain.chart.Range26Result
import com.example.domain.chart.ReplaySpeed
import com.example.domain.chart.TrendikaterrTtcEngine
import com.example.domain.chart.TrendikaterrTtcResult
import com.example.domain.depth.DepthCapability
import com.example.domain.depth.DepthSnapshot
import com.example.domain.depth.MarketDepthRepository
import com.example.domain.engine.OptionLegQuote
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.Order
import com.example.domain.model.OrderPlacementRequest
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderStatus
import com.example.domain.model.OrderType
import com.example.domain.model.Position
import com.example.domain.model.ProductType
import com.example.domain.model.RiskInputMode
import com.example.domain.model.TrailMode
import com.example.domain.model.ValidityType
import com.example.domain.options.OptionChainEligibility
import com.example.domain.options.SeededOptionChainGenerator
import com.example.domain.orderflow.AmdFrvpDeltaEngine
import com.example.domain.orderflow.AmdPocAnalysis
import com.example.domain.orderflow.AmdRangeAnchorMode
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
import com.example.domain.orderflow.WhalePivotAnalysis
import com.example.domain.orderflow.WhalePivotDeltaFlipEngine
import com.example.domain.pattern.OteFibonacciAnalyzer
import com.example.domain.pattern.OteFibonacciEvaluation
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.domain.zones.MtfaEngine
import com.example.domain.zones.MtfaPreset
import com.example.domain.zones.MtfaReport
import com.example.domain.zones.MtfaSide
import java.math.BigDecimal
import java.math.RoundingMode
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
    val firstRedRange: Boolean = false,
    val amdFrvpDelta: Boolean = true,
    val deltaProfile: Boolean = true,
    val camarillaLevels: Boolean = false,
    val fibonacciLevels: Boolean = false,
    val engineeredLiquidity: Boolean = false,
    val trendikaterrTtc: Boolean = false,
    val liquidityDeltaProfiler: Boolean = false,
    val oteFib: Boolean = false,
    val range26: Boolean = false,
    val vwapProBands: Boolean = false,
    val halfTrendEngine: Boolean = false,
    val luxyUtGodMode: Boolean = false,
    val trendTargetRibbon: Boolean = false,
    val selfAwareTrend: Boolean = false,
    val precisionSniper: Boolean = false,
    val sessionVolumeProfile: Boolean = false,
    val volumeFootprintDelta: Boolean = false,
    val insideBarPro: Boolean = false,
    val fiveEmaReversal: Boolean = false,
    val fvgIfvgPro: Boolean = false,
    val liquiditySweepPro: Boolean = false,
    val volumeHeatmap: Boolean = false,
    val deltaHeatmap: Boolean = false,
    val liquidity6Types: Boolean = false,
    val smcPlaybook: Boolean = false,
    val multiTfVp: Boolean = false,
    val doublePoc: Boolean = false,
    val cvdVwapTrap: Boolean = false,
    val mmcConcepts: Boolean = false,
    val zonexScanners: Boolean = false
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
            stochastic = preset.isEnabled(ChartIndicator.STOCHASTIC),
            pivots = preset.isEnabled(ChartIndicator.PIVOTS),
            camarillaLevels = preset.isEnabled(ChartIndicator.CAMARILLA_LEVELS),
            fibonacciLevels = preset.isEnabled(ChartIndicator.FIBONACCI_LEVELS),
            engineeredLiquidity = preset.isEnabled(ChartIndicator.ENGINEERED_LIQUIDITY),
            trendikaterrTtc = preset.isEnabled(ChartIndicator.TRENDIKATERR_TTC),
            liquidityDeltaProfiler = preset.isEnabled(ChartIndicator.LIQUIDITY_DELTA_PROFILER),
            oteFib = preset.isEnabled(ChartIndicator.OTE_FIB),
            range26 = preset.isEnabled(ChartIndicator.RANGE_2_6),
            vwapProBands = preset.isEnabled(ChartIndicator.VWAP_PRO_BANDS),
            halfTrendEngine = preset.isEnabled(ChartIndicator.HALF_TREND_ENGINE),
            luxyUtGodMode = preset.isEnabled(ChartIndicator.LUXY_UT_GOD_MODE),
            trendTargetRibbon = preset.isEnabled(ChartIndicator.TREND_TARGET_RIBBON),
            selfAwareTrend = preset.isEnabled(ChartIndicator.SELF_AWARE_TREND),
            precisionSniper = preset.isEnabled(ChartIndicator.PRECISION_SNIPER),
            sessionVolumeProfile = preset.isEnabled(ChartIndicator.SESSION_VOLUME_PROFILE),
            volumeFootprintDelta = preset.isEnabled(ChartIndicator.VOLUME_FOOTPRINT_DELTA),
            insideBarPro = preset.isEnabled(ChartIndicator.INSIDE_BAR_PRO),
            fiveEmaReversal = preset.isEnabled(ChartIndicator.FIVE_EMA_REVERSAL),
            fvgIfvgPro = preset.isEnabled(ChartIndicator.FVG_IFVG_PRO),
            liquiditySweepPro = preset.isEnabled(ChartIndicator.LIQUIDITY_SWEEP_PRO),
            volumeProfile = preset.isEnabled(ChartIndicator.VOLUME_PROFILE),
            deltaProfile = preset.isEnabled(ChartIndicator.DELTA_PROFILE),
            volumeHeatmap = preset.isEnabled(ChartIndicator.VOLUME_HEATMAP),
            deltaHeatmap = preset.isEnabled(ChartIndicator.DELTA_HEATMAP),
            liquidity6Types = preset.isEnabled(ChartIndicator.LIQUIDITY_6_TYPES),
            smcPlaybook = preset.isEnabled(ChartIndicator.SMC_PLAYBOOK),
            multiTfVp = preset.isEnabled(ChartIndicator.MULTI_TF_VP),
            doublePoc = preset.isEnabled(ChartIndicator.DOUBLE_POC),
            cvdVwapTrap = preset.isEnabled(ChartIndicator.CVD_VWAP_TRAP),
            mmcConcepts = preset.isEnabled(ChartIndicator.MMC_CONCEPTS),
            zonexScanners = preset.isEnabled(ChartIndicator.ZONEX_SCANNERS)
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
    SETUP("Setup Levels"),
    AMD_FRVP_DELTA("AMD + FRVP"),
    DELTA_PROFILE("Delta Profile"),
    CAMARILLA("Camarilla"),
    FIBONACCI("Fibonacci"),
    ENGINEERED_LIQUIDITY("Eng. Liquidity"),
    TRENDIKATERR_TTC("Trendikaterr 11 EMA"),
    LIQUIDITY_DELTA_PROFILER("Uni Liq-Delta + HTF v6"),
    OTE_FIB("OTE Fib 5m"),
    RANGE_2_6("2.6 Range"),
    VWAP_PRO_BANDS("VWAP Bands Pro"),
    HALF_TREND_ENGINE("HalfTrend"),
    LUXY_UT_GOD_MODE("Luxy UT"),
    TREND_TARGET_RIBBON("Target Ribbon"),
    SELF_AWARE_TREND("Self-Aware ST"),
    PRECISION_SNIPER("Precision Sniper"),
    SESSION_VOLUME_PROFILE("Session VP"),
    VOLUME_FOOTPRINT_DELTA("Footprint+Δ"),
    INSIDE_BAR_PRO("Inside Bar Pro"),
    FIVE_EMA_REVERSAL("5 EMA 15m"),
    FVG_IFVG_PRO("FVG + IFVG"),
    LIQUIDITY_SWEEP_PRO("Sweep No-50/50"),
    VOLUME_HEATMAP("Vol Heatmap"),
    DELTA_HEATMAP("Δ Heatmap"),
    LIQUIDITY_6_TYPES("6-Type Liq"),
    SMC_PLAYBOOK("SMC Playbook"),
    MULTI_TF_VP("HTF VP"),
    DOUBLE_POC("2×POC"),
    CVD_VWAP_TRAP("CVD Trap"),
    MMC_CONCEPTS("MMC"),
    ZONEX_SCANNERS("Zonex")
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

data class VwapScannerUiState(
    val isOpen: Boolean = false,
    val isScanning: Boolean = false,
    val selectedGroup: VwapAssetGroup? = null,
    val rows: List<VwapScanRow> = emptyList(),
    val lastScannedAtMillis: Long = 0L
)

private data class VwapUiBundle(
    val prefs: VwapBandsPreferences,
    val alertFeed: List<VwapAlertEvent>,
    val scanner: VwapScannerUiState
)

data class ChartUiState(
    val symbol: String = "",
    val instrument: Instrument? = null,
    val priceFreshness: PriceFreshness = PriceFreshness.LIVE,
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
    val vwapBandsConfig: VwapBandsConfig = VwapBandsConfig(),
    val footprintConfig: FootprintConfig = FootprintConfig(),
    val vwapBandsPreferences: VwapBandsPreferences = VwapBandsPreferences.DEFAULT,
    val vwapBacktestReport: VwapBacktestReport = VwapBacktestReport(),
    val vwapWallConfluence: VwapWallConfluenceResult? = null,
    val confirmedCandleSignals: List<VwapConfirmedCandleSignal> = emptyList(),
    val candleFamilyBacktest: List<CandleFamilyBacktestStats> = emptyList(),
    val vwapAlertFeed: List<VwapAlertEvent> = emptyList(),
    val vwapScannerState: VwapScannerUiState = VwapScannerUiState(),
    val selectedPattern: DetectedChartPattern? = null,
    val selectedPatternAiState: AiUiState<AiSignalSecondOpinion> = AiUiState.Idle,
    val selectedZonexSetup: com.example.domain.zonex.ZonexChartSetup? = null,
    val aiChartState: AiUiState<AiSignalSecondOpinion> = AiUiState.Idle,
    val aiConnectionStatus: AiConnectionStatus = AiConnectionStatus(),
    val orderflow: OrderflowSnapshot = OrderflowSnapshot(),
    val footprintColorPreset: FootprintColorPreset = FootprintColorPreset.DELTA_INTENSITY,
    val isAnalyticalMode: Boolean = false,
    val showConfluenceSidePanel: Boolean = false,
    val growthvistaConfluence: GrowthvistaConfluenceSnapshot? = null,
    val growthvistaSignal: GrowthvistaSignal? = null,
    val optionChainModal: OptionChainModalState = OptionChainModalState(),
    val modalStatusMessage: String? = null,
    val spotIndices: List<Instrument> = emptyList(),
    val quickWatchlistSymbols: List<Instrument> = emptyList(),
    val openPosition: Position? = null,
    val pendingOrders: List<Order> = emptyList(),
    val tradeOnChart: TradeOnChartState = TradeOnChartState(expanded = true),
    val indicesStopChart: IndicesStopChartState = IndicesStopChartState(),
    val selectedPanelTab: ChartPanelTab = ChartPanelTab.CHART,
    val instrumentPerformance: InstrumentJournalPerformance = InstrumentJournalPerformance(),
    val amdPocAnalysis: AmdPocAnalysis? = null,
    val amdAnchorMode: AmdRangeAnchorMode = AmdRangeAnchorMode.AUTO_ACCUMULATION,
    val amdRowCount: Int = 28,
    val amdDeltaVetoEnabled: Boolean = true,
    val camarillaLevels: CamarillaLevels? = null,
    val fibonacciLevels: FibonacciLevels? = null,
    val engineeredLiquidity: EngineeredLiquidityOverlay? = null,
    val trendikaterrTtc: TrendikaterrTtcResult? = null,
    val liquidityProfilerConfig: LiquidityDeltaProfilerConfig = LiquidityDeltaProfilerConfig(),
    val liquidityDeltaProfiler: LiquidityDeltaProfilerResult? = null,
    val oteFibEvaluation: OteFibonacciEvaluation? = null,
    val range26Result: Range26Result? = null,
    val replayState: BarReplayState = BarReplayState(),
    val replaySpeed: ReplaySpeed = ReplaySpeed.NORMAL,
    val priceAlerts: List<PriceAlert> = emptyList(),
    val triggeredAlertBanner: TriggeredPriceAlertEvent? = null,
    val recentlyCrossedAlertIds: Set<String> = emptySet(),
    val hasNotificationPermission: Boolean = true
)

private data class OrderflowComputed(
    val footprintBars: List<FootprintBar> = emptyList(),
    val deltaCvdSeries: List<DeltaCvdPoint> = emptyList(),
    val volumeProfile: VolumeProfileResult = VolumeProfileResult.EMPTY,
    val marketProfile: MarketProfileResult = MarketProfileResult.EMPTY,
    val powerTrades: List<PowerTradeBar> = emptyList(),
    val whalePivotAnalysis: WhalePivotAnalysis = WhalePivotAnalysis.EMPTY,
    val isEstimated: Boolean = true
)

private data class ComputedFrame(
    val analysis: ChartAnalysis?,
    val amd: List<FrameAmd>,
    val mdr: List<FrameMdr>,
    val orderflow: OrderflowComputed = OrderflowComputed(),
    val growthvistaConfluence: GrowthvistaConfluenceSnapshot? = null,
    val growthvistaSignal: GrowthvistaSignal? = null,
    val amdPocAnalysis: AmdPocAnalysis? = null,
    val camarillaLevels: CamarillaLevels? = null,
    val fibonacciLevels: FibonacciLevels? = null,
    val engineeredLiquidity: EngineeredLiquidityOverlay? = null,
    val trendikaterrTtc: TrendikaterrTtcResult? = null,
    val liquidityDeltaProfiler: LiquidityDeltaProfilerResult? = null,
    val oteFibEvaluation: OteFibonacciEvaluation? = null,
    val range26Result: Range26Result? = null,
    val vwapBacktestReport: VwapBacktestReport = VwapBacktestReport(),
    val vwapWallConfluence: VwapWallConfluenceResult? = null,
    val confirmedCandleSignals: List<VwapConfirmedCandleSignal> = emptyList(),
    val candleFamilyBacktest: List<CandleFamilyBacktestStats> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ChartViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketDataRepository: MarketDataRepository,
    private val tradingRepository: TradingRepository,
    private val tradingPreferencesRepository: TradingPreferencesRepository,
    private val signalRepository: SignalRepository,
    private val aiMarketRepository: AiMarketRepository,
    private val marketDepthRepository: MarketDepthRepository,
    private val orderflowTapeRepository: OrderflowTapeRepository,
    private val priceAlertRepository: PriceAlertRepository,
    private val icebergOrderStore: IcebergOrderStore,
    private val tradeNotificationManager: TradeNotificationManager
) : ViewModel() {

    val detectedIcebergsBySymbol: StateFlow<Map<String, List<DetectedIcebergMarker>>> =
        icebergOrderStore.detectedBySymbol
    val icebergOrders: StateFlow<List<IcebergOrder>> = icebergOrderStore.orders

    fun ensureIcebergsForCurrentSymbol(referencePrice: Double, vwap: Double?, pdh: Double?, pdl: Double?, tickSize: Double, lotSize: Int) {
        if (referencePrice <= 0.0) return
        viewModelScope.launch {
            icebergOrderStore.ensureIcebergsForSymbol(
                symbol = _symbol.value,
                referencePrice = referencePrice,
                vwap = vwap,
                pdh = pdh,
                pdl = pdl,
                tickSize = tickSize,
                lotSize = lotSize
            )
        }
    }

    fun simulateIcebergAbsorptionHit(currentPrice: Double, tickSize: Double, lotSize: Int) {
        val sym = _symbol.value
        val activeMarkers = icebergOrderStore.detectedBySymbol.value[sym.uppercase()].orEmpty()
        val targetMarker = activeMarkers.firstOrNull { it.status == com.example.domain.iceberg.DetectedIcebergStatus.ACTIVE }
        val hitPrice = targetMarker?.priceLevel ?: currentPrice
        val hitVol = (targetMarker?.displayedSize ?: (lotSize.coerceAtLeast(1).toLong() * 50L))
        viewModelScope.launch {
            icebergOrderStore.simulateMarketTick(sym, hitPrice, hitVol, tickSize)
        }
    }

    fun respawnIcebergWalls(referencePrice: Double, vwap: Double?, pdh: Double?, pdl: Double?, tickSize: Double, lotSize: Int) {
        if (referencePrice <= 0.0) return
        viewModelScope.launch {
            icebergOrderStore.respawnInstitutionalIcebergs(
                symbol = _symbol.value,
                referencePrice = referencePrice,
                vwap = vwap,
                pdh = pdh,
                pdl = pdl,
                tickSize = tickSize,
                lotSize = lotSize
            )
        }
    }

    fun buildDomSnapshot(depth: Int, midPrice: Double, tickSize: Double): DomDepthSnapshot {
        val sym = _symbol.value
        val markers = icebergOrderStore.detectedBySymbol.value[sym.uppercase()].orEmpty()
        return IcebergOrderEngine.buildDomLadder(
            symbol = sym,
            midPrice = midPrice,
            tickSize = tickSize,
            depth = depth,
            markers = markers,
            userOrders = icebergOrderStore.orders.value
        )
    }

    private val route = savedStateHandle.toRoute<ChartRoute>()
    private val _symbol = MutableStateFlow(route.symbol)
    val symbol: String get() = _symbol.value

    private val _timeframe = MutableStateFlow(
        route.timeframe?.let { name -> Timeframe.entries.firstOrNull { it.name == name } } ?: Timeframe.M5
    )
    private val initialIndicatorSet: Set<ChartIndicator> =
        if (route.analyticalMode) ChartIndicatorPreset.GROWTHVISTA_ANALYTICAL_ENABLED
        else ChartIndicatorPreset.DEFAULT_ENABLED
    private val _overlays = MutableStateFlow(ChartOverlays.fromPreset(ChartIndicatorPreset(initialIndicatorSet)))
    private val _htf = MutableStateFlow(
        if (_overlays.value.htfShadow) _timeframe.value.higherTimeframes.firstOrNull() else null
    )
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
    private val _tradeOnChart = MutableStateFlow(TradeOnChartState(expanded = true))
    private val _indicesStopChart = MutableStateFlow(IndicesStopChartState())
    private val _selectedPanelTab = MutableStateFlow(ChartPanelTab.CHART)
    private val _replayState = MutableStateFlow(BarReplayState())
    private val _replaySpeed = MutableStateFlow(ReplaySpeed.NORMAL)
    private val _triggeredAlertBanner = MutableStateFlow<TriggeredPriceAlertEvent?>(null)
    private val _recentlyCrossedAlertIds = MutableStateFlow<Set<String>>(emptySet())
    private val _vwapBandsPrefs = MutableStateFlow(VwapBandsPreferences.DEFAULT)
    private val _vwapAlertFeed = MutableStateFlow<List<VwapAlertEvent>>(emptyList())
    private val _vwapScannerState = MutableStateFlow(VwapScannerUiState())
    private val dispatchedVwapAlertKeys = java.util.Collections.synchronizedSet(HashSet<String>())
    private var lastVwapPrefetchUnderlying: String? = null
    private val allInstrumentsState: StateFlow<List<Instrument>> = marketDataRepository.instruments.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyList()
    )

    private val isRecomputing = java.util.concurrent.atomic.AtomicBoolean(false)
    private var refreshJob: Job? = null
    private var optionChainJob: Job? = null
    private var stopChartJob: Job? = null
    private var replayPlayJob: Job? = null
    private var alertBannerJob: Job? = null

    private val viewSettings = combine(_timeframe, _htf, _overlays, _pane, _visibleBars) { tf, htf, ov, pane, bars ->
        ViewSettings(tf, htf, ov, pane, bars)
    }

    private val baseStatusFlow = combine(_pan, _loading, _historyNote, _riskPercent, _interactive) { pan, loading, note, risk, inter ->
        BaseStatusBits(pan, loading, note, risk, inter)
    }

    private val statusFlow = combine(baseStatusFlow, _replayState, _replaySpeed) { base, replay, speed ->
        StatusBits(base.pan, base.loading, base.note, base.risk, base.interactive, replay, speed)
    }

    private val aiFlow = combine(_aiChartState, aiMarketRepository.connectionStatus, _patternAiStates) { aiState, conn, patMap ->
        Triple(aiState, conn, patMap)
    }

    private val presetFlow = combine(_activeIndicators, _savedDefaultPreset, _presetSavedFeedback) { active, saved, fb ->
        Triple(active, saved, fb)
    }

    private val activeInstrumentFlow = _symbol.flatMapLatest { sym ->
        marketDataRepository.observeInstrument(sym)
    }

    private val liveOrderflowStreams = combine(
        _symbol.flatMapLatest { sym ->
            marketDepthRepository.depthFor(sym).onStart { emit(DepthSnapshot(sym, emptyList(), emptyList())) }
        },
        marketDepthRepository.observeCapabilities(),
        _symbol.flatMapLatest { sym -> orderflowTapeRepository.tradesFor(sym) },
        _footprintPreset
    ) { depthSnap, caps, trades, fpPreset ->
        LiveOrderflowStreams(
            depthSnapshot = depthSnap.takeIf { it.bids.isNotEmpty() || it.asks.isNotEmpty() },
            capabilities = caps,
            recentTrades = trades,
            footprintPreset = fpPreset
        )
    }

    private val spotIndexSymbolSet = SPOT_INDEX_SYMBOLS.toSet()

    private val spotIndexInstrumentsFlow = marketDataRepository.instruments
        .map { allInsts ->
            val bySym = HashMap<String, Instrument>(spotIndexSymbolSet.size)
            for (inst in allInsts) {
                val upper = inst.symbol.uppercase()
                if (upper in spotIndexSymbolSet) {
                    bySym[upper] = inst
                }
            }
            SPOT_INDEX_SYMBOLS.mapNotNull { bySym[it] }
        }
        .distinctUntilChanged()

    private val quickWatchlistFlow = marketDataRepository.instruments
        .map { allInsts ->
            val priority = listOf("RELIANCE", "HDFCBANK", "ICICIBANK", "TCS", "INFY", "SBIN", "TATAMOTORS", "BTCUSDT", "ETHUSDT")
            val bySym = allInsts.associateBy { it.symbol.uppercase() }
            val prioritized = priority.mapNotNull { bySym[it] }
            val extra = allInsts.filter { it.symbol.uppercase() !in spotIndexSymbolSet && it.symbol.uppercase() !in priority }
                .take(8)
            (prioritized + extra).distinctBy { it.symbol }.take(12)
        }
        .distinctUntilChanged()

    private val tradeOnChartBundleFlow = combine(
        _symbol,
        spotIndexInstrumentsFlow,
        quickWatchlistFlow,
        tradingRepository.positions,
        tradingRepository.orders,
        _tradeOnChart
    ) { arr ->
        val sym = arr[0] as String
        @Suppress("UNCHECKED_CAST")
        val spots = arr[1] as List<Instrument>
        @Suppress("UNCHECKED_CAST")
        val quickList = arr[2] as List<Instrument>
        @Suppress("UNCHECKED_CAST")
        val positions = arr[3] as List<Position>
        @Suppress("UNCHECKED_CAST")
        val orders = arr[4] as List<Order>
        val toc = arr[5] as TradeOnChartState
        val pos = positions.firstOrNull { it.symbol.equals(sym, ignoreCase = true) }
        val pending = orders.filter { it.symbol.equals(sym, ignoreCase = true) && it.status == OrderStatus.PENDING }
        TradeOnChartBundle(sym, spots, quickList, pos, pending, toc)
    }.distinctUntilChanged()

    private val symbolPriceAlertsFlow = combine(
        _symbol,
        priceAlertRepository.allAlerts
    ) { sym, alerts ->
        alerts.filter { it.symbol.equals(sym, ignoreCase = true) }
            .sortedWith(compareByDescending<PriceAlert> { it.isActive }.thenByDescending { it.createdAtMillis })
    }.distinctUntilChanged()

    private val alertOverlayBundleFlow = combine(
        symbolPriceAlertsFlow,
        _triggeredAlertBanner,
        _recentlyCrossedAlertIds
    ) { alerts, banner, crossedIds ->
        AlertOverlayBundle(
            alerts = alerts,
            triggeredBanner = banner,
            recentlyCrossedIds = crossedIds
        )
    }.distinctUntilChanged()

    private val stopChartAndPerfFlow = combine(
        _indicesStopChart,
        _selectedPanelTab,
        _symbol,
        tradingRepository.journalEntries,
        alertOverlayBundleFlow
    ) { stopChart, panelTab, sym, journalEntries, alertBundle ->
        StopChartAndPerfBundle(
            indicesStopChart = stopChart,
            selectedPanelTab = panelTab,
            instrumentPerformance = computeInstrumentJournalPerformance(sym, journalEntries),
            alertBundle = alertBundle
        )
    }.distinctUntilChanged()

    private val analyticalOverlayFlow = combine(
        _showConfluenceSidePanel,
        _optionChainModal,
        _modalStatusMessage,
        tradeOnChartBundleFlow,
        stopChartAndPerfFlow
    ) { showPanel, ocModal, msg, tocBundle, stopAndPerf ->
        AnalyticalAndTradeBundle(
            showPanel = showPanel,
            optionChainModal = ocModal,
            statusMessage = msg,
            tradeBundle = tocBundle,
            indicesStopChart = stopAndPerf.indicesStopChart,
            selectedPanelTab = stopAndPerf.selectedPanelTab,
            instrumentPerformance = stopAndPerf.instrumentPerformance,
            alertBundle = stopAndPerf.alertBundle
        )
    }

    private val vwapBundleFlow = combine(
        _vwapBandsPrefs,
        _vwapAlertFeed,
        _vwapScannerState
    ) { prefs, feed, scanner ->
        VwapUiBundle(prefs = prefs, alertFeed = feed, scanner = scanner)
    }

    val uiState: StateFlow<ChartUiState> = combine(
        activeInstrumentFlow,
        tradingRepository.accountState,
        viewSettings,
        statusFlow,
        _computed,
        aiFlow,
        presetFlow,
        liveOrderflowStreams,
        analyticalOverlayFlow,
        vwapBundleFlow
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
        val analyticalAndTrade = values[8] as AnalyticalAndTradeBundle
        val vwapBundle = values[9] as VwapUiBundle
        val activeSymbol = analyticalAndTrade.tradeBundle.symbol
        val selPatId = status.interactive.selectedPatternId
        val selectedPat = selPatId?.let { id ->
            computed.analysis?.chartPatterns?.firstOrNull { it.id == id }
        }
        val selectedPatAi = selectedPat?.let { aiTriple.third[it.id] } ?: AiUiState.Idle
        val selZonexId = status.interactive.selectedZonexSetupId
        val selectedZonex = selZonexId?.let { id ->
            computed.analysis?.zonexOverlay?.setups?.firstOrNull { it.id == id }
        }
        val segment = inst?.segment ?: MarketSegment.NSE
        val depthCap = liveOf.capabilities[segment] ?: marketDepthRepository.capabilityFor(segment)
        val hasTick = orderflowTapeRepository.hasTickFeed(segment)
        val orderflowSnapshot = OrderflowSnapshot(
            symbol = activeSymbol,
            timeframe = view.tf,
            footprintBars = computed.orderflow.footprintBars,
            deltaCvdSeries = computed.orderflow.deltaCvdSeries,
            volumeProfile = computed.orderflow.volumeProfile,
            marketProfile = computed.orderflow.marketProfile,
            powerTrades = computed.orderflow.powerTrades,
            whalePivotAnalysis = computed.orderflow.whalePivotAnalysis,
            depthCapability = depthCap,
            depthSnapshot = if (depthCap.supportsDom) liveOf.depthSnapshot else null,
            hasTickFeed = hasTick,
            recentTrades = if (hasTick) liveOf.recentTrades else emptyList(),
            cotAvailability = CotAvailability.forSegment(segment),
            isOrderflowEstimated = computed.orderflow.isEstimated
        )
        val baseAnalysis = computed.analysis
        val cachedEntry = marketDataRepository.livePriceCache.getBySymbol(activeSymbol)
        val unifiedInst = if (inst != null && cachedEntry != null && cachedEntry.ltp > BigDecimal.ZERO) {
            inst.copy(ltp = cachedEntry.ltp)
        } else {
            inst
        }
        val priceFreshness = if (unifiedInst != null) {
            marketDataRepository.getPriceFreshness(activeSymbol, unifiedInst.segment, unifiedInst.type)
        } else {
            PriceFreshness.STALE
        }
        val liveLtp = unifiedInst?.ltp?.toDouble()?.takeIf { it.isFinite() && it > 0.0 }
        val patchedAnalysis = if (
            baseAnalysis != null &&
            liveLtp != null &&
            unifiedInst.symbol.equals(activeSymbol, ignoreCase = true) &&
            !status.replayState.isActive &&
            baseAnalysis.candles.isNotEmpty()
        ) {
            val lastBar = baseAnalysis.candles.last()
            if (lastBar.close != liveLtp) {
                val updatedLast = lastBar.copy(
                    close = liveLtp,
                    high = maxOf(lastBar.high, liveLtp),
                    low = minOf(lastBar.low, liveLtp)
                )
                baseAnalysis.copy(candles = baseAnalysis.candles.dropLast(1) + updatedLast)
            } else {
                baseAnalysis
            }
        } else {
            baseAnalysis
        }
        ChartUiState(
            symbol = activeSymbol,
            instrument = unifiedInst,
            priceFreshness = priceFreshness,
            timeframe = view.tf,
            higherTimeframe = view.htf,
            analysis = patchedAnalysis,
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
            vwapBandsConfig = status.interactive.vwapBandsConfig,
            footprintConfig = status.interactive.footprintConfig,
            vwapBandsPreferences = vwapBundle.prefs,
            vwapBacktestReport = computed.vwapBacktestReport,
            vwapWallConfluence = computed.vwapWallConfluence,
            confirmedCandleSignals = computed.confirmedCandleSignals,
            candleFamilyBacktest = computed.candleFamilyBacktest,
            vwapAlertFeed = vwapBundle.alertFeed,
            vwapScannerState = vwapBundle.scanner,
            selectedPattern = selectedPat,
            selectedPatternAiState = selectedPatAi,
            selectedZonexSetup = selectedZonex,
            aiChartState = aiTriple.first,
            aiConnectionStatus = aiTriple.second,
            orderflow = orderflowSnapshot,
            footprintColorPreset = liveOf.footprintPreset,
            isAnalyticalMode = route.analyticalMode,
            showConfluenceSidePanel = analyticalAndTrade.showPanel,
            growthvistaConfluence = computed.growthvistaConfluence,
            growthvistaSignal = computed.growthvistaSignal,
            optionChainModal = analyticalAndTrade.optionChainModal,
            modalStatusMessage = analyticalAndTrade.statusMessage,
            spotIndices = analyticalAndTrade.tradeBundle.spotIndices,
            quickWatchlistSymbols = analyticalAndTrade.tradeBundle.quickWatchlistSymbols,
            openPosition = analyticalAndTrade.tradeBundle.openPosition,
            pendingOrders = analyticalAndTrade.tradeBundle.pendingOrders,
            tradeOnChart = analyticalAndTrade.tradeBundle.tradeOnChart,
            indicesStopChart = analyticalAndTrade.indicesStopChart,
            selectedPanelTab = analyticalAndTrade.selectedPanelTab,
            instrumentPerformance = if (analyticalAndTrade.instrumentPerformance.totalTrades == 0 && inst != null) {
                analyticalAndTrade.instrumentPerformance.copy(isUsd = inst.segment.isUsdDenominated)
            } else {
                analyticalAndTrade.instrumentPerformance
            },
            amdPocAnalysis = computed.amdPocAnalysis,
            amdAnchorMode = status.interactive.amdAnchorMode,
            amdRowCount = status.interactive.amdRowCount,
            amdDeltaVetoEnabled = status.interactive.amdDeltaVetoEnabled,
            camarillaLevels = computed.camarillaLevels,
            fibonacciLevels = computed.fibonacciLevels,
            engineeredLiquidity = computed.engineeredLiquidity,
            trendikaterrTtc = computed.trendikaterrTtc,
            liquidityProfilerConfig = status.interactive.liquidityProfilerConfig,
            liquidityDeltaProfiler = computed.liquidityDeltaProfiler,
            oteFibEvaluation = computed.oteFibEvaluation,
            range26Result = computed.range26Result,
            replayState = status.replayState,
            replaySpeed = status.replaySpeed,
            priceAlerts = analyticalAndTrade.alertBundle.alerts,
            triggeredAlertBanner = analyticalAndTrade.alertBundle.triggeredBanner,
            recentlyCrossedAlertIds = analyticalAndTrade.alertBundle.recentlyCrossedIds,
            hasNotificationPermission = priceAlertRepository.hasSystemNotificationPermission()
        )
    }.conflate().flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChartUiState(symbol = route.symbol))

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
        viewModelScope.launch {
            tradingPreferencesRepository.deltaValidationAtPocRetestFlow.collect { enabled ->
                if (_interactive.value.amdDeltaVetoEnabled != enabled) {
                    _interactive.update { it.copy(amdDeltaVetoEnabled = enabled) }
                    recomputeSoon()
                }
            }
        }
        viewModelScope.launch {
            tradingPreferencesRepository.vwapBandsPreferencesFlow.collect { saved ->
                _vwapBandsPrefs.value = saved
                val engineCfg = saved.toEngineConfig()
                if (_interactive.value.vwapBandsConfig != engineCfg) {
                    _interactive.update { it.copy(vwapBandsConfig = engineCfg) }
                    recomputeSoon()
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
        val initialStopIndex = NSE_STOP_CHART_INDICES.firstOrNull {
            it.equals(route.symbol, ignoreCase = true)
        } ?: "NIFTY"
        loadIndicesStopChart(initialStopIndex)
        priceAlertRepository.startMonitoring()
        viewModelScope.launch {
            priceAlertRepository.triggeredEvents.collect { event ->
                if (event.alert.symbol.equals(_symbol.value, ignoreCase = true)) {
                    _triggeredAlertBanner.value = event
                    _recentlyCrossedAlertIds.update { it + event.alert.id }
                    alertBannerJob?.cancel()
                    alertBannerJob = viewModelScope.launch {
                        delay(10_000L)
                        if (_triggeredAlertBanner.value?.alert?.id == event.alert.id) {
                            _triggeredAlertBanner.value = null
                        }
                        delay(6_000L)
                        _recentlyCrossedAlertIds.update { it - event.alert.id }
                    }
                }
            }
        }
        startRefreshLoop(loadHistoryFirst = true)
    }

    fun selectSymbol(newSymbol: String) {
        val clean = newSymbol.trim().uppercase()
        if (clean.isBlank() || clean.equals(_symbol.value, ignoreCase = true)) return
        replayPlayJob?.cancel()
        _replayState.value = BarReplayState()
        _symbol.value = clean
        _computed.value = ComputedFrame(null, emptyList(), emptyList())
        _pan.value = 0
        _aiChartState.value = AiUiState.Idle
        _patternAiStates.value = emptyMap()
        alertBannerJob?.cancel()
        _triggeredAlertBanner.value = null
        _recentlyCrossedAlertIds.value = emptySet()
        _tradeOnChart.update {
            it.copy(
                draftLimitPrice = null,
                draftSlPrice = null,
                draftTargetPrice = null,
                tappedOrderPrice = null,
                activePickTarget = ChartTapPickTarget.NONE,
                statusMessage = null
            )
        }
        if (NSE_STOP_CHART_INDICES.any { it.equals(clean, ignoreCase = true) }) {
            loadIndicesStopChart(clean)
        }
        startRefreshLoop(loadHistoryFirst = true)
    }

    fun createPriceAlert(
        targetPrice: BigDecimal,
        condition: PriceAlertCondition,
        note: String
    ) {
        val curSym = _symbol.value
        val curInst = uiState.value.instrument ?: run {
            val seg = if (curSym.contains("USD", ignoreCase = true)) MarketSegment.CRYPTO else MarketSegment.NSE
            val fallbackLtp = BigDecimal.valueOf(uiState.value.analysis?.lastClose ?: targetPrice.toDouble())
                .setScale(2, RoundingMode.HALF_UP)
            Instrument(
                symbol = curSym,
                displayName = curSym,
                segment = seg,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = fallbackLtp,
                previousClose = fallbackLtp,
                dayHigh = fallbackLtp,
                dayLow = fallbackLtp,
                volume = 0L
            )
        }
        viewModelScope.launch {
            priceAlertRepository.startMonitoring()
            val result = priceAlertRepository.createAlert(
                instrument = curInst,
                targetPrice = targetPrice,
                condition = condition,
                note = note
            )
            result.onFailure { err ->
                _modalStatusMessage.value = err.message ?: "Unable to create price alert."
            }
        }
    }

    fun deletePriceAlert(alertId: String) {
        viewModelScope.launch {
            priceAlertRepository.deleteAlert(alertId)
            _recentlyCrossedAlertIds.update { it - alertId }
            if (_triggeredAlertBanner.value?.alert?.id == alertId) {
                _triggeredAlertBanner.value = null
            }
        }
    }

    fun rearmPriceAlert(alert: PriceAlert) {
        viewModelScope.launch {
            val ltp = uiState.value.instrument?.ltp ?: alert.targetPrice
            priceAlertRepository.rearmAlert(alert, ltp)
            _recentlyCrossedAlertIds.update { it - alert.id }
            if (_triggeredAlertBanner.value?.alert?.id == alert.id) {
                _triggeredAlertBanner.value = null
            }
        }
    }

    fun createIndicatorAlert(
        kind: AlertTriggerKind,
        note: String
    ) {
        val curSym = _symbol.value
        val curInst = uiState.value.instrument ?: run {
            val seg = if (curSym.contains("USD", ignoreCase = true)) MarketSegment.CRYPTO else MarketSegment.NSE
            val fallbackLtp = BigDecimal.valueOf(uiState.value.analysis?.lastClose ?: 100.0)
                .setScale(2, RoundingMode.HALF_UP)
            Instrument(
                symbol = curSym,
                displayName = curSym,
                segment = seg,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = fallbackLtp,
                previousClose = fallbackLtp,
                dayHigh = fallbackLtp,
                dayLow = fallbackLtp,
                volume = 0L
            )
        }
        viewModelScope.launch {
            priceAlertRepository.startMonitoring()
            val result = priceAlertRepository.createAlert(
                instrument = curInst,
                targetPrice = curInst.ltp,
                condition = kind.defaultCondition,
                note = note,
                triggerKind = kind
            )
            result.onSuccess {
                _modalStatusMessage.value = "${kind.label} alert armed for $curSym"
            }.onFailure { err ->
                _modalStatusMessage.value = err.message ?: "Unable to create indicator alert."
            }
        }
    }

    fun moveAlertLine(alertId: String, rawNewPrice: Double) {
        if (!rawNewPrice.isFinite() || rawNewPrice <= 0.0) return
        val tick = uiState.value.instrument?.tickSize ?: BigDecimal("0.05")
        val snapped = RiskMath.roundToTick(BigDecimal.valueOf(rawNewPrice), tick)
        val curLtp = uiState.value.instrument?.ltp ?: snapped
        viewModelScope.launch {
            priceAlertRepository.updateAlertTargetPrice(alertId, snapped, curLtp)
                .onSuccess {
                    _modalStatusMessage.value = "Alert moved to ${RiskMath.formatPrice(snapped, uiState.value.instrument?.segment ?: MarketSegment.NSE)}"
                }
        }
    }

    fun movePositionRiskLine(isSl: Boolean, rawNewPrice: Double) {
        val pos = uiState.value.openPosition ?: return
        if (!rawNewPrice.isFinite() || rawNewPrice <= 0.0) return
        val tick = uiState.value.instrument?.tickSize ?: BigDecimal("0.05")
        val snapped = RiskMath.roundToTick(BigDecimal.valueOf(rawNewPrice), tick)
        val newSl = if (isSl) snapped else pos.activeSlPrice
        val newTgt = if (!isSl) snapped else pos.activeTargetPrice
        viewModelScope.launch {
            tradingRepository.updatePositionRiskControls(
                positionId = pos.id,
                newSlPrice = newSl,
                newTargetPrice = newTgt,
                isTslEnabled = pos.isTslEnabled,
                tslMode = pos.tslTrailMode,
                tslValue = pos.tslTrailValue,
                isTrailingTargetEnabled = pos.isTrailingTargetEnabled,
                trailingTargetMode = pos.trailingTargetTrailMode,
                trailingTargetValue = pos.trailingTargetTrailValue
            ).fold(
                onSuccess = {
                    val label = if (isSl) "SL" else "Target"
                    _tradeOnChart.update {
                        it.copy(
                            statusMessage = "$label updated to ${RiskMath.formatPrice(snapped, pos.segment)}",
                            statusIsError = false
                        )
                    }
                },
                onFailure = { err ->
                    _tradeOnChart.update {
                        it.copy(
                            statusMessage = err.message ?: "Cannot move risk line",
                            statusIsError = true
                        )
                    }
                }
            )
        }
    }

    fun moveDraftRiskLine(isSl: Boolean, rawNewPrice: Double) {
        if (!rawNewPrice.isFinite() || rawNewPrice <= 0.0) return
        val tick = uiState.value.instrument?.tickSize ?: BigDecimal("0.05")
        val snapped = RiskMath.roundToTick(BigDecimal.valueOf(rawNewPrice), tick).toDouble()
        _tradeOnChart.update { cur ->
            if (isSl) {
                cur.copy(draftSlPrice = snapped, statusMessage = "Draft SL moved to $snapped", statusIsError = false)
            } else {
                cur.copy(draftTargetPrice = snapped, statusMessage = "Draft Target moved to $snapped", statusIsError = false)
            }
        }
    }

    fun clearTriggeredAlertBanner() {
        _triggeredAlertBanner.value = null
    }

    fun toggleTradeDock() {
        _tradeOnChart.update { it.copy(expanded = !it.expanded) }
    }

    fun selectPanelTab(tab: ChartPanelTab) {
        _selectedPanelTab.value = tab
    }

    fun setTradeLots(lots: Int) {
        _tradeOnChart.update { it.copy(lots = lots.coerceIn(1, 100), statusMessage = null) }
    }

    fun setTradeOrderType(type: OrderType) {
        val ltp = uiState.value.instrument?.ltp?.toDouble()
            ?: uiState.value.analysis?.lastClose
        _tradeOnChart.update { cur ->
            val nextLimit = if (type == OrderType.LIMIT && cur.draftLimitPrice == null) ltp else cur.draftLimitPrice
            cur.copy(orderType = type, draftLimitPrice = nextLimit, statusMessage = null)
        }
    }

    fun toggleTradeProductType() {
        _tradeOnChart.update { cur ->
            val next = if (cur.productType == ProductType.INTRADAY) ProductType.CARRY_FORWARD else ProductType.INTRADAY
            cur.copy(productType = next)
        }
    }

    fun setTradeRiskPreset(preset: QuickRiskPreset) {
        _tradeOnChart.update {
            it.copy(
                riskPreset = preset,
                draftSlPrice = null,
                draftTargetPrice = null,
                statusMessage = null
            )
        }
    }

    fun setTradeTapPickTarget(target: ChartTapPickTarget) {
        _tradeOnChart.update {
            it.copy(
                activePickTarget = target,
                statusMessage = if (target != ChartTapPickTarget.NONE) {
                    "Tap anywhere on the chart to place ${target.label}"
                } else null,
                statusIsError = false
            )
        }
    }

    fun clearTradeDraftLevels() {
        _tradeOnChart.update {
            it.copy(
                draftLimitPrice = null,
                draftSlPrice = null,
                draftTargetPrice = null,
                activePickTarget = ChartTapPickTarget.NONE,
                statusMessage = null
            )
        }
    }

    fun toggleDirectTapTradeMode() {
        _tradeOnChart.update {
            val next = !it.directTapTradeMode
            it.copy(
                directTapTradeMode = next,
                tappedOrderPrice = if (next) it.tappedOrderPrice else null,
                activePickTarget = if (next) ChartTapPickTarget.NONE else it.activePickTarget,
                statusMessage = if (next) "Tap anywhere on the chart price axis to place Buy/Sell order" else null,
                statusIsError = false
            )
        }
    }

    fun dismissTappedOrderBar() {
        _tradeOnChart.update { it.copy(tappedOrderPrice = null) }
    }

    fun onChartPriceTapped(rawPrice: Double) {
        if (!rawPrice.isFinite() || rawPrice <= 0.0) return
        val tick = uiState.value.instrument?.tickSize ?: BigDecimal("0.05")
        val rounded = RiskMath.roundToTick(BigDecimal.valueOf(rawPrice), tick).toDouble()
        val target = _tradeOnChart.value.activePickTarget
        if (target == ChartTapPickTarget.NONE) {
            if (_tradeOnChart.value.directTapTradeMode) {
                _tradeOnChart.update { cur ->
                    cur.copy(
                        tappedOrderPrice = rounded,
                        statusMessage = "Selected $rounded — tap BUY or SELL to place order",
                        statusIsError = false
                    )
                }
            }
            return
        }
        _tradeOnChart.update { cur ->
            when (target) {
                ChartTapPickTarget.LIMIT_ENTRY -> cur.copy(
                    orderType = OrderType.LIMIT,
                    draftLimitPrice = rounded,
                    activePickTarget = ChartTapPickTarget.NONE,
                    statusMessage = "Limit Entry set at $rounded",
                    statusIsError = false
                )
                ChartTapPickTarget.STOP_LOSS -> cur.copy(
                    draftSlPrice = rounded,
                    activePickTarget = ChartTapPickTarget.NONE,
                    statusMessage = "Stop Loss line set at $rounded",
                    statusIsError = false
                )
                ChartTapPickTarget.TARGET -> cur.copy(
                    draftTargetPrice = rounded,
                    activePickTarget = ChartTapPickTarget.NONE,
                    statusMessage = "Target line set at $rounded",
                    statusIsError = false
                )
                ChartTapPickTarget.NONE -> cur
            }
        }
    }

    fun placeDirectChartPriceOrder(side: OrderSide) {
        val tappedPrice = _tradeOnChart.value.tappedOrderPrice ?: return
        val curSymbol = _symbol.value
        val inst = uiState.value.instrument
        val toc = _tradeOnChart.value
        val qty = toc.lots * (inst?.lotSize ?: 1).coerceAtLeast(1)
        val ltp = inst?.ltp?.toDouble() ?: uiState.value.analysis?.lastClose
        val isLimit = if (ltp == null) {
            true
        } else if (side == OrderSide.BUY) {
            tappedPrice <= ltp
        } else {
            tappedPrice >= ltp
        }
        val priceBd = BigDecimal.valueOf(tappedPrice).setScale(2, RoundingMode.HALF_UP)

        _tradeOnChart.update { it.copy(isSubmitting = true, statusMessage = null) }
        viewModelScope.launch {
            val result = tradingRepository.placeOrder(
                OrderPlacementRequest(
                    symbol = curSymbol,
                    side = side,
                    orderType = if (isLimit) OrderType.LIMIT else OrderType.SL_M,
                    productType = toc.productType,
                    quantity = qty,
                    limitPrice = if (isLimit) priceBd else null,
                    triggerPrice = if (isLimit) null else priceBd,
                    slEnabled = toc.riskPreset.slPercent != null,
                    slMode = RiskInputMode.PERCENT,
                    slValue = toc.riskPreset.slPercent?.let { BigDecimal.valueOf(it) },
                    targetEnabled = toc.riskPreset.targetPercent != null,
                    targetMode = RiskInputMode.PERCENT,
                    targetValue = toc.riskPreset.targetPercent?.let { BigDecimal.valueOf(it) }
                )
            )
            result.fold(
                onSuccess = { msg ->
                    _tradeOnChart.update {
                        it.copy(
                            isSubmitting = false,
                            tappedOrderPrice = null,
                            statusMessage = msg,
                            statusIsError = false
                        )
                    }
                },
                onFailure = { err ->
                    _tradeOnChart.update {
                        it.copy(
                            isSubmitting = false,
                            statusMessage = err.message ?: "Order failed",
                            statusIsError = true
                        )
                    }
                }
            )
        }
    }

    fun cancelPendingOrderOnChart(orderId: String) {
        viewModelScope.launch {
            val res = tradingRepository.cancelOrder(orderId)
            res.fold(
                onSuccess = {
                    _tradeOnChart.update {
                        it.copy(statusMessage = "Pending order cancelled", statusIsError = false)
                    }
                },
                onFailure = { err ->
                    _tradeOnChart.update {
                        it.copy(statusMessage = err.message ?: "Cancel failed", statusIsError = true)
                    }
                }
            )
        }
    }

    fun selectIndicesStopIndex(index: String) {
        val clean = index.trim().uppercase()
        if (clean.isBlank()) return
        loadIndicesStopChart(clean)
    }

    fun refreshIndicesStopChart() {
        loadIndicesStopChart(_indicesStopChart.value.selectedIndex)
    }

    fun onIndicesStopStrikeTapped(indexSymbol: String, strikePrice: Double) {
        if (!indexSymbol.equals(_symbol.value, ignoreCase = true)) {
            selectSymbol(indexSymbol)
        }
        val tick = uiState.value.instrument?.tickSize ?: BigDecimal("0.05")
        val rounded = RiskMath.roundToTick(BigDecimal.valueOf(strikePrice), tick).toDouble()
        _tradeOnChart.update {
            it.copy(
                expanded = true,
                directTapTradeMode = true,
                tappedOrderPrice = rounded,
                statusMessage = "OI Wall strike $rounded loaded — tap BUY or SELL on chart",
                statusIsError = false
            )
        }
    }

    private fun loadIndicesStopChart(indexSymbol: String) {
        stopChartJob?.cancel()
        stopChartJob = viewModelScope.launch {
            _indicesStopChart.update {
                it.copy(selectedIndex = indexSymbol, isLoading = true)
            }
            val liveResult = marketDataRepository.fetchLiveOptionChain(
                underlying = indexSymbol,
                expiry = null,
                strikeWindow = 8
            )
            liveResult.onSuccess { snap ->
                _indicesStopChart.value = IndicesStopChartState(
                    selectedIndex = indexSymbol,
                    snapshot = snap,
                    isLoading = false,
                    isSeededFallback = false,
                    lastUpdatedMillis = System.currentTimeMillis()
                )
            }.onFailure {
                val seeded = SeededOptionChainGenerator.generateChain(
                    underlying = indexSymbol,
                    requestedExpiry = null,
                    strikeCount = 24
                )
                val liveSpot = uiState.value.spotIndices
                    .firstOrNull { it.symbol.equals(indexSymbol, ignoreCase = true) }
                    ?.ltp
                val adjustedSnap = if (liveSpot != null && liveSpot > BigDecimal.ZERO) {
                    seeded.copy(spotPrice = liveSpot)
                } else {
                    seeded
                }
                _indicesStopChart.value = IndicesStopChartState(
                    selectedIndex = indexSymbol,
                    snapshot = adjustedSnap,
                    isLoading = false,
                    isSeededFallback = true,
                    lastUpdatedMillis = System.currentTimeMillis()
                )
            }
        }
    }

    fun placeTradeOnChartOrder(side: OrderSide) {
        val curSymbol = _symbol.value
        val inst = uiState.value.instrument
        val toc = _tradeOnChart.value
        val qty = toc.lots * (inst?.lotSize ?: 1).coerceAtLeast(1)
        val limitPriceVal = if (toc.orderType == OrderType.LIMIT) toc.draftLimitPrice else null
        val useLimit = limitPriceVal != null
        val limitBd = limitPriceVal?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }

        val slEnabled = toc.draftSlPrice != null || toc.riskPreset.slPercent != null
        val slMode = if (toc.draftSlPrice != null) RiskInputMode.PRICE else RiskInputMode.PERCENT
        val slVal = toc.draftSlPrice?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
            ?: toc.riskPreset.slPercent?.let { BigDecimal.valueOf(it) }

        val targetEnabled = toc.draftTargetPrice != null || toc.riskPreset.targetPercent != null
        val targetMode = if (toc.draftTargetPrice != null) RiskInputMode.PRICE else RiskInputMode.PERCENT
        val targetVal = toc.draftTargetPrice?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
            ?: toc.riskPreset.targetPercent?.let { BigDecimal.valueOf(it) }

        _tradeOnChart.update { it.copy(isSubmitting = true, statusMessage = null) }
        viewModelScope.launch {
            val result = tradingRepository.placeOrder(
                OrderPlacementRequest(
                    symbol = curSymbol,
                    side = side,
                    orderType = if (useLimit) OrderType.LIMIT else OrderType.MARKET,
                    productType = toc.productType,
                    quantity = qty,
                    limitPrice = limitBd,
                    slEnabled = slEnabled,
                    slMode = slMode,
                    slValue = slVal,
                    targetEnabled = targetEnabled,
                    targetMode = targetMode,
                    targetValue = targetVal
                )
            )
            result.fold(
                onSuccess = { msg ->
                    _tradeOnChart.update {
                        it.copy(
                            isSubmitting = false,
                            statusMessage = msg,
                            statusIsError = false,
                            draftLimitPrice = null,
                            draftSlPrice = null,
                            draftTargetPrice = null,
                            activePickTarget = ChartTapPickTarget.NONE
                        )
                    }
                },
                onFailure = { err ->
                    _tradeOnChart.update {
                        it.copy(
                            isSubmitting = false,
                            statusMessage = err.message ?: "Order failed",
                            statusIsError = true
                        )
                    }
                }
            )
        }
    }

    fun exitOpenPositionOnChart() {
        val pos = uiState.value.openPosition ?: return
        _tradeOnChart.update { it.copy(isSubmitting = true, statusMessage = null) }
        viewModelScope.launch {
            val result = tradingRepository.exitPositionAtMarket(pos.id)
            result.fold(
                onSuccess = {
                    _tradeOnChart.update {
                        it.copy(
                            isSubmitting = false,
                            statusMessage = "Exited ${pos.symbol} position at market",
                            statusIsError = false
                        )
                    }
                },
                onFailure = { err ->
                    _tradeOnChart.update {
                        it.copy(
                            isSubmitting = false,
                            statusMessage = err.message ?: "Exit failed",
                            statusIsError = true
                        )
                    }
                }
            )
        }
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

    // ---------------------------------------------------------------- D/S zones and MTFA

    private val _sdZonesOn = MutableStateFlow(false)

    /** Whether the demand/supply zone overlay (pattern, score out of 7, freshness) is drawn. */
    val sdZonesOn: StateFlow<Boolean> = _sdZonesOn.asStateFlow()

    fun toggleSdZones() {
        _sdZonesOn.update { !it }
    }

    private val _mtfa = MutableStateFlow(MtfaUiState())
    val mtfa: StateFlow<MtfaUiState> = _mtfa.asStateFlow()
    private var mtfaJob: Job? = null

    /**
     * Loads exchange history for the preset's three timeframes and runs the analysis. Frames
     * that only hold the simulator's warm-up candles are refused rather than analysed: a
     * verdict on made-up bars would look real and mean nothing.
     */
    fun runMtfa(preset: MtfaPreset, side: MtfaSide) {
        mtfaJob?.cancel()
        val sym = symbol
        _mtfa.value = MtfaUiState(preset = preset, side = side, running = true, symbol = sym)
        mtfaJob = viewModelScope.launch {
            val failures = ArrayList<String>()
            val lists = preset.frames.map { tf ->
                signalRepository.loadHistory(sym, tf).onFailure { e ->
                    failures += "${MtfaEngine.frameLabel(tf)}: ${e.message ?: e.javaClass.simpleName}"
                }
                tf to signalRepository.getRecentCandles(sym, tf)
            }
            val missing = lists.filter { (tf, _) -> !signalRepository.hasRealHistory(sym, tf) }.map { MtfaEngine.frameLabel(it.first) }
            if (missing.isNotEmpty()) {
                _mtfa.value = MtfaUiState(
                    preset = preset,
                    side = side,
                    symbol = sym,
                    error = "No exchange history for ${missing.joinToString(", ")} on $sym. " +
                        "Connect a data feed in Feed Settings, then run it again." +
                        (failures.firstOrNull()?.let { " ($it)" } ?: "")
                )
                return@launch
            }
            val report = withContext(Dispatchers.Default) {
                MtfaEngine.run(preset, lists[0].second, lists[1].second, lists[2].second, side)
            }
            _mtfa.value = MtfaUiState(preset = preset, side = side, symbol = sym, report = report)
        }
    }

    fun clearMtfa() {
        mtfaJob?.cancel()
        _mtfa.update { it.copy(running = false, report = null, error = null) }
    }

    fun setTimeframe(tf: Timeframe) {
        val segment = uiState.value.instrument?.segment
        if (!tf.isSupportedFor(segment)) {
            _historyNote.value = "${tf.label} requires tick feed (Crypto only)"
            return
        }
        if (tf == _timeframe.value) return
        replayPlayJob?.cancel()
        _replayState.value = BarReplayState()
        _timeframe.value = tf
        _computed.value = ComputedFrame(null, emptyList(), emptyList())
        _htf.value = if (_overlays.value.htfShadow) tf.higherTimeframes.firstOrNull() else null
        _pan.value = 0
        startRefreshLoop(loadHistoryFirst = true)
    }

    fun setHigherTimeframe(htf: Timeframe?) {
        _htf.value = htf
        _overlays.update { it.copy(htfShadow = htf != null) }
        if (htf != null && htf != _timeframe.value) {
            val curSym = _symbol.value
            viewModelScope.launch {
                signalRepository.loadHistory(curSym, htf)
                recomputeSoon()
            }
        }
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

    /** One-tap preset: 11 EMA (3-color Trendikaterr) + VWAP + Standard & Camarilla Pivots + Volume. */
    fun applyScalp11EmaVwapPivotsPreset() {
        applyIndicatorSetToLiveChart(ChartIndicatorPreset.SCALP_11EMA_VWAP_PIVOTS)
        _pane.value = LowerPane.VOLUME
        recomputeSoon()
    }

    /** One-tap preset: 5m OTE Fibonacci Golden Zone (0.618/0.705/0.79) + EMA 21/50 + Volume. */
    fun applyOteFibPreset(switchToFiveMinute: Boolean = true) {
        if (switchToFiveMinute && _timeframe.value != Timeframe.M5) {
            setTimeframe(Timeframe.M5)
        }
        applyIndicatorSetToLiveChart(ChartIndicatorPreset.OTE_FIB_5M)
        _pane.value = LowerPane.VOLUME
        recomputeSoon()
    }

    // ---------------------------------------------------------------- Bar-by-Bar Replay & Virtual Practice

    fun toggleReplayMode() {
        if (_replayState.value.isActive) {
            replayJumpToLive()
            return
        }
        viewModelScope.launch {
            val curSym = _symbol.value
            val tf = _timeframe.value
            val inst = signalRepository.getInstrumentSnapshot(curSym) ?: uiState.value.instrument
            val raw = signalRepository.getRecentCandles(curSym, tf)
            val isLiveIndian = inst?.segment == MarketSegment.NSE ||
                inst?.segment == MarketSegment.BSE ||
                inst?.segment == MarketSegment.MCX
            val source = if (raw.size >= 40 || isLiveIndian) raw else FallbackCandleSynthesizer.synthesize(curSym, tf, inst, count = 110)
            if (source.size < 20) return@launch
            replayPlayJob?.cancel()
            _pan.value = 0
            _replayState.value = BarReplayEngine.start(
                candles = source,
                selectedDateMillis = null,
                dataSourceLabel = "${tf.label} Practice Replay"
            )
            recomputeSoon()
        }
    }

    fun replayStepForward() {
        val current = _replayState.value
        if (!current.isActive) return
        val next = BarReplayEngine.stepForwardWithVirtualTrade(current)
        if (!next.canStepForward) {
            replayPlayJob?.cancel()
        }
        _replayState.value = next
        recomputeSoon()
    }

    fun replayStepBack() {
        replayPlayJob?.cancel()
        val current = _replayState.value
        if (!current.isActive) return
        _replayState.value = BarReplayEngine.stepBackward(current)
        recomputeSoon()
    }

    fun replayTogglePlay() {
        val current = _replayState.value
        if (!current.isActive) return
        if (current.isPlaying) {
            replayPlayJob?.cancel()
            _replayState.update { it.copy(isPlaying = false) }
            return
        }
        if (!current.canStepForward) return
        _replayState.update { it.copy(isPlaying = true) }
        replayPlayJob?.cancel()
        replayPlayJob = viewModelScope.launch {
            while (isActive) {
                delay(_replaySpeed.value.delayMs)
                val snap = _replayState.value
                if (!snap.isActive || !snap.isPlaying || !snap.canStepForward) {
                    _replayState.update { it.copy(isPlaying = false) }
                    break
                }
                val stepped = BarReplayEngine.stepForwardWithVirtualTrade(snap)
                _replayState.value = if (!stepped.canStepForward) stepped.copy(isPlaying = false) else stepped
                recompute()
                if (!stepped.canStepForward) break
            }
        }
    }

    fun cycleReplaySpeed() {
        val all = ReplaySpeed.entries
        val nextIdx = (all.indexOf(_replaySpeed.value) + 1) % all.size
        _replaySpeed.value = all[nextIdx]
    }

    fun replayJumpToLive() {
        replayPlayJob?.cancel()
        _replayState.value = BarReplayState()
        recomputeSoon()
    }

    fun virtualReplayBuy() {
        openVirtualReplaySide(OrderSide.BUY)
    }

    fun virtualReplaySell() {
        openVirtualReplaySide(OrderSide.SELL)
    }

    fun virtualReplayClose() {
        _replayState.update { BarReplayEngine.closeVirtualTrade(it) }
    }

    fun virtualReplayReset() {
        _replayState.update { BarReplayEngine.resetVirtualTrades(it) }
    }

    private fun openVirtualReplaySide(side: OrderSide) {
        val replay = _replayState.value
        if (!replay.isActive) return
        val bar = replay.currentCandle ?: return
        val entry = bar.close
        val ote = _computed.value.oteFibEvaluation
        val isLong = side == OrderSide.BUY
        val useOte = _overlays.value.oteFib && ote != null &&
            ((isLong && ote.side == com.example.domain.pattern.TradeSide.LONG) ||
                (!isLong && ote.side == com.example.domain.pattern.TradeSide.SHORT))
        val sl: Double
        val target: Double
        if (useOte && ote != null) {
            sl = ote.stopLoss
            target = ote.target1
        } else {
            val atrApprox = (bar.high - bar.low).coerceAtLeast(entry * 0.004)
            sl = if (isLong) entry - atrApprox * 1.2 else entry + atrApprox * 1.2
            target = if (isLong) entry + atrApprox * 2.4 else entry - atrApprox * 2.4
        }
        val lotQty = (uiState.value.instrument?.lotSize ?: 1).coerceAtLeast(1)
        _replayState.update {
            BarReplayEngine.openVirtualTrade(
                state = it,
                side = side,
                quantity = lotQty,
                stopLoss = sl,
                targetPrice = target
            )
        }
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
                stochastic = ChartIndicator.STOCHASTIC in indicators,
                pivots = ChartIndicator.PIVOTS in indicators,
                camarillaLevels = ChartIndicator.CAMARILLA_LEVELS in indicators,
                fibonacciLevels = ChartIndicator.FIBONACCI_LEVELS in indicators,
                engineeredLiquidity = ChartIndicator.ENGINEERED_LIQUIDITY in indicators,
                trendikaterrTtc = ChartIndicator.TRENDIKATERR_TTC in indicators,
                liquidityDeltaProfiler = ChartIndicator.LIQUIDITY_DELTA_PROFILER in indicators,
                oteFib = ChartIndicator.OTE_FIB in indicators,
                range26 = ChartIndicator.RANGE_2_6 in indicators,
                vwapProBands = ChartIndicator.VWAP_PRO_BANDS in indicators,
                halfTrendEngine = ChartIndicator.HALF_TREND_ENGINE in indicators,
                luxyUtGodMode = ChartIndicator.LUXY_UT_GOD_MODE in indicators,
                trendTargetRibbon = ChartIndicator.TREND_TARGET_RIBBON in indicators,
                selfAwareTrend = ChartIndicator.SELF_AWARE_TREND in indicators,
                precisionSniper = ChartIndicator.PRECISION_SNIPER in indicators,
                sessionVolumeProfile = ChartIndicator.SESSION_VOLUME_PROFILE in indicators,
                volumeFootprintDelta = ChartIndicator.VOLUME_FOOTPRINT_DELTA in indicators,
                insideBarPro = ChartIndicator.INSIDE_BAR_PRO in indicators,
                fiveEmaReversal = ChartIndicator.FIVE_EMA_REVERSAL in indicators,
                fvgIfvgPro = ChartIndicator.FVG_IFVG_PRO in indicators,
                liquiditySweepPro = ChartIndicator.LIQUIDITY_SWEEP_PRO in indicators,
                volumeProfile = ChartIndicator.VOLUME_PROFILE in indicators,
                deltaProfile = ChartIndicator.DELTA_PROFILE in indicators,
                volumeHeatmap = ChartIndicator.VOLUME_HEATMAP in indicators,
                deltaHeatmap = ChartIndicator.DELTA_HEATMAP in indicators,
                liquidity6Types = ChartIndicator.LIQUIDITY_6_TYPES in indicators,
                smcPlaybook = ChartIndicator.SMC_PLAYBOOK in indicators,
                multiTfVp = ChartIndicator.MULTI_TF_VP in indicators,
                doublePoc = ChartIndicator.DOUBLE_POC in indicators,
                cvdVwapTrap = ChartIndicator.CVD_VWAP_TRAP in indicators,
                mmcConcepts = ChartIndicator.MMC_CONCEPTS in indicators,
                zonexScanners = ChartIndicator.ZONEX_SCANNERS in indicators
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
                OverlayKey.HTF -> {
                    val next = !o.htfShadow
                    if (next) {
                        val currentHtf = _htf.value
                        val tf = _timeframe.value
                        val resolvedHtf = if (currentHtf == null || currentHtf.durationMillis <= tf.durationMillis) {
                            tf.higherTimeframes.firstOrNull().also { _htf.value = it }
                        } else {
                            currentHtf
                        }
                        if (resolvedHtf != null && resolvedHtf != tf) {
                            val curSym = _symbol.value
                            viewModelScope.launch {
                                signalRepository.loadHistory(curSym, resolvedHtf)
                                recomputeSoon()
                            }
                        }
                        recomputeSoon()
                    }
                    o.copy(htfShadow = next)
                }
                OverlayKey.PIVOTS -> {
                    val next = !o.pivots
                    syncIndicatorFlag(ChartIndicator.PIVOTS, next)
                    o.copy(pivots = next)
                }
                OverlayKey.SMC -> o.copy(smcZones = !o.smcZones)
                OverlayKey.LIQUIDITY -> o.copy(liquidity = !o.liquidity)
                OverlayKey.STRUCTURE -> o.copy(structure = !o.structure)
                OverlayKey.PD -> o.copy(premiumDiscount = !o.premiumDiscount)
                OverlayKey.VP -> {
                    val next = !o.volumeProfile
                    syncIndicatorFlag(ChartIndicator.VOLUME_PROFILE, next)
                    o.copy(volumeProfile = next)
                }
                OverlayKey.DIVERGENCE -> o.copy(divergences = !o.divergences)
                OverlayKey.SETUP -> o.copy(setupLevels = !o.setupLevels)
                OverlayKey.AMD_FRVP_DELTA -> o.copy(amdFrvpDelta = !o.amdFrvpDelta)
                OverlayKey.DELTA_PROFILE -> {
                    val next = !o.deltaProfile
                    syncIndicatorFlag(ChartIndicator.DELTA_PROFILE, next)
                    o.copy(deltaProfile = next)
                }
                OverlayKey.CAMARILLA -> {
                    val next = !o.camarillaLevels
                    syncIndicatorFlag(ChartIndicator.CAMARILLA_LEVELS, next)
                    o.copy(camarillaLevels = next)
                }
                OverlayKey.FIBONACCI -> {
                    val next = !o.fibonacciLevels
                    syncIndicatorFlag(ChartIndicator.FIBONACCI_LEVELS, next)
                    o.copy(fibonacciLevels = next)
                }
                OverlayKey.ENGINEERED_LIQUIDITY -> {
                    val next = !o.engineeredLiquidity
                    syncIndicatorFlag(ChartIndicator.ENGINEERED_LIQUIDITY, next)
                    o.copy(engineeredLiquidity = next)
                }
                OverlayKey.TRENDIKATERR_TTC -> {
                    val next = !o.trendikaterrTtc
                    syncIndicatorFlag(ChartIndicator.TRENDIKATERR_TTC, next)
                    o.copy(trendikaterrTtc = next)
                }
                OverlayKey.LIQUIDITY_DELTA_PROFILER -> {
                    val next = !o.liquidityDeltaProfiler
                    syncIndicatorFlag(ChartIndicator.LIQUIDITY_DELTA_PROFILER, next)
                    o.copy(liquidityDeltaProfiler = next)
                }
                OverlayKey.OTE_FIB -> {
                    val next = !o.oteFib
                    syncIndicatorFlag(ChartIndicator.OTE_FIB, next)
                    o.copy(oteFib = next)
                }
                OverlayKey.RANGE_2_6 -> {
                    val next = !o.range26
                    syncIndicatorFlag(ChartIndicator.RANGE_2_6, next)
                    o.copy(range26 = next)
                }
                OverlayKey.VWAP_PRO_BANDS -> {
                    val next = !o.vwapProBands
                    syncIndicatorFlag(ChartIndicator.VWAP_PRO_BANDS, next)
                    o.copy(vwapProBands = next)
                }
                OverlayKey.HALF_TREND_ENGINE -> {
                    val next = !o.halfTrendEngine
                    syncIndicatorFlag(ChartIndicator.HALF_TREND_ENGINE, next)
                    o.copy(halfTrendEngine = next)
                }
                OverlayKey.LUXY_UT_GOD_MODE -> {
                    val next = !o.luxyUtGodMode
                    syncIndicatorFlag(ChartIndicator.LUXY_UT_GOD_MODE, next)
                    o.copy(luxyUtGodMode = next)
                }
                OverlayKey.TREND_TARGET_RIBBON -> {
                    val next = !o.trendTargetRibbon
                    syncIndicatorFlag(ChartIndicator.TREND_TARGET_RIBBON, next)
                    o.copy(trendTargetRibbon = next)
                }
                OverlayKey.SELF_AWARE_TREND -> {
                    val next = !o.selfAwareTrend
                    syncIndicatorFlag(ChartIndicator.SELF_AWARE_TREND, next)
                    o.copy(selfAwareTrend = next)
                }
                OverlayKey.PRECISION_SNIPER -> {
                    val next = !o.precisionSniper
                    syncIndicatorFlag(ChartIndicator.PRECISION_SNIPER, next)
                    o.copy(precisionSniper = next)
                }
                OverlayKey.SESSION_VOLUME_PROFILE -> {
                    val next = !o.sessionVolumeProfile
                    syncIndicatorFlag(ChartIndicator.SESSION_VOLUME_PROFILE, next)
                    o.copy(sessionVolumeProfile = next)
                }
                OverlayKey.VOLUME_FOOTPRINT_DELTA -> {
                    val next = !o.volumeFootprintDelta
                    syncIndicatorFlag(ChartIndicator.VOLUME_FOOTPRINT_DELTA, next)
                    o.copy(volumeFootprintDelta = next)
                }
                OverlayKey.INSIDE_BAR_PRO -> {
                    val next = !o.insideBarPro
                    syncIndicatorFlag(ChartIndicator.INSIDE_BAR_PRO, next)
                    o.copy(insideBarPro = next)
                }
                OverlayKey.FIVE_EMA_REVERSAL -> {
                    val next = !o.fiveEmaReversal
                    syncIndicatorFlag(ChartIndicator.FIVE_EMA_REVERSAL, next)
                    o.copy(fiveEmaReversal = next)
                }
                OverlayKey.FVG_IFVG_PRO -> {
                    val next = !o.fvgIfvgPro
                    syncIndicatorFlag(ChartIndicator.FVG_IFVG_PRO, next)
                    o.copy(fvgIfvgPro = next)
                }
                OverlayKey.LIQUIDITY_SWEEP_PRO -> {
                    val next = !o.liquiditySweepPro
                    syncIndicatorFlag(ChartIndicator.LIQUIDITY_SWEEP_PRO, next)
                    o.copy(liquiditySweepPro = next)
                }
                OverlayKey.VOLUME_HEATMAP -> {
                    val next = !o.volumeHeatmap
                    syncIndicatorFlag(ChartIndicator.VOLUME_HEATMAP, next)
                    o.copy(volumeHeatmap = next)
                }
                OverlayKey.DELTA_HEATMAP -> {
                    val next = !o.deltaHeatmap
                    syncIndicatorFlag(ChartIndicator.DELTA_HEATMAP, next)
                    o.copy(deltaHeatmap = next)
                }
                OverlayKey.LIQUIDITY_6_TYPES -> {
                    val next = !o.liquidity6Types
                    syncIndicatorFlag(ChartIndicator.LIQUIDITY_6_TYPES, next)
                    o.copy(liquidity6Types = next)
                }
                OverlayKey.SMC_PLAYBOOK -> {
                    val next = !o.smcPlaybook
                    syncIndicatorFlag(ChartIndicator.SMC_PLAYBOOK, next)
                    o.copy(smcPlaybook = next)
                }
                OverlayKey.MULTI_TF_VP -> {
                    val next = !o.multiTfVp
                    syncIndicatorFlag(ChartIndicator.MULTI_TF_VP, next)
                    o.copy(multiTfVp = next)
                }
                OverlayKey.DOUBLE_POC -> {
                    val next = !o.doublePoc
                    syncIndicatorFlag(ChartIndicator.DOUBLE_POC, next)
                    o.copy(doublePoc = next)
                }
                OverlayKey.CVD_VWAP_TRAP -> {
                    val next = !o.cvdVwapTrap
                    syncIndicatorFlag(ChartIndicator.CVD_VWAP_TRAP, next)
                    o.copy(cvdVwapTrap = next)
                }
                OverlayKey.MMC_CONCEPTS -> {
                    val next = !o.mmcConcepts
                    syncIndicatorFlag(ChartIndicator.MMC_CONCEPTS, next)
                    o.copy(mmcConcepts = next)
                }
                OverlayKey.ZONEX_SCANNERS -> {
                    val next = !o.zonexScanners
                    syncIndicatorFlag(ChartIndicator.ZONEX_SCANNERS, next)
                    o.copy(zonexScanners = next)
                }
            }
        }
    }

    fun updateFootprintConfig(transform: (FootprintConfig) -> FootprintConfig) {
        _interactive.update { it.copy(footprintConfig = transform(it.footprintConfig)) }
        recomputeSoon()
    }

    fun setFootprintDisplayMode(mode: FootprintDisplayMode) =
        updateFootprintConfig { it.copy(displayMode = mode) }

    fun setFootprintImbalanceRatio(ratio: Double) =
        updateFootprintConfig { it.copy(imbalanceRatio = ratio) }

    fun setFootprintRows(rows: Int) =
        updateFootprintConfig { it.copy(rowsPerBar = rows) }

    fun toggleFootprintValueArea() =
        updateFootprintConfig { it.copy(showValueArea = !it.showValueArea) }

    fun toggleFootprintRays() =
        updateFootprintConfig { it.copy(showStackedRays = !it.showStackedRays) }

    fun toggleFootprintUnfinished() =
        updateFootprintConfig { it.copy(showUnfinishedAuction = !it.showUnfinishedAuction) }

    fun toggleFootprintTable() =
        updateFootprintConfig { it.copy(showSummaryTable = !it.showSummaryTable) }

    fun updateLiquidityProfilerConfig(config: LiquidityDeltaProfilerConfig) {
        _interactive.update { it.copy(liquidityProfilerConfig = config) }
        if (config.showHtf) {
            val tf = _timeframe.value
            val profHtfTf = LiquidityDeltaProfilerEngine.resolveHtfTimeframe(tf, config.htfOption)
            if (profHtfTf != tf) {
                val curSym = _symbol.value
                viewModelScope.launch {
                    signalRepository.loadHistory(curSym, profHtfTf)
                    recomputeSoon()
                }
            }
        }
        recomputeSoon()
    }

    fun resetLiquidityProfilerConfig() {
        _interactive.update { it.copy(liquidityProfilerConfig = LiquidityDeltaProfilerConfig()) }
        recomputeSoon()
    }

    private fun syncIndicatorFlag(indicator: ChartIndicator, enabled: Boolean) {
        _activeIndicators.update { current ->
            if (enabled) current + indicator else current - indicator
        }
    }

    fun selectPattern(patternId: String?) {
        _interactive.update { cur ->
            val next = if (cur.selectedPatternId == patternId) null else patternId
            cur.copy(selectedPatternId = next, selectedZonexSetupId = null)
        }
    }

    fun dismissPatternTooltip() {
        _interactive.update { it.copy(selectedPatternId = null) }
    }

    fun selectZonexSetup(setupId: String?) {
        _interactive.update { cur ->
            val next = if (cur.selectedZonexSetupId == setupId) null else setupId
            cur.copy(selectedZonexSetupId = next, selectedPatternId = null)
        }
    }

    fun dismissZonexTooltip() {
        _interactive.update { it.copy(selectedZonexSetupId = null) }
    }

    fun buildZonexOrderRoute(setup: com.example.domain.zonex.ZonexChartSetup): InstrumentDetailRoute {
        val scale = uiState.value.instrument?.tickSize?.scale()?.coerceAtLeast(2) ?: 2
        fun fmt(v: Double) = BigDecimal.valueOf(v).setScale(scale, java.math.RoundingMode.HALF_UP).toPlainString()
        val tp = setup.tradePlan
        val product = if (uiState.value.timeframe.isIntraday) ProductType.INTRADAY else ProductType.CARRY_FORWARD
        return InstrumentDetailRoute(
            symbol = symbol,
            prefillSide = if (tp.isLong) OrderSide.BUY.name else OrderSide.SELL.name,
            prefillEntry = fmt(tp.entryPrice),
            prefillSl = fmt(tp.origSl),
            prefillTarget = fmt(tp.t1),
            prefillProduct = product.name,
            prefillValidity = if (product == ProductType.CARRY_FORWARD) ValidityType.GTT.name else ValidityType.DAY.name
        )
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

    private fun updateVwapPreferences(transform: (VwapBandsPreferences) -> VwapBandsPreferences) {
        val next = transform(_vwapBandsPrefs.value).sanitized()
        _vwapBandsPrefs.value = next
        _interactive.update { it.copy(vwapBandsConfig = next.toEngineConfig()) }
        viewModelScope.launch {
            tradingPreferencesRepository.updateVwapBandsPreferences(next)
        }
        recomputeSoon()
    }

    fun toggleVwapBandLevel(level: Int) {
        updateVwapPreferences { prefs ->
            when (level) {
                1 -> prefs.copy(showBand1 = !prefs.showBand1)
                2 -> prefs.copy(showBand2 = !prefs.showBand2)
                3 -> prefs.copy(showBand3 = !prefs.showBand3)
                else -> prefs
            }
        }
    }

    fun toggleVwapWeekly() {
        updateVwapPreferences { it.copy(showWeekly = !it.showWeekly) }
    }

    fun toggleVwapSignals() {
        updateVwapPreferences { it.copy(showSignals = !it.showSignals) }
    }

    fun toggleConfirmedCandles() {
        updateVwapPreferences { it.copy(showConfirmedCandles = !it.showConfirmedCandles) }
    }

    fun toggleVwapSource() {
        updateVwapPreferences { prefs ->
            val next = if (prefs.priceSourceName == VwapPriceSource.OHLC4.name) {
                VwapPriceSource.HLC3.name
            } else {
                VwapPriceSource.OHLC4.name
            }
            prefs.copy(priceSourceName = next)
        }
    }

    fun toggleVwapMcxUsAnchor() {
        updateVwapPreferences { it.copy(showMcxUsAnchor = !it.showMcxUsAnchor) }
    }

    fun setVwapMultiplier(band: Int, value: Double) {
        updateVwapPreferences { prefs ->
            when (band) {
                1 -> prefs.copy(mult1 = value)
                2 -> prefs.copy(mult2 = value)
                3 -> prefs.copy(mult3 = value)
                else -> prefs
            }
        }
    }

    fun toggleVwapAlertCondition(conditionKey: String) {
        updateVwapPreferences { prefs ->
            when (conditionKey) {
                "TOUCH_2SD" -> prefs.copy(alertTouch2Sd = !prefs.alertTouch2Sd)
                "BREAKOUT_1SD" -> prefs.copy(alertBreakout1Sd = !prefs.alertBreakout1Sd)
                "REJECTION_2SD" -> prefs.copy(alertRejection2Sd = !prefs.alertRejection2Sd)
                else -> prefs
            }
        }
    }

    fun toggleVwapAlertDelivery(channelKey: String) {
        updateVwapPreferences { prefs ->
            when (channelKey) {
                "PUSH" -> prefs.copy(pushAlertsEnabled = !prefs.pushAlertsEnabled)
                "BANNER" -> prefs.copy(inAppBannerEnabled = !prefs.inAppBannerEnabled)
                "SOUND" -> prefs.copy(soundAlertsEnabled = !prefs.soundAlertsEnabled)
                else -> prefs
            }
        }
    }

    fun saveVwapPresetForCurrentAssetGroup() {
        val inst = allInstrumentsState.value.firstOrNull { it.symbol.equals(_symbol.value, ignoreCase = true) }
        val group = VwapAssetGroup.fromSegment(inst?.segment, _symbol.value)
        updateVwapPreferences { it.withPresetSaved(group) }
        _modalStatusMessage.value = "Saved ${group.label} VWAP preset"
    }

    fun applyVwapPresetForAssetGroup(group: VwapAssetGroup) {
        updateVwapPreferences { it.withPresetApplied(group) }
        _modalStatusMessage.value = "Applied ${group.label} VWAP preset"
    }

    fun resetVwapBandsDefaults() {
        updateVwapPreferences { prefs ->
            VwapBandsPreferences.DEFAULT.copy(assetPresets = prefs.assetPresets)
        }
    }

    /**
     * One-tap paper trade prefill from a VWAP Bands Pro signal or OI Wall execution plan.
     * Snaps levels to tick, switches the trade dock to LIMIT with draft SL/Target, and expands it.
     */
    fun prefillTradeFromVwapSignal(
        isLong: Boolean,
        entry: Double,
        stopLoss: Double,
        target: Double,
        label: String
    ) {
        val inst = allInstrumentsState.value.firstOrNull { it.symbol.equals(_symbol.value, ignoreCase = true) }
        val tick = inst?.tickSize?.toDouble()?.takeIf { it > 0.0 }
            ?: com.example.domain.analysis.MultiAssetVwapBandsEngine.tickSizeFor(inst?.segment, _symbol.value)
        val snapEntry = com.example.domain.analysis.MultiAssetVwapBandsEngine.roundToTick(entry, tick)
        val snapSl = com.example.domain.analysis.MultiAssetVwapBandsEngine.roundToTick(stopLoss, tick)
        val snapTgt = com.example.domain.analysis.MultiAssetVwapBandsEngine.roundToTick(target, tick)
        val sideLabel = if (isLong) "BUY" else "SELL"
        _tradeOnChart.update {
            it.copy(
                expanded = true,
                orderType = OrderType.LIMIT,
                draftLimitPrice = snapEntry,
                draftSlPrice = snapSl,
                draftTargetPrice = snapTgt,
                statusMessage = "$sideLabel $label prefilled @ $snapEntry (SL $snapSl · T1 $snapTgt)",
                statusIsError = false
            )
        }
    }

    fun prefillTradeFromWallPlan(plan: VwapExecutionPlan) {
        prefillTradeFromVwapSignal(
            isLong = plan.isLongDirection,
            entry = plan.entryPrice,
            stopLoss = plan.stopLoss,
            target = plan.target1,
            label = plan.vehicleLabel
        )
    }

    fun openVwapScanner() {
        _vwapScannerState.update { it.copy(isOpen = true) }
        refreshVwapScanner()
    }

    fun closeVwapScanner() {
        _vwapScannerState.update { it.copy(isOpen = false) }
    }

    fun setVwapScannerFilter(group: VwapAssetGroup?) {
        _vwapScannerState.update { it.copy(selectedGroup = group) }
    }

    fun refreshVwapScanner() {
        val currentInsts = allInstrumentsState.value
        if (currentInsts.isEmpty()) return
        val tf = _timeframe.value
        val cfg = _interactive.value.vwapBandsConfig
        _vwapScannerState.update { it.copy(isScanning = true) }
        viewModelScope.launch {
            val rows = withContext(Dispatchers.Default) {
                // Sample across all 5 asset groups (up to 48 instruments for responsive scanning)
                val byGroup = currentInsts.groupBy { VwapAssetGroup.fromSegment(it.segment, it.symbol) }
                val candidates = VwapAssetGroup.entries.flatMap { g ->
                    byGroup[g].orEmpty().take(10)
                }.distinctBy { it.symbol.uppercase() }
                candidates.mapNotNull { inst ->
                    val bars = runCatching { signalRepository.getRecentCandles(inst.symbol, tf) }.getOrNull().orEmpty()
                    if (bars.size < 25) return@mapNotNull null
                    runCatching {
                        VwapWatchlistScanner.scanInstrument(inst, bars, tf, cfg)
                    }.getOrNull()
                }.let(VwapWatchlistScanner::sortRows)
            }
            _vwapScannerState.update {
                it.copy(
                    isScanning = false,
                    rows = rows,
                    lastScannedAtMillis = System.currentTimeMillis()
                )
            }
        }
    }

    private fun dispatchVwapLiveAlerts(
        symbol: String,
        tf: Timeframe,
        candles: List<com.example.domain.signal.Candle>,
        alerts: List<VwapAlertEvent>
    ) {
        if (alerts.isEmpty() || candles.isEmpty()) return
        val prefs = _vwapBandsPrefs.value
        val freshCutoff = (candles.lastIndex - 1).coerceAtLeast(0)
        val freshAlerts = alerts.filter { it.index >= freshCutoff }
        if (freshAlerts.isEmpty()) return

        for (alert in freshAlerts) {
            if (!prefs.isAlertEnabled(alert.kind)) continue
            val dedupeKey = "$symbol|${tf.name}|${alert.timestampMillis}|${alert.kind.name}"
            if (!dispatchedVwapAlertKeys.add(dedupeKey)) continue

            // Keep live feed bounded
            _vwapAlertFeed.update { prev ->
                (listOf(alert) + prev).distinctBy { "${it.timestampMillis}|${it.kind.name}" }.take(12)
            }
            val title = "$symbol ${alert.kind.shortLabel}"
            val body = alert.message
            if (prefs.inAppBannerEnabled) {
                val seg = allInstrumentsState.value
                    .firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
                    ?.segment ?: MarketSegment.NSE
                _triggeredAlertBanner.value = TriggeredPriceAlertEvent(
                    alert = PriceAlert(
                        id = "vwap_${alert.timestampMillis}_${alert.kind.name}",
                        symbol = symbol,
                        segment = seg,
                        targetPrice = BigDecimal.valueOf(alert.price),
                        condition = if (alert.kind.isBullish) PriceAlertCondition.ABOVE else PriceAlertCondition.BELOW,
                        note = body,
                        triggerKind = AlertTriggerKind.PRICE
                    ),
                    hitPrice = BigDecimal.valueOf(alert.price),
                    title = title,
                    message = body
                )
            }
            if (prefs.soundAlertsEnabled) {
                runCatching {
                    val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55)
                    tone.startTone(ToneGenerator.TONE_PROP_BEEP, 110)
                    viewModelScope.launch {
                        delay(180L)
                        runCatching { tone.release() }
                    }
                }
            }
            if (prefs.pushAlertsEnabled) {
                runCatching { tradeNotificationManager.notifyPriceAlert(title, body) }
            }
        }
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

    fun setAmdAnchorMode(mode: AmdRangeAnchorMode) {
        _interactive.update { it.copy(amdAnchorMode = mode) }
        recomputeSoon()
    }

    fun setAmdRowCount(rows: Int) {
        _interactive.update { it.copy(amdRowCount = rows.coerceIn(20, 40)) }
        recomputeSoon()
    }

    fun setAmdDeltaVetoEnabled(enabled: Boolean) {
        _interactive.update { it.copy(amdDeltaVetoEnabled = enabled) }
        recomputeSoon()
        viewModelScope.launch {
            tradingPreferencesRepository.updateDeltaValidationAtPocRetest(enabled)
        }
    }

    fun buildAmdFuturesOrderRoute(): InstrumentDetailRoute? {
        val amd = uiState.value.amdPocAnalysis ?: return null
        val dir = amd.direction ?: return null
        val entry = amd.entryPrice ?: return null
        val sl = amd.stopLossPrice ?: return null
        val target = amd.target2Price ?: amd.target1Price ?: return null
        val scale = uiState.value.instrument?.tickSize?.scale()?.coerceAtLeast(2) ?: 2
        fun fmt(v: Double) = BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP).toPlainString()
        val execSymbol = amd.compatibility.recommendedChartSymbol?.takeIf { !amd.compatibility.directChartingWorks } ?: amd.symbol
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

    fun resolveAmdOptionOrderRoute(strike: Int, optionType: String): InstrumentDetailRoute? {
        val amd = uiState.value.amdPocAnalysis ?: return null
        val allInsts = allInstrumentsState.value
        val root = when {
            amd.symbol.contains("BANKNIFTY", ignoreCase = true) -> "BANKNIFTY"
            amd.symbol.contains("SENSEX", ignoreCase = true) -> "SENSEX"
            amd.symbol.contains("NIFTY", ignoreCase = true) -> "NIFTY"
            amd.symbol.contains("CRUDE", ignoreCase = true) -> "CRUDEOIL"
            amd.symbol.contains("GOLD", ignoreCase = true) -> "GOLD"
            amd.symbol.contains("BTC", ignoreCase = true) -> "BTC"
            amd.symbol.contains("ETH", ignoreCase = true) -> "ETH"
            else -> amd.symbol.removeSuffix("FUT")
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
        val underlyingForChain = OptionChainEligibility.resolveUnderlyingForSymbol(amd.symbol)
            ?: amd.optionSuggestion?.underlyingFuturesSymbol?.let(OptionChainEligibility::resolveUnderlyingForSymbol)
        if (underlyingForChain != null) {
            openOptionChainModal(underlyingForChain)
            _modalStatusMessage.value = "Select $root $strike $optionType in Option Chain • Invalidation SL on Futures: ${amd.stopLossPrice?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "--"}"
        } else {
            _modalStatusMessage.value = "Option $root $strike $optionType ready — keep hard exit if ${amd.symbol} breaks ${amd.stopLossPrice?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "--"}"
        }
        return null
    }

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

    fun buildOneTapTicket(side: OrderSide, riskPercentOverride: Double? = null): OneTapChartTicket? {
        val state = uiState.value
        val inst = state.instrument
        val candles = state.analysis?.candles.orEmpty()
        val entry = inst?.ltp?.toDouble()?.takeIf { it > 0.0 }
            ?: candles.lastOrNull()?.close?.takeIf { it > 0.0 }
            ?: return null
        val segment = inst?.segment
            ?: if (state.symbol.contains("USD", ignoreCase = true)) MarketSegment.CRYPTO else MarketSegment.NSE
        val lotSize = inst?.lotSize?.coerceAtLeast(1) ?: 1
        val riskPct = (riskPercentOverride ?: state.riskPercent).coerceIn(0.25, 5.0)
        val atr14 = if (candles.size >= 15) {
            com.example.domain.strategy.TrailingAtrCalculator.computeWilderAtr(candles, 14)
        } else null
        val slDist = when {
            atr14 != null && atr14 > 0.0 -> atr14 * 1.5
            else -> entry * 0.01
        }
        val slBasis = if (atr14 != null && atr14 > 0.0) "1.5× ATR14" else "1.0% fallback"
        val sl = if (side == OrderSide.BUY) (entry - slDist).coerceAtLeast(0.01) else entry + slDist
        val target = if (side == OrderSide.BUY) entry + (slDist * 2.0) else (entry - (slDist * 2.0)).coerceAtLeast(0.01)
        val capital = state.accountCapital.toDouble().takeIf { it > 0.0 }
            ?: if (segment.isUsdDenominated) 10_000.0 else 1_000_000.0
        val qty = AdvancedIndicators.positionSizeForRisk(
            capital = capital,
            riskPercent = riskPct,
            entry = entry,
            stopLoss = sl,
            lotSize = lotSize
        )
        return OneTapChartTicket(
            symbol = inst?.symbol ?: state.symbol,
            segment = segment,
            side = side,
            entryPrice = entry,
            stopLoss = sl,
            targetPrice = target,
            quantity = qty,
            lotSize = lotSize,
            riskPercent = riskPct,
            riskAmount = kotlin.math.abs(entry - sl) * qty.coerceAtLeast(0),
            slBasisLabel = slBasis
        )
    }

    fun buildOneTapRoute(ticket: OneTapChartTicket): InstrumentDetailRoute {
        val scale = if (ticket.entryPrice < 10.0) 4 else 2
        fun fmt(v: Double) = BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP).toPlainString()
        return InstrumentDetailRoute(
            symbol = ticket.symbol,
            prefillSide = ticket.side.name,
            prefillEntry = fmt(ticket.entryPrice),
            prefillSl = fmt(ticket.stopLoss),
            prefillTarget = fmt(ticket.targetPrice),
            prefillProduct = ProductType.INTRADAY.name,
            prefillValidity = ValidityType.DAY.name,
            prefillQuantity = ticket.quantity.takeIf { it > 0 }?.toString(),
            prefillStrategyTag = "ONE_TAP_CHART"
        )
    }

    fun placeOneTapOrder(ticket: OneTapChartTicket, onResult: (Boolean, String) -> Unit) {
        if (ticket.quantity <= 0) {
            onResult(false, "Quantity is 0 for selected risk budget")
            return
        }
        val scale = if (ticket.entryPrice < 10.0) 4 else 2
        val req = OrderPlacementRequest(
            symbol = ticket.symbol,
            side = ticket.side,
            orderType = OrderType.MARKET,
            productType = ProductType.INTRADAY,
            quantity = ticket.quantity,
            slEnabled = true,
            slMode = RiskInputMode.PRICE,
            slValue = BigDecimal.valueOf(ticket.stopLoss).setScale(scale, RoundingMode.HALF_UP),
            targetEnabled = true,
            targetMode = RiskInputMode.PRICE,
            targetValue = BigDecimal.valueOf(ticket.targetPrice).setScale(scale, RoundingMode.HALF_UP),
            validityType = ValidityType.DAY,
            strategyTag = "ONE_TAP_CHART"
        )
        viewModelScope.launch {
            tradingRepository.placeOrder(req)
                .onSuccess {
                    onResult(true, "Placed ${ticket.side.name} ${ticket.quantity} ${ticket.symbol} (SL ${req.slValue})")
                }
                .onFailure { err ->
                    onResult(false, err.message ?: "Order rejected by risk guardrails")
                }
        }
    }

    private val recomputePending = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile
    private var lastRecomputeSignature: String? = null

    private fun recomputeSoon() {
        recomputePending.set(true)
        viewModelScope.launch { recompute() }
    }

    private fun startRefreshLoop(loadHistoryFirst: Boolean, force: Boolean = false) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            if (loadHistoryFirst) {
                _loading.value = true
                val tf = _timeframe.value
                val res = signalRepository.loadHistory(symbol, tf, force = force)
                runCatching { signalRepository.backfillGaps(symbol, tf) }
                val htf = _htf.value
                // AMD frames need hourly+ history as well.
                listOf(Timeframe.H1, Timeframe.H4, Timeframe.D1).forEach { frame ->
                    if (frame != tf) signalRepository.loadHistory(symbol, frame)
                }
                if (htf != null && htf != tf) signalRepository.loadHistory(symbol, htf)
                _historyNote.value = when {
                    signalRepository.hasRealHistory(symbol, tf) -> "Real exchange history + live ticks"
                    res.isFailure -> "Waiting for exchange history (${res.exceptionOrNull()?.message ?: "no history source"})"
                    else -> "Live-built candles"
                }
                _loading.value = false
            }
            while (isActive) {
                val appStarted = runCatching {
                    ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                }.getOrDefault(true)
                if (appStarted) {
                    recompute()
                }
                delay(REFRESH_MS)
            }
        }
    }

    private suspend fun recompute() {
        if (!isRecomputing.compareAndSet(false, true)) {
            recomputePending.set(true)
            return
        }
        try {
            do {
                recomputePending.set(false)
                recomputeInternal()
            } while (recomputePending.getAndSet(false))
        } finally {
            isRecomputing.set(false)
        }
    }

    private suspend fun recomputeInternal() {
        val curSym = _symbol.value
        val tf = _timeframe.value
        val rawHtf = _htf.value
        val htf = when {
            rawHtf != null && rawHtf.durationMillis > tf.durationMillis -> rawHtf
            _overlays.value.htfShadow -> tf.higherTimeframes.firstOrNull()
            else -> null
        }
        val instrumentSnapshot = signalRepository.getInstrumentSnapshot(curSym) ?: uiState.value.instrument
        val segment: MarketSegment? = instrumentSnapshot?.segment
        val rawCandles = signalRepository.getRecentCandles(curSym, tf)
        val isLiveIndian = segment == MarketSegment.NSE ||
            segment == MarketSegment.BSE ||
            segment == MarketSegment.MCX
        val fullCandles = if (rawCandles.isNotEmpty() || isLiveIndian) {
            rawCandles
        } else {
            FallbackCandleSynthesizer.synthesize(curSym, tf, instrumentSnapshot, count = 90)
        }
        val replaySnap = _replayState.value
        val candles = if (replaySnap.isActive && replaySnap.replayedCandles.isNotEmpty()) {
            replaySnap.replayedCandles
        } else {
            fullCandles
        }
        val h1 = signalRepository.getRecentCandles(curSym, Timeframe.H1)
        val h4 = signalRepository.getRecentCandles(curSym, Timeframe.H4)
        val d1 = signalRepository.getRecentCandles(curSym, Timeframe.D1)
        val ltfs = listOf(Timeframe.M1, Timeframe.M3, Timeframe.M5, Timeframe.M15).associateWith {
            signalRepository.getRecentCandles(curSym, it)
        }
        val renkoCfg = _interactive.value.renkoConfig
        val vwapCfg = _interactive.value.vwapBandsConfig
        val fpCfg = _interactive.value.footprintConfig
        val liveTrades = orderflowTapeRepository.tradesFor(curSym).value
        val visibleLimit = _visibleBars.value
        val lastBar = candles.lastOrNull()
        val recomputeSig = buildString {
            append(curSym).append('|').append(tf.name).append('|').append(htf?.name)
            append('|').append(segment?.name).append('|').append(candles.size)
            append('|').append(lastBar?.timestamp?.toEpochMilli()).append('|').append(lastBar?.close)
            append('|').append(lastBar?.high).append('|').append(lastBar?.low).append('|').append(lastBar?.volume)
            append('|').append(h1.size).append(':').append(h1.lastOrNull()?.close)
            append('|').append(h4.size).append(':').append(h4.lastOrNull()?.close)
            append('|').append(d1.size).append(':').append(d1.lastOrNull()?.close)
            append('|').append(ltfs.values.sumOf { it.size })
            append('|').append(liveTrades.size).append(':').append(liveTrades.firstOrNull()?.timestampMillis)
            append('|').append(visibleLimit).append('|').append(replaySnap.isActive).append(':').append(replaySnap.currentIndex)
            append('|').append(renkoCfg.hashCode()).append('|').append(vwapCfg.hashCode()).append('|').append(fpCfg.hashCode())
        }
        if (recomputeSig == lastRecomputeSignature) return
        lastRecomputeSignature = recomputeSig
        val computed = withContext(Dispatchers.Default) {
            val analysis = runCatching {
                if (candles.size >= 30) {
                    MarketAnalyzer.analyze(
                        candles = candles,
                        timeframe = tf,
                        segment = segment,
                        higherTimeframe = htf,
                        renkoConfig = renkoCfg,
                        vwapBandsConfig = vwapCfg,
                        footprintConfig = fpCfg,
                        symbol = curSym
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
                val whalePivotAnalysis = WhalePivotDeltaFlipEngine.evaluate(
                    candles = visibleCandles,
                    footprintBars = mergedFootprints,
                    segment = segment
                )
                val isEstimated = mergedFootprints.any { it.isAggressorEstimated } ||
                    deltaCvd.any { it.isEstimated }
                OrderflowComputed(
                    footprintBars = mergedFootprints,
                    deltaCvdSeries = deltaCvd,
                    volumeProfile = volumeProfile,
                    marketProfile = marketProfile,
                    powerTrades = powerTrades,
                    whalePivotAnalysis = whalePivotAnalysis,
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

            val amdState = _interactive.value
            val availableInstruments = allInstrumentsState.value
            val amdPoc = runCatching {
                AmdFrvpDeltaEngine.analyze(
                    symbol = curSym,
                    segment = segment ?: MarketSegment.NSE,
                    instrumentType = instrumentSnapshot?.type ?: InstrumentType.STOCK,
                    candles = candles,
                    liveTrades = liveTrades,
                    availableInstruments = availableInstruments,
                    anchorMode = amdState.amdAnchorMode,
                    manualStartIndex = amdState.measureStartIndex,
                    manualEndIndex = amdState.measureEndIndex,
                    rowCount = amdState.amdRowCount,
                    enableDeltaVeto = amdState.amdDeltaVetoEnabled
                )
            }.getOrNull()

            val spotSymForTtc = TrendikaterrTtcEngine.resolveSpotSymbol(curSym)
            val spotCandlesForTtc = if (spotSymForTtc != null && !spotSymForTtc.equals(curSym, ignoreCase = true)) {
                signalRepository.getRecentCandles(spotSymForTtc, tf).takeIf { it.size >= 15 }
            } else {
                null
            }
            val accountEq = uiState.value.accountCapital.toDouble()
                .takeIf { it.isFinite() && it >= 10_000.0 }
            val camarilla = runCatching {
                PivotLevelsCalculator.computeCamarilla(candles, segment)
            }.getOrNull()
            val fibonacci = runCatching {
                PivotLevelsCalculator.computeFibonacci(candles, segment)
            }.getOrNull()
            val engLiquidity = runCatching {
                EngineeredLiquidityAnalyzer.analyze(candles)
            }.getOrNull()
            val trendikaterr = runCatching {
                TrendikaterrTtcEngine.evaluate(
                    symbol = curSym,
                    candles = candles,
                    segment = segment,
                    instrumentType = instrumentSnapshot?.type,
                    instrumentLotSize = instrumentSnapshot?.lotSize,
                    spotCandles = spotCandlesForTtc,
                    accountEquityInr = accountEq
                )
            }.getOrNull()
            val liquidityProfiler = runCatching {
                val profCfg = amdState.liquidityProfilerConfig
                val profHtfTf = LiquidityDeltaProfilerEngine.resolveHtfTimeframe(tf, profCfg.htfOption)
                val profHtfCandles = if (profCfg.showHtf && profHtfTf != tf) {
                    val fetched = signalRepository.getRecentCandles(curSym, profHtfTf).takeIf { it.size >= 15 }
                    if (fetched != null && candles.isNotEmpty()) {
                        // Keep the latest HTF forming candle synchronized with live LTF ticks
                        val liveTip = candles.last()
                        val lastHtf = fetched.last()
                        val patchedLast = if (liveTip.timestamp >= lastHtf.timestamp) {
                            lastHtf.copy(
                                high = maxOf(lastHtf.high, liveTip.high),
                                low = minOf(lastHtf.low, liveTip.low),
                                close = liveTip.close
                            )
                        } else {
                            lastHtf
                        }
                        fetched.dropLast(1) + patchedLast
                    } else {
                        fetched
                    }
                } else {
                    null
                }
                LiquidityDeltaProfilerEngine.evaluate(
                    symbol = curSym,
                    candles = candles,
                    timeframe = tf,
                    segment = segment,
                    instrumentType = instrumentSnapshot?.type,
                    instrumentLotSize = instrumentSnapshot?.lotSize,
                    htfCandles = profHtfCandles,
                    config = profCfg
                )
            }.getOrNull()
            val oteFibEval = runCatching {
                OteFibonacciAnalyzer.findMostRecent(candles, maxLookbackBars = 24)
            }.getOrNull()
            val range26Eval = runCatching {
                Range26Calculator.computeLatest(candles, lookbackBars = 24)
            }.getOrNull()
            val vwapBacktest = runCatching {
                val snap = analysis?.vwapPro
                if (snap != null && snap.hasData) {
                    VwapBacktestEngine.evaluate(candles, snap.signals)
                } else {
                    VwapBacktestReport()
                }
            }.getOrDefault(VwapBacktestReport())
            val ocSnap = _optionChainModal.value.snapshot
            val vwapWall = runCatching {
                val snap = analysis?.vwapPro
                if (ocSnap != null && snap != null && snap.hasData) {
                    VwapOptionChainConfluenceMapper.evaluateSnapshot(
                        symbol = curSym,
                        segment = segment,
                        snapshot = ocSnap,
                        vwapSnapshot = snap,
                        lastClose = candles.lastOrNull()?.close,
                        bandMult = vwapCfg.mult2
                    )
                } else {
                    null
                }
            }.getOrNull()
            val confirmedCandles = runCatching {
                val snap = analysis?.vwapPro
                if (snap != null && snap.hasData) {
                    VwapCandlestickConfluenceEngine.scan(
                        candles = candles,
                        vwapSnapshot = snap,
                        segment = segment,
                        symbol = curSym,
                        mult1 = vwapCfg.mult1,
                        mult2 = vwapCfg.mult2,
                        mult3 = vwapCfg.mult3
                    )
                } else emptyList()
            }.getOrDefault(emptyList())
            val candleFamilyStats = runCatching {
                if (confirmedCandles.isNotEmpty()) {
                    VwapCandlestickConfluenceEngine.computeFamilyBreakdown(candles, confirmedCandles)
                } else emptyList()
            }.getOrDefault(emptyList())

            ComputedFrame(
                analysis = analysis,
                amd = amd,
                mdr = mdr,
                orderflow = orderflowComputed,
                growthvistaConfluence = confluence,
                growthvistaSignal = gvSignal,
                amdPocAnalysis = amdPoc,
                camarillaLevels = camarilla,
                fibonacciLevels = fibonacci,
                engineeredLiquidity = engLiquidity,
                trendikaterrTtc = trendikaterr,
                liquidityDeltaProfiler = liquidityProfiler,
                oteFibEvaluation = oteFibEval,
                range26Result = range26Eval,
                vwapBacktestReport = vwapBacktest,
                vwapWallConfluence = vwapWall,
                confirmedCandleSignals = confirmedCandles,
                candleFamilyBacktest = candleFamilyStats
            )
        }
        _computed.value = computed
        if (_overlays.value.vwapProBands) {
            val eligible = OptionChainEligibility.resolveUnderlyingForSymbol(curSym)
            if (eligible != null && _optionChainModal.value.snapshot == null && lastVwapPrefetchUnderlying != eligible) {
                lastVwapPrefetchUnderlying = eligible
                prefetchOptionChainPcr(eligible)
            }
        }
        if (!replaySnap.isActive && candles.size >= 2) {
            val prevIdx = candles.lastIndex - 1
            val currIdx = candles.lastIndex
            val prevClose = candles[prevIdx].close
            val currClose = candles[currIdx].close
            val prevEma11 = computed.trendikaterrTtc?.ema11?.getOrNull(prevIdx)
            val currEma11 = computed.trendikaterrTtc?.ema11?.getOrNull(currIdx)
            val prevVwap = computed.analysis?.vwap?.getOrNull(prevIdx)?.vwap
            val currVwap = computed.analysis?.vwap?.getOrNull(currIdx)?.vwap
            priceAlertRepository.evaluateIndicatorCrosses(
                symbol = curSym,
                prevClose = prevClose,
                currClose = currClose,
                prevEma11 = prevEma11,
                currEma11 = currEma11,
                prevVwap = prevVwap,
                currVwap = currVwap
            )
            computed.analysis?.vwapPro?.alertEvents?.let { vwapAlerts ->
                dispatchVwapLiveAlerts(curSym, tf, candles, vwapAlerts)
            }
        }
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
        val vwapBandsConfig: VwapBandsConfig = VwapBandsConfig(),
        val footprintConfig: FootprintConfig = FootprintConfig(),
        val selectedPatternId: String? = null,
        val selectedZonexSetupId: String? = null,
        val amdAnchorMode: AmdRangeAnchorMode = AmdRangeAnchorMode.AUTO_ACCUMULATION,
        val amdRowCount: Int = 28,
        val amdDeltaVetoEnabled: Boolean = true,
        val liquidityProfilerConfig: LiquidityDeltaProfilerConfig = LiquidityDeltaProfilerConfig()
    )

    private data class BaseStatusBits(
        val pan: Int,
        val loading: Boolean,
        val note: String,
        val risk: Double,
        val interactive: InteractiveChartState
    )

    private data class StatusBits(
        val pan: Int,
        val loading: Boolean,
        val note: String,
        val risk: Double,
        val interactive: InteractiveChartState,
        val replayState: BarReplayState,
        val replaySpeed: ReplaySpeed
    )

    private data class LiveOrderflowStreams(
        val depthSnapshot: DepthSnapshot?,
        val capabilities: Map<MarketSegment, DepthCapability>,
        val recentTrades: List<OrderflowTradeEvent>,
        val footprintPreset: FootprintColorPreset
    )

    private data class TradeOnChartBundle(
        val symbol: String,
        val spotIndices: List<Instrument>,
        val quickWatchlistSymbols: List<Instrument>,
        val openPosition: Position?,
        val pendingOrders: List<Order>,
        val tradeOnChart: TradeOnChartState
    )

    private data class AlertOverlayBundle(
        val alerts: List<PriceAlert>,
        val triggeredBanner: TriggeredPriceAlertEvent?,
        val recentlyCrossedIds: Set<String>
    )

    private data class StopChartAndPerfBundle(
        val indicesStopChart: IndicesStopChartState,
        val selectedPanelTab: ChartPanelTab,
        val instrumentPerformance: InstrumentJournalPerformance,
        val alertBundle: AlertOverlayBundle
    )

    private data class AnalyticalAndTradeBundle(
        val showPanel: Boolean,
        val optionChainModal: OptionChainModalState,
        val statusMessage: String?,
        val tradeBundle: TradeOnChartBundle,
        val indicesStopChart: IndicesStopChartState,
        val selectedPanelTab: ChartPanelTab,
        val instrumentPerformance: InstrumentJournalPerformance,
        val alertBundle: AlertOverlayBundle
    )

    companion object {
        private const val REFRESH_MS = 4_000L
    }
}

/** State of the multi-timeframe analysis sheet. */
data class MtfaUiState(
    val preset: MtfaPreset = MtfaPreset.DIT,
    val side: MtfaSide = MtfaSide.BOTH,
    val running: Boolean = false,
    val symbol: String = "",
    val report: MtfaReport? = null,
    val error: String? = null
)
