package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.PaperBook
import com.example.domain.pattern.PatternType
import com.example.domain.strategy.AutoPaperTradeConfig
import com.example.domain.strategy.AutoTradeSessionWindow
import com.example.ui.theme.LocalTradingColors
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun AutoPaperTradeSheetContent(
    config: AutoPaperTradeConfig,
    lastStatus: String?,
    autoPlacedCount: Int,
    onApply: (AutoPaperTradeConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    var enabled by remember(config) { mutableStateOf(config.enabled) }
    var requireMtf by remember(config) { mutableStateOf(config.requireMtfConfluence) }
    var minConf by remember(config) { mutableFloatStateOf(config.minConfidenceScore.toFloat()) }
    var maxConcurrent by remember(config) { mutableIntStateOf(config.maxConcurrentAutoTrades) }
    var riskPct by remember(config) { mutableFloatStateOf(config.riskPerTradePercent.toFloat()) }
    var selectedPatterns by remember(config) { mutableStateOf(config.allowedPatterns) }
    var enabledTabs by remember(config) { mutableStateOf(config.enabledTabKeys) }
    var targetBook by remember(config) { mutableStateOf(PaperBook.fromId(config.targetBookId)) }
    var maxPerDay by remember(config) { mutableIntStateOf(config.maxAutoTradesPerDay) }
    var symbolCooldownMin by remember(config) { mutableIntStateOf(config.perSymbolCooldownMinutes) }
    var sessionWindow by remember(config) { mutableStateOf(config.sessionWindow) }
    var dryRunOnly by remember(config) { mutableStateOf(config.dryRunOnly) }
    var pauseOnStaleFeed by remember(config) { mutableStateOf(config.pauseOnStaleFeed) }
    var maxFeedStaleSec by remember(config) { mutableIntStateOf(config.maxFeedStaleSeconds) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp)
            .testTag("auto_paper_trade_sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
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
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column {
                    Text(
                        text = "Auto Paper-Trade Mode",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Session auto-orders: $autoPlacedCount · Guardrails enforced",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Switch(
                checked = enabled,
                onCheckedChange = { enabled = it },
                modifier = Modifier.testTag("auto_paper_enabled_switch")
            )
        }

        lastStatus?.let { status ->
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Status: $status",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Min Setup Confidence", style = MaterialTheme.typography.labelMedium)
                Text("${minConf.roundToInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
            Slider(
                value = minConf,
                onValueChange = { minConf = it },
                valueRange = 55f..90f,
                steps = 6
            )
        }

        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Risk Per Auto Trade", style = MaterialTheme.typography.labelMedium)
                Text(
                    String.format(Locale.US, "%.2f%%", riskPct),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Slider(
                value = riskPct,
                onValueChange = { riskPct = it },
                valueRange = 0.25f..3.0f,
                steps = 10
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Require Strict MTF (15m + 1H)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Only auto-execute setups aligned with 15m/1H EMA & VWAP trend",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = requireMtf,
                onCheckedChange = { requireMtf = it },
                modifier = Modifier.testTag("auto_paper_mtf_switch")
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Max Concurrent Auto Positions", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 2, 3, 5).forEach { cap ->
                    FilterChip(
                        selected = maxConcurrent == cap,
                        onClick = { maxConcurrent = cap },
                        label = { Text("$cap") }
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Eligible Setups", style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val eligibleTypes = listOf(
                    PatternType.OTE_FIB_ENGULFING,
                    PatternType.VWAP_EMA9_21_RSI5_SCALP,
                    PatternType.EMA11_PIVOT_SCALP,
                    PatternType.BULLISH_ENGULFING,
                    PatternType.BEARISH_ENGULFING,
                    PatternType.KL_STRATEGY,
                    PatternType.CZC,
                    PatternType.BLOCK,
                    PatternType.COB,
                    PatternType.WHALE_PIVOT
                )
                eligibleTypes.forEach { pt ->
                    val isSelected = pt.name in selectedPatterns || pt.shortLabel in selectedPatterns
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            selectedPatterns = if (isSelected && selectedPatterns.size > 1) {
                                selectedPatterns - pt.name - pt.shortLabel
                            } else {
                                selectedPatterns + pt.name
                            }
                        },
                        label = { Text(pt.shortLabel) }
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Target Paper Book", style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PaperBook.entries.forEach { book ->
                    FilterChip(
                        selected = targetBook == book,
                        onClick = { targetBook = book },
                        label = { Text(book.shortLabel) },
                        modifier = Modifier.testTag("auto_paper_book_${book.id.lowercase()}")
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Enabled Signals Tabs", style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val tabOptions = listOf(
                    "ACTIVE" to "Active",
                    "MICRO_SL" to "Micro SL",
                    "GAMMA_BLAST" to "Blast",
                    "AMD_POC" to "AMD + POC",
                    "QUANT_GROWTHVISTA" to "Quant",
                    "PATTERN_OTE" to "Pattern & OTE",
                    "FNO_DATA_DASH" to "F&O Data Dash",
                    "LIQ_DELTA_HTF" to "Liq Delta",
                    "WHALE_FOOTPRINT" to "Whale/Delta",
                    "OPTION_SCALPER" to "Opt Scalper",
                    "SCANNER" to "Scanner",
                    "MMC" to "MMC"
                )
                tabOptions.forEach { (key, label) ->
                    val active = key in enabledTabs || (key == "PATTERN_OTE" && "SETUPS" in enabledTabs)
                    FilterChip(
                        selected = active,
                        onClick = {
                            val next = enabledTabs.toMutableSet()
                            if (key == "PATTERN_OTE") next.remove("SETUPS")
                            if (active && next.size > 1) next.remove(key) else next.add(key)
                            enabledTabs = next
                        },
                        label = { Text(label) },
                        modifier = Modifier.testTag("auto_paper_tab_${key.lowercase()}")
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Session Window", style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AutoTradeSessionWindow.entries.forEach { window ->
                    FilterChip(
                        selected = sessionWindow == window,
                        onClick = { sessionWindow = window },
                        label = { Text(window.label) },
                        modifier = Modifier.testTag("auto_paper_window_${window.name.lowercase()}")
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Max Auto Trades / Day", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(2, 5, 10, 15).forEach { cap ->
                    FilterChip(
                        selected = maxPerDay == cap,
                        onClick = { maxPerDay = cap },
                        label = { Text("$cap") }
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Per-Symbol Cooldown", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 15, 30, 60).forEach { mins ->
                    FilterChip(
                        selected = symbolCooldownMin == mins,
                        onClick = { symbolCooldownMin = mins },
                        label = { Text(if (mins == 0) "Off" else "${mins}m") }
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Dry-Run Simulation Mode", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Log qualifying auto-trades without placing orders",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = dryRunOnly,
                onCheckedChange = { dryRunOnly = it },
                modifier = Modifier.testTag("auto_paper_dry_run_switch")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Pause on Stale Broker Feed", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Auto-pause new entries if live feed disconnects or stops ticking",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = pauseOnStaleFeed,
                onCheckedChange = { pauseOnStaleFeed = it },
                modifier = Modifier.testTag("auto_paper_stale_pause_switch")
            )
        }
        if (pauseOnStaleFeed) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Stale timeout:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf(30, 60, 120).forEach { sec ->
                    FilterChip(
                        selected = maxFeedStaleSec == sec,
                        onClick = { maxFeedStaleSec = sec },
                        label = { Text("${sec}s") },
                        modifier = Modifier.testTag("auto_paper_stale_sec_$sec")
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
            ) {
                Text("Cancel")
            }
            Button(
                onClick = {
                    onApply(
                        config.copy(
                            enabled = enabled,
                            minConfidenceScore = minConf.roundToInt(),
                            requireMtfConfluence = requireMtf,
                            maxConcurrentAutoTrades = maxConcurrent,
                            riskPerTradePercent = riskPct.toDouble(),
                            allowedPatterns = selectedPatterns,
                            enabledTabKeys = enabledTabs,
                            targetBookId = targetBook.id,
                            maxAutoTradesPerDay = maxPerDay,
                            perSymbolCooldownMinutes = symbolCooldownMin,
                            sessionWindow = sessionWindow,
                            dryRunOnly = dryRunOnly,
                            pauseOnStaleFeed = pauseOnStaleFeed,
                            maxFeedStaleSeconds = maxFeedStaleSec
                        ).sanitized()
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("auto_paper_save_button")
            ) {
                Text("Save Settings")
            }
        }
    }
}
