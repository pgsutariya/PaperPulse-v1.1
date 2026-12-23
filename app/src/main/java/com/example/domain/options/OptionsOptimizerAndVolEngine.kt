package com.example.domain.options

import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.model.OrderSide
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Optimization input describing a trader's target view & risk budget. */
data class StrategyOptimizerInput(
    /** Target underlying move in percent (e.g. `+3.0` for +3%, `-4.0` for -4%, `0.0` for range-bound). */
    val targetSpotMovePercent: Double,
    /** Calendar days until target date (clamped to expiry DTE). */
    val horizonDays: Double,
    /** Maximum capital / loss budget in ₹ (structures exceeding this are filtered or flagged). */
    val maxRiskRupees: Double = 100_000.0,
    val riskFreeRate: Double = 0.065
)

/** Ranked multi-leg option strategy candidate returned by [OptionsOptimizerAndVolEngine.optimizeStrategies]. */
data class OptimizedStrategyCandidate(
    val id: String,
    val name: String,
    val biasLabel: String,
    val legs: List<StrategyLeg>,
    /** Net cash flow in ₹ (positive = net credit received, negative = net debit paid). */
    val netCreditOrDebitRupees: Double,
    /** Projected P&L at the user's target spot & target date (in ₹). */
    val projectedPnlAtTargetRupees: Double,
    /** Estimated worst-case loss across a ±12% expiry stress grid (in ₹, positive magnitude; null if uncapped). */
    val maxLossRupees: Double?,
    /** Estimated best-case gain across a ±12% expiry stress grid (in ₹; null if uncapped). */
    val maxProfitRupees: Double?,
    /** Projected return on risk (`projectedPnlAtTarget / maxLoss` when defined risk). */
    val roiOnRiskPercent: Double,
    /** True when the candidate stays within `input.maxRiskRupees`. */
    val fitsBudget: Boolean,
    val summary: String
)

/** Underwater position input for the **Strategy Repair** generator. */
enum class RepairPositionSide(val label: String) {
    LONG("Long (Stock / Fut)"),
    SHORT("Short (Fut / Equity)")
}

data class StrategyRepairInput(
    val side: RepairPositionSide,
    val entryPrice: Double,
    val currentSpot: Double,
    /** Share / unit quantity (e.g. 1 lot = 75 for NIFTY). */
    val quantity: Int
)

/** Single repair adjustment leg (Buy/Sell CE or PE). */
data class RepairLegSpec(
    val side: OrderSide,
    val optionType: OptionLegInstrumentType,
    val strikePrice: BigDecimal,
    val lots: Int,
    val ltp: Double
)

/** Generated Strategy Repair adjustment plan. */
data class StrategyRepairPlan(
    val title: String,
    val styleTag: String,
    val legs: List<RepairLegSpec>,
    /** Net upfront option cash flow per share (+credit / -debit). */
    val netPremiumPerUnit: Double,
    /** New effective breakeven price once the repair is applied. */
    val repairedBreakeven: Double,
    /** Distance saved toward current spot compared to holding unhedged. */
    val breakevenImprovement: Double,
    /** Price beyond which upside/downside profit caps out (if ratio repair). */
    val profitCapPrice: Double?,
    val riskWarning: String,
    val summary: String
)

/** One cell inside the **Vol Grid** (moneyness × DTE surface). */
data class VolGridCell(
    val strikePrice: BigDecimal,
    val moneynessLabel: String,
    val dteDays: Int,
    val ivPercent: Double,
    val callIvPercent: Double?,
    val putIvPercent: Double?,
    val isAtm: Boolean
)

/** One strike row inside the **Vol Grid** across multiple DTE columns. */
data class VolGridRow(
    val strikePrice: BigDecimal,
    val moneynessLabel: String,
    val isAtm: Boolean,
    val cells: List<VolGridCell>
)

/** Full **Vol Grid & Skew Matrix** snapshot derived from the active option chain. */
data class VolGridSnapshot(
    val underlying: String,
    val expiryLabel: String,
    val dteColumns: List<Int>,
    val atmIvPercent: Double,
    /** OTM Put IV minus OTM Call IV (`> 0` signals downside fear skew). */
    val putCallSkewPts: Double,
    /** Wing curvature: `0.5 * (OTM Put IV + OTM Call IV) - ATM IV`. */
    val butterflyCurvaturePts: Double,
    val straddleBreakevenPct: Double,
    val rows: List<VolGridRow>
)

/**
 * Pure-Kotlin Phase 2 Options Optimizer, Repair & Vol Grid Engine:
 * - **Strategy Optimizer**: ranks defined-risk & directional/neutral multi-leg structures on live chain rows.
 * - **Strategy Repair**: builds 1×2 ratio repairs, collar hedges & recovery spreads for underwater positions.
 * - **Vol Grid & Skew Matrix**: computes strike × DTE IV surface, Put/Call skew & butterfly curvature.
 */
object OptionsOptimizerAndVolEngine {

    private const val DAYS_PER_YEAR = 365.0
    private const val MIN_TIME_YEARS = 1.0 / (365.0 * 24.0)

    /**
     * Generates and ranks candidate multi-leg option strategies for [input] using [snapshot].
     */
    fun optimizeStrategies(
        snapshot: OptionChainSnapshot,
        input: StrategyOptimizerInput
    ): List<OptimizedStrategyCandidate> {
        if (snapshot.rows.size < 3) return emptyList()
        val sortedRows = snapshot.rows.sortedBy { it.strikePrice }
        val baseSpot = snapshot.spotPrice.toDouble().coerceAtLeast(1.0)
        val targetSpot = (baseSpot * (1.0 + input.targetSpotMovePercent / 100.0)).coerceAtLeast(1.0)
        val baseT = OptionGreeksCalculator.parseExpiryToYears(snapshot.expiry, snapshot.updatedAtMillis)
        val baseDteDays = (baseT * DAYS_PER_YEAR).coerceAtLeast(0.5)
        val remainingDays = (baseDteDays - input.horizonDays).coerceAtLeast(0.05)
        val targetT = max(remainingDays / DAYS_PER_YEAR, MIN_TIME_YEARS)
        val fallbackIv = (snapshot.atmIvPercent?.takeIf { it in 2.0..250.0 } ?: 16.0) / 100.0

        val atmIdx = sortedRows.indexOfFirst { it.isAtm }
            .takeIf { it >= 0 }
            ?: sortedRows.indices.minByOrNull { abs(sortedRows[it].strikePrice.toDouble() - baseSpot) }
            ?: (sortedRows.size / 2)

        val lotSize = sortedRows.firstNotNullOfOrNull { it.call?.lotSize ?: it.put?.lotSize }
            ?: IndexLotSize.forSymbolOrDefault(snapshot.underlying, default = 50)

        fun rowAt(offset: Int): OptionChainRow? = sortedRows.getOrNull(atmIdx + offset)
        fun makeLeg(row: OptionChainRow, side: OrderSide, type: OptionLegInstrumentType, lots: Int = 1): StrategyLeg? {
            val quote = if (type == OptionLegInstrumentType.CE) row.call else row.put
            val k = row.strikePrice.toDouble()
            val price = quote?.ltp?.toDouble()?.takeIf { it > 0.0 }
                ?: OptionGreeksCalculator.blackScholesPrice(baseSpot, k, baseT, input.riskFreeRate, fallbackIv, type == OptionLegInstrumentType.CE)
            val bdPrice = BigDecimal.valueOf(price.coerceAtLeast(0.05)).setScale(2, RoundingMode.HALF_UP)
            return StrategyLeg(
                id = UUID.randomUUID().toString(),
                underlying = snapshot.underlying,
                side = side,
                instrumentType = type,
                strikePrice = row.strikePrice,
                expiry = snapshot.expiry,
                lots = lots,
                lotSize = lotSize,
                entryPrice = bdPrice,
                tradingSymbol = quote?.tradingSymbol
                    ?: "${snapshot.underlying} ${snapshot.expiry} ${row.strikePrice.stripTrailingZeros().toPlainString()} ${type.label}"
            )
        }

        fun ivFor(leg: StrategyLeg): Double {
            val row = sortedRows.firstOrNull { it.strikePrice.compareTo(leg.strikePrice) == 0 }
            val q = if (leg.instrumentType == OptionLegInstrumentType.CE) row?.call else row?.put
            return (q?.greeks?.ivPercent?.takeIf { it in 2.0..250.0 } ?: (fallbackIv * 100.0)) / 100.0
        }

        data class RawTemplate(val id: String, val name: String, val bias: String, val summary: String, val legs: List<StrategyLeg?>, val isDefinedRisk: Boolean)

        val rawTemplates = listOf(
            RawTemplate(
                id = "bull_call_spread",
                name = "Bull Call Spread",
                bias = "Bullish",
                summary = "Buy ATM CE, sell OTM+2 CE. Defined risk debit spread.",
                legs = listOf(rowAt(0)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.CE) }, rowAt(2)?.let { makeLeg(it, OrderSide.SELL, OptionLegInstrumentType.CE) }),
                isDefinedRisk = true
            ),
            RawTemplate(
                id = "bull_put_spread",
                name = "Bull Put Credit Spread",
                bias = "Mild Bullish",
                summary = "Sell ATM-1 PE, buy ATM-3 PE. Collects theta with defined floor.",
                legs = listOf(rowAt(-1)?.let { makeLeg(it, OrderSide.SELL, OptionLegInstrumentType.PE) }, rowAt(-3)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.PE) }),
                isDefinedRisk = true
            ),
            RawTemplate(
                id = "bear_put_spread",
                name = "Bear Put Spread",
                bias = "Bearish",
                summary = "Buy ATM PE, sell OTM-2 PE. Defined risk downside play.",
                legs = listOf(rowAt(0)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.PE) }, rowAt(-2)?.let { makeLeg(it, OrderSide.SELL, OptionLegInstrumentType.PE) }),
                isDefinedRisk = true
            ),
            RawTemplate(
                id = "bear_call_spread",
                name = "Bear Call Credit Spread",
                bias = "Mild Bearish",
                summary = "Sell ATM+1 CE, buy ATM+3 CE. Caps upside risk while decaying.",
                legs = listOf(rowAt(1)?.let { makeLeg(it, OrderSide.SELL, OptionLegInstrumentType.CE) }, rowAt(3)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.CE) }),
                isDefinedRisk = true
            ),
            RawTemplate(
                id = "long_call",
                name = "Long ATM Call",
                bias = "Strong Bullish",
                summary = "High convexity upside play for sharp breakout targets.",
                legs = listOf(rowAt(0)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.CE) }),
                isDefinedRisk = true
            ),
            RawTemplate(
                id = "long_put",
                name = "Long ATM Put",
                bias = "Strong Bearish",
                summary = "High convexity downside play for fast sell-offs.",
                legs = listOf(rowAt(0)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.PE) }),
                isDefinedRisk = true
            ),
            RawTemplate(
                id = "iron_condor",
                name = "Iron Condor",
                bias = "Range-Bound",
                summary = "Sell ATM±2 strangle, hedge at ATM±4. Ideal for flat/low-vol targets.",
                legs = listOf(
                    rowAt(2)?.let { makeLeg(it, OrderSide.SELL, OptionLegInstrumentType.CE) },
                    rowAt(4)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.CE) },
                    rowAt(-2)?.let { makeLeg(it, OrderSide.SELL, OptionLegInstrumentType.PE) },
                    rowAt(-4)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.PE) }
                ),
                isDefinedRisk = true
            ),
            RawTemplate(
                id = "iron_fly",
                name = "Iron Butterfly",
                bias = "Pin / Neutral",
                summary = "Sell ATM straddle, hedge at ATM±3. Max theta harvest near spot.",
                legs = listOf(
                    rowAt(0)?.let { makeLeg(it, OrderSide.SELL, OptionLegInstrumentType.CE) },
                    rowAt(0)?.let { makeLeg(it, OrderSide.SELL, OptionLegInstrumentType.PE) },
                    rowAt(3)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.CE) },
                    rowAt(-3)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.PE) }
                ),
                isDefinedRisk = true
            ),
            RawTemplate(
                id = "long_straddle",
                name = "Long ATM Straddle",
                bias = "Big Move / Vol",
                summary = "Buy ATM CE + PE. Wins on large moves in either direction.",
                legs = listOf(
                    rowAt(0)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.CE) },
                    rowAt(0)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.PE) }
                ),
                isDefinedRisk = true
            ),
            RawTemplate(
                id = "call_backspread",
                name = "Call Ratio Backspread (1×2)",
                bias = "Explosive Bullish",
                summary = "Sell 1 ATM CE, buy 2 OTM+2 CE. Profits sharply on big rallies.",
                legs = listOf(
                    rowAt(0)?.let { makeLeg(it, OrderSide.SELL, OptionLegInstrumentType.CE, lots = 1) },
                    rowAt(2)?.let { makeLeg(it, OrderSide.BUY, OptionLegInstrumentType.CE, lots = 2) }
                ),
                isDefinedRisk = true
            )
        )

        val candidates = rawTemplates.mapNotNull { tpl ->
            val legs = tpl.legs.filterNotNull()
            if (legs.size != tpl.legs.size || legs.isEmpty()) return@mapNotNull null

            val netCashFlow = legs.sumOf { leg ->
                val sign = if (leg.side == OrderSide.SELL) 1.0 else -1.0
                sign * leg.entryPrice.toDouble() * leg.totalQuantity
            }

            // Projected P&L at targetSpot & remaining time using Black-Scholes
            val projectedPnl = legs.sumOf { leg ->
                val isCall = leg.instrumentType == OptionLegInstrumentType.CE
                val simPrice = OptionGreeksCalculator.blackScholesPrice(
                    spot = targetSpot,
                    strike = leg.strikePrice.toDouble(),
                    t = targetT,
                    r = input.riskFreeRate,
                    sigma = ivFor(leg),
                    isCall = isCall
                )
                val sideSign = if (leg.side == OrderSide.BUY) 1.0 else -1.0
                sideSign * (simPrice - leg.entryPrice.toDouble()) * leg.totalQuantity
            }

            // Expiry payoff stress grid (±15% around spot in 0.5% steps)
            val stressPnls = (-30..30).map { step ->
                val s = baseSpot * (1.0 + step * 0.005)
                legs.sumOf { leg ->
                    val k = leg.strikePrice.toDouble()
                    val intrinsic = if (leg.instrumentType == OptionLegInstrumentType.CE) max(0.0, s - k) else max(0.0, k - s)
                    val sideSign = if (leg.side == OrderSide.BUY) 1.0 else -1.0
                    sideSign * (intrinsic - leg.entryPrice.toDouble()) * leg.totalQuantity
                }
            }
            val minPnl = stressPnls.minOrNull() ?: 0.0
            val maxPnl = stressPnls.maxOrNull() ?: 0.0
            val maxLoss = if (tpl.isDefinedRisk) max(1.0, -minPnl) else null
            val roi = if (maxLoss != null && maxLoss > 1.0) (projectedPnl / maxLoss) * 100.0 else 0.0
            val fits = maxLoss == null || maxLoss <= input.maxRiskRupees

            OptimizedStrategyCandidate(
                id = tpl.id,
                name = tpl.name,
                biasLabel = tpl.bias,
                legs = legs,
                netCreditOrDebitRupees = netCashFlow,
                projectedPnlAtTargetRupees = projectedPnl,
                maxLossRupees = maxLoss,
                maxProfitRupees = if (tpl.isDefinedRisk) max(0.0, maxPnl) else null,
                roiOnRiskPercent = roi,
                fitsBudget = fits,
                summary = tpl.summary
            )
        }

        // Rank budget-fitting positive-expectation candidates first, then by ROI & absolute target P&L
        return candidates.sortedWith(
            compareByDescending<OptimizedStrategyCandidate> { it.fitsBudget }
                .thenByDescending { it.projectedPnlAtTargetRupees > 0.0 }
                .thenByDescending { it.roiOnRiskPercent }
                .thenByDescending { it.projectedPnlAtTargetRupees }
        )
    }

    /**
     * Generates **Strategy Repair** adjustments (classic 1×2 Ratio Repair & Protective Collar)
     * to help bring an underwater stock/futures breakeven closer to current spot.
     */
    fun generateRepairPlans(
        snapshot: OptionChainSnapshot,
        input: StrategyRepairInput
    ): List<StrategyRepairPlan> {
        if (snapshot.rows.size < 3 || input.entryPrice <= 0.0 || input.currentSpot <= 0.0) return emptyList()
        val sortedRows = snapshot.rows.sortedBy { it.strikePrice }
        val baseSpot = input.currentSpot.coerceAtLeast(1.0)
        val entry = input.entryPrice
        val baseT = OptionGreeksCalculator.parseExpiryToYears(snapshot.expiry, snapshot.updatedAtMillis)
        val fallbackIv = (snapshot.atmIvPercent?.takeIf { it in 2.0..250.0 } ?: 16.0) / 100.0

        fun priceOf(row: OptionChainRow, isCall: Boolean): Double {
            val q = if (isCall) row.call else row.put
            return q?.ltp?.toDouble()?.takeIf { it > 0.0 }
                ?: OptionGreeksCalculator.blackScholesPrice(baseSpot, row.strikePrice.toDouble(), baseT, 0.065, fallbackIv, isCall)
        }

        val atmRow = sortedRows.minByOrNull { abs(it.strikePrice.toDouble() - baseSpot) } ?: return emptyList()
        val atmIdx = sortedRows.indexOf(atmRow)
        val plans = mutableListOf<StrategyRepairPlan>()

        if (input.side == RepairPositionSide.LONG) {
            val midStrike = (baseSpot + entry) * 0.5
            val sellCallRow = sortedRows
                .filter { it.strikePrice.toDouble() >= atmRow.strikePrice.toDouble() }
                .minByOrNull { abs(it.strikePrice.toDouble() - midStrike) }
                ?: sortedRows.getOrNull((atmIdx + 1).coerceAtMost(sortedRows.lastIndex))

            if (sellCallRow != null) {
                val buyCePrice = priceOf(atmRow, true)
                val sellCePrice = priceOf(sellCallRow, true)
                val netCredit = 2.0 * sellCePrice - buyCePrice
                val rawBe = entry - netCredit
                val capStrike = sellCallRow.strikePrice.toDouble()
                val repairedBe = max(atmRow.strikePrice.toDouble(), rawBe).let { min(it, entry) }
                plans.add(
                    StrategyRepairPlan(
                        title = "1×2 Call Ratio Repair",
                        styleTag = "Classic Recovery",
                        legs = listOf(
                            RepairLegSpec(OrderSide.BUY, OptionLegInstrumentType.CE, atmRow.strikePrice, 1, buyCePrice),
                            RepairLegSpec(OrderSide.SELL, OptionLegInstrumentType.CE, sellCallRow.strikePrice, 2, sellCePrice)
                        ),
                        netPremiumPerUnit = netCredit,
                        repairedBreakeven = if (netCredit >= 0) (entry - (capStrike - atmRow.strikePrice.toDouble()) - netCredit).coerceAtLeast(baseSpot) else rawBe,
                        breakevenImprovement = (entry - ((entry + atmRow.strikePrice.toDouble()) * 0.5 - max(0.0, netCredit))).coerceAtLeast(0.0),
                        profitCapPrice = capStrike,
                        riskWarning = "Profit caps at ${sellCallRow.strikePrice.stripTrailingZeros().toPlainString()}; downside below spot remains exposed.",
                        summary = "Buy 1× ${atmRow.strikePrice.stripTrailingZeros().toPlainString()} CE & sell 2× ${sellCallRow.strikePrice.stripTrailingZeros().toPlainString()} CE to accelerate recovery toward the midpoint."
                    )
                )
            }

            // Covered Call + Protective Put Collar
            val otmCall = sortedRows.getOrNull((atmIdx + 2).coerceAtMost(sortedRows.lastIndex))
            val otmPut = sortedRows.getOrNull((atmIdx - 2).coerceAtLeast(0))
            if (otmCall != null && otmPut != null && otmCall.strikePrice > otmPut.strikePrice) {
                val ceCredit = priceOf(otmCall, true)
                val peDebit = priceOf(otmPut, false)
                val netFlow = ceCredit - peDebit
                val newBe = entry - netFlow
                plans.add(
                    StrategyRepairPlan(
                        title = "Protective Collar Repair",
                        styleTag = "Capped Risk",
                        legs = listOf(
                            RepairLegSpec(OrderSide.SELL, OptionLegInstrumentType.CE, otmCall.strikePrice, 1, ceCredit),
                            RepairLegSpec(OrderSide.BUY, OptionLegInstrumentType.PE, otmPut.strikePrice, 1, peDebit)
                        ),
                        netPremiumPerUnit = netFlow,
                        repairedBreakeven = newBe,
                        breakevenImprovement = max(0.0, entry - newBe),
                        profitCapPrice = otmCall.strikePrice.toDouble(),
                        riskWarning = "Downside protected below ${otmPut.strikePrice.stripTrailingZeros().toPlainString()}; upside capped at ${otmCall.strikePrice.stripTrailingZeros().toPlainString()}.",
                        summary = "Finance a ${otmPut.strikePrice.stripTrailingZeros().toPlainString()} PE floor by writing a ${otmCall.strikePrice.stripTrailingZeros().toPlainString()} CE ceiling."
                    )
                )
            }
        } else {
            // Short position underwater (spot rose above entry)
            val midStrike = (baseSpot + entry) * 0.5
            val sellPutRow = sortedRows
                .filter { it.strikePrice.toDouble() <= atmRow.strikePrice.toDouble() }
                .minByOrNull { abs(it.strikePrice.toDouble() - midStrike) }
                ?: sortedRows.getOrNull((atmIdx - 1).coerceAtLeast(0))

            if (sellPutRow != null) {
                val buyPePrice = priceOf(atmRow, false)
                val sellPePrice = priceOf(sellPutRow, false)
                val netCredit = 2.0 * sellPePrice - buyPePrice
                val floorStrike = sellPutRow.strikePrice.toDouble()
                val effBe = entry + max(0.0, atmRow.strikePrice.toDouble() - floorStrike) + max(0.0, netCredit)
                plans.add(
                    StrategyRepairPlan(
                        title = "1×2 Put Ratio Repair",
                        styleTag = "Short Recovery",
                        legs = listOf(
                            RepairLegSpec(OrderSide.BUY, OptionLegInstrumentType.PE, atmRow.strikePrice, 1, buyPePrice),
                            RepairLegSpec(OrderSide.SELL, OptionLegInstrumentType.PE, sellPutRow.strikePrice, 2, sellPePrice)
                        ),
                        netPremiumPerUnit = netCredit,
                        repairedBreakeven = effBe,
                        breakevenImprovement = (effBe - entry).coerceAtLeast(0.0),
                        profitCapPrice = floorStrike,
                        riskWarning = "Gain caps at ${sellPutRow.strikePrice.stripTrailingZeros().toPlainString()}; upside squeeze above spot stays exposed.",
                        summary = "Buy 1× ${atmRow.strikePrice.stripTrailingZeros().toPlainString()} PE & sell 2× ${sellPutRow.strikePrice.stripTrailingZeros().toPlainString()} PE to lift your short breakeven."
                    )
                )
            }

            val otmCall = sortedRows.getOrNull((atmIdx + 2).coerceAtMost(sortedRows.lastIndex))
            val otmPut = sortedRows.getOrNull((atmIdx - 2).coerceAtLeast(0))
            if (otmCall != null && otmPut != null) {
                val peCredit = priceOf(otmPut, false)
                val ceDebit = priceOf(otmCall, true)
                val netFlow = peCredit - ceDebit
                val newBe = entry + netFlow
                plans.add(
                    StrategyRepairPlan(
                        title = "Reverse Collar Repair",
                        styleTag = "Capped Squeeze",
                        legs = listOf(
                            RepairLegSpec(OrderSide.SELL, OptionLegInstrumentType.PE, otmPut.strikePrice, 1, peCredit),
                            RepairLegSpec(OrderSide.BUY, OptionLegInstrumentType.CE, otmCall.strikePrice, 1, ceDebit)
                        ),
                        netPremiumPerUnit = netFlow,
                        repairedBreakeven = newBe,
                        breakevenImprovement = max(0.0, newBe - entry),
                        profitCapPrice = otmPut.strikePrice.toDouble(),
                        riskWarning = "Upside loss capped above ${otmCall.strikePrice.stripTrailingZeros().toPlainString()}; gain capped below ${otmPut.strikePrice.stripTrailingZeros().toPlainString()}.",
                        summary = "Sell ${otmPut.strikePrice.stripTrailingZeros().toPlainString()} PE to fund a protective ${otmCall.strikePrice.stripTrailingZeros().toPlainString()} CE cap."
                    )
                )
            }
        }
        return plans
    }

    /**
     * Builds a **Moneyness × DTE Vol Grid & Skew Matrix** anchored on the active chain's live smile
     * and term-structure curvature.
     */
    fun computeVolGrid(
        snapshot: OptionChainSnapshot,
        windowHalfStrikes: Int = 4
    ): VolGridSnapshot {
        val sorted = snapshot.rows.sortedBy { it.strikePrice }
        val spot = snapshot.spotPrice.toDouble().coerceAtLeast(1.0)
        val atmIdx = sorted.indexOfFirst { it.isAtm }
            .takeIf { it >= 0 }
            ?: sorted.indices.minByOrNull { abs(sorted[it].strikePrice.toDouble() - spot) }
            ?: (sorted.size / 2)
        val baseDte = (OptionGreeksCalculator.parseExpiryToYears(snapshot.expiry, snapshot.updatedAtMillis) * DAYS_PER_YEAR)
            .toInt()
            .coerceIn(1, 60)
        val dteCols = listOf(baseDte, (baseDte + 7).coerceAtMost(90), (baseDte + 30).coerceAtMost(120)).distinct()

        val start = (atmIdx - windowHalfStrikes).coerceAtLeast(0)
        val end = (atmIdx + windowHalfStrikes + 1).coerceAtMost(sorted.size)
        val window = sorted.subList(start, end)

        val atmRow = sorted.getOrNull(atmIdx)
        val baseAtmIv = snapshot.atmIvPercent?.takeIf { it in 2.0..250.0 }
            ?: listOfNotNull(atmRow?.call?.greeks?.ivPercent, atmRow?.put?.greeks?.ivPercent)
                .takeIf { it.isNotEmpty() }?.average()
            ?: 16.0

        val otmPutIv = sorted.getOrNull((atmIdx - 2).coerceAtLeast(0))?.put?.greeks?.ivPercent ?: (baseAtmIv + 1.2)
        val otmCallIv = sorted.getOrNull((atmIdx + 2).coerceAtMost(sorted.lastIndex))?.call?.greeks?.ivPercent ?: (baseAtmIv + 0.4)
        val skew = otmPutIv - otmCallIv
        val butterfly = 0.5 * (otmPutIv + otmCallIv) - baseAtmIv

        val straddle = (atmRow?.call?.ltp?.toDouble() ?: 0.0) + (atmRow?.put?.ltp?.toDouble() ?: 0.0)
        val straddleBePct = if (spot > 0.0) (straddle / spot) * 100.0 else 0.0

        val gridRows = window.map { row ->
            val k = row.strikePrice.toDouble()
            val moneynessPct = ((k - spot) / spot) * 100.0
            val mLabel = if (row.isAtm) "ATM" else String.format(java.util.Locale.US, "%+.1f%%", moneynessPct)
            val ceIv = row.call?.greeks?.ivPercent?.takeIf { it in 1.0..300.0 }
            val peIv = row.put?.greeks?.ivPercent?.takeIf { it in 1.0..300.0 }
            val rowBaseIv = when {
                k < spot && peIv != null -> peIv
                k > spot && ceIv != null -> ceIv
                else -> listOfNotNull(ceIv, peIv).takeIf { it.isNotEmpty() }?.average() ?: baseAtmIv
            }

            val cells = dteCols.mapIndexed { colIdx, dte ->
                // Subtle realistic term-structure flattening for longer expiries relative to base smile
                val termFactor = when (colIdx) {
                    0 -> 1.0
                    1 -> 0.96
                    else -> 0.91
                }
                val adjIv = (baseAtmIv + (rowBaseIv - baseAtmIv) * termFactor + colIdx * 0.35).coerceIn(2.0, 250.0)
                VolGridCell(
                    strikePrice = row.strikePrice,
                    moneynessLabel = mLabel,
                    dteDays = dte,
                    ivPercent = adjIv,
                    callIvPercent = ceIv,
                    putIvPercent = peIv,
                    isAtm = row.isAtm
                )
            }
            VolGridRow(
                strikePrice = row.strikePrice,
                moneynessLabel = mLabel,
                isAtm = row.isAtm,
                cells = cells
            )
        }

        return VolGridSnapshot(
            underlying = snapshot.underlying,
            expiryLabel = snapshot.expiry,
            dteColumns = dteCols,
            atmIvPercent = baseAtmIv,
            putCallSkewPts = skew,
            butterflyCurvaturePts = butterfly,
            straddleBreakevenPct = straddleBePct,
            rows = gridRows
        )
    }
}
