package com.example.domain.strategy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class TrailingAtrTargetStepsTest {

    @Test
    fun `long ATR_STEP expands targets monotonically with pullback lock and R multiple`() {
        val plan = TrailingAtrCalculator.calculate(
            TrailingAtrCalculator.Input(
                symbol = "NIFTY",
                isLong = true,
                entryPrice = BigDecimal("24000.00"),
                currentLtp = BigDecimal("24060.00"), // +60 pts (>= 1.0*ATR=40, < 2.5*ATR=100)
                quantity = 65,
                atr = BigDecimal("40.00"),
                tickSize = BigDecimal("0.05"),
                slAtrMultiplier = 1.5,              // risk = 60
                tslStepAtrMultiplier = 0.50,        // tsl step = 20
                targetAtrMultiplier = 2.5,          // base tgt dist = 100 -> 24100
                trailingTargetStepAtrMultiplier = 0.75, // tgt step = 30
                activationProfitAtr = 1.0,
                autoAdaptVolatility = false,
                ladderSteps = 4,
                autoTargetStepsEnabled = true,
                targetStepMode = TrailingAtrCalculator.TrailingTargetStepMode.ATR_STEP
            )
        )

        assertEquals(4, plan.stepLadder.size)
        assertEquals(1, plan.activeTargetStepNumber)
        assertEquals(TrailingAtrCalculator.TrailingStepStatus.ACTIVE, plan.stepLadder[0].stepStatus)
        assertEquals(TrailingAtrCalculator.TrailingStepStatus.UPCOMING, plan.stepLadder[1].stepStatus)
        assertEquals(BigDecimal("24070.00"), plan.targetPullbackExitTrigger)
        assertNotNull(plan.recommendedTargetStep)
        assertEquals(1, plan.recommendedTargetStep?.stepNumber)

        for (i in 1 until plan.stepLadder.size) {
            val prev = plan.stepLadder[i - 1]
            val curr = plan.stepLadder[i]
            assertTrue("Target must expand upward", curr.newTrailingTarget > prev.newTrailingTarget)
            assertEquals(BigDecimal("30.00"), curr.newTrailingTarget.subtract(prev.newTrailingTarget))
            assertTrue("Pullback trigger must trail below step target", curr.targetPullbackTrigger < curr.newTrailingTarget)
            assertTrue("Target PnL must increase", curr.projectedTargetPnl > prev.projectedTargetPnl)
            assertTrue("R multiple must increase", curr.rewardMultipleR > prev.rewardMultipleR)
        }
    }

    @Test
    fun `short ATR_STEP expands targets downward and places pullback trigger above target`() {
        val plan = TrailingAtrCalculator.calculate(
            TrailingAtrCalculator.Input(
                symbol = "TCS",
                isLong = false,
                entryPrice = BigDecimal("4100.00"),
                currentLtp = BigDecimal("4070.00"), // +30 pts (> 1.0*ATR=20, < 2.5*ATR=50)
                quantity = 10,
                atr = BigDecimal("20.00"),
                tickSize = BigDecimal("0.05"),
                slAtrMultiplier = 1.5,              // slDist = 30
                tslStepAtrMultiplier = 0.50,        // tsl step = 10
                targetAtrMultiplier = 2.5,          // base tgt dist = 50 -> 4050
                trailingTargetStepAtrMultiplier = 0.75, // tgt step = 15
                activationProfitAtr = 1.0,
                autoAdaptVolatility = false,
                ladderSteps = 6,
                autoTargetStepsEnabled = true,
                targetStepMode = TrailingAtrCalculator.TrailingTargetStepMode.ATR_STEP
            )
        )

        assertEquals(6, plan.stepLadder.size)
        assertEquals(1, plan.activeTargetStepNumber)
        assertEquals(BigDecimal("4065.00"), plan.targetPullbackExitTrigger)

        for (i in 1 until plan.stepLadder.size) {
            val prev = plan.stepLadder[i - 1]
            val curr = plan.stepLadder[i]
            assertTrue("Short target must expand downward", curr.newTrailingTarget < prev.newTrailingTarget)
            assertEquals(BigDecimal("15.00"), prev.newTrailingTarget.subtract(curr.newTrailingTarget))
            assertTrue("Short pullback lock must sit above step target", curr.targetPullbackTrigger > curr.newTrailingTarget)
            assertTrue("Short target PnL must be positive and increasing", curr.projectedTargetPnl > prev.projectedTargetPnl)
        }
    }

    @Test
    fun `R_MULTIPLE mode spaces consecutive target steps by 0_5R`() {
        val plan = TrailingAtrCalculator.calculate(
            TrailingAtrCalculator.Input(
                symbol = "RELIANCE",
                isLong = true,
                entryPrice = BigDecimal("1000.00"),
                currentLtp = BigDecimal("1005.00"),
                quantity = 20,
                atr = BigDecimal("10.00"),
                tickSize = BigDecimal("0.05"),
                slAtrMultiplier = 2.0,              // riskUnit = 20.00 -> 0.5R = 10.00
                targetAtrMultiplier = 3.0,          // base tgt = 1030.00 (1.5R)
                trailingTargetStepAtrMultiplier = 0.4, // ATR step would be 4.00, different from 0.5R=10.00
                autoAdaptVolatility = false,
                ladderSteps = 4,
                autoTargetStepsEnabled = true,
                targetStepMode = TrailingAtrCalculator.TrailingTargetStepMode.R_MULTIPLE
            )
        )

        assertEquals(BigDecimal("1030.00"), plan.stepLadder[0].newTrailingTarget)
        assertEquals(BigDecimal("1040.00"), plan.stepLadder[1].newTrailingTarget)
        assertEquals(BigDecimal("1050.00"), plan.stepLadder[2].newTrailingTarget)
        assertEquals(BigDecimal("1060.00"), plan.stepLadder[3].newTrailingTarget)
        assertEquals(0.5, plan.stepLadder[1].rewardMultipleR - plan.stepLadder[0].rewardMultipleR, 0.001)
        assertEquals(0.5, plan.stepLadder[2].rewardMultipleR - plan.stepLadder[1].rewardMultipleR, 0.001)
    }

    @Test
    fun `step statuses transition from UPCOMING to LOCKED and ACTIVE as LTP advances`() {
        fun calcAt(ltp: String, enabled: Boolean = true) = TrailingAtrCalculator.calculate(
            TrailingAtrCalculator.Input(
                symbol = "INFY",
                isLong = true,
                entryPrice = BigDecimal("1500.00"),
                currentLtp = BigDecimal(ltp),
                quantity = 10,
                atr = BigDecimal("10.00"),
                tickSize = BigDecimal("0.05"),
                slAtrMultiplier = 1.5,
                tslStepAtrMultiplier = 0.50,
                targetAtrMultiplier = 2.0,              // base target dist = 20 -> 1520
                trailingTargetStepAtrMultiplier = 1.0,  // step = 10
                activationProfitAtr = 1.0,              // activation = 10 -> 1510
                autoAdaptVolatility = false,
                ladderSteps = 4,
                autoTargetStepsEnabled = enabled
            )
        )

        val beforeTrigger = calcAt("1505.00")
        assertEquals(0, beforeTrigger.activeTargetStepNumber)
        assertTrue(beforeTrigger.stepLadder.all { it.stepStatus == TrailingAtrCalculator.TrailingStepStatus.UPCOMING })
        assertNotNull(beforeTrigger.nextTargetStepTrigger)

        val midProfit = calcAt("1542.00") // move = 42 -> cleared = (42 - 20)/10 = 2 steps
        assertEquals(TrailingAtrCalculator.TrailingStepStatus.LOCKED, midProfit.stepLadder[0].stepStatus)
        assertEquals(TrailingAtrCalculator.TrailingStepStatus.LOCKED, midProfit.stepLadder[1].stepStatus)
        assertEquals(TrailingAtrCalculator.TrailingStepStatus.ACTIVE, midProfit.stepLadder[2].stepStatus)
        assertEquals(TrailingAtrCalculator.TrailingStepStatus.UPCOMING, midProfit.stepLadder[3].stepStatus)
        assertEquals(3, midProfit.activeTargetStepNumber)

        val allCleared = calcAt("1570.00") // move = 70 -> cleared = 5 >= 4
        assertTrue(allCleared.stepLadder.all { it.stepStatus == TrailingAtrCalculator.TrailingStepStatus.LOCKED })
        assertEquals(4, allCleared.activeTargetStepNumber)
        assertNull(allCleared.nextTargetStepTrigger)

        val disabled = calcAt("1542.00", enabled = false)
        assertEquals(0, disabled.activeTargetStepNumber)
        assertNull(disabled.nextTargetStepTrigger)
        assertTrue(disabled.stepLadder.all { it.stepStatus == TrailingAtrCalculator.TrailingStepStatus.UPCOMING })
    }

    @Test
    fun `custom step distance overrides replace ATR step distances and flag plan`() {
        val plan = TrailingAtrCalculator.calculate(
            TrailingAtrCalculator.Input(
                symbol = "NIFTY",
                isLong = true,
                entryPrice = BigDecimal("24000.00"),
                currentLtp = BigDecimal("24020.00"),
                quantity = 65,
                atr = BigDecimal("40.00"),
                tickSize = BigDecimal("0.05"),
                tslStepAtrMultiplier = 0.50,             // ATR would be 20.00
                trailingTargetStepAtrMultiplier = 0.75,  // ATR would be 30.00
                autoAdaptVolatility = false,
                customTslStepDistance = BigDecimal("12.50"),
                customTargetStepDistance = BigDecimal("18.00")
            )
        )

        assertTrue(plan.usedCustomTslStep)
        assertTrue(plan.usedCustomTargetStep)
        assertEquals(BigDecimal("12.50"), plan.optimalTslStepDistance)
        assertEquals(BigDecimal("18.00"), plan.optimalTargetStepDistance)
        assertEquals(BigDecimal("12.50"), plan.stepLadder[1].triggerPrice.subtract(plan.stepLadder[0].triggerPrice))
        assertEquals(BigDecimal("18.00"), plan.stepLadder[1].newTrailingTarget.subtract(plan.stepLadder[0].newTrailingTarget))
    }

    @Test
    fun `custom step multiplier scales consecutive target and trigger gaps geometrically`() {
        val plan = TrailingAtrCalculator.calculate(
            TrailingAtrCalculator.Input(
                symbol = "SENSEX",
                isLong = true,
                entryPrice = BigDecimal("80000.00"),
                currentLtp = BigDecimal("80100.00"),
                quantity = 20,
                atr = BigDecimal("50.00"),
                tickSize = BigDecimal("0.05"),
                targetAtrMultiplier = 2.0,               // base target = 80100 -> expanded to 80120
                autoAdaptVolatility = false,
                ladderSteps = 4,
                customTslStepDistance = BigDecimal("10.00"),
                customTargetStepDistance = BigDecimal("20.00"),
                customStepMultiplier = 1.50
            )
        )

        assertEquals(1.50, plan.customStepMultiplierApplied, 0.001)
        // Trigger gaps: 10, 15, 22.50
        assertEquals(BigDecimal("15.00"), plan.stepLadder[1].triggerPrice.subtract(plan.stepLadder[0].triggerPrice))
        assertEquals(BigDecimal("22.50"), plan.stepLadder[2].triggerPrice.subtract(plan.stepLadder[1].triggerPrice))
        // Target gaps: 20, 30, 45
        assertEquals(BigDecimal("20.00"), plan.stepLadder[1].newTrailingTarget.subtract(plan.stepLadder[0].newTrailingTarget))
        assertEquals(BigDecimal("30.00"), plan.stepLadder[2].newTrailingTarget.subtract(plan.stepLadder[1].newTrailingTarget))
        assertEquals(BigDecimal("45.00"), plan.stepLadder[3].newTrailingTarget.subtract(plan.stepLadder[2].newTrailingTarget))
    }

    @Test
    fun `custom R-step increment overrides default 0_5R spacing in R_MULTIPLE mode`() {
        val plan = TrailingAtrCalculator.calculate(
            TrailingAtrCalculator.Input(
                symbol = "RELIANCE",
                isLong = true,
                entryPrice = BigDecimal("1000.00"),
                currentLtp = BigDecimal("1005.00"),
                quantity = 20,
                atr = BigDecimal("10.00"),
                tickSize = BigDecimal("0.05"),
                slAtrMultiplier = 2.0,                  // risk = 20.00 -> 1.0R = 20.00
                targetAtrMultiplier = 3.0,              // base target = 1030.00
                autoAdaptVolatility = false,
                ladderSteps = 3,
                targetStepMode = TrailingAtrCalculator.TrailingTargetStepMode.R_MULTIPLE,
                rStepIncrement = 1.0
            )
        )

        assertEquals(1.0, plan.rStepIncrementApplied, 0.001)
        assertEquals(BigDecimal("1030.00"), plan.stepLadder[0].newTrailingTarget)
        assertEquals(BigDecimal("1050.00"), plan.stepLadder[1].newTrailingTarget)
        assertEquals(BigDecimal("1070.00"), plan.stepLadder[2].newTrailingTarget)
        assertEquals(1.0, plan.stepLadder[1].rewardMultipleR - plan.stepLadder[0].rewardMultipleR, 0.001)
    }
}
