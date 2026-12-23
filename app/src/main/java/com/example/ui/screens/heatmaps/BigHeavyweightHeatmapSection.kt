package com.example.ui.screens.heatmaps

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.analysis.AlignmentDirection
import com.example.domain.analysis.ConstituentContribution
import com.example.domain.analysis.ConstituentQuoteInput
import com.example.domain.analysis.IndexBreadthAlignmentEngine
import com.example.domain.analysis.TrackedIndianIndex
import com.example.domain.market.HeatmapAssetNode
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale

private enum class HeavyweightHeatmapBasket(val label: String) {
    NIFTY("NIFTY Big 3/10"),
    SENSEX("SENSEX Big 3/10"),
    CRYPTO("Crypto Big 3")
}

private val NIFTY_BIG3_SET = setOf("HDFCBANK", "ICICIBANK", "RELIANCE")

/**
 * Color-intensity tile grid highlighting **Big 3 Core** (`HDFCBANK`, `ICICIBANK`, `RELIANCE`
 * or `BTC`, `ETH`, `SOL`) and **Big 10 Heavyweights** weighted by index point contribution.
 * Reuses [IndexBreadthAlignmentEngine] weights and alignment logic directly.
 */
@Composable
fun BigHeavyweightHeatmapSection(
    allNseNodes: List<HeatmapAssetNode>,
    allCryptoNodes: List<HeatmapAssetNode>,
    onTapSymbol: (HeatmapAssetNode) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    var selectedBasket by rememberSaveable { mutableStateOf(HeavyweightHeatmapBasket.NIFTY) }

    val nseBySym = remember(allNseNodes) {
        allNseNodes.associateBy { it.symbol.uppercase(Locale.US) }
    }
    val nseQuotes = remember(allNseNodes) {
        allNseNodes.associate { node ->
            val denom = (1.0 + node.changePercent / 100.0).coerceAtLeast(0.05)
            val prevClose = node.rawPrice / denom
            node.symbol.uppercase(Locale.US) to ConstituentQuoteInput(
                symbol = node.symbol.uppercase(Locale.US),
                ltp = node.rawPrice,
                prevClose = prevClose,
                isLive = true
            )
        }
    }

    val cryptoByTicker = remember(allCryptoNodes) {
        allCryptoNodes.associateBy { it.displaySymbol.uppercase(Locale.US) }
    }
    val cryptoQuotes = remember(allCryptoNodes) {
        allCryptoNodes.associate { node ->
            val denom = (1.0 + node.changePercent / 100.0).coerceAtLeast(0.05)
            val prevClose = node.rawPrice / denom
            node.displaySymbol.uppercase(Locale.US) to ConstituentQuoteInput(
                symbol = node.displaySymbol.uppercase(Locale.US),
                ltp = node.rawPrice,
                prevClose = prevClose,
                isLive = true
            )
        }
    }

    val indexSnapshot = remember(selectedBasket, nseQuotes) {
        when (selectedBasket) {
            HeavyweightHeatmapBasket.NIFTY -> IndexBreadthAlignmentEngine.evaluateIndexBreadth(
                index = TrackedIndianIndex.NIFTY,
                spotPrice = TrackedIndianIndex.NIFTY.fallbackSpot,
                quotesBySymbol = nseQuotes
            )
            HeavyweightHeatmapBasket.SENSEX -> IndexBreadthAlignmentEngine.evaluateIndexBreadth(
                index = TrackedIndianIndex.SENSEX,
                spotPrice = TrackedIndianIndex.SENSEX.fallbackSpot,
                quotesBySymbol = nseQuotes
            )
            HeavyweightHeatmapBasket.CRYPTO -> null
        }
    }

    val cryptoSnapshot = remember(selectedBasket, cryptoQuotes) {
        if (selectedBasket == HeavyweightHeatmapBasket.CRYPTO) {
            IndexBreadthAlignmentEngine.evaluateCryptoBreadth(
                btcSpot = cryptoQuotes["BTC"],
                ethSpot = cryptoQuotes["ETH"],
                solSpot = cryptoQuotes["SOL"],
                btcPerpLtp = cryptoQuotes["BTC"]?.ltp,
                ethPerpLtp = cryptoQuotes["ETH"]?.ltp,
                altQuotes = cryptoQuotes.values.filter { it.symbol !in setOf("BTC", "ETH", "SOL") }
            )
        } else null
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("big_heavyweight_heatmap_section"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Big 3 & Big 10 Heatmap",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Heavyweight index drivers & alignment conviction",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Alignment Badge
                val badgeText: String
                val badgeColor: Color
                if (indexSnapshot != null) {
                    val grp = indexSnapshot.secondaryGroup ?: indexSnapshot.primaryGroup
                    val aligned = maxOf(grp.alignedBullish, grp.alignedBearish)
                    badgeText = "$aligned/${grp.totalCount} ${grp.direction.label}"
                    badgeColor = directionColor(grp.direction, tradingColors.bullish, tradingColors.bearish, tradingColors.amber)
                } else if (cryptoSnapshot != null) {
                    badgeText = "${cryptoSnapshot.alignedCount}/3 ${cryptoSnapshot.direction.label}"
                    badgeColor = directionColor(cryptoSnapshot.direction, tradingColors.bullish, tradingColors.bearish, tradingColors.amber)
                } else {
                    badgeText = "LIVE"
                    badgeColor = MaterialTheme.colorScheme.primary
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeColor.copy(alpha = 0.14f),
                    border = BorderStroke(0.8.dp, badgeColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor,
                        modifier = Modifier
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("big_heatmap_alignment_pill")
                    )
                }
            }

            // Basket Switcher Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HeavyweightHeatmapBasket.entries.forEach { basket ->
                    val selected = selectedBasket == basket
                    FilterChip(
                        selected = selected,
                        onClick = { selectedBasket = basket },
                        label = { Text(basket.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("big_heatmap_basket_${basket.name.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }
            }

            if (selectedBasket == HeavyweightHeatmapBasket.CRYPTO) {
                val cryptoItems = listOf("BTC", "ETH", "SOL").mapNotNull { t ->
                    cryptoByTicker[t]?.let { t to it }
                }
                if (cryptoItems.isEmpty()) {
                    Text(
                        text = "Crypto quotes syncing — pull refresh to populate BTC, ETH & SOL tiles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = "BIG 3 CRYPTO CORE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        cryptoItems.forEach { (ticker, node) ->
                            HeavyweightHeatTile(
                                symbol = ticker,
                                changePct = node.changePercent,
                                weightLabel = node.marketCapLabel,
                                pointsLabel = node.priceFormatted,
                                isCore = true,
                                onClick = { onTapSymbol(node) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("big3_tile_$ticker")
                            )
                        }
                    }
                    cryptoSnapshot?.let { snap ->
                        Text(
                            text = "${snap.regimeLabel} • Alt Breadth ${String.format(Locale.US, "%.0f%%", snap.altBreadthPct)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (indexSnapshot != null) {
                val contributors = indexSnapshot.contributors
                val big3Rows = contributors.filter { it.symbol in NIFTY_BIG3_SET }
                    .sortedByDescending { it.weightPercent }
                val big10Rows = contributors.sortedByDescending { it.weightPercent }.take(10)

                if (big3Rows.isEmpty() && big10Rows.isEmpty()) {
                    Text(
                        text = "Heavyweight quotes syncing — refresh to populate Big 3 & Big 10 tiles.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    // Big 3 Core Wide Tiles
                    if (big3Rows.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "BIG 3 CORE",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = String.format(Locale.US, "Net %+.1f pts", indexSnapshot.primaryGroup.netPoints),
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (indexSnapshot.primaryGroup.netPoints >= 0.0) tradingColors.bullish else tradingColors.bearish
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            big3Rows.forEach { c ->
                                val node = nseBySym[c.symbol]
                                HeavyweightHeatTile(
                                    symbol = c.symbol,
                                    changePct = c.pctChange,
                                    weightLabel = String.format(Locale.US, "Wt %.1f%%", c.weightPercent),
                                    pointsLabel = String.format(Locale.US, "%+.1f pts", c.indexPoints),
                                    isCore = true,
                                    onClick = { if (node != null) onTapSymbol(node) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("big3_tile_${selectedBasket.name.lowercase()}_${c.symbol}")
                                )
                            }
                        }
                    }

                    // Big 10 Heavyweights 2-column grid
                    if (big10Rows.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "BIG 10 HEAVYWEIGHTS",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = String.format(Locale.US, "WB %.0f%%", indexSnapshot.weightedBreadthPct),
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            big10Rows.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    pair.forEach { c: ConstituentContribution ->
                                        val node = nseBySym[c.symbol]
                                        HeavyweightHeatTile(
                                            symbol = c.symbol,
                                            changePct = c.pctChange,
                                            weightLabel = String.format(Locale.US, "%.1f%% wt", c.weightPercent),
                                            pointsLabel = String.format(Locale.US, "%+.1f pts", c.indexPoints),
                                            isCore = false,
                                            onClick = { if (node != null) onTapSymbol(node) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("big10_tile_${selectedBasket.name.lowercase()}_${c.symbol}")
                                        )
                                    }
                                    if (pair.size == 1) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = indexSnapshot.regimeHeadline,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (indexSnapshot.isTrapDivergence) tradingColors.amber else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun HeavyweightHeatTile(
    symbol: String,
    changePct: Double,
    weightLabel: String,
    pointsLabel: String,
    isCore: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = heavyweightHeatColor(changePct)
    val borderColor = when {
        changePct >= 1.5 -> Color(0xFF4ADE80).copy(alpha = 0.65f)
        changePct <= -1.5 -> Color(0xFFF87171).copy(alpha = 0.65f)
        else -> Color.White.copy(alpha = 0.16f)
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .semantics {
                contentDescription = "$symbol $weightLabel ${String.format(Locale.US, "%+.2f%%", changePct)} $pointsLabel"
            },
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(1.dp, borderColor)
    ) {
        if (isCore) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = symbol,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = String.format(Locale.US, "%+.2f%%", changePct),
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = pointsLabel,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White.copy(alpha = 0.92f),
                    maxLines = 1
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.28f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = weightLabel,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White.copy(alpha = 0.9f),
                        maxLines = 1
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = symbol,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = weightLabel,
                        fontSize = 9.sp,
                        color = Color.White.copy(alpha = 0.82f),
                        maxLines = 1
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = String.format(Locale.US, "%+.2f%%", changePct),
                        style = MonoPriceSmall,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1
                    )
                    Text(
                        text = pointsLabel,
                        fontSize = 9.sp,
                        color = Color.White.copy(alpha = 0.88f),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private fun heavyweightHeatColor(changePct: Double): Color {
    val clamped = changePct.coerceIn(-4.0, 4.0)
    val neutral = Color(0xFF334155)
    return if (clamped >= 0.0) {
        val t = (clamped / 4.0).toFloat()
        if (t < 0.35f) lerp(neutral, Color(0xFF166534), t / 0.35f)
        else lerp(Color(0xFF166534), Color(0xFF00A854), (t - 0.35f) / 0.65f)
    } else {
        val t = (-clamped / 4.0).toFloat()
        if (t < 0.35f) lerp(neutral, Color(0xFF991B1B), t / 0.35f)
        else lerp(Color(0xFF991B1B), Color(0xFFDC2626), (t - 0.35f) / 0.65f)
    }
}

private fun directionColor(
    direction: AlignmentDirection,
    bull: Color,
    bear: Color,
    amber: Color
): Color = when (direction) {
    AlignmentDirection.BULLISH -> bull
    AlignmentDirection.BEARISH -> bear
    AlignmentDirection.MIXED -> amber
    AlignmentDirection.NEUTRAL -> Color(0xFF64748B)
}
