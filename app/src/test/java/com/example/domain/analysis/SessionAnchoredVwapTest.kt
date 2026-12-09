package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Session anchoring for the two VWAP readers that compute their own rather than going through the
 * evaluators' shared cache: [DataDrivenTradingEngine] and the Pullback Sniper analyzer.
 *
 * Both used to take the last 60 bars. Both now take [SessionCalendar.currentSessionBars], so that
 * helper is tested directly here, and the engine is tested end to end. The sniper is covered
 * through the helper rather than end to end: it only reports a VWAP when a full pullback setup
 * fires, and its existing fixture is a single session, where the old and new windows coincide.
 */
class SessionAnchoredVwapTest {

    private fun bar(at: Instant, close: Double, volume: Double) =
        Candle(at, open = close - 0.5, high = close + 1.0, low = close - 1.0, close = close, volume = volume)

    /** 25 M15 bars on Monday around 100, then 10 on Tuesday around 140 (NSE hours, 03:45 UTC open). */
    private fun twoSessions(): List<Candle> {
        val monday = Instant.parse("2026-05-04T03:45:00Z")
        val tuesday = Instant.parse("2026-05-05T03:45:00Z")
        val day1 = (0 until 25).map { bar(monday.plusSeconds(it * 900L), 100.0 + (it % 3), 1_000.0) }
        val day2 = (0 until 10).map { bar(tuesday.plusSeconds(it * 900L), 140.0 + it, 500.0 + it * 50.0) }
        return day1 + day2
    }

    @Test
    fun `currentSessionBars keeps only the trailing session`() {
        val bars = twoSessions()
        val session = SessionCalendar.currentSessionBars(bars, MarketSegment.NSE)
        assertEquals(10, session.size)
        assertEquals(bars[25], session.first())
        assertEquals(bars.last(), session.last())
    }

    @Test
    fun `currentSessionBars returns everything when there is only one session, and nothing for nothing`() {
        val oneDay = twoSessions().takeLast(10)
        assertEquals(oneDay, SessionCalendar.currentSessionBars(oneDay, MarketSegment.NSE))
        assertTrue(SessionCalendar.currentSessionBars(emptyList(), MarketSegment.NSE).isEmpty())
    }

    @Test
    fun `a null segment still splits Indian sessions correctly`() {
        // The backtester and the older tests call these analyzers without a segment, which keys
        // days in UTC. NSE's 09:15-15:30 IST is 03:45-10:00 UTC — one UTC day — so it splits the
        // same way the NSE zone does.
        val bars = twoSessions()
        assertEquals(
            SessionCalendar.currentSessionBars(bars, MarketSegment.NSE),
            SessionCalendar.currentSessionBars(bars, null)
        )
    }

    @Test
    fun `the data-driven engine measures deviation from the current session VWAP`() {
        val bars = twoSessions()
        val snap = DataDrivenTradingEngine.analyze(bars, MarketSegment.NSE)!!

        val tuesday = bars.takeLast(10)
        val sessionVwap = TechnicalIndicators.vwap(tuesday).last()!!
        val expected = (bars.last().close - sessionVwap) / sessionVwap * 100.0
        assertEquals(expected, snap.vwapDeviationPct, 1e-9)

        // The 60-bar window would have read Tuesday's close as roughly 30% above "VWAP", since it
        // averaged in Monday at ~100. Session-anchored it is a few percent.
        val rollingVwap = TechnicalIndicators.vwap(bars.takeLast(60)).last()!!
        val rollingDeviation = (bars.last().close - rollingVwap) / rollingVwap * 100.0
        assertTrue("rolling deviation $rollingDeviation should be large", rollingDeviation > 25.0)
        assertTrue("session deviation ${snap.vwapDeviationPct} should be small", snap.vwapDeviationPct < 5.0)
    }
}
