package com.example.ui.screens.screener

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.screener.CapTier
import com.example.domain.screener.DividendPreset
import com.example.domain.screener.DividendScreenResult
import com.example.domain.screener.FilterStatus
import com.example.domain.screener.FundamentalScreenResult
import com.example.domain.screener.ScreenerFilterResult
import com.example.domain.screener.ScreenerFlag
import com.example.domain.screener.ScreenerFormatters
import com.example.domain.screener.SwingSetupScan
import com.example.domain.screener.SwingSetupTag
import com.example.domain.screener.VcpEvaluation
import com.example.domain.screener.VcpStage
import com.example.ui.theme.LocalTradingColors
import java.util.Locale

private enum class CsvImportTarget { AMFI, FUNDAMENTALS, DIVIDENDS }

/**
 * Standalone, strictly read-only Research Screener screen.
 * Isolated from signals, paper trades, orders, brokers, and alerts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResearchScreenerScreen(
    onBack: () -> Unit,
    viewModel: ResearchScreenerViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingImport by remember { mutableStateOf<CsvImportTarget?>(null) }
    var editingNoteFor by remember { mutableStateOf<Pair<String, String>?>(null) }

    val openCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val target = pendingImport ?: return@rememberLauncherForActivityResult
        pendingImport = null
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull() ?: return@rememberLauncherForActivityResult
        when (target) {
            CsvImportTarget.AMFI -> viewModel.importAmfiCsv(text)
            CsvImportTarget.FUNDAMENTALS -> viewModel.importFundamentalsCsv(text)
            CsvImportTarget.DIVIDENDS -> viewModel.importDividendsCsv(text)
        }
    }

    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeStatusMessage()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Screener", fontWeight = FontWeight.Bold)
                        Text(
                            "Long-term research only",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("screener_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.reloadAll() },
                        modifier = Modifier.testTag("screener_refresh_button")
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Reload CSV data")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Read-only isolation banner
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Outlined.Lock,
                        contentDescription = "Read-only",
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "Read-only • ${state.feedModeLabel} • Missing data is UNKNOWN.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            TabRow(selectedTabIndex = state.selectedTab.ordinal) {
                ScreenerTab.entries.forEach { tab ->
                    Tab(
                        selected = state.selectedTab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        text = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.testTag("screener_tab_${tab.name.lowercase(Locale.ENGLISH)}")
                    )
                }
            }

            if (state.isLoading) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                }
            } else {
                when (state.selectedTab) {
                    ScreenerTab.FUNDAMENTALS -> FundamentalsPane(state, viewModel)
                    ScreenerTab.DIVIDEND -> DividendPane(
                        state = state,
                        viewModel = viewModel,
                        onEditRiskNote = { sym, current -> editingNoteFor = sym to current }
                    )
                    ScreenerTab.CONFIG -> {
                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            item {
                                ResearchScreenerConfigTab(
                                    state = state,
                                    onImportAmfi = {
                                        pendingImport = CsvImportTarget.AMFI
                                        openCsvLauncher.launch(arrayOf("text/*", "text/csv"))
                                    },
                                    onImportFundamentals = {
                                        pendingImport = CsvImportTarget.FUNDAMENTALS
                                        openCsvLauncher.launch(arrayOf("text/*", "text/csv"))
                                    },
                                    onImportDividends = {
                                        pendingImport = CsvImportTarget.DIVIDENDS
                                        openCsvLauncher.launch(arrayOf("text/*", "text/csv"))
                                    },
                                    onSaveConfig = viewModel::updateConfig,
                                    onResetConfig = viewModel::resetConfigDefaults
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingNoteFor?.let { (symbol, initialNote) ->
        var draft by remember(symbol, initialNote) { mutableStateOf(initialNote) }
        AlertDialog(
            onDismissRequest = { editingNoteFor = null },
            title = { Text("Manual Risk Note • $symbol") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text("e.g. concession expiry, ownership change") },
                    minLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("risk_note_input")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.saveRiskNote(symbol, draft)
                        editingNoteFor = null
                    },
                    modifier = Modifier.testTag("save_risk_note_button")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNoteFor = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun FundamentalsPane(
    state: ResearchScreenerUiState,
    viewModel: ResearchScreenerViewModel
) {
    val q = state.searchQuery.trim().lowercase(Locale.ENGLISH)
    val setupCounts = remember(state.fundamentalResults, state.swingScansBySymbol, state.selectedCapTier) {
        val scoped = state.fundamentalResults.filter { state.selectedCapTier == null || it.capTier == state.selectedCapTier }
        SwingSetupTag.entries.associateWith { tag ->
            scoped.count { item ->
                state.swingScansBySymbol[item.symbol.uppercase(Locale.ENGLISH)]?.matches(tag) == true
            }
        }
    }
    val filtered = remember(
        state.fundamentalResults,
        state.swingScansBySymbol,
        state.selectedCapTier,
        state.selectedStatusFilter,
        state.selectedSwingSetup,
        q
    ) {
        state.fundamentalResults.filter { item ->
            val symKey = item.symbol.uppercase(Locale.ENGLISH)
            val scan = state.swingScansBySymbol[symKey]
            (state.selectedCapTier == null || item.capTier == state.selectedCapTier) &&
                (state.selectedStatusFilter == null || item.overallStatus == state.selectedStatusFilter) &&
                (state.selectedSwingSetup == null || scan?.matches(state.selectedSwingSetup) == true) &&
                (q.isEmpty() || item.symbol.lowercase(Locale.ENGLISH).contains(q) ||
                    item.companyName.lowercase(Locale.ENGLISH).contains(q))
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::updateSearchQuery,
                label = { Text("Filter symbol or company") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("screener_search_input")
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.selectedCapTier == null,
                    onClick = { viewModel.selectCapTier(null) },
                    label = { Text("All Tiers") }
                )
                listOf(CapTier.LARGE, CapTier.MID, CapTier.SMALL).forEach { tier ->
                    FilterChip(
                        selected = state.selectedCapTier == tier,
                        onClick = { viewModel.selectCapTier(tier) },
                        label = { Text(tier.label) }
                    )
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.selectedStatusFilter == null,
                    onClick = { viewModel.selectStatusFilter(null) },
                    label = { Text("All Status") }
                )
                listOf(FilterStatus.PASS, FilterStatus.UNKNOWN, FilterStatus.FAIL).forEach { st ->
                    FilterChip(
                        selected = state.selectedStatusFilter == st,
                        onClick = { viewModel.selectStatusFilter(st) },
                        label = { Text(st.label) }
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Swing Scanners (Read-Only)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    if (state.hasBenchmarkRs) "RS vs Nifty 50" else "RS pending / offline",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .testTag("screener_swing_setup_row"),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.selectedSwingSetup == null,
                    onClick = { viewModel.selectSwingSetup(null) },
                    label = { Text("All Setups") },
                    modifier = Modifier.testTag("screener_setup_all")
                )
                SwingSetupTag.entries.forEach { tag ->
                    val count = setupCounts[tag] ?: 0
                    FilterChip(
                        selected = state.selectedSwingSetup == tag,
                        onClick = { viewModel.selectSwingSetup(tag) },
                        label = { Text("${tag.shortLabel} ($count)") },
                        modifier = Modifier.testTag("screener_setup_${tag.name.lowercase(Locale.ENGLISH)}")
                    )
                }
            }
            state.selectedSwingSetup?.let { activeTag ->
                Spacer(Modifier.height(4.dp))
                InfoBanner("${activeTag.label} — ${activeTag.description}")
            }
        }
        items(filtered, key = { it.symbol }) { item ->
            val symKey = item.symbol.uppercase(Locale.ENGLISH)
            val vcp = state.vcpBySymbol[symKey]
            val scan = state.swingScansBySymbol[symKey]
            FundamentalResultCard(item = item, vcp = vcp, scan = scan)
        }
    }
}

@Composable
private fun DividendPane(
    state: ResearchScreenerUiState,
    viewModel: ResearchScreenerViewModel,
    onEditRiskNote: (String, String) -> Unit
) {
    val q = state.searchQuery.trim().lowercase(Locale.ENGLISH)
    val filtered = remember(state.dividendResults, state.selectedStatusFilter, q) {
        state.dividendResults.filter { item ->
            (state.selectedStatusFilter == null || item.overallStatus == state.selectedStatusFilter) &&
                (q.isEmpty() || item.symbol.lowercase(Locale.ENGLISH).contains(q) ||
                    item.companyName.lowercase(Locale.ENGLISH).contains(q))
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                DividendPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = state.selectedDividendPreset == preset,
                        onClick = { viewModel.selectDividendPreset(preset) },
                        label = { Text(preset.label) },
                        modifier = Modifier.testTag("dividend_preset_${preset.name.lowercase(Locale.ENGLISH)}")
                    )
                }
            }
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::updateSearchQuery,
                label = { Text("Filter symbol or company") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("dividend_search_input")
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.selectedStatusFilter == null,
                    onClick = { viewModel.selectStatusFilter(null) },
                    label = { Text("All Status") }
                )
                listOf(FilterStatus.PASS, FilterStatus.UNKNOWN, FilterStatus.FAIL).forEach { st ->
                    FilterChip(
                        selected = state.selectedStatusFilter == st,
                        onClick = { viewModel.selectStatusFilter(st) },
                        label = { Text(st.label) }
                    )
                }
            }
        }
        items(filtered, key = { "${it.preset.name}_${it.symbol}" }) { item ->
            DividendResultCard(
                item = item,
                onEditRiskNote = { onEditRiskNote(item.symbol, item.manualRiskNote) }
            )
        }
    }
}

@Composable
private fun FundamentalResultCard(
    item: FundamentalScreenResult,
    vcp: VcpEvaluation? = null,
    scan: SwingSetupScan? = null
) {
    var expanded by remember(item.symbol) { mutableStateOf(item.symbol == "TCS" || item.symbol == "SHILCTECH") }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable { expanded = !expanded }
                    .testTag("fund_card_${item.symbol.lowercase(Locale.ENGLISH)}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.symbol, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        MetaPill("${item.capTier.label}${item.amfiRank?.let { " #$it" } ?: ""}")
                    }
                    Text(
                        "${item.companyName} • ${item.sector}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusBadge(item.overallStatus)
                    Icon(
                        if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand"
                    )
                }
            }

            Text(
                "Pass ${item.passCount} • Fail ${item.failCount} • Unknown ${item.unknownCount} • ${item.dataDate}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (vcp != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VcpBadge(vcp)
                    Text(
                        vcp.summaryLine,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            val matchedSetups = scan?.matchedResults.orEmpty()
            if (matchedSetups.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    matchedSetups.forEach { res ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = res.tag.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            item.bfsiReviewLabel?.let { label ->
                InfoBanner(label = label)
            }
            item.flags.forEach { flag ->
                FlagBanner(flag)
            }

            if (expanded) {
                if (vcp != null) {
                    HorizontalDivider()
                    VcpDetailBlock(vcp)
                }
                if (scan != null) {
                    SwingScannersDetailBlock(scan)
                }
                HorizontalDivider()
                item.filters.forEach { f -> FilterRow(f) }
            }
        }
    }
}

@Composable
private fun DividendResultCard(
    item: DividendScreenResult,
    onEditRiskNote: () -> Unit
) {
    var expanded by remember(item.symbol, item.preset) { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable { expanded = !expanded }
                    .testTag("div_card_${item.symbol.lowercase(Locale.ENGLISH)}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.symbol, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        MetaPill("${item.consecutiveDividendYears}y streak")
                    }
                    Text(
                        "${item.companyName} • ${item.sector}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusBadge(item.overallStatus)
                    Icon(
                        if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand"
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricCol(
                    "Regular 12M Yield",
                    item.regularDividend12mYieldPct?.let(ScreenerFormatters::formatPercent) ?: "Unknown"
                )
                MetricCol(
                    "Special (Excluded)",
                    item.specialDividend12mDps?.let {
                        val y = item.specialDividend12mYieldPct?.let { pct -> " (${ScreenerFormatters.formatPercent(pct)})" }.orEmpty()
                        "${ScreenerFormatters.formatInrPrice(it)}$y"
                    } ?: "Unknown"
                )
            }

            item.bfsiReviewLabel?.let { label ->
                InfoBanner(label = "Banks/NBFCs: D/E skipped • $label")
            }
            item.flags.forEach { flag ->
                FlagBanner(flag)
            }

            // Manual risk note beside result
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (item.manualRiskNote.isNotBlank()) "Risk note: ${item.manualRiskNote}" else "No manual risk note",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.manualRiskNote.isNotBlank()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onEditRiskNote,
                    modifier = Modifier.testTag("edit_risk_note_${item.symbol.lowercase(Locale.ENGLISH)}")
                ) {
                    Icon(Icons.Outlined.EditNote, contentDescription = "Edit manual risk note")
                }
            }

            if (expanded) {
                HorizontalDivider()
                item.filters.forEach { f -> FilterRow(f) }
            }
        }
    }
}

@Composable
private fun FilterRow(f: ScreenerFilterResult) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(f.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(
                "Target ${f.thresholdLabel} • ${f.source} • ${f.dataDate}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                f.displayValue,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            )
            StatusBadge(f.status, compact = true)
        }
    }
}

@Composable
private fun StatusBadge(status: FilterStatus, compact: Boolean = false) {
    val colors = LocalTradingColors.current
    val (bg, fg) = when (status) {
        FilterStatus.PASS -> colors.bullishContainer to colors.bullish
        FilterStatus.FAIL -> colors.bearishContainer to colors.bearish
        FilterStatus.UNKNOWN -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        FilterStatus.SKIPPED_BFSI -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
        Text(
            text = status.label,
            style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = fg,
            modifier = Modifier.padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun MetaPill(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun InfoBanner(label: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Outlined.Info, contentDescription = "Info", tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}

@Composable
private fun FlagBanner(flag: ScreenerFlag) {
    val bg = Color(0x22F59E0B)
    val fg = Color(0xFFD97706)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Outlined.WarningAmber, contentDescription = "Flag", tint = fg)
            Text(
                "${flag.label} — ${flag.detail}",
                style = MaterialTheme.typography.labelSmall,
                color = fg
            )
        }
    }
}

@Composable
private fun VcpBadge(vcp: VcpEvaluation) {
    val colors = LocalTradingColors.current
    val (bg, fg) = when (vcp.stage) {
        VcpStage.VCP_READY -> colors.bullishContainer to colors.bullish
        VcpStage.FORMING -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        VcpStage.WATCH -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        VcpStage.NO_PATTERN, VcpStage.INSUFFICIENT_DATA ->
            MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val text = if (vcp.stage == VcpStage.INSUFFICIENT_DATA) {
        "VCP: ${vcp.stage.label}"
    } else {
        "VCP ${vcp.score} · ${vcp.stage.label}"
    }
    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun VcpDetailBlock(vcp: VcpEvaluation) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "VCP Contraction Check (Read-Only)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "${vcp.barCount} daily bars",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (vcp.stage == VcpStage.INSUFFICIENT_DATA) {
                Text(
                    vcp.summaryLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val contractionsText = vcp.contractionsPct.joinToString(" → ") {
                    String.format(Locale.ENGLISH, "%.1f%%", it)
                }.ifBlank { "—" }
                val tightnessText = vcp.finalTightnessPct?.let {
                    String.format(Locale.ENGLISH, "%.1f%%", it)
                } ?: "—"
                val volText = vcp.volumeDryUpRatio?.let {
                    String.format(Locale.ENGLISH, "%.2f× avg", it)
                } ?: "—"
                val pivotText = if (vcp.pivotPrice != null) {
                    val dist = vcp.distFromPivotPct?.let {
                        val sign = if (it >= 0.0) "+" else ""
                        " ($sign${String.format(Locale.ENGLISH, "%.1f%%", it)})"
                    }.orEmpty()
                    "${ScreenerFormatters.formatInrPrice(vcp.pivotPrice)}$dist"
                } else {
                    "—"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MetricCol("Contractions", contractionsText)
                    MetricCol("Final Base", tightnessText)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MetricCol("Vol Dry-Up", volText)
                    MetricCol("Trend Template", "${vcp.trendTemplatePassed}/${vcp.trendTemplateTotal}")
                }
                Text(
                    "Pivot (30d high): $pivotText",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SwingScannersDetailBlock(scan: SwingSetupScan) {
    val colors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${scan.results.size} Swing Scanners (${scan.matchedResults.size} matched)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (scan.hasBenchmarkRs) "vs Nifty 50" else "No RS benchmark",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            scan.results.forEach { res ->
                val (bg, fg, statusText) = when {
                    !res.available -> Triple(
                        MaterialTheme.colorScheme.surfaceVariant,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        "NO DATA"
                    )
                    res.matched -> Triple(colors.bullishContainer, colors.bullish, "MATCH")
                    else -> Triple(
                        MaterialTheme.colorScheme.surfaceVariant,
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        "—"
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            res.tag.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            res.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
                        Text(
                            statusText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = fg,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricCol(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
    }
}
