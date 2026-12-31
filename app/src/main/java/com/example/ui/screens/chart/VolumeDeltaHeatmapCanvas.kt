package com.example.ui.screens.chart

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import com.example.domain.analysis.DualSpineProfileSnapshot
import com.example.domain.analysis.HeatmapGridSnapshot
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * HeatCharting-inspired (https://heatcharting.com/guide) Compose Canvas renderers for:
 * 1. [drawVolumeHeatmap] — liquidity/volume intensity matrix (indigo -> cyan -> amber -> gold/white),
 *    holding liquidity walls, and aggressive buy/sell trade bubbles.
 * 2. [drawDeltaHeatmap] — diverging aggressive buy/sell delta matrix (plum/crimson <-> emerald)
 *    with absorption ring markers.
 * 3. [drawDualSpineVolumeDeltaProfile] — back-to-back side-by-side Delta Profile (left of spine)
 *    and Volume Profile (right of spine) with highlighted 70% Value Area, magenta POC line,
 *    and yellow Δ POC line extending across the candles.
 */

private fun volumeHeatColor(intensity: Float): Color {
    val t = intensity.coerceIn(0f, 1f)
    if (t < 0.14f) return Color.Transparent
    return when {
        t < 0.35f -> lerpColor(Color(0xFF0E1A3D), Color(0xFF007EA7), (t - 0.14f) / 0.21f)
            .copy(alpha = 0.20f + 0.18f * t)
        t < 0.62f -> lerpColor(Color(0xFF007EA7), Color(0xFFF59E0B), (t - 0.35f) / 0.27f)
            .copy(alpha = 0.28f + 0.22f * t)
        t < 0.85f -> lerpColor(Color(0xFFF59E0B), Color(0xFFFF6D00), (t - 0.62f) / 0.23f)
            .copy(alpha = 0.38f + 0.24f * t)
        else -> lerpColor(Color(0xFFFF6D00), Color(0xFFFFF3C4), (t - 0.85f) / 0.15f)
            .copy(alpha = 0.56f + 0.22f * (t - 0.85f) / 0.15f)
    }
}

private fun deltaHeatColor(deltaNorm: Float): Color {
    val a = abs(deltaNorm).coerceIn(0f, 1f)
    if (a < 0.12f) return Color.Transparent
    val alpha = 0.14f + 0.44f * a
    return if (deltaNorm > 0f) {
        lerpColor(Color(0xFF064E3B), Color(0xFF00E676), a).copy(alpha = alpha)
    } else {
        lerpColor(Color(0xFF4A0E2E), Color(0xFFFF2D55), a).copy(alpha = alpha)
    }
}

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    val k = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * k,
        green = a.green + (b.green - a.green) * k,
        blue = a.blue + (b.blue - a.blue) * k,
        alpha = a.alpha + (b.alpha - a.alpha) * k
    )
}

internal fun DrawScope.drawVolumeHeatmap(
    snapshot: HeatmapGridSnapshot,
    barW: Float,
    chartW: Float,
    topHudH: Float,
    plotBottom: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    showBubbles: Boolean = true,
    showWalls: Boolean = true
) {
    if (!snapshot.hasData) return
    val cellW = (barW + 0.8f).coerceAtLeast(2f)

    // 1. Price x Time Volume Intensity Matrix (drawn behind candles)
    for (off in 0 until snapshot.barCount) {
        val barIdx = snapshot.startIndex + off
        val leftX = xOf(barIdx) - barW * 0.5f
        if (leftX + cellW < 0f || leftX > chartW) continue
        for (r in 0 until snapshot.rowCount) {
            val v = snapshot.volAt(off, r)
            if (v < 0.14f) continue
            val yTop = yOf(snapshot.rowHighs[r])
            val yBot = yOf(snapshot.rowLows[r])
            val drawTop = max(topHudH, min(yTop, yBot))
            val drawBot = min(plotBottom, max(yTop, yBot))
            val h = drawBot - drawTop
            if (h < 0.8f) continue
            drawRect(
                color = volumeHeatColor(v),
                topLeft = Offset(leftX.coerceAtLeast(0f), drawTop),
                size = Size(cellW.coerceAtMost((chartW - leftX.coerceAtLeast(0f)).coerceAtLeast(0f)), h + 0.5f)
            )
        }
    }

    // 2. Persistent Liquidity Wall bands (Holding vs Absorption)
    if (showWalls) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
        snapshot.liquidityWalls.forEach { wall ->
            val wy = yOf(wall.priceMid)
            if (wy !in topHudH..plotBottom) return@forEach
            val fromX = (xOf(wall.startIndex) - barW * 0.5f).coerceIn(0f, chartW)
            val wallCol = if (wall.isAbsorption) Color(0xFFFFD54F) else Color(0xFFFF9100)
            drawLine(
                color = wallCol.copy(alpha = 0.55f + 0.30f * wall.intensity),
                start = Offset(fromX, wy),
                end = Offset(chartW, wy),
                strokeWidth = 1.1f + wall.intensity * 1.1f,
                pathEffect = if (wall.isAbsorption) dash else null
            )
            val tag = if (wall.isAbsorption) "ABSORB" else "WALL"
            drawHeatTag(
                tm = tm,
                text = "$tag ${(wall.intensity * 100).toInt()}%",
                x = (chartW - 58f).coerceAtLeast(fromX + 2f),
                y = (wy - 12f).coerceIn(topHudH + 2f, plotBottom - 12f),
                fg = wallCol,
                bg = Color(0xCC0D1426)
            )
        }
    }

    // 3. HeatCharting-style aggressive Trade Bubbles
    if (showBubbles) {
        snapshot.tradeBubbles.forEach { b ->
            val bx = xOf(b.barIndex)
            if (bx !in 0f..chartW) return@forEach
            val by = yOf(b.price).coerceIn(topHudH + 6f, plotBottom - 6f)
            val radius = (3.5f + b.relativeSize * (barW.coerceIn(6f, 22f) * 0.45f)).coerceIn(3.5f, 13f)
            val col = if (b.isBuy) Color(0xFF00E676) else Color(0xFFFF4D6D)
            drawCircle(col.copy(alpha = 0.24f), radius = radius, center = Offset(bx, by))
            drawCircle(col.copy(alpha = 0.72f), radius = radius, center = Offset(bx, by), style = Stroke(1.0f))
        }
    }

    // 4. Compact Intensity Legend
    val legendText = if (snapshot.isEstimated) "VOL HEAT · EST" else "VOL HEAT · TICK"
    drawHeatLegendBar(
        tm = tm,
        label = legendText,
        x = 6f,
        y = topHudH + 4f,
        colors = listOf(Color(0xFF007EA7), Color(0xFFF59E0B), Color(0xFFFF6D00), Color(0xFFFFF3C4))
    )
}

internal fun DrawScope.drawDeltaHeatmap(
    snapshot: HeatmapGridSnapshot,
    barW: Float,
    chartW: Float,
    topHudH: Float,
    plotBottom: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    offsetLegendY: Boolean = false
) {
    if (!snapshot.hasData) return
    val cellW = (barW + 0.8f).coerceAtLeast(2f)

    // 1. Diverging Aggressive Buy vs Sell Delta Matrix (drawn behind candles)
    for (off in 0 until snapshot.barCount) {
        val barIdx = snapshot.startIndex + off
        val leftX = xOf(barIdx) - barW * 0.5f
        if (leftX + cellW < 0f || leftX > chartW) continue
        for (r in 0 until snapshot.rowCount) {
            val d = snapshot.deltaAt(off, r)
            if (abs(d) < 0.12f) continue
            val yTop = yOf(snapshot.rowHighs[r])
            val yBot = yOf(snapshot.rowLows[r])
            val drawTop = max(topHudH, min(yTop, yBot))
            val drawBot = min(plotBottom, max(yTop, yBot))
            val h = drawBot - drawTop
            if (h < 0.8f) continue
            drawRect(
                color = deltaHeatColor(d),
                topLeft = Offset(leftX.coerceAtLeast(0f), drawTop),
                size = Size(cellW.coerceAtMost((chartW - leftX.coerceAtLeast(0f)).coerceAtLeast(0f)), h + 0.5f)
            )
        }
    }

    // 2. Absorption / Exhaustion Markers (high volume absorbed on narrow range)
    snapshot.absorptionNodes.forEach { node ->
        val nx = xOf(node.barIndex)
        if (nx !in 0f..chartW) return@forEach
        val ny = yOf(node.price).coerceIn(topHudH + 8f, plotBottom - 8f)
        val col = if (node.isBullishAbsorption) Color(0xFF00E5FF) else Color(0xFFFFD740)
        val r = (4.5f + node.strength * 4f).coerceIn(4.5f, 8.5f)
        drawCircle(col.copy(alpha = 0.25f), radius = r + 2.5f, center = Offset(nx, ny))
        drawCircle(col.copy(alpha = 0.92f), radius = r, center = Offset(nx, ny), style = Stroke(1.4f))
    }

    // 3. Compact Diverging Delta Legend
    val legendText = if (snapshot.isEstimated) "Δ HEAT · SELL|BUY (EST)" else "Δ HEAT · SELL|BUY (TICK)"
    drawHeatLegendBar(
        tm = tm,
        label = legendText,
        x = 6f,
        y = topHudH + if (offsetLegendY) 22f else 4f,
        colors = listOf(Color(0xFFFF2D55), Color(0xFF4A0E2E), Color(0xFF064E3B), Color(0xFF00E676))
    )
}

/**
 * Back-to-back Dual-Spine Volume & Delta Profile matching the attached reference charts:
 * - Left of spine: Delta Profile (green positive / magenta-red negative aggressive delta bars,
 *   plus bright yellow Δ POC bar & dotted horizontal line).
 * - Right of spine: Volume Profile (blue/orange 70% Value Area vs muted outer bars,
 *   plus bright magenta POC bar & dotted horizontal line extending right across the candles).
 */
internal fun DrawScope.drawDualSpineVolumeDeltaProfile(
    profile: DualSpineProfileSnapshot,
    showVolume: Boolean,
    showDelta: Boolean,
    chartW: Float,
    topHudH: Float,
    plotBottom: Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    drawRightAxisPill: (y: Float, label: String, bg: Color, fg: Color) -> Unit
) {
    if (!profile.hasData || (!showVolume && !showDelta)) return

    val maxVolSideW = (chartW * 0.16f).coerceIn(28f, 92f)
    val maxDeltaSideW = (chartW * 0.14f).coerceIn(24f, 80f)
    val rightAnchor = chartW - 2f
    // Place the center spine cleanly on the left-edge when both profiles are active, matching screenshots
    val spineX = if (showDelta && showVolume) {
        (maxDeltaSideW + 6f).coerceIn(32f, chartW * 0.28f)
    } else if (showVolume) {
        (rightAnchor - maxVolSideW).coerceAtLeast(chartW * 0.55f)
    } else {
        (maxDeltaSideW + 6f).coerceIn(32f, chartW * 0.28f)
    }

    val topY = yOf(profile.priceHigh).coerceIn(topHudH, plotBottom)
    val botY = yOf(profile.priceLow).coerceIn(topY + 4f, plotBottom)

    // Subtle Value Area backdrop band across the profile region
    val vahY = yOf(profile.vahPrice).coerceIn(topHudH, plotBottom)
    val valY = yOf(profile.valPrice).coerceIn(topHudH, plotBottom)
    if (showVolume && valY > vahY) {
        val leftVa = if (showDelta) (spineX - maxDeltaSideW).coerceAtLeast(0f) else spineX
        drawRect(
            color = Color(0xFF2962FF).copy(alpha = 0.05f),
            topLeft = Offset(leftVa, vahY),
            size = Size(if (showDelta) maxDeltaSideW + maxVolSideW else maxVolSideW, (valY - vahY).coerceAtLeast(1f))
        )
    }

    // Center dividing spine
    drawLine(
        color = Color(0xFFCBD5E1).copy(alpha = 0.60f),
        start = Offset(spineX, topY),
        end = Offset(spineX, botY),
        strokeWidth = 1.2f
    )

    val maxV = profile.maxVolume.coerceAtLeast(1e-6)
    val maxAbsD = profile.maxAbsDelta.coerceAtLeast(1e-6)
    val dotEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f))
    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))

    // Draw each horizontal bin row
    profile.bins.forEach { bin ->
        val rawTop = yOf(bin.priceHigh)
        val rawBot = yOf(bin.priceLow)
        val yHigh = max(topHudH, min(rawTop, rawBot))
        val yLow = min(plotBottom, max(rawTop, rawBot))
        val bh = (yLow - yHigh - 0.7f).coerceAtLeast(1.2f)
        if (yLow <= topHudH || yHigh >= plotBottom) return@forEach

        // RIGHT SIDE: Volume Profile (Value Area = Blue/Orange tint, POC = Bright Magenta)
        if (showVolume) {
            val volLen = ((bin.totalVolume / maxV) * maxVolSideW).toFloat().coerceAtLeast(1f)
            val volColor = when {
                bin.isPoc -> Color(0xFFFF00FF).copy(alpha = 0.90f) // Vivid magenta POC (matching reference)
                bin.isHvn && bin.inValueArea -> Color(0xFF2962FF).copy(alpha = 0.78f)
                bin.inValueArea -> Color(0xFF3B82F6).copy(alpha = 0.56f)
                else -> Color(0xFF64748B).copy(alpha = 0.36f)
            }
            val barLeft = if (showDelta) spineX + 0.8f else (rightAnchor - volLen).coerceAtLeast(0f)
            drawRect(color = volColor, topLeft = Offset(barLeft, yHigh), size = Size(volLen, bh))
            if (bin.isDeltaPoc && showDelta) {
                // Yellow tick notch on the volume side marking Δ POC alignment
                drawRect(Color(0xFFFFEA00).copy(alpha = 0.92f), Offset(spineX + 0.8f, yHigh), Size(min(volLen, 14f), bh))
            }
        }

        // LEFT SIDE: Delta Profile (Green = aggressive buy delta, Red/Purple = aggressive sell delta)
        if (showDelta) {
            val dLen = ((abs(bin.delta) / maxAbsD) * maxDeltaSideW).toFloat().coerceAtLeast(1f)
            val isPos = bin.delta >= 0.0
            val dCol = when {
                bin.isDeltaPoc -> Color(0xFFFFEA00).copy(alpha = 0.92f)
                isPos -> Color(0xFF22C55E).copy(alpha = if (bin.inValueArea) 0.78f else 0.48f)
                else -> Color(0xFFEF4444).copy(alpha = if (bin.inValueArea) 0.78f else 0.48f)
            }
            val dLeft = (spineX - 0.8f - dLen).coerceAtLeast(0f)
            drawRect(color = dCol, topLeft = Offset(dLeft, yHigh), size = Size((spineX - 0.8f - dLeft).coerceAtLeast(1f), bh))
            // Crisp buy/sell outer rim accent for peak delta bars
            if (abs(bin.delta) >= maxAbsD * 0.65) {
                drawRect(
                    color = if (isPos) Color(0xFF86EFAC).copy(alpha = 0.8f) else Color(0xFFFCA5A5).copy(alpha = 0.8f),
                    topLeft = Offset(dLeft, yHigh),
                    size = Size((spineX - 0.8f - dLeft).coerceAtLeast(1f), bh),
                    style = Stroke(0.8f)
                )
            }
        }
    }

    // Horizontal POC (magenta dotted) & Δ POC (yellow dotted) & VAH/VAL dashed extensions
    val pocY = yOf(profile.pocPrice)
    if (showVolume && pocY in topHudH..plotBottom) {
        drawLine(Color(0xFFFF00FF).copy(alpha = 0.92f), Offset(spineX, pocY), Offset(chartW, pocY), strokeWidth = 1.4f, pathEffect = dotEffect)
        drawRightAxisPill(pocY, "POC ${fmtHeatPrice(profile.pocPrice)}", Color(0xFFD500F9), Color.White)
    }
    val dPocY = yOf(profile.deltaPocPrice)
    if (showDelta && dPocY in topHudH..plotBottom) {
        drawLine(Color(0xFFFFEA00).copy(alpha = 0.86f), Offset(spineX, dPocY), Offset(chartW, dPocY), strokeWidth = 1.2f, pathEffect = dotEffect)
        if (abs(dPocY - pocY) > 14f) {
            drawRightAxisPill(dPocY, "ΔPOC", Color(0xFFFFEA00), Color.Black)
        }
    }
    if (showVolume) {
        if (vahY in topHudH..plotBottom) {
            drawLine(Color(0xFF38BDF8).copy(alpha = 0.60f), Offset(spineX, vahY), Offset(chartW, vahY), strokeWidth = 1.0f, pathEffect = dashEffect)
            drawHeatTag(tm, "VAH", (chartW - 26f).coerceAtLeast(spineX + 4f), (vahY - 11f).coerceAtLeast(topHudH), Color(0xFF38BDF8), Color(0xAA0B1220))
        }
        if (valY in topHudH..plotBottom) {
            drawLine(Color(0xFF38BDF8).copy(alpha = 0.60f), Offset(spineX, valY), Offset(chartW, valY), strokeWidth = 1.0f, pathEffect = dashEffect)
            drawHeatTag(tm, "VAL", (chartW - 26f).coerceAtLeast(spineX + 4f), (valY + 2f).coerceAtMost(plotBottom - 12f), Color(0xFF38BDF8), Color(0xAA0B1220))
        }
    }

    // Header label above spine
    val srcTag = if (profile.isEstimated) "EST" else "TICK"
    val dSign = if (profile.netDelta >= 0.0) "+" else "-"
    val header = buildString {
        if (showDelta) append("Δ $dSign${compactHeatVol(abs(profile.netDelta))}")
        if (showDelta && showVolume) append(" | ")
        if (showVolume) append("VP")
        append(" · $srcTag")
    }
    drawHeatTag(
        tm = tm,
        text = header,
        x = (spineX - 42f).coerceIn(4f, (chartW - 108f).coerceAtLeast(4f)),
        y = (topY - 14f).coerceAtLeast(topHudH + 2f),
        fg = Color.White,
        bg = Color(0xCC0F172A)
    )
}

private fun DrawScope.drawHeatLegendBar(
    tm: TextMeasurer,
    label: String,
    x: Float,
    y: Float,
    colors: List<Color>
) {
    val segW = 7f
    val barW = segW * colors.size
    val totalW = (barW + label.length * 5.2f + 16f).coerceAtLeast(88f)
    drawRoundRect(
        color = Color(0xCC0B1220),
        topLeft = Offset(x, y),
        size = Size(totalW, 14f),
        cornerRadius = CornerRadius(4f, 4f)
    )
    colors.forEachIndexed { idx, col ->
        drawRect(col, Offset(x + 4f + idx * segW, y + 4f), Size(segW, 6f))
    }
    drawTvLabel(tm, label, x + barW + 8f, y + 1f, Color(0xFFE2E8F0), bg = Color.Transparent, maxW = totalW)
}

private fun DrawScope.drawHeatTag(
    tm: TextMeasurer,
    text: String,
    x: Float,
    y: Float,
    fg: Color,
    bg: Color
) {
    drawTvLabel(tm, text, x, y, fg, bg = bg)
}

private fun fmtHeatPrice(v: Double): String = when {
    abs(v) >= 1000.0 -> String.format(Locale.US, "%,.1f", v)
    abs(v) >= 1.0 -> String.format(Locale.US, "%.2f", v)
    else -> String.format(Locale.US, "%.4f", v)
}

private fun compactHeatVol(v: Double): String = when {
    v >= 1_000_000.0 -> String.format(Locale.US, "%.1fM", v / 1_000_000.0)
    v >= 1_000.0 -> String.format(Locale.US, "%.1fK", v / 1_000.0)
    else -> String.format(Locale.US, "%.0f", v)
}
