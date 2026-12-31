package com.example.ui.screens.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.chart.BarReplayState
import com.example.domain.engine.RiskMath
import com.example.domain.model.MarketSegment
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.SignalDirection
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val REPLAY_IST_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss 'IST'", java.util.Locale.ENGLISH).withZone(ZoneId.of("Asia/Kolkata"))

/**
 * Bar Replay control panel rendered strictly BELOW [com.example.ui.screens.chart.LightweightChartWebView]
 * (inside the scrollable detail list, never overlaid on the chart surface).
 *
 * Strictly advisory: replayed bars run [com.example.domain.signal.SignalEngine] and
 * [com.example.domain.pattern.PatternDetector]s purely in memory and never feed `ExecutionEngine`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BarReplayControlsCard(
    replayState: BarReplayState,
    segment: MarketSegment,
    onSelectDate: (Long) -> Unit,
    onStepBackward: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onStepForward: () -> Unit,
    onCycleSpeed: () -> Unit,
    onExitReplay: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    var showDatePicker by remember { mutableStateOf(false) }

    val speedLabel = when (replayState.speedMs) {
        BarReplayState.FAST_SPEED_MS -> "2×"
        BarReplayState.SLOW_SPEED_MS -> "0.5×"
        else -> "1×"
    }
    val progress = if (replayState.totalBars > 1) {
        (replayState.currentIndex.toFloat() / (replayState.totalBars - 1).toFloat()).coerceIn(0f, 1f)
    } else {
        1f
    }
    val currentTimeLabel = replayState.currentCandle?.timestamp?.let { REPLAY_IST_FORMATTER.format(it) }
        ?: "No candles available"

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("bar_replay_controls_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "BAR REPLAY",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = tradingColors.amber.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "ADVISORY ONLY",
                            style = MaterialTheme.typography.labelSmall,
                            color = tradingColors.amber,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onExitReplay,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("bar_replay_exit_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Exit Bar Replay"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = currentTimeLabel,
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("bar_replay_timestamp_text")
                )
                Text(
                    text = "Bar ${replayState.currentIndex + 1} / ${replayState.totalBars}",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("bar_replay_progress_text")
                )
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = "Source: ${replayState.dataSourceLabel.ifBlank { "Local candle cache" }} • ExecutionEngine isolated (no simulated fills)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("bar_replay_date_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CalendarMonth,
                        contentDescription = "Pick historical date",
                        modifier = Modifier
                            .size(16.dp)
                            .padding(end = 2.dp)
                    )
                    Text("Date", style = MaterialTheme.typography.labelMedium)
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalIconButton(
                        onClick = onStepBackward,
                        enabled = replayState.canStepBackward,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("bar_replay_step_back")
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Step back one bar")
                    }
                    FilledTonalIconButton(
                        onClick = onTogglePlayPause,
                        enabled = replayState.canStepForward || replayState.isPlaying,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("bar_replay_play_pause")
                    ) {
                        Icon(
                            imageVector = if (replayState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (replayState.isPlaying) "Pause replay" else "Play replay"
                        )
                    }
                    FilledTonalIconButton(
                        onClick = onStepForward,
                        enabled = replayState.canStepForward,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("bar_replay_step_forward")
                    ) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Step forward one bar")
                    }
                }

                OutlinedButton(
                    onClick = onCycleSpeed,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("bar_replay_speed_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = "Replay speed",
                        modifier = Modifier
                            .size(16.dp)
                            .padding(end = 2.dp)
                    )
                    Text(speedLabel, style = MaterialTheme.typography.labelMedium)
                }
            }

            HorizontalDivider(color = tradingColors.border)

            // Advisory SignalEngine + PatternSignalEngine results on the replayed candle window
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "REPLAY ADVISORY SIGNALS (${replayState.advisorySignals.size} strategy • ${replayState.advisoryPatterns.size} pattern)",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("bar_replay_advisory_header")
                )

                if (replayState.advisorySignals.isEmpty() && replayState.advisoryPatterns.isEmpty()) {
                    Text(
                        text = "No advisory signals at this bar — step forward or press Play to inspect setups.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    replayState.advisorySignals.take(3).forEach { sig ->
                        val isLong = sig.direction == SignalDirection.LONG
                        val tint = if (isLong) tradingColors.bullish else tradingColors.bearish
                        Text(
                            text = "${sig.direction.name} • ${sig.strategy.shortLabel} @ ${RiskMath.formatPrice(sig.entryPrice, segment)} (SL ${RiskMath.formatPrice(sig.stopLoss, segment)} • T1 ${RiskMath.formatPrice(sig.target1, segment)})",
                            style = MonoPriceSmall,
                            color = tint
                        )
                    }
                    replayState.advisoryPatterns.take(3).forEach { pat ->
                        val isBull = pat.side == TradeSide.LONG
                        val tint = if (isBull) tradingColors.bullish else tradingColors.bearish
                        Text(
                            text = "PATTERN ${pat.patternType.shortLabel} • ${pat.side.name} @ ${RiskMath.formatPrice(BigDecimal.valueOf(pat.entryPrice), segment)} (${pat.confidenceScore}%)",
                            style = MonoPriceSmall,
                            color = tint
                        )
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        val initialMillis = replayState.selectedDateMillis
            ?: replayState.currentCandle?.timestamp?.toEpochMilli()
            ?: Instant.now().toEpochMilli()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let(onSelectDate)
                        showDatePicker = false
                    },
                    modifier = Modifier.testTag("bar_replay_date_confirm")
                ) {
                    Text("Jump to Date")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }
}
