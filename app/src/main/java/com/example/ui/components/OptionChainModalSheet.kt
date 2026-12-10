package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionLegQuote
import com.example.domain.model.OrderSide
import com.example.domain.strategy.GrowthvistaConfluenceEngine
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

/**
 * Shared UI state for the Growthvista Near-the-Money Option Chain modal sheet.
 */
data class OptionChainModalState(
    val isVisible: Boolean = false,
    val underlying: String = "",
    val selectedExpiry: String? = null,
    val isLoading: Boolean = false,
    val isSeededFallback: Boolean = false,
    val errorMessage: String? = null,
    val snapshot: OptionChainSnapshot? = null,
    val openingToken: String? = null
)

/**
 * Growthvista Derivative Analysis Option Chain Modal displaying Near-the-Money (NTM) Call and Put
 * strikes, LTP, Open Interest (with resistance/support heat bars), Volume, PCR, and Max OI walls.
 *
 * Tapping any Call or Put LTP opens its 5-minute Analytical Chart View for premium-chart analysis.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionChainModalSheet(
    state: OptionChainModalState,
    spotChartButtonLabel: String = "Analyze 5m Spot Chart",
    onSelectExpiry: (String) -> Unit,
    onRefresh: () -> Unit,
    onSelectOptionContract: (OptionLegQuote) -> Unit,
    onAnalyzeSpotChart: () -> Unit,
    onOpenFullOptionChain: (String) -> Unit,
    onDismiss: () -> Unit
) {
    if (!state.isVisible) return

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tradingColors = LocalTradingColors.current
    var strikeRadius by remember { mutableIntStateOf(5) }

    val summary = remember(state.snapshot, strikeRadius) {
        state.snapshot?.let { GrowthvistaConfluenceEngine.summarizeNearTheMoney(it, radiusStrikes = strikeRadius) }
    }
    val maxRowOi = remember(summary) {
        val rows = summary?.ntmRows.orEmpty()
        rows.maxOfOrNull { maxOf(it.call?.openInterest ?: 0L, it.put?.openInterest ?: 0L) }
            ?.coerceAtLeast(1L) ?: 1L
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("option_chain_modal_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GridOn,
                            contentDescription = "Option Chain",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(8.dp).size(18.dp)
                        )
                    }
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${state.underlying} Option Chain",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (state.isSeededFallback) {
                                    tradingColors.amber.copy(alpha = 0.16f)
                                } else {
                                    tradingColors.bullishContainer
                                }
                            ) {
                                Text(
                                    text = if (state.isSeededFallback) "SEEDED" else "LIVE",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (state.isSeededFallback) tradingColors.amber else tradingColors.bullish,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        val snap = state.snapshot
                        Text(
                            text = if (snap != null) {
                                "Spot ${formatStrikePrice(snap.spotPrice)} • ATM ${formatStrikePrice(snap.atmStrike)} • Growthvista NTM"
                            } else {
                                "Fetching near-the-money Call & Put strikes…"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.testTag("option_chain_modal_refresh")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Option Chain")
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("option_chain_modal_close")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close Option Chain")
                    }
                }
            }

            // Expiry + NTM Strike Radius Chips
            val snap = state.snapshot
            if (snap != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    snap.availableExpiries.take(4).forEach { exp ->
                        FilterChip(
                            selected = exp == snap.expiry,
                            onClick = { onSelectExpiry(exp) },
                            label = { Text(exp, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("option_chain_modal_expiry_$exp")
                        )
                    }
                    FilterChip(
                        selected = strikeRadius == 5,
                        onClick = { strikeRadius = 5 },
                        label = { Text("±5 NTM", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("option_chain_modal_radius_5")
                    )
                    FilterChip(
                        selected = strikeRadius == 8,
                        onClick = { strikeRadius = 8 },
                        label = { Text("±8 Strikes", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("option_chain_modal_radius_8")
                    )
                }
            }

            // Growthvista Derivative Bias Summary Card
            if (summary != null) {
                val biasColor = when (summary.biasSide) {
                    OrderSide.BUY -> tradingColors.bullish
                    OrderSide.SELL -> tradingColors.bearish
                    null -> tradingColors.amber
                }
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, biasColor.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    biasColor.copy(alpha = 0.12f),
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                )
                            ),
                            shape = RoundedCornerShape(14.dp)
                        )
                        .testTag("option_chain_modal_derivative_summary")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "GROWTHVISTA DERIVATIVE BIAS",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = summary.biasLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = biasColor
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MetricPill(
                                label = "Call Wall (Res)",
                                value = summary.maxCallOiStrike?.let {
                                    "${formatStrikePrice(it)} (${formatCompactOi(summary.maxCallOi)})"
                                } ?: "--",
                                valueColor = tradingColors.bearish
                            )
                            MetricPill(
                                label = "Put Wall (Sup)",
                                value = summary.maxPutOiStrike?.let {
                                    "${formatStrikePrice(it)} (${formatCompactOi(summary.maxPutOi)})"
                                } ?: "--",
                                valueColor = tradingColors.bullish
                            )
                            MetricPill(
                                label = "NTM Vol C/P",
                                value = "${formatCompactOi(summary.totalNtmCallVolume)} / ${formatCompactOi(summary.totalNtmPutVolume)}",
                                valueColor = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Loading / Error / Table Body
            when {
                state.isLoading && state.snapshot == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                            Text(
                                text = "Fetching near-the-money Call & Put strikes…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                summary == null || summary.ntmRows.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = state.errorMessage ?: "No near-the-money option strikes available.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                else -> {
                    Text(
                        text = "Tap any CE or PE LTP to open its 5m Analytical Premium Chart",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Table Header
                    Surface(
                        shape = RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HeaderCell("CALL OI", Modifier.weight(1.05f), tradingColors.bearish, TextAlign.Start)
                            HeaderCell("VOL", Modifier.weight(0.85f), MaterialTheme.colorScheme.onSurfaceVariant, TextAlign.End)
                            HeaderCell("CE LTP", Modifier.weight(1.05f), tradingColors.bullish, TextAlign.End)
                            HeaderCell("STRIKE", Modifier.weight(1.15f), MaterialTheme.colorScheme.primary, TextAlign.Center)
                            HeaderCell("PE LTP", Modifier.weight(1.05f), tradingColors.bearish, TextAlign.Start)
                            HeaderCell("VOL", Modifier.weight(0.85f), MaterialTheme.colorScheme.onSurfaceVariant, TextAlign.Start)
                            HeaderCell("PUT OI", Modifier.weight(1.05f), tradingColors.bullish, TextAlign.End)
                        }
                    }

                    // NTM Strikes Ladder
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 180.dp, max = 330.dp)
                            .clip(RoundedCornerShape(bottomStart = 10.dp, bottomEnd = 10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .testTag("option_chain_modal_strike_list")
                    ) {
                        items(summary.ntmRows, key = { it.strikePrice.toPlainString() }) { row ->
                            NtmStrikeRow(
                                row = row,
                                maxOi = maxRowOi,
                                openingToken = state.openingToken,
                                onSelectLeg = onSelectOptionContract
                            )
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )
                        }
                    }
                }
            }

            // Bottom Action Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onAnalyzeSpotChart,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("option_chain_modal_spot_chart_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CandlestickChart,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = spotChartButtonLabel,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenFullOptionChain(state.underlying)
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("option_chain_modal_full_hub_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Open Full Option Chain Hub",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Full Hub", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun NtmStrikeRow(
    row: OptionChainRow,
    maxOi: Long,
    openingToken: String?,
    onSelectLeg: (OptionLegQuote) -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val rowBg = if (row.isAtm) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.36f)
    } else {
        Color.Transparent
    }
    val callOiFraction = ((row.call?.openInterest ?: 0L).toFloat() / maxOi.toFloat()).coerceIn(0f, 1f)
    val putOiFraction = ((row.put?.openInterest ?: 0L).toFloat() / maxOi.toFloat()).coerceIn(0f, 1f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(rowBg)
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .testTag("ntm_strike_row_${row.strikePrice.stripTrailingZeros().toPlainString()}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // CALL OI with visual resistance bar
        Box(
            modifier = Modifier
                .weight(1.05f)
                .height(34.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (callOiFraction > 0.02f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(callOiFraction)
                        .fillMaxHeight(0.7f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(tradingColors.bearish.copy(alpha = 0.16f))
                )
            }
            Text(
                text = row.call?.let { formatCompactOi(it.openInterest) } ?: "--",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 3.dp)
            )
        }

        // CALL Volume
        Text(
            text = row.call?.let { formatCompactOi(it.volume) } ?: "--",
            style = MonoPriceSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.85f).padding(end = 3.dp)
        )

        // CALL LTP (tappable -> 5m premium chart)
        val callLeg = row.call
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = tradingColors.bullishContainer.copy(alpha = 0.45f),
            modifier = Modifier
                .weight(1.05f)
                .heightIn(min = 40.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(enabled = callLeg != null && openingToken == null) {
                    callLeg?.let(onSelectLeg)
                }
                .testTag("ntm_ce_ltp_${row.strikePrice.stripTrailingZeros().toPlainString()}")
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                if (callLeg != null && openingToken == callLeg.symbolToken) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        text = callLeg?.let { formatLtp(it.ltp) } ?: "--",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = tradingColors.bullish,
                        textAlign = TextAlign.End
                    )
                }
            }
        }

        // STRIKE Center
        Column(
            modifier = Modifier.weight(1.15f).padding(horizontal = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = formatStrikePrice(row.strikePrice),
                style = MonoPriceMedium,
                fontWeight = if (row.isAtm) FontWeight.ExtraBold else FontWeight.SemiBold,
                color = if (row.isAtm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            if (row.isAtm) {
                Text(
                    text = "ATM",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        // PUT LTP (tappable -> 5m premium chart)
        val putLeg = row.put
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = tradingColors.bearishContainer.copy(alpha = 0.45f),
            modifier = Modifier
                .weight(1.05f)
                .heightIn(min = 40.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(enabled = putLeg != null && openingToken == null) {
                    putLeg?.let(onSelectLeg)
                }
                .testTag("ntm_pe_ltp_${row.strikePrice.stripTrailingZeros().toPlainString()}")
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                if (putLeg != null && openingToken == putLeg.symbolToken) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        text = putLeg?.let { formatLtp(it.ltp) } ?: "--",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = tradingColors.bearish,
                        textAlign = TextAlign.Start
                    )
                }
            }
        }

        // PUT Volume
        Text(
            text = row.put?.let { formatCompactOi(it.volume) } ?: "--",
            style = MonoPriceSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Start,
            modifier = Modifier.weight(0.85f).padding(start = 3.dp)
        )

        // PUT OI with visual support bar
        Box(
            modifier = Modifier
                .weight(1.05f)
                .height(34.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            if (putOiFraction > 0.02f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(putOiFraction)
                        .fillMaxHeight(0.7f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(tradingColors.bullish.copy(alpha = 0.16f))
                )
            }
            Text(
                text = row.put?.let { formatCompactOi(it.openInterest) } ?: "--",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 3.dp)
            )
        }
    }
}

@Composable
private fun HeaderCell(
    text: String,
    modifier: Modifier,
    color: Color,
    align: TextAlign
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = color,
        textAlign = align,
        maxLines = 1,
        modifier = modifier
    )
}

@Composable
private fun MetricPill(
    label: String,
    value: String,
    valueColor: Color
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoPriceSmall,
            fontWeight = FontWeight.Bold,
            color = valueColor
        )
    }
}

private fun formatStrikePrice(value: BigDecimal): String {
    val stripped = value.stripTrailingZeros()
    return if (stripped.scale() <= 0) stripped.toPlainString()
    else String.format(Locale.US, "%.2f", value.toDouble())
}

private fun formatLtp(value: BigDecimal): String =
    String.format(Locale.US, "%.2f", value.toDouble())

private fun formatCompactOi(value: Long): String = when {
    value >= 10_000_000L -> String.format(Locale.US, "%.1fCr", value / 10_000_000.0)
    value >= 100_000L -> String.format(Locale.US, "%.1fL", value / 100_000.0)
    value >= 1_000L -> String.format(Locale.US, "%.1fK", value / 1_000.0)
    else -> value.toString()
}
