package com.example.ui.screens.chart

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.feed.live.AngelScripSearchResult
import com.example.data.local.CandleDao
import com.example.data.local.toDomain
import com.example.data.repository.MarketDataRepository
import com.example.data.signal.SignalRepository
import com.example.data.workspace.WorkspaceRepository
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import com.example.domain.workspace.ChartCellConfig
import com.example.domain.workspace.ChartLayoutMode
import com.example.domain.workspace.SavedWorkspace
import com.example.domain.workspace.WorkspacePolicy
import com.example.ui.navigation.MultiChartRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import javax.inject.Inject

/**
 * Independent state for one chart cell in the Phase 6.3 Multi-Chart grid.
 *
 * Each cell has a unique [cellId] mapped 1:1 to an isolated `PaperPulseBridgeImpl` instance.
 */
data class MultiChartCellState(
    val cellId: String,
    val symbol: String,
    val segment: MarketSegment = MarketSegment.NSE,
    val timeframe: Timeframe = Timeframe.M5,
    val candles: List<Candle> = emptyList(),
    val sma20: List<Double?> = emptyList(),
    val showSma20: Boolean = true,
    val showVolume: Boolean = true,
    val isLoading: Boolean = true,
    val fitContentSignal: Int = 0
)

/** Immutable UI state for [MultiChartScreen]. */
data class MultiChartUiState(
    val layoutMode: ChartLayoutMode = ChartLayoutMode.GRID_2X2,
    val cells: List<MultiChartCellState> = emptyList(),
    val availableInstruments: List<Instrument> = emptyList(),
    val savedWorkspaces: List<SavedWorkspace> = emptyList(),
    val activeWorkspaceName: String? = null,
    val policy: WorkspacePolicy = WorkspacePolicy(),
    val liveSearchResults: List<AngelScripSearchResult> = emptyList(),
    val isLiveSearching: Boolean = false,
    val addingToken: String? = null
)

private data class MultiChartLiveSearchState(
    val results: List<AngelScripSearchResult> = emptyList(),
    val isSearching: Boolean = false,
    val addingToken: String? = null
)

/**
 * Coordinates up to [WorkspacePolicy.maxConcurrentCharts] independent Lightweight Charts cells
 * (Free-tier default: 4 in a 2×2 grid; configurable up to 8 for Premium), with per-cell candle
 * loading and Room-persisted Workspace Save/Load.
 */
@HiltViewModel
class MultiChartViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketDataRepository: MarketDataRepository,
    private val signalRepository: SignalRepository,
    private val candleDao: CandleDao,
    private val workspaceRepository: WorkspaceRepository
) : ViewModel() {

    private val route = runCatching {
        savedStateHandle.toRoute<MultiChartRoute>()
    }.getOrDefault(MultiChartRoute())

    val policy: WorkspacePolicy = workspaceRepository.policy

    private val _layoutMode = MutableStateFlow(ChartLayoutMode.GRID_2X2)
    private val _cells = MutableStateFlow<List<MultiChartCellState>>(defaultCells(ChartLayoutMode.GRID_2X2))
    private val _activeWorkspaceName = MutableStateFlow<String?>(null)
    private val _liveSearchState = MutableStateFlow(MultiChartLiveSearchState())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val cellLoadJobs = HashMap<String, Job>()
    private var liveSearchJob: Job? = null

    val uiState: StateFlow<MultiChartUiState> = combine(
        _layoutMode,
        _cells,
        marketDataRepository.instruments,
        workspaceRepository.savedWorkspaces,
        _activeWorkspaceName,
        _liveSearchState
    ) { values ->
        val layout = values[0] as ChartLayoutMode
        @Suppress("UNCHECKED_CAST")
        val cells = values[1] as List<MultiChartCellState>
        @Suppress("UNCHECKED_CAST")
        val instruments = values[2] as List<Instrument>
        @Suppress("UNCHECKED_CAST")
        val workspaces = values[3] as List<SavedWorkspace>
        val wsName = values[4] as String?
        val liveSearch = values[5] as MultiChartLiveSearchState

        val segMap = instruments.associate { it.symbol to it.segment }
        val enriched = cells.map { cell ->
            cell.copy(segment = segMap[cell.symbol] ?: cell.segment)
        }
        MultiChartUiState(
            layoutMode = layout,
            cells = enriched,
            availableInstruments = instruments,
            savedWorkspaces = workspaces,
            activeWorkspaceName = wsName,
            policy = policy,
            liveSearchResults = liveSearch.results,
            isLiveSearching = liveSearch.isSearching,
            addingToken = liveSearch.addingToken
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MultiChartUiState(
            layoutMode = ChartLayoutMode.GRID_2X2,
            cells = _cells.value,
            policy = policy
        )
    )

    init {
        viewModelScope.launch {
            val instruments = marketDataRepository.instruments.first { it.isNotEmpty() }
            val requestedWsId = route.workspaceId
            if (!requestedWsId.isNullOrBlank()) {
                val loaded = workspaceRepository.loadWorkspace(requestedWsId).getOrNull()
                if (loaded != null) {
                    applyWorkspaceSnapshot(loaded, instruments)
                    return@launch
                }
            }
            // Seed initial 4 symbols from the user's real universe
            val defaults = defaultCells(ChartLayoutMode.GRID_2X2, instruments)
            _cells.value = defaults
            defaults.forEach { loadCellCandles(it.cellId, it.symbol, it.timeframe) }
        }
    }

    /** Switches between 1-chart, 2-chart, and 2×2 (4-chart) layouts within [WorkspacePolicy.maxConcurrentCharts]. */
    fun setLayoutMode(mode: ChartLayoutMode) {
        val targetCount = policy.clampConcurrentCharts(mode.defaultCellCount)
        _layoutMode.value = mode
        val current = _cells.value
        val instruments = uiState.value.availableInstruments
        val nextCells = if (current.size >= targetCount) {
            current.take(targetCount)
        } else {
            val pool = defaultCells(ChartLayoutMode.GRID_2X2, instruments)
            val added = (current.size until targetCount).map { idx ->
                pool.getOrElse(idx) {
                    MultiChartCellState(
                        cellId = "cell_${idx + 1}",
                        symbol = instruments.getOrNull(idx)?.symbol ?: "RELIANCE",
                        segment = instruments.getOrNull(idx)?.segment ?: MarketSegment.NSE,
                        timeframe = Timeframe.M5
                    )
                }
            }
            current + added
        }
        _cells.value = nextCells
        nextCells.filter { it.candles.isEmpty() }.forEach { cell ->
            loadCellCandles(cell.cellId, cell.symbol, cell.timeframe)
        }
    }

    /** Updates the instrument plotted in cell [cellId] and reloads its candles independently. */
    fun selectCellSymbol(cellId: String, symbol: String) {
        val inst = uiState.value.availableInstruments.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
        val targetSegment = inst?.segment ?: MarketSegment.NSE
        var nextTf = Timeframe.M5
        _cells.update { list ->
            list.map { cell ->
                if (cell.cellId != cellId) {
                    cell
                } else {
                    nextTf = if (cell.timeframe.isSupportedFor(targetSegment)) cell.timeframe else Timeframe.M5
                    cell.copy(
                        symbol = symbol,
                        segment = targetSegment,
                        timeframe = nextTf,
                        isLoading = true
                    )
                }
            }
        }
        loadCellCandles(cellId, symbol, nextTf)
    }

    /** Updates the candle interval for cell [cellId] (respecting sub-minute CRYPTO gating). */
    fun selectCellTimeframe(cellId: String, timeframe: Timeframe) {
        val targetCell = _cells.value.firstOrNull { it.cellId == cellId } ?: return
        if (!timeframe.isSupportedFor(targetCell.segment)) {
            _messages.tryEmit("Sub-minute intervals require CRYPTO tick feed")
            return
        }
        _cells.update { list ->
            list.map { cell ->
                if (cell.cellId == cellId) cell.copy(timeframe = timeframe, isLoading = true) else cell
            }
        }
        loadCellCandles(cellId, targetCell.symbol, timeframe)
    }

    /** Triggers `fitContent()` strictly on cell [cellId]. */
    fun fitCellContent(cellId: String) {
        _cells.update { list ->
            list.map { cell ->
                if (cell.cellId == cellId) cell.copy(fitContentSignal = cell.fitContentSignal + 1) else cell
            }
        }
    }

    /** Toggles SMA 20 overlay inside cell [cellId]. */
    fun toggleCellSma20(cellId: String) {
        _cells.update { list ->
            list.map { cell ->
                if (cell.cellId == cellId) cell.copy(showSma20 = !cell.showSma20) else cell
            }
        }
    }

    /** Refreshes candles for all active cells. */
    fun refreshAllCells() {
        _cells.value.forEach { cell ->
            loadCellCandles(cell.cellId, cell.symbol, cell.timeframe)
        }
    }

    /** Searches live exchanges (Angel One OpenAPIScripMaster + Yahoo global) for any instrument. */
    fun searchLiveInstruments(query: String, segment: MarketSegment?) {
        liveSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            _liveSearchState.update { it.copy(results = emptyList(), isSearching = false) }
            return
        }
        liveSearchJob = viewModelScope.launch {
            _liveSearchState.update { it.copy(isSearching = true) }
            val result = marketDataRepository.searchLiveInstruments(trimmed, segmentFilter = segment)
            _liveSearchState.update {
                it.copy(
                    results = result.getOrDefault(emptyList()),
                    isSearching = false
                )
            }
        }
    }

    /** Clears transient live search results when closing the picker. */
    fun clearLiveSearch() {
        liveSearchJob?.cancel()
        _liveSearchState.update { it.copy(results = emptyList(), isSearching = false) }
    }

    /** Adds a live search result to the local universe and selects it for [cellId]. */
    fun selectLiveResultForCell(
        cellId: String,
        result: AngelScripSearchResult,
        onComplete: () -> Unit = {}
    ) {
        if (_liveSearchState.value.addingToken != null) return
        viewModelScope.launch {
            _liveSearchState.update { it.copy(addingToken = result.symbolToken) }
            val added = marketDataRepository.addLiveInstrument(result)
            _liveSearchState.update { it.copy(addingToken = null) }
            added.onSuccess { inst ->
                selectCellSymbol(cellId, inst.symbol)
                _messages.emit("Loaded ${inst.symbol} (${inst.segment.label})")
                onComplete()
            }.onFailure { err ->
                _messages.emit(err.message ?: "Could not add ${result.symbol}")
            }
        }
    }

    /** Adds a custom ticker symbol to the universe and selects it for [cellId]. */
    fun addCustomSymbolForCell(
        cellId: String,
        symbol: String,
        segment: MarketSegment,
        onComplete: () -> Unit = {}
    ) {
        if (_liveSearchState.value.addingToken != null) return
        viewModelScope.launch {
            _liveSearchState.update { it.copy(addingToken = "CUSTOM:$symbol") }
            val added = marketDataRepository.addCustomInstrument(symbol, segment)
            _liveSearchState.update { it.copy(addingToken = null) }
            added.onSuccess { inst ->
                selectCellSymbol(cellId, inst.symbol)
                _messages.emit("Added & opened ${inst.symbol} (${inst.segment.label})")
                onComplete()
            }.onFailure { err ->
                _messages.emit(err.message ?: "Could not add $symbol")
            }
        }
    }

    /** Adds a live search result to the universe and invokes [onAdded] with the resolved symbol (for Workspace builder). */
    fun addLiveInstrumentForWorkspace(
        result: AngelScripSearchResult,
        onAdded: (String) -> Unit
    ) {
        if (_liveSearchState.value.addingToken != null) return
        viewModelScope.launch {
            _liveSearchState.update { it.copy(addingToken = result.symbolToken) }
            val added = marketDataRepository.addLiveInstrument(result)
            _liveSearchState.update { it.copy(addingToken = null) }
            added.onSuccess { inst ->
                onAdded(inst.symbol)
            }.onFailure { err ->
                _messages.emit(err.message ?: "Could not add ${result.symbol}")
            }
        }
    }

    /** Adds a custom ticker symbol to the universe and invokes [onAdded] with the resolved symbol (for Workspace builder). */
    fun addCustomInstrumentForWorkspace(
        symbol: String,
        segment: MarketSegment,
        onAdded: (String) -> Unit
    ) {
        if (_liveSearchState.value.addingToken != null) return
        viewModelScope.launch {
            _liveSearchState.update { it.copy(addingToken = "CUSTOM:$symbol") }
            val added = marketDataRepository.addCustomInstrument(symbol, segment)
            _liveSearchState.update { it.copy(addingToken = null) }
            added.onSuccess { inst ->
                onAdded(inst.symbol)
            }.onFailure { err ->
                _messages.emit(err.message ?: "Could not add $symbol")
            }
        }
    }

    /** Persists the current multi-chart layout, symbols, intervals, and active watchlist into Room. */
    fun saveCurrentWorkspace(name: String, customSymbols: List<String>? = null) {
        viewModelScope.launch {
            val cells = _cells.value
            val configs = if (!customSymbols.isNullOrEmpty()) {
                customSymbols.take(policy.maxConcurrentCharts).mapIndexed { idx, sym ->
                    val existingTf = cells.getOrNull(idx)?.timeframe?.name ?: Timeframe.M5.name
                    ChartCellConfig(
                        cellId = "cell_${idx + 1}",
                        symbol = sym,
                        timeframeName = existingTf
                    )
                }
            } else {
                cells.map { c ->
                    ChartCellConfig(
                        cellId = c.cellId,
                        symbol = c.symbol,
                        timeframeName = c.timeframe.name
                    )
                }
            }
            val resolvedLayout = when {
                customSymbols.isNullOrEmpty() -> _layoutMode.value
                configs.size <= 1 -> ChartLayoutMode.SINGLE
                configs.size == 2 -> ChartLayoutMode.SPLIT_2
                else -> ChartLayoutMode.GRID_2X2
            }
            val result = workspaceRepository.saveWorkspace(
                name = name,
                activeWatchlistId = workspaceRepository.activeWatchlistId.value,
                openChartSymbol = configs.firstOrNull()?.symbol ?: "RELIANCE",
                selectedIndicatorPresetId = null,
                chartIntervals = configs.map { it.timeframeName },
                layoutMode = resolvedLayout,
                chartCells = configs
            )
            result.onSuccess { saved ->
                _activeWorkspaceName.value = saved.name
                if (!customSymbols.isNullOrEmpty()) {
                    applyWorkspaceSnapshot(saved, uiState.value.availableInstruments)
                }
                _messages.emit("Saved workspace \"${saved.name}\" to Room")
            }.onFailure { err ->
                _messages.emit(err.message ?: "Could not save workspace")
            }
        }
    }

    /** Restores a saved workspace snapshot from Room into the active Multi-Chart grid. */
    fun loadWorkspace(workspaceId: String) {
        viewModelScope.launch {
            val result = workspaceRepository.loadWorkspace(workspaceId)
            result.onSuccess { ws ->
                applyWorkspaceSnapshot(ws, uiState.value.availableInstruments)
                _messages.emit("Loaded workspace \"${ws.name}\"")
            }.onFailure { err ->
                _messages.emit(err.message ?: "Could not load workspace")
            }
        }
    }

    /** Deletes a saved workspace snapshot from Room. */
    fun deleteWorkspace(workspaceId: String) {
        viewModelScope.launch {
            workspaceRepository.deleteWorkspace(workspaceId)
            _messages.emit("Workspace deleted")
        }
    }

    private fun applyWorkspaceSnapshot(ws: SavedWorkspace, instruments: List<Instrument>) {
        val normalized = policy.normalizeChartCells(ws.chartCells)
        val segMap = instruments.associate { it.symbol to it.segment }
        val resolvedCells = if (normalized.isNotEmpty()) {
            normalized.map { cfg ->
                val tf = Timeframe.entries.firstOrNull { it.name == cfg.timeframeName } ?: Timeframe.M5
                val seg = segMap[cfg.symbol] ?: MarketSegment.NSE
                MultiChartCellState(
                    cellId = cfg.cellId,
                    symbol = cfg.symbol,
                    segment = seg,
                    timeframe = if (tf.isSupportedFor(seg)) tf else Timeframe.M5,
                    isLoading = true
                )
            }
        } else {
            defaultCells(ws.layoutMode, instruments)
        }
        _layoutMode.value = ws.layoutMode
        _activeWorkspaceName.value = ws.name
        _cells.value = resolvedCells
        resolvedCells.forEach { loadCellCandles(it.cellId, it.symbol, it.timeframe) }
    }

    private fun loadCellCandles(cellId: String, symbol: String, tf: Timeframe) {
        cellLoadJobs[cellId]?.cancel()
        _cells.update { list ->
            list.map { cell ->
                if (cell.cellId == cellId) cell.copy(candles = emptyList(), sma20 = emptyList(), isLoading = true) else cell
            }
        }
        cellLoadJobs[cellId] = viewModelScope.launch {
            runCatching { signalRepository.loadHistory(symbol, tf) }
            runCatching { signalRepository.backfillGaps(symbol, tf) }
            val candles = loadCandlesWithRoomFallback(symbol, tf)
            val sma = withContext(Dispatchers.Default) {
                TechnicalIndicators.sma(candles.map { it.close }, 20)
            }
            _cells.update { list ->
                list.map { cell ->
                    if (cell.cellId == cellId) {
                        cell.copy(
                            candles = candles,
                            sma20 = sma,
                            isLoading = false
                        )
                    } else {
                        cell
                    }
                }
            }
        }
    }

    private suspend fun loadCandlesWithRoomFallback(symbol: String, tf: Timeframe): List<Candle> {
        val fromMem = signalRepository.getRecentCandles(symbol, tf)
        if (fromMem.isNotEmpty()) return fromMem
        val fromRoom = withContext(Dispatchers.IO) {
            candleDao.getRecent(symbol, tf, limit = 240).reversed().map { it.toDomain() }
        }
        if (fromRoom.isNotEmpty()) return fromRoom
        val inst = uiState.value.availableInstruments.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
        val isLiveIndian = inst?.segment == MarketSegment.NSE ||
            inst?.segment == MarketSegment.BSE ||
            inst?.segment == MarketSegment.MCX
        return if (isLiveIndian) emptyList() else synthesizeFallbackCandles(symbol, tf)
    }

    private fun synthesizeFallbackCandles(symbol: String, tf: Timeframe, count: Int = 80): List<Candle> {
        val inst = uiState.value.availableInstruments.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
        val anchor = inst?.ltp?.toDouble()?.takeIf { it > 0.0 } ?: 100.0
        val stepSec = when (tf) {
            Timeframe.S5 -> 5L
            Timeframe.S15 -> 15L
            Timeframe.M1 -> 60L
            Timeframe.M5 -> 300L
            Timeframe.M15 -> 900L
            Timeframe.M30 -> 1800L
            Timeframe.H1 -> 3600L
            Timeframe.D1 -> 86400L
            else -> 300L
        }
        val nowSec = Instant.now().epochSecond
        val seed = abs(symbol.hashCode()).coerceAtLeast(1)
        val volScale = anchor * 0.0045
        val rawCloses = DoubleArray(count)
        var running = anchor
        for (i in (count - 1) downTo 0) {
            rawCloses[i] = running
            val wave = sin((i + seed % 37) * 0.31) * 0.55 + sin((i + seed % 13) * 0.87) * 0.45
            running = (running - wave * volScale).coerceAtLeast(anchor * 0.65)
        }
        return List(count) { i ->
            val open = if (i == 0) rawCloses[0] * 0.999 else rawCloses[i - 1]
            val close = rawCloses[i]
            val wick = abs(sin((i + seed) * 0.73)) * volScale * 0.9
            val high = max(open, close) + wick
            val low = (min(open, close) - wick * 0.85).coerceAtLeast(0.01)
            val ts = Instant.ofEpochSecond(nowSec - (count - 1 - i) * stepSec)
            Candle(
                timestamp = ts,
                open = open,
                high = high,
                low = low,
                close = close,
                volume = 12_000.0 + abs(sin((i + seed) * 0.5)) * 28_000.0
            )
        }
    }

    private fun defaultCells(
        mode: ChartLayoutMode,
        instruments: List<Instrument> = emptyList()
    ): List<MultiChartCellState> {
        val count = policy.clampConcurrentCharts(mode.defaultCellCount)
        val preferredSymbols = listOf("RELIANCE", "TCS", "HDFCBANK", "BTCUSDT")
        val preferredTimeframes = listOf(Timeframe.M5, Timeframe.M15, Timeframe.H1, Timeframe.M5)
        val universeSymbols = instruments.map { it.symbol }
        val segMap = instruments.associate { it.symbol to it.segment }

        return (0 until count).map { idx ->
            val sym = preferredSymbols.getOrNull(idx)?.takeIf { universeSymbols.isEmpty() || it in universeSymbols }
                ?: universeSymbols.getOrNull(idx)
                ?: preferredSymbols.getOrElse(idx) { "RELIANCE" }
            val seg = segMap[sym] ?: if (sym.endsWith("USDT")) MarketSegment.CRYPTO else MarketSegment.NSE
            val tf = preferredTimeframes.getOrElse(idx) { Timeframe.M5 }
            MultiChartCellState(
                cellId = "cell_${idx + 1}",
                symbol = sym,
                segment = seg,
                timeframe = tf,
                isLoading = true
            )
        }
    }
}
