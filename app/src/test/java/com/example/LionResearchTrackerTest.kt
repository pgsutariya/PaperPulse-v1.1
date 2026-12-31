package com.example

import com.example.domain.screener.CapTier
import com.example.domain.screener.HorizonBucket
import com.example.domain.screener.InvestmentHorizon
import com.example.domain.screener.LionResearchEntry
import com.example.domain.screener.LionResearchOutcome
import com.example.domain.screener.LionResearchPerformanceCalculator
import com.example.domain.screener.LionResearchStatus
import com.example.domain.screener.LionTrackingEvaluator
import com.example.domain.screener.LionTrackingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LionResearchTrackerTest {

    @Test
    fun investmentHorizons_coverAllRequestedTimeframesAndTacticalModes() {
        val labels = InvestmentHorizon.entries.map { it.shortLabel }
        assertEquals(
            listOf(
                "Scalp", "Sniper", "Intraday", "Swing",
                "7D", "15D", "1M", "3M", "6M", "9M",
                "1Y", "2Y", "3Y", "4Y", "5Y", "6Y", "7Y", "8Y", "9Y", "10Y"
            ),
            labels
        )
        assertEquals(HorizonBucket.TACTICAL, InvestmentHorizon.SCALP.bucket)
        assertEquals(HorizonBucket.TACTICAL, InvestmentHorizon.SNIPER.bucket)
        assertEquals(HorizonBucket.TACTICAL, InvestmentHorizon.INTRADAY.bucket)
        assertEquals(HorizonBucket.TACTICAL, InvestmentHorizon.SWING.bucket)
        assertEquals(HorizonBucket.SHORT_TERM, InvestmentHorizon.D7.bucket)
        assertEquals(HorizonBucket.MEDIUM_TERM, InvestmentHorizon.M6.bucket)
        assertEquals(HorizonBucket.LONG_TERM, InvestmentHorizon.Y10.bucket)
    }

    @Test
    fun trackingEvaluator_handlesArmedExpiryAndTrailingSlAndTargets() {
        val armed = LionResearchEntry(
            id = "armed-1",
            symbol = "TCS",
            companyName = "TCS Ltd",
            capTierName = CapTier.LARGE.name,
            amfiRank = 2,
            horizon = InvestmentHorizon.SWING,
            entryDateIso = "2026-12-20",
            targetDateIso = "2026-12-25",
            entryPrice = 4000.0,
            stopLoss = 3900.0,
            initialStopLoss = 3900.0,
            target1 = 4150.0,
            target2 = 4250.0,
            target3 = 4400.0,
            trackingStatus = LionTrackingStatus.ARMED,
            validTillMillis = 1_000L
        )
        val expiredSnap = LionTrackingEvaluator.evaluate(armed, currentPrice = 3980.0, nowMillis = 2_000L)
        assertEquals(LionTrackingStatus.EXPIRED, expiredSnap.status)
        assertTrue(expiredSnap.isExpired)

        val open = armed.copy(
            trackingStatus = LionTrackingStatus.OPEN,
            validTillMillis = Long.MAX_VALUE
        )
        val t1Snap = LionTrackingEvaluator.evaluate(open, currentPrice = 4160.0, nowMillis = 2_000L)
        assertEquals(LionTrackingStatus.AT_T1, t1Snap.status)
        assertEquals(4000.0, t1Snap.effectiveStop!!, 0.001)
        assertEquals(4250.0, t1Snap.activeTarget!!, 0.001)
        assertEquals("Trail SL (Cost)", t1Snap.stopLabel)
        assertEquals("Trail T2", t1Snap.targetLabel)
        assertEquals(1.6, t1Snap.mfeR!!, 0.001)

        val t2Snap = LionTrackingEvaluator.evaluate(open, currentPrice = 4260.0, nowMillis = 2_000L)
        assertEquals(LionTrackingStatus.AT_T2, t2Snap.status)
        assertEquals(4150.0, t2Snap.effectiveStop!!, 0.001)
        assertEquals(4400.0, t2Snap.activeTarget!!, 0.001)
        assertEquals("Trail SL (T1)", t2Snap.stopLabel)
        assertEquals("Trail T3", t2Snap.targetLabel)

        val t3Snap = LionTrackingEvaluator.evaluate(open, currentPrice = 4420.0, nowMillis = 2_000L)
        assertEquals(LionTrackingStatus.T3_HIT, t3Snap.status)

        val slSnap = LionTrackingEvaluator.evaluate(open, currentPrice = 3880.0, nowMillis = 2_000L)
        assertEquals(LionTrackingStatus.SL_HIT, slSnap.status)
    }

    @Test
    fun performanceCalculator_emptyAndMixedEntries() {
        val empty = LionResearchPerformanceCalculator.compute(emptyList())
        assertEquals(0, empty.totalClosed)
        assertNull(empty.hitRatePct)
        assertNull(empty.avgReturnPct)

        val entries = listOf(
            LionResearchEntry(
                id = "1",
                symbol = "TCS",
                companyName = "TCS Ltd",
                capTierName = CapTier.LARGE.name,
                amfiRank = 2,
                horizon = InvestmentHorizon.Y1,
                entryDateIso = "2025-01-01",
                targetDateIso = "2026-01-01",
                entryPrice = 4000.0,
                status = LionResearchStatus.CLOSED,
                closedDateIso = "2026-01-02",
                exitPrice = 4400.0,
                outcome = LionResearchOutcome.THESIS_MET
            ),
            LionResearchEntry(
                id = "2",
                symbol = "SHILCTECH",
                companyName = "Shilchar Technologies",
                capTierName = CapTier.SMALL.name,
                amfiRank = 420,
                horizon = InvestmentHorizon.M6,
                entryDateIso = "2025-06-01",
                targetDateIso = "2025-11-28",
                entryPrice = 3200.0,
                status = LionResearchStatus.CLOSED,
                closedDateIso = "2025-12-01",
                exitPrice = 2880.0,
                outcome = LionResearchOutcome.UNDERPERFORMED
            ),
            LionResearchEntry(
                id = "3",
                symbol = "INFY",
                companyName = "Infosys",
                capTierName = CapTier.LARGE.name,
                amfiRank = 4,
                horizon = InvestmentHorizon.Y1,
                entryDateIso = "2025-02-01",
                targetDateIso = "2026-02-01",
                entryPrice = null,
                status = LionResearchStatus.CLOSED,
                closedDateIso = "2026-02-02",
                exitPrice = null,
                outcome = LionResearchOutcome.NEUTRAL
            )
        )

        val summary = LionResearchPerformanceCalculator.compute(entries)
        assertEquals(3, summary.totalClosed)
        assertEquals(2, summary.pricedCount)
        assertEquals(50.0, summary.hitRatePct!!, 0.01)
        assertEquals(0.0, summary.avgReturnPct!!, 0.01)
        assertEquals(10.0, summary.byCapTier.first { it.key == CapTier.LARGE.name }.avgReturnPct!!, 0.01)
    }
}
