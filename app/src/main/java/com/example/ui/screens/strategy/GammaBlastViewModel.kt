package com.example.ui.screens.strategy

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.GammaBlastBookStore
import com.example.data.strategy.GammaBlastCoordinator
import com.example.domain.options.BlastAssetClass
import com.example.domain.options.BlastAssetRegistry
import com.example.domain.options.BlastInstrumentSpec
import com.example.domain.strategy.GammaBlastEdgeRow
import com.example.domain.strategy.GammaBlastEngine
import com.example.domain.strategy.GammaBlastMarketInput
import com.example.domain.strategy.GammaBlastReadiness
import com.example.domain.strategy.GammaBlastSetup
import com.example.domain.strategy.GammaBlastTrade
import com.example.domain.strategy.GammaBlastTradeStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class GammaBlastUiState(
    val selectedAssetClass: BlastAssetClass = BlastAssetClass.INDICES,
    val selectedSymbol: String = "",
    val availableSymbols: List<BlastInstrumentSpec> = emptyList(),
    val universeSourceLabel: String = "",
    val symbolCountsByClass: Map<BlastAssetClass, Int> = emptyMap(),
    val trades: List<GammaBlastTrade> = emptyList(),
    val edgeRows: List<GammaBlastEdgeRow> = emptyList(),
    val latestInput: GammaBlastMarketInput? = null,
    val latestReadiness: GammaBlastReadiness? = null,
    val alertsEnabled: Boolean = true,
    val autoSyncEnabled: Boolean = true,
    val allow1DteMode: Boolean = false,
    val bypassWindowForSim: Boolean = false,
    val riskBudgetInr: Double = 5_000.0,
    val riskBudgetEnabled: Boolean = true,
    val dailyLimitsEnabled: Boolean = false,
    val maxTradesPerSymDay: Int = GammaBlastEngine.MAX_TRADES_PER_SYM_DAY,
    val maxLossesPerSymDay: Int = GammaBlastEngine.MAX_LOSSES_PER_SYM_DAY,
    val isSyncing: Boolean = false,
    val lastSyncTimeLabel: String = "Never",
    val lastStatusNote: String? = null,
    val message: String? = null,
    val csvToShare: String? = null,
    val setupFilter: GammaBlastSetup? = null,
    val dataSourceBadge: String = "—"
) {
    val openTrades: List<GammaBlastTrade>
        get() = trades.filter { it.status == GammaBlastTradeStatus.OPEN }

    val closedTrades: List<GammaBlastTrade>
        get() = trades.filter { it.status == GammaBlastTradeStatus.CLOSED }

    val filteredTrades: List<GammaBlastTrade>
        get() = trades.asReversed().filter { setupFilter == null || it.setup == setupFilter }

    val todayTradeCountForSymbol: Int
        get() {
            val today = LocalDate.now(GammaBlastEngine.IST_ZONE).toString()
            return trades.count { it.symbol.equals(selectedSymbol, ignoreCase = true) && it.date == today }
        }

    val todayLossCountForSymbol: Int
        get() {
            val today = LocalDate.now(GammaBlastEngine.IST_ZONE).toString()
            return trades.count {
                it.symbol.equals(selectedSymbol, ignoreCase = true) &&
                    it.date == today &&
                    it.status == GammaBlastTradeStatus.CLOSED &&
                    it.netR < 0.0
            }
        }
}

@HiltViewModel
class GammaBlastViewModel @Inject constructor(
    private val bookStore: GammaBlastBookStore,
    private val coordinator: GammaBlastCoordinator
) : ViewModel() {

    private val _state = MutableStateFlow(GammaBlastUiState())
    val state: StateFlow<GammaBlastUiState> = _state.asStateFlow()

    private var autoSyncJob: Job? = null
    private var allUniverseByClass: Map<BlastAssetClass, BlastAssetRegistry.BlastUniverseResult> = emptyMap()
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

    init {
        viewModelScope.launch {
            bookStore.bookFlow.collect { snap ->
                val edgeRows = withContext(Dispatchers.Default) {
                    GammaBlastEngine.computeEdgeCheckRows(snap.trades)
                }
                _state.update {
                    it.copy(
                        trades = snap.trades,
                        alertsEnabled = snap.alertsEnabled,
                        autoSyncEnabled = snap.autoSyncEnabled,
                        allow1DteMode = snap.allow1DteMode,
                        riskBudgetInr = snap.riskBudgetInr,
                        riskBudgetEnabled = snap.riskBudgetEnabled,
                        dailyLimitsEnabled = snap.dailyLimitsEnabled,
                        maxTradesPerSymDay = snap.maxTradesPerSymDay,
                        maxLossesPerSymDay = snap.maxLossesPerSymDay,
                        edgeRows = edgeRows
                    )
                }
            }
        }
        viewModelScope.launch {
            coordinator.watchlistInstruments.collect { instruments ->
                val grouped = withContext(Dispatchers.Default) {
                    BlastAssetClass.entries.associateWith { cls ->
                        BlastAssetRegistry.resolveUniverseFor(cls, instruments)
                    }
                }
                allUniverseByClass = grouped
                val counts = grouped.mapValues { it.value.specs.size }
                val prev = _state.value
                val currentRes = grouped[prev.selectedAssetClass]
                val currentList = currentRes?.specs.orEmpty()
                val resolvedSymbol = when {
                    prev.selectedSymbol.isNotBlank() &&
                        currentList.any { it.symbol.equals(prev.selectedSymbol, ignoreCase = true) } -> prev.selectedSymbol
                    currentList.isNotEmpty() -> currentList.first().symbol
                    else -> ""
                }
                val symbolChanged = resolvedSymbol != prev.selectedSymbol
                _state.update {
                    it.copy(
                        availableSymbols = currentList,
                        universeSourceLabel = currentRes?.sourceLabel.orEmpty(),
                        symbolCountsByClass = counts,
                        selectedSymbol = resolvedSymbol,
                        latestInput = if (resolvedSymbol.isBlank()) null else it.latestInput,
                        latestReadiness = if (resolvedSymbol.isBlank()) null else it.latestReadiness
                    )
                }
                if (resolvedSymbol.isNotBlank() && (symbolChanged || prev.latestInput == null)) {
                    refreshSnapshotOnly(resolvedSymbol)
                }
            }
        }
    }

    fun selectAssetClass(assetClass: BlastAssetClass) {
        val res = allUniverseByClass[assetClass]
        val list = res?.specs.orEmpty()
        val defaultSym = list.firstOrNull()?.symbol.orEmpty()
        _state.update {
            it.copy(
                selectedAssetClass = assetClass,
                availableSymbols = list,
                universeSourceLabel = res?.sourceLabel.orEmpty(),
                selectedSymbol = defaultSym,
                latestInput = if (defaultSym.isBlank()) null else it.latestInput,
                latestReadiness = if (defaultSym.isBlank()) null else it.latestReadiness,
                lastStatusNote = null
            )
        }
        if (defaultSym.isNotBlank()) {
            refreshSnapshotOnly(defaultSym)
        }
    }

    fun selectSymbol(symbol: String) {
        val clean = symbol.trim().uppercase(Locale.US)
        if (clean.isBlank()) return
        val matchedClass = allUniverseByClass.entries
            .firstOrNull { entry -> entry.value.specs.any { it.symbol.equals(clean, ignoreCase = true) } }
            ?.key ?: _state.value.selectedAssetClass
        val res = allUniverseByClass[matchedClass]
        _state.update {
            it.copy(
                selectedAssetClass = matchedClass,
                availableSymbols = res?.specs.orEmpty(),
                universeSourceLabel = res?.sourceLabel.orEmpty(),
                selectedSymbol = clean,
                lastStatusNote = null
            )
        }
        refreshSnapshotOnly(clean)
    }

    fun setSetupFilter(setup: GammaBlastSetup?) = _state.update { it.copy(setupFilter = setup) }

    fun setAlertsEnabled(enabled: Boolean) {
        viewModelScope.launch { bookStore.setAlertsEnabled(enabled) }
    }

    fun setAllow1DteMode(enabled: Boolean) {
        viewModelScope.launch { bookStore.setAllow1DteMode(enabled) }
        _state.update { it.copy(allow1DteMode = enabled) }
        reEvaluateCurrentReadiness(allow1Dte = enabled, bypassWindow = _state.value.bypassWindowForSim)
    }

    fun setRiskBudgetInr(budget: Double) {
        viewModelScope.launch { bookStore.setRiskBudgetInr(budget) }
    }

    fun setRiskBudgetEnabled(enabled: Boolean) {
        viewModelScope.launch { bookStore.setRiskBudgetEnabled(enabled) }
    }

    fun setDailyLimitsEnabled(enabled: Boolean) {
        viewModelScope.launch { bookStore.setDailyLimitsEnabled(enabled) }
    }

    fun setDailyLimits(maxTrades: Int, maxLosses: Int) {
        viewModelScope.launch { bookStore.setDailyLimits(maxTrades, maxLosses) }
    }

    fun setBypassWindowForSim(enabled: Boolean) {
        _state.update {
            it.copy(
                bypassWindowForSim = enabled,
                message = if (enabled) "Paper sim override ON: 13:45–15:05 IST gate bypassed." else "Standard 13:45–15:05 IST window active."
            )
        }
        reEvaluateCurrentReadiness(allow1Dte = _state.value.allow1DteMode, bypassWindow = enabled)
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        viewModelScope.launch { bookStore.setAutoSyncEnabled(enabled) }
        _state.update { it.copy(autoSyncEnabled = enabled) }
        autoSyncJob?.cancel()
        if (enabled) {
            autoSyncJob = viewModelScope.launch {
                while (isActive) {
                    syncLiveNow()
                    delay(30_000L)
                }
            }
        }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }
    fun clearCsvShare() = _state.update { it.copy(csvToShare = null) }

    fun prepareCsvExport() {
        _state.update { it.copy(csvToShare = GammaBlastEngine.toLogCsv(it.trades)) }
    }

    fun clearBook() {
        viewModelScope.launch {
            bookStore.clearAll()
            _state.update { it.copy(message = "Blast paper book cleared.", lastStatusNote = null) }
        }
    }

    fun forceCloseTrade(tradeId: String) {
        viewModelScope.launch {
            val msg = coordinator.forceCloseTrade(tradeId)
            if (msg != null) _state.update { it.copy(message = msg) }
        }
    }

    private fun reEvaluateCurrentReadiness(allow1Dte: Boolean, bypassWindow: Boolean) {
        val inp = _state.value.latestInput ?: return
        viewModelScope.launch {
            val r = coordinator.evaluateReadinessOnly(inp, allow1Dte, bypassWindow)
            _state.update { it.copy(latestReadiness = r) }
        }
    }

    fun refreshSnapshotOnly(symbol: String = _state.value.selectedSymbol) {
        if (symbol.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(isSyncing = true) }
            val (input, badge) = coordinator.buildMarketInput(symbol)
            val readiness = coordinator.evaluateReadinessOnly(
                input = input,
                allow1DteMode = _state.value.allow1DteMode,
                bypassWindowForSim = _state.value.bypassWindowForSim
            )
            _state.update {
                it.copy(
                    latestInput = input,
                    latestReadiness = readiness,
                    dataSourceBadge = badge,
                    isSyncing = false,
                    lastSyncTimeLabel = ZonedDateTime.now(GammaBlastEngine.IST_ZONE).format(timeFmt)
                )
            }
        }
    }

    fun syncLiveNow() {
        val sym = _state.value.selectedSymbol
        if (_state.value.isSyncing || sym.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(isSyncing = true) }
            val outcome = coordinator.syncSymbol(
                symbol = sym,
                ignoreWindowFilter = _state.value.bypassWindowForSim,
                fromBackground = false
            )
            val nowLabel = ZonedDateTime.now(GammaBlastEngine.IST_ZONE).format(timeFmt)
            val ev = outcome.result.event
            val msg = when {
                ev != null && _state.value.alertsEnabled -> "[Blast Alert] ${ev.symbol} (${ev.setup.code}) • ${ev.summary}"
                ev != null -> ev.summary
                else -> null
            }
            _state.update {
                it.copy(
                    latestInput = outcome.input,
                    latestReadiness = outcome.result.readiness,
                    dataSourceBadge = outcome.badge,
                    isSyncing = false,
                    lastSyncTimeLabel = nowLabel,
                    lastStatusNote = ev?.summary ?: outcome.result.skippedReason,
                    message = msg
                )
            }
        }
    }

    override fun onCleared() {
        autoSyncJob?.cancel()
        super.onCleared()
    }
}
