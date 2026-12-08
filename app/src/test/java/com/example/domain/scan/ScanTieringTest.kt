package com.example.domain.scan

import com.example.domain.model.MarketSegment
import com.example.domain.options.OptionChainEligibility
import com.example.domain.pattern.InstrumentRiskProfile
import com.example.domain.pattern.MicroSLCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How often each part of the universe is actually looked at.
 *
 * The flat rotation this replaces was correct about coverage and wrong about priority: it swept
 * every name eventually, which made it easy to believe the scanner was tracking a watchlist it was
 * in fact visiting twice a session. These tests assert revisit *rates*, not just coverage, because
 * coverage alone was never the thing that was broken.
 */
class ScanTieringTest {

    private val foStocks = (1..195).map { "FO$it" }

    @Test
    fun `the user's own watchlist is scanned on every single cycle`() {
        // The defect this fixes. A symbol the user explicitly added used to share one rotation with
        // the whole F&O universe, so it came round about every 105 minutes.
        val tiers = ScanUniverse.tiers(listOf("TATAPOWER", "IDEA"), foStocks)
        repeat(30) { cycle ->
            val slice = ScanUniverse.slice(tiers, cycle.toLong())
            assertTrue("cycle $cycle dropped TATAPOWER", "TATAPOWER" in slice)
            assertTrue("cycle $cycle dropped IDEA", "IDEA" in slice)
        }
    }

    @Test
    fun `the index underlyings stay on every cycle too`() {
        val tiers = ScanUniverse.tiers(emptyList(), foStocks)
        repeat(10) { cycle ->
            val slice = ScanUniverse.slice(tiers, cycle.toLong())
            assertTrue(slice.containsAll(ScanUniverse.CORE_INDICES))
        }
    }

    @Test
    fun `the large-cap core is swept in three cycles, so fifteen minutes and not an hour`() {
        val tiers = ScanUniverse.tiers(emptyList(), foStocks)
        assertEquals(ScanUniverse.LARGE_CAP_SEED.size, tiers.core.size)

        val seen = mutableSetOf<String>()
        repeat(3) { cycle -> seen += ScanUniverse.slice(tiers, cycle.toLong()) }
        assertTrue(
            "every large cap must be scanned within three cycles",
            seen.containsAll(ScanUniverse.LARGE_CAP_SEED)
        )
    }

    @Test
    fun `the F and O tail still sweeps completely, just more slowly`() {
        // Breadth is not sacrificed for the core's latency: the tail's budget is unchanged, so it
        // covers everything in about 25 cycles exactly as it did before.
        val tiers = ScanUniverse.tiers(emptyList(), foStocks)
        val cycles = ScanUniverse.cyclesToSweep(tiers)
        assertEquals(25, cycles)

        val seen = mutableSetOf<String>()
        repeat(cycles) { cycle -> seen += ScanUniverse.slice(tiers, cycle.toLong()) }
        assertTrue("the tail must be fully covered within the reported sweep", seen.containsAll(foStocks))
    }

    @Test
    fun `a cycle's work stays bounded`() {
        // The point of tiering is to re-divide a budget, not to abandon it. Eight indices, six
        // commodities, two watchlist names, eighteen large caps and eight tail names: 42 symbols.
        val expected = ScanUniverse.CORE_INDICES.size + ScanUniverse.CORE_COMMODITIES.size + 2 +
            ScanUniverse.CORE_PER_CYCLE + ScanUniverse.TAIL_PER_CYCLE
        assertEquals(42, expected)

        val tiers = ScanUniverse.tiers(listOf("TATAPOWER", "IDEA"), foStocks)
        repeat(30) { cycle ->
            val slice = ScanUniverse.slice(tiers, cycle.toLong())
            assertEquals(expected, slice.size)
            assertEquals("a symbol must never be scanned twice in one cycle", slice.size, slice.distinct().size)
        }
    }

    // ------------------------------------------------------------------ commodities

    @Test
    fun `MCX commodities are scanned on every cycle, not left in the slow tail`() {
        // CRUDEOIL is among the most actively traded intraday instruments on any Indian exchange
        // and it used to sit in the ~125-minute tail, because the tiering was designed around
        // equities and nobody asked where the commodities had gone.
        val tiers = ScanUniverse.tiers(emptyList(), foStocks + listOf("CRUDEOIL", "GOLD", "SILVER"))
        repeat(30) { cycle ->
            val slice = ScanUniverse.slice(tiers, cycle.toLong())
            assertTrue("cycle $cycle dropped CRUDEOIL", "CRUDEOIL" in slice)
            assertTrue("cycle $cycle dropped GOLD", "GOLD" in slice)
        }
    }

    @Test
    fun `a commodity the scrip master also names does not fall back into the tail`() {
        // The scrip master's option underlyings include MCX, so these arrive in extraEquities too.
        // The commodity tier has to claim them first or the every-cycle guarantee is a fiction.
        val tiers = ScanUniverse.tiers(emptyList(), listOf("CRUDEOIL", "NATURALGAS") + foStocks)
        for (name in ScanUniverse.CORE_COMMODITIES) {
            assertTrue("$name must be every-cycle", name in tiers.everyCycle)
            assertFalse("$name must not also be in the tail", name in tiers.tail)
            assertFalse("$name must not also be in the core", name in tiers.core)
        }
    }

    @Test
    fun `the commodity tier is the chain-eligible set, not a second hand-written list`() {
        // Derived from OptionChainEligibility so a commodity cannot be eligible for a chain while
        // being invisible to the scanner.
        assertEquals(
            OptionChainEligibility.mcxUnderlyings.sorted(),
            ScanUniverse.CORE_COMMODITIES
        )
        assertTrue("CRUDEOIL" in ScanUniverse.CORE_COMMODITIES)
    }

    @Test
    fun `a commodity on the watchlist is still scanned exactly once a cycle`() {
        val tiers = ScanUniverse.tiers(listOf("CRUDEOIL"), foStocks)
        assertEquals(1, ScanUniverse.slice(tiers, 0L).count { it == "CRUDEOIL" })
        assertEquals(1, tiers.everyCycle.count { it == "CRUDEOIL" })
    }

    @Test
    fun `commodities keep the MCX session clock and an instrument-appropriate risk profile`() {
        // Scanning them every cycle is worthless if they are then timed and sized as NSE equities:
        // an MCX session runs to 23:30, and a commodity's ATR band is nothing like a stock's.
        for (name in ScanUniverse.CORE_COMMODITIES) {
            val segment = ScanUniverse.defaultSegment(name)
            assertEquals("$name must resolve to the MCX segment", MarketSegment.MCX, segment)

            val profile = MicroSLCalculator.resolveProfile(name, segment)
            val expected = if (name == "GOLD" || name == "SILVER") {
                InstrumentRiskProfile.GOLD
            } else {
                InstrumentRiskProfile.MCX_COMMODITY
            }
            assertEquals("$name took the wrong risk profile", expected, profile)
            assertTrue(
                "$name must not be sized as an equity",
                profile.minRiskAtrMultiplier > InstrumentRiskProfile.EQUITY.minRiskAtrMultiplier
            )
        }
    }

    @Test
    fun `a large cap named by the scrip master keeps its fast sweep instead of falling to the tail`() {
        // RELIANCE has option contracts, so it appears in extraEquities as well as in the seed. If
        // the tail claimed it, the core's three-cycle guarantee would quietly become the tail's
        // twenty-five.
        val tiers = ScanUniverse.tiers(emptyList(), listOf("RELIANCE", "TCS") + foStocks)
        assertTrue("RELIANCE" in tiers.core)
        assertFalse("RELIANCE" in tiers.tail)
        assertTrue("TCS" in tiers.core)
    }

    @Test
    fun `a watchlist symbol is never also counted in a slower tier`() {
        // RELIANCE is in the seed and on the watchlist. It belongs to the every-cycle tier, once.
        val tiers = ScanUniverse.tiers(listOf("RELIANCE"), foStocks)
        assertTrue("RELIANCE" in tiers.everyCycle)
        assertFalse("RELIANCE" in tiers.core)
        assertEquals(ScanUniverse.LARGE_CAP_SEED.size - 1, tiers.core.size)
        assertEquals(1, ScanUniverse.slice(tiers, 0L).count { it == "RELIANCE" })
    }

    @Test
    fun `symbols are canonicalised, so casing cannot duplicate a name across tiers`() {
        val tiers = ScanUniverse.tiers(listOf(" reliance "), foStocks)
        assertTrue("RELIANCE" in tiers.everyCycle)
        assertFalse("RELIANCE" in tiers.core)
    }

    @Test
    fun `an empty watchlist still scans the indices and the core`() {
        // The state a new install starts in, and the reason the always-on tiers exist at all.
        val tiers = ScanUniverse.tiers(emptyList(), emptyList())
        val slice = ScanUniverse.slice(tiers, 0L)
        assertTrue(slice.containsAll(ScanUniverse.CORE_INDICES))
        assertTrue("an empty watchlist must still produce equity scans", slice.size > ScanUniverse.CORE_INDICES.size)
        assertTrue(tiers.tail.isEmpty())
    }

    @Test
    fun `the rotation advances by a whole window, which is what the old bug got wrong`() {
        // Stepping by one symbol per cycle instead of one window stretched a 54-name sweep from 5
        // cycles to 43. Consecutive cycles must share nothing in a rotating tier.
        val tiers = ScanUniverse.tiers(emptyList(), foStocks)
        val first = ScanUniverse.slice(tiers, 0L).filter { it in tiers.tail }
        val second = ScanUniverse.slice(tiers, 1L).filter { it in tiers.tail }
        assertEquals(ScanUniverse.TAIL_PER_CYCLE, first.size)
        assertTrue("consecutive tail windows must be disjoint", first.intersect(second.toSet()).isEmpty())
    }

    @Test
    fun `a tier smaller than its per-cycle budget is simply scanned whole`() {
        // The modulo window has to behave at a cycle count far past the tier's size, which is where
        // an off-by-one in the wrap would show up.
        val tiers = ScanUniverse.tiers(emptyList(), listOf("FO1", "FO2"))
        val slice = ScanUniverse.slice(tiers, 7L)
        assertTrue(slice.containsAll(listOf("FO1", "FO2")))
        assertEquals(2, slice.count { it.startsWith("FO") })
    }

    @Test
    fun `the reported sweep is the slower of the two rotating tiers`() {
        // One tail name sweeps in a cycle, but the core still needs three, and a caller asking
        // "when have I seen everything" wants the honest answer.
        assertEquals(3, ScanUniverse.cyclesToSweep(ScanUniverse.tiers(emptyList(), listOf("FO1"))))
    }
}
