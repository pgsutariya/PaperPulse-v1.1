package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.chart.SpreadMode
import com.example.domain.model.Instrument
import com.example.domain.ratio.DollarNeutralSizing
import com.example.domain.ratio.PairCointegrationResult
import com.example.domain.ratio.PairTradingSignal
import com.example.ui.components.guardGlobalHotkeysOnFocus
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale

/**
 * Spread & Ratio Chart screen allowing the trader to select two instruments and a ratio/spread
 * multiplier (e.g. `RELIANCE / NIFTY` or `A − k·B`) and inspect the synthetic OHLC candlestick
 * series directly in [LightweightChartWebView] — reusing Lightweight Charts with zero Compose
 * overlays on top of the chart surface.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpreadChartScreen(
    onBack: () -> Unit,
    onSendLegToOrderTicket: (InstrumentDetailRoute) -> Unit = {},
    viewModel: SpreadChartViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val tradingColors = LocalTradingColors.current
    var fitContentSignal by remember { mutableStateOf(0) }
    val bridge = rememberPaperPulseBridge()
    val crosshair by bridge.crosshairState.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = state.formulaTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Spread & Ratio Chart • Lightweight Charts",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("spread_chart_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refresh, modifier = Modifier.testTag("spread_chart_refresh_button")) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Reload spread candles")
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
        ) {
            if (state.isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            // Header OHLC readout, interval strip, and exotic chart type chips ABOVE the WebView
            ChartOhlcHeaderRow(
                crosshair = crosshair,
                fallbackCandle = state.candles.lastOrNull(),
                selectedTimeframe = state.timeframe,
                onSelectTimeframe = viewModel::setTimeframe,
                onFitContent = { fitContentSignal++ },
                onOpenIndicatorSettings = null,
                segment = state.effectiveSegmentForTimeframes,
                selectedChartType = state.exoticChartType,
                onSelectChartType = viewModel::setExoticChartType
            )

            // Fixed-height Lightweight Charts WebView — ZERO Compose overlays on top of its touch surface
            LightweightChartWebView(
                candles = state.candles,
                sma20 = state.sma20,
                showSma20 = state.showSma20,
                showVolume = state.showVolume,
                fitContentSignal = fitContentSignal,
                bridge = bridge,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .testTag("spread_lightweight_chart_webview")
            )

            HorizontalDivider(color = tradingColors.border)

            // Spread configuration controls rendered cleanly BELOW the chart
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("spread_chart_controls_list"),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "spread_pair_selector_card") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, tradingColors.border)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "INSTRUMENT PAIR & RATIO",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                InstrumentDropdownField(
                                    label = "Leg A",
                                    selectedSymbol = state.symbolA,
                                    instruments = state.availableInstruments,
                                    onSelect = viewModel::selectSymbolA,
                                    testTagPrefix = "spread_leg_a",
                                    modifier = Modifier.weight(1f)
                                )
                                FilledTonalIconButton(
                                    onClick = viewModel::swapInstruments,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("spread_swap_button")
                                ) {
                                    Icon(Icons.Rounded.SwapHoriz, contentDescription = "Swap Leg A and Leg B")
                                }
                                InstrumentDropdownField(
                                    label = "Leg B",
                                    selectedSymbol = state.symbolB,
                                    instruments = state.availableInstruments,
                                    onSelect = viewModel::selectSymbolB,
                                    testTagPrefix = "spread_leg_b",
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SpreadMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = state.mode == mode,
                                        onClick = { viewModel.setSpreadMode(mode) },
                                        label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("spread_mode_${mode.name}")
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = state.ratioMultiplierText,
                                    onValueChange = viewModel::updateRatioMultiplier,
                                    label = { Text("Ratio Multiplier (k)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .guardGlobalHotkeysOnFocus()
                                        .testTag("spread_ratio_multiplier_input")
                                )
                                FilterChip(
                                    selected = state.showSma20,
                                    onClick = viewModel::toggleSma20,
                                    label = { Text("SMA 20") },
                                    modifier = Modifier.testTag("spread_toggle_sma20")
                                )
                                FilterChip(
                                    selected = state.showVolume,
                                    onClick = viewModel::toggleVolume,
                                    label = { Text("Vol") },
                                    modifier = Modifier.testTag("spread_toggle_volume")
                                )
                            }

                            if (state.statusNote.isNotBlank()) {
                                val lastClose = state.candles.lastOrNull()?.close
                                val closeSuffix = lastClose?.let {
                                    " • Latest: ${String.format(Locale.US, "%.4f", it)}"
                                }.orEmpty()
                                Text(
                                    text = "${state.statusNote}$closeSuffix",
                                    style = MonoPriceSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("spread_status_note")
                                )
                            }
                        }
                    }
                }

                item(key = "spread_quick_presets_card") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, tradingColors.border)
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "QUICK RELATIVE-STRENGTH PAIRS",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    Triple("RELIANCE", "NIFTY", SpreadMode.RATIO),
                                    Triple("HDFCBANK", "BANKNIFTY", SpreadMode.RATIO),
                                    Triple("TCS", "INFY", SpreadMode.RATIO),
                                    Triple("ETHUSDT", "BTCUSDT", SpreadMode.RATIO),
                                    Triple("GOLD", "SILVER", SpreadMode.RATIO)
                                ).forEach { (a, b, mode) ->
                                    OutlinedButton(
                                        onClick = { viewModel.applyPairPreset(a, b, mode) },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.testTag("spread_preset_${a}_${b}")
                                    ) {
                                        Text("$a / $b", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }

                // Statistical Pair Trading: Live Z-Score, Cointegration & Dollar-Neutral Sizing
                state.pairAnalytics?.let { pairStats ->
                    item(key = "spread_pair_zscore_card") {
                        StatisticalPairTradingCard(
                            stats = pairStats,
                            capitalText = state.pairCapitalText,
                            sizing = state.dollarNeutralSizing,
                            onCapitalChange = viewModel::updatePairCapital,
                            onSendLegToOrderTicket = onSendLegToOrderTicket
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatisticalPairTradingCard(
    stats: PairCointegrationResult,
    capitalText: String,
    sizing: DollarNeutralSizing?,
    onCapitalChange: (String) -> Unit,
    onSendLegToOrderTicket: (InstrumentDetailRoute) -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val signalColor = when (stats.signal) {
        PairTradingSignal.LONG_SPREAD -> tradingColors.bullish
        PairTradingSignal.SHORT_SPREAD -> tradingColors.bearish
        PairTradingSignal.EXIT_MEAN_REVERT -> tradingColors.cryptoCyan
        PairTradingSignal.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("spread_pair_zscore_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "STATISTICAL PAIR TRADING & Z-SCORE",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (stats.isCointegrated) tradingColors.bullishContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = if (stats.isCointegrated) "COINTEGRATED" else "LOW COINT.",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (stats.isCointegrated) tradingColors.bullish else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                PairMetric("Z-Score", String.format(Locale.US, "%+.2fσ", stats.currentZScore), signalColor)
                PairMetric("Corr (r)", String.format(Locale.US, "%.2f", stats.correlation))
                PairMetric(
                    "Half-Life",
                    stats.halfLifeBars?.let { String.format(Locale.US, "%.1f bars", it) } ?: "N/A"
                )
                PairMetric("Signal", stats.signal.label, signalColor)
            }

            OutlinedTextField(
                value = capitalText,
                onValueChange = onCapitalChange,
                label = { Text("Pair Capital (Dollar-Neutral Split)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .guardGlobalHotkeysOnFocus()
                    .testTag("spread_pair_capital_input")
            )

            sizing?.let { sz ->
                HorizontalDivider(color = tradingColors.border)
                Text(
                    text = "DOLLAR-NEUTRAL POSITION SIZING (CONFIRM EACH LEG)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onSendLegToOrderTicket(
                                InstrumentDetailRoute(
                                    symbol = sz.symbolA,
                                    prefillSide = sz.sideA.name,
                                    prefillQuantity = sz.qtyA.toString()
                                )
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("spread_send_leg_a_ticket")
                    ) {
                        Text(
                            text = "${sz.sideA.name} ${sz.qtyA} ${sz.symbolA}",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onSendLegToOrderTicket(
                                InstrumentDetailRoute(
                                    symbol = sz.symbolB,
                                    prefillSide = sz.sideB.name,
                                    prefillQuantity = sz.qtyB.toString()
                                )
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("spread_send_leg_b_ticket")
                    ) {
                        Text(
                            text = "${sz.sideB.name} ${sz.qtyB} ${sz.symbolB}",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val imbalance = sz.legANotional.subtract(sz.legBNotional).abs()
                Text(
                    text = "Notional A: ${sz.legANotional} • Notional B: ${sz.legBNotional} • Δ: $imbalance",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PairMetric(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun InstrumentDropdownField(
    label: String,
    selectedSymbol: String,
    instruments: List<Instrument>,
    onSelect: (String) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val options = remember(instruments, selectedSymbol) {
        val syms = instruments.map { it.symbol }.distinct()
        if (selectedSymbol in syms || syms.isEmpty()) syms else listOf(selectedSymbol) + syms
    }

    Box(modifier = modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${testTagPrefix}_picker")
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = selectedSymbol,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Select $label")
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.take(40).forEach { sym ->
                DropdownMenuItem(
                    text = { Text(sym) },
                    onClick = {
                        expanded = false
                        onSelect(sym)
                    },
                    modifier = Modifier.testTag("${testTagPrefix}_option_$sym")
                )
            }
        }
    }
}
