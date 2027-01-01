package com.example.ui.screens.signals

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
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
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.domain.screener.FundamentalScreenResult
import com.example.domain.screener.InvestmentHorizon
import com.example.domain.screener.LionResearchEntry
import com.example.domain.screener.ScreenerFormatters
import com.example.domain.screener.SwingSetupScan
import com.example.domain.screener.SwingSetupTag
import com.example.domain.screener.VcpEvaluation
import com.example.domain.screener.VcpStage
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import com.example.ui.components.resolveLiveInstrument
import com.example.ui.screens.screener.ResearchScreenerViewModel
import com.example.ui.theme.LocalTradingColors
import java.util.Locale
import kotlin.math.abs

private enum class SwingTabMode(val label: String) {
    SIGNALS("Signals"),
    OPEN("Open"),
    TIERS("Scans"),
    ROTATION("Rotation"),
    BACKTEST("Backtest"),
    PATTERN("Pattern"),
    JOURNAL("Journal"),
    PERFORMANCE("Performance")
}

private enum class SwingMatchFilter(val label: String) {
    MATCHED_ONLY("Matched Setups"),
    ALL_STOCKS("All Stocks")
}

/**
 * Strictly read-only "Swing Setups" tab inside Signals covering:
 * - 11 classic swing scanners (Darvas Box, Inside Box, VCP, Cup & Handle, Pocket Pivot,
 *   Tight Weeks, Multi-Yr BO, Near BO, RS New High, Trend Leader, Stage 2)
 * - Setups to Watch (closest-to-pivot queue)
 * - Momentum (0–99) & RS Rating (0–99), 1W/1M/3M/6M returns, EMA/DMA tags, Liquid filter
 * - Native Sector Rotation tab (RRG Canvas, Money Flow, Breadth, Returns Grid)
 * - Shared Open / Journal / Performance tracking UI (Armed, Trigger, Trail SL/Target, T1–T3, Valid Till)
 */
@Composable
internal fun SwingScannersSignalsTab(
    contentPadding: PaddingValues,
    onOpenResearchScreener: () -> Unit,
    modifier: Modifier = Modifier,
    quotesBySymbol: Map<String, Instrument> = emptyMap(),
    screenerViewModel: ResearchScreenerViewModel = hiltViewModel()
) {
    val state by screenerViewModel.uiState.collectAsStateWithLifecycle()
    val clipboardManager = LocalClipboardManager.current
    var copiedMsg by remember { mutableStateOf<String?>(null) }
    var activeSubTab by rememberSaveable { mutableStateOf(SwingTabMode.SIGNALS) }
    var matchFilter by rememberSaveable { mutableStateOf(SwingMatchFilter.MATCHED_ONLY) }
    var selectedCapTier by rememberSaveable { mutableStateOf<CapTier?>(null) }
    var selectedSetup by rememberSaveable { mutableStateOf<SwingSetupTag?>(null) }
    var minRsRating by rememberSaveable { mutableIntStateOf(0) }
    var liquidOnly by rememberSaveable { mutableStateOf(false) }
    var trackingTarget by remember { mutableStateOf<FundamentalScreenResult?>(null) }
    var trailTarget by remember { mutableStateOf<LionResearchEntry?>(null) }
    var closingTarget by remember { mutableStateOf<LionResearchEntry?>(null) }

    val near52wCount = remember(state.swingScansBySymbol) {
        state.swingScansBySymbol.values.count { it.near52wHigh }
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

    val setupCounts = remember(state.fundamentalResults, state.swingScansBySymbol, selectedCapTier, liquidOnly) {
        val scoped = state.fundamentalResults.filter { f ->
            val scan = state.swingScansBySymbol[f.symbol.uppercase(Locale.ENGLISH)]
            (selectedCapTier == null || f.capTier == selectedCapTier) && (!liquidOnly || scan?.isLiquid != false)
        }
        SwingSetupTag.entries.associateWith { tag ->
            scoped.count { f ->
                state.swingScansBySymbol[f.symbol.uppercase(Locale.ENGLISH)]?.matches(tag) == true
            }
        }
    }

    // Setups to Watch: closest-to-pivot stocks within 5% below or 1% above pivot
    val setupsToWatch = remember(state.fundamentalResults, state.swingScansBySymbol, liquidOnly) {
        state.fundamentalResults
            .mapNotNull { f ->
                val scan = state.swingScansBySymbol[f.symbol.uppercase(Locale.ENGLISH)] ?: return@mapNotNull null
                val dist = scan.pivotDistPct ?: return@mapNotNull null
                if (liquidOnly && !scan.isLiquid) return@mapNotNull null
                if (dist in -5.0..1.0) Triple(f, scan, abs(dist)) else null
            }
            .sortedBy { it.third }
            .take(6)
    }

    val rows = remember(
        state.fundamentalResults,
        state.swingScansBySymbol,
        matchFilter,
        selectedCapTier,
        selectedSetup,
        minRsRating,
        liquidOnly
    ) {
        state.fundamentalResults
            .filter { f ->
                val key = f.symbol.uppercase(Locale.ENGLISH)
                val scan = state.swingScansBySymbol[key]
                val tierOk = selectedCapTier == null || f.capTier == selectedCapTier
                val liqOk = !liquidOnly || scan?.isLiquid != false
                val rsOk = minRsRating <= 0 || (scan?.rsRating ?: 0) >= minRsRating
                val setupOk = when {
                    selectedSetup != null -> scan?.matches(selectedSetup!!) == true
                    matchFilter == SwingMatchFilter.MATCHED_ONLY -> scan?.matchedResults?.isNotEmpty() == true
                    else -> true
                }
                tierOk && liqOk && rsOk && setupOk
            }
            .sortedWith(
                compareByDescending<FundamentalScreenResult> {
                    state.swingScansBySymbol[it.symbol.uppercase(Locale.ENGLISH)]?.matchedResults?.size ?: 0
                }.thenByDescending {
                    state.swingScansBySymbol[it.symbol.uppercase(Locale.ENGLISH)]?.momentumScore ?: 0
                }.thenByDescending {
                    state.swingScansBySymbol[it.symbol.uppercase(Locale.ENGLISH)]?.vcp?.score ?: 0
                }.thenBy { it.symbol }
            )
    }

    val filteredOpen = remember(state.swingOpenEntries, selectedCapTier) {
        state.swingOpenEntries.filter { selectedCapTier == null || it.capTier == selectedCapTier }
    }
    val filteredJournal = remember(state.swingJournalEntries, selectedCapTier) {
        state.swingJournalEntries.filter { selectedCapTier == null || it.capTier == selectedCapTier }
    }

    val subTabItems = remember(
        rows.size,
        filteredOpen.size,
        state.sectorRotation.sectors.size,
        filteredJournal.size,
        state.swingPerformance.totalClosed
    ) {
        SwingTabMode.entries.map { tab ->
            SignalSubTabItem(
                key = tab.name,
                label = tab.label,
                count = when (tab) {
                    SwingTabMode.SIGNALS -> rows.size
                    SwingTabMode.OPEN -> filteredOpen.size
                    SwingTabMode.TIERS -> SwingSetupTag.entries.size
                    SwingTabMode.ROTATION -> state.sectorRotation.sectors.size.takeIf { it > 0 }
                    SwingTabMode.BACKTEST -> null
                    SwingTabMode.PATTERN -> null
                    SwingTabMode.JOURNAL -> filteredJournal.size
                    SwingTabMode.PERFORMANCE -> state.swingPerformance.totalClosed.takeIf { it > 0 }
                },
                testTag = "swing_scanners_subtab_${tab.name.lowercase(Locale.ENGLISH)}"
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SignalSubTabBar(
            items = subTabItems,
            selectedIndex = activeSubTab.ordinal,
            onSelect = { idx -> activeSubTab = SwingTabMode.entries[idx] },
            modifier = Modifier.testTag("swing_scanners_subtabs_bar")
        )

        // Live Signal Ticker Ribbon across sub-tabs
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .testTag("swing_ticker_ribbon"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TickerRibbonPill("Near 52w", near52wCount) {
                selectedSetup = SwingSetupTag.NEAR_BREAKOUT
                activeSubTab = SwingTabMode.SIGNALS
            }
            TickerRibbonPill("Near BO", setupCounts[SwingSetupTag.NEAR_BREAKOUT] ?: 0) {
                selectedSetup = SwingSetupTag.NEAR_BREAKOUT
                activeSubTab = SwingTabMode.SIGNALS
            }
            TickerRibbonPill("Darvas", setupCounts[SwingSetupTag.DARVAS_BOX_BREAKOUT] ?: 0) {
                selectedSetup = SwingSetupTag.DARVAS_BOX_BREAKOUT
                activeSubTab = SwingTabMode.SIGNALS
            }
            TickerRibbonPill("Pocket", setupCounts[SwingSetupTag.POCKET_PIVOT] ?: 0) {
                selectedSetup = SwingSetupTag.POCKET_PIVOT
                activeSubTab = SwingTabMode.SIGNALS
            }
            TickerRibbonPill("VCP", setupCounts[SwingSetupTag.VCP_SETUP] ?: 0) {
                selectedSetup = SwingSetupTag.VCP_SETUP
                activeSubTab = SwingTabMode.SIGNALS
            }
            TickerRibbonPill("Stage 2", setupCounts[SwingSetupTag.JUST_ENTERED_STAGE_2] ?: 0) {
                selectedSetup = SwingSetupTag.JUST_ENTERED_STAGE_2
                activeSubTab = SwingTabMode.SIGNALS
            }
        }

        val bannerMsg = copiedMsg ?: state.statusMessage
        bannerMsg?.let { msg ->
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
                    IconButton(onClick = {
                        copiedMsg = null
                        screenerViewModel.consumeStatusMessage()
                    }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Dismiss message", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        when (activeSubTab) {
            SwingTabMode.OPEN -> LionOpenSubTab(
                entries = filteredOpen,
                quotesBySymbol = quotesBySymbol,
                currentPricesBySymbol = currentPricesBySymbol,
                contentPadding = contentPadding,
                onMarkTriggered = { entry, px -> screenerViewModel.markSwingTriggered(entry.id, px) },
                onRequestTrailUpdate = { trailTarget = it },
                onRequestClose = { closingTarget = it },
                onDelete = { screenerViewModel.deleteSwingSignal(it) },
                modifier = Modifier.weight(1f)
            )

            SwingTabMode.TIERS -> SwingScannerTiersSubTab(
                fundamentalResults = state.fundamentalResults,
                scansBySymbol = state.swingScansBySymbol,
                openEntries = state.swingOpenEntries,
                journalEntries = state.swingJournalEntries,
                selectedSetup = selectedSetup,
                contentPadding = contentPadding,
                onSelectSetup = { tag ->
                    selectedSetup = if (selectedSetup == tag) null else tag
                    matchFilter = SwingMatchFilter.MATCHED_ONLY
                    activeSubTab = SwingTabMode.SIGNALS
                },
                modifier = Modifier.weight(1f)
            )

            SwingTabMode.ROTATION -> SectorRotationPane(
                snapshot = state.sectorRotation,
                contentPadding = contentPadding,
                modifier = Modifier.weight(1f)
            )

            SwingTabMode.BACKTEST -> StrategyBacktestPane(
                barsBySymbol = state.dailyBarsBySymbol,
                benchmarkBars = state.benchmarkBars,
                contentPadding = contentPadding,
                modifier = Modifier.weight(1f)
            )

            SwingTabMode.PATTERN -> PatternFinderPane(
                barsBySymbol = state.dailyBarsBySymbol,
                contentPadding = contentPadding,
                modifier = Modifier.weight(1f)
            )

            SwingTabMode.JOURNAL -> LionJournalSubTab(
                entries = filteredJournal,
                quotesBySymbol = quotesBySymbol,
                contentPadding = contentPadding,
                onDelete = { screenerViewModel.deleteSwingSignal(it) },
                modifier = Modifier.weight(1f)
            )

            SwingTabMode.PERFORMANCE -> LionPerformanceSubTab(
                summary = state.swingPerformance,
                contentPadding = contentPadding,
                modifier = Modifier.weight(1f)
            )

            SwingTabMode.SIGNALS -> {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("swing_scanners_signals_list"),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "swing_header") {
                        var filtersExpanded by rememberSaveable { mutableStateOf(false) }
                        val chevronRotation by animateFloatAsState(
                            targetValue = if (filtersExpanded) 180f else 0f,
                            label = "swing_accordion_chevron"
                        )
                        val activeSummary = remember(
                            selectedCapTier,
                            liquidOnly,
                            minRsRating,
                            state.swingSelectedHorizon,
                            selectedSetup,
                            matchFilter
                        ) {
                            buildList {
                                add(selectedCapTier?.label ?: "All Caps")
                                if (liquidOnly) add("Liquid")
                                if (minRsRating > 0) add("RS≥$minRsRating")
                                add(state.swingSelectedHorizon.shortLabel)
                                add(selectedSetup?.shortLabel ?: matchFilter.label)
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
                                        .testTag("swing_filters_accordion_toggle"),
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
                                            contentDescription = "Read-only swing signals",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "Swing Setups (Read-Only)",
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
                                        modifier = Modifier.testTag("swing_scanners_refresh_button")
                                    ) {
                                        Icon(Icons.Outlined.Refresh, contentDescription = "Refresh Swing Setups")
                                    }
                                    IconButton(
                                        onClick = { filtersExpanded = !filtersExpanded },
                                        modifier = Modifier.testTag("swing_filters_accordion_chevron")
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
                                            "${state.feedModeLabel} • ${if (state.hasBenchmarkRs) "RS vs Nifty 50" else "RS pending / offline"} • Isolated watch (no auto-orders).",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )

                                        // Cap Tier filter
                                        Row(
                                            modifier = Modifier
                                                .horizontalScroll(rememberScrollState())
                                                .testTag("swing_cap_tier_filter_row"),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            FilterChip(
                                                selected = selectedCapTier == null,
                                                onClick = { selectedCapTier = null },
                                                label = { Text("All Caps (${state.fundamentalResults.size})") }
                                            )
                                            CapTier.entries.forEach { tier ->
                                                FilterChip(
                                                    selected = selectedCapTier == tier,
                                                    onClick = { selectedCapTier = if (selectedCapTier == tier) null else tier },
                                                    label = { Text("${tier.label} (${tierCounts[tier] ?: 0})") }
                                                )
                                            }
                                        }

                                        // RS Rating + Liquid only filters
                                        Row(
                                            modifier = Modifier
                                                .horizontalScroll(rememberScrollState())
                                                .testTag("swing_rs_liquid_filter_row"),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            FilterChip(
                                                selected = liquidOnly,
                                                onClick = { liquidOnly = !liquidOnly },
                                                label = { Text("Liquid ≥ ₹1 Cr") },
                                                modifier = Modifier.testTag("swing_liquid_filter")
                                            )
                                            listOf(0 to "RS: Any", 70 to "RS ≥ 70", 80 to "RS ≥ 80", 85 to "RS ≥ 85", 90 to "RS ≥ 90").forEach { (valRs, lbl) ->
                                                FilterChip(
                                                    selected = minRsRating == valRs,
                                                    onClick = { minRsRating = valRs },
                                                    label = { Text(lbl) },
                                                    modifier = Modifier.testTag("swing_rs_min_$valRs")
                                                )
                                            }
                                        }

                                        // Mode / Horizon filter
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
                                                "${state.swingSelectedHorizon.fullLabel} • ${state.swingSelectedHorizon.bucket.label}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .horizontalScroll(rememberScrollState())
                                                .testTag("swing_horizon_filter_row"),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            InvestmentHorizon.entries.forEach { horizon ->
                                                FilterChip(
                                                    selected = state.swingSelectedHorizon == horizon,
                                                    onClick = { screenerViewModel.selectSwingHorizon(horizon) },
                                                    label = { Text(horizon.shortLabel) }
                                                )
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            SwingMatchFilter.entries.forEach { f ->
                                                FilterChip(
                                                    selected = matchFilter == f && selectedSetup == null,
                                                    onClick = {
                                                        matchFilter = f
                                                        selectedSetup = null
                                                    },
                                                    label = { Text(f.label) }
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val tvList = rows.joinToString(",") { "NSE:${it.symbol.uppercase(Locale.ENGLISH)}" }
                                                    if (tvList.isNotEmpty()) {
                                                        clipboardManager.setText(AnnotatedString(tvList))
                                                        copiedMsg = "Copied ${rows.size} symbols for TradingView"
                                                    } else {
                                                        copiedMsg = "No symbols to copy"
                                                    }
                                                },
                                                modifier = Modifier.testTag("swing_copy_tv_button")
                                            ) {
                                                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy to TradingView", modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("TradingView")
                                            }
                                            OutlinedButton(
                                                onClick = onOpenResearchScreener,
                                                modifier = Modifier.testTag("swing_open_screener_button")
                                            ) {
                                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = "Open Screener")
                                                Spacer(Modifier.width(4.dp))
                                                Text("Open Screener")
                                            }
                                        }

                                        Text(
                                            "${SwingSetupTag.entries.size} Swing Scanners",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row(
                                            modifier = Modifier
                                                .horizontalScroll(rememberScrollState())
                                                .testTag("swing_tab_scanner_filter_row"),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            FilterChip(
                                                selected = selectedSetup == null,
                                                onClick = { selectedSetup = null },
                                                label = { Text("All Setups") }
                                            )
                                            SwingSetupTag.entries.forEach { tag ->
                                                val count = setupCounts[tag] ?: 0
                                                FilterChip(
                                                    selected = selectedSetup == tag,
                                                    onClick = { selectedSetup = if (selectedSetup == tag) null else tag },
                                                    label = { Text("${tag.shortLabel} ($count)") },
                                                    modifier = Modifier.testTag("swing_tab_setup_${tag.name.lowercase(Locale.ENGLISH)}")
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

                    // Top Themes composite score strip (avg RS + Breadth + Persist)
                    if (state.sectorRotation.topThemes.isNotEmpty() && selectedSetup == null) {
                        item(key = "top_themes_strip") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "Top Themes (RS + Breadth + Persist)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    modifier = Modifier
                                        .horizontalScroll(rememberScrollState())
                                        .testTag("top_themes_row"),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    state.sectorRotation.topThemes.forEachIndexed { idx, theme ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                            modifier = Modifier.clickable { activeSubTab = SwingTabMode.ROTATION }
                                        ) {
                                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                                Text(
                                                    "#${idx + 1} ${theme.sector}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    "Score ${theme.compositeScore} • RS ${theme.rsScore}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                Text(
                                                    "Breadth ${theme.breadthPct(50)}% • Persist ${theme.persistPct}%",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Setups to Watch strip (closest to pivot first)
                    if (setupsToWatch.isNotEmpty() && selectedSetup == null) {
                        item(key = "setups_to_watch") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "Setups to Watch (closest to pivot)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    modifier = Modifier
                                        .horizontalScroll(rememberScrollState())
                                        .testTag("setups_to_watch_row"),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    setupsToWatch.forEach { (fund, scan, absDist) ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                            modifier = Modifier.clickable { trackingTarget = fund }
                                        ) {
                                            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                                Text(fund.symbol, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                                Text(
                                                    "${scan.pivotLabel} · ${String.format(Locale.ENGLISH, "%.1f%%", absDist)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                scan.rsRating?.let { rs ->
                                                    Text("RS $rs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (state.isLoading) {
                        item(key = "swing_loading") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(24.dp),
                                horizontalArrangement = Arrangement.Center
                            ) { CircularProgressIndicator() }
                        }
                    } else if (rows.isEmpty()) {
                        item(key = "swing_empty") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (matchFilter == SwingMatchFilter.MATCHED_ONLY && selectedSetup == null) {
                                        "No stocks currently trigger any of the ${SwingSetupTag.entries.size} swing scanners (or daily bars are offline). Tap \"All Stocks\" to review Momentum, RS, and status honestly."
                                    } else {
                                        "No stocks match this scanner / RS / cap tier filter."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    } else {
                        items(rows, key = { it.symbol }) { fund ->
                            val symbolKey = fund.symbol.uppercase(Locale.ENGLISH)
                            val scan = state.swingScansBySymbol[symbolKey]
                            val vcp = scan?.vcp
                            val livePx = currentPricesBySymbol[symbolKey]
                            val isTrackedOpen = state.swingOpenEntries.any {
                                it.symbol.equals(fund.symbol, ignoreCase = true)
                            }
                            SwingSignalCard(
                                fund = fund,
                                scan = scan,
                                vcp = vcp,
                                livePx = livePx,
                                isTrackedOpen = isTrackedOpen,
                                horizonLabel = state.swingSelectedHorizon.shortLabel,
                                onTrack = { trackingTarget = fund }
                            )
                        }
                    }
                    item { Spacer(Modifier.height(12.dp)) }
                }
            }
        }
    }

    trackingTarget?.let { fund ->
        val symbolKey = fund.symbol.uppercase(Locale.ENGLISH)
        val scan = state.swingScansBySymbol[symbolKey]
        val currentPrice = currentPricesBySymbol[symbolKey]
        val defaultNote = remember(fund.symbol, scan) {
            if (scan == null) ""
            else buildString {
                val labels = scan.matchedResults.joinToString(", ") { it.tag.shortLabel }
                if (labels.isNotBlank()) append("Setups: $labels")
                scan.momentumScore?.let {
                    if (isNotEmpty()) append(" • ")
                    append("Mom $it")
                }
                scan.rsRating?.let {
                    if (isNotEmpty()) append(" • ")
                    append("RS $it")
                }
                scan.pivotPrice?.let { pivot ->
                    if (isNotEmpty()) append(" • ")
                    append("Pivot ${ScreenerFormatters.formatInrPrice(pivot)}")
                }
            }
        }
        TrackLionThesisDialog(
            symbol = fund.symbol,
            companyName = fund.companyName,
            capTier = fund.capTier,
            defaultHorizon = state.swingSelectedHorizon,
            defaultPrice = currentPrice ?: scan?.pivotPrice,
            defaultThesisNote = defaultNote,
            dialogTitle = "Track ${fund.symbol} Swing Signal",
            onConfirm = { horizon, initialStatus, entryPrice, stopLoss, target1, target2, target3, validDays, note ->
                screenerViewModel.trackSwingSignal(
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
                screenerViewModel.updateSwingTrail(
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
                screenerViewModel.closeSwingSignal(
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

@Composable
private fun SwingSignalCard(
    fund: FundamentalScreenResult,
    scan: SwingSetupScan?,
    vcp: VcpEvaluation?,
    livePx: Double?,
    isTrackedOpen: Boolean,
    horizonLabel: String,
    onTrack: () -> Unit
) {
    val colors = LocalTradingColors.current
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${fund.symbol} • ${fund.capTier.label}" + (fund.amfiRank?.let { " (#$it)" }.orEmpty()),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${fund.companyName} • ${fund.sector}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    scan?.momentumScore?.let { mom ->
                        ScorePill("M $mom", mom)
                    }
                    scan?.rsRating?.let { rs ->
                        ScorePill("RS $rs", rs)
                    }
                    Text(
                        text = livePx?.let(ScreenerFormatters::formatInrPrice) ?: "—",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // 1W / 1M / 3M / 6M returns strip
            scan?.returns?.let { r ->
                if (r.w1Pct != null || r.m1Pct != null || r.m3Pct != null || r.m6Pct != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ReturnMini("1W", r.w1Pct)
                        ReturnMini("1M", r.m1Pct)
                        ReturnMini("3M", r.m3Pct)
                        ReturnMini("6M", r.m6Pct)
                    }
                }
            }

            if (vcp != null) {
                val (bg, fg) = when (vcp.stage) {
                    VcpStage.VCP_READY -> colors.bullishContainer to colors.bullish
                    VcpStage.FORMING -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                    VcpStage.WATCH -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                    VcpStage.NO_PATTERN, VcpStage.INSUFFICIENT_DATA ->
                        MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
                }
                val label = if (vcp.stage == VcpStage.INSUFFICIENT_DATA) {
                    "VCP: ${vcp.stage.label}"
                } else {
                    "VCP ${vcp.score} · ${vcp.stage.label}"
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = fg,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        vcp.summaryLine,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Combined matched setup pills + technical status tags
            val matched = scan?.matchedResults.orEmpty()
            val statusTags = scan?.statusTags.orEmpty()
            if (matched.isNotEmpty() || statusTags.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    matched.forEach { res ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                res.tag.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    statusTags.forEach { tag ->
                        val isAlert = tag == "Below 21 EMA" || tag == "Extended"
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isAlert) colors.bearishContainer else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                tag,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isAlert) colors.bearish else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            if (matched.isNotEmpty()) {
                val extraMeta = buildString {
                    scan?.cupHandleMeta?.takeIf { scan.matches(SwingSetupTag.CUP_WITH_HANDLE) }?.let { c ->
                        append("C&H ${c.matchScore}% · Cup ${String.format(Locale.ENGLISH, "%.1f%%", c.cupDepthPct)} · Handle ${String.format(Locale.ENGLISH, "%.1f%%", c.handleDepthPct)}")
                    }
                    scan?.darvasMeta?.takeIf { scan.matches(SwingSetupTag.DARVAS_BOX_BREAKOUT) }?.let { d ->
                        if (isNotEmpty()) append(" • ")
                        append("Box ${String.format(Locale.ENGLISH, "%.1f%%", d.boxHeightPct)} tall")
                    }
                }
                Text(
                    if (extraMeta.isNotEmpty()) extraMeta else matched.first().detail,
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
                Text(
                    "${matched.size}/${SwingSetupTag.entries.size} scanners matched",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onTrack,
                    modifier = Modifier.testTag("swing_track_btn_${fund.symbol}")
                ) {
                    Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (isTrackedOpen) "Track Again ($horizonLabel)" else "Track Signal ($horizonLabel)",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun TickerRibbonPill(label: String, count: Int, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "$count",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun ScorePill(text: String, score: Int) {
    val colors = LocalTradingColors.current
    val (bg, fg) = when {
        score >= 80 -> colors.bullishContainer to colors.bullish
        score >= 55 -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun ReturnMini(label: String, pct: Double?) {
    val colors = LocalTradingColors.current
    val fg = when {
        pct == null -> MaterialTheme.colorScheme.onSurfaceVariant
        pct >= 0.0 -> colors.bullish
        else -> colors.bearish
    }
    val txt = pct?.let {
        val sign = if (it >= 0.0) "+" else ""
        "$sign${String.format(Locale.ENGLISH, "%.0f%%", it)}"
    } ?: "—"
    Text(
        "$label $txt",
        style = MaterialTheme.typography.labelSmall,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        color = fg
    )
}

@Composable
private fun SwingScannerTiersSubTab(
    fundamentalResults: List<FundamentalScreenResult>,
    scansBySymbol: Map<String, SwingSetupScan>,
    openEntries: List<LionResearchEntry>,
    journalEntries: List<LionResearchEntry>,
    selectedSetup: SwingSetupTag?,
    contentPadding: PaddingValues,
    onSelectSetup: (SwingSetupTag) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("swing_tiers_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "swing_tiers_header") {
            Text(
                "${SwingSetupTag.entries.size} Swing Scanners — tap any scanner to filter Signals",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        items(SwingSetupTag.entries, key = { it.name }) { tag ->
            val matchCount = fundamentalResults.count {
                scansBySymbol[it.symbol.uppercase(Locale.ENGLISH)]?.matches(tag) == true
            }
            val openCount = openEntries.count { it.thesisNote.contains(tag.shortLabel, ignoreCase = true) }
            val closedCount = journalEntries.count { it.thesisNote.contains(tag.shortLabel, ignoreCase = true) }
            val isSelected = selectedSetup == tag
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    }
                ),
                border = BorderStroke(
                    1.dp,
                    if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectSetup(tag) }
                    .testTag("swing_tier_card_${tag.name.lowercase(Locale.ENGLISH)}")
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
                            tag.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                "$matchCount matched",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        tag.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Open watches: $openCount • Closed journal: $closedCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}
