package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import com.example.data.score.OptionScoreService
import com.example.domain.model.Instrument
import com.example.domain.options.OptionChainEligibility
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.TradeSide
import com.example.domain.score.ChainConfluenceEvaluator
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import com.example.domain.signal.MtfConfluenceResult
import com.example.domain.signal.SignalStopManager
import com.example.domain.strategy.AutoPaperTradeConfig
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.SignalLivePriceHeader
import com.example.ui.components.SignalProgressMath
import com.example.ui.components.SignalThesisPanel
import com.example.ui.components.StopEntryTargetProgressSection
import com.example.ui.components.formatSignalCurrencyPrice
import com.example.ui.components.formatValidTillInstant
import com.example.ui.components.resolveLiveInstrument
import com.example.ui.screens.setups.ChainConfluenceBanner
import com.example.ui.theme.LocalTradingColors
import java.util.Locale

@Composable
fun PatternSetupsTab(
    setups: List<PatternSignal>,
    selectedFilter: PatternType?,
    feedSkippedReason: String?,
    isScanning: Boolean,
    quotesBySymbol: Map<String, Instrument>,
    trackerState: PatternSetupsTrackerUiState,
    onSelectSubTab: (PatternSetupsSubTab) -> Unit,
    onSelectFilter: (PatternType?) -> Unit,
    onScanClosedBars: () -> Unit,
    onPrepareOrder: (PatternSignal, Boolean) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    modifier: Modifier = Modifier,
    mtfConfluenceByKey: Map<String, MtfConfluenceResult> = emptyMap(),
    quickRiskQtyByKey: Map<String, Int> = emptyMap(),
    strictMtfConfluence: Boolean = false,
    onToggleStrictMtf: (Boolean) -> Unit = {},
    autoPaperTradeConfig: AutoPaperTradeConfig = AutoPaperTradeConfig.DEFAULT,
    autoTradeStatus: String? = null,
    onOpenAutoTradeSettings: () -> Unit = {},
    onQuickRiskOrder: (PatternSignal) -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(bottom = 24.dp),
    headerContent: LazyListScope.() -> Unit = {}
) {
    val tradingColors = LocalTradingColors.current
    var activeSubTab by remember { mutableStateOf(trackerState.selectedSubTab) }
    LaunchedEffect(trackerState.selectedSubTab) { activeSubTab = trackerState.selectedSubTab }
    val subTabItems = remember(setups.size, trackerState.open.size, trackerState.journal.size) {
        PatternSetupsSubTab.entries.map { subTab ->
            val count = when (subTab) {
                PatternSetupsSubTab.SIGNALS -> setups.size
                PatternSetupsSubTab.OPEN -> trackerState.open.size
                PatternSetupsSubTab.TIERS -> null
                PatternSetupsSubTab.JOURNAL -> trackerState.journal.size
                PatternSetupsSubTab.PERFORMANCE -> null
            }
            SignalSubTabItem(
                key = subTab.name,
                label = subTab.label,
                count = count,
                testTag = "pattern_subtab_${subTab.name.lowercase(Locale.US)}"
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
            modifier = Modifier.testTag("pattern_setups_subtabs")
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("pattern_setups_list"),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            headerContent()

        // Advisory-only notice + manual closed-bar scan trigger
        item(key = "pattern_setups_advisory") {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pattern_setups_advisory_banner")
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
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "Closed-Bar Setups (KL • CZC • Block • OTE Fib 5m)",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = feedSkippedReason
                                    ?: "Advisory only — opens pre-filled Order Ticket, never auto-submits.",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (feedSkippedReason != null) {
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
                        onClick = onScanClosedBars,
                        enabled = !isScanning,
                        modifier = Modifier.testTag("pattern_setups_scan_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Scan Closed Bars",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.size(4.dp))
                        Text(if (isScanning) "Scanning" else "Scan")
                    }
                }
            }
        }

        // Strict MTF Confluence + Auto Paper-Trade controls
        item(key = "pattern_setups_controls_row") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = strictMtfConfluence,
                    onClick = { onToggleStrictMtf(!strictMtfConfluence) },
                    label = { Text(if (strictMtfConfluence) "Strict MTF: ON (15m+1H)" else "Strict MTF: OFF") },
                    modifier = Modifier.testTag("pattern_strict_mtf_chip")
                )
                val patternAutoOn = autoPaperTradeConfig.isTabEnabled("PATTERN_OTE")
                FilterChip(
                    selected = patternAutoOn,
                    onClick = onOpenAutoTradeSettings,
                    label = {
                        Text(
                            if (patternAutoOn) {
                                "Auto Trade: ON (${autoPaperTradeConfig.minConfidenceScore}%+)"
                            } else {
                                "Auto Paper-Trade: OFF"
                            }
                        )
                    },
                    modifier = Modifier.testTag("pattern_auto_trade_chip")
                )
                if (!autoTradeStatus.isNullOrBlank()) {
                    Text(
                        text = autoTradeStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        when (activeSubTab) {
            PatternSetupsSubTab.SIGNALS -> {
                // Pattern Filter dropdown (ALL / KL_STRATEGY / CZC / BLOCK_STRATEGIES)
                item(key = "pattern_filter_dropdown_item") {
                    PatternFilterDropdown(
                        selectedFilter = selectedFilter,
                        setups = setups,
                        onSelectFilter = onSelectFilter
                    )
                }

                val displayed = if (selectedFilter == null) {
                    setups
                } else {
                    setups.filter { it.patternType == selectedFilter }
                }

                if (displayed.isEmpty()) {
                    item(key = "pattern_setups_empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            EmptyStatePanel(
                                icon = Icons.Rounded.AutoGraph,
                                title = "No Closed-Bar Setups Yet",
                                subtitle = "KL 30m, CZC, Order Block, and 5m OTE Fib (0.618–0.79) + Engulfing setups appear automatically when candles close. Tap Scan to evaluate current closed history."
                            )
                            Button(
                                onClick = onScanClosedBars,
                                enabled = !isScanning,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("pattern_setups_empty_scan_button")
                            ) {
                                Text(if (isScanning) "Scanning..." else "Scan Closed Bars")
                            }
                        }
                    }
                } else {
                    items(items = displayed, key = { it.id }) { setup ->
                        val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(setup.symbol)
                            ?: setup.symbol.uppercase(Locale.US)
                        PatternSetupCard(
                            setup = setup,
                            liveInstrument = resolveLiveInstrument(setup.symbol, quotesBySymbol, underlying),
                            chainScore = trackerState.chainScoresByUnderlying[underlying.uppercase(Locale.US)],
                            mtfResult = mtfConfluenceByKey["setup:${setup.id}"],
                            quickRiskQty = quickRiskQtyByKey["setup:${setup.id}"] ?: 0,
                            onQuickRiskOrder = { onQuickRiskOrder(setup) },
                            onPrepareOrder = onPrepareOrder,
                            onOpenChart = { onOpenChart(setup.symbol, setup.timeframe.name) }
                        )
                    }
                }
            }

            PatternSetupsSubTab.OPEN -> patternTrackedSetupItems(
                setups = trackerState.open,
                quotesBySymbol = quotesBySymbol,
                chainScoresByUnderlying = trackerState.chainScoresByUnderlying,
                isJournal = false,
                onOpenChart = onOpenChart
            )

            PatternSetupsSubTab.TIERS -> patternTiersItems(
                rows = trackerState.tierRows
            )

            PatternSetupsSubTab.JOURNAL -> patternTrackedSetupItems(
                setups = trackerState.journal,
                quotesBySymbol = quotesBySymbol,
                chainScoresByUnderlying = trackerState.chainScoresByUnderlying,
                isJournal = true,
                onOpenChart = onOpenChart
            )

            PatternSetupsSubTab.PERFORMANCE -> patternPerformanceItems(
                summary = trackerState.summary,
                performance = trackerState.performance,
                tierRows = trackerState.tierRows
            )
        }
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PatternFilterDropdown(
    selectedFilter: PatternType?,
    setups: List<PatternSignal>,
    onSelectFilter: (PatternType?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    fun chipNameFor(type: PatternType): String = when (type) {
        PatternType.KL_STRATEGY -> "KL_STRATEGY"
        PatternType.BLOCK -> "BLOCK_STRATEGIES"
        else -> type.shortLabel
    }

    val countsByType = remember(setups) {
        setups.groupingBy { it.patternType }.eachCount()
    }

    fun displayLabelFor(type: PatternType?): String =
        if (type == null) {
            "ALL (${setups.size})"
        } else {
            "${chipNameFor(type)} (${countsByType[type] ?: 0})"
        }

    val options: List<Pair<PatternType?, String>> = remember {
        listOf<Pair<PatternType?, String>>(null to "ALL") +
            PatternType.entries.map { it to chipNameFor(it) }
    }

    val trimmedQuery = searchQuery.trim()
    val filteredOptions = remember(options, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            options
        } else {
            val tokens = trimmedQuery.lowercase(Locale.US)
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
            options.filter { (type, keyLabel) ->
                val searchable = if (type == null) {
                    "all all patterns"
                } else {
                    "$keyLabel ${type.displayName} ${type.name.replace('_', ' ')} ${type.shortLabel}"
                        .lowercase(Locale.US)
                }
                tokens.all { token -> searchable.contains(token) }
            }
        }
    }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { next ->
            expanded = next
            if (!next) searchQuery = ""
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pattern_filter_dropdown")
    ) {
        OutlinedTextField(
            value = displayLabelFor(selectedFilter),
            onValueChange = {},
            readOnly = true,
            label = { Text("Pattern Filter") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = true)
                .testTag("pattern_filter_dropdown_field")
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = {
                expanded = false
                searchQuery = ""
            },
            properties = PopupProperties(focusable = true),
            modifier = Modifier.exposedDropdownSize(matchTextFieldWidth = true)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = "Search patterns...",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.testTag("pattern_filter_search_clear")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear search",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                textStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("pattern_filter_search_input")
            )
            HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    if (filteredOptions.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .testTag("pattern_filter_no_matches"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "No patterns match \"$trimmedQuery\"",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.testTag("pattern_filter_reset_search_button")
                            ) {
                                Text("Clear search")
                            }
                        }
                    } else {
                        filteredOptions.forEach { (type, keyLabel) ->
                            val count = if (type == null) setups.size else (countsByType[type] ?: 0)
                            val showSubtitle = type != null &&
                                !type.displayName.equals(keyLabel, ignoreCase = true)
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp)
                                        ) {
                                            Text(
                                                text = keyLabel,
                                                fontWeight = if (selectedFilter == type) FontWeight.Bold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (showSubtitle) {
                                                Text(
                                                    text = type.displayName,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Text(
                                            text = "$count",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                },
                                onClick = {
                                    onSelectFilter(type)
                                    expanded = false
                                    searchQuery = ""
                                },
                                modifier = Modifier.testTag("pattern_filter_${keyLabel.lowercase(Locale.US)}")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PatternSetupCard(
    setup: PatternSignal,
    liveInstrument: Instrument?,
    chainScore: OptionScoreService.StoredScore?,
    mtfResult: MtfConfluenceResult?,
    quickRiskQty: Int,
    onQuickRiskOrder: () -> Unit,
    onPrepareOrder: (PatternSignal, Boolean) -> Unit,
    onOpenChart: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val isLong = setup.side == TradeSide.LONG
    val sideColor = if (isLong) tradingColors.bullish else tradingColors.bearish
    val liveLtp = liveInstrument?.ltp?.toDouble()
    val referencePrice = liveLtp ?: setup.entryPrice
    val stopState = remember(setup.id, setup.entryPrice, setup.stopLoss, setup.target1, isLong, liveLtp, setup.signalTimestampMillis) {
        val nowEvalMs = System.currentTimeMillis()
        SignalStopManager.evaluateMonotonic(
            key = "pattern:${setup.id}",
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
        append(liveInstrument?.displayName?.takeIf { it.isNotBlank() } ?: setup.segment.name)
        append(" · ")
        append("${setup.patternType.shortLabel} ${setup.timeframe.label}")
    }
    val headline = setup.reasons.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: "${setup.patternType.shortLabel} ${setup.side.name.lowercase(Locale.US)} setup"
    val extraBadge = buildString {
        append(stopState.statusBadge())
        mtfResult?.let { append(" · ${it.label}") }
        if (setup.isSecondEntry) append(" · 2nd Entry")
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pattern_setup_card_${setup.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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

            // 2. Soft Thesis Box + Direction / Confidence / Max Return + Valid Till
            SignalThesisPanel(
                headline = headline,
                direction = if (isLong) 1 else -1,
                convictionLabel = "${setup.confidenceScore}% Conf",
                maxReturnPct = progress.maxReturnPct,
                validTillText = validTillText,
                extraBadgeText = extraBadge
            )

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

            // 3. Center-Zero Stop — Entry — Target Live Progress Bar
            val zoneOrRiskNote = buildString {
                append("T2 ${formatSignalCurrencyPrice(setup.target2, setup.segment)}")
                setup.zone?.let { z ->
                    append(" · ${z.label}: ${formatSignalCurrencyPrice(z.low, setup.segment)}–${formatSignalCurrencyPrice(z.high, setup.segment)}")
                } ?: append(" · Risk ${String.format(Locale.US, "%.2f", setup.riskPercent)}%")
                if (stopState.hasStopMoved) {
                    append(" · Orig SL ${formatSignalCurrencyPrice(setup.stopLoss, setup.segment)}")
                }
            }
            StopEntryTargetProgressSection(
                metrics = progress,
                stopText = formatSignalCurrencyPrice(stopState.effectiveStop, setup.segment),
                entryText = formatSignalCurrencyPrice(setup.entryPrice, setup.segment),
                targetText = formatSignalCurrencyPrice(setup.target1, setup.segment),
                stopLabel = stopState.stopLabel("Micro SL"),
                entryLabel = "Entry",
                targetLabel = "Target 1",
                secondaryTargetsNote = zoneOrRiskNote
            )

            // 4. Armed / Triggered / SL-to-cost IST timing line & age (same as Data Dash)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pattern_setup_time_${setup.id}"),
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

            // 5. Advisory action row: Chart + 1-Tap Risk Order + Ticket (T1) / T2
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
                        .testTag("setup_open_chart_${setup.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = "Open Chart",
                        modifier = Modifier.size(16.dp)
                    )
                }
                Button(
                    onClick = onQuickRiskOrder,
                    colors = ButtonDefaults.buttonColors(containerColor = sideColor),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("setup_quick_order_${setup.id}")
                ) {
                    Text(
                        text = if (quickRiskQty > 0) "1-Tap ($quickRiskQty)" else "1-Tap Risk",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { onPrepareOrder(setup, false) },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("setup_prefill_t1_${setup.id}")
                ) {
                    Text("Ticket", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onPrepareOrder(setup, true) },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("setup_prefill_t2_${setup.id}")
                ) {
                    Text("T2", maxLines = 1)
                }
            }
        }
    }
}
