package com.example.ui.screens.setups

import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.analysis.SessionCalendar
import com.example.domain.options.FnoPlan
import com.example.domain.options.FnoStructure
import com.example.domain.options.FnoStructurePlan
import com.example.domain.scan.ScanSchedule
import com.example.domain.scan.ScanUniverse
import com.example.domain.score.SetupBoard
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.TierPolicies
import com.example.domain.score.TrackedSetup
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.TradingExtendedColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class SetupsTab(val label: String) {
    SIGNALS("Signals"),
    OPEN("Open"),
    TIERS("Tiers"),
    CHAINS("Chains"),
    JOURNAL("Journal")
}

/**
 * The setups dashboard: scanner signals feeding the tracker, what the scanner has armed, what each
 * tier has earned, what the option chains read, and the automated tracker journal.
 */
@Composable
fun SetupsScreen(
    onOpenInstrument: (String) -> Unit = {},
    onOpenChart: (symbol: String, timeframe: String) -> Unit = { _, _ -> },
    onCreateOrderFromSetup: (InstrumentDetailRoute) -> Unit = { onOpenInstrument(it.symbol) },
    viewModel: SetupsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(SetupsTab.SIGNALS) }

    Column(modifier = Modifier.fillMaxSize().testTag("setups_screen")) {
        SummaryStrip(state.summary)

        ScannerStatusBar(
            sessionStatusLabel = state.sessionStatusLabel,
            scanStatusLabel = state.scanStatusLabel,
            lastScanAtMillis = state.lastScanAtMillis,
            isScanning = state.isScanning,
            onScanNow = viewModel::scanNow
        )

        ScrollableTabRow(
            selectedTabIndex = tab.ordinal,
            edgePadding = 12.dp
        ) {
            SetupsTab.entries.forEach { entry ->
                val count = when (entry) {
                    SetupsTab.SIGNALS -> state.signals.size
                    SetupsTab.OPEN -> state.open.size
                    SetupsTab.TIERS -> null
                    SetupsTab.CHAINS -> state.scores.size
                    SetupsTab.JOURNAL -> state.journal.size
                }
                val title = if (count != null && count > 0) "${entry.label} ($count)" else entry.label
                Tab(
                    selected = tab == entry,
                    onClick = { tab = entry },
                    text = {
                        Text(
                            text = title,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("setups_tab_${entry.name.lowercase(Locale.US)}")
                )
            }
        }

        when (tab) {
            SetupsTab.SIGNALS -> SetupSignalsTabContent(
                allSignals = state.signals,
                filteredSignals = state.filteredSignals,
                selectedTier = state.selectedSignalTier,
                isScanning = state.isScanning,
                onSelectTier = viewModel::selectSignalTier,
                onScanNow = viewModel::scanNow,
                onOpenChart = onOpenChart,
                onCreateOrder = onCreateOrderFromSetup
            )

            SetupsTab.OPEN -> SetupList(
                setups = state.open,
                emptyMessage = if (state.isEmpty) {
                    "Nothing tracked yet. Live pattern signals feed this tracker automatically while a market is open, or tap Scan Now above."
                } else {
                    "No setups open right now."
                },
                testTag = "setups_open_list",
                onOpenInstrument = onOpenInstrument
            )

            SetupsTab.TIERS -> TierList(state.tierRows)

            SetupsTab.CHAINS -> ChainList(state.scores)

            SetupsTab.JOURNAL -> SetupList(
                setups = state.journal,
                emptyMessage = "No setups have closed yet.",
                testTag = "setups_journal_list",
                onOpenInstrument = onOpenInstrument
            )
        }
    }
}

@Composable
private fun ScannerStatusBar(
    sessionStatusLabel: String,
    scanStatusLabel: String?,
    lastScanAtMillis: Long?,
    isScanning: Boolean,
    onScanNow: () -> Unit
) {
    val colors = LocalTradingColors.current
    val now = System.currentTimeMillis()
    val timingLine = buildString {
        if (lastScanAtMillis != null) {
            append("Updated ${formatIstTimestamp(lastScanAtMillis)}")
        } else {
            append("Now ${formatIstTimeOnly(now)}")
        }
        if (ScanSchedule.shouldScan(now)) {
            val nextTick = now + ScanSchedule.millisUntilNextTick(now)
            append(" · Next ${formatIstShortTime(nextTick)}")
        }
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setups_scanner_bar"),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Radar,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = sessionStatusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = timingLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!scanStatusLabel.isNullOrBlank()) {
                            Text(
                                text = scanStatusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onScanNow,
                    enabled = !isScanning,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("setups_scan_now_button")
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Scan now",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isScanning) "Scanning" else "Scan Now",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            HorizontalDivider(color = colors.border.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun SummaryStrip(summary: SetupBoard.Summary) {
    val colors = LocalTradingColors.current
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("setups_summary"),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // "Open" and "Live" are deliberately separate: a waiting setup has nothing at risk, and
            // showing one number would overstate exposure.
            Metric("Open", summary.openCount.toString())
            Metric("Live", summary.liveCount.toString())
            Metric(
                label = "Net",
                value = signedR(summary.tally.netR),
                color = rColor(summary.tally.netR, colors.bullish, colors.bearish)
            )
            Metric(
                label = "Expectancy",
                value = summary.expectancyR?.let { signedR(it) } ?: "—",
                color = summary.expectancyR?.let { rColor(it, colors.bullish, colors.bearish) }
            )
            Metric(
                label = "Worst open",
                value = summary.worstOpenDrawdownR?.let { signedR(it) } ?: "—",
                color = summary.worstOpenDrawdownR?.let { colors.bearish }
            )
        }
    }
}

@Composable
private fun Metric(label: String, value: String, color: Color? = null) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = color ?: MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SetupList(
    setups: List<TrackedSetup>,
    emptyMessage: String,
    testTag: String,
    onOpenInstrument: (String) -> Unit
) {
    if (setups.isEmpty()) {
        EmptyState(emptyMessage)
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(testTag),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(setups, key = { it.id }) { setup -> SetupCard(setup, onOpenInstrument) }
    }
}

@Composable
private fun SetupCard(setup: TrackedSetup, onOpenInstrument: (String) -> Unit) {
    val colors = LocalTradingColors.current
    val sideColor = if (setup.isLong) colors.bullish else colors.bearish
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setup_card_${setup.id}")
            .border(1.dp, colors.border, RoundedCornerShape(12.dp))
            .clickable { onOpenInstrument(setup.symbol) },
        colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${setup.symbol} · ${setup.title}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = sideColor
                )
                Text(
                    text = statusLabel(setup.status),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Entry ${price(setup.trigger)} · SL ${price(setup.stop)} · " +
                    "T1 ${price(setup.target1)} / T2 ${price(setup.target2)} / T3 ${price(setup.target3)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (setup.status.isTriggered) {
                Spacer(Modifier.height(2.dp))
                Text(
                    // Both excursions, not just the result: a trade that closed flat having been
                    // two R underwater took a risk the result alone does not show.
                    text = "Best ${signedR(setup.mfe)} · worst ${signedR(setup.mae)}" +
                        if (setup.status.isOpen) "" else " · result ${signedR(setup.resultR)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = rColor(
                        if (setup.status.isOpen) setup.mfe else setup.resultR,
                        colors.bullish,
                        colors.bearish
                    )
                )
            }
            setup.compositeScore?.let { score ->
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Chain $score${chainNote(score, setup.direction)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (setup.note.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = setup.note,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(6.dp))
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
                    text = setupTimingLine(setup),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun TierList(rows: List<SetupBoard.TierRow>) {
    val colors = LocalTradingColors.current
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("setups_tier_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(rows, key = { it.tier.name }) { row ->
            Card(
                modifier = Modifier.fillMaxWidth().testTag("tier_row_${row.tier.name}"),
                colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = row.tier.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (row.openCount > 0) "${row.openCount} open" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (row.tally.triggered == 0) {
                            "No trades yet"
                        } else {
                            row.tally.label
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = rColor(row.tally.netR, colors.bullish, colors.bearish)
                    )
                    if (row.expectancyR != null && row.hitRatePercent != null) {
                        Spacer(Modifier.height(2.dp))
                        // Both, always. A tier can win four in five and still lose money, which is
                        // exactly what a three-target ladder is prone to.
                        Text(
                            text = "Hit ${row.hitRatePercent}% · expectancy ${signedR(row.expectancyR)}/trade",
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
private fun ChainList(scores: List<com.example.data.score.OptionScoreService.StoredScore>) {
    if (scores.isEmpty()) {
        EmptyState("No chains scored yet. Index chains are read every scan cycle.")
        return
    }
    val colors = LocalTradingColors.current
    val now = System.currentTimeMillis()
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("setups_chain_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(scores, key = { it.underlying }) { score ->
            Card(
                modifier = Modifier.fillMaxWidth().testTag("chain_row_${score.underlying}"),
                colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = score.underlying,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${score.score} · ${score.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = rColor(score.score.toDouble(), colors.bullish, colors.bearish)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "PCR ${"%.2f".format(Locale.US, score.pcr)} · " +
                            "support ${score.support?.let { price(it) } ?: "—"} · " +
                            "resistance ${score.resistance?.let { price(it) } ?: "—"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Strength ${score.strength} · ${score.daysToExpiry}d to expiry",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // Two horizons rather than one, because the structure genuinely differs
                    // between them and the difference is the whole point: the same read on a
                    // chain expiring tomorrow is a long option for an hour and a futures
                    // position for a week, since an option held past its own expiry is time
                    // bought and not used.
                    val sessionMinutes = remember(score.underlying) {
                        SessionCalendar.regularSessionMinutes(
                            ScanUniverse.defaultSegment(score.underlying)
                        )
                    }
                    val read = remember(score) { score.chainRead() }
                    Spacer(Modifier.height(6.dp))
                    StructureLine(
                        "Intraday",
                        FnoStructurePlan.plan(
                            read,
                            TierPolicies[SetupTier.SNIPER].holdHorizonMinutes(sessionMinutes),
                            sessionMinutes
                        ),
                        colors
                    )
                    StructureLine(
                        "Positional",
                        FnoStructurePlan.plan(
                            read,
                            TierPolicies[SetupTier.SWING].holdHorizonMinutes(sessionMinutes),
                            sessionMinutes
                        ),
                        colors
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = if (score.isStale(now)) colors.amber else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = buildString {
                                append("Updated ${formatIstTimestamp(score.updatedAtMillis)}")
                                if (score.isStale(now)) {
                                    append(" · ${minutesAgo(score.ageMillis(now))}m ago")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (score.isStale(now)) colors.amber else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (score.missingFactors.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "No reading for ${score.missingFactors.joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * One line of F&O structure advice.
 *
 * Shows the cover ratio alongside the structure on purpose. "Futures" with no number next to it
 * reads as an arbitrary preference; "Futures · decay cover 1.1x" says the option was considered and
 * rejected, and by how much.
 */
@Composable
private fun StructureLine(horizon: String, plan: FnoPlan, colors: TradingExtendedColors) {
    val detail = when {
        plan.structure == FnoStructure.NONE -> plan.structure.label
        plan.shortStrike != null && plan.longStrike != null ->
            "${plan.structure.label} ${price(plan.shortStrike)}/${price(plan.longStrike)}"
        plan.direction > 0 -> "${plan.structure.label} · long"
        else -> "${plan.structure.label} · short"
    }
    val cover = if (plan.decayCover.isFinite()) {
        " · cover ${"%.1f".format(Locale.US, plan.decayCover)}x"
    } else {
        ""
    }
    Text(
        text = "$horizon: $detail$cover",
        style = MaterialTheme.typography.labelSmall,
        color = when {
            plan.structure == FnoStructure.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
            plan.direction > 0 -> colors.bullish
            else -> colors.bearish
        }
    )
}

@Composable
private fun EmptyState(message: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp).testTag("setups_empty"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ------------------------------------------------------------------ formatting

private fun price(value: Double): String = String.format(Locale.US, "%,.2f", value)

private fun signedR(value: Double): String = String.format(Locale.US, "%+.2fR", value)

private fun minutesAgo(ageMillis: Long): Long = ageMillis / 60_000L

private fun rColor(value: Double, bullish: Color, bearish: Color): Color = when {
    value > 0.0 -> bullish
    value < 0.0 -> bearish
    else -> bullish
}

/** " — agrees" / " — disagrees" / "" when the chain has no opinion at this conviction. */
private fun chainNote(score: Int, direction: Int): String =
    when (com.example.domain.score.SetupProposals.chainAgreement(score, direction)) {
        true -> " — agrees"
        false -> " — disagrees"
        null -> ""
    }

private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
private val IST_TIME_SEC_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
private val IST_TIME_SHORT_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
private val IST_DATE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM, HH:mm", Locale.US)

internal fun formatIstTimestamp(millis: Long, nowMillis: Long = System.currentTimeMillis()): String {
    if (millis <= 0L) return "—"
    val ts = Instant.ofEpochMilli(millis).atZone(IST_ZONE)
    val today = Instant.ofEpochMilli(nowMillis).atZone(IST_ZONE).toLocalDate()
    return if (ts.toLocalDate() == today) {
        "${ts.format(IST_TIME_SEC_FMT)} IST"
    } else {
        "${ts.format(IST_DATE_TIME_FMT)} IST"
    }
}

private fun formatIstTimeOnly(millis: Long): String =
    "${Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(IST_TIME_SEC_FMT)} IST"

private fun formatIstShortTime(millis: Long): String =
    "${Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(IST_TIME_SHORT_FMT)} IST"

private fun setupTimingLine(setup: TrackedSetup): String = buildString {
    append("Armed ${formatIstTimestamp(setup.armedAtMillis)}")
    setup.triggeredAtMillis?.let { append(" · Triggered ${formatIstTimestamp(it)}") }
    setup.closedAtMillis?.let { append(" · Closed ${formatIstTimestamp(it)}") }
}

private fun statusLabel(status: SetupStatus): String = when (status) {
    SetupStatus.WAITING -> "Waiting"
    SetupStatus.ACTIVE -> "In trade"
    SetupStatus.AT_T1 -> "T1 booked"
    SetupStatus.AT_T2 -> "T2 booked"
    SetupStatus.WIN -> "Win"
    SetupStatus.STOPPED_AT_T1 -> "Stopped at T1"
    SetupStatus.STOPPED_AT_COST -> "Stopped at cost"
    SetupStatus.LOSS -> "Loss"
    SetupStatus.TIME -> "Time exit"
    SetupStatus.EXPIRED -> "Expired"
    SetupStatus.INVALIDATED -> "Invalidated"
    SetupStatus.CANCELLED -> "Cancelled"
}
