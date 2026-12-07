package com.example.domain.scan

import com.example.domain.model.MarketSegment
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
     * Large-cap NSE constituents scanned on every cycle.
     *
     * **This list is hand-maintained and currently holds 53 names, not exactly the index's 50.**
     * It was assembled from the project's own sector map rather than from an official feed, so
     * treat it as "the large caps worth scanning" and reconcile it against NSE's published
     * constituents before relying on the count.
     *
     * It is deliberately a constant rather than a fetch: a scan universe that silently empties
     * because a request failed is worse than one that is a few names out of date. A couple of extra
     * large caps cost one rotation slot each; a missing one costs every signal in it.
     */
    val NIFTY_50: List<String> = listOf(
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

    /** Everything scanned regardless of what the user has added. */
    val ALWAYS_ON: List<String> = (CORE_INDICES + NIFTY_50).distinct()

    /** Canonical form used for membership tests and de-duplication. */
    fun canonical(symbol: String): String = symbol.trim().uppercase(Locale.US)

    /**
     * Symbols to scan this cycle: the always-on core first, then any watchlist symbol not already
     * in it. Order is stable so a rotating refresh can slice the list deterministically.
     */
    fun resolve(watchlistSymbols: Collection<String> = emptyList()): List<String> {
        val core = ALWAYS_ON.map(::canonical)
        val seen = core.toMutableSet()
        val extra = watchlistSymbols
            .map(::canonical)
            .filter { it.isNotBlank() && seen.add(it) }
        return core + extra
    }

    /** True when the symbol is scanned even with an empty watchlist. */
    fun isAlwaysOn(symbol: String): Boolean = canonical(symbol) in ALWAYS_ON.map(::canonical).toSet()

    /**
     * Default segment for a scan symbol. Index underlyings that trade on BSE are tagged BSE; every
     * other name in the core universe is an NSE equity.
     */
    fun defaultSegment(symbol: String): MarketSegment = when (canonical(symbol)) {
        "SENSEX", "BANKEX" -> MarketSegment.BSE
        else -> MarketSegment.NSE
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
