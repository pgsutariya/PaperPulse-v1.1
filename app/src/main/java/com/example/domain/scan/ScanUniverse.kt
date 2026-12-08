package com.example.domain.scan

import com.example.domain.model.MarketSegment
import com.example.domain.options.OptionChainEligibility
import java.util.Locale

/**
 * The set of symbols a scheduled scan covers.
 *
 * Scanning only the watchlist means an empty watchlist produces no signals at all, which is the
 * state a new install starts in. The universe is therefore the union of two sources:
 *
 *  - **the always-on core** — the NSE index underlyings plus the NIFTY 50 constituents, scanned
 *    whether or not the user has added anything;
 *  - **the user's watchlist**, which adds whatever else they are following.
 *
 * Pure data and set arithmetic; the scheduler decides how often each tier is refreshed.
 */
object ScanUniverse {

    /**
     * Index underlyings scanned on every cycle.
     *
     * Derived from [OptionChainEligibility.indexUnderlyings] rather than written out again. This
     * list and that set were separate copies of the same decision, which is how NIFTYNXT50 and
     * SENSEX50 could be added to one and stay invisible to the other — the third instance of the
     * same gap in two days, after the watchlist and the commodities. Membership now comes from the
     * one place that already has to know it.
     */
    val CORE_INDICES: List<String> = OptionChainEligibility.indexUnderlyings.toList()

    /**
     * MCX commodity underlyings, scanned every cycle alongside the indices.
     *
     * Derived from [OptionChainEligibility.mcxUnderlyings] rather than listed again here: one
     * hand-maintained copy of this set is already one too many, and a commodity that is eligible
     * for a chain but absent from the scan universe is exactly the kind of gap that goes unnoticed.
     *
     * These were previously left to the F&O tail, which swept about every 125 minutes. CRUDEOIL is
     * among the most actively traded intraday instruments on any Indian exchange, and it was in the
     * slowest tier the scanner had — the same defect the watchlist had, missed because the tiering
     * was designed around equities.
     */
    val CORE_COMMODITIES: List<String> = OptionChainEligibility.mcxUnderlyings.sorted()

    /**
     * Offline seed for the equity tier — the large caps worth scanning with no network.
     *
     * This holds 53 names, not an index's 50, because it was assembled from the project's own sector
     * map rather than an official feed. Rather than keep trying to reconcile it against NSE's
     * published constituents, the real list now comes from the broker's scrip master at runtime:
     * every stock with option contracts, passed to [resolve] as `extraEquities`. That is a better
     * definition for a scanner anyway — F&O membership is exactly the liquidity filter a signal
     * engine wants, and unlike index membership it is stated by data the app already downloads
     * daily.
     *
     * This stays as a constant because a scan universe that silently empties when a download fails
     * is worse than one a few names out of date. A spare name costs one rotation slot; a missing one
     * costs every signal in it.
     */
    val LARGE_CAP_SEED: List<String> = listOf(
        "ADANIENT", "ADANIPORTS", "APOLLOHOSP", "ASIANPAINT", "AXISBANK",
        "BAJAJ-AUTO", "BAJFINANCE", "BAJAJFINSV", "BEL", "BHARTIARTL",
        "BPCL", "BRITANNIA", "CIPLA", "COALINDIA", "DRREDDY",
        "EICHERMOT", "ETERNAL", "GRASIM", "HCLTECH", "HDFCBANK",
        "HDFCLIFE", "HEROMOTOCO", "HINDALCO", "HINDUNILVR", "ICICIBANK",
        "INDUSINDBK", "INFY", "ITC", "JIOFIN", "JSWSTEEL",
        "KOTAKBANK", "LT", "M&M", "MARUTI", "MAXHEALTH",
        "NESTLEIND", "NTPC", "ONGC", "POWERGRID", "RELIANCE",
        "SBILIFE", "SBIN", "SHRIRAMFIN", "SUNPHARMA", "TATACONSUM",
        "TATAMOTORS", "TATASTEEL", "TCS", "TECHM", "TITAN",
        "TRENT", "ULTRACEMCO", "WIPRO"
    )

    /** Kept so existing callers and tests that named the list still resolve. */
    @Deprecated(
        "Renamed: this was never exactly the NIFTY 50. Use LARGE_CAP_SEED, and prefer passing the " +
            "scrip master's F&O list to resolve(extraEquities = ...).",
        ReplaceWith("LARGE_CAP_SEED")
    )
    val NIFTY_50: List<String> get() = LARGE_CAP_SEED

    /**
     * Everything scanned regardless of what the user has added.
     *
     * "Regardless of the watchlist", not "every cycle" — the large caps have always been in here
     * and have always rotated. [tiers] is what decides revisit rates.
     */
    val ALWAYS_ON: List<String> = (CORE_INDICES + CORE_COMMODITIES + LARGE_CAP_SEED).distinct()

    /** Canonical form used for membership tests and de-duplication. */
    fun canonical(symbol: String): String = symbol.trim().uppercase(Locale.US)

    /**
     * Symbols to scan this cycle: the always-on core first, then any watchlist symbol not already
     * in it. Order is stable so a rotating refresh can slice the list deterministically.
     */
    fun resolve(
        watchlistSymbols: Collection<String> = emptyList(),
        extraEquities: Collection<String> = emptyList()
    ): List<String> {
        val core = ALWAYS_ON.map(::canonical)
        val seen = core.toMutableSet()
        // The scrip master's F&O stocks come before the watchlist so the rotating tail stays in a
        // stable order across cycles; a slice that reshuffles when the user edits a watchlist would
        // re-scan some names and skip others.
        val derived = extraEquities
            .map(::canonical)
            .filter { it.isNotBlank() && seen.add(it) }
            .sorted()
        val extra = watchlistSymbols
            .map(::canonical)
            .filter { it.isNotBlank() && seen.add(it) }
        return core + derived + extra
    }

    /** True when the symbol is scanned even with an empty watchlist. */
    fun isAlwaysOn(symbol: String): Boolean = canonical(symbol) in ALWAYS_ON.map(::canonical).toSet()

    /**
     * Default segment for a scan symbol.
     *
     * The segment decides which session clock the symbol is scanned on and which ATR profile sizes
     * its stops, so getting it wrong is not cosmetic. MCX is checked explicitly because the equity
     * tier is now derived from the broker's option underlyings, and those include commodities —
     * CRUDEOIL on an NSE clock would be scanned for six hours of a session that runs until 23:30,
     * and sized with an equity ATR floor.
     */
    fun defaultSegment(symbol: String): MarketSegment {
        val name = canonical(symbol)
        return when {
            // A set rather than two literal comparisons: `name == "SENSEX" || name == "BANKEX"`
            // would have put SENSEX50 on an NSE clock, closing it at 15:30 — which is correct for
            // BSE too, but sizing it with an NSE equity ATR profile would not have been, and the
            // next BSE index added would have repeated the mistake.
            name in OptionChainEligibility.bseIndexUnderlyings -> MarketSegment.BSE
            name in OptionChainEligibility.mcxUnderlyings -> MarketSegment.MCX
            else -> MarketSegment.NSE
        }
    }

    /**
     * Splits the universe into the slice to refresh on this cycle.
     *
     * Index underlyings are always in the slice; the equity tail rotates, so every name is covered
     * within `ceil(equities / perCycle)` cycles without any single cycle issuing hundreds of
     * requests. [cycle] is any monotonically increasing counter, such as a run index.
     *
     * This flat form treats every non-index symbol as one undifferentiated tail, which is why
     * [tiers] and the [slice] overload below exist: a watchlist name and the 180th F&O stock
     * deserve very different revisit rates. Kept because it is still the right answer when a caller
     * genuinely has one flat list.
     */
    fun slice(
        allSymbols: List<String>,
        cycle: Long,
        equitiesPerCycle: Int = 12
    ): List<String> {
        if (equitiesPerCycle <= 0) return allSymbols
        val indices = CORE_INDICES.map(::canonical).toSet()
        val always = allSymbols.filter { canonical(it) in indices }
        val rotating = allSymbols.filter { canonical(it) !in indices }
        if (rotating.isEmpty()) return always
        return always + window(rotating, cycle, equitiesPerCycle)
    }

    /**
     * One rotating window into [items], advancing by a whole window per cycle.
     *
     * The step is `perCycle`, not 1. Stepping by [cycle] alone overlaps each window with the last
     * by all but one name, which stretched a full sweep of 54 equities from 5 cycles to 43 — over
     * three hours at a five-minute cadence. That was a real bug; it lives in one function now so it
     * cannot be reintroduced in a second place.
     */
    private fun window(items: List<String>, cycle: Long, perCycle: Int): List<String> {
        if (items.isEmpty() || perCycle <= 0) return emptyList()
        val size = minOf(perCycle, items.size)
        val start = (cycle * perCycle).mod(items.size.toLong()).toInt()
        return (0 until size).map { items[(start + it) % items.size] }
    }

    /**
     * The universe split by how often each part deserves to be looked at.
     *
     * Three tiers rather than two, because "index or not" was the wrong distinction. Under the flat
     * [slice] a watchlist symbol sat in the same rotation as the 180th F&O stock, so a symbol the
     * user had explicitly added was scanned about once every 105 minutes — and the large-cap core
     * fared no better. On a five-minute cadence that is not tracking a symbol, it is checking on it
     * twice a session.
     */
    data class ScanTiers(
        /** Scanned every cycle: the index underlyings, and whatever the user actually follows. */
        val everyCycle: List<String>,
        /** The large-cap core. Swept in a few cycles, so a signal is minutes old, not hours. */
        val core: List<String>,
        /** The rest of the F&O universe. Swept slowly; breadth matters more than latency here. */
        val tail: List<String>
    ) {
        val all: List<String> get() = everyCycle + core + tail
    }

    /**
     * Large caps scanned per cycle.
     *
     * Eighteen sweeps the 53-name core in three cycles — fifteen minutes — so a setup on a NIFTY 50
     * stock is found inside the life of even a SCALP tier setup.
     */
    const val CORE_PER_CYCLE = 18

    /**
     * F&O tail names scanned per cycle.
     *
     * Eight sweeps roughly 195 names in about 25 cycles, close to two hours — deliberately
     * unchanged from what the flat rotation already gave the tail. The latency budget freed up for
     * the core came from re-dividing the work, not from scanning the tail less.
     */
    const val TAIL_PER_CYCLE = 8

    /**
     * Splits the universe into [ScanTiers].
     *
     * [extraEquities] is the broker's F&O stock list. Anything in it that is also a large cap stays
     * in [ScanTiers.core] rather than being duplicated into the tail, so the core keeps its fast
     * sweep even though the scrip master also names those stocks.
     */
    fun tiers(
        watchlistSymbols: Collection<String> = emptyList(),
        extraEquities: Collection<String> = emptyList()
    ): ScanTiers {
        val seen = mutableSetOf<String>()
        val indices = CORE_INDICES.map(::canonical).filter(seen::add)
        // Six names, and the scan costs no API call — it reads cached candles — so putting the
        // commodities on every cycle is paid for in CPU alone. Their option *chains* are a separate
        // budget and still rotate; see ChainRefreshPlan.
        val commodities = CORE_COMMODITIES.map(::canonical).filter(seen::add)
        val watchlist = watchlistSymbols.map(::canonical).filter { it.isNotBlank() && seen.add(it) }
        val core = LARGE_CAP_SEED.map(::canonical).filter { seen.add(it) }
        // Sorted so the tail's rotation is stable across cycles; a window that reshuffles when the
        // user edits a watchlist would re-scan some names and skip others.
        val tail = extraEquities.map(::canonical)
            .filter { it.isNotBlank() && seen.add(it) }
            .sorted()
        return ScanTiers(everyCycle = indices + commodities + watchlist, core = core, tail = tail)
    }

    /**
     * Symbols to scan this cycle: everything in [ScanTiers.everyCycle], plus a fast window into the
     * core and a slow one into the tail.
     */
    fun slice(
        tiers: ScanTiers,
        cycle: Long,
        corePerCycle: Int = CORE_PER_CYCLE,
        tailPerCycle: Int = TAIL_PER_CYCLE
    ): List<String> = tiers.everyCycle +
        window(tiers.core, cycle, corePerCycle) +
        window(tiers.tail, cycle, tailPerCycle)

    /** Cycles to sweep every name in [tiers] once, so a caller can state the revisit interval. */
    fun cyclesToSweep(
        tiers: ScanTiers,
        corePerCycle: Int = CORE_PER_CYCLE,
        tailPerCycle: Int = TAIL_PER_CYCLE
    ): Int {
        val coreCycles = if (corePerCycle <= 0) 0 else ceilDiv(tiers.core.size, corePerCycle)
        val tailCycles = if (tailPerCycle <= 0) 0 else ceilDiv(tiers.tail.size, tailPerCycle)
        return maxOf(1, coreCycles, tailCycles)
    }

    private fun ceilDiv(a: Int, b: Int): Int = if (b <= 0) 0 else (a + b - 1) / b
}
