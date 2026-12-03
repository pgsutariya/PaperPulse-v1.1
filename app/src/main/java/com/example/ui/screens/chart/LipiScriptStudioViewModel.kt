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
import com.example.domain.indicators.ChainedTransformType
import com.example.domain.indicators.ExpandedIndicatorLibrary
import com.example.domain.indicators.IndicatorCatalogEntry
import com.example.domain.indicators.IndicatorCategory
import com.example.domain.indicators.IndicatorOnIndicatorEngine
import com.example.domain.indicators.IndicatorOnIndicatorResult
import com.example.domain.model.Instrument
import com.example.domain.scripting.LipiExecutionResult
import com.example.domain.scripting.LipiScriptEngine
import com.example.domain.scripting.LipiScriptTemplate
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import com.example.ui.navigation.LipiScriptRoute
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

/** Sub-tabs within [LipiScriptStudioScreen]. */
enum class LipiStudioTab(val label: String) {
    SCRIPT("Lipi Script"),
    INDICATORS("32+ Indicators & IoI"),
    DRAWINGS("Drawing Tools")
}

/** Immutable UI state for Lipi Script Studio, Expanded Indicators/IoI, and Drawing Tools. */
data class LipiStudioUiState(
    val activeTab: LipiStudioTab = LipiStudioTab.SCRIPT,
    val selectedSymbol: String = "RELIANCE",
    val selectedTimeframe: Timeframe = Timeframe.M15,
    val instruments: List<Instrument> = emptyList(),
    val candles: List<Candle> = emptyList(),
    val isLoadingCandles: Boolean = true,
    // Tab 1: Lipi Scripting
    val scriptSource: String = LipiScriptEngine.TEMPLATES.first().source,
    val executionResult: LipiExecutionResult = LipiExecutionResult(),
    // Tab 2: Expanded Indicator Library & Indicator-on-Indicator
    val selectedCategory: IndicatorCategory? = null,
    val baseIndicatorId: String = "rsi",
    val basePeriod: Int = 14,
    val chainedTransform: ChainedTransformType = ChainedTransformType.EMA,
    val chainedPeriod: Int = 9,
    val ioiResult: IndicatorOnIndicatorResult? = null,
    // Tab 3: Chart Drawing Tools
    val drawings: List<ChartDrawing> = emptyList(),
    val compiledDrawings: CompiledDrawingSet = CompiledDrawingSet()
)

/**
 * Coordinates Lipi script evaluation, 32+ technical indicator / Indicator-on-Indicator calculations,
 * and chart drawing compilation over real Room/feed OHLCV candles.
 */
@HiltViewModel
class LipiScriptStudioViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketDataRepository: MarketDataRepository,
    private val signalRepository: SignalRepository,
    private val candleDao: CandleDao,
    private val studioStore: ChartStudioStore
) : ViewModel() {

    private val route = runCatching {
        savedStateHandle.toRoute<LipiScriptRoute>()
    }.getOrDefault(LipiScriptRoute())

    private val _uiState = MutableStateFlow(
        LipiStudioUiState(
            selectedSymbol = route.symbol.ifBlank { "RELIANCE" }.uppercase(),
            scriptSource = studioStore.activeLipiSource.value
        )
    )
    val uiState: StateFlow<LipiStudioUiState> = _uiState.asStateFlow()

    private var candleJob: Job? = null

    init {
        viewModelScope.launch {
            marketDataRepository.instruments.collect { list ->
                _uiState.update { it.copy(instruments = list) }
            }
        }
        viewModelScope.launch {
            studioStore.drawingsBySymbol.collect { map ->
                val sym = _uiState.value.selectedSymbol
                val list = map[sym].orEmpty()
                _uiState.update {
                    it.copy(
                        drawings = list,
                        compiledDrawings = DrawingOverlayCompiler.compile(list)
                    )
                }
            }
        }
        loadCandles(_uiState.value.selectedSymbol, _uiState.value.selectedTimeframe)
    }

    /** Switches studio tabs. */
    fun selectTab(tab: LipiStudioTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    /** Switches active symbol and reloads candles, script plots, IoI, and drawings. */
    fun selectSymbol(symbol: String) {
        val clean = symbol.trim().uppercase()
        if (clean.isBlank() || clean == _uiState.value.selectedSymbol) return
        val drawings = studioStore.drawingsBySymbol.value[clean].orEmpty()
        _uiState.update {
            it.copy(
                selectedSymbol = clean,
                drawings = drawings,
                compiledDrawings = DrawingOverlayCompiler.compile(drawings),
                isLoadingCandles = true
            )
        }
        loadCandles(clean, _uiState.value.selectedTimeframe)
    }

    /** Switches active timeframe and reloads candles. */
    fun selectTimeframe(tf: Timeframe) {
        if (tf == _uiState.value.selectedTimeframe) return
        _uiState.update { it.copy(selectedTimeframe = tf, isLoadingCandles = true) }
        loadCandles(_uiState.value.selectedSymbol, tf)
    }

    /** Updates Lipi editor text. */
    fun updateScriptSource(source: String) {
        _uiState.update { it.copy(scriptSource = source) }
        studioStore.updateLipiSource(source)
    }

    /** Loads a built-in Lipi script template and evaluates it immediately. */
    fun applyTemplate(template: LipiScriptTemplate) {
        updateScriptSource(template.source)
        runScript()
    }

    /** Executes the current Lipi script against the loaded candles. */
    fun runScript() {
        val candles = _uiState.value.candles
        val source = _uiState.value.scriptSource
        viewModelScope.launch {
            val res = withContext(Dispatchers.Default) {
                LipiScriptEngine.execute(source, candles)
            }
            _uiState.update { it.copy(executionResult = res) }
        }
    }

    /** Filters the 32+ indicator catalog by category (`null` shows all). */
    fun selectCategory(category: IndicatorCategory?) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    /** Selects a base indicator from the catalog and updates Indicator-on-Indicator computation. */
    fun selectBaseIndicator(entry: IndicatorCatalogEntry) {
        _uiState.update { it.copy(baseIndicatorId = entry.id, basePeriod = entry.defaultPeriod) }
        recomputeIoi()
    }

    /** Updates Indicator-on-Indicator parameters and recomputes. */
    fun updateIoiParams(
        basePeriod: Int = _uiState.value.basePeriod,
        chainedTransform: ChainedTransformType = _uiState.value.chainedTransform,
        chainedPeriod: Int = _uiState.value.chainedPeriod
    ) {
        _uiState.update {
            it.copy(
                basePeriod = basePeriod.coerceIn(2, 200),
                chainedTransform = chainedTransform,
                chainedPeriod = chainedPeriod.coerceIn(2, 200)
            )
        }
        recomputeIoi()
    }

    /** Adds a drawing anchored to the active symbol's price/time range. */
    fun addDrawing(
        tool: DrawingToolType,
        label: String,
        priceStart: BigDecimal,
        priceEnd: BigDecimal
    ) {
        val candles = _uiState.value.candles
        val tEnd = candles.lastOrNull()?.timestamp?.epochSecond ?: (System.currentTimeMillis() / 1000L)
        val tStart = candles.getOrNull((candles.size - 24).coerceAtLeast(0))?.timestamp?.epochSecond ?: (tEnd - 3600L)
        val drawing = ChartDrawing(
            id = UUID.randomUUID().toString(),
            symbol = _uiState.value.selectedSymbol,
            tool = tool,
            label = label.ifBlank { tool.label },
            priceStart = priceStart.setScale(2, RoundingMode.HALF_UP),
            priceEnd = priceEnd.setScale(2, RoundingMode.HALF_UP),
            timeStartSec = tStart,
            timeEndSec = tEnd
        )
        studioStore.addDrawing(_uiState.value.selectedSymbol, drawing)
    }

    /** Removes one drawing from the active symbol. */
    fun removeDrawing(drawingId: String) {
        studioStore.removeDrawing(_uiState.value.selectedSymbol, drawingId)
    }

    /** Clears all drawings for the active symbol. */
    fun clearDrawings() {
        studioStore.clearDrawings(_uiState.value.selectedSymbol)
    }

    private fun loadCandles(symbol: String, tf: Timeframe) {
        candleJob?.cancel()
        candleJob = viewModelScope.launch {
            runCatching { signalRepository.loadHistory(symbol, tf) }
            val fromMem = signalRepository.getRecentCandles(symbol, tf)
            val candles = if (fromMem.isNotEmpty()) {
                fromMem
            } else {
                withContext(Dispatchers.IO) {
                    candleDao.getRecent(symbol, tf, limit = 240).reversed().map { it.toDomain() }
                }
            }
            val scriptRes = withContext(Dispatchers.Default) {
                LipiScriptEngine.execute(_uiState.value.scriptSource, candles)
            }
            val state = _uiState.value
            val ioi = withContext(Dispatchers.Default) {
                if (candles.isNotEmpty()) {
                    IndicatorOnIndicatorEngine.compute(
                        candles = candles,
                        baseIndicatorId = state.baseIndicatorId,
                        basePeriod = state.basePeriod,
                        chainedTransform = state.chainedTransform,
                        chainedPeriod = state.chainedPeriod
                    )
                } else null
            }
            _uiState.update {
                it.copy(
                    candles = candles,
                    isLoadingCandles = false,
                    executionResult = scriptRes,
                    ioiResult = ioi
                )
            }
        }
    }

    private fun recomputeIoi() {
        val state = _uiState.value
        if (state.candles.isEmpty()) return
        viewModelScope.launch {
            val res = withContext(Dispatchers.Default) {
                IndicatorOnIndicatorEngine.compute(
                    candles = state.candles,
                    baseIndicatorId = state.baseIndicatorId,
                    basePeriod = state.basePeriod,
                    chainedTransform = state.chainedTransform,
                    chainedPeriod = state.chainedPeriod
                )
            }
            _uiState.update { it.copy(ioiResult = res) }
        }
    }
}
