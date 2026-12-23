package com.example.ui.screens.optionchain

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.options.BacktestExitReason
import com.example.domain.options.HistoricalExpiryPreset
import com.example.domain.options.OptionStrategyPreset
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

/**
 * Phase 5.3 Straddle Chain & Intraday PCR tab.
 *
 * Plots:
 * 1. ATM Straddle combined premium (`ATM CE LTP + ATM PE LTP`) across time (intraday) per expiry.
 * 2. Put-Call Ratio (`Total PE OI / Total CE OI`) across time (intraday) computed from the chain's total OI.
 */
@Composable
fun StraddleAndPcrTab(
    state: OptionChainUiState,
    onSelectExpiry: (String) -> Unit,
    onOpenFeedSettings: () -> Unit,
    onSnapshotNow: () -> Unit = {},
    onClearSession: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val snap = state.snapshot
    val activeExpiry = snap?.expiry ?: state.selectedExpiry.orEmpty()
    val straddlePoints = state.activeStraddleSeries
    val pcrPoints = state.activePcrSeries
    val latestStraddle = straddlePoints.lastOrNull()
    val latestPcr = pcrPoints.lastOrNull()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("straddle_pcr_tab_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (state.isSeededFallback || state.isIntradaySeriesSeeded) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = tradingColors.amber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, tradingColors.amber.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (state.isSeededFallback) {
                                "Seeded sample intraday series — connect Angel One to load live chain."
                            } else {
                                "Intraday series preview seeded until live chain snapshots accumulate."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onOpenFeedSettings) {
                            Text("Connect")
                        }
                    }
                }
            }
        }

        // Expiry selector for Straddle & PCR
        if (snap != null && snap.availableExpiries.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "EXPIRY:",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    snap.availableExpiries.take(6).forEach { exp ->
                        FilterChip(
                            selected = activeExpiry == exp,
                            onClick = { onSelectExpiry(exp) },
                            label = { Text(exp, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("straddle_expiry_$exp")
                        )
                    }
                }
            }
        }

        // ATM Straddle Summary Card
        if (latestStraddle != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "${state.selectedUnderlying} ATM STRADDLE ($activeExpiry)",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "₹${latestStraddle.combinedPremium.toPlainString()}",
                                    style = MonoPriceMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = tradingColors.violet
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer
                            ) {
                                Text(
                                    text = "ATM ${latestStraddle.atmStrike.stripTrailingZeros().toPlainString()}",
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = "ATM CE LTP",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "₹${latestStraddle.ceLtp.toPlainString()}",
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = tradingColors.bullish
                                )
                            }
                            Column {
                                Text(
                                    text = "ATM PE LTP",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "₹${latestStraddle.peLtp.toPlainString()}",
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = tradingColors.bearish
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "TOTAL CE / PE OI",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 9.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (latestPcr != null) {
                                        "${OptionGreeksCalculator.formatOiCompact(latestPcr.totalCallOi)} / ${OptionGreeksCalculator.formatOiCompact(latestPcr.totalPutOi)}"
                                    } else {
                                        "—"
                                    },
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        // Local 1-Minute Session Recorder: Straddle/Strangle + VWAP & Multi-Strike OI Evolution
        item(key = "intraday_recorder_section") {
            IntradayOptionRecorderSection(
                points = state.activeRecordedMinutes,
                isSeeded = state.isSeededFallback,
                onSnapshotNow = onSnapshotNow,
                onClearSession = onClearSession
            )
        }

        // ATM Straddle Premium Intraday Line Chart
        item {
            IntradaySeriesLineChartCard(
                title = "ATM Straddle Premium (Intraday)",
                subtitle = "Combined ATM CE + PE premium across session for $activeExpiry",
                badgeLabel = if (state.isIntradaySeriesSeeded) "SEEDED" else "LIVE",
                badgeColor = if (state.isIntradaySeriesSeeded) tradingColors.amber else tradingColors.bullish,
                points = straddlePoints.map { it.timeLabel to it.combinedPremium.toDouble() },
                lineColor = tradingColors.violet,
                valueFormatter = { v -> "₹${String.format(Locale.US, "%.2f", v)}" },
                testTagName = "straddle_intraday_chart"
            )
        }

        // Intraday PCR Line Chart
        item {
            val currentPcr = latestPcr?.pcr ?: snap?.pcr ?: 1.0
            val pcrColor = when {
                currentPcr >= 1.05 -> tradingColors.bullish
                currentPcr <= 0.75 -> tradingColors.bearish
                else -> MaterialTheme.colorScheme.primary
            }
            IntradaySeriesLineChartCard(
                title = "Intraday Put-Call Ratio (PCR)",
                subtitle = "Total PE OI ÷ Total CE OI across time (dashed line = 1.00 neutral)",
                badgeLabel = String.format(Locale.US, "PCR %.2f", currentPcr),
                badgeColor = pcrColor,
                points = pcrPoints.map { it.timeLabel to it.pcr },
                lineColor = pcrColor,
                valueFormatter = { v -> String.format(Locale.US, "%.2f", v) },
                referenceLineValue = 1.0,
                testTagName = "pcr_intraday_chart"
            )
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

/**
 * Phase 5.4 Expired Options Backtest (Stub) tab.
 *
 * Lets the user pick a historical expiry and strategy preset, replays the expiry payoff curve
 * with the historical settlement spot marker, and displays a clear note that the full
 * historical tick/bar backtest engine is coming in a later phase.
 */
@Composable
fun ExpiredBacktestStubTab(
    state: OptionChainUiState,
    onSelectHistoricalExpiry: (HistoricalExpiryPreset) -> Unit,
    onSelectBacktestPreset: (OptionStrategyPreset) -> Unit,
    onUpdateBacktestConfig: ((com.example.domain.options.ExpiredBacktestConfig) -> com.example.domain.options.ExpiredBacktestConfig) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val selected = state.selectedHistoricalExpiry

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("expired_backtest_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Real Expired Options Backtest Engine Banner
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = tradingColors.bullishContainer,
                border = BorderStroke(1.dp, tradingColors.bullish.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("backtest_engine_banner")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = "Expired options backtest engine",
                        tint = tradingColors.bullish,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Multi-Expiry Black-Scholes Backtester (LIVE)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.bullish
                        )
                        Text(
                            text = "Replays all historical expiry cycles with theta decay, SL/Target early exits, and per-leg slippage.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Historical Expiry Picker
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Select Historical Expiry (${state.selectedUnderlying})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.historicalExpiries.forEach { preset ->
                        FilterChip(
                            selected = selected?.expiryLabel == preset.expiryLabel,
                            onClick = { onSelectHistoricalExpiry(preset) },
                            label = { Text(preset.expiryLabel, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("backtest_expiry_${preset.expiryLabel}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }
            }
        }

        // Strategy Preset Selector
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OptionStrategyPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = state.backtestPreset == preset,
                        onClick = { onSelectBacktestPreset(preset) },
                        label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("backtest_preset_${preset.name.lowercase()}")
                    )
                }
            }
        }

        // Interactive Backtest Parameter Controls (DTE, IV, SL%, Tgt%, Statutory Taxes)
        item {
            val cfg = state.backtestConfig
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(1, 3, 5, 7).forEach { dte ->
                    FilterChip(
                        selected = cfg.dteDays == dte,
                        onClick = { onUpdateBacktestConfig { it.copy(dteDays = dte) } },
                        label = { Text("${dte}DTE", style = MaterialTheme.typography.labelSmall) }
                    )
                }
                listOf(12.0, 16.0, 22.0).forEach { iv ->
                    FilterChip(
                        selected = cfg.impliedVolPct == iv,
                        onClick = { onUpdateBacktestConfig { it.copy(impliedVolPct = iv) } },
                        label = { Text("IV ${iv.toInt()}%", style = MaterialTheme.typography.labelSmall) }
                    )
                }
                FilterChip(
                    selected = cfg.includeStatutoryCharges,
                    onClick = {
                        onUpdateBacktestConfig { it.copy(includeStatutoryCharges = !it.includeStatutoryCharges) }
                    },
                    label = {
                        Text(
                            if (cfg.includeStatutoryCharges) "STT/Taxes: ON" else "STT/Taxes: OFF",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tradingColors.bullishContainer,
                        selectedLabelColor = tradingColors.bullish
                    )
                )
            }
        }

        // Historical Settlement Summary Card
        if (selected != null) {
            item {
                val pnl = state.backtestRealizedPnl
                val pnlColor = if (pnl >= BigDecimal.ZERO) tradingColors.bullish else tradingColors.bearish
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "ENTRY SPOT",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 9.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "₹${selected.entrySpot.toPlainString()}",
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Column {
                            Text(
                                text = "EXPIRY SETTLEMENT",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 9.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "₹${selected.settlementSpot.toPlainString()}",
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold,
                                color = tradingColors.amber
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "EXPIRY P&L (1 LOT)",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 9.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = formatSignedInr(pnl),
                                style = MonoPriceMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = pnlColor
                            )
                        }
                    }
                }
            }

            // Payoff Chart for Selected Historical Expiry
            item {
                PayoffLineChartCard(
                    analysis = state.backtestPayoffAnalysis,
                    settlementSpot = selected.settlementSpot,
                    title = "${selected.underlying} ${selected.expiryLabel} • ${state.backtestPreset.label}"
                )
            }

            // Legs breakdown
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Replayed Strategy Legs (${state.backtestLegs.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        state.backtestLegs.forEach { leg ->
                            Text(
                                text = "${leg.side.name} ${leg.lots}L (${leg.totalQuantity}) • ${leg.strikePrice.stripTrailingZeros().toPlainString()} ${leg.instrumentType.label} @ ₹${leg.entryPrice.toPlainString()}",
                                style = MonoPriceSmall,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Full Multi-Expiry Backtest Report Card + Equity Curve
        state.backtestReport?.let { report ->
            if (report.trades.isNotEmpty()) {
                item {
                    val netPositive = report.netPnl >= BigDecimal.ZERO
                    val netColor = if (netPositive) tradingColors.bullish else tradingColors.bearish
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, tradingColors.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("expired_backtest_report_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Backtest Summary (${report.trades.size} Expiries • ${report.strategyLabel})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("NET P&L", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(formatSignedInr(report.netPnl), style = MonoPriceSmall, fontWeight = FontWeight.ExtraBold, color = netColor)
                                }
                                Column {
                                    Text("WIN RATE", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${String.format(Locale.US, "%.1f", report.winRatePct)}%", style = MonoPriceSmall, fontWeight = FontWeight.Bold)
                                }
                                Column {
                                    Text("PROFIT FACTOR", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(String.format(Locale.US, "%.2f", report.profitFactor), style = MonoPriceSmall, fontWeight = FontWeight.Bold)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("MAX DD", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("₹${report.maxDrawdown.toPlainString()}", style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = tradingColors.bearish)
                                }
                            }
                            Text(
                                text = "Statutory brokerage + STT + GST + stamp duty: -₹${report.totalCharges.toPlainString()} · Slippage ${state.backtestConfig.slippagePerLegPoints} pt/leg",
                                style = MonoPriceSmall,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            // Equity curve sparkline
                            val curve = report.equityCurve
                            if (curve.size >= 2) {
                                val minE = curve.minOrNull() ?: 0.0
                                val maxE = curve.maxOrNull() ?: 1.0
                                val span = (maxE - minE).coerceAtLeast(1.0)
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(64.dp)
                                ) {
                                    val zeroY = size.height - (((0.0 - minE) / span).toFloat().coerceIn(0f, 1f) * size.height)
                                    drawLine(
                                        color = tradingColors.border.copy(alpha = 0.6f),
                                        start = Offset(0f, zeroY),
                                        end = Offset(size.width, zeroY),
                                        strokeWidth = 1.dp.toPx()
                                    )
                                    val path = Path().apply {
                                        curve.forEachIndexed { idx, v ->
                                            val x = (idx.toFloat() / (curve.size - 1).toFloat()) * size.width
                                            val y = size.height - (((v - minE) / span).toFloat().coerceIn(0f, 1f) * size.height)
                                            if (idx == 0) moveTo(x, y) else lineTo(x, y)
                                        }
                                    }
                                    drawPath(
                                        path = path,
                                        color = netColor,
                                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                                    )
                                }
                            }

                            HorizontalDivider(color = tradingColors.border.copy(alpha = 0.5f))
                            report.trades.forEach { t ->
                                val tCol = if (t.realizedPnl >= BigDecimal.ZERO) tradingColors.bullish else tradingColors.bearish
                                val reasonCol = when (t.exitReason) {
                                    BacktestExitReason.TARGET_HIT -> tradingColors.bullish
                                    BacktestExitReason.SL_HIT -> tradingColors.bearish
                                    BacktestExitReason.EXPIRY_SETTLE -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(t.expiryLabel, style = MonoPriceSmall, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "${t.exitReason.label} (D${t.exitDayIndex})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = reasonCol
                                    )
                                    Text(
                                        text = formatSignedInr(t.realizedPnl),
                                        style = MonoPriceSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = tCol
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}
