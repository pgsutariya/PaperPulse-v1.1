package com.example.ui.screens.watchlist

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.Instrument
import com.example.domain.workspace.SavedWorkspace
import com.example.domain.workspace.WatchlistSummary
import com.example.domain.workspace.WorkspacePolicy
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall

/**
 * Phase 6.1 & 6.2 Watchlist Switcher + Saved Workspaces + Multi-Chart quick-action bar
 * rendered at the top of the Watchlist screen.
 */
@Composable
fun WatchlistSwitcherBar(
    watchlists: List<WatchlistSummary>,
    activeWatchlistId: String,
    activeSymbolCount: Int,
    savedWorkspacesCount: Int,
    policy: WorkspacePolicy,
    onSelectWatchlist: (String) -> Unit,
    onOpenCreateWatchlist: () -> Unit,
    onOpenRenameWatchlist: (WatchlistSummary) -> Unit,
    onDeleteWatchlist: (String) -> Unit,
    onOpenAddSymbols: () -> Unit,
    onOpenWorkspaces: () -> Unit,
    onOpenMultiChart: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val activeWatchlist = watchlists.firstOrNull { it.id == activeWatchlistId }
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("watchlist_switcher_bar"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "WATCHLISTS (${watchlists.size}/${policy.maxWatchlists}) • $activeSymbolCount/${policy.maxSymbolsPerWatchlist} SYMBOLS",
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("watchlist_manage_menu_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = "Manage active watchlist",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Add Symbols to Watchlist") },
                            leadingIcon = { Icon(Icons.Rounded.PlaylistAdd, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onOpenAddSymbols()
                            }
                        )
                        if (activeWatchlist != null) {
                            DropdownMenuItem(
                                text = { Text("Rename \"${activeWatchlist.name}\"") },
                                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenRenameWatchlist(activeWatchlist)
                                }
                            )
                            if (watchlists.size > 1) {
                                DropdownMenuItem(
                                    text = { Text("Delete \"${activeWatchlist.name}\"") },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.Delete,
                                            contentDescription = null,
                                            tint = tradingColors.bearish
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onDeleteWatchlist(activeWatchlist.id)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Watchlist selector chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                watchlists.forEach { wl ->
                    val selected = wl.id == activeWatchlistId
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectWatchlist(wl.id) },
                        label = {
                            Text(
                                text = "${wl.name} (${wl.symbolCount})",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        modifier = Modifier.testTag("watchlist_tab_${wl.id}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                }

                AssistChip(
                    onClick = onOpenCreateWatchlist,
                    enabled = policy.canCreateWatchlist(watchlists.size),
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Create new watchlist",
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (policy.canCreateWatchlist(watchlists.size)) "New List" else "Max (${policy.maxWatchlists})",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    modifier = Modifier.testTag("watchlist_create_button")
                )
            }

            // Secondary action strip: + Symbols | Saved Workspaces (Room) | 2x2 Multi-Chart
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = onOpenAddSymbols,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.PlaylistAdd,
                            contentDescription = "Add symbols to active watchlist",
                            tint = tradingColors.bullish,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "+ Symbols",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.bullish
                        )
                    },
                    modifier = Modifier.testTag("watchlist_add_symbols_button")
                )

                AssistChip(
                    onClick = onOpenWorkspaces,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Bookmark,
                            contentDescription = "Open saved workspaces",
                            tint = tradingColors.violet,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "Workspaces ($savedWorkspacesCount/${policy.maxSavedWorkspaces})",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tradingColors.violet
                        )
                    },
                    modifier = Modifier.testTag("watchlist_workspaces_button")
                )

                AssistChip(
                    onClick = onOpenMultiChart,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.GridView,
                            contentDescription = "Open 2x2 multi-chart layout",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = "Multi-Chart (2×2)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    },
                    modifier = Modifier.testTag("watchlist_open_multichart_button")
                )
            }
        }
    }
}

/** Dialog for creating a new watchlist or renaming an existing one. */
@Composable
fun CreateOrRenameWatchlistDialog(
    title: String,
    initialName: String = "",
    confirmLabel: String = "Save",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(32) },
                label = { Text("Watchlist Name") },
                placeholder = { Text("e.g. Swing Leaders, Bank Nifty, Crypto") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("watchlist_name_input")
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onConfirm(name.trim())
                        onDismiss()
                    }
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("watchlist_dialog_confirm")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/** Dialog letting the user toggle symbols from the instrument universe into/out of the active watchlist. */
@Composable
fun AddSymbolsToWatchlistDialog(
    watchlistName: String,
    allInstruments: List<Instrument>,
    memberSymbols: Set<String>,
    maxSymbols: Int,
    onToggleSymbol: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var filter by remember { mutableStateOf("") }
    val filtered = remember(allInstruments, filter) {
        if (filter.isBlank()) allInstruments else allInstruments.filter {
            it.symbol.contains(filter, ignoreCase = true) ||
                it.displayName.contains(filter, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Edit \"$watchlistName\"", fontWeight = FontWeight.Bold)
                Text(
                    text = "${memberSymbols.size} / $maxSymbols symbols",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    placeholder = { Text("Filter symbols...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(filtered, key = { it.symbol }) { inst ->
                        val checked = inst.symbol in memberSymbols
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = inst.symbol,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${inst.segment.label} • ${inst.displayName}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { shouldAdd -> onToggleSymbol(inst.symbol, shouldAdd) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) { Text("Done") }
        }
    )
}

/**
 * Shared Room-backed Saved Workspaces dialog used from both the Watchlist screen and Multi-Chart screen.
 *
 * Persists up to [maxWorkspaces] workspace snapshots (Free-tier parity: 30) strictly in Room.
 */
@Composable
fun SavedWorkspacesDialog(
    workspaces: List<SavedWorkspace>,
    maxWorkspaces: Int,
    defaultSaveName: String,
    onSaveWorkspace: (String) -> Unit,
    onLoadWorkspace: (SavedWorkspace) -> Unit,
    onDeleteWorkspace: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var saveName by remember(defaultSaveName) { mutableStateOf(defaultSaveName) }
    val tradingColors = LocalTradingColors.current

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Saved Workspaces", fontWeight = FontWeight.Bold)
                Text(
                    text = "${workspaces.size} / $maxWorkspaces saved in Room",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = saveName,
                        onValueChange = { saveName = it.take(36) },
                        label = { Text("Workspace Name") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("workspace_name_input")
                    )
                    Button(
                        onClick = {
                            if (saveName.isNotBlank()) {
                                onSaveWorkspace(saveName.trim())
                            }
                        },
                        enabled = saveName.isNotBlank() && workspaces.size < maxWorkspaces,
                        modifier = Modifier.testTag("workspace_save_button")
                    ) {
                        Text("Save")
                    }
                }

                HorizontalDivider()

                if (workspaces.isEmpty()) {
                    Text(
                        text = "No saved workspaces yet. Save your active watchlist, chart symbol, intervals, and layout above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(workspaces, key = { it.id }) { ws ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, tradingColors.border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("workspace_row_${ws.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = ws.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${ws.layoutMode.label} • ${ws.openChartSymbol} • ${ws.chartIntervalsCsv.ifBlank { "M5" }}",
                                            style = MonoPriceSmall,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        OutlinedButton(
                                            onClick = { onLoadWorkspace(ws) },
                                            modifier = Modifier.testTag("workspace_load_${ws.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Load workspace ${ws.name}",
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text("Load", style = MaterialTheme.typography.labelSmall)
                                        }
                                        IconButton(
                                            onClick = { onDeleteWorkspace(ws.id) },
                                            modifier = Modifier.testTag("workspace_delete_${ws.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Delete,
                                                contentDescription = "Delete workspace ${ws.name}",
                                                tint = tradingColors.bearish,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
