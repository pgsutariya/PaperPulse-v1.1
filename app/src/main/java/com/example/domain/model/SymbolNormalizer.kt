package com.example.domain.model

import java.util.Locale

/**
 * Single source of truth for pulling an app symbol out of however a symbol happened to be written.
 *
 * Two callers with two different needs share the prefix list here instead of keeping private
 * copies. [com.example.domain.options.OptionChainEligibility] needs the Indian broker prefixes that
 * the app's own symbols use; watchlist import needs those plus the venue prefixes and country
 * suffixes other charting platforms write (`BINANCE:BTCUSDT`, `RELIANCE.NS`). Duplicated lists
 * drift, and a symbol that normalises one way for option eligibility and another way for import is
 * a bug that is invisible from either call site.
 */
object SymbolNormalizer {

    /**
     * Exchange prefixes that appear in the app's own symbols and in Angel One's feed.
     *
     * Deliberately only the Indian broker set: [stripBrokerExchangePrefix] is used on the option
     * eligibility path, where widening the list would silently change which symbols resolve to an
     * underlying.
     */
    val BROKER_EXCHANGE_PREFIXES: List<String> = listOf("NSE:", "BSE:", "NFO:", "BFO:", "MCX:")

    /**
     * Venues the app can map to a segment. Used when an imported row carries its exchange in a
     * second CSV column rather than as a `EXCHANGE:SYMBOL` prefix.
     */
    val KNOWN_VENUES: Set<String> = setOf(
        "NSE", "BSE", "NFO", "BFO", "MCX", "NSEIX",
        "BINANCE", "COINBASE", "BITSTAMP", "BYBIT", "OKX", "KRAKEN", "CRYPTO",
        "NASDAQ", "NYSE", "AMEX", "ARCA", "BATS", "CBOE",
        "FX", "FX_IDC", "OANDA", "FOREXCOM", "SAXO",
        "COMEX", "NYMEX", "CME", "CBOT"
    )

    /** Yahoo-style country suffixes, as written by Yahoo Finance and several screener exports. */
    private val COUNTRY_SUFFIX_VENUES: Map<String, String> = mapOf(
        ".NS" to "NSE",
        ".NSE" to "NSE",
        ".BO" to "BSE",
        ".BSE" to "BSE"
    )

    /** `EXCHANGE:` heads are accepted on shape, so an unlisted venue still parses as a venue. */
    private val VENUE_SHAPE = Regex("^[A-Z0-9_]{2,12}$")

    /**
     * Upper-cases [raw] and strips the broker exchange prefixes from it.
     *
     * Behaviour-preserving extraction of what `OptionChainEligibility` did inline, so both callers
     * agree on what "strip the exchange" means.
     */
    fun stripBrokerExchangePrefix(raw: String): String {
        var out = raw.trim().uppercase(Locale.US)
        for (prefix in BROKER_EXCHANGE_PREFIXES) {
            out = out.removePrefix(prefix)
        }
        return out.trim()
    }

    /** A symbol split into the venue it was written against (if any) and the bare ticker. */
    data class VenueQualified(val venue: String?, val symbol: String)

    /**
     * Splits an externally written symbol into venue and bare ticker, upper-casing both.
     *
     * Handles the three forms imports actually arrive in: `NSE:RELIANCE` (TradingView and most
     * platforms), `RELIANCE.NS` (Yahoo and screeners), and a bare `RELIANCE`. An unrecognised
     * prefix such as `MIL:ENI` is still reported as a venue rather than mangled into the ticker —
     * the symbol then fails to resolve and gets reported as unknown, which is the truthful outcome.
     */
    fun splitVenue(raw: String): VenueQualified {
        val upper = raw.trim().removePrefix("\uFEFF").trim().uppercase(Locale.US)
        if (upper.isEmpty()) return VenueQualified(null, "")

        var venue: String? = null
        var body = upper

        val colon = body.indexOf(':')
        if (colon > 0) {
            val head = body.substring(0, colon)
            if (VENUE_SHAPE.matches(head)) {
                venue = head
                body = body.substring(colon + 1).trim()
            }
        }

        for ((suffix, suffixVenue) in COUNTRY_SUFFIX_VENUES) {
            if (body.length > suffix.length && body.endsWith(suffix)) {
                body = body.removeSuffix(suffix)
                if (venue == null) venue = suffixVenue
                break
            }
        }

        // The broker's raw NSE cash trading symbol carries "-EQ"; the app's own symbol never does.
        if (body.endsWith("-EQ")) {
            body = body.removeSuffix("-EQ")
        }

        return VenueQualified(venue, body.trim())
    }
}
