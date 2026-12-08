package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Tests for the classic Japanese candlestick reversal detectors.
 *
 * Every fixture below was computed before it was written: the candle geometry (range, body ratio,
 * both shadow ratios, shadow-to-body multiple, relative range), the prior-leg travel, the 14-bar
 * average range, the Wilder ATR, and the resulting [MicroSLCalculator] stop and targets were all
 * evaluated numerically against the same formulas the production code uses, and the comment on each
 * test records the values that matter. The thresholds themselves were chosen the same way, including
 * a sweep of the normalised geometry space to confirm none of them is unreachable — one candidate
 * threshold (a shadow-to-range floor on the pin bars) turned out to be implied by the other two and
 * was dropped rather than shipped as a rule that never fires.
 *
 * The negative tests are deliberately built so the *shape* gate is what rejects them: each one was
 * checked to pass the prior-leg and trigger-range gates first, because a negative test that the
 * trend filter happens to reject proves nothing about the thresholds under test.
 */
class ClassicCandlestickPatternsTest {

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

    /**
     * 24 bearish bars from 128.0, each falling 1.0 with 0.2 shadows, so every range is exactly 1.4
     * and the 14-bar average range is 1.40. Closes end at 104.0, the lowest low is 103.8, and the
     * 5-bar prior leg measures 108.0 -> 104.0 = 4.0, comfortably over the 1.0 x average-range floor.
     *
     * The leg is 24 bars rather than the 16 the geometry needs, so that even a one-candle pattern
     * clears [ClassicCandlestickConfig.minCandles] (20). It is extended backwards from the same
     * ending close, so the average range, the prior-leg travel and the ATR are all unchanged.
     */
    private fun downLeg(): MutableList<Candle> {
        val out = mutableListOf<Candle>()
        var px = 128.0
        for (i in 0 until 24) {
            val open = px
            val close = px - 1.0
            out += candle(i, open = open, high = open + 0.2, low = close - 0.2, close = close)
            px = close
        }
        return out
    }

    /** The mirror of [downLeg]: 24 bullish bars from 80.0, closes ending at 104.0, highest high 104.2. */
    private fun upLeg(): MutableList<Candle> {
        val out = mutableListOf<Candle>()
        var px = 80.0
        for (i in 0 until 24) {
            val open = px
            val close = px + 1.0
            out += candle(i, open = open, high = close + 0.2, low = open - 0.2, close = close)
            px = close
        }
        return out
    }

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

    /**
     * Asserts the single emitted signal is this pattern on this side with coherent geometry, and
     * that the stop sits beyond the pattern's own extreme rather than inside it.
     */
    private fun assertFires(
        result: PatternDetectionResult,
        type: PatternType,
        side: TradeSide,
        patternExtreme: Double
    ): PatternSignal {
        val signal = result.signals.singleOrNull()
        assertNotNull("$type must emit exactly one signal, got ${result.signals.size}", signal)
        requireNotNull(signal)
        assertEquals(type, signal.patternType)
        assertEquals(side, signal.side)
        assertTrue("$type must carry a rationale", signal.reasons.isNotEmpty())
        assertTrue("$type risk distance must be positive", signal.riskDistance > 0.0)
        assertEquals("$type must draw one zone", 1, result.zones.size)
        if (side == TradeSide.LONG) {
            assertTrue(
                "$type stop ${signal.stopLoss} must sit below the pattern low $patternExtreme",
                signal.stopLoss < patternExtreme
            )
            assertTrue(
                "$type must order stop < entry < T1 < T2 < T3",
                signal.stopLoss < signal.entryPrice &&
                    signal.entryPrice < signal.target1 &&
                    signal.target1 < signal.target2 &&
                    signal.target2 < signal.target3
            )
        } else {
            assertTrue(
                "$type stop ${signal.stopLoss} must sit above the pattern high $patternExtreme",
                signal.stopLoss > patternExtreme
            )
            assertTrue(
                "$type must order T3 < T2 < T1 < entry < stop",
                signal.target3 < signal.target2 &&
                    signal.target2 < signal.target1 &&
                    signal.target1 < signal.entryPrice &&
                    signal.entryPrice < signal.stopLoss
            )
        }
        return signal
    }

    // ------------------------------------------------------------------ single-candle pin bars

    @Test
    fun `hammer fires on a lower pin bar printing the low of a decline`() {
        // Range 3.00, body 0.60 (20% of range), upper shadow 5%, lower shadow 75% and 3.75x the
        // body. Relative range 3.00 / 1.40 = 2.14. Raw risk 3.30 sits inside the crypto profile's
        // [0.98, 4.54] clamp band, so the stop lands at 101.05 - below the 101.50 pin low.
        val bars = downLeg()
        bars += candle(24, open = 103.75, high = 104.50, low = 101.50, close = 104.35)

        val signal = assertFires(
            result = HammerDetector().detect(context(bars)),
            type = PatternType.HAMMER,
            side = TradeSide.LONG,
            patternExtreme = 101.50
        )
        assertEquals("entry is the pin's close", 104.35, signal.entryPrice, 1e-9)
    }

    @Test
    fun `hanging man fires on the same shape printing the high of an advance`() {
        // The identical drawing to the hammer above: range 3.00, body 20%, upper 5%, lower 75%.
        // Only the leg differs, and it inverts the reading.
        //
        // The pin's high (105.00) is just 0.15 above its close, so the raw short risk is 0.60 -
        // under the crypto profile's 0.98 floor. MicroSLCalculator widens it to the floor, which is
        // exactly what that clamp is for: a 0.15 stop on a 1.5 ATR instrument is noise, not risk.
        // The stop still lands at 105.83, above the pattern high.
        val bars = upLeg()
        bars += candle(24, open = 104.25, high = 105.00, low = 102.00, close = 104.85)

        assertFires(
            result = HangingManDetector().detect(context(bars)),
            type = PatternType.HANGING_MAN,
            side = TradeSide.SHORT,
            patternExtreme = 105.00
        )
    }

    @Test
    fun `hammer and hanging man are separated only by the leg they interrupt`() {
        // The same geometry on both legs. Each detector must claim exactly one of them, or a single
        // bar would publish two opposite signals.
        val afterDecline = downLeg().apply {
            this += candle(24, open = 103.75, high = 104.50, low = 101.50, close = 104.35)
        }
        val afterAdvance = upLeg().apply {
            this += candle(24, open = 104.25, high = 105.00, low = 102.00, close = 104.85)
        }

        assertTrue(
            "a hanging man must not be reported as a hammer",
            HammerDetector().detect(context(afterAdvance)).signals.isEmpty()
        )
        assertTrue(
            "a hammer must not be reported as a hanging man",
            HangingManDetector().detect(context(afterDecline)).signals.isEmpty()
        )
    }

    @Test
    fun `inverted hammer fires on an upper pin bar printing the low of a decline`() {
        // Range 3.00, body 0.60 (20%), lower shadow 5%, upper shadow 75% and 3.75x the body.
        val bars = downLeg()
        bars += candle(24, open = 103.15, high = 106.00, low = 103.00, close = 103.75)

        assertFires(
            result = InvertedHammerDetector().detect(context(bars)),
            type = PatternType.INVERTED_HAMMER,
            side = TradeSide.LONG,
            patternExtreme = 103.00
        )
    }

    @Test
    fun `shooting star fires on an upper pin bar printing the high of an advance`() {
        val bars = upLeg()
        bars += candle(24, open = 104.15, high = 107.00, low = 104.00, close = 104.75)

        assertFires(
            result = ShootingStarDetector().detect(context(bars)),
            type = PatternType.SHOOTING_STAR,
            side = TradeSide.SHORT,
            patternExtreme = 107.00
        )
    }

    @Test
    fun `a solid directional candle with symmetric shadows is not a pin bar`() {
        // Regression guard. This is the same anatomy as the 78%-body candle that a prior threshold
        // bug in this repo misclassified: body 2.333 of a 3.00 range (77.8%) with 11.1% shadows on
        // each side. It passes the prior-leg and trigger-range gates (low 101.50 is the leg low,
        // relative range 2.14), so the shape gate is the only thing that can reject it - and it
        // must, because the body-to-shadow rules exist precisely to exclude ordinary momentum bars.
        val bars = downLeg()
        bars += candle(24, open = 101.8333, high = 104.50, low = 101.50, close = 104.1667)
        val ctx = context(bars)

        assertTrue(
            "a 78% body is not a hammer",
            HammerDetector().detect(ctx).signals.isEmpty()
        )
        assertTrue(
            "a 78% body is not an inverted hammer",
            InvertedHammerDetector().detect(ctx).signals.isEmpty()
        )
        assertTrue(
            "a 78% body is not a doji",
            DojiDetector().detect(ctx).zones.isEmpty()
        )
    }

    // ------------------------------------------------------------------ doji variants

    @Test
    fun `dragonfly doji fires on a T shape at the low of a decline`() {
        // Range 2.10, body 0.05 (2.4%), upper shadow 4.8% - which forces the lower shadow to 92.9%.
        val bars = downLeg()
        bars += candle(24, open = 104.00, high = 104.10, low = 102.00, close = 103.95)

        assertFires(
            result = DragonflyDojiDetector().detect(context(bars)),
            type = PatternType.DRAGONFLY_DOJI,
            side = TradeSide.LONG,
            patternExtreme = 102.00
        )
    }

    @Test
    fun `gravestone doji fires on an inverted T at the high of an advance`() {
        // Range 2.05, body 0.05 (2.4%), lower shadow 2.4% - forcing the upper shadow to 95.1%.
        val bars = upLeg()
        bars += candle(24, open = 104.00, high = 106.00, low = 103.95, close = 104.05)

        assertFires(
            result = GravestoneDojiDetector().detect(context(bars)),
            type = PatternType.GRAVESTONE_DOJI,
            side = TradeSide.SHORT,
            patternExtreme = 106.00
        )
    }

    @Test
    fun `a dragonfly is not also reported as a hammer`() {
        // The body is 2.4% of the range, under the 10% floor that separates the two families.
        val bars = downLeg()
        bars += candle(24, open = 104.00, high = 104.10, low = 102.00, close = 103.95)

        assertTrue(
            "a collapsed body belongs to the doji family only",
            HammerDetector().detect(context(bars)).signals.isEmpty()
        )
    }

    @Test
    fun `a standard doji publishes a zone and no signal`() {
        // Range 2.00, body 0.05 (2.5%), shadows 47.5% above and 50.0% below: a cross, so neither
        // T-shaped variant claims it. It names no side, so it must not produce an entry.
        val bars = downLeg()
        bars += candle(24, open = 104.00, high = 105.00, low = 103.00, close = 104.05)

        val result = DojiDetector().detect(context(bars))
        assertTrue("a standard doji must never emit a signal", result.signals.isEmpty())
        assertEquals("a standard doji must still mark the bar on the chart", 1, result.zones.size)
        val zone = result.zones.single()
        assertEquals(PatternType.DOJI, zone.patternType)
        assertEquals(105.00, zone.high, 1e-9)
        assertEquals(103.00, zone.low, 1e-9)

        assertTrue(
            "the cross shape is not a dragonfly",
            DragonflyDojiDetector().detect(context(bars)).signals.isEmpty()
        )
        assertTrue(
            "the cross shape is not a gravestone",
            GravestoneDojiDetector().detect(context(bars)).signals.isEmpty()
        )
    }

    @Test
    fun `a doji inside chop is ignored because there is no leg to interrupt`() {
        // 24 alternating bars around 104.0 with 0.6 shadows: average range 1.30, net 5-bar travel
        // 0.00. The doji shape matches, but neither leg test does, so nothing is published. The bar
        // count clears minCandles, so this test fails on a missing leg check rather than passing
        // because the series was too short to look at.
        val bars = mutableListOf<Candle>()
        var px = 104.0
        for (i in 0 until 24) {
            val open = px
            val close = px + if (i % 2 == 0) 0.1 else -0.1
            bars += candle(
                index = i,
                open = open,
                high = maxOf(open, close) + 0.6,
                low = minOf(open, close) - 0.6,
                close = close
            )
            px = close
        }
        bars += candle(24, open = 104.00, high = 105.00, low = 103.00, close = 104.05)

        val result = DojiDetector().detect(context(bars))
        assertTrue("a doji in chop marks nothing", result.zones.isEmpty())
        assertTrue(result.signals.isEmpty())
    }

    // ------------------------------------------------------------------ two-candle reversals

    @Test
    fun `bullish engulfing fires when a white body swallows the prior black body`() {
        // Prior black body 1.20 (70.6% of its range); engulfing white body 1.80 (78.3%), opening at
        // 103.60 below the prior close 103.80 and closing at 105.40 above the prior open 105.00.
        // Expansion 1.50x, over the 1.10x floor.
        val bars = downLeg()
        bars += candle(24, open = 105.00, high = 105.20, low = 103.50, close = 103.80)
        bars += candle(25, open = 103.60, high = 105.50, low = 103.20, close = 105.40)

        assertFires(
            result = BullishEngulfingDetector().detect(context(bars)),
            type = PatternType.BULLISH_ENGULFING,
            side = TradeSide.LONG,
            patternExtreme = 103.20
        )
    }

    @Test
    fun `bearish engulfing fires when a black body swallows the prior white body`() {
        val bars = upLeg()
        bars += candle(24, open = 103.00, high = 104.50, low = 102.80, close = 104.20)
        bars += candle(25, open = 104.40, high = 104.60, low = 102.50, close = 102.60)

        assertFires(
            result = BearishEngulfingDetector().detect(context(bars)),
            type = PatternType.BEARISH_ENGULFING,
            side = TradeSide.SHORT,
            patternExtreme = 104.60
        )
    }

    @Test
    fun `an exactly contained equal sized body does not engulf`() {
        // Prior body 105.00 -> 103.80 (1.20); the next body runs 103.80 -> 105.00, containing it
        // exactly, for an expansion of 1.0000. Containment alone always yields at least 1.0, which
        // is why the rule asks for 1.10: two bars that merely matched each other are a standoff,
        // not a takeover. Prior-leg and trigger-range gates both pass, so only the shape rule can
        // reject this.
        val bars = downLeg()
        bars += candle(24, open = 105.00, high = 105.20, low = 103.50, close = 103.80)
        bars += candle(25, open = 103.80, high = 105.20, low = 103.20, close = 105.00)

        assertTrue(
            BullishEngulfingDetector().detect(context(bars)).signals.isEmpty()
        )
    }

    @Test
    fun `piercing line fires on a majority reclaim that stops short of the prior open`() {
        // Prior black body 2.60 (81.3% of range). The white candle opens at 103.20, below the prior
        // close 103.40, and closes at 105.30 - a 73.1% reclaim, above the 104.70 midpoint but below
        // the 106.00 open.
        val bars = downLeg()
        bars += candle(24, open = 106.00, high = 106.20, low = 103.00, close = 103.40)
        bars += candle(25, open = 103.20, high = 105.40, low = 102.60, close = 105.30)

        assertFires(
            result = PiercingLineDetector().detect(context(bars)),
            type = PatternType.PIERCING_LINE,
            side = TradeSide.LONG,
            patternExtreme = 102.60
        )
    }

    @Test
    fun `dark cloud cover fires on a majority give-back that holds above the prior open`() {
        // Prior white body 3.00 (88.2%). The black candle opens at 105.20 above the prior close
        // 105.00 and closes at 103.00 - a 66.7% give-back, below the 103.50 midpoint but above the
        // 102.00 open.
        val bars = upLeg()
        bars += candle(24, open = 102.00, high = 105.20, low = 101.80, close = 105.00)
        bars += candle(25, open = 105.20, high = 105.40, low = 102.90, close = 103.00)

        assertFires(
            result = DarkCloudCoverDetector().detect(context(bars)),
            type = PatternType.DARK_CLOUD_COVER,
            side = TradeSide.SHORT,
            patternExtreme = 105.40
        )
    }

    @Test
    fun `a sub-50 percent reclaim is not a piercing line`() {
        // Close 104.57 against a prior body of 2.60 from 103.40: a 45.0% reclaim, under the 50%
        // that defines the pattern. Both other gates pass.
        val bars = downLeg()
        bars += candle(24, open = 106.00, high = 106.20, low = 103.00, close = 103.40)
        bars += candle(25, open = 103.20, high = 104.80, low = 102.60, close = 104.57)

        assertTrue(PiercingLineDetector().detect(context(bars)).signals.isEmpty())
    }

    @Test
    fun `a piercing line is never also reported as a bullish engulfing`() {
        // The two patterns are a spectrum of the same idea, split at the prior open. Overlapping
        // them would publish one setup twice, which reads as two independent confirmations.
        val bars = downLeg()
        bars += candle(24, open = 106.00, high = 106.20, low = 103.00, close = 103.40)
        bars += candle(25, open = 103.20, high = 105.40, low = 102.60, close = 105.30)
        val ctx = context(bars)

        assertEquals(1, PiercingLineDetector().detect(ctx).signals.size)
        assertTrue(BullishEngulfingDetector().detect(ctx).signals.isEmpty())
    }

    @Test
    fun `tweezer bottom fires on two candles rejecting from a shared low`() {
        // Lows 102.00 and 102.05 differ by 0.05 - 3.4% of the 1.45 average range, inside the 8%
        // tolerance. The falling candle hands over to a rising one, and both carry real range.
        val bars = downLeg()
        bars += candle(24, open = 104.00, high = 104.10, low = 102.00, close = 102.50)
        bars += candle(25, open = 102.60, high = 104.30, low = 102.05, close = 104.20)

        assertFires(
            result = TweezerBottomDetector().detect(context(bars)),
            type = PatternType.TWEEZER_BOTTOM,
            side = TradeSide.LONG,
            patternExtreme = 102.00
        )
    }

    @Test
    fun `tweezer top fires on two candles rejecting from a shared high`() {
        // Highs 106.00 and 105.96 differ by 0.04 - 2.8% of the 1.45 average range.
        val bars = upLeg()
        bars += candle(24, open = 104.00, high = 106.00, low = 103.90, close = 105.50)
        bars += candle(25, open = 105.40, high = 105.96, low = 103.70, close = 103.80)

        assertFires(
            result = TweezerTopDetector().detect(context(bars)),
            type = PatternType.TWEEZER_TOP,
            side = TradeSide.SHORT,
            patternExtreme = 106.00
        )
    }

    // ------------------------------------------------------------------ three-candle reversals

    @Test
    fun `morning star fires on capitulation then exhaustion then reversal`() {
        // First body 2.00 (83.3% of range) closing 104.00. The star's body is 0.40 - 20.0% of the
        // first and 22.2% of the third, both inside the 35% cap - and its whole body (103.00 to
        // 103.40) sits below the first body's low of 104.00. The third closes 105.40, above the
        // 105.00 midpoint.
        val bars = downLeg()
        bars += candle(24, open = 106.00, high = 106.20, low = 103.80, close = 104.00)
        bars += candle(25, open = 103.00, high = 103.60, low = 102.00, close = 103.40)
        bars += candle(26, open = 103.60, high = 105.60, low = 103.40, close = 105.40)

        assertFires(
            result = MorningStarDetector().detect(context(bars)),
            type = PatternType.MORNING_STAR,
            side = TradeSide.LONG,
            patternExtreme = 102.00
        )
    }

    @Test
    fun `evening star fires on blow-off then stall then reversal`() {
        // Star body 0.40, 20.0% of the first and 22.2% of the third; its body (104.60 to 105.00)
        // sits above the first body's high of 104.00. The third closes 102.60, below the 103.00
        // midpoint.
        val bars = upLeg()
        bars += candle(24, open = 102.00, high = 104.20, low = 101.80, close = 104.00)
        bars += candle(25, open = 104.60, high = 105.60, low = 104.40, close = 105.00)
        bars += candle(26, open = 104.40, high = 104.60, low = 102.40, close = 102.60)

        assertFires(
            result = EveningStarDetector().detect(context(bars)),
            type = PatternType.EVENING_STAR,
            side = TradeSide.SHORT,
            patternExtreme = 105.60
        )
    }

    @Test
    fun `a star body over a third of the wings is not a morning star`() {
        // Star body 0.90 against a first-candle body of 2.00: 45.0%, over the 35% cap. At that size
        // the middle bar is an ordinary continuation candle, not an exhaustion pause. Both other
        // gates pass, so the star-size rule is what rejects it.
        val bars = downLeg()
        bars += candle(24, open = 106.00, high = 106.20, low = 103.80, close = 104.00)
        bars += candle(25, open = 103.00, high = 103.95, low = 102.00, close = 103.90)
        bars += candle(26, open = 103.40, high = 105.60, low = 103.20, close = 105.40)

        assertTrue(MorningStarDetector().detect(context(bars)).signals.isEmpty())
    }

    @Test
    fun `three white soldiers fires on an orderly staircase of white bodies`() {
        // Bodies 80.0% / 88.9% / 90.0% of their ranges, upper shadows 6.7% / 5.6% / 5.0% (all under
        // the 25% cap), closes 105.00 -> 106.00 -> 107.00, and each open (104.40, 105.20) falls
        // inside the previous real body.
        val bars = downLeg()
        bars += candle(24, open = 103.80, high = 105.10, low = 103.60, close = 105.00)
        bars += candle(25, open = 104.40, high = 106.10, low = 104.30, close = 106.00)
        bars += candle(26, open = 105.20, high = 107.10, low = 105.10, close = 107.00)

        assertFires(
            result = ThreeWhiteSoldiersDetector().detect(context(bars)),
            type = PatternType.THREE_WHITE_SOLDIERS,
            side = TradeSide.LONG,
            patternExtreme = 103.60
        )
    }

    @Test
    fun `three black crows fires on an orderly staircase of black bodies`() {
        val bars = upLeg()
        bars += candle(24, open = 104.20, high = 104.40, low = 103.00, close = 103.10)
        bars += candle(25, open = 103.60, high = 103.70, low = 102.00, close = 102.10)
        bars += candle(26, open = 102.80, high = 102.90, low = 101.00, close = 101.10)

        assertFires(
            result = ThreeBlackCrowsDetector().detect(context(bars)),
            type = PatternType.THREE_BLACK_CROWS,
            side = TradeSide.SHORT,
            patternExtreme = 104.40
        )
    }

    @Test
    fun `soldiers that gap away from the prior body are rejected`() {
        // Same three bodies, but each opens above the previous close (105.20 > 105.00 and
        // 106.20 > 106.00) instead of inside the previous body. That is a gapping chase rather than
        // the accumulation staircase the pattern describes.
        val bars = downLeg()
        bars += candle(24, open = 103.80, high = 105.10, low = 103.60, close = 105.00)
        bars += candle(25, open = 105.20, high = 106.10, low = 105.10, close = 106.00)
        bars += candle(26, open = 106.20, high = 107.10, low = 106.10, close = 107.00)

        assertTrue(ThreeWhiteSoldiersDetector().detect(context(bars)).signals.isEmpty())
    }

    // ------------------------------------------------------------------ registry & gating

    /** Every classic candlestick [PatternType] added by this change. */
    private val classicTypes = listOf(
        PatternType.HAMMER,
        PatternType.INVERTED_HAMMER,
        PatternType.SHOOTING_STAR,
        PatternType.HANGING_MAN,
        PatternType.BULLISH_ENGULFING,
        PatternType.BEARISH_ENGULFING,
        PatternType.PIERCING_LINE,
        PatternType.DARK_CLOUD_COVER,
        PatternType.MORNING_STAR,
        PatternType.EVENING_STAR,
        PatternType.THREE_WHITE_SOLDIERS,
        PatternType.THREE_BLACK_CROWS,
        PatternType.TWEEZER_TOP,
        PatternType.TWEEZER_BOTTOM,
        PatternType.DOJI,
        PatternType.DRAGONFLY_DOJI,
        PatternType.GRAVESTONE_DOJI
    )

    @Test
    fun `every classic candlestick pattern is registered exactly once`() {
        val registered = PatternSignalEngine.defaultDetectors().map { it.patternType }
        classicTypes.forEach { type ->
            assertEquals(
                "$type must be registered exactly once in PatternSignalEngine.defaultDetectors()",
                1,
                registered.count { it == type }
            )
        }
    }

    @Test
    fun `the bearish classic patterns declare a sell bias and the bullish ones do not`() {
        // AlertConditionEvaluator reads this property to choose a side, so a mislabelled entry
        // would suggest the wrong direction on every alert for that pattern.
        val bearish = listOf(
            PatternType.SHOOTING_STAR,
            PatternType.HANGING_MAN,
            PatternType.BEARISH_ENGULFING,
            PatternType.DARK_CLOUD_COVER,
            PatternType.EVENING_STAR,
            PatternType.THREE_BLACK_CROWS,
            PatternType.TWEEZER_TOP,
            PatternType.GRAVESTONE_DOJI
        )
        bearish.forEach { assertTrue("$it must suggest a sell bias", it.suggestsSellBias) }
        (classicTypes - bearish.toSet()).forEach {
            assertTrue("$it must not suggest a sell bias", !it.suggestsSellBias)
        }
        // The pre-existing entry must keep its bias.
        assertTrue(PatternType.KL_STRATEGY.suggestsSellBias)
        assertTrue(!PatternType.CZC.suggestsSellBias)
    }

    @Test
    fun `classic candlestick detectors stay off the timeframes they do not support`() {
        // Microstructure timeframes are excluded by design, and so is anything above the daily bar
        // because the engine prunes stored signals after seven days.
        val bars = downLeg()
        bars += candle(24, open = 103.75, high = 104.50, low = 101.50, close = 104.35)
        val detectors = PatternSignalEngine.defaultDetectors()
            .filter { it.patternType in classicTypes }

        detectors.forEach { detector ->
            listOf(Timeframe.S30, Timeframe.M1, Timeframe.M3, Timeframe.W1, Timeframe.MN1)
                .forEach { tf ->
                    val result = detector.detect(context(bars, timeframe = tf))
                    assertTrue(
                        "${detector.patternType} must not fire on ${tf.label}",
                        result.signals.isEmpty() && result.zones.isEmpty()
                    )
                }
            assertTrue(
                "${detector.patternType} should support the 5-minute bar",
                Timeframe.M5 in detector.supportedTimeframes
            )
        }
    }

    @Test
    fun `classic candlestick detectors need history before they say anything`() {
        // 17 bars is short of the 20-bar minimum: a 14-bar average range, a 5-bar leg and the
        // pattern itself cannot all be measured, so no detector may guess.
        val short = downLeg().take(16).toMutableList()
        short += candle(16, open = 103.75, high = 104.50, low = 101.50, close = 104.35)
        val detectors = PatternSignalEngine.defaultDetectors()
            .filter { it.patternType in classicTypes }

        detectors.forEach { detector ->
            val result = detector.detect(context(short))
            assertTrue(
                "${detector.patternType} fired on only ${short.size} bars",
                result.signals.isEmpty() && result.zones.isEmpty()
            )
        }
    }
}
