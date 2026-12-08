package com.example.domain.scan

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
        // The point of tiering is to re-divide a budget, not to abandon it. Six indices, two
        // watchlist names, eighteen large caps and eight tail names: 34 symbols.
        val tiers = ScanUniverse.tiers(listOf("TATAPOWER", "IDEA"), foStocks)
        repeat(30) { cycle ->
            val slice = ScanUniverse.slice(tiers, cycle.toLong())
            assertEquals(34, slice.size)
            assertEquals("a symbol must never be scanned twice in one cycle", slice.size, slice.distinct().size)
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
