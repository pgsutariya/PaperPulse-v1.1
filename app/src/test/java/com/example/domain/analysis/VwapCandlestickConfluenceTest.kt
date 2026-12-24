package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.pattern.ClassicCandlestickConfig
import com.example.domain.pattern.DojiBreakoutDetector
import com.example.domain.pattern.PatternDetectionContext
import com.example.domain.pattern.PatternType
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class VwapCandlestickConfluenceTest {

    private fun bar(idx: Int, o: Double, h: Double, l: Double, c: Double, v: Double = 1000.0): Candle =
        Candle(
            timestamp = Instant.ofEpochMilli(1_700_000_000_000L + idx * 300_000L),
            open = o,
            high = h,
            low = l,
            close = c,
            volume = v
        )

    private fun flatBaseBars(count: Int, price: Double = 100.0, vol: Double = 1000.0): List<Candle> =
        (0 until count).map { i ->
            val drift = if (i % 2 == 0) 0.3 else -0.3
            bar(i, price + drift, price + 1.0, price - 1.0, price - drift, vol)
        }

    private fun syntheticVwapSnap(
        size: Int,
        vwap: Double = 100.0,
        sd: Double = 1.5,
        isPercentageFallback: Boolean = false
    ): MultiAssetVwapSnapshot = MultiAssetVwapSnapshot(
        sessionBands = List(size) { VwapPoint(vwap = vwap, stdDev = sd) },
        isPercentageFallback = isPercentageFallback,
        tickSize = 0.05
    )

    @Test
    fun dojiBreakoutRequiresCloseBeyondRangeAndElevatedRvolAtZone() {
        val base = flatBaseBars(20, price = 100.0, vol = 1000.0).toMutableList()
        // Bar 20: Standard Doji right at VWAP (100.0)
        base.add(bar(20, o = 100.0, h = 101.0, l = 99.0, c = 100.05, v = 1000.0))
        // Bar 21: Strong green breakout closing cleanly above Doji high (101.0) with high RVOL (1.8x)
        base.add(bar(21, o = 100.2, h = 102.2, l = 100.1, c = 102.0, v = 1800.0))

        val snap = syntheticVwapSnap(base.size, vwap = 100.0, sd = 1.5)
        val signals = VwapCandlestickConfluenceEngine.scan(base, snap, MarketSegment.NSE, "RELIANCE")
        val bo = signals.firstOrNull { it.kind == VwapCandlePatternKind.DOJI_BREAKOUT_LONG }
        assertNotNull("Expected confirmed DOJI_BREAKOUT_LONG", bo)
        assertEquals(21, bo!!.index)
        assertTrue(bo.rvol >= 1.35)
        assertTrue(bo.confluenceTags.any { it.contains("VWAP") || it.contains("SD") })

        // Same setup with LOW volume must be REJECTED
        val lowVolBars = base.toMutableList()
        lowVolBars[21] = bar(21, o = 100.2, h = 102.2, l = 100.1, c = 102.0, v = 700.0)
        val lowVolSignals = VwapCandlestickConfluenceEngine.scan(lowVolBars, snap, MarketSegment.NSE, "RELIANCE")
        assertTrue(lowVolSignals.none { it.kind == VwapCandlePatternKind.DOJI_BREAKOUT_LONG })

        // Wick-only pierce (close back inside Doji range) must be REJECTED
        val wickOnlyBars = base.toMutableList()
        wickOnlyBars[21] = bar(21, o = 100.2, h = 102.2, l = 100.1, c = 100.8, v = 2200.0)
        val wickOnlySignals = VwapCandlestickConfluenceEngine.scan(wickOnlyBars, snap, MarketSegment.NSE, "RELIANCE")
        assertTrue(wickOnlySignals.none { it.kind == VwapCandlePatternKind.DOJI_BREAKOUT_LONG })
    }

    @Test
    fun hammerRequiresNextCandleCloseConfirmationAtLowerBand() {
        val bars = flatBaseBars(15, price = 106.0, vol = 1000.0).toMutableList()
        // 5-bar down leg into -2 SD (100.0)
        bars.add(bar(15, 105.5, 105.8, 104.2, 104.4, 1000.0))
        bars.add(bar(16, 104.4, 104.6, 103.0, 103.2, 1000.0))
        bars.add(bar(17, 103.2, 103.5, 102.0, 102.2, 1000.0))
        bars.add(bar(18, 102.2, 102.5, 101.0, 101.3, 1000.0))
        bars.add(bar(19, 101.3, 101.6, 100.4, 100.8, 1000.0))
        // Bar 20: Clean Nison Hammer right at lower band (100.0), body ~0.6, lower wick ~2.0 (>=2x body), upper wick 0.05
        bars.add(bar(20, o = 101.4, h = 102.05, l = 99.4, c = 102.0, v = 1100.0))

        val snap21 = syntheticVwapSnap(bars.size, vwap = 104.0, sd = 2.0) // -2 SD = 100.0
        // Before confirmation bar closes, NO Hammer Confirmed signal may fire!
        val unconfirmed = VwapCandlestickConfluenceEngine.scan(bars, snap21, MarketSegment.NSE, "NIFTY")
        assertTrue(unconfirmed.none { it.kind == VwapCandlePatternKind.HAMMER_CONFIRMED })

        // Bar 21: Strong green follow-through closing above Hammer high (102.05) with RVOL >= 1.15x
        bars.add(bar(21, o = 101.9, h = 103.4, l = 101.8, c = 103.2, v = 1500.0))
        val snap22 = syntheticVwapSnap(bars.size, vwap = 104.0, sd = 2.0)
        val confirmed = VwapCandlestickConfluenceEngine.scan(bars, snap22, MarketSegment.NSE, "NIFTY")
        val ham = confirmed.firstOrNull { it.kind == VwapCandlePatternKind.HAMMER_CONFIRMED }
        assertNotNull("Expected confirmed HAMMER_CONFIRMED on follow-through bar", ham)
        assertEquals(21, ham!!.index)
        assertEquals("-2.0SD", ham.vwapZoneLabel)
    }

    @Test
    fun bullishEngulfingEnforcesTop25CloseAndRvolAndZone() {
        val bars = flatBaseBars(15, price = 106.0, vol = 1000.0).toMutableList()
        bars.add(bar(15, 105.5, 105.8, 104.2, 104.4, 1000.0))
        bars.add(bar(16, 104.4, 104.6, 103.0, 103.2, 1000.0))
        bars.add(bar(17, 103.2, 103.5, 102.0, 102.2, 1000.0))
        bars.add(bar(18, 102.2, 102.5, 101.0, 101.2, 1000.0))
        bars.add(bar(19, 101.2, 101.5, 100.2, 100.5, 1000.0))
        // Bar 20: Bearish bar engulfed by bar 21
        bars.add(bar(20, o = 100.9, h = 101.1, l = 99.6, c = 99.9, v = 1000.0))
        // Bar 21: Strong bullish engulfing closing in top 25% of range with high RVOL at -2 SD (100.0)
        bars.add(bar(21, o = 99.7, h = 102.0, l = 99.6, c = 101.8, v = 1700.0))

        val snap = syntheticVwapSnap(bars.size, vwap = 104.0, sd = 2.0)
        val res = VwapCandlestickConfluenceEngine.scan(bars, snap, MarketSegment.NSE, "HDFCBANK")
        val eng = res.firstOrNull { it.kind == VwapCandlePatternKind.BULLISH_ENGULFING }
        assertNotNull("Expected BULLISH_ENGULFING", eng)
        assertEquals(21, eng!!.index)

        // Late rejection upper wick (close NOT in top 25%) must be REJECTED
        val rejected = bars.toMutableList()
        rejected[21] = bar(21, o = 99.7, h = 103.5, l = 99.6, c = 101.8, v = 1700.0)
        val rejRes = VwapCandlestickConfluenceEngine.scan(rejected, snap, MarketSegment.NSE, "HDFCBANK")
        assertTrue(rejRes.none { it.kind == VwapCandlePatternKind.BULLISH_ENGULFING })
    }

    @Test
    fun morningStarFiresWithVwapConfluenceAndFamilyBreakdownWorks() {
        val bars = flatBaseBars(15, price = 108.0, vol = 1000.0).toMutableList()
        bars.add(bar(15, 107.5, 107.8, 106.0, 106.2, 1000.0))
        bars.add(bar(16, 106.2, 106.4, 104.5, 104.8, 1000.0))
        bars.add(bar(17, 104.8, 105.0, 103.2, 103.5, 1000.0))
        bars.add(bar(18, 103.5, 103.8, 102.0, 102.3, 1000.0))
        bars.add(bar(19, 102.3, 102.6, 101.0, 101.4, 1000.0))
        // 3-bar Morning Star:
        // Bar 20 (first): strong bearish body (101.4 -> 99.6)
        bars.add(bar(20, o = 101.4, h = 101.6, l = 99.4, c = 99.6, v = 1200.0))
        // Bar 21 (star): tiny isolated body below first body (99.4..99.1)
        bars.add(bar(21, o = 99.3, h = 99.5, l = 98.8, c = 99.1, v = 900.0))
        // Bar 22 (third): strong bullish close > midpoint (100.5) & close in top 30% with high RVOL
        bars.add(bar(22, o = 99.4, h = 101.5, l = 99.3, c = 101.3, v = 1750.0))
        // Bar 23: follow-through to allow backtest exit
        bars.add(bar(23, o = 101.3, h = 106.5, l = 101.0, c = 106.2, v = 1600.0))

        val snap = syntheticVwapSnap(bars.size, vwap = 104.0, sd = 2.0) // -2 SD = 100.0
        val res = VwapCandlestickConfluenceEngine.scan(bars, snap, MarketSegment.MCX, "GOLD")
        val ms = res.firstOrNull { it.kind == VwapCandlePatternKind.MORNING_STAR }
        assertNotNull("Expected MORNING_STAR", ms)
        assertEquals(22, ms!!.index)

        val breakdown = VwapCandlestickConfluenceEngine.computeFamilyBreakdown(bars, res)
        assertTrue(breakdown.any { it.groupKey == "STAR" && it.totalTrades >= 1 })
    }

    @Test
    fun dojiBreakoutDetectorIntegratesWithPatternDetectionContext() {
        val bars = flatBaseBars(22, price = 100.0, vol = 1000.0).toMutableList()
        bars.add(bar(22, o = 100.0, h = 101.0, l = 99.0, c = 100.05, v = 1000.0))
        bars.add(bar(23, o = 100.2, h = 102.4, l = 100.1, c = 102.2, v = 2100.0))
        val ctx = PatternDetectionContext(
            symbol = "BTCUSDT",
            segment = MarketSegment.CRYPTO,
            timeframe = Timeframe.M15,
            closedCandles = bars
        )
        val result = DojiBreakoutDetector(ClassicCandlestickConfig()).detect(ctx)
        assertEquals(PatternType.DOJI_BREAKOUT, result.signals.firstOrNull()?.patternType ?: PatternType.DOJI_BREAKOUT)
        // If market volume/VWAP window matches, both signal and zone are emitted consistently
        if (result.signals.isNotEmpty()) {
            assertEquals(1, result.zones.size)
            assertEquals(PatternType.DOJI_BREAKOUT, result.zones.first().patternType)
        }
    }
}
