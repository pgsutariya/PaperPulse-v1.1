package com.example.ui.screens.optionchain

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.theme.LocalTradingColors

/**
 * Phase 5 Options & Strategy Hub screen containing four tabs:
 * 1. **Chain** (5.1): Configurable 32 / 64 / 128 strike ladder with OI, Vol, LTP, IV, and PCR.
 * 2. **Strategy Builder** (5.2): Multi-leg builder, expiry payoff line chart, and per-leg Send to Order Ticket.
 * 3. **Straddle & PCR** (5.3): ATM straddle premium and Put-Call Ratio intraday line charts per expiry.
 * 4. **Backtest** (5.4): Historical expiry payoff preview stub.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionChainScreen(
    onBack: () -> Unit,
    onOpenInstrumentDetail: (String) -> Unit,
    onSendLegToOrderTicket: (InstrumentDetailRoute) -> Unit = { route -> onOpenInstrumentDetail(route.symbol) },
    onOpenDualScalpChart: (String) -> Unit = {},
    onOpenFeedSettings: () -> Unit = {},
    viewModel: OptionChainViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val tradingColors = LocalTradingColors.current
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showCustomInput by remember { mutableStateOf(false) }
    var customSymbolText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        viewModel.openTradeEvents.collect { symbol ->
            onOpenInstrumentDetail(symbol)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.sendLegOrderTicketEvents.collect { route ->
            onSendLegToOrderTicket(route)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    // Center strike ladder near ATM when switching underlying, expiry, or strike count
    val snap = state.snapshot
    LaunchedEffect(snap?.underlying, snap?.expiry, state.strikeCount) {
        if (snap != null) {
            val atmIdx = snap.rows.indexOfFirst { it.isAtm }
            if (atmIdx >= 0) {
                listState.scrollToItem((atmIdx - 3).coerceAtLeast(0))
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Options & Strategy",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        val badgeColor = when {
                            state.isSeededFallback -> tradingColors.amber
                            state.isLiveAutoRefresh -> tradingColors.bullish
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val badgeLabel = when {
                            state.isSeededFallback -> "SEEDED"
                            state.isLiveAutoRefresh -> "LIVE"
                            else -> "PAUSED"
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = badgeColor.copy(alpha = 0.14f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(badgeColor)
                                )
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeColor,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("option_chain_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { onOpenDualScalpChart(state.selectedUnderlying) },
                        modifier = Modifier.testTag("option_chain_dual_scalp_btn")
                    ) {
                        Icon(Icons.Rounded.Splitscreen, contentDescription = "Open Dual Spot + Option Scalp")
                    }
                    IconButton(
                        onClick = { showCustomInput = !showCustomInput },
                        modifier = Modifier.testTag("option_chain_custom_search")
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "Search F&O Underlying")
                    }
                    IconButton(
                        onClick = viewModel::toggleAutoRefresh,
                        modifier = Modifier.testTag("option_chain_toggle_live")
                    ) {
                        Icon(
                            imageVector = if (state.isLiveAutoRefresh) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (state.isLiveAutoRefresh) "Pause live updates" else "Resume live updates"
                        )
                    }
                    IconButton(
                        onClick = { viewModel.manualRefresh(forceMasterReload = false) },
                        modifier = Modifier.testTag("option_chain_refresh")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Option Chain")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
        ) {
            if (showCustomInput) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customSymbolText,
                        onValueChange = { customSymbolText = it.uppercase() },
                        placeholder = { Text("Enter underlying (e.g. TATAMOTORS, BANKEX, NATURALGAS)") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("option_chain_custom_input")
                    )
                    Button(
                        onClick = {
                            if (customSymbolText.isNotBlank()) {
                                viewModel.selectUnderlying(customSymbolText)
                                showCustomInput = false
                            }
                        },
                        modifier = Modifier.testTag("option_chain_custom_go")
                    ) {
                        Text("Load")
                    }
                }
            }

            // Shared Underlying Selector Chips (Index + MCX + Major F&O Stocks)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OptionChainViewModel.PRESET_UNDERLYINGS.forEach { sym ->
                    FilterChip(
                        selected = state.selectedUnderlying == sym,
                        onClick = { viewModel.selectUnderlying(sym) },
                        label = {
                            Text(
                                text = sym,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (state.selectedUnderlying == sym) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        modifier = Modifier.testTag("oc_underlying_${sym.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }

            // Phase 5 Hub Tabs: Chain | Strategy Builder | Straddle & PCR | Backtest
            PrimaryScrollableTabRow(
                selectedTabIndex = state.activeTab.ordinal,
                edgePadding = 12.dp,
                containerColor = MaterialTheme.colorScheme.background
            ) {
                OptionsHubTab.entries.forEach { tab ->
                    val label = when {
                        tab == OptionsHubTab.BUILDER && state.strategyLegs.isNotEmpty() ->
                            "${tab.label} (${state.strategyLegs.size})"
                        tab == OptionsHubTab.BASKET && state.basketLegs.isNotEmpty() ->
                            "${tab.label} (${state.basketLegs.size})"
                        else -> tab.label
                    }
                    Tab(
                        selected = state.activeTab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        text = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (state.activeTab == tab) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        modifier = Modifier.testTag("oc_tab_${tab.name.lowercase()}")
                    )
                }
            }

            when (state.activeTab) {
                OptionsHubTab.CHAIN -> OptionChainLadderTab(
                    state = state,
                    listState = listState,
                    onSelectExpiry = viewModel::selectExpiry,
                    onSelectStrikeCount = viewModel::selectStrikeCount,
                    onSetViewMode = viewModel::setViewMode,
                    onManualRefresh = viewModel::manualRefresh,
                    onOpenFeedSettings = onOpenFeedSettings,
                    onTapLeg = viewModel::openLegForPaperTrade,
                    onAddLegToBuilder = viewModel::addLegFromChain,
                    modifier = Modifier.weight(1f)
                )

                OptionsHubTab.BUILDER -> OptionStrategyBuilderTab(
                    state = state,
                    onAddCustomLeg = viewModel::addCustomLeg,
                    onRemoveLeg = viewModel::removeStrategyLeg,
                    onClearLegs = viewModel::clearStrategyLegs,
                    onApplyPreset = viewModel::applyStrategyPreset,
                    onSendLegToOrderTicket = viewModel::sendLegToOrderTicket,
                    onSelectBook = viewModel::selectStrategyBook,
                    onExecuteAllLegs = viewModel::executeAllStrategyLegs,
                    modifier = Modifier.weight(1f)
                )

                OptionsHubTab.ANALYTICS -> OptionAdvancedAnalyticsTab(
                    state = state,
                    modifier = Modifier.weight(1f)
                )

                OptionsHubTab.BASKET -> OptionBasketOrderTab(
                    state = state,
                    onImportFromStrategyBuilder = viewModel::importStrategyLegsToBasket,
                    onRemoveBasketLeg = viewModel::removeBasketLeg,
                    onClearBasket = viewModel::clearBasket,
                    onConfirmSubmitBasket = viewModel::confirmAndSubmitBasket,
                    modifier = Modifier.weight(1f)
                )

                OptionsHubTab.SCALPER_PRO -> OptionScalperProTab(
                    state = state,
                    onUpdateGuardrails = viewModel::updateScalperGuardrails,
                    onUpdateDailyGuardrails = viewModel::updateDailyGuardrailConfig,
                    onGrantDailyOverride15m = viewModel::grantDailyGuardrailOverride15m,
                    onClearDailyOverride = viewModel::clearDailyGuardrailOverride,
                    onConfirmScalpOrder = viewModel::confirmAndPlaceScalpOrder,
                    modifier = Modifier.weight(1f)
                )

                OptionsHubTab.STRADDLE_PCR -> StraddleAndPcrTab(
                    state = state,
                    onSelectExpiry = viewModel::selectExpiry,
                    onOpenFeedSettings = onOpenFeedSettings,
                    onSnapshotNow = viewModel::recordSnapshotNow,
                    onClearSession = viewModel::clearRecordedSession,
                    modifier = Modifier.weight(1f)
                )

                OptionsHubTab.EXPIRED_BACKTEST -> ExpiredBacktestStubTab(
                    state = state,
                    onSelectHistoricalExpiry = viewModel::selectHistoricalExpiry,
                    onSelectBacktestPreset = viewModel::selectBacktestPreset,
                    onUpdateBacktestConfig = viewModel::updateBacktestConfig,
                    modifier = Modifier.weight(1f)
                )

                OptionsHubTab.QUANT_LAB -> OptionQuantLabTab(
                    state = state,
                    onOpenLegDetail = onOpenInstrumentDetail,
                    onLoadLegsIntoBuilder = viewModel::loadLegsIntoBuilder,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
