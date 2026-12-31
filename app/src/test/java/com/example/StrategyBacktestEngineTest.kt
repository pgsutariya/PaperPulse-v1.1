package com.example

import com.example.domain.screener.BacktestConfig
import com.example.domain.screener.BacktestEntryRule
import com.example.domain.screener.BacktestExitRule
import com.example.domain.screener.DailyOhlcvBar
import com.example.domain.screener.StrategyBacktestEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyBacktestEngineTest {

    private fun risingSeries(days: Int = 180, start: Double = 100.0, step: Double = 1.0): List<DailyOhlcvBar> =
        (0 until days).map { i ->
            val close = start + i * step
            DailyOhlcvBar(
                high = close + 1.0,
                low = close - 1.0,
                close = close,
                volume = 200_000.0,
                epochDay = 19_500L + i
            )
        }

    @Test
    fun trendMomentumBacktestProducesProfitAndAppliesIndianStcgTax() {
        val stock = risingSeries(days = 200, start = 100.0, step = 1.2)
        val bench = risingSeries(days = 200, start = 20_000.0, step = 20.0)

        val cfg = BacktestConfig(
            entryRule = BacktestEntryRule.TREND_MOMENTUM,
            exitRule = BacktestExitRule.TIME_30D,
            startingCapital = 1_000_000.0,
            maxPositions = 5,
            transactionCostPct = 0.10,
            applyIndianTax = true,
            marketFilterAbove200Dma = true
        )
        val res = StrategyBacktestEngine.run(mapOf("ALPHA" to stock), bench, cfg)
        assertTrue("Expected at least 1 trade, got ${res.totalTrades}", res.totalTrades >= 1)
        assertTrue("Expected positive pre-tax return", res.totalReturnPct > 0.0)
        assertTrue("Expected STCG tax > 0 on profitable short-term trades", res.stcgTaxPaid > 0.0)
        assertTrue("Post-tax equity should be below pre-tax equity", res.finalEquityPostTax < res.finalEquityPreTax)
        assertTrue("Equity curve should be populated", res.equityCurve.size >= 10)
    }

    @Test
    fun noTaxChargedWhenIndianTaxToggleDisabled() {
        val stock = risingSeries(days = 160, start = 100.0, step = 1.0)
        val cfg = BacktestConfig(
            entryRule = BacktestEntryRule.BREAKOUT_20D,
            exitRule = BacktestExitRule.STOP_8_TARGET_20,
            applyIndianTax = false
        )
        val res = StrategyBacktestEngine.run(mapOf("BETA" to stock), emptyList(), cfg)
        assertEquals(0.0, res.totalTaxPaid, 0.0001)
        assertEquals(res.finalEquityPreTax, res.finalEquityPostTax, 0.0001)
    }
}
