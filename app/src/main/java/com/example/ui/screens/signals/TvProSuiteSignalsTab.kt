package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.example.domain.analysis.TvSuiteCategory
import com.example.domain.analysis.TvSuiteSignalItem
import com.example.domain.analysis.TvSuiteSource
import com.example.domain.analysis.VwapAssetGroup
import com.example.domain.model.Instrument
import com.example.domain.signal.SignalStopManager
import com.example.domain.signal.Timeframe
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SignalLifecycleMath
import com.example.ui.components.SignalLifecycleTimingRow
import com.example.ui.components.SignalProgressMath
import com.example.ui.components.SignalSectionEmptyState
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import com.example.ui.components.StopEntryTargetProgressSection
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TV_SUITE_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.of("Asia/Kolkata"))
private val TV_SUITE_TIMEFRAMES = listOf(Timeframe.M5, Timeframe.M15, Timeframe.H1, Timeframe.D1)

enum class TvSuiteDirectionFilter(val label: String) {
    ALL("All"),
    LONG("Long"),
    SHORT("Short")
}

data class TvSuiteSignalsTabState(
    val isScanning: Boolean = false,
    val timeframe: Timeframe = Timeframe.M15,
    val selectedCategory: TvSuiteCategory = TvSuiteCategory.ALL,
    val selectedSource: TvSuiteSource? = null,
    val selectedGroup: VwapAssetGroup? = null,
    val directionFilter: TvSuiteDirectionFilter = TvSuiteDirectionFilter.ALL,
    val highGradeOnly: Boolean = false,
    val searchQuery: String = "",
    val scannedInstrumentsCount: Int = 0,
    val items: List<TvSuiteSignalItem> = emptyList(),
    val lastScannedAtMillis: Long? = null
) {
    val activeSignalsCount: Int get() = items.size
}

@Composable
fun TvProSuiteSignalsTab(
    state: TvSuiteSignalsTabState,
    onSelectTimeframe: (Timeframe) -> Unit,
    onSelectCategory: (TvSuiteCategory) -> Unit,
    onSelectSource: (TvSuiteSource?) -> Unit,
    onSelectGroup: (VwapAssetGroup?) -> Unit,
    onSelectDirection: (TvSuiteDirectionFilter) -> Unit,
    onToggleHighGradeOnly: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onScanNow: () -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onTradeSignal: (TvSuiteSignalItem) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 24.dp),
    quotesBySymbol: Map<String, Instrument> = emptyMap()
) {
    val colors = LocalTradingColors.current
    var showSourceMenu by remember { mutableStateOf(false) }
    var sourceQuery by remember { mutableStateOf("") }

    val filteredItems = remember(
        state.items,
        state.selectedCategory,
        state.selectedSource,
        state.selectedGroup,
        state.directionFilter,
        state.highGradeOnly,
        state.searchQuery
    ) {
        val tokens = state.searchQuery.trim().lowercase(Locale.US)
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        state.items.filter { item ->
            val catOk = state.selectedCategory == TvSuiteCategory.ALL || item.category == state.selectedCategory
            val srcOk = state.selectedSource == null || item.source == state.selectedSource
            val grpOk = state.selectedGroup == null || item.assetGroup == state.selectedGroup
            val dirOk = when (state.directionFilter) {
                TvSuiteDirectionFilter.ALL -> true
                TvSuiteDirectionFilter.LONG -> item.isLong
                TvSuiteDirectionFilter.SHORT -> !item.isLong
            }
            val gradeOk = !state.highGradeOnly || item.isHighGrade
            val queryOk = if (tokens.isEmpty()) true else {
                val hay = "${item.symbol} ${item.displayName} ${item.source.displayName} ${item.source.shortLabel} " +
                    "${item.assetGroup.label} ${item.grade} ${item.badgeLine} ${item.summaryLine} ${item.dataTag.orEmpty()}"
                        .lowercase(Locale.US)
                tokens.all { hay.contains(it) }
            }
            catOk && srcOk && grpOk && dirOk && gradeOk && queryOk
        }
    }

    val top5Count = remember(state.items) { state.items.count { it.category == TvSuiteCategory.TOP_5 } }
    val shorts4Count = remember(state.items) { state.items.count { it.category == TvSuiteCategory.SHORTS_4 } }
    val flowCount = remember(state.items) { state.items.count { it.category == TvSuiteCategory.ORDERFLOW } }

    var activeSubTab by rememberSaveable { mutableStateOf(PatternSetupsSubTab.SIGNALS) }
    val subTabItems = remember(state.items.size) {
        PatternSetupsSubTab.entries.map { tab ->
            SignalSubTabItem(
                key = tab.name,
                label = tab.label,
                count = when (tab) {
                    PatternSetupsSubTab.SIGNALS -> state.items.size
                    PatternSetupsSubTab.OPEN -> 0
                    PatternSetupsSubTab.TIERS -> TvSuiteCategory.entries.count { it != TvSuiteCategory.ALL }
                    PatternSetupsSubTab.JOURNAL -> 0
                    PatternSetupsSubTab.PERFORMANCE -> null
                },
                testTag = "tv_suite_subtab_${tab.name.lowercase(Locale.US)}"
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SignalSubTabBar(
            items = subTabItems,
            selectedIndex = activeSubTab.ordinal,
            onSelect = { idx -> activeSubTab = PatternSetupsSubTab.entries[idx] },
            modifier = Modifier.testTag("tv_suite_subtabs_bar")
        )

        when (activeSubTab) {
            PatternSetupsSubTab.OPEN -> SignalSectionEmptyState(
                title = "No Open TV Suite Trades",
                message = "TV Suite scans live closed bars. Prepare an order from Signals to track it in Open Positions.",
                modifier = Modifier.fillMaxWidth().padding(24.dp).testTag("tv_suite_open_empty")
            )
            PatternSetupsSubTab.TIERS -> {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("tv_suite_tiers_list"),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(TvSuiteCategory.entries.filter { it != TvSuiteCategory.ALL }, key = { "tv_tier_${it.name}" }) { cat ->
                        val count = state.items.count { it.category == cat }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(cat.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                Text("$count active", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            PatternSetupsSubTab.JOURNAL -> SignalSectionEmptyState(
                title = "No TV Suite Journal Entries",
                message = "No closed TV Suite trades are logged yet. No metrics are fabricated.",
                modifier = Modifier.fillMaxWidth().padding(24.dp).testTag("tv_suite_journal_empty")
            )
            PatternSetupsSubTab.PERFORMANCE -> SignalSectionEmptyState(
                title = "No TV Suite Performance Data",
                message = "Win rate, R-multiple, and profit factor appear once closed TV Suite trades exist.",
                modifier = Modifier.fillMaxWidth().padding(24.dp).testTag("tv_suite_performance_empty")
            )
            PatternSetupsSubTab.SIGNALS -> {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("tv_suite_signals_list"),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Header + Scan button + breakdown counts
                    item(key = "tv_suite_header") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tv_suite_tab_header")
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
                        Row(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Radar,
                                contentDescription = null,
                                tint = colors.violet,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = "TV Suite Scanner (Top 5 • 4 Shorts • FP/VP)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val scannedTime = state.lastScannedAtMillis?.let {
                                    "Updated ${TV_SUITE_TIME_FMT.format(Instant.ofEpochMilli(it))} IST · ${state.scannedInstrumentsCount} syms"
                                } ?: "Tap Scan to evaluate closed bars across all 11 engines"
                                Text(
                                    text = scannedTime,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        TextButton(
                            onClick = onScanNow,
                            enabled = !state.isScanning,
                            modifier = Modifier.testTag("tv_suite_scan_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Scan TV Suite Signals",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.size(4.dp))
                            Text(if (state.isScanning) "Scanning" else "Scan")
                        }
                    }

                    if (state.isScanning) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        SuiteStatPill("Showing", "${filteredItems.size}", MaterialTheme.colorScheme.onSurface)
                        SuiteStatPill("Top 5", "$top5Count", colors.bullish)
                        SuiteStatPill("4 Shorts", "$shorts4Count", colors.amber)
                        SuiteStatPill("FP / VP", "$flowCount", colors.violet)
                    }
                }
            }
        }

        // Category + Searchable Indicator Dropdown + Filters + Symbol Search
        item(key = "tv_suite_filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TvSuiteCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = state.selectedCategory == cat,
                            onClick = { onSelectCategory(cat) },
                            label = { Text(cat.label) },
                            modifier = Modifier.testTag("tv_suite_cat_${cat.name.lowercase(Locale.US)}")
                        )
                    }

                    // Searchable Indicator Dropdown (matches PatternSetupsTab UX)
                    Box {
                        FilterChip(
                            selected = state.selectedSource != null,
                            onClick = { showSourceMenu = true },
                            label = { Text(state.selectedSource?.shortLabel ?: "All Indicators") },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = "Filter indicator",
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.testTag("tv_suite_source_filter_btn")
                        )
                        DropdownMenu(
                            expanded = showSourceMenu,
                            onDismissRequest = {
                                showSourceMenu = false
                                sourceQuery = ""
                            },
                            properties = PopupProperties(focusable = true),
                            modifier = Modifier
                                .widthIn(min = 260.dp, max = 320.dp)
                                .testTag("tv_suite_source_dropdown")
                        ) {
                            OutlinedTextField(
                                value = sourceQuery,
                                onValueChange = { sourceQuery = it },
                                placeholder = { Text("Search indicators...") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                trailingIcon = if (sourceQuery.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { sourceQuery = "" }) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                } else null,
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                                    .testTag("tv_suite_source_search_input")
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("All Indicators", fontWeight = FontWeight.SemiBold) },
                                onClick = {
                                    onSelectSource(null)
                                    showSourceMenu = false
                                    sourceQuery = ""
                                }
                            )
                            val tokens = sourceQuery.trim().lowercase(Locale.US)
                                .split(Regex("\\s+"))
                                .filter { it.isNotEmpty() }
                            val matchingSources = TvSuiteSource.entries.filter { src ->
                                if (tokens.isEmpty()) true else {
                                    val hay = "${src.shortLabel} ${src.displayName} ${src.subtitle} ${src.name}"
                                        .lowercase(Locale.US)
                                    tokens.all { hay.contains(it) }
                                }
                            }
                            if (matchingSources.isEmpty()) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "No matches — reset",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    },
                                    onClick = { sourceQuery = "" }
                                )
                            } else {
                                matchingSources.forEach { src ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(src.displayName, fontWeight = FontWeight.Medium)
                                                Text(
                                                    src.subtitle,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        },
                                        onClick = {
                                            onSelectSource(src)
                                            showSourceMenu = false
                                            sourceQuery = ""
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Timeframe + Grade + Direction row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TV_SUITE_TIMEFRAMES.forEach { tf ->
                        FilterChip(
                            selected = state.timeframe == tf,
                            onClick = { onSelectTimeframe(tf) },
                            label = { Text(tf.label) },
                            modifier = Modifier.testTag("tv_suite_tf_${tf.name.lowercase(Locale.US)}")
                        )
                    }
                    FilterChip(
                        selected = state.highGradeOnly,
                        onClick = onToggleHighGradeOnly,
                        label = { Text("A+/A Only") },
                        modifier = Modifier.testTag("tv_suite_high_grade_chip")
                    )
                    TvSuiteDirectionFilter.entries.forEach { dir ->
                        FilterChip(
                            selected = state.directionFilter == dir,
                            onClick = { onSelectDirection(dir) },
                            label = { Text(dir.label) },
                            modifier = Modifier.testTag("tv_suite_dir_${dir.name.lowercase(Locale.US)}")
                        )
                    }
                }

                // Market group row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = state.selectedGroup == null,
                        onClick = { onSelectGroup(null) },
                        label = { Text("All Markets") },
                        modifier = Modifier.testTag("tv_suite_group_all")
                    )
                    VwapAssetGroup.entries.forEach { grp ->
                        FilterChip(
                            selected = state.selectedGroup == grp,
                            onClick = { onSelectGroup(grp) },
                            label = { Text(grp.label) },
                            modifier = Modifier.testTag("tv_suite_group_${grp.key.lowercase(Locale.US)}")
                        )
                    }
                }

                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = { Text("Search symbol, Sniper, HalfTrend, IFVG, Sweep, EST...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = if (state.searchQuery.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { onSearchQueryChange("") },
                                modifier = Modifier.testTag("tv_suite_search_clear")
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tv_suite_search_input")
                )
            }
        }

        if (filteredItems.isEmpty() && !state.isScanning) {
            item(key = "tv_suite_empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EmptyStatePanel(
                        icon = Icons.Rounded.AutoGraph,
                        title = if (state.items.isEmpty()) "No TV Suite Signals Yet" else "No Matching Setups",
                        subtitle = if (state.items.isEmpty()) {
                            "Tap Scan to evaluate closed candles on ${state.timeframe.label} across Top 5 Indicators, Refined 4 Shorts, Footprint & Session VP."
                        } else {
                            "Try clearing filters or switching timeframe / market group."
                        }
                    )
                    if (state.items.isEmpty()) {
                        Button(
                            onClick = onScanNow,
                            enabled = !state.isScanning,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("tv_suite_empty_scan_btn")
                        ) {
                            Text("Scan Closed Bars")
                        }
                    }
                }
            }
        } else {
            items(filteredItems, key = { it.id }) { item ->
                TvSuiteSignalCard(
                    item = item,
                    liveInstrument = quotesBySymbol[item.symbol.uppercase(Locale.US)],
                    fallbackScannedAtMillis = state.lastScannedAtMillis,
                    onOpenChart = { onOpenChart(item.symbol, item.timeframe.name) },
                    onTrade = { onTradeSignal(item) }
                )
            }
        }
    }
            }
        }
    }
}

@Composable
private fun SuiteStatPill(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

@Composable
private fun TvSuiteSignalCard(
    item: TvSuiteSignalItem,
    liveInstrument: Instrument?,
    fallbackScannedAtMillis: Long?,
    onOpenChart: () -> Unit,
    onTrade: () -> Unit
) {
    val colors = LocalTradingColors.current
    val dirColor = if (item.isLong) colors.bullish else colors.bearish
    val dirContainer = if (item.isLong) colors.bullishContainer else colors.bearishContainer
    val liveLtpOrNull = liveInstrument?.ltp?.toDouble()?.takeIf { it > 0.0 }
    val liveLtp = liveLtpOrNull ?: item.entryPrice
    val armedAtMillis = item.signalTimestampMillis.takeIf { it > 0L }
        ?: fallbackScannedAtMillis
        ?: remember(item.id) { System.currentTimeMillis() }
    val levels = remember(item.entryPrice, item.stopLoss, item.target1, item.target2, item.target3, item.isLong) {
        SignalLifecycleMath.deriveTargets(
            entry = item.entryPrice,
            stop = item.stopLoss,
            target1 = item.target1,
            explicitT2 = item.target2,
            explicitT3 = item.target3,
            isLong = item.isLong
        )
    }
    val stopState = remember(item.id, item.entryPrice, item.stopLoss, levels.t1, item.isLong, liveLtpOrNull, armedAtMillis) {
        val nowEvalMs = System.currentTimeMillis()
        val seg = liveInstrument?.segment
        SignalStopManager.evaluateMonotonic(
            key = "tv_suite:${item.id}",
            entry = item.entryPrice,
            currentStop = item.stopLoss,
            initialStop = item.stopLoss,
            target1 = levels.t1,
            isLong = item.isLong,
            livePrice = liveLtpOrNull,
            nowMillis = nowEvalMs,
            armedAtMillis = armedAtMillis,
            canTrigger = seg != null && com.example.domain.engine.MarketClock.isExchangeOpenForSignals(
                segment = seg,
                nowMillis = nowEvalMs,
                instrumentType = liveInstrument.type
            )
        )
    }
    val progress = remember(item.entryPrice, stopState.effectiveStop, levels.t1, liveLtp, item.isLong) {
        SignalProgressMath.compute(
            entry = item.entryPrice,
            stop = stopState.effectiveStop,
            target = levels.t1,
            liveLtp = liveLtp,
            isLong = item.isLong
        )
    }
    val lifecycle = remember(stopState, levels.t3, liveLtp, item.isLong) {
        SignalLifecycleMath.evaluateLiveState(
            stopState = stopState,
            t3 = levels.t3,
            livePrice = liveLtp,
            isLong = item.isLong
        )
    }
    val closedAtMillis = remember(item.id, lifecycle.isClosed, stopState.triggeredAtMillis) {
        SignalStopManager.resolveClosedAt(
            key = "tv_suite:${item.id}",
            isClosed = lifecycle.isClosed,
            triggeredAtMillis = stopState.triggeredAtMillis
        )
    }
    val validTillText = remember(item.id, liveInstrument?.segment, stopState.effectiveStop, item.isLong) {
        com.example.ui.components.formatValidTillInstant(
            expiresAtMillis = null,
            segment = liveInstrument?.segment ?: com.example.domain.model.MarketSegment.NSE,
            stopPrice = stopState.effectiveStop,
            isLong = item.isLong
        )
    }
    val currency = item.assetGroup.currencySymbol

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (item.grade == "A+") dirColor.copy(alpha = 0.45f) else colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tv_suite_card_${item.symbol}")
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
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.symbol,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        SuiteBadge(item.source.shortLabel, colors.violet, colors.violetContainer)
                        item.dataTag?.let { tag ->
                            SuiteBadge(tag, colors.amber, colors.amberContainer)
                        }
                    }
                    Text(
                        text = "${item.assetGroup.label} · ${item.timeframe.label} · ${if (item.barsAgo == 0) "Fresh bar" else "${item.barsAgo}b ago"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SuiteBadge(
                        text = "${item.grade} ${item.score}",
                        fg = if (item.isHighGrade) dirColor else MaterialTheme.colorScheme.onSurface,
                        bg = if (item.isHighGrade) dirContainer else MaterialTheme.colorScheme.surfaceContainerHighest
                    )
                    SuiteBadge(
                        text = if (item.isLong) "▲ LONG" else "▼ SHORT",
                        fg = dirColor,
                        bg = dirContainer
                    )
                }
            }

            StopEntryTargetProgressSection(
                metrics = progress,
                stopText = "$currency${fmtSuitePrice(stopState.effectiveStop, item.tickSize)}",
                entryText = "$currency${fmtSuitePrice(item.entryPrice, item.tickSize)}",
                targetText = "$currency${fmtSuitePrice(levels.t1, item.tickSize)}",
                stopLabel = stopState.stopLabel("Stop"),
                entryLabel = "Entry",
                targetLabel = "Target",
                secondaryTargetsNote = SignalLifecycleMath.formatSecondaryTargetsNote(
                    levels = levels,
                    formatPrice = { "$currency${fmtSuitePrice(it, item.tickSize)}" },
                    originalStopText = if (stopState.hasStopMoved) "$currency${fmtSuitePrice(item.stopLoss, item.tickSize)}" else null,
                    extraSuffix = lifecycle.closedReason
                ),
                modifier = Modifier.testTag("tv_suite_progress_${item.symbol}")
            )

            Text(
                text = "${item.badgeLine} — ${item.summaryLine}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            SignalLifecycleTimingRow(
                timingLine = SignalStopManager.formatTimingLine(
                    armedAtMillis = armedAtMillis,
                    triggeredAtMillis = stopState.triggeredAtMillis,
                    breakEvenAtMillis = stopState.breakEvenAtMillis,
                    closedAtMillis = closedAtMillis,
                    validTillText = validTillText
                ),
                statusLabel = lifecycle.statusLabel,
                isClosed = lifecycle.isClosed,
                isTriggered = lifecycle.isTriggered,
                isTrailOrCost = lifecycle.isTrailOrCost,
                modifier = Modifier.testTag("tv_suite_lifecycle_${item.symbol}")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenChart,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("tv_suite_chart_btn_${item.symbol}")
                ) {
                    Text("Open Chart")
                }
                Button(
                    onClick = onTrade,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = dirColor,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("tv_suite_trade_btn_${item.symbol}")
                ) {
                    Text(if (item.isLong) "Paper Buy" else "Paper Sell", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SuiteBadge(text: String, fg: Color, bg: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = fg,
            maxLines = 1
        )
    }
}

private fun fmtSuitePrice(price: Double, tick: Double): String = when {
    tick < 0.001 -> String.format(Locale.US, "%.5f", price)
    tick < 0.01 -> String.format(Locale.US, "%.4f", price)
    else -> String.format(Locale.US, "%.2f", price)
}
