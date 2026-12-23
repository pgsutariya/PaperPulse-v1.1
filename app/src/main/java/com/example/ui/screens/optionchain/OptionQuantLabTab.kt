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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.model.OptionType
import com.example.domain.options.ChainWhatIfResult
import com.example.domain.options.GammaRegime
import com.example.domain.options.GexProfileResult
import com.example.domain.options.OptionBuiltUpType
import com.example.domain.options.OptionsQuantLabEngine
import com.example.domain.options.UoaAndBuiltUpSnapshot
import com.example.domain.options.UnusualOptionActivityItem
import com.example.domain.options.WhatIfScenario
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

private enum class QuantLabMode(val label: String) {
    WHAT_IF("What-If"),
    GEX("GEX Profile"),
    UOA("UOA & Built-up"),
    OPTIMIZER("Optimizer"),
    REPAIR("Repair"),
    VOL_GRID("Vol Grid")
}

private enum class UoaFilter(val label: String) {
    ALL("All"),
    UNUSUAL("UOA Only"),
    CALLS("CE"),
    PUTS("PE"),
    LONG_BU("Long BU"),
    SHORT_BU("Short BU")
}

/**
 * Phase 2 Quant Options Lab combining:
 * 1. **Chain What-If Simulator** (Spot %, IV pts, DTE sliders via Black-Scholes)
 * 2. **GEX (Gamma Exposure)** per strike + Zero-Gamma Flip level & dealer regime
 * 3. **Unusual Option Activity (UOA)** & **Option Built-up** quadrant scanner
 */
@Composable
fun OptionQuantLabTab(
    state: OptionChainUiState,
    onOpenLegDetail: (String) -> Unit,
    onLoadLegsIntoBuilder: (List<com.example.domain.options.StrategyLeg>, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val snapshot = state.snapshot
    var mode by rememberSaveable { mutableStateOf(QuantLabMode.WHAT_IF) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("options_quant_lab_root")
    ) {
        // Sub-mode switcher pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .testTag("options_quant_lab_mode_row"),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QuantLabMode.entries.forEach { m ->
                FilterChip(
                    selected = mode == m,
                    onClick = { mode = m },
                    label = {
                        Text(
                            text = m.label,
                            fontWeight = if (mode == m) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.testTag("quant_lab_mode_${m.name.lowercase()}")
                )
            }
        }

        if (snapshot == null || snapshot.rows.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Loading option chain for ${state.selectedUnderlying}...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Column
        }

        when (mode) {
            QuantLabMode.WHAT_IF -> ChainWhatIfSection(snapshot = snapshot)
            QuantLabMode.GEX -> GexProfileSection(snapshot = snapshot)
            QuantLabMode.UOA -> UoaAndBuiltUpSection(snapshot = snapshot, onOpenLegDetail = onOpenLegDetail)
            QuantLabMode.OPTIMIZER -> StrategyOptimizerSection(
                snapshot = snapshot,
                onLoadIntoBuilder = onLoadLegsIntoBuilder
            )
            QuantLabMode.REPAIR -> StrategyRepairSection(snapshot = snapshot)
            QuantLabMode.VOL_GRID -> VolGridMatrixSection(snapshot = snapshot)
        }
    }
}

@Composable
private fun ChainWhatIfSection(snapshot: OptionChainSnapshot) {
    val tradingColors = LocalTradingColors.current
    var spotShockPct by rememberSaveable { mutableDoubleStateOf(0.0) }
    var ivShockPts by rememberSaveable { mutableDoubleStateOf(0.0) }
    var daysElapsed by rememberSaveable { mutableDoubleStateOf(0.0) }

    val baseDteDays = remember(snapshot.expiry, snapshot.updatedAtMillis) {
        (OptionGreeksCalculator.parseExpiryToYears(snapshot.expiry, snapshot.updatedAtMillis) * 365.0)
            .coerceIn(0.5, 90.0)
    }
    val safeDaysElapsed = daysElapsed.coerceIn(0.0, (baseDteDays - 0.1).coerceAtLeast(0.0))

    val result: ChainWhatIfResult = remember(snapshot, spotShockPct, ivShockPts, safeDaysElapsed) {
        OptionsQuantLabEngine.computeWhatIf(
            snapshot = snapshot,
            scenario = WhatIfScenario(
                spotShockPercent = spotShockPct,
                ivShockPoints = ivShockPts,
                daysElapsed = safeDaysElapsed
            )
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("what_if_simulator_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "what_if_controls") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Chain What-If Simulator",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Spot ${formatPrice(result.baseSpot)} → ${formatPrice(result.simulatedSpot)} • DTE ${String.format(Locale.US, "%.1f", result.simulatedDteDays)}d",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            onClick = {
                                spotShockPct = 0.0
                                ivShockPts = 0.0
                                daysElapsed = 0.0
                            },
                            modifier = Modifier.testTag("what_if_reset_button")
                        ) {
                            Text("Reset")
                        }
                    }

                    WhatIfSliderRow(
                        label = "Spot Shock",
                        valueText = String.format(Locale.US, "%+.1f%%", spotShockPct),
                        value = spotShockPct.toFloat(),
                        valueRange = -5f..5f,
                        onValueChange = { spotShockPct = it.toDouble() },
                        testTag = "what_if_spot_slider"
                    )
                    WhatIfSliderRow(
                        label = "IV Shift",
                        valueText = String.format(Locale.US, "%+.1f pts", ivShockPts),
                        value = ivShockPts.toFloat(),
                        valueRange = -10f..10f,
                        onValueChange = { ivShockPts = it.toDouble() },
                        testTag = "what_if_iv_slider"
                    )
                    WhatIfSliderRow(
                        label = "Time Decay",
                        valueText = String.format(Locale.US, "+%.1fd", safeDaysElapsed),
                        value = safeDaysElapsed.toFloat(),
                        valueRange = 0f..max(baseDteDays.toFloat() - 0.1f, 0.5f),
                        onValueChange = { daysElapsed = it.toDouble() },
                        testTag = "what_if_dte_slider"
                    )

                    HorizontalDivider(color = tradingColors.border)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("ATM Straddle (Now → Sim)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "${formatPrice(result.atmStraddleCurrent)} → ${formatPrice(result.atmStraddleSimulated)}",
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        val chgColor = when {
                            result.atmStraddleChange > 0.01 -> tradingColors.bullish
                            result.atmStraddleChange < -0.01 -> tradingColors.bearish
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = chgColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = String.format(Locale.US, "%+.2f", result.atmStraddleChange),
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold,
                                color = chgColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        item(key = "what_if_hdr") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("CE SIM (Δ)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                Text("STRIKE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.width(72.dp))
                Text("PE SIM (Δ)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
        }

        items(result.rows, key = { it.strikePrice.toPlainString() }) { row ->
            val bg = if (row.isAtm) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = bg,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Call side
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                        val ce = row.call
                        if (ce != null) {
                            val c = if (ce.priceChange >= 0.0) tradingColors.bullish else tradingColors.bearish
                            Text(
                                text = "${formatPrice(ce.simulatedPrice)}  (${String.format(Locale.US, "%+.1f", ce.priceChange)})",
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = c
                            )
                            Text(
                                text = "δ ${String.format(Locale.US, "%.2f→%.2f", ce.currentDelta, ce.simulatedDelta)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else Text("—", style = MonoPriceSmall)
                    }

                    // Strike
                    Text(
                        text = row.strikePrice.stripTrailingZeros().toPlainString(),
                        style = MonoPriceSmall,
                        fontWeight = if (row.isAtm) FontWeight.ExtraBold else FontWeight.Bold,
                        color = if (row.isAtm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(72.dp)
                    )

                    // Put side
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        val pe = row.put
                        if (pe != null) {
                            val c = if (pe.priceChange >= 0.0) tradingColors.bullish else tradingColors.bearish
                            Text(
                                text = "${formatPrice(pe.simulatedPrice)}  (${String.format(Locale.US, "%+.1f", pe.priceChange)})",
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = c
                            )
                            Text(
                                text = "δ ${String.format(Locale.US, "%.2f→%.2f", pe.currentDelta, pe.simulatedDelta)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else Text("—", style = MonoPriceSmall)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun WhatIfSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    testTag: String
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Text(valueText, style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
    }
}

@Composable
private fun GexProfileSection(snapshot: OptionChainSnapshot) {
    val tradingColors = LocalTradingColors.current
    val profile: GexProfileResult = remember(snapshot) {
        OptionsQuantLabEngine.computeGexProfile(snapshot)
    }
    val maxAbsGex = remember(profile) {
        profile.rows.maxOfOrNull { abs(it.netGexCr) }?.coerceAtLeast(0.01) ?: 0.01
    }
    val regimeColor = when (profile.regime) {
        GammaRegime.POSITIVE -> tradingColors.bullish
        GammaRegime.NEGATIVE -> tradingColors.bearish
        GammaRegime.NEUTRAL -> tradingColors.amber
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("gex_profile_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "gex_summary") {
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
                        Text(
                            text = "Gamma Exposure (GEX)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = regimeColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = profile.regime.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = regimeColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        text = profile.regime.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider(color = tradingColors.border)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        GexKpi("Net GEX", String.format(Locale.US, "%+.1f Cr", profile.netGexCr), regimeColor)
                        GexKpi("Zero Flip", profile.zeroGammaFlipStrike?.let { String.format(Locale.US, "%.0f", it) } ?: "—", tradingColors.cryptoCyan)
                        GexKpi("Call Wall", profile.callWallStrike?.stripTrailingZeros()?.toPlainString() ?: "—", tradingColors.bullish)
                        GexKpi("Put Wall", profile.putWallStrike?.stripTrailingZeros()?.toPlainString() ?: "—", tradingColors.bearish)
                    }
                }
            }
        }

        items(profile.rows, key = { it.strikePrice.toPlainString() }) { row ->
            val frac = (abs(row.netGexCr) / maxAbsGex).toFloat().coerceIn(0.03f, 1f)
            val isPos = row.netGexCr >= 0.0
            val barColor = if (isPos) tradingColors.bullish else tradingColors.bearish
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (row.isAtm) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = row.strikePrice.stripTrailingZeros().toPlainString(),
                        style = MonoPriceSmall,
                        fontWeight = if (row.isAtm) FontWeight.ExtraBold else FontWeight.SemiBold,
                        color = if (row.isAtm) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.width(64.dp)
                    )
                    // Diverging net GEX bar centered on 0
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
                            if (!isPos) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(frac)
                                        .height(10.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(barColor.copy(alpha = 0.85f))
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outline)
                        )
                        Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                            if (isPos) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(frac)
                                        .height(10.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(barColor.copy(alpha = 0.85f))
                                )
                            }
                        }
                    }
                    Text(
                        text = String.format(Locale.US, "%+.1f", row.netGexCr),
                        style = MonoPriceSmall,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = barColor,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(56.dp)
                    )
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun GexKpi(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(label, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun UoaAndBuiltUpSection(
    snapshot: OptionChainSnapshot,
    onOpenLegDetail: (String) -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val scan: UoaAndBuiltUpSnapshot = remember(snapshot) {
        OptionsQuantLabEngine.scanUnusualActivity(snapshot)
    }
    var filter by rememberSaveable { mutableStateOf(UoaFilter.ALL) }

    val filtered = remember(scan, filter) {
        scan.items.filter { item ->
            when (filter) {
                UoaFilter.ALL -> true
                UoaFilter.UNUSUAL -> item.isUnusual
                UoaFilter.CALLS -> item.optionType == OptionType.CE
                UoaFilter.PUTS -> item.optionType == OptionType.PE
                UoaFilter.LONG_BU -> item.builtUp == OptionBuiltUpType.LONG_BUILD_UP
                UoaFilter.SHORT_BU -> item.builtUp == OptionBuiltUpType.SHORT_BUILD_UP
            }
        }.take(40)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("uoa_scanner_list"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "uoa_summary") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Unusual Activity & Built-up Quadrants",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        GexKpi("UOA Hits", "${scan.unusualCount}/${scan.totalLegs}", tradingColors.amber)
                        GexKpi("Long BU", "${scan.longBuildUpCount}", tradingColors.bullish)
                        GexKpi("Short BU", "${scan.shortBuildUpCount}", tradingColors.bearish)
                        GexKpi("SC / LU", "${scan.shortCoveringCount} / ${scan.longUnwindingCount}", tradingColors.cryptoCyan)
                    }
                }
            }
        }

        item(key = "uoa_filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                UoaFilter.entries.forEach { f ->
                    FilterChip(
                        selected = filter == f,
                        onClick = { filter = f },
                        label = { Text(f.label) },
                        modifier = Modifier.testTag("uoa_filter_${f.name.lowercase()}")
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "uoa_empty") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No option legs match this filter on the current snapshot.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(filtered, key = { it.symbol }) { item ->
                UoaRowCard(item = item, onClick = { onOpenLegDetail(item.symbol) })
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun UoaRowCard(
    item: UnusualOptionActivityItem,
    onClick: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val buColor = when (item.builtUp) {
        OptionBuiltUpType.LONG_BUILD_UP -> tradingColors.bullish
        OptionBuiltUpType.SHORT_BUILD_UP -> tradingColors.bearish
        OptionBuiltUpType.SHORT_COVERING -> tradingColors.cryptoCyan
        OptionBuiltUpType.LONG_UNWINDING -> tradingColors.amber
        OptionBuiltUpType.NEUTRAL -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val chgColor = if (item.netChange >= 0.0) tradingColors.bullish else tradingColors.bearish

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (item.isUnusual) tradingColors.amber.copy(alpha = 0.6f) else tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .clickable(onClick = onClick)
            .testTag("uoa_row_${item.strikePrice}_${item.optionType.name}")
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${item.strikePrice.stripTrailingZeros().toPlainString()} ${item.optionType.name}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(shape = RoundedCornerShape(5.dp), color = buColor.copy(alpha = 0.14f)) {
                        Text(
                            text = item.builtUp.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = buColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (item.isUnusual) {
                        Surface(shape = RoundedCornerShape(5.dp), color = tradingColors.amberContainer) {
                            Text(
                                text = "UOA",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = tradingColors.amber,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "${item.ltp.toPlainString()} (${String.format(Locale.US, "%+.1f%%", item.changePercent)})",
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.Bold,
                    color = chgColor
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Vol ${OptionGreeksCalculator.formatOiCompact(item.volume)} • OI ${OptionGreeksCalculator.formatOiCompact(item.openInterest)} • ΔOI ${OptionGreeksCalculator.formatOiCompact(item.oiChange)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "V/OI ${String.format(Locale.US, "%.2fx", item.volumeToOiRatio)} • IV ${String.format(Locale.US, "%.1f%%", item.ivPercent)}",
                    style = MonoPriceSmall,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (item.unusualReasons.isNotEmpty()) {
                Text(
                    text = item.unusualReasons.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = tradingColors.amber,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

private fun formatPrice(v: Double): String = String.format(Locale.US, "%.2f", v)
