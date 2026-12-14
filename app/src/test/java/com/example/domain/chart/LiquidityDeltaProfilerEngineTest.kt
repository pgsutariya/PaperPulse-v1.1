package com.example.domain.chart

import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

class LiquidityDeltaProfilerEngineTest {

    private val istZone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun istEpochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, istZone).toInstant().toEpochMilli()

    private fun utcEpochMs(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun `detects all five universal market classes and resolves auto style and HTF`() {
        assertEquals(
            LiquidityProfilerMarket.INDIA_INDEX,
            LiquidityDeltaProfilerEngine.detectMarketClass("NIFTY", MarketSegment.NSE, InstrumentType.STOCK)
        )
        assertEquals(
            LiquidityProfilerMarket.INDIA_STOCK,
            LiquidityDeltaProfilerEngine.detectMarketClass("RELIANCE", MarketSegment.NSE, InstrumentType.STOCK)
        )
        assertEquals(
            LiquidityProfilerMarket.MCX_COMMODITY,
            LiquidityDeltaProfilerEngine.detectMarketClass("CRUDEOIL", MarketSegment.MCX, InstrumentType.FUTURES)
        )
        assertEquals(
            LiquidityProfilerMarket.CRYPTO,
            LiquidityDeltaProfilerEngine.detectMarketClass("BTCUSDT", MarketSegment.CRYPTO, InstrumentType.STOCK)
        )
        assertEquals(
            LiquidityProfilerMarket.FOREX,
            LiquidityDeltaProfilerEngine.detectMarketClass("EURUSD", MarketSegment.FOREX, InstrumentType.STOCK)
        )

        assertEquals(Timeframe.H1, LiquidityDeltaProfilerEngine.resolveHtfTimeframe(Timeframe.M5, LiquidityHtfOption.AUTO))
        assertEquals(Timeframe.H4, LiquidityDeltaProfilerEngine.resolveHtfTimeframe(Timeframe.M15, LiquidityHtfOption.AUTO))
        assertEquals(Timeframe.D1, LiquidityDeltaProfilerEngine.resolveHtfTimeframe(Timeframe.H4, LiquidityHtfOption.AUTO))
        assertEquals(Timeframe.M15, LiquidityDeltaProfilerEngine.resolveHtfTimeframe(Timeframe.M5, LiquidityHtfOption.M15))
    }

    @Test
    fun `contract spec lot sizes strike steps and option strike offset match Pine Script v6`() {
        val bnf = LiquidityDeltaProfilerEngine.detectContractSpec("BANKNIFTY", LiquidityProfilerMarket.INDIA_INDEX)
        assertEquals("BANKNIFTY", bnf.baseSymbol)
        assertEquals(30, bnf.autoLotSize)
        assertEquals(100, bnf.strikeStep)

        val nifty = LiquidityDeltaProfilerEngine.detectContractSpec("NIFTY50", LiquidityProfilerMarket.INDIA_INDEX)
        assertEquals(75, nifty.autoLotSize)
        assertEquals(50, nifty.strikeStep)

        val ng = LiquidityDeltaProfilerEngine.detectContractSpec("NATURALGAS", LiquidityProfilerMarket.MCX_COMMODITY)
        assertEquals(1250, ng.autoLotSize)
        assertEquals(5, ng.strikeStep)

        val fx = LiquidityDeltaProfilerEngine.detectContractSpec("EURUSD", LiquidityProfilerMarket.FOREX)
        assertEquals(100_000, fx.autoLotSize)

        // Strike offset: 0 = ATM, -1 = ITM, +1 = OTM
        assertEquals(24100, LiquidityDeltaProfilerEngine.calculateOptionStrike(24088.0, 50, 0, isCall = true))
        assertEquals(24050, LiquidityDeltaProfilerEngine.calculateOptionStrike(24088.0, 50, -1, isCall = true))
        assertEquals(24150, LiquidityDeltaProfilerEngine.calculateOptionStrike(24088.0, 50, +1, isCall = true))
        // For PE, +1 OTM is lower strike, -1 ITM is higher strike
        assertEquals(24050, LiquidityDeltaProfilerEngine.calculateOptionStrike(24088.0, 50, +1, isCall = false))
        assertEquals(24150, LiquidityDeltaProfilerEngine.calculateOptionStrike(24088.0, 50, -1, isCall = false))
    }

    @Test
    fun `smart session and killzone filters enforce India IST MCX IST Forex UTC and Crypto 24x7`() {
        val cfg = LiquidityDeltaProfilerConfig(useSessionFilter = true)

        assertFalse(
            LiquidityDeltaProfilerEngine.isSessionAllowed(
                istEpochMs(2026, 6, 10, 12, 15),
                LiquidityProfilerMarket.INDIA_INDEX,
                LiquidityProfilerStyle.SCALP_SNIPER,
                cfg
            )
        )
        assertTrue(
            LiquidityDeltaProfilerEngine.isSessionAllowed(
                istEpochMs(2026, 6, 10, 14, 0),
                LiquidityProfilerMarket.INDIA_INDEX,
                LiquidityProfilerStyle.SCALP_SNIPER,
                cfg
            )
        )
        assertTrue(
            LiquidityDeltaProfilerEngine.isSessionAllowed(
                istEpochMs(2026, 6, 10, 20, 30),
                LiquidityProfilerMarket.MCX_COMMODITY,
                LiquidityProfilerStyle.SCALP_SNIPER,
                cfg
            )
        )
        // Forex London-NY killzone: 07:00-17:00 UTC
        assertFalse(
            LiquidityDeltaProfilerEngine.isSessionAllowed(
                utcEpochMs(2026, 6, 10, 3, 30),
                LiquidityProfilerMarket.FOREX,
                LiquidityProfilerStyle.SCALP_SNIPER,
                cfg
            )
        )
        assertTrue(
            LiquidityDeltaProfilerEngine.isSessionAllowed(
                utcEpochMs(2026, 6, 10, 13, 30),
                LiquidityProfilerMarket.FOREX,
                LiquidityProfilerStyle.SCALP_SNIPER,
                cfg
            )
        )
        // Crypto 24/7 even on Saturday
        assertTrue(
            LiquidityDeltaProfilerEngine.isSessionAllowed(
                utcEpochMs(2026, 6, 13, 2, 0),
                LiquidityProfilerMarket.CRYPTO,
                LiquidityProfilerStyle.SCALP_SNIPER,
                cfg
            )
        )
    }

    @Test
    fun `detects HTF BSL confluence tags BUY PE REJ+HTF locks BE SL and enforces htfOnly filter`() {
        val startMs = istEpochMs(2026, 6, 10, 9, 25)
        val stepMs = 5 * 60_000L

        // Build 1H HTF candles prior to 09:25 IST so a clear HTF BSL zone (top=24125, bot=24085) is confirmed before our LTF sweep
        val htfStartMs = startMs - 20 * 3_600_000L
        val htfCandles = (0 until 19).map { k ->
            val ts = Instant.ofEpochMilli(htfStartMs + k * 3_600_000L)
            if (k == 8) {
                Candle(ts, 24060.0, 24125.0, 24050.0, 24085.0, 25_000.0)
            } else {
                val base = 24020.0 + (if (k < 8) k * 3.0 else (16 - k) * 2.0)
                Candle(ts, base, base + 12.0, base - 10.0, base + 4.0, 18_000.0)
            }
        }

        val candles = mutableListOf<Candle>()
        fun addBar(i: Int, o: Double, h: Double, l: Double, c: Double, v: Double = 1_000.0) {
            candles += Candle(
                timestamp = Instant.ofEpochMilli(startMs + i * stepMs),
                open = o,
                high = h,
                low = l,
                close = c,
                volume = v
            )
        }

        for (i in 0..5) {
            val base = 24000.0 + i * 8.0
            addBar(i, base, base + 6.0, base - 4.0, base + 4.0, 1_000.0)
        }
        // Bar 6: LTF Pivot High BSL overlapping HTF BSL zone (top=24120, bot=24080)
        addBar(6, 24060.0, 24120.0, 24050.0, 24080.0, 1_200.0)
        for (i in 7..12) {
            val base = 24065.0 - (i - 7) * 5.0
            addBar(i, base, base + 6.0, base - 6.0, base - 2.0, 1_000.0)
        }
        addBar(13, 24055.0, 24075.0, 24050.0, 24072.0, 1_000.0)
        // Bar 14: Bearish sweep rejection inside both LTF BSL & HTF 1H BSL
        addBar(14, 24095.0, 24126.0, 24070.0, 24074.0, 900.0)
        // Bar 15: Drops through TP1 (triggering BE SL lock)
        addBar(15, 24074.0, 24076.0, 23980.0, 24000.0, 1_100.0)
        addBar(16, 24000.0, 24045.0, 23995.0, 24015.0, 1_000.0)

        val result = LiquidityDeltaProfilerEngine.evaluate(
            symbol = "NIFTY",
            candles = candles,
            timeframe = Timeframe.M5,
            segment = MarketSegment.NSE,
            instrumentType = InstrumentType.STOCK,
            htfCandles = htfCandles,
            config = LiquidityDeltaProfilerConfig(
                showHtf = true,
                htfOnly = true,
                htfSwingLen = 6,
                riskCapital = 5_000.0,
                optionDelta = 0.50,
                autoTrailBe = true
            )
        )

        assertEquals(LiquidityProfilerMarket.INDIA_INDEX, result.dashboard.activeMarket)
        assertEquals("1H", result.dashboard.activeHtfLabel)
        assertTrue("Expected active HTF BSL zone", result.htfBslZones.isNotEmpty())
        assertEquals("HTF 1H BSL", result.htfBslZones.first().labelText)

        assertTrue("A+ HTF confluent sweep should pass htfOnly=true", result.signals.isNotEmpty())
        val sig = result.signals.first()
        assertEquals(SignalDirection.SHORT, sig.direction)
        assertTrue(sig.isHtfConfluent)
        assertEquals("BUY PE [REJ+HTF]", sig.tagText)

        val levels = result.activeTradeLevels
        assertNotNull(levels)
        assertTrue("BE SL should lock at Entry on TP1 hit", levels!!.isBeLocked)
        assertEquals(levels.entry, levels.currentSl, 0.0001)
        // India Index auto-RR: 1.0 / 1.85 / 2.75
        assertEquals(1.0, levels.tp1Mult, 0.001)
        assertEquals(1.85, levels.tp2Mult, 0.001)
        assertEquals(2.75, levels.tp3Mult, 0.001)

        assertTrue(result.dashboard.targetInstrumentText.startsWith("NIFTY "))
        assertTrue(result.dashboard.targetInstrumentText.endsWith(" PE"))
        assertTrue(result.dashboard.recommendedSizeText.contains("Lots"))
        assertEquals("₹", result.dashboard.currencySymbol)
    }

    @Test
    fun `crypto and forex use dollar risk budget universal sizing and LONG SHORT labels`() {
        val startMs = utcEpochMs(2026, 6, 10, 10, 0)
        val cryptoCandles = (0 until 25).map { i ->
            val p = 68_000.0 + i * 50.0
            Candle(Instant.ofEpochMilli(startMs + i * 300_000L), p, p + 120.0, p - 80.0, p + 40.0, 250.0)
        }
        val cryptoRes = LiquidityDeltaProfilerEngine.evaluate(
            symbol = "BTCUSDT",
            candles = cryptoCandles,
            timeframe = Timeframe.M5,
            segment = MarketSegment.CRYPTO,
            instrumentType = InstrumentType.STOCK,
            config = LiquidityDeltaProfilerConfig(riskCapital = 1_000.0)
        )
        assertEquals(LiquidityProfilerMarket.CRYPTO, cryptoRes.dashboard.activeMarket)
        assertEquals("$", cryptoRes.dashboard.currencySymbol)
        assertEquals("BTCUSDT PERP / SPOT", cryptoRes.dashboard.targetInstrumentText)
        assertTrue(cryptoRes.dashboard.recommendedSizeText.contains("Units"))
        assertEquals(72, cryptoRes.dashboard.effectiveMinHealth)
        assertEquals(1.20, cryptoRes.dashboard.effectiveTp1Mult, 0.001)
        assertEquals(2.25, cryptoRes.dashboard.effectiveTp2Mult, 0.001)
        assertEquals(3.25, cryptoRes.dashboard.effectiveTp3Mult, 0.001)

        // Zero-volume Forex test (verifies range-based synthetic volume fallback & FX Lots sizing)
        val fxCandles = (0 until 25).map { i ->
            val p = 1.0850 + i * 0.0002
            Candle(Instant.ofEpochMilli(startMs + i * 300_000L), p, p + 0.0006, p - 0.0004, p + 0.0001, 0.0)
        }
        val fxRes = LiquidityDeltaProfilerEngine.evaluate(
            symbol = "EURUSD",
            candles = fxCandles,
            timeframe = Timeframe.M5,
            segment = MarketSegment.FOREX,
            instrumentType = InstrumentType.STOCK,
            config = LiquidityDeltaProfilerConfig(riskCapital = 500.0)
        )
        assertEquals(LiquidityProfilerMarket.FOREX, fxRes.dashboard.activeMarket)
        assertEquals("$", fxRes.dashboard.currencySymbol)
        assertEquals("EURUSD FX", fxRes.dashboard.targetInstrumentText)
        assertTrue(fxRes.dashboard.recommendedSizeText.contains("FX Lots"))
        assertTrue(fxRes.dashboard.sessionAllowed)
    }
}
