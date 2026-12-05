package com.example.domain.strategy

import com.example.domain.model.OrderSide
import com.example.domain.model.RiskInputMode
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

class GrowthvistaAndThreeContinuationTest {

    @Test
    fun `three continuation detector catches bearish 2-green-3-red with exact 50pct SL and 1-2 RR`() {
        val base = Instant.ofEpochSecond(1_700_000_000L)
        val candles = mutableListOf<Candle>()
        // Strong downtrend prelude so ADX / trend filter passes
        var px = 200.0
        for (i in 0 until 25) {
            val open = px
            val close = px - 2.2
            candles += Candle(base.plusSeconds(i * 300L), open, open + 0.5, close - 0.5, close, 50_000.0)
            px = close
        }
        // 2 green pullback candles
        candles += Candle(base.plusSeconds(25 * 300L), px, px + 2.5, px - 0.2, px + 2.0, 45_000.0)
        px += 2.0
        candles += Candle(base.plusSeconds(26 * 300L), px, px + 2.5, px - 0.2, px + 2.0, 45_000.0)
        px += 2.0
        // 3 consecutive strong red continuation candles spanning High = 152.0 down to Low = 140.0
        candles += Candle(base.plusSeconds(27 * 300L), 151.5, 152.0, 147.5, 148.0, 80_000.0)
        candles += Candle(base.plusSeconds(28 * 300L), 148.0, 148.2, 143.8, 144.0, 90_000.0)
        candles += Candle(base.plusSeconds(29 * 300L), 144.0, 144.2, 140.0, 140.5, 95_000.0)

        val setup = ThreeContinuationDetector.detect("RELIANCE", Timeframe.M5, candles)
        assertNotNull("Expected bearish 3-continuation setup", setup)
        setup!!
        assertEquals(OrderSide.SELL, setup.side)
        // Manual §3.3: market entry at the exact close of the 3rd continuation candle.
        assertEquals(0, BigDecimal("140.50").compareTo(setup.entryPrice))
        // 50% midpoint of the formation: (open of Candle 1 151.50 + close of Candle 3 140.50) / 2.
        assertEquals(0, BigDecimal("146.00").compareTo(setup.stopLossPrice))
        // Risk = 5.50 -> fixed 1:2 Target = 140.50 - 11.00 = 129.50
        assertEquals(0, BigDecimal("129.50").compareTo(setup.targetPrice))
        assertEquals(2.0, setup.riskRewardRatio, 1e-6)
    }

    @Test
    fun `three continuation detector ignores flat sideways choppy market`() {
        val base = Instant.ofEpochSecond(1_700_000_000L)
        val flat = (0 until 35).map { i ->
            val o = if (i % 2 == 0) 100.0 else 100.1
            val c = if (i % 2 == 0) 100.1 else 100.0
            Candle(base.plusSeconds(i * 300L), o, 100.2, 99.9, c, 10_000.0)
        }
        assertNull(ThreeContinuationDetector.detect("CHOP", Timeframe.M15, flat))
    }

    @Test
    fun `growthvista engine evaluates bullish trend and advances 50pct partial plus cost trail lifecycle`() {
        val base = Instant.ofEpochSecond(1_700_000_000L)
        val candles = (0 until 60).map { i ->
            val o = 100.0 + i * 1.1
            val c = o + 0.9
            val vol = if (i == 59) 250_000.0 else 100_000.0
            Candle(base.plusSeconds(i * 300L), o, c + 0.3, o - 0.3, c, vol)
        }
        val sig = GrowthvistaStrategyEngine.evaluate("NIFTY", GrowthvistaSegment.INDEX_FUTURES, candles, spotPcr = 1.15)
        assertNotNull(sig)
        sig!!
        assertEquals(OrderSide.BUY, sig.side)
        assertTrue("Expected high checklist conviction", sig.checklistScore >= 4)
        assertTrue("Expected Target 1 > Entry > SL", sig.target1 > sig.entryPrice && sig.entryPrice > sig.stopLoss)
        assertTrue("Expected Target 2 > Target 1", sig.target2 > sig.target1)

        // Lifecycle test: PENDING -> ACTIVE_FULL -> ACTIVE_HALF_COST_TRAIL (at T1) -> CLOSED_COST (retrace to entry)
        val active = GrowthvistaStrategyEngine.advanceTradeLifecycle(
            currentState = GrowthvistaLifecycleState.PENDING,
            side = OrderSide.BUY,
            entryPrice = BigDecimal("100.00"),
            initialStopLoss = BigDecimal("96.00"),
            target1 = BigDecimal("105.40"),
            target2 = BigDecimal("107.40"),
            currentPrice = BigDecimal("100.50")
        )
        assertEquals(GrowthvistaLifecycleState.ACTIVE_FULL, active.state)

        val partial = GrowthvistaStrategyEngine.advanceTradeLifecycle(
            currentState = active.state,
            side = OrderSide.BUY,
            entryPrice = BigDecimal("100.00"),
            initialStopLoss = BigDecimal("96.00"),
            target1 = BigDecimal("105.40"),
            target2 = BigDecimal("107.40"),
            currentPrice = BigDecimal("105.50")
        )
        assertEquals(GrowthvistaLifecycleState.ACTIVE_HALF_COST_TRAIL, partial.state)
        assertEquals(0, BigDecimal("100.00").compareTo(partial.activeStopLoss))
        assertEquals(0.5, partial.remainingQtyFraction, 1e-6)

        val costExit = GrowthvistaStrategyEngine.advanceTradeLifecycle(
            currentState = partial.state,
            side = OrderSide.BUY,
            entryPrice = BigDecimal("100.00"),
            initialStopLoss = BigDecimal("96.00"),
            target1 = BigDecimal("105.40"),
            target2 = BigDecimal("107.40"),
            currentPrice = BigDecimal("99.90")
        )
        assertEquals(GrowthvistaLifecycleState.CLOSED_COST, costExit.state)
        assertEquals(0.0, costExit.remainingQtyFraction, 1e-6)
    }

    @Test
    fun `order ticket risk evaluator warns when RR below 1_5 and computes equity risk percent`() {
        val poorRr = OrderTicketRiskEvaluator.evaluate(
            side = OrderSide.BUY,
            entryPrice = BigDecimal("1000.00"),
            quantity = BigDecimal("100"),
            slEnabled = true,
            slMode = RiskInputMode.PRICE,
            slValue = BigDecimal("980.00"),      // Risk = 20 * 100 = 2000 (0.2% of 1M)
            targetEnabled = true,
            targetMode = RiskInputMode.PRICE,
            targetValue = BigDecimal("1020.00"), // Reward = 20 -> R:R = 1:1.0 (< 1:1.5!)
            accountEquity = BigDecimal("1000000.00")
        )
        assertTrue(poorRr.isBelowMinimumRr)
        assertNotNull(poorRr.warningMessage)
        assertEquals(1.0, poorRr.plannedRiskReward!!, 1e-4)
        assertEquals(0.20, poorRr.positionRiskPercent!!, 1e-4)

        val goodRr = OrderTicketRiskEvaluator.evaluate(
            side = OrderSide.BUY,
            entryPrice = BigDecimal("1000.00"),
            quantity = BigDecimal("100"),
            slEnabled = true,
            slMode = RiskInputMode.PERCENT,
            slValue = BigDecimal("1.0"),
            targetEnabled = true,
            targetMode = RiskInputMode.PERCENT,
            targetValue = BigDecimal("2.5"),
            accountEquity = BigDecimal("1000000.00")
        )
        assertFalse(goodRr.isBelowMinimumRr)
        assertEquals(2.5, goodRr.plannedRiskReward!!, 1e-4)
    }
}
