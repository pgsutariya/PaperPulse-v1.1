package com.example.data.calendar

import com.example.domain.calendar.EconomicEvent
import com.example.domain.calendar.EventImportance
import com.example.domain.calendar.EventRegion
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/** A fetchable economic-calendar feed. One method, so a stub implementation is trivial. */
interface EconomicCalendarSource {
    /** Regions this feed publishes at all. */
    val coveredRegions: Set<EventRegion>

    /** Fetches the feed's current window. Throws on a transport or protocol failure. */
    suspend fun fetch(): List<EconomicEvent>
}

/**
 * Parser for the ForexFactory-style weekly calendar JSON, kept separate from the HTTP call so it
 * can be tested without a network or an Android runtime.
 *
 * Uses kotlinx.serialization rather than the `org.json` classes most of this package reaches for.
 * `org.json` is an Android framework API whose JVM stub throws, so a parser written against it can
 * only be exercised under Robolectric — and this parser is the part most likely to break when the
 * feed changes a field name.
 */
object FairEconomyCalendarParser {

    /**
     * Feed row shape, verified against a live response on 2026-12-07:
     * `{"title":"Cash Rate","country":"AUD","date":"2026-12-07T22:30:00-05:00","impact":"High",
     *   "forecast":"4.85%","previous":"4.85%"}`
     *
     * There is **no `actual` field**, even for events that have already been released. It is
     * declared here anyway so that a feed which later adds one is picked up without a code change;
     * until then every parsed event has a null actual, which is what the UI shows.
     */
    @Serializable
    private data class Row(
        val title: String = "",
        val country: String = "",
        val date: String = "",
        val impact: String = "",
        val forecast: String = "",
        val previous: String = "",
        @SerialName("actual") val actual: String = ""
    )

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /** Currency codes the feed was observed to publish. Notably **no INR**. */
    val COVERED_REGIONS: Set<EventRegion> = setOf(
        EventRegion.UNITED_STATES,
        EventRegion.EURO_AREA,
        EventRegion.UNITED_KINGDOM,
        EventRegion.JAPAN,
        EventRegion.CHINA,
        EventRegion.AUSTRALIA,
        EventRegion.NEW_ZEALAND,
        EventRegion.CANADA,
        EventRegion.SWITZERLAND
    )

    /**
     * Rows that cannot be placed in time or in a region are dropped rather than guessed at. A
     * calendar whose entries might be at the wrong time is worse than a shorter calendar.
     */
    fun parse(body: String): List<EconomicEvent> {
        val rows = json.decodeFromString<List<Row>>(body)
        return rows.mapNotNull { row ->
            val region = EventRegion.fromCode(row.country) ?: return@mapNotNull null
            val millis = parseTimestamp(row.date) ?: return@mapNotNull null
            val title = row.title.trim().ifEmpty { return@mapNotNull null }
            EconomicEvent(
                id = EconomicEvent.idFor(region, title, millis),
                timestampMillis = millis,
                region = region,
                title = title,
                importance = EventImportance.fromFeedLabel(row.impact),
                previous = row.previous.ifBlank { null },
                forecast = row.forecast.ifBlank { null },
                actual = row.actual.ifBlank { null }
            )
        }.sortedBy { it.timestampMillis }
    }

    /**
     * The feed stamps each row with an explicit UTC offset (`-05:00`), so the instant is
     * unambiguous and no exchange zone has to be assumed. That matters more than it looks: an
     * economic release is a single global instant, and re-deriving it from a local date plus a
     * guessed zone is how a US print ends up an hour out for half the year.
     */
    private fun parseTimestamp(raw: String): Long? = try {
        OffsetDateTime.parse(raw.trim()).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
}
