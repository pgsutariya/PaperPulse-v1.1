package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Tests for the setups ported from the *Master Institutional Supply-Demand & Price Action Trading
 * Systems* manual: the shared displacement-purity filters (§1, §7.3), the Central Zone Concept
 * (§3.1), the 30 EMA Dual-Model System (§3.2), the 2-candle body seam scalp (§3.5) and the
 * PDH/PDL Turtle Soup sweep (§4.3).
 */
class InstitutionalManualSetupsTest {

    private val base: Instant = Instant.ofEpochSecond(1_767_225_600L) // 2026-01-01T00:00:00Z

    private fun candle(
        index: Int,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        stepSeconds: Long = 300L,
        volume: Double = 50_000.0
    ): Candle = Candle(
        timestamp = base.plusSeconds(index * stepSeconds),
        open = open,
        high = high,
        low = low,
        close = close,
        volume = volume
    )

    private fun context(
        candles: List<Candle>,
        timeframe: Timeframe = Timeframe.M5,
        symbol: String = "BTCUSDT",
        segment: MarketSegment = MarketSegment.CRYPTO
    ) = PatternDetectionContext(
        symbol = symbol,
        segment = segment,
        timeframe = timeframe,
        closedCandles = candles
    )

    // ------------------------------------------------------------------ §1 / §7.3 purity filters

    @Test
    fun `a clean dominant body is a Marubozu and not a Neutral Marubozu`() {
        // Range 2.2, body 2.0 (91%), 4.5% wicks per side.
        val marubozu = candle(0, open = 100.0, high = 102.1, low = 99.9, close = 102.0)
        assertTrue(InstitutionalCandleFilters.isMarubozu(marubozu, averageRange = 2.0))
        assertFalse(InstitutionalCandleFilters.isNeutralMarubozu(marubozu, averageRange = 2.0))
        assertTrue(InstitutionalCandleFilters.qualifiesAsDisplacement(marubozu, averageRange = 2.0))
    }

    @Test
    fun `a solid directional candle with small symmetric wicks is still tradable displacement`() {
        // Regression guard: a 78% body with ~11% wicks on each side is a genuine momentum candle.
        // An over-eager symmetry rule would classify it as a Neutral Marubozu and silently
        // disqualify every setup that maps a zone from it.
        val solid = candle(0, open = 151.5, high = 152.0, low = 147.5, close = 148.0)
        assertFalse(InstitutionalCandleFilters.isNeutralMarubozu(solid, averageRange = 3.2))
    }

    @Test
    fun `symmetric wicks around a small body are a Neutral Marubozu`() {
        // Range 8.0, body 1.0 (12.5%), upper wick 37.5%, lower wick 50% - the market probed both
        // sides and settled, which the manual bars from mapping an OCL, CZC or 30 EMA cross.
        val neutral = candle(0, open = 100.0, high = 104.0, low = 96.0, close = 101.0)
        assertTrue(InstitutionalCandleFilters.isNeutralMarubozu(neutral, averageRange = 3.0))
        assertFalse(InstitutionalCandleFilters.qualifiesAsDisplacement(neutral, averageRange = 3.0))
    }

    @Test
    fun `a range blow-out with a collapsed body is rejected as a news spike`() {
        // Range 10.0 against a 2.0 average (5x) with a 10% body.
        val spike = candle(0, open = 100.0, high = 108.0, low = 98.0, close = 101.0)
        assertTrue(InstitutionalCandleFilters.isNeutralMarubozu(spike, averageRange = 2.0))
    }

    @Test
    fun `compressed indecision prints are awareness candles`() {
        val doji = candle(0, open = 100.0, high = 100.4, low = 99.7, close = 100.05)
        assertTrue(InstitutionalCandleFilters.isAwarenessCandle(doji, averageRange = 2.0))
        // A wide-range candle is never an awareness candle, however small its body.
        val wide = candle(1, open = 100.0, high = 106.0, low = 94.0, close = 100.2)
        assertFalse(InstitutionalCandleFilters.isAwarenessCandle(wide, averageRange = 2.0))
    }

    @Test
    fun `center-cross only accepts a level inside the central half of the body`() {
        val body = candle(0, open = 98.0, high = 102.1, low = 97.9, close = 102.0)
        assertTrue("mid-body must cross", InstitutionalCandleFilters.isCenterCross(body, 100.0))
        assertFalse("top-edge skim is a retail trap", InstitutionalCandleFilters.isCenterCross(body, 101.5))
        assertFalse("bottom-edge skim is a retail trap", InstitutionalCandleFilters.isCenterCross(body, 98.5))
        assertNull("level outside the body has no penetration", InstitutionalCandleFilters.bodyPenetration(body, 105.0))
    }

    // ------------------------------------------------------------------ §3.1 Central Zone Concept

    /**
     * 18 bearish filler bars (range 2.0) → 3 green Marubozu impulse candles → a single red
     * interrupting candle (the Central Order Block, 104.9–106.1) → one green inside bar → a
     * breakout candle whose whole body closes above the box.
     */
    private fun centralZoneFixture(interruptionIsDoubled: Boolean): List<Candle> {
        val out = mutableListOf<Candle>()
        for (i in 0 until 18) {
            out += candle(i, open = 100.2, high = 101.0, low = 99.0, close = 100.0)
        }
        out += candle(18, open = 100.0, high = 102.1, low = 99.9, close = 102.0)
        out += candle(19, open = 102.0, high = 104.1, low = 101.9, close = 104.0)
        out += candle(20, open = 104.0, high = 106.1, low = 103.9, close = 106.0)
        // The single opposite candle that defines the zone.
        out += candle(21, open = 106.0, high = 106.1, low = 104.9, close = 105.0)
        out += if (interruptionIsDoubled) {
            // A second red candle means the pause is no longer a *single* opposite candle.
            candle(22, open = 105.0, high = 105.2, low = 104.4, close = 104.6)
        } else {
            candle(22, open = 105.0, high = 105.6, low = 104.95, close = 105.4)
        }
        out += candle(23, open = 106.5, high = 107.6, low = 106.3, close = 107.5)
        return out
    }

    @Test
    fun `central zone fires a continuation entry when a full body closes beyond the box`() {
        val candles = centralZoneFixture(interruptionIsDoubled = false)
        val result = CentralZoneDetector().detect(context(candles))

        val signal = result.signals.firstOrNull()
        assertNotNull("Expected a Central Zone continuation signal", signal)
        signal!!
        assertEquals(PatternType.COB, signal.patternType)
        assertEquals(TradeSide.LONG, signal.side)
        assertFalse("Breakout is the first entry, not a mitigation tap", signal.isSecondEntry)
        // Manual: enter on the close of the candle that breaks the box with its full body, with the
        // stop at that candle's own low.
        assertEquals(107.5, signal.entryPrice, 1e-9)
        assertEquals(106.3, signal.stopLoss, 1e-9)
        // Impulse leg = 106.1 - 99.9 = 6.2, projected from the box boundary 106.1.
        assertEquals(112.3, signal.target1, 1e-9)
        assertEquals(118.5, signal.target2, 1e-9)

        val zone = signal.zone
        assertNotNull(zone)
        assertEquals("Zone spans the High to the Low of the interrupting candle", 106.1, zone!!.high, 1e-9)
        assertEquals(104.9, zone.low, 1e-9)
    }

    @Test
    fun `central zone rejects a pause made of two opposite candles`() {
        val candles = centralZoneFixture(interruptionIsDoubled = true)
        val result = CentralZoneDetector().detect(context(candles))
        assertTrue(
            "The manual requires a single interrupting candle",
            result.signals.isEmpty()
        )
    }

    @Test
    fun `central zone stays off unsupported timeframes`() {
        val candles = centralZoneFixture(interruptionIsDoubled = false)
        val result = CentralZoneDetector().detect(context(candles, timeframe = Timeframe.D1))
        assertTrue(result.signals.isEmpty())
        assertTrue(result.zones.isEmpty())
    }

    // ------------------------------------------------------------------ §3.2 30 EMA Dual-Model

    /** 32 flat bars pin the 30 EMA at 100.00, then one candle straddles it. */
    private fun ema30Fixture(
        open: Double,
        high: Double,
        low: Double,
        close: Double
    ): List<Candle> {
        val out = mutableListOf<Candle>()
        for (i in 0 until 32) {
            out += candle(i, open = 100.0, high = 100.5, low = 99.5, close = 100.0)
        }
        out += candle(32, open = open, high = high, low = low, close = close)
        return out
    }

    @Test
    fun `30 EMA model A fires when the average slices the centre of a Marubozu body`() {
        // EMA30 settles at 100.00 then prints 100.129 on the signal bar, which sits 53% up the
        // 98.0-102.0 body.
        val candles = ema30Fixture(open = 98.0, high = 102.1, low = 97.9, close = 102.0)
        val result = Ema30DualModelDetector().detect(context(candles))

        val signal = result.signals.firstOrNull()
        assertNotNull("Expected a 30 EMA Center-Cross signal", signal)
        signal!!
        assertEquals(PatternType.EMA30_DUAL, signal.patternType)
        assertEquals(TradeSide.LONG, signal.side)
        assertEquals(102.0, signal.entryPrice, 1e-9)
        // Stop sits just beyond the opposite Marubozu boundary (97.9 less a 0.12 x avgRange buffer).
        assertTrue("Stop must sit below the Marubozu low", signal.stopLoss < 97.9)
        // Mandatory 1:2 minimum expanding to 1:3.
        val risk = signal.entryPrice - signal.stopLoss
        assertEquals(signal.entryPrice + 2.0 * risk, signal.target1, 1e-6)
        assertEquals(signal.entryPrice + 3.0 * risk, signal.target2, 1e-6)
        assertTrue(signal.id.contains(Ema30Model.CENTER_CROSS.name))
    }

    @Test
    fun `30 EMA rejects an edge skim even when the candle is a clean Marubozu`() {
        // Same shape, but the EMA lands 84% up the body: the manual calls this a retail trap.
        val candles = ema30Fixture(open = 99.0, high = 100.3, low = 98.9, close = 100.2)
        assertTrue(
            "Fixture must still be a Marubozu so the center-cross rule is what rejects it",
            InstitutionalCandleFilters.isMarubozu(candles.last(), averageRange = 1.0)
        )
        val result = Ema30DualModelDetector().detect(context(candles))
        assertTrue("Edge skim must not produce a signal", result.signals.isEmpty())
    }

    // ------------------------------------------------------------------ §3.5 body seam scalp

    @Test
    fun `body seam scalp fires on a hammer sweep of the second candle close`() {
        val out = mutableListOf<Candle>()
        for (i in 0 until 16) {
            out += candle(i, open = 100.1, high = 100.5, low = 99.5, close = 100.0)
        }
        // Anchor: two consecutive solid green candles; the seam is the close of the second (102.0).
        out += candle(16, open = 100.0, high = 101.1, low = 99.9, close = 101.0)
        out += candle(17, open = 101.0, high = 102.1, low = 100.9, close = 102.0)
        // Price leaves the seam and drifts back, without any body closing through it.
        out += candle(18, open = 102.6, high = 103.0, low = 102.0, close = 102.1)
        out += candle(19, open = 102.1, high = 102.2, low = 102.0, close = 102.05)
        // Sweep: wick pierces 102.0, body closes back above it, elongated lower wick.
        out += candle(20, open = 102.3, high = 102.6, low = 100.9, close = 102.5)

        val result = BodySeamScalpDetector().detect(context(out))
        val signal = result.signals.firstOrNull()
        assertNotNull("Expected a body-seam sweep signal", signal)
        signal!!
        assertEquals(PatternType.BODY_SEAM, signal.patternType)
        assertEquals(TradeSide.LONG, signal.side)
        assertEquals(102.5, signal.entryPrice, 1e-9)
        assertTrue("Stop must sit beneath the sweep wick", signal.stopLoss < 100.9)
        // Measured move: the anchor candle's own 1.00 body height projected from the entry.
        assertEquals(103.5, signal.target1, 1e-9)
    }

    @Test
    fun `body seam scalp ignores a retest whose body closes through the seam`() {
        val out = mutableListOf<Candle>()
        for (i in 0 until 16) {
            out += candle(i, open = 100.1, high = 100.5, low = 99.5, close = 100.0)
        }
        out += candle(16, open = 100.0, high = 101.1, low = 99.9, close = 101.0)
        out += candle(17, open = 101.0, high = 102.1, low = 100.9, close = 102.0)
        out += candle(18, open = 102.6, high = 103.0, low = 102.0, close = 102.1)
        out += candle(19, open = 102.1, high = 102.2, low = 102.0, close = 102.05)
        // Body closes below the seam - institutional defense failed, so no scalp.
        out += candle(20, open = 101.9, high = 102.1, low = 100.9, close = 101.5)

        val result = BodySeamScalpDetector().detect(context(out))
        assertTrue(result.signals.isEmpty())
    }

    // ------------------------------------------------------------------ §4.3 PDH/PDL Turtle Soup

    /**
     * Day 1 spans 100.0-110.0 (median 105.0); day 2 trades inside it until the final bar.
     * CRYPTO keeps session days on UTC so the two calendar days are unambiguous.
     */
    private fun pdhFixture(lastCandle: Candle): List<Candle> {
        val out = mutableListOf<Candle>()
        // Day 1 - every bar spans exactly 2.0 so the average range is a clean 2.0.
        out += candle(0, open = 108.5, high = 110.0, low = 108.0, close = 109.0)
        out += candle(1, open = 109.0, high = 110.0, low = 108.0, close = 108.5)
        out += candle(2, open = 106.0, high = 107.0, low = 105.0, close = 105.5)
        out += candle(3, open = 105.5, high = 106.0, low = 104.0, close = 104.5)
        out += candle(4, open = 103.0, high = 104.0, low = 102.0, close = 102.5)
        out += candle(5, open = 102.5, high = 103.0, low = 101.0, close = 101.5)
        out += candle(6, open = 101.0, high = 102.0, low = 100.0, close = 100.5)
        out += candle(7, open = 100.5, high = 102.0, low = 100.0, close = 101.5)
        out += candle(8, open = 103.0, high = 104.0, low = 102.0, close = 103.5)
        out += candle(9, open = 104.0, high = 105.0, low = 103.0, close = 104.5)
        out += candle(10, open = 105.0, high = 106.0, low = 104.0, close = 105.5)
        out += candle(11, open = 106.0, high = 107.0, low = 105.0, close = 106.5)
        // Day 2 - one calendar day later, still inside the prior range. Bars 288-292 are used here
        // so that bar 293 stays free for the body-acceptance variant below.
        val dayTwo = 288L // 288 x 5-minute bars = 24h
        for (i in 0 until 5) {
            out += candle(
                index = (dayTwo + i).toInt(),
                open = 108.0,
                high = 109.0,
                low = 107.0,
                close = 108.2
            )
        }
        out += lastCandle
        return out
    }

    @Test
    fun `PDH sweep fires short with the prior day median as the primary target`() {
        // Wick clears 110.0, body closes back inside at 109.5, long upper rejection wick.
        val sweep = candle(294, open = 109.5, high = 112.0, low = 108.8, close = 109.0)
        val result = PdhPdlSweepDetector().detect(context(pdhFixture(sweep)))

        val signal = result.signals.firstOrNull()
        assertNotNull("Expected a PDH sweep signal", signal)
        signal!!
        assertEquals(PatternType.PDH_PDL_SWEEP, signal.patternType)
        assertEquals(TradeSide.SHORT, signal.side)
        assertEquals(109.0, signal.entryPrice, 1e-9)
        assertTrue("Stop must sit above the sweep wick tip", signal.stopLoss > 112.0)
        // Manual: the primary take-profit is the 50% equilibrium of the prior day's range.
        assertEquals(105.0, signal.target1, 1e-9)
        assertEquals("Context target is the opposite prior-day extreme", 100.0, signal.target2, 1e-9)
    }

    @Test
    fun `PDH sweep aborts when a body has already accepted outside the level`() {
        val out = pdhFixture(candle(294, open = 109.5, high = 112.0, low = 108.8, close = 109.0))
            .toMutableList()
        // Insert an earlier day-2 bar whose whole body closed above the PDH: that is a genuine
        // daily breakout, so the sweep model must stand down.
        out.add(out.size - 1, candle(293, open = 110.5, high = 111.5, low = 110.2, close = 111.0))

        val result = PdhPdlSweepDetector().detect(context(out))
        assertTrue(
            "Body acceptance outside the PDH means a real breakout, not a sweep",
            result.signals.isEmpty()
        )
    }

    // ------------------------------------------------------------------ registry

    @Test
    fun `every manual setup is registered with the pattern engine`() {
        val registered = PatternSignalEngine.defaultDetectors().map { it.patternType }.toSet()
        listOf(
            PatternType.COB,
            PatternType.EMA30_DUAL,
            PatternType.BODY_SEAM,
            PatternType.PDH_PDL_SWEEP
        ).forEach { type ->
            assertTrue("$type must be wired into PatternSignalEngine.defaultDetectors()", type in registered)
        }
        // The pre-existing detectors must survive the addition.
        assertTrue(PatternType.KL_STRATEGY in registered)
        assertTrue(PatternType.CZC in registered)
        assertTrue(PatternType.BLOCK in registered)
    }
}
