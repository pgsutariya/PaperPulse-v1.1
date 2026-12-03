package com.example.domain.scripting

import com.example.domain.chart.ChartDrawing
import com.example.domain.chart.DrawingOverlayCompiler
import com.example.domain.chart.DrawingToolType
import com.example.domain.indicators.ChainedTransformType
import com.example.domain.indicators.ExpandedIndicatorLibrary
import com.example.domain.indicators.IndicatorOnIndicatorEngine
import com.example.domain.signal.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.math.sin

/**
 * Pure-JVM unit tests for the Expanded Indicator Library (32+ indicators), Indicator-on-Indicator
 * pipeline, Lipi-style scripting engine, and Chart Drawing Tools compiler.
 */
class LipiScriptAndIndicatorsTest {

    private fun sampleCandles(count: Int = 80): List<Candle> {
        val baseEpoch = 1_730_000_000L
        return (0 until count).map { i ->
            val trend = 100.0 + i * 0.6 + sin(i * 0.35) * 4.5
            val open = trend - 0.4
            val close = trend + 0.5
            val high = maxOf(open, close) + 1.2
            val low = minOf(open, close) - 1.1
            Candle(
                timestamp = Instant.ofEpochSecond(baseEpoch + i * 900L),
                open = open,
                high = high,
                low = low,
                close = close,
                volume = 10_000.0 + (i % 7) * 1_500.0
            )
        }
    }

    @Test
    fun `expanded indicator library exposes 32 catalog indicators and computes valid series`() {
        val candles = sampleCandles(80)
        assertTrue(ExpandedIndicatorLibrary.CATALOG.size >= 30)

        val closes = candles.map { it.close }
        val sma20 = ExpandedIndicatorLibrary.sma(closes, 20)
        val ema12 = ExpandedIndicatorLibrary.ema(closes, 12)
        val hma16 = ExpandedIndicatorLibrary.hma(closes, 16)
        val rsi14 = ExpandedIndicatorLibrary.rsi(closes, 14)
        val bb = ExpandedIndicatorLibrary.bollingerBands(closes, 20, 2.0)
        val st = ExpandedIndicatorLibrary.supertrend(candles, 10, 3.0)
        val adx = ExpandedIndicatorLibrary.adx(candles, 14)
        val vwap = ExpandedIndicatorLibrary.vwap(candles)

        assertNotNull(sma20.last())
        assertNotNull(ema12.last())
        assertNotNull(hma16.last())
        assertTrue((rsi14.last() ?: -1.0) in 0.0..100.0)
        assertTrue((bb.upper.last() ?: 0.0) > (bb.lower.last() ?: Double.MAX_VALUE))
        assertNotNull(st.line.last())
        assertNotNull(adx.adx.last())
        assertNotNull(vwap.last())
    }

    @Test
    fun `indicator on indicator engine chains EMA over RSI`() {
        val candles = sampleCandles(80)
        val result = IndicatorOnIndicatorEngine.compute(
            candles = candles,
            baseIndicatorId = "rsi",
            basePeriod = 14,
            chainedTransform = ChainedTransformType.EMA,
            chainedPeriod = 9
        )

        assertEquals("RSI(14)", result.baseLabel)
        assertEquals("EMA(RSI(14), 9)", result.chainedLabel)
        assertFalse(result.isPriceOverlay)
        assertTrue((result.baseSeries.last() ?: -1.0) in 0.0..100.0)
        assertTrue((result.chainedSeries.last() ?: -1.0) in 0.0..100.0)
    }

    @Test
    fun `lipi script engine executes nested indicator-on-indicator script, plots, and alerts`() {
        val candles = sampleCandles(80)
        val script = """
            //@version=1
            indicator("EMA & Smoothed RSI Test", overlay=true)
            fast = ema(close, 5)
            slow = ema(close, 15)
            smoothedRsi = sma(rsi(close, 14), 9)
            plot(fast, "Fast EMA", "#22C55E")
            plot(slow, "Slow EMA", "#F59E0B")
            plot(smoothedRsi, "Smoothed RSI", "#38BDF8")
            alertcondition(crossover(fast, slow), "Bull Cross", "Fast crossed above slow")
        """.trimIndent()

        val result = LipiScriptEngine.execute(script, candles)

        assertTrue("Expected zero errors but got ${result.errors}", result.isSuccess)
        assertEquals("EMA & Smoothed RSI Test", result.scriptName)
        assertTrue(result.isOverlay)
        assertEquals(3, result.plots.size)
        assertEquals("Fast EMA", result.plots[0].title)
        assertNotNull(result.plots[0].values.last())
        assertNotNull(result.plots[2].values.last())
    }

    @Test
    fun `lipi script engine reports clear line-numbered syntax errors`() {
        val candles = sampleCandles(30)
        val badScript = """
            //@version=1
            x = unknown_func(close, 10)
        """.trimIndent()

        val result = LipiScriptEngine.execute(badScript, candles)

        assertFalse(result.isSuccess)
        assertTrue(result.errors.first().contains("Line 2"))
    }

    @Test
    fun `drawing overlay compiler expands fibonacci retracement into 7 exact levels`() {
        val fib = ChartDrawing(
            id = "fib1",
            symbol = "RELIANCE",
            tool = DrawingToolType.FIB_RETRACEMENT,
            label = "Swing Fib",
            priceStart = BigDecimal("2000.00"),
            priceEnd = BigDecimal("1000.00")
        )
        val hLine = ChartDrawing(
            id = "hl1",
            symbol = "RELIANCE",
            tool = DrawingToolType.HORIZONTAL_LINE,
            label = "Support",
            priceStart = BigDecimal("1500.00")
        )

        val compiled = DrawingOverlayCompiler.compile(listOf(fib, hLine))

        assertEquals(8, compiled.horizontalLevels.size) // 7 fib levels + 1 horizontal line
        val fib50 = compiled.horizontalLevels.first { it.label.contains("50.0%") }
        assertEquals(BigDecimal("1500.00"), fib50.price)
        val fib618 = compiled.horizontalLevels.first { it.label.contains("61.8%") }
        assertEquals(BigDecimal("1382.00"), fib618.price)
    }
}
