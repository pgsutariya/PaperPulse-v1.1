package com.example.data.calendar

import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.local.EconomicEventDao
import com.example.data.local.EconomicEventEntity
import com.example.data.local.PaperPulseDatabase
import com.example.domain.calendar.EconomicEvent
import com.example.domain.calendar.EventImportance
import com.example.domain.calendar.EventRegion
import com.example.domain.model.MarketSegment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.lang.reflect.Proxy

/** Storage and caching for the economic calendar: the migration, the entity, and the refresh rule. */
class EconomicCalendarPersistenceTest {

    private val now = 1_796_600_000_000L

    private fun sampleEvent(
        title: String = "US CPI",
        atMillis: Long = now + 60 * 60_000L
    ) = EconomicEvent(
        id = EconomicEvent.idFor(EventRegion.UNITED_STATES, title, atMillis),
        timestampMillis = atMillis,
        region = EventRegion.UNITED_STATES,
        title = title,
        importance = EventImportance.HIGH,
        previous = "3.0%",
        forecast = "3.1%",
        actual = null
    )

    // ----------------------------------------------------------------- migration

    @Test
    fun `migration 11 to 12 creates the economic event table and its indices without dropping anything`() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0] as String
            }
            null
        } as SupportSQLiteDatabase

        assertEquals(11, PaperPulseDatabase.MIGRATION_11_12.startVersion)
        assertEquals(12, PaperPulseDatabase.MIGRATION_11_12.endVersion)
        PaperPulseDatabase.MIGRATION_11_12.migrate(fakeDb)

        assertTrue(
            executedSql.toString(),
            executedSql.any { it.contains("CREATE TABLE IF NOT EXISTS `economic_events`") }
        )
        // Index names must match what Room generates from the entity's @Index annotations —
        // `index_<table>_<col>[_<col>]` — or Room's schema validation fails the first time the
        // migrated database is opened.
        assertTrue(
            executedSql.toString(),
            executedSql.any { it.contains("`index_economic_events_timestampMillis`") }
        )
        assertTrue(
            executedSql.toString(),
            executedSql.any { it.contains("`index_economic_events_region_importance`") }
        )
        assertFalse(
            "a safe migration never drops a table",
            executedSql.any { it.uppercase().contains("DROP TABLE") }
        )
    }

    @Test
    fun `every column the entity declares is in the migration's CREATE TABLE`() {
        val executedSql = mutableListOf<String>()
        val fakeDb = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0] as String
            }
            null
        } as SupportSQLiteDatabase
        PaperPulseDatabase.MIGRATION_11_12.migrate(fakeDb)
        val create = executedSql.first { it.contains("CREATE TABLE IF NOT EXISTS `economic_events`") }

        // Taken from the entity's own constructor rather than retyped, so adding a field to
        // EconomicEventEntity without adding a column here fails here instead of on a user's device.
        val columns = EconomicEventEntity::class.java.declaredFields
            .filterNot { it.isSynthetic }
            .map { it.name }
            .filterNot { it.startsWith('\u0024') || it == "Companion" }
        assertTrue("entity should have fields", columns.isNotEmpty())
        for (column in columns) {
            assertTrue("migration is missing column `$column`: $create", create.contains("`$column`"))
        }
    }

    // ----------------------------------------------------------------- entity

    @Test
    fun `an event survives a round trip through the entity`() {
        val event = sampleEvent()
        val restored = EconomicEventEntity.fromDomain(event, fetchedAtMillis = now).toDomain()
        assertEquals(event, restored)
    }

    @Test
    fun `a row written with an enum name this build no longer has is dropped, not mislabelled`() {
        val row = EconomicEventEntity.fromDomain(sampleEvent(), now).copy(region = "ATLANTIS")
        assertNull(row.toDomain())
        assertNull(
            EconomicEventEntity.fromDomain(sampleEvent(), now).copy(importance = "CATACLYSMIC").toDomain()
        )
    }

    // ----------------------------------------------------------------- the cache's refresh rule

    private class FakeDao : EconomicEventDao {
        val rows = linkedMapOf<String, EconomicEventEntity>()
        private val stream = MutableStateFlow<List<EconomicEventEntity>>(emptyList())
        var pruneCalls = 0

        override fun observeAll(): Flow<List<EconomicEventEntity>> = stream

        override suspend fun between(fromMillis: Long, toMillis: Long): List<EconomicEventEntity> =
            rows.values.filter { it.timestampMillis in fromMillis..toMillis }
                .sortedBy { it.timestampMillis }

        override suspend fun upsertAll(events: List<EconomicEventEntity>) {
            events.forEach { rows[it.id] = it }
            stream.value = rows.values.sortedBy { it.timestampMillis }
        }

        override suspend fun lastFetchedAtMillis(): Long? =
            rows.values.maxOfOrNull { it.fetchedAtMillis }

        override suspend fun pruneBefore(cutoffMillis: Long) {
            pruneCalls++
            rows.values.removeAll { it.timestampMillis < cutoffMillis }
        }
    }

    private class FakeSource(
        var events: List<EconomicEvent>,
        override val coveredRegions: Set<EventRegion> = FairEconomyCalendarParser.COVERED_REGIONS
    ) : EconomicCalendarSource {
        var fetches = 0
        var failWith: Throwable? = null
        override suspend fun fetch(): List<EconomicEvent> {
            fetches++
            failWith?.let { throw it }
            return events
        }
    }

    @Test
    fun `a refresh inside the minimum interval is skipped, and a forced one is not`() = runBlocking {
        val dao = FakeDao()
        val source = FakeSource(listOf(sampleEvent()))
        val repo = RoomEconomicCalendarRepository(dao, source)

        val first = repo.refresh(nowMillis = now)
        assertEquals(1, first.eventsStored)
        assertFalse(first.skippedBecauseFresh)
        assertEquals(1, source.fetches)

        // Five minutes later — the scanner's cadence. The feed rate-limits on a timescale of
        // seconds, so this must not reach it.
        val second = repo.refresh(nowMillis = now + 5 * 60_000L)
        assertTrue(second.skippedBecauseFresh)
        assertEquals(1, source.fetches)

        // Seven hours later the interval has elapsed.
        val third = repo.refresh(nowMillis = now + 7 * 60 * 60_000L)
        assertFalse(third.skippedBecauseFresh)
        assertEquals(2, source.fetches)

        // A user pressing refresh is answered whatever the interval says.
        repo.refresh(force = true, nowMillis = now + 7 * 60 * 60_000L + 1_000L)
        assertEquals(3, source.fetches)
    }

    @Test
    fun `a feed failure is reported rather than thrown, and leaves the cache alone`() = runBlocking {
        val dao = FakeDao()
        val source = FakeSource(listOf(sampleEvent()))
        val repo = RoomEconomicCalendarRepository(dao, source)
        repo.refresh(nowMillis = now)
        val cached = dao.rows.size

        source.failWith = IOException("HTTP 429")
        val outcome = repo.refresh(force = true, nowMillis = now + 1_000L)

        assertFalse(outcome.succeeded)
        assertEquals("HTTP 429", outcome.errorMessage)
        assertEquals("a failed fetch must not empty the cache", cached, dao.rows.size)
    }

    @Test
    fun `a refresh prunes events the horizon has moved past`() = runBlocking {
        val dao = FakeDao()
        val old = sampleEvent(title = "Last month", atMillis = now - 30L * 24 * 60 * 60_000L)
        val source = FakeSource(listOf(old, sampleEvent()))
        val repo = RoomEconomicCalendarRepository(dao, source)

        repo.refresh(nowMillis = now)

        assertEquals(1, dao.pruneCalls)
        assertEquals(listOf("US CPI"), dao.rows.values.map { it.title })
    }

    @Test
    fun `upcoming reads only the cache and filters by segment`() = runBlocking {
        val dao = FakeDao()
        val us = sampleEvent(title = "US CPI")
        val uk = EconomicEvent(
            id = "uk",
            timestampMillis = now + 2 * 60 * 60_000L,
            region = EventRegion.UNITED_KINGDOM,
            title = "UK GDP",
            importance = EventImportance.HIGH
        )
        val source = FakeSource(listOf(us, uk))
        val repo = RoomEconomicCalendarRepository(dao, source)
        repo.refresh(nowMillis = now)
        val fetchesAfterRefresh = source.fetches

        assertEquals(
            listOf("US CPI"),
            repo.upcoming(MarketSegment.US_STOCK, nowMillis = now).map { it.title }
        )
        assertEquals(
            listOf("US CPI", "UK GDP"),
            repo.upcoming(MarketSegment.FOREX, nowMillis = now).map { it.title }
        )
        // A read must never reach the feed: the scanner asks this on every tick.
        assertEquals(fetchesAfterRefresh, source.fetches)
    }

    @Test
    fun `the empty source is a working pipeline with no data, not a source of invented dates`() = runBlocking {
        val dao = FakeDao()
        val repo = RoomEconomicCalendarRepository(dao, EmptyEconomicCalendarSource())

        val outcome = repo.refresh(nowMillis = now)

        assertTrue(outcome.succeeded)
        assertEquals(0, outcome.eventsStored)
        assertEquals(emptySet<EventRegion>(), repo.coveredRegions)
        assertEquals(emptyList<EconomicEvent>(), repo.upcoming(MarketSegment.NSE, nowMillis = now))
    }
}
