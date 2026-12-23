package com.example.domain.engine

import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class OptionGreeks(
    val ivPercent: Double,
    val delta: Double,
    val gamma: Double,
    val thetaPerDay: Double,
    val vega: Double,
    val isBrokerSupplied: Boolean = false
)

data class OptionLegQuote(
    val symbol: String,
    val tradingSymbol: String,
    val exchange: String,
    val symbolToken: String,
    val exchangeTypeCode: Int,
    val segment: MarketSegment,
    val lotSize: Int,
    val tickSize: BigDecimal,
    val strikePrice: BigDecimal,
    val optionType: OptionType,
    val expiryLabel: String,
    val ltp: BigDecimal,
    val netChange: BigDecimal = BigDecimal.ZERO,
    val changePercent: BigDecimal = BigDecimal.ZERO,
    val openInterest: Long = 0L,
    val oiChange: Long = 0L,
    val volume: Long = 0L,
    val greeks: OptionGreeks? = null,
    val bid: BigDecimal = BigDecimal.ZERO,
    val ask: BigDecimal = BigDecimal.ZERO
) {
    val tokenKey: String get() = "$exchangeTypeCode:$symbolToken"

    /** Returns bid/ask mid-price when both sides are positive and uncrossed; otherwise falls back to LTP. */
    fun midPriceOrLtp(): Double {
        val b = bid.toDouble()
        val a = ask.toDouble()
        return if (b > 0.0 && a > b) 0.5 * (b + a) else ltp.toDouble()
    }
}

data class OptionChainRow(
    val strikePrice: BigDecimal,
    val isAtm: Boolean,
    val call: OptionLegQuote?,
    val put: OptionLegQuote?
)

data class OptionChainSnapshot(
    val underlying: String,
    val exchange: String,
    val spotPrice: BigDecimal,
    val spotChange: BigDecimal,
    val spotChangePercent: BigDecimal,
    val expiry: String,
    val availableExpiries: List<String>,
    val rows: List<OptionChainRow>,
    val atmStrike: BigDecimal,
    val totalCallOi: Long,
    val totalPutOi: Long,
    val pcr: Double,
    val maxPainStrike: BigDecimal?,
    val atmIvPercent: Double?,
    val greeksSourceLabel: String,
    val updatedAtMillis: Long
)

data class TokenLiveTick(
    val exchangeType: Int,
    val token: String,
    val ltp: BigDecimal,
    val openInterest: Long? = null,
    val volume: Long? = null,
    val timestampMillis: Long = System.currentTimeMillis()
) {
    val key: String get() = "$exchangeType:$token"
}

/**
 * Pure Kotlin Black-Scholes-Merton Option Greeks & Implied Volatility engine, plus
 * Indian F&O OI/PCR/Max-Pain analytics. Used alongside Angel One SmartAPI's optionGreek
 * endpoint so live Greeks are always available across NSE, BSE (SENSEX/BANKEX), MCX
 * (CRUDEOIL/NATURALGAS/GOLD), and after-hours sessions.
 */
object OptionGreeksCalculator {

    private const val DEFAULT_RISK_FREE_RATE = 0.065 // 6.5% India 91-day T-bill proxy
    private const val SQRT_2_PI = 2.5066282746310002
    private const val MIN_TIME_YEARS = 1.0 / (365.0 * 24.0) // 1 hour floor to prevent div-by-zero on expiry

    fun computeGreeks(
        spot: Double,
        strike: Double,
        timeToExpiryYears: Double,
        optionPrice: Double,
        isCall: Boolean,
        riskFreeRate: Double = DEFAULT_RISK_FREE_RATE,
        fallbackIvDecimal: Double = 0.18
    ): OptionGreeks {
        if (spot <= 0.0 || strike <= 0.0) {
            return OptionGreeks(0.0, if (isCall) 0.5 else -0.5, 0.0, 0.0, 0.0, isBrokerSupplied = false)
        }
        val t = max(timeToExpiryYears, MIN_TIME_YEARS)
        val solvedIv = if (optionPrice > 0.0) {
            solveImpliedVolatility(spot, strike, t, riskFreeRate, optionPrice, isCall)
                ?: fallbackIvDecimal
        } else {
            fallbackIvDecimal
        }
        val sigma = solvedIv.coerceIn(0.02, 3.0)
        return blackScholesGreeks(spot, strike, t, riskFreeRate, sigma, isCall)
    }

    fun blackScholesPrice(
        spot: Double,
        strike: Double,
        t: Double,
        r: Double,
        sigma: Double,
        isCall: Boolean
    ): Double {
        val sqrtT = sqrt(t)
        val d1 = (ln(spot / strike) + (r + 0.5 * sigma * sigma) * t) / (sigma * sqrtT)
        val d2 = d1 - sigma * sqrtT
        val discount = exp(-r * t)
        return if (isCall) {
            spot * normCdf(d1) - strike * discount * normCdf(d2)
        } else {
            strike * discount * normCdf(-d2) - spot * normCdf(-d1)
        }
    }

    fun blackScholesGreeks(
        spot: Double,
        strike: Double,
        t: Double,
        r: Double,
        sigma: Double,
        isCall: Boolean
    ): OptionGreeks {
        val safeT = max(t, MIN_TIME_YEARS)
        val sqrtT = sqrt(safeT)
        val d1 = (ln(spot / strike) + (r + 0.5 * sigma * sigma) * safeT) / (sigma * sqrtT)
        val d2 = d1 - sigma * sqrtT
        val pdfD1 = normPdf(d1)
        val discount = exp(-r * safeT)

        val delta = if (isCall) normCdf(d1) else normCdf(d1) - 1.0
        val gamma = pdfD1 / (spot * sigma * sqrtT)
        // Vega per 1% move in IV (divide standard vega by 100)
        val vega = (spot * pdfD1 * sqrtT) / 100.0
        // Theta per calendar day (divide annual theta by 365)
        val annualTheta = if (isCall) {
            -(spot * pdfD1 * sigma) / (2.0 * sqrtT) - r * strike * discount * normCdf(d2)
        } else {
            -(spot * pdfD1 * sigma) / (2.0 * sqrtT) + r * strike * discount * normCdf(-d2)
        }
        val thetaPerDay = annualTheta / 365.0

        return OptionGreeks(
            ivPercent = (sigma * 100.0).coerceIn(0.0, 300.0),
            delta = delta.coerceIn(-1.0, 1.0),
            gamma = gamma.coerceAtLeast(0.0),
            thetaPerDay = thetaPerDay,
            vega = vega.coerceAtLeast(0.0),
            isBrokerSupplied = false
        )
    }

    /**
     * Option price with continuous dividend/carry yield `q`.
     * Set `q = r` for Black-76 futures/index/MCX pricing; `q = 0.0` (or dividend yield) for spot equities.
     */
    fun priceWithCarry(
        spot: Double,
        strike: Double,
        t: Double,
        r: Double,
        q: Double,
        sigma: Double,
        isCall: Boolean
    ): Double {
        val safeT = max(t, MIN_TIME_YEARS)
        val safeSpot = max(spot, 1e-6)
        val safeStrike = max(strike, 1e-6)
        val safeSigma = max(sigma, 1e-4)
        val sqrtT = sqrt(safeT)
        val discQ = exp(-q * safeT)
        val discR = exp(-r * safeT)
        val d1 = (ln(safeSpot / safeStrike) + (r - q + 0.5 * safeSigma * safeSigma) * safeT) / (safeSigma * sqrtT)
        val d2 = d1 - safeSigma * sqrtT
        return if (isCall) {
            safeSpot * discQ * normCdf(d1) - safeStrike * discR * normCdf(d2)
        } else {
            safeStrike * discR * normCdf(-d2) - safeSpot * discQ * normCdf(-d1)
        }
    }

    /**
     * Hybrid Newton-Raphson + bisection Implied Volatility solver with Black-76 parity.
     *
     * - Returns `null` when `marketPrice` violates the intrinsic arbitrage floor (preserving clean skew/butterfly math).
     * - Uses time-value Brenner-Subrahmanyam initial guess (avoids inflating deep-ITM guesses).
     * - Runs 8 clamped Newton-Raphson iterations (`±0.50` max step, `vega > 1e-5` guard).
     * - Automatically falls back to 24-iteration bisection over `[0.5%, 500%]` for deep-OTM/0-DTE/crypto wings.
     */
    fun solveImpliedVolatility(
        spot: Double,
        strike: Double,
        t: Double,
        r: Double,
        marketPrice: Double,
        isCall: Boolean,
        dividendYield: Double = 0.0,
        useBlack76: Boolean = false,
        tol: Double = 1e-5,
        maxNrIters: Int = 8,
        maxBisectIters: Int = 24
    ): Double? {
        if (!marketPrice.isFinite() || !spot.isFinite() || !strike.isFinite() || spot <= 0.0 || strike <= 0.0) {
            return null
        }
        val safeT = max(t, MIN_TIME_YEARS)
        val q = if (useBlack76) r else dividendYield
        val discQ = exp(-q * safeT)
        val discR = exp(-r * safeT)
        val intrinsic = if (isCall) {
            max(0.0, spot * discQ - strike * discR)
        } else {
            max(0.0, strike * discR - spot * discQ)
        }
        if (marketPrice <= intrinsic + 1e-4) return null

        val minSigma = 0.005
        val maxSigma = 5.0
        val sqrtT = sqrt(safeT)
        // Subtract intrinsic before Brenner-Subrahmanyam so deep-ITM options start sensibly too
        val timeValue = max(marketPrice - intrinsic, 1e-4)
        val atmGuess = sqrt(2.0 * Math.PI / safeT) * (timeValue / max(spot * discQ, 1e-6))
        var sigma = atmGuess.coerceIn(0.03, 2.50)

        // Phase 1: Clamped Newton-Raphson (fast convergence near ATM)
        var converged = false
        for (i in 0 until maxNrIters) {
            val price = priceWithCarry(spot, strike, safeT, r, q, sigma, isCall)
            val diff = price - marketPrice
            if (abs(diff) < tol) {
                converged = true
                break
            }
            val d1 = (ln(spot / strike) + (r - q + 0.5 * sigma * sigma) * safeT) / (sigma * sqrtT)
            val vegaRaw = spot * discQ * normPdf(d1) * sqrtT
            if (vegaRaw <= 1e-5) break
            val step = (diff / vegaRaw).coerceIn(-0.50, 0.50)
            sigma = (sigma - step).coerceIn(minSigma, maxSigma)
        }
        if (converged) return sigma

        // Phase 2: Guaranteed bounded bisection fallback for low-vega wings & extreme tails
        var low = minSigma
        var high = maxSigma
        var mid = 0.5 * (low + high)
        for (i in 0 until maxBisectIters) {
            val price = priceWithCarry(spot, strike, safeT, r, q, mid, isCall)
            val diff = price - marketPrice
            if (abs(diff) < tol) return mid
            if (diff > 0.0) high = mid else low = mid
            mid = 0.5 * (low + high)
        }
        return mid.coerceIn(minSigma, maxSigma)
    }

    fun parseExpiryToMillis(expiryLabel: String): Long? {
        val clean = expiryLabel.trim().uppercase(Locale.US)
        if (clean.isBlank()) return null
        val patterns = listOf("ddMMMyyyy", "dd-MMM-yyyy", "ddMMMyy", "yyyy-MM-dd")
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("Asia/Kolkata")
                }.parse(clean)?.time
            }.getOrNull()
            if (parsed != null) {
                // Expiry settles at 15:30 IST (offset +15.5 hours from midnight IST)
                return parsed + (15L * 3600L + 30L * 60L) * 1000L
            }
        }
        return null
    }

    fun parseExpiryToYears(expiryLabel: String, nowMillis: Long = System.currentTimeMillis()): Double {
        val expiryMillis = parseExpiryToMillis(expiryLabel) ?: return 7.0 / 365.0
        val diffMillis = expiryMillis - nowMillis
        if (diffMillis <= 0L) return MIN_TIME_YEARS
        return max(diffMillis.toDouble() / (365.0 * 24.0 * 3600.0 * 1000.0), MIN_TIME_YEARS)
    }

    /**
     * Computes Max Pain strike: the strike at which aggregate option buyer payoff
     * (total Call + Put intrinsic payout weighted by OI) is minimized.
     */
    fun computeMaxPain(rows: List<OptionChainRow>): BigDecimal? {
        if (rows.isEmpty()) return null
        val hasAnyOi = rows.any { (it.call?.openInterest ?: 0L) > 0L || (it.put?.openInterest ?: 0L) > 0L }
        if (!hasAnyOi) return null

        var bestStrike: BigDecimal? = null
        var minPain = Double.MAX_VALUE
        for (candidate in rows) {
            val s = candidate.strikePrice.toDouble()
            var pain = 0.0
            for (row in rows) {
                val k = row.strikePrice.toDouble()
                val callOi = row.call?.openInterest?.toDouble() ?: 0.0
                val putOi = row.put?.openInterest?.toDouble() ?: 0.0
                if (s > k && callOi > 0.0) pain += (s - k) * callOi
                if (k > s && putOi > 0.0) pain += (k - s) * putOi
            }
            if (pain < minPain) {
                minPain = pain
                bestStrike = candidate.strikePrice
            }
        }
        return bestStrike
    }

    fun formatOiCompact(oi: Long): String {
        val absVal = abs(oi)
        val sign = if (oi < 0) "-" else ""
        return when {
            absVal == 0L -> "-"
            absVal >= 10_000_000L -> "$sign${BigDecimal(absVal).divide(BigDecimal(10_000_000L), 2, RoundingMode.HALF_UP)}Cr"
            absVal >= 100_000L -> "$sign${BigDecimal(absVal).divide(BigDecimal(100_000L), 2, RoundingMode.HALF_UP)}L"
            absVal >= 1_000L -> "$sign${BigDecimal(absVal).divide(BigDecimal(1_000L), 1, RoundingMode.HALF_UP)}K"
            else -> "$sign$absVal"
        }
    }

    private fun normPdf(x: Double): Double = exp(-0.5 * x * x) / SQRT_2_PI

    /** Abramowitz & Stegun 7.1.26 approximation for standard normal CDF (max error < 7.5e-8). */
    private fun normCdf(x: Double): Double {
        val sign = if (x < 0.0) -1.0 else 1.0
        val ax = abs(x) / sqrt(2.0)
        val t = 1.0 / (1.0 + 0.3275911 * ax)
        val poly = t * (0.254829592 +
            t * (-0.284496736 +
                t * (1.421413741 +
                    t * (-1.453152027 +
                        t * 1.061405429))))
        val erf = 1.0 - poly * exp(-ax * ax)
        return 0.5 * (1.0 + sign * erf)
    }
}
