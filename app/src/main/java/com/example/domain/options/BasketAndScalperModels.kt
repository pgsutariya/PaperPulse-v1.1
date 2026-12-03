package com.example.domain.options

import com.example.domain.model.OrderSide
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Single staged paper-order leg inside a multi-leg Basket Order.
 *
 * Basket legs are NEVER auto-executed; the user reviews the basket summary and explicitly
 * confirms submission before each leg is placed or sent to the Order Ticket.
 *
 * @property id Stable unique identifier for this basket leg.
 * @property underlying Underlying index/stock symbol (e.g. "NIFTY").
 * @property tradingSymbol Option or futures contract trading symbol.
 * @property side BUY or SELL direction.
 * @property instrumentType CE, PE, or FUT.
 * @property strikePrice Option strike price (zero for futures).
 * @property expiry Expiry label.
 * @property lots Number of lots (minimum 1).
 * @property lotSize Units per lot (minimum 1).
 * @property limitPrice Reference entry premium or futures price in INR.
 */
data class BasketOrderLeg(
    val id: String,
    val underlying: String,
    val tradingSymbol: String,
    val side: OrderSide,
    val instrumentType: OptionLegInstrumentType,
    val strikePrice: BigDecimal,
    val expiry: String,
    val lots: Int,
    val lotSize: Int,
    val limitPrice: BigDecimal
) {
    /** Total contract units (`lots * lotSize`). */
    val totalQuantity: Int
        get() = lots.coerceAtLeast(1) * lotSize.coerceAtLeast(1)

    /** Notional premium value (`limitPrice * totalQuantity`). */
    val premiumValue: BigDecimal
        get() = limitPrice.multiply(BigDecimal.valueOf(totalQuantity.toLong()))
            .setScale(2, RoundingMode.HALF_UP)
}

/**
 * Combined cashflow and indicative margin summary for a multi-leg Basket Order.
 *
 * @property legCount Total legs staged in the basket.
 * @property totalBuyValue Total debit value of all BUY legs.
 * @property totalSellValue Total credit value of all SELL legs.
 * @property netPremiumFlow `totalSellValue - totalBuyValue` (positive = net credit, negative = net debit).
 * @property estimatedMarginRequired Indicative paper margin required (accounting for hedge offset when both BUY and SELL legs exist).
 * @property hedgeBenefitInr Estimated margin reduction from offsetting hedge legs.
 */
data class BasketMarginSummary(
    val legCount: Int,
    val totalBuyValue: BigDecimal,
    val totalSellValue: BigDecimal,
    val netPremiumFlow: BigDecimal,
    val estimatedMarginRequired: BigDecimal,
    val hedgeBenefitInr: BigDecimal
) {
    companion object {
        val EMPTY = BasketMarginSummary(
            legCount = 0,
            totalBuyValue = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
            totalSellValue = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
            netPremiumFlow = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
            estimatedMarginRequired = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
            hedgeBenefitInr = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
        )
    }
}

/**
 * Risk management parameters for the Scalper Pro options scalping desk.
 *
 * @property maxRiskPerTradeInr Maximum allowed loss in INR for one scalp trade.
 * @property stopLossPoints Stop-loss distance in option premium points.
 * @property targetPoints Target profit distance in option premium points.
 * @property lots Number of lots to scalp.
 * @property lotSize Contract lot size.
 */
data class ScalperRiskGuardrails(
    val maxRiskPerTradeInr: BigDecimal = BigDecimal("5000.00"),
    val stopLossPoints: BigDecimal = BigDecimal("10.00"),
    val targetPoints: BigDecimal = BigDecimal("20.00"),
    val lots: Int = 1,
    val lotSize: Int = 50
)

/**
 * Computed risk/reward breakdown for a proposed Scalper Pro option scalp.
 *
 * @property side BUY or SELL direction.
 * @property quantity Total units (`lots * lotSize`).
 * @property entryPrice Reference entry premium.
 * @property stopLossPrice Computed stop-loss trigger price.
 * @property targetPrice Computed profit target price.
 * @property maxLossInr Maximum loss in INR if stop-loss triggers.
 * @property maxRewardInr Expected gain in INR if target hits.
 * @property riskRewardRatio `maxRewardInr / maxLossInr` (0.0 if stop-loss is zero).
 * @property exceedsRiskLimit True when `maxLossInr > guardrails.maxRiskPerTradeInr`.
 * @property suggestedMaxLots Maximum lots that stay within `maxRiskPerTradeInr`.
 */
data class ScalperTradeEvaluation(
    val side: OrderSide,
    val quantity: Int,
    val entryPrice: BigDecimal,
    val stopLossPrice: BigDecimal,
    val targetPrice: BigDecimal,
    val maxLossInr: BigDecimal,
    val maxRewardInr: BigDecimal,
    val riskRewardRatio: Double,
    val exceedsRiskLimit: Boolean,
    val suggestedMaxLots: Int
)

/**
 * Pure-Kotlin calculator for multi-leg Basket Order margin/cashflow aggregation and
 * Scalper Pro risk-management sizing.
 *
 * Uses [BigDecimal] exclusively for all monetary quantities and [Double] for dimensionless ratios.
 */
object BasketAndScalperCalculator {

    private val SHORT_OPTION_MARGIN_PER_LOT = BigDecimal("125000.00")
    private val FUTURES_MARGIN_PER_LOT = BigDecimal("150000.00")
    private val HEDGE_REDUCTION_FACTOR = BigDecimal("0.42")
    private val MIN_OPTION_PRICE = BigDecimal("0.05")

    /**
     * Converts a Strategy Builder [StrategyLeg] into a staged [BasketOrderLeg].
     */
    fun fromStrategyLeg(leg: StrategyLeg): BasketOrderLeg {
        return BasketOrderLeg(
            id = leg.id,
            underlying = leg.underlying,
            tradingSymbol = leg.tradingSymbol.ifBlank {
                "${leg.underlying} ${leg.expiry} ${leg.strikePrice.stripTrailingZeros().toPlainString()} ${leg.instrumentType.label}"
            },
            side = leg.side,
            instrumentType = leg.instrumentType,
            strikePrice = leg.strikePrice,
            expiry = leg.expiry,
            lots = leg.lots.coerceAtLeast(1),
            lotSize = leg.lotSize.coerceAtLeast(1),
            limitPrice = leg.entryPrice.max(MIN_OPTION_PRICE).setScale(2, RoundingMode.HALF_UP)
        )
    }

    /**
     * Computes aggregate debit/credit cashflow and indicative margin requirement for [legs].
     *
     * Hedge benefit is applied when the basket pairs SELL option legs with protective BUY option legs
     * on the same underlying.
     */
    fun summarizeBasket(legs: List<BasketOrderLeg>): BasketMarginSummary {
        if (legs.isEmpty()) return BasketMarginSummary.EMPTY

        var totalBuy = BigDecimal.ZERO
        var totalSell = BigDecimal.ZERO
        var rawMargin = BigDecimal.ZERO
        var shortOptionMargin = BigDecimal.ZERO
        var hasProtectiveBuyOption = false

        legs.forEach { leg ->
            val value = leg.premiumValue
            if (leg.side == OrderSide.BUY) {
                totalBuy = totalBuy.add(value)
                if (leg.instrumentType == OptionLegInstrumentType.FUT) {
                    rawMargin = rawMargin.add(FUTURES_MARGIN_PER_LOT.multiply(BigDecimal.valueOf(leg.lots.toLong())))
                } else {
                    hasProtectiveBuyOption = true
                    rawMargin = rawMargin.add(value)
                }
            } else {
                totalSell = totalSell.add(value)
                if (leg.instrumentType == OptionLegInstrumentType.FUT) {
                    rawMargin = rawMargin.add(FUTURES_MARGIN_PER_LOT.multiply(BigDecimal.valueOf(leg.lots.toLong())))
                } else {
                    val m = SHORT_OPTION_MARGIN_PER_LOT.multiply(BigDecimal.valueOf(leg.lots.toLong()))
                    shortOptionMargin = shortOptionMargin.add(m)
                    rawMargin = rawMargin.add(m)
                }
            }
        }

        val hedgeBenefit = if (hasProtectiveBuyOption && shortOptionMargin > BigDecimal.ZERO) {
            shortOptionMargin.multiply(HEDGE_REDUCTION_FACTOR).setScale(2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
        }

        val finalMargin = rawMargin.subtract(hedgeBenefit).max(totalBuy).setScale(2, RoundingMode.HALF_UP)
        return BasketMarginSummary(
            legCount = legs.size,
            totalBuyValue = totalBuy.setScale(2, RoundingMode.HALF_UP),
            totalSellValue = totalSell.setScale(2, RoundingMode.HALF_UP),
            netPremiumFlow = totalSell.subtract(totalBuy).setScale(2, RoundingMode.HALF_UP),
            estimatedMarginRequired = finalMargin,
            hedgeBenefitInr = hedgeBenefit
        )
    }

    /**
     * Evaluates stop-loss, target price, rupee risk, reward-to-risk ratio, and guardrail breach
     * for a proposed Scalper Pro options trade.
     *
     * @param entryPrice Option contract LTP / entry price.
     * @param side BUY or SELL direction.
     * @param guardrails User-configured lot size, SL/target points, and max INR risk budget.
     */
    fun evaluateScalperTrade(
        entryPrice: BigDecimal,
        side: OrderSide,
        guardrails: ScalperRiskGuardrails
    ): ScalperTradeEvaluation {
        val safeEntry = entryPrice.max(MIN_OPTION_PRICE).setScale(2, RoundingMode.HALF_UP)
        val safeLots = guardrails.lots.coerceAtLeast(1)
        val safeLotSize = guardrails.lotSize.coerceAtLeast(1)
        val qty = safeLots * safeLotSize
        val qtyBd = BigDecimal.valueOf(qty.toLong())
        val slPts = guardrails.stopLossPoints.max(BigDecimal.ZERO)
        val tgtPts = guardrails.targetPoints.max(BigDecimal.ZERO)

        val slPrice: BigDecimal
        val targetPrice: BigDecimal
        val effectiveSlDistance: BigDecimal

        if (side == OrderSide.BUY) {
            slPrice = safeEntry.subtract(slPts).max(MIN_OPTION_PRICE).setScale(2, RoundingMode.HALF_UP)
            targetPrice = safeEntry.add(tgtPts).setScale(2, RoundingMode.HALF_UP)
            effectiveSlDistance = safeEntry.subtract(slPrice).max(BigDecimal.ZERO)
        } else {
            slPrice = safeEntry.add(slPts).setScale(2, RoundingMode.HALF_UP)
            targetPrice = safeEntry.subtract(tgtPts).max(MIN_OPTION_PRICE).setScale(2, RoundingMode.HALF_UP)
            effectiveSlDistance = slPrice.subtract(safeEntry).max(BigDecimal.ZERO)
        }

        val maxLoss = effectiveSlDistance.multiply(qtyBd).setScale(2, RoundingMode.HALF_UP)
        val effectiveTgtDistance = if (side == OrderSide.BUY) {
            targetPrice.subtract(safeEntry).max(BigDecimal.ZERO)
        } else {
            safeEntry.subtract(targetPrice).max(BigDecimal.ZERO)
        }
        val maxReward = effectiveTgtDistance.multiply(qtyBd).setScale(2, RoundingMode.HALF_UP)
        val rr = if (maxLoss > BigDecimal.ZERO) {
            maxReward.toDouble() / maxLoss.toDouble()
        } else {
            0.0
        }

        val lossPerLot = effectiveSlDistance.multiply(BigDecimal.valueOf(safeLotSize.toLong()))
        val suggestedMaxLots = if (lossPerLot > BigDecimal.ZERO && guardrails.maxRiskPerTradeInr > BigDecimal.ZERO) {
            guardrails.maxRiskPerTradeInr.divide(lossPerLot, 0, RoundingMode.DOWN).toInt().coerceAtLeast(0)
        } else {
            safeLots
        }

        val exceeds = guardrails.maxRiskPerTradeInr > BigDecimal.ZERO && maxLoss > guardrails.maxRiskPerTradeInr

        return ScalperTradeEvaluation(
            side = side,
            quantity = qty,
            entryPrice = safeEntry,
            stopLossPrice = slPrice,
            targetPrice = targetPrice,
            maxLossInr = maxLoss,
            maxRewardInr = maxReward,
            riskRewardRatio = rr,
            exceedsRiskLimit = exceeds,
            suggestedMaxLots = suggestedMaxLots
        )
    }
}
