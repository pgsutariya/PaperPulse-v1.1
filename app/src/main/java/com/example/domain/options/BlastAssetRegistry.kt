package com.example.domain.options

import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.strategy.GammaBlastSetup
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.max
import kotlin.math.round

enum class BlastAssetClass(val label: String, val shortLabel: String) {
    INDICES("Indices", "IDX"),
    STOCKS("Stocks", "STK"),
    MCX("MCX", "MCX"),
    CRYPTO("Crypto", "CRY"),
    FOREX("Forex", "FX")
}

enum class BlastExecutionVehicle(val label: String) {
    OPTION("OPTION"),
    FUTURES("FUTURES")
}

data class BlastInstrumentSpec(
    val symbol: String,
    val displayName: String,
    val assetClass: BlastAssetClass,
    val segment: MarketSegment,
    val strikeInterval: Double,
    val fallbackLotSize: Int,
    val sweetSpotLow: Double,
    val sweetSpotHigh: Double,
    val maxSpreadPct: Double,
    val minStrikeOi: Long,
    val defaultSpotFallback: Double,
    val supportsOptionsChain: Boolean,
    val is24x7: Boolean,
    val sessionOpenIst: LocalTime,
    val sessionCloseIst: LocalTime,
    val futuresFeeBpsPerLeg: Double = 2.0
) {
    val currencySymbol: String get() = segment.currencySymbol
    val isUsd: Boolean get() = segment.isUsdDenominated
}

data class HybridRouteDecision(
    val vehicle: BlastExecutionVehicle,
    val contractLabel: String,
    val reason: String,
    val spreadPct: Double,
    val maxSpreadPct: Double,
    val currencySymbol: String
)

/**
 * Dynamic Phase-3 contract metadata registry covering all 5 asset classes:
 * - Indian Indices (NSE/BSE)
 * - Stocks (NSE & US)
 * - Commodities (MCX)
 * - Crypto (Derivatives / Perps)
 * - Forex (Spot / Futures FX)
 *
 * UI symbol lists and background scanning are driven exclusively by the user's live Watchlist
 * (`MarketDataRepository.instruments`) via [watchlistSpecsFor] and [specForInstrument] — never
 * from a hardcoded list of stocks or coins.
 */
object BlastAssetRegistry {

    private val KNOWN_INDEX_SYMBOLS = setOf(
        "NIFTY", "NIFTY50", "NIFTY 50",
        "BANKNIFTY", "NIFTY BANK",
        "FINNIFTY", "NIFTY FIN SERVICE",
        "MIDCPNIFTY", "NIFTY MID SELECT",
        "NIFTYNXT50", "NIFTY NEXT 50",
        "SENSEX", "BSE SENSEX",
        "SENSEX50", "BSE SENSEX 50",
        "BANKEX", "BSE BANKEX",
        "INDIAVIX", "INDIA VIX"
    )

    /**
     * Full Nifty 50 constituent fallback used when the user's Watchlist has zero stocks.
     */
    private val NIFTY_50_STOCKS: List<String> = listOf(
        "HDFCBANK", "RELIANCE", "ICICIBANK", "INFY", "TCS",
        "BHARTIARTL", "ITC", "LT", "SBIN", "AXISBANK",
        "KOTAKBANK", "HINDUNILVR", "BAJFINANCE", "M&M", "SUNPHARMA",
        "MARUTI", "NTPC", "TITAN", "HCLTECH", "ULTRACEMCO",
        "TATASTEEL", "POWERGRID", "ONGC", "COALINDIA", "ADANIPORTS",
        "ADANIENT", "BAJAJFINSV", "ASIANPAINT", "JSWSTEEL", "HINDALCO",
        "GRASIM", "INDUSINDBK", "NESTLEIND", "DRREDDY", "CIPLA",
        "TECHM", "WIPRO", "EICHERMOT", "HEROMOTOCO", "BRITANNIA",
        "APOLLOHOSP", "DIVISLAB", "BPCL", "TATACONSUM", "SBILIFE",
        "HDFCLIFE", "SHRIRAMFIN", "TRENT", "BEL", "TATAMOTORS"
    )

    private fun nseBseIndexSpecs(asOfDate: LocalDate = LocalDate.now(IndexContractRegistry.IST_ZONE)): List<BlastInstrumentSpec> {
        val niftyLot = IndexContractRegistry.specFor("NIFTY", asOfDate).fallbackLotSize
        val sensexLot = IndexContractRegistry.specFor("SENSEX", asOfDate).fallbackLotSize
        return listOf(
            // All NSE Indices
            BlastInstrumentSpec("NIFTY", "Nifty 50", BlastAssetClass.INDICES, MarketSegment.NSE, 50.0, niftyLot, 12.0, 25.0, 4.0, 100_000L, 24_500.0, true, false, LocalTime.of(9, 15), LocalTime.of(15, 30)),
            BlastInstrumentSpec("BANKNIFTY", "Bank Nifty", BlastAssetClass.INDICES, MarketSegment.NSE, 100.0, IndexLotSize.forSymbolOrDefault("BANKNIFTY", 30), 30.0, 75.0, 4.5, 50_000L, 52_000.0, true, false, LocalTime.of(9, 15), LocalTime.of(15, 30)),
            BlastInstrumentSpec("FINNIFTY", "Fin Nifty", BlastAssetClass.INDICES, MarketSegment.NSE, 50.0, IndexLotSize.forSymbolOrDefault("FINNIFTY", 60), 12.0, 30.0, 4.5, 40_000L, 23_800.0, true, false, LocalTime.of(9, 15), LocalTime.of(15, 30)),
            BlastInstrumentSpec("MIDCPNIFTY", "Midcap Nifty", BlastAssetClass.INDICES, MarketSegment.NSE, 25.0, IndexLotSize.forSymbolOrDefault("MIDCPNIFTY", 120), 8.0, 22.0, 5.0, 30_000L, 12_600.0, true, false, LocalTime.of(9, 15), LocalTime.of(15, 30)),
            BlastInstrumentSpec("NIFTYNXT50", "Nifty Next 50", BlastAssetClass.INDICES, MarketSegment.NSE, 100.0, IndexLotSize.forSymbolOrDefault("NIFTYNXT50", 25), 35.0, 95.0, 5.5, 15_000L, 69_000.0, true, false, LocalTime.of(9, 15), LocalTime.of(15, 30)),
            // All BSE Indices
            BlastInstrumentSpec("SENSEX", "BSE Sensex", BlastAssetClass.INDICES, MarketSegment.BSE, 100.0, sensexLot, 45.0, 85.0, 6.0, 50_000L, 80_000.0, true, false, LocalTime.of(9, 15), LocalTime.of(15, 30)),
            BlastInstrumentSpec("BANKEX", "BSE Bankex", BlastAssetClass.INDICES, MarketSegment.BSE, 100.0, IndexLotSize.forSymbolOrDefault("BANKEX", 30), 30.0, 75.0, 6.0, 25_000L, 59_500.0, true, false, LocalTime.of(9, 15), LocalTime.of(15, 30)),
            BlastInstrumentSpec("SENSEX50", "BSE Sensex 50", BlastAssetClass.INDICES, MarketSegment.BSE, 50.0, IndexLotSize.forSymbolOrDefault("SENSEX50", 75), 14.0, 36.0, 6.0, 15_000L, 25_400.0, true, false, LocalTime.of(9, 15), LocalTime.of(15, 30))
        )
    }

    private fun mcxUniverseSpecs(): List<BlastInstrumentSpec> = listOf(
        // MCX Composite Indices (always available without Watchlist)
        BlastInstrumentSpec("MCXBULLDEX", "MCX Bullion Index", BlastAssetClass.MCX, MarketSegment.MCX, 100.0, 50, 90.0, 260.0, 5.5, 1_500L, 18_500.0, false, false, LocalTime.of(9, 0), LocalTime.of(23, 30)),
        BlastInstrumentSpec("MCXMETLDEX", "MCX Metal Index", BlastAssetClass.MCX, MarketSegment.MCX, 100.0, 50, 80.0, 240.0, 5.5, 1_000L, 17_200.0, false, false, LocalTime.of(9, 0), LocalTime.of(23, 30)),
        BlastInstrumentSpec("MCXENRGDEX", "MCX Energy Index", BlastAssetClass.MCX, MarketSegment.MCX, 50.0, 125, 25.0, 85.0, 6.0, 1_000L, 6_400.0, false, false, LocalTime.of(9, 0), LocalTime.of(23, 30)),
        // All 8 MCX Single-Commodity Indices / Benchmarks
        BlastInstrumentSpec("GOLD", "Gold", BlastAssetClass.MCX, MarketSegment.MCX, 100.0, 100, 180.0, 600.0, 5.0, 2_000L, 76_000.0, true, false, LocalTime.of(9, 0), LocalTime.of(23, 30)),
        BlastInstrumentSpec("SILVER", "Silver", BlastAssetClass.MCX, MarketSegment.MCX, 500.0, 30, 300.0, 1_100.0, 5.5, 1_500L, 90_000.0, true, false, LocalTime.of(9, 0), LocalTime.of(23, 30)),
        BlastInstrumentSpec("ALUMINIUM", "Aluminium", BlastAssetClass.MCX, MarketSegment.MCX, 5.0, 5000, 1.5, 6.0, 6.5, 500L, 240.0, false, false, LocalTime.of(9, 0), LocalTime.of(23, 30)),
        BlastInstrumentSpec("COPPER", "Copper", BlastAssetClass.MCX, MarketSegment.MCX, 10.0, 2500, 4.0, 14.0, 6.5, 1_000L, 820.0, true, false, LocalTime.of(9, 0), LocalTime.of(23, 30)),
        BlastInstrumentSpec("LEAD", "Lead", BlastAssetClass.MCX, MarketSegment.MCX, 2.5, 5000, 1.0, 5.0, 6.5, 500L, 180.0, false, false, LocalTime.of(9, 0), LocalTime.of(23, 30)),
        BlastInstrumentSpec("ZINC", "Zinc", BlastAssetClass.MCX, MarketSegment.MCX, 5.0, 5000, 2.0, 8.0, 6.5, 500L, 280.0, true, false, LocalTime.of(9, 0), LocalTime.of(23, 30)),
        BlastInstrumentSpec("CRUDEOIL", "Crude Oil", BlastAssetClass.MCX, MarketSegment.MCX, 100.0, 100, 35.0, 120.0, 5.5, 5_000L, 6_000.0, true, false, LocalTime.of(9, 0), LocalTime.of(23, 30)),
        BlastInstrumentSpec("NATURALGAS", "Natural Gas", BlastAssetClass.MCX, MarketSegment.MCX, 5.0, 1250, 4.0, 15.0, 6.5, 5_000L, 260.0, true, false, LocalTime.of(9, 0), LocalTime.of(23, 30))
    )

    private fun cryptoUniverseSpecs(): List<BlastInstrumentSpec> = listOf(
        BlastInstrumentSpec("BTCUSDT", "Bitcoin", BlastAssetClass.CRYPTO, MarketSegment.CRYPTO, 1000.0, 1, 250.0, 1_500.0, 4.0, 100L, 95_000.0, true, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 4.0),
        BlastInstrumentSpec("ETHUSDT", "Ethereum", BlastAssetClass.CRYPTO, MarketSegment.CRYPTO, 50.0, 1, 20.0, 120.0, 4.5, 100L, 3_400.0, true, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 4.0),
        BlastInstrumentSpec("SOLUSDT", "Solana", BlastAssetClass.CRYPTO, MarketSegment.CRYPTO, 5.0, 1, 2.0, 12.0, 5.5, 50L, 210.0, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 4.5),
        BlastInstrumentSpec("BNBUSDT", "BNB", BlastAssetClass.CRYPTO, MarketSegment.CRYPTO, 10.0, 1, 5.0, 25.0, 5.0, 50L, 650.0, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 4.5),
        BlastInstrumentSpec("XRPUSDT", "XRP", BlastAssetClass.CRYPTO, MarketSegment.CRYPTO, 0.1, 100, 0.02, 0.12, 5.5, 50L, 2.40, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 4.5),
        BlastInstrumentSpec("DOGEUSDT", "Dogecoin", BlastAssetClass.CRYPTO, MarketSegment.CRYPTO, 0.02, 1000, 0.005, 0.03, 6.0, 50L, 0.35, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 5.0),
        BlastInstrumentSpec("ADAUSDT", "Cardano", BlastAssetClass.CRYPTO, MarketSegment.CRYPTO, 0.05, 1000, 0.01, 0.06, 6.0, 50L, 0.95, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 5.0),
        BlastInstrumentSpec("AVAXUSDT", "Avalanche", BlastAssetClass.CRYPTO, MarketSegment.CRYPTO, 1.0, 10, 0.4, 2.5, 6.0, 50L, 42.0, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 5.0)
    )

    private fun forexUniverseSpecs(): List<BlastInstrumentSpec> = listOf(
        BlastInstrumentSpec("DXY", "US Dollar Index", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.5, 100, 0.1, 0.8, 2.5, 100L, 106.50, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 0.8),
        BlastInstrumentSpec("EURUSD", "EUR / USD", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.005, 10_000, 0.001, 0.006, 3.0, 100L, 1.0550, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 0.8),
        BlastInstrumentSpec("GBPUSD", "GBP / USD", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.005, 10_000, 0.001, 0.008, 3.5, 100L, 1.2650, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 0.8),
        BlastInstrumentSpec("USDJPY", "USD / JPY", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.5, 10_000, 0.1, 0.8, 3.5, 100L, 154.0, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 0.8),
        BlastInstrumentSpec("USDINR", "USD / INR", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.25, 1_000, 0.05, 0.25, 3.0, 100L, 84.80, false, true, LocalTime.of(9, 0), LocalTime.of(17, 0), futuresFeeBpsPerLeg = 1.0),
        BlastInstrumentSpec("EURINR", "EUR / INR", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.25, 1_000, 0.05, 0.30, 3.5, 100L, 89.50, false, true, LocalTime.of(9, 0), LocalTime.of(17, 0), futuresFeeBpsPerLeg = 1.0),
        BlastInstrumentSpec("GBPINR", "GBP / INR", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.25, 1_000, 0.05, 0.35, 3.5, 100L, 107.20, false, true, LocalTime.of(9, 0), LocalTime.of(17, 0), futuresFeeBpsPerLeg = 1.0),
        BlastInstrumentSpec("AUDUSD", "AUD / USD", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.005, 10_000, 0.001, 0.006, 3.5, 100L, 0.6450, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 0.8),
        BlastInstrumentSpec("USDCAD", "USD / CAD", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.005, 10_000, 0.001, 0.006, 3.5, 100L, 1.4050, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 0.8),
        BlastInstrumentSpec("USDCHF", "USD / CHF", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.005, 10_000, 0.001, 0.006, 3.5, 100L, 0.8850, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 0.8),
        BlastInstrumentSpec("XAUUSD", "Spot Gold FX", BlastAssetClass.FOREX, MarketSegment.FOREX, 10.0, 10, 4.0, 22.0, 3.0, 100L, 2_650.0, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 1.0),
        BlastInstrumentSpec("XAGUSD", "Spot Silver FX", BlastAssetClass.FOREX, MarketSegment.FOREX, 0.5, 100, 0.15, 0.90, 3.5, 100L, 31.20, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), futuresFeeBpsPerLeg = 1.0)
    )

    private fun templateSpecs(asOfDate: LocalDate = LocalDate.now(IndexContractRegistry.IST_ZONE)): List<BlastInstrumentSpec> =
        nseBseIndexSpecs(asOfDate) + mcxUniverseSpecs() + cryptoUniverseSpecs() + forexUniverseSpecs()

    fun isEligibleWatchlistInstrument(instrument: Instrument): Boolean {
        if (instrument.type == InstrumentType.OPTIONS) return false
        val u = instrument.symbol.trim().uppercase(Locale.US)
        if (u == "INDIAVIX" || u == "INDIA VIX" || u == "^INDIAVIX" || u == "VIX") return false
        return true
    }

    fun classifyAssetClass(instrument: Instrument): BlastAssetClass {
        return classifySymbol(instrument.symbol, instrument.segment)
    }

    fun classifySymbol(symbol: String, segment: MarketSegment): BlastAssetClass {
        val clean = symbol.trim().uppercase(Locale.US)
        return when (segment) {
            MarketSegment.MCX -> BlastAssetClass.MCX
            MarketSegment.CRYPTO -> BlastAssetClass.CRYPTO
            MarketSegment.FOREX -> BlastAssetClass.FOREX
            MarketSegment.US_STOCK -> BlastAssetClass.STOCKS
            MarketSegment.NSE, MarketSegment.BSE -> {
                if (clean in KNOWN_INDEX_SYMBOLS ||
                    clean.startsWith("NIFTY") ||
                    clean.startsWith("BANKNIFTY") ||
                    clean.startsWith("FINNIFTY") ||
                    clean.startsWith("MIDCPNIFTY") ||
                    clean.contains("SENSEX") ||
                    clean.contains("BANKEX")
                ) {
                    BlastAssetClass.INDICES
                } else {
                    BlastAssetClass.STOCKS
                }
            }
        }
    }

    data class BlastUniverseResult(
        val specs: List<BlastInstrumentSpec>,
        val sourceLabel: String
    )

    /**
     * Resolves the Blast scanner universe for each asset class:
     * - INDICES: All NSE & BSE indices (merged with any extra Watchlist index).
     * - STOCKS: User's Watchlist stocks; falls back to full Nifty 50 constituents when empty.
     * - MCX: Standalone MCX Indices + benchmark commodities (merged with Watchlist MCX items).
     * - CRYPTO: Standalone major Crypto universe (merged with Watchlist Crypto items).
     * - FOREX: Standalone DXY + major FX pairs/metals (merged with Watchlist Forex items).
     */
    fun resolveUniverseFor(
        assetClass: BlastAssetClass,
        instruments: List<Instrument>,
        asOfDate: LocalDate = LocalDate.now(IndexContractRegistry.IST_ZONE)
    ): BlastUniverseResult {
        val watchlistSpecs = watchlistSpecsFor(assetClass, instruments, asOfDate)
        return when (assetClass) {
            BlastAssetClass.INDICES -> {
                val base = nseBseIndexSpecs(asOfDate)
                BlastUniverseResult(
                    specs = mergePreferWatchlist(base, watchlistSpecs),
                    sourceLabel = "All NSE & BSE Indices"
                )
            }
            BlastAssetClass.STOCKS -> {
                if (watchlistSpecs.isNotEmpty()) {
                    BlastUniverseResult(
                        specs = watchlistSpecs,
                        sourceLabel = "Watchlist Stocks"
                    )
                } else {
                    val nifty50 = NIFTY_50_STOCKS.map { sym ->
                        BlastInstrumentSpec(
                            symbol = sym,
                            displayName = sym,
                            assetClass = BlastAssetClass.STOCKS,
                            segment = MarketSegment.NSE,
                            strikeInterval = 20.0,
                            fallbackLotSize = 250,
                            sweetSpotLow = 5.0,
                            sweetSpotHigh = 30.0,
                            maxSpreadPct = 5.5,
                            minStrikeOi = 10_000L,
                            defaultSpotFallback = 1_500.0,
                            supportsOptionsChain = true,
                            is24x7 = false,
                            sessionOpenIst = LocalTime.of(9, 15),
                            sessionCloseIst = LocalTime.of(15, 30)
                        )
                    }
                    BlastUniverseResult(
                        specs = nifty50,
                        sourceLabel = "Nifty 50 Fallback"
                    )
                }
            }
            BlastAssetClass.MCX -> BlastUniverseResult(
                specs = mergePreferWatchlist(mcxUniverseSpecs(), watchlistSpecs),
                sourceLabel = "MCX Indices & Core"
            )
            BlastAssetClass.CRYPTO -> BlastUniverseResult(
                specs = mergePreferWatchlist(cryptoUniverseSpecs(), watchlistSpecs),
                sourceLabel = "Crypto Universe"
            )
            BlastAssetClass.FOREX -> BlastUniverseResult(
                specs = mergePreferWatchlist(forexUniverseSpecs(), watchlistSpecs),
                sourceLabel = "Forex & DXY Universe"
            )
        }
    }

    private fun mergePreferWatchlist(
        base: List<BlastInstrumentSpec>,
        watchlist: List<BlastInstrumentSpec>
    ): List<BlastInstrumentSpec> {
        val byKey = LinkedHashMap<String, BlastInstrumentSpec>()
        for (spec in base) {
            byKey[canonicalKey(spec.symbol)] = spec
        }
        for (spec in watchlist) {
            val key = canonicalKey(spec.symbol)
            byKey[key] = spec
        }
        return byKey.values.toList()
    }

    private fun canonicalKey(raw: String): String {
        val clean = raw.trim().uppercase(Locale.US)
        return when {
            clean == "NIFTY 50" || clean == "NIFTY50" -> "NIFTY"
            clean == "NIFTY BANK" -> "BANKNIFTY"
            clean == "NIFTY FIN SERVICE" -> "FINNIFTY"
            clean == "NIFTY MID SELECT" -> "MIDCPNIFTY"
            clean == "NIFTY NEXT 50" -> "NIFTYNXT50"
            clean == "BSE SENSEX" -> "SENSEX"
            clean == "BSE SENSEX 50" -> "SENSEX50"
            clean == "BSE BANKEX" -> "BANKEX"
            clean.startsWith("CRUDE") -> "CRUDEOIL"
            clean.startsWith("NATURAL") || clean == "NATGAS" -> "NATURALGAS"
            clean.startsWith("ALUMIN") -> "ALUMINIUM"
            clean.startsWith("LEAD") -> "LEAD"
            clean.startsWith("ZINC") -> "ZINC"
            clean.startsWith("COPPER") -> "COPPER"
            clean.startsWith("GOLD") && !clean.contains("XAU") -> "GOLD"
            clean.startsWith("SILVER") && !clean.contains("XAG") -> "SILVER"
            else -> clean.replace("/", "").replace(" ", "")
        }
    }

    /**
     * Filters and maps the user's live Watchlist instruments into [BlastInstrumentSpec]s
     * for the requested [assetClass].
     */
    fun watchlistSpecsFor(
        assetClass: BlastAssetClass,
        instruments: List<Instrument>,
        asOfDate: LocalDate = LocalDate.now(IndexContractRegistry.IST_ZONE)
    ): List<BlastInstrumentSpec> {
        return instruments
            .asSequence()
            .filter(::isEligibleWatchlistInstrument)
            .filter { classifyAssetClass(it) == assetClass }
            .distinctBy { canonicalKey(it.symbol) }
            .map { specForInstrument(it, asOfDate) }
            .toList()
    }

    /**
     * Builds a [BlastInstrumentSpec] directly from a live Watchlist [Instrument], inheriting its
     * real symbol, segment, lot size, and LTP while applying contract defaults when known.
     */
    fun specForInstrument(
        instrument: Instrument,
        asOfDate: LocalDate = LocalDate.now(IndexContractRegistry.IST_ZONE)
    ): BlastInstrumentSpec {
        val clean = instrument.symbol.trim().uppercase(Locale.US)
        val assetClass = classifyAssetClass(instrument)
        val ltp = instrument.ltp.toDouble().takeIf { it > 0.0 } ?: 100.0
        val lot = instrument.lotSize.coerceAtLeast(1)

        val normalizedKey = canonicalKey(clean)

        templateSpecs(asOfDate).firstOrNull { canonicalKey(it.symbol) == normalizedKey }?.let { tpl ->
            return tpl.copy(
                symbol = clean,
                displayName = instrument.displayName.ifBlank { tpl.displayName },
                segment = instrument.segment,
                assetClass = assetClass,
                fallbackLotSize = if (instrument.lotSize > 1) instrument.lotSize else tpl.fallbackLotSize,
                defaultSpotFallback = ltp
            )
        }

        val strikeStep = estimateStrikeInterval(ltp, instrument.segment)
        val bandLow = (ltp * 0.004).coerceAtLeast(0.001)
        val bandHigh = (ltp * 0.018).coerceAtLeast(bandLow * 2.0)

        return when (assetClass) {
            BlastAssetClass.INDICES -> BlastInstrumentSpec(
                symbol = clean,
                displayName = instrument.displayName,
                assetClass = assetClass,
                segment = instrument.segment,
                strikeInterval = strikeStep,
                fallbackLotSize = lot,
                sweetSpotLow = bandLow,
                sweetSpotHigh = bandHigh,
                maxSpreadPct = if (instrument.segment == MarketSegment.BSE) 6.0 else 4.5,
                minStrikeOi = 25_000L,
                defaultSpotFallback = ltp,
                supportsOptionsChain = true,
                is24x7 = false,
                sessionOpenIst = LocalTime.of(9, 15),
                sessionCloseIst = LocalTime.of(15, 30)
            )
            BlastAssetClass.STOCKS -> {
                val isUs = instrument.segment == MarketSegment.US_STOCK
                BlastInstrumentSpec(
                    symbol = clean,
                    displayName = instrument.displayName,
                    assetClass = assetClass,
                    segment = instrument.segment,
                    strikeInterval = strikeStep,
                    fallbackLotSize = lot,
                    sweetSpotLow = bandLow,
                    sweetSpotHigh = bandHigh,
                    maxSpreadPct = if (isUs) 4.5 else 5.5,
                    minStrikeOi = if (isUs) 5_000L else 10_000L,
                    defaultSpotFallback = ltp,
                    supportsOptionsChain = true,
                    is24x7 = false,
                    sessionOpenIst = if (isUs) LocalTime.of(19, 0) else LocalTime.of(9, 15),
                    sessionCloseIst = if (isUs) LocalTime.of(1, 30) else LocalTime.of(15, 30),
                    futuresFeeBpsPerLeg = if (isUs) 1.5 else 2.0
                )
            }
            BlastAssetClass.MCX -> BlastInstrumentSpec(
                symbol = clean,
                displayName = instrument.displayName,
                assetClass = assetClass,
                segment = instrument.segment,
                strikeInterval = strikeStep,
                fallbackLotSize = lot,
                sweetSpotLow = bandLow,
                sweetSpotHigh = bandHigh,
                maxSpreadPct = 6.0,
                minStrikeOi = 1_500L,
                defaultSpotFallback = ltp,
                supportsOptionsChain = instrument.type != InstrumentType.STOCK,
                is24x7 = false,
                sessionOpenIst = LocalTime.of(9, 0),
                sessionCloseIst = LocalTime.of(23, 30)
            )
            BlastAssetClass.CRYPTO -> {
                val majorOptions = clean.startsWith("BTC") || clean.startsWith("ETH")
                BlastInstrumentSpec(
                    symbol = clean,
                    displayName = instrument.displayName,
                    assetClass = assetClass,
                    segment = instrument.segment,
                    strikeInterval = strikeStep,
                    fallbackLotSize = lot,
                    sweetSpotLow = bandLow,
                    sweetSpotHigh = bandHigh,
                    maxSpreadPct = if (majorOptions) 4.5 else 6.0,
                    minStrikeOi = if (majorOptions) 100L else 50L,
                    defaultSpotFallback = ltp,
                    supportsOptionsChain = majorOptions,
                    is24x7 = true,
                    sessionOpenIst = LocalTime.MIDNIGHT,
                    sessionCloseIst = LocalTime.of(23, 59),
                    futuresFeeBpsPerLeg = 4.0
                )
            }
            BlastAssetClass.FOREX -> BlastInstrumentSpec(
                symbol = clean,
                displayName = instrument.displayName,
                assetClass = assetClass,
                segment = instrument.segment,
                strikeInterval = strikeStep,
                fallbackLotSize = lot,
                sweetSpotLow = bandLow,
                sweetSpotHigh = bandHigh,
                maxSpreadPct = 3.5,
                minStrikeOi = 100L,
                defaultSpotFallback = ltp,
                supportsOptionsChain = false,
                is24x7 = true,
                sessionOpenIst = LocalTime.MIDNIGHT,
                sessionCloseIst = LocalTime.of(23, 59),
                futuresFeeBpsPerLeg = 0.8
            )
        }
    }

    private fun estimateStrikeInterval(price: Double, segment: MarketSegment): Double {
        if (segment == MarketSegment.FOREX && price < 10.0) return 0.005
        return when {
            price >= 50_000.0 -> 500.0
            price >= 20_000.0 -> 100.0
            price >= 5_000.0 -> 50.0
            price >= 1_000.0 -> 20.0
            price >= 250.0 -> 10.0
            price >= 50.0 -> 5.0
            price >= 10.0 -> 1.0
            else -> max(0.005, round(price * 100.0) / 10000.0)
        }
    }

    fun specFor(
        symbol: String,
        asOfDate: LocalDate = LocalDate.now(IndexContractRegistry.IST_ZONE)
    ): BlastInstrumentSpec {
        val clean = symbol.trim().uppercase(Locale.US)
        templateSpecs(asOfDate).firstOrNull { it.symbol.equals(clean, ignoreCase = true) }?.let { return it }
        return when {
            clean.contains("BTC") || clean.contains("ETH") || clean.contains("SOL") || clean.endsWith("USDT") ->
                BlastInstrumentSpec(clean, clean, BlastAssetClass.CRYPTO, MarketSegment.CRYPTO, 10.0, 1, 1.0, 100.0, 5.5, 50L, 100.0, clean.startsWith("BTC") || clean.startsWith("ETH"), true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), 4.5)
            clean.contains("EUR") || clean.contains("GBP") || clean.contains("JPY") || clean.contains("XAU") ->
                BlastInstrumentSpec(clean, clean, BlastAssetClass.FOREX, MarketSegment.FOREX, 0.01, 10_000, 0.001, 0.01, 3.5, 100L, 1.0, false, true, LocalTime.MIDNIGHT, LocalTime.of(23, 59), 0.8)
            clean.contains("CRUDE") || clean.contains("GOLD") || clean.contains("SILVER") || clean.contains("GAS") || clean.contains("COPPER") ->
                BlastInstrumentSpec(clean, clean, BlastAssetClass.MCX, MarketSegment.MCX, 100.0, 100, 20.0, 200.0, 6.0, 2_000L, 5_000.0, true, false, LocalTime.of(9, 0), LocalTime.of(23, 30))
            else -> BlastInstrumentSpec(clean, clean, BlastAssetClass.STOCKS, MarketSegment.NSE, 20.0, 1, 5.0, 25.0, 5.5, 10_000L, 1_000.0, true, false, LocalTime.of(9, 15), LocalTime.of(15, 30))
        }
    }

    fun isInSession(spec: BlastInstrumentSpec, nowIst: ZonedDateTime): Boolean {
        if (spec.is24x7) return true
        val t = nowIst.toLocalTime()
        return if (spec.sessionOpenIst.isBefore(spec.sessionCloseIst)) {
            !t.isBefore(spec.sessionOpenIst) && !t.isAfter(spec.sessionCloseIst)
        } else {
            // Wraps midnight (e.g., US market 19:00–01:30 IST)
            !t.isBefore(spec.sessionOpenIst) || !t.isAfter(spec.sessionCloseIst)
        }
    }

    /**
     * Asset-specific mandatory auto-square-off cutoff (10 minutes prior to settlement).
     * Returns null for 24/7 markets (Crypto / Forex spot).
     */
    fun squareOffTimeIst(spec: BlastInstrumentSpec): LocalTime? = when {
        spec.is24x7 -> null
        spec.segment == MarketSegment.MCX -> LocalTime.of(23, 20)
        spec.segment == MarketSegment.US_STOCK -> LocalTime.of(1, 20)
        else -> LocalTime.of(15, 20) // NSE / BSE
    }
}

/**
 * Deterministic Hybrid Option-vs-Futures Execution Router.
 * Automatically switches to Futures / Perpetual when:
 * - The instrument has no reliable option chain (e.g., Forex, Crypto alts, Copper)
 * - Option bid-ask spread blows past `maxSpreadPct`
 * - Strike OI is below the liquidity floor
 * - The dominant Blast regime favors linear delta (e.g., Vanna recovery / Squeeze with wide spreads)
 */
object HybridExecutionRouter {

    fun route(
        spec: BlastInstrumentSpec,
        spot: Double,
        direction: Int,
        setup: GammaBlastSetup?,
        hasLiveOptionChain: Boolean,
        estimatedSpreadPct: Double,
        atmStrikeOi: Long
    ): HybridRouteDecision {
        val dirOpt = if (direction >= 0) "CE" else "PE"
        val dirFut = if (direction >= 0) "LONG FUT" else "SHORT FUT"
        val roundedStrike = if (spec.strikeInterval >= 1.0) {
            (kotlin.math.round(spot / spec.strikeInterval) * spec.strikeInterval).toInt().toString()
        } else {
            String.format(Locale.US, "%.4f", kotlin.math.round(spot / spec.strikeInterval) * spec.strikeInterval)
        }

        val optionPreferred = spec.supportsOptionsChain && hasLiveOptionChain
        val spreadBlownOut = estimatedSpreadPct > spec.maxSpreadPct
        val oiTooThin = hasLiveOptionChain && atmStrikeOi in 1 until spec.minStrikeOi
        val linearRegimeFallback = setup == GammaBlastSetup.VANNA_BLAST && estimatedSpreadPct > spec.maxSpreadPct * 0.70

        return when {
            !spec.supportsOptionsChain -> HybridRouteDecision(
                vehicle = BlastExecutionVehicle.FUTURES,
                contractLabel = "${spec.symbol} $dirFut",
                reason = "${spec.assetClass.label} routes directly to linear Futures / FX",
                spreadPct = estimatedSpreadPct,
                maxSpreadPct = spec.maxSpreadPct,
                currencySymbol = spec.currencySymbol
            )
            !hasLiveOptionChain -> HybridRouteDecision(
                vehicle = BlastExecutionVehicle.FUTURES,
                contractLabel = "${spec.symbol} $dirFut",
                reason = "No live option chain available — auto-routed to Futures",
                spreadPct = estimatedSpreadPct,
                maxSpreadPct = spec.maxSpreadPct,
                currencySymbol = spec.currencySymbol
            )
            spreadBlownOut -> HybridRouteDecision(
                vehicle = BlastExecutionVehicle.FUTURES,
                contractLabel = "${spec.symbol} $dirFut",
                reason = "Option spread ${String.format(Locale.US, "%.1f", estimatedSpreadPct)}% > ${String.format(Locale.US, "%.1f", spec.maxSpreadPct)}% cap — routed to Futures",
                spreadPct = estimatedSpreadPct,
                maxSpreadPct = spec.maxSpreadPct,
                currencySymbol = spec.currencySymbol
            )
            oiTooThin -> HybridRouteDecision(
                vehicle = BlastExecutionVehicle.FUTURES,
                contractLabel = "${spec.symbol} $dirFut",
                reason = "Thin option OI ($atmStrikeOi < ${spec.minStrikeOi}) — routed to Futures",
                spreadPct = estimatedSpreadPct,
                maxSpreadPct = spec.maxSpreadPct,
                currencySymbol = spec.currencySymbol
            )
            linearRegimeFallback -> HybridRouteDecision(
                vehicle = BlastExecutionVehicle.FUTURES,
                contractLabel = "${spec.symbol} $dirFut",
                reason = "Vanna recovery with elevated spread — linear Futures preferred",
                spreadPct = estimatedSpreadPct,
                maxSpreadPct = spec.maxSpreadPct,
                currencySymbol = spec.currencySymbol
            )
            else -> HybridRouteDecision(
                vehicle = BlastExecutionVehicle.OPTION,
                contractLabel = "${spec.symbol} $roundedStrike$dirOpt",
                reason = if (optionPreferred) "Spread & OI healthy — routed to Options" else "Options ready",
                spreadPct = estimatedSpreadPct,
                maxSpreadPct = spec.maxSpreadPct,
                currencySymbol = spec.currencySymbol
            )
        }
    }
}
