package com.example.domain.options

import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.SymbolNormalizer
import java.util.Locale

/**
 * Pure-Kotlin eligibility resolver determining which instruments and global benchmarks
 * have an active Option Chain, and normalizing any spot/futures/options symbol to its
 * canonical Option Chain underlying (e.g. `"NIFTY 50"` -> `"NIFTY"`, `"NIFTY27MAR24500CE"` -> `"NIFTY"`).
 *
 * Returns `null` for instruments without an option chain (e.g., Crypto, Forex, US/EU/Asia
 * global indices, volatility indices, Treasury yields, and non-F&O cash stocks).
 */
object OptionChainEligibility {

    private val INDEX_UNDERLYINGS: Set<String> = setOf(
        "NIFTY",
        "BANKNIFTY",
        "FINNIFTY",
        "MIDCPNIFTY",
        "SENSEX",
        "BANKEX"
    )

    private val MCX_OPTION_UNDERLYINGS: Set<String> = setOf(
        "CRUDEOIL",
        "NATURALGAS",
        "GOLD",
        "SILVER",
        "COPPER",
        "ZINC"
    )

    /**
     * Offline seed for the NSE F&O stock list.
     *
     * This is **not** the F&O list. NSE revises it periodically and it runs to roughly two hundred
     * names; these are the liquid ones, kept so that eligibility works before the scrip master has
     * downloaded and on a cold start with no network. Once the scrip master is loaded, the real list
     * comes from it — every underlying that actually has option contracts — via the `known`
     * parameter on [resolveUnderlyingForSymbol]. Prefer that path; a hand-maintained list of a
     * couple of hundred tickers is guaranteed to be wrong within a quarter.
     */
    val SEED_NSE_FO_STOCK_UNDERLYINGS: Set<String> = setOf(
        "RELIANCE", "HDFCBANK", "INFY", "TCS", "SBIN", "ICICIBANK", "AXISBANK",
        "KOTAKBANK", "LT", "ITC", "BHARTIARTL", "BAJFINANCE", "MARUTI",
        "TATAMOTORS", "TATASTEEL", "SUNPHARMA", "HCLTECH", "TITAN", "NTPC",
        "COALINDIA", "ONGC", "POWERGRID", "ADANIPORTS", "M&M", "TRENT", "HAL",
        "BEL", "DIXON", "WIPRO", "TECHM", "ASIANPAINT", "HINDUNILVR",
        "BAJAJFINSV", "ULTRACEMCO", "JSWSTEEL", "HINDALCO", "ADANIENT",
        "INDUSINDBK", "DRREDDY", "CIPLA", "DIVISLAB", "EICHERMOT", "HEROMOTOCO",
        "GRASIM", "NESTLEIND", "BRITANNIA", "APOLLOHOSP", "BPCL", "SHRIRAMFIN",
        "SBILIFE", "HDFCLIFE", "VEDL", "DLF", "PNB", "BANKBARODA", "CANBK",
        "ZOMATO"
    )

    private val GLOBAL_ALIAS_MAP: Map<String, String> = mapOf(
        "NIFTY 50" to "NIFTY",
        "GIFT NIFTY" to "NIFTY",
        "NIFTY50" to "NIFTY",
        "NIFTY BANK" to "BANKNIFTY",
        "BANK NIFTY" to "BANKNIFTY",
        "BSE SENSEX" to "SENSEX",
        "SENSEX 30" to "SENSEX",
        "CRUDE WTI" to "CRUDEOIL"
    )

    private val NON_OPTIONABLE_KEYWORDS: Set<String> = setOf(
        "VIX", "INDIA VIX", "US VIX", "USD/INR", "USDINR", "US 10Y",
        "DOW JONES", "NASDAQ", "S&P 500", "FTSE 100", "DAX", "CAC 40",
        "NIKKEI 225", "HANG SENG"
    )

    private val DERIVATIVE_SUFFIX_REGEX = Regex("(\\d{2}[A-Z]{3}.*|-FUT|-EQ|FUT)$")

    /**
     * Resolves the canonical Option Chain underlying for a domain [Instrument], or returns
     * `null` if this instrument does not have an Option Chain.
     */
    fun resolveUnderlying(instrument: Instrument, known: Set<String> = emptySet()): String? {
        if (instrument.segment == MarketSegment.CRYPTO ||
            instrument.segment == MarketSegment.FOREX ||
            instrument.segment == MarketSegment.US_STOCK
        ) {
            return null
        }

        // Any active NSE/BSE/MCX derivative contract maps to its base underlying
        if (instrument.type == InstrumentType.OPTIONS || instrument.type == InstrumentType.FUTURES) {
            val base = normalizeSymbol(instrument.symbol)
            return base.takeIf { it.isNotBlank() && it !in NON_OPTIONABLE_KEYWORDS }
        }

        return resolveUnderlyingForSymbol(instrument.symbol, known)
    }

    /**
     * Resolves the canonical Option Chain underlying for a raw [symbol] or global benchmark name
     * (e.g. `"NIFTY 50"`, `"RELIANCE"`, `"GOLD"`, `"BTCUSDT"`), returning `null` when ineligible.
     *
     * [known] is the live set of underlyings that actually have option contracts, taken from the
     * broker's scrip master. Pass it whenever it is available: it is authoritative, where
     * [SEED_NSE_FO_STOCK_UNDERLYINGS] is only a cold-start fallback. The two are unioned rather than
     * replaced, so a symbol the seed knows about is never *lost* because a scrip master download was
     * partial — an empty or half-loaded master must not make the whole app look optionless.
     */
    fun resolveUnderlyingForSymbol(symbol: String, known: Set<String> = emptySet()): String? {
        val trimmed = symbol.trim().uppercase(Locale.US)
        if (trimmed.isBlank()) return null
        if (trimmed in NON_OPTIONABLE_KEYWORDS) return null
        if (trimmed.endsWith("USDT") || trimmed.endsWith("USD") || trimmed.contains("/")) return null

        GLOBAL_ALIAS_MAP[trimmed]?.let { return it }

        val normalized = normalizeSymbol(trimmed)
        if (normalized in NON_OPTIONABLE_KEYWORDS) return null

        return when {
            normalized in INDEX_UNDERLYINGS -> normalized
            normalized in SEED_NSE_FO_STOCK_UNDERLYINGS -> normalized
            normalized in MCX_OPTION_UNDERLYINGS -> normalized
            normalized in known -> normalized
            else -> null
        }
    }

    /** Returns true iff [instrument] supports opening an Option Chain. */
    fun hasOptionChain(instrument: Instrument, known: Set<String> = emptySet()): Boolean =
        resolveUnderlying(instrument, known) != null

    /** Returns true iff [symbol] supports opening an Option Chain. */
    fun hasOptionChain(symbol: String, known: Set<String> = emptySet()): Boolean =
        resolveUnderlyingForSymbol(symbol, known) != null

    /** Index underlyings, which always have chains and are refreshed on every cycle. */
    val indexUnderlyings: Set<String> get() = INDEX_UNDERLYINGS

    /** MCX commodity underlyings with option contracts. */
    val mcxUnderlyings: Set<String> get() = MCX_OPTION_UNDERLYINGS

    private fun normalizeSymbol(raw: String): String {
        // Exchange-prefix stripping lives in SymbolNormalizer so that watchlist import and this
        // path cannot disagree about what counts as an exchange prefix.
        val strippedExchange = SymbolNormalizer.stripBrokerExchangePrefix(raw)
        GLOBAL_ALIAS_MAP[strippedExchange]?.let { return it }
        return strippedExchange.replace(DERIVATIVE_SUFFIX_REGEX, "").trim()
    }
}
