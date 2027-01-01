package com.example.ui.screens.chart

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.core.graphics.toColorInt
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import com.example.data.alerts.PriceAlertCondition
import com.example.domain.chart.ChartDragHelper
import com.example.domain.chart.ChartDragReadout
import com.example.domain.chart.ChartDraggableTarget
import com.example.domain.chart.DraggableLineKind
import com.example.domain.model.MarketSegment
import com.example.domain.model.Position
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.analysis.ChartAnalysis
import com.example.domain.analysis.ChartPatternType
import com.example.domain.analysis.DivergenceKind
import com.example.domain.analysis.EmaCrossSetup
import com.example.domain.analysis.LiquiditySide
import com.example.domain.analysis.LiquidityStatus
import com.example.domain.analysis.SetupState
import com.example.domain.analysis.VwapBandsConfig
import com.example.domain.analysis.VwapSignalKind
import com.example.domain.analysis.ZoneKind
import com.example.domain.analysis.VolumeDeltaHeatmapEngine
import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.EngineeredLiquidityOverlay
import com.example.domain.chart.EngineeredPoolStatus
import com.example.domain.chart.FibonacciLevels
import com.example.domain.chart.LiquidityDeltaProfilerResult
import com.example.domain.chart.Range26Result
import com.example.domain.chart.TrendEmaState
import com.example.domain.chart.TrendikaterrTtcResult
import com.example.domain.chart.TtcMarkerKind
import com.example.domain.engine.MarketClock
import com.example.domain.orderflow.AmdPocAnalysis
import com.example.domain.orderflow.AmdSetupStage
import com.example.domain.pattern.OteFibonacciEvaluation
import com.example.domain.signal.SignalDirection
import java.time.Duration
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.text.font.FontWeight

/** Colours used by the chart canvases (resolved from the theme by the caller). */
data class ChartPalette(
    val bull: Color,
    val bear: Color,
    val amber: Color,
    val violet: Color,
    val cyan: Color,
    val grid: Color,
    val text: Color,
    val muted: Color,
    val primary: Color,
    val canvasBg: Color = Color(0xFF131722),
    val axisDivider: Color = Color(0xFF2A2E39)
)

/** Visible window shared by the price and the lower pane so they stay aligned. */
data class ChartWindow(val start: Int, val end: Int) {
    val count: Int get() = (end - start).coerceAtLeast(1)

    companion object {
        fun of(total: Int, visibleBars: Int, panBars: Int): ChartWindow {
            if (total <= 0) return ChartWindow(0, 0)
            val end = (total - panBars).coerceIn(1, total)
            val start = (end - visibleBars).coerceAtLeast(0)
            return ChartWindow(start, end)
        }
    }
}

private const val AXIS_DP = 58

private fun fmtPrice(v: Double): String = String.format(Locale.US, "%.2f", v)

private fun fmtCompactVol(v: Double): String = when {
    abs(v) >= 1e6 -> String.format(Locale.US, "%.2fM", v / 1e6)
    abs(v) >= 1e3 -> String.format(Locale.US, "%.1fK", v / 1e3)
    else -> String.format(Locale.US, "%.0f", v)
}

private val DASH_STANDARD = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
private val DASH_HTF_FORMING = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))
private val TEXT_STYLE_CACHE = object : LinkedHashMap<Triple<ULong, Int, Boolean>, TextStyle>(32, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Triple<ULong, Int, Boolean>, TextStyle>?): Boolean = size > 64
}

private fun cachedTextStyle(color: Color, sizeSp: Int, bold: Boolean): TextStyle {
    val key = Triple(color.value, sizeSp, bold)
    synchronized(TEXT_STYLE_CACHE) {
        return TEXT_STYLE_CACHE.getOrPut(key) {
            TextStyle(
                color = color,
                fontSize = sizeSp.sp,
                fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal
            )
        }
    }
}

private fun DrawScope.safeText(
    tm: TextMeasurer,
    text: String,
    x: Float,
    y: Float,
    color: Color,
    sizeSp: Int = 9,
    bold: Boolean = false
) {
    if (text.isEmpty() || x > size.width || y > size.height || y < -18f) return
    // drawText throws if the remaining layout space is negative, so clamp inside the canvas.
    val maxX = (size.width - 28f).coerceAtLeast(0f)
    val maxY = (size.height - 14f).coerceAtLeast(0f)
    val cx = x.coerceIn(0f, maxX)
    val cy = y.coerceIn(0f, maxY)
    drawText(
        textMeasurer = tm,
        text = text,
        topLeft = Offset(cx, cy),
        style = cachedTextStyle(color, sizeSp, bold),
        maxLines = 1
    )
}

private fun DrawScope.drawAxisPricePill(
    tm: TextMeasurer,
    chartW: Float,
    axisW: Float,
    yPos: Float,
    label: String,
    bgColor: Color,
    textColor: Color = Color.White
) {
    val pillH = 16f
    val top = (yPos - pillH / 2f).coerceIn(1f, (size.height - pillH - 1f).coerceAtLeast(1f))
    drawRoundRect(
        color = bgColor,
        topLeft = Offset(chartW + 1f, top),
        size = Size((axisW - 2f).coerceAtLeast(24f), pillH),
        cornerRadius = CornerRadius(3f, 3f)
    )
    safeText(tm, label, chartW + 4f, top + 2f, textColor, sizeSp = 8, bold = true)
}

private fun DrawScope.seriesPath(
    values: List<Double?>,
    window: ChartWindow,
    x: (Int) -> Float,
    y: (Double) -> Float
): Path {
    val path = Path()
    var penDown = false
    for (i in window.start until window.end) {
        val v = values.getOrNull(i)
        if (v == null || v.isNaN()) {
            penDown = false
            continue
        }
        if (!penDown) {
            path.moveTo(x(i), y(v))
            penDown = true
        } else {
            path.lineTo(x(i), y(v))
        }
    }
    return path
}

private fun DrawScope.hLine(
    yPos: Float,
    fromX: Float,
    toX: Float,
    color: Color,
    width: Float = 1.2f,
    dashed: Boolean = false
) {
    if (yPos < 0f || yPos > size.height) return
    drawLine(
        color = color,
        start = Offset(fromX, yPos),
        end = Offset(toX, yPos),
        strokeWidth = width,
        pathEffect = if (dashed) DASH_STANDARD else null
    )
}

@Composable
fun PriceChartCanvas(
    analysis: ChartAnalysis,
    overlays: ChartOverlays,
    window: ChartWindow,
    focusSetup: EmaCrossSetup?,
    palette: ChartPalette,
    modifier: Modifier = Modifier,
    measureMode: Boolean = false,
    measureStartIndex: Int? = null,
    measureEndIndex: Int? = null,
    selectedPatternId: String? = null,
    onPatternTap: (String) -> Unit = {},
    selectedZonexSetupId: String? = null,
    onZonexSetupTap: (String) -> Unit = {},
    onMeasureTap: (Int) -> Unit = {},
    onPinchZoom: (Float) -> Unit = {},
    onPanBars: (Int) -> Unit = {},
    tradeOverlayLines: List<ChartTradeOverlayLine> = emptyList(),
    symbol: String = "",
    isLiveStream: Boolean = true,
    priceAlertLines: List<ChartPriceAlertLine> = emptyList(),
    pricePickActive: Boolean = false,
    onPriceTap: (Double) -> Unit = {},
    amdPocAnalysis: AmdPocAnalysis? = null,
    camarillaLevels: CamarillaLevels? = null,
    fibonacciLevels: FibonacciLevels? = null,
    engineeredLiquidity: EngineeredLiquidityOverlay? = null,
    trendikaterrTtc: TrendikaterrTtcResult? = null,
    liquidityProfiler: LiquidityDeltaProfilerResult? = null,
    oteEvaluation: OteFibonacciEvaluation? = null,
    range26Result: Range26Result? = null,
    /** Demand/supply zones from [com.example.domain.zones.SupplyDemandZones], indexed into analysis.candles. */
    sdZones: List<com.example.domain.zones.SupplyDemandZone> = emptyList(),
    draggablePosition: Position? = null,
    segment: MarketSegment = MarketSegment.NSE,
    tickSize: Double = 0.05,
    onMoveAlertLine: (alertId: String, newPrice: Double) -> Unit = { _, _ -> },
    onMovePositionRiskLine: (isSl: Boolean, newPrice: Double) -> Unit = { _, _ -> },
    onMoveDraftRiskLine: (isSl: Boolean, newPrice: Double) -> Unit = { _, _ -> },
    vwapBandsConfig: VwapBandsConfig = VwapBandsConfig(),
    vwapWallConfluence: com.example.domain.analysis.VwapWallConfluenceResult? = null,
    confirmedCandleSignals: List<com.example.domain.analysis.VwapConfirmedCandleSignal> = emptyList(),
    showConfirmedCandles: Boolean = true
) {
    val tm = rememberTextMeasurer()
    var crosshairIndex by remember(analysis.candles.size, measureMode) { mutableStateOf<Int?>(null) }
    val priceBoundsRef = remember { doubleArrayOf(0.0, 0.0, 0.0, 0.0) } // [hi, lo, topHudH, plotH]
    var activeDragTarget by remember { mutableStateOf<ChartDraggableTarget?>(null) }
    var activeDragReadout by remember { mutableStateOf<ChartDragReadout?>(null) }
    val draggableTargets = remember(priceAlertLines, tradeOverlayLines) {
        buildList {
            priceAlertLines.filter { it.isActive }.forEach { al ->
                add(ChartDraggableTarget(al.id, DraggableLineKind.ALERT, al.price, al.label, al.colorHex))
            }
            tradeOverlayLines.forEach { tl ->
                when (tl.label) {
                    "POS SL" -> add(ChartDraggableTarget("POS_SL", DraggableLineKind.POS_SL, tl.price, tl.label, tl.colorHex))
                    "POS TGT" -> add(ChartDraggableTarget("POS_TGT", DraggableLineKind.POS_TARGET, tl.price, tl.label, tl.colorHex))
                    "DRAFT SL" -> add(ChartDraggableTarget("DRAFT_SL", DraggableLineKind.DRAFT_SL, tl.price, tl.label, tl.colorHex))
                    "DRAFT TGT" -> add(ChartDraggableTarget("DRAFT_TGT", DraggableLineKind.DRAFT_TARGET, tl.price, tl.label, tl.colorHex))
                }
            }
        }
    }
    val latestTargets by rememberUpdatedState(draggableTargets)
    val latestPos by rememberUpdatedState(draggablePosition)
    val latestSegment by rememberUpdatedState(segment)
    val latestTick by rememberUpdatedState(tickSize)
    val latestMoveAlert by rememberUpdatedState(onMoveAlertLine)
    val latestMovePos by rememberUpdatedState(onMovePositionRiskLine)
    val latestMoveDraft by rememberUpdatedState(onMoveDraftRiskLine)

    val lastVisibleAtRightEdge = analysis.candles.isNotEmpty() && window.end >= analysis.candles.size
    val motionState = rememberLiveCandleMotionState(
        seriesKey = "$symbol|${analysis.timeframe.name}",
        lastCandle = analysis.candles.lastOrNull(),
        enableLivePulse = isLiveStream && lastVisibleAtRightEdge
    )
    val anyAlertCrossed = remember(priceAlertLines) { priceAlertLines.any { it.isRecentlyCrossed } }
    val alertCrossPulseState = if (anyAlertCrossed) {
        val t = rememberInfiniteTransition(label = "canvas_alert_cross_pulse")
        t.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 680, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "canvas_alert_cross_alpha"
        )
    } else {
        remember { mutableStateOf(1f) }
    }
    val vwapEnvelopeBands = if (overlays.vwapProBands && analysis.vwapPro.hasData) {
        analysis.vwapPro.sessionBands
    } else {
        analysis.vwap
    }
    val vwapEnvelopeMotion = rememberVwapEnvelopeMotionState(
        seriesKey = "$symbol|${analysis.timeframe.name}",
        bands = vwapEnvelopeBands,
        enabled = overlays.vwapProBands || overlays.vwapBands
    )
    val heatmapSnapshot = remember(
        analysis.candles,
        analysis.tvFootprint,
        window.start,
        window.end,
        overlays.volumeHeatmap,
        overlays.deltaHeatmap
    ) {
        if ((overlays.volumeHeatmap || overlays.deltaHeatmap) && window.end > window.start) {
            VolumeDeltaHeatmapEngine.computeHeatmap(
                candles = analysis.candles,
                footprint = analysis.tvFootprint,
                startIdx = window.start,
                endIdxExclusive = window.end,
                rowCount = 28
            )
        } else {
            null
        }
    }
    val dualSpineProfile = remember(
        analysis.candles,
        analysis.tvFootprint,
        window.start,
        window.end,
        overlays.volumeProfile,
        overlays.deltaProfile
    ) {
        if ((overlays.volumeProfile || overlays.deltaProfile) && window.end > window.start) {
            VolumeDeltaHeatmapEngine.computeDualSpineProfile(
                candles = analysis.candles,
                footprint = analysis.tvFootprint,
                startIdx = window.start,
                endIdxExclusive = window.end,
                binCount = 34
            )
        } else {
            null
        }
    }

    val interactiveModifier = modifier
        .pointerInput(measureMode) {
            if (!measureMode) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val targets = latestTargets
                    val hi = priceBoundsRef[0]
                    val lo = priceBoundsRef[1]
                    val topHudH = priceBoundsRef[2].toFloat()
                    val plotH = priceBoundsRef[3].toFloat()
                    if (targets.isEmpty() || hi <= lo || plotH <= 10f) return@awaitEachGesture
                    val slopPx = 20.dp.toPx()
                    val hitTarget = targets.minByOrNull { target ->
                        val lineY = topHudH + ((hi - target.price) / (hi - lo) * plotH).toFloat()
                        abs(down.position.y - lineY)
                    }?.takeIf { target ->
                        val lineY = topHudH + ((hi - target.price) / (hi - lo) * plotH).toFloat()
                        abs(down.position.y - lineY) <= slopPx
                    } ?: return@awaitEachGesture

                    val dragStart = awaitVerticalTouchSlopOrCancellation(down.id) { change, _ ->
                        change.consume()
                    } ?: return@awaitEachGesture

                    activeDragTarget = hitTarget
                    fun priceAtY(y: Float): Double {
                        val frac = ((y - topHudH) / plotH).coerceIn(0f, 1f)
                        return hi - frac * (hi - lo)
                    }
                    activeDragReadout = ChartDragHelper.computeProjectedReadout(
                        target = hitTarget,
                        rawNewPrice = priceAtY(dragStart.position.y),
                        position = latestPos,
                        segment = latestSegment,
                        tickSize = latestTick
                    )
                    val finished = verticalDrag(dragStart.id) { change ->
                        change.consume()
                        activeDragReadout = ChartDragHelper.computeProjectedReadout(
                            target = hitTarget,
                            rawNewPrice = priceAtY(change.position.y),
                            position = latestPos,
                            segment = latestSegment,
                            tickSize = latestTick
                        )
                    }
                    val committed = activeDragReadout
                    if (finished && committed != null && committed.newPrice > 0.0) {
                        when (hitTarget.kind) {
                            DraggableLineKind.ALERT -> latestMoveAlert(hitTarget.id, committed.newPrice)
                            DraggableLineKind.POS_SL -> latestMovePos(true, committed.newPrice)
                            DraggableLineKind.POS_TARGET -> latestMovePos(false, committed.newPrice)
                            DraggableLineKind.DRAFT_SL -> latestMoveDraft(true, committed.newPrice)
                            DraggableLineKind.DRAFT_TARGET -> latestMoveDraft(false, committed.newPrice)
                        }
                    }
                    activeDragTarget = null
                    activeDragReadout = null
                }
            }
        }
        .pointerInput(measureMode, pricePickActive, window.start, window.end, overlays.chartPatterns, analysis.chartPatterns) {
            detectTapGestures { offset ->
                if (pricePickActive) {
                    val hi = priceBoundsRef[0]
                    val lo = priceBoundsRef[1]
                    val topHudH = priceBoundsRef[2].toFloat()
                    val plotH = priceBoundsRef[3].toFloat()
                    if (hi > lo && plotH > 10f) {
                        val frac = ((offset.y - topHudH) / plotH).coerceIn(0f, 1f)
                        val tappedPrice = hi - frac * (hi - lo)
                        if (tappedPrice.isFinite() && tappedPrice > 0.0) {
                            onPriceTap(tappedPrice)
                            return@detectTapGestures
                        }
                    }
                }
                val axisW = AXIS_DP.dp.toPx()
                val chartW = (size.width - axisW).coerceAtLeast(1f)
                val barW = chartW / window.count
                val idx = (window.start + (offset.x / barW).toInt())
                    .coerceIn(window.start, (window.end - 1).coerceAtLeast(window.start))
                if (measureMode) {
                    onMeasureTap(idx)
                } else {
                    val hitZonex = if (overlays.zonexScanners) {
                        analysis.zonexOverlay.setups.firstOrNull { s ->
                            idx in (s.startIndex - 2)..(s.endIndex + 3)
                        }
                    } else null
                    val hitPattern = if (overlays.chartPatterns) {
                        analysis.chartPatterns.firstOrNull { pat ->
                            idx in (pat.startIndex - 2)..(pat.endIndex + 4)
                        }
                    } else null
                    when {
                        hitZonex != null -> onZonexSetupTap(hitZonex.id)
                        hitPattern != null -> onPatternTap(hitPattern.id)
                        else -> crosshairIndex = if (crosshairIndex == idx) null else idx
                    }
                }
            }
        }
        .pointerInput(measureMode, window.count) {
            if (!measureMode) {
                detectTransformGestures { _, pan, zoom, _ ->
                    if (abs(zoom - 1f) > 0.03f) {
                        crosshairIndex = null
                        onPinchZoom(zoom)
                    }
                    val axisW = AXIS_DP.dp.toPx()
                    val chartW = (size.width - axisW).coerceAtLeast(1f)
                    val barW = (chartW / window.count).coerceAtLeast(1f)
                    val barsShift = (pan.x / barW).roundToInt()
                    if (barsShift != 0) {
                        crosshairIndex = null
                        onPanBars(barsShift)
                    }
                }
            }
        }

    Canvas(modifier = interactiveModifier) {
        val candles = analysis.candles
        if (candles.isEmpty() || window.end <= window.start) return@Canvas
        val axisW = AXIS_DP.dp.toPx()
        val timeAxisH = 20.dp.toPx()
        val topHudH = 20.dp.toPx()
        val chartW = size.width - axisW
        val plotBottom = (size.height - timeAxisH).coerceAtLeast(topHudH + 40f)
        val plotH = (plotBottom - topHudH).coerceAtLeast(30f)
        val barW = chartW / window.count

        // TradingView dark chart background & crisp axis borders
        drawRect(palette.canvasBg, Offset.Zero, size)
        drawLine(palette.axisDivider, Offset(chartW, 0f), Offset(chartW, size.height), strokeWidth = 1f)
        drawLine(palette.axisDivider, Offset(0f, plotBottom), Offset(size.width, plotBottom), strokeWidth = 1f)

        val expectedSeriesKey = "$symbol|${analysis.timeframe.name}"
        val rawTipTs = candles.lastOrNull()?.timestamp?.epochSecond
        val hasAnimatedTip = candles.isNotEmpty() &&
            (candles.lastIndex in window.start until window.end) &&
            motionState.settledSeriesKeyState.value == expectedSeriesKey &&
            motionState.settledTimestampSecState.value == rawTipTs &&
            motionState.animClose.value > 0f &&
            motionState.animHigh.value > 0f &&
            motionState.animLow.value > 0f
        val tipOpen = candles.lastOrNull()?.open ?: 0.0
        val tipClose = if (hasAnimatedTip) motionState.animClose.value.toDouble() else (candles.lastOrNull()?.close ?: 0.0)
        val tipHigh = if (hasAnimatedTip) max(motionState.animHigh.value.toDouble(), max(tipOpen, tipClose)) else (candles.lastOrNull()?.high ?: 0.0)
        val tipLow = if (hasAnimatedTip) min(motionState.animLow.value.toDouble(), min(tipOpen, tipClose)) else (candles.lastOrNull()?.low ?: 0.0)

        var hi = Double.NEGATIVE_INFINITY
        var lo = Double.POSITIVE_INFINITY
        var maxVol = 0.0
        for (i in window.start until window.end) {
            val cHigh = if (hasAnimatedTip && i == candles.lastIndex) tipHigh else candles[i].high
            val cLow = if (hasAnimatedTip && i == candles.lastIndex) tipLow else candles[i].low
            hi = max(hi, cHigh)
            lo = min(lo, cLow)
            maxVol = max(maxVol, candles[i].volume)
        }
        if (!hi.isFinite() || !lo.isFinite()) return@Canvas
        val pad = (hi - lo).coerceAtLeast(hi * 0.001) * 0.09
        hi += pad
        lo -= pad
        priceBoundsRef[0] = hi
        priceBoundsRef[1] = lo
        priceBoundsRef[2] = topHudH.toDouble()
        priceBoundsRef[3] = plotH.toDouble()
        val span = (hi - lo).coerceAtLeast(1e-9)
        val xOf: (Int) -> Float = { i -> ((i - window.start) + 0.5f) * barW }
        val yOf: (Double) -> Float = { p -> topHudH + ((hi - p) / span * plotH).toFloat() }

        // Subtle TradingView horizontal grid + right price axis labels
        for (k in 0..4) {
            val p = lo + span * k / 4.0
            val yy = yOf(p)
            hLine(yy, 0f, chartW, palette.grid.copy(alpha = 0.45f), 0.7f)
            safeText(tm, fmtPrice(p), chartW + 5f, yy - 6f, palette.muted, sizeSp = 8)
        }

        // TradingView-style IST Time Axis (bottom strip + subtle vertical grid)
        val timeTicks = 5
        val isIntraday = analysis.timeframe.isIntraday
        for (t in 0 until timeTicks) {
            val frac = (t + 0.5f) / timeTicks
            val idx = (window.start + (frac * window.count).toInt()).coerceIn(window.start, window.end - 1)
            val tx = xOf(idx)
            drawLine(palette.grid.copy(alpha = 0.35f), Offset(tx, topHudH), Offset(tx, plotBottom), strokeWidth = 0.7f)
            val tsMillis = candles[idx].timestamp.toEpochMilli()
            val label = if (isIntraday) {
                MarketClock.formatIstShortTime(tsMillis)
            } else {
                MarketClock.formatIstDate(tsMillis).take(6)
            }
            safeText(tm, label, (tx - 16f).coerceIn(2f, chartW - 36f), plotBottom + 4f, palette.muted, 8)
        }

        // Translucent TradingView bottom volume bars (bottom 16% of plot area)
        if (overlays.volume && maxVol > 0.0) {
            val volAreaH = plotH * 0.16f
            val volBarW = (barW * 0.68f).coerceAtLeast(1f)
            for (i in window.start until window.end) {
                val c = candles[i]
                val vh = ((c.volume / maxVol) * volAreaH).toFloat().coerceAtLeast(1f)
                val vCol = (if (c.close >= c.open) palette.bull else palette.bear).copy(alpha = 0.22f)
                drawRect(vCol, Offset(xOf(i) - volBarW / 2f, plotBottom - vh), Size(volBarW, vh))
            }
        }

        // HeatCharting-inspired Volume & Delta Heatmaps (drawn behind candles for crisp legibility)
        if (heatmapSnapshot != null && heatmapSnapshot.hasData) {
            if (overlays.volumeHeatmap) {
                drawVolumeHeatmap(
                    snapshot = heatmapSnapshot,
                    barW = barW,
                    chartW = chartW,
                    topHudH = topHudH,
                    plotBottom = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm
                )
            }
            if (overlays.deltaHeatmap) {
                drawDeltaHeatmap(
                    snapshot = heatmapSnapshot,
                    barW = barW,
                    chartW = chartW,
                    topHudH = topHudH,
                    plotBottom = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm,
                    offsetLegendY = overlays.volumeHeatmap
                )
            }
        }

        // Premium / discount shading of the dealing range
        val range = analysis.smc.dealingRange
        if (overlays.premiumDiscount && range != null) {
            val eqY = yOf(range.equilibrium)
            val topY = yOf(range.high).coerceAtLeast(0f)
            val botY = yOf(range.low).coerceAtMost(size.height)
            drawRect(palette.bear.copy(alpha = 0.06f), Offset(0f, topY), Size(chartW, (eqY - topY).coerceAtLeast(0f)))
            drawRect(palette.bull.copy(alpha = 0.06f), Offset(0f, eqY), Size(chartW, (botY - eqY).coerceAtLeast(0f)))
            hLine(eqY, 0f, chartW, palette.muted, 1f, dashed = true)
            safeText(tm, "EQ", 4f, eqY - 12f, palette.muted)
            safeText(tm, "Premium", 4f, topY + 2f, palette.bear)
            safeText(tm, "Discount", 4f, botY - 14f, palette.bull)
        }

        // Pivots + CPR
        val pv = analysis.pivots
        if (overlays.pivots && pv != null) {
            val tcY = yOf(pv.cprTop)
            val bcY = yOf(pv.cprBottom)
            drawRect(palette.primary.copy(alpha = 0.08f), Offset(0f, min(tcY, bcY)), Size(chartW, abs(bcY - tcY)))
            pv.namedLevels().forEach { (name, level) ->
                val c = when {
                    name.startsWith("R") -> palette.bear
                    name.startsWith("S") -> palette.bull
                    else -> palette.primary
                }
                val yy = yOf(level)
                hLine(yy, 0f, chartW, c.copy(alpha = 0.7f), if (name == "P") 1.6f else 1f, dashed = name != "P")
                safeText(tm, name, chartW - 22f, yy - 12f, c)
            }
        }

        // Camarilla Pivot Levels (PP, H1–H4, L1–L4)
        if (overlays.camarillaLevels && camarillaLevels != null) {
            camarillaLevels.namedLevels().forEach { (name, level) ->
                val yy = yOf(level)
                if (yy in topHudH..plotBottom) {
                    val col = when (name) {
                        "H4", "H3" -> palette.bear
                        "H2", "H1" -> palette.amber
                        "PP" -> palette.muted
                        "L1", "L2" -> palette.cyan
                        else -> palette.bull
                    }
                    val isMajor = name == "H4" || name == "H3" || name == "L3" || name == "L4" || name == "PP"
                    hLine(
                        yPos = yy,
                        fromX = 0f,
                        toX = chartW,
                        color = col.copy(alpha = if (isMajor) 0.85f else 0.55f),
                        width = if (isMajor) 1.4f else 0.9f,
                        dashed = name != "PP"
                    )
                    safeText(tm, "Cam $name ${fmtPrice(level)}", 6f, yy - 11f, col, sizeSp = 8, bold = isMajor)
                    if (name == "H4" || name == "L4" || name == "PP") {
                        drawAxisPricePill(tm, chartW, axisW, yy, "$name ${fmtPrice(level)}", col.copy(alpha = 0.85f), Color.White)
                    }
                }
            }
        }

        // Fibonacci Levels (Daily Fib Pivots P, R1–R3, S1–S3 + Swing Retracement Golden Zone)
        if (overlays.fibonacciLevels && fibonacciLevels != null) {
            val fib382 = fibonacciLevels.retracements.firstOrNull { it.ratio == 0.382 }?.price
            val fib618 = fibonacciLevels.retracements.firstOrNull { it.ratio == 0.618 }?.price
            if (fib382 != null && fib618 != null) {
                val topY = min(yOf(fib382), yOf(fib618)).coerceIn(topHudH, plotBottom)
                val botY = max(yOf(fib382), yOf(fib618)).coerceIn(topY, plotBottom)
                if (botY - topY > 2f) {
                    drawRect(
                        color = palette.amber.copy(alpha = 0.08f),
                        topLeft = Offset(0f, topY),
                        size = Size(chartW, botY - topY)
                    )
                }
            }
            fibonacciLevels.retracements.forEach { ret ->
                val yy = yOf(ret.price)
                if (yy in topHudH..plotBottom) {
                    val isGolden = ret.ratio == 0.618 || ret.ratio == 0.500 || ret.ratio == 0.382
                    val col = if (isGolden) palette.amber else palette.violet
                    hLine(yy, 0f, chartW, col.copy(alpha = if (isGolden) 0.72f else 0.45f), if (isGolden) 1.2f else 0.9f, dashed = true)
                    safeText(tm, "${ret.label} ${fmtPrice(ret.price)}", chartW - 86f, yy - 11f, col, sizeSp = 8, bold = isGolden)
                }
            }
            fibonacciLevels.pivotNamedLevels().forEach { (name, level) ->
                val yy = yOf(level)
                if (yy in topHudH..plotBottom) {
                    val col = when {
                        name.contains("R") -> palette.bear
                        name.contains("S") -> palette.bull
                        else -> palette.primary
                    }
                    hLine(yy, 0f, chartW, col.copy(alpha = 0.78f), if (name == "Fib P") 1.6f else 1.1f, dashed = name != "Fib P")
                    safeText(tm, "$name ${fmtPrice(level)}", 6f, yy - 11f, col, sizeSp = 8, bold = name == "Fib P")
                }
            }
        }

        // OTE Fibonacci 5m (0.618 - 0.790 Golden Zone + 0.705 sweet spot + 1.00 SL + BoS + Targets)
        if (overlays.oteFib && oteEvaluation != null) {
            val ote = oteEvaluation
            val fromIdx = ote.originBarIndex.coerceIn(window.start, (window.end - 1).coerceAtLeast(window.start))
            val startX = xOf(fromIdx)
            val zoneTopPrice = max(ote.level618, ote.level790)
            val zoneBotPrice = min(ote.level618, ote.level790)
            val topY = yOf(zoneTopPrice).coerceIn(topHudH, plotBottom)
            val botY = yOf(zoneBotPrice).coerceIn(topY + 2f, plotBottom)
            drawRect(
                color = palette.amber.copy(alpha = 0.16f),
                topLeft = Offset(startX, topY),
                size = Size((chartW - startX).coerceAtLeast(12f), (botY - topY).coerceAtLeast(2f))
            )
            drawRect(
                color = palette.amber.copy(alpha = 0.65f),
                topLeft = Offset(startX, topY),
                size = Size((chartW - startX).coerceAtLeast(12f), (botY - topY).coerceAtLeast(2f)),
                style = Stroke(1.0f)
            )
            val oteLevels = listOf(
                Triple(ote.level618, palette.amber, "0.618" to true),
                Triple(ote.level705, Color(0xFFFFD54F), "0.705 OTE" to false),
                Triple(ote.level790, palette.amber, "0.790" to true),
                Triple(ote.brokenLevel, palette.cyan, "BoS" to true),
                Triple(ote.stopLoss, palette.bear, "1.00 SL" to true),
                Triple(ote.entryPrice, palette.primary, "OTE ENT" to false),
                Triple(ote.target1, palette.bull, "OTE T1" to true),
                Triple(ote.target2, palette.bull, "OTE T2" to true)
            )
            oteLevels.forEach { (price, col, tagDash) ->
                if (!price.isFinite()) return@forEach
                val yy = yOf(price)
                if (yy !in topHudH..plotBottom) return@forEach
                hLine(yy, startX, chartW, col.copy(alpha = 0.90f), width = if (tagDash.second) 1.2f else 1.7f, dashed = tagDash.second)
                safeText(tm, "${tagDash.first} ${fmtPrice(price)}", startX + 4f, yy - 11f, col, sizeSp = 8, bold = !tagDash.second)
            }
            drawAxisPricePill(tm, chartW, axisW, yOf(ote.stopLoss).coerceIn(topHudH + 6f, plotBottom - 6f), "SL ${fmtPrice(ote.stopLoss)}", palette.bear)
            drawAxisPricePill(tm, chartW, axisW, yOf(ote.target1).coerceIn(topHudH + 6f, plotBottom - 6f), "T1 ${fmtPrice(ote.target1)}", palette.bull, Color.Black)
        }

        // Automated 2.6 Range Calculator (Anchor range / 2.6 step projections)
        if (overlays.range26 && range26Result != null) {
            val r26 = range26Result
            val fromIdx = r26.anchorIndex.coerceIn(window.start, (window.end - 1).coerceAtLeast(window.start))
            val startX = xOf(fromIdx)
            val topY = yOf(r26.anchorHigh).coerceIn(topHudH, plotBottom)
            val botY = yOf(r26.anchorLow).coerceIn(topY + 2f, plotBottom)
            val accent26 = palette.cyan
            drawRect(
                color = accent26.copy(alpha = 0.12f),
                topLeft = Offset(startX, topY),
                size = Size((chartW - startX).coerceAtLeast(12f), (botY - topY).coerceAtLeast(2f))
            )
            drawRect(
                color = accent26.copy(alpha = 0.65f),
                topLeft = Offset(startX, topY),
                size = Size((chartW - startX).coerceAtLeast(12f), (botY - topY).coerceAtLeast(2f)),
                style = Stroke(1.0f)
            )
            val r26Levels = listOf(
                Triple(r26.bullLevel26, palette.bull, "2.6x +100%"),
                Triple(r26.bullLevel2, palette.bull.copy(alpha = 0.85f), "+2/2.6"),
                Triple(r26.bullLevel1, palette.cyan, "+1/2.6"),
                Triple(r26.anchorHigh, accent26, "R2.6 HI"),
                Triple(r26.anchorLow, accent26, "R2.6 LO"),
                Triple(r26.bearLevel1, palette.amber, "-1/2.6"),
                Triple(r26.bearLevel2, palette.bear.copy(alpha = 0.85f), "-2/2.6"),
                Triple(r26.bearLevel26, palette.bear, "-2.6x -100%")
            )
            r26Levels.forEach { (price, col, tag) ->
                if (!price.isFinite()) return@forEach
                val yy = yOf(price)
                if (yy !in topHudH..plotBottom) return@forEach
                hLine(yy, startX, chartW, col.copy(alpha = 0.88f), width = 1.2f, dashed = true)
                safeText(tm, "$tag ${fmtPrice(price)}", startX + 4f, yy - 11f, col, sizeSp = 8, bold = false)
            }
        }

        // ICT Engineered Liquidity (EQH/EQL stop pools, clean trendlines, S&R boxes & Sweeps + MSS)
        if (overlays.engineeredLiquidity && engineeredLiquidity != null) {
            engineeredLiquidity.boxes
                .filter { it.endIndex >= window.start && it.startIndex < window.end }
                .forEach { box ->
                    val left = xOf(max(box.startIndex, window.start)) - barW * 0.5f
                    val right = xOf(min(box.endIndex, window.end - 1)) + barW * 0.5f
                    val topY = yOf(box.high).coerceIn(topHudH, plotBottom)
                    val botY = yOf(box.low).coerceIn(topY + 2f, plotBottom)
                    drawRect(palette.cyan.copy(alpha = 0.10f), Offset(left, topY), Size((right - left).coerceAtLeast(4f), botY - topY))
                    drawRect(palette.cyan.copy(alpha = 0.65f), Offset(left, topY), Size((right - left).coerceAtLeast(4f), botY - topY), style = Stroke(1f))
                    safeText(tm, "S&R LIQ BOX", left + 3f, (topY - 11f).coerceAtLeast(topHudH), palette.cyan, sizeSp = 8, bold = true)
                }

            engineeredLiquidity.trendlines
                .filter { it.endIndex >= window.start && it.startIndex < window.end }
                .forEach { tl ->
                    val sIdx = tl.startIndex.coerceIn(window.start, window.end - 1)
                    val eIdx = tl.endIndex.coerceIn(window.start, window.end - 1)
                    val col = if (tl.isBuySide) palette.bear else palette.bull
                    drawLine(
                        color = col.copy(alpha = 0.88f),
                        start = Offset(xOf(sIdx), yOf(tl.priceAt(sIdx)).coerceIn(topHudH, plotBottom)),
                        end = Offset(xOf(eIdx), yOf(tl.priceAt(eIdx)).coerceIn(topHudH, plotBottom)),
                        strokeWidth = 1.8f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
                    )
                    safeText(
                        tm,
                        "$$$ TL (${tl.touchCount}t)",
                        xOf(eIdx).coerceIn(6f, (chartW - 64f).coerceAtLeast(6f)),
                        yOf(tl.priceAt(eIdx)).coerceIn(topHudH + 4f, plotBottom - 12f) - 11f,
                        col,
                        sizeSp = 8,
                        bold = true
                    )
                }

            engineeredLiquidity.clusters.forEach { cl ->
                if (cl.startIndex >= window.end) return@forEach
                val yy = yOf(cl.price)
                if (yy !in topHudH..plotBottom) return@forEach
                val fromX = xOf(max(cl.startIndex, window.start))
                val toX = cl.sweepIndex?.takeIf { it in window.start until window.end }?.let { xOf(it) } ?: chartW
                val col = when {
                    cl.status == EngineeredPoolStatus.SWEPT -> palette.amber
                    cl.isBuySide -> palette.bear
                    else -> palette.bull
                }
                hLine(yy, fromX, toX, col.copy(alpha = 0.9f), width = 1.4f, dashed = true)
                cl.touchIndices.filter { it in window.start until window.end }.forEach { tIdx ->
                    drawCircle(col, radius = 3.2f, center = Offset(xOf(tIdx), yy))
                }
                safeText(
                    tm,
                    "${cl.kind.shortLabel} (${cl.status.label})",
                    (fromX + 4f).coerceAtMost(chartW - 88f),
                    if (cl.isBuySide) yy - 12f else yy + 2f,
                    col,
                    sizeSp = 8,
                    bold = true
                )
            }

            engineeredLiquidity.sweeps
                .filter { it.index in window.start until window.end }
                .forEach { sw ->
                    val sx = xOf(sw.index)
                    val sy = yOf(sw.sweepExtreme).coerceIn(topHudH + 8f, plotBottom - 10f)
                    val col = if (sw.direction == SignalDirection.LONG) palette.bull else palette.bear
                    drawCircle(col.copy(alpha = 0.28f), radius = 8.5f, center = Offset(sx, sy))
                    drawCircle(col, radius = 3.8f, center = Offset(sx, sy))
                    val pillW = (sw.sourceLabel.length * 5.2f + 10f).coerceIn(58f, 118f)
                    val pillX = (sx - pillW / 2f).coerceIn(4f, (chartW - pillW - 4f).coerceAtLeast(4f))
                    val pillY = if (sw.direction == SignalDirection.LONG) (sy + 6f).coerceAtMost(plotBottom - 16f)
                    else (sy - 20f).coerceAtLeast(topHudH + 2f)
                    drawRoundRect(
                        color = col.copy(alpha = 0.92f),
                        topLeft = Offset(pillX, pillY),
                        size = Size(pillW, 14f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    safeText(tm, sw.sourceLabel, pillX + 4f, pillY + 1f, Color.Black, sizeSp = 8, bold = true)
                }
        }

        // Universal Back-to-Back Dual-Spine Volume & Delta Profile (works on ALL symbols/charts)
        if (dualSpineProfile != null && dualSpineProfile.hasData) {
            drawDualSpineVolumeDeltaProfile(
                profile = dualSpineProfile,
                showVolume = overlays.volumeProfile,
                showDelta = overlays.deltaProfile,
                chartW = chartW,
                topHudH = topHudH,
                plotBottom = plotBottom,
                yOf = yOf,
                tm = tm,
                drawRightAxisPill = { py, label, bg, fg ->
                    drawAxisPricePill(tm, chartW, axisW, py, label, bg, fg)
                }
            )
        }

        // Session Volume Profile (TradingView SVP: per-session Up/Down split, POC, devPOC, 70% VAH/VAL)
        if (overlays.sessionVolumeProfile && window.end > window.start && analysis.sessionVp.hasData) {
            drawSessionVolumeProfile(
                snapshot = analysis.sessionVp,
                visibleRange = window.start..(window.end - 1),
                chartW = chartW,
                topY = topHudH,
                bottomY = plotBottom,
                xOf = xOf,
                yOf = yOf,
                tm = tm,
                bullColor = palette.bull,
                bearColor = palette.bear,
                pocColor = palette.amber,
                vahColor = palette.cyan
            )
        }

        // Multi-TF (HTF) Volume Profile
        if (overlays.multiTfVp && analysis.multiTfVp.hasData) {
            drawMultiTfProfile(
                profile = analysis.multiTfVp,
                chartW = chartW,
                topHudH = topHudH,
                plotBottom = plotBottom,
                yOf = yOf,
                tm = tm
            )
        }

        // 6-Type Liquidity Map (BSL, SSL, EQH, EQL, INT, EXT)
        if (overlays.liquidity6Types && window.end > window.start && analysis.sixLiquidity.hasData) {
            drawSixLiquidityMap(
                map = analysis.sixLiquidity,
                startIdx = window.start,
                endIdx = window.end,
                chartW = chartW,
                topHudH = topHudH,
                plotBottom = plotBottom,
                xOf = xOf,
                yOf = yOf,
                tm = tm
            )
        }

        // SMC Playbook Suite (3+ Confluences, Channels, Wedges 5+, Breakers, IDM/OF, FVG->OB, 1st Close)
        if (overlays.smcPlaybook && window.end > window.start && analysis.smcPlaybook.hasData) {
            drawSmcPlaybookOverlays(
                snap = analysis.smcPlaybook,
                startIdx = window.start,
                endIdx = window.end,
                barW = barW,
                chartW = chartW,
                topHudH = topHudH,
                plotBottom = plotBottom,
                xOf = xOf,
                yOf = yOf,
                tm = tm
            )
        }

        // Double POC Balance Badge (TPO POC == Volume POC)
        if (overlays.doublePoc && analysis.doublePoc.hasData) {
            drawDoublePocBalance(
                snap = analysis.doublePoc,
                chartW = chartW,
                topHudH = topHudH,
                plotBottom = plotBottom,
                yOf = yOf,
                tm = tm
            )
        }

        // CVD + VWAP Bounce Trap / Absorption warnings
        if (overlays.cvdVwapTrap && window.end > window.start && analysis.cvdVwapTrap.hasData) {
            drawCvdVwapTraps(
                snap = analysis.cvdVwapTrap,
                startIdx = window.start,
                endIdx = window.end,
                chartW = chartW,
                topHudH = topHudH,
                plotBottom = plotBottom,
                xOf = xOf,
                yOf = yOf,
                tm = tm
            )
        }

        // MMC Suite: all 11 concepts + drawn Trade box (SL + Targets T1–T3)
        if (overlays.mmcConcepts && window.end > window.start && analysis.mmcConcepts.hasData) {
            drawMmcConceptsOverlay(
                snap = analysis.mmcConcepts,
                startIdx = window.start,
                endIdx = window.end,
                chartW = chartW,
                topHudH = topHudH,
                plotBottom = plotBottom,
                xOf = xOf,
                yOf = yOf,
                tm = tm
            )
        }

        // Zonex Multi-Asset Scanners: pattern box + Entry / SL / Trail SL / T1–T3
        if (overlays.zonexScanners && window.end > window.start && analysis.zonexOverlay.hasData) {
            drawZonexOverlay(
                snap = analysis.zonexOverlay,
                startIdx = window.start,
                endIdx = window.end,
                chartW = chartW,
                topHudH = topHudH,
                plotBottom = plotBottom,
                xOf = xOf,
                yOf = yOf,
                tm = tm,
                selectedSetupId = selectedZonexSetupId
            )
        }

        // SMC zones: order blocks, supply/demand bases, FVGs
        if (overlays.smcZones) {
            analysis.smc.zones
                .filter { it.isActive && it.originIndex < window.end }
                .takeLast(16)
                .forEach { z ->
                    val left = xOf(max(z.originIndex, window.start)) - barW / 2f
                    val top = yOf(z.top)
                    val bottom = yOf(z.bottom)
                    val base = when (z.kind) {
                        ZoneKind.BULLISH_FVG, ZoneKind.BEARISH_FVG -> palette.violet
                        else -> if (z.isBullish) palette.bull else palette.bear
                    }
                    val alpha = if (z.mitigated) 0.07f else 0.15f
                    drawRect(base.copy(alpha = alpha), Offset(left, top), Size((chartW - left).coerceAtLeast(0f), (bottom - top).coerceAtLeast(1f)))
                    if (z.institutional) {
                        drawRect(palette.amber.copy(alpha = 0.8f), Offset(left, top), Size((chartW - left).coerceAtLeast(0f), (bottom - top).coerceAtLeast(1f)), style = Stroke(1.2f))
                    }
                    val kindTag = when (z.kind) {
                        ZoneKind.DEMAND_OB -> "Demand OB"
                        ZoneKind.SUPPLY_OB -> "Supply OB"
                        ZoneKind.DEMAND_BASE -> "Demand"
                        ZoneKind.SUPPLY_BASE -> "Supply"
                        ZoneKind.BULLISH_FVG -> "FVG+"
                        ZoneKind.BEARISH_FVG -> "FVG-"
                    }
                    val tag = if (z.institutional) "$kindTag ★" else kindTag
                    safeText(tm, tag, left + 2f, top, base, 8)
                }
        }

        // Demand/supply zones: base to the right edge, proximal line solid, distal dashed.
        sdZones.filter { it.baseStart < window.end }.forEach { z ->
            val left = xOf(max(z.baseStart, window.start)) - barW / 2f
            val width = (chartW - left).coerceAtLeast(0f)
            val col = if (z.isDemand) palette.bull else palette.bear
            val top = yOf(z.top)
            val bottom = yOf(z.bottom)
            drawRect(col.copy(alpha = if (z.isFresh) 0.16f else 0.09f), Offset(left, top), Size(width, (bottom - top).coerceAtLeast(1f)))
            hLine(yOf(z.proximal), left, chartW, col.copy(alpha = 0.9f), 1.6f, dashed = false)
            hLine(yOf(z.distal), left, chartW, col.copy(alpha = 0.7f), 1f, dashed = true)
            safeText(tm, z.label, left + 2f, top, col, 8)
        }

        // Higher-timeframe shadow candles behind the chart candles
        if (overlays.htfShadow && analysis.htfCandles.isNotEmpty()) {
            val htfLabel = analysis.higherTimeframe?.label ?: "HTF"
            analysis.htfCandles
                .filter { it.lastBaseIndex >= window.start && it.firstBaseIndex < window.end }
                .forEach { h ->
                    val c = h.candle
                    val left = xOf(max(h.firstBaseIndex, window.start)) - barW / 2f
                    val right = xOf(min(h.lastBaseIndex, window.end - 1)) + barW / 2f
                    val bull = c.close >= c.open
                    val col = if (bull) palette.bull else palette.bear
                    val bodyTop = yOf(max(c.open, c.close))
                    val bodyBottom = yOf(min(c.open, c.close))
                    val mid = (left + right) / 2f
                    drawLine(col.copy(alpha = 0.52f), Offset(mid, yOf(c.high)), Offset(mid, yOf(c.low)), strokeWidth = 2.4f)
                    drawRect(col.copy(alpha = 0.14f), Offset(left, bodyTop), Size((right - left).coerceAtLeast(2f), (bodyBottom - bodyTop).coerceAtLeast(1.5f)))
                    drawRect(
                        col.copy(alpha = if (h.isComplete) 0.72f else 0.50f),
                        Offset(left, bodyTop),
                        Size((right - left).coerceAtLeast(2f), (bodyBottom - bodyTop).coerceAtLeast(1.5f)),
                        style = Stroke(1.6f, pathEffect = if (h.isComplete) null else DASH_HTF_FORMING)
                    )
                    if (right - left >= 28f) {
                        safeText(tm, htfLabel, left + 3f, (yOf(c.high) - 11f).coerceAtLeast(2f), col.copy(alpha = 0.85f), 8)
                    }
                }
        }

        // Candles (smoothed on the rightmost forming bar + subtle flash on live tick update)
        val bodyW = (barW * 0.7f).coerceAtLeast(1f)
        val tickFlash = if (isLiveStream && window.end == candles.size) motionState.tickFlash.value else 0f
        val tickDir = motionState.tickDirectionState.value
        for (i in window.start until window.end) {
            val c = candles[i]
            val isTip = hasAnimatedTip && i == candles.lastIndex
            val cClose = if (isTip) tipClose else c.close
            val cHigh = if (isTip) tipHigh else c.high
            val cLow = if (isTip) tipLow else c.low
            val bull = cClose >= c.open
            val col = if (bull) palette.bull else palette.bear
            val cx = xOf(i)
            val yHi = yOf(cHigh)
            val yLo = yOf(cLow)
            val top = yOf(max(c.open, cClose))
            val bottom = yOf(min(c.open, cClose))
            if (isTip && tickFlash > 0.01f) {
                val glowCol = when {
                    tickDir > 0 -> palette.bull
                    tickDir < 0 -> palette.bear
                    else -> col
                }
                val glowTop = min(yHi, top) - 3f
                val glowBot = max(yLo, bottom) + 3f
                drawRoundRect(
                    color = glowCol.copy(alpha = 0.24f * tickFlash),
                    topLeft = Offset(cx - bodyW * 0.9f, glowTop),
                    size = Size((bodyW * 1.8f).coerceAtLeast(8f), (glowBot - glowTop).coerceAtLeast(6f)),
                    cornerRadius = CornerRadius(4f, 4f)
                )
            }
            drawLine(col, Offset(cx, yHi), Offset(cx, yLo), strokeWidth = 1f)
            drawRect(col, Offset(cx - bodyW / 2f, top), Size(bodyW, (bottom - top).coerceAtLeast(1f)))
        }

        // 20-period SMA (enabled in default chart preset)
        if (overlays.sma20 && analysis.sma20.isNotEmpty()) {
            drawPath(seriesPath(analysis.sma20, window, xOf, yOf), Color(0xFFFACC15), style = Stroke(1.8f))
        }

        // Bollinger Bands (20, 2σ)
        if (overlays.bollinger && analysis.bollingerBands.isNotEmpty()) {
            val bbDash = Stroke(1.1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)))
            drawPath(seriesPath(analysis.bollingerBands.map { it?.upper }, window, xOf, yOf), palette.cyan.copy(alpha = 0.7f), style = bbDash)
            drawPath(seriesPath(analysis.bollingerBands.map { it?.middle }, window, xOf, yOf), palette.cyan.copy(alpha = 0.45f), style = Stroke(1f))
            drawPath(seriesPath(analysis.bollingerBands.map { it?.lower }, window, xOf, yOf), palette.cyan.copy(alpha = 0.7f), style = bbDash)
        }

        // EMAs (support both individual toggles from indicator settings and combined shortcuts)
        if (overlays.ema9 || overlays.ema921) {
            drawPath(seriesPath(analysis.ema9, window, xOf, yOf), palette.cyan, style = Stroke(1.6f))
        }
        if (overlays.ema20 && analysis.ema20.isNotEmpty()) {
            drawPath(seriesPath(analysis.ema20, window, xOf, yOf), palette.amber, style = Stroke(1.8f))
        }
        if (overlays.ema21 || overlays.ema921) {
            drawPath(seriesPath(analysis.ema21, window, xOf, yOf), palette.amber.copy(alpha = if (overlays.ema20) 0.65f else 1f), style = Stroke(1.6f))
        }
        if (overlays.ema50 || overlays.ema50200) {
            drawPath(seriesPath(analysis.ema50, window, xOf, yOf), palette.violet, style = Stroke(1.8f))
        }
        if (overlays.ema50200) {
            drawPath(seriesPath(analysis.ema200, window, xOf, yOf), palette.text.copy(alpha = 0.8f), style = Stroke(2f))
        }

        // VWAP + σ bands
        if (overlays.vwap) {
            drawPath(seriesPath(analysis.vwap.map { it?.vwap }, window, xOf, yOf), palette.primary, style = Stroke(1.8f))
        }
        if (overlays.vwapBands) {
            drawAnimatedVwapEnvelopeBands(
                bands = analysis.vwap,
                window = window,
                config = VwapBandsConfig(showBand1 = true, showBand2 = true, showBand3 = true),
                motion = vwapEnvelopeMotion,
                xOf = xOf,
                yOf = yOf,
                band1Color = palette.primary.copy(alpha = 0.72f),
                band2Color = palette.primary.copy(alpha = 0.56f),
                band3Color = palette.primary.copy(alpha = 0.40f)
            )
        }

        // Multi-Asset VWAP Bands Pro (±1/2/3 SD + Weekly + MCX 17:00 US Anchor + Signals)
        val vwapPro = analysis.vwapPro
        if (overlays.vwapProBands && vwapPro.hasData) {
            val vwapBlue = Color(0xFF2962FF)
            val band1Teal = Color(0xFF00897B)
            val band2Red = Color(0xFFE53935)
            val band3Purple = Color(0xFFAB47BC)
            val weeklyOrange = Color(0xFFFF6D00)
            val mcxUsMagenta = Color(0xFFE040FB)
            val dashWeekly = Stroke(1.6f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)))

            // Animated standard-deviation envelopes (spring morph + breathing glow on volatility expansion)
            drawAnimatedVwapEnvelopeBands(
                bands = vwapPro.sessionBands,
                window = window,
                config = vwapBandsConfig,
                motion = vwapEnvelopeMotion,
                xOf = xOf,
                yOf = yOf,
                band1Color = band1Teal,
                band2Color = band2Red,
                band3Color = band3Purple
            )
            // Central VWAP drawn on top of bands
            drawPath(seriesPath(vwapPro.sessionBands.map { it?.vwap }, window, xOf, yOf), vwapBlue, style = Stroke(2.2f))

            if (vwapBandsConfig.showWeekly && vwapPro.weeklyBands.any { it != null }) {
                drawPath(seriesPath(vwapPro.weeklyBands, window, xOf, yOf), weeklyOrange.copy(alpha = 0.9f), style = dashWeekly)
            }
            if (vwapBandsConfig.showMcxUsAnchor && vwapPro.eventAnchorBands.any { it != null }) {
                drawPath(seriesPath(vwapPro.eventAnchorBands.map { it?.vwap }, window, xOf, yOf), mcxUsMagenta.copy(alpha = 0.92f), style = Stroke(1.8f))
            }

            // Right-axis live VWAP pill
            vwapPro.lastVwap?.let { now ->
                val vy = yOf(now.vwap).coerceIn(topHudH + 6f, plotBottom - 6f)
                val tag = if (vwapPro.isPercentageFallback) "VWAP%" else "VWAP"
                drawAxisPricePill(tm, chartW, axisW, vy, "$tag ${fmtPrice(now.vwap)}", vwapBlue, Color.White)
            }

            // Subtle SL / T1 / T2 reference lines for the latest signal if inside window
            vwapPro.latestSignal?.takeIf { vwapBandsConfig.showSignals && it.index in window.start until window.end }?.let { sig ->
                val slY = yOf(sig.stopLoss).coerceIn(topHudH + 4f, plotBottom - 4f)
                val t1Y = yOf(sig.target1).coerceIn(topHudH + 4f, plotBottom - 4f)
                val startX = xOf(sig.index)
                drawLine(
                    color = palette.bear.copy(alpha = 0.65f),
                    start = Offset(startX, slY),
                    end = Offset(chartW, slY),
                    strokeWidth = 1.1f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                )
                drawLine(
                    color = palette.bull.copy(alpha = 0.65f),
                    start = Offset(startX, t1Y),
                    end = Offset(chartW, t1Y),
                    strokeWidth = 1.1f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                )
            }

            // Signal markers plotted directly on signal candles
            if (vwapBandsConfig.showSignals) {
                vwapPro.signals
                    .filter { it.index in window.start until window.end }
                    .takeLast(14)
                    .forEach { sig ->
                        val mx = xOf(sig.index)
                        val my = yOf(sig.price).coerceIn(topHudH + 14f, plotBottom - 16f)
                        val isLong = sig.kind.isLong
                        val pillColor = when (sig.kind) {
                            VwapSignalKind.PULLBACK_BUY -> Color(0xFF00C853)
                            VwapSignalKind.PULLBACK_SELL -> Color(0xFFD50000)
                            VwapSignalKind.FADE_LONG -> Color(0xFF00E676)
                            VwapSignalKind.FADE_SHORT -> Color(0xFFFF1744)
                            VwapSignalKind.SQUEEZE_LONG -> Color(0xFF00E5FF)
                            VwapSignalKind.SQUEEZE_SHORT -> Color(0xFFE040FB)
                        }
                        val arrow = if (isLong) "▲ " else "▼ "
                        val pillText = arrow + sig.kind.chartTag
                        val pillW = (pillText.length * 5.3f + 8f).coerceIn(32f, 58f)
                        val pillX = (mx - pillW / 2f).coerceIn(2f, (chartW - pillW - 2f).coerceAtLeast(2f))
                        val pillY = if (isLong) {
                            (my + 6f).coerceAtMost(plotBottom - 15f)
                        } else {
                            (my - 20f).coerceAtLeast(topHudH + 2f)
                        }
                        drawCircle(pillColor, radius = 3.5f, center = Offset(mx, my))
                        drawRoundRect(
                            color = pillColor.copy(alpha = 0.94f),
                            topLeft = Offset(pillX, pillY),
                            size = Size(pillW, 14f),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                        val textCol = if (sig.kind == VwapSignalKind.PULLBACK_SELL || sig.kind == VwapSignalKind.FADE_SHORT) {
                            Color.White
                        } else {
                            Color.Black
                        }
                        safeText(tm, pillText, pillX + 3f, pillY + 1f, textCol, sizeSp = 8, bold = true)
                    }
            }

            // Live OI/GEX ±2 SD Wall Confluence line + SQZ↑/SQZ↓ or WALL marker
            vwapWallConfluence?.takeIf {
                vwapBandsConfig.showSignals &&
                    it.verdict != com.example.domain.analysis.VwapWallVerdict.NEUTRAL &&
                    analysis.candles.isNotEmpty()
            }?.let { wall ->
                val isSqueeze = wall.verdict == com.example.domain.analysis.VwapWallVerdict.UNWINDING_SQUEEZE
                val isVeto = wall.verdict == com.example.domain.analysis.VwapWallVerdict.IV_PANIC_VETO
                val wallCol = when {
                    isSqueeze -> Color(0xFF00E5FF)
                    isVeto -> Color(0xFFFF5252)
                    else -> Color(0xFFFFD54F)
                }
                wall.nearestWallStrike?.let { strike ->
                    val wy = yOf(strike)
                    if (wy in topHudH..plotBottom) {
                        drawLine(
                            color = wallCol.copy(alpha = 0.72f),
                            start = Offset(0f, wy),
                            end = Offset(chartW, wy),
                            strokeWidth = 1.4f,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
                        )
                        drawAxisPricePill(tm, chartW, axisW, wy, "W ${fmtPrice(strike)}", wallCol, Color.Black)
                    }
                }
                val lastIdx = analysis.candles.lastIndex
                if (lastIdx in window.start until window.end) {
                    val isLongPlan = wall.executionPlan?.isLongDirection ?: true
                    val tag = when {
                        isSqueeze && isLongPlan -> "▲ SQZ↑"
                        isSqueeze -> "▼ SQZ↓"
                        isVeto -> "⚠ IV VETO"
                        isLongPlan -> "◆ WALL↑"
                        else -> "◆ WALL↓"
                    }
                    val lx = xOf(lastIdx)
                    val ly = yOf(analysis.candles[lastIdx].close).coerceIn(topHudH + 18f, plotBottom - 20f)
                    val pw = (tag.length * 5.6f + 10f).coerceIn(44f, 68f)
                    val px = (lx - pw).coerceIn(2f, (chartW - pw - 2f).coerceAtLeast(2f))
                    val py = if (isLongPlan) (ly + 22f).coerceAtMost(plotBottom - 16f) else (ly - 36f).coerceAtLeast(topHudH + 2f)
                    drawRoundRect(
                        color = wallCol.copy(alpha = 0.95f),
                        topLeft = Offset(px, py),
                        size = Size(pw, 15f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    safeText(tm, tag, px + 4f, py + 1.5f, Color.Black, sizeSp = 8, bold = true)
                }
            }

            // Confirmed VWAP/Zone Candlestick Signals (Doji BO, Hammer/Shooting Star, Engulfing, Morning/Evening Star)
            if (showConfirmedCandles && confirmedCandleSignals.isNotEmpty()) {
                confirmedCandleSignals
                    .filter { it.index in window.start until window.end }
                    .takeLast(14)
                    .forEach { cs ->
                        val mx = xOf(cs.index)
                        val bar = analysis.candles.getOrNull(cs.index) ?: return@forEach
                        val anchorPrice = if (cs.isLong) bar.low else bar.high
                        val my = yOf(anchorPrice).coerceIn(topHudH + 22f, plotBottom - 22f)
                        val badgeColor = when (cs.kind) {
                            com.example.domain.analysis.VwapCandlePatternKind.DOJI_BREAKOUT_LONG -> Color(0xFF00E5FF)
                            com.example.domain.analysis.VwapCandlePatternKind.DOJI_BREAKOUT_SHORT -> Color(0xFFFF4081)
                            com.example.domain.analysis.VwapCandlePatternKind.HAMMER_CONFIRMED -> Color(0xFF69F0AE)
                            com.example.domain.analysis.VwapCandlePatternKind.SHOOTING_STAR_CONFIRMED -> Color(0xFFFF5252)
                            com.example.domain.analysis.VwapCandlePatternKind.BULLISH_ENGULFING -> Color(0xFF00E676)
                            com.example.domain.analysis.VwapCandlePatternKind.BEARISH_ENGULFING -> Color(0xFFFF1744)
                            com.example.domain.analysis.VwapCandlePatternKind.MORNING_STAR -> Color(0xFFB2FF59)
                            com.example.domain.analysis.VwapCandlePatternKind.EVENING_STAR -> Color(0xFFFF6E40)
                        }
                        val pillText = cs.kind.chartTag
                        val pillW = (pillText.length * 5.6f + 8f).coerceIn(32f, 52f)
                        val pillX = (mx - pillW / 2f).coerceIn(2f, (chartW - pillW - 2f).coerceAtLeast(2f))
                        val pillY = if (cs.isLong) {
                            (my + 22f).coerceAtMost(plotBottom - 16f)
                        } else {
                            (my - 36f).coerceAtLeast(topHudH + 2f)
                        }
                        drawRoundRect(
                            color = badgeColor.copy(alpha = 0.94f),
                            topLeft = Offset(pillX, pillY),
                            size = Size(pillW, 13.5f),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                        val txtCol = if (
                            cs.kind == com.example.domain.analysis.VwapCandlePatternKind.BEARISH_ENGULFING ||
                            cs.kind == com.example.domain.analysis.VwapCandlePatternKind.SHOOTING_STAR_CONFIRMED ||
                            cs.kind == com.example.domain.analysis.VwapCandlePatternKind.DOJI_BREAKOUT_SHORT
                        ) Color.White else Color.Black
                        safeText(tm, pillText, pillX + 3.5f, pillY + 1f, txtCol, sizeSp = 8, bold = true)
                    }
            }
        }

        // Trader Vipul Trendikaterr (3-Color 11 EMA: Blue/Green/Red) + TTC Breakout, Trail SL & Markers
        if (overlays.trendikaterrTtc && trendikaterrTtc != null) {
            val tBlue = Color(0xFF2962FF)
            val tGreen = Color(0xFF00E676)
            val tRed = Color(0xFFFF1744)
            val tTrail = Color(0xFFE040FB)

            // 1. Segment-by-segment 3-Color 11 EMA
            for (i in max(window.start + 1, 1) until window.end) {
                val p0 = trendikaterrTtc.ema11.getOrNull(i - 1) ?: continue
                val p1 = trendikaterrTtc.ema11.getOrNull(i) ?: continue
                val st = trendikaterrTtc.emaStates.getOrNull(i)
                val segCol = when (st) {
                    TrendEmaState.BULLISH_BLUE -> tBlue
                    TrendEmaState.RECOVERY_GREEN -> tGreen
                    TrendEmaState.BEARISH_RED -> tRed
                    null -> palette.muted
                }
                drawLine(
                    color = segCol,
                    start = Offset(xOf(i - 1), yOf(p0)),
                    end = Offset(xOf(i), yOf(p1)),
                    strokeWidth = 2.6f
                )
            }
            trendikaterrTtc.hud.currentEma11?.let { emaNow ->
                val ey = yOf(emaNow).coerceIn(topHudH + 6f, plotBottom - 6f)
                val eCol = when (trendikaterrTtc.hud.currentEmaState) {
                    TrendEmaState.BULLISH_BLUE -> tBlue
                    TrendEmaState.RECOVERY_GREEN -> tGreen
                    TrendEmaState.BEARISH_RED -> tRed
                    null -> palette.primary
                }
                drawAxisPricePill(tm, chartW, axisW, ey, "11E ${fmtPrice(emaNow)}", eCol, Color.White)
            }

            // 2. Breakout Trigger Level (ORB + 10-bar High in Option mode / Daily Fib Pivot in Spot mode)
            val brkPath = seriesPath(trendikaterrTtc.breakoutLevelSeries, window, xOf, yOf)
            drawPath(
                brkPath,
                palette.amber.copy(alpha = 0.85f),
                style = Stroke(1.3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 5f)))
            )

            // 3. Active Trailing SL (fuchsia) & Target (green) step-lines
            drawPath(seriesPath(trendikaterrTtc.activeSlSeries, window, xOf, yOf), tTrail, style = Stroke(1.8f))
            drawPath(
                seriesPath(trendikaterrTtc.activeTpSeries, window, xOf, yOf),
                tGreen,
                style = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)))
            )

            // 4. BUY / SELL / EXIT markers
            trendikaterrTtc.markers
                .filter { it.index in window.start until window.end }
                .takeLast(12)
                .forEach { mk ->
                    val mx = xOf(mk.index)
                    val my = yOf(mk.price).coerceIn(topHudH + 12f, plotBottom - 14f)
                    val isBuy = mk.kind == TtcMarkerKind.BUY
                    val isSell = mk.kind == TtcMarkerKind.SELL
                    val mCol = when (mk.kind) {
                        TtcMarkerKind.BUY -> tBlue
                        TtcMarkerKind.SELL -> tRed
                        TtcMarkerKind.EXIT_TP -> tGreen
                        TtcMarkerKind.EXIT_TRAIL -> tTrail
                        TtcMarkerKind.EXIT_SL -> palette.bear
                        TtcMarkerKind.EXIT_EOD -> palette.amber
                    }
                    val pillText = when (mk.kind) {
                        TtcMarkerKind.BUY -> "▲ TTC BUY"
                        TtcMarkerKind.SELL -> "▼ TTC SELL"
                        else -> mk.kind.label
                    }
                    val pillW = (pillText.length * 5.2f + 8f).coerceIn(28f, 66f)
                    val pillX = (mx - pillW / 2f).coerceIn(2f, (chartW - pillW - 2f).coerceAtLeast(2f))
                    val pillY = if (isBuy) (my + 5f).coerceAtMost(plotBottom - 15f)
                    else if (isSell) (my - 19f).coerceAtLeast(topHudH + 2f)
                    else (my - 17f).coerceAtLeast(topHudH + 2f)
                    drawCircle(mCol, radius = 3.5f, center = Offset(mx, my))
                    drawRoundRect(
                        color = mCol.copy(alpha = 0.94f),
                        topLeft = Offset(pillX, pillY),
                        size = Size(pillW, 14f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    safeText(
                        tm,
                        pillText,
                        pillX + 3f,
                        pillY + 1f,
                        if (mk.kind == TtcMarkerKind.EXIT_TP || mk.kind == TtcMarkerKind.EXIT_EOD) Color.Black else Color.White,
                        sizeSp = 8,
                        bold = true
                    )
                }
        }

        // Volume Footprint & Delta (TradingView Bid×Ask ladder, 300% diagonal imbalances, CVD footer strip)
        if (window.end > window.start) {
            val tvVisRange = window.start..(window.end - 1)
            if (overlays.volumeFootprintDelta && analysis.tvFootprint.hasData) {
                drawVolumeFootprintDelta(
                    snapshot = analysis.tvFootprint,
                    visibleRange = tvVisRange,
                    barStepPx = barW,
                    chartW = chartW,
                    topY = topHudH,
                    bottomY = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm,
                    bullColor = palette.bull,
                    bearColor = palette.bear,
                    pocColor = palette.amber
                )
            }
            if (overlays.trendTargetRibbon && analysis.tvTop5.trendRibbon.hasData) {
                drawTrendTargetRibbon(
                    snapshot = analysis.tvTop5.trendRibbon,
                    visibleRange = tvVisRange,
                    chartW = chartW,
                    topY = topHudH,
                    bottomY = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm,
                    bullColor = palette.bull,
                    bearColor = palette.bear
                )
            }
            if (overlays.selfAwareTrend && analysis.tvTop5.selfAwareTrend.hasData) {
                drawSelfAwareTrend(
                    snapshot = analysis.tvTop5.selfAwareTrend,
                    visibleRange = tvVisRange,
                    chartW = chartW,
                    topY = topHudH,
                    bottomY = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm,
                    bullColor = palette.bull,
                    bearColor = palette.bear
                )
            }
            if (overlays.halfTrendEngine && analysis.tvTop5.halfTrend.hasData) {
                drawHalfTrendEngine(
                    snapshot = analysis.tvTop5.halfTrend,
                    visibleRange = tvVisRange,
                    chartW = chartW,
                    topY = topHudH,
                    bottomY = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm,
                    bullColor = palette.bull,
                    bearColor = palette.bear
                )
            }
            if (overlays.luxyUtGodMode && analysis.tvTop5.luxyUt.hasData) {
                drawLuxyUtGodMode(
                    snapshot = analysis.tvTop5.luxyUt,
                    visibleRange = tvVisRange,
                    chartW = chartW,
                    topY = topHudH,
                    bottomY = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm,
                    bullColor = palette.bull,
                    bearColor = palette.bear
                )
            }
            if (overlays.precisionSniper && analysis.tvTop5.precisionSniper.hasData) {
                drawPrecisionSniper(
                    snapshot = analysis.tvTop5.precisionSniper,
                    visibleRange = tvVisRange,
                    chartW = chartW,
                    topY = topHudH,
                    bottomY = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm
                )
            }
            if (overlays.fvgIfvgPro && analysis.refinedShorts.fvgs.isNotEmpty()) {
                drawRefinedFvgIfvg(
                    snapshot = analysis.refinedShorts,
                    visibleRange = tvVisRange,
                    chartW = chartW,
                    topY = topHudH,
                    bottomY = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm
                )
            }
            if (overlays.liquiditySweepPro) {
                drawAnti5050Sweeps(
                    snapshot = analysis.refinedShorts,
                    visibleRange = tvVisRange,
                    chartW = chartW,
                    topY = topHudH,
                    bottomY = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm,
                    bullColor = palette.bull,
                    bearColor = palette.bear
                )
            }
            if (overlays.fiveEmaReversal) {
                drawFiveEmaReversal(
                    snapshot = analysis.refinedShorts,
                    visibleRange = tvVisRange,
                    chartW = chartW,
                    topY = topHudH,
                    bottomY = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm,
                    bullColor = palette.bull,
                    bearColor = palette.bear
                )
            }
            if (overlays.insideBarPro && analysis.refinedShorts.insideBars.isNotEmpty()) {
                drawInsideBarPro(
                    snapshot = analysis.refinedShorts,
                    visibleRange = tvVisRange,
                    chartW = chartW,
                    topY = topHudH,
                    bottomY = plotBottom,
                    xOf = xOf,
                    yOf = yOf,
                    tm = tm,
                    bullColor = palette.bull,
                    bearColor = palette.bear
                )
            }
        }

        // Pradip-Universal Auto-Adaptive Liquidity Delta + HTF Overlay v6
        if (overlays.liquidityDeltaProfiler && liquidityProfiler != null) {
            val bslRed = Color(0xFFFF3B5C)
            val sslGreen = Color(0xFF00C896)
            val htfBslOrange = Color(0xFFFF9100)
            val htfSslBlue = Color(0xFF00B0FF)
            val vwapAmber = Color(0xFFFFB703)
            val entryBlue = Color(0xFF2962FF)
            val tp3Bright = Color(0xFF00E676)
            val htfShortBright = Color(0xFFFF1744)
            val sweptGray = Color(0xFF94A3B8)

            // 1. Session VWAP (omitted in Swing mode where vwapSeries is all nulls)
            if (liquidityProfiler.vwapSeries.any { it != null && it.isFinite() }) {
                drawPath(
                    seriesPath(liquidityProfiler.vwapSeries, window, xOf, yOf),
                    vwapAmber.copy(alpha = 0.85f),
                    style = Stroke(2.2f)
                )
            }

            // 2. HTF (Orange/Blue dashed) & LTF (Red/Green solid) BSL/SSL Liquidity Zone Boxes
            liquidityProfiler.allZones
                .filter { it.endIndex >= window.start && it.startIndex < window.end }
                .forEach { zone ->
                    val x1 = xOf(zone.startIndex.coerceIn(window.start, window.end - 1)) - barW * 0.4f
                    val x2 = xOf(zone.endIndex.coerceIn(window.start, window.end - 1)) + barW * 0.4f
                    val topY = yOf(zone.top).coerceIn(topHudH, plotBottom)
                    val botY = yOf(zone.bottom).coerceIn(topY + 3f, plotBottom)
                    val boxW = (x2 - x1).coerceAtLeast(8f)
                    val boxH = (botY - topY).coerceAtLeast(3f)
                    val col = when {
                        zone.isSwept -> sweptGray
                        zone.isHtf && zone.isBsl -> htfBslOrange
                        zone.isHtf -> htfSslBlue
                        zone.isBsl -> bslRed
                        else -> sslGreen
                    }
                    drawRect(
                        color = col.copy(alpha = if (zone.isSwept) 0.09f else if (zone.isHtf) 0.14f else 0.17f),
                        topLeft = Offset(x1, topY),
                        size = Size(boxW, boxH)
                    )
                    drawRect(
                        color = col.copy(alpha = if (zone.isSwept) 0.35f else if (zone.isHtf) 0.82f else 0.65f),
                        topLeft = Offset(x1, topY),
                        size = Size(boxW, boxH),
                        style = Stroke(
                            width = if (zone.isHtf) 1.4f else 1.1f,
                            pathEffect = if (zone.isHtf) PathEffect.dashPathEffect(floatArrayOf(8f, 5f)) else null
                        )
                    )
                    if (boxH >= 10f && boxW >= 36f) {
                        val lbl = zone.labelText
                        val lblW = (lbl.length * 5.2f).coerceAtMost(boxW - 4f)
                        val lblColor = when {
                            zone.isSwept -> sweptGray
                            zone.isHtf && zone.isBsl -> Color(0xFFFFAB40)
                            zone.isHtf -> Color(0xFF40C4FF)
                            else -> Color.White
                        }
                        safeText(
                            tm,
                            lbl,
                            (x1 + boxW - lblW - 3f).coerceAtLeast(x1 + 2f),
                            topY + (boxH - 10f) / 2f,
                            lblColor,
                            sizeSp = 8,
                            bold = true
                        )
                    }
                }

            // 3. Entry, SL / BE SL (LOCKED), TP1, TP2, TP3 Trade Levels
            if (liquidityProfiler.config.showLevels) {
                liquidityProfiler.activeTradeLevels?.let { lvl ->
                    val startX = xOf(lvl.startIndex.coerceIn(window.start, window.end - 1))
                    val slColor = if (lvl.isBeLocked) vwapAmber else bslRed
                    val slTag = if (lvl.isBeLocked) "BE SL" else "SL"
                    val levelRows = listOf(
                        Triple(lvl.entry, entryBlue, "ENT" to false),
                        Triple(lvl.currentSl, slColor, slTag to true),
                        Triple(lvl.tp1, sslGreen, "TP1" to true),
                        Triple(lvl.tp2, sslGreen, "TP2" to true),
                        Triple(lvl.tp3, tp3Bright, "TP3" to false)
                    )
                    levelRows.forEach { (price, col, tagDash) ->
                        if (!price.isFinite()) return@forEach
                        val y = yOf(price)
                        if (y !in topHudH..plotBottom) return@forEach
                        hLine(
                            yPos = y,
                            fromX = startX,
                            toX = chartW,
                            color = col,
                            width = if (tagDash.second) 1.4f else 1.9f,
                            dashed = tagDash.second
                        )
                        drawAxisPricePill(
                            tm,
                            chartW,
                            axisW,
                            y.coerceIn(topHudH + 6f, plotBottom - 6f),
                            "${tagDash.first} ${fmtPrice(price)}",
                            col,
                            if (col == vwapAmber || col == tp3Bright || col == sslGreen) Color.Black else Color.White
                        )
                    }
                }
            }

            // 4. Universal Sweep Reversal Tags (BUY CE/PE or LONG/SHORT, +HTF highlighted)
            liquidityProfiler.signals
                .filter { it.index in window.start until window.end }
                .takeLast(10)
                .forEach { sig ->
                    val sx = xOf(sig.index)
                    val sy = yOf(sig.markerPrice).coerceIn(topHudH + 14f, plotBottom - 16f)
                    val isLong = sig.direction == SignalDirection.LONG
                    val sCol = when {
                        isLong && sig.isHtfConfluent -> tp3Bright
                        isLong -> sslGreen
                        sig.isHtfConfluent -> htfShortBright
                        else -> bslRed
                    }
                    val pillText = sig.tagText
                    val pillW = (pillText.length * 5.0f + 10f).coerceIn(50f, 108f)
                    val pillX = (sx - pillW / 2f).coerceIn(2f, (chartW - pillW - 2f).coerceAtLeast(2f))
                    val pillY = if (isLong) {
                        (sy + 4f).coerceAtMost(plotBottom - 15f)
                    } else {
                        (sy - 18f).coerceAtLeast(topHudH + 2f)
                    }
                    drawCircle(sCol, radius = if (sig.isHtfConfluent) 4.2f else 3.5f, center = Offset(sx, sy))
                    drawRoundRect(
                        color = sCol.copy(alpha = 0.95f),
                        topLeft = Offset(pillX, pillY),
                        size = Size(pillW, 14f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    safeText(
                        tm,
                        pillText,
                        pillX + 4f,
                        pillY + 1f,
                        if (isLong) Color.Black else Color.White,
                        sizeSp = 8,
                        bold = true
                    )
                }
        }

        // AI Renko Supertrend (Institutional adaptive ATR trail + dynamic BUY/SELL pill badges)
        if (overlays.renkoSupertrend) {
            val st = analysis.renkoSupertrend
            val bullTrailColor = palette.bull
            val bearTrailColor = palette.bear
            drawPath(seriesPath(st.bullLine, window, xOf, yOf), bullTrailColor, style = Stroke(2.3f))
            drawPath(seriesPath(st.bearLine, window, xOf, yOf), bearTrailColor, style = Stroke(2.3f))
            st.currentTrail?.let { trailPrice ->
                val ty = yOf(trailPrice).coerceIn(topHudH + 8f, plotBottom - 8f)
                val tCol = if (st.currentBullish) bullTrailColor else bearTrailColor
                drawAxisPricePill(tm, chartW, axisW, ty, fmtPrice(trailPrice), tCol.copy(alpha = 0.85f), Color.Black)
            }
            st.signals
                .filter { it.index in window.start until window.end }
                .takeLast(8)
                .forEach { sig ->
                    val sx = xOf(sig.index)
                    val sy = yOf(sig.trailLevel).coerceIn(topHudH + 16f, plotBottom - 18f)
                    val col = if (sig.isBullish) bullTrailColor else bearTrailColor
                    val pillText = if (sig.isBullish) "▲ BUY" else "▼ SELL"
                    val pillW = if (sig.isBullish) 36f else 40f
                    val pillH = 14f
                    val pillX = (sx - pillW / 2f).coerceIn(2f, (chartW - pillW - 2f).coerceAtLeast(2f))
                    val pillY = if (sig.isBullish) (sy + 4f).coerceAtMost(plotBottom - pillH - 2f)
                    else (sy - pillH - 4f).coerceAtLeast(topHudH + 2f)
                    drawCircle(col, radius = 3.6f, center = Offset(sx, sy))
                    drawRoundRect(
                        color = col.copy(alpha = 0.92f),
                        topLeft = Offset(pillX, pillY),
                        size = Size(pillW, pillH),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    safeText(tm, pillText, pillX + 3f, pillY + 1f, Color.Black, sizeSp = 8, bold = true)
                }
        }

        // Red Bar Indicator: bearish price-action highlights, reversal zones, 12:45 range & inside bars
        if (overlays.redBar) {
            val rb = analysis.redBar
            // Highlight strong bearish price-action candles with vivid crimson halo
            rb.bearishHighlightIndices
                .filter { it in window.start until window.end }
                .forEach { idx ->
                    val c = candles[idx]
                    val cx = xOf(idx)
                    val hiY = yOf(c.high)
                    val loY = yOf(c.low)
                    val padW = (barW * 0.92f).coerceAtLeast(4f)
                    drawRoundRect(
                        color = palette.bear.copy(alpha = 0.22f),
                        topLeft = Offset(cx - padW / 2f, hiY - 2f),
                        size = Size(padW, (loY - hiY + 4f).coerceAtLeast(6f)),
                        cornerRadius = CornerRadius(3f, 3f)
                    )
                }
            // Potential bearish reversal zones (Red Engulfing / Rejection supply boxes)
            rb.reversalZones
                .filter { it.originIndex < window.end }
                .forEach { rz ->
                    val left = xOf(max(rz.originIndex, window.start)) - barW / 2f
                    val topY = yOf(rz.top)
                    val botY = yOf(rz.bottom)
                    val zoneW = (chartW - left).coerceAtLeast(0f)
                    val zoneH = abs(botY - topY).coerceAtLeast(2f)
                    drawRect(palette.bear.copy(alpha = 0.14f), Offset(left, min(topY, botY)), Size(zoneW, zoneH))
                    drawRect(palette.bear.copy(alpha = 0.65f), Offset(left, min(topY, botY)), Size(zoneW, zoneH), style = Stroke(1f))
                    safeText(tm, rz.label, left + 3f, min(topY, botY) - 11f, palette.bear, 8, bold = true)
                }
            // 12:45 IST Midday Breakout range
            rb.midday1245Range?.let { md ->
                val fromX = if (md.candleIndex in window.start until window.end) xOf(md.candleIndex) else 0f
                val hiY = yOf(md.high)
                val loY = yOf(md.low)
                hLine(hiY, fromX, chartW, palette.amber.copy(alpha = 0.85f), 1.3f, dashed = true)
                hLine(loY, fromX, chartW, palette.amber.copy(alpha = 0.85f), 1.3f, dashed = true)
                safeText(tm, "12:45 H", fromX + 4f, hiY - 12f, palette.amber, 8, bold = true)
                safeText(tm, "12:45 L", fromX + 4f, loY + 2f, palette.amber, 8, bold = true)
            }
            rb.breakoutEvents
                .filter {
                    it.index in window.start until window.end &&
                        (it.kind == com.example.domain.analysis.RedBarEventKind.MIDDAY_1245_BREAKOUT ||
                            it.kind == com.example.domain.analysis.RedBarEventKind.MIDDAY_1245_BREAKDOWN)
                }
                .forEach { ev ->
                    val bx = xOf(ev.index)
                    val by = yOf(ev.price).coerceIn(topHudH + 10f, plotBottom - 10f)
                    val col = if (ev.kind.bullish) palette.bull else palette.bear
                    drawCircle(col, radius = 4f, center = Offset(bx, by))
                    safeText(tm, ev.kind.shortLabel, bx - 14f, if (ev.kind.bullish) by - 14f else by + 4f, col, 8, bold = true)
                }
            rb.insideBars
                .filter { it.index in window.start until window.end }
                .takeLast(6)
                .forEach { ib ->
                    val ix = xOf(ib.index)
                    val iy = yOf(ib.high) - 6f
                    val col = if (ib.isRed) palette.bear.copy(alpha = 0.9f) else palette.bull.copy(alpha = 0.9f)
                    drawCircle(col, radius = 2.6f, center = Offset(ix, iy.coerceIn(topHudH + 4f, plotBottom - 4f)))
                }
        }

        // First-Red-Bar Intraday Breakout Reference Range (independently toggleable in indicator strip)
        if (overlays.firstRedRange) {
            val rb = analysis.redBar
            rb.firstRedRange?.let { fr ->
                val fromX = if (fr.candleIndex in window.start until window.end) xOf(fr.candleIndex) else 0f
                val hiY = yOf(fr.high)
                val loY = yOf(fr.low)
                val midY = yOf(fr.midpoint)
                drawRect(
                    palette.bear.copy(alpha = 0.10f),
                    Offset(fromX, min(hiY, loY)),
                    Size((chartW - fromX).coerceAtLeast(0f), abs(loY - hiY).coerceAtLeast(1f))
                )
                hLine(hiY, fromX, chartW, palette.bear.copy(alpha = 0.9f), 1.5f, dashed = true)
                hLine(loY, fromX, chartW, palette.bear.copy(alpha = 0.9f), 1.5f, dashed = true)
                hLine(midY, fromX, chartW, palette.muted.copy(alpha = 0.7f), 0.9f, dashed = true)
                safeText(tm, "1st Red H ${fmtPrice(fr.high)}", fromX + 4f, hiY - 12f, palette.bear, 8, bold = true)
                safeText(tm, "1st Red L ${fmtPrice(fr.low)}", fromX + 4f, loY + 2f, palette.bear, 8, bold = true)
            }
            rb.breakoutEvents
                .filter {
                    it.index in window.start until window.end &&
                        (it.kind == com.example.domain.analysis.RedBarEventKind.FIRST_RED_BREAKOUT ||
                            it.kind == com.example.domain.analysis.RedBarEventKind.FIRST_RED_BREAKDOWN)
                }
                .forEach { ev ->
                    val bx = xOf(ev.index)
                    val by = yOf(ev.price).coerceIn(topHudH + 10f, plotBottom - 10f)
                    val col = if (ev.kind.bullish) palette.bull else palette.bear
                    drawCircle(col, radius = 4f, center = Offset(bx, by))
                    safeText(tm, ev.kind.shortLabel, bx - 14f, if (ev.kind.bullish) by - 14f else by + 4f, col, 8, bold = true)
                }
        }

        // Liquidity pools
        if (overlays.liquidity) {
            analysis.smc.liquidity.forEach { lv ->
                val from = lv.sourceIndices.maxOrNull() ?: return@forEach
                if (from >= window.end) return@forEach
                val swept = lv.status != LiquidityStatus.PENDING
                val col = (if (lv.side == LiquiditySide.BUY_SIDE) palette.bear else palette.bull)
                    .copy(alpha = if (swept) 0.35f else 0.85f)
                val yy = yOf(lv.price)
                hLine(yy, xOf(max(from, window.start)), chartW, col, 1.1f, dashed = true)
                val statusTag = when (lv.status) {
                    LiquidityStatus.PENDING -> "pending"
                    LiquidityStatus.SWEPT -> "swept"
                    LiquidityStatus.BROKEN -> "broken"
                }
                val sideTag = if (lv.side == LiquiditySide.BUY_SIDE) "BSL" else "SSL"
                val tag = "$sideTag ${lv.name} • $statusTag"
                safeText(tm, tag, xOf(max(from, window.start)) + 2f, yy - 12f, col, 8)
            }
        }

        // Market structure: BOS / CHoCH
        if (overlays.structure) {
            analysis.smc.structureBreaks
                .filter { it.index in window.start until window.end }
                .takeLast(8)
                .forEach { br ->
                    val col = if (br.bullish) palette.bull else palette.bear
                    val yy = yOf(br.level)
                    hLine(yy, xOf(max(br.swingIndex, window.start)), xOf(br.index), col, 1.2f, dashed = !br.isChoch)
                    safeText(tm, if (br.isChoch) "CHoCH" else "BOS", xOf(br.index) - 30f, if (br.bullish) yy - 13f else yy + 1f, col, 8)
                }
        }

        // Divergence lines (price pane)
        if (overlays.divergences) {
            analysis.divergences
                .filter { it.fromIndex >= window.start && it.toIndex < window.end }
                .forEach { d ->
                    val col = if (d.kind.bullish) palette.bull else palette.bear
                    val effect = when (d.kind) {
                        DivergenceKind.VOLUME_BULLISH, DivergenceKind.VOLUME_BEARISH -> PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                        DivergenceKind.DELTA_BULLISH, DivergenceKind.DELTA_BEARISH -> PathEffect.dashPathEffect(floatArrayOf(2f, 5f))
                        else -> null
                    }
                    drawLine(col, Offset(xOf(d.fromIndex), yOf(d.fromPrice)), Offset(xOf(d.toIndex), yOf(d.toPrice)), strokeWidth = 2f, pathEffect = effect)
                    val tag = when (d.kind) {
                        DivergenceKind.RSI_REGULAR_BULLISH, DivergenceKind.RSI_REGULAR_BEARISH -> "RSI div"
                        DivergenceKind.RSI_HIDDEN_BULLISH, DivergenceKind.RSI_HIDDEN_BEARISH -> "RSI hid"
                        DivergenceKind.VOLUME_BULLISH, DivergenceKind.VOLUME_BEARISH -> "Vol div"
                        DivergenceKind.DELTA_BULLISH, DivergenceKind.DELTA_BEARISH -> "Δ div"
                    }
                    safeText(tm, tag, xOf(d.toIndex) + 2f, yOf(d.toPrice) + (if (d.kind.bullish) 2f else -13f), col, 8)
                }
        }

        // AI-Driven Chart Pattern Visual Overlays (Flags, Wedges, Double Bottoms/Tops, Triangles)
        if (overlays.chartPatterns && analysis.chartPatterns.isNotEmpty()) {
            val patDash = PathEffect.dashPathEffect(floatArrayOf(8f, 5f))
            val targetDash = PathEffect.dashPathEffect(floatArrayOf(4f, 6f))
            analysis.chartPatterns
                .filter { it.endIndex >= window.start && it.startIndex < window.end }
                .forEach { pat ->
                    val isSelected = pat.id == selectedPatternId
                    val accent = if (pat.isBullish) palette.bull else palette.bear
                    val strokeW = if (isSelected) 2.6f else 1.8f

                    val uLine = pat.upperLine
                    val lLine = pat.lowerLine

                    // Shaded geometric channel / wedge / triangle fill
                    if (uLine != null && lLine != null) {
                        val sIdx = max(min(uLine.startIndex, lLine.startIndex), window.start)
                        val eIdx = min(max(uLine.endIndex, lLine.endIndex), window.end - 1)
                        if (eIdx > sIdx) {
                            val poly = Path().apply {
                                moveTo(xOf(sIdx), yOf(uLine.valueAt(sIdx)))
                                lineTo(xOf(eIdx), yOf(uLine.valueAt(eIdx)))
                                lineTo(xOf(eIdx), yOf(lLine.valueAt(eIdx)))
                                lineTo(xOf(sIdx), yOf(lLine.valueAt(sIdx)))
                                close()
                            }
                            drawPath(poly, accent.copy(alpha = if (isSelected) 0.16f else 0.09f))
                        }
                    }

                    // Upper & Lower trendlines
                    uLine?.let { u ->
                        val sx = xOf(u.startIndex.coerceIn(window.start, window.end - 1))
                        val ex = xOf(u.endIndex.coerceIn(window.start, window.end - 1))
                        val sy = yOf(u.valueAt(u.startIndex.coerceIn(window.start, window.end - 1)))
                        val ey = yOf(u.valueAt(u.endIndex.coerceIn(window.start, window.end - 1)))
                        drawLine(
                            color = accent,
                            start = Offset(sx, sy),
                            end = Offset(ex, ey),
                            strokeWidth = strokeW,
                            pathEffect = if (pat.type == ChartPatternType.DOUBLE_BOTTOM) patDash else null
                        )
                    }
                    lLine?.let { l ->
                        val sx = xOf(l.startIndex.coerceIn(window.start, window.end - 1))
                        val ex = xOf(l.endIndex.coerceIn(window.start, window.end - 1))
                        val sy = yOf(l.valueAt(l.startIndex.coerceIn(window.start, window.end - 1)))
                        val ey = yOf(l.valueAt(l.endIndex.coerceIn(window.start, window.end - 1)))
                        drawLine(
                            color = accent,
                            start = Offset(sx, sy),
                            end = Offset(ex, ey),
                            strokeWidth = strokeW,
                            pathEffect = if (pat.type == ChartPatternType.DOUBLE_TOP) patDash else null
                        )
                    }

                    // Flagpole shaft (Flags) or W/M Zigzag path (Double Bottom / Top)
                    if (pat.anchorPoints.size >= 2) {
                        val drawZigzag = pat.type == ChartPatternType.DOUBLE_BOTTOM ||
                            pat.type == ChartPatternType.DOUBLE_TOP ||
                            pat.type == ChartPatternType.BULL_FLAG ||
                            pat.type == ChartPatternType.BEAR_FLAG
                        if (drawZigzag) {
                            val zig = Path()
                            val countToLink = if (pat.type == ChartPatternType.BULL_FLAG || pat.type == ChartPatternType.BEAR_FLAG) {
                                2
                            } else {
                                pat.anchorPoints.size
                            }
                            var started = false
                            for (aIdx in 0 until min(countToLink, pat.anchorPoints.size)) {
                                val ap = pat.anchorPoints[aIdx]
                                val px = xOf(ap.index.coerceIn(window.start, window.end - 1))
                                val py = yOf(ap.price).coerceIn(topHudH, plotBottom)
                                if (!started) {
                                    zig.moveTo(px, py)
                                    started = true
                                } else {
                                    zig.lineTo(px, py)
                                }
                            }
                            drawPath(zig, accent.copy(alpha = 0.9f), style = Stroke(strokeW + 0.4f))
                        }

                        // Glowing pivot vertices
                        pat.anchorPoints
                            .filter { it.index in window.start until window.end }
                            .forEach { ap ->
                                val px = xOf(ap.index)
                                val py = yOf(ap.price).coerceIn(topHudH + 4f, plotBottom - 4f)
                                drawCircle(accent.copy(alpha = 0.30f), radius = 6.5f, center = Offset(px, py))
                                drawCircle(accent, radius = 3.2f, center = Offset(px, py))
                            }
                    }

                    // Breakout Level line extending to right price axis + BO axis pill
                    val boFromX = xOf(pat.endIndex.coerceIn(window.start, window.end - 1))
                    val boY = yOf(pat.breakoutLevel).coerceIn(topHudH + 8f, plotBottom - 8f)
                    hLine(boY, boFromX, chartW, palette.amber.copy(alpha = 0.92f), width = if (isSelected) 1.8f else 1.3f, dashed = true)
                    drawCircle(palette.amber, radius = 4f, center = Offset(boFromX, boY))
                    drawAxisPricePill(
                        tm = tm,
                        chartW = chartW,
                        axisW = axisW,
                        yPos = boY,
                        label = "BO ${fmtPrice(pat.breakoutLevel)}",
                        bgColor = palette.amber,
                        textColor = Color.Black
                    )

                    // Projected Measured-Move Target line (when inside visible price range)
                    val tgtY = yOf(pat.targetPrice)
                    if (tgtY in (topHudH + 8f)..(plotBottom - 8f)) {
                        drawLine(
                            color = accent.copy(alpha = 0.85f),
                            start = Offset(boFromX, tgtY),
                            end = Offset(chartW, tgtY),
                            strokeWidth = 1.2f,
                            pathEffect = targetDash
                        )
                        safeText(tm, "Tgt ${fmtPrice(pat.targetPrice)}", (chartW - 62f).coerceAtLeast(boFromX + 4f), tgtY - 12f, accent, 8, bold = true)
                    }

                    // On-canvas clickable Pattern Badge
                    val midIdx = ((max(pat.startIndex, window.start) + min(pat.endIndex, window.end - 1)) / 2)
                        .coerceIn(window.start, window.end - 1)
                    val badgeX = (xOf(midIdx) - 48f).coerceIn(6f, (chartW - 112f).coerceAtLeast(6f))
                    val anchorPrice = uLine?.valueAt(midIdx) ?: pat.breakoutLevel
                    val badgeY = (yOf(anchorPrice) - 20f).coerceIn(topHudH + 4f, (plotBottom - 20f).coerceAtLeast(topHudH + 4f))
                    val badgeText = "⚡ ${pat.type.shortBadge} ${pat.confidenceScore}%"
                    drawRoundRect(
                        color = if (isSelected) accent else palette.canvasBg.copy(alpha = 0.92f),
                        topLeft = Offset(badgeX, badgeY),
                        size = Size(106f, 16f),
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                    drawRoundRect(
                        color = accent,
                        topLeft = Offset(badgeX, badgeY),
                        size = Size(106f, 16f),
                        cornerRadius = CornerRadius(5f, 5f),
                        style = Stroke(if (isSelected) 1.5f else 1f)
                    )
                    safeText(
                        tm = tm,
                        text = badgeText,
                        x = badgeX + 5f,
                        y = badgeY + 2f,
                        color = if (isSelected) Color.Black else accent,
                        sizeSp = 8,
                        bold = true
                    )
                }
        }

        // AMD + Fixed Range Volume Profile (FRVP) + Standalone Aggressive Buy/Sell Delta Profile + POC Retest Overlay
        val amd = amdPocAnalysis
        val showFrvp = overlays.amdFrvpDelta
        val showDeltaProfile = overlays.deltaProfile && dualSpineProfile == null && (amd?.compatibility?.deltaProfileEnabled == true)
        if ((showFrvp || showDeltaProfile) && amd != null && amd.profile.bins.isNotEmpty() && amd.compatibility.directChartingWorks) {
            val sIdx = amd.rangeStartIndex.coerceIn(window.start, (window.end - 1).coerceAtLeast(window.start))
            val eIdx = amd.rangeEndIndex.coerceIn(sIdx, (window.end - 1).coerceAtLeast(sIdx))
            val boxLeftX = xOf(sIdx) - barW * 0.5f
            val boxRightX = xOf(eIdx) + barW * 0.5f
            val boxW = (boxRightX - boxLeftX).coerceAtLeast(36f)
            val boxTopY = yOf(amd.rangeHigh).coerceIn(topHudH, plotBottom)
            val boxBotY = yOf(amd.rangeLow).coerceIn(boxTopY + 4f, plotBottom)

            drawRect(
                color = palette.primary.copy(alpha = 0.08f),
                topLeft = Offset(boxLeftX, boxTopY),
                size = Size(boxW, (boxBotY - boxTopY).coerceAtLeast(4f))
            )
            drawRect(
                color = palette.primary.copy(alpha = 0.45f),
                topLeft = Offset(boxLeftX, boxTopY),
                size = Size(boxW, (boxBotY - boxTopY).coerceAtLeast(4f)),
                style = Stroke(1.1f)
            )
            if (showFrvp) {
                safeText(tm, "ACCUMULATION • FRVP", boxLeftX + 4f, (boxTopY - 12f).coerceAtLeast(topHudH), palette.primary, sizeSp = 8, bold = true)
            }

            val bins = amd.profile.bins
            val maxBinVol = bins.maxOf { it.totalVolume }.coerceAtLeast(1e-6)
            val maxSideVol = bins.maxOf { maxOf(it.buyVolume, it.sellVolume) }.coerceAtLeast(1e-6)
            val maxBinDelta = bins.maxOf { abs(it.delta) }.coerceAtLeast(1e-6)
            val vpMaxW = (boxW * 0.44f).coerceIn(14f, chartW * 0.22f)
            val deltaHalfW = (if (showFrvp) boxW * 0.22f else boxW * 0.36f).coerceIn(8f, chartW * 0.13f)
            val deltaCenterX = (if (showFrvp) boxRightX - deltaHalfW - 2f else (boxLeftX + boxRightX) * 0.5f)
                .coerceIn(boxLeftX + deltaHalfW + 2f, (chartW - deltaHalfW - 2f).coerceAtLeast(boxLeftX + deltaHalfW + 2f))

            if (showDeltaProfile) {
                drawLine(
                    color = palette.muted.copy(alpha = 0.45f),
                    start = Offset(deltaCenterX, boxTopY),
                    end = Offset(deltaCenterX, boxBotY),
                    strokeWidth = 0.9f
                )
                val dHeader = if (amd.profile.isDeltaEstimated) "Δ SELL|BUY (EST)" else "Δ SELL|BUY (TICK)"
                safeText(
                    tm,
                    dHeader,
                    (deltaCenterX - 38f).coerceIn(boxLeftX + 2f, chartW - 86f),
                    (boxTopY - 12f).coerceAtLeast(topHudH),
                    if (amd.profile.netDelta >= 0.0) palette.bull else palette.bear,
                    sizeSp = 8,
                    bold = true
                )
            }

            bins.forEach { bin ->
                val yHigh = yOf(bin.priceHigh).coerceIn(topHudH, plotBottom)
                val yLow = yOf(bin.priceLow).coerceIn(yHigh + 1f, plotBottom)
                val bh = (yLow - yHigh - 0.8f).coerceAtLeast(1.6f)

                if (showFrvp) {
                    val volW = ((bin.totalVolume / maxBinVol) * vpMaxW).toFloat().coerceAtLeast(1.5f)
                    val vpCol = when {
                        bin.isPoc -> palette.amber.copy(alpha = 0.88f)
                        bin.inValueArea -> palette.primary.copy(alpha = 0.40f)
                        else -> palette.muted.copy(alpha = 0.22f)
                    }
                    drawRect(vpCol, Offset(boxLeftX + 1f, yHigh), Size(volW, bh))
                }

                if (showDeltaProfile) {
                    // Aggressive Sell volume extends LEFT from deltaCenterX; Aggressive Buy extends RIGHT
                    val sellW = ((bin.sellVolume / maxSideVol) * deltaHalfW).toFloat()
                    val buyW = ((bin.buyVolume / maxSideVol) * deltaHalfW).toFloat()
                    if (sellW > 0.8f) {
                        drawRect(
                            color = palette.bear.copy(alpha = if (bin.isPoc) 0.55f else 0.34f),
                            topLeft = Offset((deltaCenterX - sellW).coerceAtLeast(boxLeftX), yHigh),
                            size = Size(sellW, bh)
                        )
                    }
                    if (buyW > 0.8f) {
                        drawRect(
                            color = palette.bull.copy(alpha = if (bin.isPoc) 0.55f else 0.34f),
                            topLeft = Offset(deltaCenterX, yHigh),
                            size = Size(buyW.coerceAtMost((chartW - deltaCenterX).coerceAtLeast(1f)), bh)
                        )
                    }
                    // High-contrast net delta core bar highlighting dominant aggressor imbalance at this level
                    if (abs(bin.delta) > 0.0) {
                        val netW = ((abs(bin.delta) / maxBinDelta) * deltaHalfW).toFloat().coerceAtLeast(1.5f)
                        val coreH = (bh * 0.55f).coerceAtLeast(1.2f)
                        val coreY = yHigh + (bh - coreH) * 0.5f
                        val netCol = (if (bin.delta >= 0.0) palette.bull else palette.bear)
                            .copy(alpha = if (bin.isPoc) 0.96f else 0.82f)
                        val netX = if (bin.delta >= 0.0) deltaCenterX else (deltaCenterX - netW).coerceAtLeast(boxLeftX)
                        drawRect(netCol, Offset(netX, coreY), Size(netW, coreH))
                    }
                }
            }

            val vahY = yOf(amd.profile.valueAreaHigh)
            val valY = yOf(amd.profile.valueAreaLow)
            if (vahY in topHudH..plotBottom) hLine(vahY, boxLeftX, chartW, palette.cyan.copy(alpha = 0.45f), 0.9f, dashed = true)
            if (valY in topHudH..plotBottom) hLine(valY, boxLeftX, chartW, palette.cyan.copy(alpha = 0.45f), 0.9f, dashed = true)

            val pocY = yOf(amd.profile.pocPrice)
            if (pocY in topHudH..plotBottom) {
                hLine(pocY, boxLeftX, chartW, palette.amber, 2.0f)
                safeText(tm, "POC ${fmtPrice(amd.profile.pocPrice)}", (boxRightX + 4f).coerceAtMost(chartW - 68f), pocY - 12f, palette.amber, sizeSp = 8, bold = true)
                drawAxisPricePill(tm, chartW, axisW, pocY, "POC ${fmtPrice(amd.profile.pocPrice)}", palette.amber, Color.Black)
            }

            val swIdx = amd.sweepIndex
            val swPx = amd.sweepExtremePrice
            if (swIdx != null && swPx != null && swIdx in window.start until window.end) {
                val sx = xOf(swIdx)
                val sy = yOf(swPx).coerceIn(topHudH + 4f, plotBottom - 4f)
                val swCol = if (amd.sweepAbsorptionConfirmed) palette.cyan else palette.violet
                drawCircle(swCol.copy(alpha = 0.30f), radius = 8f, center = Offset(sx, sy))
                drawCircle(swCol, radius = 3.8f, center = Offset(sx, sy))
                val swLabel = if (amd.sweepAbsorptionConfirmed) "SWEEP Δ ABSORBED" else "MANIP SWEEP"
                safeText(tm, swLabel, (sx - 30f).coerceIn(4f, chartW - 88f), if (amd.direction == SignalDirection.LONG) sy + 4f else sy - 14f, swCol, sizeSp = 8, bold = true)
            }

            val rtIdx = amd.retestIndex
            if (rtIdx != null && rtIdx in window.start until window.end) {
                val rx = xOf(rtIdx)
                val ry = pocY.coerceIn(topHudH + 6f, plotBottom - 6f)
                val rCol = if (amd.retestDeltaVetoed) palette.bear else palette.bull
                drawCircle(rCol.copy(alpha = 0.35f), radius = 9f, center = Offset(rx, ry))
                drawCircle(rCol, radius = 4.2f, center = Offset(rx, ry))
                val rTag = if (amd.retestDeltaVetoed) "Δ VETO" else "POC RETEST"
                safeText(tm, rTag, (rx - 22f).coerceIn(4f, chartW - 70f), ry - 16f, rCol, sizeSp = 8, bold = true)
            }

            if (amd.stage != AmdSetupStage.INVALIDATED_DELTA_VETO && amd.stopLossPrice != null) {
                val fromLineX = xOf((amd.sweepIndex ?: eIdx).coerceIn(window.start, window.end - 1))
                val slY = yOf(amd.stopLossPrice)
                if (slY in topHudH..plotBottom) {
                    hLine(slY, fromLineX, chartW, palette.bear.copy(alpha = 0.85f), 1.3f, dashed = true)
                    safeText(tm, "AMD SL", (chartW - 44f).coerceAtLeast(fromLineX), slY + 2f, palette.bear, sizeSp = 8, bold = true)
                }
                amd.target1Price?.let { t1 ->
                    val t1Y = yOf(t1)
                    if (t1Y in topHudH..plotBottom) {
                        hLine(t1Y, fromLineX, chartW, palette.bull.copy(alpha = 0.72f), 1.1f, dashed = true)
                        safeText(tm, "DIST T1", (chartW - 46f).coerceAtLeast(fromLineX), t1Y - 11f, palette.bull, sizeSp = 8)
                    }
                }
                amd.target2Price?.let { t2 ->
                    val t2Y = yOf(t2)
                    if (t2Y in topHudH..plotBottom) {
                        hLine(t2Y, fromLineX, chartW, palette.bull.copy(alpha = 0.88f), 1.2f, dashed = true)
                        safeText(tm, "DIST T2", (chartW - 46f).coerceAtLeast(fromLineX), t2Y - 11f, palette.bull, sizeSp = 8, bold = true)
                    }
                }
            }
        }

        // Focused EMA crossover-retest setup levels
        val s = focusSetup
        if (overlays.setupLevels && s != null && s.state != SetupState.INVALIDATED && s.state != SetupState.EXPIRED) {
            val isLong = s.direction == SignalDirection.LONG
            if (s.crossIndex in window.start until window.end) {
                val markY = yOf(if (isLong) s.crossHigh else s.crossLow)
                drawCircle(palette.amber, radius = 4f, center = Offset(xOf(s.crossIndex), markY))
                safeText(tm, "X", xOf(s.crossIndex) - 3f, markY + (if (isLong) -14f else 3f), palette.amber, 8)
            }
            val fromX = xOf(max(s.crossIndex, window.start))
            hLine(yOf(s.triggerLevel), fromX, chartW, palette.amber, 1.4f, dashed = true)
            safeText(tm, "Trigger ${fmtPrice(s.triggerLevel)}", fromX + 2f, yOf(s.triggerLevel) - 12f, palette.amber, 8)
            s.entry?.let { e ->
                val ey = yOf(e)
                hLine(ey, fromX, chartW, palette.primary, 1.3f)
                safeText(tm, "Entry", chartW - 34f, ey - 12f, palette.primary, 8)
                drawAxisPricePill(tm, chartW, axisW, ey, fmtPrice(e), palette.primary)
            }
            s.stopLoss?.let { sl ->
                val sly = yOf(sl)
                hLine(sly, fromX, chartW, palette.bear, 1.4f)
                safeText(tm, "SL", chartW - 20f, sly + 1f, palette.bear, 8)
                drawAxisPricePill(tm, chartW, axisW, sly, fmtPrice(sl), palette.bear)
            }
            s.targets.forEachIndexed { idx, t ->
                val yy = yOf(t.price)
                if (yy in topHudH..plotBottom) {
                    hLine(yy, fromX, chartW, palette.bull.copy(alpha = 0.65f), 1.0f, dashed = true)
                    safeText(tm, t.label, chartW - 34f, yy - 11f, palette.bull, 8)
                    if (idx < 2) {
                        drawAxisPricePill(tm, chartW, axisW, yy, fmtPrice(t.price), palette.bull.copy(alpha = 0.85f))
                    }
                }
            }
        }

        // Trade-on-Chart horizontal lines (open position avg, active/draft Entry, SL, Target)
        val dragState = activeDragReadout
        tradeOverlayLines.forEach { tLine ->
            val dragOverridePrice = when {
                dragState?.kind == DraggableLineKind.POS_SL && tLine.label == "POS SL" -> dragState.newPrice
                dragState?.kind == DraggableLineKind.POS_TARGET && tLine.label == "POS TGT" -> dragState.newPrice
                dragState?.kind == DraggableLineKind.DRAFT_SL && tLine.label == "DRAFT SL" -> dragState.newPrice
                dragState?.kind == DraggableLineKind.DRAFT_TARGET && tLine.label == "DRAFT TGT" -> dragState.newPrice
                else -> null
            }
            val effectivePrice = dragOverridePrice ?: tLine.price
            if (effectivePrice.isFinite() && effectivePrice > 0.0) {
                val ty = yOf(effectivePrice)
                if (ty in (topHudH + 2f)..(plotBottom - 2f)) {
                    val lineCol = runCatching { Color(tLine.colorHex.toColorInt()) }
                        .getOrDefault(palette.primary)
                    val isDraggingThis = dragOverridePrice != null
                    hLine(ty, 0f, chartW, lineCol, width = if (isDraggingThis) tLine.lineWidth + 1.2f else tLine.lineWidth, dashed = tLine.dashed && !isDraggingThis)
                    val badgeText = if (isDraggingThis) "↕ ${tLine.label}" else tLine.label
                    val badgeW = (badgeText.length * 5.6f + 12f).coerceIn(48f, chartW * 0.65f)
                    val badgeY = (ty - 17f).coerceIn(topHudH + 2f, (plotBottom - 18f).coerceAtLeast(topHudH + 2f))
                    drawRoundRect(
                        color = lineCol.copy(alpha = 0.94f),
                        topLeft = Offset(6f, badgeY),
                        size = Size(badgeW, 15f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    safeText(tm, badgeText, 10f, badgeY + 2f, Color.White, sizeSp = 8, bold = true)
                    drawAxisPricePill(tm, chartW, axisW, ty, fmtPrice(effectivePrice), lineCol)
                }
            }
        }

        // Custom Price Alert horizontal levels + crossed visual highlight
        val crossPulse = alertCrossPulseState.value
        priceAlertLines.forEach { aLine ->
            val dragOverridePrice = if (dragState?.kind == DraggableLineKind.ALERT && dragState.lineId == aLine.id) {
                dragState.newPrice
            } else null
            val effectivePrice = dragOverridePrice ?: aLine.price
            if (effectivePrice.isFinite() && effectivePrice > 0.0) {
                val ay = yOf(effectivePrice)
                if (ay in (topHudH + 2f)..(plotBottom - 2f)) {
                    val baseCol = runCatching { Color(aLine.colorHex.toColorInt()) }
                        .getOrDefault(palette.amber)
                    val isDraggingThis = dragOverridePrice != null
                    val lineAlpha = if (aLine.isRecentlyCrossed || isDraggingThis) 1f else 0.92f
                    if (aLine.isRecentlyCrossed) {
                        drawRect(
                            color = baseCol.copy(alpha = 0.14f * crossPulse),
                            topLeft = Offset(0f, (ay - 6f).coerceAtLeast(topHudH)),
                            size = Size(chartW, 12f)
                        )
                    }
                    hLine(
                        yPos = ay,
                        fromX = 0f,
                        toX = chartW,
                        color = if (aLine.isRecentlyCrossed) baseCol.copy(alpha = crossPulse) else baseCol.copy(alpha = lineAlpha),
                        width = if (aLine.isRecentlyCrossed || isDraggingThis) 2.5f else 1.6f,
                        dashed = !aLine.isRecentlyCrossed && !isDraggingThis
                    )
                    val labelText = if (isDraggingThis) "↕ ${aLine.label}" else aLine.label
                    val badgeW = (labelText.length * 5.6f + 12f).coerceIn(56f, chartW * 0.72f)
                    val badgeY = (ay - 17f).coerceIn(topHudH + 2f, (plotBottom - 18f).coerceAtLeast(topHudH + 2f))
                    val textCol = if (aLine.condition == PriceAlertCondition.ABOVE || aLine.isRecentlyCrossed) Color.Black else Color.White
                    drawRoundRect(
                        color = baseCol.copy(alpha = 0.94f),
                        topLeft = Offset(6f, badgeY),
                        size = Size(badgeW, 15f),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                    safeText(tm, labelText, 10f, badgeY + 2f, textCol, sizeSp = 8, bold = true)
                    drawAxisPricePill(tm, chartW, axisW, ay, fmtPrice(effectivePrice), baseCol, textCol)
                }
            }
        }

        // Live Dragging HUD Badge showing new price + projected PnL + R:R
        if (dragState != null) {
            val hudCol = runCatching { Color(dragState.colorHex.toColorInt()) }.getOrDefault(palette.primary)
            val summary = buildString {
                append("${dragState.label} @ ${dragState.formattedPrice}")
                dragState.pnlText?.let { append(" • $it") }
                dragState.rrText?.let { append(" • $it") }
            }
            val hudW = (summary.length * 5.8f + 18f).coerceIn(130f, (chartW - 12f).coerceAtLeast(130f))
            val hudX = ((chartW - hudW) * 0.5f).coerceAtLeast(6f)
            val hudY = topHudH + 6f
            drawRoundRect(
                color = palette.canvasBg.copy(alpha = 0.95f),
                topLeft = Offset(hudX, hudY),
                size = Size(hudW, 20f),
                cornerRadius = CornerRadius(6f, 6f)
            )
            drawRoundRect(
                color = hudCol,
                topLeft = Offset(hudX, hudY),
                size = Size(hudW, 20f),
                cornerRadius = CornerRadius(6f, 6f),
                style = Stroke(1.5f)
            )
            safeText(tm, summary, hudX + 8f, hudY + 4f, palette.text, sizeSp = 9, bold = true)
        }

        // Last price TradingView dashed line + pulsing live beacon + colored bull/bear axis pill
        val lastCandle = candles[window.end - 1]
        val isShowingTip = hasAnimatedTip && (window.end - 1 == candles.lastIndex)
        val last = if (isShowingTip) tipClose else lastCandle.close
        val lastBull = last >= lastCandle.open
        val lastColor = if (lastBull) palette.bull else palette.bear
        val lastY = yOf(last).coerceIn(topHudH + 6f, plotBottom - 6f)
        hLine(
            yPos = lastY,
            fromX = 0f,
            toX = chartW,
            color = lastColor.copy(alpha = (0.70f + 0.30f * tickFlash).coerceAtMost(1f)),
            width = 1.1f + 0.9f * tickFlash,
            dashed = true
        )
        if (isLiveStream && window.end == candles.size) {
            val beaconPhase = motionState.ambientPulseState.value
            val tipX = xOf(window.end - 1).coerceIn(4f, (chartW - 4f).coerceAtLeast(4f))
            val pulseRadius = 4.5f + beaconPhase * 5.5f + tickFlash * 4.5f
            val pulseAlpha = ((1f - beaconPhase) * 0.28f + tickFlash * 0.38f).coerceIn(0f, 0.72f)
            drawCircle(color = lastColor.copy(alpha = pulseAlpha), radius = pulseRadius, center = Offset(tipX, lastY))
            drawCircle(color = lastColor, radius = 3.2f + tickFlash * 1.2f, center = Offset(tipX, lastY))
        }
        drawAxisPricePill(tm, chartW, axisW, lastY, fmtPrice(last), lastColor)

        // Interactive Tap Crosshair (TradingView style)
        val inspectIdx = crosshairIndex?.takeIf { it in window.start until window.end }
        if (inspectIdx != null && !measureMode) {
            val ic = candles[inspectIdx]
            val cx = xOf(inspectIdx)
            val cy = yOf(ic.close).coerceIn(topHudH, plotBottom)
            val crossColor = palette.muted.copy(alpha = 0.85f)
            drawLine(
                color = crossColor,
                start = Offset(cx, topHudH),
                end = Offset(cx, plotBottom),
                strokeWidth = 1f,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
            )
            hLine(cy, 0f, chartW, crossColor, 1f, dashed = true)
            drawAxisPricePill(tm, chartW, axisW, cy, fmtPrice(ic.close), palette.axisDivider, palette.text)
            val tsLabel = MarketClock.formatIstShortTime(ic.timestamp.toEpochMilli())
            val timeBoxX = (cx - 22f).coerceIn(2f, (chartW - 44f).coerceAtLeast(2f))
            drawRoundRect(
                color = palette.axisDivider,
                topLeft = Offset(timeBoxX, plotBottom + 1f),
                size = Size(44f, 16f),
                cornerRadius = CornerRadius(3f, 3f)
            )
            safeText(tm, tsLabel, timeBoxX + 4f, plotBottom + 3f, palette.text, sizeSp = 8, bold = true)
        }

        // Top TradingView OHLCV HUD Bar
        val hudCandle = inspectIdx?.let { candles[it] } ?: lastCandle
        val hudBull = hudCandle.close >= hudCandle.open
        val hudColor = if (hudBull) palette.bull else palette.bear
        val barPct = if (hudCandle.open > 0.0) ((hudCandle.close - hudCandle.open) / hudCandle.open) * 100.0 else 0.0
        val pctSign = if (barPct >= 0.0) "+" else ""
        val hudText = "O ${fmtPrice(hudCandle.open)}  H ${fmtPrice(hudCandle.high)}  L ${fmtPrice(hudCandle.low)}  C ${fmtPrice(hudCandle.close)} ($pctSign${String.format(Locale.US, "%.2f", barPct)}%)  V ${fmtCompactVol(hudCandle.volume)}"
        drawRect(palette.canvasBg.copy(alpha = 0.92f), Offset(0f, 0f), Size(chartW, topHudH))
        safeText(tm, hudText, 6f, 4f, hudColor, sizeSp = 8, bold = true)

        // TradingView-style Time & Price Range Measure Tool overlay
        if (measureStartIndex != null && measureStartIndex in candles.indices) {
            val endIdx = (measureEndIndex ?: measureStartIndex).coerceIn(candles.indices)
            val i1 = min(measureStartIndex, endIdx)
            val i2 = max(measureStartIndex, endIdx)
            val c1 = candles[measureStartIndex]
            val c2 = candles[endIdx]
            val x1 = xOf(i1).coerceIn(0f, chartW)
            val x2 = xOf(i2).coerceIn(0f, chartW)
            val y1 = yOf(c1.close).coerceIn(topHudH, plotBottom)
            val y2 = yOf(c2.close).coerceIn(topHudH, plotBottom)
            val priceDelta = c2.close - c1.close
            val pctDelta = if (c1.close != 0.0) (priceDelta / c1.close) * 100.0 else 0.0
            val rangeColor = if (priceDelta >= 0) palette.bull else palette.bear

            val left = min(x1, x2)
            val top = min(y1, y2)
            val rectW = abs(x2 - x1).coerceAtLeast(4f)
            val rectH = abs(y2 - y1).coerceAtLeast(4f)

            drawRect(rangeColor.copy(alpha = 0.16f), Offset(left, top), Size(rectW, rectH))
            drawRect(rangeColor, Offset(left, top), Size(rectW, rectH), style = Stroke(1.5f))
            drawCircle(rangeColor, radius = 4.5f, center = Offset(xOf(measureStartIndex).coerceIn(0f, chartW), y1))
            drawCircle(rangeColor, radius = 4.5f, center = Offset(xOf(endIdx).coerceIn(0f, chartW), y2))

            val barsCount = abs(endIdx - measureStartIndex)
            val durMins = abs(Duration.between(c1.timestamp, c2.timestamp).toMinutes())
            val durLabel = when {
                durMins >= 1440 -> "${durMins / 1440}d ${(durMins % 1440) / 60}h"
                durMins >= 60 -> "${durMins / 60}h ${durMins % 60}m"
                else -> "${durMins}m"
            }
            val sign = if (priceDelta >= 0) "+" else ""
            val summary = "$sign${fmtPrice(priceDelta)} ($sign${String.format(Locale.US, "%.2f", pctDelta)}%) • $barsCount bars • $durLabel"
            val labelX = left.coerceIn(6f, (chartW - 190f).coerceAtLeast(6f))
            val labelY = (top - 22f).coerceIn(topHudH + 2f, (plotBottom - 22f).coerceAtLeast(topHudH + 2f))
            drawRoundRect(
                color = rangeColor,
                topLeft = Offset(labelX - 4f, labelY - 2f),
                size = Size(195f.coerceAtMost(chartW - labelX + 2f), 18f),
                cornerRadius = CornerRadius(4f, 4f)
            )
            safeText(tm, summary, labelX, labelY + 1f, Color.White, 8, bold = true)
        }
    }
}

@Composable
fun LowerPaneCanvas(
    analysis: ChartAnalysis,
    pane: LowerPane,
    window: ChartWindow,
    showDivergences: Boolean,
    palette: ChartPalette,
    modifier: Modifier = Modifier
) {
    val tm = rememberTextMeasurer()
    Canvas(modifier = modifier) {
        val candles = analysis.candles
        if (candles.isEmpty() || window.end <= window.start) return@Canvas
        drawRect(palette.canvasBg, Offset.Zero, size)
        val axisW = AXIS_DP.dp.toPx()
        val chartW = size.width - axisW
        val barW = chartW / window.count
        val xOf: (Int) -> Float = { i -> ((i - window.start) + 0.5f) * barW }
        hLine(0.5f, 0f, size.width, palette.axisDivider, 1f)
        drawLine(palette.axisDivider, Offset(chartW, 0f), Offset(chartW, size.height), strokeWidth = 1f)

        fun scaleOf(values: List<Double?>, symmetric: Boolean = false): Pair<Double, Double>? {
            var mx = Double.NEGATIVE_INFINITY
            var mn = Double.POSITIVE_INFINITY
            for (i in window.start until window.end) {
                val v = values.getOrNull(i) ?: continue
                mx = max(mx, v)
                mn = min(mn, v)
            }
            if (!mx.isFinite() || !mn.isFinite()) return null
            if (symmetric) {
                val m = max(abs(mx), abs(mn)).coerceAtLeast(1e-9)
                return -m to m
            }
            if (mx <= mn) return (mn - 1.0) to (mx + 1.0)
            return mn to mx
        }

        fun yFor(range: Pair<Double, Double>): (Double) -> Float = { v ->
            val (mn, mx) = range
            (size.height - ((v - mn) / (mx - mn)) * (size.height - 6f) - 3f).toFloat()
        }

        when (pane) {
            LowerPane.VOLUME -> {
                val vols = candles.map<com.example.domain.signal.Candle, Double?> { it.volume }
                val range = scaleOf(vols)?.let { 0.0 to it.second } ?: return@Canvas
                val y = yFor(range)
                val bodyW = (barW * 0.7f).coerceAtLeast(1f)
                for (i in window.start until window.end) {
                    val c = candles[i]
                    val ma = analysis.volumeMa20.getOrNull(i)
                    val above = ma != null && c.volume > ma
                    val col = (if (c.close >= c.open) palette.bull else palette.bear).copy(alpha = if (above) 0.95f else 0.4f)
                    val top = y(c.volume)
                    drawRect(col, Offset(xOf(i) - bodyW / 2f, top), Size(bodyW, (size.height - top).coerceAtLeast(1f)))
                }
                drawPath(seriesPath(analysis.volumeMa20, window, xOf, y), palette.amber, style = Stroke(1.5f))
                safeText(tm, "Vol • MA20 (bright = above MA)", 4f, 2f, palette.muted)
            }
            LowerPane.RSI -> {
                val range = 0.0 to 100.0
                val y = yFor(range)
                hLine(y(70.0), 0f, chartW, palette.bear.copy(alpha = 0.6f), 1f, dashed = true)
                hLine(y(30.0), 0f, chartW, palette.bull.copy(alpha = 0.6f), 1f, dashed = true)
                hLine(y(50.0), 0f, chartW, palette.grid, 0.8f)
                drawPath(seriesPath(analysis.rsi14, window, xOf, y), palette.violet, style = Stroke(1.6f))
                if (showDivergences) {
                    analysis.divergences
                        .filter { it.kind.name.startsWith("RSI") && it.fromIndex >= window.start && it.toIndex < window.end }
                        .forEach { d ->
                            val col = if (d.kind.bullish) palette.bull else palette.bear
                            drawLine(col, Offset(xOf(d.fromIndex), y(d.fromOsc)), Offset(xOf(d.toIndex), y(d.toOsc)), strokeWidth = 2f)
                        }
                }
                val last = analysis.rsi14.getOrNull(window.end - 1)
                safeText(tm, "RSI 14 ${last?.let { String.format(Locale.US, "%.1f", it) } ?: "--"}", 4f, 2f, palette.muted)
            }
            LowerPane.OBV -> {
                val obv = analysis.obv.map<Double, Double?> { it }
                val range = scaleOf(obv) ?: return@Canvas
                drawPath(seriesPath(obv, window, xOf, yFor(range)), palette.cyan, style = Stroke(1.6f))
                safeText(tm, "On-Balance Volume", 4f, 2f, palette.muted)
            }
            LowerPane.ELDER -> {
                val range = scaleOf(analysis.elderForce13, symmetric = true) ?: return@Canvas
                val y = yFor(range)
                val zero = y(0.0)
                hLine(zero, 0f, chartW, palette.grid, 1f)
                val bodyW = (barW * 0.7f).coerceAtLeast(1f)
                for (i in window.start until window.end) {
                    val v = analysis.elderForce13.getOrNull(i) ?: continue
                    val yy = y(v)
                    val col = if (v >= 0) palette.bull else palette.bear
                    drawRect(col.copy(alpha = 0.75f), Offset(xOf(i) - bodyW / 2f, min(yy, zero)), Size(bodyW, abs(zero - yy).coerceAtLeast(1f)))
                }
                safeText(tm, "Elder Force Index (13)", 4f, 2f, palette.muted)
            }
            LowerPane.DELTA -> {
                val deltas = analysis.deltas.map<Double, Double?> { it }
                val range = scaleOf(deltas, symmetric = true) ?: return@Canvas
                val y = yFor(range)
                val zero = y(0.0)
                hLine(zero, 0f, chartW, palette.grid, 1f)
                val bodyW = (barW * 0.7f).coerceAtLeast(1f)
                for (i in window.start until window.end) {
                    val v = analysis.deltas.getOrNull(i) ?: continue
                    val yy = y(v)
                    val col = if (v >= 0) palette.bull else palette.bear
                    drawRect(col.copy(alpha = 0.7f), Offset(xOf(i) - bodyW / 2f, min(yy, zero)), Size(bodyW, abs(zero - yy).coerceAtLeast(1f)))
                }
                val cvd = analysis.cumulativeDelta.map<Double, Double?> { it }
                scaleOf(cvd)?.let { r -> drawPath(seriesPath(cvd, window, xOf, yFor(r)), palette.amber, style = Stroke(1.6f)) }
                safeText(
                    tm,
                    if (analysis.orderFlow.usesTrueDelta) "Delta (aggressor) • CVD" else "Delta (estimated from bar) • CVD",
                    4f, 2f, palette.muted
                )
            }
            LowerPane.MACD -> {
                val macdVals = analysis.macd.map { it?.macd }
                val sigVals = analysis.macd.map { it?.signal }
                val histVals = analysis.macd.map { it?.histogram }
                val combined = analysis.macd.map { pt ->
                    pt?.let { max(abs(it.macd), max(abs(it.signal), abs(it.histogram))) }
                }
                val range = scaleOf(combined, symmetric = true) ?: return@Canvas
                val y = yFor(range)
                val zero = y(0.0)
                hLine(zero, 0f, chartW, palette.grid, 0.9f)
                val bodyW = (barW * 0.65f).coerceAtLeast(1f)
                for (i in window.start until window.end) {
                    val h = histVals.getOrNull(i) ?: continue
                    val yy = y(h)
                    val col = if (h >= 0.0) palette.bull else palette.bear
                    drawRect(col.copy(alpha = 0.65f), Offset(xOf(i) - bodyW / 2f, min(yy, zero)), Size(bodyW, abs(zero - yy).coerceAtLeast(1f)))
                }
                drawPath(seriesPath(macdVals, window, xOf, y), palette.cyan, style = Stroke(1.5f))
                drawPath(seriesPath(sigVals, window, xOf, y), palette.amber, style = Stroke(1.4f))
                val last = analysis.macd.getOrNull(window.end - 1)
                safeText(tm, "MACD ${last?.let { String.format(Locale.US, "%.2f", it.macd) } ?: "--"}", 4f, 2f, palette.muted)
            }
            LowerPane.STOCHASTIC -> {
                val range = 0.0 to 100.0
                val y = yFor(range)
                hLine(y(80.0), 0f, chartW, palette.bear.copy(alpha = 0.6f), 1f, dashed = true)
                hLine(y(20.0), 0f, chartW, palette.bull.copy(alpha = 0.6f), 1f, dashed = true)
                drawPath(seriesPath(analysis.stochastic.map { it?.k }, window, xOf, y), palette.cyan, style = Stroke(1.5f))
                drawPath(seriesPath(analysis.stochastic.map { it?.d }, window, xOf, y), palette.amber, style = Stroke(1.4f))
                val last = analysis.stochastic.getOrNull(window.end - 1)
                safeText(
                    tm,
                    "Stoch %K ${last?.let { String.format(Locale.US, "%.1f", it.k) } ?: "--"} • %D ${last?.let { String.format(Locale.US, "%.1f", it.d) } ?: "--"}",
                    4f, 2f, palette.muted
                )
            }
            LowerPane.ATR -> {
                val combined = analysis.atr7.zip(analysis.atr14) { a, b -> if (a == null) b else if (b == null) a else max(a, b) }
                val range = scaleOf(combined)?.let { (it.first * 0.9) to (it.second * 1.05) } ?: return@Canvas
                val y = yFor(range)
                drawPath(seriesPath(analysis.atr7, window, xOf, y), palette.cyan, style = Stroke(1.5f))
                drawPath(seriesPath(analysis.atr14, window, xOf, y), palette.amber, style = Stroke(1.5f))
                val a7 = analysis.atr7.getOrNull(window.end - 1)
                val a14 = analysis.atr14.getOrNull(window.end - 1)
                safeText(tm, "ATR7 ${a7?.let { fmtPrice(it) } ?: "--"} • ATR14 ${a14?.let { fmtPrice(it) } ?: "--"}", 4f, 2f, palette.muted)
            }
        }
    }
}
