package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class BlockDetectorTest {

    private val baseEpoch = Instant.parse("2026-11-10T03:45:00Z")
    private val detector = BlockDetector()

    private fun bar(i: Int, o: Double, h: Double, l: Double, c: Double): Candle =
        Candle(baseEpoch.plusSeconds(i * 1800L), o, h, l, c, 20_000.0)

    private fun buildBullishBosBase(): List<Candle> = listOf(
        bar(0, 100.0, 103.0, 99.0, 102.0),
        bar(1, 102.0, 106.0, 101.0, 105.0),
        bar(2, 105.0, 110.0, 104.0, 109.0), // Confirmed Swing High @ 110.0 (confirmed at bar 4)
        bar(3, 109.0, 109.5, 104.0, 105.0),
        bar(4, 105.0, 106.5, 102.0, 103.0), // Last bearish OB origin candle [102.0 .. 106.5]
        bar(5, 103.5, 114.0, 103.0, 113.5), // Bullish BoS closing strictly above 110.0!
        bar(6, 113.5, 114.5, 108.0, 109.0)  // Pullback toward bullish OB [102.0 .. 106.5]
    )

    private fun buildBearishBosBase(): List<Candle> = listOf(
        bar(0, 120.0, 121.0, 117.0, 118.0),
        bar(1, 118.0, 119.0, 114.0, 115.0),
        bar(2, 115.0, 116.0, 110.0, 111.0), // Confirmed Swing Low @ 110.0 (confirmed at bar 4)
        bar(3, 111.0, 115.5, 110.5, 114.5),
        bar(4, 114.5, 118.0, 113.5, 117.0), // Last bullish OB origin candle [113.5 .. 118.0]
        bar(5, 116.5, 117.0, 106.0, 106.5), // Bearish BoS closing strictly below 110.0!
        bar(6, 106.5, 112.0, 106.0, 111.0)  // Pullback toward bearish OB [113.5 .. 118.0]
    )

    @Test
    fun detect_rejectsNon30mTimeframes() {
        val candles = buildBullishBosBase() + bar(7, 107.0, 111.0, 104.0, 110.5)
        val res = detector.detect(PatternDetectionContext("NIFTY", MarketSegment.NSE, Timeframe.M15, candles))
        assertTrue(res.signals.isEmpty())
        assertTrue(res.zones.isEmpty())
    }

    @Test
    fun detect_emitsLongOnValidBullishOrderBlockMitigationAndShortOnBearishBlock() {
        // Bullish OB [102.0..106.5]: bar 7 wicks down to 104.0 (mitigates block) and closes 111.5 (hammer rejection)
        val bullCandles = buildBullishBosBase() + bar(7, 109.8, 112.0, 104.0, 111.5)
        val bullRes = detector.detect(
            PatternDetectionContext("NIFTY", MarketSegment.NSE, Timeframe.M30, bullCandles)
        )

        assertEquals(1, bullRes.signals.size)
        val bullSig = bullRes.signals.first()
        assertEquals(PatternType.BLOCK, bullSig.patternType)
        assertEquals(TradeSide.LONG, bullSig.side)
        val bullZone = bullSig.zone
        assertNotNull(bullZone)
        assertFalse(bullZone!!.isInvalidated)
        assertEquals(102.0, bullZone.low, 1e-9)
        assertEquals(106.5, bullZone.high, 1e-9)
        assertTrue(bullSig.stopLoss < bullSig.entryPrice && bullSig.target1 > bullSig.entryPrice)

        // Bearish OB [113.5..118.0]: bar 7 rallies to 116.0 (mitigates block) and prints bearish rejection close 109.0
        val bearCandles = buildBearishBosBase() + bar(7, 111.5, 116.0, 108.5, 109.0)
        val bearRes = detector.detect(
            PatternDetectionContext("NIFTY", MarketSegment.NSE, Timeframe.M30, bearCandles)
        )

        assertEquals(1, bearRes.signals.size)
        val bearSig = bearRes.signals.first()
        assertEquals(TradeSide.SHORT, bearSig.side)
        val bearZone = bearSig.zone
        assertNotNull(bearZone)
        assertFalse(bearZone!!.isInvalidated)
        assertEquals(113.5, bearZone.low, 1e-9)
        assertEquals(118.0, bearZone.high, 1e-9)
        assertTrue(bearSig.stopLoss > bearSig.entryPrice && bearSig.target1 < bearSig.entryPrice)
    }

    @Test
    fun detect_marksBlockInvalidatedWhenClosedBeyondEdgeAndNeverEmitsSignal() {
        // Bullish OB [102.0..106.5]: bar 7 closes strictly below 102.0 (invalidates block!),
        // then bar 8 bounces back inside [102.0..106.5] with a bullish candle -> MUST NOT fire!
        val invalidatedBull = buildBullishBosBase() + listOf(
            bar(7, 108.0, 108.5, 99.0, 100.0),  // Closes < 102.0 -> INVALIDATES bull OB
            bar(8, 101.0, 109.0, 100.5, 108.5)  // Bounce through invalidated zone -> ignored
        )

        val bullRes = detector.detect(
            PatternDetectionContext("NIFTY", MarketSegment.NSE, Timeframe.M30, invalidatedBull)
        )
        assertTrue("Invalidated bullish block must never emit a LONG signal", bullRes.signals.none { it.side == TradeSide.LONG })
        val bullZone = bullRes.zones.first { it.side == TradeSide.LONG }
        assertTrue("Bullish block must be flagged isInvalidated = true", bullZone.isInvalidated)
        assertNotNull(bullZone.invalidatedAtMillis)

        // Bearish OB [113.5..118.0]: bar 7 closes strictly above 118.0 -> INVALIDATES bear OB
        val invalidatedBear = buildBearishBosBase() + listOf(
            bar(7, 112.0, 121.0, 111.5, 120.0), // Closes > 118.0 -> INVALIDATES bear OB
            bar(8, 119.0, 119.5, 111.0, 112.0)  // Drop through invalidated zone -> ignored
        )
        val bearRes = detector.detect(
            PatternDetectionContext("NIFTY", MarketSegment.NSE, Timeframe.M30, invalidatedBear)
        )
        assertTrue("Invalidated bearish block must never emit a SHORT signal", bearRes.signals.none { it.side == TradeSide.SHORT })
        val bearZone = bearRes.zones.first { it.side == TradeSide.SHORT }
        assertTrue("Bearish block must be flagged isInvalidated = true", bearZone.isInvalidated)
        assertNotNull(bearZone.invalidatedAtMillis)
    }
}
