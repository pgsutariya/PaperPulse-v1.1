package com.example.ui.screens.strategy

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.model.OrderSide
import com.example.domain.model.Position
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.TrailingAtrCalculator
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

private val TRAILING_TIMEFRAMES = listOf(Timeframe.M5, Timeframe.M15, Timeframe.H1, Timeframe.D1)
private val TRAILING_ATR_PERIODS = listOf(7, 14, 21)
private val TRAILING_LADDER_STEP_COUNTS = listOf(3, 4, 6, 8)

@Composable
internal fun TrailingAtrPane(
    state: StrategyWorkbenchUiState,
    viewModel: StrategyWorkbenchViewModel
) {
    val colors = LocalTradingColors.current
    val selectedPos = state.trailingPositionId?.let { id -> state.positions.firstOrNull { it.id == id } }
    val selectedInst = state.instruments.firstOrNull { it.symbol == state.trailingSymbol }
    val currency = selectedInst?.segment?.currencySymbol ?: selectedPos?.segment?.currencySymbol ?: "₹"

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("workbench_trailing_atr")
    ) {
        // 1. Active Positions Quick Selector (or Manual Symbol Picker)
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoGraph,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Dynamic ATR Trailing SL & Target Calculator",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Computes optimal volatility-adjusted trailing stop-loss and trailing target step distances from Wilder ATR for your active positions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))

                    if (state.positions.isNotEmpty()) {
                        Text(
                            text = "Active Open Positions (${state.positions.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            state.positions.forEach { pos ->
                                ActivePositionChip(
                                    pos = pos,
                                    selected = pos.id == state.trailingPositionId,
                                    onClick = { viewModel.selectTrailingPosition(pos) }
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, colors.border.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No active open positions right now — pick any instrument below to model optimal ATR trailing steps.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    // Instrument picker for manual / what-if modeling
                    WorkbenchPickerButton(
                        label = if (selectedPos != null) "Position Symbol (or switch to manual)" else "Instrument",
                        selected = state.trailingSymbol,
                        options = state.instruments.map { it.symbol },
                        optionLabel = { sym ->
                            val i = state.instruments.firstOrNull { it.symbol == sym }
                            if (i != null) "${i.symbol} — ${i.displayName}" else sym
                        },
                        onPick = viewModel::selectTrailingManualSymbol
                    )

                    Spacer(Modifier.height(8.dp))

                    // Direction chips + Sync Live ATR button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = state.trailingIsLong,
                            onClick = { viewModel.setTrailingIsLong(true) },
                            label = { Text("LONG / BUY") },
                            modifier = Modifier.testTag("trailing_side_long"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.bullishContainer,
                                selectedLabelColor = colors.bullish
                            )
                        )
                        FilterChip(
                            selected = !state.trailingIsLong,
                            onClick = { viewModel.setTrailingIsLong(false) },
                            label = { Text("SHORT / SELL") },
                            modifier = Modifier.testTag("trailing_side_short"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.bearishContainer,
                                selectedLabelColor = colors.bearish
                            )
                        )
                        Spacer(Modifier.weight(1f))
                        OutlinedButton(
                            onClick = viewModel::refreshTrailingAtrFromMarket,
                            modifier = Modifier.testTag("trailing_sync_atr_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Sync live ATR",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Sync ATR")
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkbenchNumberField("Entry", state.trailingEntry, viewModel::setTrailingEntry, Modifier.weight(1f))
                        WorkbenchNumberField("Live LTP", state.trailingLtp, viewModel::setTrailingLtp, Modifier.weight(1f))
                        WorkbenchNumberField("Qty", state.trailingQuantity, viewModel::setTrailingQuantity, Modifier.weight(0.8f))
                    }
                }
            }
        }

        // 2. ATR Timeframe, Period, Profile & Multipliers Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "ATR Parameters & Trailing Profile",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(8.dp))

                    // Timeframe & ATR Period chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("TF:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TRAILING_TIMEFRAMES.forEach { tf ->
                            FilterChip(
                                selected = state.trailingTimeframe == tf,
                                onClick = { viewModel.setTrailingTimeframe(tf) },
                                label = { Text(tf.label) },
                                modifier = Modifier.testTag("trailing_tf_${tf.name.lowercase(Locale.US)}")
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("ATR:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TRAILING_ATR_PERIODS.forEach { p ->
                            FilterChip(
                                selected = state.trailingAtrPeriod == p,
                                onClick = { viewModel.setTrailingAtrPeriod(p) },
                                label = { Text("$p") },
                                modifier = Modifier.testTag("trailing_atr_period_$p")
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // Trailing Profile presets
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TrailingAtrCalculator.TrailingProfile.entries.forEach { profile ->
                            FilterChip(
                                selected = state.trailingProfile == profile,
                                onClick = { viewModel.setTrailingProfile(profile) },
                                label = { Text(profile.label) },
                                modifier = Modifier.testTag("trailing_profile_${profile.name.lowercase(Locale.US)}")
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkbenchNumberField("ATR(${state.trailingAtrPeriod})", state.trailingAtr, viewModel::setTrailingAtr, Modifier.weight(1f))
                        WorkbenchNumberField("SL × ATR", state.trailingSlMult, viewModel::setTrailingSlMult, Modifier.weight(1f))
                        WorkbenchNumberField("TSL Step ×", state.trailingTslStepMult, viewModel::setTrailingTslStepMult, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkbenchNumberField("Target × ATR", state.trailingTargetMult, viewModel::setTrailingTargetMult, Modifier.weight(1f))
                        WorkbenchNumberField("Tgt Step ×", state.trailingTargetStepMult, viewModel::setTrailingTargetStepMult, Modifier.weight(1f))
                        WorkbenchNumberField("BE Lock ×", state.trailingActivationAtr, viewModel::setTrailingActivationAtr, Modifier.weight(1f))
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-Adapt to Volatility Regime",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Widens steps in high-ATR regimes to reduce wick stop-outs",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.trailingAutoAdaptVol,
                            onCheckedChange = viewModel::setTrailingAutoAdaptVol,
                            modifier = Modifier.testTag("trailing_auto_adapt_switch")
                        )
                    }

                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider(color = colors.border.copy(alpha = 0.4f))
                    Spacer(Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto Trailing Target Steps",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Live-recalculates stepped targets & arms pullback lock when inputs change",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.trailingAutoTargetSteps,
                            onCheckedChange = viewModel::setTrailingAutoTargetSteps,
                            modifier = Modifier.testTag("trailing_auto_target_switch")
                        )
                    }

                    if (state.trailingAutoTargetSteps) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Mode:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TrailingAtrCalculator.TrailingTargetStepMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = state.trailingTargetStepMode == mode,
                                    onClick = { viewModel.setTrailingTargetStepMode(mode) },
                                    label = { Text(mode.label) },
                                    modifier = Modifier.testTag("trailing_target_mode_${mode.name.lowercase(Locale.US)}")
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Text("Steps:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TRAILING_LADDER_STEP_COUNTS.forEach { count ->
                                FilterChip(
                                    selected = state.trailingLadderSteps == count,
                                    onClick = { viewModel.setTrailingLadderSteps(count) },
                                    label = { Text("$count") },
                                    modifier = Modifier.testTag("trailing_ladder_steps_$count")
                                )
                            }
                        }
                        Text(
                            text = state.trailingTargetStepMode.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = colors.border.copy(alpha = 0.4f))
                    Spacer(Modifier.height(8.dp))

                    val hasCustomOverrides = state.trailingCustomTslStepDist.isNotBlank() ||
                        state.trailingCustomTargetStepDist.isNotBlank() ||
                        (state.trailingStepMultiplier.toDoubleOrNull()?.let { it != 1.0 } == true) ||
                        (state.trailingRStepIncrement.toDoubleOrNull()?.let { it != 0.5 } == true)

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, colors.border.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("trailing_custom_steps_section")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Custom Step Increments & Multipliers",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Leave distance blank to auto-derive from ATR; multiplier scales each consecutive step.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (hasCustomOverrides) {
                                    TextButton(
                                        onClick = viewModel::resetCustomTrailingStepOverrides,
                                        modifier = Modifier.testTag("trailing_reset_custom_steps_button")
                                    ) {
                                        Text("Reset")
                                    }
                                }
                            }

                            CustomStepInputField(
                                label = "TSL Step Inc ($currency)",
                                value = state.trailingCustomTslStepDist,
                                placeholder = "Auto ATR",
                                onValueChange = viewModel::setTrailingCustomTslStepDist,
                                tag = "trailing_custom_tsl_step_input",
                                modifier = Modifier.fillMaxWidth()
                            )
                            QuickIncrementRow(
                                label = "TSL Nudge",
                                tagPrefix = "trailing_tsl_nudge",
                                onNudge = viewModel::nudgeTrailingCustomTslStepDist
                            )

                            CustomStepInputField(
                                label = "Target Step Inc ($currency)",
                                value = state.trailingCustomTargetStepDist,
                                placeholder = "Auto",
                                onValueChange = viewModel::setTrailingCustomTargetStepDist,
                                tag = "trailing_custom_tgt_step_input",
                                modifier = Modifier.fillMaxWidth()
                            )
                            QuickIncrementRow(
                                label = "Tgt Nudge",
                                tagPrefix = "trailing_tgt_nudge",
                                onNudge = viewModel::nudgeTrailingCustomTargetStepDist
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CustomStepInputField(
                                    label = "Step Mult ×",
                                    value = state.trailingStepMultiplier,
                                    placeholder = "1.00",
                                    onValueChange = viewModel::setTrailingStepMultiplier,
                                    tag = "trailing_step_multiplier_input",
                                    modifier = Modifier.weight(1f)
                                )
                                CustomStepInputField(
                                    label = "R-Step Size (R)",
                                    value = state.trailingRStepIncrement,
                                    placeholder = "0.50",
                                    onValueChange = viewModel::setTrailingRStepIncrement,
                                    tag = "trailing_r_step_increment_input",
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            state.trailingPlan?.let { previewPlan ->
                                Spacer(Modifier.height(2.dp))
                                TrailingAtrPreviewChart(
                                    plan = previewPlan,
                                    currency = currency,
                                    recentCandles = state.trailingRecentCandles
                                )
                            }

                            HorizontalDivider(color = colors.border.copy(alpha = 0.35f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                ) {
                                    Text(
                                        text = "Preset: ${state.trailingPresetSource}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                OutlinedButton(
                                    onClick = viewModel::saveTrailingPresetForSymbol,
                                    modifier = Modifier.testTag("trailing_save_symbol_preset_button")
                                ) {
                                    Text("Save ${state.trailingSymbol.ifBlank { "Symbol" }}")
                                }
                                OutlinedButton(
                                    onClick = viewModel::saveTrailingPresetAsGlobal,
                                    modifier = Modifier.testTag("trailing_save_global_preset_button")
                                ) {
                                    Text("Save Global")
                                }
                                if (state.trailingHasSymbolPreset) {
                                    TextButton(
                                        onClick = viewModel::clearTrailingPresetForSymbol,
                                        modifier = Modifier.testTag("trailing_clear_symbol_preset_button")
                                    ) {
                                        Text("Use Global")
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = viewModel::calculateTrailingPlan,
                            modifier = Modifier.testTag("workbench_calculate_trailing_button")
                        ) {
                            Text("Calculate Optimal Steps")
                        }
                        if (selectedPos != null && state.trailingPlan != null) {
                            Button(
                                onClick = viewModel::applyTrailingPlanToActivePosition,
                                modifier = Modifier.testTag("workbench_apply_trailing_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Apply to Position")
                            }
                        }
                    }

                    state.trailingError?.let { err ->
                        Spacer(Modifier.height(8.dp))
                        Text(err, style = MaterialTheme.typography.bodySmall, color = colors.bearish)
                    }
                }
            }
        }

        // 3. Computed Optimal Trailing Plan & Step Ladder
        state.trailingPlan?.let { plan ->
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${plan.symbol} · ${if (plan.isLong) "LONG" else "SHORT"} ATR Plan",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = when (plan.regime) {
                                    TrailingAtrCalculator.VolatilityRegime.LOW -> colors.bullishContainer
                                    TrailingAtrCalculator.VolatilityRegime.NORMAL -> MaterialTheme.colorScheme.primaryContainer
                                    TrailingAtrCalculator.VolatilityRegime.ELEVATED -> colors.amber.copy(alpha = 0.18f)
                                    TrailingAtrCalculator.VolatilityRegime.HIGH -> colors.bearishContainer
                                }
                            ) {
                                Text(
                                    text = "${plan.regime.label} (${fmt2(plan.atrPercentOfLtp)}% ATR · ${fmt2(plan.regimeScaleApplied)}×)",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = plan.regime.guidance,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))

                        // Highlight cards for Trailing SL & Trailing Target Step Distances
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetricHighlightBox(
                                title = "Trailing Stop-Loss",
                                price = "$currency${fmtBd(plan.dynamicTrailingStopLoss)}",
                                stepText = "Optimal Step: $currency${fmtBd(plan.optimalTslStepDistance)} (${fmt2(plan.optimalTslStepPercent)}%)",
                                accent = colors.bearish,
                                icon = Icons.Rounded.Shield,
                                modifier = Modifier.weight(1f)
                            )
                            MetricHighlightBox(
                                title = "Trailing Target",
                                price = "$currency${fmtBd(plan.optimalTargetPrice)}",
                                stepText = "Trail Step: $currency${fmtBd(plan.optimalTargetStepDistance)} (${fmt2(plan.optimalTargetStepPercent)}%)",
                                accent = colors.bullish,
                                icon = Icons.AutoMirrored.Rounded.TrendingUp,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(Modifier.height(8.dp))
                        AutoTargetStatusStrip(plan = plan, currency = currency)

                        Spacer(Modifier.height(10.dp))
                        TrailingStatRow("ATR(${plan.atrPeriod})", "$currency${fmtBd(plan.atr)} (${fmt2(plan.atrPercentOfLtp)}% of LTP)")
                        TrailingStatRow("Initial Protective SL", "$currency${fmtBd(plan.initialStopLoss)}")
                        TrailingStatRow(
                            label = "Breakeven Lock Trigger",
                            value = "$currency${fmtBd(plan.breakevenTriggerPrice)}" +
                                if (plan.isBreakevenLocked) "  (LOCKED)" else "",
                            valueColor = if (plan.isBreakevenLocked) colors.bullish else Color.Unspecified
                        )
                        TrailingStatRow("Risk : Reward", "1 : ${fmt2(plan.riskRewardRatio)}")
                        TrailingStatRow(
                            label = "Unrealised P&L (${plan.quantity} qty)",
                            value = signedMoney(plan.unrealisedPnl, currency),
                            valueColor = if (plan.unrealisedPnl >= BigDecimal.ZERO) colors.bullish else colors.bearish
                        )
                        TrailingStatRow(
                            label = "Locked P&L at Dynamic SL",
                            value = signedMoney(plan.lockedPnlAtStop, currency),
                            valueColor = if (plan.lockedPnlAtStop >= BigDecimal.ZERO) colors.bullish else colors.bearish
                        )
                        TrailingStatRow(
                            label = "Projected P&L at Target",
                            value = signedMoney(plan.projectedPnlAtTarget, currency),
                            valueColor = colors.bullish
                        )
                    }
                }
            }

            // 4. Multi-Step Ratchet Ladder Card
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Automatic Trailing Target Steps",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (plan.autoTargetStepsEnabled) colors.bullishContainer else MaterialTheme.colorScheme.surfaceContainerHighest
                            ) {
                                Text(
                                    text = if (plan.autoTargetStepsEnabled) "${plan.targetStepMode.label} · ${plan.stepLadder.size} steps" else "Manual",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (plan.autoTargetStepsEnabled) colors.bullish else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Stepped SL ratchets, target expansions, and pullback lock floors as LTP advances. Tap Apply on any step to arm it on your selected position.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            plan.stepLadder.forEach { step ->
                                TrailingTargetStepCard(
                                    step = step,
                                    currency = currency,
                                    canApply = selectedPos != null,
                                    onApply = { viewModel.applyTrailingStepToActivePosition(step) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoTargetStatusStrip(
    plan: TrailingAtrCalculator.Plan,
    currency: String
) {
    val colors = LocalTradingColors.current
    val allLocked = plan.stepLadder.isNotEmpty() &&
        plan.stepLadder.all { it.stepStatus == TrailingAtrCalculator.TrailingStepStatus.LOCKED }
    val statusText = when {
        !plan.autoTargetStepsEnabled -> "Auto target steps paused — fixed target only"
        allLocked -> "All ${plan.stepLadder.size} target steps cleared"
        plan.activeTargetStepNumber > 0 -> "Step #${plan.activeTargetStepNumber} active"
        else -> "Waiting for profit trigger (${currency}${fmtBd(plan.breakevenTriggerPrice)})"
    }
    val accent = when {
        !plan.autoTargetStepsEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
        allLocked || plan.activeTargetStepNumber > 0 -> colors.bullish
        else -> colors.amber
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = accent.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.3f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("trailing_auto_target_status_strip")
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
                Text(
                    text = plan.targetStepMode.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Pullback Lock: $currency${fmtBd(plan.targetPullbackExitTrigger)}",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Next: ${plan.nextTargetStepTrigger?.let { "$currency${fmtBd(it)}" } ?: "Done"}",
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (plan.usedCustomTslStep || plan.usedCustomTargetStep || plan.customStepMultiplierApplied != 1.0) {
                val badges = buildList {
                    if (plan.usedCustomTslStep) add("Custom TSL Inc")
                    if (plan.usedCustomTargetStep) add("Custom Tgt Inc")
                    if (plan.customStepMultiplierApplied != 1.0) add("${fmt2(plan.customStepMultiplierApplied)}× Prog. Step")
                }
                Text(
                    text = "Active overrides: ${badges.joinToString(" · ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun CustomStepInputField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    tag: String,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, maxLines = 1) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        textStyle = MonoPriceSmall,
        modifier = modifier.testTag(tag)
    )
}

private val QUICK_STEP_DELTAS = listOf(-10, -5, -1, 1, 5, 10)

@Composable
private fun QuickIncrementRow(
    label: String,
    tagPrefix: String,
    onNudge: (Double) -> Unit
) {
    val colors = LocalTradingColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 52.dp)
        )
        QUICK_STEP_DELTAS.forEach { delta ->
            val isPositive = delta > 0
            val text = if (isPositive) "+$delta" else "$delta"
            val tagSuffix = if (isPositive) "plus_$delta" else "minus_${-delta}"
            val accent = if (isPositive) colors.bullish else colors.bearish
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("${tagPrefix}_$tagSuffix")
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onNudge(delta.toDouble()) }
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accent.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = text,
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TrailingTargetStepCard(
    step: TrailingAtrCalculator.TrailingStepProjection,
    currency: String,
    canApply: Boolean,
    onApply: () -> Unit
) {
    val colors = LocalTradingColors.current
    val statusColor = when (step.stepStatus) {
        TrailingAtrCalculator.TrailingStepStatus.LOCKED -> colors.bullish
        TrailingAtrCalculator.TrailingStepStatus.ACTIVE -> MaterialTheme.colorScheme.primary
        TrailingAtrCalculator.TrailingStepStatus.UPCOMING -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = when (step.stepStatus) {
        TrailingAtrCalculator.TrailingStepStatus.LOCKED -> colors.bullish.copy(alpha = 0.55f)
        TrailingAtrCalculator.TrailingStepStatus.ACTIVE -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        TrailingAtrCalculator.TrailingStepStatus.UPCOMING -> colors.border.copy(alpha = 0.45f)
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (step.stepStatus == TrailingAtrCalculator.TrailingStepStatus.ACTIVE) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("trailing_step_card_${step.stepNumber}")
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Step #${step.stepNumber}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = statusColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = step.stepStatus.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "${fmt2(step.rewardMultipleR)}R",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.bullish
                    )
                }
                if (canApply) {
                    OutlinedButton(
                        onClick = onApply,
                        modifier = Modifier.testTag("trailing_apply_step_${step.stepNumber}")
                    ) {
                        Text("Apply")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StepMetricCell("LTP Trigger", "$currency${fmtBd(step.triggerPrice)}", Modifier.weight(1f))
                StepMetricCell("New SL", "$currency${fmtBd(step.newStopLoss)}", Modifier.weight(1f), colors.bearish)
                StepMetricCell("New Target", "$currency${fmtBd(step.newTrailingTarget)}", Modifier.weight(1f), colors.bullish)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StepMetricCell("Pullback Lock", "$currency${fmtBd(step.targetPullbackTrigger)}", Modifier.weight(1f))
                StepMetricCell(
                    label = "Locked P&L",
                    value = signedMoney(step.lockedPnl, currency),
                    modifier = Modifier.weight(1f),
                    valueColor = if (step.lockedPnl >= BigDecimal.ZERO) colors.bullish else colors.bearish
                )
                StepMetricCell(
                    label = "Target P&L",
                    value = signedMoney(step.projectedTargetPnl, currency),
                    modifier = Modifier.weight(1f),
                    valueColor = colors.bullish
                )
            }
        }
    }
}

@Composable
private fun StepMetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = Color.Unspecified
) {
    Column(modifier = modifier) {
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

@Composable
private fun ActivePositionChip(
    pos: Position,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalTradingColors.current
    val isBuy = pos.side == OrderSide.BUY
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text("${pos.symbol} · ${if (isBuy) "LONG" else "SHORT"} ${pos.quantity}")
        },
        modifier = Modifier.testTag("trailing_pos_chip_${pos.symbol}"),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = if (isBuy) colors.bullishContainer else colors.bearishContainer,
            selectedLabelColor = if (isBuy) colors.bullish else colors.bearish
        )
    )
}

@Composable
private fun MetricHighlightBox(
    title: String,
    price: String,
    stepText: String,
    accent: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = 0.09f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
                Text(title, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = accent)
            }
            Text(price, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = accent)
            Text(stepText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TrailingStatRow(label: String, value: String, valueColor: Color = Color.Unspecified) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = valueColor
        )
    }
}

private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)

private fun fmtBd(v: BigDecimal): String = v.setScale(2, RoundingMode.HALF_UP).toPlainString()

private fun signedMoney(v: BigDecimal, currency: String): String {
    val sign = if (v >= BigDecimal.ZERO) "+" else "-"
    return "$sign$currency${v.abs().setScale(2, RoundingMode.HALF_UP).toPlainString()}"
}
