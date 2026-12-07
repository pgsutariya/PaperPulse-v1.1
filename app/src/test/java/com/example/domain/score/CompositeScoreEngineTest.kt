package com.example.domain.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The composite option-chain read.
 *
 * Every expected number here was computed from the source dashboard's own formulas against this
 * fixture before the test was written, so a failure means the Kotlin port drifted rather than that
 * the expectation was a guess.
 */
class CompositeScoreEngineTest {

    private val spot = 20_000.0
    private val expectedMove = 200.0

    /**
     * A bullish chain: puts carry more OI than calls, the build-up is in calls on rising premium and
     * in puts on falling premium (so calls are being bought and puts written), and max pain sits
     * above spot.
     */
    private val bullishChain: List<CompositeScoreEngine.ChainView> = listOf(
        view(19_800, callOi = 50_000, putOi = 400_000, callOiChange = 2_000, putOiChange = 30_000,
            callPriceChange = -5.0, putPriceChange = -8.0, callIv = 14.0, putIv = 16.0),
        view(19_900, callOi = 60_000, putOi = 300_000, callOiChange = 3_000, putOiChange = 25_000,
            callPriceChange = -3.0, putPriceChange = -6.0, callIv = 13.5, putIv = 15.0),
        view(20_000, callOi = 200_000, putOi = 220_000, callOiChange = 10_000, putOiChange = 40_000,
            callPriceChange = 4.0, putPriceChange = -10.0, callIv = 13.0, putIv = 13.2),
        view(20_100, callOi = 150_000, putOi = 80_000, callOiChange = 5_000, putOiChange = 6_000,
            callPriceChange = 3.0, putPriceChange = -4.0, callIv = 13.2, putIv = 13.0),
        view(20_200, callOi = 500_000, putOi = 40_000, callOiChange = 4_000, putOiChange = 2_000,
            callPriceChange = 2.0, putPriceChange = -2.0, callIv = 14.2, putIv = 12.6)
    )

    private fun view(
        strike: Int,
        callOi: Long = 0,
        putOi: Long = 0,
        callOiChange: Long = 0,
        putOiChange: Long = 0,
        callPriceChange: Double = 0.0,
        putPriceChange: Double = 0.0,
        callIv: Double? = null,
        putIv: Double? = null
    ) = CompositeScoreEngine.ChainView(
        strike = strike.toDouble(),
        callOi = callOi.toDouble(),
        putOi = putOi.toDouble(),
        callOiChange = callOiChange.toDouble(),
        putOiChange = putOiChange.toDouble(),
        callPriceChange = callPriceChange,
        putPriceChange = putPriceChange,
        callIv = callIv,
        putIv = putIv
    )

    private fun pcrOf(rows: List<CompositeScoreEngine.ChainView>): Double =
        rows.sumOf { it.putOi } / rows.sumOf { it.callOi }

    // ------------------------------------------------------------------ individual factors

    @Test
    fun `the PCR vote is interpolated, so a drifting ratio does not flip the score`() {
        // Both tails bend back toward zero: an extreme PCR is a contrarian reading.
        assertEquals(0.5, CompositeScoreEngine.pcrVote(0.50), 1e-9)
        assertEquals(0.5, CompositeScoreEngine.pcrVote(0.65), 1e-9)
        assertEquals(-0.5, CompositeScoreEngine.pcrVote(2.00), 1e-9)
        assertEquals(-0.5, CompositeScoreEngine.pcrVote(1.35), 1e-9)
        // Through the curve's own points.
        assertEquals(-1.0, CompositeScoreEngine.pcrVote(0.85), 1e-9)
        assertEquals(0.0, CompositeScoreEngine.pcrVote(0.95), 1e-9)
        assertEquals(1.0, CompositeScoreEngine.pcrVote(1.075), 1e-9)
        // ...and between them.
        assertEquals(0.0, CompositeScoreEngine.pcrVote(0.70), 1e-9)
        assertEquals(-0.5, CompositeScoreEngine.pcrVote(0.90), 1e-9)

        // The point of interpolating: a step across a zone edge must not move the vote by a whole
        // point, which on a 25-weight factor would swing the composite by 25.
        val below = CompositeScoreEngine.pcrVote(0.899)
        val above = CompositeScoreEngine.pcrVote(0.901)
        assertTrue("a 0.002 drift in PCR moved the vote by ${above - below}", above - below < 0.05)
    }

    @Test
    fun `the wall vote weighs strikes by closeness, not by which is biggest`() {
        // Put OI below spot against call OI above it, each strike fading to zero at the span.
        val vote = CompositeScoreEngine.wallBalanceVote(bullishChain, spot, span = 300.0)
        assertNotNull(vote)
        assertEquals(0.246, vote!!, 1e-9)

        // 19,800 holds the chain's largest put OI — nearly twice the at-the-money strike's — but it
        // is 200 points away, so two thirds of its weight is already discounted and the vote stays
        // far from its cap. Comparing the two single largest strikes instead would have let that one
        // distant round number decide the factor outright.
        val narrow = CompositeScoreEngine.wallBalanceVote(bullishChain, spot, span = 150.0)
        assertNotNull(narrow)
        assertEquals(0.356, narrow!!, 1e-9)
    }

    @Test
    fun `a chain with no open interest on one side has no wall reading at all`() {
        val callsOnly = listOf(view(20_100, callOi = 100_000), view(20_200, callOi = 50_000))
        assertNull(CompositeScoreEngine.wallBalanceVote(callsOnly, spot, span = 300.0))
    }

    @Test
    fun `OI flow reads build-up direction from premium, not from open interest alone`() {
        val vote = CompositeScoreEngine.oiFlowVote(bullishChain)
        assertNotNull(vote)
        assertEquals(0.921, vote!!, 1e-9)

        // Calls gaining OI while the premium rises are bought; puts gaining OI while the premium
        // falls are written. Both are bullish, and counting OI alone could not tell them apart.
        val written = listOf(
            view(20_000, putOi = 10_000, putOiChange = 10_000, putPriceChange = -5.0)
        )
        assertEquals(1.0, CompositeScoreEngine.oiFlowVote(written)!!, 1e-9)
        val bought = listOf(
            view(20_000, putOi = 10_000, putOiChange = 10_000, putPriceChange = 5.0)
        )
        assertEquals(-1.0, CompositeScoreEngine.oiFlowVote(bought)!!, 1e-9)
    }

    @Test
    fun `an unchanged chain has no flow reading rather than a neutral one`() {
        val flat = listOf(view(20_000, callOi = 1_000, putOi = 1_000))
        assertNull(CompositeScoreEngine.oiFlowVote(flat))
    }

    @Test
    fun `max pain is ignored while price is sitting on it`() {
        fun at(gapPercent: Double) =
            CompositeScoreEngine.maxPainVote(spot * (1 + gapPercent / 100.0), spot)

        assertEquals(0.0, at(0.0)!!, 1e-9)
        assertEquals(0.0, at(0.10)!!, 1e-9)
        assertEquals(0.0, at(0.14)!!, 1e-9)
        assertEquals(0.4, at(0.20)!!, 1e-6)
        assertEquals(-0.6, at(-0.30)!!, 1e-6)
        assertEquals(-1.0, at(-0.75)!!, 1e-9)
        assertNull(CompositeScoreEngine.maxPainVote(null, spot))
    }

    @Test
    fun `max pain loses weight the further expiry is`() {
        assertEquals(1.0, CompositeScoreEngine.maxPainWeightFactor(0), 1e-9)
        assertEquals(1.0, CompositeScoreEngine.maxPainWeightFactor(1), 1e-9)
        assertEquals(0.7, CompositeScoreEngine.maxPainWeightFactor(3), 1e-9)
        assertEquals(0.4, CompositeScoreEngine.maxPainWeightFactor(5), 1e-9)
        assertEquals(0.2, CompositeScoreEngine.maxPainWeightFactor(28), 1e-9)
    }

    @Test
    fun `skew is read as a change from its own baseline, with a deadband`() {
        // Risk reversal here is +1.8 IV points (16.0 put at 19,800 against 14.2 call at 20,200).
        val rr = CompositeScoreEngine.riskReversal(bullishChain, spot, distance = 200.0)
        assertNotNull(rr)
        assertEquals(1.8, rr!!, 1e-9)

        // Inside the deadband: no reading is treated as no change.
        assertEquals(0.0, CompositeScoreEngine.skewVote(1.8, 2.0)!!, 1e-9)
        // Puts richening relative to calls is a bearish shift, so the sign inverts.
        assertEquals(-0.9, CompositeScoreEngine.skewVote(1.8, 0.0)!!, 1e-9)
        assertEquals(1.0, CompositeScoreEngine.skewVote(1.8, 4.0)!!, 1e-9)
        // No baseline yet: the factor is absent, not neutral.
        assertNull(CompositeScoreEngine.skewVote(1.8, null))
    }

    @Test
    fun `the strike step is taken from the chain, not assumed`() {
        assertEquals(100.0, CompositeScoreEngine.strikeStep(bullishChain), 1e-9)
        val fifties = listOf(view(1_000), view(1_050), view(1_100), view(1_150))
        assertEquals(50.0, CompositeScoreEngine.strikeStep(fifties), 1e-9)
    }

    // ------------------------------------------------------------------ the composite

    @Test
    fun `a bullish chain scores strongly bullish with every factor agreeing`() {
        val result = CompositeScoreEngine.evaluate(
            rows = bullishChain,
            spot = spot,
            pcr = pcrOf(bullishChain),
            maxPain = 20_150.0,
            daysToExpiry = 2,
            expectedMove = expectedMove
        )

        assertEquals(78, result.score)
        assertEquals("STRONG BULLISH", result.label)
        assertEquals(86, result.strength)
        assertEquals(0.246, result.votes.getValue(CompositeScoreEngine.FACTOR_WALLS), 1e-9)
        assertEquals(0.921, result.votes.getValue(CompositeScoreEngine.FACTOR_OI_FLOW), 1e-9)
        assertEquals(1.0, result.votes.getValue(CompositeScoreEngine.FACTOR_MAX_PAIN), 1e-9)
        assertEquals(0.9722222222, result.votes.getValue(CompositeScoreEngine.FACTOR_PCR), 1e-6)

        // No baseline was supplied, so skew is reported missing rather than counted as neutral.
        assertEquals(listOf(CompositeScoreEngine.FACTOR_SKEW), result.missingFactors)
        assertTrue(CompositeScoreEngine.FACTOR_SKEW !in result.votes)

        // The walls the snapshot does not carry.
        assertEquals(19_800.0, result.support!!, 1e-9)
        assertEquals(20_200.0, result.resistance!!, 1e-9)
    }

    @Test
    fun `the same chain scores lower as expiry recedes, because pinning stops binding`() {
        fun scoreAt(dte: Int) = CompositeScoreEngine.evaluate(
            rows = bullishChain,
            spot = spot,
            pcr = pcrOf(bullishChain),
            maxPain = 20_150.0,
            daysToExpiry = dte,
            expectedMove = expectedMove
        ).score

        assertEquals(80, scoreAt(0))
        assertEquals(78, scoreAt(2))
        assertEquals(76, scoreAt(4))
        assertEquals(75, scoreAt(10))
    }

    @Test
    fun `mirroring the chain mirrors the read`() {
        val mirrored = bullishChain.map {
            CompositeScoreEngine.ChainView(
                strike = it.strike,
                callOi = it.putOi,
                putOi = it.callOi,
                callOiChange = it.putOiChange,
                putOiChange = it.callOiChange,
                callPriceChange = it.putPriceChange,
                putPriceChange = it.callPriceChange,
                callIv = it.putIv,
                putIv = it.callIv
            )
        }
        val result = CompositeScoreEngine.evaluate(
            rows = mirrored,
            spot = spot,
            pcr = pcrOf(mirrored),
            maxPain = 19_850.0,
            daysToExpiry = 2,
            expectedMove = expectedMove
        )
        assertEquals(-54, result.score)
        assertEquals("BEARISH", result.label)
        assertTrue("every factor should lean short", result.votes.values.all { it <= 0.0 })
    }

    @Test
    fun `a symmetric chain reads neutral and drops the factors it cannot measure`() {
        val flat = (19_800..20_200 step 100).map {
            view(it, callOi = 100_000, putOi = 100_000)
        }
        val result = CompositeScoreEngine.evaluate(
            rows = flat,
            spot = spot,
            pcr = 1.0,
            maxPain = spot,
            daysToExpiry = 2,
            expectedMove = expectedMove
        )

        assertEquals(17, result.score)
        assertEquals("NEUTRAL", result.label)
        // Nothing moved, so there is no flow reading and no skew baseline: both are dropped and the
        // remaining weights carry the score on their own.
        assertEquals(
            listOf(CompositeScoreEngine.FACTOR_OI_FLOW, CompositeScoreEngine.FACTOR_SKEW),
            result.missingFactors
        )
        assertEquals(0.0, result.votes.getValue(CompositeScoreEngine.FACTOR_WALLS), 1e-9)
        assertEquals(0.0, result.votes.getValue(CompositeScoreEngine.FACTOR_MAX_PAIN), 1e-9)
    }

    @Test
    fun `an empty chain scores zero instead of dividing by nothing`() {
        val result = CompositeScoreEngine.evaluate(
            rows = emptyList(),
            spot = spot,
            pcr = Double.NaN,
            maxPain = null,
            daysToExpiry = 2,
            expectedMove = expectedMove
        )
        assertEquals(0, result.score)
        assertEquals("NEUTRAL", result.label)
        assertEquals(0, result.strength)
        assertNull(result.support)
        assertNull(result.resistance)
    }

    @Test
    fun `strength separates a score the factors agree on from one they fought over`() {
        val agreed = mapOf("a" to 0.8, "b" to 0.7, "c" to 0.6)
        val contested = mapOf("a" to 1.0, "b" to 1.0, "c" to -0.9, "d" to -0.8)
        // Same magnitude, very different conviction.
        assertTrue(
            "agreement must raise strength",
            CompositeScoreEngine.strength(40, agreed) > CompositeScoreEngine.strength(40, contested)
        )
        assertEquals((0.6 * 40 + 0.4 * 100).toInt(), CompositeScoreEngine.strength(40, agreed))
        assertEquals((0.6 * 40 + 0.4 * 50).toInt(), CompositeScoreEngine.strength(40, contested))
        // Votes too small to have an opinion are not counted either way.
        assertEquals(
            CompositeScoreEngine.strength(40, agreed),
            CompositeScoreEngine.strength(40, agreed + ("quiet" to 0.05))
        )
    }

    @Test
    fun `the label bands cover the whole range exactly once`() {
        assertEquals("STRONG BULLISH", CompositeScoreEngine.label(100))
        assertEquals("STRONG BULLISH", CompositeScoreEngine.label(60))
        assertEquals("BULLISH", CompositeScoreEngine.label(59))
        assertEquals("BULLISH", CompositeScoreEngine.label(25))
        assertEquals("NEUTRAL", CompositeScoreEngine.label(24))
        assertEquals("NEUTRAL", CompositeScoreEngine.label(0))
        assertEquals("NEUTRAL", CompositeScoreEngine.label(-24))
        assertEquals("BEARISH", CompositeScoreEngine.label(-25))
        assertEquals("BEARISH", CompositeScoreEngine.label(-59))
        assertEquals("STRONG BEARISH", CompositeScoreEngine.label(-60))
        assertEquals("STRONG BEARISH", CompositeScoreEngine.label(-100))
    }

    @Test
    fun `every weight is positive and the factor names line up`() {
        assertEquals(
            setOf(
                CompositeScoreEngine.FACTOR_PCR,
                CompositeScoreEngine.FACTOR_WALLS,
                CompositeScoreEngine.FACTOR_OI_FLOW,
                CompositeScoreEngine.FACTOR_SKEW,
                CompositeScoreEngine.FACTOR_MAX_PAIN
            ),
            CompositeScoreEngine.WEIGHTS.keys
        )
        assertTrue(CompositeScoreEngine.WEIGHTS.values.all { it > 0 })
        assertEquals(100, CompositeScoreEngine.WEIGHTS.values.sum())
    }
}
