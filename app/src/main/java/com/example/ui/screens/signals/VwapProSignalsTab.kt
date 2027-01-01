package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.example.domain.analysis.VwapAssetGroup
import com.example.domain.analysis.VwapBandsConfig
import com.example.domain.analysis.VwapConfirmedCandleSignal
import com.example.domain.analysis.VwapMarketRegime
import com.example.domain.analysis.VwapScanRow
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

private val VWAP_SCAN_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.of("Asia/Kolkata"))

private val VWAP_TAB_TIMEFRAMES = listOf(
    Timeframe.M5,
    Timeframe.M15,
    Timeframe.H1,
    Timeframe.D1
)

/**
 * Self-contained UI state for the dedicated **VWAP Pro** tab inside the Signals screen.
 */
data class VwapProSignalsTabState(
    val isScanning: Boolean = false,
    val timeframe: Timeframe = Timeframe.M15,
    val selectedGroup: VwapAssetGroup? = null,
    val onlyWithSignals: Boolean = false,
    val searchQuery: String = "",
    val rows: List<VwapScanRow> = emptyList(),
    val candleSignalsBySymbol: Map<String, VwapConfirmedCandleSignal> = emptyMap(),
    val config: VwapBandsConfig = VwapBandsConfig(),
    val showConfirmedCandles: Boolean = true,
    val lastScannedAtMillis: Long? = null
) {
    val activeSignalsCount: Int
        get() = rows.count { row ->
            row.latestSignal != null ||
                row.latestAlert != null ||
                (showConfirmedCandles && candleSignalsBySymbol.containsKey(row.symbol.uppercase(Locale.US)))
        }
}

@Composable
fun VwapProSignalsTab(
    state: VwapProSignalsTabState,
    onSelectTimeframe: (Timeframe) -> Unit,
    onSelectGroup: (VwapAssetGroup?) -> Unit,
    onToggleOnlyWithSignals: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onScanNow: () -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onTradeSignal: (
        symbol: String,
        isLong: Boolean,
        entry: Double,
        stopLoss: Double,
        target: Double,
        strategyTag: String,
        tickSize: Double
    ) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 24.dp),
    quotesBySymbol: Map<String, Instrument> = emptyMap()
) {
    val colors = LocalTradingColors.current

    val filteredRows = remember(
        state.rows,
        state.selectedGroup,
        state.onlyWithSignals,
        state.searchQuery,
        state.candleSignalsBySymbol,
        state.showConfirmedCandles
    ) {
        val group = state.selectedGroup
        val trimmed = state.searchQuery.trim()
        val tokens = if (trimmed.isEmpty()) emptyList() else {
            trimmed.lowercase(Locale.US).split(Regex("\\s+")).filter { it.isNotEmpty() }
        }
        state.rows.filter { row ->
            val groupMatch = group == null || row.assetGroup == group
            val candleSig = if (state.showConfirmedCandles) {
                state.candleSignalsBySymbol[row.symbol.uppercase(Locale.US)]
            } else {
                null
            }
            val signalMatch = !state.onlyWithSignals ||
                row.latestSignal != null ||
                row.latestAlert != null ||
                candleSig != null
            val queryMatch = if (tokens.isEmpty()) {
                true
            } else {
                val searchable = buildString {
                    append(row.symbol).append(' ')
                    append(row.displayName).append(' ')
                    append(row.assetGroup.label).append(' ')
                    append(row.regime.label).append(' ')
                    append(row.regime.shortLabel).append(' ')
                    row.latestSignal?.let {
                        append(it.kind.label).append(' ').append(it.kind.chartTag).append(' ')
                    }
                    row.latestAlert?.let {
                        append(it.kind.shortLabel).append(' ').append(it.message).append(' ')
                    }
                    candleSig?.let {
                        append(it.kind.label).append(' ').append(it.kind.chartTag).append(' ')
                        append(it.confluenceTags.joinToString(" ")).append(' ')
                    }
                }.lowercase(Locale.US)
                tokens.all { token -> searchable.contains(token) }
            }
            groupMatch && signalMatch && queryMatch
        }
    }

    val bandSignalsCount = remember(filteredRows) { filteredRows.count { it.latestSignal != null } }
    val alertsCount = remember(filteredRows) { filteredRows.count { it.latestAlert != null } }
    val candleCount = remember(filteredRows, state.candleSignalsBySymbol, state.showConfirmedCandles) {
        if (!state.showConfirmedCandles) 0
        else filteredRows.count { state.candleSignalsBySymbol.containsKey(it.symbol.uppercase(Locale.US)) }
    }

    var activeSubTab by rememberSaveable { mutableStateOf(PatternSetupsSubTab.SIGNALS) }
    val subTabItems = remember(state.activeSignalsCount) {
        PatternSetupsSubTab.entries.map { tab ->
            SignalSubTabItem(
                key = tab.name,
                label = tab.label,
                count = when (tab) {
                    PatternSetupsSubTab.SIGNALS -> state.activeSignalsCount
                    PatternSetupsSubTab.OPEN -> 0
                    PatternSetupsSubTab.TIERS -> VwapMarketRegime.entries.size
                    PatternSetupsSubTab.JOURNAL -> 0
                    PatternSetupsSubTab.PERFORMANCE -> null
                },
                testTag = "vwap_pro_subtab_${tab.name.lowercase(Locale.US)}"
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        SignalSubTabBar(
            items = subTabItems,
            selectedIndex = activeSubTab.ordinal,
            onSelect = { idx -> activeSubTab = PatternSetupsSubTab.entries[idx] },
            modifier = Modifier.testTag("vwap_pro_subtabs_bar")
        )

        when (activeSubTab) {
            PatternSetupsSubTab.OPEN -> SignalSectionEmptyState(
                title = "No Open VWAP Pro Trades",
                message = "VWAP Pro scans live closed bars. Prepare an order from Signals to track it in Open Positions.",
                modifier = Modifier.fillMaxWidth().padding(24.dp).testTag("vwap_pro_open_empty")
            )
            PatternSetupsSubTab.TIERS -> {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth().testTag("vwap_pro_tiers_list"),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(VwapMarketRegime.entries, key = { "vwap_tier_${it.name}" }) { regime ->
                        val count = state.rows.count { it.regime == regime }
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
                                Text(regime.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                Text("$count scanned", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            PatternSetupsSubTab.JOURNAL -> SignalSectionEmptyState(
                title = "No VWAP Pro Journal Entries",
                message = "No closed VWAP Pro trades are logged yet. No metrics are fabricated.",
                modifier = Modifier.fillMaxWidth().padding(24.dp).testTag("vwap_pro_journal_empty")
            )
            PatternSetupsSubTab.PERFORMANCE -> SignalSectionEmptyState(
                title = "No VWAP Pro Performance Data",
                message = "Win rate, R-multiple, and profit factor appear once closed VWAP Pro trades exist.",
                modifier = Modifier.fillMaxWidth().padding(24.dp).testTag("vwap_pro_performance_empty")
            )
            PatternSetupsSubTab.SIGNALS -> {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("vwap_pro_signals_list"),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Header & Scan CTA
                    item(key = "vwap_pro_header") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vwap_pro_tab_header")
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
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = "VWAP Bands Pro Scanner",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                val scannedTime = state.lastScannedAtMillis?.let {
                                    "Updated ${VWAP_SCAN_TIME_FMT.format(Instant.ofEpochMilli(it))} IST"
                                } ?: "Tap Scan to evaluate loaded closed bars"
                                Text(
                                    text = "±${String.format(Locale.US, "%.1f", state.config.mult1)} / ±${String.format(Locale.US, "%.1f", state.config.mult2)} / ±${String.format(Locale.US, "%.1f", state.config.mult3)} SD · $scannedTime",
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
                            modifier = Modifier.testTag("vwap_pro_tab_scan_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Scan VWAP Bands Pro",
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
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SummaryStat(label = "Scanned", value = "${filteredRows.size}", color = MaterialTheme.colorScheme.onSurface)
                        SummaryStat(label = "Band Sigs", value = "$bandSignalsCount", color = colors.bullish)
                        SummaryStat(label = "Candles", value = "$candleCount", color = MaterialTheme.colorScheme.primary)
                        SummaryStat(label = "Alerts", value = "$alertsCount", color = colors.amber)
                    }
                }
            }
        }

        // Timeframe + Signals-only toggle + Search
        item(key = "vwap_pro_filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    VWAP_TAB_TIMEFRAMES.forEach { tf ->
                        FilterChip(
                            selected = state.timeframe == tf,
                            onClick = { onSelectTimeframe(tf) },
                            label = { Text(tf.label) },
                            modifier = Modifier.testTag("vwap_pro_tab_tf_${tf.name.lowercase(Locale.US)}")
                        )
                    }
                    FilterChip(
                        selected = state.onlyWithSignals,
                        onClick = onToggleOnlyWithSignals,
                        label = { Text("Signals Only") },
                        modifier = Modifier.testTag("vwap_pro_tab_only_signals")
                    )
                }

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
                        label = { Text("All") },
                        modifier = Modifier.testTag("vwap_pro_tab_group_all")
                    )
                    VwapAssetGroup.entries.forEach { group ->
                        FilterChip(
                            selected = state.selectedGroup == group,
                            onClick = { onSelectGroup(group) },
                            label = { Text(group.label) },
                            modifier = Modifier.testTag("vwap_pro_tab_group_${group.key.lowercase(Locale.US)}")
                        )
                    }
                }

                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = { Text("Search symbol, +1SD, REJ, DOJI, ENG, alert...") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = if (state.searchQuery.isNotEmpty()) {
                        {
                            IconButton(
                                onClick = { onSearchQueryChange("") },
                                modifier = Modifier.testTag("vwap_pro_tab_search_clear")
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
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vwap_pro_tab_search_input")
                )
            }
        }

        if (filteredRows.isEmpty() && !state.isScanning) {
            item(key = "vwap_pro_empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val emptyTitle = when {
                        state.rows.isEmpty() -> "No VWAP Scans Yet"
                        state.onlyWithSignals -> "No Active VWAP Signals"
                        else -> "No Matching Instruments"
                    }
                    val emptySubtitle = when {
                        state.rows.isEmpty() -> "Tap Scan to evaluate loaded closed candles across NSE/BSE, MCX, Crypto, Forex, and US Equities on ${state.timeframe.label}."
                        state.onlyWithSignals -> "No scanned symbols currently have a VWAP band signal, alert, or confirmed candlestick setup. Toggle off Signals Only to view all scanned instruments."
                        else -> "Try clearing your search or switching market group or timeframe."
                    }
                    EmptyStatePanel(
                        icon = Icons.Rounded.AutoGraph,
                        title = emptyTitle,
                        subtitle = emptySubtitle
                    )
                    if (state.rows.isEmpty()) {
                        Button(
                            onClick = onScanNow,
                            enabled = !state.isScanning,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("vwap_pro_empty_scan_btn")
                        ) {
                            Text("Scan Closed Bars")
                        }
                    } else if (state.onlyWithSignals) {
                        OutlinedButton(
                            onClick = onToggleOnlyWithSignals,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("vwap_pro_show_all_btn")
                        ) {
                            Text("Show All Scanned")
                        }
                    }
                }
            }
        } else {
            items(items = filteredRows, key = { "${it.segment.name}_${it.symbol}" }) { row ->
                val candleSig = if (state.showConfirmedCandles) {
                    state.candleSignalsBySymbol[row.symbol.uppercase(Locale.US)]
                } else {
                    null
                }
                VwapProSignalCard(
                    row = row,
                    candleSignal = candleSig,
                    timeframe = state.timeframe,
                    liveInstrument = quotesBySymbol[row.symbol.uppercase(Locale.US)],
                    fallbackScannedAtMillis = state.lastScannedAtMillis,
                    onOpenChart = { onOpenChart(row.symbol, state.timeframe.name) },
                    onTradeSignal = onTradeSignal
                )
            }
        }
    }
            }
        }
    }
}

@Composable
private fun VwapProSignalCard(
    row: VwapScanRow,
    candleSignal: VwapConfirmedCandleSignal?,
    timeframe: Timeframe,
    liveInstrument: Instrument?,
    fallbackScannedAtMillis: Long?,
    onOpenChart: () -> Unit,
    onTradeSignal: (
        symbol: String,
        isLong: Boolean,
        entry: Double,
        stopLoss: Double,
        target: Double,
        strategyTag: String,
        tickSize: Double
    ) -> Unit
) {
    val colors = LocalTradingColors.current
    val regimeColor = when (row.regime) {
        VwapMarketRegime.TREND_UP -> colors.bullish
        VwapMarketRegime.TREND_DOWN -> colors.bearish
        VwapMarketRegime.BALANCED_RANGE -> colors.amber
        VwapMarketRegime.COMPRESSION -> MaterialTheme.colorScheme.tertiary
        VwapMarketRegime.OPENING_NOISE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    fun fmt(v: Double): String = if (row.tickSize < 0.01) {
        String.format(Locale.US, "%.4f", v)
    } else {
        String.format(Locale.US, "%.2f", v)
    }

    val primaryBandSig = row.latestSignal
    val tradeIsLong = primaryBandSig?.kind?.isLong ?: candleSignal?.isLong
    val tradeEntry = primaryBandSig?.price ?: candleSignal?.price
    val tradeSl = primaryBandSig?.stopLoss ?: candleSignal?.stopLoss
    val tradeT1 = primaryBandSig?.target1 ?: candleSignal?.target1
    val tradeT2 = primaryBandSig?.target2 ?: candleSignal?.target2
    val tradeTag = primaryBandSig?.kind?.chartTag ?: candleSignal?.kind?.chartTag
    val rawArmedTs = primaryBandSig?.timestampMillis ?: candleSignal?.timestampMillis ?: fallbackScannedAtMillis
    val armedAtMillis = rawArmedTs?.takeIf { it > 0L } ?: remember(row.symbol, timeframe) { System.currentTimeMillis() }
    val liveLtp = liveInstrument?.ltp?.toDouble()?.takeIf { it > 0.0 } ?: row.ltp

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("vwap_pro_signal_card_${row.symbol.lowercase(Locale.US)}")
    ) {
        Column(
            modifier = Modifier.padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 1. Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = row.symbol,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        PillBadge(row.assetGroup.label, MaterialTheme.colorScheme.primary)
                        PillBadge(row.regime.shortLabel, regimeColor)
                    }
                    Text(
                        text = "${row.displayName} · ${timeframe.label} · ${row.anchorLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "${row.currencySymbol}${fmt(row.ltp)}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val zColor = when {
                        row.zScore >= 2.0 -> colors.bearish
                        row.zScore <= -2.0 -> colors.bullish
                        row.zScore >= 1.0 -> colors.bullish
                        row.zScore <= -1.0 -> colors.bearish
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(
                        text = "Z ${String.format(Locale.US, "%+.2fσ", row.zScore)}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = zColor
                    )
                }
            }

            // 2. Metrics + context tags
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "VWAP ${row.currencySymbol}${fmt(row.vwap)}",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "1σ ${String.format(Locale.US, "%.2f%%", row.sdPct)}",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!row.isPercentageFallback) {
                    Text(
                        text = "RVOL ${String.format(Locale.US, "%.2f", row.rvol)}x",
                        style = MonoPriceSmall,
                        color = if (row.rvol >= 1.5) colors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    PillBadge("FIXED %", colors.amber)
                }
                if (row.isExpanding) {
                    PillBadge("EXPAND", Color(0xFF00B8D4))
                }
            }

            // 3. VWAP Band Signal block
            primaryBandSig?.let { sig ->
                val sigColor = if (sig.kind.isLong) colors.bullish else colors.bearish
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = sigColor.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, sigColor.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${sig.kind.chartTag} · ${sig.kind.label}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = sigColor
                            )
                            Text(
                                text = "${sig.confidenceScore}% · R:R ${String.format(Locale.US, "%.2f", sig.rrToT1)}",
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold,
                                color = sigColor
                            )
                        }
                        Text(
                            text = "Entry ${fmt(sig.price)} · SL ${fmt(sig.stopLoss)} · T1 ${fmt(sig.target1)} · T2 ${fmt(sig.target2)}",
                            style = MonoPriceSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (sig.reason.isNotBlank()) {
                            Text(
                                text = sig.reason,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 4. Confirmed Candlestick Confluence block
            candleSignal?.let { cs ->
                val csColor = if (cs.isLong) colors.bullish else colors.bearish
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = csColor.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, csColor.copy(alpha = 0.28f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${cs.kind.chartTag} · ${cs.kind.label}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = csColor
                            )
                            Text(
                                text = "${cs.confidenceScore}%",
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold,
                                color = csColor
                            )
                        }
                        Text(
                            text = "Entry ${fmt(cs.price)} · SL ${fmt(cs.stopLoss)} · T1 ${fmt(cs.target1)} · ${cs.confluenceTags.joinToString(" · ")}",
                            style = MonoPriceSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 5. Latest alert strip
            row.latestAlert?.let { alert ->
                val alertCol = if (alert.kind.isBullish) colors.bullish else colors.bearish
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PillBadge(alert.kind.shortLabel, alertCol)
                    Text(
                        text = alert.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 5b. Center-Zero Stop — Entry — Target (T1/T2/T3) Progress Slider & Armed/Triggered/Closed Timing
            if (tradeIsLong != null && tradeEntry != null && tradeSl != null && tradeT1 != null && tradeTag != null) {
                val levels = remember(tradeEntry, tradeSl, tradeT1, tradeT2, tradeIsLong) {
                    SignalLifecycleMath.deriveTargets(
                        entry = tradeEntry,
                        stop = tradeSl,
                        target1 = tradeT1,
                        explicitT2 = tradeT2,
                        isLong = tradeIsLong
                    )
                }
                val stopState = remember(row.symbol, timeframe, tradeTag, tradeEntry, tradeSl, levels.t1, tradeIsLong, liveLtp, armedAtMillis) {
                    val nowEvalMs = System.currentTimeMillis()
                    SignalStopManager.evaluateMonotonic(
                        key = "vwap_pro:${row.symbol}_${timeframe.name}_${tradeTag}_$armedAtMillis",
                        entry = tradeEntry,
                        currentStop = tradeSl,
                        initialStop = tradeSl,
                        target1 = levels.t1,
                        isLong = tradeIsLong,
                        livePrice = liveLtp,
                        nowMillis = nowEvalMs,
                        armedAtMillis = armedAtMillis,
                        canTrigger = com.example.domain.engine.MarketClock.isExchangeOpenForSignals(
                            segment = row.segment,
                            nowMillis = nowEvalMs,
                            instrumentType = liveInstrument?.type ?: com.example.domain.model.InstrumentType.STOCK
                        )
                    )
                }
                val progress = remember(tradeEntry, stopState.effectiveStop, levels.t1, liveLtp, tradeIsLong) {
                    SignalProgressMath.compute(
                        entry = tradeEntry,
                        stop = stopState.effectiveStop,
                        target = levels.t1,
                        liveLtp = liveLtp,
                        isLong = tradeIsLong
                    )
                }
                val lifecycle = remember(stopState, levels.t3, liveLtp, tradeIsLong) {
                    SignalLifecycleMath.evaluateLiveState(
                        stopState = stopState,
                        t3 = levels.t3,
                        livePrice = liveLtp,
                        isLong = tradeIsLong
                    )
                }
                val closedAtMillis = remember(row.symbol, tradeTag, armedAtMillis, lifecycle.isClosed, stopState.triggeredAtMillis) {
                    SignalStopManager.resolveClosedAt(
                        key = "vwap_pro:${row.symbol}_${timeframe.name}_${tradeTag}_$armedAtMillis",
                        isClosed = lifecycle.isClosed,
                        triggeredAtMillis = stopState.triggeredAtMillis
                    )
                }
                val validTillText = remember(row.symbol, row.segment, stopState.effectiveStop, tradeIsLong) {
                    com.example.ui.components.formatValidTillInstant(
                        expiresAtMillis = null,
                        segment = row.segment,
                        stopPrice = stopState.effectiveStop,
                        isLong = tradeIsLong
                    )
                }
                val secondaryNote = SignalLifecycleMath.formatSecondaryTargetsNote(
                    levels = levels,
                    formatPrice = { "${row.currencySymbol}${fmt(it)}" },
                    originalStopText = if (stopState.hasStopMoved) "${row.currencySymbol}${fmt(tradeSl)}" else null,
                    extraSuffix = lifecycle.closedReason
                )

                StopEntryTargetProgressSection(
                    metrics = progress,
                    stopText = "${row.currencySymbol}${fmt(stopState.effectiveStop)}",
                    entryText = "${row.currencySymbol}${fmt(tradeEntry)}",
                    targetText = "${row.currencySymbol}${fmt(levels.t1)}",
                    stopLabel = stopState.stopLabel("Stop"),
                    entryLabel = "Entry",
                    targetLabel = "Target",
                    secondaryTargetsNote = secondaryNote,
                    modifier = Modifier.testTag("vwap_pro_progress_${row.symbol.lowercase(Locale.US)}")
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
                    modifier = Modifier.testTag("vwap_pro_lifecycle_${row.symbol.lowercase(Locale.US)}")
                )
            }

            HorizontalDivider(color = colors.border.copy(alpha = 0.55f))

            // 6. Action row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onOpenChart,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("vwap_pro_open_chart_${row.symbol.lowercase(Locale.US)}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text("Open Chart", maxLines = 1)
                }
                if (tradeIsLong != null && tradeEntry != null && tradeSl != null && tradeT1 != null && tradeTag != null) {
                    val btnColor = if (tradeIsLong) colors.bullish else colors.bearish
                    Button(
                        onClick = {
                            onTradeSignal(
                                row.symbol,
                                tradeIsLong,
                                tradeEntry,
                                tradeSl,
                                tradeT1,
                                tradeTag,
                                row.tickSize
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = btnColor),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("vwap_pro_trade_${row.symbol.lowercase(Locale.US)}")
                    ) {
                        Text(
                            text = if (tradeIsLong) "Buy $tradeTag" else "Sell $tradeTag",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryStat(label: String, value: String, color: Color) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoPriceSmall,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

@Composable
private fun PillBadge(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.16f)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = color,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
