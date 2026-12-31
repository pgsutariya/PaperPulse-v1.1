package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.score.OptionScoreService
import com.example.domain.model.Instrument
import com.example.domain.options.OptionChainEligibility
import com.example.domain.pattern.OptionScalpDetectorShared
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.TradeSide
import com.example.domain.scalp.OptionScalpContractPlan
import com.example.domain.scalp.OptionScalpEngine
import com.example.domain.scalp.OptionScalpStrategyKind
import com.example.domain.score.ChainConfluenceEvaluator
import com.example.domain.signal.SignalStopManager
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SignalLivePriceHeader
import com.example.ui.components.SignalProgressMath
import com.example.ui.components.SignalThesisPanel
import com.example.ui.components.StopEntryTargetProgressSection
import com.example.ui.components.formatSignalCurrencyPrice
import com.example.ui.components.resolveLiveInstrument
import com.example.ui.screens.setups.ChainConfluenceBanner
import com.example.ui.theme.LocalTradingColors
import java.util.Locale
import kotlin.math.roundToInt

enum class OptionScalperFilter(val label: String) {
    ALL("All"),
    VWAP_EMA_RSI5("VWAP · 9/21 · RSI(5)"),
    EMA11_PIVOT("11 EMA · Pivot"),
    REACTION_ZONE("Reaction Zones"),
    CALL_BUY("Calls (CE)"),
    PUT_BUY("Puts (PE)")
}

@Immutable
data class OptionScalperSignalsTabState(
    val setups: List<PatternSignal> = emptyList(),
    val filter: OptionScalperFilter = OptionScalperFilter.ALL,
    val isScanning: Boolean = false,
    val feedSkippedReason: String? = null,
    val lastScannedLabel: String = "",
    val tracker: PatternSetupsTrackerUiState = PatternSetupsTrackerUiState()
) {
    val vwapRsiCount: Int
        get() = setups.count { it.patternType == PatternType.VWAP_EMA9_21_RSI5_SCALP }

    val ema11PivotCount: Int
        get() = setups.count { it.patternType == PatternType.EMA11_PIVOT_SCALP }

    val reactionZoneCount: Int
        get() = setups.count { sig ->
            val rz = OptionScalpDetectorShared.parseMetadata(sig).reactionZoneLabel
            rz != null && !rz.equals("11 EMA Pullback", ignoreCase = true) && !rz.equals("9/21 EMA Pocket", ignoreCase = true)
        }
}

/**
 * Dedicated **Signals -> Option Scalper** tab covering both intraday option buying scalping models:
 *
 * 1. **VWAP + 9/21 EMA + RSI(5)** (`1m / 3m / 5m`) pullback momentum curl & engulfing confirmation.
 * 2. **11 EMA + VWAP + Camarilla/Traditional Pivot Reaction ("Current Lagne Wala")** (`3m / 1m / 5m`)
 *    with Room-to-Move Pivot wall veto, MCX Gold evening (>17:30 IST) VWAP bypass, 3-Candle Momentum
 *    time-stop tracking, and December 2026 contract specs (`NIFTY 65 Tue`, `BANKNIFTY 30 Mo`,
 *    `SENSEX 20 Thu Limit Only`, `GOLDM 100g 5m US`).
 */
@Composable
fun OptionScalperSignalsTab(
    state: OptionScalperSignalsTabState,
    quotesBySymbol: Map<String, Instrument>,
    onSelectSubTab: (PatternSetupsSubTab) -> Unit,
    onSelectFilter: (OptionScalperFilter) -> Unit,
    onScanNow: () -> Unit,
    onPrepareOrder: (PatternSignal, Int) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onOpenDualScalp: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(bottom = 24.dp),
    headerContent: LazyListScope.() -> Unit = {}
) {
    val tradingColors = LocalTradingColors.current
    val filterScroll = rememberScrollState()
    var showPlaybook by remember { mutableStateOf(false) }

    val displayedSetups = remember(state.setups, state.filter) {
        state.setups.filter { setup ->
            val meta = OptionScalpDetectorShared.parseMetadata(setup)
            when (state.filter) {
                OptionScalperFilter.ALL -> true
                OptionScalperFilter.VWAP_EMA_RSI5 -> setup.patternType == PatternType.VWAP_EMA9_21_RSI5_SCALP
                OptionScalperFilter.EMA11_PIVOT -> setup.patternType == PatternType.EMA11_PIVOT_SCALP
                OptionScalperFilter.REACTION_ZONE -> {
                    val rz = meta.reactionZoneLabel
                    rz != null && !rz.equals("11 EMA Pullback", ignoreCase = true) && !rz.equals("9/21 EMA Pocket", ignoreCase = true)
                }
                OptionScalperFilter.CALL_BUY -> setup.side == TradeSide.LONG
                OptionScalperFilter.PUT_BUY -> setup.side == TradeSide.SHORT
            }
        }
    }

    var activeSubTab by remember { mutableStateOf(state.tracker.selectedSubTab) }
    LaunchedEffect(state.tracker.selectedSubTab) { activeSubTab = state.tracker.selectedSubTab }
    val subTabItems = remember(state.setups.size, state.tracker.open.size, state.tracker.journal.size) {
        PatternSetupsSubTab.entries.map { subTab ->
            val count = when (subTab) {
                PatternSetupsSubTab.SIGNALS -> state.setups.size
                PatternSetupsSubTab.OPEN -> state.tracker.open.size
                PatternSetupsSubTab.TIERS -> null
                PatternSetupsSubTab.JOURNAL -> state.tracker.journal.size
                PatternSetupsSubTab.PERFORMANCE -> null
            }
            com.example.ui.components.SignalSubTabItem(
                key = subTab.name,
                label = subTab.label,
                count = count,
                testTag = "opt_scalp_subtab_${subTab.name.lowercase(Locale.US)}"
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        com.example.ui.components.SignalSubTabBar(
            items = subTabItems,
            selectedIndex = activeSubTab.ordinal,
            onSelect = { idx ->
                val target = PatternSetupsSubTab.entries[idx]
                activeSubTab = target
                onSelectSubTab(target)
            },
            modifier = Modifier.testTag("opt_scalp_subtabs")
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("opt_scalp_setups_list"),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            headerContent()

        item(key = "opt_scalp_header_banner") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("opt_scalp_header_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = null,
                            tint = tradingColors.amber,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "Option Scalper · VWAP 9/21 & 11 EMA Pivots",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = state.feedSkippedReason ?: buildString {
                                    append("1m/3m/5m Pullbacks • Camarilla Pivots • Dec 2026 Lot Sizing")
                                    if (state.lastScannedLabel.isNotBlank()) {
                                        append(" · ${state.lastScannedLabel}")
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.feedSkippedReason != null) {
                                    tradingColors.amber
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    TextButton(
                        onClick = onScanNow,
                        enabled = !state.isScanning,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("opt_scalp_scan_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Scan Option Scalper Setups",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.size(4.dp))
                        Text(if (state.isScanning) "Scanning" else "Scan")
                    }
                }
            }
        }

        when (activeSubTab) {
            PatternSetupsSubTab.SIGNALS -> {
                item(key = "opt_scalp_playbook_card") {
                    OptionScalpPlaybookCard(
                        expanded = showPlaybook,
                        onToggle = { showPlaybook = !showPlaybook }
                    )
                }

                item(key = "opt_scalp_filters_row") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(filterScroll),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OptionScalperFilter.entries.forEach { f ->
                            val chipLabel = when (f) {
                                OptionScalperFilter.ALL -> "All (${state.setups.size})"
                                OptionScalperFilter.VWAP_EMA_RSI5 -> "VWAP·9/21·RSI5 (${state.vwapRsiCount})"
                                OptionScalperFilter.EMA11_PIVOT -> "11 EMA·Pivot (${state.ema11PivotCount})"
                                OptionScalperFilter.REACTION_ZONE -> "Reaction Zones (${state.reactionZoneCount})"
                                else -> f.label
                            }
                            FilterChip(
                                selected = state.filter == f,
                                onClick = { onSelectFilter(f) },
                                leadingIcon = if (f == OptionScalperFilter.REACTION_ZONE) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.Verified,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                } else null,
                                label = { Text(chipLabel, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = when (f) {
                                        OptionScalperFilter.REACTION_ZONE -> tradingColors.amberContainer
                                        OptionScalperFilter.CALL_BUY -> tradingColors.bullishContainer
                                        OptionScalperFilter.PUT_BUY -> tradingColors.bearishContainer
                                        else -> MaterialTheme.colorScheme.primaryContainer
                                    },
                                    selectedLabelColor = when (f) {
                                        OptionScalperFilter.REACTION_ZONE -> tradingColors.amber
                                        OptionScalperFilter.CALL_BUY -> tradingColors.bullish
                                        OptionScalperFilter.PUT_BUY -> tradingColors.bearish
                                        else -> MaterialTheme.colorScheme.primary
                                    }
                                ),
                                modifier = Modifier.testTag("opt_scalp_filter_${f.name.lowercase(Locale.US)}")
                            )
                        }
                    }
                }

                if (displayedSetups.isEmpty()) {
                    item(key = "opt_scalp_empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            EmptyStatePanel(
                                icon = Icons.Rounded.Speed,
                                title = "No Option Scalper Signals Yet",
                                subtitle = "Scans 1m, 3m & 5m closed candles for VWAP + 9/21 EMA + RSI(5) curls and sloped 11 EMA + Camarilla/Traditional Pivot rejections with Room-to-Move clearance."
                            )
                            Button(
                                onClick = onScanNow,
                                enabled = !state.isScanning,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("opt_scalp_empty_scan_button")
                            ) {
                                Text(if (state.isScanning) "Scanning..." else "Scan 1m / 3m / 5m Scalps")
                            }
                        }
                    }
                } else {
                    items(items = displayedSetups, key = { "optscalp_${it.id}" }) { setup ->
                        val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(setup.symbol)
                            ?: setup.symbol.uppercase(Locale.US)
                        OptionScalpSignalCard(
                            setup = setup,
                            liveInstrument = resolveLiveInstrument(setup.symbol, quotesBySymbol, underlying),
                            chainScore = state.tracker.chainScoresByUnderlying[underlying.uppercase(Locale.US)],
                            onPrepareOrder = onPrepareOrder,
                            onOpenChart = { onOpenChart(setup.symbol, setup.timeframe.name) },
                            onOpenDualScalp = { onOpenDualScalp(underlying) }
                        )
                    }
                }
            }

            PatternSetupsSubTab.OPEN -> patternTrackedSetupItems(
                setups = state.tracker.open,
                quotesBySymbol = quotesBySymbol,
                chainScoresByUnderlying = state.tracker.chainScoresByUnderlying,
                isJournal = false,
                onOpenChart = onOpenChart,
                keyPrefix = "optscalp",
                emptyOpenTitle = "No Open Option Scalper Setups",
                emptyOpenSubtitle = "Armed and triggered VWAP 9/21 & 11 EMA Pivot scalps move automatically through Waiting -> Active -> Cost-to-Cost BE SL -> Trailing SL here."
            )

            PatternSetupsSubTab.TIERS -> patternTiersItems(
                rows = state.tracker.tierRows,
                keyPrefix = "optscalp",
                emptySubtitle = "Scalp and Intraday tier statistics populate as Option Scalper setups trigger."
            )

            PatternSetupsSubTab.JOURNAL -> patternTrackedSetupItems(
                setups = state.tracker.journal,
                quotesBySymbol = quotesBySymbol,
                chainScoresByUnderlying = state.tracker.chainScoresByUnderlying,
                isJournal = true,
                onOpenChart = onOpenChart,
                keyPrefix = "optscalp",
                emptyJournalTitle = "No Closed Option Scalps Yet",
                emptyJournalSubtitle = "Completed VWAP 9/21 & 11 EMA Pivot scalps archive here with realized R, Best/Worst R, and IST timestamps."
            )

            PatternSetupsSubTab.PERFORMANCE -> patternPerformanceItems(
                summary = state.tracker.summary,
                performance = state.tracker.performance,
                tierRows = state.tracker.tierRows,
                keyPrefix = "optscalp",
                title = "Option Scalper Performance",
                emptySubtitle = "Win rate, net R, profit factor, and expectancy populate as Option Scalper trades resolve."
            )
        }
    }
    }
}

@Composable
private fun OptionScalpPlaybookCard(
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .minimumInteractiveComponentSize()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("opt_scalp_playbook_toggle"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = tradingColors.amber,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Dual-Chart Execution Checklist & Dec 2026 Lot Specs",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "NIFTY 65 (Tue) · BANKNIFTY 30 (Mo) · SENSEX 20 (Thu Limit) · GOLDM 5m US · 2-SL Cap",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse Playbook" else "Expand Playbook",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (expanded) {
                HorizontalDivider(color = tradingColors.border.copy(alpha = 0.6f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PlaybookSection(
                        title = "1. Dual-Chart Layout (3m Primary · 1m Fast · 5m MCX Gold)",
                        bullets = listOf(
                            "Spot Chart (Left): Thick 11 EMA (or 9/21 EMA + RSI 5), Session VWAP (std-dev bands OFF), Traditional/Camarilla Pivots (1–2 back).",
                            "Option Premium Chart (Right): 11 EMA + Session VWAP only — keep Pivot lines off the option chart."
                        )
                    )
                    PlaybookSection(
                        title = "2. 4-Step Execution & 3-Candle Momentum Rule",
                        bullets = listOf(
                            "Macro Filter: Calls only when Spot & rising 11 EMA > VWAP; Puts when Spot & falling 11 EMA < VWAP (MCX Gold >5:30 PM IST relies on 5m 11 EMA + Pivots).",
                            "Room to Move: Engine vetoes entries <12 pts (Nifty) or <35 pts (BankNifty/Sensex) below/above an opposing Pivot/PDH/PDL wall.",
                            "Entry & Trail: Enter on rejection close off 11 EMA / VWAP when Option Chart also holds above its 11 EMA & VWAP. Book 50–70% at next Pivot / 1:1.5R; trail rest on 11 EMA close.",
                            "3-Candle Rule: If price fails to break signal high/low within 3 candles (6–9m), exit at cost before Theta decay."
                        )
                    )
                    PlaybookSection(
                        title = "3. Dec 2026 Contract Specs & Daily Circuit Breaker",
                        bullets = listOf(
                            "NIFTY: Lot 65 · Tue Weekly Expiry (roll to next week after 1:30 PM Tue) · ATM/1-ITM · ~8–12 pt SL (₹780/lot).",
                            "BANKNIFTY: Lot 30 · Monthly Expiry · 3m chart (avoid 1m wick hunts) · ~20–30 pt SL.",
                            "SENSEX: Lot 20 · Thu Weekly Expiry · 1-ITM · LIMIT ORDERS ONLY near bid/ask midpoint.",
                            "Risk Guardrail: Max 1%–1.5% risk/trade (₹1,000–₹1,500 on ₹1L) · Stop trading after 2 consecutive SLs or 3% daily drawdown · No BTST holds."
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaybookSection(title: String, bullets: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        bullets.forEach { b ->
            Text(
                text = "• $b",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun OptionScalpSignalCard(
    setup: PatternSignal,
    liveInstrument: Instrument?,
    chainScore: OptionScoreService.StoredScore?,
    onPrepareOrder: (PatternSignal, Int) -> Unit,
    onOpenChart: () -> Unit,
    onOpenDualScalp: () -> Unit = {}
) {
    val tradingColors = LocalTradingColors.current
    val isLong = setup.side == TradeSide.LONG
    val sideColor = if (isLong) tradingColors.bullish else tradingColors.bearish
    val meta = remember(setup.id, setup.reasons) {
        OptionScalpDetectorShared.parseMetadata(setup)
    }
    val displayReasons = remember(setup.id, setup.reasons) {
        OptionScalpDetectorShared.displayReasons(setup)
    }

    val liveLtp = liveInstrument?.ltp?.toDouble()
    val referencePrice = liveLtp ?: setup.entryPrice
    val stopState = remember(setup.id, setup.entryPrice, setup.stopLoss, setup.target1, isLong, liveLtp, setup.signalTimestampMillis) {
        val nowEvalMs = System.currentTimeMillis()
        SignalStopManager.evaluateMonotonic(
            key = "optscalp:${setup.id}",
            entry = setup.entryPrice,
            currentStop = setup.stopLoss,
            initialStop = setup.stopLoss,
            target1 = setup.target1,
            isLong = isLong,
            livePrice = liveLtp,
            nowMillis = nowEvalMs,
            armedAtMillis = setup.signalTimestampMillis,
            canTrigger = com.example.domain.engine.MarketClock.isExchangeOpenForSignals(
                segment = setup.segment,
                nowMillis = nowEvalMs,
                instrumentType = liveInstrument?.type ?: com.example.domain.model.InstrumentType.OPTIONS
            )
        )
    }
    val progress = remember(setup.entryPrice, stopState.effectiveStop, setup.target1, referencePrice, isLong) {
        SignalProgressMath.compute(
            entry = setup.entryPrice,
            stop = stopState.effectiveStop,
            target = setup.target1,
            liveLtp = referencePrice,
            isLong = isLong
        )
    }
    val timingLine = remember(
        setup.signalTimestampMillis,
        stopState.triggeredAtMillis,
        stopState.breakEvenAtMillis
    ) {
        SignalStopManager.formatTimingLine(
            armedAtMillis = setup.signalTimestampMillis,
            triggeredAtMillis = stopState.triggeredAtMillis,
            breakEvenAtMillis = stopState.breakEvenAtMillis
        )
    }
    val validTillText = remember(setup.id, setup.segment, stopState.effectiveStop, isLong) {
        com.example.ui.components.formatValidTillInstant(
            expiresAtMillis = null,
            segment = setup.segment,
            stopPrice = stopState.effectiveStop,
            isLong = isLong
        )
    }
    val contractPlan = remember(setup.id, setup.entryPrice, stopState.effectiveStop, isLong, meta.kind) {
        OptionScalpEngine.buildContractPlan(
            symbol = setup.symbol,
            segment = setup.segment,
            spotPrice = setup.entryPrice,
            spotStopLoss = stopState.effectiveStop,
            isLong = isLong,
            strategyKind = meta.kind
        )
    }
    val chainConfluence = remember(setup.id, isLong, chainScore) {
        ChainConfluenceEvaluator.evaluate(chainScore?.chainRead(), if (isLong) 1 else -1)
    }

    val optionSideWord = if (isLong) "CALL BUY (CE)" else "PUT BUY (PE)"
    val subtitle = buildString {
        append(liveInstrument?.displayName?.takeIf { it.isNotBlank() } ?: setup.segment.label)
        append(" · ")
        append("${meta.kind.shortBadge} ${setup.timeframe.label}")
    }
    val headline = "$optionSideWord · ${displayReasons.firstOrNull() ?: meta.kind.label}"
    val isReactionSnap = meta.reactionZoneLabel != null &&
        !meta.reactionZoneLabel.equals("11 EMA Pullback", ignoreCase = true) &&
        !meta.reactionZoneLabel.equals("9/21 EMA Pocket", ignoreCase = true)
    val extraBadge = buildString {
        if (isReactionSnap) append("⚡ ${meta.reactionZoneLabel} · ")
        append(stopState.statusBadge())
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (isReactionSnap || setup.confidenceScore >= 82) 1.5.dp else 1.dp,
            color = if (isReactionSnap || setup.confidenceScore >= 82) sideColor.copy(alpha = 0.65f) else tradingColors.border
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("opt_scalp_card_${setup.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SignalLivePriceHeader(
                symbol = setup.symbol,
                subtitle = subtitle,
                liveLtpText = formatSignalCurrencyPrice(referencePrice, setup.segment),
                dayChangePercent = liveInstrument?.changePercent?.toDouble(),
                isLiveQuote = liveLtp != null,
                direction = if (isLong) 1 else -1
            )

            SignalThesisPanel(
                headline = headline,
                direction = if (isLong) 1 else -1,
                convictionLabel = "${setup.confidenceScore}% Conf",
                maxReturnPct = progress.maxReturnPct,
                validTillText = validTillText,
                extraBadgeText = extraBadge
            )

            // Strategy & Confluence Pills Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ScalpBadgePill(
                    text = meta.kind.shortBadge,
                    color = MaterialTheme.colorScheme.primary
                )
                ScalpBadgePill(
                    text = setup.timeframe.label.uppercase(Locale.US),
                    color = sideColor
                )
                meta.reactionZoneLabel?.let { rz ->
                    ScalpBadgePill(
                        text = if (isReactionSnap) "⚡ $rz" else rz,
                        color = if (isReactionSnap) tradingColors.amber else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (meta.mcxEveningVwapBypassed) {
                    ScalpBadgePill(
                        text = "MCX US 5m MODE",
                        color = tradingColors.violet
                    )
                }
                if (contractPlan?.limitOrderOnly == true) {
                    ScalpBadgePill(
                        text = "LIMIT ONLY",
                        color = tradingColors.amber
                    )
                }
                when {
                    meta.threeCandleTimeStopTriggered -> ScalpBadgePill(
                        text = "⏱ 3-BAR TIME-STOP",
                        color = tradingColors.bearish
                    )
                    meta.threeCandleBreakoutConfirmed -> ScalpBadgePill(
                        text = "✓ 3-BAR FOLLOW-THROUGH",
                        color = tradingColors.bullish
                    )
                    else -> ScalpBadgePill(
                        text = "3-BAR RULE ARMED",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Indicator Telemetry Strip: VWAP | EMA 9/11/21 | RSI(5) | Next Pivot Wall
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, tradingColors.border.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (meta.mcxEveningVwapBypassed) "VWAP (US)" else "VWAP",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (meta.mcxEveningVwapBypassed) {
                                "Bypassed"
                            } else {
                                formatSignalCurrencyPrice(meta.vwap, setup.segment)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = if (meta.mcxEveningVwapBypassed) tradingColors.violet else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1.1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val isVwapModel = meta.kind == OptionScalpStrategyKind.VWAP_EMA9_21_RSI5
                        Text(
                            text = if (isVwapModel) "EMA 9 / 21" else "11 EMA",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (isVwapModel) {
                                "${formatCompactLevel(meta.ema9)} / ${formatCompactLevel(meta.ema21)}"
                            } else {
                                formatSignalCurrencyPrice(meta.ema11, setup.segment)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = sideColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Column(
                        modifier = Modifier.weight(0.95f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "RSI(5)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val rsiText = "${meta.prevRsi5.roundToInt()}→${meta.rsi5.roundToInt()}"
                        Text(
                            text = rsiText,
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = if (meta.rsi5 >= meta.prevRsi5) tradingColors.bullish else tradingColors.bearish,
                            maxLines = 1
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1.05f),
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(
                            text = "PIVOT ROOM",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val wallText = if (meta.nextPivotWallLabel != null && meta.roomToPivotPoints != null) {
                            "${meta.nextPivotWallLabel} (${meta.roomToPivotPoints.roundToInt()}p)"
                        } else {
                            "Clear"
                        }
                        Text(
                            text = wallText,
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.amber,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Contract Execution & 1R Sizing Card (Dec 2026 Lot Specs)
            if (contractPlan != null) {
                OptionScalpContractPanel(
                    plan = contractPlan,
                    sideColor = sideColor,
                    testTagPrefix = "opt_scalp_plan_${setup.id}"
                )
            }

            meta.exhaustionWarning?.let { warn ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = tradingColors.amberContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, tradingColors.amber.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "⚠ Exhaustion Watch: $warn",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = tradingColors.amber,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            ChainConfluenceBanner(
                confluence = chainConfluence,
                colors = tradingColors
            )

            val secondaryNote = buildString {
                append("T2 ${formatSignalCurrencyPrice(setup.target2, setup.segment)}")
                if (setup.target3 != setup.target2) {
                    append(" · T3 ${formatSignalCurrencyPrice(setup.target3, setup.segment)}")
                }
                append(" · Vol ${String.format(Locale.US, "%.1fx", meta.relativeVolume)}")
                if (stopState.hasStopMoved) {
                    append(" · Orig SL ${formatSignalCurrencyPrice(setup.stopLoss, setup.segment)}")
                }
            }
            StopEntryTargetProgressSection(
                metrics = progress,
                stopText = formatSignalCurrencyPrice(stopState.effectiveStop, setup.segment),
                entryText = formatSignalCurrencyPrice(setup.entryPrice, setup.segment),
                targetText = formatSignalCurrencyPrice(setup.target1, setup.segment),
                stopLabel = stopState.stopLabel("Scalp SL"),
                entryLabel = "Spot Entry",
                targetLabel = "Spot T1",
                secondaryTargetsNote = secondaryNote
            )

            if (timingLine.isNotBlank()) {
                Text(
                    text = timingLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(color = tradingColors.border.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onOpenChart,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("opt_scalp_chart_${setup.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = "Open Scalp Chart",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(setup.timeframe.label, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onOpenDualScalp,
                    modifier = Modifier
                        .weight(0.9f)
                        .height(48.dp)
                        .testTag("opt_scalp_dual_${setup.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Splitscreen,
                        contentDescription = "Open Dual Spot and Option Scalp",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                    Text("Dual", maxLines = 1)
                }
                Button(
                    onClick = { onPrepareOrder(setup, 1) },
                    colors = ButtonDefaults.buttonColors(containerColor = sideColor),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("opt_scalp_trade_t1_${setup.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = "Trade Target 1",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                    Text("Trade T1", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onPrepareOrder(setup, 2) },
                    modifier = Modifier
                        .weight(0.8f)
                        .height(48.dp)
                        .testTag("opt_scalp_trade_t2_${setup.id}")
                ) {
                    Text("T2", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun OptionScalpContractPanel(
    plan: OptionScalpContractPlan,
    sideColor: Color,
    testTagPrefix: String
) {
    val colors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = sideColor.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, sideColor.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTagPrefix)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${plan.underlying} · ${plan.expiryRule}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = sideColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val strikeLine = buildString {
                        append(plan.contractLabel)
                        plan.secondaryContractLabel?.let { append("  |  Alt: $it") }
                    }
                    Text(
                        text = strikeLine,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = sideColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = "${plan.strikeDistanceLabel} · ~${String.format(Locale.US, "%.2f", plan.estimatedDelta)}Δ",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = sideColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Opt SL ~${formatPoints(plan.optionStopPoints, plan.unitLabel)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.bearish
                )
                Text(
                    text = "Opt T1 +${formatPoints(plan.optionTarget1Points, plan.unitLabel)} / T2 +${formatPoints(plan.optionTarget2Points, plan.unitLabel)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.bullish
                )
                plan.estimatedRiskPerLotInr?.let { inr ->
                    Text(
                        text = "~₹${inr.roundToInt()}/lot",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = colors.amber
                    )
                }
            }

            plan.expiryRolloverWarning?.let { warn ->
                Text(
                    text = "⚠ $warn",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.amber,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = "Dual-Chart: ${plan.dualChartCheck}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = plan.trailAndTimeStopRule,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ScalpBadgePill(
    text: String,
    color: Color
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.42f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = color,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

private fun formatCompactLevel(value: Double): String = when {
    value >= 1000.0 -> String.format(Locale.US, "%.0f", value)
    value >= 10.0 -> String.format(Locale.US, "%.1f", value)
    else -> String.format(Locale.US, "%.4f", value)
}

private fun formatPoints(value: Double, unitLabel: String): String = when {
    value >= 10.0 -> "${value.roundToInt()} $unitLabel"
    value >= 1.0 -> "${String.format(Locale.US, "%.1f", value)} $unitLabel"
    else -> "${String.format(Locale.US, "%.3f", value)} $unitLabel"
}
