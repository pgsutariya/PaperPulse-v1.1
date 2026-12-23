package com.example.ui.screens.strategy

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TrendingDown
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.analysis.DivergenceKind
import com.example.domain.engine.RiskMath
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Timeframe
import com.example.ui.components.SegmentBadge
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

enum class RsiDivergenceFilter(val label: String) {
    ALL("All"),
    BULLISH("Bullish"),
    BEARISH("Bearish"),
    REGULAR("Regular"),
    HIDDEN("Hidden")
}

data class RsiDivergenceRow(
    val id: String,
    val symbol: String,
    val displayName: String,
    val segment: MarketSegment,
    val timeframe: Timeframe,
    val kind: DivergenceKind,
    val ltp: BigDecimal,
    val currentRsi: Double,
    val fromPrice: Double,
    val toPrice: Double,
    val fromRsi: Double,
    val toRsi: Double,
    val barsAgo: Int,
    val strengthScore: Int
) {
    val isBullish: Boolean get() = kind.bullish
    val isRegular: Boolean
        get() = kind == DivergenceKind.RSI_REGULAR_BULLISH || kind == DivergenceKind.RSI_REGULAR_BEARISH
}

@Composable
internal fun RsiDivergencePane(
    state: StrategyWorkbenchUiState,
    viewModel: StrategyWorkbenchViewModel,
    onOpenTicket: (symbol: String, side: String, quantity: Int) -> Unit
) {
    val colors = LocalTradingColors.current
    val filteredRows = state.rsiDivRows.filter { row ->
        when (state.rsiDivFilter) {
            RsiDivergenceFilter.ALL -> true
            RsiDivergenceFilter.BULLISH -> row.isBullish
            RsiDivergenceFilter.BEARISH -> !row.isBullish
            RsiDivergenceFilter.REGULAR -> row.isRegular
            RsiDivergenceFilter.HIDDEN -> !row.isRegular
        }
    }
    val bullCount = state.rsiDivRows.count { it.isBullish }
    val bearCount = state.rsiDivRows.count { !it.isBullish }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("rsi_divergence_pane"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "rsi_div_controls") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = colors.cardElevated),
                border = BorderStroke(1.dp, colors.border)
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "RSI Divergence Scanner",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (state.rsiDivUsingWatchlist) {
                                    "Scanning ${state.rsiDivScannedCount} active watchlist instruments"
                                } else {
                                    "Scanning ${state.rsiDivScannedCount} tracked instruments"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(
                            onClick = viewModel::runRsiDivergenceScan,
                            enabled = !state.isWorking,
                            modifier = Modifier.testTag("rsi_div_scan_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Scan RSI divergences",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Scan")
                        }
                    }

                    // Timeframe row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "TF",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 2.dp)
                        )
                        listOf(Timeframe.M5, Timeframe.M15, Timeframe.H1, Timeframe.D1).forEach { tf ->
                            FilterChip(
                                selected = state.rsiDivTimeframe == tf,
                                onClick = { viewModel.setRsiDivTimeframe(tf) },
                                label = { Text(tf.label) },
                                modifier = Modifier.testTag("rsi_div_tf_${tf.name.lowercase(Locale.US)}")
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "RSI",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 2.dp)
                        )
                        listOf(9, 14, 21).forEach { period ->
                            FilterChip(
                                selected = state.rsiDivPeriod == period,
                                onClick = { viewModel.setRsiDivPeriod(period) },
                                label = { Text("$period") },
                                modifier = Modifier.testTag("rsi_div_period_$period")
                            )
                        }
                    }

                    // Direction / type filter chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RsiDivergenceFilter.entries.forEach { filter ->
                            val selected = state.rsiDivFilter == filter
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.setRsiDivFilter(filter) },
                                label = { Text(filter.label) },
                                modifier = Modifier.testTag("rsi_div_filter_${filter.name.lowercase(Locale.US)}"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = when (filter) {
                                        RsiDivergenceFilter.BULLISH -> colors.bullishContainer
                                        RsiDivergenceFilter.BEARISH -> colors.bearishContainer
                                        else -> MaterialTheme.colorScheme.primaryContainer
                                    },
                                    selectedLabelColor = when (filter) {
                                        RsiDivergenceFilter.BULLISH -> colors.bullish
                                        RsiDivergenceFilter.BEARISH -> colors.bearish
                                        else -> MaterialTheme.colorScheme.primary
                                    }
                                )
                            )
                        }
                    }
                }
            }
        }

        item(key = "rsi_div_summary") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RsiDivStatPill("SCANNED", "${state.rsiDivScannedCount}", MaterialTheme.colorScheme.onSurface, Modifier.weight(1f))
                RsiDivStatPill("BULLISH", "$bullCount", colors.bullish, Modifier.weight(1f))
                RsiDivStatPill("BEARISH", "$bearCount", colors.bearish, Modifier.weight(1f))
                RsiDivStatPill("SHOWN", "${filteredRows.size}", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
            }
        }

        if (filteredRows.isEmpty()) {
            item(key = "rsi_div_empty") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.cardElevated,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (state.rsiDivHasRun) "No matching RSI divergences" else "Ready to scan watchlist",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (state.rsiDivHasRun) {
                                "Try switching timeframe (${state.rsiDivTimeframe.label}), RSI period (${state.rsiDivPeriod}), or clearing the filter."
                            } else {
                                "Tap Scan to detect regular and hidden bullish/bearish momentum divergences."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filteredRows, key = { it.id }) { row ->
                RsiDivergenceCard(
                    row = row,
                    onOpenTicket = {
                        onOpenTicket(row.symbol, if (row.isBullish) "BUY" else "SELL", 1)
                    }
                )
            }
        }
    }
}

@Composable
private fun RsiDivStatPill(label: String, value: String, valueColor: Color, modifier: Modifier = Modifier) {
    val colors = LocalTradingColors.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = colors.cardElevated,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                style = MonoPriceMedium,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun RsiDivergenceCard(
    row: RsiDivergenceRow,
    onOpenTicket: () -> Unit
) {
    val colors = LocalTradingColors.current
    val accent = if (row.isBullish) colors.bullish else colors.bearish
    val accentBg = if (row.isBullish) colors.bullishContainer else colors.bearishContainer

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.cardElevated,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rsi_div_card_${row.symbol}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    SegmentBadge(row.segment)
                    Column {
                        Text(
                            text = row.symbol,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${row.timeframe.label} • ${row.barsAgo} bars ago",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accentBg
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (row.isBullish) Icons.Rounded.TrendingUp else Icons.Rounded.TrendingDown,
                            contentDescription = row.kind.label,
                            tint = accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (row.isRegular) {
                                if (row.isBullish) "Reg Bull" else "Reg Bear"
                            } else {
                                if (row.isBullish) "Hid Bull" else "Hid Bear"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = accent
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "PRICE SWING",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${RiskMath.formatPrice(BigDecimal.valueOf(row.fromPrice), row.segment)} → ${RiskMath.formatPrice(BigDecimal.valueOf(row.toPrice), row.segment)}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "RSI SWING (NOW ${String.format(Locale.US, "%.1f", row.currentRsi)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${String.format(Locale.US, "%.1f", row.fromRsi)} → ${String.format(Locale.US, "%.1f", row.toRsi)}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "LTP ${RiskMath.formatPrice(row.ltp, row.segment)} • Strength ${row.strengthScore}/100",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onOpenTicket,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = accent),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                    modifier = Modifier.testTag("rsi_div_trade_${row.symbol}")
                ) {
                    Text(if (row.isBullish) "Long Ticket" else "Short Ticket")
                }
            }
        }
    }
}
