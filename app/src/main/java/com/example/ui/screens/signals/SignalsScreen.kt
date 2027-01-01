package com.example.ui.screens.signals

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material.icons.rounded.TableRows
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.ai.AiConnectionStatus
import com.example.data.signal.SignalUiItem
import com.example.domain.analysis.RiskRewardLadder
import com.example.domain.analysis.BreadthConfluenceBadge
import com.example.domain.analysis.VrpSignalBadge
import com.example.domain.engine.MarketClock
import com.example.domain.engine.RiskMath
import com.example.domain.signal.AiSignalSecondOpinion
import com.example.domain.signal.AiUiState
import com.example.domain.signal.InstrumentSignalPerformance
import com.example.domain.signal.MtfConfluenceResult
import com.example.domain.signal.SignalAccuracyStats
import com.example.domain.signal.SignalAssetCategory
import com.example.domain.signal.SignalConfidence
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalOutcome
import com.example.domain.signal.SignalRecord
import com.example.domain.signal.SignalStopManager
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.TradeSignal
import com.example.ui.components.AiSecondOpinionCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SegmentBadge
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.theme.LocalTradingColors
import com.example.ui.components.GeminiMorningTradePlanCard
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import com.example.ui.screens.signals.zonex.ZonexSignalsTab
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignalsScreen(
    onCreateOrderFromSignal: (InstrumentDetailRoute) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit = { _, _ -> },
    onOpenOptionChain: (underlying: String, initialTab: Int) -> Unit = { _, _ -> },
    onOpenDualScalp: (String) -> Unit = {},
    onOpenFeedSettings: () -> Unit = {},
    onOpenResearchScreener: () -> Unit = {},
    onShowMessage: (String) -> Unit = {},
    requestedTab: SignalsTab? = null,
    onRequestedTabConsumed: () -> Unit = {},
    viewModel: SignalsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val pinnedTabKeys by viewModel.pinnedTabKeys.collectAsStateWithLifecycle()
    val vwapProState by viewModel.vwapProTab.collectAsStateWithLifecycle()
    val tvSuiteState by viewModel.tvSuiteTab.collectAsStateWithLifecycle()
    val cprState by viewModel.cprTab.collectAsStateWithLifecycle()
    val mmcState by viewModel.mmcTab.collectAsStateWithLifecycle()
    val tradingColors = LocalTradingColors.current

    androidx.compose.runtime.LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            viewModel.setTab(requestedTab)
            onRequestedTabConsumed()
        }
    }

    androidx.compose.runtime.LaunchedEffect(viewModel) {
        viewModel.messages.collect { msg -> onShowMessage(msg) }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            viewModel.updateNotificationPreferences(
                state.notificationPreferences.copy(allNotificationsEnabled = false)
            )
        }
    }
    var showAudioCueSheet by remember { mutableStateOf(false) }
    var showRsiSettingsSheet by remember { mutableStateOf(false) }
    var showNotificationPrefsSheet by remember { mutableStateOf(false) }
    var showAutoPaperTradeSheet by remember { mutableStateOf(false) }
    var showMoreTabsSheet by remember { mutableStateOf(false) }
    var setupsHubMode by rememberSaveable { mutableStateOf(0) } // 0 = Pattern & OTE Setups, 1 = F&O Data Dash
    var signalsTableMode by rememberSaveable { mutableStateOf(false) }
    var activeSignalsSubTab by rememberSaveable { mutableStateOf(PatternSetupsSubTab.SIGNALS) }
    var historySearchQuery by rememberSaveable { mutableStateOf("") }
    var historyTierFilter by rememberSaveable { mutableStateOf<SignalConfidence?>(null) }
    var historyOutcomeFilter by rememberSaveable { mutableStateOf<SignalOutcome?>(null) }

    val mainTabScrollState = rememberScrollState()
    val assetCategoryScrollState = rememberScrollState()
    val secondaryFilterScrollState = rememberScrollState()
    val historySubTabScrollState = rememberScrollState()

    val orderedStrategies = remember {
        val featured = listOf(
            SignalStrategy.DS_ZONE_RETEST,
            SignalStrategy.MTFA_SETUP,
            SignalStrategy.AMD_POC_RETEST,
            SignalStrategy.GROWTHVISTA_CONFLUENCE,
            SignalStrategy.QUANT_DESK_ALPHA,
            SignalStrategy.DATA_DRIVEN_QUANT,
            SignalStrategy.DOUBLE_CONFIRMATION,
            SignalStrategy.PULLBACK_SNIPER,
            SignalStrategy.STOCK_OPTIONS_FLOW,
            SignalStrategy.ASTRO_CYCLE,
            SignalStrategy.AI_RENKO_SUPERTREND,
            SignalStrategy.RED_BAR_BREAKOUT
        )
        featured + SignalStrategy.entries.filterNot { it in featured }
    }

    val signalsContentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 24.dp)

    val visibleTabs = remember(pinnedTabKeys, selectedTab) {
        SignalsTab.entries.filter { it.name in pinnedTabKeys || it == selectedTab }
    }
    val tabLabelFor: (SignalsTab) -> String = { tab ->
        when (tab) {
            SignalsTab.ACTIVE -> "${tab.label} (${state.activeCount})"
            SignalsTab.MICRO_SL -> tab.label
            SignalsTab.GAMMA_BLAST -> tab.label
            SignalsTab.AMD_POC -> "${tab.label} (${state.amdPocTab.actionableCount})"
            SignalsTab.QUANT_GROWTHVISTA -> "${tab.label} (${state.quantGrowthvistaCount})"
            SignalsTab.SETUPS -> "${tab.label} (${state.patternSetupsCount})"
            SignalsTab.VWAP_PRO -> {
                val c = vwapProState.activeSignalsCount
                if (c > 0) "${tab.label} ($c)" else tab.label
            }
            SignalsTab.TV_SUITE -> {
                val c = tvSuiteState.activeSignalsCount
                if (c > 0) "${tab.label} ($c)" else tab.label
            }
            SignalsTab.CPR_MOMENTUM -> {
                val c = cprState.activeSignalsCount
                if (c > 0) "${tab.label} ($c)" else tab.label
            }
            SignalsTab.MMC -> {
                val c = mmcState.activeSignalsCount
                if (c > 0) "${tab.label} ($c)" else tab.label
            }
            SignalsTab.LIQ_DELTA_HTF -> "${tab.label} (${state.liqDeltaTab.setups.size})"
            SignalsTab.WHALE_FOOTPRINT -> "${tab.label} (${state.whaleFootprintTab.setups.size})"
            SignalsTab.OPTION_SCALPER -> "${tab.label} (${state.optionScalperTab.setups.size})"
            SignalsTab.SCANNER -> "${tab.label} (${state.alertScanner.events.size})"
            SignalsTab.SAVED -> "${tab.label} (${state.savedCount})"
            SignalsTab.HISTORY -> "${tab.label} (${state.historyCount})"
            SignalsTab.VOLATILITY -> "${tab.label} • ${state.volatilityDashboard.snapshot.regime.shortLabel}"
            SignalsTab.ASTRO_EVENTS -> "${tab.label} (${state.astroAlerts.upcomingCount})"
            SignalsTab.LION_STOCKS -> tab.label
            SignalsTab.SWING_SCANNERS -> tab.label
            SignalsTab.ZONEX -> tab.label
        }
    }
    val hiddenTabCount = (SignalsTab.entries.size - visibleTabs.size).coerceAtLeast(0)

    val mainFiltersHeaderItems: LazyListScope.() -> Unit = {
        // Interactive Astrological Trend Filters Panel (Lunar Cycles + Planetary Positions/Aspects)
        item(key = "signals_astro_panel") {
            AstroTrendFiltersPanel(
                astro = state.astroSnapshot,
                config = state.astroFilterConfig,
                astroMatchedCount = state.astroMatchedCount,
                isRefreshing = state.isRefreshing,
                onToggleEnabled = viewModel::toggleAstroFilterEnabled,
                onSelectLunarFilter = viewModel::setAstroLunarFilter,
                onSelectPlanetaryFilter = viewModel::setAstroPlanetaryFilter,
                onToggleAlignDirection = viewModel::toggleAstroAlignDirection,
                onToggleAvoidMercuryRx = viewModel::toggleAstroAvoidMercuryRx,
                onSelectMinTurnScore = viewModel::setAstroMinTurningScore,
                onApplyAndRescan = viewModel::applyAstroFiltersAndRescan
            )
        }

        // RSI Overbought / Oversold Filter Toggle (Active & Quant & Growthvista signal scanner)
        if (selectedTab == SignalsTab.ACTIVE || selectedTab == SignalsTab.QUANT_GROWTHVISTA) {
            item(key = "signals_rsi_bar") {
                RsiScannerFilterBar(
                    config = state.rsiFilterConfig,
                    filteredCount = state.rsiFilteredOutCount,
                    filteredLabel = "OB/OS hidden",
                    onToggleEnabled = viewModel::toggleRsiScannerFilter,
                    onSelectBand = viewModel::setRsiScannerBand,
                    onOpenSettings = { showRsiSettingsSheet = true },
                    onToggleBypassAll = viewModel::toggleRsiBypassAll,
                    testTagPrefix = "signal_scanner_rsi"
                )
            }
        }

        // Asset-Class Filter Row (All, Stock, Stock Options, Index, F&O, MCX, Crypto, Crypto F&O, BTST / STBT)
        item(key = "signals_asset_categories") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(assetCategoryScrollState),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SignalAssetCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = state.filters.assetCategory == cat,
                        onClick = { viewModel.setAssetCategory(cat) },
                        label = { Text(cat.label) },
                        modifier = Modifier.testTag("signal_cat_${cat.name.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }
        }

        // Secondary Filter Strip: Accuracy Gate (60%+/55%+/50%+/All), Direction, Winning Strategies, Confidence
        item(key = "signals_secondary_filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(secondaryFilterScrollState),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MinWinProbFilter.entries.forEach { probFilter ->
                    FilterChip(
                        selected = state.filters.minWinProb == probFilter,
                        onClick = { viewModel.setMinWinProbFilter(probFilter) },
                        label = { Text(probFilter.label) },
                        modifier = Modifier.testTag("signal_acc_${probFilter.name.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tradingColors.bullishContainer,
                            selectedLabelColor = tradingColors.bullish
                        )
                    )
                }
                FilterChip(
                    selected = state.strictMtfConfluence,
                    onClick = { viewModel.toggleStrictMtfConfluence(!state.strictMtfConfluence) },
                    label = {
                        Text(
                            if (state.strictMtfConfluence) {
                                "Strict MTF ✓" + if (state.mtfFilteredOutCount > 0) " (-${state.mtfFilteredOutCount})" else ""
                            } else {
                                "Strict MTF"
                            }
                        )
                    },
                    modifier = Modifier.testTag("signal_strict_mtf_chip"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tradingColors.violetContainer,
                        selectedLabelColor = tradingColors.violet
                    )
                )
                FilterChip(
                    selected = state.vrpFilterConfig.enabled,
                    onClick = { viewModel.toggleVrpSignalFilter(!state.vrpFilterConfig.enabled) },
                    label = {
                        Text(
                            if (state.vrpFilterConfig.enabled) {
                                "VRP Filter ✓" + if (state.vrpFilteredOutCount > 0) " (-${state.vrpFilteredOutCount})" else ""
                            } else {
                                "VRP Filter"
                            }
                        )
                    },
                    modifier = Modifier.testTag("signal_vrp_filter_chip"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tradingColors.bullishContainer,
                        selectedLabelColor = tradingColors.bullish
                    )
                )
                FilterChip(
                    selected = state.breadthFilterConfig.enabled,
                    onClick = { viewModel.toggleBreadthSignalFilter(!state.breadthFilterConfig.enabled) },
                    label = {
                        Text(
                            if (state.breadthFilterConfig.enabled) {
                                "Breadth ✓" + if (state.breadthFilteredOutCount > 0) " (-${state.breadthFilteredOutCount})" else ""
                            } else {
                                "Breadth"
                            }
                        )
                    },
                    modifier = Modifier.testTag("signal_breadth_filter_chip"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tradingColors.cryptoCyan.copy(alpha = 0.22f),
                        selectedLabelColor = tradingColors.cryptoCyan
                    )
                )
                FilterChip(
                    selected = state.cavemanFilterEnabled,
                    onClick = { viewModel.toggleCavemanGateFilter(!state.cavemanFilterEnabled) },
                    label = {
                        Text(
                            if (state.cavemanFilterEnabled) {
                                "Cave 6+/7 ✓" + if (state.cavemanFilteredOutCount > 0) " (-${state.cavemanFilteredOutCount})" else ""
                            } else {
                                "Cave 7/7"
                            }
                        )
                    },
                    modifier = Modifier.testTag("signal_caveman_filter_chip"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tradingColors.amberContainer,
                        selectedLabelColor = tradingColors.amber
                    )
                )
                SignalDirection.entries.forEach { dir ->
                    FilterChip(
                        selected = state.filters.direction == dir,
                        onClick = { viewModel.setDirectionFilter(dir) },
                        label = { Text(dir.name) }
                    )
                }
                orderedStrategies.forEach { strategy ->
                    FilterChip(
                        selected = state.filters.strategy == strategy,
                        onClick = { viewModel.setStrategyFilter(strategy) },
                        label = { Text(strategy.shortLabel) },
                        modifier = Modifier.testTag("signal_strat_${strategy.name.lowercase()}")
                    )
                }
                SignalConfidence.entries.forEach { conf ->
                    FilterChip(
                        selected = state.filters.confidence == conf,
                        onClick = { viewModel.setConfidenceFilter(conf) },
                        label = { Text("${conf.label} Conf") }
                    )
                }
            }
        }

        if (selectedTab == SignalsTab.HISTORY) {
            item(key = "signals_history_subtabs") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(historySubTabScrollState),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = state.historySubTab == HistorySubTab.BACKTESTER,
                        onClick = { viewModel.setHistorySubTab(HistorySubTab.BACKTESTER) },
                        label = { Text("Strategy Backtester") },
                        modifier = Modifier.testTag("signals_perf_backtester_tab"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tradingColors.bullishContainer,
                            selectedLabelColor = tradingColors.bullish
                        )
                    )
                    FilterChip(
                        selected = state.historySubTab == HistorySubTab.OPEN_TIER_JOURNAL,
                        onClick = { viewModel.setHistorySubTab(HistorySubTab.OPEN_TIER_JOURNAL) },
                        label = { Text("Open · Tiers · Journal") },
                        modifier = Modifier.testTag("signals_perf_otj_tab"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tradingColors.violetContainer,
                            selectedLabelColor = tradingColors.violet
                        )
                    )
                    FilterChip(
                        selected = state.historySubTab == HistorySubTab.BY_INSTRUMENT,
                        onClick = { viewModel.setHistorySubTab(HistorySubTab.BY_INSTRUMENT) },
                        label = { Text("By Instrument (${state.instrumentPerformance.size})") },
                        modifier = Modifier.testTag("signals_perf_by_instrument_tab"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                    FilterChip(
                        selected = state.historySubTab == HistorySubTab.SIGNAL_LOG,
                        onClick = { viewModel.setHistorySubTab(HistorySubTab.SIGNAL_LOG) },
                        label = { Text("Signal Log (${state.historyRecords.size})") },
                        modifier = Modifier.testTag("signals_perf_log_tab"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }
        }
    }

    // Persistent top header + pinned tab bar + Auto Paper-Trade strip stay mounted across ALL tab switches
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column {
                            Text(
                                text = "High-Accuracy Trade Signals",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${state.highAccuracyCount} signals ≥60% Acc • ${state.stockOptionsCount} Stock Options",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = { onOpenDualScalp("NIFTY") },
                        modifier = Modifier.testTag("signals_dual_scalp_shortcut")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Splitscreen,
                            contentDescription = "Open Dual Spot & Option Scalp",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = { showAudioCueSheet = true },
                        modifier = Modifier.testTag("signals_audio_cues_button")
                    ) {
                        Icon(
                            imageVector = if (state.audioCueSettings.masterEnabled) {
                                Icons.Rounded.GraphicEq
                            } else {
                                Icons.AutoMirrored.Rounded.VolumeOff
                            },
                            contentDescription = "Customize Audio Cues",
                            tint = if (state.audioCueSettings.masterEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    IconButton(
                        onClick = { showRsiSettingsSheet = true },
                        modifier = Modifier.testTag("signals_toolbar_rsi_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "RSI Settings",
                            tint = when {
                                state.rsiFilterConfig.enabled && state.rsiFilterConfig.bypassAll -> tradingColors.amber
                                state.rsiFilterConfig.enabled -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    IconButton(
                        onClick = { showNotificationPrefsSheet = true },
                        modifier = Modifier.testTag("signals_notif_toggle")
                    ) {
                        val anyNotifOn = state.notificationPreferences.allNotificationsEnabled &&
                            state.notificationPreferences.enabledCategoryCount > 0
                        Icon(
                            imageVector = if (anyNotifOn) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsOff,
                            contentDescription = "Notification Preferences",
                            tint = if (anyNotifOn) tradingColors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = viewModel::refreshSignals,
                        enabled = !state.isRefreshing,
                        modifier = Modifier.testTag("signals_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Rescan Signals"
                        )
                    }
                }
            }

            // Pinned Signals tab row + "More ▾" button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(mainTabScrollState),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                visibleTabs.forEach { tab ->
                    val selected = selectedTab == tab
                    FilterChip(
                        selected = selected,
                        onClick = { viewModel.setTab(tab) },
                        label = { Text(tabLabelFor(tab), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.testTag("signals_tab_${tab.name.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = when (tab) {
                                SignalsTab.MICRO_SL, SignalsTab.GAMMA_BLAST, SignalsTab.QUANT_GROWTHVISTA, SignalsTab.WHALE_FOOTPRINT, SignalsTab.LION_STOCKS -> tradingColors.bullishContainer
                                SignalsTab.AMD_POC, SignalsTab.OPTION_SCALPER, SignalsTab.ASTRO_EVENTS -> tradingColors.amberContainer
                                SignalsTab.LIQ_DELTA_HTF, SignalsTab.VOLATILITY, SignalsTab.VWAP_PRO, SignalsTab.TV_SUITE, SignalsTab.CPR_MOMENTUM, SignalsTab.MMC, SignalsTab.SWING_SCANNERS, SignalsTab.ZONEX -> tradingColors.violetContainer
                                else -> MaterialTheme.colorScheme.primaryContainer
                            },
                            selectedLabelColor = when (tab) {
                                SignalsTab.MICRO_SL, SignalsTab.GAMMA_BLAST, SignalsTab.QUANT_GROWTHVISTA, SignalsTab.WHALE_FOOTPRINT, SignalsTab.LION_STOCKS -> tradingColors.bullish
                                SignalsTab.AMD_POC, SignalsTab.OPTION_SCALPER, SignalsTab.ASTRO_EVENTS -> tradingColors.amber
                                SignalsTab.LIQ_DELTA_HTF, SignalsTab.VOLATILITY, SignalsTab.VWAP_PRO, SignalsTab.TV_SUITE, SignalsTab.CPR_MOMENTUM, SignalsTab.MMC, SignalsTab.SWING_SCANNERS, SignalsTab.ZONEX -> tradingColors.violet
                                else -> MaterialTheme.colorScheme.primary
                            }
                        )
                    )
                }
                FilterChip(
                    selected = false,
                    onClick = { showMoreTabsSheet = true },
                    label = {
                        Text(
                            text = if (hiddenTabCount > 0) "More ($hiddenTabCount)" else "Pin Tabs",
                            maxLines = 1
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "All Signals tabs and favorites",
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.testTag("signals_more_tabs_button")
                )
            }

            // Persistent Strict MTF + Auto Paper-Trade strip on all tabs EXCEPT Saved, Performance (History), Setups, VWAP Pro, TV Suite, CPR + ATR, Lion Stocks, Swing Setups, and Zonex
            if (selectedTab != SignalsTab.SAVED && selectedTab != SignalsTab.HISTORY && selectedTab != SignalsTab.SETUPS && selectedTab != SignalsTab.VWAP_PRO && selectedTab != SignalsTab.TV_SUITE && selectedTab != SignalsTab.CPR_MOMENTUM && selectedTab != SignalsTab.LION_STOCKS && selectedTab != SignalsTab.SWING_SCANNERS && selectedTab != SignalsTab.ZONEX) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val autoCfg = state.autoPaperTradeConfig
                    val tabKey = selectedTab.name
                    val hasOwnKey = tabKey in setOf(
                        "ACTIVE", "MICRO_SL", "GAMMA_BLAST", "AMD_POC", "QUANT_GROWTHVISTA",
                        "LIQ_DELTA_HTF", "WHALE_FOOTPRINT", "OPTION_SCALPER", "SCANNER", "MMC"
                    )
                    val isAutoOn = if (hasOwnKey) autoCfg.isTabEnabled(tabKey) else autoCfg.enabled
                    FilterChip(
                        selected = state.strictMtfConfluence,
                        onClick = { viewModel.toggleStrictMtfConfluence(!state.strictMtfConfluence) },
                        label = {
                            Text(
                                if (state.strictMtfConfluence) "Strict MTF: ON (15m+1H)" else "Strict MTF: OFF",
                                maxLines = 1
                            )
                        },
                        modifier = Modifier.testTag("signals_persistent_strict_mtf_chip"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tradingColors.violetContainer,
                            selectedLabelColor = tradingColors.violet
                        )
                    )
                    FilterChip(
                        selected = isAutoOn,
                        onClick = { showAutoPaperTradeSheet = true },
                        label = {
                            Text(
                                text = when {
                                    isAutoOn && hasOwnKey -> "Auto Trade: ON (${autoCfg.minConfidenceScore}%+)"
                                    isAutoOn -> "Auto Trade: ON (${autoCfg.enabledTabKeys.size} tabs)"
                                    else -> "Auto Trade: OFF"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("signals_persistent_auto_trade_chip"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tradingColors.bullishContainer,
                            selectedLabelColor = tradingColors.bullish
                        )
                    )
                    val statusText = state.autoTradeStatus?.takeIf { it.isNotBlank() }
                    if (statusText != null) {
                        val statusColor = when {
                            statusText.startsWith("Locked:", ignoreCase = true) -> tradingColors.bearish
                            statusText.startsWith("Paused:", ignoreCase = true) -> tradingColors.amber
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (statusText.startsWith("Locked:") || statusText.startsWith("Paused:")) FontWeight.Bold else FontWeight.Normal,
                            color = statusColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                selectedTab == SignalsTab.MICRO_SL -> {
                    MicroSlSignalsTab(
                        onShowMessage = onShowMessage,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = signalsContentPadding,
                        headerContent = {}
                    )
                }

                selectedTab == SignalsTab.GAMMA_BLAST -> {
                    GammaBlastSignalsTab(
                        onShowMessage = onShowMessage,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = signalsContentPadding,
                        headerContent = {}
                    )
                }

                selectedTab == SignalsTab.AMD_POC -> {
                    AmdPocSignalsTab(
                        state = state.amdPocTab,
                        onSelectMarketFilter = viewModel::setAmdMarketFilter,
                        onSelectTimeframe = viewModel::setAmdTimeframe,
                        onToggleActionableOnly = viewModel::toggleAmdActionableOnly,
                        onToggleDeltaValidation = viewModel::toggleAmdDeltaValidation,
                        onScanNow = { viewModel.scanAmdPocSetups(forceHistoryFetch = true) },
                        onOpenChart = onOpenChart,
                        onTradeFutures = { analysis ->
                            viewModel.buildAmdFuturesOrderRoute(analysis)?.let(onCreateOrderFromSignal)
                        },
                        onTradeOption = { analysis, strike, optType ->
                            onCreateOrderFromSignal(viewModel.resolveAmdOptionOrderRoute(analysis, strike, optType))
                        },
                        modifier = Modifier.fillMaxSize(),
                        quotesBySymbol = state.quotesBySymbol,
                        contentPadding = signalsContentPadding,
                        headerContent = {}
                    )
                }

                selectedTab == SignalsTab.SETUPS -> {
                    Column(modifier = Modifier.fillMaxSize().testTag("unified_setups_hub")) {
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                        ) {
                            SegmentedButton(
                                selected = setupsHubMode == 0,
                                onClick = { setupsHubMode = 0 },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                                modifier = Modifier.testTag("setups_hub_pattern_tab")
                            ) {
                                Text(
                                    text = "Pattern & OTE (${state.patternSetupsCount})",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            SegmentedButton(
                                selected = setupsHubMode == 1,
                                onClick = { setupsHubMode = 1 },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                                modifier = Modifier.testTag("setups_hub_datadash_tab")
                            ) {
                                Text(
                                    text = "F&O Data Dash",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (setupsHubMode == 0) {
                            PatternSetupsTab(
                                setups = state.patternSetups,
                                selectedFilter = state.selectedPatternFilter,
                                feedSkippedReason = state.patternFeedSkippedReason,
                                isScanning = state.isScanningSetups,
                                quotesBySymbol = state.quotesBySymbol,
                                trackerState = state.patternTracker,
                                onSelectSubTab = viewModel::setPatternSetupsSubTab,
                                onSelectFilter = viewModel::setPatternFilter,
                                onScanClosedBars = viewModel::scanPatternSetups,
                                onPrepareOrder = { setup, useT2 ->
                                    onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(setup, useT2))
                                },
                                onOpenChart = onOpenChart,
                                mtfConfluenceByKey = state.mtfConfluenceByKey,
                                quickRiskQtyByKey = state.quickRiskQtyByKey,
                                strictMtfConfluence = state.strictMtfConfluence,
                                onToggleStrictMtf = viewModel::toggleStrictMtfConfluence,
                                autoPaperTradeConfig = state.autoPaperTradeConfig,
                                autoTradeStatus = state.autoTradeStatus,
                                onOpenAutoTradeSettings = { showAutoPaperTradeSheet = true },
                                onQuickRiskOrder = viewModel::quickRiskOrder,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentPadding = signalsContentPadding
                            )
                        } else {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                com.example.ui.screens.setups.SetupsScreen(
                                    onOpenInstrument = { symbol ->
                                        onCreateOrderFromSignal(InstrumentDetailRoute(symbol = symbol))
                                    },
                                    onOpenOptionChain = { symbol ->
                                        onCreateOrderFromSignal(InstrumentDetailRoute(symbol = symbol))
                                    },
                                    onOpenChart = onOpenChart,
                                    onCreateOrderFromSetup = onCreateOrderFromSignal,
                                    strictMtfConfluence = state.strictMtfConfluence,
                                    onToggleStrictMtf = viewModel::toggleStrictMtfConfluence,
                                    autoPaperTradeConfig = state.autoPaperTradeConfig,
                                    autoTradeStatus = state.autoTradeStatus,
                                    onOpenAutoTradeSettings = { showAutoPaperTradeSheet = true }
                                )
                            }
                        }
                    }
                }

                selectedTab == SignalsTab.VWAP_PRO -> {
                    VwapProSignalsTab(
                        state = vwapProState,
                        onSelectTimeframe = viewModel::setVwapProTimeframe,
                        onSelectGroup = viewModel::setVwapProGroup,
                        onToggleOnlyWithSignals = viewModel::toggleVwapProOnlySignals,
                        onSearchQueryChange = viewModel::setVwapProSearchQuery,
                        onScanNow = viewModel::scanVwapProSetups,
                        onOpenChart = onOpenChart,
                        onTradeSignal = { symbol, isLong, entry, stopLoss, target, strategyTag, tickSize ->
                            onCreateOrderFromSignal(
                                viewModel.buildPrefilledOrderRouteForVwap(
                                    symbol = symbol,
                                    isLong = isLong,
                                    entry = entry,
                                    stopLoss = stopLoss,
                                    target = target,
                                    strategyTag = strategyTag,
                                    tickSize = tickSize
                                )
                            )
                        },
                        modifier = Modifier.fillMaxSize(),
                        quotesBySymbol = state.quotesBySymbol,
                        contentPadding = signalsContentPadding
                    )
                }

                selectedTab == SignalsTab.TV_SUITE -> {
                    TvProSuiteSignalsTab(
                        state = tvSuiteState,
                        onSelectTimeframe = viewModel::setTvSuiteTimeframe,
                        onSelectCategory = viewModel::setTvSuiteCategory,
                        onSelectSource = viewModel::setTvSuiteSource,
                        onSelectGroup = viewModel::setTvSuiteGroup,
                        onSelectDirection = viewModel::setTvSuiteDirection,
                        onToggleHighGradeOnly = viewModel::toggleTvSuiteHighGradeOnly,
                        onSearchQueryChange = viewModel::setTvSuiteSearchQuery,
                        onScanNow = viewModel::scanTvSuiteSetups,
                        onOpenChart = onOpenChart,
                        onTradeSignal = { item ->
                            onCreateOrderFromSignal(viewModel.buildPrefilledOrderRouteForTvSuite(item))
                        },
                        modifier = Modifier.fillMaxSize(),
                        quotesBySymbol = state.quotesBySymbol,
                        contentPadding = signalsContentPadding
                    )
                }

                selectedTab == SignalsTab.LIQ_DELTA_HTF -> {
                    LiquidityDeltaSignalsTab(
                        state = state.liqDeltaTab,
                        quotesBySymbol = state.quotesBySymbol,
                        onSelectSubTab = viewModel::setLiqDeltaSubTab,
                        onSelectMarketFilter = viewModel::setLiqDeltaMarketFilter,
                        onToggleHtfOnly = viewModel::toggleLiqDeltaHtfOnly,
                        onScanNow = viewModel::scanLiqDeltaSetups,
                        onPrepareOrder = { setup, targetIndex ->
                            onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(setup, targetIndex))
                        },
                        onOpenChart = onOpenChart,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = signalsContentPadding,
                        headerContent = {}
                    )
                }

                selectedTab == SignalsTab.WHALE_FOOTPRINT -> {
                    WhaleFootprintSignalsTab(
                        state = state.whaleFootprintTab,
                        quotesBySymbol = state.quotesBySymbol,
                        onSelectSubTab = viewModel::setWhaleFootprintSubTab,
                        onSelectFilter = viewModel::setWhaleFootprintFilter,
                        onScanNow = viewModel::scanWhaleFootprintSetups,
                        onPrepareOrder = { setup, targetIndex ->
                            onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(setup, targetIndex))
                        },
                        onOpenChart = onOpenChart,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = signalsContentPadding,
                        headerContent = {}
                    )
                }

                selectedTab == SignalsTab.OPTION_SCALPER -> {
                    OptionScalperSignalsTab(
                        state = state.optionScalperTab,
                        quotesBySymbol = state.quotesBySymbol,
                        onSelectSubTab = viewModel::setOptionScalperSubTab,
                        onSelectFilter = viewModel::setOptionScalperFilter,
                        onScanNow = viewModel::scanOptionScalperSetups,
                        onPrepareOrder = { setup, targetIndex ->
                            onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(setup, targetIndex))
                        },
                        onOpenChart = onOpenChart,
                        onOpenDualScalp = onOpenDualScalp,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = signalsContentPadding,
                        headerContent = {}
                    )
                }

                selectedTab == SignalsTab.SCANNER -> {
                    AlertScannerTab(
                        state = state.alertScanner,
                        onScanNow = viewModel::runAlertScannerNow,
                        onSaveRule = viewModel::saveAlertRule,
                        onToggleRule = viewModel::toggleAlertRule,
                        onDeleteRule = viewModel::deleteAlertRule,
                        onClearHistory = viewModel::clearAlertHistory,
                        onCreateOrderFromEvent = { event ->
                            onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(event))
                        },
                        onToggleRsiFilter = viewModel::toggleRsiScannerFilter,
                        onSelectRsiBand = viewModel::setRsiScannerBand,
                        onOpenRsiSettings = { showRsiSettingsSheet = true },
                        onToggleRsiBypassAll = viewModel::toggleRsiBypassAll,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = signalsContentPadding,
                        headerContent = {}
                    )
                }

                selectedTab == SignalsTab.VOLATILITY -> {
                    VolatilityDashboardTab(
                        state = state.volatilityDashboard,
                        onSelectSymbol = viewModel::selectAnalyticsSymbol,
                        onSelectTimeframe = viewModel::selectAnalyticsTimeframe,
                        onRefresh = { viewModel.refreshVolatilityAndBacktest(forceHistoryFetch = true) },
                        onUpdateCalibration = viewModel::updateCalibrationConfig,
                        onApplyAutoCalibration = viewModel::applyAutoCalibrationFromVolatility,
                        onApplyAndRescan = viewModel::applyCalibrationAndRescanSignals,
                        onOpenBacktester = viewModel::openBacktesterFromVolatility,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = signalsContentPadding,
                        headerContent = {},
                        vrpScannerState = state.vrpScanner,
                        onSelectVrpMode = viewModel::selectVrpMode,
                        onSelectVrpSegment = viewModel::selectVrpSegment,
                        onSelectVrpBook = viewModel::selectVrpBook,
                        onSelectVrpRow = viewModel::selectVrpRow,
                        onScanVrp = viewModel::runVrpScanner,
                        onOpenChart = onOpenChart,
                        onOpenOptionChain = onOpenOptionChain,
                        onExecuteVrpOrder = viewModel::executeVrpScannerOrder
                    )
                }

                selectedTab == SignalsTab.ASTRO_EVENTS -> {
                    PlanetaryLunarAlertsTab(
                        state = state.astroAlerts,
                        onPreviousMonth = viewModel::previousAstroMonth,
                        onNextMonth = viewModel::nextAstroMonth,
                        onJumpToday = viewModel::jumpAstroToday,
                        onSelectDate = viewModel::selectAstroDate,
                        onSelectCategory = viewModel::selectAstroEventCategory,
                        onToggleEventAlert = viewModel::toggleAstroEventAlert,
                        onApplyEventFilter = viewModel::applyAstroEventFilterToSignals,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = signalsContentPadding,
                        headerContent = {}
                    )
                }

                selectedTab == SignalsTab.LION_STOCKS -> {
                    LionStocksSignalsTab(
                        contentPadding = signalsContentPadding,
                        onOpenResearchScreener = onOpenResearchScreener,
                        onOpenChart = onOpenChart,
                        quotesBySymbol = state.quotesBySymbol,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                selectedTab == SignalsTab.CPR_MOMENTUM -> {
                    CprMomentumSignalsTab(
                        state = cprState,
                        onSelectTimeframe = viewModel::setCprTimeframe,
                        onToggleOnlyNarrow = viewModel::toggleCprOnlyNarrow,
                        onToggleUseVwap = viewModel::toggleCprUseVwap,
                        onToggleMoveBeTp1 = viewModel::toggleCprMoveBeTp1,
                        onToggleActiveOnly = viewModel::toggleCprActiveOnly,
                        onSelectGroup = viewModel::setCprGroup,
                        onScanNow = viewModel::scanCprMomentumSetups,
                        onOpenChart = onOpenChart,
                        onTradeSignal = { item -> onCreateOrderFromSignal(viewModel.buildPrefilledOrderRouteForCpr(item)) },
                        onShowMessage = onShowMessage,
                        contentPadding = signalsContentPadding,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                selectedTab == SignalsTab.MMC -> {
                    MmcSignalsTab(
                        state = mmcState,
                        onSelectMode = viewModel::setMmcMode,
                        onSelectGroup = viewModel::setMmcGroup,
                        onToggleTriggeredOnly = viewModel::toggleMmcTriggeredOnly,
                        onToggleGapismOnly = viewModel::toggleMmcGapismOnly,
                        onToggleActiveWindowOnly = viewModel::toggleMmcActiveWindowOnly,
                        onScanNow = viewModel::scanMmcSetups,
                        onOpenChart = onOpenChart,
                        onTradeSignal = { item -> onCreateOrderFromSignal(viewModel.buildPrefilledOrderRouteForMmc(item)) },
                        contentPadding = signalsContentPadding,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                selectedTab == SignalsTab.SWING_SCANNERS -> {
                    SwingScannersSignalsTab(
                        contentPadding = signalsContentPadding,
                        onOpenResearchScreener = onOpenResearchScreener,
                        onOpenChart = onOpenChart,
                        quotesBySymbol = state.quotesBySymbol,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                selectedTab == SignalsTab.ZONEX -> {
                    ZonexSignalsTab(
                        contentPadding = signalsContentPadding,
                        onOpenChart = onOpenChart,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                selectedTab == SignalsTab.HISTORY && state.historySubTab == HistorySubTab.OPEN_TIER_JOURNAL -> {
                    OpenTierJournalSection(
                        openItems = state.openJournalSignals,
                        historyRecords = state.historyRecords,
                        contentPadding = signalsContentPadding,
                        headerContent = mainFiltersHeaderItems,
                        onOpenChart = onOpenChart,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                selectedTab == SignalsTab.HISTORY && state.historySubTab == HistorySubTab.BACKTESTER -> {
                    StrategyBacktesterSection(
                        state = state.strategyBacktester,
                        onSelectSymbol = viewModel::selectAnalyticsSymbol,
                        onSelectTimeframe = viewModel::selectAnalyticsTimeframe,
                        onRunBacktest = { viewModel.refreshVolatilityAndBacktest(forceHistoryFetch = true) },
                        onOpenVolatilityCalibrator = viewModel::openVolatilityFromBacktester,
                        onUpdateCalibration = viewModel::updateCalibrationConfig,
                        onSelectLookbackDays = viewModel::updateBacktestLookbackDays,
                        vrpFilterConfig = state.vrpFilterConfig,
                        onToggleVrpFilter = viewModel::toggleVrpSignalFilter,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = signalsContentPadding,
                        headerContent = mainFiltersHeaderItems
                    )
                }

                selectedTab == SignalsTab.ACTIVE -> {
                    val openActiveItems = remember(state.items) {
                        state.items.filter {
                            it.triggeredAtMillis != null ||
                                it.userStatus.equals("ACTIVE", ignoreCase = true) ||
                                it.userStatus.equals("ACCEPTED", ignoreCase = true)
                        }
                    }
                    val activeSubTabItems = remember(state.items.size, openActiveItems.size, state.historyRecords.size) {
                        PatternSetupsSubTab.entries.map { tab ->
                            com.example.ui.components.SignalSubTabItem(
                                key = tab.name,
                                label = tab.label,
                                count = when (tab) {
                                    PatternSetupsSubTab.SIGNALS -> state.items.size
                                    PatternSetupsSubTab.OPEN -> openActiveItems.size
                                    PatternSetupsSubTab.TIERS -> com.example.domain.signal.SignalConfidence.entries.size
                                    PatternSetupsSubTab.JOURNAL -> state.historyRecords.size
                                    PatternSetupsSubTab.PERFORMANCE -> if (state.accuracyStats.totalResolved > 0) state.accuracyStats.totalResolved else null
                                },
                                testTag = "active_signals_subtab_${tab.name.lowercase(Locale.US)}"
                            )
                        }
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        com.example.ui.components.SignalSubTabBar(
                            items = activeSubTabItems,
                            selectedIndex = activeSignalsSubTab.ordinal,
                            onSelect = { idx -> activeSignalsSubTab = PatternSetupsSubTab.entries[idx] },
                            modifier = Modifier.testTag("active_signals_subtabs_bar")
                        )
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("signals_lazy_column"),
                            contentPadding = signalsContentPadding,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            when (activeSignalsSubTab) {
                                PatternSetupsSubTab.OPEN -> {
                                    if (openActiveItems.isEmpty()) {
                                        item(key = "active_open_empty") {
                                            EmptyStatePanel(
                                                icon = Icons.Rounded.Bolt,
                                                title = "No Open Active Signals",
                                                subtitle = "Live triggered signals with entry, trailing stop loss, targets, and valid-till tracking appear here.",
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 24.dp)
                                            )
                                        }
                                    } else {
                                        items(openActiveItems, key = { "active_open_${it.signal.id}" }) { item ->
                                            SignalCard(
                                                item = item,
                                                liveInstrument = com.example.ui.components.resolveLiveInstrument(
                                                    symbol = item.signal.symbol,
                                                    quotesBySymbol = state.quotesBySymbol
                                                ),
                                                mtfResult = state.mtfConfluenceByKey["signal:${item.signal.id}"],
                                                vrpBadge = state.vrpBadgeByKey["signal:${item.signal.id}"],
                                                breadthBadge = state.breadthBadgeByKey["signal:${item.signal.id}"],
                                                cavemanGate = state.cavemanGateByKey["signal:${item.signal.id}"],
                                                quickRiskQty = state.quickRiskQtyByKey["signal:${item.signal.id}"] ?: 0,
                                                onClick = { viewModel.selectSignal(item) },
                                                onToggleSave = { viewModel.toggleSave(item) },
                                                onQuickRiskOrder = { viewModel.quickRiskOrder(item) },
                                                onCreateOrder = {
                                                    viewModel.acceptSignal(item.signal.id)
                                                    onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(item.signal))
                                                }
                                            )
                                        }
                                    }
                                }
                                PatternSetupsSubTab.TIERS -> activeSignalsTiersItems(state.items)
                                PatternSetupsSubTab.JOURNAL -> {
                                    if (state.historyRecords.isEmpty()) {
                                        item(key = "active_journal_empty") {
                                            EmptyStatePanel(
                                                icon = Icons.Rounded.Bolt,
                                                title = "No Active Signal Journal Entries",
                                                subtitle = "Resolved signals (T1 Hit, T2 Hit, SL Hit, Expired) archive here automatically.",
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 24.dp)
                                            )
                                        }
                                    } else {
                                        items(state.historyRecords, key = { "active_journal_${it.id}" }) { rec ->
                                            SignalRecordCard(record = rec)
                                        }
                                    }
                                }
                                PatternSetupsSubTab.PERFORMANCE -> {
                                    item(key = "active_perf_summary") {
                                        SignalAccuracySummaryCard(
                                            stats = state.accuracyStats,
                                            onClearHistory = viewModel::clearSignalHistory
                                        )
                                    }
                                    if (state.instrumentPerformance.isEmpty()) {
                                        item(key = "active_perf_empty") {
                                            EmptyStatePanel(
                                                icon = Icons.Rounded.Bolt,
                                                title = "No Performance Data Yet",
                                                subtitle = "Win accuracy and per-instrument results appear once active signals resolve.",
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 24.dp)
                                            )
                                        }
                                    } else {
                                        items(state.instrumentPerformance, key = { "active_perf_${it.symbol}" }) { perf ->
                                            InstrumentSignalPerformanceCard(perf = perf)
                                        }
                                    }
                                }
                                PatternSetupsSubTab.SIGNALS -> {
                                    mainFiltersHeaderItems()
                                    item(key = "signals_morning_trade_plan_card") {
                                        GeminiMorningTradePlanCard(
                                            planState = state.morningPlanState,
                                            activeSignalCount = state.activeCount,
                                            onGeneratePlan = viewModel::generateMorningTradePlan,
                                            onClearPlan = viewModel::clearMorningTradePlan,
                                            onOpenAiSettings = onOpenFeedSettings
                                        )
                                    }
                                    if (state.items.isEmpty()) {
                                        item(key = "signals_empty_state") {
                                            EmptyStatePanel(
                                                icon = Icons.Rounded.Bolt,
                                                title = "No Matching Active Signals",
                                                subtitle = if (state.rsiFilterConfig.enabled && state.rsiFilteredOutCount > 0) {
                                                    "${state.rsiFilteredOutCount} overbought/oversold signal(s) hidden by RSI filter (${state.rsiFilterConfig.bandLabel}). Disable the RSI filter or adjust the band to view them."
                                                } else {
                                                    "Signals auto-archive once SL or Target hits to reduce noise. Tap Refresh or switch filters to inspect more markets."
                                                },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 24.dp)
                                            )
                                        }
                                    } else {
                                        item(key = "signals_view_mode_toggle") {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "${state.items.size} SIGNAL${if (state.items.size == 1) "" else "S"}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    IconButton(
                                                        onClick = { signalsTableMode = false },
                                                        modifier = Modifier.testTag("signals_view_cards_btn")
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.ViewAgenda,
                                                            contentDescription = "Signal cards view",
                                                            tint = if (!signalsTableMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                    IconButton(
                                                        onClick = { signalsTableMode = true },
                                                        modifier = Modifier.testTag("signals_view_table_btn")
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Rounded.TableRows,
                                                            contentDescription = "Compact signal table view",
                                                            tint = if (signalsTableMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        if (signalsTableMode) {
                                            item(key = "signals_table_header") {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 10.dp, vertical = 2.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text("SYMBOL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.25f))
                                                    Text("CONF/TF", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.75f))
                                                    Text("E / SL / T1", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.35f))
                                                    Text("GO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(52.dp))
                                                }
                                            }
                                        }
                                        items(state.items, key = { it.signal.id }) { item ->
                                            if (signalsTableMode) {
                                                SignalsCompactTableRow(
                                                    item = item,
                                                    onClick = { viewModel.selectSignal(item) },
                                                    onCreateOrder = {
                                                        viewModel.acceptSignal(item.signal.id)
                                                        onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(item.signal))
                                                    }
                                                )
                                            } else {
                                                SignalCard(
                                                    item = item,
                                                    liveInstrument = com.example.ui.components.resolveLiveInstrument(
                                                        symbol = item.signal.symbol,
                                                        quotesBySymbol = state.quotesBySymbol
                                                    ),
                                                    mtfResult = state.mtfConfluenceByKey["signal:${item.signal.id}"],
                                                    vrpBadge = state.vrpBadgeByKey["signal:${item.signal.id}"],
                                                    breadthBadge = state.breadthBadgeByKey["signal:${item.signal.id}"],
                                                    cavemanGate = state.cavemanGateByKey["signal:${item.signal.id}"],
                                                    quickRiskQty = state.quickRiskQtyByKey["signal:${item.signal.id}"] ?: 0,
                                                    onClick = { viewModel.selectSignal(item) },
                                                    onToggleSave = { viewModel.toggleSave(item) },
                                                    onQuickRiskOrder = { viewModel.quickRiskOrder(item) },
                                                    onCreateOrder = {
                                                        viewModel.acceptSignal(item.signal.id)
                                                        onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(item.signal))
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("signals_lazy_column"),
                        contentPadding = signalsContentPadding,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        mainFiltersHeaderItems()

                        if (selectedTab == SignalsTab.HISTORY) {
                            item(key = "signals_accuracy_summary") {
                                SignalAccuracySummaryCard(
                                    stats = state.accuracyStats,
                                    onClearHistory = viewModel::clearSignalHistory
                                )
                            }

                            if (state.historyRecords.isEmpty()) {
                                item(key = "signals_history_empty") {
                                    EmptyStatePanel(
                                        icon = Icons.Rounded.Bolt,
                                        title = "No Resolved Signal Records Yet",
                                        subtitle = "When active signals hit Target 1, Target 2, Stop Loss, or Expire, they are removed from Active and tracked here for live accuracy.",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 24.dp)
                                    )
                                }
                            } else if (state.historySubTab == HistorySubTab.BY_INSTRUMENT) {
                                item(key = "perf_inst_toolbar") {
                                    SignalsFilterSearchToolbar(
                                        searchQuery = historySearchQuery,
                                        onSearchChange = { historySearchQuery = it },
                                        selectedTier = historyTierFilter,
                                        onSelectTier = { historyTierFilter = it },
                                        selectedOutcome = historyOutcomeFilter,
                                        onSelectOutcome = { historyOutcomeFilter = it }
                                    )
                                }
                                val filteredPerf = state.instrumentPerformance.filter {
                                    historySearchQuery.isBlank() ||
                                        it.symbol.contains(historySearchQuery.trim(), ignoreCase = true)
                                }
                                items(filteredPerf, key = { it.symbol }) { perf ->
                                    InstrumentSignalPerformanceCard(perf = perf)
                                }
                            } else {
                                item(key = "perf_log_toolbar") {
                                    SignalsFilterSearchToolbar(
                                        searchQuery = historySearchQuery,
                                        onSearchChange = { historySearchQuery = it },
                                        selectedTier = historyTierFilter,
                                        onSelectTier = { historyTierFilter = it },
                                        selectedOutcome = historyOutcomeFilter,
                                        onSelectOutcome = { historyOutcomeFilter = it }
                                    )
                                }
                                val q = historySearchQuery.trim().lowercase(Locale.ENGLISH)
                                val filteredLog = state.historyRecords.filter { rec ->
                                    (historyTierFilter == null || rec.confidence == historyTierFilter) &&
                                        (historyOutcomeFilter == null || rec.outcome == historyOutcomeFilter) &&
                                        (q.isEmpty() ||
                                            rec.symbol.lowercase(Locale.ENGLISH).contains(q) ||
                                            rec.strategy.label.lowercase(Locale.ENGLISH).contains(q) ||
                                            rec.outcome.name.lowercase(Locale.ENGLISH).contains(q))
                                }
                                items(filteredLog, key = { it.id }) { rec ->
                                    SignalRecordCard(record = rec)
                                }
                            }
                        } else {
                            if (state.items.isEmpty()) {
                                item(key = "signals_empty_state") {
                                    EmptyStatePanel(
                                        icon = Icons.Rounded.Bolt,
                                        title = if (selectedTab == SignalsTab.SAVED) "No Saved Signals" else "No Matching Active Signals",
                                        subtitle = if (state.rsiFilterConfig.enabled && state.rsiFilteredOutCount > 0 && selectedTab != SignalsTab.SAVED) {
                                            "${state.rsiFilteredOutCount} overbought/oversold signal(s) hidden by RSI filter (${state.rsiFilterConfig.bandLabel}). Disable the RSI filter or adjust the band to view them."
                                        } else {
                                            "Signals auto-archive once SL or Target hits to reduce noise. Tap Refresh or switch filters to inspect more markets."
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 24.dp)
                                    )
                                }
                            } else {
                                item(key = "signals_view_mode_toggle") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${state.items.size} SIGNAL${if (state.items.size == 1) "" else "S"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(
                                                onClick = { signalsTableMode = false },
                                                modifier = Modifier.testTag("signals_view_cards_btn")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.ViewAgenda,
                                                    contentDescription = "Signal cards view",
                                                    tint = if (!signalsTableMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            IconButton(
                                                onClick = { signalsTableMode = true },
                                                modifier = Modifier.testTag("signals_view_table_btn")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.TableRows,
                                                    contentDescription = "Compact signal table view",
                                                    tint = if (signalsTableMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                if (signalsTableMode) {
                                    item(key = "signals_table_header") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("SYMBOL", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.25f))
                                            Text("CONF/TF", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.75f))
                                            Text("E / SL / T1", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.35f))
                                            Text("GO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(52.dp))
                                        }
                                    }
                                }
                                items(state.items, key = { it.signal.id }) { item ->
                                    if (signalsTableMode) {
                                        SignalsCompactTableRow(
                                            item = item,
                                            onClick = { viewModel.selectSignal(item) },
                                            onCreateOrder = {
                                                viewModel.acceptSignal(item.signal.id)
                                                onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(item.signal))
                                            }
                                        )
                                    } else {
                                        SignalCard(
                                            item = item,
                                            liveInstrument = com.example.ui.components.resolveLiveInstrument(
                                                symbol = item.signal.symbol,
                                                quotesBySymbol = state.quotesBySymbol
                                            ),
                                            mtfResult = state.mtfConfluenceByKey["signal:${item.signal.id}"],
                                            vrpBadge = state.vrpBadgeByKey["signal:${item.signal.id}"],
                                            breadthBadge = state.breadthBadgeByKey["signal:${item.signal.id}"],
                                            cavemanGate = state.cavemanGateByKey["signal:${item.signal.id}"],
                                            quickRiskQty = state.quickRiskQtyByKey["signal:${item.signal.id}"] ?: 0,
                                            onClick = { viewModel.selectSignal(item) },
                                            onToggleSave = { viewModel.toggleSave(item) },
                                            onQuickRiskOrder = { viewModel.quickRiskOrder(item) },
                                            onCreateOrder = {
                                                viewModel.acceptSignal(item.signal.id)
                                                onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(item.signal))
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMoreTabsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMoreTabsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "All Signals Tabs",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Tap to open • Pin your favorites for a clean top bar",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = viewModel::resetPinnedTabs,
                        modifier = Modifier.testTag("signals_reset_pinned_tabs_button")
                    ) {
                        Text("Reset")
                    }
                }
                SignalsTab.entries.forEach { tab ->
                    val isPinned = tab.name in pinnedTabKeys
                    val isSelected = selectedTab == tab
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else tradingColors.border
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                viewModel.setTab(tab)
                                showMoreTabsSheet = false
                            }
                            .testTag("signals_sheet_tab_${tab.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tabLabelFor(tab),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (isPinned) "Pinned to top bar" else "In More menu",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { viewModel.togglePinnedTab(tab) },
                                modifier = Modifier.testTag("signals_pin_tab_${tab.name.lowercase()}")
                            ) {
                                Icon(
                                    imageVector = if (isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                                    contentDescription = if (isPinned) "Unpin ${tab.label}" else "Pin ${tab.label}",
                                    tint = if (isPinned) tradingColors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAudioCueSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAudioCueSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp)
            ) {
                com.example.ui.screens.settings.AudioCueSettingsCard(
                    settings = state.audioCueSettings,
                    engineStatus = state.audioEngineStatus,
                    onUpdateSettings = viewModel::updateAudioCueSettings,
                    onPreviewEvent = viewModel::previewAudioCue,
                    onResetDefaults = viewModel::resetAudioCueSettings
                )
            }
        }
    }

    if (showNotificationPrefsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showNotificationPrefsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp)
            ) {
                com.example.ui.screens.settings.NotificationPreferencesCard(
                    preferences = state.notificationPreferences,
                    onUpdatePreferences = viewModel::updateNotificationPreferences,
                    onResetDefaults = viewModel::resetNotificationPreferences,
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                )
            }
        }
    }

    if (showRsiSettingsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showRsiSettingsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            RsiSettingsSheetContent(
                currentConfig = state.rsiFilterConfig,
                onApply = { updated ->
                    viewModel.updateRsiScannerConfig(updated)
                    showRsiSettingsSheet = false
                },
                onDismiss = { showRsiSettingsSheet = false }
            )
        }
    }

    if (showAutoPaperTradeSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAutoPaperTradeSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            AutoPaperTradeSheetContent(
                config = state.autoPaperTradeConfig,
                lastStatus = state.autoTradeStatus,
                autoPlacedCount = state.autoPlacedCount,
                onApply = { updated ->
                    viewModel.updateAutoPaperTradeConfig(updated)
                    showAutoPaperTradeSheet = false
                },
                onDismiss = { showAutoPaperTradeSheet = false }
            )
        }
    }

    state.selectedItem?.let { item ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { viewModel.selectSignal(null) },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            SignalDetailSheetContent(
                item = item,
                liveInstrument = com.example.ui.components.resolveLiveInstrument(
                    symbol = item.signal.symbol,
                    quotesBySymbol = state.quotesBySymbol
                ),
                cavemanGate = state.cavemanGateByKey["signal:${item.signal.id}"],
                aiState = state.selectedAiState,
                aiConnectionStatus = state.aiConnectionStatus,
                onAnalyzeAi = { viewModel.analyzeSignalWithAi(item.signal) },
                onSwitchAiModel = viewModel::switchAiModel,
                onOpenAiSettings = {
                    viewModel.selectSignal(null)
                    onOpenFeedSettings()
                },
                onAccept = { viewModel.acceptSignal(item.signal.id) },
                onDismiss = { viewModel.dismissSignal(item.signal) },
                onToggleSave = { viewModel.toggleSave(item) },
                onCreateOrder = { useT2 ->
                    viewModel.acceptSignal(item.signal.id)
                    viewModel.selectSignal(null)
                    onCreateOrderFromSignal(viewModel.buildPrefilledOrderRoute(item.signal, useTarget2 = useT2))
                },
                onOpenChart = {
                    viewModel.selectSignal(null)
                    onOpenChart(item.signal.symbol, item.signal.timeframe.name)
                }
            )
        }
    }
}

@Composable
private fun SignalAccuracySummaryCard(
    stats: SignalAccuracyStats,
    onClearHistory: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier.fillMaxWidth().testTag("signal_accuracy_card")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("SIGNAL PERFORMANCE & ACCURACY", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = "${String.format(Locale.US, "%.1f", stats.accuracyPercent)}% Win Accuracy (${stats.wins}/${stats.decidedCount} decided)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (stats.accuracyPercent >= 50.0) tradingColors.bullish else tradingColors.amber
                    )
                }
                if (stats.totalResolved > 0) {
                    TextButton(onClick = onClearHistory, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("Clear", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                PriceMetricCell("TARGET 1", stats.t1Hits.toString(), tradingColors.bullish)
                PriceMetricCell("TARGET 2", stats.t2Hits.toString(), tradingColors.bullish)
                PriceMetricCell("STOP LOSS", stats.slHits.toString(), tradingColors.bearish)
                PriceMetricCell("EXPIRED", stats.expiredCount.toString(), MaterialTheme.colorScheme.onSurfaceVariant)
                PriceMetricCell("TOTAL", stats.totalResolved.toString(), MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun InstrumentSignalPerformanceCard(perf: InstrumentSignalPerformance) {
    val tradingColors = LocalTradingColors.current
    val accColor = when {
        perf.decidedCount == 0 -> MaterialTheme.colorScheme.onSurfaceVariant
        perf.accuracyPercent >= 60.0 -> tradingColors.bullish
        perf.accuracyPercent >= 45.0 -> tradingColors.amber
        else -> tradingColors.bearish
    }
    val pnlSign = if (perf.avgPnlPercent >= 0.0) "+" else ""
    val pnlColor = if (perf.avgPnlPercent >= 0.0) tradingColors.bullish else tradingColors.bearish

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("signal_inst_perf_${perf.symbol}"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(perf.symbol, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    SegmentBadge(perf.segment)
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (perf.accuracyPercent >= 50.0) tradingColors.bullishContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = if (perf.decidedCount > 0) {
                            "${String.format(Locale.US, "%.1f", perf.accuracyPercent)}% Acc (${perf.wins}/${perf.decidedCount})"
                        } else {
                            "0 decided"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = accColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                PriceMetricCell("T1", perf.t1Hits.toString(), tradingColors.bullish)
                PriceMetricCell("T2", perf.t2Hits.toString(), tradingColors.bullish)
                PriceMetricCell("SL", perf.slHits.toString(), tradingColors.bearish)
                PriceMetricCell("EXP", perf.expiredCount.toString(), MaterialTheme.colorScheme.onSurfaceVariant)
                PriceMetricCell("AVG P&L", "$pnlSign${String.format(Locale.US, "%.2f", perf.avgPnlPercent)}%", pnlColor)
            }
        }
    }
}

@Composable
private fun SignalRecordCard(record: SignalRecord) {
    val tradingColors = LocalTradingColors.current
    val (outcomeBg, outcomeFg) = when (record.outcome) {
        SignalOutcome.HIT_T1, SignalOutcome.HIT_T2 -> tradingColors.bullishContainer to tradingColors.bullish
        SignalOutcome.HIT_SL -> tradingColors.bearishContainer to tradingColors.bearish
        SignalOutcome.EXPIRED -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val pnlSign = if (record.pnlPercent >= 0) "+" else ""
    val pnlColor = if (record.pnlPercent >= 0) tradingColors.bullish else tradingColors.bearish

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("signal_record_${record.symbol}"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(record.symbol, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    SegmentBadge(record.segment)
                    Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(
                            "${record.strategy.shortLabel} • ${record.timeframe.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Surface(shape = RoundedCornerShape(6.dp), color = outcomeBg) {
                    Text(
                        text = record.outcome.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = outcomeFg,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                PriceMetricCell("ENTRY", RiskMath.formatPrice(record.entryPrice, record.segment), MaterialTheme.colorScheme.onSurface)
                PriceMetricCell("RESOLVED", RiskMath.formatPrice(record.resolvedPrice, record.segment), outcomeFg)
                PriceMetricCell("T1 / T2", "${RiskMath.formatPrice(record.target1, record.segment)} / ${RiskMath.formatPrice(record.target2, record.segment)}", tradingColors.bullish)
                PriceMetricCell("RESULT", "$pnlSign${String.format(Locale.US, "%.2f", record.pnlPercent)}%", pnlColor)
            }
            Text(
                text = "${record.direction.name} • Resolved ${MarketClock.formatIstDate(record.resolvedAtMillis)} ${MarketClock.formatIstTime(record.resolvedAtMillis)} IST",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SignalCard(
    item: SignalUiItem,
    liveInstrument: com.example.domain.model.Instrument?,
    mtfResult: MtfConfluenceResult?,
    vrpBadge: VrpSignalBadge?,
    breadthBadge: BreadthConfluenceBadge?,
    cavemanGate: com.example.domain.caveman.CavemanGateResult?,
    quickRiskQty: Int,
    onClick: () -> Unit,
    onToggleSave: () -> Unit,
    onQuickRiskOrder: () -> Unit,
    onCreateOrder: () -> Unit
) {
    val sig = item.signal
    val tradingColors = LocalTradingColors.current
    val isLong = sig.direction == SignalDirection.LONG
    val entryVal = sig.entryPrice.toDouble()
    val stopVal = sig.stopLoss.toDouble()
    val target1Val = sig.target1.toDouble()
    val liveLtp = liveInstrument?.ltp?.toDouble()
    val referencePrice = liveLtp ?: entryVal
    val stopState = remember(
        sig.id,
        entryVal,
        stopVal,
        item.initialStopLoss,
        target1Val,
        isLong,
        liveLtp,
        item.triggeredAtMillis,
        item.breakEvenAtMillis,
        item.t1ReachedAtMillis,
        item.bestPrice
    ) {
        val nowEvalMs = System.currentTimeMillis()
        SignalStopManager.evaluateMonotonic(
            key = "signal:${sig.id}",
            entry = entryVal,
            currentStop = stopVal,
            initialStop = item.initialStopLoss.toDouble(),
            target1 = target1Val,
            isLong = isLong,
            livePrice = liveLtp,
            nowMillis = nowEvalMs,
            prevTriggeredAtMillis = item.triggeredAtMillis,
            prevBreakEvenAtMillis = item.breakEvenAtMillis,
            prevT1ReachedAtMillis = item.t1ReachedAtMillis,
            prevBestPrice = item.bestPrice?.toDouble(),
            armedAtMillis = item.armedAtMillis,
            canTrigger = com.example.domain.engine.MarketClock.isExchangeOpenForSignals(
                segment = sig.segment,
                nowMillis = nowEvalMs,
                instrumentType = sig.instrumentType
            )
        )
    }

    val progress = remember(entryVal, stopState.effectiveStop, target1Val, referencePrice, isLong) {
        com.example.ui.components.SignalProgressMath.compute(
            entry = entryVal,
            stop = stopState.effectiveStop,
            target = target1Val,
            liveLtp = referencePrice,
            isLong = isLong
        )
    }

    val genMs = item.armedAtMillis
    val ageMins = ((System.currentTimeMillis() - genMs) / 60_000L).coerceAtLeast(0L)
    val ageText = when {
        ageMins < 1L -> "Just now"
        ageMins < 60L -> "${ageMins}m ago"
        ageMins < 1440L -> "${ageMins / 60L}h ${ageMins % 60L}m ago"
        else -> "${ageMins / 1440L}d ago"
    }
    val timingLine = remember(
        item.armedAtMillis,
        stopState.triggeredAtMillis,
        stopState.breakEvenAtMillis
    ) {
        SignalStopManager.formatTimingLine(
            armedAtMillis = item.armedAtMillis,
            triggeredAtMillis = stopState.triggeredAtMillis,
            breakEvenAtMillis = stopState.breakEvenAtMillis
        )
    }
    val validTillText = remember(sig.id, sig.expiresAt, sig.segment, stopState.effectiveStop, isLong) {
        com.example.ui.components.formatValidTillInstant(
            expiresAtMillis = sig.expiresAt?.toEpochMilli(),
            segment = sig.segment,
            stopPrice = stopState.effectiveStop,
            isLong = isLong
        )
    }

    val subtitle = buildString {
        append(liveInstrument?.displayName?.takeIf { it.isNotBlank() } ?: sig.segment.name)
        append(" · ")
        append("${sig.strategy.shortLabel} ${sig.timeframe.label}")
    }
    val thesisHeadline = sig.reasons.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: "${sig.strategy.shortLabel} (${sig.timeframe.label})"
    val convictionPill = buildString {
        append("${item.winProbabilityPercent}% Win")
        if (item.concurringCount >= 2) append(" · ${item.concurringCount}x")
    }
    val baseExtraBadge = when {
        item.sniperConfidenceScore != null -> "Sniper ${item.sniperConfidenceScore}"
        sig.strategy == SignalStrategy.BTST_STBT -> if (isLong) "BTST" else "STBT"
        else -> "${sig.confidence.label} Conf"
    }
    val extraBadge = buildString {
        append(stopState.statusBadge())
        append(" · ")
        append(baseExtraBadge)
        mtfResult?.let { append(" · ${it.label}") }
        vrpBadge?.shortLabel?.takeIf { it != "RV --" }?.let { append(" · $it") }
        breadthBadge?.shortLabel?.takeIf { !it.endsWith("--") }?.let { append(" · $it") }
        cavemanGate?.let { append(" · ${it.badgeLabel}") }
        item.rsiBadgeLabel?.let { append(" · $it") }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("signal_card_${sig.symbol}_${sig.strategy.name.lowercase()}"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Live Price Header + Bookmark
            com.example.ui.components.SignalLivePriceHeader(
                symbol = sig.symbol,
                subtitle = subtitle,
                liveLtpText = RiskMath.formatPrice(
                    java.math.BigDecimal.valueOf(referencePrice),
                    sig.segment
                ),
                dayChangePercent = liveInstrument?.changePercent?.toDouble(),
                isLiveQuote = liveLtp != null,
                direction = if (isLong) 1 else -1,
                trailingContent = {
                    IconButton(
                        onClick = onToggleSave,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("signal_save_${sig.symbol}")
                    ) {
                        Icon(
                            imageVector = if (item.isSaved) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                            contentDescription = if (item.isSaved) "Remove Saved Signal" else "Save Signal",
                            tint = if (item.isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            )

            // 2. Soft Thesis Box + Direction / Win Prob / Max Return + Valid Till
            com.example.ui.components.SignalThesisPanel(
                headline = thesisHeadline,
                direction = if (isLong) 1 else -1,
                convictionLabel = convictionPill,
                maxReturnPct = progress.maxReturnPct,
                validTillText = validTillText,
                extraBadgeText = extraBadge,
                modifier = Modifier.testTag("signal_win_prob_${sig.symbol}")
            )

            // 3. Center-Zero Stop — Entry — Target Live Progress Track
            val secondaryNote = buildString {
                append("T2 ${RiskMath.formatPrice(sig.target2, sig.segment)}")
                append(" · R:R 1:${String.format(Locale.US, "%.1f", sig.riskRewardRatio)}")
                if (stopState.hasStopMoved) {
                    append(" · Orig SL ${RiskMath.formatPrice(item.initialStopLoss, sig.segment)}")
                }
            }
            com.example.ui.components.StopEntryTargetProgressSection(
                metrics = progress,
                stopText = RiskMath.formatPrice(
                    BigDecimal.valueOf(stopState.effectiveStop),
                    sig.segment
                ),
                entryText = RiskMath.formatPrice(sig.entryPrice, sig.segment),
                targetText = RiskMath.formatPrice(sig.target1, sig.segment),
                stopLabel = stopState.stopLabel(),
                secondaryTargetsNote = secondaryNote
            )

            // 4. Armed / Triggered / SL-to-cost IST timing line (same format as Data Dash)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("signal_timing_${sig.symbol}"),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = timingLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // 5. Footer: Status + Age + 1-Tap Risk Order + Ticket button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val statusTag = if (item.userStatus == "ACCEPTED") "Accepted · " else ""
                Text(
                    text = "${statusTag}$ageText",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Button(
                    onClick = onQuickRiskOrder,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLong) tradingColors.bullish else tradingColors.bearish
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("quick_order_signal_${sig.symbol}")
                ) {
                    Text(
                        text = if (quickRiskQty > 0) "1-Tap ($quickRiskQty)" else "1-Tap Risk",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                OutlinedButton(
                    onClick = onCreateOrder,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("create_order_signal_${sig.symbol}")
                ) {
                    Text(
                        text = "Ticket",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun PriceMetricCell(label: String, value: String, valueColor: Color) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoPriceSmall,
            color = valueColor,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun SignalDetailSheetContent(
    item: SignalUiItem,
    liveInstrument: com.example.domain.model.Instrument? = null,
    cavemanGate: com.example.domain.caveman.CavemanGateResult? = null,
    aiState: AiUiState<AiSignalSecondOpinion>,
    aiConnectionStatus: AiConnectionStatus,
    onAnalyzeAi: () -> Unit,
    onSwitchAiModel: (String) -> Unit,
    onOpenAiSettings: () -> Unit,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
    onToggleSave: () -> Unit,
    onCreateOrder: (useTarget2: Boolean) -> Unit,
    onOpenChart: () -> Unit = {}
) {
    val sig: TradeSignal = item.signal
    val tradingColors = LocalTradingColors.current
    val isLong = sig.direction == SignalDirection.LONG
    val dirColor = if (isLong) tradingColors.bullish else tradingColors.bearish
    val stopState = remember(
        sig.id,
        sig.entryPrice,
        sig.stopLoss,
        item.initialStopLoss,
        sig.target1,
        isLong,
        liveInstrument?.ltp,
        item.triggeredAtMillis,
        item.breakEvenAtMillis,
        item.t1ReachedAtMillis,
        item.bestPrice
    ) {
        val nowEvalMs = System.currentTimeMillis()
        SignalStopManager.evaluateMonotonic(
            key = "signal:${sig.id}",
            entry = sig.entryPrice.toDouble(),
            currentStop = sig.stopLoss.toDouble(),
            initialStop = item.initialStopLoss.toDouble(),
            target1 = sig.target1.toDouble(),
            isLong = isLong,
            livePrice = liveInstrument?.ltp?.toDouble(),
            nowMillis = nowEvalMs,
            prevTriggeredAtMillis = item.triggeredAtMillis,
            prevBreakEvenAtMillis = item.breakEvenAtMillis,
            prevT1ReachedAtMillis = item.t1ReachedAtMillis,
            prevBestPrice = item.bestPrice?.toDouble(),
            armedAtMillis = item.armedAtMillis,
            canTrigger = com.example.domain.engine.MarketClock.isExchangeOpenForSignals(
                segment = sig.segment,
                nowMillis = nowEvalMs,
                instrumentType = sig.instrumentType
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(sig.symbol, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    SegmentBadge(sig.segment)
                }
                Text(
                    text = "${sig.strategy.label} • ${sig.timeframe.label} • ${sig.confidence.label} Confidence",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isLong) tradingColors.bullishContainer else tradingColors.bearishContainer
            ) {
                Text(
                    text = sig.direction.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = dirColor,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        cavemanGate?.let { gate ->
            com.example.ui.components.CavemanGateCard(
                gate = gate,
                initiallyExpanded = true,
                testTagPrefix = "signal_detail_caveman_gate"
            )
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, tradingColors.border)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailRow("Advisory Entry", RiskMath.formatPrice(sig.entryPrice, sig.segment), MaterialTheme.colorScheme.onSurface)
                DetailRow(
                    label = stopState.stopLabel("Stop Loss"),
                    value = RiskMath.formatPrice(BigDecimal.valueOf(stopState.effectiveStop), sig.segment),
                    valueColor = when {
                        stopState.isTrailing -> tradingColors.bullish
                        stopState.isStopAtCost -> tradingColors.amber
                        else -> tradingColors.bearish
                    }
                )
                if (stopState.hasStopMoved) {
                    DetailRow("Original SL", RiskMath.formatPrice(item.initialStopLoss, sig.segment), MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DetailRow("Target 1", RiskMath.formatPrice(sig.target1, sig.segment), tradingColors.bullish)
                DetailRow("Target 2", RiskMath.formatPrice(sig.target2, sig.segment), tradingColors.bullish)
                DetailRow("Max Risk:Reward", String.format(Locale.US, "1 : %.2f", sig.riskRewardRatio), MaterialTheme.colorScheme.primary)
                DetailRow("Armed", SignalStopManager.formatIstTimestamp(item.armedAtMillis), MaterialTheme.colorScheme.onSurfaceVariant)
                DetailRow(
                    label = "Triggered",
                    value = stopState.triggeredAtMillis?.let { SignalStopManager.formatIstTimestamp(it) } ?: "Waiting for entry",
                    valueColor = if (stopState.isTriggered) tradingColors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
                )
                stopState.breakEvenAtMillis?.let { beMs ->
                    DetailRow("SL to Cost (50%)", SignalStopManager.formatIstTimestamp(beMs), tradingColors.amber)
                }
                val sheetWinProb = item.winProbabilityPercent
                val sheetProbColor = when {
                    sheetWinProb >= 65 -> tradingColors.bullish
                    sheetWinProb >= 55 -> tradingColors.amber
                    else -> tradingColors.bearish
                }
                DetailRow("Winning Probability", "$sheetWinProb%", sheetProbColor)
                LinearProgressIndicator(
                    progress = { (sheetWinProb / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .testTag("sheet_signal_win_prob_bar"),
                    color = sheetProbColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
                sig.expiresAt?.let { exp ->
                    DetailRow("Valid Until", "${MarketClock.formatIstDate(exp.toEpochMilli())} ${MarketClock.formatIstTime(exp.toEpochMilli())} IST", MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        val ladder = RiskRewardLadder.build(sig.entryPrice.toDouble(), sig.stopLoss.toDouble(), sig.direction)
        if (ladder.isNotEmpty()) {
            Text("RISK : REWARD LADDER", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, tradingColors.border)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val scale = sig.entryPrice.scale().coerceAtLeast(2)
                    ladder.forEach { t ->
                        DetailRow(
                            t.label,
                            RiskMath.formatPrice(BigDecimal.valueOf(t.price).setScale(scale, RoundingMode.HALF_UP), sig.segment),
                            tradingColors.bullish
                        )
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onOpenChart,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sheet_open_chart"),
            shape = RoundedCornerShape(10.dp)
        ) {
            Text("Open Chart & Analysis (${sig.timeframe.label})")
        }

        Text("CONFLUENCE BREAKDOWN", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            sig.reasons.forEach { reason ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = dirColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(reason, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        AiSecondOpinionCard(
            title = "AI Signal Second Opinion",
            subtitle = "Advisory confluence & invalidation check",
            ctaLabel = "Analyze Setup with AI",
            aiState = aiState,
            onAnalyze = onAnalyzeAi,
            ctaTestTag = "ai_analyze_signal_button",
            connectionStatus = aiConnectionStatus,
            onSwitchModel = onSwitchAiModel,
            onOpenAiSettings = onOpenAiSettings
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = onAccept,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (item.userStatus == "ACCEPTED") "Accepted" else "Accept")
            }
            OutlinedButton(
                onClick = onToggleSave,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(
                    if (item.isSaved) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(if (item.isSaved) "Saved" else "Save")
            }
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Dismiss")
            }
        }

        Button(
            onClick = { onCreateOrder(false) },
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("sheet_create_order_from_signal"),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = dirColor,
                contentColor = Color.White
            )
        ) {
            Text(
                text = "Create Order from Signal (Manual Confirm)",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String, valueColor: Color) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MonoPriceMedium, color = valueColor, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SignalsCompactTableRow(
    item: SignalUiItem,
    onClick: () -> Unit,
    onCreateOrder: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val sig = item.signal
    val isLong = sig.direction == SignalDirection.LONG
    val dirColor = if (isLong) tradingColors.bullish else tradingColors.bearish
    val dirBg = if (isLong) tradingColors.bullishContainer else tradingColors.bearishContainer
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("signals_table_row_${sig.id}"),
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
            Column(modifier = Modifier.weight(1.25f)) {
                Text(
                    text = sig.symbol,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${if (isLong) "▲ LONG" else "▼ SHORT"} · ${sig.strategy.shortLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = dirColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Column(modifier = Modifier.weight(0.75f)) {
                Text(
                    text = "${item.winProbabilityPercent}%",
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (item.winProbabilityPercent >= 70) tradingColors.bullish else tradingColors.amber
                )
                Text(
                    text = sig.timeframe.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(modifier = Modifier.weight(1.35f)) {
                Text(
                    text = "E ${RiskMath.formatPrice(sig.entryPrice, sig.segment)}",
                    style = MonoPriceSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "SL ${RiskMath.formatPrice(sig.stopLoss, sig.segment)} · T1 ${RiskMath.formatPrice(sig.target1, sig.segment)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = dirBg,
                border = BorderStroke(1.dp, dirColor.copy(alpha = 0.4f)),
                modifier = Modifier
                    .width(52.dp)
                    .clickable(onClick = onCreateOrder)
                    .testTag("signals_table_order_${sig.id}")
            ) {
                Text(
                    text = if (isLong) "BUY" else "SELL",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = dirColor,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp)
                )
            }
        }
    }
}
