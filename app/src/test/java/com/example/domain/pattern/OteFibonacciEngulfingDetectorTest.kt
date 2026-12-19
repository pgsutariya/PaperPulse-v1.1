package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class OteFibonacciEngulfingDetectorTest {

    private val detector = OteFibonacciEngulfingDetector()

    private fun bar(
        idx: Int,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double = 1000.0
    ): Candle = Candle(
        timestamp = Instant.ofEpochMilli(1_700_000_000_000L + idx * 300_000L),
        open = open,
        high = high,
        low = low,
        close = close,
        volume = volume
    )

    @Test
    fun `bullish BoS followed by OTE 618-79 retracement and engulfing fires long 1to2 setup`() {
        val candles = mutableListOf<Candle>()
        // 50 bars of clean steady uptrend so EMA 21 > EMA 50 cleanly without chop
        var price = 24000.0
        for (i in 0 until 48) {
            val open = price
            val close = price + 4.0
            val high = close + 3.0
            val low = open - 2.0
            candles += bar(i, open, high, low, close)
            price = close
        }
        // Prior local swing high (structure level ~24220) at bar 48..50
        candles += bar(48, 24192.0, 24212.0, 24190.0, 24208.0)
        candles += bar(49, 24208.0, 24220.0, 24202.0, 24215.0) // Swing high to break: 24220
        candles += bar(50, 24215.0, 24216.0, 24192.0, 24196.0)
        // Swing origin low (1.00) at bar 51 = 24180.0
        candles += bar(51, 24196.0, 24198.0, 24180.0, 24188.0)
        // Strong BoS impulse breaking 24220 up to 24280 (range = 100 pts; > 1.6*ATR)
        candles += bar(52, 24188.0, 24226.0, 24186.0, 24224.0) // closes > 24220 (BoS!)
        candles += bar(53, 24224.0, 24262.0, 24220.0, 24258.0)
        candles += bar(54, 24258.0, 24280.0, 24252.0, 24274.0) // Swing extreme = 24280.0
        // OTE levels from 24180..24280: 0.618 = 24218.2, 0.705 = 24209.5, 0.79 = 24201.0
        // Pullback into Golden Zone (tapping ~24208 near 0.705)
        candles += bar(55, 24274.0, 24275.0, 24242.0, 24245.0)
        candles += bar(56, 24245.0, 24248.0, 24220.0, 24224.0)
        candles += bar(57, 24224.0, 24226.0, 24208.0, 24211.0) // prev red inside OTE
        // Bullish engulfing candle inside OTE zone (open 24209, close 24232 swallows prev body 24211..24224)
        candles += bar(58, 24209.0, 24234.0, 24207.0, 24232.0, volume = 1800.0)

        val result = detector.detect(
            PatternDetectionContext(
                symbol = "NIFTY",
                segment = MarketSegment.NSE,
                timeframe = Timeframe.M5,
                closedCandles = candles
            )
        )

        assertEquals(1, result.signals.size)
        val sig = result.signals.first()
        assertEquals(PatternType.OTE_FIB_ENGULFING, sig.patternType)
        assertEquals(TradeSide.LONG, sig.side)
        assertEquals(24232.0, sig.entryPrice, 1e-6)
        assertTrue("SL should sit safely below 1.00 swing origin 24180", sig.stopLoss < 24180.0)
        assertEquals(sig.entryPrice + 2.0 * sig.riskDistance, sig.target1, 1e-6)
        assertEquals(sig.entryPrice + 3.0 * sig.riskDistance, sig.target2, 1e-6)
        val zone = sig.zone
        assertNotNull(zone)
        if (zone != null) {
            assertTrue(zone.low < zone.high)
        }
        assertTrue(sig.reasons.any { it.contains("0.705") })
    }

    @Test
    fun `bearish BoS followed by upward OTE bounce and bearish engulfing fires short setup`() {
        val candles = mutableListOf<Candle>()
        var price = 25000.0
        for (i in 0 until 48) {
            val open = price
            val close = price - 4.0
            val high = open + 2.0
            val low = close - 3.0
            candles += bar(i, open, high, low, close)
            price = close
        }
        // Prior swing low to break ~24780
        candles += bar(48, 24808.0, 24812.0, 24788.0, 24792.0)
        candles += bar(49, 24792.0, 24798.0, 24780.0, 24785.0) // Swing low = 24780
        candles += bar(50, 24785.0, 24806.0, 24784.0, 24802.0)
        // Swing origin high (1.00) = 24820
        candles += bar(51, 24802.0, 24820.0, 24800.0, 24810.0)
        // Bearish impulse breaking below 24780 down to 24720 (range 100 pts)
        candles += bar(52, 24810.0, 24812.0, 24774.0, 24776.0) // closes < 24780 (BoS!)
        candles += bar(53, 24776.0, 24780.0, 24738.0, 24742.0)
        candles += bar(54, 24742.0, 24745.0, 24720.0, 24726.0) // Swing extreme low = 24720
        // OTE levels 24720..24820: 0.618 = 24781.8, 0.705 = 24790.5, 0.79 = 24799.0
        candles += bar(55, 24726.0, 24758.0, 24725.0, 24755.0)
        candles += bar(56, 24755.0, 24778.0, 24752.0, 24774.0)
        candles += bar(57, 24774.0, 24792.0, 24772.0, 24789.0) // prev green inside OTE (taps 0.705)
        // Bearish engulfing candle rejecting OTE pocket
        candles += bar(58, 24791.0, 24794.0, 24766.0, 24768.0, volume = 1800.0)

        val result = detector.detect(
            PatternDetectionContext(
                symbol = "NIFTY",
                segment = MarketSegment.NSE,
                timeframe = Timeframe.M5,
                closedCandles = candles
            )
        )

        assertEquals(1, result.signals.size)
        val sig = result.signals.first()
        assertEquals(TradeSide.SHORT, sig.side)
        assertTrue("SL should sit safely above 1.00 swing origin 24820", sig.stopLoss > 24820.0)
        assertEquals(sig.entryPrice - 2.0 * sig.riskDistance, sig.target1, 1e-6)
        assertEquals(sig.entryPrice - 3.0 * sig.riskDistance, sig.target2, 1e-6)
    }

    @Test
    fun `choppy sideways market with flat EMAs suppresses OTE setup`() {
        val candles = (0 until 62).map { i ->
            val swing = if (i % 4 < 2) 12.0 else -12.0
            val base = 1000.0 + swing
            bar(i, base - 3.0, base + 8.0, base - 8.0, base + 3.0)
        }
        val result = detector.detect(
            PatternDetectionContext(
                symbol = "RELIANCE",
                segment = MarketSegment.NSE,
                timeframe = Timeframe.M5,
                closedCandles = candles
            )
        )
        assertTrue(result.signals.isEmpty())
    }
}
