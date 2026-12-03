package com.example.domain.orderflow

import com.example.domain.depth.DepthCapability
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.ZonedDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class OrderflowSuiteUnitTest {

    @Test
    fun footprintAggregator_knownAggressorTrades_computesExactBidAskDeltaAndPoc() {
        val baseTs = Instant.parse("2026-05-04T04:00:00Z").toEpochMilli()
        val trades = listOf(
            OrderflowTradeEvent("BTCUSDT", BigDecimal("65000.00"), 2.0, AggressorSide.BUY, baseTs + 1_000),
            OrderflowTradeEvent("BTCUSDT", BigDecimal("65000.00"), 1.0, AggressorSide.SELL, baseTs + 2_000),
            OrderflowTradeEvent("BTCUSDT", BigDecimal("65010.00"), 5.0, AggressorSide.BUY, baseTs + 3_000),
            OrderflowTradeEvent("BTCUSDT", BigDecimal("65010.00"), 0.5, AggressorSide.SELL, baseTs + 4_000)
        )

        val bars = FootprintAggregator.aggregateTrades(
            trades = trades,
            timeframe = Timeframe.M5,
            priceStep = BigDecimal("10"),
            segment = MarketSegment.CRYPTO
        )

        assertEquals(1, bars.size)
        val bar = bars.single()
        assertFalse("Known BUY/SELL trades must not be marked estimated", bar.isAggressorEstimated)
        assertEquals(7.0, bar.totalAskVolume, 1e-6)
        assertEquals(1.5, bar.totalBidVolume, 1e-6)
        assertEquals(5.5, bar.delta, 1e-6)
        assertEquals(5.5, bar.cumulativeDelta, 1e-6)
        assertEquals(0, BigDecimal("65010").compareTo(bar.pocPrice))
        assertEquals(5.0, bar.askVolumeByPrice[BigDecimal("65010")] ?: 0.0, 1e-6)
        assertEquals(1.0, bar.bidVolumeByPrice[BigDecimal("65000")] ?: 0.0, 1e-6)
    }

    @Test
    fun footprintAggregator_unknownAggressor_splitsEvenlyAndFlagsEstimated() {
        val baseTs = Instant.parse("2026-05-04T04:00:00Z").toEpochMilli()
        val trades = listOf(
            OrderflowTradeEvent("RELIANCE", BigDecimal("2950.00"), 100.0, AggressorSide.UNKNOWN, baseTs + 1_000),
            OrderflowTradeEvent("RELIANCE", BigDecimal("2950.00"), 40.0, AggressorSide.UNKNOWN, baseTs + 2_000)
        )

        val bars = FootprintAggregator.aggregateTrades(
            trades = trades,
            timeframe = Timeframe.M5,
            priceStep = BigDecimal("1"),
            segment = MarketSegment.NSE
        )

        assertEquals(1, bars.size)
        val bar = bars.single()
        assertTrue("Unknown aggressor trades MUST mark isAggressorEstimated = true", bar.isAggressorEstimated)
        assertEquals(70.0, bar.totalBidVolume, 1e-6)
        assertEquals(70.0, bar.totalAskVolume, 1e-6)
        assertEquals(0.0, bar.delta, 1e-6)
    }

    @Test
    fun footprintAggregator_streamingFlowAndCandleFallback_emitConsistentBars() = runBlocking {
        val baseTs = Instant.parse("2026-05-04T04:00:00Z").toEpochMilli()
        val stream = flowOf(
            OrderflowTradeEvent("ETHUSDT", BigDecimal("3200.0"), 3.0, AggressorSide.BUY, baseTs + 1_000),
            OrderflowTradeEvent("ETHUSDT", BigDecimal("3200.0"), 1.0, AggressorSide.SELL, baseTs + 2_000)
        )

        val emissions = FootprintAggregator.aggregateStream(
            trades = stream,
            timeframe = Timeframe.M1,
            priceStep = BigDecimal("1"),
            segment = MarketSegment.CRYPTO
        ).toList()

        assertEquals(2, emissions.size)
        assertEquals(3.0, emissions[0].single().delta, 1e-6)
        assertEquals(2.0, emissions[1].single().delta, 1e-6)

        val estimatedCandle = Candle(
            timestamp = Instant.ofEpochMilli(baseTs),
            open = 100.0,
            high = 104.0,
            low = 100.0,
            close = 103.0,
            volume = 200.0,
            delta = null
        )
        val exactCandle = Candle(
            timestamp = Instant.ofEpochMilli(baseTs + 300_000L),
            open = 103.0,
            high = 105.0,
            low = 102.0,
            close = 104.0,
            volume = 100.0,
            delta = 40.0
        )

        val fromCandles = FootprintAggregator.aggregateFromCandles(
            candles = listOf(estimatedCandle, exactCandle),
            priceStep = BigDecimal("1"),
            segment = MarketSegment.NSE
        )

        assertEquals(2, fromCandles.size)
        assertTrue(fromCandles[0].isAggressorEstimated)
        assertEquals(0.0, fromCandles[0].delta, 1e-6)
        assertFalse(fromCandles[1].isAggressorEstimated)
        assertEquals(40.0, fromCandles[1].delta, 1e-6)
    }

    @Test
    fun orderflowDeltaEngine_resetsCvdAtExchangeSessionStart() {
        val ist = ZoneId.of("Asia/Kolkata")
        val day1Bar1 = ZonedDateTime.of(2026, 5, 4, 9, 15, 0, 0, ist).toInstant()
        val day1Bar2 = ZonedDateTime.of(2026, 5, 4, 9, 20, 0, 0, ist).toInstant()
        val day2Bar1 = ZonedDateTime.of(2026, 5, 5, 9, 15, 0, 0, ist).toInstant()
        val day2Bar2 = ZonedDateTime.of(2026, 5, 5, 9, 20, 0, 0, ist).toInstant()

        val candles = listOf(
            Candle(day1Bar1, 100.0, 102.0, 99.0, 101.0, 500.0, delta = 120.0),
            Candle(day1Bar2, 101.0, 103.0, 100.0, 102.0, 400.0, delta = 80.0),
            Candle(day2Bar1, 102.0, 103.0, 100.0, 101.0, 300.0, delta = -50.0),
            Candle(day2Bar2, 101.0, 104.0, 101.0, 103.0, 600.0, delta = 90.0)
        )

        val points = OrderflowDeltaEngine.computeFromCandles(candles, MarketSegment.NSE)
        assertEquals(4, points.size)
        assertTrue(points[0].sessionReset)
        assertEquals(120.0, points[0].cvd, 1e-6)
        assertFalse(points[1].sessionReset)
        assertEquals(200.0, points[1].cvd, 1e-6)
        // Day 2 must reset CVD before adding -50
        assertTrue("CVD must reset at new NSE session start", points[2].sessionReset)
        assertEquals(-50.0, points[2].cvd, 1e-6)
        assertFalse(points[3].sessionReset)
        assertEquals(40.0, points[3].cvd, 1e-6)

        // Crypto resets at UTC midnight
        val utcDay1 = ZonedDateTime.of(2026, 5, 4, 23, 55, 0, 0, ZoneOffset.UTC).toInstant()
        val utcDay2 = ZonedDateTime.of(2026, 5, 5, 0, 0, 0, 0, ZoneOffset.UTC).toInstant()
        val cryptoPoints = OrderflowDeltaEngine.computeFromCandles(
            listOf(
                Candle(utcDay1, 60000.0, 60100.0, 59900.0, 60050.0, 10.0, delta = 6.0),
                Candle(utcDay2, 60050.0, 60150.0, 60000.0, 60100.0, 12.0, delta = 3.0)
            ),
            MarketSegment.CRYPTO
        )
        assertTrue("Crypto CVD must reset at UTC midnight", cryptoPoints[1].sessionReset)
        assertEquals(3.0, cryptoPoints[1].cvd, 1e-6)
    }

    @Test
    fun profileCalculator_volumeProfileAndMarketProfileTpo_computePocAndValueArea() {
        val base = Instant.parse("2026-05-04T03:45:00Z")
        // Cluster heavy volume & multiple 30-min brackets around 105..107
        val candles = listOf(
            Candle(base, 100.0, 104.0, 100.0, 103.0, 100.0),
            Candle(base.plusSeconds(1_800), 104.0, 107.0, 104.5, 106.5, 1200.0),
            Candle(base.plusSeconds(3_600), 106.5, 107.5, 104.8, 105.5, 1400.0),
            Candle(base.plusSeconds(5_400), 105.5, 107.2, 105.0, 106.0, 1100.0),
            Candle(base.plusSeconds(7_200), 106.0, 110.0, 106.5, 109.5, 150.0)
        )

        val vp = ProfileCalculator.computeVolumeProfile(candles, binCount = 10)
        assertEquals(10, vp.bins.size)
        assertNotNull(vp.pocPrice)
        assertNotNull(vp.valueAreaHigh)
        assertNotNull(vp.valueAreaLow)
        assertTrue("POC must sit inside heavy-volume zone (104..108)", vp.pocPrice!!.toDouble() in 104.0..108.0)
        assertTrue(vp.valueAreaHigh!! >= vp.pocPrice!!)
        assertTrue(vp.valueAreaLow!! <= vp.pocPrice!!)
        assertEquals(3950.0, vp.totalVolume, 1e-6)

        val tpo = ProfileCalculator.computeMarketProfileTpo(candles, rowCount = 10)
        assertEquals(5, tpo.bracketCount)
        assertNotNull(tpo.pocPrice)
        val allLetters = tpo.rows.joinToString("") { it.letters }
        assertTrue("30-min TPO brackets must include letters A..E", listOf('A', 'B', 'C', 'D', 'E').all { it in allLetters })
        assertTrue("TPO POC should sit in the 104..108 multi-bracket cluster", tpo.pocPrice!!.toDouble() in 104.0..108.0)
        assertTrue(tpo.valueAreaHigh!! >= tpo.pocPrice!!)
        assertTrue(tpo.valueAreaLow!! <= tpo.pocPrice!!)
    }

    @Test
    fun powerTradesDetector_requiresBothVolume3xAvg20AndRange2xAtr() {
        val start = Instant.parse("2026-05-04T04:00:00Z")
        val candles = mutableListOf<Candle>()
        // 22 baseline bars: range = 2.0, volume = 100.0
        for (i in 0 until 22) {
            candles += Candle(
                timestamp = start.plusSeconds(i * 300L),
                open = 100.0,
                high = 101.0,
                low = 99.0,
                close = 100.5,
                volume = 100.0
            )
        }
        // Index 22: high volume (400 = 4x) but normal range (2.0 = 1x ATR) -> MUST NOT trigger
        candles += Candle(
            timestamp = start.plusSeconds(22 * 300L),
            open = 100.0,
            high = 101.0,
            low = 99.0,
            close = 100.8,
            volume = 400.0
        )
        // Index 23: wide range (6.0 = 3x ATR) but normal volume (120 < 3x) -> MUST NOT trigger
        candles += Candle(
            timestamp = start.plusSeconds(23 * 300L),
            open = 100.0,
            high = 105.0,
            low = 99.0,
            close = 104.5,
            volume = 120.0
        )
        // Index 24: BOTH volume > 3x avg20 (500 vs ~116) AND range > 2x ATR (8.0 vs ~2.3) -> MUST trigger
        candles += Candle(
            timestamp = start.plusSeconds(24 * 300L),
            open = 104.0,
            high = 111.0,
            low = 103.0,
            close = 110.5,
            volume = 500.0
        )

        val powerBars = PowerTradesDetector.detect(candles)
        assertEquals(1, powerBars.size)
        val detected = powerBars.single()
        assertEquals(24, detected.barIndex)
        assertTrue(detected.volumeMultiple > 3.0)
        assertTrue(detected.rangeAtrMultiple > 2.0)
        assertTrue(detected.isBullish)
    }

    @Test
    fun cotAvailabilityAndDepthGating_areHonestAndStrict() {
        MarketSegment.entries.forEach { seg ->
            val cot = CotAvailability.forSegment(seg)
            assertFalse("COT must never fabricate unavailable data for $seg", cot.isAvailable)
            assertEquals("Data not available", cot.statusLabel)
            assertTrue(cot.reason.isNotBlank())
        }

        assertFalse(DepthCapability.NONE.supportsDom)
        assertFalse(DepthCapability.L1_ONLY.supportsDom)
        assertTrue(DepthCapability.L2.supportsDom)
        assertTrue(DepthCapability.L3.supportsDom)
    }
}
