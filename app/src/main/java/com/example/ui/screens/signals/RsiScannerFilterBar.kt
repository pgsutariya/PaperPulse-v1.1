package com.example.ui.screens.signals

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.signal.RsiScannerFilterConfig
import com.example.ui.theme.LocalTradingColors

/**
 * Material 3 RSI filter toggle card shared across the Trade Signal Scanner and Rule Alert Scanner.
 * Filters out overbought (>= upper bound) and oversold (<= lower bound) conditions when enabled,
 * with inline band presets, quick Bypass All toggle, and a Settings button to customize period,
 * OB/OS thresholds, and granular bypass options.
 */
@Composable
fun RsiScannerFilterBar(
    config: RsiScannerFilterConfig,
    filteredCount: Int,
    filteredLabel: String,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectBand: (oversold: Double, overbought: Double) -> Unit,
    onOpenSettings: () -> Unit = {},
    onToggleBypassAll: (Boolean) -> Unit = {},
    testTagPrefix: String = "rsi_scanner_filter",
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val clean = config.sanitized()
    val containerColor = when {
        clean.enabled && clean.bypassAll -> tradingColors.amberContainer.copy(alpha = 0.28f)
        clean.enabled -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        else -> MaterialTheme.colorScheme.surface
    }
    val borderColor = when {
        clean.enabled && clean.bypassAll -> tradingColors.amber.copy(alpha = 0.55f)
        clean.enabled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        else -> tradingColors.border
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_bar")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "RSI overbought and oversold filter",
                        tint = when {
                            clean.enabled && clean.bypassAll -> tradingColors.amber
                            clean.enabled -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "RSI(${clean.period}) Filter",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (clean.enabled) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = when {
                                        clean.bypassAll -> tradingColors.amberContainer
                                        filteredCount > 0 -> tradingColors.amberContainer
                                        else -> MaterialTheme.colorScheme.primaryContainer
                                    }
                                ) {
                                    Text(
                                        text = when {
                                            clean.bypassAll -> "Bypassed All"
                                            filteredCount > 0 -> "$filteredCount $filteredLabel"
                                            else -> "Band ${clean.bandLabel}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = when {
                                            clean.bypassAll || filteredCount > 0 -> tradingColors.amber
                                            else -> MaterialTheme.colorScheme.primary
                                        },
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        val subtitle = when {
                            !clean.enabled ->
                                "Off · Band ${clean.bandLabel} · Tap gear to customize period, bounds & bypass"
                            clean.bypassAll ->
                                "Bypass All active · Passing OB (≥${clean.overboughtThreshold.toInt()}) & OS (≤${clean.oversoldThreshold.toInt()})"
                            clean.activeBypassCount > 0 ->
                                "Skip OB ≥${clean.overboughtThreshold.toInt()} / OS ≤${clean.oversoldThreshold.toInt()} · Bypass: ${clean.activeBypassSummary}"
                            else ->
                                "Hiding overbought (≥${clean.overboughtThreshold.toInt()}) & oversold (≤${clean.oversoldThreshold.toInt()})"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("${testTagPrefix}_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Customize RSI period, thresholds, and bypass options",
                            tint = if (clean.enabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Switch(
                        checked = clean.enabled,
                        onCheckedChange = onToggleEnabled,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .semantics {
                                contentDescription = if (clean.enabled) {
                                    "Disable RSI overbought and oversold filter"
                                } else {
                                    "Enable RSI overbought and oversold filter"
                                }
                            }
                            .testTag("${testTagPrefix}_toggle")
                    )
                }
            }

            AnimatedVisibility(visible = clean.enabled) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = clean.bypassAll,
                        onClick = { onToggleBypassAll(!clean.bypassAll) },
                        label = { Text(if (clean.bypassAll) "Bypass: ON" else "Bypass RSI") },
                        modifier = Modifier.testTag("${testTagPrefix}_bypass_chip"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tradingColors.amberContainer,
                            selectedLabelColor = tradingColors.amber
                        )
                    )
                    RsiScannerFilterConfig.PRESETS.forEach { (label, bounds) ->
                        val (os, ob) = bounds
                        val selected = clean.oversoldThreshold.toInt() == os.toInt() &&
                            clean.overboughtThreshold.toInt() == ob.toInt()
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectBand(os, ob) },
                            label = { Text("RSI $label") },
                            modifier = Modifier.testTag("${testTagPrefix}_band_${os.toInt()}_${ob.toInt()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = onOpenSettings,
                        label = { Text("Custom (${clean.period}, ${clean.bandLabel})") },
                        modifier = Modifier.testTag("${testTagPrefix}_custom_chip")
                    )
                }
            }
        }
    }
}
