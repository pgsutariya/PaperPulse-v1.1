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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.signal.RsiScannerFilterConfig
import com.example.ui.theme.LocalTradingColors

/**
 * Interactive Material 3 settings sheet for customizing the signal scanner's RSI period,
 * overbought/oversold thresholds, and RSI bypass rules.
 */
@Composable
fun RsiSettingsSheetContent(
    currentConfig: RsiScannerFilterConfig,
    onApply: (RsiScannerFilterConfig) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val initial = currentConfig.sanitized()

    var enabled by remember(initial) { mutableStateOf(initial.enabled) }
    var periodText by remember(initial) { mutableStateOf(initial.period.toString()) }
    var oversoldText by remember(initial) { mutableStateOf(initial.oversoldThreshold.toInt().toString()) }
    var overboughtText by remember(initial) { mutableStateOf(initial.overboughtThreshold.toInt().toString()) }
    var bypassAll by remember(initial) { mutableStateOf(initial.bypassAll) }
    var bypassHighConfidence by remember(initial) { mutableStateOf(initial.bypassHighConfidence) }
    var bypassMeanReversion by remember(initial) { mutableStateOf(initial.bypassMeanReversionStrategies) }
    var bypassExplicitRsiRules by remember(initial) { mutableStateOf(initial.bypassExplicitRsiRules) }
    var bypassSymbolsText by remember(initial) {
        mutableStateOf(initial.bypassSymbols.sorted().joinToString(", "))
    }

    val parsedPeriod = periodText.toIntOrNull()
    val parsedOversold = oversoldText.toDoubleOrNull()
    val parsedOverbought = overboughtText.toDoubleOrNull()

    val validationError = when {
        parsedPeriod == null || parsedPeriod !in RsiScannerFilterConfig.MIN_PERIOD..RsiScannerFilterConfig.MAX_PERIOD ->
            "RSI Period must be between ${RsiScannerFilterConfig.MIN_PERIOD} and ${RsiScannerFilterConfig.MAX_PERIOD}."
        parsedOversold == null || parsedOversold !in RsiScannerFilterConfig.MIN_OVERSOLD..RsiScannerFilterConfig.MAX_OVERSOLD ->
            "Oversold threshold must be between ${RsiScannerFilterConfig.MIN_OVERSOLD.toInt()} and ${RsiScannerFilterConfig.MAX_OVERSOLD.toInt()}."
        parsedOverbought == null || parsedOverbought !in RsiScannerFilterConfig.MIN_OVERBOUGHT..RsiScannerFilterConfig.MAX_OVERBOUGHT ->
            "Overbought threshold must be between ${RsiScannerFilterConfig.MIN_OVERBOUGHT.toInt()} and ${RsiScannerFilterConfig.MAX_OVERBOUGHT.toInt()}."
        parsedOverbought <= parsedOversold + 4.9 ->
            "Overbought threshold must be at least 5 points above Oversold."
        else -> null
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp)
            .testTag("rsi_settings_sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header + Reset
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "RSI filter settings",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Column {
                    Text(
                        text = "RSI Scanner Settings & Bypass",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Customize RSI period, OB/OS band & bypass rules",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            TextButton(
                onClick = {
                    val def = RsiScannerFilterConfig.DEFAULT
                    enabled = def.enabled
                    periodText = def.period.toString()
                    oversoldText = def.oversoldThreshold.toInt().toString()
                    overboughtText = def.overboughtThreshold.toInt().toString()
                    bypassAll = def.bypassAll
                    bypassHighConfidence = def.bypassHighConfidence
                    bypassMeanReversion = def.bypassMeanReversionStrategies
                    bypassExplicitRsiRules = def.bypassExplicitRsiRules
                    bypassSymbolsText = ""
                },
                modifier = Modifier.testTag("rsi_settings_reset_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.RestartAlt,
                    contentDescription = "Reset RSI defaults",
                    modifier = Modifier.size(16.dp)
                )
                Text(" Reset")
            }
        }

        // Master Enable Toggle
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (enabled) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
            border = BorderStroke(
                1.dp,
                if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else tradingColors.border
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "Enable RSI Filter (Skip OB/OS)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Filter out overbought & oversold signals across Signal & Alert Scanners",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .semantics { contentDescription = "Toggle RSI overbought and oversold filter" }
                        .testTag("rsi_settings_enable_switch")
                )
            }
        }

        // Period & OB/OS Threshold Inputs
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, tradingColors.border)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "RSI PARAMETERS",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = periodText,
                        onValueChange = { raw -> periodText = raw.filter { it.isDigit() }.take(2) },
                        label = { Text("RSI Period (2–50)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("rsi_period_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        RsiScannerFilterConfig.PERIOD_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = parsedPeriod == preset,
                                onClick = { periodText = preset.toString() },
                                label = { Text("$preset") },
                                modifier = Modifier.testTag("rsi_period_preset_$preset"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                )
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = oversoldText,
                        onValueChange = { raw -> oversoldText = raw.filter { it.isDigit() }.take(2) },
                        label = { Text("Oversold ≤ (5–45)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("rsi_oversold_input")
                    )
                    OutlinedTextField(
                        value = overboughtText,
                        onValueChange = { raw -> overboughtText = raw.filter { it.isDigit() }.take(2) },
                        label = { Text("Overbought ≥ (55–95)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("rsi_overbought_input")
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Presets:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    RsiScannerFilterConfig.PRESETS.forEach { (label, bounds) ->
                        val (os, ob) = bounds
                        val selected = parsedOversold?.toInt() == os.toInt() && parsedOverbought?.toInt() == ob.toInt()
                        FilterChip(
                            selected = selected,
                            onClick = {
                                oversoldText = os.toInt().toString()
                                overboughtText = ob.toInt().toString()
                            },
                            label = { Text(label) },
                            modifier = Modifier.testTag("rsi_settings_band_${os.toInt()}_${ob.toInt()}")
                        )
                    }
                }

                if (validationError != null) {
                    Text(
                        text = validationError,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("rsi_settings_error")
                    )
                }
            }
        }

        // Bypass RSI Options
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, tradingColors.border)
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "RSI BYPASS OPTIONS",
                    style = MaterialTheme.typography.labelLarge,
                    color = tradingColors.amber,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Allow selected signals or alert rules to pass through even when RSI is overbought or oversold.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                RsiBypassToggleRow(
                    title = "Bypass All (Temporary Pass-Through)",
                    subtitle = "Pass all OB/OS signals while keeping your custom RSI period & band saved",
                    checked = bypassAll,
                    onCheckedChange = { bypassAll = it },
                    testTag = "rsi_bypass_all_switch"
                )
                HorizontalDivider(color = tradingColors.border.copy(alpha = 0.6f))
                RsiBypassToggleRow(
                    title = "Bypass High-Confidence & Sniper Signals",
                    subtitle = "Keep High-confidence and Sniper setups even if RSI is OB/OS",
                    checked = bypassHighConfidence,
                    onCheckedChange = { bypassHighConfidence = it },
                    testTag = "rsi_bypass_high_conf_switch"
                )
                HorizontalDivider(color = tradingColors.border.copy(alpha = 0.6f))
                RsiBypassToggleRow(
                    title = "Bypass Mean-Reversion & Pullback Strategies",
                    subtitle = "Allow Mean-Reversion, Pullback Sniper, Trap & Reversal setups at extremes",
                    checked = bypassMeanReversion,
                    onCheckedChange = { bypassMeanReversion = it },
                    testTag = "rsi_bypass_mean_rev_switch"
                )
                HorizontalDivider(color = tradingColors.border.copy(alpha = 0.6f))
                RsiBypassToggleRow(
                    title = "Bypass Explicit RSI Alert Rules",
                    subtitle = "Let Alert Scanner rules that explicitly test RSI(...) trigger at OB/OS",
                    checked = bypassExplicitRsiRules,
                    onCheckedChange = { bypassExplicitRsiRules = it },
                    testTag = "rsi_bypass_explicit_rules_switch"
                )
                HorizontalDivider(color = tradingColors.border.copy(alpha = 0.6f))

                OutlinedTextField(
                    value = bypassSymbolsText,
                    onValueChange = { bypassSymbolsText = it },
                    label = { Text("Bypass Symbols (comma-separated)") },
                    placeholder = { Text("e.g. NIFTY, BANKNIFTY, BTCUSDT") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rsi_bypass_symbols_input")
                )
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // Action Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("rsi_settings_cancel_button")
            ) {
                Text("Cancel")
            }
            Button(
                onClick = {
                    val period = parsedPeriod ?: initial.period
                    val oversold = parsedOversold ?: initial.oversoldThreshold
                    val overbought = parsedOverbought ?: initial.overboughtThreshold
                    onApply(
                        RsiScannerFilterConfig(
                            enabled = enabled,
                            period = period,
                            oversoldThreshold = oversold,
                            overboughtThreshold = overbought,
                            bypassAll = bypassAll,
                            bypassHighConfidence = bypassHighConfidence,
                            bypassMeanReversionStrategies = bypassMeanReversion,
                            bypassExplicitRsiRules = bypassExplicitRsiRules,
                            bypassSymbols = RsiScannerFilterConfig.parseBypassSymbols(bypassSymbolsText)
                        ).sanitized()
                    )
                },
                enabled = validationError == null,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("rsi_settings_apply_button")
            ) {
                Text("Apply Settings")
            }
        }
    }
}

@Composable
private fun RsiBypassToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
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
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .semantics { contentDescription = title }
                .testTag(testTag)
        )
    }
}
