package com.example.domain.strategy

import com.example.domain.model.OrderSide
import com.example.domain.model.RiskInputMode
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Pure-Kotlin risk and reward preview summary for an Order Ticket draft.
 *
 * Displayed in both the live Order Ticket preview bar and the explicit pre-execution
 * confirmation modal. Monetary figures use [BigDecimal]; ratios and percentages use [Double].
 *
 * @property plannedEntryPrice Effective expected fill/entry price.
 * @property stopLossPrice Resolved Stop-Loss price, or `null` if SL is disabled/invalid.
 * @property targetPrice Resolved Target price, or `null` if Target is disabled/invalid.
 * @property plannedRiskReward Ratio of reward distance to risk distance (`Target / SL`), or `null`.
 * @property isBelowMinimumRr True whenever [plannedRiskReward] is present and `< 1.5` (`1:1.5`).
 * @property riskAmount Projected monetary loss if [stopLossPrice] hits across [quantity].
 * @property rewardAmount Projected monetary gain if [targetPrice] hits across [quantity].
 * @property positionRiskPercent [riskAmount] expressed as a percentage of [accountEquity].
 * @property isHighPositionRisk True when [positionRiskPercent] exceeds `2.0%` of equity.
 * @property warningMessage Advisory warning displayed when `R:R < 1:1.5` or position risk is elevated.
 */
data class OrderTicketRiskSummary(
    val plannedEntryPrice: BigDecimal,
    val stopLossPrice: BigDecimal?,
    val targetPrice: BigDecimal?,
    val plannedRiskReward: Double?,
    val isBelowMinimumRr: Boolean,
    val riskAmount: BigDecimal?,
    val rewardAmount: BigDecimal?,
    val positionRiskPercent: Double?,
    val isHighPositionRisk: Boolean,
    val warningMessage: String?
)

/**
 * Pure-Kotlin calculator for **Planned Risk/Reward** (with `< 1:1.5` warning) and
 * **Position Risk % of Account Equity** shown in the Order Ticket preview and confirmation modal.
 */
object OrderTicketRiskEvaluator {

    /** Minimum recommended Risk-to-Reward ratio (`1:1.5`). Below this triggers a warning. */
    const val MIN_RECOMMENDED_RR = 1.5

    /** Advisory threshold above which single-trade equity risk triggers a high-risk badge (`2.0%`). */
    const val HIGH_POSITION_RISK_PERCENT = 2.0

    private val ONE_HUNDRED = BigDecimal("100")

    /**
     * Evaluates an order ticket's planned entry, SL, target, quantity, and account equity.
     */
    fun evaluate(
        side: OrderSide,
        entryPrice: BigDecimal,
        quantity: BigDecimal,
        slEnabled: Boolean,
        slMode: RiskInputMode,
        slValue: BigDecimal?,
        targetEnabled: Boolean,
        targetMode: RiskInputMode,
        targetValue: BigDecimal?,
        accountEquity: BigDecimal
    ): OrderTicketRiskSummary {
        val safeEntry = entryPrice.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
        val safeQty = quantity.max(BigDecimal.ZERO)

        val resolvedSl: BigDecimal? = if (slEnabled && slValue != null && slValue > BigDecimal.ZERO && safeEntry > BigDecimal.ZERO) {
            when (slMode) {
                RiskInputMode.PRICE -> slValue.setScale(2, RoundingMode.HALF_UP)
                RiskInputMode.PERCENT -> {
                    val delta = safeEntry.multiply(slValue).divide(ONE_HUNDRED, 4, RoundingMode.HALF_UP)
                    val raw = if (side == OrderSide.BUY) safeEntry.subtract(delta) else safeEntry.add(delta)
                    raw.max(BigDecimal("0.01")).setScale(2, RoundingMode.HALF_UP)
                }
            }
        } else {
            null
        }

        val resolvedTarget: BigDecimal? = if (targetEnabled && targetValue != null && targetValue > BigDecimal.ZERO && safeEntry > BigDecimal.ZERO) {
            when (targetMode) {
                RiskInputMode.PRICE -> targetValue.setScale(2, RoundingMode.HALF_UP)
                RiskInputMode.PERCENT -> {
                    val delta = safeEntry.multiply(targetValue).divide(ONE_HUNDRED, 4, RoundingMode.HALF_UP)
                    val raw = if (side == OrderSide.BUY) safeEntry.add(delta) else safeEntry.subtract(delta)
                    raw.max(BigDecimal("0.01")).setScale(2, RoundingMode.HALF_UP)
                }
            }
        } else {
            null
        }

        val riskPerUnit: BigDecimal? = resolvedSl?.let { sl ->
            val diff = if (side == OrderSide.BUY) safeEntry.subtract(sl) else sl.subtract(safeEntry)
            if (diff > BigDecimal.ZERO) diff else null
        }

        val rewardPerUnit: BigDecimal? = resolvedTarget?.let { tgt ->
            val diff = if (side == OrderSide.BUY) tgt.subtract(safeEntry) else safeEntry.subtract(tgt)
            if (diff > BigDecimal.ZERO) diff else null
        }

        val plannedRr: Double? = if (riskPerUnit != null && rewardPerUnit != null && riskPerUnit > BigDecimal.ZERO) {
            rewardPerUnit.toDouble() / riskPerUnit.toDouble()
        } else {
            null
        }

        val riskAmount = riskPerUnit?.multiply(safeQty)?.setScale(2, RoundingMode.HALF_UP)
        val rewardAmount = rewardPerUnit?.multiply(safeQty)?.setScale(2, RoundingMode.HALF_UP)

        val positionRiskPct: Double? = if (riskAmount != null && accountEquity > BigDecimal.ZERO) {
            (riskAmount.toDouble() / accountEquity.toDouble()) * 100.0
        } else {
            null
        }

        val belowMinRr = plannedRr != null && plannedRr < MIN_RECOMMENDED_RR
        val highRisk = positionRiskPct != null && positionRiskPct > HIGH_POSITION_RISK_PERCENT

        val warning = buildList {
            if (belowMinRr && plannedRr != null) {
                add(
                    String.format(
                        java.util.Locale.US,
                        "Planned R:R is 1:%.2f (below recommended 1:1.5 minimum)",
                        plannedRr
                    )
                )
            }
            if (highRisk && positionRiskPct != null) {
                add(
                    String.format(
                        java.util.Locale.US,
                        "Position Risk %.2f%% exceeds 2.0%% account equity guideline",
                        positionRiskPct
                    )
                )
            }
        }.takeIf { it.isNotEmpty() }?.joinToString(" • ")

        return OrderTicketRiskSummary(
            plannedEntryPrice = safeEntry,
            stopLossPrice = resolvedSl,
            targetPrice = resolvedTarget,
            plannedRiskReward = plannedRr,
            isBelowMinimumRr = belowMinRr,
            riskAmount = riskAmount,
            rewardAmount = rewardAmount,
            positionRiskPercent = positionRiskPct,
            isHighPositionRisk = highRisk,
            warningMessage = warning
        )
    }
}
