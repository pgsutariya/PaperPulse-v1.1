package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.iceberg.ActiveIceberg
import com.example.domain.iceberg.CapitalBacktestConfig
import com.example.domain.iceberg.CapitalBacktestReport
import com.example.domain.iceberg.CvdCandlePoint
import com.example.domain.iceberg.CvdDivergenceKind
import com.example.domain.iceberg.FootprintCandle
import com.example.domain.iceberg.FootprintReplaySimulator
import com.example.domain.iceberg.IcebergDataSource
import com.example.domain.iceberg.IcebergSide
import com.example.domain.iceberg.MultiTierCapitalBacktester
import com.example.domain.iceberg.MultiTierIcebergEngine
import com.example.domain.iceberg.ReplaySpeed
import com.example.domain.iceberg.SignalTier
import com.example.domain.iceberg.TickLevelData
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class FootprintChartMode(val label: String) {
    CANDLES("Candles"),
    FOOTPRINT("Footprint"),
    FOOTPRINT_ICEBERGS("FP + Icebergs")
}

private data class InspectedFootprintCell(
    val bar: FootprintCandle,
    val level: TickLevelData,
    val iceberg: ActiveIceberg?
)

/**
 * Unified Multi-Tier Order Flow Workstation mounted directly inside `ChartScreen`
 * when "Show Iceberg Detection" is toggled ON:
 * - Segmented mode toggle: `Candles` | `Footprint (Bid × Ask)` | `Footprint + Icebergs`
 * - `Lots` vs `Raw Qty` display toggle
 * - Tap-to-inspect cell tooltip (`Price`, `Bid × Ask`, `Delta`, `Reload Ratio`, `Iceberg Status`)
 * - Synchronized `CvdSubPane` with `CVD Pane: ON/OFF` and `Daily Session Reset (09:15 IST)`
 * - Per-tier Iceberg Confirmation toggles (`sniper`, `scalp`, `herozero`, `intraday`, `trade`, `swing`)
 * - Replay speed bar (`1×`, `5×`, `20×`, `Instant`)
 */
@Composable
fun MultiTierOrderFlowWorkspace(
    symbol: String,
    segment: MarketSegment,
    candles: List<Candle>,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val refPx = candles.lastOrNull()?.close ?: 0.0
    val spec = remember(symbol, segment, refPx) {
        MultiTierIcebergEngine.instrumentSpecFor(symbol, segment, refPx)
    }

    var chartMode by remember { mutableStateOf(FootprintChartMode.FOOTPRINT_ICEBERGS) }
    var showLots by remember { mutableStateOf(true) }
    var showCvdPane by remember { mutableStateOf(true) }
    var resetDailyIst by remember { mutableStateOf(segment != MarketSegment.CRYPTO) }
    var zoomedInFootprint by remember { mutableStateOf(true) }
    var selectedTier by remember { mutableStateOf(SignalTier.SNIPER) }
    var replaySpeed by remember { mutableStateOf(ReplaySpeed.X5) }
    var isReplaying by remember { mutableStateOf(false) }
    var replayLimit by remember(candles.size) { mutableIntStateOf(candles.size.coerceAtLeast(1)) }
    var inspectedCell by remember { mutableStateOf<InspectedFootprintCell?>(null) }

    val tierRequireMap = remember {
        mutableStateMapOf<SignalTier, Boolean>().apply {
            put(SignalTier.SNIPER, true)
            put(SignalTier.SCALP, false)
            put(SignalTier.HEROZERO, true)
            put(SignalTier.INTRADAY, false)
            put(SignalTier.TRADE, false)
            put(SignalTier.SWING, false)
        }
    }

    LaunchedEffect(isReplaying, replaySpeed, candles.size) {
        if (!isReplaying || candles.isEmpty()) return@LaunchedEffect
        if (replaySpeed == ReplaySpeed.INSTANT) {
            replayLimit = candles.size
            isReplaying = false
            return@LaunchedEffect
        }
        while (isReplaying && replayLimit < candles.size) {
            delay(replaySpeed.stepDelayMs)
            replayLimit = (replayLimit + 1).coerceAtMost(candles.size)
        }
        isReplaying = false
    }

    val visibleSourceCandles = remember(candles, replayLimit) {
        val capped = replayLimit.coerceIn(1, candles.size.coerceAtLeast(1))
        val slice = candles.take(capped)
        if (slice.size > 20) slice.takeLast(20) else slice
    }

    val fpPair by produceState(
        initialValue = emptyList<FootprintCandle>() to emptyList<ActiveIceberg>(),
        visibleSourceCandles, symbol, segment, selectedTier
    ) {
        if (visibleSourceCandles.isEmpty()) {
            value = emptyList<FootprintCandle>() to emptyList()
            return@produceState
        }
        delay(80L)
        value = withContext(Dispatchers.Default) {
            FootprintReplaySimulator.buildFootprintCandles(
                candles = visibleSourceCandles,
                symbol = symbol,
                segment = segment,
                tier = selectedTier
            )
        }
    }
    val footprintBars = fpPair.first
    val detectedIcebergs = fpPair.second

    val cvdSeries by produceState(
        initialValue = emptyList<CvdCandlePoint>(),
        footprintBars, segment, resetDailyIst, spec.lotSize
    ) {
        if (footprintBars.isEmpty()) {
            value = emptyList()
            return@produceState
        }
        value = withContext(Dispatchers.Default) {
            FootprintReplaySimulator.buildCvdSeries(
                bars = footprintBars,
                segment = segment,
                resetDaily0915Ist = resetDailyIst,
                lotSize = spec.lotSize
            )
        }
    }

    val (evalSymbol, usedFuturesProxy) = remember(symbol, selectedTier) {
        MultiTierIcebergEngine.resolveEvaluationSymbol(symbol, selectedTier)
    }
    val tierProfile = remember(selectedTier) { MultiTierIcebergEngine.profileFor(selectedTier) }
    val recentDiv = remember(cvdSeries) {
        if (cvdSeries.isNotEmpty()) FootprintReplaySimulator.findRecentDivergence(cvdSeries, cvdSeries.lastIndex)
        else CvdDivergenceKind.NONE
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("multi_tier_orderflow_workspace")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Header + Honest Synthetic Proxy Tag
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.AcUnit, contentDescription = null, tint = Color(0xFF06B6D4), modifier = Modifier.size(16.dp))
                        Text("Footprint & Multi-Tier CVD", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = "Lot ${spec.lotSize} • ${tierProfile.timeframe} • Exit ${tierProfile.exitMode.label}" +
                            if (usedFuturesProxy) " • Futures Proxy: $evalSymbol" else "",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(shape = RoundedCornerShape(5.dp), color = tradingColors.amberContainer) {
                    Text(
                        text = IcebergDataSource.SYNTHETIC_PROXY.badge,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = tradingColors.amber,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            // Segmented Chart Mode Toggle: Candles | Footprint | FP + Icebergs
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("footprint_mode_toggle")
            ) {
                FootprintChartMode.entries.forEachIndexed { idx, mode ->
                    SegmentedButton(
                        selected = chartMode == mode,
                        onClick = { chartMode = mode },
                        shape = SegmentedButtonDefaults.itemShape(idx, FootprintChartMode.entries.size),
                        modifier = Modifier.testTag("fp_mode_${mode.name.lowercase()}")
                    ) {
                        Text(mode.label, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            // Controls Row: Lots vs Raw Qty | Zoom | CVD Toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = showLots,
                    onClick = { showLots = !showLots },
                    label = { Text(if (showLots) "Units: Lots (/${spec.lotSize})" else "Units: Raw Qty", fontSize = 11.sp) },
                    modifier = Modifier.testTag("fp_lot_toggle")
                )
                FilterChip(
                    selected = zoomedInFootprint,
                    onClick = { zoomedInFootprint = !zoomedInFootprint },
                    label = { Text(if (zoomedInFootprint) "Zoom: Wide (≥48px)" else "Zoom: Compact", fontSize = 11.sp) },
                    modifier = Modifier.testTag("fp_zoom_toggle")
                )
                FilterChip(
                    selected = showCvdPane,
                    onClick = { showCvdPane = !showCvdPane },
                    label = { Text(if (showCvdPane) "CVD Pane: ON" else "CVD Pane: OFF", fontSize = 11.sp) },
                    modifier = Modifier.testTag("cvd_pane_toggle")
                )
            }

            // Synchronized Footprint + CVD Horizontal Scroll Area
            if (footprintBars.isEmpty()) {
                Text(
                    text = "Loading candles for Footprint & CVD overlay...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val candleWidthDp = if (zoomedInFootprint) 68.dp else 22.dp
                val totalWidthDp = (candleWidthDp * footprintBars.size).coerceAtLeast(320.dp)
                val scrollState = rememberScrollState()

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(scrollState),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FootprintCanvasOverlay(
                        bars = footprintBars,
                        icebergs = detectedIcebergs,
                        mode = chartMode,
                        showLots = showLots,
                        lotSize = spec.lotSize,
                        candleWidthPx = if (zoomedInFootprint) 68f else 22f,
                        onSelectCell = { inspectedCell = it },
                        modifier = Modifier
                            .width(totalWidthDp)
                            .height(210.dp)
                    )

                    if (showCvdPane && cvdSeries.isNotEmpty()) {
                        CvdSubPane(
                            series = cvdSeries,
                            candleWidthPx = if (zoomedInFootprint) 68f else 22f,
                            modifier = Modifier
                                .width(totalWidthDp)
                                .height(92.dp)
                        )
                    }
                }
            }

            // Tap-to-inspect Floating Tooltip Card
            inspectedCell?.let { cell ->
                val d = cell.level.delta
                val dColor = if (d >= 0L) tradingColors.bullish else tradingColors.bearish
                val div = if (showLots) spec.lotSize.toDouble() else 1.0
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, Color(0xFF06B6D4).copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("fp_tooltip_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Px ${String.format(Locale.US, "%.2f", cell.level.price)} • Bid ${formatCellQty(cell.level.bidVol / div, showLots)} × Ask ${formatCellQty(cell.level.askVol / div, showLots)}",
                                style = MonoPriceSmall,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Reload ${String.format(Locale.US, "%.1f×", cell.level.reloadRatio)} • " +
                                    (cell.iceberg?.let { "🧊 ${it.side.label} (${it.status.label})" } ?: "No iceberg"),
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = if (cell.iceberg != null) Color(0xFF06B6D4) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "Δ ${if (d >= 0L) "+" else ""}${formatCellQty(d / div, showLots)}",
                            style = MonoPriceSmall,
                            fontWeight = FontWeight.Bold,
                            color = dColor
                        )
                    }
                }
            }

            // CVD Daily Session Reset Checkbox + Divergence Badge
            if (showCvdPane) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = resetDailyIst,
                            onCheckedChange = { resetDailyIst = it },
                            modifier = Modifier.testTag("cvd_daily_reset_checkbox")
                        )
                        Text(
                            text = if (segment == MarketSegment.CRYPTO) "Daily Reset (00:00 UTC)" else "Daily Reset (09:15 IST)",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    if (recentDiv != CvdDivergenceKind.NONE) {
                        val divColor = if (recentDiv == CvdDivergenceKind.BULLISH_ABSORPTION) Color(0xFF06B6D4) else tradingColors.amber
                        Surface(shape = RoundedCornerShape(6.dp), color = divColor.copy(alpha = 0.16f)) {
                            Text(
                                text = recentDiv.label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = divColor,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                    .testTag("cvd_divergence_badge")
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = tradingColors.border)

            // Per-Tier Profile Selector + Independent Confirmation Toggle
            Text(
                text = "TIER ICEBERG PROFILES & CONFIRMATION GATE",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SignalTier.entries.forEach { tier ->
                    val req = tierRequireMap[tier] == true
                    FilterChip(
                        selected = selectedTier == tier,
                        onClick = { selectedTier = tier },
                        label = { Text("${tier.label}${if (req) " ✓" else ""}", fontSize = 11.sp) },
                        modifier = Modifier.testTag("tier_profile_${tier.key}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }
            val currentReq = tierRequireMap[selectedTier] == true
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${selectedTier.label}: ${tierProfile.proximityMultiplier}× prox • ${tierProfile.minVolumeMultiplier}× vol • BE ${tierProfile.beTrailTriggerR?.let { "+${it}R" } ?: "Off"}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${detectedIcebergs.size} active proxy zones detected on current window",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FilterChip(
                        selected = currentReq,
                        onClick = { tierRequireMap[selectedTier] = !currentReq },
                        label = { Text(if (currentReq) "Gate ON" else "Gate OFF", fontSize = 10.sp, fontWeight = FontWeight.Bold) },
                        modifier = Modifier.testTag("tier_gate_toggle_${selectedTier.key}")
                    )
                }
            }

            // Replay Speed Controls (1x, 5x, 20x, Instant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = {
                        if (!isReplaying && replayLimit >= candles.size) replayLimit = (candles.size / 3).coerceAtLeast(5)
                        isReplaying = !isReplaying
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("fp_replay_play_btn")
                ) {
                    Icon(if (isReplaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isReplaying) "Pause" else "Replay", fontSize = 11.sp)
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ReplaySpeed.entries.forEach { sp ->
                        FilterChip(
                            selected = replaySpeed == sp,
                            onClick = { replaySpeed = sp },
                            label = { Text(sp.label, fontSize = 10.sp) },
                            modifier = Modifier.testTag("fp_speed_${sp.name.lowercase()}")
                        )
                    }
                }
            }

            HorizontalDivider(color = tradingColors.border)

            CapitalBacktestComparisonCard(
                symbol = symbol,
                segment = segment,
                tier = selectedTier,
                candles = candles,
                requireGate = currentReq
            )
        }
    }
}

@Composable
private fun CapitalBacktestComparisonCard(
    symbol: String,
    segment: MarketSegment,
    tier: SignalTier,
    candles: List<Candle>,
    requireGate: Boolean
) {
    val tradingColors = LocalTradingColors.current
    val capitalPresets = listOf(100_000.0 to "₹1L", 500_000.0 to "₹5L", 1_000_000.0 to "₹10L", 2_500_000.0 to "₹25L")
    var selectedCapital by remember { mutableStateOf(MultiTierCapitalBacktester.DEFAULT_CAPITAL) }
    val instType = remember(symbol, segment) {
        if (symbol.uppercase(Locale.US).contains("NIFTY") || symbol.uppercase(Locale.US).contains("SENSEX")) InstrumentType.FUTURES
        else InstrumentType.STOCK
    }
    val curr = if (segment == MarketSegment.CRYPTO || segment == MarketSegment.FOREX) "$" else "₹"

    var runToken by remember { mutableIntStateOf(0) }
    var isRunningBt by remember { mutableStateOf(false) }
    var reportPair by remember { mutableStateOf<Pair<CapitalBacktestReport, CapitalBacktestReport>?>(null) }

    // Off-main-thread execution triggered ONLY on preset/tier/symbol change or explicit Run click
    // (never re-runs synchronously on every live candle tick).
    LaunchedEffect(symbol, segment, tier, selectedCapital, instType, runToken, candles.size >= 58) {
        val snapshot = candles.toList()
        if (snapshot.size < 58) {
            reportPair = null
            isRunningBt = false
            return@LaunchedEffect
        }
        isRunningBt = true
        delay(120L)
        reportPair = withContext(Dispatchers.Default) {
            val gateOff = MultiTierCapitalBacktester.run(
                candles = snapshot,
                symbol = symbol,
                segment = segment,
                tier = tier,
                instrumentType = instType,
                config = CapitalBacktestConfig(initialCapital = selectedCapital, requireIcebergConfirmation = false)
            )
            val gateOn = MultiTierCapitalBacktester.run(
                candles = snapshot,
                symbol = symbol,
                segment = segment,
                tier = tier,
                instrumentType = instType,
                config = CapitalBacktestConfig(initialCapital = selectedCapital, requireIcebergConfirmation = true)
            )
            gateOff to gateOn
        }
        isRunningBt = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("capital_backtest_card")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "CAPITAL BACKTEST (${tier.label.uppercase(Locale.US)})",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (isRunningBt) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                }
                Text(
                    text = "${candles.size} bars • 1% risk",
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            capitalPresets.forEach { (amt, label) ->
                FilterChip(
                    selected = selectedCapital == amt,
                    onClick = { selectedCapital = amt },
                    label = { Text(if (curr == "$") label.replace("₹", "$") else label, fontSize = 10.sp) },
                    modifier = Modifier.testTag("bt_cap_${amt.toLong()}")
                )
            }
            OutlinedButton(
                onClick = { runToken++ },
                enabled = !isRunningBt && candles.size >= 58,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("bt_rerun_button")
            ) {
                Text(if (isRunningBt) "Running…" else "Re-run", fontSize = 10.sp)
            }
        }

        val currentPair = reportPair
        if (currentPair == null) {
            Text(
                text = if (isRunningBt) {
                    "Computing ${curr}${formatMoney(selectedCapital)} backtest in background…"
                } else {
                    "Need at least 58 loaded candles to run the ${curr}${formatMoney(selectedCapital)} backtest (currently ${candles.size})."
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val (offRep, onRep) = currentPair
            val activeRep = if (requireGate) onRep else offRep
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BacktestStatColumn(
                    title = "All Trades (Gate OFF)",
                    report = offRep,
                    currency = curr,
                    highlighted = !requireGate,
                    modifier = Modifier.weight(1f)
                )
                BacktestStatColumn(
                    title = "Iceberg Gate ON",
                    report = onRep,
                    currency = curr,
                    highlighted = requireGate,
                    modifier = Modifier.weight(1f)
                )
            }

            if (activeRep.equityCurve.size >= 2) {
                val eqColor = if (activeRep.netPnlAmount >= 0.0) tradingColors.bullish else tradingColors.bearish
                val minEq = activeRep.equityCurve.minOrNull() ?: selectedCapital
                val maxEq = activeRep.equityCurve.maxOrNull() ?: selectedCapital
                val eqSpan = (maxEq - minEq).coerceAtLeast(1.0)
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .testTag("capital_bt_equity_canvas")
                ) {
                    val stepX = size.width / (activeRep.equityCurve.size - 1).coerceAtLeast(1).toFloat()
                    for (k in 1 until activeRep.equityCurve.size) {
                        val x1 = (k - 1) * stepX
                        val x2 = k * stepX
                        val y1 = size.height - (((activeRep.equityCurve[k - 1] - minEq) / eqSpan).toFloat() * (size.height - 8f)) - 4f
                        val y2 = size.height - (((activeRep.equityCurve[k] - minEq) / eqSpan).toFloat() * (size.height - 8f)) - 4f
                        drawLine(eqColor, Offset(x1, y1), Offset(x2, y2), strokeWidth = 2.5f)
                    }
                }
            }
        }
    }
}

@Composable
private fun BacktestStatColumn(
    title: String,
    report: CapitalBacktestReport,
    currency: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val pnlColor = if (report.netPnlAmount >= 0.0) tradingColors.bullish else tradingColors.bearish
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, if (highlighted) MaterialTheme.colorScheme.primary else tradingColors.border),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = "${if (report.netPnlAmount >= 0.0) "+" else ""}$currency${formatMoney(report.netPnlAmount)} (${String.format(Locale.US, "%+.2f%%", report.netPnlPct)})",
                style = MonoPriceSmall,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = pnlColor
            )
            Text(
                text = "Final $currency${formatMoney(report.finalEquity)} • DD ${String.format(Locale.US, "%.2f%%", report.maxDrawdownPct)}",
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "${report.tradeCount} trades • WR ${String.format(Locale.US, "%.0f%%", report.winRatePct)} • ${String.format(Locale.US, "%+.2fR", report.netR)}",
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "PF ${String.format(Locale.US, "%.2f", report.profitFactor)} • BE ${report.beTrailedCount} • Skip ${report.skippedByGate}",
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun formatMoney(value: Double): String = String.format(Locale.US, "%,.0f", value)

@Composable
private fun FootprintCanvasOverlay(
    bars: List<FootprintCandle>,
    icebergs: List<ActiveIceberg>,
    mode: FootprintChartMode,
    showLots: Boolean,
    lotSize: Int,
    candleWidthPx: Float,
    onSelectCell: (InspectedFootprintCell) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val bullColor = tradingColors.bullish
    val bearColor = tradingColors.bearish
    val goldPoc = Color(0xFFF59E0B)
    val cyanIce = Color(0xFF06B6D4)
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val neutralCellFill = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
    val cellTextColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
    val textMeasurer = rememberTextMeasurer()
    val cellLabelStyle = remember(cellTextColor) {
        TextStyle(color = cellTextColor, fontSize = 8.sp, fontWeight = FontWeight.Medium)
    }

    val iceByBarPrice = remember(icebergs) {
        icebergs.associateBy { "${it.timestampMillis}_${it.price}" }
    }
    val minPrice = remember(bars) { bars.minOfOrNull { it.low } ?: 0.0 }
    val maxPrice = remember(bars) { bars.maxOfOrNull { it.high } ?: 1.0 }
    val span = (maxPrice - minPrice).coerceAtLeast(0.01)
    val unitDiv = if (showLots) lotSize.coerceAtLeast(1).toDouble() else 1.0
    val measuredLabels = remember(bars, showLots, lotSize, cellLabelStyle, mode, candleWidthPx) {
        if (mode == FootprintChartMode.CANDLES || candleWidthPx < 48f) emptyMap()
        else {
            buildMap {
                bars.forEachIndexed { bIdx, bar ->
                    bar.levels.forEachIndexed { rIdx, lvl ->
                        val bStr = formatCompactCell(lvl.bidVol / unitDiv, showLots)
                        val aStr = formatCompactCell(lvl.askVol / unitDiv, showLots)
                        put(bIdx * 100 + rIdx, textMeasurer.measure("$bStr×$aStr", style = cellLabelStyle, maxLines = 1))
                    }
                }
            }
        }
    }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .pointerInput(bars, iceByBarPrice, mode) {
                detectTapGestures { offset ->
                    if (bars.isEmpty()) return@detectTapGestures
                    val barW = size.width.toFloat() / bars.size.toFloat()
                    val barIdx = (offset.x / barW).toInt().coerceIn(0, bars.lastIndex)
                    val bar = bars[barIdx]
                    if (bar.levels.isEmpty()) return@detectTapGestures
                    val tapPrice = maxPrice - (offset.y / size.height.toFloat()) * span
                    val nearest = bar.levels.minByOrNull { abs(it.price - tapPrice) } ?: bar.levels.first()
                    val matchIce = iceByBarPrice["${bar.timestampMillis}_${nearest.price}"]
                    onSelectCell(InspectedFootprintCell(bar, nearest, matchIce))
                }
            }
            .testTag("footprint_canvas_overlay")
    ) {
        if (bars.isEmpty()) return@Canvas
        val barW = size.width / bars.size.toFloat()
        val showCells = mode != FootprintChartMode.CANDLES && candleWidthPx >= 48f
        val padY = 12f
        val usableH = (size.height - padY * 2f).coerceAtLeast(10f)

        fun priceToY(px: Double): Float =
            padY + usableH - (((px - minPrice) / span).toFloat() * usableH)

        bars.forEachIndexed { idx, bar ->
            val left = idx * barW
            val centerX = left + barW * 0.5f
            val isBull = bar.close >= bar.open
            val barColor = if (isBull) bullColor else bearColor

            // Wick & body
            val highY = priceToY(bar.high)
            val lowY = priceToY(bar.low)
            val openY = priceToY(bar.open)
            val closeY = priceToY(bar.close)
            drawLine(barColor.copy(alpha = if (showCells) 0.35f else 0.9f), Offset(centerX, highY), Offset(centerX, lowY), strokeWidth = 2f)
            val bodyTop = min(openY, closeY)
            val bodyH = max(3f, abs(closeY - openY))
            val bodyW = if (showCells) barW * 0.14f else barW * 0.56f
            drawRect(barColor.copy(alpha = if (showCells) 0.35f else 0.9f), Offset(centerX - bodyW * 0.5f, bodyTop), Size(bodyW, bodyH))

            if (showCells && bar.levels.isNotEmpty()) {
                val cellH = (usableH / bar.levels.size.toFloat()).coerceAtLeast(10f)
                bar.levels.forEachIndexed { rIdx, lvl ->
                    val yTop = priceToY(lvl.price) - cellH * 0.45f
                    // levels are sorted descending by price: rIdx+1 is one tick LOWER, rIdx-1 is one tick HIGHER
                    val lowerLvl = bar.levels.getOrNull(rIdx + 1)
                    val higherLvl = bar.levels.getOrNull(rIdx - 1)
                    val buyImb = lowerLvl != null && MultiTierIcebergEngine.isDiagonalImbalance(lvl.askVol, lowerLvl.bidVol)
                    val sellImb = higherLvl != null && MultiTierIcebergEngine.isDiagonalImbalance(lvl.bidVol, higherLvl.askVol)
                    val isPoc = abs(lvl.price - bar.pocPrice) < 0.0001
                    val ice = iceByBarPrice["${bar.timestampMillis}_${lvl.price}"]

                    val fillColor = when {
                        buyImb -> bullColor.copy(alpha = 0.28f)
                        sellImb -> bearColor.copy(alpha = 0.28f)
                        else -> neutralCellFill
                    }
                    val cellW = (barW - 4f).coerceAtLeast(2f)
                    val rectH = (cellH - 2f).coerceAtLeast(2f)
                    drawRect(fillColor, Offset(left + 2f, yTop), Size(cellW, rectH))

                    if (isPoc) {
                        drawRect(goldPoc, Offset(left + 2f, yTop), Size(cellW, rectH), style = Stroke(width = 2f))
                    }
                    if (mode == FootprintChartMode.FOOTPRINT_ICEBERGS && ice != null) {
                        drawRect(cyanIce, Offset(left + 1f, yTop - 1f), Size((barW - 2f).coerceAtLeast(2f), cellH), style = Stroke(width = 3f))
                    }

                    if (cellW >= 42f && rectH >= 12f) {
                        measuredLabels[idx * 100 + rIdx]?.let { measured ->
                            val tx = left + 2f + ((cellW - measured.size.width) * 0.5f).coerceAtLeast(1f)
                            val ty = yTop + ((rectH - measured.size.height) * 0.5f).coerceAtLeast(0f)
                            drawText(measured, topLeft = Offset(tx, ty))
                        }
                    }
                }
            } else if (mode == FootprintChartMode.FOOTPRINT_ICEBERGS) {
                // Zoomed-out clean candlesticks + cyan dots marking active iceberg levels
                bar.levels.forEach { lvl ->
                    if (iceByBarPrice.containsKey("${bar.timestampMillis}_${lvl.price}")) {
                        drawCircle(color = cyanIce, radius = 5f, center = Offset(centerX, priceToY(lvl.price)))
                    }
                }
            }
        }
    }
}

@Composable
private fun CvdSubPane(
    series: List<CvdCandlePoint>,
    candleWidthPx: Float,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val bullColor = tradingColors.bullish
    val bearColor = tradingColors.bearish
    val cyan = Color(0xFF06B6D4)
    val amber = tradingColors.amber
    val bgColor = MaterialTheme.colorScheme.surfaceContainerLowest

    val minV = remember(series) { series.minOfOrNull { it.lowCvd } ?: -1.0 }
    val maxV = remember(series) { series.maxOfOrNull { it.highCvd } ?: 1.0 }
    val span = (maxV - minV).coerceAtLeast(1.0)

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .testTag("cvd_sub_pane_canvas")
    ) {
        if (series.isEmpty()) return@Canvas
        val barW = size.width / series.size.toFloat()
        val padY = 10f
        val usableH = (size.height - padY * 2f).coerceAtLeast(8f)

        fun valToY(v: Double): Float = padY + usableH - (((v - minV) / span).toFloat() * usableH)

        // Zero baseline
        val zeroY = valToY(0.0).coerceIn(0f, size.height)
        drawLine(Color.Gray.copy(alpha = 0.4f), Offset(0f, zeroY), Offset(size.width, zeroY), strokeWidth = 1f)

        series.forEachIndexed { idx, pt ->
            val centerX = idx * barW + barW * 0.5f
            val isBull = pt.closeCvd >= pt.openCvd
            val c = if (isBull) bullColor else bearColor
            drawLine(c, Offset(centerX, valToY(pt.highCvd)), Offset(centerX, valToY(pt.lowCvd)), strokeWidth = 1.5f)
            val oY = valToY(pt.openCvd)
            val cY = valToY(pt.closeCvd)
            val top = min(oY, cY)
            val h = max(2f, abs(cY - oY))
            val bw = (if (candleWidthPx >= 48f) barW * 0.35f else barW * 0.58f).coerceAtLeast(2f)
            drawRect(c, Offset(centerX - bw * 0.5f, top), Size(bw, h))

            when (pt.divergence) {
                CvdDivergenceKind.BULLISH_ABSORPTION ->
                    drawCircle(cyan, radius = 4.5f, center = Offset(centerX, valToY(pt.lowCvd) + 5f))
                CvdDivergenceKind.BEARISH_ABSORPTION ->
                    drawCircle(amber, radius = 4.5f, center = Offset(centerX, valToY(pt.highCvd) - 5f))
                CvdDivergenceKind.NONE -> Unit
            }
        }
    }
}

private fun formatCellQty(value: Double, isLots: Boolean): String =
    if (isLots) String.format(Locale.US, "%.1fL", value)
    else String.format(Locale.US, "%.0f", value)

private fun formatCompactCell(value: Double, isLots: Boolean): String = when {
    value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
    value >= 1_000 -> String.format(Locale.US, "%.1fk", value / 1_000.0)
    isLots && value < 10.0 -> String.format(Locale.US, "%.1f", value)
    else -> String.format(Locale.US, "%.0f", value)
}
