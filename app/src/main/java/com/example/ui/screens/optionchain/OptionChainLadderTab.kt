package com.example.ui.screens.optionchain

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.engine.MarketClock
import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.engine.OptionLegQuote
import com.example.domain.engine.RiskMath
import com.example.domain.model.OrderSide
import com.example.domain.options.OptionsAnalyticsCalculator
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

/**
 * Phase 5.1 Option Chain strike ladder tab.
 *
 * Displays configurable 32 / 64 / 128 strikes with all 10 required columns:
 * `strike, CE OI, CE volume, CE LTP, CE IV, PE OI, PE volume, PE LTP, PE IV, PCR`.
 * Shows a clear `"Connect Angel One to load live chain"` banner whenever seeded sample data is active.
 */
@Composable
fun OptionChainLadderTab(
    state: OptionChainUiState,
    listState: LazyListState,
    onSelectExpiry: (String) -> Unit,
    onSelectStrikeCount: (Int) -> Unit,
    onSetViewMode: (OptionChainViewMode) -> Unit,
    onManualRefresh: (Boolean) -> Unit,
    onOpenFeedSettings: () -> Unit,
    onTapLeg: (OptionLegQuote) -> Unit,
    onAddLegToBuilder: (OptionLegQuote, OrderSide) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val snap = state.snapshot

    Column(modifier = modifier.fillMaxSize()) {
        // Seeded fallback disclosure banner when Angel One is disconnected
        if (state.isSeededFallback) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = tradingColors.amber.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, tradingColors.amber.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .testTag("oc_seeded_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudOff,
                        contentDescription = "Seeded sample data notice",
                        tint = tradingColors.amber,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Seeded sample chain — connect Angel One to load live chain.",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onOpenFeedSettings,
                        modifier = Modifier.testTag("oc_connect_angel_button")
                    ) {
                        Text("Connect", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Expiry Selector Chips
        if (snap != null && snap.availableExpiries.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "EXP:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold
                )
                snap.availableExpiries.take(8).forEach { exp ->
                    FilterChip(
                        selected = snap.expiry == exp,
                        onClick = { onSelectExpiry(exp) },
                        label = { Text(exp, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("oc_expiry_$exp")
                    )
                }
            }
        }

        // Strike Count (32 / 64 / 128) + View Mode Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "STRIKES:",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Bold
            )
            OptionsAnalyticsCalculator.SUPPORTED_STRIKE_COUNTS.forEach { count ->
                FilterChip(
                    selected = state.strikeCount == count,
                    onClick = { onSelectStrikeCount(count) },
                    label = { Text("$count", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("oc_strikes_$count"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    )
                )
            }
            Spacer(Modifier.width(4.dp))
            OptionChainViewMode.entries.forEach { mode ->
                FilterChip(
                    selected = state.viewMode == mode,
                    onClick = { onSetViewMode(mode) },
                    label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("oc_mode_${mode.name.lowercase()}"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tradingColors.violetContainer,
                        selectedLabelColor = tradingColors.violet
                    )
                )
            }
        }

        // Spot + PCR + Max Pain + ATM IV Banner
        if (snap != null) {
            OptionChainAnalyticsCard(
                snapshot = snap,
                isRefreshing = state.isRefreshing,
                isSeeded = state.isSeededFallback
            )
        }

        when {
            state.isLoading && snap == null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "Loading ${state.selectedUnderlying} Option Chain (${state.strikeCount} strikes)...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
            snap == null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = state.errorMessage ?: "Option chain unavailable",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tradingColors.bearish,
                            textAlign = TextAlign.Center
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { onManualRefresh(false) }) { Text("Retry") }
                            TextButton(onClick = { onManualRefresh(true) }) { Text("Reload Scrip Master") }
                        }
                    }
                }
            }
            else -> {
                OptionChainTableHeader(viewMode = state.viewMode)

                val maxCallOi = remember(snap.rows) {
                    snap.rows.maxOfOrNull { it.call?.openInterest ?: 0L }?.coerceAtLeast(1L) ?: 1L
                }
                val maxPutOi = remember(snap.rows) {
                    snap.rows.maxOfOrNull { it.put?.openInterest ?: 0L }?.coerceAtLeast(1L) ?: 1L
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("option_chain_list"),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(snap.rows, key = { it.strikePrice.toPlainString() }) { row ->
                        OptionChainStrikeRow(
                            row = row,
                            spotPrice = snap.spotPrice,
                            viewMode = state.viewMode,
                            maxCallOi = maxCallOi,
                            maxPutOi = maxPutOi,
                            openingToken = state.openingToken,
                            wallStrike = state.vwapWallStrike,
                            wallVerdict = state.vwapWallVerdict,
                            onTapLeg = onTapLeg,
                            onAddLegToBuilder = onAddLegToBuilder
                        )
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = tradingColors.border.copy(alpha = 0.55f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionChainAnalyticsCard(
    snapshot: OptionChainSnapshot,
    isRefreshing: Boolean,
    isSeeded: Boolean
) {
    val tradingColors = LocalTradingColors.current
    val isPos = snapshot.spotChange >= BigDecimal.ZERO
    val spotColor = if (isPos) tradingColors.bullish else tradingColors.bearish
    val sign = if (isPos) "+" else ""

    val pcrColor = when {
        snapshot.pcr >= 1.05 -> tradingColors.bullish
        snapshot.pcr in 0.01..0.75 -> tradingColors.bearish
        else -> MaterialTheme.colorScheme.onSurface
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
    ) {
        Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "${snapshot.underlying} SPOT",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = snapshot.exchange,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(5.dp),
                            color = if (isSeeded) tradingColors.amber.copy(alpha = 0.16f) else tradingColors.bullishContainer
                        ) {
                            Text(
                                text = "${snapshot.rows.size} STRIKES",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 9.sp,
                                color = if (isSeeded) tradingColors.amber else tradingColors.bullish,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "₹${snapshot.spotPrice.toPlainString()}",
                            style = MonoPriceMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$sign${snapshot.spotChange.toPlainString()} ($sign${snapshot.spotChangePercent.toPlainString()}%)",
                            style = MonoPriceSmall,
                            color = spotColor
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(11.dp), strokeWidth = 1.6.dp)
                        }
                        Text(
                            text = if (isSeeded) "SEEDED SAMPLE" else snapshot.greeksSourceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSeeded) tradingColors.amber else tradingColors.violet,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    Text(
                        text = "IST ${MarketClock.formatIstTime(snapshot.updatedAtMillis)} • Tap CE/PE",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricMiniPill(
                    label = "PCR",
                    value = if (snapshot.pcr > 0.0) String.format(Locale.US, "%.2f", snapshot.pcr) else "-",
                    valueColor = pcrColor
                )
                MetricMiniPill(
                    label = "MAX PAIN",
                    value = snapshot.maxPainStrike?.stripTrailingZeros()?.toPlainString() ?: "-",
                    valueColor = MaterialTheme.colorScheme.primary
                )
                MetricMiniPill(
                    label = "ATM IV",
                    value = snapshot.atmIvPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "-",
                    valueColor = tradingColors.violet
                )
                MetricMiniPill(
                    label = "CE / PE OI",
                    value = "${OptionGreeksCalculator.formatOiCompact(snapshot.totalCallOi)} / ${OptionGreeksCalculator.formatOiCompact(snapshot.totalPutOi)}",
                    valueColor = MaterialTheme.colorScheme.onSurface
                )
            }

            val totalOi = (snapshot.totalCallOi + snapshot.totalPutOi).coerceAtLeast(1L)
            val callFraction = (snapshot.totalCallOi.toFloat() / totalOi.toFloat()).coerceIn(0.05f, 0.95f)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
            ) {
                Box(
                    modifier = Modifier
                        .weight(callFraction)
                        .fillMaxHeight()
                        .background(tradingColors.bearish.copy(alpha = 0.8f))
                )
                Box(
                    modifier = Modifier
                        .weight((1f - callFraction).coerceAtLeast(0.05f))
                        .fillMaxHeight()
                        .background(tradingColors.bullish.copy(alpha = 0.8f))
                )
            }
        }
    }
}

@Composable
private fun MetricMiniPill(
    label: String,
    value: String,
    valueColor: Color
) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 9.sp,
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

@Composable
private fun OptionChainTableHeader(viewMode: OptionChainViewMode) {
    val tradingColors = LocalTradingColors.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = when (viewMode) {
                    OptionChainViewMode.OI_LTP -> "CE OI • VOL • LTP"
                    OptionChainViewMode.GREEKS -> "CE IV • LTP • Δ Θ Γ"
                    OptionChainViewMode.ALL -> "CE: OI • VOL • IV • LTP"
                },
                style = MaterialTheme.typography.labelSmall,
                color = tradingColors.bullish,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Start
            )
            Text(
                text = "STRIKE\nPCR",
                style = MaterialTheme.typography.labelSmall,
                fontSize = 9.sp,
                lineHeight = 11.sp,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.width(72.dp),
                textAlign = TextAlign.Center
            )
            Text(
                text = when (viewMode) {
                    OptionChainViewMode.OI_LTP -> "LTP • VOL • PE OI"
                    OptionChainViewMode.GREEKS -> "LTP • PE IV • Δ Θ Γ"
                    OptionChainViewMode.ALL -> "PE: LTP • IV • VOL • OI"
                },
                style = MaterialTheme.typography.labelSmall,
                color = tradingColors.bearish,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.End
            )
        }
    }
}

@Composable
private fun OptionChainStrikeRow(
    row: OptionChainRow,
    spotPrice: BigDecimal,
    viewMode: OptionChainViewMode,
    maxCallOi: Long,
    maxPutOi: Long,
    openingToken: String?,
    wallStrike: Double?,
    wallVerdict: com.example.domain.analysis.VwapWallVerdict?,
    onTapLeg: (OptionLegQuote) -> Unit,
    onAddLegToBuilder: (OptionLegQuote, OrderSide) -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val callItm = row.strikePrice < spotPrice
    val putItm = row.strikePrice > spotPrice
    val strikePcr = OptionsAnalyticsCalculator.strikePcr(row)
    val isVwapWall = wallStrike != null &&
        wallVerdict != null &&
        wallVerdict != com.example.domain.analysis.VwapWallVerdict.NEUTRAL &&
        kotlin.math.abs(row.strikePrice.toDouble() - wallStrike) < 0.01
    val wallAccent = when (wallVerdict) {
        com.example.domain.analysis.VwapWallVerdict.UNWINDING_SQUEEZE -> Color(0xFF00E5FF)
        com.example.domain.analysis.VwapWallVerdict.IV_PANIC_VETO -> tradingColors.bearish
        else -> tradingColors.amber
    }

    val callBg = when {
        row.isAtm -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        isVwapWall -> wallAccent.copy(alpha = 0.14f)
        callItm -> tradingColors.bullish.copy(alpha = 0.08f)
        else -> Color.Transparent
    }
    val putBg = when {
        row.isAtm -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        isVwapWall -> wallAccent.copy(alpha = 0.14f)
        putItm -> tradingColors.bearish.copy(alpha = 0.08f)
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                when {
                    row.isAtm -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.14f)
                    isVwapWall -> wallAccent.copy(alpha = 0.10f)
                    else -> Color.Transparent
                }
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OptionLegCell(
            leg = row.call,
            isCallSide = true,
            viewMode = viewMode,
            oiRatio = ((row.call?.openInterest ?: 0L).toFloat() / maxCallOi.toFloat()).coerceIn(0f, 1f),
            backgroundColor = callBg,
            isOpening = row.call != null && openingToken == row.call.symbolToken,
            onTap = { row.call?.let(onTapLeg) },
            onAddToBuilder = { row.call?.let { onAddLegToBuilder(it, OrderSide.BUY) } },
            modifier = Modifier.weight(1f)
        )

        // Center Strike + per-strike PCR Pill
        Box(
            modifier = Modifier
                .width(72.dp)
                .padding(vertical = 5.dp, horizontal = 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = when {
                    row.isAtm -> MaterialTheme.colorScheme.primary
                    isVwapWall -> wallAccent.copy(alpha = 0.20f)
                    else -> MaterialTheme.colorScheme.surfaceContainer
                },
                border = when {
                    row.isAtm -> null
                    isVwapWall -> BorderStroke(1.2.dp, wallAccent)
                    else -> BorderStroke(0.5.dp, tradingColors.border)
                }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = row.strikePrice.stripTrailingZeros().toPlainString(),
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = if (row.isAtm) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    Text(
                        text = strikePcr?.let { String.format(Locale.US, "PCR %.2f", it) } ?: "PCR —",
                        style = MonoPriceSmall,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (row.isAtm) {
                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1
                    )
                    if (row.isAtm) {
                        Text(
                            text = "ATM",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    if (isVwapWall) {
                        val badgeLabel = when (wallVerdict) {
                            com.example.domain.analysis.VwapWallVerdict.UNWINDING_SQUEEZE -> "SQZ WALL"
                            com.example.domain.analysis.VwapWallVerdict.IV_PANIC_VETO -> "IV VETO"
                            else -> "±2SD WALL"
                        }
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 7.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (row.isAtm) MaterialTheme.colorScheme.onPrimary else wallAccent,
                            modifier = Modifier.testTag("oc_vwap_wall_badge_${row.strikePrice.toInt()}")
                        )
                    }
                }
            }
        }

        OptionLegCell(
            leg = row.put,
            isCallSide = false,
            viewMode = viewMode,
            oiRatio = ((row.put?.openInterest ?: 0L).toFloat() / maxPutOi.toFloat()).coerceIn(0f, 1f),
            backgroundColor = putBg,
            isOpening = row.put != null && openingToken == row.put.symbolToken,
            onTap = { row.put?.let(onTapLeg) },
            onAddToBuilder = { row.put?.let { onAddLegToBuilder(it, OrderSide.BUY) } },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun OptionLegCell(
    leg: OptionLegQuote?,
    isCallSide: Boolean,
    viewMode: OptionChainViewMode,
    oiRatio: Float,
    backgroundColor: Color,
    isOpening: Boolean,
    onTap: () -> Unit,
    onAddToBuilder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val barColor = if (isCallSide) {
        tradingColors.bearish.copy(alpha = 0.16f)
    } else {
        tradingColors.bullish.copy(alpha = 0.16f)
    }

    Box(
        modifier = modifier
            .background(backgroundColor)
            .clickable(enabled = leg != null && !isOpening, onClick = onTap)
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        if (leg == null) {
            Text(
                text = "—",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center)
            )
            return@Box
        }

        if (oiRatio > 0.02f && viewMode != OptionChainViewMode.GREEKS) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(oiRatio)
                    .height(14.dp)
                    .align(if (isCallSide) Alignment.TopEnd else Alignment.TopStart)
                    .clip(RoundedCornerShape(3.dp))
                    .background(barColor)
            )
        }

        val ltpText = if (leg.ltp > BigDecimal.ZERO) RiskMath.formatPrice(leg.ltp, leg.segment) else "—"
        val oiText = OptionGreeksCalculator.formatOiCompact(leg.openInterest)
        val volText = OptionGreeksCalculator.formatOiCompact(leg.volume)
        val ivText = leg.greeks?.let { String.format(Locale.US, "%.1f%%", it.ivPercent) } ?: "—"
        val g = leg.greeks

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Line 1: OI + LTP (and quick +B add-to-builder badge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isCallSide) {
                    Text(
                        text = "OI $oiText",
                        style = MonoPriceSmall,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (isOpening) "..." else ltpText,
                        style = MonoPriceSmall,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else {
                    Text(
                        text = if (isOpening) "..." else ltpText,
                        style = MonoPriceSmall,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "OI $oiText",
                        style = MonoPriceSmall,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Line 2: Volume + IV (always visible in ALL/OI_LTP, Greeks detail in GREEKS)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (viewMode == OptionChainViewMode.GREEKS && g != null) {
                    Text(
                        text = String.format(Locale.US, "IV %s • Δ%.2f Θ%.1f", ivText, g.delta, g.thetaPerDay),
                        style = MonoPriceSmall,
                        fontSize = 9.sp,
                        color = tradingColors.violet,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Text(
                        text = "V $volText • IV $ivText",
                        style = MonoPriceSmall,
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.clickable(onClick = onAddToBuilder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Add leg to Strategy Builder",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(10.dp)
                        )
                        Text(
                            text = "B",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}
