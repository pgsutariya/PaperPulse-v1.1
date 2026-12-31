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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Refresh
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
import com.example.domain.options.FootprintOptionPlan
import com.example.domain.options.FootprintOptionStrikeMapper
import com.example.domain.options.FootprintOptionStyle
import com.example.domain.options.OptionChainEligibility
import com.example.domain.orderflow.WhaleOrderflowKind
import com.example.domain.orderflow.WhalePivotDeltaFlipEngine
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.TradeSide
import com.example.domain.pattern.WhaleOrderflowDetectorShared
import com.example.domain.score.ChainConfluenceEvaluator
import com.example.domain.signal.SignalStopManager
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SignalLivePriceHeader
import com.example.ui.components.SignalProgressMath
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import com.example.ui.components.SignalThesisPanel
import com.example.ui.components.StopEntryTargetProgressSection
import com.example.ui.components.formatSignalCurrencyPrice
import com.example.ui.components.resolveLiveInstrument
import com.example.ui.screens.setups.ChainConfluenceBanner
import com.example.ui.theme.LocalTradingColors
import java.util.Locale

enum class WhaleFootprintFilter(val label: String) {
    ALL("All"),
    WHALE_PIVOT("Whale Pivot"),
    DELTA_FLIP("Delta Flip"),
    CVD_FLIP("CVD Flip"),
    TRIPLE_PILLAR("3-Pillar A+"),
    LONG("Long"),
    SHORT("Short")
}

@Immutable
data class WhaleFootprintSignalsTabState(
    val setups: List<PatternSignal> = emptyList(),
    val filter: WhaleFootprintFilter = WhaleFootprintFilter.ALL,
    val isScanning: Boolean = false,
    val feedSkippedReason: String? = null,
    val lastScannedLabel: String = "",
    val tracker: PatternSetupsTrackerUiState = PatternSetupsTrackerUiState()
) {
    val whalePivotCount: Int
        get() = setups.count { it.patternType == PatternType.WHALE_PIVOT }

    val deltaFlipCount: Int
        get() = setups.count {
            it.patternType == PatternType.DELTA_FLIP ||
                WhaleOrderflowDetectorShared.parseMetadata(it).isDeltaFlip
        }

    val cvdFlipCount: Int
        get() = setups.count {
            WhaleOrderflowDetectorShared.parseMetadata(it).isCvdFlip
        }

    val triplePillarCount: Int
        get() = setups.count {
            val m = WhaleOrderflowDetectorShared.parseMetadata(it)
            m.hasAbsorption && m.hasWhaleAggression && m.isDeltaFlip
        }
}

/**
 * Dedicated **Signals -> Whale / Delta** tab powered by **Volume Footprint Whale Pivot Model**
 * (Absorption + Whale Aggression Cluster + Delta Flip) and standalone **Delta Flip** signals.
 *
 * Shares the full 5-subtab live trade lifecycle (`Signals | Open | Tiers | Journal | Performance`)
 * so every armed setup transitions automatically through Waiting -> Triggered -> Cost-to-Cost SL ->
 * Trailing SL -> Journal.
 */
@Composable
fun WhaleFootprintSignalsTab(
    state: WhaleFootprintSignalsTabState,
    quotesBySymbol: Map<String, Instrument>,
    onSelectSubTab: (PatternSetupsSubTab) -> Unit,
    onSelectFilter: (WhaleFootprintFilter) -> Unit,
    onScanNow: () -> Unit,
    onPrepareOrder: (PatternSignal, Int) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(bottom = 24.dp),
    headerContent: LazyListScope.() -> Unit = {}
) {
    val tradingColors = LocalTradingColors.current
    val filterScroll = rememberScrollState()

    val displayedSetups = remember(state.setups, state.filter) {
        state.setups.filter { setup ->
            val meta = WhaleOrderflowDetectorShared.parseMetadata(setup)
            when (state.filter) {
                WhaleFootprintFilter.ALL -> true
                WhaleFootprintFilter.WHALE_PIVOT -> setup.patternType == PatternType.WHALE_PIVOT
                WhaleFootprintFilter.DELTA_FLIP -> setup.patternType == PatternType.DELTA_FLIP || meta.isDeltaFlip
                WhaleFootprintFilter.CVD_FLIP -> meta.isCvdFlip
                WhaleFootprintFilter.TRIPLE_PILLAR -> meta.hasAbsorption && meta.hasWhaleAggression && meta.isDeltaFlip
                WhaleFootprintFilter.LONG -> setup.side == TradeSide.LONG
                WhaleFootprintFilter.SHORT -> setup.side == TradeSide.SHORT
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
            SignalSubTabItem(
                key = subTab.name,
                label = subTab.label,
                count = count,
                testTag = "whale_fp_subtab_${subTab.name.lowercase(Locale.US)}"
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SignalSubTabBar(
            items = subTabItems,
            selectedIndex = activeSubTab.ordinal,
            onSelect = { idx ->
                val target = PatternSetupsSubTab.entries[idx]
                activeSubTab = target
                onSelectSubTab(target)
            },
            modifier = Modifier.testTag("whale_fp_subtabs")
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("whale_footprint_setups_list"),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            headerContent()

        item(key = "whale_fp_header_banner") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("whale_fp_header_banner")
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
                            imageVector = Icons.Rounded.GridOn,
                            contentDescription = null,
                            tint = tradingColors.bullish,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "Volume Footprint · Whale Pivot & Delta Flip",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = state.feedSkippedReason ?: buildString {
                                    append("Absorption • Whale Cluster • Delta Flip → Psych Target")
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
                            .testTag("whale_fp_scan_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Scan Whale Pivot & Delta Flip Setups",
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
                item(key = "whale_fp_filters_row") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(filterScroll),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WhaleFootprintFilter.entries.forEach { f ->
                            val chipLabel = when (f) {
                                WhaleFootprintFilter.ALL -> "All (${state.setups.size})"
                                WhaleFootprintFilter.WHALE_PIVOT -> "Whale Pivot (${state.whalePivotCount})"
                                WhaleFootprintFilter.DELTA_FLIP -> "Delta Flip (${state.deltaFlipCount})"
                                WhaleFootprintFilter.CVD_FLIP -> "CVD Flip (${state.cvdFlipCount})"
                                WhaleFootprintFilter.TRIPLE_PILLAR -> "3-Pillar A+ (${state.triplePillarCount})"
                                else -> f.label
                            }
                            FilterChip(
                                selected = state.filter == f,
                                onClick = { onSelectFilter(f) },
                                leadingIcon = if (f == WhaleFootprintFilter.TRIPLE_PILLAR) {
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
                                        WhaleFootprintFilter.TRIPLE_PILLAR -> tradingColors.amberContainer
                                        WhaleFootprintFilter.LONG -> tradingColors.bullishContainer
                                        WhaleFootprintFilter.SHORT -> tradingColors.bearishContainer
                                        else -> MaterialTheme.colorScheme.primaryContainer
                                    },
                                    selectedLabelColor = when (f) {
                                        WhaleFootprintFilter.TRIPLE_PILLAR -> tradingColors.amber
                                        WhaleFootprintFilter.LONG -> tradingColors.bullish
                                        WhaleFootprintFilter.SHORT -> tradingColors.bearish
                                        else -> MaterialTheme.colorScheme.primary
                                    }
                                ),
                                modifier = Modifier.testTag("whale_fp_filter_${f.name.lowercase(Locale.US)}")
                            )
                        }
                    }
                }

                if (displayedSetups.isEmpty()) {
                    item(key = "whale_fp_empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            EmptyStatePanel(
                                icon = Icons.Rounded.AutoGraph,
                                title = "No Whale Pivot or Delta Flip Signals Yet",
                                subtitle = "Volume Footprint setups trigger on closed candles when Absorption, Whale Aggression clusters, and Delta Flips confirm across NSE, BSE, MCX, Crypto, and Forex."
                            )
                            Button(
                                onClick = onScanNow,
                                enabled = !state.isScanning,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("whale_fp_empty_scan_button")
                            ) {
                                Text(if (state.isScanning) "Scanning..." else "Scan Footprint Orderflow")
                            }
                        }
                    }
                } else {
                    items(items = displayedSetups, key = { "wfp_${it.id}" }) { setup ->
                        val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(setup.symbol)
                            ?: setup.symbol.uppercase(Locale.US)
                        WhaleFootprintSetupCard(
                            setup = setup,
                            liveInstrument = resolveLiveInstrument(setup.symbol, quotesBySymbol, underlying),
                            chainScore = state.tracker.chainScoresByUnderlying[underlying.uppercase(Locale.US)],
                            onPrepareOrder = onPrepareOrder,
                            onOpenChart = { onOpenChart(setup.symbol, setup.timeframe.name) }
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
                keyPrefix = "whalefp",
                emptyOpenTitle = "No Open Whale Pivot / Delta Flip Setups",
                emptyOpenSubtitle = "Armed and triggered Whale Pivot & Delta Flip trades move automatically through Waiting -> Active -> Cost-to-Cost BE SL -> Trailing SL here."
            )

            PatternSetupsSubTab.TIERS -> patternTiersItems(
                rows = state.tracker.tierRows,
                keyPrefix = "whalefp",
                emptySubtitle = "Scalp, Intraday, Trade, and Swing tier statistics populate as Whale Pivot & Delta Flip setups trigger."
            )

            PatternSetupsSubTab.JOURNAL -> patternTrackedSetupItems(
                setups = state.tracker.journal,
                quotesBySymbol = quotesBySymbol,
                chainScoresByUnderlying = state.tracker.chainScoresByUnderlying,
                isJournal = true,
                onOpenChart = onOpenChart,
                keyPrefix = "whalefp",
                emptyJournalTitle = "No Closed Whale Pivot / Delta Flip Trades Yet",
                emptyJournalSubtitle = "Completed Whale Pivot & Delta Flip trades archive here with realized R, Best/Worst R, and IST timestamps."
            )

            PatternSetupsSubTab.PERFORMANCE -> patternPerformanceItems(
                summary = state.tracker.summary,
                performance = state.tracker.performance,
                tierRows = state.tracker.tierRows,
                keyPrefix = "whalefp",
                title = "Whale Pivot & Delta Flip Performance",
                emptySubtitle = "Win rate, net R, profit factor, and expectancy populate as Whale Pivot & Delta Flip setups resolve."
            )
        }
    }
    }
}

@Composable
private fun WhaleFootprintSetupCard(
    setup: PatternSignal,
    liveInstrument: Instrument?,
    chainScore: OptionScoreService.StoredScore?,
    onPrepareOrder: (PatternSignal, Int) -> Unit,
    onOpenChart: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val isLong = setup.side == TradeSide.LONG
    val sideColor = if (isLong) tradingColors.bullish else tradingColors.bearish
    val meta = remember(setup.id, setup.reasons) {
        WhaleOrderflowDetectorShared.parseMetadata(setup)
    }
    val displayReasons = remember(setup.id, setup.reasons) {
        WhaleOrderflowDetectorShared.displayReasons(setup)
    }

    val liveLtp = liveInstrument?.ltp?.toDouble()
    val referencePrice = liveLtp ?: setup.entryPrice
    val stopState = remember(setup.id, setup.entryPrice, setup.stopLoss, setup.target1, isLong, liveLtp, setup.signalTimestampMillis) {
        val nowEvalMs = System.currentTimeMillis()
        SignalStopManager.evaluateMonotonic(
            key = "whalefp:${setup.id}",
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
                instrumentType = liveInstrument?.type ?: com.example.domain.model.InstrumentType.STOCK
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
    val subtitle = buildString {
        append(liveInstrument?.displayName?.takeIf { it.isNotBlank() } ?: setup.segment.label)
        append(" · ")
        append("${meta.kind.shortBadge} ${setup.timeframe.label}")
    }
    val headline = displayReasons.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: "${meta.kind.label} ${if (isLong) "LONG" else "SHORT"}"
    val isTriplePillar = meta.hasAbsorption && meta.hasWhaleAggression && meta.isDeltaFlip
    val extraBadge = buildString {
        if (isTriplePillar) append("3-PILLAR A+ · ")
        append(stopState.statusBadge())
    }
    val chainConfluence = remember(setup.id, isLong, chainScore) {
        ChainConfluenceEvaluator.evaluate(chainScore?.chainRead(), if (isLong) 1 else -1)
    }

    val isHighlighted = isTriplePillar || meta.kind == WhaleOrderflowKind.WHALE_PIVOT
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (isHighlighted) 1.5.dp else 1.dp,
            color = if (isHighlighted) sideColor.copy(alpha = 0.65f) else tradingColors.border
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("whale_fp_card_${setup.id}")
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

            // 3-Pillar Orderflow Matrix: Absorption | Whale Cluster | Delta Flip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OrderflowPillarPill(
                    label = "ABSORPTION",
                    active = meta.hasAbsorption,
                    activeColor = tradingColors.amber
                )
                OrderflowPillarPill(
                    label = if (isLong) "WHALE BUY" else "WHALE SELL",
                    active = meta.hasWhaleAggression,
                    activeColor = sideColor
                )
                OrderflowPillarPill(
                    label = "DELTA FLIP",
                    active = meta.isDeltaFlip,
                    activeColor = tradingColors.violet
                )
                if (meta.isCvdFlip) {
                    OrderflowPillarPill(
                        label = "CVD FLIP",
                        active = true,
                        activeColor = MaterialTheme.colorScheme.primary
                    )
                }
                meta.killZoneLabel?.let { kz ->
                    OrderflowPillarPill(
                        label = kz.uppercase(Locale.US),
                        active = true,
                        activeColor = tradingColors.amber
                    )
                }
                if (meta.isEstimated) {
                    OrderflowPillarPill(
                        label = "EST VOL",
                        active = true,
                        activeColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Orderflow Telemetry Strip (Whale Zone / Delta Flip / Psychological Target)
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
                            text = "WHALE ZONE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = meta.whaleClusterPrice?.let {
                                "${formatSignalCurrencyPrice(it, setup.segment)} (${String.format(Locale.US, "%.1fx", meta.whaleImbalanceRatio)})"
                            } ?: "Flip Bar POC",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = sideColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "DELTA FLIP",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${WhalePivotDeltaFlipEngine.formatSigned(meta.prevDelta)} → ${WhalePivotDeltaFlipEngine.formatSigned(meta.barDelta)}",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = if (meta.barDelta >= 0.0) tradingColors.bullish else tradingColors.bearish,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Column(
                        modifier = Modifier.weight(0.9f),
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(
                            text = "PSYCH TARGET",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formatSignalCurrencyPrice(meta.psychologicalTarget, setup.segment),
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

            // Interactive Footprint -> Option Strike & 1R Risk Mapper (Nifty / BankNifty / Sensex / MCX)
            var optionStyle by remember(setup.id) { mutableStateOf(FootprintOptionStyle.SNIPER) }
            val optionPlan = remember(setup.id, referencePrice, stopState.effectiveStop, isLong, optionStyle, meta.killZoneLabel) {
                FootprintOptionStrikeMapper.mapSignalToOption(
                    symbol = setup.symbol,
                    segment = setup.segment,
                    spotOrFuturesPrice = setup.entryPrice,
                    futuresStopLoss = stopState.effectiveStop,
                    isLong = isLong,
                    style = optionStyle,
                    hasConfirmed15mSweep = meta.killZoneLabel != null
                )
            }
            if (optionPlan != null) {
                FootprintOptionStrikePanel(
                    plan = optionPlan,
                    selectedStyle = optionStyle,
                    onSelectStyle = { optionStyle = it },
                    sideColor = sideColor,
                    testTagPrefix = "whale_fp_opt_${setup.id}"
                )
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
                stopLabel = stopState.stopLabel("Whale SL"),
                entryLabel = "Entry",
                targetLabel = "Target 1",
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
                        .testTag("whale_fp_chart_${setup.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = "Open Footprint Chart",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                    Text("Footprint", maxLines = 1)
                }
                Button(
                    onClick = { onPrepareOrder(setup, 1) },
                    colors = ButtonDefaults.buttonColors(containerColor = sideColor),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("whale_fp_trade_t1_${setup.id}")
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
                        .weight(0.85f)
                        .height(48.dp)
                        .testTag("whale_fp_trade_t2_${setup.id}")
                ) {
                    Text("T2", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun OrderflowPillarPill(
    label: String,
    active: Boolean,
    activeColor: Color
) {
    val bg = if (active) activeColor.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    val fg = if (active) activeColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val border = if (active) activeColor.copy(alpha = 0.45f) else Color.Transparent

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
        border = if (active) BorderStroke(1.dp, border) else null
    ) {
        Text(
            text = if (active) "✓ $label" else label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun FootprintOptionStrikePanel(
    plan: FootprintOptionPlan,
    selectedStyle: FootprintOptionStyle,
    onSelectStyle: (FootprintOptionStyle) -> Unit,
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
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${plan.executionMode.headerTitle} · ${plan.regime.label}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = sideColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val titleLine = if (plan.contractSummary.startsWith(plan.underlying)) {
                        "${plan.contractSummary} (${plan.targetDeltaRangeLabel})"
                    } else {
                        "${plan.underlying} ${plan.contractSummary} (${plan.targetDeltaRangeLabel})"
                    }
                    Text(
                        text = titleLine,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (plan.hasOptionOverlay) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FootprintOptionStyle.entries.forEach { st ->
                            FilterChip(
                                selected = selectedStyle == st,
                                onClick = { onSelectStyle(st) },
                                label = {
                                    Text(
                                        text = st.shortLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                },
                                modifier = Modifier.testTag("${testTagPrefix}_${st.name.lowercase(Locale.US)}")
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${plan.stopMetricLabel}: ${FootprintOptionPlan.formatMetric(plan.futuresStopPoints, plan.unitLabel)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${plan.riskMetricLabel}: ~${FootprintOptionPlan.formatMetric(plan.expectedOptionLossPoints, plan.unitLabel)} " +
                        "(+${FootprintOptionPlan.formatMetric(plan.spreadThetaBufferPoints, plan.unitLabel)} spread)",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.amber
                )
            }

            plan.alternateInstrumentNote?.let { alt ->
                Text(
                    text = alt,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            plan.liquidityWarning?.let { warn ->
                Text(
                    text = "⚠ $warn",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (plan.liquidityWindowOk) colors.amber else colors.bearish,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = plan.executionRule,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
