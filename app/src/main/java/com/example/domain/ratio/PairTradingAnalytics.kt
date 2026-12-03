package com.example.domain.ratio

import com.example.domain.model.OrderSide
import com.example.domain.signal.Candle
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** Mean-reversion statistical pair-trading signal derived from live Z-Score thresholds. */
enum class PairTradingSignal(val label: String) {
    LONG_SPREAD("Long Spread (Buy A / Sell B)"),
    SHORT_SPREAD("Short Spread (Sell A / Buy B)"),
    EXIT_MEAN_REVERT("Mean Reverted (Exit Zone)"),
    NEUTRAL("Neutral (No Edge)")
}

/** Single aligned bar on the synthetic ratio (`A / B`) and rolling Z-Score series. */
data class PairRatioPoint(
    val timestampSec: Long,
    val ratio: Double,
    val rollingMean: Double?,
    val zScore: Double?
)

/**
 * Full statistical pair-trading analytics snapshot including correlation, cointegration proxy,
 * AR(1) mean-reversion half-life, live Z-Score, and actionable signal.
 */
data class PairCointegrationResult(
    val symbolA: String,
    val symbolB: String,
    val alignedBarCount: Int,
    val correlation: Double,
    val halfLifeBars: Double?,
    val stationarityScore: Double,
    val isCointegrated: Boolean,
    val currentRatio: Double,
    val rollingMean: Double,
    val rollingStdDev: Double,
    val currentZScore: Double,
    val signal: PairTradingSignal,
    val series: List<PairRatioPoint>
) {
    companion object {
        val EMPTY = PairCointegrationResult(
            symbolA = "",
            symbolB = "",
            alignedBarCount = 0,
            correlation = 0.0,
            halfLifeBars = null,
            stationarityScore = 0.0,
            isCointegrated = false,
            currentRatio = 0.0,
            rollingMean = 0.0,
            rollingStdDev = 0.0,
            currentZScore = 0.0,
            signal = PairTradingSignal.NEUTRAL,
            series = emptyList()
        )
    }
}

/**
 * Dollar-neutral position sizing allocation splitting [totalNotional] equally across both pair legs.
 */
data class DollarNeutralSizing(
    val symbolA: String,
    val symbolB: String,
    val sideA: OrderSide,
    val sideB: OrderSide,
    val totalNotional: BigDecimal,
    val legANotional: BigDecimal,
    val legBNotional: BigDecimal,
    val qtyA: Int,
    val qtyB: Int,
    val priceA: BigDecimal,
    val priceB: BigDecimal
)

/** Combined real-time P&L across both legs of an open statistical pair trade. */
data class PairCombinedPnl(
    val legAPnl: BigDecimal,
    val legBPnl: BigDecimal,
    val netPnl: BigDecimal,
    val returnPercent: Double
)

/**
 * Pure-Kotlin Statistical Pair Trading & Ratio Analytics Engine:
 * - Synthetic Ratio (`Close_A / Close_B`) alignment
 * - Rolling Mean, Rolling StdDev, and Real-Time **Z-Score**
 * - Pearson Correlation, OLS AR(1) **Half-Life of Mean Reversion**, and **Cointegration Proxy**
 * - **Dollar-Neutral Position Sizing** and **Combined Pair P&L Tracking** (`BigDecimal`)
 */
object PairTradingEngine {

    /**
     * Analyzes two OHLCV candle series to compute rolling Z-Score, correlation, AR(1) half-life,
     * cointegration score, and mean-reversion pair-trading signal.
     *
     * @param symbolA Numerator symbol (`A`).
     * @param symbolB Denominator symbol (`B`).
     * @param candlesA Historical candles for symbol A.
     * @param candlesB Historical candles for symbol B.
     * @param lookback Rolling window length for mean/stdDev Z-Score (default 20 bars).
     * @param entryZ Absolute Z-Score threshold for entry signals (default 2.0σ).
     * @param exitZ Absolute Z-Score band indicating mean reversion (default 0.5σ).
     */
    fun analyzePair(
        symbolA: String,
        symbolB: String,
        candlesA: List<Candle>,
        candlesB: List<Candle>,
        lookback: Int = 20,
        entryZ: Double = 2.0,
        exitZ: Double = 0.5
    ): PairCointegrationResult {
        if (candlesA.isEmpty() || candlesB.isEmpty()) return PairCointegrationResult.EMPTY

        // Align by timestamp if overlapping; otherwise align by trailing index length
        val mapB = candlesB.associateBy { it.timestamp.epochSecond }
        val exactAligned = candlesA.mapNotNull { a ->
            val b = mapB[a.timestamp.epochSecond] ?: return@mapNotNull null
            if (b.close > 1e-9 && a.close > 1e-9) Triple(a.timestamp.epochSecond, a.close, b.close) else null
        }
        val aligned = if (exactAligned.size >= 10) {
            exactAligned
        } else {
            val n = minOf(candlesA.size, candlesB.size)
            val tailA = candlesA.takeLast(n)
            val tailB = candlesB.takeLast(n)
            (0 until n).mapNotNull { i ->
                val a = tailA[i]; val b = tailB[i]
                if (a.close > 1e-9 && b.close > 1e-9) Triple(a.timestamp.epochSecond, a.close, b.close) else null
            }
        }
        if (aligned.size < 5) return PairCointegrationResult.EMPTY

        val closesA = aligned.map { it.second }
        val closesB = aligned.map { it.third }
        val ratios = aligned.map { it.second / it.third }
        val win = lookback.coerceIn(5, aligned.size)

        val points = aligned.indices.map { i ->
            val r = ratios[i]
            if (i + 1 < win) {
                PairRatioPoint(aligned[i].first, r, null, null)
            } else {
                val window = ratios.subList(i - win + 1, i + 1)
                val mean = window.average()
                var varSum = 0.0
                for (v in window) {
                    val d = v - mean
                    varSum += d * d
                }
                val std = sqrt(varSum / win)
                val z = if (std > 1e-9) (r - mean) / std else 0.0
                PairRatioPoint(aligned[i].first, r, mean, z)
            }
        }

        val corr = pearsonCorrelation(closesA, closesB)
        val halfLife = estimateHalfLifeBars(ratios)
        // Stationary mean-reverting spread: negative AR(1) slope with finite short half-life & strong correlation
        val halfLifeScore = when {
            halfLife == null -> 0.0
            halfLife in 2.0..40.0 -> 1.0 - (halfLife / 50.0)
            halfLife > 40.0 -> 0.15
            else -> 0.0
        }
        val stationarityScore = ((abs(corr) * 0.55) + (halfLifeScore * 0.45)).coerceIn(0.0, 1.0)
        val isCointegrated = abs(corr) >= 0.60 && halfLife != null && halfLife in 1.5..60.0

        val lastPt = points.last()
        val lastMean = lastPt.rollingMean ?: ratios.average()
        val lastWindow = ratios.takeLast(win)
        val lastStd = sqrt(lastWindow.sumOf { (it - lastMean) * (it - lastMean) } / max(1, lastWindow.size))
        val z = lastPt.zScore ?: 0.0

        val signal = when {
            z <= -entryZ -> PairTradingSignal.LONG_SPREAD
            z >= entryZ -> PairTradingSignal.SHORT_SPREAD
            abs(z) <= exitZ -> PairTradingSignal.EXIT_MEAN_REVERT
            else -> PairTradingSignal.NEUTRAL
        }

        return PairCointegrationResult(
            symbolA = symbolA,
            symbolB = symbolB,
            alignedBarCount = aligned.size,
            correlation = corr,
            halfLifeBars = halfLife,
            stationarityScore = stationarityScore,
            isCointegrated = isCointegrated,
            currentRatio = lastPt.ratio,
            rollingMean = lastMean,
            rollingStdDev = lastStd,
            currentZScore = z,
            signal = signal,
            series = points
        )
    }

    /**
     * Computes Dollar-Neutral position sizing allocating 50% of [totalCapital] to Leg A and
     * 50% to Leg B, rounded down to whole lot multiples.
     */
    fun computeDollarNeutralSizing(
        symbolA: String,
        priceA: BigDecimal,
        symbolB: String,
        priceB: BigDecimal,
        totalCapital: BigDecimal,
        signal: PairTradingSignal,
        lotSizeA: Int = 1,
        lotSizeB: Int = 1
    ): DollarNeutralSizing {
        val safeCapital = totalCapital.max(BigDecimal.ZERO)
        val halfCapital = safeCapital.divide(BigDecimal("2"), 2, RoundingMode.HALF_UP)
        val safeLotA = lotSizeA.coerceAtLeast(1)
        val safeLotB = lotSizeB.coerceAtLeast(1)

        val qtyA = if (priceA > BigDecimal.ZERO) {
            val rawUnits = halfCapital.divide(priceA, 0, RoundingMode.DOWN).toInt()
            (rawUnits / safeLotA) * safeLotA
        } else 0

        val qtyB = if (priceB > BigDecimal.ZERO) {
            val rawUnits = halfCapital.divide(priceB, 0, RoundingMode.DOWN).toInt()
            (rawUnits / safeLotB) * safeLotB
        } else 0

        val sideA = if (signal == PairTradingSignal.SHORT_SPREAD) OrderSide.SELL else OrderSide.BUY
        val sideB = if (sideA == OrderSide.BUY) OrderSide.SELL else OrderSide.BUY

        val notionalA = priceA.multiply(BigDecimal.valueOf(qtyA.toLong())).setScale(2, RoundingMode.HALF_UP)
        val notionalB = priceB.multiply(BigDecimal.valueOf(qtyB.toLong())).setScale(2, RoundingMode.HALF_UP)

        return DollarNeutralSizing(
            symbolA = symbolA,
            symbolB = symbolB,
            sideA = sideA,
            sideB = sideB,
            totalNotional = notionalA.add(notionalB).setScale(2, RoundingMode.HALF_UP),
            legANotional = notionalA,
            legBNotional = notionalB,
            qtyA = qtyA,
            qtyB = qtyB,
            priceA = priceA.setScale(2, RoundingMode.HALF_UP),
            priceB = priceB.setScale(2, RoundingMode.HALF_UP)
        )
    }

    /**
     * Tracks real-time combined P&L across both legs of a pair trade using [BigDecimal].
     */
    fun computeCombinedPnl(
        entryA: BigDecimal,
        currentA: BigDecimal,
        qtyA: Int,
        sideA: OrderSide,
        entryB: BigDecimal,
        currentB: BigDecimal,
        qtyB: Int,
        sideB: OrderSide
    ): PairCombinedPnl {
        val diffA = if (sideA == OrderSide.BUY) currentA.subtract(entryA) else entryA.subtract(currentA)
        val diffB = if (sideB == OrderSide.BUY) currentB.subtract(entryB) else entryB.subtract(currentB)
        val pnlA = diffA.multiply(BigDecimal.valueOf(qtyA.toLong())).setScale(2, RoundingMode.HALF_UP)
        val pnlB = diffB.multiply(BigDecimal.valueOf(qtyB.toLong())).setScale(2, RoundingMode.HALF_UP)
        val net = pnlA.add(pnlB).setScale(2, RoundingMode.HALF_UP)
        val deployed = entryA.multiply(BigDecimal.valueOf(qtyA.toLong()))
            .add(entryB.multiply(BigDecimal.valueOf(qtyB.toLong())))
        val retPct = if (deployed > BigDecimal.ZERO) (net.toDouble() / deployed.toDouble()) * 100.0 else 0.0
        return PairCombinedPnl(legAPnl = pnlA, legBPnl = pnlB, netPnl = net, returnPercent = retPct)
    }

    private fun pearsonCorrelation(x: List<Double>, y: List<Double>): Double {
        val n = minOf(x.size, y.size)
        if (n < 3) return 0.0
        val mx = x.take(n).average()
        val my = y.take(n).average()
        var num = 0.0
        var dx2 = 0.0
        var dy2 = 0.0
        for (i in 0 until n) {
            val dx = x[i] - mx
            val dy = y[i] - my
            num += dx * dy
            dx2 += dx * dx
            dy2 += dy * dy
        }
        val denom = sqrt(dx2 * dy2)
        return if (denom > 1e-12) (num / denom).coerceIn(-1.0, 1.0) else 0.0
    }

    /**
     * Estimates Ornstein-Uhlenbeck mean-reversion half-life (in bars) via OLS regression of
     * `Δr_t = alpha + beta * r_{t-1}`. Returns `null` when series is non-reverting (`beta >= 0`).
     */
    private fun estimateHalfLifeBars(series: List<Double>): Double? {
        if (series.size < 8) return null
        val n = series.size - 1
        var sumX = 0.0
        var sumY = 0.0
        for (i in 0 until n) {
            val x = series[i]
            val y = series[i + 1] - series[i]
            sumX += x
            sumY += y
        }
        val meanX = sumX / n
        val meanY = sumY / n
        var cov = 0.0
        var varX = 0.0
        for (i in 0 until n) {
            val dx = series[i] - meanX
            val dy = (series[i + 1] - series[i]) - meanY
            cov += dx * dy
            varX += dx * dx
        }
        if (varX < 1e-12) return null
        val beta = cov / varX
        if (beta >= -1e-6 || beta <= -1.95) return null
        return (-ln(2.0) / beta).takeIf { it.isFinite() && it > 0.0 }
    }
}
