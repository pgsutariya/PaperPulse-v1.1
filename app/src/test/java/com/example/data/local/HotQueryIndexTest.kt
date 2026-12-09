package com.example.data.local

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pins the indexes the two per-second loops depend on.
 *
 * Two different things can go wrong, and this catches both. The first is losing an index: the
 * execution heartbeat reads `orders WHERE status = 'PENDING'` several times a second and the signal
 * path reads `signals` and `signal_records` by symbol on every tick, against tables that grow for
 * the life of the install. Dropping one of these from the entity turns those reads back into full
 * table scans, which no functional test would notice.
 *
 * The second is the migration drifting from the entity. `MIGRATION_14_15` creates these indexes by
 * name in hand-written SQL for databases that already exist, while Room creates them itself for new
 * installs. If Room's naming ever differs from what that migration writes, an upgraded database
 * fails Room's schema validation on open while a fresh one works perfectly — so the names asserted
 * here are exactly the strings that migration uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class HotQueryIndexTest {

    private lateinit var db: PaperPulseDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, PaperPulseDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun indexNames(table: String): Set<String> {
        val names = mutableSetOf<String>()
        db.openHelper.readableDatabase.query("PRAGMA index_list(`$table`)").use { cursor ->
            val nameColumn = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) {
                names.add(cursor.getString(nameColumn))
            }
        }
        return names
    }

    @Test
    fun `the columns the heartbeat and the tick path filter on are indexed`() {
        val expected = mapOf(
            "orders" to listOf(
                "index_orders_status",
                "index_orders_symbol_status",
                "index_orders_validityState"
            ),
            "positions" to listOf("index_positions_symbol"),
            "signals" to listOf("index_signals_symbol"),
            "signal_records" to listOf("index_signal_records_symbol")
        )
        for ((table, indexes) in expected) {
            val present = indexNames(table)
            for (index in indexes) {
                assertTrue(
                    "$table is missing $index; present: ${present.sorted()}",
                    index in present
                )
            }
        }
    }

    @Test
    fun `a pending-order lookup plans against an index rather than scanning the table`() {
        // The point of the index is the query plan, so assert on the plan itself: SQLite reports
        // "SCAN" when it reads every row and names the index when it does not.
        val plan = StringBuilder()
        db.openHelper.readableDatabase
            .query("EXPLAIN QUERY PLAN SELECT * FROM orders WHERE status = 'PENDING'")
            .use { cursor ->
                val detail = cursor.getColumnIndexOrThrow("detail")
                while (cursor.moveToNext()) {
                    plan.append(cursor.getString(detail)).append('\n')
                }
            }
        val text = plan.toString()
        assertTrue("expected an index search, got: $text", text.contains("index_orders_status"))
        assertTrue("expected no full scan of orders, got: $text", !text.contains("SCAN orders"))
    }
}
