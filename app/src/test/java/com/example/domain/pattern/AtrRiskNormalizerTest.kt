package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The instrument-aware risk pass.
 *
 * Every expectation here was computed independently before the Kotlin was written. The arithmetic
 * that matters most is the R-multiple invariant: a detector's targets are its own judgement about
 * what its setup is worth, and a pass that widens a stop without moving them in step would silently
 * rewrite every detector's reward profile.
 */
class AtrRiskNormalizerTest {

    private fun signal(
        entry: Double,
        stop: Double,
        t1: Double,
        t2: Double,
        t3: Double,
        side: TradeSide = TradeSide.LONG,
        symbol: String = "RELIANCE"
    ) = PatternSignal(
        id = "s1",
        symbol = symbol,
        segment = MarketSegment.NSE,
        timeframe = Timeframe.M15,
        patternType = PatternType.HAMMER,
        side = side,
        barIndex = 20,
        signalTimestampMillis = 1_000L,
        entryPrice = entry,
        stopLoss = stop,
        target1 = t1,
        target2 = t2,
        target3 = t3,
        riskDistance = kotlin.math.abs(entry - stop),
        riskPercent = kotlin.math.abs(entry - stop) / entry * 100.0,
        confidenceScore = 70
    )

    /** Bars with a known, constant true range, so ATR(14) is exactly [range]. */
    private fun candlesWithAtr(range: Double, close: Double, count: Int = 30): List<Candle> =
        (0 until count).map { i ->
            Candle(
                timestamp = Instant.ofEpochMilli(1_000L + i * 60_000L),
                open = close,
                high = close + range / 2.0,
                low = close - range / 2.0,
                close = close,
                volume = 1_000.0
            )
        }

    // ------------------------------------------------------------------ too tight

    @Test
    fun `a stop sized for an equity is widened to suit a commodity`() {
        // CRUDEOIL at 6,000 with a 90-point ATR. A four-point stop is a fine equity stop and is
        // inside a single bar's noise here — the detector saw the structure correctly and had no
        // idea what the distance was worth.
        val before = signal(entry = 6_000.0, stop = 5_996.0, t1 = 6_008.0, t2 = 6_012.0, t3 = 6_016.0)
        val after = AtrRiskNormalizer.normalize(before, atr = 90.0, profile = InstrumentRiskProfile.MCX_COMMODITY)

        // minRisk = max(90 × 0.60, 6000 × 0.0018) = 54, so the risk goes 4 -> 54.
        assertEquals(5_946.0, after.stopLoss, 1e-9)
        assertEquals(54.0, after.riskDistance, 1e-9)
        assertEquals(6_108.0, after.target1, 1e-9)
        assertEquals(6_162.0, after.target2, 1e-9)
        assertEquals(6_216.0, after.target3, 1e-9)
    }

    @Test
    fun `widening a stop keeps the detector's own reward profile`() {
        val before = signal(entry = 6_000.0, stop = 5_996.0, t1 = 6_008.0, t2 = 6_012.0, t3 = 6_016.0)
        val after = AtrRiskNormalizer.normalize(before, 90.0, InstrumentRiskProfile.MCX_COMMODITY)

        // 2R, 3R, 4R before and after. This is the invariant: the pass is allowed an opinion about
        // how far the stop belongs, and none at all about what the setup is worth.
        assertEquals(2.0, (before.target1 - before.entryPrice) / before.riskDistance, 1e-9)
        assertEquals(2.0, (after.target1 - after.entryPrice) / after.riskDistance, 1e-9)
        assertEquals(3.0, (after.target2 - after.entryPrice) / after.riskDistance, 1e-9)
        assertEquals(4.0, (after.target3 - after.entryPrice) / after.riskDistance, 1e-9)
    }

    // ------------------------------------------------------------------ too wide

    @Test
    fun `a stop wider than the instrument's ATR band is pulled in`() {
        // Entry 1,000 with a 10-point ATR: maxRisk = 10 × 2.00 = 20, so a 30-point stop is cut.
        val after = AtrRiskNormalizer.normalize(
            signal(entry = 1_000.0, stop = 970.0, t1 = 1_060.0, t2 = 1_090.0, t3 = 1_120.0),
            atr = 10.0,
            profile = InstrumentRiskProfile.EQUITY
        )
        assertEquals(980.0, after.stopLoss, 1e-9)
        assertEquals(20.0, after.riskDistance, 1e-9)
        assertEquals(1_040.0, after.target1, 1e-9)
        assertEquals(1_060.0, after.target2, 1e-9)
        assertEquals(1_080.0, after.target3, 1e-9)
        assertEquals(2.0, after.riskPercent, 1e-9)
    }

    @Test
    fun `a short setup is rescaled on its own side of the entry`() {
        val after = AtrRiskNormalizer.normalize(
            signal(entry = 1_000.0, stop = 1_030.0, t1 = 940.0, t2 = 910.0, t3 = 880.0, side = TradeSide.SHORT),
            atr = 10.0,
            profile = InstrumentRiskProfile.EQUITY
        )
        assertEquals(1_020.0, after.stopLoss, 1e-9)
        assertEquals(960.0, after.target1, 1e-9)
        assertEquals(940.0, after.target2, 1e-9)
        assertEquals(920.0, after.target3, 1e-9)
        assertTrue("a short's targets must stay below the entry", after.target3 < after.entryPrice)
    }

    // ------------------------------------------------------------------ leave well alone

    @Test
    fun `a stop already inside the band is returned untouched`() {
        // Not merely equal — the same instance. The four detectors that already size through
        // MicroSLCalculator land here, and a copy would invite a second buffer being applied.
        val before = signal(entry = 1_000.0, stop = 990.0, t1 = 1_020.0, t2 = 1_030.0, t3 = 1_040.0)
        assertSame(before, AtrRiskNormalizer.normalize(before, 10.0, InstrumentRiskProfile.EQUITY))
    }

    @Test
    fun `the pass is idempotent, so running it twice cannot drift a stop`() {
        val once = AtrRiskNormalizer.normalize(
            signal(entry = 1_000.0, stop = 970.0, t1 = 1_060.0, t2 = 1_090.0, t3 = 1_120.0),
            10.0,
            InstrumentRiskProfile.EQUITY
        )
        assertSame(once, AtrRiskNormalizer.normalize(once, 10.0, InstrumentRiskProfile.EQUITY))
    }

    @Test
    fun `an FX pair is sized by its ATR and not by a percentage of price`() {
        // EURUSD: a 0.0004 percentage floor is 0.00043 here, while 0.45 × ATR is 0.0018. The ATR
        // term has to win, or the FX profile's floor would be doing the sizing instead of the
        // volatility — which is the comment on the FOREX profile, now asserted.
        val after = AtrRiskNormalizer.normalize(
            signal(entry = 1.0850, stop = 1.0849, t1 = 1.0852, t2 = 1.0854, t3 = 1.0856),
            atr = 0.0040,
            profile = InstrumentRiskProfile.FOREX
        )
        assertEquals(0.0018, after.riskDistance, 1e-12)
        assertEquals(1.0832, after.stopLoss, 1e-12)
    }

    // ------------------------------------------------------------------ no ATR

    @Test
    fun `without enough history there is no ATR, and nothing is rescaled`() {
        // Ten bars cannot produce an ATR(14). Leaving the signals alone is the honest answer:
        // substituting a percentage of price would put back exactly the instrument-blind sizing
        // this pass exists to remove.
        val signals = listOf(signal(6_000.0, 5_996.0, 6_008.0, 6_012.0, 6_016.0))
        val out = AtrRiskNormalizer.normalize(signals, candlesWithAtr(90.0, 6_000.0, count = 10), "CRUDEOIL", MarketSegment.MCX)
        assertSame(signals[0], out[0])
        assertNull(AtrRiskNormalizer.latestAtr(candlesWithAtr(90.0, 6_000.0, count = 10)))
    }

    @Test
    fun `a zero-risk signal is left alone rather than divided by`() {
        val before = signal(entry = 1_000.0, stop = 1_000.0, t1 = 1_020.0, t2 = 1_030.0, t3 = 1_040.0)
        assertSame(before, AtrRiskNormalizer.normalize(before, 10.0, InstrumentRiskProfile.EQUITY))
    }

    // ------------------------------------------------------------------ profile resolution

    @Test
    fun `the profile comes from the instrument, so one list of bars gives two answers`() {
        // The same stop on the same numbers, scanned as MCX and as NSE equity, must not be clamped
        // the same way. This is the whole point of the pass.
        val raw = signal(entry = 6_000.0, stop = 5_996.0, t1 = 6_008.0, t2 = 6_012.0, t3 = 6_016.0)
        val bars = candlesWithAtr(range = 90.0, close = 6_000.0)

        val asCommodity = AtrRiskNormalizer.normalize(listOf(raw), bars, "CRUDEOIL", MarketSegment.MCX).single()
        val asEquity = AtrRiskNormalizer.normalize(listOf(raw), bars, "RELIANCE", MarketSegment.NSE).single()

        assertEquals(54.0, asCommodity.riskDistance, 1e-9)
        // EQUITY: minRisk = max(90 × 0.35, 6000 × 0.0012) = 31.5.
        assertEquals(31.5, asEquity.riskDistance, 1e-9)
        assertTrue(asCommodity.riskDistance > asEquity.riskDistance)
    }

    @Test
    fun `ATR is read off the bars, so a constant-range history gives that range back`() {
        assertEquals(90.0, AtrRiskNormalizer.latestAtr(candlesWithAtr(90.0, 6_000.0))!!, 1e-9)
    }
}
