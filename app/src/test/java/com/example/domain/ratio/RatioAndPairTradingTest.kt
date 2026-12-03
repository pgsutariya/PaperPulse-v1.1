package com.example.domain.ratio

import com.example.domain.model.OrderSide
import com.example.domain.options.OptionLegInstrumentType
import com.example.domain.signal.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.math.sin

class RatioAndPairTradingTest {

    private fun buildCointegratedPair(n: Int = 80, finalSpike: Double = 0.0): Pair<List<Candle>, List<Candle>> {
        val baseTime = Instant.ofEpochSecond(1_700_000_000L)
        val a = ArrayList<Candle>(n)
        val b = ArrayList<Candle>(n)
        for (i in 0 until n) {
            val trend = 100.0 + i * 0.25
            val spreadNoise = sin(i * 0.6) * 0.6 + if (i == n - 1) finalSpike else 0.0
            val closeB = trend
            val closeA = trend * 2.0 + spreadNoise
            val ts = baseTime.plusSeconds(i * 300L)
            a += Candle(ts, closeA - 0.2, closeA + 0.4, closeA - 0.4, closeA, 10_000.0)
            b += Candle(ts, closeB - 0.1, closeB + 0.2, closeB - 0.2, closeB, 10_000.0)
        }
        return a to b
    }

    @Test
    fun `pair trading engine detects mean-reverting z-score extremity and dollar-neutral sizing`() {
        val (a, b) = buildCointegratedPair(n = 90, finalSpike = +18.0)
        val res = PairTradingEngine.analyzePair("RELIANCE", "NIFTY", a, b, lookback = 20)

        assertTrue("Expected positive Z-score on upward spike", res.currentZScore > 2.0)
        assertEquals(PairTradingSignal.SHORT_SPREAD, res.signal)
        assertTrue("Expected positive correlation", res.correlation > 0.7)

        val sizing = PairTradingEngine.computeDollarNeutralSizing(
            symbolA = "RELIANCE",
            symbolB = "NIFTY",
            priceA = BigDecimal("1000.00"),
            priceB = BigDecimal("500.00"),
            totalCapital = BigDecimal("100000.00"),
            signal = res.signal
        )
        assertEquals(OrderSide.SELL, sizing.sideA)
        assertEquals(OrderSide.BUY, sizing.sideB)
        assertEquals(50, sizing.qtyA)
        assertEquals(100, sizing.qtyB)
        assertEquals(0, sizing.legANotional.compareTo(sizing.legBNotional))

        val pnl = PairTradingEngine.computeCombinedPnl(
            entryA = BigDecimal("1000.00"),
            currentA = BigDecimal("980.00"), // short A gains 20 * 50 = +1000
            qtyA = sizing.qtyA,
            sideA = sizing.sideA,
            entryB = BigDecimal("500.00"),
            currentB = BigDecimal("505.00"), // long B gains 5 * 100 = +500
            qtyB = sizing.qtyB,
            sideB = sizing.sideB
        )
        assertEquals(0, BigDecimal("1500.00").compareTo(pnl.netPnl))
    }

    @Test
    fun `option ratio spread engine computes binomial greeks, AON validation, margin and EOD batch`() {
        val spot = BigDecimal("24500.00")
        val legs = OptionRatioSpreadEngine.buildRatioSpread(
            template = RatioSpreadTemplate.CALL_FRONT_RATIO_1X2,
            underlying = "NIFTY",
            expiry = "NEAR-WK",
            atmStrike = BigDecimal("24500.00"),
            strikeStep = BigDecimal("100"),
            lotSize = 75
        ) { type, strike ->
            OptionRatioSpreadEngine.priceBinomialOption(
                spot = spot.toDouble(),
                strike = strike.toDouble(),
                timeToExpiryYears = 10.0 / 365.0,
                ivDecimal = 0.15,
                isCall = type == OptionLegInstrumentType.CE
            ).theoreticalPrice
        }
        assertEquals(2, legs.size)
        assertEquals(OrderSide.BUY, legs[0].side)
        assertEquals(1, legs[0].lots)
        assertEquals(OrderSide.SELL, legs[1].side)
        assertEquals(2, legs[1].lots)

        val binom = OptionRatioSpreadEngine.priceBinomialOption(
            spot = 24500.0,
            strike = 24500.0,
            timeToExpiryYears = 10.0 / 365.0,
            ivDecimal = 0.15,
            isCall = true
        )
        assertTrue("ATM call price must be positive", binom.theoreticalPrice > BigDecimal.ZERO)
        assertTrue("ATM call delta near 0.5", binom.delta in 0.40..0.65)
        assertTrue("Gamma positive", binom.gamma > 0.0)

        val parent = OptionRatioSpreadEngine.aggregateParentGreeks(
            legs = legs,
            spotPrice = spot,
            timeToExpiryYears = 10.0 / 365.0,
            ivDecimal = 0.15,
            useBinomialModel = true
        )
        assertTrue("Parent Greeks computed", parent.netDelta.isFinite())

        val aonOk = OptionRatioSpreadEngine.validateMultiLegAon(
            legs = legs,
            userNetLimitPrice = BigDecimal("-500.00"),
            assetRule = AssetClassMarginRule.OPTION_FRONT_RATIO,
            availableBuyingPower = BigDecimal("1000000.00")
        )
        assertTrue(aonOk.isAllOrNoneFilled)

        val aonLowBp = OptionRatioSpreadEngine.validateMultiLegAon(
            legs = legs,
            userNetLimitPrice = BigDecimal("-500.00"),
            assetRule = AssetClassMarginRule.OPTION_FRONT_RATIO,
            availableBuyingPower = BigDecimal("100.00")
        )
        assertFalse(aonLowBp.isAllOrNoneFilled)

        val marginBreach = OptionRatioSpreadEngine.evaluateMarginByAssetClass(
            assetRule = AssetClassMarginRule.OPTION_FRONT_RATIO,
            legs = legs,
            accountEquity = BigDecimal("10000.00"),
            existingUsedMargin = BigDecimal.ZERO
        )
        assertTrue("Severe under-capitalized ratio spread triggers margin call", marginBreach.isMarginCallWarning)
        assertTrue("Severe under-capitalized ratio spread triggers auto-liquidation", marginBreach.isAutoLiquidationBreach)

        val eod = OptionRatioSpreadEngine.simulateEodBatch(
            sessionLabel = "Expiry EOD",
            startingEquity = BigDecimal("1000000.00"),
            legs = legs,
            settlementSpot = BigDecimal("24800.00"),
            cryptoForexNotional = BigDecimal("100000.00")
        )
        assertTrue("Funding/swap fee should be computed", eod.cryptoForexFundingSwapFee > BigDecimal.ZERO)
        assertTrue("Assignment events populated", eod.assignmentEvents.isNotEmpty())
    }
}
