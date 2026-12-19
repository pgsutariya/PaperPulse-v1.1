package com.example.ui.screens.optionchain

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddShoppingCart
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.engine.OptionLegQuote
import com.example.domain.model.OrderSide
import com.example.domain.options.BasketAndScalperCalculator
import com.example.domain.options.BasketOrderLeg
import com.example.domain.options.ScalperRiskGuardrails
import com.example.domain.options.ScalperTradeEvaluation
import com.example.domain.strategy.RiskGuardrailConfig
import com.example.domain.strategy.RiskGuardrailStatus
import com.example.ui.components.RiskDisciplineCard
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

/**
 * Multi-leg Basket Orders tab.
 *
 * Users can import legs from the Strategy Builder, review combined margin and hedge benefit,
 * remove individual legs, and submit all staged legs ONLY after explicit confirmation in a
 * review dialog (zero auto-execution).
 */
@Composable
fun OptionBasketOrderTab(
    state: OptionChainUiState,
    onImportFromStrategyBuilder: () -> Unit,
    onRemoveBasketLeg: (String) -> Unit,
    onClearBasket: () -> Unit,
    onConfirmSubmitBasket: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val summary = state.basketSummary
    var showConfirmDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("option_basket_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Margin & Cashflow Summary Card
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Basket Margin & Cashflow (${summary.legCount} legs)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        if (state.basketLegs.isNotEmpty()) {
                            TextButton(
                                onClick = onClearBasket,
                                modifier = Modifier.testTag("basket_clear_button")
                            ) {
                                Text("Clear")
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        BasketStat("Est. Margin", "₹${summary.estimatedMarginRequired.toPlainString()}", MaterialTheme.colorScheme.primary)
                        BasketStat("Hedge Benefit", "₹${summary.hedgeBenefitInr.toPlainString()}", tradingColors.bullish)
                        val flowPrefix = if (summary.netPremiumFlow >= BigDecimal.ZERO) "+" else ""
                        BasketStat(
                            label = if (summary.netPremiumFlow >= BigDecimal.ZERO) "Net Credit" else "Net Debit",
                            value = "${flowPrefix}₹${summary.netPremiumFlow.toPlainString()}",
                            color = if (summary.netPremiumFlow >= BigDecimal.ZERO) tradingColors.bullish else tradingColors.bearish
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onImportFromStrategyBuilder,
                            enabled = state.strategyLegs.isNotEmpty(),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("basket_import_strategy_button")
                        ) {
                            Icon(Icons.Rounded.AddShoppingCart, contentDescription = "Import strategy legs", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Import Builder (${state.strategyLegs.size})", style = MaterialTheme.typography.labelMedium)
                        }

                        Button(
                            onClick = { showConfirmDialog = true },
                            enabled = state.basketLegs.isNotEmpty() && !state.isSubmittingBasket,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("basket_review_submit_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Review and submit basket", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (state.isSubmittingBasket) "Submitting..." else "Review & Place",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }

        if (state.basketLegs.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Basket is empty. Import legs from Strategy Builder above or tap any strategy preset to stage a multi-leg paper basket. Every basket requires explicit confirmation before execution.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            items(state.basketLegs, key = { it.id }) { leg ->
                BasketLegCard(
                    leg = leg,
                    onRemove = { onRemoveBasketLeg(leg.id) }
                )
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    if (showConfirmDialog && state.basketLegs.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text("Confirm Paper Basket (${state.basketLegs.size} legs)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Review every leg carefully before submitting. Paper orders will be placed sequentially through the paper trading ledger.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    state.basketLegs.forEach { leg ->
                        Text(
                            text = "• ${leg.side.name} ${leg.tradingSymbol} • ${leg.lots}L (${leg.totalQuantity} qty) @ ₹${leg.limitPrice.toPlainString()}",
                            style = MonoPriceSmall,
                            fontSize = 11.sp
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Est. Margin: ₹${summary.estimatedMarginRequired.toPlainString()} • Net Flow: ₹${summary.netPremiumFlow.toPlainString()}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        onConfirmSubmitBasket()
                    },
                    modifier = Modifier.testTag("basket_dialog_confirm_button")
                ) {
                    Text("Confirm & Submit Basket")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun BasketStat(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun BasketLegCard(leg: BasketOrderLeg, onRemove: () -> Unit) {
    val tradingColors = LocalTradingColors.current
    val isBuy = leg.side == OrderSide.BUY
    val sideColor = if (isBuy) tradingColors.bullish else tradingColors.bearish
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("basket_leg_${leg.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = leg.side.name,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = sideColor
                    )
                    Text(
                        text = leg.tradingSymbol,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "${leg.lots} lot (${leg.totalQuantity} qty) @ ₹${leg.limitPrice.toPlainString()} • Val ₹${leg.premiumValue.toPlainString()}",
                    style = MonoPriceSmall,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.testTag("basket_remove_${leg.id}")
            ) {
                Icon(Icons.Rounded.Delete, contentDescription = "Remove basket leg", tint = tradingColors.bearish)
            }
        }
    }
}

/**
 * Scalper Pro tab combining rapid ATM/nearby CE & PE quote cards with a strict Risk Management
 * guardrail calculator.
 *
 * Every BUY/SELL button opens an explicit confirmation dialog displaying computed SL, Target,
 * Max ₹ Loss, and R:R before sending to the paper trading engine or Order Ticket.
 */
@Composable
fun OptionScalperProTab(
    state: OptionChainUiState,
    onUpdateGuardrails: (ScalperRiskGuardrails) -> Unit,
    onUpdateDailyGuardrails: (RiskGuardrailConfig) -> Unit = {},
    onGrantDailyOverride15m: () -> Unit = {},
    onClearDailyOverride: () -> Unit = {},
    onConfirmScalpOrder: (OptionLegQuote, OrderSide, ScalperTradeEvaluation) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val snap = state.snapshot
    val guardrails = state.scalperGuardrails
    val dailyLocked = state.dailyGuardrailStatus.isLocked

    var maxRiskText by remember(guardrails.maxRiskPerTradeInr) { mutableStateOf(guardrails.maxRiskPerTradeInr.stripTrailingZeros().toPlainString()) }
    var slPtsText by remember(guardrails.stopLossPoints) { mutableStateOf(guardrails.stopLossPoints.stripTrailingZeros().toPlainString()) }
    var tgtPtsText by remember(guardrails.targetPoints) { mutableStateOf(guardrails.targetPoints.stripTrailingZeros().toPlainString()) }
    var pendingScalp by remember { mutableStateOf<Triple<OptionLegQuote, OrderSide, ScalperTradeEvaluation>?>(null) }

    val nearbyRows = remember(snap) {
        if (snap == null || snap.rows.isEmpty()) emptyList()
        else {
            val atmIdx = snap.rows.indexOfFirst { it.isAtm }.coerceAtLeast(0)
            snap.rows.subList((atmIdx - 2).coerceAtLeast(0), (atmIdx + 3).coerceAtMost(snap.rows.size))
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("scalper_pro_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Daily Max-Loss Lock & Automatic Cooldown Guardrail Card
        item {
            RiskDisciplineCard(
                config = state.dailyGuardrailConfig,
                indiaStatus = state.dailyGuardrailStatus,
                cryptoStatus = RiskGuardrailStatus(),
                onUpdateConfig = onUpdateDailyGuardrails,
                onGrantOverride15m = onGrantDailyOverride15m,
                onClearOverride = onClearDailyOverride
            )
        }

        // Risk Management Guardrails Card
        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Shield, contentDescription = "Risk guardrails", tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text(
                                text = "Scalper Pro • Risk Guardrails",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Explicit confirmation required on every scalp • Zero auto-execution",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Lot quick-stepper chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Lots:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf(1, 2, 4, 5, 10).forEach { lotPreset ->
                            FilterChip(
                                selected = guardrails.lots == lotPreset,
                                onClick = { onUpdateGuardrails(guardrails.copy(lots = lotPreset)) },
                                label = { Text("${lotPreset}L (${lotPreset * guardrails.lotSize})", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("scalper_lots_$lotPreset")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = maxRiskText,
                            onValueChange = { raw ->
                                val clean = raw.filter { it.isDigit() || it == '.' }
                                maxRiskText = clean
                                clean.toBigDecimalOrNull()?.let { v ->
                                    onUpdateGuardrails(guardrails.copy(maxRiskPerTradeInr = v))
                                }
                            },
                            label = { Text("Max Risk ₹", style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f).testTag("scalper_max_risk_input")
                        )
                        OutlinedTextField(
                            value = slPtsText,
                            onValueChange = { raw ->
                                val clean = raw.filter { it.isDigit() || it == '.' }
                                slPtsText = clean
                                clean.toBigDecimalOrNull()?.let { v ->
                                    onUpdateGuardrails(guardrails.copy(stopLossPoints = v))
                                }
                            },
                            label = { Text("SL (pts)", style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(0.85f).testTag("scalper_sl_input")
                        )
                        OutlinedTextField(
                            value = tgtPtsText,
                            onValueChange = { raw ->
                                val clean = raw.filter { it.isDigit() || it == '.' }
                                tgtPtsText = clean
                                clean.toBigDecimalOrNull()?.let { v ->
                                    onUpdateGuardrails(guardrails.copy(targetPoints = v))
                                }
                            },
                            label = { Text("Target (pts)", style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(0.85f).testTag("scalper_target_input")
                        )
                    }
                }
            }
        }

        // Fast CE / PE ATM±2 Scalp Ladder
        items(nearbyRows, key = { it.strikePrice.toPlainString() }) { row ->
            val strikeLabel = row.strikePrice.stripTrailingZeros().toPlainString()
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (row.isAtm) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, if (row.isAtm) MaterialTheme.colorScheme.primary else tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (row.isAtm) "Strike $strikeLabel (ATM)" else "Strike $strikeLabel",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (row.isAtm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        row.call?.let { ce ->
                            ScalperContractCard(
                                quote = ce,
                                guardrails = guardrails,
                                entriesLocked = dailyLocked,
                                onTriggerSide = { side, eval -> pendingScalp = Triple(ce, side, eval) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        row.put?.let { pe ->
                            ScalperContractCard(
                                quote = pe,
                                guardrails = guardrails,
                                entriesLocked = dailyLocked,
                                onTriggerSide = { side, eval -> pendingScalp = Triple(pe, side, eval) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    pendingScalp?.let { (quote, side, eval) ->
        AlertDialog(
            onDismissRequest = { pendingScalp = null },
            title = { Text("Confirm ${side.name} Scalp • ${quote.optionType.name} ${quote.strikePrice.stripTrailingZeros().toPlainString()}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "${quote.tradingSymbol} • ${guardrails.lots}L (${eval.quantity} qty) @ ₹${eval.entryPrice.toPlainString()}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "SL: ₹${eval.stopLossPrice.toPlainString()}  •  Target: ₹${eval.targetPrice.toPlainString()}",
                        style = MonoPriceSmall
                    )
                    Text(
                        text = "Max Loss: ₹${eval.maxLossInr.toPlainString()}  •  Max Reward: ₹${eval.maxRewardInr.toPlainString()} (1:${String.format(Locale.US, "%.2f", eval.riskRewardRatio)})",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (eval.exceedsRiskLimit) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = tradingColors.bearishContainer
                        ) {
                            Row(
                                modifier = Modifier.padding(8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Warning, contentDescription = "Risk breach", tint = tradingColors.bearish, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "Exceeds max risk ₹${guardrails.maxRiskPerTradeInr.toPlainString()}! Suggested max lots: ${eval.suggestedMaxLots}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tradingColors.bearish
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingScalp = null
                        onConfirmScalpOrder(quote, side, eval)
                    },
                    modifier = Modifier.testTag("scalper_confirm_dialog_button")
                ) {
                    Text("Confirm & Place")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingScalp = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ScalperContractCard(
    quote: OptionLegQuote,
    guardrails: ScalperRiskGuardrails,
    entriesLocked: Boolean,
    onTriggerSide: (OrderSide, ScalperTradeEvaluation) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val buyEval = remember(quote.ltp, guardrails) {
        BasketAndScalperCalculator.evaluateScalperTrade(quote.ltp, OrderSide.BUY, guardrails.copy(lotSize = quote.lotSize))
    }
    val sellEval = remember(quote.ltp, guardrails) {
        BasketAndScalperCalculator.evaluateScalperTrade(quote.ltp, OrderSide.SELL, guardrails.copy(lotSize = quote.lotSize))
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = quote.optionType.name,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (quote.optionType.name == "CE") tradingColors.bullish else tradingColors.bearish
                )
                Text(
                    text = "₹${quote.ltp.toPlainString()}",
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "Risk ₹${buyEval.maxLossInr.setScale(0, java.math.RoundingMode.HALF_UP).toPlainString()} • 1:${String.format(Locale.US, "%.1f", buyEval.riskRewardRatio)}",
                style = MonoPriceSmall,
                fontSize = 10.sp,
                color = if (buyEval.exceedsRiskLimit) tradingColors.bearish else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = { onTriggerSide(OrderSide.BUY, buyEval) },
                    enabled = !entriesLocked,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = tradingColors.bullish),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("scalper_buy_${quote.optionType.name.lowercase()}_${quote.strikePrice.toPlainString()}")
                ) {
                    Text("BUY", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { onTriggerSide(OrderSide.SELL, sellEval) },
                    enabled = !entriesLocked,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = tradingColors.bearish),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("scalper_sell_${quote.optionType.name.lowercase()}_${quote.strikePrice.toPlainString()}")
                ) {
                    Text("SELL", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
