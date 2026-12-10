package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.OrderSide
import com.example.domain.strategy.ConfluenceStepResult
import com.example.domain.strategy.GrowthvistaConfluenceSnapshot
import com.example.domain.strategy.GrowthvistaSignal
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale

/**
 * Dedicated **Signal Confluence** side-panel for the Analytical Chart View.
 *
 * Displays whether current 5-minute VWAP + 9/20 EMA, RSI (14), MACD (12, 26, 9), and Volume/PCR
 * trends align with Growthvista's 4-step entry rules, plus one-tap Order Ticket prefill and
 * Near-the-Money Option Chain trigger (when eligible).
 *
 * Rendered side-by-side on medium/expanded layouts and cleanly docked outside any WebView surface
 * on compact portrait layouts (strictly zero overlays over chart WebViews).
 */
@Composable
fun SignalConfluenceSidePanel(
    confluence: GrowthvistaConfluenceSnapshot,
    signal: GrowthvistaSignal?,
    optionChainUnderlying: String?,
    onOpenOrderTicket: () -> Unit,
    onOpenOptionChainModal: () -> Unit,
    onApplyGrowthvistaPreset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val isBuy = confluence.dominantSide == OrderSide.BUY
    val accentColor = when {
        confluence.isEntryQualified && isBuy -> tradingColors.bullish
        confluence.isEntryQualified && !isBuy -> tradingColors.bearish
        else -> tradingColors.amber
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        modifier = modifier.testTag("signal_confluence_side_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header Banner with Verdict & Score Badge
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.16f),
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = if (isBuy) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "SIGNAL CONFLUENCE",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = confluence.verdictLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = accentColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("confluence_verdict_label")
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = accentColor.copy(alpha = 0.2f),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "${confluence.alignedCount}/${confluence.totalSteps}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = accentColor,
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("confluence_score_badge")
                        )
                    }
                }
            }

            // Live 5m Indicator Telemetry Strip (RSI, MACD, Volume)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ConfluenceMetricChip(
                    label = "RSI (14)",
                    value = String.format(Locale.US, "%.1f", confluence.rsi14),
                    sub = confluence.rsiTrendLabel,
                    aligned = confluence.steps.getOrNull(1)?.aligned == true,
                    modifier = Modifier.weight(1f)
                )
                ConfluenceMetricChip(
                    label = "MACD Hist",
                    value = String.format(Locale.US, "%+.2f", confluence.macdHistogram),
                    sub = if (confluence.macdLine >= confluence.macdSignal) "Above Sig" else "Below Sig",
                    aligned = confluence.steps.getOrNull(2)?.aligned == true,
                    modifier = Modifier.weight(1f)
                )
                ConfluenceMetricChip(
                    label = "Vol Trend",
                    value = String.format(Locale.US, "%.1fx", confluence.volumeRatio),
                    sub = if (confluence.volumeRatio >= 1.15) "Expanding" else "Muted",
                    aligned = confluence.steps.getOrNull(3)?.aligned == true,
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            // Growthvista 4-Step Entry Rules Checklist
            Text(
                text = "GROWTHVISTA 4-STEP ENTRY RULES (5m)",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                confluence.steps.forEach { step ->
                    ConfluenceStepRow(step = step)
                }
            }

            // Optional Structural Risk Plan Preview from GrowthvistaStrategyEngine
            if (signal != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        LevelColumn("Entry", signal.entryPrice.toPlainString(), MaterialTheme.colorScheme.onSurface)
                        LevelColumn("SL", signal.stopLoss.toPlainString(), tradingColors.bearish)
                        LevelColumn("T1 (50%)", signal.target1.toPlainString(), tradingColors.bullish)
                        LevelColumn("T2", signal.target2.toPlainString(), tradingColors.bullish)
                    }
                }
            }

            // Action Buttons (Order Ticket & Option Chain Modal)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onOpenOrderTicket,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isBuy) tradingColors.bullish else tradingColors.bearish
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("confluence_open_order_ticket_button")
                ) {
                    Text(
                        text = if (isBuy) "Buy Ticket" else "Sell Ticket",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                if (optionChainUnderlying != null) {
                    OutlinedButton(
                        onClick = onOpenOptionChainModal,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("confluence_option_chain_modal_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GridOn,
                            contentDescription = "Open $optionChainUnderlying Option Chain",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Chain", style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    OutlinedButton(
                        onClick = onApplyGrowthvistaPreset,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("confluence_apply_preset_button")
                    ) {
                        Text("5m Preset", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfluenceMetricChip(
    label: String,
    value: String,
    sub: String,
    aligned: Boolean,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val tint = if (aligned) tradingColors.bullish else tradingColors.amber
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = tint.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.28f)),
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
                fontWeight = FontWeight.ExtraBold,
                color = tint,
                maxLines = 1
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ConfluenceStepRow(step: ConfluenceStepResult) {
    val tradingColors = LocalTradingColors.current
    val statusColor = if (step.aligned) tradingColors.bullish else tradingColors.bearish

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
        border = BorderStroke(
            width = 1.dp,
            color = if (step.aligned) tradingColors.bullish.copy(alpha = 0.30f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("confluence_step_${step.stepNumber}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (step.aligned) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel,
                contentDescription = if (step.aligned) "Rule aligned" else "Rule not aligned",
                tint = statusColor,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${step.stepNumber}. ${step.title}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (step.aligned) "PASS" else "WAIT",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = statusColor
                    )
                }
                Text(
                    text = step.metricSummary,
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = step.statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun LevelColumn(
    label: String,
    value: String,
    color: Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoPriceSmall,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}
