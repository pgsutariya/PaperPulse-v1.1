package com.example.domain.score

import com.example.domain.model.MarketSegment
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The setup tracker's state machine.
 *
 * Every price scenario here is a *range* between two runs, not a tick stream, because that is all a
 * five-minute poll ever gets. The tests therefore pin down the one judgement that matters most: when
 * the order of moves inside an interval is unknown, the tracker must resolve it against the trade.
 */
class SetupTrackerTest {

    private val ist: ZoneId = ZoneId.of("Asia/Kolkata")
    private val nse: SessionTimes = SessionTimes.forSegment(MarketSegment.NSE)

    private fun at(hour: Int, minute: Int, day: Int = 18): Long =
        ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, ist).toInstant().toEpochMilli()

    /** A long proposal: entry 100, stop 98 (one R is two points), then 2R, 3R and 4R. */
    private fun longProposal(
        direction: Int = 1,
        entryType: EntryType = EntryType.STOP,
        confirmPoints: Double = 0.0,
        lean: Int = direction
    ) = SetupTracker.Proposal(
        direction = direction,
        label = if (direction > 0) "BUY COB 5m" else "SELL COB 5m",
        trigger = 100.0,
        stop = if (direction > 0) 98.0 else 102.0,
        target1 = if (direction > 0) 104.0 else 96.0,
        target2 = if (direction > 0) 106.0 else 94.0,
        target3 = if (direction > 0) 108.0 else 92.0,
        entryType = entryType,
        confirmPoints = confirmPoints,
        lean = lean
    )

    private fun bar(high: Double, low: Double, spot: Double = (high + low) / 2, gapOpen: Double? = null) =
        SetupTracker.PriceInterval(high = high, low = low, spot = spot, gapOpen = gapOpen)

    private fun run(
        state: SetupTracker.SymbolState,
        millis: Long,
        interval: SetupTracker.PriceInterval,
        vararg proposals: Pair<SetupTier, SetupTracker.Proposal?>
    ): SetupTracker.Update = SetupTracker.update(
        state = state,
        nowMillis = millis,
        zone = ist,
        times = nse,
        interval = interval,
        proposals = proposals.toMap()
    )

    private fun fresh(symbol: String = "RELIANCE") = SetupTracker.SymbolState(symbol)

    /** Arms a scalp at 10:00 and returns the state holding it. */
    private fun armedScalp(): SetupTracker.SymbolState {
        val update = run(fresh(), at(10, 0), bar(99.6, 99.4), SetupTier.SCALP to longProposal())
        val open = update.state.tier(SetupTier.SCALP).open
        assertNotNull("the scalp should have armed on its first run", open)
        assertEquals(SetupStatus.WAITING, open!!.status)
        return update.state
    }

    // ------------------------------------------------------------------ arming

    @Test
    fun `a scalp arms on its first run but a trade must hold for two runs and five minutes`() {
        val scalp = run(fresh(), at(10, 0), bar(99.6, 99.4), SetupTier.SCALP to longProposal())
        assertNotNull(scalp.state.tier(SetupTier.SCALP).open)

        var state = fresh()
        state = run(state, at(10, 0), bar(99.6, 99.4), SetupTier.TRADE to longProposal()).state
        assertNull("one run is not confirmation", state.tier(SetupTier.TRADE).open)

        // Two runs but only two minutes apart: the clock has to agree as well, so a flurry of manual
        // refreshes cannot stand in for the signal actually holding.
        state = run(state, at(10, 2), bar(99.6, 99.4), SetupTier.TRADE to longProposal()).state
        assertNull("two runs inside five minutes is still not confirmation", state.tier(SetupTier.TRADE).open)

        state = run(state, at(10, 6), bar(99.6, 99.4), SetupTier.TRADE to longProposal()).state
        assertNotNull("held for two runs and six minutes", state.tier(SetupTier.TRADE).open)
    }

    @Test
    fun `a direction change restarts the confirmation count`() {
        var state = fresh()
        state = run(state, at(10, 0), bar(99.6, 99.4), SetupTier.TRADE to longProposal()).state
        state = run(state, at(10, 6), bar(99.6, 99.4), SetupTier.TRADE to longProposal(direction = -1)).state
        assertNull("the flip starts again from one run", state.tier(SetupTier.TRADE).open)
        assertEquals(-1, state.tier(SetupTier.TRADE).streakDirection)
        assertEquals(1, state.tier(SetupTier.TRADE).streakRuns)
    }

    @Test
    fun `nothing arms after the tier's cutoff`() {
        // A scalp may not be armed in the last 45 minutes of the session: 14:45 against a 15:30 close.
        val late = run(fresh(), at(14, 46), bar(99.6, 99.4), SetupTier.SCALP to longProposal())
        assertNull(late.state.tier(SetupTier.SCALP).open)

        val inTime = run(fresh(), at(14, 44), bar(99.6, 99.4), SetupTier.SCALP to longProposal())
        assertNotNull(inTime.state.tier(SetupTier.SCALP).open)
    }

    // ------------------------------------------------------------------ the ladder

    @Test
    fun `a run through every target books the whole ladder and wins`() {
        val update = run(armedScalp(), at(10, 5), bar(high = 108.5, low = 99.5), SetupTier.SCALP to longProposal())

        val closed = update.closed.single()
        assertEquals(SetupStatus.WIN, closed.status)
        assertEquals(108.0, closed.exitPrice!!, 1e-9)
        // Half at T1 (2R), a quarter at T2 (3R), a quarter at T3 (4R).
        assertEquals(0.5 * 2.0 + 0.25 * 3.0 + 0.25 * 4.0, closed.resultR, 1e-9)
        assertEquals(2.75, closed.resultR, 1e-9)
        assertNotNull(closed.t1AtMillis)
        assertNotNull(closed.t2AtMillis)
        assertTrue(update.events.any { it is SetupTracker.Event.Triggered })
        assertEquals(
            listOf(1, 2),
            update.events.filterIsInstance<SetupTracker.Event.TargetBooked>().map { it.target }
        )
    }

    @Test
    fun `T1 trails the stop 0_5R behind the best price instead of sitting at entry`() {
        var state = armedScalp()
        // Entry 100, stop 98 (1R = 2, 0.5R = 1), T1 104. High reaches 104.5 -> trail stop = 104.5 - 1.0 = 103.5.
        state = run(state, at(10, 5), bar(high = 104.5, low = 99.5), SetupTier.SCALP to longProposal()).state

        val open = state.tier(SetupTier.SCALP).open!!
        assertEquals(SetupStatus.AT_T1, open.status)
        assertEquals("the stop trails 0.5R behind the 104.5 high", 103.5, open.stop, 1e-9)

        val update = run(state, at(10, 10), bar(high = 104.0, low = 103.0), SetupTier.SCALP to longProposal())
        val closed = update.closed.single()
        assertEquals(SetupStatus.STOPPED_AT_COST, closed.status)
        assertEquals(103.5, closed.exitPrice!!, 1e-9)
        // Half booked at T1 (+2.0R), remainder exited on 0.5R trail at 103.5 (+1.75R) -> 1.875 rounded to 1.88R.
        assertEquals(1.88, closed.resultR, 1e-9)
        assertTrue(SetupTracker.headline(closed).contains("0.5R trail"))
    }

    @Test
    fun `T2 keeps trailing 0_5R behind the best price while T3 stays the final target`() {
        var state = armedScalp()
        // High reaches 106.5 (past T2=106, below T3=108) -> trail stop = 106.5 - 1.0 = 105.5 (tighter than T1=104).
        state = run(state, at(10, 5), bar(high = 106.5, low = 99.5), SetupTier.SCALP to longProposal()).state

        val open = state.tier(SetupTier.SCALP).open!!
        assertEquals(SetupStatus.AT_T2, open.status)
        assertEquals("the stop trails 0.5R behind 106.5", 105.5, open.stop, 1e-9)

        // Pullback hits the 105.5 trailing stop -> locks more profit than sitting at T1 (104.0).
        val update = run(state, at(10, 10), bar(high = 107.0, low = 103.5), SetupTier.SCALP to longProposal())
        val closed = update.closed.single()
        assertEquals(SetupStatus.STOPPED_AT_T1, closed.status)
        assertEquals(105.5, closed.exitPrice!!, 1e-9)
        // 0.5*2.0 + 0.25*3.0 + 0.25*2.75 = 2.4375 -> 2.44R.
        assertEquals(2.44, closed.resultR, 1e-9)
        assertTrue(SetupTracker.headline(closed).contains("0.5R trail"))
    }

    @Test
    fun `all tiers trail 0_5R behind best price after T1, never loosen, and keep T2 and T3 as targets`() {
        val base = longProposal()
        for (tier in SetupTier.ordered) {
            // Confirm/arm across every tier including TRADE/INTRADAY/SNIPER/SWING/HERO_ZERO.
            val proposal = if (tier == SetupTier.HERO_ZERO) base.copy(expiryDay = true) else base
            var state = fresh("NIFTY-${tier.name}")
            state = run(state, at(10, 0), bar(99.6, 99.4), tier to proposal).state
            if (state.tier(tier).open == null) {
                state = run(state, at(10, 6), bar(99.6, 99.4), tier to proposal).state
            }
            assertNotNull("Tier $tier should be armed", state.tier(tier).open)

            // Trigger + hit T1 (high 104.4 -> trail stop = 103.4).
            state = run(state, at(10, 10), bar(high = 104.4, low = 99.8), tier to proposal).state
            var open = state.tier(tier).open!!
            assertEquals("Tier $tier should be AT_T1", SetupStatus.AT_T1, open.status)
            assertEquals("Tier $tier initial post-T1 trail", 103.4, open.stop, 1e-9)

            // Higher high 105.6 before T2 -> trail tightens to 104.6.
            state = run(state, at(10, 14), bar(high = 105.6, low = 104.0), tier to proposal).state
            open = state.tier(tier).open!!
            assertEquals(SetupStatus.AT_T1, open.status)
            assertEquals("Tier $tier trail advances with best price", 104.6, open.stop, 1e-9)

            // Shallow pullback (high 105.2, low 104.8) -> trail must NEVER loosen.
            state = run(state, at(10, 18), bar(high = 105.2, low = 104.8), tier to proposal).state
            open = state.tier(tier).open!!
            assertEquals("Tier $tier trail never loosens", 104.6, open.stop, 1e-9)

            // Hits T2 (high 107.2, low 105.0) -> status AT_T2, trail = 106.2; T3 (108.0) still target.
            state = run(state, at(10, 22), bar(high = 107.2, low = 105.0), tier to proposal).state
            open = state.tier(tier).open!!
            assertEquals("Tier $tier books T2", SetupStatus.AT_T2, open.status)
            assertEquals("Tier $tier trail advances past T2", 106.2, open.stop, 1e-9)

            // Hits T3 (108.0) -> WIN!
            val winUpdate = run(state, at(10, 26), bar(high = 108.4, low = 106.8), tier to proposal)
            val closed = winUpdate.closed.single()
            assertEquals("Tier $tier wins at T3", SetupStatus.WIN, closed.status)
            assertEquals(108.0, closed.exitPrice!!, 1e-9)
            assertEquals(2.75, closed.resultR, 1e-9)
        }
    }

    @Test
    fun `short trades trail 0_5R above best low after T1 and keep entry floor for tight T1`() {
        // Short: entry 100, stop 102 (1R = 2, 0.5R = 1), T1 96, T2 94, T3 92.
        var state = run(fresh(), at(10, 0), bar(100.4, 100.2), SetupTier.SCALP to longProposal(direction = -1)).state
        state = run(state, at(10, 5), bar(high = 100.2, low = 95.4), SetupTier.SCALP to longProposal(direction = -1)).state
        var open = state.tier(SetupTier.SCALP).open!!
        assertEquals(SetupStatus.AT_T1, open.status)
        assertEquals("short trail sits 0.5R above 95.4 low", 96.4, open.stop, 1e-9)

        // Drops further to 94.6 (below T1, above T2) -> stop tightens to 95.6.
        state = run(state, at(10, 10), bar(high = 96.0, low = 94.6), SetupTier.SCALP to longProposal(direction = -1)).state
        open = state.tier(SetupTier.SCALP).open!!
        assertEquals(95.6, open.stop, 1e-9)

        // Bounce hits 95.6 trailing stop -> exits with positive remainder profit.
        val closed = run(state, at(10, 15), bar(high = 96.2, low = 95.0), SetupTier.SCALP to longProposal(direction = -1))
            .closed.single()
        assertEquals(SetupStatus.STOPPED_AT_COST, closed.status)
        assertEquals(95.6, closed.exitPrice!!, 1e-9)
        // rAt(T1=96)=2.0, rAt(95.6)=2.2 -> 0.5*2.0 + 0.5*2.2 = 2.10R.
        assertEquals(2.1, closed.resultR, 1e-9)

        // Tight T1 (< 0.5R from entry): stop must still floor at entry (100.0) rather than sitting behind entry.
        val tight = SetupTracker.Proposal(
            direction = 1,
            label = "BUY tight T1",
            trigger = 100.0,
            stop = 96.0,   // 1R = 4, 0.5R = 2
            target1 = 101.0, // only +0.25R
            target2 = 104.0,
            target3 = 108.0
        )
        var tightState = run(fresh("TIGHT"), at(10, 0), bar(99.6, 99.4), SetupTier.SCALP to tight).state
        tightState = run(tightState, at(10, 5), bar(high = 101.2, low = 99.8), SetupTier.SCALP to tight).state
        val tightOpen = tightState.tier(SetupTier.SCALP).open!!
        assertEquals(SetupStatus.AT_T1, tightOpen.status)
        assertEquals("tight T1 still floors stop at entry", 100.0, tightOpen.stop, 1e-9)
    }

    // ------------------------------------------------------------------ ambiguous intervals

    @Test
    fun `a trigger and a stop in the same interval is recorded as the loss`() {
        // The poll only knows price covered 97.5 to 101. It cannot know which came first, so the
        // tracker must not credit the trade with the order that happened to suit it.
        val update = run(armedScalp(), at(10, 5), bar(high = 101.0, low = 97.5), SetupTier.SCALP to longProposal())

        val closed = update.closed.single()
        assertEquals(SetupStatus.LOSS, closed.status)
        assertEquals(98.0, closed.exitPrice!!, 1e-9)
        assertEquals(-1.0, closed.resultR, 1e-9)
        assertTrue("the worst case must be stated in the record", closed.note.contains("worst case"))
    }

    @Test
    fun `a stop reached before the trigger never becomes a trade at all`() {
        val update = run(armedScalp(), at(10, 5), bar(high = 99.9, low = 97.0), SetupTier.SCALP to longProposal())

        val closed = update.closed.single()
        assertEquals(SetupStatus.INVALIDATED, closed.status)
        assertEquals("an entry that never filled has no result", 0.0, closed.resultR, 1e-9)
        assertTrue(closed.status.isTriggered.not())
    }

    @Test
    fun `an overnight gap through the stop fills at the open, not at the stop`() {
        // A swing may be held across sessions, so it is the tier that can actually gap.
        var state = fresh()
        state = run(state, at(15, 20), bar(99.6, 99.4), SetupTier.SWING to longProposal()).state
        assertNotNull(state.tier(SetupTier.SWING).open)

        // Day one: triggered and holding.
        state = run(state, at(15, 25), bar(high = 101.0, low = 99.8), SetupTier.SWING to longProposal()).state
        assertEquals(SetupStatus.ACTIVE, state.tier(SetupTier.SWING).open!!.status)

        // Day two opens at 95, five points under the 98 stop.
        val update = run(
            state,
            at(9, 20, day = 19),
            bar(high = 96.0, low = 94.0, spot = 95.5, gapOpen = 95.0),
            SetupTier.SWING to longProposal()
        )
        val closed = update.closed.single()
        assertEquals(SetupStatus.LOSS, closed.status)
        assertEquals("the gap filled at the open", 95.0, closed.exitPrice!!, 1e-9)
        // Recording this as exactly -1R would understate the loss by a factor of two and a half.
        assertEquals(-2.5, closed.resultR, 1e-9)
    }

    // ------------------------------------------------------------------ the break-even move

    @Test
    fun `a trade that reaches half an R moves its stop to cost on the next run`() {
        var state = fresh()
        state = run(state, at(10, 0), bar(99.6, 99.4), SetupTier.TRADE to longProposal()).state
        state = run(state, at(10, 6), bar(99.6, 99.4), SetupTier.TRADE to longProposal()).state
        assertNotNull(state.tier(SetupTier.TRADE).open)

        // Triggers. The excursion is not credited on the triggering run: the order of moves inside
        // that interval is unknown, so the stop cannot be moved on the strength of it.
        state = run(state, at(10, 10), bar(high = 101.5, low = 99.5), SetupTier.TRADE to longProposal()).state
        var open = state.tier(SetupTier.TRADE).open!!
        assertEquals(SetupStatus.ACTIVE, open.status)
        assertEquals(0.0, open.mfe, 1e-9)
        assertEquals("the stop has not moved yet", 98.0, open.stop, 1e-9)

        // A later run reaches +0.6R, which is past the half-R threshold.
        val moved = run(state, at(10, 15), bar(high = 101.2, low = 100.8), SetupTier.TRADE to longProposal())
        open = moved.state.tier(SetupTier.TRADE).open!!
        assertEquals(0.6, open.mfe, 1e-9)
        assertEquals(100.0, open.stop, 1e-9)
        assertNotNull(open.breakEvenAtMillis)
        assertTrue(moved.events.any { it is SetupTracker.Event.StopToCost })

        // Coming back now costs nothing instead of a full R.
        val update = run(moved.state, at(10, 20), bar(high = 100.5, low = 99.9), SetupTier.TRADE to longProposal())
        val closed = update.closed.single()
        assertEquals(SetupStatus.STOPPED_AT_COST, closed.status)
        assertEquals(0.0, closed.resultR, 1e-9)
    }

    @Test
    fun `a swing that moves 50 percent toward T1 moves its stop to cost and exits at breakeven`() {
        // Typical Data Dash Swing geometry: entry 24500, stop 24350 (1R = 150), T1 24640 (0.93R).
        // 50% progress to T1 is 24570 (+0.47R).
        val swingProposal = SetupTracker.Proposal(
            direction = 1,
            label = "BUY F&O cycle swing · 3d DTE",
            trigger = 24_500.0,
            stop = 24_350.0,
            target1 = 24_640.0,
            target2 = 24_745.0,
            target3 = 24_850.0,
            entryType = EntryType.LIMIT
        )
        var state = fresh("CHAIN:NIFTY")
        state = run(state, at(15, 20), bar(24_560.0, 24_540.0), SetupTier.SWING to swingProposal).state
        assertEquals(SetupStatus.WAITING, state.tier(SetupTier.SWING).open!!.status)

        // Next session: pulls back to limit entry 24500 and fills.
        state = run(state, at(9, 20, day = 19), bar(24_550.0, 24_490.0), SetupTier.SWING to swingProposal).state
        var open = state.tier(SetupTier.SWING).open!!
        assertEquals(SetupStatus.ACTIVE, open.status)
        assertEquals(24_350.0, open.stop, 1e-9)

        // Moves 40% toward T1 (24556) — not yet 50%, stop remains at original SL.
        state = run(state, at(9, 30, day = 19), bar(24_556.0, 24_510.0), SetupTier.SWING to swingProposal).state
        open = state.tier(SetupTier.SWING).open!!
        assertEquals(24_350.0, open.stop, 1e-9)
        assertNull(open.breakEvenAtMillis)

        // Moves 50% toward T1 (24570) — stop immediately shifts cost-to-cost (24500).
        val moved = run(state, at(9, 40, day = 19), bar(24_570.0, 24_540.0), SetupTier.SWING to swingProposal)
        open = moved.state.tier(SetupTier.SWING).open!!
        assertEquals(24_500.0, open.stop, 1e-9)
        assertNotNull(open.breakEvenAtMillis)
        assertTrue(moved.events.any { it is SetupTracker.Event.StopToCost })

        // Pulls back to entry on the next poll -> closed at cost (0.0R), avoiding a -1R loss.
        val closedUpdate = run(moved.state, at(10, 0, day = 19), bar(24_520.0, 24_480.0), SetupTier.SWING to swingProposal)
        val closed = closedUpdate.closed.single()
        assertEquals(SetupStatus.STOPPED_AT_COST, closed.status)
        assertEquals(24_500.0, closed.exitPrice!!, 1e-9)
        assertEquals(0.0, closed.resultR, 1e-9)
    }

    @Test
    fun `a data dash trade with T1 under 1R moves its stop to cost once it moves 50 percent toward T1`() {
        // Short Data Dash Trade: entry 50000, stop 50200 (1R = 200), T1 49840 (0.80R).
        // 50% progress to T1 is 49920 (+0.40R).
        val tradeProposal = SetupTracker.Proposal(
            direction = -1,
            label = "SELL chain pullback · target 49600",
            trigger = 50_000.0,
            stop = 50_200.0,
            target1 = 49_840.0,
            target2 = 49_720.0,
            target3 = 49_600.0,
            entryType = EntryType.LIMIT
        )
        var state = fresh("CHAIN:BANKNIFTY")
        state = run(state, at(10, 0), bar(49_950.0, 49_930.0), SetupTier.TRADE to tradeProposal).state
        state = run(state, at(10, 6), bar(49_950.0, 49_930.0), SetupTier.TRADE to tradeProposal).state
        assertEquals(SetupStatus.WAITING, state.tier(SetupTier.TRADE).open!!.status)

        // Limit entry fills at 50000.
        state = run(state, at(10, 10), bar(50_010.0, 49_940.0), SetupTier.TRADE to tradeProposal).state
        assertEquals(SetupStatus.ACTIVE, state.tier(SetupTier.TRADE).open!!.status)

        // Drops to 49920 (50% of entry-to-T1 distance, +0.40R) -> SL moves to cost (50000).
        val moved = run(state, at(10, 15), bar(49_980.0, 49_920.0), SetupTier.TRADE to tradeProposal)
        val open = moved.state.tier(SetupTier.TRADE).open!!
        assertEquals(50_000.0, open.stop, 1e-9)
        assertNotNull(open.breakEvenAtMillis)
        assertTrue(moved.events.any { it is SetupTracker.Event.StopToCost })
    }

    @Test
    fun `the excursion record keeps both the best and the worst of a trade`() {
        var state = armedScalp()
        state = run(state, at(10, 5), bar(high = 101.0, low = 99.5), SetupTier.SCALP to longProposal()).state
        state = run(state, at(10, 10), bar(high = 103.0, low = 98.5), SetupTier.SCALP to longProposal()).state

        val open = state.tier(SetupTier.SCALP).open!!
        assertEquals("best excursion was 103, one and a half R up", 1.5, open.mfe, 1e-9)
        assertEquals("worst was 98.5, three quarters of an R down", -0.75, open.mae, 1e-9)
        assertEquals("yet the trade is still open", SetupStatus.ACTIVE, open.status)
    }

    // ------------------------------------------------------------------ cancel and expire

    @Test
    fun `a fading bias cancels a waiting setup, but only after it has really faded`() {
        var state = armedScalp()

        // One quiet run is not a fade.
        state = run(state, at(10, 5), bar(99.6, 99.4), SetupTier.SCALP to null).state
        assertNotNull("one neutral run must not cancel", state.tier(SetupTier.SCALP).open)

        // A second, five minutes later, is.
        val update = run(state, at(10, 11), bar(99.6, 99.4), SetupTier.SCALP to null)
        val closed = update.closed.single()
        assertEquals(SetupStatus.CANCELLED, closed.status)
        assertTrue(closed.note.contains("neutral"))
    }

    @Test
    fun `a softer lean in the same direction is not a fade`() {
        var state = armedScalp()
        // The signal has stopped calling for an entry but still leans long.
        state = run(state, at(10, 5), bar(99.6, 99.4), SetupTier.SCALP to null).state
        state = run(
            state, at(10, 11), bar(99.6, 99.4),
            SetupTier.SCALP to longProposal(direction = 0, lean = 1)
        ).state
        assertNotNull("a surviving lean keeps the setup alive", state.tier(SetupTier.SCALP).open)
        assertEquals(0, state.tier(SetupTier.SCALP).fadeRuns)
    }

    @Test
    fun `an opposite signal cancels a waiting setup at once`() {
        val update = run(
            armedScalp(), at(10, 5), bar(99.6, 99.4),
            SetupTier.SCALP to longProposal(direction = -1)
        )
        val closed = update.closed.single()
        assertEquals(SetupStatus.CANCELLED, closed.status)
        assertEquals("opposite signal", closed.note)
    }

    @Test
    fun `a sniper holds through a fade but not through a flip`() {
        val sniper = SetupTracker.Proposal(
            direction = 1,
            label = "BUY level",
            trigger = 100.0,
            stop = 95.0,
            target1 = 110.0,
            target2 = 115.0,
            target3 = 120.0,
            entryType = EntryType.CONFIRMED,
            confirmPoints = 5.0
        )
        var state = run(fresh(), at(10, 0), bar(101.0, 100.6), SetupTier.SNIPER to sniper).state
        assertNotNull(state.tier(SetupTier.SNIPER).open)

        // A sniper is a level, not a lean: two neutral runs do not take it off the board.
        state = run(state, at(10, 5), bar(101.0, 100.6), SetupTier.SNIPER to null).state
        state = run(state, at(10, 11), bar(101.0, 100.6), SetupTier.SNIPER to null).state
        assertNotNull("the level is still the level", state.tier(SetupTier.SNIPER).open)

        val flipped = run(
            state, at(10, 16), bar(101.0, 100.6),
            SetupTier.SNIPER to sniper.copy(direction = -1, lean = -1)
        )
        assertEquals(SetupStatus.CANCELLED, flipped.closed.single().status)
        // And it may not arm the other way on the very next run.
        assertNotNull(flipped.state.tier(SetupTier.SNIPER).cooldownUntilMillis)
    }

    @Test
    fun `a scalp that has not triggered in fifteen minutes expires`() {
        var state = armedScalp()
        state = run(state, at(10, 10), bar(99.6, 99.4), SetupTier.SCALP to longProposal()).state
        assertNotNull("ten minutes is still inside the window", state.tier(SetupTier.SCALP).open)

        val update = run(state, at(10, 16), bar(99.6, 99.4), SetupTier.SCALP to null)
        val closed = update.closed.single()
        assertEquals(SetupStatus.EXPIRED, closed.status)
        assertTrue(closed.note.contains("15 min"))
    }

    @Test
    fun `a waiting setup does not survive into the next session`() {
        val state = armedScalp()
        val update = run(state, at(9, 20, day = 19), bar(99.6, 99.4), SetupTier.SCALP to null)
        assertEquals(SetupStatus.EXPIRED, update.closed.single().status)
    }

    @Test
    fun `a cooldown keeps the tier idle after a trade closes`() {
        // Wins and losses alike: re-arming into the move that just stopped you out is the mistake.
        val closedOut = run(armedScalp(), at(10, 5), bar(high = 101.0, low = 97.5), SetupTier.SCALP to null)
        assertEquals(SetupStatus.LOSS, closedOut.closed.single().status)

        val cooldown = closedOut.state.tier(SetupTier.SCALP).cooldownUntilMillis
        assertNotNull(cooldown)
        assertEquals(at(10, 15), cooldown!!)

        var state = closedOut.state
        state = run(state, at(10, 10), bar(99.6, 99.4), SetupTier.SCALP to longProposal()).state
        assertNull("still cooling off", state.tier(SetupTier.SCALP).open)

        state = run(state, at(10, 16), bar(99.6, 99.4), SetupTier.SCALP to longProposal()).state
        assertNotNull("free to arm again", state.tier(SetupTier.SCALP).open)
    }

    @Test
    fun `an expired setup carries no cooldown, because nothing was risked`() {
        val expired = run(armedScalp(), at(10, 16), bar(99.6, 99.4), SetupTier.SCALP to null)
        assertEquals(SetupStatus.EXPIRED, expired.closed.single().status)
        assertNull(expired.state.tier(SetupTier.SCALP).cooldownUntilMillis)
    }

    @Test
    fun `an opposite signal mid-trade warns once and leaves the levels alone`() {
        var state = armedScalp()
        state = run(state, at(10, 5), bar(high = 101.0, low = 99.5), SetupTier.SCALP to longProposal()).state

        val warned = run(
            state, at(10, 10), bar(high = 100.5, low = 99.8),
            SetupTier.SCALP to longProposal(direction = -1)
        )
        val open = warned.state.tier(SetupTier.SCALP).open!!
        assertEquals("the trade stays open on its own stop", SetupStatus.ACTIVE, open.status)
        assertEquals(98.0, open.stop, 1e-9)
        assertNotNull(open.opposingSignalNote)
        assertEquals(1, warned.events.count { it is SetupTracker.Event.OpposingSignal })

        // Not again on the next run: one warning is information, a stream of them is noise.
        val again = run(
            warned.state, at(10, 15), bar(high = 100.4, low = 99.9),
            SetupTier.SCALP to longProposal(direction = -1)
        )
        assertEquals(0, again.events.count { it is SetupTracker.Event.OpposingSignal })
    }

    // ------------------------------------------------------------------ shorts

    @Test
    fun `a short runs the same ladder in the other direction`() {
        var state = run(fresh(), at(10, 0), bar(100.4, 100.2), SetupTier.SCALP to longProposal(direction = -1)).state
        val open = state.tier(SetupTier.SCALP).open!!
        assertEquals(-1, open.direction)
        assertEquals(102.0, open.stop, 1e-9)

        val update = run(
            state, at(10, 5), bar(high = 100.5, low = 91.5),
            SetupTier.SCALP to longProposal(direction = -1)
        )
        val closed = update.closed.single()
        assertEquals(SetupStatus.WIN, closed.status)
        assertEquals(92.0, closed.exitPrice!!, 1e-9)
        assertEquals(2.75, closed.resultR, 1e-9)
    }

    @Test
    fun `a short stopped out loses exactly one R`() {
        var state = run(fresh(), at(10, 0), bar(100.4, 100.2), SetupTier.SCALP to longProposal(direction = -1)).state
        state = run(
            state, at(10, 5), bar(high = 100.2, low = 99.0),
            SetupTier.SCALP to longProposal(direction = -1)
        ).state
        assertEquals(SetupStatus.ACTIVE, state.tier(SetupTier.SCALP).open!!.status)

        val update = run(
            state, at(10, 10), bar(high = 102.5, low = 99.5),
            SetupTier.SCALP to longProposal(direction = -1)
        )
        val closed = update.closed.single()
        assertEquals(SetupStatus.LOSS, closed.status)
        assertEquals(-1.0, closed.resultR, 1e-9)
    }

    // ------------------------------------------------------------------ confirmed entries

    @Test
    fun `a confirmed entry waits for the touch and then for the turn`() {
        val sniper = SetupTracker.Proposal(
            direction = 1,
            label = "BUY level",
            trigger = 100.0,
            stop = 95.0,
            target1 = 110.0,
            target2 = 115.0,
            target3 = 120.0,
            entryType = EntryType.CONFIRMED,
            confirmPoints = 5.0
        )
        var state = run(fresh(), at(10, 0), bar(101.0, 100.6), SetupTier.SNIPER to sniper).state

        // Price dips to the level but has not turned back yet: still no entry.
        state = run(state, at(10, 5), bar(high = 101.0, low = 99.8, spot = 100.2), SetupTier.SNIPER to sniper).state
        var open = state.tier(SetupTier.SNIPER).open!!
        assertEquals(SetupStatus.WAITING, open.status)
        assertNotNull("the touch is remembered", open.touchedAtMillis)

        // Now it turns back five points through the level.
        state = run(state, at(10, 10), bar(high = 106.5, low = 100.5, spot = 106.0), SetupTier.SNIPER to sniper).state
        open = state.tier(SetupTier.SNIPER).open!!
        assertEquals(SetupStatus.ACTIVE, open.status)
        assertEquals("filled five points above the level", 105.0, open.trigger, 1e-9)
        assertEquals("the level is kept", 100.0, open.level!!, 1e-9)
        // The ladder travels with the fill, so the targets keep the distances they were sized at.
        assertEquals(115.0, open.target1, 1e-9)
        assertEquals(120.0, open.target2, 1e-9)
        assertEquals(125.0, open.target3, 1e-9)
        // The stop does not travel, so the better entry bought a wider stop and a smaller R. That is
        // what actually happened, and hiding it would flatter every sniper statistic.
        assertEquals(10.0, open.riskDistance, 1e-9)
        assertEquals(1.0, open.rAt(open.target1), 1e-9)
    }

    @Test
    fun `a level that breaks before the turn is invalidated, not entered`() {
        val sniper = SetupTracker.Proposal(
            direction = 1,
            label = "BUY level",
            trigger = 100.0,
            stop = 95.0,
            target1 = 110.0,
            target2 = 115.0,
            target3 = 120.0,
            entryType = EntryType.CONFIRMED,
            confirmPoints = 5.0
        )
        var state = run(fresh(), at(10, 0), bar(101.0, 100.6), SetupTier.SNIPER to sniper).state
        state = run(state, at(10, 5), bar(high = 101.0, low = 99.8, spot = 100.2), SetupTier.SNIPER to sniper).state

        val update = run(state, at(10, 10), bar(high = 100.0, low = 93.0, spot = 93.5), SetupTier.SNIPER to sniper)
        val closed = update.closed.single()
        assertEquals(SetupStatus.INVALIDATED, closed.status)
        assertEquals(0.0, closed.resultR, 1e-9)
    }

    @Test
    fun `a touched level that never turns back expires on the confirm clock`() {
        val sniper = SetupTracker.Proposal(
            direction = 1,
            label = "BUY level",
            trigger = 100.0,
            stop = 95.0,
            target1 = 110.0,
            target2 = 115.0,
            target3 = 120.0,
            entryType = EntryType.CONFIRMED,
            confirmPoints = 5.0
        )
        var state = run(fresh(), at(10, 0), bar(101.0, 100.6), SetupTier.SNIPER to sniper).state
        state = run(state, at(10, 5), bar(high = 101.0, low = 99.8, spot = 100.2), SetupTier.SNIPER to sniper).state

        val update = run(state, at(10, 26), bar(high = 100.4, low = 99.9, spot = 100.1), SetupTier.SNIPER to null)
        val closed = update.closed.single()
        assertEquals(SetupStatus.EXPIRED, closed.status)
        assertTrue(closed.note.contains("never turned back"))
    }

    // ------------------------------------------------------------------ the session clock

    @Test
    fun `session times come from the segment, not from a hard-coded Indian clock`() {
        val nseTimes = SessionTimes.forSegment(MarketSegment.NSE)
        assertEquals(LocalTime.of(15, 30), nseTimes.close)
        assertEquals(LocalTime.of(15, 15), nseTimes.squareOff)
        assertEquals(LocalTime.of(14, 45), nseTimes.entryCutoffOnExpiry)

        // MCX trades until 23:30, so its square-off is at 23:15 — not at the NSE's 15:15.
        val mcx = SessionTimes.forSegment(MarketSegment.MCX)
        assertEquals(LocalTime.of(23, 30), mcx.close)
        assertEquals(LocalTime.of(23, 15), mcx.squareOff)

        val us = SessionTimes.forSegment(MarketSegment.US_STOCK)
        assertEquals(LocalTime.of(16, 0), us.close)
        assertEquals(LocalTime.of(15, 45), us.squareOff)
    }

    @Test
    fun `arm cutoffs follow the same close, so every segment gets the same leeway`() {
        val nseClose = LocalTime.of(15, 30)
        assertEquals(LocalTime.of(15, 0), TierPolicies[SetupTier.TRADE].armCutoff(nseClose))
        assertEquals(LocalTime.of(14, 30), TierPolicies[SetupTier.INTRADAY].armCutoff(nseClose))
        assertEquals(LocalTime.of(14, 45), TierPolicies[SetupTier.SCALP].armCutoff(nseClose))
        assertEquals(LocalTime.of(14, 45), TierPolicies[SetupTier.SNIPER].armCutoff(nseClose))
        // A swing is decided on the close, so its cutoff sits just past it.
        assertEquals(LocalTime.of(15, 31), TierPolicies[SetupTier.SWING].armCutoff(nseClose))

        val mcxClose = LocalTime.of(23, 30)
        assertEquals(LocalTime.of(23, 0), TierPolicies[SetupTier.TRADE].armCutoff(mcxClose))
        assertEquals(LocalTime.of(13, 30), TierPolicies[SetupTier.TRADE].lateAfter(nseClose))
        assertNull(TierPolicies[SetupTier.SCALP].lateAfter(nseClose))
    }

    @Test
    fun `an intraday trade is squared off at the close rather than carried`() {
        var state = fresh()
        state = run(state, at(11, 0), bar(99.6, 99.4), SetupTier.INTRADAY to longProposal()).state
        state = run(state, at(11, 6), bar(99.6, 99.4), SetupTier.INTRADAY to longProposal()).state
        assertNotNull(state.tier(SetupTier.INTRADAY).open)
        state = run(state, at(11, 10), bar(high = 101.0, low = 99.5), SetupTier.INTRADAY to longProposal()).state
        assertEquals(SetupStatus.ACTIVE, state.tier(SetupTier.INTRADAY).open!!.status)

        val update = run(state, at(15, 15), bar(high = 101.5, low = 100.5, spot = 101.0), SetupTier.INTRADAY to null)
        val closed = update.closed.single()
        assertEquals(SetupStatus.TIME, closed.status)
        assertEquals(101.0, closed.exitPrice!!, 1e-9)
        assertEquals(0.5, closed.resultR, 1e-9)
    }

    @Test
    fun `a positional trade with nothing booked is not carried overnight either`() {
        var state = fresh()
        state = run(state, at(10, 0), bar(99.6, 99.4), SetupTier.TRADE to longProposal()).state
        state = run(state, at(10, 6), bar(99.6, 99.4), SetupTier.TRADE to longProposal()).state
        state = run(state, at(10, 10), bar(high = 101.0, low = 99.5), SetupTier.TRADE to longProposal()).state
        assertEquals(SetupStatus.ACTIVE, state.tier(SetupTier.TRADE).open!!.status)

        val update = run(state, at(15, 16), bar(high = 101.5, low = 100.5, spot = 101.0), SetupTier.TRADE to null)
        val closed = update.closed.single()
        assertEquals(SetupStatus.TIME, closed.status)
        assertTrue(closed.note.contains("no overnight hold without T1"))
    }

    @Test
    fun `a positional trade that has booked T1 may run its remainder overnight`() {
        var state = fresh()
        state = run(state, at(10, 0), bar(99.6, 99.4), SetupTier.TRADE to longProposal()).state
        state = run(state, at(10, 6), bar(99.6, 99.4), SetupTier.TRADE to longProposal()).state
        state = run(state, at(10, 10), bar(high = 104.5, low = 99.5), SetupTier.TRADE to longProposal()).state
        assertEquals(SetupStatus.AT_T1, state.tier(SetupTier.TRADE).open!!.status)

        val update = run(state, at(15, 16), bar(high = 105.0, low = 103.8, spot = 104.5), SetupTier.TRADE to null)
        assertTrue("the runner carries", update.closed.isEmpty())
        val open = update.state.tier(SetupTier.TRADE).open!!
        assertEquals(SetupStatus.AT_T1, open.status)
        assertEquals(104.0, open.stop, 1e-9)
    }

    @Test
    fun `a scalp is closed on its max hold even while it is in profit`() {
        var state = armedScalp()
        state = run(state, at(10, 5), bar(high = 101.0, low = 99.5), SetupTier.SCALP to longProposal()).state
        assertEquals(SetupStatus.ACTIVE, state.tier(SetupTier.SCALP).open!!.status)

        val update = run(state, at(10, 51), bar(high = 102.5, low = 101.5, spot = 102.0), SetupTier.SCALP to null)
        val closed = update.closed.single()
        assertEquals(SetupStatus.TIME, closed.status)
        assertTrue(closed.note.contains("max hold 45 min"))
        assertEquals(1.0, closed.resultR, 1e-9)
    }

    @Test
    fun `a hero zero expiry setup arms past the standard expiry cutoff and squares off before close`() {
        val heroZero = longProposal().copy(
            label = "BUY 24650 CE Hero Zero · Wall Squeeze",
            expiryDay = true
        )
        // Standard expiry cutoff is 14:45 IST, but HERO_ZERO targets final-hour / 3 PM gamma moves up to 15:10 IST.
        var state = run(fresh("CHAIN:NIFTY"), at(14, 55), bar(99.6, 99.4), SetupTier.HERO_ZERO to heroZero).state
        val armed = state.tier(SetupTier.HERO_ZERO).open
        assertNotNull("HERO_ZERO must arm at 14:55 IST past the 14:45 standard expiry cutoff", armed)
        assertEquals(SetupStatus.WAITING, armed!!.status)

        // Triggers on the 3:00 PM institutional candle.
        state = run(state, at(15, 0), bar(high = 101.5, low = 99.5, spot = 101.2), SetupTier.HERO_ZERO to heroZero).state
        assertEquals(SetupStatus.ACTIVE, state.tier(SetupTier.HERO_ZERO).open!!.status)

        // Hard square-off at 15:15 IST before exchange close.
        val sqOff = run(state, at(15, 15), bar(high = 103.0, low = 101.5, spot = 102.0), SetupTier.HERO_ZERO to null)
        val closed = sqOff.closed.single()
        assertEquals(SetupStatus.TIME, closed.status)
        assertEquals(102.0, closed.exitPrice!!, 1e-9)
        assertEquals(1.0, closed.resultR, 1e-9)

        // Will not arm past its own 20-min-before-close cutoff (15:10 IST).
        val tooLate = run(fresh("CHAIN:NIFTY"), at(15, 12), bar(99.6, 99.4), SetupTier.HERO_ZERO to heroZero)
        assertNull(tooLate.state.tier(SetupTier.HERO_ZERO).open)
    }

    @Test
    fun `hero zero moves SL to cost at 50 percent of 1x then trails 0_5R continuously through 1x to 5x`() {
        // 1x..5x ladder: entry 100, stop 98 (1R = 2, 0.5R = 1), T1=102 (1x), T2=106 (3x), T3=110 (5x).
        val heroZero = SetupTracker.Proposal(
            direction = 1,
            label = "BUY 24650 CE Hero Zero · Wall Squeeze",
            trigger = 100.0,
            stop = 98.0,
            target1 = 102.0,
            target2 = 106.0,
            target3 = 110.0,
            entryType = EntryType.STOP,
            expiryDay = true
        )
        var state = run(fresh("CHAIN:NIFTY"), at(14, 30), bar(99.6, 99.4), SetupTier.HERO_ZERO to heroZero).state
        // Trigger at 100.0.
        state = run(state, at(14, 35), bar(high = 100.6, low = 99.5), SetupTier.HERO_ZERO to heroZero).state
        assertEquals(SetupStatus.ACTIVE, state.tier(SetupTier.HERO_ZERO).open!!.status)
        assertEquals(98.0, state.tier(SetupTier.HERO_ZERO).open!!.stop, 1e-9)

        // Moves 50% toward 1x (101.0 = +0.5R) -> stop shifts to cost (100.0).
        val toCost = run(state, at(14, 40), bar(high = 101.0, low = 100.2), SetupTier.HERO_ZERO to heroZero)
        assertEquals(100.0, toCost.state.tier(SetupTier.HERO_ZERO).open!!.stop, 1e-9)
        assertTrue(toCost.events.any { it is SetupTracker.Event.StopToCost })
        state = toCost.state

        // Crosses 1x (102.0) to 102.4 -> AT_T1, SL trails 0.5R behind 102.4 = 101.4.
        state = run(state, at(14, 45), bar(high = 102.4, low = 100.8), SetupTier.HERO_ZERO to heroZero).state
        assertEquals(SetupStatus.AT_T1, state.tier(SetupTier.HERO_ZERO).open!!.status)
        assertEquals(101.4, state.tier(SetupTier.HERO_ZERO).open!!.stop, 1e-9)

        // Pushes past 2x (104.0) to 104.6 -> SL trails to 103.6.
        state = run(state, at(14, 50), bar(high = 104.6, low = 102.0), SetupTier.HERO_ZERO to heroZero).state
        assertEquals(103.6, state.tier(SetupTier.HERO_ZERO).open!!.stop, 1e-9)

        // Pushes past 3x (106.0) & 4x (108.0) to 108.6 -> AT_T2, SL trails to 107.6.
        state = run(state, at(14, 55), bar(high = 108.6, low = 104.4), SetupTier.HERO_ZERO to heroZero).state
        assertEquals(SetupStatus.AT_T2, state.tier(SetupTier.HERO_ZERO).open!!.status)
        assertEquals(107.6, state.tier(SetupTier.HERO_ZERO).open!!.stop, 1e-9)

        // Pulls back slightly (low 107.8) -> SL never loosens.
        state = run(state, at(15, 0), bar(high = 108.2, low = 107.8), SetupTier.HERO_ZERO to heroZero).state
        assertEquals(107.6, state.tier(SetupTier.HERO_ZERO).open!!.stop, 1e-9)

        // Hits 5x (110.0) -> WIN!
        val won = run(state, at(15, 5), bar(high = 110.2, low = 108.0), SetupTier.HERO_ZERO to heroZero)
        val closed = won.closed.single()
        assertEquals(SetupStatus.WIN, closed.status)
        assertEquals(110.0, closed.exitPrice!!, 1e-9)
    }

    // ------------------------------------------------------------------ the price interval

    @Test
    fun `the interval covers the gap between runs without re-applying the whole day`() {
        var state = fresh()

        // First run of the session: the day's range so far is all new, and the open is a gap candidate.
        val (first, afterFirst) = SetupTracker.interval(
            state, at(9, 20), ist, spot = 100.0, dayHigh = 101.0, dayLow = 99.0, dayOpen = 99.5
        )
        assertEquals(101.0, first.high, 1e-9)
        assertEquals(99.0, first.low, 1e-9)
        assertEquals(99.5, first.gapOpen!!, 1e-9)
        state = afterFirst

        // Second run, nothing new in the day's extremes: only the move between the two polls counts.
        // Re-applying the session's whole range here would mark every stop inside it as hit.
        val (second, afterSecond) = SetupTracker.interval(
            state, at(9, 25), ist, spot = 100.5, dayHigh = 101.0, dayLow = 99.0
        )
        assertEquals(100.5, second.high, 1e-9)
        assertEquals(100.0, second.low, 1e-9)
        assertNull(second.gapOpen)
        state = afterSecond

        // Third run: the day's high has moved, so that part is genuinely new and is folded in.
        val (third, _) = SetupTracker.interval(
            state, at(9, 30), ist, spot = 100.2, dayHigh = 102.0, dayLow = 99.0
        )
        assertEquals(102.0, third.high, 1e-9)
        assertEquals(100.2, third.low, 1e-9)
    }

    // ------------------------------------------------------------------ proposals and tally

    @Test
    fun `timeframes map onto tiers by horizon`() {
        assertEquals(SetupTier.SCALP, SetupProposals.tierFor(Timeframe.M1))
        assertEquals(SetupTier.SCALP, SetupProposals.tierFor(Timeframe.M5))
        assertEquals(SetupTier.INTRADAY, SetupProposals.tierFor(Timeframe.M15))
        assertEquals(SetupTier.INTRADAY, SetupProposals.tierFor(Timeframe.M30))
        assertEquals(SetupTier.TRADE, SetupProposals.tierFor(Timeframe.H1))
        assertEquals(SetupTier.TRADE, SetupProposals.tierFor(Timeframe.H4))
        assertEquals(SetupTier.SWING, SetupProposals.tierFor(Timeframe.D1))
        assertEquals(SetupTier.SWING, SetupProposals.tierFor(Timeframe.W1))
        // Every timeframe lands somewhere, including any added later.
        assertTrue(Timeframe.entries.all { SetupProposals.tierFor(it) in SetupTier.ordered })
    }

    @Test
    fun `the most confident signal takes the tier, and a contradiction takes nobody`() {
        val weak = signal(PatternType.COB, TradeSide.LONG, Timeframe.M15, confidence = 55)
        val strong = signal(PatternType.QFL, TradeSide.LONG, Timeframe.M30, confidence = 80)
        val proposals = SetupProposals.fromSignals(listOf(weak, strong))

        val intraday = proposals[SetupTier.INTRADAY]
        assertNotNull(intraday)
        assertTrue("the stronger read wins the tier", intraday!!.label.contains("QFL"))
        assertEquals(1, intraday.direction)
        assertNull("no signal, no proposal", proposals[SetupTier.TRADE])

        // Two detectors pointing opposite ways on the same horizon is a disagreement, not a trade.
        val contradicted = SetupProposals.fromSignals(
            listOf(strong, signal(PatternType.KL_STRATEGY, TradeSide.SHORT, Timeframe.M15, confidence = 90))
        )
        assertNull(contradicted[SetupTier.INTRADAY])
    }

    @Test
    fun `the tally counts a near-flat exit as neither a win nor a loss`() {
        val win = closedSetup(SetupStatus.WIN, 2.75)
        val loss = closedSetup(SetupStatus.LOSS, -1.0)
        val scratch = closedSetup(SetupStatus.STOPPED_AT_COST, 0.0)
        val openOne = closedSetup(SetupStatus.WAITING, 0.0)

        val tally = SetupTracker.tally(listOf(win, loss, scratch, openOne))
        assertEquals(1, tally.wins)
        assertEquals(1, tally.losses)
        assertEquals(1, tally.scratches)
        assertEquals("an open setup has no result to count", 3, tally.triggered)
        assertEquals(1.75, tally.netR, 1e-9)
        assertTrue(tally.label.startsWith("1W 1L 1BE"))
    }

    private fun signal(
        type: PatternType,
        side: TradeSide,
        timeframe: Timeframe,
        confidence: Int
    ) = PatternSignal(
        id = "${type.name}-${timeframe.name}",
        symbol = "RELIANCE",
        segment = MarketSegment.NSE,
        timeframe = timeframe,
        patternType = type,
        side = side,
        barIndex = 10,
        signalTimestampMillis = at(10, 0),
        entryPrice = 100.0,
        stopLoss = if (side == TradeSide.LONG) 98.0 else 102.0,
        target1 = if (side == TradeSide.LONG) 104.0 else 96.0,
        target2 = if (side == TradeSide.LONG) 106.0 else 94.0,
        target3 = if (side == TradeSide.LONG) 108.0 else 92.0,
        riskDistance = 2.0,
        riskPercent = 2.0,
        confidenceScore = confidence
    )

    private fun closedSetup(status: SetupStatus, resultR: Double) = TrackedSetup(
        id = "x-${status.name}-$resultR",
        symbol = "RELIANCE",
        tier = SetupTier.SCALP,
        direction = 1,
        label = "BUY",
        trigger = 100.0,
        stop = 98.0,
        initialStop = 98.0,
        target1 = 104.0,
        target2 = 106.0,
        target3 = 108.0,
        status = status,
        armedAtMillis = at(10, 0),
        resultR = resultR
    )
}
