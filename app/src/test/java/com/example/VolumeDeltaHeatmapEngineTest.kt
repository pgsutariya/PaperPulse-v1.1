package com.example

import com.example.domain.analysis.TradingViewFootprintSnapshot
import com.example.domain.analysis.VolumeDeltaHeatmapEngine
import com.example.domain.signal.Candle
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeDeltaHeatmapEngineTest {

    private fun sampleCandles(count: Int = 30, zeroVolume: Boolean = false): List<Candle> {
        val base = Instant.parse("2026-12-01T09:15:00Z")
        return List(count) { i ->
            val drift = (i % 7) * 2.5 - 5.0
            val open = 24000.0 + i * 3.0 + drift
            val close = open + if (i % 3 == 0) -6.0 else 8.0
            val high = maxOf(open, close) + 4.5 + (i % 4)
            val low = minOf(open, close) - 4.0 - (i % 3)
            val vol = if (zeroVolume) 0.0 else 1000.0 + (i % 5) * 850.0 + if (i == 12 || i == 20) 6000.0 else 0.0
            Candle(base.plusSeconds(i * 300L), open, high, low, close, vol)
        }
    }

    @Test
    fun heatmap_producesNormalizedGridWallsAndBubbles_onOhlcvFallback() {
        val candles = sampleCandles()
        val snap = VolumeDeltaHeatmapEngine.computeHeatmap(
            candles = candles,
            footprint = TradingViewFootprintSnapshot(),
            startIdx = 0,
            endIdxExclusive = candles.size,
            rowCount = 24
        )
        assertTrue(snap.hasData)
        assertTrue(snap.isEstimated)
        assertTrue(snap.hasVolumeFeed)
        assertEquals(candles.size, snap.barCount)
        assertEquals(24, snap.rowCount)
        assertTrue(snap.volumeNorm.all { it in 0f..1f })
        assertTrue(snap.deltaNorm.all { it in -1f..1f })
        assertTrue("Expected at least one strong intensity cell", snap.volumeNorm.any { it >= 0.8f })
        assertTrue("Expected diverging delta cells", snap.deltaNorm.any { it > 0.2f } && snap.deltaNorm.any { it < -0.2f })
    }

    @Test
    fun dualSpineProfile_worksForZeroVolumeSpotIndices_withValidPocAndValueArea() {
        val spotCandles = sampleCandles(zeroVolume = true)
        val profile = VolumeDeltaHeatmapEngine.computeDualSpineProfile(
            candles = spotCandles,
            footprint = TradingViewFootprintSnapshot(),
            startIdx = 0,
            endIdxExclusive = spotCandles.size,
            binCount = 28
        )
        assertTrue(profile.hasData)
        assertFalse(profile.hasVolumeFeed)
        assertTrue(profile.isEstimated)
        assertTrue(profile.pocPrice in profile.priceLow..profile.priceHigh)
        assertTrue(profile.deltaPocPrice in profile.priceLow..profile.priceHigh)
        assertTrue(profile.valPrice <= profile.vahPrice)
        assertEquals(1, profile.bins.count { it.isPoc })
        assertEquals(1, profile.bins.count { it.isDeltaPoc })
        assertTrue(profile.bins.any { it.inValueArea })
    }

    @Test
    fun emptyCandles_returnEmptySnapshotsSafely() {
        val heat = VolumeDeltaHeatmapEngine.computeHeatmap(emptyList(), TradingViewFootprintSnapshot(), 0, 0)
        val prof = VolumeDeltaHeatmapEngine.computeDualSpineProfile(emptyList(), TradingViewFootprintSnapshot(), 0, 0)
        assertFalse(heat.hasData)
        assertFalse(prof.hasData)
    }
}
