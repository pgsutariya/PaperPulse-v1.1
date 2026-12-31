package com.example.data.workspace

import com.example.data.local.WatchlistDao
import com.example.data.local.WatchlistEntity
import com.example.data.local.WatchlistItemEntity
import com.example.data.local.WorkspaceDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.workspace.ChartCellConfig
import com.example.domain.workspace.ChartLayoutMode
import com.example.domain.workspace.SavedWorkspace
import com.example.domain.workspace.WatchlistFlagColor
import com.example.domain.workspace.WatchlistItem
import com.example.domain.workspace.WatchlistSummary
import com.example.domain.workspace.WorkspaceLimits
import com.example.domain.workspace.WorkspacePolicy
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room-backed repository managing Phase 6.1 Multiple Watchlists (up to [WorkspacePolicy.maxWatchlists]
 * lists × [WorkspacePolicy.maxSymbolsPerWatchlist] symbols) and Phase 6.2 Saved Workspaces
 * (up to [WorkspacePolicy.maxSavedWorkspaces] snapshots).
 *
 * Workspace snapshots are stored strictly in Room via [WorkspaceDao] — never SharedPreferences.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class WorkspaceRepository @Inject constructor(
    private val watchlistDao: WatchlistDao,
    private val workspaceDao: WorkspaceDao
) {
    /** Configurable tier limits policy (defaults to Free-tier parity). */
    val policy: WorkspacePolicy = WorkspacePolicy()

    private val _activeWatchlistId = MutableStateFlow(WorkspaceLimits.DEFAULT_WATCHLIST_ID)

    /** Currently selected watchlist ID across Watchlist and Workspace screens. */
    val activeWatchlistId: StateFlow<String> = _activeWatchlistId.asStateFlow()

    private val _activeWorkspace = MutableStateFlow<SavedWorkspace?>(null)

    /** Most recently loaded or saved workspace snapshot, if any. */
    val activeWorkspace: StateFlow<SavedWorkspace?> = _activeWorkspace.asStateFlow()

    /** Reactive stream of all persisted watchlists ordered by sort order with symbol counts. */
    val watchlists: Flow<List<WatchlistSummary>> = watchlistDao.observeWatchlistsWithCounts()
        .map { rows ->
            rows.map { r ->
                WatchlistSummary(
                    id = r.id,
                    name = r.name,
                    sortOrder = r.sortOrder,
                    symbolCount = r.symbolCount,
                    isDefault = r.isDefault,
                    createdAtMillis = r.createdAtMillis
                )
            }
        }

    /** Reactive stream of symbol memberships for whichever watchlist is currently active. */
    val activeWatchlistItems: Flow<List<WatchlistItem>> = _activeWatchlistId.flatMapLatest { id ->
        watchlistDao.observeItemsForWatchlist(id).map { entities ->
            entities.map { it.toDomain() }
        }
    }

    /** Reactive stream of all saved workspaces persisted in Room (newest first). */
    val savedWorkspaces: Flow<List<SavedWorkspace>> = workspaceDao.observeWorkspaces()
        .map { list -> list.map { it.toDomain() } }

    /**
     * Ensures at least the seeded default watchlist exists and contains [initialSymbols] on first launch.
     */
    suspend fun ensureDefaultWatchlistSeeded(initialSymbols: List<String>) {
        val existing = watchlistDao.getAllWatchlistsOnce()
        val now = System.currentTimeMillis()
        if (existing.isEmpty()) {
            watchlistDao.upsertWatchlist(
                WatchlistEntity(
                    id = WorkspaceLimits.DEFAULT_WATCHLIST_ID,
                    name = WorkspaceLimits.DEFAULT_WATCHLIST_NAME,
                    sortOrder = 0,
                    isDefault = true,
                    createdAtMillis = now
                )
            )
            val seededItems = initialSymbols
                .distinct()
                .take(policy.maxSymbolsPerWatchlist)
                .mapIndexed { idx, sym ->
                    WatchlistItemEntity(
                        watchlistId = WorkspaceLimits.DEFAULT_WATCHLIST_ID,
                        symbol = sym,
                        position = idx,
                        flagColor = WatchlistFlagColor.NONE.name,
                        addedAtMillis = now
                    )
                }
            if (seededItems.isNotEmpty()) {
                watchlistDao.insertItems(seededItems)
            }
            _activeWatchlistId.value = WorkspaceLimits.DEFAULT_WATCHLIST_ID
        } else if (existing.none { it.id == _activeWatchlistId.value }) {
            _activeWatchlistId.value = existing.first().id
        }
        // Always ensure the dedicated Lion Stocks watchlist exists (never overwrites user edits).
        val afterSeed = watchlistDao.getAllWatchlistsOnce()
        if (afterSeed.none { it.id == WorkspaceLimits.LION_STOCKS_WATCHLIST_ID }) {
            watchlistDao.upsertWatchlist(
                WatchlistEntity(
                    id = WorkspaceLimits.LION_STOCKS_WATCHLIST_ID,
                    name = WorkspaceLimits.LION_STOCKS_WATCHLIST_NAME,
                    sortOrder = afterSeed.size,
                    isDefault = false,
                    createdAtMillis = now
                )
            )
            val lionItems = WorkspaceLimits.DEFAULT_LION_STOCKS_SYMBOLS
                .distinct()
                .take(policy.maxSymbolsPerWatchlist)
                .mapIndexed { idx, sym ->
                    WatchlistItemEntity(
                        watchlistId = WorkspaceLimits.LION_STOCKS_WATCHLIST_ID,
                        symbol = sym,
                        position = idx,
                        flagColor = WatchlistFlagColor.NONE.name,
                        addedAtMillis = now
                    )
                }
            if (lionItems.isNotEmpty()) {
                watchlistDao.insertItems(lionItems)
            }
        }
    }

    /** Switches the active watchlist displayed on the Watchlist screen. */
    fun selectWatchlist(watchlistId: String) {
        if (watchlistId.isNotBlank()) {
            _activeWatchlistId.value = watchlistId
        }
    }

    /**
     * Creates a new watchlist if under [WorkspacePolicy.maxWatchlists] (Free-tier default: 20).
     */
    suspend fun createWatchlist(
        name: String,
        initialSymbols: List<String> = emptyList()
    ): Result<WatchlistSummary> {
        val cleanName = name.trim()
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("Watchlist name cannot be blank"))
        }
        val currentCount = watchlistDao.getWatchlistCount()
        if (!policy.canCreateWatchlist(currentCount)) {
            return Result.failure(
                IllegalStateException("Watchlist limit reached (${policy.maxWatchlists} watchlists max)")
            )
        }
        val now = System.currentTimeMillis()
        val id = "wl_${UUID.randomUUID().toString().take(8)}"
        val entity = WatchlistEntity(
            id = id,
            name = cleanName,
            sortOrder = currentCount,
            isDefault = false,
            createdAtMillis = now
        )
        watchlistDao.upsertWatchlist(entity)
        val trimmedSymbols = initialSymbols.distinct().take(policy.maxSymbolsPerWatchlist)
        if (trimmedSymbols.isNotEmpty()) {
            watchlistDao.insertItems(
                trimmedSymbols.mapIndexed { idx, sym ->
                    WatchlistItemEntity(
                        watchlistId = id,
                        symbol = sym,
                        position = idx,
                        flagColor = WatchlistFlagColor.NONE.name,
                        addedAtMillis = now
                    )
                }
            )
        }
        _activeWatchlistId.value = id
        return Result.success(
            WatchlistSummary(
                id = id,
                name = cleanName,
                sortOrder = currentCount,
                symbolCount = trimmedSymbols.size,
                isDefault = false,
                createdAtMillis = now
            )
        )
    }

    /** Renames an existing watchlist. */
    suspend fun renameWatchlist(watchlistId: String, newName: String): Result<Unit> {
        val clean = newName.trim()
        if (clean.isBlank()) {
            return Result.failure(IllegalArgumentException("Watchlist name cannot be blank"))
        }
        watchlistDao.renameWatchlist(watchlistId, clean)
        return Result.success(Unit)
    }

    /** Deletes a watchlist unless it is the last remaining watchlist. */
    suspend fun deleteWatchlist(watchlistId: String): Result<Unit> {
        val all = watchlistDao.getAllWatchlistsOnce()
        if (all.size <= 1) {
            return Result.failure(IllegalStateException("At least one watchlist must remain"))
        }
        watchlistDao.deleteWatchlistById(watchlistId)
        if (_activeWatchlistId.value == watchlistId) {
            val next = all.firstOrNull { it.id != watchlistId }
            if (next != null) {
                _activeWatchlistId.value = next.id
            }
        }
        return Result.success(Unit)
    }

    /**
     * Adds [symbol] to [watchlistId], enforcing [WorkspacePolicy.maxSymbolsPerWatchlist] (250).
     */
    suspend fun addSymbolToWatchlist(watchlistId: String, symbol: String): Result<Unit> {
        val clean = symbol.trim()
        if (clean.isBlank()) return Result.failure(IllegalArgumentException("Symbol cannot be blank"))
        if (watchlistDao.containsSymbol(watchlistId, clean)) {
            return Result.success(Unit)
        }
        val count = watchlistDao.getSymbolCount(watchlistId)
        if (!policy.canAddSymbol(count)) {
            return Result.failure(
                IllegalStateException("Watchlist symbol limit reached (${policy.maxSymbolsPerWatchlist} symbols max)")
            )
        }
        val nextPos = watchlistDao.getMaxItemPosition(watchlistId) + 1
        watchlistDao.upsertItem(
            WatchlistItemEntity(
                watchlistId = watchlistId,
                symbol = clean,
                position = nextPos,
                flagColor = WatchlistFlagColor.NONE.name,
                addedAtMillis = System.currentTimeMillis()
            )
        )
        return Result.success(Unit)
    }

    /** Reads one watchlist's symbols once, in list order, for export. */
    suspend fun getWatchlistItemsOnce(watchlistId: String): List<WatchlistItem> =
        watchlistDao.getItemsForWatchlistOnce(watchlistId).map { it.toDomain() }

    /** Reads one watchlist's row once, for naming an export file. */
    suspend fun getWatchlistOnce(watchlistId: String): WatchlistSummary? {
        val entity = watchlistDao.getWatchlistById(watchlistId) ?: return null
        return WatchlistSummary(
            id = entity.id,
            name = entity.name,
            sortOrder = entity.sortOrder,
            symbolCount = watchlistDao.getSymbolCount(entity.id),
            isDefault = entity.isDefault,
            createdAtMillis = entity.createdAtMillis
        )
    }

    /** How many more symbols [watchlistId] can hold before hitting the per-list cap. */
    suspend fun remainingCapacity(watchlistId: String): Int =
        (policy.maxSymbolsPerWatchlist - watchlistDao.getSymbolCount(watchlistId)).coerceAtLeast(0)

    /**
     * Appends already-resolved symbols to the end of [watchlistId] in the order given.
     *
     * Bulk-appends rather than looping [addSymbolToWatchlist] so that an import keeps the order of
     * the file it came from: per-symbol adds each re-read the max position, and a caller that
     * interleaved them would get an order that depends on timing. Capacity is enforced by the
     * caller (watchlist import plans it per row so each over-cap row can be reported), and anything
     * past the cap is dropped here as a backstop.
     */
    suspend fun appendSymbolsToWatchlist(
        watchlistId: String,
        entries: List<Pair<String, WatchlistFlagColor>>
    ): Result<Int> {
        if (entries.isEmpty()) return Result.success(0)
        val room = remainingCapacity(watchlistId)
        if (room <= 0) {
            return Result.failure(
                IllegalStateException("Watchlist symbol limit reached (${policy.maxSymbolsPerWatchlist} symbols max)")
            )
        }
        val now = System.currentTimeMillis()
        val startPosition = watchlistDao.getMaxItemPosition(watchlistId) + 1
        val rows = entries.take(room).mapIndexed { idx, (symbol, flag) ->
            WatchlistItemEntity(
                watchlistId = watchlistId,
                symbol = symbol,
                position = startPosition + idx,
                flagColor = flag.name,
                addedAtMillis = now
            )
        }
        // IGNORE on conflict: a symbol already in the list keeps its existing position and flag
        // rather than being shuffled to the end by a re-import of the same file.
        watchlistDao.insertItems(rows)
        return Result.success(rows.size)
    }

    /** Removes [symbol] from [watchlistId]. */
    suspend fun removeSymbolFromWatchlist(watchlistId: String, symbol: String): Result<Unit> {
        watchlistDao.deleteItem(watchlistId, symbol)
        return Result.success(Unit)
    }

    /** Updates the visual flag color for [symbol] inside [watchlistId]. */
    suspend fun setSymbolFlag(watchlistId: String, symbol: String, color: WatchlistFlagColor): Result<Unit> {
        watchlistDao.updateItemFlag(watchlistId, symbol, color.name)
        return Result.success(Unit)
    }

    /**
     * Persists a workspace snapshot in Room, enforcing [WorkspacePolicy.maxSavedWorkspaces] (30)
     * when creating a new workspace. Updating an existing [existingId] overwrites in place.
     */
    suspend fun saveWorkspace(
        name: String,
        activeWatchlistId: String,
        openChartSymbol: String,
        selectedIndicatorPresetId: String?,
        chartIntervals: List<String>,
        layoutMode: ChartLayoutMode,
        chartCells: List<ChartCellConfig>,
        existingId: String? = null
    ): Result<SavedWorkspace> {
        val cleanName = name.trim()
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("Workspace name cannot be blank"))
        }
        val isUpdatingExisting = existingId != null && workspaceDao.getWorkspaceById(existingId) != null
        if (!isUpdatingExisting) {
            val count = workspaceDao.getWorkspaceCount()
            if (!policy.canSaveWorkspace(count)) {
                return Result.failure(
                    IllegalStateException("Saved workspace limit reached (${policy.maxSavedWorkspaces} workspaces max)")
                )
            }
        }
        val normalizedCells = policy.normalizeChartCells(chartCells)
        val intervalsCsv = chartIntervals
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { normalizedCells.map { it.timeframeName } }
            .joinToString(",")
        val snapshot = SavedWorkspace(
            id = existingId ?: "ws_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            activeWatchlistId = activeWatchlistId.ifBlank { WorkspaceLimits.DEFAULT_WATCHLIST_ID },
            openChartSymbol = openChartSymbol.ifBlank { normalizedCells.firstOrNull()?.symbol ?: "RELIANCE" },
            selectedIndicatorPresetId = selectedIndicatorPresetId,
            chartIntervalsCsv = intervalsCsv,
            layoutMode = layoutMode,
            chartCells = normalizedCells,
            updatedAtMillis = System.currentTimeMillis()
        )
        workspaceDao.upsertWorkspace(snapshot.toEntity())
        _activeWorkspace.value = snapshot
        return Result.success(snapshot)
    }

    /** Loads a saved workspace from Room and activates its watchlist. */
    suspend fun loadWorkspace(workspaceId: String): Result<SavedWorkspace> {
        val entity = workspaceDao.getWorkspaceById(workspaceId)
            ?: return Result.failure(NoSuchElementException("Workspace not found"))
        val loaded = entity.toDomain()
        val watchlistExists = watchlistDao.getWatchlistById(loaded.activeWatchlistId) != null
        if (watchlistExists) {
            _activeWatchlistId.value = loaded.activeWatchlistId
        }
        _activeWorkspace.value = loaded
        return Result.success(loaded)
    }

    /** Deletes a saved workspace from Room. */
    suspend fun deleteWorkspace(workspaceId: String): Result<Unit> {
        workspaceDao.deleteWorkspaceById(workspaceId)
        if (_activeWorkspace.value?.id == workspaceId) {
            _activeWorkspace.value = null
        }
        return Result.success(Unit)
    }
}
