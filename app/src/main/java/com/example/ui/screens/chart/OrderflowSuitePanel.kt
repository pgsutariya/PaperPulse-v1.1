package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.depth.DepthCapability
import com.example.domain.orderflow.DeltaCvdPoint
import com.example.domain.orderflow.FootprintBar
import com.example.domain.orderflow.FootprintColorPreset
import com.example.domain.orderflow.OrderflowSnapshot
import com.example.ui.theme.LocalTradingColors
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Tabs inside the dedicated Orderflow Suite pane rendered BELOW the chart surface.
 */
enum class OrderflowTab(val label: String, val icon: ImageVector, val tag: String) {
    FOOTPRINT("Footprint", Icons.Rounded.GridOn, "orderflow_tab_footprint"),
    DELTA_CVD("Delta & CVD", Icons.Rounded.AutoGraph, "orderflow_tab_delta_cvd"),
    PROFILES("Vol / TPO", Icons.Rounded.BarChart, "orderflow_tab_profiles"),
    DOM_TAPE("DOM & Tape", Icons.Rounded.ViewAgenda, "orderflow_tab_dom_tape"),
    POWER_COT("Power / COT", Icons.Rounded.Bolt, "orderflow_tab_power_cot")
}

private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
private val BAR_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

/**
 * Dedicated Orderflow Suite rendered strictly BELOW the chart surface (never as an overlay).
 *
 * Houses Footprint / Cluster bars, Delta & session-resetting CVD, Volume & Market Profile (TPO),
 * capability-gated DOM & Time & Sales, and Power Trades / honest COT status.
 */
@Composable
fun OrderflowSuitePanel(
    snapshot: OrderflowSnapshot,
    selectedPreset: FootprintColorPreset,
    onSelectPreset: (FootprintColorPreset) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    var activeTab by rememberSaveable { mutableStateOf(OrderflowTab.FOOTPRINT) }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("orderflow_suite_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Orderflow Suite",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Footprint • Delta/CVD • Volume/TPO • DOM • Power Trades",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (snapshot.isOrderflowEstimated &&
                        (activeTab == OrderflowTab.FOOTPRINT || activeTab == OrderflowTab.DELTA_CVD)
                    ) {
                        OrderflowBadge(
                            text = "ESTIMATED",
                            container = colors.amber.copy(alpha = 0.18f),
                            content = colors.amber,
                            tag = "orderflow_estimated_badge"
                        )
                    }
                    val depthBg = if (snapshot.depthCapability.supportsDom) {
                        colors.bullish.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                    val depthFg = if (snapshot.depthCapability.supportsDom) {
                        colors.bullish
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    OrderflowBadge(
                        text = snapshot.depthCapability.shortLabel,
                        container = depthBg,
                        content = depthFg,
                        tag = "orderflow_depth_capability_badge"
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OrderflowTab.entries.forEach { tab ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        label = { Text(tab.label, style = MaterialTheme.typography.labelMedium) },
                        leadingIcon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                modifier = Modifier.height(16.dp)
                            )
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag(tab.tag)
                    )
                }
            }

            when (activeTab) {
                OrderflowTab.FOOTPRINT -> FootprintClusterSection(
                    bars = snapshot.footprintBars,
                    preset = selectedPreset,
                    onSelectPreset = onSelectPreset
                )
                OrderflowTab.DELTA_CVD -> DeltaCvdSection(
                    points = snapshot.deltaCvdSeries
                )
                OrderflowTab.PROFILES -> VolumeAndMarketProfileSection(
                    volumeProfile = snapshot.volumeProfile,
                    marketProfile = snapshot.marketProfile
                )
                OrderflowTab.DOM_TAPE -> DomAndTimeSalesSection(
                    depthCapability = snapshot.depthCapability,
                    depthSnapshot = snapshot.depthSnapshot,
                    hasTickFeed = snapshot.hasTickFeed,
                    recentTrades = snapshot.recentTrades
                )
                OrderflowTab.POWER_COT -> PowerTradesAndCotSection(
                    powerTrades = snapshot.powerTrades,
                    cotAvailability = snapshot.cotAvailability
                )
            }
        }
    }
}

@Composable
internal fun OrderflowBadge(
    text: String,
    container: Color,
    content: Color,
    tag: String? = null
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = container,
        modifier = if (tag != null) Modifier.testTag(tag) else Modifier
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = content,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun FootprintClusterSection(
    bars: List<FootprintBar>,
    preset: FootprintColorPreset,
    onSelectPreset: (FootprintColorPreset) -> Unit
) {
    val colors = LocalTradingColors.current
    val anyEstimated = bars.any { it.isAggressorEstimated }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Matrix:",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FootprintColorPreset.entries.forEach { option ->
                FilterChip(
                    selected = preset == option,
                    onClick = { onSelectPreset(option) },
                    label = { Text(option.label, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("orderflow_footprint_preset_${option.name.lowercase(Locale.US)}")
                )
            }
        }

        if (anyEstimated) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.amber.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("orderflow_footprint_estimated_notice")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = "Estimated aggressor attribution",
                    tint = colors.amber,
                    modifier = Modifier.height(16.dp)
                )
                Text(
                    text = "Estimated footprint — feed does not report tick aggressor side; bid/ask volume is split 50/50.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        if (bars.isEmpty()) {
            Text(
                text = "Waiting for candles or trade ticks to build footprint clusters.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp)
            )
            return
        }

        val recentBars = bars.takeLast(6)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .testTag("orderflow_footprint_clusters_row"),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            recentBars.forEach { bar ->
                FootprintBarCard(bar = bar, preset = preset)
            }
        }
    }
}

@Composable
private fun FootprintBarCard(
    bar: FootprintBar,
    preset: FootprintColorPreset
) {
    val colors = LocalTradingColors.current
    val maxLevelVol = bar.maxLevelVolume.coerceAtLeast(1e-6)
    val timeText = Instant.ofEpochMilli(bar.barStartMillis).atZone(IST_ZONE).format(BAR_TIME_FMT)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.width(154.dp)
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (bar.isAggressorEstimated) {
                    Text(
                        text = "EST",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.amber
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Price", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                Text("Bid × Ask", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            }

            bar.sortedPriceLevelsDesc.take(8).forEach { price ->
                val bid = bar.bidVolumeByPrice[price] ?: 0.0
                val ask = bar.askVolumeByPrice[price] ?: 0.0
                val levelTotal = bid + ask
                val intensity = (levelTotal / maxLevelVol).toFloat().coerceIn(0.12f, 0.85f)
                val levelDelta = ask - bid
                val isPoc = bar.pocPrice == price

                val cellBg = when (preset) {
                    FootprintColorPreset.DELTA_INTENSITY -> when {
                        levelDelta > 1e-6 -> colors.bullish.copy(alpha = intensity * 0.45f)
                        levelDelta < -1e-6 -> colors.bearish.copy(alpha = intensity * 0.45f)
                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = intensity * 0.65f)
                    }
                    FootprintColorPreset.IMBALANCE_HEAT -> when {
                        ask >= bid * 3.0 && ask > 0.0 -> colors.bullish.copy(alpha = 0.55f)
                        bid >= ask * 3.0 && bid > 0.0 -> colors.bearish.copy(alpha = 0.55f)
                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = intensity * 0.45f)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = cellBg,
                    border = if (isPoc) BorderStroke(1.dp, colors.amber) else null,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = formatOrderflowPrice(price),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = if (isPoc) FontWeight.Bold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${formatCompactVol(bid)}×${formatCompactVol(ask)}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = if (isPoc) FontWeight.Bold else FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val deltaColor = when {
                    bar.delta > 0 -> colors.bullish
                    bar.delta < 0 -> colors.bearish
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    text = "Δ ${formatSignedVol(bar.delta)}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = deltaColor
                )
                Text(
                    text = "CVD ${formatSignedVol(bar.cumulativeDelta)}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DeltaCvdSection(points: List<DeltaCvdPoint>) {
    val colors = LocalTradingColors.current
    val visible = points.takeLast(60)

    if (visible.isEmpty()) {
        Text(
            text = "No delta/CVD points available yet.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 12.dp)
        )
        return
    }

    val latest = visible.last()
    val anyEstimated = visible.any { it.isEstimated }
    val sessionResets = visible.count { it.sessionReset }
    val cvdLineColor = MaterialTheme.colorScheme.primary
    val baselineColor = colors.border
    val resetColor = colors.amber

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            StatPill(
                label = "Bar Delta",
                value = formatSignedVol(latest.delta),
                valueColor = if (latest.delta >= 0) colors.bullish else colors.bearish
            )
            StatPill(
                label = "Session CVD",
                value = formatSignedVol(latest.cvd),
                valueColor = cvdLineColor
            )
            StatPill(
                label = "Source",
                value = if (anyEstimated) "Estimated" else "Exchange Tick",
                valueColor = if (anyEstimated) colors.amber else colors.bullish
            )
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("orderflow_delta_cvd_canvas")
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(172.dp)
                    .padding(horizontal = 8.dp, vertical = 10.dp)
            ) {
                val n = visible.size
                if (n == 0) return@Canvas
                val w = size.width
                val h = size.height
                val midY = h * 0.55f

                val maxAbsDelta = visible.maxOf { abs(it.delta) }.coerceAtLeast(1e-6)
                val minCvd = visible.minOf { it.cvd }
                val maxCvd = visible.maxOf { it.cvd }
                val cvdSpan = max(maxCvd - minCvd, 1e-6)

                // Zero baseline for delta histogram.
                drawLine(
                    color = baselineColor,
                    start = Offset(0f, midY),
                    end = Offset(w, midY),
                    strokeWidth = 1.5f
                )

                val slotW = w / n.toFloat()
                val barW = (slotW * 0.65f).coerceAtLeast(2f)
                val maxBarHalfH = (h * 0.36f)
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                val cvdPath = Path()

                visible.forEachIndexed { idx, pt ->
                    val cx = idx * slotW + slotW * 0.5f

                    if (pt.sessionReset && idx > 0) {
                        drawLine(
                            color = resetColor.copy(alpha = 0.6f),
                            start = Offset(cx, 0f),
                            end = Offset(cx, h),
                            strokeWidth = 1.5f,
                            pathEffect = dashEffect
                        )
                    }

                    val normDelta = (pt.delta / maxAbsDelta).toFloat().coerceIn(-1f, 1f)
                    val barH = abs(normDelta) * maxBarHalfH
                    val topY = if (normDelta >= 0f) midY - barH else midY
                    drawRect(
                        color = if (normDelta >= 0f) colors.bullish.copy(alpha = 0.72f) else colors.bearish.copy(alpha = 0.72f),
                        topLeft = Offset(cx - barW * 0.5f, topY),
                        size = Size(barW, barH.coerceAtLeast(1.5f))
                    )

                    val cvdNorm = ((pt.cvd - minCvd) / cvdSpan).toFloat().coerceIn(0f, 1f)
                    val cvdY = (h * 0.88f) - cvdNorm * (h * 0.76f)
                    if (idx == 0) cvdPath.moveTo(cx, cvdY) else cvdPath.lineTo(cx, cvdY)
                }

                drawPath(
                    path = cvdPath,
                    color = cvdLineColor,
                    style = Stroke(width = 3f, cap = StrokeCap.Round)
                )
            }
        }

        Text(
            text = "Histogram: per-bar Ask − Bid volume • Line: Cumulative Volume Delta (resets per exchange session; $sessionResets session anchor(s) shown).",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun StatPill(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = valueColor
        )
    }
}

internal fun formatOrderflowPrice(price: BigDecimal?): String {
    if (price == null) return "--"
    val d = price.toDouble()
    return when {
        abs(d) >= 1000.0 -> String.format(Locale.US, "%,.2f", d)
        abs(d) >= 1.0 -> String.format(Locale.US, "%.2f", d)
        else -> String.format(Locale.US, "%.4f", d)
    }
}

internal fun formatCompactVol(v: Double): String {
    val a = abs(v)
    return when {
        a >= 1e7 -> String.format(Locale.US, "%.1fCr", v / 1e7)
        a >= 1e5 -> String.format(Locale.US, "%.1fL", v / 1e5)
        a >= 1e3 -> String.format(Locale.US, "%.1fK", v / 1e3)
        a >= 10.0 -> String.format(Locale.US, "%.0f", v)
        a >= 0.1 -> String.format(Locale.US, "%.2f", v)
        else -> String.format(Locale.US, "%.3f", v)
    }
}

internal fun formatSignedVol(v: Double): String {
    val prefix = if (v > 0.0) "+" else ""
    return prefix + formatCompactVol(v)
}
