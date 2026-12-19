package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.analysis.MultiEstimatorVolSnapshot
import com.example.domain.analysis.RvConeBucket
import com.example.domain.analysis.VrpBacktestImpactComparison
import com.example.domain.analysis.VrpRegimeTag
import com.example.domain.analysis.VrpScanRow
import com.example.domain.analysis.VrpSegmentFilter
import com.example.domain.analysis.VrpSignalFilterConfig
import com.example.domain.analysis.VrpTradeMode
import com.example.domain.model.MarketSegment
import com.example.domain.model.PaperBook
import com.example.domain.signal.Timeframe
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

data class VrpScannerUiState(
    val rows: List<VrpScanRow> = emptyList(),
    val tradeMode: VrpTradeMode = VrpTradeMode.ALL,
    val segmentFilter: VrpSegmentFilter = VrpSegmentFilter.ALL,
    val selectedSymbol: String? = null,
    val targetBook: PaperBook = PaperBook.MAIN,
    val timeframe: Timeframe = Timeframe.M5,
    val isScanning: Boolean = false,
    val lastScannedLabel: String = "",
    val liveIvCount: Int = 0
) {
    val filteredRows: List<VrpScanRow>
        get() = rows.filter { row ->
            val segOk = segmentFilter.matches(row.segment)
            val modeOk = when (tradeMode) {
                VrpTradeMode.ALL -> true
                VrpTradeMode.BUYER -> row.isBuyerSetup
                VrpTradeMode.SELLER -> row.isSellerSetup
            }
            segOk && modeOk
        }

    val buyerCount: Int get() = rows.count { segmentFilter.matches(it.segment) && it.isBuyerSetup }
    val sellerCount: Int get() = rows.count { segmentFilter.matches(it.segment) && it.isSellerSetup }
    val gapWarningCount: Int get() = rows.count { segmentFilter.matches(it.segment) && it.isHighGapWarning }
}

/**
 * Compact Multi-Estimator card (YZ / GK / Parkinson / Jump Ratio / Gap vs Chop / RV Cone)
 * embedded right inside the Volatility Dashboard tab.
 */
@Composable
fun MultiEstimatorVolCard(
    multi: MultiEstimatorVolSnapshot,
    liveIvPercent: Double? = null,
    modifier: Modifier = Modifier
) {
    val tc = LocalTradingColors.current
    val jumpColor = when {
        multi.isContinuousMarket -> tc.cryptoCyan
        multi.jumpRatio >= 1.25 -> tc.bearish
        multi.jumpRatio >= 1.12 -> tc.amber
        else -> tc.bullish
    }
    val accelColor = when {
        multi.rvAccelRatio >= 1.08 -> tc.bullish
        multi.rvAccelRatio <= 0.88 -> tc.violet
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tc.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("vrp_multi_estimator_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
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
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = null,
                        tint = tc.cryptoCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Multi-Estimator RV (YZ / GK / PK)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = jumpColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = multi.rvDriverLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = jumpColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // 4-tile estimator strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                EstimatorTile("YANG-ZHANG", "${fmt1(multi.yzRv)}%", "5b: ${fmt1(multi.yz5dRv)}%", tc.bullish, Modifier.weight(1f))
                EstimatorTile("GARMAN-KLASS", "${fmt1(multi.gkRv)}%", "Intraday", tc.cryptoCyan, Modifier.weight(1f))
                EstimatorTile("PARKINSON", "${fmt1(multi.parkinsonRv)}%", "High-Low", tc.violet, Modifier.weight(1f))
                EstimatorTile(
                    label = if (multi.isContinuousMarket) "RV ACCEL" else "JUMP YZ/GK",
                    value = if (multi.isContinuousMarket) "${fmt2(multi.rvAccelRatio)}x" else "${fmt2(multi.jumpRatio)}x",
                    sub = if (multi.isContinuousMarket) "5b / 20b" else "Accel ${fmt2(multi.rvAccelRatio)}x",
                    accent = if (multi.isContinuousMarket) accelColor else jumpColor,
                    modifier = Modifier.weight(1f)
                )
            }

            // Gap vs Chop Variance Share Bar
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (multi.isContinuousMarket) "Continuous Session (No Overnight Gap)"
                        else "Overnight Gap ${fmt1(multi.gapSharePct)}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (multi.gapSharePct >= 35.0 && !multi.isContinuousMarket) tc.bearish
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Intraday Chop ${fmt1(multi.chopSharePct)}%",
                        style = MonoPriceSmall,
                        color = tc.cryptoCyan
                    )
                }
                GapVsChopBar(
                    gapSharePct = multi.gapSharePct,
                    gapColor = tc.amber,
                    chopColor = tc.cryptoCyan,
                    trackColor = tc.border,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                )
            }

            // RV Cone Canvas
            if (multi.coneBuckets.size >= 2) {
                RvConeChartCanvas(
                    buckets = multi.coneBuckets,
                    liveIvPercent = liveIvPercent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp)
                        .testTag("vrp_rv_cone_canvas")
                )
            }

            Text(
                text = multi.pricingModelNote,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Full Multi-Asset Volatility & VRP Scanner list items rendered directly inside
 * the Volatility tab's LazyColumn when "VRP Scanner" mode is active.
 */
fun LazyListScope.vrpScannerItems(
    state: VrpScannerUiState,
    onSelectMode: (VrpTradeMode) -> Unit,
    onSelectSegment: (VrpSegmentFilter) -> Unit,
    onSelectBook: (PaperBook) -> Unit,
    onSelectRow: (String) -> Unit,
    onScan: (forceLiveChains: Boolean) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onOpenOptionChain: (underlying: String, initialTab: Int) -> Unit,
    onRequestPaperOrder: (VrpScanRow) -> Unit
) {
    // 1. Controls Header Card
    item(key = "vrp_controls") {
        VrpScannerControlsCard(
            state = state,
            onSelectMode = onSelectMode,
            onSelectSegment = onSelectSegment,
            onSelectBook = onSelectBook,
            onScan = onScan
        )
    }

    // 2. KPI Strip
    item(key = "vrp_kpis") {
        val tc = LocalTradingColors.current
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            EstimatorTile("BUYER SETUPS", "${state.buyerCount}", "Cheap IV / Accel", tc.bullish, Modifier.weight(1f))
            EstimatorTile("SELLER SETUPS", "${state.sellerCount}", "Rich IV / Spread", tc.amber, Modifier.weight(1f))
            EstimatorTile("GAP WARNINGS", "${state.gapWarningCount}", "Intraday Only", tc.bearish, Modifier.weight(1f))
            EstimatorTile("LIVE IV", "${state.liveIvCount}", state.targetBook.shortLabel, tc.cryptoCyan, Modifier.weight(1f))
        }
    }

    // 3. Selected row RV Cone spotlight
    val focusedRow = state.filteredRows.firstOrNull { it.symbol == state.selectedSymbol }
        ?: state.filteredRows.firstOrNull()
    if (focusedRow != null) {
        item(key = "vrp_focus_cone") {
            MultiEstimatorVolCard(
                multi = focusedRow.vol,
                liveIvPercent = focusedRow.liveAtmIvPercent,
                modifier = Modifier.testTag("vrp_focus_cone_${focusedRow.symbol}")
            )
        }
    }

    // 4. Scanner Rows
    val visible = state.filteredRows
    if (visible.isEmpty()) {
        item(key = "vrp_empty") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, LocalTradingColors.current.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = if (state.isScanning) "Scanning multi-asset volatility..." else "No matching VRP setups",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Tap Scan Live IV to evaluate NSE/BSE, MCX, Crypto & FX instruments with Yang-Zhang, Garman-Klass & Parkinson estimators.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!state.isScanning) {
                        Button(
                            onClick = { onScan(true) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("vrp_empty_scan_btn")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Scan Live IV")
                        }
                    }
                }
            }
        }
    } else {
        items(visible, key = { "vrp_row_${it.symbol}" }) { row ->
            VrpScanRowCard(
                row = row,
                isSelected = row.symbol == focusedRow?.symbol,
                targetBook = state.targetBook,
                timeframe = state.timeframe,
                onSelect = { onSelectRow(row.symbol) },
                onOpenChart = onOpenChart,
                onOpenOptionChain = onOpenOptionChain,
                onExecuteOrder = { onRequestPaperOrder(row) }
            )
        }
    }
}

@Composable
private fun VrpScannerControlsCard(
    state: VrpScannerUiState,
    onSelectMode: (VrpTradeMode) -> Unit,
    onSelectSegment: (VrpSegmentFilter) -> Unit,
    onSelectBook: (PaperBook) -> Unit,
    onScan: (Boolean) -> Unit
) {
    val tc = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tc.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("vrp_scanner_controls_card")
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
                    Text(
                        text = "Multi-Asset VRP Scanner",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (state.lastScannedLabel.isNotBlank()) {
                            "Updated ${state.lastScannedLabel} · ${state.rows.size} symbols"
                        } else {
                            "NSE/BSE · MCX (Black-76) · Crypto 24/7 · FX 24/5"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Button(
                    onClick = { onScan(true) },
                    enabled = !state.isScanning,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("vrp_scan_button")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.isScanning) "Scanning" else "Scan")
                }
            }

            if (state.isScanning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            // Mode filter row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VrpTradeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.tradeMode == mode,
                        onClick = { onSelectMode(mode) },
                        label = { Text(mode.label) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("vrp_mode_${mode.name.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = when (mode) {
                                VrpTradeMode.BUYER -> tc.bullishContainer
                                VrpTradeMode.SELLER -> tc.amberContainer
                                VrpTradeMode.ALL -> MaterialTheme.colorScheme.primaryContainer
                            },
                            selectedLabelColor = when (mode) {
                                VrpTradeMode.BUYER -> tc.bullish
                                VrpTradeMode.SELLER -> tc.amber
                                VrpTradeMode.ALL -> MaterialTheme.colorScheme.onPrimaryContainer
                            }
                        )
                    )
                }
            }

            // Segment filter row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                VrpSegmentFilter.entries.forEach { seg ->
                    FilterChip(
                        selected = state.segmentFilter == seg,
                        onClick = { onSelectSegment(seg) },
                        label = { Text(seg.label) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("vrp_seg_${seg.name.lowercase()}")
                    )
                }
            }

            // Target Paper Book selector row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.AccountBalanceWallet,
                    contentDescription = "Target Paper Book",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Book:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                PaperBook.entries.forEach { book ->
                    FilterChip(
                        selected = state.targetBook == book,
                        onClick = { onSelectBook(book) },
                        label = { Text(book.shortLabel) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("vrp_book_${book.id.lowercase()}")
                    )
                }
            }
        }
    }
}

@Composable
private fun VrpScanRowCard(
    row: VrpScanRow,
    isSelected: Boolean,
    targetBook: PaperBook,
    timeframe: Timeframe,
    onSelect: () -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onOpenOptionChain: (underlying: String, initialTab: Int) -> Unit,
    onExecuteOrder: () -> Unit
) {
    val tc = LocalTradingColors.current
    val tagColor = when (row.regimeTag) {
        VrpRegimeTag.BUYER_BREAKOUT -> tc.bullish
        VrpRegimeTag.BUYER_CHEAP_IV -> tc.cryptoCyan
        VrpRegimeTag.SELLER_POSITIONAL -> tc.amber
        VrpRegimeTag.WIDE_IRON_CONDOR -> tc.violet
        VrpRegimeTag.SELLER_INTRADAY_GAP -> tc.bearish
        VrpRegimeTag.NO_EDGE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val isOptionEligible = row.segment.isIndianExchange
    val vrpText = row.vrpYz?.let { signedPct(it) } ?: "RV Only"
    val vrpColor = when {
        row.vrpYz == null -> tc.cryptoCyan
        row.vrpYz <= -0.5 -> tc.bullish
        row.vrpYz >= 1.5 -> tc.amber
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, if (isSelected) tagColor else tc.border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .testTag("vrp_row_card_${row.symbol}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top header: Symbol + Segment + Regime Pill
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
                        text = row.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Text(
                            text = row.segment.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "${row.segment.currencySymbol}${formatSpot(row.spotPrice)}",
                        style = MonoPriceSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = tagColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = row.regimeTag.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = tagColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Metrics grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MiniMetric(
                    label = if (row.hasLiveIv) "LIVE IV" else "MODE",
                    value = row.liveAtmIvPercent?.let { "${fmt1(it)}%" } ?: if (row.vol.isContinuousMarket) "24/7" else "NO IV",
                    color = if (row.hasLiveIv) tc.amber else tc.cryptoCyan,
                    modifier = Modifier.weight(1f)
                )
                MiniMetric(
                    label = "YZ RV",
                    value = "${fmt1(row.vol.yzRv)}%",
                    color = tc.bullish,
                    modifier = Modifier.weight(1f)
                )
                MiniMetric(
                    label = "VRP",
                    value = vrpText,
                    color = vrpColor,
                    modifier = Modifier.weight(1f)
                )
                MiniMetric(
                    label = "ACCEL",
                    value = "${fmt2(row.vol.rvAccelRatio)}x",
                    color = if (row.vol.rvAccelRatio >= 1.05) tc.bullish else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                MiniMetric(
                    label = if (row.vol.isContinuousMarket) "GK RV" else "YZ/GK",
                    value = if (row.vol.isContinuousMarket) "${fmt1(row.vol.gkRv)}%" else "${fmt2(row.vol.jumpRatio)}x",
                    color = if (row.isHighGapWarning) tc.bearish else tc.cryptoCyan,
                    modifier = Modifier.weight(1f)
                )
            }

            // Structure recommendation + optional strike summary
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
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
                            text = row.recommendedStructure,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${if (row.confidenceAdjustment >= 0) "+" else ""}${row.confidenceAdjustment} conf",
                            style = MonoPriceSmall,
                            color = if (row.confidenceAdjustment >= 0) tc.bullish else tc.bearish
                        )
                    }
                    val strikeHint = row.condorSummary ?: row.buyerTradeSummary
                    if (!strikeHint.isNullOrBlank()) {
                        Text(
                            text = strikeHint,
                            style = MonoPriceSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (!row.dteWarning.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = tc.amber,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = row.dteWarning,
                                style = MaterialTheme.typography.labelSmall,
                                color = tc.amber,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Wired Actions: Chart | Option Chain / Builder | Paper Order
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = { onOpenChart(row.symbol, timeframe.name) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("vrp_chart_btn_${row.symbol}")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ShowChart, contentDescription = "Open Chart", modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Chart", maxLines = 1)
                }
                if (isOptionEligible) {
                    OutlinedButton(
                        onClick = { onOpenOptionChain(row.symbol, if (row.isSellerSetup) 1 else 0) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("vrp_chain_btn_${row.symbol}")
                    ) {
                        Text(if (row.isSellerSetup) "Builder" else "Chain", maxLines = 1)
                    }
                }
                Button(
                    onClick = onExecuteOrder,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (row.trendDirection == "BEARISH") tc.bearish else tc.bullish
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("vrp_paper_btn_${row.symbol}")
                ) {
                    Text(
                        text = if (row.trendDirection == "BEARISH") "Sell ${targetBook.shortLabel}" else "Buy ${targetBook.shortLabel}",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Confirmation dialog for 1-tap paper trade dispatch from the VRP Scanner into a chosen PaperBook.
 */
@Composable
fun VrpPaperOrderConfirmDialog(
    row: VrpScanRow,
    book: PaperBook,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val isBearish = row.trendDirection == "BEARISH"
    val sideLabel = if (isBearish) "SELL" else "BUY"
    val productLabel = if (row.isHighGapWarning) "INTRADAY (MIS — Gap Guard)" else "CARRY FORWARD / SWING"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Paper Trade · ${row.symbol}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "$sideLabel ${row.lotSize} unit(s) at Market (${row.segment.currencySymbol}${formatSpot(row.spotPrice)}) into ${book.label} book.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Product: $productLabel",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Regime: ${row.regimeTag.label} · ${row.recommendedStructure}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("vrp_confirm_order_btn")
            ) {
                Text("Place Paper Order")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Side-by-side Before vs After VRP/RV Regime Filter Impact Card inside Strategy Backtester.
 */
@Composable
fun VrpBeforeAfterImpactCard(
    impact: VrpBacktestImpactComparison,
    filterConfig: VrpSignalFilterConfig,
    onToggleFilter: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val tc = LocalTradingColors.current
    val verdictColor = when (impact.verdictLabel) {
        "IMPROVES EDGE", "HIGHER WIN RATE" -> tc.bullish
        "REDUCES DRAWDOWN" -> tc.cryptoCyan
        "OVER-FILTERED" -> tc.bearish
        else -> tc.amber
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, verdictColor.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("bt_vrp_impact_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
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
                    Icon(
                        imageVector = Icons.Rounded.FilterAlt,
                        contentDescription = null,
                        tint = verdictColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "VRP / RV Filter Impact (Before vs After)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = impact.filterSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = verdictColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = impact.verdictLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = verdictColor,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // Comparison Matrix Header
            Row(modifier = Modifier.fillMaxWidth()) {
                Text("Metric", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.3f))
                Text("Before", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                Text("After", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("Delta", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            }
            HorizontalDivider(color = tc.border)

            ImpactRow(
                label = "Trades",
                before = "${impact.baseline.trades}",
                after = "${impact.filtered.trades}",
                delta = "-${impact.baseline.trades - impact.filtered.trades}",
                deltaColor = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ImpactRow(
                label = "Win Rate",
                before = "${fmt1(impact.baseline.winRatePercent)}%",
                after = "${fmt1(impact.filtered.winRatePercent)}%",
                delta = signedPct(impact.deltaWinRatePercent),
                deltaColor = if (impact.deltaWinRatePercent >= 0.0) tc.bullish else tc.bearish
            )
            ImpactRow(
                label = "Profit Factor",
                before = fmt2(impact.baseline.profitFactor),
                after = fmt2(impact.filtered.profitFactor),
                delta = signedNum(impact.deltaProfitFactor),
                deltaColor = if (impact.deltaProfitFactor >= 0.0) tc.bullish else tc.bearish
            )
            ImpactRow(
                label = "Net Return",
                before = signedPct(impact.baseline.netReturnPercent),
                after = signedPct(impact.filtered.netReturnPercent),
                delta = signedPct(impact.deltaNetReturnPercent),
                deltaColor = if (impact.deltaNetReturnPercent >= 0.0) tc.bullish else tc.bearish
            )
            ImpactRow(
                label = "Max Drawdown",
                before = "-${fmt1(impact.baseline.maxDrawdownPercent)}%",
                after = "-${fmt1(impact.filtered.maxDrawdownPercent)}%",
                delta = signedPct(impact.deltaMaxDrawdownPercent),
                deltaColor = if (impact.deltaMaxDrawdownPercent <= 0.0) tc.bullish else tc.bearish
            )

            // Avoided trades summary + live Signals filter sync toggle
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Blocked: ${impact.avoidedLosses} losses avoided · ${impact.avoidedWins} wins skipped",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (impact.avoidedLosses >= impact.avoidedWins) tc.bullish else tc.amber
                        )
                        Text(
                            text = "Apply this VRP/RV filter live in Signals tab",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = filterConfig.enabled,
                        onCheckedChange = onToggleFilter,
                        modifier = Modifier.testTag("bt_vrp_sync_switch")
                    )
                }
            }
        }
    }
}

@Composable
private fun ImpactRow(
    label: String,
    before: String,
    after: String,
    delta: String,
    deltaColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1.3f)
        )
        Text(
            text = before,
            style = MonoPriceSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = after,
            style = MonoPriceSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = delta,
            style = MonoPriceSmall,
            fontWeight = FontWeight.Bold,
            color = deltaColor,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun EstimatorTile(
    label: String,
    value: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val tc = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, tc.border),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MonoPriceMedium,
                color = accent,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MiniMetric(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.Start) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Text(
            text = value,
            style = MonoPriceSmall,
            color = color,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
private fun GapVsChopBar(
    gapSharePct: Double,
    gapColor: Color,
    chopColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    val gapFrac = (gapSharePct / 100.0).toFloat().coerceIn(0f, 1f)
    Canvas(modifier = modifier) {
        drawRoundRect(
            color = trackColor,
            size = size,
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2f, size.height / 2f)
        )
        if (gapFrac > 0f) {
            drawRoundRect(
                color = gapColor,
                size = Size(size.width * gapFrac, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2f, size.height / 2f)
            )
        }
        val chopStart = size.width * gapFrac
        val chopWidth = (size.width - chopStart).coerceAtLeast(0f)
        if (chopWidth > 0f) {
            drawRect(
                color = chopColor,
                topLeft = Offset(chopStart, 0f),
                size = Size(chopWidth, size.height)
            )
        }
    }
}

@Composable
private fun RvConeChartCanvas(
    buckets: List<RvConeBucket>,
    liveIvPercent: Double?,
    modifier: Modifier = Modifier
) {
    val tc = LocalTradingColors.current
    val gridColor = tc.border
    val bandOuterColor = tc.violet.copy(alpha = 0.14f)
    val bandInnerColor = tc.cryptoCyan.copy(alpha = 0.22f)
    val medianColor = MaterialTheme.colorScheme.onSurfaceVariant
    val yzColor = tc.bullish
    val gkColor = tc.cryptoCyan
    val pkColor = tc.violet
    val ivColor = tc.amber

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Realized Vol Cone (5–60b)",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LegendDot("YZ", yzColor)
                LegendDot("GK", gkColor)
                LegendDot("PK", pkColor)
                if (liveIvPercent != null) LegendDot("IV ${fmt1(liveIvPercent)}%", ivColor)
            }
        }
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            Canvas(modifier = Modifier.fillMaxWidth().height(120.dp)) {
                if (buckets.size < 2) return@Canvas
                val w = size.width
                val h = size.height
                val padX = 8f
                val padY = 10f
                val plotW = (w - padX * 2).coerceAtLeast(1f)
                val plotH = (h - padY * 2).coerceAtLeast(1f)

                var minV = buckets.minOf { min(it.minRv, min(it.currentYz, min(it.currentGk, it.currentPk))) }
                var maxV = buckets.maxOf { max(it.maxRv, max(it.currentYz, max(it.currentGk, it.currentPk))) }
                if (liveIvPercent != null) {
                    minV = min(minV, liveIvPercent)
                    maxV = max(maxV, liveIvPercent)
                }
                val span = (maxV - minV).coerceAtLeast(2.0)

                fun xAt(idx: Int): Float = padX + (idx.toFloat() / (buckets.size - 1)) * plotW
                fun yAt(v: Double): Float = padY + (1f - ((v - minV) / span).toFloat().coerceIn(0f, 1f)) * plotH

                // Grid lines
                for (g in 0..3) {
                    val y = padY + (g / 3f) * plotH
                    drawLine(gridColor, Offset(padX, y), Offset(w - padX, y), strokeWidth = 1f)
                }

                // Min-Max band polygon
                val outerPath = Path().apply {
                    moveTo(xAt(0), yAt(buckets[0].maxRv))
                    for (i in 1 until buckets.size) lineTo(xAt(i), yAt(buckets[i].maxRv))
                    for (i in buckets.lastIndex downTo 0) lineTo(xAt(i), yAt(buckets[i].minRv))
                    close()
                }
                drawPath(outerPath, bandOuterColor)

                // P25-P75 band polygon
                val innerPath = Path().apply {
                    moveTo(xAt(0), yAt(buckets[0].p75Rv))
                    for (i in 1 until buckets.size) lineTo(xAt(i), yAt(buckets[i].p75Rv))
                    for (i in buckets.lastIndex downTo 0) lineTo(xAt(i), yAt(buckets[i].p25Rv))
                    close()
                }
                drawPath(innerPath, bandInnerColor)

                fun drawCurve(selector: (RvConeBucket) -> Double, color: Color, width: Float, dashed: Boolean = false) {
                    val p = Path().apply {
                        moveTo(xAt(0), yAt(selector(buckets[0])))
                        for (i in 1 until buckets.size) lineTo(xAt(i), yAt(selector(buckets[i])))
                    }
                    drawPath(
                        path = p,
                        color = color,
                        style = Stroke(
                            width = width,
                            cap = StrokeCap.Round,
                            pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) else null
                        )
                    )
                }

                drawCurve({ it.medianRv }, medianColor, 2f, dashed = true)
                drawCurve({ it.currentPk }, pkColor, 2.5f)
                drawCurve({ it.currentGk }, gkColor, 2.5f)
                drawCurve({ it.currentYz }, yzColor, 3.5f)

                // Current Live ATM IV horizontal reference line
                if (liveIvPercent != null) {
                    val yIv = yAt(liveIvPercent)
                    drawLine(
                        color = ivColor,
                        start = Offset(padX, yIv),
                        end = Offset(w - padX, yIv),
                        strokeWidth = 2.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 6f))
                    )
                }

                // YZ endpoint dots
                buckets.forEachIndexed { idx, b ->
                    drawCircle(yzColor, radius = 4.5f, center = Offset(xAt(idx), yAt(b.currentYz)))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            buckets.forEach { b ->
                Text(
                    text = "${b.windowBars}b",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Canvas(modifier = Modifier.size(7.dp)) {
            drawCircle(color = color)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private fun formatSpot(v: Double): String = when {
    v >= 1000.0 -> String.format(Locale.US, "%,.0f", v)
    v >= 10.0 -> String.format(Locale.US, "%.2f", v)
    else -> String.format(Locale.US, "%.4f", v)
}

private fun signedPct(v: Double): String = if (v >= 0.0) "+${fmt1(v)}%" else "${fmt1(v)}%"
private fun signedNum(v: Double): String = if (v >= 0.0) "+${fmt2(v)}" else fmt2(v)
private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
