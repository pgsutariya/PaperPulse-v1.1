package com.example.ui.screens.signals.zonex

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.zonex.ZonexCategory
import com.example.domain.zonex.ZonexEvaluationEngine
import com.example.domain.zonex.ZonexFeatureGroup
import com.example.domain.zonex.ZonexHistoricalStatus
import com.example.domain.zonex.ZonexLanguage
import com.example.domain.zonex.ZonexLevel
import com.example.domain.zonex.ZonexMatchDirection
import com.example.domain.zonex.ZonexScannerCatalog
import com.example.domain.zonex.ZonexStudyGuideCatalog
import com.example.domain.zonex.ZonexAssetScope
import com.example.domain.zonex.ZonexTimeframe
import com.example.domain.zonex.ZonexView
import com.example.domain.zonex.ZonexWatchlist
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import com.example.ui.screens.signals.MmcStyleSignalCard
import com.example.ui.screens.signals.UnifiedFilterSearchBar
import com.example.ui.screens.signals.UnifiedLifecycleView
import com.example.ui.screens.signals.UnifiedSignalCardData
import com.example.ui.screens.signals.unifiedTierPerfJournalItems
import com.example.ui.theme.LocalTradingColors

/**
 * Top-level Zonex Scanner Suite integrated cleanly inside Signals -> Zonex.
 * Includes unified Settings & Tools hub, Standard / Pro dual interface,
 * Multi-Session independent tabs, 77-Scanner collapsible launcher, and all 27 features.
 */
@Composable
fun ZonexSignalsTab(
    contentPadding: PaddingValues,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ZonexViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val s = state.session
    val lang = state.persisted.language
    val context = LocalContext.current

    var showSettingsMenu by remember { mutableStateOf(false) }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var showPresetsInWizard by rememberSaveable { mutableStateOf(false) }
    var resultsDirFilter by rememberSaveable { mutableStateOf<ZonexMatchDirection?>(null) }
    var guideQuery by rememberSaveable { mutableStateOf("") }
    var guideCat by rememberSaveable { mutableStateOf(ZonexCategory.ALL) }
    var guideFavOnly by rememberSaveable { mutableStateOf(false) }
    var guideAdvExpanded by rememberSaveable { mutableStateOf(false) }
    var wizardFavOnly by rememberSaveable { mutableStateOf(false) }
    var studyGuideScannerId by rememberSaveable { mutableStateOf<Int?>(null) }
    var dirQuery by rememberSaveable { mutableStateOf("") }
    var dirGroup by rememberSaveable { mutableStateOf(ZonexFeatureGroup.ALL) }
    var histSymbolFilter by rememberSaveable { mutableStateOf("") }
    var histStatusFilter by rememberSaveable { mutableStateOf<ZonexHistoricalStatus?>(null) }
    var sigSubIdx by rememberSaveable { mutableStateOf(0) } // 0=Signals, 1=Open, 2=Tiers, 3=Perf, 4=Journal
    var sigSearch by rememberSaveable { mutableStateOf("") }
    var sigInstrumentFilter by rememberSaveable { mutableStateOf("All Markets") }
    var sigScannerFilter by rememberSaveable { mutableStateOf("All Scanners (77)") }
    var journalSearch by rememberSaveable { mutableStateOf("") }
    var journalOutcomeFilter by rememberSaveable { mutableStateOf("All") }
    val listState = rememberLazyListState()

    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (state.signalItems.isEmpty() && !state.isSignalsScanning) {
            viewModel.runMultiAssetSignalsScan()
        }
    }
    androidx.compose.runtime.LaunchedEffect(s.activeView) {
        listState.scrollToItem(0)
    }

    // Zero-permission SAF document picker for custom CSV/TXT watchlists
    val csvImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()?.let { viewModel.importCustomCsvSymbols(it) }
        }
    }

    val shareCsv: (String, String) -> Unit = { filename, csvContent ->
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, filename)
            putExtra(Intent.EXTRA_TEXT, csvContent)
        }
        runCatching { context.startActivity(Intent.createChooser(sendIntent, "Export $filename")) }
    }

    val instOpts = remember { ZonexAssetScope.entries.map { it.label } }
    val scanOpts = remember { listOf("All Scanners (77)") + ZonexScannerCatalog.allScanners.map { "#${it.id} ${it.shortName}" } }
    val filteredSig = remember(state.signalItems, sigSearch, sigInstrumentFilter, sigScannerFilter) {
        val q = sigSearch.trim()
        val scopeObj = ZonexAssetScope.entries.find { it.label == sigInstrumentFilter } ?: ZonexAssetScope.ALL
        val scanIdNum = sigScannerFilter.removePrefix("#").substringBefore(' ').toIntOrNull()
        state.signalItems.filter { it ->
            val okScope = scopeObj == ZonexAssetScope.ALL || scopeObj in it.scopes
            val okScan = scanIdNum == null || it.result.scannerId == scanIdNum
            val okQ = q.isEmpty() ||
                it.result.symbol.contains(q, true) ||
                it.result.scannerName.contains(q, true) ||
                it.segmentLabel.contains(q, true) ||
                it.instrumentTypeLabel.contains(q, true)
            okScope && okScan && okQ
        }
    }
    val unifiedList = remember(filteredSig) {
        filteredSig.map { item ->
            val r = item.result
            val tp = item.tradePlan
            val tier = when {
                !r.isWideRange && r.rvol >= 1.5 -> "A+ · Compact RVOL"
                !r.isWideRange -> "A · Standard Setup"
                else -> "B · Wide Range"
            }
            UnifiedSignalCardData(
                id = "${r.id}_${r.timestampMillis}",
                symbol = r.symbol,
                marketBadge = "${item.segmentLabel} · ${item.instrumentTypeLabel} · ${r.timeframe.label}",
                isLong = tp.isLong,
                tierLabel = tier,
                scoreText = String.format(java.util.Locale.US, "RVOL %.2f×", r.rvol),
                currencySymbol = tp.currencySymbol,
                currentReturnPct = tp.currentReturnPct,
                progressPct = tp.progressPct,
                entryPrice = tp.entryPrice,
                origSl = tp.origSl,
                trailSl = tp.trailSl,
                trailLabel = tp.trailLabel,
                t1 = tp.t1,
                t2 = tp.t2,
                t3 = tp.t3,
                rrRatio = tp.rrRatio,
                summaryLine = "#${r.scannerId} ${r.scannerName} — ${r.matchReasonStrip}",
                badgePills = listOf(
                    r.rangeTier.badge to !r.isWideRange,
                    item.segmentLabel to true,
                    item.instrumentTypeLabel to true
                ),
                armedIst = tp.armedIst,
                triggeredIst = tp.triggeredIst,
                slToCostIst = tp.slToCostIst,
                closedIst = tp.closedIst,
                validTillIst = tp.validTillIst,
                statusLabel = tp.statusLabel,
                isTriggered = tp.isTriggered,
                isTrailOrCost = tp.isTrailOrCost,
                isClosed = tp.isClosed,
                screenerKey = "#${r.scannerId} ${r.scannerName}"
            )
        }.distinctBy { it.id }
    }
    val openC = remember(unifiedList) { unifiedList.count { !it.isClosed } }
    val closedC = remember(unifiedList) { unifiedList.count { it.isClosed } }
    val subItems = remember(unifiedList.size, openC, closedC) {
        listOf(
            SignalSubTabItem("sig", "Signals", unifiedList.size, "zonex_sig_sub_signals"),
            SignalSubTabItem("open", "Open", openC, "zonex_sig_sub_open"),
            SignalSubTabItem("tiers", "Tiers", 3, "zonex_sig_sub_tiers"),
            SignalSubTabItem("perf", "Performance", if (closedC > 0) closedC else null, "zonex_sig_sub_perf"),
            SignalSubTabItem("jrn", "Journal", closedC, "zonex_sig_sub_journal")
        )
    }

    // Single unified scrollable list so header, tabs, filters, and results all scroll together cleanly.
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .testTag("zonex_main_list"),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Unified Top Header: Title + Standard/Pro toggle + Settings & Tools + Sessions + Module pills
        item(key = "zonex_top_header") {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 2.dp,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (lang == ZonexLanguage.HI) "ज़ोनेक्स स्कैनर सुइट (77)" else "Zonex Scanner Suite (77)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${s.selectedWatchlist.label} · ${s.selectedTimeframe.label} · ${if (s.closedCandleOnly) "Closed Bar" else "Live Bar"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilterChip(
                            selected = s.proMode,
                            onClick = viewModel::toggleProMode,
                            label = { Text(if (s.proMode) "Pro" else "Standard") },
                            modifier = Modifier.testTag("zonex_mode_toggle")
                        )
                        Spacer(Modifier.width(4.dp))
                        Box {
                            IconButton(
                                onClick = { showSettingsMenu = true },
                                modifier = Modifier.testTag("zonex_settings_tools_button")
                            ) {
                                Icon(Icons.Rounded.Settings, contentDescription = "Zonex Settings & Tools")
                            }
                            DropdownMenu(expanded = showSettingsMenu, onDismissRequest = { showSettingsMenu = false }) {
                                Text("⚡ ADVANCE FEATURES", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                                DropdownMenuItem(text = { Text("🎯 Pattern Pullback Monitor") }, onClick = { showSettingsMenu = false; viewModel.navigateTo(ZonexView.PULLBACK_MONITOR) })
                                DropdownMenuItem(text = { Text("⭐ Master Dashboard") }, onClick = { showSettingsMenu = false; viewModel.navigateTo(ZonexView.MASTER_DASHBOARD) })
                                DropdownMenuItem(text = { Text("📊 Multi-Year Backtest") }, onClick = { showSettingsMenu = false; viewModel.navigateTo(ZonexView.BACKTEST) })
                                DropdownMenuItem(text = { Text("📅 Historical Scan Audit") }, onClick = { showSettingsMenu = false; viewModel.navigateTo(ZonexView.HISTORICAL_SCAN) })
                                DropdownMenuItem(text = { Text("★ Saved Scanners") }, onClick = { showSettingsMenu = false; viewModel.navigateTo(ZonexView.SAVED_SCANNERS) })
                                DropdownMenuItem(text = { Text("★ Favourite Snapshots") }, onClick = { showSettingsMenu = false; viewModel.navigateTo(ZonexView.FAVOURITES) })
                                DropdownMenuItem(text = { Text("🔔 Alerts & Schedules") }, onClick = { showSettingsMenu = false; viewModel.navigateTo(ZonexView.ALERTS) })
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("📡 Data Status & Watchlists") }, onClick = { showSettingsMenu = false; viewModel.navigateTo(ZonexView.DATA_STATUS) })
                                DropdownMenuItem(text = { Text("📘 All 77 Scanners Guide") }, onClick = { showSettingsMenu = false; viewModel.navigateTo(ZonexView.ALL_SCANNERS_GUIDE) })
                                DropdownMenuItem(text = { Text("✨ Feature Directory (27)") }, onClick = { showSettingsMenu = false; viewModel.navigateTo(ZonexView.DIRECTORY) })
                                HorizontalDivider()
                                Text("Language / भाषा", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                                ZonexLanguage.entries.forEach { l ->
                                    DropdownMenuItem(
                                        text = { Text((if (lang == l) "✓ " else "") + l.label) },
                                        onClick = { viewModel.setLanguage(l); showSettingsMenu = false }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text((if (state.persisted.uiGuideEnabled) "✓ " else "") + "💡 UI Guide Hints") },
                                    onClick = { viewModel.setUiGuideEnabled(!state.persisted.uiGuideEnabled); showSettingsMenu = false }
                                )
                            }
                        }
                    }

                    // Multi-Session Independent Tab Strip
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        state.sessions.forEachIndexed { idx, tab ->
                            FilterChip(
                                selected = idx == state.activeSessionIndex,
                                onClick = { viewModel.selectSessionTab(idx) },
                                label = { Text(tab.title, maxLines = 1) },
                                trailingIcon = if (state.sessions.size > 1) {
                                    {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = "Close tab",
                                            modifier = Modifier.size(16.dp).clickable { viewModel.closeSessionTab(idx) }
                                        )
                                    }
                                } else null
                            )
                        }
                        IconButton(
                            onClick = { viewModel.openNewSessionTab(cloneCurrent = true) },
                            modifier = Modifier.testTag("zonex_new_session_tab")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Open new parallel session tab")
                        }
                    }

                    // Primary module navigation pills
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            ZonexView.SIGNALS to "Signals (${state.signalItems.size})",
                            ZonexView.HOME to "Home",
                            ZonexView.WIZARD to "77 Scanners",
                            ZonexView.RESULTS to "Results (${s.scanResults.size})",
                            ZonexView.PULLBACK_MONITOR to "Pullback",
                            ZonexView.MASTER_DASHBOARD to "Master",
                            ZonexView.BACKTEST to "Backtest",
                            ZonexView.HISTORICAL_SCAN to "History",
                            ZonexView.SAVED_SCANNERS to "★ Saved",
                            ZonexView.FAVOURITES to "★ Favs (${state.persisted.favouriteSnapshots.size})"
                        ).forEach { (view, lbl) ->
                            FilterChip(
                                selected = s.activeView == view,
                                onClick = { viewModel.navigateTo(view) },
                                label = { Text(lbl, maxLines = 1) },
                                modifier = Modifier.testTag("zonex_nav_${view.name.lowercase()}")
                            )
                        }
                    }

                    state.statusMessage?.let { msg ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth().clickable { viewModel.clearStatusMessage() }
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        if (s.activeView == ZonexView.SIGNALS) {
            item(key = "zonex_sig_subtabs") {
                SignalSubTabBar(
                    items = subItems,
                    selectedIndex = sigSubIdx,
                    onSelect = { sigSubIdx = it }
                )
            }
            item(key = "zonex_sig_filters") {
                UnifiedFilterSearchBar(
                    searchQuery = sigSearch,
                    onSearchChange = { sigSearch = it },
                    instrumentOptions = instOpts,
                    selectedInstrument = sigInstrumentFilter,
                    onSelectInstrument = { sigInstrumentFilter = it },
                    screenerOptions = scanOpts,
                    selectedScreener = sigScannerFilter,
                    onSelectScreener = { sigScannerFilter = it },
                    searchPlaceholder = "Search symbol, NSE/BSE/MCX/Crypto/FX…",
                    testTagPrefix = "zonex_sig"
                )
            }
            item(key = "zonex_sig_scan_row") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (state.isSignalsScanning) "Scanning all markets…" else "Scanned ${state.signalsScannedCount} instruments · Entry/SL/T1–T3",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = { viewModel.runMultiAssetSignalsScan() },
                            enabled = !state.isSignalsScanning,
                            modifier = Modifier.testTag("zonex_rescan_all_btn")
                        ) {
                            Text(if (state.isSignalsScanning) "Scanning…" else "Scan All")
                        }
                    }
                    if (state.isSignalsScanning) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            when (sigSubIdx) {
                0 -> {
                    if (unifiedList.isEmpty() && !state.isSignalsScanning) {
                        item(key = "zonex_sig_empty") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("No Matching Zonex Signals", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text("Try switching Instrument to All Markets or tapping Scan All.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    } else {
                        items(unifiedList, key = { it.id }) { card ->
                            MmcStyleSignalCard(
                                data = card,
                                onOpenChart = { onOpenChart(card.symbol, s.selectedTimeframe.label) }
                            )
                        }
                    }
                }
                1 -> unifiedTierPerfJournalItems(
                    mode = UnifiedLifecycleView.OPEN,
                    items = unifiedList,
                    journalSearch = journalSearch,
                    onJournalSearchChange = { journalSearch = it },
                    outcomeFilter = journalOutcomeFilter,
                    onOutcomeFilterChange = { journalOutcomeFilter = it },
                    onOpenChart = { onOpenChart(it.symbol, s.selectedTimeframe.label) }
                )
                2 -> unifiedTierPerfJournalItems(
                    mode = UnifiedLifecycleView.TIERS,
                    items = unifiedList,
                    journalSearch = journalSearch,
                    onJournalSearchChange = { journalSearch = it },
                    outcomeFilter = journalOutcomeFilter,
                    onOutcomeFilterChange = { journalOutcomeFilter = it },
                    onOpenChart = { onOpenChart(it.symbol, s.selectedTimeframe.label) }
                )
                3 -> unifiedTierPerfJournalItems(
                    mode = UnifiedLifecycleView.PERFORMANCE,
                    items = unifiedList,
                    journalSearch = journalSearch,
                    onJournalSearchChange = { journalSearch = it },
                    outcomeFilter = journalOutcomeFilter,
                    onOutcomeFilterChange = { journalOutcomeFilter = it },
                    onOpenChart = { onOpenChart(it.symbol, s.selectedTimeframe.label) }
                )
                else -> unifiedTierPerfJournalItems(
                    mode = UnifiedLifecycleView.JOURNAL,
                    items = unifiedList,
                    journalSearch = journalSearch,
                    onJournalSearchChange = { journalSearch = it },
                    outcomeFilter = journalOutcomeFilter,
                    onOutcomeFilterChange = { journalOutcomeFilter = it },
                    onOpenChart = { onOpenChart(it.symbol, s.selectedTimeframe.label) }
                )
            }
        } else {
            if (state.persisted.uiGuideEnabled) {
                item(key = "ui_guide_banner") {
                    Surface(shape = RoundedCornerShape(10.dp), color = LocalTradingColors.current.amberContainer) {
                        Text(
                            "💡 UI Guide: Pick any scanner in '77 Scanners', tune Strict/Moderate/Relaxed/★ Custom rules with the Live Diagram, then tap 'Run Scan'. Toggle 'Closed Bar' to avoid unfinished candle noise.",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalTradingColors.current.amber,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }

            when (s.activeView) {
                ZonexView.SIGNALS -> Unit
                ZonexView.HOME -> zonexHomeItems(lang, viewModel)
                ZonexView.WIZARD -> zonexWizardItems(
                    state = state,
                    viewModel = viewModel,
                    advancedExpanded = advancedExpanded,
                    onToggleAdvanced = { advancedExpanded = !advancedExpanded },
                    showPresets = showPresetsInWizard,
                    onTogglePresets = { showPresetsInWizard = !showPresetsInWizard },
                    favouritesOnly = wizardFavOnly,
                    onToggleFavouritesOnly = { wizardFavOnly = !wizardFavOnly },
                    onOpenStudyGuide = { studyGuideScannerId = it }
                )
                ZonexView.RESULTS -> zonexResultsItems(
                    state = state,
                    viewModel = viewModel,
                    dirFilter = resultsDirFilter,
                    onDirFilterChange = { resultsDirFilter = it },
                    onOpenStudyGuide = { studyGuideScannerId = it },
                    onOpenChart = onOpenChart,
                    onExportCsv = shareCsv
                )
                ZonexView.PULLBACK_MONITOR -> zonexPullbackMonitorItems(state, viewModel, shareCsv)
                ZonexView.MASTER_DASHBOARD -> zonexMasterDashboardItems(state, viewModel, shareCsv)
                ZonexView.BACKTEST -> zonexBacktestItems(state, viewModel, shareCsv)
                ZonexView.HISTORICAL_SCAN -> zonexHistoricalScanItems(
                    state, viewModel, histSymbolFilter, { histSymbolFilter = it },
                    histStatusFilter, { histStatusFilter = it }, shareCsv
                )
                ZonexView.SAVED_SCANNERS -> zonexSavedScannersItems(state, viewModel)
                ZonexView.FAVOURITES -> zonexFavouritesItems(state, viewModel, onOpenChart, shareCsv)
                ZonexView.ALERTS -> zonexAlertsItems(state, viewModel)
                ZonexView.DATA_STATUS -> zonexDataStatusItems(state, viewModel) {
                    csvImportLauncher.launch(arrayOf("text/*", "application/vnd.ms-excel"))
                }
                ZonexView.ALL_SCANNERS_GUIDE -> zonexAllScannersGuideItems(
                    lang = lang,
                    query = guideQuery,
                    onQueryChange = { guideQuery = it },
                    selectedCategory = guideCat,
                    onCategoryChange = { guideCat = it },
                    favouriteScannerIds = state.persisted.favouriteScannerIds,
                    favouritesOnly = guideFavOnly,
                    onToggleFavouritesOnly = { guideFavOnly = !guideFavOnly },
                    advancedExpanded = guideAdvExpanded,
                    onToggleAdvanced = { guideAdvExpanded = !guideAdvExpanded },
                    onToggleFavouriteScanner = viewModel::toggleFavouriteScanner,
                    onOpenStudyGuide = { studyGuideScannerId = it },
                    onLaunchScanner = { scId ->
                        viewModel.selectScanner(scId)
                        viewModel.navigateTo(ZonexView.WIZARD)
                    }
                )
                ZonexView.DIRECTORY -> zonexDirectoryItems(
                    lang, dirQuery, { dirQuery = it }, dirGroup, { dirGroup = it }, viewModel::navigateTo
                )
            }
        }
    }

    if (state.showViewLarge) {
        ZonexViewLargeDialog(
            items = state.viewLargeItems,
            currentIndex = state.viewLargeIndex,
            onPrev = { viewModel.stepViewLarge(-1) },
            onNext = { viewModel.stepViewLarge(1) },
            onDismiss = viewModel::closeViewLarge,
            onOpenInAppChart = onOpenChart
        )
    }

    studyGuideScannerId?.let { scId ->
        ZonexStudyGuideDialog(
            scannerId = scId,
            lang = lang,
            isFavourite = scId in state.persisted.favouriteScannerIds,
            onToggleFavourite = { viewModel.toggleFavouriteScanner(scId) },
            onOpenInWizard = {
                viewModel.selectScanner(scId)
                viewModel.navigateTo(ZonexView.WIZARD)
                studyGuideScannerId = null
            },
            onDismiss = { studyGuideScannerId = null }
        )
    }
}

private fun LazyListScope.zonexHomeItems(
    lang: ZonexLanguage,
    viewModel: ZonexViewModel
) {
    val cards = listOf(
        Triple("🎯 Pattern Pullback Monitor", "Retracement Math · Base Intact", ZonexView.PULLBACK_MONITOR),
        Triple("📊 Multi-Year Historical Backtest", "Step-Extension R · Matrix · Charts", ZonexView.BACKTEST),
        Triple("⭐ Master Dashboard", "Multi-Scanner Match Hub", ZonexView.MASTER_DASHBOARD),
        Triple("📅 Historical Scan Audit", "Date Range · Crossed / Broken", ZonexView.HISTORICAL_SCAN),
        Triple("🔍 77 Visual Scanners", "5 Categories · 9 NSE Timeframes", ZonexView.WIZARD),
        Triple("★ Saved & Favourites", "1-Click Sync · In-Place Modify", ZonexView.SAVED_SCANNERS),
        Triple("🔔 Alerts & Schedules", "EOD + Live Periodic + Candle-Close", ZonexView.ALERTS),
        Triple("📡 Data Status & Directory", "Freshness Cache · CSV · 27 Features", ZonexView.DIRECTORY)
    )
    item(key = "home_intro") {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (lang == ZonexLanguage.HI) "Key Features & Quick Launch — ज़ोनेक्स" else "Key Features & Quick Launch — Zonex",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "77 Scanners · 9 NSE IST Timeframes (3m, 5m, 15m, 25m, 60m, 75m, 125m, 1D, 1W) · Closed-Candle Gate · 27 Full Features",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.navigateTo(ZonexView.WIZARD) }, modifier = Modifier.weight(1f)) {
                        Text("Start 4-Step Scan →", maxLines = 1, style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = { viewModel.navigateTo(ZonexView.DIRECTORY) }) {
                        Text("All 27 Features", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
    items(cards, key = { it.first }) { (title, sub, target) ->
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().clickable { viewModel.navigateTo(target) }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Open →", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun LazyListScope.zonexWizardItems(
    state: ZonexUiState,
    viewModel: ZonexViewModel,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    showPresets: Boolean,
    onTogglePresets: () -> Unit,
    favouritesOnly: Boolean,
    onToggleFavouritesOnly: () -> Unit,
    onOpenStudyGuide: (Int) -> Unit
) {
    val s = state.session
    val lang = state.persisted.language
    val favScannerIds = state.persisted.favouriteScannerIds
    val selectedScanner = ZonexScannerCatalog.byId(s.selectedScannerId)
    val baseMatching = ZonexScannerCatalog.filterBy(s.selectedCategory, s.selectedLevelFilter, s.scannerSearch)
    val allMatching = if (favouritesOnly) baseMatching.filter { it.id in favScannerIds } else baseMatching
    val basicList = allMatching.filter { it.level == ZonexLevel.BASIC }
    val advList = allMatching.filter { it.level == ZonexLevel.ADVANCED }

    // Step 1 & 2 Controls (Watchlist + 9 NSE Timeframes + Closed-Candle Gate + Run)
    item(key = "wiz_controls") {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (s.proMode) "⚡ Pro Power Dashboard — Selected: #${selectedScanner.id} ${selectedScanner.shortName}"
                    else "4-Step Scan Wizard — #${selectedScanner.id} ${selectedScanner.shortName}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ZonexWatchlist.entries.forEach { wl ->
                        FilterChip(selected = s.selectedWatchlist == wl, onClick = { viewModel.selectWatchlist(wl) }, label = { Text(wl.label) })
                    }
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ZonexTimeframe.entries.forEach { tf ->
                        FilterChip(selected = s.selectedTimeframe == tf, onClick = { viewModel.selectTimeframe(tf) }, label = { Text(tf.label) })
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Closed-Candle Gate (Avoid Live Noise)", style = MaterialTheme.typography.labelSmall)
                    Switch(checked = s.closedCandleOnly, onCheckedChange = viewModel::setClosedCandleOnly)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.runActiveScan(recentWindow = 1) },
                        modifier = Modifier.weight(1.3f).testTag("zonex_run_scan_button")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Run Scan")
                    }
                    OutlinedButton(onClick = onTogglePresets, modifier = Modifier.weight(1f)) {
                        Text(if (showPresets || s.proMode) "Hide Rules" else "Rules / ★")
                    }
                    OutlinedButton(onClick = { onOpenStudyGuide(selectedScanner.id) }) {
                        Text("📖", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = { viewModel.saveCurrentScan() }) {
                        Icon(Icons.Rounded.Star, contentDescription = "Save Scan", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }

    // Live Presets & Custom Rule Editor (Always shown in Pro Mode or toggled in Standard)
    if (showPresets || s.proMode) {
        item(key = "wiz_presets_editor") {
            ZonexPresetsComparisonEditor(
                scanner = selectedScanner,
                selectedPreset = s.selectedPreset,
                savedCustom = state.persisted.customRulesByScanner[selectedScanner.id],
                onSelectPreset = viewModel::selectPreset,
                onSaveCustomRule = { params -> viewModel.saveCustomRule(selectedScanner.id, params) }
            )
        }
    }

    // Category Pills + Basic/Advanced + Search
    item(key = "wiz_search_bar") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = favouritesOnly,
                    onClick = onToggleFavouritesOnly,
                    label = { Text("★ Fav (${favScannerIds.size})") },
                    modifier = Modifier.testTag("zonex_wiz_fav_filter")
                )
                ZonexCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = !favouritesOnly && s.selectedCategory == cat,
                        onClick = {
                            if (favouritesOnly) onToggleFavouritesOnly()
                            viewModel.setCategory(cat)
                        },
                        label = { Text("${cat.label} (${ZonexScannerCatalog.countFor(cat)})") },
                        modifier = Modifier.testTag("zonex_cat_${cat.name.lowercase()}")
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = s.selectedLevelFilter == null, onClick = { viewModel.setLevelFilter(null) }, label = { Text("All (${allMatching.size})") })
                FilterChip(selected = s.selectedLevelFilter == ZonexLevel.BASIC, onClick = { viewModel.setLevelFilter(ZonexLevel.BASIC) }, label = { Text("Basic (${basicList.size})") })
                FilterChip(selected = s.selectedLevelFilter == ZonexLevel.ADVANCED, onClick = { viewModel.setLevelFilter(ZonexLevel.ADVANCED) }, label = { Text("Advanced (${advList.size})") })
            }
            OutlinedTextField(
                value = s.scannerSearch,
                onValueChange = viewModel::setScannerSearch,
                placeholder = { Text("Search 77 scanners (Hammer, VCP, Sweep, ORB…)") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("zonex_scanner_search")
            )
        }
    }

    // Basic Scanners (10)
    if (basicList.isNotEmpty()) {
        item(key = "hdr_basic") {
            Text("Basic Scanners (${basicList.size})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
        items(basicList, key = { "sc_${it.id}" }) { sc ->
            ZonexScannerRowCard(
                sc = sc,
                selected = sc.id == s.selectedScannerId,
                isFavourite = sc.id in favScannerIds,
                lang = lang,
                onSelect = { viewModel.selectScanner(sc.id) },
                onToggleFav = { viewModel.toggleFavouriteScanner(sc.id) },
                onOpenStudyGuide = { onOpenStudyGuide(sc.id) },
                onQuickScan = {
                    viewModel.selectScanner(sc.id)
                    viewModel.runActiveScan(recentWindow = 1)
                }
            )
        }
    }

    // Collapsible Advanced Scanners (67)
    if (advList.isNotEmpty()) {
        val openAdv = advancedExpanded || favouritesOnly || s.scannerSearch.isNotBlank() || s.selectedLevelFilter == ZonexLevel.ADVANCED
        item(key = "hdr_adv_toggle") {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth().clickable { onToggleAdvanced() }.testTag("zonex_adv_accordion")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "⚡ Advanced Scanners (${advList.size}) — ${if (openAdv) "Collapse" else "Tap to Expand"}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Icon(if (openAdv) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
                }
            }
        }
        if (openAdv) {
            items(advList, key = { "sc_adv_${it.id}" }) { sc ->
                ZonexScannerRowCard(
                    sc = sc,
                    selected = sc.id == s.selectedScannerId,
                    isFavourite = sc.id in favScannerIds,
                    lang = lang,
                    onSelect = { viewModel.selectScanner(sc.id) },
                    onToggleFav = { viewModel.toggleFavouriteScanner(sc.id) },
                    onOpenStudyGuide = { onOpenStudyGuide(sc.id) },
                    onQuickScan = {
                        viewModel.selectScanner(sc.id)
                        viewModel.runActiveScan(recentWindow = 1)
                    }
                )
            }
        }
    }
}

@Composable
private fun ZonexScannerRowCard(
    sc: com.example.domain.zonex.ZonexScannerDef,
    selected: Boolean,
    isFavourite: Boolean,
    lang: ZonexLanguage,
    onSelect: () -> Unit,
    onToggleFav: () -> Unit,
    onOpenStudyGuide: () -> Unit,
    onQuickScan: () -> Unit
) {
    val guide = remember(sc.id) { ZonexStudyGuideCatalog.forScanner(sc.id) }
    val trading = LocalTradingColors.current
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable { onSelect() }
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("#${sc.id} ${sc.name}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                        Text(sc.setupTag, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
                IconButton(
                    onClick = onToggleFav,
                    modifier = Modifier.testTag("zonex_wiz_fav_${sc.id}")
                ) {
                    Icon(
                        imageVector = if (isFavourite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (isFavourite) "Remove from favourite scanners" else "Add to favourite scanners",
                        tint = if (isFavourite) trading.amber else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (lang != ZonexLanguage.HI) {
                Text(guide.setupOverview, style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (lang != ZonexLanguage.EN) {
                Text(sc.hindiSummary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            ZonexSetupDiagram(sc.diagramType, guide.diagramTopLabel, guide.diagramBottomLabel, modifier = Modifier.fillMaxWidth())
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = onOpenStudyGuide,
                    modifier = Modifier.weight(1.1f).testTag("zonex_wiz_guide_${sc.id}")
                ) {
                    Text("📖 Study Guide", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                Button(onClick = onQuickScan, modifier = Modifier.weight(0.9f).testTag("zonex_quick_run_${sc.id}")) {
                    Text("Scan", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }
}

private fun LazyListScope.zonexResultsItems(
    state: ZonexUiState,
    viewModel: ZonexViewModel,
    dirFilter: ZonexMatchDirection?,
    onDirFilterChange: (ZonexMatchDirection?) -> Unit,
    onOpenStudyGuide: (Int) -> Unit,
    onOpenChart: (String, String) -> Unit,
    onExportCsv: (String, String) -> Unit
) {
    val s = state.session
    val favIds = state.persisted.favouriteSnapshots.map { it.result.id }.toSet()
    val filtered = s.scanResults.filter { r ->
        (dirFilter == null || r.direction == dirFilter) &&
            (s.showWideRangeCards || !r.isWideRange)
    }

    item(key = "res_toolbar") {
        val sc = ZonexScannerCatalog.byId(s.selectedScannerId)
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("#${sc.id} ${sc.shortName} · ${s.selectedTimeframe.label} · ${s.scannedSymbolCount} scanned", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if (s.isScanning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = dirFilter == null, onClick = { onDirFilterChange(null) }, label = { Text("All (${s.scanResults.size})") })
                    FilterChip(
                        selected = dirFilter == ZonexMatchDirection.BULLISH,
                        onClick = { onDirFilterChange(ZonexMatchDirection.BULLISH) },
                        label = { Text("Bull (${s.scanResults.count { it.direction == ZonexMatchDirection.BULLISH }})") }
                    )
                    FilterChip(
                        selected = dirFilter == ZonexMatchDirection.BEARISH,
                        onClick = { onDirFilterChange(ZonexMatchDirection.BEARISH) },
                        label = { Text("Bear (${s.scanResults.count { it.direction == ZonexMatchDirection.BEARISH }})") }
                    )
                    FilterChip(
                        selected = s.showWideRangeCards,
                        onClick = viewModel::toggleWideRangeCards,
                        label = { Text("Wide-Range") }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = { viewModel.runActiveScan(recentWindow = s.recentWindowUsed) }, modifier = Modifier.weight(1f)) {
                        Text("Rescan", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = { onOpenStudyGuide(sc.id) }) {
                        Text("📖 Guide", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = { viewModel.saveCurrentScan() }, modifier = Modifier.weight(1f)) {
                        Text("★ Save", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = { onExportCsv("zonex_${sc.id}_${s.selectedTimeframe.code}.csv", ZonexEvaluationEngine.exportResultsCsv(filtered)) },
                        enabled = filtered.isNotEmpty()
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = "Export CSV", modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }

    if (!s.isScanning && filtered.isEmpty()) {
        item(key = "res_zero_recovery") {
            ZonexZeroMatchRecoveryBox(
                timeframe = s.selectedTimeframe,
                onCheckLast15 = { viewModel.runActiveScan(recentWindow = 15) },
                onCheckLast30 = { viewModel.runActiveScan(recentWindow = 30) },
                onSwitchRelaxed = { viewModel.runActiveScan(recentWindow = 1, overridePreset = com.example.domain.zonex.ZonexPreset.RELAXED) },
                onOpenBacktest = { viewModel.navigateTo(ZonexView.BACKTEST) }
            )
        }
    }

    items(filtered, key = { it.id }) { res ->
        ZonexMatchCard(
            result = res,
            isFavourite = res.id in favIds,
            onToggleFav = { viewModel.toggleFavourite(res) },
            onViewLarge = { viewModel.openViewLarge(filtered, filtered.indexOf(res)) },
            onOpenInAppChart = onOpenChart
        )
    }
}
