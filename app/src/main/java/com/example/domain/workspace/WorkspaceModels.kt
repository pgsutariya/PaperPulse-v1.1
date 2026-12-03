package com.example.domain.workspace

import kotlinx.serialization.Serializable

/**
 * Optional color flag assignable to symbols inside a watchlist (GoCharting flagged-symbol parity).
 */
enum class WatchlistFlagColor(val hex: String, val label: String) {
    NONE("", "No Flag"),
    RED("#EF5350", "Red"),
    GREEN("#26A69A", "Green"),
    BLUE("#42A5F5", "Blue"),
    AMBER("#FFA726", "Amber"),
    VIOLET("#AB47BC", "Violet");

    companion object {
        fun fromNameOrNone(raw: String?): WatchlistFlagColor =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: NONE
    }
}

/**
 * Multi-chart grid layouts supported by the Phase 6.3 Multi-Chart screen and stored inside workspaces.
 */
enum class ChartLayoutMode(val label: String, val defaultCellCount: Int) {
    SINGLE("1 Chart", 1),
    SPLIT_2("2 Charts", 2),
    GRID_2X2("2×2 Grid", 4);

    companion object {
        fun fromNameOrDefault(raw: String?): ChartLayoutMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: GRID_2X2
    }
}

/**
 * Independent configuration for a single chart cell inside a multi-chart layout.
 *
 * Each cell carries a unique [cellId] so the UI attaches an isolated `PaperPulseBridgeImpl`
 * instance per WebView cell.
 */
@Serializable
data class ChartCellConfig(
    val cellId: String,
    val symbol: String,
    val timeframeName: String = "M5"
)

/**
 * Pure-Kotlin summary model for a persisted user watchlist.
 */
data class WatchlistSummary(
    val id: String,
    val name: String,
    val sortOrder: Int,
    val symbolCount: Int,
    val isDefault: Boolean,
    val createdAtMillis: Long
)

/**
 * Pure-Kotlin membership entry linking a symbol to a watchlist with ordering and optional flag color.
 */
data class WatchlistItem(
    val watchlistId: String,
    val symbol: String,
    val position: Int,
    val flagColor: WatchlistFlagColor = WatchlistFlagColor.NONE,
    val addedAtMillis: Long
)

/**
 * Pure-Kotlin snapshot of a saved trading workspace persisted in Room.
 */
data class SavedWorkspace(
    val id: String,
    val name: String,
    val activeWatchlistId: String,
    val openChartSymbol: String,
    val selectedIndicatorPresetId: String?,
    val chartIntervalsCsv: String,
    val layoutMode: ChartLayoutMode,
    val chartCells: List<ChartCellConfig>,
    val updatedAtMillis: Long
) {
    /** Parses [chartIntervalsCsv] into an ordered list of timeframe names (e.g. `["M5", "M15", "H1", "D1"]`). */
    val chartIntervals: List<String>
        get() = chartIntervalsCsv
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}
