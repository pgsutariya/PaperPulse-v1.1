package com.example.domain.score

import com.example.domain.model.MarketSegment
import com.example.domain.options.FnoPlan
import com.example.domain.options.FnoStructure
import com.example.domain.options.HeroZeroArchetype
import com.example.domain.options.HeroZeroPlanner
import com.example.domain.options.HeroZeroWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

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
        val regularTiers = listOf(
            SetupTier.TRADE,
            SetupTier.INTRADAY,
            SetupTier.SCALP,
            SetupTier.SNIPER,
            SetupTier.SWING
        )
        for (tier in regularTiers) {
            val p = proposals[tier]
            assertNotNull("Expected non-null chain proposal for $tier", p)
            assertEquals(1, p!!.direction)
            assertTrue("$tier stop must sit below entry", p.stop < p.trigger)
            assertTrue("$tier T1 must sit above entry", p.target1 > p.trigger)
            assertTrue("$tier T2 must sit above T1", p.target2 > p.target1)
            assertTrue("$tier T3 must sit above T2", p.target3 > p.target2)
        }
        // Hero Zero is strictly 0d DTE (expiry day), so daysToExpiry = 3 must stay null.
        assertNull(proposals[SetupTier.HERO_ZERO])

        // Verify entry types match each tier's trading style
        assertEquals(EntryType.STOP, proposals[SetupTier.SCALP]?.entryType)
        assertEquals(EntryType.STOP, proposals[SetupTier.INTRADAY]?.entryType)
        assertEquals(EntryType.LIMIT, proposals[SetupTier.TRADE]?.entryType)
        assertEquals(EntryType.CONFIRMED, proposals[SetupTier.SNIPER]?.entryType)
        assertEquals(EntryType.LIMIT, proposals[SetupTier.SWING]?.entryType)
    }

    @Test
    fun proposeHeroZero_triggersOnlyOnZeroDteExpiryDayAndAdaptsToTimeWindows() {
        val ist = ZoneId.of("Asia/Kolkata")
        val primeGammaTime = ZonedDateTime.of(2026, 12, 10, 14, 55, 0, 0, ist).toInstant().toEpochMilli()
        val morningThetaTime = ZonedDateTime.of(2026, 12, 10, 10, 15, 0, 0, ist).toInstant().toEpochMilli()

        // Moderate score (+44) passes in the Prime Gamma Window on 0d DTE, but is filtered in morning theta zone.
        val moderateExpiryChain = bullishChain(
            score = 44,
            spot = 24_585.0,
            support = 24_500.0,
            resistance = 24_600.0,
            daysToExpiry = 0
        )
        val primeProposals = ChainTierProposals.proposeAll(
            score = moderateExpiryChain,
            segment = MarketSegment.NSE,
            nowMillis = primeGammaTime
        )
        val hz = primeProposals[SetupTier.HERO_ZERO]
        assertNotNull("Expected Hero Zero proposal in Prime Gamma Window on 0d DTE", hz)
        assertEquals(1, hz!!.direction)
        assertEquals(EntryType.STOP, hz.entryType)
        assertTrue(hz.expiryDay)
        assertTrue(hz.label.contains("CE Hero Zero"))
        assertTrue(hz.stop < hz.trigger)
        assertTrue(hz.target1 > hz.trigger)
        assertTrue(hz.target2 > hz.target1)
        assertTrue(hz.target3 > hz.target2)

        val morningModerate = HeroZeroPlanner.proposeSetup(
            score = moderateExpiryChain,
            sessionMinutes = 375L,
            segment = MarketSegment.NSE,
            nowMillis = morningThetaTime
        )
        assertNull("Morning theta zone requires score >= 55", morningModerate)

        val morningHighConviction = HeroZeroPlanner.proposeSetup(
            score = moderateExpiryChain.copy(score = 62),
            sessionMinutes = 375L,
            segment = MarketSegment.NSE,
            nowMillis = morningThetaTime
        )
        assertNotNull("High-conviction score 62 passes even in morning theta zone", morningHighConviction)

        // Bearish 0d DTE chain produces a PE Hero Zero breakdown.
        val bearishExpiryChain = bullishChain(
            score = -52,
            spot = 24_510.0,
            support = 24_500.0,
            resistance = 24_700.0,
            daysToExpiry = 0,
            votes = mapOf(
                CompositeScoreEngine.FACTOR_PCR to -0.75,
                CompositeScoreEngine.FACTOR_WALLS to -0.65,
                CompositeScoreEngine.FACTOR_OI_FLOW to -0.80
            )
        )
        val bearishHz = HeroZeroPlanner.proposeSetup(
            score = bearishExpiryChain,
            sessionMinutes = 375L,
            segment = MarketSegment.NSE,
            nowMillis = primeGammaTime
        )
        assertNotNull(bearishHz)
        assertEquals(-1, bearishHz!!.direction)
        assertTrue(bearishHz.label.contains("PE Hero Zero"))
        assertTrue(bearishHz.stop > bearishHz.trigger)
        assertTrue(bearishHz.target1 < bearishHz.trigger)
        assertTrue(bearishHz.target3 < bearishHz.target1)
    }

    @Test
    fun heroZeroPlanner_classifiesArchetypesAndComputesOtmPayoffLadder() {
        val ist = ZoneId.of("Asia/Kolkata")
        val gammaTime = ZonedDateTime.of(2026, 12, 10, 14, 50, 0, 0, ist).toInstant().toEpochMilli()

        // Pressing against the Call wall (24600) from 24585 -> Short-Covering Squeeze.
        val squeezeChain = bullishChain(
            score = 58,
            spot = 24_585.0,
            support = 24_450.0,
            resistance = 24_600.0,
            daysToExpiry = 0
        )
        val plan = HeroZeroPlanner.plan(
            underlying = "NIFTY",
            expiry = "2026-12-10",
            score = squeezeChain,
            sessionMinutes = 375L,
            segment = MarketSegment.NSE,
            nowMillis = gammaTime
        )
        assertNotNull(plan)
        assertEquals(HeroZeroWindow.GAMMA_BLAST, plan!!.window)
        assertEquals(HeroZeroArchetype.SHORT_COVERING_SQUEEZE, plan.archetype)
        assertEquals("CE", plan.optionType)
        // ATM for 24585 with step 50 is 24600 -> 1-step OTM CE is 24650.
        assertEquals(24_650.0, plan.strike, 1e-6)
        assertEquals("NIFTY 24650 CE", plan.contractLabel)
        assertTrue(plan.isLiveExpiryDay)
        assertTrue(plan.heroScore in 60..100)
        assertTrue(plan.estimatedOptionPremium > 0.0)
        assertEquals(plan.estimatedOptionPremium * 1.5, plan.target1xPremium, 0.05)
        assertEquals(plan.estimatedOptionPremium * 2.0, plan.target2xPremium, 0.05)
        assertEquals(plan.estimatedOptionPremium * 3.0, plan.target3xPremium, 0.05)
        assertEquals(plan.estimatedOptionPremium * 4.0, plan.target4xPremium, 0.05)
        assertEquals(plan.estimatedOptionPremium * 5.0, plan.target5xPremium, 0.05)

        // Spot ladder spans exact 1R, 2R, 3R, 4R, 5R multiples from breakout trigger.
        val risk = plan.breakoutTrigger - plan.wallInvalidation
        assertTrue(risk > 0.0)
        assertEquals(plan.breakoutTrigger + 1.0 * risk, plan.target1Spot, 0.05)
        assertEquals(plan.breakoutTrigger + 2.0 * risk, plan.target2Spot, 0.05)
        assertEquals(plan.breakoutTrigger + 3.0 * risk, plan.target3Spot, 0.05)
        assertEquals(plan.breakoutTrigger + 4.0 * risk, plan.target4Spot, 0.05)
        assertEquals(plan.breakoutTrigger + 5.0 * risk, plan.target5Spot, 0.05)
    }

    @Test
    fun heroZeroPlanner_supportsNseBseIndicesMcxAndStockOptions() {
        val ist = ZoneId.of("Asia/Kolkata")
        val equityGammaTime = ZonedDateTime.of(2026, 12, 10, 14, 50, 0, 0, ist).toInstant().toEpochMilli()
        val mcxGammaTime = ZonedDateTime.of(2026, 12, 10, 22, 50, 0, 0, ist).toInstant().toEpochMilli()

        // 1. BSE Index: SENSEX (100-pt strikes, 15:15 square-off)
        val sensexChain = bullishChain(
            score = 56,
            spot = 81_480.0,
            support = 81_200.0,
            resistance = 81_500.0,
            daysToExpiry = 0
        ).copy(strikeStep = 100.0, expectedMove = 950.0, maxPain = 81_300.0)
        val sensexPlan = HeroZeroPlanner.plan(
            underlying = "SENSEX",
            expiry = "2026-12-10",
            score = sensexChain,
            sessionMinutes = 375L,
            segment = MarketSegment.BSE,
            nowMillis = equityGammaTime
        )
        assertNotNull(sensexPlan)
        assertEquals("SENSEX 81600 CE", sensexPlan!!.contractLabel)
        assertEquals(HeroZeroWindow.GAMMA_BLAST, sensexPlan.window)
        assertTrue(sensexPlan.exitRule.contains("15:15"))
        assertTrue(sensexPlan.target5Spot > sensexPlan.target4Spot && sensexPlan.target4Spot > sensexPlan.target1Spot)

        // 2. MCX Commodity: CRUDEOIL (50-pt strikes, 22:50 IST prime gamma window, 23:15 square-off)
        val crudeChain = bullishChain(
            score = 60,
            spot = 6_040.0,
            support = 5_950.0,
            resistance = 6_050.0,
            daysToExpiry = 0
        ).copy(strikeStep = 50.0, expectedMove = 180.0, maxPain = 6_000.0)
        val crudePlan = HeroZeroPlanner.plan(
            underlying = "CRUDEOIL",
            expiry = "2026-12-10",
            score = crudeChain,
            sessionMinutes = 870L,
            segment = MarketSegment.MCX,
            nowMillis = mcxGammaTime
        )
        assertNotNull(crudePlan)
        assertEquals("CRUDEOIL 6100 CE", crudePlan!!.contractLabel)
        assertEquals(HeroZeroWindow.GAMMA_BLAST, crudePlan.window)
        assertTrue("MCX exit rule must honor 23:15 square-off", crudePlan.exitRule.contains("23:15"))
        val crudeProposal = HeroZeroPlanner.proposeSetup(
            score = crudeChain,
            sessionMinutes = 870L,
            segment = MarketSegment.MCX,
            nowMillis = mcxGammaTime
        )
        assertNotNull(crudeProposal)
        assertEquals(crudePlan.target1Spot, crudeProposal!!.target1, 0.05)
        assertEquals(crudePlan.target3Spot, crudeProposal.target2, 0.05)
        assertEquals(crudePlan.target5Spot, crudeProposal.target3, 0.05)

        // 3. NSE Stock Options: RELIANCE (20-pt strikes, bearish PE breakdown)
        val relianceChain = bullishChain(
            score = -54,
            spot = 1_302.0,
            support = 1_300.0,
            resistance = 1_340.0,
            daysToExpiry = 0,
            votes = mapOf(
                CompositeScoreEngine.FACTOR_PCR to -0.75,
                CompositeScoreEngine.FACTOR_WALLS to -0.65,
                CompositeScoreEngine.FACTOR_OI_FLOW to -0.80
            )
        ).copy(strikeStep = 20.0, expectedMove = 42.0, maxPain = 1_320.0, pcr = 0.72)
        val reliancePlan = HeroZeroPlanner.plan(
            underlying = "RELIANCE",
            expiry = "2026-12-10",
            score = relianceChain,
            sessionMinutes = 375L,
            segment = MarketSegment.NSE,
            nowMillis = equityGammaTime
        )
        assertNotNull(reliancePlan)
        assertEquals("PE", reliancePlan!!.optionType)
        assertEquals("RELIANCE 1280 PE", reliancePlan.contractLabel)
        assertTrue(reliancePlan.target5Spot < reliancePlan.target4Spot && reliancePlan.target4Spot < reliancePlan.target1Spot)
        assertTrue(reliancePlan.target5xPremium > reliancePlan.target4xPremium && reliancePlan.target4xPremium > reliancePlan.target1xPremium)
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
