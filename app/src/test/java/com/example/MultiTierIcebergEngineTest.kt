package com.example

import com.example.domain.iceberg.ActiveIceberg
import com.example.domain.iceberg.CvdDivergenceKind
import com.example.domain.iceberg.FootprintReplaySimulator
import com.example.domain.iceberg.IcebergDataSource
import com.example.domain.iceberg.IcebergDetectionStatus
import com.example.domain.iceberg.IcebergSide
import com.example.domain.iceberg.IcebergStrength
import com.example.domain.iceberg.MultiTierIcebergEngine
import com.example.domain.iceberg.SignalTier
import com.example.domain.iceberg.TickLevelData
import com.example.domain.iceberg.TierTradeAction
import com.example.domain.iceberg.TierTradeRecord
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class MultiTierIcebergEngineTest {

    private val istZone = ZoneId.of("Asia/Kolkata")

    private fun istMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(istZone).toInstant().toEpochMilli()

    private fun utcMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun instrumentSpec_handlesEffectiveDateLotSizes_cryptoBps_andForexJpy() {
        val nifty = MultiTierIcebergEngine.instrumentSpecFor("NIFTY", MarketSegment.NSE, 24_200.0)
        assertEquals(65, nifty.lotSize)
        assertEquals(1_755L, nifty.freezeQty)

        val sensexDec2026 = MultiTierIcebergEngine.instrumentSpecFor(
            "SENSEX", MarketSegment.BSE, 80_000.0, LocalDate.of(2026, 12, 20)
        )
        assertEquals(20, sensexDec2026.lotSize)

        val sensexJan2027 = MultiTierIcebergEngine.instrumentSpecFor(
            "SENSEX", MarketSegment.BSE, 80_000.0, LocalDate.of(2027, 1, 1)
        )
        assertEquals(25, sensexJan2027.lotSize)

        val btc = MultiTierIcebergEngine.instrumentSpecFor("BTCUSDT", MarketSegment.CRYPTO, 90_000.0)
        val sol = MultiTierIcebergEngine.instrumentSpecFor("SOLUSDT", MarketSegment.CRYPTO, 200.0)
        assertTrue(btc.usePercentTolerance)
        assertTrue(btc.maxStallPts > sol.maxStallPts * 100.0)

        val eurUsd = MultiTierIcebergEngine.instrumentSpecFor("EURUSD", MarketSegment.FOREX, 1.0850)
        val usdJpy = MultiTierIcebergEngine.instrumentSpecFor("USDJPY", MarketSegment.FOREX, 154.20)
        assertEquals(0.0001, eurUsd.tickStep, 1e-9)
        assertEquals(0.01, usdJpy.tickStep, 1e-9)
    }

    @Test
    fun resolveEvaluationSymbol_mapsHeroZeroOptionsToFuturesProxy() {
        val (niftyProxy, usedNifty) = MultiTierIcebergEngine.resolveEvaluationSymbol("NIFTY26DEC24200CE", SignalTier.HEROZERO)
        assertEquals("NIFTY", niftyProxy)
        assertTrue(usedNifty)

        val (sensexProxy, usedSensex) = MultiTierIcebergEngine.resolveEvaluationSymbol("SENSEX26DEC80000PE", SignalTier.HEROZERO)
        assertEquals("SENSEX", sensexProxy)
        assertTrue(usedSensex)

        val (sniperOpt, usedSniper) = MultiTierIcebergEngine.resolveEvaluationSymbol("NIFTY26DEC24200CE", SignalTier.SNIPER)
        assertEquals("NIFTY26DEC24200CE", sniperOpt)
        assertFalse(usedSniper)
    }

    @Test
    fun sessionMultiplier_distinguishesIstWindowsAndCrypto() {
        assertEquals(1.5, MultiTierIcebergEngine.sessionMultiplier(istMillis(2026, 12, 21, 9, 30), MarketSegment.NSE), 1e-9)
        assertEquals(0.6, MultiTierIcebergEngine.sessionMultiplier(istMillis(2026, 12, 21, 12, 30), MarketSegment.NSE), 1e-9)
        assertEquals(1.25, MultiTierIcebergEngine.sessionMultiplier(istMillis(2026, 12, 21, 15, 0), MarketSegment.NSE), 1e-9)
        assertEquals(1.0, MultiTierIcebergEngine.sessionMultiplier(istMillis(2026, 12, 21, 9, 30), MarketSegment.CRYPTO), 1e-9)
    }

    @Test
    fun detectIcebergAtLevel_requiresAllFourConditions() {
        val ts = istMillis(2026, 12, 21, 12, 30) // midday 0.6x => NIFTY floor 30 lots (1,950 qty)
        val valid = TickLevelData(
            price = 24_200.0,
            bidVol = 5_000L,       // 80% aggressive sells -> BUY_ICEBERG
            askVol = 1_250L,
            maxVisibleTip = 1_200L, // reloadRatio = 5.2x >= 3.5
            rolling20BarAvgVol = 1_500.0, // spike = 4.17x >= 2.5
            priceBreachPts = 0.8    // <= 1.5 maxStallPts
        )
        val hit = MultiTierIcebergEngine.detectIcebergAtLevel("NIFTY", MarketSegment.NSE, valid, SignalTier.SNIPER, ts)
        assertNotNull(hit)
        assertEquals(IcebergSide.BUY_ICEBERG, hit!!.side)
        assertEquals(IcebergStrength.STRONG, hit.strength) // 96.15 lots >= 90 (150 * 0.6)
        assertEquals(IcebergDataSource.SYNTHETIC_PROXY, hit.source)

        assertNull(
            MultiTierIcebergEngine.detectIcebergAtLevel(
                "NIFTY", MarketSegment.NSE, valid.copy(maxVisibleTip = 3_000L), SignalTier.SNIPER, ts
            )
        )
        assertNull(
            MultiTierIcebergEngine.detectIcebergAtLevel(
                "NIFTY", MarketSegment.NSE, valid.copy(rolling20BarAvgVol = 4_000.0), SignalTier.SNIPER, ts
            )
        )
        assertNull(
            MultiTierIcebergEngine.detectIcebergAtLevel(
                "NIFTY", MarketSegment.NSE, valid.copy(bidVol = 3_200L, askVol = 3_050L), SignalTier.SNIPER, ts
            )
        )
        assertNull(
            MultiTierIcebergEngine.detectIcebergAtLevel(
                "NIFTY", MarketSegment.NSE, valid.copy(priceBreachPts = 3.0), SignalTier.SNIPER, ts
            )
        )
    }

    @Test
    fun validateSignalWithIceberg_enforcesGateAndHeroZeroProxy() {
        val wall = ActiveIceberg(
            id = "I1",
            symbol = "NIFTY",
            side = IcebergSide.BUY_ICEBERG,
            price = 24_205.0,
            absorbedLots = 88.0,
            reloadRatio = 4.5,
            strength = IcebergStrength.STANDARD,
            status = IcebergDetectionStatus.ACTIVE,
            source = IcebergDataSource.SYNTHETIC_PROXY,
            timestampMillis = 1_000L
        )
        val blocked = MultiTierIcebergEngine.validateSignalWithIceberg(
            "NIFTY", MarketSegment.NSE, SignalTier.SNIPER, true, 24_225.0, listOf(wall), requireConfirmation = true
        )
        assertFalse(blocked.allowed)
        assertFalse(blocked.icebergConfirmed)

        val allowedOff = MultiTierIcebergEngine.validateSignalWithIceberg(
            "NIFTY", MarketSegment.NSE, SignalTier.SNIPER, true, 24_225.0, listOf(wall), requireConfirmation = false
        )
        assertTrue(allowedOff.allowed)
        assertFalse(allowedOff.icebergConfirmed)

        val heroProxy = MultiTierIcebergEngine.validateSignalWithIceberg(
            "NIFTY26DEC24200CE", MarketSegment.NSE, SignalTier.HEROZERO, true, 24_200.0, listOf(wall), requireConfirmation = true
        )
        assertTrue(heroProxy.allowed)
        assertTrue(heroProxy.icebergConfirmed)
        assertTrue(heroProxy.usedFuturesProxy)
        assertEquals("NIFTY", heroProxy.evaluatedSymbol)
    }

    @Test
    fun manageOpenTierTrade_respectsExitModesAndBreakevenTrail() {
        val sniperExit = MultiTierIcebergEngine.manageOpenTierTrade(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            tier = SignalTier.SNIPER,
            isLong = true,
            entryPrice = 24_200.0,
            currentStopLoss = 24_180.0,
            currentPrice = 24_195.0,
            closedCandlePrice = 24_202.0,
            currentMfeR = 0.2,
            supportingIcebergPrice = 24_200.0
        )
        assertEquals(TierTradeAction.EXIT_ICEBERG_BROKEN, sniperExit.action)

        val intradayHold = MultiTierIcebergEngine.manageOpenTierTrade(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            tier = SignalTier.INTRADAY,
            isLong = true,
            entryPrice = 24_200.0,
            currentStopLoss = 24_180.0,
            currentPrice = 24_190.0,
            closedCandlePrice = 24_201.0,
            currentMfeR = 0.2,
            supportingIcebergPrice = 24_200.0
        )
        assertEquals(TierTradeAction.HOLD, intradayHold.action)

        val intradayCloseExit = MultiTierIcebergEngine.manageOpenTierTrade(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            tier = SignalTier.INTRADAY,
            isLong = true,
            entryPrice = 24_200.0,
            currentStopLoss = 24_180.0,
            currentPrice = 24_190.0,
            closedCandlePrice = 24_195.0,
            currentMfeR = 0.2,
            supportingIcebergPrice = 24_200.0
        )
        assertEquals(TierTradeAction.EXIT_ICEBERG_BROKEN, intradayCloseExit.action)

        val opposing = ActiveIceberg(
            id = "OPP",
            symbol = "NIFTY",
            side = IcebergSide.SELL_ICEBERG,
            price = 24_260.0,
            absorbedLots = 90.0,
            reloadRatio = 4.2,
            strength = IcebergStrength.STANDARD,
            status = IcebergDetectionStatus.ACTIVE,
            source = IcebergDataSource.SYNTHETIC_PROXY,
            timestampMillis = 2_000L
        )
        val heroBe = MultiTierIcebergEngine.manageOpenTierTrade(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            tier = SignalTier.HEROZERO,
            isLong = true,
            entryPrice = 24_200.0,
            currentStopLoss = 24_180.0,
            currentPrice = 24_230.0,
            currentMfeR = 1.25,
            supportingIcebergPrice = 24_200.0,
            supportingIcebergStatus = IcebergDetectionStatus.BROKEN, // HARD_SL_ONLY ignores break exit!
            opposingActiveIceberg = opposing
        )
        assertEquals(TierTradeAction.MOVE_SL_BREAKEVEN, heroBe.action)
        assertEquals(24_200.0, heroBe.newStopLoss!!, 1e-9)
    }

    @Test
    fun accountingHelpers_clampMaeAndSyncLadder_andGuardDiagonalZero() {
        assertEquals(-1.0, MultiTierIcebergEngine.clampMaeR(-1.96, standardStopOut = true), 1e-9)
        assertEquals(-0.4, MultiTierIcebergEngine.clampMaeR(-0.4, standardStopOut = true), 1e-9)

        val ladder = MultiTierIcebergEngine.syncLadderRs(1.8)
        assertEquals(4, ladder.size)
        assertTrue(ladder.all { it == 1.8 })

        assertTrue(MultiTierIcebergEngine.isDiagonalImbalance(25L, 0L))
        assertFalse(MultiTierIcebergEngine.isDiagonalImbalance(8L, 0L))
        assertTrue(MultiTierIcebergEngine.isDiagonalImbalance(30L, 10L))
        assertFalse(MultiTierIcebergEngine.isDiagonalImbalance(20L, 10L))
    }

    @Test
    fun footprintReplaySimulator_buildsSyntheticProxy_resetsCvdBySession_andSummarizesComparison() {
        val baseDay1 = istMillis(2026, 12, 21, 9, 15)
        val baseDay2 = istMillis(2026, 12, 22, 9, 15)
        val candles = listOf(
            Candle(java.time.Instant.ofEpochMilli(baseDay1), 24_200.0, 24_220.0, 24_195.0, 24_215.0, 4_000.0),
            Candle(java.time.Instant.ofEpochMilli(baseDay1 + 60_000L), 24_215.0, 24_230.0, 24_210.0, 24_228.0, 4_200.0),
            Candle(java.time.Instant.ofEpochMilli(baseDay1 + 120_000L), 24_228.0, 24_240.0, 24_220.0, 24_235.0, 4_400.0),
            Candle(java.time.Instant.ofEpochMilli(baseDay1 + 180_000L), 24_235.0, 24_245.0, 24_230.0, 24_240.0, 4_600.0),
            Candle(java.time.Instant.ofEpochMilli(baseDay1 + 240_000L), 24_240.0, 24_248.0, 24_232.0, 24_242.0, 4_800.0),
            // Day 2 session reset + big lower wick rejection bar with elevated volume
            Candle(java.time.Instant.ofEpochMilli(baseDay2), 24_235.0, 24_238.0, 24_180.0, 24_236.0, 14_000.0)
        )

        val (fpBars, detected) = FootprintReplaySimulator.buildFootprintCandles(candles, "NIFTY", MarketSegment.NSE, SignalTier.SNIPER)
        assertEquals(6, fpBars.size)
        assertTrue(fpBars.all { it.source == IcebergDataSource.SYNTHETIC_PROXY })
        assertTrue(detected.all { it.source == IcebergDataSource.SYNTHETIC_PROXY })

        val cvdNse = FootprintReplaySimulator.buildCvdSeries(fpBars, MarketSegment.NSE, resetDaily0915Ist = true, lotSize = 65)
        assertEquals(0.0, cvdNse.last().openCvd, 1e-9) // reset at Day 2 09:15 IST!

        // Crypto resets at 00:00 UTC instead of IST 09:15
        val cryptoCandles = listOf(
            Candle(java.time.Instant.ofEpochMilli(utcMillis(2026, 12, 21, 23, 55)), 90_000.0, 90_100.0, 89_950.0, 90_050.0, 500.0),
            Candle(java.time.Instant.ofEpochMilli(utcMillis(2026, 12, 22, 0, 5)), 90_050.0, 90_150.0, 90_000.0, 90_120.0, 550.0)
        )
        val (cryptoFp, _) = FootprintReplaySimulator.buildFootprintCandles(cryptoCandles, "BTCUSDT", MarketSegment.CRYPTO)
        val cvdCrypto = FootprintReplaySimulator.buildCvdSeries(cryptoFp, MarketSegment.CRYPTO, resetDaily0915Ist = true, lotSize = 1)
        assertEquals(0.0, cvdCrypto[1].openCvd, 1e-9)

        val trades = listOf(
            TierTradeRecord("T1", "NIFTY", SignalTier.SNIPER, true, 24_200.0, 24_180.0, 24_240.0, 20.0, -0.3, 2.2, 2.0, 1L, true, 80.0, 24_200.0, CvdDivergenceKind.BULLISH_ABSORPTION),
            TierTradeRecord("T2", "NIFTY", SignalTier.SNIPER, true, 24_200.0, 24_180.0, 24_180.0, 20.0, -1.6, 0.2, -1.0, 2L, false)
        )
        val report = FootprintReplaySimulator.summarizeComparison(trades, SignalTier.SNIPER)
        assertEquals(2, report.allTrades.tradeCount)
        assertEquals(50.0, report.allTrades.winRatePct, 1e-9)
        assertEquals(1.0, report.allTrades.netR, 1e-9)
        assertEquals(-0.65, report.allTrades.avgMaeR, 1e-9) // T2 raw -1.6 clamped to -1.0
        assertEquals(1, report.icebergConfirmed.tradeCount)
        assertEquals(100.0, report.icebergConfirmed.winRatePct, 1e-9)
        assertEquals(2.0, report.icebergConfirmed.netR, 1e-9)
    }
}
