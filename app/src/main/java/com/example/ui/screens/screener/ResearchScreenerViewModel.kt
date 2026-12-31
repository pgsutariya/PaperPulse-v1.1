package com.example.ui.screens.screener

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.screener.ResearchScreenerRepository
import com.example.domain.screener.AmfiRankEntry
import com.example.domain.screener.CapTier
import com.example.domain.screener.DividendEntry
import com.example.domain.screener.DividendPreset
import com.example.domain.screener.DividendScreenResult
import com.example.domain.screener.DividendScreenerEngine
import com.example.domain.screener.FilterStatus
import com.example.domain.screener.FundamentalScreenResult
import com.example.domain.screener.FundamentalScreenerEngine
import com.example.domain.screener.InvestmentHorizon
import com.example.domain.screener.LionPerformanceSummary
import com.example.domain.screener.LionResearchEntry
import com.example.domain.screener.LionResearchOutcome
import com.example.domain.screener.LionResearchPerformanceCalculator
import com.example.domain.screener.LionResearchStatus
import com.example.domain.screener.LionTrackingEvaluator
import com.example.domain.screener.LionTrackingStatus
import com.example.domain.screener.ScreenerConfig
import com.example.domain.screener.ScreenerStockInput
import com.example.domain.screener.SectorRotationEngine
import com.example.domain.screener.SectorRotationSnapshot
import com.example.domain.screener.SwingSetupScan
import com.example.domain.screener.SwingSetupScannerEngine
import com.example.domain.screener.SwingSetupTag
import com.example.domain.screener.VcpEvaluation
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject

enum class ScreenerTab(val label: String) {
    FUNDAMENTALS("Fundamentals"),
    DIVIDEND("Dividend"),
    CONFIG("Config & CSV")
}

data class ResearchScreenerUiState(
    val selectedTab: ScreenerTab = ScreenerTab.FUNDAMENTALS,
    val selectedCapTier: CapTier? = null,
    val selectedStatusFilter: FilterStatus? = null,
    val selectedSwingSetup: SwingSetupTag? = null,
    val selectedDividendPreset: DividendPreset = DividendPreset.SAFE_DIVIDEND,
    val selectedHorizon: InvestmentHorizon = InvestmentHorizon.DEFAULT,
    val searchQuery: String = "",
    val config: ScreenerConfig = ScreenerConfig(),
    val fundamentalResults: List<FundamentalScreenResult> = emptyList(),
    val dividendResults: List<DividendScreenResult> = emptyList(),
    val vcpBySymbol: Map<String, VcpEvaluation> = emptyMap(),
    val swingScansBySymbol: Map<String, SwingSetupScan> = emptyMap(),
    val dailyBarsBySymbol: Map<String, List<com.example.domain.screener.DailyOhlcvBar>> = emptyMap(),
    val benchmarkBars: List<com.example.domain.screener.DailyOhlcvBar> = emptyList(),
    val sectorRotation: SectorRotationSnapshot = SectorRotationSnapshot(),
    val hasBenchmarkRs: Boolean = false,
    val lionOpenEntries: List<LionResearchEntry> = emptyList(),
    val lionJournalEntries: List<LionResearchEntry> = emptyList(),
    val lionPerformance: LionPerformanceSummary = LionPerformanceSummary(),
    val swingSelectedHorizon: InvestmentHorizon = InvestmentHorizon.SWING,
    val swingOpenEntries: List<LionResearchEntry> = emptyList(),
    val swingJournalEntries: List<LionResearchEntry> = emptyList(),
    val swingPerformance: LionPerformanceSummary = LionPerformanceSummary(),
    val overrideStatus: Map<String, Boolean> = emptyMap(),
    val statusMessage: String? = null,
    val amfiCount: Int = 0,
    val stockCount: Int = 0,
    val dividendRowCount: Int = 0,
    val isLoading: Boolean = true,
    val isBrokerConnected: Boolean = false,
    val isUsingFreeApiFallback: Boolean = false,
    val feedModeLabel: String = "Checking feed..."
)

/**
 * Strictly read-only ViewModel for the standalone Research Screener tab.
 * Holds NO references to signal engines, paper trades, orders, brokers, or alerts.
 */
@HiltViewModel
class ResearchScreenerViewModel @Inject constructor(
    private val repository: ResearchScreenerRepository
) : ViewModel() {

    private var cachedAmfi: Map<String, AmfiRankEntry> = emptyMap()
    private var cachedStocks: List<ScreenerStockInput> = emptyList()
    private var cachedDividends: List<DividendEntry> = emptyList()
    private var cachedRiskNotes: Map<String, String> = emptyMap()
    private var cachedLionEntries: List<LionResearchEntry> = emptyList()
    private var cachedSwingEntries: List<LionResearchEntry> = emptyList()

    private val _uiState = MutableStateFlow(ResearchScreenerUiState())
    val uiState: StateFlow<ResearchScreenerUiState> = _uiState.asStateFlow()

    init {
        reloadAll()
    }

    fun reloadAll() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val loaded = withContext(Dispatchers.IO) {
                val cfg = repository.loadConfig()
                val amfi = repository.loadAmfiRanks()
                val rawStocks = repository.loadFundamentals()
                val divs = repository.loadDividends()
                val notes = repository.loadRiskNotes()
                val horizon = repository.loadLionHorizon()
                val lionEntries = repository.loadLionResearchEntries()
                val swingHorizon = repository.loadSwingHorizon()
                val swingEntries = repository.loadSwingSignalEntries()
                val overrides = repository.getOverrideStatus()
                val brokerConnected = repository.isBrokerConnected()
                val todayLabel = com.example.domain.screener.ScreenerFormatters.formatDate(LocalDate.now())
                var freeApiHits = 0
                val benchmarkBars = runCatching { repository.fetchBenchmarkDailyBars() }.getOrDefault(emptyList())
                val rawScanMap = LinkedHashMap<String, SwingSetupScan>()
                val barsMap = LinkedHashMap<String, List<com.example.domain.screener.DailyOhlcvBar>>()
                val lastBarBySymbol = HashMap<String, com.example.domain.screener.DailyOhlcvBar?>()
                val prevCloseBySymbol = HashMap<String, Double?>()
                var anyBenchmarkRs = false
                val stocks = rawStocks.map { stock ->
                    val quote = runCatching { repository.fetchFreeApiQuote(stock.symbol) }.getOrNull()
                    val bars = quote?.dailyBars.orEmpty()
                    val scan = SwingSetupScannerEngine.evaluate(
                        stockBars = bars,
                        benchmarkBars = benchmarkBars
                    )
                    val symKey = stock.symbol.uppercase(java.util.Locale.ENGLISH)
                    rawScanMap[symKey] = scan
                    if (bars.isNotEmpty()) barsMap[symKey] = bars
                    lastBarBySymbol[symKey] = bars.lastOrNull()
                    prevCloseBySymbol[symKey] = if (bars.size >= 2) bars[bars.size - 2].close else null
                    if (scan.hasBenchmarkRs) anyBenchmarkRs = true
                    if (!brokerConnected && quote != null) {
                        freeApiHits++
                        stock.copy(
                            currentPrice = quote.price,
                            priceChange12mPct = stock.priceChange12mPct ?: quote.priceChange12mPct,
                            source = if (stock.source.isBlank() || stock.source == "csv_import_needed") {
                                "yahoo_free_api"
                            } else {
                                "${stock.source} + yahoo_free_api"
                            },
                            dataDate = stock.dataDate.ifBlank { todayLabel }
                        )
                    } else {
                        stock
                    }
                }
                val scanMap = SwingSetupScannerEngine.rankUniverse(rawScanMap)
                val vcpMap = scanMap.mapValues { it.value.vcp }
                val benchmarkReturns = if (benchmarkBars.size >= 22) {
                    SwingSetupScannerEngine.evaluate(benchmarkBars).returns
                } else {
                    null
                }
                val sectorInputs = stocks.mapNotNull { st ->
                    val key = st.symbol.uppercase(java.util.Locale.ENGLISH)
                    val scan = scanMap[key] ?: return@mapNotNull null
                    SectorRotationEngine.SectorStockInput(
                        symbol = st.symbol,
                        sector = st.sector.orEmpty(),
                        scan = scan,
                        lastBar = lastBarBySymbol[key],
                        prevClose = prevCloseBySymbol[key],
                        bars = barsMap[key].orEmpty()
                    )
                }
                val sectorRotation = SectorRotationEngine.compute(
                    items = sectorInputs,
                    benchmarkReturns = benchmarkReturns,
                    benchmarkBars = benchmarkBars
                )
                val modeLabel = when {
                    brokerConnected -> "Broker Connected"
                    freeApiHits > 0 -> "Free API Fallback ($freeApiHits quotes)"
                    else -> "Free API Fallback (offline / CSV only)"
                }
                LoadedBundle(
                    cfg,
                    amfi,
                    stocks,
                    divs,
                    notes,
                    horizon,
                    lionEntries,
                    swingHorizon,
                    swingEntries,
                    overrides,
                    vcpMap,
                    scanMap,
                    barsMap,
                    benchmarkBars,
                    sectorRotation,
                    anyBenchmarkRs,
                    brokerConnected,
                    !brokerConnected && freeApiHits > 0,
                    modeLabel
                )
            }
            cachedAmfi = loaded.amfi
            cachedStocks = loaded.stocks
            cachedDividends = loaded.dividends
            cachedRiskNotes = loaded.notes
            cachedLionEntries = loaded.lionEntries
            cachedSwingEntries = loaded.swingEntries
            val preset = _uiState.value.selectedDividendPreset
            val (fundRes, divRes) = evaluateAll(loaded.config, preset)
            val openEntries = loaded.lionEntries
                .filter { it.status == LionResearchStatus.OPEN }
                .sortedBy { it.targetDateIso }
            val journalEntries = loaded.lionEntries
                .filter { it.status == LionResearchStatus.CLOSED }
                .sortedByDescending { it.closedDateIso ?: it.entryDateIso }
            val performance = LionResearchPerformanceCalculator.compute(journalEntries)
            val swingOpen = loaded.swingEntries
                .filter { it.status == LionResearchStatus.OPEN }
                .sortedBy { it.targetDateIso }
            val swingJournal = loaded.swingEntries
                .filter { it.status == LionResearchStatus.CLOSED }
                .sortedByDescending { it.closedDateIso ?: it.entryDateIso }
            val swingPerf = LionResearchPerformanceCalculator.compute(swingJournal)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    selectedHorizon = loaded.horizon,
                    config = loaded.config,
                    fundamentalResults = fundRes,
                    dividendResults = divRes,
                    vcpBySymbol = loaded.vcpBySymbol,
                    swingScansBySymbol = loaded.swingScansBySymbol,
                    dailyBarsBySymbol = loaded.dailyBarsBySymbol,
                    benchmarkBars = loaded.benchmarkBars,
                    sectorRotation = loaded.sectorRotation,
                    hasBenchmarkRs = loaded.hasBenchmarkRs,
                    lionOpenEntries = openEntries,
                    lionJournalEntries = journalEntries,
                    lionPerformance = performance,
                    swingSelectedHorizon = loaded.swingHorizon,
                    swingOpenEntries = swingOpen,
                    swingJournalEntries = swingJournal,
                    swingPerformance = swingPerf,
                    overrideStatus = loaded.overrides,
                    amfiCount = loaded.amfi.size,
                    stockCount = loaded.stocks.size,
                    dividendRowCount = loaded.dividends.size,
                    isBrokerConnected = loaded.brokerConnected,
                    isUsingFreeApiFallback = loaded.usedFreeApi,
                    feedModeLabel = loaded.feedModeLabel
                )
            }
        }
    }

    fun selectTab(tab: ScreenerTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectCapTier(tier: CapTier?) {
        _uiState.update { it.copy(selectedCapTier = tier) }
    }

    fun selectStatusFilter(status: FilterStatus?) {
        _uiState.update { it.copy(selectedStatusFilter = status) }
    }

    fun selectSwingSetup(tag: SwingSetupTag?) {
        _uiState.update { it.copy(selectedSwingSetup = if (it.selectedSwingSetup == tag) null else tag) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun selectDividendPreset(preset: DividendPreset) {
        if (_uiState.value.selectedDividendPreset == preset) return
        val cfg = _uiState.value.config
        val divRes = evaluateDividends(cfg, preset)
        _uiState.update { it.copy(selectedDividendPreset = preset, dividendResults = divRes) }
    }

    fun selectHorizon(horizon: InvestmentHorizon) {
        if (_uiState.value.selectedHorizon == horizon) return
        _uiState.update { it.copy(selectedHorizon = horizon) }
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveLionHorizon(horizon)
        }
    }

    /** Logs a strictly read-only Lion research thesis into Open (never creates a paper trade or order). */
    fun trackLionResearch(
        symbol: String,
        companyName: String,
        capTier: CapTier,
        amfiRank: Int?,
        horizon: InvestmentHorizon,
        entryPrice: Double?,
        thesisNote: String,
        stopLoss: Double? = null,
        target1: Double? = null,
        target2: Double? = null,
        target3: Double? = null,
        initialTrackingStatus: LionTrackingStatus = LionTrackingStatus.OPEN,
        validDaysOverride: Long? = null
    ) {
        viewModelScope.launch {
            val nowMs = System.currentTimeMillis()
            val today = LocalDate.now()
            val validDays = (validDaysOverride ?: horizon.days).coerceAtLeast(1L)
            val targetDate = today.plusDays(validDays)
            val cleanSl = stopLoss?.takeIf { it > 0.0 }
            val safeStatus = if (initialTrackingStatus == LionTrackingStatus.ARMED) {
                LionTrackingStatus.ARMED
            } else {
                LionTrackingStatus.OPEN
            }
            val entry = LionResearchEntry(
                id = UUID.randomUUID().toString(),
                symbol = symbol.trim().uppercase(),
                companyName = companyName.trim(),
                capTierName = capTier.name,
                amfiRank = amfiRank,
                horizon = horizon,
                entryDateIso = today.toString(),
                targetDateIso = targetDate.toString(),
                entryPrice = entryPrice?.takeIf { it > 0.0 },
                stopLoss = cleanSl,
                initialStopLoss = cleanSl,
                trailingStopLoss = cleanSl,
                target1 = target1?.takeIf { it > 0.0 },
                target2 = target2?.takeIf { it > 0.0 },
                target3 = target3?.takeIf { it > 0.0 },
                trailingTarget = null,
                thesisNote = thesisNote.trim(),
                status = LionResearchStatus.OPEN,
                trackingStatus = safeStatus,
                armedAtMillis = nowMs,
                triggeredAtMillis = if (safeStatus.isTriggered) nowMs else null,
                validTillMillis = LionTrackingEvaluator.defaultValidTillMillis(targetDate.toString())
            )
            val next = listOf(entry) + cachedLionEntries
            persistAndPublishLionEntries(next, "Tracking ${entry.symbol} (${safeStatus.label} · ${horizon.shortLabel})")
        }
    }

    /** Marks an ARMED Lion research watch as TRIGGERED / OPEN with timestamp and optional fill price. */
    fun markLionTriggered(id: String, triggerPrice: Double?) {
        viewModelScope.launch {
            val nowMs = System.currentTimeMillis()
            var updatedSymbol: String? = null
            val next = cachedLionEntries.map { entry ->
                if (entry.id == id && entry.status == LionResearchStatus.OPEN) {
                    updatedSymbol = entry.symbol
                    val fill = triggerPrice?.takeIf { it > 0.0 } ?: entry.entryPrice
                    entry.copy(
                        trackingStatus = LionTrackingStatus.OPEN,
                        entryPrice = fill,
                        triggeredAtMillis = nowMs,
                        bestPrice = listOfNotNull(entry.bestPrice, fill).maxOrNull(),
                        worstPrice = listOfNotNull(entry.worstPrice, fill).minOrNull()
                    )
                } else {
                    entry
                }
            }
            if (updatedSymbol != null) {
                persistAndPublishLionEntries(next, "Triggered $updatedSymbol → Open · Live")
            }
        }
    }

    /** Updates trailing Stop Loss, trailing Target, and Valid Till for an open Lion research entry. */
    fun updateLionTrail(
        id: String,
        trailingStop: Double?,
        trailingTarget: Double?,
        validDaysFromToday: Long?
    ) {
        viewModelScope.launch {
            var updatedSymbol: String? = null
            val next = cachedLionEntries.map { entry ->
                if (entry.id == id && entry.status == LionResearchStatus.OPEN) {
                    updatedSymbol = entry.symbol
                    val nextDateIso = if (validDaysFromToday != null && validDaysFromToday > 0L) {
                        LocalDate.now().plusDays(validDaysFromToday).toString()
                    } else {
                        entry.targetDateIso
                    }
                    val nextValidMs = if (validDaysFromToday != null && validDaysFromToday > 0L) {
                        LionTrackingEvaluator.defaultValidTillMillis(nextDateIso)
                    } else {
                        entry.validTillMillis
                    }
                    val cleanTrailSl = trailingStop?.takeIf { it > 0.0 }
                    val cleanTrailTgt = trailingTarget?.takeIf { it > 0.0 }
                    val isCostOrBetter = entry.entryPrice != null && cleanTrailSl != null && cleanTrailSl >= entry.entryPrice
                    entry.copy(
                        trailingStopLoss = cleanTrailSl ?: entry.trailingStopLoss,
                        trailingTarget = cleanTrailTgt,
                        targetDateIso = nextDateIso,
                        validTillMillis = nextValidMs,
                        breakEvenAtMillis = if (isCostOrBetter && entry.breakEvenAtMillis == null) {
                            System.currentTimeMillis()
                        } else {
                            entry.breakEvenAtMillis
                        }
                    )
                } else {
                    entry
                }
            }
            if (updatedSymbol != null) {
                persistAndPublishLionEntries(next, "Updated trail SL/Target for $updatedSymbol")
            }
        }
    }

    /** Closes an open Lion research entry and logs it into the read-only Journal for Performance tracking. */
    fun closeLionResearch(
        id: String,
        exitPrice: Double?,
        outcome: LionResearchOutcome,
        closingNote: String
    ) {
        viewModelScope.launch {
            val today = LocalDate.now().toString()
            var closedSymbol: String? = null
            val next = cachedLionEntries.map { entry ->
                if (entry.id == id) {
                    closedSymbol = entry.symbol
                    entry.copy(
                        status = LionResearchStatus.CLOSED,
                        closedDateIso = today,
                        exitPrice = exitPrice?.takeIf { it >= 0.0 },
                        outcome = outcome,
                        closingNote = closingNote.trim()
                    )
                } else {
                    entry
                }
            }
            if (closedSymbol != null) {
                persistAndPublishLionEntries(next, "Closed $closedSymbol review → Lion Journal")
            }
        }
    }

    fun deleteLionResearch(id: String) {
        viewModelScope.launch {
            val target = cachedLionEntries.firstOrNull { it.id == id } ?: return@launch
            val next = cachedLionEntries.filterNot { it.id == id }
            persistAndPublishLionEntries(next, "Removed ${target.symbol} research entry")
        }
    }

    private suspend fun persistAndPublishLionEntries(entries: List<LionResearchEntry>, message: String) {
        withContext(Dispatchers.IO) { repository.saveLionResearchEntries(entries) }
        cachedLionEntries = entries
        val openEntries = entries
            .filter { it.status == LionResearchStatus.OPEN }
            .sortedBy { it.targetDateIso }
        val journalEntries = entries
            .filter { it.status == LionResearchStatus.CLOSED }
            .sortedByDescending { it.closedDateIso ?: it.entryDateIso }
        val performance = LionResearchPerformanceCalculator.compute(journalEntries)
        _uiState.update {
            it.copy(
                lionOpenEntries = openEntries,
                lionJournalEntries = journalEntries,
                lionPerformance = performance,
                statusMessage = message
            )
        }
    }

    fun selectSwingHorizon(horizon: InvestmentHorizon) {
        if (_uiState.value.swingSelectedHorizon == horizon) return
        _uiState.update { it.copy(swingSelectedHorizon = horizon) }
        viewModelScope.launch(Dispatchers.IO) {
            repository.saveSwingHorizon(horizon)
        }
    }

    /** Logs a strictly read-only Swing Scanner setup watch (never creates a paper trade or order). */
    fun trackSwingSignal(
        symbol: String,
        companyName: String,
        capTier: CapTier,
        amfiRank: Int?,
        horizon: InvestmentHorizon,
        entryPrice: Double?,
        thesisNote: String,
        stopLoss: Double? = null,
        target1: Double? = null,
        target2: Double? = null,
        target3: Double? = null,
        initialTrackingStatus: LionTrackingStatus = LionTrackingStatus.OPEN,
        validDaysOverride: Long? = null
    ) {
        viewModelScope.launch {
            val nowMs = System.currentTimeMillis()
            val today = LocalDate.now()
            val validDays = (validDaysOverride ?: horizon.days).coerceAtLeast(1L)
            val targetDate = today.plusDays(validDays)
            val cleanSl = stopLoss?.takeIf { it > 0.0 }
            val safeStatus = if (initialTrackingStatus == LionTrackingStatus.ARMED) {
                LionTrackingStatus.ARMED
            } else {
                LionTrackingStatus.OPEN
            }
            val entry = LionResearchEntry(
                id = UUID.randomUUID().toString(),
                symbol = symbol.trim().uppercase(),
                companyName = companyName.trim(),
                capTierName = capTier.name,
                amfiRank = amfiRank,
                horizon = horizon,
                entryDateIso = today.toString(),
                targetDateIso = targetDate.toString(),
                entryPrice = entryPrice?.takeIf { it > 0.0 },
                stopLoss = cleanSl,
                initialStopLoss = cleanSl,
                trailingStopLoss = cleanSl,
                target1 = target1?.takeIf { it > 0.0 },
                target2 = target2?.takeIf { it > 0.0 },
                target3 = target3?.takeIf { it > 0.0 },
                trailingTarget = null,
                thesisNote = thesisNote.trim(),
                status = LionResearchStatus.OPEN,
                trackingStatus = safeStatus,
                armedAtMillis = nowMs,
                triggeredAtMillis = if (safeStatus.isTriggered) nowMs else null,
                validTillMillis = LionTrackingEvaluator.defaultValidTillMillis(targetDate.toString())
            )
            val next = listOf(entry) + cachedSwingEntries
            persistAndPublishSwingEntries(next, "Tracking ${entry.symbol} (${safeStatus.label} · ${horizon.shortLabel})")
        }
    }

    fun markSwingTriggered(id: String, triggerPrice: Double?) {
        viewModelScope.launch {
            val nowMs = System.currentTimeMillis()
            var updatedSymbol: String? = null
            val next = cachedSwingEntries.map { entry ->
                if (entry.id == id && entry.status == LionResearchStatus.OPEN) {
                    updatedSymbol = entry.symbol
                    val fill = triggerPrice?.takeIf { it > 0.0 } ?: entry.entryPrice
                    entry.copy(
                        trackingStatus = LionTrackingStatus.OPEN,
                        entryPrice = fill,
                        triggeredAtMillis = nowMs,
                        bestPrice = listOfNotNull(entry.bestPrice, fill).maxOrNull(),
                        worstPrice = listOfNotNull(entry.worstPrice, fill).minOrNull()
                    )
                } else {
                    entry
                }
            }
            if (updatedSymbol != null) {
                persistAndPublishSwingEntries(next, "Triggered $updatedSymbol → Open · Live")
            }
        }
    }

    fun updateSwingTrail(
        id: String,
        trailingStop: Double?,
        trailingTarget: Double?,
        validDaysFromToday: Long?
    ) {
        viewModelScope.launch {
            var updatedSymbol: String? = null
            val next = cachedSwingEntries.map { entry ->
                if (entry.id == id && entry.status == LionResearchStatus.OPEN) {
                    updatedSymbol = entry.symbol
                    val nextDateIso = if (validDaysFromToday != null && validDaysFromToday > 0L) {
                        LocalDate.now().plusDays(validDaysFromToday).toString()
                    } else {
                        entry.targetDateIso
                    }
                    val nextValidMs = if (validDaysFromToday != null && validDaysFromToday > 0L) {
                        LionTrackingEvaluator.defaultValidTillMillis(nextDateIso)
                    } else {
                        entry.validTillMillis
                    }
                    val cleanTrailSl = trailingStop?.takeIf { it > 0.0 }
                    val cleanTrailTgt = trailingTarget?.takeIf { it > 0.0 }
                    val isCostOrBetter = entry.entryPrice != null && cleanTrailSl != null && cleanTrailSl >= entry.entryPrice
                    entry.copy(
                        trailingStopLoss = cleanTrailSl ?: entry.trailingStopLoss,
                        trailingTarget = cleanTrailTgt,
                        targetDateIso = nextDateIso,
                        validTillMillis = nextValidMs,
                        breakEvenAtMillis = if (isCostOrBetter && entry.breakEvenAtMillis == null) {
                            System.currentTimeMillis()
                        } else {
                            entry.breakEvenAtMillis
                        }
                    )
                } else {
                    entry
                }
            }
            if (updatedSymbol != null) {
                persistAndPublishSwingEntries(next, "Updated trail SL/Target for $updatedSymbol")
            }
        }
    }

    fun closeSwingSignal(
        id: String,
        exitPrice: Double?,
        outcome: LionResearchOutcome,
        closingNote: String
    ) {
        viewModelScope.launch {
            val today = LocalDate.now().toString()
            var closedSymbol: String? = null
            val next = cachedSwingEntries.map { entry ->
                if (entry.id == id) {
                    closedSymbol = entry.symbol
                    entry.copy(
                        status = LionResearchStatus.CLOSED,
                        closedDateIso = today,
                        exitPrice = exitPrice?.takeIf { it >= 0.0 },
                        outcome = outcome,
                        closingNote = closingNote.trim()
                    )
                } else {
                    entry
                }
            }
            if (closedSymbol != null) {
                persistAndPublishSwingEntries(next, "Closed $closedSymbol → Swing Journal")
            }
        }
    }

    fun deleteSwingSignal(id: String) {
        viewModelScope.launch {
            val target = cachedSwingEntries.firstOrNull { it.id == id } ?: return@launch
            val next = cachedSwingEntries.filterNot { it.id == id }
            persistAndPublishSwingEntries(next, "Removed ${target.symbol} swing entry")
        }
    }

    private suspend fun persistAndPublishSwingEntries(entries: List<LionResearchEntry>, message: String) {
        withContext(Dispatchers.IO) { repository.saveSwingSignalEntries(entries) }
        cachedSwingEntries = entries
        val openEntries = entries
            .filter { it.status == LionResearchStatus.OPEN }
            .sortedBy { it.targetDateIso }
        val journalEntries = entries
            .filter { it.status == LionResearchStatus.CLOSED }
            .sortedByDescending { it.closedDateIso ?: it.entryDateIso }
        val performance = LionResearchPerformanceCalculator.compute(journalEntries)
        _uiState.update {
            it.copy(
                swingOpenEntries = openEntries,
                swingJournalEntries = journalEntries,
                swingPerformance = performance,
                statusMessage = message
            )
        }
    }

    fun saveRiskNote(symbol: String, note: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.saveRiskNote(symbol, note) }
            val nextNotes = cachedRiskNotes.toMutableMap()
            val key = symbol.trim().uppercase()
            if (note.trim().isEmpty()) nextNotes.remove(key) else nextNotes[key] = note.trim()
            cachedRiskNotes = nextNotes
            val state = _uiState.value
            val divRes = evaluateDividends(state.config, state.selectedDividendPreset)
            _uiState.update {
                it.copy(
                    dividendResults = divRes,
                    statusMessage = "Saved risk note for $key"
                )
            }
        }
    }

    fun updateConfig(nextConfig: ScreenerConfig) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repository.saveConfig(nextConfig) }
            val preset = _uiState.value.selectedDividendPreset
            val (fundRes, divRes) = evaluateAll(nextConfig, preset)
            val overrides = withContext(Dispatchers.IO) { repository.getOverrideStatus() }
            _uiState.update {
                it.copy(
                    config = nextConfig,
                    fundamentalResults = fundRes,
                    dividendResults = divRes,
                    overrideStatus = overrides,
                    statusMessage = "Saved threshold configuration"
                )
            }
        }
    }

    fun resetConfigDefaults() {
        viewModelScope.launch {
            val defaultCfg = withContext(Dispatchers.IO) { repository.resetConfigToDefault() }
            val preset = _uiState.value.selectedDividendPreset
            val (fundRes, divRes) = evaluateAll(defaultCfg, preset)
            val overrides = withContext(Dispatchers.IO) { repository.getOverrideStatus() }
            _uiState.update {
                it.copy(
                    config = defaultCfg,
                    fundamentalResults = fundRes,
                    dividendResults = divRes,
                    overrideStatus = overrides,
                    statusMessage = "Thresholds reset to defaults"
                )
            }
        }
    }

    fun importAmfiCsv(csvText: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { repository.saveAmfiRanksCsv(csvText) }
            res.onSuccess { count ->
                _uiState.update { it.copy(statusMessage = "Imported $count AMFI rank entries") }
                reloadAll()
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "AMFI CSV import failed") }
            }
        }
    }

    fun importFundamentalsCsv(csvText: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { repository.saveFundamentalsCsv(csvText) }
            res.onSuccess { count ->
                _uiState.update { it.copy(statusMessage = "Imported $count stock fundamental rows") }
                reloadAll()
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "Fundamentals CSV import failed") }
            }
        }
    }

    fun importDividendsCsv(csvText: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { repository.saveDividendsCsv(csvText) }
            res.onSuccess { count ->
                _uiState.update { it.copy(statusMessage = "Imported $count dividend history rows") }
                reloadAll()
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = err.message ?: "Dividends CSV import failed") }
            }
        }
    }

    fun consumeStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun evaluateAll(
        config: ScreenerConfig,
        preset: DividendPreset
    ): Pair<List<FundamentalScreenResult>, List<DividendScreenResult>> {
        val fund = cachedStocks.map { stock ->
            FundamentalScreenerEngine.evaluate(
                input = stock,
                amfiEntry = cachedAmfi[stock.symbol.uppercase()],
                config = config.fundamentals
            )
        }.sortedWith(
            compareBy<FundamentalScreenResult> { statusOrder(it.overallStatus) }
                .thenBy { it.amfiRank ?: Int.MAX_VALUE }
                .thenBy { it.symbol }
        )
        return fund to evaluateDividends(config, preset)
    }

    private fun evaluateDividends(
        config: ScreenerConfig,
        preset: DividendPreset
    ): List<DividendScreenResult> {
        val today = LocalDate.now()
        return cachedStocks.map { stock ->
            DividendScreenerEngine.evaluate(
                input = stock,
                dividends = cachedDividends,
                preset = preset,
                asOfDate = today,
                amfiEntry = cachedAmfi[stock.symbol.uppercase()],
                manualRiskNote = cachedRiskNotes[stock.symbol.uppercase()].orEmpty(),
                config = config.dividends
            )
        }.sortedWith(
            compareBy<DividendScreenResult> { statusOrder(it.overallStatus) }
                .thenByDescending { it.regularDividend12mYieldPct ?: -1.0 }
                .thenBy { it.symbol }
        )
    }

    private fun statusOrder(status: FilterStatus): Int = when (status) {
        FilterStatus.PASS -> 0
        FilterStatus.UNKNOWN -> 1
        FilterStatus.FAIL -> 2
        FilterStatus.SKIPPED_BFSI -> 3
    }

    private data class LoadedBundle(
        val config: ScreenerConfig,
        val amfi: Map<String, AmfiRankEntry>,
        val stocks: List<ScreenerStockInput>,
        val dividends: List<DividendEntry>,
        val notes: Map<String, String>,
        val horizon: InvestmentHorizon,
        val lionEntries: List<LionResearchEntry>,
        val swingHorizon: InvestmentHorizon,
        val swingEntries: List<LionResearchEntry>,
        val overrides: Map<String, Boolean>,
        val vcpBySymbol: Map<String, VcpEvaluation>,
        val swingScansBySymbol: Map<String, SwingSetupScan>,
        val dailyBarsBySymbol: Map<String, List<com.example.domain.screener.DailyOhlcvBar>>,
        val benchmarkBars: List<com.example.domain.screener.DailyOhlcvBar>,
        val sectorRotation: SectorRotationSnapshot,
        val hasBenchmarkRs: Boolean,
        val brokerConnected: Boolean,
        val usedFreeApi: Boolean,
        val feedModeLabel: String
    )
}
