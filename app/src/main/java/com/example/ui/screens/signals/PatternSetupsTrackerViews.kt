package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.score.OptionScoreService
import com.example.domain.model.Instrument
import com.example.domain.options.OptionChainEligibility
import com.example.domain.scan.ScanUniverse
import com.example.domain.score.ChainConfluenceEvaluator
import com.example.domain.score.SetupBoard
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.SetupTracker
import com.example.domain.score.TrackedSetup
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SignalLivePriceHeader
import com.example.ui.components.SignalProgressMath
import com.example.ui.components.SignalThesisPanel
import com.example.ui.components.StopEntryTargetProgressSection
import com.example.ui.components.formatSignalCurrencyPrice
import com.example.ui.components.formatTierValidTill
import com.example.ui.components.resolveLiveInstrument
import com.example.ui.screens.setups.ChainConfluenceBanner
import com.example.ui.screens.setups.SetupsViewModel
import com.example.ui.screens.setups.formatIstTimestamp
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs

/**
 * Inner sub-tabs inside Signals -> Setups.
 * Strictly covers non-chain pattern setups (SCALP, INTRADAY, TRADE, SWING) so Data Dash remains
 * exclusively chain-driven.
 */
enum class PatternSetupsSubTab(val label: String) {
    SIGNALS("Signals"),
    OPEN("Open"),
    TIERS("Tiers"),
    JOURNAL("Journal"),
    PERFORMANCE("Performance")
}

@Immutable
data class PatternLabelPerformance(
    val label: String,
    val triggeredCount: Int,
    val wins: Int,
    val losses: Int,
    val netR: Double,
    val hitRatePercent: Int
)

@Immutable
data class PatternSetupsPerformanceSummary(
    val triggeredCount: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val flat: Int = 0,
    val winRatePercent: Double = 0.0,
    val netR: Double = 0.0,
    val expectancyR: Double? = null,
    val profitFactor: Double? = null,
    val avgWinR: Double? = null,
    val avgLossR: Double? = null,
    val bestR: Double? = null,
    val worstR: Double? = null,
    val byPatternLabel: List<PatternLabelPerformance> = emptyList()
)

@Immutable
data class PatternSetupsTrackerUiState(
    val selectedSubTab: PatternSetupsSubTab = PatternSetupsSubTab.SIGNALS,
    val open: List<TrackedSetup> = emptyList(),
    val journal: List<TrackedSetup> = emptyList(),
    val tierRows: List<SetupBoard.TierRow> = emptyList(),
    val summary: SetupBoard.Summary = SetupBoard.Summary(
        openCount = 0,
        liveCount = 0,
        tally = SetupTracker.Tally(0, 0, 0, 0.0),
        expectancyR = null,
        worstOpenDrawdownR = null
    ),
    val performance: PatternSetupsPerformanceSummary = PatternSetupsPerformanceSummary(),
    val chainScoresByUnderlying: Map<String, OptionScoreService.StoredScore> = emptyMap()
)

/**
 * Computes closed pattern setup performance analytics (non-SNIPER tiers only).
 */
internal fun computePatternSetupsPerformance(
    closedPatternSetups: List<TrackedSetup>
): PatternSetupsPerformanceSummary {
    val triggered = closedPatternSetups.filter { it.status.isTriggered }
    if (triggered.isEmpty()) return PatternSetupsPerformanceSummary()

    val winsList = triggered.filter { it.resultR > 0.0 }
    val lossList = triggered.filter { it.resultR < 0.0 }
    val flatCount = triggered.size - winsList.size - lossList.size
    val netR = triggered.sumOf { it.resultR }
    val grossWinR = winsList.sumOf { it.resultR }
    val grossLossR = abs(lossList.sumOf { it.resultR })
    val profitFactor = when {
        grossLossR > 1e-9 -> grossWinR / grossLossR
        grossWinR > 0.0 -> Double.POSITIVE_INFINITY
        else -> null
    }
    val byLabel = triggered
        .groupBy { it.label.ifBlank { it.tier.label } }
        .map { (label, list) ->
            val w = list.count { it.resultR > 0.0 }
            val l = list.count { it.resultR < 0.0 }
            PatternLabelPerformance(
                label = label,
                triggeredCount = list.size,
                wins = w,
                losses = l,
                netR = list.sumOf { it.resultR },
                hitRatePercent = ((w.toDouble() / list.size.toDouble()) * 100.0).toInt()
            )
        }
        .sortedByDescending { it.netR }

    return PatternSetupsPerformanceSummary(
        triggeredCount = triggered.size,
        wins = winsList.size,
        losses = lossList.size,
        flat = flatCount,
        winRatePercent = (winsList.size.toDouble() / triggered.size.toDouble()) * 100.0,
        netR = netR,
        expectancyR = netR / triggered.size.toDouble(),
        profitFactor = profitFactor,
        avgWinR = winsList.takeIf { it.isNotEmpty() }?.let { grossWinR / it.size },
        avgLossR = lossList.takeIf { it.isNotEmpty() }?.let { -(grossLossR / it.size) },
        bestR = triggered.maxOfOrNull { it.resultR },
        worstR = triggered.minOfOrNull { it.resultR },
        byPatternLabel = byLabel
    )
}

internal fun LazyListScope.patternTrackedSetupItems(
    setups: List<TrackedSetup>,
    quotesBySymbol: Map<String, Instrument>,
    chainScoresByUnderlying: Map<String, OptionScoreService.StoredScore> = emptyMap(),
    isJournal: Boolean,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    keyPrefix: String = "pattern",
    emptyOpenTitle: String = "No Open Pattern Setups",
    emptyOpenSubtitle: String = "Armed and triggered pattern setups from KL, CZC, and Order Block scans appear here automatically.",
    emptyJournalTitle: String = "No Closed Setups Yet",
    emptyJournalSubtitle: String = "Completed Scalp, Intraday, Trade, and Swing setups will archive here with realized R and IST timestamps."
) {
    if (setups.isEmpty()) {
        item(key = "${keyPrefix}_${if (isJournal) "journal" else "open"}_empty") {
            EmptyStatePanel(
                icon = if (isJournal) Icons.Rounded.History else Icons.Rounded.AutoGraph,
                title = if (isJournal) emptyJournalTitle else emptyOpenTitle,
                subtitle = if (isJournal) emptyJournalSubtitle else emptyOpenSubtitle,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp)
            )
        }
        return
    }

    items(setups, key = { "${keyPrefix}_${if (isJournal) "journal" else "open"}_${it.id}" }) { setup ->
        val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(setup.symbol)
            ?: setup.symbol.uppercase(Locale.US)
        PatternTrackedSetupCard(
            setup = setup,
            liveInstrument = resolveLiveInstrument(setup.symbol, quotesBySymbol, underlying),
            chainScore = chainScoresByUnderlying[underlying.uppercase(Locale.US)],
            onOpenChart = { onOpenChart(setup.symbol, "M5") }
        )
    }
}

@Composable
private fun PatternTrackedSetupCard(
    setup: TrackedSetup,
    liveInstrument: Instrument?,
    chainScore: OptionScoreService.StoredScore?,
    onOpenChart: () -> Unit
) {
    val colors = LocalTradingColors.current
    val segment = remember(setup.symbol) { ScanUniverse.defaultSegment(setup.symbol) }
    val livePrice = liveInstrument?.ltp?.toDouble()
    val referencePrice = if (setup.status.isOpen) {
        livePrice ?: setup.trigger
    } else {
        setup.exitPrice ?: livePrice ?: setup.trigger
    }
    val effectiveStop = remember(setup.id, setup.status, setup.stop, livePrice) {
        if (setup.status.isOpen) SetupsViewModel.effectiveLiveStop(setup, livePrice) else setup.stop
    }
    val movedToCostLive = setup.status.isOpen && livePrice != null && (
        SetupsViewModel.isLiveBreakEvenReached(setup, livePrice) ||
            (setup.status == SetupStatus.ACTIVE && setup.direction * (effectiveStop - setup.trigger) >= -1e-6)
        )
    val isStopAtCost = setup.isStopAtCostOrBetter || movedToCostLive
    val isTrailingLive = setup.status == SetupStatus.AT_T1 ||
        setup.status == SetupStatus.AT_T2 ||
        (setup.status == SetupStatus.ACTIVE && setup.direction * (effectiveStop - setup.trigger) > 1e-6)
    val stopLabel = when {
        isTrailingLive -> "Trail SL (-0.5R)"
        isStopAtCost -> "SL (Cost)"
        else -> "Stop"
    }
    val progress = remember(setup.trigger, effectiveStop, setup.target1, referencePrice, setup.isLong) {
        SignalProgressMath.compute(
            entry = setup.trigger,
            stop = effectiveStop,
            target = setup.target1,
            liveLtp = referencePrice,
            isLong = setup.isLong
        )
    }
    val validTill = remember(setup.id, setup.status, effectiveStop) {
        if (setup.status.isOpen) {
            formatTierValidTill(
                tier = setup.tier,
                armedAtMillis = setup.armedAtMillis,
                triggeredAtMillis = setup.triggeredAtMillis,
                segment = segment,
                stopPrice = effectiveStop,
                isLong = setup.isLong
            )
        } else {
            patternSetupTimingLine(setup)
        }
    }
    val confluence = remember(setup.id, setup.compositeScore, setup.strength, setup.direction, chainScore) {
        chainScore?.let {
            ChainConfluenceEvaluator.evaluate(it.chainRead(), setup.direction)
        } ?: ChainConfluenceEvaluator.evaluateFromStoredScore(
            compositeScore = setup.compositeScore,
            strength = setup.strength,
            direction = setup.direction
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenChart)
            .testTag("pattern_tracked_card_${setup.id}"),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, colors.border),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SignalLivePriceHeader(
                symbol = setup.symbol,
                subtitle = "${liveInstrument?.displayName ?: setup.title} · ${setup.tier.label}",
                liveLtpText = formatSignalCurrencyPrice(referencePrice, segment),
                dayChangePercent = if (setup.status.isOpen) liveInstrument?.changePercent?.toDouble() else null,
                isLiveQuote = setup.status.isOpen && liveInstrument != null,
                direction = setup.direction
            )

            SignalThesisPanel(
                headline = setup.note.ifBlank { setup.title },
                direction = setup.direction,
                convictionLabel = setup.tier.label,
                maxReturnPct = progress.maxReturnPct,
                validTillText = validTill,
                extraBadgeText = patternStatusLabel(setup.status, isStopAtCost)
            )

            ChainConfluenceBanner(
                confluence = confluence,
                colors = colors
            )

            val origSlNote = if (isStopAtCost && abs(setup.initialStop - effectiveStop) > 1e-6) {
                " · Orig SL ${formatSignalCurrencyPrice(setup.initialStop, segment)}"
            } else {
                ""
            }
            StopEntryTargetProgressSection(
                metrics = progress,
                stopText = formatSignalCurrencyPrice(effectiveStop, segment),
                entryText = formatSignalCurrencyPrice(setup.trigger, segment),
                targetText = formatSignalCurrencyPrice(setup.target1, segment),
                stopLabel = stopLabel,
                secondaryTargetsNote = "T2 ${formatSignalCurrencyPrice(setup.target2, segment)} · " +
                    "T3 ${formatSignalCurrencyPrice(setup.target3, segment)}$origSlNote"
            )

            if (setup.status.isTriggered) {
                val rColor = if ((if (setup.status.isOpen) setup.mfe else setup.resultR) >= 0.0) {
                    colors.bullish
                } else {
                    colors.bearish
                }
                Text(
                    text = "Best ${fmtR(setup.mfe)} · Worst ${fmtR(setup.mae)}" +
                        if (setup.status.isOpen) "" else " · Result ${fmtR(setup.resultR)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = rColor
                )
            }

            Row(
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
                    text = patternSetupTimingLine(setup),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

internal fun LazyListScope.patternTiersItems(
    rows: List<SetupBoard.TierRow>,
    keyPrefix: String = "pattern",
    emptySubtitle: String = "Scalp, Intraday, Trade, and Swing tier statistics appear as pattern setups trigger."
) {
    if (rows.isEmpty()) {
        item(key = "${keyPrefix}_tiers_empty") {
            EmptyStatePanel(
                icon = Icons.Rounded.Layers,
                title = "No Tier Data Yet",
                subtitle = emptySubtitle,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp)
            )
        }
        return
    }
    items(rows, key = { "${keyPrefix}_tier_${it.tier.name}" }) { row ->
        val colors = LocalTradingColors.current
        val netColor = if (row.tally.netR >= 0.0) colors.bullish else colors.bearish
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${keyPrefix}_tier_row_${row.tier.name.lowercase(Locale.US)}"),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, colors.border),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = row.tier.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = "${row.openCount} open",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Text(
                    text = if (row.tally.triggered == 0) "No closed trades yet" else row.tally.label,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (row.tally.triggered == 0) MaterialTheme.colorScheme.onSurfaceVariant else netColor
                )

                if (row.expectancyR != null && row.hitRatePercent != null) {
                    Text(
                        text = "Hit ${row.hitRatePercent}% · Expectancy ${fmtR(row.expectancyR)}/trade",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

internal fun LazyListScope.patternPerformanceItems(
    summary: SetupBoard.Summary,
    performance: PatternSetupsPerformanceSummary,
    tierRows: List<SetupBoard.TierRow>,
    keyPrefix: String = "pattern",
    title: String = "Pattern Setups Performance",
    emptySubtitle: String = "Win rate, net R, profit factor, and expectancy populate as Scalp, Intraday, Trade, and Swing setups resolve."
) {
    if (performance.triggeredCount == 0 && summary.openCount == 0) {
        item(key = "${keyPrefix}_perf_empty") {
            EmptyStatePanel(
                icon = Icons.Rounded.Insights,
                title = "No Performance Data Yet",
                subtitle = emptySubtitle,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp)
            )
        }
        return
    }

    item(key = "${keyPrefix}_perf_summary") {
        val colors = LocalTradingColors.current
        Card(
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, colors.border),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${keyPrefix}_setups_performance_view")
        ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        PerfMetricBox(
                            label = "Win Rate",
                            value = if (performance.triggeredCount > 0) {
                                "${String.format(Locale.US, "%.1f", performance.winRatePercent)}%"
                            } else "—",
                            color = if (performance.winRatePercent >= 50.0) colors.bullish else colors.amber
                        )
                        PerfMetricBox(
                            label = "Net R",
                            value = fmtR(performance.netR),
                            color = if (performance.netR >= 0.0) colors.bullish else colors.bearish
                        )
                        PerfMetricBox(
                            label = "Expectancy",
                            value = performance.expectancyR?.let { fmtR(it) } ?: "—",
                            color = (performance.expectancyR ?: 0.0).let {
                                if (it >= 0.0) colors.bullish else colors.bearish
                            }
                        )
                        PerfMetricBox(
                            label = "Profit Factor",
                            value = when {
                                performance.profitFactor == null -> "—"
                                performance.profitFactor.isInfinite() -> "∞"
                                else -> String.format(Locale.US, "%.2f", performance.profitFactor)
                            },
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    HorizontalDivider(color = colors.border.copy(alpha = 0.6f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        PerfMetricBox(
                            label = "W / L / Open",
                            value = "${performance.wins} / ${performance.losses} / ${summary.openCount}",
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        PerfMetricBox(
                            label = "Avg Win",
                            value = performance.avgWinR?.let { fmtR(it) } ?: "—",
                            color = colors.bullish
                        )
                        PerfMetricBox(
                            label = "Avg Loss",
                            value = performance.avgLossR?.let { fmtR(it) } ?: "—",
                            color = colors.bearish
                        )
                        PerfMetricBox(
                            label = "Best / Worst",
                            value = if (performance.bestR != null && performance.worstR != null) {
                                "${fmtR(performance.bestR)} / ${fmtR(performance.worstR)}"
                            } else "—",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (tierRows.isNotEmpty()) {
            item(key = "${keyPrefix}_perf_tiers_header") {
                Text(
                    text = "By Horizon Tier",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(tierRows, key = { "${keyPrefix}_perf_tier_${it.tier.name}" }) { row ->
                val colors = LocalTradingColors.current
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = row.tier.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (row.tally.triggered > 0) {
                                    "${row.tally.wins}W · ${row.tally.losses}L · Hit ${row.hitRatePercent ?: 0}%"
                                } else {
                                    "${row.openCount} open · 0 closed"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = fmtR(row.tally.netR),
                            style = MonoPriceMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (row.tally.netR >= 0.0) colors.bullish else colors.bearish
                        )
                    }
                }
            }
        }

        if (performance.byPatternLabel.isNotEmpty()) {
            item(key = "${keyPrefix}_perf_labels_header") {
                Text(
                    text = "By Setup Pattern",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(performance.byPatternLabel, key = { "${keyPrefix}_perf_label_${it.label}" }) { item ->
                val colors = LocalTradingColors.current
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${item.wins}W / ${item.losses}L (${item.triggeredCount} trades · ${item.hitRatePercent}% hit)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = fmtR(item.netR),
                            style = MonoPriceSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (item.netR >= 0.0) colors.bullish else colors.bearish
                        )
                    }
                }
            }
        }
}

@Composable
private fun PerfMetricBox(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MonoPriceSmall,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

private fun fmtR(value: Double): String = String.format(Locale.US, "%+.2fR", value)

private fun patternSetupTimingLine(setup: TrackedSetup): String = buildString {
    append("Armed ${formatIstTimestamp(setup.armedAtMillis)}")
    val trigStr = setup.triggeredAtMillis?.let { formatIstTimestamp(it) }
    val beStr = setup.breakEvenAtMillis?.let { formatIstTimestamp(it) }
    val closeStr = setup.closedAtMillis?.let { formatIstTimestamp(it) }
    trigStr?.let { append(" · Triggered $it") }
    if (beStr != null) {
        if (beStr == trigStr) append(" · SL to cost (at fill)") else append(" · SL to cost $beStr")
    }
    if (closeStr != null) {
        if (closeStr == trigStr) append(" · Closed same bar") else append(" · Closed $closeStr")
    }
}

private fun patternStatusLabel(status: SetupStatus, isStopAtCost: Boolean = false): String = when (status) {
    SetupStatus.WAITING -> "Waiting"
    SetupStatus.ACTIVE -> if (isStopAtCost) "SL at Cost" else "In trade"
    SetupStatus.AT_T1 -> "T1 · Trail 0.5R"
    SetupStatus.AT_T2 -> "T2 · Trail 0.5R"
    SetupStatus.WIN -> "Win"
    SetupStatus.STOPPED_AT_T1 -> "Trail SL (post-T2)"
    SetupStatus.STOPPED_AT_COST -> "Trail SL / Cost"
    SetupStatus.LOSS -> "Loss"
    SetupStatus.TIME -> "Time exit"
    SetupStatus.EXPIRED -> "Expired"
    SetupStatus.INVALIDATED -> "Invalidated"
    SetupStatus.CANCELLED -> "Cancelled"
}
