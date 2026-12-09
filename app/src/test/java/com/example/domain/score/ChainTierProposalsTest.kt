package com.example.domain.score

import com.example.domain.model.MarketSegment
import com.example.domain.options.FnoPlan
import com.example.domain.options.FnoStructure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChainTierProposalsTest {

    private fun bullishChain(
        score: Int = 55,
        spot: Double = 24_550.0,
        support: Double = 24_500.0,
        resistance: Double = 24_950.0,
        daysToExpiry: Int = 3,
        votes: Map<String, Double> = mapOf(
            CompositeScoreEngine.FACTOR_PCR to 0.75,
            CompositeScoreEngine.FACTOR_WALLS to 0.60,
            CompositeScoreEngine.FACTOR_OI_FLOW to 0.80,
            CompositeScoreEngine.FACTOR_MAX_PAIN to 0.45
        )
    ): CompositeScore = CompositeScore(
        score = score,
        label = CompositeScoreEngine.label(score),
        strength = CompositeScoreEngine.strength(score, votes),
        pcr = 1.18,
        support = support,
        resistance = resistance,
        maxPain = 24_700.0,
        votes = votes,
        missingFactors = listOf(CompositeScoreEngine.FACTOR_SKEW),
        breakdown = "pcr +0.75 · walls +0.60 · oi_flow +0.80 · max_pain +0.45",
        spot = spot,
        strikeStep = 50.0,
        expectedMove = 420.0,
        daysToExpiry = daysToExpiry
    )

    @Test
    fun proposeAll_generatesAllFiveTiersFromOptionChainDataAlone() {
        val proposals = ChainTierProposals.proposeAll(bullishChain(), MarketSegment.NSE)

        assertEquals(SetupTier.ordered.toSet(), proposals.keys)
        for (tier in SetupTier.ordered) {
            val p = proposals[tier]
            assertNotNull("Expected non-null chain proposal for $tier", p)
            assertEquals(1, p!!.direction)
            assertTrue("$tier stop must sit below entry", p.stop < p.trigger)
            assertTrue("$tier T1 must sit above entry", p.target1 > p.trigger)
            assertTrue("$tier T2 must sit above T1", p.target2 > p.target1)
            assertTrue("$tier T3 must sit above T2", p.target3 > p.target2)
        }

        // Verify entry types match each tier's trading style
        assertEquals(EntryType.STOP, proposals[SetupTier.SCALP]?.entryType)
        assertEquals(EntryType.STOP, proposals[SetupTier.INTRADAY]?.entryType)
        assertEquals(EntryType.LIMIT, proposals[SetupTier.TRADE]?.entryType)
        assertEquals(EntryType.CONFIRMED, proposals[SetupTier.SNIPER]?.entryType)
        assertEquals(EntryType.LIMIT, proposals[SetupTier.SWING]?.entryType)
    }

    @Test
    fun proposeAll_declinesAllTiersWhenChainIsNeutralOrConflicted() {
        val neutral = bullishChain(
            score = 10,
            votes = mapOf(
                CompositeScoreEngine.FACTOR_PCR to 0.10,
                CompositeScoreEngine.FACTOR_WALLS to -0.05,
                CompositeScoreEngine.FACTOR_OI_FLOW to 0.12
            )
        )
        val neutralResult = ChainTierProposals.proposeAll(neutral, MarketSegment.NSE)
        assertTrue(neutralResult.values.all { it == null })

        // High score but 2 dissenting factors -> rejected across all 5 tiers
        val conflicted = bullishChain(
            score = 52,
            votes = mapOf(
                CompositeScoreEngine.FACTOR_PCR to 0.90,
                CompositeScoreEngine.FACTOR_WALLS to 0.85,
                CompositeScoreEngine.FACTOR_OI_FLOW to -0.50,
                CompositeScoreEngine.FACTOR_MAX_PAIN to -0.45
            )
        )
        val conflictedResult = ChainTierProposals.proposeAll(conflicted, MarketSegment.NSE)
        assertTrue(conflictedResult.values.all { it == null })
    }

    @Test
    fun proposeSwing_requiresAtLeastOneDayToExpiry() {
        val expiryDayChain = bullishChain(daysToExpiry = 0)
        assertNull(ChainTierProposals.proposeSwing(expiryDayChain, 375L))
    }

    @Test
    fun parseBreakdown_recoversPersistedFactorVotes() {
        val parsed = CompositeScoreEngine.parseBreakdown("pcr +0.75 · walls -0.40 · oi_flow +0.82")
        assertEquals(3, parsed.size)
        assertEquals(0.75, parsed[CompositeScoreEngine.FACTOR_PCR]!!, 1e-6)
        assertEquals(-0.40, parsed[CompositeScoreEngine.FACTOR_WALLS]!!, 1e-6)
        assertEquals(0.82, parsed[CompositeScoreEngine.FACTOR_OI_FLOW]!!, 1e-6)
        assertTrue(CompositeScoreEngine.parseBreakdown("").isEmpty())
    }

    @Test
    fun chainConfluenceEvaluator_reportsAgreesDisagreesAndCreditSpreadRangeAlignment() {
        val chain = bullishChain(score = 55)

        val agrees = ChainConfluenceEvaluator.evaluate(chain, direction = 1)
        assertEquals(ConfluenceAlignment.AGREES, agrees.alignment)
        assertEquals(4, agrees.agreeingFactors)
        assertEquals(0, agrees.dissentingFactors)
        assertTrue(agrees.badgeText.contains("Agrees"))

        val disagrees = ChainConfluenceEvaluator.evaluate(chain, direction = -1)
        assertEquals(ConfluenceAlignment.DISAGREES, disagrees.alignment)
        assertEquals(0, disagrees.agreeingFactors)
        assertEquals(4, disagrees.dissentingFactors)
        assertTrue(disagrees.badgeText.contains("Disagrees"))

        val neutralChain = bullishChain(score = 6)
        val spreadPlan = FnoPlan(
            structure = FnoStructure.CREDIT_SPREAD,
            direction = -1,
            shortStrike = 24_900.0,
            longStrike = 24_950.0,
            decayCover = 3.0,
            rationale = "Sell call spread at nearer wall"
        )
        val spreadConfluence = ChainConfluenceEvaluator.evaluate(neutralChain, direction = -1, fnoPlan = spreadPlan)
        assertEquals(ConfluenceAlignment.AGREES, spreadConfluence.alignment)
        assertTrue(spreadConfluence.badgeText.contains("Range Wall"))
    }

    @Test
    fun chainSetupScope_isolatesChainTrackedSetupsFromPatternSetups() {
        val chainTracked = TrackedSetup(
            id = "c1",
            symbol = ChainSetupScope.trackerKey("NIFTY"),
            tier = SetupTier.INTRADAY,
            direction = 1,
            label = "BUY intraday",
            trigger = 24560.0,
            stop = 24480.0,
            initialStop = 24480.0,
            target1 = 24660.0,
            target2 = 24740.0,
            target3 = 24820.0,
            armedAtMillis = 1000L
        )
        val patternTracked = chainTracked.copy(id = "p1", symbol = "NIFTY")

        assertTrue(ChainSetupScope.isChainSetup(chainTracked))
        assertFalse(ChainSetupScope.isChainSetup(patternTracked))
        assertEquals("NIFTY", ChainSetupScope.normalizeForDisplay(chainTracked).symbol)
    }
}
