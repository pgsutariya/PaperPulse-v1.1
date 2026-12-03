package com.example.ui.screens.quant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.ratio.AssetClassMarginRule
import com.example.domain.ratio.PairCointegrationResult
import com.example.domain.ratio.PairTradingSignal
import com.example.domain.ratio.RatioSpreadTemplate
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale

@Composable
internal fun RatioAndMarginTabContent(
    state: QuantDeskUiState,
    onSelectTemplate: (RatioSpreadTemplate) -> Unit,
    onSelectMarginRule: (AssetClassMarginRule) -> Unit,
    onSendLegToOrderTicket: (InstrumentDetailRoute) -> Unit
) {
    val tradingColors = LocalTradingColors.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("ratio_margin_lab_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "ratio_template_selector") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "MULTI-LEG OPTION RATIO SPREADS (1×2)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RatioSpreadTemplate.entries.forEach { tmpl ->
                            FilterChip(
                                selected = state.ratioTemplate == tmpl,
                                onClick = { onSelectTemplate(tmpl) },
                                label = { Text(tmpl.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("ratio_template_${tmpl.name.lowercase()}")
                            )
                        }
                    }

                    state.ratioLegs.forEachIndexed { idx, leg ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Leg ${idx + 1}: ${leg.side.name} ${leg.lots}× ${leg.instrumentType.name} @ ${leg.strikePrice} (₹${leg.entryPrice})",
                                style = MonoPriceSmall,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(
                                onClick = {
                                    onSendLegToOrderTicket(
                                        InstrumentDetailRoute(
                                            symbol = state.ratioUnderlying,
                                            prefillSide = leg.side.name,
                                            prefillEntry = leg.entryPrice.toPlainString(),
                                            prefillQuantity = (leg.lots * leg.lotSize).toString()
                                        )
                                    )
                                },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("ratio_send_leg_$idx")
                            ) {
                                Text("Ticket", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }

        state.parentGreeks?.let { g ->
            item(key = "ratio_parent_greeks") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "PARENT-LEVEL GREEKS (CRR BINOMIAL TREE)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LevelBadge("Net Δ", String.format(Locale.US, "%+.2f", g.netDelta))
                            LevelBadge("Net Γ", String.format(Locale.US, "%+.4f", g.netGamma))
                            LevelBadge("Net Θ/day", String.format(Locale.US, "%+.2f", g.netThetaPerDay))
                            LevelBadge("Net Vega", String.format(Locale.US, "%+.2f", g.netVega))
                        }
                        Text(
                            text = "Net Cashflow: ₹${g.netCreditOrDebit} (Spot ₹${state.ratioSpot} • IV ${state.ratioIvPercent}% • ${state.ratioDaysToExpiry.toInt()} DTE)",
                            style = MonoPriceSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        state.aonValidation?.let { aon ->
            item(key = "ratio_aon_card") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        (if (aon.isAllOrNoneFilled) tradingColors.bullish else tradingColors.bearish).copy(alpha = 0.5f)
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "UNIFIED MULTI-LEG AON VALIDATOR",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = aon.statusReason,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (aon.isAllOrNoneFilled) tradingColors.bullish else tradingColors.bearish
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LevelBadge("Est. Net Fill", "₹${aon.effectiveExecutionNetPrice}")
                            LevelBadge("Slippage", "₹${aon.simulatedSlippageInr}")
                            LevelBadge("Net Market", "₹${aon.netMarketPrice}")
                        }
                    }
                }
            }
        }

        state.marginEvaluation?.let { m ->
            item(key = "ratio_margin_card") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "MARGIN, BUYING POWER & AUTO-LIQUIDATION RULES",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AssetClassMarginRule.entries.forEach { rule ->
                                FilterChip(
                                    selected = state.ratioMarginRule == rule,
                                    onClick = { onSelectMarginRule(rule) },
                                    label = { Text(rule.label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LevelBadge("Initial Margin", "₹${m.initialMarginRequired}")
                            LevelBadge("Maint. Margin", "₹${m.maintenanceMarginRequired}")
                            LevelBadge(
                                "Util %",
                                String.format(Locale.US, "%.1f%%", m.marginUtilizationPercent),
                                if (m.isMarginCallWarning) tradingColors.bearish else tradingColors.bullish
                            )
                        }
                        Text(
                            text = m.ruleSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        state.eodSnapshot?.let { eod ->
            item(key = "ratio_eod_card") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "EOD BATCH SIMULATION (EXPIRATION, ASSIGNMENT & SWAP)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            LevelBadge("Closing Equity", "₹${eod.closingEquity}")
                            LevelBadge("Expiry P&L", "₹${eod.optionIntrinsicSettlementPnl}")
                            LevelBadge("Funding/Swap Fee", "₹${eod.cryptoForexFundingSwapFee}")
                        }
                        Text(
                            text = eod.assignmentEvents.joinToString("\n").ifBlank { "No ITM assignment events." },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PairZScoreTabContent(
    pairs: List<PairCointegrationResult>,
    onOpenSpreadChart: (symbolA: String, symbolB: String) -> Unit
) {
    val tradingColors = LocalTradingColors.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("pair_zscore_scanner_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "pair_header") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, tradingColors.border)
            ) {
                Text(
                    text = "STATISTICAL PAIR TRADING • LIVE Z-SCORE, CORRELATION & HALF-LIFE. Tap any pair to open the synthetic Ratio Chart & Dollar-Neutral Order Sizer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
        items(pairs, key = { "${it.symbolA}_${it.symbolB}" }) { p ->
            val sigColor = when (p.signal) {
                PairTradingSignal.LONG_SPREAD -> tradingColors.bullish
                PairTradingSignal.SHORT_SPREAD -> tradingColors.bearish
                PairTradingSignal.EXIT_MEAN_REVERT -> tradingColors.cryptoCyan
                PairTradingSignal.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quant_pair_card_${p.symbolA}_${p.symbolB}")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${p.symbolA} / ${p.symbolB}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = p.signal.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = sigColor
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LevelBadge("Z-Score", String.format(Locale.US, "%+.2fσ", p.currentZScore), sigColor)
                        LevelBadge("Corr", String.format(Locale.US, "%.2f", p.correlation))
                        LevelBadge("Half-Life", p.halfLifeBars?.let { String.format(Locale.US, "%.1f bars", it) } ?: "—")
                        LevelBadge("Coint", if (p.isCointegrated) "YES" else "NO")
                    }
                    HorizontalDivider(color = tradingColors.border)
                    OutlinedButton(
                        onClick = { onOpenSpreadChart(p.symbolA, p.symbolB) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quant_open_spread_${p.symbolA}_${p.symbolB}")
                    ) {
                        Text("Open Synthetic Ratio Chart & Dollar-Neutral Sizer")
                    }
                }
            }
        }
    }
}
