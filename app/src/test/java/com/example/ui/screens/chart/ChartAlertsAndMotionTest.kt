package com.example.ui.screens.chart

import com.example.data.alerts.PriceAlert
import com.example.data.alerts.PriceAlertCondition
import com.example.data.alerts.PriceAlertRepository
import com.example.domain.model.MarketSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class ChartAlertsAndMotionTest {

    @Test
    fun `buildChartPriceAlertLines filters symbol ignores inactive unless recently crossed`() {
        val alerts = listOf(
            PriceAlert(
                id = "a1",
                symbol = "NIFTY",
                segment = MarketSegment.NSE,
                targetPrice = BigDecimal("24250.50"),
                condition = PriceAlertCondition.ABOVE,
                note = "PDH breakout",
                isActive = true
            ),
            PriceAlert(
                id = "a2",
                symbol = "nifty",
                segment = MarketSegment.NSE,
                targetPrice = BigDecimal("24050.00"),
                condition = PriceAlertCondition.BELOW,
                note = "VWAP loss",
                isActive = false
            ),
            PriceAlert(
                id = "a3",
                symbol = "NIFTY",
                segment = MarketSegment.NSE,
                targetPrice = BigDecimal("24120.00"),
                condition = PriceAlertCondition.BELOW,
                note = "",
                isActive = false
            ),
            PriceAlert(
                id = "a4",
                symbol = "BANKNIFTY",
                segment = MarketSegment.NSE,
                targetPrice = BigDecimal("52000.00"),
                condition = PriceAlertCondition.ABOVE,
                note = "Other symbol",
                isActive = true
            )
        )

        val lines = buildChartPriceAlertLines(
            alerts = alerts,
            symbol = "NIFTY",
            segment = MarketSegment.NSE,
            recentlyCrossedIds = setOf("a2"),
            includeTriggeredIfRecent = true
        )

        assertEquals(2, lines.size)

        val activeLine = lines.first { it.id == "a1" }
        assertTrue(activeLine.isActive)
        assertFalse(activeLine.isRecentlyCrossed)
        assertEquals(24250.5, activeLine.price, 0.001)
        assertEquals("#F59E0B", activeLine.colorHex)
        assertTrue(activeLine.label.startsWith("ALERT ≥"))
        assertTrue(activeLine.label.contains("PDH breakout"))

        val crossedLine = lines.first { it.id == "a2" }
        assertFalse(crossedLine.isActive)
        assertTrue(crossedLine.isRecentlyCrossed)
        assertEquals(24050.0, crossedLine.price, 0.001)
        assertEquals("#22C55E", crossedLine.colorHex)
        assertTrue(crossedLine.label.startsWith("HIT ≤"))
    }

    @Test
    fun `buildChartPriceAlertLines hides triggered alert when includeTriggeredIfRecent is false`() {
        val alerts = listOf(
            PriceAlert(
                id = "a1",
                symbol = "RELIANCE",
                segment = MarketSegment.NSE,
                targetPrice = BigDecimal("1310.00"),
                condition = PriceAlertCondition.BELOW,
                isActive = false
            ),
            PriceAlert(
                id = "a2",
                symbol = "RELIANCE",
                segment = MarketSegment.NSE,
                targetPrice = BigDecimal("1345.00"),
                condition = PriceAlertCondition.BELOW,
                isActive = true
            )
        )

        val lines = buildChartPriceAlertLines(
            alerts = alerts,
            symbol = "RELIANCE",
            recentlyCrossedIds = setOf("a1"),
            includeTriggeredIfRecent = false
        )

        assertEquals(1, lines.size)
        assertEquals("a2", lines.single().id)
        assertEquals("#FB7185", lines.single().colorHex)
    }

    @Test
    fun `shouldSnapCandleTransition snaps on symbol or bar change and smooths live intrabar ticks`() {
        // Initial load snaps immediately
        assertTrue(
            shouldSnapCandleTransition(
                previousSeriesKey = null,
                nextSeriesKey = "NIFTY|M5",
                previousBarTimestampSec = null,
                nextBarTimestampSec = 1_750_000_000L
            )
        )

        // Symbol or timeframe switch snaps immediately
        assertTrue(
            shouldSnapCandleTransition(
                previousSeriesKey = "NIFTY|M5",
                nextSeriesKey = "BANKNIFTY|M5",
                previousBarTimestampSec = 1_750_000_000L,
                nextBarTimestampSec = 1_750_000_000L
            )
        )
        assertTrue(
            shouldSnapCandleTransition(
                previousSeriesKey = "NIFTY|M5",
                nextSeriesKey = "NIFTY|M15",
                previousBarTimestampSec = 1_750_000_000L,
                nextBarTimestampSec = 1_750_000_000L
            )
        )

        // Opening a brand-new bar snaps cleanly
        assertTrue(
            shouldSnapCandleTransition(
                previousSeriesKey = "NIFTY|M5",
                nextSeriesKey = "NIFTY|M5",
                previousBarTimestampSec = 1_750_000_000L,
                nextBarTimestampSec = 1_750_000_300L
            )
        )

        // Live intrabar tick update on same symbol/timeframe/bar interpolates smoothly
        assertFalse(
            shouldSnapCandleTransition(
                previousSeriesKey = "NIFTY|M5",
                nextSeriesKey = "NIFTY|M5",
                previousBarTimestampSec = 1_750_000_000L,
                nextBarTimestampSec = 1_750_000_000L
            )
        )
    }

    @Test
    fun `price alert condition inference and cross evaluation match level direction`() {
        val currentLtp = BigDecimal("24150.00")
        val upperTarget = BigDecimal("24200.00")
        val lowerTarget = BigDecimal("24080.00")

        val upCond = PriceAlertRepository.inferCondition(upperTarget, currentLtp)
        val downCond = PriceAlertRepository.inferCondition(lowerTarget, currentLtp)

        assertEquals(PriceAlertCondition.ABOVE, upCond)
        assertEquals(PriceAlertCondition.BELOW, downCond)

        assertFalse(PriceAlertRepository.isConditionMet(upCond, upperTarget, BigDecimal("24199.95")))
        assertTrue(PriceAlertRepository.isConditionMet(upCond, upperTarget, BigDecimal("24200.00")))
        assertTrue(PriceAlertRepository.isConditionMet(upCond, upperTarget, BigDecimal("24212.50")))

        assertFalse(PriceAlertRepository.isConditionMet(downCond, lowerTarget, BigDecimal("24080.05")))
        assertTrue(PriceAlertRepository.isConditionMet(downCond, lowerTarget, BigDecimal("24080.00")))
        assertTrue(PriceAlertRepository.isConditionMet(downCond, lowerTarget, BigDecimal("24065.00")))
    }
}
