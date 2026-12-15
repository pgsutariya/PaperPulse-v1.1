package com.example.domain.options

import com.example.domain.model.MarketSegment
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** Trade execution style for mapping a 5m footprint signal into an option contract. */
enum class FootprintOptionStyle(val label: String, val shortLabel: String) {
    SNIPER("Sniper (1–2 ITM)", "Sniper"),
    SCALP("Scalp (ATM)", "Scalp")
}

/** Session / expiry regime used by the Strike Selection Matrix. */
enum class FootprintExpiryRegime(val label: String) {
    NON_EXPIRY_SNIPER("Sniper · Non-Expiry"),
    SCALP_ANY_DAY("Scalp · Any Session"),
    EXPIRY_MORNING("Expiry AM (9:30–13:00)"),
    EXPIRY_AFTERNOON_GAMMA("Expiry PM Gamma (13:30–15:15)"),
    STOCK_FNO_MONTHLY("Stock F&O · Monthly"),
    CASH_EQUITY_SPOT("Cash Equity · 1:1 Δ"),
    CRYPTO_PERP_SESSION("Crypto Perp · 24/7"),
    FOREX_CME_OVERLAP("FX · CME Futures Proxy"),
    INR_CURRENCY_CDS("NSE CDS · Currency F&O")
}

/** Asset-class execution mode so every market renders an accurate, honest execution plan. */
enum class FootprintExecutionMode(val headerTitle: String) {
    INDEX_OPTIONS("OPTION EXECUTION"),
    MCX_OPTIONS("MCX OPTION EXECUTION"),
    STOCK_FNO("STOCK F&O EXECUTION"),
    CASH_EQUITY("CASH EQUITY EXECUTION"),
    CRYPTO_PERP("CRYPTO PERP EXECUTION"),
    INR_CURRENCY_FNO("CDS CURRENCY EXECUTION"),
    FOREX_CME_PROXY("FX · CME PROXY EXECUTION")
}

/** Complete execution plan & 1R drawdown estimate derived from a 5m Footprint setup. */
data class FootprintOptionPlan(
    val underlying: String,
    val style: FootprintOptionStyle,
    val regime: FootprintExpiryRegime,
    val isLong: Boolean,
    val optionType: String, // "CE", "PE", "PERP", "SPOT", or "EQ"
    val strikeInterval: Double,
    val atmStrike: Double,
    val primaryStrike: Double,
    val secondaryStrike: Double?,
    val strikeDistanceLabel: String,
    val targetDeltaRangeLabel: String,
    val estimatedDelta: Double,
    val futuresStopPoints: Double,
    val expectedOptionLossPoints: Double,
    val spreadThetaBufferPoints: Double,
    val totalEstimatedOptionRiskPoints: Double,
    val limitOrderOnly: Boolean,
    val liquidityWindowOk: Boolean,
    val liquidityWarning: String?,
    val executionRule: String,
    val rationale: String,
    val executionMode: FootprintExecutionMode = FootprintExecutionMode.INDEX_OPTIONS,
    val unitLabel: String = "pts",
    val venueProxyLabel: String? = null,
    val alternateInstrumentNote: String? = null,
    val hasOptionOverlay: Boolean = true
) {
    val primaryContractLabel: String
        get() = when (executionMode) {
            FootprintExecutionMode.CASH_EQUITY ->
                "$underlying CASH ${if (isLong) "LONG" else "SHORT"}"
            FootprintExecutionMode.FOREX_CME_PROXY ->
                "$underlying ${if (isLong) "LONG" else "SHORT"}"
            FootprintExecutionMode.CRYPTO_PERP ->
                if (hasOptionOverlay && primaryStrike > 0.0) {
                    "${formatStrike(primaryStrike)} $optionType"
                } else {
                    "${underlying}USDT.P ${if (isLong) "LONG" else "SHORT"}"
                }
            else -> "${formatStrike(primaryStrike)} $optionType"
        }

    val secondaryContractLabel: String?
        get() = if (hasOptionOverlay && secondaryStrike != null && secondaryStrike > 0.0) {
            "${formatStrike(secondaryStrike)} $optionType"
        } else {
            null
        }

    val contractSummary: String
        get() = when {
            executionMode == FootprintExecutionMode.CRYPTO_PERP && hasOptionOverlay ->
                "${underlying}USDT.P · Opt $primaryContractLabel" +
                    (secondaryContractLabel?.let { " / $it" } ?: "")
            executionMode == FootprintExecutionMode.FOREX_CME_PROXY && venueProxyLabel != null ->
                "$primaryContractLabel · Read $venueProxyLabel"
            else -> buildString {
                append(primaryContractLabel)
                secondaryContractLabel?.let { append(" / $it") }
            }
        }

    val stopMetricLabel: String
        get() = when (executionMode) {
            FootprintExecutionMode.CASH_EQUITY -> "Spot SL"
            FootprintExecutionMode.CRYPTO_PERP -> "Perp SL"
            FootprintExecutionMode.FOREX_CME_PROXY -> "Structure SL"
            else -> "Futures SL"
        }

    val riskMetricLabel: String
        get() = when {
            !hasOptionOverlay -> "1R Risk"
            executionMode == FootprintExecutionMode.CRYPTO_PERP -> "1R Opt Risk"
            else -> "1R Opt Risk"
        }

    companion object {
        internal fun formatStrike(strike: Double): String {
            val roundedInt = strike.roundToInt().toDouble()
            return when {
                abs(strike - roundedInt) < 0.005 ->
                    String.format(Locale.US, "%,d", strike.roundToInt())
                abs(strike * 10.0 - (strike * 10.0).roundToInt().toDouble()) < 0.005 ->
                    String.format(Locale.US, "%,.1f", strike)
                else ->
                    String.format(Locale.US, "%,.2f", strike)
            }
        }

        internal fun formatMetric(value: Double, unit: String): String {
            val formatted = when {
                unit == "$" && value >= 100.0 -> String.format(Locale.US, "$%,.0f", value)
                unit == "$" -> String.format(Locale.US, "$%.2f", value)
                value >= 100.0 -> String.format(Locale.US, "%.0f", value)
                value >= 1.0 -> String.format(Locale.US, "%.1f", value)
                else -> String.format(Locale.US, "%.2f", value)
            }
            return if (unit == "$") formatted else "$formatted $unit"
        }
    }
}

/**
 * Pure-Kotlin multi-market mapper converting a 5-minute Volume Footprint absorption / Whale Pivot /
 * Delta Flip setup into the right execution instrument, liquid strike & Delta band (where options
 * exist), CME Futures proxy (for spot FX), and exact 1R drawdown estimate across:
 *
 * - **All Indian Indices (NSE & BSE):** NIFTY, BANKNIFTY, FINNIFTY, MIDCPNIFTY, NIFTYNXT50,
 *   SENSEX, BANKEX, SENSEX50.
 * - **All MCX Commodities:** CRUDEOIL, NATURALGAS, GOLD, SILVER, COPPER, ZINC.
 * - **Indian Stocks (F&O Stocks, Stock Futures, Stock Options, and Cash-Only Stocks).**
 * - **US Equities** (Cash 1:1 Δ execution).
 * - **Crypto Markets** (Perpetual Futures 1:1 Δ + liquid BTC/ETH option overlay).
 * - **Currency / Forex** (NSE CDS INR pairs with options/futures + Global FX with CME Futures proxy).
 */
object FootprintOptionStrikeMapper {

    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    private val DERIVATIVE_SUFFIX_REGEX = Regex(
        "(\\d{2}[A-Z]{3}\\d{0,2}(?:FUT|\\d+(?:\\.\\d+)?(?:CE|PE))|-FUT|-EQ|FUT)$"
    )

    private data class InstrumentSpec(
        val canonicalUnderlying: String,
        val strikeInterval: Double,
        val expiryDayOfWeek: DayOfWeek?,
        val limitOrderOnly: Boolean,
        val spreadThetaBuffer: Double,
        val maxItmStrikes: Int,
        val executionMode: FootprintExecutionMode = FootprintExecutionMode.INDEX_OPTIONS,
        val isMcxBullion: Boolean = false,
        val isMcxEnergy: Boolean = false,
        val isMcxBaseMetal: Boolean = false,
        val isBseIndex: Boolean = false,
        val isInrCurrency: Boolean = false
    )

    private data class ForexProxySpec(
        val canonicalPair: String,
        val cmeProxy: String,
        val pipSize: Double,
        val unitLabel: String,
        val spreadBufferInUnits: Double,
        val isSpotMetal: Boolean = false
    )

    private val SPECS: Map<String, InstrumentSpec> = mapOf(
        // NSE Indices
        "NIFTY" to InstrumentSpec(
            canonicalUnderlying = "NIFTY",
            strikeInterval = 50.0,
            expiryDayOfWeek = DayOfWeek.THURSDAY,
            limitOrderOnly = false,
            spreadThetaBuffer = 1.5,
            maxItmStrikes = 2
        ),
        "BANKNIFTY" to InstrumentSpec(
            canonicalUnderlying = "BANKNIFTY",
            strikeInterval = 100.0,
            expiryDayOfWeek = DayOfWeek.WEDNESDAY,
            limitOrderOnly = false,
            spreadThetaBuffer = 2.0,
            maxItmStrikes = 2
        ),
        "FINNIFTY" to InstrumentSpec(
            canonicalUnderlying = "FINNIFTY",
            strikeInterval = 50.0,
            expiryDayOfWeek = DayOfWeek.TUESDAY,
            limitOrderOnly = true,
            spreadThetaBuffer = 2.0,
            maxItmStrikes = 1
        ),
        "MIDCPNIFTY" to InstrumentSpec(
            canonicalUnderlying = "MIDCPNIFTY",
            strikeInterval = 25.0,
            expiryDayOfWeek = DayOfWeek.MONDAY,
            limitOrderOnly = true,
            spreadThetaBuffer = 1.5,
            maxItmStrikes = 1
        ),
        "NIFTYNXT50" to InstrumentSpec(
            canonicalUnderlying = "NIFTYNXT50",
            strikeInterval = 100.0,
            expiryDayOfWeek = null,
            limitOrderOnly = true,
            spreadThetaBuffer = 3.0,
            maxItmStrikes = 1
        ),
        // BSE Indices
        "SENSEX" to InstrumentSpec(
            canonicalUnderlying = "SENSEX",
            strikeInterval = 100.0,
            expiryDayOfWeek = DayOfWeek.FRIDAY,
            limitOrderOnly = true,
            spreadThetaBuffer = 2.5,
            maxItmStrikes = 1,
            isBseIndex = true
        ),
        "BANKEX" to InstrumentSpec(
            canonicalUnderlying = "BANKEX",
            strikeInterval = 100.0,
            expiryDayOfWeek = DayOfWeek.MONDAY,
            limitOrderOnly = true,
            spreadThetaBuffer = 3.0,
            maxItmStrikes = 1,
            isBseIndex = true
        ),
        "SENSEX50" to InstrumentSpec(
            canonicalUnderlying = "SENSEX50",
            strikeInterval = 50.0,
            expiryDayOfWeek = null,
            limitOrderOnly = true,
            spreadThetaBuffer = 2.5,
            maxItmStrikes = 1,
            isBseIndex = true
        ),
        // MCX Commodities
        "CRUDEOIL" to InstrumentSpec(
            canonicalUnderlying = "CRUDEOIL",
            strikeInterval = 50.0,
            expiryDayOfWeek = null,
            limitOrderOnly = true,
            spreadThetaBuffer = 2.0,
            maxItmStrikes = 2,
            executionMode = FootprintExecutionMode.MCX_OPTIONS,
            isMcxEnergy = true
        ),
        "NATURALGAS" to InstrumentSpec(
            canonicalUnderlying = "NATURALGAS",
            strikeInterval = 5.0,
            expiryDayOfWeek = null,
            limitOrderOnly = true,
            spreadThetaBuffer = 0.5,
            maxItmStrikes = 1,
            executionMode = FootprintExecutionMode.MCX_OPTIONS,
            isMcxEnergy = true
        ),
        "GOLD" to InstrumentSpec(
            canonicalUnderlying = "GOLD",
            strikeInterval = 100.0,
            expiryDayOfWeek = null,
            limitOrderOnly = true,
            spreadThetaBuffer = 3.0,
            maxItmStrikes = 0,
            executionMode = FootprintExecutionMode.MCX_OPTIONS,
            isMcxBullion = true
        ),
        "SILVER" to InstrumentSpec(
            canonicalUnderlying = "SILVER",
            strikeInterval = 500.0,
            expiryDayOfWeek = null,
            limitOrderOnly = true,
            spreadThetaBuffer = 5.0,
            maxItmStrikes = 0,
            executionMode = FootprintExecutionMode.MCX_OPTIONS,
            isMcxBullion = true
        ),
        "COPPER" to InstrumentSpec(
            canonicalUnderlying = "COPPER",
            strikeInterval = 5.0,
            expiryDayOfWeek = null,
            limitOrderOnly = true,
            spreadThetaBuffer = 0.5,
            maxItmStrikes = 1,
            executionMode = FootprintExecutionMode.MCX_OPTIONS,
            isMcxBaseMetal = true
        ),
        "ZINC" to InstrumentSpec(
            canonicalUnderlying = "ZINC",
            strikeInterval = 2.5,
            expiryDayOfWeek = null,
            limitOrderOnly = true,
            spreadThetaBuffer = 0.4,
            maxItmStrikes = 0,
            executionMode = FootprintExecutionMode.MCX_OPTIONS,
            isMcxBaseMetal = true
        ),
        // Indian NSE CDS Currency Derivatives
        "USDINR" to InstrumentSpec(
            canonicalUnderlying = "USDINR",
            strikeInterval = 0.25,
            expiryDayOfWeek = DayOfWeek.FRIDAY,
            limitOrderOnly = true,
            spreadThetaBuffer = 0.02,
            maxItmStrikes = 1,
            executionMode = FootprintExecutionMode.INR_CURRENCY_FNO,
            isInrCurrency = true
        ),
        "EURINR" to InstrumentSpec(
            canonicalUnderlying = "EURINR",
            strikeInterval = 0.25,
            expiryDayOfWeek = DayOfWeek.FRIDAY,
            limitOrderOnly = true,
            spreadThetaBuffer = 0.03,
            maxItmStrikes = 1,
            executionMode = FootprintExecutionMode.INR_CURRENCY_FNO,
            isInrCurrency = true
        ),
        "GBPINR" to InstrumentSpec(
            canonicalUnderlying = "GBPINR",
            strikeInterval = 0.25,
            expiryDayOfWeek = DayOfWeek.FRIDAY,
            limitOrderOnly = true,
            spreadThetaBuffer = 0.04,
            maxItmStrikes = 1,
            executionMode = FootprintExecutionMode.INR_CURRENCY_FNO,
            isInrCurrency = true
        ),
        "JPYINR" to InstrumentSpec(
            canonicalUnderlying = "JPYINR",
            strikeInterval = 0.50,
            expiryDayOfWeek = DayOfWeek.FRIDAY,
            limitOrderOnly = true,
            spreadThetaBuffer = 0.04,
            maxItmStrikes = 1,
            executionMode = FootprintExecutionMode.INR_CURRENCY_FNO,
            isInrCurrency = true
        )
    )

    private val FOREX_PROXIES: Map<String, ForexProxySpec> = mapOf(
        "EURUSD" to ForexProxySpec("EURUSD", "CME:6E1!", 0.0001, "pips", 1.0),
        "GBPUSD" to ForexProxySpec("GBPUSD", "CME:6B1!", 0.0001, "pips", 1.5),
        "USDJPY" to ForexProxySpec("USDJPY", "CME:6J1! (inv)", 0.01, "pips", 1.2),
        "AUDUSD" to ForexProxySpec("AUDUSD", "CME:6A1!", 0.0001, "pips", 1.2),
        "USDCAD" to ForexProxySpec("USDCAD", "CME:6C1! (inv)", 0.0001, "pips", 1.5),
        "USDCHF" to ForexProxySpec("USDCHF", "CME:6S1! (inv)", 0.0001, "pips", 1.5),
        "NZDUSD" to ForexProxySpec("NZDUSD", "CME:6N1!", 0.0001, "pips", 1.5),
        "EURGBP" to ForexProxySpec("EURGBP", "CME:6E1! / 6B1!", 0.0001, "pips", 1.5),
        "EURJPY" to ForexProxySpec("EURJPY", "CME:6E1! / 6J1!", 0.01, "pips", 2.0),
        "GBPJPY" to ForexProxySpec("GBPJPY", "CME:6B1! / 6J1!", 0.01, "pips", 2.5),
        "XAUUSD" to ForexProxySpec("XAUUSD", "COMEX:GC1!", 1.0, "$", 0.50, isSpotMetal = true),
        "XAGUSD" to ForexProxySpec("XAGUSD", "COMEX:SI1!", 1.0, "$", 0.05, isSpotMetal = true)
    )

    /** Resolves whether [symbol] maps to a canonical index/MCX/currency/F&O underlying. */
    fun resolveSupportedUnderlying(
        symbol: String,
        segment: MarketSegment? = null,
        knownFoUnderlyings: Set<String> = emptySet()
    ): String? {
        val norm = stripExchangePrefix(symbol)
        if (norm.isBlank()) return null

        // Check Indian indices, MCX commodities, and INR currency derivatives first (most specific first).
        val staticMatch = matchStaticSpecKey(norm, segment)
        if (staticMatch != null) return staticMatch

        // Check Indian F&O stocks / stock futures / stock options.
        if (segment == null || segment == MarketSegment.NSE || segment == MarketSegment.BSE) {
            val stockBase = extractIndianStockBase(norm)
            if (stockBase != null && isIndianFoStock(norm, stockBase, knownFoUnderlyings)) {
                return stockBase
            }
        }
        return null
    }

    /**
     * Computes the exact execution plan and 1R risk sizing for **every** supported market:
     * Indian Indices, MCX Commodities, Indian F&O Stocks/Futures/Options, Cash Equities (India & US),
     * Crypto Perpetuals (+ BTC/ETH Options), Indian CDS Currency F&O, and Global Forex (via CME Proxy).
     *
     * Returns `null` only when [symbol] is blank or [spotOrFuturesPrice] is non-finite / `<= 0`.
     */
    fun mapSignalToOption(
        symbol: String,
        segment: MarketSegment? = null,
        spotOrFuturesPrice: Double,
        futuresStopLoss: Double,
        isLong: Boolean,
        style: FootprintOptionStyle = FootprintOptionStyle.SNIPER,
        nowMillis: Long = System.currentTimeMillis(),
        isExpiryDayOverride: Boolean? = null,
        hasConfirmed15mSweep: Boolean = false,
        knownFoUnderlyings: Set<String> = emptySet()
    ): FootprintOptionPlan? {
        if (!spotOrFuturesPrice.isFinite() || spotOrFuturesPrice <= 0.0) return null
        val norm = stripExchangePrefix(symbol)
        if (norm.isBlank()) return null

        val zoned = Instant.ofEpochMilli(nowMillis).atZone(IST)
        val localTime = zoned.toLocalTime()

        // 1. Static specs: All Indian Indices (NSE/BSE), MCX Commodities, & NSE CDS INR Currencies.
        val staticKey = matchStaticSpecKey(norm, segment)
        if (staticKey != null) {
            val spec = SPECS.getValue(staticKey)
            return buildStaticOptionPlan(
                spec = spec,
                spotOrFuturesPrice = spotOrFuturesPrice,
                futuresStopLoss = futuresStopLoss,
                isLong = isLong,
                style = style,
                zonedDayOfWeek = zoned.dayOfWeek,
                localTime = localTime,
                isExpiryDayOverride = isExpiryDayOverride,
                hasConfirmed15mSweep = hasConfirmed15mSweep
            )
        }

        // 2. Crypto Markets (Perpetual Futures 1:1 Δ + optional BTC/ETH Option Overlay).
        if (isCryptoSymbol(norm, segment)) {
            return buildCryptoPlan(
                norm = norm,
                price = spotOrFuturesPrice,
                stopLoss = futuresStopLoss,
                isLong = isLong,
                style = style,
                localTime = localTime,
                dayOfWeek = zoned.dayOfWeek
            )
        }

        // 3. Global Forex & Spot Metals (CME / COMEX Futures Proxy + exact pip/$ 1R sizing).
        if (isGlobalForexSymbol(norm, segment)) {
            return buildForexProxyPlan(
                norm = norm,
                price = spotOrFuturesPrice,
                stopLoss = futuresStopLoss,
                isLong = isLong,
                style = style,
                localTime = localTime
            )
        }

        // 4. US Equities (Cash 1:1 Δ execution).
        if (segment == MarketSegment.US_STOCK) {
            return buildCashEquityPlan(
                underlying = norm,
                price = spotOrFuturesPrice,
                stopLoss = futuresStopLoss,
                isLong = isLong,
                style = style,
                isUsEquity = true,
                localTime = localTime
            )
        }

        // 5. Indian F&O Stocks, Stock Futures & Stock Options vs Non-F&O Cash Stocks.
        val stockBase = extractIndianStockBase(norm) ?: norm
        return if (isIndianFoStock(norm, stockBase, knownFoUnderlyings)) {
            buildIndianStockFoPlan(
                underlying = stockBase,
                originalNorm = norm,
                price = spotOrFuturesPrice,
                stopLoss = futuresStopLoss,
                isLong = isLong,
                style = style,
                localTime = localTime
            )
        } else {
            buildCashEquityPlan(
                underlying = stockBase,
                price = spotOrFuturesPrice,
                stopLoss = futuresStopLoss,
                isLong = isLong,
                style = style,
                isUsEquity = false,
                localTime = localTime
            )
        }
    }

    private fun buildStaticOptionPlan(
        spec: InstrumentSpec,
        spotOrFuturesPrice: Double,
        futuresStopLoss: Double,
        isLong: Boolean,
        style: FootprintOptionStyle,
        zonedDayOfWeek: DayOfWeek,
        localTime: LocalTime,
        isExpiryDayOverride: Boolean?,
        hasConfirmed15mSweep: Boolean
    ): FootprintOptionPlan {
        val isExpiryDay = isExpiryDayOverride
            ?: (spec.expiryDayOfWeek != null && zonedDayOfWeek == spec.expiryDayOfWeek)

        val step = spec.strikeInterval
        val atmStrike = nearestStrike(spotOrFuturesPrice, step)
        val optionType = if (isLong) "CE" else "PE"
        val (firstItmStrike, secondItmStrike, firstOtmStrike) =
            computeDirectionalStrikes(spotOrFuturesPrice, step, atmStrike, isLong)

        val inMcxEveningWindow = !localTime.isBefore(LocalTime.of(18, 0)) &&
            !localTime.isAfter(LocalTime.of(22, 30))
        val inCdsWindow = !localTime.isBefore(LocalTime.of(9, 0)) &&
            !localTime.isAfter(LocalTime.of(17, 0))
        val isExpiryMorning = isExpiryDay && !spec.isInrCurrency &&
            !localTime.isBefore(LocalTime.of(9, 15)) &&
            !localTime.isAfter(LocalTime.of(13, 0))
        val isExpiryAfternoonGamma = isExpiryDay && !spec.isInrCurrency &&
            !localTime.isBefore(LocalTime.of(13, 30)) &&
            !localTime.isAfter(LocalTime.of(15, 20)) &&
            hasConfirmed15mSweep

        val regime: FootprintExpiryRegime
        val primaryStrike: Double
        val secondaryStrike: Double?
        val strikeDistanceLabel: String
        val targetDeltaRangeLabel: String
        val estimatedDelta: Double
        val rationale: String

        when {
            spec.isInrCurrency -> {
                regime = FootprintExpiryRegime.INR_CURRENCY_CDS
                if (style == FootprintOptionStyle.SCALP) {
                    primaryStrike = atmStrike
                    secondaryStrike = null
                    strikeDistanceLabel = "ATM (CDS)"
                    targetDeltaRangeLabel = "~0.50 Δ"
                    estimatedDelta = 0.50
                    rationale = "NSE CDS ${spec.canonicalUnderlying} ATM options carry the tightest bid-ask spread for fast intraday currency scalps."
                } else {
                    primaryStrike = firstItmStrike
                    secondaryStrike = atmStrike
                    strikeDistanceLabel = "1 ITM / ATM (CDS)"
                    targetDeltaRangeLabel = "0.60 – 0.65 Δ"
                    estimatedDelta = 0.62
                    rationale = "1-strike ITM (${FootprintOptionPlan.formatStrike(step)} step) tracks ${spec.canonicalUnderlying} futures closely; pair with CDS Futures if spreads widen."
                }
            }

            spec.isMcxBullion || (spec.isMcxBaseMetal && spec.maxItmStrikes == 0) -> {
                regime = FootprintExpiryRegime.SCALP_ANY_DAY
                primaryStrike = atmStrike
                secondaryStrike = null
                strikeDistanceLabel = "ATM Only"
                targetDeltaRangeLabel = "~0.50 Δ"
                estimatedDelta = 0.50
                rationale = "MCX ${spec.canonicalUnderlying} options tighten only around ATM during peak evening liquidity (6:00–10:30 PM IST); avoid deep ITM."
            }

            style == FootprintOptionStyle.SCALP -> {
                regime = FootprintExpiryRegime.SCALP_ANY_DAY
                primaryStrike = atmStrike
                secondaryStrike = null
                strikeDistanceLabel = "ATM"
                targetDeltaRangeLabel = "0.48 – 0.52 Δ"
                estimatedDelta = 0.50
                rationale = "Highest liquidity and lowest bid-ask slippage for rapid 1m–3m footprint scalps."
            }

            isExpiryAfternoonGamma -> {
                regime = FootprintExpiryRegime.EXPIRY_AFTERNOON_GAMMA
                primaryStrike = atmStrike
                secondaryStrike = firstOtmStrike
                strikeDistanceLabel = "ATM / 1 OTM (Gamma)"
                targetDeltaRangeLabel = "0.35 – 0.50 Δ"
                estimatedDelta = 0.45
                rationale = "Expiry PM Gamma window on confirmed 15m Kill Zone sweep: rapid premium expansion with strictly capped downside."
            }

            isExpiryMorning -> {
                regime = FootprintExpiryRegime.EXPIRY_MORNING
                primaryStrike = firstItmStrike
                secondaryStrike = if (spec.maxItmStrikes >= 2) atmStrike else null
                strikeDistanceLabel = "1 Strike ITM"
                targetDeltaRangeLabel = "0.60 – 0.65 Δ"
                estimatedDelta = 0.62
                rationale = "1-strike ITM protects against rapid expiry morning Theta burn while tracking the futures footprint."
            }

            spec.isBseIndex || spec.canonicalUnderlying in setOf("FINNIFTY", "MIDCPNIFTY", "NIFTYNXT50") -> {
                regime = FootprintExpiryRegime.NON_EXPIRY_SNIPER
                primaryStrike = firstItmStrike
                secondaryStrike = atmStrike
                strikeDistanceLabel = "ATM / 1 ITM (Limit)"
                targetDeltaRangeLabel = "0.55 – 0.65 Δ"
                estimatedDelta = 0.60
                rationale = "${spec.canonicalUnderlying} (${FootprintOptionPlan.formatStrike(step)}-pt steps) has wider deep-ITM spreads — stick strictly to ATM or 1-strike ITM with LIMIT orders only."
            }

            spec.isMcxEnergy || spec.isMcxBaseMetal -> {
                regime = FootprintExpiryRegime.NON_EXPIRY_SNIPER
                primaryStrike = firstItmStrike
                secondaryStrike = atmStrike
                strikeDistanceLabel = if (spec.maxItmStrikes >= 2) "1–2 ITM / ATM" else "1 ITM / ATM"
                targetDeltaRangeLabel = "0.60 – 0.68 Δ"
                estimatedDelta = 0.63
                rationale = "MCX ${spec.canonicalUnderlying} liquidity clusters tightly around ATM and 1–2 strikes ITM; avoid deep ITM due to thin order books."
            }

            else -> {
                // NIFTY & BANKNIFTY non-expiry Sniper: 1–2 strikes ITM (0.60 – 0.70 Delta)
                regime = FootprintExpiryRegime.NON_EXPIRY_SNIPER
                primaryStrike = firstItmStrike
                secondaryStrike = secondItmStrike
                strikeDistanceLabel = "1–2 Strikes ITM"
                targetDeltaRangeLabel = "0.60 – 0.70 Δ"
                estimatedDelta = 0.65
                rationale = "Moves near 1:1 with futures footprint, resists Theta decay during 10–15m pullbacks, tighter spreads than deep ITM."
            }
        }

        val minSl = if (spec.isInrCurrency) 0.05 else 1.0
        val futuresSlPts = abs(spotOrFuturesPrice - futuresStopLoss).coerceAtLeast(minSl)
        val expectedOptionLoss = futuresSlPts * estimatedDelta
        val totalRisk = expectedOptionLoss + spec.spreadThetaBuffer

        val liquidityWarning = when {
            spec.isInrCurrency && !inCdsWindow ->
                "Outside NSE CDS currency hours (9:00 AM–5:00 PM IST) — check spreads before entry"
            spec.isMcxBullion && !inMcxEveningWindow ->
                "Outside MCX evening window (6:00–10:30 PM IST) — spreads may be wide"
            (spec.isMcxEnergy || spec.isMcxBaseMetal) && !inMcxEveningWindow ->
                "Peak MCX ${spec.canonicalUnderlying} liquidity is 6:00–10:30 PM IST — use LIMIT orders"
            spec.limitOrderOnly ->
                "LIMIT ORDERS ONLY — avoid market orders due to spread slippage"
            else -> null
        }

        val altNote = when {
            spec.isInrCurrency -> "Or execute ${spec.canonicalUnderlying} CDS FUT (1:1 Δ, SL ${formatPts(futuresSlPts)} pts)"
            spec.canonicalUnderlying == "NIFTYNXT50" || spec.canonicalUnderlying == "SENSEX50" ->
                "Monthly options carry thinner books — verify bid-ask before entry or trade Index Futures"
            spec.isMcxBaseMetal ->
                "If MCX ${spec.canonicalUnderlying} option spread is wide, execute Futures directly (1:1 Δ)"
            else -> null
        }

        return FootprintOptionPlan(
            underlying = spec.canonicalUnderlying,
            style = style,
            regime = regime,
            isLong = isLong,
            optionType = optionType,
            strikeInterval = step,
            atmStrike = atmStrike,
            primaryStrike = primaryStrike,
            secondaryStrike = secondaryStrike,
            strikeDistanceLabel = strikeDistanceLabel,
            targetDeltaRangeLabel = targetDeltaRangeLabel,
            estimatedDelta = estimatedDelta,
            futuresStopPoints = futuresSlPts,
            expectedOptionLossPoints = expectedOptionLoss,
            spreadThetaBufferPoints = spec.spreadThetaBuffer,
            totalEstimatedOptionRiskPoints = totalRisk,
            limitOrderOnly = spec.limitOrderOnly,
            liquidityWindowOk = when {
                spec.isMcxBullion -> inMcxEveningWindow
                spec.isInrCurrency -> inCdsWindow
                else -> true
            },
            liquidityWarning = liquidityWarning,
            executionRule = "Anchor exit to Futures SL (${formatPts(futuresSlPts)} pts) — exit option immediately if Futures closes beyond the absorption wick.",
            rationale = rationale,
            executionMode = spec.executionMode,
            unitLabel = "pts",
            alternateInstrumentNote = altNote,
            hasOptionOverlay = true
        )
    }

    private fun buildIndianStockFoPlan(
        underlying: String,
        originalNorm: String,
        price: Double,
        stopLoss: Double,
        isLong: Boolean,
        style: FootprintOptionStyle,
        localTime: LocalTime
    ): FootprintOptionPlan {
        val step = stockOptionStrikeStep(price)
        val atmStrike = nearestStrike(price, step)
        val optionType = if (isLong) "CE" else "PE"
        val (firstItmStrike, _, _) = computeDirectionalStrikes(price, step, atmStrike, isLong)

        val isScalp = style == FootprintOptionStyle.SCALP
        val primaryStrike = if (isScalp) atmStrike else firstItmStrike
        val secondaryStrike = if (isScalp) null else atmStrike
        val estimatedDelta = if (isScalp) 0.50 else 0.62
        val targetDeltaRange = if (isScalp) "0.48 – 0.52 Δ" else "0.60 – 0.65 Δ"
        val distanceLabel = if (isScalp) "ATM (Monthly)" else "1 ITM / ATM (Monthly)"

        val slPts = abs(price - stopLoss).coerceAtLeast(max(0.5, price * 0.0015))
        val expectedOptLoss = slPts * estimatedDelta
        val spreadBuffer = max(0.5, step * 0.08)
        val inNseHours = !localTime.isBefore(LocalTime.of(9, 15)) && !localTime.isAfter(LocalTime.of(15, 30))
        val isFromFutures = originalNorm.endsWith("FUT") || originalNorm.contains("FUT")
        val sourceHint = if (isFromFutures) "Stock Futures" else "Stock Futures / Cash"

        return FootprintOptionPlan(
            underlying = underlying,
            style = style,
            regime = FootprintExpiryRegime.STOCK_FNO_MONTHLY,
            isLong = isLong,
            optionType = optionType,
            strikeInterval = step,
            atmStrike = atmStrike,
            primaryStrike = primaryStrike,
            secondaryStrike = secondaryStrike,
            strikeDistanceLabel = distanceLabel,
            targetDeltaRangeLabel = targetDeltaRange,
            estimatedDelta = estimatedDelta,
            futuresStopPoints = slPts,
            expectedOptionLossPoints = expectedOptLoss,
            spreadThetaBufferPoints = spreadBuffer,
            totalEstimatedOptionRiskPoints = expectedOptLoss + spreadBuffer,
            limitOrderOnly = true,
            liquidityWindowOk = inNseHours,
            liquidityWarning = "LIMIT ORDERS ONLY — stock options have wider spreads & physical delivery risk near expiry",
            executionRule = "Anchor exit to $underlying $sourceHint SL (${formatPts(slPts)} pts); exit option immediately on wick invalidation.",
            rationale = "NSE F&O stock options use monthly expiry only. Stick to ATM / 1-strike ITM with LIMIT orders, or execute $underlying FUT directly for 1:1 Delta with zero Theta.",
            executionMode = FootprintExecutionMode.STOCK_FNO,
            unitLabel = "pts",
            alternateInstrumentNote = "Alt: $underlying FUT / Cash (1:1 Δ · SL ${formatPts(slPts)} pts) if option spread is wide",
            hasOptionOverlay = true
        )
    }

    private fun buildCashEquityPlan(
        underlying: String,
        price: Double,
        stopLoss: Double,
        isLong: Boolean,
        style: FootprintOptionStyle,
        isUsEquity: Boolean,
        localTime: LocalTime
    ): FootprintOptionPlan {
        val unit = if (isUsEquity) "$" else "pts"
        val slDist = abs(price - stopLoss).coerceAtLeast(max(0.25, price * 0.0015))
        val buffer = max(0.10, price * 0.0005)
        val inUsOpen = !localTime.isBefore(LocalTime.of(19, 0)) && !localTime.isAfter(LocalTime.of(23, 30))
        val inIndiaHours = !localTime.isBefore(LocalTime.of(9, 15)) && !localTime.isAfter(LocalTime.of(15, 30))
        val windowOk = if (isUsEquity) inUsOpen else inIndiaHours

        val warning = when {
            isUsEquity && !inUsOpen -> "Peak US equity orderflow is 7:00–11:30 PM IST (NY Open) — watch extended-hours spreads"
            !isUsEquity -> "Cash-only equity (no listed F&O) — trade Cash/MIS with strict stop"
            else -> null
        }

        val slText = FootprintOptionPlan.formatMetric(slDist, unit)
        return FootprintOptionPlan(
            underlying = underlying,
            style = style,
            regime = FootprintExpiryRegime.CASH_EQUITY_SPOT,
            isLong = isLong,
            optionType = "EQ",
            strikeInterval = 0.0,
            atmStrike = price,
            primaryStrike = price,
            secondaryStrike = null,
            strikeDistanceLabel = "Cash 1:1 Δ",
            targetDeltaRangeLabel = "1.00 Δ (Cash)",
            estimatedDelta = 1.0,
            futuresStopPoints = slDist,
            expectedOptionLossPoints = slDist,
            spreadThetaBufferPoints = buffer,
            totalEstimatedOptionRiskPoints = slDist + buffer,
            limitOrderOnly = false,
            liquidityWindowOk = windowOk,
            liquidityWarning = warning,
            executionRule = "Direct 1:1 equity execution — risk $slText/share anchored beyond the 5m absorption wick (size qty = Risk Budget ÷ SL).",
            rationale = if (isUsEquity) {
                "US equities move 1:1 on spot orderflow without Indian option decay; size share quantity directly from the 5m wick stop."
            } else {
                "Non-F&O Indian equity has no listed options or futures — execute Cash/MIS intraday with zero Theta decay."
            },
            executionMode = FootprintExecutionMode.CASH_EQUITY,
            unitLabel = unit,
            alternateInstrumentNote = "Qty Sizing: 1R Risk Budget ÷ $slText per share",
            hasOptionOverlay = false
        )
    }

    private fun buildCryptoPlan(
        norm: String,
        price: Double,
        stopLoss: Double,
        isLong: Boolean,
        style: FootprintOptionStyle,
        localTime: LocalTime,
        dayOfWeek: DayOfWeek
    ): FootprintOptionPlan {
        val base = norm
            .removeSuffix("USDT.P")
            .removeSuffix("USDTPERP")
            .removeSuffix("PERP")
            .removeSuffix("USDT")
            .removeSuffix("USDC")
            .removeSuffix("USD")
            .removeSuffix("-USD")
            .ifBlank { norm }

        val optionStep = when (base) {
            "BTC" -> 500.0
            "ETH" -> 50.0
            else -> null
        }
        val slDist = abs(price - stopLoss).coerceAtLeast(price * 0.0015)
        val inUsCryptoSession = !localTime.isBefore(LocalTime.of(18, 30)) || !localTime.isAfter(LocalTime.of(1, 30))
        val isWeekend = dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY

        val warning = when {
            isWeekend -> "Weekend crypto order books are thinner — watch stop-hunt liquidation wicks & use LIMIT entries"
            !inUsCryptoSession -> "Peak Crypto footprint volume is 6:30 PM–1:30 AM IST (US session) — avoid over-leveraging"
            else -> "Use isolated margin & hard stop on BINANCE:${base}USDT.P — watch 8h funding & liquidation sweeps"
        }

        if (optionStep != null) {
            val atmStrike = nearestStrike(price, optionStep)
            val optionType = if (isLong) "CE" else "PE"
            val (firstItmStrike, secondItmStrike, _) = computeDirectionalStrikes(price, optionStep, atmStrike, isLong)
            val isScalp = style == FootprintOptionStyle.SCALP
            val primaryStrike = if (isScalp) atmStrike else firstItmStrike
            val secondaryStrike = if (isScalp) null else secondItmStrike
            val estimatedDelta = if (isScalp) 0.50 else 0.65
            val deltaLabel = if (isScalp) "0.48 – 0.52 Δ" else "0.60 – 0.70 Δ"
            val expectedOptLoss = slDist * estimatedDelta
            val spreadBuffer = max(1.0, optionStep * 0.015)

            return FootprintOptionPlan(
                underlying = base,
                style = style,
                regime = FootprintExpiryRegime.CRYPTO_PERP_SESSION,
                isLong = isLong,
                optionType = optionType,
                strikeInterval = optionStep,
                atmStrike = atmStrike,
                primaryStrike = primaryStrike,
                secondaryStrike = secondaryStrike,
                strikeDistanceLabel = if (isScalp) "Perp + ATM Opt" else "Perp + 1–2 ITM Opt",
                targetDeltaRangeLabel = deltaLabel,
                estimatedDelta = estimatedDelta,
                futuresStopPoints = slDist,
                expectedOptionLossPoints = expectedOptLoss,
                spreadThetaBufferPoints = spreadBuffer,
                totalEstimatedOptionRiskPoints = expectedOptLoss + spreadBuffer,
                limitOrderOnly = true,
                liquidityWindowOk = inUsCryptoSession && !isWeekend,
                liquidityWarning = warning,
                executionRule = "Primary: ${base}USDT.P Perp (1:1 Δ, SL ${FootprintOptionPlan.formatMetric(slDist, "$")}). Optional Deribit/Delta option: exit on Perp wick invalidation.",
                rationale = "Execute 5m crypto absorption primarily on USDT Perpetual Futures (24/7 tight book) or hedge tail risk with liquid $base options.",
                executionMode = FootprintExecutionMode.CRYPTO_PERP,
                unitLabel = "$",
                venueProxyLabel = "BINANCE:${base}USDT.P",
                alternateInstrumentNote = "Primary 1:1 Δ: ${base}USDT.P Perp (SL ${FootprintOptionPlan.formatMetric(slDist, "$")})",
                hasOptionOverlay = true
            )
        }

        // Altcoin Perpetuals (SOL, XRP, BNB, DOGE, etc.) — pure 1:1 Perpetual Futures execution.
        val buffer = max(0.05, price * 0.0005)
        val slText = FootprintOptionPlan.formatMetric(slDist, "$")
        return FootprintOptionPlan(
            underlying = base,
            style = style,
            regime = FootprintExpiryRegime.CRYPTO_PERP_SESSION,
            isLong = isLong,
            optionType = "PERP",
            strikeInterval = 0.0,
            atmStrike = price,
            primaryStrike = price,
            secondaryStrike = null,
            strikeDistanceLabel = "USDT Perp (1:1 Δ)",
            targetDeltaRangeLabel = "1.00 Δ (Perp)",
            estimatedDelta = 1.0,
            futuresStopPoints = slDist,
            expectedOptionLossPoints = slDist,
            spreadThetaBufferPoints = buffer,
            totalEstimatedOptionRiskPoints = slDist + buffer,
            limitOrderOnly = false,
            liquidityWindowOk = inUsCryptoSession && !isWeekend,
            liquidityWarning = warning,
            executionRule = "Execute on BINANCE:${base}USDT.P Perpetual Futures (1:1 Δ) with hard stop $slText beyond the absorption wick.",
            rationale = "$base options are illiquid compared to USDT Perpetuals — trade ${base}USDT.P directly with strict position sizing.",
            executionMode = FootprintExecutionMode.CRYPTO_PERP,
            unitLabel = "$",
            venueProxyLabel = "BINANCE:${base}USDT.P",
            alternateInstrumentNote = "Read & execute on ${base}USDT.P (Zero Theta · Isolate margin)",
            hasOptionOverlay = false
        )
    }

    private fun buildForexProxyPlan(
        norm: String,
        price: Double,
        stopLoss: Double,
        isLong: Boolean,
        style: FootprintOptionStyle,
        localTime: LocalTime
    ): FootprintOptionPlan {
        val cleanPair = norm.replace("/", "").replace("_", "").replace("-", "").take(6)
        val proxy = FOREX_PROXIES[cleanPair] ?: run {
            val isJpy = cleanPair.endsWith("JPY")
            ForexProxySpec(
                canonicalPair = cleanPair,
                cmeProxy = "CME FX Futures Proxy",
                pipSize = if (isJpy) 0.01 else 0.0001,
                unitLabel = "pips",
                spreadBufferInUnits = 1.5
            )
        }

        val rawDist = abs(price - stopLoss)
        val slUnits = (rawDist / proxy.pipSize).coerceAtLeast(if (proxy.isSpotMetal) 1.0 else 3.0)
        val inLondonOpen = !localTime.isBefore(LocalTime.of(12, 30)) && !localTime.isAfter(LocalTime.of(15, 30))
        val inNyOverlap = !localTime.isBefore(LocalTime.of(17, 30)) && !localTime.isAfter(LocalTime.of(21, 30))
        val inPeakFx = inLondonOpen || inNyOverlap
        val slText = FootprintOptionPlan.formatMetric(slUnits, proxy.unitLabel)

        val warning = if (!inPeakFx) {
            "Outside London/NY overlap (12:30–15:30 & 17:30–21:30 IST) · Spot FX uses tick volume — confirm absorption on ${proxy.cmeProxy}"
        } else {
            "Spot FX shows broker tick volume — confirm institutional absorption on ${proxy.cmeProxy}"
        }

        return FootprintOptionPlan(
            underlying = proxy.canonicalPair,
            style = style,
            regime = FootprintExpiryRegime.FOREX_CME_OVERLAP,
            isLong = isLong,
            optionType = "SPOT",
            strikeInterval = proxy.pipSize,
            atmStrike = price,
            primaryStrike = price,
            secondaryStrike = null,
            strikeDistanceLabel = "CME Proxy · 1:1 Δ",
            targetDeltaRangeLabel = "1.00 Δ (${proxy.cmeProxy})",
            estimatedDelta = 1.0,
            futuresStopPoints = slUnits,
            expectedOptionLossPoints = slUnits,
            spreadThetaBufferPoints = proxy.spreadBufferInUnits,
            totalEstimatedOptionRiskPoints = slUnits + proxy.spreadBufferInUnits,
            limitOrderOnly = false,
            liquidityWindowOk = inPeakFx,
            liquidityWarning = warning,
            executionRule = "Read 5m footprint on ${proxy.cmeProxy} · execute ${proxy.canonicalPair} Spot/Futures with SL $slText beyond invalidation wick.",
            rationale = "Decentralized Spot Forex has no central order book; CME/COMEX Futures provide real bid/ask volume footprint while you execute 1:1 on Spot or Futures.",
            executionMode = FootprintExecutionMode.FOREX_CME_PROXY,
            unitLabel = proxy.unitLabel,
            venueProxyLabel = proxy.cmeProxy,
            alternateInstrumentNote = "Footprint Source: ${proxy.cmeProxy} · 1R SL $slText",
            hasOptionOverlay = false
        )
    }

    private fun matchStaticSpecKey(norm: String, segment: MarketSegment?): String? {
        val compact = norm.replace(" ", "").replace("/", "").replace("-", "").replace("_", "")
        return when {
            // Indices — check more specific names before NIFTY / SENSEX!
            "BANKNIFTY" in compact || "NIFTYBANK" in compact -> "BANKNIFTY"
            "FINNIFTY" in compact || "NIFTYFIN" in compact -> "FINNIFTY"
            "MIDCPNIFTY" in compact || "NIFTYMIDSELECT" in compact -> "MIDCPNIFTY"
            "NIFTYNXT50" in compact || "NIFTYNEXT50" in compact -> "NIFTYNXT50"
            "SENSEX50" in compact -> "SENSEX50"
            "BANKEX" in compact -> "BANKEX"
            "NIFTY" in compact && "VIX" !in compact -> "NIFTY"
            "SENSEX" in compact -> "SENSEX"
            // MCX Commodities
            "CRUDE" in compact -> "CRUDEOIL"
            "NATURALGAS" in compact || "NATGAS" in compact -> "NATURALGAS"
            "COPPER" in compact && (segment == null || segment == MarketSegment.MCX) -> "COPPER"
            "ZINC" in compact && (segment == null || segment == MarketSegment.MCX) -> "ZINC"
            "GOLD" in compact && (segment == null || segment == MarketSegment.MCX) -> "GOLD"
            "SILVER" in compact && (segment == null || segment == MarketSegment.MCX) -> "SILVER"
            // NSE CDS Indian Currency Derivatives
            "USDINR" in compact -> "USDINR"
            "EURINR" in compact -> "EURINR"
            "GBPINR" in compact -> "GBPINR"
            "JPYINR" in compact -> "JPYINR"
            else -> null
        }
    }

    private fun isCryptoSymbol(norm: String, segment: MarketSegment?): Boolean {
        if (segment == MarketSegment.CRYPTO) return true
        val compact = norm.replace("/", "").replace("-", "")
        return compact.endsWith("USDT") || compact.endsWith("USDT.P") ||
            compact.endsWith("USDC") || compact.endsWith("PERP") ||
            compact in setOf("BTCUSD", "ETHUSD", "SOLUSD")
    }

    private fun isGlobalForexSymbol(norm: String, segment: MarketSegment?): Boolean {
        if (segment == MarketSegment.FOREX) return true
        val compact = norm.replace("/", "").replace("_", "").replace("-", "")
        return compact in FOREX_PROXIES
    }

    private fun extractIndianStockBase(norm: String): String? {
        val cleaned = norm.replace(" ", "").removeSuffix("-EQ").removeSuffix(".NS").removeSuffix(".BO")
        val stripped = cleaned.replace(DERIVATIVE_SUFFIX_REGEX, "")
        return stripped.takeIf { it.isNotBlank() }
    }

    private fun isIndianFoStock(
        originalNorm: String,
        stockBase: String,
        knownFoUnderlyings: Set<String>
    ): Boolean {
        if (stockBase in OptionChainEligibility.SEED_NSE_FO_STOCK_UNDERLYINGS) return true
        if (stockBase in knownFoUnderlyings) return true
        if (OptionChainEligibility.resolveUnderlyingForSymbol(originalNorm, knownFoUnderlyings) != null) return true
        // Explicit NSE/BSE derivative contract suffix (e.g., RELIANCE26NOVFUT, INFY26NOV1600CE)
        return DERIVATIVE_SUFFIX_REGEX.containsMatchIn(originalNorm) &&
            !originalNorm.endsWith("-EQ")
    }

    /** Realistic NSE stock option strike step derived from spot price tier. */
    internal fun stockOptionStrikeStep(price: Double): Double = when {
        price < 100.0 -> 2.5
        price < 250.0 -> 5.0
        price < 1_000.0 -> 10.0
        price < 2_500.0 -> 20.0
        price < 5_000.0 -> 50.0
        price < 10_000.0 -> 100.0
        else -> 250.0
    }

    private fun computeDirectionalStrikes(
        spotOrFuturesPrice: Double,
        step: Double,
        atmStrike: Double,
        isLong: Boolean
    ): Triple<Double, Double, Double> {
        val floorStrike = floor(spotOrFuturesPrice / step) * step
        val ceilStrike = if (abs(spotOrFuturesPrice - floorStrike) < 1e-6) floorStrike else floorStrike + step
        val firstItmStrike = if (isLong) {
            if (spotOrFuturesPrice - floorStrike >= step * 0.60) floorStrike else floorStrike - step
        } else {
            if (ceilStrike - spotOrFuturesPrice >= step * 0.40) ceilStrike else ceilStrike + step
        }
        val secondItmStrike = if (isLong) max(step, firstItmStrike - step) else firstItmStrike + step
        val firstOtmStrike = if (isLong) atmStrike + step else max(step, atmStrike - step)
        return Triple(firstItmStrike, secondItmStrike, firstOtmStrike)
    }

    private fun stripExchangePrefix(symbol: String): String = symbol.trim().uppercase(Locale.US)
        .removePrefix("NSE:")
        .removePrefix("BSE:")
        .removePrefix("MCX:")
        .removePrefix("NFO:")
        .removePrefix("BFO:")
        .removePrefix("CDS:")
        .removePrefix("BINANCE:")
        .removePrefix("FX:")
        .removePrefix("OANDA:")
        .removePrefix("NASDAQ:")
        .removePrefix("NYSE:")

    private fun nearestStrike(price: Double, step: Double): Double =
        (price / step).roundToInt().toDouble() * step

    private fun formatPts(v: Double): String = when {
        v >= 100.0 -> String.format(Locale.US, "%.0f", v)
        v >= 1.0 -> String.format(Locale.US, "%.1f", v)
        else -> String.format(Locale.US, "%.2f", v)
    }
}
