package com.example.ui.screens.signals

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.options.BlastAssetClass
import com.example.domain.options.BlastAssetRegistry
import com.example.domain.options.BlastExecutionVehicle
import com.example.domain.options.HybridRouteDecision
import com.example.domain.strategy.GammaBlastEdgeRow
import com.example.domain.strategy.GammaBlastEngine
import com.example.domain.strategy.GammaBlastMarketInput
import com.example.domain.strategy.GammaBlastReadiness
import com.example.domain.strategy.GammaBlastSetup
import com.example.domain.strategy.GammaBlastTrade
import com.example.domain.strategy.GammaBlastTradeStatus
import com.example.ui.components.SignalLifecycleMath
import com.example.ui.components.SignalLifecycleTimingRow
import com.example.ui.components.SignalProgressMath
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import com.example.ui.components.StopEntryTargetProgressSection
import com.example.ui.screens.strategy.GammaBlastViewModel
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs

enum class GammaBlastSignalsSection(val label: String) {
    SIGNALS("Signals"),
    OPEN("Open"),
    TIERS("Tiers"),
    JOURNAL("Journal"),
    PERFORMANCE("Performance")
}

private val GB_STAGE_STEPS = listOf("Entry", "T1 Dyn BE", "Trail Dyn", "Square-Off")
private val GB_BUDGET_PRESETS = listOf(2_500.0, 5_000.0, 10_000.0, 20_000.0)

@Composable
fun GammaBlastSignalsTab(
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    headerContent: LazyListScope.() -> Unit = {},
    viewModel: GammaBlastViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = LocalTradingColors.current
    val context = LocalContext.current
    var section by rememberSaveable { mutableStateOf(GammaBlastSignalsSection.SIGNALS) }
    val sectionScroll = rememberScrollState()

    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        onShowMessage(msg)
        viewModel.dismissMessage()
    }

    LaunchedEffect(state.csvToShare) {
        val csv = state.csvToShare ?: return@LaunchedEffect
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, "RuVaiRa_Blast_Journal.csv")
            putExtra(Intent.EXTRA_TEXT, csv)
        }
        runCatching { context.startActivity(Intent.createChooser(sendIntent, "Export Blast Journal CSV")) }
        viewModel.clearCsvShare()
    }

    val openTrades = state.openTrades
    val closedTrades = state.closedTrades
    val subTabItems = remember(state.latestReadiness?.totalScore, openTrades.size, state.trades.size, closedTrades.size) {
        GammaBlastSignalsSection.entries.map { sec ->
            val badge = when (sec) {
                GammaBlastSignalsSection.SIGNALS -> state.latestReadiness?.totalScore ?: 0
                GammaBlastSignalsSection.OPEN -> openTrades.size
                GammaBlastSignalsSection.TIERS -> GammaBlastSetup.entries.size
                GammaBlastSignalsSection.JOURNAL -> state.trades.size
                GammaBlastSignalsSection.PERFORMANCE -> closedTrades.size
            }
            SignalSubTabItem(
                key = sec.name,
                label = sec.label,
                count = badge,
                testTag = "gamma_blast_sec_${sec.name.lowercase(Locale.US)}"
            )
        }
    }

    Column(modifier = modifier.fillMaxSize().testTag("signals_gamma_blast_tab")) {
        SignalSubTabBar(
            items = subTabItems,
            selectedIndex = section.ordinal,
            onSelect = { idx -> section = GammaBlastSignalsSection.entries[idx] },
            modifier = Modifier.testTag("gamma_blast_subtabs_bar")
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            headerContent()

        // Phase 3 Sync bar (Asset Class + Live Watchlist Symbols + Scan Live + CSV + Clear)
        item(key = "gb_sig_sync_bar") {
            val activeCurrency = state.latestInput?.currencySymbol
                ?: state.latestReadiness?.executionRoute?.currencySymbol
                ?: state.availableSymbols.firstOrNull { it.symbol == state.selectedSymbol }?.currencySymbol
                ?: "₹"
            val classSymbols = state.availableSymbols
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, colors.border)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BlastAssetClass.entries.forEach { cls ->
                                val count = state.symbolCountsByClass[cls] ?: 0
                                FilterChip(
                                    selected = state.selectedAssetClass == cls,
                                    onClick = { viewModel.selectAssetClass(cls) },
                                    label = { Text("${cls.label} ($count)", maxLines = 1, fontWeight = FontWeight.SemiBold) },
                                    modifier = Modifier.testTag("blast_class_${cls.name.lowercase(Locale.US)}")
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = state.dataSourceBadge,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (state.universeSourceLabel.isNotBlank()) {
                        Text(
                            text = "Universe: ${state.universeSourceLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    if (classSymbols.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = "Loading ${state.selectedAssetClass.label} universe…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            classSymbols.forEach { spec ->
                                val isFutOnly = !spec.supportsOptionsChain
                                FilterChip(
                                    selected = state.selectedSymbol == spec.symbol,
                                    onClick = { viewModel.selectSymbol(spec.symbol) },
                                    label = {
                                        Text(
                                            text = if (isFutOnly) "${spec.symbol} • FUT" else spec.symbol,
                                            maxLines = 1,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    modifier = Modifier.testTag("gamma_blast_sym_${spec.symbol.lowercase(Locale.US)}")
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = viewModel::syncLiveNow,
                            enabled = !state.isSyncing && state.selectedSymbol.isNotBlank(),
                            modifier = Modifier.weight(1f).testTag("gamma_blast_sync_btn")
                        ) {
                            if (state.isSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.isSyncing) "Scanning…" else "Scan Live")
                        }
                        OutlinedButton(
                            onClick = viewModel::prepareCsvExport,
                            enabled = state.trades.isNotEmpty()
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = "Export CSV", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("CSV")
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val limitsLabel = if (state.dailyLimitsEnabled) {
                            "Day ${state.todayTradeCountForSymbol}/${state.maxTradesPerSymDay} • Losses ${state.todayLossCountForSymbol}/${state.maxLossesPerSymDay}"
                        } else {
                            "Limits OFF"
                        }
                        val budgetLabel = if (state.riskBudgetEnabled) {
                            "Budget $activeCurrency${gbFmt0(state.riskBudgetInr)}"
                        } else {
                            "Budget OFF (1 lot)"
                        }
                        Text(
                            text = "Sync: ${state.lastSyncTimeLabel} • $limitsLabel • $budgetLabel",
                            style = MonoPriceSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.trades.isNotEmpty()) {
                            IconButton(onClick = viewModel::clearBook) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Clear Blast book",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    state.lastStatusNote?.let { note ->
                        Text(
                            text = note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        when (section) {
            GammaBlastSignalsSection.SIGNALS -> {
                item(key = "gb_sig_controls") {
                    val activeCurrency = state.latestInput?.currencySymbol
                        ?: state.availableSymbols.firstOrNull { it.symbol == state.selectedSymbol }?.currencySymbol
                        ?: "₹"
                    var controlsExpanded by rememberSaveable { mutableStateOf(false) }
                    val arrowRotation by animateFloatAsState(
                        targetValue = if (controlsExpanded) 180f else 0f,
                        label = "controls_accordion_rotation"
                    )
                    var customBudgetText by rememberSaveable { mutableStateOf(gbFmt0(state.riskBudgetInr)) }
                    LaunchedEffect(state.riskBudgetInr) {
                        val currentParsed = customBudgetText.toDoubleOrNull()
                        if (currentParsed == null || abs(currentParsed - state.riskBudgetInr) >= 1.0) {
                            customBudgetText = gbFmt0(state.riskBudgetInr)
                        }
                    }
                    val parsedBudget = customBudgetText.toDoubleOrNull()
                    val isBudgetValid = parsedBudget != null && parsedBudget in 500.0..10_000_000.0

                    var maxTradesText by rememberSaveable { mutableStateOf(state.maxTradesPerSymDay.toString()) }
                    var maxLossesText by rememberSaveable { mutableStateOf(state.maxLossesPerSymDay.toString()) }
                    LaunchedEffect(state.maxTradesPerSymDay, state.maxLossesPerSymDay) {
                        if (maxTradesText.toIntOrNull() != state.maxTradesPerSymDay) {
                            maxTradesText = state.maxTradesPerSymDay.toString()
                        }
                        if (maxLossesText.toIntOrNull() != state.maxLossesPerSymDay) {
                            maxLossesText = state.maxLossesPerSymDay.toString()
                        }
                    }
                    val parsedMaxTrades = maxTradesText.toIntOrNull()
                    val parsedMaxLosses = maxLossesText.toIntOrNull()
                    val areLimitsValid = parsedMaxTrades != null && parsedMaxTrades in 1..100 &&
                        parsedMaxLosses != null && parsedMaxLosses in 1..50

                    val summaryText = buildString {
                        append(if (state.dailyLimitsEnabled) "Limits ${state.maxTradesPerSymDay}/${state.maxLossesPerSymDay}" else "Limits OFF")
                        append(" • ")
                        append(if (state.riskBudgetEnabled) "Budget $activeCurrency${gbFmt0(state.riskBudgetInr)}" else "Budget OFF")
                        if (state.bypassWindowForSim) append(" • Sim")
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = LocalTradingColors.current.cardElevated),
                        border = BorderStroke(1.dp, LocalTradingColors.current.border)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .clickable { controlsExpanded = !controlsExpanded }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("blast_controls_accordion_header"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Execution Controls & Risk Budget",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = summaryText,
                                        style = MonoPriceSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.ExpandMore,
                                    contentDescription = if (controlsExpanded) "Collapse execution controls" else "Expand execution controls",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.rotate(arrowRotation)
                                )
                            }

                            AnimatedVisibility(visible = controlsExpanded) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                                ) {
                                    HorizontalDivider(color = LocalTradingColors.current.border)
                                    Spacer(Modifier.height(8.dp))
                                    GbSwitchRow("Auto-sync every 30s", state.autoSyncEnabled, viewModel::setAutoSyncEnabled)
                                    GbSwitchRow("Blast Regime Alerts (all 8 types)", state.alertsEnabled, viewModel::setAlertsEnabled)
                                    GbSwitchRow("Allow 1-DTE Pre-Expiry Mode", state.allow1DteMode, viewModel::setAllow1DteMode)
                                    val simBypassLabel = when (state.selectedAssetClass) {
                                        BlastAssetClass.INDICES -> "Bypass 13:45–15:05 IST window (Sim Test)"
                                        BlastAssetClass.MCX -> "Bypass 09:00–23:30 IST window (Sim Test)"
                                        else -> "Bypass session window (Sim Test)"
                                    }
                                    GbSwitchRow(simBypassLabel, state.bypassWindowForSim, viewModel::setBypassWindowForSim)

                                    Spacer(Modifier.height(6.dp))
                                    HorizontalDivider(color = LocalTradingColors.current.border)
                                    Spacer(Modifier.height(4.dp))

                                    GbSwitchRow(
                                        label = "Enforce Daily Limits (${state.maxTradesPerSymDay} trades / ${state.maxLossesPerSymDay} loss)",
                                        checked = state.dailyLimitsEnabled,
                                        onCheckedChange = viewModel::setDailyLimitsEnabled,
                                        testTag = "blast_daily_limits_toggle"
                                    )
                                    AnimatedVisibility(visible = state.dailyLimitsEnabled) {
                                        Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                OutlinedTextField(
                                                    value = maxTradesText,
                                                    onValueChange = { maxTradesText = it.filter { ch -> ch.isDigit() }.take(3) },
                                                    label = { Text("Max trades/day") },
                                                    singleLine = true,
                                                    isError = maxTradesText.isNotEmpty() && (parsedMaxTrades == null || parsedMaxTrades !in 1..100),
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag("blast_max_trades_input")
                                                )
                                                OutlinedTextField(
                                                    value = maxLossesText,
                                                    onValueChange = { maxLossesText = it.filter { ch -> ch.isDigit() }.take(2) },
                                                    label = { Text("Max losses/day") },
                                                    singleLine = true,
                                                    isError = maxLossesText.isNotEmpty() && (parsedMaxLosses == null || parsedMaxLosses !in 1..50),
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag("blast_max_losses_input")
                                                )
                                                Button(
                                                    onClick = {
                                                        if (parsedMaxTrades != null && parsedMaxLosses != null && areLimitsValid) {
                                                            viewModel.setDailyLimits(parsedMaxTrades, parsedMaxLosses)
                                                            onShowMessage("Daily limits set to $parsedMaxTrades trades / $parsedMaxLosses losses")
                                                        }
                                                    },
                                                    enabled = areLimitsValid,
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("blast_daily_limits_apply")
                                                ) {
                                                    Text("Apply")
                                                }
                                            }
                                            if ((maxTradesText.isNotEmpty() || maxLossesText.isNotEmpty()) && !areLimitsValid) {
                                                Text(
                                                    text = "Enter 1–100 max trades and 1–50 max losses.",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.padding(top = 4.dp)
                                                )
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(6.dp))
                                    HorizontalDivider(color = LocalTradingColors.current.border)
                                    Spacer(Modifier.height(4.dp))

                                    GbSwitchRow(
                                        label = "Enforce Full-Loss Capital Budget",
                                        checked = state.riskBudgetEnabled,
                                        onCheckedChange = viewModel::setRiskBudgetEnabled,
                                        testTag = "blast_risk_budget_toggle"
                                    )
                                    if (!state.riskBudgetEnabled) {
                                        Text(
                                            text = "Budget cap OFF — entries use 1 lot with no capital cap check.",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(bottom = 4.dp)
                                        )
                                    }
                                    AnimatedVisibility(visible = state.riskBudgetEnabled) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            Text(
                                                text = "Skips entry if 1 lot Ask × Lot > budget:",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                GB_BUDGET_PRESETS.forEach { preset ->
                                                    FilterChip(
                                                        selected = abs(state.riskBudgetInr - preset) < 1.0,
                                                        onClick = { viewModel.setRiskBudgetInr(preset) },
                                                        label = { Text("$activeCurrency${gbFmt0(preset / 1000.0)}k") }
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                OutlinedTextField(
                                                    value = customBudgetText,
                                                    onValueChange = { raw ->
                                                        customBudgetText = raw.filter { it.isDigit() }.take(8)
                                                    },
                                                    label = { Text("Custom budget ($activeCurrency)") },
                                                    placeholder = { Text("e.g. 50000") },
                                                    singleLine = true,
                                                    isError = customBudgetText.isNotEmpty() && !isBudgetValid,
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag("blast_custom_budget_input")
                                                )
                                                Button(
                                                    onClick = {
                                                        parsedBudget?.takeIf { it in 500.0..10_000_000.0 }?.let { amount ->
                                                            viewModel.setRiskBudgetInr(amount)
                                                            onShowMessage("Blast budget set to $activeCurrency${gbFmt0(amount)}")
                                                        }
                                                    },
                                                    enabled = isBudgetValid,
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("blast_custom_budget_apply")
                                                ) {
                                                    Text("Apply")
                                                }
                                            }
                                            if (customBudgetText.isNotEmpty() && !isBudgetValid) {
                                                Text(
                                                    text = "Enter an amount between ${activeCurrency}500 and ${activeCurrency}10,000,000.",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.error,
                                                    modifier = Modifier.padding(top = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                state.latestReadiness?.let { r ->
                    item(key = "gb_sig_arbitrator") {
                        GbRegimeArbitratorCard(r)
                    }
                    item(key = "gb_sig_readiness") {
                        GbReadinessCard(r)
                    }
                }

                state.latestInput?.let { inp ->
                    item(key = "gb_sig_greeks") {
                        GbGreeksExposureCard(inp)
                    }
                }

                item(key = "gb_sig_matrix_hdr") {
                    Text(
                        text = "ALL 8 BLAST REGIMES & QUICK REFERENCE MATRIX",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }

                items(GammaBlastSetup.entries, key = { "gb_setup_${it.name}" }) { setup ->
                    val row = state.edgeRows.firstOrNull { it.label == setup.label }
                    val sig = state.latestReadiness?.regimeSignals?.firstOrNull { it.setup == setup }
                    GbSetupRadarCard(setup = setup, row = row, signal = sig)
                }
            }

            GammaBlastSignalsSection.OPEN -> {
                if (openTrades.isEmpty()) {
                    item(key = "gb_open_empty") {
                        GbEmptyCard(
                            title = "No Open Blast Positions",
                            body = "When any of the 8 Blast regimes triggers (Gamma, Vega, Vanna, Charm, Vomma, OI Squeeze, Gamma Squeeze, or Skew Flip), live dynamic IV/ATR-scaled SL, T1 partial booking, dynamic trailing locks, and asset-specific square-off appear here."
                        )
                    }
                } else {
                    items(openTrades, key = { "gb_open_${it.tradeId}" }) { tr ->
                        GbOpenPositionCard(tr, onForceClose = { viewModel.forceCloseTrade(tr.tradeId) })
                    }
                }
            }

            GammaBlastSignalsSection.TIERS -> {
                items(state.edgeRows, key = { "gb_tier_${it.label}" }) { row ->
                    GbTierCard(row)
                }
                val symbols = state.trades.map { it.symbol }.distinct().sorted()
                if (symbols.isNotEmpty()) {
                    item(key = "gb_tiers_sym_hdr") {
                        Text(
                            text = "BY SYMBOL",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    items(symbols, key = { "gb_tier_sym_$it" }) { sym ->
                        val symRow = remember(state.trades, sym) {
                            GammaBlastEngine.computeEdgeCheckRows(state.trades.filter { it.symbol == sym }).first()
                                .copy(label = "SYM: $sym")
                        }
                        GbTierCard(symRow)
                    }
                }
            }

            GammaBlastSignalsSection.JOURNAL -> {
                item(key = "gb_journal_filters") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = state.setupFilter == null,
                            onClick = { viewModel.setSetupFilter(null) },
                            label = { Text("All") }
                        )
                        GammaBlastSetup.entries.forEach { s ->
                            FilterChip(
                                selected = state.setupFilter == s,
                                onClick = { viewModel.setSetupFilter(s) },
                                label = { Text("${s.code}: ${s.label}") }
                            )
                        }
                    }
                }
                if (state.filteredTrades.isEmpty()) {
                    item(key = "gb_journal_empty") {
                        GbEmptyCard(
                            title = "Journal Empty",
                            body = "Every Gamma Blast and OI Squeeze paper entry, dynamic slippage, 2/3-order statutory charges, and settlement exit is recorded here."
                        )
                    }
                } else {
                    items(state.filteredTrades, key = { "gb_j_${it.tradeId}" }) { tr ->
                        GbJournalEntryCard(
                            trade = tr,
                            onForceClose = if (tr.status == GammaBlastTradeStatus.OPEN) {
                                { viewModel.forceCloseTrade(tr.tradeId) }
                            } else null
                        )
                    }
                }
            }

            GammaBlastSignalsSection.PERFORMANCE -> {
                val all = state.edgeRows.firstOrNull()
                if (all == null || all.closedCount == 0) {
                    item(key = "gb_perf_empty") {
                        GbEmptyCard(
                            title = "No Closed Trades Yet",
                            body = "Once Gamma Blast trades close, this dashboard plots cumulative Net R along with 90% confidence intervals, Kelly %, Profit Factor, and 1,000-path Monte Carlo drawdown."
                        )
                    }
                } else {
                    item(key = "gb_perf_hero") { GbPerformanceHeroCard(all, closedTrades) }
                    item(key = "gb_perf_mc") {
                        GbCard(
                            title = "Edge Check Breakdown",
                            subtitle = "90% CI • Kelly % • 1,000-path bootstrap Monte Carlo"
                        ) {
                            state.edgeRows.forEachIndexed { idx, row ->
                                if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.border)
                                GbPerfSummaryLine(row, isTotal = idx == 0)
                            }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun GbReadinessCard(readiness: GammaBlastReadiness) {
    val colors = LocalTradingColors.current
    val progress by animateFloatAsState(
        targetValue = (readiness.totalScore / 100f).coerceIn(0f, 1f),
        animationSpec = spring(),
        label = "gb_score_bar"
    )
    val scoreColor = when {
        readiness.totalScore >= GammaBlastEngine.MIN_READINESS_SCORE && readiness.allGatesPass -> colors.bullish
        readiness.totalScore >= 60 -> colors.amber
        else -> MaterialTheme.colorScheme.secondary
    }

    Card(
        modifier = Modifier.fillMaxWidth().testTag("gamma_blast_readiness_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, scoreColor.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.FlashOn, contentDescription = null, tint = scoreColor, modifier = Modifier.size(20.dp))
                    Text("5-Factor Gamma Readiness", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "${readiness.totalScore}/100",
                    style = MonoPriceMedium,
                    fontWeight = FontWeight.Bold,
                    color = scoreColor
                )
            }

            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = scoreColor,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )

            // Hard Gates pill row
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                readiness.hardGates.forEach { gate ->
                    val fg = if (gate.passed) colors.bullish else colors.bearish
                    val bg = if (gate.passed) colors.bullishContainer else colors.bearishContainer
                    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (gate.passed) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "${gate.code}: ${gate.detail}",
                                style = MaterialTheme.typography.labelSmall,
                                color = fg,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = colors.border.copy(alpha = 0.6f))

            readiness.factors.forEach { f ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(f.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Text(f.detail, style = MonoPriceSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        text = "${f.points}/${f.maxPoints}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (f.points >= 16) colors.bullish else if (f.points >= 10) colors.amber else MaterialTheme.colorScheme.secondary
                    )
                }
            }

            val cur = readiness.executionRoute?.currencySymbol ?: "₹"
            Text(
                text = "Sweet-spot ATM band ${readiness.sweetSpotBandLabel} • Est ATM $cur${gbFmt1(readiness.estimatedAtmPremium)} ${if (readiness.inSweetSpotBand) "✓ IN BAND" else ""}",
                style = MonoPriceSmall,
                color = if (readiness.inSweetSpotBand) colors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun GbGreeksExposureCard(input: GammaBlastMarketInput) {
    val colors = LocalTradingColors.current
    val ex = input.exposure
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("${input.symbol} Chain Greeks & GEX Proxy", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(
                        text = "${input.assetClass.shortLabel} • DTE ${input.tradingDaysToExpiry}d • Lot ${ex?.lotSize ?: input.lotSize}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                GbPriceCol("SPOT", gbFmt2(input.spot), MaterialTheme.colorScheme.onSurface)
                GbPriceCol(
                    "ZERO-Γ FLIP",
                    ex?.zeroGammaFlip?.let(::gbFmt0) ?: "—",
                    if (ex?.zeroGammaFlip != null && input.spot <= ex.zeroGammaFlip) colors.bearish else colors.bullish
                )
                GbPriceCol(
                    "NET GEX (Cr)",
                    ex?.let { gbSigned1(it.totalNetGexCr) } ?: "—",
                    if ((ex?.totalNetGexCr ?: 0.0) >= 0.0) colors.bullish else colors.bearish
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                GbPriceCol("VEX (Cr)", ex?.let { gbSigned1(it.totalNetVexCr) } ?: "—", MaterialTheme.colorScheme.secondary)
                GbPriceCol("CEX (Cr)", ex?.let { gbSigned1(it.totalNetCexCr) } ?: "—", MaterialTheme.colorScheme.secondary)
                GbPriceCol("VOMMA (Cr)", ex?.let { gbSigned1(it.totalNetVommaCr) } ?: "—", MaterialTheme.colorScheme.secondary)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                GbPriceCol(
                    "ATM IV / Δ15m",
                    "${gbFmt1(input.atmIvDecimal * 100)}% (${gbSignedPct(input.ivChange15mPct)})",
                    if (input.ivChange15mPct >= 1.5) colors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
                )
                GbPriceCol(
                    "25Δ RR (Z)",
                    "${gbSigned1(ex?.skew25dPct ?: input.putCallSkewPct)}pp (${gbSigned1(input.skewZScore)}σ)",
                    if (abs(input.skewZScore) >= 2.0 || abs(input.skewChange15mPct) >= 1.0) colors.amber else MaterialTheme.colorScheme.secondary
                )
                GbPriceCol(
                    "BF_25Δ (Δ)",
                    "${gbSigned1(ex?.butterfly25dPct ?: 0.0)}pp (${gbSignedPct(input.butterflyChangePct)})",
                    if (input.butterflyChangePct >= 25.0 || input.butterflyZScore >= 2.0) colors.amber else MaterialTheme.colorScheme.secondary
                )
            }
            if (ex != null && !ex.hasLiquidWings) {
                Surface(shape = RoundedCornerShape(6.dp), color = colors.bearishContainer) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = colors.bearish, modifier = Modifier.size(14.dp))
                        Text(
                            text = "Thin 25Δ wings — Skew Flip & Vomma signals muted against fakeouts.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.bearish
                        )
                    }
                }
            }
            HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
            Text(
                text = "Call Wall ${ex?.let { gbFmt0(it.maxCallOiStrike) } ?: "—"} · Put Wall ${ex?.let { gbFmt0(it.maxPutOiStrike) } ?: "—"} · Pin ${ex?.let { gbFmt0(it.straddlePinStrike) } ?: "—"} · PCR ${ex?.let { gbFmt2(it.pcr) } ?: "—"} · Vol/Vol ${gbFmt1(input.volOfVolPct)}% · OTM C ${gbSignedPct(input.otmCallAccumPct)}",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val perfNote = ex?.let { " • Greeks ${gbFmt1(it.computeTimeMs)}ms" } ?: ""
            Text(
                text = "Proxy convention: +Call OI / −Put OI dealer assumption across GEX, VEX & CEX.$perfNote",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun GbRegimeArbitratorCard(readiness: GammaBlastReadiness) {
    val colors = LocalTradingColors.current
    val dominant = readiness.dominantRegime
    val triggeredCount = readiness.regimeSignals.count { it.status == com.example.domain.strategy.BlastRegimeStatus.TRIGGERED }
    val armedCount = readiness.regimeSignals.count { it.status == com.example.domain.strategy.BlastRegimeStatus.ARMED }
    val accent = if (dominant != null) colors.bullish else if (armedCount > 0) colors.amber else MaterialTheme.colorScheme.secondary

    Card(
        modifier = Modifier.fillMaxWidth().testTag("blast_arbitrator_card"),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("BLAST REGIME ARBITRATOR", style = MaterialTheme.typography.labelMedium, color = accent, fontWeight = FontWeight.Bold)
                    if (readiness.arbitrationWindowLabel.isNotBlank()) {
                        Surface(shape = RoundedCornerShape(5.dp), color = accent.copy(alpha = 0.14f)) {
                            Text(
                                text = readiness.arbitrationWindowLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = accent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "$triggeredCount Triggered · $armedCount Armed",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (dominant != null) {
                val dirLabel = if (dominant.direction >= 0) "BULLISH / CE" else "BEARISH / PE"
                Text(
                    text = "${dominant.setup.label} ($dirLabel) · ${dominant.score}/100",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.bullish
                )
                Text(
                    text = "Best vehicle: ${dominant.setup.bestVehicle}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${dominant.rationale} • ${dominant.setup.typicalTiming}",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val topWatch = readiness.regimeSignals.maxByOrNull { it.score }
                Text(
                    text = if (topWatch != null) "Monitoring — Leader: ${topWatch.setup.label} (${topWatch.score}/100)" else "Scanning all 8 Blast regimes…",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = topWatch?.let { "${it.rationale} • Vehicle: ${it.setup.bestVehicle}" } ?: "No regime has met entry threshold yet.",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (readiness.suppressedRegimes.isNotEmpty()) {
                Text(
                    text = "Suppressed by priority router: ${readiness.suppressedRegimes.joinToString(", ") { it.code }}",
                    style = MonoPriceSmall,
                    color = colors.amber
                )
            }
            readiness.executionRoute?.let { route ->
                Spacer(Modifier.height(2.dp))
                GbHybridRouteStrip(route)
            }
        }
    }
}

@Composable
private fun GbHybridRouteStrip(route: HybridRouteDecision) {
    val colors = LocalTradingColors.current
    val isOpt = route.vehicle == BlastExecutionVehicle.OPTION
    val pillBg = if (isOpt) colors.bullishContainer else MaterialTheme.colorScheme.tertiaryContainer
    val pillFg = if (isOpt) colors.bullish else MaterialTheme.colorScheme.onTertiaryContainer
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("blast_hybrid_route_strip"),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, pillFg.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(shape = RoundedCornerShape(5.dp), color = pillBg) {
                        Text(
                            text = route.vehicle.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = pillFg,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = route.contractLabel,
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = "Spread ${gbFmt1(route.spreadPct)}% / ${gbFmt1(route.maxSpreadPct)}%",
                    style = MonoPriceSmall,
                    color = if (route.spreadPct <= route.maxSpreadPct) colors.bullish else colors.bearish
                )
            }
            Text(
                text = route.reason,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun GbSetupRadarCard(
    setup: GammaBlastSetup,
    row: GammaBlastEdgeRow?,
    signal: com.example.domain.strategy.BlastRegimeSignal?
) {
    val colors = LocalTradingColors.current
    val status = signal?.status ?: com.example.domain.strategy.BlastRegimeStatus.WATCH
    val badgeColor = when (status) {
        com.example.domain.strategy.BlastRegimeStatus.TRIGGERED -> colors.bullish
        com.example.domain.strategy.BlastRegimeStatus.ARMED -> colors.amber
        com.example.domain.strategy.BlastRegimeStatus.OFF_WINDOW -> MaterialTheme.colorScheme.outline
        com.example.domain.strategy.BlastRegimeStatus.WATCH -> MaterialTheme.colorScheme.secondary
    }
    val dirSuffix = if (status == com.example.domain.strategy.BlastRegimeStatus.TRIGGERED && signal != null) {
        if (signal.direction >= 0) " ↑" else " ↓"
    } else ""

    Card(
        modifier = Modifier.fillMaxWidth().testTag("blast_regime_${setup.code.lowercase(Locale.US)}"),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(
            1.dp,
            if (status == com.example.domain.strategy.BlastRegimeStatus.TRIGGERED) colors.bullish.copy(alpha = 0.65f) else colors.border
        )
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        Text(setup.code, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Column {
                        Text(setup.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("Best: ${setup.bestVehicle}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Surface(shape = RoundedCornerShape(6.dp), color = badgeColor.copy(alpha = 0.14f)) {
                        Text(
                            text = "${status.label}$dirSuffix",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    if (signal != null) {
                        Text("${signal.score}/100", style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = badgeColor)
                    }
                }
            }
            Text(
                text = "Catalyst: ${setup.primaryCatalyst}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Timing: ${setup.typicalTiming}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (signal != null) {
                Text(
                    text = signal.rationale,
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            if (row != null && row.closedCount > 0) {
                Text(
                    text = "N=${row.closedCount} · Win ${gbFmt1(row.winRatePct)}% · Avg ${gbSignedR(row.avgNetR)} · PF ${gbFmt2(row.profitFactor)}",
                    style = MonoPriceSmall,
                    color = if (row.avgNetR >= 0.0) colors.bullish else colors.bearish
                )
            }
        }
    }
}

@Composable
private fun GbOpenPositionCard(trade: GammaBlastTrade, onForceClose: () -> Unit) {
    val colors = LocalTradingColors.current
    val cur = trade.currencySymbol.ifBlank { "₹" }
    val isFut = trade.executionVehicle == BlastExecutionVehicle.FUTURES.name
    val contractTitle = if (isFut) {
        "${trade.symbol} ${trade.optType} ×${trade.lots}"
    } else {
        "${trade.symbol} ${trade.strike}${trade.optType} ×${trade.lots}"
    }
    val pnlColor = if (trade.unrealizedInr >= 0.0) colors.bullish else colors.bearish
    Card(
        modifier = Modifier.fillMaxWidth().testTag("gb_open_${trade.symbol}"),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, tint = colors.bullish, modifier = Modifier.size(18.dp))
                        Text(contractTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = if (isFut) MaterialTheme.colorScheme.tertiaryContainer else colors.bullishContainer
                        ) {
                            Text(
                                text = if (isFut) "FUT" else "OPT",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isFut) MaterialTheme.colorScheme.onTertiaryContainer else colors.bullish,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(
                        "${trade.setup.label} · ${trade.assetClass} · Score ${trade.readinessScore} · Qty ${trade.qty} · ${trade.priceSource}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(gbSignedInr(trade.unrealizedInr, cur), style = MonoPriceMedium, fontWeight = FontWeight.Bold, color = pnlColor)
                    Text(gbSignedR(trade.unrealizedR), style = MonoPriceSmall, color = pnlColor)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                GB_STAGE_STEPS.forEachIndexed { idx, lbl ->
                    val reached = trade.highestStage >= idx
                    Surface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(6.dp),
                        color = if (reached) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = lbl,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (reached) FontWeight.Bold else FontWeight.Normal,
                            color = if (reached) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            val isLongContract = !(isFut && trade.direction < 0)
            val dirSign = if (isLongContract) 1.0 else -1.0
            val initialSlPx = (trade.entryOptPx * (1.0 - dirSign * trade.initialSlPct)).coerceAtLeast(0.0)
            val t1Px = (trade.entryOptPx * (1.0 + dirSign * trade.targetT1Pct)).coerceAtLeast(0.0)
            val t2SeedPx = (trade.entryOptPx * (1.0 + dirSign * trade.targetT1Pct * 2.0)).coerceAtLeast(0.0)
            val levels = remember(trade.entryOptPx, initialSlPx, t1Px, t2SeedPx, isLongContract) {
                SignalLifecycleMath.deriveTargets(
                    entry = trade.entryOptPx,
                    stop = initialSlPx,
                    target1 = t1Px,
                    explicitT2 = t2SeedPx,
                    isLong = isLongContract
                )
            }
            val markPx = trade.lastMarkOptPx.takeIf { it > 0.0 } ?: trade.entryOptPx
            val progress = remember(trade.entryOptPx, trade.activeSlOptPx, levels.t1, markPx, isLongContract) {
                SignalProgressMath.compute(
                    entry = trade.entryOptPx,
                    stop = trade.activeSlOptPx,
                    target = levels.t1,
                    liveLtp = markPx,
                    isLong = isLongContract
                )
            }
            val stopMoved = abs(trade.activeSlOptPx - initialSlPx) > 0.01
            val stopLabel = when {
                trade.highestStage >= 2 -> "Trail SL"
                trade.highestStage >= 1 -> "Dyn BE"
                else -> "Active SL"
            }
            StopEntryTargetProgressSection(
                metrics = progress,
                stopText = "$cur${gbFmt2(trade.activeSlOptPx)}",
                entryText = "$cur${gbFmt2(trade.entryOptPx)}",
                targetText = "$cur${gbFmt2(levels.t1)}",
                stopLabel = stopLabel,
                entryLabel = "Entry",
                targetLabel = "Target",
                secondaryTargetsNote = SignalLifecycleMath.formatSecondaryTargetsNote(
                    levels = levels,
                    formatPrice = { "$cur${gbFmt2(it)}" },
                    originalStopText = if (stopMoved) "$cur${gbFmt2(initialSlPx)}" else null
                ),
                modifier = Modifier.testTag("gb_open_progress_${trade.symbol}")
            )
            Spacer(Modifier.height(8.dp))
            val timingParts = buildList {
                if (trade.entryTime.isNotBlank()) add("Entry ${trade.entryTime}")
                if (trade.t1ExitTime.isNotBlank()) add("T1 ${trade.t1ExitTime}")
                if (trade.lastCheckTime.isNotBlank()) add("Check ${trade.lastCheckTime}")
            }.joinToString(" · ").ifBlank { "Live position active" }
            val statusLabel = when {
                trade.highestStage >= 2 -> "T1 · TRAIL"
                trade.highestStage >= 1 -> "SL AT COST"
                else -> "TRIGGERED"
            }
            SignalLifecycleTimingRow(
                timingLine = timingParts,
                statusLabel = statusLabel,
                isClosed = false,
                isTriggered = true,
                isTrailOrCost = trade.highestStage >= 1
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Peak $cur${gbFmt2(trade.peakOptPx)} · Slip $cur${gbFmt2(trade.entrySlippagePerUnit)} · ${if (trade.halfBooked) "50% Booked @ $cur${gbFmt2(trade.t1ExitOptPx)}" else "Full Qty Open"}",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (trade.routeReason.isNotBlank()) {
                Text(
                    "Route: ${trade.routeReason}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onForceClose, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Force Close")
            }
        }
    }
}

@Composable
private fun GbTierCard(row: GammaBlastEdgeRow) {
    val colors = LocalTradingColors.current
    val status = when {
        row.closedCount < 5 -> "TESTING"
        row.avgNetR > 0.15 && row.profitFactor >= 1.3 -> "PROVEN"
        row.avgNetR < -0.10 -> "PAUSED"
        else -> "WATCH"
    }
    val statusColor = when (status) {
        "PROVEN" -> colors.bullish
        "PAUSED" -> colors.bearish
        else -> MaterialTheme.colorScheme.secondary
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(row.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Surface(shape = RoundedCornerShape(6.dp), color = statusColor.copy(alpha = 0.14f)) {
                    Text(status, style = MaterialTheme.typography.labelMedium, color = statusColor, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                GbPriceCol("TRADES", "${row.closedCount} (O:${row.openCount})", MaterialTheme.colorScheme.onSurface)
                GbPriceCol("WIN %", "${gbFmt1(row.winRatePct)}%", if (row.winRatePct >= 50) colors.bullish else MaterialTheme.colorScheme.secondary)
                GbPriceCol("TOTAL R", gbSignedR(row.totalNetR), if (row.totalNetR >= 0) colors.bullish else colors.bearish)
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Avg ${gbSignedR(row.avgNetR)} · Net ${gbSignedInr(row.totalNetInr)} · PF ${gbFmt2(row.profitFactor)} · Stage ${row.maxStageLabel}",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun GbJournalEntryCard(trade: GammaBlastTrade, onForceClose: (() -> Unit)?) {
    val colors = LocalTradingColors.current
    val cur = trade.currencySymbol.ifBlank { "₹" }
    val isFut = trade.executionVehicle == BlastExecutionVehicle.FUTURES.name
    val contractTitle = if (isFut) {
        "${trade.symbol} ${trade.optType} ×${trade.lots}"
    } else {
        "${trade.symbol} ${trade.strike}${trade.optType} ×${trade.lots}"
    }
    val isClosed = trade.status == GammaBlastTradeStatus.CLOSED
    val accent = when {
        !isClosed -> MaterialTheme.colorScheme.secondary
        trade.netInr >= 0.0 -> colors.bullish
        else -> colors.bearish
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(contractTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = if (isFut) MaterialTheme.colorScheme.tertiaryContainer else colors.bullishContainer
                        ) {
                            Text(
                                text = if (isFut) "FUT" else "OPT",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isFut) MaterialTheme.colorScheme.onTertiaryContainer else colors.bullish,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text("${trade.setup.label} · ${trade.assetClass} · ${trade.date} · Score ${trade.readinessScore} · ${trade.orders} orders", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(if (isClosed) gbSignedR(trade.netR) else "OPEN", style = MonoPriceMedium, fontWeight = FontWeight.Bold, color = accent)
            }
            Spacer(Modifier.height(8.dp))
            val isLongContract = !(isFut && trade.direction < 0)
            val dirSign = if (isLongContract) 1.0 else -1.0
            val initialSlPx = (trade.entryOptPx * (1.0 - dirSign * trade.initialSlPct)).coerceAtLeast(0.0)
            val t1Px = (trade.entryOptPx * (1.0 + dirSign * trade.targetT1Pct)).coerceAtLeast(0.0)
            val t2SeedPx = (trade.entryOptPx * (1.0 + dirSign * trade.targetT1Pct * 2.0)).coerceAtLeast(0.0)
            val levels = remember(trade.entryOptPx, initialSlPx, t1Px, t2SeedPx, isLongContract) {
                SignalLifecycleMath.deriveTargets(
                    entry = trade.entryOptPx,
                    stop = initialSlPx,
                    target1 = t1Px,
                    explicitT2 = t2SeedPx,
                    isLong = isLongContract
                )
            }
            val markPx = (if (isClosed) trade.exitOptPx else trade.lastMarkOptPx).takeIf { it > 0.0 } ?: trade.entryOptPx
            val progress = remember(trade.entryOptPx, trade.activeSlOptPx, levels.t1, markPx, isLongContract) {
                SignalProgressMath.compute(
                    entry = trade.entryOptPx,
                    stop = trade.activeSlOptPx,
                    target = levels.t1,
                    liveLtp = markPx,
                    isLong = isLongContract
                )
            }
            val stopMoved = abs(trade.activeSlOptPx - initialSlPx) > 0.01
            StopEntryTargetProgressSection(
                metrics = progress,
                stopText = "$cur${gbFmt2(trade.activeSlOptPx)}",
                entryText = "$cur${gbFmt2(trade.entryOptPx)}",
                targetText = "$cur${gbFmt2(levels.t1)}",
                stopLabel = if (trade.highestStage >= 2) "Trail SL" else if (trade.highestStage >= 1) "Dyn BE" else "Stop",
                entryLabel = "Entry",
                targetLabel = "Target",
                secondaryTargetsNote = SignalLifecycleMath.formatSecondaryTargetsNote(
                    levels = levels,
                    formatPrice = { "$cur${gbFmt2(it)}" },
                    originalStopText = if (stopMoved) "$cur${gbFmt2(initialSlPx)}" else null,
                    extraSuffix = if (isClosed && trade.exitReason.isNotBlank()) trade.exitReason else null
                )
            )
            Spacer(Modifier.height(6.dp))
            val jTiming = buildList {
                if (trade.entryTime.isNotBlank()) add("Entry ${trade.entryTime}")
                if (trade.t1ExitTime.isNotBlank()) add("T1 ${trade.t1ExitTime}")
                if (isClosed && trade.exitTime.isNotBlank()) {
                    add("Closed ${trade.exitTime}")
                } else if (trade.lastCheckTime.isNotBlank()) {
                    add("Check ${trade.lastCheckTime}")
                }
            }.joinToString(" · ").ifBlank { trade.date }
            val jStatus = when {
                isClosed && trade.netR >= 1.5 -> "CLOSED · T3"
                isClosed && trade.netR < 0.0 -> "CLOSED · SL"
                isClosed -> "CLOSED"
                trade.highestStage >= 2 -> "T1 · TRAIL"
                trade.highestStage >= 1 -> "SL AT COST"
                else -> "TRIGGERED"
            }
            SignalLifecycleTimingRow(
                timingLine = jTiming,
                statusLabel = jStatus,
                isClosed = isClosed,
                isTriggered = true,
                isTrailOrCost = trade.highestStage >= 1
            )
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                GbPriceCol("ENTRY", "$cur${gbFmt2(trade.entryOptPx)}", MaterialTheme.colorScheme.onSurface)
                GbPriceCol(if (isClosed) "EXIT" else "MARK", "$cur${gbFmt2(if (isClosed) trade.exitOptPx else trade.lastMarkOptPx)}", if (isClosed) accent else MaterialTheme.colorScheme.onSurface)
                GbPriceCol("STAGE", GammaBlastEngine.stageLabel(trade.highestStage), MaterialTheme.colorScheme.secondary)
            }
            if (isClosed) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Gross ${gbSignedInr(trade.grossInr, cur)} · Fees -$cur${gbFmt2(trade.costsInr)} · Net ${gbSignedInr(trade.netInr, cur)} · ${trade.exitReason}",
                    style = MonoPriceSmall,
                    color = accent
                )
            } else if (onForceClose != null) {
                TextButton(onClick = onForceClose) { Text("Force Close") }
            }
        }
    }
}

@Composable
private fun GbPerformanceHeroCard(all: GammaBlastEdgeRow, closedTrades: List<GammaBlastTrade>) {
    val colors = LocalTradingColors.current
    val equityPoints = remember(closedTrades) {
        var cum = 0.0
        listOf(0.0) + closedTrades.map {
            cum += it.netR
            cum
        }
    }
    val lineColor = if (all.totalNetR >= 0.0) colors.bullish else colors.bearish
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("CUMULATIVE NET R", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
            Text(gbSignedR(all.totalNetR), style = MaterialTheme.typography.displaySmall, color = lineColor)
            Text(
                "Net ${gbSignedInr(all.totalNetInr)} · Win ${gbFmt1(all.winRatePct)}% · PF ${gbFmt2(all.profitFactor)} · Kelly ${gbFmt1(all.kellyPct)}%",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            if (equityPoints.size >= 2) {
                Canvas(modifier = Modifier.fillMaxWidth().height(84.dp)) {
                    val minV = equityPoints.minOrNull() ?: 0.0
                    val maxV = equityPoints.maxOrNull() ?: 1.0
                    val span = (maxV - minV).coerceAtLeast(0.5)
                    val zeroY = size.height - (((0.0 - minV) / span) * size.height).toFloat()
                    drawLine(colors.border, Offset(0f, zeroY), Offset(size.width, zeroY), strokeWidth = 1.5f)
                    val path = Path()
                    equityPoints.forEachIndexed { idx, v ->
                        val x = (idx.toFloat() / (equityPoints.size - 1).coerceAtLeast(1)) * size.width
                        val y = size.height - (((v - minV) / span) * (size.height - 8f)).toFloat() - 4f
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color = lineColor, style = Stroke(width = 3.5f, cap = StrokeCap.Round))
                }
            }
        }
    }
}

@Composable
private fun GbPerfSummaryLine(row: GammaBlastEdgeRow, isTotal: Boolean) {
    val colors = LocalTradingColors.current
    val col = if (row.avgNetR > 0) colors.bullish else if (row.avgNetR < 0) colors.bearish else MaterialTheme.colorScheme.onSurface
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                row.label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isTotal) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isTotal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            Text("N=${row.closedCount}", style = MonoPriceSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(3.dp))
        Text("90% CI [${gbSignedR(row.ci90LowR)}, ${gbSignedR(row.ci90HighR)}] · Kelly ${gbFmt1(row.kellyPct)}%", style = MonoPriceSmall, color = col)
        Text("MC P(>0): ${gbFmt1(row.mcProbProfitPct)}% · Med ${gbSignedR(row.mcMedianR)} · P95 DD -${gbFmt2(row.mcP95MaxDdR)}R", style = MonoPriceSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun GbPriceCol(label: String, value: String, valueColor: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 0.6.sp)
        Text(value, style = MonoPriceMedium, color = valueColor)
    }
}

@Composable
private fun GbSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
        )
    }
}

@Composable
private fun GbCard(title: String, subtitle: String? = null, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = LocalTradingColors.current.cardElevated),
        border = BorderStroke(1.dp, LocalTradingColors.current.border)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun GbEmptyCard(title: String, body: String) {
    GbCard(title = title) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Rounded.AutoGraph, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(28.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun gbFmt0(v: Double): String = String.format(Locale.US, "%.0f", v)
private fun gbFmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
private fun gbFmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
private fun gbSigned1(v: Double): String = (if (v >= 0.0) "+" else "") + gbFmt1(v)
private fun gbSignedPct(v: Double): String = (if (v >= 0.0) "+" else "") + gbFmt2(v) + "%"
private fun gbSignedR(v: Double): String = (if (v >= 0.0) "+" else "") + gbFmt2(v) + "R"
private fun gbSignedInr(v: Double, currency: String = "₹"): String =
    (if (v >= 0.0) "+$currency" else "-$currency") + gbFmt0(abs(v))
