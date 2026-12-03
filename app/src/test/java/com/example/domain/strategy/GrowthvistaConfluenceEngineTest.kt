package com.example.domain.strategy

import com.example.domain.model.OrderSide
import com.example.domain.options.SeededOptionChainGenerator
import com.example.domain.signal.Candle
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GrowthvistaConfluenceEngineTest {

    private fun buildTrendCandles(
        count: Int,
        startPrice: Double,
        step: Double,
        finalVolumeMultiplier: Double = 2.0
    ): List<Candle> {
        val baseTime = Instant.parse("2026-03-10T04:00:00Z")
        return (0 until count).map { i ->
            val open = startPrice + i * step
            val close = open + step * 0.85
            val high = maxOf(open, close) + kotlin.math.abs(step) * 0.35
            val low = minOf(open, close) - kotlin.math.abs(step) * 0.25
            val volume = if (i == count - 1) 1_000.0 * finalVolumeMultiplier else 1_000.0
            Candle(
                timestamp = baseTime.plusSeconds(i * 300L),
                open = open,
                high = high,
                low = low,
                close = close,
                volume = volume
            )
        }
    }

    @Test
    fun returnsNullWhenInsufficientCandles() {
        val shortCandles = buildTrendCandles(count = 15, startPrice = 24000.0, step = 10.0)
        assertNull(GrowthvistaConfluenceEngine.evaluateConfluence("NIFTY", shortCandles))
    }

    @Test
    fun strongBullishTrendWithVolumeSurgeQualifiesBuyConfluence() {
        val candles = buildTrendCandles(count = 45, startPrice = 24000.0, step = 12.0, finalVolumeMultiplier = 2.2)
        val result = GrowthvistaConfluenceEngine.evaluateConfluence("NIFTY", candles, spotPcr = 1.18)

        assertNotNull(result)
        requireNotNull(result)
        assertEquals(OrderSide.BUY, result.dominantSide)
        assertEquals(4, result.steps.size)
        assertTrue("Expected VWAP + 9/20 EMA step to pass", result.steps[0].aligned)
        assertTrue("Expected MACD step to pass", result.steps[2].aligned)
        assertTrue("Expected Volume + PCR step to pass", result.steps[3].aligned)
        assertTrue("Expected entry to be qualified (aligned=${result.alignedCount})", result.isEntryQualified)
        assertTrue("Expected EMA9 > EMA20", result.ema9 > result.ema20)
        assertTrue("Expected volume ratio >= 1.15", result.volumeRatio >= 1.15)
    }

    @Test
    fun strongBearishTrendWithVolumeSurgeQualifiesSellConfluence() {
        val candles = buildTrendCandles(count = 45, startPrice = 25000.0, step = -12.0, finalVolumeMultiplier = 2.2)
        val result = GrowthvistaConfluenceEngine.evaluateConfluence("BANKNIFTY", candles, spotPcr = 0.82)

        assertNotNull(result)
        requireNotNull(result)
        assertEquals(OrderSide.SELL, result.dominantSide)
        assertEquals(4, result.steps.size)
        assertTrue("Expected VWAP + 9/20 EMA step to pass", result.steps[0].aligned)
        assertTrue("Expected MACD step to pass", result.steps[2].aligned)
        assertTrue("Expected Volume + PCR step to pass", result.steps[3].aligned)
        assertTrue("Expected entry to be qualified", result.isEntryQualified)
        assertTrue("Expected EMA9 < EMA20", result.ema9 < result.ema20)
    }

    @Test
    fun summarizeNearTheMoneyFiltersAroundAtmAndComputesOiWalls() {
        val snapshot = SeededOptionChainGenerator.generateChain(
            underlying = "NIFTY",
            requestedExpiry = null,
            strikeCount = 32
        )
        val summary = GrowthvistaConfluenceEngine.summarizeNearTheMoney(snapshot, radiusStrikes = 5)

        assertEquals("NIFTY", summary.underlying)
        assertTrue("Expected <= 11 NTM rows for ±5 radius, got ${summary.ntmRows.size}", summary.ntmRows.size in 1..11)
        assertTrue("ATM strike must be inside NTM window", summary.ntmRows.any { it.isAtm })
        assertNotNull(summary.maxCallOiStrike)
        assertNotNull(summary.maxPutOiStrike)
        assertTrue(summary.maxCallOi > 0L)
        assertTrue(summary.maxPutOi > 0L)
        assertTrue(summary.totalNtmCallVolume > 0L)
        assertTrue(summary.totalNtmPutVolume > 0L)
    }
}
