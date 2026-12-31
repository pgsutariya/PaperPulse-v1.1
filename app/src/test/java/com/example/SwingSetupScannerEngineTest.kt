package com.example

import com.example.domain.screener.DailyOhlcvBar
import com.example.domain.screener.SwingSetupScannerEngine
import com.example.domain.screener.SwingSetupTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwingSetupScannerEngineTest {

    @Test
    fun darvasBoxBreakoutMatchesStrongStockClosingAboveRecentBox() {
        val bars = ArrayList<DailyOhlcvBar>()
        val bench = ArrayList<DailyOhlcvBar>()
        for (i in 0 until 190) {
            val c = 100.0 + i * 0.8
            val day = 20_000L + i
            bars.add(DailyOhlcvBar(high = c + 1.5, low = c - 1.5, close = c, volume = 500_000.0, epochDay = day))
            bench.add(DailyOhlcvBar(high = 101.0, low = 99.0, close = 100.0, volume = 1_000_000.0, epochDay = day))
        }
        for (i in 0 until 25) {
            val day = 20_190L + i
            val c = if (i % 2 == 0) 250.0 else 255.0
            bars.add(DailyOhlcvBar(high = 258.0, low = 245.0, close = c, volume = 400_000.0, epochDay = day))
            bench.add(DailyOhlcvBar(high = 101.0, low = 99.0, close = 100.0, volume = 1_000_000.0, epochDay = day))
        }
        for (i in 0 until 5) {
            val day = 20_215L + i
            val c = 262.0 + i * 1.5
            bars.add(DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 900_000.0, epochDay = day))
            bench.add(DailyOhlcvBar(high = 101.0, low = 99.0, close = 100.0, volume = 1_000_000.0, epochDay = day))
        }

        val scan = SwingSetupScannerEngine.evaluate(bars, bench)
        assertTrue(scan.hasBenchmarkRs)
        assertTrue(scan.matches(SwingSetupTag.DARVAS_BOX_BREAKOUT))
        assertTrue(scan.matches(SwingSetupTag.NEAR_BREAKOUT))
        assertTrue(scan.matches(SwingSetupTag.TREND_TEMPLATE_LEADER))
        assertTrue(scan.matches(SwingSetupTag.RS_LINE_NEW_HIGH))
        assertTrue(scan.matches(SwingSetupTag.MULTI_YEAR_BREAKOUT))
        assertTrue(scan.statusTags.contains("Broke out"))
        assertEquals(11, scan.results.size)
    }

    @Test
    fun insideDarvasBoxAndTightWeeksMatchConsolidation() {
        val bars = ArrayList<DailyOhlcvBar>()
        for (i in 0 until 40) {
            val c = 100.0 + i * 1.0
            bars.add(DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 500_000.0))
        }
        // 25-bar tight box near 140..146 (height ~4.1%, weekly closes within 1.5%)
        for (i in 0 until 25) {
            val c = 144.0 + if (i % 2 == 0) 0.5 else -0.4
            bars.add(DailyOhlcvBar(high = 146.0, low = 140.0, close = c, volume = 400_000.0))
        }
        val scan = SwingSetupScannerEngine.evaluate(bars)
        assertTrue(scan.matches(SwingSetupTag.INSIDE_DARVAS_BOX))
        assertTrue(scan.matches(SwingSetupTag.TIGHT_WEEKS))
        assertNotNull(scan.avgTurnoverCr20d)
        assertTrue(scan.isLiquid)
    }

    @Test
    fun pocketPivotMatchesUpDayBeatingMaxDownDayVolume() {
        val bars = ArrayList<DailyOhlcvBar>()
        for (i in 0 until 60) {
            val c = 100.0 + i * 0.4 + if (i % 2 == 0) 0.5 else -0.5
            val vol = if (i >= 49 && i < 59 && i % 2 == 1) 400_000.0 else 300_000.0
            bars.add(DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = vol))
        }
        val lastClose = bars.last().close + 3.0
        bars.add(DailyOhlcvBar(high = lastClose + 0.5, low = lastClose - 2.0, close = lastClose, volume = 900_000.0))

        val scan = SwingSetupScannerEngine.evaluate(bars)
        assertTrue(scan.matches(SwingSetupTag.POCKET_PIVOT))
    }

    @Test
    fun cupWithHandleDetectsRoundedBaseAndTightPullback() {
        val bars = ArrayList<DailyOhlcvBar>()
        for (i in 0 until 20) {
            val c = 80.0 + i * 1.0
            bars.add(DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 500_000.0))
        }
        for (i in 0 until 20) {
            val c = 100.0 - i * 0.3
            bars.add(DailyOhlcvBar(high = 100.5, low = c - 1.0, close = c, volume = 450_000.0))
        }
        for (i in 0 until 50) {
            val distFromCenter = (i - 25) / 25.0
            val c = 78.0 + distFromCenter * distFromCenter * 18.0
            bars.add(DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 300_000.0))
        }
        for (i in 0 until 18) {
            val c = 93.0 + i * 0.35
            bars.add(DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 400_000.0))
        }
        val handleCloses = listOf(99.0, 98.0, 96.8, 95.5, 94.8, 94.3, 94.9, 95.2, 95.8, 96.2, 96.6, 97.1)
        handleCloses.forEach { c ->
            bars.add(DailyOhlcvBar(high = c + 0.8, low = c - 0.8, close = c, volume = 250_000.0))
        }

        val scan = SwingSetupScannerEngine.evaluate(bars)
        assertTrue(scan.matches(SwingSetupTag.CUP_WITH_HANDLE))
    }

    @Test
    fun rsLineNewHighMarksUnavailableWhenNoBenchmarkBarsProvided() {
        val bars = (0 until 80).map { i ->
            val c = 100.0 + i
            DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 500_000.0, epochDay = 20_000L + i)
        }
        val scan = SwingSetupScannerEngine.evaluate(bars, emptyList())
        val rsResult = scan.results.first { it.tag == SwingSetupTag.RS_LINE_NEW_HIGH }
        assertFalse(scan.hasBenchmarkRs)
        assertFalse(rsResult.available)
        assertFalse(rsResult.matched)
    }

    @Test
    fun rankUniverseOrdersStrongStockAboveWeakStock() {
        val strongBars = (0 until 140).map { i ->
            val c = 100.0 + i * 1.2
            DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 500_000.0)
        }
        val weakBars = (0 until 140).map { i ->
            val c = 200.0 - i * 0.5
            DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 500_000.0)
        }
        val ranked = SwingSetupScannerEngine.rankUniverse(
            mapOf(
                "STRONG" to SwingSetupScannerEngine.evaluate(strongBars),
                "WEAK" to SwingSetupScannerEngine.evaluate(weakBars)
            )
        )
        assertEquals(99, ranked["STRONG"]?.momentumScore)
        assertEquals(1, ranked["WEAK"]?.momentumScore)
        assertEquals(99, ranked["STRONG"]?.rsRating)
        assertEquals(1, ranked["WEAK"]?.rsRating)
    }

    @Test
    fun justEnteredStage2DetectsFreshTurnFromBase() {
        val bars = ArrayList<DailyOhlcvBar>()
        for (i in 0 until 150) {
            val c = 100.0 + if (i % 2 == 0) 2.0 else -2.0
            bars.add(DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 400_000.0))
        }
        for (i in 0 until 35) {
            val c = 100.5 + i * 0.45
            bars.add(DailyOhlcvBar(high = c + 1.0, low = c - 1.0, close = c, volume = 700_000.0))
        }
        val scan = SwingSetupScannerEngine.evaluate(bars)
        assertTrue(scan.matches(SwingSetupTag.JUST_ENTERED_STAGE_2))
        assertEquals(11, scan.results.size)
    }
}
