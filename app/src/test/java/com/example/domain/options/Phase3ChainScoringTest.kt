package com.example.domain.options

import com.example.data.feed.live.AngelOnePriceFeed
import com.example.data.feed.live.AngelScripMasterStore
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.scan.ScanUniverse
import com.example.domain.score.SetupProposals
import com.example.domain.score.SkewBaseline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 3: giving the composite score a producer.
 *
 * The engine was already tested in isolation; what is new here is everything around it — which
 * chains a cycle can afford, where the skew baseline comes from, and where the F&O list comes from
 * now that it is no longer hand-maintained.
 */
class Phase3ChainScoringTest {

    private val indices = listOf("NIFTY", "BANKNIFTY", "FINNIFTY", "MIDCPNIFTY", "SENSEX", "BANKEX")
    private val stocks = (0 until 195).map { "S%03d".format(it) }

    // ------------------------------------------------------------------ the refresh budget

    @Test
    fun `the budget decides how many chains a cycle can read`() {
        // Three API calls a chain, forty-five calls a cycle.
        assertEquals(3, ChainRefreshPlan.API_CALLS_PER_CHAIN)
        assertEquals(15, ChainRefreshPlan.chainsAffordable(45))
        assertEquals(2, ChainRefreshPlan.chainsAffordable(6))
        assertEquals(0, ChainRefreshPlan.chainsAffordable(0))
        assertEquals(0, ChainRefreshPlan.chainsAffordable(-10))
    }

    @Test
    fun `indices are read every cycle and the stock tail rotates in disjoint windows`() {
        val first = ChainRefreshPlan.plan(indices, stocks, cycle = 0)
        val second = ChainRefreshPlan.plan(indices, stocks, cycle = 1)

        assertEquals(15, first.size)
        assertTrue("every index every cycle", first.containsAll(indices))
        assertTrue("every index every cycle", second.containsAll(indices))

        // The window must advance by a whole slice. Advancing by one would overlap consecutive
        // cycles by all but one name and stretch a full sweep from 22 cycles to 195.
        val firstTail = first - indices.toSet()
        val secondTail = second - indices.toSet()
        assertEquals(9, firstTail.size)
        assertTrue("consecutive windows must not overlap", firstTail.intersect(secondTail.toSet()).isEmpty())
    }

    @Test
    fun `the whole tail is covered within the cycles the plan claims`() {
        val claimed = ChainRefreshPlan.cyclesToCoverTail(indices.size, stocks.size)
        assertEquals(22, claimed)

        val seen = mutableSetOf<String>()
        for (cycle in 0 until claimed) {
            seen += ChainRefreshPlan.plan(indices, stocks, cycle.toLong()) - indices.toSet()
        }
        assertEquals("the claim must be the truth, not an estimate", stocks.toSet(), seen)
    }

    @Test
    fun `a budget too small for the priority list is truncated, not overspent`() {
        // Fifteen calls buys five chains; eight always-on names cannot all fit.
        val crowded = indices + listOf("EXTRA1", "EXTRA2")
        val plan = ChainRefreshPlan.plan(crowded, stocks, cycle = 0, callBudget = 15)

        assertEquals(5, plan.size)
        assertTrue("the priority list leads", plan.all { it in crowded })
        assertTrue("nothing from the tail when the budget is already spent", plan.none { it in stocks })
    }

    @Test
    fun `no budget reads nothing rather than reading everything`() {
        assertEquals(emptyList<String>(), ChainRefreshPlan.plan(indices, stocks, cycle = 0, callBudget = 0))
    }

    @Test
    fun `an empty tail is not an error`() {
        assertEquals(indices, ChainRefreshPlan.plan(indices, emptyList(), cycle = 7))
        assertEquals(0, ChainRefreshPlan.cyclesToCoverTail(indices.size, 0))
    }

    @Test
    fun `a tail that the budget can never reach is reported as unreachable`() {
        // Fifteen always-on names already spend the whole budget.
        assertEquals(
            Int.MAX_VALUE,
            ChainRefreshPlan.cyclesToCoverTail(alwaysOnCount = 15, rotatingCount = 10, callBudget = 45)
        )
    }

    @Test
    fun `duplicates across the two lists are read once`() {
        val plan = ChainRefreshPlan.plan(
            alwaysOn = listOf("NIFTY", "NIFTY", "RELIANCE"),
            rotating = listOf("RELIANCE", "TCS"),
            cycle = 0
        )
        assertEquals(1, plan.count { it == "NIFTY" })
        assertEquals(1, plan.count { it == "RELIANCE" })
    }

    // ------------------------------------------------------------------ the skew baseline

    @Test
    fun `the skew factor cannot vote until it has learned a baseline`() {
        // A zero baseline would read ordinary hedging demand as a fresh bearish shift on every
        // underlying, so too few samples must mean no reading at all.
        assertNull(SkewBaseline.of(emptyList()))
        assertNull(SkewBaseline.of(listOf(1.0, 1.2, 1.1, 0.9, 1.0)))
        assertEquals(1, SkewBaseline.samplesRemaining(listOf(1.0, 1.2, 1.1, 0.9, 1.0)))

        val six = listOf(1.0, 1.2, 1.1, 0.9, 1.0, 1.4)
        assertEquals(0, SkewBaseline.samplesRemaining(six))
        assertEquals(1.05, SkewBaseline.of(six)!!, 1e-9)
    }

    @Test
    fun `the baseline is a median, so one bad reading cannot drag it`() {
        val sane = listOf(1.0, 1.1, 1.0, 0.9, 1.1, 1.0)
        val withGarbage = sane + 400.0

        val before = SkewBaseline.of(sane)!!
        val after = SkewBaseline.of(withGarbage)!!
        assertEquals(1.0, before, 1e-9)
        assertEquals(1.0, after, 1e-9)
        assertTrue("a thin far-month IV must not move the baseline", after - before < 0.05)
    }

    @Test
    fun `the sample window keeps the newest readings and drops the rest`() {
        var samples = emptyList<Double>()
        for (i in 1..40) samples = SkewBaseline.append(samples, i.toDouble())

        assertEquals(SkewBaseline.MAX_SAMPLES, samples.size)
        assertEquals("the newest reading is kept", 40.0, samples.last(), 1e-9)
        assertEquals("the oldest are dropped", 17.0, samples.first(), 1e-9)

        // A non-finite reading is refused rather than poisoning the window.
        assertEquals(samples, SkewBaseline.append(samples, Double.NaN))
        assertEquals(samples, SkewBaseline.append(samples, Double.POSITIVE_INFINITY))
        assertNull(SkewBaseline.of(List(10) { Double.NaN }))
    }

    // ------------------------------------------------------------------ the F&O catalog

    @Test
    fun `the scrip master's list adds underlyings without taking the seed away`() {
        // A half-loaded or empty scrip master must not make the app look optionless.
        assertEquals("RELIANCE", OptionChainEligibility.resolveUnderlyingForSymbol("RELIANCE", emptySet()))
        assertEquals("NIFTY", OptionChainEligibility.resolveUnderlyingForSymbol("NIFTY", emptySet()))

        // A name only the live master knows about becomes eligible.
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("IDEA"))
        assertEquals("IDEA", OptionChainEligibility.resolveUnderlyingForSymbol("IDEA", setOf("IDEA")))

        // ...and the seed still resolves even when the master reports something else entirely.
        assertEquals(
            "RELIANCE",
            OptionChainEligibility.resolveUnderlyingForSymbol("RELIANCE", setOf("IDEA"))
        )
    }

    @Test
    fun `things that never have chains stay ineligible whatever the master says`() {
        // The master is a list of contracts, not an override for the rules.
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("BTCUSDT", setOf("BTCUSDT")))
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("USD/INR", setOf("USD/INR")))
        assertNull(OptionChainEligibility.resolveUnderlyingForSymbol("INDIA VIX", setOf("INDIA VIX")))
        assertFalse(OptionChainEligibility.hasOptionChain("NASDAQ", setOf("NASDAQ")))
    }

    @Test
    fun `index and MCX underlyings are exposed for the always-on tier`() {
        // Named rather than counted. A bare size assertion says nothing about which names are
        // there, and it failed for the right reason the day two real indices were added — so it
        // was a tripwire with no diagnostic value.
        assertEquals(
            setOf("NIFTY", "BANKNIFTY", "FINNIFTY", "MIDCPNIFTY", "NIFTYNXT50", "SENSEX", "BANKEX", "SENSEX50"),
            OptionChainEligibility.indexUnderlyings
        )
        assertTrue("CRUDEOIL" in OptionChainEligibility.mcxUnderlyings)
    }

    @Test
    fun `every index underlying has a spot token, or its chain silently never loads`() {
        // The whole composite score is measured relative to spot: the walls are strikes either side
        // of it, the max-pain vote is a percentage gap from it, the expected move is a multiple of
        // it. An index with no spot token resolves as eligible and then produces nothing at all,
        // which is the failure mode that kept NIFTYNXT50 and SENSEX50 out until their real tokens
        // could be read from the broker's own file.
        for (underlying in OptionChainEligibility.indexUnderlyings) {
            val spot = AngelScripMasterStore.KNOWN_INDEX_SPOTS[underlying]
            assertTrue("$underlying has no offline spot token", spot != null)
            assertTrue("$underlying has a blank token", spot!!.token.isNotBlank())
        }
    }

    @Test
    fun `the BSE index set and the index list cannot drift apart`() {
        assertTrue(OptionChainEligibility.indexUnderlyings.containsAll(OptionChainEligibility.bseIndexUnderlyings))
        assertEquals(setOf("SENSEX", "BANKEX", "SENSEX50"), OptionChainEligibility.bseIndexUnderlyings)
        for (name in OptionChainEligibility.bseIndexUnderlyings) {
            assertEquals(
                "$name must take the BSE clock",
                MarketSegment.BSE,
                ScanUniverse.defaultSegment(name)
            )
        }
    }

    @Test
    fun `a prefix-matched lot size cannot be stolen by the shorter index name`() {
        // NIFTYNXT50 starts with NIFTY and SENSEX50 with SENSEX. IndexLotSize resolves by longest
        // matching name for exactly this reason: under a first-match scan the shorter name wins and
        // NIFTYNXT50 silently sizes at NIFTY's lot, wrong by more than 2x into position sizing.
        val lot = { sym: String -> AngelOnePriceFeed.inferDefaultLotSize(sym, InstrumentType.OPTIONS) }
        assertEquals(25, lot("NIFTYNXT5026DEC79600CE"))
        assertEquals(75, lot("SENSEX5026DEC24300PE"))
        // The names they shadow keep their own values.
        assertEquals(65, lot("NIFTY26DEC24000CE"))
        assertEquals(25, lot("SENSEX26DEC80000CE"))
        assertEquals(30, lot("BANKNIFTY26DEC52000CE"))
        // A stock is always one lot, whatever its symbol looks like.
        assertEquals(1, AngelOnePriceFeed.inferDefaultLotSize("NIFTYBEES-EQ", InstrumentType.STOCK))
    }

    @Test
    fun `the simulated chain for a new index is not a 1500-rupee stub`() {
        // Both used to fall through to the generic else branch, which models a 1,500 level on
        // 20-point strikes — for an index in the tens of thousands that is a wrong simulation, not
        // a thin one.
        for (underlying in listOf("NIFTYNXT50", "SENSEX50")) {
            val chain = SeededOptionChainGenerator.generateChain(underlying, strikeCount = 32)
            val spot = chain.spotPrice.toDouble()
            assertTrue("$underlying seeded at an implausible $spot", spot > 10_000.0)
            assertTrue("$underlying has no strikes", chain.rows.isNotEmpty())
        }
    }

    // ------------------------------------------------------------------ the chain budget

    @Test
    fun `a chain whose market is shut is not worth an API call`() {
        // Fifteen chains a cycle against a broker rate limit, and NSE shuts at 15:30 while MCX
        // trades to 23:30. Without this the evening budget went on index and stock chains whose
        // prices cannot move, while the commodities got whatever the rotation reached.
        val selected = ChainRefreshPlan.plan(
            alwaysOn = listOf("NIFTY", "SENSEX", "CRUDEOIL"),
            rotating = listOf("RELIANCE", "TCS", "GOLD"),
            cycle = 0L,
            isTradeable = { it == "CRUDEOIL" || it == "GOLD" }
        )
        assertEquals(listOf("CRUDEOIL", "GOLD"), selected)
    }

    @Test
    fun `closing the equity books hands the whole budget to the commodities`() {
        // Six MCX names against a fifteen-chain budget: in the evening every one of them is
        // refreshed on every cycle, where before they shared a rotation with ~200 shut stocks.
        val mcx = OptionChainEligibility.mcxUnderlyings.toList()
        val selected = ChainRefreshPlan.plan(
            alwaysOn = OptionChainEligibility.indexUnderlyings.toList(),
            rotating = mcx + (1..200).map { "STOCK$it" },
            cycle = 3L,
            isTradeable = { it in OptionChainEligibility.mcxUnderlyings }
        )
        assertEquals(mcx.toSet(), selected.toSet())
        assertTrue("the budget must not be exceeded", selected.size <= ChainRefreshPlan.chainsAffordable())
    }

    @Test
    fun `an out-of-hours refresh still returns something rather than looking like a dead feed`() {
        // A Sunday, or a manual pull at midnight: nothing is open. Returning an empty cycle would
        // be indistinguishable from a broken feed, so the filter stands down instead.
        val selected = ChainRefreshPlan.plan(
            alwaysOn = listOf("NIFTY", "SENSEX"),
            rotating = listOf("RELIANCE"),
            cycle = 0L,
            isTradeable = { false }
        )
        assertEquals(listOf("NIFTY", "SENSEX", "RELIANCE"), selected)
    }

    @Test
    fun `with everything open the plan is exactly what it was before the filter existed`() {
        val alwaysOn = listOf("NIFTY", "BANKNIFTY")
        val rotating = (1..40).map { "STOCK$it" }
        assertEquals(
            ChainRefreshPlan.plan(alwaysOn, rotating, cycle = 5L),
            ChainRefreshPlan.plan(alwaysOn, rotating, cycle = 5L, isTradeable = { true })
        )
    }

    // ------------------------------------------------------------------ the scan universe

    @Test
    fun `the scan universe takes its equity tier from the derived list`() {
        val derived = listOf("IDEA", "SUZLON", "YESBANK")
        val universe = ScanUniverse.resolve(watchlistSymbols = listOf("TATAPOWER"), extraEquities = derived)

        assertTrue("the core is still always on", universe.containsAll(ScanUniverse.CORE_INDICES))
        assertTrue(universe.containsAll(derived))
        assertTrue("TATAPOWER" in universe)
        assertEquals("no duplicates", universe.size, universe.toSet().size)
    }

    @Test
    fun `a name in both the seed and the derived list appears once`() {
        val universe = ScanUniverse.resolve(extraEquities = listOf("RELIANCE", "reliance", "IDEA"))
        assertEquals(1, universe.count { it == "RELIANCE" })
        assertEquals(1, universe.count { it == "IDEA" })
    }

    @Test
    fun `the derived tier keeps a stable order so the rotation does not reshuffle`() {
        // Editing a watchlist must not reorder the slice: names already scanned would be re-scanned
        // and others skipped.
        val derived = listOf("ZZZ", "AAA", "MMM")
        val withoutWatchlist = ScanUniverse.resolve(extraEquities = derived)
        val withWatchlist = ScanUniverse.resolve(watchlistSymbols = listOf("TATAPOWER"), extraEquities = derived)

        val derivedIn = { list: List<String> -> list.filter { it in setOf("ZZZ", "AAA", "MMM") } }
        assertEquals(listOf("AAA", "MMM", "ZZZ"), derivedIn(withoutWatchlist))
        assertEquals(
            "the derived tier's order must not depend on the watchlist",
            derivedIn(withoutWatchlist),
            derivedIn(withWatchlist)
        )
    }

    @Test
    fun `a commodity in the derived tier is scanned on the MCX clock, not the equity one`() {
        // The derived tier comes from the broker's option underlyings, which include commodities.
        // Tagged NSE, CRUDEOIL would be scanned for six hours of a session that runs to 23:30 and
        // sized against an equity ATR floor.
        assertEquals(MarketSegment.MCX, ScanUniverse.defaultSegment("CRUDEOIL"))
        assertEquals(MarketSegment.MCX, ScanUniverse.defaultSegment("naturalgas"))
        assertEquals(MarketSegment.BSE, ScanUniverse.defaultSegment("SENSEX"))
        assertEquals(MarketSegment.BSE, ScanUniverse.defaultSegment("BANKEX"))
        assertEquals(MarketSegment.NSE, ScanUniverse.defaultSegment("NIFTY"))
        assertEquals(MarketSegment.NSE, ScanUniverse.defaultSegment("RELIANCE"))
    }

    // ------------------------------------------------------------------ confluence, not a veto

    @Test
    fun `the chain's agreement is reported only when it has an opinion`() {
        // Inside the engine's own NEUTRAL band there is no opinion to report.
        assertNull(SetupProposals.chainAgreement(0, 1))
        assertNull(SetupProposals.chainAgreement(24, 1))
        assertNull(SetupProposals.chainAgreement(-24, -1))

        assertEquals(true, SetupProposals.chainAgreement(25, 1))
        assertEquals(false, SetupProposals.chainAgreement(25, -1))
        assertEquals(true, SetupProposals.chainAgreement(-80, -1))
        assertEquals(false, SetupProposals.chainAgreement(-80, 1))

        assertNull("no score, no opinion", SetupProposals.chainAgreement(null, 1))
        assertNull("no direction, no opinion", SetupProposals.chainAgreement(90, 0))
    }
}
