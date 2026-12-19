package com.example.ui.screens.market

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.analysis.AlignmentDirection
import com.example.domain.analysis.BasketAlignmentSummary
import com.example.domain.analysis.BreadthFilterConfig
import com.example.domain.analysis.BreadthRadarBundle
import com.example.domain.analysis.ConstituentContribution
import com.example.domain.analysis.CryptoBreadthSnapshot
import com.example.domain.analysis.ForexUsdBasketSnapshot
import com.example.domain.analysis.IndexBreadthSnapshot
import com.example.domain.analysis.McxMacroRadarSnapshot
import com.example.domain.analysis.TrackedIndianIndex
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

private enum class RadarAssetTab(val label: String) {
    INDICES("Indices"),
    CRYPTO("Crypto"),
    FOREX("Forex"),
    MCX("MCX")
}

private val THRESHOLD_PRESETS = listOf(0.35, 0.50, 0.75)

@Composable
fun BreadthAlignmentRadarTab(
    bundle: BreadthRadarBundle,
    config: BreadthFilterConfig,
    selectedIndex: TrackedIndianIndex,
    onSelectIndex: (TrackedIndianIndex) -> Unit,
    onUpdateConfig: (BreadthFilterConfig) -> Unit,
    onOpenChart: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val tc = LocalTradingColors.current
    var assetTab by rememberSaveable { mutableStateOf(RadarAssetTab.INDICES) }
    val indexSnap = bundle.indexSnapshots[selectedIndex]

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("breadth_radar_tab"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Asset Market Switcher
        item(key = "radar_asset_tabs") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RadarAssetTab.entries.forEach { tab ->
                    FilterChip(
                        selected = assetTab == tab,
                        onClick = { assetTab = tab },
                        label = { Text(tab.label) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("radar_tab_${tab.name.lowercase()}")
                    )
                }
            }
        }

        // 2. Global Alert & Signals Gate Controls
        item(key = "radar_controls") {
            RadarControlsCard(
                config = config,
                showThresholds = assetTab == RadarAssetTab.INDICES,
                onUpdateConfig = onUpdateConfig
            )
        }

        when (assetTab) {
            RadarAssetTab.INDICES -> {
                item(key = "radar_index_chips") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TrackedIndianIndex.entries.forEach { idx ->
                            val s = bundle.indexSnapshots[idx]
                            val accent = directionColor(s?.overallDirection ?: AlignmentDirection.NEUTRAL, tc.bullish, tc.bearish, tc.amber)
                            FilterChip(
                                selected = selectedIndex == idx,
                                onClick = { onSelectIndex(idx) },
                                label = { Text(idx.symbol) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("radar_idx_${idx.symbol.lowercase()}"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = accent.copy(alpha = 0.18f),
                                    selectedLabelColor = accent
                                )
                            )
                        }
                    }
                }

                if (indexSnap != null) {
                    item(key = "radar_idx_hero") {
                        IndexRadarHeroCard(snapshot = indexSnap)
                    }
                    item(key = "radar_idx_baskets") {
                        IndexBasketAlignmentCard(snapshot = indexSnap)
                    }
                    item(key = "radar_idx_chart") {
                        IndexContributionChartCard(contributors = indexSnap.contributors.take(10))
                    }
                    item(key = "radar_idx_list_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Point Contributors (Approx. FFMC Weights)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${indexSnap.liveCount}/${indexSnap.trackedCount} live",
                                style = MonoPriceSmall,
                                color = tc.cryptoCyan
                            )
                        }
                    }
                    items(indexSnap.contributors, key = { "contrib_${selectedIndex.symbol}_${it.symbol}" }) { row ->
                        ContributorRowCard(
                            row = row,
                            onClick = { onOpenChart(row.symbol) }
                        )
                    }
                }
            }

            RadarAssetTab.CRYPTO -> {
                item(key = "radar_crypto_main") {
                    bundle.crypto?.let { snap ->
                        CryptoRadarCard(
                            snapshot = snap,
                            onOpenChart = onOpenChart
                        )
                    }
                }
            }

            RadarAssetTab.FOREX -> {
                item(key = "radar_fx_main") {
                    bundle.forex?.let { snap ->
                        ForexRadarCard(snapshot = snap)
                    }
                }
            }

            RadarAssetTab.MCX -> {
                item(key = "radar_mcx_main") {
                    bundle.mcx?.let { snap ->
                        McxMacroRadarCard(
                            snapshot = snap,
                            onUpdateDutyFactor = { newDuty ->
                                onUpdateConfig(config.copy(mcxDutyFactor = newDuty))
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RadarControlsCard(
    config: BreadthFilterConfig,
    showThresholds: Boolean,
    onUpdateConfig: (BreadthFilterConfig) -> Unit
) {
    val tc = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tc.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("radar_controls_card")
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Radar, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text("Alignment Controls", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                if (showThresholds) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        THRESHOLD_PRESETS.forEach { preset ->
                            val selected = abs(config.thresholdPct - preset) < 0.02
                            FilterChip(
                                selected = selected,
                                onClick = { onUpdateConfig(config.copy(thresholdPct = preset)) },
                                label = { Text("±${fmt2(preset)}%") },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("radar_thresh_${(preset * 100).toInt()}")
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = tc.amber, modifier = Modifier.size(16.dp))
                    Text("Flip / 30m Cooldown Alerts", style = MaterialTheme.typography.labelMedium)
                }
                Switch(
                    checked = config.alertsEnabled,
                    onCheckedChange = { onUpdateConfig(config.copy(alertsEnabled = it)) },
                    modifier = Modifier.testTag("radar_alerts_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = tc.bullish, modifier = Modifier.size(16.dp))
                    Text("Signals Breadth / Trap Gate", style = MaterialTheme.typography.labelMedium)
                }
                Switch(
                    checked = config.enabled,
                    onCheckedChange = { onUpdateConfig(config.copy(enabled = it)) },
                    modifier = Modifier.testTag("radar_signals_gate_switch")
                )
            }
        }
    }
}

@Composable
private fun IndexRadarHeroCard(snapshot: IndexBreadthSnapshot) {
    val tc = LocalTradingColors.current
    val dirColor = directionColor(snapshot.overallDirection, tc.bullish, tc.bearish, tc.amber)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, dirColor.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("radar_hero_${snapshot.index.symbol.lowercase()}")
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
                        text = "${snapshot.index.displayName} · ${snapshot.index.mode.label}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = snapshot.regimeHeadline,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (snapshot.isTrapDivergence) tc.bearish else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = dirColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = snapshot.overallDirection.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = dirColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            if (snapshot.isOpeningNoiseWindow || snapshot.gapIllusionCount > 0) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = tc.amberContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = tc.amber, modifier = Modifier.size(16.dp))
                        Text(
                            text = buildString {
                                if (snapshot.isOpeningNoiseWindow) append("Opening noise guard (09:15–09:20 IST). ")
                                if (snapshot.gapIllusionCount > 0) append("${snapshot.gapIllusionCount} stock(s) show gap-vs-open divergence.")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = tc.amber,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // 4 KPI Tiles
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RadarKpiTile("NET PTS", signedPts(snapshot.netPointsContribution), if (snapshot.netPointsContribution >= 0) tc.bullish else tc.bearish, Modifier.weight(1f))
                RadarKpiTile("W-BREADTH", "${fmt1(snapshot.weightedBreadthPct)}%", if (snapshot.weightedBreadthPct >= 50) tc.bullish else tc.bearish, Modifier.weight(1f))
                RadarKpiTile("TOP-5 SHARE", "${fmt1(snapshot.top5ConcentrationPct)}%", tc.violet, Modifier.weight(1f))
                if (snapshot.spreadMetricLabel != null && snapshot.spreadMetricValue != null) {
                    RadarKpiTile(
                        snapshot.spreadMetricLabel,
                        signedPct(snapshot.spreadMetricValue),
                        if (snapshot.spreadMetricValue >= 0) tc.cryptoCyan else tc.amber,
                        Modifier.weight(1f)
                    )
                } else {
                    RadarKpiTile("A / D", "${snapshot.advancingCount}/${snapshot.decliningCount}", tc.cryptoCyan, Modifier.weight(1f))
                }
            }

            // Weighted vs Equal-weight Breadth bar
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Weighted Breadth (${fmt1(snapshot.weightedBreadthPct)}%)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Equal-Wt (${fmt1(snapshot.equalWeightBreadthPct)}%)", style = MonoPriceSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                RatioBar(
                    fraction = (snapshot.weightedBreadthPct / 100.0).toFloat(),
                    fillColor = tc.bullish,
                    remainderColor = tc.bearish.copy(alpha = 0.7f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                )
            }
        }
    }
}

@Composable
private fun IndexBasketAlignmentCard(snapshot: IndexBreadthSnapshot) {
    val tc = LocalTradingColors.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BasketTile(snapshot.primaryGroup, tc.bullish, tc.bearish, tc.amber, Modifier.weight(1f))
        snapshot.secondaryGroup?.let { sec ->
            BasketTile(sec, tc.bullish, tc.bearish, tc.amber, Modifier.weight(1f))
        }
    }
}

@Composable
private fun BasketTile(
    basket: BasketAlignmentSummary,
    bullColor: Color,
    bearColor: Color,
    amberColor: Color,
    modifier: Modifier = Modifier
) {
    val tc = LocalTradingColors.current
    val accent = directionColor(basket.direction, bullColor, bearColor, amberColor)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = basket.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = basket.direction.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = basket.summaryText,
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Avg ${signedPct(basket.avgPct)}",
                style = MaterialTheme.typography.labelSmall,
                color = if (basket.avgPct >= 0) bullColor else bearColor
            )
        }
    }
}

@Composable
private fun IndexContributionChartCard(contributors: List<ConstituentContribution>) {
    if (contributors.isEmpty()) return
    val tc = LocalTradingColors.current
    val maxAbs = max(0.5, contributors.maxOf { abs(it.indexPoints) })

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tc.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Top Index Point Impact",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            contributors.take(8).forEach { row ->
                val frac = (abs(row.indexPoints) / maxAbs).toFloat().coerceIn(0.03f, 1f)
                val barColor = if (row.indexPoints >= 0.0) tc.bullish else tc.bearish
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = row.symbol,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (row.isHeavyweight) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.width(86.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Canvas(modifier = Modifier.weight(1f).height(10.dp)) {
                        drawRoundRect(
                            color = tc.border.copy(alpha = 0.45f),
                            size = size,
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                        drawRoundRect(
                            color = barColor,
                            size = Size(size.width * frac, size.height),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                    }
                    Text(
                        text = signedPts(row.indexPoints),
                        style = MonoPriceSmall,
                        color = barColor,
                        modifier = Modifier.width(72.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ContributorRowCard(
    row: ConstituentContribution,
    onClick: () -> Unit
) {
    val tc = LocalTradingColors.current
    val c = if (row.pctChange >= 0.0) tc.bullish else tc.bearish
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tc.border),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .testTag("radar_contrib_${row.symbol}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1.3f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.symbol, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    if (row.isHeavyweight) {
                        Text("KEY", style = MaterialTheme.typography.labelSmall, color = tc.amber, fontWeight = FontWeight.Bold)
                    }
                    if (row.gapIllusion) {
                        Text("GAP!", style = MaterialTheme.typography.labelSmall, color = tc.bearish, fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    text = "Wt ${fmt1(row.weightPercent)}% · LTP ₹${fmt1(row.ltp)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(modifier = Modifier.weight(0.9f), horizontalAlignment = Alignment.End) {
                Text(signedPct(row.pctChange), style = MonoPriceSmall, color = c, fontWeight = FontWeight.Bold)
                Text(signedPts(row.indexPoints), style = MonoPriceSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(6.dp))
            Icon(Icons.AutoMirrored.Rounded.ShowChart, contentDescription = "Open Chart", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun CryptoRadarCard(
    snapshot: CryptoBreadthSnapshot,
    onOpenChart: (String) -> Unit
) {
    val tc = LocalTradingColors.current
    val dirColor = directionColor(snapshot.direction, tc.bullish, tc.bearish, tc.amber)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, dirColor.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("radar_crypto_card")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Crypto Big 3 & Perp Basis Radar", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(snapshot.regimeLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(shape = RoundedCornerShape(8.dp), color = dirColor.copy(alpha = 0.16f)) {
                    Text(snapshot.direction.label, style = MaterialTheme.typography.labelSmall, color = dirColor, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CryptoLegTile("BTC", "BTCUSDT", snapshot.btcPct, onOpenChart, Modifier.weight(1f))
                CryptoLegTile("ETH", "ETHUSDT", snapshot.ethPct, onOpenChart, Modifier.weight(1f))
                CryptoLegTile("SOL", "SOLUSDT", snapshot.solPct, onOpenChart, Modifier.weight(1f))
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RadarKpiTile("ALT BREADTH", "${fmt1(snapshot.altBreadthPct)}%", if (snapshot.altBreadthPct >= 50) tc.bullish else tc.bearish, Modifier.weight(1f))
                RadarKpiTile("BTC BASIS", snapshot.btcPerpBasisBps?.let { "${signedNum(it)} bps" } ?: "--", tc.cryptoCyan, Modifier.weight(1f))
                RadarKpiTile("ETH BASIS", snapshot.ethPerpBasisBps?.let { "${signedNum(it)} bps" } ?: "--", tc.violet, Modifier.weight(1f))
            }

            snapshot.warningNote?.let { warn ->
                Surface(shape = RoundedCornerShape(8.dp), color = tc.amberContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = tc.amber, modifier = Modifier.size(16.dp))
                        Text(warn, style = MaterialTheme.typography.labelSmall, color = tc.amber, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun CryptoLegTile(label: String, symbol: String, pct: Double?, onOpenChart: (String) -> Unit, modifier: Modifier = Modifier) {
    val tc = LocalTradingColors.current
    val c = if ((pct ?: 0.0) >= 0.0) tc.bullish else tc.bearish
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, tc.border),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable { onOpenChart(symbol) }
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(pct?.let { signedPct(it) } ?: "--", style = MonoPriceMedium, color = if (pct == null) MaterialTheme.colorScheme.onSurfaceVariant else c, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ForexRadarCard(snapshot: ForexUsdBasketSnapshot) {
    val tc = LocalTradingColors.current
    val dirColor = directionColor(snapshot.direction, tc.bullish, tc.bearish, tc.amber)
    val maxStrength = max(0.15, snapshot.currencyRankings.maxOfOrNull { abs(it.strengthPct) } ?: 0.5)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, dirColor.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("radar_fx_card")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Forex Synthetic USD Basket (DXY-Wt)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(snapshot.regimeLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(shape = RoundedCornerShape(8.dp), color = dirColor.copy(alpha = 0.16f)) {
                    Text("USD ${signedPct(snapshot.usdIndexChangePct)}", style = MonoPriceSmall, color = dirColor, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (snapshot.isHighConvictionSession) tc.bullishContainer else tc.amberContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Session Gate: ${snapshot.sessionLabel} · ${snapshot.alignedUsdPairs}/${snapshot.totalPairs} USD legs aligned",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (snapshot.isHighConvictionSession) tc.bullish else tc.amber,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }

            Text("Currency Strength Meter", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            snapshot.currencyRankings.forEach { row ->
                val frac = (abs(row.strengthPct) / maxStrength).toFloat().coerceIn(0.05f, 1f)
                val barColor = if (row.strengthPct >= 0.0) tc.bullish else tc.bearish
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(row.code, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.width(38.dp))
                    Canvas(modifier = Modifier.weight(1f).height(9.dp)) {
                        drawRoundRect(tc.border.copy(alpha = 0.45f), size = size, cornerRadius = CornerRadius(4f, 4f))
                        drawRoundRect(barColor, size = Size(size.width * frac, size.height), cornerRadius = CornerRadius(4f, 4f))
                    }
                    Text(signedPct(row.strengthPct), style = MonoPriceSmall, color = barColor, modifier = Modifier.width(64.dp))
                }
            }

            HorizontalDivider(color = tc.border)
            Text("USD-Normalized Pair Consensus (XXX/USD inverted)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                snapshot.pairBreakdown.forEach { (pair, usdMove) ->
                    val c = if (usdMove >= 0) tc.bullish else tc.bearish
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, border = BorderStroke(1.dp, tc.border)) {
                        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
                            Text(pair, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(signedPct(usdMove), style = MonoPriceSmall, color = c, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun McxMacroRadarCard(
    snapshot: McxMacroRadarSnapshot,
    onUpdateDutyFactor: (Double) -> Unit
) {
    val tc = LocalTradingColors.current
    val dutyPresets = listOf(1.06, 1.09, 1.15)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tc.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("radar_mcx_card")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column {
                Text("MCX Macro Driver & Import Parity Radar", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(snapshot.headline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RadarKpiTile("BULLION", snapshot.bullionBias.label, directionColor(snapshot.bullionBias, tc.bullish, tc.bearish, tc.amber), Modifier.weight(1f))
                RadarKpiTile("ENERGY", snapshot.energyBias.label, directionColor(snapshot.energyBias, tc.bullish, tc.bearish, tc.amber), Modifier.weight(1f))
                RadarKpiTile("METALS", snapshot.metalsBias.label, directionColor(snapshot.metalsBias, tc.bullish, tc.bearish, tc.amber), Modifier.weight(1f))
            }

            // Gold Import Parity Box
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, border = BorderStroke(1.dp, tc.border), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Gold Import Parity (per 10g)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        snapshot.goldParityPremiumPct?.let { prem ->
                            val premColor = if (abs(prem) >= 1.5) tc.amber else tc.bullish
                            Text("Basis ${signedPct(prem)}", style = MonoPriceSmall, color = premColor, fontWeight = FontWeight.Bold)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Fair Value: ${snapshot.goldParityFairValueInr?.let { "₹${String.format(Locale.US, "%,.0f", it)}" } ?: "--"}", style = MonoPriceSmall)
                        Text("MCX Gold: ${snapshot.mcxGoldLtp?.let { "₹${String.format(Locale.US, "%,.0f", it)}" } ?: "--"}", style = MonoPriceSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Duty Factor:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        dutyPresets.forEach { d ->
                            FilterChip(
                                selected = abs(snapshot.dutyFactor - d) < 0.005,
                                onClick = { onUpdateDutyFactor(d) },
                                label = { Text("${((d - 1.0) * 100).toInt()}%") },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = tc.border)
            snapshot.drivers.forEach { d ->
                val c = if (d.changePct >= 0) tc.bullish else tc.bearish
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${d.label} (${d.symbol})", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Text("${d.role}${if (d.isLive) " · LIVE" else " · Ref"}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(fmtPriceAuto(d.price), style = MonoPriceSmall, fontWeight = FontWeight.Bold)
                        Text(signedPct(d.changePct), style = MonoPriceSmall, color = c)
                    }
                }
            }
        }
    }
}

@Composable
private fun RadarKpiTile(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    val tc = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, tc.border),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, style = MonoPriceSmall, color = accent, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

@Composable
private fun RatioBar(fraction: Float, fillColor: Color, remainderColor: Color, modifier: Modifier = Modifier) {
    val f = fraction.coerceIn(0f, 1f)
    Canvas(modifier = modifier) {
        drawRoundRect(color = remainderColor, size = size, cornerRadius = CornerRadius(size.height / 2f, size.height / 2f))
        if (f > 0f) {
            drawRoundRect(color = fillColor, size = Size(size.width * f, size.height), cornerRadius = CornerRadius(size.height / 2f, size.height / 2f))
        }
    }
}

private fun directionColor(dir: AlignmentDirection, bull: Color, bear: Color, amber: Color): Color = when (dir) {
    AlignmentDirection.BULLISH -> bull
    AlignmentDirection.BEARISH -> bear
    AlignmentDirection.MIXED -> amber
    AlignmentDirection.NEUTRAL -> amber.copy(alpha = 0.7f)
}

private fun signedPts(v: Double): String = if (v >= 0.0) "+${fmt1(v)} pts" else "${fmt1(v)} pts"
private fun signedPct(v: Double): String = if (v >= 0.0) "+${fmt2(v)}%" else "${fmt2(v)}%"
private fun signedNum(v: Double): String = if (v >= 0.0) "+${fmt1(v)}" else fmt1(v)
private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
private fun fmtPriceAuto(v: Double): String = when {
    v >= 1000.0 -> String.format(Locale.US, "%,.1f", v)
    v >= 10.0 -> String.format(Locale.US, "%.2f", v)
    else -> String.format(Locale.US, "%.4f", v)
}
