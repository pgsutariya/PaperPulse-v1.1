package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.scan.ScanSchedule
import com.example.domain.score.SessionTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Extended trading hours: the phase boundaries, the daylight-saving behaviour, and the contracts
 * that deliberately did **not** move when phases were added.
 *
 * Every instant here is built from a zone and a wall-clock time rather than from an epoch literal,
 * so the arithmetic under test is the calendar's and not the test's. The dates are chosen for what
 * they are: 2026-12-07 and 2026-01-15 are weekdays in US standard time, 2026-07-15 is a weekday in
 * US daylight saving, and 2026-03-06 / 2026-03-09 and 2026-10-30 / 2026-11-02 are the weekdays
 * either side of the two 2026 US transitions (2026-03-08 and 2026-11-01, both Sundays).
 */
class SessionPhaseTest {

    private val ist: ZoneId = ZoneId.of("Asia/Kolkata")
    private val newYork: ZoneId = ZoneId.of("America/New_York")

    private fun istMillis(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, ist).toInstant().toEpochMilli()

    private fun nyMillis(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, newYork).toInstant().toEpochMilli()

    private fun utcMillis(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun nsePhase(h: Int, mi: Int): SessionPhase =
        SessionCalendar.phaseAt(istMillis(2026, 12, 7, h, mi), MarketSegment.NSE)

    // ----------------------------------------------------------------- Indian cash phases

    @Test
    fun `the Indian cash day has four phases and a gap between the close and the closing session`() {
        // Monday 2026-12-07.
        assertEquals(SessionPhase.CLOSED, nsePhase(8, 59))
        assertEquals("the pre-open auction starts at 09:00", SessionPhase.PRE_OPEN, nsePhase(9, 0))
        assertEquals(SessionPhase.PRE_OPEN, nsePhase(9, 14))
        assertEquals("09:15 belongs to the continuous session", SessionPhase.REGULAR, nsePhase(9, 15))
        assertEquals(SessionPhase.REGULAR, nsePhase(12, 0))
        assertEquals("the closing instant is still the regular session", SessionPhase.REGULAR, nsePhase(15, 30))
        // 15:30–15:40 is price determination: the normal market has closed and the closing session
        // has not opened, so nothing is being accepted.
        assertEquals(SessionPhase.CLOSED, nsePhase(15, 31))
        assertEquals(SessionPhase.CLOSED, nsePhase(15, 39))
        assertEquals(SessionPhase.POST_CLOSE, nsePhase(15, 40))
        assertEquals(SessionPhase.POST_CLOSE, nsePhase(16, 0))
        assertEquals(SessionPhase.CLOSED, nsePhase(16, 1))
    }

    @Test
    fun `BSE is phased identically to NSE`() {
        val at = istMillis(2026, 12, 7, 9, 5)
        assertEquals(
            SessionCalendar.phaseAt(at, MarketSegment.NSE),
            SessionCalendar.phaseAt(at, MarketSegment.BSE)
        )
    }

    @Test
    fun `isMarketOpen stays regular-session-only, so a pre-open print is not session data`() {
        val preOpen = istMillis(2026, 12, 7, 9, 5)
        val regular = istMillis(2026, 12, 7, 11, 0)
        val closingSession = istMillis(2026, 12, 7, 15, 45)

        // The opening-range evaluator filters its candles with isMarketOpen. An opening range that
        // included auction prints would not be an opening range.
        assertFalse(SessionCalendar.isMarketOpen(preOpen, MarketSegment.NSE))
        assertTrue(SessionCalendar.isMarketOpen(regular, MarketSegment.NSE))
        assertFalse(SessionCalendar.isMarketOpen(closingSession, MarketSegment.NSE))

        // The weaker question answers yes in all three.
        assertTrue(SessionCalendar.isExtendedSessionOpen(preOpen, MarketSegment.NSE))
        assertTrue(SessionCalendar.isExtendedSessionOpen(regular, MarketSegment.NSE))
        assertTrue(SessionCalendar.isExtendedSessionOpen(closingSession, MarketSegment.NSE))
    }

    @Test
    fun `a weekend has no phases, extended or otherwise`() {
        val saturday = istMillis(2026, 12, 12, 10, 0)
        val sunday = istMillis(2026, 12, 13, 10, 0)
        for (segment in listOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX)) {
            assertEquals(SessionPhase.CLOSED, SessionCalendar.phaseAt(saturday, segment))
            assertEquals(SessionPhase.CLOSED, SessionCalendar.phaseAt(sunday, segment))
            assertFalse(SessionCalendar.isExtendedSessionOpen(saturday, segment))
        }
    }

    @Test
    fun `crypto has no phase to be outside of`() {
        val sunday = utcMillis(2026, 12, 13, 3, 0)
        assertEquals(SessionPhase.REGULAR, SessionCalendar.phaseAt(sunday, MarketSegment.CRYPTO))
        assertTrue(SessionCalendar.isMarketOpen(sunday, MarketSegment.CRYPTO))
        assertEquals(SessionPhase.REGULAR, SessionCalendar.phaseAt(sunday, null))
    }

    // ----------------------------------------------------------------- US extended hours

    private fun usPhase(y: Int, mo: Int, d: Int, h: Int, mi: Int): SessionPhase =
        SessionCalendar.phaseAt(nyMillis(y, mo, d, h, mi), MarketSegment.US_STOCK)

    @Test
    fun `US equities run pre-market from 04-00 and after-hours to 20-00 New York`() {
        // Thursday 2026-01-15, US standard time.
        assertEquals(SessionPhase.CLOSED, usPhase(2026, 1, 15, 3, 59))
        assertEquals(SessionPhase.PRE_OPEN, usPhase(2026, 1, 15, 4, 0))
        assertEquals(SessionPhase.PRE_OPEN, usPhase(2026, 1, 15, 9, 29))
        assertEquals(SessionPhase.REGULAR, usPhase(2026, 1, 15, 9, 30))
        assertEquals("16:00 is the last instant of the regular session", SessionPhase.REGULAR, usPhase(2026, 1, 15, 16, 0))
        assertEquals(SessionPhase.POST_CLOSE, usPhase(2026, 1, 15, 16, 1))
        assertEquals(SessionPhase.POST_CLOSE, usPhase(2026, 1, 15, 20, 0))
        assertEquals(SessionPhase.CLOSED, usPhase(2026, 1, 15, 20, 1))
    }

    @Test
    fun `US phases are read on the New York clock, so they do not drift with daylight saving`() {
        // 09:30 ET is the open in both halves of the year even though the two instants are an hour
        // apart in UTC: 13:30Z in July (EDT) and 14:30Z in January (EST).
        assertEquals(SessionPhase.REGULAR, usPhase(2026, 7, 15, 9, 30))
        assertEquals(SessionPhase.REGULAR, usPhase(2026, 1, 15, 9, 30))
        assertEquals(utcMillis(2026, 7, 15, 13, 30), nyMillis(2026, 7, 15, 9, 30))
        assertEquals(utcMillis(2026, 1, 15, 14, 30), nyMillis(2026, 1, 15, 9, 30))

        // A fixed-UTC check would get this wrong: 13:30Z in January is 08:30 ET, still pre-market.
        assertEquals(
            SessionPhase.PRE_OPEN,
            SessionCalendar.phaseAt(utcMillis(2026, 1, 15, 13, 30), MarketSegment.US_STOCK)
        )
    }

    @Test
    fun `the US after-hours tail crosses UTC midnight without becoming the next day's weekend`() {
        // Friday 2026-12-11 19:00 ET is Saturday 00:00Z, and 05:30 Saturday in IST. Evaluated in
        // New York it is still Friday, so it is after-hours rather than closed for the weekend.
        val fridayEvening = nyMillis(2026, 12, 11, 19, 0)
        assertEquals(utcMillis(2026, 12, 12, 0, 0), fridayEvening)
        assertEquals(SessionPhase.POST_CLOSE, SessionCalendar.phaseAt(fridayEvening, MarketSegment.US_STOCK))
        assertFalse(SessionCalendar.isWeekend(fridayEvening, MarketSegment.US_STOCK))
    }

    // ----------------------------------------------------------------- MCX evening close

    private fun mcxClose(atMillis: Long): LocalTime =
        SessionCalendar.sessionWindows(MarketSegment.MCX, atMillis).regularClose

    @Test
    fun `the MCX evening close follows the US daylight saving switch in both directions`() {
        // Spring forward: Sunday 2026-03-08. Friday before is US standard, Monday after is US DST.
        val fridayBeforeSpring = istMillis(2026, 3, 6, 23, 40)
        val mondayAfterSpring = istMillis(2026, 3, 9, 23, 40)
        assertEquals(LocalTime.of(23, 55), mcxClose(fridayBeforeSpring))
        assertEquals(LocalTime.of(23, 30), mcxClose(mondayAfterSpring))
        assertEquals(SessionPhase.REGULAR, SessionCalendar.phaseAt(fridayBeforeSpring, MarketSegment.MCX))
        assertEquals(SessionPhase.CLOSED, SessionCalendar.phaseAt(mondayAfterSpring, MarketSegment.MCX))

        // Fall back: Sunday 2026-11-01. Friday before is US DST, Monday after is US standard.
        val fridayBeforeFall = istMillis(2026, 10, 30, 23, 40)
        val mondayAfterFall = istMillis(2026, 11, 2, 23, 40)
        assertEquals(LocalTime.of(23, 30), mcxClose(fridayBeforeFall))
        assertEquals(LocalTime.of(23, 55), mcxClose(mondayAfterFall))
        assertEquals(SessionPhase.CLOSED, SessionCalendar.phaseAt(fridayBeforeFall, MarketSegment.MCX))
        assertEquals(SessionPhase.REGULAR, SessionCalendar.phaseAt(mondayAfterFall, MarketSegment.MCX))
    }

    @Test
    fun `the winter MCX session keeps its last twenty-five minutes`() {
        // This is the one behaviour isMarketOpen deliberately gained: outside US daylight saving the
        // book really does run past 23:30, and the old fixed bound discarded those bars.
        assertTrue(SessionCalendar.isMarketOpen(istMillis(2026, 11, 2, 23, 40), MarketSegment.MCX))
        assertTrue(SessionCalendar.isMarketOpen(istMillis(2026, 11, 2, 23, 55), MarketSegment.MCX))
        assertFalse(SessionCalendar.isMarketOpen(istMillis(2026, 11, 2, 23, 56), MarketSegment.MCX))
        // In the daylight-saving half of the year the old bound is the right one.
        assertFalse(SessionCalendar.isMarketOpen(istMillis(2026, 7, 15, 23, 40), MarketSegment.MCX))
        assertTrue(SessionCalendar.isMarketOpen(istMillis(2026, 7, 15, 23, 30), MarketSegment.MCX))
    }

    @Test
    fun `MCX has no modelled pre-open, so its extended open is its regular open`() {
        val at = istMillis(2026, 12, 7, 9, 0)
        assertEquals(LocalTime.of(9, 0), SessionCalendar.extendedOpen(MarketSegment.MCX, at))
        assertEquals(SessionCalendar.sessionOpen(MarketSegment.MCX), SessionCalendar.extendedOpen(MarketSegment.MCX, at))
        assertEquals(SessionPhase.CLOSED, SessionCalendar.phaseAt(istMillis(2026, 12, 7, 8, 50), MarketSegment.MCX))
    }

    // ----------------------------------------------------------------- the contracts that did not move

    @Test
    fun `sessionClose keeps meaning the regular close, whatever the extended boundaries are`() {
        assertEquals(LocalTime.of(15, 30), SessionCalendar.sessionClose(MarketSegment.NSE))
        assertEquals(LocalTime.of(16, 0), SessionCalendar.sessionClose(MarketSegment.US_STOCK))
        // Fixed year-round on purpose: it is the earlier of the two MCX closes, and everything
        // derived from it is an exit deadline.
        assertEquals(LocalTime.of(23, 30), SessionCalendar.sessionClose(MarketSegment.MCX))
        assertEquals(LocalTime.of(9, 15), SessionCalendar.sessionOpen(MarketSegment.NSE))
    }

    @Test
    fun `extended boundaries are reported separately from the regular ones`() {
        val december = istMillis(2026, 12, 7, 12, 0)
        assertEquals(LocalTime.of(9, 0), SessionCalendar.extendedOpen(MarketSegment.NSE, december))
        assertEquals(LocalTime.of(16, 0), SessionCalendar.extendedClose(MarketSegment.NSE, december))

        val usDay = nyMillis(2026, 1, 15, 12, 0)
        assertEquals(LocalTime.of(4, 0), SessionCalendar.extendedOpen(MarketSegment.US_STOCK, usDay))
        assertEquals(LocalTime.of(20, 0), SessionCalendar.extendedClose(MarketSegment.US_STOCK, usDay))
    }

    @Test
    fun `square-off times are unchanged by extended hours`() {
        // SessionTimes derives every exit deadline from sessionClose. If extended hours had widened
        // it, an NSE square-off would have moved from 15:15 to 15:45 and a US one to 19:45 ET —
        // both into a book a fraction of the depth the position was sized against.
        assertEquals(LocalTime.of(15, 15), SessionTimes.forSegment(MarketSegment.NSE).squareOff)
        assertEquals(LocalTime.of(14, 45), SessionTimes.forSegment(MarketSegment.NSE).entryCutoffOnExpiry)
        assertEquals(LocalTime.of(15, 45), SessionTimes.forSegment(MarketSegment.US_STOCK).squareOff)
        assertEquals(LocalTime.of(23, 15), SessionTimes.forSegment(MarketSegment.MCX).squareOff)
    }

    // ----------------------------------------------------------------- the scanner's reading of it

    @Test
    fun `a segment in an extended phase is reported but is not a segment the scanner works`() {
        // Monday 2026-12-07 15:45 IST: NSE and BSE are in their closing session, and in New York it
        // is 05:15 so US equities are in pre-market. MCX and FX are in their regular sessions.
        val at = istMillis(2026, 12, 7, 15, 45)

        val open = ScanSchedule.openSegments(at)
        assertFalse("NSE's closing session is not a session to scan", MarketSegment.NSE in open)
        assertFalse(MarketSegment.US_STOCK in open)
        assertTrue(MarketSegment.MCX in open)

        assertEquals(
            listOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.US_STOCK),
            ScanSchedule.extendedOnlySegments(at)
        )
        assertEquals(SessionPhase.PRE_OPEN, ScanSchedule.phases(at)[MarketSegment.US_STOCK])

        val label = requireNotNull(ScanSchedule.statusLabel(at))
        assertTrue("extended segments must not read as scanned: $label", label.startsWith("Scanning MCX"))
        assertTrue(label, label.contains("NSE post-close"))
        assertTrue(label, label.contains("US pre-open"))
    }

    @Test
    fun `nothing is reported as extended on a weekend`() {
        val saturday = istMillis(2026, 12, 12, 10, 0)
        assertEquals(emptyList<MarketSegment>(), ScanSchedule.openSegments(saturday))
        assertEquals(emptyList<MarketSegment>(), ScanSchedule.extendedOnlySegments(saturday))
        assertEquals(null, ScanSchedule.statusLabel(saturday))
    }
}
