package com.example.domain.pattern

import com.example.domain.signal.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.math.sin

class TrendFilterTest {

    private val baseEpoch = Instant.parse("2026-11-10T03:45:00Z")

    private fun buildTrendSeries(count: Int, slopePerBar: Double, waveAmp: Double = 6.0): List<Candle> {
        return (0 until count).map { i ->
            val center = 1000.0 + i * slopePerBar + sin(i * 0.7) * waveAmp
            Candle(
                timestamp = baseEpoch.plusSeconds(i * 1800L),
                open = center - slopePerBar * 0.4,
                high = center + 3.0,
                low = center - 3.0,
                close = center,
                volume = 15_000.0
            )
        }
    }

    @Test
    fun assess_identifiesStrongUptrendAndAllowsOnlyLongs() {
        val candles = buildTrendSeries(count = 70, slopePerBar = 4.0, waveAmp = 5.0)
        val assessment = TrendFilter.assess(candles)

        assertEquals(TrendBias.BULLISH, assessment.bias)
        assertTrue(assessment.allowsLong)
        assertFalse(assessment.allowsShort)
        assertTrue("Expected positive EMA separation", assessment.emaSeparationPct > 0.0)
        assertTrue("Expected positive slow EMA slope", assessment.slowEmaSlopePct > 0.0)
        assertTrue("Expected strong score >= 60, got ${assessment.strengthScore}", assessment.strengthScore >= 60)
        assertTrue(TrendFilter.isAligned(candles, TradeSide.LONG))
        assertFalse(TrendFilter.isAligned(candles, TradeSide.SHORT))
    }

    @Test
    fun assess_identifiesStrongDowntrendAndAllowsOnlyShorts() {
        val candles = buildTrendSeries(count = 70, slopePerBar = -4.0, waveAmp = 5.0)
        val assessment = TrendFilter.assess(candles)

        assertEquals(TrendBias.BEARISH, assessment.bias)
        assertFalse(assessment.allowsLong)
        assertTrue(assessment.allowsShort)
        assertTrue("Expected negative EMA separation", assessment.emaSeparationPct < 0.0)
        assertTrue("Expected negative slow EMA slope", assessment.slowEmaSlopePct < 0.0)
        assertTrue(TrendFilter.isAligned(candles, TradeSide.SHORT))
        assertFalse(TrendFilter.isAligned(candles, TradeSide.LONG))
    }

    @Test
    fun assess_classifiesFlatSidewaysChopAsNeutralAndGatesCounterTrend() {
        val candles = (0 until 70).map { i ->
            val offset = if (i % 2 == 0) 0.2 else -0.2
            val close = 1000.0 + offset
            Candle(
                timestamp = baseEpoch.plusSeconds(i * 1800L),
                open = 1000.0,
                high = close + 1.0,
                low = close - 1.0,
                close = close,
                volume = 8_000.0
            )
        }

        val assessment = TrendFilter.assess(candles)
        assertEquals(TrendBias.NEUTRAL, assessment.bias)
        assertFalse(assessment.allowsLong)
        assertFalse(assessment.allowsShort)
        assertFalse(TrendFilter.isAligned(candles, TradeSide.LONG, allowNeutral = false))
        assertTrue(TrendFilter.isAligned(candles, TradeSide.LONG, allowNeutral = true))
    }
}
