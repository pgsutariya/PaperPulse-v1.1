package com.example.ui.screens.watchlist

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.alerts.PriceAlert
import com.example.data.alerts.PriceAlertCondition
import com.example.data.alerts.PriceAlertRepository
import com.example.data.feed.live.AngelScripSearchResult
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.LiveConnectionStatus
import com.example.data.feed.live.SegmentFeedStatus
import com.example.data.market.MarketIntelligenceRepository
import com.example.data.news.MarketNewsArticle
import com.example.data.news.MarketNewsFeedState
import com.example.data.news.MarketNewsRepository
import com.example.data.news.WatchlistNewsGroundingEngine
import com.example.data.pattern.AutoPaperTradeCoordinator
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.domain.strategy.FeedHealthEvaluator
import com.example.domain.strategy.FeedHealthLevel
import com.example.domain.strategy.FeedHealthSnapshot as LiveFeedHealthSnapshot
import com.example.domain.strategy.RiskGuardrailEvaluator
import com.example.data.workspace.WatchlistImportResult
import com.example.data.workspace.WatchlistTransferRepository
import com.example.data.workspace.WorkspaceRepository
import com.example.domain.engine.MarketClock
import com.example.domain.engine.OptionLegQuote
import com.example.domain.engine.RiskMath
import com.example.domain.options.SeededOptionChainGenerator
import com.example.domain.watchlist.WatchlistImportMode
import com.example.domain.watchlist.WatchlistTransferFormat
import com.example.domain.workspace.ChartCellConfig
import com.example.domain.workspace.ChartLayoutMode
import com.example.domain.workspace.SavedWorkspace
import com.example.domain.workspace.WatchlistFlagColor
import com.example.domain.workspace.WatchlistItem
import com.example.domain.workspace.WatchlistSummary
import com.example.domain.workspace.WorkspaceLimits
import com.example.domain.workspace.WorkspacePolicy
import com.example.domain.market.GlobalMarketQuote
import com.example.domain.market.LiveFundamentalDetails
import com.example.domain.market.StockMarketSnapshot
import com.example.domain.model.AccountState
import com.example.domain.model.FeedConnectionState
import com.example.domain.model.FeedSourceType
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.Position
import com.example.ui.components.OptionChainModalState
import java.util.Locale
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal
import javax.inject.Inject

data class WatchlistUiState(
    val instruments: List<Instrument> = emptyList(),
    val searchQuery: String = "",
    val selectedSegment: MarketSegment? = null,
    val selectedType: InstrumentType? = null,
    val accountState: AccountState = AccountState(BigDecimal("1000000"), BigDecimal("1000000"), BigDecimal.ZERO),
    val unrealisedPnl: BigDecimal = BigDecimal.ZERO,
    val cryptoUnrealisedPnl: BigDecimal = BigDecimal.ZERO,
    val feedState: FeedConnectionState = FeedConnectionState.Connecting(FeedSourceType.SIMULATED),
    val activeFeedType: FeedType = FeedType.SIMULATED,
    val liveConnectionStatus: LiveConnectionStatus = LiveConnectionStatus.DISCONNECTED,
    val liveStatusMessage: String = "",
    val segmentStatuses: Map<MarketSegment, SegmentFeedStatus> = emptyMap(),
    val riskControlsSuspended: Boolean = false,
    val suspendedBannerMessage: String = "",
    val istClockText: String = MarketClock.formatCurrentIstClock(),
    val hasAngelOneCredentials: Boolean = false,
    val liveSearchResults: List<AngelScripSearchResult> = emptyList(),
    val isLiveSearching: Boolean = false,
    val liveSearchError: String? = null,
    val addingToken: String? = null,
    val watchlistNewsState: MarketNewsFeedState = MarketNewsFeedState(),
    val watchlistNewsSymbols: List<String> = emptyList(),
    val selectedNewsSymbol: String? = null,
    val filteredWatchlistNews: List<MarketNewsArticle> = emptyList(),
    val priceAlerts: List<PriceAlert> = emptyList(),
    val activeAlertsBySymbol: Map<String, List<PriceAlert>> = emptyMap(),
    val ltpBySymbol: Map<String, BigDecimal> = emptyMap(),
    val globalMarkets: List<GlobalMarketQuote> = emptyList(),
    val isRefreshingGlobal: Boolean = false,
    val fundamentalSymbols: Set<String> = emptySet(),
    val selectedFundamentalStock: StockMarketSnapshot? = null,
    val selectedFundamentalDetails: LiveFundamentalDetails? = null,
    val isLoadingFundamentalDetails: Boolean = false,
    // Phase 6.1 & 6.2 Multiple Watchlists & Saved Workspaces
    val allUniverseInstruments: List<Instrument> = emptyList(),
    val watchlists: List<WatchlistSummary> = emptyList(),
    val activeWatchlistId: String = WorkspaceLimits.DEFAULT_WATCHLIST_ID,
    val activeWatchlistSymbols: Set<String> = emptySet(),
    val symbolFlagColors: Map<String, WatchlistFlagColor> = emptyMap(),
    val savedWorkspaces: List<SavedWorkspace> = emptyList(),
    val workspacePolicy: WorkspacePolicy = WorkspacePolicy(),
    val optionChainModal: OptionChainModalState = OptionChainModalState(),
    val spotIndices: List<Instrument> = emptyList()
)

data class DirectTradeEvent(
    val symbol: String,
    val side: OrderSide? = null,
    val openChart: Boolean = false
)

@HiltViewModel
class WatchlistViewModel @Inject constructor(
    private val marketDataRepository: MarketDataRepository,
    tradingRepository: TradingRepository,
    private val marketNewsRepository: MarketNewsRepository,
    private val priceAlertRepository: PriceAlertRepository,
    private val marketIntelligenceRepository: MarketIntelligenceRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val watchlistTransferRepository: WatchlistTransferRepository,
    private val prefsRepository: TradingPreferencesRepository,
    private val autoPaperTradeCoordinator: AutoPaperTradeCoordinator
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedSegment = MutableStateFlow<MarketSegment?>(null)
    private val selectedType = MutableStateFlow<InstrumentType?>(null)
    private val selectedNewsSymbol = MutableStateFlow<String?>(null)
    private val _selectedFundamentalSymbol = MutableStateFlow<String?>(null)
    private val _fundamentalDetailsMap = MutableStateFlow<Map<String, LiveFundamentalDetails>>(emptyMap())
    private val _isLoadingFundamentalDetails = MutableStateFlow(false)

    private val _liveSearchState = MutableStateFlow(LiveSearchSnapshot())
    private val _openSymbolEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val openSymbolEvents: SharedFlow<String> = _openSymbolEvents.asSharedFlow()

    private val _directTradeEvents = MutableSharedFlow<DirectTradeEvent>(extraBufferCapacity = 4)
    val directTradeEvents: SharedFlow<DirectTradeEvent> = _directTradeEvents.asSharedFlow()

    private val _workspaceMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val workspaceMessages: SharedFlow<String> = _workspaceMessages.asSharedFlow()

    private val _importReport = MutableStateFlow<WatchlistImportResult?>(null)

    /** Line-by-line outcome of the last watchlist import, shown until the user dismisses it. */
    val importReport: StateFlow<WatchlistImportResult?> = _importReport.asStateFlow()

    private val _isImporting = MutableStateFlow(false)

    /** True while a file is being read and resolved, so the UI can block a second pick. */
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _openWorkspaceChartEvents = MutableSharedFlow<SavedWorkspace>(extraBufferCapacity = 4)
    val openWorkspaceChartEvents: SharedFlow<SavedWorkspace> = _openWorkspaceChartEvents.asSharedFlow()

    private val _optionChainModal = MutableStateFlow(OptionChainModalState())
    private var optionChainModalJob: Job? = null
    private var liveSearchJob: Job? = null
    @Volatile
    private var latestAllInstruments: List<Instrument> = emptyList()

    init {
        viewModelScope.launch {
            val initialInstruments = marketDataRepository.instruments.first { it.isNotEmpty() }
            latestAllInstruments = initialInstruments
            workspaceRepository.ensureDefaultWatchlistSeeded(initialInstruments.map { it.symbol })
            marketIntelligenceRepository.mergeWatchlistInstruments(initialInstruments)
            marketNewsRepository.refreshForWatchlist(
                instruments = initialInstruments,
                focusSymbol = null,
                force = false
            )
        }
        viewModelScope.launch {
            marketIntelligenceRepository.refreshAll()
            while (true) {
                delay(30_000L)
                runCatching { marketIntelligenceRepository.refreshGlobalMarketsOnly() }
            }
        }
    }

    private val clockFlow = flow {
        while (true) {
            emit(MarketClock.formatCurrentIstClock())
            delay(1000L)
        }
    }

    private val newsBundleFlow = combine(
        marketNewsRepository.state,
        selectedNewsSymbol,
        priceAlertRepository.allAlerts
    ) { newsState, newsSymbol, alerts ->
        NewsAndAlertsBundle(newsState, newsSymbol, alerts)
    }

    private val marketIntelBundleFlow = combine(
        marketIntelligenceRepository.globalMarkets,
        marketIntelligenceRepository.isRefreshing,
        marketIntelligenceRepository.stocks,
        _selectedFundamentalSymbol,
        _fundamentalDetailsMap,
        _isLoadingFundamentalDetails
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val globals = values[0] as List<GlobalMarketQuote>
        val refreshing = values[1] as Boolean
        @Suppress("UNCHECKED_CAST")
        val stocks = values[2] as List<StockMarketSnapshot>
        val selFundSym = values[3] as String?
        @Suppress("UNCHECKED_CAST")
        val detailsMap = values[4] as Map<String, LiveFundamentalDetails>
        val loadingDetails = values[5] as Boolean
        MarketIntelBundle(
            globalMarkets = globals,
            isRefreshing = refreshing,
            stocks = stocks,
            selectedFundamentalSymbol = selFundSym,
            fundamentalDetailsMap = detailsMap,
            isLoadingFundamentalDetails = loadingDetails
        )
    }

    private val feedHealthFlow = combine(
        marketDataRepository.activeFeedType,
        marketDataRepository.liveConnectionStatus,
        marketDataRepository.liveStatusMessage,
        marketDataRepository.segmentStatuses,
        marketDataRepository.riskControlsSuspended,
        marketDataRepository.suspendedBannerMessage,
        marketDataRepository.brokerSettings
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val segStatuses = values[3] as Map<MarketSegment, SegmentFeedStatus>
        val settings = values[6] as com.example.data.feed.live.BrokerFeedSettings
        FeedHealthSnapshot(
            activeFeed = values[0] as FeedType,
            liveStatus = values[1] as LiveConnectionStatus,
            statusMessage = values[2] as String,
            segmentStatuses = segStatuses,
            riskControlsSuspended = values[4] as Boolean,
            suspendedBannerMessage = values[5] as String,
            hasAngelCreds = settings.hasAngelOneCredentials()
        )
    }

    private val workspaceBundleFlow = combine(
        workspaceRepository.watchlists,
        workspaceRepository.activeWatchlistId,
        workspaceRepository.activeWatchlistItems,
        workspaceRepository.savedWorkspaces
    ) { watchlists, activeId, activeItems, workspaces ->
        WorkspaceBundle(
            watchlists = watchlists,
            activeWatchlistId = activeId,
            activeItems = activeItems,
            savedWorkspaces = workspaces
        )
    }

    data class CommandBarState(
        val todayTotalPnlInr: BigDecimal = BigDecimal.ZERO,
        val dailyLossUsedPercent: Double = 0.0,
        val maxDailyLossPercent: Double = 3.0,
        val isGlobalLocked: Boolean = false,
        val lockReason: String? = null,
        val isAutoTradeEnabled: Boolean = false,
        val isFeedStalePaused: Boolean = false,
        val feedHealth: LiveFeedHealthSnapshot = LiveFeedHealthSnapshot(
            level = FeedHealthLevel.SIMULATED,
            label = "SIM",
            detail = "Paper simulation feed active"
        )
    )

    val commandBarState: StateFlow<CommandBarState> = combine(
        combine(
            tradingRepository.accountState,
            tradingRepository.positions,
            tradingRepository.journalEntries,
            marketDataRepository.instruments
        ) { acc, pos, journal, insts -> listOf(acc, pos, journal, insts) },
        prefsRepository.riskGuardrailConfigFlow,
        prefsRepository.autoPaperTradeConfigFlow,
        autoPaperTradeCoordinator.isPausedForStaleFeed,
        feedHealthFlow
    ) { coreList, guardrailCfg, autoCfg, stalePausedFromCoord, health ->
        @Suppress("UNCHECKED_CAST")
        val account = coreList[0] as AccountState
        @Suppress("UNCHECKED_CAST")
        val positions = coreList[1] as List<Position>
        @Suppress("UNCHECKED_CAST")
        val journal = coreList[2] as List<com.example.domain.model.TradeJournalEntry>
        @Suppress("UNCHECKED_CAST")
        val instruments = coreList[3] as List<Instrument>

        val ltpMap = instruments.associate { it.symbol to it.ltp }
        var indiaUnreal = BigDecimal.ZERO
        positions.forEach { pos ->
            if (!pos.segment.isUsdDenominated) {
                val ltp = ltpMap[pos.symbol] ?: pos.averageEntryPrice
                indiaUnreal = indiaUnreal.add(
                    RiskMath.calculateUnrealisedPnl(pos.averageEntryPrice, ltp, pos.quantity, pos.side == OrderSide.BUY)
                )
            }
        }
        val guardrail = RiskGuardrailEvaluator.evaluate(
            config = guardrailCfg,
            accountState = account,
            journalEntries = journal,
            isUsdBook = false
        )
        val feedEval = FeedHealthEvaluator.evaluateOverall(
            activeFeedType = health.activeFeed,
            connectionStatus = health.liveStatus,
            segmentStatuses = health.segmentStatuses,
            riskControlsSuspended = health.riskControlsSuspended,
            maxStaleSeconds = autoCfg.maxFeedStaleSeconds
        )
        CommandBarState(
            todayTotalPnlInr = guardrail.todayRealizedPnlInr.add(indiaUnreal),
            dailyLossUsedPercent = guardrail.todayLossUsedPercent,
            maxDailyLossPercent = guardrailCfg.maxDailyLossPercent,
            isGlobalLocked = guardrail.isLocked,
            lockReason = guardrail.primaryReason,
            isAutoTradeEnabled = autoCfg.enabled,
            isFeedStalePaused = stalePausedFromCoord || (autoCfg.pauseOnStaleFeed && feedEval.isStaleForAutoTrade),
            feedHealth = feedEval
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CommandBarState()
    )

    private val coreMarketFlow = combine(
        marketDataRepository.instruments,
        searchQuery,
        selectedSegment,
        selectedType,
        tradingRepository.accountState,
        tradingRepository.positions
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        CoreMarketBundle(
            instruments = values[0] as List<Instrument>,
            query = values[1] as String,
            segmentFilter = values[2] as MarketSegment?,
            typeFilter = values[3] as InstrumentType?,
            account = values[4] as AccountState,
            positions = values[5] as List<Position>
        )
    }

    val uiState: StateFlow<WatchlistUiState> = combine(
        coreMarketFlow,
        marketDataRepository.connectionState,
        feedHealthFlow,
        clockFlow,
        _liveSearchState,
        newsBundleFlow,
        marketIntelBundleFlow,
        workspaceBundleFlow,
        _optionChainModal
    ) { values ->
        val core = values[0] as CoreMarketBundle
        val allInstruments = core.instruments
        latestAllInstruments = allInstruments
        val query = core.query
        val segmentFilter = core.segmentFilter
        val typeFilter = core.typeFilter
        val account = core.account
        val positions = core.positions
        val feedState = values[1] as FeedConnectionState
        val health = values[2] as FeedHealthSnapshot
        val istClock = values[3] as String
        val liveSearch = values[4] as LiveSearchSnapshot
        val newsBundle = values[5] as NewsAndAlertsBundle
        val intelBundle = values[6] as MarketIntelBundle
        val wsBundle = values[7] as WorkspaceBundle
        val ocModal = values[8] as OptionChainModalState
        val newsState = newsBundle.newsState
        val newsSymbol = newsBundle.selectedSymbol
        val allAlerts = newsBundle.alerts

        val ltpMap = allInstruments.associate { it.symbol to it.ltp }
        var indiaUnrealised = BigDecimal.ZERO
        var cryptoUnrealised = BigDecimal.ZERO
        positions.forEach { pos ->
            val ltp = ltpMap[pos.symbol] ?: pos.averageEntryPrice
            val pnl = RiskMath.calculateUnrealisedPnl(
                entryPrice = pos.averageEntryPrice,
                ltp = ltp,
                quantity = pos.quantity,
                isLong = pos.side == OrderSide.BUY
            )
            // USD books (CRYPTO + US_STOCK + FOREX) accumulate into the USD wallet, not the INR one.
            if (pos.segment.isUsdDenominated) {
                cryptoUnrealised = cryptoUnrealised.add(pnl)
            } else {
                indiaUnrealised = indiaUnrealised.add(pnl)
            }
        }

        val memberSymbols = wsBundle.activeItems.map { it.symbol }.toSet()
        val memberOrder = wsBundle.activeItems.associate { it.symbol to it.position }
        val flagMap = wsBundle.activeItems.associate { it.symbol to it.flagColor }
        val activeWatchlistExists = wsBundle.watchlists.any { it.id == wsBundle.activeWatchlistId }
        val scopedInstruments = if (activeWatchlistExists) {
            allInstruments
                .filter { it.symbol in memberSymbols }
                .sortedBy { memberOrder[it.symbol] ?: Int.MAX_VALUE }
        } else {
            allInstruments
        }

        val filtered = scopedInstruments.filter { inst ->
            val matchesQuery = query.isBlank() ||
                inst.symbol.contains(query, ignoreCase = true) ||
                inst.displayName.contains(query, ignoreCase = true)
            val matchesSegment = segmentFilter == null || inst.segment == segmentFilter
            val matchesType = typeFilter == null || inst.type == typeFilter
            matchesQuery && matchesSegment && matchesType
        }

        val activeNewsScope = if (filtered.isNotEmpty()) filtered else allInstruments
        val watchlistSymbols = WatchlistNewsGroundingEngine.extractWatchlistSymbols(activeNewsScope)
        val effectiveNewsSymbol = newsSymbol?.takeIf { sym ->
            watchlistSymbols.any { it.equals(sym, ignoreCase = true) }
        }
        val filteredNews = WatchlistNewsGroundingEngine.filterArticlesForWatchlist(
            articles = newsState.articles,
            watchlist = activeNewsScope,
            selectedSymbol = effectiveNewsSymbol,
            watchlistOnly = true
        )

        val activeAlertsBySymbol = allAlerts
            .filter { it.isActive }
            .groupBy { it.symbol }

        val fundamentalSymbols = intelBundle.stocks
            .map { it.symbol.uppercase(Locale.US) }
            .toSet()
        val selectedFundamentalStock = intelBundle.selectedFundamentalSymbol?.let { sym ->
            intelBundle.stocks.firstOrNull { it.symbol.equals(sym, ignoreCase = true) }
        }
        val selectedFundamentalDetails = selectedFundamentalStock?.let {
            intelBundle.fundamentalDetailsMap[it.symbol.uppercase(Locale.US)]
        }

        WatchlistUiState(
            instruments = filtered,
            searchQuery = query,
            selectedSegment = segmentFilter,
            selectedType = typeFilter,
            accountState = account,
            unrealisedPnl = indiaUnrealised,
            cryptoUnrealisedPnl = cryptoUnrealised,
            feedState = feedState,
            activeFeedType = health.activeFeed,
            liveConnectionStatus = health.liveStatus,
            liveStatusMessage = health.statusMessage,
            segmentStatuses = health.segmentStatuses,
            riskControlsSuspended = health.riskControlsSuspended,
            suspendedBannerMessage = health.suspendedBannerMessage,
            istClockText = istClock,
            hasAngelOneCredentials = health.hasAngelCreds,
            liveSearchResults = liveSearch.results,
            isLiveSearching = liveSearch.isSearching,
            liveSearchError = liveSearch.error,
            addingToken = liveSearch.addingToken,
            watchlistNewsState = newsState,
            watchlistNewsSymbols = watchlistSymbols,
            selectedNewsSymbol = effectiveNewsSymbol,
            filteredWatchlistNews = filteredNews,
            priceAlerts = allAlerts,
            activeAlertsBySymbol = activeAlertsBySymbol,
            ltpBySymbol = ltpMap,
            globalMarkets = intelBundle.globalMarkets,
            isRefreshingGlobal = intelBundle.isRefreshing,
            fundamentalSymbols = fundamentalSymbols,
            selectedFundamentalStock = selectedFundamentalStock,
            selectedFundamentalDetails = selectedFundamentalDetails,
            isLoadingFundamentalDetails = intelBundle.isLoadingFundamentalDetails,
            allUniverseInstruments = allInstruments,
            watchlists = wsBundle.watchlists,
            activeWatchlistId = wsBundle.activeWatchlistId,
            activeWatchlistSymbols = memberSymbols,
            symbolFlagColors = flagMap,
            savedWorkspaces = wsBundle.savedWorkspaces,
            workspacePolicy = workspaceRepository.policy,
            optionChainModal = ocModal,
            spotIndices = listOf("NIFTY", "BANKNIFTY", "FINNIFTY", "SENSEX", "MIDCPNIFTY").mapNotNull { sym ->
                allInstruments.firstOrNull { it.symbol.equals(sym, ignoreCase = true) }
            }
        )
    }.conflate().flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = WatchlistUiState()
    )

    fun hasNotificationPermission(): Boolean = priceAlertRepository.hasSystemNotificationPermission()

    fun createPriceAlert(
        instrument: Instrument,
        targetPrice: BigDecimal,
        condition: PriceAlertCondition,
        note: String
    ) {
        viewModelScope.launch {
            priceAlertRepository.createAlert(
                instrument = instrument,
                targetPrice = targetPrice,
                condition = condition,
                note = note
            )
        }
    }

    fun deletePriceAlert(alertId: String) {
        viewModelScope.launch {
            priceAlertRepository.deleteAlert(alertId)
        }
    }

    fun rearmPriceAlert(alert: PriceAlert) {
        viewModelScope.launch {
            val ltp = latestAllInstruments.firstOrNull { it.symbol == alert.symbol }?.ltp ?: alert.targetPrice
            priceAlertRepository.rearmAlert(alert, ltp)
        }
    }

    fun clearTriggeredPriceAlerts() {
        viewModelScope.launch {
            priceAlertRepository.clearTriggeredAlerts()
        }
    }

    fun onSelectNewsSymbol(symbol: String?) {
        selectedNewsSymbol.value = symbol?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun refreshWatchlistNews(focusSymbol: String? = selectedNewsSymbol.value, force: Boolean = true) {
        viewModelScope.launch {
            val currentList = latestAllInstruments.ifEmpty {
                marketDataRepository.instruments.first()
            }
            if (currentList.isNotEmpty()) {
                marketNewsRepository.refreshForWatchlist(
                    instruments = currentList,
                    focusSymbol = focusSymbol,
                    force = force
                )
            }
        }
    }

    fun onSearchChange(query: String) {
        searchQuery.value = query
        triggerLiveSearch()
    }

    fun onQuickLiveSearch(query: String, typeHint: InstrumentType? = null) {
        selectedSegment.value = null
        selectedType.value = typeHint
        searchQuery.value = query
        triggerLiveSearch(immediate = true)
    }

    fun onSegmentSelected(segment: MarketSegment?) {
        selectedSegment.value = if (selectedSegment.value == segment) null else segment
        triggerLiveSearch()
    }

    fun onTypeSelected(type: InstrumentType?) {
        selectedType.value = if (selectedType.value == type) null else type
        triggerLiveSearch()
    }

    private fun triggerLiveSearch(immediate: Boolean = false) {
        liveSearchJob?.cancel()
        val q = searchQuery.value.trim()
        val seg = selectedSegment.value
        val type = selectedType.value

        if (q.length < 2) {
            _liveSearchState.value = LiveSearchSnapshot()
            return
        }

        liveSearchJob = viewModelScope.launch {
            if (!immediate) delay(320L)
            _liveSearchState.value = _liveSearchState.value.copy(isSearching = true, error = null)
            val result = marketDataRepository.searchLiveInstruments(
                query = q,
                segmentFilter = seg,
                typeFilter = type
            )
            result.onSuccess { list ->
                _liveSearchState.value = _liveSearchState.value.copy(
                    results = list,
                    isSearching = false,
                    error = null
                )
            }.onFailure { err ->
                _liveSearchState.value = _liveSearchState.value.copy(
                    results = emptyList(),
                    isSearching = false,
                    error = err.message ?: "Live instrument search failed"
                )
            }
        }
    }

    /** Remote search invoked by AddSymbolsToWatchlistDialog and SavedWorkspacesDialog. */
    fun searchLiveInstrumentsForDialog(query: String, segment: MarketSegment?) {
        liveSearchJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            _liveSearchState.value = _liveSearchState.value.copy(results = emptyList(), isSearching = false, error = null)
            return
        }
        liveSearchJob = viewModelScope.launch {
            _liveSearchState.value = _liveSearchState.value.copy(isSearching = true, error = null)
            val result = marketDataRepository.searchLiveInstruments(trimmed, segmentFilter = segment)
            _liveSearchState.value = _liveSearchState.value.copy(
                results = result.getOrDefault(emptyList()),
                isSearching = false,
                error = null
            )
        }
    }

    fun clearDialogLiveSearch() {
        liveSearchJob?.cancel()
        _liveSearchState.value = _liveSearchState.value.copy(results = emptyList(), isSearching = false, error = null)
    }

    /** Adds a live search result to the local universe and immediately adds it to the active watchlist. */
    fun addLiveSymbolToActiveWatchlist(result: AngelScripSearchResult) {
        if (_liveSearchState.value.addingToken != null) return
        viewModelScope.launch {
            val activeId = workspaceRepository.activeWatchlistId.value
            if (isLionStocksWatchlist(activeId) && !isCashEquityStock(
                    symbol = result.symbol,
                    displayName = result.displayName,
                    segment = result.segment,
                    type = result.instrumentType
                )
            ) {
                _workspaceMessages.emit("Lion Stocks supports NSE/BSE cash equities only")
                return@launch
            }
            _liveSearchState.value = _liveSearchState.value.copy(addingToken = result.symbolToken, error = null)
            val added = marketDataRepository.addLiveInstrument(result)
            _liveSearchState.value = _liveSearchState.value.copy(addingToken = null)
            added.onSuccess { inst ->
                workspaceRepository.addSymbolToWatchlist(activeId, inst.symbol)
                _workspaceMessages.emit("Added ${inst.symbol} to watchlist")
            }.onFailure { err ->
                _workspaceMessages.emit(err.message ?: "Could not add ${result.symbol}")
            }
        }
    }

    /** Adds any custom symbol to the universe and immediately adds it to the active watchlist. */
    fun addCustomSymbolToActiveWatchlist(symbol: String, segment: MarketSegment) {
        if (_liveSearchState.value.addingToken != null) return
        viewModelScope.launch {
            val activeId = workspaceRepository.activeWatchlistId.value
            val cleanUpper = symbol.trim().uppercase(java.util.Locale.US).replace(" ", "")
            if (isLionStocksWatchlist(activeId) && !isAllowedCustomCashEquityQuery(cleanUpper, segment)) {
                _workspaceMessages.emit("Lion Stocks supports NSE/BSE cash equities only")
                return@launch
            }
            _liveSearchState.value = _liveSearchState.value.copy(addingToken = "CUSTOM:$symbol", error = null)
            val added = marketDataRepository.addCustomInstrument(symbol, segment)
            _liveSearchState.value = _liveSearchState.value.copy(addingToken = null)
            added.onSuccess { inst ->
                workspaceRepository.addSymbolToWatchlist(activeId, inst.symbol)
                _workspaceMessages.emit("Added ${inst.symbol} (${inst.segment.label})")
            }.onFailure { err ->
                _workspaceMessages.emit(err.message ?: "Could not add $symbol")
            }
        }
    }

    private fun isLionStocksWatchlist(watchlistId: String): Boolean {
        if (watchlistId == WorkspaceLimits.LION_STOCKS_WATCHLIST_ID) return true
        val name = uiState.value.watchlists.firstOrNull { it.id == watchlistId }?.name
        return name.equals(WorkspaceLimits.LION_STOCKS_WATCHLIST_NAME, ignoreCase = true)
    }

    /** Adds a live search result to the universe and resolves its symbol for the Workspace builder. */
    fun addLiveInstrumentForWorkspace(result: AngelScripSearchResult, onAdded: (String) -> Unit) {
        if (_liveSearchState.value.addingToken != null) return
        viewModelScope.launch {
            _liveSearchState.value = _liveSearchState.value.copy(addingToken = result.symbolToken, error = null)
            val added = marketDataRepository.addLiveInstrument(result)
            _liveSearchState.value = _liveSearchState.value.copy(addingToken = null)
            added.onSuccess { inst ->
                onAdded(inst.symbol)
            }.onFailure { err ->
                _workspaceMessages.emit(err.message ?: "Could not add ${result.symbol}")
            }
        }
    }

    /** Adds a custom symbol to the universe and resolves its symbol for the Workspace builder. */
    fun addCustomInstrumentForWorkspace(symbol: String, segment: MarketSegment, onAdded: (String) -> Unit) {
        if (_liveSearchState.value.addingToken != null) return
        viewModelScope.launch {
            _liveSearchState.value = _liveSearchState.value.copy(addingToken = "CUSTOM:$symbol", error = null)
            val added = marketDataRepository.addCustomInstrument(symbol, segment)
            _liveSearchState.value = _liveSearchState.value.copy(addingToken = null)
            added.onSuccess { inst ->
                onAdded(inst.symbol)
            }.onFailure { err ->
                _workspaceMessages.emit(err.message ?: "Could not add $symbol")
            }
        }
    }

    fun addAndOpenLiveInstrument(
        result: AngelScripSearchResult,
        side: OrderSide? = null,
        openChart: Boolean = false
    ) {
        if (_liveSearchState.value.addingToken != null) return
        viewModelScope.launch {
            _liveSearchState.value = _liveSearchState.value.copy(addingToken = result.symbolToken, error = null)
            val added = marketDataRepository.addLiveInstrument(result)
            _liveSearchState.value = _liveSearchState.value.copy(addingToken = null)
            added.onSuccess { inst ->
                workspaceRepository.addSymbolToWatchlist(
                    watchlistId = workspaceRepository.activeWatchlistId.value,
                    symbol = inst.symbol
                )
                _directTradeEvents.emit(
                    DirectTradeEvent(
                        symbol = inst.symbol,
                        side = side,
                        openChart = openChart
                    )
                )
            }.onFailure { err ->
                _liveSearchState.value = _liveSearchState.value.copy(
                    error = err.message ?: "Could not add ${result.tradingSymbol}"
                )
            }
        }
    }

    /**
     * Writes the active watchlist to the document the user picked.
     *
     * CSV is the format other platforms read; JSON is the one that round-trips flag colours and
     * order back into PaperPulse.
     */
    fun exportActiveWatchlist(uri: Uri, format: WatchlistTransferFormat) {
        viewModelScope.launch {
            val watchlistId = workspaceRepository.activeWatchlistId.value
            watchlistTransferRepository.exportWatchlist(uri, watchlistId, format)
                .onSuccess { result ->
                    _workspaceMessages.emit(
                        "Exported ${result.symbolCount} symbols from \"${result.watchlistName}\" as ${result.format.label}"
                    )
                }
                .onFailure { err ->
                    _workspaceMessages.emit(err.message ?: "Could not export the watchlist")
                }
        }
    }

    /**
     * Imports the document the user picked, then publishes a report for the UI to show.
     *
     * The report is always shown, including when everything resolved: an import that lands 41 of
     * 60 names otherwise looks exactly like one that landed all 60.
     */
    fun importWatchlist(uri: Uri, mode: WatchlistImportMode) {
        if (_isImporting.value) return
        viewModelScope.launch {
            _isImporting.value = true
            val result = watchlistTransferRepository.importWatchlist(
                uri = uri,
                mode = mode,
                targetWatchlistId = workspaceRepository.activeWatchlistId.value
            )
            _isImporting.value = false
            result
                .onSuccess { outcome -> _importReport.value = outcome }
                .onFailure { err ->
                    _workspaceMessages.emit(err.message ?: "Could not read the chosen file")
                }
        }
    }

    /** Dismisses the import report dialog. */
    fun dismissImportReport() {
        _importReport.value = null
    }

    /** Switches the active watchlist displayed in the Watchlist screen (Phase 6.1). */
    fun selectWatchlist(watchlistId: String) {
        workspaceRepository.selectWatchlist(watchlistId)
    }

    /** Creates a new watchlist in Room, enforcing [WorkspacePolicy.maxWatchlists] (20). */
    fun createWatchlist(name: String) {
        viewModelScope.launch {
            val result = workspaceRepository.createWatchlist(name)
            result.onSuccess { wl ->
                _workspaceMessages.emit("Created watchlist \"${wl.name}\"")
            }.onFailure { err ->
                _workspaceMessages.emit(err.message ?: "Could not create watchlist")
            }
        }
    }

    /** Renames an existing watchlist in Room. */
    fun renameWatchlist(watchlistId: String, newName: String) {
        viewModelScope.launch {
            val result = workspaceRepository.renameWatchlist(watchlistId, newName)
            result.onSuccess {
                _workspaceMessages.emit("Renamed watchlist to \"$newName\"")
            }.onFailure { err ->
                _workspaceMessages.emit(err.message ?: "Could not rename watchlist")
            }
        }
    }

    /** Deletes a watchlist from Room unless it is the last remaining list. */
    fun deleteWatchlist(watchlistId: String) {
        viewModelScope.launch {
            val result = workspaceRepository.deleteWatchlist(watchlistId)
            result.onSuccess {
                _workspaceMessages.emit("Watchlist deleted")
            }.onFailure { err ->
                _workspaceMessages.emit(err.message ?: "Could not delete watchlist")
            }
        }
    }

    /** Adds or removes [symbol] in the currently active watchlist (enforces 250 symbols/list). */
    fun toggleSymbolInActiveWatchlist(symbol: String, shouldAdd: Boolean) {
        viewModelScope.launch {
            val activeId = workspaceRepository.activeWatchlistId.value
            if (shouldAdd && isLionStocksWatchlist(activeId)) {
                val inst = uiState.value.allUniverseInstruments.firstOrNull {
                    it.symbol.equals(symbol, ignoreCase = true)
                }
                if (inst != null && !isCashEquityStock(
                        symbol = inst.symbol,
                        displayName = inst.displayName,
                        segment = inst.segment,
                        type = inst.type
                    )
                ) {
                    _workspaceMessages.emit("Lion Stocks supports NSE/BSE cash equities only")
                    return@launch
                }
            }
            val result = if (shouldAdd) {
                workspaceRepository.addSymbolToWatchlist(activeId, symbol)
            } else {
                workspaceRepository.removeSymbolFromWatchlist(activeId, symbol)
            }
            result.onFailure { err ->
                _workspaceMessages.emit(err.message ?: "Could not update watchlist")
            }
        }
    }

    /** Persists a workspace snapshot in Room (Phase 6.2, up to 30 snapshots). */
    fun saveCurrentWorkspace(name: String, customSymbols: List<String>? = null) {
        viewModelScope.launch {
            val state = uiState.value
            val symbols = customSymbols
                ?.filter { it.isNotBlank() }
                ?.take(4)
                ?.ifEmpty { null }
                ?: state.instruments.take(4).map { it.symbol }
                    .ifEmpty { state.allUniverseInstruments.take(4).map { it.symbol } }
                    .ifEmpty { listOf("RELIANCE", "TCS", "HDFCBANK", "BTCUSDT") }
            val cells = symbols.mapIndexed { idx, sym ->
                ChartCellConfig(cellId = "cell_${idx + 1}", symbol = sym, timeframeName = "M5")
            }
            val layoutMode = when {
                cells.size <= 1 -> ChartLayoutMode.SINGLE
                cells.size == 2 -> ChartLayoutMode.SPLIT_2
                else -> ChartLayoutMode.GRID_2X2
            }
            val result = workspaceRepository.saveWorkspace(
                name = name,
                activeWatchlistId = state.activeWatchlistId,
                openChartSymbol = symbols.first(),
                selectedIndicatorPresetId = null,
                chartIntervals = cells.map { it.timeframeName },
                layoutMode = layoutMode,
                chartCells = cells
            )
            result.onSuccess { saved ->
                _workspaceMessages.emit("Saved workspace \"${saved.name}\"")
            }.onFailure { err ->
                _workspaceMessages.emit(err.message ?: "Could not save workspace")
            }
        }
    }

    /** Loads a saved workspace from Room, activating its watchlist and emitting a chart restore event. */
    fun loadWorkspace(workspaceId: String) {
        viewModelScope.launch {
            val result = workspaceRepository.loadWorkspace(workspaceId)
            result.onSuccess { loaded ->
                _workspaceMessages.emit("Loaded workspace \"${loaded.name}\"")
                _openWorkspaceChartEvents.emit(loaded)
            }.onFailure { err ->
                _workspaceMessages.emit(err.message ?: "Could not load workspace")
            }
        }
    }

    /** Deletes a saved workspace from Room. */
    fun deleteWorkspace(workspaceId: String) {
        viewModelScope.launch {
            workspaceRepository.deleteWorkspace(workspaceId)
            _workspaceMessages.emit("Workspace deleted")
        }
    }

    fun refreshGlobalMarkets() {
        viewModelScope.launch {
            marketIntelligenceRepository.refreshGlobalMarketsOnly()
            if (latestAllInstruments.isNotEmpty()) {
                marketIntelligenceRepository.mergeWatchlistInstruments(latestAllInstruments)
            }
        }
    }

    fun openFundamentals(symbol: String) {
        _selectedFundamentalSymbol.value = symbol
        loadFundamentalDetails(symbol, forceRefresh = false)
    }

    fun refreshFundamentalDetails() {
        val sym = _selectedFundamentalSymbol.value ?: return
        loadFundamentalDetails(sym, forceRefresh = true)
    }

    fun closeFundamentals() {
        _selectedFundamentalSymbol.value = null
    }

    private fun loadFundamentalDetails(symbol: String, forceRefresh: Boolean) {
        val snap = marketIntelligenceRepository.findSnapshotBySymbol(symbol) ?: return
        val key = snap.symbol.uppercase(Locale.US)
        if (!forceRefresh && _fundamentalDetailsMap.value.containsKey(key)) return
        viewModelScope.launch {
            _isLoadingFundamentalDetails.value = true
            try {
                val details = marketIntelligenceRepository.fetchFundamentalDetails(snap, forceRefresh = forceRefresh)
                _fundamentalDetailsMap.value = _fundamentalDetailsMap.value + (key to details)
            } finally {
                _isLoadingFundamentalDetails.value = false
            }
        }
    }

    fun reconnectFeed() {
        viewModelScope.launch {
            marketDataRepository.reconnectActiveFeed()
        }
    }

    fun switchToSimulatedFeed() {
        viewModelScope.launch {
            marketDataRepository.setActiveFeed(FeedType.SIMULATED)
        }
    }

    fun openOptionChainModal(underlying: String) {
        val clean = underlying.trim().uppercase(Locale.US)
        if (clean.isBlank()) return
        val cached = _optionChainModal.value.snapshot?.takeIf { it.underlying.equals(clean, ignoreCase = true) }
        _optionChainModal.value = _optionChainModal.value.copy(
            isVisible = true,
            underlying = clean,
            selectedExpiry = if (cached != null) cached.expiry else null,
            isLoading = cached == null,
            errorMessage = null,
            snapshot = cached
        )
        fetchOptionChainModal(clean, requestedExpiry = cached?.expiry)
    }

    fun dismissOptionChainModal() {
        _optionChainModal.value = _optionChainModal.value.copy(isVisible = false)
    }

    fun selectOptionChainModalExpiry(expiry: String) {
        val underlying = _optionChainModal.value.underlying.ifBlank { return }
        _optionChainModal.value = _optionChainModal.value.copy(selectedExpiry = expiry, isLoading = true, errorMessage = null)
        fetchOptionChainModal(underlying, requestedExpiry = expiry)
    }

    fun refreshOptionChainModal() {
        val cur = _optionChainModal.value
        val underlying = cur.underlying.ifBlank { return }
        _optionChainModal.value = cur.copy(isLoading = cur.snapshot == null, errorMessage = null)
        fetchOptionChainModal(underlying, requestedExpiry = cur.selectedExpiry)
    }

    fun selectOptionLegForAnalyticalChart(
        leg: OptionLegQuote,
        onOpenContractChart: (String) -> Unit
    ) {
        if (_optionChainModal.value.openingToken != null) return
        val fallbackUnderlying = _optionChainModal.value.underlying
        viewModelScope.launch {
            _optionChainModal.value = _optionChainModal.value.copy(openingToken = leg.symbolToken)
            val added = marketDataRepository.addOptionLegToWatchlist(leg)
            _optionChainModal.value = _optionChainModal.value.copy(openingToken = null, isVisible = false)
            added.onSuccess { inst ->
                onOpenContractChart(inst.symbol)
            }.onFailure {
                if (fallbackUnderlying.isNotBlank()) {
                    onOpenContractChart(fallbackUnderlying)
                }
            }
        }
    }

    private fun fetchOptionChainModal(underlying: String, requestedExpiry: String?) {
        optionChainModalJob?.cancel()
        optionChainModalJob = viewModelScope.launch {
            val result = marketDataRepository.fetchLiveOptionChain(
                underlying = underlying,
                expiry = requestedExpiry,
                strikeWindow = 10
            )
            result.onSuccess { snap ->
                _optionChainModal.value = _optionChainModal.value.copy(
                    underlying = underlying,
                    selectedExpiry = snap.expiry,
                    isLoading = false,
                    isSeededFallback = false,
                    errorMessage = null,
                    snapshot = snap
                )
            }.onFailure { err ->
                val seeded = SeededOptionChainGenerator.generateChain(
                    underlying = underlying,
                    requestedExpiry = requestedExpiry,
                    strikeCount = 24
                )
                _optionChainModal.value = _optionChainModal.value.copy(
                    underlying = underlying,
                    selectedExpiry = seeded.expiry,
                    isLoading = false,
                    isSeededFallback = true,
                    errorMessage = err.message,
                    snapshot = seeded
                )
            }
        }
    }

    private data class LiveSearchSnapshot(
        val results: List<AngelScripSearchResult> = emptyList(),
        val isSearching: Boolean = false,
        val error: String? = null,
        val addingToken: String? = null
    )

    private data class NewsAndAlertsBundle(
        val newsState: MarketNewsFeedState,
        val selectedSymbol: String?,
        val alerts: List<PriceAlert>
    )

    private data class MarketIntelBundle(
        val globalMarkets: List<GlobalMarketQuote>,
        val isRefreshing: Boolean,
        val stocks: List<StockMarketSnapshot>,
        val selectedFundamentalSymbol: String?,
        val fundamentalDetailsMap: Map<String, LiveFundamentalDetails>,
        val isLoadingFundamentalDetails: Boolean
    )

    private data class FeedHealthSnapshot(
        val activeFeed: FeedType,
        val liveStatus: LiveConnectionStatus,
        val statusMessage: String,
        val segmentStatuses: Map<MarketSegment, SegmentFeedStatus>,
        val riskControlsSuspended: Boolean,
        val suspendedBannerMessage: String,
        val hasAngelCreds: Boolean
    )

    private data class CoreMarketBundle(
        val instruments: List<Instrument>,
        val query: String,
        val segmentFilter: MarketSegment?,
        val typeFilter: InstrumentType?,
        val account: AccountState,
        val positions: List<Position>
    )

    private data class WorkspaceBundle(
        val watchlists: List<WatchlistSummary>,
        val activeWatchlistId: String,
        val activeItems: List<WatchlistItem>,
        val savedWorkspaces: List<SavedWorkspace>
    )
}
