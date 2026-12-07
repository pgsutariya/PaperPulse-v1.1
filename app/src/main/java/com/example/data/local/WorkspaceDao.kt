package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO for Phase 6.1 multiple watchlists and per-watchlist symbol memberships.
 */
@Dao
interface WatchlistDao {

    @Query(
        """
        SELECT w.id, w.name, w.sortOrder, w.isDefault, w.createdAtMillis,
               COUNT(i.symbol) AS symbolCount
        FROM watchlists w
        LEFT JOIN watchlist_items i ON w.id = i.watchlistId
        GROUP BY w.id
        ORDER BY w.sortOrder ASC, w.createdAtMillis ASC
        """
    )
    fun observeWatchlistsWithCounts(): Flow<List<WatchlistWithCountTuple>>

    @Query("SELECT * FROM watchlist_items WHERE watchlistId = :watchlistId ORDER BY position ASC, addedAtMillis ASC")
    fun observeItemsForWatchlist(watchlistId: String): Flow<List<WatchlistItemEntity>>

    @Query("SELECT COUNT(*) FROM watchlists")
    suspend fun getWatchlistCount(): Int

    @Query("SELECT * FROM watchlists ORDER BY sortOrder ASC, createdAtMillis ASC")
    suspend fun getAllWatchlistsOnce(): List<WatchlistEntity>

    @Query("SELECT * FROM watchlists WHERE id = :id LIMIT 1")
    suspend fun getWatchlistById(id: String): WatchlistEntity?

    @Query("SELECT * FROM watchlist_items WHERE watchlistId = :watchlistId ORDER BY position ASC, addedAtMillis ASC")
    suspend fun getItemsForWatchlistOnce(watchlistId: String): List<WatchlistItemEntity>

    @Query("SELECT COUNT(*) FROM watchlist_items WHERE watchlistId = :watchlistId")
    suspend fun getSymbolCount(watchlistId: String): Int

    @Query("SELECT COALESCE(MAX(position), -1) FROM watchlist_items WHERE watchlistId = :watchlistId")
    suspend fun getMaxItemPosition(watchlistId: String): Int

    @Query("SELECT EXISTS(SELECT 1 FROM watchlist_items WHERE watchlistId = :watchlistId AND symbol = :symbol)")
    suspend fun containsSymbol(watchlistId: String, symbol: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWatchlist(entity: WatchlistEntity)

    @Query("UPDATE watchlists SET name = :newName WHERE id = :id")
    suspend fun renameWatchlist(id: String, newName: String)

    @Query("DELETE FROM watchlists WHERE id = :id")
    suspend fun deleteWatchlistById(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertItems(items: List<WatchlistItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertItem(item: WatchlistItemEntity)

    @Query("DELETE FROM watchlist_items WHERE watchlistId = :watchlistId AND symbol = :symbol")
    suspend fun deleteItem(watchlistId: String, symbol: String)

    @Query("UPDATE watchlist_items SET flagColor = :flagColor WHERE watchlistId = :watchlistId AND symbol = :symbol")
    suspend fun updateItemFlag(watchlistId: String, symbol: String, flagColor: String)
}

/**
 * Room DAO for Phase 6.2 saved trading workspace snapshots.
 */
@Dao
interface WorkspaceDao {

    @Query("SELECT * FROM workspaces ORDER BY updatedAtMillis DESC")
    fun observeWorkspaces(): Flow<List<WorkspaceEntity>>

    @Query("SELECT * FROM workspaces WHERE id = :id LIMIT 1")
    suspend fun getWorkspaceById(id: String): WorkspaceEntity?

    @Query("SELECT COUNT(*) FROM workspaces")
    suspend fun getWorkspaceCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkspace(entity: WorkspaceEntity)

    @Query("DELETE FROM workspaces WHERE id = :id")
    suspend fun deleteWorkspaceById(id: String)
}
