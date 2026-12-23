package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.engine.RiskMath
import com.example.domain.strategy.FeedHealthLevel
import com.example.domain.strategy.FeedHealthSnapshot
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

/**
 * Compact live feed status pill with one-tap reconnect when stale or disconnected.
 * Honors the 48.dp minimum interactive target when clickable.
 */
@Composable
fun LiveFeedHealthPill(
    snapshot: FeedHealthSnapshot,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val (dotColor, bgColor, textColor) = when (snapshot.level) {
        FeedHealthLevel.LIVE -> Triple(
            tradingColors.bullish,
            tradingColors.bullishContainer.copy(alpha = 0.72f),
            tradingColors.bullish
        )
        FeedHealthLevel.SIMULATED -> Triple(
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.secondary
        )
        FeedHealthLevel.CONNECTING -> Triple(
            tradingColors.amber,
            tradingColors.amberContainer.copy(alpha = 0.75f),
            tradingColors.amber
        )
        FeedHealthLevel.STALE,
        FeedHealthLevel.DISCONNECTED -> Triple(
            tradingColors.bearish,
            tradingColors.bearishContainer.copy(alpha = 0.85f),
            tradingColors.bearish
        )
    }

    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onReconnect)
            .testTag("live_feed_health_pill"),
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = snapshot.label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = textColor,
                maxLines = 1
            )
            if (snapshot.isStaleForAutoTrade || snapshot.level == FeedHealthLevel.SIMULATED) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Reconnect live feed",
                    tint = textColor,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

/**
 * Unified RuVaiRa Today Command Bar showing live Today P&L (with pulse animation),
 * daily loss risk buffer, Auto Trade lock/stale state, and one-tap feed reconnect pill.
 */
@Composable
fun TodayCommandBar(
    todayTotalPnlInr: BigDecimal,
    dailyLossUsedPercent: Double,
    maxDailyLossPercent: Double,
    isGlobalLocked: Boolean,
    lockReason: String?,
    isAutoTradeEnabled: Boolean,
    isFeedStalePaused: Boolean,
    feedHealth: FeedHealthSnapshot,
    onReconnectFeed: () -> Unit,
    onOpenRiskOrJournal: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val safeMax = maxDailyLossPercent.coerceAtLeast(0.5)
    val usedFraction = (dailyLossUsedPercent / safeMax).toFloat().coerceIn(0f, 1f)
    val remainingPct = (safeMax - dailyLossUsedPercent).coerceAtLeast(0.0)
    val barColor = when {
        isGlobalLocked || usedFraction >= 0.85f -> tradingColors.bearish
        usedFraction >= 0.55f -> tradingColors.amber
        else -> tradingColors.bullish
    }
    val surfaceBrush = if (tradingColors.isDark) {
        Brush.horizontalGradient(
            listOf(
                Color(0xFF0B1B34),
                Color(0xFF102546)
            )
        )
    } else {
        Brush.horizontalGradient(
            listOf(
                MaterialTheme.colorScheme.surface,
                MaterialTheme.colorScheme.surfaceContainerLow
            )
        )
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("today_command_bar"),
        shape = RoundedCornerShape(14.dp),
        color = Color.Transparent,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isGlobalLocked -> tradingColors.bearish.copy(alpha = 0.65f)
                isFeedStalePaused -> tradingColors.amber.copy(alpha = 0.6f)
                else -> tradingColors.border
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(surfaceBrush)
                .then(
                    if (onOpenRiskOrJournal != null) {
                        Modifier.clickable(onClick = onOpenRiskOrJournal)
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "TODAY P&L (₹)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                    PulsingPnlBadge(
                        text = RiskMath.formatPortfolioInr(todayTotalPnlInr, signed = true),
                        numericValue = todayTotalPnlInr.toDouble(),
                        ltpKey = todayTotalPnlInr.toPlainString(),
                        isPositive = todayTotalPnlInr >= BigDecimal.ZERO,
                        style = MonoPriceSmall.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.testTag("today_command_bar_pnl_badge")
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val (statusIcon, statusText, statusBg, statusFg) = when {
                        isGlobalLocked -> StatusTuple(
                            Icons.Rounded.Lock,
                            "LOCKED",
                            tradingColors.bearishContainer,
                            tradingColors.bearish
                        )
                        isFeedStalePaused && isAutoTradeEnabled -> StatusTuple(
                            Icons.Rounded.PauseCircle,
                            "AUTO PAUSED",
                            tradingColors.amberContainer,
                            tradingColors.amber
                        )
                        isAutoTradeEnabled -> StatusTuple(
                            Icons.Rounded.Shield,
                            "AUTO LIVE",
                            tradingColors.bullishContainer,
                            tradingColors.bullish
                        )
                        else -> StatusTuple(
                            Icons.Rounded.Shield,
                            "MANUAL",
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                            MaterialTheme.colorScheme.secondary
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = statusBg,
                        border = BorderStroke(1.dp, statusFg.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = null,
                                tint = statusFg,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = statusFg,
                                maxLines = 1
                            )
                        }
                    }

                    LiveFeedHealthPill(
                        snapshot = feedHealth,
                        onReconnect = onReconnectFeed
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isGlobalLocked && !lockReason.isNullOrBlank()) {
                            lockReason
                        } else if (isFeedStalePaused && isAutoTradeEnabled) {
                            "Feed stale — Auto Trade paused until ticks resume"
                        } else {
                            String.format(
                                Locale.US,
                                "Daily risk buffer: %.2f%% left (cap -%.1f%%)",
                                remainingPct,
                                safeMax
                            )
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isGlobalLocked -> tradingColors.bearish
                            isFeedStalePaused && isAutoTradeEnabled -> tradingColors.amber
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${(usedFraction * 100f).toInt()}%",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = barColor
                    )
                }
                LinearProgressIndicator(
                    progress = { usedFraction },
                    color = barColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(999.dp))
                )
            }
        }
    }
}

private data class StatusTuple(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val label: String,
    val bg: Color,
    val fg: Color
)
