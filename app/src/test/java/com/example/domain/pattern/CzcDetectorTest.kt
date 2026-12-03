package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CzcDetectorTest {

    private val baseEpoch = Instant.parse("2026-11-10T03:45:00Z")

    private fun bar(i: Int, o: Double, h: Double, l: Double, c: Double, stepSec: Long = 900L): Candle =
        Candle(baseEpoch.plusSeconds(i * stepSec), o, h, l, c, 12_000.0)

    private fun buildTightBoxCandles(basePrice: Double, startIndex: Int, count: Int, boxHalf: Double = 1.5): List<Candle> =
        (0 until count).map { offset ->
            val i = startIndex + offset
            val dir = if (offset % 2 == 0) 0.5 else -0.5
            bar(
                i = i,
                o = basePrice - dir * 0.4,
                h = basePrice + boxHalf,
                l = basePrice - boxHalf,
                c = basePrice + dir * 0.4
            )
        }

    @Test
    fun detect_respectsConfigurableTimeframeAndEmitsBothLongAndShortFirstEntries() {
        val m15OnlyDetector = CzcDetector(CzcConfig(allowedTimeframes = setOf(Timeframe.M15)))

        // Lead-in bars with moderate volatility (~6 pt range) followed by tight 6-bar box [100..103]
        val leadIn = (0 until 10).map { i ->
            bar(i, 98.0 + i * 0.3, 102.0 + i * 0.3, 96.0 + i * 0.3, 99.0 + i * 0.3)
        }
        val box = buildTightBoxCandles(basePrice = 101.5, startIndex = 10, count = 6, boxHalf = 1.5)

        val longCandles = leadIn + box + bar(16, 102.2, 108.5, 102.0, 108.0) // Strong bullish breakout
        val shortCandles = leadIn + box + bar(16, 101.0, 101.2, 94.5, 95.0) // Strong bearish breakdown

        // Disallowed timeframe returns empty
        val ignoredTf = m15OnlyDetector.detect(
            PatternDetectionContext("RELIANCE", MarketSegment.NSE, Timeframe.M5, longCandles)
        )
        assertTrue(ignoredTf.signals.isEmpty())

        val longRes = m15OnlyDetector.detect(
            PatternDetectionContext("RELIANCE", MarketSegment.NSE, Timeframe.M15, longCandles)
        )
        assertEquals(1, longRes.signals.size)
        val longSig = longRes.signals.first()
        assertEquals(TradeSide.LONG, longSig.side)
        assertFalse(longSig.isSecondEntry)
        assertTrue(longSig.stopLoss < longSig.entryPrice && longSig.target1 > longSig.entryPrice)

        val shortRes = m15OnlyDetector.detect(
            PatternDetectionContext("RELIANCE", MarketSegment.NSE, Timeframe.M15, shortCandles)
        )
        assertEquals(1, shortRes.signals.size)
        val shortSig = shortRes.signals.first()
        assertEquals(TradeSide.SHORT, shortSig.side)
        assertFalse(shortSig.isSecondEntry)
        assertTrue(shortSig.stopLoss > shortSig.entryPrice && shortSig.target1 < shortSig.entryPrice)
    }

    @Test
    fun detect_identifiesSecondEntryOnPullbackRetestOfBrokenCzcZone() {
        val detector = CzcDetector()
        val leadIn = (0 until 10).map { i ->
            bar(i, 98.0 + i * 0.3, 102.0 + i * 0.3, 96.0 + i * 0.3, 99.0 + i * 0.3)
        }
        val box = buildTightBoxCandles(basePrice = 101.5, startIndex = 10, count = 6, boxHalf = 1.5) // [100..103]

        val candles = leadIn + box + listOf(
            bar(16, 102.5, 108.0, 102.0, 107.5), // Bar 16: First breakout above 103.0
            bar(17, 107.5, 108.2, 104.2, 105.0), // Bar 17: Pullback toward top of box
            // Bar 18: Retests zone high (low 102.8 <= 103.0) and rejects sharply upward (hammer + strong close 107.8)
            bar(18, 105.0, 108.2, 102.8, 107.8)
        )

        val res = detector.detect(
            PatternDetectionContext("RELIANCE", MarketSegment.NSE, Timeframe.M15, candles)
        )

        assertEquals("Expected second-entry LONG signal", 1, res.signals.size)
        val sig = res.signals.first()
        assertEquals(TradeSide.LONG, sig.side)
        assertTrue("Expected isSecondEntry = true", sig.isSecondEntry)
        assertTrue(sig.stopLoss < sig.entryPrice)
    }

    @Test
    fun detect_appliesGoldAndBtcMultipliersForWiderZonesAndStopBuffers() {
        val detector = CzcDetector()

        assertTrue(
            detector.zoneAtrMultiplierFor(InstrumentRiskProfile.GOLD) >
                detector.zoneAtrMultiplierFor(InstrumentRiskProfile.EQUITY)
        )
        assertTrue(
            detector.zoneAtrMultiplierFor(InstrumentRiskProfile.BTC_CRYPTO) >
                detector.zoneAtrMultiplierFor(InstrumentRiskProfile.GOLD)
        )

        // Build identical candles and compare Equity vs Gold vs BTC micro SL distance
        val leadIn = (0 until 10).map { i ->
            bar(i, 980.0 + i * 2.0, 1000.0 + i * 2.0, 960.0 + i * 2.0, 985.0 + i * 2.0)
        }
        val box = buildTightBoxCandles(basePrice = 1005.0, startIndex = 10, count = 6, boxHalf = 10.0)
        val breakout = leadIn + box + bar(16, 1012.0, 1050.0, 1010.0, 1048.0)

        val eqSig = detector.detect(
            PatternDetectionContext("RELIANCE", MarketSegment.NSE, Timeframe.M15, breakout)
        ).signals.first()
        val goldSig = detector.detect(
            PatternDetectionContext("GOLDM", MarketSegment.MCX, Timeframe.M15, breakout)
        ).signals.first()
        val btcSig = detector.detect(
            PatternDetectionContext("BTCUSDT", MarketSegment.CRYPTO, Timeframe.M15, breakout)
        ).signals.first()

        assertTrue("Gold SL risk should exceed Equity SL risk", goldSig.riskDistance > eqSig.riskDistance)
        assertTrue("BTC SL risk should exceed Gold SL risk", btcSig.riskDistance > goldSig.riskDistance)
    }
}
