package com.example.ui.screens.optionchain

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.engine.OptionGreeksCalculator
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
        // Phase 5.4 stub disclosure banner
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = tradingColors.violetContainer,
                border = BorderStroke(1.dp, tradingColors.violet.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("backtest_stub_notice")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = "Backtest preview notice",
                        tint = tradingColors.violet,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Expired Options Payoff Preview",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.violet
                        )
                        Text(
                            text = "Full backtest coming in a later phase. Showing expiry payoff replay for the selected historical expiry.",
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

        item { Spacer(Modifier.height(16.dp)) }
    }
}
