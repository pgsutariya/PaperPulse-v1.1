package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.engine.RiskMath
import com.example.domain.signal.AiUiState
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal

data class JournalEquityPoint(
    val index: Int,
    val dateLabel: String,
    val symbol: String,
    val tradeNetPnl: BigDecimal,
    val cumulativeNetPnl: BigDecimal
)

@Composable
fun JournalEquityCurveCard(
    indiaCurve: List<JournalEquityPoint>,
    cryptoCurve: List<JournalEquityPoint>,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    var showCrypto by remember(indiaCurve.size, cryptoCurve.size) {
        mutableStateOf(indiaCurve.isEmpty() && cryptoCurve.isNotEmpty())
    }
    val activeSeries = if (showCrypto) cryptoCurve else indiaCurve
    val latestCum = activeSeries.lastOrNull()?.cumulativeNetPnl ?: BigDecimal.ZERO
    val peakCum = activeSeries.maxOfOrNull { it.cumulativeNetPnl } ?: BigDecimal.ZERO
    val maxDrawdown = remember(activeSeries) {
        var peak = BigDecimal.ZERO
        var maxDd = BigDecimal.ZERO
        activeSeries.forEach { pt ->
            if (pt.cumulativeNetPnl > peak) peak = pt.cumulativeNetPnl
            val dd = peak.subtract(pt.cumulativeNetPnl)
            if (dd > maxDd) maxDd = dd
        }
        maxDd
    }
    val fmtValue: (BigDecimal, Boolean) -> String = { v, signed ->
        if (showCrypto) RiskMath.formatPortfolioUsd(v, signed = signed)
        else RiskMath.formatPortfolioInr(v, signed = signed)
    }
    val curveColor = if (latestCum >= BigDecimal.ZERO) tradingColors.bullish else tradingColors.bearish

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("journal_equity_curve_card"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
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
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ShowChart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "CUMULATIVE EQUITY CURVE",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (activeSeries.isEmpty()) "Close trades to plot P&L progression"
                            else "${activeSeries.size} closed trades • Net ${fmtValue(latestCum, true)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (latestCum >= BigDecimal.ZERO) tradingColors.bullish else tradingColors.bearish
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = !showCrypto,
                        onClick = { showCrypto = false },
                        label = { Text("India ₹", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("equity_curve_india_chip")
                    )
                    FilterChip(
                        selected = showCrypto,
                        onClick = { showCrypto = true },
                        label = { Text("Crypto $", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("equity_curve_crypto_chip")
                    )
                }
            }

            if (activeSeries.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("CURRENT NET", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fmtValue(latestCum, true), style = MonoPriceMedium, color = curveColor, fontWeight = FontWeight.Bold)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("EQUITY PEAK", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(fmtValue(peakCum, true), style = MonoPriceSmall, color = tradingColors.bullish, fontWeight = FontWeight.SemiBold)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("MAX DRAWDOWN", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = if (maxDrawdown > BigDecimal.ZERO) "-${fmtValue(maxDrawdown, false)}" else fmtValue(BigDecimal.ZERO, false),
                            style = MonoPriceSmall,
                            color = tradingColors.bearish,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(128.dp)
                        .testTag("journal_equity_curve_canvas")
                ) {
                    val w = size.width
                    val h = size.height
                    if (w <= 8f || h <= 8f) return@Canvas

                    val padX = 8.dp.toPx()
                    val padY = 8.dp.toPx()
                    val plotW = (w - padX * 2f).coerceAtLeast(1f)
                    val plotH = (h - padY * 2f).coerceAtLeast(1f)

                    val values = listOf(0.0) + activeSeries.map { it.cumulativeNetPnl.toDouble() }
                    val minV = (values.minOrNull() ?: 0.0).coerceAtMost(0.0)
                    val maxV = (values.maxOrNull() ?: 1.0).coerceAtLeast(0.0)
                    val span = (maxV - minV).coerceAtLeast(1.0)

                    fun yFor(v: Double): Float {
                        val frac = ((v - minV) / span).toFloat().coerceIn(0f, 1f)
                        return padY + (1f - frac) * plotH
                    }

                    val zeroY = yFor(0.0)
                    drawLine(
                        color = tradingColors.border,
                        start = Offset(padX, zeroY),
                        end = Offset(w - padX, zeroY),
                        strokeWidth = 1.2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    )

                    val linePath = Path()
                    val fillPath = Path()
                    val step = plotW / (values.size - 1).coerceAtLeast(1)
                    values.forEachIndexed { idx, v ->
                        val x = padX + idx * step
                        val y = yFor(v)
                        if (idx == 0) {
                            linePath.moveTo(x, y)
                            fillPath.moveTo(x, zeroY)
                            fillPath.lineTo(x, y)
                        } else {
                            linePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }
                    fillPath.lineTo(padX + (values.size - 1) * step, zeroY)
                    fillPath.close()

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(curveColor.copy(alpha = 0.28f), curveColor.copy(alpha = 0.02f)),
                            startY = padY,
                            endY = h - padY
                        )
                    )
                    drawPath(
                        path = linePath,
                        color = curveColor,
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                    )
                    val lastX = padX + (values.size - 1) * step
                    val lastY = yFor(values.last())
                    drawCircle(color = curveColor, radius = 4.dp.toPx(), center = Offset(lastX, lastY))
                }

                // Drawdown Underwater Sub-Chart
                val ddValues = remember(activeSeries) {
                    var peak = 0.0
                    listOf(0.0) + activeSeries.map { pt ->
                        val v = pt.cumulativeNetPnl.toDouble()
                        if (v > peak) peak = v
                        (v - peak).coerceAtMost(0.0)
                    }
                }
                val hasDrawdown = ddValues.any { it < 0.0 }
                if (hasDrawdown) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "DRAWDOWN UNDERWATER",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Peak-to-trough",
                            style = MaterialTheme.typography.labelSmall,
                            color = tradingColors.bearish
                        )
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .testTag("journal_drawdown_curve_canvas")
                    ) {
                        val w = size.width
                        val h = size.height
                        if (w <= 8f || h <= 6f) return@Canvas
                        val padX = 8.dp.toPx()
                        val padY = 4.dp.toPx()
                        val plotW = (w - padX * 2f).coerceAtLeast(1f)
                        val plotH = (h - padY * 2f).coerceAtLeast(1f)
                        val minDd = ddValues.minOrNull()?.coerceAtMost(-1.0) ?: -1.0
                        val step = plotW / (ddValues.size - 1).coerceAtLeast(1)
                        val linePath = Path()
                        val fillPath = Path()
                        ddValues.forEachIndexed { idx, d ->
                            val x = padX + idx * step
                            val frac = (d / minDd).toFloat().coerceIn(0f, 1f)
                            val y = padY + frac * plotH
                            if (idx == 0) {
                                linePath.moveTo(x, y)
                                fillPath.moveTo(x, padY)
                                fillPath.lineTo(x, y)
                            } else {
                                linePath.lineTo(x, y)
                                fillPath.lineTo(x, y)
                            }
                        }
                        fillPath.lineTo(padX + (ddValues.size - 1) * step, padY)
                        fillPath.close()
                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    tradingColors.bearish.copy(alpha = 0.08f),
                                    tradingColors.bearish.copy(alpha = 0.34f)
                                ),
                                startY = padY,
                                endY = h - padY
                            )
                        )
                        drawPath(
                            path = linePath,
                            color = tradingColors.bearish,
                            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AiPostTradeCoachReviewCard(
    reviewState: AiUiState<String>,
    closedTradesCount: Int,
    activeTagFilter: String?,
    onRunReview: () -> Unit,
    onClearReview: () -> Unit,
    onOpenAiSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("journal_ai_post_trade_review_card"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Gemini Post-Trade Coach Review",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (activeTagFilter != null) {
                                "Audits #$activeTagFilter setups ($closedTradesCount trades)"
                            } else {
                                "Audits your last ${closedTradesCount.coerceAtMost(25)} closed trades for edge & leaks"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (reviewState is AiUiState.Success || reviewState is AiUiState.Error) {
                    IconButton(onClick = onClearReview) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear AI review", modifier = Modifier.size(18.dp))
                    }
                }
            }

            Button(
                onClick = onRunReview,
                enabled = closedTradesCount > 0 && reviewState !is AiUiState.Loading,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("journal_run_ai_review_btn")
            ) {
                Icon(
                    imageVector = if (reviewState is AiUiState.Success) Icons.Rounded.Refresh else Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (reviewState is AiUiState.Success) "Re-Run Gemini Post-Trade Audit"
                    else "Review Closed Trades with Gemini",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            when (reviewState) {
                AiUiState.Idle -> Unit
                AiUiState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Auditing exit reasons, brokerage drag & setup edge...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                is AiUiState.Streaming -> {
                    HorizontalDivider(color = tradingColors.border)
                    Text(
                        text = reviewState.partialText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                is AiUiState.Success -> {
                    HorizontalDivider(color = tradingColors.border)
                    Text(
                        text = reviewState.data,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                is AiUiState.Error -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = tradingColors.bearishContainer
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = "Review error",
                                    tint = tradingColors.bearish,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = reviewState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tradingColors.bearish
                                )
                            }
                            Button(
                                onClick = onOpenAiSettings,
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Text("Configure AI Provider", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}
