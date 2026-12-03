package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.workspace.ChartCellConfig
import com.example.domain.workspace.ChartLayoutMode
import com.example.domain.workspace.SavedWorkspace
import com.example.domain.workspace.WatchlistFlagColor
import com.example.domain.workspace.WatchlistItem
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Room entity representing a user watchlist (Phase 6.1, up to `WorkspaceLimits.MAX_WATCHLISTS_FREE`).
 */
@Entity(
    tableName = "watchlists",
    indices = [Index(value = ["sortOrder"])]
)
data class WatchlistEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sortOrder: Int,
    val isDefault: Boolean,
    val createdAtMillis: Long
)

/**
 * Room entity representing a symbol membership inside a [WatchlistEntity] (Phase 6.1, up to 250 symbols/list).
 */
@Entity(
    tableName = "watchlist_items",
    primaryKeys = ["watchlistId", "symbol"],
    foreignKeys = [
        ForeignKey(
            entity = WatchlistEntity::class,
            parentColumns = ["id"],
            childColumns = ["watchlistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["watchlistId", "position"])]
)
data class WatchlistItemEntity(
    val watchlistId: String,
    val symbol: String,
    val position: Int,
    val flagColor: String = WatchlistFlagColor.NONE.name,
    val addedAtMillis: Long
)

/**
 * Room entity persisting a full trading workspace snapshot (Phase 6.2, up to 30 saved workspaces).
 *
 * Workspace snapshots are stored strictly in Room — never in SharedPreferences.
 */
@Entity(
    tableName = "workspaces",
    indices = [Index(value = ["updatedAtMillis"])]
)
data class WorkspaceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val activeWatchlistId: String,
    val openChartSymbol: String,
    val selectedIndicatorPresetId: String?,
    val chartIntervalsCsv: String,
    val layoutMode: String,
    val chartCellsJson: String,
    val updatedAtMillis: Long
)

/** Query projection pairing a [WatchlistEntity] with its live symbol count. */
data class WatchlistWithCountTuple(
    val id: String,
    val name: String,
    val sortOrder: Int,
    val isDefault: Boolean,
    val createdAtMillis: Long,
    val symbolCount: Int
)

private val workspaceJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

fun WatchlistItemEntity.toDomain(): WatchlistItem = WatchlistItem(
    watchlistId = watchlistId,
    symbol = symbol,
    position = position,
    flagColor = WatchlistFlagColor.fromNameOrNone(flagColor),
    addedAtMillis = addedAtMillis
)

fun WorkspaceEntity.toDomain(): SavedWorkspace {
    val cells = runCatching {
        workspaceJson.decodeFromString<List<ChartCellConfig>>(chartCellsJson)
    }.getOrDefault(emptyList())
    return SavedWorkspace(
        id = id,
        name = name,
        activeWatchlistId = activeWatchlistId,
        openChartSymbol = openChartSymbol,
        selectedIndicatorPresetId = selectedIndicatorPresetId,
        chartIntervalsCsv = chartIntervalsCsv,
        layoutMode = ChartLayoutMode.fromNameOrDefault(layoutMode),
        chartCells = cells,
        updatedAtMillis = updatedAtMillis
    )
}

fun SavedWorkspace.toEntity(): WorkspaceEntity = WorkspaceEntity(
    id = id,
    name = name,
    activeWatchlistId = activeWatchlistId,
    openChartSymbol = openChartSymbol,
    selectedIndicatorPresetId = selectedIndicatorPresetId,
    chartIntervalsCsv = chartIntervalsCsv,
    layoutMode = layoutMode.name,
    chartCellsJson = workspaceJson.encodeToString(chartCells),
    updatedAtMillis = updatedAtMillis
)
