package com.example.domain.workspace

/**
 * Configurable tier limits for Phase 6 Workspaces, Watchlists, and Multi-Chart layouts.
 *
 * All UI and repository checks MUST consult [WorkspacePolicy] / [WorkspaceLimits] constants
 * rather than hard-coding numeric caps inside composables.
 */
object WorkspaceLimits {
    /** Free-tier GoCharting parity: up to 20 user watchlists. */
    const val MAX_WATCHLISTS_FREE: Int = 20

    /** Free-tier GoCharting parity: up to 250 symbols per watchlist. */
    const val MAX_SYMBOLS_PER_WATCHLIST: Int = 250

    /** Free-tier GoCharting parity: up to 30 saved workspace snapshots in Room. */
    const val MAX_SAVED_WORKSPACES_FREE: Int = 30

    /** Free-tier GoCharting parity: up to 4 concurrent charts per tab (2×2 grid). */
    const val MAX_CONCURRENT_CHARTS_FREE: Int = 4

    /** Premium-tier GoCharting parity: up to 8 concurrent charts per tab. */
    const val MAX_CONCURRENT_CHARTS_PREMIUM: Int = 8

    /** Default identifier for the seeded primary watchlist. */
    const val DEFAULT_WATCHLIST_ID: String = "default_watchlist"

    /** Default display name for the seeded primary watchlist. */
    const val DEFAULT_WATCHLIST_NAME: String = "Main Watchlist"

    /** Dedicated read-only research watchlist for Lion Stocks candidates. */
    const val LION_STOCKS_WATCHLIST_ID: String = "lion_stocks_watchlist"

    /** Display name for the Lion Stocks watchlist. */
    const val LION_STOCKS_WATCHLIST_NAME: String = "Lion Stocks"

    /** Seeded NSE symbols shown in the Lion Stocks watchlist until replaced by Screener PASS results. */
    val DEFAULT_LION_STOCKS_SYMBOLS: List<String> = listOf(
        "TCS", "SHILCTECH", "INFY", "ITC", "COALINDIA", "POWERGRID", "CASTROLIND", "GPPL"
    )
}

/**
 * Runtime-configurable workspace limits policy (defaults to Free-tier parity;
 * can be raised cleanly to Premium limits without modifying UI logic).
 */
data class WorkspacePolicy(
    val maxWatchlists: Int = WorkspaceLimits.MAX_WATCHLISTS_FREE,
    val maxSymbolsPerWatchlist: Int = WorkspaceLimits.MAX_SYMBOLS_PER_WATCHLIST,
    val maxSavedWorkspaces: Int = WorkspaceLimits.MAX_SAVED_WORKSPACES_FREE,
    val maxConcurrentCharts: Int = WorkspaceLimits.MAX_CONCURRENT_CHARTS_FREE
) {
    /** Returns `true` if another watchlist can be created given [currentCount]. */
    fun canCreateWatchlist(currentCount: Int): Boolean = currentCount < maxWatchlists

    /** Returns `true` if another symbol can be added to a watchlist with [currentSymbolCount] items. */
    fun canAddSymbol(currentSymbolCount: Int): Boolean = currentSymbolCount < maxSymbolsPerWatchlist

    /** Returns `true` if another workspace snapshot can be saved given [currentWorkspaceCount]. */
    fun canSaveWorkspace(currentWorkspaceCount: Int): Boolean = currentWorkspaceCount < maxSavedWorkspaces

    /** Clamps a requested concurrent chart count to `[1, maxConcurrentCharts]`. */
    fun clampConcurrentCharts(requested: Int): Int = requested.coerceIn(1, maxConcurrentCharts.coerceAtLeast(1))

    /**
     * Normalizes a list of [ChartCellConfig] cells so that:
     * - Every cell has a strictly unique non-blank `cellId` (for independent JS bridge instances).
     * - Total cell count never exceeds [maxConcurrentCharts].
     */
    fun normalizeChartCells(cells: List<ChartCellConfig>): List<ChartCellConfig> {
        val cap = maxConcurrentCharts.coerceAtLeast(1)
        val seenIds = LinkedHashSet<String>()
        return cells.take(cap).mapIndexed { index, cell ->
            var candidateId = cell.cellId.trim().ifBlank { "cell_${index + 1}" }
            if (!seenIds.add(candidateId)) {
                var suffix = index + 1
                while (!seenIds.add("${candidateId}_$suffix")) {
                    suffix++
                }
                candidateId = "${candidateId}_$suffix"
            }
            cell.copy(
                cellId = candidateId,
                symbol = cell.symbol.trim().ifBlank { "RELIANCE" },
                timeframeName = cell.timeframeName.trim().ifBlank { "M5" }
            )
        }
    }
}
