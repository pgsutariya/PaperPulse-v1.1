package com.example.domain.options

import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeks
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.engine.OptionLegQuote
import com.example.domain.model.OptionType
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max

/** Scenario shocks applied across the live option chain in the What-If simulator. */
data class WhatIfScenario(
    /** Underlying spot move in percent (e.g. `+2.0` for +2%, `-3.5` for -3.5%). */
    val spotShockPercent: Double = 0.0,
    /** Absolute percentage-point IV shift (e.g. `+3.0` adds +3 vol points to every strike). */
    val ivShockPoints: Double = 0.0,
    /** Forward time decay in calendar days (e.g. `2.0` ages every option by 2 days). */
    val daysElapsed: Double = 0.0,
    val riskFreeRate: Double = 0.065
)

/** Re-priced side (Call or Put) for a single strike under a [WhatIfScenario]. */
data class WhatIfLegResult(
    val currentLtp: Double,
    val simulatedPrice: Double,
    val priceChange: Double,
    val currentIvPct: Double,
    val simulatedIvPct: Double,
    val currentDelta: Double,
    val simulatedDelta: Double
)

/** One row in the Chain What-If simulation table. */
data class WhatIfChainRow(
    val strikePrice: BigDecimal,
    val isAtm: Boolean,
    val call: WhatIfLegResult?,
    val put: WhatIfLegResult?
)

/** Full Chain What-If snapshot including ATM straddle impact. */
data class ChainWhatIfResult(
    val scenario: WhatIfScenario,
    val baseSpot: Double,
    val simulatedSpot: Double,
    val baseDteDays: Double,
    val simulatedDteDays: Double,
    val atmStraddleCurrent: Double,
    val atmStraddleSimulated: Double,
    val rows: List<WhatIfChainRow>
) {
    val atmStraddleChange: Double get() = atmStraddleSimulated - atmStraddleCurrent
}

/** Dealer Gamma Exposure profile for one strike (in ₹ Crore per 1% spot move). */
data class StrikeGexRow(
    val strikePrice: BigDecimal,
    val isAtm: Boolean,
    val callOi: Long,
    val putOi: Long,
    /** Positive value: dealers long call gamma (+pinning / mean-reverting). */
    val callGexCr: Double,
    /** Negative value: dealers short put gamma (−destabilizing / trend-amplifying). */
    val putGexCr: Double,
    /** Net dealer GEX (`callGexCr + putGexCr`) in ₹ Crore per 1% move. */
    val netGexCr: Double
)

/** Overall dealer gamma regime derived from net GEX. */
enum class GammaRegime(val label: String, val summary: String) {
    POSITIVE("Positive Gamma", "Dealers hedge against moves — expect pinning & mean reversion near Call/Put walls."),
    NEGATIVE("Negative Gamma", "Dealers hedge with moves — expect faster breakouts & higher realized volatility."),
    NEUTRAL("Balanced Gamma", "Dealer gamma is near flat — spot is close to the zero-gamma flip zone.")
}

/** Aggregated GEX profile across the active option chain expiry. */
data class GexProfileResult(
    val spotPrice: Double,
    val totalCallGexCr: Double,
    val totalPutGexCr: Double,
    val netGexCr: Double,
    val zeroGammaFlipStrike: Double?,
    val callWallStrike: BigDecimal?,
    val putWallStrike: BigDecimal?,
    val regime: GammaRegime,
    val rows: List<StrikeGexRow>
)

/** Standard Indian derivatives Price + OI built-up quadrant classification. */
enum class OptionBuiltUpType(val label: String, val shortLabel: String) {
    LONG_BUILD_UP("Long Build-up", "LBU"),
    SHORT_BUILD_UP("Short Build-up", "SBU"),
    SHORT_COVERING("Short Covering", "SC"),
    LONG_UNWINDING("Long Unwinding", "LU"),
    NEUTRAL("Neutral", "NEU")
}

/** Single Call or Put leg evaluated for Unusual Option Activity (UOA) and Built-up quadrant. */
data class UnusualOptionActivityItem(
    val symbol: String,
    val tradingSymbol: String,
    val strikePrice: BigDecimal,
    val optionType: OptionType,
    val ltp: BigDecimal,
    val netChange: Double,
    val changePercent: Double,
    val openInterest: Long,
    val oiChange: Long,
    val volume: Long,
    val ivPercent: Double,
    val volumeToOiRatio: Double,
    /** Relative volume vs. chain median volume (`>= 2.0` flags heavy turnover). */
    val relativeVolume: Double,
    val builtUp: OptionBuiltUpType,
    val isUnusual: Boolean,
    val unusualReasons: List<String>,
    val activityScore: Double
)

/** Summary counts + ranked unusual option legs for the UOA & Built-up Scanner. */
data class UoaAndBuiltUpSnapshot(
    val totalLegs: Int,
    val unusualCount: Int,
    val longBuildUpCount: Int,
    val shortBuildUpCount: Int,
    val shortCoveringCount: Int,
    val longUnwindingCount: Int,
    val items: List<UnusualOptionActivityItem>
)

/**
 * Pure-Kotlin Phase 2 Quant Options Lab engine powering:
 * - **Chain What-If Simulator** (Spot %, IV pts, and DTE shocks via Black-Scholes-Merton)
 * - **GEX (Gamma Exposure)** per strike & interpolated Zero-Gamma Flip level
 * - **Unusual Option Activity (UOA)** & **Option Built-up** quadrant scanner
 */
object OptionsQuantLabEngine {

    private const val DAYS_PER_YEAR = 365.0
    private const val CRORE = 10_000_000.0
    private const val MIN_DTE_YEARS = 1.0 / (365.0 * 24.0)

    /**
     * Re-prices every strike in [snapshot] (windowed around ATM) under [scenario]
     * using [OptionGreeksCalculator.blackScholesPrice] and [OptionGreeksCalculator.blackScholesGreeks].
     */
    fun computeWhatIf(
        snapshot: OptionChainSnapshot,
        scenario: WhatIfScenario,
        windowHalfStrikes: Int = 6
    ): ChainWhatIfResult {
        val baseSpot = snapshot.spotPrice.toDouble().coerceAtLeast(0.01)
        val simSpot = (baseSpot * (1.0 + scenario.spotShockPercent / 100.0)).coerceAtLeast(0.01)
        val baseT = OptionGreeksCalculator.parseExpiryToYears(snapshot.expiry, snapshot.updatedAtMillis)
        val baseDteDays = (baseT * DAYS_PER_YEAR).coerceAtLeast(0.25)
        val simDteDays = (baseDteDays - scenario.daysElapsed).coerceAtLeast(0.04)
        val simT = max(simDteDays / DAYS_PER_YEAR, MIN_DTE_YEARS)
        val fallbackIvPct = snapshot.atmIvPercent?.takeIf { it in 1.0..250.0 } ?: 16.0

        val windowRows = sliceWindowAroundAtm(snapshot, windowHalfStrikes)
        var atmStraddleCur = 0.0
        var atmStraddleSim = 0.0

        val simRows = windowRows.map { row ->
            val strike = row.strikePrice.toDouble()
            val callRes = row.call?.let { leg ->
                repriceLeg(leg, baseSpot, simSpot, baseT, simT, strike, true, scenario, fallbackIvPct)
            }
            val putRes = row.put?.let { leg ->
                repriceLeg(leg, baseSpot, simSpot, baseT, simT, strike, false, scenario, fallbackIvPct)
            }
            if (row.isAtm) {
                atmStraddleCur = (callRes?.currentLtp ?: 0.0) + (putRes?.currentLtp ?: 0.0)
                atmStraddleSim = (callRes?.simulatedPrice ?: 0.0) + (putRes?.simulatedPrice ?: 0.0)
            }
            WhatIfChainRow(
                strikePrice = row.strikePrice,
                isAtm = row.isAtm,
                call = callRes,
                put = putRes
            )
        }

        return ChainWhatIfResult(
            scenario = scenario,
            baseSpot = baseSpot,
            simulatedSpot = simSpot,
            baseDteDays = baseDteDays,
            simulatedDteDays = simDteDays,
            atmStraddleCurrent = atmStraddleCur,
            atmStraddleSimulated = atmStraddleSim,
            rows = simRows
        )
    }

    private fun repriceLeg(
        leg: OptionLegQuote,
        baseSpot: Double,
        simSpot: Double,
        baseT: Double,
        simT: Double,
        strike: Double,
        isCall: Boolean,
        scenario: WhatIfScenario,
        fallbackIvPct: Double
    ): WhatIfLegResult {
        val currentLtp = leg.ltp.toDouble().coerceAtLeast(0.0)
        val curGreeks: OptionGreeks = leg.greeks
            ?: OptionGreeksCalculator.computeGreeks(
                spot = baseSpot,
                strike = strike,
                timeToExpiryYears = baseT,
                optionPrice = currentLtp,
                isCall = isCall,
                riskFreeRate = scenario.riskFreeRate,
                fallbackIvDecimal = fallbackIvPct / 100.0
            )
        val currentIvPct = curGreeks.ivPercent.takeIf { it in 1.0..300.0 } ?: fallbackIvPct
        val simIvPct = (currentIvPct + scenario.ivShockPoints).coerceIn(2.0, 250.0)
        val simSigma = simIvPct / 100.0

        val simPrice = OptionGreeksCalculator.blackScholesPrice(
            spot = simSpot,
            strike = strike,
            t = simT,
            r = scenario.riskFreeRate,
            sigma = simSigma,
            isCall = isCall
        ).coerceAtLeast(0.05)

        val simGreeks = OptionGreeksCalculator.blackScholesGreeks(
            spot = simSpot,
            strike = strike,
            t = simT,
            r = scenario.riskFreeRate,
            sigma = simSigma,
            isCall = isCall
        )

        return WhatIfLegResult(
            currentLtp = currentLtp,
            simulatedPrice = simPrice,
            priceChange = simPrice - currentLtp,
            currentIvPct = currentIvPct,
            simulatedIvPct = simIvPct,
            currentDelta = curGreeks.delta,
            simulatedDelta = simGreeks.delta
        )
    }

    /**
     * Computes **Dealer Gamma Exposure (GEX)** per strike (in ₹ Crore per 1% spot move):
     * `Call GEX = +Call OI × Gamma × Spot² × 0.01 / 1e7`
     * `Put GEX  = −Put OI  × Gamma × Spot² × 0.01 / 1e7`
     *
     * Note: Indian exchange OI (`openInterest`) is already expressed in share/unit terms on Angel One;
     * if a row's gamma is missing, it is computed directly via Black-Scholes.
     */
    fun computeGexProfile(
        snapshot: OptionChainSnapshot,
        windowHalfStrikes: Int = 8
    ): GexProfileResult {
        val spot = snapshot.spotPrice.toDouble().coerceAtLeast(0.01)
        val tYears = OptionGreeksCalculator.parseExpiryToYears(snapshot.expiry, snapshot.updatedAtMillis)
        val fallbackIv = (snapshot.atmIvPercent?.takeIf { it in 1.0..250.0 } ?: 16.0) / 100.0
        val spotSqTimes1Pct = spot * spot * 0.01

        val windowRows = sliceWindowAroundAtm(snapshot, windowHalfStrikes)
        val gexRows = windowRows.map { row ->
            val k = row.strikePrice.toDouble()
            val callOi = row.call?.openInterest ?: 0L
            val putOi = row.put?.openInterest ?: 0L
            val callGamma = row.call?.greeks?.gamma?.takeIf { it > 0.0 && it.isFinite() }
                ?: OptionGreeksCalculator.computeGreeks(spot, k, tYears, row.call?.ltp?.toDouble() ?: 0.0, true, fallbackIvDecimal = fallbackIv).gamma
            val putGamma = row.put?.greeks?.gamma?.takeIf { it > 0.0 && it.isFinite() }
                ?: OptionGreeksCalculator.computeGreeks(spot, k, tYears, row.put?.ltp?.toDouble() ?: 0.0, false, fallbackIvDecimal = fallbackIv).gamma

            val callGexCr = (callOi.toDouble() * callGamma * spotSqTimes1Pct) / CRORE
            val putGexCr = -(putOi.toDouble() * putGamma * spotSqTimes1Pct) / CRORE
            StrikeGexRow(
                strikePrice = row.strikePrice,
                isAtm = row.isAtm,
                callOi = callOi,
                putOi = putOi,
                callGexCr = callGexCr,
                putGexCr = putGexCr,
                netGexCr = callGexCr + putGexCr
            )
        }

        val totalCallGex = gexRows.sumOf { it.callGexCr }
        val totalPutGex = gexRows.sumOf { it.putGexCr }
        val netGex = totalCallGex + totalPutGex
        val gross = abs(totalCallGex) + abs(totalPutGex)
        val regime = when {
            gross <= 1e-6 -> GammaRegime.NEUTRAL
            netGex / gross > 0.08 -> GammaRegime.POSITIVE
            netGex / gross < -0.08 -> GammaRegime.NEGATIVE
            else -> GammaRegime.NEUTRAL
        }

        val callWall = gexRows.maxByOrNull { it.callGexCr }?.takeIf { it.callGexCr > 0.0 }?.strikePrice
        val putWall = gexRows.minByOrNull { it.putGexCr }?.takeIf { it.putGexCr < 0.0 }?.strikePrice

        // Linearly interpolate the zero-gamma flip nearest to spot where net GEX changes sign.
        val flipStrike = findNearestZeroGammaFlip(gexRows, spot)

        return GexProfileResult(
            spotPrice = spot,
            totalCallGexCr = totalCallGex,
            totalPutGexCr = totalPutGex,
            netGexCr = netGex,
            zeroGammaFlipStrike = flipStrike,
            callWallStrike = callWall,
            putWallStrike = putWall,
            regime = regime,
            rows = gexRows
        )
    }

    private fun findNearestZeroGammaFlip(rows: List<StrikeGexRow>, spot: Double): Double? {
        if (rows.size < 2) return null
        val crossings = mutableListOf<Double>()
        for (i in 0 until rows.size - 1) {
            val a = rows[i]
            val b = rows[i + 1]
            val ga = a.netGexCr
            val gb = b.netGexCr
            if (ga == 0.0 && gb == 0.0) continue
            if ((ga < 0.0 && gb > 0.0) || (ga > 0.0 && gb < 0.0)) {
                val frac = abs(ga) / (abs(ga) + abs(gb))
                val kA = a.strikePrice.toDouble()
                val kB = b.strikePrice.toDouble()
                crossings.add(kA + (kB - kA) * frac)
            }
        }
        return crossings.minByOrNull { abs(it - spot) }
    }

    /** Classifies an option leg into one of the four standard Price + OI built-up quadrants. */
    fun classifyBuiltUp(priceChange: Double, oiChange: Long): OptionBuiltUpType = when {
        priceChange > 0.0 && oiChange > 0L -> OptionBuiltUpType.LONG_BUILD_UP
        priceChange < 0.0 && oiChange > 0L -> OptionBuiltUpType.SHORT_BUILD_UP
        priceChange > 0.0 && oiChange < 0L -> OptionBuiltUpType.SHORT_COVERING
        priceChange < 0.0 && oiChange < 0L -> OptionBuiltUpType.LONG_UNWINDING
        else -> OptionBuiltUpType.NEUTRAL
    }

    /**
     * Scans every Call and Put leg in [snapshot] for **Unusual Option Activity (UOA)** and
     * **Option Built-up** quadrant classifications.
     */
    fun scanUnusualActivity(snapshot: OptionChainSnapshot): UoaAndBuiltUpSnapshot {
        val allLegs = snapshot.rows.flatMap { row ->
            listOfNotNull(row.call, row.put)
        }
        if (allLegs.isEmpty()) {
            return UoaAndBuiltUpSnapshot(0, 0, 0, 0, 0, 0, emptyList())
        }

        val sortedVolumes = allLegs.map { it.volume }.filter { it > 0L }.sorted()
        val medianVolume = if (sortedVolumes.isNotEmpty()) {
            sortedVolumes[sortedVolumes.size / 2].toDouble().coerceAtLeast(1.0)
        } else 1.0

        val ivValues = allLegs.mapNotNull { it.greeks?.ivPercent?.takeIf { iv -> iv in 1.0..300.0 } }
        val avgIv = if (ivValues.isNotEmpty()) ivValues.average() else (snapshot.atmIvPercent ?: 16.0)
        val ivStd = if (ivValues.size >= 4) {
            val variance = ivValues.sumOf { (it - avgIv) * (it - avgIv) } / ivValues.size
            kotlin.math.sqrt(variance).coerceAtLeast(1.5)
        } else 3.0

        val items = allLegs.map { leg ->
            val netChg = leg.netChange.toDouble()
            val chgPct = leg.changePercent.toDouble()
            val oi = leg.openInterest.coerceAtLeast(0L)
            val vol = leg.volume.coerceAtLeast(0L)
            val volToOi = if (oi > 0L) vol.toDouble() / oi.toDouble() else 0.0
            val relVol = vol.toDouble() / medianVolume
            val iv = leg.greeks?.ivPercent ?: snapshot.atmIvPercent ?: avgIv
            val oiChgPct = if (oi > 0L) (abs(leg.oiChange).toDouble() / oi.toDouble()) * 100.0 else 0.0
            val ivZ = (iv - avgIv) / ivStd

            val reasons = mutableListOf<String>()
            if (volToOi >= 1.5 && vol > 0L) reasons.add("Vol/OI ${String.format(java.util.Locale.US, "%.1fx", volToOi)}")
            if (relVol >= 2.2 && vol > 0L) reasons.add("RelVol ${String.format(java.util.Locale.US, "%.1fx", relVol)}")
            if (oiChgPct >= 15.0 && abs(leg.oiChange) > 0L) reasons.add("ΔOI ${String.format(java.util.Locale.US, "%.0f%%", oiChgPct)}")
            if (ivZ >= 1.6) reasons.add("IV Spike")

            val score = (volToOi.coerceAtMost(10.0) * 30.0) +
                (relVol.coerceAtMost(8.0) * 15.0) +
                (oiChgPct.coerceAtMost(100.0) * 0.6) +
                (ivZ.coerceIn(0.0, 4.0) * 12.0)

            val builtUp = classifyBuiltUp(netChg, leg.oiChange)
            UnusualOptionActivityItem(
                symbol = leg.symbol,
                tradingSymbol = leg.tradingSymbol,
                strikePrice = leg.strikePrice,
                optionType = leg.optionType,
                ltp = leg.ltp.setScale(2, RoundingMode.HALF_UP),
                netChange = netChg,
                changePercent = chgPct,
                openInterest = oi,
                oiChange = leg.oiChange,
                volume = vol,
                ivPercent = iv,
                volumeToOiRatio = volToOi,
                relativeVolume = relVol,
                builtUp = builtUp,
                isUnusual = reasons.isNotEmpty(),
                unusualReasons = reasons,
                activityScore = score
            )
        }.sortedByDescending { it.activityScore }

        return UoaAndBuiltUpSnapshot(
            totalLegs = items.size,
            unusualCount = items.count { it.isUnusual },
            longBuildUpCount = items.count { it.builtUp == OptionBuiltUpType.LONG_BUILD_UP },
            shortBuildUpCount = items.count { it.builtUp == OptionBuiltUpType.SHORT_BUILD_UP },
            shortCoveringCount = items.count { it.builtUp == OptionBuiltUpType.SHORT_COVERING },
            longUnwindingCount = items.count { it.builtUp == OptionBuiltUpType.LONG_UNWINDING },
            items = items
        )
    }

    private fun sliceWindowAroundAtm(
        snapshot: OptionChainSnapshot,
        halfStrikes: Int
    ): List<OptionChainRow> {
        val sorted = snapshot.rows.sortedBy { it.strikePrice }
        val maxSize = halfStrikes * 2 + 1
        if (sorted.size <= maxSize) return sorted
        val atmIdx = sorted.indexOfFirst { it.isAtm }
            .takeIf { it >= 0 }
            ?: sorted.indices.minByOrNull { abs(sorted[it].strikePrice.subtract(snapshot.spotPrice).toDouble()) }
            ?: (sorted.size / 2)
        var start = (atmIdx - halfStrikes).coerceAtLeast(0)
        val end = (start + maxSize).coerceAtMost(sorted.size)
        if (end - start < maxSize) start = (end - maxSize).coerceAtLeast(0)
        return sorted.subList(start, end)
    }
}
