package com.example.ui.screens.chart

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.domain.analysis.FootprintDisplayMode
import com.example.domain.analysis.FvgClassification
import com.example.domain.analysis.HalfTrendSnapshot
import com.example.domain.analysis.LuxyUtSnapshot
import com.example.domain.analysis.PrecisionSniperSnapshot
import com.example.domain.analysis.RefinedShortsSnapshot
import com.example.domain.analysis.SelfAwareTrendSnapshot
import com.example.domain.analysis.SessionVolumeProfileSnapshot
import com.example.domain.analysis.SniperGrade
import com.example.domain.analysis.TradingViewFootprintSnapshot
import com.example.domain.analysis.TrendTargetRibbonSnapshot
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Modular Compose Canvas renderers for:
 * - Top 5 TradingView Buy/Sell Indicators (HalfTrend, Luxy UT God Mode, Trend Target Ribbon,
 *   Self-Aware Trend System, Precision Sniper)
 * - Session Volume Profile (TradingView SVP)
 * - Volume Footprint & Delta (TradingView Bid×Ask Ladder + 300% Imbalances + CVD strip)
 */

internal fun DrawScope.drawSessionVolumeProfile(
    snapshot: SessionVolumeProfileSnapshot,
    visibleRange: IntRange,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    bullColor: Color,
    bearColor: Color,
    pocColor: Color,
    vahColor: Color
) {
    if (!snapshot.hasData) return
    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))

    snapshot.sessions.forEach { block ->
        if (block.endIndex < visibleRange.first || block.startIndex > visibleRange.last) return@forEach
        val visStart = max(block.startIndex, visibleRange.first)
        val visEnd = min(block.endIndex, visibleRange.last)
        val leftX = xOf(visStart).coerceIn(0f, chartW)
        val rightX = xOf(visEnd).coerceIn(leftX + 12f, chartW)
        val sessionW = (rightX - leftX).coerceAtLeast(18f)
        val maxBarW = (sessionW * 0.42f).coerceIn(14f, 120f)

        // Subtle session separator line
        if (block.startIndex in visibleRange) {
            drawLine(
                color = Color.White.copy(alpha = 0.14f),
                start = Offset(leftX, topY),
                end = Offset(leftX, bottomY),
                strokeWidth = 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
            )
        }

        // Value Area tint box
        val vahY = yOf(block.vahPrice).coerceIn(topY, bottomY)
        val valY = yOf(block.valPrice).coerceIn(topY, bottomY)
        val vaTop = min(vahY, valY)
        val vaH = abs(valY - vahY).coerceAtLeast(1f)
        drawRect(
            color = vahColor.copy(alpha = 0.06f),
            topLeft = Offset(leftX, vaTop),
            size = Size(sessionW, vaH)
        )

        // Up/Down split horizontal rows anchored to session start (TradingView SVP style)
        val maxVol = block.maxRowVolume.coerceAtLeast(1e-9)
        block.rows.forEach { row ->
            val yTop = yOf(row.priceHigh)
            val yBot = yOf(row.priceLow)
            if (yBot < topY || yTop > bottomY) return@forEach
            val h = (abs(yBot - yTop) - 1f).coerceAtLeast(1.2f)
            val totalLen = ((row.totalVolume / maxVol) * maxBarW).toFloat().coerceAtLeast(1f)
            val upLen = if (row.totalVolume > 0.0) {
                (row.upVolume / row.totalVolume).toFloat() * totalLen
            } else totalLen * 0.5f
            val alpha = when {
                row.isPoc -> 0.72f
                row.inValueArea -> 0.42f
                row.isHvn -> 0.34f
                row.isLvn -> 0.16f
                else -> 0.22f
            }
            val topDraw = min(yTop, yBot)
            drawRect(bullColor.copy(alpha = alpha), Offset(leftX, topDraw), Size(upLen, h))
            drawRect(bearColor.copy(alpha = alpha), Offset(leftX + upLen, topDraw), Size((totalLen - upLen).coerceAtLeast(0f), h))
            if (row.isPoc) {
                drawRect(pocColor.copy(alpha = 0.9f), Offset(leftX, topDraw), Size(totalLen, h), style = Stroke(1.2f))
            }
        }

        // Session POC / VAH / VAL horizontal bounds
        val pocY = yOf(block.pocPrice).coerceIn(topY, bottomY)
        drawLine(pocColor.copy(alpha = 0.95f), Offset(leftX, pocY), Offset(rightX, pocY), strokeWidth = 1.6f)
        drawLine(vahColor.copy(alpha = 0.65f), Offset(leftX, vahY), Offset(rightX, vahY), strokeWidth = 1f, pathEffect = dash)
        drawLine(vahColor.copy(alpha = 0.65f), Offset(leftX, valY), Offset(rightX, valY), strokeWidth = 1f, pathEffect = dash)

        // Session label + net delta badge
        val deltaTag = if (block.hasVolumeFeed) {
            val dSign = if (block.delta >= 0.0) "+" else "-"
            "${block.sessionLabel} Δ$dSign${compactVol(abs(block.delta))}"
        } else {
            block.sessionLabel
        }
        drawTvLabel(tm, deltaTag, leftX + 2f, topY + 2f, pocColor, bg = Color(0xCC111827), maxW = sessionW)
        drawTvLabel(tm, "POC", rightX - 28f, (pocY - 12f).coerceIn(topY, bottomY - 12f), pocColor, bg = Color(0xAA0B1220))
    }

    // Developing POC curve across bars
    val devPath = Path()
    var started = false
    for (i in visibleRange) {
        val v = snapshot.developingPocLine.getOrNull(i) ?: continue
        val x = xOf(i)
        val y = yOf(v).coerceIn(topY, bottomY)
        if (!started) {
            devPath.moveTo(x, y)
            started = true
        } else {
            devPath.lineTo(x, y)
        }
    }
    if (started) {
        drawPath(devPath, pocColor.copy(alpha = 0.45f), style = Stroke(1.1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f))))
    }
}

internal fun DrawScope.drawVolumeFootprintDelta(
    snapshot: TradingViewFootprintSnapshot,
    visibleRange: IntRange,
    barStepPx: Float,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    bullColor: Color,
    bearColor: Color,
    pocColor: Color
) {
    if (!snapshot.hasData || !snapshot.hasVolumeFeed) {
        if (!snapshot.hasVolumeFeed) {
            drawTvLabel(tm, "FP: No volume feed", 8f, bottomY - 26f, Color(0xFFFFD54F), bg = Color(0xCC111827))
        }
        return
    }
    val visBars = snapshot.bars.filter { it.index in visibleRange }
    if (visBars.isEmpty()) return
    val cfg = snapshot.config
    val mode = cfg.displayMode

    // Reserve TradingView-style multi-row summary footer table when zoomed in enough
    val showFullTable = cfg.showSummaryTable && barStepPx >= 26f
    val showCompactStrip = !showFullTable && cfg.showSummaryTable && barStepPx >= 14f
    val rowLabelW = if (showFullTable) 34f else 0f
    val tableRowH = 12f
    val footerRows = if (showFullTable) listOf("Vol", "Δ", "Δ%", "CVD", "MaxΔ", "MinΔ") else emptyList()
    val footerH = when {
        showFullTable -> footerRows.size * tableRowH + 4f
        showCompactStrip -> 18f
        else -> 0f
    }
    val ladderBottom = (bottomY - footerH - 2f).coerceAtLeast(topY + 14f)

    val showNumbers = when (mode) {
        FootprintDisplayMode.BID_ASK -> barStepPx >= 36f
        FootprintDisplayMode.DELTA, FootprintDisplayMode.TOTAL -> barStepPx >= 24f
    }
    val ladderHalfW = (barStepPx * 0.46f).coerceIn(4f, 48f)

    // 1. Extending Stacked Imbalance Rays (TradingView iconic support/resistance zones)
    if (cfg.showStackedRays) {
        snapshot.stackedZones.forEach { z ->
            val endBar = z.mitigatedIndex ?: visibleRange.last
            if (endBar < visibleRange.first || z.startIndex > visibleRange.last) return@forEach
            val sx = xOf(max(z.startIndex, visibleRange.first)).coerceIn(0f, chartW)
            val ex = if (z.mitigatedIndex == null) chartW else xOf(min(endBar, visibleRange.last)).coerceIn(sx + 6f, chartW)
            val yt = yOf(z.priceHigh).coerceIn(topY, ladderBottom)
            val yb = yOf(z.priceLow).coerceIn(topY, ladderBottom)
            val zTop = min(yt, yb)
            val zH = abs(yb - yt).coerceAtLeast(2.2f)
            val zCol = if (z.isBuy) Color(0xFF00E676) else Color(0xFFFF1744)
            drawRect(zCol.copy(alpha = if (z.mitigatedIndex == null) 0.14f else 0.06f), Offset(sx, zTop), Size((ex - sx).coerceAtLeast(4f), zH))
            drawLine(
                color = zCol.copy(alpha = if (z.mitigatedIndex == null) 0.72f else 0.30f),
                start = Offset(sx, zTop),
                end = Offset(ex, zTop),
                strokeWidth = 1f,
                pathEffect = if (z.mitigatedIndex == null) null else PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
            )
            drawLine(
                color = zCol.copy(alpha = if (z.mitigatedIndex == null) 0.72f else 0.30f),
                start = Offset(sx, zTop + zH),
                end = Offset(ex, zTop + zH),
                strokeWidth = 1f,
                pathEffect = if (z.mitigatedIndex == null) null else PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
            )
        }
    }

    // 2. Footer background + left row headers
    if (footerH > 0f) {
        drawRect(Color(0xE80B1220), Offset(0f, ladderBottom + 2f), Size(chartW, footerH))
        drawLine(Color.White.copy(alpha = 0.22f), Offset(0f, ladderBottom + 2f), Offset(chartW, ladderBottom + 2f), strokeWidth = 1f)
        if (showFullTable) {
            footerRows.forEachIndexed { rIdx, lbl ->
                val ry = ladderBottom + 4f + rIdx * tableRowH
                if (rIdx > 0) {
                    drawLine(Color.White.copy(alpha = 0.07f), Offset(0f, ry), Offset(chartW, ry), strokeWidth = 0.7f)
                }
                val lm = tm.measure(lbl, style = TextStyle(fontSize = 6.5.sp, fontWeight = FontWeight.Bold))
                drawText(lm, topLeft = Offset(3f, ry + 1f), color = Color(0xFF94A3B8))
            }
        }
    }

    // 3. Per-bar TradingView Volume Footprint ladder
    visBars.forEach { bar ->
        val cx = xOf(bar.index)
        if (cx < -ladderHalfW || cx > chartW + ladderHalfW) return@forEach
        val maxRV = bar.maxRowVolume.coerceAtLeast(1e-9)
        val maxAbsD = bar.maxAbsRowDelta.coerceAtLeast(1e-9)
        val isBullBar = bar.close >= bar.open

        // Subtle dark backdrop so numeric ladder cells stay razor-sharp over chart grid
        if (barStepPx >= 24f && bar.high > bar.low) {
            val topBarY = yOf(bar.high).coerceIn(topY, ladderBottom)
            val botBarY = yOf(bar.low).coerceIn(topY, ladderBottom)
            drawRect(
                color = Color(0x880B1220),
                topLeft = Offset(cx - ladderHalfW, min(topBarY, botBarY)),
                size = Size(ladderHalfW * 2f, abs(botBarY - topBarY).coerceAtLeast(2f))
            )
        }

        // Value Area 70% left bracket
        if (cfg.showValueArea && bar.vahPrice > bar.valPrice) {
            val vahY = yOf(bar.vahPrice).coerceIn(topY, ladderBottom)
            val valY = yOf(bar.valPrice).coerceIn(topY, ladderBottom)
            val bx = cx - ladderHalfW - 1.5f
            if (bx >= rowLabelW) {
                drawLine(Color(0xFF38BDF8).copy(alpha = 0.78f), Offset(bx, min(vahY, valY)), Offset(bx, max(vahY, valY)), strokeWidth = 1.6f)
            }
        }

        bar.rows.forEach { row ->
            val yt = yOf(row.priceHigh)
            val yb = yOf(row.priceLow)
            if (yb < topY || yt > ladderBottom) return@forEach
            val rowTop = min(yt, yb)
            val rh = abs(yb - yt).coerceAtLeast(1.6f)
            val drawH = (rh - 0.8f).coerceAtLeast(1f)

            when (mode) {
                FootprintDisplayMode.BID_ASK -> {
                    val bidFrac = (row.bidVolume / maxRV).toFloat().coerceIn(0.06f, 1f)
                    val askFrac = (row.askVolume / maxRV).toFloat().coerceIn(0.06f, 1f)
                    val bidBg = if (row.isSellImbalance) Color(0xFFFF1744) else bearColor
                    val askBg = if (row.isBuyImbalance) Color(0xFF00E676) else bullColor
                    val bidAlpha = if (row.isSellImbalance) 0.78f else if (row.inValueArea) 0.28f + bidFrac * 0.34f else 0.14f + bidFrac * 0.26f
                    val askAlpha = if (row.isBuyImbalance) 0.78f else if (row.inValueArea) 0.28f + askFrac * 0.34f else 0.14f + askFrac * 0.26f

                    drawRect(bidBg.copy(alpha = bidAlpha), Offset(cx - ladderHalfW * bidFrac, rowTop), Size(ladderHalfW * bidFrac, drawH))
                    drawRect(askBg.copy(alpha = askAlpha), Offset(cx + 1f, rowTop), Size((ladderHalfW * askFrac - 1f).coerceAtLeast(1f), drawH))

                    if (showNumbers && rh >= 8.5f) {
                        val bTxt = compactVol(row.bidVolume)
                        val aTxt = compactVol(row.askVolume)
                        val bM = tm.measure(
                            bTxt,
                            style = TextStyle(fontSize = 6.2.sp, fontWeight = if (row.isSellImbalance) FontWeight.ExtraBold else FontWeight.Normal)
                        )
                        val aM = tm.measure(
                            aTxt,
                            style = TextStyle(fontSize = 6.2.sp, fontWeight = if (row.isBuyImbalance) FontWeight.ExtraBold else FontWeight.Normal)
                        )
                        val ty = rowTop + (rh - bM.size.height) / 2f
                        val bx = cx - 2.5f - bM.size.width
                        val ax = cx + 2.5f
                        if (bx >= rowLabelW && ax + aM.size.width <= chartW) {
                            drawText(bM, topLeft = Offset(bx, ty), color = if (row.isSellImbalance) Color.White else Color(0xFFE2E8F0))
                            drawText(aM, topLeft = Offset(ax, ty), color = if (row.isBuyImbalance) Color.Black else Color(0xFFE2E8F0))
                        }
                    }
                }

                FootprintDisplayMode.DELTA -> {
                    val dFrac = (abs(row.delta) / maxAbsD).toFloat().coerceIn(0.08f, 1f)
                    val dCol = if (row.delta >= 0.0) bullColor else bearColor
                    val barW = ladderHalfW * 1.9f * dFrac
                    val alpha = if (row.isBuyImbalance || row.isSellImbalance) 0.80f else 0.25f + dFrac * 0.45f
                    drawRect(dCol.copy(alpha = alpha), Offset(cx - barW / 2f, rowTop), Size(barW, drawH))
                    if (showNumbers && rh >= 8.5f) {
                        val sign = if (row.delta >= 0.0) "+" else "-"
                        val dTxt = "$sign${compactVol(abs(row.delta))}"
                        val m = tm.measure(dTxt, style = TextStyle(fontSize = 6.2.sp, fontWeight = FontWeight.Bold))
                        val tx = cx - m.size.width / 2f
                        if (tx >= rowLabelW && tx + m.size.width <= chartW) {
                            drawText(m, topLeft = Offset(tx, rowTop + (rh - m.size.height) / 2f), color = Color.White)
                        }
                    }
                }

                FootprintDisplayMode.TOTAL -> {
                    val tFrac = (row.totalVolume / maxRV).toFloat().coerceIn(0.08f, 1f)
                    val barW = ladderHalfW * 1.9f * tFrac
                    val baseCol = if (row.inValueArea) Color(0xFF38BDF8) else Color(0xFF64748B)
                    drawRect(baseCol.copy(alpha = if (row.isPoc) 0.72f else 0.38f + tFrac * 0.24f), Offset(cx - ladderHalfW, rowTop), Size(barW, drawH))
                    if (showNumbers && rh >= 8.5f) {
                        val tTxt = compactVol(row.totalVolume)
                        val m = tm.measure(tTxt, style = TextStyle(fontSize = 6.2.sp, fontWeight = if (row.isPoc) FontWeight.Bold else FontWeight.Normal))
                        val tx = cx - m.size.width / 2f
                        if (tx >= rowLabelW && tx + m.size.width <= chartW) {
                            drawText(m, topLeft = Offset(tx, rowTop + (rh - m.size.height) / 2f), color = Color.White)
                        }
                    }
                }
            }

            if (row.isPoc) {
                drawRect(
                    color = pocColor,
                    topLeft = Offset(cx - ladderHalfW, rowTop),
                    size = Size(ladderHalfW * 2f, rh.coerceAtLeast(1.8f)),
                    style = Stroke(1.4f)
                )
            }
        }

        // Center candle spine (TradingView footprint body bar separating Bid left & Ask right)
        if (bar.high > bar.low) {
            val spineCol = if (isBullBar) bullColor else bearColor
            val yBodyTop = yOf(max(bar.open, bar.close)).coerceIn(topY, ladderBottom)
            val yBodyBot = yOf(min(bar.open, bar.close)).coerceIn(topY, ladderBottom)
            drawLine(spineCol.copy(alpha = 0.85f), Offset(cx, yBodyTop), Offset(cx, max(yBodyBot, yBodyTop + 1.5f)), strokeWidth = 2.2f)
        }

        // Unfinished auction dots at High/Low
        if (cfg.showUnfinishedAuction) {
            if (bar.unfinishedHigh) {
                val hy = yOf(bar.high).coerceIn(topY + 4f, ladderBottom - 4f)
                drawCircle(Color(0xFFFFD54F), radius = 2.8f, center = Offset(cx, hy - 3f))
            }
            if (bar.unfinishedLow) {
                val ly = yOf(bar.low).coerceIn(topY + 4f, ladderBottom - 4f)
                drawCircle(Color(0xFFFFD54F), radius = 2.8f, center = Offset(cx, ly + 3f))
            }
        }

        // Multi-row TradingView summary table cells below each candle
        if (showFullTable && cx >= rowLabelW + 8f && cx <= chartW - 8f) {
            val dSign = if (bar.delta >= 0.0) "+" else "-"
            val cvdSign = if (bar.cumulativeDelta >= 0.0) "+" else "-"
            val dPctSign = if (bar.deltaPercent >= 0.0) "+" else "-"
            val cells = listOf(
                compactVol(bar.totalVolume) to Color(0xFFE2E8F0),
                "$dSign${compactVol(abs(bar.delta))}" to if (bar.delta >= 0.0) bullColor else bearColor,
                String.format(Locale.US, "%s%.0f%%", dPctSign, abs(bar.deltaPercent)) to if (bar.delta >= 0.0) bullColor else bearColor,
                "$cvdSign${compactVol(abs(bar.cumulativeDelta))}" to if (bar.cumulativeDelta >= 0.0) Color(0xFF38BDF8) else Color(0xFFFF8A65),
                "+${compactVol(abs(bar.maxDelta))}" to bullColor.copy(alpha = 0.85f),
                "-${compactVol(abs(bar.minDelta))}" to bearColor.copy(alpha = 0.85f)
            )
            cells.forEachIndexed { rIdx, (txt, col) ->
                val m = tm.measure(txt, style = TextStyle(fontSize = 6.sp, fontWeight = if (rIdx == 1) FontWeight.Bold else FontWeight.Normal))
                val tx = cx - m.size.width / 2f
                val ry = ladderBottom + 4f + rIdx * tableRowH + 1f
                if (tx >= rowLabelW && tx + m.size.width <= chartW) {
                    drawText(m, topLeft = Offset(tx, ry), color = col)
                }
            }
        } else if (showCompactStrip && cx >= 8f && cx <= chartW - 8f) {
            val dCol = if (bar.delta >= 0.0) bullColor else bearColor
            val sign = if (bar.delta >= 0.0) "+" else "-"
            val m = tm.measure("$sign${compactVol(abs(bar.delta))}", style = TextStyle(fontSize = 6.5.sp, fontWeight = FontWeight.Bold))
            val tx = cx - m.size.width / 2f
            if (tx >= 0f && tx + m.size.width <= chartW) {
                drawText(m, topLeft = Offset(tx, ladderBottom + 5f), color = dCol)
            }
        }
    }

    // Latest bar badge (honestly labeled EST when OHLCV-synthesized, LIVE when real trade delta)
    visBars.lastOrNull()?.let { last ->
        val srcTag = if (last.isEstimated) "EST" else "LIVE"
        val dSign = if (last.delta >= 0.0) "+" else "-"
        val cvdSign = if (last.cumulativeDelta >= 0.0) "+" else "-"
        val ua = when {
            last.unfinishedHigh && last.unfinishedLow -> " · UA H/L"
            last.unfinishedHigh -> " · UA High"
            last.unfinishedLow -> " · UA Low"
            else -> ""
        }
        val summary = "FP[$srcTag • ${mode.shortLabel}] Δ$dSign${compactVol(abs(last.delta))} · CVD$cvdSign${compactVol(abs(last.cumulativeDelta))} · ${(cfg.imbalanceRatio * 100).toInt()}%$ua"
        val col = if (last.delta >= 0.0) bullColor else bearColor
        drawTvLabel(tm, summary, 6f, topY + 2f, col, bg = Color(0xDC0B1220), maxW = chartW - 12f)
    }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// Refined 4 YouTube Shorts Strategy Renderers
// ──────────────────────────────────────────────────────────────────────────────────────────────

internal fun DrawScope.drawInsideBarPro(
    snapshot: RefinedShortsSnapshot,
    visibleRange: IntRange,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    bullColor: Color,
    bearColor: Color
) {
    snapshot.insideBars.filter { it.insideIndex in visibleRange }.takeLast(12).forEach { ib ->
        val col = if (ib.isLong) bullColor else bearColor
        val ix = xOf(ib.insideIndex)
        val entryY = yOf(ib.entryPrice).coerceIn(topY, bottomY)
        val slY = yOf(ib.stopLoss).coerceIn(topY, bottomY)
        val endIdx = min(ib.triggerIndex ?: (ib.insideIndex + 3), visibleRange.last)
        val ex = xOf(endIdx).coerceIn(ix + 10f, chartW)
        drawRect(col.copy(alpha = 0.16f), Offset(ix - 3f, min(entryY, slY)), Size((ex - ix + 6f).coerceAtLeast(8f), abs(slY - entryY).coerceAtLeast(2f)))
        drawLine(col.copy(alpha = 0.90f), Offset(ix - 2f, entryY), Offset(ex, entryY), strokeWidth = 1.4f)
        drawTvPill(
            tm = tm,
            text = "${ib.reason} ${ib.qualityScore}",
            centerX = ix,
            topY = if (ib.isLong) max(entryY, slY) + 6f else min(entryY, slY) - 20f,
            chartW = chartW,
            minY = topY,
            maxY = bottomY,
            bgColor = col,
            fgColor = Color.Black
        )
    }
}

internal fun DrawScope.drawFiveEmaReversal(
    snapshot: RefinedShortsSnapshot,
    visibleRange: IntRange,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    bullColor: Color,
    bearColor: Color
) {
    // 5 EMA line
    for (i in (visibleRange.first + 1)..visibleRange.last) {
        val v0 = snapshot.ema5.getOrNull(i - 1) ?: continue
        val v1 = snapshot.ema5.getOrNull(i) ?: continue
        drawLine(Color(0xFFFFD54F).copy(alpha = 0.88f), Offset(xOf(i - 1), yOf(v0).coerceIn(topY, bottomY)), Offset(xOf(i), yOf(v1).coerceIn(topY, bottomY)), strokeWidth = 1.6f)
    }
    snapshot.fiveEmaSignals.filter { it.triggerIndex in visibleRange }.takeLast(10).forEach { sig ->
        val col = if (sig.isLong) bullColor else bearColor
        val tx = xOf(sig.triggerIndex)
        val ty = yOf(sig.entryPrice).coerceIn(topY + 12f, bottomY - 12f)
        val lbl = if (sig.isLong) "5E↑ 1:3" else "5E↓ 1:3"
        drawTvPill(tm, lbl, tx, if (sig.isLong) ty + 8f else ty - 24f, chartW, topY, bottomY, col, Color.Black)
    }
    snapshot.latestFiveEma?.takeIf { it.triggerIndex in visibleRange }?.let { sig ->
        val sx = xOf(sig.triggerIndex)
        val slY = yOf(sig.stopLoss).coerceIn(topY, bottomY)
        val t2Y = yOf(sig.target2).coerceIn(topY, bottomY)
        drawLine(bearColor.copy(alpha = 0.65f), Offset(sx, slY), Offset(chartW, slY), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
        drawLine(bullColor.copy(alpha = 0.65f), Offset(sx, t2Y), Offset(chartW, t2Y), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
    }
}

internal fun DrawScope.drawRefinedFvgIfvg(
    snapshot: RefinedShortsSnapshot,
    visibleRange: IntRange,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer
) {
    snapshot.fvgs.forEach { z ->
        val endIdx = z.endIndex ?: visibleRange.last
        if (endIdx < visibleRange.first || z.startIndex > visibleRange.last) return@forEach
        val sx = xOf(max(z.startIndex, visibleRange.first)).coerceIn(0f, chartW)
        val ex = if (z.endIndex == null) chartW else xOf(min(endIdx, visibleRange.last)).coerceIn(sx + 8f, chartW)
        val yt = yOf(z.high).coerceIn(topY, bottomY)
        val yb = yOf(z.low).coerceIn(topY, bottomY)
        val zTop = min(yt, yb)
        val zH = abs(yb - yt).coerceAtLeast(3f)
        val baseCol = when (z.kind) {
            FvgClassification.BREAKAWAY -> if (z.isBullish) Color(0xFF00E676) else Color(0xFFFF5252)
            FvgClassification.CONTINUATION -> if (z.isBullish) Color(0xFF38BDF8) else Color(0xFFFFAB40)
            FvgClassification.EXHAUSTION -> Color(0xFFFFD54F)
            FvgClassification.INVERSE_BULL -> Color(0xFF00E5FF)
            FvgClassification.INVERSE_BEAR -> Color(0xFFE040FB)
        }
        drawRect(baseCol.copy(alpha = if (z.endIndex == null) 0.16f else 0.06f), Offset(sx, zTop), Size((ex - sx).coerceAtLeast(8f), zH))
        drawRect(
            baseCol.copy(alpha = if (z.endIndex == null) 0.72f else 0.25f),
            Offset(sx, zTop),
            Size((ex - sx).coerceAtLeast(8f), zH),
            style = Stroke(width = if (z.isInverted) 1.5f else 1f, pathEffect = if (z.isInverted) PathEffect.dashPathEffect(floatArrayOf(5f, 3f)) else null)
        )
        drawTvLabel(tm, z.kind.shortLabel, sx + 2f, zTop + 1f, baseCol, bg = Color(0xAA0B1220), maxW = ex - sx)
    }
}

internal fun DrawScope.drawAnti5050Sweeps(
    snapshot: RefinedShortsSnapshot,
    visibleRange: IntRange,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    bullColor: Color,
    bearColor: Color
) {
    // Draw dealing range 50/50 no-trade band (35%–65%) subtly
    if (snapshot.rangeHigh > snapshot.rangeLow) {
        val span = snapshot.rangeHigh - snapshot.rangeLow
        val zHigh = yOf(snapshot.rangeLow + span * 0.65).coerceIn(topY, bottomY)
        val zLow = yOf(snapshot.rangeLow + span * 0.35).coerceIn(topY, bottomY)
        drawRect(
            color = Color(0xFF94A3B8).copy(alpha = 0.06f),
            topLeft = Offset(0f, min(zHigh, zLow)),
            size = Size(chartW, abs(zLow - zHigh).coerceAtLeast(2f))
        )
        drawTvLabel(tm, "50/50 NO-TRADE ZONE", 6f, min(zHigh, zLow) + 2f, Color(0xFF94A3B8), bg = Color(0x880B1220))
    }

    snapshot.sweepSignals.filter { it.index in visibleRange }.takeLast(12).forEach { sw ->
        val col = if (sw.isLong) bullColor else bearColor
        val x = xOf(sw.index)
        val y = yOf(sw.sweepLevel).coerceIn(topY + 12f, bottomY - 12f)
        drawCircle(col, radius = 3.6f, center = Offset(x, y))
        val tag = "${sw.sourceLabel} ${sw.grade} ${if (sw.isLong) "↑" else "↓"}"
        drawTvPill(tm, tag, x, if (sw.isLong) y + 8f else y - 24f, chartW, topY, bottomY, col, Color.Black)
    }
}

internal fun DrawScope.drawHalfTrendEngine(
    snapshot: HalfTrendSnapshot,
    visibleRange: IntRange,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    bullColor: Color,
    bearColor: Color
) {
    if (!snapshot.hasData) return
    // Colored HalfTrend step segments
    for (i in (visibleRange.first + 1)..visibleRange.last) {
        val v0 = snapshot.line.getOrNull(i - 1) ?: continue
        val v1 = snapshot.line.getOrNull(i) ?: continue
        val col = if (snapshot.isBullish.getOrNull(i) == true) bullColor else bearColor
        drawLine(
            color = col.copy(alpha = 0.92f),
            start = Offset(xOf(i - 1), yOf(v0).coerceIn(topY, bottomY)),
            end = Offset(xOf(i), yOf(v1).coerceIn(topY, bottomY)),
            strokeWidth = 2.4f
        )
    }

    // Signals with SL & 3 targets
    snapshot.signals.filter { it.index in visibleRange }.takeLast(10).forEach { sig ->
        val col = if (sig.isLong) Color(0xFF00E676) else Color(0xFFFF5252)
        val x = xOf(sig.index)
        val y = yOf(sig.entryPrice).coerceIn(topY + 14f, bottomY - 14f)
        val lbl = if (sig.isLong) "▲ HT LONG" else "▼ HT SHORT"
        drawTvPill(tm, lbl, x, if (sig.isLong) y + 8f else y - 22f, chartW, topY, bottomY, col, if (sig.isLong) Color.Black else Color.White)
    }

    // Draw SL + T1/T2/T3 lines for the latest signal
    snapshot.latestSignal?.let { sig ->
        val startX = xOf(max(sig.index, visibleRange.first)).coerceIn(0f, chartW)
        val endX = chartW
        val slY = yOf(sig.stopLoss).coerceIn(topY, bottomY)
        drawLine(bearColor.copy(alpha = 0.72f), Offset(startX, slY), Offset(endX, slY), strokeWidth = 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)))
        drawTvLabel(tm, "HT SL", (endX - 40f).coerceAtLeast(startX), (slY - 11f).coerceIn(topY, bottomY - 12f), bearColor, bg = Color(0xBB0B1220))

        sig.targets.forEach { t ->
            val ty = yOf(t.price).coerceIn(topY, bottomY)
            val tCol = if (t.hitIndex != null) Color(0xFF00E676) else Color(0xFF40C4FF)
            drawLine(tCol.copy(alpha = 0.70f), Offset(startX, ty), Offset(endX, ty), strokeWidth = 1.1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
            val mark = if (t.hitIndex != null) "T${t.targetNumber}✓" else "T${t.targetNumber}"
            drawTvLabel(tm, mark, (endX - 30f).coerceAtLeast(startX), (ty - 11f).coerceIn(topY, bottomY - 12f), tCol, bg = Color(0xBB0B1220))
            t.hitIndex?.takeIf { it in visibleRange }?.let { hi ->
                drawTvPill(tm, "✓", xOf(hi), ty - 14f, chartW, topY, bottomY, Color(0xFF00E676), Color.Black)
            }
        }
    }
}

internal fun DrawScope.drawLuxyUtGodMode(
    snapshot: LuxyUtSnapshot,
    visibleRange: IntRange,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    bullColor: Color,
    bearColor: Color
) {
    if (!snapshot.hasData) return
    for (i in (visibleRange.first + 1)..visibleRange.last) {
        val v0 = snapshot.trailLine.getOrNull(i - 1) ?: continue
        val v1 = snapshot.trailLine.getOrNull(i) ?: continue
        val col = if (snapshot.isBullish.getOrNull(i) == true) Color(0xFF00BFA5) else Color(0xFFFF6D00)
        drawLine(col.copy(alpha = 0.85f), Offset(xOf(i - 1), yOf(v0).coerceIn(topY, bottomY)), Offset(xOf(i), yOf(v1).coerceIn(topY, bottomY)), strokeWidth = 1.8f)
    }

    snapshot.signals.filter { it.index in visibleRange }.takeLast(14).forEach { sig ->
        val x = xOf(sig.index)
        val y = yOf(sig.price).coerceIn(topY + 14f, bottomY - 14f)
        if (sig.isFilteredChop) {
            // Subtle muted dot for choppy-filtered signals so users see what the filter rejected
            drawCircle(Color.Gray.copy(alpha = 0.55f), radius = 2.6f, center = Offset(x, y))
        } else {
            val col = if (sig.isLong) bullColor else bearColor
            val txt = if (sig.isLong) "UT↑ ${sig.confidenceScore}" else "UT↓ ${sig.confidenceScore}"
            drawTvPill(tm, txt, x, if (sig.isLong) y + 12f else y - 28f, chartW, topY, bottomY, col, Color.Black)
        }
    }
}

internal fun DrawScope.drawTrendTargetRibbon(
    snapshot: TrendTargetRibbonSnapshot,
    visibleRange: IntRange,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    bullColor: Color,
    bearColor: Color
) {
    if (!snapshot.hasData) return
    val lines = listOf(snapshot.ema8, snapshot.ema13, snapshot.ema21, snapshot.ema34, snapshot.ema55)
    lines.forEachIndexed { idx, series ->
        val width = if (idx == 0 || idx == 4) 1.8f else 1.0f
        val alphaBase = 0.88f - idx * 0.12f
        for (i in (visibleRange.first + 1)..visibleRange.last) {
            val v0 = series.getOrNull(i - 1) ?: continue
            val v1 = series.getOrNull(i) ?: continue
            val trend = snapshot.ribbonTrend.getOrNull(i) ?: 0
            val col = when (trend) {
                1 -> bullColor
                -1 -> bearColor
                else -> Color(0xFFFFB300)
            }
            drawLine(col.copy(alpha = alphaBase), Offset(xOf(i - 1), yOf(v0).coerceIn(topY, bottomY)), Offset(xOf(i), yOf(v1).coerceIn(topY, bottomY)), strokeWidth = width)
        }
    }

    // Target lines + checkmarks on hit bars for the latest ribbon signal
    snapshot.latestSignal?.let { sig ->
        val startX = xOf(max(sig.index, visibleRange.first)).coerceIn(0f, chartW)
        sig.targets.forEach { t ->
            val ty = yOf(t.price).coerceIn(topY, bottomY)
            val col = if (t.hitIndex != null) Color(0xFF00E676) else Color(0xFFCE93D8)
            drawLine(col.copy(alpha = 0.65f), Offset(startX, ty), Offset(chartW, ty), strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)))
            val label = if (t.hitIndex != null) "R T${t.targetNumber}✓" else "R T${t.targetNumber}"
            drawTvLabel(tm, label, startX + 4f, (ty - 11f).coerceIn(topY, bottomY - 12f), col, bg = Color(0xAA0B1220))
            t.hitIndex?.takeIf { it in visibleRange }?.let { hi ->
                drawTvPill(tm, "T${t.targetNumber}✓", xOf(hi), ty - 14f, chartW, topY, bottomY, Color(0xFF00E676), Color.Black)
            }
        }
    }
}

internal fun DrawScope.drawSelfAwareTrend(
    snapshot: SelfAwareTrendSnapshot,
    visibleRange: IntRange,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer,
    bullColor: Color,
    bearColor: Color
) {
    if (!snapshot.hasData) return
    for (i in (visibleRange.first + 1)..visibleRange.last) {
        val v0 = snapshot.trailLine.getOrNull(i - 1) ?: continue
        val v1 = snapshot.trailLine.getOrNull(i) ?: continue
        val er = snapshot.efficiencyRatios.getOrNull(i) ?: 0.5
        val col = if (snapshot.isBullish.getOrNull(i) == true) Color(0xFF26C6DA) else Color(0xFFEC407A)
        drawLine(
            color = col.copy(alpha = (0.45f + er.toFloat() * 0.50f).coerceIn(0.45f, 0.95f)),
            start = Offset(xOf(i - 1), yOf(v0).coerceIn(topY, bottomY)),
            end = Offset(xOf(i), yOf(v1).coerceIn(topY, bottomY)),
            strokeWidth = (1.4f + er.toFloat() * 1.8f)
        )
    }

    snapshot.signals.filter { it.index in visibleRange }.takeLast(12).forEach { sig ->
        val col = if (sig.isLong) Color(0xFF26C6DA) else Color(0xFFEC407A)
        val x = xOf(sig.index)
        val y = yOf(sig.price).coerceIn(topY + 16f, bottomY - 16f)
        val txt = if (sig.isLong) "SA↑ ${sig.cleanlinessScore}/100" else "SA↓ ${sig.cleanlinessScore}/100"
        drawTvPill(tm, txt, x, if (sig.isLong) y + 18f else y - 34f, chartW, topY, bottomY, col, Color.Black)
    }
}

internal fun DrawScope.drawPrecisionSniper(
    snapshot: PrecisionSniperSnapshot,
    visibleRange: IntRange,
    chartW: Float,
    topY: Float,
    bottomY: Float,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    tm: TextMeasurer
) {
    if (!snapshot.hasData) return
    snapshot.signals.filter { it.index in visibleRange }.takeLast(14).forEach { sig ->
        val bgCol = when (sig.grade) {
            SniperGrade.A_PLUS -> if (sig.isLong) Color(0xFF00E676) else Color(0xFFFF1744)
            SniperGrade.A -> if (sig.isLong) Color(0xFF00BFA5) else Color(0xFFFF5252)
            SniperGrade.B -> if (sig.isLong) Color(0xFF69F0AE) else Color(0xFFFF8A80)
        }
        val x = xOf(sig.index)
        val y = yOf(sig.entryPrice).coerceIn(topY + 16f, bottomY - 16f)
        val arrow = if (sig.isLong) "▲" else "▼"
        drawTvPill(
            tm = tm,
            text = "$arrow ${sig.grade.label}",
            centerX = x,
            topY = if (sig.isLong) y + 6f else y - 22f,
            chartW = chartW,
            minY = topY,
            maxY = bottomY,
            bgColor = bgCol,
            fgColor = if (sig.grade == SniperGrade.A_PLUS && !sig.isLong) Color.White else Color.Black
        )
    }

    // Target/SL bracket on the latest Precision Sniper setup
    snapshot.latestSignal?.let { sig ->
        val sx = xOf(max(sig.index, visibleRange.first)).coerceIn(0f, chartW)
        val slY = yOf(sig.stopLoss).coerceIn(topY, bottomY)
        val t1Y = yOf(sig.target1).coerceIn(topY, bottomY)
        drawLine(Color(0xFFFF5252).copy(alpha = 0.72f), Offset(sx, slY), Offset(chartW, slY), strokeWidth = 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 3f)))
        drawLine(Color(0xFF00E676).copy(alpha = 0.72f), Offset(sx, t1Y), Offset(chartW, t1Y), strokeWidth = 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 3f)))
        drawTvLabel(tm, "SNIPER ${sig.grade.label} T1", sx + 4f, (t1Y - 12f).coerceIn(topY, bottomY - 12f), Color(0xFF00E676), bg = Color(0xCC0B1220))
    }
}

private fun DrawScope.drawTvPill(
    tm: TextMeasurer,
    text: String,
    centerX: Float,
    topY: Float,
    chartW: Float,
    minY: Float,
    maxY: Float,
    bgColor: Color,
    fgColor: Color
) {
    val m = tm.measure(text, style = TextStyle(fontSize = 7.5.sp, fontWeight = FontWeight.Bold))
    val w = m.size.width + 8f
    val h = m.size.height + 4f
    val px = (centerX - w / 2f).coerceIn(2f, (chartW - w - 2f).coerceAtLeast(2f))
    val py = topY.coerceIn(minY + 2f, (maxY - h - 2f).coerceAtLeast(minY + 2f))
    drawRoundRect(
        color = bgColor.copy(alpha = 0.94f),
        topLeft = Offset(px, py),
        size = Size(w, h),
        cornerRadius = CornerRadius(4f, 4f)
    )
    drawText(m, topLeft = Offset(px + 4f, py + 2f), color = fgColor)
}

internal fun DrawScope.drawTvLabel(
    tm: TextMeasurer,
    text: String,
    x: Float,
    y: Float,
    fg: Color,
    bg: Color,
    maxW: Float = 240f
) {
    val m = tm.measure(text, style = TextStyle(fontSize = 7.sp, fontWeight = FontWeight.Bold))
    if (m.size.width + 6f > maxW) return
    drawRoundRect(
        color = bg,
        topLeft = Offset(x, y),
        size = Size(m.size.width + 6f, m.size.height + 2f),
        cornerRadius = CornerRadius(3f, 3f)
    )
    drawText(m, topLeft = Offset(x + 3f, y + 1f), color = fg)
}

private fun compactVol(v: Double): String = when {
    v >= 1_000_000.0 -> String.format(Locale.US, "%.1fM", v / 1_000_000.0)
    v >= 1_000.0 -> String.format(Locale.US, "%.1fK", v / 1_000.0)
    v >= 10.0 -> String.format(Locale.US, "%.0f", v)
    else -> String.format(Locale.US, "%.1f", v)
}
