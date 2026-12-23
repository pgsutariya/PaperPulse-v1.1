package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import kotlinx.coroutines.delay

/**
 * Compact badge for live unrealized P&L (Positions) and live % change (Watchlist) that fires a
 * subtle scale + tint pulse whenever live LTP movement pushes the value up or down.
 *
 * Uses a one-shot [Animatable] triggered strictly by value/LTP deltas rather than an infinite
 * animation loop so idle rows consume zero extra CPU on real devices.
 */
@Composable
fun PulsingPnlBadge(
    text: String,
    numericValue: Double,
    ltpKey: Any,
    isPositive: Boolean,
    modifier: Modifier = Modifier,
    tickDirectionHint: Int = 0,
    style: TextStyle = MonoPriceSmall,
    horizontalPadding: Dp = 7.dp,
    verticalPadding: Dp = 2.dp,
    fontWeight: FontWeight = FontWeight.Bold
) {
    val colors = LocalTradingColors.current
    val baseFg = if (isPositive) colors.bullish else colors.bearish
    val baseBg = if (isPositive) colors.bullishContainer else colors.bearishContainer

    var previousValue by remember { mutableDoubleStateOf(numericValue) }
    var previousLtp by remember { mutableStateOf(ltpKey) }
    var pulseDir by remember { mutableIntStateOf(0) }
    val scale = remember { Animatable(1f) }

    LaunchedEffect(numericValue, ltpKey, tickDirectionHint) {
        val valueDelta = numericValue - previousValue
        val ltpChanged = ltpKey != previousLtp
        val inferredDir = when {
            valueDelta > 1e-9 -> 1
            valueDelta < -1e-9 -> -1
            ltpChanged && tickDirectionHint != 0 -> tickDirectionHint
            else -> 0
        }
        previousValue = numericValue
        previousLtp = ltpKey

        if (inferredDir != 0) {
            pulseDir = inferredDir
            scale.snapTo(1f)
            scale.animateTo(
                targetValue = 1.09f,
                animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing)
            )
            scale.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
            )
            delay(180L)
            pulseDir = 0
        }
    }

    val targetBg = when (pulseDir) {
        1 -> colors.bullish.copy(alpha = 0.28f)
        -1 -> colors.bearish.copy(alpha = 0.28f)
        else -> baseBg
    }
    val targetBorder = when (pulseDir) {
        1 -> colors.bullish.copy(alpha = 0.72f)
        -1 -> colors.bearish.copy(alpha = 0.72f)
        else -> Color.Transparent
    }
    val animatedBg by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(durationMillis = 220),
        label = "pnlPulseBg"
    )
    val animatedBorder by animateColorAsState(
        targetValue = targetBorder,
        animationSpec = tween(durationMillis = 220),
        label = "pnlPulseBorder"
    )

    Surface(
        modifier = modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
        shape = RoundedCornerShape(6.dp),
        color = animatedBg,
        border = BorderStroke(width = 1.dp, color = animatedBorder)
    ) {
        Text(
            text = text,
            style = style,
            fontWeight = fontWeight,
            color = baseFg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = horizontalPadding, vertical = verticalPadding)
        )
    }
}
