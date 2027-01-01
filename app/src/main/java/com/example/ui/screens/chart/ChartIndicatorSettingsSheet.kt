package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.chart.ChartIndicator
import com.example.domain.chart.ChartIndicatorCategory
import com.example.domain.chart.ChartIndicatorPreset
import com.example.ui.theme.LocalTradingColors
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChartIndicatorSettingsSheet(
    activeIndicators: Set<ChartIndicator>,
    savedDefaultPreset: ChartIndicatorPreset,
    hasUnsavedChanges: Boolean,
    presetSavedFeedback: String?,
    onToggleIndicator: (ChartIndicator) -> Unit,
    onSaveAsDefault: () -> Unit,
    onResetToDefaults: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("chart_indicator_settings_sheet")
    ) {
        ChartIndicatorSettingsSheetContent(
            activeIndicators = activeIndicators,
            savedDefaultPreset = savedDefaultPreset,
            hasUnsavedChanges = hasUnsavedChanges,
            presetSavedFeedback = presetSavedFeedback,
            onToggleIndicator = onToggleIndicator,
            onSaveAsDefault = onSaveAsDefault,
            onResetToDefaults = onResetToDefaults,
            onDismiss = onDismiss
        )
    }
}

@Composable
fun ChartIndicatorSettingsSheetContent(
    activeIndicators: Set<ChartIndicator>,
    savedDefaultPreset: ChartIndicatorPreset,
    hasUnsavedChanges: Boolean,
    presetSavedFeedback: String?,
    onToggleIndicator: (ChartIndicator) -> Unit,
    onSaveAsDefault: () -> Unit,
    onResetToDefaults: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val normalizedQuery = searchQuery.trim()
    val filteredByCategory = remember(normalizedQuery) {
        ChartIndicatorCategory.entries.mapNotNull { category ->
            val items = ChartIndicator.entries.filter { ind ->
                ind.category == category && (
                    normalizedQuery.isEmpty() ||
                        ind.displayName.contains(normalizedQuery, ignoreCase = true) ||
                        ind.subtitle.contains(normalizedQuery, ignoreCase = true) ||
                        category.title.contains(normalizedQuery, ignoreCase = true)
                    )
            }
            if (items.isEmpty()) null else category to items
        }
    }
    val totalMatches = remember(filteredByCategory) { filteredByCategory.sumOf { it.second.size } }
    Scaffold(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 360.dp, max = 640.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chart_indicator_settings_footer")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    HorizontalDivider(color = tradingColors.border)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onResetToDefaults,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("chart_reset_default_preset_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                            Text("Reset", maxLines = 1)
                        }
                        Button(
                            onClick = onSaveAsDefault,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.4f)
                                .heightIn(min = 48.dp)
                                .testTag("chart_save_default_preset_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BookmarkAdded,
                                contentDescription = null,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                            Text(
                                text = if (hasUnsavedChanges) "Save as default" else "Saved as default",
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("chart_indicator_settings_scroll_body"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Chart Indicators",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Toggles affect this chart only until you save as default",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("chart_indicator_settings_close")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close indicator settings")
                }
            }

            if (presetSavedFeedback != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = tradingColors.bullish.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, tradingColors.bullish.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chart_preset_saved_banner")
                ) {
                    Text(
                        text = presetSavedFeedback,
                        style = MaterialTheme.typography.labelMedium,
                        color = tradingColors.bullish,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search indicators (e.g. Zonex, VWAP, AI, SMC…)", maxLines = 1) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.testTag("chart_indicator_search_clear")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear indicator search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chart_indicator_search_input")
            )

            Text(
                text = if (normalizedQuery.isEmpty()) {
                    "Active: ${activeIndicators.size} • Saved default: ${savedDefaultPreset.enabled.size}"
                } else {
                    "Showing $totalMatches of ${ChartIndicator.entries.size} • Active: ${activeIndicators.size}"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (filteredByCategory.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No indicators match \"$normalizedQuery\". Try searching \"Zonex\", \"MMC\", \"EMA\", \"VWAP\", or \"AI\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            filteredByCategory.forEach { (category, items) ->
                Text(
                    text = category.title.uppercase(Locale.US),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        items.forEachIndexed { idx, indicator ->
                            val isOn = indicator in activeIndicators
                            val isInSaved = savedDefaultPreset.isEnabled(indicator)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("chart_indicator_row_${indicator.name.lowercase(Locale.US)}"),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = indicator.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (isInSaved) {
                                            Text(
                                                text = "DEFAULT",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Text(
                                        text = indicator.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = isOn,
                                    onCheckedChange = { onToggleIndicator(indicator) },
                                    modifier = Modifier.testTag("chart_indicator_switch_${indicator.name.lowercase(Locale.US)}")
                                )
                            }
                            if (idx < items.lastIndex) {
                                HorizontalDivider(
                                    color = tradingColors.border.copy(alpha = 0.5f),
                                    modifier = Modifier.padding(horizontal = 14.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
