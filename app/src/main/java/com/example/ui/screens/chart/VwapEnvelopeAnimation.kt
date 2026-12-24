package com.example.ui.screens.chart

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.example.domain.analysis.VwapBandsConfig
import com.example.domain.analysis.VwapPoint
import kotlin.math.max
import kotlin.math.min

/**
 * Pure metrics describing whether standard deviation bands are currently expanding dynamically.
 */
data class VwapExpansionMetrics(
    /** Ratio of latest stdDev to recent baseline stdDev (e.g., 1.25 = +25% wider). */
    val expansionRatio: Float = 1f,
    /** Normalized intensity in [0f, 1f] used to scale glow, stroke width, and fill alpha. */
    val intensity: Float = 0f,
    /** True when the envelope is actively expanding meaningfully above recent baseline. */
    val isExpanding: Boolean = false,
    /** Latest non-null stdDev value. */
    val latestStdDev: Double = 0.0,
    /** First bar index of the recent expansion tail (for highlighting active expansion). */
    val tailStartIndex: Int = 0
)

/**
 * Evaluates live volatility expansion from a series of [VwapPoint] values.
 * Compares the latest stdDev against the average stdDev of the preceding [baselineBars] bars.
 */
fun computeVwapExpansionMetrics(
    bands: List<VwapPoint?>,
    baselineBars: Int = 12,
    expansionThreshold: Float = 1.08f
): VwapExpansionMetrics {
    if (bands.isEmpty()) return VwapExpansionMetrics()
    var lastIdx = -1
    var latestPt: VwapPoint? = null
    for (i in bands.lastIndex downTo 0) {
        val pt = bands[i]
        if (pt != null && pt.stdDev.isFinite() && pt.stdDev > 0.0) {
            lastIdx = i
            latestPt = pt
            break
        }
    }
    if (lastIdx < 2 || latestPt == null) {
        return VwapExpansionMetrics(latestStdDev = latestPt?.stdDev ?: 0.0)
    }

    val startIdx = max(0, lastIdx - baselineBars)
    var sum = 0.0
    var count = 0
    for (i in startIdx until lastIdx) {
        val sd = bands[i]?.stdDev ?: continue
        if (sd.isFinite() && sd > 0.0) {
            sum += sd
            count++
        }
    }
    if (count < 2 || sum <= 0.0) {
        return VwapExpansionMetrics(latestStdDev = latestPt.stdDev, tailStartIndex = startIdx)
    }

    val baselineSd = sum / count
    val ratio = (latestPt.stdDev / baselineSd).toFloat().coerceIn(0.2f, 4.0f)
    val isExpanding = ratio >= expansionThreshold
    val intensity = if (isExpanding) {
        ((ratio - 1.0f) / 0.55f).coerceIn(0.15f, 1.0f)
    } else {
        0f
    }
    val tailStart = max(0, lastIdx - 8)
    return VwapExpansionMetrics(
        expansionRatio = ratio,
        intensity = intensity,
        isExpanding = isExpanding,
        latestStdDev = latestPt.stdDev,
        tailStartIndex = tailStart
    )
}

/**
 * Holds animated state read inside [DrawScope] so volatility expansion animates smoothly at 60/120fps
 * without recomposing the entire chart hierarchy.
 */
class VwapEnvelopeMotionState(
    val metrics: VwapExpansionMetrics,
    private val morphScaleState: State<Float>,
    private val pulseState: State<Float>,
    private val dashPhaseState: State<Float>
) {
    /** Smooth spring multiplier applied to the live trailing bar's stdDev offset. */
    val morphScale: Float get() = morphScaleState.value

    /** Breathing glow pulse in [0f, 1f] (0f when calm). */
    val pulse: Float get() = pulseState.value

    /** Smooth marching dash offset advancing outward along expanding envelope lines. */
    val dashPhase: Float get() = dashPhaseState.value
}

@Composable
fun rememberVwapEnvelopeMotionState(
    seriesKey: String,
    bands: List<VwapPoint?>,
    enabled: Boolean
): VwapEnvelopeMotionState {
    val metrics = remember(bands, enabled) {
        if (enabled) computeVwapExpansionMetrics(bands) else VwapExpansionMetrics()
    }

    // Track prior stdDev per symbol/timeframe so live volatility jumps smoothly spring outward.
    val prevStdDev = remember(seriesKey) { mutableDoubleStateOf(metrics.latestStdDev) }
    val morphAnim = remember(seriesKey) { Animatable(1f) }

    LaunchedEffect(seriesKey, metrics.latestStdDev, enabled) {
        if (!enabled) {
            morphAnim.snapTo(1f)
            return@LaunchedEffect
        }
        val prev = prevStdDev.doubleValue
        val curr = metrics.latestStdDev
        prevStdDev.doubleValue = curr
        if (prev > 0.0 && curr > 0.0 && prev != curr) {
            val startScale = (prev / curr).toFloat().coerceIn(0.45f, 1.55f)
            // Only animate visibly meaningful changes (> 1.5% dispersion shift)
            if (kotlin.math.abs(startScale - 1f) > 0.015f) {
                morphAnim.snapTo(startScale)
                morphAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = 0.72f,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        }
    }

    val animateLoop = enabled && metrics.isExpanding
    val pulseState: State<Float>
    val dashPhaseState: State<Float>
    if (animateLoop) {
        val infinite = rememberInfiniteTransition(label = "vwap_sd_expansion_loop")
        pulseState = infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1150, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "vwap_sd_pulse"
        )
        dashPhaseState = infinite.animateFloat(
            initialValue = 0f,
            targetValue = 26f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "vwap_sd_dash_phase"
        )
    } else {
        pulseState = remember { mutableStateOf(0f) }
        dashPhaseState = remember { mutableStateOf(0f) }
    }

    return remember(metrics, morphAnim, pulseState, dashPhaseState) {
        VwapEnvelopeMotionState(
            metrics = metrics,
            morphScaleState = morphAnim.asState(),
            pulseState = pulseState,
            dashPhaseState = dashPhaseState
        )
    }
}

/**
 * Draws animated VWAP standard-deviation envelope bands with smooth spring expansion, breathing
 * glow halos, and flowing dash phases when volatility expands dynamically.
 */
internal fun DrawScope.drawAnimatedVwapEnvelopeBands(
    bands: List<VwapPoint?>,
    window: ChartWindow,
    config: VwapBandsConfig,
    motion: VwapEnvelopeMotionState,
    xOf: (Int) -> Float,
    yOf: (Double) -> Float,
    band1Color: Color,
    band2Color: Color,
    band3Color: Color
) {
    val metrics = motion.metrics
    val expanding = metrics.isExpanding
    val intensity = metrics.intensity
    val pulse = motion.pulse
    val dashPhase = if (expanding) motion.dashPhase else 0f

    // Smoothly blend the live trailing bars' SD offset using the spring morph factor so
    // sudden dispersion bursts physically open like a breathing envelope on the canvas.
    val lastValidIdx = (window.end - 1).coerceAtMost(bands.lastIndex)
    val morphSpan = 6
    fun effectiveSd(index: Int, rawSd: Double): Double {
        if (lastValidIdx < 0 || index < lastValidIdx - morphSpan) return rawSd
        val weight = ((index - (lastValidIdx - morphSpan)).toDouble() / morphSpan.toDouble()).coerceIn(0.0, 1.0)
        val scale = 1.0 + (motion.morphScale.toDouble() - 1.0) * weight
        return max(0.0, rawSd * scale)
    }

    fun buildBandPath(mult: Double, isUpper: Boolean): Path {
        val path = Path()
        var started = false
        for (i in window.start until min(window.end, bands.size)) {
            val pt = bands[i] ?: continue
            val sd = effectiveSd(i, pt.stdDev)
            val price = if (isUpper) pt.vwap + mult * sd else pt.vwap - mult * sd
            val x = xOf(i)
            val y = yOf(price)
            if (!started) {
                path.moveTo(x, y)
                started = true
            } else {
                path.lineTo(x, y)
            }
        }
        return path
    }

    fun buildFillPath(innerMult: Double, outerMult: Double): Path {
        val fill = Path()
        var started = false
        var lastIdx = -1
        val endIdx = min(window.end, bands.size)
        for (i in window.start until endIdx) {
            val pt = bands[i] ?: continue
            val sd = effectiveSd(i, pt.stdDev)
            val x = xOf(i)
            val yu = yOf(pt.vwap + outerMult * sd)
            if (!started) {
                fill.moveTo(x, yu)
                started = true
            } else {
                fill.lineTo(x, yu)
            }
            lastIdx = i
        }
        if (started && lastIdx >= window.start) {
            for (i in lastIdx downTo window.start) {
                val pt = bands[i] ?: continue
                val sd = effectiveSd(i, pt.stdDev)
                fill.lineTo(xOf(i), yOf(pt.vwap + innerMult * sd))
            }
            fill.close()
        }
        return fill
    }

    fun drawExpandingBandPair(
        mult: Double,
        color: Color,
        baseWidth: Float,
        baseAlpha: Float,
        dashArray: FloatArray
    ) {
        val upperPath = buildBandPath(mult, isUpper = true)
        val lowerPath = buildBandPath(mult, isUpper = false)

        if (expanding) {
            val glowAlpha = (0.12f + 0.18f * pulse) * intensity
            val glowWidth = baseWidth + (4.5f + 4.0f * pulse) * intensity
            val glowStyle = Stroke(width = glowWidth)
            drawPath(upperPath, color.copy(alpha = glowAlpha), style = glowStyle)
            drawPath(lowerPath, color.copy(alpha = glowAlpha), style = glowStyle)
        }

        val animatedWidth = baseWidth + if (expanding) 0.55f * intensity * (0.6f + 0.4f * pulse) else 0f
        val animatedAlpha = (baseAlpha + if (expanding) 0.10f * intensity * pulse else 0f).coerceIn(0f, 1f)
        val strokeStyle = Stroke(
            width = animatedWidth,
            pathEffect = PathEffect.dashPathEffect(dashArray, phase = dashPhase)
        )
        drawPath(upperPath, color.copy(alpha = animatedAlpha), style = strokeStyle)
        drawPath(lowerPath, color.copy(alpha = animatedAlpha), style = strokeStyle)
    }

    // 1. ±1 SD zone fill + animated envelope
    if (config.showBand1) {
        val fillAlpha = 0.08f + if (expanding) (0.06f * intensity * pulse) else 0f
        val b1Fill = buildFillPath(-config.mult1, config.mult1)
        drawPath(b1Fill, band1Color.copy(alpha = fillAlpha))
        drawExpandingBandPair(
            mult = config.mult1,
            color = band1Color,
            baseWidth = 1.35f,
            baseAlpha = 0.88f,
            dashArray = floatArrayOf(6f, 4f)
        )
    }

    // 2. Subtle outer ±1→±2 SD shimmer wash during active volatility expansion + ±2 SD envelope
    if (config.showBand2) {
        if (expanding) {
            val washAlpha = (0.04f + 0.05f * pulse) * intensity
            drawPath(buildFillPath(config.mult1, config.mult2), band2Color.copy(alpha = washAlpha))
            drawPath(buildFillPath(-config.mult2, -config.mult1), band2Color.copy(alpha = washAlpha))
        }
        drawExpandingBandPair(
            mult = config.mult2,
            color = band2Color,
            baseWidth = 1.35f,
            baseAlpha = 0.84f,
            dashArray = floatArrayOf(8f, 5f)
        )
    }

    // 3. ±3 SD outer envelope
    if (config.showBand3) {
        drawExpandingBandPair(
            mult = config.mult3,
            color = band3Color,
            baseWidth = 1.25f,
            baseAlpha = 0.78f,
            dashArray = floatArrayOf(2.5f, 5f)
        )
    }

    // 4. Right-edge pulsing anchor dots showing active expansion velocity at the outer bands
    if (expanding && lastValidIdx in window.start until min(window.end, bands.size)) {
        val lastPt = bands[lastValidIdx] ?: return
        val sd = effectiveSd(lastValidIdx, lastPt.stdDev)
        val cx = xOf(lastValidIdx)
        val dotRadius = 2.6f + 2.2f * intensity * pulse
        val ringRadius = dotRadius + 3.5f * intensity * pulse
        val ringAlpha = (0.45f * (1f - pulse * 0.55f)) * intensity

        val activeMarkers = buildList {
            if (config.showBand1) add(band1Color to config.mult1)
            if (config.showBand2) add(band2Color to config.mult2)
            if (config.showBand3) add(band3Color to config.mult3)
        }
        activeMarkers.forEach { (col, mult) ->
            val yUp = yOf(lastPt.vwap + mult * sd)
            val yDn = yOf(lastPt.vwap - mult * sd)
            drawCircle(col.copy(alpha = ringAlpha), radius = ringRadius, center = Offset(cx, yUp))
            drawCircle(col, radius = dotRadius, center = Offset(cx, yUp))
            drawCircle(col.copy(alpha = ringAlpha), radius = ringRadius, center = Offset(cx, yDn))
            drawCircle(col, radius = dotRadius, center = Offset(cx, yDn))
        }
    }
}
