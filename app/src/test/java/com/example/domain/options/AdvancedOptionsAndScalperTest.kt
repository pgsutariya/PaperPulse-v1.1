package com.example.domain.options

import com.example.domain.model.OrderSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/**
 * Pure-JVM unit tests for Advanced Options Analytics (IV Skew, Probability Cone, Multistrike OI),
 * Basket Orders margin/cashflow calculator, and Scalper Pro risk guardrails.
 */
class AdvancedOptionsAndScalperTest {

    @Test
    fun `analyzeSnapshot produces sorted IV skew, monotonic probability cone, and multistrike OI`() {
        val snapshot = SeededOptionChainGenerator.generateChain(
            underlying = "NIFTY",
            requestedExpiry = null,
            strikeCount = 32
        )

        val analytics = AdvancedOptionsAnalyticsEngine.analyzeSnapshot(snapshot)

        assertEquals("NIFTY", analytics.underlying)
        assertTrue(analytics.ivSkewCurve.size in 10..15)
        assertTrue(analytics.ivSkewCurve.zipWithNext().all { (a, b) -> a.strikePrice < b.strikePrice })
        assertTrue(analytics.ivSkewCurve.any { it.ceIvPercent != null && it.peIvPercent != null })

        // Probability cone must expand monotonically from Now (day 0) to expiry
        val cone = analytics.probabilityCone
        assertEquals(7, cone.size)
        assertEquals(BigDecimal("0.00"), cone.first().expectedMove1Sigma)
        assertTrue(cone.zipWithNext().all { (a, b) -> b.expectedMove1Sigma >= a.expectedMove1Sigma })
        assertTrue(cone.last().twoSigmaUpper > cone.last().oneSigmaUpper)
        assertTrue(cone.last().twoSigmaLower < cone.last().oneSigmaLower)

        // Multistrike OI identifies resistance (max Call OI) and support (max Put OI)
        assertNotNull(analytics.maxCallOiStrike)
        assertNotNull(analytics.maxPutOiStrike)
        assertTrue(analytics.multistrikeOi.isNotEmpty())
    }

    @Test
    fun `basket margin summary computes net credit and hedge benefit for credit spread`() {
        val shortPut = BasketOrderLeg(
            id = "leg1",
            underlying = "NIFTY",
            tradingSymbol = "NIFTY 24300 PE",
            side = OrderSide.SELL,
            instrumentType = OptionLegInstrumentType.PE,
            strikePrice = BigDecimal("24300"),
            expiry = "WEEKLY",
            lots = 1,
            lotSize = 50,
            limitPrice = BigDecimal("140.00")
        )
        val longPutHedge = BasketOrderLeg(
            id = "leg2",
            underlying = "NIFTY",
            tradingSymbol = "NIFTY 24100 PE",
            side = OrderSide.BUY,
            instrumentType = OptionLegInstrumentType.PE,
            strikePrice = BigDecimal("24100"),
            expiry = "WEEKLY",
            lots = 1,
            lotSize = 50,
            limitPrice = BigDecimal("60.00")
        )

        val unhedged = BasketAndScalperCalculator.summarizeBasket(listOf(shortPut))
        val hedged = BasketAndScalperCalculator.summarizeBasket(listOf(shortPut, longPutHedge))

        assertEquals(2, hedged.legCount)
        assertEquals(BigDecimal("3000.00"), hedged.totalBuyValue)
        assertEquals(BigDecimal("7000.00"), hedged.totalSellValue)
        assertEquals(BigDecimal("4000.00"), hedged.netPremiumFlow)
        assertTrue(hedged.hedgeBenefitInr > BigDecimal.ZERO)
        assertTrue(hedged.estimatedMarginRequired < unhedged.estimatedMarginRequired)
    }

    @Test
    fun `scalper pro risk evaluator flags risk limit breaches and computes SL and target`() {
        val guardrails = ScalperRiskGuardrails(
            maxRiskPerTradeInr = BigDecimal("1000.00"),
            stopLossPoints = BigDecimal("15.00"),
            targetPoints = BigDecimal("30.00"),
            lots = 2,
            lotSize = 50
        )

        val eval = BasketAndScalperCalculator.evaluateScalperTrade(
            entryPrice = BigDecimal("120.00"),
            side = OrderSide.BUY,
            guardrails = guardrails
        )

        assertEquals(100, eval.quantity)
        assertEquals(BigDecimal("105.00"), eval.stopLossPrice)
        assertEquals(BigDecimal("150.00"), eval.targetPrice)
        assertEquals(BigDecimal("1500.00"), eval.maxLossInr)
        assertEquals(BigDecimal("3000.00"), eval.maxRewardInr)
        assertEquals(2.0, eval.riskRewardRatio, 0.01)
        assertTrue(eval.exceedsRiskLimit)
        assertEquals(1, eval.suggestedMaxLots)

        val safeEval = BasketAndScalperCalculator.evaluateScalperTrade(
            entryPrice = BigDecimal("120.00"),
            side = OrderSide.SELL,
            guardrails = guardrails.copy(lots = 1)
        )
        assertFalse(safeEval.exceedsRiskLimit)
        assertEquals(BigDecimal("135.00"), safeEval.stopLossPrice)
        assertEquals(BigDecimal("90.00"), safeEval.targetPrice)
    }
}
