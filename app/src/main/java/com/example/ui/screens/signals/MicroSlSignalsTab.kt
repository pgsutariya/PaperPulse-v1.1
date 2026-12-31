package com.example.ui.screens.signals

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.strategy.MicroSlEdgeRow
import com.example.domain.strategy.MicroSlEngine
import com.example.domain.strategy.MicroSlMarketInput
import com.example.domain.strategy.MicroSlSetup
import com.example.domain.strategy.MicroSlTrade
import com.example.domain.strategy.MicroSlTradeStatus
import com.example.ui.components.SignalLifecycleMath
import com.example.ui.components.SignalLifecycleStatusPill
import com.example.ui.components.SignalLifecycleTimingRow
import com.example.ui.components.SignalProgressMath
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import com.example.ui.components.StopEntryTargetProgressSection
import com.example.ui.screens.strategy.MicroSlViewModel
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs

enum class MicroSlSignalsSection(val label: String) {
    SIGNALS("Signals"),
    OPEN("Open"),
    TIERS("Tiers"),
    JOURNAL("Journal"),
    PERFORMANCE("Performance")
}

private val MICRO_SL_STAGE_STEPS = listOf("S0", "BE 1.2R", "T1 +1R", "Trail 3R", "T2 Exp")

@Composable
fun MicroSlSignalsTab(
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    headerContent: LazyListScope.() -> Unit = {},
    viewModel: MicroSlViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = LocalTradingColors.current
    val context = LocalContext.current
    var section by rememberSaveable { mutableStateOf(MicroSlSignalsSection.SIGNALS) }
    val sectionScroll = rememberScrollState()

    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        onShowMessage(msg)
        viewModel.dismissMessage()
    }

    LaunchedEffect(state.csvToShare) {
        val csv = state.csvToShare ?: return@LaunchedEffect
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, "RuVaiRa_MicroSL_Journal.csv")
            putExtra(Intent.EXTRA_TEXT, csv)
        }
        runCatching { context.startActivity(Intent.createChooser(sendIntent, "Export Micro SL Journal CSV")) }
        viewModel.clearCsvShare()
    }

    val openTrades = remember(state.trades) { state.trades.filter { it.status == MicroSlTradeStatus.OPEN } }
    val closedTrades = remember(state.trades) { state.trades.filter { it.status == MicroSlTradeStatus.CLOSED } }
    val subTabItems = remember(openTrades.size, state.trades.size, closedTrades.size) {
        MicroSlSignalsSection.entries.map { sec ->
            val badge = when (sec) {
                MicroSlSignalsSection.SIGNALS -> 4
                MicroSlSignalsSection.OPEN -> openTrades.size
                MicroSlSignalsSection.TIERS -> MicroSlSetup.entries.size
                MicroSlSignalsSection.JOURNAL -> state.trades.size
                MicroSlSignalsSection.PERFORMANCE -> closedTrades.size
            }
            SignalSubTabItem(
                key = sec.name,
                label = sec.label,
                count = badge,
                testTag = "micro_sl_sig_sec_${sec.name.lowercase(Locale.US)}"
            )
        }
    }

    Column(modifier = modifier.fillMaxSize().testTag("signals_micro_sl_tab")) {
        SignalSubTabBar(
            items = subTabItems,
            selectedIndex = section.ordinal,
            onSelect = { idx -> section = MicroSlSignalsSection.entries[idx] },
            modifier = Modifier.testTag("micro_sl_subtabs_bar")
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            headerContent()

            // Shared quick sync bar across sections
            item(key = "msl_sig_sync_bar") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, colors.border)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("NIFTY", "SENSEX", "BANKNIFTY", "RELIANCE", "CRUDEOIL", "GOLD", "USDINR", "BTCUSDT", "ETHUSDT").forEach { sym ->
                                    val isShadow = sym != "NIFTY" && sym != "SENSEX"
                                    FilterChip(
                                        selected = state.selectedSymbol == sym,
                                        onClick = { viewModel.selectSymbol(sym) },
                                        label = {
                                            Text(
                                                if (isShadow) "$sym (S)" else sym,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1
                                            )
                                        },
                                        modifier = Modifier.testTag("micro_sl_sym_${sym.lowercase(Locale.US)}")
                                    )
                                }
                            }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = state.dataSourceBadge,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = viewModel::syncLiveNow,
                            enabled = !state.isSyncing,
                            modifier = Modifier.weight(1f).testTag("micro_sl_sig_sync_btn")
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
                            enabled = state.trades.isNotEmpty()
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = "Export CSV", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("CSV")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Sync: ${state.lastSyncTimeLabel} • Day ${state.todayTradeCountForSymbol}/${MicroSlEngine.MAX_TRADES_PER_SYM_DAY} • Losses ${state.todayLossCountForSymbol}/${MicroSlEngine.MAX_LOSSES_PER_SYM_DAY}",
                            style = MonoPriceSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.trades.isNotEmpty()) {
                            IconButton(onClick = viewModel::clearBook) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Clear Micro SL book",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    state.lastStatusNote?.let { note ->
                        Text(
                            text = note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        when (section) {
            MicroSlSignalsSection.SIGNALS -> {
                item(key = "msl_sig_toggles") {
                    MslCard(title = "Execution Controls & Safety Gates") {
                        MslSwitchRow("Auto-sync every 30s", state.autoSyncEnabled, viewModel::setAutoSyncEnabled)
                        MslSwitchRow("Trade & Trail Alerts (micro_alerts)", state.alertsEnabled, viewModel::setAlertsEnabled)
                        MslSwitchRow("Bypass 09:45–14:45 window (Sim Test)", state.bypassWindowForSim, viewModel::setBypassWindowForSim)
                    }
                }
                state.latestInput?.let { inp ->
                    item(key = "msl_sig_live_card") {
                        MslSignalSnapshotCard(inp)
                    }
                }
                items(MicroSlSetup.entries, key = { "setup_${it.name}" }) { setup ->
                    val setupRow = state.edgeRows.firstOrNull { it.label == setup.label }
                    MslSetupRadarCard(setup = setup, row = setupRow, input = state.latestInput)
                }
            }

            MicroSlSignalsSection.OPEN -> {
                if (openTrades.isEmpty()) {
                    item(key = "msl_open_empty") {
                        MslEmptyCard(
                            title = "No Open Micro SL Positions",
                            body = "When a Wall Rejection, Cheap IV Breakout, Max Pain Reversal, or Heatmap Divergence triggers, live trailing stages and auto-expanding T2 targets appear here."
                        )
                    }
                } else {
                    items(openTrades, key = { "msl_open_${it.tradeId}" }) { tr ->
                        MslOpenPositionCard(tr, onForceClose = { viewModel.forceCloseTrade(tr.tradeId) })
                    }
                }
            }

            MicroSlSignalsSection.TIERS -> {
                items(state.edgeRows, key = { "tier_${it.label}" }) { row ->
                    MslTierCard(row)
                }
                // Symbol breakdown tiers
                val symbols = state.trades.map { it.symbol }.distinct().sorted()
                if (symbols.isNotEmpty()) {
                    item(key = "msl_tiers_sym_hdr") {
                        Text(
                            text = "BY SYMBOL",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    items(symbols, key = { "tier_sym_$it" }) { sym ->
                        val symRow = remember(state.trades, sym) {
                            MicroSlEngine.computeEdgeCheckRows(state.trades.filter { it.symbol == sym }).first()
                                .copy(label = "SYM: $sym")
                        }
                        MslTierCard(symRow)
                    }
                }
            }

            MicroSlSignalsSection.JOURNAL -> {
                item(key = "msl_journal_filters") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = state.setupFilter == null,
                            onClick = { viewModel.setSetupFilter(null) },
                            label = { Text("All") }
                        )
                        MicroSlSetup.entries.forEach { s ->
                            FilterChip(
                                selected = state.setupFilter == s,
                                onClick = { viewModel.setSetupFilter(s) },
                                label = { Text("${s.code}: ${s.label}") }
                            )
                        }
                    }
                }
                if (state.filteredTrades.isEmpty()) {
                    item(key = "msl_journal_empty") {
                        MslEmptyCard(
                            title = "Journal Empty",
                            body = "Every Micro SL paper entry, partial T1 booking, T2 expansion, time stop, and exit is logged here with 2/3-order statutory charges."
                        )
                    }
                } else {
                    items(state.filteredTrades, key = { "j_${it.tradeId}" }) { tr ->
                        MslJournalEntryCard(
                            trade = tr,
                            onForceClose = if (tr.status == MicroSlTradeStatus.OPEN) {
                                { viewModel.forceCloseTrade(tr.tradeId) }
                            } else null
                        )
                    }
                }
            }

            MicroSlSignalsSection.PERFORMANCE -> {
                val all = state.edgeRows.firstOrNull()
                if (all == null || all.closedCount == 0) {
                    item(key = "msl_perf_empty") {
                        MslEmptyCard(
                            title = "No Closed Trades Yet",
                            body = "Once Micro SL trades close, this dashboard plots the Net R equity curve along with 90% confidence intervals, Kelly %, Profit Factor, and Monte Carlo stress metrics."
                        )
                    }
                } else {
                    item(key = "msl_perf_hero") {
                        MslPerformanceHeroCard(all, closedTrades)
                    }
                    item(key = "msl_perf_mc") {
                        MslCard(
                            title = "Edge Check Breakdown",
                            subtitle = "90% CI • Kelly % • 1,000-path bootstrap Monte Carlo"
                        ) {
                            state.edgeRows.forEachIndexed { idx, row ->
                                if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.border)
                                MslPerfSummaryLine(row, isTotal = idx == 0)
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun MslSignalSnapshotCard(input: MicroSlMarketInput) {
    val colors = LocalTradingColors.current
    val (volUnit, volSrc) = MicroSlEngine.resolveVolUnit(input.atr5m, input.sigmaDay)
    val estSl = (volUnit * MicroSlEngine.BASE_SL_MULT)
        .coerceIn(MicroSlEngine.SL_CLAMP_MIN_SIGMA * input.sigmaDay, MicroSlEngine.SL_CLAMP_MAX_SIGMA * input.sigmaDay)
    val estT1 = estSl * MicroSlEngine.T1_R
    val estT2 = estSl * MicroSlEngine.INITIAL_T2_MAX_R

    // Clean 3-tier mobile signal card hierarchy (Plus Jakarta Sans + Inter tabular numerals)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = input.symbol,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = colors.bullishContainer
                ) {
                    Text(
                        text = volSrc,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.bullish,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            val previewSl = (input.spot - estSl).coerceAtLeast(0.0)
            val previewT1 = input.spot + estT1
            val previewLevels = remember(input.spot, previewSl, previewT1, estT2) {
                SignalLifecycleMath.deriveTargets(
                    entry = input.spot,
                    stop = previewSl,
                    target1 = previewT1,
                    explicitT2 = input.spot + estT2,
                    isLong = true
                )
            }
            val previewProgress = remember(input.spot, previewSl, previewLevels.t1) {
                SignalProgressMath.compute(
                    entry = input.spot,
                    stop = previewSl,
                    target = previewLevels.t1,
                    liveLtp = input.spot,
                    isLong = true
                )
            }
            StopEntryTargetProgressSection(
                metrics = previewProgress,
                stopText = mslFmt2(previewSl),
                entryText = mslFmt2(input.spot),
                targetText = mslFmt2(previewLevels.t1),
                stopLabel = "Est. SL",
                entryLabel = "Spot",
                targetLabel = "Est. T1",
                secondaryTargetsNote = SignalLifecycleMath.formatSecondaryTargetsNote(
                    levels = previewLevels,
                    formatPrice = ::mslFmt2,
                    extraSuffix = "±${mslFmt1(estSl)}pt risk"
                ),
                modifier = Modifier.testTag("msl_snapshot_progress_${input.symbol}")
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Preview bracket (long symmetry) · awaiting setup trigger",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                SignalLifecycleStatusPill(
                    label = "ARMED",
                    isClosed = false,
                    isTriggered = false,
                    isTrailOrCost = false
                )
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = colors.border.copy(alpha = 0.65f))
            Spacer(Modifier.height(8.dp))
            Text(
                text = "VIX ${mslFmt2(input.vix)} · σ_day ${mslFmt1(input.sigmaDay)} · Vol ${mslFmt1(volUnit)} · PCR ${mslFmt2(input.pcr)} · DTE ${mslFmt1(input.dte)}d · IV/RV ${input.ivRvVerdict} (${mslFmt2(input.ivRvRatio)})",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.secondary
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Support ${if (input.support > 0) mslFmt0(input.support) else "—"} · Resistance ${if (input.resistance > 0) mslFmt0(input.resistance) else "—"} · Max Pain ${if (input.maxPain > 0) mslFmt0(input.maxPain) else "—"} · Score ${mslSigned(input.score)}",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MslSetupRadarCard(
    setup: MicroSlSetup,
    row: MicroSlEdgeRow?,
    input: MicroSlMarketInput?
) {
    val colors = LocalTradingColors.current
    val condition = when (setup) {
        MicroSlSetup.WALL_REJECTION -> "Within 0.5×vol of S/R wall, flow turns, |score| < 45"
        MicroSlSetup.CHEAP_IV_BREAKOUT -> "IV/RV < 0.95 (CHEAP), |score| ≥ 40, breadth & 15m aligned"
        MicroSlSetup.MAX_PAIN_REVERSAL -> "13:30–14:45 IST, DTE ≤ 1, ≥2.5×vol from Max Pain, PCR extreme"
        MicroSlSetup.HEATMAP_DIVERGENCE -> "NIFTY only: Top-5 model ≥ 1.2×vol, spot lags ≥ 0.8×vol"
    }
    val statusText = when {
        input != null && setup == MicroSlSetup.HEATMAP_DIVERGENCE && !input.symbol.equals("NIFTY", true) -> "NIFTY ONLY"
        input != null && setup == MicroSlSetup.CHEAP_IV_BREAKOUT && input.ivRvRatio < 0.95 -> "IV CHEAP"
        input != null && setup == MicroSlSetup.MAX_PAIN_REVERSAL && input.dte <= 1.0 -> "EXPIRY ACTIVE"
        else -> "ARMED"
    }
    val badgeColor = if (statusText == "IV CHEAP" || statusText == "EXPIRY ACTIVE") colors.bullish else MaterialTheme.colorScheme.secondary

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Text(setup.code, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Text(setup.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                Text(statusText, style = MaterialTheme.typography.labelMedium, color = badgeColor)
            }
            Spacer(Modifier.height(4.dp))
            Text(condition, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (row != null && row.closedCount > 0) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "N=${row.closedCount} · Win ${mslFmt1(row.winRatePct)}% · Avg ${mslSignedR(row.avgNetR)} · PF ${mslFmt2(row.profitFactor)} · Exp ${row.totalExpansions}×",
                    style = MonoPriceSmall,
                    color = if (row.avgNetR >= 0.0) colors.bullish else colors.bearish
                )
            }
        }
    }
}

@Composable
private fun MslOpenPositionCard(trade: MicroSlTrade, onForceClose: () -> Unit) {
    val colors = LocalTradingColors.current
    val pnlColor = if (trade.unrealizedInr >= 0.0) colors.bullish else colors.bearish
    Card(
        modifier = Modifier.fillMaxWidth().testTag("msl_sig_open_${trade.symbol}"),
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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, tint = colors.bullish, modifier = Modifier.size(18.dp))
                        Text("${trade.symbol} ${trade.strike}${trade.optType}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        "${trade.setup.label} · ${trade.priceSource} · Lot ${trade.lotSize}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(mslSignedInr(trade.unrealizedInr), style = MonoPriceMedium, fontWeight = FontWeight.Bold, color = pnlColor)
                    Text(mslSignedR(trade.unrealizedR), style = MonoPriceSmall, color = pnlColor)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                MICRO_SL_STAGE_STEPS.forEachIndexed { idx, lbl ->
                    val reached = trade.highestStage >= idx
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(6.dp),
                        color = if (reached) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = lbl,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (reached) FontWeight.Bold else FontWeight.Normal,
                            color = if (reached) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            val isLongSpot = trade.direction >= 0
            val dirSign = if (isLongSpot) 1.0 else -1.0
            val initialSlSpot = (trade.entrySpot - dirSign * trade.slPts).coerceAtLeast(0.0)
            val t1Spot = (trade.entrySpot + dirSign * trade.t1Pts).coerceAtLeast(0.0)
            val levels = remember(trade.entrySpot, initialSlSpot, t1Spot, trade.activeT2, isLongSpot) {
                SignalLifecycleMath.deriveTargets(
                    entry = trade.entrySpot,
                    stop = initialSlSpot,
                    target1 = t1Spot,
                    explicitT2 = trade.activeT2.takeIf { it > 0.0 },
                    isLong = isLongSpot
                )
            }
            val liveSpot = trade.lastMarkSpot.takeIf { it > 0.0 } ?: trade.entrySpot
            val progress = remember(trade.entrySpot, trade.activeSl, levels.t1, liveSpot, isLongSpot) {
                SignalProgressMath.compute(
                    entry = trade.entrySpot,
                    stop = trade.activeSl,
                    target = levels.t1,
                    liveLtp = liveSpot,
                    isLong = isLongSpot
                )
            }
            val stopMoved = abs(trade.activeSl - initialSlSpot) > 0.05
            val stopLabel = when {
                trade.highestStage >= 2 -> "Trail SL"
                trade.highestStage >= 1 -> "Cost SL"
                else -> "Active SL"
            }
            StopEntryTargetProgressSection(
                metrics = progress,
                stopText = mslFmt2(trade.activeSl),
                entryText = mslFmt2(trade.entrySpot),
                targetText = mslFmt2(levels.t1),
                stopLabel = stopLabel,
                entryLabel = "Entry",
                targetLabel = "Target",
                secondaryTargetsNote = SignalLifecycleMath.formatSecondaryTargetsNote(
                    levels = levels,
                    formatPrice = ::mslFmt2,
                    originalStopText = if (stopMoved) mslFmt2(initialSlSpot) else null
                ),
                modifier = Modifier.testTag("msl_open_progress_${trade.symbol}")
            )
            Spacer(Modifier.height(8.dp))
            val timingParts = buildList {
                if (trade.entryTime.isNotBlank()) add("Armed ${trade.entryTime}")
                if (trade.t1ExitTime.isNotBlank()) add("T1 ${trade.t1ExitTime}")
                if (trade.lastCheckTime.isNotBlank()) add("Check ${trade.lastCheckTime}")
            }.joinToString(" · ").ifBlank { "Live position active" }
            val statusLabel = when {
                trade.highestStage >= 2 -> "T1 · TRAIL"
                trade.highestStage >= 1 -> "SL AT COST"
                else -> "TRIGGERED"
            }
            SignalLifecycleTimingRow(
                timingLine = timingParts,
                statusLabel = statusLabel,
                isClosed = false,
                isTriggered = true,
                isTrailOrCost = trade.highestStage >= 1
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Peak ${mslFmt2(trade.peakSpot)} · Exp ${trade.targetExpansions}× · ${if (trade.halfBooked) "50% Booked @ ₹${mslFmt2(trade.t1ExitOptPx)}" else "Full Lot Open"}",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onForceClose, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Force Close")
            }
        }
    }
}

@Composable
private fun MslTierCard(row: MicroSlEdgeRow) {
    val colors = LocalTradingColors.current
    val tierStatus = when {
        row.closedCount < 5 -> "TESTING"
        row.avgNetR > 0.15 && row.profitFactor >= 1.3 -> "PROVEN"
        row.avgNetR < -0.10 -> "PAUSED"
        else -> "WATCH"
    }
    val tierColor = when (tierStatus) {
        "PROVEN" -> colors.bullish
        "PAUSED" -> colors.bearish
        else -> MaterialTheme.colorScheme.secondary
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(row.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Surface(shape = RoundedCornerShape(6.dp), color = tierColor.copy(alpha = 0.14f)) {
                    Text(
                        tierStatus,
                        style = MaterialTheme.typography.labelMedium,
                        color = tierColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                PriceGridCol("TRADES", "${row.closedCount} (O:${row.openCount})", MaterialTheme.colorScheme.onSurface)
                PriceGridCol("WIN %", "${mslFmt1(row.winRatePct)}%", if (row.winRatePct >= 50) colors.bullish else MaterialTheme.colorScheme.secondary)
                PriceGridCol("TOTAL R", mslSignedR(row.totalNetR), if (row.totalNetR >= 0) colors.bullish else colors.bearish)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Avg ${mslSignedR(row.avgNetR)} · Net ${mslSignedInr(row.totalNetInr)} · PF ${mslFmt2(row.profitFactor)} · Stage ${row.maxStageLabel} · Exp ${row.totalExpansions}×",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MslJournalEntryCard(trade: MicroSlTrade, onForceClose: (() -> Unit)?) {
    val colors = LocalTradingColors.current
    val isClosed = trade.status == MicroSlTradeStatus.CLOSED
    val accent = when {
        !isClosed -> MaterialTheme.colorScheme.secondary
        trade.netInr >= 0.0 -> colors.bullish
        else -> colors.bearish
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${trade.symbol} ${trade.strike}${trade.optType}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "${trade.setup.label} · ${trade.date} · ${trade.orders} orders · ${trade.priceSource}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    if (isClosed) mslSignedR(trade.netR) else "OPEN",
                    style = MonoPriceMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
            }
            Spacer(Modifier.height(8.dp))
            val isLongSpot = trade.direction >= 0
            val dirSign = if (isLongSpot) 1.0 else -1.0
            val initialSlSpot = (trade.entrySpot - dirSign * trade.slPts).coerceAtLeast(0.0)
            val t1Spot = (trade.entrySpot + dirSign * trade.t1Pts).coerceAtLeast(0.0)
            val levels = remember(trade.entrySpot, initialSlSpot, t1Spot, trade.activeT2, isLongSpot) {
                SignalLifecycleMath.deriveTargets(
                    entry = trade.entrySpot,
                    stop = initialSlSpot,
                    target1 = t1Spot,
                    explicitT2 = trade.activeT2.takeIf { it > 0.0 },
                    isLong = isLongSpot
                )
            }
            val markSpot = (if (isClosed) trade.exitSpot else trade.lastMarkSpot).takeIf { it > 0.0 } ?: trade.entrySpot
            val progress = remember(trade.entrySpot, trade.activeSl, levels.t1, markSpot, isLongSpot) {
                SignalProgressMath.compute(
                    entry = trade.entrySpot,
                    stop = trade.activeSl,
                    target = levels.t1,
                    liveLtp = markSpot,
                    isLong = isLongSpot
                )
            }
            val stopMoved = abs(trade.activeSl - initialSlSpot) > 0.05
            StopEntryTargetProgressSection(
                metrics = progress,
                stopText = mslFmt2(trade.activeSl),
                entryText = mslFmt2(trade.entrySpot),
                targetText = mslFmt2(levels.t1),
                stopLabel = if (trade.highestStage >= 2) "Trail SL" else if (trade.highestStage >= 1) "Cost SL" else "Stop",
                entryLabel = "Entry",
                targetLabel = "Target",
                secondaryTargetsNote = SignalLifecycleMath.formatSecondaryTargetsNote(
                    levels = levels,
                    formatPrice = ::mslFmt2,
                    originalStopText = if (stopMoved) mslFmt2(initialSlSpot) else null,
                    extraSuffix = if (isClosed && trade.exitReason.isNotBlank()) trade.exitReason else null
                )
            )
            Spacer(Modifier.height(6.dp))
            val jTiming = buildList {
                if (trade.entryTime.isNotBlank()) add("Entry ${trade.entryTime}")
                if (trade.t1ExitTime.isNotBlank()) add("T1 ${trade.t1ExitTime}")
                if (isClosed && trade.exitTime.isNotBlank()) {
                    add("Closed ${trade.exitTime}")
                } else if (trade.lastCheckTime.isNotBlank()) {
                    add("Check ${trade.lastCheckTime}")
                }
            }.joinToString(" · ").ifBlank { trade.date }
            val jStatus = when {
                isClosed && trade.netR >= 1.5 -> "CLOSED · T3"
                isClosed && trade.netR < 0.0 -> "CLOSED · SL"
                isClosed -> "CLOSED"
                trade.highestStage >= 2 -> "T1 · TRAIL"
                trade.highestStage >= 1 -> "SL AT COST"
                else -> "TRIGGERED"
            }
            SignalLifecycleTimingRow(
                timingLine = jTiming,
                statusLabel = jStatus,
                isClosed = isClosed,
                isTriggered = true,
                isTrailOrCost = trade.highestStage >= 1
            )
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                PriceGridCol("ENTRY OPT", "₹${mslFmt2(trade.entryOptPx)}", MaterialTheme.colorScheme.onSurface)
                PriceGridCol(if (isClosed) "EXIT OPT" else "MARK OPT", "₹${mslFmt2(if (isClosed) trade.exitOptPx else trade.lastMarkOptPx)}", if (isClosed) accent else MaterialTheme.colorScheme.onSurface)
                PriceGridCol("STAGE / EXP", "${MicroSlEngine.stageLabel(trade.highestStage)} · ${trade.targetExpansions}×", MaterialTheme.colorScheme.secondary)
            }
            if (isClosed) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Gross ${mslSignedInr(trade.grossInr)} · Costs -₹${mslFmt2(trade.costsInr)} · Net ${mslSignedInr(trade.netInr)} · ${trade.exitReason}",
                    style = MonoPriceSmall,
                    color = accent
                )
            } else if (onForceClose != null) {
                TextButton(onClick = onForceClose) { Text("Force Close") }
            }
        }
    }
}

@Composable
private fun MslPerformanceHeroCard(all: MicroSlEdgeRow, closedTrades: List<MicroSlTrade>) {
    val colors = LocalTradingColors.current
    val equityPoints = remember(closedTrades) {
        var cum = 0.0
        listOf(0.0) + closedTrades.map {
            cum += it.netR
            cum
        }
    }
    val lineColor = if (all.totalNetR >= 0.0) colors.bullish else colors.bearish
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("CUMULATIVE NET R", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
            Text(mslSignedR(all.totalNetR), style = MaterialTheme.typography.displaySmall, color = lineColor)
            Text(
                "Net ${mslSignedInr(all.totalNetInr)} · Win ${mslFmt1(all.winRatePct)}% · PF ${mslFmt2(all.profitFactor)} · Kelly ${mslFmt1(all.kellyPct)}%",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            if (equityPoints.size >= 2) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                ) {
                    val minV = equityPoints.minOrNull() ?: 0.0
                    val maxV = equityPoints.maxOrNull() ?: 1.0
                    val span = (maxV - minV).coerceAtLeast(0.5)
                    val zeroY = size.height - (((0.0 - minV) / span) * size.height).toFloat()
                    drawLine(
                        color = colors.border,
                        start = Offset(0f, zeroY),
                        end = Offset(size.width, zeroY),
                        strokeWidth = 1.5f
                    )
                    val path = Path()
                    equityPoints.forEachIndexed { idx, v ->
                        val x = (idx.toFloat() / (equityPoints.size - 1).coerceAtLeast(1)) * size.width
                        val y = size.height - (((v - minV) / span) * (size.height - 8f)).toFloat() - 4f
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color = lineColor, style = Stroke(width = 3.5f, cap = StrokeCap.Round))
                }
            }
        }
    }
}

@Composable
private fun MslPerfSummaryLine(row: MicroSlEdgeRow, isTotal: Boolean) {
    val colors = LocalTradingColors.current
    val col = if (row.avgNetR > 0) colors.bullish else if (row.avgNetR < 0) colors.bearish else MaterialTheme.colorScheme.onSurface
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                row.label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isTotal) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isTotal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text("N=${row.closedCount}", style = MonoPriceSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(3.dp))
        Text(
            "90% CI [${mslSignedR(row.ci90LowR)}, ${mslSignedR(row.ci90HighR)}] · Kelly ${mslFmt1(row.kellyPct)}%",
            style = MonoPriceSmall,
            color = col
        )
        Text(
            "MC P(>0): ${mslFmt1(row.mcProbProfitPct)}% · Med ${mslSignedR(row.mcMedianR)} · P95 DD -${mslFmt2(row.mcP95MaxDdR)}R",
            style = MonoPriceSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PriceGridCol(label: String, value: String, valueColor: Color) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 0.6.sp
        )
        Text(
            text = value,
            style = MonoPriceMedium,
            color = valueColor
        )
    }
}

@Composable
private fun MslSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun MslCard(title: String, subtitle: String? = null, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = LocalTradingColors.current.cardElevated),
        border = BorderStroke(1.dp, LocalTradingColors.current.border)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun MslEmptyCard(title: String, body: String) {
    MslCard(title = title) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Rounded.AutoGraph, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(28.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun mslFmt0(v: Double): String = String.format(Locale.US, "%.0f", v)
private fun mslFmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
private fun mslFmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
private fun mslSigned(v: Double): String = (if (v >= 0.0) "+" else "") + String.format(Locale.US, "%.1f", v)
private fun mslSignedR(v: Double): String = (if (v >= 0.0) "+" else "") + String.format(Locale.US, "%.2fR", v)
private fun mslSignedInr(v: Double): String = (if (v >= 0.0) "+₹" else "-₹") + String.format(Locale.US, "%.0f", abs(v))
