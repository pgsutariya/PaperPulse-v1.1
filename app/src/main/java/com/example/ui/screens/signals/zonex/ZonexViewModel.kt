package com.example.ui.screens.signals.zonex

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.ZonexPersistedState
import com.example.data.preferences.ZonexStore
import com.example.data.signal.SignalRepository
import com.example.domain.model.Instrument
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import com.example.domain.zonex.ZonexAssetScope
import com.example.domain.zonex.ZonexBacktestMode
import com.example.domain.zonex.ZonexBacktestSummary
import com.example.domain.zonex.ZonexCategory
import com.example.domain.zonex.ZonexDataFreshnessRow
import com.example.domain.zonex.ZonexEvaluationEngine
import com.example.domain.zonex.ZonexFavouriteSnapshot
import com.example.domain.zonex.ZonexHistoricalRow
import com.example.domain.zonex.ZonexLanguage
import com.example.domain.zonex.ZonexLevel
import com.example.domain.zonex.ZonexMasterMatch
import com.example.domain.zonex.ZonexMultiAssetEngine
import com.example.domain.zonex.ZonexPatternResult
import com.example.domain.zonex.ZonexPreset
import com.example.domain.zonex.ZonexPullbackAlertConfig
import com.example.domain.zonex.ZonexPullbackItem
import com.example.domain.zonex.ZonexRuleParams
import com.example.domain.zonex.ZonexSavedScan
import com.example.domain.zonex.ZonexScannerCatalog
import com.example.domain.zonex.ZonexTimeframe
import com.example.domain.zonex.ZonexTradePlan
import com.example.domain.zonex.ZonexView
import com.example.domain.zonex.ZonexWatchlist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject

data class ZonexSignalItem(
    val result: ZonexPatternResult,
    val tradePlan: ZonexTradePlan,
    val scopes: Set<ZonexAssetScope>,
    val segmentLabel: String,
    val instrumentTypeLabel: String
)

/**
 * An independent Zonex workspace tab/session so users can run multiple timeframes,
 * scanners, or backtests side-by-side without overwriting results.
 */
data class ZonexSessionTab(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "Session 1",
    val activeView: ZonexView = ZonexView.SIGNALS,
    val proMode: Boolean = false,
    val selectedCategory: ZonexCategory = ZonexCategory.ALL,
    val selectedLevelFilter: ZonexLevel? = null,
    val selectedAssetScope: ZonexAssetScope = ZonexAssetScope.ALL,
    val scannerSearch: String = "",
    val selectedScannerId: Int = 1,
    val selectedWatchlist: ZonexWatchlist = ZonexWatchlist.ALL_MARKETS,
    val selectedTimeframe: ZonexTimeframe = ZonexTimeframe.D1,
    val selectedPreset: ZonexPreset = ZonexPreset.MODERATE,
    val closedCandleOnly: Boolean = true,
    val showWideRangeCards: Boolean = true,
    val recentWindowUsed: Int = 1,
    val isScanning: Boolean = false,
    val scanResults: List<ZonexPatternResult> = emptyList(),
    val lastScannedMillis: Long? = null,
    val scannedSymbolCount: Int = 0
)

data class ZonexUiState(
    val sessions: List<ZonexSessionTab> = listOf(ZonexSessionTab()),
    val activeSessionIndex: Int = 0,
    val persisted: ZonexPersistedState = ZonexPersistedState(),
    val statusMessage: String? = null,
    // Pullback Monitor
    val isPullbackScanning: Boolean = false,
    val pullbackItems: List<ZonexPullbackItem> = emptyList(),
    val pullbackMinRetracePct: Double = 20.0,
    val pullbackMaxRetracePct: Double = 95.0,
    val pullbackIncludeHtf: Boolean = true,
    val pullbackIncludeSaved: Boolean = true,
    // Master Dashboard
    val isMasterRunning: Boolean = false,
    val masterMatches: List<ZonexMasterMatch> = emptyList(),
    val masterTimeframeFilter: ZonexTimeframe? = null,
    // Backtest
    val isBacktesting: Boolean = false,
    val backtestMode: ZonexBacktestMode = ZonexBacktestMode.STEP_EXTENSION_R,
    val backtestLookbackBars: Int = 180,
    val backtestSummary: ZonexBacktestSummary? = null,
    // Historical Scan
    val isHistoricalRunning: Boolean = false,
    val historicalRows: List<ZonexHistoricalRow> = emptyList(),
    val historicalLookbackBars: Int = 120,
    val historicalFromDate: LocalDate? = null,
    val historicalToDate: LocalDate? = null,
    // Data Status
    val isRefreshingData: Boolean = false,
    val dataFreshnessRows: List<ZonexDataFreshnessRow> = emptyList(),
    val totalCachedSymbols: Int = 0,
    // View Large modal item list
    val viewLargeItems: List<ZonexPatternResult> = emptyList(),
    val viewLargeIndex: Int = 0,
    val showViewLarge: Boolean = false,
    // Multi-Asset MMC-style Signals list (NSE, BSE, Index, Stocks, Options, Futures, MCX, Crypto, Forex, US)
    val isSignalsScanning: Boolean = false,
    val signalItems: List<ZonexSignalItem> = emptyList(),
    val signalsScannedCount: Int = 0
) {
    val session: ZonexSessionTab
        get() = sessions.getOrElse(activeSessionIndex.coerceIn(0, sessions.lastIndex)) { sessions.first() }
}

@HiltViewModel
class ZonexViewModel @Inject constructor(
    private val signalRepository: SignalRepository,
    private val zonexStore: ZonexStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(ZonexUiState())
    val uiState: StateFlow<ZonexUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            zonexStore.stateFlow.collect { p ->
                _uiState.update { cur ->
                    val syncedSessions = cur.sessions.mapIndexed { idx, s ->
                        if (idx == 0 && s.lastScannedMillis == null) {
                            s.copy(
                                selectedWatchlist = p.lastWatchlist,
                                selectedTimeframe = p.lastTimeframe,
                                closedCandleOnly = p.closedCandleOnly
                            )
                        } else s
                    }
                    cur.copy(persisted = p, sessions = syncedSessions)
                }
            }
        }
    }

    private fun updateActiveSession(transform: (ZonexSessionTab) -> ZonexSessionTab) {
        _uiState.update { st ->
            val idx = st.activeSessionIndex.coerceIn(0, st.sessions.lastIndex)
            val list = st.sessions.toMutableList()
            list[idx] = transform(list[idx])
            st.copy(sessions = list)
        }
    }

    fun selectSessionTab(index: Int) {
        _uiState.update { st ->
            st.copy(activeSessionIndex = index.coerceIn(0, st.sessions.lastIndex))
        }
    }

    fun openNewSessionTab(cloneCurrent: Boolean = true, targetView: ZonexView? = null) {
        _uiState.update { st ->
            if (st.sessions.size >= 6) {
                return@update st.copy(statusMessage = "Max 6 parallel sessions open")
            }
            val src = st.session
            val nextNum = st.sessions.size + 1
            val created = if (cloneCurrent) {
                src.copy(
                    id = UUID.randomUUID().toString(),
                    title = "Tab $nextNum · ${src.selectedTimeframe.label}",
                    activeView = targetView ?: src.activeView,
                    isScanning = false
                )
            } else {
                ZonexSessionTab(
                    title = "Tab $nextNum",
                    activeView = targetView ?: ZonexView.WIZARD
                )
            }
            val newList = st.sessions + created
            st.copy(sessions = newList, activeSessionIndex = newList.lastIndex)
        }
    }

    fun closeSessionTab(index: Int) {
        _uiState.update { st ->
            if (st.sessions.size <= 1) return@update st
            val safe = index.coerceIn(0, st.sessions.lastIndex)
            val newList = st.sessions.filterIndexed { i, _ -> i != safe }
            val newIdx = st.activeSessionIndex.coerceAtMost(newList.lastIndex)
            st.copy(sessions = newList, activeSessionIndex = newIdx)
        }
    }

    fun navigateTo(view: ZonexView) {
        updateActiveSession { it.copy(activeView = view) }
        when (view) {
            ZonexView.DATA_STATUS -> refreshDataStatus()
            ZonexView.PULLBACK_MONITOR -> if (_uiState.value.pullbackItems.isEmpty()) runPullbackMonitor()
            ZonexView.MASTER_DASHBOARD -> if (_uiState.value.masterMatches.isEmpty()) runMasterDashboard()
            ZonexView.BACKTEST -> if (_uiState.value.backtestSummary == null) runBacktest()
            ZonexView.HISTORICAL_SCAN -> if (_uiState.value.historicalRows.isEmpty()) runHistoricalScan()
            else -> Unit
        }
    }

    fun toggleProMode() {
        updateActiveSession { it.copy(proMode = !it.proMode) }
    }

    fun setCategory(cat: ZonexCategory) = updateActiveSession { it.copy(selectedCategory = cat) }
    fun setLevelFilter(lvl: ZonexLevel?) = updateActiveSession { it.copy(selectedLevelFilter = lvl) }
    fun setAssetScope(scope: ZonexAssetScope) = updateActiveSession { it.copy(selectedAssetScope = scope) }
    fun setScannerSearch(q: String) = updateActiveSession { it.copy(scannerSearch = q) }
    fun selectScanner(id: Int) = updateActiveSession { it.copy(selectedScannerId = id) }
    fun toggleWideRangeCards() = updateActiveSession { it.copy(showWideRangeCards = !it.showWideRangeCards) }

    fun runMultiAssetSignalsScan() {
        val st = _uiState.value
        val s = st.session
        _uiState.update { it.copy(isSignalsScanning = true) }
        viewModelScope.launch {
            val (items, symCount) = withContext(Dispatchers.Default) {
                val instruments = runCatching { signalRepository.instrumentsFlow.first() }.getOrDefault(emptyList())
                val instBySym = instruments.associateBy { it.symbol.uppercase() }
                val candlesMap = loadCandlesForWatchlist(ZonexWatchlist.ALL_MARKETS, s.selectedTimeframe)
                val coreIds = listOf(1, 3, 5, 7, 9, 10, 11, 13, 15, 21, 23, 25, 30, 33, 42, 43, 50, 58, 59, 60, 65, 74, 77)
                val out = mutableListOf<ZonexSignalItem>()
                candlesMap.forEach { (sym, rawCandles) ->
                    val inst = instBySym[sym] ?: return@forEach
                    val bars = ZonexMultiAssetEngine.resampleForMarket(
                        source = rawCandles,
                        targetTf = s.selectedTimeframe,
                        segment = inst.segment,
                        closedCandleOnly = s.closedCandleOnly
                    )
                    if (bars.size < 12) return@forEach
                    val single = mapOf(sym to bars)
                    val scopes = ZonexMultiAssetEngine.classifyInstrumentScopes(inst)
                    val hits = mutableListOf<ZonexPatternResult>()
                    for (id in coreIds) {
                        val sc = ZonexScannerCatalog.byId(id)
                        val rules = sc.rulesFor(s.selectedPreset, st.persisted.customRulesByScanner[id])
                        val res = ZonexEvaluationEngine.scanUniverse(
                            candlesBySymbol = single,
                            scanner = sc,
                            timeframe = s.selectedTimeframe,
                            rules = rules,
                            closedCandleOnly = false,
                            recentWindow = 5
                        )
                        hits.addAll(res)
                    }
                    val best = hits.maxWithOrNull(
                        compareBy<ZonexPatternResult> { it.barIndex }
                            .thenBy { !it.isWideRange }
                            .thenBy { it.rvol }
                    )
                    if (best != null) {
                        val plan = ZonexMultiAssetEngine.buildTradePlan(best, bars, inst.segment)
                        out += ZonexSignalItem(
                            result = best.copy(exchange = inst.segment.label),
                            tradePlan = plan,
                            scopes = scopes,
                            segmentLabel = inst.segment.label,
                            instrumentTypeLabel = if (ZonexMultiAssetEngine.isIndexSymbol(inst.symbol, inst.displayName)) "Index" else inst.type.shortLabel
                        )
                    }
                }
                val sorted = out.sortedWith(
                    compareByDescending<ZonexSignalItem> { it.tradePlan.isTriggered && !it.tradePlan.isClosed }
                        .thenByDescending { it.result.rvol }
                        .thenBy { it.result.symbol }
                )
                sorted to candlesMap.size
            }
            _uiState.update {
                it.copy(
                    isSignalsScanning = false,
                    signalItems = items,
                    signalsScannedCount = symCount,
                    statusMessage = "Zonex scanned $symCount instruments across all markets · ${items.size} setups"
                )
            }
        }
    }

    fun selectWatchlist(wl: ZonexWatchlist) {
        updateActiveSession { it.copy(selectedWatchlist = wl) }
        viewModelScope.launch {
            val s = _uiState.value.session
            zonexStore.saveLastSelection(wl, s.selectedTimeframe, s.closedCandleOnly)
        }
    }

    fun selectTimeframe(tf: ZonexTimeframe) {
        updateActiveSession {
            it.copy(
                selectedTimeframe = tf,
                title = "${it.title.substringBefore(" · ")} · ${tf.label}"
            )
        }
        viewModelScope.launch {
            val s = _uiState.value.session
            zonexStore.saveLastSelection(s.selectedWatchlist, tf, s.closedCandleOnly)
        }
    }

    fun setClosedCandleOnly(closedOnly: Boolean) {
        updateActiveSession { it.copy(closedCandleOnly = closedOnly) }
        viewModelScope.launch {
            val s = _uiState.value.session
            zonexStore.saveLastSelection(s.selectedWatchlist, s.selectedTimeframe, closedOnly)
        }
    }

    fun selectPreset(preset: ZonexPreset) = updateActiveSession { it.copy(selectedPreset = preset) }

    fun setLanguage(lang: ZonexLanguage) {
        viewModelScope.launch { zonexStore.setLanguage(lang) }
    }

    fun setUiGuideEnabled(enabled: Boolean) {
        viewModelScope.launch { zonexStore.setUiGuideEnabled(enabled) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun saveCustomRule(scannerId: Int, params: ZonexRuleParams) {
        viewModelScope.launch {
            zonexStore.saveCustomRule(scannerId, params)
            updateActiveSession { it.copy(selectedPreset = ZonexPreset.CUSTOM) }
            _uiState.update { it.copy(statusMessage = "Saved ★ Custom rule permanently for #${scannerId}") }
        }
    }

    fun toggleFavouriteScanner(scannerId: Int) {
        viewModelScope.launch {
            val wasFav = scannerId in _uiState.value.persisted.favouriteScannerIds
            zonexStore.toggleFavouriteScanner(scannerId)
            val label = ZonexScannerCatalog.byId(scannerId).shortName
            _uiState.update {
                it.copy(
                    statusMessage = if (wasFav) "Removed #$scannerId $label from Favourites"
                    else "★ Added #$scannerId $label to Favourites"
                )
            }
        }
    }

    fun saveCurrentScan(customName: String? = null) {
        val s = _uiState.value.session
        val sc = ZonexScannerCatalog.byId(s.selectedScannerId)
        val name = customName?.takeIf { it.isNotBlank() } ?: "${sc.shortName} — ${s.selectedTimeframe.label}"
        val scan = ZonexSavedScan(
            id = UUID.randomUUID().toString(),
            displayName = name,
            scannerId = s.selectedScannerId,
            timeframe = s.selectedTimeframe,
            watchlist = s.selectedWatchlist,
            preset = s.selectedPreset,
            customRules = if (s.selectedPreset == ZonexPreset.CUSTOM) _uiState.value.persisted.customRulesByScanner[s.selectedScannerId] else null,
            closedCandleOnly = s.closedCandleOnly,
            createdAtMillis = System.currentTimeMillis()
        )
        viewModelScope.launch {
            zonexStore.upsertSavedScan(scan)
            _uiState.update { it.copy(statusMessage = "Saved scanner '$name'") }
        }
    }

    fun updateSavedScan(scan: ZonexSavedScan) {
        viewModelScope.launch {
            zonexStore.upsertSavedScan(scan)
            _uiState.update { it.copy(statusMessage = "Updated '${scan.displayName}'") }
        }
    }

    fun deleteSavedScan(id: String) {
        viewModelScope.launch {
            zonexStore.deleteSavedScan(id)
            _uiState.update { it.copy(statusMessage = "Deleted saved scanner") }
        }
    }

    fun runSavedScan(scan: ZonexSavedScan, inNewTab: Boolean = false) {
        if (inNewTab) openNewSessionTab(cloneCurrent = false, targetView = ZonexView.RESULTS)
        updateActiveSession {
            it.copy(
                selectedScannerId = scan.scannerId,
                selectedWatchlist = scan.watchlist,
                selectedTimeframe = scan.timeframe,
                selectedPreset = scan.preset,
                closedCandleOnly = scan.closedCandleOnly,
                activeView = ZonexView.RESULTS,
                title = "${ZonexScannerCatalog.byId(scan.scannerId).shortName.take(12)} · ${scan.timeframe.label}"
            )
        }
        runActiveScan(recentWindow = 1, overrideCustom = scan.customRules)
    }

    fun toggleFavourite(result: ZonexPatternResult) {
        viewModelScope.launch {
            val snap = ZonexFavouriteSnapshot(
                id = result.id,
                savedAtMillis = System.currentTimeMillis(),
                result = result
            )
            zonexStore.toggleFavourite(snap)
            val already = _uiState.value.persisted.favouriteSnapshots.any { it.result.id == result.id }
            _uiState.update {
                it.copy(statusMessage = if (already) "Removed ${result.symbol} from ★ Favourites" else "Saved ${result.symbol} snapshot to ★ Favourites")
            }
        }
    }

    fun removeFavourite(id: String) {
        viewModelScope.launch { zonexStore.removeFavourite(id) }
    }

    fun updatePullbackAlertConfig(cfg: ZonexPullbackAlertConfig) {
        viewModelScope.launch { zonexStore.savePullbackAlertConfig(cfg) }
    }

    fun sendPullbackAlertNow() {
        viewModelScope.launch {
            runPullbackMonitor()
            val count = _uiState.value.pullbackItems.size
            val updated = _uiState.value.persisted.pullbackAlertConfig.copy(
                lastTriggeredMillis = System.currentTimeMillis(),
                lastStatusNote = "Preview ready: $count pullback setup(s) found (${ZonexEvaluationEngine.formatIst(System.currentTimeMillis())})"
            )
            zonexStore.savePullbackAlertConfig(updated)
            _uiState.update { it.copy(statusMessage = "Pullback alert check complete: $count matches ready to share/export") }
        }
    }

    fun importCustomCsvSymbols(rawText: String) {
        val parsed = rawText
            .split(',', '\n', '\r', ';', '\t')
            .map { it.trim().removePrefix("NSE:").removePrefix("BSE:").uppercase() }
            .filter { it.matches(Regex("[A-Z0-9&-]{2,20}")) }
            .distinct()
        viewModelScope.launch {
            zonexStore.saveCustomCsvSymbols(parsed)
            updateActiveSession { it.copy(selectedWatchlist = ZonexWatchlist.CUSTOM_CSV) }
            _uiState.update { it.copy(statusMessage = "Imported ${parsed.size} symbols into Custom CSV Watchlist") }
        }
    }

    fun openViewLarge(items: List<ZonexPatternResult>, index: Int) {
        if (items.isEmpty()) return
        _uiState.update {
            it.copy(
                viewLargeItems = items,
                viewLargeIndex = index.coerceIn(0, items.lastIndex),
                showViewLarge = true
            )
        }
    }

    fun stepViewLarge(delta: Int) {
        _uiState.update { st ->
            if (st.viewLargeItems.isEmpty()) return@update st
            val next = (st.viewLargeIndex + delta).coerceIn(0, st.viewLargeItems.lastIndex)
            st.copy(viewLargeIndex = next)
        }
    }

    fun closeViewLarge() {
        _uiState.update { it.copy(showViewLarge = false) }
    }

    fun runActiveScan(
        recentWindow: Int = 1,
        overridePreset: ZonexPreset? = null,
        overrideCustom: ZonexRuleParams? = null
    ) {
        val s = _uiState.value.session
        val preset = overridePreset ?: s.selectedPreset
        if (overridePreset != null) {
            updateActiveSession { it.copy(selectedPreset = overridePreset) }
        }
        val sc = ZonexScannerCatalog.byId(s.selectedScannerId)
        val rules = sc.rulesFor(preset, overrideCustom ?: _uiState.value.persisted.customRulesByScanner[sc.id])
        updateActiveSession {
            it.copy(
                isScanning = true,
                activeView = ZonexView.RESULTS,
                recentWindowUsed = recentWindow
            )
        }
        viewModelScope.launch {
            val (results, symCount) = withContext(Dispatchers.Default) {
                val map = loadCandlesForWatchlist(s.selectedWatchlist, s.selectedTimeframe)
                val hits = ZonexEvaluationEngine.scanUniverse(
                    candlesBySymbol = map,
                    scanner = sc,
                    timeframe = s.selectedTimeframe,
                    rules = rules,
                    closedCandleOnly = s.closedCandleOnly,
                    recentWindow = recentWindow
                )
                hits to map.size
            }
            updateActiveSession {
                it.copy(
                    isScanning = false,
                    scanResults = results,
                    scannedSymbolCount = symCount,
                    lastScannedMillis = System.currentTimeMillis()
                )
            }
        }
    }

    fun setPullbackParams(minPct: Double, maxPct: Double, htf: Boolean, saved: Boolean) {
        _uiState.update {
            it.copy(
                pullbackMinRetracePct = minPct,
                pullbackMaxRetracePct = maxPct,
                pullbackIncludeHtf = htf,
                pullbackIncludeSaved = saved
            )
        }
    }

    fun runPullbackMonitor() {
        val st = _uiState.value
        val s = st.session
        _uiState.update { it.copy(isPullbackScanning = true) }
        viewModelScope.launch {
            val items = withContext(Dispatchers.Default) {
                val map = loadCandlesForWatchlist(s.selectedWatchlist, s.selectedTimeframe)
                val scannerIds = buildSet {
                    if (st.pullbackIncludeHtf) {
                        addAll(listOf(1, 3, 9, 14, 15, 21, 23, 30, 33, 42, 43, 58, 59, 60))
                    }
                    if (st.pullbackIncludeSaved) {
                        addAll(st.persisted.savedScans.map { it.scannerId })
                    }
                    if (isEmpty()) add(s.selectedScannerId)
                }
                val scanners = scannerIds.map { ZonexScannerCatalog.byId(it) }
                ZonexEvaluationEngine.scanPullbacks(
                    candlesBySymbol = map,
                    scanners = scanners,
                    timeframe = s.selectedTimeframe,
                    preset = s.selectedPreset,
                    customRulesMap = st.persisted.customRulesByScanner,
                    closedCandleOnly = s.closedCandleOnly,
                    minRetracementPct = st.pullbackMinRetracePct,
                    maxRetracementPct = st.pullbackMaxRetracePct
                )
            }
            _uiState.update { it.copy(isPullbackScanning = false, pullbackItems = items) }
        }
    }

    fun setMasterTimeframeFilter(tf: ZonexTimeframe?) {
        _uiState.update { it.copy(masterTimeframeFilter = tf) }
    }

    fun runMasterDashboard() {
        val st = _uiState.value
        val s = st.session
        _uiState.update { it.copy(isMasterRunning = true) }
        viewModelScope.launch {
            val matches = withContext(Dispatchers.Default) {
                val map = loadCandlesForWatchlist(s.selectedWatchlist, s.selectedTimeframe)
                ZonexEvaluationEngine.runMasterDashboard(
                    candlesBySymbol = map,
                    savedScans = st.persisted.savedScans,
                    timeframeFilter = st.masterTimeframeFilter
                )
            }
            _uiState.update { it.copy(isMasterRunning = false, masterMatches = matches) }
        }
    }

    fun setBacktestMode(mode: ZonexBacktestMode) {
        _uiState.update { it.copy(backtestMode = mode) }
    }

    fun setBacktestLookback(bars: Int) {
        _uiState.update { it.copy(backtestLookbackBars = bars.coerceIn(30, 1000)) }
    }

    fun fillMaxAvailableCandles() {
        viewModelScope.launch {
            val s = _uiState.value.session
            val maxBars = withContext(Dispatchers.Default) {
                val map = loadCandlesForWatchlist(s.selectedWatchlist, s.selectedTimeframe)
                map.values.maxOfOrNull { it.size } ?: 180
            }
            _uiState.update { it.copy(backtestLookbackBars = maxBars.coerceIn(30, 1500)) }
            runBacktest()
        }
    }

    fun runBacktest() {
        val st = _uiState.value
        val s = st.session
        val sc = ZonexScannerCatalog.byId(s.selectedScannerId)
        val rules = sc.rulesFor(s.selectedPreset, st.persisted.customRulesByScanner[sc.id])
        _uiState.update { it.copy(isBacktesting = true) }
        viewModelScope.launch {
            val summary = withContext(Dispatchers.Default) {
                val map = loadCandlesForWatchlist(s.selectedWatchlist, s.selectedTimeframe)
                ZonexEvaluationEngine.runBacktest(
                    candlesBySymbol = map,
                    scanner = sc,
                    timeframe = s.selectedTimeframe,
                    rules = rules,
                    mode = st.backtestMode,
                    lookbackCandles = st.backtestLookbackBars,
                    closedCandleOnly = s.closedCandleOnly
                )
            }
            _uiState.update { it.copy(isBacktesting = false, backtestSummary = summary) }
        }
    }

    fun setHistoricalLookback(bars: Int) {
        _uiState.update { it.copy(historicalLookbackBars = bars.coerceIn(20, 1000)) }
    }

    fun setHistoricalDateRange(from: LocalDate?, to: LocalDate?) {
        _uiState.update { it.copy(historicalFromDate = from, historicalToDate = to) }
    }

    fun runHistoricalScan() {
        val st = _uiState.value
        val s = st.session
        val sc = ZonexScannerCatalog.byId(s.selectedScannerId)
        val rules = sc.rulesFor(s.selectedPreset, st.persisted.customRulesByScanner[sc.id])
        _uiState.update { it.copy(isHistoricalRunning = true) }
        viewModelScope.launch {
            val rows = withContext(Dispatchers.Default) {
                val map = loadCandlesForWatchlist(s.selectedWatchlist, s.selectedTimeframe)
                ZonexEvaluationEngine.runHistoricalAudit(
                    candlesBySymbol = map,
                    scanner = sc,
                    timeframe = s.selectedTimeframe,
                    rules = rules,
                    fromDate = st.historicalFromDate,
                    toDate = st.historicalToDate,
                    historyCandles = st.historicalLookbackBars,
                    closedCandleOnly = s.closedCandleOnly
                )
            }
            _uiState.update { it.copy(isHistoricalRunning = false, historicalRows = rows) }
        }
    }

    fun refreshDataStatus() {
        val s = _uiState.value.session
        _uiState.update { it.copy(isRefreshingData = true) }
        viewModelScope.launch {
            val (rows, total) = withContext(Dispatchers.Default) {
                val map = loadCandlesForWatchlist(s.selectedWatchlist, s.selectedTimeframe)
                val freshness = ZonexEvaluationEngine.buildDataFreshnessRows(
                    candlesBySymbol = map,
                    watchlist = s.selectedWatchlist,
                    timeframe = s.selectedTimeframe
                )
                freshness to map.size
            }
            _uiState.update {
                it.copy(
                    isRefreshingData = false,
                    dataFreshnessRows = rows,
                    totalCachedSymbols = total,
                    statusMessage = "Checked freshness for $total symbols (${s.selectedTimeframe.label})"
                )
            }
        }
    }

    private suspend fun loadCandlesForWatchlist(
        watchlist: ZonexWatchlist,
        tf: ZonexTimeframe
    ): Map<String, List<Candle>> {
        val instruments = runCatching { signalRepository.instrumentsFlow.first() }.getOrDefault(emptyList())
        val customSyms = _uiState.value.persisted.customCsvSymbols.toSet()
        val chosen: List<Instrument> = instruments
            .filter { ZonexMultiAssetEngine.matchesWatchlist(it, watchlist, customSyms) }
            .ifEmpty { instruments }
            .distinctBy { it.symbol.uppercase() }
            .take(watchlist.maxSymbols)

        val targetSignalTf = tf.toSignalTimeframe()
        val fallbackOrder = if (tf.isIntraday) {
            listOf(targetSignalTf, Timeframe.M15, Timeframe.M5, Timeframe.M1, Timeframe.H1, Timeframe.D1)
        } else {
            listOf(targetSignalTf, Timeframe.D1, Timeframe.W1, Timeframe.H1)
        }

        val out = LinkedHashMap<String, List<Candle>>()
        chosen.forEach { inst ->
            val byTf = runCatching { signalRepository.getCandlesByTimeframe(inst.symbol) }.getOrDefault(emptyMap())
            val best = fallbackOrder.firstNotNullOfOrNull { k ->
                byTf[k]?.takeIf { it.size >= 12 }
            } ?: byTf.values.maxByOrNull { it.size }
            if (!best.isNullOrEmpty()) {
                out[inst.symbol.uppercase()] = best
            }
        }
        return out
    }
}
