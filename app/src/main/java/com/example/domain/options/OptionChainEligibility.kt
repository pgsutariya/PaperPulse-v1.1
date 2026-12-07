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

    private val NSE_FO_STOCK_UNDERLYINGS: Set<String> = setOf(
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
    fun resolveUnderlying(instrument: Instrument): String? {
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

        return resolveUnderlyingForSymbol(instrument.symbol)
    }

    /**
     * Resolves the canonical Option Chain underlying for a raw [symbol] or global benchmark name
     * (e.g. `"NIFTY 50"`, `"RELIANCE"`, `"GOLD"`, `"BTCUSDT"`), returning `null` when ineligible.
     */
    fun resolveUnderlyingForSymbol(symbol: String): String? {
        val trimmed = symbol.trim().uppercase(Locale.US)
        if (trimmed.isBlank()) return null
        if (trimmed in NON_OPTIONABLE_KEYWORDS) return null
        if (trimmed.endsWith("USDT") || trimmed.endsWith("USD") || trimmed.contains("/")) return null

        GLOBAL_ALIAS_MAP[trimmed]?.let { return it }

        val normalized = normalizeSymbol(trimmed)
        if (normalized in NON_OPTIONABLE_KEYWORDS) return null

        return when {
            normalized in INDEX_UNDERLYINGS -> normalized
            normalized in NSE_FO_STOCK_UNDERLYINGS -> normalized
            normalized in MCX_OPTION_UNDERLYINGS -> normalized
            else -> null
        }
    }

    /** Returns true iff [instrument] supports opening an Option Chain. */
    fun hasOptionChain(instrument: Instrument): Boolean = resolveUnderlying(instrument) != null

    /** Returns true iff [symbol] supports opening an Option Chain. */
    fun hasOptionChain(symbol: String): Boolean = resolveUnderlyingForSymbol(symbol) != null

    private fun normalizeSymbol(raw: String): String {
        // Exchange-prefix stripping lives in SymbolNormalizer so that watchlist import and this
        // path cannot disagree about what counts as an exchange prefix.
        val strippedExchange = SymbolNormalizer.stripBrokerExchangePrefix(raw)
        GLOBAL_ALIAS_MAP[strippedExchange]?.let { return it }
        return strippedExchange.replace(DERIVATIVE_SUFFIX_REGEX, "").trim()
    }
}
