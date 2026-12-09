package com.example.ui.components

import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.TrackedSetup
import com.example.ui.screens.signals.computePatternSetupsPerformance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class SignalProgressMathTest {

    @Test
    fun longInProfit_matchesReferenceProgressCalculation() {
        val metrics = SignalProgressMath.compute(
            entry = 136.90,
            stop = 128.00,
            target = 139.80,
            liveLtp = 137.45,
            isLong = true
        )

        assertTrue(metrics.isInProfit)
        assertEquals(0.40, metrics.currentReturnPct, 0.02)
        assertEquals(2.12, metrics.maxReturnPct, 0.02)
        assertEquals(19, metrics.progressPercent)
        assertTrue(metrics.markerFraction > 0.5f && metrics.markerFraction < 1.0f)
    }

    @Test
    fun longInLoss_matchesReferenceAdverseCalculation() {
        val metrics = SignalProgressMath.compute(
            entry = 199.50,
            stop = 184.00,
            target = 206.30,
            liveLtp = 195.73,
            isLong = true
        )

        assertFalse(metrics.isInProfit)
        assertEquals(-1.89, metrics.currentReturnPct, 0.02)
        assertEquals(24, metrics.progressPercent)
        assertTrue(metrics.markerFraction > 0.0f && metrics.markerFraction < 0.5f)
    }

    @Test
    fun shortProfitAndLoss_computeSignedDirectionCorrectly() {
        val profit = SignalProgressMath.compute(
            entry = 100.0,
            stop = 105.0,
            target = 90.0,
            liveLtp = 95.0,
            isLong = false
        )
        assertTrue(profit.isInProfit)
        assertEquals(5.0, profit.currentReturnPct, 0.01)
        assertEquals(50, profit.progressPercent)
        assertEquals(0.75f, profit.markerFraction, 0.01f)

        val loss = SignalProgressMath.compute(
            entry = 100.0,
            stop = 105.0,
            target = 90.0,
            liveLtp = 102.5,
            isLong = false
        )
        assertFalse(loss.isInProfit)
        assertEquals(-2.5, loss.currentReturnPct, 0.01)
        assertEquals(50, loss.progressPercent)
        assertEquals(0.25f, loss.markerFraction, 0.01f)
    }

    @Test
    fun resolveLiveInstrument_matchesExchangePrefixesAndIndexAliases() {
        val nifty = Instrument(
            symbol = "NIFTY 50",
            displayName = "NIFTY 50 Index",
            segment = MarketSegment.NSE,
            type = InstrumentType.STOCK,
            lotSize = 25,
            tickSize = BigDecimal("0.05"),
            ltp = BigDecimal("24650.50"),
            previousClose = BigDecimal("24500.00"),
            dayHigh = BigDecimal("24700.00"),
            dayLow = BigDecimal("24490.00"),
            volume = 0L
        )
        val sbin = nifty.copy(symbol = "SBIN", displayName = "State Bank of India", ltp = BigDecimal("812.40"))
        val map = mapOf("NIFTY 50" to nifty, "SBIN" to sbin)

        assertNotNull(resolveLiveInstrument("NIFTY", map, underlying = "NIFTY"))
        assertEquals("NIFTY 50", resolveLiveInstrument("NIFTY", map, underlying = "NIFTY")?.symbol)
        assertEquals("SBIN", resolveLiveInstrument("BSE:SBIN", map)?.symbol)
    }

    @Test
    fun computePatternSetupsPerformance_calculatesWinRateNetRAndProfitFactor() {
        val win = TrackedSetup(
            id = "p1",
            symbol = "RELIANCE",
            tier = SetupTier.INTRADAY,
            direction = 1,
            label = "KL 30m Long",
            trigger = 1300.0,
            stop = 1290.0,
            initialStop = 1290.0,
            target1 = 1315.0,
            target2 = 1325.0,
            target3 = 1340.0,
            status = SetupStatus.WIN,
            armedAtMillis = 1_000L,
            triggeredAtMillis = 2_000L,
            closedAtMillis = 3_000L,
            resultR = 2.0
        )
        val loss = win.copy(
            id = "p2",
            status = SetupStatus.LOSS,
            resultR = -1.0
        )
        val expired = win.copy(
            id = "p3",
            status = SetupStatus.EXPIRED,
            triggeredAtMillis = null,
            resultR = 0.0
        )

        val perf = computePatternSetupsPerformance(listOf(win, loss, expired))
        assertEquals(2, perf.triggeredCount)
        assertEquals(1, perf.wins)
        assertEquals(1, perf.losses)
        assertEquals(50.0, perf.winRatePercent, 0.01)
        assertEquals(1.0, perf.netR, 0.01)
        assertEquals(0.5, perf.expectancyR!!, 0.01)
        assertEquals(2.0, perf.profitFactor!!, 0.01)
        assertEquals(1, perf.byPatternLabel.size)
    }
}
