package com.example.ui.screens.chart

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.chart.ChartStudioStore
import com.example.data.local.CandleDao
import com.example.data.local.toDomain
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.SignalRepository
import com.example.domain.chart.ChartDrawing
import com.example.domain.chart.CompiledDrawingSet
import com.example.domain.chart.DrawingOverlayCompiler
import com.example.domain.chart.DrawingToolType
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.model.Order
import com.example.domain.model.OrderPlacementRequest
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderStatus
import com.example.domain.model.OrderType
import com.example.domain.model.Position
import com.example.domain.model.ProductType
import com.example.domain.model.RiskInputMode
import com.example.domain.scripting.LipiExecutionResult
import com.example.domain.scripting.LipiScriptEngine
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import com.example.ui.navigation.GoChartingRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import javax.inject.Inject

/** Immutable UI state for [GoChartingScreen]. */
data class GoChartingUiState(
    val selectedSymbol: String = "NIFTY",
    val selectedTimeframe: Timeframe = Timeframe.M15,
    val chartStyle: GoChartStyle = GoChartStyle.CANDLES,
    val instruments: List<Instrument> = emptyList(),
    val spotIndices: List<Instrument> = emptyList(),
    val activeInstrument: Instrument? = null,
    val openPosition: Position? = null,
    val pendingOrders: List<Order> = emptyList(),
    val candles: List<Candle> = emptyList(),
    val isLoading: Boolean = true,
    val showLipiOverlay: Boolean = true,
    val lipiResult: LipiExecutionResult = LipiExecutionResult(),
    val drawings: List<ChartDrawing> = emptyList(),
    val compiledDrawings: CompiledDrawingSet = CompiledDrawingSet(),
    val tradeOnChart: TradeOnChartState = TradeOnChartState(expanded = true),
    val engineStatusLabel: String = "GoCharting OSS Canvas",
    val fitSignal: Int = 0
)

/**
 * Coordinates the dedicated GoCharting Open-Source Chart screen, syncing real OHLCV candles,
 * Indices Spot switching, Trade-on-Chart execution, active Lipi script overlays, and in-WebView
 * Drawing Tools without replacing Lightweight Charts.
 */
@HiltViewModel
class GoChartingViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketDataRepository: MarketDataRepository,
    private val tradingRepository: TradingRepository,
    private val signalRepository: SignalRepository,
    private val candleDao: CandleDao,
    private val studioStore: ChartStudioStore
) : ViewModel() {

    private val route = runCatching {
        savedStateHandle.toRoute<GoChartingRoute>()
    }.getOrDefault(GoChartingRoute())

    private val _uiState = MutableStateFlow(
        GoChartingUiState(
            selectedSymbol = route.symbol.ifBlank { "NIFTY" }.uppercase()
        )
    )
    val uiState: StateFlow<GoChartingUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            marketDataRepository.ensureSeeded()
        }
        viewModelScope.launch {
            marketDataRepository.instruments.collect { list ->
                val bySym = list.associateBy { it.symbol.uppercase() }
                val spots = SPOT_INDEX_SYMBOLS.mapNotNull { bySym[it] }
                _uiState.update { state ->
                    val active = bySym[state.selectedSymbol.uppercase()]
                    state.copy(
                        instruments = list,
                        spotIndices = spots,
                        activeInstrument = active
                    )
                }
            }
        }
        viewModelScope.launch {
            tradingRepository.positions.collect { positions ->
                _uiState.update { state ->
                    val pos = positions.firstOrNull { it.symbol.equals(state.selectedSymbol, ignoreCase = true) }
                    state.copy(openPosition = pos)
                }
            }
        }
        viewModelScope.launch {
            tradingRepository.orders.collect { orders ->
                _uiState.update { state ->
                    val pending = orders.filter {
                        it.symbol.equals(state.selectedSymbol, ignoreCase = true) && it.status == OrderStatus.PENDING
                    }
                    state.copy(pendingOrders = pending)
                }
            }
        }
        viewModelScope.launch {
            studioStore.drawingsBySymbol.collect { map ->
                val list = map[_uiState.value.selectedSymbol].orEmpty()
                _uiState.update {
                    it.copy(drawings = list, compiledDrawings = DrawingOverlayCompiler.compile(list))
                }
            }
        }
        viewModelScope.launch {
            studioStore.activeLipiSource.collect { source ->
                val candles = _uiState.value.candles
                if (candles.isNotEmpty()) {
                    val res = withContext(Dispatchers.Default) { LipiScriptEngine.execute(source, candles) }
                    _uiState.update { it.copy(lipiResult = res) }
                }
            }
        }
        loadCandles(_uiState.value.selectedSymbol, _uiState.value.selectedTimeframe)
    }

    /** Switches active symbol and reloads candles, open position, and symbol-scoped drawings. */
    fun selectSymbol(symbol: String) {
        val clean = symbol.trim().uppercase()
        if (clean.isBlank() || clean == _uiState.value.selectedSymbol) return
        val drawings = studioStore.drawingsBySymbol.value[clean].orEmpty()
        val active = _uiState.value.instruments.firstOrNull { it.symbol.equals(clean, ignoreCase = true) }
        _uiState.update {
            it.copy(
                selectedSymbol = clean,
                activeInstrument = active,
                openPosition = null,
                isLoading = true,
                drawings = drawings,
                compiledDrawings = DrawingOverlayCompiler.compile(drawings),
                tradeOnChart = it.tradeOnChart.copy(
                    draftLimitPrice = null,
                    draftSlPrice = null,
                    draftTargetPrice = null,
                    activePickTarget = ChartTapPickTarget.NONE,
                    statusMessage = null
                )
            )
        }
        loadCandles(clean, _uiState.value.selectedTimeframe)
    }

    /** Switches chart interval. */
    fun selectTimeframe(tf: Timeframe) {
        if (tf == _uiState.value.selectedTimeframe) return
        _uiState.update { it.copy(selectedTimeframe = tf, isLoading = true) }
        loadCandles(_uiState.value.selectedSymbol, tf)
    }

    /** Changes chart rendering style (Candles, Heikin-Ashi, Line). */
    fun selectStyle(style: GoChartStyle) {
        _uiState.update { it.copy(chartStyle = style) }
    }

    /** Toggles Lipi script plot overlay rendering inside the WebView. */
    fun toggleLipiOverlay() {
        _uiState.update { it.copy(showLipiOverlay = !it.showLipiOverlay) }
    }

    /** Toggles Trade-on-Chart dock visibility. */
    fun toggleTradeDock() {
        _uiState.update { it.copy(tradeOnChart = it.tradeOnChart.copy(expanded = !it.tradeOnChart.expanded)) }
    }

    /** Signals the WebView to reset zoom/pan to fit recent candles. */
    fun fitContent() {
        _uiState.update { it.copy(fitSignal = it.fitSignal + 1) }
    }

    /** Updates engine status badge when optional external GoCharting SDK connects. */
    fun onEngineStatus(status: String) {
        _uiState.update { it.copy(engineStatusLabel = status) }
    }

    // ---- Trade-on-Chart controls ----

    fun setLots(lots: Int) {
        _uiState.update { it.copy(tradeOnChart = it.tradeOnChart.copy(lots = lots.coerceIn(1, 100), statusMessage = null)) }
    }

    fun setOrderType(type: OrderType) {
        val ltp = _uiState.value.activeInstrument?.ltp?.toDouble()
            ?: _uiState.value.candles.lastOrNull()?.close
        _uiState.update { s ->
            val nextLimit = if (type == OrderType.LIMIT && s.tradeOnChart.draftLimitPrice == null) ltp else s.tradeOnChart.draftLimitPrice
            s.copy(tradeOnChart = s.tradeOnChart.copy(orderType = type, draftLimitPrice = nextLimit, statusMessage = null))
        }
    }

    fun toggleProductType() {
        _uiState.update { s ->
            val next = if (s.tradeOnChart.productType == ProductType.INTRADAY) ProductType.CARRY_FORWARD else ProductType.INTRADAY
            s.copy(tradeOnChart = s.tradeOnChart.copy(productType = next))
        }
    }

    fun setRiskPreset(preset: QuickRiskPreset) {
        _uiState.update {
            it.copy(
                tradeOnChart = it.tradeOnChart.copy(
                    riskPreset = preset,
                    draftSlPrice = null,
                    draftTargetPrice = null,
                    statusMessage = null
                )
            )
        }
    }

    fun setTapPickTarget(target: ChartTapPickTarget) {
        _uiState.update {
            it.copy(
                tradeOnChart = it.tradeOnChart.copy(
                    activePickTarget = target,
                    statusMessage = if (target != ChartTapPickTarget.NONE) "Tap anywhere on the chart to set ${target.label}" else null,
                    statusIsError = false
                )
            )
        }
    }

    fun clearDraftLevels() {
        _uiState.update {
            it.copy(
                tradeOnChart = it.tradeOnChart.copy(
                    draftLimitPrice = null,
                    draftSlPrice = null,
                    draftTargetPrice = null,
                    activePickTarget = ChartTapPickTarget.NONE,
                    statusMessage = null
                )
            )
        }
    }

    fun onChartPriceTapped(rawPrice: Double) {
        val target = _uiState.value.tradeOnChart.activePickTarget
        if (target == ChartTapPickTarget.NONE || !rawPrice.isFinite() || rawPrice <= 0.0) return
        val tick = _uiState.value.activeInstrument?.tickSize ?: BigDecimal("0.05")
        val rounded = RiskMath.roundToTick(BigDecimal.valueOf(rawPrice), tick).toDouble()
        _uiState.update { s ->
            val updated = when (target) {
                ChartTapPickTarget.LIMIT_ENTRY -> s.tradeOnChart.copy(
                    orderType = OrderType.LIMIT,
                    draftLimitPrice = rounded,
                    activePickTarget = ChartTapPickTarget.NONE,
                    statusMessage = "Limit Entry set at $rounded",
                    statusIsError = false
                )
                ChartTapPickTarget.STOP_LOSS -> s.tradeOnChart.copy(
                    draftSlPrice = rounded,
                    activePickTarget = ChartTapPickTarget.NONE,
                    statusMessage = "Stop Loss line set at $rounded",
                    statusIsError = false
                )
                ChartTapPickTarget.TARGET -> s.tradeOnChart.copy(
                    draftTargetPrice = rounded,
                    activePickTarget = ChartTapPickTarget.NONE,
                    statusMessage = "Target line set at $rounded",
                    statusIsError = false
                )
                ChartTapPickTarget.NONE -> s.tradeOnChart
            }
            s.copy(tradeOnChart = updated)
        }
    }

    fun placeTradeOnChartOrder(side: OrderSide) {
        val state = _uiState.value
        val inst = state.activeInstrument
        val toc = state.tradeOnChart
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

        _uiState.update { it.copy(tradeOnChart = it.tradeOnChart.copy(isSubmitting = true, statusMessage = null)) }
        viewModelScope.launch {
            val result = tradingRepository.placeOrder(
                OrderPlacementRequest(
                    symbol = state.selectedSymbol,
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
                    _uiState.update {
                        it.copy(
                            tradeOnChart = it.tradeOnChart.copy(
                                isSubmitting = false,
                                statusMessage = msg,
                                statusIsError = false,
                                draftLimitPrice = null,
                                draftSlPrice = null,
                                draftTargetPrice = null,
                                activePickTarget = ChartTapPickTarget.NONE
                            )
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            tradeOnChart = it.tradeOnChart.copy(
                                isSubmitting = false,
                                statusMessage = err.message ?: "Order failed",
                                statusIsError = true
                            )
                        )
                    }
                }
            )
        }
    }

    fun exitOpenPosition() {
        val pos = _uiState.value.openPosition ?: return
        _uiState.update { it.copy(tradeOnChart = it.tradeOnChart.copy(isSubmitting = true, statusMessage = null)) }
        viewModelScope.launch {
            val result = tradingRepository.exitPositionAtMarket(pos.id)
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            tradeOnChart = it.tradeOnChart.copy(
                                isSubmitting = false,
                                statusMessage = "Exited ${pos.symbol} position at market",
                                statusIsError = false
                            )
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            tradeOnChart = it.tradeOnChart.copy(
                                isSubmitting = false,
                                statusMessage = err.message ?: "Exit failed",
                                statusIsError = true
                            )
                        )
                    }
                }
            )
        }
    }

    fun cancelPendingOrder(orderId: String) {
        viewModelScope.launch {
            val res = tradingRepository.cancelOrder(orderId)
            res.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(tradeOnChart = it.tradeOnChart.copy(statusMessage = "Pending order cancelled", statusIsError = false))
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(tradeOnChart = it.tradeOnChart.copy(statusMessage = err.message ?: "Cancel failed", statusIsError = true))
                    }
                }
            )
        }
    }

    /** Adds a quick drawing (Horizontal Line, Fibonacci Retracement, Trendline, or Zone) anchored to recent price action. */
    fun addQuickDrawing(tool: DrawingToolType) {
        val candles = _uiState.value.candles
        if (candles.isEmpty()) return
        val window = candles.takeLast(35)
        val hi = window.maxOf { it.high }
        val lo = window.minOf { it.low }
        val last = window.last().close
        val tStart = window.first().timestamp.epochSecond
        val tEnd = window.last().timestamp.epochSecond

        val pStart = when (tool) {
            DrawingToolType.HORIZONTAL_LINE -> BigDecimal.valueOf(last)
            DrawingToolType.RECTANGLE_ZONE -> BigDecimal.valueOf(lo + (hi - lo) * 0.25)
            else -> BigDecimal.valueOf(hi)
        }.setScale(2, RoundingMode.HALF_UP)

        val pEnd = when (tool) {
            DrawingToolType.HORIZONTAL_LINE -> pStart
            DrawingToolType.RECTANGLE_ZONE -> BigDecimal.valueOf(lo)
            else -> BigDecimal.valueOf(lo)
        }.setScale(2, RoundingMode.HALF_UP)

        val drawing = ChartDrawing(
            id = UUID.randomUUID().toString(),
            symbol = _uiState.value.selectedSymbol,
            tool = tool,
            label = "${tool.label} #${_uiState.value.drawings.size + 1}",
            priceStart = pStart,
            priceEnd = pEnd,
            timeStartSec = tStart,
            timeEndSec = tEnd
        )
        studioStore.addDrawing(_uiState.value.selectedSymbol, drawing)
    }

    /** Clears all drawings for the active symbol. */
    fun clearDrawings() {
        studioStore.clearDrawings(_uiState.value.selectedSymbol)
    }

    private fun loadCandles(symbol: String, tf: Timeframe) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val currentInst = _uiState.value.instruments.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
            val isLiveIndian = currentInst?.segment == MarketSegment.NSE ||
                currentInst?.segment == MarketSegment.BSE ||
                currentInst?.segment == MarketSegment.MCX
            // Clear stale previous symbol/timeframe candles immediately while loading.
            _uiState.update { it.copy(candles = emptyList(), isLoading = true) }
            if (!isLiveIndian) {
                val immediate = FallbackCandleSynthesizer.synthesize(symbol, tf, currentInst)
                val immediateLipi = withContext(Dispatchers.Default) {
                    LipiScriptEngine.execute(studioStore.activeLipiSource.value, immediate)
                }
                _uiState.update {
                    it.copy(candles = immediate, lipiResult = immediateLipi, isLoading = true)
                }
            }

            runCatching { signalRepository.loadHistory(symbol, tf) }
            runCatching { signalRepository.backfillGaps(symbol, tf) }
            val mem = signalRepository.getRecentCandles(symbol, tf)
            val fromDbOrMem = if (mem.isNotEmpty()) {
                mem
            } else {
                withContext(Dispatchers.IO) {
                    candleDao.getRecent(symbol, tf, limit = 240).reversed().map { it.toDomain() }
                }
            }
            val finalCandles = if (fromDbOrMem.isNotEmpty() || isLiveIndian) {
                fromDbOrMem
            } else {
                val inst = _uiState.value.instruments.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
                FallbackCandleSynthesizer.synthesize(symbol, tf, inst)
            }
            val lipiRes = withContext(Dispatchers.Default) {
                LipiScriptEngine.execute(studioStore.activeLipiSource.value, finalCandles)
            }
            _uiState.update {
                it.copy(
                    candles = finalCandles,
                    isLoading = false,
                    lipiResult = lipiRes,
                    fitSignal = it.fitSignal + 1
                )
            }
        }
    }
}
