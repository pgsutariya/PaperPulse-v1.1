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
import com.example.domain.model.MarketSegment
import com.example.domain.options.FootprintOptionStrikeMapper
import com.example.domain.options.FootprintOptionStyle
import com.example.domain.orderflow.DeltaCvdPoint
import com.example.domain.orderflow.FootprintBar
import com.example.domain.orderflow.FootprintColorPreset
import com.example.domain.orderflow.OrderflowSnapshot
import com.example.domain.orderflow.WhaleBarRead
import com.example.domain.orderflow.WhalePivotAnalysis
import com.example.domain.orderflow.WhalePivotDeltaFlipEngine
import com.example.domain.signal.Timeframe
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
private val BAR_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)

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
                    symbol = snapshot.symbol,
                    segment = snapshot.cotAvailability.segment,
                    timeframe = snapshot.timeframe,
                    bars = snapshot.footprintBars,
                    preset = selectedPreset,
                    onSelectPreset = onSelectPreset,
                    whaleAnalysis = snapshot.whalePivotAnalysis
                )
                OrderflowTab.DELTA_CVD -> DeltaCvdSection(
                    points = snapshot.deltaCvdSeries,
                    whaleAnalysis = snapshot.whalePivotAnalysis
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
    symbol: String,
    segment: MarketSegment,
    timeframe: Timeframe,
    bars: List<FootprintBar>,
    preset: FootprintColorPreset,
    onSelectPreset: (FootprintColorPreset) -> Unit,
    whaleAnalysis: WhalePivotAnalysis = WhalePivotAnalysis.EMPTY
) {
    val colors = LocalTradingColors.current
    val anyEstimated = bars.any { it.isAggressorEstimated }
    val whaleByTime = whaleAnalysis.bars.associateBy { it.timestampMillis }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WhalePivotOrderflowBanner(
            symbol = symbol,
            segment = segment,
            timeframe = timeframe,
            analysis = whaleAnalysis
        )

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
                    text = "Estimated footprint — tick aggressor side unavailable; Whale Pivot & Delta Flip use intrabar candle flow.",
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
                FootprintBarCard(
                    bar = bar,
                    preset = preset,
                    whaleRead = whaleByTime[bar.barStartMillis]
                )
            }
        }
    }
}

@Composable
private fun WhalePivotOrderflowBanner(
    symbol: String,
    segment: MarketSegment,
    timeframe: Timeframe,
    analysis: WhalePivotAnalysis
) {
    val colors = LocalTradingColors.current
    val latestSig = analysis.latestSignal
    val latestBar = analysis.latestBar ?: return
    val calibration = if (symbol.isNotBlank()) {
        WhalePivotDeltaFlipEngine.calibrationFor(symbol, segment, timeframe)
    } else null
    val optionPlan = if (symbol.isNotBlank() && latestSig != null) {
        FootprintOptionStrikeMapper.mapSignalToOption(
            symbol = symbol,
            segment = segment,
            spotOrFuturesPrice = latestSig.entryPrice,
            futuresStopLoss = latestSig.stopLoss,
            isLong = latestSig.isLong,
            style = FootprintOptionStyle.SNIPER,
            hasConfirmed15mSweep = latestSig.killZoneLabel != null
        )
    } else null

    val accentColor = when {
        latestSig != null && latestSig.isLong -> colors.bullish
        latestSig != null && !latestSig.isLong -> colors.bearish
        latestBar.barDelta > 0.0 -> colors.bullish
        latestBar.barDelta < 0.0 -> colors.bearish
        else -> colors.amber
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = accentColor.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.40f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("orderflow_whale_pivot_banner")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = latestSig?.headline ?: "Whale Pivot & Delta Flip Monitor",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                OrderflowBadge(
                    text = "${analysis.whalePivotCount}W · ${analysis.deltaFlipCount}F · ${analysis.cvdFlipCount}C",
                    container = MaterialTheme.colorScheme.surface,
                    content = MaterialTheme.colorScheme.onSurface
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val hasAbs = latestSig?.hasAbsorption ?: latestBar.hasAbsorption
                val hasWhale = latestSig?.hasWhaleAggression ?: latestBar.hasWhaleAggression
                val hasFlip = latestSig?.isDeltaFlip ?: latestBar.isDeltaFlip
                val hasCvdFlip = latestSig?.isCvdFlip ?: latestBar.isCvdFlip
                val kzLabel = latestSig?.killZoneLabel ?: latestBar.killZoneLabel
                OrderflowBadge(
                    text = if (hasAbs) "✓ ABSORPTION" else "ABSORPTION",
                    container = if (hasAbs) colors.amber.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant,
                    content = if (hasAbs) colors.amber else MaterialTheme.colorScheme.onSurfaceVariant
                )
                OrderflowBadge(
                    text = if (hasWhale) "✓ WHALE CLUSTER" else "WHALE CLUSTER",
                    container = if (hasWhale) accentColor.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant,
                    content = if (hasWhale) accentColor else MaterialTheme.colorScheme.onSurfaceVariant
                )
                OrderflowBadge(
                    text = if (hasFlip) "✓ DELTA FLIP" else "DELTA FLIP",
                    container = if (hasFlip) colors.violet.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant,
                    content = if (hasFlip) colors.violet else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (hasCvdFlip) {
                    OrderflowBadge(
                        text = "✓ CVD FLIP",
                        container = MaterialTheme.colorScheme.primaryContainer,
                        content = MaterialTheme.colorScheme.primary
                    )
                }
                if (kzLabel != null) {
                    OrderflowBadge(
                        text = kzLabel.uppercase(Locale.US),
                        container = colors.amber.copy(alpha = 0.20f),
                        content = colors.amber
                    )
                }
            }

            if (latestSig != null) {
                Text(
                    text = "Entry ${formatOrderflowPrice(BigDecimal.valueOf(latestSig.entryPrice))} · " +
                        "Whale SL ${formatOrderflowPrice(BigDecimal.valueOf(latestSig.stopLoss))} · " +
                        "Psych TP ${formatOrderflowPrice(BigDecimal.valueOf(latestSig.psychologicalTarget))} · " +
                        "Δ ${WhalePivotDeltaFlipEngine.formatSigned(latestSig.prevDelta)}→${WhalePivotDeltaFlipEngine.formatSigned(latestSig.barDelta)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Text(
                    text = "Latest Bar Flow: Δ ${WhalePivotDeltaFlipEngine.formatSigned(latestBar.barDelta)} " +
                        "(${String.format(Locale.US, "%+.0f%%", latestBar.deltaPct)}) · " +
                        "POC ${formatOrderflowPrice(BigDecimal.valueOf(latestBar.pocPrice))}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Session Kill Zones (PDH / PDL / IB / Session VWAP) + Calibrated Manual Row Size
            val kz = analysis.killZones
            if (kz.hasAnyLevel || calibration != null) {
                val kzLine = buildString {
                    kz.pdh?.let { append("PDH ${formatOrderflowPrice(BigDecimal.valueOf(it))}") }
                    kz.pdl?.let {
                        if (isNotEmpty()) append(" · ")
                        append("PDL ${formatOrderflowPrice(BigDecimal.valueOf(it))}")
                    }
                    if (kz.ibHigh != null && kz.ibLow != null) {
                        if (isNotEmpty()) append(" · ")
                        append("IB ${formatOrderflowPrice(BigDecimal.valueOf(kz.ibLow))}–${formatOrderflowPrice(BigDecimal.valueOf(kz.ibHigh))}")
                    }
                    kz.sessionVwap?.let {
                        if (isNotEmpty()) append(" · ")
                        append("VWAP ${formatOrderflowPrice(BigDecimal.valueOf(it))}")
                    }
                    calibration?.let { cal ->
                        if (isNotEmpty()) append(" · ")
                        append("Row ${cal.ticksPerRow}t (${String.format(Locale.US, "%.2f", cal.pointStep)}pt)")
                    }
                }
                Text(
                    text = kzLine,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Multi-market Footprint Execution & 1R Risk summary (Indices, MCX, F&O/Cash Stocks, Crypto, FX)
            optionPlan?.let { opt ->
                val prefix = if (opt.hasOptionOverlay) "Exec Map:" else "Exec:"
                val contractText = if (opt.contractSummary.startsWith(opt.underlying)) {
                    opt.contractSummary
                } else {
                    "${opt.underlying} ${opt.contractSummary}"
                }
                val riskStr = com.example.domain.options.FootprintOptionPlan.formatMetric(
                    opt.expectedOptionLossPoints,
                    opt.unitLabel
                )
                Text(
                    text = "$prefix $contractText (${opt.targetDeltaRangeLabel}) · 1R ~$riskStr" +
                        if (opt.limitOrderOnly) " · LIMIT ONLY" else "",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.amber,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Failed Absorption / Early POC Migration Warning
            analysis.failedAbsorptionWarning?.let { warning ->
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = colors.bearish.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, colors.bearish.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "⚠ $warning",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.bearish,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FootprintBarCard(
    bar: FootprintBar,
    preset: FootprintColorPreset,
    whaleRead: WhaleBarRead? = null
) {
    val colors = LocalTradingColors.current
    val maxLevelVol = bar.maxLevelVolume.coerceAtLeast(1e-6)
    val timeText = Instant.ofEpochMilli(bar.barStartMillis).atZone(IST_ZONE).format(BAR_TIME_FMT)
    val flipColor = when {
        whaleRead?.deltaFlipSide == 1 -> colors.bullish
        whaleRead?.deltaFlipSide == -1 -> colors.bearish
        else -> null
    }
    val whalePrice = whaleRead?.takeIf { it.hasWhaleAggression }?.whaleClusterPrice
    val halfStep = max(bar.priceStep.toDouble() * 0.6, 1e-6)

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (flipColor != null) 1.5.dp else 1.dp,
            color = flipColor?.copy(alpha = 0.7f) ?: colors.border
        ),
        modifier = Modifier.width(158.dp)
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
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (flipColor != null) {
                        Text(
                            text = if (whaleRead?.deltaFlipSide == 1) "▲FLIP" else "▼FLIP",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = flipColor,
                            fontSize = 9.sp
                        )
                    }
                    if (bar.isAggressorEstimated) {
                        Text(
                            text = "EST",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.amber
                        )
                    }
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
                val isWhaleRow = whalePrice != null && abs(price.toDouble() - whalePrice) <= halfStep

                val whaleSide = whaleRead?.whaleSide ?: 0
                val cellBg = when {
                    isWhaleRow && whaleSide == 1 -> colors.bullish.copy(alpha = 0.36f)
                    isWhaleRow && whaleSide == -1 -> colors.bearish.copy(alpha = 0.36f)
                    preset == FootprintColorPreset.DELTA_INTENSITY -> when {
                        levelDelta > 1e-6 -> colors.bullish.copy(alpha = intensity * 0.45f)
                        levelDelta < -1e-6 -> colors.bearish.copy(alpha = intensity * 0.45f)
                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = intensity * 0.65f)
                    }
                    else -> when {
                        ask >= bid * 3.0 && ask > 0.0 -> colors.bullish.copy(alpha = 0.55f)
                        bid >= ask * 3.0 && bid > 0.0 -> colors.bearish.copy(alpha = 0.55f)
                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = intensity * 0.45f)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = cellBg,
                    border = when {
                        isWhaleRow -> BorderStroke(1.2.dp, if (whaleSide == 1) colors.bullish else colors.bearish)
                        isPoc -> BorderStroke(1.dp, colors.amber)
                        else -> null
                    },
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
                            text = if (isWhaleRow) "W ${formatOrderflowPrice(price)}" else formatOrderflowPrice(price),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = if (isPoc || isWhaleRow) FontWeight.Bold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${formatCompactVol(bid)}×${formatCompactVol(ask)}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = if (isPoc || isWhaleRow) FontWeight.Bold else FontWeight.Medium,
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
                val effectiveDelta = if (bar.isAggressorEstimated && abs(bar.delta) < 1e-6 && whaleRead != null) {
                    whaleRead.barDelta
                } else {
                    bar.delta
                }
                val deltaColor = when {
                    effectiveDelta > 0 -> colors.bullish
                    effectiveDelta < 0 -> colors.bearish
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(
                    text = "Δ ${formatSignedVol(effectiveDelta)}",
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
private fun DeltaCvdSection(
    points: List<DeltaCvdPoint>,
    whaleAnalysis: WhalePivotAnalysis = WhalePivotAnalysis.EMPTY
) {
    val colors = LocalTradingColors.current
    val visible = points.takeLast(60)
    val flipByTime = whaleAnalysis.bars
        .filter { it.isDeltaFlip }
        .associateBy { it.timestampMillis }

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
                label = "Delta / CVD Flips",
                value = "${flipByTime.size} / ${whaleAnalysis.cvdFlipCount}",
                valueColor = colors.violet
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
                    val flipBar = flipByTime[pt.barStartMillis]
                    drawRect(
                        color = if (normDelta >= 0f) colors.bullish.copy(alpha = 0.72f) else colors.bearish.copy(alpha = 0.72f),
                        topLeft = Offset(cx - barW * 0.5f, topY),
                        size = Size(barW, barH.coerceAtLeast(1.5f))
                    )
                    if (flipBar != null) {
                        val markerY = if (flipBar.deltaFlipSide > 0) (midY - barH - 6f).coerceAtLeast(6f)
                        else (midY + barH + 6f).coerceAtMost(h - 6f)
                        drawCircle(
                            color = if (flipBar.deltaFlipSide > 0) colors.bullish else colors.bearish,
                            radius = 4.5f,
                            center = Offset(cx, markerY)
                        )
                    }

                    val cvdNorm = ((pt.cvd - minCvd) / cvdSpan).toFloat().coerceIn(0f, 1f)
                    val cvdY = (h * 0.88f) - cvdNorm * (h * 0.76f)
                    if (idx == 0) cvdPath.moveTo(cx, cvdY) else cvdPath.lineTo(cx, cvdY)
                    if (flipBar?.isCvdFlip == true) {
                        drawCircle(
                            color = if (flipBar.cvdFlipSide > 0) colors.bullish else colors.bearish,
                            radius = 6.5f,
                            center = Offset(cx, cvdY),
                            style = Stroke(width = 2.2f)
                        )
                    }
                }

                drawPath(
                    path = cvdPath,
                    color = cvdLineColor,
                    style = Stroke(width = 3f, cap = StrokeCap.Round)
                )
            }
        }

        Text(
            text = "Histogram: Ask − Bid volume • Dots: Delta Flips • Rings on CVD: Rapid Cumulative Delta Flips ($sessionResets session anchor(s)).",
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
