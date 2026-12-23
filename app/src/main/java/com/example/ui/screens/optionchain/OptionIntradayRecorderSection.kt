package com.example.ui.screens.optionchain

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.options.IntradayOptionMinutePoint
import com.example.domain.options.IntradayOptionRecorder
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.max

private enum class PremiumSeriesMode(val label: String) {
    STRADDLE("ATM Straddle"),
    STRANGLE("±1 Strangle")
}

private enum class MultiStrikeOiMetric(val label: String) {
    CALL_OI("CE OI"),
    PUT_OI("PE OI"),
    TOTAL_OI("Total OI")
}

/**
 * Interactive Phase 2 local 1-minute recorder UI rendering:
 * 1. **Straddle / Strangle Combined Premium vs. Running Session VWAP**
 * 2. **Multi-Strike OI Evolution** across selectable ATM ± 3 strikes
 */
@Composable
internal fun IntradayOptionRecorderSection(
    points: List<IntradayOptionMinutePoint>,
    isSeeded: Boolean,
    onSnapshotNow: () -> Unit,
    onClearSession: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    var premiumMode by rememberSaveable { mutableStateOf(PremiumSeriesMode.STRADDLE) }
    var oiMetric by rememberSaveable { mutableStateOf(MultiStrikeOiMetric.TOTAL_OI) }
    val strikeKeys = remember(points) { IntradayOptionRecorder.availableStrikeKeys(points) }
    var selectedStrikes by remember(strikeKeys) {
        mutableStateOf(
            if (strikeKeys.size <= 3) strikeKeys.toSet()
            else {
                val mid = strikeKeys.size / 2
                setOfNotNull(strikeKeys.getOrNull(mid - 1), strikeKeys.getOrNull(mid), strikeKeys.getOrNull(mid + 1))
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Recorder control strip
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, tradingColors.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("intraday_recorder_bar")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "1-Min Session Recorder",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${points.size} snapshot(s) captured • ${if (isSeeded) "Seeded/Local" else "Live Feed"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSeeded) tradingColors.amber else tradingColors.bullish
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = onSnapshotNow,
                            modifier = Modifier.testTag("recorder_snapshot_now_btn")
                        ) {
                            Icon(Icons.Rounded.AddCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(" Snap", style = MaterialTheme.typography.labelSmall)
                        }
                        if (points.isNotEmpty()) {
                            TextButton(
                                onClick = onClearSession,
                                modifier = Modifier.testTag("recorder_clear_btn")
                            ) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear recorded session", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // 1. Straddle / Strangle + VWAP Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, tradingColors.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("straddle_vwap_card")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${premiumMode.label} vs VWAP",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    val latest = points.lastOrNull()
                    if (latest != null) {
                        val px = if (premiumMode == PremiumSeriesMode.STRADDLE) latest.straddlePremium else latest.stranglePremium
                        val vwap = if (premiumMode == PremiumSeriesMode.STRADDLE) latest.straddleVwap else latest.strangleVwap
                        val belowVwap = px <= vwap
                        val badgeColor = if (belowVwap) tradingColors.bullish else tradingColors.bearish
                        Surface(shape = RoundedCornerShape(6.dp), color = badgeColor.copy(alpha = 0.14f)) {
                            Text(
                                text = if (belowVwap) "Below VWAP (Decay)" else "Above VWAP (Expand)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PremiumSeriesMode.entries.forEach { m ->
                        FilterChip(
                            selected = premiumMode == m,
                            onClick = { premiumMode = m },
                            label = { Text(m.label) },
                            modifier = Modifier.testTag("premium_mode_${m.name.lowercase()}")
                        )
                    }
                }

                if (points.size < 2) {
                    Text(
                        text = "Collecting 1-minute points (${points.size}/2). Keep this screen open or tap \"Snap\" to capture a point now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    val premSeries = points.map { if (premiumMode == PremiumSeriesMode.STRADDLE) it.straddlePremium else it.stranglePremium }
                    val vwapSeries = points.map { if (premiumMode == PremiumSeriesMode.STRADDLE) it.straddleVwap else it.strangleVwap }
                    val premColor = tradingColors.violet
                    val vwapColor = tradingColors.cryptoCyan
                    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    val minVal = minOf(premSeries.minOrNull() ?: 0.0, vwapSeries.minOrNull() ?: 0.0) * 0.98
                    val maxVal = max(maxOf(premSeries.maxOrNull() ?: 1.0, vwapSeries.maxOrNull() ?: 1.0) * 1.02, minVal + 1.0)

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                    ) {
                        val pad = 10f
                        val w = (size.width - pad * 2).coerceAtLeast(1f)
                        val h = (size.height - pad * 2).coerceAtLeast(1f)
                        repeat(3) { i ->
                            val y = pad + h * (i / 2f)
                            drawLine(gridColor, Offset(pad, y), Offset(pad + w, y), strokeWidth = 1f)
                        }
                        fun xFor(i: Int) = pad + (i.toFloat() / (points.size - 1).coerceAtLeast(1)) * w
                        fun yFor(v: Double) = pad + h * (1f - ((v - minVal) / (maxVal - minVal)).coerceIn(0.0, 1.0).toFloat())

                        val premPath = Path()
                        val vwapPath = Path()
                        premSeries.forEachIndexed { idx, v ->
                            val x = xFor(idx)
                            val y = yFor(v)
                            if (idx == 0) premPath.moveTo(x, y) else premPath.lineTo(x, y)
                        }
                        vwapSeries.forEachIndexed { idx, v ->
                            val x = xFor(idx)
                            val y = yFor(v)
                            if (idx == 0) vwapPath.moveTo(x, y) else vwapPath.lineTo(x, y)
                        }
                        drawPath(
                            path = vwapPath,
                            color = vwapColor,
                            style = Stroke(width = 2.6f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))
                        )
                        drawPath(
                            path = premPath,
                            color = premColor,
                            style = Stroke(width = 3.2f, cap = StrokeCap.Round)
                        )
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "Prem: ₹${String.format(Locale.US, "%.2f", premSeries.last())}",
                            style = MonoPriceSmall,
                            fontWeight = FontWeight.Bold,
                            color = premColor
                        )
                        Text(
                            text = "VWAP: ₹${String.format(Locale.US, "%.2f", vwapSeries.last())}",
                            style = MonoPriceSmall,
                            fontWeight = FontWeight.Bold,
                            color = vwapColor
                        )
                        Text(
                            text = "${points.first().timeLabel} → ${points.last().timeLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 2. Multi-Strike OI Evolution Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, tradingColors.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("multi_strike_oi_evolution_card")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Multi-Strike OI Evolution",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MultiStrikeOiMetric.entries.forEach { metric ->
                        FilterChip(
                            selected = oiMetric == metric,
                            onClick = { oiMetric = metric },
                            label = { Text(metric.label) },
                            modifier = Modifier.testTag("msoi_metric_${metric.name.lowercase()}")
                        )
                    }
                }
                if (strikeKeys.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        strikeKeys.forEach { k ->
                            val isSel = k in selectedStrikes
                            FilterChip(
                                selected = isSel,
                                onClick = {
                                    selectedStrikes = if (isSel && selectedStrikes.size > 1) {
                                        selectedStrikes - k
                                    } else {
                                        selectedStrikes + k
                                    }
                                },
                                label = { Text(k) },
                                modifier = Modifier.testTag("msoi_strike_$k")
                            )
                        }
                    }
                }

                val palette = listOf(
                    MaterialTheme.colorScheme.primary,
                    tradingColors.bullish,
                    tradingColors.bearish,
                    tradingColors.amber,
                    tradingColors.violet,
                    tradingColors.cryptoCyan
                )
                val activeKeys = strikeKeys.filter { it in selectedStrikes }

                if (points.size < 2 || activeKeys.isEmpty()) {
                    Text(
                        text = "Need at least 2 recorded snapshots to draw strike OI evolution lines.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                } else {
                    val seriesByStrike = activeKeys.mapIndexed { idx, key ->
                        val vals = points.map { pt ->
                            val s = pt.strikes[key]
                            when (oiMetric) {
                                MultiStrikeOiMetric.CALL_OI -> s?.callOi?.toDouble() ?: 0.0
                                MultiStrikeOiMetric.PUT_OI -> s?.putOi?.toDouble() ?: 0.0
                                MultiStrikeOiMetric.TOTAL_OI -> s?.totalOi?.toDouble() ?: 0.0
                            }
                        }
                        Triple(key, palette[idx % palette.size], vals)
                    }
                    val allVals = seriesByStrike.flatMap { it.third }
                    val minOi = (allVals.minOrNull() ?: 0.0) * 0.98
                    val maxOi = max((allVals.maxOrNull() ?: 1.0) * 1.02, minOi + 10.0)
                    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(155.dp)
                    ) {
                        val pad = 10f
                        val w = (size.width - pad * 2).coerceAtLeast(1f)
                        val h = (size.height - pad * 2).coerceAtLeast(1f)
                        repeat(3) { i ->
                            val y = pad + h * (i / 2f)
                            drawLine(gridColor, Offset(pad, y), Offset(pad + w, y), strokeWidth = 1f)
                        }
                        fun xFor(i: Int) = pad + (i.toFloat() / (points.size - 1).coerceAtLeast(1)) * w
                        fun yFor(v: Double) = pad + h * (1f - ((v - minOi) / (maxOi - minOi)).coerceIn(0.0, 1.0).toFloat())

                        seriesByStrike.forEach { (_, color, vals) ->
                            val path = Path()
                            vals.forEachIndexed { idx, v ->
                                val x = xFor(idx)
                                val y = yFor(v)
                                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            drawPath(path, color = color, style = Stroke(width = 3f, cap = StrokeCap.Round))
                        }
                    }

                    HorizontalDivider(color = tradingColors.border)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        seriesByStrike.forEach { (key, color, vals) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
                                Text(
                                    text = "$key: ${OptionGreeksCalculator.formatOiCompact(vals.last().toLong())}",
                                    style = MonoPriceSmall,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
