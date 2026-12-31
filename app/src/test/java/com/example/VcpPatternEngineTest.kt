package com.example

import com.example.domain.screener.DailyOhlcvBar
import com.example.domain.screener.VcpPatternEngine
import com.example.domain.screener.VcpStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VcpPatternEngineTest {

    @Test
    fun insufficientBarsReturnsNoDataHonestResult() {
        val bars = (1..20).map { i ->
            DailyOhlcvBar(high = 100.0 + i, low = 99.0 + i, close = 99.5 + i, volume = 100_000.0)
        }
        val eval = VcpPatternEngine.evaluate(bars)
        assertEquals(0, eval.score)
        assertEquals(VcpStage.INSUFFICIENT_DATA, eval.stage)
        assertEquals(20, eval.barCount)
        assertTrue(eval.summaryLine.contains("20"))
    }

    @Test
    fun tighteningStage2BaseScoresVcpReady() {
        val bars = ArrayList<DailyOhlcvBar>()
        // 160-bar steady uptrend from 100 → 260
        for (i in 0 until 160) {
            val c = 100.0 + i * 1.0
            bars.add(DailyOhlcvBar(high = c + 2.0, low = c - 2.0, close = c, volume = 1_000_000.0))
        }
        // Contraction 1 (20 bars): ~16% depth
        for (i in 0 until 20) {
            val h = 260.0
            val l = if (i % 2 == 0) 218.0 else 235.0
            bars.add(DailyOhlcvBar(high = h, low = l, close = 240.0 + (i * 0.4), volume = 950_000.0))
        }
        // Contraction 2 (20 bars): ~9.6% depth
        for (i in 0 until 20) {
            val h = 260.0
            val l = if (i % 2 == 0) 235.0 else 244.0
            bars.add(DailyOhlcvBar(high = h, low = l, close = 248.0 + (i * 0.3), volume = 750_000.0))
        }
        // Contraction 3 (20 bars): ~4.2% tight right edge, drying volume, right near pivot 260
        for (i in 0 until 20) {
            val h = 260.0
            val l = 249.0
            val c = 254.0 + i * 0.25
            val vol = if (i >= 10) 400_000.0 else 600_000.0
            bars.add(DailyOhlcvBar(high = h, low = l, close = c, volume = vol))
        }

        val eval = VcpPatternEngine.evaluate(bars)
        assertEquals(VcpStage.VCP_READY, eval.stage)
        assertTrue("Expected score >= 75, got ${eval.score}", eval.score >= 75)
        assertEquals(3, eval.contractionsPct.size)
        assertTrue(eval.contractionsPct[2] < eval.contractionsPct[1])
        assertTrue(eval.contractionsPct[1] < eval.contractionsPct[0])
        assertNotNull(eval.volumeDryUpRatio)
        assertTrue(eval.volumeDryUpRatio!! < 0.80)
        assertNotNull(eval.pivotPrice)
        assertTrue(eval.distFromPivotPct!! in -5.0..1.0)
    }

    @Test
    fun wideDowntrendingChartReturnsNoPattern() {
        val bars = ArrayList<DailyOhlcvBar>()
        for (i in 0 until 220) {
            val c = 300.0 - i * 0.8
            val swing = if (i % 3 == 0) 18.0 else 5.0
            bars.add(
                DailyOhlcvBar(
                    high = c + swing,
                    low = (c - swing).coerceAtLeast(10.0),
                    close = c,
                    volume = if (i >= 200) 2_000_000.0 else 1_000_000.0
                )
            )
        }
        val eval = VcpPatternEngine.evaluate(bars)
        assertEquals(VcpStage.NO_PATTERN, eval.stage)
        assertTrue("Expected low score, got ${eval.score}", eval.score < 35)
    }
}
