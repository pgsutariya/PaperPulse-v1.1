package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.options.IndexLotSize
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Snapshot of one option-chain strike around a ±2 SD VWAP band boundary. */
data class VwapStrikeWallInput(
    val strike: Double,
    val callOi: Long,
    val putOi: Long,
    val callOiChange: Long,
    val putOiChange: Long,
    /** Net gamma exposure at strike (positive = pinning dealers, negative = accelerating). */
    val netGex: Double,
    /** Implied volatility in **decimal** form (e.g., `0.16` for 16% — matches ChainGreeksEngine). */
    val callIvDecimal: Double,
    val putIvDecimal: Double,
    /** Delta magnitude for 1-ITM / ATM contract translation (e.g., 0.50–0.65). */
    val atmDeltaAbs: Double = 0.50,
    val itm1DeltaAbs: Double = 0.62
)

enum class VwapWallVerdict(val label: String) {
    REVERSAL_WALL("Reversal Wall"),
    UNWINDING_SQUEEZE("Unwinding Squeeze"),
    IV_PANIC_VETO("IV Panic Veto"),
    NEUTRAL("No Wall")
}

/** Translated, tick-rounded multi-asset trade execution plan. */
data class VwapExecutionPlan(
    val symbol: String,
    val segment: MarketSegment?,
    val vehicleLabel: String, // e.g., "1-ITM PE", "ATM CE", "FUTURES", "PERP", "SPOT FX"
    val isLongDirection: Boolean,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val lotSize: Int,
    val currencySymbol: String,
    val riskPerUnit: Double,
    val riskPerLot: Double,
    val optionDeltaUsed: Double?,
    val estimatedOptionRiskPts: Double?
)

/** Output from [VwapWallConfluenceScorer.evaluate]. */
data class VwapWallConfluenceResult(
    val score: Int,
    val verdict: VwapWallVerdict,
    val nearestWallStrike: Double?,
    val wallTolerancePts: Double,
    val ivSkewDecimal: Double,
    val reason: String,
    val executionPlan: VwapExecutionPlan? = null
)

/**
 * Bug-fixed 0–100 OI / GEX / IV-Skew Wall Confluence Scorer at ±2 SD VWAP extensions.
 *
 * Fixes all defects from legacy snippets:
 * - **Decimal IV unit safety:** `ChainGreeksEngine` stores IV in decimal (`0.16` = 16%). Skew
 *   thresholds compare in decimals (`0.04` = 4 vol pts panic guard, `-0.015` = 1.5 vol pts).
 * - **Relative strike tolerance:** Replaces hardcoded `20 pt` with `max(strikeStep * 0.5, spot * 0.0012)`.
 * - **Dynamic lot sizing:** Uses [IndexLotSize.forSymbolOrDefault] instead of hardcoded `75`.
 * - **Multi-asset execution translation:** Returns Delta-adjusted Option plan (1-ITM for reversals,
 *   ATM for squeezes/breakouts) or direct Futures/Cash/Crypto/FX units with asset-specific tick rounding.
 */
object VwapWallConfluenceScorer {

    /** 4.0 vol pts in decimal IV units — panic skew threshold that vetoes counter-trend fades. */
    const val IV_PANIC_SKEW_DECIMAL = 0.04

    fun relativeTolerance(strikeStep: Double, spot: Double): Double =
        max(strikeStep * 0.5, spot * 0.0012)

    fun evaluate(
        symbol: String,
        segment: MarketSegment?,
        spot: Double,
        upper2Sd: Double,
        lower2Sd: Double,
        vwap: Double,
        strikeStep: Double,
        strikes: List<VwapStrikeWallInput>,
        isClosedBeyondUpper2: Boolean = spot > upper2Sd,
        isClosedBeyondLower2: Boolean = spot < lower2Sd,
        explicitLotSize: Int? = null,
        hasOptionsChain: Boolean = strikes.isNotEmpty()
    ): VwapWallConfluenceResult {
        val tol = relativeTolerance(strikeStep, spot)
        val tick = MultiAssetVwapBandsEngine.tickSizeFor(segment, symbol)
        val lot = explicitLotSize ?: IndexLotSize.forSymbolOrDefault(symbol, default = 1)
        val currency = segment?.currencySymbol ?: "₹"

        if (strikes.isEmpty() || !spot.isFinite() || spot <= 0.0) {
            return VwapWallConfluenceResult(
                score = 0,
                verdict = VwapWallVerdict.NEUTRAL,
                nearestWallStrike = null,
                wallTolerancePts = tol,
                ivSkewDecimal = 0.0,
                reason = "No option-chain strike data"
            )
        }

        val testingUpper = abs(spot - upper2Sd) <= abs(spot - lower2Sd)
        val targetBand = if (testingUpper) upper2Sd else lower2Sd
        val nearest = strikes.minByOrNull { abs(it.strike - targetBand) }
            ?: return VwapWallConfluenceResult(0, VwapWallVerdict.NEUTRAL, null, tol, 0.0, "No matching strike")

        val dist = abs(nearest.strike - targetBand)
        if (dist > tol) {
            return VwapWallConfluenceResult(
                score = 15,
                verdict = VwapWallVerdict.NEUTRAL,
                nearestWallStrike = nearest.strike,
                wallTolerancePts = tol,
                ivSkewDecimal = nearest.putIvDecimal - nearest.callIvDecimal,
                reason = "Nearest strike ${nearest.strike} outside ±${"%.1f".format(tol)} pt wall tolerance"
            )
        }

        val totalOi = max(1L, nearest.callOi + nearest.putOi).toDouble()
        val dominantOiRatio = if (testingUpper) {
            nearest.callOi / totalOi
        } else {
            nearest.putOi / totalOi
        }
        val dominantDeltaOi = if (testingUpper) nearest.callOiChange else nearest.putOiChange

        // Decimal IV skew: Put IV − Call IV (positive = downside fear, negative = upside melt-up)
        val ivSkewDecimal = nearest.putIvDecimal - nearest.callIvDecimal
        val panicAgainstFade = if (testingUpper) {
            ivSkewDecimal <= -IV_PANIC_SKEW_DECIMAL // calls pricing 4+ vol pts richer than puts
        } else {
            ivSkewDecimal >= IV_PANIC_SKEW_DECIMAL // puts pricing 4+ vol pts richer than calls
        }

        // Unwinding squeeze: dominant wall sellers covering (ΔOI < 0) + close outside ±2 SD
        val unwindingSqueeze = (testingUpper && isClosedBeyondUpper2 && nearest.callOiChange < 0L) ||
            (!testingUpper && isClosedBeyondLower2 && nearest.putOiChange < 0L)

        var score = 0
        // 1. OI dominance (0–35 pts)
        score += ((dominantOiRatio - 0.35) / 0.45 * 35.0).roundToInt().coerceIn(0, 35)
        // 2. ΔOI velocity (0–25 pts for building wall; penalty if unwinding)
        score += when {
            dominantDeltaOi > 0L -> 25
            dominantDeltaOi == 0L -> 10
            else -> 0
        }
        // 3. Net GEX pinning support (0–25 pts)
        score += when {
            nearest.netGex > 0.0 -> 25
            nearest.netGex == 0.0 -> 10
            else -> 0
        }
        // 4. Skew stability (0–15 pts)
        score += when {
            panicAgainstFade -> 0
            abs(ivSkewDecimal) <= 0.015 -> 15
            else -> 8
        }
        score = score.coerceIn(0, 100)

        val verdict = when {
            unwindingSqueeze -> VwapWallVerdict.UNWINDING_SQUEEZE
            panicAgainstFade -> VwapWallVerdict.IV_PANIC_VETO
            score >= 60 -> VwapWallVerdict.REVERSAL_WALL
            else -> VwapWallVerdict.NEUTRAL
        }

        val entry = MultiAssetVwapBandsEngine.roundToTick(spot, tick)
        val sdEst = abs(upper2Sd - lower2Sd) / 4.0
        val executionPlan = when (verdict) {
            VwapWallVerdict.REVERSAL_WALL -> {
                val isLong = !testingUpper
                val sl = MultiAssetVwapBandsEngine.roundToTick(
                    if (isLong) lower2Sd - sdEst * 0.35 else upper2Sd + sdEst * 0.35,
                    tick
                )
                val t1 = MultiAssetVwapBandsEngine.roundToTick(vwap, tick)
                val t2 = MultiAssetVwapBandsEngine.roundToTick(
                    if (isLong) vwap + sdEst else vwap - sdEst,
                    tick
                )
                val delta = if (hasOptionsChain) nearest.itm1DeltaAbs else null
                buildPlan(
                    symbol = symbol, segment = segment, isLong = isLong, isReversal = true,
                    hasOptions = hasOptionsChain, entry = entry, sl = sl, t1 = t1, t2 = t2,
                    lot = lot, currency = currency, deltaUsed = delta
                )
            }
            VwapWallVerdict.UNWINDING_SQUEEZE -> {
                val isLong = testingUpper
                val sl = MultiAssetVwapBandsEngine.roundToTick(
                    if (isLong) upper2Sd - sdEst * 0.45 else lower2Sd + sdEst * 0.45,
                    tick
                )
                val t1 = MultiAssetVwapBandsEngine.roundToTick(
                    if (isLong) upper2Sd + sdEst else lower2Sd - sdEst,
                    tick
                )
                val t2 = MultiAssetVwapBandsEngine.roundToTick(
                    if (isLong) upper2Sd + sdEst * 2.0 else lower2Sd - sdEst * 2.0,
                    tick
                )
                val delta = if (hasOptionsChain) nearest.atmDeltaAbs else null
                buildPlan(
                    symbol = symbol, segment = segment, isLong = isLong, isReversal = false,
                    hasOptions = hasOptionsChain, entry = entry, sl = sl, t1 = t1, t2 = t2,
                    lot = lot, currency = currency, deltaUsed = delta
                )
            }
            else -> null
        }

        val reason = when (verdict) {
            VwapWallVerdict.REVERSAL_WALL ->
                "${if (testingUpper) "Call" else "Put"} wall @ ${nearest.strike} holding (score $score, +GEX)"
            VwapWallVerdict.UNWINDING_SQUEEZE ->
                "${if (testingUpper) "Call" else "Put"} writers unwinding @ ${nearest.strike} beyond ±2 SD"
            VwapWallVerdict.IV_PANIC_VETO ->
                "IV skew panic (${"%.1f".format(ivSkewDecimal * 100.0)} vol pts) blocks fade"
            VwapWallVerdict.NEUTRAL ->
                "Insufficient wall confluence ($score/100) @ ${nearest.strike}"
        }

        return VwapWallConfluenceResult(
            score = score,
            verdict = verdict,
            nearestWallStrike = nearest.strike,
            wallTolerancePts = tol,
            ivSkewDecimal = ivSkewDecimal,
            reason = reason,
            executionPlan = executionPlan
        )
    }

    private fun buildPlan(
        symbol: String,
        segment: MarketSegment?,
        isLong: Boolean,
        isReversal: Boolean,
        hasOptions: Boolean,
        entry: Double,
        sl: Double,
        t1: Double,
        t2: Double,
        lot: Int,
        currency: String,
        deltaUsed: Double?
    ): VwapExecutionPlan {
        val riskPts = abs(entry - sl)
        val estOptRisk = deltaUsed?.let { riskPts * it }
        val vehicle = when {
            hasOptions && isReversal -> if (isLong) "1-ITM CE" else "1-ITM PE"
            hasOptions && !isReversal -> if (isLong) "ATM CE" else "ATM PE"
            segment == MarketSegment.CRYPTO -> if (isLong) "LONG PERP" else "SHORT PERP"
            segment == MarketSegment.FOREX -> if (isLong) "BUY FX" else "SELL FX"
            else -> if (isLong) "BUY FUT/EQ" else "SELL FUT/EQ"
        }
        val riskPerUnit = estOptRisk ?: riskPts
        return VwapExecutionPlan(
            symbol = symbol,
            segment = segment,
            vehicleLabel = vehicle,
            isLongDirection = isLong,
            entryPrice = entry,
            stopLoss = sl,
            target1 = t1,
            target2 = t2,
            lotSize = lot,
            currencySymbol = currency,
            riskPerUnit = riskPts,
            riskPerLot = riskPerUnit * lot,
            optionDeltaUsed = deltaUsed,
            estimatedOptionRiskPts = estOptRisk
        )
    }
}
