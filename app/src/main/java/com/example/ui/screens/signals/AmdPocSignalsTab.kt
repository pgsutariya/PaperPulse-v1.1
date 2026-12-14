package com.example.ui.screens.signals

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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.orderflow.AmdFrvpDeltaEngine
import com.example.domain.orderflow.AmdPocAnalysis
import com.example.domain.orderflow.AmdSetupStage
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalStopManager
import com.example.domain.signal.Timeframe
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SegmentBadge
import com.example.ui.screens.chart.SideBySideVolumeDeltaProfileChart
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs

enum class AmdMarketFilter(val label: String) {
    ALL("All Markets"),
    NSE_FUTURES("NSE/BSE Fut"),
    MCX("MCX Fut"),
    CRYPTO_PERPS("Crypto Perps"),
    LIQUID_CASH("NSE/BSE Cash")
}

data class AmdPocSignalScanItem(
    val analysis: AmdPocAnalysis,
    val timeframe: Timeframe,
    val armedAtMillis: Long = System.currentTimeMillis()
)

data class AmdPocSignalsTabState(
    val items: List<AmdPocSignalScanItem> = emptyList(),
    val actionableCount: Int = 0,
    val marketFilter: AmdMarketFilter = AmdMarketFilter.ALL,
    val timeframe: Timeframe = Timeframe.M5,
    val actionableOnly: Boolean = false,
    val deltaValidationEnabled: Boolean = true,
    val deltaVetoedCount: Int = 0,
    val isScanning: Boolean = false,
    val lastScannedLabel: String = ""
)

private fun fmtSigPrice(v: Double?): String = v?.let {
    when {
        abs(it) >= 1000 -> String.format(Locale.US, "%,.2f", it)
        abs(it) >= 1 -> String.format(Locale.US, "%.2f", it)
        else -> String.format(Locale.US, "%.4f", it)
    }
} ?: "--"

@Composable
fun AmdPocSignalsTab(
    state: AmdPocSignalsTabState,
    onSelectMarketFilter: (AmdMarketFilter) -> Unit,
    onSelectTimeframe: (Timeframe) -> Unit,
    onToggleActionableOnly: () -> Unit,
    onToggleDeltaValidation: () -> Unit = {},
    onScanNow: () -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onTradeFutures: (AmdPocAnalysis) -> Unit,
    onTradeOption: (AmdPocAnalysis, strike: Int, optionType: String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(bottom = 24.dp),
    headerContent: LazyListScope.() -> Unit = {}
) {
    val colors = LocalTradingColors.current
    val nseBp = AmdFrvpDeltaEngine.evaluateSessionBlueprint(MarketSegment.NSE)
    val mcxBp = AmdFrvpDeltaEngine.evaluateSessionBlueprint(MarketSegment.MCX)
    val cryptoBp = AmdFrvpDeltaEngine.evaluateSessionBlueprint(MarketSegment.CRYPTO)

    // Filtered cards
    val visibleItems = state.items.filter { item ->
        val a = item.analysis
        val marketOk = when (state.marketFilter) {
            AmdMarketFilter.ALL -> true
            AmdMarketFilter.NSE_FUTURES ->
                (a.segment == MarketSegment.NSE || a.segment == MarketSegment.BSE) && a.instrumentType == InstrumentType.FUTURES
            AmdMarketFilter.MCX -> a.segment == MarketSegment.MCX
            AmdMarketFilter.CRYPTO_PERPS -> a.segment == MarketSegment.CRYPTO
            AmdMarketFilter.LIQUID_CASH ->
                (a.segment == MarketSegment.NSE || a.segment == MarketSegment.BSE) && a.instrumentType == InstrumentType.STOCK
        }
        val deltaOk = !state.deltaValidationEnabled || !a.retestDeltaVetoed
        val stageOk = !state.actionableOnly || a.isActionable
        marketOk && deltaOk && stageOk
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("signals_amd_poc_tab"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        headerContent()

        // Header + IST Institutional Liquidity Windows Matrix
        item(key = "amd_header_blueprint") {
            Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "AMD + Fixed Range VP + Delta Scanner",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${state.actionableCount} actionable POC setups • Futures & liquid exchange volume only (no spot index/option distortion)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onScanNow,
                        enabled = !state.isScanning,
                        modifier = Modifier.testTag("amd_signals_rescan_btn")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Rescan AMD POC Setups")
                    }
                }

                // 3-Market IST Session Blueprint Pills
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SessionWindowMiniCard(
                        title = "NSE Fut",
                        status = if (nseBp.inManipulationWindow) "Manip/Dist" else if (nseBp.inAccumulationWindow) "Acc Box" else "Idle",
                        window = "09:15–10:15 / 10:15+",
                        active = nseBp.inManipulationWindow || nseBp.inAccumulationWindow,
                        warning = nseBp.isWeeklyExpiryCautionActive,
                        modifier = Modifier.weight(1f)
                    )
                    SessionWindowMiniCard(
                        title = "MCX Fut",
                        status = if (mcxBp.inManipulationWindow) "US Sweep" else if (mcxBp.inAccumulationWindow) "Day Box" else "Idle",
                        window = "09:00–17:00 / 17:30+",
                        active = mcxBp.inManipulationWindow || mcxBp.inAccumulationWindow,
                        warning = false,
                        modifier = Modifier.weight(1f)
                    )
                    SessionWindowMiniCard(
                        title = "Crypto Perp",
                        status = if (cryptoBp.isWeekendCryptoFilterActive) "Wknd 0.5×" else if (cryptoBp.inManipulationWindow) "LDN/NY" else "Asia Box",
                        window = "Asia → LDN → NY",
                        active = !cryptoBp.isWeekendCryptoFilterActive,
                        warning = cryptoBp.isWeekendCryptoFilterActive,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (state.isScanning) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            }
        }

        // Market filter row
        item(key = "amd_market_filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AmdMarketFilter.entries.forEach { mf ->
                    FilterChip(
                        selected = state.marketFilter == mf,
                        onClick = { onSelectMarketFilter(mf) },
                        label = { Text(mf.label, maxLines = 1) },
                        modifier = Modifier.testTag("amd_market_filter_${mf.name.lowercase()}")
                    )
                }
            }
        }

        // Timeframe + Actionable filter row
        item(key = "amd_tf_delta_filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(Timeframe.M3, Timeframe.M5, Timeframe.M15, Timeframe.H1).forEach { tf ->
                    FilterChip(
                        selected = state.timeframe == tf,
                        onClick = { onSelectTimeframe(tf) },
                        label = { Text(tf.label) },
                        modifier = Modifier.testTag("amd_tf_filter_${tf.name.lowercase()}")
                    )
                }
                FilterChip(
                    selected = state.actionableOnly,
                    onClick = onToggleActionableOnly,
                    label = { Text("POC Retest / Reclaim Only") },
                    modifier = Modifier.testTag("amd_actionable_only_chip")
                )
                FilterChip(
                    selected = state.deltaValidationEnabled,
                    onClick = onToggleDeltaValidation,
                    label = {
                        val suffix = if (state.deltaValidationEnabled && state.deltaVetoedCount > 0) {
                            " (${state.deltaVetoedCount} vetoed)"
                        } else if (state.deltaValidationEnabled) {
                            ": ON"
                        } else {
                            ": OFF"
                        }
                        Text("Δ Veto @ POC$suffix")
                    },
                    modifier = Modifier.testTag("amd_signals_delta_veto_chip")
                )
            }
        }

        if (visibleItems.isEmpty()) {
            item(key = "amd_empty_state") {
                EmptyStatePanel(
                    icon = Icons.Rounded.CandlestickChart,
                    title = "No matching AMD + POC setups",
                    subtitle = if (state.actionableOnly) {
                        "Switch off 'POC Retest / Reclaim Only' to monitor instruments currently forming Accumulation boxes or Manipulation sweeps."
                    } else {
                        "Tap Refresh above to scan NSE Futures, MCX Commodities, and Crypto Perpetuals."
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp)
                )
            }
        } else {
            items(visibleItems, key = { "${it.analysis.symbol}_${it.timeframe.name}" }) { item ->
                AmdPocSignalCard(
                    item = item,
                    onOpenChart = { onOpenChart(item.analysis.symbol, item.timeframe.name) },
                    onTradeFutures = { onTradeFutures(item.analysis) },
                    onTradeOption = { strike, optType -> onTradeOption(item.analysis, strike, optType) }
                )
            }
        }
    }
}

@Composable
private fun SessionWindowMiniCard(
    title: String,
    status: String,
    window: String,
    active: Boolean,
    warning: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val accent = when {
        warning -> colors.amber
        active -> colors.bullish
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Rounded.Schedule, contentDescription = null, tint = accent, modifier = Modifier.size(12.dp))
                Text(title, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Text(status, style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(window, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AmdPocSignalCard(
    item: AmdPocSignalScanItem,
    onOpenChart: () -> Unit,
    onTradeFutures: () -> Unit,
    onTradeOption: (strike: Int, optionType: String) -> Unit
) {
    val colors = LocalTradingColors.current
    val a = item.analysis
    val stageColor = when (a.stage) {
        AmdSetupStage.POC_RETEST_ENTRY -> colors.bullish
        AmdSetupStage.DISTRIBUTION -> if (a.direction == SignalDirection.SHORT) colors.bearish else colors.bullish
        AmdSetupStage.POC_RECLAIM -> colors.amber
        AmdSetupStage.INVALIDATED_DELTA_VETO -> colors.bearish
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (a.isActionable) stageColor.copy(alpha = 0.55f) else colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("amd_signal_card_${a.symbol}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Header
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
                    Text(
                        text = a.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    SegmentBadge(a.segment)
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Text(
                            text = item.timeframe.label,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    a.direction?.let { dir ->
                        val dc = if (dir == SignalDirection.LONG) colors.bullish else colors.bearish
                        Surface(shape = RoundedCornerShape(5.dp), color = dc.copy(alpha = 0.16f)) {
                            Text(
                                text = dir.name,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = dc,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Surface(shape = RoundedCornerShape(5.dp), color = stageColor.copy(alpha = 0.16f)) {
                        Text(
                            text = "${a.stage.shortLabel} • ${a.convictionScore}%",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = stageColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Text(
                text = a.headline,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium
            )

            // Delta Source & Session Badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isTrueTick = a.compatibility.deltaProfileEnabled && !a.profile.isDeltaEstimated
                val dCol = if (isTrueTick) colors.bullish else MaterialTheme.colorScheme.secondary
                Surface(shape = RoundedCornerShape(5.dp), color = dCol.copy(alpha = 0.13f)) {
                    Text(
                        text = a.deltaDataLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = dCol,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                if (a.sessionBlueprint.isWeekendCryptoFilterActive) {
                    Surface(shape = RoundedCornerShape(5.dp), color = colors.amber.copy(alpha = 0.16f)) {
                        Text(
                            text = "Weekend 0.5× Size",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.amber,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (a.sweepAbsorptionConfirmed) {
                    Surface(shape = RoundedCornerShape(5.dp), color = colors.bullish.copy(alpha = 0.14f)) {
                        Text(
                            text = "Δ Absorbed",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.bullish,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            // Inline Mini Fixed Range Volume + Delta Profile Histogram
            if (a.profile.bins.isNotEmpty()) {
                SideBySideVolumeDeltaProfileChart(
                    profile = a.profile,
                    currentPrice = a.currentPrice,
                    deltaEnabled = a.compatibility.deltaProfileEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(92.dp)
                )
            }

            val stopState = remember(
                a.symbol,
                a.entryPrice,
                a.stopLossPrice,
                a.target1Price,
                a.target2Price,
                a.direction,
                a.currentPrice
            ) {
                val entry = a.entryPrice
                val sl = a.stopLossPrice
                val t1 = a.target1Price ?: a.target2Price
                val dir = a.direction
                if (entry != null && sl != null && t1 != null && dir != null) {
                    SignalStopManager.evaluateMonotonic(
                        key = "amd:${a.symbol}_${item.timeframe.name}_${dir.name}",
                        entry = entry,
                        currentStop = sl,
                        initialStop = sl,
                        target1 = t1,
                        isLong = dir == SignalDirection.LONG,
                        livePrice = a.currentPrice
                    )
                } else {
                    null
                }
            }

            // Levels Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LevelBadge("POC", fmtSigPrice(a.profile.pocPrice), colors.amber, Modifier.weight(1f))
                LevelBadge("Sweep", fmtSigPrice(a.sweepExtremePrice), MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                LevelBadge(
                    label = stopState?.stopLabel("Hard SL") ?: "Hard SL",
                    value = fmtSigPrice(stopState?.effectiveStop ?: a.stopLossPrice),
                    color = when {
                        stopState?.isTrailing == true -> colors.bullish
                        stopState?.isStopAtCost == true -> colors.amber
                        else -> colors.bearish
                    },
                    modifier = Modifier.weight(1f)
                )
                LevelBadge("Target", fmtSigPrice(a.target2Price ?: a.target1Price), colors.bullish, Modifier.weight(1f))
            }

            // Concise Checklist (top 2 bullets)
            a.checklist.take(2).forEach { line ->
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val isWarn = line.contains("VETO", ignoreCase = true) || line.contains("Weekend", ignoreCase = true)
                    Icon(
                        imageVector = if (isWarn) Icons.Rounded.Warning else Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = if (isWarn) colors.amber else colors.bullish,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(13.dp)
                    )
                    Text(
                        text = line,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Armed / Triggered / SL-to-cost IST timing line
            val timingLine = remember(
                item.armedAtMillis,
                stopState?.triggeredAtMillis,
                stopState?.breakEvenAtMillis
            ) {
                SignalStopManager.formatTimingLine(
                    armedAtMillis = item.armedAtMillis,
                    triggeredAtMillis = stopState?.triggeredAtMillis,
                    breakEvenAtMillis = stopState?.breakEvenAtMillis
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = timingLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(color = colors.border)

            // Action Buttons: Chart + Futures + ATM Option (if available)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenChart,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Rounded.CandlestickChart, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("AMD Chart", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                if (a.direction != null && !a.retestDeltaVetoed && a.stopLossPrice != null) {
                    val dirCol = if (a.direction == SignalDirection.LONG) colors.bullish else colors.bearish
                    Button(
                        onClick = onTradeFutures,
                        colors = ButtonDefaults.buttonColors(containerColor = dirCol),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (a.instrumentType == InstrumentType.FUTURES) "Trade Fut" else "Trade",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                    a.optionSuggestion?.let { opt ->
                        OutlinedButton(
                            onClick = { onTradeOption(opt.atmStrike, opt.optionType) },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "${opt.atmStrike}${opt.optionType}",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LevelBadge(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(7.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
