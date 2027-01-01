package com.example.ui.screens.signals.zonex

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NavigateBefore
import androidx.compose.material.icons.rounded.NavigateNext
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.zonex.ZonexEvaluationEngine
import com.example.domain.zonex.ZonexMatchDirection
import com.example.domain.zonex.ZonexPatternResult
import com.example.domain.zonex.ZonexRangeTier
import com.example.domain.zonex.ZonexTimeframe
import com.example.ui.theme.LocalTradingColors
import java.util.Locale

/**
 * Zonex Match Card with pure OHLC metrics, 3-tier color-coded Pattern Range banner,
 * Match Reason Strip (ⓘ glossary), Level Details popup, ☆ Fav snapshot, ⤢ View Large,
 * and direct TradingView ↗ NSE chart launch.
 */
@Composable
fun ZonexMatchCard(
    result: ZonexPatternResult,
    isFavourite: Boolean,
    onToggleFav: () -> Unit,
    onViewLarge: () -> Unit,
    onOpenInAppChart: (symbol: String, timeframe: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val trading = LocalTradingColors.current
    val context = LocalContext.current
    var showLevelDialog by remember { mutableStateOf(false) }
    var showGlossaryDialog by remember { mutableStateOf(false) }

    val isBull = result.direction == ZonexMatchDirection.BULLISH
    val dirColor = if (isBull) trading.bullish else trading.bearish
    val dirBg = if (isBull) trading.bullishContainer else trading.bearishContainer

    val (tierBg, tierFg) = when (result.rangeTier) {
        ZonexRangeTier.COMPACT_BLUE -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.primary
        ZonexRangeTier.STANDARD_YELLOW -> trading.amberContainer to trading.amber
        ZonexRangeTier.WIDE_RED -> trading.bearishContainer to trading.bearish
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, dirColor.copy(alpha = 0.4f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            // Top bar: Symbol + Dir + TF + ☆ Fav
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = result.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(shape = RoundedCornerShape(6.dp), color = dirBg) {
                        Text(
                            text = if (isBull) "BULL" else "BEAR",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = dirColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            text = result.timeframe.label,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onToggleFav,
                    modifier = Modifier.testTag("zonex_fav_${result.symbol}")
                ) {
                    Icon(
                        imageVector = if (isFavourite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (isFavourite) "Saved in favourites" else "Save snapshot to favourites",
                        tint = if (isFavourite) trading.amber else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Exact Match Reason Strip + ⓘ Glossary trigger
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = result.matchReasonStrip,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { showGlossaryDialog = true }) {
                        Icon(Icons.Rounded.Info, contentDescription = "Explain metrics", modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Embedded mini chart
            ZonexCandlestickChart(
                candles = result.candles,
                patternHigh = result.patternHigh,
                patternLow = result.patternLow,
                interactive = false,
                modifier = Modifier.fillMaxWidth()
            )

            // Pure OHLC Metrics Strip
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricCol("Close", "₹${f2(result.close)}", MaterialTheme.colorScheme.onSurface)
                MetricCol("EMA", "₹${f2(result.emaValue)}", MaterialTheme.colorScheme.primary)
                MetricCol("ATR(14)", f2(result.atr14), MaterialTheme.colorScheme.onSurfaceVariant)
                MetricCol("Pat High", "₹${f2(result.patternHigh)}", trading.bullish)
                MetricCol("Pat Low", "₹${f2(result.patternLow)}", trading.bearish)
            }

            // 3-Tier Color-Coded Pattern Range Banner
            Surface(shape = RoundedCornerShape(8.dp), color = tierBg) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${result.rangeTier.badge} · ${f2(result.rangeAtrMultiple)}× ATR (₹${f2(result.patternRange)})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = tierFg
                    )
                    TextButton(onClick = { showLevelDialog = true }) {
                        Text("ⓘ Level Details", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            // Study note + timestamp
            Text(
                text = "${result.studyNote} · ${ZonexEvaluationEngine.formatIst(result.timestampMillis)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Action Buttons: View Large, In-App Chart, TradingView ↗
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = onViewLarge,
                    modifier = Modifier.weight(1f).testTag("zonex_view_large_${result.symbol}")
                ) {
                    Icon(Icons.Rounded.Fullscreen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("Large", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onOpenInAppChart(result.symbol, result.timeframe.label) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Chart", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                Button(
                    onClick = {
                        val tvUrl = "https://in.tradingview.com/chart/?symbol=NSE:${result.symbol}"
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(tvUrl)))
                        }
                    },
                    modifier = Modifier.weight(1.1f)
                ) {
                    Text("TV ↗", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    Spacer(Modifier.width(2.dp))
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp))
                }
            }
        }
    }

    if (showLevelDialog) {
        AlertDialog(
            onDismissRequest = { showLevelDialog = false },
            title = { Text("${result.symbol} — Level Details") },
            text = {
                Text(
                    "${result.levelDetailsText}\n\nScanner: #${result.scannerId} ${result.scannerName}\nTimestamp: ${ZonexEvaluationEngine.formatIst(result.timestampMillis)}\nRange Classification: ${result.rangeTier.label}",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = { showLevelDialog = false }) { Text("Close") }
            }
        )
    }

    if (showGlossaryDialog) {
        AlertDialog(
            onDismissRequest = { showGlossaryDialog = false },
            title = { Text("Match Metrics Glossary") },
            text = {
                Text(
                    "• EMA Dist: Distance of Close from the active EMA in ATR(14) multiples.\n" +
                        "• Opp Wick: Opposing rejection wick % (lower for Bearish, upper for Bullish).\n" +
                        "• Body %: Real body percentage of the candle range.\n" +
                        "• RVOL: Volume relative to 20-bar active average.\n" +
                        "• Range ATR: Pattern High–Low span divided by ATR(14) (Blue <1.25, Yellow Standard, Red Wide).",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(onClick = { showGlossaryDialog = false }) { Text("Got it") }
            }
        )
    }
}

/**
 * ⤢ View Large full-screen split interactive chart modal with ‹ Prev / Next › browsing
 * and TradingView ↗ direct NSE launch.
 */
@Composable
fun ZonexViewLargeDialog(
    items: List<ZonexPatternResult>,
    currentIndex: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    onOpenInAppChart: (symbol: String, timeframe: String) -> Unit
) {
    val item = items.getOrNull(currentIndex) ?: return
    val context = LocalContext.current
    val trading = LocalTradingColors.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "${item.symbol} (${currentIndex + 1}/${items.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "#${item.scannerId} ${item.scannerName} · ${item.timeframe.label} · ${item.direction.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close View Large")
                    }
                }

                // Interactive crosshair chart
                ZonexCandlestickChart(
                    candles = item.candles,
                    patternHigh = item.patternHigh,
                    patternLow = item.patternLow,
                    interactive = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Tap or drag horizontally on the chart to inspect live OHLC & EMA values.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MetricCol("Close", "₹${f2(item.close)}", MaterialTheme.colorScheme.onSurface)
                    MetricCol("EMA", "₹${f2(item.emaValue)}", MaterialTheme.colorScheme.primary)
                    MetricCol("ATR14", f2(item.atr14), MaterialTheme.colorScheme.onSurfaceVariant)
                    MetricCol("Pat High", "₹${f2(item.patternHigh)}", trading.bullish)
                    MetricCol("Pat Low", "₹${f2(item.patternLow)}", trading.bearish)
                }

                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(item.matchReasonStrip, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                        Text(item.levelDetailsText, style = MaterialTheme.typography.bodySmall)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onPrev,
                        enabled = currentIndex > 0,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.NavigateBefore, contentDescription = null)
                        Text("Prev")
                    }
                    OutlinedButton(
                        onClick = onNext,
                        enabled = currentIndex < items.lastIndex,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Next")
                        Icon(Icons.Rounded.NavigateNext, contentDescription = null)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onOpenInAppChart(item.symbol, item.timeframe.label) },
                        modifier = Modifier.weight(1f)
                    ) { Text("In-App Chart") }
                    Button(
                        onClick = {
                            val tvUrl = "https://in.tradingview.com/chart/?symbol=NSE:${item.symbol}"
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(tvUrl))) }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("TradingView ↗") }
                }
            }
        }
    }
}

/**
 * Zero-Match Smart Recovery Box offering 1-click Last 15 Candles, Last 30 Candles,
 * Relaxed Preset, and Custom Backtest.
 */
@Composable
fun ZonexZeroMatchRecoveryBox(
    timeframe: ZonexTimeframe,
    onCheckLast15: () -> Unit,
    onCheckLast30: () -> Unit,
    onSwitchRelaxed: () -> Unit,
    onOpenBacktest: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "0 Matches on Latest Candle — Smart Recovery",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "On ${timeframe.label}: 15 candles ≈ ${timeframe.calendarDaysPer15Bars} day(s), 30 candles ≈ ${timeframe.calendarDaysPer30Bars} day(s).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCheckLast15, modifier = Modifier.weight(1f).testTag("zonex_recover_15")) {
                    Text("Last 15 Bars", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                Button(onClick = onCheckLast30, modifier = Modifier.weight(1f).testTag("zonex_recover_30")) {
                    Text("Last 30 Bars", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSwitchRelaxed, modifier = Modifier.weight(1f)) {
                    Text("Relaxed Preset", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                OutlinedButton(onClick = onOpenBacktest, modifier = Modifier.weight(1f)) {
                    Text("Custom Backtest", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun MetricCol(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = color)
    }
}

private fun f2(v: Double): String = String.format(Locale.US, "%.2f", v)
