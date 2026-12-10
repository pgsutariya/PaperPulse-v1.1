package com.example.ui.screens.strategy

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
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
                        Text(
                            text = "Dynamic Trailing Step Ladder",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Projected stop-loss ratchets and target expansions as LTP advances by each ATR trailing step.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(10.dp))

                        Row(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                            Text("Step", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.55f))
                            Text("LTP Trigger", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("New SL", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("New Tgt", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("Locked P&L", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        }
                        HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
                        plan.stepLadder.forEach { step ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "#${step.stepNumber}",
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(0.55f)
                                )
                                Text(
                                    "$currency${fmtBd(step.triggerPrice)}",
                                    style = MonoPriceSmall,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "$currency${fmtBd(step.newStopLoss)}",
                                    style = MonoPriceSmall,
                                    color = colors.bearish,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "$currency${fmtBd(step.newTrailingTarget)}",
                                    style = MonoPriceSmall,
                                    color = colors.bullish,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    signedMoney(step.lockedPnl, currency),
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (step.lockedPnl >= BigDecimal.ZERO) colors.bullish else colors.bearish,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            HorizontalDivider(color = colors.border.copy(alpha = 0.3f))
                        }
                    }
                }
            }
        }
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
