package com.example

import com.example.domain.analysis.OteFibConfig
import com.example.domain.analysis.StrategyBacktesterEngine
import com.example.domain.analysis.StrategyCalibrationConfig
import com.example.domain.model.InstrumentType
import com.example.domain.pattern.OteFibonacciAnalyzer
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class OteFibTunableBacktestTest {

    private fun buildBullishOteSequence(): List<Candle> {
        val t0 = Instant.parse("2026-06-15T04:00:00Z").epochSecond
        val bars = mutableListOf<Candle>()
        // 48 bars of steady uptrend (establishes >= 55 total bars and EMA21 > EMA50)
        var price = 95.0
        for (i in 0 until 48) {
            val open = price
            val close = price + 0.5
            bars += Candle(
                timestamp = Instant.ofEpochSecond(t0 + i * 300L),
                open = open,
                high = close + 0.3,
                low = open - 0.3,
                close = close,
                volume = 10_000.0
            )
            price = close
        }
        // Pivot high at idx 48 (120.5), pullback origin low at idx 50 (114.0), BoS idx 51, extreme 124.0 at idx 52
        // OTE pocket: 0.618=117.82, 0.705=116.95, 0.790=116.10; bar 55 bullish engulfing in pocket closing <= 121.0
        val custom = listOf(
            Candle(Instant.ofEpochSecond(t0 + 48 * 300L), 119.0, 120.5, 118.8, 120.2, 12_000.0), // Pivot High 120.5
            Candle(Instant.ofEpochSecond(t0 + 49 * 300L), 120.2, 120.3, 117.2, 117.4, 13_000.0),
            Candle(Instant.ofEpochSecond(t0 + 50 * 300L), 117.4, 117.6, 114.0, 114.3, 14_000.0), // Origin Low 114.0
            Candle(Instant.ofEpochSecond(t0 + 51 * 300L), 114.3, 121.2, 114.2, 121.0, 19_000.0), // BoS > 120.5
            Candle(Instant.ofEpochSecond(t0 + 52 * 300L), 121.0, 124.0, 120.8, 123.6, 22_000.0), // Extreme High 124.0
            Candle(Instant.ofEpochSecond(t0 + 53 * 300L), 123.6, 123.6, 119.8, 120.0, 15_000.0),
            Candle(Instant.ofEpochSecond(t0 + 54 * 300L), 120.0, 120.1, 117.8, 118.0, 15_000.0), // Red pullback candle
            Candle(Instant.ofEpochSecond(t0 + 55 * 300L), 117.6, 120.6, 116.8, 120.4, 26_000.0)  // Bullish engulfing in OTE
        )
        return bars + custom
    }

    @Test
    fun sanitizedConfigClampsOutOfRangeValues() {
        val raw = OteFibConfig(
            fibLow = 0.20,
            fibHigh = 0.99,
            riskRewardRatio = 9.0,
            minEngulfingBodyRatio = 0.05,
            lookbackDays = 90
        )
        val clean = raw.sanitized()
        assertEquals(0.50, clean.fibLow, 1e-6)
        assertEquals(0.88, clean.fibHigh, 1e-6)
        assertEquals(4.0, clean.riskRewardRatio, 1e-6)
        assertEquals(0.25, clean.minEngulfingBodyRatio, 1e-6)
        assertEquals(30, clean.lookbackDays)
    }

    @Test
    fun analyzerDetectsRecentBullishOteSetup() {
        val candles = buildBullishOteSequence()
        val eval = OteFibonacciAnalyzer.findMostRecent(candles, maxLookbackBars = 8)
        assertNotNull(eval)
        assertEquals(TradeSide.LONG, eval!!.side)
        assertTrue(eval.level618 > eval.level705)
        assertTrue(eval.level705 > eval.level790)
        assertTrue(eval.target1 > eval.entryPrice)
        assertTrue(eval.stopLoss < eval.level790)
    }

    @Test
    fun backtesterPropagatesTunedCalibrationAndLookbackDays() {
        val seq = buildBullishOteSequence()
        val extra = (1..25).map { idx ->
            val prev = seq.last()
            val c = prev.close + idx * 0.4
            Candle(
                timestamp = prev.timestamp.plusSeconds(idx * 300L),
                open = c - 0.3,
                high = c + 0.5,
                low = c - 0.4,
                close = c,
                volume = 14_000.0
            )
        }
        val tuned = StrategyCalibrationConfig(
            oteFibConfig = OteFibConfig(
                riskRewardRatio = 3.0,
                requireTrendFilter = false,
                lookbackDays = 10
            )
        )
        val snapshot = StrategyBacktesterEngine.run(
            symbol = "NIFTY",
            timeframe = Timeframe.M5,
            candles = seq + extra,
            instrumentType = InstrumentType.STOCK,
            calibration = tuned
        )
        assertEquals(10, snapshot.lookbackDays)
        assertEquals(3.0, snapshot.calibration.oteFibConfig.riskRewardRatio, 1e-6)
        assertTrue(snapshot.barsAnalyzed > 45)
    }
}
