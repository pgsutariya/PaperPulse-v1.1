package com.example.ui.screens.chart

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.analysis.FootprintConfig
import com.example.domain.analysis.FootprintDisplayMode
import com.example.domain.analysis.TradingViewFootprintSnapshot
import com.example.ui.theme.LocalTradingColors
import java.util.Locale
import kotlin.math.abs

/**
 * Inline TradingView-style Volume Footprint controls strip shown when Footprint+Δ is active.
 * Lets traders switch Bid×Ask / Delta / Total modes, imbalance threshold (200/300/400%),
 * row granularity (6/8/12), Value Area, Stacked Imbalance Rays, Unfinished Auctions & Summary Table.
 */
@Composable
fun TradingViewFootprintControlsStrip(
    config: FootprintConfig,
    snapshot: TradingViewFootprintSnapshot,
    onSelectMode: (FootprintDisplayMode) -> Unit,
    onSelectImbalance: (Double) -> Unit,
    onSelectRows: (Int) -> Unit,
    onToggleValueArea: () -> Unit,
    onToggleRays: () -> Unit,
    onToggleUnfinished: () -> Unit,
    onToggleTable: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val last = snapshot.latestBar
    val srcLabel = when {
        !snapshot.hasVolumeFeed -> "NO VOL"
        last?.isEstimated == false -> "LIVE Δ"
        else -> "EST"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("tv_footprint_controls_strip"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "VOLUME FOOTPRINT",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (last?.isEstimated == false) colors.bullish.copy(alpha = 0.2f) else colors.amber.copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = srcLabel,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (last?.isEstimated == false) colors.bullish else colors.amber
                        )
                    }
                }
                if (last != null && snapshot.hasVolumeFeed) {
                    val dSign = if (last.delta >= 0.0) "+" else "-"
                    val activeRays = snapshot.activeStackedZones.size
                    Text(
                        text = "POC ${String.format(Locale.US, "%.2f", last.pocPrice)} · Δ$dSign${compactFpVol(abs(last.delta))} · ${activeRays} rays",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (last.delta >= 0.0) colors.bullish else colors.bearish
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FootprintDisplayMode.entries.forEach { mode ->
                    FilterChip(
                        selected = config.displayMode == mode,
                        onClick = { onSelectMode(mode) },
                        label = { Text(mode.shortLabel) },
                        modifier = Modifier.testTag("fp_mode_${mode.name.lowercase()}")
                    )
                }
                listOf(2.0, 3.0, 4.0).forEach { ratio ->
                    val pct = (ratio * 100).toInt()
                    FilterChip(
                        selected = abs(config.imbalanceRatio - ratio) < 0.05,
                        onClick = { onSelectImbalance(ratio) },
                        label = { Text("${pct}%") },
                        modifier = Modifier.testTag("fp_imb_$pct")
                    )
                }
                listOf(6, 8, 12).forEach { r ->
                    FilterChip(
                        selected = config.rowsPerBar == r,
                        onClick = { onSelectRows(r) },
                        label = { Text("${r}r") },
                        modifier = Modifier.testTag("fp_rows_$r")
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = config.showValueArea,
                    onClick = onToggleValueArea,
                    label = { Text("VA 70%") },
                    modifier = Modifier.testTag("fp_toggle_va")
                )
                FilterChip(
                    selected = config.showStackedRays,
                    onClick = onToggleRays,
                    label = { Text("Rays") },
                    modifier = Modifier.testTag("fp_toggle_rays")
                )
                FilterChip(
                    selected = config.showUnfinishedAuction,
                    onClick = onToggleUnfinished,
                    label = { Text("UA") },
                    modifier = Modifier.testTag("fp_toggle_ua")
                )
                FilterChip(
                    selected = config.showSummaryTable,
                    onClick = onToggleTable,
                    label = { Text("Table") },
                    modifier = Modifier.testTag("fp_toggle_table")
                )
            }
        }
    }
}

private fun compactFpVol(v: Double): String = when {
    v >= 1_000_000.0 -> String.format(Locale.US, "%.1fM", v / 1_000_000.0)
    v >= 1_000.0 -> String.format(Locale.US, "%.1fK", v / 1_000.0)
    v >= 10.0 -> String.format(Locale.US, "%.0f", v)
    else -> String.format(Locale.US, "%.1f", v)
}
