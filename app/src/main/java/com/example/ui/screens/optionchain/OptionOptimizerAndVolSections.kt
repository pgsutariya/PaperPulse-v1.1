package com.example.ui.screens.optionchain

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.options.OptimizedStrategyCandidate
import com.example.domain.options.OptionsOptimizerAndVolEngine
import com.example.domain.options.RepairPositionSide
import com.example.domain.options.StrategyLeg
import com.example.domain.options.StrategyOptimizerInput
import com.example.domain.options.StrategyRepairInput
import com.example.domain.options.StrategyRepairPlan
import com.example.domain.options.VolGridSnapshot
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Interactive **Strategy Optimizer** view: pick target move %, horizon days, and risk budget
 * to rank multi-leg option structures and load the winner directly into the Strategy Builder.
 */
@Composable
internal fun StrategyOptimizerSection(
    snapshot: OptionChainSnapshot,
    onLoadIntoBuilder: (List<StrategyLeg>, String) -> Unit
) {
    val tradingColors = LocalTradingColors.current
    var targetMovePct by rememberSaveable { mutableDoubleStateOf(2.0) }
    var horizonDays by rememberSaveable { mutableDoubleStateOf(2.0) }
    var maxRiskK by rememberSaveable { mutableDoubleStateOf(50.0) }

    val baseDteDays = remember(snapshot.expiry, snapshot.updatedAtMillis) {
        (OptionGreeksCalculator.parseExpiryToYears(snapshot.expiry, snapshot.updatedAtMillis) * 365.0)
            .coerceIn(1.0, 90.0)
    }
    val safeHorizon = horizonDays.coerceIn(0.5, baseDteDays)

    val candidates = remember(snapshot, targetMovePct, safeHorizon, maxRiskK) {
        OptionsOptimizerAndVolEngine.optimizeStrategies(
            snapshot = snapshot,
            input = StrategyOptimizerInput(
                targetSpotMovePercent = targetMovePct,
                horizonDays = safeHorizon,
                maxRiskRupees = maxRiskK * 1000.0
            )
        )
    }
    val targetSpot = snapshot.spotPrice.toDouble() * (1.0 + targetMovePct / 100.0)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("strategy_optimizer_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "opt_controls") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Strategy Optimizer",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Target Spot ${String.format(Locale.US, "%.0f", targetSpot)} (${String.format(Locale.US, "%+.1f%%", targetMovePct)}) in ${String.format(Locale.US, "%.1f", safeHorizon)}d",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OptSliderRow(
                        label = "Target Move",
                        valueText = String.format(Locale.US, "%+.1f%%", targetMovePct),
                        value = targetMovePct.toFloat(),
                        range = -8f..8f,
                        onChange = { targetMovePct = it.toDouble() },
                        tag = "opt_target_move_slider"
                    )
                    OptSliderRow(
                        label = "Horizon (Days)",
                        valueText = String.format(Locale.US, "%.1fd", safeHorizon),
                        value = safeHorizon.toFloat(),
                        range = 0.5f..max(baseDteDays.toFloat(), 1f),
                        onChange = { horizonDays = it.toDouble() },
                        tag = "opt_horizon_slider"
                    )
                    OptSliderRow(
                        label = "Max Risk Budget",
                        valueText = "₹${String.format(Locale.US, "%.0fK", maxRiskK)}",
                        value = maxRiskK.toFloat(),
                        range = 10f..250f,
                        onChange = { maxRiskK = it.toDouble() },
                        tag = "opt_budget_slider"
                    )
                }
            }
        }

        items(candidates, key = { it.id }) { cand ->
            OptimizedCandidateCard(
                candidate = cand,
                onLoad = { onLoadIntoBuilder(cand.legs, cand.name) }
            )
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun OptimizedCandidateCard(
    candidate: OptimizedStrategyCandidate,
    onLoad: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val pnlColor = if (candidate.projectedPnlAtTargetRupees >= 0.0) tradingColors.bullish else tradingColors.bearish
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (candidate.fitsBudget && candidate.projectedPnlAtTargetRupees > 0.0) tradingColors.bullish.copy(alpha = 0.45f)
            else tradingColors.border
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("opt_candidate_${candidate.id}")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(candidate.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = "${candidate.biasLabel} • ${candidate.legs.size} leg(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = (if (candidate.fitsBudget) tradingColors.bullish else tradingColors.amber).copy(alpha = 0.14f)
                ) {
                    Text(
                        text = if (candidate.fitsBudget) "In Budget" else "Over Budget",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (candidate.fitsBudget) tradingColors.bullish else tradingColors.amber,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(candidate.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LabMiniStat("Target P&L", formatRupeesSigned(candidate.projectedPnlAtTargetRupees), pnlColor)
                LabMiniStat(
                    "Max Loss",
                    candidate.maxLossRupees?.let { "₹${formatCompact(it)}" } ?: "Uncapped",
                    tradingColors.bearish
                )
                LabMiniStat(
                    "ROI / Risk",
                    String.format(Locale.US, "%+.0f%%", candidate.roiOnRiskPercent),
                    pnlColor
                )
                LabMiniStat(
                    if (candidate.netCreditOrDebitRupees >= 0) "Credit" else "Debit",
                    "₹${formatCompact(abs(candidate.netCreditOrDebitRupees))}",
                    MaterialTheme.colorScheme.onSurface
                )
            }
            OutlinedButton(
                onClick = onLoad,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("opt_load_${candidate.id}")
            ) {
                Text("Load into Strategy Builder")
            }
        }
    }
}

/**
 * Interactive **Strategy Repair** view: input an underwater Long or Short position entry price
 * and generate 1×2 Ratio Repair and Protective Collar recovery structures.
 */
@Composable
internal fun StrategyRepairSection(snapshot: OptionChainSnapshot) {
    val tradingColors = LocalTradingColors.current
    val spot = snapshot.spotPrice.toDouble()
    var side by rememberSaveable { mutableStateOf(RepairPositionSide.LONG) }
    var entryText by rememberSaveable(snapshot.underlying) {
        mutableStateOf(String.format(Locale.US, "%.0f", spot * 1.04))
    }

    val entryVal = entryText.toDoubleOrNull()?.takeIf { it > 0.0 } ?: (spot * 1.04)
    val lotSize = snapshot.rows.firstNotNullOfOrNull { it.call?.lotSize ?: it.put?.lotSize } ?: 75
    val plans = remember(snapshot, side, entryVal) {
        OptionsOptimizerAndVolEngine.generateRepairPlans(
            snapshot = snapshot,
            input = StrategyRepairInput(
                side = side,
                entryPrice = entryVal,
                currentSpot = spot,
                quantity = lotSize
            )
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("strategy_repair_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "repair_controls") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Strategy Repair Generator", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Current Spot: ${String.format(Locale.US, "%.2f", spot)} • Drawdown: ${String.format(Locale.US, "%+.2f", if (side == RepairPositionSide.LONG) spot - entryVal else entryVal - spot)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RepairPositionSide.entries.forEach { s ->
                            FilterChip(
                                selected = side == s,
                                onClick = {
                                    side = s
                                    val defaultEntry = if (s == RepairPositionSide.LONG) spot * 1.04 else spot * 0.96
                                    entryText = String.format(Locale.US, "%.0f", defaultEntry)
                                },
                                label = { Text(s.label) },
                                modifier = Modifier.testTag("repair_side_${s.name.lowercase()}")
                            )
                        }
                    }
                    OutlinedTextField(
                        value = entryText,
                        onValueChange = { entryText = it },
                        label = { Text("Your Underwater Entry Price") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("repair_entry_input")
                    )
                }
            }
        }

        items(plans, key = { it.title }) { plan ->
            RepairPlanCard(plan = plan)
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun RepairPlanCard(plan: StrategyRepairPlan) {
    val tradingColors = LocalTradingColors.current
    val flowColor = if (plan.netPremiumPerUnit >= 0.0) tradingColors.bullish else tradingColors.bearish
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(plan.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text(
                        text = plan.styleTag,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(plan.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(color = tradingColors.border)
            plan.legs.forEach { leg ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "${leg.side.name} ${leg.lots}× ${leg.strikePrice.stripTrailingZeros().toPlainString()} ${leg.optionType.label}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (leg.side == com.example.domain.model.OrderSide.BUY) tradingColors.bullish else tradingColors.bearish
                    )
                    Text("LTP ${String.format(Locale.US, "%.2f", leg.ltp)}", style = MonoPriceSmall)
                }
            }
            HorizontalDivider(color = tradingColors.border)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LabMiniStat(
                    if (plan.netPremiumPerUnit >= 0) "Net Credit/u" else "Net Debit/u",
                    String.format(Locale.US, "%+.2f", plan.netPremiumPerUnit),
                    flowColor
                )
                LabMiniStat("New BE", String.format(Locale.US, "%.0f", plan.repairedBreakeven), MaterialTheme.colorScheme.primary)
                LabMiniStat("Cap / Floor", plan.profitCapPrice?.let { String.format(Locale.US, "%.0f", it) } ?: "—", tradingColors.amber)
            }
            Text(plan.riskWarning, style = MaterialTheme.typography.labelSmall, color = tradingColors.amber)
        }
    }
}

/**
 * Interactive **Vol Grid & Skew Matrix** showing ATM IV, Put/Call Skew, Butterfly Curvature,
 * Straddle Breakeven %, and a color-coded Moneyness × DTE implied volatility surface table.
 */
@Composable
internal fun VolGridMatrixSection(snapshot: OptionChainSnapshot) {
    val tradingColors = LocalTradingColors.current
    val grid: VolGridSnapshot = remember(snapshot) {
        OptionsOptimizerAndVolEngine.computeVolGrid(snapshot)
    }
    val allIvs = remember(grid) { grid.rows.flatMap { r -> r.cells.map { it.ivPercent } } }
    val minIv = allIvs.minOrNull() ?: 10.0
    val maxIv = max((allIvs.maxOrNull() ?: 25.0), minIv + 1.0)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("vol_grid_matrix_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "vol_summary") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Vol Grid & Skew Matrix • ${grid.expiryLabel}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LabMiniStat("ATM IV", String.format(Locale.US, "%.1f%%", grid.atmIvPercent), MaterialTheme.colorScheme.primary)
                        LabMiniStat(
                            "P-C Skew",
                            String.format(Locale.US, "%+.1f", grid.putCallSkewPts),
                            if (grid.putCallSkewPts >= 0) tradingColors.bearish else tradingColors.bullish
                        )
                        LabMiniStat("Butterfly", String.format(Locale.US, "%+.1f", grid.butterflyCurvaturePts), tradingColors.cryptoCyan)
                        LabMiniStat("Strad BE", String.format(Locale.US, "±%.1f%%", grid.straddleBreakevenPct), tradingColors.amber)
                    }
                }
            }
        }

        item(key = "vol_grid_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("STRIKE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(86.dp))
                grid.dteColumns.forEach { dte ->
                    Text(
                        text = "${dte}D",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        items(grid.rows, key = { it.strikePrice.toPlainString() }) { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(modifier = Modifier.width(82.dp)) {
                    Text(
                        text = row.strikePrice.stripTrailingZeros().toPlainString(),
                        style = MonoPriceSmall,
                        fontWeight = if (row.isAtm) FontWeight.ExtraBold else FontWeight.SemiBold,
                        color = if (row.isAtm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = row.moneynessLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                row.cells.forEach { cell ->
                    val norm = ((cell.ivPercent - minIv) / (maxIv - minIv)).coerceIn(0.0, 1.0).toFloat()
                    val cellColor = when {
                        norm >= 0.66f -> tradingColors.bearish.copy(alpha = 0.22f + norm * 0.25f)
                        norm <= 0.33f -> tradingColors.bullish.copy(alpha = 0.18f + (1f - norm) * 0.2f)
                        else -> tradingColors.amber.copy(alpha = 0.18f)
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(cellColor)
                    ) {
                        Text(
                            text = String.format(Locale.US, "%.1f%%", cell.ivPercent),
                            style = MonoPriceSmall,
                            fontWeight = if (row.isAtm) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }
        item {
            Text(
                text = "Front column uses live chain smile IVs; forward DTE columns apply term-structure decay projection.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun OptSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    tag: String
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Text(valueText, style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(tag)
        )
    }
}

@Composable
private fun LabMiniStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(label, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = color)
    }
}

private fun formatRupeesSigned(v: Double): String {
    val sign = if (v >= 0) "+" else "-"
    return "$sign₹${formatCompact(abs(v))}"
}

private fun formatCompact(v: Double): String = when {
    v >= 100_000.0 -> String.format(Locale.US, "%.2fL", v / 100_000.0)
    v >= 1_000.0 -> String.format(Locale.US, "%.1fK", v / 1_000.0)
    else -> String.format(Locale.US, "%.0f", v)
}
