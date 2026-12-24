package com.example.domain.analysis

import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.model.MarketSegment
import kotlin.math.abs

/**
 * Pure mapper converting a live [OptionChainSnapshot] into inputs for [VwapWallConfluenceScorer].
 *
 * Safely converts [com.example.domain.engine.OptionGreeks.ivPercent] (e.g., `16.0`) to decimal
 * (`0.16`) and computes strike-level Net GEX proxy (`callOI * callGamma - putOI * putGamma`).
 */
object VwapOptionChainConfluenceMapper {

    fun toStrikeInputs(snapshot: OptionChainSnapshot): List<VwapStrikeWallInput> {
        val spot = snapshot.spotPrice.toDouble()
        val spotSq = if (spot.isFinite() && spot > 0.0) spot * spot * 0.01 else 1.0
        return snapshot.rows.map { row ->
            val call = row.call
            val put = row.put
            val callOi = call?.openInterest ?: 0L
            val putOi = put?.openInterest ?: 0L
            val callGamma = call?.greeks?.gamma ?: 0.0
            val putGamma = put?.greeks?.gamma ?: 0.0
            val netGex = (callOi.toDouble() * callGamma - putOi.toDouble() * putGamma) * spotSq

            val callIvDec = ((call?.greeks?.ivPercent ?: 0.0) / 100.0).coerceAtLeast(0.0)
            val putIvDec = ((put?.greeks?.ivPercent ?: 0.0) / 100.0).coerceAtLeast(0.0)
            val atmDelta = listOfNotNull(
                call?.greeks?.delta?.let(::abs),
                put?.greeks?.delta?.let(::abs)
            ).average().takeIf { !it.isNaN() && it > 0.0 }?.coerceIn(0.25, 0.75) ?: 0.50

            VwapStrikeWallInput(
                strike = row.strikePrice.toDouble(),
                callOi = callOi,
                putOi = putOi,
                callOiChange = call?.oiChange ?: 0L,
                putOiChange = put?.oiChange ?: 0L,
                netGex = netGex,
                callIvDecimal = callIvDec,
                putIvDecimal = putIvDec,
                atmDeltaAbs = atmDelta,
                itm1DeltaAbs = (atmDelta + 0.12).coerceIn(0.50, 0.85)
            )
        }
    }

    fun inferStrikeStep(snapshot: OptionChainSnapshot): Double {
        val sorted = snapshot.rows.map { it.strikePrice.toDouble() }.distinct().sorted()
        if (sorted.size < 2) {
            val spot = snapshot.spotPrice.toDouble()
            return if (spot > 40_000.0) 100.0 else 50.0
        }
        return sorted.zipWithNext { a, b -> b - a }.filter { it > 0.0 }.minOrNull() ?: 50.0
    }

    fun evaluateSnapshot(
        symbol: String,
        segment: MarketSegment?,
        snapshot: OptionChainSnapshot,
        vwapSnapshot: MultiAssetVwapSnapshot,
        lastClose: Double? = null,
        bandMult: Double = 2.0
    ): VwapWallConfluenceResult? {
        val lastPt = vwapSnapshot.lastVwap ?: return null
        if (snapshot.rows.isEmpty() || lastPt.stdDev <= 0.0) return null
        val spot = lastClose?.takeIf { it.isFinite() && it > 0.0 }
            ?: snapshot.spotPrice.toDouble().takeIf { it.isFinite() && it > 0.0 }
            ?: return null
        val upper2 = lastPt.upper(bandMult)
        val lower2 = lastPt.lower(bandMult)
        val strikeStep = inferStrikeStep(snapshot)
        val lotSize = snapshot.rows.firstNotNullOfOrNull { it.call?.lotSize ?: it.put?.lotSize }
        val strikes = toStrikeInputs(snapshot)
        return VwapWallConfluenceScorer.evaluate(
            symbol = symbol,
            segment = segment,
            spot = spot,
            upper2Sd = upper2,
            lower2Sd = lower2,
            vwap = lastPt.vwap,
            strikeStep = strikeStep,
            strikes = strikes,
            isClosedBeyondUpper2 = spot > upper2,
            isClosedBeyondLower2 = spot < lower2,
            explicitLotSize = lotSize,
            hasOptionsChain = true
        )
    }
}
