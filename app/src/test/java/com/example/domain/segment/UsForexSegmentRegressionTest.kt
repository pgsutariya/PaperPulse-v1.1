package com.example.domain.segment

import com.example.domain.analysis.SessionCalendar
import com.example.domain.engine.MarketClock
import com.example.domain.engine.RiskMath
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.ProductType
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Regression tests for the two segments that were bolted on after the INR-only design
 * (US_STOCK, FOREX) and were therefore falling through `when` branches written for NSE/BSE/MCX.
 */
class UsForexSegmentRegressionTest {

    private val ist: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun istMillis(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, ist).toInstant().toEpochMilli()

    // ---------------------------------------------------------------- square-off windows

    @Test
    fun `US intraday positions are not squared off during the India session`() {
        // 2026-11-18 is a Wednesday. 15:20 IST is the India square-off window — the US market
        // has not even opened yet (19:00 IST), so a US position must stay open.
        assertFalse(
            MarketClock.isIntradaySquareOffTime(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 11, 18, 15, 20)
            )
        )
        assertFalse(
            MarketClock.isIntradaySquareOffTime(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 11, 18, 22, 0)
            )
        )
    }

    @Test
    fun `US intraday square-off tracks the New York close through DST`() {
        // EST half of the year: 15:50 ET on Wed 18 Nov 2026 == 02:20 IST on Thu 19 Nov.
        assertTrue(
            MarketClock.isIntradaySquareOffTime(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 11, 19, 2, 20)
            )
        )
        // 14:50 ET (01:20 IST) is still mid-session — nothing may be squared off yet.
        assertFalse(
            MarketClock.isIntradaySquareOffTime(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 11, 19, 1, 20)
            )
        )
        // EDT half of the year: the same 15:50 ET is 01:20 IST, one hour earlier in IST terms.
        // A hard-coded IST window cannot satisfy both of these assertions.
        assertTrue(
            MarketClock.isIntradaySquareOffTime(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 7, 16, 1, 20)
            )
        )
        assertFalse(
            MarketClock.isIntradaySquareOffTime(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 7, 16, 2, 20)
            )
        )
    }

    @Test
    fun `US session open also tracks DST`() {
        // 09:30 ET == 20:00 IST in winter and 19:00 IST in summer.
        assertTrue(
            MarketClock.isMarketSessionOpen(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 11, 18, 20, 0)
            )
        )
        assertFalse(
            MarketClock.isMarketSessionOpen(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 11, 18, 19, 0)
            )
        )
        assertTrue(
            MarketClock.isMarketSessionOpen(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 7, 15, 19, 0)
            )
        )
    }

    @Test
    fun `FOREX squares off just before IST midnight and never at 1515`() {
        assertFalse(
            MarketClock.isIntradaySquareOffTime(
                MarketSegment.FOREX, InstrumentType.STOCK, istMillis(2026, 11, 18, 15, 20)
            )
        )
        assertTrue(
            MarketClock.isIntradaySquareOffTime(
                MarketSegment.FOREX, InstrumentType.STOCK, istMillis(2026, 11, 18, 23, 56)
            )
        )
    }

    @Test
    fun `India and MCX square-off windows are unchanged`() {
        assertTrue(MarketClock.isIntradaySquareOffTime(MarketSegment.NSE, istMillis(2026, 11, 18, 15, 20)))
        assertFalse(MarketClock.isIntradaySquareOffTime(MarketSegment.MCX, istMillis(2026, 11, 18, 15, 20)))
        assertTrue(MarketClock.isIntradaySquareOffTime(MarketSegment.MCX, istMillis(2026, 11, 18, 23, 20)))
        assertTrue(
            MarketClock.isIntradaySquareOffTime(
                MarketSegment.NSE, InstrumentType.OPTIONS, istMillis(2026, 11, 18, 15, 42)
            )
        )
    }

    @Test
    fun `square-off label agrees with the square-off window for every segment`() {
        // The label the order ticket shows must not contradict the engine. 15:15 IST may only be
        // advertised by the India equity and futures books.
        MarketSegment.entries.forEach { segment ->
            val label = MarketClock.intradaySquareOffLabel(segment, InstrumentType.STOCK)
            val squaresOffAtIndiaClose = MarketClock.isIntradaySquareOffTime(
                segment, InstrumentType.STOCK, istMillis(2026, 11, 18, 15, 20)
            )
            assertEquals(
                "$segment label='$label' disagrees with its square-off window",
                label.startsWith("15:15"),
                squaresOffAtIndiaClose
            )
        }
    }

    // ---------------------------------------------------------------- session windows

    @Test
    fun `the tail of Fridays US session after IST midnight is still open`() {
        // 2026-11-20 is a Friday: its US session runs 19:00 IST Fri -> 01:30 IST Sat.
        assertTrue(
            MarketClock.isMarketSessionOpen(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 11, 20, 20, 0)
            )
        )
        assertTrue(
            "Saturday 00:30 IST is still Friday's US session",
            MarketClock.isMarketSessionOpen(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 11, 21, 0, 30)
            )
        )
        // Saturday evening and Sunday are genuinely closed.
        assertFalse(
            MarketClock.isMarketSessionOpen(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 11, 21, 20, 0)
            )
        )
        assertFalse(
            "Monday 00:30 IST maps to Sunday in New York",
            MarketClock.isMarketSessionOpen(
                MarketSegment.US_STOCK, InstrumentType.STOCK, istMillis(2026, 11, 23, 0, 30)
            )
        )
    }

    @Test
    fun `FX week runs Monday morning to Saturday small hours`() {
        assertTrue(MarketClock.isMarketSessionOpen(MarketSegment.FOREX, nowMillis = istMillis(2026, 11, 18, 3, 0)))
        assertFalse(MarketClock.isMarketSessionOpen(MarketSegment.FOREX, nowMillis = istMillis(2026, 11, 22, 10, 0)))
        assertTrue(MarketClock.isMarketSessionOpen(MarketSegment.FOREX, nowMillis = istMillis(2026, 11, 21, 1, 0)))
        assertFalse(MarketClock.isMarketSessionOpen(MarketSegment.FOREX, nowMillis = istMillis(2026, 11, 23, 2, 0)))
    }

    // ---------------------------------------------------------------- candle bucketing

    @Test
    fun `one US session stays inside a single daily candle`() {
        val zone = SessionCalendar.zoneFor(MarketSegment.US_STOCK)
        assertEquals(ZoneId.of("America/New_York"), zone)

        // 09:30 ET open and 15:59 ET close of the same US session, expressed in IST.
        val openIst = istMillis(2026, 11, 18, 20, 0)   // 09:30 ET Wed
        val closeIst = istMillis(2026, 11, 19, 2, 29)  // 15:59 ET Wed (= Thu 02:29 IST)

        assertEquals(
            "A US session must not be split across two D1 bars",
            SessionCalendar.bucketStart(Timeframe.D1, openIst, MarketSegment.US_STOCK),
            SessionCalendar.bucketStart(Timeframe.D1, closeIst, MarketSegment.US_STOCK)
        )
        assertEquals(
            SessionCalendar.sessionDayKey(openIst, MarketSegment.US_STOCK),
            SessionCalendar.sessionDayKey(closeIst, MarketSegment.US_STOCK)
        )
        // India bars are untouched: an IST day still bounds the NSE session.
        assertEquals(
            SessionCalendar.bucketStart(Timeframe.D1, istMillis(2026, 11, 18, 9, 20), MarketSegment.NSE),
            SessionCalendar.bucketStart(Timeframe.D1, istMillis(2026, 11, 18, 15, 25), MarketSegment.NSE)
        )
    }

    @Test
    fun `US session weekend detection uses New York time`() {
        assertFalse(
            "Saturday 09:00 IST is Friday 22:30 ET, still inside Friday's US week",
            SessionCalendar.isWeekend(istMillis(2026, 11, 21, 9, 0), MarketSegment.US_STOCK)
        )
        assertTrue(SessionCalendar.isWeekend(istMillis(2026, 11, 22, 20, 0), MarketSegment.US_STOCK))
    }

    // ---------------------------------------------------------------- money

    @Test
    fun `USD books are the three dollar-quoted segments`() {
        assertTrue(MarketSegment.CRYPTO.isUsdDenominated)
        assertTrue(MarketSegment.US_STOCK.isUsdDenominated)
        assertTrue(MarketSegment.FOREX.isUsdDenominated)
        assertFalse(MarketSegment.NSE.isUsdDenominated)
        assertFalse(MarketSegment.BSE.isUsdDenominated)
        assertFalse(MarketSegment.MCX.isUsdDenominated)

        assertTrue(MarketSegment.NSE.isIndianExchange)
        assertTrue(MarketSegment.MCX.isIndianExchange)
        assertFalse(MarketSegment.US_STOCK.isIndianExchange)
        assertFalse(MarketSegment.FOREX.isIndianExchange)

        // Every USD segment advertises "$" and every INR segment "₹".
        MarketSegment.entries.forEach { segment ->
            assertEquals(segment.name, if (segment.isUsdDenominated) "\$" else "₹", segment.currencySymbol)
        }
    }

    @Test
    fun `US and FX amounts are rendered in dollars not rupees`() {
        val amount = BigDecimal("1250.50")
        MarketSegment.entries.forEach { segment ->
            val rendered = RiskMath.formatCurrency(amount, segment)
            assertTrue(
                "$segment rendered as $rendered",
                rendered.startsWith(segment.currencySymbol)
            )
        }
        assertEquals("\$1,250.50", RiskMath.formatCurrency(amount, MarketSegment.US_STOCK))
        assertEquals("\$1,250.50", RiskMath.formatCurrency(amount, MarketSegment.FOREX))
    }

    @Test
    fun `US and FX orders are not charged the Indian statutory stack`() {
        val turnover = BigDecimal("100000.00")
        listOf(MarketSegment.US_STOCK, MarketSegment.FOREX, MarketSegment.CRYPTO).forEach { segment ->
            val charges = RiskMath.calculateOrderCharges(
                segment = segment,
                instrumentType = InstrumentType.STOCK,
                productType = ProductType.INTRADAY,
                side = OrderSide.SELL,
                turnover = turnover
            )
            assertEquals("$segment must not pay STT/CTT", BigDecimal.ZERO, charges.sttCtt)
            assertEquals("$segment must not pay SEBI turnover fees", BigDecimal.ZERO, charges.sebiCharges)
            assertEquals("$segment must not pay Indian stamp duty", BigDecimal.ZERO, charges.stampDuty)
            assertEquals("$segment must not pay Indian GST", BigDecimal.ZERO, charges.gst)
            assertTrue("$segment still pays a commission", charges.brokerage > BigDecimal.ZERO)
        }

        // NSE intraday keeps its full itemized statutory stack.
        val nse = RiskMath.calculateOrderCharges(
            segment = MarketSegment.NSE,
            instrumentType = InstrumentType.STOCK,
            productType = ProductType.INTRADAY,
            side = OrderSide.SELL,
            turnover = turnover
        )
        assertTrue(nse.sttCtt > BigDecimal.ZERO)
        assertTrue(nse.gst > BigDecimal.ZERO)
    }
}
