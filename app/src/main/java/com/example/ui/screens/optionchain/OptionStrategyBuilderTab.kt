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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.example.domain.model.OrderSide
import com.example.domain.model.PaperBook
import com.example.domain.options.OptionLegInstrumentType
import com.example.domain.options.OptionStrategyPreset
import com.example.domain.options.PortfolioGreeksSummary
import com.example.domain.options.StrategyLeg
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

/**
 * Phase 5.2 Strategy Builder + Expiry Payoff Chart tab.
 *
 * Allows adding/removing multi-leg BUY/SELL CE/PE/FUT positions, loading standard presets,
 * inspecting the payoff curve computed by [com.example.domain.options.OptionsPayoffCalculator],
 * and sending individual legs to the Order Ticket for explicit user confirmation (never auto-executes).
 */
@Composable
fun OptionStrategyBuilderTab(
    state: OptionChainUiState,
    onAddCustomLeg: (
        side: OrderSide,
        instrumentType: OptionLegInstrumentType,
        strike: BigDecimal,
        expiry: String,
        lots: Int,
        entryPrice: BigDecimal
    ) -> Unit,
    onRemoveLeg: (String) -> Unit,
    onClearLegs: () -> Unit,
    onApplyPreset: (OptionStrategyPreset) -> Unit,
    onSendLegToOrderTicket: (StrategyLeg) -> Unit,
    onSelectBook: (PaperBook) -> Unit = {},
    onExecuteAllLegs: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val snap = state.snapshot
    var showExecuteSpreadConfirm by remember { mutableStateOf(false) }

    var selectedSide by remember { mutableStateOf(OrderSide.BUY) }
    var selectedType by remember { mutableStateOf(OptionLegInstrumentType.CE) }
    var selectedExpiry by remember(snap?.expiry) { mutableStateOf(snap?.expiry ?: "WEEKLY") }
    var strikeText by remember(snap?.atmStrike) {
        mutableStateOf(snap?.atmStrike?.stripTrailingZeros()?.toPlainString() ?: "24350")
    }
    var lotsText by remember { mutableStateOf("1") }
    var priceText by remember(snap?.atmStrike, selectedType) {
        val atmRow = snap?.rows?.firstOrNull { it.isAtm }
        val defaultLtp = when (selectedType) {
            OptionLegInstrumentType.CE -> atmRow?.call?.ltp
            OptionLegInstrumentType.PE -> atmRow?.put?.ltp
            OptionLegInstrumentType.FUT -> snap?.spotPrice
        } ?: BigDecimal("120.00")
        mutableStateOf(defaultLtp.toPlainString())
    }

    // Keep entry price synced when user picks a strike from the active chain
    LaunchedEffect(strikeText, selectedType, snap) {
        val parsedStrike = strikeText.toBigDecimalOrNull() ?: return@LaunchedEffect
        val matchedRow = snap?.rows?.firstOrNull { it.strikePrice.compareTo(parsedStrike) == 0 }
        val autoPrice = when (selectedType) {
            OptionLegInstrumentType.CE -> matchedRow?.call?.ltp
            OptionLegInstrumentType.PE -> matchedRow?.put?.ltp
            OptionLegInstrumentType.FUT -> snap?.spotPrice
        }
        if (autoPrice != null && autoPrice > BigDecimal.ZERO) {
            priceText = autoPrice.toPlainString()
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("strategy_builder_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Quick Strategy Presets
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Quick Strategy Presets (${state.selectedUnderlying})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OptionStrategyPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = false,
                            onClick = { onApplyPreset(preset) },
                            label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("builder_preset_${preset.name.lowercase()}")
                        )
                    }
                }
            }
        }

        // 2. Expiry Payoff Chart
        item {
            PayoffLineChartCard(
                analysis = state.payoffAnalysis,
                title = "${state.selectedUnderlying} Payoff at Expiry"
            )
        }

        // 2b. Live Spread Net Greeks + 1-Tap Paper Book Execution
        if (state.strategyLegs.isNotEmpty()) {
            item {
                SpreadGreeksAndExecutionCard(
                    greeks = state.strategyGreeks,
                    legCount = state.strategyLegs.size,
                    selectedBook = state.selectedStrategyBook,
                    isExecuting = state.isExecutingStrategy,
                    isLocked = state.dailyGuardrailStatus.isLocked,
                    lockReason = state.dailyGuardrailStatus.primaryReason,
                    onSelectBook = onSelectBook,
                    onExecuteClick = { showExecuteSpreadConfirm = true }
                )
            }
        }

        // 3. Add Leg Form Card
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
                    Text(
                        text = "Add Strategy Leg",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )

                    // Side (BUY/SELL) + Type (CE/PE/FUT)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OrderSide.entries.forEach { side ->
                            val isBuy = side == OrderSide.BUY
                            FilterChip(
                                selected = selectedSide == side,
                                onClick = { selectedSide = side },
                                label = {
                                    Text(
                                        text = side.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                },
                                modifier = Modifier.testTag("builder_side_${side.name.lowercase()}"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = if (isBuy) tradingColors.bullishContainer else tradingColors.bearishContainer,
                                    selectedLabelColor = if (isBuy) tradingColors.bullish else tradingColors.bearish
                                )
                            )
                        }
                        Spacer(Modifier.width(4.dp))
                        OptionLegInstrumentType.entries.forEach { type ->
                            FilterChip(
                                selected = selectedType == type,
                                onClick = { selectedType = type },
                                label = { Text(type.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("builder_type_${type.name.lowercase()}")
                            )
                        }
                    }

                    // Expiry picker from available expiries
                    val expiries = snap?.availableExpiries.orEmpty()
                    if (expiries.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Expiry:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            expiries.take(5).forEach { exp ->
                                FilterChip(
                                    selected = selectedExpiry == exp,
                                    onClick = { selectedExpiry = exp },
                                    label = { Text(exp, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    // Strike, Lots, Premium inputs
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (selectedType != OptionLegInstrumentType.FUT) {
                            OutlinedTextField(
                                value = strikeText,
                                onValueChange = { strikeText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                                label = { Text("Strike", style = MaterialTheme.typography.labelSmall) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier
                                    .weight(1.1f)
                                    .testTag("builder_strike_input")
                            )
                        }
                        OutlinedTextField(
                            value = lotsText,
                            onValueChange = { lotsText = it.filter { ch -> ch.isDigit() }.take(3) },
                            label = { Text("Lots", style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .weight(0.75f)
                                .testTag("builder_lots_input")
                        )
                        OutlinedTextField(
                            value = priceText,
                            onValueChange = { priceText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                            label = {
                                Text(
                                    if (selectedType == OptionLegInstrumentType.FUT) "Fut Price" else "Premium",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier
                                .weight(1.05f)
                                .testTag("builder_price_input")
                        )
                    }

                    // Quick strike picks near ATM
                    if (selectedType != OptionLegInstrumentType.FUT && snap != null) {
                        val atmIndex = snap.rows.indexOfFirst { it.isAtm }.coerceAtLeast(0)
                        val nearbyRows = snap.rows.subList(
                            (atmIndex - 3).coerceAtLeast(0),
                            (atmIndex + 4).coerceAtMost(snap.rows.size)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            nearbyRows.forEach { r ->
                                val sStr = r.strikePrice.stripTrailingZeros().toPlainString()
                                FilterChip(
                                    selected = strikeText == sStr,
                                    onClick = { strikeText = sStr },
                                    label = {
                                        Text(
                                            text = if (r.isAtm) "$sStr ATM" else sStr,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            val parsedStrike = strikeText.toBigDecimalOrNull()
                                ?: snap?.atmStrike
                                ?: BigDecimal("24350")
                            val parsedLots = lotsText.toIntOrNull()?.coerceAtLeast(1) ?: 1
                            val parsedPrice = priceText.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
                                ?: BigDecimal("50.00")
                            onAddCustomLeg(
                                selectedSide,
                                selectedType,
                                parsedStrike,
                                selectedExpiry,
                                parsedLots,
                                parsedPrice
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("builder_add_leg_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Add leg",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Add Leg to Strategy")
                    }
                }
            }
        }

        // 4. Execution Workflow Note
        item {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "Execution notice",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Inspect Net Greeks and payoff above, pick a Paper Book, and tap 'Execute All Legs' for instant paper fill, or send a leg to Order Ticket for custom SL/Target.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 5. Strategy Legs Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Strategy Legs (${state.strategyLegs.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                if (state.strategyLegs.isNotEmpty()) {
                    TextButton(
                        onClick = onClearLegs,
                        modifier = Modifier.testTag("builder_clear_legs_button")
                    ) {
                        Text("Clear All")
                    }
                }
            }
        }

        // 6. Individual Legs with per-leg "Send to Order Ticket"
        if (state.strategyLegs.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No legs added yet. Pick a preset above, add a custom leg, or tap '+B' on any row in the Chain tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            items(state.strategyLegs, key = { it.id }) { leg ->
                StrategyLegCard(
                    leg = leg,
                    onRemove = { onRemoveLeg(leg.id) },
                    onSendToOrderTicket = { onSendLegToOrderTicket(leg) }
                )
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    if (showExecuteSpreadConfirm) {
        AlertDialog(
            onDismissRequest = { showExecuteSpreadConfirm = false },
            title = {
                Text("Execute ${state.strategyLegs.size}-Leg Spread?")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Target Book: ${state.selectedStrategyBook.label} (${state.selectedStrategyBook.shortLabel})",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "Net Delta %+.1f • Theta %+.0f/day • Vega %+.0f",
                            state.strategyGreeks.netDelta,
                            state.strategyGreeks.netThetaPerDay,
                            state.strategyGreeks.netVega
                        ),
                        style = MonoPriceSmall,
                        color = tradingColors.violet
                    )
                    state.strategyLegs.take(5).forEach { leg ->
                        Text(
                            text = "• ${leg.side.name} ${leg.underlying} ${leg.strikePrice.stripTrailingZeros().toPlainString()} ${leg.instrumentType.label} (${leg.lots}L @ ₹${leg.entryPrice.toPlainString()})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (state.strategyLegs.size > 5) {
                        Text(
                            text = "+${state.strategyLegs.size - 5} more leg(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showExecuteSpreadConfirm = false
                        onExecuteAllLegs()
                    },
                    modifier = Modifier.testTag("builder_confirm_execute_button")
                ) {
                    Text("Execute Paper Spread")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExecuteSpreadConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SpreadGreeksAndExecutionCard(
    greeks: PortfolioGreeksSummary,
    legCount: Int,
    selectedBook: PaperBook,
    isExecuting: Boolean,
    isLocked: Boolean,
    lockReason: String?,
    onSelectBook: (PaperBook) -> Unit,
    onExecuteClick: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.violet.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("strategy_net_greeks_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = "Spread Net Greeks",
                        tint = tradingColors.violet,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = "SPREAD NET GREEKS",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = tradingColors.violet
                    )
                }
                Text(
                    text = "${greeks.optionLegCount} Opt • ${greeks.futuresLegCount} Fut",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SpreadGreekMetricCell(
                    label = "Net Delta",
                    value = String.format(Locale.US, "%+.1f", greeks.netDelta),
                    positive = greeks.netDelta >= 0.0
                )
                SpreadGreekMetricCell(
                    label = "Theta / day",
                    value = String.format(Locale.US, "%+.0f", greeks.netThetaPerDay),
                    positive = greeks.netThetaPerDay >= 0.0
                )
                SpreadGreekMetricCell(
                    label = "Vega / 1% IV",
                    value = String.format(Locale.US, "%+.0f", greeks.netVega),
                    positive = greeks.netVega >= 0.0
                )
                SpreadGreekMetricCell(
                    label = "Gamma",
                    value = String.format(Locale.US, "%+.3f", greeks.netGamma),
                    positive = greeks.netGamma >= 0.0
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
                    text = "Book:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                PaperBook.entries.forEach { book ->
                    FilterChip(
                        selected = selectedBook == book,
                        onClick = { onSelectBook(book) },
                        label = {
                            Text(
                                text = book.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selectedBook == book) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        modifier = Modifier.testTag("builder_book_chip_${book.id.lowercase()}")
                    )
                }
            }

            Button(
                onClick = onExecuteClick,
                enabled = !isExecuting && !isLocked,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("builder_execute_all_button"),
                colors = ButtonDefaults.buttonColors(containerColor = tradingColors.bullish)
            ) {
                if (isExecuting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Executing Spread…")
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Execute all spread legs",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isLocked) {
                            lockReason ?: "Daily Risk Lock Active"
                        } else {
                            "Execute All $legCount Legs (${selectedBook.shortLabel})"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun SpreadGreekMetricCell(
    label: String,
    value: String,
    positive: Boolean
) {
    val tradingColors = LocalTradingColors.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoPriceSmall,
            fontWeight = FontWeight.Bold,
            color = if (positive) tradingColors.bullish else tradingColors.bearish
        )
    }
}

@Composable
private fun StrategyLegCard(
    leg: StrategyLeg,
    onRemove: () -> Unit,
    onSendToOrderTicket: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val isBuy = leg.side == OrderSide.BUY
    val sideColor = if (isBuy) tradingColors.bullish else tradingColors.bearish
    val sideContainer = if (isBuy) tradingColors.bullishContainer else tradingColors.bearishContainer

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("builder_leg_card_${leg.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = sideContainer
                    ) {
                        Text(
                            text = leg.side.name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = sideColor,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                    Column {
                        Text(
                            text = if (leg.instrumentType == OptionLegInstrumentType.FUT) {
                                "${leg.underlying} ${leg.expiry} FUT"
                            } else {
                                "${leg.underlying} ${leg.strikePrice.stripTrailingZeros().toPlainString()} ${leg.instrumentType.label}"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Exp ${leg.expiry} • ${leg.lots} lot (${leg.totalQuantity} qty) @ ₹${leg.entryPrice.toPlainString()}",
                            style = MonoPriceSmall,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.testTag("builder_remove_leg_${leg.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = "Remove leg",
                        tint = tradingColors.bearish
                    )
                }
            }

            OutlinedButton(
                onClick = onSendToOrderTicket,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("builder_send_leg_${leg.id}"),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = sideColor)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Send leg to Order Ticket",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Send to Order Ticket (${leg.side.name} • Confirm Required)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
