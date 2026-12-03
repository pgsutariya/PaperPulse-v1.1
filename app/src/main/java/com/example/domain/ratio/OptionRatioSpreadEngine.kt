package com.example.domain.ratio

import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.model.OrderSide
import com.example.domain.options.OptionLegInstrumentType
import com.example.domain.options.StrategyLeg
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/** Multi-leg option ratio spread templates. */
enum class RatioSpreadTemplate(val label: String, val assetRule: AssetClassMarginRule) {
    CALL_FRONT_RATIO_1X2("Call Front Ratio (1×2)", AssetClassMarginRule.OPTION_FRONT_RATIO),
    PUT_FRONT_RATIO_1X2("Put Front Ratio (1×2)", AssetClassMarginRule.OPTION_FRONT_RATIO),
    CALL_BACKSPREAD_1X2("Call Backspread (1×2)", AssetClassMarginRule.OPTION_BACKSPREAD),
    PUT_BACKSPREAD_1X2("Put Backspread (1×2)", AssetClassMarginRule.OPTION_BACKSPREAD)
}

/** Asset-class margin & slippage regimes supported by the Unified Multi-Leg Engine. */
enum class AssetClassMarginRule(val label: String, val baseSlippageBps: Double) {
    OPTION_FRONT_RATIO("Option Front Ratio Spread", 4.5),
    OPTION_BACKSPREAD("Option Backspread", 4.5),
    EQUITY_LIQUID_OPTION("Equities & Liquid Index Options", 3.0),
    EQUITY_CRYPTO_PAIR("Equity / Crypto Pair Trade", 6.5),
    CRYPTO_FOREX("Crypto & Forex", 9.0)
}

/** Cox-Ross-Rubinstein Binomial Tree option price & finite-difference Greeks. */
data class BinomialOptionGreeks(
    val theoreticalPrice: BigDecimal,
    val delta: Double,
    val gamma: Double,
    val thetaPerDay: Double,
    val vega: Double
)

/** Parent-level aggregated portfolio Greeks across all legs in a multi-leg spread or ratio trade. */
data class ParentGreeksAggregate(
    val netDelta: Double,
    val netGamma: Double,
    val netThetaPerDay: Double,
    val netVega: Double,
    val netCreditOrDebit: BigDecimal
)

/** Result of Unified Multi-Leg All-or-None (AON) validation, net limit matching, and slippage simulation. */
data class MultiLegAonValidation(
    val isAllOrNoneFilled: Boolean,
    val netMarketPrice: BigDecimal,
    val userNetLimitPrice: BigDecimal,
    val simulatedSlippageInr: BigDecimal,
    val effectiveExecutionNetPrice: BigDecimal,
    val statusReason: String
)

/** Margin & Buying Power evaluation by asset class including Maintenance Margin & Auto-Liquidation alerts. */
data class MarginEvaluationResult(
    val assetRule: AssetClassMarginRule,
    val initialMarginRequired: BigDecimal,
    val maintenanceMarginRequired: BigDecimal,
    val availableBuyingPowerAfter: BigDecimal,
    val marginUtilizationPercent: Double,
    val isMarginCallWarning: Boolean,
    val isAutoLiquidationBreach: Boolean,
    val ruleSummary: String
)

/** Simulated End-of-Day (EOD) batch snapshot covering daily equity, option expiration/assignment, and swap fees. */
data class EodBatchSnapshot(
    val sessionLabel: String,
    val startingEquity: BigDecimal,
    val optionIntrinsicSettlementPnl: BigDecimal,
    val cryptoForexFundingSwapFee: BigDecimal,
    val closingEquity: BigDecimal,
    val assignmentEvents: List<String>
)

/**
 * Pure-Kotlin Multi-Leg Option Ratio Spread, Cox-Ross-Rubinstein Binomial Pricer, Parent Greeks
 * Aggregator, Unified All-or-None (AON) Order Validator, Asset-Class Margin Engine, and EOD
 * Expiration/Assignment/Swap Simulator.
 *
 * Uses [BigDecimal] for all monetary values and [Double] for option/statistical math.
 */
object OptionRatioSpreadEngine {

    private val NAKED_SHORT_MARGIN_PER_LOT = BigDecimal("125000.00")
    private val SPREAD_COVERED_MARGIN_PER_LOT = BigDecimal("35000.00")
    private const val MAINTENANCE_MARGIN_RATIO = 0.75
    private const val AUTO_LIQUIDATION_UTIL_PCT = 95.0

    /**
     * Constructs a 1×2 Front Ratio Spread or 1×2 Backspread around [atmStrike].
     */
    fun buildRatioSpread(
        template: RatioSpreadTemplate,
        underlying: String,
        expiry: String,
        atmStrike: BigDecimal,
        strikeStep: BigDecimal,
        lotSize: Int,
        priceLookup: (OptionLegInstrumentType, BigDecimal) -> BigDecimal
    ): List<StrategyLeg> {
        val safeStep = strikeStep.max(BigDecimal("50"))
        val safeLotSize = lotSize.coerceAtLeast(1)

        fun leg(side: OrderSide, type: OptionLegInstrumentType, strike: BigDecimal, lots: Int): StrategyLeg {
            val ltp = priceLookup(type, strike).max(BigDecimal("0.05")).setScale(2, RoundingMode.HALF_UP)
            return StrategyLeg(
                id = UUID.randomUUID().toString(),
                underlying = underlying,
                side = side,
                instrumentType = type,
                strikePrice = strike.setScale(2, RoundingMode.HALF_UP),
                expiry = expiry,
                lots = lots,
                lotSize = safeLotSize,
                entryPrice = ltp,
                tradingSymbol = "$underlying $expiry ${strike.stripTrailingZeros().toPlainString()} ${type.label}"
            )
        }

        return when (template) {
            RatioSpreadTemplate.CALL_FRONT_RATIO_1X2 -> listOf(
                leg(OrderSide.BUY, OptionLegInstrumentType.CE, atmStrike, 1),
                leg(OrderSide.SELL, OptionLegInstrumentType.CE, atmStrike.add(safeStep.multiply(BigDecimal("2"))), 2)
            )
            RatioSpreadTemplate.PUT_FRONT_RATIO_1X2 -> listOf(
                leg(OrderSide.BUY, OptionLegInstrumentType.PE, atmStrike, 1),
                leg(OrderSide.SELL, OptionLegInstrumentType.PE, atmStrike.subtract(safeStep.multiply(BigDecimal("2"))), 2)
            )
            RatioSpreadTemplate.CALL_BACKSPREAD_1X2 -> listOf(
                leg(OrderSide.SELL, OptionLegInstrumentType.CE, atmStrike, 1),
                leg(OrderSide.BUY, OptionLegInstrumentType.CE, atmStrike.add(safeStep.multiply(BigDecimal("2"))), 2)
            )
            RatioSpreadTemplate.PUT_BACKSPREAD_1X2 -> listOf(
                leg(OrderSide.SELL, OptionLegInstrumentType.PE, atmStrike, 1),
                leg(OrderSide.BUY, OptionLegInstrumentType.PE, atmStrike.subtract(safeStep.multiply(BigDecimal("2"))), 2)
            )
        }
    }

    /**
     * Prices an American/European option using a Cox-Ross-Rubinstein (CRR) Binomial Tree and
     * computes finite-difference Delta, Gamma, Theta/day, and Vega.
     */
    fun priceBinomialOption(
        spot: Double,
        strike: Double,
        timeToExpiryYears: Double,
        riskFreeRate: Double = 0.065,
        ivDecimal: Double = 0.16,
        isCall: Boolean,
        steps: Int = 36
    ): BinomialOptionGreeks {
        val s = max(spot, 0.01)
        val k = max(strike, 0.01)
        val t = max(timeToExpiryYears, 1.0 / 365.0)
        val sigma = ivDecimal.coerceIn(0.02, 3.0)
        val n = steps.coerceIn(10, 80)

        fun crrPrice(s0: Double, t0: Double, v0: Double): Double {
            val dt = t0 / n
            val u = exp(v0 * sqrt(dt))
            val d = 1.0 / u
            val disc = exp(-riskFreeRate * dt)
            val p = ((exp(riskFreeRate * dt) - d) / (u - d)).coerceIn(0.0, 1.0)
            val values = DoubleArray(n + 1)
            for (i in 0..n) {
                val st = s0 * Math.pow(u, (n - i).toDouble()) * Math.pow(d, i.toDouble())
                values[i] = if (isCall) max(0.0, st - k) else max(0.0, k - st)
            }
            for (step in (n - 1) downTo 0) {
                for (i in 0..step) {
                    val hold = disc * (p * values[i] + (1.0 - p) * values[i + 1])
                    val st = s0 * Math.pow(u, (step - i).toDouble()) * Math.pow(d, i.toDouble())
                    val exercise = if (isCall) max(0.0, st - k) else max(0.0, k - st)
                    values[i] = max(hold, exercise)
                }
            }
            return values[0]
        }

        val p0 = crrPrice(s, t, sigma)
        val ds = max(s * 0.005, 0.05)
        val pUp = crrPrice(s + ds, t, sigma)
        val pDn = crrPrice(max(s - ds, 0.01), t, sigma)
        val delta = (pUp - pDn) / (2.0 * ds)
        val gamma = (pUp - 2.0 * p0 + pDn) / (ds * ds)
        val dtDay = 1.0 / 365.0
        val pTomorrow = crrPrice(s, max(t - dtDay, 1.0 / 3650.0), sigma)
        val thetaPerDay = pTomorrow - p0
        val pVega = crrPrice(s, t, sigma + 0.01)
        val vega = pVega - p0

        return BinomialOptionGreeks(
            theoreticalPrice = BigDecimal.valueOf(p0).setScale(2, RoundingMode.HALF_UP),
            delta = delta,
            gamma = gamma,
            thetaPerDay = thetaPerDay,
            vega = vega
        )
    }

    /**
     * Aggregates parent-level Net Delta, Net Gamma, Net Theta/day, Net Vega, and Net Cashflow across
     * all legs in [legs] using Black-Scholes-Merton or CRR Binomial Greeks.
     */
    fun aggregateParentGreeks(
        legs: List<StrategyLeg>,
        spotPrice: BigDecimal,
        timeToExpiryYears: Double = 7.0 / 365.0,
        ivDecimal: Double = 0.16,
        useBinomialModel: Boolean = false
    ): ParentGreeksAggregate {
        var netDelta = 0.0
        var netGamma = 0.0
        var netTheta = 0.0
        var netVega = 0.0
        var netCredit = BigDecimal.ZERO
        val spot = spotPrice.toDouble()

        legs.forEach { leg ->
            val sign = if (leg.side == OrderSide.BUY) 1.0 else -1.0
            val qty = leg.totalQuantity.toDouble()
            val cash = leg.entryPrice.multiply(BigDecimal.valueOf(leg.totalQuantity.toLong()))
            netCredit = if (leg.side == OrderSide.SELL) netCredit.add(cash) else netCredit.subtract(cash)

            if (leg.instrumentType == OptionLegInstrumentType.FUT) {
                netDelta += sign * qty
            } else {
                val isCall = leg.instrumentType == OptionLegInstrumentType.CE
                if (useBinomialModel) {
                    val g = priceBinomialOption(
                        spot = spot,
                        strike = leg.strikePrice.toDouble(),
                        timeToExpiryYears = timeToExpiryYears,
                        ivDecimal = ivDecimal,
                        isCall = isCall
                    )
                    netDelta += sign * g.delta * qty
                    netGamma += sign * g.gamma * qty
                    netTheta += sign * g.thetaPerDay * qty
                    netVega += sign * g.vega * qty
                } else {
                    val g = OptionGreeksCalculator.computeGreeks(
                        spot = spot,
                        strike = leg.strikePrice.toDouble(),
                        timeToExpiryYears = timeToExpiryYears,
                        optionPrice = leg.entryPrice.toDouble(),
                        isCall = isCall
                    )
                    netDelta += sign * g.delta * qty
                    netGamma += sign * g.gamma * qty
                    netTheta += sign * g.thetaPerDay * qty
                    netVega += sign * g.vega * qty
                }
            }
        }

        return ParentGreeksAggregate(
            netDelta = netDelta,
            netGamma = netGamma,
            netThetaPerDay = netTheta,
            netVega = netVega,
            netCreditOrDebit = netCredit.setScale(2, RoundingMode.HALF_UP)
        )
    }

    /**
     * Unified Multi-Leg Order Matching Engine check:
     * 1. Atomic All-or-None (AON) liquidity & buying power verification across every leg.
     * 2. Net Limit Price matching (`netMarketPrice` vs `userNetLimitPrice`).
     * 3. Asset-class-aware Slippage & Liquidity simulation.
     */
    fun validateMultiLegAon(
        legs: List<StrategyLeg>,
        userNetLimitPrice: BigDecimal,
        assetRule: AssetClassMarginRule,
        availableBuyingPower: BigDecimal,
        liquidityDepthLots: Int = 25
    ): MultiLegAonValidation {
        if (legs.isEmpty()) {
            return MultiLegAonValidation(
                isAllOrNoneFilled = false,
                netMarketPrice = BigDecimal.ZERO,
                userNetLimitPrice = userNetLimitPrice,
                simulatedSlippageInr = BigDecimal.ZERO,
                effectiveExecutionNetPrice = BigDecimal.ZERO,
                statusReason = "Add at least 1 leg to validate AON order."
            )
        }

        // Net market price per unit spread (positive = net credit received, negative = net debit paid)
        var netPerUnit = BigDecimal.ZERO
        var totalGrossNotional = BigDecimal.ZERO
        var maxLegLots = 0
        legs.forEach { leg ->
            maxLegLots = max(maxLegLots, leg.lots)
            val legUnit = leg.entryPrice.multiply(BigDecimal.valueOf(leg.lots.toLong()))
            netPerUnit = if (leg.side == OrderSide.SELL) netPerUnit.add(legUnit) else netPerUnit.subtract(legUnit)
            totalGrossNotional = totalGrossNotional.add(leg.entryPrice.multiply(BigDecimal.valueOf(leg.totalQuantity.toLong())))
        }

        // Asset-class slippage simulation (bps increases when order lots approach available depth)
        val depthPressure = (maxLegLots.toDouble() / max(1, liquidityDepthLots).toDouble()).coerceIn(0.1, 3.0)
        val effectiveBps = assetRule.baseSlippageBps * (1.0 + depthPressure * 0.45)
        val slippageInr = totalGrossNotional
            .multiply(BigDecimal.valueOf(effectiveBps / 10_000.0))
            .setScale(2, RoundingMode.HALF_UP)

        val unitSlip = BigDecimal.valueOf(effectiveBps / 10_000.0).multiply(netPerUnit.abs().max(BigDecimal("10.00")))
        val effectiveNetPrice = netPerUnit.subtract(unitSlip).setScale(2, RoundingMode.HALF_UP)

        if (maxLegLots > liquidityDepthLots) {
            return MultiLegAonValidation(
                isAllOrNoneFilled = false,
                netMarketPrice = netPerUnit.setScale(2, RoundingMode.HALF_UP),
                userNetLimitPrice = userNetLimitPrice.setScale(2, RoundingMode.HALF_UP),
                simulatedSlippageInr = slippageInr,
                effectiveExecutionNetPrice = effectiveNetPrice,
                statusReason = "AON Rejected: Leg size ($maxLegLots lots) exceeds top-of-book liquidity ($liquidityDepthLots lots)."
            )
        }

        val margin = evaluateMarginByAssetClass(assetRule, legs, availableBuyingPower, BigDecimal.ZERO)
        if (margin.initialMarginRequired > availableBuyingPower) {
            return MultiLegAonValidation(
                isAllOrNoneFilled = false,
                netMarketPrice = netPerUnit.setScale(2, RoundingMode.HALF_UP),
                userNetLimitPrice = userNetLimitPrice.setScale(2, RoundingMode.HALF_UP),
                simulatedSlippageInr = slippageInr,
                effectiveExecutionNetPrice = effectiveNetPrice,
                statusReason = "AON Rejected: Required margin ₹${margin.initialMarginRequired.toPlainString()} exceeds available buying power ₹${availableBuyingPower.toPlainString()}."
            )
        }

        // Net limit match: executable net price (credit >= limit credit, or debit <= limit debit)
        val limitMatched = effectiveNetPrice >= userNetLimitPrice
        val status = if (limitMatched) {
            "AON Matched: Net fill ${effectiveNetPrice.toPlainString()} meets limit ${userNetLimitPrice.toPlainString()} (est. slippage ₹${slippageInr.toPlainString()})."
        } else {
            "AON Working (Resting): Effective net ${effectiveNetPrice.toPlainString()} below limit ${userNetLimitPrice.toPlainString()}."
        }

        return MultiLegAonValidation(
            isAllOrNoneFilled = limitMatched,
            netMarketPrice = netPerUnit.setScale(2, RoundingMode.HALF_UP),
            userNetLimitPrice = userNetLimitPrice.setScale(2, RoundingMode.HALF_UP),
            simulatedSlippageInr = slippageInr,
            effectiveExecutionNetPrice = effectiveNetPrice,
            statusReason = status
        )
    }

    /**
     * Evaluates Initial Margin, Maintenance Margin, Buying Power impact, and Margin Call /
     * Auto-Liquidation breach thresholds by asset class.
     */
    fun evaluateMarginByAssetClass(
        assetRule: AssetClassMarginRule,
        legs: List<StrategyLeg>,
        accountEquity: BigDecimal,
        existingUsedMargin: BigDecimal
    ): MarginEvaluationResult {
        val buyLots = legs.filter { it.side == OrderSide.BUY }.sumOf { it.lots }
        val sellLots = legs.filter { it.side == OrderSide.SELL }.sumOf { it.lots }
        val coveredSpreadLots = minOf(buyLots, sellLots)
        val nakedShortLots = max(0, sellLots - buyLots)
        val longDebit = legs.filter { it.side == OrderSide.BUY }
            .fold(BigDecimal.ZERO) { acc, l -> acc.add(l.entryPrice.multiply(BigDecimal.valueOf(l.totalQuantity.toLong()))) }

        val initialMargin = when (assetRule) {
            AssetClassMarginRule.OPTION_FRONT_RATIO -> {
                SPREAD_COVERED_MARGIN_PER_LOT.multiply(BigDecimal.valueOf(coveredSpreadLots.toLong()))
                    .add(NAKED_SHORT_MARGIN_PER_LOT.multiply(BigDecimal.valueOf(nakedShortLots.toLong())))
            }
            AssetClassMarginRule.OPTION_BACKSPREAD -> {
                SPREAD_COVERED_MARGIN_PER_LOT.multiply(BigDecimal.valueOf(max(1, coveredSpreadLots).toLong()))
                    .add(longDebit)
            }
            AssetClassMarginRule.EQUITY_CRYPTO_PAIR -> {
                val gross = legs.fold(BigDecimal.ZERO) { acc, l ->
                    acc.add(l.entryPrice.multiply(BigDecimal.valueOf(l.totalQuantity.toLong())))
                }
                gross.multiply(BigDecimal("0.25"))
            }
            AssetClassMarginRule.CRYPTO_FOREX -> {
                val gross = legs.fold(BigDecimal.ZERO) { acc, l ->
                    acc.add(l.entryPrice.multiply(BigDecimal.valueOf(l.totalQuantity.toLong())))
                }
                gross.multiply(BigDecimal("0.10"))
            }
            AssetClassMarginRule.EQUITY_LIQUID_OPTION -> {
                longDebit.add(NAKED_SHORT_MARGIN_PER_LOT.multiply(BigDecimal.valueOf(nakedShortLots.toLong())))
            }
        }.setScale(2, RoundingMode.HALF_UP)

        val maintenance = initialMargin.multiply(BigDecimal.valueOf(MAINTENANCE_MARGIN_RATIO)).setScale(2, RoundingMode.HALF_UP)
        val totalUsed = existingUsedMargin.add(initialMargin)
        val buyingPowerAfter = accountEquity.subtract(totalUsed).setScale(2, RoundingMode.HALF_UP)
        val utilPct = if (accountEquity > BigDecimal.ZERO) {
            (totalUsed.toDouble() / accountEquity.toDouble()) * 100.0
        } else 100.0

        val marginCall = utilPct >= 80.0
        val autoLiq = utilPct >= AUTO_LIQUIDATION_UTIL_PCT
        val summary = when (assetRule) {
            AssetClassMarginRule.OPTION_FRONT_RATIO ->
                "Front Ratio: $coveredSpreadLots covered spread(s) + $nakedShortLots naked excess short lot(s)."
            AssetClassMarginRule.OPTION_BACKSPREAD ->
                "Backspread: Capped downside/upside spread margin + net long option debit."
            AssetClassMarginRule.EQUITY_CRYPTO_PAIR ->
                "Dollar-Neutral Pair: 25% portfolio margin on hedged gross notional."
            AssetClassMarginRule.CRYPTO_FOREX ->
                "Crypto/Forex: 10% initial margin (10× max leverage) with 95% auto-liquidation threshold."
            AssetClassMarginRule.EQUITY_LIQUID_OPTION ->
                "Standard Cash/Option Margin: Full long debit + SPAN-equivalent short margin."
        }

        return MarginEvaluationResult(
            assetRule = assetRule,
            initialMarginRequired = initialMargin,
            maintenanceMarginRequired = maintenance,
            availableBuyingPowerAfter = buyingPowerAfter,
            marginUtilizationPercent = utilPct,
            isMarginCallWarning = marginCall,
            isAutoLiquidationBreach = autoLiq,
            ruleSummary = summary
        )
    }

    /**
     * Simulates End-of-Day (EOD) Batch Jobs at Market Close:
     * - Option Expiration & ITM Assignment settlement
     * - Crypto/Forex overnight Funding & Swap fee accrual
     * - Daily Equity Snapshot calculation
     */
    fun simulateEodBatch(
        sessionLabel: String,
        startingEquity: BigDecimal,
        legs: List<StrategyLeg>,
        settlementSpot: BigDecimal,
        cryptoForexNotional: BigDecimal = BigDecimal.ZERO,
        dailyFundingRateBps: Double = 3.0
    ): EodBatchSnapshot {
        var totalSettlementPnl = BigDecimal.ZERO
        val notes = mutableListOf<String>()

        legs.forEach { leg ->
            val intrinsic = when (leg.instrumentType) {
                OptionLegInstrumentType.CE -> settlementSpot.subtract(leg.strikePrice).max(BigDecimal.ZERO)
                OptionLegInstrumentType.PE -> leg.strikePrice.subtract(settlementSpot).max(BigDecimal.ZERO)
                OptionLegInstrumentType.FUT -> settlementSpot
            }
            val unitPnl = if (leg.side == OrderSide.BUY) {
                intrinsic.subtract(leg.entryPrice)
            } else {
                leg.entryPrice.subtract(intrinsic)
            }
            val legPnl = unitPnl.multiply(BigDecimal.valueOf(leg.totalQuantity.toLong())).setScale(2, RoundingMode.HALF_UP)
            totalSettlementPnl = totalSettlementPnl.add(legPnl)

            if (leg.instrumentType != OptionLegInstrumentType.FUT) {
                val status = if (intrinsic > BigDecimal.ZERO) {
                    if (leg.side == OrderSide.SELL) "ASSIGNED ITM (intrinsic ₹${intrinsic.setScale(2, RoundingMode.HALF_UP)})"
                    else "EXERCISED ITM (intrinsic ₹${intrinsic.setScale(2, RoundingMode.HALF_UP)})"
                } else {
                    "EXPIRED WORTHLESS OTM"
                }
                notes += "${leg.side.name} ${leg.strikePrice.stripTrailingZeros().toPlainString()} ${leg.instrumentType.label}: $status → P&L ₹${legPnl.toPlainString()}"
            }
        }

        val swapFee = cryptoForexNotional.abs()
            .multiply(BigDecimal.valueOf(dailyFundingRateBps / 10_000.0))
            .setScale(2, RoundingMode.HALF_UP)

        val closingEquity = startingEquity.add(totalSettlementPnl).subtract(swapFee).setScale(2, RoundingMode.HALF_UP)

        return EodBatchSnapshot(
            sessionLabel = sessionLabel,
            startingEquity = startingEquity.setScale(2, RoundingMode.HALF_UP),
            optionIntrinsicSettlementPnl = totalSettlementPnl.setScale(2, RoundingMode.HALF_UP),
            cryptoForexFundingSwapFee = swapFee,
            closingEquity = closingEquity,
            assignmentEvents = notes
        )
    }
}
