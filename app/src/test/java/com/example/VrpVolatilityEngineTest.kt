package com.example

import com.example.domain.analysis.BacktestExitReason
import com.example.domain.analysis.BacktestTrade
import com.example.domain.analysis.StrategyBacktesterEngine
import com.example.domain.analysis.VrpRegimeTag
import com.example.domain.analysis.VrpSignalFilterConfig
import com.example.domain.analysis.VrpVolatilityEngine
import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeks
import com.example.domain.engine.OptionLegQuote
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.math.abs

class VrpVolatilityEngineTest {

    private fun buildCandles(
        count: Int,
        startPrice: Double = 100.0,
        rangePct: Double = 0.012,
        gapPct: Double = 0.0,
        lateExpansionFactor: Double = 1.0
    ): List<Candle> {
        val list = ArrayList<Candle>(count)
        var close = startPrice
        val baseTime = Instant.parse("2026-01-01T04:00:00Z")
        for (i in 0 until count) {
            val scale = if (i >= count - 6) lateExpansionFactor else 1.0
            val signedGap = if (i % 2 == 0) gapPct * scale else -gapPct * scale
            val open = (close * (1.0 + signedGap)).coerceAtLeast(1.0)
            val bodyMove = if (i % 3 == 0) 0.004 * scale else -0.003 * scale
            val nextClose = (open * (1.0 + bodyMove)).coerceAtLeast(1.0)
            val high = maxOf(open, nextClose) * (1.0 + rangePct * scale)
            val low = minOf(open, nextClose) * (1.0 - rangePct * scale)
            list.add(
                Candle(
                    timestamp = baseTime.plusSeconds(i * 300L),
                    open = open,
                    high = high,
                    low = low.coerceAtLeast(0.5),
                    close = nextClose,
                    volume = 10_000.0 + i * 50.0
                )
            )
            close = nextClose
        }
        return list
    }

    private fun mockOptionChain(
        symbol: String,
        spot: Double,
        atmIvPercent: Double
    ): OptionChainSnapshot {
        val atm = BigDecimal.valueOf(spot.toInt().toLong())
        val rows = listOf(-2, -1, 0, 1, 2).map { step ->
            val strike = spot + step * 50.0
            val callDelta = (0.50 - step * 0.16).coerceIn(0.05, 0.95)
            val putDelta = callDelta - 1.0
            val callLtp = (100.0 - step * 35.0).coerceAtLeast(5.0)
            val putLtp = (100.0 + step * 35.0).coerceAtLeast(5.0)
            OptionChainRow(
                strikePrice = BigDecimal.valueOf(strike),
                isAtm = step == 0,
                call = OptionLegQuote(
                    symbol = "${symbol}_${strike.toInt()}CE",
                    tradingSymbol = "${symbol}${strike.toInt()}CE",
                    exchange = "NFO",
                    symbolToken = "10$step",
                    exchangeTypeCode = 2,
                    segment = MarketSegment.NSE,
                    lotSize = 50,
                    tickSize = BigDecimal("0.05"),
                    strikePrice = BigDecimal.valueOf(strike),
                    optionType = OptionType.CE,
                    expiryLabel = "29JAN2027",
                    ltp = BigDecimal.valueOf(callLtp),
                    greeks = OptionGreeks(atmIvPercent, callDelta, 0.002, -5.0, 12.0)
                ),
                put = OptionLegQuote(
                    symbol = "${symbol}_${strike.toInt()}PE",
                    tradingSymbol = "${symbol}${strike.toInt()}PE",
                    exchange = "NFO",
                    symbolToken = "20$step",
                    exchangeTypeCode = 2,
                    segment = MarketSegment.NSE,
                    lotSize = 50,
                    tickSize = BigDecimal("0.05"),
                    strikePrice = BigDecimal.valueOf(strike),
                    optionType = OptionType.PE,
                    expiryLabel = "29JAN2027",
                    ltp = BigDecimal.valueOf(putLtp),
                    greeks = OptionGreeks(atmIvPercent, putDelta, 0.002, -5.0, 12.0)
                )
            )
        }
        return OptionChainSnapshot(
            underlying = symbol,
            exchange = "NFO",
            spotPrice = BigDecimal.valueOf(spot),
            spotChange = BigDecimal.ZERO,
            spotChangePercent = BigDecimal.ZERO,
            expiry = "29JAN2027",
            availableExpiries = listOf("29JAN2027"),
            rows = rows,
            atmStrike = atm,
            totalCallOi = 100_000L,
            totalPutOi = 110_000L,
            pcr = 1.1,
            maxPainStrike = atm,
            atmIvPercent = atmIvPercent,
            greeksSourceLabel = "BSM Test",
            updatedAtMillis = System.currentTimeMillis()
        )
    }

    @Test
    fun gapHeavyBarsProduceHigherYangZhangThanGarmanKlass() {
        val gapBars = buildCandles(count = 40, startPrice = 500.0, rangePct = 0.004, gapPct = 0.025)
        val snap = VrpVolatilityEngine.computeMultiEstimator(
            symbol = "INFY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.D1,
            candles = gapBars,
            window = 20
        )
        assertTrue("YZ RV should exceed 0", snap.yzRv > 0.0)
        assertTrue("GK RV should exceed 0", snap.gkRv > 0.0)
        assertTrue("Parkinson RV should exceed 0", snap.parkinsonRv > 0.0)
        assertTrue("YZ (${snap.yzRv}) must exceed GK (${snap.gkRv}) on gap-heavy bars", snap.yzRv > snap.gkRv)
        assertTrue("Jump ratio should flag jump risk", snap.jumpRatio > 1.25)
        assertTrue("Gap share should dominate", snap.gapSharePct > 35.0)
    }

    @Test
    fun cryptoContinuousMarketNeutralizesOvernightGapPenalty() {
        val bars = buildCandles(count = 40, startPrice = 90000.0, rangePct = 0.006, gapPct = 0.02)
        val snap = VrpVolatilityEngine.computeMultiEstimator(
            symbol = "BTCUSDT",
            segment = MarketSegment.CRYPTO,
            timeframe = Timeframe.D1,
            candles = bars,
            window = 20
        )
        assertTrue(snap.isContinuousMarket)
        assertEquals(1.0, snap.jumpRatio, 1e-6)
        assertEquals(0.0, snap.gapSharePct, 1e-6)
        assertTrue("YZ should equal GK on continuous market", abs(snap.yzRv - snap.gkRv) < 1e-6)
    }

    @Test
    fun rvAccelerationDetectsLateVolatilityExpansion() {
        val bars = buildCandles(count = 45, startPrice = 1000.0, rangePct = 0.006, lateExpansionFactor = 2.6)
        val snap = VrpVolatilityEngine.computeMultiEstimator(
            symbol = "RELIANCE",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.D1,
            candles = bars,
            window = 20
        )
        assertTrue("5-bar YZ (${snap.yz5dRv}) should exceed 20-bar YZ (${snap.yzRv})", snap.rvAccelRatio > 1.15)
    }

    @Test
    fun scannerClassifiesBuyerBreakoutAndPositionalSellerWithStructures() {
        val calmBars = buildCandles(count = 45, startPrice = 24000.0, rangePct = 0.005, gapPct = 0.001)
        val calmVol = VrpVolatilityEngine.computeMultiEstimator("NIFTY", MarketSegment.NSE, Timeframe.D1, calmBars)

        // Rich IV -> Positional Seller with Iron Condor summary
        val richChain = mockOptionChain("NIFTY", 24000.0, atmIvPercent = calmVol.yzRv + 5.0)
        val sellerRow = VrpVolatilityEngine.evaluateSymbolForScanner(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.D1,
            candles = calmBars,
            optionChain = richChain
        )
        assertEquals(VrpRegimeTag.SELLER_POSITIONAL, sellerRow.regimeTag)
        assertNotNull("Expected Iron Condor summary for positional seller", sellerRow.condorSummary)
        assertTrue(sellerRow.vrpYz!! >= 4.0)

        // Cheap IV + expanding RV -> Buyer Breakout
        val expandingBars = buildCandles(count = 45, startPrice = 24000.0, rangePct = 0.005, gapPct = 0.001, lateExpansionFactor = 2.5)
        val expVol = VrpVolatilityEngine.computeMultiEstimator("NIFTY", MarketSegment.NSE, Timeframe.D1, expandingBars)
        val cheapChain = mockOptionChain("NIFTY", 24000.0, atmIvPercent = (expVol.yzRv - 4.0).coerceAtLeast(3.0))
        val buyerRow = VrpVolatilityEngine.evaluateSymbolForScanner(
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            timeframe = Timeframe.D1,
            candles = expandingBars,
            optionChain = cheapChain
        )
        assertEquals(VrpRegimeTag.BUYER_BREAKOUT, buyerRow.regimeTag)
        assertNotNull("Expected buyer trade summary", buyerRow.buyerTradeSummary)
    }

    @Test
    fun signalBadgeBlocksGapHeavyTradesOnlyWhenFilterEnabled() {
        val gapBars = buildCandles(count = 40, startPrice = 100.0, rangePct = 0.003, gapPct = 0.03)
        val offBadge = VrpVolatilityEngine.evaluateSignalBadge(
            directionIsLong = true,
            segment = MarketSegment.NSE,
            candles = gapBars,
            config = VrpSignalFilterConfig(enabled = false, blockHighGapOvernight = true)
        )
        assertTrue(offBadge.isGapWarning)
        assertTrue(offBadge.passesFilter)

        val onBadge = VrpVolatilityEngine.evaluateSignalBadge(
            directionIsLong = true,
            segment = MarketSegment.NSE,
            candles = gapBars,
            config = VrpSignalFilterConfig(enabled = true, blockHighGapOvernight = true)
        )
        assertTrue(onBadge.isGapWarning)
        assertFalse(onBadge.passesFilter)
        assertTrue(onBadge.confidenceDelta < 0)
    }

    @Test
    fun backtestVrpImpactComparesBeforeAndAfterCorrectly() {
        // First half calm, second half high-gap chop where losing trades occur
        val part1 = buildCandles(count = 30, startPrice = 100.0, rangePct = 0.008, gapPct = 0.001)
        val part2 = buildCandles(count = 30, startPrice = part1.last().close, rangePct = 0.003, gapPct = 0.03)
        val combined = part1 + part2.mapIndexed { idx, c ->
            c.copy(timestamp = part1.last().timestamp.plusSeconds((idx + 1) * 300L))
        }
        val trades = listOf(
            BacktestTrade("t1", SignalStrategy.AI_RENKO_SUPERTREND, SignalDirection.LONG, 18, 22, 1000L, 2000L, 100.0, 102.0, 2.0, 2.0, BacktestExitReason.TARGET_1, "HIGH"),
            BacktestTrade("t2", SignalStrategy.PULLBACK_SNIPER, SignalDirection.LONG, 24, 28, 3000L, 4000L, 101.0, 102.5, 1.5, 1.5, BacktestExitReason.TARGET_1, "HIGH"),
            BacktestTrade("t3", SignalStrategy.AI_RENKO_SUPERTREND, SignalDirection.LONG, 50, 54, 5000L, 6000L, 100.0, 97.5, -2.5, -1.0, BacktestExitReason.STOP_LOSS, "LOW"),
            BacktestTrade("t4", SignalStrategy.OTE_FIB_ENGULFING, SignalDirection.SHORT, 55, 58, 7000L, 8000L, 100.0, 98.0, -2.0, -1.0, BacktestExitReason.STOP_LOSS, "LOW")
        )

        val impact = StrategyBacktesterEngine.computeVrpBacktestImpact(
            candles = combined,
            segment = MarketSegment.NSE,
            timeframe = Timeframe.D1,
            allTrades = trades,
            config = VrpSignalFilterConfig(enabled = true, blockHighGapOvernight = true, maxJumpRatio = 1.25)
        )
        assertNotNull(impact)
        assertEquals(4, impact!!.baseline.trades)
        assertTrue("Filtered trades should block gap-regime losses", impact.filtered.trades < impact.baseline.trades)
        assertTrue("Should avoid at least 1 losing trade", impact.avoidedLosses >= 1)
        assertTrue("Profit factor should improve after filtering losses", impact.deltaProfitFactor >= 0.0)
        assertTrue(impact.verdictLabel.isNotBlank())
    }
}
