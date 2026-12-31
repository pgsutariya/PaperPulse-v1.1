package com.example

import com.example.domain.model.MarketSegment
import com.example.domain.strategy.MicroSlEngine
import com.example.domain.strategy.MicroSlMarketInput
import com.example.domain.strategy.MicroSlSetup
import com.example.domain.strategy.MicroSlTradeStatus
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MicroSlUniversalTest {

    private val ist = MicroSlEngine.IST_ZONE
    private val sampleDate = LocalDate.of(2026, 12, 21)

    private fun atIst(hour: Int, minute: Int): ZonedDateTime =
        ZonedDateTime.of(sampleDate, LocalTime.of(hour, minute), ist)

    @Test
    fun niftyAndSensexKeepProductionSpecsAndWindows() {
        val nifty = MicroSlEngine.marketSpecFor("NIFTY")
        assertFalse(nifty.isShadow)
        assertTrue(nifty.isSupported)
        assertEquals(MarketSegment.NSE, nifty.segment)
        assertEquals(0.05, nifty.tickSize, 1e-6)
        assertEquals(LocalTime.of(9, 45), nifty.entryStart)
        assertEquals(LocalTime.of(14, 45), nifty.entryEnd)
        assertEquals(LocalTime.of(13, 30), nifty.maxPainStart)
        assertEquals(LocalTime.of(15, 15), nifty.squareOff)

        val sensex = MicroSlEngine.marketSpecFor("SENSEX")
        assertFalse(sensex.isShadow)
        assertTrue(sensex.isSupported)
        assertEquals(MarketSegment.BSE, sensex.segment)
        assertEquals(0.05, sensex.tickSize, 1e-6)
        assertEquals(100.0, sensex.strikeStep, 1e-6)
        assertEquals(LocalTime.of(15, 15), sensex.squareOff)
    }

    @Test
    fun shadowInstrumentsScaleToVolatilityTickSizeAndSessionHours() {
        val cases = listOf(
            Triple("BANKNIFTY", MarketSegment.NSE, 0.05),
            Triple("RELIANCE", MarketSegment.NSE, 0.05),
            Triple("CRUDEOIL", MarketSegment.MCX, 1.0),
            Triple("GOLD", MarketSegment.MCX, 1.0),
            Triple("USDINR", MarketSegment.NSE, 0.0025)
        )
        for ((sym, expectedSeg, expectedTick) in cases) {
            val spec = MicroSlEngine.marketSpecFor(sym)
            assertTrue("$sym should be shadow mode", spec.isShadow)
            assertTrue("$sym should be supported", spec.isSupported)
            assertEquals("$sym segment mismatch", expectedSeg, spec.segment)
            assertEquals("$sym tick mismatch", expectedTick, spec.tickSize, 1e-6)
        }

        // MCX allows evening entries up to 23:15 IST and squares off at 23:25 IST
        val crudeInp = MicroSlMarketInput(
            symbol = "CRUDEOIL",
            spot = 6_000.0,
            vix = 13.0,
            atr5m = 20.0,
            sigmaDay = 150.0,
            support = 5_700.0,
            resistance = 6_300.0,
            ivRvRatio = 0.85,
            ivRvVerdict = "CHEAP",
            score = 60.0,
            weightedBreadth = 0.8,
            move15m = 12.0
        )
        val crudeRes = MicroSlEngine.sync(emptyList(), crudeInp, atIst(19, 30))
        assertEquals(1, crudeRes.trades.size)
        val crudeTrade = crudeRes.trades.first()
        assertTrue(crudeTrade.isShadow)
        assertEquals("MCX", crudeTrade.marketLabel)
        assertEquals(1.0, crudeTrade.tickSize, 1e-6)
        assertEquals(0.0, crudeTrade.slPts % 1.0, 1e-6)

        val crudeSq = MicroSlEngine.sync(crudeRes.trades, crudeInp.copy(spot = 6_010.0), atIst(23, 25))
        assertEquals(MicroSlTradeStatus.CLOSED, crudeSq.trades.first().status)
        assertEquals("EOD_SQUAREOFF_MCX", crudeSq.trades.first().exitReason)

        // CDS preserves 0.0025 tick precision on entry & exit
        val cdsInp = MicroSlMarketInput(
            symbol = "USDINR",
            spot = 84.5025,
            vix = 10.0,
            atr5m = 0.05,
            sigmaDay = 0.35,
            support = 84.1000,
            resistance = 85.0000,
            ivRvRatio = 0.85,
            ivRvVerdict = "CHEAP",
            score = 55.0,
            weightedBreadth = 0.7,
            move15m = 0.04
        )
        val cdsRes = MicroSlEngine.sync(emptyList(), cdsInp, atIst(15, 30))
        assertEquals(1, cdsRes.trades.size)
        val cdsTrade = cdsRes.trades.first()
        assertTrue(cdsTrade.isShadow)
        assertEquals("CDS", cdsTrade.marketLabel)
        assertEquals(0.0025, cdsTrade.tickSize, 1e-6)
        assertEquals(4, cdsTrade.tickScale)
        assertEquals(1000, cdsTrade.lotSize)
        assertEquals(84.5025, cdsTrade.entrySpot, 1e-6)
    }

    @Test
    fun cryptoUsesShadowMode24x7AndNeverFakesZeroSpot() {
        val btcSpec = MicroSlEngine.marketSpecFor("BTCUSDT", spotHint = 95_000.0)
        assertTrue(btcSpec.isSupported)
        assertTrue(btcSpec.isShadow)
        assertEquals("CRYPTO", btcSpec.marketLabel)
        assertEquals(MarketSegment.CRYPTO, btcSpec.segment)
        assertEquals(0.01, btcSpec.tickSize, 1e-6)
        assertEquals(LocalTime.MAX, btcSpec.squareOff)

        // Zero spot must skip cleanly instead of fabricating a price
        val missingSpot = MicroSlEngine.sync(
            emptyList(),
            MicroSlMarketInput(symbol = "BTCUSDT", spot = 0.0, segment = MarketSegment.CRYPTO),
            atIst(3, 15)
        )
        assertTrue(missingSpot.trades.isEmpty())
        assertNotNull(missingSpot.skippedReason)

        // Live spot at 03:15 IST opens in shadow mode and stays open at 23:59 IST (no EOD square-off)
        val btcInp = MicroSlMarketInput(
            symbol = "BTCUSDT",
            spot = 95_000.0,
            vix = 13.0,
            atr5m = 250.0,
            sigmaDay = 2_500.0,
            support = 92_000.0,
            resistance = 98_000.0,
            ivRvRatio = 0.85,
            ivRvVerdict = "CHEAP",
            score = 60.0,
            weightedBreadth = 0.8,
            move15m = 180.0,
            segment = MarketSegment.CRYPTO
        )
        val opened = MicroSlEngine.sync(emptyList(), btcInp, atIst(3, 15))
        assertEquals(1, opened.trades.size)
        val trade = opened.trades.first()
        assertTrue(trade.isShadow)
        assertEquals("CRYPTO", trade.marketLabel)
        assertEquals(0.01, trade.tickSize, 1e-6)

        val stillOpen = MicroSlEngine.sync(
            opened.trades,
            btcInp.copy(spot = 95_020.0),
            atIst(3, 25)
        )
        assertEquals(MicroSlTradeStatus.OPEN, stillOpen.trades.first().status)
    }

    @Test
    fun postLossCooldownPreventsImmediateReentry() {
        val inp = MicroSlMarketInput(
            symbol = "NIFTY",
            spot = 24_500.0,
            vix = 13.0,
            atr5m = 40.0,
            sigmaDay = 250.0,
            support = 24_200.0,
            resistance = 24_900.0,
            ivRvRatio = 0.85,
            ivRvVerdict = "CHEAP",
            score = 60.0,
            weightedBreadth = 0.8,
            move15m = 20.0,
            lotSize = 65
        )
        val r0 = MicroSlEngine.sync(emptyList(), inp, atIst(10, 0))
        assertEquals(1, r0.trades.size)
        // Stop out at 10:02
        val stopped = MicroSlEngine.sync(
            r0.trades,
            inp.copy(spot = 24_470.0, barLow = 24_470.0, barHigh = 24_495.0),
            atIst(10, 2)
        )
        assertEquals(MicroSlTradeStatus.CLOSED, stopped.trades.first().status)
        assertTrue(stopped.trades.first().netR < 0.0)

        // 5 minutes later: blocked by 10m cooldown
        val blocked = MicroSlEngine.sync(stopped.trades, inp, atIst(10, 7))
        assertEquals(1, blocked.trades.size)
        assertTrue(blocked.skippedReason?.contains("cooldown", ignoreCase = true) == true)

        // 11 minutes later: allowed again
        val allowed = MicroSlEngine.sync(stopped.trades, inp, atIst(10, 13))
        assertEquals(2, allowed.trades.size)
    }

    @Test
    fun heatmapDivergenceAppliesOnlyToBasketIndices() {
        val base = MicroSlMarketInput(
            symbol = "BANKNIFTY",
            spot = 52_000.0,
            atr5m = 80.0,
            sigmaDay = 600.0,
            support = 51_000.0,
            resistance = 53_000.0,
            score = 10.0,
            heatmapOk = true,
            heatmapModelMove = 150.0,
            move15m = 20.0
        )
        for (idx in listOf("NIFTY", "SENSEX", "BANKNIFTY", "FINNIFTY", "BANKEX")) {
            val det = MicroSlEngine.detectSetup(LocalTime.of(11, 0), idx, base.copy(symbol = idx), 80.0)
            assertEquals("$idx should trigger Heatmap Divergence", MicroSlSetup.HEATMAP_DIVERGENCE, det?.setup)
        }
        for (nonBasket in listOf("RELIANCE", "CRUDEOIL", "USDINR")) {
            assertNull(
                "$nonBasket has no constituent basket and must not trigger Heatmap Divergence",
                MicroSlEngine.detectSetup(LocalTime.of(11, 0), nonBasket, base.copy(symbol = nonBasket), 80.0)
            )
        }
    }
}
