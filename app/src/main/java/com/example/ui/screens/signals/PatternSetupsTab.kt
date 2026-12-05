package com.example.ui.screens.signals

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TrendingDown
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.TradeSide
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SegmentBadge
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PatternSetupsTab(
    setups: List<PatternSignal>,
    selectedFilter: PatternType?,
    feedSkippedReason: String?,
    isScanning: Boolean,
    onSelectFilter: (PatternType?) -> Unit,
    onScanClosedBars: () -> Unit,
    onPrepareOrder: (PatternSignal, Boolean) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Advisory-only notice + manual closed-bar scan trigger
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, tradingColors.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("pattern_setups_advisory_banner")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Closed-Bar Pattern Setups (KL • CZC • Block)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = feedSkippedReason
                                ?: "Advisory only — opens pre-filled Order Ticket, never auto-submits.",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (feedSkippedReason != null) {
                                tradingColors.amber
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                TextButton(
                    onClick = onScanClosedBars,
                    enabled = !isScanning,
                    modifier = Modifier.testTag("pattern_setups_scan_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Scan Closed Bars",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(if (isScanning) "Scanning" else "Scan")
                }
            }
        }

        // Pattern Filter dropdown (ALL / KL_STRATEGY / CZC / BLOCK_STRATEGIES)
        PatternFilterDropdown(
            selectedFilter = selectedFilter,
            setups = setups,
            onSelectFilter = onSelectFilter
        )

        val displayed = if (selectedFilter == null) {
            setups
        } else {
            setups.filter { it.patternType == selectedFilter }
        }

        if (displayed.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EmptyStatePanel(
                    icon = Icons.Rounded.AutoGraph,
                    title = "No Closed-Bar Setups Yet",
                    subtitle = "KL 30m, CZC, and 30m Order Block setups appear automatically when live or simulated candles close. Tap Scan to evaluate current closed history."
                )
                Button(
                    onClick = onScanClosedBars,
                    enabled = !isScanning,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("pattern_setups_empty_scan_button")
                ) {
                    Text(if (isScanning) "Scanning..." else "Scan Closed Bars")
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("pattern_setups_list"),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(items = displayed, key = { it.id }) { setup ->
                    PatternSetupCard(
                        setup = setup,
                        onPrepareOrder = onPrepareOrder,
                        onOpenChart = { onOpenChart(setup.symbol, setup.timeframe.name) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PatternFilterDropdown(
    selectedFilter: PatternType?,
    setups: List<PatternSignal>,
    onSelectFilter: (PatternType?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    // Chip labels are derived from the enum so every newly registered detector shows up in the
    // filter automatically instead of needing a hand-edited branch here.
    fun chipNameFor(type: PatternType): String = when (type) {
        PatternType.KL_STRATEGY -> "KL_STRATEGY"
        PatternType.BLOCK -> "BLOCK_STRATEGIES"
        else -> type.shortLabel
    }

    fun displayLabelFor(type: PatternType?): String =
        if (type == null) {
            "ALL (${setups.size})"
        } else {
            "${chipNameFor(type)} (${setups.count { it.patternType == type }})"
        }

    val options: List<Pair<PatternType?, String>> =
        listOf<Pair<PatternType?, String>>(null to "ALL") +
            PatternType.entries.map { it to chipNameFor(it) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pattern_filter_dropdown")
    ) {
        OutlinedTextField(
            value = displayLabelFor(selectedFilter),
            onValueChange = {},
            readOnly = true,
            label = { Text("Pattern Filter") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                .testTag("pattern_filter_dropdown_field")
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { (type, keyLabel) ->
                val count = if (type == null) setups.size else setups.count { it.patternType == type }
                DropdownMenuItem(
                    text = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = keyLabel,
                                fontWeight = if (selectedFilter == type) FontWeight.Bold else FontWeight.Normal
                            )
                            Text(
                                text = "$count",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    onClick = {
                        onSelectFilter(type)
                        expanded = false
                    },
                    modifier = Modifier.testTag("pattern_filter_${keyLabel.lowercase(Locale.US)}")
                )
            }
        }
    }
}

@Composable
private fun PatternSetupCard(
    setup: PatternSignal,
    onPrepareOrder: (PatternSignal, Boolean) -> Unit,
    onOpenChart: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val isLong = setup.side == TradeSide.LONG
    val sideColor = if (isLong) tradingColors.bullish else tradingColors.bearish
    val sideContainer = if (isLong) tradingColors.bullishContainer else tradingColors.bearishContainer
    val istFmt = SimpleDateFormat("dd MMM, hh:mm a", Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("Asia/Kolkata")
    }
    val timeText = "${istFmt.format(Date(setup.signalTimestampMillis))} IST"
    val ageMins = ((System.currentTimeMillis() - setup.signalTimestampMillis) / 60_000L).coerceAtLeast(0L)
    val ageLabel = when {
        ageMins < 1L -> "Just now"
        ageMins < 60L -> "${ageMins}m ago"
        ageMins < 1440L -> "${ageMins / 60L}h ${ageMins % 60L}m ago"
        else -> "${ageMins / 1440L}d ago"
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pattern_setup_card_${setup.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top header: Symbol + Segment + PatternType + Side + Confidence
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
                        text = setup.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    SegmentBadge(setup.segment)
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = "${setup.patternType.shortLabel} • ${setup.timeframe.label}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (setup.isSecondEntry) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = tradingColors.amberContainer
                        ) {
                            Text(
                                text = "2nd Entry",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = tradingColors.amber,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = sideContainer,
                    border = BorderStroke(1.dp, sideColor.copy(alpha = 0.45f))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (isLong) Icons.Rounded.TrendingUp else Icons.Rounded.TrendingDown,
                            contentDescription = null,
                            tint = sideColor,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "${setup.side.name} • ${setup.confidenceScore}%",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = sideColor
                        )
                    }
                }
            }

            // Prominent Setup Timestamp & Age Pill
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pattern_setup_time_${setup.id}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Setup Time: $timeText",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = ageLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // Price Ladder: Entry, Micro SL, Target 1, Target 2
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SetupMetricCell("Entry", fmtPrice(setup.entryPrice), MaterialTheme.colorScheme.onSurface)
                SetupMetricCell("Micro SL", fmtPrice(setup.stopLoss), tradingColors.bearish)
                SetupMetricCell("Target 1", fmtPrice(setup.target1), tradingColors.bullish)
                SetupMetricCell("Target 2", fmtPrice(setup.target2), tradingColors.bullish)
            }

            // Zone summary & closed bar timestamp
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val zoneLabel = setup.zone?.let { z ->
                    "${z.label}: ${fmtPrice(z.low)} – ${fmtPrice(z.high)}"
                } ?: "Risk ${String.format(Locale.US, "%.2f", setup.riskPercent)}%"
                Text(
                    text = zoneLabel,
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (setup.reasons.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    setup.reasons.take(2).forEach { reason ->
                        Text(
                            text = "• $reason",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            HorizontalDivider(color = tradingColors.border)

            // Advisory action row: Chart + Pre-fill Order Ticket (T1 / T2) — never auto-submits
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onOpenChart,
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("setup_open_chart_${setup.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = "Open Chart",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                    Text("Chart", maxLines = 1)
                }
                Button(
                    onClick = { onPrepareOrder(setup, false) },
                    colors = ButtonDefaults.buttonColors(containerColor = sideColor),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("setup_prefill_t1_${setup.id}")
                ) {
                    Text(
                        text = "Ticket (T1)",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { onPrepareOrder(setup, true) },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("setup_prefill_t2_${setup.id}")
                ) {
                    Text("T2", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SetupMetricCell(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color
) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoPriceMedium,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}

private fun fmtPrice(value: Double): String =
    if (value >= 100.0) String.format(Locale.US, "%.2f", value)
    else String.format(Locale.US, "%.4f", value)
