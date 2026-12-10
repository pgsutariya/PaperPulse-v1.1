package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.orderflow.AmdCompatibilityTier
import com.example.domain.orderflow.AmdFrvpProfile
import com.example.domain.orderflow.AmdPocAnalysis
import com.example.domain.orderflow.AmdRangeAnchorMode
import com.example.domain.orderflow.AmdSetupStage
import com.example.domain.signal.SignalDirection
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private fun fmtAmdPrice(v: Double?): String = v?.let {
    when {
        abs(it) >= 1000 -> String.format(Locale.US, "%,.2f", it)
        abs(it) >= 1 -> String.format(Locale.US, "%.2f", it)
        else -> String.format(Locale.US, "%.4f", it)
    }
} ?: "--"

private fun fmtAmdVol(v: Double): String = when {
    abs(v) >= 1e6 -> String.format(Locale.US, "%.2fM", v / 1e6)
    abs(v) >= 1e3 -> String.format(Locale.US, "%.1fK", v / 1e3)
    else -> String.format(Locale.US, "%.0f", v)
}

/**
 * Compact banner shown right above/below the live chart canvas when AMD + FRVP + Delta is active,
 * surfacing underlying Futures redirects for Options/Spot Indices or live POC Retest status.
 */
@Composable
fun AmdPocLiveStatusStrip(
    analysis: AmdPocAnalysis,
    onSwitchToUnderlying: (String) -> Unit,
    onOpenAmdTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val compat = analysis.compatibility

    if (!compat.directChartingWorks) {
        val accent = if (compat.tier == AmdCompatibilityTier.LOW_FOREX) colors.amber else MaterialTheme.colorScheme.primary
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = accent.copy(alpha = 0.12f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
            modifier = modifier
                .fillMaxWidth()
                .testTag("amd_guardrail_banner")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.Warning, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = compat.tier.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = accent
                    )
                    Text(
                        text = compat.warningBanner ?: compat.executionRule,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                compat.recommendedChartSymbol?.let { targetSym ->
                    TextButton(
                        onClick = { onSwitchToUnderlying(targetSym) },
                        modifier = Modifier.testTag("amd_switch_underlying_button")
                    ) {
                        Text("Use $targetSym", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        return
    }

    val stageColor = when (analysis.stage) {
        AmdSetupStage.POC_RETEST_ENTRY -> colors.bullish
        AmdSetupStage.DISTRIBUTION -> if (analysis.direction == SignalDirection.SHORT) colors.bearish else colors.bullish
        AmdSetupStage.POC_RECLAIM -> colors.amber
        AmdSetupStage.INVALIDATED_DELTA_VETO -> colors.bearish
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, stageColor.copy(alpha = 0.4f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenAmdTab)
            .testTag("amd_live_status_strip")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = stageColor.copy(alpha = 0.16f)
            ) {
                Text(
                    text = analysis.stage.shortLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = stageColor,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "POC ${fmtAmdPrice(analysis.profile.pocPrice)} • ${analysis.deltaDataLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = analysis.headline,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = "Open AMD + POC Tab",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/**
 * Dedicated Chart Panel Tab implementing the full **AMD + Fixed Range Volume Profile + Delta Profile**
 * workspace: compatibility guardrails, IST session blueprint, interactive 20–40 row FRVP + Delta
 * visualizer, 5-stage AMD stepper, and dual-vehicle Futures / ATM-ITM Option execution.
 */
@Composable
fun AmdFrvpDeltaTabContent(
    analysis: AmdPocAnalysis?,
    anchorMode: AmdRangeAnchorMode,
    rowCount: Int,
    deltaVetoEnabled: Boolean,
    overlayEnabled: Boolean,
    deltaProfileOverlayEnabled: Boolean = true,
    onSelectAnchorMode: (AmdRangeAnchorMode) -> Unit,
    onChangeRowCount: (Int) -> Unit,
    onToggleDeltaVeto: (Boolean) -> Unit,
    onToggleOverlay: () -> Unit,
    onToggleDeltaProfileOverlay: () -> Unit = {},
    onSwitchToUnderlying: (String) -> Unit,
    onReturnToChart: () -> Unit,
    onExecuteFutures: () -> Unit,
    onExecuteOption: (strike: Int, optionType: String) -> Unit,
    onOpenOptionChain: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current

    if (analysis == null) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
            modifier = modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "AMD + Fixed Range Volume & Delta Profile",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Loading candle & orderflow history to anchor the Accumulation box and compute the Point of Control (POC).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val compat = analysis.compatibility
    val bp = analysis.sessionBlueprint
    val stageAccent = when (analysis.stage) {
        AmdSetupStage.POC_RETEST_ENTRY -> colors.bullish
        AmdSetupStage.DISTRIBUTION -> if (analysis.direction == SignalDirection.SHORT) colors.bearish else colors.bullish
        AmdSetupStage.POC_RECLAIM -> colors.amber
        AmdSetupStage.INVALIDATED_DELTA_VETO -> colors.bearish
        else -> MaterialTheme.colorScheme.primary
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("amd_frvp_delta_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Segment Compatibility Guardrail Banner (Options / Spot Index / Spot Forex)
        if (!compat.directChartingWorks || compat.warningBanner != null) {
            val warnColor = if (compat.tier == AmdCompatibilityTier.LOW_FOREX) colors.amber else MaterialTheme.colorScheme.primary
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = warnColor.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, warnColor.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = warnColor, modifier = Modifier.size(18.dp))
                        Text(
                            text = compat.tier.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = warnColor
                        )
                    }
                    Text(
                        text = compat.executionRule,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    compat.recommendedChartSymbol?.let { target ->
                        Button(
                            onClick = { onSwitchToUnderlying(target) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("amd_panel_redirect_futures_btn")
                        ) {
                            Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Analyze Underlying Futures ($target)")
                        }
                    }
                }
            }
        }

        // 2. Hero Stage & Conviction Summary Card
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, stageAccent.copy(alpha = 0.45f)),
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
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = stageAccent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = analysis.stage.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = stageAccent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            analysis.direction?.let { dir ->
                                val dirColor = if (dir == SignalDirection.LONG) colors.bullish else colors.bearish
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = dirColor.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = if (dir == SignalDirection.LONG) "BULLISH" else "BEARISH",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = dirColor,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = analysis.headline,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = stageAccent.copy(alpha = 0.14f)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "${analysis.convictionScore}%",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = stageAccent
                            )
                            Text(
                                text = "Score",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                AmdFiveStepStepper(stage = analysis.stage)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AmdMetricPill("POC", fmtAmdPrice(analysis.profile.pocPrice), colors.amber, Modifier.weight(1f))
                    AmdMetricPill("Box High", fmtAmdPrice(analysis.rangeHigh), MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                    AmdMetricPill("Box Low", fmtAmdPrice(analysis.rangeLow), MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AmdMetricPill("VAH / VAL", "${fmtAmdPrice(analysis.profile.valueAreaHigh)} / ${fmtAmdPrice(analysis.profile.valueAreaLow)}", MaterialTheme.colorScheme.onSurface, Modifier.weight(1.3f))
                    AmdMetricPill(
                        "Sweep",
                        fmtAmdPrice(analysis.sweepExtremePrice),
                        if (analysis.sweepAbsorptionConfirmed) colors.bullish else colors.amber,
                        Modifier.weight(0.85f)
                    )
                    AmdMetricPill(
                        "R:R",
                        analysis.riskRewardRatio?.let { String.format(Locale.US, "1:%.1f", it) } ?: "--",
                        colors.bullish,
                        Modifier.weight(0.65f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isTrueTick = compat.deltaProfileEnabled && !analysis.profile.isDeltaEstimated
                    val badgeColor = when {
                        !compat.deltaProfileEnabled -> colors.amber
                        isTrueTick -> colors.bullish
                        else -> MaterialTheme.colorScheme.secondary
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = badgeColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = analysis.deltaDataLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = onToggleOverlay) {
                            Text(if (overlayEnabled) "Hide On Chart" else "Show On Chart", style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(onClick = onReturnToChart) {
                            Text("View Chart", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // 3. Side-by-Side Fixed Range Volume Profile + Delta Profile Visualizer
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Fixed Range Volume + Delta Profile",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Anchored Bars ${analysis.rangeStartIndex}–${analysis.rangeEndIndex} • ${analysis.profile.rowCount} rows • Vol ${fmtAmdVol(analysis.profile.totalVolume)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (compat.deltaProfileEnabled) {
                        val netD = analysis.profile.netDelta
                        val dCol = if (netD >= 0.0) colors.bullish else colors.bearish
                        Text(
                            text = "Net Δ ${if (netD >= 0) "+" else ""}${fmtAmdVol(netD)}",
                            style = MonoPriceSmall,
                            fontWeight = FontWeight.Bold,
                            color = dCol
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AmdRangeAnchorMode.entries.forEach { mode ->
                        FilterChip(
                            selected = anchorMode == mode,
                            onClick = { onSelectAnchorMode(mode) },
                            label = { Text(mode.label, maxLines = 1) },
                            modifier = Modifier.testTag("amd_anchor_${mode.name.lowercase()}")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Rows: $rowCount",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = rowCount.toFloat(),
                        onValueChange = { onChangeRowCount(it.roundToInt().coerceIn(20, 40)) },
                        valueRange = 20f..40f,
                        steps = 19,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("amd_row_count_slider")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = overlayEnabled,
                        onClick = onToggleOverlay,
                        label = { Text("FRVP on Chart", maxLines = 1) },
                        modifier = Modifier.testTag("amd_toggle_frvp_overlay_chip")
                    )
                    FilterChip(
                        selected = deltaProfileOverlayEnabled && compat.deltaProfileEnabled,
                        onClick = onToggleDeltaProfileOverlay,
                        enabled = compat.deltaProfileEnabled,
                        label = { Text("Delta Profile on Chart", maxLines = 1) },
                        modifier = Modifier.testTag("amd_toggle_delta_overlay_chip")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Delta Validation at POC Retest",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Filter entries where aggressive flow opposes POC retest • synced with Strategy Workbench & Signals",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = deltaVetoEnabled,
                        onCheckedChange = onToggleDeltaVeto,
                        enabled = compat.deltaProfileEnabled,
                        modifier = Modifier.testTag("amd_delta_veto_switch")
                    )
                }

                SideBySideVolumeDeltaProfileChart(
                    profile = analysis.profile,
                    currentPrice = analysis.currentPrice,
                    deltaEnabled = compat.deltaProfileEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(235.dp)
                        .testTag("amd_side_by_side_profile_canvas")
                )
            }
        }

        // 4. Institutional Execution Blueprint (Dual-Vehicle: Direct Futures + ATM/1-ITM Option)
        if (analysis.direction != null && analysis.entryPrice != null && analysis.stopLossPrice != null) {
            val isLong = analysis.direction == SignalDirection.LONG
            val dirColor = if (isLong) colors.bullish else colors.bearish
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, dirColor.copy(alpha = 0.45f)),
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
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(
                                imageVector = if (isLong) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown,
                                contentDescription = null,
                                tint = dirColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Execution Plan (${if (isLong) "LONG" else "SHORT"})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = dirColor
                            )
                        }
                        if (bp.sizingMultiplier < 1.0) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = colors.amber.copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = "Size ${bp.sizingMultiplier}×",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.amber,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AmdMetricPill("POC Entry", fmtAmdPrice(analysis.entryPrice), MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                        AmdMetricPill("Hard SL (Wick)", fmtAmdPrice(analysis.stopLossPrice), colors.bearish, Modifier.weight(1f))
                        AmdMetricPill("T1 / T2", "${fmtAmdPrice(analysis.target1Price)} / ${fmtAmdPrice(analysis.target2Price)}", colors.bullish, Modifier.weight(1.2f))
                    }

                    Button(
                        onClick = onExecuteFutures,
                        enabled = !analysis.retestDeltaVetoed,
                        colors = ButtonDefaults.buttonColors(containerColor = dirColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("amd_execute_futures_btn")
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (analysis.retestDeltaVetoed) "Entry Vetoed by Opposing Delta"
                            else "Execute ${if (isLong) "BUY" else "SELL"} ${analysis.symbol} (SL @ Wick)"
                        )
                    }

                    analysis.optionSuggestion?.let { opt ->
                        HorizontalDivider(color = colors.border)
                        Text(
                            text = "Options Execution (Anchored to Underlying Futures SL)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = opt.note,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onExecuteOption(opt.atmStrike, opt.optionType) },
                                enabled = !analysis.retestDeltaVetoed,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("amd_execute_atm_option_btn")
                            ) {
                                Text(opt.atmContractLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(
                                onClick = { onExecuteOption(opt.itm1Strike, opt.optionType) },
                                enabled = !analysis.retestDeltaVetoed,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("amd_execute_itm_option_btn")
                            ) {
                                Text(opt.itm1ContractLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        TextButton(
                            onClick = { onOpenOptionChain(opt.underlyingFuturesSymbol) },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Icon(Icons.Rounded.GridOn, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Open Option Chain")
                        }
                    }
                }
            }
        }

        // 5. IST Institutional Session Blueprint & Checklist
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Rounded.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Session Blueprint • ${bp.marketTitle}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "Live Window: ${bp.currentWindowLabel}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (bp.isWeekendCryptoFilterActive || bp.isWeeklyExpiryCautionActive) colors.amber else colors.bullish
                )
                Text(
                    text = "Accumulation: ${bp.accumulationWindowIst}\nManipulation & Distribution: ${bp.manipulationDistributionWindowIst}\nBest Timeframes: ${bp.preferredTimeframes}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = bp.sessionNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )

                HorizontalDivider(color = colors.border)
                Text(
                    text = "AMD + POC + Delta Rule Verification",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
                analysis.checklist.forEach { item ->
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val isWarn = item.contains("VETO", ignoreCase = true) ||
                            item.contains("Weekend", ignoreCase = true) ||
                            item.contains("zero", ignoreCase = true)
                        Icon(
                            imageVector = if (isWarn) Icons.Rounded.Warning else Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = if (isWarn) colors.amber else colors.bullish,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(14.dp)
                        )
                        Text(
                            text = item,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AmdFiveStepStepper(stage: AmdSetupStage) {
    val colors = LocalTradingColors.current
    val steps = listOf("Acc", "Sweep", "Reclaim", "Retest", "Dist")
    val activeStep = stage.stepIndex
    val isVetoed = stage == AmdSetupStage.INVALIDATED_DELTA_VETO

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        steps.forEachIndexed { idx, label ->
            val stepNum = idx + 1
            val reached = !isVetoed && activeStep >= stepNum
            val current = !isVetoed && activeStep == stepNum
            val bg = when {
                isVetoed && stepNum == 4 -> colors.bearish.copy(alpha = 0.22f)
                current -> colors.bullish.copy(alpha = 0.24f)
                reached -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            }
            val fg = when {
                isVetoed && stepNum == 4 -> colors.bearish
                current -> colors.bullish
                reached -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = bg,
                modifier = Modifier.weight(1f)
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(vertical = 5.dp, horizontal = 2.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(fg)
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                        color = fg,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun AmdMetricPill(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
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
 * Dual-pane Canvas plotting the **Fixed Range Volume Profile** on the left half (total volume +
 * gold POC + Value Area highlight) and the mirrored **Delta Profile** on the right half (green
 * positive / red negative net aggressor imbalance per price level).
 */
@Composable
fun SideBySideVolumeDeltaProfileChart(
    profile: AmdFrvpProfile,
    currentPrice: Double,
    deltaEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val surfaceBg = MaterialTheme.colorScheme.surfaceContainerLow
    val dividerCol = colors.border
    val vaColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
    val outsideVaColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.30f)
    val pocColor = colors.amber
    val bullCol = colors.bullish
    val bearCol = colors.bearish
    val textCol = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("FIXED RANGE VP (POC / VA)", style = MaterialTheme.typography.labelSmall, color = textCol, fontWeight = FontWeight.SemiBold)
            Text(
                text = if (deltaEnabled) "DELTA PROFILE (SELL | BUY)" else "DELTA DISABLED",
                style = MaterialTheme.typography.labelSmall,
                color = if (deltaEnabled) textCol else colors.amber,
                fontWeight = FontWeight.SemiBold
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .background(surfaceBg)
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val bins = profile.bins
                if (bins.isEmpty()) return@Canvas
                val maxVol = bins.maxOf { it.totalVolume }.coerceAtLeast(1e-6)
                val maxSideVol = bins.maxOf { maxOf(it.buyVolume, it.sellVolume) }.coerceAtLeast(1e-6)
                val maxAbsDelta = bins.maxOf { abs(it.delta) }.coerceAtLeast(1e-6)
                val rowH = size.height / bins.size.toFloat()
                val gap = (rowH * 0.14f).coerceIn(0.6f, 2f)
                val leftPaneW = if (deltaEnabled) size.width * 0.48f else size.width * 0.96f
                val deltaCenterX = size.width * 0.74f
                val deltaHalfW = size.width * 0.23f

                if (deltaEnabled) {
                    drawLine(dividerCol, Offset(leftPaneW, 0f), Offset(leftPaneW, size.height), strokeWidth = 1f)
                    drawLine(dividerCol.copy(alpha = 0.65f), Offset(deltaCenterX, 0f), Offset(deltaCenterX, size.height), strokeWidth = 0.9f)
                }

                bins.forEachIndexed { idx, bin ->
                    val yTop = idx * rowH + gap * 0.5f
                    val h = (rowH - gap).coerceAtLeast(1.6f)

                    val volFrac = (bin.totalVolume / maxVol).toFloat().coerceIn(0f, 1f)
                    val volW = (volFrac * (leftPaneW - 8f)).coerceAtLeast(2f)
                    val vCol = when {
                        bin.isPoc -> pocColor
                        bin.inValueArea -> vaColor
                        else -> outsideVaColor
                    }
                    drawRoundRect(
                        color = vCol,
                        topLeft = Offset(4f, yTop),
                        size = Size(volW, h),
                        cornerRadius = CornerRadius(2f, 2f)
                    )

                    if (deltaEnabled) {
                        // Aggressive Sell volume (red, extends left) vs Aggressive Buy volume (green, extends right)
                        val sellW = ((bin.sellVolume / maxSideVol).toFloat().coerceIn(0f, 1f) * deltaHalfW)
                        val buyW = ((bin.buyVolume / maxSideVol).toFloat().coerceIn(0f, 1f) * deltaHalfW)
                        if (sellW > 0.8f) {
                            drawRoundRect(
                                color = bearCol.copy(alpha = if (bin.isPoc) 0.48f else 0.30f),
                                topLeft = Offset((deltaCenterX - sellW).coerceAtLeast(leftPaneW + 2f), yTop),
                                size = Size(sellW, h),
                                cornerRadius = CornerRadius(2f, 2f)
                            )
                        }
                        if (buyW > 0.8f) {
                            drawRoundRect(
                                color = bullCol.copy(alpha = if (bin.isPoc) 0.48f else 0.30f),
                                topLeft = Offset(deltaCenterX, yTop),
                                size = Size(buyW.coerceAtMost((size.width - deltaCenterX - 2f).coerceAtLeast(1f)), h),
                                cornerRadius = CornerRadius(2f, 2f)
                            )
                        }
                        // Vivid net delta core bar (Buy - Sell)
                        val dFrac = (abs(bin.delta) / maxAbsDelta).toFloat().coerceIn(0f, 1f)
                        val dW = (dFrac * deltaHalfW).coerceAtLeast(1.5f)
                        val coreH = (h * 0.54f).coerceAtLeast(1.2f)
                        val coreY = yTop + (h - coreH) * 0.5f
                        val dCol = if (bin.delta >= 0.0) bullCol.copy(alpha = if (bin.isPoc) 0.98f else 0.86f)
                        else bearCol.copy(alpha = if (bin.isPoc) 0.98f else 0.86f)
                        val xStart = if (bin.delta >= 0.0) deltaCenterX else (deltaCenterX - dW).coerceAtLeast(leftPaneW + 2f)
                        drawRoundRect(
                            color = dCol,
                            topLeft = Offset(xStart, coreY),
                            size = Size(dW, coreH),
                            cornerRadius = CornerRadius(2f, 2f)
                        )
                    }

                    if (bin.isPoc) {
                        val midY = yTop + h * 0.5f
                        drawLine(pocColor.copy(alpha = 0.65f), Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.2f)
                    }
                }

                val topPrice = bins.first().priceHigh
                val botPrice = bins.last().priceLow
                val span = (topPrice - botPrice).coerceAtLeast(1e-9)
                if (currentPrice in botPrice..topPrice) {
                    val cy = ((topPrice - currentPrice) / span * size.height).toFloat().coerceIn(2f, size.height - 2f)
                    drawLine(Color.White.copy(alpha = 0.85f), Offset(0f, cy), Offset(size.width, cy), strokeWidth = 1.4f)
                }
            }
        }
        if (deltaEnabled && profile.totalVolume > 0.0) {
            val buyPct = ((profile.totalBuyVolume / profile.totalVolume) * 100.0).coerceIn(0.0, 100.0)
            val sellPct = (100.0 - buyPct).coerceIn(0.0, 100.0)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Agg Sell ${fmtAmdVol(profile.totalSellVolume)} (${String.format(Locale.US, "%.0f%%", sellPct)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = bearCol,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Agg Buy ${fmtAmdVol(profile.totalBuyVolume)} (${String.format(Locale.US, "%.0f%%", buyPct)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = bullCol,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
