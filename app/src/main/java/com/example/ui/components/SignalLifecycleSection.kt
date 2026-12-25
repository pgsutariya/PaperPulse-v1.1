package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.signal.SignalStopProgress
import com.example.ui.theme.LocalTradingColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Normalized Target 1/2/3 levels plus derived Armed / Triggered / SL-to-Cost / Trail / Closed
 * lifecycle status for signal cards across VWAP Pro, TV Suite, Micro SL, Gamma Blast, and AMD + POC.
 */
@Immutable
data class SignalTargetLevels(
    val t1: Double,
    val t2: Double,
    val t3: Double,
    val rrToT1: Double
)

@Immutable
data class SignalLifecycleState(
    val statusLabel: String,
    val isTriggered: Boolean,
    val isTrailOrCost: Boolean,
    val isClosed: Boolean,
    val closedReason: String? = null
)

object SignalLifecycleMath {
    private const val EPS = 1e-6

    fun deriveTargets(
        entry: Double,
        stop: Double,
        target1: Double,
        explicitT2: Double? = null,
        explicitT3: Double? = null,
        isLong: Boolean
    ): SignalTargetLevels {
        val dir = if (isLong) 1.0 else -1.0
        val safeEntry = if (entry.isFinite() && entry > 0.0) entry else 0.0
        val safeStop = if (stop.isFinite() && stop > 0.0) stop else safeEntry
        val risk = max(abs(safeEntry - safeStop), if (safeEntry > 0.0) safeEntry * 0.001 else 0.01)
        val safeT1 = if (target1.isFinite() && target1 > 0.0 && dir * (target1 - safeEntry) > EPS) {
            target1
        } else {
            safeEntry + dir * risk * 1.5
        }
        val t1Dist = abs(safeT1 - safeEntry)
        val t2 = explicitT2
            ?.takeIf { it.isFinite() && it > 0.0 && dir * (it - safeT1) > EPS }
            ?: (safeEntry + dir * max(risk * 2.0, t1Dist * 1.65))
        val step = max(risk, abs(t2 - safeT1))
        val t3 = explicitT3
            ?.takeIf { it.isFinite() && it > 0.0 && dir * (it - t2) > EPS }
            ?: (t2 + dir * step)
        val rr = if (risk > EPS) t1Dist / risk else 0.0
        return SignalTargetLevels(
            t1 = safeT1,
            t2 = if (isLong) t2 else t2.coerceAtLeast(0.0),
            t3 = if (isLong) t3 else t3.coerceAtLeast(0.0),
            rrToT1 = rr
        )
    }

    /**
     * Derives the Armed / Triggered / SL at Cost / T1 · Trail / Closed label from a monotonic
     * [SignalStopProgress] and live LTP.
     */
    fun evaluateLiveState(
        stopState: SignalStopProgress,
        t3: Double,
        livePrice: Double?,
        isLong: Boolean
    ): SignalLifecycleState {
        val dir = if (isLong) 1.0 else -1.0
        val validLive = livePrice?.takeIf { it.isFinite() && it > 0.0 }
        if (stopState.isTriggered && validLive != null) {
            if (dir * (validLive - stopState.effectiveStop) <= 0.0) {
                val (label, reason) = when {
                    stopState.isTrailing -> "CLOSED · TRAIL" to "Trailing SL hit"
                    stopState.isStopAtCost -> "CLOSED · BE" to "Cost SL hit"
                    else -> "CLOSED · SL" to "Stop Loss hit"
                }
                return SignalLifecycleState(
                    statusLabel = label,
                    isTriggered = true,
                    isTrailOrCost = stopState.isTrailing || stopState.isStopAtCost,
                    isClosed = true,
                    closedReason = reason
                )
            }
            if (t3.isFinite() && t3 > 0.0 && dir * (validLive - t3) >= 0.0) {
                return SignalLifecycleState(
                    statusLabel = "CLOSED · T3",
                    isTriggered = true,
                    isTrailOrCost = true,
                    isClosed = true,
                    closedReason = "Target 3 hit"
                )
            }
        }
        return when {
            stopState.isTrailing -> SignalLifecycleState(
                statusLabel = "T1 · TRAIL",
                isTriggered = true,
                isTrailOrCost = true,
                isClosed = false
            )
            stopState.isStopAtCost -> SignalLifecycleState(
                statusLabel = "SL AT COST",
                isTriggered = true,
                isTrailOrCost = true,
                isClosed = false
            )
            stopState.isTriggered -> SignalLifecycleState(
                statusLabel = "TRIGGERED",
                isTriggered = true,
                isTrailOrCost = false,
                isClosed = false
            )
            else -> SignalLifecycleState(
                statusLabel = "ARMED",
                isTriggered = false,
                isTrailOrCost = false,
                isClosed = false
            )
        }
    }

    fun formatSecondaryTargetsNote(
        levels: SignalTargetLevels,
        formatPrice: (Double) -> String,
        originalStopText: String? = null,
        extraSuffix: String? = null
    ): String = buildString {
        append("T2 ")
        append(formatPrice(levels.t2))
        append(" · T3 ")
        append(formatPrice(levels.t3))
        if (levels.rrToT1 > 0.0 && levels.rrToT1.isFinite()) {
            append(" · R:R 1:")
            append(String.format(Locale.US, "%.1f", levels.rrToT1))
        }
        if (!originalStopText.isNullOrBlank()) {
            append(" · Orig SL ")
            append(originalStopText)
        }
        if (!extraSuffix.isNullOrBlank()) {
            append(" · ")
            append(extraSuffix)
        }
    }
}

@Composable
fun SignalLifecycleStatusPill(
    label: String,
    isClosed: Boolean,
    isTriggered: Boolean,
    isTrailOrCost: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val (fg, bg) = when {
        isClosed && label.contains("T3", ignoreCase = true) -> colors.bullish to colors.bullishContainer
        isClosed && label.contains("SL", ignoreCase = true) -> colors.bearish to colors.bearishContainer
        isClosed -> colors.amber to colors.amberContainer
        isTrailOrCost -> colors.bullish to colors.bullishContainer
        isTriggered -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
        else -> colors.amber to colors.amberContainer
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun SignalLifecycleTimingRow(
    timingLine: String,
    statusLabel: String,
    isClosed: Boolean,
    isTriggered: Boolean,
    isTrailOrCost: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = "Signal lifecycle timing",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = timingLine,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        SignalLifecycleStatusPill(
            label = statusLabel,
            isClosed = isClosed,
            isTriggered = isTriggered,
            isTrailOrCost = isTrailOrCost
        )
    }
}
