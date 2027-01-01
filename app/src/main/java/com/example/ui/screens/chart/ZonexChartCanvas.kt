package com.example.ui.screens.chart

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import com.example.domain.zonex.ZonexChartOverlaySnapshot
import com.example.domain.zonex.ZonexMatchDirection
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Native Compose Canvas renderer for the Zonex Multi-Asset Scanners indicator (`ZONEX_SCANNERS`).
 * Works on every instrument chart (NSE, BSE, Index, Stocks, Options, Futures, MCX, Crypto, Forex, US):
 * - Draws the matched scanner range/pattern box with direction tint
 * - Draws shaded Risk (Entry → Orig SL) and Reward (Entry → T3) trade box
 * - Plots Entry, Orig SL, Trail SL (if moved), Target 1, Target 2, and Target 3 lines + price tags
 * - Shows a compact top-left HUD pill with scanner name, confluence tags, and Valid Till
 */
internal fun DrawScope.drawZonexOverlay(
    snap: ZonexChartOverlaySnapshot,
    startIdx: Int,
    endIdx: Int,
    chartW: Float,
    topHudH: Float,
    plotBottom: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    selectedSetupId: String? = null
) {
    if (!snap.hasData) return
    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
    val dot = PathEffect.dashPathEffect(floatArrayOf(3f, 3f))
    val labelBg = Color(0xCC0B1220)
    val curr = snap.segment.currencySymbol

    fun clampY(p: Double): Float = yOf(p).coerceIn(topHudH, plotBottom)
    fun fmt(p: Double): String =
        if (abs(p) >= 100.0) "$curr${String.format(Locale.US, "%.2f", p)}"
        else "$curr${String.format(Locale.US, "%.4f", p)}"

    val setups = snap.setups
    val activeSetup = setups.firstOrNull { it.id == selectedSetupId } ?: setups.firstOrNull()

    // 1. Secondary detected setups (dashed outline + trigger vertex markers, just like AI Patterns)
    setups.forEach { s ->
        if (s.id == activeSetup?.id) return@forEach
        if (s.startIndex >= endIdx || s.endIndex < startIdx) return@forEach
        val x0 = xOf(max(s.startIndex, startIdx)).coerceIn(0f, chartW)
        val x1 = xOf(min(s.endIndex, endIdx - 1)).coerceIn(x0 + 6f, chartW)
        val yT = clampY(s.patternHigh)
        val yB = clampY(s.patternLow)
        val boxTop = min(yT, yB)
        val boxH = abs(yB - yT).coerceAtLeast(3f)
        val c = if (s.isBullish) Color(0xFF00E5A3) else Color(0xFFFF5C7C)
        drawRect(
            color = c.copy(alpha = 0.06f),
            topLeft = Offset(x0, boxTop),
            size = Size((x1 - x0).coerceAtLeast(6f), boxH)
        )
        drawRect(
            color = c.copy(alpha = 0.48f),
            topLeft = Offset(x0, boxTop),
            size = Size((x1 - x0).coerceAtLeast(6f), boxH),
            style = Stroke(1.1f, pathEffect = dot)
        )
        val vx = x1
        val vy = if (s.isBullish) yB else yT
        drawCircle(c.copy(alpha = 0.28f), radius = 5.5f, center = Offset(vx, vy))
        drawCircle(c, radius = 2.8f, center = Offset(vx, vy))
        drawTvLabel(
            tm = tm,
            text = "${s.shortBadge} ${s.confidenceScore}%".take(22),
            x = (x0 + 2f).coerceIn(2f, (chartW - 120f).coerceAtLeast(2f)),
            y = (boxTop - 12f).coerceIn(topHudH, plotBottom - 12f),
            fg = c,
            bg = labelBg
        )
    }

    // 2. Primary / Selected Setup Pattern Range Box + glowing vertices
    val pStart = activeSetup?.startIndex ?: snap.patternStartIndex
    val pEnd = activeSetup?.endIndex ?: snap.patternEndIndex
    val pHigh = activeSetup?.patternHigh ?: snap.patternHigh
    val pLow = activeSetup?.patternLow ?: snap.patternLow
    val isBull = activeSetup?.isBullish ?: (snap.direction == ZonexMatchDirection.BULLISH)
    val patColor = if (isBull) Color(0xFF06B6D4) else Color(0xFFF97316)

    if (pStart < endIdx) {
        val x0 = xOf(max(pStart, startIdx)).coerceIn(0f, chartW)
        val x1 = xOf(min(pEnd, endIdx - 1)).coerceIn(x0 + 8f, chartW)
        val yT = clampY(pHigh)
        val yB = clampY(pLow)
        val boxTop = min(yT, yB)
        val boxH = abs(yB - yT).coerceAtLeast(3f)
        drawRect(
            color = patColor.copy(alpha = 0.14f),
            topLeft = Offset(x0, boxTop),
            size = Size((x1 - x0).coerceAtLeast(6f), boxH)
        )
        drawRect(
            color = patColor.copy(alpha = 0.85f),
            topLeft = Offset(x0, boxTop),
            size = Size((x1 - x0).coerceAtLeast(6f), boxH),
            style = Stroke(1.8f, pathEffect = dash)
        )
        // Corner anchor vertices mirroring AI Patterns
        listOf(
            Offset(x0, boxTop),
            Offset(x1, boxTop),
            Offset(x0, boxTop + boxH),
            Offset(x1, boxTop + boxH)
        ).forEach { pt ->
            drawCircle(patColor.copy(alpha = 0.30f), radius = 5.5f, center = pt)
            drawCircle(patColor, radius = 2.8f, center = pt)
        }
        val title = activeSetup?.let { "${it.shortBadge} ${it.confidenceScore}%" }
            ?: if (snap.scannerId > 0) "ZX #${snap.scannerId} ${snap.scannerName}" else snap.scannerName
        drawTvLabel(
            tm = tm,
            text = title.take(30),
            x = (x0 + 3f).coerceIn(2f, (chartW - 150f).coerceAtLeast(2f)),
            y = (boxTop - 13f).coerceIn(topHudH, plotBottom - 12f),
            fg = patColor,
            bg = labelBg
        )
    }

    // 3. Drawn Trade Box: Entry, Orig SL, Trail SL, Targets T1, T2, T3
    (activeSetup?.tradePlan ?: snap.tradePlan)?.let { tp ->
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
        val entryColor = Color(0xFF38BDF8)
        val trailColor = Color(0xFFFBBF24)

        drawRect(
            color = riskColor.copy(alpha = 0.13f),
            topLeft = Offset(xStart, min(yEntry, ySl)),
            size = Size(boxW, abs(ySl - yEntry).coerceAtLeast(2f))
        )
        drawRect(
            color = rewardColor.copy(alpha = 0.10f),
            topLeft = Offset(xStart, min(yEntry, yT3)),
            size = Size(boxW, abs(yT3 - yEntry).coerceAtLeast(2f))
        )

        fun drawLevelLine(y: Float, label: String, color: Color, width: Float = 1.4f, effect: PathEffect? = null) {
            drawLine(color, Offset(xStart, y), Offset(chartW, y), strokeWidth = width, pathEffect = effect)
            drawTvLabel(
                tm = tm,
                text = label,
                x = (xStart + 3f).coerceIn(2f, (chartW - 104f).coerceAtLeast(2f)),
                y = (y - 12f).coerceIn(topHudH, plotBottom - 12f),
                fg = color,
                bg = labelBg
            )
        }

        drawLevelLine(yEntry, "ZX E ${fmt(tp.entryPrice)}", entryColor, 1.8f)
        drawLevelLine(ySl, "ZX SL ${fmt(tp.origSl)}", riskColor, 1.6f, dash)
        if (abs(tp.trailSl - tp.origSl) > 1e-6) {
            drawLevelLine(yTrail, "${tp.trailLabel} ${fmt(tp.trailSl)}", trailColor, 1.6f)
        }
        drawLevelLine(yT1, "ZX T1 ${fmt(tp.t1)}", rewardColor, 1.2f, dot)
        drawLevelLine(yT2, "ZX T2 ${fmt(tp.t2)}", rewardColor, 1.2f, dot)
        drawLevelLine(yT3, "ZX T3 ${fmt(tp.t3)}", rewardColor, 1.8f)

        val statusSummary = "${tp.statusLabel} · Valid ${tp.validTillIst}"
        drawTvLabel(
            tm = tm,
            text = statusSummary,
            x = (xStart + 3f).coerceIn(2f, (chartW - 165f).coerceAtLeast(2f)),
            y = (plotBottom - 16f).coerceAtLeast(topHudH + 2f),
            fg = if (tp.isLong) rewardColor else Color(0xFFFB923C),
            bg = labelBg
        )
    }
}
