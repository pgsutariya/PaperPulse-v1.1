package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.chart.LiquidityDeltaProfilerConfig
import com.example.domain.chart.LiquidityDeltaProfilerResult
import com.example.domain.chart.LiquidityHtfOption
import com.example.domain.chart.LiquidityProfilerMarket
import com.example.domain.chart.LiquidityProfilerStyle
import com.example.domain.signal.SignalDirection
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val UniBslRed = Color(0xFFFF3B5C)
private val UniSslGreen = Color(0xFF00C896)
private val UniHtfBslOrange = Color(0xFFFF9100)
private val UniHtfSslBlue = Color(0xFF00B0FF)
private val UniAmber = Color(0xFFFFB703)
private val UniEntryBlue = Color(0xFF2962FF)
private val UniBrightGreen = Color(0xFF00E676)
private val UniBrightRed = Color(0xFFFF1744)

private fun fmtUniPrice(v: Double?): String = v?.let {
    when {
        abs(it) >= 1000.0 -> String.format(Locale.US, "%,.2f", it)
        abs(it) >= 1.0 -> String.format(Locale.US, "%.2f", it)
        abs(it) >= 0.01 -> String.format(Locale.US, "%.4f", it)
        else -> String.format(Locale.US, "%.5f", it)
    }
} ?: "--"

private fun fmtUniCurrency(sym: String, amount: Double): String =
    "$sym${String.format(Locale.US, "%,d", amount.roundToLong())}"

/**
 * Collapsible on-chart Universal Market & HTF Dashboard HUD for
 * **Pradip-Universal Auto-Adaptive Liquidity Delta + HTF Overlay [India/MCX/Crypto/Forex] v6**.
 */
@Composable
fun LiquidityDeltaProfilerHudCard(
    result: LiquidityDeltaProfilerResult,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val dash = result.dashboard
    val levels = result.activeTradeLevels
    var expanded by remember { mutableStateOf(true) }

    val sessionColor = if (dash.sessionAllowed) UniSslGreen else UniBslRed
    val htfColor = when {
        dash.nearHtfBsl || dash.nearHtfSsl -> UniBrightGreen
        result.config.htfOnly -> UniAmber
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderAccent = when {
        levels?.isActive == true && levels.direction == SignalDirection.LONG ->
            if (levels.isHtfConfluent) UniBrightGreen else UniSslGreen
        levels?.isActive == true && levels.direction == SignalDirection.SHORT ->
            if (levels.isHtfConfluent) UniBrightRed else UniBslRed
        dash.nearHtfBsl -> UniHtfBslOrange
        dash.nearHtfSsl -> UniHtfSslBlue
        else -> sessionColor
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, borderAccent.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("liquidity_delta_profiler_hud_card")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "UNI LIQ-DELTA + HTF v6",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = sessionColor.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, sessionColor.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = if (dash.sessionAllowed) "ACTIVE" else "FILTERED",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = sessionColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (dash.nearHtfBsl || dash.nearHtfSsl) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = UniBrightGreen.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, UniBrightGreen.copy(alpha = 0.55f))
                            ) {
                                Text(
                                    text = "HTF ${dash.activeHtfLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = UniBrightGreen,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = "${dash.activeMarket.shortLabel} • ${dash.activeStyle.shortLabel} | HTF ${dash.activeHtfLabel} • HTF ${dash.activeHtfBslZones}B/${dash.activeHtfSslZones}S",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("liq_profiler_settings_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Configure Universal Liquidity Delta HTF Profiler",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.testTag("liq_profiler_expand_toggle")
                    ) {
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (expanded) "Collapse Liquidity Delta HUD" else "Expand Liquidity Delta HUD"
                        )
                    }
                }
            }

            if (expanded) {
                if (levels != null) {
                    val isLong = levels.direction == SignalDirection.LONG
                    val dirColor = when {
                        isLong && levels.isHtfConfluent -> UniBrightGreen
                        isLong -> UniSslGreen
                        levels.isHtfConfluent -> UniBrightRed
                        else -> UniBslRed
                    }
                    val slColor = if (levels.isBeLocked) UniAmber else UniBslRed
                    val slLabel = if (levels.isBeLocked) "BE SL (LOCKED)" else "SL"

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = dirColor.copy(alpha = 0.11f),
                        border = BorderStroke(1.dp, dirColor.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("liq_profiler_trade_levels_banner")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${levels.sideTag} • ${if (levels.isActive) "LIVE" else "LAST"}",
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = dirColor
                                )
                                Text(
                                    text = "ENTRY ${fmtUniPrice(levels.entry)}",
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = UniEntryBlue
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "$slLabel ${fmtUniPrice(levels.currentSl)}",
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = slColor
                                )
                                Text(
                                    text = "TP1 (${String.format(Locale.US, "%.2g", levels.tp1Mult)}R) ${fmtUniPrice(levels.tp1)}",
                                    style = MonoPriceSmall,
                                    color = UniSslGreen
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "TP2 (${String.format(Locale.US, "%.2g", levels.tp2Mult)}R) ${fmtUniPrice(levels.tp2)}",
                                    style = MonoPriceSmall,
                                    color = UniSslGreen
                                )
                                Text(
                                    text = "TP3 (${String.format(Locale.US, "%.2g", levels.tp3Mult)}R) ${fmtUniPrice(levels.tp3)}",
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UniBrightGreen
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = colors.border.copy(alpha = 0.55f))

                // Exact 8-row Pine Script Universal + HTF Dashboard
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProfilerMetricTile(
                        label = "Detected Market",
                        value = dash.activeMarket.label,
                        valueColor = UniAmber,
                        modifier = Modifier.weight(1f)
                    )
                    ProfilerMetricTile(
                        label = "Auto Style / HTF",
                        value = "${dash.activeStyle.shortLabel} | ${dash.activeHtfLabel}",
                        valueColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProfilerMetricTile(
                        label = "HTF Filter Mode",
                        value = dash.htfStateLabel,
                        valueColor = htfColor,
                        modifier = Modifier.weight(1f)
                    )
                    ProfilerMetricTile(
                        label = "Session / Filter",
                        value = if (dash.sessionAllowed) "ACTIVE" else "FILTERED",
                        valueColor = sessionColor,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProfilerMetricTile(
                        label = "TP1 Win Rate",
                        value = "${String.format(Locale.US, "%.1f", dash.winRatePercent)}% (${dash.totalSignals})",
                        valueColor = if (dash.winRatePercent >= 50.0) UniSslGreen else UniAmber,
                        modifier = Modifier.weight(1f)
                    )
                    ProfilerMetricTile(
                        label = "Target Instrument",
                        value = dash.targetInstrumentText,
                        valueColor = UniBrightGreen,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ProfilerMetricTile(
                        label = "Rec. Position Size",
                        value = dash.recommendedSizeText,
                        valueColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    ProfilerMetricTile(
                        label = "Max Risk Budget",
                        value = "${fmtUniCurrency(dash.currencySymbol, dash.maxRiskCapital)} (SL ${fmtUniPrice(dash.slDistancePts)})",
                        valueColor = UniAmber,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "LTF ${dash.activeBslZones}B/${dash.activeSslZones}S • VWAP ${fmtUniPrice(dash.latestVwap)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Health ≥${dash.effectiveMinHealth}% • RR ${String.format(Locale.US, "%.2g", dash.effectiveTp1Mult)}/${String.format(Locale.US, "%.2g", dash.effectiveTp2Mult)}/${String.format(Locale.US, "%.2g", dash.effectiveTp3Mult)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ProfilerMetricTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MonoPriceSmall,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Full 6-group settings modal for
 * **Pradip-Universal Auto-Adaptive Liquidity Delta + HTF Overlay [India/MCX/Crypto/Forex] v6**.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LiquidityDeltaProfilerSettingsSheet(
    config: LiquidityDeltaProfilerConfig,
    onUpdate: (LiquidityDeltaProfilerConfig) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var customLotText by remember(config.customLotSize) {
        mutableStateOf(if (config.customLotSize > 0) config.customLotSize.toString() else "")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Uni Liquidity Delta + HTF v6",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "India / MCX / Crypto / Forex Auto-Adaptive Engine",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onReset,
                    modifier = Modifier.testTag("liq_profiler_reset_btn")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Text("Reset")
                }
            }

            // 1. Universal Auto-Adaptation
            ProfilerSectionHeader("1. Universal Auto-Adaptation")
            Text(
                text = "Market Class",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LiquidityProfilerMarket.entries.forEach { mkt ->
                    FilterChip(
                        selected = config.market == mkt,
                        onClick = { onUpdate(config.copy(market = mkt)) },
                        label = { Text(mkt.shortLabel) },
                        modifier = Modifier.testTag("liq_market_${mkt.name.lowercase()}")
                    )
                }
            }

            Text(
                text = "Trading Style",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LiquidityProfilerStyle.entries.forEach { style ->
                    FilterChip(
                        selected = config.mode == style,
                        onClick = { onUpdate(config.copy(mode = style)) },
                        label = { Text(style.shortLabel) },
                        modifier = Modifier.testTag("liq_style_${style.name.lowercase()}")
                    )
                }
            }

            ProfilerSwitchRow(
                title = "Smart Market Session / Killzone Filter",
                subtitle = "India IST prime • MCX 09:15–23:15 • Forex 07:00–17:00 UTC • Crypto 24/7",
                checked = config.useSessionFilter,
                onCheckedChange = { onUpdate(config.copy(useSessionFilter = it)) },
                testTag = "liq_switch_session_filter"
            )

            HorizontalDivider()

            // 2. Higher-Timeframe (HTF) Liquidity Overlay
            ProfilerSectionHeader("2. Higher-Timeframe (HTF) Liquidity Overlay")
            ProfilerSwitchRow(
                title = "Show HTF BSL & SSL Zones",
                subtitle = "Orange dashed HTF resistance & Blue dashed HTF support boxes",
                checked = config.showHtf,
                onCheckedChange = { onUpdate(config.copy(showHtf = it)) },
                testTag = "liq_switch_show_htf"
            )
            ProfilerSwitchRow(
                title = "HTF Confluence Only (A+ Setups Only)",
                subtitle = "Only trigger sweeps aligned with an active HTF BSL/SSL zone",
                checked = config.htfOnly,
                onCheckedChange = { onUpdate(config.copy(htfOnly = it)) },
                testTag = "liq_switch_htf_only"
            )
            Text(
                text = "HTF Overlay Timeframe",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LiquidityHtfOption.entries.forEach { opt ->
                    FilterChip(
                        selected = config.htfOption == opt,
                        onClick = { onUpdate(config.copy(htfOption = opt)) },
                        label = { Text(opt.label) },
                        modifier = Modifier.testTag("liq_htf_${opt.name.lowercase()}")
                    )
                }
            }
            ProfilerStepperRow(
                label = "HTF Swing Lookback Length",
                valueText = "${config.htfSwingLen} bars",
                onDecrement = { onUpdate(config.copy(htfSwingLen = max(3, config.htfSwingLen - 1))) },
                onIncrement = { onUpdate(config.copy(htfSwingLen = min(25, config.htfSwingLen + 1))) },
                tagPrefix = "liq_htf_swing"
            )
            ProfilerStepperRow(
                label = "Max Active HTF Zones per Side",
                valueText = "${config.htfMaxZones}",
                onDecrement = { onUpdate(config.copy(htfMaxZones = max(1, config.htfMaxZones - 1))) },
                onIncrement = { onUpdate(config.copy(htfMaxZones = min(10, config.htfMaxZones + 1))) },
                tagPrefix = "liq_htf_max_zones"
            )

            HorizontalDivider()

            // 3. Current-TF Liquidity & Delta Engine
            ProfilerSectionHeader("3. Current-TF Liquidity & Delta Engine")
            ProfilerSwitchRow(
                title = "Auto-Tune Health & ATR Buffers per Asset Class",
                subtitle = "India Index 70% • Crypto 72% • MCX 68% • Stock/FX 65%",
                checked = config.autoTune,
                onCheckedChange = { onUpdate(config.copy(autoTune = it)) },
                testTag = "liq_switch_auto_tune"
            )
            if (!config.autoTune) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Manual Min Zone Health %",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "${config.manualMinHealth}%",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = config.manualMinHealth.toFloat(),
                    onValueChange = { v ->
                        onUpdate(config.copy(manualMinHealth = v.roundToInt().coerceIn(10, 95)))
                    },
                    valueRange = 10f..95f,
                    modifier = Modifier.testTag("liq_slider_min_health")
                )
            }
            ProfilerSwitchRow(
                title = "Require VWAP Alignment / Extension Filter",
                subtitle = "Short sweeps above Session VWAP, Long sweeps below Session VWAP",
                checked = config.useVwapFilter,
                onCheckedChange = { onUpdate(config.copy(useVwapFilter = it)) },
                testTag = "liq_switch_vwap_filter"
            )

            HorizontalDivider()

            // 4. Entry, Trailing SL & Multi-Target Levels
            ProfilerSectionHeader("4. Entry, Trailing SL & Multi-Target Levels")
            ProfilerSwitchRow(
                title = "Draw Entry, SL, TP1, TP2 & TP3",
                subtitle = "Plot active trade levels directly on the chart",
                checked = config.showLevels,
                onCheckedChange = { onUpdate(config.copy(showLevels = it)) },
                testTag = "liq_switch_show_levels"
            )
            ProfilerSwitchRow(
                title = "Auto-Move SL to Breakeven Once TP1 Hits",
                subtitle = "Locks stop loss monotonically at Entry (BE SL LOCKED)",
                checked = config.autoTrailBe,
                onCheckedChange = { onUpdate(config.copy(autoTrailBe = it)) },
                testTag = "liq_switch_auto_be"
            )
            ProfilerSwitchRow(
                title = "Auto-Adapt TP1/TP2/TP3 Ratios per Market",
                subtitle = "MCX 1.25/2.5/3.5R • Crypto 1.2/2.25/3.25R • Index 1/1.85/2.75R",
                checked = config.useAutoRr,
                onCheckedChange = { onUpdate(config.copy(useAutoRr = it)) },
                testTag = "liq_switch_auto_rr"
            )
            if (!config.useAutoRr) {
                ProfilerStepperRow(
                    label = "Manual TP1 RR (1:X)",
                    valueText = String.format(Locale.US, "1 : %.2f", config.manualTp1),
                    onDecrement = {
                        val next = max(0.5, ((config.manualTp1 - 0.25) * 100.0).roundToInt() / 100.0)
                        onUpdate(config.copy(manualTp1 = next))
                    },
                    onIncrement = {
                        val next = min(5.0, ((config.manualTp1 + 0.25) * 100.0).roundToInt() / 100.0)
                        onUpdate(config.copy(manualTp1 = next, manualTp2 = max(config.manualTp2, next + 0.25)))
                    },
                    tagPrefix = "liq_tp1"
                )
                ProfilerStepperRow(
                    label = "Manual TP2 RR (1:X)",
                    valueText = String.format(Locale.US, "1 : %.2f", config.manualTp2),
                    onDecrement = {
                        val next = max(config.manualTp1 + 0.25, ((config.manualTp2 - 0.25) * 100.0).roundToInt() / 100.0)
                        onUpdate(config.copy(manualTp2 = next))
                    },
                    onIncrement = {
                        val next = min(8.0, ((config.manualTp2 + 0.25) * 100.0).roundToInt() / 100.0)
                        onUpdate(config.copy(manualTp2 = next, manualTp3 = max(config.manualTp3, next + 0.25)))
                    },
                    tagPrefix = "liq_tp2"
                )
                ProfilerStepperRow(
                    label = "Manual TP3 RR (1:X)",
                    valueText = String.format(Locale.US, "1 : %.2f", config.manualTp3),
                    onDecrement = {
                        val next = max(config.manualTp2 + 0.25, ((config.manualTp3 - 0.25) * 100.0).roundToInt() / 100.0)
                        onUpdate(config.copy(manualTp3 = next))
                    },
                    onIncrement = {
                        val next = min(12.0, ((config.manualTp3 + 0.25) * 100.0).roundToInt() / 100.0)
                        onUpdate(config.copy(manualTp3 = next))
                    },
                    tagPrefix = "liq_tp3"
                )
            }

            HorizontalDivider()

            // 5. Universal Risk & Position Size Calculator
            ProfilerSectionHeader("5. Universal Risk & Position Size Calculator")
            ProfilerStepperRow(
                label = "Max Risk Per Trade (₹ India / $ FX & Crypto)",
                valueText = String.format(Locale.US, "%,.0f", config.riskCapital),
                onDecrement = {
                    val step = if (config.riskCapital <= 500.0) 100.0 else 500.0
                    onUpdate(config.copy(riskCapital = max(100.0, config.riskCapital - step)))
                },
                onIncrement = {
                    onUpdate(config.copy(riskCapital = min(500_000.0, config.riskCapital + 500.0)))
                },
                tagPrefix = "liq_risk_capital"
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(500.0, 2_000.0, 5_000.0, 10_000.0, 25_000.0).forEach { preset ->
                    FilterChip(
                        selected = abs(config.riskCapital - preset) < 1.0,
                        onClick = { onUpdate(config.copy(riskCapital = preset)) },
                        label = { Text(String.format(Locale.US, "%,.0f", preset)) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Index/MCX Option Delta (0.50 ATM, 1.00 Fut)",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = String.format(Locale.US, "%.2f", config.optionDelta),
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = config.optionDelta.toFloat(),
                onValueChange = { v ->
                    val snapped = ((v * 20f).roundToInt() / 20.0).coerceIn(0.10, 1.0)
                    onUpdate(config.copy(optionDelta = snapped))
                },
                valueRange = 0.10f..1.00f,
                modifier = Modifier.testTag("liq_slider_option_delta")
            )

            ProfilerStepperRow(
                label = "Option Strike Offset (0 ATM, -1 ITM, +1 OTM)",
                valueText = when {
                    config.strikeOffset == 0 -> "0 (ATM)"
                    config.strikeOffset < 0 -> "${config.strikeOffset} (ITM)"
                    else -> "+${config.strikeOffset} (OTM)"
                },
                onDecrement = { onUpdate(config.copy(strikeOffset = max(-5, config.strikeOffset - 1))) },
                onIncrement = { onUpdate(config.copy(strikeOffset = min(5, config.strikeOffset + 1))) },
                tagPrefix = "liq_strike_offset"
            )

            OutlinedTextField(
                value = customLotText,
                onValueChange = { raw ->
                    val digits = raw.filter { it.isDigit() }.take(6)
                    customLotText = digits
                    onUpdate(config.copy(customLotSize = digits.toIntOrNull() ?: 0))
                },
                label = { Text("Custom Lot Size (0 or empty = Auto-Detect)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("liq_input_custom_lot")
            )

            HorizontalDivider()

            // 6. Visuals & Dashboard
            ProfilerSectionHeader("6. Visuals & Dashboard")
            ProfilerSwitchRow(
                title = "Show Universal Market & HTF Dashboard",
                subtitle = "Display live 8-row market, HTF filter & position sizing card",
                checked = config.showDashboard,
                onCheckedChange = { onUpdate(config.copy(showDashboard = it)) },
                testTag = "liq_switch_show_dashboard"
            )

            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("liq_profiler_done_btn")
            ) {
                Text("Apply & Close")
            }
        }
    }
}

@Composable
private fun ProfilerSectionHeader(title: String) {
    Text(
        text = title.uppercase(Locale.US),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun ProfilerSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun ProfilerStepperRow(
    label: String,
    valueText: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    tagPrefix: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = onDecrement,
                modifier = Modifier.testTag("${tagPrefix}_dec")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Remove,
                    contentDescription = "Decrease $label"
                )
            }
            Text(
                text = valueText,
                style = MonoPriceSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            IconButton(
                onClick = onIncrement,
                modifier = Modifier.testTag("${tagPrefix}_inc")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Increase $label"
                )
            }
        }
    }
}
