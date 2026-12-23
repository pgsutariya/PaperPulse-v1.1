package com.example.ui.screens.strategy

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.strategy.MicroSlEdgeRow
import com.example.domain.strategy.MicroSlEngine
import com.example.domain.strategy.MicroSlMarketInput
import com.example.domain.strategy.MicroSlSetup
import com.example.domain.strategy.MicroSlTrade
import com.example.domain.strategy.MicroSlTradeStatus
import com.example.ui.theme.LocalTradingColors
import java.util.Locale

private val MICRO_SL_SYMBOLS = listOf("NIFTY", "SENSEX")
private val STAGE_STEPS = listOf("S0", "BE 1.2R", "T1 +1R", "Trail 3R", "T2 Exp")

@Composable
internal fun MicroSlPane(
    onToast: (String) -> Unit = {},
    viewModel: MicroSlViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = LocalTradingColors.current
    val context = LocalContext.current

    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        onToast(msg)
        viewModel.dismissMessage()
    }

    LaunchedEffect(state.csvToShare) {
        val csv = state.csvToShare ?: return@LaunchedEffect
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, "MicroSL_Log.csv")
            putExtra(Intent.EXTRA_TEXT, csv)
        }
        runCatching { context.startActivity(Intent.createChooser(sendIntent, "Export MicroSL CSV")) }
        viewModel.clearCsvShare()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("workbench_micro_sl"),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        // 1. Controls & Sync Header Card
        item(key = "controls") {
            MicroSlCard(
                title = "Dynamic Micro SL & Expanding T2",
                subtitle = "Volatility-adaptive paper book (ATR5 / σ_day), 3-stage trailing SL, auto-expanding target up to 12R, 20m time stop & 3-order NSE/BSE charge accounting."
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MICRO_SL_SYMBOLS.forEach { sym ->
                            FilterChip(
                                selected = state.selectedSymbol == sym,
                                onClick = { viewModel.selectSymbol(sym) },
                                label = { Text(sym, fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier.testTag("micro_sl_sym_${sym.lowercase(Locale.US)}")
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = state.dataSourceBadge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = viewModel::syncLiveNow,
                        enabled = !state.isSyncing,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("micro_sl_sync_button")
                    ) {
                        if (state.isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.isSyncing) "Syncing…" else "Sync Live")
                    }
                    OutlinedButton(
                        onClick = viewModel::prepareCsvExport,
                        enabled = state.trades.isNotEmpty(),
                        modifier = Modifier.testTag("micro_sl_export_csv_button")
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = "Export CSV", modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("CSV")
                    }
                }

                Spacer(Modifier.height(8.dp))

                // Compact toggle rows with full 48dp accessible hit targets
                ToggleLine(
                    label = "Auto-sync (30s)",
                    checked = state.autoSyncEnabled,
                    onCheckedChange = viewModel::setAutoSyncEnabled,
                    testTag = "micro_sl_autosync_switch"
                )
                ToggleLine(
                    label = "Alerts (micro_alerts)",
                    checked = state.alertsEnabled,
                    onCheckedChange = viewModel::setAlertsEnabled,
                    testTag = "micro_sl_alerts_switch"
                )
                ToggleLine(
                    label = "Bypass 09:45–14:45 window (Sim Test)",
                    checked = state.bypassWindowForSim,
                    onCheckedChange = viewModel::setBypassWindowForSim,
                    testTag = "micro_sl_bypass_window_switch"
                )

                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Last sync: ${state.lastSyncTimeLabel} • Day ${state.todayTradeCountForSymbol}/${MicroSlEngine.MAX_TRADES_PER_SYM_DAY} | Losses ${state.todayLossCountForSymbol}/${MicroSlEngine.MAX_LOSSES_PER_SYM_DAY}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (state.trades.isNotEmpty()) {
                        IconButton(
                            onClick = viewModel::clearBook,
                            modifier = Modifier.testTag("micro_sl_clear_button")
                        ) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "Clear paper book",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                state.lastStatusNote?.let { note ->
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        // 2. Sub-tab switcher: Live & Stats vs Trade Log
        item(key = "subtabs") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MicroSlSubTab.entries.forEach { tab ->
                    FilterChip(
                        selected = state.subTab == tab,
                        onClick = { viewModel.selectSubTab(tab) },
                        label = {
                            val suffix = if (tab == MicroSlSubTab.LOG) " (${state.trades.size})" else ""
                            Text("${tab.label}$suffix")
                        },
                        modifier = Modifier.testTag("micro_sl_subtab_${tab.name.lowercase(Locale.US)}")
                    )
                }
            }
        }

        if (state.subTab == MicroSlSubTab.LIVE) {
            // 3. Active Open Position Card (if any)
            val openTrades = state.openTrades
            if (openTrades.isNotEmpty()) {
                items(openTrades, key = { "open_${it.tradeId}" }) { tr ->
                    OpenMicroSlTradeCard(
                        trade = tr,
                        onForceClose = { viewModel.forceCloseTrade(tr.tradeId) }
                    )
                }
            }

            // 4. Live Volatility & Structural Inputs Snapshot
            state.latestInput?.let { inp ->
                item(key = "snapshot") {
                    LiveMarketSnapshotCard(input = inp)
                }
            }

            // 5. Edge Check & Setup Stats Table
            item(key = "stats_header") {
                MicroSlCard(
                    title = "Edge Check (90% CI • Kelly % • Monte Carlo)",
                    subtitle = "Net of NSE/BSE statutory taxes & brokerage (3 orders when T1 books 50%)."
                ) {
                    if (state.edgeRows.isEmpty() || state.edgeRows.first().closedCount == 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 8.dp)
                        ) {
                            Icon(
                                Icons.Rounded.AutoGraph,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = "No closed Micro SL trades yet. Tap Sync Live during 09:45–14:45 IST (or turn on Sim Test) to populate stats.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        state.edgeRows.forEachIndexed { idx, row ->
                            if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            EdgeCheckRowItem(row, isTotal = idx == 0)
                        }
                    }
                }
            }

            // 6. Four Setup Rule Reference Summary
            item(key = "rules_card") {
                MicroSlCard(
                    title = "4 Dynamic Setups Active",
                    subtitle = "Filters: VIX ≤ 18 • Room ≥ 3R • Max 3 trades/day • Stop after 2 losses • 20m Time Stop"
                ) {
                    SetupRuleLine("A", "Wall Rejection", "Spot ≤ 0.5×vol of S/R wall, flow turns, |score| < 45, SL beyond wall ≤ 1.2×")
                    SetupRuleLine("B", "Cheap IV Breakout", "IV/RV < 0.95 (CHEAP), |score| ≥ 40, wb·dir ≥ 0.5, 15m mom aligned")
                    SetupRuleLine("C", "Max Pain Reversal", "13:30–14:45 IST, DTE ≤ 1, ≥ 2.5×vol from Max Pain, PCR > 1.25 / < 0.75")
                    SetupRuleLine("D", "Heatmap Divergence", "NIFTY only: Top-5 model ≥ 1.2×vol, spot lags by ≥ 0.8×vol")
                }
            }
        } else {
            // Trade Log View with Setup Filter Chips
            item(key = "log_filters") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = state.setupFilter == null,
                        onClick = { viewModel.setSetupFilter(null) },
                        label = { Text("All") }
                    )
                    MicroSlSetup.entries.forEach { setup ->
                        FilterChip(
                            selected = state.setupFilter == setup,
                            onClick = { viewModel.setSetupFilter(setup) },
                            label = { Text("${setup.code}: ${setup.label}") }
                        )
                    }
                }
            }

            if (state.filteredTrades.isEmpty()) {
                item(key = "log_empty") {
                    MicroSlCard(title = "Trade Log Empty") {
                        Text(
                            text = "Every Micro SL paper entry, trailing stage update, T2 expansion, and exit will appear here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(state.filteredTrades, key = { it.tradeId }) { tr ->
                    MicroSlLogCard(
                        trade = tr,
                        onForceClose = if (tr.status == MicroSlTradeStatus.OPEN) {
                            { viewModel.forceCloseTrade(tr.tradeId) }
                        } else null
                    )
                }
            }
        }
    }
}

@Composable
private fun OpenMicroSlTradeCard(
    trade: MicroSlTrade,
    onForceClose: () -> Unit
) {
    val colors = LocalTradingColors.current
    val pnlColor = if (trade.unrealizedInr >= 0.0) colors.bullish else colors.bearish
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag("micro_sl_open_trade_${trade.symbol}"),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "${trade.symbol} ${trade.strike}${trade.optType}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (trade.direction > 0) colors.bullishContainer else colors.bearishContainer
                        ) {
                            Text(
                                text = if (trade.direction > 0) "LONG" else "SHORT",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (trade.direction > 0) colors.bullish else colors.bearish,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "${trade.setup.label} • ${trade.priceSource} • Lot ${trade.lotSize}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${signedInr(trade.unrealizedInr)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = pnlColor
                    )
                    Text(
                        text = signedR(trade.unrealizedR),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = pnlColor
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            // Visual 5-step Trailing Stage stepper
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                STAGE_STEPS.forEachIndexed { idx, label ->
                    val reached = trade.highestStage >= idx
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(6.dp),
                        color = if (reached) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (reached) FontWeight.Bold else FontWeight.Normal,
                            color = if (reached) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            MicroStatPair("Entry / Peak Spot", "${fmt2(trade.entrySpot)} → ${fmt2(trade.peakSpot)}")
            MicroStatPair("Active SL", fmt2(trade.activeSl), colors.bearish)
            MicroStatPair("Active T2", fmt2(trade.activeT2), colors.bullish)
            MicroStatPair("SL / T1 / Init T2", "${fmt2(trade.slPts)} / ${fmt2(trade.t1Pts)} / ${fmt2(trade.initT2Pts)} pt")
            MicroStatPair(
                "T2 Expansions / Half Booked",
                "${trade.targetExpansions}×  •  ${if (trade.halfBooked) "50% @ ₹${fmt2(trade.t1ExitOptPx)}" else "Pending"}"
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onForceClose,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("micro_sl_force_close_${trade.symbol}")
            ) {
                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Force Close Position")
            }
        }
    }
}

@Composable
private fun LiveMarketSnapshotCard(input: MicroSlMarketInput) {
    val colors = LocalTradingColors.current
    val (volUnit, volSrc) = MicroSlEngine.resolveVolUnit(input.atr5m, input.sigmaDay)
    val baseSl = (volUnit * MicroSlEngine.BASE_SL_MULT)
        .coerceIn(MicroSlEngine.SL_CLAMP_MIN_SIGMA * input.sigmaDay, MicroSlEngine.SL_CLAMP_MAX_SIGMA * input.sigmaDay)
    MicroSlCard(
        title = "${input.symbol} Live Volatility & OI Snapshot",
        subtitle = "Spot ${fmt2(input.spot)} • Vol Unit ${fmt2(volUnit)} ($volSrc) • Est. Micro SL ${fmt2(baseSl)} pt"
    ) {
        MicroStatPair(
            "India VIX / σ_day",
            "${fmt2(input.vix)} (${if (input.vix <= MicroSlEngine.VIX_MAX) "OK" else "BLOCK >18"}) • ${fmt2(input.sigmaDay)} pt",
            if (input.vix <= MicroSlEngine.VIX_MAX) colors.bullish else colors.bearish
        )
        MicroStatPair(
            "OI Support / Resistance",
            "${if (input.support > 0) fmt0(input.support) else "—"} / ${if (input.resistance > 0) fmt0(input.resistance) else "—"}"
        )
        MicroStatPair(
            "Max Pain / PCR / DTE",
            "${if (input.maxPain > 0) fmt0(input.maxPain) else "—"} • ${fmt2(input.pcr)} • ${fmt2(input.dte)}d"
        )
        MicroStatPair(
            "IV/RV Verdict (Ratio)",
            "${input.ivRvVerdict} (${fmt2(input.ivRvRatio)})",
            if (input.ivRvVerdict == "CHEAP") colors.bullish else Color.Unspecified
        )
        MicroStatPair(
            "Score / 15m Mom",
            "${signedNum(input.score)} • ${signedNum(input.move15m)} pt"
        )
        MicroStatPair(
            "Breadth / OI Flow",
            "${signedNum(input.weightedBreadth)} / ${signedNum(input.oiFlow)}"
        )
        if (input.symbol.equals("NIFTY", ignoreCase = true)) {
            MicroStatPair(
                "Top-5 Heatmap Model",
                if (input.heatmapOk) "${signedNum(input.heatmapModelMove)} pt" else "Waiting for ≥3 heavyweights"
            )
        }
    }
}

@Composable
private fun EdgeCheckRowItem(row: MicroSlEdgeRow, isTotal: Boolean) {
    val colors = LocalTradingColors.current
    val rColor = if (row.avgNetR > 0.0) colors.bullish else if (row.avgNetR < 0.0) colors.bearish else Color.Unspecified
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = row.label,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (isTotal) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isTotal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "N=${row.closedCount} (Open ${row.openCount}) • Win ${fmt1(row.winRatePct)}%",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(4.dp))
        MicroStatPair("Net R (Avg / Total)", "${signedR(row.avgNetR)} / ${signedR(row.totalNetR)}", rColor)
        MicroStatPair("Net ₹/Lot (Avg / Total)", "${signedInr(row.avgNetInr)} / ${signedInr(row.totalNetInr)}", rColor)
        MicroStatPair("90% CI (Avg R)", "[${signedR(row.ci90LowR)}, ${signedR(row.ci90HighR)}]")
        MicroStatPair("PF / Kelly %", "${fmt2(row.profitFactor)} • ${fmt1(row.kellyPct)}%")
        MicroStatPair("MC (P>0 / Med / P95 DD)", "${fmt1(row.mcProbProfitPct)}% • ${signedR(row.mcMedianR)} • -${fmt2(row.mcP95MaxDdR)}R")
        MicroStatPair("Max Stage / T2 Exp", "${row.maxStageLabel} • ${row.totalExpansions}×")
    }
}

@Composable
private fun MicroSlLogCard(
    trade: MicroSlTrade,
    onForceClose: (() -> Unit)?
) {
    val colors = LocalTradingColors.current
    val isClosed = trade.status == MicroSlTradeStatus.CLOSED
    val netColor = when {
        !isClosed -> MaterialTheme.colorScheme.primary
        trade.netInr >= 0.0 -> colors.bullish
        else -> colors.bearish
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${trade.symbol} ${trade.strike}${trade.optType} • ${trade.setup.label}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${trade.date} • ${trade.status.name} • ${trade.orders} orders • ${trade.priceSource}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = if (isClosed) "${signedR(trade.netR)}" else "OPEN",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = netColor
                )
            }
            Spacer(Modifier.height(6.dp))
            MicroStatPair("Highest Stage / T2 Exp", "${MicroSlEngine.stageLabel(trade.highestStage)} • ${trade.targetExpansions}×")
            MicroStatPair("Entry / Exit Opt", "₹${fmt2(trade.entryOptPx)} → ${if (isClosed) "₹${fmt2(trade.exitOptPx)}" else "₹${fmt2(trade.lastMarkOptPx)}"}")
            if (isClosed) {
                MicroStatPair("Gross / Costs / Net ₹", "${signedInr(trade.grossInr)} / -₹${fmt2(trade.costsInr)} / ${signedInr(trade.netInr)}", netColor)
                MicroStatPair("Exit Reason", trade.exitReason)
            } else if (onForceClose != null) {
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onForceClose) {
                    Text("Force Close")
                }
            }
        }
    }
}

@Composable
private fun ToggleLine(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun SetupRuleLine(code: String, name: String, desc: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer)
        ) {
            Text(
                text = code,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MicroSlCard(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = LocalTradingColors.current.cardElevated)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun MicroStatPair(label: String, value: String, valueColor: Color = Color.Unspecified) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}

private fun fmt0(v: Double): String = String.format(Locale.US, "%.0f", v)
private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
private fun signedNum(v: Double): String = (if (v >= 0.0) "+" else "") + String.format(Locale.US, "%.2f", v)
private fun signedR(v: Double): String = (if (v >= 0.0) "+" else "") + String.format(Locale.US, "%.2fR", v)
private fun signedInr(v: Double): String = (if (v >= 0.0) "+₹" else "-₹") + String.format(Locale.US, "%.0f", kotlin.math.abs(v))
