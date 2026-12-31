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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Search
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
import com.example.domain.watchlist.WatchlistTransferFormat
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
    onImportWatchlist: () -> Unit = {},
    onExportWatchlist: (WatchlistTransferFormat) -> Unit = {},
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
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = null) },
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

                        HorizontalDivider()

                        DropdownMenuItem(
                            text = { Text("Import Symbols from File\u2026") },
                            leadingIcon = { Icon(Icons.Rounded.FileUpload, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onImportWatchlist()
                            },
                            modifier = Modifier.testTag("watchlist_import_button")
                        )
                        DropdownMenuItem(
                            // CSV is what every other charting platform reads, so it is named for
                            // the job rather than for the file extension.
                            text = { Text("Export as CSV (for other platforms)") },
                            leadingIcon = { Icon(Icons.Rounded.FileDownload, contentDescription = null) },
                            enabled = activeSymbolCount > 0,
                            onClick = {
                                menuExpanded = false
                                onExportWatchlist(WatchlistTransferFormat.CSV)
                            },
                            modifier = Modifier.testTag("watchlist_export_csv_button")
                        )
                        DropdownMenuItem(
                            text = { Text("Export as JSON (flags \u0026 order kept)") },
                            leadingIcon = { Icon(Icons.Rounded.FileDownload, contentDescription = null) },
                            enabled = activeSymbolCount > 0,
                            onClick = {
                                menuExpanded = false
                                onExportWatchlist(WatchlistTransferFormat.JSON)
                            },
                            modifier = Modifier.testTag("watchlist_export_json_button")
                        )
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
                            imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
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

private val DERIVATIVE_SUFFIX_REGEX =
    Regex("(\\d{2}[A-Z]{3}\\d*(CE|PE|FUT)|\\d{2}[A-Z]{3}\\d{2}\\d+(CE|PE))$")

internal fun isCashEquityStock(
    symbol: String,
    displayName: String,
    segment: com.example.domain.model.MarketSegment,
    type: com.example.domain.model.InstrumentType
): Boolean {
    if (segment != com.example.domain.model.MarketSegment.NSE &&
        segment != com.example.domain.model.MarketSegment.BSE
    ) return false
    if (type != com.example.domain.model.InstrumentType.STOCK) return false
    val bare = symbol.trim().uppercase(java.util.Locale.US)
        .removePrefix("NSE:")
        .removePrefix("BSE:")
    if (com.example.domain.orderflow.AmdFrvpDeltaEngine.isSpotIndexSymbol(bare, type)) return false
    if (DERIVATIVE_SUFFIX_REGEX.containsMatchIn(bare)) return false
    if (displayName.contains("Spot Index", ignoreCase = true)) return false
    if (displayName.endsWith(" Index", ignoreCase = true)) return false
    return true
}

internal fun isAllowedCustomCashEquityQuery(
    cleanQueryUpper: String,
    segment: com.example.domain.model.MarketSegment? = null
): Boolean {
    val bare = cleanQueryUpper.removePrefix("NSE:").removePrefix("BSE:")
    if (bare.length < 2) return false
    if (com.example.domain.orderflow.AmdFrvpDeltaEngine.isSpotIndexSymbol(
            bare,
            com.example.domain.model.InstrumentType.STOCK
        )
    ) return false
    if (DERIVATIVE_SUFFIX_REGEX.containsMatchIn(bare)) return false
    val inferred = com.example.ui.components.inferSegmentFromQuery(cleanQueryUpper)
    if (inferred != com.example.domain.model.MarketSegment.NSE &&
        inferred != com.example.domain.model.MarketSegment.BSE
    ) return false
    if (segment != null &&
        segment != com.example.domain.model.MarketSegment.NSE &&
        segment != com.example.domain.model.MarketSegment.BSE
    ) return false
    return true
}

/** Dialog letting the user search ALL local + live exchange instruments and toggle them into/out of the active watchlist. */
@Composable
fun AddSymbolsToWatchlistDialog(
    watchlistName: String,
    allInstruments: List<Instrument>,
    memberSymbols: Set<String>,
    maxSymbols: Int,
    onToggleSymbol: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
    liveSearchResults: List<com.example.data.feed.live.AngelScripSearchResult> = emptyList(),
    isLiveSearching: Boolean = false,
    addingToken: String? = null,
    onRemoteSearch: ((String, com.example.domain.model.MarketSegment?) -> Unit)? = null,
    onAddLiveSymbol: ((com.example.data.feed.live.AngelScripSearchResult) -> Unit)? = null,
    onAddCustomSymbol: ((String, com.example.domain.model.MarketSegment) -> Unit)? = null,
    stocksOnly: Boolean = false
) {
    val tradingColors = LocalTradingColors.current
    val availableSegments = remember(stocksOnly) {
        if (stocksOnly) {
            listOf(
                com.example.domain.model.MarketSegment.NSE,
                com.example.domain.model.MarketSegment.BSE
            )
        } else {
            com.example.domain.model.MarketSegment.entries
        }
    }
    var filter by remember { mutableStateOf("") }
    var selectedSegment by remember(stocksOnly) {
        mutableStateOf<com.example.domain.model.MarketSegment?>(null)
    }

    androidx.compose.runtime.LaunchedEffect(filter, selectedSegment, onRemoteSearch) {
        if (onRemoteSearch != null) {
            val trimmed = filter.trim()
            if (trimmed.length >= 2) {
                kotlinx.coroutines.delay(260L)
                onRemoteSearch(trimmed, selectedSegment)
            } else {
                onRemoteSearch("", selectedSegment)
            }
        }
    }

    val filtered = remember(allInstruments, filter, selectedSegment, stocksOnly) {
        val q = filter.trim()
        allInstruments.filter { inst ->
            val stockOk = !stocksOnly || isCashEquityStock(
                symbol = inst.symbol,
                displayName = inst.displayName,
                segment = inst.segment,
                type = inst.type
            )
            val segOk = selectedSegment == null || inst.segment == selectedSegment
            val textOk = q.isBlank() ||
                inst.symbol.contains(q, ignoreCase = true) ||
                inst.displayName.contains(q, ignoreCase = true) ||
                inst.segment.label.contains(q, ignoreCase = true)
            stockOk && segOk && textOk
        }
    }

    val localSet = remember(allInstruments) {
        allInstruments.map { it.symbol.uppercase(java.util.Locale.US) }.toHashSet()
    }
    val dedupedLive = remember(liveSearchResults, localSet, selectedSegment, stocksOnly) {
        liveSearchResults.filter { res ->
            val stockOk = !stocksOnly || isCashEquityStock(
                symbol = res.symbol,
                displayName = res.displayName,
                segment = res.segment,
                type = res.instrumentType
            )
            stockOk &&
                (selectedSegment == null || res.segment == selectedSegment) &&
                res.symbol.uppercase(java.util.Locale.US) !in localSet
        }
    }
    val cleanQueryUpper = remember(filter) {
        filter.trim().uppercase(java.util.Locale.US).replace(" ", "")
    }
    val hasExactLocal = remember(cleanQueryUpper, localSet) {
        cleanQueryUpper.isNotEmpty() && cleanQueryUpper in localSet
    }
    val inferredSeg = remember(cleanQueryUpper, selectedSegment) {
        selectedSegment ?: com.example.ui.components.inferSegmentFromQuery(cleanQueryUpper)
    }
    val allowCustomAdd = remember(cleanQueryUpper, inferredSeg, hasExactLocal, stocksOnly) {
        cleanQueryUpper.length >= 2 && !hasExactLocal &&
            (!stocksOnly || isAllowedCustomCashEquityQuery(cleanQueryUpper, inferredSeg))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Edit \"$watchlistName\"", fontWeight = FontWeight.Bold)
                Text(
                    text = if (stocksOnly) {
                        "${memberSymbols.size} / $maxSymbols stocks • NSE & BSE cash equities only"
                    } else {
                        "${memberSymbols.size} / $maxSymbols symbols • Search local & live exchanges"
                    },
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
                    placeholder = {
                        Text(
                            if (stocksOnly) "Search NSE/BSE stock (TCS, INFY, ITC...)"
                            else "Search any symbol (INFY, NVDA, SOLUSDT...)"
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = androidx.compose.material.icons.Icons.Rounded.Search,
                            contentDescription = if (stocksOnly) "Search stocks" else "Search symbols"
                        )
                    },
                    trailingIcon = {
                        if (filter.isNotEmpty()) {
                            IconButton(onClick = { filter = "" }) {
                                Icon(
                                    imageVector = androidx.compose.material.icons.Icons.Rounded.Close,
                                    contentDescription = "Clear search"
                                )
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("watchlist_add_symbols_search_input")
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedSegment == null,
                        onClick = { selectedSegment = null },
                        label = {
                            Text(
                                if (stocksOnly) "All Stocks" else "All",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    )
                    availableSegments.forEach { seg ->
                        FilterChip(
                            selected = selectedSegment == seg,
                            onClick = { selectedSegment = if (selectedSegment == seg) null else seg },
                            label = { Text(seg.label, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filtered, key = { "wl_local_${it.symbol}" }) { inst ->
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

                    if (filter.trim().length >= 2 && (isLiveSearching || dedupedLive.isNotEmpty())) {
                        item(key = "wl_live_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = when {
                                        isLiveSearching && stocksOnly -> "SEARCHING NSE/BSE STOCKS..."
                                        isLiveSearching -> "SEARCHING EXCHANGES..."
                                        stocksOnly -> "LIVE NSE/BSE STOCK MATCHES"
                                        else -> "LIVE EXCHANGE MATCHES"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isLiveSearching) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp
                                    )
                                }
                            }
                        }

                        if (onAddLiveSymbol != null) {
                            items(dedupedLive, key = { "wl_live_${it.exchange}_${it.symbolToken}" }) { res ->
                                val isAdding = addingToken == res.symbolToken
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(1.dp, tradingColors.border),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = res.symbol,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${res.segment.label} • ${res.displayName}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { onAddLiveSymbol(res) },
                                            enabled = addingToken == null,
                                            modifier = Modifier.testTag("wl_add_live_${res.symbol}")
                                        ) {
                                            if (isAdding) {
                                                androidx.compose.material3.CircularProgressIndicator(
                                                    modifier = Modifier.size(14.dp),
                                                    strokeWidth = 2.dp
                                                )
                                            } else {
                                                Text("+ Add", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (onAddCustomSymbol != null && allowCustomAdd) {
                        item(key = "wl_custom_add") {
                            OutlinedButton(
                                onClick = { onAddCustomSymbol(cleanQueryUpper, inferredSeg) },
                                enabled = addingToken == null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp)
                                    .testTag("wl_add_custom_symbol_button")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Add \"$cleanQueryUpper\" (${inferredSeg.label})",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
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
 * Persists up to [maxWorkspaces] workspace snapshots (Free-tier parity: 30) strictly in Room,
 * and allows users to search and customize the exact instruments saved in any workspace slot.
 */
@Composable
fun SavedWorkspacesDialog(
    workspaces: List<SavedWorkspace>,
    maxWorkspaces: Int,
    defaultSaveName: String,
    onSaveWorkspace: (String) -> Unit,
    onLoadWorkspace: (SavedWorkspace) -> Unit,
    onDeleteWorkspace: (String) -> Unit,
    onDismiss: () -> Unit,
    allInstruments: List<Instrument> = emptyList(),
    initialWorkspaceSymbols: List<String> = emptyList(),
    liveSearchResults: List<com.example.data.feed.live.AngelScripSearchResult> = emptyList(),
    isLiveSearching: Boolean = false,
    addingToken: String? = null,
    onRemoteSearch: ((String, com.example.domain.model.MarketSegment?) -> Unit)? = null,
    onSelectLiveForWorkspace: ((com.example.data.feed.live.AngelScripSearchResult, (String) -> Unit) -> Unit)? = null,
    onAddCustomForWorkspace: ((String, com.example.domain.model.MarketSegment, (String) -> Unit) -> Unit)? = null,
    onSaveWorkspaceWithSymbols: ((String, List<String>) -> Unit)? = null
) {
    var saveName by remember(defaultSaveName) { mutableStateOf(defaultSaveName) }
    var workspaceSymbols by remember(initialWorkspaceSymbols) {
        mutableStateOf(
            initialWorkspaceSymbols
                .filter { it.isNotBlank() }
                .take(4)
                .ifEmpty { allInstruments.take(4).map { it.symbol } }
        )
    }
    // null = closed, >= 0 = replacing slot index, -1 = appending a new slot
    var editingSlotIndex by remember { mutableStateOf<Int?>(null) }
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
                                if (onSaveWorkspaceWithSymbols != null && workspaceSymbols.isNotEmpty()) {
                                    onSaveWorkspaceWithSymbols(saveName.trim(), workspaceSymbols)
                                } else {
                                    onSaveWorkspace(saveName.trim())
                                }
                            }
                        },
                        enabled = saveName.isNotBlank() && workspaces.size < maxWorkspaces,
                        modifier = Modifier.testTag("workspace_save_button")
                    ) {
                        Text("Save")
                    }
                }

                // Customizable Workspace Instruments selector (replaces fixed first-4 list)
                if (allInstruments.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "WORKSPACE INSTRUMENTS (${workspaceSymbols.size}/4) • Tap any chip to search",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            workspaceSymbols.forEachIndexed { idx, sym ->
                                AssistChip(
                                    onClick = { editingSlotIndex = idx },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = androidx.compose.material.icons.Icons.Rounded.Search,
                                            contentDescription = "Change workspace instrument ${idx + 1}",
                                            modifier = Modifier.size(14.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = "${idx + 1}: $sym",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    trailingIcon = if (workspaceSymbols.size > 1) {
                                        {
                                            IconButton(
                                                onClick = {
                                                    workspaceSymbols = workspaceSymbols.toMutableList().also { it.removeAt(idx) }
                                                },
                                                modifier = Modifier.size(18.dp)
                                            ) {
                                                Icon(
                                                    imageVector = androidx.compose.material.icons.Icons.Rounded.Close,
                                                    contentDescription = "Remove $sym from workspace",
                                                    modifier = Modifier.size(12.dp)
                                                )
                                            }
                                        }
                                    } else null,
                                    modifier = Modifier.testTag("workspace_slot_chip_$idx")
                                )
                            }
                            if (workspaceSymbols.size < 4) {
                                AssistChip(
                                    onClick = { editingSlotIndex = -1 },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Add,
                                            contentDescription = "Add instrument to workspace",
                                            modifier = Modifier.size(14.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = "Add Chart",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    },
                                    modifier = Modifier.testTag("workspace_add_slot_button")
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                if (workspaces.isEmpty()) {
                    Text(
                        text = "No saved workspaces yet. Pick any instruments above and save your custom workspace.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(workspaces, key = { it.id }) { ws ->
                            val wsSymbolsLabel = ws.chartCells
                                .map { it.symbol }
                                .filter { it.isNotBlank() }
                                .joinToString(", ")
                                .ifBlank { ws.openChartSymbol }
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
                                            text = "${ws.layoutMode.label} • $wsSymbolsLabel",
                                            style = MonoPriceSmall,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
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

    val slotIdx = editingSlotIndex
    if (slotIdx != null) {
        val applySymbol: (String) -> Unit = { chosen ->
            workspaceSymbols = if (slotIdx in workspaceSymbols.indices) {
                workspaceSymbols.toMutableList().also { it[slotIdx] = chosen }
            } else {
                (workspaceSymbols + chosen).take(4)
            }
            editingSlotIndex = null
        }
        com.example.ui.components.InstrumentSearchPickerDialog(
            title = if (slotIdx >= 0) "Workspace Chart ${slotIdx + 1}" else "Add Workspace Instrument",
            instruments = allInstruments,
            selectedSymbol = workspaceSymbols.getOrNull(slotIdx),
            liveSearchResults = liveSearchResults,
            isLiveSearching = isLiveSearching,
            addingToken = addingToken,
            onRemoteSearch = onRemoteSearch,
            onSelectInstrument = { inst -> applySymbol(inst.symbol) },
            onSelectLiveResult = onSelectLiveForWorkspace?.let { handler ->
                { result -> handler(result, applySymbol) }
            },
            onAddCustomSymbol = onAddCustomForWorkspace?.let { handler ->
                { sym, seg -> handler(sym, seg, applySymbol) }
            },
            onDismiss = { editingSlotIndex = null }
        )
    }
}
