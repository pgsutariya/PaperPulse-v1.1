package com.example.data.calendar

import com.example.data.local.EconomicEventDao
import com.example.data.local.EconomicEventEntity
import com.example.domain.calendar.CalendarRefresh
import com.example.domain.calendar.EconomicCalendarRepository
import com.example.domain.calendar.EconomicEvent
import com.example.domain.calendar.EventRegion
import com.example.domain.calendar.EventRiskWindow
import com.example.domain.model.MarketSegment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Caches [EconomicCalendarSource] in Room and answers every question from the cache.
 *
 * Reads never touch the network. The scanner asks for the next high-impact event on every
 * five-minute tick, and the feed behind this rate-limits on a timescale of seconds, so a read that
 * could trigger a fetch would both get throttled and make the scan's duration depend on the
 * network. Refreshing is a separate, explicitly-rate-limited call.
 */
@Singleton
class RoomEconomicCalendarRepository @Inject constructor(
    private val dao: EconomicEventDao,
    private val source: EconomicCalendarSource
) : EconomicCalendarRepository {

    private val refreshLock = Mutex()

    override val events: Flow<List<EconomicEvent>> =
        dao.observeAll().map { rows -> rows.mapNotNull { it.toDomain() } }

    override val coveredRegions: Set<EventRegion> get() = source.coveredRegions

    override suspend fun refresh(force: Boolean, nowMillis: Long): CalendarRefresh =
        refreshLock.withLock {
            val lastFetched = dao.lastFetchedAtMillis()
            if (!force && lastFetched != null &&
                nowMillis - lastFetched < FairEconomyCalendarSource.MIN_REFRESH_INTERVAL_MILLIS
            ) {
                return@withLock CalendarRefresh(skippedBecauseFresh = true)
            }

            val fetched = runCatching { source.fetch() }
                .getOrElse { return@withLock CalendarRefresh(errorMessage = it.message ?: "Feed unavailable") }

            if (fetched.isNotEmpty()) {
                dao.upsertAll(fetched.map { EconomicEventEntity.fromDomain(it, nowMillis) })
            }
            // Pruned on every refresh rather than on a schedule: this is the only moment the table
            // is written, so it is the only moment it can grow.
            dao.pruneBefore(nowMillis - RETENTION_MILLIS)
            CalendarRefresh(eventsStored = fetched.size)
        }

    override suspend fun upcoming(
        segment: MarketSegment?,
        nowMillis: Long,
        horizonMillis: Long
    ): List<EconomicEvent> {
        val rows = dao.between(
            fromMillis = nowMillis - EventRiskWindow.LOOKBACK_MILLIS,
            toMillis = nowMillis + horizonMillis
        )
        // Relevance filtering happens in the domain, not in SQL: the region set per segment is a
        // judgement that belongs next to the reasoning for it, and the window is already narrow.
        return EventRiskWindow.upcoming(
            events = rows.mapNotNull { it.toDomain() },
            segment = segment,
            nowMillis = nowMillis,
            horizonMillis = horizonMillis
        )
    }

    private companion object {
        /** A week back. Keeps a just-released print readable; nothing reads further back. */
        const val RETENTION_MILLIS: Long = 7L * 24 * 60 * 60 * 1000
    }
}
