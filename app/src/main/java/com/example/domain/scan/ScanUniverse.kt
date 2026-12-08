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

    /** Index underlyings scanned on every cycle. */
    val CORE_INDICES: List<String> = listOf(
        "NIFTY",
        "BANKNIFTY",
        "FINNIFTY",
        "MIDCPNIFTY",
        "SENSEX",
        "BANKEX"
    )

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

    /** Everything scanned regardless of what the user has added. */
    val ALWAYS_ON: List<String> = (CORE_INDICES + LARGE_CAP_SEED).distinct()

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
            name == "SENSEX" || name == "BANKEX" -> MarketSegment.BSE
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
        val size = minOf(equitiesPerCycle, rotating.size)
        // The window advances by a whole slice per cycle, not by one symbol. Stepping by `cycle`
        // alone overlaps each window with the last by all but one name, which stretches a full sweep
        // of 54 equities from 5 cycles to 43 — over three hours at a five-minute cadence.
        val start = (cycle * equitiesPerCycle).mod(rotating.size.toLong()).toInt()
        val picked = (0 until size).map { rotating[(start + it) % rotating.size] }
        return always + picked
    }
}
