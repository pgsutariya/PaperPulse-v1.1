package com.example.ui.screens.chart

import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.toColorInt
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import com.example.data.alerts.PriceAlertCondition
import com.example.domain.chart.ChartDragHelper
import com.example.domain.chart.ChartDragReadout
import com.example.domain.chart.ChartDraggableTarget
import com.example.domain.chart.DraggableLineKind
import com.example.domain.model.MarketSegment
import com.example.domain.model.Position
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.CompiledDrawingSet
import com.example.domain.chart.EngineeredLiquidityOverlay
import com.example.domain.chart.EngineeredPoolStatus
import com.example.domain.chart.FibonacciLevels
import com.example.domain.chart.LiquidityDeltaProfilerResult
import com.example.domain.chart.Range26Result
import com.example.domain.chart.TrendEmaState
import com.example.domain.chart.TrendikaterrTtcResult
import com.example.domain.chart.TtcMarkerKind
import com.example.domain.engine.MarketClock
import com.example.domain.pattern.OteFibonacciEvaluation
import com.example.domain.scripting.LipiPlotSeries
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val AXIS_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val AXIS_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM", Locale.US)

private fun parseHexColorOr(hex: String?, fallback: Color): Color {
    if (hex.isNullOrBlank()) return fallback
    return runCatching {
        Color(hex.trim().toColorInt())
    }.getOrDefault(fallback)
}

private fun formatAxisPrice(price: Double): String = when {
    abs(price) >= 10_000.0 -> String.format(Locale.US, "%.1f", price)
    abs(price) >= 100.0 -> String.format(Locale.US, "%.2f", price)
    abs(price) >= 1.0 -> String.format(Locale.US, "%.2f", price)
    else -> String.format(Locale.US, "%.4f", price)
}

private fun toHeikinAshi(src: List<Candle>): List<Candle> {
    if (src.isEmpty()) return src
    val out = ArrayList<Candle>(src.size)
    var prevOpen = (src[0].open + src[0].close) / 2.0
    var prevClose = (src[0].open + src[0].high + src[0].low + src[0].close) / 4.0
    for (i in src.indices) {
        val c = src[i]
        val haClose = (c.open + c.high + c.low + c.close) / 4.0
        val haOpen = if (i == 0) (c.open + c.close) / 2.0 else (prevOpen + prevClose) / 2.0
        val haHigh = maxOf(c.high, haOpen, haClose)
        val haLow = minOf(c.low, haOpen, haClose)
        out.add(c.copy(open = haOpen, high = haHigh, low = haLow, close = haClose))
        prevOpen = haOpen
        prevClose = haClose
    }
    return out
}

/**
 * Hardware-independent, zero-WebView native Jetpack Compose financial chart renderer.
 *
 * Guarantees immediate, crisp candlestick rendering across all Android devices and streaming
 * emulators without WebView GPU compositing black-screens or CSP/file:// failures.
 */
@Composable
fun NativeFinancialChartCanvas(
    candles: List<Candle>,
    isDarkTheme: Boolean,
    chartStyle: GoChartStyle = GoChartStyle.CANDLES,
    symbol: String = "",
    timeframeLabel: String = "",
    showHud: Boolean = false,
    watermarkLabel: String = "",
    sma20: List<Double?> = emptyList(),
    showSma20: Boolean = false,
    showVolume: Boolean = true,
    showRenkoTrail: Boolean = false,
    renkoBullLine: List<Double?> = emptyList(),
    renkoBearLine: List<Double?> = emptyList(),
    lipiOverlays: List<LipiPlotSeries> = emptyList(),
    priceLines: List<ChartPriceLineSpec> = emptyList(),
    zoneBoxes: List<ChartZoneBoxSpec> = emptyList(),
    compiledDrawings: CompiledDrawingSet = CompiledDrawingSet(),
    tradeLines: List<GoChartTradeLine> = emptyList(),
    camarillaLevels: CamarillaLevels? = null,
    fibonacciLevels: FibonacciLevels? = null,
    engineeredLiquidity: EngineeredLiquidityOverlay? = null,
    trendikaterrTtc: TrendikaterrTtcResult? = null,
    liquidityProfiler: LiquidityDeltaProfilerResult? = null,
    vwapSeries: List<Double?> = emptyList(),
    showVwap: Boolean = false,
    oteEvaluation: OteFibonacciEvaluation? = null,
    range26Result: Range26Result? = null,
    priceAlertLines: List<ChartPriceAlertLine> = emptyList(),
    enableLivePulse: Boolean = true,
    fitContentSignal: Int = 0,
    onCrosshairCandle: (Candle, Boolean) -> Unit = { _, _ -> },
    onPriceTap: (x: Float, y: Float, price: Double, timeSec: Long) -> Unit = { _, _, _, _ -> },
    onLastPriceTapped: (Double) -> Unit = {},
    onVisibleRangeChanged: (from: Double, to: Double) -> Unit = { _, _ -> },
    draggablePosition: Position? = null,
    segment: MarketSegment = MarketSegment.NSE,
    tickSize: Double = 0.05,
    onMoveAlertLine: (alertId: String, newPrice: Double) -> Unit = { _, _ -> },
    onMovePositionRiskLine: (isSl: Boolean, newPrice: Double) -> Unit = { _, _ -> },
    onMoveDraftRiskLine: (isSl: Boolean, newPrice: Double) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val displayCandles = remember(candles, chartStyle) {
        val clean = candles.filter {
            it.open.isFinite() && it.high.isFinite() && it.low.isFinite() && it.close.isFinite() && it.close > 0.0
        }
        if (chartStyle == GoChartStyle.HEIKIN_ASHI) toHeikinAshi(clean) else clean
    }

    var visibleCount by remember { mutableIntStateOf(65) }
    var rightOffset by remember { mutableFloatStateOf(0f) }
    var crosshairPos by remember { mutableStateOf<Offset?>(null) }

    // Latest plot bounds for accurate tap-to-price conversion
    var lastPadTop by remember { mutableFloatStateOf(16f) }
    var lastPriceH by remember { mutableFloatStateOf(100f) }
    var lastPadLeft by remember { mutableFloatStateOf(8f) }
    var lastPlotW by remember { mutableFloatStateOf(200f) }
    var lastMinPrice by remember { mutableStateOf(0.0) }
    var lastMaxPrice by remember { mutableStateOf(1.0) }
    var lastStartIdx by remember { mutableIntStateOf(0) }
    var lastSliceSize by remember { mutableIntStateOf(0) }
    var activeDragReadout by remember { mutableStateOf<ChartDragReadout?>(null) }

    val draggableTargets = remember(priceAlertLines, tradeLines) {
        buildList {
            priceAlertLines.filter { it.isActive }.forEach { al ->
                add(ChartDraggableTarget(al.id, DraggableLineKind.ALERT, al.price, al.label, al.colorHex))
            }
            tradeLines.forEach { tl ->
                when (tl.label) {
                    "POS SL" -> add(ChartDraggableTarget("POS_SL", DraggableLineKind.POS_SL, tl.price, tl.label, tl.colorHex))
                    "POS TGT" -> add(ChartDraggableTarget("POS_TGT", DraggableLineKind.POS_TARGET, tl.price, tl.label, tl.colorHex))
                    "DRAFT SL" -> add(ChartDraggableTarget("DRAFT_SL", DraggableLineKind.DRAFT_SL, tl.price, tl.label, tl.colorHex))
                    "DRAFT TGT" -> add(ChartDraggableTarget("DRAFT_TGT", DraggableLineKind.DRAFT_TARGET, tl.price, tl.label, tl.colorHex))
                }
            }
        }
    }
    val latestDraggableTargets by rememberUpdatedState(draggableTargets)
    val latestDragPos by rememberUpdatedState(draggablePosition)
    val latestDragSeg by rememberUpdatedState(segment)
    val latestDragTick by rememberUpdatedState(tickSize)
    val latestMoveAlert by rememberUpdatedState(onMoveAlertLine)
    val latestMovePos by rememberUpdatedState(onMovePositionRiskLine)
    val latestMoveDraft by rememberUpdatedState(onMoveDraftRiskLine)

    val latestCrosshairCb by rememberUpdatedState(onCrosshairCandle)
    val latestPriceTapCb by rememberUpdatedState(onPriceTap)
    val latestLastPriceCb by rememberUpdatedState(onLastPriceTapped)
    val latestRangeCb by rememberUpdatedState(onVisibleRangeChanged)
    val latestDisplayCandles by rememberUpdatedState(displayCandles)

    // Reset viewport cleanly on explicit fitContentSignal or symbol switch
    LaunchedEffect(fitContentSignal, symbol) {
        visibleCount = min(80, max(30, displayCandles.size.coerceAtLeast(30)))
        rightOffset = 0f
        crosshairPos = null
    }

    val motionState = rememberLiveCandleMotionState(
        seriesKey = "$symbol|${chartStyle.name}",
        lastCandle = displayCandles.lastOrNull(),
        enableLivePulse = enableLivePulse && rightOffset.roundToInt() == 0
    )
    val anyAlertCrossed = remember(priceAlertLines) { priceAlertLines.any { it.isRecentlyCrossed } }
    val alertCrossPulseState = if (anyAlertCrossed) {
        val t = rememberInfiniteTransition(label = "native_alert_cross_pulse")
        t.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 680, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "native_alert_cross_alpha"
        )
    } else {
        remember { mutableStateOf(1f) }
    }

    // Emit latest candle into crosshair readout whenever candles update while not actively hovering
    LaunchedEffect(displayCandles) {
        val last = displayCandles.lastOrNull()
        if (last != null && crosshairPos == null) {
            latestCrosshairCb(last, false)
        }
        val vis = max(12, min(displayCandles.size, visibleCount))
        val end = displayCandles.size.toDouble()
        val start = max(0.0, end - vis)
        if (displayCandles.isNotEmpty()) {
            latestRangeCb(start, end)
        }
    }

    val bgColor = if (isDarkTheme) Color(0xFF0B1220) else Color(0xFFF8FAFC)
    val gridColor = if (isDarkTheme) Color(0xFF1E293B) else Color(0xFFE2E8F0)
    val axisTextArgb = if (isDarkTheme) 0xFF94A3B8.toInt() else 0xFF475569.toInt()
    val strongTextArgb = if (isDarkTheme) 0xFFF8FAFC.toInt() else 0xFF0F172A.toInt()
    val hudBgColor = if (isDarkTheme) Color(0xDD0F172A) else Color(0xE8FFFFFF)
    val bullColor = if (isDarkTheme) Color(0xFF26A69A) else Color(0xFF0F9D82)
    val bearColor = if (isDarkTheme) Color(0xFFEF5350) else Color(0xFFE02F3F)
    val lineSeriesColor = if (isDarkTheme) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val crosshairColor = if (isDarkTheme) Color(0x9994A3B8) else Color(0x99475569)

    Box(
        modifier = modifier
            .background(bgColor)
            .semantics {
                contentDescription = if (symbol.isNotBlank()) "$symbol interactive price chart" else "Interactive candlestick chart"
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val targets = latestDraggableTargets
                    val span = lastMaxPrice - lastMinPrice
                    if (targets.isEmpty() || lastPriceH <= 1f || span <= 0.0) return@awaitEachGesture
                    val slopPx = 20.dp.toPx()
                    val hitTarget = targets.minByOrNull { target ->
                        val lineY = lastPadTop + lastPriceH * (1f - ((target.price - lastMinPrice) / span).toFloat())
                        abs(down.position.y - lineY)
                    }?.takeIf { target ->
                        val lineY = lastPadTop + lastPriceH * (1f - ((target.price - lastMinPrice) / span).toFloat())
                        abs(down.position.y - lineY) <= slopPx
                    } ?: return@awaitEachGesture

                    val dragStart = awaitVerticalTouchSlopOrCancellation(down.id) { change, _ ->
                        change.consume()
                    } ?: return@awaitEachGesture

                    fun priceAtY(y: Float): Double {
                        val ratio = ((y - lastPadTop) / lastPriceH).coerceIn(0f, 1f).toDouble()
                        return lastMaxPrice - ratio * span
                    }
                    activeDragReadout = ChartDragHelper.computeProjectedReadout(
                        target = hitTarget,
                        rawNewPrice = priceAtY(dragStart.position.y),
                        position = latestDragPos,
                        segment = latestDragSeg,
                        tickSize = latestDragTick
                    )
                    val finished = verticalDrag(dragStart.id) { change ->
                        change.consume()
                        activeDragReadout = ChartDragHelper.computeProjectedReadout(
                            target = hitTarget,
                            rawNewPrice = priceAtY(change.position.y),
                            position = latestDragPos,
                            segment = latestDragSeg,
                            tickSize = latestDragTick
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
                    activeDragReadout = null
                }
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val bars = latestDisplayCandles
                    if (bars.isEmpty()) return@detectTransformGestures
                    if (zoom != 1f && zoom.isFinite() && zoom > 0.2f) {
                        val nextVis = (visibleCount / zoom).roundToInt().coerceIn(14, max(14, min(220, bars.size)))
                        visibleCount = nextVis
                    }
                    if (abs(pan.x) > 0.5f) {
                        val pw = max(80f, lastPlotW)
                        val barsPerPx = visibleCount.toFloat() / pw
                        val maxOff = max(0, bars.size - min(bars.size, visibleCount)).toFloat()
                        rightOffset = (rightOffset + pan.x * barsPerPx).coerceIn(0f, maxOff)
                    }
                    val vis = max(12, min(bars.size, visibleCount))
                    val endIdx = bars.size - rightOffset.roundToInt().coerceIn(0, max(0, bars.size - vis))
                    val startIdx = max(0, endIdx - vis)
                    latestRangeCb(startIdx.toDouble(), endIdx.toDouble())
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val bars = latestDisplayCandles
                    if (bars.isEmpty()) return@detectTapGestures
                    crosshairPos = offset
                    val plotRight = lastPadLeft + lastPlotW
                    val lastBar = bars.last()
                    // Right-axis tap near last price
                    if (offset.x >= plotRight) {
                        latestLastPriceCb(lastBar.close)
                        return@detectTapGestures
                    }
                    if (lastPriceH > 1f && lastMaxPrice > lastMinPrice) {
                        val clampedY = offset.y.coerceIn(lastPadTop, lastPadTop + lastPriceH)
                        val ratio = ((clampedY - lastPadTop) / lastPriceH).toDouble()
                        val tappedPrice = lastMaxPrice - ratio * (lastMaxPrice - lastMinPrice)
                        val stepX = lastPlotW / max(1, lastSliceSize)
                        val localIdx = ((offset.x - lastPadLeft) / stepX).toInt()
                            .coerceIn(0, max(0, lastSliceSize - 1))
                        val globalIdx = (lastStartIdx + localIdx).coerceIn(0, bars.lastIndex)
                        val tappedBar = bars[globalIdx]
                        latestCrosshairCb(tappedBar, true)
                        if (tappedPrice.isFinite() && tappedPrice > 0.0) {
                            latestPriceTapCb(offset.x, offset.y, tappedPrice, tappedBar.timestamp.epochSecond)
                        }
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 4f || h <= 4f) return@Canvas

            val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = axisTextArgb
                textSize = 10.dp.toPx()
                typeface = Typeface.MONOSPACE
            }
            val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = strongTextArgb
                textSize = 10.5.dp.toPx()
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                textSize = 9.5.dp.toPx()
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }

            if (displayCandles.isEmpty()) {
                drawIntoCanvas { canvas ->
                    axisPaint.textAlign = Paint.Align.CENTER
                    axisPaint.textSize = 12.dp.toPx()
                    val msg = if (symbol.isNotBlank()) "Loading $symbol candles…" else "Loading chart candles…"
                    canvas.nativeCanvas.drawText(msg, w / 2f, h / 2f, axisPaint)
                }
                return@Canvas
            }

            val padTop = if (showHud) 30.dp.toPx() else 12.dp.toPx()
            val padBottom = 22.dp.toPx()
            val padLeft = 6.dp.toPx()
            val padRight = 64.dp.toPx()
            val plotW = (w - padLeft - padRight).coerceAtLeast(40f)
            val plotH = (h - padTop - padBottom).coerceAtLeast(40f)
            val volH = if (showVolume) plotH * 0.19f else 0f
            val priceH = (plotH - volH - if (showVolume) 6.dp.toPx() else 0f).coerceAtLeast(24f)

            val visCount = max(12, min(displayCandles.size, visibleCount))
            val maxOff = max(0, displayCandles.size - visCount)
            val rightOff = rightOffset.roundToInt().coerceIn(0, maxOff)
            val endIdx = displayCandles.size - rightOff
            val startIdx = max(0, endIdx - visCount)
            val slice = displayCandles.subList(startIdx, endIdx)
            if (slice.isEmpty()) return@Canvas

            val expectedSeriesKey = "$symbol|${chartStyle.name}"
            val rawTipTs = slice.last().timestamp.epochSecond
            val hasAnimatedTip = endIdx == displayCandles.size &&
                motionState.settledSeriesKeyState.value == expectedSeriesKey &&
                motionState.settledTimestampSecState.value == rawTipTs &&
                motionState.animClose.value > 0f &&
                motionState.animHigh.value > 0f &&
                motionState.animLow.value > 0f
            val tipOpen = slice.last().open
            val tipClose = if (hasAnimatedTip) motionState.animClose.value.toDouble() else slice.last().close
            val tipHigh = if (hasAnimatedTip) max(motionState.animHigh.value.toDouble(), max(tipOpen, tipClose)) else slice.last().high
            val tipLow = if (hasAnimatedTip) min(motionState.animLow.value.toDouble(), min(tipOpen, tipClose)) else slice.last().low

            var minPrice = Double.POSITIVE_INFINITY
            var maxPrice = Double.NEGATIVE_INFINITY
            var maxVol = 1.0
            for (i in slice.indices) {
                val c = slice[i]
                val cLow = if (hasAnimatedTip && i == slice.lastIndex) tipLow else c.low
                val cHigh = if (hasAnimatedTip && i == slice.lastIndex) tipHigh else c.high
                if (cLow < minPrice) minPrice = cLow
                if (cHigh > maxPrice) maxPrice = cHigh
                if (c.volume.isFinite() && c.volume > maxVol) maxVol = c.volume
            }
            if (showSma20) {
                for (i in startIdx until endIdx) {
                    val v = sma20.getOrNull(i)
                    if (v != null && v.isFinite()) {
                        minPrice = min(minPrice, v)
                        maxPrice = max(maxPrice, v)
                    }
                }
            }
            lipiOverlays.filter { it.isOverlay }.forEach { plot ->
                for (i in startIdx until endIdx) {
                    val v = plot.values.getOrNull(i)
                    if (v != null && v.isFinite()) {
                        minPrice = min(minPrice, v)
                        maxPrice = max(maxPrice, v)
                    }
                }
            }
            if (!minPrice.isFinite() || !maxPrice.isFinite() || maxPrice <= minPrice) {
                val mid = slice.last().close.coerceAtLeast(1.0)
                minPrice = mid * 0.99
                maxPrice = mid * 1.01
            }
            val rangePad = (maxPrice - minPrice) * 0.08
            minPrice -= rangePad
            maxPrice += rangePad

            // Persist plot metrics for tap-to-price accuracy
            lastPadTop = padTop
            lastPriceH = priceH
            lastPadLeft = padLeft
            lastPlotW = plotW
            lastMinPrice = minPrice
            lastMaxPrice = maxPrice
            lastStartIdx = startIdx
            lastSliceSize = slice.size

            val stepX = plotW / max(1, slice.size).toFloat()
            fun xAt(localIdx: Int): Float = padLeft + (localIdx + 0.5f) * stepX
            fun yAt(price: Double): Float =
                padTop + priceH * (1f - ((price - minPrice) / (maxPrice - minPrice)).toFloat())

            // 1. Horizontal price grid + right price axis divider & labels
            val gridCount = 4
            for (g in 0..gridCount) {
                val y = padTop + (priceH * g) / gridCount.toFloat()
                val pxVal = maxPrice - ((maxPrice - minPrice) * g) / gridCount.toDouble()
                drawLine(
                    color = gridColor,
                    start = Offset(padLeft, y),
                    end = Offset(padLeft + plotW, y),
                    strokeWidth = 1f
                )
                drawIntoCanvas { canvas ->
                    axisPaint.textAlign = Paint.Align.LEFT
                    canvas.nativeCanvas.drawText(
                        formatAxisPrice(pxVal),
                        padLeft + plotW + 5.dp.toPx(),
                        y + 3.dp.toPx(),
                        axisPaint
                    )
                }
            }
            // Right axis vertical divider
            drawLine(
                color = gridColor,
                start = Offset(padLeft + plotW, padTop),
                end = Offset(padLeft + plotW, padTop + plotH),
                strokeWidth = 1f
            )

            // 2. Time axis labels at bottom
            val spanSec = abs(slice.last().timestamp.epochSecond - slice.first().timestamp.epochSecond)
            val timeFmt = if (spanSec > 86_400L * 2L) AXIS_DATE_FMT else AXIS_TIME_FMT
            val labelSlots = 4
            for (s in 0 until labelSlots) {
                val idx = ((slice.size - 1) * s / max(1, labelSlots - 1)).coerceIn(0, slice.lastIndex)
                val x = xAt(idx)
                val tsText = timeFmt.format(slice[idx].timestamp.atZone(MarketClock.IST_ZONE))
                drawIntoCanvas { canvas ->
                    axisPaint.textAlign = Paint.Align.CENTER
                    canvas.nativeCanvas.drawText(tsText, x, h - 6.dp.toPx(), axisPaint)
                }
            }

            // 3. Shaded Zone Boxes (from LightweightChart zoneBoxes and GoCharting drawings)
            zoneBoxes.forEach { box ->
                val yHi = yAt(box.high).coerceIn(padTop, padTop + priceH)
                val yLo = yAt(box.low).coerceIn(padTop, padTop + priceH)
                val zColor = parseHexColorOr(box.colorHex, Color(0xFF2962FF))
                val top = min(yHi, yLo)
                val rectH = max(2f, abs(yLo - yHi))
                drawRect(
                    color = zColor.copy(alpha = 0.16f),
                    topLeft = Offset(padLeft, top),
                    size = Size(plotW, rectH)
                )
                drawRect(
                    color = zColor.copy(alpha = 0.7f),
                    topLeft = Offset(padLeft, top),
                    size = Size(plotW, rectH),
                    style = Stroke(width = 1.dp.toPx())
                )
            }
            compiledDrawings.zones.forEach { z ->
                val yHi = yAt(z.priceHigh.toDouble()).coerceIn(padTop, padTop + priceH)
                val yLo = yAt(z.priceLow.toDouble()).coerceIn(padTop, padTop + priceH)
                val zColor = parseHexColorOr(z.colorHex, Color(0xFFEC4899))
                val top = min(yHi, yLo)
                val rectH = max(2f, abs(yLo - yHi))
                drawRect(
                    color = zColor.copy(alpha = 0.16f),
                    topLeft = Offset(padLeft, top),
                    size = Size(plotW, rectH)
                )
                drawRect(
                    color = zColor,
                    topLeft = Offset(padLeft, top),
                    size = Size(plotW, rectH),
                    style = Stroke(width = 1.dp.toPx())
                )
            }

            // 4. Volume Histogram
            val barW = max(2f, stepX * 0.66f)
            if (showVolume && volH > 4f) {
                val volBottom = padTop + plotH
                for (i in slice.indices) {
                    val c = slice[i]
                    val ratio = ((c.volume.coerceAtLeast(0.0)) / maxVol).toFloat().coerceIn(0f, 1f)
                    val vh = ratio * volH
                    if (vh > 0.5f) {
                        val isUp = c.close >= c.open
                        drawRect(
                            color = (if (isUp) bullColor else bearColor).copy(alpha = 0.30f),
                            topLeft = Offset(xAt(i) - barW / 2f, volBottom - vh),
                            size = Size(barW, vh)
                        )
                    }
                }
            }

            // 5. Candles or Line Series (with smoothed live rightmost candle & tick flash halo)
            val tickFlash = if (enableLivePulse && endIdx == displayCandles.size) motionState.tickFlash.value else 0f
            val tickDir = motionState.tickDirectionState.value
            if (chartStyle == GoChartStyle.LINE) {
                val linePath = Path()
                slice.forEachIndexed { i, c ->
                    val x = xAt(i)
                    val cClose = if (hasAnimatedTip && i == slice.lastIndex) tipClose else c.close
                    val y = yAt(cClose)
                    if (i == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
                }
                drawPath(
                    path = linePath,
                    color = lineSeriesColor,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            } else {
                val wickStroke = max(1.2f, 1.2.dp.toPx())
                for (i in slice.indices) {
                    val c = slice[i]
                    val isTip = hasAnimatedTip && i == slice.lastIndex
                    val cClose = if (isTip) tipClose else c.close
                    val cHigh = if (isTip) tipHigh else c.high
                    val cLow = if (isTip) tipLow else c.low
                    val cx = xAt(i)
                    val isUp = cClose >= c.open
                    val col = if (isUp) bullColor else bearColor
                    val yHi = yAt(cHigh)
                    val yLo = yAt(cLow)
                    val yO = yAt(c.open)
                    val yC = yAt(cClose)
                    val top = min(yO, yC)
                    val bodyH = max(2f, abs(yC - yO))
                    if (isTip && tickFlash > 0.01f) {
                        val glowCol = when {
                            tickDir > 0 -> bullColor
                            tickDir < 0 -> bearColor
                            else -> col
                        }
                        val glowTop = min(yHi, top) - 3f
                        val glowBot = max(yLo, top + bodyH) + 3f
                        drawRoundRect(
                            color = glowCol.copy(alpha = 0.24f * tickFlash),
                            topLeft = Offset(cx - barW * 0.9f, glowTop),
                            size = Size(max(8f, barW * 1.8f), max(6f, glowBot - glowTop)),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                    }
                    // High-Low wick
                    drawLine(
                        color = col,
                        start = Offset(cx, yHi),
                        end = Offset(cx, yLo),
                        strokeWidth = wickStroke
                    )
                    // Open-Close body
                    drawRect(
                        color = col,
                        topLeft = Offset(cx - barW / 2f, top),
                        size = Size(barW, bodyH)
                    )
                }
            }

            // Helper for line overlays
            fun drawOverlaySeries(values: List<Double?>, color: Color, widthDp: Float = 1.7f) {
                if (values.isEmpty()) return
                val path = Path()
                var started = false
                for (i in slice.indices) {
                    val v = values.getOrNull(startIdx + i)
                    if (v != null && v.isFinite()) {
                        val x = xAt(i)
                        val y = yAt(v)
                        if (!started) {
                            path.moveTo(x, y)
                            started = true
                        } else {
                            path.lineTo(x, y)
                        }
                    } else {
                        started = false
                    }
                }
                if (started) {
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(width = widthDp.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            }

            // 6. SMA20, VWAP, Renko Trails & Lipi Overlays
            if (showSma20) {
                drawOverlaySeries(sma20, Color(0xFFFACC15), 1.8f)
            }
            if (showVwap && vwapSeries.isNotEmpty()) {
                drawOverlaySeries(vwapSeries, Color(0xFFFFB703), 1.9f)
            }
            if (showRenkoTrail) {
                drawOverlaySeries(renkoBullLine, Color(0xFF00E676), 2.0f)
                drawOverlaySeries(renkoBearLine, Color(0xFFFF5252), 2.0f)
            }
            lipiOverlays.filter { it.isOverlay }.forEach { plot ->
                drawOverlaySeries(plot.values, parseHexColorOr(plot.colorHex, Color(0xFF38BDF8)), 1.8f)
            }

            // 6b. Trendikaterr 3-Color 11 EMA (Blue/Green/Red) + TTC Breakout / Trail SL / Target
            if (trendikaterrTtc != null && slice.size >= 2) {
                val tBlue = Color(0xFF2962FF)
                val tGreen = Color(0xFF00E676)
                val tRed = Color(0xFFFF1744)
                val tTrail = Color(0xFFE040FB)
                val emaStrokePx = 2.4.dp.toPx()
                for (i in 1 until slice.size) {
                    val gIdx = startIdx + i
                    val p0 = trendikaterrTtc.ema11.getOrNull(gIdx - 1) ?: continue
                    val p1 = trendikaterrTtc.ema11.getOrNull(gIdx) ?: continue
                    if (!p0.isFinite() || !p1.isFinite()) continue
                    val segCol = when (trendikaterrTtc.emaStates.getOrNull(gIdx)) {
                        TrendEmaState.BULLISH_BLUE -> tBlue
                        TrendEmaState.RECOVERY_GREEN -> tGreen
                        TrendEmaState.BEARISH_RED -> tRed
                        null -> Color(0xFF94A3B8)
                    }
                    drawLine(
                        color = segCol,
                        start = Offset(xAt(i - 1), yAt(p0)),
                        end = Offset(xAt(i), yAt(p1)),
                        strokeWidth = emaStrokePx,
                        cap = StrokeCap.Round
                    )
                }
                drawOverlaySeries(trendikaterrTtc.breakoutLevelSeries, Color(0xFFF59E0B).copy(alpha = 0.85f), 1.2f)
                drawOverlaySeries(trendikaterrTtc.activeSlSeries, tTrail, 1.7f)
                drawOverlaySeries(trendikaterrTtc.activeTpSeries, tGreen, 1.4f)

                trendikaterrTtc.markers
                    .filter { it.index in startIdx until (startIdx + slice.size) }
                    .takeLast(10)
                    .forEach { mk ->
                        val localIdx = mk.index - startIdx
                        val mx = xAt(localIdx)
                        val my = yAt(mk.price).coerceIn(padTop + 6f, padTop + priceH - 6f)
                        val mCol = when (mk.kind) {
                            TtcMarkerKind.BUY -> tBlue
                            TtcMarkerKind.SELL -> tRed
                            TtcMarkerKind.EXIT_TP -> tGreen
                            TtcMarkerKind.EXIT_TRAIL -> tTrail
                            TtcMarkerKind.EXIT_SL -> bearColor
                            TtcMarkerKind.EXIT_EOD -> Color(0xFFF59E0B)
                        }
                        drawCircle(mCol, radius = 3.8.dp.toPx(), center = Offset(mx, my))
                    }
            }

            // 6c. ICT Engineered Liquidity (EQH/EQL stop pools, clean trendlines, S&R boxes & Sweeps)
            if (engineeredLiquidity != null) {
                engineeredLiquidity.boxes
                    .filter { it.endIndex >= startIdx && it.startIndex < startIdx + slice.size }
                    .forEach { box ->
                        val sLocal = (box.startIndex - startIdx).coerceIn(0, slice.lastIndex)
                        val eLocal = (box.endIndex - startIdx).coerceIn(sLocal, slice.lastIndex)
                        val left = xAt(sLocal) - barW * 0.5f
                        val right = xAt(eLocal) + barW * 0.5f
                        val topY = yAt(box.high).coerceIn(padTop, padTop + priceH)
                        val botY = yAt(box.low).coerceIn(topY + 2f, padTop + priceH)
                        drawRect(Color(0xFF38BDF8).copy(alpha = 0.12f), Offset(left, topY), Size((right - left).coerceAtLeast(4f), botY - topY))
                        drawRect(Color(0xFF38BDF8).copy(alpha = 0.7f), Offset(left, topY), Size((right - left).coerceAtLeast(4f), botY - topY), style = Stroke(1.dp.toPx()))
                    }
                engineeredLiquidity.trendlines
                    .filter { it.endIndex >= startIdx && it.startIndex < startIdx + slice.size }
                    .forEach { tl ->
                        val sGlobal = tl.startIndex.coerceIn(startIdx, startIdx + slice.lastIndex)
                        val eGlobal = tl.endIndex.coerceIn(sGlobal, startIdx + slice.lastIndex)
                        val col = if (tl.isBuySide) bearColor else bullColor
                        drawLine(
                            color = col,
                            start = Offset(xAt(sGlobal - startIdx), yAt(tl.priceAt(sGlobal)).coerceIn(padTop, padTop + priceH)),
                            end = Offset(xAt(eGlobal - startIdx), yAt(tl.priceAt(eGlobal)).coerceIn(padTop, padTop + priceH)),
                            strokeWidth = 1.6.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                        )
                    }
                engineeredLiquidity.clusters.forEach { cl ->
                    val y = yAt(cl.price)
                    if (y !in padTop..(padTop + priceH)) return@forEach
                    val col = when {
                        cl.status == EngineeredPoolStatus.SWEPT -> Color(0xFFF59E0B)
                        cl.isBuySide -> bearColor
                        else -> bullColor
                    }
                    val sLocal = (cl.startIndex - startIdx).coerceIn(0, slice.lastIndex)
                    drawLine(
                        color = col.copy(alpha = 0.85f),
                        start = Offset(xAt(sLocal), y),
                        end = Offset(padLeft + plotW, y),
                        strokeWidth = 1.3.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                    )
                }
                engineeredLiquidity.sweeps
                    .filter { it.index in startIdx until (startIdx + slice.size) }
                    .forEach { sw ->
                        val sx = xAt(sw.index - startIdx)
                        val sy = yAt(sw.sweepExtreme).coerceIn(padTop + 4f, padTop + priceH - 4f)
                        val col = if (sw.direction == SignalDirection.LONG) bullColor else bearColor
                        drawCircle(col.copy(alpha = 0.30f), radius = 7.dp.toPx(), center = Offset(sx, sy))
                        drawCircle(col, radius = 3.5.dp.toPx(), center = Offset(sx, sy))
                    }
            }

            // 6d. Pradip-Universal Auto-Adaptive Liquidity Delta + HTF Overlay v6
            if (liquidityProfiler != null && slice.isNotEmpty()) {
                val bslRed = Color(0xFFFF3B5C)
                val sslGreen = Color(0xFF00C896)
                val htfBslOrange = Color(0xFFFF9100)
                val htfSslBlue = Color(0xFF00B0FF)
                val vwapAmber = Color(0xFFFFB703)
                val entryBlue = Color(0xFF2962FF)
                val tp3Bright = Color(0xFF00E676)
                val htfShortBright = Color(0xFFFF1744)
                val sweptGray = Color(0xFF94A3B8)

                // Session VWAP (hidden in Swing mode via null series)
                if (liquidityProfiler.vwapSeries.any { it != null && it.isFinite() }) {
                    drawOverlaySeries(liquidityProfiler.vwapSeries, vwapAmber.copy(alpha = 0.85f), 2.0f)
                }

                // HTF (Orange/Blue dashed) + LTF (Red/Green solid) Liquidity Zone Boxes
                liquidityProfiler.allZones
                    .filter { it.endIndex >= startIdx && it.startIndex < startIdx + slice.size }
                    .forEach { zone ->
                        val sLocal = (zone.startIndex - startIdx).coerceIn(0, slice.lastIndex)
                        val eLocal = (zone.endIndex - startIdx).coerceIn(sLocal, slice.lastIndex)
                        val left = xAt(sLocal) - barW * 0.45f
                        val right = xAt(eLocal) + barW * 0.45f
                        val topY = yAt(zone.top).coerceIn(padTop, padTop + priceH)
                        val botY = yAt(zone.bottom).coerceIn(topY + 3f, padTop + priceH)
                        val boxW = (right - left).coerceAtLeast(6f)
                        val boxH = (botY - topY).coerceAtLeast(3f)
                        val baseCol = when {
                            zone.isSwept -> sweptGray
                            zone.isHtf && zone.isBsl -> htfBslOrange
                            zone.isHtf -> htfSslBlue
                            zone.isBsl -> bslRed
                            else -> sslGreen
                        }
                        val fillAlpha = when {
                            zone.isSwept -> 0.09f
                            zone.isHtf -> 0.14f
                            else -> 0.17f
                        }
                        val borderAlpha = when {
                            zone.isSwept -> 0.35f
                            zone.isHtf -> 0.80f
                            else -> 0.65f
                        }
                        drawRect(
                            color = baseCol.copy(alpha = fillAlpha),
                            topLeft = Offset(left, topY),
                            size = Size(boxW, boxH)
                        )
                        drawRect(
                            color = baseCol.copy(alpha = borderAlpha),
                            topLeft = Offset(left, topY),
                            size = Size(boxW, boxH),
                            style = Stroke(
                                width = if (zone.isHtf) 1.3.dp.toPx() else 1.dp.toPx(),
                                pathEffect = if (zone.isHtf) PathEffect.dashPathEffect(floatArrayOf(8f, 5f)) else null
                            )
                        )
                        if (boxH >= 10.dp.toPx() && boxW >= 34.dp.toPx()) {
                            drawIntoCanvas { canvas ->
                                val textCol = when {
                                    zone.isSwept -> sweptGray.toArgb()
                                    zone.isHtf && zone.isBsl -> Color(0xFFFFAB40).toArgb()
                                    zone.isHtf -> Color(0xFF40C4FF).toArgb()
                                    else -> android.graphics.Color.WHITE
                                }
                                val paint = Paint().apply {
                                    isAntiAlias = true
                                    color = textCol
                                    textSize = if (zone.isHtf) 9.dp.toPx() else 8.5.dp.toPx()
                                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                                    textAlign = Paint.Align.RIGHT
                                }
                                canvas.nativeCanvas.drawText(
                                    zone.labelText,
                                    left + boxW - 3.dp.toPx(),
                                    topY + boxH * 0.5f + paint.textSize * 0.35f,
                                    paint
                                )
                            }
                        }
                    }

                // Entry, SL / BE SL (LOCKED), TP1, TP2, TP3 levels
                if (liquidityProfiler.config.showLevels) {
                    liquidityProfiler.activeTradeLevels?.let { lvl ->
                        val sLocal = (lvl.startIndex - startIdx).coerceIn(0, slice.lastIndex)
                        val startX = xAt(sLocal)
                        val endX = padLeft + plotW
                        val slCol = if (lvl.isBeLocked) vwapAmber else bslRed
                        val slLabel = if (lvl.isBeLocked) "BE SL" else "SL"
                        val levelSpecs = listOf(
                            Triple(lvl.entry, entryBlue, "ENTRY" to null),
                            Triple(lvl.currentSl, slCol, slLabel to floatArrayOf(8f, 5f)),
                            Triple(lvl.tp1, sslGreen, "TP1" to floatArrayOf(3f, 4f)),
                            Triple(lvl.tp2, sslGreen, "TP2" to floatArrayOf(8f, 5f)),
                            Triple(lvl.tp3, tp3Bright, "TP3" to null)
                        )
                        levelSpecs.forEach { (price, col, labelDash) ->
                            if (!price.isFinite()) return@forEach
                            val y = yAt(price)
                            if (y !in padTop..(padTop + priceH)) return@forEach
                            val dash = labelDash.second
                            drawLine(
                                color = col,
                                start = Offset(startX, y),
                                end = Offset(endX, y),
                                strokeWidth = if (dash == null) 1.7.dp.toPx() else 1.3.dp.toPx(),
                                pathEffect = dash?.let { PathEffect.dashPathEffect(it) }
                            )
                            drawIntoCanvas { canvas ->
                                val paint = Paint().apply {
                                    isAntiAlias = true
                                    color = col.toArgb()
                                    textSize = 8.5.dp.toPx()
                                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                                    textAlign = Paint.Align.RIGHT
                                }
                                canvas.nativeCanvas.drawText(
                                    labelDash.first,
                                    endX - 4.dp.toPx(),
                                    y - 3.dp.toPx(),
                                    paint
                                )
                            }
                        }
                    }
                }

                // Sweep reversal signal markers (brighter ring when HTF-confluent)
                liquidityProfiler.signals
                    .filter { it.index in startIdx until (startIdx + slice.size) }
                    .takeLast(12)
                    .forEach { sig ->
                        val sx = xAt(sig.index - startIdx)
                        val sy = yAt(sig.markerPrice).coerceIn(padTop + 8f, padTop + priceH - 8f)
                        val isLong = sig.direction == SignalDirection.LONG
                        val col = when {
                            isLong && sig.isHtfConfluent -> tp3Bright
                            isLong -> sslGreen
                            sig.isHtfConfluent -> htfShortBright
                            else -> bslRed
                        }
                        drawCircle(
                            col.copy(alpha = if (sig.isHtfConfluent) 0.36f else 0.26f),
                            radius = if (sig.isHtfConfluent) 8.dp.toPx() else 6.5.dp.toPx(),
                            center = Offset(sx, sy)
                        )
                        drawCircle(col, radius = 3.5.dp.toPx(), center = Offset(sx, sy))
                    }
            }

            // 6e. OTE Fibonacci 5m Golden Zone (0.618 - 0.790) + 0.705 + SL + Targets
            if (oteEvaluation != null) {
                val oteTop = max(oteEvaluation.level618, oteEvaluation.level790)
                val oteBot = min(oteEvaluation.level618, oteEvaluation.level790)
                val sLocal = (oteEvaluation.originBarIndex - startIdx).coerceIn(0, slice.lastIndex)
                val startX = xAt(sLocal)
                val topY = yAt(oteTop).coerceIn(padTop, padTop + priceH)
                val botY = yAt(oteBot).coerceIn(topY + 2f, padTop + priceH)
                drawRect(
                    color = Color(0xFFF59E0B).copy(alpha = 0.16f),
                    topLeft = Offset(startX, topY),
                    size = Size((padLeft + plotW - startX).coerceAtLeast(10f), (botY - topY).coerceAtLeast(2f))
                )
                val oteLines = listOf(
                    Triple(oteEvaluation.level618, Color(0xFFF59E0B), "0.618"),
                    Triple(oteEvaluation.level705, Color(0xFFFFD54F), "0.705 OTE"),
                    Triple(oteEvaluation.level790, Color(0xFFF59E0B), "0.790"),
                    Triple(oteEvaluation.stopLoss, bearColor, "1.00 SL"),
                    Triple(oteEvaluation.entryPrice, Color(0xFF2962FF), "OTE ENT"),
                    Triple(oteEvaluation.target1, bullColor, "OTE T1"),
                    Triple(oteEvaluation.target2, bullColor, "OTE T2")
                )
                oteLines.forEach { (price, col, label) ->
                    if (!price.isFinite()) return@forEach
                    val yy = yAt(price)
                    if (yy !in padTop..(padTop + priceH)) return@forEach
                    drawLine(
                        color = col.copy(alpha = 0.9f),
                        start = Offset(startX, yy),
                        end = Offset(padLeft + plotW, yy),
                        strokeWidth = 1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                    )
                    drawIntoCanvas { canvas ->
                        val p = Paint().apply {
                            isAntiAlias = true
                            color = col.toArgb()
                            textSize = 8.5.dp.toPx()
                            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                            textAlign = Paint.Align.RIGHT
                        }
                        canvas.nativeCanvas.drawText(label, padLeft + plotW - 4.dp.toPx(), yy - 3.dp.toPx(), p)
                    }
                }
            }

            // 6f. Automated 2.6 Range Calculator (Anchor High/Low & ±1x, ±2x, ±2.6x tiers)
            if (range26Result != null) {
                val r26 = range26Result
                val sLocal = (r26.anchorIndex - startIdx).coerceIn(0, slice.lastIndex)
                val startX = xAt(sLocal)
                val topY = yAt(r26.anchorHigh).coerceIn(padTop, padTop + priceH)
                val botY = yAt(r26.anchorLow).coerceIn(topY + 2f, padTop + priceH)
                val accent26 = Color(0xFF38BDF8)
                drawRect(
                    color = accent26.copy(alpha = 0.11f),
                    topLeft = Offset(startX, topY),
                    size = Size((padLeft + plotW - startX).coerceAtLeast(10f), (botY - topY).coerceAtLeast(2f))
                )
                val levels26 = listOf(
                    Triple(r26.bullLevel26, bullColor, "2.6x +100%"),
                    Triple(r26.bullLevel2, bullColor.copy(alpha = 0.85f), "+2/2.6"),
                    Triple(r26.bullLevel1, Color(0xFF22D3EE), "+1/2.6"),
                    Triple(r26.anchorHigh, accent26, "R2.6 HI"),
                    Triple(r26.anchorLow, accent26, "R2.6 LO"),
                    Triple(r26.bearLevel1, Color(0xFFFB923C), "-1/2.6"),
                    Triple(r26.bearLevel2, bearColor.copy(alpha = 0.85f), "-2/2.6"),
                    Triple(r26.bearLevel26, bearColor, "-2.6x -100%")
                )
                levels26.forEach { (price, col, label) ->
                    if (!price.isFinite()) return@forEach
                    val yy = yAt(price)
                    if (yy !in padTop..(padTop + priceH)) return@forEach
                    drawLine(
                        color = col.copy(alpha = 0.85f),
                        start = Offset(startX, yy),
                        end = Offset(padLeft + plotW, yy),
                        strokeWidth = 1.1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))
                    )
                    drawIntoCanvas { canvas ->
                        val p = Paint().apply {
                            isAntiAlias = true
                            color = col.toArgb()
                            textSize = 8.dp.toPx()
                            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                            textAlign = Paint.Align.RIGHT
                        }
                        canvas.nativeCanvas.drawText(label, padLeft + plotW - 4.dp.toPx(), yy - 3.dp.toPx(), p)
                    }
                }
            }

            // 7. Trendlines & Compiled Drawing Horizontal Levels
            compiledDrawings.horizontalLevels.forEach { lvl ->
                val y = yAt(lvl.price.toDouble())
                if (y in (padTop - 4f)..(padTop + priceH + 4f)) {
                    val c = parseHexColorOr(lvl.colorHex, Color(0xFFF59E0B))
                    drawLine(
                        color = c,
                        start = Offset(padLeft, y),
                        end = Offset(padLeft + plotW, y),
                        strokeWidth = 1.3.dp.toPx(),
                        pathEffect = if (lvl.dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null
                    )
                }
            }
            compiledDrawings.trendSegments.forEach { seg ->
                fun closestIdx(sec: Long): Int {
                    var best = 0
                    var bestDiff = Long.MAX_VALUE
                    for (i in slice.indices) {
                        val d = abs(slice[i].timestamp.epochSecond - sec)
                        if (d < bestDiff) {
                            bestDiff = d
                            best = i
                        }
                    }
                    return best
                }
                val i1 = closestIdx(seg.timeStartSec)
                val i2 = closestIdx(seg.timeEndSec)
                val x1 = xAt(i1)
                val y1 = yAt(seg.priceStart.toDouble())
                var x2 = xAt(i2)
                var y2 = yAt(seg.priceEnd.toDouble())
                if (seg.extendRight && x2 > x1) {
                    val slope = (y2 - y1) / (x2 - x1)
                    x2 = padLeft + plotW
                    y2 = y1 + slope * (x2 - x1)
                }
                drawLine(
                    color = parseHexColorOr(seg.colorHex, Color(0xFF38BDF8)),
                    start = Offset(x1, y1),
                    end = Offset(x2, y2),
                    strokeWidth = 1.7.dp.toPx()
                )
            }

            // 8. Price Lines (from LightweightChartWebView) & Trade Lines (from GoCharting)
            fun drawLabeledPriceLine(price: Double, label: String, color: Color, dashed: Boolean, strokeDp: Float) {
                if (!price.isFinite()) return
                val y = yAt(price)
                if (y < padTop - 4f || y > padTop + priceH + 4f) return
                drawLine(
                    color = color,
                    start = Offset(padLeft, y),
                    end = Offset(padLeft + plotW, y),
                    strokeWidth = strokeDp.dp.toPx(),
                    pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 7f)) else null
                )
                val tagText = label.ifBlank { formatAxisPrice(price) }
                val tw = pillPaint.measureText(tagText) + 10.dp.toPx()
                val pillH = 14.dp.toPx()
                drawRoundRect(
                    color = color,
                    topLeft = Offset(padLeft + 4.dp.toPx(), (y - pillH - 2f).coerceAtLeast(padTop)),
                    size = Size(min(plotW - 8f, tw), pillH),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
                drawIntoCanvas { canvas ->
                    pillPaint.textAlign = Paint.Align.LEFT
                    canvas.nativeCanvas.drawText(
                        tagText,
                        padLeft + 9.dp.toPx(),
                        (y - 5f).coerceAtLeast(padTop + 10.dp.toPx()),
                        pillPaint
                    )
                }
                // Right axis badge
                drawRoundRect(
                    color = color,
                    topLeft = Offset(padLeft + plotW + 2.dp.toPx(), y - 8.dp.toPx()),
                    size = Size(padRight - 4.dp.toPx(), 16.dp.toPx()),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                )
                drawIntoCanvas { canvas ->
                    pillPaint.textAlign = Paint.Align.LEFT
                    canvas.nativeCanvas.drawText(
                        formatAxisPrice(price),
                        padLeft + plotW + 5.dp.toPx(),
                        y + 3.dp.toPx(),
                        pillPaint
                    )
                }
            }

            val dragState = activeDragReadout
            priceAlertLines.forEach { al ->
                val dragOverride = if (dragState?.kind == DraggableLineKind.ALERT && dragState.lineId == al.id) {
                    dragState.newPrice
                } else null
                val effectivePrice = dragOverride ?: al.price
                val isDraggingThis = dragOverride != null
                val baseCol = parseHexColorOr(al.colorHex, Color(0xFFF59E0B))
                val crossPulse = alertCrossPulseState.value
                val ay = yAt(effectivePrice)
                if (al.isRecentlyCrossed && ay in (padTop - 4f)..(padTop + priceH + 4f)) {
                    drawRect(
                        color = baseCol.copy(alpha = 0.14f * crossPulse),
                        topLeft = Offset(padLeft, (ay - 6.dp.toPx()).coerceAtLeast(padTop)),
                        size = Size(plotW, 12.dp.toPx())
                    )
                }
                drawLabeledPriceLine(
                    price = effectivePrice,
                    label = if (isDraggingThis) "↕ ${al.label}" else al.label,
                    color = if (al.isRecentlyCrossed) baseCol.copy(alpha = crossPulse) else baseCol,
                    dashed = !al.isRecentlyCrossed && !isDraggingThis,
                    strokeDp = if (al.isRecentlyCrossed || isDraggingThis) 2.2f else 1.5f
                )
            }
            priceLines.forEach { pl ->
                drawLabeledPriceLine(
                    price = pl.price,
                    label = pl.title,
                    color = parseHexColorOr(pl.colorHex, Color(0xFFF59E0B)),
                    dashed = true,
                    strokeDp = 1.3f
                )
            }
            tradeLines.forEach { tl ->
                val dragOverride = when {
                    dragState?.kind == DraggableLineKind.POS_SL && tl.label == "POS SL" -> dragState.newPrice
                    dragState?.kind == DraggableLineKind.POS_TARGET && tl.label == "POS TGT" -> dragState.newPrice
                    dragState?.kind == DraggableLineKind.DRAFT_SL && tl.label == "DRAFT SL" -> dragState.newPrice
                    dragState?.kind == DraggableLineKind.DRAFT_TARGET && tl.label == "DRAFT TGT" -> dragState.newPrice
                    else -> null
                }
                val effectivePrice = dragOverride ?: tl.price
                val isDraggingThis = dragOverride != null
                drawLabeledPriceLine(
                    price = effectivePrice,
                    label = if (isDraggingThis) "↕ ${tl.label}" else tl.label,
                    color = parseHexColorOr(tl.colorHex, Color(0xFF38BDF8)),
                    dashed = tl.dashed && !isDraggingThis,
                    strokeDp = (tl.lineWidth.toFloat() + if (isDraggingThis) 0.9f else 0f).coerceIn(1.2f, 3.0f)
                )
            }
            if (dragState != null) {
                val summary = buildString {
                    append("${dragState.label} @ ${dragState.formattedPrice}")
                    dragState.pnlText?.let { append(" • $it") }
                    dragState.rrText?.let { append(" • $it") }
                }
                val hudCol = parseHexColorOr(dragState.colorHex, Color(0xFF38BDF8))
                val sw = min(plotW - 8f, hudPaint.measureText(summary) + 16.dp.toPx())
                val sx = padLeft + ((plotW - sw) * 0.5f).coerceAtLeast(2f)
                val sy = padTop + 6.dp.toPx()
                drawRoundRect(
                    color = hudBgColor,
                    topLeft = Offset(sx, sy),
                    size = Size(sw, 22.dp.toPx()),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
                drawRoundRect(
                    color = hudCol,
                    topLeft = Offset(sx, sy),
                    size = Size(sw, 22.dp.toPx()),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                    style = Stroke(1.4.dp.toPx())
                )
                drawIntoCanvas { canvas ->
                    hudPaint.textAlign = Paint.Align.LEFT
                    canvas.nativeCanvas.drawText(summary, sx + 8.dp.toPx(), sy + 15.dp.toPx(), hudPaint)
                }
            }
            if (camarillaLevels != null) {
                camarillaLevels.namedLevels().forEach { (name, level) ->
                    val col = when (name) {
                        "H4", "H3" -> bearColor
                        "H2", "H1" -> Color(0xFFF59E0B)
                        "PP" -> Color(0xFF94A3B8)
                        "L1", "L2" -> Color(0xFF38BDF8)
                        else -> bullColor
                    }
                    drawLabeledPriceLine(
                        price = level,
                        label = "Cam $name",
                        color = col.copy(alpha = if (name == "H4" || name == "H3" || name == "L3" || name == "L4" || name == "PP") 0.9f else 0.55f),
                        dashed = name != "PP",
                        strokeDp = if (name == "PP") 1.4f else 1.0f
                    )
                }
            }
            if (fibonacciLevels != null) {
                fibonacciLevels.retracements.forEach { ret ->
                    val isGolden = ret.ratio == 0.382 || ret.ratio == 0.5 || ret.ratio == 0.618
                    drawLabeledPriceLine(
                        price = ret.price,
                        label = ret.label,
                        color = (if (isGolden) Color(0xFFF59E0B) else Color(0xFFA855F7)).copy(alpha = if (isGolden) 0.78f else 0.5f),
                        dashed = true,
                        strokeDp = 1.0f
                    )
                }
                fibonacciLevels.pivotNamedLevels().forEach { (name, level) ->
                    val col = when {
                        name.contains("R") -> bearColor
                        name.contains("S") -> bullColor
                        else -> Color(0xFF2962FF)
                    }
                    drawLabeledPriceLine(
                        price = level,
                        label = name,
                        color = col.copy(alpha = 0.8f),
                        dashed = name != "Fib P",
                        strokeDp = if (name == "Fib P") 1.4f else 1.0f
                    )
                }
            }

            // 9. Live LTP dashed line + pulsing live beacon + right-axis price pill
            val lastBar = slice.last()
            val lastCloseVal = if (hasAnimatedTip) tipClose else lastBar.close
            val ltpColor = if (lastCloseVal >= lastBar.open) bullColor else bearColor
            val ltpY = yAt(lastCloseVal).coerceIn(padTop, padTop + priceH)
            drawLine(
                color = ltpColor.copy(alpha = (0.72f + 0.28f * tickFlash).coerceAtMost(1f)),
                start = Offset(padLeft, ltpY),
                end = Offset(padLeft + plotW, ltpY),
                strokeWidth = (1f + 0.8f * tickFlash).dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
            )
            if (enableLivePulse && endIdx == displayCandles.size) {
                val beaconPhase = motionState.ambientPulseState.value
                val tipX = xAt(slice.lastIndex).coerceIn(padLeft + 3f, padLeft + plotW - 3f)
                val pulseRadius = (4.dp.toPx() + beaconPhase * 5.dp.toPx() + tickFlash * 4.dp.toPx())
                val pulseAlpha = ((1f - beaconPhase) * 0.28f + tickFlash * 0.36f).coerceIn(0f, 0.72f)
                drawCircle(color = ltpColor.copy(alpha = pulseAlpha), radius = pulseRadius, center = Offset(tipX, ltpY))
                drawCircle(color = ltpColor, radius = 3.dp.toPx() + tickFlash * 1.2f, center = Offset(tipX, ltpY))
            }
            drawRoundRect(
                color = ltpColor,
                topLeft = Offset(padLeft + plotW + 2.dp.toPx(), ltpY - 8.dp.toPx()),
                size = Size(padRight - 4.dp.toPx(), 16.dp.toPx()),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            )
            drawIntoCanvas { canvas ->
                pillPaint.textAlign = Paint.Align.LEFT
                canvas.nativeCanvas.drawText(
                    formatAxisPrice(lastCloseVal),
                    padLeft + plotW + 5.dp.toPx(),
                    ltpY + 3.dp.toPx(),
                    pillPaint
                )
            }

            // 10. Crosshair & Focus Candle HUD
            var focusIdx = slice.lastIndex
            crosshairPos?.let { pos ->
                if (pos.x in padLeft..(padLeft + plotW) && pos.y in padTop..(padTop + priceH)) {
                    focusIdx = ((pos.x - padLeft) / stepX).toInt().coerceIn(0, slice.lastIndex)
                    val cx = xAt(focusIdx)
                    val cy = pos.y.coerceIn(padTop, padTop + priceH)
                    drawLine(
                        color = crosshairColor,
                        start = Offset(cx, padTop),
                        end = Offset(cx, padTop + plotH),
                        strokeWidth = 1f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                    )
                    drawLine(
                        color = crosshairColor,
                        start = Offset(padLeft, cy),
                        end = Offset(padLeft + plotW, cy),
                        strokeWidth = 1f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))
                    )
                }
            }

            if (showHud) {
                val fc = slice[focusIdx]
                val hudText = buildString {
                    if (symbol.isNotBlank()) append("$symbol ")
                    if (timeframeLabel.isNotBlank()) append("$timeframeLabel  ")
                    append("O:${formatAxisPrice(fc.open)} H:${formatAxisPrice(fc.high)} L:${formatAxisPrice(fc.low)} C:${formatAxisPrice(fc.close)}")
                }
                val hudW = min(plotW - 4f, hudPaint.measureText(hudText) + 14.dp.toPx())
                drawRoundRect(
                    color = hudBgColor,
                    topLeft = Offset(padLeft, 4.dp.toPx()),
                    size = Size(hudW, 20.dp.toPx()),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
                drawIntoCanvas { canvas ->
                    hudPaint.textAlign = Paint.Align.LEFT
                    canvas.nativeCanvas.drawText(hudText, padLeft + 6.dp.toPx(), 17.dp.toPx(), hudPaint)
                }
            }

            if (watermarkLabel.isNotBlank()) {
                drawIntoCanvas { canvas ->
                    axisPaint.textAlign = Paint.Align.LEFT
                    axisPaint.color = axisTextArgb
                    canvas.nativeCanvas.drawText(watermarkLabel, padLeft + 6.dp.toPx(), padTop + plotH - 4.dp.toPx(), axisPaint)
                }
            }
        }
    }
}
