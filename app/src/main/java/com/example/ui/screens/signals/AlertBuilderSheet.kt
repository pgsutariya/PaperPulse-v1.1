package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.alerts.AlertAction
import com.example.domain.alerts.AlertCondition
import com.example.domain.alerts.AlertConditionEvaluator
import com.example.domain.alerts.AlertRule
import com.example.domain.alerts.AlertScannerEngine
import com.example.domain.alerts.CrossDirection
import com.example.domain.alerts.IndicatorRef
import com.example.domain.alerts.IndicatorType
import com.example.domain.alerts.Op
import com.example.domain.alerts.ScanScope
import com.example.domain.alerts.ZoneEntrySide
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.pattern.PatternType
import com.example.domain.signal.Timeframe
import com.example.ui.theme.LocalTradingColors
import java.math.BigDecimal
import java.util.Locale
import java.util.UUID

private enum class ConditionKind(val label: String) {
    INDICATOR_CROSS("Indicator Cross"),
    INDICATOR_THRESHOLD("Indicator Threshold"),
    DELTA_THRESHOLD("Delta Threshold"),
    PRICE_CROSS("Price Cross"),
    PATTERN("Pattern Detected"),
    ZONE_ENTRY("D/S Zone Entry"),
    CUSTOM_DSL("Custom DSL")
}

private enum class ScopeKind(val label: String) {
    WATCHLIST("Watchlist"),
    ALL("All Instruments"),
    SPECIFIC("Specific Symbols")
}

private val BUILDER_TIMEFRAMES = listOf(
    Timeframe.M1,
    Timeframe.M5,
    Timeframe.M15,
    Timeframe.M30,
    Timeframe.H1,
    Timeframe.H4,
    Timeframe.D1
)

private val BUILDER_INDICATORS = listOf(
    IndicatorType.CLOSE,
    IndicatorType.EMA,
    IndicatorType.SMA,
    IndicatorType.RSI,
    IndicatorType.MACD,
    IndicatorType.MACD_SIGNAL,
    IndicatorType.ATR,
    IndicatorType.VWAP,
    IndicatorType.VOLUME
)

/**
 * Material 3 declarative Alert Rule Builder bottom sheet.
 *
 * Supports all 7 [AlertCondition] types, scope selection, timeframe selection, and config-only
 * actions (In-App Notification, Scanner Signal, and OpenAlgo-compatible HTTP POST webhook).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertBuilderSheet(
    realDeltaSegments: Set<MarketSegment>,
    availableSymbolsBySegment: Map<String, MarketSegment>,
    onSaveRule: (AlertRule) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = LocalTradingColors.current

    var ruleName by remember { mutableStateOf("") }
    var conditionKind by remember { mutableStateOf(ConditionKind.INDICATOR_THRESHOLD) }
    var ind1Type by remember { mutableStateOf(IndicatorType.RSI) }
    var ind1Period by remember { mutableStateOf("14") }
    var ind2Type by remember { mutableStateOf(IndicatorType.EMA) }
    var ind2Period by remember { mutableStateOf("21") }
    var selectedOp by remember { mutableStateOf(Op.GT) }
    var crossDirection by remember { mutableStateOf(CrossDirection.ABOVE) }
    var thresholdText by remember { mutableStateOf("70") }
    var selectedPattern by remember { mutableStateOf(PatternType.BLOCK) }
    var customExpression by remember { mutableStateOf("RSI(14) > 65 AND CLOSE > EMA(20)") }
    var zoneSide by remember { mutableStateOf(ZoneEntrySide.ANY) }
    var zoneMinScore by remember { mutableStateOf("5") }

    var timeframe by remember { mutableStateOf(Timeframe.M5) }
    var scopeKind by remember { mutableStateOf(ScopeKind.WATCHLIST) }
    var specificSymbolsText by remember { mutableStateOf("BTCUSDT") }

    var enableInApp by remember { mutableStateOf(true) }
    var enableSignal by remember { mutableStateOf(true) }
    var signalSide by remember { mutableStateOf(OrderSide.BUY) }
    var enableWebhook by remember { mutableStateOf(false) }
    var webhookUrl by remember { mutableStateOf("") }
    var webhookStrategy by remember { mutableStateOf("") }
    var webhookActionSide by remember { mutableStateOf("BUY") }
    var webhookProduct by remember { mutableStateOf("MIS") }
    var webhookQty by remember { mutableStateOf("1") }

    var validationError by remember { mutableStateOf<String?>(null) }

    val deltaEligibleLabel = if (realDeltaSegments.isEmpty()) {
        "No active real-delta feed (enable Crypto Binance Live)"
    } else {
        "Active on: ${realDeltaSegments.joinToString(", ") { it.label }}"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("alert_builder_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Create Alert & Scanner Rule",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = ruleName,
                onValueChange = { ruleName = it; validationError = null },
                label = { Text("Rule Name") },
                placeholder = { Text("e.g., RSI Momentum Breakout") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("alert_builder_name_input")
            )

            // Condition Type selector
            Text("Condition", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ConditionKind.entries.forEach { kind ->
                    FilterChip(
                        selected = conditionKind == kind,
                        onClick = { conditionKind = kind; validationError = null },
                        label = { Text(kind.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("alert_builder_kind_${kind.name.lowercase(Locale.US)}")
                    )
                }
            }

            // Dynamic condition parameter controls
            when (conditionKind) {
                ConditionKind.INDICATOR_CROSS -> {
                    IndicatorPickerRow("Indicator 1", ind1Type, ind1Period, { ind1Type = it; ind1Period = it.defaultPeriod.toString() }, { ind1Period = it })
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CrossDirection.entries.forEach { dir ->
                            FilterChip(
                                selected = crossDirection == dir,
                                onClick = { crossDirection = dir },
                                label = { Text(dir.label) }
                            )
                        }
                    }
                    IndicatorPickerRow("Indicator 2", ind2Type, ind2Period, { ind2Type = it; ind2Period = it.defaultPeriod.toString() }, { ind2Period = it })
                }

                ConditionKind.INDICATOR_THRESHOLD -> {
                    IndicatorPickerRow("Indicator", ind1Type, ind1Period, { ind1Type = it; ind1Period = it.defaultPeriod.toString() }, { ind1Period = it })
                    OperatorRow(selectedOp) { selectedOp = it }
                    OutlinedTextField(
                        value = thresholdText,
                        onValueChange = { thresholdText = it; validationError = null },
                        label = { Text("Threshold Value") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("alert_builder_threshold_input")
                    )
                }

                ConditionKind.DELTA_THRESHOLD -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.amber.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("alert_builder_delta_gate_notice")
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(Icons.Rounded.Info, contentDescription = "Delta feed requirement", tint = colors.amber)
                            Column {
                                Text(
                                    text = "Real Delta Feed Required",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Delta alerts run only on segments with real exchange delta (Crypto via Binance, or Indian segments once depth is upgraded). $deltaEligibleLabel.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    OperatorRow(selectedOp) { selectedOp = it }
                    OutlinedTextField(
                        value = thresholdText,
                        onValueChange = { thresholdText = it; validationError = null },
                        label = { Text("Delta Volume Threshold") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("alert_builder_delta_input")
                    )
                }

                ConditionKind.PRICE_CROSS -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CrossDirection.entries.forEach { dir ->
                            FilterChip(
                                selected = crossDirection == dir,
                                onClick = { crossDirection = dir },
                                label = { Text(dir.label) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = thresholdText,
                        onValueChange = { thresholdText = it; validationError = null },
                        label = { Text("Price Level") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("alert_builder_price_input")
                    )
                }

                ConditionKind.PATTERN -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PatternType.entries.forEach { pat ->
                            FilterChip(
                                selected = selectedPattern == pat,
                                onClick = { selectedPattern = pat },
                                label = { Text(pat.displayName) }
                            )
                        }
                    }
                }

                ConditionKind.ZONE_ENTRY -> {
                    Text(
                        "Fires when a closed candle's body reaches the proximal line of a fresh or once-tested zone. " +
                            "Needs real exchange history on the chosen timeframe.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(ZoneEntrySide.DEMAND to "Demand", ZoneEntrySide.SUPPLY to "Supply", ZoneEntrySide.ANY to "Either").forEach { (side, label) ->
                            FilterChip(
                                selected = zoneSide == side,
                                onClick = { zoneSide = side },
                                label = { Text(label) },
                                modifier = Modifier.testTag("alert_builder_zone_${side.name.lowercase(Locale.US)}")
                            )
                        }
                    }
                    OutlinedTextField(
                        value = zoneMinScore,
                        onValueChange = { zoneMinScore = it; validationError = null },
                        label = { Text("Minimum zone score (0–7)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("alert_builder_zone_min_score")
                    )
                }

                ConditionKind.CUSTOM_DSL -> {
                    OutlinedTextField(
                        value = customExpression,
                        onValueChange = { customExpression = it; validationError = null },
                        label = { Text("Declarative Expression (AND / OR)") },
                        supportingText = {
                            Text("Examples: RSI(14) > 70 AND CLOSE > EMA(20)  |  EMA(9) CROSSES_ABOVE EMA(21)")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("alert_builder_custom_dsl_input")
                    )
                }
            }

            HorizontalDivider(color = colors.border)

            // Timeframe & Scan Scope
            Text("Timeframe & Scan Scope", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BUILDER_TIMEFRAMES.forEach { tf ->
                    FilterChip(
                        selected = timeframe == tf,
                        onClick = { timeframe = tf },
                        label = { Text(tf.label) }
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ScopeKind.entries.forEach { sk ->
                    FilterChip(
                        selected = scopeKind == sk,
                        onClick = { scopeKind = sk; validationError = null },
                        label = { Text(sk.label) },
                        modifier = Modifier.testTag("alert_builder_scope_${sk.name.lowercase(Locale.US)}")
                    )
                }
            }
            if (scopeKind == ScopeKind.SPECIFIC) {
                OutlinedTextField(
                    value = specificSymbolsText,
                    onValueChange = { specificSymbolsText = it; validationError = null },
                    label = { Text("Symbols (comma separated)") },
                    placeholder = { Text("RELIANCE, BTCUSDT, NIFTY") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("alert_builder_symbols_input")
                )
            }

            HorizontalDivider(color = colors.border)

            // Actions (In-App, Signal, Config-Only OpenAlgo Webhook)
            Text("Actions", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = enableInApp, onCheckedChange = { enableInApp = it })
                Text("In-App Alert & History Log", style = MaterialTheme.typography.bodyMedium)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(checked = enableSignal, onCheckedChange = { enableSignal = it })
                Text("Scanner Signal", style = MaterialTheme.typography.bodyMedium)
                if (enableSignal) {
                    FilterChip(
                        selected = signalSide == OrderSide.BUY,
                        onClick = { signalSide = OrderSide.BUY },
                        label = { Text("BUY") }
                    )
                    FilterChip(
                        selected = signalSide == OrderSide.SELL,
                        onClick = { signalSide = OrderSide.SELL },
                        label = { Text("SELL") }
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = enableWebhook,
                    onCheckedChange = { enableWebhook = it },
                    modifier = Modifier.testTag("alert_builder_webhook_checkbox")
                )
                Text("OpenAlgo Webhook (HTTP POST JSON)", style = MaterialTheme.typography.bodyMedium)
            }
            if (enableWebhook) {
                OutlinedTextField(
                    value = webhookUrl,
                    onValueChange = { webhookUrl = it; validationError = null },
                    label = { Text("Webhook URL (https://...)") },
                    placeholder = { Text("https://your-openalgo-host/api/v1/placeorder") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("alert_builder_webhook_url_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = webhookStrategy,
                        onValueChange = { webhookStrategy = it },
                        label = { Text("Strategy") },
                        placeholder = { Text("RuVaiRa Fintech") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = webhookQty,
                        onValueChange = { webhookQty = it },
                        label = { Text("Qty") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(0.5f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("BUY", "SELL").forEach { sideOpt ->
                        FilterChip(
                            selected = webhookActionSide == sideOpt,
                            onClick = { webhookActionSide = sideOpt },
                            label = { Text(sideOpt) }
                        )
                    }
                    listOf("MIS", "CNC", "NRML").forEach { prodOpt ->
                        FilterChip(
                            selected = webhookProduct == prodOpt,
                            onClick = { webhookProduct = prodOpt },
                            label = { Text(prodOpt) }
                        )
                    }
                }
            }

            if (validationError != null) {
                Text(
                    text = validationError!!,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("alert_builder_error_text")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        val condition = buildCondition(
                            kind = conditionKind,
                            ind1 = IndicatorRef(ind1Type, ind1Period.toIntOrNull()?.coerceIn(1, 200) ?: ind1Type.defaultPeriod),
                            ind2 = IndicatorRef(ind2Type, ind2Period.toIntOrNull()?.coerceIn(1, 200) ?: ind2Type.defaultPeriod),
                            op = selectedOp,
                            direction = crossDirection,
                            thresholdText = thresholdText,
                            pattern = selectedPattern,
                            customExpression = customExpression,
                            zoneSide = zoneSide,
                            zoneMinScore = zoneMinScore
                        ).getOrElse { err ->
                            validationError = err.message
                            return@Button
                        }

                        val scope = when (scopeKind) {
                            ScopeKind.WATCHLIST -> ScanScope.Watchlist
                            ScopeKind.ALL -> ScanScope.All
                            ScopeKind.SPECIFIC -> {
                                val parsed = specificSymbolsText
                                    .split(",")
                                    .map { it.trim().uppercase(Locale.US) }
                                    .filter { it.isNotEmpty() }
                                    .toSet()
                                if (parsed.isEmpty()) {
                                    validationError = "Enter at least one symbol for Specific scope."
                                    return@Button
                                }
                                ScanScope.SpecificInstruments(parsed)
                            }
                        }

                        if (condition.requiresRealDelta && scope is ScanScope.SpecificInstruments) {
                            val hasAnyDeltaTarget = scope.symbols.any { sym ->
                                val seg = availableSymbolsBySegment[sym]
                                seg == null || seg in realDeltaSegments
                            }
                            if (!hasAnyDeltaTarget) {
                                validationError =
                                    "Delta alerts require a segment with real delta (Crypto via Binance or upgraded L2/L3 depth)."
                                return@Button
                            }
                        }

                        val actions = buildList {
                            if (enableInApp) add(AlertAction.InAppNotification(ruleName.trim()))
                            if (enableSignal) add(AlertAction.EmitSignal(signalSide))
                            if (enableWebhook) {
                                if (!AlertScannerEngine.isValidWebhookUrl(webhookUrl)) {
                                    validationError = "Webhook URL must start with http:// or https://."
                                    return@Button
                                }
                                add(
                                    AlertAction.Webhook(
                                        url = webhookUrl.trim(),
                                        strategyName = webhookStrategy.trim().ifBlank { ruleName.trim().ifBlank { "RuVaiRa Fintech" } },
                                        actionSide = webhookActionSide,
                                        product = webhookProduct,
                                        quantity = webhookQty.toIntOrNull()?.coerceAtLeast(1) ?: 1
                                    )
                                )
                            }
                        }
                        if (actions.isEmpty()) {
                            validationError = "Select at least one action."
                            return@Button
                        }

                        val finalName = ruleName.trim().ifBlank { condition.describe() }
                        onSaveRule(
                            AlertRule(
                                id = UUID.randomUUID().toString(),
                                name = finalName,
                                condition = condition,
                                actions = actions,
                                scanScope = scope,
                                isEnabled = true,
                                timeframe = timeframe,
                                createdAtMillis = System.currentTimeMillis()
                            )
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("alert_builder_save_button")
                ) {
                    Text("Save Rule")
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun IndicatorPickerRow(
    label: String,
    selected: IndicatorType,
    periodText: String,
    onSelect: (IndicatorType) -> Unit,
    onPeriodChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BUILDER_INDICATORS.forEach { ind ->
                FilterChip(
                    selected = selected == ind,
                    onClick = { onSelect(ind) },
                    label = { Text(ind.label, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }
        if (selected.usesPeriod) {
            OutlinedTextField(
                value = periodText,
                onValueChange = onPeriodChange,
                label = { Text("${selected.label} Period") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun OperatorRow(selected: Op, onSelect: (Op) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Op.entries.forEach { op ->
            FilterChip(
                selected = selected == op,
                onClick = { onSelect(op) },
                label = { Text("${op.symbol} ${op.label}", style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
}

private fun buildCondition(
    kind: ConditionKind,
    ind1: IndicatorRef,
    ind2: IndicatorRef,
    op: Op,
    direction: CrossDirection,
    thresholdText: String,
    pattern: PatternType,
    customExpression: String,
    zoneSide: ZoneEntrySide = ZoneEntrySide.ANY,
    zoneMinScore: String = "5"
): Result<AlertCondition> = when (kind) {
    ConditionKind.INDICATOR_CROSS -> Result.success(AlertCondition.IndicatorCross(ind1, ind2, direction))
    ConditionKind.INDICATOR_THRESHOLD -> {
        val bd = thresholdText.trim().toBigDecimalOrNull()
            ?: return Result.failure(IllegalArgumentException("Enter a valid numeric threshold."))
        Result.success(AlertCondition.IndicatorThreshold(ind1, op, bd))
    }
    ConditionKind.DELTA_THRESHOLD -> {
        val bd = thresholdText.trim().toBigDecimalOrNull()
            ?: return Result.failure(IllegalArgumentException("Enter a valid delta threshold."))
        Result.success(AlertCondition.DeltaThreshold(op, bd))
    }
    ConditionKind.PRICE_CROSS -> {
        val bd = thresholdText.trim().toBigDecimalOrNull()
            ?: return Result.failure(IllegalArgumentException("Enter a valid price level."))
        if (bd <= BigDecimal.ZERO) return Result.failure(IllegalArgumentException("Price level must be > 0."))
        Result.success(AlertCondition.PriceCross(bd, direction))
    }
    ConditionKind.PATTERN -> Result.success(AlertCondition.PatternDetected(pattern))
    ConditionKind.ZONE_ENTRY -> {
        val score = zoneMinScore.trim().toDoubleOrNull()
        if (score == null || score < 0.0 || score > 7.0) {
            Result.failure(IllegalArgumentException("Minimum zone score must be between 0 and 7."))
        } else {
            Result.success(AlertCondition.ZoneEntry(zoneSide, score))
        }
    }
    ConditionKind.CUSTOM_DSL -> {
        AlertConditionEvaluator.validateCustomExpression(customExpression).map {
            AlertCondition.Custom(customExpression.trim())
        }
    }
}
