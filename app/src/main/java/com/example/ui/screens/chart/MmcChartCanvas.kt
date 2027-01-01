package com.example.ui.screens.chart

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import com.example.domain.analysis.MmcChartOverlaySnapshot
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Native Compose Canvas renderer for the complete MMC (Mirror Market Concept) indicator.
 * Draws:
 * - Range & Time consolidation box
 * - Insider Supply & Demand (Order Block) box
 * - Gapism (unfilled gap/FVG) & Inverse Gapism (IFVG flipped polarity) boxes
 * - QFL (Quantity Following Line) horizontal base ray
 * - Wick Line 50% Consequent Encroachment & extreme line
 * - Structural markers: Mirror Logic, ROS, FM & BMS, Spring Trap + CCP, Advanced Volume (VSA)
 * - Active Trade Box with shaded Risk (Entry → Orig SL), Reward (Entry → T1/T2/T3), and Trail SL
 */
internal fun DrawScope.drawMmcConceptsOverlay(
    snap: MmcChartOverlaySnapshot,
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
    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
    val dot = PathEffect.dashPathEffect(floatArrayOf(3f, 3f))
    val labelBg = Color(0xCC0B1220)

    fun clampY(p: Double): Float = yOf(p).coerceIn(topHudH, plotBottom)
    fun fmt(p: Double): String =
        if (abs(p) >= 100.0) String.format(Locale.US, "%.2f", p)
        else String.format(Locale.US, "%.4f", p)

    // 1. Range & Time consolidation box
    snap.rangeBox?.let { r ->
        if (r.startIndex < endIdx) {
            val x0 = xOf(max(r.startIndex, startIdx)).coerceIn(0f, chartW)
            val x1 = xOf(min(r.endIndex, endIdx - 1)).coerceIn(x0 + 4f, chartW)
            val yT = clampY(r.high)
            val yB = clampY(r.low)
            val col = if (r.isBullish) Color(0xFF38BDF8) else Color(0xFF94A3B8)
            drawRect(col.copy(alpha = 0.06f), Offset(x0, min(yT, yB)), Size((x1 - x0).coerceAtLeast(2f), abs(yB - yT).coerceAtLeast(2f)))
            drawRect(col.copy(alpha = 0.45f), Offset(x0, min(yT, yB)), Size((x1 - x0).coerceAtLeast(2f), abs(yB - yT).coerceAtLeast(2f)), style = Stroke(1f, pathEffect = dot))
            drawTvLabel(tm, r.label, (x0 + 2f).coerceIn(2f, (chartW - 76f).coerceAtLeast(2f)), (min(yT, yB) + 2f).coerceIn(topHudH, plotBottom - 12f), col, labelBg)
        }
    }

    // 2. Insider Supply & Demand (Order Block)
    snap.insiderZone?.let { ob ->
        if (ob.startIndex < endIdx) {
            val x0 = xOf(max(ob.startIndex, startIdx)).coerceIn(0f, chartW)
            val yT = clampY(ob.high)
            val yB = clampY(ob.low)
            val col = if (ob.isBullish) Color(0xFF22C55E) else Color(0xFFEF4444)
            drawRect(col.copy(alpha = 0.14f), Offset(x0, min(yT, yB)), Size((chartW - x0).coerceAtLeast(2f), abs(yB - yT).coerceAtLeast(2f)))
            drawLine(col.copy(alpha = 0.7f), Offset(x0, min(yT, yB)), Offset(chartW, min(yT, yB)), strokeWidth = 1f)
            drawTvLabel(tm, ob.label, (x0 + 3f).coerceIn(2f, (chartW - 86f).coerceAtLeast(2f)), (min(yT, yB) + 1f).coerceIn(topHudH, plotBottom - 12f), col, labelBg)
        }
    }

    // 3. Gapism (unfilled gap/FVG)
    snap.gapismZone?.let { g ->
        if (g.startIndex < endIdx) {
            val x0 = xOf(max(g.startIndex, startIdx)).coerceIn(0f, chartW)
            val yT = clampY(g.high)
            val yB = clampY(g.low)
            val col = Color(0xFFF59E0B)
            drawRect(col.copy(alpha = 0.16f), Offset(x0, min(yT, yB)), Size((chartW - x0).coerceAtLeast(2f), abs(yB - yT).coerceAtLeast(2f)))
            drawRect(col.copy(alpha = 0.65f), Offset(x0, min(yT, yB)), Size((chartW - x0).coerceAtLeast(2f), abs(yB - yT).coerceAtLeast(2f)), style = Stroke(1f, pathEffect = dash))
            drawTvLabel(tm, "GAPISM: ${g.label}", (x0 + 3f).coerceIn(2f, (chartW - 108f).coerceAtLeast(2f)), (min(yT, yB) - 12f).coerceIn(topHudH, plotBottom - 12f), col, labelBg)
        }
    }

    // 4. Inverse Gapism (IFVG flipped polarity)
    snap.inverseGapismZone?.let { inv ->
        if (inv.startIndex < endIdx) {
            val x0 = xOf(max(inv.startIndex, startIdx)).coerceIn(0f, chartW)
            val yT = clampY(inv.high)
            val yB = clampY(inv.low)
            val col = Color(0xFFA855F7)
            drawRect(col.copy(alpha = 0.22f), Offset(x0, min(yT, yB)), Size((chartW - x0).coerceAtLeast(2f), abs(yB - yT).coerceAtLeast(2f)))
            drawRect(col.copy(alpha = 0.9f), Offset(x0, min(yT, yB)), Size((chartW - x0).coerceAtLeast(2f), abs(yB - yT).coerceAtLeast(2f)), style = Stroke(1.3f, pathEffect = dash))
            drawTvLabel(tm, inv.label, (x0 + 3f).coerceIn(2f, (chartW - 96f).coerceAtLeast(2f)), (max(yT, yB) + 2f).coerceIn(topHudH, plotBottom - 12f), col, labelBg)
        }
    }

    // 5. QFL (Quantity Following Line)
    snap.qflLevel?.let { qfl ->
        val y = yOf(qfl)
        if (y in topHudH..plotBottom) {
            val x0 = xOf(max(snap.qflStartIndex, startIdx)).coerceIn(0f, chartW)
            val col = Color(0xFF00E5FF)
            drawLine(col.copy(alpha = 0.9f), Offset(x0, y), Offset(chartW, y), strokeWidth = 1.6f)
            drawTvLabel(tm, "QFL ${fmt(qfl)}", (x0 + 3f).coerceIn(2f, (chartW - 76f).coerceAtLeast(2f)), (y - 12f).coerceIn(topHudH, plotBottom - 12f), col, labelBg)
        }
    }

    // 6. Wick Line 50% CE & Extreme
    snap.wickLine50?.let { w50 ->
        val y = yOf(w50)
        if (y in topHudH..plotBottom) {
            val x0 = xOf(max(snap.wickStartIndex, startIdx)).coerceIn(0f, chartW)
            val col = Color(0xFFE2E8F0)
            drawLine(col.copy(alpha = 0.85f), Offset(x0, y), Offset(chartW, y), strokeWidth = 1.1f, pathEffect = dot)
            drawTvLabel(tm, "W50 ${fmt(w50)}", (chartW - 74f).coerceAtLeast(2f), (y - 12f).coerceIn(topHudH, plotBottom - 12f), col, labelBg)
        }
    }

    // 7. Drawn Trade Box: Entry, Orig SL, Trail SL, Targets T1, T2, T3
    snap.tradePlan?.let { tp ->
        val xStart = xOf(max(tp.entryIndex, startIdx)).coerceIn(0f, (chartW - 44f).coerceAtLeast(0f))
        val boxW = (chartW - xStart).coerceAtLeast(36f)

        val yEntry = clampY(tp.entryPrice)
        val ySl = clampY(tp.origSl)
        val yTrail = clampY(tp.trailSl)
        val yT1 = clampY(tp.t1)
        val yT2 = clampY(tp.t2)
        val yT3 = clampY(tp.t3)

        val riskColor = Color(0xFFEF4444)
        val rewardColor = Color(0xFF22C55E)
        val entryColor = Color(0xFF60A5FA)
        val trailColor = Color(0xFFFBBF24)

        // Risk shaded zone (Entry ↔ Orig SL)
        drawRect(
            color = riskColor.copy(alpha = 0.14f),
            topLeft = Offset(xStart, min(yEntry, ySl)),
            size = Size(boxW, abs(ySl - yEntry).coerceAtLeast(2f))
        )
        // Reward shaded zone (Entry ↔ T3)
        drawRect(
            color = rewardColor.copy(alpha = 0.11f),
            topLeft = Offset(xStart, min(yEntry, yT3)),
            size = Size(boxW, abs(yT3 - yEntry).coerceAtLeast(2f))
        )

        // Horizontal trade lines
        drawLine(entryColor, Offset(xStart, yEntry), Offset(chartW, yEntry), strokeWidth = 1.6f)
        drawLine(riskColor, Offset(xStart, ySl), Offset(chartW, ySl), strokeWidth = 1.4f, pathEffect = dash)
        if (abs(tp.trailSl - tp.origSl) > 1e-6) {
            drawLine(trailColor, Offset(xStart, yTrail), Offset(chartW, yTrail), strokeWidth = 1.5f)
            drawTvLabel(tm, "${tp.trailLabel} ${fmt(tp.trailSl)}", (xStart + 3f).coerceAtLeast(2f), (yTrail - 12f).coerceIn(topHudH, plotBottom - 12f), trailColor, labelBg)
        }
        drawLine(rewardColor.copy(alpha = 0.85f), Offset(xStart, yT1), Offset(chartW, yT1), strokeWidth = 1.2f, pathEffect = dot)
        drawLine(rewardColor.copy(alpha = 0.90f), Offset(xStart, yT2), Offset(chartW, yT2), strokeWidth = 1.2f, pathEffect = dot)
        drawLine(rewardColor, Offset(xStart, yT3), Offset(chartW, yT3), strokeWidth = 1.6f)

        // Right-aligned labels for Entry / SL / T1 / T2 / T3
        val labelX = (xStart + 3f).coerceIn(2f, (chartW - 92f).coerceAtLeast(2f))
        drawTvLabel(tm, "ENTRY ${fmt(tp.entryPrice)}", labelX, (yEntry - 12f).coerceIn(topHudH, plotBottom - 12f), entryColor, labelBg)
        drawTvLabel(tm, "SL ${fmt(tp.origSl)}", labelX, (ySl + 2f).coerceIn(topHudH, plotBottom - 12f), riskColor, labelBg)
        drawTvLabel(tm, "T1 ${fmt(tp.t1)}", labelX, (yT1 - 12f).coerceIn(topHudH, plotBottom - 12f), rewardColor, labelBg)
        drawTvLabel(tm, "T2 ${fmt(tp.t2)}", labelX, (yT2 - 12f).coerceIn(topHudH, plotBottom - 12f), rewardColor, labelBg)
        drawTvLabel(tm, "T3 ${fmt(tp.t3)} · 1:${String.format(Locale.US, "%.1f", tp.rrRatio)}", labelX, (yT3 - 12f).coerceIn(topHudH, plotBottom - 12f), rewardColor, labelBg)
    }

    // 8. Concept Markers (FM·BMS, TRAP+CCP, ROS, MIR, VSA)
    snap.markers.forEach { m ->
        if (m.index in startIdx until endIdx) {
            val mx = xOf(m.index).coerceIn(6f, (chartW - 44f).coerceAtLeast(6f))
            val my = clampY(m.price)
            val col = if (m.isBullish) Color(0xFF00E676) else Color(0xFFFF5252)
            drawCircle(col, radius = 3.5f, center = Offset(mx, my))
            val yLbl = if (m.isBullish) my + 4f else my - 14f
            drawTvLabel(tm, m.label, (mx - 12f).coerceIn(2f, (chartW - 60f).coerceAtLeast(2f)), yLbl.coerceIn(topHudH, plotBottom - 12f), col, labelBg)
        }
    }
}
