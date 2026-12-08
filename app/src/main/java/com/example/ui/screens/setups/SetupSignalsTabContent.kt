package com.example.ui.screens.setups

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TrendingDown
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.OrderSide
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun SetupSignalsTabContent(
    allSignals: List<SetupSignalItem>,
    filteredSignals: List<SetupSignalItem>,
    selectedTier: SetupTier?,
    isScanning: Boolean,
    onSelectTier: (SetupTier?) -> Unit,
    onScanNow: () -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onCreateOrder: (InstrumentDetailRoute) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Tier filter strip so users can inspect Scalp / Intraday / Trade / Sniper / Swing signals
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = selectedTier == null,
                onClick = { onSelectTier(null) },
                label = { Text("All (${allSignals.size})") },
                modifier = Modifier.testTag("setups_signal_filter_all")
            )
            SetupTier.ordered.forEach { tier ->
                val count = allSignals.count { it.tier == tier }
                FilterChip(
                    selected = selectedTier == tier,
                    onClick = { onSelectTier(if (selectedTier == tier) null else tier) },
                    label = { Text("${tier.label} ($count)") },
                    modifier = Modifier.testTag("setups_signal_filter_${tier.name.lowercase(Locale.US)}")
                )
            }
        }

        if (filteredSignals.isEmpty()) {
            SignalsEmptyState(
                hasFilter = selectedTier != null,
                filterLabel = selectedTier?.label,
                isScanning = isScanning,
                onClearFilter = { onSelectTier(null) },
                onScanNow = onScanNow
            )
            return
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("setups_signals_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(filteredSignals, key = { it.id }) { item ->
                SetupSignalCard(
                    item = item,
                    onOpenChart = onOpenChart,
                    onCreateOrder = onCreateOrder
                )
            }
        }
    }
}

@Composable
private fun SignalsEmptyState(
    hasFilter: Boolean,
    filterLabel: String?,
    isScanning: Boolean,
    onClearFilter: () -> Unit,
    onScanNow: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp)
            .testTag("setups_signals_empty"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Rounded.Bolt,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(40.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (hasFilter) {
                "No $filterLabel setup signals right now"
            } else {
                "No setup signals detected yet"
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (hasFilter) {
                "Switch back to All to inspect signals across every setup horizon."
            } else {
                "Closed-candle pattern setups and option-chain snipers appear here automatically while markets are open, and flow straight into Open tracking."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))
        if (hasFilter) {
            OutlinedButton(
                onClick = onClearFilter,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("setups_signals_clear_filter_button")
            ) {
                Text("Show All Tiers")
            }
        } else {
            Button(
                onClick = onScanNow,
                enabled = !isScanning,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("setups_signals_empty_scan_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Scan now",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (isScanning) "Scanning…" else "Scan Now")
            }
        }
    }
}

@Composable
private fun SetupSignalCard(
    item: SetupSignalItem,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onCreateOrder: (InstrumentDetailRoute) -> Unit
) {
    val colors = LocalTradingColors.current
    val sideColor = if (item.isLong) colors.bullish else colors.bearish
    val risk = abs(item.entryPrice - item.stopLoss)
    val rrRatio = if (risk > 0.0) abs(item.target1 - item.entryPrice) / risk else 0.0
    val timeText = remember(item.timestampMillis) { formatSignalTime(item.timestampMillis) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setup_signal_card_${item.id}"),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (item.trackedStatus != null) sideColor.copy(alpha = 0.55f) else colors.border),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Header row: Symbol + Side + Tier + Tracker status
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (item.isLong) Icons.Rounded.TrendingUp else Icons.Rounded.TrendingDown,
                        contentDescription = if (item.isLong) "Long signal" else "Short signal",
                        tint = sideColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = item.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    SignalBadgePill(
                        text = if (item.isLong) "LONG" else "SHORT",
                        containerColor = sideColor.copy(alpha = 0.16f),
                        contentColor = sideColor
                    )
                    SignalBadgePill(
                        text = item.tier.label.uppercase(Locale.US),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }

                if (item.trackedStatus != null) {
                    SignalBadgePill(
                        text = trackedStatusLabel(item.trackedStatus),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    Text(
                        text = "${item.confidenceScore}%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = sideColor
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Subtitle: Pattern title + Timeframe + R:R + Time
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${item.title} · ${item.timeframeLabel} · ${item.segment.label}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (rrRatio > 0.0) {
                            "R:R 1:${String.format(Locale.US, "%.1f", rrRatio)} · $timeText"
                        } else {
                            timeText
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Price levels grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SignalPriceColumn("ENTRY", formatPrice(item.entryPrice), MaterialTheme.colorScheme.onSurface)
                SignalPriceColumn("STOP LOSS", formatPrice(item.stopLoss), colors.bearish)
                SignalPriceColumn("T1", formatPrice(item.target1), colors.bullish)
                SignalPriceColumn("T2", formatPrice(item.target2), colors.bullish)
            }

            // Option-chain confluence & reason line
            item.chainScore?.let { score ->
                Spacer(Modifier.height(8.dp))
                val agreementNote = when (item.chainAgreement) {
                    true -> " · Option chain agrees"
                    false -> " · Option chain disagrees"
                    null -> " · Option chain neutral"
                }
                Text(
                    text = "Chain $score$agreementNote",
                    style = MaterialTheme.typography.labelSmall,
                    color = when (item.chainAgreement) {
                        true -> colors.bullish
                        false -> colors.amber
                        null -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            item.reasons.firstOrNull()?.takeIf { it.isNotBlank() }?.let { reason ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
            Spacer(Modifier.height(8.dp))

            // Actions: Open Chart & Pre-fill Order Ticket
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onOpenChart(item.symbol, item.timeframeName) },
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("setup_signal_chart_${item.id}"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CandlestickChart,
                        contentDescription = "Open chart for ${item.symbol}",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Chart")
                }

                Button(
                    onClick = {
                        val product = when (item.tier) {
                            SetupTier.SCALP, SetupTier.INTRADAY, SetupTier.SNIPER -> "INTRADAY"
                            SetupTier.TRADE, SetupTier.SWING -> "CARRY_FORWARD"
                        }
                        onCreateOrder(
                            InstrumentDetailRoute(
                                symbol = item.symbol,
                                prefillSide = if (item.isLong) OrderSide.BUY.name else OrderSide.SELL.name,
                                prefillEntry = String.format(Locale.US, "%.2f", item.entryPrice),
                                prefillSl = String.format(Locale.US, "%.2f", item.stopLoss),
                                prefillTarget = String.format(Locale.US, "%.2f", item.target1),
                                prefillProduct = product
                            )
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = sideColor),
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("setup_signal_trade_${item.id}"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = "Prepare order for ${item.symbol}",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Create Order")
                }
            }
        }
    }
}

@Composable
private fun SignalBadgePill(
    text: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun SignalPriceColumn(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoPriceSmall,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}

private fun formatPrice(value: Double): String = String.format(Locale.US, "%,.2f", value)

private fun formatSignalTime(timestampMillis: Long): String =
    formatIstTimestamp(timestampMillis)

private fun trackedStatusLabel(status: SetupStatus): String = when (status) {
    SetupStatus.WAITING -> "Armed"
    SetupStatus.ACTIVE -> "In trade"
    SetupStatus.AT_T1 -> "T1 booked"
    SetupStatus.AT_T2 -> "T2 booked"
    else -> status.name
}
