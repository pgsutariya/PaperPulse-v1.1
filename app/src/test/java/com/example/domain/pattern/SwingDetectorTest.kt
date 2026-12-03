package com.example.domain.pattern

import com.example.domain.signal.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SwingDetectorTest {

    private val baseEpoch = Instant.parse("2026-11-10T03:45:00Z")

    private fun bar(index: Int, high: Double, low: Double, close: Double = (high + low) / 2.0): Candle =
        Candle(
            timestamp = baseEpoch.plusSeconds(index * 1800L),
            open = close,
            high = high,
            low = low,
            close = close,
            volume = 10_000.0
        )

    @Test
    fun detectSwings_identifiesConfirmedFractalsWithoutLookaheadOrEqualTopDuplicates() {
        // Peak at idx 2 & 3 (equal high 120 -> must fire once at idx 2), trough at idx 6 (low 90),
        // trailing peak at idx 9 (only 1 bar to right -> must NOT fire yet when rightBars = 2)
        val candles = listOf(
            bar(0, high = 105.0, low = 100.0),
            bar(1, high = 112.0, low = 104.0),
            bar(2, high = 120.0, low = 110.0), // Swing High (equal top with idx 3)
            bar(3, high = 120.0, low = 111.0), // Equal top -> should NOT duplicate
            bar(4, high = 114.0, low = 103.0),
            bar(5, high = 106.0, low = 96.0),
            bar(6, high = 100.0, low = 90.0),  // Swing Low
            bar(7, high = 108.0, low = 97.0),
            bar(8, high = 116.0, low = 104.0),
            bar(9, high = 130.0, low = 115.0), // Unconfirmed (only 1 bar to right)
            bar(10, high = 122.0, low = 112.0)
        )

        val highs = SwingDetector.detectSwingHighs(candles, leftBars = 2, rightBars = 2)
        val lows = SwingDetector.detectSwingLows(candles, leftBars = 2, rightBars = 2)

        assertEquals(listOf(2), highs.map { it.index })
        assertEquals(120.0, highs.first().price, 1e-9)
        assertEquals(listOf(6), lows.map { it.index })
        assertEquals(90.0, lows.first().price, 1e-9)
    }

    @Test
    fun classifyStructure_distinguishesBullishBearishAndRanging() {
        val bullSwings = listOf(
            SwingPoint(2, SwingType.LOW, 100.0, 1L, 2),
            SwingPoint(5, SwingType.HIGH, 110.0, 2L, 2),
            SwingPoint(8, SwingType.LOW, 104.0, 3L, 2),  // HL
            SwingPoint(11, SwingType.HIGH, 118.0, 4L, 2) // HH
        )
        assertEquals(MarketStructureState.BULLISH, SwingDetector.classifyStructure(bullSwings))

        val bearSwings = listOf(
            SwingPoint(2, SwingType.HIGH, 120.0, 1L, 2),
            SwingPoint(5, SwingType.LOW, 108.0, 2L, 2),
            SwingPoint(8, SwingType.HIGH, 115.0, 3L, 2), // LH
            SwingPoint(11, SwingType.LOW, 101.0, 4L, 2)  // LL
        )
        assertEquals(MarketStructureState.BEARISH, SwingDetector.classifyStructure(bearSwings))

        val mixedSwings = listOf(
            SwingPoint(2, SwingType.HIGH, 120.0, 1L, 2),
            SwingPoint(5, SwingType.LOW, 100.0, 2L, 2),
            SwingPoint(8, SwingType.HIGH, 125.0, 3L, 2), // HH
            SwingPoint(11, SwingType.LOW, 95.0, 4L, 2)   // LL (expanding range)
        )
        assertEquals(MarketStructureState.RANGING, SwingDetector.classifyStructure(mixedSwings))
    }

    @Test
    fun detectBreakOfStructure_emitsSingleBosPerBrokenConfirmedSwing() {
        val candles = listOf(
            bar(0, high = 102.0, low = 98.0, close = 100.0),
            bar(1, high = 106.0, low = 100.0, close = 105.0),
            bar(2, high = 112.0, low = 104.0, close = 110.0), // Swing High 112 (confirmed at bar 4)
            bar(3, high = 109.0, low = 103.0, close = 106.0),
            bar(4, high = 107.0, low = 101.0, close = 104.0), // Swing High 112 confirmed here
            bar(5, high = 115.0, low = 104.0, close = 114.0), // Bullish BoS above 112!
            bar(6, high = 118.0, low = 113.0, close = 117.0)  // Continuation -> must NOT re-emit same BoS
        )

        val breaks = SwingDetector.detectBreakOfStructure(candles, leftBars = 2, rightBars = 2)
        val bullBreaks = breaks.filter { it.direction == StructureBreakDirection.BULLISH }

        assertEquals(1, bullBreaks.size)
        assertEquals(5, bullBreaks.first().index)
        assertEquals(2, bullBreaks.first().brokenSwing.index)
        assertEquals(112.0, bullBreaks.first().brokenSwing.price, 1e-9)
        assertTrue(bullBreaks.first().breakClose > 112.0)
    }
}
