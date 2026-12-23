package com.example.domain.options

import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.model.MarketSegment
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Configurable contract registry entry for Indian index 0-DTE/weekly options.
 * Exchange lot sizes and weekly expiry days shift via SEBI/exchange circulars, so callers
 * may override defaults with live scrip-master values when present.
 */
data class GammaIndexSpec(
    val symbol: String,
    val segment: MarketSegment,
    val weeklyExpiryDay: DayOfWeek,
    val strikeInterval: Int,
    val fallbackLotSize: Int,
    val sweetSpotLowInr: Double,
    val sweetSpotHighInr: Double,
    val maxSpreadPct: Double,
    val minStrikeOi: Long,
    val minStrikeVolume: Long
)

object IndexContractRegistry {
    val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    val MARKET_OPEN: LocalTime = LocalTime.of(9, 15)
    val MARKET_CLOSE: LocalTime = LocalTime.of(15, 30)
    const val TRADING_MINUTES_PER_DAY: Double = 375.0
    const val TRADING_DAYS_PER_YEAR: Double = 252.0
    const val ANNUAL_TRADING_MINUTES: Double = TRADING_DAYS_PER_YEAR * TRADING_MINUTES_PER_DAY

    /**
     * Known NSE/BSE holiday dates (extendable / updatable without altering engine math).
     */
    private val KNOWN_HOLIDAYS_2026_2027: Set<LocalDate> = setOf(
        LocalDate.of(2026, 1, 26),
        LocalDate.of(2026, 3, 3),
        LocalDate.of(2026, 3, 26),
        LocalDate.of(2026, 3, 31),
        LocalDate.of(2026, 4, 3),
        LocalDate.of(2026, 4, 14),
        LocalDate.of(2026, 5, 1),
        LocalDate.of(2026, 5, 28),
        LocalDate.of(2026, 6, 26),
        LocalDate.of(2026, 9, 14),
        LocalDate.of(2026, 10, 2),
        LocalDate.of(2026, 10, 20),
        LocalDate.of(2026, 11, 10),
        LocalDate.of(2026, 11, 24),
        LocalDate.of(2026, 12, 25),
        LocalDate.of(2027, 1, 26)
    )

    fun specFor(symbol: String, asOfDate: LocalDate = LocalDate.now(IST_ZONE)): GammaIndexSpec {
        return when (symbol.trim().uppercase(Locale.US)) {
            "SENSEX" -> {
                // Sensex weekly contract moves from 20 to 25 lots starting Jan 2027 series.
                val dateAwareLot = if (asOfDate.year >= 2027) 25 else 20
                GammaIndexSpec(
                    symbol = "SENSEX",
                    segment = MarketSegment.BSE,
                    weeklyExpiryDay = DayOfWeek.THURSDAY,
                    strikeInterval = 100,
                    fallbackLotSize = dateAwareLot,
                    sweetSpotLowInr = 45.0,
                    sweetSpotHighInr = 85.0,
                    maxSpreadPct = 6.0,
                    minStrikeOi = 50_000L,
                    minStrikeVolume = 5_000L
                )
            }
            else -> GammaIndexSpec(
                symbol = "NIFTY",
                segment = MarketSegment.NSE,
                weeklyExpiryDay = DayOfWeek.TUESDAY,
                strikeInterval = 50,
                fallbackLotSize = IndexLotSize.forSymbolOrDefault("NIFTY", 65),
                sweetSpotLowInr = 12.0,
                sweetSpotHighInr = 25.0,
                maxSpreadPct = 4.0,
                minStrikeOi = 100_000L,
                minStrikeVolume = 10_000L
            )
        }
    }

    fun isTradingDay(date: LocalDate, holidays: Set<LocalDate> = KNOWN_HOLIDAYS_2026_2027): Boolean {
        val dow = date.dayOfWeek
        return dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY && date !in holidays
    }

    fun resolveHolidayAdjustedExpiry(
        targetExpiry: LocalDate,
        holidays: Set<LocalDate> = KNOWN_HOLIDAYS_2026_2027
    ): LocalDate {
        var d = targetExpiry
        while (!isTradingDay(d, holidays)) {
            d = d.minusDays(1)
        }
        return d
    }

    /**
     * Resolves the nearest weekly expiry date >= [fromDate], shifting backward if it falls on a
     * weekend or exchange holiday.
     */
    fun nextWeeklyExpiryDate(
        symbol: String,
        fromDate: LocalDate = LocalDate.now(IST_ZONE),
        holidays: Set<LocalDate> = KNOWN_HOLIDAYS_2026_2027
    ): LocalDate {
        val targetDow = specFor(symbol, fromDate).weeklyExpiryDay
        var candidate = fromDate
        for (i in 0..7) {
            if (candidate.dayOfWeek == targetDow) {
                val adjusted = resolveHolidayAdjustedExpiry(candidate, holidays)
                if (!adjusted.isBefore(fromDate)) return adjusted
            }
            candidate = candidate.plusDays(1)
        }
        return resolveHolidayAdjustedExpiry(fromDate.plusDays(7), holidays)
    }

    /** Returns trading days until expiry (0 = 0-DTE expiry day, 1 = 1-DTE pre-expiry day). */
    fun tradingDaysToExpiry(
        symbol: String,
        fromDate: LocalDate = LocalDate.now(IST_ZONE),
        holidays: Set<LocalDate> = KNOWN_HOLIDAYS_2026_2027
    ): Int {
        val expiry = nextWeeklyExpiryDate(symbol, fromDate, holidays)
        if (!expiry.isAfter(fromDate)) return 0
        var count = 0
        var cur = fromDate.plusDays(1)
        while (!cur.isAfter(expiry)) {
            if (isTradingDay(cur, holidays)) count++
            cur = cur.plusDays(1)
        }
        return count
    }

    /**
     * Exact trading minutes remaining until 15:30 IST settlement, floored at 1.0 minute
     * to prevent division-by-zero near expiry close.
     */
    fun tradingMinutesRemaining(
        now: ZonedDateTime,
        expiryDate: LocalDate,
        holidays: Set<LocalDate> = KNOWN_HOLIDAYS_2026_2027
    ): Double {
        val ist = now.withZoneSameInstant(IST_ZONE)
        val today = ist.toLocalDate()
        val time = ist.toLocalTime()

        if (expiryDate.isBefore(today)) return 1.0
        if (expiryDate == today) {
            if (!time.isBefore(MARKET_CLOSE)) return 1.0
            if (time.isBefore(MARKET_OPEN)) return TRADING_MINUTES_PER_DAY
            val mins = ChronoUnit.SECONDS.between(time, MARKET_CLOSE) / 60.0
            return max(1.0, mins)
        }

        val todayRemaining = when {
            !isTradingDay(today, holidays) -> 0.0
            time.isBefore(MARKET_OPEN) -> TRADING_MINUTES_PER_DAY
            time.isBefore(MARKET_CLOSE) -> max(0.0, ChronoUnit.SECONDS.between(time, MARKET_CLOSE) / 60.0)
            else -> 0.0
        }
        var fullDays = 0
        var cur = today.plusDays(1)
        while (!cur.isAfter(expiryDate)) {
            if (isTradingDay(cur, holidays)) fullDays++
            cur = cur.plusDays(1)
        }
        return max(1.0, todayRemaining + fullDays * TRADING_MINUTES_PER_DAY)
    }
}

data class FullOptionGreeks(
    val ivDecimal: Double,
    val delta: Double,
    val gamma: Double,
    val thetaPerMinute: Double,
    val thetaPerDay: Double,
    val vegaPer1Pct: Double,
    val vanna: Double,
    val charmPerDay: Double,
    val vomma: Double = 0.0
)

data class StrikeExposure(
    val strike: Double,
    val callOi: Long,
    val putOi: Long,
    val callOiChange: Long,
    val putOiChange: Long,
    val callVolume: Long,
    val putVolume: Long,
    val callLtp: Double,
    val putLtp: Double,
    val callGreeks: FullOptionGreeks,
    val putGreeks: FullOptionGreeks,
    /** Net Dealer Gamma Exposure proxy in INR per 1% spot move (call long / put short heuristic). */
    val netGexInr: Double,
    /** Net Vanna Exposure proxy in INR per 1% IV change (capped near close). */
    val netVexInr: Double,
    /** Net Charm Exposure proxy in INR per day of decay (capped near close). */
    val netCexInr: Double,
    /** Net Vomma (vol-of-vol) proxy in INR per 1% IV^2 shock (capped near close). */
    val netVommaInr: Double = 0.0
) {
    val combinedOi: Long get() = callOi + putOi
    val straddlePremium: Double get() = callLtp + putLtp
}

data class ChainExposureSummary(
    val symbol: String,
    val spot: Double,
    val lotSize: Int,
    val expiryDate: LocalDate,
    val tradingDaysToExpiry: Int,
    val minutesRemaining: Double,
    val tYearsTrading: Double,
    val atmStrike: Double,
    val atmIvDecimal: Double,
    val atmStraddleInr: Double,
    val totalNetGexCr: Double,
    val totalNetVexCr: Double,
    val totalNetCexCr: Double,
    val totalNetVommaCr: Double = 0.0,
    /** Put wing IV minus Call wing IV (in percentage points, e.g., +2.4 means bearish put skew). */
    val putCallSkewPct: Double = 0.0,
    /** Standardized 25-Delta Risk Reversal (IV_25P - IV_25C) in percentage points. */
    val skew25dPct: Double = 0.0,
    /** Standardized 25-Delta Butterfly Curvature (0.5*(IV_25P + IV_25C) - IV_ATM) in percentage points. */
    val butterfly25dPct: Double = 0.0,
    /** False when the nearest 25-Delta wing quotes are stale/zero-OI or wildly wide. */
    val hasLiquidWings: Boolean = true,
    /** Time spent computing full chain Greeks & exposure metrics (ms). */
    val computeTimeMs: Double = 0.0,
    val otmCallOi: Long = 0L,
    val otmCallOiChange: Long = 0L,
    /** Linearly interpolated strike where net cumulative GEX crosses zero near spot. */
    val zeroGammaFlip: Double?,
    val maxCallOiStrike: Double,
    val maxCallOi: Long,
    val maxPutOiStrike: Double,
    val maxPutOi: Long,
    val straddlePinStrike: Double,
    val totalCallOi: Long,
    val totalPutOi: Long,
    val totalCallOiChange: Long,
    val totalPutOiChange: Long,
    val pcr: Double,
    val strikes: List<StrikeExposure>
)

/**
 * High-speed pure Kotlin Black-76 / Black-Scholes analytical Greeks & dealer exposure engine.
 * Directly computes Delta, Gamma, Theta, Vega, Vanna, Charm, Net GEX/VEX/CEX, and a properly
 * linearly-interpolated Zero-Gamma Flip level across an option chain snapshot.
 */
object ChainGreeksEngine {
    const val DEFAULT_RISK_FREE_RATE: Double = 0.065
    private const val SQRT_2_PI = 2.5066282746310002
    private const val SQRT_2 = 1.4142135623730951
    private const val CRORE = 10_000_000.0
    // Cap Charm/Vanna magnitude when T shrinks into the final few minutes so CEX stays readable.
    private const val CHARM_CAP_PER_DAY = 0.45
    private const val VANNA_CAP = 5.0

    /**
     * Asset-specific annualization denominator so Theta/Charm/Gamma & Expected Move match
     * each market's true active trading hours.
     */
    fun annualMinutesFor(segment: MarketSegment): Double = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> IndexContractRegistry.ANNUAL_TRADING_MINUTES // 252 * 375 = 94,500
        MarketSegment.US_STOCK -> 252.0 * 390.0 // 98,280
        MarketSegment.MCX -> 252.0 * 870.0      // 219,240 (09:00–23:30 IST = 870m/day)
        MarketSegment.CRYPTO -> 365.0 * 1440.0  // 525,600 (24/7 calendar)
        MarketSegment.FOREX -> 252.0 * 1440.0   // 362,880 (24/5 FX)
    }

    fun sessionMinutesFor(segment: MarketSegment): Double = when (segment) {
        MarketSegment.NSE, MarketSegment.BSE -> 375.0
        MarketSegment.US_STOCK -> 390.0
        MarketSegment.MCX -> 870.0
        MarketSegment.CRYPTO, MarketSegment.FOREX -> 1440.0
    }

    /**
     * Exact active trading minutes remaining until expiry close using segment-specific session hours.
     * Preserves IndexContractRegistry NSE/BSE (09:15–15:30 IST) behavior unchanged while fixing MCX
     * (09:00–23:30 IST) so Greeks/IV/DTE stay accurate throughout the evening session.
     */
    fun tradingMinutesRemainingForSegment(
        now: ZonedDateTime,
        expiryDate: LocalDate,
        segment: MarketSegment,
        holidays: Set<LocalDate>? = null
    ): Double {
        if (segment == MarketSegment.NSE || segment == MarketSegment.BSE) {
            return if (holidays != null) {
                IndexContractRegistry.tradingMinutesRemaining(now, expiryDate, holidays)
            } else {
                IndexContractRegistry.tradingMinutesRemaining(now, expiryDate)
            }
        }
        val ist = now.withZoneSameInstant(IndexContractRegistry.IST_ZONE)
        val today = ist.toLocalDate()
        val time = ist.toLocalTime()
        val sessionMins = sessionMinutesFor(segment)
        val (openTime, closeTime) = when (segment) {
            MarketSegment.MCX -> LocalTime.of(9, 0) to LocalTime.of(23, 30)
            MarketSegment.CRYPTO, MarketSegment.FOREX -> LocalTime.MIN to LocalTime.of(23, 59, 59)
            MarketSegment.US_STOCK -> LocalTime.of(19, 0) to LocalTime.of(1, 30)
            else -> IndexContractRegistry.MARKET_OPEN to IndexContractRegistry.MARKET_CLOSE
        }

        if (expiryDate.isBefore(today)) return 1.0
        if (segment == MarketSegment.CRYPTO) {
            val mins = ChronoUnit.SECONDS.between(ist, expiryDate.plusDays(1).atStartOfDay(IndexContractRegistry.IST_ZONE)) / 60.0
            return max(1.0, mins)
        }
        if (segment == MarketSegment.US_STOCK) {
            // Overnight IST session: fallback to full-day session calculation
            val remainingDays = max(0L, ChronoUnit.DAYS.between(today, expiryDate)).toDouble()
            val curRem = if (time.isBefore(LocalTime.of(1, 30))) {
                ChronoUnit.SECONDS.between(time, LocalTime.of(1, 30)) / 60.0
            } else if (!time.isBefore(LocalTime.of(19, 0))) {
                ChronoUnit.SECONDS.between(time, LocalTime.MAX) / 60.0 + 90.0
            } else {
                sessionMins
            }
            return max(1.0, curRem + remainingDays * sessionMins)
        }

        if (expiryDate == today) {
            if (!time.isBefore(closeTime)) return 1.0
            if (time.isBefore(openTime)) return sessionMins
            return max(1.0, ChronoUnit.SECONDS.between(time, closeTime) / 60.0)
        }

        val isDayOpen = { d: LocalDate ->
            if (holidays != null) IndexContractRegistry.isTradingDay(d, holidays)
            else IndexContractRegistry.isTradingDay(d)
        }
        val todayRemaining = when {
            !isDayOpen(today) -> 0.0
            time.isBefore(openTime) -> sessionMins
            time.isBefore(closeTime) -> max(0.0, ChronoUnit.SECONDS.between(time, closeTime) / 60.0)
            else -> 0.0
        }
        var fullDays = 0
        var cur = today.plusDays(1)
        while (!cur.isAfter(expiryDate)) {
            if (isDayOpen(cur)) fullDays++
            cur = cur.plusDays(1)
        }
        return max(1.0, todayRemaining + fullDays * sessionMins)
    }

    fun computeFullGreeks(
        forwardOrSpot: Double,
        strike: Double,
        minutesRemaining: Double,
        riskFreeRate: Double,
        sigmaDecimal: Double,
        isCall: Boolean,
        useBlack76: Boolean = true,
        annualMinutes: Double = IndexContractRegistry.ANNUAL_TRADING_MINUTES,
        dividendYield: Double = 0.0
    ): FullOptionGreeks {
        val safeSpot = max(forwardOrSpot, 1e-6)
        val safeStrike = max(strike, 1e-6)
        val safeMins = max(1.0, minutesRemaining)
        val safeAnnualMins = max(1_440.0, annualMinutes)
        val t = safeMins / safeAnnualMins
        val sigma = sigmaDecimal.coerceIn(0.03, 2.50)
        val sqrtT = sqrt(t)
        val carry = if (useBlack76) 0.0 else (riskFreeRate - dividendYield)
        val discount = exp(-riskFreeRate * t)
        val divDiscount = if (useBlack76) discount else exp(-dividendYield * t)

        val d1 = (ln(safeSpot / safeStrike) + (carry + 0.5 * sigma * sigma) * t) / (sigma * sqrtT)
        val d2 = d1 - sigma * sqrtT
        val pdfD1 = normPdf(d1)

        val delta = if (useBlack76) {
            if (isCall) discount * normCdf(d1) else -discount * normCdf(-d1)
        } else {
            if (isCall) divDiscount * normCdf(d1) else -divDiscount * normCdf(-d1)
        }.coerceIn(-1.0, 1.0)

        val gamma = (divDiscount * pdfD1 / (safeSpot * sigma * sqrtT)).coerceAtLeast(0.0)
        val vegaPer1Pct = ((safeSpot * divDiscount * pdfD1 * sqrtT) / 100.0).coerceAtLeast(0.0)

        val annualTheta = if (useBlack76) {
            val base = -(safeSpot * discount * pdfD1 * sigma) / (2.0 * sqrtT)
            val rateTerm = if (isCall) {
                riskFreeRate * (safeSpot * discount * normCdf(d1) - safeStrike * discount * normCdf(d2))
            } else {
                riskFreeRate * (safeStrike * discount * normCdf(-d2) - safeSpot * discount * normCdf(-d1))
            }
            base + rateTerm
        } else {
            if (isCall) {
                -(safeSpot * divDiscount * pdfD1 * sigma) / (2.0 * sqrtT) -
                    riskFreeRate * safeStrike * discount * normCdf(d2) +
                    dividendYield * safeSpot * divDiscount * normCdf(d1)
            } else {
                -(safeSpot * divDiscount * pdfD1 * sigma) / (2.0 * sqrtT) +
                    riskFreeRate * safeStrike * discount * normCdf(-d2) -
                    dividendYield * safeSpot * divDiscount * normCdf(-d1)
            }
        }
        val thetaPerDay = annualTheta / IndexContractRegistry.TRADING_DAYS_PER_YEAR
        val thetaPerMinute = annualTheta / safeAnnualMins

        // Analytical Vanna: d(Delta)/d(sigma) = -divDiscount * n(d1) * d2 / sigma
        val rawVanna = -divDiscount * pdfD1 * d2 / sigma
        val vanna = rawVanna.coerceIn(-VANNA_CAP, VANNA_CAP)

        // Analytical Charm: -d(Delta)/dT scaled per trading day
        val rawCharmAnnual = if (useBlack76) {
            val term = discount * pdfD1 * d2 / (2.0 * t)
            if (isCall) {
                riskFreeRate * discount * normCdf(d1) - term
            } else {
                -riskFreeRate * discount * normCdf(-d1) - term
            }
        } else {
            divDiscount * pdfD1 * (2.0 * carry * t - d2 * sigma * sqrtT) / (2.0 * t * sigma * sqrtT)
        }
        val charmPerDay = (rawCharmAnnual / IndexContractRegistry.TRADING_DAYS_PER_YEAR)
            .coerceIn(-CHARM_CAP_PER_DAY, CHARM_CAP_PER_DAY)

        // Analytical Vomma (Volga): d(Vega)/d(sigma) = Vega_per_1% * d1 * d2 / sigma
        val rawVomma = (vegaPer1Pct * d1 * d2) / sigma
        val vomma = rawVomma.coerceIn(-25.0, 25.0)

        return FullOptionGreeks(
            ivDecimal = sigma,
            delta = delta,
            gamma = gamma,
            thetaPerMinute = thetaPerMinute,
            thetaPerDay = thetaPerDay,
            vegaPer1Pct = vegaPer1Pct,
            vanna = vanna,
            charmPerDay = charmPerDay,
            vomma = vomma
        )
    }

    /**
     * Evaluates an entire [OptionChainSnapshot] into strike-level Greeks & exposure proxies.
     *
     * Note on dealer sign convention: Static OI cannot reveal true institutional vs retail side.
     * We apply a single consistent proxy convention across GEX, VEX, and CEX:
     * Calls contribute positive dealer gamma/vanna/charm sign (+Call OI) and Puts negative (-Put OI),
     * avoiding the contradictory "long calls / short puts for GEX, short both for VEX/CEX" mismatch.
     */
    fun analyzeChain(
        symbol: String,
        spot: Double,
        chain: OptionChainSnapshot,
        lotSize: Int,
        fallbackIvDecimal: Double = 0.14,
        now: ZonedDateTime = ZonedDateTime.now(IndexContractRegistry.IST_ZONE),
        riskFreeRate: Double = DEFAULT_RISK_FREE_RATE,
        segment: MarketSegment = MarketSegment.NSE,
        useBlack76: Boolean = true,
        dividendYield: Double = 0.0
    ): ChainExposureSummary {
        val startNanos = System.nanoTime()
        val istNow = now.withZoneSameInstant(IndexContractRegistry.IST_ZONE)
        val parsedExpiryDate = chain.expiry.takeIf { it.isNotBlank() }?.let { lbl ->
            OptionGreeksCalculator.parseExpiryToMillis(lbl)?.let { millis ->
                java.time.Instant.ofEpochMilli(millis).atZone(IndexContractRegistry.IST_ZONE).toLocalDate()
            }
        } ?: IndexContractRegistry.nextWeeklyExpiryDate(symbol, istNow.toLocalDate())

        val effectiveExpiry = IndexContractRegistry.resolveHolidayAdjustedExpiry(parsedExpiryDate)
        val minsRemaining = tradingMinutesRemainingForSegment(istNow, effectiveExpiry, segment)
        val annualMins = annualMinutesFor(segment)
        val tYearsTrading = minsRemaining / annualMins
        val dteTrading = IndexContractRegistry.tradingDaysToExpiry(symbol, istNow.toLocalDate())
            .let { if (effectiveExpiry == istNow.toLocalDate()) 0 else max(1, it) }

        val sortedRows = chain.rows.sortedBy { it.strikePrice.toDouble() }
        val strikes = ArrayList<StrikeExposure>(sortedRows.size)

        var totalCallOi = 0L
        var totalPutOi = 0L
        var totalCallOiChg = 0L
        var totalPutOiChg = 0L
        var maxCallOi = -1L
        var maxCallOiStrike = spot
        var maxPutOi = -1L
        var maxPutOiStrike = spot
        var maxCombinedOi = -1L
        var pinStrike = spot
        var sumGex = 0.0
        var sumVex = 0.0
        var sumCex = 0.0
        var sumVomma = 0.0
        var otmCallOi = 0L
        var otmCallOiChg = 0L
        var putWingIvSum = 0.0
        var putWingCount = 0
        var callWingIvSum = 0.0
        var callWingCount = 0

        val baseIv = (chain.atmIvPercent?.div(100.0) ?: fallbackIvDecimal).coerceIn(0.04, 1.80)
        val spotSq01 = spot * spot * 0.01

        for (row in sortedRows) {
            val k = row.strikePrice.toDouble()
            if (k <= 0.0) continue
            val call = row.call
            val put = row.put
            val callOi = call?.openInterest ?: 0L
            val putOi = put?.openInterest ?: 0L
            val callOiChg = call?.oiChange ?: 0L
            val putOiChg = put?.oiChange ?: 0L
            val callVol = call?.volume ?: 0L
            val putVol = put?.volume ?: 0L
            val callLtp = call?.ltp?.toDouble() ?: 0.0
            val putLtp = put?.ltp?.toDouble() ?: 0.0
            val callPx = call?.midPriceOrLtp() ?: 0.0
            val putPx = put?.midPriceOrLtp() ?: 0.0

            val callIv = resolveIv(call?.greeks?.ivPercent, spot, k, tYearsTrading, riskFreeRate, callPx, true, baseIv, useBlack76, dividendYield)
            val putIv = resolveIv(put?.greeks?.ivPercent, spot, k, tYearsTrading, riskFreeRate, putPx, false, baseIv, useBlack76, dividendYield)

            val callGreeks = computeFullGreeks(
                forwardOrSpot = spot,
                strike = k,
                minutesRemaining = minsRemaining,
                riskFreeRate = riskFreeRate,
                sigmaDecimal = callIv,
                isCall = true,
                useBlack76 = useBlack76,
                annualMinutes = annualMins,
                dividendYield = dividendYield
            )
            val putGreeks = computeFullGreeks(
                forwardOrSpot = spot,
                strike = k,
                minutesRemaining = minsRemaining,
                riskFreeRate = riskFreeRate,
                sigmaDecimal = putIv,
                isCall = false,
                useBlack76 = useBlack76,
                annualMinutes = annualMins,
                dividendYield = dividendYield
            )

            // Consistent proxy sign convention (+Call OI / -Put OI)
            val netGexInr = (callOi * callGreeks.gamma - putOi * putGreeks.gamma) * lotSize * spotSq01
            val netVexInr = (callOi * callGreeks.vanna - putOi * putGreeks.vanna) * lotSize * spot * 0.01
            val netCexInr = (callOi * callGreeks.charmPerDay - putOi * putGreeks.charmPerDay) * lotSize * spot
            val netVommaInr = (callOi * callGreeks.vomma + putOi * putGreeks.vomma) * lotSize * 0.01

            totalCallOi += callOi
            totalPutOi += putOi
            totalCallOiChg += callOiChg
            totalPutOiChg += putOiChg
            sumGex += netGexInr
            sumVex += netVexInr
            sumCex += netCexInr
            sumVomma += netVommaInr

            if (k > spot * 1.005) {
                otmCallOi += callOi
                otmCallOiChg += callOiChg
                if (k <= spot * 1.04 && callIv > 0.03) {
                    callWingIvSum += callIv
                    callWingCount++
                }
            } else if (k < spot * 0.995 && k >= spot * 0.96 && putIv > 0.03) {
                putWingIvSum += putIv
                putWingCount++
            }

            if (callOi > maxCallOi) {
                maxCallOi = callOi
                maxCallOiStrike = k
            }
            if (putOi > maxPutOi) {
                maxPutOi = putOi
                maxPutOiStrike = k
            }
            val combined = callOi + putOi
            if (combined > maxCombinedOi) {
                maxCombinedOi = combined
                pinStrike = k
            }

            strikes += StrikeExposure(
                strike = k,
                callOi = callOi,
                putOi = putOi,
                callOiChange = callOiChg,
                putOiChange = putOiChg,
                callVolume = callVol,
                putVolume = putVol,
                callLtp = callLtp,
                putLtp = putLtp,
                callGreeks = callGreeks,
                putGreeks = putGreeks,
                netGexInr = netGexInr,
                netVexInr = netVexInr,
                netCexInr = netCexInr,
                netVommaInr = netVommaInr
            )
        }

        val atmEntry = strikes.minByOrNull { abs(it.strike - spot) }
        val atmStrike = atmEntry?.strike ?: chain.atmStrike.toDouble().takeIf { it > 0.0 } ?: spot
        val atmIv = if (atmEntry != null) {
            0.5 * (atmEntry.callGreeks.ivDecimal + atmEntry.putGreeks.ivDecimal)
        } else {
            baseIv
        }
        val putWingIv = if (putWingCount > 0) putWingIvSum / putWingCount else atmIv
        val callWingIv = if (callWingCount > 0) callWingIvSum / callWingCount else atmIv
        val putCallSkewPct = (putWingIv - callWingIv) * 100.0

        // Standardized 25-Delta Risk Reversal (Skew) & Butterfly Curvature over liquid strikes only
        val liquidCalls = strikes.filter { it.callOi > 0L && it.callLtp > 0.05 && it.callGreeks.ivDecimal in 0.03..2.0 }
        val liquidPuts = strikes.filter { it.putOi > 0L && it.putLtp > 0.05 && it.putGreeks.ivDecimal in 0.03..2.0 }
        val c25 = liquidCalls.minByOrNull { abs(it.callGreeks.delta - 0.25) }
        val p25 = liquidPuts.minByOrNull { abs(abs(it.putGreeks.delta) - 0.25) }
        val hasLiquidWings = c25 != null && p25 != null &&
            abs(c25.callGreeks.delta - 0.25) <= 0.16 &&
            abs(abs(p25.putGreeks.delta) - 0.25) <= 0.16
        val iv25Call = if (hasLiquidWings) c25!!.callGreeks.ivDecimal else callWingIv
        val iv25Put = if (hasLiquidWings) p25!!.putGreeks.ivDecimal else putWingIv
        val skew25dPct = (iv25Put - iv25Call) * 100.0
        val butterfly25dPct = (0.5 * (iv25Put + iv25Call) - atmIv) * 100.0

        val atmStraddle = atmEntry?.straddlePremium ?: 0.0
        val zeroGammaFlip = findZeroGammaFlipInterpolated(strikes, spot)
        val pcr = if (totalCallOi > 0L) totalPutOi.toDouble() / totalCallOi.toDouble() else chain.pcr
        val computeTimeMs = (System.nanoTime() - startNanos) / 1_000_000.0

        return ChainExposureSummary(
            symbol = symbol.uppercase(Locale.US),
            spot = spot,
            lotSize = lotSize,
            expiryDate = effectiveExpiry,
            tradingDaysToExpiry = dteTrading,
            minutesRemaining = minsRemaining,
            tYearsTrading = tYearsTrading,
            atmStrike = atmStrike,
            atmIvDecimal = atmIv,
            atmStraddleInr = atmStraddle,
            totalNetGexCr = sumGex / CRORE,
            totalNetVexCr = sumVex / CRORE,
            totalNetCexCr = sumCex / CRORE,
            totalNetVommaCr = sumVomma / CRORE,
            putCallSkewPct = putCallSkewPct,
            skew25dPct = skew25dPct,
            butterfly25dPct = butterfly25dPct,
            hasLiquidWings = hasLiquidWings,
            computeTimeMs = computeTimeMs,
            otmCallOi = otmCallOi,
            otmCallOiChange = otmCallOiChg,
            zeroGammaFlip = zeroGammaFlip,
            maxCallOiStrike = maxCallOiStrike,
            maxCallOi = max(0L, maxCallOi),
            maxPutOiStrike = maxPutOiStrike,
            maxPutOi = max(0L, maxPutOi),
            straddlePinStrike = pinStrike,
            totalCallOi = totalCallOi,
            totalPutOi = totalPutOi,
            totalCallOiChange = totalCallOiChg,
            totalPutOiChange = totalPutOiChg,
            pcr = pcr,
            strikes = strikes
        )
    }

    /**
     * Finds the Zero-Gamma Flip strike via linear interpolation across sign changes of
     * cumulative net GEX, selecting the crossing closest to spot.
     * Avoids the common bug of picking a dead far-OTM strike via argmin(|GEX_K|).
     */
    fun findZeroGammaFlipInterpolated(strikes: List<StrikeExposure>, spot: Double): Double? {
        val liquid = strikes.filter { it.combinedOi > 0L }.sortedBy { it.strike }
        if (liquid.size < 2) return null

        val cumGex = DoubleArray(liquid.size)
        var running = 0.0
        for (i in liquid.indices) {
            running += liquid[i].netGexInr
            cumGex[i] = running
        }

        val crossings = mutableListOf<Double>()
        for (i in 0 until liquid.size - 1) {
            val g1 = cumGex[i]
            val g2 = cumGex[i + 1]
            if (g1 == 0.0) {
                crossings += liquid[i].strike
            } else if ((g1 < 0.0 && g2 > 0.0) || (g1 > 0.0 && g2 < 0.0)) {
                val frac = abs(g1) / (abs(g1) + abs(g2))
                val k1 = liquid[i].strike
                val k2 = liquid[i + 1].strike
                crossings += k1 + frac * (k2 - k1)
            }
        }
        if (crossings.isEmpty()) {
            // Fallback: check individual strike netGex sign flip closest to spot
            for (i in 0 until liquid.size - 1) {
                val g1 = liquid[i].netGexInr
                val g2 = liquid[i + 1].netGexInr
                if ((g1 < 0.0 && g2 > 0.0) || (g1 > 0.0 && g2 < 0.0)) {
                    val frac = abs(g1) / (abs(g1) + abs(g2))
                    crossings += liquid[i].strike + frac * (liquid[i + 1].strike - liquid[i].strike)
                }
            }
        }
        return crossings.minByOrNull { abs(it - spot) }
    }

    private fun resolveIv(
        brokerIvPct: Double?,
        spot: Double,
        strike: Double,
        tYears: Double,
        r: Double,
        midOrLtp: Double,
        isCall: Boolean,
        fallbackIv: Double,
        useBlack76: Boolean = true,
        dividendYield: Double = 0.0
    ): Double {
        if (brokerIvPct != null && brokerIvPct.isFinite() && brokerIvPct in 3.0..500.0) {
            return brokerIvPct / 100.0
        }
        if (midOrLtp > 0.05) {
            val solved = OptionGreeksCalculator.solveImpliedVolatility(
                spot = spot,
                strike = strike,
                t = tYears,
                r = r,
                marketPrice = midOrLtp,
                isCall = isCall,
                dividendYield = dividendYield,
                useBlack76 = useBlack76
            )
            if (solved != null && solved.isFinite() && solved in 0.005..5.0) return solved
        }
        return fallbackIv
    }

    private fun normPdf(x: Double): Double = exp(-0.5 * x * x) / SQRT_2_PI

    /** Abramowitz & Stegun 7.1.26 approximation (max error < 7.5e-8). */
    private fun normCdf(x: Double): Double {
        val sign = if (x < 0.0) -1.0 else 1.0
        val ax = abs(x) / SQRT_2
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
