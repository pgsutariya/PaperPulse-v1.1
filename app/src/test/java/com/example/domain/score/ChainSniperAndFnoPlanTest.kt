package com.example.domain.score

import com.example.domain.options.FnoStructure
import com.example.domain.options.FnoStructurePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/**
 * The two chain-driven producers: the level the SNIPER tier arms on, and the structure a chain read
 * should be expressed with.
 *
 * Every number asserted here was computed independently before the Kotlin was written, so the tests
 * pin arithmetic rather than echo it. The session length used throughout is NSE's 375 minutes.
 */
class ChainSniperAndFnoPlanTest {

    private val nseSessionMinutes = 375L
    private val sniperWaitMinutes = TierPolicies[SetupTier.SNIPER].waitMinutes!!

    /** NIFTY-shaped: 25,000 spot, 12% ATM IV, three days out. Expected move ≈ 271.98. */
    private val niftyExpectedMove = 25_000.0 * 0.12 * sqrt(3.0 / 365.0)

    private fun read(
        score: Int = 55,
        strength: Int = 70,
        spot: Double = 24_990.0,
        support: Double? = 24_950.0,
        resistance: Double? = 25_200.0,
        strikeStep: Double = 50.0,
        expectedMove: Double = niftyExpectedMove,
        daysToExpiry: Int = 3,
        maxPain: Double? = null
    ) = CompositeScore(
        score = score,
        label = CompositeScoreEngine.label(score),
        strength = strength,
        pcr = 1.0,
        support = support,
        resistance = resistance,
        maxPain = maxPain,
        votes = emptyMap(),
        missingFactors = emptyList(),
        breakdown = "",
        spot = spot,
        strikeStep = strikeStep,
        expectedMove = expectedMove,
        daysToExpiry = daysToExpiry
    )

    private fun propose(score: CompositeScore) =
        ChainSniper.propose(score, sniperWaitMinutes, nseSessionMinutes)

    // =================================================================== horizon scaling

    @Test
    fun `the expected move scales by root session time, not by calendar time`() {
        // A full session of a one-day option is the whole expected move.
        assertEquals(100.0, ChainSniper.moveOver(100.0, 375L, 1, 375L), 1e-9)
        // Four times the remaining life halves the move over the same window: √(1/4).
        assertEquals(50.0, ChainSniper.moveOver(100.0, 375L, 4, 375L), 1e-9)
    }

    @Test
    fun `expiry day still has a session left, so the horizon is floored rather than zeroed`() {
        // Without the floor this divides by zero and every level looks reachable.
        assertEquals(100.0, ChainSniper.moveOver(100.0, 375L, 0, 375L), 1e-9)
        assertEquals(0.0, ChainSniper.moveOver(100.0, 0L, 3, 375L), 1e-9)
    }

    // =================================================================== the sniper level

    @Test
    fun `a bullish chain arms a confirmed buy at the put wall, targeting the call wall`() {
        val p = requireNotNull(propose(read())) { "a bullish chain with both walls must arm" }

        assertEquals(1, p.direction)
        assertEquals(EntryType.CONFIRMED, p.entryType)
        // The trigger is the wall itself. The tracker adds confirmPoints in the trade's direction
        // once price turns back, so handing it the already-offset entry would double the offset.
        assertEquals(24_950.0, p.trigger, 1e-9)
        assertEquals(6.25, p.confirmPoints, 1e-9)
        // Half a 50-point strike step, which beats the 0.25 × reach floor of 11.10 here.
        assertEquals(24_925.0, p.stop, 1e-9)
        assertEquals(25_044.0, p.target1, 1e-9)
        assertEquals(25_109.8125, p.target2, 1e-9)
        assertEquals(25_175.625, p.target3, 1e-9)
        assertEquals(55, p.compositeScore)
        assertEquals(70, p.strength)
    }

    @Test
    fun `a bearish chain arms the mirror image at the call wall`() {
        val p = requireNotNull(
            propose(read(score = -55, spot = 25_010.0, support = 24_800.0, resistance = 25_050.0))
        ) { "a bearish chain with both walls must arm" }

        assertEquals(-1, p.direction)
        assertEquals(25_050.0, p.trigger, 1e-9)
        assertEquals(6.25, p.confirmPoints, 1e-9)
        assertEquals(25_075.0, p.stop, 1e-9)
        assertEquals(24_956.0, p.target1, 1e-9)
        assertEquals(24_890.1875, p.target2, 1e-9)
        assertEquals(24_824.375, p.target3, 1e-9)
    }

    @Test
    fun `the ladder keeps a reward-to-risk a confirmed entry can justify`() {
        val p = requireNotNull(propose(read()))
        val risk = p.trigger + p.confirmPoints - p.stop
        val reward = p.target3 - (p.trigger + p.confirmPoints)
        assertEquals(31.25, risk, 1e-9)
        assertEquals(7.02, reward / risk, 1e-9)
        assertTrue(reward / risk >= ChainSniper.MIN_REWARD_TO_RISK)
    }

    @Test
    fun `a wall further off than the chain's own expected move is not armed`() {
        // Reach over the 30-minute waiting window is 44.41 points. At a spot of 25,000 the wall is
        // 50 away: price is not getting there before the setup expires, so there is no setup.
        assertNull(propose(read(spot = 25_000.0)))
        // One point inside the reach and it arms, which is what makes the bound the reason.
        assertNotNull(propose(read(spot = 24_950.0 + 44.0)))
    }

    @Test
    fun `a level price has already reached is a break, not a sniper`() {
        // Exactly at the wall: nothing to wait for.
        assertNull(propose(read(spot = 24_950.0)))
        // Through it: the thesis the level implies is already broken.
        assertNull(propose(read(spot = 24_940.0)))
    }

    @Test
    fun `the chain has to be the whole thesis before it arms a level on its own`() {
        // Inside the engine's own BULLISH boundary, so not a sniper even though the walls are fine.
        assertNull(propose(read(score = 20)))
        // Score enough, agreement not: one loud factor dragging a number past the line.
        assertNull(propose(read(strength = 40)))
        // And the boundary cases arm, so the thresholds are what is being tested.
        assertNotNull(propose(read(score = ChainSniper.MIN_SCORE, strength = ChainSniper.MIN_STRENGTH)))
    }

    @Test
    fun `no wall on the far side means no measured objective and no setup`() {
        // Max pain is deliberately not substituted: in a bullish chain it usually sits below spot,
        // so it would supply a "target" on the wrong side of the entry.
        assertNull(propose(read(resistance = null, maxPain = 24_900.0)))
        assertNull(propose(read(score = -55, spot = 25_010.0, support = null, resistance = 25_050.0)))
    }

    @Test
    fun `a level with a tight stop and nowhere to go is rejected, however good the risk looks`() {
        // Ceiling 40 points above the entry against a 31.25 risk: 1.15R of room after the pullback,
        // which flatters the stop and starves the trade.
        assertNull(propose(read(resistance = 24_996.0)))
    }

    @Test
    fun `the stop floor takes over when the strike grid is finer than the noise`() {
        // A 300-rupee stock on 0.50 strikes: half a step is 0.25, inside the 1.33-point move the
        // chain expects over the waiting window. The floor lifts it to a quarter of that move.
        val p = requireNotNull(
            propose(
                read(
                    spot = 300.0,
                    support = 299.5,
                    resistance = 310.0,
                    strikeStep = 0.5,
                    expectedMove = 300.0 * 0.30 * sqrt(3.0 / 365.0)
                )
            )
        ) { "the reach floor must still produce a usable level" }
        assertEquals(299.1668950554111, p.stop, 1e-9)
        assertEquals(0.08327623614723059, p.confirmPoints, 1e-9)
        assertEquals(308.9583276236147, p.target3, 1e-9)
    }

    @Test
    fun `a geometry-less row left by an older schema proposes nothing`() {
        // Migration 13 to 14 defaults both columns to zero; a level sized against a zero expected
        // move would be arbitrary, so the producer declines rather than inventing one.
        assertNull(propose(read(expectedMove = 0.0)))
        assertNull(propose(read(spot = 0.0)))
    }

    @Test
    fun `an expiry-day read is flagged as one, so the tracker applies its entry cutoff`() {
        assertTrue(requireNotNull(propose(read(daysToExpiry = 0))).expiryDay)
        assertFalse(requireNotNull(propose(read(daysToExpiry = 3))).expiryDay)
    }

    // =================================================================== structure plan

    @Test
    fun `decay cover is the derived ratio and nothing fitted`() {
        // 2.5 · √(T/h). One session held for one session on a one-day option is exactly 2.5.
        assertEquals(2.5, FnoStructurePlan.decayCover(1, 375L, 375L), 1e-9)
        // Four times the life, twice the cover.
        assertEquals(5.0, FnoStructurePlan.decayCover(4, 375L, 375L), 1e-9)
        assertEquals(10.825317547305485, FnoStructurePlan.decayCover(3, 60L, 375L), 1e-9)
    }

    @Test
    fun `a five-session swing on a weekly expiring tomorrow is futures, not a long option`() {
        val swingHold = TierPolicies[SetupTier.SWING].holdHorizonMinutes(nseSessionMinutes)
        assertEquals(1_875L, swingHold)

        val plan = FnoStructurePlan.plan(read(daysToExpiry = 1), swingHold, nseSessionMinutes)
        assertEquals(FnoStructure.FUTURES, plan.structure)
        assertEquals(1, plan.direction)
        assertEquals(1.118033988749895, plan.decayCover, 1e-9)
        assertTrue(plan.decayCover < FnoStructurePlan.MIN_DECAY_COVER)
    }

    @Test
    fun `the same swing on a monthly is a long option, so the horizon is doing the work`() {
        val swingHold = TierPolicies[SetupTier.SWING].holdHorizonMinutes(nseSessionMinutes)
        val plan = FnoStructurePlan.plan(read(daysToExpiry = 30), swingHold, nseSessionMinutes)
        assertEquals(FnoStructure.LONG_OPTION, plan.structure)
        assertEquals(6.123724356957945, plan.decayCover, 1e-9)
    }

    @Test
    fun `an hour on an expiry-day chain is a long option, because theta over an hour is small`() {
        // The received wisdom is that theta destroys intraday option buyers. Over sixty minutes the
        // arithmetic disagrees, and the arithmetic is right: what hurts is the spread and the
        // direction, neither of which this function can see.
        val sniperHold = TierPolicies[SetupTier.SNIPER].holdHorizonMinutes(nseSessionMinutes)
        assertEquals(60L, sniperHold)
        val plan = FnoStructurePlan.plan(read(daysToExpiry = 0), sniperHold, nseSessionMinutes)
        assertEquals(FnoStructure.LONG_OPTION, plan.structure)
        assertEquals(6.25, plan.decayCover, 1e-9)
    }

    @Test
    fun `a bearish read sells the put, not the call`() {
        val plan = FnoStructurePlan.plan(read(score = -55), 60L, nseSessionMinutes)
        assertEquals(FnoStructure.LONG_OPTION, plan.structure)
        assertEquals(-1, plan.direction)
        assertTrue(plan.rationale.contains("put"))
    }

    @Test
    fun `a tier with no stated hold is bounded by the sessions it may be held for`() {
        // SCALP states 45 minutes outright; TRADE and INTRADAY state none and are out at the close,
        // so one session is the horizon rather than an open-ended one.
        assertEquals(45L, TierPolicies[SetupTier.SCALP].holdHorizonMinutes(nseSessionMinutes))
        assertEquals(375L, TierPolicies[SetupTier.TRADE].holdHorizonMinutes(nseSessionMinutes))
        assertEquals(1_875L, TierPolicies[SetupTier.SWING].holdHorizonMinutes(nseSessionMinutes))
    }

    @Test
    fun `a neutral read near expiry sells the nearer wall and names both strikes`() {
        // Spot 24,990 sits 40 under the call wall and 90 over the put wall, so the call side is the
        // one price will test first and the one whose premium is richest.
        val plan = FnoStructurePlan.plan(
            read(score = 5, spot = 24_990.0, support = 24_900.0, resistance = 25_030.0),
            60L,
            nseSessionMinutes
        )
        assertEquals(FnoStructure.CREDIT_SPREAD, plan.structure)
        assertEquals(25_030.0, plan.shortStrike!!, 1e-9)
        // Protection is bought one strike step beyond the strike sold.
        assertEquals(25_080.0, plan.longStrike!!, 1e-9)
        // A short call spread profits while price stays below it, whatever the underlying read was.
        assertEquals(-1, plan.direction)
    }

    @Test
    fun `a neutral read closer to the put wall sells that side instead`() {
        val plan = FnoStructurePlan.plan(
            read(score = 5, spot = 24_990.0, support = 24_960.0, resistance = 25_200.0),
            60L,
            nseSessionMinutes
        )
        assertEquals(FnoStructure.CREDIT_SPREAD, plan.structure)
        assertEquals(24_960.0, plan.shortStrike!!, 1e-9)
        assertEquals(24_910.0, plan.longStrike!!, 1e-9)
        assertEquals(1, plan.direction)
    }

    @Test
    fun `a neutral read too far from expiry has no structure at all`() {
        val plan = FnoStructurePlan.plan(read(score = 5, daysToExpiry = 30), 60L, nseSessionMinutes)
        assertEquals(FnoStructure.NONE, plan.structure)
        assertEquals(0, plan.direction)
        assertFalse(plan.isActionable)
    }

    @Test
    fun `a neutral read whose walls price has traded through has no structure`() {
        // Both "walls" are on the wrong side of spot, so neither is a wall any more.
        val plan = FnoStructurePlan.plan(
            read(score = 5, spot = 24_990.0, support = 25_100.0, resistance = 24_900.0),
            60L,
            nseSessionMinutes
        )
        assertEquals(FnoStructure.NONE, plan.structure)
    }

    @Test
    fun `the two readers degrade differently on a geometry-less row, on purpose`() {
        val geometryLess = read(strikeStep = 0.0, expectedMove = 0.0)

        // The sniper cannot size a level without geometry, so it proposes nothing.
        assertNull(propose(geometryLess))

        // The structure plan still answers a directional read: its arithmetic needs only the expiry
        // and the holding period, and pretending otherwise would withhold a correct answer.
        val directional = FnoStructurePlan.plan(geometryLess, 60L, nseSessionMinutes)
        assertEquals(FnoStructure.LONG_OPTION, directional.structure)

        // Only the spread strikes need the strike step, and that path checks for it.
        val neutral = FnoStructurePlan.plan(geometryLess.copy(score = 5), 60L, nseSessionMinutes)
        assertEquals(FnoStructure.NONE, neutral.structure)
    }
}
