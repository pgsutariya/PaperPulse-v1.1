package com.example.ui.screens.hub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.hub.ToolAvailability
import com.example.domain.hub.ToolDestination
import com.example.domain.hub.ToolHubRegistry
import com.example.domain.hub.ToolNavCategory
import com.example.domain.hub.ToolRegistryItem
import com.example.domain.hub.ToolTradingStyle
import com.example.ui.theme.LocalTradingColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolHubScreen(
    initialCategoryName: String = ToolNavCategory.MARKETS.name,
    onBack: () -> Unit,
    onNavigate: (ToolDestination) -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val initialCategory = remember(initialCategoryName) {
        ToolNavCategory.entries.firstOrNull { it.name.equals(initialCategoryName, ignoreCase = true) }
            ?: ToolNavCategory.MARKETS
    }
    var selectedCategory by rememberSaveable { mutableStateOf(initialCategory) }
    var selectedStyle by rememberSaveable { mutableStateOf(ToolTradingStyle.ALL) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val filteredTools = remember(selectedCategory, selectedStyle, searchQuery) {
        ToolHubRegistry.filter(
            category = selectedCategory,
            style = selectedStyle,
            query = searchQuery
        )
    }
    val grouped = remember(filteredTools) {
        filteredTools.groupBy { if (searchQuery.isNotBlank()) "${it.category.label} • ${it.subGroup}" else it.subGroup }
    }
    val (catLive, catTotal) = remember(selectedCategory) { ToolHubRegistry.liveCountFor(selectedCategory) }
    val (allLive, allTotal) = remember { ToolHubRegistry.totalLiveCount() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Tool Hub",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$allLive of $allTotal live • zero paywall locks",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("tool_hub_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .widthIn(max = 840.dp)
                .testTag("tool_hub_root")
        ) {
            // Search input
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search any tool (e.g., GEX, Ban List, Pair, PCR)") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = "Search tools") },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.testTag("tool_hub_clear_search")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("tool_hub_search_input")
            )

            // 7-category tab strip
            ScrollableTabRow(
                selectedTabIndex = ToolNavCategory.entries.indexOf(selectedCategory),
                edgePadding = 12.dp,
                divider = { HorizontalDivider(color = tradingColors.border) },
                modifier = Modifier.testTag("tool_hub_category_tabs")
            ) {
                ToolNavCategory.entries.forEach { cat ->
                    Tab(
                        selected = selectedCategory == cat && searchQuery.isBlank(),
                        onClick = {
                            selectedCategory = cat
                            if (searchQuery.isNotBlank()) searchQuery = ""
                        },
                        text = {
                            Text(
                                text = cat.label,
                                fontWeight = if (selectedCategory == cat) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        modifier = Modifier.testTag("tool_hub_cat_${cat.name.lowercase()}")
                    )
                }
            }

            // 7 trading-style filter pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .testTag("tool_hub_style_pills"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ToolTradingStyle.entries.forEach { style ->
                    val isSelected = selectedStyle == style
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedStyle = style },
                        label = { Text(style.label) },
                        leadingIcon = {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                            ) {
                                Text(
                                    text = style.badgeLetter,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.testTag("tool_hub_style_${style.name.lowercase()}")
                    )
                }
            }

            // Category availability status bar (replaces paywall banner)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, tradingColors.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (searchQuery.isNotBlank()) {
                            "${filteredTools.size} matching tools across all desks"
                        } else {
                            "${selectedCategory.label} • $catLive of $catTotal tools live"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "NEXT = Roadmap",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            // Grouped tool cards
            if (grouped.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No tools match this style & search filter. Tap \"All\" to reset.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("tool_hub_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    grouped.forEach { (groupTitle, toolsInGroup) ->
                        item(key = "hdr_$groupTitle") {
                            Text(
                                text = groupTitle.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                            )
                        }
                        items(toolsInGroup, key = { it.id }) { tool ->
                            ToolHubRowCard(
                                item = tool,
                                icon = iconForCategory(tool.category),
                                onClick = {
                                    val dest = tool.destination
                                    if (tool.availability == ToolAvailability.LIVE && dest != null) {
                                        onNavigate(dest)
                                    } else {
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                "${tool.title}: ${tool.roadmapNote ?: "Scheduled for next release."}"
                                            )
                                        }
                                    }
                                }
                            )
                        }
                    }
                    item(key = "bottom_spacer") {
                        Spacer(Modifier.height(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolHubRowCard(
    item: ToolRegistryItem,
    icon: ImageVector,
    onClick: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val isLive = item.availability == ToolAvailability.LIVE
    val badgeBg = if (isLive) tradingColors.bullishContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val badgeText = if (isLive) tradingColors.bullish else MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(onClick = onClick)
            .testTag("tool_hub_item_${item.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (isLive) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    )
            ) {
                Icon(
                    imageVector = if (isLive) icon else Icons.Rounded.Schedule,
                    contentDescription = item.title,
                    tint = if (isLive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(shape = RoundedCornerShape(6.dp), color = badgeBg) {
                        Text(
                            text = item.availability.badge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = badgeText,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isLive) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Open ${item.title}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

private fun iconForCategory(category: ToolNavCategory): ImageVector = when (category) {
    ToolNavCategory.MARKETS -> Icons.Rounded.Insights
    ToolNavCategory.OPTIONS -> Icons.Rounded.GridOn
    ToolNavCategory.RESEARCH -> Icons.Rounded.ShowChart
    ToolNavCategory.STRATEGIES -> Icons.Rounded.Science
    ToolNavCategory.SIGNALS -> Icons.Rounded.Bolt
    ToolNavCategory.TRADE -> Icons.Rounded.SwapHoriz
    ToolNavCategory.LEARN -> Icons.Rounded.School
}
