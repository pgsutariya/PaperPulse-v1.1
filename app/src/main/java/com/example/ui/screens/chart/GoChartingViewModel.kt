package com.example.ui.screens.chart

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.chart.ChartStudioStore
import com.example.data.local.CandleDao
import com.example.data.local.toDomain
import com.example.data.repository.MarketDataRepository
import com.example.data.signal.SignalRepository
import com.example.domain.chart.ChartDrawing
import com.example.domain.chart.CompiledDrawingSet
import com.example.domain.chart.DrawingOverlayCompiler
import com.example.domain.chart.DrawingToolType
import com.example.domain.model.Instrument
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
    val selectedSymbol: String = "RELIANCE",
    val selectedTimeframe: Timeframe = Timeframe.M15,
    val chartStyle: GoChartStyle = GoChartStyle.CANDLES,
    val instruments: List<Instrument> = emptyList(),
    val candles: List<Candle> = emptyList(),
    val isLoading: Boolean = true,
    val showLipiOverlay: Boolean = true,
    val lipiResult: LipiExecutionResult = LipiExecutionResult(),
    val drawings: List<ChartDrawing> = emptyList(),
    val compiledDrawings: CompiledDrawingSet = CompiledDrawingSet(),
    val engineStatusLabel: String = "GoCharting OSS Canvas",
    val fitSignal: Int = 0
)

/**
 * Coordinates the dedicated GoCharting Open-Source Chart screen, syncing real OHLCV candles,
 * active Lipi script overlays, and in-WebView Drawing Tools without replacing Lightweight Charts.
 */
@HiltViewModel
class GoChartingViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketDataRepository: MarketDataRepository,
    private val signalRepository: SignalRepository,
    private val candleDao: CandleDao,
    private val studioStore: ChartStudioStore
) : ViewModel() {

    private val route = runCatching {
        savedStateHandle.toRoute<GoChartingRoute>()
    }.getOrDefault(GoChartingRoute())

    private val _uiState = MutableStateFlow(
        GoChartingUiState(
            selectedSymbol = route.symbol.ifBlank { "RELIANCE" }.uppercase()
        )
    )
    val uiState: StateFlow<GoChartingUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            marketDataRepository.instruments.collect { list ->
                _uiState.update { it.copy(instruments = list) }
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

    /** Switches active symbol and reloads candles and symbol-scoped drawings. */
    fun selectSymbol(symbol: String) {
        val clean = symbol.trim().uppercase()
        if (clean.isBlank() || clean == _uiState.value.selectedSymbol) return
        val drawings = studioStore.drawingsBySymbol.value[clean].orEmpty()
        _uiState.update {
            it.copy(
                selectedSymbol = clean,
                isLoading = true,
                drawings = drawings,
                compiledDrawings = DrawingOverlayCompiler.compile(drawings)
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

    /** Signals the WebView to reset zoom/pan to fit recent candles. */
    fun fitContent() {
        _uiState.update { it.copy(fitSignal = it.fitSignal + 1) }
    }

    /** Updates engine status badge when optional external GoCharting SDK connects. */
    fun onEngineStatus(status: String) {
        _uiState.update { it.copy(engineStatusLabel = status) }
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
            runCatching { signalRepository.loadHistory(symbol, tf) }
            val mem = signalRepository.getRecentCandles(symbol, tf)
            val candles = if (mem.isNotEmpty()) {
                mem
            } else {
                withContext(Dispatchers.IO) {
                    candleDao.getRecent(symbol, tf, limit = 240).reversed().map { it.toDomain() }
                }
            }
            val lipiRes = withContext(Dispatchers.Default) {
                LipiScriptEngine.execute(studioStore.activeLipiSource.value, candles)
            }
            _uiState.update {
                it.copy(
                    candles = candles,
                    isLoading = false,
                    lipiResult = lipiRes
                )
            }
        }
    }
}
