package com.example.domain.scalp

import com.example.domain.model.MarketSegment
import com.example.domain.pattern.Ema11PivotScalpDetector
import com.example.domain.pattern.OptionScalpDetectorShared
import com.example.domain.pattern.PatternDetectionContext
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.TradeSide
import com.example.domain.pattern.VwapEma921Rsi5ScalpDetector
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OptionScalpEngineTest {

    private val ist: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun istInstant(year: Int, month: Int, day: Int, hour: Int, minute: Int): Instant =
        LocalDateTime.of(year, month, day, hour, minute).atZone(ist).toInstant()

    private fun candle(
        ts: Instant,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double = 10_000.0
    ) = Candle(
        timestamp = ts,
        open = open,
        high = high,
        low = low,
        close = close,
        volume = volume
    )

    /**
     * Builds a clean bullish intraday trend above VWAP followed by a short 2-bar pullback
     * into the 9/11/21 EMA pocket (dipping RSI(5) <= 40) and a bullish engulfing curl candle.
     */
    private fun buildBullishPullbackSeries(
        startIst: Instant = istInstant(2026, 12, 14, 9, 15),
        barMinutes: Long = 3L,
        basePrice: Double = 24_500.0,
        priorDayBars: List<Candle> = emptyList()
    ): List<Candle> {
        val list = mutableListOf<Candle>()
        list += priorDayBars
        var price = basePrice
        // 25 realistic uptrend bars (alternating +10 impulses and -2 breathers) so 9 EMA > 11 EMA > 21 EMA > VWAP
        for (i in 0 until 25) {
            val ts = startIst.plusSeconds(i * barMinutes * 60L)
            val o = price
            val delta = if (i % 4 == 3) -2.0 else 9.0
            val c = price + delta
            list += candle(ts, o, maxOf(o, c) + 2.0, minOf(o, c) - 2.0, c, volume = 10_000.0)
            price = c
        }
        // 2-bar controlled pullback into 9/11/21 EMA (still above VWAP) so RSI(5) dips below 35
        val pb1Ts = startIst.plusSeconds(25 * barMinutes * 60L)
        val pb1Open = price
        val pb1Close = price - 16.0
        list += candle(pb1Ts, pb1Open, pb1Open + 1.0, pb1Close - 2.0, pb1Close, volume = 9_500.0)

        val pb2Ts = startIst.plusSeconds(26 * barMinutes * 60L)
        val pb2Open = pb1Close
        val pb2Close = pb1Close - 16.0
        list += candle(pb2Ts, pb2Open, pb2Open + 1.0, pb2Close - 4.0, pb2Close, volume = 9_000.0)

        // Engulfing rejection curl candle snapping back above 9 & 11 EMA with volume expansion
        val trigTs = startIst.plusSeconds(27 * barMinutes * 60L)
        val trigOpen = pb2Close - 1.0
        val trigLow = pb2Close - 6.0
        val trigClose = pb2Open + 22.0
        list += candle(trigTs, trigOpen, trigClose + 2.0, trigLow, trigClose, volume = 22_000.0)
        return list
    }

    @Test
    fun vwapEma921Rsi5AndEma11PivotDetectBullishCallScalp() {
        // Prior day far enough overhead (PDH at 25,000) so Room-to-Move is wide open
        val priorDay = listOf(
            candle(istInstant(2026, 12, 11, 14, 0), 24_200.0, 25_000.0, 24_100.0, 24_450.0, 15_000.0),
            candle(istInstant(2026, 12, 11, 15, 0), 24_450.0, 24_980.0, 24_200.0, 24_480.0, 15_000.0)
        )
        val candles = buildBullishPullbackSeries(priorDayBars = priorDay)

        val analysis = OptionScalpEngine.evaluate(
            candles = candles,
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M3
        )

        val vwapSig = analysis.signals.firstOrNull { it.kind == OptionScalpStrategyKind.VWAP_EMA9_21_RSI5 }
        val ema11Sig = analysis.signals.firstOrNull { it.kind == OptionScalpStrategyKind.EMA11_PIVOT_REACTION }

        assertNotNull("Expected VWAP + 9/21 EMA + RSI(5) Call signal", vwapSig)
        assertTrue(vwapSig!!.isLong)
        assertTrue(vwapSig.rsi5 > vwapSig.prevRsi5)
        assertTrue(vwapSig.entryPrice > vwapSig.vwap)
        assertTrue(vwapSig.target1 > vwapSig.entryPrice)
        assertTrue(vwapSig.stopLoss < vwapSig.entryPrice)

        assertNotNull("Expected 11 EMA + Pivot Reaction Call signal", ema11Sig)
        assertTrue(ema11Sig!!.isLong)
        assertFalse(ema11Sig.mcxEveningVwapBypassed)
    }

    @Test
    fun vwapChopFilterSuppressesWhipsawSignals() {
        val start = istInstant(2026, 12, 14, 9, 15)
        val candles = (0 until 32).map { i ->
            val ts = start.plusSeconds(i * 60L)
            val up = i % 2 == 0
            val open = if (up) 24_500.0 else 24_510.0
            val close = if (up) 24_512.0 else 24_498.0
            candle(ts, open, 24_515.0, 24_495.0, close, volume = 10_000.0)
        }
        val analysis = OptionScalpEngine.evaluate(
            candles = candles,
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M1
        )
        assertTrue(
            "Choppy whipsaw around VWAP/11 EMA must produce zero scalp signals",
            analysis.signals.isEmpty()
        )
    }

    @Test
    fun ema11RoomToMoveVetoBlocksEntryDirectlyBelowPivotWall() {
        // Build the exact same bullish pullback ending near ~24,640,
        // but place prior day PDH right at 24,645 (< 12 pts room on NIFTY).
        val triggerSeriesNoPrior = buildBullishPullbackSeries()
        val triggerClose = triggerSeriesNoPrior.last().close
        val tightWallPdh = triggerClose + 6.0 // Only 6 pts room (< 12 pt Nifty minimum!)
        val priorDayWithWall = listOf(
            candle(istInstant(2026, 12, 11, 14, 0), 24_100.0, tightWallPdh, 24_000.0, 24_200.0, 15_000.0),
            candle(istInstant(2026, 12, 11, 15, 0), 24_200.0, tightWallPdh - 2.0, 24_050.0, 24_250.0, 15_000.0)
        )
        val candles = buildBullishPullbackSeries(priorDayBars = priorDayWithWall)
        val analysis = OptionScalpEngine.evaluate(
            candles = candles,
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M3
        )
        val ema11SignalsAtTrigger = analysis.signals.filter {
            it.kind == OptionScalpStrategyKind.EMA11_PIVOT_REACTION && it.barIndex == candles.lastIndex
        }
        assertTrue(
            "11 EMA Pivot model must veto Call buy with only 6 pts room before PDH resistance wall",
            ema11SignalsAtTrigger.isEmpty()
        )
    }

    @Test
    fun mcxGoldEveningSessionBypassesMorningVwap() {
        // Morning session high-volume bars far above evening price so Session VWAP is way above 76,500
        val list = mutableListOf<Candle>()
        val morningStart = istInstant(2026, 12, 14, 10, 0)
        for (i in 0 until 6) {
            list += candle(
                ts = morningStart.plusSeconds(i * 300L),
                open = 78_000.0,
                high = 78_100.0,
                low = 77_900.0,
                close = 78_050.0,
                volume = 100_000.0
            )
        }
        // Evening US session (> 17:30 IST) uptrend & pullback around 76,500 (strictly BELOW morning VWAP!)
        val eveningStart = istInstant(2026, 12, 14, 17, 35)
        var price = 76_400.0
        for (i in 0 until 22) {
            val ts = eveningStart.plusSeconds(i * 300L)
            val o = price
            val c = price + 20.0
            list += candle(ts, o, c + 8.0, o - 8.0, c, volume = 5_000.0)
            price = c
        }
        val pb1Ts = eveningStart.plusSeconds(22 * 300L)
        list += candle(pb1Ts, price, price + 5.0, price - 45.0, price - 40.0, volume = 4_500.0)
        val pb2Ts = eveningStart.plusSeconds(23 * 300L)
        val pb2Open = price - 40.0
        val pb2Close = pb2Open - 30.0
        list += candle(pb2Ts, pb2Open, pb2Open + 5.0, pb2Close - 15.0, pb2Close, volume = 4_500.0)
        val trigTs = eveningStart.plusSeconds(24 * 300L)
        list += candle(trigTs, pb2Close - 2.0, pb2Open + 55.0, pb2Close - 20.0, pb2Open + 48.0, volume = 12_000.0)

        val analysis = OptionScalpEngine.evaluate(
            candles = list,
            symbol = "GOLD",
            segment = MarketSegment.MCX,
            timeframe = Timeframe.M5
        )
        val ema11Evening = analysis.signals.lastOrNull { it.kind == OptionScalpStrategyKind.EMA11_PIVOT_REACTION }
        assertNotNull("Expected MCX Gold evening 5m 11 EMA signal even below morning VWAP", ema11Evening)
        assertTrue(ema11Evening!!.mcxEveningVwapBypassed)
        assertTrue(ema11Evening.entryPrice < ema11Evening.vwap)
    }

    @Test
    fun threeCandleMomentumRuleTriggersTimeStopOnStagnation() {
        val priorDay = listOf(
            candle(istInstant(2026, 12, 11, 14, 0), 24_200.0, 25_200.0, 24_100.0, 24_450.0, 15_000.0),
            candle(istInstant(2026, 12, 11, 15, 0), 24_450.0, 25_150.0, 24_200.0, 24_480.0, 15_000.0)
        )
        val base = buildBullishPullbackSeries(priorDayBars = priorDay).toMutableList()
        val sigBar = base.last()
        // Append 3 sideways inside candles that fail to break sigBar.high
        for (k in 1..3) {
            base += candle(
                ts = sigBar.timestamp.plusSeconds(k * 180L),
                open = sigBar.close - 2.0,
                high = sigBar.high - 1.5,
                low = sigBar.close - 5.0,
                close = sigBar.close - 1.0,
                volume = 6_000.0
            )
        }
        val analysis = OptionScalpEngine.evaluate(
            candles = base,
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M3
        )
        val signalAtTrig = analysis.signals.firstOrNull { it.barIndex == base.size - 4 }
        assertNotNull(signalAtTrig)
        assertEquals(3, signalAtTrig!!.barsSinceSignal)
        assertFalse(signalAtTrig.threeCandleBreakoutConfirmed)
        assertTrue(signalAtTrig.threeCandleTimeStopTriggered)
    }

    @Test
    fun dec2026ContractPlansEnforceLotSizesExpiryRolloverAndLimitOnly() {
        // Tuesday 2026-12-15 at 14:00 IST -> Nifty expiry rollover warning active!
        val tuesdayAfternoonMs = istInstant(2026, 12, 15, 14, 0).toEpochMilli()
        val niftyPlan = OptionScalpEngine.buildContractPlan(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            spotPrice = 24_520.0,
            spotStopLoss = 24_500.0,
            isLong = true,
            strategyKind = OptionScalpStrategyKind.VWAP_EMA9_21_RSI5,
            nowMillis = tuesdayAfternoonMs
        )
        assertNotNull(niftyPlan)
        assertEquals(65, niftyPlan!!.lotSize)
        assertEquals("24,500 CE", niftyPlan.contractLabel)
        assertNotNull(niftyPlan.expiryRolloverWarning)
        assertTrue(niftyPlan.expiryRolloverWarning!!.contains("NEXT WEEK", ignoreCase = true))
        assertNotNull(niftyPlan.estimatedRiskPerLotInr)
        assertFalse(niftyPlan.limitOrderOnly)

        val wednesdayMorningMs = istInstant(2026, 12, 16, 10, 30).toEpochMilli()
        val niftyWed = OptionScalpEngine.buildContractPlan(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            spotPrice = 24_520.0,
            spotStopLoss = 24_500.0,
            isLong = true,
            strategyKind = OptionScalpStrategyKind.VWAP_EMA9_21_RSI5,
            nowMillis = wednesdayMorningMs
        )
        assertNull(niftyWed!!.expiryRolloverWarning)

        val bankNiftyPlan = OptionScalpEngine.buildContractPlan(
            symbol = "BANKNIFTY",
            segment = MarketSegment.NSE,
            spotPrice = 52_140.0,
            spotStopLoss = 52_090.0,
            isLong = true,
            strategyKind = OptionScalpStrategyKind.EMA11_PIVOT_REACTION,
            nowMillis = wednesdayMorningMs
        )
        assertNotNull(bankNiftyPlan)
        assertEquals(30, bankNiftyPlan!!.lotSize)
        assertTrue(bankNiftyPlan.expiryRule.contains("Monthly", ignoreCase = true))
        assertEquals("52,000 CE", bankNiftyPlan.contractLabel)
        assertEquals("52,100 CE", bankNiftyPlan.secondaryContractLabel)

        val sensexPlan = OptionScalpEngine.buildContractPlan(
            symbol = "SENSEX",
            segment = MarketSegment.BSE,
            spotPrice = 80_460.0,
            spotStopLoss = 80_510.0,
            isLong = false,
            strategyKind = OptionScalpStrategyKind.EMA11_PIVOT_REACTION,
            nowMillis = wednesdayMorningMs
        )
        assertNotNull(sensexPlan)
        assertEquals(20, sensexPlan!!.lotSize)
        assertTrue(sensexPlan.limitOrderOnly)
        assertTrue(sensexPlan.expiryRule.contains("Thursday", ignoreCase = true))
        assertEquals("80,500 PE", sensexPlan.contractLabel)

        val goldPlan = OptionScalpEngine.buildContractPlan(
            symbol = "GOLD",
            segment = MarketSegment.MCX,
            spotPrice = 76_480.0,
            spotStopLoss = 76_420.0,
            isLong = true,
            strategyKind = OptionScalpStrategyKind.EMA11_PIVOT_REACTION,
            nowMillis = istInstant(2026, 12, 16, 19, 0).toEpochMilli()
        )
        assertNotNull(goldPlan)
        assertEquals("GOLDM", goldPlan!!.underlying)
        assertTrue(goldPlan.limitOrderOnly)
        assertTrue(goldPlan.recommendedTimeframe.contains("5m"))
    }

    @Test
    fun patternDetectorsEmitMetadataAndRoundTripCleanly() {
        val priorDay = listOf(
            candle(istInstant(2026, 12, 11, 14, 0), 24_200.0, 25_200.0, 24_100.0, 24_450.0, 15_000.0),
            candle(istInstant(2026, 12, 11, 15, 0), 24_450.0, 25_150.0, 24_200.0, 24_480.0, 15_000.0)
        )
        val candles = buildBullishPullbackSeries(priorDayBars = priorDay)
        val ctx = PatternDetectionContext(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.M3,
            closedCandles = candles
        )

        val vwapRes = VwapEma921Rsi5ScalpDetector().detect(ctx)
        val ema11Res = Ema11PivotScalpDetector().detect(ctx)

        assertTrue(vwapRes.signals.isNotEmpty())
        assertTrue(ema11Res.signals.isNotEmpty())

        val vwapSig = vwapRes.signals.last()
        assertEquals(PatternType.VWAP_EMA9_21_RSI5_SCALP, vwapSig.patternType)
        assertEquals(TradeSide.LONG, vwapSig.side)
        assertTrue(OptionScalpDetectorShared.isOptionScalpPattern(vwapSig.patternType))

        val parsedMeta = OptionScalpDetectorShared.parseMetadata(vwapSig)
        assertEquals(OptionScalpStrategyKind.VWAP_EMA9_21_RSI5, parsedMeta.kind)
        assertTrue(parsedMeta.ema9 > parsedMeta.ema21)
        assertTrue(OptionScalpDetectorShared.displayReasons(vwapSig).none { it.startsWith("[SCALP_META|") })

        val ema11Sig = ema11Res.signals.last()
        assertEquals(PatternType.EMA11_PIVOT_SCALP, ema11Sig.patternType)
        val parsedEma11 = OptionScalpDetectorShared.parseMetadata(ema11Sig)
        assertEquals(OptionScalpStrategyKind.EMA11_PIVOT_REACTION, parsedEma11.kind)
    }
}
