package com.example.domain.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The arithmetic behind the setups dashboard.
 *
 * Kept out of the ViewModel on purpose: a dashboard is worth nothing if its numbers are wrong, and
 * numbers computed inside a Compose state holder cannot be checked without an Android runtime.
 */
class SetupBoardTest {

    private var seq = 0

    private fun setup(
        tier: SetupTier = SetupTier.SCALP,
        status: SetupStatus = SetupStatus.WAITING,
        resultR: Double = 0.0,
        armedAt: Long = 1_000L,
        closedAt: Long? = null,
        mae: Double = 0.0,
        direction: Int = 1
    ) = TrackedSetup(
        id = "s${seq++}",
        symbol = "RELIANCE",
        tier = tier,
        direction = direction,
        label = "BUY",
        trigger = 100.0,
        stop = 98.0,
        initialStop = 98.0,
        target1 = 104.0,
        target2 = 106.0,
        target3 = 108.0,
        status = status,
        armedAtMillis = armedAt,
        closedAtMillis = closedAt,
        resultR = resultR,
        mae = mae
    )

    // ------------------------------------------------------------------ ordering

    @Test
    fun `live trades lead, then the ones furthest up the ladder`() {
        val waiting = setup(status = SetupStatus.WAITING, armedAt = 9_000L)
        val active = setup(status = SetupStatus.ACTIVE, armedAt = 2_000L)
        val atT1 = setup(status = SetupStatus.AT_T1, armedAt = 3_000L)
        val atT2 = setup(status = SetupStatus.AT_T2, armedAt = 1_000L)

        val ordered = SetupBoard.openOrdered(listOf(waiting, active, atT1, atT2))

        // Money at risk first, and within that the furthest along — a list sorted by symbol would
        // bury the one position needing attention among forty that do not.
        assertEquals(listOf(atT2, atT1, active, waiting), ordered)
    }

    @Test
    fun `among equals the newest is first`() {
        val older = setup(status = SetupStatus.WAITING, armedAt = 1_000L)
        val newer = setup(status = SetupStatus.WAITING, armedAt = 5_000L)
        assertEquals(listOf(newer, older), SetupBoard.openOrdered(listOf(older, newer)))
    }

    @Test
    fun `the journal reads newest-closed first`() {
        val first = setup(status = SetupStatus.WIN, closedAt = 100L)
        val last = setup(status = SetupStatus.LOSS, closedAt = 900L)
        assertEquals(listOf(last, first), SetupBoard.journalOrdered(listOf(first, last)))
    }

    @Test
    fun `ordering an empty board is not a special case`() {
        assertEquals(emptyList<TrackedSetup>(), SetupBoard.openOrdered(emptyList()))
        assertEquals(emptyList<TrackedSetup>(), SetupBoard.journalOrdered(emptyList()))
    }

    // ------------------------------------------------------------------ per-tier record

    @Test
    fun `a tier reports expectancy as well as hit rate, because either alone misleads`() {
        // Four wins of +0.5R and one loss of -3R: an 80% hit rate that loses money. This is the
        // specific failure mode a three-target ladder is prone to, and a hit rate alone hides it.
        val closed = listOf(
            setup(status = SetupStatus.STOPPED_AT_COST, resultR = 0.5, closedAt = 1L),
            setup(status = SetupStatus.STOPPED_AT_COST, resultR = 0.5, closedAt = 2L),
            setup(status = SetupStatus.STOPPED_AT_COST, resultR = 0.5, closedAt = 3L),
            setup(status = SetupStatus.STOPPED_AT_COST, resultR = 0.5, closedAt = 4L),
            setup(status = SetupStatus.LOSS, resultR = -3.0, closedAt = 5L)
        )

        val row = SetupBoard.tierRows(open = emptyList(), closed = closed)
            .single { it.tier == SetupTier.SCALP }

        assertEquals(80, row.hitRatePercent)
        assertEquals(-0.2, row.expectancyR!!, 1e-9)
        assertTrue("the hit rate flatters it", row.hitRatePercent!! > 50)
        assertTrue("expectancy tells the truth", row.expectancyR!! < 0.0)
        assertEquals(-1.0, row.tally.netR, 1e-9)
    }

    @Test
    fun `every tier gets a row even with nothing to show`() {
        val rows = SetupBoard.tierRows(emptyList(), emptyList())
        assertEquals(SetupTier.ordered, rows.map { it.tier })
        assertTrue(rows.all { it.expectancyR == null && it.hitRatePercent == null })
        assertTrue(rows.all { it.tally.triggered == 0 && it.openCount == 0 })
    }

    @Test
    fun `untriggered setups never count toward a tier's record`() {
        // Expired and cancelled setups were never trades. Counting them would let a quiet day of
        // cancellations drag a tier's expectancy toward zero and read as poor performance.
        val closed = listOf(
            setup(status = SetupStatus.EXPIRED, closedAt = 1L),
            setup(status = SetupStatus.CANCELLED, closedAt = 2L),
            setup(status = SetupStatus.WIN, resultR = 2.75, closedAt = 3L)
        )
        val row = SetupBoard.tierRows(emptyList(), closed).single { it.tier == SetupTier.SCALP }

        assertEquals(1, row.tally.triggered)
        assertEquals(2.75, row.expectancyR!!, 1e-9)
        assertEquals(100, row.hitRatePercent)
    }

    @Test
    fun `open counts are reported per tier`() {
        val open = listOf(
            setup(tier = SetupTier.SCALP, status = SetupStatus.ACTIVE),
            setup(tier = SetupTier.SCALP, status = SetupStatus.WAITING),
            setup(tier = SetupTier.SWING, status = SetupStatus.WAITING)
        )
        val rows = SetupBoard.tierRows(open, emptyList())
        assertEquals(2, rows.single { it.tier == SetupTier.SCALP }.openCount)
        assertEquals(1, rows.single { it.tier == SetupTier.SWING }.openCount)
        assertEquals(0, rows.single { it.tier == SetupTier.TRADE }.openCount)
    }

    // ------------------------------------------------------------------ headline

    @Test
    fun `the summary separates what is open from what is actually at risk`() {
        val open = listOf(
            setup(status = SetupStatus.WAITING),
            setup(status = SetupStatus.ACTIVE, mae = -0.4),
            setup(status = SetupStatus.AT_T1, mae = -1.8)
        )
        val closed = listOf(
            setup(status = SetupStatus.WIN, resultR = 2.0, closedAt = 1L),
            setup(status = SetupStatus.LOSS, resultR = -1.0, closedAt = 2L)
        )

        val summary = SetupBoard.summary(open, closed)

        assertEquals(3, summary.openCount)
        // A waiting setup has nothing at risk; conflating the two overstates exposure by half here.
        assertEquals(2, summary.liveCount)
        assertEquals(0.5, summary.expectancyR!!, 1e-9)
        assertEquals(1.0, summary.tally.netR, 1e-9)
        // Taken from the excursion record, not the current price: a trade back at break-even having
        // been nearly two R underwater is not the same risk as one that never moved.
        assertEquals(-1.8, summary.worstOpenDrawdownR!!, 1e-9)
    }

    @Test
    fun `nothing live means no drawdown figure rather than a reassuring zero`() {
        val summary = SetupBoard.summary(listOf(setup(status = SetupStatus.WAITING)), emptyList())
        assertEquals(1, summary.openCount)
        assertEquals(0, summary.liveCount)
        assertNull(summary.worstOpenDrawdownR)
        assertNull(summary.expectancyR)
    }

    // ------------------------------------------------------------------ chain scores

    @Test
    fun `scores sort by conviction, so a strong bearish read is not buried`() {
        // Sorting by the signed score would push every bearish read to the bottom, which is the
        // opposite of useful: a -80 is as actionable as a +80.
        val scores = listOf("a" to 30, "b" to -80, "c" to 5, "d" to 62)
        val ordered = SetupBoard.byConviction(scores) { it.second }
        assertEquals(listOf("b", "d", "a", "c"), ordered.map { it.first })
    }

    // ------------------------------------------------------------------ day filter

    @Test
    fun `a day's closed setups exclude anything still open`() {
        val closedToday = setup(status = SetupStatus.WIN, resultR = 1.0, closedAt = 5_000L)
        val closedYesterday = setup(status = SetupStatus.LOSS, resultR = -1.0, closedAt = 1_000L)
        val stillOpen = setup(status = SetupStatus.ACTIVE)

        val dates = { millis: Long -> if (millis >= 5_000L) "2026-11-18" else "2026-11-17" }
        val today = SetupBoard.closedOn(listOf(closedToday, closedYesterday, stillOpen), "2026-11-18", dates)

        assertEquals(listOf(closedToday), today)
    }
}
