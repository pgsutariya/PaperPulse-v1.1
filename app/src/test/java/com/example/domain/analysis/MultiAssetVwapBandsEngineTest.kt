package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.sqrt

class MultiAssetVwapBandsEngineTest {

    private fun istCandle(
        date: LocalDate,
        hour: Int,
        minute: Int,
        o: Double,
        h: Double,
        l: Double,
        c: Double,
        v: Double
    ): Candle {
        val ts = ZonedDateTime.of(date, LocalTime.of(hour, minute), SessionCalendar.IST).toInstant()
        return Candle(timestamp = ts, open = o, high = h, low = l, close = c, volume = v)
    }

    private fun utcCandle(
        epochSeconds: Long,
        o: Double,
        h: Double,
        l: Double,
        c: Double,
        v: Double
    ): Candle = Candle(
        timestamp = Instant.ofEpochSecond(epochSeconds),
        open = o,
        high = h,
        low = l,
        close = c,
        volume = v
    )

    @Test
    fun welfordAccumulatorMatchesExactWeightedVarianceOnHighPrices() {
        val prices = listOf(89_950.25, 90_000.00, 90_025.75, 89_980.50, 90_040.00)
        val vols = listOf(120.0, 300.0, 80.0, 250.0, 150.0)

        val acc = WelfordVwapAccumulator()
        var last: VwapPoint? = null
        for (i in prices.indices) {
            last = acc.addDelta(1L, prices[i], vols[i])
        }
        assertNotNull(last)

        val totalV = vols.sum()
        val exactMean = prices.indices.sumOf { prices[it] * vols[it] } / totalV
        val exactVar = prices.indices.sumOf { vols[it] * (prices[it] - exactMean) * (prices[it] - exactMean) } / totalV
        val exactSd = sqrt(exactVar)

        assertEquals(exactMean, last!!.vwap, 1e-8)
        assertEquals(exactSd, last.stdDev, 1e-6)

        // Ensure AdvancedIndicators.vwapWithBands also agrees accurately on high-price candles
        val candles = prices.indices.map { i ->
            val p = prices[i]
            utcCandle(1_760_000_000L + i * 300L, p, p, p, p, vols[i])
        }
        val batch = AdvancedIndicators.vwapWithBands(candles, MarketSegment.CRYPTO, resetEachSession = true, useOhlc4 = true)
        assertEquals(exactMean, batch.last()!!.vwap, 1e-8)
        assertEquals(exactSd, batch.last()!!.stdDev, 1e-6)
    }

    @Test
    fun midDayCumulativeTickDoesNotDumpPriorSessionVolume() {
        val acc = WelfordVwapAccumulator()
        // Cold start mid-day: exchange already accumulated 5,000,000 volume at 24,500
        val p1 = acc.addCumulativeTick(windowKey = 100L, price = 24_500.0, exchangeCumVolume = 5_000_000L, isFirstTickOfSession = false)
        assertEquals(0.0, acc.totalVolume, 1e-9)
        assertEquals(24_500.0, p1!!.vwap, 1e-6)

        // Next real trade adds only 100 contracts at 24,550
        val p2 = acc.addCumulativeTick(windowKey = 100L, price = 24_550.0, exchangeCumVolume = 5_000_100L, isFirstTickOfSession = false)
        assertEquals(100.0, acc.totalVolume, 1e-9)
        // Because baseline had 0 volume, VWAP moves cleanly to the actual traded price 24,550!
        assertEquals(24_550.0, p2!!.vwap, 1e-6)

        // Subsequent trade adds 100 contracts at 24,560 -> mean should be 24,555
        val p3 = acc.addCumulativeTick(windowKey = 100L, price = 24_560.0, exchangeCumVolume = 5_000_200L, isFirstTickOfSession = false)
        assertEquals(200.0, acc.totalVolume, 1e-9)
        assertEquals(24_555.0, p3!!.vwap, 1e-6)
    }

    @Test
    fun zeroVolumeSpotAndForexTriggerFixedPercentageFallbackWithThreeOrderedBands() {
        val day = LocalDate.of(2026, 12, 16)
        val niftySpot = (0 until 20).map { i ->
            val h = 9 + (15 + i * 5) / 60
            val m = (15 + i * 5) % 60
            val p = 24_500.0 + (i % 3) * 5.0
            istCandle(day, h, m, p, p + 12.0, p - 12.0, p + 2.0, v = 0.0)
        }
        val spotSnap = MultiAssetVwapBandsEngine.compute(niftySpot, Timeframe.M5, MarketSegment.NSE, symbol = "NIFTY")
        assertTrue("Expected zero-volume percentage fallback for spot NIFTY", spotSnap.isPercentageFallback)
        val lastSpot = spotSnap.lastVwap!!
        assertTrue(lastSpot.upper(1.0) < lastSpot.upper(2.0))
        assertTrue(lastSpot.upper(2.0) < lastSpot.upper(3.0))
        assertTrue(lastSpot.lower(1.0) > lastSpot.lower(2.0))
        assertTrue(lastSpot.lower(2.0) > lastSpot.lower(3.0))

        // Decentralized FX spot with 0 volume + 0.0001 tick rounding
        val eurUsd = (0 until 20).map { i ->
            val p = 1.0850 + (i % 4) * 0.0002
            utcCandle(1_765_880_000L + i * 300L, p, p + 0.0005, p - 0.0005, p + 0.0001, 0.0)
        }
        val fxSnap = MultiAssetVwapBandsEngine.compute(eurUsd, Timeframe.M5, MarketSegment.FOREX, symbol = "EURUSD")
        assertTrue(fxSnap.isPercentageFallback)
        assertEquals(0.0001, fxSnap.tickSize, 1e-9)
        assertTrue(fxSnap.lastVwap!!.stdDev > 0.0)
    }

    @Test
    fun mcxSameDay1700IstCreatesFreshUsSessionAnchor() {
        val day = LocalDate.of(2026, 12, 16)
        val bars = mutableListOf<Candle>()
        // Morning bars around 6,000 (16:30 to 16:55 IST)
        for (i in 0 until 6) {
            val min = 30 + i * 5
            bars += istCandle(day, 16, min, 6000.0, 6010.0, 5990.0, 6002.0, 1000.0)
        }
        // US session bars starting 17:00 IST jumping to 6,200
        for (i in 0 until 4) {
            bars += istCandle(day, 17, i * 5, 6200.0, 6208.0, 6194.0, 6202.0, 1000.0)
        }
        val snap = MultiAssetVwapBandsEngine.compute(bars, Timeframe.M5, MarketSegment.MCX, symbol = "CRUDEOIL")

        // Before 17:00 IST eventAnchorBands must be null
        assertNull(snap.eventAnchorBands[5])
        // At 17:00 IST eventAnchorBands resets cleanly to the new US price (~6201), NOT dragged down to ~6000!
        val at1700 = snap.eventAnchorBands[6]
        assertNotNull(at1700)
        assertTrue("MCX 17:00 US anchor should start near 6201, was ${at1700!!.vwap}", abs(at1700.vwap - 6201.0) < 2.0)
    }

    @Test
    fun primeBreakoutWindowsMatchAssetSchedules() {
        val wed = LocalDate.of(2026, 12, 16)
        fun istTs(h: Int, m: Int) = ZonedDateTime.of(wed, LocalTime.of(h, m), SessionCalendar.IST).toInstant().toEpochMilli()
        fun etTs(h: Int, m: Int) = ZonedDateTime.of(wed, LocalTime.of(h, m), SessionCalendar.NEW_YORK).toInstant().toEpochMilli()

        // NSE: 10:15 ON, 12:30 lunch OFF, 14:00 ON
        assertTrue(MultiAssetVwapBandsEngine.isInPrimeBreakoutWindow(istTs(10, 15), MarketSegment.NSE))
        assertFalse(MultiAssetVwapBandsEngine.isInPrimeBreakoutWindow(istTs(12, 30), MarketSegment.NSE))
        assertTrue(MultiAssetVwapBandsEngine.isInPrimeBreakoutWindow(istTs(14, 0), MarketSegment.NSE))

        // MCX: 10:00 ON, 13:00 lull OFF, 18:30 US session ON
        assertTrue(MultiAssetVwapBandsEngine.isInPrimeBreakoutWindow(istTs(10, 0), MarketSegment.MCX))
        assertFalse(MultiAssetVwapBandsEngine.isInPrimeBreakoutWindow(istTs(13, 0), MarketSegment.MCX))
        assertTrue(MultiAssetVwapBandsEngine.isInPrimeBreakoutWindow(istTs(18, 30), MarketSegment.MCX))

        // Forex: 04:00 ET London ON, 07:00 ET gap OFF, 09:30 ET NY overlap ON
        assertTrue(MultiAssetVwapBandsEngine.isInPrimeBreakoutWindow(etTs(4, 0), MarketSegment.FOREX))
        assertFalse(MultiAssetVwapBandsEngine.isInPrimeBreakoutWindow(etTs(7, 0), MarketSegment.FOREX))
        assertTrue(MultiAssetVwapBandsEngine.isInPrimeBreakoutWindow(etTs(9, 30), MarketSegment.FOREX))

        // Crypto: 24/7 ON
        assertTrue(MultiAssetVwapBandsEngine.isInPrimeBreakoutWindow(ZonedDateTime.of(wed, LocalTime.of(2, 15), ZoneOffset.UTC).toInstant().toEpochMilli(), MarketSegment.CRYPTO))
    }

    @Test
    fun oneSdPullbackRequiresLoudBreakoutAndQuietPullbackAndRejectsLowRvol() {
        val day = LocalDate.of(2026, 12, 16)
        fun buildSequence(breakoutVolume: Double): List<Candle> {
            val out = mutableListOf<Candle>()
            // 20 baseline 5m bars from 09:15 to 10:50 IST? Better: use 6 opening bars (09:15-09:40) + 14 seed bars from prior day
            val prevDay = day.minusDays(1)
            for (i in 0 until 14) {
                val h = 14 + (i * 5) / 60
                val m = (i * 5) % 60
                out += istCandle(prevDay, h, m, 24000.0, 24010.0, 23990.0, 24000.0, 1000.0)
            }
            // Opening range (6 bars: 09:15..09:40 IST) oscillating around 24000..24015
            for (i in 0 until 6) {
                val base = if (i % 2 == 0) 23995.0 else 24005.0
                out += istCandle(day, 9, 15 + i * 5, base, base + 10.0, base - 10.0, base + 2.0, 1000.0)
            }
            // 09:45, 09:50 gentle drift up building positive VWAP slope
            out += istCandle(day, 9, 45, 24005.0, 24014.0, 24002.0, 24012.0, 1100.0)
            out += istCandle(day, 9, 50, 24012.0, 24019.0, 24008.0, 24015.0, 1100.0)
            // 09:55 LOUD breakout candle clearing ORH (24015) and +1 SD with strong body
            out += istCandle(day, 9, 55, 24014.0, 24040.0, 24013.0, 24034.0, breakoutVolume)
            // 10:00 QUIET first pullback holding right at +1 SD (~24020) without losing VWAP
            out += istCandle(day, 10, 0, 24033.0, 24034.0, 24019.0, 24021.0, 700.0)
            // 10:05 crisp bounce close back just outside +1 SD (leaves strong R:R room up to +2 SD)
            out += istCandle(day, 10, 5, 24021.0, 24026.0, 24020.0, 24025.0, 1050.0)
            return out
        }

        val validSnap = MultiAssetVwapBandsEngine.compute(buildSequence(breakoutVolume = 2200.0), Timeframe.M5, MarketSegment.NSE, symbol = "NIFTY")
        val buySig = validSnap.signals.firstOrNull { it.kind == VwapSignalKind.PULLBACK_BUY }
        assertNotNull("Expected PULLBACK_BUY on loud breakout + quiet pullback, got ${validSnap.signals}", buySig)
        assertTrue(buySig!!.price > buySig.stopLoss)
        assertTrue(buySig.target1 > buySig.price)
        assertTrue(buySig.rrToT1 > 0.0)
        assertTrue(
            "Expected BREAKOUT_UPPER_1SD alert event",
            validSnap.alertEvents.any { it.kind == VwapAlertKind.BREAKOUT_UPPER_1SD }
        )

        // Negative control: weak breakout volume (0.9x RVOL) must NOT emit PULLBACK_BUY
        val weakSnap = MultiAssetVwapBandsEngine.compute(buildSequence(breakoutVolume = 900.0), Timeframe.M5, MarketSegment.NSE, symbol = "NIFTY")
        assertTrue(
            "Low-RVOL breakout must be rejected, got ${weakSnap.signals}",
            weakSnap.signals.none { it.kind == VwapSignalKind.PULLBACK_BUY }
        )
    }

    @Test
    fun rangeFadeOnlyFiresInBalancedRangeAndNotDuringSteepTrend() {
        val prevDay = LocalDate.of(2026, 12, 15)
        val day = LocalDate.of(2026, 12, 16)
        val rangeBars = mutableListOf<Candle>()
        for (i in 0 until 15) {
            rangeBars += istCandle(prevDay, 14, i * 5 % 60, 1000.0, 1004.0, 996.0, 1000.0, 1000.0)
        }
        // Symmetrical opening range + flat balanced oscillation around 1000
        for (i in 0 until 16) {
            val h = 9 + (15 + i * 5) / 60
            val m = (15 + i * 5) % 60
            val dir = if (i % 2 == 0) 1.0 else -1.0
            val mid = 1000.0 + dir * 2.5
            rangeBars += istCandle(day, h, m, mid - dir * 1.0, mid + 2.0, mid - 2.0, mid + dir * 1.0, 1000.0)
        }
        // Bearish rejection candle poking above +2 SD (~1005) then closing back inside on normal volume
        rangeBars += istCandle(day, 10, 35, 1005.0, 1006.2, 1003.2, 1003.8, 950.0)
        val rangeSnap = MultiAssetVwapBandsEngine.compute(rangeBars, Timeframe.M5, MarketSegment.NSE, symbol = "RELIANCE")
        val fadeShort = rangeSnap.signals.firstOrNull { it.kind == VwapSignalKind.FADE_SHORT }
        assertNotNull("Expected FADE_SHORT in BALANCED_RANGE, regime=${rangeSnap.currentRegime}, sigs=${rangeSnap.signals}", fadeShort)
        assertTrue(fadeShort!!.stopLoss > fadeShort.price)
        assertTrue(fadeShort.target1 < fadeShort.price)
        assertTrue(
            "Expected TOUCH_UPPER_2SD alert event",
            rangeSnap.alertEvents.any { it.kind == VwapAlertKind.TOUCH_UPPER_2SD }
        )
        assertTrue(
            "Expected REJECT_UPPER_2SD alert event",
            rangeSnap.alertEvents.any { it.kind == VwapAlertKind.REJECT_UPPER_2SD }
        )

        // Steep trend-up bandwalk must NOT trigger FADE_SHORT
        val trendBars = mutableListOf<Candle>()
        for (i in 0 until 24) {
            val h = 9 + (15 + i * 5) / 60
            val m = (15 + i * 5) % 60
            val p = 1000.0 + i * 4.5
            trendBars += istCandle(day, h, m, p, p + 6.0, p - 1.0, p + 4.0, 1500.0)
        }
        val trendSnap = MultiAssetVwapBandsEngine.compute(trendBars, Timeframe.M5, MarketSegment.NSE, symbol = "RELIANCE")
        assertTrue(
            "Steep bandwalk must never emit counter-trend FADE_SHORT, got ${trendSnap.signals}",
            trendSnap.signals.none { it.kind == VwapSignalKind.FADE_SHORT }
        )
    }

    @Test
    fun wallConfluenceScorerHandlesDecimalIvSkewDynamicLotsAndUnwindSqueeze() {
        // 1. Reversal Wall at upper +2 SD (24,600) with positive GEX & building Call OI
        val reversal = VwapWallConfluenceScorer.evaluate(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            spot = 24_595.0,
            upper2Sd = 24_600.0,
            lower2Sd = 24_400.0,
            vwap = 24_500.0,
            strikeStep = 50.0,
            strikes = listOf(
                VwapStrikeWallInput(
                    strike = 24_600.0,
                    callOi = 4_000_000L,
                    putOi = 1_200_000L,
                    callOiChange = 350_000L,
                    putOiChange = 40_000L,
                    netGex = 12_500.0,
                    callIvDecimal = 0.155,
                    putIvDecimal = 0.160
                )
            ),
            isClosedBeyondUpper2 = false
        )
        assertEquals(VwapWallVerdict.REVERSAL_WALL, reversal.verdict)
        assertTrue(reversal.score >= 60)
        assertEquals("1-ITM PE", reversal.executionPlan!!.vehicleLabel)
        // Dynamic lot size from IndexLotSize (NIFTY = 65, not hardcoded 75!)
        assertEquals(65, reversal.executionPlan.lotSize)

        // 2. Decimal IV Panic Veto: testing lower -2 SD with Put IV 5 vol pts richer than Call IV
        val panic = VwapWallConfluenceScorer.evaluate(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            spot = 24_402.0,
            upper2Sd = 24_600.0,
            lower2Sd = 24_400.0,
            vwap = 24_500.0,
            strikeStep = 50.0,
            strikes = listOf(
                VwapStrikeWallInput(
                    strike = 24_400.0,
                    callOi = 1_000_000L,
                    putOi = 3_500_000L,
                    callOiChange = 50_000L,
                    putOiChange = 200_000L,
                    netGex = 8_000.0,
                    callIvDecimal = 0.16,
                    putIvDecimal = 0.21
                )
            ),
            isClosedBeyondLower2 = false
        )
        assertEquals(VwapWallVerdict.IV_PANIC_VETO, panic.verdict)

        // 3. Unwinding Squeeze: Call writers covering (ΔOI < 0) + close beyond +2 SD
        val squeeze = VwapWallConfluenceScorer.evaluate(
            symbol = "SENSEX",
            segment = MarketSegment.BSE,
            spot = 80_260.0,
            upper2Sd = 80_200.0,
            lower2Sd = 79_800.0,
            vwap = 80_000.0,
            strikeStep = 100.0,
            strikes = listOf(
                VwapStrikeWallInput(
                    strike = 80_200.0,
                    callOi = 2_000_000L,
                    putOi = 1_100_000L,
                    callOiChange = -450_000L,
                    putOiChange = 120_000L,
                    netGex = -3_200.0,
                    callIvDecimal = 0.145,
                    putIvDecimal = 0.140
                )
            ),
            isClosedBeyondUpper2 = true
        )
        assertEquals(VwapWallVerdict.UNWINDING_SQUEEZE, squeeze.verdict)
        assertEquals("ATM CE", squeeze.executionPlan!!.vehicleLabel)
        // Relative tolerance for SENSEX @ 80,260 must exceed old hardcoded 20 pts!
        assertTrue(squeeze.wallTolerancePts > 90.0)
    }

    @Test
    fun vwapExpansionMetricsDetectDynamicWideningAndStayCalmWhenFlat() {
        val calm = (0 until 15).map { VwapPoint(vwap = 24_500.0, stdDev = 20.0) }
        val calmMetrics = com.example.ui.screens.chart.computeVwapExpansionMetrics(calm)
        assertFalse(calmMetrics.isExpanding)
        assertEquals(0f, calmMetrics.intensity, 1e-6f)
        assertEquals(1.0f, calmMetrics.expansionRatio, 1e-4f)

        val expanding = calm + VwapPoint(vwap = 24_510.0, stdDev = 31.0)
        val expMetrics = com.example.ui.screens.chart.computeVwapExpansionMetrics(expanding)
        assertTrue("Expected dynamic expansion detection for +55% SD jump", expMetrics.isExpanding)
        assertTrue(expMetrics.expansionRatio > 1.5f)
        assertTrue(expMetrics.intensity > 0.8f)

        val contracting = calm + VwapPoint(vwap = 24_500.0, stdDev = 14.0)
        val conMetrics = com.example.ui.screens.chart.computeVwapExpansionMetrics(contracting)
        assertFalse(conMetrics.isExpanding)
        assertEquals(0f, conMetrics.intensity, 1e-6f)
    }
}
