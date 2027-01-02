package com.example.ui.screens.signals

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.Instrument
import com.example.domain.screener.CapTier
import com.example.domain.screener.DividendPreset
import com.example.domain.screener.FilterStatus
import com.example.domain.screener.FundamentalScreenResult
import com.example.domain.screener.InvestmentHorizon
import com.example.domain.screener.LionResearchEntry
import com.example.domain.screener.ScreenerFormatters
import com.example.domain.screener.SwingSetupTag
import com.example.domain.screener.VcpStage
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import com.example.ui.components.resolveLiveInstrument
import com.example.ui.screens.screener.ResearchScreenerViewModel
import java.util.Locale

private enum class LionFilter(val label: String) {
    ALL("All"),
    FUND_PASS("Fundamental PASS"),
    DIV_PASS("Dividend PASS"),
    VCP_FORMING("VCP 55+"),
    VCP_READY("VCP Ready (75+)"),
    UNKNOWN("Needs CSV")
}

/**
 * Strictly read-only "Lion Stocks" tab inside Signals.
 * Uses the same Signals | Open | Tiers | Journal | Performance tracking UI as the rest of Signals
 * (Armed, Trigger, Open, Trailing SL, Trailing Target, Valid Till, Close, R-multiples),
 * backed solely by [ResearchScreenerViewModel] — never emits intraday signals, paper trades, or alerts.
 */
@Composable
internal fun LionStocksSignalsTab(
    contentPadding: PaddingValues,
    onOpenResearchScreener: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenChart: (symbol: String, timeframe: String) -> Unit = { _, _ -> },
    quotesBySymbol: Map<String, Instrument> = emptyMap(),
    screenerViewModel: ResearchScreenerViewModel = hiltViewModel()
) {
    val state by screenerViewModel.uiState.collectAsStateWithLifecycle()
    var activeSubTab by rememberSaveable { mutableStateOf(PatternSetupsSubTab.SIGNALS) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LionFilter.ALL) }
    var selectedCapTier by rememberSaveable { mutableStateOf<CapTier?>(null) }
    var selectedSetup by rememberSaveable { mutableStateOf<SwingSetupTag?>(null) }
    var trackingTarget by remember { mutableStateOf<FundamentalScreenResult?>(null) }
    var trailTarget by remember { mutableStateOf<LionResearchEntry?>(null) }
    var closingTarget by remember { mutableStateOf<LionResearchEntry?>(null) }

    val instrumentOptions = remember {
        listOf("All Caps") + CapTier.entries.map { it.label }
    }
    val screenerOptions = remember {
        listOf("All Filters") +
            LionFilter.entries.filter { it != LionFilter.ALL }.map { it.label } +
            SwingSetupTag.entries.map { it.shortLabel }
    }
    val selectedInstrumentLabel = selectedCapTier?.label ?: "All Caps"
    val activeSelectedSetup = selectedSetup
    val selectedScreenerLabel = when {
        activeSelectedSetup != null -> activeSelectedSetup.shortLabel
        filter != LionFilter.ALL -> filter.label
        else -> "All Filters"
    }

    val divBySymbol = remember(state.dividendResults) {
        state.dividendResults.associateBy { it.symbol.uppercase(Locale.ENGLISH) }
    }
    val currentPricesBySymbol = remember(state.dividendResults, quotesBySymbol) {
        val map = LinkedHashMap<String, Double>()
        state.dividendResults.forEach { d ->
            val key = d.symbol.uppercase(Locale.ENGLISH)
            val live = resolveLiveInstrument(d.symbol, quotesBySymbol)?.ltp?.toDouble()?.takeIf { it > 0.0 }
            val px = live ?: d.currentPrice
            if (px != null && px > 0.0) map[key] = px
        }
        map
    }
    val tierCounts = remember(state.fundamentalResults) {
        CapTier.entries.associateWith { tier ->
            state.fundamentalResults.count { it.capTier == tier }
        }
    }
    val setupCounts = remember(state.fundamentalResults, state.swingScansBySymbol, selectedCapTier) {
        val scoped = state.fundamentalResults.filter { selectedCapTier == null || it.capTier == selectedCapTier }
        SwingSetupTag.entries.associateWith { tag ->
            scoped.count { f ->
                state.swingScansBySymbol[f.symbol.uppercase(Locale.ENGLISH)]?.matches(tag) == true
            }
        }
    }
    val rows = remember(state.fundamentalResults, divBySymbol, state.vcpBySymbol, state.swingScansBySymbol, filter, selectedCapTier, selectedSetup, searchQuery) {
        val q = searchQuery.trim()
        state.fundamentalResults.filter { f ->
            val key = f.symbol.uppercase(Locale.ENGLISH)
            val tierOk = selectedCapTier == null || f.capTier == selectedCapTier
            val d = divBySymbol[key]
            val vcp = state.vcpBySymbol[key]
            val scan = state.swingScansBySymbol[key]
            val statusOk = when (filter) {
                LionFilter.ALL -> true
                LionFilter.FUND_PASS -> f.overallStatus == FilterStatus.PASS
                LionFilter.DIV_PASS -> d?.overallStatus == FilterStatus.PASS
                LionFilter.VCP_FORMING -> vcp != null && vcp.stage != VcpStage.INSUFFICIENT_DATA && vcp.score >= 55
                LionFilter.VCP_READY -> vcp != null && vcp.stage == VcpStage.VCP_READY && vcp.score >= 75
                LionFilter.UNKNOWN -> f.overallStatus == FilterStatus.UNKNOWN || d?.overallStatus == FilterStatus.UNKNOWN
            }
            val setupOk = activeSelectedSetup == null || scan?.matches(activeSelectedSetup) == true
            val queryOk = q.isEmpty() ||
                f.symbol.contains(q, ignoreCase = true) ||
                f.companyName.contains(q, ignoreCase = true) ||
                f.sector.contains(q, ignoreCase = true) ||
                (scan?.matchedResults?.any { it.tag.shortLabel.contains(q, ignoreCase = true) } == true)
            tierOk && statusOk && setupOk && queryOk
        }
    }
    val filteredOpen = remember(state.lionOpenEntries, selectedCapTier, searchQuery) {
        val q = searchQuery.trim()
        state.lionOpenEntries.filter {
            (selectedCapTier == null || it.capTier == selectedCapTier) &&
                (q.isEmpty() || it.symbol.contains(q, ignoreCase = true) || it.companyName.contains(q, ignoreCase = true) || it.thesisNote.contains(q, ignoreCase = true))
        }
    }
    val filteredJournal = remember(state.lionJournalEntries, selectedCapTier, searchQuery) {
        val q = searchQuery.trim()
        state.lionJournalEntries.filter {
            (selectedCapTier == null || it.capTier == selectedCapTier) &&
                (q.isEmpty() || it.symbol.contains(q, ignoreCase = true) || it.companyName.contains(q, ignoreCase = true) || it.thesisNote.contains(q, ignoreCase = true))
        }
    }

    val subTabItems = remember(
        rows.size,
        filteredOpen.size,
        filteredJournal.size,
        state.lionPerformance.totalClosed
    ) {
        PatternSetupsSubTab.entries.map { tab ->
            SignalSubTabItem(
                key = tab.name,
                label = tab.label,
                count = when (tab) {
                    PatternSetupsSubTab.SIGNALS -> rows.size
                    PatternSetupsSubTab.OPEN -> filteredOpen.size
                    PatternSetupsSubTab.TIERS -> CapTier.entries.size
                    PatternSetupsSubTab.JOURNAL -> filteredJournal.size
                    PatternSetupsSubTab.PERFORMANCE -> if (state.lionPerformance.totalClosed > 0) state.lionPerformance.totalClosed else null
                },
                testTag = "lion_stocks_subtab_${tab.name.lowercase(Locale.ENGLISH)}"
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SignalSubTabBar(
            items = subTabItems,
            selectedIndex = activeSubTab.ordinal,
            onSelect = { idx -> activeSubTab = PatternSetupsSubTab.entries[idx] },
            modifier = Modifier.testTag("lion_stocks_subtabs_bar")
        )

        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            UnifiedFilterSearchBar(
                searchQuery = searchQuery,
                onSearchChange = { searchQuery = it },
                instrumentOptions = instrumentOptions,
                selectedInstrument = selectedInstrumentLabel,
                onSelectInstrument = { opt ->
                    selectedCapTier = CapTier.entries.firstOrNull { it.label == opt }
                },
                screenerOptions = screenerOptions,
                selectedScreener = selectedScreenerLabel,
                onSelectScreener = { opt ->
                    val matchedSetup = SwingSetupTag.entries.firstOrNull { it.shortLabel == opt }
                    val matchedFilter = LionFilter.entries.firstOrNull { it.label == opt }
                    when {
                        opt == "All Filters" -> {
                            filter = LionFilter.ALL
                            selectedSetup = null
                        }
                        matchedSetup != null -> {
                            selectedSetup = matchedSetup
                            filter = LionFilter.ALL
                        }
                        matchedFilter != null -> {
                            filter = matchedFilter
                            selectedSetup = null
                        }
                    }
                },
                searchPlaceholder = "Search Lion stock, sector, setup…",
                testTagPrefix = "lion"
            )
        }

        state.statusMessage?.let { msg ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { screenerViewModel.consumeStatusMessage() }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Dismiss message", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        when (activeSubTab) {
            PatternSetupsSubTab.OPEN -> LionOpenSubTab(
                entries = filteredOpen,
                quotesBySymbol = quotesBySymbol,
                currentPricesBySymbol = currentPricesBySymbol,
                contentPadding = contentPadding,
                onMarkTriggered = { entry, px -> screenerViewModel.markLionTriggered(entry.id, px) },
                onRequestTrailUpdate = { trailTarget = it },
                onRequestClose = { closingTarget = it },
                onDelete = { screenerViewModel.deleteLionResearch(it) },
                modifier = Modifier.weight(1f)
            )

            PatternSetupsSubTab.TIERS -> LionTiersSubTab(
                fundamentalResults = state.fundamentalResults,
                dividendResults = state.dividendResults,
                openEntries = state.lionOpenEntries,
                journalEntries = state.lionJournalEntries,
                config = state.config.fundamentals,
                selectedCapTier = selectedCapTier,
                contentPadding = contentPadding,
                onSelectTier = { tier ->
                    selectedCapTier = if (selectedCapTier == tier) null else tier
                    activeSubTab = PatternSetupsSubTab.SIGNALS
                },
                modifier = Modifier.weight(1f)
            )

            PatternSetupsSubTab.JOURNAL -> LionJournalSubTab(
                entries = filteredJournal,
                quotesBySymbol = quotesBySymbol,
                contentPadding = contentPadding,
                onDelete = { screenerViewModel.deleteLionResearch(it) },
                modifier = Modifier.weight(1f)
            )

            PatternSetupsSubTab.PERFORMANCE -> LionPerformanceSubTab(
                summary = state.lionPerformance,
                contentPadding = contentPadding,
                modifier = Modifier.weight(1f)
            )

            PatternSetupsSubTab.SIGNALS -> {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("lion_stocks_signals_list"),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "lion_header") {
                        var filtersExpanded by rememberSaveable { mutableStateOf(false) }
                        val chevronRotation by animateFloatAsState(
                            targetValue = if (filtersExpanded) 180f else 0f,
                            label = "lion_accordion_chevron"
                        )
                        val activeSummary = remember(
                            selectedCapTier,
                            state.selectedHorizon,
                            state.selectedDividendPreset,
                            filter,
                            selectedSetup
                        ) {
                            buildList {
                                add(selectedCapTier?.label ?: "All Caps")
                                add(state.selectedHorizon.shortLabel)
                                add(state.selectedDividendPreset.label)
                                add(filter.label)
                                selectedSetup?.let { add(it.shortLabel) }
                            }.joinToString(" · ")
                        }

                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { filtersExpanded = !filtersExpanded }
                                        .testTag("lion_filters_accordion_toggle"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Lock,
                                            contentDescription = "Read-only research",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "Lion Stocks (Read-Only)",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (!filtersExpanded) {
                                                Text(
                                                    text = activeSummary,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    IconButton(
                                        onClick = { screenerViewModel.reloadAll() },
                                        modifier = Modifier.testTag("lion_stocks_refresh_button")
                                    ) {
                                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh Lion Stocks")
                                    }
                                    IconButton(
                                        onClick = { filtersExpanded = !filtersExpanded },
                                        modifier = Modifier.testTag("lion_filters_accordion_chevron")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ExpandMore,
                                            contentDescription = if (filtersExpanded) "Collapse filters" else "Expand filters",
                                            modifier = Modifier.rotate(chevronRotation)
                                        )
                                    }
                                }

                                AnimatedVisibility(visible = filtersExpanded) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            "${state.feedModeLabel} • Read-only research watch only. Never auto-arms signals, paper trades, or alerts.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )

                                        Text(
                                            "Cap Tier",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row(
                                            modifier = Modifier
                                                .horizontalScroll(rememberScrollState())
                                                .testTag("lion_cap_tier_filter_row"),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            FilterChip(
                                                selected = selectedCapTier == null,
                                                onClick = { selectedCapTier = null },
                                                label = { Text("All Caps (${state.fundamentalResults.size})") },
                                                modifier = Modifier.testTag("lion_cap_filter_all")
                                            )
                                            CapTier.entries.forEach { tier ->
                                                val count = tierCounts[tier] ?: 0
                                                FilterChip(
                                                    selected = selectedCapTier == tier,
                                                    onClick = { selectedCapTier = if (selectedCapTier == tier) null else tier },
                                                    label = { Text("${tier.label} ($count)") },
                                                    modifier = Modifier.testTag("lion_cap_filter_${tier.name.lowercase(Locale.ENGLISH)}")
                                                )
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "Mode / Horizon",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                "${state.selectedHorizon.fullLabel} • ${state.selectedHorizon.bucket.label}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .horizontalScroll(rememberScrollState())
                                                .testTag("lion_horizon_filter_row"),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            InvestmentHorizon.entries.forEach { horizon ->
                                                FilterChip(
                                                    selected = state.selectedHorizon == horizon,
                                                    onClick = { screenerViewModel.selectHorizon(horizon) },
                                                    label = { Text(horizon.shortLabel) },
                                                    modifier = Modifier.testTag("lion_horizon_${horizon.name.lowercase(Locale.ENGLISH)}")
                                                )
                                            }
                                        }
                                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface) {
                                            Text(
                                                state.selectedHorizon.bucket.guidance,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                            )
                                        }

                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            DividendPreset.entries.forEach { preset ->
                                                FilterChip(
                                                    selected = state.selectedDividendPreset == preset,
                                                    onClick = { screenerViewModel.selectDividendPreset(preset) },
                                                    label = { Text(preset.label) }
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = onOpenResearchScreener,
                                                modifier = Modifier.testTag("open_full_screener_button")
                                            ) {
                                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Open Screener")
                                                Spacer(Modifier.width(4.dp))
                                                Text("Open Screener")
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            LionFilter.entries.forEach { f ->
                                                FilterChip(
                                                    selected = filter == f,
                                                    onClick = { filter = f },
                                                    label = { Text(f.label) }
                                                )
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "Swing Scanners (Read-Only)",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                if (state.hasBenchmarkRs) "RS vs Nifty 50" else "RS pending / offline",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .horizontalScroll(rememberScrollState())
                                                .testTag("lion_swing_scanner_filter_row"),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            FilterChip(
                                                selected = selectedSetup == null,
                                                onClick = { selectedSetup = null },
                                                label = { Text("All Setups") },
                                                modifier = Modifier.testTag("lion_setup_all")
                                            )
                                            SwingSetupTag.entries.forEach { tag ->
                                                val count = setupCounts[tag] ?: 0
                                                FilterChip(
                                                    selected = selectedSetup == tag,
                                                    onClick = { selectedSetup = if (selectedSetup == tag) null else tag },
                                                    label = { Text("${tag.shortLabel} ($count)") },
                                                    modifier = Modifier.testTag("lion_setup_${tag.name.lowercase(Locale.ENGLISH)}")
                                                )
                                            }
                                        }
                                        selectedSetup?.let { activeTag ->
                                            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface) {
                                                Text(
                                                    "${activeTag.label}: ${activeTag.description}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (state.isLoading) {
                        item(key = "lion_loading") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalArrangement = Arrangement.Center
                            ) { CircularProgressIndicator() }
                        }
                    } else if (rows.isEmpty()) {
                        item(key = "lion_empty") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "No Lion Stocks match this cap tier / status filter. Try \"All Caps\" or import CSVs inside Screener (Research Only).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    } else {
                        items(rows, key = { it.symbol }) { fund ->
                            val symbolKey = fund.symbol.uppercase(Locale.ENGLISH)
                            val div = divBySymbol[symbolKey]
                            val vcp = state.vcpBySymbol[symbolKey]
                            val livePx = currentPricesBySymbol[symbolKey]
                            val isTrackedOpen = state.lionOpenEntries.any {
                                it.symbol.equals(fund.symbol, ignoreCase = true)
                            }
                            val matchedSetups = state.swingScansBySymbol[symbolKey]?.matchedResults.orEmpty()
                            val entry = livePx ?: 0.0
                            val risk = (entry * 0.07).coerceAtLeast(0.0)
                            val sl = (entry - risk).coerceAtLeast(0.0)
                            val t1 = entry + risk * 1.5
                            val t2 = entry + risk * 2.5
                            val t3 = entry + risk * 3.5
                            val badges = buildList {
                                add(("Fund: ${fund.overallStatus.label}") to (fund.overallStatus == FilterStatus.PASS))
                                div?.let {
                                    add(("Div: ${it.overallStatus.label}") to (it.overallStatus == FilterStatus.PASS))
                                    it.regularDividend12mYieldPct?.let { y ->
                                        add(("Yield ${ScreenerFormatters.formatPercent(y)} · ${it.consecutiveDividendYears}y") to (y >= 1.5))
                                    }
                                }
                                vcp?.let {
                                    add(("VCP ${it.score} · ${it.stage.label}") to (it.stage == VcpStage.VCP_READY || it.score >= 55))
                                }
                                matchedSetups.forEach { res ->
                                    add(res.tag.shortLabel to true)
                                }
                            }
                            val summaryParts = buildList {
                                add("${fund.companyName} · ${fund.source}")
                                add("${fund.passCount} pass / ${fund.failCount} fail / ${fund.unknownCount} unk")
                                div?.specialDividend12mDps?.takeIf { it > 0.0 }?.let {
                                    add("Excl. special div ${ScreenerFormatters.formatInrPrice(it)}")
                                }
                                div?.manualRiskNote?.takeIf { it.isNotBlank() }?.let {
                                    add("Note: $it")
                                }
                            }
                            val statusText = when {
                                isTrackedOpen -> "TRACKED · OPEN"
                                fund.overallStatus == FilterStatus.PASS && vcp?.stage == VcpStage.VCP_READY -> "READY · PASS"
                                fund.overallStatus == FilterStatus.PASS -> "WATCH · PASS"
                                fund.overallStatus == FilterStatus.FAIL -> "WATCH · FAIL"
                                else -> "NEEDS CSV"
                            }
                            val cardData = UnifiedSignalCardData(
                                id = "lion_${fund.symbol}",
                                symbol = fund.symbol,
                                marketBadge = fund.capTier.label + (fund.amfiRank?.let { " #$it" }.orEmpty()),
                                isLong = true,
                                tierLabel = fund.capTier.label,
                                scoreText = "Pass ${fund.passCount}/${fund.passCount + fund.failCount + fund.unknownCount}",
                                currencySymbol = "₹",
                                currentReturnPct = 0.0,
                                progressPct = if (fund.overallStatus == FilterStatus.PASS && vcp != null) vcp.score.toDouble() else 0.0,
                                entryPrice = entry,
                                origSl = sl,
                                trailSl = sl,
                                trailLabel = "Pos. SL (-7%)",
                                t1 = t1,
                                t2 = t2,
                                t3 = t3,
                                rrRatio = 1.5,
                                summaryLine = summaryParts.joinToString(" • "),
                                badgePills = badges,
                                armedIst = "Daily EOD",
                                triggeredIst = null,
                                slToCostIst = null,
                                closedIst = null,
                                validTillIst = "Positional (${state.selectedHorizon.shortLabel})",
                                statusLabel = statusText,
                                isTriggered = isTrackedOpen || (fund.overallStatus == FilterStatus.PASS && vcp?.stage == VcpStage.VCP_READY),
                                isTrailOrCost = isTrackedOpen,
                                isClosed = false,
                                screenerKey = fund.capTier.label
                            )
                            MmcStyleSignalCard(
                                data = cardData,
                                onOpenChart = { onOpenChart(fund.symbol, "1D") },
                                onTrade = { trackingTarget = fund },
                                tradeLabel = if (isTrackedOpen) "Tracked" else "Track"
                            )
                        }
                    }
                    item { Spacer(Modifier.height(12.dp)) }
                }
            }
        }
    }

    trackingTarget?.let { fund ->
        val currentPrice = currentPricesBySymbol[fund.symbol.uppercase(Locale.ENGLISH)]
        TrackLionThesisDialog(
            symbol = fund.symbol,
            companyName = fund.companyName,
            capTier = fund.capTier,
            defaultHorizon = state.selectedHorizon,
            defaultPrice = currentPrice,
            onConfirm = { horizon, initialStatus, entryPrice, stopLoss, target1, target2, target3, validDays, note ->
                screenerViewModel.trackLionResearch(
                    symbol = fund.symbol,
                    companyName = fund.companyName,
                    capTier = fund.capTier,
                    amfiRank = fund.amfiRank,
                    horizon = horizon,
                    entryPrice = entryPrice,
                    thesisNote = note,
                    stopLoss = stopLoss,
                    target1 = target1,
                    target2 = target2,
                    target3 = target3,
                    initialTrackingStatus = initialStatus,
                    validDaysOverride = validDays
                )
                trackingTarget = null
            },
            onDismiss = { trackingTarget = null }
        )
    }

    trailTarget?.let { entry ->
        UpdateLionTrailDialog(
            entry = entry,
            onConfirm = { trailSl, trailTargetPx, validDays ->
                screenerViewModel.updateLionTrail(
                    id = entry.id,
                    trailingStop = trailSl,
                    trailingTarget = trailTargetPx,
                    validDaysFromToday = validDays
                )
                trailTarget = null
            },
            onDismiss = { trailTarget = null }
        )
    }

    closingTarget?.let { entry ->
        val currentPrice = currentPricesBySymbol[entry.symbol.uppercase(Locale.ENGLISH)]
        CloseLionReviewDialog(
            entry = entry,
            defaultExitPrice = currentPrice,
            onConfirm = { exitPrice, outcome, closingNote ->
                screenerViewModel.closeLionResearch(
                    id = entry.id,
                    exitPrice = exitPrice,
                    outcome = outcome,
                    closingNote = closingNote
                )
                closingTarget = null
            },
            onDismiss = { closingTarget = null }
        )
    }
}
