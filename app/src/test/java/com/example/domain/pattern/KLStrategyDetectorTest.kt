package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class KLStrategyDetectorTest {

    private val baseEpoch = Instant.parse("2026-11-10T03:45:00Z")
    private val detector = KLStrategyDetector()

    private fun bar(i: Int, o: Double, h: Double, l: Double, c: Double): Candle =
        Candle(baseEpoch.plusSeconds(i * 1800L), o, h, l, c, 15_000.0)

    private fun buildKlResistanceSeries(): List<Candle> = listOf(
        bar(0, 100.0, 104.0, 99.0, 103.0),
        bar(1, 103.0, 108.0, 102.0, 107.0),
        bar(2, 107.0, 115.0, 106.0, 113.0), // Confirmed Swing High #1 @ 115.0
        bar(3, 113.0, 113.5, 106.0, 107.0),
        bar(4, 107.0, 109.0, 102.0, 103.0),
        bar(5, 103.0, 107.0, 101.0, 106.0),
        bar(6, 106.0, 114.8, 105.0, 112.0), // Confirmed Swing High #2 @ 114.8 (clusters with 115.0)
        bar(7, 112.0, 112.5, 106.0, 107.0),
        bar(8, 107.0, 108.0, 103.0, 104.0),
        bar(9, 104.0, 110.0, 103.5, 109.5), // Rally back toward KL resistance
        // Bar 10: Liquidity sweep above 115.0 (high 116.8), closes weak at 109.2 (shooting-star / bearish sweep)
        bar(10, 110.2, 116.8, 108.8, 109.2)
    )

    @Test
    fun detect_rejectsNon30mTimeframes() {
        val candles = buildKlResistanceSeries()
        val resM5 = detector.detect(PatternDetectionContext("NIFTY", MarketSegment.NSE, Timeframe.M5, candles))
        val resH1 = detector.detect(PatternDetectionContext("NIFTY", MarketSegment.NSE, Timeframe.H1, candles))
        assertTrue(resM5.signals.isEmpty())
        assertTrue(resM5.zones.isEmpty())
        assertTrue(resH1.signals.isEmpty())
    }

    @Test
    fun detect_emits30mBearishShortSignalOnKeyLevelSweepRejection() {
        val candles = buildKlResistanceSeries()
        val result = detector.detect(
            PatternDetectionContext(
                symbol = "NIFTY",
                segment = MarketSegment.NSE,
                timeframe = Timeframe.M30,
                closedCandles = candles
            )
        )

        assertTrue("Expected at least one KL resistance zone", result.zones.isNotEmpty())
        assertEquals("Expected one bearish KL signal", 1, result.signals.size)

        val sig = result.signals.first()
        assertEquals(PatternType.KL_STRATEGY, sig.patternType)
        assertEquals(Timeframe.M30, sig.timeframe)
        assertEquals(TradeSide.SHORT, sig.side)
        assertNotNull(sig.zone)
        assertTrue("SHORT SL must be above entry", sig.stopLoss > sig.entryPrice)
        assertTrue("SHORT T1 must be below entry", sig.target1 < sig.entryPrice)
        assertTrue("SHORT T2 must be below T1", sig.target2 < sig.target1)
        assertTrue(sig.confidenceScore in 40..95)
    }

    @Test
    fun detect_isStrictlyBearishOnlyAndNeverEmitsLongSignals() {
        // Strong bullish breakout above KL resistance -> must NOT emit LONG
        val candles = buildKlResistanceSeries().dropLast(1) + bar(10, 110.0, 122.0, 109.5, 121.0)
        val result = detector.detect(
            PatternDetectionContext("RELIANCE", MarketSegment.NSE, Timeframe.M30, candles)
        )
        assertTrue("KLStrategyDetector must never emit LONG signals", result.signals.none { it.side == TradeSide.LONG })
        assertTrue("Bullish breakout close above KL high must not emit SHORT", result.signals.isEmpty())
    }
}
