package com.example.ui.screens.watchlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.workspace.WatchlistImportResult
import com.example.domain.watchlist.WatchlistImportMode
import com.example.domain.watchlist.WatchlistImportRow
import com.example.ui.theme.LocalTradingColors

/**
 * Asks where an import should land before the file picker opens.
 *
 * Deliberately a question rather than a default. Merging a 60-name file into a curated watchlist
 * and creating a new list are both reasonable things to want, and the merge is the one that cannot
 * be undone by hand in any reasonable time — so the app does not pick for the user.
 */
@Composable
fun ImportWatchlistModeDialog(
    activeWatchlistName: String,
    activeSymbolCount: Int,
    maxSymbolsPerWatchlist: Int,
    canCreateNewList: Boolean,
    onPickMode: (WatchlistImportMode) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("watchlist_import_mode_dialog"),
        title = { Text("Import Symbols") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Pick a CSV or JSON file. CSV from another platform works too " +
                        "(\"NSE:RELIANCE\" or \"RELIANCE.NS\", one per line).",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "Symbols that cannot be matched to an instrument are listed afterwards, " +
                        "not silently skipped.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { onPickMode(WatchlistImportMode.MERGE_INTO_ACTIVE) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("watchlist_import_merge_button")
                ) {
                    Text(
                        text = "Add to \"$activeWatchlistName\" ($activeSymbolCount/$maxSymbolsPerWatchlist)",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                OutlinedButton(
                    onClick = { onPickMode(WatchlistImportMode.CREATE_NEW_LIST) },
                    enabled = canCreateNewList,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("watchlist_import_new_list_button")
                ) {
                    Text(
                        text = if (canCreateNewList) {
                            "Create a new watchlist"
                        } else {
                            "Create a new watchlist (limit reached)"
                        },
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/**
 * Reports what an import did, line by line.
 *
 * Shown on every import, including a clean one. A 60-name file that lands 41 names looks exactly
 * like one that landed all 60 unless the app says otherwise, so the counts and every failed line
 * are always on screen.
 */
@Composable
fun WatchlistImportReportDialog(
    result: WatchlistImportResult,
    onDismiss: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val plan = result.plan
    val problems = plan.rows.filter { it !is WatchlistImportRow.Resolved }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("watchlist_import_report_dialog"),
        title = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (problems.isEmpty()) Icons.AutoMirrored.Rounded.PlaylistAdd else Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = if (problems.isEmpty()) tradingColors.bullish else tradingColors.bearish,
                    modifier = Modifier.size(20.dp)
                )
                Text("Import Report")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${result.insertedCount} symbols added to \"${result.targetWatchlistName}\"",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${plan.format.label} • ${plan.summaryLine()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (problems.isEmpty()) {
                    Text(
                        text = "Every line in the file was matched to an instrument.",
                        style = MaterialTheme.typography.bodySmall,
                        color = tradingColors.bullish
                    )
                } else {
                    Text(
                        text = "Lines that did not land:",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .testTag("watchlist_import_problem_list"),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(problems) { row ->
                            ImportProblemRow(row)
                        }
                    }
                    if (plan.rejected.isNotEmpty()) {
                        Text(
                            text = "Unmatched symbols were not added. Add them by hand from " +
                                "\"+ Symbols\", which can search the broker's full instrument list.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("watchlist_import_report_dismiss")
            ) { Text("Done") }
        }
    )
}

@Composable
private fun ImportProblemRow(row: WatchlistImportRow) {
    val tradingColors = LocalTradingColors.current
    val (explanation, tint) = when (row) {
        is WatchlistImportRow.Rejected -> {
            val detail = if (row.detail.isBlank()) "" else " — ${row.detail}"
            "${row.reason.label}$detail" to tradingColors.bearish
        }
        is WatchlistImportRow.DuplicateInFile ->
            "already listed earlier in this file" to MaterialTheme.colorScheme.onSurfaceVariant
        is WatchlistImportRow.AlreadyInList ->
            "already in this watchlist" to MaterialTheme.colorScheme.onSurfaceVariant
        is WatchlistImportRow.Resolved ->
            "added" to tradingColors.bullish
    }

    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)) {
            Text(
                text = "Line ${row.lineNumber}: ${row.rawText}",
                style = MaterialTheme.typography.labelMedium,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = explanation,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 10.sp,
                color = tint
            )
        }
    }
}
