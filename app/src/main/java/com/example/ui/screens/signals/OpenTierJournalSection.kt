package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.signal.SignalUiItem
import com.example.domain.signal.SignalConfidence
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalOutcome
import com.example.domain.signal.SignalRecord
import com.example.ui.theme.LocalTradingColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val IST_ZONE = ZoneId.of("Asia/Kolkata")
private val IST_TIME_SHORT = DateTimeFormatter.ofPattern("dd MMM HH:mm 'IST'", Locale.US)

private enum class JournalScopeFilter(val label: String) {
    ALL("All"),
    OPEN_ONLY("Open"),
    CLOSED_ONLY("Closed Journal")
}

/**
 * Reusable Search Field + Filter Dropdown toolbar for Performance / Journal / History tabs.
 */
@Composable
internal fun SignalsFilterSearchToolbar(
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    selectedTier: SignalConfidence?,
    onSelectTier: (SignalConfidence?) -> Unit,
    selectedOutcome: SignalOutcome?,
    onSelectOutcome: (SignalOutcome?) -> Unit,
    showScopeDropdown: Boolean = false,
    scopeLabel: String = "All",
    onSelectScopeIndex: (Int) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val activeFilterCount = (if (selectedTier != null) 1 else 0) +
        (if (selectedOutcome != null) 1 else 0) +
        (if (showScopeDropdown && scopeLabel != "All") 1 else 0)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Search symbol, strategy…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(
                        onClick = { onSearchChange("") },
                        modifier = Modifier.testTag("perf_search_clear")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .weight(1f)
                .testTag("perf_search_field")
        )

        Box {
            OutlinedButton(
                onClick = { menuExpanded = true },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                modifier = Modifier.testTag("perf_filter_dropdown_btn")
            ) {
                Icon(
                    imageVector = Icons.Rounded.FilterList,
                    contentDescription = "Filter options",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (activeFilterCount > 0) "Filter ($activeFilterCount)" else "Filter",
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.Rounded.ArrowDropDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                if (showScopeDropdown) {
                    Text(
                        text = "Scope",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                    )
                    JournalScopeFilter.entries.forEachIndexed { idx, s ->
                        DropdownMenuItem(
                            text = { Text((if (scopeLabel == s.label) "✓ " else "") + s.label) },
                            onClick = {
                                onSelectScopeIndex(idx)
                                menuExpanded = false
                            }
                        )
                    }
                    HorizontalDivider()
                }
                Text(
                    text = "Tier / Confidence",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
                DropdownMenuItem(
                    text = { Text((if (selectedTier == null) "✓ " else "") + "All Tiers") },
                    onClick = {
                        onSelectTier(null)
                        menuExpanded = false
                    }
                )
                SignalConfidence.entries.forEach { conf ->
                    val tierName = tierLabelFor(conf)
                    DropdownMenuItem(
                        text = { Text((if (selectedTier == conf) "✓ " else "") + tierName) },
                        onClick = {
                            onSelectTier(conf)
                            menuExpanded = false
                        }
                    )
                }
                HorizontalDivider()
                Text(
                    text = "Journal Outcome",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
                DropdownMenuItem(
                    text = { Text((if (selectedOutcome == null) "✓ " else "") + "All Outcomes") },
                    onClick = {
                        onSelectOutcome(null)
                        menuExpanded = false
                    }
                )
                SignalOutcome.entries.forEach { out ->
                    DropdownMenuItem(
                        text = { Text((if (selectedOutcome == out) "✓ " else "") + out.name.replace('_', ' ')) },
                        onClick = {
                            onSelectOutcome(out)
                            menuExpanded = false
                        }
                    )
                }
            }
        }
    }
}

/**
 * Combined Open / Tier Breakdown / Journal / Performance view inside Signals → Performance.
 */
@Composable
internal fun OpenTierJournalSection(
    openItems: List<SignalUiItem>,
    historyRecords: List<SignalRecord>,
    contentPadding: PaddingValues,
    headerContent: LazyListScope.() -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedTier by rememberSaveable { mutableStateOf<SignalConfidence?>(null) }
    var selectedOutcome by rememberSaveable { mutableStateOf<SignalOutcome?>(null) }
    var scope by rememberSaveable { mutableStateOf(JournalScopeFilter.ALL) }

    val q = searchQuery.trim().lowercase(Locale.ENGLISH)

    val filteredOpen = remember(openItems, q, selectedTier, scope) {
        if (scope == JournalScopeFilter.CLOSED_ONLY) emptyList()
        else openItems.filter { ui ->
            val s = ui.signal
            (selectedTier == null || s.confidence == selectedTier) &&
                (q.isEmpty() ||
                    s.symbol.lowercase(Locale.ENGLISH).contains(q) ||
                    s.strategy.label.lowercase(Locale.ENGLISH).contains(q) ||
                    tierLabelFor(s.confidence).lowercase(Locale.ENGLISH).contains(q))
        }
    }

    val filteredClosed = remember(historyRecords, q, selectedTier, selectedOutcome, scope) {
        if (scope == JournalScopeFilter.OPEN_ONLY) emptyList()
        else historyRecords.filter { rec ->
            (selectedTier == null || rec.confidence == selectedTier) &&
                (selectedOutcome == null || rec.outcome == selectedOutcome) &&
                (q.isEmpty() ||
                    rec.symbol.lowercase(Locale.ENGLISH).contains(q) ||
                    rec.strategy.label.lowercase(Locale.ENGLISH).contains(q) ||
                    rec.outcome.name.lowercase(Locale.ENGLISH).contains(q) ||
                    tierLabelFor(rec.confidence).lowercase(Locale.ENGLISH).contains(q))
        }
    }

    val tierStats = remember(openItems, historyRecords) {
        SignalConfidence.entries.map { conf ->
            val openCount = openItems.count { it.signal.confidence == conf }
            val closed = historyRecords.filter { it.confidence == conf }
            val wins = closed.count { it.outcome == SignalOutcome.HIT_T1 || it.outcome == SignalOutcome.HIT_T2 || it.pnlPercent > 0.0 }
            val wr = if (closed.isNotEmpty()) (wins * 100.0 / closed.size) else 0.0
            val avgPnl = if (closed.isNotEmpty()) closed.map { it.pnlPercent }.average() else 0.0
            TierPerfRow(conf, openCount, closed.size, wr, avgPnl)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("signals_open_tier_journal_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        headerContent()

        item(key = "otj_toolbar") {
            SignalsFilterSearchToolbar(
                searchQuery = searchQuery,
                onSearchChange = { searchQuery = it },
                selectedTier = selectedTier,
                onSelectTier = { selectedTier = it },
                selectedOutcome = selectedOutcome,
                onSelectOutcome = { selectedOutcome = it },
                showScopeDropdown = true,
                scopeLabel = scope.label,
                onSelectScopeIndex = { idx -> scope = JournalScopeFilter.entries[idx] }
            )
        }

        // Tier Performance Cards
        item(key = "otj_tier_cards") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Tier Performance Breakdown",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    tierStats.forEach { st ->
                        val isSelected = selectedTier == st.confidence
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) tradingColors.violetContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) tradingColors.violet else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    selectedTier = if (isSelected) null else st.confidence
                                }
                                .testTag("otj_tier_card_${st.confidence.name.lowercase(Locale.ENGLISH)}")
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = tierShortFor(st.confidence),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) tradingColors.violet else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${st.openCount} open · ${st.closedCount} log",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = String.format(Locale.US, "%.0f%% WR", st.winRatePct),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (st.closedCount > 0 && st.winRatePct >= 50.0) tradingColors.bullish else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = String.format(Locale.US, "%+.2f%% avg", st.avgPnlPct),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = when {
                                        st.avgPnlPct > 0 -> tradingColors.bullish
                                        st.avgPnlPct < 0 -> tradingColors.bearish
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Open Signals Section
        if (scope != JournalScopeFilter.CLOSED_ONLY) {
            item(key = "otj_open_header") {
                Text(
                    text = "Open Signals (${filteredOpen.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (filteredOpen.isEmpty()) {
                item(key = "otj_open_empty") {
                    Text(
                        text = "No open signals match your filter/search.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(filteredOpen, key = { "open_${it.signal.id}" }) { ui ->
                    val s = ui.signal
                    val isLong = s.direction == SignalDirection.LONG
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.clickable { onOpenChart(s.symbol, s.timeframe.label) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(s.symbol, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (isLong) tradingColors.bullishContainer else tradingColors.bearishContainer
                                    ) {
                                        Text(
                                            text = if (isLong) "LONG" else "SHORT",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isLong) tradingColors.bullish else tradingColors.bearish,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = tradingColors.violetContainer
                                    ) {
                                        Text(
                                            text = tierShortFor(s.confidence),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = tradingColors.violet,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "${s.strategy.shortLabel} · E ${s.entryPrice} · SL ${s.stopLoss} · T1 ${s.target1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(shape = RoundedCornerShape(8.dp), color = tradingColors.bullishContainer) {
                                Text(
                                    text = "LIVE",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = tradingColors.bullish,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Closed Journal Section
        if (scope != JournalScopeFilter.OPEN_ONLY) {
            item(key = "otj_journal_header") {
                Text(
                    text = "Journal Performance Log (${filteredClosed.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            if (filteredClosed.isEmpty()) {
                item(key = "otj_journal_empty") {
                    Text(
                        text = "No closed journal records match your filter/search.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(filteredClosed, key = { "jr_${it.id}" }) { rec ->
                    val isWin = rec.pnlPercent >= 0.0
                    val ts = remember(rec.resolvedAtMillis) {
                        Instant.ofEpochMilli(rec.resolvedAtMillis).atZone(IST_ZONE).format(IST_TIME_SHORT)
                    }
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(rec.symbol, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = tradingColors.violetContainer
                                    ) {
                                        Text(
                                            text = tierShortFor(rec.confidence),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tradingColors.violet,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text(
                                        text = rec.strategy.shortLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = String.format(Locale.US, "%+.2f%%", rec.pnlPercent),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isWin) tradingColors.bullish else tradingColors.bearish
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        text = "Resolved $ts · E ${rec.entryPrice} → ${rec.resolvedPrice}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (isWin) tradingColors.bullishContainer else tradingColors.bearishContainer
                                ) {
                                    Text(
                                        text = rec.outcome.name.replace("HIT_", "").replace('_', ' '),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isWin) tradingColors.bullish else tradingColors.bearish,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class TierPerfRow(
    val confidence: SignalConfidence,
    val openCount: Int,
    val closedCount: Int,
    val winRatePct: Double,
    val avgPnlPct: Double
)

private fun tierShortFor(c: SignalConfidence): String = when (c) {
    SignalConfidence.HIGH -> "Tier A+"
    SignalConfidence.MEDIUM -> "Tier A"
    SignalConfidence.LOW -> "Tier B"
}

private fun tierLabelFor(c: SignalConfidence): String = when (c) {
    SignalConfidence.HIGH -> "Tier A+ (High)"
    SignalConfidence.MEDIUM -> "Tier A (Medium)"
    SignalConfidence.LOW -> "Tier B (Low)"
}
