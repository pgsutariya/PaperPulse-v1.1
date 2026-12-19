package com.example.ui.screens.positions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.engine.RiskMath
import com.example.domain.model.OrderSide
import com.example.domain.model.Position
import com.example.domain.model.TrailMode
import com.example.domain.options.PortfolioGreeksSummary
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun PortfolioGreeksSummaryCard(
    greeks: PortfolioGreeksSummary,
    modifier: Modifier = Modifier
) {
    if (!greeks.hasExposure) return
    val tradingColors = LocalTradingColors.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("portfolio_greeks_summary_card"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.violet.copy(alpha = 0.45f))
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
                        tint = tradingColors.violet,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = "LIVE PORTFOLIO GREEKS",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = tradingColors.violet
                    )
                }
                Text(
                    text = "${greeks.optionLegCount} Opt • ${greeks.futuresLegCount} Fut",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                GreekMetricCell(
                    label = "Net Delta",
                    value = String.format(Locale.US, "%+.1f", greeks.netDelta),
                    positive = greeks.netDelta >= 0.0
                )
                GreekMetricCell(
                    label = "Theta / day",
                    value = String.format(Locale.US, "%+.0f", greeks.netThetaPerDay),
                    positive = greeks.netThetaPerDay >= 0.0
                )
                GreekMetricCell(
                    label = "Vega / 1% IV",
                    value = String.format(Locale.US, "%+.0f", greeks.netVega),
                    positive = greeks.netVega >= 0.0
                )
                GreekMetricCell(
                    label = "Gamma",
                    value = String.format(Locale.US, "%+.3f", greeks.netGamma),
                    positive = greeks.netGamma >= 0.0
                )
            }
        }
    }
}

@Composable
private fun GreekMetricCell(
    label: String,
    value: String,
    positive: Boolean
) {
    val tradingColors = LocalTradingColors.current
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
            color = if (positive) tradingColors.bullish else tradingColors.bearish
        )
    }
}

@Composable
fun PositionInlineRiskControls(
    position: Position,
    liveLtp: BigDecimal,
    onQuickTslUpdate: (enabled: Boolean, slPrice: BigDecimal?, trailPct: BigDecimal) -> Unit,
    onPartialExit: (closeQuantity: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val stepUnit = position.lotSize.coerceAtLeast(1)
    val totalUnits = (position.quantity / stepUnit).coerceAtLeast(1)

    var exitPct by remember(position.id, position.quantity) { mutableIntStateOf(50) }
    val selectedCloseUnits = ((totalUnits * exitPct) / 100.0).roundToInt().coerceIn(1, totalUnits)
    val selectedCloseQty = (selectedCloseUnits * stepUnit).coerceIn(1, position.quantity)

    val currentStepPct = position.tslTrailValue
        .takeIf { it > BigDecimal.ZERO && position.tslTrailMode == TrailMode.PERCENT }
        ?: BigDecimal("0.8")

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("inline_risk_controls_${position.symbol}"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.8.dp, tradingColors.border)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Inline Trailing SL Toggle & Quick Step
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Inline Trailing SL (${currentStepPct.stripTrailingZeros().toPlainString()}%)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = position.activeSlPrice?.let {
                            "Active SL ${RiskMath.formatPrice(it, position.segment)}"
                        } ?: "Auto-places SL below/above live price when armed",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = position.isTslEnabled,
                    onCheckedChange = { enabled ->
                        val fallbackSl = position.activeSlPrice ?: run {
                            val pctFactor = currentStepPct.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP)
                            if (position.side == OrderSide.BUY) {
                                liveLtp.multiply(BigDecimal.ONE.subtract(pctFactor))
                            } else {
                                liveLtp.multiply(BigDecimal.ONE.add(pctFactor))
                            }.setScale(2, RoundingMode.HALF_UP)
                        }
                        onQuickTslUpdate(enabled, fallbackSl, currentStepPct)
                    },
                    modifier = Modifier.testTag("inline_tsl_switch_${position.symbol}")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("0.5", "0.8", "1.5").forEach { pctStr ->
                    val pct = BigDecimal(pctStr)
                    val selected = position.isTslEnabled &&
                        position.tslTrailMode == TrailMode.PERCENT &&
                        position.tslTrailValue.compareTo(pct) == 0
                    FilterChip(
                        selected = selected,
                        onClick = {
                            val pctFactor = pct.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP)
                            val anchoredSl = if (position.side == OrderSide.BUY) {
                                liveLtp.multiply(BigDecimal.ONE.subtract(pctFactor))
                            } else {
                                liveLtp.multiply(BigDecimal.ONE.add(pctFactor))
                            }.setScale(2, RoundingMode.HALF_UP)
                            val bestSl = position.activeSlPrice?.let { existing ->
                                if (position.side == OrderSide.BUY) existing.max(anchoredSl) else existing.min(anchoredSl)
                            } ?: anchoredSl
                            onQuickTslUpdate(true, bestSl, pct)
                        },
                        label = { Text("$pctStr%") },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (position.quantity > stepUnit || totalUnits > 1) {
                HorizontalDivider(color = tradingColors.border.copy(alpha = 0.7f))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Partial Exit ($exitPct%)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${RiskMath.formatQtyWithLots(selectedCloseQty, stepUnit)} / ${position.quantity}",
                            style = MonoPriceSmall,
                            color = tradingColors.amber
                        )
                    }
                    Slider(
                        value = exitPct.toFloat(),
                        onValueChange = { v -> exitPct = ((v / 10f).roundToInt() * 10).coerceIn(10, 100) },
                        valueRange = 10f..100f,
                        steps = 8,
                        modifier = Modifier.testTag("inline_partial_exit_slider_${position.symbol}")
                    )
                    OutlinedButton(
                        onClick = { onPartialExit(selectedCloseQty) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("inline_partial_exit_button_${position.symbol}"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = tradingColors.amber),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (selectedCloseQty >= position.quantity) {
                                "Exit 100% ($selectedCloseQty)"
                            } else {
                                "Book Partial $exitPct% ($selectedCloseQty Qty)"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
