package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.engine.MarketClock
import com.example.domain.model.OrderSide
import com.example.domain.model.TradeJournalEntry
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

enum class ChartPanelTab(val label: String) {
    CHART("Chart"),
    AMD_POC("AMD + POC"),
    PERFORMANCE("Performance")
}

data class InstrumentJournalPerformance(
    val symbol: String = "",
    val totalTrades: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val breakevens: Int = 0,
    val winRatePercent: Double = 0.0,
    val profitFactor: Double? = null,
    val expectancyPerTrade: BigDecimal = BigDecimal.ZERO,
    val avgWin: BigDecimal = BigDecimal.ZERO,
    val avgLoss: BigDecimal = BigDecimal.ZERO,
    val payoffRatio: Double? = null,
    val netRealisedPnl: BigDecimal = BigDecimal.ZERO,
    val grossPnl: BigDecimal = BigDecimal.ZERO,
    val totalCharges: BigDecimal = BigDecimal.ZERO,
    val bestTrade: BigDecimal = BigDecimal.ZERO,
    val worstTrade: BigDecimal = BigDecimal.ZERO,
    val longTrades: Int = 0,
    val longWins: Int = 0,
    val longNetPnl: BigDecimal = BigDecimal.ZERO,
    val shortTrades: Int = 0,
    val shortWins: Int = 0,
    val shortNetPnl: BigDecimal = BigDecimal.ZERO,
    val equityCurve: List<Double> = emptyList(),
    val recentTrades: List<TradeJournalEntry> = emptyList(),
    val isUsd: Boolean = false
)

fun computeInstrumentJournalPerformance(
    symbol: String,
    allEntries: List<TradeJournalEntry>,
    isUsdFallback: Boolean = false
): InstrumentJournalPerformance {
    val cleanSym = symbol.trim()
    if (cleanSym.isBlank()) return InstrumentJournalPerformance(isUsd = isUsdFallback)

    val matched = allEntries
        .filter { it.symbol.equals(cleanSym, ignoreCase = true) }
        .sortedByDescending { it.closedAtMillis }

    if (matched.isEmpty()) {
        return InstrumentJournalPerformance(symbol = cleanSym, isUsd = isUsdFallback)
    }

    val isUsd = matched.first().segment.isUsdDenominated
    val total = matched.size
    val winList = matched.filter { it.netPnl > BigDecimal.ZERO }
    val lossList = matched.filter { it.netPnl < BigDecimal.ZERO }
    val breakevens = total - winList.size - lossList.size

    val netPnl = matched.fold(BigDecimal.ZERO) { acc, e -> acc.add(e.netPnl) }
    val grossPnl = matched.fold(BigDecimal.ZERO) { acc, e -> acc.add(e.grossPnl) }
    val totalCharges = matched.fold(BigDecimal.ZERO) { acc, e -> acc.add(e.charges) }

    val grossProfit = winList.fold(BigDecimal.ZERO) { acc, e -> acc.add(e.netPnl) }
    val grossLoss = lossList.fold(BigDecimal.ZERO) { acc, e -> acc.add(e.netPnl.abs()) }

    val winRate = (winList.size.toDouble() / total.toDouble()) * 100.0
    val profitFactor: Double? = when {
        grossLoss > BigDecimal.ZERO -> grossProfit.toDouble() / grossLoss.toDouble()
        grossProfit > BigDecimal.ZERO -> Double.POSITIVE_INFINITY
        else -> 0.0
    }

    val avgWin = if (winList.isNotEmpty()) {
        grossProfit.divide(BigDecimal(winList.size), 2, RoundingMode.HALF_UP)
    } else BigDecimal.ZERO

    val avgLoss = if (lossList.isNotEmpty()) {
        grossLoss.divide(BigDecimal(lossList.size), 2, RoundingMode.HALF_UP)
    } else BigDecimal.ZERO

    val payoffRatio: Double? = when {
        avgLoss > BigDecimal.ZERO && avgWin > BigDecimal.ZERO -> avgWin.toDouble() / avgLoss.toDouble()
        avgWin > BigDecimal.ZERO && lossList.isEmpty() -> Double.POSITIVE_INFINITY
        else -> null
    }

    // Standard Expectancy = (WinRate * AvgWin) - (LossRate * AvgLoss) == Total Net P&L / Total Trades
    val expectancy = netPnl.divide(BigDecimal(total), 2, RoundingMode.HALF_UP)

    val bestTrade = matched.maxOf { it.netPnl }
    val worstTrade = matched.minOf { it.netPnl }

    val longs = matched.filter { it.side == OrderSide.BUY }
    val shorts = matched.filter { it.side == OrderSide.SELL }

    val chronological = matched.sortedBy { it.closedAtMillis }
    val curve = ArrayList<Double>(chronological.size + 1)
    curve.add(0.0)
    var running = 0.0
    chronological.forEach { entry ->
        running += entry.netPnl.toDouble()
        curve.add(running)
    }

    return InstrumentJournalPerformance(
        symbol = cleanSym,
        totalTrades = total,
        wins = winList.size,
        losses = lossList.size,
        breakevens = breakevens,
        winRatePercent = winRate,
        profitFactor = profitFactor,
        expectancyPerTrade = expectancy,
        avgWin = avgWin,
        avgLoss = avgLoss,
        payoffRatio = payoffRatio,
        netRealisedPnl = netPnl,
        grossPnl = grossPnl,
        totalCharges = totalCharges,
        bestTrade = bestTrade,
        worstTrade = worstTrade,
        longTrades = longs.size,
        longWins = longs.count { it.netPnl > BigDecimal.ZERO },
        longNetPnl = longs.fold(BigDecimal.ZERO) { acc, e -> acc.add(e.netPnl) },
        shortTrades = shorts.size,
        shortWins = shorts.count { it.netPnl > BigDecimal.ZERO },
        shortNetPnl = shorts.fold(BigDecimal.ZERO) { acc, e -> acc.add(e.netPnl) },
        equityCurve = curve,
        recentTrades = matched.take(12),
        isUsd = isUsd
    )
}

private val PERF_IST_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH)

private fun fmtCurrency(amount: BigDecimal, isUsd: Boolean, signed: Boolean = false): String {
    val sym = if (isUsd) "$" else "₹"
    val d = amount.toDouble()
    val sign = when {
        signed && d > 0.0 -> "+"
        d < 0.0 -> "-"
        else -> ""
    }
    return "$sign$sym${String.format(Locale.US, "%,.2f", abs(d))}"
}

private fun fmtPriceSimple(price: BigDecimal, isUsd: Boolean): String {
    val sym = if (isUsd) "$" else "₹"
    val d = price.toDouble()
    return "$sym${String.format(Locale.US, if (abs(d) >= 1000) "%,.2f" else "%.2f", d)}"
}

@Composable
fun ChartPerformanceTabContent(
    performance: InstrumentJournalPerformance,
    onReturnToChart: () -> Unit,
    onPlaceTrade: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chart_performance_tab_content"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header summary banner
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${performance.symbol} Journal Performance",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (performance.totalTrades > 0) {
                            "Computed from ${performance.totalTrades} closed ledger ${if (performance.totalTrades == 1) "trade" else "trades"}"
                        } else {
                            "Live performance analytics from your closed journal ledger"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val (badgeLabel, badgeBg, badgeFg) = when {
                    performance.totalTrades == 0 -> Triple(
                        "NO TRADES",
                        MaterialTheme.colorScheme.surfaceContainerHighest,
                        MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    performance.expectancyPerTrade > BigDecimal.ZERO &&
                        (performance.profitFactor ?: 0.0) >= 1.25 -> Triple(
                        "POSITIVE EDGE",
                        colors.bullish.copy(alpha = 0.16f),
                        colors.bullish
                    )
                    performance.expectancyPerTrade >= BigDecimal.ZERO -> Triple(
                        "BREAKEVEN+",
                        colors.amber.copy(alpha = 0.16f),
                        colors.amber
                    )
                    else -> Triple(
                        "NEGATIVE EDGE",
                        colors.bearish.copy(alpha = 0.16f),
                        colors.bearish
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeBg
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (performance.totalTrades == 0) {
            EmptyInstrumentPerformanceCard(
                symbol = performance.symbol,
                onReturnToChart = onReturnToChart,
                onPlaceTrade = onPlaceTrade
            )
            return
        }

        // Hero KPI Trio: Win Rate, Profit Factor, Expectancy
        val pfDisplay = when (val pf = performance.profitFactor) {
            null -> "--"
            Double.POSITIVE_INFINITY -> "∞"
            else -> String.format(Locale.US, "%.2fx", pf)
        }
        val pfColor = when (val pf = performance.profitFactor) {
            null -> MaterialTheme.colorScheme.onSurface
            Double.POSITIVE_INFINITY -> colors.bullish
            else -> when {
                pf >= 1.5 -> colors.bullish
                pf >= 1.0 -> colors.amber
                else -> colors.bearish
            }
        }
        val winRateColor = when {
            performance.winRatePercent >= 55.0 -> colors.bullish
            performance.winRatePercent >= 45.0 -> colors.amber
            else -> colors.bearish
        }
        val expColor = if (performance.expectancyPerTrade >= BigDecimal.ZERO) colors.bullish else colors.bearish

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chart_perf_hero_metrics"),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HeroPerfMetricCard(
                label = "Win Rate",
                value = String.format(Locale.US, "%.1f%%", performance.winRatePercent),
                subtitle = "${performance.wins}W • ${performance.losses}L" +
                    if (performance.breakevens > 0) " • ${performance.breakevens}BE" else "",
                accentColor = winRateColor,
                modifier = Modifier
                    .weight(1f)
                    .testTag("chart_perf_win_rate")
            )
            HeroPerfMetricCard(
                label = "Profit Factor",
                value = pfDisplay,
                subtitle = performance.payoffRatio?.let { ratio ->
                    if (ratio.isInfinite()) "Payoff ∞" else String.format(Locale.US, "Payoff %.2fR", ratio)
                } ?: "Gross W/L",
                accentColor = pfColor,
                modifier = Modifier
                    .weight(1f)
                    .testTag("chart_perf_profit_factor")
            )
            HeroPerfMetricCard(
                label = "Expectancy",
                value = fmtCurrency(performance.expectancyPerTrade, performance.isUsd, signed = true),
                subtitle = "Avg net / trade",
                accentColor = expColor,
                modifier = Modifier
                    .weight(1f)
                    .testTag("chart_perf_expectancy")
            )
        }

        // Cumulative Realised Equity Curve Sparkline
        if (performance.equityCurve.size >= 2) {
            InstrumentEquitySparklineCard(
                symbol = performance.symbol,
                points = performance.equityCurve,
                netPnl = performance.netRealisedPnl,
                isUsd = performance.isUsd
            )
        }

        // Detailed Breakdown Card (Net/Gross/Charges, Avg Win/Loss, Best/Worst, Long vs Short)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Execution & Risk Breakdown",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MiniStatTile(
                        label = "Net Realised P&L",
                        value = fmtCurrency(performance.netRealisedPnl, performance.isUsd, signed = true),
                        valueColor = if (performance.netRealisedPnl >= BigDecimal.ZERO) colors.bullish else colors.bearish,
                        modifier = Modifier.weight(1f)
                    )
                    MiniStatTile(
                        label = "Gross P&L",
                        value = fmtCurrency(performance.grossPnl, performance.isUsd, signed = true),
                        valueColor = if (performance.grossPnl >= BigDecimal.ZERO) colors.bullish else colors.bearish,
                        modifier = Modifier.weight(1f)
                    )
                    MiniStatTile(
                        label = "Charges & Taxes",
                        value = fmtCurrency(performance.totalCharges, performance.isUsd, signed = false),
                        valueColor = colors.amber,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MiniStatTile(
                        label = "Avg Win",
                        value = fmtCurrency(performance.avgWin, performance.isUsd, signed = true),
                        valueColor = colors.bullish,
                        modifier = Modifier.weight(1f)
                    )
                    MiniStatTile(
                        label = "Avg Loss",
                        value = if (performance.avgLoss > BigDecimal.ZERO) {
                            "-${fmtCurrency(performance.avgLoss, performance.isUsd, signed = false)}"
                        } else fmtCurrency(BigDecimal.ZERO, performance.isUsd, signed = false),
                        valueColor = colors.bearish,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MiniStatTile(
                        label = "Best Trade",
                        value = fmtCurrency(performance.bestTrade, performance.isUsd, signed = true),
                        valueColor = if (performance.bestTrade >= BigDecimal.ZERO) colors.bullish else colors.bearish,
                        modifier = Modifier.weight(1f)
                    )
                    MiniStatTile(
                        label = "Worst Trade",
                        value = fmtCurrency(performance.worstTrade, performance.isUsd, signed = true),
                        valueColor = if (performance.worstTrade >= BigDecimal.ZERO) colors.bullish else colors.bearish,
                        modifier = Modifier.weight(1f)
                    )
                }

                HorizontalDivider(color = colors.border)

                // Long vs Short side split
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SideSplitPill(
                        label = "LONG",
                        trades = performance.longTrades,
                        wins = performance.longWins,
                        netPnl = performance.longNetPnl,
                        isUsd = performance.isUsd,
                        isLong = true,
                        modifier = Modifier.weight(1f)
                    )
                    SideSplitPill(
                        label = "SHORT",
                        trades = performance.shortTrades,
                        wins = performance.shortWins,
                        netPnl = performance.shortNetPnl,
                        isUsd = performance.isUsd,
                        isLong = false,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Recent Closed Ledger Trades for this instrument
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chart_perf_ledger_list")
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
                    Text(
                        text = "Closed Journal Trades (${performance.symbol})",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Latest ${performance.recentTrades.size} of ${performance.totalTrades}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                performance.recentTrades.forEachIndexed { idx, entry ->
                    if (idx > 0) {
                        HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
                    }
                    InstrumentLedgerTradeRow(entry = entry, isUsd = performance.isUsd)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun HeroPerfMetricCard(
    label: String,
    value: String,
    subtitle: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
        modifier = modifier.semantics {
            contentDescription = "$label $value, $subtitle"
        }
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(accentColor, CircleShape)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = value,
                style = MonoPriceSmall.copy(fontWeight = FontWeight.Bold),
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun InstrumentEquitySparklineCard(
    symbol: String,
    points: List<Double>,
    netPnl: BigDecimal,
    isUsd: Boolean
) {
    val colors = LocalTradingColors.current
    val isPositive = netPnl >= BigDecimal.ZERO
    val lineColor = if (isPositive) colors.bullish else colors.bearish
    val zeroLineColor = colors.border

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chart_perf_equity_curve")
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
                Text(
                    text = "$symbol Cumulative Net P&L Curve",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = fmtCurrency(netPnl, isUsd, signed = true),
                    style = MonoPriceSmall.copy(fontWeight = FontWeight.Bold),
                    color = lineColor
                )
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .semantics {
                        contentDescription = "Cumulative net profit curve for $symbol ending at ${fmtCurrency(netPnl, isUsd, signed = true)}"
                    }
            ) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f || points.size < 2) return@Canvas

                val minV = minOf(0.0, points.minOrNull() ?: 0.0)
                val maxV = maxOf(0.0, points.maxOrNull() ?: 0.0)
                val span = max(1.0, maxV - minV)
                val padY = 8.dp.toPx()
                val usableH = (h - padY * 2f).coerceAtLeast(1f)

                fun yFor(v: Double): Float {
                    val norm = ((v - minV) / span).toFloat()
                    return padY + (1f - norm) * usableH
                }

                val zeroY = yFor(0.0)
                drawLine(
                    color = zeroLineColor,
                    start = Offset(0f, zeroY),
                    end = Offset(w, zeroY),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                )

                val linePath = Path()
                val fillPath = Path()
                val stepX = w / (points.size - 1).toFloat()

                points.forEachIndexed { i, v ->
                    val x = i * stepX
                    val y = yFor(v)
                    if (i == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, zeroY)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                }
                fillPath.lineTo(w, zeroY)
                fillPath.close()

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(lineColor.copy(alpha = 0.25f), lineColor.copy(alpha = 0.02f))
                    )
                )
                drawPath(
                    path = linePath,
                    color = lineColor,
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                val lastY = yFor(points.last())
                drawCircle(
                    color = lineColor,
                    radius = 4.dp.toPx(),
                    center = Offset(w, lastY)
                )
            }
        }
    }
}

@Composable
private fun MiniStatTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MonoPriceSmall.copy(fontWeight = FontWeight.SemiBold),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SideSplitPill(
    label: String,
    trades: Int,
    wins: Int,
    netPnl: BigDecimal,
    isUsd: Boolean,
    isLong: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val sideColor = if (isLong) colors.bullish else colors.bearish
    val winPct = if (trades > 0) (wins.toDouble() / trades.toDouble()) * 100.0 else 0.0

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = sideColor.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, sideColor.copy(alpha = 0.28f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (isLong) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown,
                contentDescription = "$label trades performance",
                tint = sideColor,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$label • $trades ${if (trades == 1) "trade" else "trades"}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = sideColor
                )
                Text(
                    text = if (trades > 0) {
                        "${String.format(Locale.US, "%.0f%%", winPct)} WR • ${fmtCurrency(netPnl, isUsd, signed = true)}"
                    } else "No trades",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun InstrumentLedgerTradeRow(
    entry: TradeJournalEntry,
    isUsd: Boolean
) {
    val colors = LocalTradingColors.current
    val isProfit = entry.netPnl >= BigDecimal.ZERO
    val pnlColor = if (isProfit) colors.bullish else colors.bearish
    val sideColor = if (entry.side == OrderSide.BUY) colors.bullish else colors.bearish
    val timeText = PERF_IST_FMT.format(Instant.ofEpochMilli(entry.closedAtMillis).atZone(MarketClock.IST_ZONE))

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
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
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = sideColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = entry.side.name,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = sideColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = "Qty ${entry.quantity} • ${entry.productType.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = fmtCurrency(entry.netPnl, isUsd, signed = true),
                style = MonoPriceSmall.copy(fontWeight = FontWeight.Bold),
                color = pnlColor
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${fmtPriceSimple(entry.entryPrice, isUsd)} → ${fmtPriceSimple(entry.exitPrice, isUsd)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "$timeText • ${entry.exitReason.label}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (entry.notes.isNotBlank()) {
            Text(
                text = entry.notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun EmptyInstrumentPerformanceCard(
    symbol: String,
    onReturnToChart: () -> Unit,
    onPlaceTrade: () -> Unit
) {
    val colors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chart_perf_empty_state")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Assessment,
                        contentDescription = "No performance metrics yet for $symbol",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Text(
                text = "No Closed Trades for $symbol Yet",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Once you close paper trades on $symbol, this tab automatically calculates Win Rate, Profit Factor, Expectancy, and cumulative equity directly from your journal ledger.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = 6.dp)
            ) {
                OutlinedButton(
                    onClick = onReturnToChart,
                    modifier = Modifier.testTag("chart_perf_back_to_chart_btn")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CandlestickChart,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    Text("Live Chart")
                }
                Button(
                    onClick = onPlaceTrade,
                    modifier = Modifier.testTag("chart_perf_place_trade_btn")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ShoppingCart,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    Text("Trade $symbol")
                }
            }
        }
    }
}
