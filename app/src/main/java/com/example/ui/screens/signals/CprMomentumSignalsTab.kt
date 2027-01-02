package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.analysis.CprMomentumAtrEngine
import com.example.domain.analysis.CprMomentumConfig
import com.example.domain.analysis.CprScanItem
import com.example.domain.analysis.CprSignalDirection
import com.example.domain.analysis.CprWebhookEvent
import com.example.domain.analysis.VwapAssetGroup
import com.example.domain.signal.Timeframe
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import com.example.ui.theme.LocalTradingColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val CPR_IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
private val CPR_IST_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss 'IST'", Locale.US)

private val CPR_TIMEFRAMES = listOf(Timeframe.M5, Timeframe.M15, Timeframe.H1)

private enum class CprTabMode(val label: String) {
    SETUPS("Setups"),
    STRATEGY_TEST("Strategy Test"),
    WEBHOOK("Webhook JSON")
}

data class CprMomentumTabState(
    val isScanning: Boolean = false,
    val timeframe: Timeframe = Timeframe.M5,
    val config: CprMomentumConfig = CprMomentumConfig(),
    val selectedGroup: VwapAssetGroup? = null,
    val activeOnly: Boolean = false,
    val scannedInstrumentsCount: Int = 0,
    val items: List<CprScanItem> = emptyList(),
    val lastScannedAtMillis: Long? = null
) {
    val activeSignalsCount: Int get() = items.count { it.activeDirection != null }
}

@Composable
internal fun CprMomentumSignalsTab(
    state: CprMomentumTabState,
    onSelectTimeframe: (Timeframe) -> Unit,
    onToggleOnlyNarrow: () -> Unit,
    onToggleUseVwap: () -> Unit,
    onToggleMoveBeTp1: () -> Unit,
    onToggleActiveOnly: () -> Unit,
    onSelectGroup: (VwapAssetGroup?) -> Unit,
    onScanNow: () -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onTradeSignal: (CprScanItem) -> Unit,
    onShowMessage: (String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    var mode by rememberSaveable { mutableStateOf(CprTabMode.SETUPS) }
    var selectedEvent by rememberSaveable { mutableStateOf(CprWebhookEvent.ENTRY) }
    var selectedWebhookSymbol by rememberSaveable { mutableStateOf<String?>(null) }

    val filtered = remember(state.items, state.selectedGroup, state.activeOnly, state.config.onlyNarrowCpr) {
        state.items.filter { item ->
            (state.selectedGroup == null || item.group == state.selectedGroup) &&
                (!state.activeOnly || item.activeDirection != null) &&
                (!state.config.onlyNarrowCpr || item.cpr.isNarrow)
        }
    }

    val allSimTrades = remember(filtered) {
        filtered.flatMap { it.backtest.trades }.sortedByDescending { it.exitEpochMs }
    }

    val subTabs = remember(filtered.size, allSimTrades.size) {
        CprTabMode.entries.map { m ->
            SignalSubTabItem(
                key = m.name,
                label = m.label,
                count = when (m) {
                    CprTabMode.SETUPS -> filtered.size
                    CprTabMode.STRATEGY_TEST -> allSimTrades.size.takeIf { it > 0 }
                    CprTabMode.WEBHOOK -> null
                },
                testTag = "cpr_subtab_${m.name.lowercase(Locale.ENGLISH)}"
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SignalSubTabBar(
            items = subTabs,
            selectedIndex = mode.ordinal,
            onSelect = { mode = CprTabMode.entries[it] },
            modifier = Modifier.testTag("cpr_subtabs_bar")
        )

        if (state.isScanning) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("cpr_signals_list"),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "cpr_controls") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Intraday CPR + Momentum + ATR",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    "Non-repainting prior-session CPR • EMA 9/21 • VWAP • RSI 14 • 50/25/25 TP1–TP3 + BE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = onScanNow,
                                modifier = Modifier.testTag("cpr_scan_now_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Scan CPR setups")
                            }
                        }

                        // Timeframe + live rule toggles
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CPR_TIMEFRAMES.forEach { tf ->
                                FilterChip(
                                    selected = state.timeframe == tf,
                                    onClick = { onSelectTimeframe(tf) },
                                    label = { Text(tf.label) },
                                    modifier = Modifier.testTag("cpr_tf_${tf.label.lowercase(Locale.ENGLISH)}")
                                )
                            }
                            FilterChip(
                                selected = state.config.onlyNarrowCpr,
                                onClick = onToggleOnlyNarrow,
                                label = { Text("Narrow Only") },
                                modifier = Modifier.testTag("cpr_narrow_toggle")
                            )
                            FilterChip(
                                selected = state.config.useVwapFilter,
                                onClick = onToggleUseVwap,
                                label = { Text("Use VWAP") }
                            )
                            FilterChip(
                                selected = state.config.moveBeAfterTp1,
                                onClick = onToggleMoveBeTp1,
                                label = { Text("BE @ TP1") }
                            )
                            FilterChip(
                                selected = state.activeOnly,
                                onClick = onToggleActiveOnly,
                                label = { Text("Triggered (${state.activeSignalsCount})") }
                            )
                        }

                        // Asset group filter
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = state.selectedGroup == null,
                                onClick = { onSelectGroup(null) },
                                label = { Text("All (${state.items.size})") }
                            )
                            VwapAssetGroup.entries.forEach { g ->
                                val c = state.items.count { it.group == g }
                                if (c > 0) {
                                    FilterChip(
                                        selected = state.selectedGroup == g,
                                        onClick = { onSelectGroup(if (state.selectedGroup == g) null else g) },
                                        label = { Text("${g.label} ($c)") }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            when (mode) {
                CprTabMode.SETUPS -> {
                    if (filtered.isEmpty()) {
                        item(key = "cpr_empty") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (state.isScanning) {
                                        "Scanning intraday candles for CPR, momentum & ATR setups..."
                                    } else {
                                        "No setups match the current filter (or exchange is closed / warming up candles). Tap refresh to rescan."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    } else {
                        items(filtered, key = { "${it.symbol}_${it.timeframe.name}" }) { item ->
                            CprSetupCard(
                                item = item,
                                onOpenChart = { onOpenChart(item.symbol, item.timeframe.label) },
                                onTrade = { onTradeSignal(item) }
                            )
                        }
                    }
                }

                CprTabMode.STRATEGY_TEST -> {
                    item(key = "cpr_bt_summary") {
                        CprPortfolioBacktestCard(filtered, allSimTrades)
                    }
                    itemsIndexed(allSimTrades.take(25), key = { idx, it -> "${idx}_${it.symbol}_${it.exitEpochMs}" }) { _, t ->
                        val colors = LocalTradingColors.current
                        val pos = t.netReturnPct >= 0.0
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
                                        "${t.symbol} • ${t.direction.label} • ${t.exitReason}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        "Entry ${f2(t.entryPrice)} → Exit ${f2(t.exitPrice)} • " +
                                            listOfNotNull(
                                                if (t.tp1Hit) "TP1" else null,
                                                if (t.tp2Hit) "TP2" else null,
                                                if (t.tp3Hit) "TP3" else null,
                                                if (t.movedToBreakeven) "BE" else null
                                            ).joinToString("/").ifBlank { "No TP" },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    fmtPct(t.netReturnPct),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (pos) colors.bullish else colors.bearish
                                )
                            }
                        }
                    }
                }

                CprTabMode.WEBHOOK -> {
                    item(key = "cpr_webhook_panel") {
                        val target = filtered.firstOrNull { it.symbol == selectedWebhookSymbol }
                            ?: filtered.firstOrNull()
                            ?: state.items.firstOrNull()
                        CprWebhookBuilderCard(
                            candidates = filtered.ifEmpty { state.items }.take(8),
                            selectedItem = target,
                            selectedEvent = selectedEvent,
                            strategyTag = state.config.strategyTag,
                            onSelectSymbol = { selectedWebhookSymbol = it },
                            onSelectEvent = { selectedEvent = it },
                            onCopyText = { text, msg ->
                                clipboard.setText(AnnotatedString(text))
                                onShowMessage(msg)
                            }
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun CprSetupCard(
    item: CprScanItem,
    onOpenChart: () -> Unit,
    onTrade: () -> Unit
) {
    val colors = LocalTradingColors.current
    val dir = item.activeDirection
    val isShort = dir == CprSignalDirection.SHORT
    val curr = item.group.currencySymbol
    val (dirBg, dirFg, dirText) = when (dir) {
        CprSignalDirection.LONG -> Triple(
            colors.bullishContainer,
            colors.bullish,
            if (item.tp1Hit) "LIVE · BE" else if (item.freshTrigger) "BUY CE ★" else "BUY CE"
        )
        CprSignalDirection.SHORT -> Triple(
            colors.bearishContainer,
            colors.bearish,
            if (item.tp1Hit) "LIVE · BE" else if (item.freshTrigger) "BUY PE ★" else "BUY PE"
        )
        null -> Triple(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "WATCHING"
        )
    }

    val riskDist = abs(item.entryPrice - item.stopLoss).takeIf { it > 0.0 }
        ?: item.atr.takeIf { it > 0.0 } ?: 1.0
    val rewardDist = abs(item.tp1 - item.entryPrice).takeIf { it > 0.0 } ?: riskDist
    val rrRatio = rewardDist / riskDist
    val moveFromEntry = if (dir != null) {
        if (isShort) item.entryPrice - item.spotPrice else item.spotPrice - item.entryPrice
    } else {
        0.0
    }
    val currentReturnPct = if (dir != null && item.entryPrice > 0.0) {
        (moveFromEntry / item.entryPrice) * 100.0
    } else {
        0.0
    }
    val progressPct = if (dir != null) {
        (moveFromEntry / rewardDist) * 100.0
    } else {
        0.0
    }
    val isPos = currentReturnPct >= 0.0
    val retColor = when {
        dir == null -> MaterialTheme.colorScheme.onSurfaceVariant
        isPos -> colors.bullish
        else -> colors.bearish
    }
    val retBg = when {
        dir == null -> MaterialTheme.colorScheme.surfaceContainerHigh
        isPos -> colors.bullishContainer
        else -> colors.bearishContainer
    }
    val evalIst = remember(item.evaluatedAtMillis) {
        CPR_IST_FMT.format(Instant.ofEpochMilli(item.evaluatedAtMillis).atZone(CPR_IST_ZONE))
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                item.freshTrigger -> dirFg
                dir != null -> retColor.copy(alpha = 0.45f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            // Header: Symbol + Market/TF + CPR badge + Direction pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        item.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            "${item.segment.name} · ${item.timeframe.label}",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (item.cpr.isNarrow) colors.bullishContainer else colors.amberContainer
                    ) {
                        Text(
                            "${if (item.cpr.isNarrow) "NARROW" else "WIDE"} ${f2(item.cpr.cprWidthPct)}%",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = if (item.cpr.isNarrow) colors.bullish else colors.amber,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    "Spot $curr${f2(item.spotPrice)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // MMC-matched Row 1: +XX.XX% Current return   [XXX% Progress]
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "%+.2f%%", currentReturnPct),
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = retColor
                    )
                    Text(
                        text = if (dir != null) "Current return" else "Awaiting trigger",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = retBg
                ) {
                    Text(
                        text = if (dir != null) {
                            String.format(Locale.US, "%.0f%% Progress", progressPct.coerceIn(-150.0, 999.0))
                        } else {
                            "0% Progress"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = retColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }

            // MMC-matched Row 2: Visual SL ↔ Entry ↔ Target bar with center Entry tick & pointer triangle
            CprProgressBar(
                progressPct = progressPct,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp)
            )

            // MMC-matched Row 3: Trail SL / Hard SL | Entry | Target (TP1)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = if (item.tp1Hit) "Trail SL (BE)" else "Hard SL",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "$curr${f2(item.activeSl)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Entry",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "$curr${f2(item.entryPrice)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Target (TP1)",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.bullish
                    )
                    Text(
                        text = "$curr${f2(item.tp1)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = colors.bullish
                    )
                }
            }

            // MMC-matched Row 4: T2 · T3 · R:R · Orig SL · ATR metadata line
            Text(
                text = "T2 $curr${f2(item.tp2)} · T3 $curr${f2(item.tp3)} · R:R 1:${String.format(Locale.US, "%.1f", rrRatio)} · Orig SL $curr${f2(item.stopLoss)} · ATR ${f2(item.atr)}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Layer 1: Compact CPR & Pivot levels strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MiniLevel("S2", item.cpr.s2, colors.bullish)
                MiniLevel("S1", item.cpr.s1, colors.bullish)
                MiniLevel("BC", item.cpr.cprBottom, MaterialTheme.colorScheme.primary)
                MiniLevel("P", item.cpr.pivot, MaterialTheme.colorScheme.onSurface)
                MiniLevel("TC", item.cpr.cprTop, MaterialTheme.colorScheme.primary)
                MiniLevel("R1", item.cpr.r1, colors.bearish)
                MiniLevel("R2", item.cpr.r2, colors.bearish)
            }

            // Layer 2: Momentum strip
            Text(
                "EMA9 ${f2(item.emaFast)} · EMA21 ${f2(item.emaSlow)} · VWAP ${f2(item.vwap)} · RSI ${String.format(Locale.US, "%.1f", item.rsi)}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // MMC-matched Row 6: Clock icon + IST timestamp & Sim stats + Status pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Scanned $evalIst · Sim ${item.backtest.totalTrades}t · WR ${String.format(Locale.US, "%.0f%%", item.backtest.winRatePct)} (${fmtPct(item.backtest.netReturnPct)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(shape = RoundedCornerShape(8.dp), color = dirBg) {
                    Text(
                        dirText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = dirFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Actions row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenChart,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("cpr_chart_${item.symbol}")
                ) {
                    Icon(Icons.Rounded.AutoGraph, contentDescription = "Open chart", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Chart", maxLines = 1)
                }
                Button(
                    onClick = onTrade,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("cpr_trade_${item.symbol}")
                ) {
                    Text(if (isShort) "Sell" else "Trade", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun CprProgressBar(
    progressPct: Double,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val bullColor = tradingColors.bullish
    val bearColor = tradingColors.bearish
    val centerTickColor = MaterialTheme.colorScheme.outline

    Canvas(modifier = modifier) {
        val barH = 6.dp.toPx()
        val barTop = size.height - barH - 2.dp.toPx()
        val w = size.width
        val midX = w * 0.5f

        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, barTop),
            size = Size(w, barH),
            cornerRadius = CornerRadius(barH / 2f, barH / 2f)
        )

        val norm = (progressPct / 100.0).coerceIn(-1.0, 1.0).toFloat()
        val markerX = (midX + norm * midX).coerceIn(4f, w - 4f)
        val activeColor = if (norm >= 0f) bullColor else bearColor

        if (norm >= 0f) {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(midX, barTop),
                size = Size((markerX - midX).coerceAtLeast(2f), barH),
                cornerRadius = CornerRadius(barH / 2f, barH / 2f)
            )
        } else {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(markerX, barTop),
                size = Size((midX - markerX).coerceAtLeast(2f), barH),
                cornerRadius = CornerRadius(barH / 2f, barH / 2f)
            )
        }

        drawLine(
            color = centerTickColor,
            start = Offset(midX, barTop - 3.dp.toPx()),
            end = Offset(midX, barTop + barH + 2.dp.toPx()),
            strokeWidth = 1.4.dp.toPx()
        )

        val triH = 6.dp.toPx()
        val triHalf = 4.5.dp.toPx()
        val path = Path().apply {
            moveTo(markerX, barTop - 1.dp.toPx())
            lineTo(markerX - triHalf, barTop - 1.dp.toPx() - triH)
            lineTo(markerX + triHalf, barTop - 1.dp.toPx() - triH)
            close()
        }
        drawPath(path = path, color = activeColor)
    }
}

@Composable
private fun MiniLevel(label: String, value: Double, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(f0(value), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun CprPortfolioBacktestCard(
    items: List<CprScanItem>,
    trades: List<com.example.domain.analysis.CprSimulatedTrade>
) {
    val colors = LocalTradingColors.current
    val wins = trades.filter { it.netReturnPct > 0.0 }
    val losses = trades.filter { it.netReturnPct <= 0.0 }
    val wr = if (trades.isEmpty()) 0.0 else (wins.size.toDouble() / trades.size.toDouble()) * 100.0
    val grossW = wins.sumOf { it.netReturnPct }
    val grossL = abs(losses.sumOf { it.netReturnPct })
    val pf = if (grossL > 0.0) grossW / grossL else if (grossW > 0.0) 9.99 else 0.0
    val sumNet = trades.sumOf { it.netReturnPct }
    val avgDd = items.map { it.backtest.maxDrawdownPct }.takeIf { it.isNotEmpty() }?.average() ?: 0.0

    val curve = remember(trades) {
        var eq = 100.0
        val pts = mutableListOf(eq)
        trades.reversed().forEach {
            eq *= (1.0 + it.netReturnPct / 100.0)
            pts.add(eq)
        }
        pts
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Scaled-Exit Backtest (50% / 25% / 25% + BE)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "0.03% per-side commission • IST entry 09:20–14:45 • Force EOD 15:15 (MCX 09:30–22:30 / 23:15)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MiniStat("Trades", "${trades.size}", MaterialTheme.colorScheme.onSurface)
                MiniStat("Win Rate", "${String.format(Locale.US, "%.0f%%", wr)}", MaterialTheme.colorScheme.primary)
                MiniStat("PF", String.format(Locale.US, "%.2f", pf), if (pf >= 1.2) colors.bullish else MaterialTheme.colorScheme.onSurface)
                MiniStat("Sum Net", fmtPct(sumNet), if (sumNet >= 0) colors.bullish else colors.bearish)
                MiniStat("Avg DD", "-${String.format(Locale.US, "%.1f%%", avgDd)}", colors.bearish)
            }
            if (curve.size >= 2) {
                val lineColor = if (curve.last() >= 100.0) colors.bullish else colors.bearish
                val baseColor = MaterialTheme.colorScheme.outlineVariant
                Canvas(modifier = Modifier.fillMaxWidth().height(120.dp)) {
                    val minV = curve.minOrNull() ?: 99.0
                    val maxV = (curve.maxOrNull() ?: 101.0).coerceAtLeast(minV + 0.5)
                    val span = maxV - minV
                    val w = size.width
                    val h = size.height
                    val baseY = (h - ((100.0 - minV) / span) * h).toFloat().coerceIn(0f, h)
                    drawLine(baseColor, Offset(0f, baseY), Offset(w, baseY), strokeWidth = 1.5f)
                    val linePath = Path()
                    val fillPath = Path()
                    curve.forEachIndexed { idx, v ->
                        val x = (idx.toFloat() / (curve.size - 1).toFloat()) * w
                        val y = (h - ((v - minV) / span) * h).toFloat()
                        if (idx == 0) {
                            linePath.moveTo(x, y)
                            fillPath.moveTo(x, h); fillPath.lineTo(x, y)
                        } else {
                            linePath.lineTo(x, y); fillPath.lineTo(x, y)
                        }
                        if (idx == curve.lastIndex) {
                            fillPath.lineTo(x, h); fillPath.close()
                        }
                    }
                    drawPath(fillPath, Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.22f), lineColor.copy(alpha = 0.01f))))
                    drawPath(linePath, lineColor, style = Stroke(width = 3f))
                }
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun CprWebhookBuilderCard(
    candidates: List<CprScanItem>,
    selectedItem: CprScanItem?,
    selectedEvent: CprWebhookEvent,
    strategyTag: String,
    onSelectSymbol: (String) -> Unit,
    onSelectEvent: (CprWebhookEvent) -> Unit,
    onCopyText: (String, String) -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("JSON Webhook Payload Builder", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                "Ready for TradingView / Dhan / Tradetron / FastAPI bridges. Replace {{WEBHOOK_SECRET}} on your listener — no real secrets are hardcoded.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (candidates.isNotEmpty()) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    candidates.forEach { c ->
                        FilterChip(
                            selected = selectedItem?.symbol == c.symbol,
                            onClick = { onSelectSymbol(c.symbol) },
                            label = { Text(c.symbol) }
                        )
                    }
                }
            }

            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CprWebhookEvent.entries.forEach { ev ->
                    FilterChip(
                        selected = selectedEvent == ev,
                        onClick = { onSelectEvent(ev) },
                        label = { Text(ev.label) }
                    )
                }
            }

            if (selectedItem == null) {
                Text(
                    "Scan instruments first to generate a live JSON payload.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val json = remember(selectedItem, selectedEvent, strategyTag) {
                    CprMomentumAtrEngine.buildWebhookJson(
                        item = selectedItem,
                        event = selectedEvent,
                        strategyTag = strategyTag
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = json,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onCopyText(json, "Copied ${selectedItem.symbol} ${selectedEvent.eventName} JSON") },
                        modifier = Modifier.weight(1f).testTag("cpr_copy_webhook_json")
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy JSON", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy JSON")
                    }
                    OutlinedButton(
                        onClick = { onCopyText("{{strategy.order.alert_message}}", "Copied TradingView alert template") }
                    ) {
                        Text("Copy TV Tag")
                    }
                }
            }
        }
    }
}

private fun f2(v: Double): String = String.format(Locale.US, "%.2f", v)
private fun f0(v: Double): String = if (abs(v) >= 1000.0) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.1f", v)
private fun fmtPct(v: Double): String = "${if (v >= 0) "+" else ""}${String.format(Locale.US, "%.2f%%", v)}"
