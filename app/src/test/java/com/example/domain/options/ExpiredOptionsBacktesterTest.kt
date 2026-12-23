package com.example.domain.options

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpiredOptionsBacktesterTest {

    @Test
    fun `runs multi-expiry backtest and returns valid KPIs and equity curve`() {
        val expiries = SeededOptionChainGenerator.historicalExpiries("NIFTY")
        assertTrue(expiries.isNotEmpty())

        val report = ExpiredOptionsBacktester.run(
            expiries = expiries,
            strategyPreset = OptionStrategyPreset.SHORT_STRADDLE,
            config = ExpiredBacktestConfig(
                stopLossPctOfMaxRisk = 50.0,
                targetPctOfCredit = 65.0,
                impliedVolPct = 15.0,
                dteDays = 5
            )
        )

        assertEquals(expiries.size, report.trades.size)
        assertEquals(expiries.size + 1, report.equityCurve.size)
        assertTrue(report.winRatePct in 0.0..100.0)
        assertTrue(report.maxDrawdown >= java.math.BigDecimal.ZERO)
        assertTrue(report.profitFactor >= 0.0)
    }

    @Test
    fun `empty expiry list returns safe empty report`() {
        val report = ExpiredOptionsBacktester.run(
            expiries = emptyList(),
            strategyPreset = OptionStrategyPreset.IRON_CONDOR
        )
        assertTrue(report.trades.isEmpty())
        assertEquals(1, report.equityCurve.size)
    }
}
