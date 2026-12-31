package com.example

import com.example.domain.analysis.AdvancedIndicators
import com.example.domain.analysis.RefinedShortsStrategiesEngine
import com.example.domain.analysis.SmcAnalyzer
import com.example.domain.analysis.SmcPlaybookConfluenceEngine
import com.example.domain.analysis.TradingViewFootprintSnapshot
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmcPlaybookConfluenceEngineTest {

    private fun buildTrendCandles(count: Int = 90): List<Candle> {
        val base = Instant.parse("2026-12-10T09:15:00Z")
        return List(count) { i ->
            val wave = kotlin.math.sin(i * 0.45) * 18.0
            val trend = i * 1.4
            val open = 24000.0 + trend + wave
            val close = open + if (i % 4 == 0) -9.0 else 7.5
            val high = maxOf(open, close) + 5.0 + (i % 3) * 2.0
            val low = minOf(open, close) - 5.0 - (i % 4) * 1.5
            val vol = 1500.0 + (i % 6) * 700.0
            Candle(base.plusSeconds(i * 300L), open, high, low, close, vol)
        }
    }

    @Test
    fun sixLiquidityAndPlaybook_computeCleanlyOnTrendingSeries() {
        val candles = buildTrendCandles()
        val smc = SmcAnalyzer.analyze(candles, Timeframe.M5, MarketSegment.NSE)
        val shorts = RefinedShortsStrategiesEngine.compute(candles, MarketSegment.NSE)
        val sixLiq = SmcPlaybookConfluenceEngine.computeSixLiquidity(candles, smc)
        val pb = SmcPlaybookConfluenceEngine.computePlaybook(candles, smc, shorts, sixLiq)

        assertTrue("Expected external + internal/swing liquidity levels", sixLiq.hasData)
        assertTrue(sixLiq.levels.any { it.kind.shortLabel == "EXT" })
        assertTrue("Expected swing zones or trend channel/wedge", pb.hasData)
    }

    @Test
    fun doublePocAndMultiTfProfile_workForSpotZeroVolumeToo() {
        val base = Instant.parse("2026-12-11T09:15:00Z")
        val flatBalanced = List(48) { i ->
            val p = 24500.0 + ((i % 4) - 1.5) * 2.0
            Candle(base.plusSeconds(i * 300L), p, p + 3.0, p - 3.0, p + 1.0, 0.0)
        }
        val dbl = SmcPlaybookConfluenceEngine.computeDoublePoc(flatBalanced, TradingViewFootprintSnapshot())
        assertTrue(dbl.hasData)
        assertTrue("Balanced range should detect Double POC", dbl.isDoublePoc)

        val htfVp = SmcPlaybookConfluenceEngine.computeMultiTfProfile(flatBalanced, emptyList(), null, Timeframe.M5)
        assertTrue(htfVp.hasData)
        assertTrue(htfVp.pocPrice in htfVp.priceLow..htfVp.priceHigh)
    }

    @Test
    fun cvdVwapTraps_handlesShortSeriesSafely() {
        val traps = SmcPlaybookConfluenceEngine.computeCvdVwapTraps(
            candles = emptyList(),
            cumulativeDelta = emptyList(),
            vwap = emptyList(),
            footprint = TradingViewFootprintSnapshot()
        )
        assertFalse(traps.hasData)

        val candles = buildTrendCandles(40)
        val cumD = AdvancedIndicators.cumulativeDelta(candles, MarketSegment.NSE, resetEachSession = true)
        val vwap = AdvancedIndicators.vwapWithBands(candles, MarketSegment.NSE, resetEachSession = true)
        val out = SmcPlaybookConfluenceEngine.computeCvdVwapTraps(candles, cumD, vwap, TradingViewFootprintSnapshot())
        assertTrue(out.isEstimated)
    }

    @Test
    fun playbookRefinements_computeLineSrPdhPdlAndRespectFiveTouchWedge() {
        val day1 = Instant.parse("2026-12-10T04:00:00Z")
        val day2 = Instant.parse("2026-12-11T04:00:00Z")
        val bars = mutableListOf<Candle>()
        // Day 1: range 24000..24120 with repeated closes near 24050
        repeat(35) { i ->
            val close = if (i % 3 == 0) 24050.0 else 24050.0 + ((i % 5) - 2) * 10.0
            val high = if (i == 15) 24120.0 else close + 6.0
            val low = if (i == 20) 24000.0 else close - 6.0
            bars += Candle(day1.plusSeconds(i * 300L), close - 2.0, high, low, close, 2000.0)
        }
        // Day 2: oscillating around 24050 so line-chart S/R cluster >= 3 touches is guaranteed
        repeat(35) { i ->
            val close = if (i % 2 == 0) 24050.0 else 24075.0
            bars += Candle(day2.plusSeconds(i * 300L), close - 2.0, close + 7.0, close - 7.0, close, 2200.0)
        }
        val smc = SmcAnalyzer.analyze(bars, Timeframe.M5, MarketSegment.NSE)
        val shorts = RefinedShortsStrategiesEngine.compute(bars, MarketSegment.NSE)
        val sixLiq = SmcPlaybookConfluenceEngine.computeSixLiquidity(bars, smc)
        val pb = SmcPlaybookConfluenceEngine.computePlaybook(bars, smc, shorts, sixLiq)

        assertTrue("Expected PDH from previous IST day", (pb.pdh ?: 0.0) >= 24120.0 - 0.1)
        assertTrue("Expected PDL from previous IST day", (pb.pdl ?: Double.MAX_VALUE) <= 24000.0 + 0.1)
        assertTrue("Expected close-price line-chart S/R clusters", pb.lineChartSrLevels.isNotEmpty())
        assertTrue("Every line-chart S/R level must have >= 3 touches", pb.lineChartSrLevels.all { it.touchCount >= 3 })
        pb.wedge?.let { w ->
            assertTrue("Wedge must have at least 5 touches, got ${w.touchCount}", w.touchCount >= 5)
        }
    }
}
