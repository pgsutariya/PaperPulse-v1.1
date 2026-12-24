package com.example.domain.analysis

import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeks
import com.example.domain.engine.OptionLegQuote
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

class VwapProV2Test {

    private fun bar(idx: Int, o: Double, h: Double, l: Double, c: Double, v: Double = 1000.0): Candle =
        Candle(
            timestamp = Instant.ofEpochMilli(1_700_000_000_000L + idx * 300_000L),
            open = o,
            high = h,
            low = l,
            close = c,
            volume = v
        )

    private fun signal(idx: Int, kind: VwapSignalKind, price: Double, sl: Double, t1: Double, t2: Double): VwapSignalMarker =
        VwapSignalMarker(
            index = idx,
            timestampMillis = 1_700_000_000_000L + idx * 300_000L,
            kind = kind,
            price = price,
            stopLoss = sl,
            target1 = t1,
            target2 = t2,
            rrToT1 = 2.0,
            confidenceScore = 80,
            rvol = 1.8,
            regime = if (kind == VwapSignalKind.PULLBACK_BUY || kind == VwapSignalKind.PULLBACK_SELL) {
                VwapMarketRegime.TREND_UP
            } else {
                VwapMarketRegime.BALANCED_RANGE
            },
            reason = "test"
        )

    @Test
    fun backtestUsesConservativeSlFirstAndComputesBuckets() {
        val candles = listOf(
            bar(0, 100.0, 101.0, 99.0, 100.0),   // sig 1: Pullback Buy @100, SL 98, T1 104, T2 106
            bar(1, 100.0, 105.0, 97.5, 102.0),   // BOTH SL (98) and T1 (104) touched -> MUST be LOSS_SL
            bar(2, 102.0, 103.0, 101.0, 102.0),  // sig 2: Fade Short @102, SL 104, T1 98, T2 96
            bar(3, 101.5, 102.0, 95.5, 96.0),    // hits T2 (96) cleanly -> 50/50 blend (98 + 96)/2 = 97 -> +2.5R
            bar(4, 96.0, 97.0, 95.5, 96.5)
        )
        val signals = listOf(
            signal(0, VwapSignalKind.PULLBACK_BUY, price = 100.0, sl = 98.0, t1 = 104.0, t2 = 106.0),
            signal(2, VwapSignalKind.FADE_SHORT, price = 102.0, sl = 104.0, t1 = 98.0, t2 = 96.0)
        )

        val report = VwapBacktestEngine.evaluate(candles, signals)
        assertEquals(2, report.totalTrades)
        assertEquals(1, report.wins)
        assertEquals(1, report.losses)
        assertEquals(50.0, report.winRatePct, 0.01)
        assertEquals(1.5, report.netR, 0.01) // -1.0R + 2.5R
        assertEquals(2.5, report.profitFactor, 0.01)
        assertEquals(1.0, report.maxDrawdownR, 0.01)
        assertEquals(1, report.pullbackStats.totalTrades)
        assertEquals(-1.0, report.pullbackStats.netR, 0.01)
        assertEquals(1, report.rejectionStats.totalTrades)
        assertEquals(2.5, report.rejectionStats.netR, 0.01)
        assertEquals(VwapBacktestOutcome.LOSS_SL, report.trades[0].outcome)
        assertEquals(VwapBacktestOutcome.WIN_T2, report.trades[1].outcome)
    }

    @Test
    fun preferencesSerializeRoundTripAndClampMultipliers() {
        val json = Json { ignoreUnknownKeys = true }
        val custom = VwapBandsPreferences(
            showBand1 = true,
            showBand2 = true,
            showBand3 = false,
            showWeekly = true,
            priceSourceName = VwapPriceSource.HLC3.name,
            mult1 = 1.9,
            mult2 = 1.5, // invalid: smaller than mult1 -> clamped >= 2.2
            mult3 = 2.0, // invalid: smaller than mult2 -> clamped >= 2.5
            alertTouch2Sd = false,
            alertBreakout1Sd = true,
            alertRejection2Sd = true,
            pushAlertsEnabled = false,
            inAppBannerEnabled = true,
            soundAlertsEnabled = false
        ).withPresetSaved(VwapAssetGroup.MCX)

        val encoded = json.encodeToString(VwapBandsPreferences.serializer(), custom)
        val decoded = json.decodeFromString(VwapBandsPreferences.serializer(), encoded).sanitized()
        val cfg = decoded.toEngineConfig()

        assertTrue(cfg.mult1 < cfg.mult2 && cfg.mult2 < cfg.mult3)
        assertEquals(VwapPriceSource.HLC3, cfg.priceSource)
        assertFalse(decoded.isAlertEnabled(VwapAlertKind.TOUCH_UPPER_2SD))
        assertTrue(decoded.isAlertEnabled(VwapAlertKind.BREAKOUT_UPPER_1SD))
        assertTrue(decoded.isAlertEnabled(VwapAlertKind.REJECT_LOWER_2SD))
        assertEquals(cfg.mult1, decoded.assetPresets[VwapAssetGroup.MCX.key]?.mult1 ?: 0.0, 0.01)

        // Applying Crypto default preset changes source & multipliers
        val cryptoApplied = decoded.withPresetApplied(VwapAssetGroup.CRYPTO)
        assertEquals(2.2, cryptoApplied.mult2, 0.01)
    }

    @Test
    fun scannerClassifiesAllFiveMarketGroups() {
        assertEquals(VwapAssetGroup.INDIA, VwapAssetGroup.fromSegment(MarketSegment.NSE, "NIFTY"))
        assertEquals(VwapAssetGroup.INDIA, VwapAssetGroup.fromSegment(MarketSegment.BSE, "SENSEX"))
        assertEquals(VwapAssetGroup.MCX, VwapAssetGroup.fromSegment(MarketSegment.MCX, "CRUDEOIL"))
        assertEquals(VwapAssetGroup.CRYPTO, VwapAssetGroup.fromSegment(MarketSegment.CRYPTO, "BTCUSDT"))
        assertEquals(VwapAssetGroup.FOREX, VwapAssetGroup.fromSegment(MarketSegment.FOREX, "EURUSD"))
        assertEquals(VwapAssetGroup.US, VwapAssetGroup.fromSegment(MarketSegment.US_STOCK, "NVDA"))

        val candles = (0 until 40).map { i ->
            val base = 100.0 + i * 0.25
            bar(i, base, base + 0.5, base - 0.3, base + 0.2, v = 1200.0 + i * 20.0)
        }
        val inst = Instrument(
            symbol = "BTCUSDT",
            displayName = "Bitcoin",
            segment = MarketSegment.CRYPTO,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = BigDecimal("0.01"),
            ltp = BigDecimal("110.00"),
            previousClose = BigDecimal("100.00"),
            dayHigh = BigDecimal("112.00"),
            dayLow = BigDecimal("99.00"),
            volume = 500_000L
        )
        val row = VwapWatchlistScanner.scanInstrument(inst, candles, Timeframe.M5, VwapBandsConfig())
        assertNotNull(row)
        assertEquals(VwapAssetGroup.CRYPTO, row!!.assetGroup)
    }

    @Test
    fun optionChainMapperConvertsIvPercentToDecimalAndScoresWall() {
        fun leg(type: OptionType, strike: Double, oi: Long, oiChg: Long, gamma: Double, ivPct: Double) =
            OptionLegQuote(
                symbol = "NIFTY$strike$type",
                tradingSymbol = "NIFTY$strike$type",
                exchange = "NFO",
                symbolToken = "$strike$type",
                exchangeTypeCode = 2,
                segment = MarketSegment.NSE,
                lotSize = 75,
                tickSize = BigDecimal("0.05"),
                strikePrice = BigDecimal.valueOf(strike),
                optionType = type,
                expiryLabel = "25DEC",
                ltp = BigDecimal("120.00"),
                openInterest = oi,
                oiChange = oiChg,
                greeks = OptionGreeks(ivPercent = ivPct, delta = if (type == OptionType.CE) 0.45 else -0.45, gamma = gamma, thetaPerDay = -12.0, vega = 10.0)
            )

        val rows = listOf(
            OptionChainRow(BigDecimal("24000"), true, leg(OptionType.CE, 24000.0, 100_000, 10_000, 0.0005, 14.0), leg(OptionType.PE, 24000.0, 100_000, 5_000, 0.0005, 14.5)),
            OptionChainRow(BigDecimal("24100"), false, leg(OptionType.CE, 24100.0, 900_000, 150_000, 0.0008, 15.0), leg(OptionType.PE, 24100.0, 120_000, 2_000, 0.0003, 15.2))
        )
        val snap = OptionChainSnapshot(
            underlying = "NIFTY",
            exchange = "NFO",
            spotPrice = BigDecimal("24085.00"),
            spotChange = BigDecimal("85.00"),
            spotChangePercent = BigDecimal("0.35"),
            expiry = "25DEC",
            availableExpiries = listOf("25DEC"),
            rows = rows,
            atmStrike = BigDecimal("24000"),
            totalCallOi = 1_000_000,
            totalPutOi = 220_000,
            pcr = 0.22,
            maxPainStrike = BigDecimal("24000"),
            atmIvPercent = 14.25,
            greeksSourceLabel = "BSM",
            updatedAtMillis = 1_700_000_000_000L
        )
        val mapped = VwapOptionChainConfluenceMapper.toStrikeInputs(snap)
        assertEquals(0.15, mapped[1].callIvDecimal, 0.0001)
        assertEquals(0.152, mapped[1].putIvDecimal, 0.0001)
        assertTrue(mapped[1].netGex > 0.0)

        val vwapSnap = MultiAssetVwapSnapshot(
            sessionBands = listOf(VwapPoint(vwap = 24000.0, stdDev = 50.0)), // upper 2 SD = 24100
            tickSize = 0.05
        )
        val eval = VwapOptionChainConfluenceMapper.evaluateSnapshot(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            snapshot = snap,
            vwapSnapshot = vwapSnap,
            lastClose = 24090.0
        )
        assertNotNull(eval)
        assertEquals(VwapWallVerdict.REVERSAL_WALL, eval!!.verdict)
        assertEquals(24100.0, eval.nearestWallStrike ?: 0.0, 0.01)
        assertTrue(eval.score >= 60)
        assertEquals("1-ITM PE", eval.executionPlan?.vehicleLabel)
    }
}
