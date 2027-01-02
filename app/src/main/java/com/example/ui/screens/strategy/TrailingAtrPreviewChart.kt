package com.example.ui.screens.strategy

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.signal.Candle
import com.example.domain.strategy.TrailingAtrCalculator
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive real-time Compose Canvas preview visualizing recent live candlesticks alongside
 * Trailing ATR step multiplier thresholds (Initial SL, Dynamic Trailing SL, Entry, Live LTP,
 * ±1× ATR volatility band, LTP Trigger curve, Trailing Target expansion, and Pullback Lock).
 * Drag or tap anywhere across `Now -> Step #N` to inspect exact threshold values.
 */
@Composable
internal fun TrailingAtrPreviewChart(
    plan: TrailingAtrCalculator.Plan,
    currency: String,
    recentCandles: List<Candle> = emptyList(),
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val surfaceBg = MaterialTheme.colorScheme.surfaceContainerLow
    val textMeasurer = rememberTextMeasurer()

    var selectedStepIndex by remember(plan.symbol, plan.stepLadder.size) { mutableStateOf<Int?>(null) }

    val mult = plan.customStepMultiplierApplied
    val spacingLabel = when {
        abs(mult - 1.0) < 0.005 -> "1.00× Linear"
        mult > 1.0 -> "${String.format(Locale.US, "%.2f", mult)}× Expanding"
        else -> "${String.format(Locale.US, "%.2f", mult)}× Tightening"
    }

    val labelStyle = TextStyle(
        fontSize = 9.sp,
        fontWeight = FontWeight.Medium,
        color = onSurfaceVariant
    )
    val axisLabelStyle = labelStyle.copy(fontWeight = FontWeight.SemiBold)

    val bars = remember(recentCandles) { recentCandles.takeLast(14) }
    val hasBars = bars.isNotEmpty()

    val chartData = remember(plan, currency, bars) {
        val allPrices = buildList {
            add(plan.entryPrice.toDouble())
            add(plan.currentLtp.toDouble())
            add(plan.initialStopLoss.toDouble())
            add(plan.dynamicTrailingStopLoss.toDouble())
            add(plan.optimalTargetPrice.toDouble())
            add(plan.targetPullbackExitTrigger.toDouble())
            add(plan.currentLtp.toDouble() + plan.atr.toDouble())
            add(plan.currentLtp.toDouble() - plan.atr.toDouble())
            bars.forEach { b ->
                add(b.high)
                add(b.low)
            }
            plan.stepLadder.forEach { step ->
                add(step.triggerPrice.toDouble())
                add(step.newStopLoss.toDouble())
                add(step.newTrailingTarget.toDouble())
                add(step.targetPullbackTrigger.toDouble())
            }
        }
        val rawMin = allPrices.minOrNull() ?: 0.0
        val rawMax = allPrices.maxOrNull() ?: 1.0
        val rawRange = (rawMax - rawMin).coerceAtLeast(plan.atr.toDouble().coerceAtLeast(1.0))
        val pad = rawRange * 0.12
        val minP = rawMin - pad
        val maxP = rawMax + pad
        val midP = (minP + maxP) * 0.5

        TrailingPreviewData(
            minPrice = minP,
            maxPrice = maxP,
            priceSpan = (maxP - minP).coerceAtLeast(0.01),
            entry = plan.entryPrice.toDouble(),
            ltp = plan.currentLtp.toDouble(),
            atr = plan.atr.toDouble(),
            initialSl = plan.initialStopLoss.toDouble(),
            dynamicSl = plan.dynamicTrailingStopLoss.toDouble(),
            optimalTarget = plan.optimalTargetPrice.toDouble(),
            topLabel = "$currency${formatCompactPrice(maxP)}",
            midLabel = "$currency${formatCompactPrice(midP)}",
            bottomLabel = "$currency${formatCompactPrice(minP)}",
            stepLabels = listOf("Now") + plan.stepLadder.map { "S${it.stepNumber}" }
        )
    }

    val cachedLayouts = remember(chartData, labelStyle, axisLabelStyle, textMeasurer) {
        CachedPreviewLayouts(
            top = textMeasurer.measure(chartData.topLabel, axisLabelStyle),
            mid = textMeasurer.measure(chartData.midLabel, axisLabelStyle),
            bottom = textMeasurer.measure(chartData.bottomLabel, axisLabelStyle),
            steps = chartData.stepLabels.map { textMeasurer.measure(it, labelStyle) },
            slTag = textMeasurer.measure("SL", labelStyle.copy(color = colors.bearish, fontWeight = FontWeight.Bold)),
            tgtTag = textMeasurer.measure("TGT", labelStyle.copy(color = colors.bullish, fontWeight = FontWeight.Bold)),
            entryTag = textMeasurer.measure("ENT", labelStyle.copy(color = onSurfaceVariant, fontWeight = FontWeight.Bold))
        )
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = surfaceBg,
        border = BorderStroke(1.dp, colors.border.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("trailing_atr_preview_chart")
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Live Step Threshold Preview",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (hasBars) "Recent ${bars.size} bars + drag/tap to inspect steps" else "Drag or tap any step to inspect thresholds",
                        style = MaterialTheme.typography.labelSmall,
                        color = onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = primaryColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = spacingLabel,
                        style = MonoPriceSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Bold,
                        color = primaryColor,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            // Interactive scrub readout strip
            val scrubbedIdx = selectedStepIndex
            if (scrubbedIdx != null) {
                Spacer(Modifier.height(6.dp))
                ScrubTooltipCard(
                    plan = plan,
                    currency = currency,
                    stepIndex = scrubbedIdx
                )
            }

            Spacer(Modifier.height(6.dp))

            val stepCount = plan.stepLadder.size
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(184.dp)
                    .testTag("trailing_atr_preview_canvas")
                    .pointerInput(stepCount, hasBars) {
                        val rightAxisW = 58.dp.toPx()
                        val leftPad = 24.dp.toPx()
                        val candleZoneFrac = if (hasBars) 0.28f else 0f
                        val totalPlotW = (size.width - leftPad - rightAxisW).coerceAtLeast(40f)
                        val startProjX = leftPad + totalPlotW * candleZoneFrac
                        val projW = (totalPlotW * (1f - candleZoneFrac)).coerceAtLeast(30f)

                        fun pickIndex(px: Float): Int {
                            val norm = ((px - startProjX) / projW).coerceIn(0f, 1f)
                            return (norm * stepCount.coerceAtLeast(1)).roundToInt().coerceIn(0, stepCount)
                        }

                        detectTapGestures { offset ->
                            val picked = pickIndex(offset.x)
                            selectedStepIndex = if (selectedStepIndex == picked) null else picked
                        }
                    }
                    .pointerInput(stepCount, hasBars) {
                        val rightAxisW = 58.dp.toPx()
                        val leftPad = 24.dp.toPx()
                        val candleZoneFrac = if (hasBars) 0.28f else 0f
                        val totalPlotW = (size.width - leftPad - rightAxisW).coerceAtLeast(40f)
                        val startProjX = leftPad + totalPlotW * candleZoneFrac
                        val projW = (totalPlotW * (1f - candleZoneFrac)).coerceAtLeast(30f)

                        fun pickIndex(px: Float): Int {
                            val norm = ((px - startProjX) / projW).coerceIn(0f, 1f)
                            return (norm * stepCount.coerceAtLeast(1)).roundToInt().coerceIn(0, stepCount)
                        }

                        detectHorizontalDragGestures(
                            onDragStart = { offset -> selectedStepIndex = pickIndex(offset.x) },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                selectedStepIndex = pickIndex(change.position.x)
                            }
                        )
                    }
            ) {
                val rightAxisW = 58.dp.toPx()
                val leftPad = 24.dp.toPx()
                val topPad = 10.dp.toPx()
                val bottomPad = 20.dp.toPx()
                val totalPlotW = (size.width - leftPad - rightAxisW).coerceAtLeast(40f)
                val plotH = (size.height - topPad - bottomPad).coerceAtLeast(40f)

                val candleZoneW = if (hasBars) totalPlotW * 0.28f else 0f
                val projStartX = leftPad + candleZoneW
                val projW = (totalPlotW - candleZoneW).coerceAtLeast(30f)
                val colCount = stepCount.coerceAtLeast(1)

                fun xFor(index: Int): Float = projStartX + (index.toFloat() / colCount.toFloat()) * projW
                fun yFor(price: Double): Float {
                    val norm = ((price - chartData.minPrice) / chartData.priceSpan).toFloat().coerceIn(0f, 1f)
                    return topPad + (1f - norm) * plotH
                }

                val dashGrid = PathEffect.dashPathEffect(floatArrayOf(5f, 5f), 0f)
                val dashTrigger = PathEffect.dashPathEffect(floatArrayOf(7f, 5f), 0f)
                val dashPullback = PathEffect.dashPathEffect(floatArrayOf(3f, 4f), 0f)

                listOf(topPad, topPad + plotH * 0.5f, topPad + plotH).forEach { gy ->
                    drawLine(
                        color = colors.border.copy(alpha = 0.35f),
                        start = Offset(leftPad, gy),
                        end = Offset(leftPad + totalPlotW, gy),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = dashGrid
                    )
                }

                // Draw recent live mini candlesticks inside left context lane
                if (hasBars) {
                    val gap = 2f
                    val stepW = (candleZoneW - 6.dp.toPx()).coerceAtLeast(8f) / bars.size.coerceAtLeast(1)
                    val bodyW = (stepW - gap).coerceAtLeast(2f)
                    bars.forEachIndexed { idx, bar ->
                        val cx = leftPad + 2.dp.toPx() + idx * stepW + bodyW / 2f
                        val isBull = bar.close >= bar.open
                        val col = (if (isBull) colors.bullish else colors.bearish).copy(alpha = 0.55f)
                        drawLine(col, Offset(cx, yFor(bar.high)), Offset(cx, yFor(bar.low)), strokeWidth = 1.2f)
                        val bodyTop = yFor(max(bar.open, bar.close))
                        val bodyBot = yFor(min(bar.open, bar.close))
                        drawRect(col, Offset(cx - bodyW / 2f, bodyTop), Size(bodyW, (bodyBot - bodyTop).coerceAtLeast(1.5f)))
                    }
                    // Divider separating live history from projected steps
                    drawLine(
                        color = primaryColor.copy(alpha = 0.35f),
                        start = Offset(projStartX, topPad),
                        end = Offset(projStartX, topPad + plotH),
                        strokeWidth = 1.2.dp.toPx(),
                        pathEffect = dashGrid
                    )
                }

                // Vertical step guide lines + scrub highlight
                for (i in 0..stepCount) {
                    val vx = xFor(i)
                    val isScrubbed = selectedStepIndex == i
                    drawLine(
                        color = if (isScrubbed) primaryColor else colors.border.copy(alpha = if (i == 0) 0.45f else 0.22f),
                        start = Offset(vx, topPad),
                        end = Offset(vx, topPad + plotH),
                        strokeWidth = if (isScrubbed) 2.dp.toPx() else 1.dp.toPx()
                    )
                }

                // Shaded ±1× ATR volatility band around live LTP at Now column
                val atrTopY = yFor(chartData.ltp + chartData.atr)
                val atrBotY = yFor(chartData.ltp - chartData.atr)
                drawRoundRect(
                    color = primaryColor.copy(alpha = 0.14f),
                    topLeft = Offset(projStartX - 7.dp.toPx(), minOf(atrTopY, atrBotY)),
                    size = Size(14.dp.toPx(), abs(atrBotY - atrTopY).coerceAtLeast(4f)),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )

                val entryY = yFor(chartData.entry)
                val initSlY = yFor(chartData.initialSl)
                drawRect(
                    color = colors.bearish.copy(alpha = 0.06f),
                    topLeft = Offset(leftPad, minOf(entryY, initSlY)),
                    size = Size(totalPlotW, abs(initSlY - entryY))
                )

                drawLine(
                    color = onSurfaceVariant.copy(alpha = 0.55f),
                    start = Offset(leftPad, entryY),
                    end = Offset(leftPad + totalPlotW, entryY),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dashGrid
                )
                drawText(
                    cachedLayouts.entryTag,
                    topLeft = Offset(2.dp.toPx(), (entryY - cachedLayouts.entryTag.size.height / 2f).coerceIn(0f, size.height - 14f))
                )

                drawLine(
                    color = colors.bearish.copy(alpha = 0.45f),
                    start = Offset(leftPad, initSlY),
                    end = Offset(leftPad + totalPlotW, initSlY),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = dashTrigger
                )

                val triggerPts = buildList {
                    add(Offset(xFor(0), yFor(chartData.ltp)))
                    plan.stepLadder.forEachIndexed { idx, step ->
                        add(Offset(xFor(idx + 1), yFor(step.triggerPrice.toDouble())))
                    }
                }
                val slPts = buildList {
                    add(Offset(xFor(0), yFor(chartData.dynamicSl)))
                    plan.stepLadder.forEachIndexed { idx, step ->
                        add(Offset(xFor(idx + 1), yFor(step.newStopLoss.toDouble())))
                    }
                }
                val targetPts = buildList {
                    add(Offset(xFor(0), yFor(chartData.optimalTarget)))
                    plan.stepLadder.forEachIndexed { idx, step ->
                        add(Offset(xFor(idx + 1), yFor(step.newTrailingTarget.toDouble())))
                    }
                }
                val pullbackPts = buildList {
                    add(Offset(xFor(0), yFor(plan.targetPullbackExitTrigger.toDouble())))
                    plan.stepLadder.forEachIndexed { idx, step ->
                        add(Offset(xFor(idx + 1), yFor(step.targetPullbackTrigger.toDouble())))
                    }
                }

                if (targetPts.size >= 2) {
                    val areaPath = Path().apply {
                        moveTo(targetPts.first().x, entryY)
                        targetPts.forEach { lineTo(it.x, it.y) }
                        lineTo(targetPts.last().x, entryY)
                        close()
                    }
                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(colors.bullish.copy(alpha = 0.16f), colors.bullish.copy(alpha = 0.02f)),
                            startY = targetPts.minOf { it.y },
                            endY = entryY
                        )
                    )
                }

                fun drawPolyline(points: List<Offset>, color: Color, strokeWidth: Float, effect: PathEffect? = null, stepped: Boolean = false) {
                    if (points.size < 2) return
                    val path = Path().apply {
                        moveTo(points.first().x, points.first().y)
                        for (i in 1 until points.size) {
                            val pt = points[i]
                            if (stepped) lineTo(pt.x, points[i - 1].y)
                            lineTo(pt.x, pt.y)
                        }
                    }
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect)
                    )
                }

                drawPolyline(pullbackPts, colors.amber.copy(alpha = 0.85f), 1.4.dp.toPx(), effect = dashPullback, stepped = true)
                drawPolyline(slPts, colors.bearish, 2.0.dp.toPx(), stepped = true)
                drawPolyline(targetPts, colors.bullish, 2.2.dp.toPx(), stepped = true)
                drawPolyline(triggerPts, primaryColor, 1.8.dp.toPx(), effect = dashTrigger, stepped = false)

                drawText(
                    cachedLayouts.slTag,
                    topLeft = Offset(2.dp.toPx(), (slPts.first().y - cachedLayouts.slTag.size.height / 2f).coerceIn(0f, size.height - 14f))
                )
                drawText(
                    cachedLayouts.tgtTag,
                    topLeft = Offset(1.dp.toPx(), (targetPts.first().y - cachedLayouts.tgtTag.size.height / 2f).coerceIn(0f, size.height - 14f))
                )

                drawCircle(color = primaryColor, radius = 4.2.dp.toPx(), center = triggerPts.first())
                drawCircle(color = surfaceBg, radius = 1.8.dp.toPx(), center = triggerPts.first())

                plan.stepLadder.forEachIndexed { idx, step ->
                    val trigCenter = triggerPts[idx + 1]
                    val tgtCenter = targetPts[idx + 1]
                    val slCenter = slPts[idx + 1]
                    val isScrubbed = selectedStepIndex == idx + 1

                    drawCircle(color = primaryColor, radius = if (isScrubbed) 4.4.dp.toPx() else 2.8.dp.toPx(), center = trigCenter)
                    drawCircle(color = colors.bearish, radius = if (isScrubbed) 4.0.dp.toPx() else 2.4.dp.toPx(), center = slCenter)

                    when (step.stepStatus) {
                        TrailingAtrCalculator.TrailingStepStatus.LOCKED -> {
                            drawCircle(color = colors.bullish, radius = if (isScrubbed) 5.5.dp.toPx() else 4.2.dp.toPx(), center = tgtCenter)
                        }
                        TrailingAtrCalculator.TrailingStepStatus.ACTIVE -> {
                            drawCircle(color = colors.bullish.copy(alpha = 0.25f), radius = 7.dp.toPx(), center = tgtCenter)
                            drawCircle(color = colors.bullish, radius = 3.8.dp.toPx(), center = tgtCenter)
                            drawCircle(color = surfaceBg, radius = 1.5.dp.toPx(), center = tgtCenter)
                        }
                        TrailingAtrCalculator.TrailingStepStatus.UPCOMING -> {
                            drawCircle(color = colors.bullish, radius = if (isScrubbed) 4.8.dp.toPx() else 3.2.dp.toPx(), center = tgtCenter)
                            drawCircle(color = surfaceBg, radius = 1.5.dp.toPx(), center = tgtCenter)
                        }
                    }
                }

                val axisX = leftPad + totalPlotW + 5.dp.toPx()
                drawText(cachedLayouts.top, topLeft = Offset(axisX, (topPad - 3f).coerceAtLeast(0f)))
                drawText(cachedLayouts.mid, topLeft = Offset(axisX, topPad + plotH * 0.5f - cachedLayouts.mid.size.height / 2f))
                drawText(cachedLayouts.bottom, topLeft = Offset(axisX, topPad + plotH - cachedLayouts.bottom.size.height + 2f))

                val labelY = topPad + plotH + 5.dp.toPx()
                cachedLayouts.steps.forEachIndexed { idx, layout ->
                    val cx = xFor(idx) - layout.size.width / 2f
                    drawText(
                        layout,
                        topLeft = Offset(cx.coerceIn(projStartX - 8f, projStartX + projW - layout.size.width + 8f), labelY)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LegendDot("SL", colors.bearish)
                LegendDot("Entry", onSurfaceVariant)
                LegendDot("Trigger", primaryColor)
                LegendDot("Target", colors.bullish)
                LegendDot("Pullback", colors.amber)
            }
        }
    }
}

@Composable
private fun ScrubTooltipCard(
    plan: TrailingAtrCalculator.Plan,
    currency: String,
    stepIndex: Int
) {
    val colors = LocalTradingColors.current
    val step = if (stepIndex >= 1) plan.stepLadder.getOrNull(stepIndex - 1) else null

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("trailing_atr_scrub_tooltip")
    ) {
        if (step == null) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Now • LTP $currency${fmtP(plan.currentLtp)}", style = MonoPriceSmall, fontWeight = FontWeight.Bold)
                Text("SL $currency${fmtP(plan.dynamicTrailingStopLoss)}", style = MonoPriceSmall, color = colors.bearish)
                Text("Tgt $currency${fmtP(plan.optimalTargetPrice)}", style = MonoPriceSmall, color = colors.bullish)
            }
        } else {
            Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "Step #${step.stepNumber} (${step.stepStatus.label}) • ${String.format(Locale.US, "%.2f", step.rewardMultipleR)}R",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text("Trig $currency${fmtP(step.triggerPrice)}", style = MonoPriceSmall)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("SL $currency${fmtP(step.newStopLoss)}", style = MonoPriceSmall, color = colors.bearish)
                    Text("Tgt $currency${fmtP(step.newTrailingTarget)}", style = MonoPriceSmall, color = colors.bullish)
                    Text("Lock $currency${fmtP(step.targetPullbackTrigger)}", style = MonoPriceSmall, color = colors.amber)
                }
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(color, CircleShape)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private data class TrailingPreviewData(
    val minPrice: Double,
    val maxPrice: Double,
    val priceSpan: Double,
    val entry: Double,
    val ltp: Double,
    val atr: Double,
    val initialSl: Double,
    val dynamicSl: Double,
    val optimalTarget: Double,
    val topLabel: String,
    val midLabel: String,
    val bottomLabel: String,
    val stepLabels: List<String>
)

private data class CachedPreviewLayouts(
    val top: androidx.compose.ui.text.TextLayoutResult,
    val mid: androidx.compose.ui.text.TextLayoutResult,
    val bottom: androidx.compose.ui.text.TextLayoutResult,
    val steps: List<androidx.compose.ui.text.TextLayoutResult>,
    val slTag: androidx.compose.ui.text.TextLayoutResult,
    val tgtTag: androidx.compose.ui.text.TextLayoutResult,
    val entryTag: androidx.compose.ui.text.TextLayoutResult
)

private fun fmtP(v: BigDecimal): String = v.setScale(2, RoundingMode.HALF_UP).toPlainString()

private fun formatCompactPrice(value: Double): String {
    if (!value.isFinite()) return "—"
    val rounded = BigDecimal.valueOf(value).setScale(if (value >= 1000.0) 0 else 2, RoundingMode.HALF_UP)
    return rounded.toPlainString()
}
