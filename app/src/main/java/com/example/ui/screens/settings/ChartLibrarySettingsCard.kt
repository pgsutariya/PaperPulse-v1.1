package com.example.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.ui.screens.chart.ChartHealthLog
import com.example.ui.screens.chart.ChartLibrary
import com.example.ui.theme.LocalTradingColors

/**
 * Picks the library that draws the app's charts. The web app offers the same list, because both
 * run the same chart page.
 *
 * A library that cannot start on this device falls back to the native canvas by itself, so no
 * choice here can leave a screen without a chart.
 */
@Composable
fun ChartLibrarySettingsCard(
    selected: ChartLibrary,
    onSelect: (ChartLibrary) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val lastCheck by ChartHealthLog.last.collectAsState()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("chart_library_settings_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("CHART LIBRARY", style = MaterialTheme.typography.labelLarge)
            Text(
                "Draws the Chart, GoCharting, detail, multi-chart and spread charts. If a library " +
                    "can't start on this device, that chart switches to the native canvas.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(modifier = Modifier.selectableGroup()) {
                ChartLibrary.entries.forEach { library ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = library == selected,
                                onClick = { onSelect(library) },
                                role = Role.RadioButton
                            )
                            .padding(vertical = 6.dp)
                            .testTag("chart_library_${library.engineId}"),
                        verticalAlignment = Alignment.Top
                    ) {
                        // onClick is null on purpose: the whole row is the touch target.
                        RadioButton(selected = library == selected, onClick = null)
                        Column(modifier = Modifier.padding(start = 10.dp)) {
                            Text(
                                library.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (library == selected) FontWeight.Bold else FontWeight.Normal
                            )
                            Text(
                                library.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                library.license,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            )
                        }
                    }
                }
            }
            // What the last web chart on this phone actually managed to draw. When a library shows a
            // blank chart, this line is what says why.
            lastCheck?.let { line ->
                Text(
                    "Last chart check: $line",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("chart_library_last_check")
                )
            }
        }
    }
}
