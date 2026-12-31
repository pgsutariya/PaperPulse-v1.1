package com.example.ui.screens.signals

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.screener.RrgQuadrant
import com.example.domain.screener.SectorRotationRow
import com.example.domain.screener.SectorRotationSnapshot
import com.example.ui.theme.LocalTradingColors
import java.util.Locale
import kotlin.math.abs

private enum class RotationSubMode(val label: String) {
    RRG("RRG"),
    MONEY_FLOW("Money Flow"),
    BREADTH("Breadth"),
    RETURNS("Returns Grid")
}

/**
 * Clean, native read-only Sector Rotation workspace featuring:
 * - RRG 4-quadrant scatter Canvas with historical tail trails
 * - Animated Money Flow Sankey stream Canvas (Sectors → Net Bar → Top In/Out Stocks)
 * - Sector Breadth (% above 20 / 50 / 200 DMA) with 1-Month Rank Shift badge
 * - Group Performance Returns Grid (1D / 1W / 1M / 3M / 6M / YTD / 1Y medians)
 */
@Composable
internal fun SectorRotationPane(
    snapshot: SectorRotationSnapshot,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    var mode by rememberSaveable { mutableStateOf(RotationSubMode.RRG) }
    var selectedDma by rememberSaveable { mutableIntStateOf(50) }
    var selectedQuadrant by rememberSaveable { mutableStateOf<RrgQuadrant?>(null) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("sector_rotation_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "rotation_mode_bar") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RotationSubMode.entries.forEach { m ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { mode = m },
                            label = { Text(m.label) },
                            modifier = Modifier.testTag("rotation_mode_${m.name.lowercase(Locale.ENGLISH)}")
                        )
                    }
                }
                Text(
                    text = if (snapshot.hasBenchmarkRs) {
                        "Read-only vs Nifty 50 • ${snapshot.sectors.size} sectors from loaded universe"
                    } else {
                        "Read-only vs universe median (Nifty 50 offline) • ${snapshot.sectors.size} sectors"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (snapshot.sectors.isEmpty()) {
            item(key = "rotation_empty") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "No sector data available yet. Wait for daily OHLCV refresh or import fundamentals CSV in Screener.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            when (mode) {
                RotationSubMode.RRG -> {
                    item(key = "rrg_canvas") {
                        RrgQuadrantCard(
                            sectors = snapshot.sectors,
                            selectedQuadrant = selectedQuadrant,
                            onSelectQuadrant = { q ->
                                selectedQuadrant = if (selectedQuadrant == q) null else q
                            }
                        )
                    }
                    val filtered = snapshot.sectors.filter {
                        selectedQuadrant == null || it.quadrant == selectedQuadrant
                    }
                    items(filtered, key = { "rrg_${it.sector}" }) { row ->
                        RrgSectorRowCard(row)
                    }
                }

                RotationSubMode.MONEY_FLOW -> {
                    item(key = "flow_summary") {
                        MoneyFlowSankeyCard(snapshot)
                    }
                    items(
                        snapshot.sectors.sortedByDescending { it.netFlowCr },
                        key = { "flow_${it.sector}" }
                    ) { row ->
                        SectorFlowBarCard(row)
                    }
                }

                RotationSubMode.BREADTH -> {
                    item(key = "breadth_dma_toggle") {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(20, 50, 200).forEach { dma ->
                                FilterChip(
                                    selected = selectedDma == dma,
                                    onClick = { selectedDma = dma },
                                    label = { Text("$dma DMA") },
                                    modifier = Modifier.testTag("breadth_dma_$dma")
                                )
                            }
                        }
                    }
                    items(
                        snapshot.sectors.sortedByDescending { it.breadthPct(selectedDma) },
                        key = { "br_${it.sector}" }
                    ) { row ->
                        SectorBreadthRowCard(row, selectedDma)
                    }
                }

                RotationSubMode.RETURNS -> {
                    items(
                        snapshot.sectors.sortedByDescending { it.m3MedianPct ?: -999.0 },
                        key = { "ret_${it.sector}" }
                    ) { row ->
                        SectorReturnsGridCard(row)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun RrgQuadrantCard(
    sectors: List<SectorRotationRow>,
    selectedQuadrant: RrgQuadrant?,
    onSelectQuadrant: (RrgQuadrant) -> Unit
) {
    val colors = LocalTradingColors.current
    val leadColor = colors.bullish
    val impColor = MaterialTheme.colorScheme.primary
    val weakColor = colors.amber
    val lagColor = colors.bearish
    val axisColor = MaterialTheme.colorScheme.outlineVariant

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Relative Rotation Graph (RS-Ratio vs 1M Momentum)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Centered at 100 • Tails trace 2M → 1M → Now trajectory",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(230.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val cx = w / 2f
                    val cy = h / 2f

                    drawRect(impColor.copy(alpha = 0.06f), Offset(0f, 0f), Size(cx, cy))
                    drawRect(leadColor.copy(alpha = 0.09f), Offset(cx, 0f), Size(cx, cy))
                    drawRect(lagColor.copy(alpha = 0.07f), Offset(0f, cy), Size(cx, cy))
                    drawRect(weakColor.copy(alpha = 0.08f), Offset(cx, cy), Size(cx, cy))

                    drawLine(axisColor, Offset(cx, 0f), Offset(cx, h), strokeWidth = 2f)
                    drawLine(axisColor, Offset(0f, cy), Offset(w, cy), strokeWidth = 2f)

                    val maxXDev = sectors.flatMap { it.trail + (it.rsRatio to it.rsMomentum) }
                        .maxOfOrNull { abs(it.first - 100.0) }?.coerceAtLeast(8.0) ?: 10.0
                    val maxYDev = sectors.flatMap { it.trail + (it.rsRatio to it.rsMomentum) }
                        .maxOfOrNull { abs(it.second - 100.0) }?.coerceAtLeast(6.0) ?: 8.0

                    fun toPoint(rx: Double, ry: Double): Offset {
                        val nx = ((rx - 100.0) / (maxXDev * 1.15)).toFloat().coerceIn(-0.92f, 0.92f)
                        val ny = ((ry - 100.0) / (maxYDev * 1.15)).toFloat().coerceIn(-0.92f, 0.92f)
                        return Offset(cx + nx * (w / 2f), cy - ny * (h / 2f))
                    }

                    sectors.forEach { s ->
                        val dotColor = when (s.quadrant) {
                            RrgQuadrant.LEADING -> leadColor
                            RrgQuadrant.IMPROVING -> impColor
                            RrgQuadrant.WEAKENING -> weakColor
                            RrgQuadrant.LAGGING -> lagColor
                        }
                        val dimmed = selectedQuadrant != null && s.quadrant != selectedQuadrant
                        val alpha = if (dimmed) 0.22f else 0.92f

                        // Draw historical trail
                        if (s.trail.size >= 2) {
                            val trailPath = Path()
                            s.trail.forEachIndexed { idx, (tx, ty) ->
                                val pt = toPoint(tx, ty)
                                if (idx == 0) trailPath.moveTo(pt.x, pt.y) else trailPath.lineTo(pt.x, pt.y)
                            }
                            drawPath(trailPath, color = dotColor.copy(alpha = alpha * 0.55f), style = Stroke(width = 2.5f))
                            s.trail.dropLast(1).forEach { (tx, ty) ->
                                drawCircle(dotColor.copy(alpha = alpha * 0.45f), radius = 4f, center = toPoint(tx, ty))
                            }
                        }

                        val head = toPoint(s.rsRatio, s.rsMomentum)
                        val r = if (dimmed) 8f else 12f
                        val diamond = Path().apply {
                            moveTo(head.x, head.y - r)
                            lineTo(head.x + r, head.y)
                            lineTo(head.x, head.y + r)
                            lineTo(head.x - r, head.y)
                            close()
                        }
                        drawPath(diamond, color = dotColor.copy(alpha = alpha))
                    }
                }
                Text("Improving", style = MaterialTheme.typography.labelSmall, color = impColor, modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
                Text("Leading", style = MaterialTheme.typography.labelSmall, color = leadColor, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
                Text("Lagging", style = MaterialTheme.typography.labelSmall, color = lagColor, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
                Text("Weakening", style = MaterialTheme.typography.labelSmall, color = weakColor, modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp))
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RrgQuadrant.entries.forEach { q ->
                    val count = sectors.count { it.quadrant == q }
                    FilterChip(
                        selected = selectedQuadrant == q,
                        onClick = { onSelectQuadrant(q) },
                        label = { Text("${q.label} ($count)") }
                    )
                }
            }
        }
    }
}

@Composable
private fun RrgSectorRowCard(row: SectorRotationRow) {
    val colors = LocalTradingColors.current
    val (qBg, qFg) = when (row.quadrant) {
        RrgQuadrant.LEADING -> colors.bullishContainer to colors.bullish
        RrgQuadrant.IMPROVING -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.primary
        RrgQuadrant.WEAKENING -> colors.amberContainer to colors.amber
        RrgQuadrant.LAGGING -> colors.bearishContainer to colors.bearish
    }
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "#${row.rank} ${row.sector}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    RankShiftBadge(row.prevRank1m, row.rank)
                    Surface(shape = RoundedCornerShape(5.dp), color = qBg) {
                        Text(
                            row.quadrant.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = qFg,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    "Theme ${row.compositeScore} • 1M ${fmtPct(row.m1MedianPct)} • 3M ${fmtPct(row.m3MedianPct)} • Persist ${row.persistPct}%",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(shape = RoundedCornerShape(6.dp), color = qBg) {
                Text(
                    "RS ${row.rsScore}",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = qFg,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun RankShiftBadge(prevRank: Int?, currentRank: Int) {
    if (prevRank == null || prevRank == currentRank) return
    val colors = LocalTradingColors.current
    val improved = prevRank > currentRank
    val bg = if (improved) colors.bullishContainer else colors.bearishContainer
    val fg = if (improved) colors.bullish else colors.bearish
    Surface(shape = RoundedCornerShape(5.dp), color = bg) {
        Text(
            "$prevRank → $currentRank",
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = fg,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

@Composable
private fun MoneyFlowSankeyCard(snapshot: SectorRotationSnapshot) {
    val colors = LocalTradingColors.current
    val bull = colors.bullish
    val bear = colors.bearish
    val transition = rememberInfiniteTransition(label = "flow_particles")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "flow_phase"
    )

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Money Flow Stream (Turnover-Weighted)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            if (!snapshot.hasVolumeFlow) {
                Text(
                    "No volume bars available yet for turnover estimates.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("Money In", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("₹${fmtCr(snapshot.totalInflowCr)}", style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = bull)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Money Out", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("₹${fmtCr(snapshot.totalOutflowCr)}", style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = bear)
                    }
                }

                // 3-column animated dot-stream Sankey diagram (Sectors → Center Bar → In/Out Stocks)
                val topSectors = snapshot.sectors.take(5)
                val inTotal = snapshot.totalInflowCr.coerceAtLeast(1.0)
                val outTotal = snapshot.totalOutflowCr.coerceAtLeast(1.0)
                val inRatio = (inTotal / (inTotal + outTotal)).toFloat().coerceIn(0.15f, 0.85f)

                Canvas(modifier = Modifier.fillMaxWidth().height(110.dp)) {
                    val w = size.width
                    val h = size.height
                    val midX = w / 2f
                    val barW = 14f
                    val inBarH = h * inRatio
                    val outBarH = h - inBarH

                    // Center flow bar
                    drawRect(bull, Offset(midX - barW / 2f, 0f), Size(barW, inBarH - 2f))
                    drawRect(bear, Offset(midX - barW / 2f, inBarH + 2f), Size(barW, outBarH - 2f))

                    // Left sector streams → center bar
                    val count = topSectors.size.coerceAtLeast(1)
                    topSectors.forEachIndexed { idx, s ->
                        val sy = ((idx + 0.5f) / count) * h
                        val netPos = s.netFlowCr >= 0.0
                        val targetY = if (netPos) inBarH * 0.5f else inBarH + outBarH * 0.5f
                        val c = if (netPos) bull else bear
                        val path = Path().apply {
                            moveTo(6f, sy)
                            cubicTo(w * 0.25f, sy, w * 0.25f, targetY, midX - barW / 2f, targetY)
                        }
                        drawPath(path, color = c.copy(alpha = 0.25f), style = Stroke(width = 4f))
                        // Animated dot along cubic path
                        val t = (phase + idx * 0.19f) % 1f
                        val dx = 6f + (midX - barW / 2f - 6f) * t
                        val dy = sy + (targetY - sy) * (t * t * (3f - 2f * t))
                        drawCircle(c, radius = 5f, center = Offset(dx, dy))
                    }

                    // Center bar → right top movers
                    val rightTargets = listOf(
                        (inBarH * 0.3f) to bull,
                        (inBarH * 0.7f) to bull,
                        (inBarH + outBarH * 0.3f) to bear,
                        (inBarH + outBarH * 0.7f) to bear
                    )
                    rightTargets.forEachIndexed { idx, (ry, c) ->
                        val startY = if (c == bull) inBarH * 0.5f else inBarH + outBarH * 0.5f
                        val path = Path().apply {
                            moveTo(midX + barW / 2f, startY)
                            cubicTo(w * 0.75f, startY, w * 0.75f, ry, w - 6f, ry)
                        }
                        drawPath(path, color = c.copy(alpha = 0.25f), style = Stroke(width = 4f))
                        val t = (phase + idx * 0.25f) % 1f
                        val dx = (midX + barW / 2f) + (w - 6f - midX - barW / 2f) * t
                        val dy = startY + (ry - startY) * (t * t * (3f - 2f * t))
                        drawCircle(c, radius = 5f, center = Offset(dx, dy))
                    }
                }

                if (snapshot.topInflows.isNotEmpty()) {
                    Text(
                        "Top In: ${snapshot.topInflows.take(4).joinToString(" • ") { "${it.symbol} ₹${fmtCr(it.turnoverCr)}" }}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = bull
                    )
                }
                if (snapshot.topOutflows.isNotEmpty()) {
                    Text(
                        "Top Out: ${snapshot.topOutflows.take(4).joinToString(" • ") { "${it.symbol} ₹${fmtCr(it.turnoverCr)}" }}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = bear
                    )
                }
            }
        }
    }
}

@Composable
private fun SectorFlowBarCard(row: SectorRotationRow) {
    val colors = LocalTradingColors.current
    val total = (row.inflowCr + row.outflowCr).coerceAtLeast(1.0)
    val inFrac = (row.inflowCr / total).toFloat().coerceIn(0f, 1f)
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(row.sector, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text(
                    "In ₹${fmtCr(row.inflowCr)} / Out ₹${fmtCr(row.outflowCr)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(modifier = Modifier.fillMaxWidth().height(8.dp)) {
                Box(modifier = Modifier.weight(inFrac.coerceAtLeast(0.01f)).fillMaxSize().background(colors.bullish, RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp)))
                Box(modifier = Modifier.weight((1f - inFrac).coerceAtLeast(0.01f)).fillMaxSize().background(colors.bearish, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
            }
        }
    }
}

@Composable
private fun SectorBreadthRowCard(row: SectorRotationRow, dma: Int) {
    val colors = LocalTradingColors.current
    val pct = row.breadthPct(dma)
    val (c, t) = row.breadthRatio(dma)
    val barColor = when {
        pct >= 60 -> colors.bullish
        pct >= 40 -> colors.amber
        else -> colors.bearish
    }
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(row.sector, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    RankShiftBadge(row.prevRank1m, row.rank)
                }
                Text(
                    if (t > 0) "$pct% ($c/$t)" else "No data",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = barColor
                )
            }
            LinearProgressIndicator(
                progress = { if (t > 0) pct / 100f else 0f },
                color = barColor,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().height(8.dp)
            )
        }
    }
}

@Composable
private fun SectorReturnsGridCard(row: SectorRotationRow) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(row.sector, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Text("${row.stockCount} stocks • Score ${row.compositeScore}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                ReturnCell("1D", row.d1MedianPct)
                ReturnCell("1W", row.w1MedianPct)
                ReturnCell("1M", row.m1MedianPct)
                ReturnCell("3M", row.m3MedianPct)
                ReturnCell("6M", row.m6MedianPct)
                ReturnCell("YTD", row.ytdMedianPct)
                ReturnCell("1Y", row.y1MedianPct)
            }
        }
    }
}

@Composable
private fun ReturnCell(label: String, value: Double?) {
    val colors = LocalTradingColors.current
    val fg = when {
        value == null -> MaterialTheme.colorScheme.onSurfaceVariant
        value >= 0.0 -> colors.bullish
        else -> colors.bearish
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(fmtPct(value), style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = fg)
    }
}

private fun fmtPct(v: Double?): String {
    if (v == null) return "—"
    val sign = if (v >= 0.0) "+" else ""
    return "$sign${String.format(Locale.ENGLISH, "%.1f%%", v)}"
}

private fun fmtCr(v: Double): String =
    when {
        v >= 1000.0 -> String.format(Locale.ENGLISH, "%.0f Cr", v)
        v >= 10.0 -> String.format(Locale.ENGLISH, "%.1f Cr", v)
        else -> String.format(Locale.ENGLISH, "%.2f Cr", v)
    }
