package com.example.domain.calendar

import com.example.domain.model.MarketSegment
import kotlinx.coroutines.flow.Flow

/** Outcome of one refresh attempt, so the UI can say why a stale calendar is stale. */
data class CalendarRefresh(
    val eventsStored: Int = 0,
    val skippedBecauseFresh: Boolean = false,
    val errorMessage: String? = null
) {
    val succeeded: Boolean get() = errorMessage == null
}

/**
 * Where economic events come from.
 *
 * An interface rather than a concrete fetcher because the feed is the weakest part of this feature:
 * the only keyless source reachable from the app covers one week and no Indian events, and may stop
 * being reachable at any time. Everything that consumes events — the gate, the screen, the tests —
 * is written against this, so swapping in a licensed feed later is one binding.
 */
interface EconomicCalendarRepository {

    /** Everything cached, soonest first. Emits again whenever a refresh stores new rows. */
    val events: Flow<List<EconomicEvent>>

    /** Regions the connected feed actually publishes. Empty when no feed is connected. */
    val coveredRegions: Set<EventRegion>

    /**
     * Fetches and caches. Honours its own minimum interval unless [force] is set, because the
     * upstream feed rate-limits aggressively and the scanner would otherwise call it every five
     * minutes.
     */
    suspend fun refresh(force: Boolean = false, nowMillis: Long = System.currentTimeMillis()): CalendarRefresh

    /** Cached events relevant to [segment] inside [horizonMillis], soonest first. */
    suspend fun upcoming(
        segment: MarketSegment?,
        nowMillis: Long = System.currentTimeMillis(),
        horizonMillis: Long = EventRiskWindow.DEFAULT_HORIZON_MILLIS
    ): List<EconomicEvent>
}
