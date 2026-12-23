package com.example.domain.strategy

import com.example.data.feed.live.DeltaExchangePriceFeed
import com.example.data.feed.live.DhanPriceFeed
import com.example.domain.options.BlastAssetClass
import com.example.domain.options.BlastAssetRegistry
import com.example.domain.options.ChainExposureSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Positive and negative-control validation tests for the upgraded 8-regime Blast engine,
 * 4-window priority orchestrator, asset-specific square-off rules, and new broker feed parsers.
 */
class BlastRegimeValidationTest {

    private fun baseExposure(
        symbol: String = "NIFTY",
        spot: Double = 24500.0,
        minutesRemaining: Double = 90.0,
        tradingDaysToExpiry: Int = 0,
        totalNetVexCr: Double = 12.0,
        totalNetGexCr: Double = 8.0,
        skew25dPct: Double = 1.5,
        butterfly25dPct: Double = 2.0,
        hasLiquidWings: Boolean = true,
        maxCallOiStrike: Double = 24550.0,
        maxPutOiStrike: Double = 24450.0
    ): ChainExposureSummary = ChainExposureSummary(
        symbol = symbol,
        spot = spot,
        lotSize = 65,
        expiryDate = LocalDate.of(2026, 12, 29),
        tradingDaysToExpiry = tradingDaysToExpiry,
        minutesRemaining = minutesRemaining,
        tYearsTrading = minutesRemaining / 94_500.0,
        atmStrike = 24500.0,
        atmIvDecimal = 0.16,
        atmStraddleInr = 40.0,
        totalNetGexCr = totalNetGexCr,
        totalNetVexCr = totalNetVexCr,
        totalNetCexCr = 4.0,
        totalNetVommaCr = 6.0,
        putCallSkewPct = skew25dPct,
        skew25dPct = skew25dPct,
        butterfly25dPct = butterfly25dPct,
        hasLiquidWings = hasLiquidWings,
        computeTimeMs = 1.2,
        otmCallOi = 500_000L,
        otmCallOiChange = 40_000L,
        zeroGammaFlip = 24510.0,
        maxCallOiStrike = maxCallOiStrike,
        maxCallOi = 1_200_000L,
        maxPutOiStrike = maxPutOiStrike,
        maxPutOi = 1_100_000L,
        straddlePinStrike = 24500.0,
        totalCallOi = 5_000_000L,
        totalPutOi = 5_200_000L,
        totalCallOiChange = -250_000L,
        totalPutOiChange = 300_000L,
        pcr = 1.04,
        strikes = emptyList()
    )

    private fun istAt(hour: Int, minute: Int, dayOffset: Long = 0): ZonedDateTime =
        ZonedDateTime.of(
            LocalDate.of(2026, 12, 29).plusDays(dayOffset),
            LocalTime.of(hour, minute),
            GammaBlastEngine.IST_ZONE
        )

    @Test
    fun vommaPositiveTriggersOnButterflySpikeAndRisingIv() {
        val exposure = baseExposure(minutesRemaining = 900.0, tradingDaysToExpiry = 3, butterfly25dPct = 5.5)
        val input = GammaBlastMarketInput(
            symbol = "NIFTY",
            spot = 24500.0,
            morningRangePct = 0.018,
            ivChange15mPct = 3.2,
            volOfVolPct = 5.0,
            butterflyChangePct = 42.0,
            butterflyZScore = 2.6,
            tradingDaysToExpiry = 3,
            exposure = exposure
        )
        val signals = GammaBlastEngine.evaluateAllRegimes(
            input = input,
            ist = istAt(11, 30),
            gammaScore = 40,
            gammaGatesPass = false,
            rangeBreakDir = 1,
            dteOk = true,
            windowOk = false,
            spreadOk = true,
            allow1DteMode = false,
            bypassWindowForSim = false,
            minutesToExpiry = 900.0
        )
        val vomma = signals.first { it.setup == GammaBlastSetup.VOMMA_BLAST }
        assertEquals(BlastRegimeStatus.TRIGGERED, vomma.status)
    }

    @Test
    fun vommaNegativeControlBlocksIvCrushTrap() {
        val exposure = baseExposure(minutesRemaining = 900.0, tradingDaysToExpiry = 3, butterfly25dPct = 6.0)
        val input = GammaBlastMarketInput(
            symbol = "NIFTY",
            spot = 24500.0,
            morningRangePct = 0.020,
            ivChange15mPct = -3.0, // ATM IV crushing!
            volOfVolPct = 8.0,
            butterflyChangePct = 80.0,
            butterflyZScore = 3.5,
            tradingDaysToExpiry = 3,
            exposure = exposure
        )
        val signals = GammaBlastEngine.evaluateAllRegimes(
            input = input,
            ist = istAt(11, 30),
            gammaScore = 30,
            gammaGatesPass = false,
            rangeBreakDir = -1,
            dteOk = true,
            windowOk = false,
            spreadOk = true,
            allow1DteMode = false,
            bypassWindowForSim = false,
            minutesToExpiry = 900.0
        )
        val vomma = signals.first { it.setup == GammaBlastSetup.VOMMA_BLAST }
        assertNotEquals(BlastRegimeStatus.TRIGGERED, vomma.status)
        assertEquals(BlastRegimeStatus.WATCH, vomma.status)
    }

    @Test
    fun skewFlipPositiveTriggersOn25dInversionShock() {
        val exposure = baseExposure(
            minutesRemaining = 900.0,
            tradingDaysToExpiry = 3,
            skew25dPct = -3.8,
            hasLiquidWings = true
        )
        val input = GammaBlastMarketInput(
            symbol = "NIFTY",
            spot = 24500.0,
            candleBodyRatio = 0.72,
            putCallSkewPct = -3.8,
            skewChange15mPct = -2.4,
            skewZScore = -3.2,
            skewZeroCross = true,
            tradingDaysToExpiry = 3,
            exposure = exposure
        )
        val signals = GammaBlastEngine.evaluateAllRegimes(
            input = input,
            ist = istAt(11, 15),
            gammaScore = 40,
            gammaGatesPass = false,
            rangeBreakDir = 1,
            dteOk = true,
            windowOk = false,
            spreadOk = true,
            allow1DteMode = false,
            bypassWindowForSim = false,
            minutesToExpiry = 900.0
        )
        val skew = signals.first { it.setup == GammaBlastSetup.SKEW_FLIP_BLAST }
        assertEquals(BlastRegimeStatus.TRIGGERED, skew.status)
        assertEquals(1, skew.direction)
    }

    @Test
    fun skewFlipNegativeControlBlocksIlliquidWings() {
        val exposure = baseExposure(
            minutesRemaining = 900.0,
            tradingDaysToExpiry = 3,
            skew25dPct = -6.0,
            hasLiquidWings = false // Thin / stale wing quote fakeout!
        )
        val input = GammaBlastMarketInput(
            symbol = "NIFTY",
            spot = 24500.0,
            candleBodyRatio = 0.80,
            putCallSkewPct = -6.0,
            skewChange15mPct = -4.0,
            skewZScore = -4.1,
            skewZeroCross = true,
            tradingDaysToExpiry = 3,
            exposure = exposure
        )
        val signals = GammaBlastEngine.evaluateAllRegimes(
            input = input,
            ist = istAt(11, 15),
            gammaScore = 40,
            gammaGatesPass = false,
            rangeBreakDir = 1,
            dteOk = true,
            windowOk = false,
            spreadOk = true,
            allow1DteMode = false,
            bypassWindowForSim = false,
            minutesToExpiry = 900.0
        )
        val skew = signals.first { it.setup == GammaBlastSetup.SKEW_FLIP_BLAST }
        assertEquals(BlastRegimeStatus.WATCH, skew.status)
    }

    @Test
    fun gammaNegativeControlBlocksFinal15MinuteVwapTrap() {
        val exposure = baseExposure(minutesRemaining = 12.0, tradingDaysToExpiry = 0)
        val input = GammaBlastMarketInput(
            symbol = "NIFTY",
            spot = 24560.0,
            morningHigh = 24530.0,
            morningLow = 24470.0,
            morningRangePct = 0.0025,
            move15m = 45.0,
            candleBodyRatio = 0.85,
            volumeRatio = 2.0,
            ivChange15mPct = 3.0,
            oiFlow = 0.45,
            tradingDaysToExpiry = 0,
            exposure = exposure
        )
        val readiness = GammaBlastEngine.evaluateReadiness(
            input = input,
            now = istAt(15, 18),
            allow1DteMode = false,
            bypassWindowForSim = false
        )
        val gamma = readiness.regimeSignals.first { it.setup == GammaBlastSetup.GAMMA_BLAST }
        assertEquals(BlastRegimeStatus.OFF_WINDOW, gamma.status)
        assertTrue(readiness.hardGates.any { it.code == "WIN" && !it.passed })
    }

    @Test
    fun vannaNegativeControlBlocksBelowVwapFallingKnife() {
        val exposure = baseExposure(minutesRemaining = 900.0, tradingDaysToExpiry = 3, totalNetVexCr = 18.0)
        val input = GammaBlastMarketInput(
            symbol = "NIFTY",
            spot = 24500.0,
            move15m = 60.0,
            ivChange15mPct = -4.5,
            aboveVwap = false, // Still trapped below VWAP!
            tradingDaysToExpiry = 3,
            exposure = exposure
        )
        val signals = GammaBlastEngine.evaluateAllRegimes(
            input = input,
            ist = istAt(12, 0),
            gammaScore = 40,
            gammaGatesPass = false,
            rangeBreakDir = 1,
            dteOk = true,
            windowOk = false,
            spreadOk = true,
            allow1DteMode = false,
            bypassWindowForSim = false,
            minutesToExpiry = 900.0
        )
        val vanna = signals.first { it.setup == GammaBlastSetup.VANNA_BLAST }
        assertNotEquals(BlastRegimeStatus.TRIGGERED, vanna.status)
    }

    @Test
    fun priorityOrchestratorWindowAPicksGammaAndSuppressesVommaVega() {
        val signals = listOf(
            BlastRegimeSignal(GammaBlastSetup.GAMMA_BLAST, 84, 1, BlastRegimeStatus.TRIGGERED, "GB"),
            BlastRegimeSignal(GammaBlastSetup.VOMMA_BLAST, 95, -1, BlastRegimeStatus.TRIGGERED, "VM"),
            BlastRegimeSignal(GammaBlastSetup.VEGA_BLAST, 90, -1, BlastRegimeStatus.TRIGGERED, "VB"),
            BlastRegimeSignal(GammaBlastSetup.OI_SQUEEZE, 88, 1, BlastRegimeStatus.TRIGGERED, "OS")
        )
        val result = GammaBlastEngine.arbitrateActiveRegimes(
            signals = signals,
            input = GammaBlastMarketInput(symbol = "NIFTY", spot = 24500.0),
            minutesToExpiry = 90.0
        )
        assertEquals(GammaBlastSetup.GAMMA_BLAST, result.dominant?.setup)
        assertTrue(GammaBlastSetup.VOMMA_BLAST in result.suppressed)
        assertTrue(GammaBlastSetup.VEGA_BLAST in result.suppressed)
    }

    @Test
    fun priorityOrchestratorWindowBPicksVommaOverVega() {
        val signals = listOf(
            BlastRegimeSignal(GammaBlastSetup.VEGA_BLAST, 96, -1, BlastRegimeStatus.TRIGGERED, "VB"),
            BlastRegimeSignal(GammaBlastSetup.VOMMA_BLAST, 82, -1, BlastRegimeStatus.TRIGGERED, "VM")
        )
        val result = GammaBlastEngine.arbitrateActiveRegimes(
            signals = signals,
            input = GammaBlastMarketInput(
                symbol = "NIFTY",
                spot = 24500.0,
                butterflyChangePct = 40.0,
                butterflyZScore = 2.4
            ),
            minutesToExpiry = 900.0
        )
        assertEquals(GammaBlastSetup.VOMMA_BLAST, result.dominant?.setup)
    }

    @Test
    fun priorityOrchestratorWindowCPicksSkewFlipOnZScoreShock() {
        val signals = listOf(
            BlastRegimeSignal(GammaBlastSetup.VEGA_BLAST, 92, -1, BlastRegimeStatus.TRIGGERED, "VB"),
            BlastRegimeSignal(GammaBlastSetup.SKEW_FLIP_BLAST, 80, 1, BlastRegimeStatus.TRIGGERED, "SF")
        )
        val result = GammaBlastEngine.arbitrateActiveRegimes(
            signals = signals,
            input = GammaBlastMarketInput(
                symbol = "NIFTY",
                spot = 24500.0,
                skewZScore = -2.9
            ),
            minutesToExpiry = 900.0
        )
        assertEquals(GammaBlastSetup.SKEW_FLIP_BLAST, result.dominant?.setup)
    }

    @Test
    fun assetSpecificSquareOffTimesMatchExchangeSessions() {
        val nifty = BlastAssetRegistry.specFor("NIFTY")
        val gold = BlastAssetRegistry.specFor("GOLD")
        val btc = BlastAssetRegistry.specFor("BTCUSDT")
        assertEquals(LocalTime.of(15, 20), BlastAssetRegistry.squareOffTimeIst(nifty))
        assertEquals(LocalTime.of(23, 20), BlastAssetRegistry.squareOffTimeIst(gold))
        assertNull(BlastAssetRegistry.squareOffTimeIst(btc))
        assertEquals(BlastAssetClass.CRYPTO, btc.assetClass)
    }

    @Test
    fun parsesDhanBinaryTickerPacketLittleEndian() {
        val packet = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(2.toByte())         // ResponseCode 2 = Ticker
            putShort(16.toShort())  // Message length
            put(0.toByte())         // Exchange segment IDX_I
            putInt(13)              // SecurityId 13 = NIFTY
            putFloat(24512.75f)     // LTP
            putInt(1_766_000_000)   // LTT
        }.array()

        val parsed = DhanPriceFeed.parseDhanBinaryPacket(packet, mapOf("13" to "NIFTY"))
        assertNotNull(parsed)
        assertEquals("NIFTY", parsed!!.first)
        assertEquals(24512.75, parsed.second, 0.01)
    }

    @Test
    fun parsesDeltaExchangeTickerJson() {
        val json = """{"type":"v2/ticker","symbol":"BTCUSD","mark_price":"94250.5","close":94210.0}"""
        val parsed = DeltaExchangePriceFeed.parseDeltaTickerJson(json)
        assertNotNull(parsed)
        assertEquals("BTCUSD", parsed!!.first)
        assertEquals(94250.5, parsed.second, 1e-6)
    }

    @Test
    fun dynamicOptionsRiskScalesByRegimeAndIv() {
        val calmInput = GammaBlastMarketInput(symbol = "NIFTY", spot = 24500.0, atmIvDecimal = 0.14, tradingDaysToExpiry = 0)
        val highIvInput = GammaBlastMarketInput(symbol = "NIFTY", spot = 24500.0, atmIvDecimal = 0.24, tradingDaysToExpiry = 0)

        val charmCalm = GammaBlastEngine.computeDynamicRiskProfile(GammaBlastSetup.CHARM_BLAST, calmInput, isFutures = false)
        val vommaHigh = GammaBlastEngine.computeDynamicRiskProfile(GammaBlastSetup.VOMMA_BLAST, highIvInput, isFutures = false)
        val gammaCalm = GammaBlastEngine.computeDynamicRiskProfile(GammaBlastSetup.GAMMA_BLAST, calmInput, isFutures = false)

        // Charm uses tighter stop and target than Gamma/Vomma
        assertTrue(charmCalm.initialSlPct > gammaCalm.initialSlPct) // e.g. -0.24 > -0.40
        assertTrue(charmCalm.targetT1Pct < vommaHigh.targetT1Pct)
        // High-IV Vomma widens target and trailing start
        assertTrue(vommaHigh.targetT1Pct > gammaCalm.targetT1Pct)
        assertTrue(vommaHigh.trailStartPct > charmCalm.trailStartPct)
    }

    @Test
    fun dynamicFuturesRiskScalesByAtrAndRegime() {
        val lowAtr = GammaBlastMarketInput(symbol = "BTCUSDT", spot = 90_000.0, atr5m = 200.0, assetClass = BlastAssetClass.CRYPTO)
        val highAtr = GammaBlastMarketInput(symbol = "BTCUSDT", spot = 90_000.0, atr5m = 900.0, assetClass = BlastAssetClass.CRYPTO)

        val charmLow = GammaBlastEngine.computeDynamicRiskProfile(GammaBlastSetup.CHARM_BLAST, lowAtr, isFutures = true)
        val gammaHigh = GammaBlastEngine.computeDynamicRiskProfile(GammaBlastSetup.GAMMA_BLAST, highAtr, isFutures = true)

        assertTrue(kotlin.math.abs(gammaHigh.initialSlPct) > kotlin.math.abs(charmLow.initialSlPct))
        assertTrue(gammaHigh.targetT1Pct > charmLow.targetT1Pct)
        assertTrue(gammaHigh.trailStartPct > gammaHigh.targetT1Pct)
    }

    @Test
    fun allEightBrokersHaveHttpsOneClickLoginUrls() {
        val brokers = listOf("angel", "kite", "upstox", "dhan", "shoonya", "breeze", "delta", "deribit")
        brokers.forEach { broker ->
            val url = com.example.ui.screens.settings.FeedSettingsViewModel.resolveBrokerOAuthUrl(
                broker = broker,
                apiKey = "test_key",
                deltaUseGlobal = false
            )
            assertTrue("Expected https URL for $broker, got $url", url.startsWith("https://"))
        }
        val deltaIndia = com.example.ui.screens.settings.FeedSettingsViewModel.resolveBrokerOAuthUrl("delta", "", deltaUseGlobal = false)
        val deltaGlobal = com.example.ui.screens.settings.FeedSettingsViewModel.resolveBrokerOAuthUrl("delta", "", deltaUseGlobal = true)
        assertTrue(deltaIndia.contains("india.delta.exchange"))
        assertTrue(deltaGlobal.contains("www.delta.exchange"))
    }

    @Test
    fun hybridIvSolverMatchesBlack76AcrossAtmWingsAndHighVolCrypto() {
        val r = 0.065
        val t = 7.0 / 252.0
        // ATM Black-76 round-trip
        val atmPx = com.example.domain.engine.OptionGreeksCalculator.priceWithCarry(24500.0, 24500.0, t, r, r, 0.18, true)
        val atmIv = com.example.domain.engine.OptionGreeksCalculator.solveImpliedVolatility(
            24500.0, 24500.0, t, r, atmPx, isCall = true, useBlack76 = true
        )
        assertNotNull(atmIv)
        assertEquals(0.18, atmIv!!, 1e-4)

        // Deep-OTM wing (forces bisection safety without overshoot)
        val wingPx = com.example.domain.engine.OptionGreeksCalculator.priceWithCarry(24500.0, 26000.0, t, r, r, 0.24, true)
        val wingIv = com.example.domain.engine.OptionGreeksCalculator.solveImpliedVolatility(
            24500.0, 26000.0, t, r, wingPx, isCall = true, useBlack76 = true
        )
        assertNotNull(wingIv)
        assertEquals(0.24, wingIv!!, 5e-4)

        // Extreme crypto tail (350% IV — previously clipped at 300%)
        val cryptoPx = com.example.domain.engine.OptionGreeksCalculator.priceWithCarry(90000.0, 120000.0, 2.0 / 365.0, 0.0, 0.0, 3.50, true)
        val cryptoIv = com.example.domain.engine.OptionGreeksCalculator.solveImpliedVolatility(
            90000.0, 120000.0, 2.0 / 365.0, 0.0, cryptoPx, isCall = true, useBlack76 = true
        )
        assertNotNull(cryptoIv)
        assertEquals(3.50, cryptoIv!!, 1e-3)

        // Below-intrinsic quote must return null so skew/butterfly stays uncorrupted
        val badIv = com.example.domain.engine.OptionGreeksCalculator.solveImpliedVolatility(
            24500.0, 24000.0, t, r, marketPrice = 100.0, isCall = true, useBlack76 = true
        )
        assertNull(badIv)
    }

    @Test
    fun dailyLimitsToggleControlsEnforcement() {
        val now = istAt(14, 15)
        val today = now.toLocalDate().toString()
        val closedLoss = GammaBlastTrade(
            tradeId = "t1",
            date = today,
            symbol = "NIFTY",
            setup = GammaBlastSetup.GAMMA_BLAST,
            direction = 1,
            status = GammaBlastTradeStatus.CLOSED,
            entryTime = now.minusMinutes(20).toString(),
            lastCheckTime = now.minusMinutes(5).toString(),
            entrySpot = 24500.0,
            strike = 24500,
            optType = "CE",
            lotSize = 65,
            lots = 1,
            qty = 65,
            priceSource = "TEST",
            entryOptPx = 40.0,
            netR = -1.0,
            exitReason = "SL"
        )
        val secondTrade = closedLoss.copy(tradeId = "t2", netR = 1.5, exitReason = "T1")
        val input = GammaBlastMarketInput(
            symbol = "NIFTY",
            spot = 24520.0,
            tradingDaysToExpiry = 0,
            exposure = baseExposure(minutesRemaining = 75.0, tradingDaysToExpiry = 0)
        )

        val blockedWhenEnabled = GammaBlastEngine.sync(
            trades = listOf(closedLoss, secondTrade),
            input = input,
            now = now,
            enforceDailyLimits = true
        )
        assertTrue(blockedWhenEnabled.skippedReason?.contains("Max") == true)

        val bypassedWhenDisabled = GammaBlastEngine.sync(
            trades = listOf(closedLoss, secondTrade),
            input = input,
            now = now,
            enforceDailyLimits = false
        )
        assertTrue(bypassedWhenDisabled.skippedReason?.contains("Max") != true)
        assertTrue(bypassedWhenDisabled.skippedReason?.contains("Daily loss stop") != true)

        val lossBlockedWhenEnabled = GammaBlastEngine.sync(
            trades = listOf(closedLoss),
            input = input,
            now = now,
            enforceDailyLimits = true
        )
        assertTrue(lossBlockedWhenEnabled.skippedReason?.contains("Daily loss stop") == true)

        val customLimitsAllow = GammaBlastEngine.sync(
            trades = listOf(closedLoss, secondTrade),
            input = input,
            now = now,
            enforceDailyLimits = true,
            maxTradesPerSymDay = 4,
            maxLossesPerSymDay = 2
        )
        assertTrue(customLimitsAllow.skippedReason?.contains("Max") != true)
        assertTrue(customLimitsAllow.skippedReason?.contains("Daily loss stop") != true)
    }

    @Test
    fun riskBudgetToggleBypassesBudgetCheckAndUsesOneLot() {
        val now = istAt(14, 15)
        val input = GammaBlastMarketInput(
            symbol = "NIFTY",
            spot = 24560.0,
            morningHigh = 24530.0,
            morningLow = 24470.0,
            morningRangePct = 0.0025,
            move15m = 45.0,
            candleBodyRatio = 0.85,
            volumeRatio = 2.0,
            ivChange15mPct = 3.0,
            oiFlow = 0.45,
            lotSize = 65,
            tradingDaysToExpiry = 0,
            exposure = baseExposure(minutesRemaining = 75.0, tradingDaysToExpiry = 0)
        )
        val skipped = GammaBlastEngine.sync(
            trades = emptyList(),
            input = input,
            riskBudgetInr = 100.0, // Far below 1 lot cost
            now = now,
            enforceDailyLimits = false,
            enforceRiskBudget = true
        )
        assertTrue(
            "Expected budget skip when enforceRiskBudget=true, got: ${skipped.skippedReason}",
            skipped.skippedReason?.contains("SKIPPED_INSUFFICIENT_RISK_BUDGET") == true
        )

        val allowed = GammaBlastEngine.sync(
            trades = emptyList(),
            input = input,
            riskBudgetInr = 100.0,
            now = now,
            enforceDailyLimits = false,
            enforceRiskBudget = false
        )
        assertTrue(allowed.skippedReason?.contains("SKIPPED_INSUFFICIENT_RISK_BUDGET") != true)
        assertEquals(1, allowed.trades.size)
        assertEquals(1, allowed.trades.first().lots)
    }

    @Test
    fun mcxTimingsUseEveningSessionAndLateTrapGuard() {
        val goldInput = GammaBlastMarketInput(
            symbol = "GOLD",
            spot = 76000.0,
            morningRangePct = 0.0040,
            estimatedSpreadPct = 1.0,
            tradingDaysToExpiry = 0,
            assetClass = BlastAssetClass.MCX,
            exposure = null // Exercise fallback countdown to MCX 23:30 IST close
        )

        // At 18:00 IST, MCX is still open (09:00–23:30) and NOT in final 2h Charm window (21:30–23:20)
        val eveningReadiness = GammaBlastEngine.evaluateReadiness(
            input = goldInput,
            now = istAt(18, 0),
            allow1DteMode = false,
            bypassWindowForSim = false
        )
        val winGateEvening = eveningReadiness.hardGates.first { it.code == "WIN" }
        assertTrue(winGateEvening.passed)
        assertEquals("09:00–23:30 IST", winGateEvening.label)
        val charmAt18 = eveningReadiness.regimeSignals.first { it.setup == GammaBlastSetup.CHARM_BLAST }
        assertEquals(BlastRegimeStatus.OFF_WINDOW, charmAt18.status)

        // At 22:00 IST, MCX IS in the final 2h Charm window (21:30–23:20)
        val lateReadiness = GammaBlastEngine.evaluateReadiness(
            input = goldInput,
            now = istAt(22, 0),
            allow1DteMode = false,
            bypassWindowForSim = false
        )
        val charmAt22 = lateReadiness.regimeSignals.first { it.setup == GammaBlastSetup.CHARM_BLAST }
        assertNotEquals(BlastRegimeStatus.OFF_WINDOW, charmAt22.status)

        // At 23:20 IST (10m to 23:30 close), 0-DTE MCX triggers final-15m late-trap block
        val trapReadiness = GammaBlastEngine.evaluateReadiness(
            input = goldInput,
            now = istAt(23, 20),
            allow1DteMode = false,
            bypassWindowForSim = false
        )
        val winGateTrap = trapReadiness.hardGates.first { it.code == "WIN" }
        assertTrue(!winGateTrap.passed)
        val gammaTrap = trapReadiness.regimeSignals.first { it.setup == GammaBlastSetup.GAMMA_BLAST }
        assertEquals(BlastRegimeStatus.OFF_WINDOW, gammaTrap.status)

        // ChainGreeksEngine MCX tradingMinutesRemainingForSegment stays accurate at 18:00 IST (330m left)
        val minsLeft = com.example.domain.options.ChainGreeksEngine.tradingMinutesRemainingForSegment(
            now = istAt(18, 0),
            expiryDate = LocalDate.of(2026, 12, 29),
            segment = com.example.domain.model.MarketSegment.MCX
        )
        assertEquals(330.0, minsLeft, 0.5)
        assertEquals(870.0, com.example.domain.options.ChainGreeksEngine.sessionMinutesFor(com.example.domain.model.MarketSegment.MCX), 0.1)
    }
}
