package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

val NSE_STOP_CHART_INDICES: List<String> = listOf(
    "NIFTY",
    "BANKNIFTY",
    "FINNIFTY",
    "MIDCPNIFTY"
)

data class IndicesStopChartState(
    val selectedIndex: String = "NIFTY",
    val snapshot: OptionChainSnapshot? = null,
    val isLoading: Boolean = false,
    val isSeededFallback: Boolean = false,
    val lastUpdatedMillis: Long = 0L
)

private enum class ReversalBias { BULLISH, BEARISH, BREAKOUT_WARN, NEUTRAL }

private data class OiWallSummary(
    val focusedRows: List<OptionChainRow>,
    val resWall: OptionChainRow?,
    val supWall: OptionChainRow?,
    val cumCallOi: Long,
    val cumPutOi: Long,
    val cumCallChg: Long,
    val cumPutChg: Long,
    val pcr: Double,
    val netDeltaOi: Long,
    val maxStrikeOi: Long,
    val alertText: String,
    val alertBias: ReversalBias
)

private fun fmtCompactOi(value: Long): String {
    val absVal = abs(value)
    val sign = if (value < 0) "-" else ""
    return when {
        absVal >= 10_000_000L -> String.format(Locale.US, "%s%.2fCr", sign, absVal / 1e7)
        absVal >= 100_000L -> String.format(Locale.US, "%s%.1fL", sign, absVal / 1e5)
        absVal >= 1_000L -> String.format(Locale.US, "%s%.1fK", sign, absVal / 1e3)
        else -> value.toString()
    }
}

private fun fmtSignedOi(value: Long): String =
    (if (value >= 0L) "+" else "") + fmtCompactOi(value)

private fun computeOiWallSummary(indexName: String, snap: OptionChainSnapshot): OiWallSummary {
    val rows = snap.rows
    if (rows.isEmpty()) {
        return OiWallSummary(
            focusedRows = emptyList(),
            resWall = null,
            supWall = null,
            cumCallOi = 0L,
            cumPutOi = 0L,
            cumCallChg = 0L,
            cumPutChg = 0L,
            pcr = 1.0,
            netDeltaOi = 0L,
            maxStrikeOi = 1L,
            alertText = "Waiting for cumulative OI data…",
            alertBias = ReversalBias.NEUTRAL
        )
    }

    val spot = snap.spotPrice.toDouble()
    val atmIdx = rows.indices.minByOrNull { abs(rows[it].strikePrice.toDouble() - spot) } ?: 0
    val start = (atmIdx - 5).coerceAtLeast(0)
    val end = (atmIdx + 6).coerceAtMost(rows.size)
    val focused = rows.subList(start, end).sortedByDescending { it.strikePrice }

    var cumCallOi = 0L
    var cumPutOi = 0L
    var cumCallChg = 0L
    var cumPutChg = 0L
    var resWall: OptionChainRow? = null
    var supWall: OptionChainRow? = null
    var maxStrikeOi = 1L

    focused.forEach { row ->
        val cOi = row.call?.openInterest ?: 0L
        val pOi = row.put?.openInterest ?: 0L
        val cChg = row.call?.oiChange ?: 0L
        val pChg = row.put?.oiChange ?: 0L
        cumCallOi += cOi
        cumPutOi += pOi
        cumCallChg += cChg
        cumPutChg += pChg
        if (cOi > (resWall?.call?.openInterest ?: -1L)) resWall = row
        if (pOi > (supWall?.put?.openInterest ?: -1L)) supWall = row
        maxStrikeOi = max(maxStrikeOi, max(cOi, pOi))
    }

    val pcr = if (cumCallOi > 0L) cumPutOi.toDouble() / cumCallOi.toDouble() else 1.0
    val netDelta = cumPutChg - cumCallChg
    val resStrike = resWall?.strikePrice?.toDouble() ?: spot
    val supStrike = supWall?.strikePrice?.toDouble() ?: spot
    val distResPct = if (spot > 0.0) ((resStrike - spot) / spot) * 100.0 else 99.0
    val distSupPct = if (spot > 0.0) ((spot - supStrike) / spot) * 100.0 else 99.0
    val resChg = resWall?.call?.oiChange ?: 0L
    val supChg = supWall?.put?.oiChange ?: 0L

    val (bias, text) = when {
        resWall != null && abs(distResPct) <= 0.40 && resChg > 0L -> ReversalBias.BEARISH to
            "Resistance Wall Reversal Watch: $indexName spot (${String.format(Locale.US, "%.1f", spot)}) is within ${String.format(Locale.US, "%.2f", abs(distResPct))}% of heavy Call OI Wall at ${resWall.strikePrice.toInt()} (${fmtSignedOi(resChg)} ΔOI)."
        supWall != null && abs(distSupPct) <= 0.40 && supChg > 0L -> ReversalBias.BULLISH to
            "Support Wall Bounce Watch: $indexName spot (${String.format(Locale.US, "%.1f", spot)}) is testing major Put OI Wall at ${supWall.strikePrice.toInt()} (${fmtSignedOi(supChg)} ΔOI)."
        resWall != null && distResPct <= 0.30 && resChg < 0L -> ReversalBias.BREAKOUT_WARN to
            "Short-Covering Breakout Watch: Call unwinding (${fmtSignedOi(resChg)}) at ${resWall.strikePrice.toInt()} resistance wall signals upside stop-hunt risk."
        netDelta > 0L && pcr >= 1.05 -> ReversalBias.BULLISH to
            "Bullish OI Wall Structure: Cumulative Put ΔOI (${fmtSignedOi(cumPutChg)}) exceeds Call ΔOI (${fmtSignedOi(cumCallChg)}). Support ${supWall?.strikePrice?.toInt() ?: "--"} → Resistance ${resWall?.strikePrice?.toInt() ?: "--"}."
        netDelta < 0L && pcr <= 0.95 -> ReversalBias.BEARISH to
            "Bearish OI Wall Structure: Fresh Call writing (${fmtSignedOi(cumCallChg)} ΔOI) capping upside near ${resWall?.strikePrice?.toInt() ?: "--"}. Support sits at ${supWall?.strikePrice?.toInt() ?: "--"}."
        else -> ReversalBias.NEUTRAL to
            "Range-Bound OI Walls: $indexName pinned between Put Support ${supWall?.strikePrice?.toInt() ?: "--"} and Call Resistance ${resWall?.strikePrice?.toInt() ?: "--"} (PCR ${String.format(Locale.US, "%.2f", pcr)})."
    }

    return OiWallSummary(
        focusedRows = focused,
        resWall = resWall,
        supWall = supWall,
        cumCallOi = cumCallOi,
        cumPutOi = cumPutOi,
        cumCallChg = cumCallChg,
        cumPutChg = cumPutChg,
        pcr = pcr,
        netDeltaOi = netDelta,
        maxStrikeOi = maxStrikeOi,
        alertText = text,
        alertBias = bias
    )
}

/**
 * Visual 'Indices Stop Chart' section inside the Chart panel showing real-time cumulative
 * Call/Put OI strike changes and Support/Resistance walls for major NSE indices.
 */
@Composable
fun IndicesStopChartPanel(
    state: IndicesStopChartState,
    onSelectIndex: (String) -> Unit,
    onRefresh: () -> Unit,
    onStrikeTapped: (indexSymbol: String, strikePrice: Double) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val snap = state.snapshot
    val summary = remember(state.selectedIndex, snap) {
        snap?.let { computeOiWallSummary(state.selectedIndex, it) }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("indices_stop_chart_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "Indices Stop Chart",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "INDICES STOP CHART",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (state.isSeededFallback) {
                                colors.amber.copy(alpha = 0.18f)
                            } else {
                                colors.bullish.copy(alpha = 0.18f)
                            }
                        ) {
                            Text(
                                text = if (state.isSeededFallback) "SPOT-ANCHORED OI" else "● LIVE NSE OI",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (state.isSeededFallback) colors.amber else colors.bullish,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "Cumulative OI strike changes & Support/Resistance walls to spot trend reversals",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("indices_stop_chart_refresh")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh Indices Stop Chart OI"
                    )
                }
            }

            // Index selector pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                NSE_STOP_CHART_INDICES.forEach { idx ->
                    val selected = idx.equals(state.selectedIndex, ignoreCase = true)
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectIndex(idx) },
                        label = {
                            Text(
                                text = idx,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.testTag("isc_index_chip_${idx.lowercase()}")
                    )
                }
            }

            if (state.isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            if (snap == null || summary == null || summary.focusedRows.isEmpty()) {
                Text(
                    text = "Loading real-time NSE cumulative OI strike walls for ${state.selectedIndex}…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                return@Column
            }

            // Reversal / Stop-Hunt Alert Banner
            val bannerColor = when (summary.alertBias) {
                ReversalBias.BULLISH -> colors.bullish
                ReversalBias.BEARISH -> colors.bearish
                ReversalBias.BREAKOUT_WARN -> colors.amber
                ReversalBias.NEUTRAL -> MaterialTheme.colorScheme.primary
            }
            val bannerIcon = when (summary.alertBias) {
                ReversalBias.BULLISH -> Icons.AutoMirrored.Rounded.TrendingUp
                ReversalBias.BEARISH -> Icons.AutoMirrored.Rounded.TrendingDown
                ReversalBias.BREAKOUT_WARN -> Icons.Rounded.WarningAmber
                ReversalBias.NEUTRAL -> Icons.Rounded.Shield
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = bannerColor.copy(alpha = 0.13f),
                border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.42f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = bannerIcon,
                        contentDescription = null,
                        tint = bannerColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = summary.alertText,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // 2x2 Summary KPI Cards
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OiWallKpiCard(
                    label = "Resistance Wall (Call)",
                    value = summary.resWall?.strikePrice?.toInt()?.toString() ?: "--",
                    sub = summary.resWall?.call?.let {
                        "OI ${fmtCompactOi(it.openInterest)} • Δ ${fmtSignedOi(it.oiChange)}"
                    } ?: "--",
                    valueColor = colors.bearish,
                    modifier = Modifier.weight(1f)
                )
                OiWallKpiCard(
                    label = "Support Wall (Put)",
                    value = summary.supWall?.strikePrice?.toInt()?.toString() ?: "--",
                    sub = summary.supWall?.put?.let {
                        "OI ${fmtCompactOi(it.openInterest)} • Δ ${fmtSignedOi(it.oiChange)}"
                    } ?: "--",
                    valueColor = colors.bullish,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OiWallKpiCard(
                    label = "${state.selectedIndex} Spot • ${snap.expiry}",
                    value = String.format(Locale.US, "%,.2f", snap.spotPrice.toDouble()),
                    sub = "ATM ${snap.atmStrike.toInt()} • PCR ${String.format(Locale.US, "%.2f", summary.pcr)}",
                    valueColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                OiWallKpiCard(
                    label = "Cum ΔOI (Put − Call)",
                    value = fmtSignedOi(summary.netDeltaOi),
                    sub = "Put ${fmtCompactOi(summary.cumPutOi)} vs Call ${fmtCompactOi(summary.cumCallOi)}",
                    valueColor = if (summary.netDeltaOi >= 0L) colors.bullish else colors.bearish,
                    modifier = Modifier.weight(1f)
                )
            }

            // Legend row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    OiLegendDot(label = "Put Support Wall", color = colors.bullish)
                    OiLegendDot(label = "Call Resistance Wall", color = colors.bearish)
                }
                Text(
                    text = "Tap strike to plot level",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Strike-by-strike visual horizontal OI & ΔOI walls
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                summary.focusedRows.forEach { row ->
                    val putOi = row.put?.openInterest ?: 0L
                    val callOi = row.call?.openInterest ?: 0L
                    val putChg = row.put?.oiChange ?: 0L
                    val callChg = row.call?.oiChange ?: 0L
                    val putFrac = (putOi.toFloat() / summary.maxStrikeOi.toFloat()).coerceIn(0.03f, 1f)
                    val callFrac = (callOi.toFloat() / summary.maxStrikeOi.toFloat()).coerceIn(0.03f, 1f)
                    val isRes = summary.resWall?.strikePrice == row.strikePrice
                    val isSup = summary.supWall?.strikePrice == row.strikePrice
                    val isAtm = row.isAtm

                    val borderCol = when {
                        isAtm -> MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
                        isRes -> colors.bearish.copy(alpha = 0.6f)
                        isSup -> colors.bullish.copy(alpha = 0.6f)
                        else -> Color.Transparent
                    }
                    val rowBg = if (isAtm) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    }

                    Surface(
                        shape = RoundedCornerShape(9.dp),
                        color = rowBg,
                        border = BorderStroke(1.dp, borderCol),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onStrikeTapped(state.selectedIndex, row.strikePrice.toDouble())
                            }
                            .testTag("isc_strike_row_${row.strikePrice.toInt()}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // Put Support side (left)
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.End
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = fmtCompactOi(putOi),
                                        style = MonoPriceSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = fmtSignedOi(putChg),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (putChg >= 0L) colors.bullish else colors.bearish,
                                        maxLines = 1
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(10.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(putFrac)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(
                                                Brush.horizontalGradient(
                                                    listOf(colors.bullish.copy(alpha = 0.75f), colors.bullish)
                                                )
                                            )
                                    )
                                }
                            }

                            // Center Strike & Wall Badge
                            Column(
                                modifier = Modifier.width(68.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = row.strikePrice.toInt().toString(),
                                    style = MonoPriceSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                                val badgeText = when {
                                    isRes -> "RES WALL"
                                    isSup -> "SUP WALL"
                                    isAtm -> "ATM"
                                    else -> null
                                }
                                if (badgeText != null) {
                                    val badgeCol = when {
                                        isRes -> colors.bearish
                                        isSup -> colors.bullish
                                        else -> MaterialTheme.colorScheme.primary
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = badgeCol.copy(alpha = 0.2f),
                                        modifier = Modifier.padding(top = 2.dp)
                                    ) {
                                        Text(
                                            text = badgeText,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = badgeCol,
                                            maxLines = 1,
                                            overflow = TextOverflow.Clip,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }

                            // Call Resistance side (right)
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.Start
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = fmtCompactOi(callOi),
                                        style = MonoPriceSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = fmtSignedOi(callChg),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (callChg >= 0L) colors.bearish else colors.bullish,
                                        maxLines = 1
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(10.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(callFrac)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(
                                                Brush.horizontalGradient(
                                                    listOf(colors.bearish, colors.bearish.copy(alpha = 0.75f))
                                                )
                                            )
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

@Composable
private fun OiWallKpiCard(
    label: String,
    value: String,
    sub: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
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
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = valueColor,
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
private fun OiLegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
