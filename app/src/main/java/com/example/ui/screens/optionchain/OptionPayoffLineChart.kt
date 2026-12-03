package com.example.ui.screens.optionchain

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.options.StrategyPayoffAnalysis
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * Renders the expiry payoff curve computed by [com.example.domain.options.OptionsPayoffCalculator]
 * as a native Jetpack Compose line chart with zero-P&L reference line, green profit / red loss
 * shading, spot marker, optional historical settlement marker, and breakeven pills.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PayoffLineChartCard(
    analysis: StrategyPayoffAnalysis,
    settlementSpot: BigDecimal? = null,
    title: String = "Payoff at Expiry",
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val surfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("payoff_line_chart_card"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Spot ₹${analysis.spotPrice.stripTrailingZeros().toPlainString()}",
                    style = MonoPriceSmall,
                    color = primaryColor,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Max Profit / Max Loss / Net Premium KPI row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                PayoffKpiColumn(
                    label = "MAX PROFIT",
                    value = if (analysis.isUnlimitedProfit) "Unlimited" else formatSignedInr(analysis.maxProfit),
                    color = tradingColors.bullish
                )
                PayoffKpiColumn(
                    label = "MAX LOSS",
                    value = if (analysis.isUnlimitedLoss) "Unlimited" else formatSignedInr(analysis.maxLoss),
                    color = tradingColors.bearish
                )
                PayoffKpiColumn(
                    label = "NET PREMIUM",
                    value = formatSignedInr(analysis.netPremium),
                    color = if (analysis.netPremium >= BigDecimal.ZERO) tradingColors.bullish else tradingColors.bearish
                )
            }

            if (analysis.points.size < 2) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Add at least one option or futures leg to plot the payoff curve at expiry.",
                        style = MaterialTheme.typography.bodySmall,
                        color = surfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                val points = analysis.points
                val minX = points.first().spotPrice.toDouble()
                val maxX = points.last().spotPrice.toDouble()
                val spanX = (maxX - minX).coerceAtLeast(1.0)

                val minYRaw = points.minOf { it.pnlAtExpiry.toDouble() }.coerceAtMost(0.0)
                val maxYRaw = points.maxOf { it.pnlAtExpiry.toDouble() }.coerceAtLeast(0.0)
                val padY = ((maxYRaw - minYRaw) * 0.12).coerceAtLeast(100.0)
                val minY = minYRaw - padY
                val maxY = maxYRaw + padY
                val spanY = (maxY - minY).coerceAtLeast(1.0)

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .testTag("payoff_line_chart_canvas")
                ) {
                    val leftPad = 12f
                    val rightPad = 12f
                    val topPad = 12f
                    val bottomPad = 14f
                    val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
                    val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)

                    fun mapX(spot: Double): Float =
                        leftPad + (((spot - minX) / spanX).toFloat().coerceIn(0f, 1f)) * plotW

                    fun mapY(pnl: Double): Float =
                        topPad + (1f - (((pnl - minY) / spanY).toFloat().coerceIn(0f, 1f))) * plotH

                    val zeroY = mapY(0.0)

                    // Subtle horizontal grid lines
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    listOf(0.25f, 0.5f, 0.75f).forEach { frac ->
                        val gy = topPad + plotH * frac
                        drawLine(
                            color = surfaceVariant.copy(alpha = 0.16f),
                            start = Offset(leftPad, gy),
                            end = Offset(leftPad + plotW, gy),
                            strokeWidth = 1f
                        )
                    }

                    // Zero P&L reference line
                    drawLine(
                        color = surfaceVariant.copy(alpha = 0.65f),
                        start = Offset(leftPad, zeroY),
                        end = Offset(leftPad + plotW, zeroY),
                        strokeWidth = 1.6f,
                        pathEffect = dashEffect
                    )

                    // Shaded profit and loss polygons relative to zeroY
                    val profitPath = Path()
                    val lossPath = Path()
                    val mapped = points.map { pt ->
                        Offset(mapX(pt.spotPrice.toDouble()), mapY(pt.pnlAtExpiry.toDouble())) to pt.pnlAtExpiry.toDouble()
                    }

                    for (i in 0 until mapped.lastIndex) {
                        val (p1, y1Val) = mapped[i]
                        val (p2, y2Val) = mapped[i + 1]
                        if (y1Val >= 0.0 && y2Val >= 0.0) {
                            profitPath.moveTo(p1.x, zeroY)
                            profitPath.lineTo(p1.x, p1.y)
                            profitPath.lineTo(p2.x, p2.y)
                            profitPath.lineTo(p2.x, zeroY)
                            profitPath.close()
                        } else if (y1Val <= 0.0 && y2Val <= 0.0) {
                            lossPath.moveTo(p1.x, zeroY)
                            lossPath.lineTo(p1.x, p1.y)
                            lossPath.lineTo(p2.x, p2.y)
                            lossPath.lineTo(p2.x, zeroY)
                            lossPath.close()
                        } else {
                            val t = (0.0 - y1Val) / (y2Val - y1Val)
                            val crossX = p1.x + (p2.x - p1.x) * t.toFloat()
                            if (y1Val > 0.0) {
                                profitPath.moveTo(p1.x, zeroY)
                                profitPath.lineTo(p1.x, p1.y)
                                profitPath.lineTo(crossX, zeroY)
                                profitPath.close()

                                lossPath.moveTo(crossX, zeroY)
                                lossPath.lineTo(p2.x, p2.y)
                                lossPath.lineTo(p2.x, zeroY)
                                lossPath.close()
                            } else {
                                lossPath.moveTo(p1.x, zeroY)
                                lossPath.lineTo(p1.x, p1.y)
                                lossPath.lineTo(crossX, zeroY)
                                lossPath.close()

                                profitPath.moveTo(crossX, zeroY)
                                profitPath.lineTo(p2.x, p2.y)
                                profitPath.lineTo(p2.x, zeroY)
                                profitPath.close()
                            }
                        }
                    }

                    drawPath(profitPath, color = tradingColors.bullish.copy(alpha = 0.16f))
                    drawPath(lossPath, color = tradingColors.bearish.copy(alpha = 0.16f))

                    // Piecewise colored line curve (green above zero, red below zero)
                    for (i in 0 until mapped.lastIndex) {
                        val (p1, y1Val) = mapped[i]
                        val (p2, y2Val) = mapped[i + 1]
                        if ((y1Val >= 0.0 && y2Val >= 0.0) || (y1Val <= 0.0 && y2Val <= 0.0)) {
                            val segColor = if (y1Val + y2Val >= 0.0) tradingColors.bullish else tradingColors.bearish
                            drawLine(
                                color = segColor,
                                start = p1,
                                end = p2,
                                strokeWidth = 3.2f,
                                cap = StrokeCap.Round
                            )
                        } else {
                            val t = (0.0 - y1Val) / (y2Val - y1Val)
                            val cross = Offset(p1.x + (p2.x - p1.x) * t.toFloat(), zeroY)
                            drawLine(
                                color = if (y1Val >= 0.0) tradingColors.bullish else tradingColors.bearish,
                                start = p1,
                                end = cross,
                                strokeWidth = 3.2f,
                                cap = StrokeCap.Round
                            )
                            drawLine(
                                color = if (y2Val >= 0.0) tradingColors.bullish else tradingColors.bearish,
                                start = cross,
                                end = p2,
                                strokeWidth = 3.2f,
                                cap = StrokeCap.Round
                            )
                        }
                    }

                    // Current Spot vertical marker
                    val spotX = mapX(analysis.spotPrice.toDouble())
                    drawLine(
                        color = primaryColor.copy(alpha = 0.85f),
                        start = Offset(spotX, topPad),
                        end = Offset(spotX, topPad + plotH),
                        strokeWidth = 2f,
                        pathEffect = dashEffect
                    )

                    // Optional Historical Settlement vertical marker (Phase 5.4)
                    if (settlementSpot != null) {
                        val settleX = mapX(settlementSpot.toDouble())
                        drawLine(
                            color = tradingColors.amber,
                            start = Offset(settleX, topPad),
                            end = Offset(settleX, topPad + plotH),
                            strokeWidth = 2.6f
                        )
                        val closest = points.minByOrNull { it.spotPrice.subtract(settlementSpot).abs() }
                        if (closest != null) {
                            drawCircle(
                                color = tradingColors.amber,
                                radius = 6.5f,
                                center = Offset(settleX, mapY(closest.pnlAtExpiry.toDouble()))
                            )
                        }
                    }

                    // Breakeven dots along zero line
                    analysis.breakevens.forEach { be ->
                        val bx = mapX(be.toDouble())
                        drawCircle(
                            color = tradingColors.violet,
                            radius = 5f,
                            center = Offset(bx, zeroY)
                        )
                    }
                }

                // X-axis range footer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "₹${points.first().spotPrice.setScale(0, RoundingMode.HALF_UP).toPlainString()}",
                        style = MonoPriceSmall,
                        fontSize = 10.sp,
                        color = surfaceVariant
                    )
                    Text(
                        text = if (settlementSpot != null) {
                            "Entry ₹${analysis.spotPrice.setScale(0, RoundingMode.HALF_UP).toPlainString()} • Settle ₹${settlementSpot.setScale(0, RoundingMode.HALF_UP).toPlainString()}"
                        } else {
                            "Spot ₹${analysis.spotPrice.setScale(0, RoundingMode.HALF_UP).toPlainString()}"
                        },
                        style = MonoPriceSmall,
                        fontSize = 10.sp,
                        color = primaryColor
                    )
                    Text(
                        text = "₹${points.last().spotPrice.setScale(0, RoundingMode.HALF_UP).toPlainString()}",
                        style = MonoPriceSmall,
                        fontSize = 10.sp,
                        color = surfaceVariant
                    )
                }

                // Breakeven pills
                if (analysis.breakevens.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Breakeven:",
                            style = MaterialTheme.typography.labelSmall,
                            color = surfaceVariant,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        analysis.breakevens.forEach { be ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = tradingColors.violetContainer
                            ) {
                                Text(
                                    text = "₹${be.setScale(1, RoundingMode.HALF_UP).toPlainString()}",
                                    style = MonoPriceSmall,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = tradingColors.violet,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable Compose line chart card for intraday options analytics series such as
 * ATM Straddle combined premium over time and Intraday Put-Call Ratio (PCR) over time.
 */
@Composable
fun IntradaySeriesLineChartCard(
    title: String,
    subtitle: String,
    badgeLabel: String,
    badgeColor: Color,
    points: List<Pair<String, Double>>,
    lineColor: Color,
    valueFormatter: (Double) -> String,
    referenceLineValue: Double? = null,
    testTagName: String = "intraday_series_chart",
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val surfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTagName),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = surfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            if (points.size < 2) {
                Text(
                    text = "Collecting intraday samples...",
                    style = MaterialTheme.typography.bodySmall,
                    color = surfaceVariant,
                    modifier = Modifier.padding(vertical = 18.dp)
                )
            } else {
                val values = points.map { it.second }
                val rawMin = values.minOrNull() ?: 0.0
                val rawMax = values.maxOrNull() ?: 1.0
                val refAdjustedMin = referenceLineValue?.let { minOf(rawMin, it) } ?: rawMin
                val refAdjustedMax = referenceLineValue?.let { maxOf(rawMax, it) } ?: rawMax
                val pad = ((refAdjustedMax - refAdjustedMin) * 0.14).coerceAtLeast(0.05)
                val minV = refAdjustedMin - pad
                val maxV = refAdjustedMax + pad
                val spanV = (maxV - minV).coerceAtLeast(0.001)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Latest: ${valueFormatter(values.last())}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = lineColor
                    )
                    Text(
                        text = "High ${valueFormatter(rawMax)} • Low ${valueFormatter(rawMin)}",
                        style = MonoPriceSmall,
                        fontSize = 10.sp,
                        color = surfaceVariant
                    )
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(155.dp)
                ) {
                    val leftPad = 10f
                    val rightPad = 10f
                    val topPad = 10f
                    val bottomPad = 10f
                    val plotW = (size.width - leftPad - rightPad).coerceAtLeast(1f)
                    val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)

                    fun mapX(index: Int): Float =
                        leftPad + (index.toFloat() / (points.lastIndex.coerceAtLeast(1))) * plotW

                    fun mapY(v: Double): Float =
                        topPad + (1f - (((v - minV) / spanV).toFloat().coerceIn(0f, 1f))) * plotH

                    // Subtle grid lines
                    listOf(0.25f, 0.5f, 0.75f).forEach { frac ->
                        val gy = topPad + plotH * frac
                        drawLine(
                            color = surfaceVariant.copy(alpha = 0.15f),
                            start = Offset(leftPad, gy),
                            end = Offset(leftPad + plotW, gy),
                            strokeWidth = 1f
                        )
                    }

                    if (referenceLineValue != null) {
                        val ry = mapY(referenceLineValue)
                        drawLine(
                            color = surfaceVariant.copy(alpha = 0.55f),
                            start = Offset(leftPad, ry),
                            end = Offset(leftPad + plotW, ry),
                            strokeWidth = 1.4f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                        )
                    }

                    val linePath = Path()
                    val fillPath = Path()
                    points.forEachIndexed { idx, (_, value) ->
                        val x = mapX(idx)
                        val y = mapY(value)
                        if (idx == 0) {
                            linePath.moveTo(x, y)
                            fillPath.moveTo(x, topPad + plotH)
                            fillPath.lineTo(x, y)
                        } else {
                            linePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }
                    fillPath.lineTo(mapX(points.lastIndex), topPad + plotH)
                    fillPath.close()

                    drawPath(fillPath, color = lineColor.copy(alpha = 0.14f))
                    drawPath(
                        path = linePath,
                        color = lineColor,
                        style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    val lastOffset = Offset(mapX(points.lastIndex), mapY(values.last()))
                    drawCircle(color = lineColor, radius = 5f, center = lastOffset)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = points.first().first,
                        style = MonoPriceSmall,
                        fontSize = 10.sp,
                        color = surfaceVariant
                    )
                    Text(
                        text = points[points.size / 2].first,
                        style = MonoPriceSmall,
                        fontSize = 10.sp,
                        color = surfaceVariant
                    )
                    Text(
                        text = points.last().first,
                        style = MonoPriceSmall,
                        fontSize = 10.sp,
                        color = surfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun PayoffKpiColumn(
    label: String,
    value: String,
    color: Color
) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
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

internal fun formatSignedInr(value: BigDecimal?): String {
    if (value == null) return "—"
    val sign = if (value > BigDecimal.ZERO) "+" else if (value < BigDecimal.ZERO) "-" else ""
    val absVal = value.abs().setScale(0, RoundingMode.HALF_UP)
    return "${sign}₹${String.format(Locale.US, "%,d", absVal.toLong())}"
}
