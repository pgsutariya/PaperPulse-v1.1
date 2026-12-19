package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.NavigateBefore
import androidx.compose.material.icons.automirrored.rounded.NavigateNext
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.chart.BarReplayState
import com.example.domain.chart.ReplaySpeed
import com.example.domain.engine.MarketClock
import com.example.domain.engine.RiskMath
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.ui.theme.LocalTradingColors
import java.math.BigDecimal
import java.util.Locale

/**
 * Compact playback + isolated virtual practice control bar for ChartScreen Bar Replay.
 *
 * Virtual practice trades live strictly in-memory inside [BarReplayState.virtualTrade] and NEVER
 * mutate the user's paper account, orders, or journal.
 */
@Composable
fun ChartReplayBar(
    replayState: BarReplayState,
    speed: ReplaySpeed,
    segment: MarketSegment,
    onStepBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onStepForward: () -> Unit,
    onCycleSpeed: () -> Unit,
    onJumpToLive: () -> Unit,
    onVirtualBuy: () -> Unit,
    onVirtualSell: () -> Unit,
    onVirtualClose: () -> Unit,
    onVirtualReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val curCandle = replayState.currentCandle
    val vt = replayState.virtualTrade
    val openPos = vt.openPosition
    val barTimeLabel = curCandle?.let {
        "${MarketClock.formatIstDate(it.timestamp.toEpochMilli())} ${MarketClock.formatIstShortTime(it.timestamp.toEpochMilli())}"
    } ?: "--"

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("chart_replay_bar")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "REPLAY PRACTICE (ISOLATED) • Bar ${replayState.currentIndex + 1}/${replayState.totalBars}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$barTimeLabel IST • Close ${curCandle?.let { RiskMath.formatPrice(BigDecimal.valueOf(it.close), segment) } ?: "--"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                FilledTonalButton(
                    onClick = onCycleSpeed,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("replay_speed_btn")
                ) {
                    Text(speed.label, maxLines = 1)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onStepBack,
                    enabled = replayState.canStepBackward,
                    modifier = Modifier.testTag("replay_step_back_btn")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.NavigateBefore, contentDescription = "Step Back 1 Bar")
                }
                Button(
                    onClick = onTogglePlay,
                    enabled = replayState.canStepForward || replayState.isPlaying,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("replay_play_pause_btn")
                ) {
                    Icon(
                        imageVector = if (replayState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (replayState.isPlaying) "Pause Replay" else "Play Replay"
                    )
                }
                IconButton(
                    onClick = onStepForward,
                    enabled = replayState.canStepForward,
                    modifier = Modifier.testTag("replay_step_forward_btn")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.NavigateNext, contentDescription = "Step Forward 1 Bar")
                }
                OutlinedButton(
                    onClick = onJumpToLive,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("replay_jump_live_btn")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Jump to Live", modifier = Modifier.padding(end = 4.dp))
                    Text("Live", maxLines = 1)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onVirtualBuy,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.bullish, contentColor = Color.White),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("replay_virt_buy_btn")
                ) {
                    Text("Virt BUY", maxLines = 1, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onVirtualSell,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.bearish, contentColor = Color.White),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("replay_virt_sell_btn")
                ) {
                    Text("Virt SELL", maxLines = 1, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onVirtualClose,
                    enabled = openPos != null,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("replay_virt_close_btn")
                ) {
                    Text("Close", maxLines = 1)
                }
                IconButton(
                    onClick = onVirtualReset,
                    enabled = openPos != null || vt.closedTrades.isNotEmpty(),
                    modifier = Modifier.testTag("replay_virt_reset_btn")
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = "Reset Virtual Replay Trades")
                }
            }

            val totalPnl = vt.totalRealizedPnl + vt.unrealizedPnl
            val pnlColor = if (totalPnl >= 0.0) colors.bullish else colors.bearish
            val summaryText = buildString {
                if (openPos != null) {
                    append("${openPos.side.name} @ ${String.format(Locale.US, "%.2f", openPos.entryPrice)}")
                    append(" • Unrl ${if (vt.unrealizedPnl >= 0) "+" else ""}${String.format(Locale.US, "%.2f", vt.unrealizedPnl)}")
                } else {
                    append("No virtual position")
                }
                append(" • Realized ${if (vt.totalRealizedPnl >= 0) "+" else ""}${String.format(Locale.US, "%.2f", vt.totalRealizedPnl)}")
                append(" (${vt.closedTrades.size} closed)")
            }
            Text(
                text = summaryText,
                style = MaterialTheme.typography.labelSmall,
                color = if (openPos != null || vt.closedTrades.isNotEmpty()) pnlColor else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("replay_virt_pnl_summary")
            )
        }
    }
}

fun buildVirtualReplayOverlayLines(replayState: BarReplayState): List<ChartTradeOverlayLine> {
    if (!replayState.isActive) return emptyList()
    val pos = replayState.virtualTrade.openPosition ?: return emptyList()
    val lines = mutableListOf(
        ChartTradeOverlayLine(
            price = pos.entryPrice,
            label = "VIRT ${pos.side.name} ${String.format(Locale.US, "%.2f", pos.entryPrice)}",
            colorHex = if (pos.side == OrderSide.BUY) "#22C55E" else "#EF4444",
            dashed = false,
            lineWidth = 2.0f
        )
    )
    pos.stopLoss?.let { sl ->
        lines += ChartTradeOverlayLine(
            price = sl,
            label = "VIRT SL",
            colorHex = "#EF4444",
            dashed = true,
            lineWidth = 1.4f
        )
    }
    pos.targetPrice?.let { tp ->
        lines += ChartTradeOverlayLine(
            price = tp,
            label = "VIRT T1",
            colorHex = "#10B981",
            dashed = true,
            lineWidth = 1.4f
        )
    }
    return lines
}
