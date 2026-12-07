package com.example.domain.calendar

import com.example.domain.model.MarketSegment

/**
 * The economy whose statistic or policy decision an event belongs to.
 *
 * Identified by currency code rather than by country because that is how every economic-calendar
 * feed labels its rows, and because it is the grouping that matters to a trader: "USD" is the right
 * key for a print that moves the dollar, whoever published it.
 */
enum class EventRegion(val code: String, val label: String) {
    INDIA("INR", "India"),
    UNITED_STATES("USD", "United States"),
    EURO_AREA("EUR", "Euro area"),
    UNITED_KINGDOM("GBP", "United Kingdom"),
    JAPAN("JPY", "Japan"),
    CHINA("CNY", "China"),
    AUSTRALIA("AUD", "Australia"),
    NEW_ZEALAND("NZD", "New Zealand"),
    CANADA("CAD", "Canada"),
    SWITZERLAND("CHF", "Switzerland");

    companion object {
        private val byCode = entries.associateBy { it.code }

        /** Null for a code this app has no region for, so an unknown row is dropped, not mislabelled. */
        fun fromCode(code: String?): EventRegion? = code?.trim()?.uppercase()?.let { byCode[it] }
    }
}

/**
 * How much an event is expected to move a market.
 *
 * [HOLIDAY] is not a level of impact — it is a row saying a venue is shut — but every feed this app
 * can reach puts it in the same column, so it is kept here rather than silently discarded.
 */
enum class EventImportance(val label: String) {
    LOW("Low"),
    MEDIUM("Medium"),
    HIGH("High"),
    HOLIDAY("Holiday");

    /** The only level the scanner gates on. */
    val isHighImpact: Boolean get() = this == HIGH

    companion object {
        fun fromFeedLabel(raw: String?): EventImportance = when (raw?.trim()?.lowercase()) {
            "high" -> HIGH
            "medium" -> MEDIUM
            "low" -> LOW
            "holiday" -> HOLIDAY
            // An unrecognised label is treated as LOW rather than HIGH: a feed that renames its
            // levels should quieten the gate, not blanket-block every scan.
            else -> LOW
        }
    }
}

/**
 * One scheduled economic release or policy decision.
 *
 * [previous], [forecast] and [actual] are strings, not numbers, on purpose: feeds publish them
 * pre-formatted and unit-bearing ("2.2%", "759B", "-0.6%"), and re-parsing them into doubles would
 * throw away the unit and invent precision. Nothing in the app does arithmetic on them — they are
 * displayed — so the string is the honest representation.
 *
 * [actual] is null until a release has happened, and stays null for feeds that do not publish it.
 */
data class EconomicEvent(
    /** Stable across refreshes, so re-fetching the same week replaces rows instead of duplicating them. */
    val id: String,
    val timestampMillis: Long,
    val region: EventRegion,
    val title: String,
    val importance: EventImportance,
    val previous: String? = null,
    val forecast: String? = null,
    val actual: String? = null
) {
    val hasReleased: Boolean get() = !actual.isNullOrBlank()

    companion object {
        /**
         * Identity of an event is (region, title, scheduled time). A feed that revises a forecast
         * republishes the same row, so keying on the forecast would create a second event every
         * time an economist changed their mind.
         */
        fun idFor(region: EventRegion, title: String, timestampMillis: Long): String =
            "${region.code}|${title.trim().lowercase()}|$timestampMillis"
    }
}

/**
 * Which economies' events are worth showing next to a segment.
 *
 * Indian equities are included under USD because Indian cash opens into whatever the US did
 * overnight, and MCX under USD/CNY because its non-agri contracts are priced off COMEX/NYMEX and
 * Chinese demand. These are judgements about relevance, not about causation.
 */
object EventRelevance {

    fun regionsFor(segment: MarketSegment?): Set<EventRegion> = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> setOf(EventRegion.INDIA, EventRegion.UNITED_STATES)
        MarketSegment.MCX -> setOf(
            EventRegion.INDIA,
            EventRegion.UNITED_STATES,
            EventRegion.CHINA
        )
        MarketSegment.US_STOCK -> setOf(EventRegion.UNITED_STATES)
        MarketSegment.CRYPTO -> setOf(EventRegion.UNITED_STATES)
        // The FX book this app carries is majors, so every region here except India bears on it.
        // India is left out rather than added for completeness: including it would make the FX
        // gate report itself as having an uncovered region (see [EventRiskWindow.hasFeedCoverage])
        // over a pair the app does not trade.
        MarketSegment.FOREX -> EventRegion.entries.toSet() - EventRegion.INDIA
        // A null segment is "no segment in particular" — the calendar screen's unfiltered view.
        null -> EventRegion.entries.toSet()
    }

    fun isRelevant(event: EconomicEvent, segment: MarketSegment?): Boolean =
        event.region in regionsFor(segment)
}
