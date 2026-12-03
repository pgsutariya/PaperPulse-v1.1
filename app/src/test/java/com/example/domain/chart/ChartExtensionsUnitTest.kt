package com.example.domain.chart

import com.example.data.signal.CandleAggregator
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalConfidence
import com.example.domain.signal.SignalContext
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalEngine
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.Timeframe
import com.example.domain.signal.TradeSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

class ChartExtensionsUnitTest {

    private val ist: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun makeSeries(
        prices: List<Double>,
        startEpochSec: Long = 1_735_689_600L, // 2025-01-01 00:00:00 UTC
        stepSec: Long = 300L
    ): List<Candle> = prices.mapIndexed { idx, close ->
        val open = if (idx == 0) close else prices[idx - 1]
        val high = maxOf(open, close) + 1.5
        val low = minOf(open, close) - 1.5
        Candle(
            timestamp = Instant.ofEpochSecond(startEpochSec + idx * stepSec),
            open = open,
            high = high,
            low = low,
            close = close,
            volume = 1_000.0 + idx * 50.0
        )
    }

    // -------------------------------------------------------------------------
    // 4.1 Bar Replay
    // -------------------------------------------------------------------------

    @Test
    fun `BarReplayEngine starts at picked IST date, steps one bar at a time, and pauses at end`() {
        val day1Start = LocalDate.of(2025, 1, 10).atTime(9, 15).atZone(ist).toInstant().epochSecond
        val day2Start = LocalDate.of(2025, 1, 11).atTime(9, 15).atZone(ist).toInstant().epochSecond

        val candlesDay1 = (0 until 25).map { i ->
            Candle(Instant.ofEpochSecond(day1Start + i * 300L), 100.0 + i, 102.0 + i, 99.0 + i, 101.0 + i, 500.0)
        }
        val candlesDay2 = (0 until 5).map { i ->
            Candle(Instant.ofEpochSecond(day2Start + i * 300L), 130.0 + i, 132.0 + i, 129.0 + i, 131.0 + i, 600.0)
        }
        val all = candlesDay1 + candlesDay2

        val day1Millis = LocalDate.of(2025, 1, 10).atStartOfDay(ist).toInstant().toEpochMilli()
        val started = BarReplayEngine.start(all, selectedDateMillis = day1Millis, dataSourceLabel = "Room local candle cache")

        assertTrue(started.isActive)
        assertFalse(started.isPlaying)
        assertEquals(24, started.currentIndex) // Last candle of day 1
        assertEquals(25, started.replayedCandles.size)
        assertEquals("Room local candle cache", started.dataSourceLabel)

        val stepped = BarReplayEngine.stepForward(started.copy(isPlaying = true))
        assertEquals(25, stepped.currentIndex)
        assertEquals(26, stepped.replayedCandles.size)
        assertTrue(stepped.isPlaying)

        val back = BarReplayEngine.stepBackward(stepped)
        assertEquals(24, back.currentIndex)
        assertFalse(back.isPlaying)

        // Advance to the final bar — must auto-pause
        var cursor = stepped.copy(isPlaying = true)
        repeat(10) { cursor = BarReplayEngine.stepForward(cursor) }
        assertEquals(all.lastIndex, cursor.currentIndex)
        assertFalse(cursor.isPlaying)
        assertFalse(cursor.canStepForward)
    }

    @Test
    fun `BarReplayEngine evaluateAdvisory runs SignalEngine strictly on replayed prefix`() {
        val candles = makeSeries((0 until 40).map { 100.0 + it * 0.5 })
        val started = BarReplayEngine.start(candles, selectedDateMillis = null)
        var capturedCount = -1
        val stubSignalEngine = object : SignalEngine {
            override fun evaluate(context: SignalContext): List<TradeSignal> {
                capturedCount = context.candlesByTimeframe[Timeframe.M5]?.size ?: 0
                return listOf(
                    TradeSignal(
                        id = "replay-sig-1",
                        symbol = context.symbol,
                        segment = context.segment,
                        strategy = SignalStrategy.INTRADAY,
                        direction = SignalDirection.LONG,
                        timeframe = Timeframe.M5,
                        entryPrice = context.currentLtp,
                        stopLoss = context.currentLtp.subtract(BigDecimal("2.0")),
                        target1 = context.currentLtp.add(BigDecimal("4.0")),
                        target2 = context.currentLtp.add(BigDecimal("6.0")),
                        confidence = SignalConfidence.HIGH,
                        riskRewardRatio = 2.0,
                        reasons = listOf("Replay test signal"),
                        generatedAt = context.now,
                        expiresAt = null
                    )
                )
            }
        }

        val outcome = BarReplayEngine.evaluateAdvisory(
            symbol = "RELIANCE",
            segment = MarketSegment.NSE,
            instrumentType = InstrumentType.STOCK,
            timeframe = Timeframe.M5,
            replayedCandles = started.replayedCandles,
            signalEngine = stubSignalEngine
        )

        assertEquals(started.replayedCandles.size, capturedCount)
        assertEquals(1, outcome.signals.size)
        assertEquals("replay-sig-1", outcome.signals.first().id)
    }

    // -------------------------------------------------------------------------
    // 4.2 Custom & second-based intervals
    // -------------------------------------------------------------------------

    @Test
    fun `Timeframe supports all Phase 4 intervals and gates second-based intervals to CRYPTO only`() {
        val requiredLabels = setOf("1s", "5s", "15s", "30s", "1m", "3m", "5m", "15m", "30m", "1H", "4H", "1D", "1W")
        val actualLabels = Timeframe.entries.map { it.label }.toSet()
        assertTrue("Missing timeframes: ${requiredLabels - actualLabels}", actualLabels.containsAll(requiredLabels))

        val subMinute = listOf(Timeframe.S1, Timeframe.S5, Timeframe.S15, Timeframe.S30)
        for (tf in subMinute) {
            assertTrue("${tf.label} should be sub-minute", tf.isSubMinute)
            assertTrue("${tf.label} should be enabled for CRYPTO", tf.isSupportedFor(MarketSegment.CRYPTO))
            assertFalse("${tf.label} must be disabled for NSE", tf.isSupportedFor(MarketSegment.NSE))
            assertFalse("${tf.label} must be disabled for BSE", tf.isSupportedFor(MarketSegment.BSE))
            assertFalse("${tf.label} must be disabled for MCX", tf.isSupportedFor(MarketSegment.MCX))
            assertFalse("${tf.label} must be disabled for US_STOCK", tf.isSupportedFor(MarketSegment.US_STOCK))
            assertFalse("${tf.label} must be disabled for FOREX", tf.isSupportedFor(MarketSegment.FOREX))
        }
        assertTrue(Timeframe.M1.isSupportedFor(MarketSegment.NSE))
        assertTrue(Timeframe.W1.isSupportedFor(MarketSegment.NSE))
    }

    @Test
    fun `CandleAggregator builds 1s and 5s candles for CRYPTO but skips them for NSE`() {
        val agg = CandleAggregator()
        agg.registerSegment("BTCUSDT", MarketSegment.CRYPTO)
        agg.registerSegment("RELIANCE", MarketSegment.NSE)

        val baseMs = 1_735_689_600_000L
        val cryptoEvents = mutableListOf<Timeframe>()
        val nseEvents = mutableListOf<Timeframe>()

        for (sec in 0..6) {
            val ts = baseMs + sec * 1_000L + 100L
            cryptoEvents += agg.onTick("BTCUSDT", 95_000.0 + sec * 10.0, 1.5, ts, signedVolume = 1.5).map { it.timeframe }
            nseEvents += agg.onTick("RELIANCE", 2_500.0 + sec, 100.0, ts).map { it.timeframe }
        }

        assertTrue("Expected completed 1s candles for CRYPTO", Timeframe.S1 in cryptoEvents)
        assertTrue("Expected completed 5s candles for CRYPTO", Timeframe.S5 in cryptoEvents)
        assertFalse("NSE must NOT emit 1s candles", Timeframe.S1 in nseEvents)
        assertFalse("NSE must NOT emit 5s candles", Timeframe.S5 in nseEvents)
        assertTrue(agg.getCandles("BTCUSDT")[Timeframe.S1].orEmpty().size >= 6)
        assertTrue(agg.getCandles("RELIANCE")[Timeframe.S1].orEmpty().isEmpty())
    }

    // -------------------------------------------------------------------------
    // 4.3 Spread charts
    // -------------------------------------------------------------------------

    @Test
    fun `SpreadChartCalculator computes valid RATIO and DIFFERENCE OHLC series and skips zero denominators`() {
        val baseSec = 1_735_689_600L
        val reliance = listOf(
            Candle(Instant.ofEpochSecond(baseSec), 2500.0, 2550.0, 2480.0, 2520.0, 1000.0),
            Candle(Instant.ofEpochSecond(baseSec + 300), 2520.0, 2580.0, 2500.0, 2560.0, 1200.0),
            Candle(Instant.ofEpochSecond(baseSec + 600), 2560.0, 2600.0, 2540.0, 2590.0, 900.0),
            Candle(Instant.ofEpochSecond(baseSec + 900), 2590.0, 2610.0, 2570.0, 2600.0, 800.0),
            Candle(Instant.ofEpochSecond(baseSec + 1200), 2600.0, 2640.0, 2580.0, 2620.0, 1100.0),
            Candle(Instant.ofEpochSecond(baseSec + 1500), 2620.0, 2650.0, 2600.0, 2640.0, 950.0)
        )
        val nifty = listOf(
            Candle(Instant.ofEpochSecond(baseSec), 25000.0, 25200.0, 24900.0, 25100.0, 5000.0),
            Candle(Instant.ofEpochSecond(baseSec + 300), 25100.0, 25300.0, 25000.0, 25200.0, 5200.0),
            Candle(Instant.ofEpochSecond(baseSec + 600), 25200.0, 25400.0, 25100.0, 25300.0, 5100.0),
            Candle(Instant.ofEpochSecond(baseSec + 900), 25300.0, 25500.0, 25200.0, 25400.0, 4900.0),
            Candle(Instant.ofEpochSecond(baseSec + 1200), 25400.0, 25600.0, 25300.0, 25500.0, 5300.0),
            // Zero-denominator bar must be safely skipped in RATIO mode
            Candle(Instant.ofEpochSecond(baseSec + 1500), 0.0, 0.0, 0.0, 0.0, 0.0)
        )

        val ratioSeries = SpreadChartCalculator.compute(reliance, nifty, SpreadMode.RATIO, BigDecimal.ONE)
        assertEquals(5, ratioSeries.size)
        assertEquals(2500.0 / 25000.0, ratioSeries.first().open, 1e-6)
        assertEquals(2520.0 / 25100.0, ratioSeries.first().close, 1e-6)
        ratioSeries.forEach { c ->
            assertTrue(c.high >= maxOf(c.open, c.close) - 1e-9)
            assertTrue(c.low <= minOf(c.open, c.close) + 1e-9)
        }

        val diffSeries = SpreadChartCalculator.compute(reliance, nifty, SpreadMode.DIFFERENCE, BigDecimal("0.1"))
        assertEquals(6, diffSeries.size)
        assertEquals(2500.0 - 0.1 * 25000.0, diffSeries.first().open, 1e-6)
        diffSeries.forEach { c ->
            assertTrue(c.high >= maxOf(c.open, c.close) - 1e-9)
            assertTrue(c.low <= minOf(c.open, c.close) + 1e-9)
        }
    }

    // -------------------------------------------------------------------------
    // 4.4 Exotic chart types
    // -------------------------------------------------------------------------

    @Test
    fun `ExoticChartTransformers produces valid monotonic OHLC candles for HA, Renko, Kagi, and Point & Figure`() {
        val zigZagPrices = listOf(
            100.0, 102.0, 105.0, 109.0, 113.0, 117.0, 121.0,
            118.0, 114.0, 109.0, 104.0, 99.0, 95.0,
            99.0, 104.0, 110.0, 116.0, 122.0, 128.0,
            123.0, 118.0, 112.0, 106.0, 101.0
        )
        val raw = makeSeries(zigZagPrices)

        // Heikin Ashi
        val ha = ExoticChartTransformers.transform(raw, ExoticChartType.HEIKIN_ASHI)
        assertEquals(raw.size, ha.size)
        val expectedFirstClose = (raw[0].open + raw[0].high + raw[0].low + raw[0].close) / 4.0
        assertEquals(expectedFirstClose, ha[0].close, 1e-6)
        assertValidMonotonicSeries("HeikinAshi", ha)

        // Plain Renko (brickSize = 2.0)
        val renko = ExoticChartTransformers.toRenko(raw, brickSize = 2.0)
        assertTrue("Expected multiple Renko bricks", renko.size >= 8)
        renko.forEach { brick ->
            assertEquals(2.0, abs(brick.close - brick.open), 1e-6)
        }
        assertValidMonotonicSeries("Renko", renko)

        // Kagi (reversalAmount = 4.0)
        val kagi = ExoticChartTransformers.toKagi(raw, reversalAmount = 4.0)
        assertTrue("Expected alternating Kagi legs", kagi.size >= 3)
        assertValidMonotonicSeries("Kagi", kagi)

        // Point & Figure (boxSize = 2.0, 3-box reversal)
        val pnf = ExoticChartTransformers.toPointAndFigure(raw, boxSize = 2.0, reversalBoxes = 3)
        assertTrue("Expected multiple P&F columns", pnf.size >= 3)
        assertValidMonotonicSeries("PointAndFigure", pnf)
    }

    private fun assertValidMonotonicSeries(name: String, candles: List<Candle>) {
        assertTrue("$name should not be empty", candles.isNotEmpty())
        var prevSec = Long.MIN_VALUE
        for (c in candles) {
            val sec = c.timestamp.epochSecond
            assertTrue("$name timestamps must be strictly increasing", sec > prevSec)
            prevSec = sec
            assertTrue("$name high >= max(O,C)", c.high >= maxOf(c.open, c.close) - 1e-9)
            assertTrue("$name low <= min(O,C)", c.low <= minOf(c.open, c.close) + 1e-9)
        }
    }
}
