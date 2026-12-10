package com.example.domain.strategy

import com.example.domain.signal.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

class TrailingAtrCalculatorTest {

    @Test
    fun `computeWilderAtr returns positive smoothed ATR over candles`() {
        val candles = (0 until 30).map { i ->
            val base = 1000.0 + i * 2.0
            Candle(
                timestamp = Instant.ofEpochMilli(1_700_000_000_000L + i * 300_000L),
                open = base,
                high = base + 12.0,
                low = base - 8.0,
                close = base + 3.0,
                volume = 10_000.0
            )
        }
        val atr = TrailingAtrCalculator.computeWilderAtr(candles, period = 14)
        assertTrue("Expected Wilder ATR near 20, got $atr", atr in 18.0..22.0)
    }

    @Test
    fun `long position calculates optimal ATR trailing step distances and locks breakeven in profit`() {
        val plan = TrailingAtrCalculator.calculate(
            TrailingAtrCalculator.Input(
                symbol = "RELIANCE",
                isLong = true,
                entryPrice = BigDecimal("1300.00"),
                currentLtp = BigDecimal("1320.00"), // +20 pts (> 1.0 * ATR of 10)
                quantity = 50,
                atr = BigDecimal("10.00"),
                tickSize = BigDecimal("0.05"),
                slAtrMultiplier = 1.5,
                tslStepAtrMultiplier = 0.50,
                targetAtrMultiplier = 2.5,
                trailingTargetStepAtrMultiplier = 0.75,
                activationProfitAtr = 1.0,
                autoAdaptVolatility = false
            )
        )

        // Optimal step distances: 0.50 * 10 = 5.00 for TSL, 0.75 * 10 = 7.50 for Target
        assertEquals(BigDecimal("5.00"), plan.optimalTslStepDistance)
        assertEquals(BigDecimal("7.50"), plan.optimalTargetStepDistance)

        // Initial SL = 1300 - 15 = 1285; Dynamic SL ratchets to max(1320 - 15 = 1305, BE 1300.05) = 1305
        assertEquals(BigDecimal("1285.00"), plan.initialStopLoss)
        assertEquals(BigDecimal("1305.00"), plan.dynamicTrailingStopLoss)
        assertTrue(plan.isBreakevenLocked)
        assertTrue(plan.lockedPnlAtStop > BigDecimal.ZERO)

        // Step ladder ratchets strictly upward for LONG
        assertEquals(4, plan.stepLadder.size)
        for (i in 1 until plan.stepLadder.size) {
            assertTrue(plan.stepLadder[i].triggerPrice > plan.stepLadder[i - 1].triggerPrice)
            assertTrue(plan.stepLadder[i].newStopLoss >= plan.stepLadder[i - 1].newStopLoss)
            assertTrue(plan.stepLadder[i].newTrailingTarget >= plan.stepLadder[i - 1].newTrailingTarget)
        }
    }

    @Test
    fun `short position calculates downward trailing SL and locks breakeven on drop`() {
        val plan = TrailingAtrCalculator.calculate(
            TrailingAtrCalculator.Input(
                symbol = "TCS",
                isLong = false,
                entryPrice = BigDecimal("4100.00"),
                currentLtp = BigDecimal("4060.00"), // +40 pts profit (> 1.0 * ATR of 20)
                quantity = 10,
                atr = BigDecimal("20.00"),
                tickSize = BigDecimal("0.05"),
                slAtrMultiplier = 1.5,
                tslStepAtrMultiplier = 0.50,
                targetAtrMultiplier = 2.5,
                trailingTargetStepAtrMultiplier = 0.75,
                activationProfitAtr = 1.0,
                autoAdaptVolatility = false
            )
        )

        assertEquals(BigDecimal("4130.00"), plan.initialStopLoss)
        // 4060 + 30 = 4090 (below entry 4100 -> breakeven locked)
        assertEquals(BigDecimal("4090.00"), plan.dynamicTrailingStopLoss)
        assertTrue(plan.isBreakevenLocked)
        assertTrue(plan.optimalTargetPrice < plan.currentLtp)
        assertTrue(plan.lockedPnlAtStop > BigDecimal.ZERO)

        // Step ladder ratchets strictly downward for SHORT
        for (i in 1 until plan.stepLadder.size) {
            assertTrue(plan.stepLadder[i].triggerPrice < plan.stepLadder[i - 1].triggerPrice)
            assertTrue(plan.stepLadder[i].newStopLoss <= plan.stepLadder[i - 1].newStopLoss)
        }
    }

    @Test
    fun `volatility regime auto-adaptation widens steps in high volatility and never loosens tighter SL`() {
        val highVolPlan = TrailingAtrCalculator.calculate(
            TrailingAtrCalculator.Input(
                symbol = "SOLUSDT",
                isLong = true,
                entryPrice = BigDecimal("200.00"),
                currentLtp = BigDecimal("202.00"),
                quantity = 10,
                atr = BigDecimal("6.00"), // 2.97% of LTP -> HIGH vol regime (1.25x scale)
                tickSize = BigDecimal("0.01"),
                currentStopLoss = BigDecimal("198.50"), // tighter than 202 - 6*1.5*1.25 = 190.75
                slAtrMultiplier = 1.5,
                tslStepAtrMultiplier = 0.50,
                autoAdaptVolatility = true
            )
        )

        assertEquals(TrailingAtrCalculator.VolatilityRegime.HIGH, highVolPlan.regime)
        assertEquals(1.25, highVolPlan.regimeScaleApplied, 0.001)
        // 6.00 * 0.50 * 1.25 = 3.75
        assertEquals(BigDecimal("3.75"), highVolPlan.optimalTslStepDistance)
        // Respects tighter existing SL (198.50) rather than loosening it
        assertEquals(BigDecimal("198.50"), highVolPlan.dynamicTrailingStopLoss)
        assertFalse(highVolPlan.isBreakevenLocked)
    }
}
