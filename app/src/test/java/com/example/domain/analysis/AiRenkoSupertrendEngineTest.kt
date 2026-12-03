package com.example.domain.analysis

import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AiRenkoSupertrendEngineTest {

    private val baseEpoch = Instant.parse("2026-11-10T03:45:00Z")

    private fun candle(
        index: Int,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double = 10_000.0
    ): Candle = Candle(
        timestamp = baseEpoch.plusSeconds(index * 300L),
        open = open,
        high = high,
        low = low,
        close = close,
        volume = volume
    )

    private fun flatCandle(index: Int, price: Double, halfRange: Double = 1.0): Candle =
        candle(index, price, price + halfRange, price - halfRange, price)

    @Test
    fun defaultConfig_usesAtr14TimesHalfBrickAndSupertrend3x() {
        val defaultConfig = AiRenkoConfig()
        assertEquals(0.50, defaultConfig.brickSizeMultiplier, 1e-9)
        assertEquals(14, defaultConfig.atrPeriod)
        assertEquals(3.0, defaultConfig.atrSensitivity, 1e-9)
        assertEquals(RenkoPriceSource.CLOSE, defaultConfig.priceSource)
        assertEquals(null, defaultConfig.fixedBrickSize)
        assertFalse(defaultConfig.ignoreFormingLastBar)

        // Verify exact ATR(14) * 0.50 brick sizing when adaptiveMode = false
        val candles = (0 until 35).map { i ->
            val base = 1000.0 + i * 2.0
            candle(i, open = base, high = base + 10.0, low = base - 10.0, close = base + 2.0)
        }
        val expectedAtr14 = TechnicalIndicators.atr(candles, 14).last()!!
        val snap = AiRenkoSupertrendEngine.compute(
            candles = candles,
            config = AiRenkoConfig(adaptiveMode = false)
        )

        assertEquals(expectedAtr14 * 0.50, snap.currentBrickSize, 1e-6)
        assertEquals(3.0, snap.currentFactor, 1e-6)
    }

    @Test
    fun fixedPointBrickFallback_appliesExactSizeAndWorksBeforeAtrWarmup() {
        // Short 6-bar series where ATR(14) is unavailable
        val candles = listOf(
            flatCandle(0, 100.0),
            flatCandle(1, 105.0),
            flatCandle(2, 110.0),
            flatCandle(3, 115.0),
            flatCandle(4, 120.0),
            flatCandle(5, 125.0)
        )

        val snap = AiRenkoSupertrendEngine.compute(
            candles = candles,
            config = AiRenkoConfig(fixedBrickSize = 5.0)
        )

        assertEquals(5.0, snap.currentBrickSize, 1e-9)
        assertEquals(5, snap.bricks.size)
        assertEquals(5, snap.totalBricksFormed)
        assertTrue(snap.bricks.all { it.isUp && it.brickSize == 5.0 })
        assertEquals(100.0, snap.bricks.first().open, 1e-9)
        assertEquals(125.0, snap.bricks.last().close, 1e-9)
    }

    @Test
    fun strictTwoBrickReversalRule_ignoresOneBrickPullbackAndFlipsAtTwoBricks() {
        val config = AiRenkoConfig(fixedBrickSize = 10.0, adaptiveMode = false)

        // 1) Upward progression: 100 -> 110 -> 120 (2 UP bricks: [100,110], [110,120])
        // 2) Adverse pullback to 110 (-1.0x) and 101 (-1.9x): MUST NOT form reversal brick
        // 3) Adverse drop to 100 (-2.0x): MUST flip DOWN with brick [110 -> 100]
        // 4) Adverse bounce to 119 (+1.9x): MUST NOT form reversal brick
        // 5) Rally to 120 (+2.0x): MUST flip UP with brick [110 -> 120]
        val candles = listOf(
            flatCandle(0, 100.0),
            flatCandle(1, 110.0), // UP [100 -> 110]
            flatCandle(2, 120.0), // UP [110 -> 120]
            flatCandle(3, 110.0), // -10 (-1.0 brick) -> ignored
            flatCandle(4, 101.0), // -19 (-1.9 bricks) -> ignored
            flatCandle(5, 100.0), // -20 (-2.0 bricks) -> DOWN [110 -> 100]
            flatCandle(6, 119.0), // +19 (+1.9 bricks) -> ignored
            flatCandle(7, 120.0)  // +20 (+2.0 bricks) -> UP [110 -> 120]
        )

        val snap = AiRenkoSupertrendEngine.compute(candles = candles, config = config)

        assertEquals("Expected exactly 4 bricks (2 UP, 1 DOWN reversal, 1 UP reversal)", 4, snap.bricks.size)

        val b0 = snap.bricks[0]
        assertTrue(b0.isUp)
        assertEquals(100.0, b0.open, 1e-9)
        assertEquals(110.0, b0.close, 1e-9)

        val b1 = snap.bricks[1]
        assertTrue(b1.isUp)
        assertEquals(110.0, b1.open, 1e-9)
        assertEquals(120.0, b1.close, 1e-9)

        // Bars 3 and 4 must not have produced any bricks
        assertFalse(snap.bricks.any { it.index == 3 || it.index == 4 })

        val b2 = snap.bricks[2]
        assertEquals(5, b2.index)
        assertFalse("Expected bearish reversal brick at index 5", b2.isUp)
        assertEquals(110.0, b2.open, 1e-9)
        assertEquals(100.0, b2.close, 1e-9)

        // Bar 6 (+1.9 bricks) must not have produced any brick
        assertFalse(snap.bricks.any { it.index == 6 })

        val b3 = snap.bricks[3]
        assertEquals(7, b3.index)
        assertTrue("Expected bullish reversal brick at index 7", b3.isUp)
        assertEquals(110.0, b3.open, 1e-9)
        assertEquals(120.0, b3.close, 1e-9)
    }

    @Test
    fun noRepaintOnFormingBar_wildMutationsToFinalCandleNeverChangeBricksOrSignals() {
        val closed = mutableListOf<Candle>()
        var price = 1000.0
        for (i in 0 until 40) {
            val step = if (i < 25) 5.0 else -6.0
            val open = price
            val close = price + step
            closed += candle(i, open, maxOf(open, close) + 2.0, minOf(open, close) - 2.0, close)
            price = close
        }

        val formingBullSpike = candle(40, price, price + 400.0, price - 1.0, price + 380.0, 999_999.0)
        val formingBearCrash = candle(40, price, price + 1.0, price - 400.0, price - 380.0, 999_999.0)

        val config = AiRenkoConfig(ignoreFormingLastBar = true)
        val snapBullTick = AiRenkoSupertrendEngine.compute(closed + formingBullSpike, config = config)
        val snapBearTick = AiRenkoSupertrendEngine.compute(closed + formingBearCrash, config = config)

        assertEquals(snapBullTick.bricks, snapBearTick.bricks)
        assertEquals(snapBullTick.signals, snapBearTick.signals)
        assertEquals(snapBullTick.currentBullish, snapBearTick.currentBullish)
        assertEquals(snapBullTick.currentTrail, snapBearTick.currentTrail)
        assertEquals(snapBullTick.currentBrickSize, snapBearTick.currentBrickSize, 1e-9)
        assertEquals(snapBullTick.supertrendBullish, snapBearTick.supertrendBullish)
        assertEquals(snapBullTick.supertrendConfluent, snapBearTick.supertrendConfluent)
        assertEquals(snapBullTick.renkoCloses, snapBearTick.renkoCloses)
        assertEquals(snapBullTick.bullLine, snapBearTick.bullLine)
        assertEquals(snapBullTick.bearLine, snapBearTick.bearLine)

        // Confirm no brick or signal is ever attributed to the forming bar index (40)
        assertFalse(snapBullTick.bricks.any { it.index == 40 })
        assertFalse(snapBullTick.signals.any { it.index == 40 })
    }

    @Test
    fun supertrendConfluence_gatesFlipsUntilSupertrend14x3AgreesWithRenko() {
        val candles = mutableListOf<Candle>()
        var price = 1000.0
        // 30 bars steady uptrend (+5/bar, wide enough ATR so 3x ATR(14) ≈ 42)
        for (i in 0 until 30) {
            val open = price
            val close = price + 5.0
            candles += candle(i, open, close + 5.0, open - 4.0, close)
            price = close
        }
        // Small 2-brick Renko dip (-14 pts with fixedBrickSize = 5) that stays ABOVE Supertrend(14, 3.0) lower band
        val dipClose = price - 14.0
        candles += candle(30, price, price + 1.0, dipClose - 1.0, dipClose)

        val snapDuringDip = AiRenkoSupertrendEngine.compute(
            candles = candles,
            config = AiRenkoConfig(fixedBrickSize = 5.0, atrPeriod = 14, atrSensitivity = 3.0, adaptiveMode = false)
        )

        // Renko flipped down on the -14 pt dip (2+ bricks of size 5), while Supertrend(14, 3.0) stayed bullish
        assertFalse("Last Renko brick should be DOWN after -14 move", snapDuringDip.bricks.last().isUp)
        assertTrue("Supertrend(14, 3.0) should still be bullish on minor pullback", snapDuringDip.supertrendBullish)
        assertFalse("Renko and Supertrend should report non-confluent state", snapDuringDip.supertrendConfluent)
        assertTrue("Combined trend must stay bullish without Supertrend(14, 3.0) confluence", snapDuringDip.currentBullish)
        assertTrue("No bearish flip signal should fire without confluence", snapDuringDip.signals.none { !it.isBullish })

        // Now continue into a genuine selloff so Supertrend(14, 3.0) ALSO breaks bearish
        var sellPrice = dipClose
        for (i in 31 until 55) {
            val open = sellPrice
            val close = sellPrice - 12.0
            candles += candle(i, open, open + 2.0, close - 2.0, close)
            sellPrice = close
        }

        val snapAfterBreakdown = AiRenkoSupertrendEngine.compute(
            candles = candles,
            config = AiRenkoConfig(fixedBrickSize = 5.0, atrPeriod = 14, atrSensitivity = 3.0, adaptiveMode = false)
        )

        assertFalse("Supertrend(14, 3.0) should flip bearish after breakdown", snapAfterBreakdown.supertrendBullish)
        assertTrue("Renko and Supertrend(14, 3.0) should now be confluent", snapAfterBreakdown.supertrendConfluent)
        assertFalse("Combined trend should now be bearish", snapAfterBreakdown.currentBullish)
        val bearishSignal = snapAfterBreakdown.signals.firstOrNull { !it.isBullish }
        assertNotNull("Expected confluent bearish flip signal", bearishSignal)
        assertTrue(bearishSignal!!.supertrendConfluent)
        assertNotNull(bearishSignal.supertrendLevel)
    }

    @Test
    fun wickPriceSourceMode_closeVsHlc3ProducesDistinctBrickProgression() {
        // Bar 0: flat at 100 (both CLOSE=100 and HLC3=100)
        // Bar 1: big upper wick (open=100, high=136, low=100, close=100)
        //   - CLOSE = 100.0 -> diff = 0.0 -> 0 bricks
        //   - HLC3 = (136 + 100 + 100) / 3 = 112.0 -> diff = +12.0 >= 10.0 -> 1 UP brick [100 -> 110]
        val candles = listOf(
            candle(0, open = 100.0, high = 100.0, low = 100.0, close = 100.0),
            candle(1, open = 100.0, high = 136.0, low = 100.0, close = 100.0)
        )

        val closeSnap = AiRenkoSupertrendEngine.compute(
            candles = candles,
            config = AiRenkoConfig(fixedBrickSize = 10.0, priceSource = RenkoPriceSource.CLOSE)
        )
        val hlc3Snap = AiRenkoSupertrendEngine.compute(
            candles = candles,
            config = AiRenkoConfig(fixedBrickSize = 10.0, priceSource = RenkoPriceSource.HLC3)
        )

        assertEquals(0, closeSnap.bricks.size)
        assertEquals(1, hlc3Snap.bricks.size)
        assertTrue(hlc3Snap.bricks.first().isUp)
        assertEquals(100.0, hlc3Snap.bricks.first().open, 1e-9)
        assertEquals(110.0, hlc3Snap.bricks.first().close, 1e-9)
    }
}
