package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalTradingColors
import java.util.Locale
import kotlin.math.abs

/**
 * Shared MMC-style signal card payload used identically across MMC, Zonex, Swing Setups,
 * and Lion Stocks tabs, as well as their Open / Tiers / Performance / Journal views.
 */
data class UnifiedSignalCardData(
    val id: String,
    val symbol: String,
    val marketBadge: String,
    val isLong: Boolean,
    val tierLabel: String,
    val scoreText: String,
    val currencySymbol: String,
    val currentReturnPct: Double,
    val progressPct: Double,
    val entryPrice: Double,
    val origSl: Double,
    val trailSl: Double,
    val trailLabel: String,
    val t1: Double,
    val t2: Double,
    val t3: Double,
    val rrRatio: Double,
    val summaryLine: String,
    val badgePills: List<Pair<String, Boolean>>,
    val armedIst: String,
    val triggeredIst: String?,
    val slToCostIst: String?,
    val closedIst: String?,
    val validTillIst: String,
    val statusLabel: String,
    val isTriggered: Boolean,
    val isTrailOrCost: Boolean,
    val isClosed: Boolean,
    val screenerKey: String = ""
) {
    val isWin: Boolean get() = isClosed && (currentReturnPct > 0.0 || statusLabel.contains("T3") || statusLabel.contains("T1") || statusLabel.contains("TRAIL"))
    val isLoss: Boolean get() = isClosed && !isWin
    val estimatedR: Double
        get() {
            val risk = abs(entryPrice - origSl)
            if (risk <= 1e-6) return 0.0
            val move = (currentReturnPct / 100.0) * entryPrice
            return move / risk
        }

    fun timingLine(): String {
        val parts = mutableListOf("Armed $armedIst")
        triggeredIst?.let { parts += "Triggered $it" }
        slToCostIst?.let {
            if (it == triggeredIst) parts += "SL to cost (at fill)" else parts += "SL to cost $it"
        }
        closedIst?.let {
            if (it == triggeredIst) parts += "Closed same bar" else parts += "Closed $it"
        }
        if (!isClosed && validTillIst.isNotBlank() && validTillIst != "—") {
            parts += "Valid till $validTillIst"
        }
        return parts.joinToString(" · ")
    }
}

/**
 * Shared enum for the 4 performance-tracking sub-tabs requested across MMC, Zonex,
 * Swing Setups, and Lion Stocks.
 */
enum class UnifiedLifecycleView {
    OPEN,
    TIERS,
    PERFORMANCE,
    JOURNAL
}

/**
 * Searchable filter bar containing a live text search field plus two searchable dropdowns:
 * 1. Instrument / Market scope dropdown (e.g., All, NSE, BSE, Index, Stocks, Options, Futures, MCX, Crypto, Forex)
 * 2. Screener / Setup / Concept dropdown (e.g., 77 Zonex scanners, 11 Swing setups, MMC concepts, Lion filters)
 */
@Composable
fun UnifiedFilterSearchBar(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    instrumentOptions: List<String>,
    selectedInstrument: String,
    onSelectInstrument: (String) -> Unit,
    screenerOptions: List<String>,
    selectedScreener: String,
    onSelectScreener: (String) -> Unit,
    searchPlaceholder: String = "Search symbol, setup…",
    testTagPrefix: String = "unified",
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text(searchPlaceholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { onSearchChange("") },
                        modifier = Modifier.testTag("${testTagPrefix}_search_clear")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${testTagPrefix}_search_input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SearchableDropdownButton(
                label = "Instrument",
                selected = selectedInstrument,
                options = instrumentOptions,
                onSelect = onSelectInstrument,
                testTag = "${testTagPrefix}_instrument_dropdown",
                modifier = Modifier.weight(1f)
            )
            SearchableDropdownButton(
                label = "Screener",
                selected = selectedScreener,
                options = screenerOptions,
                onSelect = onSelectScreener,
                testTag = "${testTagPrefix}_screener_dropdown",
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun SearchableDropdownButton(
    label: String,
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    var filterText by remember { mutableStateOf("") }
    val filtered = remember(options, filterText) {
        val q = filterText.trim()
        if (q.isEmpty()) options else options.filter { it.contains(q, ignoreCase = true) }
    }

    Box(modifier = modifier) {
        OutlinedButton(
            onClick = {
                filterText = ""
                expanded = true
            },
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag(testTag)
        ) {
            Icon(Icons.Rounded.FilterList, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                Text(
                    text = selected,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .width(260.dp)
                .heightIn(max = 360.dp)
        ) {
            OutlinedTextField(
                value = filterText,
                onValueChange = { filterText = it },
                placeholder = { Text("Search $label…", maxLines = 1) },
                singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
            HorizontalDivider()
            Column(
                modifier = Modifier
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (filtered.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("No matches", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        onClick = { expanded = false }
                    )
                } else {
                    filtered.forEach { opt ->
                        val isSel = opt == selected
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = (if (isSel) "✓ " else "") + opt,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            onClick = {
                                onSelect(opt)
                                expanded = false
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Exact MMC-style Signal Card shared by MMC, Zonex, Swing Setups, and Lion Stocks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MmcStyleSignalCard(
    data: UnifiedSignalCardData,
    onOpenChart: () -> Unit,
    onSize: (() -> Unit)? = null,
    onTrade: (() -> Unit)? = null,
    tradeLabel: String = "Trade",
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val retColor = if (data.currentReturnPct >= 0.0) tradingColors.bullish else tradingColors.bearish
    val retBg = if (data.currentReturnPct >= 0.0) tradingColors.bullishContainer else tradingColors.bearishContainer
    val statusFg = when {
        data.isClosed && data.isWin -> tradingColors.bullish
        data.isClosed -> tradingColors.bearish
        data.isTrailOrCost -> tradingColors.bullish
        data.isTriggered -> MaterialTheme.colorScheme.primary
        else -> tradingColors.amber
    }
    val statusBg = when {
        data.isClosed && data.isWin -> tradingColors.bullishContainer
        data.isClosed -> tradingColors.bearishContainer
        data.isTrailOrCost -> tradingColors.bullishContainer
        data.isTriggered -> MaterialTheme.colorScheme.primaryContainer
        else -> tradingColors.amberContainer
    }
    val curr = data.currencySymbol

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(
            width = 1.dp,
            color = if (data.isTriggered && !data.isClosed) retColor.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("unified_card_${data.symbol}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            // Header: Symbol + Market Badge + Direction + Tier/Score
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = data.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = data.marketBadge,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (data.isLong) tradingColors.bullishContainer else tradingColors.bearishContainer
                    ) {
                        Text(
                            text = if (data.isLong) "LONG" else "SHORT",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (data.isLong) tradingColors.bullish else tradingColors.bearish,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = data.scoreText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Return % + Progress Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = String.format(Locale.US, "%+.2f%%", data.currentReturnPct),
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = retColor
                    )
                    Text(
                        text = "Current return",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = retBg
                ) {
                    Text(
                        text = String.format(Locale.US, "%.0f%% Progress", data.progressPct.coerceIn(-150.0, 999.0)),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = retColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }

            // Visual SL ↔ Entry ↔ Target bar
            UnifiedProgressBar(
                progressPct = data.progressPct,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp)
            )

            // Trail SL | Entry | Target (T1)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = data.trailLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = fmtCardPrice(data.trailSl, curr),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Entry",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = fmtCardPrice(data.entryPrice, curr),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Target (T1)",
                        style = MaterialTheme.typography.labelSmall,
                        color = tradingColors.bullish
                    )
                    Text(
                        text = fmtCardPrice(data.t1, curr),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = tradingColors.bullish
                    )
                }
            }

            // T2 · T3 · R:R · Orig SL
            Text(
                text = "T2 ${fmtCardPrice(data.t2, curr)} · T3 ${fmtCardPrice(data.t3, curr)} · R:R 1:${String.format(Locale.US, "%.1f", data.rrRatio)} · Orig SL ${fmtCardPrice(data.origSl, curr)}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Summary line
            Text(
                text = data.summaryLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Badge pills
            if (data.badgePills.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    data.badgePills.forEach { (txt, active) ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (active) tradingColors.bullishContainer.copy(alpha = 0.72f)
                            else MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(
                                text = txt,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) tradingColors.bullish else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            // Timestamp + Valid till + Status Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(14.dp)
                    )
                    Text(
                        text = data.timingLine(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusBg
                ) {
                    Text(
                        text = data.statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = statusFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Actions Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenChart,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("unified_chart_${data.symbol}")
                ) {
                    Icon(Icons.Rounded.AutoGraph, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Chart", maxLines = 1)
                }
                if (onSize != null) {
                    OutlinedButton(
                        onClick = onSize,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("unified_size_${data.symbol}")
                    ) {
                        Icon(Icons.Rounded.Calculate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Size", maxLines = 1)
                    }
                }
                if (onTrade != null) {
                    Button(
                        onClick = onTrade,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("unified_trade_${data.symbol}")
                    ) {
                        Text(tradeLabel, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun UnifiedProgressBar(
    progressPct: Double,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val bullColor = tradingColors.bullish
    val bearColor = tradingColors.bearish
    val centerTickColor = MaterialTheme.colorScheme.outline

    Canvas(modifier = modifier) {
        val barH = 6.dp.toPx()
        val barTop = size.height - barH - 2.dp.toPx()
        val w = size.width
        val midX = w * 0.5f

        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, barTop),
            size = Size(w, barH),
            cornerRadius = CornerRadius(barH / 2f, barH / 2f)
        )
        val norm = (progressPct / 100.0).coerceIn(-1.0, 1.0).toFloat()
        val markerX = (midX + norm * midX).coerceIn(4f, w - 4f)
        val activeColor = if (norm >= 0f) bullColor else bearColor

        if (norm >= 0f) {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(midX, barTop),
                size = Size((markerX - midX).coerceAtLeast(2f), barH),
                cornerRadius = CornerRadius(barH / 2f, barH / 2f)
            )
        } else {
            drawRoundRect(
                color = activeColor,
                topLeft = Offset(markerX, barTop),
                size = Size((midX - markerX).coerceAtLeast(2f), barH),
                cornerRadius = CornerRadius(barH / 2f, barH / 2f)
            )
        }
        drawLine(
            color = centerTickColor,
            start = Offset(midX, barTop - 3.dp.toPx()),
            end = Offset(midX, barTop + barH + 2.dp.toPx()),
            strokeWidth = 1.4.dp.toPx()
        )
        val triH = 6.dp.toPx()
        val triHalf = 4.5.dp.toPx()
        val path = Path().apply {
            moveTo(markerX, barTop - 1.dp.toPx())
            lineTo(markerX - triHalf, barTop - 1.dp.toPx() - triH)
            lineTo(markerX + triHalf, barTop - 1.dp.toPx() - triH)
            close()
        }
        drawPath(path = path, color = activeColor)
    }
}

/**
 * Shared Open · Tiers · Performance · Journal panel used across MMC, Zonex, Swing Setups,
 * and Lion Stocks so all 4 tabs offer identical analytics and searchable journal filtering.
 */
@Composable
fun UnifiedTierPerfJournalContent(
    mode: UnifiedLifecycleView,
    items: List<UnifiedSignalCardData>,
    contentPadding: PaddingValues,
    onOpenChart: (UnifiedSignalCardData) -> Unit,
    onTrade: ((UnifiedSignalCardData) -> Unit)? = null,
    emptyHint: String = "Run a scan to populate signals, tiers, performance, and journal entries.",
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    var search by remember { mutableStateOf("") }
    var outcomeFilter by remember { mutableStateOf("All") }

    val openItems = remember(items) { items.filter { !it.isClosed } }
    val closedItems = remember(items) { items.filter { it.isClosed } }
    val tierGroups = remember(items) {
        items.groupBy { it.tierLabel.ifBlank { "Standard" } }.entries.sortedByDescending { it.value.size }
    }
    val filteredJournal = remember(closedItems, search, outcomeFilter) {
        val q = search.trim()
        closedItems.filter { item ->
            val matchQ = q.isEmpty() ||
                item.symbol.contains(q, true) ||
                item.summaryLine.contains(q, true) ||
                item.marketBadge.contains(q, true)
            val matchO = when (outcomeFilter) {
                "Wins" -> item.isWin
                "Losses" -> item.isLoss
                else -> true
            }
            matchQ && matchO
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        unifiedTierPerfJournalItems(
            mode = mode,
            items = items,
            journalSearch = search,
            onJournalSearchChange = { search = it },
            outcomeFilter = outcomeFilter,
            onOutcomeFilterChange = { outcomeFilter = it },
            onOpenChart = onOpenChart,
            onTrade = onTrade,
            emptyHint = emptyHint
        )
    }
}

/**
 * Reusable [LazyListScope] builder for Open · Tiers · Performance · Journal rows so screens
 * like Zonex can embed all sections inside a single unified scrollable [LazyColumn].
 */
fun LazyListScope.unifiedTierPerfJournalItems(
    mode: UnifiedLifecycleView,
    items: List<UnifiedSignalCardData>,
    journalSearch: String,
    onJournalSearchChange: (String) -> Unit,
    outcomeFilter: String,
    onOutcomeFilterChange: (String) -> Unit,
    onOpenChart: (UnifiedSignalCardData) -> Unit,
    onTrade: ((UnifiedSignalCardData) -> Unit)? = null,
    emptyHint: String = "Run a scan to populate signals, tiers, performance, and journal entries."
) {
    val openItems = items.filter { !it.isClosed }.distinctBy { it.id }
    val closedItems = items.filter { it.isClosed }.distinctBy { it.id }
    val tierGroups = items.groupBy { it.tierLabel.ifBlank { "Standard" } }.entries.sortedByDescending { it.value.size }
    val q = journalSearch.trim()
    val filteredJournal = closedItems.filter { item ->
        val matchQ = q.isEmpty() ||
            item.symbol.contains(q, true) ||
            item.summaryLine.contains(q, true) ||
            item.marketBadge.contains(q, true)
        val matchO = when (outcomeFilter) {
            "Wins" -> item.isWin
            "Losses" -> item.isLoss
            else -> true
        }
        matchQ && matchO
    }

    when (mode) {
        UnifiedLifecycleView.OPEN -> {
            if (openItems.isEmpty()) {
                item(key = "unified_open_empty") { EmptyUnifiedCard("No Open / Armed Signals", emptyHint) }
            } else {
                items(openItems, key = { "open_${it.id}" }) { card ->
                    MmcStyleSignalCard(
                        data = card,
                        onOpenChart = { onOpenChart(card) },
                        onTrade = onTrade?.let { fn -> { fn(card) } }
                    )
                }
            }
        }

        UnifiedLifecycleView.TIERS -> {
            if (tierGroups.isEmpty()) {
                item(key = "unified_tiers_empty") { EmptyUnifiedCard("No Tier Breakdown Yet", emptyHint) }
            } else {
                items(tierGroups, key = { "tier_${it.key}" }) { (tier, list) ->
                    val tradingColors = LocalTradingColors.current
                    val closed = list.filter { it.isClosed }
                    val wins = closed.count { it.isWin }
                    val wr = if (closed.isNotEmpty()) wins * 100.0 / closed.size else 0.0
                    val avgRet = if (list.isNotEmpty()) list.map { it.currentReturnPct }.average() else 0.0
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(tier, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text("${list.size} signals", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                MiniStat("Open", "${list.count { !it.isClosed }}")
                                MiniStat("Closed", "${closed.size}")
                                MiniStat("Win Rate", String.format(Locale.US, "%.0f%%", wr), if (wr >= 50) tradingColors.bullish else tradingColors.amber)
                                MiniStat("Avg Ret", String.format(Locale.US, "%+.2f%%", avgRet), if (avgRet >= 0) tradingColors.bullish else tradingColors.bearish)
                            }
                        }
                    }
                }
            }
        }

        UnifiedLifecycleView.PERFORMANCE -> {
            item(key = "unified_perf_summary") {
                val tradingColors = LocalTradingColors.current
                val wins = closedItems.count { it.isWin }
                val losses = closedItems.count { it.isLoss }
                val wr = if (closedItems.isNotEmpty()) wins * 100.0 / closedItems.size else 0.0
                val avgR = if (items.isNotEmpty()) items.map { it.estimatedR }.average() else 0.0
                val avgRet = if (items.isNotEmpty()) items.map { it.currentReturnPct }.average() else 0.0
                val t3Hits = items.count { it.statusLabel.contains("T3") }
                val slHits = items.count { it.statusLabel.contains("SL") && it.isClosed }
                val sumPos = items.filter { it.currentReturnPct > 0 }.sumOf { it.currentReturnPct }
                val sumNeg = abs(items.filter { it.currentReturnPct < 0 }.sumOf { it.currentReturnPct })
                val pf = if (sumNeg > 1e-6) sumPos / sumNeg else if (sumPos > 0) 9.99 else 0.0

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Signal Performance Summary", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            MiniStat("Total", "${items.size}")
                            MiniStat("Open", "${openItems.size}", MaterialTheme.colorScheme.primary)
                            MiniStat("Closed", "${closedItems.size}")
                            MiniStat("Win Rate", String.format(Locale.US, "%.1f%%", wr), if (wr >= 50) tradingColors.bullish else tradingColors.bearish)
                        }
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            MiniStat("T3 Hits", "$t3Hits", tradingColors.bullish)
                            MiniStat("SL Hits", "$slHits", tradingColors.bearish)
                            MiniStat("Avg R", String.format(Locale.US, "%+.2fR", avgR), if (avgR >= 0) tradingColors.bullish else tradingColors.bearish)
                            MiniStat("Profit Factor", String.format(Locale.US, "%.2f", pf))
                        }
                        HorizontalDivider()
                        Text(
                            text = "Wins: $wins · Losses: $losses · Avg Return: ${String.format(Locale.US, "%+.2f%%", avgRet)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        UnifiedLifecycleView.JOURNAL -> {
            item(key = "unified_journal_filters") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = journalSearch,
                        onValueChange = onJournalSearchChange,
                        placeholder = { Text("Search closed journal…", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("All", "Wins", "Losses").forEach { opt ->
                            FilterChip(
                                selected = outcomeFilter == opt,
                                onClick = { onOutcomeFilterChange(opt) },
                                label = { Text(opt) }
                            )
                        }
                    }
                }
            }
            if (filteredJournal.isEmpty()) {
                item(key = "unified_journal_empty") {
                    EmptyUnifiedCard("No Closed Journal Entries", "Closed T3 and SL setups will automatically log here.")
                }
            } else {
                items(filteredJournal, key = { "jrn_${it.id}" }) { card ->
                    MmcStyleSignalCard(
                        data = card,
                        onOpenChart = { onOpenChart(card) },
                        onTrade = onTrade?.let { fn -> { fn(card) } }
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyUnifiedCard(title: String, subtitle: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MiniStat(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = valueColor)
    }
}

private fun fmtCardPrice(value: Double, currencySymbol: String): String {
    val dec = when {
        abs(value) >= 100.0 -> 2
        abs(value) >= 1.0 -> 2
        else -> 4
    }
    return "$currencySymbol${String.format(Locale.US, "%.${dec}f", value)}"
}
