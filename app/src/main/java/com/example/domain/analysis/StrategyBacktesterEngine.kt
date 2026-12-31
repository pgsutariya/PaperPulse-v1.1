package com.example.domain.analysis

import com.example.domain.engine.MarketClock
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.pattern.OteFibonacciAnalyzer
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalStrategy
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import com.example.domain.signal.evaluators.PullbackSniperAnalyzer
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class BacktestExitReason(val label: String) {
    TARGET_1("Target 1"),
    TARGET_2("Target 2"),
    STOP_LOSS("Stop Loss"),
    RENKO_FLIP("Renko Flip"),
    TIME_EXIT("Horizon Exit")
}

data class BacktestTrade(
    val id: String,
    val strategy: SignalStrategy,
    val direction: SignalDirection,
    val entryIndex: Int,
    val exitIndex: Int,
    val entryTimeMillis: Long,
    val exitTimeMillis: Long,
    val entryPrice: Double,
    val exitPrice: Double,
    val pnlPercent: Double,
    val rMultiple: Double,
    val exitReason: BacktestExitReason,
    val convictionLabel: String
) {
    val isWin: Boolean get() = pnlPercent > 0.0
    val barsHeld: Int get() = (exitIndex - entryIndex).coerceAtLeast(1)
}

data class StrategyBacktestReport(
    val strategyName: String,
    val strategy: SignalStrategy,
    val totalTrades: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val winRatePercent: Double = 0.0,
    val profitFactor: Double = 0.0,
    val netReturnPercent: Double = 0.0,
    val maxDrawdownPercent: Double = 0.0,
    val expectancyPercent: Double = 0.0,
    val avgWinPercent: Double = 0.0,
    val avgLossPercent: Double = 0.0,
    val avgRiskReward: Double = 0.0,
    val equityCurve: List<Double> = listOf(100.0),
    val trades: List<BacktestTrade> = emptyList()
)

data class DailyBacktestSessionSummary(
    val dateKey: String,
    val dateLabel: String,
    val trades: Int,
    val wins: Int,
    val winRatePercent: Double,
    val profitFactor: Double,
    val netReturnPercent: Double
)

data class SlippageSensitivityRow(
    val slippageBps: Int,
    val totalTrades: Int,
    val winRatePercent: Double,
    val profitFactor: Double,
    val netReturnPercent: Double,
    val maxDrawdownPercent: Double
)

data class WalkForwardSplitSummary(
    val inSampleBars: Int = 0,
    val outOfSampleBars: Int = 0,
    val inSampleTrades: Int = 0,
    val inSampleWinRatePercent: Double = 0.0,
    val inSampleProfitFactor: Double = 0.0,
    val inSampleReturnPercent: Double = 0.0,
    val outOfSampleTrades: Int = 0,
    val outOfSampleWinRatePercent: Double = 0.0,
    val outOfSampleProfitFactor: Double = 0.0,
    val outOfSampleReturnPercent: Double = 0.0,
    val stabilityScorePercent: Double = 0.0,
    val verdictLabel: String = "LOW SAMPLE"
)

data class MonteCarloRobustnessSummary(
    val simulations: Int = 500,
    val tradeCount: Int = 0,
    val medianReturnPercent: Double = 0.0,
    val p05ReturnPercent: Double = 0.0,
    val medianMaxDrawdownPercent: Double = 0.0,
    val p95MaxDrawdownPercent: Double = 0.0,
    val worstMaxDrawdownPercent: Double = 0.0,
    val probabilityOfProfitPercent: Double = 0.0
)

data class VrpImpactMetrics(
    val trades: Int = 0,
    val winRatePercent: Double = 0.0,
    val profitFactor: Double = 0.0,
    val netReturnPercent: Double = 0.0,
    val maxDrawdownPercent: Double = 0.0
)

data class VrpBacktestImpactComparison(
    val baseline: VrpImpactMetrics,
    val filtered: VrpImpactMetrics,
    val avoidedLosses: Int,
    val avoidedWins: Int,
    val deltaWinRatePercent: Double,
    val deltaProfitFactor: Double,
    val deltaNetReturnPercent: Double,
    val deltaMaxDrawdownPercent: Double,
    val verdictLabel: String,
    val filterSummary: String
)

data class DualStrategyBacktestSnapshot(
    val symbol: String = "",
    val timeframe: Timeframe = Timeframe.M5,
    val barsAnalyzed: Int = 0,
    val lookbackDays: Int = 5,
    val calibration: StrategyCalibrationConfig = StrategyCalibrationConfig(),
    val renkoReport: StrategyBacktestReport = StrategyBacktestReport(
        strategyName = "AI Renko Supertrend",
        strategy = SignalStrategy.AI_RENKO_SUPERTREND
    ),
    val sniperReport: StrategyBacktestReport = StrategyBacktestReport(
        strategyName = "Pullback Sniper",
        strategy = SignalStrategy.PULLBACK_SNIPER
    ),
    val oteFibReport: StrategyBacktestReport = StrategyBacktestReport(
        strategyName = "OTE Fib 5m (0.618–0.79)",
        strategy = SignalStrategy.OTE_FIB_ENGULFING
    ),
    val combinedTrades: Int = 0,
    val combinedWinRatePercent: Double = 0.0,
    val combinedProfitFactor: Double = 0.0,
    val combinedNetReturnPercent: Double = 0.0,
    val dailySessions: List<DailyBacktestSessionSummary> = emptyList(),
    val slippageSensitivity: List<SlippageSensitivityRow> = emptyList(),
    val walkForward: WalkForwardSplitSummary? = null,
    val monteCarlo: MonteCarloRobustnessSummary? = null,
    val vrpImpact: VrpBacktestImpactComparison? = null
)

/**
 * Walk-forward historical Strategy Backtester for 'AI Renko Supertrend', 'Pullback Sniper', and
 * 'OTE Fib 5m (0.618–0.79) + Engulfing'. Evaluates historical OHLCV bars without look-ahead bias
 * to compute hypothetical win rate, profit factor, net return, max drawdown, equity curve,
 * and simulated trade log.
 */
object StrategyBacktesterEngine {

    private const val MAX_HOLD_BARS_RENKO = 28
    private const val MAX_HOLD_BARS_SNIPER = 20
    private const val MAX_HOLD_BARS_OTE_FIB = 24

    fun run(
        symbol: String,
        timeframe: Timeframe,
        candles: List<Candle>,
        instrumentType: InstrumentType = InstrumentType.STOCK,
        calibration: StrategyCalibrationConfig = StrategyCalibrationConfig(),
        segment: MarketSegment = MarketSegment.NSE,
        vrpConfig: VrpSignalFilterConfig = VrpSignalFilterConfig.DEFAULT
    ): DualStrategyBacktestSnapshot {
        val oteCfg = calibration.oteFibConfig.sanitized()
        if (candles.size < 45) {
            return DualStrategyBacktestSnapshot(
                symbol = symbol,
                timeframe = timeframe,
                barsAnalyzed = candles.size,
                lookbackDays = oteCfg.lookbackDays,
                calibration = calibration
            )
        }

        val renkoTrades = backtestAiRenkoSupertrend(candles, calibration.renkoConfig)
        val sniperTrades = backtestPullbackSniper(candles, instrumentType, calibration.sniperConfig)
        val oteFibTrades = backtestOteFibonacci5m(candles, oteCfg)

        val renkoReport = summarize(
            strategyName = "AI Renko Supertrend",
            strategy = SignalStrategy.AI_RENKO_SUPERTREND,
            trades = renkoTrades
        )
        val sniperReport = summarize(
            strategyName = "Pullback Sniper",
            strategy = SignalStrategy.PULLBACK_SNIPER,
            trades = sniperTrades
        )
        val oteFibReport = summarize(
            strategyName = "OTE Fib 5m (0.618–0.79)",
            strategy = SignalStrategy.OTE_FIB_ENGULFING,
            trades = oteFibTrades
        )

        val allTrades = (renkoTrades + sniperTrades + oteFibTrades).sortedBy { it.entryIndex }
        val combinedWins = allTrades.count { it.isWin }
        val combinedGrossWin = allTrades.filter { it.pnlPercent > 0.0 }.sumOf { it.pnlPercent }
        val combinedGrossLoss = allTrades.filter { it.pnlPercent < 0.0 }.sumOf { abs(it.pnlPercent) }
        val combinedWinRate = if (allTrades.isNotEmpty()) (combinedWins.toDouble() / allTrades.size) * 100.0 else 0.0
        val combinedPf = computeProfitFactor(combinedGrossWin, combinedGrossLoss)
        val combinedNet = allTrades.sumOf { it.pnlPercent }

        val dailySessions = computeDailySessions(allTrades)
        val slippageSensitivity = computeSlippageSensitivity(allTrades)
        val walkForward = computeWalkForwardSplit(
            totalBars = candles.size,
            allTrades = allTrades
        )
        val monteCarlo = computeMonteCarloRobustness(
            trades = allTrades,
            simulations = 500
        )
        val vrpImpact = computeVrpBacktestImpact(
            candles = candles,
            segment = segment,
            timeframe = timeframe,
            allTrades = allTrades,
            config = vrpConfig
        )

        return DualStrategyBacktestSnapshot(
            symbol = symbol,
            timeframe = timeframe,
            barsAnalyzed = candles.size,
            lookbackDays = oteCfg.lookbackDays,
            calibration = calibration,
            renkoReport = renkoReport,
            sniperReport = sniperReport,
            oteFibReport = oteFibReport,
            combinedTrades = allTrades.size,
            combinedWinRatePercent = combinedWinRate,
            combinedProfitFactor = combinedPf,
            combinedNetReturnPercent = combinedNet,
            dailySessions = dailySessions,
            slippageSensitivity = slippageSensitivity,
            walkForward = walkForward,
            monteCarlo = monteCarlo,
            vrpImpact = vrpImpact
        )
    }

    /**
     * Evaluates the exact Before-vs-After impact of applying paper-grade YZ/GK Jump Ratio
     * and 5/20 RV Acceleration gating on each trade's entry bar (zero look-ahead bias).
     */
    fun computeVrpBacktestImpact(
        candles: List<Candle>,
        segment: MarketSegment,
        timeframe: Timeframe = Timeframe.M5,
        allTrades: List<BacktestTrade>,
        config: VrpSignalFilterConfig = VrpSignalFilterConfig.DEFAULT
    ): VrpBacktestImpactComparison? {
        if (allTrades.isEmpty() || candles.size < 25) return null
        val cleanCfg = config.sanitized()
        val continuous = VrpVolatilityEngine.isContinuousMarket(segment)

        val kept = mutableListOf<BacktestTrade>()
        val skipped = mutableListOf<BacktestTrade>()

        for (trade in allTrades) {
            val endBar = trade.entryIndex.coerceIn(0, candles.lastIndex)
            if (endBar < 12) {
                kept.add(trade)
                continue
            }
            val startBar = (endBar - 24).coerceAtLeast(0)
            val slice = candles.subList(startBar, endBar + 1)
            val vol = VrpVolatilityEngine.computeMultiEstimator(
                symbol = "",
                segment = segment,
                timeframe = timeframe,
                candles = slice,
                window = min(20, slice.size - 1),
                maxSeriesPoints = 2
            )
            val highGap = !continuous && cleanCfg.blockHighGapOvernight &&
                (vol.jumpRatio >= cleanCfg.maxJumpRatio || vol.gapSharePct >= 38.0)
            val severeContraction = vol.rvAccelRatio < (cleanCfg.minRvAccelRatio - 0.12).coerceAtLeast(0.75)

            if (highGap || severeContraction) {
                skipped.add(trade)
            } else {
                kept.add(trade)
            }
        }

        val baseline = buildVrpMetrics(allTrades)
        val filtered = buildVrpMetrics(kept)
        val avoidedLosses = skipped.count { !it.isWin }
        val avoidedWins = skipped.count { it.isWin }

        val deltaWr = filtered.winRatePercent - baseline.winRatePercent
        val deltaPf = filtered.profitFactor - baseline.profitFactor
        val deltaRet = filtered.netReturnPercent - baseline.netReturnPercent
        val deltaDd = filtered.maxDrawdownPercent - baseline.maxDrawdownPercent

        val verdict = when {
            kept.size < (allTrades.size * 0.25).coerceAtLeast(2.0) -> "OVER-FILTERED"
            skipped.isEmpty() -> "NO TRADES BLOCKED"
            deltaPf >= 0.10 && deltaRet >= -0.25 -> "IMPROVES EDGE"
            deltaDd <= -0.50 -> "REDUCES DRAWDOWN"
            deltaWr >= 2.0 && deltaRet >= -0.50 -> "HIGHER WIN RATE"
            else -> "MIXED / REVIEW"
        }

        val summary = if (continuous) {
            "24/7 RV gate: accel ≥ ${String.format(Locale.US, "%.2f", (cleanCfg.minRvAccelRatio - 0.12).coerceAtLeast(0.75))}x"
        } else {
            "YZ/GK ≤ ${String.format(Locale.US, "%.2f", cleanCfg.maxJumpRatio)}x · gap < 38% · accel gate"
        }

        return VrpBacktestImpactComparison(
            baseline = baseline,
            filtered = filtered,
            avoidedLosses = avoidedLosses,
            avoidedWins = avoidedWins,
            deltaWinRatePercent = deltaWr,
            deltaProfitFactor = deltaPf,
            deltaNetReturnPercent = deltaRet,
            deltaMaxDrawdownPercent = deltaDd,
            verdictLabel = verdict,
            filterSummary = summary
        )
    }

    private fun buildVrpMetrics(trades: List<BacktestTrade>): VrpImpactMetrics {
        if (trades.isEmpty()) return VrpImpactMetrics()
        val wins = trades.count { it.isWin }
        val grossWin = trades.filter { it.pnlPercent > 0.0 }.sumOf { it.pnlPercent }
        val grossLoss = trades.filter { it.pnlPercent < 0.0 }.sumOf { abs(it.pnlPercent) }
        var eq = 100.0
        var peak = 100.0
        var maxDd = 0.0
        for (t in trades) {
            eq *= (1.0 + (t.pnlPercent / 100.0)).coerceAtLeast(0.05)
            if (eq > peak) peak = eq
            val dd = if (peak > 0.0) ((peak - eq) / peak) * 100.0 else 0.0
            if (dd > maxDd) maxDd = dd
        }
        return VrpImpactMetrics(
            trades = trades.size,
            winRatePercent = (wins * 100.0) / trades.size,
            profitFactor = computeProfitFactor(grossWin, grossLoss),
            netReturnPercent = eq - 100.0,
            maxDrawdownPercent = maxDd
        )
    }

    private val sessionDayFmt = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)

    private fun computeDailySessions(trades: List<BacktestTrade>): List<DailyBacktestSessionSummary> {
        if (trades.isEmpty()) return emptyList()
        return trades
            .groupBy { t ->
                Instant.ofEpochMilli(t.exitTimeMillis).atZone(MarketClock.IST_ZONE).toLocalDate()
            }
            .toSortedMap()
            .entries
            .map { (date, list) ->
                val wins = list.count { it.pnlPercent > 0.0 }
                val winRate = (wins * 100.0) / list.size
                val grossWin = list.filter { it.pnlPercent > 0.0 }.sumOf { it.pnlPercent }
                val grossLoss = list.filter { it.pnlPercent < 0.0 }.sumOf { abs(it.pnlPercent) }
                val pf = computeProfitFactor(grossWin, grossLoss)
                val net = list.sumOf { it.pnlPercent }
                DailyBacktestSessionSummary(
                    dateKey = date.toString(),
                    dateLabel = date.format(sessionDayFmt),
                    trades = list.size,
                    wins = wins,
                    winRatePercent = winRate,
                    profitFactor = pf,
                    netReturnPercent = net
                )
            }
            .reversed()
    }

    private fun computeSlippageSensitivity(trades: List<BacktestTrade>): List<SlippageSensitivityRow> {
        if (trades.isEmpty()) return emptyList()
        val bpsGrid = listOf(0, 5, 15, 30)
        return bpsGrid.map { bps ->
            // Round-trip cost for 2 legs (entry + exit) in percentage points
            val roundTripDragPct = (bps * 2.0) / 100.0
            var wins = 0
            var grossWin = 0.0
            var grossLoss = 0.0
            var eq = 100.0
            var peak = 100.0
            var maxDd = 0.0
            trades.forEach { t ->
                val adjPnl = t.pnlPercent - roundTripDragPct
                if (adjPnl > 0.0) {
                    wins++
                    grossWin += adjPnl
                } else {
                    grossLoss += abs(adjPnl)
                }
                eq *= (1.0 + (adjPnl / 100.0)).coerceAtLeast(0.05)
                if (eq > peak) peak = eq
                val dd = if (peak > 0.0) ((peak - eq) / peak) * 100.0 else 0.0
                if (dd > maxDd) maxDd = dd
            }
            SlippageSensitivityRow(
                slippageBps = bps,
                totalTrades = trades.size,
                winRatePercent = (wins * 100.0) / trades.size,
                profitFactor = computeProfitFactor(grossWin, grossLoss),
                netReturnPercent = eq - 100.0,
                maxDrawdownPercent = maxDd
            )
        }
    }

    /**
     * Splits chronological trades into 70% In-Sample (IS) and 30% Out-of-Sample (OOS)
     * bar buckets to detect overfitting / regime decay.
     */
    fun computeWalkForwardSplit(
        totalBars: Int,
        allTrades: List<BacktestTrade>
    ): WalkForwardSplitSummary {
        if (totalBars < 10) {
            return WalkForwardSplitSummary(inSampleBars = totalBars, outOfSampleBars = 0)
        }
        val splitBar = (totalBars * 0.70).toInt().coerceIn(1, totalBars - 1)
        val isTrades = allTrades.filter { it.entryIndex < splitBar }
        val oosTrades = allTrades.filter { it.entryIndex >= splitBar }

        fun calcStats(slice: List<BacktestTrade>): Triple<Double, Double, Double> {
            if (slice.isEmpty()) return Triple(0.0, 0.0, 0.0)
            val wins = slice.count { it.pnlPercent > 0.0 }
            val winRate = (wins * 100.0) / slice.size
            val grossWin = slice.filter { it.pnlPercent > 0.0 }.sumOf { it.pnlPercent }
            val grossLoss = slice.filter { it.pnlPercent < 0.0 }.sumOf { abs(it.pnlPercent) }
            val pf = computeProfitFactor(grossWin, grossLoss)
            var eq = 100.0
            slice.forEach { t -> eq *= (1.0 + (t.pnlPercent / 100.0)).coerceAtLeast(0.05) }
            return Triple(winRate, pf, eq - 100.0)
        }

        val (isWr, isPf, isRet) = calcStats(isTrades)
        val (oosWr, oosPf, oosRet) = calcStats(oosTrades)

        val stability = when {
            oosTrades.size < 2 || isTrades.isEmpty() -> 0.0
            isWr > 0.0 -> ((oosWr / isWr) * 100.0).coerceIn(0.0, 125.0)
            else -> 0.0
        }

        val verdict = when {
            oosTrades.size < 2 -> "LOW OOS SAMPLE"
            oosRet > 0.0 && oosPf >= 1.15 -> "ROBUST"
            oosRet >= -1.0 && oosPf >= 0.90 -> "MODERATE"
            else -> "OVERFIT RISK"
        }

        return WalkForwardSplitSummary(
            inSampleBars = splitBar,
            outOfSampleBars = totalBars - splitBar,
            inSampleTrades = isTrades.size,
            inSampleWinRatePercent = isWr,
            inSampleProfitFactor = isPf,
            inSampleReturnPercent = isRet,
            outOfSampleTrades = oosTrades.size,
            outOfSampleWinRatePercent = oosWr,
            outOfSampleProfitFactor = oosPf,
            outOfSampleReturnPercent = oosRet,
            stabilityScorePercent = stability,
            verdictLabel = verdict
        )
    }

    /**
     * Deterministic bootstrap Monte Carlo simulation over trade returns to estimate
     * median vs 95th-percentile tail max drawdown and probability of positive net return.
     */
    fun computeMonteCarloRobustness(
        trades: List<BacktestTrade>,
        simulations: Int = 500,
        seed: Long = 42_026L
    ): MonteCarloRobustnessSummary? {
        if (trades.size < 3 || simulations <= 0) return null
        val returns = trades.map { it.pnlPercent }
        val rng = kotlin.random.Random(seed)
        val n = returns.size
        val finalReturns = DoubleArray(simulations)
        val maxDrawdowns = DoubleArray(simulations)
        var profitableRuns = 0

        for (sim in 0 until simulations) {
            var eq = 100.0
            var peak = 100.0
            var maxDd = 0.0
            for (step in 0 until n) {
                val r = returns[rng.nextInt(n)]
                eq *= (1.0 + (r / 100.0)).coerceAtLeast(0.05)
                if (eq > peak) peak = eq
                val dd = if (peak > 0.0) ((peak - eq) / peak) * 100.0 else 0.0
                if (dd > maxDd) maxDd = dd
            }
            val netRet = eq - 100.0
            finalReturns[sim] = netRet
            maxDrawdowns[sim] = maxDd
            if (netRet > 0.0) profitableRuns++
        }

        finalReturns.sort()
        maxDrawdowns.sort()

        fun percentile(sorted: DoubleArray, p: Double): Double {
            if (sorted.isEmpty()) return 0.0
            val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.lastIndex)
            return sorted[idx]
        }

        return MonteCarloRobustnessSummary(
            simulations = simulations,
            tradeCount = n,
            medianReturnPercent = percentile(finalReturns, 0.50),
            p05ReturnPercent = percentile(finalReturns, 0.05),
            medianMaxDrawdownPercent = percentile(maxDrawdowns, 0.50),
            p95MaxDrawdownPercent = percentile(maxDrawdowns, 0.95),
            worstMaxDrawdownPercent = maxDrawdowns.last(),
            probabilityOfProfitPercent = (profitableRuns * 100.0) / simulations
        )
    }

    private fun backtestAiRenkoSupertrend(
        candles: List<Candle>,
        config: AiRenkoConfig
    ): List<BacktestTrade> {
        val closes = candles.map { it.close }
        val ema21 = TechnicalIndicators.ema(closes, 21)
        val ema50 = TechnicalIndicators.ema(closes, 50)
        val snap = AiRenkoSupertrendEngine.compute(candles, ema21, ema50, config)
        if (snap.signals.isEmpty()) return emptyList()

        // Prefer non-chop-filtered flips; if strict filter yields zero trades, include all flips so user sees sensitivity impact
        val usableSignals = snap.signals.filter { it.conviction != RenkoConviction.CHOP_FILTERED }
            .ifEmpty { snap.signals }

        val trades = mutableListOf<BacktestTrade>()
        var nextAllowedIndex = 0
        val signalByIndex = snap.signals.associateBy { it.index }

        for (sig in usableSignals) {
            val entryIdx = sig.index
            if (entryIdx < nextAllowedIndex || entryIdx >= candles.lastIndex) continue

            val isLong = sig.isBullish
            val entryPrice = sig.price.coerceAtLeast(1e-6)
            val rawRisk = if (isLong) entryPrice - sig.trailLevel else sig.trailLevel - entryPrice
            val minRisk = (entryPrice * 0.0018).coerceAtLeast(sig.brickSize * 0.8)
            val maxRisk = entryPrice * 0.06
            val risk = rawRisk.takeIf { it in minRisk..maxRisk }
                ?: (sig.brickSize * 1.8).coerceIn(minRisk, maxRisk)

            val sl = if (isLong) entryPrice - risk else entryPrice + risk
            val target1 = if (isLong) entryPrice + risk * 2.0 else entryPrice - risk * 2.0

            val maxExit = min(candles.lastIndex, entryIdx + MAX_HOLD_BARS_RENKO)
            var exitIdx = maxExit
            var exitPrice = candles[maxExit].close
            var exitReason = BacktestExitReason.TIME_EXIT

            for (j in (entryIdx + 1)..maxExit) {
                val bar = candles[j]
                val hitSl = if (isLong) bar.low <= sl else bar.high >= sl
                val hitT1 = if (isLong) bar.high >= target1 else bar.low <= target1
                val oppositeFlip = signalByIndex[j]?.let { it.isBullish != isLong } == true

                when {
                    hitSl -> {
                        exitIdx = j
                        exitPrice = sl
                        exitReason = BacktestExitReason.STOP_LOSS
                        break
                    }
                    hitT1 -> {
                        exitIdx = j
                        exitPrice = target1
                        exitReason = BacktestExitReason.TARGET_1
                        break
                    }
                    oppositeFlip -> {
                        exitIdx = j
                        exitPrice = bar.close
                        exitReason = BacktestExitReason.RENKO_FLIP
                        break
                    }
                }
            }

            val pnlPct = if (isLong) {
                ((exitPrice - entryPrice) / entryPrice) * 100.0
            } else {
                ((entryPrice - exitPrice) / entryPrice) * 100.0
            }
            val rMult = if (risk > 1e-9) {
                (if (isLong) exitPrice - entryPrice else entryPrice - exitPrice) / risk
            } else 0.0

            trades += BacktestTrade(
                id = "bt_renko_${entryIdx}_$exitIdx",
                strategy = SignalStrategy.AI_RENKO_SUPERTREND,
                direction = if (isLong) SignalDirection.LONG else SignalDirection.SHORT,
                entryIndex = entryIdx,
                exitIndex = exitIdx,
                entryTimeMillis = candles[entryIdx].timestamp.toEpochMilli(),
                exitTimeMillis = candles[exitIdx].timestamp.toEpochMilli(),
                entryPrice = entryPrice,
                exitPrice = exitPrice,
                pnlPercent = pnlPct,
                rMultiple = rMult,
                exitReason = exitReason,
                convictionLabel = sig.conviction.label
            )
            nextAllowedIndex = exitIdx + 1
        }
        return trades
    }

    private fun backtestPullbackSniper(
        candles: List<Candle>,
        instrumentType: InstrumentType,
        config: PullbackSniperConfig
    ): List<BacktestTrade> {
        if (candles.size < 56) return emptyList()

        val trades = mutableListOf<BacktestTrade>()
        var i = 54
        while (i < candles.lastIndex - 1) {
            val windowStart = max(0, i - 79) // 80-bar rolling context for VWAP + EMA50 + Fib
            val slice = candles.subList(windowStart, i + 1)
            val assessment = PullbackSniperAnalyzer.analyze(
                candles = slice,
                instrumentType = instrumentType,
                minConfidenceScore = config.minConfidenceScore,
                bandToleranceMultiplier = config.bandToleranceMultiplier
            )
            if (assessment == null) {
                i++
                continue
            }

            val isLong = assessment.direction == SignalDirection.LONG
            val entryPrice = assessment.entry.coerceAtLeast(1e-6)
            val sl = assessment.stopLoss
            val target1 = assessment.target1
            val risk = abs(entryPrice - sl).coerceAtLeast(entryPrice * 0.001)

            val maxExit = min(candles.lastIndex, i + MAX_HOLD_BARS_SNIPER)
            var exitIdx = maxExit
            var exitPrice = candles[maxExit].close
            var exitReason = BacktestExitReason.TIME_EXIT

            for (j in (i + 1)..maxExit) {
                val bar = candles[j]
                val hitSl = if (isLong) bar.low <= sl else bar.high >= sl
                val hitT1 = if (isLong) bar.high >= target1 else bar.low <= target1
                when {
                    hitSl -> {
                        exitIdx = j
                        exitPrice = sl
                        exitReason = BacktestExitReason.STOP_LOSS
                        break
                    }
                    hitT1 -> {
                        exitIdx = j
                        exitPrice = target1
                        exitReason = BacktestExitReason.TARGET_1
                        break
                    }
                }
            }

            val pnlPct = if (isLong) {
                ((exitPrice - entryPrice) / entryPrice) * 100.0
            } else {
                ((entryPrice - exitPrice) / entryPrice) * 100.0
            }
            val rMult = (if (isLong) exitPrice - entryPrice else entryPrice - exitPrice) / risk

            trades += BacktestTrade(
                id = "bt_sniper_${i}_$exitIdx",
                strategy = SignalStrategy.PULLBACK_SNIPER,
                direction = assessment.direction,
                entryIndex = i,
                exitIndex = exitIdx,
                entryTimeMillis = candles[i].timestamp.toEpochMilli(),
                exitTimeMillis = candles[exitIdx].timestamp.toEpochMilli(),
                entryPrice = entryPrice,
                exitPrice = exitPrice,
                pnlPercent = pnlPct,
                rMultiple = rMult,
                exitReason = exitReason,
                convictionLabel = "Conf ${assessment.confidenceScore}/100 • ${assessment.zoneType.label}"
            )
            // Advance past trade exit + 1 bar cooldown
            i = exitIdx + 2
        }
        return trades
    }

    private fun backtestOteFibonacci5m(
        candles: List<Candle>,
        oteConfig: OteFibConfig = OteFibConfig()
    ): List<BacktestTrade> {
        if (candles.size < 58) return emptyList()
        val closes = candles.map { it.close }
        val ema21 = TechnicalIndicators.ema(closes, 21)
        val ema50 = TechnicalIndicators.ema(closes, 50)
        val atr14 = TechnicalIndicators.atr(candles, 14)

        val trades = mutableListOf<BacktestTrade>()
        var i = 55
        while (i < candles.lastIndex - 1) {
            val eval = OteFibonacciAnalyzer.evaluateAtLastBar(
                candles = candles.subList(0, i + 1),
                ema21Series = ema21.subList(0, i + 1),
                ema50Series = ema50.subList(0, i + 1),
                atr14Series = atr14.subList(0, i + 1),
                config = oteConfig
            )
            if (eval == null) {
                i++
                continue
            }

            val isLong = eval.side == TradeSide.LONG
            val entryPrice = eval.entryPrice.coerceAtLeast(1e-6)
            val sl = eval.stopLoss
            val target1 = eval.target1
            val risk = eval.riskDistance.coerceAtLeast(entryPrice * 0.0005)

            val maxExit = min(candles.lastIndex, i + MAX_HOLD_BARS_OTE_FIB)
            var exitIdx = maxExit
            var exitPrice = candles[maxExit].close
            var exitReason = BacktestExitReason.TIME_EXIT

            for (j in (i + 1)..maxExit) {
                val bar = candles[j]
                val hitSl = if (isLong) bar.low <= sl else bar.high >= sl
                val hitT1 = if (isLong) bar.high >= target1 else bar.low <= target1
                when {
                    hitSl -> {
                        exitIdx = j
                        exitPrice = sl
                        exitReason = BacktestExitReason.STOP_LOSS
                        break
                    }
                    hitT1 -> {
                        exitIdx = j
                        exitPrice = target1
                        exitReason = BacktestExitReason.TARGET_1
                        break
                    }
                }
            }

            val pnlPct = if (isLong) {
                ((exitPrice - entryPrice) / entryPrice) * 100.0
            } else {
                ((entryPrice - exitPrice) / entryPrice) * 100.0
            }
            val rMult = (if (isLong) exitPrice - entryPrice else entryPrice - exitPrice) / risk
            val sweetLabel = if (eval.touchedSweetSpot705) "0.705 OTE" else "0.618–0.79 OTE"

            trades += BacktestTrade(
                id = "bt_ote_${i}_$exitIdx",
                strategy = SignalStrategy.OTE_FIB_ENGULFING,
                direction = if (isLong) SignalDirection.LONG else SignalDirection.SHORT,
                entryIndex = i,
                exitIndex = exitIdx,
                entryTimeMillis = candles[i].timestamp.toEpochMilli(),
                exitTimeMillis = candles[exitIdx].timestamp.toEpochMilli(),
                entryPrice = entryPrice,
                exitPrice = exitPrice,
                pnlPercent = pnlPct,
                rMultiple = rMult,
                exitReason = exitReason,
                convictionLabel = "Conf ${eval.confidenceScore}/100 • $sweetLabel • 1:${String.format(java.util.Locale.US, "%.1f", oteConfig.riskRewardRatio)}R"
            )
            i = exitIdx + 2
        }
        return trades
    }

    private fun summarize(
        strategyName: String,
        strategy: SignalStrategy,
        trades: List<BacktestTrade>
    ): StrategyBacktestReport {
        if (trades.isEmpty()) {
            return StrategyBacktestReport(
                strategyName = strategyName,
                strategy = strategy
            )
        }
        val winList = trades.filter { it.pnlPercent > 0.0 }
        val lossList = trades.filter { it.pnlPercent <= 0.0 }
        val wins = winList.size
        val losses = lossList.size
        val winRate = (wins.toDouble() / trades.size) * 100.0
        val grossWin = winList.sumOf { it.pnlPercent }
        val grossLoss = lossList.sumOf { abs(it.pnlPercent) }
        val pf = computeProfitFactor(grossWin, grossLoss)

        val avgWin = if (winList.isNotEmpty()) grossWin / winList.size else 0.0
        val avgLoss = if (lossList.isNotEmpty()) grossLoss / lossList.size else 0.0
        val expectancy = trades.map { it.pnlPercent }.average()
        val avgRr = if (avgLoss > 1e-6) (avgWin / avgLoss).coerceIn(0.0, 9.99) else if (avgWin > 0.0) 3.0 else 0.0

        // Compounded equity curve starting at 100.0
        val equity = ArrayList<Double>(trades.size + 1)
        var eq = 100.0
        var peak = 100.0
        var maxDd = 0.0
        equity.add(eq)
        for (t in trades) {
            eq *= (1.0 + (t.pnlPercent / 100.0)).coerceAtLeast(0.05)
            equity.add(eq)
            if (eq > peak) peak = eq
            val dd = if (peak > 0.0) ((peak - eq) / peak) * 100.0 else 0.0
            if (dd > maxDd) maxDd = dd
        }
        val netReturn = eq - 100.0

        return StrategyBacktestReport(
            strategyName = strategyName,
            strategy = strategy,
            totalTrades = trades.size,
            wins = wins,
            losses = losses,
            winRatePercent = winRate,
            profitFactor = pf,
            netReturnPercent = netReturn,
            maxDrawdownPercent = maxDd,
            expectancyPercent = expectancy,
            avgWinPercent = avgWin,
            avgLossPercent = avgLoss,
            avgRiskReward = avgRr,
            equityCurve = equity,
            trades = trades.reversed() // newest first for ledger
        )
    }

    private fun computeProfitFactor(grossWin: Double, grossLoss: Double): Double {
        return when {
            grossWin <= 0.0 -> 0.0
            grossLoss <= 1e-6 -> 9.99 // All winning trades — cap display cleanly at 9.99
            else -> (grossWin / grossLoss).coerceIn(0.0, 9.99)
        }
    }
}
