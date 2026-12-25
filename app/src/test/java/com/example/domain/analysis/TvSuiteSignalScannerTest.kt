package com.example.domain.analysis

import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.temporal.ChronoUnit

class TvSuiteSignalScannerTest {

    private fun testInstrument(symbol: String = "NIFTY", segment: MarketSegment = MarketSegment.NSE): Instrument =
        Instrument(
            symbol = symbol,
            displayName = symbol,
            segment = segment,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = BigDecimal("0.05"),
            ltp = BigDecimal("100.00"),
            previousClose = BigDecimal("99.00"),
            dayHigh = BigDecimal("102.00"),
            dayLow = BigDecimal("98.00"),
            volume = 100000L
        )

    private fun buildBreakoutCandles(): List<Candle> {
        val base = Instant.parse("2026-12-23T03:45:00Z")
        val list = mutableListOf<Candle>()
        var p = 100.0
        for (i in 0 until 45) {
            val step = when {
                i < 25 -> -0.35
                i < 40 -> 0.95
                else -> -0.2
            }
            val open = p
            val close = p + step
            list += Candle(
                timestamp = base.plus(i * 15L, ChronoUnit.MINUTES),
                open = open,
                high = maxOf(open, close) + 0.5,
                low = minOf(open, close) - 0.5,
                close = close,
                volume = if (i in 25..30) 2800.0 else 1100.0,
                delta = if (step >= 0) 400.0 else -300.0
            )
            p = close
        }
        // Append large bearish mother bar + pin-bar inside bar + breakdown trigger
        list += Candle(base.plus(45 * 15L, ChronoUnit.MINUTES), p + 2.0, p + 2.2, p - 4.0, p - 3.6, 3000.0, delta = -1200.0)
        list += Candle(base.plus(46 * 15L, ChronoUnit.MINUTES), p - 3.2, p - 1.2, p - 3.7, p - 3.4, 900.0, delta = -150.0)
        list += Candle(base.plus(47 * 15L, ChronoUnit.MINUTES), p - 3.4, p - 3.1, p - 6.0, p - 5.6, 2600.0, delta = -950.0)
        return list
    }

    @Test
    fun scanInstrument_emitsValidNormalizedItemsWithinRecency() {
        val inst = testInstrument()
        val candles = buildBreakoutCandles()
        val items = TvSuiteSignalScanner.scanInstrument(inst, candles, Timeframe.M15, maxRecencyBars = 12)
        assertTrue("Expected at least one TV Suite signal", items.isNotEmpty())
        items.forEach { item ->
            assertEquals("NIFTY", item.symbol)
            assertTrue("barsAgo must respect recency cap", item.barsAgo in 0..12)
            assertTrue("Score must be 0..100", item.score in 0..100)
            assertTrue("R:R must be non-negative", item.rr >= 0.0)
        }
        // Should detect Inside Bar Pro short signal
        assertTrue(items.any { it.source == TvSuiteSource.INSIDE_BAR_PRO })
    }

    @Test
    fun sortItems_prioritizesFreshAndHighScore() {
        val freshHigh = TvSuiteSignalItem(
            id = "1", symbol = "A", displayName = "A", assetGroup = VwapAssetGroup.INDIA,
            timeframe = Timeframe.M15, tickSize = 0.05, source = TvSuiteSource.PRECISION_SNIPER,
            isLong = true, grade = "A+", score = 88, entryPrice = 100.0, stopLoss = 98.0,
            target1 = 104.0, rr = 2.0, barsAgo = 1, badgeLine = "A+", summaryLine = "fresh"
        )
        val freshLow = freshHigh.copy(id = "2", symbol = "B", score = 62, grade = "B")
        val staleHigh = freshHigh.copy(id = "3", symbol = "C", score = 95, barsAgo = 6)

        val sorted = TvSuiteSignalScanner.sortItems(listOf(staleHigh, freshLow, freshHigh))
        assertEquals(listOf("1", "2", "3"), sorted.map { it.id })
    }

    @Test
    fun scanInstrument_returnsEmptyForShortHistory() {
        val inst = testInstrument()
        val base = Instant.parse("2026-12-23T03:45:00Z")
        val shortList = (0 until 10).map { i ->
            Candle(base.plus(i * 5L, ChronoUnit.MINUTES), 100.0, 101.0, 99.0, 100.5, 1000.0)
        }
        assertTrue(TvSuiteSignalScanner.scanInstrument(inst, shortList, Timeframe.M5).isEmpty())
    }
}
