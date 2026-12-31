package com.example.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Single shared typography style for Signals, Open, Tiers, Journal, and Performance tabs
 * across every signal section so font size and weight stay uniform everywhere.
 */
@Composable
fun signalSubTabTextStyle(selected: Boolean): TextStyle =
    MaterialTheme.typography.labelMedium.copy(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
    )

data class SignalSubTabItem(
    val key: String,
    val label: String,
    val count: Int? = null,
    val testTag: String
)

/**
 * Shared pinned sub-tab bar for all signal sections (Signals | Open | Tiers | Journal | Performance).
 * Always mount this OUTSIDE/ABOVE LazyColumn so taps register immediately without scroll contention.
 */
@Composable
fun SignalSubTabBar(
    items: List<SignalSubTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val safeIndex = selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    ScrollableTabRow(
        selectedTabIndex = safeIndex,
        edgePadding = 8.dp,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        items.forEachIndexed { idx, item ->
            val selected = idx == safeIndex
            val title = if (item.count != null && item.count > 0) {
                "${item.label} (${item.count})"
            } else {
                item.label
            }
            Tab(
                selected = selected,
                onClick = { onSelect(idx) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(item.testTag),
                text = {
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = signalSubTabTextStyle(selected)
                    )
                }
            )
        }
    }
}

/**
 * Honest empty state for Open / Tiers / Journal / Performance tabs when no tracked data exists.
 */
@Composable
fun SignalSectionEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier
) {
    EmptyStatePanel(
        icon = Icons.Rounded.Inbox,
        title = title,
        subtitle = message,
        modifier = modifier
    )
}
