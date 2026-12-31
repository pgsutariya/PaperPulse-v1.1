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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.alerts.AlertAction
import com.example.domain.alerts.AlertEvent
import com.example.domain.alerts.AlertRule
import com.example.domain.alerts.ScannerFeedGateStatus
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.signal.RsiScannerFilterConfig
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SegmentBadge
import com.example.ui.theme.LocalTradingColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SCANNER_IST: ZoneId = ZoneId.of("Asia/Kolkata")
private val ALERT_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH)

private enum class ScannerSubView(val label: String) {
    SCANNER("Scanner & Rules"),
    HISTORY("Alert History")
}

data class AlertScannerUiState(
    val rules: List<AlertRule> = emptyList(),
    val events: List<AlertEvent> = emptyList(),
    val segmentGateStatuses: Map<MarketSegment, ScannerFeedGateStatus> = emptyMap(),
    val realDeltaSegments: Set<MarketSegment> = emptySet(),
    val availableSymbolsBySegment: Map<String, MarketSegment> = emptyMap(),
    val lastSkippedReason: String? = null,
    val isScanning: Boolean = false,
    val rsiFilterConfig: RsiScannerFilterConfig = RsiScannerFilterConfig(),
    val rsiFilteredCount: Int = 0
)

/**
 * Phase 3 **Scanner** tab rendered inside [SignalsScreen].
 *
 * Surfaces:
 * - Multi-feed safety gate status (paused on `FEED_LOST` or `DELAYED` segments)
 * - Live Scanner hits with pre-filled "Create Order" CTA
 * - Declarative Alert Rules with enable/disable toggles & Alert Builder sheet
 * - Chronological Room-persisted Alert History (`AlertEventEntity`)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertScannerTab(
    state: AlertScannerUiState,
    onScanNow: () -> Unit,
    onSaveRule: (AlertRule) -> Unit,
    onToggleRule: (ruleId: String, enabled: Boolean) -> Unit,
    onDeleteRule: (ruleId: String) -> Unit,
    onClearHistory: () -> Unit,
    onCreateOrderFromEvent: (AlertEvent) -> Unit,
    onToggleRsiFilter: (Boolean) -> Unit = {},
    onSelectRsiBand: (Double, Double) -> Unit = { _, _ -> },
    onOpenRsiSettings: () -> Unit = {},
    onToggleRsiBypassAll: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(bottom = 24.dp),
    headerContent: LazyListScope.() -> Unit = {}
) {
    val colors = LocalTradingColors.current
    var subView by rememberSaveable { mutableStateOf(ScannerSubView.SCANNER) }
    var showBuilder by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("alert_scanner_tab"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        headerContent()

        // Multi-feed safety gate strip
        item(key = "scanner_feed_gate") {
            ScannerFeedGateBanner(
                statuses = state.segmentGateStatuses,
                lastSkippedReason = state.lastSkippedReason
            )
        }

        // RSI Overbought / Oversold Scanner Filter Toggle
        item(key = "scanner_rsi_bar") {
            RsiScannerFilterBar(
                config = state.rsiFilterConfig,
                filteredCount = state.rsiFilteredCount,
                filteredLabel = "OB/OS bars skipped",
                onToggleEnabled = onToggleRsiFilter,
                onSelectBand = onSelectRsiBand,
                onOpenSettings = onOpenRsiSettings,
                onToggleBypassAll = onToggleRsiBypassAll,
                testTagPrefix = "alert_scanner_rsi"
            )
        }

        // Sub-view switcher (Scanner & Rules vs Alert History)
        item(key = "scanner_subview_switcher") {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ScannerSubView.entries.forEachIndexed { idx, option ->
                    val count = if (option == ScannerSubView.SCANNER) state.rules.size else state.events.size
                    SegmentedButton(
                        selected = subView == option,
                        onClick = { subView = option },
                        shape = SegmentedButtonDefaults.itemShape(idx, ScannerSubView.entries.size),
                        modifier = Modifier.testTag("scanner_subtab_${option.name.lowercase(Locale.US)}")
                    ) {
                        Text("${option.label} ($count)", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        // Action strip
        item(key = "scanner_action_strip") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { showBuilder = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("scanner_new_rule_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "New Alert Rule")
                    Text(" New Alert Rule")
                }
                OutlinedButton(
                    onClick = onScanNow,
                    enabled = !state.isScanning && state.rules.any { it.isEnabled },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("scanner_run_now_button")
                ) {
                    Icon(Icons.Rounded.Radar, contentDescription = "Run Scanner")
                    Text(if (state.isScanning) " Scanning…" else " Scan Now")
                }
            }
        }

        when (subView) {
            ScannerSubView.SCANNER -> {
                item(key = "scanner_hits_header") {
                    Text(
                        text = "Triggered Matches (${state.events.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (state.events.isEmpty()) {
                    item(key = "scanner_hits_empty") {
                        EmptyStatePanel(
                            icon = Icons.Rounded.Radar,
                            title = "No triggered scanner matches yet",
                            subtitle = "Create an alert rule above and tap Scan Now, or wait for the next closed candle from eligible live/simulated feeds."
                        )
                    }
                } else {
                    items(state.events.take(20), key = { "hit_${it.id}" }) { event ->
                        ScannerMatchCard(
                            event = event,
                            onCreateOrder = { onCreateOrderFromEvent(event) }
                        )
                    }
                }

                item(key = "scanner_rules_header") {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Active & Saved Rules (${state.rules.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (state.rules.isEmpty()) {
                    item(key = "scanner_rules_empty") {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No alert rules configured yet. Tap \"New Alert Rule\" to create indicator, price, pattern, delta, or custom DSL rules.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                } else {
                    items(state.rules, key = { "rule_${it.id}" }) { rule ->
                        AlertRuleCard(
                            rule = rule,
                            onToggle = { enabled -> onToggleRule(rule.id, enabled) },
                            onDelete = { onDeleteRule(rule.id) }
                        )
                    }
                }
            }

            ScannerSubView.HISTORY -> {
                item(key = "scanner_history_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Chronological Alert History",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        if (state.events.isNotEmpty()) {
                            TextButton(
                                onClick = onClearHistory,
                                modifier = Modifier.testTag("scanner_clear_history_button")
                            ) {
                                Text("Clear History")
                            }
                        }
                    }
                }

                if (state.events.isEmpty()) {
                    item(key = "scanner_history_empty") {
                        EmptyStatePanel(
                            icon = Icons.Rounded.History,
                            title = "Alert history is empty",
                            subtitle = "Triggered alerts persist automatically in Room with their exact condition snapshot and timestamp."
                        )
                    }
                } else {
                    items(state.events, key = { "hist_${it.id}" }) { event ->
                        ScannerMatchCard(
                            event = event,
                            onCreateOrder = { onCreateOrderFromEvent(event) }
                        )
                    }
                }
            }
        }
    }

    if (showBuilder) {
        AlertBuilderSheet(
            realDeltaSegments = state.realDeltaSegments,
            availableSymbolsBySegment = state.availableSymbolsBySegment,
            onSaveRule = { rule ->
                onSaveRule(rule)
                showBuilder = false
            },
            onDismiss = { showBuilder = false }
        )
    }
}

@Composable
private fun ScannerFeedGateBanner(
    statuses: Map<MarketSegment, ScannerFeedGateStatus>,
    lastSkippedReason: String?
) {
    val colors = LocalTradingColors.current
    val paused = statuses.filterValues { it != ScannerFeedGateStatus.ELIGIBLE }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (paused.isEmpty()) MaterialTheme.colorScheme.surface else colors.amber.copy(alpha = 0.10f),
        border = BorderStroke(
            1.dp,
            if (paused.isEmpty()) colors.border else colors.amber.copy(alpha = 0.45f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("scanner_feed_gate_banner")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = if (paused.isEmpty()) Icons.Rounded.NotificationsActive else Icons.Rounded.WarningAmber,
                    contentDescription = "Scanner feed safety gate",
                    tint = if (paused.isEmpty()) colors.bullish else colors.amber
                )
                Text(
                    text = if (paused.isEmpty()) {
                        "Multi-Feed Safety Gate: All segments eligible"
                    } else {
                        "Safety Gate Active: Paused on ${paused.size} delayed/lost segment(s)"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            if (paused.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    paused.forEach { (seg, gate) ->
                        Text(
                            text = "${seg.label}: ${gate.name.replace('_', ' ')}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.amber
                        )
                    }
                }
            }
            if (!lastSkippedReason.isNullOrBlank()) {
                Text(
                    text = lastSkippedReason,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ScannerMatchCard(
    event: AlertEvent,
    onCreateOrder: () -> Unit
) {
    val colors = LocalTradingColors.current
    val sideColor = if (event.suggestedSide == OrderSide.BUY) colors.bullish else colors.bearish
    val triggerTime = Instant.ofEpochMilli(event.triggeredAtMillis).atZone(SCANNER_IST).format(ALERT_TIME_FMT)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("scanner_match_card_${event.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = event.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    SegmentBadge(event.segment)
                    Text(
                        text = event.timeframe.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = "${event.segment.currencySymbol}${event.triggeredPrice.toPlainString()}",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = sideColor
                )
            }

            Text(
                text = event.ruleName,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = event.conditionSnapshot,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "$triggerTime IST",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!event.webhookStatus.isNullOrBlank()) {
                        Text(
                            text = "Webhook: ${event.webhookStatus}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Button(
                    onClick = onCreateOrder,
                    modifier = Modifier.testTag("scanner_create_order_${event.id}")
                ) {
                    Text("Create Order (${event.suggestedSide.name})")
                }
            }
        }
    }
}

@Composable
private fun AlertRuleCard(
    rule: AlertRule,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalTradingColors.current
    val hasWebhook = rule.actions.any { it is AlertAction.Webhook }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("alert_rule_card_${rule.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = rule.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${rule.timeframe.label} • ${rule.condition.describe()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val extras = buildList {
                    add("Scope: ${rule.scanScope.label()}")
                    if (rule.condition.requiresRealDelta) add("Real Delta Only")
                    if (hasWebhook) add("Webhook POST")
                }.joinToString(" • ")
                Text(
                    text = extras,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (rule.condition.requiresRealDelta) colors.amber else MaterialTheme.colorScheme.primary
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = rule.isEnabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("alert_rule_switch_${rule.id}")
                )
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("alert_rule_delete_${rule.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete alert rule"
                    )
                }
            }
        }
    }
}
