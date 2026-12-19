package com.example.ui.screens.chart

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.alerts.PriceAlert
import com.example.data.alerts.PriceAlertCondition
import com.example.data.alerts.TriggeredPriceAlertEvent
import com.example.domain.engine.RiskMath
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import kotlinx.coroutines.launch

/**
 * Horizontal price alert level rendered directly across the chart surface and right price axis.
 */
@Immutable
data class ChartPriceAlertLine(
    val id: String,
    val price: Double,
    val condition: PriceAlertCondition,
    val label: String,
    val colorHex: String,
    val isActive: Boolean,
    val isRecentlyCrossed: Boolean = false
)

/**
 * Maps persistent [PriceAlert] items for [symbol] into chart horizontal alert lines, including
 * active alerts and alerts that were recently crossed so their level highlights cleanly.
 */
fun buildChartPriceAlertLines(
    alerts: List<PriceAlert>,
    symbol: String,
    segment: MarketSegment = MarketSegment.NSE,
    recentlyCrossedIds: Set<String> = emptySet(),
    includeTriggeredIfRecent: Boolean = true
): List<ChartPriceAlertLine> {
    if (symbol.isBlank() || alerts.isEmpty()) return emptyList()
    return alerts.mapNotNull { alert ->
        if (!alert.symbol.equals(symbol, ignoreCase = true)) return@mapNotNull null
        if (alert.triggerKind != com.example.data.alerts.AlertTriggerKind.PRICE) return@mapNotNull null
        val crossed = alert.id in recentlyCrossedIds
        if (!alert.isActive && (!includeTriggeredIfRecent || !crossed)) return@mapNotNull null
        val priceVal = alert.targetPrice.toDouble()
        if (!priceVal.isFinite() || priceVal <= 0.0) return@mapNotNull null

        val seg = alert.segment
        val formattedTarget = RiskMath.formatPrice(alert.targetPrice, seg)
        val noteSnippet = alert.note.trim().take(18).let { if (it.isNotEmpty()) " $it" else "" }
        val prefix = if (crossed) "HIT" else "ALERT"
        val label = "$prefix ${alert.condition.symbolText} $formattedTarget$noteSnippet"
        val colorHex = when {
            crossed -> "#22C55E"
            alert.condition == PriceAlertCondition.ABOVE -> "#F59E0B"
            else -> "#FB7185"
        }
        ChartPriceAlertLine(
            id = alert.id,
            price = priceVal,
            condition = alert.condition,
            label = label,
            colorHex = colorHex,
            isActive = alert.isActive,
            isRecentlyCrossed = crossed
        )
    }
}

/**
 * Returns `true` when the active candle transition must snap immediately (symbol/style change
 * or a newly opened bar timestamp) instead of interpolating across unrelated prices.
 */
fun shouldSnapCandleTransition(
    previousSeriesKey: String?,
    nextSeriesKey: String,
    previousBarTimestampSec: Long?,
    nextBarTimestampSec: Long
): Boolean {
    return previousSeriesKey == null ||
        previousSeriesKey != nextSeriesKey ||
        previousBarTimestampSec == null ||
        previousBarTimestampSec != nextBarTimestampSec
}

/**
 * Smoothly animated state for the latest forming candle and live-tick pulse effects.
 * Reading the inner [State] values inside a `Canvas` draw block updates at frame rate without
 * recomposing parent Composables.
 */
class LiveCandleMotionState(
    val animClose: Animatable<Float, *>,
    val animHigh: Animatable<Float, *>,
    val animLow: Animatable<Float, *>,
    val tickFlash: Animatable<Float, *>,
    val tickDirectionState: State<Int>,
    val ambientPulseState: State<Float>,
    val settledSeriesKeyState: State<String?>,
    val settledTimestampSecState: State<Long?>
)

@Composable
fun rememberLiveCandleMotionState(
    seriesKey: String,
    lastCandle: Candle?,
    enableLivePulse: Boolean
): LiveCandleMotionState {
    val initClose = lastCandle?.close?.toFloat()?.takeIf { it.isFinite() } ?: 0f
    val initHigh = lastCandle?.high?.toFloat()?.takeIf { it.isFinite() } ?: 0f
    val initLow = lastCandle?.low?.toFloat()?.takeIf { it.isFinite() } ?: 0f

    val animClose = remember { Animatable(initClose) }
    val animHigh = remember { Animatable(initHigh) }
    val animLow = remember { Animatable(initLow) }
    val tickFlash = remember { Animatable(0f) }

    var prevSeriesKey by remember { mutableStateOf<String?>(null) }
    var prevTimestampSec by remember { mutableStateOf<Long?>(null) }
    var prevClose by remember { mutableStateOf<Double?>(null) }
    var prevVolume by remember { mutableStateOf<Double?>(null) }
    val tickDirectionState = remember { mutableIntStateOf(0) }
    val settledSeriesKeyState = remember { mutableStateOf<String?>(seriesKey) }
    val settledTimestampSecState = remember { mutableStateOf<Long?>(lastCandle?.timestamp?.epochSecond) }

    val ambientPulseState: State<Float> = if (enableLivePulse && lastCandle != null) {
        val infinite = rememberInfiniteTransition(label = "live_tick_ambient_pulse")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "live_tick_beacon_phase"
        )
    } else {
        remember { mutableStateOf(0f) }
    }

    val barTimestampSec = lastCandle?.timestamp?.epochSecond
    val targetClose = lastCandle?.close
    val targetHigh = lastCandle?.high
    val targetLow = lastCandle?.low
    val targetVolume = lastCandle?.volume

    LaunchedEffect(seriesKey, barTimestampSec, targetClose, targetHigh, targetLow, targetVolume, enableLivePulse) {
        if (lastCandle == null || barTimestampSec == null || targetClose == null || targetHigh == null || targetLow == null) {
            return@LaunchedEffect
        }
        val cF = targetClose.toFloat()
        val hF = targetHigh.toFloat()
        val lF = targetLow.toFloat()
        if (!cF.isFinite() || !hF.isFinite() || !lF.isFinite()) return@LaunchedEffect

        val snap = shouldSnapCandleTransition(
            previousSeriesKey = prevSeriesKey,
            nextSeriesKey = seriesKey,
            previousBarTimestampSec = prevTimestampSec,
            nextBarTimestampSec = barTimestampSec
        )

        if (snap) {
            animClose.snapTo(cF)
            animHigh.snapTo(hF)
            animLow.snapTo(lF)
            tickFlash.snapTo(0f)
            tickDirectionState.intValue = 0
        } else {
            val prevC = prevClose
            val prevV = prevVolume
            val closeChanged = prevC != null && prevC != targetClose
            val volumeChanged = prevV != null && prevV != targetVolume

            val animSpec = tween<Float>(durationMillis = 210, easing = FastOutSlowInEasing)
            launch { animClose.animateTo(cF, animSpec) }
            launch { animHigh.animateTo(hF, animSpec) }
            launch { animLow.animateTo(lF, animSpec) }

            if (enableLivePulse && (closeChanged || volumeChanged)) {
                tickDirectionState.intValue = when {
                    prevC != null && targetClose > prevC -> 1
                    prevC != null && targetClose < prevC -> -1
                    else -> if (targetClose >= lastCandle.open) 1 else -1
                }
                launch {
                    tickFlash.snapTo(1f)
                    tickFlash.animateTo(0f, tween(durationMillis = 540, easing = FastOutSlowInEasing))
                }
            }
        }

        prevSeriesKey = seriesKey
        prevTimestampSec = barTimestampSec
        prevClose = targetClose
        prevVolume = targetVolume
        settledSeriesKeyState.value = seriesKey
        settledTimestampSecState.value = barTimestampSec
    }

    return remember(
        animClose,
        animHigh,
        animLow,
        tickFlash,
        tickDirectionState,
        ambientPulseState,
        settledSeriesKeyState,
        settledTimestampSecState
    ) {
        LiveCandleMotionState(
            animClose = animClose,
            animHigh = animHigh,
            animLow = animLow,
            tickFlash = tickFlash,
            tickDirectionState = tickDirectionState,
            ambientPulseState = ambientPulseState,
            settledSeriesKeyState = settledSeriesKeyState,
            settledTimestampSecState = settledTimestampSecState
        )
    }
}

/**
 * Animated in-chart visual notification banner shown whenever a custom price alert level is
 * crossed by live market ticks, with quick Re-arm and Dismiss actions.
 */
@Composable
fun ChartAlertCrossedBanner(
    event: TriggeredPriceAlertEvent?,
    onRearm: (PriceAlert) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    AnimatedVisibility(
        visible = event != null,
        enter = expandVertically(animationSpec = tween(220)) + fadeIn(animationSpec = tween(220)),
        exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(animationSpec = tween(180)),
        modifier = modifier
    ) {
        event?.let { ev ->
            val accent = if (ev.alert.condition == PriceAlertCondition.ABOVE) {
                colors.bullish
            } else {
                colors.amber
            }
            val pulseTransition = rememberInfiniteTransition(label = "crossed_alert_banner_pulse")
            val pulseAlpha by pulseTransition.animateFloat(
                initialValue = 0.45f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 750, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "crossed_alert_border_alpha"
            )
            val hitFormatted = RiskMath.formatPrice(ev.hitPrice, ev.alert.segment)
            val targetFormatted = RiskMath.formatPrice(ev.alert.targetPrice, ev.alert.segment)

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.5.dp, accent.copy(alpha = pulseAlpha)),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chart_alert_crossed_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = accent.copy(alpha = 0.18f),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = "Price alert crossed",
                                tint = accent,
                                modifier = Modifier
                                    .size(18.dp)
                                    .graphicsLayer {
                                        val s = 0.94f + 0.10f * pulseAlpha
                                        scaleX = s
                                        scaleY = s
                                    }
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Alert Crossed · ${ev.alert.symbol}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val noteSuffix = if (ev.alert.note.isNotBlank()) " · ${ev.alert.note}" else ""
                        val detailText = if (ev.alert.triggerKind == com.example.data.alerts.AlertTriggerKind.PRICE) {
                            "Hit $hitFormatted (${ev.alert.condition.symbolText} $targetFormatted)$noteSuffix"
                        } else {
                            "${ev.alert.triggerKind.label} @ $hitFormatted$noteSuffix"
                        }
                        Text(
                            text = detailText,
                            style = MonoPriceSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        onClick = { onRearm(ev.alert) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("chart_alert_banner_rearm")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier
                                .size(15.dp)
                                .padding(end = 2.dp)
                        )
                        Text(
                            text = "Re-arm",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("chart_alert_banner_dismiss")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss price alert notification",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
