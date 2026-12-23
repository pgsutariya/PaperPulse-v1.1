package com.example.ui.screens.market

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.market.HistoricalOi90dRow
import com.example.domain.market.ResultCalendarEntry
import com.example.domain.market.SeasonalityRow
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs

private val SEASON_MONTH_LABELS = listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")

@Composable
internal fun ResultCalendarTabContent(entries: List<ResultCalendarEntry>) {
    val tradingColors = LocalTradingColors.current
    if (entries.isEmpty()) {
        EodEmptyNoticeCard(
            title = "No Result Calendar Loaded",
            body = "Import NSE's corporate board-meeting CSV (columns: SYMBOL, COMPANY, PURPOSE, MEETING DATE) or run `python3 nse_eod_sync.py --input-results <file.csv>`."
        )
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("nse_result_calendar_list"),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(entries, key = { "${it.symbol}_${it.meetingDate}" }) { entry ->
            val urgencyColor = when {
                entry.daysAway in 0..3 -> tradingColors.bearish
                entry.daysAway in 4..10 -> tradingColors.amber
                entry.daysAway < 0 -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.primary
            }
            val badgeText = when {
                entry.daysAway == 0 -> "TODAY"
                entry.daysAway > 0 -> "IN ${entry.daysAway}D"
                else -> "${abs(entry.daysAway)}D AGO"
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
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
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(entry.symbol, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        if (entry.companyName.isNotBlank()) {
                            Text(
                                text = entry.companyName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = entry.purpose,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Surface(shape = RoundedCornerShape(5.dp), color = urgencyColor.copy(alpha = 0.14f)) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = urgencyColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = entry.meetingDate,
                            style = MonoPriceSmall,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SeasonalityTabContent(rows: List<SeasonalityRow>) {
    val tradingColors = LocalTradingColors.current
    if (rows.isEmpty()) {
        EodEmptyNoticeCard(
            title = "No Seasonality Matrix Loaded",
            body = "Import a real monthly return CSV (columns: SYMBOL, JAN, FEB, ..., DEC, optional WIN_RATE) or run `python3 nse_eod_sync.py --input-seasonality <file.csv>`."
        )
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("nse_seasonality_list"),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(rows, key = { it.symbol }) { row ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(row.symbol, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                text = "Best ${row.bestMonth.ifBlank { "—" }} • Worst ${row.worstMonth.ifBlank { "—" }}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (row.winRatePct >= 55.0) tradingColors.bullishContainer else tradingColors.amberContainer
                        ) {
                            Text(
                                text = String.format(Locale.US, "Win %.0f%%", row.winRatePct),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (row.winRatePct >= 55.0) tradingColors.bullish else tradingColors.amber,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val padded = List(12) { idx -> row.monthlyAvgReturns.getOrElse(idx) { 0.0 } }
                        padded.forEachIndexed { idx, value ->
                            val cellBg = seasonalityHeatColor(value)
                            Column(
                                modifier = Modifier
                                    .width(44.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(cellBg)
                                    .padding(vertical = 5.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = SEASON_MONTH_LABELS[idx],
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White.copy(alpha = 0.8f)
                                )
                                Text(
                                    text = String.format(Locale.US, "%+.1f", value),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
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
internal fun HistoricalOi90dTabContent(rows: List<HistoricalOi90dRow>) {
    val tradingColors = LocalTradingColors.current
    if (rows.isEmpty()) {
        EodEmptyNoticeCard(
            title = "No 90-Day OI History Loaded",
            body = "Import a multi-day Bhavcopy/OI CSV (DATE, SYMBOL, OPEN_INT) or pre-aggregated 90D summary CSV (`SYMBOL, LATEST_OI, MIN_OI, MAX_OI`), or run `python3 nse_eod_sync.py --input-hist-oi <file.csv>`."
        )
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("nse_hist_oi_list"),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(rows, key = { it.symbol }) { row ->
            val pctColor = when {
                row.oiPercentile >= 80.0 -> tradingColors.bearish
                row.oiPercentile <= 20.0 -> tradingColors.bullish
                else -> MaterialTheme.colorScheme.primary
            }
            val barFrac = (row.oiPercentile / 100.0).coerceIn(0.02, 1.0).toFloat()
            val d5Color = if (row.changePct5d >= 0.0) tradingColors.bullish else tradingColors.bearish
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(row.symbol, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                text = "OI ${formatCompactOi(row.latestOi)} • ${row.sampleDays}d window",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = String.format(Locale.US, "P%.0f", row.oiPercentile),
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold,
                                color = pctColor
                            )
                            Text(
                                text = String.format(Locale.US, "5D %+.1f%%", row.changePct5d),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = d5Color
                            )
                        }
                    }

                    // 90D Min-Max Percentile Bar
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(barFrac)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(4.dp))
                                .background(pctColor)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Min ${formatCompactOi(row.minOi90d)}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Max ${formatCompactOi(row.maxOi90d)}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EodEmptyNoticeCard(title: String, body: String) {
    val tradingColors = LocalTradingColors.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, tradingColors.border)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
        }
    }
}

private fun seasonalityHeatColor(pct: Double): Color {
    val clamped = pct.coerceIn(-6.0, 6.0)
    val neutral = Color(0xFF334155)
    return if (clamped >= 0.0) {
        lerp(neutral, Color(0xFF00A854), (clamped / 6.0).toFloat())
    } else {
        lerp(neutral, Color(0xFFDC2626), (-clamped / 6.0).toFloat())
    }
}

private fun formatCompactOi(oi: Long): String {
    val a = abs(oi)
    return when {
        a >= 10_000_000L -> String.format(Locale.US, "%.2fCr", oi / 10_000_000.0)
        a >= 100_000L -> String.format(Locale.US, "%.1fL", oi / 100_000.0)
        a >= 1_000L -> String.format(Locale.US, "%.1fK", oi / 1_000.0)
        else -> "$oi"
    }
}
