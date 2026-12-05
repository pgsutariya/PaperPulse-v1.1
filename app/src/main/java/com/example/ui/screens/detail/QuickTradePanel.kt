package com.example.ui.screens.detail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.engine.RiskMath
import com.example.domain.model.AccountState
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderType
import com.example.domain.model.ProductType
import com.example.domain.model.RiskInputMode
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceLarge
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal

/**
 * Streamlined 1-screen Quick Trade layout for frictionless order execution:
 * Live Price + Available Margin -> 1-Tap Lots -> Market/Limit/SL-M -> Product ->
 * 1-Tap SL/Target Risk Presets -> Instant 1-Tap Execute toggle.
 */
@Composable
fun QuickTradePanel(
    instrument: Instrument,
    accountState: AccountState?,
    draft: OrderTicketDraft,
    instantExecute: Boolean,
    orderFeedbackMessage: String?,
    orderFeedbackIsError: Boolean,
    onToggleInstantExecute: (Boolean) -> Unit,
    onSelectSide: (OrderSide) -> Unit,
    onSelectLots: (Int) -> Unit,
    onQuantityChange: (String) -> Unit,
    onSelectOrderType: (OrderType) -> Unit,
    onLimitPriceChange: (String) -> Unit,
    onTriggerPriceChange: (String) -> Unit,
    onSelectProduct: (ProductType) -> Unit,
    onApplyRiskPreset: (slPercent: Double?, targetPercent: Double?) -> Unit,
    onOpenFullChart: () -> Unit,
    onSwitchToProTicket: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val isPositive = instrument.changePercent >= BigDecimal.ZERO
    val changeColor = if (isPositive) tradingColors.bullish else tradingColors.bearish
    val lotSize = instrument.lotSize.coerceAtLeast(1)
    val currentQty = draft.quantityText.toIntOrNull()?.coerceAtLeast(lotSize) ?: lotSize
    val currentLots = (currentQty / lotSize).coerceAtLeast(1)
    val availMargin = accountState?.let {
        if (instrument.segment == MarketSegment.CRYPTO) it.cryptoAvailableMargin else it.availableMargin
    } ?: BigDecimal.ZERO

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("quick_trade_panel"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Compact Live Quote & Margin Banner
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, tradingColors.border)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = instrument.displayName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = RiskMath.formatPrice(instrument.ltp, instrument.segment),
                        style = MonoPriceLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val sign = if (isPositive) "+" else ""
                    Text(
                        text = "${RiskMath.formatSignedCurrency(instrument.change, instrument.segment)} ($sign${instrument.changePercent}%)",
                        style = MonoPriceSmall,
                        color = changeColor
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Avail: ${RiskMath.formatCurrency(availMargin, instrument.segment)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onOpenFullChart,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("quick_trade_open_chart")
                    ) {
                        Icon(Icons.Rounded.Analytics, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Trade on Chart", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Feedback Banner
        if (!orderFeedbackMessage.isNullOrBlank()) {
            val tint = if (orderFeedbackIsError) tradingColors.bearish else tradingColors.bullish
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = tint.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, tint.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = orderFeedbackMessage,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = tint,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // Direction + Quantity / Lots Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, tradingColors.border)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Quick BUY / SELL toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilterChip(
                        selected = draft.side == OrderSide.BUY,
                        onClick = { onSelectSide(OrderSide.BUY) },
                        label = {
                            Text(
                                "BUY (LONG)",
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tradingColors.bullishContainer,
                            selectedLabelColor = tradingColors.bullish
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_side_buy")
                    )
                    FilterChip(
                        selected = draft.side == OrderSide.SELL,
                        onClick = { onSelectSide(OrderSide.SELL) },
                        label = {
                            Text(
                                "SELL (SHORT)",
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tradingColors.bearishContainer,
                            selectedLabelColor = tradingColors.bearish
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_side_sell")
                    )
                }

                // Quantity Stepper + 1-Tap Lot Presets
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { onSelectLots((currentLots - 1).coerceAtLeast(1)) },
                        modifier = Modifier.testTag("quick_qty_minus")
                    ) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Decrease quantity")
                    }
                    OutlinedTextField(
                        value = draft.quantityText,
                        onValueChange = onQuantityChange,
                        label = { Text(if (lotSize > 1) "Qty (Lot $lotSize)" else "Quantity") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_quantity_input")
                    )
                    IconButton(
                        onClick = { onSelectLots((currentLots + 1).coerceAtMost(500)) },
                        modifier = Modifier.testTag("quick_qty_plus")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Increase quantity")
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(1, 2, 5, 10, 25).forEach { mult ->
                        val qtyForPreset = mult * lotSize
                        val label = if (lotSize > 1) "${mult}L ($qtyForPreset)" else "$qtyForPreset"
                        FilterChip(
                            selected = currentQty == qtyForPreset,
                            onClick = { onSelectLots(mult) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("quick_lot_preset_$mult")
                        )
                    }
                }
            }
        }

        // Order Type + Product + Quick SL/Target Protection Card
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, tradingColors.border)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Order Type & Product",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(OrderType.MARKET, OrderType.LIMIT, OrderType.SL_M).forEach { ot ->
                        FilterChip(
                            selected = draft.orderType == ot,
                            onClick = { onSelectOrderType(ot) },
                            label = { Text(ot.label) },
                            modifier = Modifier.testTag("quick_order_type_${ot.name.lowercase()}")
                        )
                    }
                    FilterChip(
                        selected = draft.productType == ProductType.INTRADAY,
                        onClick = { onSelectProduct(ProductType.INTRADAY) },
                        label = { Text("Intraday") },
                        modifier = Modifier.testTag("quick_product_intraday")
                    )
                    if (instrument.supportsCarryForward) {
                        FilterChip(
                            selected = draft.productType == ProductType.CARRY_FORWARD,
                            onClick = { onSelectProduct(ProductType.CARRY_FORWARD) },
                            label = { Text("Carry Fwd") },
                            modifier = Modifier.testTag("quick_product_cf")
                        )
                    }
                }

                if (draft.orderType == OrderType.LIMIT || draft.orderType == OrderType.SL_L || draft.orderType == OrderType.TGT_L) {
                    OutlinedTextField(
                        value = draft.limitPriceText,
                        onValueChange = onLimitPriceChange,
                        label = { Text("Limit Price (${instrument.segment.currencySymbol})") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_limit_price_input")
                    )
                }
                if (draft.orderType == OrderType.SL_M || draft.orderType == OrderType.SL_L || draft.orderType == OrderType.TGT_M || draft.orderType == OrderType.TGT_L) {
                    OutlinedTextField(
                        value = draft.triggerPriceText,
                        onValueChange = onTriggerPriceChange,
                        label = { Text("Trigger Price (${instrument.segment.currencySymbol})") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_trigger_price_input")
                    )
                }

                Text(
                    text = "1-Tap Stop Loss & Target",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val isOff = !draft.slEnabled && !draft.targetEnabled
                    FilterChip(
                        selected = isOff,
                        onClick = { onApplyRiskPreset(null, null) },
                        label = { Text("No SL/Tgt") },
                        modifier = Modifier.testTag("quick_risk_off")
                    )
                    listOf(
                        Triple("0.5% / 1%", 0.5, 1.0),
                        Triple("1% / 2%", 1.0, 2.0),
                        Triple("2% / 4%", 2.0, 4.0)
                    ).forEach { (label, sl, tgt) ->
                        val active = draft.slEnabled && draft.targetEnabled &&
                            draft.slMode == RiskInputMode.PERCENT &&
                            draft.slValueText.toDoubleOrNull() == sl &&
                            draft.targetValueText.toDoubleOrNull() == tgt
                        FilterChip(
                            selected = active,
                            onClick = { onApplyRiskPreset(sl, tgt) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("quick_risk_${sl}_${tgt}")
                        )
                    }
                }

                // Instant 1-Tap Execution toggle + Pro Ticket link
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = tradingColors.amber,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "1-Tap Instant Order",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (instantExecute) "Places immediately without extra popup" else "Shows review confirmation dialog",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = instantExecute,
                        onCheckedChange = onToggleInstantExecute,
                        modifier = Modifier.testTag("quick_instant_execute_switch")
                    )
                }

                OutlinedButton(
                    onClick = onSwitchToProTicket,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("switch_to_pro_ticket_button")
                ) {
                    Text("Need TSL, Bracket, Market Depth or GTT? Open Pro Ticket")
                }
            }
        }
    }
}
