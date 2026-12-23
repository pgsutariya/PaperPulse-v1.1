package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.engine.RiskMath
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

data class OneTapChartTicket(
    val symbol: String,
    val segment: MarketSegment,
    val side: OrderSide,
    val entryPrice: Double,
    val stopLoss: Double,
    val targetPrice: Double,
    val quantity: Int,
    val lotSize: Int,
    val riskPercent: Double,
    val riskAmount: Double,
    val slBasisLabel: String
)

/**
 * Fast RuVaiRa One-Tap Trade Ticket launched directly from ChartScreen with
 * auto-calculated ATR/swing Stop Loss, 2R target, and risk-based lot-rounded quantity.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OneTapChartTradeSheet(
    ticket: OneTapChartTicket,
    statusMessage: String?,
    onSwitchSide: (OrderSide) -> Unit,
    onChangeRiskPercent: (Double) -> Unit,
    onConfirmOrder: () -> Unit,
    onOpenFullTicket: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalTradingColors.current
    val isBuy = ticket.side == OrderSide.BUY
    val sideColor = if (isBuy) colors.bullish else colors.bearish
    val cur = ticket.segment.currencySymbol
    val fmt: (Double) -> String = { RiskMath.formatPrice(BigDecimal.valueOf(it), ticket.segment) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .testTag("one_tap_chart_trade_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "1-Tap Trade • ${ticket.symbol}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Auto SL (${ticket.slBasisLabel}) · 1:2 R:R Target · Paper",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = isBuy,
                        onClick = { onSwitchSide(OrderSide.BUY) },
                        label = { Text("BUY", fontWeight = FontWeight.Bold) },
                        modifier = Modifier.testTag("one_tap_side_buy")
                    )
                    FilterChip(
                        selected = !isBuy,
                        onClick = { onSwitchSide(OrderSide.SELL) },
                        label = { Text("SELL", fontWeight = FontWeight.Bold) },
                        modifier = Modifier.testTag("one_tap_side_sell")
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("ENTRY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(fmt(ticket.entryPrice), style = MonoPriceMedium, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("AUTO SL", style = MaterialTheme.typography.labelSmall, color = colors.bearish)
                            Text(fmt(ticket.stopLoss), style = MonoPriceMedium, color = colors.bearish, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("TARGET (2R)", style = MaterialTheme.typography.labelSmall, color = colors.bullish)
                            Text(fmt(ticket.targetPrice), style = MonoPriceMedium, color = colors.bullish, fontWeight = FontWeight.Bold)
                        }
                    }
                    HorizontalDivider(color = colors.border)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("RISK-SIZED QTY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = RiskMath.formatQtyWithLots(ticket.quantity, ticket.lotSize),
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("MAX RISK (${String.format(Locale.US, "%.2f%%", ticket.riskPercent)})", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "$cur${String.format(Locale.US, "%,.0f", ticket.riskAmount)}",
                                style = MonoPriceSmall,
                                color = colors.amber,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Risk per trade", style = MaterialTheme.typography.labelMedium)
                    Text(
                        String.format(Locale.US, "%.2f%%", ticket.riskPercent),
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = ticket.riskPercent.toFloat().coerceIn(0.25f, 3.0f),
                    onValueChange = { onChangeRiskPercent(it.toDouble()) },
                    valueRange = 0.25f..3.0f,
                    steps = 10
                )
            }

            if (!statusMessage.isNullOrBlank()) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.amber
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenFullTicket,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("one_tap_open_full_ticket_btn")
                ) {
                    Text("Edit Ticket")
                }
                Button(
                    onClick = onConfirmOrder,
                    enabled = ticket.quantity > 0,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = sideColor,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1.35f)
                        .height(48.dp)
                        .testTag("one_tap_confirm_order_btn")
                ) {
                    Text(
                        text = if (ticket.quantity > 0) "${ticket.side.name} ${ticket.quantity}" else "Qty = 0",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}
