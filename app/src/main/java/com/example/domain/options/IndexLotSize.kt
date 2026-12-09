package com.example.domain.options

import java.util.Locale

/**
 * Last-resort lot sizes for index and commodity derivatives, keyed by the index name a trading
 * symbol starts with.
 *
 * These are a fallback, never the source of truth. The broker's scrip master carries a `lotsize`
 * field for every contract, and that field is what the app uses whenever it is present; this table
 * only answers when the scrip master is silent or the caller has no contract in hand at all (a
 * strategy preset built before a chain has loaded, the ratio lab's what-if sizing).
 *
 * A hardcoded table of lot sizes goes stale by nature: the exchanges re-cut them whenever an index
 * drifts far enough from the minimum contract value SEBI mandates, and the app has no way to know
 * it happened. The numbers below were last checked against the exchange lot-size lists on
 * [AS_OF_DATE]. Three had already drifted by then — NIFTY had been 75 and FINNIFTY 65 since the
 * November 2024 re-cut, both reduced with the January 2026 contracts, and SENSEX steps up with the
 * January 2027 series. Anyone reading this later should assume the same has happened again.
 *
 * Lookup is longest-prefix-wins rather than first-match-wins. The distinction matters: every index
 * name here that another one starts with — NIFTY under NIFTYNXT50, SENSEX under SENSEX50 — would be
 * stolen by the shorter name under a plain ordered scan, handing NIFTYNXT50 a lot of 65 instead of
 * 25. Making the resolution order a property of the key lengths rather than of the declaration
 * order means adding an index cannot reintroduce that bug.
 */
object IndexLotSize {

    /** The date the values in this table were last checked against the exchanges' own lists. */
    const val AS_OF_DATE: String = "2026-12-09"

    /**
     * Lot size per index name.
     *
     * SENSEX is the one judgement call in the table. The exchange moved it from 20 to 25 with the
     * January 2027 series, so no single number is right for every contract currently listed; 25 is
     * here because it is right for every series from January 2027 on, and the December 2026
     * contracts it is wrong for expire within weeks of [AS_OF_DATE].
     */
    private val BY_INDEX: Map<String, Int> = mapOf(
        "NIFTY" to 65,
        "BANKNIFTY" to 30,
        "FINNIFTY" to 60,
        "MIDCPNIFTY" to 120,
        "NIFTYNXT50" to 25,
        "SENSEX" to 25,
        "SENSEX50" to 75,
        "BANKEX" to 30,
        "CRUDEOIL" to 100
    )

    private val INDEX_NAMES_LONGEST_FIRST: List<String> =
        BY_INDEX.keys.sortedByDescending { it.length }

    /** Index names this table knows a lot size for. */
    val knownIndexNames: Set<String> get() = BY_INDEX.keys

    /** The whole table, for tests that pin the values and the resolution order. */
    val lotSizesByIndex: Map<String, Int> get() = BY_INDEX

    /**
     * The fallback lot size for [symbol], or null when no index name matches.
     *
     * [symbol] may be a bare underlying (`"NIFTY"`) or a full contract symbol
     * (`"NIFTY26DEC24000CE"`, `"BANKNIFTY26DECFUT"`) — both resolve to the same entry.
     */
    fun forSymbol(symbol: String): Int? {
        val upper = symbol.trim().uppercase(Locale.ROOT)
        if (upper.isEmpty()) return null
        val match = INDEX_NAMES_LONGEST_FIRST.firstOrNull { upper.startsWith(it) } ?: return null
        return BY_INDEX[match]
    }

    /** [forSymbol], falling back to [default] for a symbol no index name matches. */
    fun forSymbolOrDefault(symbol: String, default: Int = 1): Int = forSymbol(symbol) ?: default
}
