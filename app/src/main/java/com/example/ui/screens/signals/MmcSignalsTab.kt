package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Calculate
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.analysis.MmcConceptGuide
import com.example.domain.analysis.MmcConceptId
import com.example.domain.analysis.MmcDirection
import com.example.domain.analysis.MmcFrameworkEngine
import com.example.domain.analysis.MmcScanItem
import com.example.domain.analysis.MmcSizingInput
import com.example.domain.analysis.MmcTradePlan
import com.example.domain.analysis.MmcTradeStatus
import com.example.domain.analysis.MmcTradingMode
import com.example.domain.analysis.VwapAssetGroup
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import com.example.ui.theme.LocalTradingColors
import java.util.Locale
import kotlin.math.abs

private enum class MmcTabMode(val label: String) {
    SCANNER("Scanner"),
    OPEN("Open"),
    TIERS("Tiers"),
    PERFORMANCE("Performance"),
    JOURNAL("Journal"),
    RMS_CALC("RMS Sizing"),
    GUIDE("All Concepts")
}

private fun MmcScanItem.toUnifiedCard(): UnifiedSignalCardData {
    val tp = tradePlan
    val passed = checks
        .filter { it.passed && it.id != MmcConceptId.RMS_CMS && it.id != MmcConceptId.BAR_REPLAY }
    val tier = when {
        confluenceScore >= 75 -> "A+ · High Confluence"
        confluenceScore >= 55 -> "A · Standard Setup"
        else -> "B · Watchlist"
    }
    return UnifiedSignalCardData(
        id = "mmc_${symbol}_${timeframe.name}_${tp.armedIst}",
        symbol = symbol,
        marketBadge = "${group.label} · ${timeframe.label}",
        isLong = tp.isLong,
        tierLabel = tier,
        scoreText = "Score $confluenceScore",
        currencySymbol = segment.currencySymbol,
        currentReturnPct = tp.currentReturnPct,
        progressPct = tp.progressPct,
        entryPrice = tp.entryPrice,
        origSl = tp.origSl,
        trailSl = tp.trailSl,
        trailLabel = tp.trailLabel,
        t1 = tp.t1,
        t2 = tp.t2,
        t3 = tp.t3,
        rrRatio = tp.rrRatio,
        summaryLine = "$headlineSummary — ${passed.size} Conf · ${passed.joinToString(" · ") { it.id.shortLabel }}",
        badgePills = checks
            .filter { it.id != MmcConceptId.RMS_CMS && it.id != MmcConceptId.BAR_REPLAY }
            .map { ((if (it.passed) "✓ " else "· ") + it.id.shortLabel) to it.passed },
        armedIst = tp.armedIst,
        triggeredIst = tp.triggeredIst,
        slToCostIst = tp.slToCostIst,
        closedIst = tp.closedIst,
        validTillIst = tp.validTillIst,
        statusLabel = tp.status.badgeLabel,
        isTriggered = tp.triggeredIst != null,
        isTrailOrCost = tp.slMovedToCost,
        isClosed = tp.status == MmcTradeStatus.CLOSED_SL || tp.status == MmcTradeStatus.CLOSED_T3,
        screenerKey = passed.joinToString(",") { it.id.shortLabel }
    )
}

data class MmcTabState(
    val isScanning: Boolean = false,
    val mode: MmcTradingMode = MmcTradingMode.SCALP_5M,
    val selectedGroup: VwapAssetGroup? = null,
    val triggeredOnly: Boolean = false,
    val gapismOnly: Boolean = false,
    val inverseGapOnly: Boolean = false,
    val activeWindowOnly: Boolean = false,
    val scannedInstrumentsCount: Int = 0,
    val items: List<MmcScanItem> = emptyList(),
    val lastScannedAtMillis: Long? = null
) {
    val activeSignalsCount: Int get() = items.count { it.activeDirection != null }
}

@Composable
internal fun MmcSignalsTab(
    state: MmcTabState,
    onSelectMode: (MmcTradingMode) -> Unit,
    onSelectGroup: (VwapAssetGroup?) -> Unit,
    onToggleTriggeredOnly: () -> Unit,
    onToggleGapismOnly: () -> Unit,
    onToggleActiveWindowOnly: () -> Unit,
    onScanNow: () -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onTradeSignal: (MmcScanItem) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    var subMode by rememberSaveable { mutableStateOf(MmcTabMode.SCANNER) }
    var inverseFilterLocal by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var instrumentFilter by rememberSaveable { mutableStateOf("All") }
    var conceptFilter by rememberSaveable { mutableStateOf("All Concepts") }

    var calcCapitalText by rememberSaveable { mutableStateOf("100000") }
    var calcRiskPctText by rememberSaveable { mutableStateOf("1.0") }
    var calcEntryText by rememberSaveable { mutableStateOf("24505") }
    var calcSlText by rememberSaveable { mutableStateOf("24480") }
    var calcAtrText by rememberSaveable { mutableStateOf("25") }
    var calcDeltaText by rememberSaveable { mutableStateOf("0.50") }
    var calcLotText by rememberSaveable { mutableStateOf("25") }
    var calcLabel by rememberSaveable { mutableStateOf("Example A: Nifty 5m Scalp") }

    val instrumentOptions = remember { listOf("All") + VwapAssetGroup.entries.map { it.label } }
    val conceptOptions = remember {
        listOf("All Concepts") + MmcConceptId.entries
            .filter { it != MmcConceptId.RMS_CMS && it != MmcConceptId.BAR_REPLAY }
            .map { it.shortLabel }
    }

    val filtered = remember(
        state.items,
        state.selectedGroup,
        state.triggeredOnly,
        state.gapismOnly,
        inverseFilterLocal,
        state.activeWindowOnly,
        searchQuery,
        instrumentFilter,
        conceptFilter
    ) {
        val q = searchQuery.trim()
        state.items.filter { item ->
            (state.selectedGroup == null || item.group == state.selectedGroup) &&
                (!state.triggeredOnly || item.activeDirection != null) &&
                (!state.gapismOnly || item.hasGapismSignal) &&
                (!inverseFilterLocal || item.hasInverseGapism) &&
                (!state.activeWindowOnly || item.inActiveWindow) &&
                (instrumentFilter == "All" || item.group.label.equals(instrumentFilter, true)) &&
                (conceptFilter == "All Concepts" || item.checks.any { it.passed && it.id.shortLabel == conceptFilter }) &&
                (q.isEmpty() || item.symbol.contains(q, true) || item.headlineSummary.contains(q, true) || item.group.label.contains(q, true))
        }
    }

    val unifiedItems = remember(filtered) { filtered.map { it.toUnifiedCard() } }
    val openCount = remember(unifiedItems) { unifiedItems.count { !it.isClosed } }
    val closedCount = remember(unifiedItems) { unifiedItems.count { it.isClosed } }
    val itemBySymbol = remember(state.items) { state.items.associateBy { it.symbol } }

    val subTabs = remember(filtered.size, openCount, closedCount) {
        MmcTabMode.entries.map { m ->
            SignalSubTabItem(
                key = m.name,
                label = m.label,
                count = when (m) {
                    MmcTabMode.SCANNER -> filtered.size
                    MmcTabMode.OPEN -> openCount
                    MmcTabMode.TIERS -> 3
                    MmcTabMode.PERFORMANCE -> if (closedCount > 0) closedCount else null
                    MmcTabMode.JOURNAL -> closedCount
                    MmcTabMode.RMS_CALC -> null
                    MmcTabMode.GUIDE -> MmcFrameworkEngine.conceptCatalog.size
                },
                testTag = "mmc_subtab_${m.name.lowercase(Locale.ENGLISH)}"
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SignalSubTabBar(
            items = subTabs,
            selectedIndex = subMode.ordinal,
            onSelect = { subMode = MmcTabMode.entries[it] },
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .testTag("mmc_subtab_bar")
        )

        if (subMode != MmcTabMode.RMS_CALC && subMode != MmcTabMode.GUIDE) {
            UnifiedFilterSearchBar(
                searchQuery = searchQuery,
                onSearchChange = { searchQuery = it },
                instrumentOptions = instrumentOptions,
                selectedInstrument = instrumentFilter,
                onSelectInstrument = { instrumentFilter = it },
                screenerOptions = conceptOptions,
                selectedScreener = conceptFilter,
                onSelectScreener = { conceptFilter = it },
                searchPlaceholder = "Search MMC symbol, concept…",
                testTagPrefix = "mmc",
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
            )
        }

        if (state.isScanning) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
            )
        }

        when (subMode) {
            MmcTabMode.SCANNER -> MmcScannerContent(
                state = state,
                filtered = filtered,
                inverseOnly = inverseFilterLocal,
                onToggleInverseOnly = { inverseFilterLocal = !inverseFilterLocal },
                onSelectMode = onSelectMode,
                onSelectGroup = onSelectGroup,
                onToggleTriggeredOnly = onToggleTriggeredOnly,
                onToggleGapismOnly = onToggleGapismOnly,
                onToggleActiveWindowOnly = onToggleActiveWindowOnly,
                onScanNow = onScanNow,
                onOpenChart = onOpenChart,
                onTradeSignal = onTradeSignal,
                onLoadIntoCalc = { item ->
                    calcLabel = "${item.symbol} (${item.mode.shortLabel})"
                    calcEntryText = fmtClean(item.tradePlan.entryPrice)
                    val structSl = if (item.tradePlan.isLong) {
                        item.tradePlan.origSl + item.atrBuffer
                    } else {
                        item.tradePlan.origSl - item.atrBuffer
                    }
                    calcSlText = fmtClean(structSl)
                    calcAtrText = fmtClean(item.atr14)
                    subMode = MmcTabMode.RMS_CALC
                },
                contentPadding = contentPadding
            )

            MmcTabMode.OPEN -> UnifiedTierPerfJournalContent(
                mode = UnifiedLifecycleView.OPEN,
                items = unifiedItems,
                contentPadding = contentPadding,
                onOpenChart = { card ->
                    itemBySymbol[card.symbol]?.let { onOpenChart(it.symbol, it.timeframe.label) }
                },
                onTrade = { card -> itemBySymbol[card.symbol]?.let(onTradeSignal) }
            )

            MmcTabMode.TIERS -> UnifiedTierPerfJournalContent(
                mode = UnifiedLifecycleView.TIERS,
                items = unifiedItems,
                contentPadding = contentPadding,
                onOpenChart = { card ->
                    itemBySymbol[card.symbol]?.let { onOpenChart(it.symbol, it.timeframe.label) }
                }
            )

            MmcTabMode.PERFORMANCE -> UnifiedTierPerfJournalContent(
                mode = UnifiedLifecycleView.PERFORMANCE,
                items = unifiedItems,
                contentPadding = contentPadding,
                onOpenChart = { card ->
                    itemBySymbol[card.symbol]?.let { onOpenChart(it.symbol, it.timeframe.label) }
                }
            )

            MmcTabMode.JOURNAL -> UnifiedTierPerfJournalContent(
                mode = UnifiedLifecycleView.JOURNAL,
                items = unifiedItems,
                contentPadding = contentPadding,
                onOpenChart = { card ->
                    itemBySymbol[card.symbol]?.let { onOpenChart(it.symbol, it.timeframe.label) }
                },
                onTrade = { card -> itemBySymbol[card.symbol]?.let(onTradeSignal) }
            )

            MmcTabMode.RMS_CALC -> MmcRmsCalculatorContent(
                mode = state.mode,
                onSelectMode = onSelectMode,
                presetLabel = calcLabel,
                capitalText = calcCapitalText,
                riskPctText = calcRiskPctText,
                entryText = calcEntryText,
                slText = calcSlText,
                atrText = calcAtrText,
                deltaText = calcDeltaText,
                lotText = calcLotText,
                onCapitalChange = { calcCapitalText = it },
                onRiskPctChange = { calcRiskPctText = it },
                onEntryChange = { calcEntryText = it },
                onSlChange = { calcSlText = it },
                onAtrChange = { calcAtrText = it },
                onDeltaChange = { calcDeltaText = it },
                onLotChange = { calcLotText = it },
                onApplyExample = { isScalp ->
                    if (isScalp) {
                        onSelectMode(MmcTradingMode.SCALP_5M)
                        calcLabel = "Example A: Nifty 5m Scalp"
                        calcCapitalText = "100000"
                        calcRiskPctText = "1.0"
                        calcEntryText = "24505"
                        calcSlText = "24480"
                        calcAtrText = "25"
                        calcDeltaText = "0.50"
                        calcLotText = "25"
                    } else {
                        onSelectMode(MmcTradingMode.SWING_H1_D1)
                        calcLabel = "Example B: Equity 1H Swing"
                        calcCapitalText = "100000"
                        calcRiskPctText = "1.0"
                        calcEntryText = "1204"
                        calcSlText = "1188"
                        calcAtrText = "11.42"
                        calcDeltaText = "1.00"
                        calcLotText = "1"
                    }
                },
                contentPadding = contentPadding
            )

            MmcTabMode.GUIDE -> MmcAllConceptsGuideContent(
                contentPadding = contentPadding
            )
        }
    }
}

@Composable
private fun MmcScannerContent(
    state: MmcTabState,
    filtered: List<MmcScanItem>,
    inverseOnly: Boolean,
    onToggleInverseOnly: () -> Unit,
    onSelectMode: (MmcTradingMode) -> Unit,
    onSelectGroup: (VwapAssetGroup?) -> Unit,
    onToggleTriggeredOnly: () -> Unit,
    onToggleGapismOnly: () -> Unit,
    onToggleActiveWindowOnly: () -> Unit,
    onScanNow: () -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onTradeSignal: (MmcScanItem) -> Unit,
    onLoadIntoCalc: (MmcScanItem) -> Unit,
    contentPadding: PaddingValues
) {
    val tradingColors = LocalTradingColors.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "mmc_header") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Mirror Market Concept (MMC)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "11 Concepts + RMS/Replay · HTF ${state.mode.htfMapLabel} · ${state.mode.atrBufferRangeLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = onScanNow,
                            modifier = Modifier.testTag("mmc_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Rescan MMC setups",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MmcTradingMode.entries.forEach { m ->
                            FilterChip(
                                selected = state.mode == m,
                                onClick = { onSelectMode(m) },
                                label = { Text(m.label, maxLines = 1) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("mmc_mode_${m.name.lowercase()}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = state.triggeredOnly,
                            onClick = onToggleTriggeredOnly,
                            label = { Text("Triggered Only") },
                            modifier = Modifier.testTag("mmc_filter_triggered")
                        )
                        FilterChip(
                            selected = state.gapismOnly,
                            onClick = onToggleGapismOnly,
                            label = { Text("Gapism") },
                            modifier = Modifier.testTag("mmc_filter_gapism")
                        )
                        FilterChip(
                            selected = inverseOnly,
                            onClick = onToggleInverseOnly,
                            label = { Text("Inverse Gapism") },
                            modifier = Modifier.testTag("mmc_filter_inverse_gapism")
                        )
                        FilterChip(
                            selected = state.activeWindowOnly,
                            onClick = onToggleActiveWindowOnly,
                            label = { Text("Peak Window") },
                            modifier = Modifier.testTag("mmc_filter_window")
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = state.selectedGroup == null,
                            onClick = { onSelectGroup(null) },
                            label = { Text("All Markets") },
                            modifier = Modifier.testTag("mmc_group_all")
                        )
                        VwapAssetGroup.entries.forEach { g ->
                            FilterChip(
                                selected = state.selectedGroup == g,
                                onClick = { onSelectGroup(g) },
                                label = { Text(g.label) },
                                modifier = Modifier.testTag("mmc_group_${g.name.lowercase()}")
                            )
                        }
                    }

                    Text(
                        text = "${state.scannedInstrumentsCount} scanned · ${state.activeSignalsCount} triggered · Auto Trade enabled in strip above · Chart overlay: MMC",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (filtered.isEmpty() && !state.isScanning) {
            item(key = "mmc_empty") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                            contentDescription = "No MMC setups",
                            tint = tradingColors.violet,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = "No instruments match the current MMC filters.",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Switch modes, relax Gapism/Window filters, or tap Rescan.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        items(filtered, key = { "${it.symbol}_${it.mode.name}" }) { item ->
            MmcSignalCard(
                item = item,
                onOpenChart = { onOpenChart(item.symbol, item.timeframe.label) },
                onTrade = { onTradeSignal(item) },
                onSize = { onLoadIntoCalc(item) }
            )
        }
    }
}

/**
 * Signal card matching the attached PaperPulse layout:
 * - Current return % + Progress % badge
 * - Visual SL ↔ Entry ↔ Target horizontal progress bar with live triangle pointer
 * - Trail SL / Hard SL · Entry · Target (T1) row
 * - T2 · T3 · R:R · Orig SL metadata line
 * - All 11 MMC concept confluence tags
 * - Armed / Triggered / SL to cost / Closed IST timestamps + status badge
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MmcSignalCard(
    item: MmcScanItem,
    onOpenChart: () -> Unit,
    onTrade: () -> Unit,
    onSize: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val tp = item.tradePlan
    val curr = item.group.currencySymbol
    val isPos = tp.currentReturnPct >= 0.0
    val retColor = if (isPos) tradingColors.bullish else tradingColors.bearish
    val retBg = if (isPos) tradingColors.bullishContainer else tradingColors.bearishContainer
    val statusBg = when (tp.status) {
        MmcTradeStatus.CLOSED_T3, MmcTradeStatus.LIVE_T2, MmcTradeStatus.LIVE_T1 -> tradingColors.bullishContainer
        MmcTradeStatus.CLOSED_SL -> tradingColors.bearishContainer
        MmcTradeStatus.LIVE -> tradingColors.violetContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val statusFg = when (tp.status) {
        MmcTradeStatus.CLOSED_T3, MmcTradeStatus.LIVE_T2, MmcTradeStatus.LIVE_T1 -> tradingColors.bullish
        MmcTradeStatus.CLOSED_SL -> tradingColors.bearish
        MmcTradeStatus.LIVE -> tradingColors.violet
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val coreSummary = remember(item.checks) {
        val passed = item.checks
            .filter { it.passed && it.id != MmcConceptId.RMS_CMS && it.id != MmcConceptId.BAR_REPLAY }
            .map { it.id.shortLabel }
        if (passed.isNotEmpty()) {
            "${passed.size} Conf · ${passed.joinToString(" · ")}"
        } else {
            "Scanning structure · 0 Conf"
        }
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                item.hasInverseGapism -> tradingColors.violet
                item.activeDirection != null -> retColor.copy(alpha = 0.45f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            // Symbol + Direction + Score header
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
                        text = item.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = "${item.group.label} · ${item.timeframe.label}",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (tp.isLong) tradingColors.bullishContainer else tradingColors.bearishContainer
                    ) {
                        Text(
                            text = if (tp.isLong) "LONG" else "SHORT",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (tp.isLong) tradingColors.bullish else tradingColors.bearish,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = "Score ${item.confluenceScore}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Screenshot Row 1: +XX.XX% Current return   [XXX% Progress]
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
                        text = String.format(Locale.US, "%+.2f%%", tp.currentReturnPct),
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
                        text = String.format(Locale.US, "%.0f%% Progress", tp.progressPct.coerceIn(-150.0, 999.0)),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = retColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                    )
                }
            }

            // Screenshot Row 2: Visual SL ↔ Entry ↔ Target bar with marker triangle
            MmcProgressBar(
                progressPct = tp.progressPct,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp)
            )

            // Screenshot Row 3: Trail SL | Entry | Target (T1)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = tp.trailLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "$curr${fmtPrice(tp.trailSl)}",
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
                        text = "$curr${fmtPrice(tp.entryPrice)}",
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
                        text = "$curr${fmtPrice(tp.t1)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = tradingColors.bullish
                    )
                }
            }

            // Screenshot Row 4: T2 · T3 · R:R · Orig SL metadata
            Text(
                text = "T2 $curr${fmtPrice(tp.t2)} · T3 $curr${fmtPrice(tp.t3)} · R:R 1:${fmtClean(tp.rrRatio)} · Orig SL $curr${fmtPrice(tp.origSl)}",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // Screenshot Row 5: Confluence setup line + compact 11-concept pill badges
            Text(
                text = "${item.headlineSummary} — $coreSummary",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                item.checks.filter { it.id != MmcConceptId.RMS_CMS && it.id != MmcConceptId.BAR_REPLAY }
                    .forEach { chk ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = when {
                                chk.passed && chk.id == MmcConceptId.INVERSE_GAPISM -> tradingColors.violetContainer
                                chk.passed -> tradingColors.bullishContainer.copy(alpha = 0.72f)
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            }
                        ) {
                            Text(
                                text = (if (chk.passed) "✓ " else "· ") + chk.id.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    chk.passed && chk.id == MmcConceptId.INVERSE_GAPISM -> tradingColors.violet
                                    chk.passed -> tradingColors.bullish
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
            }

            // Screenshot Row 6: Clock icon + Armed / Triggered / SL to cost / Closed IST + Status Pill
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
                        text = buildTimestampLine(tp),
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
                        text = tp.status.badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = statusFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Actions row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenChart,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mmc_chart_${item.symbol}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Chart", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onSize,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mmc_size_${item.symbol}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Calculate,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Size", maxLines = 1)
                }
                Button(
                    onClick = onTrade,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mmc_trade_${item.symbol}")
                ) {
                    Text("Trade", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun MmcProgressBar(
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

        // Background track
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(0f, barTop),
            size = Size(w, barH),
            cornerRadius = CornerRadius(barH / 2f, barH / 2f)
        )

        // Clamp visual position between -100% (SL left) and +100% (T1 right)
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

        // Center Entry tick mark
        drawLine(
            color = centerTickColor,
            start = Offset(midX, barTop - 3.dp.toPx()),
            end = Offset(midX, barTop + barH + 2.dp.toPx()),
            strokeWidth = 1.4.dp.toPx()
        )

        // Downward triangle pointer above current marker position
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

private fun buildTimestampLine(tp: MmcTradePlan): String {
    val parts = mutableListOf("Armed ${tp.armedIst}")
    tp.triggeredIst?.let { parts += "Triggered $it" }
    tp.slToCostIst?.let {
        if (it == tp.triggeredIst) parts += "SL to cost (at fill)"
        else parts += "SL to cost $it"
    }
    tp.closedIst?.let {
        if (it == tp.triggeredIst) parts += "Closed same bar"
        else parts += "Closed $it"
    }
    if (tp.closedIst == null && tp.validTillIst.isNotBlank() && tp.validTillIst != "—") {
        parts += "Valid till ${tp.validTillIst}"
    }
    return parts.joinToString(" · ")
}

@Composable
private fun MmcRmsCalculatorContent(
    mode: MmcTradingMode,
    onSelectMode: (MmcTradingMode) -> Unit,
    presetLabel: String,
    capitalText: String,
    riskPctText: String,
    entryText: String,
    slText: String,
    atrText: String,
    deltaText: String,
    lotText: String,
    onCapitalChange: (String) -> Unit,
    onRiskPctChange: (String) -> Unit,
    onEntryChange: (String) -> Unit,
    onSlChange: (String) -> Unit,
    onAtrChange: (String) -> Unit,
    onDeltaChange: (String) -> Unit,
    onLotChange: (String) -> Unit,
    onApplyExample: (isScalp: Boolean) -> Unit,
    contentPadding: PaddingValues
) {
    val tradingColors = LocalTradingColors.current
    val input = remember(capitalText, riskPctText, entryText, slText, atrText, deltaText, lotText, mode) {
        MmcSizingInput(
            capital = capitalText.toDoubleOrNull() ?: 0.0,
            riskPct = riskPctText.toDoubleOrNull() ?: 1.0,
            entryPrice = entryText.toDoubleOrNull() ?: 0.0,
            structuralSl = slText.toDoubleOrNull() ?: 0.0,
            atr14 = atrText.toDoubleOrNull() ?: 0.0,
            mode = mode,
            optionDelta = deltaText.toDoubleOrNull() ?: 0.50,
            lotSize = lotText.toIntOrNull() ?: 1
        )
    }
    val res = remember(input) { MmcFrameworkEngine.calculatePositionSize(input) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "rms_header") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "RMS & CMS Position-Sizing Math",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Active preset: $presetLabel · Formula: (Capital × Risk%) ÷ |Entry − Hard SL|",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onApplyExample(true) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mmc_preset_scalp")
                        ) {
                            Text("Example A: 5m Nifty", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { onApplyExample(false) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mmc_preset_swing")
                        ) {
                            Text("Example B: 1H Equity", maxLines = 1)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MmcTradingMode.entries.forEach { m ->
                            FilterChip(
                                selected = mode == m,
                                onClick = { onSelectMode(m) },
                                label = { Text("${m.shortLabel} (${m.atrBufferRangeLabel})", maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumField("Capital (₹/$)", capitalText, onCapitalChange, Modifier.weight(1f))
                        NumField("Risk %", riskPctText, onRiskPctChange, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumField("Entry Price", entryText, onEntryChange, Modifier.weight(1f))
                        NumField("Wick SL", slText, onSlChange, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumField("ATR (14)", atrText, onAtrChange, Modifier.weight(1f))
                        NumField("ATM Delta", deltaText, onDeltaChange, Modifier.weight(1f))
                        NumField("Lot Size", lotText, onLotChange, Modifier.weight(1f))
                    }
                }
            }
        }

        item(key = "rms_output") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, tradingColors.violet.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!res.isValid) {
                        Text(
                            text = res.errorMessage ?: "Invalid inputs",
                            color = tradingColors.bearish,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        Text(
                            text = if (res.isLong) "LONG SIZING RESULT" else "SHORT SIZING RESULT",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (res.isLong) tradingColors.bullish else tradingColors.bearish
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            PriceMetric("Risk Budget", fmtPrice(res.riskAmount), isDanger = true)
                            PriceMetric("Struct Dist", fmtPrice(res.structuralDistance))
                            PriceMetric("ATR Buffer", fmtPrice(res.atrBuffer))
                            PriceMetric("Hard SL", fmtPrice(res.hardSl), isDanger = true)
                        }
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            PriceMetric("Spot/Fut Qty", "${res.wholeUnits} (${fmtClean(res.rawUnits)})", isBull = true)
                            PriceMetric("Opt Risk/pt", fmtPrice(res.optionRiskPoints))
                            PriceMetric("Opt Lots", "${res.lotCount} (${res.lotRoundedOptionQty} qty)", isBull = true)
                        }
                        Text(
                            text = String.format(
                                Locale.US,
                                "Max loss at rounded lots: %.0f · Notional: %.0f · Est. RT fee (0.03%%): %.2f",
                                res.maxLossAtLots,
                                res.positionValue,
                                res.estimatedFees
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        HorizontalDivider()
                        Text(
                            text = "Multi-R Target Ladder",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            PriceMetric("1:2 R:R", fmtPrice(res.target1to2), isBull = true)
                            PriceMetric("1:2.5", fmtPrice(res.target1to2_5), isBull = true)
                            PriceMetric("1:3", fmtPrice(res.target1to3), isBull = true)
                            PriceMetric("1:5+", fmtPrice(res.target1to5), isBull = true)
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = tradingColors.amberContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "CMS Discipline: Max ${mode.maxTradesPerDay} trades/day · Mandatory 24h cool-off after ${mode.maxLossesBeforeCooloff} consecutive losses · Round option lots DOWN to protect risk cap.",
                                style = MaterialTheme.typography.labelSmall,
                                color = tradingColors.amber,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MmcAllConceptsGuideContent(contentPadding: PaddingValues) {
    val tradingColors = LocalTradingColors.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "research_note") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = tradingColors.violetContainer.copy(alpha = 0.6f),
                border = BorderStroke(1.dp, tradingColors.violet.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Independent Research Summary",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = tradingColors.violet
                    )
                    Text(
                        text = "MMC (Mirror Market Concept) is a proprietary retail framework popularized by Candle King (Adeesh Gherawal). It maps directly to Wyckoff, VSA, classic gap theory, and SMC/ICT.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "• Inverse Gapism parallels ICT Inverse Fair Value Gaps (IFVG): a broken gap flips polarity.\n• QFL is used both as high-volume base flips ('Quantity Following Line') and Quasimodo / Quick Fall Level reversals.\n• CCP appears as 'Confirmation Candle Pattern' and in some summaries as 'Change of Character / Core Control Point'.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item(key = "asset_matrix_header") {
            Text(
                text = "Asset-Class Adaptation (IST Windows)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(MmcFrameworkEngine.assetProfiles, key = { it.group.name }) { profile ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = profile.marketTitle,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = profile.sessionLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(text = "Gaps: ${profile.gapNote}", style = MaterialTheme.typography.bodySmall)
                    Text(text = "Volume: ${profile.volumeNote}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = "Windows: ${profile.windowsIstLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = tradingColors.bullish,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Derivatives: ${profile.derivativesRule}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item(key = "catalog_header") {
            Text(
                text = "All MMC Concepts Explained",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        items(MmcFrameworkEngine.conceptCatalog, key = { it.id.name }) { guide ->
            MmcConceptGuideCard(guide)
        }

        item(key = "mmc_disclaimer") {
            Text(
                text = "Educational overview only, not financial advice. Always validate any rule-based setup across 100+ Bar Replay trades with realistic STT/CTT, brokerage, and slippage.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun MmcConceptGuideCard(guide: MmcConceptGuide) {
    val tradingColors = LocalTradingColors.current
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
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
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = tradingColors.violet,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = guide.id.fullName,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = guide.phaseGroup,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Text(
                text = "MMC View: ${guide.proprietaryView}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = "Traditional Equivalent: ${guide.traditionalEquivalent}",
                style = MaterialTheme.typography.labelSmall,
                color = tradingColors.bullish,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = "Note: ${guide.researchNote}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun NumField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = { s -> if (s.all { it.isDigit() || it == '.' }) onValueChange(s) },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}

@Composable
private fun PriceMetric(
    label: String,
    value: String,
    isBull: Boolean = false,
    isDanger: Boolean = false
) {
    val tradingColors = LocalTradingColors.current
    val fg = when {
        isBull -> tradingColors.bullish
        isDanger -> tradingColors.bearish
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = fg
        )
    }
}

private fun fmtPrice(v: Double): String =
    if (abs(v) >= 100.0) String.format(Locale.US, "%.2f", v) else String.format(Locale.US, "%.4f", v)

private fun fmtClean(v: Double): String =
    if (v % 1.0 == 0.0) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.2f", v)
