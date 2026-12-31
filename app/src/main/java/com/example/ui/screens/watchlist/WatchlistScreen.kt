package com.example.ui.screens.watchlist

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.TableRows
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.alerts.PriceAlert
import com.example.data.feed.live.AngelScripSearchResult
import com.example.data.feed.live.SegmentBadgeMode
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.options.OptionChainEligibility
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.FeedHealthBadge
import com.example.ui.components.FeedLostWarningBanner
import com.example.ui.components.GlobalMarketsHeaderStrip
import com.example.ui.components.InstrumentTypeBadge
import com.example.ui.components.OptionChainModalSheet
import com.example.ui.components.PortfolioPulseHeader
import com.example.ui.components.PriceAlertsManagerDialog
import com.example.ui.components.PulsingPnlBadge
import com.example.ui.components.SegmentBadge
import com.example.ui.components.SetPriceAlertDialog
import com.example.ui.components.SparklineChart
import com.example.ui.components.TodayCommandBar
import com.example.ui.components.WatchlistNewsFeedSection
import com.example.ui.screens.market.FundamentalAnalysisDialog
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import com.example.domain.model.OrderSide
import com.example.domain.watchlist.WatchlistImportMode
import com.example.domain.watchlist.WatchlistTransferCodec
import com.example.domain.watchlist.WatchlistTransferFormat
import com.example.domain.workspace.WorkspaceLimits
import com.example.ui.screens.chart.IndicesSpotChartStrip
import java.math.BigDecimal
import java.util.Locale

@Composable
fun WatchlistScreen(
    onInstrumentClick: (String) -> Unit,
    onOpenOrderTicket: (String) -> Unit = onInstrumentClick,
    onQuickTrade: (String, OrderSide?) -> Unit = { sym, _ -> onOpenOrderTicket(sym) },
    onOpenFeedSettings: () -> Unit,
    onOpenOptionChain: (String) -> Unit = {},
    onOpenNews: () -> Unit = {},
    onOpenMarketPulse: (Int) -> Unit = {},
    onOpenStrategyCoaches: () -> Unit = {},
    onOpenChart: (String) -> Unit = {},
    onOpenMultiChart: (String?) -> Unit = {},
    onOpenGoCharting: (String) -> Unit = {},
    onOpenLipiStudio: (String) -> Unit = {},
    onOpenGlobalInstrument: (String) -> Unit = {},
    onOpenQuantDesk: () -> Unit = {},
    viewModel: WatchlistViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val commandBarState by viewModel.commandBarState.collectAsStateWithLifecycle()
    var alertTargetSymbol by remember { mutableStateOf<String?>(null) }
    var showAlertsManager by remember { mutableStateOf(false) }
    var showCreateWatchlistDialog by remember { mutableStateOf(false) }
    var renameWatchlistTarget by remember { mutableStateOf<com.example.domain.workspace.WatchlistSummary?>(null) }
    var showAddSymbolsDialog by remember { mutableStateOf(false) }
    var showWorkspacesDialog by remember { mutableStateOf(false) }
    var showImportModeDialog by remember { mutableStateOf(false) }
    val importReport by viewModel.importReport.collectAsStateWithLifecycle()

    // Held in a State rather than a delegated local: the picker callback runs long after this
    // composition, and a captured value would be the mode as it was when the launcher was built.
    val pendingImportMode = remember { mutableStateOf<WatchlistImportMode?>(null) }

    val activeWatchlistName = state.watchlists.firstOrNull { it.id == state.activeWatchlistId }?.name
        ?: WorkspaceLimits.DEFAULT_WATCHLIST_NAME

    // The system document picker writes wherever the user chooses, so no storage permission and no
    // hardcoded path is involved.
    val exportCsvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(WatchlistTransferFormat.CSV.mimeType)
    ) { uri ->
        uri?.let { viewModel.exportActiveWatchlist(it, WatchlistTransferFormat.CSV) }
    }
    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(WatchlistTransferFormat.JSON.mimeType)
    ) { uri ->
        uri?.let { viewModel.exportActiveWatchlist(it, WatchlistTransferFormat.JSON) }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val mode = pendingImportMode.value
        pendingImportMode.value = null
        if (uri != null && mode != null) {
            viewModel.importWatchlist(uri, mode)
        }
    }

    val alertTargetInstrument = remember(alertTargetSymbol, state.instruments) {
        alertTargetSymbol?.let { sym -> state.instruments.firstOrNull { it.symbol == sym } }
    }

    LaunchedEffect(Unit) {
        viewModel.openSymbolEvents.collect { symbol ->
            onInstrumentClick(symbol)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.directTradeEvents.collect { event ->
            if (event.openChart) {
                onOpenChart(event.symbol)
            } else {
                onQuickTrade(event.symbol, event.side)
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.openWorkspaceChartEvents.collect { loadedWorkspace ->
            if (loadedWorkspace.chartCells.size > 1) {
                onOpenMultiChart(loadedWorkspace.id)
            }
        }
    }

    WatchlistScreenContent(
        state = state,
        commandBarState = commandBarState,
        onSearchChange = viewModel::onSearchChange,
        onSegmentSelected = viewModel::onSegmentSelected,
        onTypeSelected = viewModel::onTypeSelected,
        onQuickLiveSearch = viewModel::onQuickLiveSearch,
        onAddAndOpenLiveInstrument = { res, side, openChart ->
            viewModel.addAndOpenLiveInstrument(res, side = side, openChart = openChart)
        },
        onInstrumentClick = onInstrumentClick,
        onOpenOrderTicket = onOpenOrderTicket,
        onQuickTrade = onQuickTrade,
        onOpenChart = onOpenChart,
        onSetPriceAlertClick = { alertTargetSymbol = it },
        onOpenAlertsManager = { showAlertsManager = true },
        onSelectNewsSymbol = viewModel::onSelectNewsSymbol,
        onRefreshWatchlistNews = { sym -> viewModel.refreshWatchlistNews(focusSymbol = sym, force = true) },
        onOpenFundamentals = viewModel::openFundamentals,
        onRefreshGlobalMarkets = viewModel::refreshGlobalMarkets,
        onReconnectFeed = viewModel::reconnectFeed,
        onSwitchToSimulatedFeed = viewModel::switchToSimulatedFeed,
        onOpenFeedSettings = onOpenFeedSettings,
        onOpenOptionChain = viewModel::openOptionChainModal,
        onOpenNews = onOpenNews,
        onOpenMarketPulse = onOpenMarketPulse,
        onOpenStrategyCoaches = onOpenStrategyCoaches,
        onSelectWatchlist = viewModel::selectWatchlist,
        onOpenCreateWatchlist = { showCreateWatchlistDialog = true },
        onOpenRenameWatchlist = { renameWatchlistTarget = it },
        onDeleteWatchlist = viewModel::deleteWatchlist,
        onOpenAddSymbols = { showAddSymbolsDialog = true },
        onRemoveFromActiveWatchlist = { sym -> viewModel.toggleSymbolInActiveWatchlist(sym, shouldAdd = false) },
        onOpenWorkspaces = { showWorkspacesDialog = true },
        onImportWatchlist = { showImportModeDialog = true },
        onExportWatchlist = { format ->
            val fileName = WatchlistTransferCodec.suggestedFileName(activeWatchlistName, format)
            when (format) {
                WatchlistTransferFormat.CSV -> exportCsvLauncher.launch(fileName)
                WatchlistTransferFormat.JSON -> exportJsonLauncher.launch(fileName)
            }
        },
        onOpenMultiChart = { onOpenMultiChart(null) },
        onOpenGoCharting = {
            val defaultSym = state.instruments.firstOrNull()?.symbol ?: "RELIANCE"
            onOpenGoCharting(defaultSym)
        },
        onOpenLipiStudio = {
            val defaultSym = state.instruments.firstOrNull()?.symbol ?: "RELIANCE"
            onOpenLipiStudio(defaultSym)
        },
        onOpenGlobalInstrument = onOpenGlobalInstrument,
        onOpenQuantDesk = onOpenQuantDesk
    )

    if (alertTargetInstrument != null) {
        val alertsForSymbol = state.priceAlerts.filter { it.symbol == alertTargetInstrument.symbol }
        SetPriceAlertDialog(
            instrument = alertTargetInstrument,
            existingAlerts = alertsForSymbol,
            hasNotificationPermission = viewModel.hasNotificationPermission(),
            onCreateAlert = { targetPrice, condition, note ->
                viewModel.createPriceAlert(alertTargetInstrument, targetPrice, condition, note)
            },
            onDeleteAlert = viewModel::deletePriceAlert,
            onRearmAlert = viewModel::rearmPriceAlert,
            onDismiss = { alertTargetSymbol = null }
        )
    }

    if (showAlertsManager) {
        PriceAlertsManagerDialog(
            alerts = state.priceAlerts,
            ltpBySymbol = state.ltpBySymbol,
            onRearmAlert = viewModel::rearmPriceAlert,
            onDeleteAlert = viewModel::deletePriceAlert,
            onClearTriggered = viewModel::clearTriggeredPriceAlerts,
            onOpenSymbol = onInstrumentClick,
            onDismiss = { showAlertsManager = false }
        )
    }

    state.selectedFundamentalStock?.let { stock ->
        FundamentalAnalysisDialog(
            stock = stock,
            liveDetails = state.selectedFundamentalDetails,
            isLoadingDetails = state.isLoadingFundamentalDetails,
            onRefreshDetails = viewModel::refreshFundamentalDetails,
            onOpenChart = {
                viewModel.closeFundamentals()
                onOpenChart(stock.symbol)
            },
            onTradeNow = {
                viewModel.closeFundamentals()
                onOpenOrderTicket(stock.symbol)
            },
            onDismiss = viewModel::closeFundamentals
        )
    }

    OptionChainModalSheet(
        state = state.optionChainModal,
        spotChartButtonLabel = "Analyze ${state.optionChainModal.underlying} 5m Chart",
        onSelectExpiry = viewModel::selectOptionChainModalExpiry,
        onRefresh = viewModel::refreshOptionChainModal,
        onSelectOptionContract = { leg ->
            viewModel.selectOptionLegForAnalyticalChart(
                leg = leg,
                onOpenContractChart = onOpenChart
            )
        },
        onAnalyzeSpotChart = {
            val underlying = state.optionChainModal.underlying
            viewModel.dismissOptionChainModal()
            if (underlying.isNotBlank()) {
                onOpenChart(underlying)
            }
        },
        onOpenFullOptionChain = onOpenOptionChain,
        onDismiss = viewModel::dismissOptionChainModal
    )

    if (showCreateWatchlistDialog) {
        CreateOrRenameWatchlistDialog(
            title = "New Watchlist (${state.watchlists.size}/${state.workspacePolicy.maxWatchlists})",
            confirmLabel = "Create",
            onConfirm = viewModel::createWatchlist,
            onDismiss = { showCreateWatchlistDialog = false }
        )
    }

    renameWatchlistTarget?.let { target ->
        CreateOrRenameWatchlistDialog(
            title = "Rename Watchlist",
            initialName = target.name,
            confirmLabel = "Rename",
            onConfirm = { newName -> viewModel.renameWatchlist(target.id, newName) },
            onDismiss = { renameWatchlistTarget = null }
        )
    }

    if (showImportModeDialog) {
        ImportWatchlistModeDialog(
            activeWatchlistName = activeWatchlistName,
            activeSymbolCount = state.activeWatchlistSymbols.size,
            maxSymbolsPerWatchlist = state.workspacePolicy.maxSymbolsPerWatchlist,
            canCreateNewList = state.workspacePolicy.canCreateWatchlist(state.watchlists.size),
            onPickMode = { mode ->
                showImportModeDialog = false
                pendingImportMode.value = mode
                // Several providers hand CSV files out as octet-stream, so the filter cannot be
                // narrowed to text/csv without hiding real watchlist files from the picker.
                importLauncher.launch(
                    arrayOf("text/*", "application/json", "application/octet-stream")
                )
            },
            onDismiss = { showImportModeDialog = false }
        )
    }

    importReport?.let { report ->
        WatchlistImportReportDialog(
            result = report,
            onDismiss = viewModel::dismissImportReport
        )
    }

    if (showAddSymbolsDialog) {
        val activeName = state.watchlists.firstOrNull { it.id == state.activeWatchlistId }?.name ?: "Watchlist"
        val isLionStocks = state.activeWatchlistId == WorkspaceLimits.LION_STOCKS_WATCHLIST_ID ||
            activeName.equals(WorkspaceLimits.LION_STOCKS_WATCHLIST_NAME, ignoreCase = true)
        AddSymbolsToWatchlistDialog(
            watchlistName = activeName,
            allInstruments = state.allUniverseInstruments,
            memberSymbols = state.activeWatchlistSymbols,
            maxSymbols = state.workspacePolicy.maxSymbolsPerWatchlist,
            onToggleSymbol = viewModel::toggleSymbolInActiveWatchlist,
            onDismiss = {
                viewModel.clearDialogLiveSearch()
                showAddSymbolsDialog = false
            },
            liveSearchResults = state.liveSearchResults,
            isLiveSearching = state.isLiveSearching,
            addingToken = state.addingToken,
            onRemoteSearch = viewModel::searchLiveInstrumentsForDialog,
            onAddLiveSymbol = viewModel::addLiveSymbolToActiveWatchlist,
            onAddCustomSymbol = viewModel::addCustomSymbolToActiveWatchlist,
            stocksOnly = isLionStocks
        )
    }

    if (showWorkspacesDialog) {
        val activeWlName = state.watchlists.firstOrNull { it.id == state.activeWatchlistId }?.name ?: "Workspace"
        val initialWorkspaceSymbols = remember(state.instruments, state.allUniverseInstruments) {
            state.instruments.take(4).map { it.symbol }
                .ifEmpty { state.allUniverseInstruments.take(4).map { it.symbol } }
        }
        SavedWorkspacesDialog(
            workspaces = state.savedWorkspaces,
            maxWorkspaces = state.workspacePolicy.maxSavedWorkspaces,
            defaultSaveName = "$activeWlName Desk",
            onSaveWorkspace = viewModel::saveCurrentWorkspace,
            onLoadWorkspace = { ws ->
                viewModel.loadWorkspace(ws.id)
                showWorkspacesDialog = false
            },
            onDeleteWorkspace = viewModel::deleteWorkspace,
            onDismiss = {
                viewModel.clearDialogLiveSearch()
                showWorkspacesDialog = false
            },
            allInstruments = state.allUniverseInstruments,
            initialWorkspaceSymbols = initialWorkspaceSymbols,
            liveSearchResults = state.liveSearchResults,
            isLiveSearching = state.isLiveSearching,
            addingToken = state.addingToken,
            onRemoteSearch = viewModel::searchLiveInstrumentsForDialog,
            onSelectLiveForWorkspace = viewModel::addLiveInstrumentForWorkspace,
            onAddCustomForWorkspace = viewModel::addCustomInstrumentForWorkspace,
            onSaveWorkspaceWithSymbols = { name, syms ->
                viewModel.saveCurrentWorkspace(name, customSymbols = syms)
            }
        )
    }
}

/**
 * Single vertical scroll unit for the entire Watchlist page: header, global markets strip,
 * search bar, horizontally scrollable filter chip rows, live search results, news, and
 * instrument rows all live inside ONE LazyColumn.
 */
@Composable
fun WatchlistScreenContent(
    state: WatchlistUiState,
    commandBarState: WatchlistViewModel.CommandBarState = WatchlistViewModel.CommandBarState(),
    onSearchChange: (String) -> Unit,
    onSegmentSelected: (MarketSegment?) -> Unit,
    onTypeSelected: (InstrumentType?) -> Unit,
    onQuickLiveSearch: (String, InstrumentType?) -> Unit,
    onAddAndOpenLiveInstrument: (AngelScripSearchResult, OrderSide?, Boolean) -> Unit,
    onInstrumentClick: (String) -> Unit,
    onOpenOrderTicket: (String) -> Unit = onInstrumentClick,
    onQuickTrade: (String, OrderSide?) -> Unit = { sym, _ -> onOpenOrderTicket(sym) },
    onOpenChart: (String) -> Unit = onInstrumentClick,
    onSetPriceAlertClick: (String) -> Unit,
    onOpenAlertsManager: () -> Unit,
    onSelectNewsSymbol: (String?) -> Unit,
    onRefreshWatchlistNews: (String?) -> Unit,
    onOpenFundamentals: (String) -> Unit,
    onRefreshGlobalMarkets: () -> Unit,
    onReconnectFeed: () -> Unit,
    onSwitchToSimulatedFeed: () -> Unit,
    onOpenFeedSettings: () -> Unit,
    onOpenOptionChain: (String) -> Unit,
    onOpenNews: () -> Unit,
    onOpenMarketPulse: (Int) -> Unit,
    onOpenStrategyCoaches: () -> Unit,
    onSelectWatchlist: (String) -> Unit = {},
    onOpenCreateWatchlist: () -> Unit = {},
    onOpenRenameWatchlist: (com.example.domain.workspace.WatchlistSummary) -> Unit = {},
    onDeleteWatchlist: (String) -> Unit = {},
    onOpenAddSymbols: () -> Unit = {},
    onRemoveFromActiveWatchlist: (String) -> Unit = {},
    onOpenWorkspaces: () -> Unit = {},
    onImportWatchlist: () -> Unit = {},
    onExportWatchlist: (WatchlistTransferFormat) -> Unit = {},
    onOpenMultiChart: () -> Unit = {},
    onOpenGoCharting: () -> Unit = {},
    onOpenLipiStudio: () -> Unit = {},
    onOpenGlobalInstrument: (String) -> Unit = {},
    onOpenQuantDesk: () -> Unit = {}
) {
    val tradingColors = LocalTradingColors.current
    val showLiveSection = state.isLiveSearching || state.liveSearchResults.isNotEmpty() || state.liveSearchError != null
    var compactTableMode by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0

    // Keep TextFieldValue strictly local so async 9-way combine emissions in WatchlistViewModel
    // never overwrite in-progress typing or reset the cursor to index 0 (right-to-left typing).
    val pendingQueries = remember { ArrayDeque<String>() }
    var localSearchField by remember {
        mutableStateOf(TextFieldValue(state.searchQuery, TextRange(state.searchQuery.length)))
    }
    var lastSentQuery by remember { mutableStateOf(state.searchQuery) }
    var searchFocused by remember { mutableStateOf(false) }

    LaunchedEffect(state.searchQuery) {
        val incoming = state.searchQuery
        if (incoming == lastSentQuery) {
            pendingQueries.clear()
            return@LaunchedEffect
        }
        val staleIdx = pendingQueries.indexOfLast { it == incoming }
        if (staleIdx >= 0) {
            repeat(staleIdx + 1) { pendingQueries.removeFirst() }
            return@LaunchedEffect
        }
        pendingQueries.clear()
        lastSentQuery = incoming
        localSearchField = TextFieldValue(
            text = incoming,
            selection = TextRange(incoming.length)
        )
    }

    val searchBarIndex = 1 +
        (if (state.globalMarkets.isNotEmpty()) 1 else 0) +
        (if (state.spotIndices.isNotEmpty()) 1 else 0) +
        1 + // watchlist_today_command_bar
        1 + // watchlist_portfolio_header
        (if (state.riskControlsSuspended) 1 else 0)

    LaunchedEffect(searchFocused, imeVisible) {
        if (searchFocused) {
            listState.animateScrollToItem(searchBarIndex)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .testTag("watchlist_lazy_column"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Phase 6.1 & 6.2 Watchlist Switcher + Workspaces + Multi-Chart bar at top of Watchlist screen
        item(key = "watchlist_switcher_header") {
            WatchlistSwitcherBar(
                watchlists = state.watchlists,
                activeWatchlistId = state.activeWatchlistId,
                activeSymbolCount = state.activeWatchlistSymbols.size,
                savedWorkspacesCount = state.savedWorkspaces.size,
                policy = state.workspacePolicy,
                onSelectWatchlist = onSelectWatchlist,
                onOpenCreateWatchlist = onOpenCreateWatchlist,
                onOpenRenameWatchlist = onOpenRenameWatchlist,
                onDeleteWatchlist = onDeleteWatchlist,
                onOpenAddSymbols = onOpenAddSymbols,
                onOpenWorkspaces = onOpenWorkspaces,
                onOpenMultiChart = onOpenMultiChart,
                onImportWatchlist = onImportWatchlist,
                onExportWatchlist = onExportWatchlist
            )
        }

        if (state.globalMarkets.isNotEmpty()) {
            item(key = "watchlist_global_markets") {
                GlobalMarketsHeaderStrip(
                    quotes = state.globalMarkets,
                    isRefreshing = state.isRefreshingGlobal,
                    onRefresh = onRefreshGlobalMarkets,
                    onOpenGlobalTab = { onOpenMarketPulse(3) },
                    onSelectGlobalInstrument = { quote -> onOpenGlobalInstrument(quote.symbol) }
                )
            }
        }

        if (state.spotIndices.isNotEmpty()) {
            item(key = "watchlist_indices_spot_strip") {
                IndicesSpotChartStrip(
                    spotInstruments = state.spotIndices,
                    selectedSymbol = "",
                    onSelectSpotSymbol = { sym -> onOpenChart(sym) }
                )
            }
        }

        item(key = "watchlist_today_command_bar") {
            TodayCommandBar(
                todayTotalPnlInr = commandBarState.todayTotalPnlInr,
                dailyLossUsedPercent = commandBarState.dailyLossUsedPercent,
                maxDailyLossPercent = commandBarState.maxDailyLossPercent,
                isGlobalLocked = commandBarState.isGlobalLocked,
                lockReason = commandBarState.lockReason,
                isAutoTradeEnabled = commandBarState.isAutoTradeEnabled,
                isFeedStalePaused = commandBarState.isFeedStalePaused,
                feedHealth = commandBarState.feedHealth,
                onReconnectFeed = onReconnectFeed
            )
        }

        item(key = "watchlist_portfolio_header") {
            PortfolioPulseHeader(
                account = state.accountState,
                unrealisedPnl = state.unrealisedPnl,
                cryptoUnrealisedPnl = state.cryptoUnrealisedPnl,
                feedState = state.feedState,
                istClockText = state.istClockText,
                onOpenFeedSettings = onOpenFeedSettings,
                onRefreshLive = onReconnectFeed,
                activeFeedType = state.activeFeedType,
                liveConnectionStatus = state.liveConnectionStatus,
                riskControlsSuspended = state.riskControlsSuspended
            )
        }

        if (state.riskControlsSuspended) {
            item(key = "watchlist_feed_lost_banner") {
                FeedLostWarningBanner(
                    headline = state.suspendedBannerMessage.ifBlank { "FEED LOST — risk controls suspended" },
                    detail = "Live stream unreachable for open position(s); risk triggers paused to avoid false fills. Other markets remain active. Tap Switch to Simulated to run offline.",
                    onReconnect = onReconnectFeed,
                    onSwitchToSimulated = onSwitchToSimulatedFeed
                )
            }
        }

        item(key = "watchlist_search_bar") {
            OutlinedTextField(
                value = localSearchField,
                onValueChange = { next ->
                    localSearchField = next
                    if (next.text != lastSentQuery) {
                        lastSentQuery = next.text
                        pendingQueries.addLast(next.text)
                        if (pendingQueries.size > 32) pendingQueries.removeFirst()
                        onSearchChange(next.text)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { searchFocused = it.isFocused }
                    .testTag("watchlist_search_input"),
                placeholder = {
                    Text(
                        if (state.hasAngelOneCredentials) {
                            "Search live NSE/BSE stocks, NIFTY/BANKNIFTY/SENSEX options..."
                        } else {
                            "Search NSE, BSE, Crypto, MCX symbols..."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Search Instruments"
                    )
                },
                trailingIcon = {
                    if (localSearchField.text.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                pendingQueries.clear()
                                lastSentQuery = ""
                                localSearchField = TextFieldValue("")
                                onSearchChange("")
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear search"
                            )
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = tradingColors.border
                )
            )
        }

        item(key = "watchlist_quick_launch_strip") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = onOpenGoCharting,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.CandlestickChart,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "GoCharting OSS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_gocharting")
                )
                AssistChip(
                    onClick = onOpenLipiStudio,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = null,
                            tint = tradingColors.amber,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "Lipi & Drawings",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.amber
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_lipi_studio")
                )
                AssistChip(
                    onClick = onOpenStrategyCoaches,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Psychology,
                            contentDescription = null,
                            tint = tradingColors.violet,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "AI Coaches",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.violet
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_ai_coaches")
                )
                AssistChip(
                    onClick = { onOpenMarketPulse(0) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Insights,
                            contentDescription = null,
                            tint = tradingColors.bullish,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "Movers & 52W",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.bullish
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_movers")
                )
                AssistChip(
                    onClick = { onOpenMarketPulse(1) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.GridOn,
                            contentDescription = null,
                            tint = tradingColors.amber,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "Heatmap",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.amber
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_heatmap")
                )
                AssistChip(
                    onClick = { onOpenMarketPulse(2) },
                    label = {
                        Text(
                            text = "Market Flow",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.violet
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_fii_dii")
                )
                AssistChip(
                    onClick = { onOpenMarketPulse(3) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = null,
                            tint = tradingColors.cryptoCyan,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "Global",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.cryptoCyan
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_global_markets")
                )
                AssistChip(
                    onClick = onOpenQuantDesk,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.AutoGraph,
                            contentDescription = null,
                            tint = tradingColors.bullish,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "Quant & Growthvista",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.bullish
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_quant_desk")
                )
                AssistChip(
                    onClick = { onOpenMarketPulse(4) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.FilterList,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "Screener & Fundamentals",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_screener")
                )
                AssistChip(
                    onClick = onOpenNews,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Newspaper,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (state.filteredWatchlistNews.isNotEmpty()) {
                                "Watchlist News (${state.filteredWatchlistNews.size})"
                            } else {
                                "Watchlist News"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_news_feed")
                )
                val activeAlertCount = state.priceAlerts.count { it.isActive }
                AssistChip(
                    onClick = onOpenAlertsManager,
                    leadingIcon = {
                        Icon(
                            imageVector = if (activeAlertCount > 0) {
                                Icons.Rounded.NotificationsActive
                            } else {
                                Icons.Rounded.NotificationsNone
                            },
                            contentDescription = null,
                            tint = if (activeAlertCount > 0) tradingColors.amber else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (activeAlertCount > 0) "Price Alerts ($activeAlertCount)" else "Price Alerts",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (activeAlertCount > 0) tradingColors.amber else MaterialTheme.colorScheme.primary
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_price_alerts")
                )
                AssistChip(
                    onClick = { onOpenOptionChain("NIFTY") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.GridOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "Live Option Chain (OI & Greeks)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_option_chain")
                )
                listOf("BANKNIFTY", "SENSEX", "NATURALGAS", "CRUDEOIL").forEach { ocSym ->
                    AssistChip(
                        onClick = { onOpenOptionChain(ocSym) },
                        label = { Text("$ocSym Chain", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("watchlist_chain_${ocSym.lowercase()}")
                    )
                }
            }
        }

        if (state.hasAngelOneCredentials) {
            item(key = "watchlist_angel_quick_strip") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = tradingColors.bullish,
                        modifier = Modifier.size(16.dp)
                    )
                    listOf(
                        "NATURALGAS" to ("NATURALGAS" to null),
                        "NATGASMINI" to ("NATGASMINI" to null),
                        "CRUDEOIL" to ("CRUDEOIL" to null),
                        "GOLD" to ("GOLD" to null),
                        "SILVER" to ("SILVER" to null),
                        "COPPER" to ("COPPER" to null),
                        "NIFTY Opt" to ("NIFTY" to InstrumentType.OPTIONS),
                        "BANKNIFTY Opt" to ("BANKNIFTY" to InstrumentType.OPTIONS),
                        "SENSEX Opt" to ("SENSEX" to InstrumentType.OPTIONS),
                        "INFY" to ("INFY" to InstrumentType.STOCK),
                        "SBIN" to ("SBIN" to InstrumentType.STOCK)
                    ).forEach { (label, pair) ->
                        AssistChip(
                            onClick = { onQuickLiveSearch(pair.first, pair.second) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("quick_live_${label.lowercase().replace(" ", "_")}")
                        )
                    }
                }
            }
        }

        item(key = "watchlist_segment_chips") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("watchlist_segment_chip_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.selectedSegment == null,
                    onClick = { onSegmentSelected(null) },
                    label = { Text("All Markets") },
                    modifier = Modifier.testTag("filter_segment_all"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    )
                )
                MarketSegment.entries.forEach { segment ->
                    FilterChip(
                        selected = state.selectedSegment == segment,
                        onClick = { onSegmentSelected(segment) },
                        label = { Text(segment.label) },
                        modifier = Modifier.testTag("filter_segment_${segment.name.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }
        }

        item(key = "watchlist_type_chips") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("watchlist_type_chip_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.selectedType == null,
                    onClick = { onTypeSelected(null) },
                    label = { Text("All Types") },
                    modifier = Modifier.testTag("filter_type_all")
                )
                InstrumentType.entries.forEach { type ->
                    FilterChip(
                        selected = state.selectedType == type,
                        onClick = { onTypeSelected(type) },
                        label = { Text(type.fullLabel) },
                        modifier = Modifier.testTag("filter_type_${type.name.lowercase()}")
                    )
                }
            }
        }

        if (state.instruments.isEmpty() && !showLiveSection) {
            item(key = "watchlist_empty_state") {
                EmptyStatePanel(
                    icon = Icons.AutoMirrored.Rounded.TrendingUp,
                    title = "No matching instruments",
                    subtitle = if (state.hasAngelOneCredentials) {
                        "Type at least 2 characters (e.g. NIFTY, BANKNIFTY, INFY, SENSEX) to search live Angel One stocks & index options."
                    } else {
                        "Try clearing your market or type filters to browse NSE, BSE, Crypto, and MCX."
                    }
                )
            }
        } else {
            if (showLiveSection) {
                item(key = "live_search_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ANGEL ONE LIVE SEARCH (TAP TO ADD & TRADE)",
                            style = MaterialTheme.typography.labelSmall,
                            color = tradingColors.bullish,
                            fontWeight = FontWeight.Bold
                        )
                        if (state.isLiveSearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp
                            )
                        }
                    }
                }

                state.liveSearchError?.let { err ->
                    item(key = "live_search_error") {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }

                items(state.liveSearchResults, key = { "live_${it.exchange}_${it.symbolToken}" }) { result ->
                    LiveSearchResultCard(
                        result = result,
                        isAdding = state.addingToken == result.symbolToken,
                        onBuyNow = { onAddAndOpenLiveInstrument(result, OrderSide.BUY, false) },
                        onSellNow = { onAddAndOpenLiveInstrument(result, OrderSide.SELL, false) },
                        onOpenChart = { onAddAndOpenLiveInstrument(result, null, true) }
                    )
                }
            }

            if (!showLiveSection && state.watchlistNewsSymbols.isNotEmpty()) {
                item(key = "watchlist_grounded_news_section") {
                    WatchlistNewsFeedSection(
                        feedState = state.watchlistNewsState,
                        watchlistSymbols = state.watchlistNewsSymbols,
                        selectedNewsSymbol = state.selectedNewsSymbol,
                        articles = state.filteredWatchlistNews,
                        onSelectNewsSymbol = onSelectNewsSymbol,
                        onRefreshGrounded = onRefreshWatchlistNews,
                        onOpenSymbol = onInstrumentClick,
                        onOpenFullFeed = onOpenNews
                    )
                }
            }

            if (state.instruments.isNotEmpty()) {
                item(key = "watchlist_saved_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (showLiveSection) "MY WATCHLIST (${state.instruments.size})" else "WATCHLIST (${state.instruments.size})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { compactTableMode = false },
                                modifier = Modifier.testTag("watchlist_view_cards_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ViewAgenda,
                                    contentDescription = "Card view",
                                    tint = if (!compactTableMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { compactTableMode = true },
                                modifier = Modifier.testTag("watchlist_view_table_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.TableRows,
                                    contentDescription = "Compact table view",
                                    tint = if (compactTableMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (compactTableMode && state.instruments.isNotEmpty()) {
                item(key = "watchlist_table_column_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("SYMBOL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.3f))
                        Text("LTP", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.9f))
                        Text("CHG%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.9f))
                        Text("ACT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(88.dp))
                    }
                }
            }

            items(state.instruments, key = { it.symbol }) { instrument ->
                val badge = state.segmentStatuses[instrument.segment]?.badge ?: SegmentBadgeMode.SIMULATED
                val activeAlerts = state.activeAlertsBySymbol[instrument.symbol].orEmpty()
                val hasFundamentals = instrument.symbol.uppercase(Locale.US) in state.fundamentalSymbols
                val optionChainUnderlying = remember(instrument.symbol, instrument.segment, instrument.type) {
                    OptionChainEligibility.resolveUnderlying(instrument)
                }
                val isSearching = state.searchQuery.isNotBlank()
                if (compactTableMode) {
                    WatchlistCompactTableRow(
                        instrument = instrument,
                        onOpenTicket = { onOpenOrderTicket(instrument.symbol) },
                        onQuickBuy = { onQuickTrade(instrument.symbol, OrderSide.BUY) },
                        onQuickSell = { onQuickTrade(instrument.symbol, OrderSide.SELL) }
                    )
                } else {
                    InstrumentRowCard(
                        instrument = instrument,
                        feedBadge = badge,
                        activeAlerts = activeAlerts,
                        canShowFundamentals = hasFundamentals,
                        optionChainUnderlying = optionChainUnderlying,
                        onClick = {
                            if (isSearching) {
                                onQuickTrade(instrument.symbol, OrderSide.BUY)
                            } else {
                                onOpenOrderTicket(instrument.symbol)
                            }
                        },
                        onQuickBuy = { onQuickTrade(instrument.symbol, OrderSide.BUY) },
                        onQuickSell = { onQuickTrade(instrument.symbol, OrderSide.SELL) },
                        onOpenChart = { onOpenChart(instrument.symbol) },
                        onOpenOrderTicket = { onOpenOrderTicket(instrument.symbol) },
                        onSetPriceAlert = { onSetPriceAlertClick(instrument.symbol) },
                        onFilterNewsForSymbol = { onSelectNewsSymbol(instrument.symbol) },
                        onOpenFundamentals = { onOpenFundamentals(instrument.symbol) },
                        onOpenOptionChain = { optionChainUnderlying?.let(onOpenOptionChain) },
                        onRemoveFromWatchlist = { onRemoveFromActiveWatchlist(instrument.symbol) }
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchlistCompactTableRow(
    instrument: Instrument,
    onOpenTicket: () -> Unit,
    onQuickBuy: () -> Unit,
    onQuickSell: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val isPositive = instrument.changePercent >= BigDecimal.ZERO
    val pctText = "${if (isPositive) "+" else ""}${String.format(Locale.US, "%.2f", instrument.changePercent.toDouble())}%"
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenTicket)
            .testTag("watchlist_table_row_${instrument.symbol}"),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1.3f)) {
                Text(
                    text = instrument.symbol,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = instrument.segment.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = RiskMath.formatPrice(instrument.ltp, instrument.segment),
                style = MonoPriceSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.weight(0.9f)
            )
            Box(modifier = Modifier.weight(0.9f)) {
                PulsingPnlBadge(
                    text = pctText,
                    numericValue = instrument.changePercent.toDouble(),
                    ltpKey = instrument.ltp.toPlainString(),
                    tickDirectionHint = instrument.lastTickDirection,
                    isPositive = isPositive,
                    style = MonoPriceSmall
                )
            }
            Row(
                modifier = Modifier.width(88.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = tradingColors.bullishContainer,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onQuickBuy)
                        .testTag("watchlist_table_buy_${instrument.symbol}")
                ) {
                    Text(
                        text = "B",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tradingColors.bullish,
                        modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = tradingColors.bearishContainer,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onQuickSell)
                        .testTag("watchlist_table_sell_${instrument.symbol}")
                ) {
                    Text(
                        text = "S",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tradingColors.bearish,
                        modifier = Modifier.padding(vertical = 14.dp, horizontal = 4.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveSearchResultCard(
    result: AngelScripSearchResult,
    isAdding: Boolean,
    onBuyNow: () -> Unit,
    onSellNow: () -> Unit,
    onOpenChart: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("live_search_card_${result.symbolToken}")
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = !isAdding, onClick = onBuyNow),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, tradingColors.bullish.copy(alpha = 0.35f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SegmentBadge(segment = result.segment)
                        InstrumentTypeBadge(type = result.instrumentType)
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = tradingColors.bullishContainer
                        ) {
                            Text(
                                text = result.exchange,
                                style = MaterialTheme.typography.labelSmall,
                                color = tradingColors.bullish,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (result.lotSize > 1) {
                            Text(
                                text = "LOT ${result.lotSize}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = result.tradingSymbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOfNotNull(
                            result.expiryLabel?.let { "Exp $it" },
                            result.strikePrice?.let { "Strike ${it.stripTrailingZeros().toPlainString()}" },
                            result.optionType?.name
                        ).joinToString(" • ").ifBlank { "Tap BUY or SELL to trade immediately" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (isAdding) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                }
            }

            // Direct 1-tap BUY / SELL / Chart actions right on the search result!
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = onBuyNow,
                    enabled = !isAdding,
                    shape = RoundedCornerShape(8.dp),
                    color = tradingColors.bullish,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("live_search_buy_${result.symbolToken}")
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "BUY",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Surface(
                    onClick = onSellNow,
                    enabled = !isAdding,
                    shape = RoundedCornerShape(8.dp),
                    color = tradingColors.bearish,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("live_search_sell_${result.symbolToken}")
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "SELL",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Surface(
                    onClick = onOpenChart,
                    enabled = !isAdding,
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.testTag("live_search_chart_${result.symbolToken}")
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Chart",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InstrumentRowCard(
    instrument: Instrument,
    feedBadge: SegmentBadgeMode,
    activeAlerts: List<PriceAlert>,
    canShowFundamentals: Boolean,
    optionChainUnderlying: String?,
    onClick: () -> Unit,
    onQuickBuy: () -> Unit = onClick,
    onQuickSell: () -> Unit = onClick,
    onOpenChart: () -> Unit = onClick,
    onOpenOrderTicket: () -> Unit = onClick,
    onSetPriceAlert: () -> Unit,
    onFilterNewsForSymbol: () -> Unit,
    onOpenFundamentals: () -> Unit,
    onOpenOptionChain: () -> Unit,
    onRemoveFromWatchlist: () -> Unit = {}
) {
    val tradingColors = LocalTradingColors.current
    val isPositive = instrument.changePercent >= BigDecimal.ZERO
    val pctColor = if (isPositive) tradingColors.bullish else tradingColors.bearish
    var showContextMenu by remember { mutableStateOf(false) }

    val tickFlashColor by animateColorAsState(
        targetValue = when (instrument.lastTickDirection) {
            1 -> tradingColors.bullish.copy(alpha = 0.14f)
            -1 -> tradingColors.bearish.copy(alpha = 0.14f)
            else -> Color.Transparent
        },
        animationSpec = tween(durationMillis = 300),
        label = "tickFlash"
    )

    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("instrument_card_${instrument.symbol}")
                .clip(RoundedCornerShape(14.dp))
                .pointerInput(instrument.symbol) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                                event.changes.forEach { it.consume() }
                                showContextMenu = true
                            }
                        }
                    }
                }
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = { showContextMenu = true }
                ),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(
                1.dp,
                if (activeAlerts.isNotEmpty()) tradingColors.amber.copy(alpha = 0.55f) else tradingColors.border
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1.25f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SegmentBadge(segment = instrument.segment)
                        InstrumentTypeBadge(type = instrument.type)
                        FeedHealthBadge(badge = feedBadge)
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = "LOT ${instrument.lotSize}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                        if (optionChainUnderlying != null) {
                            Surface(
                                onClick = onOpenOptionChain,
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                modifier = Modifier.testTag("instrument_oc_shortcut_${instrument.symbol}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.GridOn,
                                        contentDescription = "Open Option Chain for $optionChainUnderlying",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = "OC",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = instrument.symbol,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (activeAlerts.isNotEmpty()) {
                            val firstAlert = activeAlerts.first()
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = tradingColors.amberContainer,
                                modifier = Modifier
                                    .clickable(onClick = onSetPriceAlert)
                                    .testTag("instrument_alert_pill_${instrument.symbol}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.NotificationsActive,
                                        contentDescription = "Active price alert",
                                        tint = tradingColors.amber,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = if (activeAlerts.size == 1) {
                                            "${firstAlert.condition.symbolText}${RiskMath.formatPrice(firstAlert.targetPrice, instrument.segment)}"
                                        } else {
                                            "${activeAlerts.size} Alerts"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tradingColors.amber,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = instrument.displayName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                SparklineChart(
                    points = instrument.sparkline,
                    isPositive = isPositive,
                    modifier = Modifier
                        .width(64.dp)
                        .height(34.dp)
                        .padding(horizontal = 4.dp)
                )

                Column(
                    modifier = Modifier.weight(0.95f),
                    horizontalAlignment = Alignment.End
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(tickFlashColor)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = RiskMath.formatPrice(instrument.ltp, instrument.segment),
                            style = MonoPriceMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val sign = if (isPositive) "+" else ""
                    com.example.ui.components.PulsingPnlBadge(
                        text = "$sign${instrument.changePercent}%",
                        numericValue = instrument.changePercent.toDouble(),
                        ltpKey = instrument.ltp,
                        isPositive = isPositive,
                        tickDirectionHint = instrument.lastTickDirection,
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.SemiBold,
                        horizontalPadding = 6.dp,
                        verticalPadding = 2.dp,
                        modifier = Modifier.testTag("watchlist_pnl_badge_${instrument.symbol}")
                    )
                    Spacer(Modifier.height(6.dp))
                    // 1-Tap Direct Quick Trade & Chart actions right on each row
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = onQuickBuy,
                            shape = RoundedCornerShape(6.dp),
                            color = tradingColors.bullish,
                            modifier = Modifier.testTag("instrument_quick_buy_${instrument.symbol}")
                        ) {
                            Text(
                                text = "B",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            onClick = onQuickSell,
                            shape = RoundedCornerShape(6.dp),
                            color = tradingColors.bearish,
                            modifier = Modifier.testTag("instrument_quick_sell_${instrument.symbol}")
                        ) {
                            Text(
                                text = "S",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            onClick = onOpenChart,
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.testTag("instrument_quick_chart_${instrument.symbol}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CandlestickChart,
                                contentDescription = "Open chart for ${instrument.symbol}",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                                    .size(14.dp)
                            )
                        }
                    }
                }
            }
        }

        DropdownMenu(
            expanded = showContextMenu,
            onDismissRequest = { showContextMenu = false },
            modifier = Modifier.testTag("instrument_context_menu_${instrument.symbol}")
        ) {
            DropdownMenuItem(
                text = {
                    Text(
                        text = if (activeAlerts.isNotEmpty()) {
                            "Set / Manage Price Alerts (${activeAlerts.size})"
                        } else {
                            "Set Price Alert..."
                        },
                        fontWeight = FontWeight.SemiBold
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = tradingColors.amber
                    )
                },
                onClick = {
                    showContextMenu = false
                    onSetPriceAlert()
                },
                modifier = Modifier.testTag("context_menu_set_alert_${instrument.symbol}")
            )
            DropdownMenuItem(
                text = { Text("5m Analytical Chart") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.TrendingUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                onClick = {
                    showContextMenu = false
                    onClick()
                },
                modifier = Modifier.testTag("context_menu_chart_${instrument.symbol}")
            )
            DropdownMenuItem(
                text = { Text("Order Ticket / Trade") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = tradingColors.bullish
                    )
                },
                onClick = {
                    showContextMenu = false
                    onOpenOrderTicket()
                },
                modifier = Modifier.testTag("context_menu_trade_${instrument.symbol}")
            )
            if (optionChainUnderlying != null) {
                DropdownMenuItem(
                    text = { Text("Option Chain ($optionChainUnderlying)", fontWeight = FontWeight.SemiBold) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.GridOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    onClick = {
                        showContextMenu = false
                        onOpenOptionChain()
                    },
                    modifier = Modifier.testTag("context_menu_option_chain_${instrument.symbol}")
                )
            }
            if (canShowFundamentals) {
                DropdownMenuItem(
                    text = { Text("Fundamental Analysis & Quarters", fontWeight = FontWeight.Medium) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Insights,
                            contentDescription = null,
                            tint = tradingColors.violet
                        )
                    },
                    onClick = {
                        showContextMenu = false
                        onOpenFundamentals()
                    },
                    modifier = Modifier.testTag("context_menu_fundamentals_${instrument.symbol}")
                )
            }
            DropdownMenuItem(
                text = { Text("Filter Watchlist News") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Newspaper,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                onClick = {
                    showContextMenu = false
                    onFilterNewsForSymbol()
                },
                modifier = Modifier.testTag("context_menu_news_${instrument.symbol}")
            )
            DropdownMenuItem(
                text = { Text("Remove from Watchlist", color = tradingColors.bearish) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = tradingColors.bearish
                    )
                },
                onClick = {
                    showContextMenu = false
                    onRemoveFromWatchlist()
                },
                modifier = Modifier.testTag("context_menu_remove_wl_${instrument.symbol}")
            )
        }
    }
}
