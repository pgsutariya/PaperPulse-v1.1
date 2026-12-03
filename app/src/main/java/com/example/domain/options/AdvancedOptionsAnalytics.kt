package com.example.domain.options

import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Single strike point on the Volatility Skew curve comparing Call IV vs Put IV.
 *
 * @property strikePrice Strike price in underlying currency.
 * @property isAtm True when this strike is closest to the current spot price.
 * @property ceIvPercent Implied volatility (%) of the Call option, or `null` if unavailable.
 * @property peIvPercent Implied volatility (%) of the Put option, or `null` if unavailable.
 * @property skewSpread Put IV minus Call IV (`peIvPercent - ceIvPercent`), measuring downside put skew.
 */
data class IvSkewPoint(
    val strikePrice: BigDecimal,
    val isAtm: Boolean,
    val ceIvPercent: Double?,
    val peIvPercent: Double?,
    val skewSpread: Double?
)

/**
 * Projected 1-sigma (68.2%) and 2-sigma (95.4%) price boundaries at a given horizon along
 * the Volatility Probability Cone.
 *
 * @property daysAhead Calendar days forward from today (0 .. expiry DTE).
 * @property label Human-readable horizon label (e.g. "Now", "+2d", "Exp").
 * @property expectedMove1Sigma One-standard-deviation move in price units.
 * @property oneSigmaUpper Upper 1-sigma boundary (`spot + 1σ`).
 * @property oneSigmaLower Lower 1-sigma boundary (`spot - 1σ`).
 * @property twoSigmaUpper Upper 2-sigma boundary (`spot + 2σ`).
 * @property twoSigmaLower Lower 2-sigma boundary (`spot - 2σ`).
 */
data class ProbabilityConePoint(
    val daysAhead: Double,
    val label: String,
    val expectedMove1Sigma: BigDecimal,
    val oneSigmaUpper: BigDecimal,
    val oneSigmaLower: BigDecimal,
    val twoSigmaUpper: BigDecimal,
    val twoSigmaLower: BigDecimal
)

/**
 * Open Interest profile and intraday OI Change breakdown for one strike in the Multistrike OI view.
 *
 * @property strikePrice Strike price.
 * @property isAtm True if closest to spot.
 * @property callOi Total Call open interest.
 * @property putOi Total Put open interest.
 * @property callOiChange Intraday change in Call open interest.
 * @property putOiChange Intraday change in Put open interest.
 * @property netOiBias `putOi - callOi` (positive implies stronger put support; negative implies call resistance).
 * @property callLtp Call last traded price, or zero if missing.
 * @property putLtp Put last traded price, or zero if missing.
 */
data class StrikeOiProfileRow(
    val strikePrice: BigDecimal,
    val isAtm: Boolean,
    val callOi: Long,
    val putOi: Long,
    val callOiChange: Long,
    val putOiChange: Long,
    val netOiBias: Long,
    val callLtp: BigDecimal,
    val putLtp: BigDecimal
)

/**
 * Aggregated Advanced Options Analytics snapshot for one underlying & expiry.
 *
 * @property underlying Underlying symbol (e.g. "NIFTY").
 * @property expiry Expiry label.
 * @property spotPrice Current underlying spot price.
 * @property atmIvPercent ATM implied volatility in percent.
 * @property daysToExpiry Estimated calendar days to expiry.
 * @property maxCallOiStrike Highest Call OI strike (major resistance).
 * @property maxPutOiStrike Highest Put OI strike (major support).
 * @property totalCallOiChange Net intraday Call OI change across analyzed strikes.
 * @property totalPutOiChange Net intraday Put OI change across analyzed strikes.
 * @property ivSkewCurve Volatility skew points sorted ascending by strike.
 * @property probabilityCone Projected 1σ / 2σ expected price bands to expiry.
 * @property multistrikeOi Multistrike OI profile & OI change rows centered around ATM.
 */
data class AdvancedOptionsAnalyticsSnapshot(
    val underlying: String,
    val expiry: String,
    val spotPrice: BigDecimal,
    val atmIvPercent: Double,
    val daysToExpiry: Double,
    val maxCallOiStrike: BigDecimal?,
    val maxPutOiStrike: BigDecimal?,
    val totalCallOiChange: Long,
    val totalPutOiChange: Long,
    val ivSkewCurve: List<IvSkewPoint>,
    val probabilityCone: List<ProbabilityConePoint>,
    val multistrikeOi: List<StrikeOiProfileRow>
) {
    companion object {
        val EMPTY = AdvancedOptionsAnalyticsSnapshot(
            underlying = "",
            expiry = "",
            spotPrice = BigDecimal.ZERO,
            atmIvPercent = 0.0,
            daysToExpiry = 0.0,
            maxCallOiStrike = null,
            maxPutOiStrike = null,
            totalCallOiChange = 0L,
            totalPutOiChange = 0L,
            ivSkewCurve = emptyList(),
            probabilityCone = emptyList(),
            multistrikeOi = emptyList()
        )
    }
}

/**
 * Pure-Kotlin computation engine for Advanced Options Analytics:
 * - **Volatility Skew** (CE IV vs PE IV across strikes)
 * - **Probability Cone** (1σ & 2σ expected move bands from ATM IV and DTE)
 * - **Multistrike OI & OI Change Profile** (support/resistance wall detection)
 *
 * Uses [BigDecimal] for all price/strike quantities and [Double] for volatility/statistical math.
 */
object AdvancedOptionsAnalyticsEngine {

    private const val CALENDAR_DAYS_PER_YEAR = 365.0

    /**
     * Computes the full [AdvancedOptionsAnalyticsSnapshot] from a live or seeded [OptionChainSnapshot].
     *
     * @param snapshot Option chain snapshot containing strike rows, Greeks/IV, and OI.
     * @param strikeWindowAroundAtm Maximum number of strikes to include around ATM for skew and OI charts.
     * @param coneSteps Number of forward horizon steps along the probability cone (minimum 2).
     */
    fun analyzeSnapshot(
        snapshot: OptionChainSnapshot,
        strikeWindowAroundAtm: Int = 15,
        coneSteps: Int = 6
    ): AdvancedOptionsAnalyticsSnapshot {
        if (snapshot.rows.isEmpty()) return AdvancedOptionsAnalyticsSnapshot.EMPTY

        val centeredRows = sliceAroundAtm(snapshot, strikeWindowAroundAtm)
        val skew = computeIvSkew(centeredRows)
        val atmIv = snapshot.atmIvPercent?.takeIf { it > 0.5 && it < 300.0 }
            ?: skew.firstOrNull { it.isAtm }?.let { pt ->
                listOfNotNull(pt.ceIvPercent, pt.peIvPercent).takeIf { it.isNotEmpty() }?.average()
            }
            ?: 16.0

        val dteYears = OptionGreeksCalculator.parseExpiryToYears(snapshot.expiry, snapshot.updatedAtMillis)
        val dteDays = (dteYears * CALENDAR_DAYS_PER_YEAR).coerceIn(1.0, 90.0)
        val cone = computeProbabilityCone(
            spotPrice = snapshot.spotPrice,
            atmIvPercent = atmIv,
            daysToExpiry = dteDays,
            steps = coneSteps
        )
        val oiRows = computeMultistrikeOi(centeredRows)
        val maxCallStrike = snapshot.rows.maxByOrNull { it.call?.openInterest ?: 0L }?.strikePrice
        val maxPutStrike = snapshot.rows.maxByOrNull { it.put?.openInterest ?: 0L }?.strikePrice
        val totalCallDelta = oiRows.sumOf { it.callOiChange }
        val totalPutDelta = oiRows.sumOf { it.putOiChange }

        return AdvancedOptionsAnalyticsSnapshot(
            underlying = snapshot.underlying,
            expiry = snapshot.expiry,
            spotPrice = snapshot.spotPrice.setScale(2, RoundingMode.HALF_UP),
            atmIvPercent = atmIv,
            daysToExpiry = dteDays,
            maxCallOiStrike = maxCallStrike,
            maxPutOiStrike = maxPutStrike,
            totalCallOiChange = totalCallDelta,
            totalPutOiChange = totalPutDelta,
            ivSkewCurve = skew,
            probabilityCone = cone,
            multistrikeOi = oiRows
        )
    }

    /**
     * Extracts a Volatility Skew curve (Call IV vs Put IV and Put-Call Skew spread) across strikes.
     *
     * @param rows Option chain rows sorted by strike.
     * @return Sorted list of [IvSkewPoint] values.
     */
    fun computeIvSkew(rows: List<com.example.domain.engine.OptionChainRow>): List<IvSkewPoint> {
        return rows.sortedBy { it.strikePrice }.map { row ->
            val ceIv = row.call?.greeks?.ivPercent?.takeIf { it.isFinite() && it > 0.0 && it < 400.0 }
            val peIv = row.put?.greeks?.ivPercent?.takeIf { it.isFinite() && it > 0.0 && it < 400.0 }
            val spread = if (ceIv != null && peIv != null) peIv - ceIv else null
            IvSkewPoint(
                strikePrice = row.strikePrice,
                isAtm = row.isAtm,
                ceIvPercent = ceIv,
                peIvPercent = peIv,
                skewSpread = spread
            )
        }
    }

    /**
     * Computes 1-sigma (68.2%) and 2-sigma (95.4%) expected move cone bands from [spotPrice] and
     * annualized [atmIvPercent] over [daysToExpiry] calendar days.
     *
     * Formula: `1σ Move(t) = Spot × (IV / 100) × sqrt(t / 365)`
     *
     * @param spotPrice Current underlying spot price (must be positive).
     * @param atmIvPercent Annualized ATM implied volatility in percent (e.g., `15.5` for 15.5%).
     * @param daysToExpiry Horizon in calendar days.
     * @param steps Number of intermediate horizon intervals (returns `steps + 1` points from day 0 to DTE).
     */
    fun computeProbabilityCone(
        spotPrice: BigDecimal,
        atmIvPercent: Double,
        daysToExpiry: Double,
        steps: Int = 6
    ): List<ProbabilityConePoint> {
        if (spotPrice <= BigDecimal.ZERO) return emptyList()
        val safeIv = atmIvPercent.coerceIn(1.0, 250.0) / 100.0
        val safeDte = max(0.5, daysToExpiry)
        val safeSteps = steps.coerceIn(2, 24)
        val spotDouble = spotPrice.toDouble()

        return (0..safeSteps).map { idx ->
            val fraction = idx.toDouble() / safeSteps.toDouble()
            val days = safeDte * fraction
            val move1 = spotDouble * safeIv * sqrt(days / CALENDAR_DAYS_PER_YEAR)
            val bdMove1 = BigDecimal.valueOf(move1).setScale(2, RoundingMode.HALF_UP)
            val bdMove2 = BigDecimal.valueOf(move1 * 2.0).setScale(2, RoundingMode.HALF_UP)
            val lower1 = spotPrice.subtract(bdMove1).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
            val lower2 = spotPrice.subtract(bdMove2).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
            val upper1 = spotPrice.add(bdMove1).setScale(2, RoundingMode.HALF_UP)
            val upper2 = spotPrice.add(bdMove2).setScale(2, RoundingMode.HALF_UP)
            val label = when (idx) {
                0 -> "Now"
                safeSteps -> "Exp (${String.format(java.util.Locale.US, "%.0f", safeDte)}d)"
                else -> "+${String.format(java.util.Locale.US, "%.1f", days)}d"
            }
            ProbabilityConePoint(
                daysAhead = days,
                label = label,
                expectedMove1Sigma = bdMove1,
                oneSigmaUpper = upper1,
                oneSigmaLower = lower1,
                twoSigmaUpper = upper2,
                twoSigmaLower = lower2
            )
        }
    }

    /**
     * Builds the Multistrike Open Interest & Intraday OI Change ladder for [rows].
     */
    fun computeMultistrikeOi(rows: List<com.example.domain.engine.OptionChainRow>): List<StrikeOiProfileRow> {
        return rows.sortedBy { it.strikePrice }.map { row ->
            val callOi = row.call?.openInterest ?: 0L
            val putOi = row.put?.openInterest ?: 0L
            val callOiChg = row.call?.oiChange ?: 0L
            val putOiChg = row.put?.oiChange ?: 0L
            StrikeOiProfileRow(
                strikePrice = row.strikePrice,
                isAtm = row.isAtm,
                callOi = callOi,
                putOi = putOi,
                callOiChange = callOiChg,
                putOiChange = putOiChg,
                netOiBias = putOi - callOi,
                callLtp = row.call?.ltp ?: BigDecimal.ZERO,
                putLtp = row.put?.ltp ?: BigDecimal.ZERO
            )
        }
    }

    private fun sliceAroundAtm(
        snapshot: OptionChainSnapshot,
        maxStrikes: Int
    ): List<com.example.domain.engine.OptionChainRow> {
        val sorted = snapshot.rows.sortedBy { it.strikePrice }
        if (sorted.size <= maxStrikes) return sorted
        val atmIdx = sorted.indexOfFirst { it.isAtm }
            .takeIf { it >= 0 }
            ?: sorted.indices.minByOrNull { abs(sorted[it].strikePrice.subtract(snapshot.spotPrice).toDouble()) }
            ?: (sorted.size / 2)
        val half = maxStrikes / 2
        var start = (atmIdx - half).coerceAtLeast(0)
        val end = (start + maxStrikes).coerceAtMost(sorted.size)
        if (end - start < maxStrikes) {
            start = (end - maxStrikes).coerceAtLeast(0)
        }
        return sorted.subList(start, end)
    }
}
