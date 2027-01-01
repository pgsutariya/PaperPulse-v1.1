package com.example.ui.screens.chart

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.analysis.ChartAnalysis
import com.example.domain.zonex.ZonexChartSetup
import com.example.domain.zonex.ZonexMultiAssetEngine
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale

/**
 * Interactive floating pill strip overlaid inside the live chart panel mirroring AI Patterns,
 * letting users tap any detected Zonex setup across Native Canvas and TradingView modes.
 */
@Composable
fun ZonexFloatingStrip(
    setups: List<ZonexChartSetup>,
    selectedSetupId: String?,
    onSelectSetup: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (setups.isEmpty()) return
    val colors = LocalTradingColors.current

    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .testTag("chart_zonex_chip_strip"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        setups.forEach { setup ->
            val isSelected = setup.id == selectedSetupId
            val accent = if (setup.isBullish) colors.bullish else colors.bearish
            val curr = setup.tradePlan.currencySymbol
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isSelected) accent.copy(alpha = 0.28f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = if (isSelected) accent else accent.copy(alpha = 0.55f)
                ),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelectSetup(setup.id) }
                    .testTag("chart_zonex_pill_${setup.scannerId}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (setup.isBullish) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "${setup.shortBadge} ${setup.confidenceScore}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "E ${ZonexMultiAssetEngine.formatPrice(setup.tradePlan.entryPrice, curr)}",
                        style = MonoPriceSmall,
                        color = accent,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Interactive pop-up tooltip card anchored inside the live chart when a user taps a Zonex setup
 * pill or range box on the chart canvas. Mirrors [ChartPatternBreakoutTooltip].
 */
@Composable
fun ZonexSetupTooltip(
    setup: ZonexChartSetup?,
    onTradeSetup: (ZonexChartSetup) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = setup != null,
        enter = fadeIn() + scaleIn(initialScale = 0.95f),
        exit = fadeOut() + scaleOut(targetScale = 0.95f),
        modifier = modifier
    ) {
        if (setup != null) {
            val colors = LocalTradingColors.current
            val tp = setup.tradePlan
            val curr = tp.currencySymbol
            val dirColor = if (setup.isBullish) colors.bullish else colors.bearish
            val dirBg = if (setup.isBullish) colors.bullishContainer else colors.bearishContainer

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.2.dp, dirColor.copy(alpha = 0.7f)),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .widthIn(max = 380.dp)
                    .fillMaxWidth()
                    .testTag("chart_zonex_tooltip")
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Surface(shape = RoundedCornerShape(6.dp), color = dirBg) {
                                Text(
                                    text = if (setup.isBullish) "LONG" else "SHORT",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = dirColor,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = if (setup.scannerId > 0) "#${setup.scannerId} ${setup.scannerName}" else setup.scannerName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${tp.statusLabel} • ${setup.confidenceScore}% • Valid till ${tp.validTillIst}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.amber,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("chart_zonex_tooltip_close")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close Zonex tooltip",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        ZonexTooltipMetric("ENTRY", ZonexMultiAssetEngine.formatPrice(tp.entryPrice, curr), MaterialTheme.colorScheme.primary)
                        ZonexTooltipMetric("SL", ZonexMultiAssetEngine.formatPrice(tp.origSl, curr), colors.bearish)
                        ZonexTooltipMetric("T1", ZonexMultiAssetEngine.formatPrice(tp.t1, curr), dirColor)
                        ZonexTooltipMetric("T2", ZonexMultiAssetEngine.formatPrice(tp.t2, curr), dirColor)
                        ZonexTooltipMetric("T3", ZonexMultiAssetEngine.formatPrice(tp.t3, curr), dirColor)
                    }

                    Text(
                        text = buildString {
                            append(setup.matchReason)
                            append(" · R:R 1:${String.format(Locale.US, "%.1f", tp.rrRatio)}")
                            append(" · Armed ${tp.armedIst}")
                            tp.triggeredIst?.let { append(" · Trig $it") }
                            tp.closedIst?.let {
                                if (it == tp.triggeredIst) append(" · Closed same bar") else append(" · Closed $it")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Button(
                        onClick = { onTradeSetup(setup) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = dirColor,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("chart_zonex_trade_button")
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Trade Zonex Setup", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ZonexTooltipMetric(label: String, value: String, valueColor: Color) {
    Column {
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

/**
 * Analytical card beneath the live chart listing all active Zonex scanner setups with
 * one-tap chart highlight and order prefill (mirroring [AiChartPatternsPanel]).
 */
@Composable
fun ZonexChartSetupsPanel(
    analysis: ChartAnalysis,
    selectedSetupId: String?,
    onSelectSetup: (String) -> Unit,
    onTradeSetup: (ZonexChartSetup) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val setups = analysis.zonexOverlay.setups

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("chart_zonex_setups_panel")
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "ZONEX LIVE SETUPS (${setups.size})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = "Tap setup to plot & inspect",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (setups.isEmpty()) {
                Text(
                    text = "Scanning ${analysis.timeframe.label} candles across core Zonex scanners (NSE, BSE, Index, Options, Futures, MCX, Crypto, Forex & US).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                setups.forEach { setup ->
                    val isSelected = setup.id == selectedSetupId
                    val tp = setup.tradePlan
                    val curr = tp.currencySymbol
                    val accent = if (setup.isBullish) colors.bullish else colors.bearish
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) accent.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) accent else colors.border
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelectSetup(setup.id) }
                            .testTag("chart_zonex_row_${setup.scannerId}")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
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
                                        text = if (setup.scannerId > 0) "#${setup.scannerId} ${setup.scannerName}" else setup.scannerName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (setup.isBullish) colors.bullishContainer else colors.bearishContainer
                                    ) {
                                        Text(
                                            text = "${setup.confidenceScore}% • ${tp.statusLabel}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = accent,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = { onTradeSetup(setup) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Prefill", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("E ${ZonexMultiAssetEngine.formatPrice(tp.entryPrice, curr)}", style = MonoPriceSmall, color = colors.amber, fontWeight = FontWeight.SemiBold)
                                Text("SL ${ZonexMultiAssetEngine.formatPrice(tp.origSl, curr)}", style = MonoPriceSmall, color = colors.bearish)
                                Text("T1 ${ZonexMultiAssetEngine.formatPrice(tp.t1, curr)}", style = MonoPriceSmall, color = accent, fontWeight = FontWeight.SemiBold)
                                Text("T3 ${ZonexMultiAssetEngine.formatPrice(tp.t3, curr)}", style = MonoPriceSmall, color = accent, fontWeight = FontWeight.SemiBold)
                            }
                            Text(
                                text = "${setup.matchReason} • Valid till ${tp.validTillIst}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
