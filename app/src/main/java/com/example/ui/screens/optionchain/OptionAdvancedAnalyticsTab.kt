package com.example.ui.screens.optionchain

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.options.AdvancedOptionsAnalyticsSnapshot
import com.example.domain.options.IvSkewPoint
import com.example.domain.options.ProbabilityConePoint
import com.example.domain.options.StrikeOiProfileRow
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Advanced Options Analytics tab rendering:
 * 1. **Volatility Skew Curve** (Call IV vs Put IV across strikes)
 * 2. **Probability Cone** (1σ 68% and 2σ 95% expected move boundaries to expiry)
 * 3. **Multistrike OI Profile & Intraday OI Change** wall ladder
 */
@Composable
fun OptionAdvancedAnalyticsTab(
    state: OptionChainUiState,
    modifier: Modifier = Modifier
) {
    val analytics = state.advancedAnalytics
    val tradingColors = LocalTradingColors.current

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("options_advanced_analytics_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (analytics.ivSkewCurve.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Loading options analytics for ${state.selectedUnderlying}...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            return@LazyColumn
        }

        // Top KPI Summary Strip
        item {
            AnalyticsKpiStrip(analytics = analytics, isSeeded = state.isSeededFallback)
        }

        // 1. Volatility Skew Chart
        item {
            IvSkewChartCard(
                underlying = analytics.underlying,
                expiry = analytics.expiry,
                points = analytics.ivSkewCurve
            )
        }

        // 2. Probability Cone Chart (1σ & 2σ expected move)
        item {
            ProbabilityConeCard(
                spotPrice = analytics.spotPrice,
                atmIvPercent = analytics.atmIvPercent,
                points = analytics.probabilityCone
            )
        }

        // 3. Multistrike OI Profile & Intraday OI Change Ladder
        item {
            MultistrikeOiProfileCard(
                rows = analytics.multistrikeOi,
                totalCallOiChange = analytics.totalCallOiChange,
                totalPutOiChange = analytics.totalPutOiChange
            )
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun AnalyticsKpiStrip(
    analytics: AdvancedOptionsAnalyticsSnapshot,
    isSeeded: Boolean
) {
    val tradingColors = LocalTradingColors.current
    val finalCone = analytics.probabilityCone.lastOrNull()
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
                Text(
                    text = "${analytics.underlying} • ${analytics.expiry}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isSeeded) "Seeded Chain Model" else "Live Chain Feed",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSeeded) tradingColors.amber else tradingColors.bullish,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricTile(
                    label = "ATM IV",
                    value = String.format(Locale.US, "%.1f%%", analytics.atmIvPercent),
                    accent = MaterialTheme.colorScheme.primary
                )
                MetricTile(
                    label = "1σ Move",
                    value = "±${finalCone?.expectedMove1Sigma?.setScale(0, java.math.RoundingMode.HALF_UP)?.toPlainString() ?: "—"}",
                    accent = tradingColors.amber
                )
                MetricTile(
                    label = "Call Wall",
                    value = analytics.maxCallOiStrike?.stripTrailingZeros()?.toPlainString() ?: "—",
                    accent = tradingColors.bearish
                )
                MetricTile(
                    label = "Put Wall",
                    value = analytics.maxPutOiStrike?.stripTrailingZeros()?.toPlainString() ?: "—",
                    accent = tradingColors.bullish
                )
            }
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String, accent: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 10.sp
        )
        Text(
            text = value,
            style = MonoPriceSmall,
            fontWeight = FontWeight.Bold,
            color = accent
        )
    }
}

@Composable
private fun IvSkewChartCard(
    underlying: String,
    expiry: String,
    points: List<IvSkewPoint>
) {
    val tradingColors = LocalTradingColors.current
    val callColor = tradingColors.bearish
    val putColor = tradingColors.bullish
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val atmColor = tradingColors.amber

    val allIvs = points.flatMap { listOfNotNull(it.ceIvPercent, it.peIvPercent) }
    val minIv = (allIvs.minOrNull() ?: 8.0) * 0.9
    val maxIv = max((allIvs.maxOrNull() ?: 30.0) * 1.08, minIv + 4.0)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("iv_skew_chart_card")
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
                        text = "Volatility Skew (CE IV vs PE IV)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "$underlying $expiry • Strike smile & put-call skew",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LegendDot("CE IV", callColor)
                    LegendDot("PE IV", putColor)
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
            ) {
                if (points.size < 2) return@Canvas
                val padLeft = 10f
                val padRight = 10f
                val padTop = 12f
                val padBottom = 14f
                val w = (size.width - padLeft - padRight).coerceAtLeast(1f)
                val h = (size.height - padTop - padBottom).coerceAtLeast(1f)

                // Horizontal grid lines
                repeat(4) { i ->
                    val y = padTop + h * (i / 3f)
                    drawLine(gridColor, Offset(padLeft, y), Offset(padLeft + w, y), strokeWidth = 1f)
                }

                fun xFor(idx: Int): Float = padLeft + (idx.toFloat() / (points.size - 1).toFloat()) * w
                fun yFor(iv: Double): Float {
                    val norm = ((iv - minIv) / (maxIv - minIv)).coerceIn(0.0, 1.0)
                    return padTop + h * (1f - norm.toFloat())
                }

                // ATM vertical marker
                val atmIdx = points.indexOfFirst { it.isAtm }
                if (atmIdx >= 0) {
                    val ax = xFor(atmIdx)
                    drawLine(
                        color = atmColor.copy(alpha = 0.7f),
                        start = Offset(ax, padTop),
                        end = Offset(ax, padTop + h),
                        strokeWidth = 2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                    )
                }

                val cePath = Path()
                var ceStarted = false
                val pePath = Path()
                var peStarted = false

                points.forEachIndexed { idx, pt ->
                    val x = xFor(idx)
                    pt.ceIvPercent?.let { iv ->
                        val y = yFor(iv)
                        if (!ceStarted) {
                            cePath.moveTo(x, y)
                            ceStarted = true
                        } else {
                            cePath.lineTo(x, y)
                        }
                        drawCircle(callColor, radius = 3.5f, center = Offset(x, y))
                    }
                    pt.peIvPercent?.let { iv ->
                        val y = yFor(iv)
                        if (!peStarted) {
                            pePath.moveTo(x, y)
                            peStarted = true
                        } else {
                            pePath.lineTo(x, y)
                        }
                        drawCircle(putColor, radius = 3.5f, center = Offset(x, y))
                    }
                }

                if (ceStarted) {
                    drawPath(cePath, color = callColor, style = Stroke(width = 3.2f, cap = StrokeCap.Round))
                }
                if (peStarted) {
                    drawPath(pePath, color = putColor, style = Stroke(width = 3.2f, cap = StrokeCap.Round))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val first = points.first().strikePrice.stripTrailingZeros().toPlainString()
                val mid = points[points.size / 2].strikePrice.stripTrailingZeros().toPlainString()
                val last = points.last().strikePrice.stripTrailingZeros().toPlainString()
                Text(first, style = MonoPriceSmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("ATM $mid • Range ${String.format(Locale.US, "%.1f–%.1f%%", minIv, maxIv)}", style = MonoPriceSmall, fontSize = 10.sp, color = atmColor)
                Text(last, style = MonoPriceSmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ProbabilityConeCard(
    spotPrice: BigDecimal,
    atmIvPercent: Double,
    points: List<ProbabilityConePoint>
) {
    val tradingColors = LocalTradingColors.current
    val sigma1Color = MaterialTheme.colorScheme.primary
    val sigma2Color = tradingColors.amber
    val spotLineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val lastPt = points.lastOrNull() ?: return

    val minPrice = lastPt.twoSigmaLower.toDouble()
    val maxPrice = max(lastPt.twoSigmaUpper.toDouble(), minPrice + 10.0)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("probability_cone_card")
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
                        text = "Volatility Probability Cone",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Spot ${spotPrice.toPlainString()} @ ${String.format(Locale.US, "%.1f%%", atmIvPercent)} ATM IV",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LegendDot("1σ (68%)", sigma1Color)
                    LegendDot("2σ (95%)", sigma2Color)
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(175.dp)
            ) {
                if (points.size < 2) return@Canvas
                val padX = 10f
                val padY = 12f
                val w = (size.width - padX * 2).coerceAtLeast(1f)
                val h = (size.height - padY * 2).coerceAtLeast(1f)

                fun xFor(idx: Int): Float = padX + (idx.toFloat() / (points.size - 1).toFloat()) * w
                fun yFor(price: Double): Float {
                    val norm = ((price - minPrice) / (maxPrice - minPrice)).coerceIn(0.0, 1.0)
                    return padY + h * (1f - norm.toFloat())
                }

                // 2-sigma shaded fan
                val cone2Fill = Path().apply {
                    points.forEachIndexed { idx, pt ->
                        val x = xFor(idx)
                        val y = yFor(pt.twoSigmaUpper.toDouble())
                        if (idx == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    for (idx in points.indices.reversed()) {
                        lineTo(xFor(idx), yFor(points[idx].twoSigmaLower.toDouble()))
                    }
                    close()
                }
                drawPath(cone2Fill, color = sigma2Color.copy(alpha = 0.12f))

                // 1-sigma shaded fan
                val cone1Fill = Path().apply {
                    points.forEachIndexed { idx, pt ->
                        val x = xFor(idx)
                        val y = yFor(pt.oneSigmaUpper.toDouble())
                        if (idx == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    for (idx in points.indices.reversed()) {
                        lineTo(xFor(idx), yFor(points[idx].oneSigmaLower.toDouble()))
                    }
                    close()
                }
                drawPath(cone1Fill, color = sigma1Color.copy(alpha = 0.18f))

                // Spot baseline
                val spotY = yFor(spotPrice.toDouble())
                drawLine(
                    color = spotLineColor,
                    start = Offset(padX, spotY),
                    end = Offset(padX + w, spotY),
                    strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                )

                fun drawBand(color: Color, strokeWidth: Float, selector: (ProbabilityConePoint) -> Double) {
                    val p = Path()
                    points.forEachIndexed { idx, pt ->
                        val x = xFor(idx)
                        val y = yFor(selector(pt))
                        if (idx == 0) p.moveTo(x, y) else p.lineTo(x, y)
                    }
                    drawPath(p, color = color, style = Stroke(width = strokeWidth, cap = StrokeCap.Round))
                }

                drawBand(sigma2Color, 2.2f) { it.twoSigmaUpper.toDouble() }
                drawBand(sigma2Color, 2.2f) { it.twoSigmaLower.toDouble() }
                drawBand(sigma1Color, 3.0f) { it.oneSigmaUpper.toDouble() }
                drawBand(sigma1Color, 3.0f) { it.oneSigmaLower.toDouble() }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricTile(
                    label = "1σ Range (${lastPt.label})",
                    value = "${lastPt.oneSigmaLower.toPlainString()} – ${lastPt.oneSigmaUpper.toPlainString()}",
                    accent = sigma1Color
                )
                MetricTile(
                    label = "2σ Range",
                    value = "${lastPt.twoSigmaLower.toPlainString()} – ${lastPt.twoSigmaUpper.toPlainString()}",
                    accent = sigma2Color
                )
            }
        }
    }
}

@Composable
private fun MultistrikeOiProfileCard(
    rows: List<StrikeOiProfileRow>,
    totalCallOiChange: Long,
    totalPutOiChange: Long
) {
    val tradingColors = LocalTradingColors.current
    val maxOi = rows.maxOfOrNull { max(it.callOi, it.putOi) }?.coerceAtLeast(1L) ?: 1L

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("multistrike_oi_card")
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
                        text = "Multistrike OI Profile & OI Change",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "ΔCall OI ${formatCompactOi(totalCallOiChange, signed = true)} • ΔPut OI ${formatCompactOi(totalPutOiChange, signed = true)}",
                        style = MonoPriceSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LegendDot("CE OI", tradingColors.bearish)
                    LegendDot("PE OI", tradingColors.bullish)
                }
            }

            rows.forEach { row ->
                val ceFrac = (row.callOi.toFloat() / maxOi.toFloat()).coerceIn(0.02f, 1f)
                val peFrac = (row.putOi.toFloat() / maxOi.toFloat()).coerceIn(0.02f, 1f)
                val bgColor = if (row.isAtm) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                } else {
                    Color.Transparent
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(bgColor)
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Call OI bar (right-aligned toward strike)
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(ceFrac)
                                .height(8.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(tradingColors.bearish.copy(alpha = 0.8f))
                        )
                        Text(
                            text = "${formatCompactOi(row.callOi)} (${formatCompactOi(row.callOiChange, signed = true)})",
                            style = MonoPriceSmall,
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Strike Center Label
                    Text(
                        text = row.strikePrice.stripTrailingZeros().toPlainString(),
                        style = MonoPriceSmall,
                        fontSize = 11.sp,
                        fontWeight = if (row.isAtm) FontWeight.ExtraBold else FontWeight.SemiBold,
                        color = if (row.isAtm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(62.dp)
                    )

                    // Put OI bar (left-aligned from strike)
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(peFrac)
                                .height(8.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(tradingColors.bullish.copy(alpha = 0.8f))
                        )
                        Text(
                            text = "${formatCompactOi(row.putOi)} (${formatCompactOi(row.putOiChange, signed = true)})",
                            style = MonoPriceSmall,
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun formatCompactOi(value: Long, signed: Boolean = false): String {
    val sign = if (signed && value > 0L) "+" else if (value < 0L) "-" else ""
    val absVal = abs(value)
    return when {
        absVal >= 10_000_000L -> "$sign${String.format(Locale.US, "%.2fCr", absVal / 10_000_000.0)}"
        absVal >= 100_000L -> "$sign${String.format(Locale.US, "%.1fL", absVal / 100_000.0)}"
        absVal >= 1_000L -> "$sign${String.format(Locale.US, "%.1fK", absVal / 1_000.0)}"
        else -> "$sign$absVal"
    }
}
