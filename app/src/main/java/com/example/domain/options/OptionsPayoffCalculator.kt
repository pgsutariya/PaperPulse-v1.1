package com.example.domain.options

import com.example.domain.model.OrderSide
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * Instrument kind for a single leg inside an options/futures multi-leg strategy.
 */
enum class OptionLegInstrumentType(val label: String) {
    CE("CE"),
    PE("PE"),
    FUT("FUT")
}

/**
 * Built-in multi-leg strategy presets supported by [OptionsPayoffCalculator.buildPresetStrategy].
 */
enum class OptionStrategyPreset(val label: String) {
    SHORT_STRADDLE("Short Straddle"),
    LONG_STRANGLE("Long Strangle"),
    BULL_CALL_SPREAD("Bull Call Spread"),
    IRON_CONDOR("Iron Condor")
}

/**
 * A single user-configured leg in the Strategy Builder or Expired Options Backtest preview.
 *
 * Monetary values (`strikePrice`, `entryPrice`) use [BigDecimal] exclusively.
 */
data class StrategyLeg(
    val id: String,
    val underlying: String,
    val side: OrderSide,
    val instrumentType: OptionLegInstrumentType,
    val strikePrice: BigDecimal,
    val expiry: String,
    val lots: Int,
    val lotSize: Int,
    val entryPrice: BigDecimal,
    val tradingSymbol: String = ""
) {
    /** Total contract quantity (`lots * lotSize`). */
    val totalQuantity: Int get() = (lots.coerceAtLeast(1)) * (lotSize.coerceAtLeast(1))
}

/**
 * A single point on the expiry payoff curve.
 */
data class PayoffPoint(
    val spotPrice: BigDecimal,
    val pnlAtExpiry: BigDecimal
)

/**
 * Summary and sampled expiry payoff curve returned by [OptionsPayoffCalculator.analyze].
 */
data class StrategyPayoffAnalysis(
    val points: List<PayoffPoint>,
    val maxProfit: BigDecimal?,
    val maxLoss: BigDecimal?,
    val isUnlimitedProfit: Boolean,
    val isUnlimitedLoss: Boolean,
    val breakevens: List<BigDecimal>,
    val netPremium: BigDecimal,
    val spotPrice: BigDecimal
) {
    companion object {
        val EMPTY = StrategyPayoffAnalysis(
            points = emptyList(),
            maxProfit = BigDecimal.ZERO,
            maxLoss = BigDecimal.ZERO,
            isUnlimitedProfit = false,
            isUnlimitedLoss = false,
            breakevens = emptyList(),
            netPremium = BigDecimal.ZERO,
            spotPrice = BigDecimal.ZERO
        )
    }
}

/**
 * Pure-Kotlin options & futures strategy payoff calculator at expiry.
 *
 * Uses [BigDecimal] for all strike, premium, and P&L calculations and has zero Android dependencies.
 */
object OptionsPayoffCalculator {

    private val MC = MathContext(12, RoundingMode.HALF_UP)

    /**
     * Computes exact expiry P&L in currency units for a single [leg] when the underlying settles at [spot].
     */
    fun legPayoffAtSpot(leg: StrategyLeg, spot: BigDecimal): BigDecimal {
        val qty = BigDecimal.valueOf(leg.totalQuantity.toLong())
        val perUnitPnl = when (leg.instrumentType) {
            OptionLegInstrumentType.CE -> {
                val intrinsic = spot.subtract(leg.strikePrice).max(BigDecimal.ZERO)
                if (leg.side == OrderSide.BUY) {
                    intrinsic.subtract(leg.entryPrice)
                } else {
                    leg.entryPrice.subtract(intrinsic)
                }
            }
            OptionLegInstrumentType.PE -> {
                val intrinsic = leg.strikePrice.subtract(spot).max(BigDecimal.ZERO)
                if (leg.side == OrderSide.BUY) {
                    intrinsic.subtract(leg.entryPrice)
                } else {
                    leg.entryPrice.subtract(intrinsic)
                }
            }
            OptionLegInstrumentType.FUT -> {
                val diff = spot.subtract(leg.entryPrice)
                if (leg.side == OrderSide.BUY) diff else diff.negate()
            }
        }
        return perUnitPnl.multiply(qty, MC).setScale(2, RoundingMode.HALF_UP)
    }

    /**
     * Computes combined expiry P&L across all [legs] at underlying settlement price [spot].
     */
    fun payoffAtSpot(legs: List<StrategyLeg>, spot: BigDecimal): BigDecimal {
        var total = BigDecimal.ZERO
        for (leg in legs) {
            total = total.add(legPayoffAtSpot(leg, spot))
        }
        return total.setScale(2, RoundingMode.HALF_UP)
    }

    /**
     * Computes net option premium cashflow (positive = net credit received, negative = net debit paid).
     * Futures legs contribute zero upfront option premium.
     */
    fun netOptionPremium(legs: List<StrategyLeg>): BigDecimal {
        var net = BigDecimal.ZERO
        for (leg in legs) {
            if (leg.instrumentType == OptionLegInstrumentType.FUT) continue
            val notional = leg.entryPrice.multiply(BigDecimal.valueOf(leg.totalQuantity.toLong()), MC)
            net = if (leg.side == OrderSide.SELL) net.add(notional) else net.subtract(notional)
        }
        return net.setScale(2, RoundingMode.HALF_UP)
    }

    /**
     * Evaluates the full payoff-at-expiry curve, breakeven points, and max profit / max loss
     * (including unlimited upside/downside slope detection) for [legs] around [spotPrice].
     */
    fun analyze(
        legs: List<StrategyLeg>,
        spotPrice: BigDecimal,
        sampleSteps: Int = 81
    ): StrategyPayoffAnalysis {
        if (legs.isEmpty()) {
            return StrategyPayoffAnalysis.EMPTY.copy(spotPrice = spotPrice)
        }
        val anchor = spotPrice.takeIf { it > BigDecimal.ZERO }
            ?: legs.firstOrNull { it.strikePrice > BigDecimal.ZERO }?.strikePrice
            ?: legs.first().entryPrice.takeIf { it > BigDecimal.ZERO }
            ?: BigDecimal("100")

        val optionStrikes = legs
            .filter { it.instrumentType != OptionLegInstrumentType.FUT && it.strikePrice > BigDecimal.ZERO }
            .map { it.strikePrice }
        val minRef = (optionStrikes + anchor).minOrNull() ?: anchor
        val maxRef = (optionStrikes + anchor).maxOrNull() ?: anchor
        val padding = maxRef.subtract(minRef)
            .max(anchor.multiply(BigDecimal("0.12"), MC))
            .max(BigDecimal("50"))
        val minSpot = minRef.subtract(padding).max(BigDecimal.ONE)
        val maxSpot = maxRef.add(padding)

        val steps = sampleSteps.coerceAtLeast(21)
        val stepSize = maxSpot.subtract(minSpot)
            .divide(BigDecimal.valueOf((steps - 1).toLong()), 6, RoundingMode.HALF_UP)

        // Include exact strikes and anchor spot in grid so kinks/peaks are never missed
        val gridSet = sortedSetOf<BigDecimal>()
        for (i in 0 until steps) {
            gridSet += minSpot.add(stepSize.multiply(BigDecimal.valueOf(i.toLong()), MC))
                .setScale(2, RoundingMode.HALF_UP)
        }
        gridSet += anchor.setScale(2, RoundingMode.HALF_UP)
        optionStrikes.forEach { s ->
            val rounded = s.setScale(2, RoundingMode.HALF_UP)
            if (rounded >= minSpot && rounded <= maxSpot) gridSet += rounded
        }

        val points = gridSet.map { s ->
            PayoffPoint(spotPrice = s, pnlAtExpiry = payoffAtSpot(legs, s))
        }

        // Detect unlimited profit / loss as spot -> +infinity (net delta slope above highest strike)
        val upperSlope = netUpperTailSlope(legs)
        val isUnlimitedProfit = upperSlope > BigDecimal.ZERO
        val isUnlimitedLoss = upperSlope < BigDecimal.ZERO

        // Also check zero-spot boundary (spot = 0) for accurate max profit/loss on puts & futures
        val pnlAtZero = payoffAtSpot(legs, BigDecimal.ZERO)
        val criticalPnls = points.map { it.pnlAtExpiry } + pnlAtZero

        val maxProfit = if (isUnlimitedProfit) null else criticalPnls.maxOrNull()?.setScale(2, RoundingMode.HALF_UP)
        val maxLoss = if (isUnlimitedLoss) null else criticalPnls.minOrNull()?.setScale(2, RoundingMode.HALF_UP)

        val breakevens = findBreakevens(points)

        return StrategyPayoffAnalysis(
            points = points,
            maxProfit = maxProfit,
            maxLoss = maxLoss,
            isUnlimitedProfit = isUnlimitedProfit,
            isUnlimitedLoss = isUnlimitedLoss,
            breakevens = breakevens,
            netPremium = netOptionPremium(legs),
            spotPrice = anchor.setScale(2, RoundingMode.HALF_UP)
        )
    }

    /**
     * Builds a ready-to-inspect multi-leg strategy around [atmStrike] and [strikeStep].
     */
    fun buildPresetStrategy(
        preset: OptionStrategyPreset,
        underlying: String,
        expiry: String,
        atmStrike: BigDecimal,
        strikeStep: BigDecimal,
        lotSize: Int,
        priceLookup: (OptionLegInstrumentType, BigDecimal) -> BigDecimal
    ): List<StrategyLeg> {
        val step = strikeStep.takeIf { it > BigDecimal.ZERO } ?: BigDecimal("50")
        val twoSteps = step.multiply(BigDecimal("2"))
        val fourSteps = step.multiply(BigDecimal("4"))

        fun leg(
            idx: Int,
            side: OrderSide,
            type: OptionLegInstrumentType,
            strike: BigDecimal
        ): StrategyLeg {
            val ltp = priceLookup(type, strike).max(BigDecimal("0.05")).setScale(2, RoundingMode.HALF_UP)
            return StrategyLeg(
                id = "${preset.name}_${idx}_${strike.stripTrailingZeros().toPlainString()}",
                underlying = underlying,
                side = side,
                instrumentType = type,
                strikePrice = strike.setScale(2, RoundingMode.HALF_UP),
                expiry = expiry,
                lots = 1,
                lotSize = lotSize.coerceAtLeast(1),
                entryPrice = ltp,
                tradingSymbol = "$underlying $expiry ${strike.stripTrailingZeros().toPlainString()} ${type.label}"
            )
        }

        return when (preset) {
            OptionStrategyPreset.SHORT_STRADDLE -> listOf(
                leg(1, OrderSide.SELL, OptionLegInstrumentType.CE, atmStrike),
                leg(2, OrderSide.SELL, OptionLegInstrumentType.PE, atmStrike)
            )
            OptionStrategyPreset.LONG_STRANGLE -> listOf(
                leg(1, OrderSide.BUY, OptionLegInstrumentType.CE, atmStrike.add(twoSteps)),
                leg(2, OrderSide.BUY, OptionLegInstrumentType.PE, atmStrike.subtract(twoSteps).max(step))
            )
            OptionStrategyPreset.BULL_CALL_SPREAD -> listOf(
                leg(1, OrderSide.BUY, OptionLegInstrumentType.CE, atmStrike),
                leg(2, OrderSide.SELL, OptionLegInstrumentType.CE, atmStrike.add(twoSteps))
            )
            OptionStrategyPreset.IRON_CONDOR -> listOf(
                leg(1, OrderSide.SELL, OptionLegInstrumentType.PE, atmStrike.subtract(twoSteps).max(step)),
                leg(2, OrderSide.BUY, OptionLegInstrumentType.PE, atmStrike.subtract(fourSteps).max(step)),
                leg(3, OrderSide.SELL, OptionLegInstrumentType.CE, atmStrike.add(twoSteps)),
                leg(4, OrderSide.BUY, OptionLegInstrumentType.CE, atmStrike.add(fourSteps))
            )
        }
    }

    /**
     * Net slope (`dP&L / dSpot`) as `spot -> +infinity`. Only Call and Futures legs have non-zero slope
     * above the highest strike.
     */
    private fun netUpperTailSlope(legs: List<StrategyLeg>): BigDecimal {
        var slope = BigDecimal.ZERO
        for (leg in legs) {
            if (leg.instrumentType == OptionLegInstrumentType.PE) continue
            val qty = BigDecimal.valueOf(leg.totalQuantity.toLong())
            slope = if (leg.side == OrderSide.BUY) slope.add(qty) else slope.subtract(qty)
        }
        return slope
    }

    private fun findBreakevens(points: List<PayoffPoint>): List<BigDecimal> {
        if (points.size < 2) return emptyList()
        val roots = mutableListOf<BigDecimal>()
        for (i in 0 until points.lastIndex) {
            val p1 = points[i]
            val p2 = points[i + 1]
            val y1 = p1.pnlAtExpiry
            val y2 = p2.pnlAtExpiry
            if (y1.compareTo(BigDecimal.ZERO) == 0) {
                addDistinctRoot(roots, p1.spotPrice)
            } else if ((y1 < BigDecimal.ZERO && y2 > BigDecimal.ZERO) || (y1 > BigDecimal.ZERO && y2 < BigDecimal.ZERO)) {
                // Linear interpolation on piecewise-linear expiry curve is exact between adjacent kinks
                val denom = y2.subtract(y1)
                if (denom.compareTo(BigDecimal.ZERO) != 0) {
                    val frac = y1.negate().divide(denom, 8, RoundingMode.HALF_UP)
                    val x = p1.spotPrice.add(p2.spotPrice.subtract(p1.spotPrice).multiply(frac, MC))
                        .setScale(2, RoundingMode.HALF_UP)
                    addDistinctRoot(roots, x)
                }
            }
        }
        if (points.last().pnlAtExpiry.compareTo(BigDecimal.ZERO) == 0) {
            addDistinctRoot(roots, points.last().spotPrice)
        }
        return roots
    }

    private fun addDistinctRoot(roots: MutableList<BigDecimal>, candidate: BigDecimal) {
        val rounded = candidate.setScale(2, RoundingMode.HALF_UP)
        if (roots.none { it.subtract(rounded).abs() <= BigDecimal("0.05") }) {
            roots += rounded
        }
    }
}
