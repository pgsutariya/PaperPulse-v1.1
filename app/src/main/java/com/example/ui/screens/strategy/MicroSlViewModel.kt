package com.example.ui.screens.strategy

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.preferences.MicroSlBookStore
import com.example.data.strategy.MicroSlCoordinator
import com.example.domain.strategy.MicroSlEdgeRow
import com.example.domain.strategy.MicroSlEngine
import com.example.domain.strategy.MicroSlMarketInput
import com.example.domain.strategy.MicroSlSetup
import com.example.domain.strategy.MicroSlTrade
import com.example.domain.strategy.MicroSlTradeStatus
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

enum class MicroSlSubTab(val label: String) {
    LIVE("Live & Stats"),
    LOG("Trade Log")
}

data class MicroSlUiState(
    val selectedSymbol: String = "NIFTY",
    val subTab: MicroSlSubTab = MicroSlSubTab.LIVE,
    val trades: List<MicroSlTrade> = emptyList(),
    val edgeRows: List<MicroSlEdgeRow> = emptyList(),
    val latestInput: MicroSlMarketInput? = null,
    val alertsEnabled: Boolean = true,
    val autoSyncEnabled: Boolean = true,
    val bypassWindowForSim: Boolean = false,
    val isSyncing: Boolean = false,
    val lastSyncTimeLabel: String = "Never",
    val lastStatusNote: String? = null,
    val message: String? = null,
    val csvToShare: String? = null,
    val setupFilter: MicroSlSetup? = null,
    val dataSourceBadge: String = "—"
) {
    val openTradeForSymbol: MicroSlTrade?
        get() = trades.firstOrNull {
            it.symbol.equals(selectedSymbol, ignoreCase = true) && it.status == MicroSlTradeStatus.OPEN
        }

    val openTrades: List<MicroSlTrade>
        get() = trades.filter { it.status == MicroSlTradeStatus.OPEN }

    val filteredTrades: List<MicroSlTrade>
        get() = trades
            .asReversed()
            .filter { setupFilter == null || it.setup == setupFilter }

    val todayTradeCountForSymbol: Int
        get() {
            val today = LocalDate.now(MicroSlEngine.IST_ZONE).toString()
            return trades.count {
                it.symbol.equals(selectedSymbol, ignoreCase = true) && it.date == today
            }
        }

    val todayLossCountForSymbol: Int
        get() {
            val today = LocalDate.now(MicroSlEngine.IST_ZONE).toString()
            return trades.count {
                it.symbol.equals(selectedSymbol, ignoreCase = true) &&
                    it.date == today &&
                    it.status == MicroSlTradeStatus.CLOSED &&
                    it.netR < 0.0
            }
        }
}

@HiltViewModel
class MicroSlViewModel @Inject constructor(
    private val microSlBookStore: MicroSlBookStore,
    private val microSlCoordinator: MicroSlCoordinator
) : ViewModel() {

    private val _state = MutableStateFlow(MicroSlUiState())
    val state: StateFlow<MicroSlUiState> = _state.asStateFlow()

    private var autoSyncJob: Job? = null
    private val timeLabelFmt = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

    init {
        viewModelScope.launch {
            microSlBookStore.bookFlow.collect { snap ->
                val edgeRows = withContext(Dispatchers.Default) {
                    MicroSlEngine.computeEdgeCheckRows(snap.trades)
                }
                _state.update {
                    it.copy(
                        trades = snap.trades,
                        alertsEnabled = snap.alertsEnabled,
                        autoSyncEnabled = snap.autoSyncEnabled,
                        edgeRows = edgeRows
                    )
                }
            }
        }
    }

    fun selectSymbol(symbol: String) {
        val clean = symbol.trim().uppercase(Locale.US)
        _state.update { it.copy(selectedSymbol = clean, lastStatusNote = null) }
        refreshSnapshotOnly(clean)
    }

    fun selectSubTab(tab: MicroSlSubTab) = _state.update { it.copy(subTab = tab) }

    fun setSetupFilter(setup: MicroSlSetup?) = _state.update { it.copy(setupFilter = setup) }

    fun setAlertsEnabled(enabled: Boolean) {
        viewModelScope.launch { microSlBookStore.setAlertsEnabled(enabled) }
    }

    fun setBypassWindowForSim(enabled: Boolean) {
        _state.update {
            it.copy(
                bypassWindowForSim = enabled,
                message = if (enabled) "Paper simulation override ON: window filter bypassed." else "Standard 09:45–14:45 IST window active."
            )
        }
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        viewModelScope.launch { microSlBookStore.setAutoSyncEnabled(enabled) }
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
        val csv = MicroSlEngine.toLogCsv(_state.value.trades)
        _state.update { it.copy(csvToShare = csv) }
    }

    fun clearBook() {
        viewModelScope.launch {
            microSlBookStore.clearAll()
            _state.update { it.copy(message = "Micro SL paper book cleared.", lastStatusNote = null) }
        }
    }

    fun forceCloseTrade(tradeId: String) {
        viewModelScope.launch {
            val msg = microSlCoordinator.forceCloseTrade(tradeId)
            if (msg != null) {
                _state.update { it.copy(message = msg) }
            }
        }
    }

    fun refreshSnapshotOnly(symbol: String = _state.value.selectedSymbol) {
        viewModelScope.launch {
            _state.update { it.copy(isSyncing = true) }
            val (input, badge) = microSlCoordinator.buildMarketInput(symbol)
            _state.update {
                it.copy(
                    latestInput = input,
                    dataSourceBadge = badge,
                    isSyncing = false,
                    lastSyncTimeLabel = ZonedDateTime.now(MicroSlEngine.IST_ZONE).format(timeLabelFmt)
                )
            }
        }
    }

    fun syncLiveNow() {
        if (_state.value.isSyncing) return
        viewModelScope.launch {
            _state.update { it.copy(isSyncing = true) }
            val outcome = microSlCoordinator.syncSymbol(
                symbol = _state.value.selectedSymbol,
                ignoreWindowFilter = _state.value.bypassWindowForSim,
                fromBackground = false
            )
            val nowLabel = ZonedDateTime.now(MicroSlEngine.IST_ZONE).format(timeLabelFmt)
            val ev = outcome.result.event
            val msg = when {
                ev != null && _state.value.alertsEnabled ->
                    "[MicroSL Alert] ${ev.symbol} • ${ev.summary}"
                ev != null -> ev.summary
                else -> null
            }
            _state.update {
                it.copy(
                    latestInput = outcome.input,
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
