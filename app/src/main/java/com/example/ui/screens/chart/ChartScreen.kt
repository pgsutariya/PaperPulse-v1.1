package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.automirrored.rounded.FactCheck
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.analysis.AiRenkoConfig
import com.example.domain.analysis.BreakoutKind
import com.example.domain.analysis.ChartAnalysis
import com.example.domain.analysis.EmaCrossSetup
import com.example.domain.analysis.LiquiditySide
import com.example.domain.analysis.LiquidityStatus
import com.example.domain.analysis.MdrStage
import com.example.domain.analysis.RedBarBreakoutStatus
import com.example.domain.analysis.RenkoConviction
import com.example.domain.analysis.RenkoPriceSource
import com.example.domain.analysis.SetupState
import com.example.domain.analysis.StyleSetupReport
import com.example.domain.chart.ChartIndicator
import com.example.domain.engine.MarketClock
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.options.OptionChainEligibility
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.Timeframe
import com.example.ui.components.AiSecondOpinionCard
import com.example.ui.components.LiveFloatingPnlPill
import com.example.ui.components.OptionChainModalSheet
import com.example.ui.components.SegmentBadge
import com.example.ui.components.SetPriceAlertDialog
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private fun f2(v: Double?): String = v?.let {
    if (abs(it) >= 1000) String.format(Locale.US, "%,.2f", it)
    else String.format(Locale.US, "%.2f", it)
} ?: "--"

private val SETUP_IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
private val SETUP_IST_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH)

private fun formatSetupTimestampIst(candles: List<Candle>, index: Int?): String? {
    val candle = index?.let { candles.getOrNull(it) } ?: return null
    val ts = candle.timestamp
    val formatted = SETUP_IST_FMT.format(ts.atZone(SETUP_IST_ZONE))
    val mins = Duration.between(ts, Instant.now()).toMinutes().coerceAtLeast(0L)
    val rel = when {
        mins < 1L -> "just now"
        mins < 60L -> "${mins}m ago"
        mins < 1_440L -> "${mins / 60}h ${mins % 60}m ago"
        else -> "${mins / 1_440}d ago"
    }
    return "$formatted IST • $rel"
}

private fun big(v: Double): String = when {
    abs(v) >= 1e7 -> String.format(Locale.US, "%.2fCr", v / 1e7)
    abs(v) >= 1e5 -> String.format(Locale.US, "%.2fL", v / 1e5)
    abs(v) >= 1e3 -> String.format(Locale.US, "%.1fK", v / 1e3)
    else -> String.format(Locale.US, "%.0f", v)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChartScreen(
    onBack: () -> Unit,
    onTrade: (InstrumentDetailRoute) -> Unit,
    onOpenOptionChain: (String) -> Unit = {},
    onOpenOptionContractChart: (String) -> Unit = {},
    onOpenSpreadChart: (String) -> Unit = {},
    onOpenDualScalpChart: (String) -> Unit = {},
    onOpenFeedSettings: () -> Unit = {},
    viewModel: ChartViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalTradingColors.current
    var showIndicatorSettings by remember { mutableStateOf(false) }
    var showLiquidityProfilerSettings by remember { mutableStateOf(false) }
    var showChartOverflowMenu by remember { mutableStateOf(false) }
    var showPriceAlertDialog by remember { mutableStateOf(false) }
    var alertPrefillPrice by remember { mutableStateOf<BigDecimal?>(null) }
    var oneTapSide by remember { mutableStateOf<com.example.domain.model.OrderSide?>(null) }
    var oneTapStatusMsg by remember { mutableStateOf<String?>(null) }
    var oneTapRiskOverride by remember { mutableStateOf<Double?>(null) }
    val sdZonesOn by viewModel.sdZonesOn.collectAsStateWithLifecycle()
    val mtfaState by viewModel.mtfa.collectAsStateWithLifecycle()
    var showMtfa by remember { mutableStateOf(false) }
    var showIcebergDetection by remember { mutableStateOf(false) }
    var showIcebergDomSheet by remember { mutableStateOf(false) }
    var selectedDomDepth by remember { mutableStateOf(5) }
    val detectedIcebergsMap by viewModel.detectedIcebergsBySymbol.collectAsStateWithLifecycle()
    val icebergOrders by viewModel.icebergOrders.collectAsStateWithLifecycle()
    val currentIcebergMarkers = remember(detectedIcebergsMap, state.symbol) {
        detectedIcebergsMap[state.symbol.uppercase()].orEmpty()
    }
    val optionChainUnderlying = remember(state.symbol, state.instrument) {
        state.instrument?.let(OptionChainEligibility::resolveUnderlying)
            ?: OptionChainEligibility.resolveUnderlyingForSymbol(state.symbol)
    }
    val activeAlertCount = remember(state.priceAlerts) {
        state.priceAlerts.count { it.isActive }
    }
    val priceAlertLines = remember(
        state.priceAlerts,
        state.symbol,
        state.instrument?.segment,
        state.recentlyCrossedAlertIds
    ) {
        buildChartPriceAlertLines(
            alerts = state.priceAlerts,
            symbol = state.symbol,
            segment = state.instrument?.segment ?: MarketSegment.NSE,
            recentlyCrossedIds = state.recentlyCrossedAlertIds
        )
    }
    val tradeOverlayLines = remember(
        state.openPosition,
        state.pendingOrders,
        state.instrument?.ltp,
        state.tradeOnChart,
        state.instrument?.segment
    ) {
        buildTradeOverlayLines(
            position = state.openPosition,
            ltp = state.instrument?.ltp,
            tradeState = state.tradeOnChart,
            segment = state.instrument?.segment ?: MarketSegment.NSE,
            pendingOrders = state.pendingOrders
        )
    }
    // TradingView-inspired high-contrast chart palette. The canvas is a raw drawing
    // surface, so it has to resolve its own light/dark variant - previously it was
    // pinned to the dark values and stayed a black rectangle inside the light theme.
    val palette = if (colors.isDark) {
        ChartPalette(
            bull = Color(0xFF26A69A),
            bear = Color(0xFFEF5350),
            amber = colors.amber,
            violet = colors.violet,
            cyan = Color(0xFF29B6F6),
            grid = Color(0xFF2A2E39),
            text = Color(0xFFD1D4DC),
            muted = Color(0xFF787B86),
            primary = Color(0xFF2962FF),
            canvasBg = Color(0xFF131722),
            axisDivider = Color(0xFF2A2E39)
        )
    } else {
        ChartPalette(
            bull = Color(0xFF0F9D82),
            bear = Color(0xFFE02F3F),
            amber = colors.amber,
            violet = colors.violet,
            cyan = Color(0xFF0284C7),
            grid = Color(0xFFE2E8F0),
            text = Color(0xFF334155),
            muted = Color(0xFF64748B),
            primary = Color(0xFF1D4ED8),
            canvasBg = Color(0xFFFFFFFF),
            axisDivider = Color(0xFFCBD5E1)
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = state.symbol,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        state.instrument?.let { SegmentBadge(it.segment) }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("chart_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            alertPrefillPrice = null
                            showPriceAlertDialog = true
                        },
                        modifier = Modifier.testTag("chart_price_alert_button")
                    ) {
                        Icon(
                            imageVector = if (activeAlertCount > 0) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone,
                            contentDescription = "Manage price alerts for ${state.symbol}",
                            tint = if (activeAlertCount > 0) colors.amber else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = viewModel::toggleTradeDock,
                        modifier = Modifier.testTag("chart_trade_on_chart_toggle")
                    ) {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = "Toggle Trade on Chart Dock",
                            tint = if (state.tradeOnChart.expanded) colors.bullish else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = {
                            val next = !showIcebergDetection
                            showIcebergDetection = next
                            if (next) {
                                val refPx = state.instrument?.ltp?.toDouble()
                                    ?: state.analysis?.candles?.lastOrNull()?.close ?: 0.0
                                val vwapPx = state.analysis?.vwap?.lastOrNull()?.vwap
                                val tick = state.instrument?.tickSize?.toDouble() ?: 0.05
                                val lot = state.instrument?.lotSize ?: 1
                                viewModel.ensureIcebergsForCurrentSymbol(refPx, vwapPx, null, null, tick, lot)
                            }
                        },
                        modifier = Modifier.testTag("chart_iceberg_detection_toggle")
                    ) {
                        Icon(
                            Icons.Rounded.AcUnit,
                            contentDescription = "Show Iceberg Detection",
                            tint = if (showIcebergDetection) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = viewModel::toggleConfluenceSidePanel,
                        modifier = Modifier.testTag("chart_confluence_panel_toggle")
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.FactCheck,
                            contentDescription = "Toggle Growthvista Signal Confluence Panel",
                            tint = if (state.showConfluenceSidePanel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (optionChainUnderlying != null) {
                        IconButton(
                            onClick = { viewModel.openOptionChainModal(optionChainUnderlying) },
                            modifier = Modifier.testTag("chart_option_chain_button")
                        ) {
                            Icon(
                                Icons.Rounded.GridOn,
                                contentDescription = "Open $optionChainUnderlying Option Chain Modal"
                            )
                        }
                    }
                    IconButton(
                        onClick = { onTrade(InstrumentDetailRoute(state.symbol)) },
                        modifier = Modifier.testTag("chart_open_order_ticket_button")
                    ) {
                        Icon(
                            Icons.Rounded.ShoppingCart,
                            contentDescription = "Open Order Ticket for ${state.symbol}",
                            tint = colors.bullish
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { showChartOverflowMenu = true },
                            modifier = Modifier.testTag("chart_more_actions_button")
                        ) {
                            Icon(
                                Icons.Rounded.MoreVert,
                                contentDescription = "More chart tools"
                            )
                        }
                        DropdownMenu(
                            expanded = showChartOverflowMenu,
                            onDismissRequest = { showChartOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(if (state.isExpanded) "Collapse Chart" else "Expand Fullscreen") },
                                leadingIcon = {
                                    Icon(
                                        if (state.isExpanded) Icons.Rounded.CloseFullscreen else Icons.Rounded.OpenInFull,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    showChartOverflowMenu = false
                                    viewModel.toggleExpanded()
                                },
                                modifier = Modifier.testTag("chart_expand_toggle")
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (state.hasUnsavedPresetChanges) "Indicators • Unsaved" else "Indicator Settings"
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.Tune,
                                        contentDescription = null,
                                        tint = if (state.hasUnsavedPresetChanges) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                },
                                onClick = {
                                    showChartOverflowMenu = false
                                    showIndicatorSettings = true
                                },
                                modifier = Modifier.testTag("chart_indicator_settings_button")
                            )
                            DropdownMenuItem(
                                text = { Text("Zoom In") },
                                leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                                onClick = {
                                    showChartOverflowMenu = false
                                    viewModel.zoom(zoomIn = true)
                                },
                                modifier = Modifier.testTag("chart_zoom_in")
                            )
                            DropdownMenuItem(
                                text = { Text("Zoom Out") },
                                leadingIcon = { Icon(Icons.Rounded.Remove, contentDescription = null) },
                                onClick = {
                                    showChartOverflowMenu = false
                                    viewModel.zoom(zoomIn = false)
                                },
                                modifier = Modifier.testTag("chart_zoom_out")
                            )
                            if (state.chartEngine == ChartEngineMode.CANVAS) {
                                DropdownMenuItem(
                                    text = { Text(if (state.measureMode) "Measure Tool: ON" else "Measure Time & Price") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.Straighten,
                                            contentDescription = null,
                                            tint = if (state.measureMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                        )
                                    },
                                    onClick = {
                                        showChartOverflowMenu = false
                                        viewModel.toggleMeasureMode()
                                    },
                                    modifier = Modifier.testTag("chart_measure_toggle")
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Dual Spot + Option Scalp") },
                                leadingIcon = { Icon(Icons.Rounded.Splitscreen, contentDescription = null) },
                                onClick = {
                                    showChartOverflowMenu = false
                                    onOpenDualScalpChart(optionChainUnderlying ?: state.symbol)
                                },
                                modifier = Modifier.testTag("chart_open_dual_scalp_menu_item")
                            )
                            DropdownMenuItem(
                                text = { Text("Spread & Ratio Chart") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.CompareArrows, contentDescription = null) },
                                onClick = {
                                    showChartOverflowMenu = false
                                    onOpenSpreadChart(state.symbol)
                                },
                                modifier = Modifier.testTag("chart_open_spread_button")
                            )
                            DropdownMenuItem(
                                text = { Text("Reload History") },
                                leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                                onClick = {
                                    showChartOverflowMenu = false
                                    viewModel.reloadHistory()
                                },
                                modifier = Modifier.testTag("chart_reload_history")
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        val chartSegment = state.instrument?.segment
        if (state.isExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LiveFloatingPnlPill(
                    modifier = Modifier.fillMaxWidth()
                )
                IndicesSpotChartStrip(
                    spotInstruments = state.spotIndices,
                    selectedSymbol = state.symbol,
                    onSelectSpotSymbol = viewModel::selectSymbol
                )
                QuickWatchlistSwitchStrip(
                    instruments = state.quickWatchlistSymbols,
                    selectedSymbol = state.symbol,
                    onSelectSymbol = viewModel::selectSymbol
                )
                ChartEngineToggleRow(
                    selected = state.chartEngine,
                    onSelect = viewModel::setChartEngine
                )
                ChipRow {
                    Timeframe.entries.forEach { tf ->
                        val supported = tf.isSupportedFor(chartSegment)
                        FilterChip(
                            selected = state.timeframe == tf,
                            enabled = supported,
                            onClick = { if (supported) viewModel.setTimeframe(tf) },
                            label = { Text(tf.label) }
                        )
                    }
                }
                if (chartSegment != null && chartSegment != MarketSegment.CRYPTO) {
                    Text(
                        text = "1s–30s disabled for ${chartSegment.label} — requires tick feed",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (state.chartEngine == ChartEngineMode.CANVAS && state.measureMode) {
                    Text(
                        "Measure Mode ON — tap two candles on chart for Δ Price, Δ %, Bars & Time Range",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                ChipRow {
                    ZoneToolsChips(sdZonesOn, viewModel::toggleSdZones) { showMtfa = true }
                    FilterChip(
                        selected = activeAlertCount > 0,
                        onClick = {
                            alertPrefillPrice = null
                            showPriceAlertDialog = true
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (activeAlertCount > 0) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone,
                                contentDescription = "Price alerts",
                                modifier = Modifier.height(16.dp)
                            )
                        },
                        label = {
                            Text(if (activeAlertCount > 0) "Alerts ($activeAlertCount)" else "Set Alert")
                        },
                        modifier = Modifier.testTag("chart_price_alert_chip")
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            oneTapStatusMsg = null
                            oneTapRiskOverride = null
                            oneTapSide = com.example.domain.model.OrderSide.BUY
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = "One-tap trade ticket",
                                tint = colors.bullish,
                                modifier = Modifier.height(16.dp)
                            )
                        },
                        label = { Text("1-Tap Trade", fontWeight = FontWeight.Bold) },
                        modifier = Modifier.testTag("chart_one_tap_trade_chip_compact")
                    )
                }
                ChartAlertCrossedBanner(
                    event = state.triggeredAlertBanner,
                    onRearm = viewModel::rearmPriceAlert,
                    onDismiss = viewModel::clearTriggeredAlertBanner
                )
                val analysis = state.analysis
                if (analysis == null) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text("Building candles…")
                    }
                } else {
                    val window = ChartWindow.of(analysis.candles.size, state.visibleBars, state.panBars)
                    val sdZones = remember(analysis.candles, sdZonesOn) {
                        if (sdZonesOn) SdZoneOverlay.select(analysis.candles) else emptyList()
                    }
                    val sdZoneBoxes = remember(sdZones, colors.isDark) { SdZoneOverlay.boxes(analysis.candles, sdZones, colors.isDark) }
                    val focus = analysis.setups.firstOrNull { r ->
                        val s = r.latest
                        s != null && s.state != SetupState.INVALIDATED && s.state != SetupState.EXPIRED
                    }?.latest
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.canvasBg,
                        border = BorderStroke(1.dp, palette.axisDivider),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("panel_chart_container")
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            if (state.chartEngine == ChartEngineMode.TRADINGVIEW) {
                                TradingViewChartPanel(
                                    symbol = state.symbol,
                                    analysis = analysis,
                                    overlays = state.overlays,
                                    lowerPane = state.lowerPane,
                                    focusSetup = focus,
                                    chartStyle = state.tvChartStyle,
                                    logScale = state.tvLogScale,
                                    magnetCrosshair = state.tvMagnetCrosshair,
                                    zoomCommandSeq = state.tvZoomCommandSeq,
                                    zoomDirection = state.tvZoomDirection,
                                    onSelectChartStyle = viewModel::setTvChartStyle,
                                    onToggleLogScale = viewModel::toggleTvLogScale,
                                    onToggleMagnetCrosshair = viewModel::toggleTvMagnetCrosshair,
                                    onFallbackToCanvas = { viewModel.setChartEngine(ChartEngineMode.CANVAS) },
                                    tradeOverlayLines = tradeOverlayLines,
                                    priceAlertLines = priceAlertLines,
                                    camarillaLevels = state.camarillaLevels,
                                    fibonacciLevels = state.fibonacciLevels,
                                    engineeredLiquidity = state.engineeredLiquidity,
                                    trendikaterrTtc = state.trendikaterrTtc,
                                    liquidityProfiler = state.liquidityDeltaProfiler,
                                    oteEvaluation = if (state.overlays.oteFib) state.oteFibEvaluation else null,
                                    range26Result = if (state.overlays.range26) state.range26Result else null,
                                    sdZoneBoxes = sdZoneBoxes,
                                    vwapBandsConfig = state.vwapBandsConfig,
                                    modifier = Modifier.fillMaxSize().padding(2.dp)
                                )
                            } else {
                                val showLower = state.lowerPane != LowerPane.VOLUME || state.overlays.volume
                                Column(Modifier.fillMaxSize().padding(2.dp)) {
                                    PriceChartCanvas(
                                        analysis = analysis,
                                        overlays = state.overlays,
                                        window = window,
                                        focusSetup = focus,
                                        palette = palette,
                                        symbol = state.symbol,
                                        isLiveStream = !state.replayState.isActive,
                                        priceAlertLines = priceAlertLines,
                                        measureMode = state.measureMode,
                                        measureStartIndex = state.measureStartIndex,
                                        measureEndIndex = state.measureEndIndex,
                                        selectedPatternId = state.selectedPattern?.id,
                                        onPatternTap = viewModel::selectPattern,
                                        selectedZonexSetupId = state.selectedZonexSetup?.id,
                                        onZonexSetupTap = viewModel::selectZonexSetup,
                                        onMeasureTap = viewModel::onMeasureTap,
                                        onPinchZoom = viewModel::zoomByScale,
                                        onPanBars = { delta -> viewModel.panByBars(delta, analysis.candles.size) },
                                        tradeOverlayLines = tradeOverlayLines,
                                        pricePickActive = state.tradeOnChart.activePickTarget != ChartTapPickTarget.NONE ||
                                            state.tradeOnChart.directTapTradeMode,
                                        onPriceTap = viewModel::onChartPriceTapped,
                                        amdPocAnalysis = state.amdPocAnalysis,
                                        camarillaLevels = state.camarillaLevels,
                                        fibonacciLevels = state.fibonacciLevels,
                                        engineeredLiquidity = state.engineeredLiquidity,
                                        trendikaterrTtc = state.trendikaterrTtc,
                                        liquidityProfiler = state.liquidityDeltaProfiler,
                                        oteEvaluation = if (state.overlays.oteFib) state.oteFibEvaluation else null,
                                        range26Result = if (state.overlays.range26) state.range26Result else null,
                                        sdZones = sdZones,
                                        draggablePosition = state.openPosition,
                                        segment = chartSegment ?: MarketSegment.NSE,
                                        tickSize = state.instrument?.tickSize?.toDouble() ?: 0.05,
                                        onMoveAlertLine = viewModel::moveAlertLine,
                                        onMovePositionRiskLine = viewModel::movePositionRiskLine,
                                        onMoveDraftRiskLine = viewModel::moveDraftRiskLine,
                                        vwapBandsConfig = state.vwapBandsConfig,
                                        vwapWallConfluence = state.vwapWallConfluence,
                                        confirmedCandleSignals = state.confirmedCandleSignals,
                                        showConfirmedCandles = state.vwapBandsPreferences.showConfirmedCandles,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(if (showLower) 0.76f else 1f)
                                            .testTag("chart_price_canvas")
                                    )
                                    if (showLower) {
                                        LowerPaneCanvas(
                                            analysis = analysis,
                                            pane = state.lowerPane,
                                            window = window,
                                            showDivergences = state.overlays.divergences,
                                            palette = palette,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .weight(0.24f)
                                        )
                                    }
                                }
                            }
                            if (state.overlays.chartPatterns && analysis.chartPatterns.isNotEmpty()) {
                                ChartPatternFloatingStrip(
                                    patterns = analysis.chartPatterns,
                                    selectedPatternId = state.selectedPattern?.id,
                                    onSelectPattern = viewModel::selectPattern,
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(
                                            top = if (state.chartEngine == ChartEngineMode.TRADINGVIEW) 46.dp else 24.dp,
                                            start = 8.dp,
                                            end = 66.dp
                                        )
                                )
                                ChartPatternBreakoutTooltip(
                                    pattern = state.selectedPattern,
                                    aiState = state.selectedPatternAiState,
                                    onVerifyWithAi = viewModel::verifyPatternWithAi,
                                    onTradeBreakout = { pat ->
                                        viewModel.dismissPatternTooltip()
                                        onTrade(viewModel.buildPatternOrderRoute(pat))
                                    },
                                    onDismiss = viewModel::dismissPatternTooltip,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(horizontal = 10.dp, vertical = 10.dp)
                                )
                            }
                            if (state.overlays.zonexScanners && analysis.zonexOverlay.setups.isNotEmpty()) {
                                val topOffset = (if (state.chartEngine == ChartEngineMode.TRADINGVIEW) 46.dp else 24.dp) +
                                    (if (state.overlays.chartPatterns && analysis.chartPatterns.isNotEmpty()) 36.dp else 0.dp)
                                ZonexFloatingStrip(
                                    setups = analysis.zonexOverlay.setups,
                                    selectedSetupId = state.selectedZonexSetup?.id,
                                    onSelectSetup = viewModel::selectZonexSetup,
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(top = topOffset, start = 8.dp, end = 66.dp)
                                )
                                ZonexSetupTooltip(
                                    setup = state.selectedZonexSetup,
                                    onTradeSetup = { setup ->
                                        viewModel.dismissZonexTooltip()
                                        onTrade(viewModel.buildZonexOrderRoute(setup))
                                    },
                                    onDismiss = viewModel::dismissZonexTooltip,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(horizontal = 10.dp, vertical = 10.dp)
                                )
                            }
                            if (state.chartEngine == ChartEngineMode.CANVAS) {
                                state.tradeOnChart.tappedOrderPrice?.let { tapPx ->
                                    ChartTapOrderOverlayBar(
                                        symbol = state.symbol,
                                        tappedPrice = tapPx,
                                        ltp = state.instrument?.ltp?.toDouble(),
                                        lots = state.tradeOnChart.lots,
                                        lotSize = state.instrument?.lotSize ?: 1,
                                        segment = state.instrument?.segment ?: MarketSegment.NSE,
                                        isSubmitting = state.tradeOnChart.isSubmitting,
                                        onPlaceOrder = viewModel::placeDirectChartPriceOrder,
                                        onDismiss = viewModel::dismissTappedOrderBar,
                                        onSetPriceAlert = {
                                            alertPrefillPrice = BigDecimal.valueOf(tapPx).setScale(2, RoundingMode.HALF_UP)
                                            viewModel.dismissTappedOrderBar()
                                            showPriceAlertDialog = true
                                        },
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(horizontal = 10.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (state.tradeOnChart.expanded) {
                        TradeOnChartDock(
                            symbol = state.symbol,
                            instrument = state.instrument,
                            openPosition = state.openPosition,
                            state = state.tradeOnChart,
                            onAdjustLots = viewModel::setTradeLots,
                            onSelectOrderType = viewModel::setTradeOrderType,
                            onToggleProduct = viewModel::toggleTradeProductType,
                            onSelectRiskPreset = viewModel::setTradeRiskPreset,
                            onSelectPickTarget = viewModel::setTradeTapPickTarget,
                            onClearDraftLevels = viewModel::clearTradeDraftLevels,
                            onPlaceOrder = viewModel::placeTradeOnChartOrder,
                            onExitPosition = viewModel::exitOpenPositionOnChart,
                            onOpenFullTicket = { onTrade(InstrumentDetailRoute(state.symbol)) },
                            pendingOrders = state.pendingOrders,
                            onCancelPendingOrder = viewModel::cancelPendingOrderOnChart,
                            onToggleDirectTapTrade = viewModel::toggleDirectTapTradeMode,
                            priceFreshness = state.priceFreshness
                        )
                    }
                }
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LiveFloatingPnlPill(
                modifier = Modifier.fillMaxWidth()
            )
            IndicesSpotChartStrip(
                spotInstruments = state.spotIndices,
                selectedSymbol = state.symbol,
                onSelectSpotSymbol = viewModel::selectSymbol
            )
            QuickWatchlistSwitchStrip(
                instruments = state.quickWatchlistSymbols,
                selectedSymbol = state.symbol,
                onSelectSymbol = viewModel::selectSymbol
            )
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chart_panel_tab_bar")
            ) {
                ChartPanelTab.entries.forEachIndexed { idx, tab ->
                    val label = if (tab == ChartPanelTab.PERFORMANCE && state.instrumentPerformance.totalTrades > 0) {
                        "${tab.label} (${state.instrumentPerformance.totalTrades})"
                    } else {
                        tab.label
                    }
                    SegmentedButton(
                        selected = state.selectedPanelTab == tab,
                        onClick = { viewModel.selectPanelTab(tab) },
                        shape = SegmentedButtonDefaults.itemShape(index = idx, count = ChartPanelTab.entries.size),
                        modifier = Modifier.testTag("chart_panel_tab_${tab.name.lowercase()}")
                    ) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (state.selectedPanelTab == ChartPanelTab.AMD_POC) {
                AmdFrvpDeltaTabContent(
                    analysis = state.amdPocAnalysis,
                    anchorMode = state.amdAnchorMode,
                    rowCount = state.amdRowCount,
                    deltaVetoEnabled = state.amdDeltaVetoEnabled,
                    overlayEnabled = state.overlays.amdFrvpDelta,
                    deltaProfileOverlayEnabled = state.overlays.deltaProfile,
                    onSelectAnchorMode = viewModel::setAmdAnchorMode,
                    onChangeRowCount = viewModel::setAmdRowCount,
                    onToggleDeltaVeto = viewModel::setAmdDeltaVetoEnabled,
                    onToggleOverlay = { viewModel.toggleOverlay(OverlayKey.AMD_FRVP_DELTA) },
                    onToggleDeltaProfileOverlay = { viewModel.toggleOverlay(OverlayKey.DELTA_PROFILE) },
                    onSwitchToUnderlying = { target ->
                        viewModel.selectSymbol(target)
                    },
                    onReturnToChart = { viewModel.selectPanelTab(ChartPanelTab.CHART) },
                    onExecuteFutures = {
                        viewModel.buildAmdFuturesOrderRoute()?.let(onTrade)
                            ?: onTrade(InstrumentDetailRoute(state.symbol))
                    },
                    onExecuteOption = { strike, optType ->
                        viewModel.resolveAmdOptionOrderRoute(strike, optType)?.let(onTrade)
                    },
                    onOpenOptionChain = { underlying ->
                        val resolved = OptionChainEligibility.resolveUnderlyingForSymbol(underlying)
                        if (resolved != null) {
                            viewModel.openOptionChainModal(resolved)
                        } else {
                            onOpenOptionChain(underlying)
                        }
                    }
                )
                return@Column
            }
            if (state.selectedPanelTab == ChartPanelTab.PERFORMANCE) {
                ChartPerformanceTabContent(
                    performance = state.instrumentPerformance,
                    onReturnToChart = { viewModel.selectPanelTab(ChartPanelTab.CHART) },
                    onPlaceTrade = { onTrade(InstrumentDetailRoute(state.symbol)) }
                )
                return@Column
            }
            ChipRow {
                Timeframe.entries.forEach { tf ->
                    val supported = tf.isSupportedFor(chartSegment)
                    FilterChip(
                        selected = state.timeframe == tf,
                        enabled = supported,
                        onClick = { if (supported) viewModel.setTimeframe(tf) },
                        label = { Text(tf.label) },
                        modifier = Modifier.testTag("chart_tf_${tf.name}")
                    )
                }
            }
            if (chartSegment != null && chartSegment != MarketSegment.CRYPTO) {
                Text(
                    text = "1s–30s disabled for ${chartSegment.label} — requires tick feed",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("chart_subminute_gate_hint")
                )
            }
            ChipRow {
                Text("HTF overlay", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                state.timeframe.higherTimeframes.forEach { htf ->
                    FilterChip(
                        selected = state.overlays.htfShadow && state.higherTimeframe == htf,
                        onClick = { viewModel.setHigherTimeframe(htf) },
                        label = { Text("${state.timeframe.label} → ${htf.label}") }
                    )
                }
                FilterChip(
                    selected = !state.overlays.htfShadow || state.higherTimeframe == null,
                    onClick = { viewModel.setHigherTimeframe(null) },
                    label = { Text("Off") }
                )
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(
                    1.dp,
                    if (state.hasUnsavedPresetChanges) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                    else colors.border
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chart_indicators_bar")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Indicators (${state.activeIndicators.size} active)" +
                                if (state.hasUnsavedPresetChanges) " • Unsaved" else "",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = state.activeIndicators.joinToString(" • ") { it.displayName }
                                .ifBlank { "None enabled — tap Configure" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    OutlinedButton(
                        onClick = { showIndicatorSettings = true },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("chart_open_indicators_sheet_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Open Indicators Sheet",
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        Text("Indicators")
                    }
                }
            }

            ChipRow {
                ZoneToolsChips(sdZonesOn, viewModel::toggleSdZones) { showMtfa = true }
                FilterChip(
                    selected = state.overlays.camarillaLevels,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.CAMARILLA_LEVELS) },
                    label = { Text("Camarilla") },
                    modifier = Modifier.testTag("chart_quick_toggle_camarilla")
                )
                FilterChip(
                    selected = state.overlays.fibonacciLevels,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.FIBONACCI_LEVELS) },
                    label = { Text("Fibonacci") },
                    modifier = Modifier.testTag("chart_quick_toggle_fibonacci")
                )
                FilterChip(
                    selected = state.overlays.engineeredLiquidity,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.ENGINEERED_LIQUIDITY) },
                    label = { Text("Eng. Liquidity") },
                    modifier = Modifier.testTag("chart_quick_toggle_engineered_liquidity")
                )
                FilterChip(
                    selected = state.overlays.trendikaterrTtc,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.TRENDIKATERR_TTC) },
                    label = { Text("Trendikaterr 11 EMA") },
                    modifier = Modifier.testTag("chart_quick_toggle_trendikaterr")
                )
                FilterChip(
                    selected = state.overlays.liquidityDeltaProfiler,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.LIQUIDITY_DELTA_PROFILER) },
                    label = { Text("Uni Liq-Delta + HTF v6") },
                    modifier = Modifier.testTag("chart_quick_toggle_liquidity_delta_profiler")
                )
                FilterChip(
                    selected = state.overlays.vwapProBands,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.VWAP_PRO_BANDS) },
                    label = { Text("VWAP Bands Pro") },
                    modifier = Modifier.testTag("chart_quick_toggle_vwap_pro")
                )
                FilterChip(
                    selected = state.overlays.halfTrendEngine,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.HALF_TREND_ENGINE) },
                    label = { Text("HalfTrend") },
                    modifier = Modifier.testTag("chart_quick_toggle_halftrend")
                )
                FilterChip(
                    selected = state.overlays.luxyUtGodMode,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.LUXY_UT_GOD_MODE) },
                    label = { Text("Luxy UT") },
                    modifier = Modifier.testTag("chart_quick_toggle_luxy_ut")
                )
                FilterChip(
                    selected = state.overlays.trendTargetRibbon,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.TREND_TARGET_RIBBON) },
                    label = { Text("Target Ribbon") },
                    modifier = Modifier.testTag("chart_quick_toggle_target_ribbon")
                )
                FilterChip(
                    selected = state.overlays.selfAwareTrend,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.SELF_AWARE_TREND) },
                    label = { Text("Self-Aware ST") },
                    modifier = Modifier.testTag("chart_quick_toggle_self_aware")
                )
                FilterChip(
                    selected = state.overlays.precisionSniper,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.PRECISION_SNIPER) },
                    label = { Text("Precision Sniper") },
                    modifier = Modifier.testTag("chart_quick_toggle_precision_sniper")
                )
                FilterChip(
                    selected = state.overlays.sessionVolumeProfile,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.SESSION_VOLUME_PROFILE) },
                    label = { Text("Session VP") },
                    modifier = Modifier.testTag("chart_quick_toggle_session_vp")
                )
                FilterChip(
                    selected = state.overlays.volumeFootprintDelta,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.VOLUME_FOOTPRINT_DELTA) },
                    label = { Text("Footprint+Δ") },
                    modifier = Modifier.testTag("chart_quick_toggle_footprint_delta")
                )
                FilterChip(
                    selected = state.overlays.insideBarPro,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.INSIDE_BAR_PRO) },
                    label = { Text("Inside Bar Pro") },
                    modifier = Modifier.testTag("chart_quick_toggle_inside_bar_pro")
                )
                FilterChip(
                    selected = state.overlays.fiveEmaReversal,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.FIVE_EMA_REVERSAL) },
                    label = { Text("5 EMA 15m") },
                    modifier = Modifier.testTag("chart_quick_toggle_five_ema")
                )
                FilterChip(
                    selected = state.overlays.fvgIfvgPro,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.FVG_IFVG_PRO) },
                    label = { Text("FVG + IFVG") },
                    modifier = Modifier.testTag("chart_quick_toggle_fvg_ifvg")
                )
                FilterChip(
                    selected = state.overlays.liquiditySweepPro,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.LIQUIDITY_SWEEP_PRO) },
                    label = { Text("Sweep No-50/50") },
                    modifier = Modifier.testTag("chart_quick_toggle_sweep_no5050")
                )
                FilterChip(
                    selected = state.overlays.volumeProfile,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.VOLUME_PROFILE) },
                    label = { Text("Vol Profile") },
                    modifier = Modifier.testTag("chart_quick_toggle_vol_profile")
                )
                FilterChip(
                    selected = state.overlays.deltaProfile,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.DELTA_PROFILE) },
                    label = { Text("Δ Profile") },
                    modifier = Modifier.testTag("chart_quick_toggle_delta_profile")
                )
                FilterChip(
                    selected = state.overlays.volumeHeatmap,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.VOLUME_HEATMAP) },
                    label = { Text("Vol Heatmap") },
                    modifier = Modifier.testTag("chart_quick_toggle_vol_heatmap")
                )
                FilterChip(
                    selected = state.overlays.deltaHeatmap,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.DELTA_HEATMAP) },
                    label = { Text("Δ Heatmap") },
                    modifier = Modifier.testTag("chart_quick_toggle_delta_heatmap")
                )
                FilterChip(
                    selected = state.overlays.liquidity6Types,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.LIQUIDITY_6_TYPES) },
                    label = { Text("6-Type Liq") },
                    modifier = Modifier.testTag("chart_quick_toggle_liq6")
                )
                FilterChip(
                    selected = state.overlays.smcPlaybook,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.SMC_PLAYBOOK) },
                    label = { Text("SMC Playbook") },
                    modifier = Modifier.testTag("chart_quick_toggle_smc_playbook")
                )
                FilterChip(
                    selected = state.overlays.multiTfVp,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.MULTI_TF_VP) },
                    label = { Text("HTF VP") },
                    modifier = Modifier.testTag("chart_quick_toggle_htf_vp")
                )
                FilterChip(
                    selected = state.overlays.doublePoc,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.DOUBLE_POC) },
                    label = { Text("2×POC") },
                    modifier = Modifier.testTag("chart_quick_toggle_double_poc")
                )
                FilterChip(
                    selected = state.overlays.cvdVwapTrap,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.CVD_VWAP_TRAP) },
                    label = { Text("CVD Trap") },
                    modifier = Modifier.testTag("chart_quick_toggle_cvd_trap")
                )
                FilterChip(
                    selected = state.overlays.mmcConcepts,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.MMC_CONCEPTS) },
                    label = { Text("MMC") },
                    modifier = Modifier.testTag("chart_quick_toggle_mmc")
                )
                FilterChip(
                    selected = state.overlays.zonexScanners,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.ZONEX_SCANNERS) },
                    label = { Text("Zonex") },
                    modifier = Modifier.testTag("chart_quick_toggle_zonex")
                )
            }

            // One-tap Scalping & Replay Workflow Presets
            ChipRow {
                val scalpPresetActive = state.overlays.trendikaterrTtc && state.overlays.vwap &&
                    (state.overlays.pivots || state.overlays.camarillaLevels)
                val otePresetActive = state.overlays.oteFib && state.timeframe == Timeframe.M5
                FilterChip(
                    selected = scalpPresetActive,
                    onClick = viewModel::applyScalp11EmaVwapPivotsPreset,
                    label = { Text("11 EMA + VWAP + Pivots") },
                    modifier = Modifier.testTag("preset_scalp_11ema_btn")
                )
                FilterChip(
                    selected = otePresetActive,
                    onClick = { viewModel.applyOteFibPreset(switchToFiveMinute = true) },
                    label = { Text("OTE Fib 5m") },
                    modifier = Modifier.testTag("preset_ote_fib_btn")
                )
                FilterChip(
                    selected = state.overlays.range26,
                    onClick = { viewModel.toggleIndicator(ChartIndicator.RANGE_2_6) },
                    label = { Text("2.6 Range") },
                    modifier = Modifier.testTag("chart_quick_toggle_range26")
                )
                FilterChip(
                    selected = state.replayState.isActive,
                    onClick = viewModel::toggleReplayMode,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = "Toggle Bar Replay",
                            modifier = Modifier.height(16.dp)
                        )
                    },
                    label = { Text(if (state.replayState.isActive) "Exit Replay" else "Bar Replay") },
                    modifier = Modifier.testTag("chart_replay_toggle_btn")
                )
                AssistChip(
                    onClick = {
                        alertPrefillPrice = null
                        showPriceAlertDialog = true
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (activeAlertCount > 0) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone,
                            contentDescription = "Manage custom price alerts",
                            modifier = Modifier.height(16.dp)
                        )
                    },
                    label = { Text(if (activeAlertCount > 0) "Alerts ($activeAlertCount)" else "Set Alert") },
                    modifier = Modifier.testTag("chart_price_alert_chip")
                )
                AssistChip(
                    onClick = { onOpenDualScalpChart(optionChainUnderlying ?: state.symbol) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Splitscreen,
                            contentDescription = "Dual Spot and Option Scalp Chart",
                            modifier = Modifier.height(16.dp)
                        )
                    },
                    label = { Text("Dual Scalp") },
                    modifier = Modifier.testTag("chart_open_dual_scalp_btn")
                )
                AssistChip(
                    onClick = {
                        oneTapStatusMsg = null
                        oneTapRiskOverride = null
                        oneTapSide = com.example.domain.model.OrderSide.BUY
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = "One-tap trade ticket",
                            tint = colors.bullish,
                            modifier = Modifier.height(16.dp)
                        )
                    },
                    label = { Text("1-Tap Trade", fontWeight = FontWeight.Bold) },
                    modifier = Modifier.testTag("chart_one_tap_trade_chip")
                )
            }

            if (state.replayState.isActive) {
                ChartReplayBar(
                    replayState = state.replayState,
                    speed = state.replaySpeed,
                    segment = chartSegment ?: MarketSegment.NSE,
                    onStepBack = viewModel::replayStepBack,
                    onTogglePlay = viewModel::replayTogglePlay,
                    onStepForward = viewModel::replayStepForward,
                    onCycleSpeed = viewModel::cycleReplaySpeed,
                    onJumpToLive = viewModel::replayJumpToLive,
                    onVirtualBuy = viewModel::virtualReplayBuy,
                    onVirtualSell = viewModel::virtualReplaySell,
                    onVirtualClose = viewModel::virtualReplayClose,
                    onVirtualReset = viewModel::virtualReplayReset
                )
            }

            if (state.overlays.renkoSupertrend) {
                AiRenkoControlsStrip(
                    config = state.renkoConfig,
                    analysis = state.analysis,
                    onBrickMultChange = viewModel::setRenkoBrickMultiplier,
                    onAtrSensitivityChange = viewModel::setRenkoAtrSensitivity,
                    onAtrPeriodSelect = viewModel::setRenkoAtrPeriod,
                    onToggleAdaptive = viewModel::toggleRenkoAdaptiveMode,
                    onTogglePriceSource = viewModel::toggleRenkoPriceSource,
                    onReset = viewModel::resetRenkoDefaults
                )
            }

            if (state.overlays.vwapProBands) {
                state.analysis?.let { currentAnalysis ->
                    VwapBandsControlsStrip(
                        config = state.vwapBandsConfig,
                        preferences = state.vwapBandsPreferences,
                        snapshot = currentAnalysis.vwapPro,
                        backtestReport = state.vwapBacktestReport,
                        wallConfluence = state.vwapWallConfluence,
                        confirmedCandleSignals = state.confirmedCandleSignals,
                        candleFamilyBacktest = state.candleFamilyBacktest,
                        alertFeed = state.vwapAlertFeed,
                        segment = chartSegment,
                        symbol = state.symbol,
                        onToggleBandLevel = viewModel::toggleVwapBandLevel,
                        onToggleWeekly = viewModel::toggleVwapWeekly,
                        onToggleSignals = viewModel::toggleVwapSignals,
                        onToggleConfirmedCandles = viewModel::toggleConfirmedCandles,
                        onToggleSource = viewModel::toggleVwapSource,
                        onToggleMcxUsAnchor = viewModel::toggleVwapMcxUsAnchor,
                        onSetMultiplier = viewModel::setVwapMultiplier,
                        onToggleAlertCondition = viewModel::toggleVwapAlertCondition,
                        onToggleAlertDelivery = viewModel::toggleVwapAlertDelivery,
                        onSaveAssetPreset = viewModel::saveVwapPresetForCurrentAssetGroup,
                        onApplyAssetPreset = viewModel::applyVwapPresetForAssetGroup,
                        onTradeSignal = viewModel::prefillTradeFromVwapSignal,
                        onTradeWallPlan = viewModel::prefillTradeFromWallPlan,
                        onOpenScanner = viewModel::openVwapScanner,
                        onReset = viewModel::resetVwapBandsDefaults
                    )
                }
            }

            if (state.overlays.volumeFootprintDelta) {
                state.analysis?.let { currentAnalysis ->
                    TradingViewFootprintControlsStrip(
                        config = state.footprintConfig,
                        snapshot = currentAnalysis.tvFootprint,
                        onSelectMode = viewModel::setFootprintDisplayMode,
                        onSelectImbalance = viewModel::setFootprintImbalanceRatio,
                        onSelectRows = viewModel::setFootprintRows,
                        onToggleValueArea = viewModel::toggleFootprintValueArea,
                        onToggleRays = viewModel::toggleFootprintRays,
                        onToggleUnfinished = viewModel::toggleFootprintUnfinished,
                        onToggleTable = viewModel::toggleFootprintTable
                    )
                }
            }

            if (state.vwapScannerState.isOpen) {
                VwapWatchlistScannerSheet(
                    state = state.vwapScannerState,
                    onDismiss = viewModel::closeVwapScanner,
                    onRefresh = viewModel::refreshVwapScanner,
                    onSelectGroup = viewModel::setVwapScannerFilter,
                    onOpenSymbol = viewModel::selectSymbol
                )
            }

            if (state.isLoadingHistory) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (state.historyNote.isNotBlank()) {
                Text(state.historyNote, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.chartEngine == ChartEngineMode.CANVAS && state.measureMode) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Time & Price Measure Tool active — tap two candles on the chart to inspect Δ Price, Δ %, Bars & Duration.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            ChartEngineToggleRow(
                selected = state.chartEngine,
                onSelect = viewModel::setChartEngine
            )
            ChipRow {
                AssistChip(
                    onClick = { onOpenDualScalpChart(optionChainUnderlying ?: state.symbol) },
                    leadingIcon = {
                        Icon(
                            Icons.Rounded.Splitscreen,
                            contentDescription = "Dual Spot + Option Scalp",
                            modifier = Modifier.height(16.dp)
                        )
                    },
                    label = { Text("Dual Scalp") },
                    modifier = Modifier.testTag("chart_workspace_dual_scalp")
                )
                AssistChip(
                    onClick = { onOpenSpreadChart(state.symbol) },
                    leadingIcon = {
                        Icon(
                            Icons.AutoMirrored.Rounded.CompareArrows,
                            contentDescription = "Spread & Ratio Chart",
                            modifier = Modifier.height(16.dp)
                        )
                    },
                    label = { Text("Spread Ratio") },
                    modifier = Modifier.testTag("chart_workspace_spread")
                )
                AssistChip(
                    onClick = { viewModel.toggleExpanded() },
                    leadingIcon = {
                        Icon(
                            Icons.Rounded.OpenInFull,
                            contentDescription = "Fullscreen Chart",
                            modifier = Modifier.height(16.dp)
                        )
                    },
                    label = { Text("Fullscreen") },
                    modifier = Modifier.testTag("chart_workspace_fullscreen")
                )
                FilterChip(
                    selected = showIcebergDetection,
                    onClick = {
                        val next = !showIcebergDetection
                        showIcebergDetection = next
                        if (next) {
                            val refPx = state.instrument?.ltp?.toDouble()
                                ?: state.analysis?.candles?.lastOrNull()?.close ?: 0.0
                            val vwapPx = state.analysis?.vwap?.lastOrNull()?.vwap
                            val tick = state.instrument?.tickSize?.toDouble() ?: 0.05
                            val lot = state.instrument?.lotSize ?: 1
                            viewModel.ensureIcebergsForCurrentSymbol(refPx, vwapPx, null, null, tick, lot)
                        }
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Rounded.AcUnit,
                            contentDescription = null,
                            modifier = Modifier.height(16.dp)
                        )
                    },
                    label = { Text("Show Iceberg Detection") },
                    modifier = Modifier.testTag("chart_show_iceberg_detection_chip")
                )
            }

            if (showIcebergDetection) {
                val refPx = state.instrument?.ltp?.toDouble()
                    ?: state.analysis?.candles?.lastOrNull()?.close ?: 0.0
                val tick = state.instrument?.tickSize?.toDouble() ?: 0.05
                val lot = state.instrument?.lotSize ?: 1
                com.example.ui.components.IcebergChartOverlayPanel(
                    symbol = state.symbol,
                    currentPrice = refPx,
                    currencySymbol = state.instrument?.segment?.currencySymbol ?: "₹",
                    markers = currentIcebergMarkers,
                    onOpenDomLadder = { showIcebergDomSheet = true },
                    onSimulateAbsorptionTick = {
                        viewModel.simulateIcebergAbsorptionHit(refPx, tick, lot)
                    }
                )
                com.example.ui.components.MultiTierOrderFlowWorkspace(
                    symbol = state.symbol,
                    segment = state.instrument?.segment ?: MarketSegment.NSE,
                    candles = state.analysis?.candles.orEmpty()
                )
            }

            state.amdPocAnalysis?.let { amdSnap ->
                AmdPocLiveStatusStrip(
                    analysis = amdSnap,
                    onSwitchToUnderlying = viewModel::selectSymbol,
                    onOpenAmdTab = { viewModel.selectPanelTab(ChartPanelTab.AMD_POC) }
                )
            }

            val analysis = state.analysis
            if (analysis == null) {
                Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                    Text("Building candles… (need at least 30 bars on ${state.timeframe.label})")
                }
                return@Column
            }

            val window = ChartWindow.of(analysis.candles.size, state.visibleBars, state.panBars)
            val sdZones = remember(analysis.candles, sdZonesOn) {
                if (sdZonesOn) SdZoneOverlay.select(analysis.candles) else emptyList()
            }
            val sdZoneBoxes = remember(sdZones, colors.isDark) { SdZoneOverlay.boxes(analysis.candles, sdZones, colors.isDark) }
            val focus = analysis.setups.firstOrNull { r ->
                val s = r.latest
                s != null && s.state != SetupState.INVALIDATED && s.state != SetupState.EXPIRED
            }?.latest

            state.modalStatusMessage?.let { statusMsg ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = statusMsg,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = viewModel::clearModalStatusMessage) {
                            Text("OK", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            ChartAlertCrossedBanner(
                event = state.triggeredAlertBanner,
                onRearm = viewModel::rearmPriceAlert,
                onDismiss = viewModel::clearTriggeredAlertBanner
            )

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val showSideBySide = maxWidth >= 680.dp &&
                    state.showConfluenceSidePanel &&
                    state.growthvistaConfluence != null

                val chartSurfaceContent: @Composable (Modifier) -> Unit = { chartModifier ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.canvasBg,
                        border = BorderStroke(1.dp, palette.axisDivider),
                        modifier = chartModifier.testTag("panel_chart_container")
                    ) {
                        Box(Modifier.fillMaxWidth()) {
                            if (state.chartEngine == ChartEngineMode.TRADINGVIEW) {
                                TradingViewChartPanel(
                                    symbol = state.symbol,
                                    analysis = analysis,
                                    overlays = state.overlays,
                                    lowerPane = state.lowerPane,
                                    focusSetup = focus,
                                    chartStyle = state.tvChartStyle,
                                    logScale = state.tvLogScale,
                                    magnetCrosshair = state.tvMagnetCrosshair,
                                    zoomCommandSeq = state.tvZoomCommandSeq,
                                    zoomDirection = state.tvZoomDirection,
                                    onSelectChartStyle = viewModel::setTvChartStyle,
                                    onToggleLogScale = viewModel::toggleTvLogScale,
                                    onToggleMagnetCrosshair = viewModel::toggleTvMagnetCrosshair,
                                    onFallbackToCanvas = { viewModel.setChartEngine(ChartEngineMode.CANVAS) },
                                    tradeOverlayLines = tradeOverlayLines,
                                    priceAlertLines = priceAlertLines,
                                    camarillaLevels = state.camarillaLevels,
                                    fibonacciLevels = state.fibonacciLevels,
                                    engineeredLiquidity = state.engineeredLiquidity,
                                    trendikaterrTtc = state.trendikaterrTtc,
                                    liquidityProfiler = state.liquidityDeltaProfiler,
                                    oteEvaluation = if (state.overlays.oteFib) state.oteFibEvaluation else null,
                                    range26Result = if (state.overlays.range26) state.range26Result else null,
                                    sdZoneBoxes = sdZoneBoxes,
                                    vwapBandsConfig = state.vwapBandsConfig,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(520.dp)
                                        .padding(2.dp)
                                )
                            } else {
                                val showLower = state.lowerPane != LowerPane.VOLUME || state.overlays.volume
                                Column(Modifier.padding(2.dp)) {
                                    PriceChartCanvas(
                                        analysis = analysis,
                                        overlays = state.overlays,
                                        window = window,
                                        focusSetup = focus,
                                        palette = palette,
                                        symbol = state.symbol,
                                        isLiveStream = !state.replayState.isActive,
                                        priceAlertLines = priceAlertLines,
                                        measureMode = state.measureMode,
                                        measureStartIndex = state.measureStartIndex,
                                        measureEndIndex = state.measureEndIndex,
                                        selectedPatternId = state.selectedPattern?.id,
                                        onPatternTap = viewModel::selectPattern,
                                        selectedZonexSetupId = state.selectedZonexSetup?.id,
                                        onZonexSetupTap = viewModel::selectZonexSetup,
                                        onMeasureTap = viewModel::onMeasureTap,
                                        onPinchZoom = viewModel::zoomByScale,
                                        onPanBars = { delta -> viewModel.panByBars(delta, analysis.candles.size) },
                                        tradeOverlayLines = tradeOverlayLines,
                                        pricePickActive = state.tradeOnChart.activePickTarget != ChartTapPickTarget.NONE ||
                                            state.tradeOnChart.directTapTradeMode,
                                        onPriceTap = viewModel::onChartPriceTapped,
                                        amdPocAnalysis = state.amdPocAnalysis,
                                        camarillaLevels = state.camarillaLevels,
                                        fibonacciLevels = state.fibonacciLevels,
                                        engineeredLiquidity = state.engineeredLiquidity,
                                        trendikaterrTtc = state.trendikaterrTtc,
                                        liquidityProfiler = state.liquidityDeltaProfiler,
                                        oteEvaluation = if (state.overlays.oteFib) state.oteFibEvaluation else null,
                                        range26Result = if (state.overlays.range26) state.range26Result else null,
                                        sdZones = sdZones,
                                        draggablePosition = state.openPosition,
                                        segment = chartSegment ?: MarketSegment.NSE,
                                        tickSize = state.instrument?.tickSize?.toDouble() ?: 0.05,
                                        onMoveAlertLine = viewModel::moveAlertLine,
                                        onMovePositionRiskLine = viewModel::movePositionRiskLine,
                                        onMoveDraftRiskLine = viewModel::moveDraftRiskLine,
                                        vwapBandsConfig = state.vwapBandsConfig,
                                        vwapWallConfluence = state.vwapWallConfluence,
                                        confirmedCandleSignals = state.confirmedCandleSignals,
                                        showConfirmedCandles = state.vwapBandsPreferences.showConfirmedCandles,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(if (showLower) 380.dp else 500.dp)
                                            .testTag("chart_price_canvas")
                                    )
                                    if (showLower) {
                                        LowerPaneCanvas(
                                            analysis = analysis,
                                            pane = state.lowerPane,
                                            window = window,
                                            showDivergences = state.overlays.divergences,
                                            palette = palette,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(120.dp)
                                        )
                                    }
                                }
                            }

                            if (state.overlays.chartPatterns && analysis.chartPatterns.isNotEmpty()) {
                                ChartPatternFloatingStrip(
                                    patterns = analysis.chartPatterns,
                                    selectedPatternId = state.selectedPattern?.id,
                                    onSelectPattern = viewModel::selectPattern,
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(
                                            top = if (state.chartEngine == ChartEngineMode.TRADINGVIEW) 46.dp else 24.dp,
                                            start = 8.dp,
                                            end = 66.dp
                                        )
                                )
                                ChartPatternBreakoutTooltip(
                                    pattern = state.selectedPattern,
                                    aiState = state.selectedPatternAiState,
                                    onVerifyWithAi = viewModel::verifyPatternWithAi,
                                    onTradeBreakout = { pat ->
                                        viewModel.dismissPatternTooltip()
                                        onTrade(viewModel.buildPatternOrderRoute(pat))
                                    },
                                    onDismiss = viewModel::dismissPatternTooltip,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(horizontal = 10.dp, vertical = 10.dp)
                                )
                            }
                            if (state.overlays.zonexScanners && analysis.zonexOverlay.setups.isNotEmpty()) {
                                val topOffset = (if (state.chartEngine == ChartEngineMode.TRADINGVIEW) 46.dp else 24.dp) +
                                    (if (state.overlays.chartPatterns && analysis.chartPatterns.isNotEmpty()) 36.dp else 0.dp)
                                ZonexFloatingStrip(
                                    setups = analysis.zonexOverlay.setups,
                                    selectedSetupId = state.selectedZonexSetup?.id,
                                    onSelectSetup = viewModel::selectZonexSetup,
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(top = topOffset, start = 8.dp, end = 66.dp)
                                )
                                ZonexSetupTooltip(
                                    setup = state.selectedZonexSetup,
                                    onTradeSetup = { setup ->
                                        viewModel.dismissZonexTooltip()
                                        onTrade(viewModel.buildZonexOrderRoute(setup))
                                    },
                                    onDismiss = viewModel::dismissZonexTooltip,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(horizontal = 10.dp, vertical = 10.dp)
                                )
                            }
                            if (state.chartEngine == ChartEngineMode.CANVAS) {
                                state.tradeOnChart.tappedOrderPrice?.let { tapPx ->
                                    ChartTapOrderOverlayBar(
                                        symbol = state.symbol,
                                        tappedPrice = tapPx,
                                        ltp = state.instrument?.ltp?.toDouble(),
                                        lots = state.tradeOnChart.lots,
                                        lotSize = state.instrument?.lotSize ?: 1,
                                        segment = state.instrument?.segment ?: MarketSegment.NSE,
                                        isSubmitting = state.tradeOnChart.isSubmitting,
                                        onPlaceOrder = viewModel::placeDirectChartPriceOrder,
                                        onDismiss = viewModel::dismissTappedOrderBar,
                                        onSetPriceAlert = {
                                            alertPrefillPrice = BigDecimal.valueOf(tapPx).setScale(2, RoundingMode.HALF_UP)
                                            viewModel.dismissTappedOrderBar()
                                            showPriceAlertDialog = true
                                        },
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(horizontal = 10.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (showSideBySide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        chartSurfaceContent(Modifier.weight(0.64f))
                        state.growthvistaConfluence?.let { confluence ->
                            SignalConfluenceSidePanel(
                                confluence = confluence,
                                signal = state.growthvistaSignal,
                                optionChainUnderlying = optionChainUnderlying,
                                onOpenOrderTicket = { onTrade(viewModel.buildGrowthvistaOrderRoute()) },
                                onOpenOptionChainModal = {
                                    optionChainUnderlying?.let(viewModel::openOptionChainModal)
                                },
                                onApplyGrowthvistaPreset = { viewModel.applyGrowthvistaAnalyticalPreset() },
                                modifier = Modifier.weight(0.36f)
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        chartSurfaceContent(Modifier.fillMaxWidth())
                        if (state.showConfluenceSidePanel) {
                            state.growthvistaConfluence?.let { confluence ->
                                SignalConfluenceSidePanel(
                                    confluence = confluence,
                                    signal = state.growthvistaSignal,
                                    optionChainUnderlying = optionChainUnderlying,
                                    onOpenOrderTicket = { onTrade(viewModel.buildGrowthvistaOrderRoute()) },
                                    onOpenOptionChainModal = {
                                        optionChainUnderlying?.let(viewModel::openOptionChainModal)
                                    },
                                    onApplyGrowthvistaPreset = { viewModel.applyGrowthvistaAnalyticalPreset() },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }

            if (state.tradeOnChart.expanded) {
                TradeOnChartDock(
                    symbol = state.symbol,
                    instrument = state.instrument,
                    openPosition = state.openPosition,
                    state = state.tradeOnChart,
                    onAdjustLots = viewModel::setTradeLots,
                    onSelectOrderType = viewModel::setTradeOrderType,
                    onToggleProduct = viewModel::toggleTradeProductType,
                    onSelectRiskPreset = viewModel::setTradeRiskPreset,
                    onSelectPickTarget = viewModel::setTradeTapPickTarget,
                    onClearDraftLevels = viewModel::clearTradeDraftLevels,
                    onPlaceOrder = viewModel::placeTradeOnChartOrder,
                    onExitPosition = viewModel::exitOpenPositionOnChart,
                    onOpenFullTicket = { onTrade(InstrumentDetailRoute(state.symbol)) },
                    pendingOrders = state.pendingOrders,
                    onCancelPendingOrder = viewModel::cancelPendingOrderOnChart,
                    onToggleDirectTapTrade = viewModel::toggleDirectTapTradeMode,
                    priceFreshness = state.priceFreshness
                )
            }

            IndicesStopChartPanel(
                state = state.indicesStopChart,
                onSelectIndex = viewModel::selectIndicesStopIndex,
                onRefresh = viewModel::refreshIndicesStopChart,
                onStrikeTapped = viewModel::onIndicesStopStrikeTapped
            )

            if (state.chartEngine == ChartEngineMode.CANVAS) {
                val maxPan = (analysis.candles.size - state.visibleBars).coerceAtLeast(0)
                if (maxPan > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Scroll back", style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = state.panBars.toFloat().coerceIn(0f, maxPan.toFloat()),
                            onValueChange = { viewModel.setPan(it.toInt()) },
                            valueRange = 0f..maxPan.toFloat(),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                        )
                    }
                }
            }

            ChipRow {
                LowerPane.entries.forEach { pane ->
                    FilterChip(
                        selected = state.lowerPane == pane,
                        onClick = { viewModel.setLowerPane(pane) },
                        label = { Text(pane.label) }
                    )
                }
            }

            LegendRow(palette)

            if (state.overlays.liquidityDeltaProfiler && state.liquidityProfilerConfig.showDashboard) {
                state.liquidityDeltaProfiler?.let { prof ->
                    LiquidityDeltaProfilerHudCard(
                        result = prof,
                        onOpenSettings = { showLiquidityProfilerSettings = true }
                    )
                }
            }
            if (state.overlays.trendikaterrTtc) {
                state.trendikaterrTtc?.let { ttc ->
                    TrendikaterrTtcHudCard(hud = ttc.hud)
                }
            }
            if (state.overlays.engineeredLiquidity) {
                state.engineeredLiquidity?.let { el ->
                    EngineeredLiquiditySummaryCard(overlay = el)
                }
            }
            if (state.overlays.camarillaLevels) {
                state.camarillaLevels?.let { cam ->
                    CamarillaLevelsSummaryCard(levels = cam, lastClose = analysis.lastClose)
                }
            }
            if (state.overlays.fibonacciLevels) {
                state.fibonacciLevels?.let { fib ->
                    FibonacciLevelsSummaryCard(levels = fib)
                }
            }
            if (state.overlays.halfTrendEngine ||
                state.overlays.luxyUtGodMode ||
                state.overlays.trendTargetRibbon ||
                state.overlays.selfAwareTrend ||
                state.overlays.precisionSniper ||
                state.overlays.sessionVolumeProfile ||
                state.overlays.volumeFootprintDelta ||
                state.overlays.insideBarPro ||
                state.overlays.fiveEmaReversal ||
                state.overlays.fvgIfvgPro ||
                state.overlays.liquiditySweepPro
            ) {
                TradingViewIndicatorsSummaryCard(a = analysis, overlays = state.overlays)
            }

            OrderflowSuitePanel(
                snapshot = state.orderflow,
                selectedPreset = state.footprintColorPreset,
                onSelectPreset = viewModel::setFootprintColorPreset
            )

            AiSecondOpinionCard(
                title = "AI Chart Structure Read",
                subtitle = "Interprets ${state.timeframe.label} SMC trend, zones, volume delta & recent candles",
                ctaLabel = "Analyze Chart with AI",
                aiState = state.aiChartState,
                onAnalyze = viewModel::analyzeChartWithAi,
                ctaTestTag = "chart_ai_analyze_button",
                connectionStatus = state.aiConnectionStatus,
                onSwitchModel = viewModel::switchAiModel,
                onOpenAiSettings = onOpenFeedSettings
            )

            AiChartPatternsPanel(
                analysis = analysis,
                selectedPatternId = state.selectedPattern?.id,
                onSelectPattern = viewModel::selectPattern,
                onTradeBreakout = { pat -> onTrade(viewModel.buildPatternOrderRoute(pat)) }
            )

            ZonexChartSetupsPanel(
                analysis = analysis,
                selectedSetupId = state.selectedZonexSetup?.id,
                onSelectSetup = viewModel::selectZonexSetup,
                onTradeSetup = { setup -> onTrade(viewModel.buildZonexOrderRoute(setup)) }
            )

            SetupsPanel(
                reports = analysis.setups,
                candles = analysis.candles,
                riskPercent = state.riskPercent,
                onRiskChange = viewModel::setRiskPercent,
                quantityFor = viewModel::suggestedQuantity,
                onTrade = { setup, ratio -> viewModel.buildOrderRoute(setup, ratio)?.let(onTrade) }
            )
            AiRenkoSupertrendPanel(analysis)
            RedBarIndicatorPanel(analysis)
            StructurePanel(analysis)
            LiquidityPanel(analysis)
            SessionModelPanel(state)
            PivotPanel(analysis)
            VolumeFlowPanel(analysis)
            DivergencePanel(analysis)
            QuantPanel(analysis)
            Text(
                "Paper-trading analytics only — not investment advice. Signals are computed on closed candles; " +
                    "on the simulator, history is synthetic until real exchange history loads.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 24.dp)
            )
        }
    }

    if (showMtfa) {
        MtfaSheet(
            state = mtfaState,
            symbol = state.symbol,
            onRun = viewModel::runMtfa,
            onDismiss = { showMtfa = false }
        )
    }

    if (showIcebergDomSheet) {
        val refPx = state.instrument?.ltp?.toDouble()
            ?: state.analysis?.candles?.lastOrNull()?.close ?: 100.0
        val vwapPx = state.analysis?.vwap?.lastOrNull()?.vwap
        val tick = state.instrument?.tickSize?.toDouble() ?: 0.05
        val lot = state.instrument?.lotSize ?: 1
        val domSnapshot = remember(selectedDomDepth, refPx, tick, currentIcebergMarkers, icebergOrders, state.symbol) {
            viewModel.buildDomSnapshot(selectedDomDepth, refPx, tick)
        }
        com.example.ui.components.IcebergDomLadderSheet(
            snapshot = domSnapshot,
            currencySymbol = state.instrument?.segment?.currencySymbol ?: "₹",
            selectedDepth = selectedDomDepth,
            onSelectDepth = { selectedDomDepth = it },
            onSimulateHit = { viewModel.simulateIcebergAbsorptionHit(refPx, tick, lot) },
            onRespawnWalls = { viewModel.respawnIcebergWalls(refPx, vwapPx, null, null, tick, lot) },
            onDismiss = { showIcebergDomSheet = false }
        )
    }
    if (showIndicatorSettings) {
        ChartIndicatorSettingsSheet(
            activeIndicators = state.activeIndicators,
            savedDefaultPreset = state.savedDefaultPreset,
            hasUnsavedChanges = state.hasUnsavedPresetChanges,
            presetSavedFeedback = state.presetSavedFeedback,
            onToggleIndicator = viewModel::toggleIndicator,
            onSaveAsDefault = viewModel::saveIndicatorsAsDefault,
            onResetToDefaults = viewModel::resetIndicatorsToDefaultPreset,
            onDismiss = {
                viewModel.dismissPresetSavedFeedback()
                showIndicatorSettings = false
            }
        )
    }

    if (showLiquidityProfilerSettings) {
        LiquidityDeltaProfilerSettingsSheet(
            config = state.liquidityProfilerConfig,
            onUpdate = viewModel::updateLiquidityProfilerConfig,
            onReset = viewModel::resetLiquidityProfilerConfig,
            onDismiss = { showLiquidityProfilerSettings = false }
        )
    }

    OptionChainModalSheet(
        state = state.optionChainModal,
        spotChartButtonLabel = "Analyze ${state.symbol} 5m Chart",
        onSelectExpiry = viewModel::selectOptionChainModalExpiry,
        onRefresh = viewModel::refreshOptionChainModal,
        onSelectOptionContract = { leg ->
            viewModel.selectOptionLegForAnalyticalChart(
                leg = leg,
                onOpenContractChart = onOpenOptionContractChart,
                onOpenFallbackOrderTicket = onTrade
            )
        },
        onAnalyzeSpotChart = viewModel::dismissOptionChainModal,
        onOpenFullOptionChain = onOpenOptionChain,
        onDismiss = viewModel::dismissOptionChainModal
    )

    if (showPriceAlertDialog) {
        val alertInstrument = state.instrument ?: run {
            val seg = if (state.symbol.contains("USD", ignoreCase = true)) MarketSegment.CRYPTO else MarketSegment.NSE
            val fallbackPx = BigDecimal.valueOf(
                state.analysis?.lastClose?.takeIf { it > 0.0 } ?: 100.0
            ).setScale(2, RoundingMode.HALF_UP)
            Instrument(
                symbol = state.symbol,
                displayName = state.symbol,
                segment = seg,
                type = InstrumentType.STOCK,
                lotSize = 1,
                tickSize = BigDecimal("0.05"),
                ltp = fallbackPx,
                previousClose = fallbackPx,
                dayHigh = fallbackPx,
                dayLow = fallbackPx,
                volume = 0L
            )
        }
        SetPriceAlertDialog(
            instrument = alertInstrument,
            existingAlerts = state.priceAlerts,
            hasNotificationPermission = state.hasNotificationPermission,
            onCreateAlert = { targetPrice, condition, note ->
                viewModel.createPriceAlert(targetPrice, condition, note)
            },
            onCreateIndicatorAlert = { kind, note ->
                viewModel.createIndicatorAlert(kind, note)
            },
            onDeleteAlert = viewModel::deletePriceAlert,
            onRearmAlert = viewModel::rearmPriceAlert,
            onDismiss = { showPriceAlertDialog = false },
            initialTargetPrice = alertPrefillPrice
        )
    }

    val activeOneTapSide = oneTapSide
    if (activeOneTapSide != null) {
        val ticket = remember(activeOneTapSide, oneTapRiskOverride, state.instrument?.ltp, state.analysis?.lastClose, state.riskPercent) {
            viewModel.buildOneTapTicket(activeOneTapSide, oneTapRiskOverride)
        }
        if (ticket != null) {
            OneTapChartTradeSheet(
                ticket = ticket,
                statusMessage = oneTapStatusMsg,
                onSwitchSide = {
                    oneTapSide = it
                    oneTapStatusMsg = null
                },
                onChangeRiskPercent = { pct ->
                    oneTapRiskOverride = pct
                    viewModel.setRiskPercent(pct)
                },
                onConfirmOrder = {
                    viewModel.placeOneTapOrder(ticket) { ok, msg ->
                        oneTapStatusMsg = msg
                        if (ok) {
                            oneTapSide = null
                        }
                    }
                },
                onOpenFullTicket = {
                    oneTapSide = null
                    onTrade(viewModel.buildOneTapRoute(ticket))
                },
                onDismiss = {
                    oneTapSide = null
                    oneTapStatusMsg = null
                }
            )
        }
    }
}

private fun isOverlayOn(o: ChartOverlays, key: OverlayKey): Boolean = when (key) {
    OverlayKey.CHART_PATTERNS -> o.chartPatterns
    OverlayKey.RENKO_SUPERTREND -> o.renkoSupertrend
    OverlayKey.VOLUME -> o.volume
    OverlayKey.SMA_20 -> o.sma20
    OverlayKey.RED_BAR -> o.redBar
    OverlayKey.FIRST_RED_RANGE -> o.firstRedRange
    OverlayKey.EMA_9_21 -> o.ema921 || o.ema9 || o.ema21
    OverlayKey.EMA_50_200 -> o.ema50200 || o.ema50
    OverlayKey.BOLLINGER -> o.bollinger
    OverlayKey.VWAP -> o.vwap
    OverlayKey.VWAP_BANDS -> o.vwapBands
    OverlayKey.HTF -> o.htfShadow
    OverlayKey.PIVOTS -> o.pivots
    OverlayKey.SMC -> o.smcZones
    OverlayKey.LIQUIDITY -> o.liquidity
    OverlayKey.STRUCTURE -> o.structure
    OverlayKey.PD -> o.premiumDiscount
    OverlayKey.VP -> o.volumeProfile
    OverlayKey.DIVERGENCE -> o.divergences
    OverlayKey.SETUP -> o.setupLevels
    OverlayKey.AMD_FRVP_DELTA -> o.amdFrvpDelta
    OverlayKey.DELTA_PROFILE -> o.deltaProfile
    OverlayKey.CAMARILLA -> o.camarillaLevels
    OverlayKey.FIBONACCI -> o.fibonacciLevels
    OverlayKey.ENGINEERED_LIQUIDITY -> o.engineeredLiquidity
    OverlayKey.TRENDIKATERR_TTC -> o.trendikaterrTtc
    OverlayKey.LIQUIDITY_DELTA_PROFILER -> o.liquidityDeltaProfiler
    OverlayKey.OTE_FIB -> o.oteFib
    OverlayKey.RANGE_2_6 -> o.range26
    OverlayKey.VWAP_PRO_BANDS -> o.vwapProBands
    OverlayKey.HALF_TREND_ENGINE -> o.halfTrendEngine
    OverlayKey.LUXY_UT_GOD_MODE -> o.luxyUtGodMode
    OverlayKey.TREND_TARGET_RIBBON -> o.trendTargetRibbon
    OverlayKey.SELF_AWARE_TREND -> o.selfAwareTrend
    OverlayKey.PRECISION_SNIPER -> o.precisionSniper
    OverlayKey.SESSION_VOLUME_PROFILE -> o.sessionVolumeProfile
    OverlayKey.VOLUME_FOOTPRINT_DELTA -> o.volumeFootprintDelta
    OverlayKey.INSIDE_BAR_PRO -> o.insideBarPro
    OverlayKey.FIVE_EMA_REVERSAL -> o.fiveEmaReversal
    OverlayKey.FVG_IFVG_PRO -> o.fvgIfvgPro
    OverlayKey.LIQUIDITY_SWEEP_PRO -> o.liquiditySweepPro
    OverlayKey.VOLUME_HEATMAP -> o.volumeHeatmap
    OverlayKey.DELTA_HEATMAP -> o.deltaHeatmap
    OverlayKey.LIQUIDITY_6_TYPES -> o.liquidity6Types
    OverlayKey.SMC_PLAYBOOK -> o.smcPlaybook
    OverlayKey.MULTI_TF_VP -> o.multiTfVp
    OverlayKey.DOUBLE_POC -> o.doublePoc
    OverlayKey.CVD_VWAP_TRAP -> o.cvdVwapTrap
    OverlayKey.MMC_CONCEPTS -> o.mmcConcepts
    OverlayKey.ZONEX_SCANNERS -> o.zonexScanners
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChartEngineToggleRow(
    selected: ChartEngineMode,
    onSelect: (ChartEngineMode) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("panel_chart_engine_toggle"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = "Chart Engine",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (selected == ChartEngineMode.TRADINGVIEW) {
                    "TradingView Engine • Full Indicators, Heatmaps & Profiles • Log/Magnet"
                } else {
                    "Native Canvas • Dual Vol/Δ Profile, HeatCharting Heatmaps & Footprint"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        SingleChoiceSegmentedButtonRow {
            ChartEngineMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = selected == mode,
                    onClick = { onSelect(mode) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = ChartEngineMode.entries.size
                    ),
                    icon = {
                        Icon(
                            imageVector = if (mode == ChartEngineMode.TRADINGVIEW) {
                                Icons.Rounded.CandlestickChart
                            } else {
                                Icons.AutoMirrored.Rounded.ShowChart
                            },
                            contentDescription = null
                        )
                    },
                    modifier = Modifier.testTag(
                        if (mode == ChartEngineMode.TRADINGVIEW) "chart_engine_tradingview" else "chart_engine_canvas"
                    ),
                    label = {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        content()
    }
}

@Composable
private fun LegendRow(palette: ChartPalette) {
    ChipRow {
        LegendDot("AI Patterns", Color(0xFF00E5A3))
        LegendDot("AI Renko ST", Color(0xFF00E676))
        LegendDot("11 EMA (Blue/Grn/Red)", Color(0xFF2962FF))
        LegendDot("Camarilla / Fib", palette.amber)
        LegendDot("Eng. Liquidity", palette.cyan)
        LegendDot("SMA20", Color(0xFFFACC15))
        LegendDot("1st Red / 12:45", palette.bear)
        LegendDot("EMA9", palette.cyan)
        LegendDot("EMA21", palette.amber)
        LegendDot("EMA50", palette.violet)
        LegendDot("EMA200", palette.text)
        LegendDot("VWAP ±1/2/3σ", palette.primary)
        LegendDot("±1 SD", Color(0xFF00897B))
        LegendDot("±2 SD", Color(0xFFE53935))
        LegendDot("±3 SD", Color(0xFFAB47BC))
        LegendDot("FVG", palette.violet)
        LegendDot("★ Institutional", palette.amber)
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Text("● $label", color = color, style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun KeyValue(key: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(key, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MonoPriceSmall, color = valueColor, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SetupsPanel(
    reports: List<StyleSetupReport>,
    candles: List<Candle>,
    riskPercent: Double,
    onRiskChange: (Double) -> Unit,
    quantityFor: (EmaCrossSetup) -> Int,
    onTrade: (EmaCrossSetup, Double) -> Unit
) {
    val colors = LocalTradingColors.current
    Panel("EMA CROSSOVER → RETEST → BREAK SETUPS") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Risk per trade ${String.format(Locale.US, "%.1f", riskPercent)}%", style = MaterialTheme.typography.bodySmall)
            Slider(
                value = riskPercent.toFloat(),
                onValueChange = { onRiskChange(it.toDouble()) },
                valueRange = 0.25f..3f,
                modifier = Modifier.weight(1f).padding(start = 8.dp)
            )
        }
        reports.forEach { report ->
            val s = report.latest
            Text(
                "${report.style.label} • ${report.style.pairLabel}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            if (s == null) {
                Text("No ${report.style.pairLabel} crossover in loaded history.", style = MaterialTheme.typography.bodySmall)
            } else {
                val isLong = s.direction == SignalDirection.LONG
                val dirColor = if (isLong) colors.bullish else colors.bearish
                KeyValue("Direction", if (isLong) "BUY (bullish cross)" else "SELL (bearish cross)", dirColor)
                KeyValue("State", s.state.label, if (s.state == SetupState.TRIGGERED) dirColor else MaterialTheme.colorScheme.onSurface)
                formatSetupTimestampIst(candles, s.crossIndex)?.let {
                    KeyValue("Setup Time (Cross)", it, MaterialTheme.colorScheme.primary)
                }
                formatSetupTimestampIst(candles, s.retestIndex)?.let {
                    KeyValue("Retest Time", it)
                }
                formatSetupTimestampIst(candles, s.triggerIndex)?.let {
                    KeyValue("Trigger Time", it, dirColor)
                }
                KeyValue("Crossover candle H / L", "${f2(s.crossHigh)} / ${f2(s.crossLow)}")
                KeyValue("Trigger (close beyond)", f2(s.triggerLevel), colors.amber)
                s.retestExtreme?.let { KeyValue(if (isLong) "Retest swing low" else "Retest swing high", f2(it)) }
                s.entry?.let { KeyValue("Entry", f2(it)) }
                s.stopLoss?.let { KeyValue("Stop loss", f2(it), colors.bearish) }
                if (s.state == SetupState.TRIGGERED) {
                    KeyValue("Max R reached / outcome", "${String.format(Locale.US, "%.2f", s.maxRReached)}R • ${s.outcome.name}")
                    KeyValue("Suggested qty @ ${String.format(Locale.US, "%.1f", riskPercent)}% risk", quantityFor(s).toString())
                }
                KeyValue("Volume > MA20 on break", if (s.volumeConfirmed) "Yes" else "No")
                s.nearestOpposingLevel?.let { KeyValue(if (isLong) "Nearest resistance" else "Nearest support", f2(it)) }
                if (s.targets.isNotEmpty() && (s.state == SetupState.TRIGGERED || s.state == SetupState.AWAITING_BREAK)) {
                    Text("Risk : Reward ladder (tap to prefill order)", style = MaterialTheme.typography.labelSmall)
                    ChipRow {
                        s.targets.forEach { t ->
                            AssistChip(
                                onClick = { onTrade(s, t.ratio) },
                                label = { Text("${t.label}  ${f2(t.price)}") }
                            )
                        }
                    }
                } else if (s.state == SetupState.AWAITING_BREAK || s.state == SetupState.AWAITING_RETEST) {
                    OutlinedButton(onClick = { onTrade(s, 2.0) }) {
                        Text("Prefill stop-entry order at trigger (1:2)")
                    }
                }
                s.reasons.forEach { r ->
                    Text("• $r", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            report.backtest?.let { bt ->
                Text(
                    "Backtest on loaded history @1:${String.format(Locale.US, "%.0f", bt.targetRatio)}: ${bt.trades} trades • " +
                        "win ${String.format(Locale.US, "%.0f", bt.winRate * 100)}% • expectancy ${String.format(Locale.US, "%.2f", bt.expectancyR)}R • " +
                        "PF ${if (bt.profitFactor.isInfinite()) "∞" else String.format(Locale.US, "%.2f", bt.profitFactor)} • " +
                        "max DD ${String.format(Locale.US, "%.1f", bt.maxDrawdownR)}R • Kelly ${String.format(Locale.US, "%.0f", bt.kellyFraction * 100)}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun AiRenkoControlsStrip(
    config: AiRenkoConfig,
    analysis: ChartAnalysis?,
    onBrickMultChange: (Double) -> Unit,
    onAtrSensitivityChange: (Double) -> Unit,
    onAtrPeriodSelect: (Int) -> Unit,
    onToggleAdaptive: () -> Unit,
    onTogglePriceSource: () -> Unit,
    onReset: () -> Unit
) {
    val colors = LocalTradingColors.current
    val st = analysis?.renkoSupertrend
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("renko_controls_card")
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "AI RENKO ST CONTROLS",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (st != null && st.currentTrail != null) {
                        val bull = st.currentBullish
                        val sigColor = if (bull) colors.bullish else colors.bearish
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = sigColor.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, sigColor.copy(alpha = 0.45f)),
                            modifier = Modifier.testTag("renko_live_signal_badge")
                        ) {
                            Text(
                                text = "${if (bull) "▲ BUY" else "▼ SELL"} • Trail ${f2(st.currentTrail)}",
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold,
                                color = sigColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                TextButton(
                    onClick = onReset,
                    modifier = Modifier.testTag("renko_reset_button")
                ) {
                    Text("Reset", style = MaterialTheme.typography.labelSmall)
                }
            }

            // Brick Size Multiplier Slider
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val brickPts = st?.currentBrickSize?.takeIf { it > 0.0 }?.let { " (${f2(it)})" } ?: ""
                Text(
                    text = "Brick ${String.format(Locale.US, "%.2f", config.brickSizeMultiplier)}x$brickPts",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Slider(
                    value = config.brickSizeMultiplier.toFloat(),
                    onValueChange = { onBrickMultChange(it.toDouble()) },
                    valueRange = 0.30f..2.50f,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("renko_brick_size_slider")
                )
            }

            // ATR Sensitivity Slider
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val effFactor = st?.currentFactor?.let { " (Eff ${String.format(Locale.US, "%.2f", it)}x)" } ?: ""
                Text(
                    text = "ATR Sens ${String.format(Locale.US, "%.1f", config.atrSensitivity)}x$effFactor",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Slider(
                    value = config.atrSensitivity.toFloat(),
                    onValueChange = { onAtrSensitivityChange(it.toDouble()) },
                    valueRange = 1.2f..4.5f,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("renko_atr_sensitivity_slider")
                )
            }

            // ATR Period + Adaptive Volatility Toggle Chips
            ChipRow {
                Text("ATR", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf(7, 10, 14, 21).forEach { period ->
                    FilterChip(
                        selected = config.atrPeriod == period,
                        onClick = { onAtrPeriodSelect(period) },
                        label = { Text("$period") },
                        modifier = Modifier.testTag("renko_atr_period_$period")
                    )
                }
                FilterChip(
                    selected = config.adaptiveMode,
                    onClick = onToggleAdaptive,
                    label = { Text(if (config.adaptiveMode) "Adaptive AI: ON" else "Adaptive AI: OFF") },
                    modifier = Modifier.testTag("renko_adaptive_toggle")
                )
                FilterChip(
                    selected = config.priceSource == RenkoPriceSource.HLC3,
                    onClick = onTogglePriceSource,
                    label = { Text("Source: ${config.priceSource.label}") },
                    modifier = Modifier.testTag("renko_price_source_toggle")
                )
            }
        }
    }
}

@Composable
private fun AiRenkoSupertrendPanel(a: ChartAnalysis) {
    val colors = LocalTradingColors.current
    val st = a.renkoSupertrend
    Panel("AI RENKO SUPERTREND • INSTITUTIONAL ENGINE") {
        val trendColor = if (st.currentBullish) colors.bullish else colors.bearish
        KeyValue("Renko Trend", if (st.currentBullish) "BULLISH ↑" else "BEARISH ↓", trendColor)
        KeyValue("Adaptive Trail Stop", f2(st.currentTrail), trendColor)
        KeyValue("Adaptive Brick Size", "${f2(st.currentBrickSize)} (${st.totalBricksFormed} bricks)")
        KeyValue(
            "Volatility Regime (ATR7/21)",
            "${st.volatilityRegime.label} • ${String.format(Locale.US, "%.2f", st.volatilityRatio)}x"
        )
        KeyValue("Adaptive Supertrend Factor", String.format(Locale.US, "%.2fx ATR", st.currentFactor))
        KeyValue(
            "ADX(14) Chop Filter",
            st.currentAdx?.let {
                "${String.format(Locale.US, "%.1f", it)} • ${if (st.isChoppyMarket) "CHOPPY (Caution)" else "TRENDING"}"
            } ?: "--",
            if (st.isChoppyMarket) colors.amber else colors.bullish
        )
        KeyValue(
            "Supertrend(${st.appliedConfig.atrPeriod}, ${String.format(Locale.US, "%.1f", st.appliedConfig.atrSensitivity)}) Confluence",
            if (st.supertrendConfluent) {
                "CONFLUENT (${if (st.supertrendBullish) "BULL" else "BEAR"})"
            } else {
                "DIVERGENT (Waiting Confirmation)"
            },
            if (st.supertrendConfluent) colors.bullish else colors.amber
        )
        KeyValue("Price Source", st.appliedConfig.priceSource.label)
        KeyValue(
            "EMA 21/50 Confirmation",
            if (st.emaAligned) "ALIGNED" else "Counter-trend / Neutral",
            if (st.emaAligned) colors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (st.signals.isNotEmpty()) {
            Text("Recent Adaptive Renko Flips", style = MaterialTheme.typography.labelSmall)
            st.signals.takeLast(3).reversed().forEach { sig ->
                val barsAgo = (a.candles.lastIndex - sig.index).coerceAtLeast(0)
                val sigCol = when {
                    sig.conviction == RenkoConviction.CHOP_FILTERED -> colors.amber
                    sig.isBullish -> colors.bullish
                    else -> colors.bearish
                }
                KeyValue(
                    "${if (sig.isBullish) "BUY" else "SELL"} (${barsAgo}b ago)",
                    "${f2(sig.price)} • ${sig.conviction.label}",
                    sigCol
                )
            }
        }
    }
}

@Composable
private fun RedBarIndicatorPanel(a: ChartAnalysis) {
    val colors = LocalTradingColors.current
    val rb = a.redBar
    Panel("RED BAR INDICATOR • FIRST RED & 12:45 BREAKOUT") {
        val fr = rb.firstRedRange
        if (fr == null) {
            Text("No red reference candle detected in current session yet.", style = MaterialTheme.typography.bodySmall)
        } else {
            val statusColor = when (fr.status) {
                RedBarBreakoutStatus.BREAKOUT_UP -> colors.bullish
                RedBarBreakoutStatus.BREAKDOWN_DOWN -> colors.bearish
                RedBarBreakoutStatus.INSIDE_RANGE -> colors.amber
            }
            KeyValue("First Red Candle (${MarketClock.formatIstShortTime(fr.timestampMillis)})", "${f2(fr.low)} – ${f2(fr.high)}")
            KeyValue("First Red 50% Retracement", f2(fr.midpoint), MaterialTheme.colorScheme.primary)
            KeyValue("First Red Status", fr.status.label, statusColor)
        }

        val md = rb.midday1245Range
        if (md != null) {
            val mdColor = when (md.status) {
                RedBarBreakoutStatus.BREAKOUT_UP -> colors.bullish
                RedBarBreakoutStatus.BREAKDOWN_DOWN -> colors.bearish
                RedBarBreakoutStatus.INSIDE_RANGE -> colors.amber
            }
            KeyValue("12:45 IST Range", "${f2(md.low)} – ${f2(md.high)}", colors.amber)
            KeyValue("12:45 Breakout Status", md.status.label, mdColor)
        } else {
            KeyValue("12:45 IST Range", "Awaiting 12:45 IST bar", MaterialTheme.colorScheme.onSurfaceVariant)
        }

        KeyValue(
            "Price vs Volume Bar",
            "${if (rb.latestPriceCandleRed) "Red Price" else "Green Price"} • ${if (rb.latestVolumeBarRed) "Red Vol" else "Green Vol"}",
            if (rb.hasLatestVolumePriceMismatch) colors.amber else MaterialTheme.colorScheme.onSurface
        )
        if (rb.hasLatestVolumePriceMismatch) {
            Text(
                "Note: Price candle compares Close vs Open; Volume bar compares Close vs Prev Close.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.amber
            )
        }
        rb.latestInsideBar?.let { ib ->
            val barsAgo = (a.candles.lastIndex - ib.index).coerceAtLeast(0)
            KeyValue(
                "Latest Inside Bar",
                "${if (ib.isRed) "Red IB" else "Green IB"} (${f2(ib.low)}–${f2(ib.high)}) • ${barsAgo}b ago",
                if (ib.isRed) colors.bearish else colors.bullish
            )
        }
        if (rb.reversalZones.isNotEmpty()) {
            val latestZone = rb.reversalZones.last()
            KeyValue(
                "Bearish Reversal Zones (${rb.reversalZones.size})",
                "${latestZone.label} ${f2(latestZone.bottom)}–${f2(latestZone.top)}",
                colors.bearish
            )
        }
    }
}

@Composable
private fun StructurePanel(a: ChartAnalysis) {
    val colors = LocalTradingColors.current
    val smc = a.smc
    Panel("SMC / ICT • STRUCTURE, ZONES & POI") {
        KeyValue("Market structure", smc.trend.name)
        smc.structureBreaks.lastOrNull()?.let { KeyValue("Last break", "${it.label} @ ${f2(it.level)}", if (it.bullish) colors.bullish else colors.bearish) }
        smc.dealingRange?.let { r ->
            KeyValue("Dealing range", "${f2(r.low)} – ${f2(r.high)}")
            KeyValue("Price location", r.zoneOf(a.lastClose))
            KeyValue("Equilibrium (50%)", f2(r.equilibrium))
            KeyValue("OTE long (62–79%)", "${f2(r.oteLongBottom)} – ${f2(r.oteLongTop)}", colors.bullish)
            KeyValue("OTE short (62–79%)", "${f2(r.oteShortBottom)} – ${f2(r.oteShortTop)}", colors.bearish)
        }
        KeyValue("Active demand zones / OBs", smc.activeDemand.size.toString(), colors.bullish)
        KeyValue("Active supply zones / OBs", smc.activeSupply.size.toString(), colors.bearish)
        KeyValue("Institutional zones ★", smc.zones.count { it.institutional && it.isActive }.toString(), colors.amber)
        Text("Points of Interest (unmitigated, nearest first)", style = MaterialTheme.typography.labelSmall)
        if (smc.pointsOfInterest.isEmpty()) {
            Text("None in discount (below price) / premium (above price) right now.", style = MaterialTheme.typography.bodySmall)
        }
        smc.pointsOfInterest.forEach { z ->
            KeyValue(
                if (z.institutional) "${z.kind.label} ★" else z.kind.label,
                "${f2(z.bottom)} – ${f2(z.top)}",
                if (z.isBullish) colors.bullish else colors.bearish
            )
        }
        val events = (smc.traps.takeLast(3).map { "${it.kind.label} @ ${f2(it.level)}" } +
            smc.breakouts.takeLast(4).map { e ->
                val tag = when (e.kind) {
                    BreakoutKind.BREAKOUT_UP, BreakoutKind.BREAKOUT_DOWN -> "Breakout"
                    BreakoutKind.REVERSAL_UP, BreakoutKind.REVERSAL_DOWN -> "Reversal"
                }
                "$tag: ${e.kind.label} @ ${f2(e.level)}"
            })
        if (events.isNotEmpty()) {
            Text("Traps • Breakouts • Reversals", style = MaterialTheme.typography.labelSmall)
            events.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun LiquidityPanel(a: ChartAnalysis) {
    val colors = LocalTradingColors.current
    Panel("LIQUIDITY (BSL / SSL)") {
        val levels = a.smc.liquidity.sortedByDescending { it.price }
        if (levels.isEmpty()) Text("No liquidity pools detected yet.", style = MaterialTheme.typography.bodySmall)
        levels.take(12).forEach { lv ->
            val col = when (lv.status) {
                LiquidityStatus.PENDING -> if (lv.side == LiquiditySide.BUY_SIDE) colors.bearish else colors.bullish
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            KeyValue("${if (lv.side == LiquiditySide.BUY_SIDE) "BSL" else "SSL"} • ${lv.name}", "${f2(lv.price)} • ${lv.status.label}", col)
        }
        Text(
            "Pending = resting stops not yet taken (draw on liquidity). Swept = wick through & close back (stop-hunt). Broken = accepted beyond.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SessionModelPanel(state: ChartUiState) {
    val colors = LocalTradingColors.current
    Panel("AMD (HTF session bias) • MDR (LTF kill-zone model)") {
        val kz = state.analysis?.killZone
        KeyValue("Kill zone now", kz?.labelIst ?: "Outside kill zones", if (kz != null) colors.amber else MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.amdFrames.isEmpty()) Text("Waiting for 1H/4H/1D candles…", style = MaterialTheme.typography.bodySmall)
        state.amdFrames.forEach { f ->
            KeyValue("AMD ${f.timeframe.label}", f.amd.phase.label)
            Text(
                "  Acc. range ${f2(f.amd.accumulationLow)} – ${f2(f.amd.accumulationHigh)} • bias ${f.amd.bias.name} • ${f.amd.note}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        state.mdrFrames.forEach { f ->
            val m = f.mdr
            val col = when (m.stage) {
                MdrStage.REBALANCED -> if (m.bullish == true) colors.bullish else colors.bearish
                MdrStage.DISPLACED -> colors.amber
                else -> MaterialTheme.colorScheme.onSurface
            }
            KeyValue("MDR ${f.timeframe.label}", m.stage.label, col)
            if (m.stage != MdrStage.WAITING) {
                Text(
                    buildString {
                        append("  ${if (m.bullish == true) "Bullish" else "Bearish"} • swept ${f2(m.sweptLevel)}")
                        m.rebalanceZone?.let { append(" • FVG ${f2(it.bottom)}–${f2(it.top)}") }
                        if (m.inKillZone) append(" • in ${m.killZoneName}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PivotPanel(a: ChartAnalysis) {
    val colors = LocalTradingColors.current
    val pv = a.pivots
    Panel("PIVOT LEVELS${pv?.let { " (${it.period.label})" } ?: ""}") {
        if (pv == null) {
            Text("Need one completed prior period.", style = MaterialTheme.typography.bodySmall)
        } else {
            KeyValue("Prior H / L / C", "${f2(pv.high)} / ${f2(pv.low)} / ${f2(pv.close)}")
            KeyValue("R3 / R2 / R1", "${f2(pv.r3)} / ${f2(pv.r2)} / ${f2(pv.r1)}", colors.bearish)
            KeyValue("Pivot P", f2(pv.pivot), MaterialTheme.colorScheme.primary)
            KeyValue("S1 / S2 / S3", "${f2(pv.s1)} / ${f2(pv.s2)} / ${f2(pv.s3)}", colors.bullish)
            KeyValue("CPR (BC – TC)", "${f2(pv.cprBottom)} – ${f2(pv.cprTop)} (${String.format(Locale.US, "%.2f", pv.cprWidthPercent)}%)")
            KeyValue("Camarilla S4/S3/R3/R4", "${f2(pv.camS4)} / ${f2(pv.camS3)} / ${f2(pv.camR3)} / ${f2(pv.camR4)}")
            val above = a.lastClose > pv.pivot
            KeyValue("Sentiment", if (above) "Above pivot → bullish" else "Below pivot → bearish", if (above) colors.bullish else colors.bearish)
        }
    }
}

@Composable
private fun VolumeFlowPanel(a: ChartAnalysis) {
    val colors = LocalTradingColors.current
    val of = a.orderFlow
    Panel("VOLUME • ORDER FLOW • DELTA") {
        val lastVol = a.candles.lastOrNull()?.volume ?: 0.0
        KeyValue("Volume / MA20", "${big(lastVol)} / ${big(a.volumeMa20.lastOrNull() ?: 0.0)}", if (a.volumeAboveMa) colors.bullish else MaterialTheme.colorScheme.onSurface)
        KeyValue("Volume above 20 MA", if (a.volumeAboveMa) "YES" else "no")
        val obvNow = a.obv.lastOrNull() ?: 0.0
        val obvPrev = a.obv.getOrNull(a.obv.size - 11) ?: obvNow
        KeyValue("OBV (10-bar trend)", "${big(obvNow)} ${if (obvNow >= obvPrev) "↑" else "↓"}", if (obvNow >= obvPrev) colors.bullish else colors.bearish)
        val efi = a.elderForce13.lastOrNull()
        KeyValue("Elder Force (13)", efi?.let { big(it) } ?: "--", if ((efi ?: 0.0) >= 0) colors.bullish else colors.bearish)
        KeyValue("Delta (last bar)", big(of.lastDelta), if (of.lastDelta >= 0) colors.bullish else colors.bearish)
        KeyValue("Cumulative delta", big(of.sessionCumDelta), if (of.sessionCumDelta >= 0) colors.bullish else colors.bearish)
        KeyValue(
            "Buy / Sell vol (20 bars)",
            "${big(of.buyVolume20)} / ${big(of.sellVolume20)} (${if (of.imbalanceRatio.isInfinite()) "∞" else String.format(Locale.US, "%.2f", of.imbalanceRatio)}x)"
        )
        KeyValue("Absorption (2× vol, small range)", if (of.absorption) "DETECTED" else "no", if (of.absorption) colors.amber else MaterialTheme.colorScheme.onSurface)
        KeyValue("Delta source", if (of.usesTrueDelta) "True aggressor side" else "Estimated (close location)")
        a.volumeProfile?.let { vp ->
            KeyValue("Volume profile POC", f2(vp.poc), colors.amber)
            KeyValue("Value area (70%)", "${f2(vp.valueAreaLow)} – ${f2(vp.valueAreaHigh)}")
        }
        KeyValue("ATR 7 / ATR 14", "${f2(a.atr7.lastOrNull())} / ${f2(a.atr14.lastOrNull())}")
        a.vwapPro.lastVwap?.let { v ->
            val modeTag = if (a.vwapPro.isPercentageFallback) " (Fixed %)" else ""
            KeyValue("VWAP Pro$modeTag", "${f2(v.vwap)} • ${a.vwapPro.currentRegime.shortLabel} • ${a.vwapPro.anchorLabel}")
            KeyValue("±1 SD / ±2 SD / ±3 SD", "${f2(v.lower(1.0))}–${f2(v.upper(1.0))} | ${f2(v.lower(2.0))}–${f2(v.upper(2.0))} | ${f2(v.lower(3.0))}–${f2(v.upper(3.0))}")
        } ?: a.vwap.lastOrNull()?.let { v ->
            KeyValue("VWAP ±1σ / ±2σ", "${f2(v.vwap)} • ${f2(v.lower(1.0))}–${f2(v.upper(1.0))} • ${f2(v.lower(2.0))}–${f2(v.upper(2.0))}")
        }
    }
}

@Composable
private fun TradingViewIndicatorsSummaryCard(a: ChartAnalysis, overlays: ChartOverlays) {
    val colors = LocalTradingColors.current
    val top5 = a.tvTop5
    Panel("TRADINGVIEW INDICATORS • SIGNALS & VOLUME") {
        if (overlays.halfTrendEngine) {
            val ht = top5.halfTrend.latestSignal
            if (ht != null) {
                val side = if (ht.isLong) "LONG" else "SHORT"
                val hitCount = ht.targets.count { it.hitIndex != null }
                KeyValue(
                    "HalfTrend Engine",
                    "$side @ ${f2(ht.entryPrice)} · SL ${f2(ht.stopLoss)} · $hitCount/3 TP✓",
                    if (ht.isLong) colors.bullish else colors.bearish
                )
            } else {
                KeyValue("HalfTrend Engine", "No flip signal yet")
            }
        }
        if (overlays.luxyUtGodMode) {
            val ut = top5.luxyUt.latestSignal
            if (ut != null) {
                val side = if (ut.isLong) "LONG" else "SHORT"
                val tag = if (ut.isFilteredChop) " (chop-filtered)" else ""
                KeyValue(
                    "Luxy UT God Mode",
                    "$side ${ut.confidenceScore}/100$tag · Chop ${String.format(Locale.US, "%.0f", top5.luxyUt.latestChopIndex)}",
                    if (ut.isFilteredChop) MaterialTheme.colorScheme.onSurfaceVariant else if (ut.isLong) colors.bullish else colors.bearish
                )
            } else {
                KeyValue("Luxy UT God Mode", "No UT signal yet")
            }
        }
        if (overlays.trendTargetRibbon) {
            val tr = top5.trendRibbon.latestSignal
            if (tr != null) {
                val side = if (tr.isLong) "BULL" else "BEAR"
                val hitCount = tr.targets.count { it.hitIndex != null }
                KeyValue(
                    "Trend Target Ribbon",
                    "$side @ ${f2(tr.entryPrice)} · $hitCount/3 targets hit✓",
                    if (tr.isLong) colors.bullish else colors.bearish
                )
            } else {
                KeyValue("Trend Target Ribbon", "Neutral ribbon")
            }
        }
        if (overlays.selfAwareTrend) {
            val sa = top5.selfAwareTrend.latestSignal
            val erPct = String.format(Locale.US, "%.0f%%", top5.selfAwareTrend.latestEfficiency * 100.0)
            if (sa != null) {
                val side = if (sa.isLong) "LONG" else "SHORT"
                KeyValue(
                    "Self-Aware Trend",
                    "$side · Clean ${sa.cleanlinessScore}/100 · ER $erPct",
                    if (sa.isLong) colors.bullish else colors.bearish
                )
            } else {
                KeyValue("Self-Aware Trend", "Efficiency Ratio $erPct")
            }
        }
        if (overlays.precisionSniper) {
            val ps = top5.precisionSniper.latestSignal
            val hidden = top5.precisionSniper.hiddenWeakCount
            if (ps != null) {
                val side = if (ps.isLong) "LONG" else "SHORT"
                KeyValue(
                    "Precision Sniper (${ps.grade.label})",
                    "$side @ ${f2(ps.entryPrice)} · SL ${f2(ps.stopLoss)} · T1 ${f2(ps.target1)} (${hidden} <B hidden)",
                    if (ps.isLong) colors.bullish else colors.bearish
                )
            } else {
                KeyValue("Precision Sniper", "No A+/A/B setup ($hidden weaker hidden)")
            }
        }
        if (overlays.sessionVolumeProfile) {
            val svp = a.sessionVp.latestSession
            if (svp != null) {
                val src = if (svp.hasVolumeFeed) "Vol" else "TPO fallback"
                val dSign = if (svp.delta >= 0.0) "+" else "-"
                KeyValue(
                    "Session VP (${svp.sessionLabel} • $src)",
                    "POC ${f2(svp.pocPrice)} · VA ${f2(svp.valPrice)}–${f2(svp.vahPrice)} · Δ$dSign${big(kotlin.math.abs(svp.delta))}",
                    colors.amber
                )
            } else {
                KeyValue("Session VP", "Insufficient session candles")
            }
        }
        if (overlays.volumeFootprintDelta) {
            val fp = a.tvFootprint.latestBar
            if (fp != null && a.tvFootprint.hasVolumeFeed) {
                val src = if (fp.isEstimated) "EST" else "LIVE"
                val dSign = if (fp.delta >= 0.0) "+" else "-"
                val cvdSign = if (fp.cumulativeDelta >= 0.0) "+" else "-"
                val stackTag = when {
                    fp.hasStackedBuyImbalance -> " · Stacked Buy"
                    fp.hasStackedSellImbalance -> " · Stacked Sell"
                    else -> ""
                }
                KeyValue(
                    "Footprint [$src] Δ / CVD",
                    "$dSign${big(kotlin.math.abs(fp.delta))} / $cvdSign${big(kotlin.math.abs(fp.cumulativeDelta))} · Buy ${String.format(Locale.US, "%.0f%%", fp.buyPercent)}$stackTag",
                    if (fp.delta >= 0.0) colors.bullish else colors.bearish
                )
            } else {
                KeyValue("Footprint + Δ", "No volume feed available")
            }
        }
        val rs = a.refinedShorts
        if (overlays.insideBarPro) {
            val ib = rs.latestInsideBar
            if (ib != null) {
                KeyValue(
                    "Inside Bar 5m Pro",
                    "${ib.reason} · Score ${ib.qualityScore}/100 · Entry ${f2(ib.entryPrice)} / SL ${f2(ib.stopLoss)}",
                    if (ib.isLong) colors.bullish else colors.bearish
                )
            } else {
                KeyValue("Inside Bar 5m Pro", "No high-quality pause setup")
            }
        }
        if (overlays.fiveEmaReversal) {
            val fe = rs.latestFiveEma
            if (fe != null) {
                val side = if (fe.isLong) "LONG" else "SHORT"
                KeyValue(
                    "5 EMA Reversal 15m",
                    "$side · ${fe.qualityScore}/100 · T2(1:3) ${f2(fe.target2)} · SL ${f2(fe.stopLoss)}",
                    if (fe.isLong) colors.bullish else colors.bearish
                )
            } else {
                KeyValue("5 EMA Reversal 15m", "No detached alert trigger")
            }
        }
        if (overlays.fvgIfvgPro) {
            val active = rs.activeFvgs
            val invCnt = active.count { it.isInverted }
            val last = active.lastOrNull()
            KeyValue(
                "FVG + IFVG",
                if (last != null) "${active.size} active ($invCnt IFVG) · Latest ${last.kind.label}" else "No active FVG / IFVG",
                if (last?.isBullish == true) colors.bullish else if (last != null) colors.bearish else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (overlays.liquiditySweepPro) {
            val sw = rs.latestSweep
            val zoneTag = if (rs.inNoTrade5050Zone) "50/50 NO-TRADE" else String.format(Locale.US, "Range %.0f%%", rs.currentRangePct)
            if (sw != null) {
                KeyValue(
                    "Sweep (${sw.sourceLabel} ${sw.grade}) · $zoneTag",
                    "${if (sw.isLong) "LONG" else "SHORT"} · R:R ${String.format(Locale.US, "%.1f", sw.rr)} (${rs.blocked5050Count} chop blocked)",
                    if (rs.inNoTrade5050Zone) colors.amber else if (sw.isLong) colors.bullish else colors.bearish
                )
            } else {
                KeyValue("Liquidity Sweep", "$zoneTag · ${rs.blocked5050Count} mid-range setups blocked", colors.amber)
            }
        }
    }
}

@Composable
private fun DivergencePanel(a: ChartAnalysis) {
    val colors = LocalTradingColors.current
    Panel("DIVERGENCES (RSI • VOLUME • DELTA)") {
        if (a.divergences.isEmpty()) Text("No divergences on recent swings.", style = MaterialTheme.typography.bodySmall)
        a.divergences.sortedByDescending { it.toIndex }.take(8).forEach { d ->
            val barsAgo = a.candles.lastIndex - d.toIndex
            KeyValue(d.kind.label, "${f2(d.toPrice)} • $barsAgo bars ago", if (d.kind.bullish) colors.bullish else colors.bearish)
        }
    }
}

@Composable
private fun QuantPanel(a: ChartAnalysis) {
    val q = a.quant
    Panel("QUANT / MATHEMATICAL MODELS") {
        KeyValue("Regime", q.regime)
        KeyValue("Z-score (20)", q.zScore?.let { String.format(Locale.US, "%.2f", it) } ?: "--")
        KeyValue("Hurst exponent", q.hurst?.let { String.format(Locale.US, "%.2f", it) } ?: "--")
        q.regression?.let { r ->
            KeyValue("Lin. regression slope (50)", String.format(Locale.US, "%.3f%%/bar", r.slopePercentPerBar(50)))
            KeyValue("Regression R²", String.format(Locale.US, "%.2f", r.r2))
        }
        KeyValue("ROC (10)", q.rocPercent?.let { String.format(Locale.US, "%.2f%%", it) } ?: "--")
        KeyValue("Realised vol (20, per bar)", q.realisedVolPercent?.let { String.format(Locale.US, "%.2f%%", it) } ?: "--")
        KeyValue("BB-width percentile (squeeze < 20)", q.squeezePercentile?.let { String.format(Locale.US, "%.0f", it) } ?: "--")
        Text(
            "Models: z-score mean reversion (|z| > 2 re-entry), Donchian + Bollinger-squeeze breakout, Hurst regime filter, " +
                "linear-regression trend, Kelly fraction & fixed-fractional sizing from setup backtests.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
