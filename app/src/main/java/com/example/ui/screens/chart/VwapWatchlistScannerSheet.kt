package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.analysis.VwapAssetGroup
import com.example.domain.analysis.VwapMarketRegime
import com.example.domain.analysis.VwapScanRow
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale

/**
 * Multi-Asset VWAP Watchlist Scanner sheet covering NSE/BSE, MCX, Crypto, Forex, and US Equities.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VwapWatchlistScannerSheet(
    state: VwapScannerUiState,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onSelectGroup: (VwapAssetGroup?) -> Unit,
    onOpenSymbol: (String) -> Unit
) {
    val colors = LocalTradingColors.current
    val filtered = remember(state.rows, state.selectedGroup) {
        val g = state.selectedGroup
        if (g == null) state.rows else state.rows.filter { it.assetGroup == g }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("vwap_scanner_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Multi-Asset VWAP Scanner",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${filtered.size} setups across NSE/BSE · MCX · Crypto · Forex · US",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("vwap_scanner_refresh_btn")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Rescan watchlist")
                }
            }

            if (state.isScanning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            // Asset-class filter chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = state.selectedGroup == null,
                    onClick = { onSelectGroup(null) },
                    label = { Text("All") },
                    modifier = Modifier.testTag("vwap_scanner_filter_all")
                )
                VwapAssetGroup.entries.forEach { group ->
                    FilterChip(
                        selected = state.selectedGroup == group,
                        onClick = { onSelectGroup(group) },
                        label = { Text(group.label) },
                        modifier = Modifier.testTag("vwap_scanner_filter_${group.key.lowercase()}")
                    )
                }
            }

            if (filtered.isEmpty() && !state.isScanning) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No instruments with sufficient candles for this filter yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { "${it.segment.name}_${it.symbol}" }) { row ->
                        VwapScanRowCard(
                            row = row,
                            onClick = {
                                onOpenSymbol(row.symbol)
                                onDismiss()
                            },
                            borderColor = colors.border,
                            bullColor = colors.bullish,
                            bearColor = colors.bearish,
                            amberColor = colors.amber
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VwapScanRowCard(
    row: VwapScanRow,
    onClick: () -> Unit,
    borderColor: Color,
    bullColor: Color,
    bearColor: Color,
    amberColor: Color
) {
    val regimeColor = when (row.regime) {
        VwapMarketRegime.TREND_UP -> bullColor
        VwapMarketRegime.TREND_DOWN -> bearColor
        VwapMarketRegime.BALANCED_RANGE -> amberColor
        VwapMarketRegime.COMPRESSION -> MaterialTheme.colorScheme.tertiary
        VwapMarketRegime.OPENING_NOISE -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    fun fmt(v: Double): String = if (row.tickSize < 0.01) {
        String.format(Locale.US, "%.4f", v)
    } else {
        String.format(Locale.US, "%.2f", v)
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("vwap_scan_row_${row.symbol.lowercase()}")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = row.symbol,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = row.assetGroup.label,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = regimeColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = row.regime.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = regimeColor,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = "${row.currencySymbol}${fmt(row.ltp)}",
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.Bold
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "VWAP ${row.currencySymbol}${fmt(row.vwap)} · Z ${String.format(Locale.US, "%+.2fσ", row.zScore)} · 1σ ${String.format(Locale.US, "%.2f%%", row.sdPct)} · RVOL ${String.format(Locale.US, "%.2f", row.rvol)}x",
                    style = MonoPriceSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (row.isExpanding) {
                    BadgeChip("EXPAND", Color(0xFF00E5FF))
                }
                if (row.isPercentageFallback) {
                    BadgeChip("FIXED %", amberColor)
                }
                row.latestSignal?.let { sig ->
                    BadgeChip(sig.kind.chartTag, if (sig.kind.isLong) bullColor else bearColor)
                }
                row.latestAlert?.let { alert ->
                    BadgeChip(alert.kind.shortLabel, if (alert.kind.isBullish) bullColor else bearColor)
                }
            }
        }
    }
}

@Composable
private fun BadgeChip(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(5.dp),
        color = color.copy(alpha = 0.16f)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = color,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}
