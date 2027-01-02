package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.screener.BacktestConfig
import com.example.domain.screener.BacktestEntryRule
import com.example.domain.screener.BacktestExitRule
import com.example.domain.screener.BacktestResult
import com.example.domain.screener.DailyOhlcvBar
import com.example.domain.screener.ScreenerFormatters
import com.example.domain.screener.StrategyBacktestEngine
import com.example.ui.theme.LocalTradingColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Clean native read-only Rules-Based Strategy Backtest pane:
 * - Preset pills + 4-part Rule Builder (Entry, Exit, Market Filter, Portfolio 1/N sizing)
 * - Fixed 0.1% per-side cost + Indian equity tax simulation (20% STCG / 12.5% LTCG ≥ 12M)
 * - Equity Curve Canvas + KPI Grid + simulated trade history
 */
@Composable
internal fun StrategyBacktestPane(
    barsBySymbol: Map<String, List<DailyOhlcvBar>>,
    benchmarkBars: List<DailyOhlcvBar>,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    var entryRule by rememberSaveable { mutableStateOf(BacktestEntryRule.TREND_MOMENTUM) }
    var exitRule by rememberSaveable { mutableStateOf(BacktestExitRule.BELOW_50DMA) }
    var maxPositions by rememberSaveable { mutableIntStateOf(5) }
    var applyIndianTax by rememberSaveable { mutableStateOf(true) }
    var marketFilter by rememberSaveable { mutableStateOf(true) }
    var runTrigger by rememberSaveable { mutableIntStateOf(1) }
    var result by remember { mutableStateOf<BacktestResult?>(null) }

    LaunchedEffect(barsBySymbol, benchmarkBars, runTrigger) {
        if (barsBySymbol.isEmpty()) {
            result = null
            return@LaunchedEffect
        }
        val cfg = BacktestConfig(
            entryRule = entryRule,
            exitRule = exitRule,
            maxPositions = maxPositions,
            applyIndianTax = applyIndianTax,
            marketFilterAbove200Dma = marketFilter
        )
        result = withContext(Dispatchers.Default) {
            StrategyBacktestEngine.run(barsBySymbol, benchmarkBars, cfg)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("strategy_backtest_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "bt_header") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Strategy Backtester (Read-Only)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Simulates daily OHLCV bars using fixed 1/N sizing (non-compounded), 0.1% per-side costs & optional Indian tax (20% STCG / 12.5% LTCG ≥ 12m).",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // 1-click preset pills
                    Text("Presets", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PresetPill("Trend + 50 DMA") {
                            entryRule = BacktestEntryRule.TREND_MOMENTUM
                            exitRule = BacktestExitRule.BELOW_50DMA
                            runTrigger++
                        }
                        PresetPill("20D BO · SL/Tgt") {
                            entryRule = BacktestEntryRule.BREAKOUT_20D
                            exitRule = BacktestExitRule.STOP_8_TARGET_20
                            runTrigger++
                        }
                        PresetPill("21 EMA Pullback") {
                            entryRule = BacktestEntryRule.PULLBACK_21EMA
                            exitRule = BacktestExitRule.TRAILING_12
                            runTrigger++
                        }
                        PresetPill("Tight Base BO") {
                            entryRule = BacktestEntryRule.DARVAS_TIGHT
                            exitRule = BacktestExitRule.TIME_30D
                            runTrigger++
                        }
                    }

                    // Entry Rule
                    Text("1. Entry Rule", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        BacktestEntryRule.entries.forEach { rule ->
                            FilterChip(
                                selected = entryRule == rule,
                                onClick = { entryRule = rule },
                                label = { Text(rule.label) },
                                modifier = Modifier.testTag("bt_entry_${rule.name.lowercase(Locale.ENGLISH)}")
                            )
                        }
                    }

                    // Exit Rule
                    Text("2. Exit Rule", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        BacktestExitRule.entries.forEach { rule ->
                            FilterChip(
                                selected = exitRule == rule,
                                onClick = { exitRule = rule },
                                label = { Text(rule.label) },
                                modifier = Modifier.testTag("bt_exit_${rule.name.lowercase(Locale.ENGLISH)}")
                            )
                        }
                    }

                    // Portfolio N slots
                    Text("3. Max Open Slots (1/N Capital)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(3, 5, 8, 10).forEach { n ->
                            FilterChip(
                                selected = maxPositions == n,
                                onClick = { maxPositions = n },
                                label = { Text("$n slots") }
                            )
                        }
                    }

                    // Toggles
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Nifty > 200 DMA Regime Filter", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = marketFilter, onCheckedChange = { marketFilter = it })
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Apply Indian STCG 20% / LTCG 12.5%", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = applyIndianTax, onCheckedChange = { applyIndianTax = it })
                    }

                    Button(
                        onClick = { runTrigger++ },
                        modifier = Modifier.fillMaxWidth().testTag("bt_run_button")
                    ) {
                        Text("Run Backtest (${barsBySymbol.size} symbols)")
                    }
                }
            }
        }

        val res = result
        if (barsBySymbol.isEmpty()) {
            item(key = "bt_empty") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "No daily OHLCV bars loaded yet. Refresh Swing Setups once online to run historical backtests.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else if (res != null) {
            item(key = "bt_kpi") {
                BacktestKpiCard(res)
            }
            if (res.equityCurve.size >= 2) {
                item(key = "bt_curve") {
                    BacktestEquityCurveCard(res)
                }
            }
            if (res.trades.isNotEmpty()) {
                item(key = "bt_trades_hdr") {
                    Text(
                        "Simulated Trades (latest ${minOf(20, res.trades.size)} of ${res.totalTrades})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                itemsIndexed(res.trades.take(20), key = { idx, it -> "${idx}_${it.symbol}_${it.entryEpochDay}_${it.exitEpochDay}" }) { _, t ->
                    val colors = LocalTradingColors.current
                    val pos = t.netPnl >= 0.0
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "${t.symbol} • ${t.holdDays}d • ${t.exitReason}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "${ScreenerFormatters.formatInrPrice(t.entryPrice)} → ${ScreenerFormatters.formatInrPrice(t.exitPrice)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    "${if (t.returnPct >= 0) "+" else ""}${String.format(Locale.ENGLISH, "%.1f%%", t.returnPct)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (pos) colors.bullish else colors.bearish
                                )
                                Text(
                                    "Tax ₹${String.format(Locale.ENGLISH, "%.0f", t.taxPaid)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun PresetPill(label: String, onClick: () -> Unit) {
    FilterChip(
        selected = false,
        onClick = onClick,
        label = { Text(label) }
    )
}

@Composable
private fun BacktestKpiCard(res: BacktestResult) {
    val colors = LocalTradingColors.current
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("KPI Summary", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Done in ${res.elapsedMs}ms · ${res.totalTrades} trades",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                KpiBox("Pre-Tax", fmtRet(res.totalReturnPct), if (res.totalReturnPct >= 0) colors.bullish else colors.bearish)
                KpiBox("Post-Tax", fmtRet(res.postTaxReturnPct), if (res.postTaxReturnPct >= 0) colors.bullish else colors.bearish)
                KpiBox("CAGR", fmtRet(res.cagrPct), if (res.cagrPct >= 0) colors.bullish else colors.bearish)
                KpiBox("Max DD", "-${String.format(Locale.ENGLISH, "%.1f%%", res.maxDrawdownPct)}", colors.bearish)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                KpiBox("Win Rate", "${String.format(Locale.ENGLISH, "%.0f%%", res.winRatePct)}", MaterialTheme.colorScheme.primary)
                KpiBox("Profit Fac", String.format(Locale.ENGLISH, "%.2f", res.profitFactor), MaterialTheme.colorScheme.onSurface)
                KpiBox("Avg Hold", "${String.format(Locale.ENGLISH, "%.0f", res.avgHoldDays)}d", MaterialTheme.colorScheme.onSurface)
                KpiBox("Tax+Cost", "₹${String.format(Locale.ENGLISH, "%.0f", res.totalTaxPaid + res.totalCostsPaid)}", colors.amber)
            }
        }
    }
}

@Composable
private fun KpiBox(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun BacktestEquityCurveCard(res: BacktestResult) {
    val colors = LocalTradingColors.current
    val positive = res.finalEquityPreTax >= res.config.startingCapital
    val lineColor = if (positive) colors.bullish else colors.bearish
    val baseColor = MaterialTheme.colorScheme.outlineVariant
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Equity Curve (Pre-Tax)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    ScreenerFormatters.formatInrPrice(res.finalEquityPostTax) + " net",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = lineColor
                )
            }
            Canvas(modifier = Modifier.fillMaxWidth().height(140.dp)) {
                val pts = res.equityCurve
                if (pts.size < 2) return@Canvas
                val minEq = pts.minOf { it.equity }.coerceAtMost(res.config.startingCapital)
                val maxEq = pts.maxOf { it.equity }.coerceAtLeast(res.config.startingCapital * 1.01)
                val span = (maxEq - minEq).coerceAtLeast(1.0)
                val w = size.width
                val h = size.height

                // Starting capital dashed baseline
                val baseY = (h - ((res.config.startingCapital - minEq) / span) * h).toFloat()
                drawLine(baseColor, Offset(0f, baseY), Offset(w, baseY), strokeWidth = 1.5f)

                val linePath = Path()
                val fillPath = Path()
                pts.forEachIndexed { idx, p ->
                    val x = (idx.toFloat() / (pts.size - 1).toFloat()) * w
                    val y = (h - ((p.equity - minEq) / span) * h).toFloat()
                    if (idx == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, h)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    if (idx == pts.lastIndex) {
                        fillPath.lineTo(x, h)
                        fillPath.close()
                    }
                }
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.22f), lineColor.copy(alpha = 0.01f)))
                )
                drawPath(path = linePath, color = lineColor, style = Stroke(width = 3.5f))
            }
        }
    }
}

private fun fmtRet(v: Double): String =
    "${if (v >= 0) "+" else ""}${String.format(Locale.ENGLISH, "%.1f%%", v)}"
