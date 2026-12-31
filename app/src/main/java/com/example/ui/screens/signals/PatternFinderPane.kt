package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.screener.DailyOhlcvBar
import com.example.domain.screener.PatternFinderEngine
import com.example.domain.screener.PatternMatch
import com.example.domain.screener.PatternPreset
import com.example.ui.theme.LocalTradingColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Interactive on-device Shape / Pattern Finder ("Draw a shape, find charts"):
 * - Finger-draw canvas or 1-click presets (V-Recovery, Cup & Handle, Ascending Base, Flag BO)
 * - Runs DTW + Pearson similarity search on rolling 30D / 60D closing price windows
 * - Overlay sparkline comparing your sketch against each matched stock
 */
@Composable
internal fun PatternFinderPane(
    barsBySymbol: Map<String, List<DailyOhlcvBar>>,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier
) {
    val sketch = remember {
        mutableStateListOf<Float>().apply { addAll(PatternPreset.CUP_HANDLE.points) }
    }
    var windowDays by rememberSaveable { mutableIntStateOf(30) }
    var searchNonce by rememberSaveable { mutableIntStateOf(1) }
    var matches by remember { mutableStateOf<List<PatternMatch>>(emptyList()) }

    LaunchedEffect(barsBySymbol, windowDays, searchNonce) {
        if (barsBySymbol.isEmpty() || sketch.size < 4) {
            matches = emptyList()
            return@LaunchedEffect
        }
        val pts = sketch.toList()
        matches = withContext(Dispatchers.Default) {
            PatternFinderEngine.search(pts, barsBySymbol, windowDays = windowDays, topK = 8)
        }
    }

    val normalizedQuery = remember(sketch.size, searchNonce) {
        PatternFinderEngine.normalize(PatternFinderEngine.resample(sketch.toList(), 30))
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("pattern_finder_list"),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "pf_sketch_card") {
            val primaryColor = MaterialTheme.colorScheme.primary
            val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Pattern Finder (DTW Sketch)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "Draw a price shape below or tap a preset — matches rolling ${windowDays}D closes on-device.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Preset buttons
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PatternPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    sketch.clear()
                                    sketch.addAll(preset.points)
                                    searchNonce++
                                },
                                label = { Text(preset.label) },
                                modifier = Modifier.testTag("pf_preset_${preset.name.lowercase(Locale.ENGLISH)}")
                            )
                        }
                    }

                    // Window toggle + Clear
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(30, 60).forEach { d ->
                                FilterChip(
                                    selected = windowDays == d,
                                    onClick = { windowDays = d },
                                    label = { Text("${d}D Window") }
                                )
                            }
                        }
                        OutlinedButton(onClick = {
                            sketch.clear()
                            matches = emptyList()
                        }) {
                            Text("Clear")
                        }
                    }

                    // Interactive drawing pad
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        sketch.clear()
                                        val normY = (1f - (offset.y / size.height.coerceAtLeast(1))).coerceIn(0f, 1f)
                                        sketch.add(normY)
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val normY = (1f - (change.position.y / size.height.coerceAtLeast(1))).coerceIn(0f, 1f)
                                        sketch.add(normY)
                                    },
                                    onDragEnd = {
                                        if (sketch.size >= 4) searchNonce++
                                    }
                                )
                            }
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                            val w = size.width
                            val h = size.height
                            for (k in 1..3) {
                                val y = h * (k / 4f)
                                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                            }
                            if (sketch.size >= 2) {
                                val path = Path()
                                sketch.forEachIndexed { i, v ->
                                    val x = (i.toFloat() / (sketch.size - 1).toFloat()) * w
                                    val y = h - (v.coerceIn(0f, 1f) * h)
                                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                }
                                drawPath(path, color = primaryColor, style = Stroke(width = 5f, cap = StrokeCap.Round))
                            }
                        }
                        if (sketch.isEmpty()) {
                            Text(
                                "Drag left-to-right to draw a chart shape",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }
                }
            }
        }

        if (barsBySymbol.isEmpty()) {
            item(key = "pf_empty") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "No daily OHLCV bars loaded yet. Refresh Swing Setups once online to match chart shapes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            item(key = "pf_hdr") {
                Text(
                    "Top Matches (${matches.size} shown from ${barsBySymbol.size} symbols)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            items(matches, key = { it.symbol }) { m ->
                PatternMatchCard(match = m, queryNormalized = normalizedQuery)
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun PatternMatchCard(match: PatternMatch, queryNormalized: List<Float>) {
    val colors = LocalTradingColors.current
    val matchColor = if (match.similarityPct >= 75) colors.bullish else MaterialTheme.colorScheme.primary
    val queryColor = MaterialTheme.colorScheme.outline
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(match.symbol, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "${match.windowDays}D • Corr ${String.format(Locale.ENGLISH, "%.2f", match.correlation)} • Ret ${if (match.returnPct >= 0) "+" else ""}${String.format(Locale.ENGLISH, "%.1f%%", match.returnPct)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // Sparkline overlay: dashed/faint sketch vs actual stock closing curve
            Canvas(modifier = Modifier.width(86.dp).height(38.dp).padding(horizontal = 4.dp)) {
                val w = size.width
                val h = size.height
                if (queryNormalized.size >= 2) {
                    val qp = Path()
                    queryNormalized.forEachIndexed { idx, v ->
                        val x = (idx.toFloat() / (queryNormalized.size - 1)) * w
                        val y = h - (v * h)
                        if (idx == 0) qp.moveTo(x, y) else qp.lineTo(x, y)
                    }
                    drawPath(qp, color = queryColor.copy(alpha = 0.55f), style = Stroke(width = 2f))
                }
                if (match.normalizedWindow.size >= 2) {
                    val mp = Path()
                    match.normalizedWindow.forEachIndexed { idx, v ->
                        val x = (idx.toFloat() / (match.normalizedWindow.size - 1)) * w
                        val y = h - (v * h)
                        if (idx == 0) mp.moveTo(x, y) else mp.lineTo(x, y)
                    }
                    drawPath(mp, color = matchColor, style = Stroke(width = 3f))
                }
            }
            Surface(shape = RoundedCornerShape(6.dp), color = if (match.similarityPct >= 75) colors.bullishContainer else MaterialTheme.colorScheme.primaryContainer) {
                Text(
                    "${match.similarityPct}%",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = matchColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}
