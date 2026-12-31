package com.example.domain.strategy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

class MicroSlEngineTest {

    private val ist = MicroSlEngine.IST_ZONE
    private val sampleDate = LocalDate.of(2026, 12, 21)

    private fun atIst(hour: Int, minute: Int): ZonedDateTime =
        ZonedDateTime.of(sampleDate, LocalTime.of(hour, minute), ist)

    @Test
    fun `sizing clamps slPts between 4 pct and 9 pct of sigmaDay`() {
        // Low volUnit -> should clamp UP to 0.04 * sigmaDay = 12.0
        val low = MicroSlEngine.computeRiskAndTargets(
            setup = MicroSlSetup.CHEAP_IV_BREAKOUT,
            direction = 1,
            spot = 24_500.0,
            volUnit = 10.0,
            sigmaDay = 300.0,
            support = 24_300.0,
            resistance = 24_700.0,
            maxPain = 24_500.0
        )
        assertNotNull(low)
        assertEquals(12.0, low!!.slPts, 0.05)

        // High volUnit -> should clamp DOWN to 0.09 * sigmaDay = 27.0
        val high = MicroSlEngine.computeRiskAndTargets(
            setup = MicroSlSetup.CHEAP_IV_BREAKOUT,
            direction = 1,
            spot = 24_500.0,
            volUnit = 120.0,
            sigmaDay = 300.0,
            support = 24_300.0,
            resistance = 24_700.0,
            maxPain = 24_500.0
        )
        assertNotNull(high)
        assertEquals(27.0, high!!.slPts, 0.05)
    }

    @Test
    fun `sizing skips trade when structural room is under 3R`() {
        val skipped = MicroSlEngine.computeRiskAndTargets(
            setup = MicroSlSetup.CHEAP_IV_BREAKOUT,
            direction = 1,
            spot = 24_500.0,
            volUnit = 40.0, // base SL = 18.0
            sigmaDay = 250.0,
            support = 24_300.0,
            resistance = 24_540.0, // only 40pt room < 3 * 18 = 54pt
            maxPain = 24_500.0
        )
        assertNull(skipped)
    }

    @Test
    fun `wall rejection respects 1_2x risk cap`() {
        // Too far from wall: risk > 1.2 * base SL -> skipped
        val tooWide = MicroSlEngine.computeRiskAndTargets(
            setup = MicroSlSetup.WALL_REJECTION,
            direction = -1,
            spot = 24_500.0,
            volUnit = 40.0, // base SL = 18.0, cap = 21.6
            sigmaDay = 300.0,
            support = 24_300.0,
            resistance = 24_520.0, // risk = 20 + 0.25*40 = 30 > 21.6
            maxPain = 24_450.0,
            wallLevel = 24_520.0
        )
        assertNull(tooWide)

        // Tight wall rejection: risk = 5 + 10 = 15 <= 21.6 -> accepted
        val ok = MicroSlEngine.computeRiskAndTargets(
            setup = MicroSlSetup.WALL_REJECTION,
            direction = -1,
            spot = 24_500.0,
            volUnit = 40.0,
            sigmaDay = 300.0,
            support = 24_350.0,
            resistance = 24_505.0,
            maxPain = 24_450.0,
            wallLevel = 24_505.0
        )
        assertNotNull(ok)
        assertEquals(15.0, ok!!.slPts, 0.05)
    }

    @Test
    fun `detects all four setups under their respective conditions`() {
        val base = MicroSlMarketInput(
            symbol = "NIFTY",
            spot = 24_500.0,
            vix = 13.5,
            atr5m = 30.0,
            sigmaDay = 250.0,
            support = 24_300.0,
            resistance = 24_510.0,
            maxPain = 24_500.0,
            pcr = 1.0,
            dte = 2.0
        )

        // A: Wall Rejection
        val detA = MicroSlEngine.detectSetup(
            LocalTime.of(10, 30), "NIFTY",
            base.copy(score = 10.0, oiFlow = -0.3),
            volUnit = 30.0
        )
        assertEquals(MicroSlSetup.WALL_REJECTION, detA?.setup)
        assertEquals(-1, detA?.direction)

        // B: Cheap IV Breakout
        val detB = MicroSlEngine.detectSetup(
            LocalTime.of(10, 30), "NIFTY",
            base.copy(score = 55.0, ivRvRatio = 0.85, ivRvVerdict = "CHEAP", weightedBreadth = 0.7, move15m = 18.0, resistance = 24_700.0),
            volUnit = 30.0
        )
        assertEquals(MicroSlSetup.CHEAP_IV_BREAKOUT, detB?.setup)
        assertEquals(1, detB?.direction)

        // C: Max Pain Reversal
        val detC = MicroSlEngine.detectSetup(
            LocalTime.of(14, 0), "NIFTY",
            base.copy(score = 50.0, dte = 0.5, maxPain = 24_400.0, pcr = 1.35, move15m = -12.0, resistance = 24_700.0),
            volUnit = 30.0
        )
        assertEquals(MicroSlSetup.MAX_PAIN_REVERSAL, detC?.setup)
        assertEquals(-1, detC?.direction)

        // D: Heatmap Divergence (supported indices with heavyweight baskets)
        val detD = MicroSlEngine.detectSetup(
            LocalTime.of(11, 0), "NIFTY",
            base.copy(score = 10.0, heatmapOk = true, heatmapModelMove = 45.0, move15m = 10.0, resistance = 24_700.0),
            volUnit = 30.0
        )
        assertEquals(MicroSlSetup.HEATMAP_DIVERGENCE, detD?.setup)
        assertEquals(1, detD?.direction)

        // SENSEX now supports Heatmap Divergence via its constituent heavyweight basket
        val sensexD = MicroSlEngine.detectSetup(
            LocalTime.of(11, 0), "SENSEX",
            base.copy(symbol = "SENSEX", score = 10.0, heatmapOk = true, heatmapModelMove = 45.0, move15m = 10.0, resistance = 24_700.0),
            volUnit = 30.0
        )
        assertEquals(MicroSlSetup.HEATMAP_DIVERGENCE, sensexD?.setup)

        // Single stocks have no constituent basket -> must NOT trigger Heatmap Divergence
        val stockD = MicroSlEngine.detectSetup(
            LocalTime.of(11, 0), "RELIANCE",
            base.copy(symbol = "RELIANCE", score = 10.0, heatmapOk = true, heatmapModelMove = 45.0, move15m = 10.0, resistance = 24_700.0),
            volUnit = 30.0
        )
        assertNull(stockD)
    }

    @Test
    fun `trailing engine progresses through BE, T1 50pct book, continuous trail, and T2 expansion`() {
        val entryInput = MicroSlMarketInput(
            symbol = "NIFTY",
            spot = 24_500.0,
            vix = 13.0,
            atr5m = 40.0, // base SL = 18.0
            sigmaDay = 250.0,
            support = 24_200.0,
            resistance = 24_900.0, // plenty of structural room
            maxPain = 24_500.0,
            ivRvRatio = 0.85,
            ivRvVerdict = "CHEAP",
            score = 60.0,
            weightedBreadth = 0.8,
            oiFlow = 0.6,
            move15m = 25.0,
            lotSize = 65
        )
        // Entry at 10:00 IST
        val r0 = MicroSlEngine.sync(emptyList(), entryInput, atIst(10, 0))
        assertEquals(1, r0.trades.size)
        val t0 = r0.trades.first()
        assertEquals(18.0, t0.slPts, 0.05)
        assertEquals(36.0, t0.t1Pts, 0.05)
        assertEquals(81.0, t0.initT2Pts, 0.05) // 4.5 * 18

        // Stage 1: +1.2R = +21.6 -> 24522 locks fee-aware BE (+0.15R = +2.7 -> 24502.7)
        val r1 = MicroSlEngine.sync(r0.trades, entryInput.copy(spot = 24_522.0, barHigh = 24_522.0, barLow = 24_510.0), atIst(10, 5))
        assertEquals(1, r1.trades.first().highestStage)
        assertEquals(24_502.7, r1.trades.first().activeSl, 0.05)

        // Stage 2: T1 (+2.0R = +36) -> 24538 books 50% and locks +1.0R (24518)
        val r2 = MicroSlEngine.sync(r1.trades, entryInput.copy(spot = 24_538.0, barHigh = 24_538.0, barLow = 24_525.0), atIst(10, 10))
        val t2 = r2.trades.first()
        assertTrue(t2.halfBooked)
        assertEquals(2, t2.highestStage)
        assertEquals(24_518.0, t2.activeSl, 0.05)

        // Stage 3 + Auto-Expanding T2: reach near 24581 with strong momentum -> expands +2R (+36) to 24617
        val r3 = MicroSlEngine.sync(
            r2.trades,
            entryInput.copy(spot = 24_578.0, barHigh = 24_578.0, barLow = 24_560.0, move15m = 20.0),
            atIst(10, 15)
        )
        val t3 = r3.trades.first()
        assertEquals(MicroSlTradeStatus.OPEN, t3.status)
        assertEquals(1, t3.targetExpansions)
        assertEquals(4, t3.highestStage)
        assertEquals(24_617.0, t3.activeT2, 0.1)
        // SL tightened to peak - 0.75 * slPts = 24578 - 13.5 = 24564.5
        assertEquals(24_564.5, t3.activeSl, 0.1)

        // Fade momentum at expanded T2 -> exits remaining 50% with 3 orders counted
        val r4 = MicroSlEngine.sync(
            r3.trades,
            entryInput.copy(spot = 24_618.0, barHigh = 24_618.0, barLow = 24_600.0, move15m = 2.0),
            atIst(10, 20)
        )
        val t4 = r4.trades.first()
        assertEquals(MicroSlTradeStatus.CLOSED, t4.status)
        assertEquals("TARGET_T2_HIT", t4.exitReason)
        assertEquals(3, t4.orders)
        assertTrue(t4.costsInr > 0.0)
    }

    @Test
    fun `time stop exits after 20 min when stage 1 never reached`() {
        val inp = MicroSlMarketInput(
            symbol = "NIFTY",
            spot = 24_500.0,
            vix = 13.0,
            atr5m = 40.0,
            sigmaDay = 250.0,
            support = 24_200.0,
            resistance = 24_900.0,
            ivRvRatio = 0.85,
            ivRvVerdict = "CHEAP",
            score = 60.0,
            weightedBreadth = 0.8,
            move15m = 20.0,
            lotSize = 65
        )
        val r0 = MicroSlEngine.sync(emptyList(), inp, atIst(10, 0))
        val r1 = MicroSlEngine.sync(r0.trades, inp.copy(spot = 24_505.0), atIst(10, 21))
        val closed = r1.trades.first()
        assertEquals(MicroSlTradeStatus.CLOSED, closed.status)
        assertEquals("TIME_EXIT_20M", closed.exitReason)
        assertEquals(2, closed.orders)
    }

    @Test
    fun `eod squareoff exits at 15_15 IST`() {
        val inp = MicroSlMarketInput(
            symbol = "NIFTY",
            spot = 24_500.0,
            vix = 13.0,
            atr5m = 40.0,
            sigmaDay = 250.0,
            support = 24_200.0,
            resistance = 24_900.0,
            ivRvRatio = 0.85,
            ivRvVerdict = "CHEAP",
            score = 60.0,
            weightedBreadth = 0.8,
            move15m = 20.0,
            lotSize = 65
        )
        val r0 = MicroSlEngine.sync(emptyList(), inp, atIst(14, 40))
        val r1 = MicroSlEngine.sync(r0.trades, inp.copy(spot = 24_510.0), atIst(15, 15))
        assertEquals(MicroSlTradeStatus.CLOSED, r1.trades.first().status)
        assertEquals("EOD_SQUAREOFF_1515", r1.trades.first().exitReason)
    }

    @Test
    fun `edge check computes 90 pct CI, kelly and monte carlo stats`() {
        val base = MicroSlTrade(
            tradeId = "T1", date = "2026-12-21", symbol = "NIFTY",
            setup = MicroSlSetup.CHEAP_IV_BREAKOUT, direction = 1,
            status = MicroSlTradeStatus.CLOSED, entryTime = "", lastCheckTime = "",
            entrySpot = 24500.0, volUnit = 30.0, volSource = "ATR5", sigmaDay = 250.0,
            slPts = 13.5, t1Pts = 27.0, initT2Pts = 60.75, peakSpot = 24550.0,
            activeSl = 24520.0, activeT2 = 24560.75, optType = "CE", strike = 24500,
            lotSize = 65, dteEntry = 2.0, ivEntry = 0.14, skewLocked = 0.0,
            priceSource = "BS_MODEL", entryOptPx = 150.0
        )
        val book = listOf(
            base.copy(tradeId = "1", netR = 2.8, netInr = 2500.0, highestStage = 4, targetExpansions = 1),
            base.copy(tradeId = "2", netR = -1.0, netInr = -900.0, highestStage = 0, targetExpansions = 0),
            base.copy(tradeId = "3", netR = 1.9, netInr = 1700.0, highestStage = 2, targetExpansions = 0),
            base.copy(tradeId = "4", netR = 3.2, netInr = 2900.0, highestStage = 4, targetExpansions = 2)
        )
        val rows = MicroSlEngine.computeEdgeCheckRows(book, replays = 500, seed = 7)
        val all = rows.first()
        assertEquals(4, all.closedCount)
        assertEquals(75.0, all.winRatePct, 0.1)
        assertTrue(all.kellyPct > 0.0)
        assertTrue(all.ci90HighR > all.ci90LowR)
        assertTrue(all.mcProbProfitPct > 50.0)
        assertEquals(3, all.totalExpansions)
    }
}
