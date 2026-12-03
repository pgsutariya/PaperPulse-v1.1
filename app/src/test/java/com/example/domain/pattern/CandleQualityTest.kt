package com.example.domain.pattern

import com.example.domain.signal.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CandleQualityTest {

    private val ts = Instant.parse("2026-11-10T04:00:00Z")

    private fun c(o: Double, h: Double, l: Double, cl: Double): Candle =
        Candle(timestamp = ts, open = o, high = h, low = l, close = cl, volume = 5_000.0)

    @Test
    fun analyze_gradesImpulseSolidRejectionAndDojiAccurately() {
        // Strong bullish impulse: range 20 vs avg 10 (2.0x), body 17 (85%), close near high
        val impulse = CandleQuality.analyze(c(100.0, 119.0, 99.0, 117.0), averageRange = 10.0)
        assertEquals(CandleDirection.BULLISH, impulse.direction)
        assertEquals(CandleGrade.IMPULSE, impulse.grade)
        assertTrue("Impulse score should be high, got ${impulse.qualityScore}", impulse.qualityScore >= 75)
        assertTrue(CandleQuality.isStrongBullish(c(100.0, 119.0, 99.0, 117.0), averageRange = 10.0))

        // Bearish shooting star rejection: range 10, upper wick 7.5 (75%), body 1.5, close near low
        val bearishPin = c(102.0, 109.5, 99.5, 100.5)
        val pinMetrics = CandleQuality.analyze(bearishPin, averageRange = 8.0)
        assertEquals(CandleGrade.REJECTION, pinMetrics.grade)
        assertTrue(CandleQuality.isBearishRejection(bearishPin))
        assertFalse(CandleQuality.isBullishRejection(bearishPin))

        // Bullish hammer rejection: range 10, lower wick 7.5 (75%), close near high
        val bullishPin = c(108.0, 110.0, 100.0, 109.5)
        assertTrue(CandleQuality.isBullishRejection(bullishPin))
        assertFalse(CandleQuality.isBearishRejection(bullishPin))

        // Doji & zero-range safety
        val doji = c(100.0, 105.0, 95.0, 100.5)
        assertTrue(CandleQuality.isDoji(doji))
        assertEquals(CandleGrade.INDECISION, CandleQuality.analyze(doji).grade)

        val zeroRange = CandleQuality.analyze(c(100.0, 100.0, 100.0, 100.0))
        assertEquals(CandleDirection.DOJI, zeroRange.direction)
        assertEquals(0, zeroRange.qualityScore)
    }

    @Test
    fun engulfingAndAverageRange_detectsCleanPatternsAndExcludesCurrentBarFromBaseline() {
        val prevBear = c(105.0, 106.0, 99.0, 100.0)
        val currBull = c(99.8, 108.0, 99.0, 107.0)
        assertTrue(CandleQuality.isBullishEngulfing(prevBear, currBull))
        assertFalse(CandleQuality.isBearishEngulfing(prevBear, currBull))

        val prevBull = c(100.0, 106.0, 99.0, 105.0)
        val currBear = c(105.2, 106.0, 97.0, 98.0)
        assertTrue(CandleQuality.isBearishEngulfing(prevBull, currBear))
        assertFalse(CandleQuality.isBullishEngulfing(prevBull, currBear))

        // 4 bars of range 10 followed by a huge 50-point bar: baseline for index 4 must equal 10.0
        val series = listOf(
            c(100.0, 110.0, 100.0, 105.0),
            c(105.0, 115.0, 105.0, 110.0),
            c(110.0, 120.0, 110.0, 115.0),
            c(115.0, 125.0, 115.0, 120.0),
            c(120.0, 170.0, 120.0, 168.0)
        )
        assertEquals(10.0, CandleQuality.averageRange(series, endIndex = 4, lookback = 14), 1e-9)
    }
}
