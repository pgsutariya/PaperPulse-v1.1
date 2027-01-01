package com.example.ui.screens.signals.zonex

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.zonex.ZonexDiagramType
import com.example.domain.zonex.ZonexEvaluationEngine
import com.example.domain.zonex.ZonexMiniCandle
import com.example.domain.zonex.ZonexRuleParams
import com.example.ui.theme.LocalTradingColors
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Compact or enlarged Live Visual Setup Diagram.
 * Highlights body %, wick %, EMA curve, ATR box, and structure overlays in real time as rules change.
 */
@Composable
fun ZonexSetupDiagram(
    diagramType: ZonexDiagramType,
    diagramLabel: String,
    diagramSubLabel: String,
    rules: ZonexRuleParams? = null,
    highlightPart: String? = null,
    modifier: Modifier = Modifier
) {
    val trading = LocalTradingColors.current
    val bull = trading.bullish
    val bear = trading.bearish
    val emaColor = MaterialTheme.colorScheme.primary
    val accent = trading.amber
    val zoneColor = trading.violet
    val outline = MaterialTheme.colorScheme.outlineVariant

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (rules != null) 96.dp else 44.dp)
            ) {
                val w = size.width
                val h = size.height
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))

                // Subtle reference lines
                drawLine(outline, Offset(0f, h * 0.25f), Offset(w, h * 0.25f), 1f, pathEffect = dash)
                drawLine(outline, Offset(0f, h * 0.75f), Offset(w, h * 0.75f), 1f, pathEffect = dash)

                val bodyFrac = ((rules?.minBodyPct ?: 55.0) / 100.0).coerceIn(0.25, 0.9).toFloat()
                val wickFrac = ((rules?.maxOppWickPct ?: 20.0) / 100.0).coerceIn(0.05, 0.45).toFloat()
                val highlightBody = highlightPart == "body"
                val highlightWick = highlightPart == "wick"
                val highlightEma = highlightPart == "ema"

                // Zone overlay band for SMC / Box / VCP / OTE / BB
                when (diagramType) {
                    ZonexDiagramType.FVG_MITIGATION,
                    ZonexDiagramType.ORDER_BLOCK,
                    ZonexDiagramType.BREAKER_BLOCK,
                    ZonexDiagramType.PREMIUM_DISCOUNT,
                    ZonexDiagramType.OTE_ZONE,
                    ZonexDiagramType.RECTANGLE_BOX,
                    ZonexDiagramType.HAMMER_CONSOL,
                    ZonexDiagramType.VCP_BASE,
                    ZonexDiagramType.ORB -> {
                        drawRect(
                            color = zoneColor.copy(alpha = 0.18f),
                            topLeft = Offset(w * 0.12f, h * 0.36f),
                            size = Size(w * 0.76f, h * 0.34f)
                        )
                        drawLine(zoneColor, Offset(w * 0.12f, h * 0.36f), Offset(w * 0.88f, h * 0.36f), 1.5f)
                        drawLine(zoneColor, Offset(w * 0.12f, h * 0.70f), Offset(w * 0.88f, h * 0.70f), 1.5f)
                    }
                    ZonexDiagramType.DOUBLE_TOP_BOTTOM,
                    ZonexDiagramType.TRIPLE_TOP_BOTTOM,
                    ZonexDiagramType.ROUNDING_SAUCER,
                    ZonexDiagramType.CUP_HANDLE,
                    ZonexDiagramType.HEAD_SHOULDERS -> {
                        val path = Path().apply {
                            moveTo(w * 0.08f, h * 0.28f)
                            lineTo(w * 0.28f, h * 0.76f)
                            lineTo(w * 0.48f, h * 0.40f)
                            lineTo(w * 0.68f, h * 0.75f)
                            lineTo(w * 0.90f, h * 0.22f)
                        }
                        drawPath(path, color = emaColor, style = Stroke(width = 2.5f))
                        drawLine(accent, Offset(w * 0.15f, h * 0.40f), Offset(w * 0.92f, h * 0.40f), 1.5f, pathEffect = dash)
                    }
                    ZonexDiagramType.TRIANGLE_ASC,
                    ZonexDiagramType.TRIANGLE_DESC,
                    ZonexDiagramType.TRIANGLE_SYM,
                    ZonexDiagramType.WEDGE,
                    ZonexDiagramType.CHANNEL_PARALLEL,
                    ZonexDiagramType.FLAG_PENNANT -> {
                        drawLine(bear, Offset(w * 0.10f, h * 0.28f), Offset(w * 0.86f, h * 0.40f), 2f)
                        drawLine(bull, Offset(w * 0.10f, h * 0.78f), Offset(w * 0.86f, h * 0.50f), 2f)
                    }
                    else -> Unit
                }

                // Stylized candles reflecting live body/wick rules
                val xs = listOf(0.16f, 0.30f, 0.44f, 0.58f, 0.74f)
                val lows = listOf(0.55f, 0.64f, 0.72f, 0.82f, 0.68f)
                val highs = listOf(0.28f, 0.38f, 0.44f, 0.42f, 0.18f)
                val upFlags = listOf(false, false, false, true, true)
                xs.forEachIndexed { idx, fx ->
                    val cx = w * fx
                    val loY = h * lows[idx]
                    val hiY = h * highs[idx]
                    val isSig = idx == 3 || idx == 4
                    val color = if (upFlags[idx]) bull else bear
                    val span = (loY - hiY).coerceAtLeast(6f)
                    val wickStroke = if (isSig && highlightWick) 4f else 2f
                    val wickCol = if (isSig && highlightWick) accent else color
                    drawLine(wickCol, Offset(cx, hiY), Offset(cx, loY), wickStroke)

                    val bH = if (isSig) (span * bodyFrac).coerceAtLeast(4f) else span * 0.45f
                    val topWick = if (isSig) span * wickFrac else span * 0.22f
                    val bTop = (hiY + topWick).coerceAtMost(loY - bH)
                    val bodyCol = if (isSig && highlightBody) accent else color
                    drawRect(
                        color = bodyCol,
                        topLeft = Offset(cx - w * 0.036f, bTop),
                        size = Size(w * 0.072f, bH)
                    )
                }

                // Live EMA curve overlay
                val emaPath = Path().apply {
                    moveTo(w * 0.05f, h * 0.34f)
                    cubicTo(w * 0.35f, h * 0.45f, w * 0.60f, h * 0.62f, w * 0.94f, h * 0.38f)
                }
                drawPath(
                    emaPath,
                    color = if (highlightEma) accent else emaColor,
                    style = Stroke(width = if (highlightEma) 3.5f else 2f)
                )
            }
            Text(
                text = diagramLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                text = if (rules != null) {
                    "$diagramSubLabel · Body≥${rules.minBodyPct.toInt()}% · Wick≤${rules.maxOppWickPct.toInt()}% · EMA${rules.emaPeriod}"
                } else diagramSubLabel,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

/**
 * Interactive Candlestick + EMA + Pattern High/Low Chart with touch crosshair OHLC readout.
 * Used inside Match Cards (compact) and View Large / Backtest split views (enlarged).
 */
@Composable
fun ZonexCandlestickChart(
    candles: List<ZonexMiniCandle>,
    patternHigh: Double,
    patternLow: Double,
    interactive: Boolean,
    modifier: Modifier = Modifier
) {
    val trading = LocalTradingColors.current
    val bull = trading.bullish
    val bear = trading.bearish
    val emaColor = MaterialTheme.colorScheme.primary
    val levelHighColor = trading.bullish
    val levelLowColor = trading.bearish
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val crossColor = MaterialTheme.colorScheme.onSurfaceVariant

    var selectedIdx by remember(candles) { mutableIntStateOf(-1) }
    val activeBar = if (selectedIdx in candles.indices) candles[selectedIdx] else candles.lastOrNull()

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (interactive && activeBar != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = ZonexEvaluationEngine.formatIst(activeBar.tsMillis),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "O:%.1f H:%.1f L:%.1f C:%.1f E:%.1f",
                        activeBar.open, activeBar.high, activeBar.low, activeBar.close, activeBar.ema
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (activeBar.close >= activeBar.open) bull else bear
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (interactive) 230.dp else 96.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(8.dp))
                .pointerInput(candles, interactive) {
                    if (!interactive || candles.isEmpty()) return@pointerInput
                    detectTapGestures { offset ->
                        val idx = ((offset.x / size.width.coerceAtLeast(1)) * candles.size)
                            .toInt()
                            .coerceIn(0, candles.lastIndex)
                        selectedIdx = idx
                    }
                }
                .pointerInput(candles, interactive) {
                    if (!interactive || candles.isEmpty()) return@pointerInput
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        val idx = ((change.position.x / size.width.coerceAtLeast(1)) * candles.size)
                            .toInt()
                            .coerceIn(0, candles.lastIndex)
                        selectedIdx = idx
                    }
                }
        ) {
            Canvas(modifier = Modifier.matchParentSize().padding(horizontal = 6.dp, vertical = 6.dp)) {
                if (candles.isEmpty()) return@Canvas
                val minP = min(candles.minOf { min(it.low, it.ema) }, patternLow)
                val maxP = max(candles.maxOf { max(it.high, it.ema) }, patternHigh)
                val span = (maxP - minP).coerceAtLeast(0.01)
                fun yFor(p: Double): Float = (size.height - ((p - minP) / span) * size.height).toFloat()

                val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))
                // Horizontal grid
                drawLine(gridColor, Offset(0f, size.height * 0.25f), Offset(size.width, size.height * 0.25f), 1f)
                drawLine(gridColor, Offset(0f, size.height * 0.50f), Offset(size.width, size.height * 0.50f), 1f)
                drawLine(gridColor, Offset(0f, size.height * 0.75f), Offset(size.width, size.height * 0.75f), 1f)

                // Pattern High & Low levels
                val yHi = yFor(patternHigh)
                val yLo = yFor(patternLow)
                drawLine(levelHighColor, Offset(0f, yHi), Offset(size.width, yHi), 1.6f, pathEffect = dash)
                drawLine(levelLowColor, Offset(0f, yLo), Offset(size.width, yLo), 1.6f, pathEffect = dash)

                val step = size.width / candles.size.coerceAtLeast(1)
                val bodyW = (step * 0.62f).coerceIn(2f, 18f)
                val emaPath = Path()

                candles.forEachIndexed { idx, bar ->
                    val cx = idx * step + step * 0.5f
                    val col = if (bar.close >= bar.open) bull else bear
                    drawLine(col, Offset(cx, yFor(bar.high)), Offset(cx, yFor(bar.low)), 1.5f)
                    val top = yFor(max(bar.open, bar.close))
                    val bot = yFor(min(bar.open, bar.close))
                    drawRect(
                        color = col,
                        topLeft = Offset(cx - bodyW / 2f, top),
                        size = Size(bodyW, (bot - top).coerceAtLeast(1.5f))
                    )
                    val ey = yFor(bar.ema)
                    if (idx == 0) emaPath.moveTo(cx, ey) else emaPath.lineTo(cx, ey)
                }

                drawPath(emaPath, color = emaColor, style = Stroke(width = 2.0f))

                if (interactive && selectedIdx in candles.indices) {
                    val cx = selectedIdx * step + step * 0.5f
                    drawLine(crossColor, Offset(cx, 0f), Offset(cx, size.height), 1.2f, pathEffect = dash)
                }
            }
        }
    }
}
