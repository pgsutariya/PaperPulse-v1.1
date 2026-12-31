package com.example.ui.screens.chart

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import com.example.domain.analysis.CvdVwapTrapSnapshot
import com.example.domain.analysis.DoublePocBalanceSnapshot
import com.example.domain.analysis.MultiTfProfileSnapshot
import com.example.domain.analysis.PlaybookTrendChannel
import com.example.domain.analysis.SixLiquidityKind
import com.example.domain.analysis.SixLiquidityMap
import com.example.domain.analysis.SmcPlaybookSnapshot
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Native Compose Canvas renderers for:
 * - [drawSixLiquidityMap]: BSL, SSL, EQH, EQL, Internal & External liquidity rays
 * - [drawSmcPlaybookOverlays]: Swing S/R zones, Parallel Channels + Fibs, Rising/Falling Wedges (5+),
 *   Breaker Blocks (+BB/-BB), IDM/OF/MSS/TRAP markers, and Playbook entry badges
 * - [drawMultiTfProfile]: Right-anchored HTF Volume Profile ladder
 * - [drawDoublePocBalance]: TPO POC == Volume POC balance indicator
 * - [drawCvdVwapTraps]: Bounce trap & dip absorption divergence badges
 */

internal fun DrawScope.drawSixLiquidityMap(
    map: SixLiquidityMap,
    startIdx: Int,
    endIdx: Int,
    chartW: Float,
    topHudH: Float,
    plotBottom: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer
) {
    if (!map.hasData) return
    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
    val dot = PathEffect.dashPathEffect(floatArrayOf(3f, 3f))

    map.levels.forEach { lvl ->
        if (lvl.startIndex >= endIdx) return@forEach
        val yy = yOf(lvl.price)
        if (yy !in topHudH..plotBottom) return@forEach
        val fromX = xOf(max(lvl.startIndex, startIdx)).coerceIn(0f, chartW)
        val toX = lvl.endIndex?.takeIf { it in startIdx until endIdx }?.let { xOf(it) } ?: chartW
        val col = when (lvl.kind) {
            SixLiquidityKind.EXTERNAL -> Color(0xFFE040FB)
            SixLiquidityKind.EQH -> Color(0xFFFF5252)
            SixLiquidityKind.EQL -> Color(0xFF00E676)
            SixLiquidityKind.BSL -> Color(0xFFFF7043)
            SixLiquidityKind.SSL -> Color(0xFF26A69A)
            SixLiquidityKind.INTERNAL -> Color(0xFF38BDF8)
        }
        val stroke = if (lvl.kind == SixLiquidityKind.EXTERNAL) 1.5f else 1.1f
        val effect = when {
            lvl.isSwept -> dot
            lvl.kind == SixLiquidityKind.INTERNAL -> dot
            else -> dash
        }
        drawLine(
            color = col.copy(alpha = if (lvl.isSwept) 0.45f else 0.85f),
            start = Offset(fromX, yy),
            end = Offset(toX, yy),
            strokeWidth = stroke,
            pathEffect = effect
        )
        val status = if (lvl.isSwept) " ✕" else if (lvl.touchCount >= 2) "×${lvl.touchCount}" else ""
        val lbl = "${lvl.kind.shortLabel}$status"
        drawTvLabel(
            tm = tm,
            text = lbl,
            x = (fromX + 3f).coerceIn(2f, (chartW - 54f).coerceAtLeast(2f)),
            y = (if (lvl.isAboveRangeOrPrice) yy - 12f else yy + 2f).coerceIn(topHudH, plotBottom - 12f),
            fg = col,
            bg = Color(0xBB0B1220)
        )
        lvl.sweepIndex?.takeIf { it in startIdx until endIdx }?.let { sIdx ->
            drawCircle(col, radius = 3.6f, center = Offset(xOf(sIdx), yy))
        }
    }
}

internal fun DrawScope.drawSmcPlaybookOverlays(
    snap: SmcPlaybookSnapshot,
    startIdx: Int,
    endIdx: Int,
    barW: Float,
    chartW: Float,
    topHudH: Float,
    plotBottom: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer
) {
    if (!snap.hasData) return
    val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))

    // 1. Swing S/R Zones
    snap.swingZones.takeLast(6).forEach { z ->
        if (z.index >= endIdx) return@forEach
        val x0 = xOf(max(z.index, startIdx)).coerceIn(0f, chartW)
        val yT = yOf(z.zoneHigh).coerceIn(topHudH, plotBottom)
        val yB = yOf(z.zoneLow).coerceIn(yT + 1f, plotBottom)
        val col = if (z.isHigh) Color(0xFFFF5252) else Color(0xFF22C55E)
        drawRect(col.copy(alpha = 0.08f), Offset(x0, yT), Size((chartW - x0).coerceAtLeast(1f), (yB - yT).coerceAtLeast(2f)))
        if (z.index in startIdx until endIdx) {
            drawCircle(col, radius = 3.2f, center = Offset(xOf(z.index), yOf(z.price).coerceIn(topHudH, plotBottom)))
        }
    }

    // 1b. Line-chart close-price S/R cluster levels
    snap.lineChartSrLevels.forEach { lvl ->
        val ly = yOf(lvl.price)
        if (ly in topHudH..plotBottom) {
            val col = if (lvl.isResistanceBias) Color(0xFFFB7185) else Color(0xFF38BDF8)
            drawLine(col.copy(alpha = 0.65f), Offset(0f, ly), Offset(chartW, ly), strokeWidth = 1.2f, pathEffect = dash)
            drawTvLabel(tm, "LINE S/R ×${lvl.touchCount}", 6f, (ly - 11f).coerceAtLeast(topHudH), col, Color(0xCC0B1220))
        }
    }

    // 2. Parallel Channel or Rising/Falling Wedge
    val drawTrendStructure: (PlaybookTrendChannel, Boolean) -> Unit = { ch, isWedge ->
        val sX = xOf(ch.startIndex.coerceIn(startIdx, max(startIdx, endIdx - 1)))
        val eX = xOf(ch.endIndex.coerceIn(startIdx, max(startIdx, endIdx - 1))).coerceAtLeast(sX + 8f)
        val uCol = if (isWedge) Color(0xFFFF9100) else Color(0xFFEF5350)
        val lCol = if (isWedge) Color(0xFF00E5FF) else Color(0xFF26A69A)
        drawLine(uCol.copy(alpha = 0.85f), Offset(sX, yOf(ch.upperStartPrice)), Offset(eX, yOf(ch.upperEndPrice)), strokeWidth = 1.6f)
        drawLine(lCol.copy(alpha = 0.85f), Offset(sX, yOf(ch.lowerStartPrice)), Offset(eX, yOf(ch.lowerEndPrice)), strokeWidth = 1.6f)
        val tag = if (isWedge) {
            "${if (ch.isAscending) "RISING" else "FALLING"} WEDGE (${ch.touchCount}t)"
        } else {
            "${if (ch.isAscending) "ASC" else "DESC"} CH (${ch.touchCount}t)"
        }
        drawTvLabel(tm, tag, sX.coerceIn(4f, (chartW - 110f).coerceAtLeast(4f)), yOf(ch.upperStartPrice).coerceIn(topHudH + 2f, plotBottom - 14f) - 12f, uCol, Color(0xCC0B1220))
        ch.measuredMoveTarget?.let { tgt ->
            val ty = yOf(tgt)
            if (ty in topHudH..plotBottom) {
                drawLine(Color(0xFFFFD54F).copy(alpha = 0.8f), Offset(eX - 24f, ty), Offset(chartW, ty), strokeWidth = 1.2f, pathEffect = dash)
                drawTvLabel(tm, "WEDGE TGT", (chartW - 60f).coerceAtLeast(4f), ty - 12f, Color(0xFFFFD54F), Color(0xCC0B1220))
            }
        }
        // Subtle Fib levels for channel pullbacks
        if (!isWedge) {
            ch.fibLevels.filter { it.first in setOf("0.382", "0.5", "0.618", "-0.618") }.forEach { (lbl, px) ->
                val fy = yOf(px)
                if (fy in topHudH..plotBottom) {
                    drawLine(Color(0xFF94A3B8).copy(alpha = 0.35f), Offset(eX - 40f, fy), Offset(chartW, fy), strokeWidth = 0.9f, pathEffect = dash)
                    drawTvLabel(tm, lbl, (chartW - 34f).coerceAtLeast(4f), fy - 10f, Color(0xFFCBD5E1), Color(0x990B1220))
                }
            }
        }
    }
    snap.channel?.let { drawTrendStructure(it, false) }
    snap.wedge?.let { drawTrendStructure(it, true) }

    // 3. Breaker Blocks (+BB / -BB)
    snap.breakers.forEach { bb ->
        if (bb.startIndex >= endIdx) return@forEach
        val leftX = xOf(max(bb.flipIndex, startIdx)) - barW * 0.4f
        val yT = yOf(bb.high).coerceIn(topHudH, plotBottom)
        val yB = yOf(bb.low).coerceIn(yT + 2f, plotBottom)
        val col = if (bb.isBullish) Color(0xFF00E676) else Color(0xFFE040FB)
        drawRect(col.copy(alpha = 0.14f), Offset(leftX, yT), Size((chartW - leftX).coerceAtLeast(8f), (yB - yT).coerceAtLeast(3f)))
        drawRect(col.copy(alpha = 0.72f), Offset(leftX, yT), Size((chartW - leftX).coerceAtLeast(8f), (yB - yT).coerceAtLeast(3f)), style = Stroke(1.0f, pathEffect = dash))
        drawTvLabel(tm, if (bb.isBullish) "+BB" else "-BB", leftX + 2f, yT, col, Color(0xCC0B1220))
    }

    // 4. IDM / OF / MSS / TRAP markers
    snap.markers.forEach { m ->
        if (m.index !in startIdx until endIdx) return@forEach
        val mx = xOf(m.index)
        val my = yOf(m.price).coerceIn(topHudH + 8f, plotBottom - 12f)
        val col = when (m.label) {
            "IDM" -> Color(0xFFFFD54F)
            "TRAP" -> Color(0xFFFF5252)
            "MSS" -> Color(0xFF00E5FF)
            else -> Color(0xFFCBD5E1)
        }
        drawCircle(col, radius = 3.0f, center = Offset(mx, my))
        drawTvLabel(tm, m.label, (mx - 12f).coerceIn(2f, (chartW - 36f).coerceAtLeast(2f)), if (m.isBullish) my + 4f else my - 14f, col, Color(0xCC0B1220))
    }

    // 5. Top playbook signals (entry + SL/T1/PDH-PDL TP badge for latest)
    snap.signals.take(3).forEachIndexed { idx, sig ->
        if (sig.index !in startIdx until endIdx) return@forEachIndexed
        val sx = xOf(sig.index)
        val sy = yOf(sig.entryPrice).coerceIn(topHudH + 10f, plotBottom - 14f)
        val col = if (sig.isLong) Color(0xFF00E676) else Color(0xFFFF2D55)
        val rebalTag = if (sig.immediateRebalance) " IR" else ""
        drawTvLabel(
            tm,
            "${sig.kind.shortLabel} ${sig.grade}$rebalTag",
            (sx - 24f).coerceIn(4f, (chartW - 86f).coerceAtLeast(4f)),
            if (sig.isLong) sy + 8f else sy - 18f,
            Color.Black,
            col.copy(alpha = 0.92f)
        )
        if (idx == 0) {
            val slY = yOf(sig.stopLoss)
            val t1Y = yOf(sig.target1)
            if (slY in topHudH..plotBottom) drawLine(Color(0xFFEF5350).copy(alpha = 0.7f), Offset(sx, slY), Offset(chartW, slY), 1.0f, pathEffect = dash)
            if (t1Y in topHudH..plotBottom) drawLine(Color(0xFF26A69A).copy(alpha = 0.7f), Offset(sx, t1Y), Offset(chartW, t1Y), 1.0f, pathEffect = dash)
            sig.sessionTpPrice?.let { tp ->
                val tpY = yOf(tp)
                if (tpY in topHudH..plotBottom) {
                    drawLine(Color(0xFF00E5FF).copy(alpha = 0.8f), Offset(sx, tpY), Offset(chartW, tpY), 1.2f, pathEffect = dash)
                    drawTvLabel(tm, sig.sessionTpLabel ?: "SESS TP", (chartW - 56f).coerceAtLeast(4f), (tpY - 12f).coerceAtLeast(topHudH), Color(0xFF00E5FF), Color(0xCC0B1220))
                }
            }
        }
    }
}

internal fun DrawScope.drawMultiTfProfile(
    profile: MultiTfProfileSnapshot,
    chartW: Float,
    topHudH: Float,
    plotBottom: Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer
) {
    if (!profile.hasData) return
    val maxW = (chartW * 0.14f).coerceIn(22f, 74f)
    val maxV = profile.maxVolume.coerceAtLeast(1e-6)
    val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 3f))

    profile.bins.forEach { b ->
        val rawT = yOf(b.priceHigh)
        val rawB = yOf(b.priceLow)
        val yT = max(topHudH, min(rawT, rawB))
        val yB = min(plotBottom, max(rawT, rawB))
        val h = (yB - yT - 0.8f).coerceAtLeast(1.2f)
        if (yB <= topHudH || yT >= plotBottom) return@forEach
        val len = ((b.volume / maxV) * maxW).toFloat().coerceAtLeast(1.5f)
        val col = when {
            b.isPoc -> Color(0xFFFF6D00).copy(alpha = 0.86f)
            b.inValueArea -> Color(0xFFA855F7).copy(alpha = 0.40f)
            else -> Color(0xFF94A3B8).copy(alpha = 0.22f)
        }
        drawRect(col, Offset(chartW - len, yT), Size(len, h))
    }

    val pocY = yOf(profile.pocPrice)
    if (pocY in topHudH..plotBottom) {
        drawLine(Color(0xFFFF6D00).copy(alpha = 0.85f), Offset(chartW - maxW - 28f, pocY), Offset(chartW, pocY), 1.3f, pathEffect = dash)
        drawTvLabel(tm, "${profile.htfLabel} POC", (chartW - maxW - 50f).coerceAtLeast(4f), (pocY - 12f).coerceAtLeast(topHudH), Color(0xFFFFB74D), Color(0xCC0B1220))
    }
}

internal fun DrawScope.drawDoublePocBalance(
    snap: DoublePocBalanceSnapshot,
    chartW: Float,
    topHudH: Float,
    plotBottom: Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer
) {
    if (!snap.hasData) return
    val by = yOf(snap.balancePrice)
    if (by !in topHudH..plotBottom) return
    val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 4f))
    val col = if (snap.isDoublePoc) Color(0xFFFFEA00) else Color(0xFF94A3B8)
    if (snap.isDoublePoc) {
        drawLine(col.copy(alpha = 0.85f), Offset(0f, by), Offset(chartW, by), strokeWidth = 1.6f, pathEffect = dash)
    }
    val txt = if (snap.isDoublePoc) {
        "2×POC BAL (TPO≈VOL)"
    } else {
        "Split POC ${String.format(Locale.US, "%.2f%%", snap.distancePct)}"
    }
    drawTvLabel(
        tm = tm,
        text = txt,
        x = (chartW * 0.5f - 58f).coerceIn(6f, (chartW - 128f).coerceAtLeast(6f)),
        y = (by - 14f).coerceIn(topHudH + 2f, plotBottom - 14f),
        fg = if (snap.isDoublePoc) Color.Black else Color(0xFFE2E8F0),
        bg = if (snap.isDoublePoc) Color(0xEEFFEA00) else Color(0xCC0F172A)
    )
}

internal fun DrawScope.drawCvdVwapTraps(
    snap: CvdVwapTrapSnapshot,
    startIdx: Int,
    endIdx: Int,
    chartW: Float,
    topHudH: Float,
    plotBottom: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer
) {
    if (!snap.hasData) return
    snap.signals.forEach { sig ->
        if (sig.index !in startIdx until endIdx) return@forEach
        val sx = xOf(sig.index)
        val sy = yOf(sig.price).coerceIn(topHudH + 8f, plotBottom - 12f)
        val col = if (sig.kind.isBullish) Color(0xFF00E5FF) else Color(0xFFFF5252)
        drawCircle(col.copy(alpha = 0.28f), radius = 8f, center = Offset(sx, sy))
        drawCircle(col, radius = 3.8f, center = Offset(sx, sy), style = Stroke(1.3f))
        val tag = "${sig.kind.shortLabel}${if (sig.isEstimated) "·E" else ""}"
        drawTvLabel(
            tm = tm,
            text = tag,
            x = (sx - 22f).coerceIn(2f, (chartW - 56f).coerceAtLeast(2f)),
            y = if (sig.kind.isBullish) (sy + 8f).coerceAtMost(plotBottom - 12f) else (sy - 18f).coerceAtLeast(topHudH + 2f),
            fg = Color.Black,
            bg = col.copy(alpha = 0.92f)
        )
    }
}
