package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.signal.Timeframe
import com.example.domain.workspace.ChartLayoutMode
import com.example.ui.components.InstrumentSearchPickerDialog
import com.example.ui.screens.watchlist.SavedWorkspacesDialog
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale

private val MULTI_CHART_TIMEFRAMES = listOf(
    Timeframe.S5,
    Timeframe.S15,
    Timeframe.M1,
    Timeframe.M5,
    Timeframe.M15,
    Timeframe.M30,
    Timeframe.H1,
    Timeframe.D1
)

/**
 * Phase 6.3 Multi-Chart Layout screen supporting up to [com.example.domain.workspace.WorkspacePolicy.maxConcurrentCharts]
 * concurrent Lightweight Charts WebView cells (default 4 in a 2×2 grid; configurable up to 8).
 *
 * Isolation & surface guarantees:
 * - Each cell creates its OWN independent [PaperPulseBridgeImpl] via `rememberPaperPulseBridge(bridgeId = "multichart_${cell.cellId}")`
 *   inside `key(cell.cellId)` — a JS bridge instance is NEVER shared across cells.
 * - Zero Compose overlays sit on top of any WebView chart surface; compact controls live strictly
 *   ABOVE each cell's [LightweightChartWebView].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MultiChartScreen(
    onBack: () -> Unit,
    onOpenSingleChart: (String) -> Unit,
    viewModel: MultiChartViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showWorkspacesDialog by remember { mutableStateOf(false) }
    var pickerCellId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = state.activeWorkspaceName ?: "Multi-Chart Workspace",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${state.cells.size}/${state.policy.maxConcurrentCharts} concurrent charts • Tap any symbol to search all instruments",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("multichart_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showWorkspacesDialog = true },
                        modifier = Modifier.testTag("multichart_workspaces_button")
                    ) {
                        Icon(Icons.Rounded.Bookmark, contentDescription = "Save or Load Workspace")
                    }
                    IconButton(
                        onClick = viewModel::refreshAllCells,
                        modifier = Modifier.testTag("multichart_refresh_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh all chart cells")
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
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Layout switcher strip + Quick Save button (strictly ABOVE chart grid)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChartLayoutMode.entries.forEach { mode ->
                        val enabled = mode.defaultCellCount <= state.policy.maxConcurrentCharts
                        FilterChip(
                            selected = state.layoutMode == mode,
                            enabled = enabled,
                            onClick = { viewModel.setLayoutMode(mode) },
                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("multichart_layout_${mode.name.lowercase()}")
                        )
                    }
                }
                TextButton(
                    onClick = { showWorkspacesDialog = true },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("multichart_save_workspace_action")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Save,
                        contentDescription = "Save workspace",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Workspaces (${state.savedWorkspaces.size}/${state.policy.maxSavedWorkspaces})", style = MaterialTheme.typography.labelSmall)
                }
            }

            // Grid body: 1 cell, 2 stacked cells, or 2×2 grid of independent WebViews
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("multichart_grid_container")
            ) {
                when (state.layoutMode) {
                    ChartLayoutMode.SINGLE -> {
                        val cell = state.cells.firstOrNull()
                        if (cell != null) {
                            MultiChartCellPane(
                                cell = cell,
                                onOpenSymbolPicker = { pickerCellId = cell.cellId },
                                onSelectTimeframe = { viewModel.selectCellTimeframe(cell.cellId, it) },
                                onFitContent = { viewModel.fitCellContent(cell.cellId) },
                                onOpenFullChart = { onOpenSingleChart(cell.symbol) },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    ChartLayoutMode.SPLIT_2 -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            state.cells.take(2).forEach { cell ->
                                MultiChartCellPane(
                                    cell = cell,
                                    onOpenSymbolPicker = { pickerCellId = cell.cellId },
                                    onSelectTimeframe = { viewModel.selectCellTimeframe(cell.cellId, it) },
                                    onFitContent = { viewModel.fitCellContent(cell.cellId) },
                                    onOpenFullChart = { onOpenSingleChart(cell.symbol) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                )
                            }
                        }
                    }

                    ChartLayoutMode.GRID_2X2 -> {
                        val rows = state.cells.chunked(2)
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rows.forEach { rowCells ->
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    rowCells.forEach { cell ->
                                        MultiChartCellPane(
                                            cell = cell,
                                            onOpenSymbolPicker = { pickerCellId = cell.cellId },
                                            onSelectTimeframe = { viewModel.selectCellTimeframe(cell.cellId, it) },
                                            onFitContent = { viewModel.fitCellContent(cell.cellId) },
                                            onOpenFullChart = { onOpenSingleChart(cell.symbol) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                        )
                                    }
                                    if (rowCells.size == 1) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val activePickerCell = remember(pickerCellId, state.cells) {
        pickerCellId?.let { id -> state.cells.firstOrNull { it.cellId == id } }
    }
    if (activePickerCell != null) {
        val cellIndex = state.cells.indexOfFirst { it.cellId == activePickerCell.cellId }.coerceAtLeast(0) + 1
        InstrumentSearchPickerDialog(
            title = "Search Instrument • Chart $cellIndex",
            instruments = state.availableInstruments,
            selectedSymbol = activePickerCell.symbol,
            liveSearchResults = state.liveSearchResults,
            isLiveSearching = state.isLiveSearching,
            addingToken = state.addingToken,
            onRemoteSearch = viewModel::searchLiveInstruments,
            onSelectInstrument = { inst ->
                viewModel.selectCellSymbol(activePickerCell.cellId, inst.symbol)
                viewModel.clearLiveSearch()
                pickerCellId = null
            },
            onSelectLiveResult = { result ->
                viewModel.selectLiveResultForCell(activePickerCell.cellId, result) {
                    viewModel.clearLiveSearch()
                    pickerCellId = null
                }
            },
            onAddCustomSymbol = { sym, seg ->
                viewModel.addCustomSymbolForCell(activePickerCell.cellId, sym, seg) {
                    viewModel.clearLiveSearch()
                    pickerCellId = null
                }
            },
            onDismiss = {
                viewModel.clearLiveSearch()
                pickerCellId = null
            }
        )
    }

    if (showWorkspacesDialog) {
        SavedWorkspacesDialog(
            workspaces = state.savedWorkspaces,
            maxWorkspaces = state.policy.maxSavedWorkspaces,
            defaultSaveName = state.activeWorkspaceName ?: "${state.layoutMode.label} Setup",
            onSaveWorkspace = { name -> viewModel.saveCurrentWorkspace(name) },
            onLoadWorkspace = { ws ->
                viewModel.loadWorkspace(ws.id)
                showWorkspacesDialog = false
            },
            onDeleteWorkspace = { wsId -> viewModel.deleteWorkspace(wsId) },
            onDismiss = {
                viewModel.clearLiveSearch()
                showWorkspacesDialog = false
            },
            allInstruments = state.availableInstruments,
            initialWorkspaceSymbols = state.cells.map { it.symbol },
            liveSearchResults = state.liveSearchResults,
            isLiveSearching = state.isLiveSearching,
            addingToken = state.addingToken,
            onRemoteSearch = viewModel::searchLiveInstruments,
            onSelectLiveForWorkspace = viewModel::addLiveInstrumentForWorkspace,
            onAddCustomForWorkspace = viewModel::addCustomInstrumentForWorkspace,
            onSaveWorkspaceWithSymbols = { name, syms ->
                viewModel.saveCurrentWorkspace(name, customSymbols = syms)
            }
        )
    }
}

@Composable
private fun MultiChartCellPane(
    cell: MultiChartCellState,
    onOpenSymbolPicker: () -> Unit,
    onSelectTimeframe: (Timeframe) -> Unit,
    onFitContent: () -> Unit,
    onOpenFullChart: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current

    key(cell.cellId) {
        // Strictly one independent JS bridge per cell with a unique ID — NEVER shared across cells.
        val cellBridge = rememberPaperPulseBridge(bridgeId = "multichart_bridge_${cell.cellId}")
        val crosshair by cellBridge.crosshairState.collectAsStateWithLifecycle()

        var tfMenuExpanded by remember { mutableStateOf(false) }

        val lastClose = if (crosshair.hasData) crosshair.close else (cell.candles.lastOrNull()?.close ?: 0.0)
        val isBull = if (crosshair.hasData) crosshair.isBullish else (cell.candles.lastOrNull()?.let { it.close >= it.open } ?: true)

        Surface(
            modifier = modifier.testTag("multichart_cell_${cell.cellId}"),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, tradingColors.border)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Compact control header ABOVE the WebView (zero overlays over chart surface)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        TextButton(
                            onClick = onOpenSymbolPicker,
                            modifier = Modifier.testTag("multichart_symbol_btn_${cell.cellId}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "Search instrument for ${cell.cellId}",
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = cell.symbol,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Rounded.ArrowDropDown,
                                contentDescription = "Choose symbol for ${cell.cellId}",
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        Box {
                            TextButton(
                                onClick = { tfMenuExpanded = true },
                                modifier = Modifier.testTag("multichart_tf_btn_${cell.cellId}")
                            ) {
                                Text(
                                    text = cell.timeframe.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            DropdownMenu(
                                expanded = tfMenuExpanded,
                                onDismissRequest = { tfMenuExpanded = false }
                            ) {
                                MULTI_CHART_TIMEFRAMES.forEach { tf ->
                                    val supported = tf.isSupportedFor(cell.segment)
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (supported) tf.label else "${tf.label} (Crypto only)",
                                                color = if (supported) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                        },
                                        enabled = supported,
                                        onClick = {
                                            tfMenuExpanded = false
                                            onSelectTimeframe(tf)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (lastClose > 0.0) {
                            Text(
                                text = String.format(Locale.US, "%.2f", lastClose),
                                style = MonoPriceSmall,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isBull) tradingColors.bullish else tradingColors.bearish,
                                modifier = Modifier.padding(end = 2.dp)
                            )
                        }
                        IconButton(
                            onClick = onFitContent,
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("multichart_fit_${cell.cellId}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FitScreen,
                                contentDescription = "Fit chart ${cell.symbol}",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        IconButton(
                            onClick = onOpenFullChart,
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("multichart_expand_${cell.cellId}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInFull,
                                contentDescription = "Open full chart for ${cell.symbol}",
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }

                if (cell.isLoading) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                }

                // Pure Lightweight Charts WebView filling remaining cell area — ZERO Compose overlays on top
                LightweightChartWebView(
                    candles = cell.candles,
                    sma20 = cell.sma20,
                    showSma20 = cell.showSma20,
                    showVolume = cell.showVolume,
                    fitContentSignal = cell.fitContentSignal,
                    bridge = cellBridge,
                    webViewTestTag = "multichart_webview_${cell.cellId}",
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }
        }
    }
}
