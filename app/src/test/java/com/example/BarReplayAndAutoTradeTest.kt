package com.example

import com.example.domain.chart.BarReplayEngine
import com.example.domain.model.OrderSide
import com.example.domain.signal.Candle
import com.example.domain.strategy.AutoPaperTradeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class BarReplayAndAutoTradeTest {

    private fun replayCandles(): List<Candle> {
        val t0 = Instant.parse("2026-06-15T04:00:00Z").epochSecond
        return (0 until 30).map { i ->
            val close = when {
                i < 16 -> 100.0 + i * 0.5
                i == 16 -> 109.5
                i == 17 -> 115.0 // spike hits target 114
                else -> 112.0 - (i - 17) * 0.3
            }
            Candle(
                timestamp = Instant.ofEpochSecond(t0 + i * 300L),
                open = close - 0.5,
                high = close + 1.0,
                low = close - 1.0,
                close = close,
                volume = 10_000.0
            )
        }
    }

    @Test
    fun replayVirtualTradeOpensSettlesAtTargetAndStepsBackwardCleanly() {
        val startState = BarReplayEngine.start(replayCandles(), selectedDateMillis = null)
        assertTrue(startState.isActive)

        val opened = BarReplayEngine.openVirtualTrade(
            state = startState,
            side = OrderSide.BUY,
            quantity = 10,
            stopLoss = 102.0,
            targetPrice = 114.0
        )
        assertEquals(startState.currentIndex, opened.virtualTrade.openPosition?.entryBarIndex)

        var cur = opened
        for (step in 0 until 5) {
            cur = BarReplayEngine.stepForwardWithVirtualTrade(cur)
        }
        assertNull(cur.virtualTrade.openPosition)
        assertEquals(1, cur.virtualTrade.closedTrades.size)
        assertEquals("Target Hit", cur.virtualTrade.closedTrades.first().exitReason)
        assertTrue(cur.virtualTrade.totalRealizedPnl > 0.0)

        // Stepping back past an open entry clears that un-entered position
        val reOpened = BarReplayEngine.openVirtualTrade(startState, OrderSide.SELL, quantity = 5)
        val steppedBack = BarReplayEngine.stepBackward(reOpened)
        assertNull(steppedBack.virtualTrade.openPosition)

        val reset = BarReplayEngine.resetVirtualTrades(cur)
        assertTrue(reset.virtualTrade.closedTrades.isEmpty())
        assertEquals(0.0, reset.virtualTrade.totalRealizedPnl, 1e-6)
    }

    @Test
    fun autoPaperTradeConfigSanitizesBounds() {
        val clean = AutoPaperTradeConfig(
            enabled = true,
            minConfidenceScore = 10,
            maxConcurrentAutoTrades = 50,
            riskPerTradePercent = 25.0,
            allowedPatterns = emptySet()
        ).sanitized()
        assertEquals(50, clean.minConfidenceScore)
        assertEquals(10, clean.maxConcurrentAutoTrades)
        assertEquals(5.0, clean.riskPerTradePercent, 1e-6)
        assertTrue(clean.allowedPatterns.isNotEmpty())
    }
}
