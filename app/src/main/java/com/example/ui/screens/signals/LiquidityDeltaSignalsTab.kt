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
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.score.OptionScoreService
import com.example.domain.chart.LiquidityProfilerMarket
import com.example.domain.model.Instrument
import com.example.domain.options.OptionChainEligibility
import com.example.domain.pattern.LiquidityDeltaPatternDetector
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.TradeSide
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
import com.example.ui.components.formatValidTillInstant
import com.example.ui.components.resolveLiveInstrument
import com.example.ui.screens.setups.ChainConfluenceBanner
import com.example.ui.theme.LocalTradingColors
import java.util.Locale

@Immutable
data class LiquidityDeltaSignalsTabState(
    val setups: List<PatternSignal> = emptyList(),
    val marketFilter: LiquidityProfilerMarket = LiquidityProfilerMarket.AUTO,
    val htfConfluenceOnly: Boolean = false,
    val isScanning: Boolean = false,
    val feedSkippedReason: String? = null,
    val lastScannedLabel: String = "",
    val tracker: PatternSetupsTrackerUiState = PatternSetupsTrackerUiState()
) {
    val htfConfluentCount: Int
        get() = setups.count { LiquidityDeltaPatternDetector.parseMetadata(it).isHtfConfluent }
}

/**
 * Dedicated **Signals -> Liq Delta HTF** tab powered by **Pradip-Universal Auto-Adaptive Liquidity
 * Delta + HTF Overlay [India/MCX/Crypto/Forex] v6**.
 *
 * Mirrors the exact 5-subtab architecture and live trade lifecycle of **Signals -> Setups**:
 * `Signals` | `Open` | `Tiers` | `Journal` | `Performance`, with live LTP headers, monotonic
 * cost-to-cost / trailing stop-loss protection, IST Armed/Triggered/SL-to-cost timestamps,
 * HTF confluence tagging, and advisory pre-filled Order Ticket navigation.
 */
@Composable
fun LiquidityDeltaSignalsTab(
    state: LiquidityDeltaSignalsTabState,
    quotesBySymbol: Map<String, Instrument>,
    onSelectSubTab: (PatternSetupsSubTab) -> Unit,
    onSelectMarketFilter: (LiquidityProfilerMarket) -> Unit,
    onToggleHtfOnly: () -> Unit,
    onScanNow: () -> Unit,
    onPrepareOrder: (PatternSignal, Int) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(bottom = 24.dp),
    headerContent: LazyListScope.() -> Unit = {}
) {
    val tradingColors = LocalTradingColors.current
    val marketFilterScroll = rememberScrollState()

    val displayedSetups = remember(state.setups, state.marketFilter, state.htfConfluenceOnly) {
        state.setups.filter { setup ->
            val meta = LiquidityDeltaPatternDetector.parseMetadata(setup)
            val marketOk = state.marketFilter == LiquidityProfilerMarket.AUTO ||
                meta.marketClass == state.marketFilter
            val htfOk = !state.htfConfluenceOnly || meta.isHtfConfluent
            marketOk && htfOk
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
                testTag = "liq_delta_subtab_${subTab.name.lowercase(Locale.US)}"
            )
        }
    }

    androidx.compose.foundation.layout.Column(modifier = modifier.fillMaxSize()) {
        SignalSubTabBar(
            items = subTabItems,
            selectedIndex = activeSubTab.ordinal,
            onSelect = { idx ->
                val target = PatternSetupsSubTab.entries[idx]
                activeSubTab = target
                onSelectSubTab(target)
            },
            modifier = Modifier.testTag("liq_delta_subtabs")
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("liq_delta_setups_list"),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            headerContent()

        // Top Universal Liquidity Delta + HTF header banner + Scan button
        item(key = "liq_delta_advisory_banner") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("liq_delta_advisory_banner")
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
                            imageVector = Icons.Rounded.Layers,
                            contentDescription = null,
                            tint = tradingColors.violet,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "Universal Liquidity Delta + HTF",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = state.feedSkippedReason ?: buildString {
                                    append("India Index • Stocks • MCX • Crypto • Forex")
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
                            .testTag("liq_delta_scan_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Scan Liquidity Delta HTF Setups",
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
                // Filter bar: A+ HTF Only toggle + 5 Universal Market Class filters
                item(key = "liq_delta_market_filters") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(marketFilterScroll),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = state.htfConfluenceOnly,
                            onClick = onToggleHtfOnly,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Verified,
                                    contentDescription = "A+ HTF Confluence Only",
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = "A+ HTF (${state.htfConfluentCount})",
                                    maxLines = 1
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tradingColors.amberContainer,
                                selectedLabelColor = tradingColors.amber,
                                selectedLeadingIconColor = tradingColors.amber
                            ),
                            modifier = Modifier.testTag("liq_delta_filter_htf_only")
                        )
                        LiquidityProfilerMarket.entries.forEach { market ->
                            val label = if (market == LiquidityProfilerMarket.AUTO) {
                                "All (${state.setups.size})"
                            } else {
                                market.shortLabel
                            }
                            FilterChip(
                                selected = state.marketFilter == market,
                                onClick = { onSelectMarketFilter(market) },
                                label = { Text(label, maxLines = 1) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = tradingColors.violetContainer,
                                    selectedLabelColor = tradingColors.violet
                                ),
                                modifier = Modifier.testTag("liq_delta_market_${market.name.lowercase(Locale.US)}")
                            )
                        }
                    }
                }

                if (displayedSetups.isEmpty()) {
                    item(key = "liq_delta_empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            EmptyStatePanel(
                                icon = Icons.Rounded.AutoGraph,
                                title = if (state.htfConfluenceOnly) {
                                    "No A+ HTF Sweep Signals Yet"
                                } else {
                                    "No Liquidity Delta + HTF Signals Yet"
                                },
                                subtitle = "BSL/SSL sweep reversals (REJ, EXH, ABS) with HTF liquidity confluence appear automatically as closed bars form across India Index, Stocks, MCX, Crypto, and Forex."
                            )
                            Button(
                                onClick = onScanNow,
                                enabled = !state.isScanning,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("liq_delta_empty_scan_button")
                            ) {
                                Text(if (state.isScanning) "Scanning..." else "Scan All Markets")
                            }
                        }
                    }
                } else {
                    items(items = displayedSetups, key = { "ld_${it.id}" }) { setup ->
                        val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(setup.symbol)
                            ?: setup.symbol.uppercase(Locale.US)
                        LiquidityDeltaSetupCard(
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
                keyPrefix = "liqdelta",
                emptyOpenTitle = "No Open Liquidity Delta Setups",
                emptyOpenSubtitle = "Armed and triggered Liquidity Delta + HTF setups automatically move through Waiting -> Live -> Cost-to-Cost BE SL -> Trailing SL here."
            )

            PatternSetupsSubTab.TIERS -> patternTiersItems(
                rows = state.tracker.tierRows,
                keyPrefix = "liqdelta",
                emptySubtitle = "Scalp, Intraday, Trade, and Swing tier statistics populate as Liquidity Delta + HTF setups trigger."
            )

            PatternSetupsSubTab.JOURNAL -> patternTrackedSetupItems(
                setups = state.tracker.journal,
                quotesBySymbol = quotesBySymbol,
                chainScoresByUnderlying = state.tracker.chainScoresByUnderlying,
                isJournal = true,
                onOpenChart = onOpenChart,
                keyPrefix = "liqdelta",
                emptyJournalTitle = "No Closed Liquidity Delta Setups Yet",
                emptyJournalSubtitle = "Completed Liquidity Delta + HTF setups archive here with realized R, Best/Worst R, and IST timestamps."
            )

            PatternSetupsSubTab.PERFORMANCE -> patternPerformanceItems(
                summary = state.tracker.summary,
                performance = state.tracker.performance,
                tierRows = state.tracker.tierRows,
                keyPrefix = "liqdelta",
                title = "Liquidity Delta + HTF Performance",
                emptySubtitle = "Win rate, net R, profit factor, expectancy, and sweep-type breakdown populate as Liquidity Delta + HTF setups resolve."
            )
        }
    }
    }
}

@Composable
private fun LiquidityDeltaSetupCard(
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
        LiquidityDeltaPatternDetector.parseMetadata(setup)
    }
    val displayReasons = remember(setup.id, setup.reasons) {
        LiquidityDeltaPatternDetector.displayReasons(setup)
    }

    val liveLtp = liveInstrument?.ltp?.toDouble()
    val referencePrice = liveLtp ?: setup.entryPrice
    val stopState = remember(setup.id, setup.entryPrice, setup.stopLoss, setup.target1, isLong, liveLtp, setup.signalTimestampMillis) {
        val nowEvalMs = System.currentTimeMillis()
        SignalStopManager.evaluateMonotonic(
            key = "liqdelta:${setup.id}",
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
    val ageMins = ((System.currentTimeMillis() - setup.signalTimestampMillis) / 60_000L).coerceAtLeast(0L)
    val ageLabel = when {
        ageMins < 1L -> "Just now"
        ageMins < 60L -> "${ageMins}m ago"
        ageMins < 1440L -> "${ageMins / 60L}h ${ageMins % 60L}m ago"
        else -> "${ageMins / 1440L}d ago"
    }

    val validTillText = remember(setup.id, setup.segment, stopState.effectiveStop, isLong) {
        formatValidTillInstant(
            expiresAtMillis = null,
            segment = setup.segment,
            stopPrice = stopState.effectiveStop,
            isLong = isLong
        )
    }

    val subtitle = buildString {
        append(liveInstrument?.displayName?.takeIf { it.isNotBlank() } ?: meta.marketClass.shortLabel)
        append(" · ")
        append("${meta.tagText} ${setup.timeframe.label}")
    }
    val headline = displayReasons.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: "${meta.tagText} · ${meta.marketClass.label}"
    val extraBadge = buildString {
        if (meta.isHtfConfluent) append("A+ ${meta.htfLabel} HTF · ")
        append(stopState.statusBadge())
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (meta.isHtfConfluent) 1.5.dp else 1.dp,
            color = if (meta.isHtfConfluent) tradingColors.amber.copy(alpha = 0.65f) else tradingColors.border
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("liq_delta_setup_card_${setup.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Live Price Header
            SignalLivePriceHeader(
                symbol = setup.symbol,
                subtitle = subtitle,
                liveLtpText = formatSignalCurrencyPrice(referencePrice, setup.segment),
                dayChangePercent = liveInstrument?.changePercent?.toDouble(),
                isLiveQuote = liveLtp != null,
                direction = if (isLong) 1 else -1
            )

            // 2. Soft Thesis Panel
            SignalThesisPanel(
                headline = headline,
                direction = if (isLong) 1 else -1,
                convictionLabel = "${setup.confidenceScore}% Conf",
                maxReturnPct = progress.maxReturnPct,
                validTillText = validTillText,
                extraBadgeText = extraBadge
            )

            // 3. Universal HTF & Target/Position Sizing Strip
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, tradingColors.border.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${meta.marketClass.shortLabel} · Target ${meta.targetInstrumentText}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Size: ${meta.recommendedSizeText} · Sweep: ${meta.sweepKind.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (meta.isHtfConfluent) {
                            tradingColors.amberContainer
                        } else {
                            tradingColors.violetContainer
                        }
                    ) {
                        Text(
                            text = if (meta.isHtfConfluent) "A+ ${meta.htfLabel} HTF" else "HTF ${meta.htfLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (meta.isHtfConfluent) tradingColors.amber else tradingColors.violet,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // 4. Option-Chain Confluence Banner (when chain data exists)
            val confluence = remember(setup.id, isLong, chainScore) {
                ChainConfluenceEvaluator.evaluate(
                    score = chainScore?.chainRead(),
                    direction = if (isLong) 1 else -1
                )
            }
            ChainConfluenceBanner(
                confluence = confluence,
                colors = tradingColors
            )

            // 5. Center-Zero Stop — Entry — Target Live Progress Bar (monotonic BE / Trailing SL)
            val secondaryNote = buildString {
                append("T2 ${formatSignalCurrencyPrice(setup.target2, setup.segment)}")
                if (setup.target3 != setup.target2) {
                    append(" · T3 ${formatSignalCurrencyPrice(setup.target3, setup.segment)}")
                }
                setup.zone?.let { z ->
                    append(" · ${z.label}")
                }
                if (stopState.hasStopMoved) {
                    append(" · Orig SL ${formatSignalCurrencyPrice(setup.stopLoss, setup.segment)}")
                }
            }
            StopEntryTargetProgressSection(
                metrics = progress,
                stopText = formatSignalCurrencyPrice(stopState.effectiveStop, setup.segment),
                entryText = formatSignalCurrencyPrice(setup.entryPrice, setup.segment),
                targetText = formatSignalCurrencyPrice(setup.target1, setup.segment),
                stopLabel = stopState.stopLabel("ATR SL"),
                entryLabel = "Entry",
                targetLabel = "Target 1",
                secondaryTargetsNote = secondaryNote
            )

            // 6. Armed / Triggered / SL-to-cost IST timing line & age (same as Data Dash & Setups)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("liq_delta_setup_time_${setup.id}"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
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
                Text(
                    text = ageLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            HorizontalDivider(color = tradingColors.border.copy(alpha = 0.6f))

            // 7. Advisory action row: Chart + Pre-fill Order Ticket (T1 / T2 / T3)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onOpenChart,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("liq_delta_open_chart_${setup.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = "Open Chart",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                    Text("Chart", maxLines = 1)
                }
                Button(
                    onClick = { onPrepareOrder(setup, 1) },
                    colors = ButtonDefaults.buttonColors(containerColor = sideColor),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("liq_delta_prefill_t1_${setup.id}")
                ) {
                    Text(
                        text = "Ticket (T1)",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { onPrepareOrder(setup, 2) },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("liq_delta_prefill_t2_${setup.id}")
                ) {
                    Text("T2", maxLines = 1)
                }
                if (setup.target3 != setup.target2) {
                    OutlinedButton(
                        onClick = { onPrepareOrder(setup, 3) },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("liq_delta_prefill_t3_${setup.id}")
                    ) {
                        Text("T3", maxLines = 1)
                    }
                }
            }
        }
    }
}
