package com.example.domain.iceberg

import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.evaluators.PullbackSniperAnalyzer
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

enum class CapitalBacktestExitReason(val label: String) {
    TARGET("Target"),
    STOP_LOSS("Stop Loss"),
    BREAKEVEN_STOP("BE Trail"),
    ICEBERG_BROKEN("Iceberg Break"),
    HORIZON_EXIT("Time Exit")
}

data class CapitalBacktestConfig(
    val initialCapital: Double = 1_000_000.0,
    val riskPerTradePct: Double = 1.0,
    val slippageBpsPerLeg: Double = 1.5,
    val brokeragePerOrder: Double = 20.0,
    val minConfidenceScore: Int = 58,
    val requireIcebergConfirmation: Boolean = false
)

data class CapitalBacktestTrade(
    val record: TierTradeRecord,
    val quantity: Long,
    val lots: Long,
    val grossPnl: Double,
    val costs: Double,
    val netPnl: Double,
    val equityAfter: Double,
    val exitReason: CapitalBacktestExitReason,
    val usedFuturesProxy: Boolean
)

data class CapitalBacktestReport(
    val symbol: String,
    val tier: SignalTier,
    val requireIcebergConfirmation: Boolean,
    val barsAnalyzed: Int,
    val initialCapital: Double,
    val finalEquity: Double,
    val netPnlAmount: Double,
    val netPnlPct: Double,
    val maxDrawdownAmount: Double,
    val maxDrawdownPct: Double,
    val totalCostsAmount: Double,
    val tradeCount: Int,
    val wins: Int,
    val losses: Int,
    val skippedByGate: Int,
    val winRatePct: Double,
    val profitFactor: Double,
    val netR: Double,
    val avgMaeR: Double,
    val avgMfeR: Double,
    val icebergConfirmedCount: Int,
    val cvdAlignedCount: Int,
    val beTrailedCount: Int,
    val earlyInvalidatedCount: Int,
    val equityCurve: List<Double>,
    val trades: List<CapitalBacktestTrade>,
    val comparison: TierComparisonReport,
    val source: IcebergDataSource = IcebergDataSource.SYNTHETIC_PROXY
)

data class TierBacktestPair(
    val tier: SignalTier,
    val gateOff: CapitalBacktestReport,
    val gateOn: CapitalBacktestReport
)

/**
 * Walk-forward, capital-aware Multi-Tier Iceberg Backtester (no look-ahead bias).
 *
 * Uses [PullbackSniperAnalyzer] entries filtered & managed through [MultiTierIcebergEngine]
 * and [FootprintReplaySimulator] with lot-rounded sizing, realistic brokerage + slippage,
 * breakeven trails, and iceberg-invalidation exits.
 */
object MultiTierCapitalBacktester {

    const val DEFAULT_CAPITAL = 1_000_000.0
    private const val MAX_NOTIONAL_LEVERAGE = 5.0

    fun run(
        candles: List<Candle>,
        symbol: String,
        segment: MarketSegment,
        tier: SignalTier,
        instrumentType: InstrumentType = InstrumentType.FUTURES,
        config: CapitalBacktestConfig = CapitalBacktestConfig()
    ): CapitalBacktestReport {
        val safeCapital = config.initialCapital.coerceAtLeast(10_000.0)
        if (candles.size < 58) {
            return emptyReport(symbol, tier, config.requireIcebergConfirmation, candles.size, safeCapital)
        }

        val (evalSym, _) = MultiTierIcebergEngine.resolveEvaluationSymbol(symbol, tier)
        val spec = MultiTierIcebergEngine.instrumentSpecFor(evalSym, segment, candles.last().close)
        val (fpBars, allDetected) = FootprintReplaySimulator.buildFootprintCandles(
            candles = candles,
            symbol = evalSym,
            segment = segment,
            tier = tier
        )
        val cvdSeries = FootprintReplaySimulator.buildCvdSeries(
            bars = fpBars,
            segment = segment,
            resetDaily0915Ist = segment != MarketSegment.CRYPTO,
            lotSize = spec.lotSize
        )

        val icebergsByTs = allDetected.groupBy { it.timestampMillis }
        val maxHoldBars = when (tier) {
            SignalTier.SNIPER, SignalTier.SCALP, SignalTier.HEROZERO -> 20
            SignalTier.INTRADAY -> 24
            SignalTier.TRADE -> 32
            SignalTier.SWING -> 40
        }
        // Recency window for known icebergs (no look-ahead)
        val icebergLookbackBars = when (tier) {
            SignalTier.SNIPER, SignalTier.SCALP -> 12
            SignalTier.HEROZERO -> 16
            SignalTier.INTRADAY -> 24
            SignalTier.TRADE -> 36
            SignalTier.SWING -> 60
        }

        var equity = safeCapital
        var peakEquity = safeCapital
        var maxDdAmt = 0.0
        var maxDdPct = 0.0
        var totalCosts = 0.0
        var skippedByGate = 0
        var beTrailedCount = 0
        var earlyInvalidatedCount = 0
        val equityCurve = mutableListOf(safeCapital)
        val closedTrades = mutableListOf<CapitalBacktestTrade>()

        var i = 54
        while (i < candles.lastIndex - 1) {
            val windowStart = max(0, i - 79)
            val slice = candles.subList(windowStart, i + 1)
            val assessment = PullbackSniperAnalyzer.analyze(
                candles = slice,
                instrumentType = instrumentType,
                minConfidenceScore = config.minConfidenceScore,
                segment = segment
            )
            if (assessment == null) {
                i++
                continue
            }

            val isLong = assessment.direction == SignalDirection.LONG
            val entryPx = assessment.entry.coerceAtLeast(1e-6)
            val rawSl = assessment.stopLoss
            val riskPts = abs(entryPx - rawSl).coerceAtLeast(entryPx * 0.001)
            val targetPx = assessment.target1.takeIf {
                if (isLong) it > entryPx else it < entryPx
            } ?: if (isLong) entryPx + riskPts * 2.0 else entryPx - riskPts * 2.0

            // Strictly causal active icebergs up to bar i
            val lookbackFrom = max(0, i - icebergLookbackBars)
            val knownIcebergs = collectKnownIcebergs(candles, icebergsByTs, lookbackFrom, i)

            val gate = MultiTierIcebergEngine.validateSignalWithIceberg(
                symbol = symbol,
                segment = segment,
                tier = tier,
                isLong = isLong,
                entryPrice = entryPx,
                activeIcebergs = knownIcebergs,
                requireConfirmation = config.requireIcebergConfirmation
            )
            if (!gate.allowed) {
                skippedByGate++
                i++
                continue
            }

            // Lot-rounded position sizing constrained by risk budget & notional leverage cap
            val riskBudget = equity * (config.riskPerTradePct.coerceIn(0.1, 10.0) / 100.0)
            val lotSize = spec.lotSize.coerceAtLeast(1).toLong()
            val rawQtyByRisk = floor(riskBudget / riskPts).toLong()
            val maxQtyByNotional = floor((equity * MAX_NOTIONAL_LEVERAGE) / entryPx).toLong()
            val boundedQty = min(rawQtyByRisk, maxQtyByNotional).coerceAtLeast(lotSize)
            val lots = max(1L, boundedQty / lotSize)
            val qty = lots * lotSize

            val maxExit = min(candles.lastIndex, i + maxHoldBars)
            var exitIdx = maxExit
            var exitPx = candles[maxExit].close
            var exitReason = CapitalBacktestExitReason.HORIZON_EXIT
            var activeStop = rawSl
            var rawMaeR = 0.0
            var mfeR = 0.0
            var movedToBe = false

            for (j in (i + 1)..maxExit) {
                val bar = candles[j]
                val adverseR = if (isLong) (bar.low - entryPx) / riskPts else (entryPx - bar.high) / riskPts
                val favR = if (isLong) (bar.high - entryPx) / riskPts else (entryPx - bar.low) / riskPts
                if (adverseR < rawMaeR) rawMaeR = adverseR
                if (favR > mfeR) mfeR = favR

                val hitSl = if (isLong) bar.low <= activeStop else bar.high >= activeStop
                val hitT1 = if (isLong) bar.high >= targetPx else bar.low <= targetPx
                if (hitSl) {
                    exitIdx = j
                    exitPx = activeStop
                    exitReason = if (movedToBe) CapitalBacktestExitReason.BREAKEVEN_STOP else CapitalBacktestExitReason.STOP_LOSS
                    break
                }
                if (hitT1) {
                    exitIdx = j
                    exitPx = targetPx
                    exitReason = CapitalBacktestExitReason.TARGET
                    break
                }

                // Tier-specific iceberg invalidation & opposing-wall breakeven trail
                val liveIcebergs = collectKnownIcebergs(candles, icebergsByTs, max(0, j - icebergLookbackBars), j)
                val opposing = liveIcebergs
                    .filter {
                        if (isLong) it.side == IcebergSide.SELL_ICEBERG && it.price >= bar.close
                        else it.side == IcebergSide.BUY_ICEBERG && it.price <= bar.close
                    }
                    .maxByOrNull { it.absorbedLots }

                val mgmt = MultiTierIcebergEngine.manageOpenTierTrade(
                    symbol = evalSym,
                    segment = segment,
                    tier = tier,
                    isLong = isLong,
                    entryPrice = entryPx,
                    currentStopLoss = activeStop,
                    currentPrice = bar.close,
                    closedCandlePrice = bar.close,
                    currentMfeR = mfeR,
                    supportingIcebergPrice = if (gate.icebergConfirmed) gate.icebergPrice else null,
                    supportingIcebergStatus = IcebergDetectionStatus.ACTIVE,
                    opposingActiveIceberg = opposing
                )
                when (mgmt.action) {
                    TierTradeAction.EXIT_ICEBERG_BROKEN -> {
                        exitIdx = j
                        exitPx = bar.close
                        exitReason = CapitalBacktestExitReason.ICEBERG_BROKEN
                        earlyInvalidatedCount++
                        break
                    }
                    TierTradeAction.MOVE_SL_BREAKEVEN -> {
                        activeStop = mgmt.newStopLoss ?: entryPx
                        movedToBe = true
                        beTrailedCount++
                    }
                    TierTradeAction.HOLD -> Unit
                }
            }

            val priceDiff = if (isLong) exitPx - entryPx else entryPx - exitPx
            val grossPnl = priceDiff * qty.toDouble()
            val slippageCost = ((entryPx + exitPx) * qty.toDouble()) * (config.slippageBpsPerLeg.coerceAtLeast(0.0) / 10_000.0)
            val brokerage = config.brokeragePerOrder.coerceAtLeast(0.0) * 2.0
            val costs = slippageCost + brokerage
            val netPnl = grossPnl - costs
            val closedR = (netPnl / (riskPts * qty.toDouble()).coerceAtLeast(1.0))

            equity = (equity + netPnl).coerceAtLeast(0.0)
            totalCosts += costs
            if (equity > peakEquity) peakEquity = equity
            val ddAmt = peakEquity - equity
            val ddPct = if (peakEquity > 0.0) (ddAmt / peakEquity) * 100.0 else 0.0
            if (ddAmt > maxDdAmt) maxDdAmt = ddAmt
            if (ddPct > maxDdPct) maxDdPct = ddPct
            equityCurve.add(equity)

            val recentDiv = FootprintReplaySimulator.findRecentDivergence(cvdSeries, i)
            val record = TierTradeRecord(
                id = "bt_${tier.key}_${i}_$exitIdx",
                symbol = symbol,
                tier = tier,
                isLong = isLong,
                entryPrice = entryPx,
                stopPrice = rawSl,
                exitPrice = exitPx,
                riskPts = riskPts,
                rawMaeR = rawMaeR,
                mfeR = mfeR,
                closedR = closedR,
                closedAtMillis = candles[exitIdx].timestamp.toEpochMilli(),
                icebergConfirmed = gate.icebergConfirmed,
                icebergLots = gate.icebergLots,
                icebergPrice = gate.icebergPrice,
                cvdDivergence = recentDiv,
                source = IcebergDataSource.SYNTHETIC_PROXY
            )

            closedTrades.add(
                CapitalBacktestTrade(
                    record = record,
                    quantity = qty,
                    lots = lots,
                    grossPnl = grossPnl,
                    costs = costs,
                    netPnl = netPnl,
                    equityAfter = equity,
                    exitReason = exitReason,
                    usedFuturesProxy = gate.usedFuturesProxy
                )
            )

            // Cooldown of 1 bar after closing
            i = exitIdx + 2
        }

        val records = closedTrades.map { it.record }
        val comparison = FootprintReplaySimulator.summarizeComparison(records, tier)
        val wins = closedTrades.count { it.netPnl > 0.0 }
        val losses = closedTrades.count { it.netPnl <= 0.0 }
        val grossWin = closedTrades.filter { it.netPnl > 0.0 }.sumOf { it.netPnl }
        val grossLoss = closedTrades.filter { it.netPnl < 0.0 }.sumOf { abs(it.netPnl) }
        val pf = when {
            grossLoss > 0.0 -> grossWin / grossLoss
            grossWin > 0.0 -> 99.0
            else -> 0.0
        }
        val netPnlAmt = equity - safeCapital

        return CapitalBacktestReport(
            symbol = symbol,
            tier = tier,
            requireIcebergConfirmation = config.requireIcebergConfirmation,
            barsAnalyzed = candles.size,
            initialCapital = safeCapital,
            finalEquity = equity,
            netPnlAmount = netPnlAmt,
            netPnlPct = (netPnlAmt / safeCapital) * 100.0,
            maxDrawdownAmount = maxDdAmt,
            maxDrawdownPct = maxDdPct,
            totalCostsAmount = totalCosts,
            tradeCount = closedTrades.size,
            wins = wins,
            losses = losses,
            skippedByGate = skippedByGate,
            winRatePct = if (closedTrades.isNotEmpty()) (wins.toDouble() / closedTrades.size.toDouble()) * 100.0 else 0.0,
            profitFactor = pf,
            netR = records.sumOf { it.closedR },
            avgMaeR = if (records.isNotEmpty()) records.map { it.clampedMaeR }.average() else 0.0,
            avgMfeR = if (records.isNotEmpty()) records.map { it.mfeR }.average() else 0.0,
            icebergConfirmedCount = records.count { it.icebergConfirmed },
            cvdAlignedCount = records.count { it.cvdDivergence != CvdDivergenceKind.NONE },
            beTrailedCount = beTrailedCount,
            earlyInvalidatedCount = earlyInvalidatedCount,
            equityCurve = equityCurve,
            trades = closedTrades,
            comparison = comparison,
            source = IcebergDataSource.SYNTHETIC_PROXY
        )
    }

    /** Runs all 6 signal tiers side-by-side (`Gate OFF` vs `Gate ON`) on the same capital & series. */
    fun runAllTiersComparison(
        candles: List<Candle>,
        symbol: String,
        segment: MarketSegment,
        instrumentType: InstrumentType = InstrumentType.FUTURES,
        initialCapital: Double = DEFAULT_CAPITAL,
        riskPerTradePct: Double = 1.0
    ): List<TierBacktestPair> = SignalTier.entries.map { tier ->
        TierBacktestPair(
            tier = tier,
            gateOff = run(
                candles = candles,
                symbol = symbol,
                segment = segment,
                tier = tier,
                instrumentType = instrumentType,
                config = CapitalBacktestConfig(
                    initialCapital = initialCapital,
                    riskPerTradePct = riskPerTradePct,
                    requireIcebergConfirmation = false
                )
            ),
            gateOn = run(
                candles = candles,
                symbol = symbol,
                segment = segment,
                tier = tier,
                instrumentType = instrumentType,
                config = CapitalBacktestConfig(
                    initialCapital = initialCapital,
                    riskPerTradePct = riskPerTradePct,
                    requireIcebergConfirmation = true
                )
            )
        )
    }

    private fun collectKnownIcebergs(
        candles: List<Candle>,
        byTs: Map<Long, List<ActiveIceberg>>,
        fromIdx: Int,
        toIdx: Int
    ): List<ActiveIceberg> {
        val list = mutableListOf<ActiveIceberg>()
        for (k in fromIdx..toIdx) {
            val ts = candles[k].timestamp.toEpochMilli()
            byTs[ts]?.let { list.addAll(it) }
        }
        return list
    }

    private fun emptyReport(
        symbol: String,
        tier: SignalTier,
        requireGate: Boolean,
        bars: Int,
        capital: Double
    ): CapitalBacktestReport = CapitalBacktestReport(
        symbol = symbol,
        tier = tier,
        requireIcebergConfirmation = requireGate,
        barsAnalyzed = bars,
        initialCapital = capital,
        finalEquity = capital,
        netPnlAmount = 0.0,
        netPnlPct = 0.0,
        maxDrawdownAmount = 0.0,
        maxDrawdownPct = 0.0,
        totalCostsAmount = 0.0,
        tradeCount = 0,
        wins = 0,
        losses = 0,
        skippedByGate = 0,
        winRatePct = 0.0,
        profitFactor = 0.0,
        netR = 0.0,
        avgMaeR = 0.0,
        avgMfeR = 0.0,
        icebergConfirmedCount = 0,
        cvdAlignedCount = 0,
        beTrailedCount = 0,
        earlyInvalidatedCount = 0,
        equityCurve = listOf(capital),
        trades = emptyList(),
        comparison = FootprintReplaySimulator.summarizeComparison(emptyList(), tier),
        source = IcebergDataSource.SYNTHETIC_PROXY
    )
}
