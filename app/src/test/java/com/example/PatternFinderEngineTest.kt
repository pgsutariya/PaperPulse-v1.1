package com.example

import com.example.domain.screener.DailyOhlcvBar
import com.example.domain.screener.PatternFinderEngine
import com.example.domain.screener.PatternPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternFinderEngineTest {

    private fun barsFromValues(values: List<Float>): List<DailyOhlcvBar> =
        values.mapIndexed { idx, v ->
            val p = 100.0 + v * 50.0
            DailyOhlcvBar(high = p + 1.0, low = p - 1.0, close = p, volume = 100_000.0, epochDay = 20_000L + idx)
        }

    @Test
    fun exactCupHandlePatternRanksFirstWithHighSimilarity() {
        val exactPts = PatternFinderEngine.resample(PatternPreset.CUP_HANDLE.points, 30)
        val inversePts = exactPts.map { 1f - it }
        val barsMap = mapOf(
            "CUP_STAR" to barsFromValues(exactPts),
            "INVERTED" to barsFromValues(inversePts)
        )
        val results = PatternFinderEngine.search(PatternPreset.CUP_HANDLE.points, barsMap, windowDays = 30, topK = 5)
        assertEquals(2, results.size)
        assertEquals("CUP_STAR", results.first().symbol)
        assertTrue("Expected high similarity score >= 90, got ${results.first().similarityPct}", results.first().similarityPct >= 90)
        assertTrue("Expected CUP_STAR to beat INVERTED", results.first().similarityPct > results.last().similarityPct)
    }
}
