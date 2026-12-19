package com.example.ui.screens.chart

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.chart.DrawingToolType
import com.example.domain.model.MarketSegment
import com.example.domain.options.OptionChainEligibility
import com.example.domain.signal.Timeframe
import com.example.ui.components.LiveFloatingPnlPill

/**
 * Dedicated GoCharting Open-Source Chart screen added ALONGSIDE (never replacing) TradingView
 * Lightweight Charts.
 *
 * Strictly zero Compose overlays sit over the WebView surface — all Indices Spot controls,
 * timeframe/style pickers, Trade-on-Chart dock, and drawing tools live strictly ABOVE/BELOW.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GoChartingScreen(
    onBack: () -> Unit,
    onOpenLightweightChart: (String) -> Unit,
    onOpenLipiStudio: (String) -> Unit,
    onOpenOptionChain: (String) -> Unit = {},
    viewModel: GoChartingViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    var showSymbolPicker by remember { mutableStateOf(false) }
    val optionChainUnderlying = remember(state.selectedSymbol, state.instruments) {
        val matchedInstrument = state.instruments.firstOrNull {
            it.symbol.equals(state.selectedSymbol, ignoreCase = true)
        }
        matchedInstrument?.let(OptionChainEligibility::resolveUnderlying)
            ?: OptionChainEligibility.resolveUnderlyingForSymbol(state.selectedSymbol)
    }
    val tradeLines = remember(state.openPosition, state.pendingOrders, state.activeInstrument?.ltp, state.tradeOnChart) {
        buildTradeOverlayLines(
            position = state.openPosition,
            ltp = state.activeInstrument?.ltp,
            tradeState = state.tradeOnChart,
            segment = state.activeInstrument?.segment ?: MarketSegment.NSE,
            pendingOrders = state.pendingOrders
        ).map { line ->
            GoChartTradeLine(
                price = line.price,
                label = line.label,
                colorHex = line.colorHex,
                dashed = line.dashed,
                lineWidth = line.lineWidth.toDouble()
            )
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "GoCharting • ${state.selectedSymbol}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${state.engineStatusLabel} • ${state.candles.size} bars • ${state.drawings.size} drawings",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("gocharting_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showSymbolPicker = true },
                        modifier = Modifier.testTag("gocharting_search_symbol_button")
                    ) {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = "Search all instruments"
                        )
                    }
                    IconButton(
                        onClick = viewModel::toggleTradeDock,
                        modifier = Modifier.testTag("gocharting_toggle_trade_dock")
                    ) {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = "Toggle Trade on Chart",
                            tint = if (state.tradeOnChart.expanded) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    if (optionChainUnderlying != null) {
                        IconButton(
                            onClick = { onOpenOptionChain(optionChainUnderlying) },
                            modifier = Modifier.testTag("gocharting_option_chain_button")
                        ) {
                            Icon(
                                Icons.Rounded.GridOn,
                                contentDescription = "Open $optionChainUnderlying Option Chain"
                            )
                        }
                    }
                    IconButton(
                        onClick = { onOpenLipiStudio(state.selectedSymbol) },
                        modifier = Modifier.testTag("gocharting_open_lipi_button")
                    ) {
                        Icon(Icons.Rounded.Code, contentDescription = "Open Lipi Script Studio")
                    }
                    IconButton(
                        onClick = viewModel::fitContent,
                        modifier = Modifier.testTag("gocharting_fit_button")
                    ) {
                        Icon(Icons.Rounded.CenterFocusStrong, contentDescription = "Fit Chart")
                    }
                    TextButton(
                        onClick = { onOpenLightweightChart(state.selectedSymbol) },
                        modifier = Modifier.testTag("gocharting_switch_lightweight_button")
                    ) {
                        Icon(Icons.Rounded.SwapHoriz, contentDescription = "Switch to Lightweight Charts", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("LWC")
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
            LiveFloatingPnlPill(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
            )
            // Indices Spot Strip strictly ABOVE the WebView
            IndicesSpotChartStrip(
                spotInstruments = state.spotIndices,
                selectedSymbol = state.selectedSymbol,
                onSelectSpotSymbol = viewModel::selectSymbol
            )

            // Timeframe, Style & Lipi toggles strictly ABOVE the WebView
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(Timeframe.M1, Timeframe.M5, Timeframe.M15, Timeframe.H1, Timeframe.D1).forEach { tf ->
                    FilterChip(
                        selected = state.selectedTimeframe == tf,
                        onClick = { viewModel.selectTimeframe(tf) },
                        label = { Text(tf.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
                GoChartStyle.entries.forEach { style ->
                    FilterChip(
                        selected = state.chartStyle == style,
                        onClick = { viewModel.selectStyle(style) },
                        label = { Text(style.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("gocharting_style_${style.name.lowercase()}")
                    )
                }
                FilterChip(
                    selected = state.showLipiOverlay,
                    onClick = viewModel::toggleLipiOverlay,
                    label = { Text("Lipi (${state.lipiResult.plots.count { it.isOverlay }})", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("gocharting_toggle_lipi")
                )
            }

            // Dedicated GoCharting Open-Source WebView surface (ZERO Compose overlays over it!)
            GoChartingWebView(
                symbol = state.selectedSymbol,
                timeframeLabel = state.selectedTimeframe.label,
                candles = state.candles,
                overlayPlots = if (state.showLipiOverlay) state.lipiResult.plots else emptyList(),
                compiledDrawings = state.compiledDrawings,
                chartStyle = state.chartStyle,
                isDarkTheme = isDarkTheme,
                fitSignal = state.fitSignal,
                tradeLines = tradeLines,
                onEngineStatus = viewModel::onEngineStatus,
                onPriceTap = viewModel::onChartPriceTapped,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("gocharting_webview")
            )

            // Trade-on-Chart Dock strictly BELOW the WebView
            if (state.tradeOnChart.expanded) {
                TradeOnChartDock(
                    symbol = state.selectedSymbol,
                    instrument = state.activeInstrument,
                    openPosition = state.openPosition,
                    state = state.tradeOnChart,
                    onAdjustLots = viewModel::setLots,
                    onSelectOrderType = viewModel::setOrderType,
                    onToggleProduct = viewModel::toggleProductType,
                    onSelectRiskPreset = viewModel::setRiskPreset,
                    onSelectPickTarget = viewModel::setTapPickTarget,
                    onClearDraftLevels = viewModel::clearDraftLevels,
                    onPlaceOrder = viewModel::placeTradeOnChartOrder,
                    onExitPosition = viewModel::exitOpenPosition,
                    pendingOrders = state.pendingOrders,
                    onCancelPendingOrder = viewModel::cancelPendingOrder
                )
            }

            // Drawing Tools toolbar strictly BELOW the WebView
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Draw:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    AssistChip(
                        onClick = { viewModel.addQuickDrawing(DrawingToolType.HORIZONTAL_LINE) },
                        label = { Text("+ H-Line") },
                        modifier = Modifier.testTag("gocharting_draw_hline")
                    )
                    AssistChip(
                        onClick = { viewModel.addQuickDrawing(DrawingToolType.TRENDLINE) },
                        label = { Text("+ Trendline") },
                        modifier = Modifier.testTag("gocharting_draw_trendline")
                    )
                    AssistChip(
                        onClick = { viewModel.addQuickDrawing(DrawingToolType.FIB_RETRACEMENT) },
                        label = { Text("+ Fib") },
                        modifier = Modifier.testTag("gocharting_draw_fib")
                    )
                    AssistChip(
                        onClick = { viewModel.addQuickDrawing(DrawingToolType.RECTANGLE_ZONE) },
                        label = { Text("+ Zone") },
                        modifier = Modifier.testTag("gocharting_draw_zone")
                    )
                    if (state.drawings.isNotEmpty()) {
                        AssistChip(
                            onClick = viewModel::clearDrawings,
                            leadingIcon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear drawings", modifier = Modifier.size(16.dp)) },
                            label = { Text("Clear (${state.drawings.size})") },
                            modifier = Modifier.testTag("gocharting_draw_clear")
                        )
                    }
                }
            }
        }
    }

    if (showSymbolPicker) {
        com.example.ui.components.InstrumentSearchPickerDialog(
            title = "Search Instrument • GoCharting",
            instruments = state.instruments,
            selectedSymbol = state.selectedSymbol,
            onSelectInstrument = { inst ->
                viewModel.selectSymbol(inst.symbol)
                showSymbolPicker = false
            },
            onDismiss = { showSymbolPicker = false }
        )
    }
}
