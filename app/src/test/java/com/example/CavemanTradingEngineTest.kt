package com.example

import com.example.domain.caveman.CavemanGateTier
import com.example.domain.caveman.CavemanTradingEngine
import com.example.domain.caveman.DailyTribeCheck
import com.example.domain.caveman.ShinyRockSizingInput
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.Instant

class CavemanTradingEngineTest {

    @Test
    fun `reliance shiny rock sizing caps 100 raw shares down to 80 by cash`() {
        val result = CavemanTradingEngine.calculateShinyRockSize(
            ShinyRockSizingInput(
                capital = BigDecimal("100000"),
                riskPercent = 1.0,
                entryPrice = BigDecimal("1246"),
                stopLossPrice = BigDecimal("1236"),
                lotSize = 1
            )
        )
        assertTrue(result.isValid)
        assertEquals(100, result.rawUnitsByRisk)
        assertEquals(80, result.unitsCappedByCapital)
        assertEquals(80, result.recommendedQty)
        assertTrue(result.wasCappedByCapital)
        assertEquals(BigDecimal("800.00"), result.actualRiskAmount)
        assertEquals(0.80, result.actualRiskPercent, 0.01)
    }

    @Test
    fun `option sizing translates underlying futures SL via delta and rounds to lot size`() {
        val result = CavemanTradingEngine.calculateShinyRockSize(
            ShinyRockSizingInput(
                capital = BigDecimal("500000"),
                riskPercent = 1.0, // ₹5,000 max risk
                entryPrice = BigDecimal("150"),
                stopLossPrice = BigDecimal.ZERO,
                lotSize = 75,
                isOption = true,
                underlyingEntry = 24100.0,
                underlyingStopLoss = 24050.0, // 50 pts × 0.50 = ₹25/unit
                optionDelta = 0.50
            )
        )
        assertTrue(result.isValid)
        assertTrue(result.isOptionTranslated)
        assertEquals(25.0, result.riskPerUnit.toDouble(), 0.01)
        assertEquals(200, result.rawUnitsByRisk) // 5000 / 25
        assertEquals(2, result.recommendedLots) // floor(200 / 75) = 2 lots
        assertEquals(150, result.recommendedQty)
        assertEquals(3750.0, result.actualRiskAmount.toDouble(), 0.01)
    }

    @Test
    fun `caveman 7 of 7 gate passes full floor sweep hammer setup`() {
        val base = Instant.parse("2026-12-18T04:00:00Z")
        val candles = buildList {
            // Prior cave range roughly 1236 - 1271 with mild uptrend
            for (i in 0 until 15) {
                val close = 1238.0 + (i * 0.4)
                add(
                    Candle(
                        timestamp = base.plusSeconds(i * 300L),
                        open = close - 0.5,
                        high = if (i == 5) 1271.0 else close + 1.5,
                        low = if (i == 2) 1236.0 else close - 1.5,
                        close = close,
                        volume = 1000.0
                    )
                )
            }
            // Final bar sweeps below 1236, rejects with a strong Hammer & volume spike
            add(
                Candle(
                    timestamp = base.plusSeconds(15 * 300L),
                    open = 1244.0,
                    high = 1246.5,
                    low = 1234.0,
                    close = 1246.0,
                    volume = 2200.0
                )
            )
        }
        val gate = CavemanTradingEngine.evaluateGate(
            isLong = true,
            segment = MarketSegment.NSE,
            entryPrice = 1246.0,
            stopLossPrice = 1236.0,
            targetPrice = 1271.0, // R:R 1:2.5
            quantity = 80,
            capital = 100000.0,
            candles = candles,
            isOption = false
        )
        assertEquals(7, gate.totalCount)
        assertEquals(7, gate.passedCount)
        assertTrue(gate.isAllClear)
        assertEquals(CavemanGateTier.READY, gate.tier)
    }

    @Test
    fun `caveman gate flags middle of cave, weak RR, and excessive risk`() {
        val base = Instant.parse("2026-12-18T04:00:00Z")
        val candles = (0 until 12).map { i ->
            Candle(
                timestamp = base.plusSeconds(i * 300L),
                open = 100.0,
                high = if (i == 3) 120.0 else 104.0,
                low = if (i == 4) 80.0 else 96.0,
                close = 100.0,
                volume = 500.0
            )
        }
        val gate = CavemanTradingEngine.evaluateGate(
            isLong = true,
            segment = MarketSegment.NSE,
            entryPrice = 100.0, // Dead middle (50%) of 80-120 cave
            stopLossPrice = 90.0,
            targetPrice = 108.0, // R:R 1:0.8 (< 2.0)
            quantity = 500, // ₹5,000 risk on ₹100,000 = 5% (> 1%)
            capital = 100000.0,
            candles = candles,
            isOption = true
        )
        assertFalse(gate.checks[2].passed) // Price at the Wall
        assertFalse(gate.checks[5].passed) // 1% Shiny Rock Math
        assertFalse(gate.checks[6].passed) // 1:2 Reward Ratio
        assertNotNull(gate.caveat)
    }

    @Test
    fun `r multiple and 2 percent daily loss lock evaluate accurately`() {
        assertEquals(2.5, CavemanTradingEngine.computeRMultiple(2500.0, 1000.0)!!, 0.001)
        assertEquals(-1.0, CavemanTradingEngine.computeRMultiple(-800.0, 800.0)!!, 0.001)
        assertNull(CavemanTradingEngine.computeRMultiple(500.0, null))

        val check = DailyTribeCheck(dateIst = "2026-12-18", mentalStateScore = 6, hasDangerNews = true, maxDailyLossPct = 2.0)
        val locked = CavemanTradingEngine.evaluateDailyLossLock(
            dateIst = "2026-12-18",
            todayNetPnl = -2100.0,
            capital = 100000.0,
            tribeCheck = check
        )
        assertTrue(locked.isLocked)
        assertFalse(locked.mentalScoreOk)
        assertTrue(locked.hasDangerNews)
        assertEquals(2000.0, locked.maxLossLimitAmount, 0.01)
    }
}
