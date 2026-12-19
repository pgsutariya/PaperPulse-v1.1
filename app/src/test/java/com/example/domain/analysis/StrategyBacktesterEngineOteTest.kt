package com.example.domain.analysis

import com.example.domain.model.InstrumentType
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class StrategyBacktesterEngineOteTest {

    private fun bar(idx: Int, open: Double, high: Double, low: Double, close: Double): Candle = Candle(
        timestamp = Instant.ofEpochMilli(1_700_000_000_000L + idx * 300_000L),
        open = open,
        high = high,
        low = low,
        close = close,
        volume = 1200.0
    )

    @Test
    fun `backtester evaluates OTE Fib 5m setups and updates combined metrics`() {
        val candles = mutableListOf<Candle>()
        var price = 24000.0
        for (i in 0 until 52) {
            candles += bar(i, price, price + 6.0, price - 2.0, price + 4.0)
            price += 4.0
        }
        // Prior high 24236, swing origin low 24196, BoS impulse -> 24296 (range 100)
        candles += bar(52, 24208.0, 24236.0, 24206.0, 24228.0)
        candles += bar(53, 24228.0, 24230.0, 24196.0, 24204.0)
        candles += bar(54, 24204.0, 24244.0, 24202.0, 24242.0)
        candles += bar(55, 24242.0, 24296.0, 24240.0, 24290.0)
        // Retrace to OTE pocket (~24225 = 0.71) + bullish engulfing at bar 58 (entry 24256 > prev open 24252)
        candles += bar(56, 24290.0, 24292.0, 24248.0, 24252.0)
        candles += bar(57, 24252.0, 24254.0, 24224.0, 24228.0)
        candles += bar(58, 24226.0, 24258.0, 24224.0, 24256.0)
        // Follow-through hitting 1:2R T1 (~24256 + 2 * ~62 = 24380+)
        candles += bar(59, 24256.0, 24320.0, 24252.0, 24315.0)
        candles += bar(60, 24315.0, 24410.0, 24310.0, 24395.0)
        candles += bar(61, 24395.0, 24420.0, 24385.0, 24410.0)

        val snapshot = StrategyBacktesterEngine.run(
            symbol = "NIFTY",
            timeframe = Timeframe.M5,
            candles = candles,
            instrumentType = InstrumentType.STOCK
        )

        assertEquals(SignalStrategy.OTE_FIB_ENGULFING, snapshot.oteFibReport.strategy)
        assertTrue("Expected OTE Fib backtest to record winning setup", snapshot.oteFibReport.totalTrades >= 1)
        assertEquals(100.0, snapshot.oteFibReport.winRatePercent, 0.1)
        assertTrue(snapshot.oteFibReport.equityCurve.last() > 100.0)
        assertTrue(snapshot.combinedTrades >= snapshot.oteFibReport.totalTrades)
    }
}
