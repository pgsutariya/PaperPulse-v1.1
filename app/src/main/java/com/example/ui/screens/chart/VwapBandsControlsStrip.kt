package com.example.ui.screens.chart

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.analysis.CandleFamilyBacktestStats
import com.example.domain.analysis.MultiAssetVwapSnapshot
import com.example.domain.analysis.VwapAlertEvent
import com.example.domain.analysis.VwapAssetGroup
import com.example.domain.analysis.VwapBacktestReport
import com.example.domain.analysis.VwapBandsConfig
import com.example.domain.analysis.VwapBandsPreferences
import com.example.domain.analysis.VwapConfirmedCandleSignal
import com.example.domain.analysis.VwapExecutionPlan
import com.example.domain.analysis.VwapMarketRegime
import com.example.domain.analysis.VwapWallConfluenceResult
import com.example.domain.analysis.VwapWallVerdict
import com.example.domain.model.MarketSegment
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.round

/**
 * Upgraded inline controls strip for the Multi-Asset VWAP Bands Pro v2 suite:
 * - Live telemetry, regime, alert badge, and 1-tap `Trade` prefill on the latest signal
 * - Auto-shown OI/GEX Wall Confluence Card with 1-tap `Trade Wall` execution plan
 * - Persisted band toggles, custom `±1/2/3 SD` multiplier sliders, per-asset presets
 * - Per-condition alert switches, delivery toggles, and live alert feed
 * - Collapsible zero-lookahead Backtest Scorecard & Win-Rate HUD
 * - Watchlist Scanner launcher button
 */
@Composable
fun VwapBandsControlsStrip(
    config: VwapBandsConfig,
    preferences: VwapBandsPreferences,
    snapshot: MultiAssetVwapSnapshot,
    backtestReport: VwapBacktestReport,
    wallConfluence: VwapWallConfluenceResult?,
    confirmedCandleSignals: List<VwapConfirmedCandleSignal>,
    candleFamilyBacktest: List<CandleFamilyBacktestStats>,
    alertFeed: List<VwapAlertEvent>,
    segment: MarketSegment?,
    symbol: String,
    onToggleBandLevel: (Int) -> Unit,
    onToggleWeekly: () -> Unit,
    onToggleSignals: () -> Unit,
    onToggleConfirmedCandles: () -> Unit,
    onToggleSource: () -> Unit,
    onToggleMcxUsAnchor: () -> Unit,
    onSetMultiplier: (Int, Double) -> Unit,
    onToggleAlertCondition: (String) -> Unit,
    onToggleAlertDelivery: (String) -> Unit,
    onSaveAssetPreset: () -> Unit,
    onApplyAssetPreset: (VwapAssetGroup) -> Unit,
    onTradeSignal: (isLong: Boolean, entry: Double, sl: Double, target: Double, label: String) -> Unit,
    onTradeWallPlan: (VwapExecutionPlan) -> Unit,
    onOpenScanner: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    var showCustomize by remember { mutableStateOf(false) }
    var showBacktest by remember { mutableStateOf(false) }

    val activeAssetGroup = remember(segment, symbol) {
        VwapAssetGroup.fromSegment(segment, symbol)
    }

    val regimeColor = when (snapshot.currentRegime) {
        VwapMarketRegime.TREND_UP -> colors.bullish
        VwapMarketRegime.TREND_DOWN -> colors.bearish
        VwapMarketRegime.BALANCED_RANGE -> colors.amber
        VwapMarketRegime.COMPRESSION -> MaterialTheme.colorScheme.tertiary
        VwapMarketRegime.OPENING_NOISE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val lastPt = snapshot.lastVwap
    val sdPct = if (lastPt != null && lastPt.vwap > 0.0) {
        (lastPt.stdDev / lastPt.vwap) * 100.0
    } else 0.0

    fun fmt(v: Double): String = if (snapshot.tickSize < 0.01) {
        String.format(Locale.US, "%.4f", v)
    } else {
        String.format(Locale.US, "%.2f", v)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("vwap_pro_controls_strip")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // 1. Header / live telemetry row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "VWAP PRO",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF2962FF)
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = regimeColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = snapshot.currentRegime.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = regimeColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (snapshot.isPercentageFallback) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = colors.amber.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = "FIXED %",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.amber,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = snapshot.anchorLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    snapshot.latestAlert?.let { alert ->
                        val alertCol = if (alert.kind.isBullish) colors.bullish else colors.bearish
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = alertCol.copy(alpha = 0.16f),
                            modifier = Modifier.testTag("vwap_pro_latest_alert_badge")
                        ) {
                            Text(
                                text = alert.kind.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = alertCol,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                TextButton(
                    onClick = onReset,
                    modifier = Modifier.testTag("vwap_pro_reset_btn")
                ) {
                    Text("Reset", style = MaterialTheme.typography.labelSmall)
                }
            }

            // 2. Live values readout
            if (lastPt != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "VWAP ${snapshot.currencySymbol}${fmt(lastPt.vwap)}",
                        style = MonoPriceSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "1σ ${String.format(Locale.US, "%.2f", sdPct)}%",
                        style = MonoPriceSmall,
                        color = Color(0xFF00897B)
                    )
                    if (!snapshot.isPercentageFallback) {
                        Text(
                            text = "RVOL ${String.format(Locale.US, "%.2f", snapshot.currentRvol)}x",
                            style = MonoPriceSmall,
                            color = if (snapshot.currentRvol >= 1.5) colors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "Slope ${String.format(Locale.US, "%+.2f", snapshot.vwapSlopeAtrNormalized)}",
                        style = MonoPriceSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 3. Latest signal + One-Tap Paper Trade Prefill button
            snapshot.latestSignal?.takeIf { config.showSignals }?.let { sig ->
                val sigCol = if (sig.kind.isLong) colors.bullish else colors.bearish
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${sig.kind.chartTag} @ ${fmt(sig.price)} · SL ${fmt(sig.stopLoss)} · T1 ${fmt(sig.target1)} · R:R ${String.format(Locale.US, "%.2f", sig.rrToT1)}",
                        style = MonoPriceSmall,
                        color = sigCol,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                            .testTag("vwap_pro_latest_signal_text")
                    )
                    FilledTonalButton(
                        onClick = {
                            onTradeSignal(
                                sig.kind.isLong,
                                sig.price,
                                sig.stopLoss,
                                sig.target1,
                                sig.kind.chartTag
                            )
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = sigCol.copy(alpha = 0.18f),
                            contentColor = sigCol
                        ),
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .testTag("vwap_pro_trade_signal_btn")
                    ) {
                        Text(
                            text = if (sig.kind.isLong) "Buy" else "Sell",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 3b. Latest Confirmed Candlestick Pattern (Doji BO, Hammer/Shooting Star, Engulfing, Morning/Evening Star)
            confirmedCandleSignals.lastOrNull()?.takeIf { preferences.showConfirmedCandles }?.let { cs ->
                val csCol = if (cs.isLong) colors.bullish else colors.bearish
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${cs.kind.chartTag} ${cs.kind.label} @ ${fmt(cs.price)} · ${cs.confluenceTags.joinToString(" · ")} · ${cs.confidenceScore}/100",
                        style = MonoPriceSmall,
                        color = csCol,
                        maxLines = 1,
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                            .testTag("vwap_pro_latest_candle_signal")
                    )
                    FilledTonalButton(
                        onClick = {
                            onTradeSignal(
                                cs.isLong,
                                cs.price,
                                cs.stopLoss,
                                cs.target1,
                                cs.kind.chartTag
                            )
                        },
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = csCol.copy(alpha = 0.16f),
                            contentColor = csCol
                        ),
                        modifier = Modifier
                            .padding(start = 8.dp)
                            .testTag("vwap_pro_trade_candle_btn")
                    ) {
                        Text(
                            text = "Trade",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 4. Auto-shown Option-Chain OI/GEX Wall Confluence Card
            wallConfluence?.takeIf { it.verdict != VwapWallVerdict.NEUTRAL }?.let { wall ->
                val wallColor = when (wall.verdict) {
                    VwapWallVerdict.REVERSAL_WALL -> colors.amber
                    VwapWallVerdict.UNWINDING_SQUEEZE -> Color(0xFF00E5FF)
                    VwapWallVerdict.IV_PANIC_VETO -> colors.bearish
                    VwapWallVerdict.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = wallColor.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, wallColor.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vwap_pro_oi_wall_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = wall.verdict.label.uppercase(Locale.US),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = wallColor
                                )
                                Text(
                                    text = "${wall.score}/100",
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                wall.nearestWallStrike?.let { s ->
                                    Text(
                                        text = "@ ${fmt(s)}",
                                        style = MonoPriceSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = "${wall.reason} · Skew ${String.format(Locale.US, "%+.1f", wall.ivSkewDecimal * 100.0)}v",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        wall.executionPlan?.let { plan ->
                            FilledTonalButton(
                                onClick = { onTradeWallPlan(plan) },
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = wallColor.copy(alpha = 0.20f),
                                    contentColor = MaterialTheme.colorScheme.onSurface
                                ),
                                modifier = Modifier
                                    .padding(start = 6.dp)
                                    .testTag("vwap_pro_trade_wall_btn")
                            ) {
                                Text(
                                    text = plan.vehicleLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // 5. Primary band & anchor toggle chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = config.showBand1,
                    onClick = { onToggleBandLevel(1) },
                    label = { Text("±${String.format(Locale.US, "%.1f", config.mult1)} SD") },
                    modifier = Modifier.testTag("vwap_pro_band1_toggle")
                )
                FilterChip(
                    selected = config.showBand2,
                    onClick = { onToggleBandLevel(2) },
                    label = { Text("±${String.format(Locale.US, "%.1f", config.mult2)} SD") },
                    modifier = Modifier.testTag("vwap_pro_band2_toggle")
                )
                FilterChip(
                    selected = config.showBand3,
                    onClick = { onToggleBandLevel(3) },
                    label = { Text("±${String.format(Locale.US, "%.1f", config.mult3)} SD") },
                    modifier = Modifier.testTag("vwap_pro_band3_toggle")
                )
                FilterChip(
                    selected = config.showSignals,
                    onClick = onToggleSignals,
                    label = { Text("Signals") },
                    modifier = Modifier.testTag("vwap_pro_signals_toggle")
                )
                FilterChip(
                    selected = preferences.showConfirmedCandles,
                    onClick = onToggleConfirmedCandles,
                    label = { Text("Candles") },
                    modifier = Modifier.testTag("vwap_pro_candles_toggle")
                )
                FilterChip(
                    selected = config.showWeekly,
                    onClick = onToggleWeekly,
                    label = { Text("Weekly") },
                    modifier = Modifier.testTag("vwap_pro_weekly_toggle")
                )
                FilterChip(
                    selected = false,
                    onClick = onToggleSource,
                    label = { Text(config.priceSource.label) },
                    modifier = Modifier.testTag("vwap_pro_source_toggle")
                )
                if (segment == MarketSegment.MCX) {
                    FilterChip(
                        selected = config.showMcxUsAnchor,
                        onClick = onToggleMcxUsAnchor,
                        label = { Text("US 17:00") },
                        modifier = Modifier.testTag("vwap_pro_mcx_anchor_toggle")
                    )
                }
            }

            // 6. Pro v2 drawer toggles: Customize & Alerts | Backtest HUD | Scan Watchlist
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = showCustomize,
                    onClick = { showCustomize = !showCustomize },
                    leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Tune & Alerts") },
                    modifier = Modifier.testTag("vwap_pro_customize_toggle")
                )
                FilterChip(
                    selected = showBacktest,
                    onClick = { showBacktest = !showBacktest },
                    leadingIcon = { Icon(Icons.Rounded.Assessment, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = {
                        val suffix = if (backtestReport.hasTrades) {
                            " ${String.format(Locale.US, "%.0f%%", backtestReport.winRatePct)}"
                        } else ""
                        Text("Backtest$suffix")
                    },
                    modifier = Modifier.testTag("vwap_pro_backtest_toggle")
                )
                FilterChip(
                    selected = false,
                    onClick = onOpenScanner,
                    leadingIcon = { Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Scan Watchlist") },
                    modifier = Modifier.testTag("vwap_pro_scanner_btn")
                )
            }

            // 7. Collapsible Backtest Scorecard & Win-Rate HUD
            AnimatedVisibility(visible = showBacktest) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .testTag("vwap_pro_backtest_hud")
                ) {
                    HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
                    if (!backtestReport.hasTrades) {
                        Text(
                            text = "No completed VWAP signals on the loaded bars yet. Try switching timeframe or enabling more sessions.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val wrColor = if (backtestReport.winRatePct >= 50.0) colors.bullish else colors.bearish
                        val netRColor = if (backtestReport.netR >= 0.0) colors.bullish else colors.bearish
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            VwapStatPill("TRADES", "${backtestReport.totalTrades} (${backtestReport.wins}W/${backtestReport.losses}L)", MaterialTheme.colorScheme.onSurface)
                            VwapStatPill("WIN RATE", String.format(Locale.US, "%.1f%%", backtestReport.winRatePct), wrColor)
                            VwapStatPill("PF", String.format(Locale.US, "%.2f", backtestReport.profitFactor), if (backtestReport.profitFactor >= 1.2) colors.bullish else colors.amber)
                            VwapStatPill("NET R", String.format(Locale.US, "%+.2fR", backtestReport.netR), netRColor)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Pullbacks: ${backtestReport.pullbackStats.totalTrades} (${String.format(Locale.US, "%.0f%%", backtestReport.pullbackStats.winRatePct)}, ${String.format(Locale.US, "%+.1fR", backtestReport.pullbackStats.netR)})",
                                style = MonoPriceSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Rejections: ${backtestReport.rejectionStats.totalTrades} (${String.format(Locale.US, "%.0f%%", backtestReport.rejectionStats.winRatePct)}, ${String.format(Locale.US, "%+.1fR", backtestReport.rejectionStats.netR)})",
                                style = MonoPriceSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "Avg W ${String.format(Locale.US, "%+.2fR", backtestReport.avgWinR)} · Avg L ${String.format(Locale.US, "%.2fR", backtestReport.avgLossR)} · Max DD ${String.format(Locale.US, "%.2fR", backtestReport.maxDrawdownR)}",
                            style = MonoPriceSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (candleFamilyBacktest.isNotEmpty()) {
                        HorizontalDivider(color = colors.border.copy(alpha = 0.45f))
                        Text(
                            text = "Confirmed Candlesticks (VWAP/Zone + RVOL)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            candleFamilyBacktest.forEach { fam ->
                                val fCol = if (fam.netR >= 0.0) colors.bullish else colors.bearish
                                VwapStatPill(
                                    label = "${fam.label} (${fam.totalTrades})",
                                    value = "${String.format(Locale.US, "%.0f%%", fam.winRatePct)} ${String.format(Locale.US, "%+.1fR", fam.netR)}",
                                    valueColor = fCol
                                )
                            }
                        }
                    }
                }
            }

            // 8. Collapsible Customize Multipliers, Presets, Alert Switches & Alert Feed
            AnimatedVisibility(visible = showCustomize) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .testTag("vwap_pro_customize_panel")
                ) {
                    HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
                    Text(
                        text = "SD Multipliers (Saved)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    MultiplierSliderRow(
                        label = "Band 1",
                        value = preferences.mult1,
                        range = 0.5f..2.0f,
                        onValueChange = { onSetMultiplier(1, it) },
                        testTag = "vwap_pro_mult1_slider"
                    )
                    MultiplierSliderRow(
                        label = "Band 2",
                        value = preferences.mult2,
                        range = 1.2f..3.5f,
                        onValueChange = { onSetMultiplier(2, it) },
                        testTag = "vwap_pro_mult2_slider"
                    )
                    MultiplierSliderRow(
                        label = "Band 3",
                        value = preferences.mult3,
                        range = 2.0f..5.0f,
                        onValueChange = { onSetMultiplier(3, it) },
                        testTag = "vwap_pro_mult3_slider"
                    )

                    // Saved presets per asset class
                    Text(
                        text = "Asset-Class Presets",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = onSaveAssetPreset,
                            modifier = Modifier.testTag("vwap_pro_save_preset_btn")
                        ) {
                            Text("Save ${activeAssetGroup.label}", style = MaterialTheme.typography.labelSmall)
                        }
                        VwapAssetGroup.entries.forEach { group ->
                            FilterChip(
                                selected = group == activeAssetGroup,
                                onClick = { onApplyAssetPreset(group) },
                                label = { Text(group.label) },
                                modifier = Modifier.testTag("vwap_pro_preset_${group.key.lowercase()}")
                            )
                        }
                    }

                    // Per-condition alert toggles
                    Text(
                        text = "Alert Conditions",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = preferences.alertTouch2Sd,
                            onClick = { onToggleAlertCondition("TOUCH_2SD") },
                            label = { Text("±2 SD Touch") },
                            modifier = Modifier.testTag("vwap_alert_touch2_toggle")
                        )
                        FilterChip(
                            selected = preferences.alertBreakout1Sd,
                            onClick = { onToggleAlertCondition("BREAKOUT_1SD") },
                            label = { Text("±1 SD BO") },
                            modifier = Modifier.testTag("vwap_alert_bo1_toggle")
                        )
                        FilterChip(
                            selected = preferences.alertRejection2Sd,
                            onClick = { onToggleAlertCondition("REJECTION_2SD") },
                            label = { Text("±2 SD Rej") },
                            modifier = Modifier.testTag("vwap_alert_rej2_toggle")
                        )
                    }

                    // Alert delivery channels
                    Text(
                        text = "Alert Delivery",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = preferences.pushAlertsEnabled,
                            onClick = { onToggleAlertDelivery("PUSH") },
                            label = { Text("Push") },
                            modifier = Modifier.testTag("vwap_delivery_push_toggle")
                        )
                        FilterChip(
                            selected = preferences.inAppBannerEnabled,
                            onClick = { onToggleAlertDelivery("BANNER") },
                            label = { Text("Banner") },
                            modifier = Modifier.testTag("vwap_delivery_banner_toggle")
                        )
                        FilterChip(
                            selected = preferences.soundAlertsEnabled,
                            onClick = { onToggleAlertDelivery("SOUND") },
                            label = { Text("Sound") },
                            modifier = Modifier.testTag("vwap_delivery_sound_toggle")
                        )
                    }

                    // Live alert feed
                    if (alertFeed.isNotEmpty()) {
                        Text(
                            text = "Recent Alert Feed",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            alertFeed.take(5).forEach { ev ->
                                val col = if (ev.kind.isBullish) colors.bullish else colors.bearish
                                Text(
                                    text = "${ev.kind.shortLabel} @ ${fmt(ev.price)} — ${ev.message}",
                                    style = MonoPriceSmall,
                                    color = col,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VwapStatPill(
    label: String,
    value: String,
    valueColor: Color
) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoPriceSmall,
            fontWeight = FontWeight.Bold,
            color = valueColor
        )
    }
}

@Composable
private fun MultiplierSliderRow(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Double) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 2.dp)
        )
        Slider(
            value = value.toFloat().coerceIn(range.start, range.endInclusive),
            onValueChange = { raw ->
                val stepped = round(raw.toDouble() * 10.0) / 10.0
                onValueChange(stepped)
            },
            valueRange = range,
            modifier = Modifier
                .weight(1f)
                .testTag(testTag)
        )
        Text(
            text = String.format(Locale.US, "%.1fx", value),
            style = MonoPriceSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
