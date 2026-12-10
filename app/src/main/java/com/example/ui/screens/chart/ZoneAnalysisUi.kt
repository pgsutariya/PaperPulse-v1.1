package com.example.ui.screens.chart

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.signal.Candle
import com.example.domain.zones.MtfaEngine
import com.example.domain.zones.MtfaPreset
import com.example.domain.zones.MtfaReport
import com.example.domain.zones.MtfaSide
import com.example.domain.zones.MtfaStatus
import com.example.domain.zones.MtfaVerdict
import com.example.domain.zones.SdZoneKind
import com.example.domain.zones.SupplyDemandZone
import com.example.domain.zones.SupplyDemandZones
import com.example.ui.theme.LocalTradingColors

/** Which demand/supply zones the chart draws, and how. */
object SdZoneOverlay {

    /** The nearest three fresh or once-tested zones on each side of the last close. */
    fun select(candles: List<Candle>, perSide: Int = 3): List<SupplyDemandZone> {
        if (candles.size < 10) return emptyList()
        val zones = SupplyDemandZones.detect(candles, maxTests = 1)
        val price = candles.last().close
        return SupplyDemandZones.nearest(zones, price, SdZoneKind.DEMAND).take(perSide) +
            SupplyDemandZones.nearest(zones, price, SdZoneKind.SUPPLY).take(perSide)
    }

    /** Boxes for the Lightweight Charts page: from the base to the right edge, labelled. */
    fun boxes(candles: List<Candle>, zones: List<SupplyDemandZone>, isDark: Boolean): List<ChartZoneBoxSpec> =
        zones.mapNotNull { z ->
            val start = candles.getOrNull(z.baseStart) ?: return@mapNotNull null
            ChartZoneBoxSpec(
                id = "sd_${z.kind.name}_${z.startTimeMillis}",
                high = z.top,
                low = z.bottom,
                startTimeSec = start.timestamp.epochSecond,
                endTimeSec = 0L,
                colorHex = if (z.isDemand) LightweightChartOverlays.bullColor(isDark) else LightweightChartOverlays.bearColor(isDark),
                label = z.label
            )
        }
}

/** The "D/S Zones" and "MTFA" chips shown beside the chart's other overlay toggles. */
@Composable
fun ZoneToolsChips(sdZonesOn: Boolean, onToggleZones: () -> Unit, onOpenMtfa: () -> Unit) {
    FilterChip(
        selected = sdZonesOn,
        onClick = onToggleZones,
        label = { Text("D/S Zones") },
        modifier = Modifier.testTag("chart_quick_toggle_sd_zones")
    )
    FilterChip(
        selected = false,
        onClick = onOpenMtfa,
        label = { Text("MTFA") },
        modifier = Modifier.testTag("chart_open_mtfa")
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MtfaSheet(
    state: MtfaUiState,
    symbol: String,
    onRun: (MtfaPreset, MtfaSide) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var preset by remember { mutableStateOf(state.preset) }
    var side by remember { mutableStateOf(state.side) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("chart_mtfa_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Multi-timeframe analysis · $symbol", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Higher timeframe for location, middle for trend, lower for the entry zone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text("Timeframes", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MtfaPreset.entries.forEach { p ->
                    FilterChip(
                        selected = preset == p,
                        onClick = { preset = p },
                        label = { Text("${p.name} · ${p.framesLabel}") },
                        modifier = Modifier.testTag("mtfa_preset_${p.name}")
                    )
                }
            }
            Text("Scan side", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MtfaSide.entries.forEach { s ->
                    FilterChip(
                        selected = side == s,
                        onClick = { side = s },
                        label = { Text(s.label) },
                        modifier = Modifier.testTag("mtfa_side_${s.name}")
                    )
                }
            }
            Button(
                onClick = { onRun(preset, side) },
                enabled = !state.running,
                modifier = Modifier.fillMaxWidth().testTag("mtfa_run")
            ) { Text(if (state.running) "Analysing…" else "Analyse") }

            if (state.running) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    "Loading ${state.preset.framesLabel} history…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("mtfa_error"))
            }
            state.report?.let { MtfaReportCard(it, state.symbol.ifBlank { symbol }) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun statusColor(status: MtfaStatus): Color {
    val c = LocalTradingColors.current
    return when (status) {
        MtfaStatus.PASS -> c.bullish
        MtfaStatus.CAUTION -> c.amber
        MtfaStatus.FAIL -> c.bearish
    }
}

@Composable
private fun MtfaReportCard(report: MtfaReport, symbol: String) {
    val colors = LocalTradingColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val verdictColor = when (report.verdict) {
        MtfaVerdict.STRONG -> colors.bullish
        MtfaVerdict.MODERATE -> colors.amber
        MtfaVerdict.WEAK -> colors.bearish
        MtfaVerdict.NO_SETUP -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.border),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag("mtfa_report")
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(report.verdict.label, color = verdictColor, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("${report.side.label} · ${report.preset.name} (${report.preset.framesLabel})", style = MaterialTheme.typography.labelMedium)
            }
            Text(report.reason, style = MaterialTheme.typography.bodyMedium)
            report.levels?.let { l ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LevelCell("Entry", MtfaEngine.fmt(l.entry), MaterialTheme.colorScheme.primary)
                    LevelCell("Stop", MtfaEngine.fmt(l.stop), colors.bearish)
                    LevelCell("Target", MtfaEngine.fmt(l.target), colors.bullish)
                    LevelCell("R:R", "1:" + String.format(java.util.Locale.US, "%.1f", l.rewardToRisk), MaterialTheme.colorScheme.onSurface)
                }
            }
            report.steps.forEach { s ->
                Column {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.status.name, color = statusColor(s.status), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text("${s.title}: ${s.label}", style = MaterialTheme.typography.labelLarge)
                    }
                    Text(s.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (report.warnings.isNotEmpty()) {
                Text("Warnings", style = MaterialTheme.typography.labelLarge, color = colors.amber)
                report.warnings.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
            report.alternate?.let { a ->
                Text(
                    "Other side (${a.side.label}): ${a.verdict.label}. ${a.reason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                "Rule-based analysis for study, not a recommendation.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { clipboard.setText(AnnotatedString(MtfaEngine.formatReport(report, symbol))) },
                    modifier = Modifier.testTag("mtfa_copy")
                ) { Text("Copy") }
                OutlinedButton(
                    onClick = {
                        val text = MtfaEngine.formatReport(report, symbol)
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "MTFA report · $symbol")
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        context.startActivity(Intent.createChooser(send, "Export MTFA report"))
                    },
                    modifier = Modifier.testTag("mtfa_export")
                ) { Text("Export report") }
            }
        }
    }
}

@Composable
private fun LevelCell(label: String, value: String, color: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, color = color, fontWeight = FontWeight.Bold)
    }
}
