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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.screener.CapTier
import com.example.domain.screener.DividendScreenResult
import com.example.domain.screener.FilterStatus
import com.example.domain.screener.FundamentalScreenResult
import com.example.domain.screener.FundamentalThresholdsConfig
import com.example.domain.screener.HorizonBucket
import com.example.domain.screener.InvestmentHorizon
import com.example.domain.screener.LionPerformanceBreakdownRow
import com.example.domain.screener.LionPerformanceSummary
import com.example.domain.screener.LionResearchEntry
import com.example.domain.screener.LionResearchOutcome
import com.example.domain.screener.LionResearchStatus
import com.example.domain.screener.LionTrackingEvaluator
import com.example.domain.screener.LionTrackingStatus
import com.example.domain.screener.ScreenerFormatters
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SignalLivePriceHeader
import com.example.ui.components.SignalProgressMath
import com.example.ui.components.SignalThesisPanel
import com.example.ui.components.StopEntryTargetProgressSection
import com.example.ui.components.formatSignalCurrencyPrice
import com.example.ui.components.resolveLiveInstrument
import com.example.ui.theme.LocalTradingColors
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

private fun formatIsoDisplayDate(iso: String?): String {
    if (iso.isNullOrBlank()) return "—"
    return runCatching { ScreenerFormatters.formatDate(LocalDate.parse(iso)) }.getOrDefault(iso)
}

@Composable
internal fun LionOpenSubTab(
    entries: List<LionResearchEntry>,
    quotesBySymbol: Map<String, Instrument>,
    currentPricesBySymbol: Map<String, Double>,
    contentPadding: PaddingValues,
    onMarkTriggered: (LionResearchEntry, Double?) -> Unit,
    onRequestTrailUpdate: (LionResearchEntry) -> Unit,
    onRequestClose: (LionResearchEntry) -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (entries.isEmpty()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp)
                .testTag("lion_open_empty"),
            verticalArrangement = Arrangement.Center
        ) {
            EmptyStatePanel(
                icon = Icons.Outlined.Schedule,
                title = "No Open Lion Research Entries",
                subtitle = "Tap \"Track Thesis\" on any stock in Signals to arm or open a read-only watch with Stop Loss, T1–T3, Trailing SL/Target, and Valid Till."
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("lion_open_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(entries, key = { it.id }) { entry ->
            val liveInstrument = resolveLiveInstrument(entry.symbol, quotesBySymbol)
            val fallbackPrice = currentPricesBySymbol[entry.symbol.uppercase(Locale.ENGLISH)]
            val livePrice = liveInstrument?.ltp?.toDouble()?.takeIf { it > 0.0 } ?: fallbackPrice
            LionTrackedCard(
                entry = entry,
                liveInstrument = liveInstrument,
                livePrice = livePrice,
                onMarkTriggered = { onMarkTriggered(entry, livePrice) },
                onRequestTrailUpdate = { onRequestTrailUpdate(entry) },
                onRequestClose = { onRequestClose(entry) },
                onDelete = { onDelete(entry.id) }
            )
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
internal fun LionJournalSubTab(
    entries: List<LionResearchEntry>,
    quotesBySymbol: Map<String, Instrument>,
    contentPadding: PaddingValues,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (entries.isEmpty()) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp)
                .testTag("lion_journal_empty"),
            verticalArrangement = Arrangement.Center
        ) {
            EmptyStatePanel(
                icon = Icons.Outlined.Insights,
                title = "No Lion Research Journal Entries",
                subtitle = "Close an open research review in Open to archive its outcome and realized R/return here. No metrics are fabricated."
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("lion_journal_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(entries, key = { it.id }) { entry ->
            val liveInstrument = resolveLiveInstrument(entry.symbol, quotesBySymbol)
            LionTrackedCard(
                entry = entry,
                liveInstrument = liveInstrument,
                livePrice = entry.exitPrice ?: liveInstrument?.ltp?.toDouble(),
                onMarkTriggered = null,
                onRequestTrailUpdate = null,
                onRequestClose = null,
                onDelete = { onDelete(entry.id) }
            )
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

/**
 * Unified tracking card matching PatternTrackedSetupCard / SignalCard used across the rest of Signals:
 * SignalLivePriceHeader + SignalThesisPanel + StopEntryTargetProgressSection + Trailing SL/Target + R-multiples + Valid Till.
 */
@Composable
private fun LionTrackedCard(
    entry: LionResearchEntry,
    liveInstrument: Instrument?,
    livePrice: Double?,
    onMarkTriggered: (() -> Unit)?,
    onRequestTrailUpdate: (() -> Unit)?,
    onRequestClose: (() -> Unit)?,
    onDelete: () -> Unit
) {
    val colors = LocalTradingColors.current
    val isOpen = entry.status == LionResearchStatus.OPEN
    val snapshot = remember(entry, livePrice) {
        LionTrackingEvaluator.evaluate(entry = entry, currentPrice = livePrice)
    }
    val segment = liveInstrument?.segment ?: MarketSegment.NSE
    val entryPx = entry.entryPrice?.takeIf { it > 0.0 }
    val referencePrice = when {
        isOpen -> livePrice ?: entryPx
        else -> entry.exitPrice ?: livePrice ?: entryPx
    }
    val progress = remember(entryPx, snapshot.effectiveStop, snapshot.activeTarget, referencePrice, entry.direction) {
        if (entryPx != null && snapshot.effectiveStop != null && snapshot.activeTarget != null && referencePrice != null) {
            SignalProgressMath.compute(
                entry = entryPx,
                stop = snapshot.effectiveStop,
                target = snapshot.activeTarget,
                liveLtp = referencePrice,
                isLong = entry.direction >= 0
            )
        } else {
            null
        }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, colors.border),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lion_tracked_card_${entry.symbol}_${entry.id.take(6)}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SignalLivePriceHeader(
                symbol = entry.symbol,
                subtitle = "${liveInstrument?.displayName ?: entry.companyName.ifBlank { entry.capTier.label }} · ${entry.capTier.label} · ${entry.horizon.shortLabel}",
                liveLtpText = referencePrice?.let { formatSignalCurrencyPrice(it, segment) } ?: "—",
                dayChangePercent = if (isOpen) liveInstrument?.changePercent?.toDouble() else null,
                isLiveQuote = isOpen && liveInstrument != null,
                direction = entry.direction
            )

            SignalThesisPanel(
                headline = entry.thesisNote.ifBlank { "${entry.capTier.label} · ${entry.horizon.fullLabel} research watch" },
                direction = entry.direction,
                convictionLabel = entry.horizon.shortLabel,
                maxReturnPct = progress?.maxReturnPct,
                validTillText = snapshot.validTillText,
                extraBadgeText = snapshot.statusBadge
            )

            if (progress != null && entryPx != null && snapshot.effectiveStop != null && snapshot.activeTarget != null) {
                val origSlNote = if (snapshot.initialStop != null && abs(snapshot.initialStop - snapshot.effectiveStop) > 1e-6) {
                    " · Orig SL ${formatSignalCurrencyPrice(snapshot.initialStop, segment)}"
                } else {
                    ""
                }
                val secondaryTargets = buildList {
                    entry.target1?.let { add("T1 ${formatSignalCurrencyPrice(it, segment)}") }
                    entry.target2?.let { add("T2 ${formatSignalCurrencyPrice(it, segment)}") }
                    entry.target3?.let { add("T3 ${formatSignalCurrencyPrice(it, segment)}") }
                }.joinToString(" · ") + origSlNote

                StopEntryTargetProgressSection(
                    metrics = progress,
                    stopText = formatSignalCurrencyPrice(snapshot.effectiveStop, segment),
                    entryText = formatSignalCurrencyPrice(entryPx, segment),
                    targetText = formatSignalCurrencyPrice(snapshot.activeTarget, segment),
                    stopLabel = snapshot.stopLabel,
                    targetLabel = snapshot.targetLabel,
                    secondaryTargetsNote = secondaryTargets.ifBlank { null }
                )
            } else {
                // Honest fallback when Entry / SL / Target levels are partially filled
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    LionMetricCol("Entry", entryPx?.let(ScreenerFormatters::formatInrPrice) ?: "—")
                    LionMetricCol(snapshot.stopLabel, snapshot.effectiveStop?.let(ScreenerFormatters::formatInrPrice) ?: "—")
                    LionMetricCol("T1", entry.target1?.let(ScreenerFormatters::formatInrPrice) ?: "—")
                    LionMetricCol("T2", entry.target2?.let(ScreenerFormatters::formatInrPrice) ?: "—")
                    LionMetricCol("T3", entry.target3?.let(ScreenerFormatters::formatInrPrice) ?: "—")
                }
            }

            // Best / Worst / Realized R-multiples (strictly against initial stop)
            if (snapshot.mfeR != null || snapshot.maeR != null || snapshot.resultR != null) {
                val refR = if (isOpen) snapshot.mfeR ?: 0.0 else snapshot.resultR ?: 0.0
                val rColor = if (refR >= 0.0) colors.bullish else colors.bearish
                val rText = buildList {
                    snapshot.mfeR?.let { add("Best ${formatSignedR(it)}") }
                    snapshot.maeR?.let { add("Worst ${formatSignedR(it)}") }
                    snapshot.resultR?.let { add("Result ${formatSignedR(it)}") }
                }.joinToString(" · ")
                Text(
                    text = rText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = rColor
                )
            } else if (!isOpen) {
                val ret = entry.realizedReturnPct()
                if (ret != null) {
                    val sign = if (ret >= 0.0) "+" else ""
                    Text(
                        text = "Realized $sign${ScreenerFormatters.formatPercent(ret)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (ret >= 0.0) colors.bullish else colors.bearish
                    )
                }
            }

            if (!isOpen && entry.closingNote.isNotBlank()) {
                Text(
                    text = "Review: ${entry.closingNote}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = snapshot.timingLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("lion_delete_${entry.symbol}")
                ) {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = "Remove ${entry.symbol} research entry",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isOpen) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (entry.trackingStatus == LionTrackingStatus.ARMED && onMarkTriggered != null) {
                            OutlinedButton(
                                onClick = onMarkTriggered,
                                modifier = Modifier.testTag("lion_trigger_${entry.symbol}")
                            ) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Trigger")
                            }
                        }
                        if (onRequestTrailUpdate != null) {
                            OutlinedButton(
                                onClick = onRequestTrailUpdate,
                                modifier = Modifier.testTag("lion_trail_${entry.symbol}")
                            ) {
                                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Trail")
                            }
                        }
                        if (onRequestClose != null) {
                            OutlinedButton(
                                onClick = onRequestClose,
                                modifier = Modifier.testTag("lion_close_${entry.symbol}")
                            ) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Close")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatSignedR(r: Double): String {
    val sign = if (r >= 0.0) "+" else ""
    return "$sign${String.format(Locale.ENGLISH, "%.2f", r)}R"
}

@Composable
internal fun LionTiersSubTab(
    fundamentalResults: List<FundamentalScreenResult>,
    dividendResults: List<DividendScreenResult>,
    openEntries: List<LionResearchEntry>,
    journalEntries: List<LionResearchEntry>,
    config: FundamentalThresholdsConfig,
    selectedCapTier: CapTier?,
    contentPadding: PaddingValues,
    onSelectTier: (CapTier?) -> Unit,
    modifier: Modifier = Modifier
) {
    val divBySymbol = remember(dividendResults) {
        dividendResults.associateBy { it.symbol.uppercase(Locale.ENGLISH) }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("lion_tiers_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "tiers_header") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Layers, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text(
                            "AMFI Cap Tiers & Thresholds",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Tap any tier to filter Signals. Thresholds are editable inside Screener (Research Only) → Config & CSV.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        items(CapTier.entries, key = { "tier_${it.name}" }) { tier ->
            val group = fundamentalResults.filter { it.capTier == tier }
            val fundPass = group.count { it.overallStatus == FilterStatus.PASS }
            val fundFail = group.count { it.overallStatus == FilterStatus.FAIL }
            val fundUnknown = group.count { it.overallStatus == FilterStatus.UNKNOWN }
            val bfsiCount = group.count { it.isBfsi }
            val divPass = group.count {
                divBySymbol[it.symbol.uppercase(Locale.ENGLISH)]?.overallStatus == FilterStatus.PASS
            }
            val openCount = openEntries.count { it.capTier == tier }
            val tierConfig = config.forTier(tier)
            val isSelected = selectedCapTier == tier

            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    else MaterialTheme.colorScheme.surface
                ),
                border = BorderStroke(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectTier(tier) }
                    .testTag("lion_tier_card_${tier.name.lowercase(Locale.ENGLISH)}")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tier.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(tier.rangeLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Text(
                                "${group.size} stocks",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LionMetricCol("Fund PASS", "$fundPass")
                        LionMetricCol("Div PASS", "$divPass")
                        LionMetricCol("FAIL", "$fundFail")
                        LionMetricCol("UNKNOWN", "$fundUnknown")
                        LionMetricCol("Open", "$openCount")
                    }

                    if (bfsiCount > 0) {
                        Text(
                            "$bfsiCount BFSI stock(s) flagged for separate review",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (tierConfig != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = buildString {
                                append("P/E < ${tierConfig.maxPe} • ROE > ${tierConfig.minRoePct}%")
                                append(" • 3Y Profit > ${tierConfig.minProfitGrowth3yPct}%")
                                append(" • 3Y Sales > ${tierConfig.minSalesGrowth3yPct}%")
                                append(" • D/E < ${tierConfig.maxDebtToEquity}")
                                append(" • OCF/NP > ${tierConfig.minOcfToNetProfit3y}")
                                append(" • FII > ${tierConfig.minFiiHoldingPct}%")
                                append(" • Int Cov > ${tierConfig.minInterestCoverage}")
                                if (tierConfig.minPromoterHoldingPct != null) append(" • Promoter > ${tierConfig.minPromoterHoldingPct}%")
                                if (tierConfig.minMarketCapCr != null) append(" • Mkt Cap ≥ ${ScreenerFormatters.formatInrCr(tierConfig.minMarketCapCr)}")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item(key = "horizon_buckets_card") {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tactical & Investment Buckets", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    HorizonBucket.entries.forEach { bucket ->
                        val openBucketCount = openEntries.count { it.horizon.bucket == bucket }
                        val closedBucketCount = journalEntries.count { it.horizon.bucket == bucket }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${bucket.label} (${bucket.rangeLabel})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                Text(bucket.guidance, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "$openBucketCount open / $closedBucketCount closed",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
internal fun LionPerformanceSubTab(
    summary: LionPerformanceSummary,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    if (summary.totalClosed == 0) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp)
                .testTag("lion_performance_empty"),
            verticalArrangement = Arrangement.Center
        ) {
            EmptyStatePanel(
                icon = Icons.Outlined.Insights,
                title = "No Lion Research Performance Data",
                subtitle = "Hit rate, average return, cap-tier stats, and horizon stats appear once you close reviews from Open. No metrics are fabricated."
            )
        }
        return
    }

    val colors = LocalTradingColors.current
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("lion_performance_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "perf_summary") {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Lion Research Summary (${summary.totalClosed} Closed)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LionMetricCol("Hit Rate", summary.hitRatePct?.let(ScreenerFormatters::formatPercent) ?: "—")
                        val avgColor = when {
                            summary.avgReturnPct == null -> MaterialTheme.colorScheme.onSurfaceVariant
                            summary.avgReturnPct > 0.0 -> colors.bullish
                            summary.avgReturnPct < 0.0 -> colors.bearish
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                        LionMetricCol(
                            "Avg Return",
                            summary.avgReturnPct?.let { "${if (it > 0) "+" else ""}${ScreenerFormatters.formatPercent(it)}" } ?: "—",
                            valueColor = avgColor
                        )
                        LionMetricCol("Priced", "${summary.pricedCount}/${summary.totalClosed}")
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        LionMetricCol("Gain / Loss", "${summary.positiveCount} / ${summary.negativeCount}")
                        LionMetricCol(
                            "Best",
                            summary.bestReturnPct?.let { "${if (it > 0) "+" else ""}${ScreenerFormatters.formatPercent(it)}" } ?: "—",
                            valueColor = if ((summary.bestReturnPct ?: 0.0) > 0.0) colors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LionMetricCol(
                            "Worst",
                            summary.worstReturnPct?.let { "${if (it > 0) "+" else ""}${ScreenerFormatters.formatPercent(it)}" } ?: "—",
                            valueColor = if ((summary.worstReturnPct ?: 0.0) < 0.0) colors.bearish else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        if (summary.byCapTier.isNotEmpty()) {
            item(key = "perf_by_tier") { LionBreakdownCard("Performance by Cap Tier", summary.byCapTier) }
        }
        if (summary.byHorizon.isNotEmpty()) {
            item(key = "perf_by_horizon") { LionBreakdownCard("Performance by Mode / Horizon", summary.byHorizon) }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun LionBreakdownCard(title: String, rows: List<LionPerformanceBreakdownRow>) {
    val colors = LocalTradingColors.current
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            rows.forEachIndexed { idx, row ->
                if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(row.label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${row.closedCount} closed • ${row.positiveCount}G / ${row.negativeCount}L",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val avgColor = when {
                        row.avgReturnPct == null -> MaterialTheme.colorScheme.onSurfaceVariant
                        row.avgReturnPct > 0.0 -> colors.bullish
                        row.avgReturnPct < 0.0 -> colors.bearish
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            row.avgReturnPct?.let { "${if (it > 0) "+" else ""}${ScreenerFormatters.formatPercent(it)}" } ?: "—",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = avgColor
                        )
                        Text(
                            "Hit ${row.hitRatePct?.let(ScreenerFormatters::formatPercent) ?: "—"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TrackLionThesisDialog(
    symbol: String,
    companyName: String,
    capTier: CapTier,
    defaultHorizon: InvestmentHorizon,
    defaultPrice: Double?,
    onConfirm: (
        horizon: InvestmentHorizon,
        initialStatus: LionTrackingStatus,
        entryPrice: Double?,
        stopLoss: Double?,
        target1: Double?,
        target2: Double?,
        target3: Double?,
        validDaysOverride: Long?,
        thesisNote: String
    ) -> Unit,
    onDismiss: () -> Unit,
    defaultThesisNote: String = "",
    dialogTitle: String? = null
) {
    var selectedHorizon by remember(defaultHorizon) { mutableStateOf(defaultHorizon) }
    var initialStatus by remember { mutableStateOf(LionTrackingStatus.OPEN) }
    var priceText by remember(defaultPrice) {
        mutableStateOf(defaultPrice?.let { String.format(Locale.ENGLISH, "%.2f", it) }.orEmpty())
    }
    var stopLossText by remember { mutableStateOf("") }
    var target1Text by remember { mutableStateOf("") }
    var target2Text by remember { mutableStateOf("") }
    var target3Text by remember { mutableStateOf("") }
    var validDaysText by remember(selectedHorizon) { mutableStateOf(selectedHorizon.days.toString()) }
    var thesisNote by remember(defaultThesisNote) { mutableStateOf(defaultThesisNote) }

    val parsedEntry = priceText.trim().toDoubleOrNull()?.takeIf { it > 0.0 }
    val parsedSl = stopLossText.trim().toDoubleOrNull()?.takeIf { it > 0.0 }
    val parsedT1 = target1Text.trim().toDoubleOrNull()?.takeIf { it > 0.0 }
    val parsedT2 = target2Text.trim().toDoubleOrNull()?.takeIf { it > 0.0 }
    val parsedT3 = target3Text.trim().toDoubleOrNull()?.takeIf { it > 0.0 }
    val parsedValidDays = validDaysText.trim().toLongOrNull()?.takeIf { it > 0L }

    val rrPreview = remember(parsedEntry, parsedSl, parsedT1, parsedT2, parsedT3) {
        if (parsedEntry == null || parsedSl == null || parsedEntry <= parsedSl) null
        else {
            val risk = parsedEntry - parsedSl
            val parts = buildList {
                parsedT1?.takeIf { it > parsedEntry }?.let { add("T1 1:${ScreenerFormatters.formatTwoDecimals((it - parsedEntry) / risk)}") }
                parsedT2?.takeIf { it > parsedEntry }?.let { add("T2 1:${ScreenerFormatters.formatTwoDecimals((it - parsedEntry) / risk)}") }
                parsedT3?.takeIf { it > parsedEntry }?.let { add("T3 1:${ScreenerFormatters.formatTwoDecimals((it - parsedEntry) / risk)}") }
            }
            if (parts.isEmpty()) null else "R:R → ${parts.joinToString(" • ")}"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(dialogTitle ?: "Track $symbol Thesis", fontWeight = FontWeight.Bold)
                Text(
                    "$companyName • ${capTier.label} • Read-only research watch",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Start Status", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = initialStatus == LionTrackingStatus.OPEN,
                        onClick = { initialStatus = LionTrackingStatus.OPEN },
                        label = { Text("Open (Live)") }
                    )
                    FilterChip(
                        selected = initialStatus == LionTrackingStatus.ARMED,
                        onClick = { initialStatus = LionTrackingStatus.ARMED },
                        label = { Text("Armed (Wait Trigger)") }
                    )
                }

                Text("Mode / Horizon (${selectedHorizon.fullLabel})", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    InvestmentHorizon.entries.forEach { horizon ->
                        FilterChip(
                            selected = selectedHorizon == horizon,
                            onClick = {
                                selectedHorizon = horizon
                                validDaysText = horizon.days.toString()
                            },
                            label = { Text(horizon.shortLabel) }
                        )
                    }
                }
                Text(
                    selectedHorizon.bucket.guidance,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { priceText = it },
                        label = { Text(if (initialStatus == LionTrackingStatus.ARMED) "Trigger (₹)" else "Entry (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1.3f).testTag("lion_track_price_input")
                    )
                    OutlinedTextField(
                        value = validDaysText,
                        onValueChange = { validDaysText = it },
                        label = { Text("Valid (days)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f).testTag("lion_track_valid_days_input")
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = stopLossText,
                        onValueChange = { stopLossText = it },
                        label = { Text("Stop Loss (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f).testTag("lion_track_sl_input")
                    )
                    OutlinedTextField(
                        value = target1Text,
                        onValueChange = { target1Text = it },
                        label = { Text("Target 1 (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f).testTag("lion_track_t1_input")
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = target2Text,
                        onValueChange = { target2Text = it },
                        label = { Text("Target 2 (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f).testTag("lion_track_t2_input")
                    )
                    OutlinedTextField(
                        value = target3Text,
                        onValueChange = { target3Text = it },
                        label = { Text("Target 3 (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f).testTag("lion_track_t3_input")
                    )
                }
                if (rrPreview != null) {
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            rrPreview,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = thesisNote,
                    onValueChange = { thesisNote = it },
                    label = { Text("Research Thesis / Trigger Note (optional)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("lion_track_note_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(selectedHorizon, initialStatus, parsedEntry, parsedSl, parsedT1, parsedT2, parsedT3, parsedValidDays, thesisNote)
                },
                modifier = Modifier.testTag("lion_track_confirm_button")
            ) {
                Text(if (initialStatus == LionTrackingStatus.ARMED) "Arm Watch" else "Add to Open")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun UpdateLionTrailDialog(
    entry: LionResearchEntry,
    onConfirm: (trailingStop: Double?, trailingTarget: Double?, validDaysFromToday: Long?) -> Unit,
    onDismiss: () -> Unit
) {
    var trailSlText by remember(entry.id) {
        mutableStateOf((entry.trailingStopLoss ?: entry.stopLoss)?.let { String.format(Locale.ENGLISH, "%.2f", it) }.orEmpty())
    }
    var trailTargetText by remember(entry.id) {
        mutableStateOf((entry.trailingTarget ?: entry.target1)?.let { String.format(Locale.ENGLISH, "%.2f", it) }.orEmpty())
    }
    var validDaysText by remember(entry.id) {
        mutableStateOf(entry.daysRemaining()?.coerceAtLeast(1L)?.toString().orEmpty())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Update Trail • ${entry.symbol}", fontWeight = FontWeight.Bold)
                Text(
                    "Initial SL ${entry.effectiveInitialStop?.let(ScreenerFormatters::formatInrPrice) ?: "—"} stays fixed for R calculation.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = trailSlText,
                    onValueChange = { trailSlText = it },
                    label = { Text("Trailing Stop Loss (₹)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("lion_trail_sl_input")
                )
                OutlinedTextField(
                    value = trailTargetText,
                    onValueChange = { trailTargetText = it },
                    label = { Text("Trailing Target (₹, optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("lion_trail_target_input")
                )
                OutlinedTextField(
                    value = validDaysText,
                    onValueChange = { validDaysText = it },
                    label = { Text("Extend Valid Till (days from today)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("lion_trail_valid_days_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(
                        trailSlText.trim().toDoubleOrNull()?.takeIf { it > 0.0 },
                        trailTargetText.trim().toDoubleOrNull()?.takeIf { it > 0.0 },
                        validDaysText.trim().toLongOrNull()?.takeIf { it > 0L }
                    )
                },
                modifier = Modifier.testTag("lion_trail_confirm_button")
            ) {
                Text("Save Trail")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
internal fun CloseLionReviewDialog(
    entry: LionResearchEntry,
    defaultExitPrice: Double?,
    onConfirm: (exitPrice: Double?, outcome: LionResearchOutcome, closingNote: String) -> Unit,
    onDismiss: () -> Unit
) {
    var exitPriceText by remember(defaultExitPrice) {
        mutableStateOf(defaultExitPrice?.let { String.format(Locale.ENGLISH, "%.2f", it) }.orEmpty())
    }
    var selectedOutcome by remember { mutableStateOf(LionResearchOutcome.THESIS_MET) }
    var closingNote by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Close ${entry.symbol} Review", fontWeight = FontWeight.Bold)
                Text(
                    "${entry.horizon.fullLabel} • Logged ${formatIsoDisplayDate(entry.entryDateIso)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Outcome", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LionResearchOutcome.entries.forEach { outcome ->
                        FilterChip(
                            selected = selectedOutcome == outcome,
                            onClick = { selectedOutcome = outcome },
                            label = { Text(outcome.label) }
                        )
                    }
                }
                OutlinedTextField(
                    value = exitPriceText,
                    onValueChange = { exitPriceText = it },
                    label = { Text("Exit / Review Price (₹, optional)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("lion_close_price_input")
                )
                OutlinedTextField(
                    value = closingNote,
                    onValueChange = { closingNote = it },
                    label = { Text("Lessons / Closing Note (optional)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("lion_close_note_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedExit = exitPriceText.trim().toDoubleOrNull()?.takeIf { it >= 0.0 }
                    onConfirm(parsedExit, selectedOutcome, closingNote)
                },
                modifier = Modifier.testTag("lion_close_confirm_button")
            ) {
                Text("Move to Journal")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun LionMetricCol(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = valueColor
        )
    }
}
