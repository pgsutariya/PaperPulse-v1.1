package com.example.domain.options

import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.engine.RiskMath
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.ProductType
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class BacktestExitReason(val label: String) {
    TARGET_HIT("Target Hit"),
    SL_HIT("SL Hit"),
    EXPIRY_SETTLE("Expiry")
}

data class ExpiredBacktestConfig(
    val stopLossPctOfMaxRisk: Double = 60.0,
    val targetPctOfCredit: Double = 65.0,
    val impliedVolPct: Double = 16.0,
    val dteDays: Int = 5,
    val riskFreeRate: Double = 0.065,
    val slippagePerLegPoints: Double = 0.35,
    val includeStatutoryCharges: Boolean = true
)

data class SimulatedExpiryTrade(
    val expiryLabel: String,
    val entrySpot: BigDecimal,
    val settlementSpot: BigDecimal,
    val exitSpot: BigDecimal,
    val exitDayIndex: Int,
    val exitReason: BacktestExitReason,
    val realizedPnl: BigDecimal,
    val charges: BigDecimal = BigDecimal.ZERO,
    val peakMtmPnl: BigDecimal,
    val troughMtmPnl: BigDecimal
)

data class ExpiredBacktestReport(
    val underlying: String,
    val strategyLabel: String,
    val trades: List<SimulatedExpiryTrade>,
    val netPnl: BigDecimal,
    val totalCharges: BigDecimal = BigDecimal.ZERO,
    val winRatePct: Double,
    val profitFactor: Double,
    val maxDrawdown: BigDecimal,
    val avgWin: BigDecimal,
    val avgLoss: BigDecimal,
    val expectancy: BigDecimal,
    val equityCurve: List<Double>
)

/**
 * Pure-Kotlin Expired Options Backtest Engine.
 * Replays every historical expiry cycle using Black-Scholes mark-to-market daily paths
 * with theta decay, SL/Target early-exit rules, and realistic per-leg slippage.
 */
object ExpiredOptionsBacktester {

    fun run(
        expiries: List<HistoricalExpiryPreset>,
        strategyPreset: OptionStrategyPreset,
        config: ExpiredBacktestConfig = ExpiredBacktestConfig()
    ): ExpiredBacktestReport {
        val underlying = expiries.firstOrNull()?.underlying ?: "NIFTY"
        if (expiries.isEmpty()) {
            return ExpiredBacktestReport(
                underlying = underlying,
                strategyLabel = strategyPreset.label,
                trades = emptyList(),
                netPnl = BigDecimal.ZERO,
                winRatePct = 0.0,
                profitFactor = 0.0,
                maxDrawdown = BigDecimal.ZERO,
                avgWin = BigDecimal.ZERO,
                avgLoss = BigDecimal.ZERO,
                expectancy = BigDecimal.ZERO,
                equityCurve = listOf(0.0)
            )
        }

        val iv = (config.impliedVolPct / 100.0).coerceIn(0.05, 1.50)
        val totalDays = config.dteDays.coerceIn(1, 30)
        val slPct = config.stopLossPctOfMaxRisk.coerceIn(10.0, 500.0) / 100.0
        val tgtPct = config.targetPctOfCredit.coerceIn(10.0, 99.0) / 100.0

        val trades = expiries.mapIndexed { idx, expiry ->
            simulateSingleExpiry(
                expiry = expiry,
                seedOffset = idx + 1,
                strategyPreset = strategyPreset,
                iv = iv,
                totalDays = totalDays,
                riskFreeRate = config.riskFreeRate,
                slPct = slPct,
                tgtPct = tgtPct,
                slippagePts = config.slippagePerLegPoints.coerceAtLeast(0.0),
                includeStatutoryCharges = config.includeStatutoryCharges
            )
        }

        var cumulative = 0.0
        var peakEquity = 0.0
        var maxDd = 0.0
        val equityCurve = mutableListOf(0.0)
        for (t in trades) {
            cumulative += t.realizedPnl.toDouble()
            equityCurve += cumulative
            if (cumulative > peakEquity) peakEquity = cumulative
            val dd = peakEquity - cumulative
            if (dd > maxDd) maxDd = dd
        }

        val wins = trades.filter { it.realizedPnl > BigDecimal.ZERO }.map { it.realizedPnl.toDouble() }
        val losses = trades.filter { it.realizedPnl < BigDecimal.ZERO }.map { abs(it.realizedPnl.toDouble()) }
        val grossWin = wins.sum()
        val grossLoss = losses.sum()
        val winRate = if (trades.isNotEmpty()) (wins.size.toDouble() / trades.size.toDouble()) * 100.0 else 0.0
        val pf = when {
            grossLoss > 0.0 -> grossWin / grossLoss
            grossWin > 0.0 -> 99.9
            else -> 0.0
        }
        val avgWinD = if (wins.isNotEmpty()) wins.average() else 0.0
        val avgLossD = if (losses.isNotEmpty()) -losses.average() else 0.0
        val expD = if (trades.isNotEmpty()) cumulative / trades.size.toDouble() else 0.0

        val totalChargesD = trades.sumOf { it.charges.toDouble() }
        return ExpiredBacktestReport(
            underlying = underlying,
            strategyLabel = strategyPreset.label,
            trades = trades,
            netPnl = bd(cumulative),
            totalCharges = bd(totalChargesD),
            winRatePct = winRate,
            profitFactor = pf,
            maxDrawdown = bd(maxDd),
            avgWin = bd(avgWinD),
            avgLoss = bd(avgLossD),
            expectancy = bd(expD),
            equityCurve = equityCurve
        )
    }

    private fun simulateSingleExpiry(
        expiry: HistoricalExpiryPreset,
        seedOffset: Int,
        strategyPreset: OptionStrategyPreset,
        iv: Double,
        totalDays: Int,
        riskFreeRate: Double,
        slPct: Double,
        tgtPct: Double,
        slippagePts: Double,
        includeStatutoryCharges: Boolean
    ): SimulatedExpiryTrade {
        val tEntry = totalDays / 365.0
        val legs = OptionsPayoffCalculator.buildPresetStrategy(
            preset = strategyPreset,
            underlying = expiry.underlying,
            expiry = expiry.expiryLabel,
            atmStrike = expiry.atmStrike,
            strikeStep = expiry.strikeStep,
            lotSize = expiry.lotSize
        ) { type, strike ->
            when (type) {
                OptionLegInstrumentType.FUT -> expiry.entrySpot
                OptionLegInstrumentType.CE -> bd(
                    OptionGreeksCalculator.blackScholesPrice(
                        expiry.entrySpot.toDouble(),
                        strike.toDouble(),
                        tEntry,
                        riskFreeRate,
                        iv,
                        true
                    ).coerceAtLeast(1.0)
                )
                OptionLegInstrumentType.PE -> bd(
                    OptionGreeksCalculator.blackScholesPrice(
                        expiry.entrySpot.toDouble(),
                        strike.toDouble(),
                        tEntry,
                        riskFreeRate,
                        iv,
                        false
                    ).coerceAtLeast(1.0)
                )
            }
        }

        // Compute net entry cashflow (positive = net credit, negative = net debit)
        var netPremiumCash = 0.0
        var totalQty = 0
        for (leg in legs) {
            val signed = if (leg.side == com.example.domain.model.OrderSide.SELL) 1.0 else -1.0
            netPremiumCash += signed * leg.entryPrice.toDouble() * leg.totalQuantity
            totalQty += leg.totalQuantity
        }
        val slippageCost = slippagePts * totalQty.toDouble()
        val refBasis = max(abs(netPremiumCash), expiry.entrySpot.toDouble() * expiry.lotSize * 0.015)
        val slThreshold = -refBasis * slPct
        val tgtThreshold = refBasis * tgtPct

        // Build deterministic intra-expiry spot path from entrySpot to settlementSpot with realistic wiggle
        val entryD = expiry.entrySpot.toDouble()
        val settleD = expiry.settlementSpot.toDouble()
        val drift = settleD - entryD
        val steps = max(4, totalDays * 2) // half-day bars for responsive SL/Target hits
        val wiggleAmp = max(abs(drift) * 0.35, entryD * iv * sqrt(1.0 / 365.0) * 0.55)

        var peakMtm = 0.0
        var troughMtm = 0.0
        var exitReason = BacktestExitReason.EXPIRY_SETTLE
        var exitSpot = settleD
        var exitStep = steps
        var realizedPnl = OptionsPayoffCalculator.payoffAtSpot(legs, expiry.settlementSpot).toDouble() - slippageCost

        for (step in 1..steps) {
            val frac = step.toDouble() / steps.toDouble()
            val remainDays = max(0.0, totalDays * (1.0 - frac))
            val wave = kotlin.math.sin((frac * Math.PI * 2.0) + seedOffset * 1.17) *
                wiggleAmp * (1.0 - frac) // converges smoothly to settlement at expiry
            val spotAtStep = max(1.0, entryD + drift * frac + wave)

            val mtm = if (step == steps) {
                OptionsPayoffCalculator.payoffAtSpot(legs, expiry.settlementSpot).toDouble() - slippageCost
            } else {
                markStrategyAt(legs, spotAtStep, remainDays / 365.0, riskFreeRate, iv) - slippageCost
            }
            peakMtm = max(peakMtm, mtm)
            troughMtm = min(troughMtm, mtm)

            if (step < steps) {
                if (mtm <= slThreshold) {
                    exitReason = BacktestExitReason.SL_HIT
                    exitSpot = spotAtStep
                    exitStep = step
                    realizedPnl = slThreshold - slippageCost
                    break
                } else if (mtm >= tgtThreshold) {
                    exitReason = BacktestExitReason.TARGET_HIT
                    exitSpot = spotAtStep
                    exitStep = step
                    realizedPnl = tgtThreshold - slippageCost
                    break
                }
            } else {
                realizedPnl = mtm
            }
        }

        val exitDay = ((exitStep.toDouble() / steps.toDouble()) * totalDays).toInt().coerceIn(1, totalDays)
        val totalCharges = if (includeStatutoryCharges) {
            val remainExitYears = max(0.0, (totalDays - exitDay).toDouble()) / 365.0
            computeRoundTripCharges(
                legs = legs,
                segment = if (expiry.underlying.equals("SENSEX", true)) MarketSegment.BSE else MarketSegment.NSE,
                exitSpot = exitSpot,
                remainYears = remainExitYears,
                r = riskFreeRate,
                iv = iv
            )
        } else {
            0.0
        }
        val netRealized = realizedPnl - totalCharges

        return SimulatedExpiryTrade(
            expiryLabel = expiry.expiryLabel,
            entrySpot = expiry.entrySpot,
            settlementSpot = expiry.settlementSpot,
            exitSpot = bd(exitSpot),
            exitDayIndex = exitDay,
            exitReason = exitReason,
            realizedPnl = bd(netRealized),
            charges = bd(totalCharges),
            peakMtmPnl = bd(peakMtm),
            troughMtmPnl = bd(troughMtm)
        )
    }

    private fun computeRoundTripCharges(
        legs: List<StrategyLeg>,
        segment: MarketSegment,
        exitSpot: Double,
        remainYears: Double,
        r: Double,
        iv: Double
    ): Double {
        var total = 0.0
        for (leg in legs) {
            val instType = if (leg.instrumentType == OptionLegInstrumentType.FUT) InstrumentType.FUTURES else InstrumentType.OPTIONS
            val entryTurnover = leg.entryPrice.multiply(BigDecimal(leg.totalQuantity))
            val exitPx = when (leg.instrumentType) {
                OptionLegInstrumentType.FUT -> exitSpot
                OptionLegInstrumentType.CE -> if (remainYears <= 1e-5) {
                    max(0.0, exitSpot - leg.strikePrice.toDouble())
                } else {
                    OptionGreeksCalculator.blackScholesPrice(exitSpot, leg.strikePrice.toDouble(), remainYears, r, iv, true)
                }
                OptionLegInstrumentType.PE -> if (remainYears <= 1e-5) {
                    max(0.0, leg.strikePrice.toDouble() - exitSpot)
                } else {
                    OptionGreeksCalculator.blackScholesPrice(exitSpot, leg.strikePrice.toDouble(), remainYears, r, iv, false)
                }
            }.coerceAtLeast(0.05)
            val exitTurnover = BigDecimal.valueOf(exitPx * leg.totalQuantity).setScale(2, RoundingMode.HALF_UP)
            val exitSide = if (leg.side == OrderSide.BUY) OrderSide.SELL else OrderSide.BUY
            total += RiskMath.calculateOrderCharges(
                segment = segment,
                instrumentType = instType,
                productType = ProductType.INTRADAY,
                side = leg.side,
                turnover = entryTurnover
            ).total.toDouble()
            total += RiskMath.calculateOrderCharges(
                segment = segment,
                instrumentType = instType,
                productType = ProductType.INTRADAY,
                side = exitSide,
                turnover = exitTurnover
            ).total.toDouble()
        }
        return total
    }

    private fun markStrategyAt(
        legs: List<StrategyLeg>,
        spot: Double,
        tYears: Double,
        r: Double,
        iv: Double
    ): Double {
        var total = 0.0
        for (leg in legs) {
            val mark = when (leg.instrumentType) {
                OptionLegInstrumentType.FUT -> spot
                OptionLegInstrumentType.CE -> OptionGreeksCalculator.blackScholesPrice(
                    spot, leg.strikePrice.toDouble(), tYears.coerceAtLeast(1e-5), r, iv, true
                )
                OptionLegInstrumentType.PE -> OptionGreeksCalculator.blackScholesPrice(
                    spot, leg.strikePrice.toDouble(), tYears.coerceAtLeast(1e-5), r, iv, false
                )
            }
            val diff = if (leg.side == com.example.domain.model.OrderSide.BUY) {
                mark - leg.entryPrice.toDouble()
            } else {
                leg.entryPrice.toDouble() - mark
            }
            total += diff * leg.totalQuantity
        }
        return total
    }

    private fun bd(v: Double): BigDecimal = BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP)
}
