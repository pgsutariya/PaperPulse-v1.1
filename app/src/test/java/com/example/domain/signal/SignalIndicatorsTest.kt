package com.example.domain.signal

import com.example.domain.model.MarketSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

/**
 * The shared indicator cache.
 *
 * The first group of tests is the one that matters: every evaluator was switched from calling
 * [TechnicalIndicators] directly to asking the cache, so the cache has to return exactly what the
 * direct call returned. A cache that is merely close would quietly change which setups fire.
 */
class SignalIndicatorsTest {

    private fun candles(count: Int, seed: Double = 100.0): List<Candle> {
        val base = Instant.parse("2026-05-04T04:00:00Z")
        // Deterministic but not monotonic: a straight line makes too many indicators degenerate
        // (zero ATR, RSI pinned at 100) to tell a right answer from a wrong one.
        return (0 until count).map { i ->
            val drift = seed + i * 0.6
            val wobble = kotlin.math.sin(i / 3.0) * 4.0
            val close = drift + wobble
            Candle(
                timestamp = base.plusSeconds(i * 300L),
                open = close - wobble * 0.3,
                high = close + 2.0 + kotlin.math.abs(wobble) * 0.1,
                low = close - 2.0 - kotlin.math.abs(wobble) * 0.1,
                close = close,
                volume = 1_000.0 + i * 7.0
            )
        }
    }

    private val bars = candles(240)
    private val indicators = SignalIndicators(mapOf(Timeframe.M5 to bars))

    @Test
    fun `every cached series equals the direct TechnicalIndicators call`() {
        val closes = bars.map { it.close }
        assertEquals(closes, indicators.closes(Timeframe.M5))
        assertEquals(TechnicalIndicators.sma(closes, 20), indicators.sma(Timeframe.M5, 20))
        assertEquals(TechnicalIndicators.ema(closes, 50), indicators.ema(Timeframe.M5, 50))
        assertEquals(TechnicalIndicators.ema(closes, 200), indicators.ema(Timeframe.M5, 200))
        assertEquals(TechnicalIndicators.rsi(closes, 14), indicators.rsi(Timeframe.M5, 14))
        assertEquals(TechnicalIndicators.atr(bars, 14), indicators.atr(Timeframe.M5, 14))
        assertEquals(
            TechnicalIndicators.macd(closes, 12, 26, 9),
            indicators.macd(Timeframe.M5, 12, 26, 9)
        )
        assertEquals(TechnicalIndicators.heikinAshi(bars), indicators.heikinAshi(Timeframe.M5))
        assertEquals(
            TechnicalIndicators.bollingerBands(closes, 20, 2.0),
            indicators.bollingerBands(Timeframe.M5, 20, 2.0)
        )
        assertEquals(
            TechnicalIndicators.stochastic(bars, 14, 3),
            indicators.stochastic(Timeframe.M5, 14, 3)
        )
        assertEquals(TechnicalIndicators.williamsR(bars, 14), indicators.williamsR(Timeframe.M5, 14))
    }

    @Test
    fun `the default parameters match the ones the direct calls use`() {
        // Several call sites pass no parameters at all — macd(tf), rsi(tf), atr(tf) — so the two
        // sets of default arguments have to agree or those evaluators silently change behaviour.
        val closes = bars.map { it.close }
        assertEquals(TechnicalIndicators.macd(closes), indicators.macd(Timeframe.M5))
        assertEquals(TechnicalIndicators.rsi(closes), indicators.rsi(Timeframe.M5))
        assertEquals(TechnicalIndicators.atr(bars), indicators.atr(Timeframe.M5))
    }

    @Test
    fun `asking twice computes once and hands back the same list`() {
        val fresh = SignalIndicators(mapOf(Timeframe.M5 to bars))
        assertEquals("a new cache should hold nothing", 0, fresh.computedSeriesCount)

        val first = fresh.ema(Timeframe.M5, 21)
        // Two entries, not one: the EMA series and the closes list it was built from.
        assertEquals(2, fresh.computedSeriesCount)

        val second = fresh.ema(Timeframe.M5, 21)
        assertSame("a second call recomputed the series", first, second)
        assertEquals("a second call added a cache entry", 2, fresh.computedSeriesCount)
    }

    @Test
    fun `each accessor works as the very first call on a cold cache`() {
        // This is the regression test for a crash CI caught and these tests did not. Every
        // closes-derived accessor used to call the cached `closes` from inside its own
        // computeIfAbsent lambda, which re-enters the map; ConcurrentHashMap throws
        // IllegalStateException when it notices, but only when the two keys land in the same bin.
        // So it depended on hash layout and on which evaluator asked first — the suite happened to
        // warm `closes` up before anything else, and an evaluator in another test did not.
        //
        // Each accessor gets its own cache here so that each one is genuinely the first call.
        fun cold() = SignalIndicators(mapOf(Timeframe.M5 to bars))
        assertEquals(240, cold().closes(Timeframe.M5).size)
        assertEquals(240, cold().sma(Timeframe.M5, 20).size)
        assertEquals(240, cold().ema(Timeframe.M5, 50).size)
        assertEquals(240, cold().rsi(Timeframe.M5, 14).size)
        assertEquals(240, cold().atr(Timeframe.M5, 14).size)
        assertEquals(240, cold().macd(Timeframe.M5).size)
        assertEquals(240, cold().heikinAshi(Timeframe.M5).size)
        assertEquals(240, cold().bollingerBands(Timeframe.M5, 20, 2.0).size)
        assertEquals(240, cold().stochastic(Timeframe.M5, 14, 3).size)
        assertEquals(240, cold().williamsR(Timeframe.M5, 14).size)
    }

    @Test
    fun `parameters and timeframes are part of the identity`() {
        val fresh = SignalIndicators(
            mapOf(Timeframe.M5 to bars, Timeframe.M15 to candles(120, seed = 250.0))
        )
        val m5e9 = fresh.ema(Timeframe.M5, 9)
        val m5e21 = fresh.ema(Timeframe.M5, 21)
        val m15e9 = fresh.ema(Timeframe.M15, 9)
        assertNotSame(m5e9, m5e21)
        assertNotSame(m5e9, m15e9)
        // Same indicator, same period, different bars must not collide.
        assertTrue(
            "M5 and M15 EMA(9) came back identical",
            m5e9.last() != m15e9.last()
        )
    }

    @Test
    fun `a timeframe with no candles yields empty series instead of throwing`() {
        val empty = SignalIndicators(mapOf(Timeframe.M5 to bars))
        assertTrue(empty.closes(Timeframe.D1).isEmpty())
        assertTrue(empty.ema(Timeframe.D1, 50).isEmpty())
        assertTrue(empty.atr(Timeframe.D1, 14).isEmpty())
        assertTrue(empty.heikinAshi(Timeframe.D1).isEmpty())
    }

    /**
     * Two NSE sessions of M15 bars: 25 on Monday (09:15-15:30 IST is 03:45-10:00 UTC) and 10 on
     * Tuesday. Monday trades around 100 and Tuesday around 140, so a VWAP that leaks Monday into
     * Tuesday is far from one that does not, and the assertions cannot pass by coincidence.
     */
    private fun twoSessions(): List<Candle> {
        val monday = Instant.parse("2026-05-04T03:45:00Z")
        val tuesday = Instant.parse("2026-05-05T03:45:00Z")
        fun bar(at: Instant, close: Double, volume: Double) =
            Candle(at, open = close - 0.5, high = close + 1.0, low = close - 1.0, close = close, volume = volume)
        val day1 = (0 until 25).map { bar(monday.plusSeconds(it * 900L), 100.0 + (it % 3), 1_000.0) }
        val day2 = (0 until 10).map { bar(tuesday.plusSeconds(it * 900L), 140.0 + it, 500.0 + it * 50.0) }
        return day1 + day2
    }

    @Test
    fun `session VWAP resets at the open instead of reaching into yesterday`() {
        val bars = twoSessions()
        val cache = SignalIndicators(mapOf(Timeframe.M15 to bars), MarketSegment.NSE)

        // Expected: Tuesday's bars only.
        val tuesday = bars.takeLast(10)
        val expected = tuesday.sumOf { (it.high + it.low + it.close) / 3.0 * it.volume } /
            tuesday.sumOf { it.volume }
        val actual = cache.sessionVwap(Timeframe.M15).last()!!.vwap
        assertEquals(expected, actual, 1e-9)

        // And the first Tuesday bar is a fresh start: its VWAP is just its own typical price.
        val firstTuesday = bars[25]
        assertEquals(
            (firstTuesday.high + firstTuesday.low + firstTuesday.close) / 3.0,
            cache.sessionVwap(Timeframe.M15)[25]!!.vwap,
            1e-9
        )
    }

    @Test
    fun `the rolling window this replaced really did leak the prior session`() {
        // Pins why the switch was made, not just what it does: the old call over the last 50 bars
        // pulls Monday in and lands far below anything Tuesday traded at.
        val bars = twoSessions()
        val rolling = TechnicalIndicators.vwap(bars.takeLast(50)).last()!!
        val session = SignalIndicators(mapOf(Timeframe.M15 to bars), MarketSegment.NSE)
            .sessionVwap(Timeframe.M15).last()!!.vwap
        val tuesdayLow = bars.takeLast(10).minOf { it.low }
        assertTrue("rolling VWAP $rolling should sit below Tuesday's range", rolling < tuesdayLow)
        assertTrue("session VWAP $session should sit inside Tuesday's range", session >= tuesdayLow)
    }

    @Test
    fun `session VWAP is cached like everything else and safe on a cold cache`() {
        val cache = SignalIndicators(mapOf(Timeframe.M15 to twoSessions()), MarketSegment.NSE)
        val first = cache.sessionVwap(Timeframe.M15)
        assertSame(first, cache.sessionVwap(Timeframe.M15))
        assertEquals(35, first.size)
    }

    @Test
    fun `the context hands its own segment to the cache`() {
        val bars = twoSessions()
        val context = SignalContext(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            candlesByTimeframe = mapOf(Timeframe.M15 to bars),
            currentLtp = BigDecimal("145.00"),
            now = bars.last().timestamp
        )
        val direct = SignalIndicators(mapOf(Timeframe.M15 to bars), MarketSegment.NSE)
        assertEquals(
            direct.sessionVwap(Timeframe.M15).last()!!.vwap,
            context.indicators.sessionVwap(Timeframe.M15).last()!!.vwap,
            1e-12
        )
    }

    @Test
    fun `the cache hangs off the context and a copy does not inherit it`() {
        val context = SignalContext(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            candlesByTimeframe = mapOf(Timeframe.M5 to bars),
            currentLtp = BigDecimal("24000.00"),
            now = Instant.parse("2026-05-04T06:00:00Z")
        )
        val series = context.indicators.ema(Timeframe.M5, 21)
        assertSame("the context handed out a different cache on the second read", series, context.indicators.ema(Timeframe.M5, 21))

        // `indicators` is declared in the class body, so it is outside the generated equals and
        // copy. A copy therefore starts empty, which is the point: it may carry different candles.
        val copy = context.copy(candlesByTimeframe = mapOf(Timeframe.M5 to candles(60, seed = 10.0)))
        assertEquals(0, copy.indicators.computedSeriesCount)
        assertEquals(60, copy.indicators.closes(Timeframe.M5).size)
        assertEquals(context, context.copy())
    }
}
