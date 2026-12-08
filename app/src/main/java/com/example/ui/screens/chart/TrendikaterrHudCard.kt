package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.EngineeredLiquidityOverlay
import com.example.domain.chart.EngineeredPoolStatus
import com.example.domain.chart.FibonacciLevels
import com.example.domain.chart.SpotAlignmentStatus
import com.example.domain.chart.TrendEmaState
import com.example.domain.chart.TrendikaterrBacktestHud
import com.example.domain.signal.SignalDirection
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs

private fun fmtHudPrice(v: Double?): String = v?.let {
    when {
        abs(it) >= 1000.0 -> String.format(Locale.US, "%,.2f", it)
        abs(it) >= 1.0 -> String.format(Locale.US, "%.2f", it)
        else -> String.format(Locale.US, "%.4f", it)
    }
} ?: "--"

private fun fmtInrSigned(v: Double): String {
    val sign = if (v >= 0.0) "+" else "-"
    return "${sign}₹${String.format(Locale.US, "%,.0f", abs(v))}"
}

/**
 * Compact, collapsible on-chart Live Status & Backtest Performance HUD for
 * Trader Vipul's Trendikaterr (3-Color 11 EMA) + Trend Trading Calculator (TTC).
 */
@Composable
fun TrendikaterrTtcHudCard(
    hud: TrendikaterrBacktestHud,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    var expanded by remember { mutableStateOf(true) }

    val emaColor = when (hud.currentEmaState) {
        TrendEmaState.BULLISH_BLUE -> Color(0xFF2962FF)
        TrendEmaState.RECOVERY_GREEN -> Color(0xFF00C853)
        TrendEmaState.BEARISH_RED -> colors.bearish
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val spotColor = when (hud.spotStatus) {
        SpotAlignmentStatus.ALIGNED -> colors.bullish
        SpotAlignmentStatus.BLOCKED -> colors.bearish
        SpotAlignmentStatus.UNAVAILABLE -> colors.amber
        SpotAlignmentStatus.NOT_APPLICABLE -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, emaColor.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("trendikaterr_ttc_hud_card")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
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
                        Text(
                            text = "TRENDIKATERR 11 EMA + TTC",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = emaColor.copy(alpha = 0.18f),
                            border = BorderStroke(1.dp, emaColor.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = hud.currentEmaState?.label ?: "WARMING UP",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = emaColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "Role: ${hud.chartRole.label} • EMA11 ${fmtHudPrice(hud.currentEma11)} • ADX ${hud.currentAdx?.let { String.format(Locale.US, "%.1f", it) } ?: "--"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("trendikaterr_hud_expand_toggle")
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse Trendikaterr HUD" else "Expand Trendikaterr HUD"
                    )
                }
            }

            if (expanded) {
                HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HudMetricChip(
                        label = hud.resolvedSpotSymbol?.let { "Spot ($it)" } ?: "Mode",
                        value = hud.spotStatus.label,
                        valueColor = spotColor,
                        modifier = Modifier.weight(1f)
                    )
                    HudMetricChip(
                        label = "Vol Spike",
                        value = if (hud.volSpikeActive) "YES (≥1.5x)" else "NO",
                        valueColor = if (hud.volSpikeActive) colors.bullish else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    HudMetricChip(
                        label = "Next Lot Size",
                        value = "${hud.suggestedLots}L (${hud.suggestedQty})",
                        valueColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (hud.activeDirection != null && hud.activeEntry != null) {
                    val isLong = hud.activeDirection == SignalDirection.LONG
                    val dirCol = if (isLong) colors.bullish else colors.bearish
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = dirCol.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, dirCol.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "ACTIVE ${if (isLong) "LONG" else "SHORT"} @ ${fmtHudPrice(hud.activeEntry)}",
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold,
                                color = dirCol
                            )
                            Text(
                                text = "${if (hud.trailActive) "11EMA Trail" else "SL"} ${fmtHudPrice(hud.activeSl)} • TP ${fmtHudPrice(hud.activeTp)}",
                                style = MonoPriceSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                } else if (hud.activeBreakoutLevel != null) {
                    HudKeyValueRow(
                        label = if (hud.chartRole.name.startsWith("SPOT")) "TTC Pivot Trigger" else "ORB + 10-Bar Breakout",
                        value = fmtHudPrice(hud.activeBreakoutLevel),
                        valueColor = colors.amber
                    )
                }

                HorizontalDivider(color = colors.border.copy(alpha = 0.5f))
                Text(
                    text = "BACKTEST PERFORMANCE (LOADED BARS • NET ₹100/TRADE)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HudMetricChip(
                        label = "Trades",
                        value = "${hud.totalTrades} (${hud.wins}W/${hud.losses}L)",
                        valueColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    HudMetricChip(
                        label = "Win Rate",
                        value = String.format(Locale.US, "%.1f%%", hud.winRatePercent),
                        valueColor = if (hud.winRatePercent >= 50.0) colors.bullish else colors.amber,
                        modifier = Modifier.weight(1f)
                    )
                    HudMetricChip(
                        label = "Net Pts",
                        value = String.format(Locale.US, "%+.1f", hud.netPoints),
                        valueColor = if (hud.netPoints >= 0.0) colors.bullish else colors.bearish,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HudMetricChip(
                        label = "Net P&L",
                        value = fmtInrSigned(hud.netPnlInr),
                        valueColor = if (hud.netPnlInr >= 0.0) colors.bullish else colors.bearish,
                        modifier = Modifier.weight(1f)
                    )
                    HudMetricChip(
                        label = "Max Drawdown",
                        value = "₹${String.format(Locale.US, "%,.0f", hud.maxDrawdownInr)}",
                        valueColor = colors.bearish,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
fun CamarillaLevelsSummaryCard(
    levels: CamarillaLevels,
    lastClose: Double,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val biasLabel = when {
        lastClose >= levels.h4 -> "Bullish Breakout (> H4)"
        lastClose <= levels.l4 -> "Bearish Breakdown (< L4)"
        lastClose >= levels.h3 -> "H3–H4 Resistance Zone"
        lastClose <= levels.l3 -> "L3–L4 Support Zone"
        else -> "Inside H3–L3 Mean-Reversion Range"
    }
    val biasColor = when {
        lastClose >= levels.h4 -> colors.bullish
        lastClose <= levels.l4 -> colors.bearish
        else -> colors.amber
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("camarilla_levels_summary_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "CAMARILLA LEVELS${if (levels.isPriorSession) " • PRIOR DAY" else " • SESSION"}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            HudKeyValueRow("Zone Bias", biasLabel, biasColor)
            HudKeyValueRow("H4 / H3 (Breakout / Short Rev)", "${fmtHudPrice(levels.h4)} / ${fmtHudPrice(levels.h3)}", colors.bearish)
            HudKeyValueRow("H2 / H1 / PP", "${fmtHudPrice(levels.h2)} / ${fmtHudPrice(levels.h1)} / ${fmtHudPrice(levels.pp)}", MaterialTheme.colorScheme.onSurface)
            HudKeyValueRow("L1 / L2", "${fmtHudPrice(levels.l1)} / ${fmtHudPrice(levels.l2)}", MaterialTheme.colorScheme.onSurface)
            HudKeyValueRow("L3 / L4 (Long Rev / Breakdown)", "${fmtHudPrice(levels.l3)} / ${fmtHudPrice(levels.l4)}", colors.bullish)
        }
    }
}

@Composable
fun FibonacciLevelsSummaryCard(
    levels: FibonacciLevels,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("fibonacci_levels_summary_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "FIBONACCI PIVOTS & SWING RETRACEMENTS",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            HudKeyValueRow("Fib R3 / R2 / R1", "${fmtHudPrice(levels.r3)} / ${fmtHudPrice(levels.r2)} / ${fmtHudPrice(levels.r1)}", colors.bearish)
            HudKeyValueRow("Daily Fib Pivot (P)", fmtHudPrice(levels.pivot), MaterialTheme.colorScheme.primary)
            HudKeyValueRow("Fib S1 / S2 / S3", "${fmtHudPrice(levels.s1)} / ${fmtHudPrice(levels.s2)} / ${fmtHudPrice(levels.s3)}", colors.bullish)
            val golden = levels.retracements.filter { it.ratio == 0.382 || it.ratio == 0.5 || it.ratio == 0.618 }
            if (golden.isNotEmpty()) {
                HudKeyValueRow(
                    "Golden Zone (38.2 / 50 / 61.8%)",
                    golden.joinToString(" / ") { fmtHudPrice(it.price) },
                    colors.amber
                )
            }
        }
    }
}

@Composable
fun EngineeredLiquiditySummaryCard(
    overlay: EngineeredLiquidityOverlay,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("engineered_liquidity_summary_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "ICT ENGINEERED LIQUIDITY • STOP POOLS & SWEEPS",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = overlay.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            overlay.clusters.take(4).forEach { cl ->
                val col = when {
                    cl.status == EngineeredPoolStatus.SWEPT -> colors.amber
                    cl.isBuySide -> colors.bearish
                    else -> colors.bullish
                }
                HudKeyValueRow(
                    label = "${cl.kind.shortLabel} (${cl.touchIndices.size} touches)",
                    value = "${fmtHudPrice(cl.price)} • ${cl.status.label}",
                    valueColor = col
                )
            }
            overlay.sweeps.lastOrNull()?.let { sw ->
                val col = if (sw.direction == SignalDirection.LONG) colors.bullish else colors.bearish
                HudKeyValueRow(
                    label = "Latest Sweep",
                    value = "${sw.sourceLabel} @ ${fmtHudPrice(sw.sweptPrice)}",
                    valueColor = col
                )
            }
        }
    }
}

@Composable
private fun HudMetricChip(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                style = MonoPriceSmall,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun HudKeyValueRow(label: String, value: String, valueColor: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoPriceSmall,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}
