package com.example.ui.screens.signals.zonex

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.zonex.ZonexBacktestMode
import com.example.domain.zonex.ZonexDataFreshness
import com.example.domain.zonex.ZonexEvaluationEngine
import com.example.domain.zonex.ZonexHistoricalStatus
import com.example.domain.zonex.ZonexMatchDirection
import com.example.domain.zonex.ZonexPatternResult
import com.example.domain.zonex.ZonexTimeframe
import com.example.domain.zonex.ZonexView
import com.example.ui.theme.LocalTradingColors
import java.util.Locale

fun LazyListScope.zonexPullbackMonitorItems(
    state: ZonexUiState,
    viewModel: ZonexViewModel,
    onExportCsv: (filename: String, content: String) -> Unit
) {
    item(key = "pb_controls") {
        val trading = LocalTradingColors.current
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("🎯 Pattern Pullback Monitor (USP)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Confirmed setups that moved ≥0.25R in direction and pulled back inside their original pattern range with base intact.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = state.pullbackIncludeHtf,
                        onClick = { viewModel.setPullbackParams(state.pullbackMinRetracePct, state.pullbackMaxRetracePct, !state.pullbackIncludeHtf, state.pullbackIncludeSaved) },
                        label = { Text("Readymade HTF") }
                    )
                    FilterChip(
                        selected = state.pullbackIncludeSaved,
                        onClick = { viewModel.setPullbackParams(state.pullbackMinRetracePct, state.pullbackMaxRetracePct, state.pullbackIncludeHtf, !state.pullbackIncludeSaved) },
                        label = { Text("★ Saved Scans") }
                    )
                }
                Text("Min Retracement Depth: ${state.pullbackMinRetracePct.toInt()}% (Range 0–95%)", style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = state.pullbackMinRetracePct.toFloat(),
                    onValueChange = { viewModel.setPullbackParams(it.toDouble(), state.pullbackMaxRetracePct, state.pullbackIncludeHtf, state.pullbackIncludeSaved) },
                    valueRange = 0f..85f
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = viewModel::runPullbackMonitor,
                        modifier = Modifier.weight(1f).testTag("zonex_run_pullback")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Scan Pullbacks")
                    }
                    OutlinedButton(
                        onClick = { onExportCsv("zonex_pullback_monitor.csv", ZonexEvaluationEngine.exportPullbacksCsv(state.pullbackItems)) },
                        enabled = state.pullbackItems.isNotEmpty()
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = "Export CSV", modifier = Modifier.size(16.dp))
                    }
                    OutlinedButton(onClick = { viewModel.navigateTo(ZonexView.ALERTS) }) {
                        Text("Alerts", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (state.isPullbackScanning) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text(
                    "${state.pullbackItems.size} pullback match(es) on ${state.session.selectedTimeframe.label} · Base Intact",
                    style = MaterialTheme.typography.labelSmall,
                    color = trading.bullish
                )
            }
        }
    }

    if (!state.isPullbackScanning && state.pullbackItems.isEmpty()) {
        item(key = "pb_empty") {
            EmptyNoteCard("No active pullback setups matched. Try lowering Min Retracement % or switching timeframe.")
        }
    }

    items(state.pullbackItems, key = { it.id }) { p ->
        val trading = LocalTradingColors.current
        val isBull = p.direction == ZonexMatchDirection.BULLISH
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, (if (isBull) trading.bullish else trading.bearish).copy(alpha = 0.45f))
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${p.symbol} · ${p.scannerName}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Surface(shape = RoundedCornerShape(6.dp), color = if (isBull) trading.bullishContainer else trading.bearishContainer) {
                        Text(
                            "${p.retracementPct.toInt()}% PB · ${String.format(Locale.US, "%.2fR", p.peakExtensionR)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isBull) trading.bullish else trading.bearish,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    "CMP ₹${f2(p.currentPrice)} · Low ₹${f2(p.patternLow)} – High ₹${f2(p.patternHigh)} · ${p.barsSincePattern} bars ago · Base Intact ✓",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { viewModel.openViewLarge(state.pullbackItems.map { it.resultSnapshot }, state.pullbackItems.indexOf(p)) }
                ) {
                    Icon(Icons.Rounded.Fullscreen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("View Large Chart")
                }
            }
        }
    }
}

fun LazyListScope.zonexMasterDashboardItems(
    state: ZonexUiState,
    viewModel: ZonexViewModel,
    onExportCsv: (filename: String, content: String) -> Unit
) {
    item(key = "master_header") {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("⭐ Master Dashboard (Multi-Scanner Hub)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Runs all ${state.persisted.savedScans.size} saved Favourite Scanners together. Stocks matching 2+ scanners rank at the top.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = state.masterTimeframeFilter == null,
                        onClick = { viewModel.setMasterTimeframeFilter(null) },
                        label = { Text("All TFs") }
                    )
                    listOf(ZonexTimeframe.M15, ZonexTimeframe.M75, ZonexTimeframe.D1, ZonexTimeframe.W1).forEach { tf ->
                        FilterChip(
                            selected = state.masterTimeframeFilter == tf,
                            onClick = { viewModel.setMasterTimeframeFilter(tf) },
                            label = { Text(tf.label) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = viewModel::runMasterDashboard,
                        modifier = Modifier.weight(1f).testTag("zonex_run_master")
                    ) { Text("Run All Favourites") }
                    OutlinedButton(
                        onClick = { onExportCsv("zonex_master_dashboard.csv", ZonexEvaluationEngine.exportMasterCsv(state.masterMatches)) },
                        enabled = state.masterMatches.isNotEmpty()
                    ) { Icon(Icons.Rounded.Download, contentDescription = "Export CSV", modifier = Modifier.size(16.dp)) }
                }
                if (state.isMasterRunning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                val staleCount = state.masterMatches.count { it.freshness == ZonexDataFreshness.STALE || it.freshness == ZonexDataFreshness.MISSING }
                if (staleCount > 0) {
                    Surface(shape = RoundedCornerShape(8.dp), color = LocalTradingColors.current.amberContainer) {
                        Text(
                            "⚠ Freshness warning: $staleCount match(es) use stale/older cached bars.",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalTradingColors.current.amber,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }

    if (!state.isMasterRunning && state.masterMatches.isEmpty()) {
        item(key = "master_empty") {
            EmptyNoteCard("Tap 'Run All Favourites' to execute all saved scanners in one consolidated report.")
        }
    }

    items(state.masterMatches, key = { "${it.symbol}_${it.timeframe}_${it.direction}" }) { m ->
        val trading = LocalTradingColors.current
        val isBull = m.direction == ZonexMatchDirection.BULLISH
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(if (m.matchCount >= 2) 1.5.dp else 1.dp, if (isBull) trading.bullish else trading.bearish),
            modifier = Modifier.clickable {
                viewModel.openViewLarge(state.masterMatches.map { it.primaryResult }, state.masterMatches.indexOf(m))
            }
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${m.symbol} · ${m.timeframe.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Surface(shape = RoundedCornerShape(999.dp), color = if (m.matchCount >= 2) trading.amberContainer else MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            "${m.matchCount}× Match",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (m.matchCount >= 2) trading.amber else MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(m.matchedScanners.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                Text(
                    "${m.direction.label} · ₹${f2(m.latestClose)} · Avg ${f2(m.avgRangeAtr)} ATR · ${m.freshness.label}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (isBull) trading.bullish else trading.bearish
                )
            }
        }
    }
}

fun LazyListScope.zonexBacktestItems(
    state: ZonexUiState,
    viewModel: ZonexViewModel,
    onExportCsv: (filename: String, content: String) -> Unit
) {
    val summary = state.backtestSummary
    item(key = "bt_header") {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("📊 Multi-Year Historical Backtest", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ZonexBacktestMode.entries.forEach { m ->
                        FilterChip(
                            selected = state.backtestMode == m,
                            onClick = { viewModel.setBacktestMode(m) },
                            label = { Text(m.label) }
                        )
                    }
                }
                Text("Lookback: ${state.backtestLookbackBars} candles", style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = state.backtestLookbackBars.toFloat(),
                    onValueChange = { viewModel.setBacktestLookback(it.toInt()) },
                    valueRange = 30f..600f
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = viewModel::runBacktest,
                        modifier = Modifier.weight(1f).testTag("zonex_run_backtest")
                    ) { Text("Run Study") }
                    OutlinedButton(onClick = viewModel::fillMaxAvailableCandles) {
                        Text("Max Bars", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = { summary?.let { onExportCsv("zonex_backtest.csv", ZonexEvaluationEngine.exportBacktestCsv(it)) } },
                        enabled = summary != null && summary.rows.isNotEmpty()
                    ) { Icon(Icons.Rounded.Download, contentDescription = "Export CSV", modifier = Modifier.size(16.dp)) }
                }
                if (state.isBacktesting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }

    if (summary != null) {
        item(key = "bt_kpis") {
            val trading = LocalTradingColors.current
            Card(shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${summary.scannerName} · ${summary.estimatedSpanLabel}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        KpiChip("Signals", "${summary.totalSignals}", MaterialTheme.colorScheme.onSurface)
                        KpiChip("1x+ Hit", "${String.format(Locale.US, "%.0f%%", summary.hit1xRatePct)}", trading.bullish)
                        KpiChip("2x+ Hit", "${String.format(Locale.US, "%.0f%%", summary.hit2xRatePct)}", trading.bullish)
                        KpiChip("Opp Cross", "${String.format(Locale.US, "%.0f%%", summary.brokenRatePct)}", trading.bearish)
                    }
                    if (summary.dateMatrix.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Date-Wise Matrix (Latest 5 Dates)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        summary.dateMatrix.take(5).forEach { dm ->
                            Text(
                                "${dm.dateLabel}  |  Total ${dm.total}  ·  1x:${dm.hit1x}  ·  2x:${dm.hit2x}  ·  PB:${dm.pullback}  ·  Brk:${dm.baseBroken}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        items(summary.rows.take(80), key = { it.id }) { row ->
            val trading = LocalTradingColors.current
            Card(
                shape = RoundedCornerShape(10.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.clickable {
                    viewModel.openViewLarge(summary.rows.map { it.resultSnapshot }, summary.rows.indexOf(row))
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${row.symbol} · ${row.dateLabel}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Low ₹${f2(row.patternLow)} – High ₹${f2(row.patternHigh)} · Max ${f2(row.maxExtensionR)}R",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (row.oppositeLevelCrossed) trading.bearishContainer else trading.bullishContainer
                    ) {
                        Text(
                            row.fixedExtOutcome,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (row.oppositeLevelCrossed) trading.bearish else trading.bullish,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

fun LazyListScope.zonexHistoricalScanItems(
    state: ZonexUiState,
    viewModel: ZonexViewModel,
    symbolFilter: String,
    onSymbolFilterChange: (String) -> Unit,
    statusFilter: ZonexHistoricalStatus?,
    onStatusFilterChange: (ZonexHistoricalStatus?) -> Unit,
    onExportCsv: (filename: String, content: String) -> Unit
) {
    val symbols = state.historicalRows.map { it.symbol }.distinct().sorted()
    val filtered = state.historicalRows.filter { r ->
        (symbolFilter.isEmpty() || r.symbol == symbolFilter) &&
            (statusFilter == null || r.status == statusFilter)
    }

    item(key = "hist_header") {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("📅 Historical Scan (Date-Range Audit)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text("History Candles: ${state.historicalLookbackBars}", style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = state.historicalLookbackBars.toFloat(),
                    onValueChange = { viewModel.setHistoricalLookback(it.toInt()) },
                    valueRange = 20f..500f
                )
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = statusFilter == null, onClick = { onStatusFilterChange(null) }, label = { Text("All (${state.historicalRows.size})") })
                    ZonexHistoricalStatus.entries.forEach { st ->
                        FilterChip(
                            selected = statusFilter == st,
                            onClick = { onStatusFilterChange(st) },
                            label = { Text(st.label) }
                        )
                    }
                }
                if (symbols.isNotEmpty()) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = symbolFilter.isEmpty(), onClick = { onSymbolFilterChange("") }, label = { Text("All Symbols") })
                        symbols.take(15).forEach { sym ->
                            FilterChip(selected = symbolFilter == sym, onClick = { onSymbolFilterChange(sym) }, label = { Text(sym) })
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = viewModel::runHistoricalScan, modifier = Modifier.weight(1f)) { Text("Run Audit") }
                    OutlinedButton(
                        onClick = { onExportCsv("zonex_historical_audit.csv", ZonexEvaluationEngine.exportHistoricalCsv(filtered)) },
                        enabled = filtered.isNotEmpty()
                    ) { Icon(Icons.Rounded.Download, contentDescription = "Export CSV", modifier = Modifier.size(16.dp)) }
                }
                if (state.isHistoricalRunning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }

    items(filtered.take(100), key = { it.id }) { row ->
        val trading = LocalTradingColors.current
        val (bg, fg) = when (row.status) {
            ZonexHistoricalStatus.LEVEL_CROSSED -> trading.bullishContainer to trading.bullish
            ZonexHistoricalStatus.INSIDE_RANGE -> trading.amberContainer to trading.amber
            ZonexHistoricalStatus.BASE_BROKEN -> trading.bearishContainer to trading.bearish
        }
        Card(
            shape = RoundedCornerShape(10.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            modifier = Modifier.clickable {
                viewModel.openViewLarge(filtered.map { it.resultSnapshot }, filtered.indexOf(row))
            }
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${row.symbol} · ${row.dateLabel}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Trig ₹${f2(row.triggerPrice)} → CMP ₹${f2(row.currentPrice)} · [${f2(row.patternLow)}–${f2(row.patternHigh)}]",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(shape = RoundedCornerShape(6.dp), color = bg) {
                    Text(row.status.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = fg, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                }
            }
        }
    }
}

@Composable
internal fun EmptyNoteCard(msg: String) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = msg,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
    }
}

@Composable
private fun KpiChip(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = color)
    }
}

private fun f2(v: Double): String = String.format(Locale.US, "%.2f", v)
