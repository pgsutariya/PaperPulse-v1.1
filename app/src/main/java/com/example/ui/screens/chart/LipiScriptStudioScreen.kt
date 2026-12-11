package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.core.graphics.toColorInt
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.chart.DrawingToolType
import com.example.domain.indicators.ChainedTransformType
import com.example.domain.indicators.ExpandedIndicatorLibrary
import com.example.domain.indicators.IndicatorCategory
import com.example.domain.scripting.LipiScriptEngine
import com.example.domain.signal.Timeframe
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

/**
 * Lipi Script Studio, 32+ Indicator Library & Indicator-on-Indicator Composer, and Chart Drawing Tools manager.
 *
 * Plots and drawings authored here sync directly to the GoCharting Open-Source Chart WebView
 * (with zero Compose overlays over any chart WebView surface).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LipiScriptStudioScreen(
    onBack: () -> Unit,
    onOpenGoCharting: (String) -> Unit,
    viewModel: LipiScriptStudioViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Lipi Script & Indicators",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${state.selectedSymbol} • ${state.selectedTimeframe.label} • ${state.candles.size} bars",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("lipi_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = { onOpenGoCharting(state.selectedSymbol) },
                        modifier = Modifier.testTag("lipi_open_gocharting_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open in GoCharting OSS", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("GoCharting")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
        ) {
            var showLipiSymbolPicker by remember { mutableStateOf(false) }
            // Symbol & Timeframe selector strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AssistChip(
                    onClick = { showLipiSymbolPicker = true },
                    label = { Text("Search All", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("lipi_search_all_instruments_button")
                )
                val quickSyms = remember(state.instruments, state.selectedSymbol) {
                    val base = state.instruments.take(8).map { it.symbol }
                        .ifEmpty { listOf("RELIANCE", "TCS", "HDFCBANK", "NIFTY", "BTCUSDT") }
                    if (state.selectedSymbol in base) base else listOf(state.selectedSymbol) + base
                }
                quickSyms.forEach { sym ->
                    FilterChip(
                        selected = state.selectedSymbol == sym,
                        onClick = { viewModel.selectSymbol(sym) },
                        label = { Text(sym, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            if (showLipiSymbolPicker) {
                com.example.ui.components.InstrumentSearchPickerDialog(
                    title = "Select Instrument for Lipi Script",
                    instruments = state.instruments,
                    selectedSymbol = state.selectedSymbol,
                    onSelectInstrument = { inst ->
                        viewModel.selectSymbol(inst.symbol)
                        showLipiSymbolPicker = false
                    },
                    onDismiss = { showLipiSymbolPicker = false }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(Timeframe.M1, Timeframe.M5, Timeframe.M15, Timeframe.H1, Timeframe.D1).forEach { tf ->
                    FilterChip(
                        selected = state.selectedTimeframe == tf,
                        onClick = { viewModel.selectTimeframe(tf) },
                        label = { Text(tf.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            PrimaryTabRow(
                selectedTabIndex = state.activeTab.ordinal,
                containerColor = MaterialTheme.colorScheme.background
            ) {
                LipiStudioTab.entries.forEach { tab ->
                    Tab(
                        selected = state.activeTab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        text = { Text(tab.label, style = MaterialTheme.typography.labelMedium) },
                        modifier = Modifier.testTag("lipi_tab_${tab.name.lowercase()}")
                    )
                }
            }

            when (state.activeTab) {
                LipiStudioTab.SCRIPT -> LipiEditorTab(
                    state = state,
                    onSourceChange = viewModel::updateScriptSource,
                    onApplyTemplate = viewModel::applyTemplate,
                    onRunScript = viewModel::runScript,
                    onOpenGoCharting = { onOpenGoCharting(state.selectedSymbol) },
                    modifier = Modifier.weight(1f)
                )
                LipiStudioTab.INDICATORS -> ExpandedIndicatorsAndIoiTab(
                    state = state,
                    onSelectCategory = viewModel::selectCategory,
                    onSelectBaseIndicator = viewModel::selectBaseIndicator,
                    onUpdateIoi = viewModel::updateIoiParams,
                    modifier = Modifier.weight(1f)
                )
                LipiStudioTab.DRAWINGS -> DrawingToolsTab(
                    state = state,
                    onAddDrawing = viewModel::addDrawing,
                    onRemoveDrawing = viewModel::removeDrawing,
                    onClearDrawings = viewModel::clearDrawings,
                    onOpenGoCharting = { onOpenGoCharting(state.selectedSymbol) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun LipiEditorTab(
    state: LipiStudioUiState,
    onSourceChange: (String) -> Unit,
    onApplyTemplate: (com.example.domain.scripting.LipiScriptTemplate) -> Unit,
    onRunScript: () -> Unit,
    onOpenGoCharting: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val result = state.executionResult

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("lipi_editor_tab"),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LipiScriptEngine.TEMPLATES.forEach { tpl ->
                    FilterChip(
                        selected = state.scriptSource.trim() == tpl.source.trim(),
                        onClick = { onApplyTemplate(tpl) },
                        label = { Text(tpl.name, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("lipi_tpl_${tpl.id}")
                    )
                }
            }
        }

        item {
            OutlinedTextField(
                value = state.scriptSource,
                onValueChange = onSourceChange,
                label = { Text("Lipi Script Editor") },
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp),
                minLines = 7,
                maxLines = 12,
                modifier = Modifier.fillMaxWidth().testTag("lipi_code_input")
            )
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRunScript,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("lipi_run_button")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Run Lipi script", modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Run Script")
                }
                OutlinedButton(
                    onClick = {
                        onRunScript()
                        onOpenGoCharting()
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("lipi_plot_on_chart_button")
                ) {
                    Text("Plot on GoCharting")
                }
            }
        }

        if (result.errors.isNotEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = tradingColors.bearishContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Script Errors", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = tradingColors.bearish)
                        result.errors.forEach { err ->
                            Text(err, style = MonoPriceSmall, fontSize = 11.sp, color = tradingColors.bearish)
                        }
                    }
                }
            }
        }

        if (result.plots.isNotEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "${result.scriptName} (${result.plots.size} plot series)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        MultiSeriesPreviewCanvas(
                            seriesList = result.plots.map { it.values to parseHexColor(it.colorHex, MaterialTheme.colorScheme.primary) },
                            modifier = Modifier.fillMaxWidth().height(150.dp)
                        )
                        result.plots.forEach { plot ->
                            val latest = plot.values.lastOrNull { it != null }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(plot.title, style = MaterialTheme.typography.labelMedium, color = parseHexColor(plot.colorHex, MaterialTheme.colorScheme.primary), fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = latest?.let { String.format(Locale.US, "%.2f", it) } ?: "—",
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        if (result.alertTriggers.isNotEmpty()) {
            item {
                Text("Alert Triggers (${result.alertTriggers.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            items(result.alertTriggers.take(8)) { alert ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text("Bar #${alert.barIndex} • ${alert.title}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text(alert.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpandedIndicatorsAndIoiTab(
    state: LipiStudioUiState,
    onSelectCategory: (IndicatorCategory?) -> Unit,
    onSelectBaseIndicator: (com.example.domain.indicators.IndicatorCatalogEntry) -> Unit,
    onUpdateIoi: (Int, ChainedTransformType, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val filteredCatalog = remember(state.selectedCategory) {
        if (state.selectedCategory == null) ExpandedIndicatorLibrary.CATALOG
        else ExpandedIndicatorLibrary.CATALOG.filter { it.category == state.selectedCategory }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("indicators_ioi_tab"),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Indicator-on-Indicator Composer Card
        item {
            val ioi = state.ioiResult
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Indicator-on-Indicator Composer",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = ioi?.chainedLabel ?: "Select a base indicator below to chain transforms",
                        style = MonoPriceSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ChainedTransformType.entries.forEach { t ->
                            FilterChip(
                                selected = state.chainedTransform == t,
                                onClick = { onUpdateIoi(state.basePeriod, t, state.chainedPeriod) },
                                label = { Text(t.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("ioi_transform_${t.name.lowercase()}")
                            )
                        }
                    }
                    if (ioi != null) {
                        MultiSeriesPreviewCanvas(
                            seriesList = listOf(
                                ioi.baseSeries to MaterialTheme.colorScheme.primary,
                                ioi.chainedSeries to tradingColors.amber
                            ),
                            modifier = Modifier.fillMaxWidth().height(130.dp)
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val bLast = ioi.baseSeries.lastOrNull { it != null }
                            val cLast = ioi.chainedSeries.lastOrNull { it != null }
                            Text("${ioi.baseLabel}: ${bLast?.let { String.format(Locale.US, "%.2f", it) } ?: "—"}", style = MonoPriceSmall, color = MaterialTheme.colorScheme.primary)
                            Text("Chained: ${cLast?.let { String.format(Locale.US, "%.2f", it) } ?: "—"}", style = MonoPriceSmall, color = tradingColors.amber, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Category Filter Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = state.selectedCategory == null,
                    onClick = { onSelectCategory(null) },
                    label = { Text("All (${ExpandedIndicatorLibrary.CATALOG.size})", style = MaterialTheme.typography.labelSmall) }
                )
                IndicatorCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = state.selectedCategory == cat,
                        onClick = { onSelectCategory(cat) },
                        label = { Text(cat.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
        }

        items(filteredCatalog, key = { it.id }) { entry ->
            val selected = state.baseIndicatorId == entry.id
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else tradingColors.border),
                onClick = { onSelectBaseIndicator(entry) },
                modifier = Modifier.fillMaxWidth().testTag("indicator_card_${entry.id}")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = "${entry.category.label} • ${if (entry.isPriceOverlay) "Price Overlay" else "Oscillator"} • ${entry.description}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = if (selected) "ACTIVE" else "Use Base",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawingToolsTab(
    state: LipiStudioUiState,
    onAddDrawing: (DrawingToolType, String, BigDecimal, BigDecimal) -> Unit,
    onRemoveDrawing: (String) -> Unit,
    onClearDrawings: () -> Unit,
    onOpenGoCharting: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val lastClose = state.candles.lastOrNull()?.close ?: 2500.0
    val recentHigh = state.candles.takeLast(30).maxOfOrNull { it.high } ?: (lastClose * 1.02)
    val recentLow = state.candles.takeLast(30).minOfOrNull { it.low } ?: (lastClose * 0.98)

    var selectedTool by remember { mutableStateOf(DrawingToolType.HORIZONTAL_LINE) }
    var labelText by remember { mutableStateOf("Key Level") }
    var priceStartText by remember(state.selectedSymbol, lastClose) {
        mutableStateOf(String.format(Locale.US, "%.2f", recentHigh))
    }
    var priceEndText by remember(state.selectedSymbol, lastClose) {
        mutableStateOf(String.format(Locale.US, "%.2f", recentLow))
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("drawing_tools_tab"),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Add WebView Chart Drawing (${state.selectedSymbol})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "All drawings render strictly inside the chart WebView canvas — zero Compose overlays over chart surfaces.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DrawingToolType.entries.forEach { tool ->
                            FilterChip(
                                selected = selectedTool == tool,
                                onClick = {
                                    selectedTool = tool
                                    labelText = tool.label
                                },
                                label = { Text(tool.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("drawing_tool_${tool.name.lowercase()}")
                            )
                        }
                    }
                    OutlinedTextField(
                        value = labelText,
                        onValueChange = { labelText = it },
                        label = { Text("Label") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = priceStartText,
                            onValueChange = { priceStartText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                            label = { Text(if (selectedTool == DrawingToolType.HORIZONTAL_LINE) "Price" else "Start / High") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f).testTag("drawing_price_start")
                        )
                        if (selectedTool != DrawingToolType.HORIZONTAL_LINE) {
                            OutlinedTextField(
                                value = priceEndText,
                                onValueChange = { priceEndText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                                label = { Text("End / Low") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f).testTag("drawing_price_end")
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val p1 = priceStartText.toBigDecimalOrNull() ?: BigDecimal.valueOf(lastClose)
                                val p2 = priceEndText.toBigDecimalOrNull() ?: p1
                                onAddDrawing(selectedTool, labelText, p1, p2)
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("drawing_add_button")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Add drawing", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add Drawing")
                        }
                        OutlinedButton(
                            onClick = onOpenGoCharting,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("View on Chart")
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Active Drawings (${state.drawings.size}) • ${state.compiledDrawings.horizontalLevels.size} levels",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                if (state.drawings.isNotEmpty()) {
                    TextButton(onClick = onClearDrawings) { Text("Clear") }
                }
            }
        }

        items(state.drawings, key = { it.id }) { d ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${d.tool.label}: ${d.label}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        Text(
                            text = if (d.tool == DrawingToolType.HORIZONTAL_LINE) {
                                "Price ₹${d.priceStart.toPlainString()}"
                            } else {
                                "₹${d.priceStart.toPlainString()} → ₹${d.priceEnd.toPlainString()}"
                            },
                            style = MonoPriceSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { onRemoveDrawing(d.id) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Remove drawing", tint = tradingColors.bearish)
                    }
                }
            }
        }
    }
}

@Composable
private fun MultiSeriesPreviewCanvas(
    seriesList: List<Pair<List<Double?>, Color>>,
    modifier: Modifier = Modifier
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    Canvas(modifier = modifier) {
        val allValues = seriesList.flatMap { it.first.filterNotNull() }.filter { it.isFinite() }
        if (allValues.size < 2) return@Canvas
        val minVal = allValues.min()
        val maxVal = allValues.max().let { if (it <= minVal) minVal + 1.0 else it }
        val pad = 8f
        val w = (size.width - pad * 2).coerceAtLeast(1f)
        val h = (size.height - pad * 2).coerceAtLeast(1f)

        repeat(3) { i ->
            val y = pad + h * (i / 2f)
            drawLine(gridColor, Offset(pad, y), Offset(pad + w, y), strokeWidth = 1f)
        }

        seriesList.forEach { (values, color) ->
            if (values.size < 2) return@forEach
            val path = Path()
            var started = false
            val stepX = w / (values.size - 1).coerceAtLeast(1)
            values.forEachIndexed { idx, v ->
                if (v != null && v.isFinite()) {
                    val x = pad + idx * stepX
                    val y = pad + h * (1f - ((v - minVal) / (maxVal - minVal)).toFloat().coerceIn(0f, 1f))
                    if (!started) {
                        path.moveTo(x, y)
                        started = true
                    } else {
                        path.lineTo(x, y)
                    }
                }
            }
            if (started) {
                drawPath(path, color = color, style = Stroke(width = 2.6f, cap = StrokeCap.Round))
            }
        }
    }
}

private fun parseHexColor(hex: String, fallback: Color): Color {
    return runCatching {
        Color(hex.toColorInt())
    }.getOrDefault(fallback)
}
