package com.example.domain.workspace

import com.example.data.local.WatchlistDao
import com.example.data.local.WatchlistEntity
import com.example.data.local.WatchlistItemEntity
import com.example.data.local.WatchlistWithCountTuple
import com.example.data.local.WorkspaceDao
import com.example.data.local.WorkspaceEntity
import com.example.data.workspace.WorkspaceRepository
import com.example.ui.screens.chart.PaperPulseBridgeImpl
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests for Phase 6 Workspaces, Multiple Watchlists, and Multi-Chart Bridge Isolation:
 * - [WorkspaceLimits] & [WorkspacePolicy] configurable caps (20 lists, 250 symbols, 30 workspaces, 4/8 charts)
 * - [WorkspaceRepository] CRUD, limit enforcement, and workspace save/load round-trips
 * - [PaperPulseBridgeImpl] independent per-cell JS bridge isolation
 */
class WorkspaceAndWatchlistsUnitTest {

    @Test
    fun `policy enforces GoCharting Free-tier defaults and supports configurable Premium chart cap`() {
        val free = WorkspacePolicy()
        assertEquals(20, free.maxWatchlists)
        assertEquals(250, free.maxSymbolsPerWatchlist)
        assertEquals(30, free.maxSavedWorkspaces)
        assertEquals(4, free.maxConcurrentCharts)
        assertEquals(4, free.clampConcurrentCharts(8))

        val premium = WorkspacePolicy(maxConcurrentCharts = WorkspaceLimits.MAX_CONCURRENT_CHARTS_PREMIUM)
        assertEquals(8, premium.clampConcurrentCharts(8))
        assertEquals(8, premium.clampConcurrentCharts(12))

        val rawCells = listOf(
            ChartCellConfig("dup", "RELIANCE", "M5"),
            ChartCellConfig("dup", "TCS", "M15"),
            ChartCellConfig("", "INFY", "H1"),
            ChartCellConfig("cell_4", "BTCUSDT", "S5"),
            ChartCellConfig("cell_5", "ETHUSDT", "S5")
        )
        val normalized = free.normalizeChartCells(rawCells)
        assertEquals(4, normalized.size)
        assertEquals(4, normalized.map { it.cellId }.distinct().size)
    }

    @Test
    fun `repository enforces 20 watchlist limit and protects deleting the last remaining watchlist`() = runBlocking {
        val repo = WorkspaceRepository(FakeWatchlistDao(), FakeWorkspaceDao())
        repo.ensureDefaultWatchlistSeeded(listOf("RELIANCE", "TCS"))

        // Cannot delete last remaining watchlist
        assertTrue(repo.deleteWatchlist(WorkspaceLimits.DEFAULT_WATCHLIST_ID).isFailure)

        // Create 19 more -> total 20 (MAX_WATCHLISTS_FREE)
        for (i in 2..WorkspaceLimits.MAX_WATCHLISTS_FREE) {
            val res = repo.createWatchlist("List $i")
            assertTrue("Expected watchlist #$i to succeed", res.isSuccess)
        }
        assertEquals(WorkspaceLimits.MAX_WATCHLISTS_FREE, repo.watchlists.first().size)

        // 21st must fail cleanly
        val overflow = repo.createWatchlist("Overflow List")
        assertTrue(overflow.isFailure)
        assertTrue(overflow.exceptionOrNull()?.message?.contains("20") == true)
    }

    @Test
    fun `repository enforces 250 symbols per watchlist limit`() = runBlocking {
        val repo = WorkspaceRepository(FakeWatchlistDao(), FakeWorkspaceDao())
        repo.ensureDefaultWatchlistSeeded(emptyList())

        val wlId = WorkspaceLimits.DEFAULT_WATCHLIST_ID
        for (i in 1..WorkspaceLimits.MAX_SYMBOLS_PER_WATCHLIST) {
            val res = repo.addSymbolToWatchlist(wlId, "SYM_$i")
            assertTrue("Expected symbol #$i to succeed", res.isSuccess)
        }
        assertEquals(WorkspaceLimits.MAX_SYMBOLS_PER_WATCHLIST, repo.activeWatchlistItems.first().size)

        // Adding a duplicate already in the list is idempotent
        assertTrue(repo.addSymbolToWatchlist(wlId, "SYM_1").isSuccess)

        // 251st distinct symbol must fail
        val overflow = repo.addSymbolToWatchlist(wlId, "SYM_251")
        assertTrue(overflow.isFailure)
        assertTrue(overflow.exceptionOrNull()?.message?.contains("250") == true)
    }

    @Test
    fun `repository persists up to 30 workspaces in Room and restores active watchlist and chart cells`() = runBlocking {
        val repo = WorkspaceRepository(FakeWatchlistDao(), FakeWorkspaceDao())
        repo.ensureDefaultWatchlistSeeded(listOf("RELIANCE", "TCS"))
        val swingWl = repo.createWatchlist("Swing Desk", listOf("INFY", "HDFCBANK")).getOrThrow()

        // Switch back to default watchlist
        repo.selectWatchlist(WorkspaceLimits.DEFAULT_WATCHLIST_ID)
        assertEquals(WorkspaceLimits.DEFAULT_WATCHLIST_ID, repo.activeWatchlistId.value)

        val cells = listOf(
            ChartCellConfig("cell_1", "RELIANCE", "M5"),
            ChartCellConfig("cell_2", "TCS", "M15"),
            ChartCellConfig("cell_3", "INFY", "H1"),
            ChartCellConfig("cell_4", "BTCUSDT", "S15")
        )
        val saved = repo.saveWorkspace(
            name = "Morning 2x2",
            activeWatchlistId = swingWl.id,
            openChartSymbol = "RELIANCE",
            selectedIndicatorPresetId = "preset_smc",
            chartIntervals = listOf("M5", "M15", "H1", "S15"),
            layoutMode = ChartLayoutMode.GRID_2X2,
            chartCells = cells
        ).getOrThrow()

        // Fill remaining 29 slots up to 30
        for (i in 2..WorkspaceLimits.MAX_SAVED_WORKSPACES_FREE) {
            assertTrue(
                repo.saveWorkspace(
                    name = "Workspace $i",
                    activeWatchlistId = WorkspaceLimits.DEFAULT_WATCHLIST_ID,
                    openChartSymbol = "RELIANCE",
                    selectedIndicatorPresetId = null,
                    chartIntervals = listOf("M5"),
                    layoutMode = ChartLayoutMode.SINGLE,
                    chartCells = listOf(ChartCellConfig("cell_1", "RELIANCE", "M5"))
                ).isSuccess
            )
        }
        assertEquals(WorkspaceLimits.MAX_SAVED_WORKSPACES_FREE, repo.savedWorkspaces.first().size)

        // 31st new workspace must fail
        val overflow = repo.saveWorkspace(
            name = "Workspace 31",
            activeWatchlistId = WorkspaceLimits.DEFAULT_WATCHLIST_ID,
            openChartSymbol = "TCS",
            selectedIndicatorPresetId = null,
            chartIntervals = listOf("M5"),
            layoutMode = ChartLayoutMode.SINGLE,
            chartCells = listOf(ChartCellConfig("cell_1", "TCS", "M5"))
        )
        assertTrue(overflow.isFailure)

        // Loading saved workspace restores activeWatchlistId and all 4 chart cells
        val loaded = repo.loadWorkspace(saved.id).getOrThrow()
        assertEquals(swingWl.id, repo.activeWatchlistId.value)
        assertEquals(ChartLayoutMode.GRID_2X2, loaded.layoutMode)
        assertEquals(4, loaded.chartCells.size)
        assertEquals("preset_smc", loaded.selectedIndicatorPresetId)
        assertEquals(listOf("M5", "M15", "H1", "S15"), loaded.chartIntervals)
    }

    @Test
    fun `independent PaperPulseBridgeImpl instances per cell isolate crosshair state without cross-talk`() {
        val bridges = (1..4).map { idx ->
            PaperPulseBridgeImpl(bridgeId = "multichart_bridge_cell_$idx")
        }
        assertEquals(4, bridges.map { it.bridgeId }.distinct().size)

        bridges[0].onCrosshairMove(1_700_000_000.0, 100.0, 105.0, 99.0, 104.0, 5000.0, true)
        bridges[1].onCrosshairMove(1_700_000_060.0, 3500.0, 3520.0, 3490.0, 3510.0, 1200.0, true)

        assertEquals(104.0, bridges[0].crosshairState.value.close, 1e-6)
        assertEquals(3510.0, bridges[1].crosshairState.value.close, 1e-6)
        assertFalse(bridges[2].crosshairState.value.hasData)
        assertFalse(bridges[3].crosshairState.value.hasData)
        assertNotEquals(bridges[0].bridgeId, bridges[1].bridgeId)
    }

    private class FakeWatchlistDao : WatchlistDao {
        private val lists = MutableStateFlow<List<WatchlistEntity>>(emptyList())
        private val items = MutableStateFlow<List<WatchlistItemEntity>>(emptyList())

        override fun observeWatchlistsWithCounts(): Flow<List<WatchlistWithCountTuple>> =
            lists.map { listEntities ->
                val allItems = items.value
                listEntities.sortedWith(compareBy({ it.sortOrder }, { it.createdAtMillis })).map { w ->
                    WatchlistWithCountTuple(
                        id = w.id,
                        name = w.name,
                        sortOrder = w.sortOrder,
                        isDefault = w.isDefault,
                        createdAtMillis = w.createdAtMillis,
                        symbolCount = allItems.count { it.watchlistId == w.id }
                    )
                }
            }

        override fun observeItemsForWatchlist(watchlistId: String): Flow<List<WatchlistItemEntity>> =
            items.map { all ->
                all.filter { it.watchlistId == watchlistId }.sortedWith(compareBy({ it.position }, { it.addedAtMillis }))
            }

        override suspend fun getWatchlistCount(): Int = lists.value.size
        override suspend fun getAllWatchlistsOnce(): List<WatchlistEntity> = lists.value
        override suspend fun getWatchlistById(id: String): WatchlistEntity? = lists.value.firstOrNull { it.id == id }

        // Sorted the same way the Room query is (position, then insertion time). Export writes
        // rows in the order this returns, so a fake that returned insertion order would let an
        // ordering regression pass the tests and still scramble every exported watchlist.
        override suspend fun getItemsForWatchlistOnce(watchlistId: String): List<WatchlistItemEntity> =
            items.value
                .filter { it.watchlistId == watchlistId }
                .sortedWith(compareBy({ it.position }, { it.addedAtMillis }))

        override suspend fun getSymbolCount(watchlistId: String): Int = items.value.count { it.watchlistId == watchlistId }
        override suspend fun getMaxItemPosition(watchlistId: String): Int =
            items.value.filter { it.watchlistId == watchlistId }.maxOfOrNull { it.position } ?: -1

        override suspend fun containsSymbol(watchlistId: String, symbol: String): Boolean =
            items.value.any { it.watchlistId == watchlistId && it.symbol == symbol }

        override suspend fun upsertWatchlist(entity: WatchlistEntity) {
            lists.value = lists.value.filterNot { it.id == entity.id } + entity
        }

        override suspend fun renameWatchlist(id: String, newName: String) {
            lists.value = lists.value.map { if (it.id == id) it.copy(name = newName) else it }
        }

        override suspend fun deleteWatchlistById(id: String) {
            lists.value = lists.value.filterNot { it.id == id }
            items.value = items.value.filterNot { it.watchlistId == id }
        }

        override suspend fun insertItems(items: List<WatchlistItemEntity>) {
            val existingKeys = this.items.value.map { it.watchlistId to it.symbol }.toSet()
            val toAdd = items.filterNot { (it.watchlistId to it.symbol) in existingKeys }
            this.items.value = this.items.value + toAdd
        }

        override suspend fun upsertItem(item: WatchlistItemEntity) {
            items.value = items.value.filterNot { it.watchlistId == item.watchlistId && it.symbol == item.symbol } + item
        }

        override suspend fun deleteItem(watchlistId: String, symbol: String) {
            items.value = items.value.filterNot { it.watchlistId == watchlistId && it.symbol == symbol }
        }

        override suspend fun updateItemFlag(watchlistId: String, symbol: String, flagColor: String) {
            items.value = items.value.map {
                if (it.watchlistId == watchlistId && it.symbol == symbol) it.copy(flagColor = flagColor) else it
            }
        }
    }

    private class FakeWorkspaceDao : WorkspaceDao {
        private val workspaces = MutableStateFlow<List<WorkspaceEntity>>(emptyList())

        override fun observeWorkspaces(): Flow<List<WorkspaceEntity>> =
            workspaces.map { list -> list.sortedByDescending { it.updatedAtMillis } }

        override suspend fun getWorkspaceById(id: String): WorkspaceEntity? =
            workspaces.value.firstOrNull { it.id == id }

        override suspend fun getWorkspaceCount(): Int = workspaces.value.size

        override suspend fun upsertWorkspace(entity: WorkspaceEntity) {
            workspaces.value = workspaces.value.filterNot { it.id == entity.id } + entity
        }

        override suspend fun deleteWorkspaceById(id: String) {
            workspaces.value = workspaces.value.filterNot { it.id == id }
        }
    }
}
