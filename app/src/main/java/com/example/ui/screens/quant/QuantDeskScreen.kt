package com.example.ui.screens.quant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.OrderSide
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.ContinuationSetup
import com.example.domain.strategy.GrowthvistaSignal
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale

private val QUANT_SCAN_TIMEFRAMES = listOf(
    Timeframe.M1,
    Timeframe.M5,
    Timeframe.M15,
    Timeframe.M30,
    Timeframe.H1,
    Timeframe.D1
)

/**
 * Quant & Growthvista Strategy Desk featuring 4 tabs:
 * 1. **Growthvista SOP**: Live BUY & SELL setups with 16-MA alignment, VWAP/EMA/MACD/RSI checklist, and 50% T1 Cost-Trail plan.
 * 2. **3-Cont 1:2**: All-timeframe 3-Continuation Candles scanner (trending filter, 50% SL, 1:2 R:R).
 * 3. **Ratio & Margin**: 1×2 Front Ratio & Backspread builder, CRR Binomial Parent Greeks, AON validator, Margin/Liquidation meter, EOD batch simulator.
 * 4. **Pair Z-Score**: Statistical Pair Trading Z-Score & Cointegration scanner with one-tap jump to Spread Chart.
 *
 * All execution actions route to the Order Ticket for explicit user confirmation — never auto-executed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuantDeskScreen(
    onBack: () -> Unit,
    onSendToOrderTicket: (InstrumentDetailRoute) -> Unit,
    onOpenSpreadChart: (symbolA: String, symbolB: String) -> Unit,
    onOpenChart: (String) -> Unit,
    viewModel: QuantDeskViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Quant & Growthvista Desk",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Advisory Signals • Confirm Every Order in Ticket",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("quant_desk_back_button")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = viewModel::runFullScan,
                        enabled = !state.isScanning,
                        modifier = Modifier.testTag("quant_desk_refresh_button")
                    ) {
                        if (state.isScanning) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Rescan All Instruments")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            PrimaryScrollableTabRow(
                selectedTabIndex = state.selectedTab.ordinal,
                containerColor = MaterialTheme.colorScheme.surface,
                edgePadding = 12.dp
            ) {
                QuantDeskTab.entries.forEach { tab ->
                    Tab(
                        selected = state.selectedTab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        modifier = Modifier.testTag("quant_tab_${tab.name.lowercase()}"),
                        text = {
                            Text(
                                text = tab.label,
                                fontWeight = if (state.selectedTab == tab) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    )
                }
            }

            if (state.isScanning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            when (state.selectedTab) {
                QuantDeskTab.GROWTHVISTA -> GrowthvistaTabContent(
                    timeframe = state.selectedTimeframe,
                    signals = state.growthvistaSignals,
                    onSelectTimeframe = viewModel::selectTimeframe,
                    onSendToOrderTicket = onSendToOrderTicket,
                    onOpenChart = onOpenChart
                )
                QuantDeskTab.THREE_CONTINUATION -> ThreeContinuationTabContent(
                    timeframe = state.selectedTimeframe,
                    setups = state.continuationSetups,
                    onSelectTimeframe = viewModel::selectTimeframe,
                    onSendToOrderTicket = onSendToOrderTicket,
                    onOpenChart = onOpenChart
                )
                QuantDeskTab.RATIO_MARGIN -> RatioAndMarginTabContent(
                    state = state,
                    onSelectTemplate = viewModel::selectRatioTemplate,
                    onSelectMarginRule = viewModel::selectMarginRule,
                    onSendLegToOrderTicket = onSendToOrderTicket
                )
                QuantDeskTab.PAIR_ZSCORE -> PairZScoreTabContent(
                    pairs = state.pairResults,
                    onOpenSpreadChart = onOpenSpreadChart
                )
            }
        }
    }
}

@Composable
private fun GrowthvistaTabContent(
    timeframe: Timeframe,
    signals: List<GrowthvistaSignal>,
    onSelectTimeframe: (Timeframe) -> Unit,
    onSendToOrderTicket: (InstrumentDetailRoute) -> Unit,
    onOpenChart: (String) -> Unit
) {
    val tradingColors = LocalTradingColors.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("growthvista_signals_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "gv_tf_row") {
            TimeframeChipStrip(selected = timeframe, onSelect = onSelectTimeframe)
        }
        item(key = "gv_sop_header") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, tradingColors.border)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "GROWTHVISTA UNIVERSAL ENGINE (BUY & SELL)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "16-MA alignment (8 SMA + 8 EMA) • VWAP + 9/20 EMA • MACD/RSI • Structural SL • Book 50% at T1 (1.35R) & Trail SL to Cost → Ride T2 (1.85R).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        itemsIndexed(signals, key = { idx, it -> "${idx}_${it.symbol}_${it.side.name}" }) { _, sig ->
            GrowthvistaSignalCard(
                signal = sig,
                onSendToOrderTicket = {
                    onSendToOrderTicket(
                        InstrumentDetailRoute(
                            symbol = sig.symbol,
                            prefillSide = sig.side.name,
                            prefillEntry = sig.entryPrice.toPlainString(),
                            prefillSl = sig.stopLoss.toPlainString(),
                            prefillTarget = sig.target1.toPlainString(),
                            prefillProduct = "INTRADAY"
                        )
                    )
                },
                onOpenChart = { onOpenChart(sig.symbol) }
            )
        }
    }
}

@Composable
private fun GrowthvistaSignalCard(
    signal: GrowthvistaSignal,
    onSendToOrderTicket: () -> Unit,
    onOpenChart: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val isBuy = signal.side == OrderSide.BUY
    val accent = if (isBuy) tradingColors.bullish else tradingColors.bearish
    val container = if (isBuy) tradingColors.bullishContainer else tradingColors.bearishContainer

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (signal.isQualified) accent.copy(alpha = 0.55f) else tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("gv_card_${signal.symbol}")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${signal.symbol} • ${signal.segment.label}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = signal.archetype.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(shape = RoundedCornerShape(8.dp), color = container) {
                    Text(
                        text = "${signal.side.name} • ${signal.checklistScore}/${signal.checklistTotal}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LevelBadge("Entry", signal.entryPrice.toPlainString())
                LevelBadge("Struct SL", signal.stopLoss.toPlainString(), tradingColors.bearish)
                LevelBadge("T1 (50%+Cost)", signal.target1.toPlainString(), tradingColors.bullish)
                LevelBadge("T2 (1.85R)", signal.target2.toPlainString(), tradingColors.bullish)
            }

            HorizontalDivider(color = tradingColors.border)

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                signal.checklist.forEach { item ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (item.passed) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel,
                            contentDescription = null,
                            tint = if (item.passed) tradingColors.bullish else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "${item.title}: ${item.detail}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onOpenChart,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Chart", style = MaterialTheme.typography.labelSmall)
                }
                Button(
                    onClick = onSendToOrderTicket,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                    modifier = Modifier
                        .weight(1.5f)
                        .testTag("gv_send_ticket_${signal.symbol}")
                ) {
                    Text("Send to Order Ticket", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ThreeContinuationTabContent(
    timeframe: Timeframe,
    setups: List<ContinuationSetup>,
    onSelectTimeframe: (Timeframe) -> Unit,
    onSendToOrderTicket: (InstrumentDetailRoute) -> Unit,
    onOpenChart: (String) -> Unit
) {
    val tradingColors = LocalTradingColors.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("three_cont_setups_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "tc_tf_row") {
            TimeframeChipStrip(selected = timeframe, onSelect = onSelectTimeframe)
        }
        item(key = "tc_rules_banner") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, tradingColors.border)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "3-CONTINUATION CANDLES SCALPER (ALL TIMEFRAMES)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "2 Green → 3 Strong Red (SHORT below 3rd low) or 2 Red → 3 Strong Green (LONG above 3rd high). Ignores sideways markets • Exact 50% Midpoint SL • 1:2 Target.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        if (setups.isEmpty()) {
            item(key = "tc_empty") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No trending 3-Continuation setups detected on ${timeframe.label} right now. Try switching timeframes (1m, 5m, 15m, 30m, 1H, 1D) — sideways/choppy regimes are automatically filtered out.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            itemsIndexed(setups, key = { idx, it -> "${idx}_${it.symbol}_${it.triggerBarIndex}" }) { _, setup ->
                val isBuy = setup.side == OrderSide.BUY
                val accent = if (isBuy) tradingColors.bullish else tradingColors.bearish
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("three_cont_card_${setup.symbol}")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${setup.symbol} • ${setup.timeframe.label}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${setup.side.name} • ADX ${String.format(Locale.US, "%.1f", setup.adxValue)} • 1:2",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = accent
                            )
                        }
                        Text(
                            text = setup.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LevelBadge("Trigger Entry", setup.entryPrice.toPlainString())
                            LevelBadge("50% Mid SL", setup.stopLossPrice.toPlainString(), tradingColors.bearish)
                            LevelBadge("1:2 Target", setup.targetPrice.toPlainString(), tradingColors.bullish)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onOpenChart(setup.symbol) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Chart", style = MaterialTheme.typography.labelSmall)
                            }
                            Button(
                                onClick = {
                                    onSendToOrderTicket(
                                        InstrumentDetailRoute(
                                            symbol = setup.symbol,
                                            prefillSide = setup.side.name,
                                            prefillEntry = setup.entryPrice.toPlainString(),
                                            prefillSl = setup.stopLossPrice.toPlainString(),
                                            prefillTarget = setup.targetPrice.toPlainString(),
                                            prefillProduct = "INTRADAY"
                                        )
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                                modifier = Modifier
                                    .weight(1.5f)
                                    .testTag("three_cont_send_${setup.symbol}")
                            ) {
                                Text("Send to Order Ticket", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimeframeChipStrip(
    selected: Timeframe,
    onSelect: (Timeframe) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        QUANT_SCAN_TIMEFRAMES.forEach { tf ->
            FilterChip(
                selected = selected == tf,
                onClick = { onSelect(tf) },
                label = { Text(tf.label, style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("quant_tf_${tf.label}")
            )
        }
    }
}

@Composable
internal fun LevelBadge(
    label: String,
    value: String,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = color)
    }
}
