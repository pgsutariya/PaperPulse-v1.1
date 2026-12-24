package com.example.domain.analysis

import com.example.domain.signal.Candle
import kotlin.math.abs
import kotlin.math.max

enum class VwapBacktestOutcome {
    WIN_T1,
    WIN_T2,
    LOSS_SL,
    OPEN_MTM
}

data class VwapBacktestTrade(
    val signalIndex: Int,
    val exitIndex: Int,
    val kind: VwapSignalKind,
    val entryPrice: Double,
    val exitPrice: Double,
    val rMultiple: Double,
    val outcome: VwapBacktestOutcome
)

data class VwapStrategyBucketStats(
    val totalTrades: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val winRatePct: Double = 0.0,
    val netR: Double = 0.0
)

/**
 * Aggregated performance scorecard produced by [VwapBacktestEngine.evaluate].
 */
data class VwapBacktestReport(
    val totalTrades: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val winRatePct: Double = 0.0,
    val profitFactor: Double = 0.0,
    val netR: Double = 0.0,
    val avgWinR: Double = 0.0,
    val avgLossR: Double = 0.0,
    val maxDrawdownR: Double = 0.0,
    val pullbackStats: VwapStrategyBucketStats = VwapStrategyBucketStats(),
    val rejectionStats: VwapStrategyBucketStats = VwapStrategyBucketStats(),
    val trades: List<VwapBacktestTrade> = emptyList()
) {
    val hasTrades: Boolean get() = totalTrades > 0
}

/**
 * Zero-lookahead bar-by-bar simulator for VWAP Bands Pro signals (`±1 SD` pullbacks and
 * `±2 SD / ±3 SD` rejections).
 *
 * - Entry is assumed at signal candle close (`sig.price`).
 * - Simulation starts strictly on `sig.index + 1` (zero lookahead).
 * - If both Stop-Loss and Target are touched inside the same future candle, Stop-Loss is
 *   conservatively assumed to trigger first.
 * - Unresolved signals at the end of the series are marked to market at the final close.
 */
object VwapBacktestEngine {

    fun evaluate(
        candles: List<Candle>,
        signals: List<VwapSignalMarker>,
        maxHoldBars: Int = 48
    ): VwapBacktestReport {
        if (candles.isEmpty() || signals.isEmpty()) return VwapBacktestReport()

        val sortedSignals = signals.sortedBy { it.index }
        val trades = mutableListOf<VwapBacktestTrade>()
        var lastExitIdx = -1

        for (sig in sortedSignals) {
            if (sig.index !in candles.indices) continue
            // Avoid overlapping duplicate trades while prior position is still open
            if (sig.index <= lastExitIdx) continue

            val risk = abs(sig.price - sig.stopLoss)
            if (!risk.isFinite() || risk <= 0.0) continue

            val startIdx = sig.index + 1
            if (startIdx > candles.lastIndex) continue
            val endIdx = minOf(candles.lastIndex, sig.index + maxHoldBars.coerceAtLeast(1))

            val isLong = sig.kind.isLong
            var outcome = VwapBacktestOutcome.OPEN_MTM
            var exitPrice = candles[endIdx].close
            var exitIdx = endIdx

            for (i in startIdx..endIdx) {
                val bar = candles[i]
                val hitSl = if (isLong) bar.low <= sig.stopLoss else bar.high >= sig.stopLoss
                val hitT1 = if (isLong) bar.high >= sig.target1 else bar.low <= sig.target1
                val hitT2 = if (isLong) bar.high >= sig.target2 else bar.low <= sig.target2

                if (hitSl) {
                    // Conservative SL-first resolution when both SL and TP hit in the same candle
                    outcome = VwapBacktestOutcome.LOSS_SL
                    exitPrice = sig.stopLoss
                    exitIdx = i
                    break
                }
                if (hitT2) {
                    // Video rule: scale 50% at T1 and let remaining 50% runner exit at T2
                    outcome = VwapBacktestOutcome.WIN_T2
                    exitPrice = 0.5 * sig.target1 + 0.5 * sig.target2
                    exitIdx = i
                    break
                }
                if (hitT1) {
                    outcome = VwapBacktestOutcome.WIN_T1
                    exitPrice = sig.target1
                    exitIdx = i
                    break
                }
            }

            val rawPnl = if (isLong) exitPrice - sig.price else sig.price - exitPrice
            val rMult = rawPnl / risk
            trades.add(
                VwapBacktestTrade(
                    signalIndex = sig.index,
                    exitIndex = exitIdx,
                    kind = sig.kind,
                    entryPrice = sig.price,
                    exitPrice = exitPrice,
                    rMultiple = rMult,
                    outcome = outcome
                )
            )
            lastExitIdx = exitIdx
        }

        if (trades.isEmpty()) return VwapBacktestReport()

        val wins = trades.filter { it.rMultiple > 0.0 }
        val losses = trades.filter { it.rMultiple <= 0.0 }
        val grossWinR = wins.sumOf { it.rMultiple }
        val grossLossR = losses.sumOf { abs(it.rMultiple) }
        val netR = trades.sumOf { it.rMultiple }
        val pf = when {
            grossLossR > 1e-9 -> grossWinR / grossLossR
            grossWinR > 0.0 -> 9.99
            else -> 0.0
        }

        var equity = 0.0
        var peak = 0.0
        var maxDd = 0.0
        for (t in trades) {
            equity += t.rMultiple
            if (equity > peak) peak = equity
            maxDd = max(maxDd, peak - equity)
        }

        fun bucket(predicate: (VwapSignalKind) -> Boolean): VwapStrategyBucketStats {
            val sub = trades.filter { predicate(it.kind) }
            if (sub.isEmpty()) return VwapStrategyBucketStats()
            val w = sub.count { it.rMultiple > 0.0 }
            val l = sub.size - w
            return VwapStrategyBucketStats(
                totalTrades = sub.size,
                wins = w,
                losses = l,
                winRatePct = (w.toDouble() / sub.size.toDouble()) * 100.0,
                netR = sub.sumOf { it.rMultiple }
            )
        }

        return VwapBacktestReport(
            totalTrades = trades.size,
            wins = wins.size,
            losses = losses.size,
            winRatePct = (wins.size.toDouble() / trades.size.toDouble()) * 100.0,
            profitFactor = pf.coerceAtMost(99.99),
            netR = netR,
            avgWinR = if (wins.isNotEmpty()) grossWinR / wins.size else 0.0,
            avgLossR = if (losses.isNotEmpty()) -grossLossR / losses.size else 0.0,
            maxDrawdownR = maxDd,
            pullbackStats = bucket { it == VwapSignalKind.PULLBACK_BUY || it == VwapSignalKind.PULLBACK_SELL },
            rejectionStats = bucket { it == VwapSignalKind.FADE_LONG || it == VwapSignalKind.FADE_SHORT },
            trades = trades
        )
    }
}
