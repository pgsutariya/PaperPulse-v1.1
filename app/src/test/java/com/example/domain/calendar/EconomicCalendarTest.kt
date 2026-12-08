package com.example.domain.calendar

import com.example.data.calendar.FairEconomyCalendarParser
import com.example.domain.model.MarketSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The economic calendar: the feed parser, the relevance map, and the event-risk gate.
 *
 * All pure. Nothing here touches the network — the JSON below is a verbatim-shaped sample of a live
 * response captured on 2026-12-07, which is the point: the parser is the part that breaks when the
 * feed changes a field name, so it is the part worth pinning.
 */
class EconomicCalendarTest {

    private val ist: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun istMillis(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, ist).toInstant().toEpochMilli()

    private fun event(
        title: String,
        region: EventRegion,
        atMillis: Long,
        importance: EventImportance = EventImportance.HIGH,
        actual: String? = null
    ) = EconomicEvent(
        id = EconomicEvent.idFor(region, title, atMillis),
        timestampMillis = atMillis,
        region = region,
        title = title,
        importance = importance,
        actual = actual
    )

    // ----------------------------------------------------------------- the feed parser

    private val sample = """
        [
          {"title":"ECB President Speaks","country":"EUR","date":"2026-12-07T08:30:00-05:00",
           "impact":"High","forecast":"","previous":""},
          {"title":"Cash Rate","country":"AUD","date":"2026-12-07T22:30:00-05:00",
           "impact":"High","forecast":"4.85%","previous":"4.85%"},
          {"title":"Leading Indicators","country":"JPY","date":"2026-12-07T00:00:00-05:00",
           "impact":"Low","forecast":"117.0%","previous":"116.4%"},
          {"title":"Bank Holiday","country":"CHF","date":"2026-12-08T00:00:00-05:00",
           "impact":"Holiday","forecast":"","previous":""},
          {"title":"Riksbank Rate","country":"SEK","date":"2026-12-09T00:00:00-05:00",
           "impact":"High","forecast":"","previous":""},
          {"title":"Unparseable","country":"USD","date":"not a date",
           "impact":"High","forecast":"","previous":""}
        ]
    """.trimIndent()

    @Test
    fun `the feed parser reads the fields it was verified against`() {
        val events = FairEconomyCalendarParser.parse(sample)

        // Six rows in; the SEK row is a currency this app has no region for and the undated row
        // cannot be placed in time, so four come out.
        assertEquals(4, events.size)
        assertTrue("events must come out in time order", events.zipWithNext().all { (a, b) -> a.timestampMillis <= b.timestampMillis })

        val ecb = events.single { it.title == "ECB President Speaks" }
        assertEquals(EventRegion.EURO_AREA, ecb.region)
        assertEquals(EventImportance.HIGH, ecb.importance)
        // 08:30 at -05:00 is 13:30 UTC, which is 19:00 IST. Cross-checking through a third zone
        // rather than re-parsing the same string is what makes this an assertion and not a tautology.
        assertEquals(istMillis(2026, 12, 7, 19, 0), ecb.timestampMillis)
        // Blank strings in the feed become nulls, not empty cells on screen.
        assertNull(ecb.forecast)
        assertNull(ecb.previous)

        val cashRate = events.single { it.title == "Cash Rate" }
        assertEquals("4.85%", cashRate.forecast)
        assertEquals("4.85%", cashRate.previous)
        // The verified feed has no `actual` field at all, so nothing has released.
        assertNull(cashRate.actual)
        assertFalse(cashRate.hasReleased)

        assertEquals(EventImportance.LOW, events.single { it.title == "Leading Indicators" }.importance)
        assertEquals(EventImportance.HOLIDAY, events.single { it.title == "Bank Holiday" }.importance)
    }

    @Test
    fun `a currency with no region is dropped, but a gap in coverage is not a drop rule`() {
        val events = FairEconomyCalendarParser.parse(sample)

        // A row this app cannot place in a region is dropped rather than mislabelled: there is no
        // honest region to file a Swedish print under, and guessing one would put it in front of
        // whichever segment that region maps to.
        assertTrue(events.none { it.title == "Riksbank Rate" })

        // The feed publishes no INR rows, which is why India is absent from COVERED_REGIONS and the
        // Indian segments are told they are uncovered (see the coverage test below).
        assertFalse(EventRegion.INDIA in FairEconomyCalendarParser.COVERED_REGIONS)

        // That gap is a statement about the feed, not a filter in the parser. If the feed ever did
        // publish an Indian row, it must come through and be shown — silently dropping rows because
        // a comment says they should not exist is how a live RBI decision goes missing.
        val indian = FairEconomyCalendarParser.parse(
            """[{"title":"RBI Policy","country":"INR","date":"2026-12-09T00:00:00-05:00","impact":"High"}]"""
        )
        assertEquals(1, indian.size)
        assertEquals(EventRegion.INDIA, indian.single().region)
    }

    @Test
    fun `an unrecognised impact label quietens the gate rather than blocking everything`() {
        assertEquals(EventImportance.LOW, EventImportance.fromFeedLabel("catastrophic"))
        assertEquals(EventImportance.LOW, EventImportance.fromFeedLabel(null))
        assertEquals(EventImportance.HIGH, EventImportance.fromFeedLabel("  HIGH "))
    }

    @Test
    fun `a revised forecast republishes the same event rather than creating a second one`() {
        val at = istMillis(2026, 12, 9, 19, 0)
        val first = event("CPI", EventRegion.UNITED_STATES, at).copy(forecast = "3.1%")
        val revised = event("CPI", EventRegion.UNITED_STATES, at).copy(forecast = "3.2%")
        assertEquals(first.id, revised.id)
        // Casing and surrounding whitespace in the title must not fork the identity either.
        assertEquals(first.id, EconomicEvent.idFor(EventRegion.UNITED_STATES, "  cpi ", at))
    }

    // ----------------------------------------------------------------- relevance

    @Test
    fun `segments see the economies that bear on them`() {
        val gbp = event("UK GDP", EventRegion.UNITED_KINGDOM, 0L)
        val usd = event("US CPI", EventRegion.UNITED_STATES, 0L)
        val cny = event("China PMI", EventRegion.CHINA, 0L)

        // Indian cash opens into whatever the US did overnight, so USD counts; UK data does not.
        assertTrue(EventRelevance.isRelevant(usd, MarketSegment.NSE))
        assertFalse(EventRelevance.isRelevant(gbp, MarketSegment.NSE))
        // MCX non-agri is priced off COMEX/NYMEX and Chinese demand.
        assertTrue(EventRelevance.isRelevant(cny, MarketSegment.MCX))
        assertFalse(EventRelevance.isRelevant(cny, MarketSegment.US_STOCK))
        // FX majors take all of them except India.
        assertTrue(EventRelevance.isRelevant(gbp, MarketSegment.FOREX))
        assertFalse(EventRelevance.isRelevant(event("RBI", EventRegion.INDIA, 0L), MarketSegment.FOREX))
    }

    @Test
    fun `feed coverage is honest about the segments it cannot see`() {
        val covered = FairEconomyCalendarParser.COVERED_REGIONS
        assertTrue(EventRiskWindow.hasFeedCoverage(MarketSegment.US_STOCK, covered))
        assertTrue(EventRiskWindow.hasFeedCoverage(MarketSegment.FOREX, covered))
        assertTrue(EventRiskWindow.hasFeedCoverage(MarketSegment.CRYPTO, covered))
        // The feed cannot see an RBI decision, so it must not claim to cover an Indian segment.
        assertFalse(EventRiskWindow.hasFeedCoverage(MarketSegment.NSE, covered))
        assertFalse(EventRiskWindow.hasFeedCoverage(MarketSegment.BSE, covered))
        assertFalse(EventRiskWindow.hasFeedCoverage(MarketSegment.MCX, covered))
        // No feed connected covers nothing at all.
        assertFalse(EventRiskWindow.hasFeedCoverage(MarketSegment.US_STOCK, emptySet()))
    }

    // ----------------------------------------------------------------- the gate

    @Test
    fun `minutes to the next high-impact event round down`() {
        val now = istMillis(2026, 12, 9, 18, 0)
        val events = listOf(
            event("US CPI", EventRegion.UNITED_STATES, now + 9 * 60_000L + 59_000L),
            event("US PPI", EventRegion.UNITED_STATES, now + 90 * 60_000L)
        )

        // Nine minutes and fifty-nine seconds is nine minutes, not ten. Rounding up here is what
        // would let a caller believe it had a minute it does not have.
        assertEquals(9L, EventRiskWindow.minutesUntilNextHighImpact(events, MarketSegment.US_STOCK, now))
        assertEquals("US CPI", EventRiskWindow.nextHighImpact(events, MarketSegment.US_STOCK, now)?.title)
    }

    @Test
    fun `a past event is not the next one, and an event happening exactly now still counts`() {
        val now = istMillis(2026, 12, 9, 18, 0)
        val past = listOf(event("US CPI", EventRegion.UNITED_STATES, now - 60_000L))
        assertNull(EventRiskWindow.minutesUntilNextHighImpact(past, MarketSegment.US_STOCK, now))

        val exactlyNow = listOf(event("US CPI", EventRegion.UNITED_STATES, now))
        assertEquals(0L, EventRiskWindow.minutesUntilNextHighImpact(exactlyNow, MarketSegment.US_STOCK, now))
    }

    @Test
    fun `only high-impact, relevant events are counted`() {
        val now = istMillis(2026, 12, 9, 18, 0)
        val events = listOf(
            event("Low thing", EventRegion.UNITED_STATES, now + 60_000L, EventImportance.LOW),
            event("Medium thing", EventRegion.UNITED_STATES, now + 120_000L, EventImportance.MEDIUM),
            event("Bank Holiday", EventRegion.UNITED_STATES, now + 180_000L, EventImportance.HOLIDAY),
            event("UK GDP", EventRegion.UNITED_KINGDOM, now + 240_000L, EventImportance.HIGH)
        )
        // Nothing here is both high-impact and relevant to a US equity setup.
        assertNull(EventRiskWindow.minutesUntilNextHighImpact(events, MarketSegment.US_STOCK, now))
        assertFalse(EventRiskWindow.isInBlackout(events, MarketSegment.US_STOCK, now))
        // The same list does gate an FX setup, which cares about GBP: four minutes out.
        assertEquals(4L, EventRiskWindow.minutesUntilNextHighImpact(events, MarketSegment.FOREX, now))
        assertTrue(EventRiskWindow.isInBlackout(events, MarketSegment.FOREX, now))
    }

    @Test
    fun `the blackout opens fifteen minutes before a print and closes ten minutes after`() {
        val release = istMillis(2026, 12, 9, 19, 0)
        val events = listOf(event("US CPI", EventRegion.UNITED_STATES, release))
        fun inBlackout(offsetMinutes: Long) =
            EventRiskWindow.isInBlackout(events, MarketSegment.US_STOCK, release + offsetMinutes * 60_000L)

        assertFalse("sixteen minutes out is still tradable", inBlackout(-16))
        assertTrue(inBlackout(-15))
        assertTrue(inBlackout(-1))
        assertTrue("the release instant itself", inBlackout(0))
        assertTrue(inBlackout(10))
        assertFalse("eleven minutes after, the spread has come back in", inBlackout(11))
    }

    @Test
    fun `the blackout names the nearest release when two windows overlap`() {
        val decision = istMillis(2026, 12, 9, 19, 0)
        val presser = decision + 20 * 60_000L
        val events = listOf(
            event("Rate Statement", EventRegion.UNITED_STATES, decision),
            event("Press Conference", EventRegion.UNITED_STATES, presser)
        )
        // A rate decision and its press conference are separate rows whose windows overlap. Three
        // minutes after the decision, the decision is what the scanner is standing down for.
        assertEquals(
            "Rate Statement",
            EventRiskWindow.blackoutEvent(events, MarketSegment.US_STOCK, decision + 3 * 60_000L)?.title
        )
        assertEquals(
            "Press Conference",
            EventRiskWindow.blackoutEvent(events, MarketSegment.US_STOCK, presser - 2 * 60_000L)?.title
        )
    }

    @Test
    fun `the blackout window is configurable, because a tier policy may want its own`() {
        val release = istMillis(2026, 12, 9, 19, 0)
        val events = listOf(event("US CPI", EventRegion.UNITED_STATES, release))
        val at = release - 30 * 60_000L
        assertFalse(EventRiskWindow.isInBlackout(events, MarketSegment.US_STOCK, at))
        assertTrue(
            EventRiskWindow.isInBlackout(
                events, MarketSegment.US_STOCK, at, beforeMinutes = 45, afterMinutes = 10
            )
        )
    }

    @Test
    fun `an empty calendar never gates anything`() {
        val now = istMillis(2026, 12, 9, 18, 0)
        assertNull(EventRiskWindow.minutesUntilNextHighImpact(emptyList(), MarketSegment.US_STOCK, now))
        assertFalse(EventRiskWindow.isInBlackout(emptyList(), MarketSegment.US_STOCK, now))
        assertEquals(emptyList<EconomicEvent>(), EventRiskWindow.upcoming(emptyList(), MarketSegment.NSE, now))
    }

    @Test
    fun `a just-released event stays on the list so its actual can be read against its forecast`() {
        val now = istMillis(2026, 12, 9, 18, 0)
        val events = listOf(
            event("Released", EventRegion.UNITED_STATES, now - 30 * 60_000L, actual = "3.2%"),
            event("Stale", EventRegion.UNITED_STATES, now - 25 * 60 * 60_000L),
            event("Ahead", EventRegion.UNITED_STATES, now + 60 * 60_000L),
            event("Beyond the horizon", EventRegion.UNITED_STATES, now + 8L * 24 * 60 * 60_000L)
        )
        assertEquals(
            listOf("Released", "Ahead"),
            EventRiskWindow.upcoming(events, MarketSegment.US_STOCK, now).map { it.title }
        )
        assertTrue(events.first().hasReleased)
    }
}
