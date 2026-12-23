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
 * Results of the **Engle & Granger (1987) two-step cointegration test**, **ECM**, and **Dynamic ADL(1,1)**
 * model evaluated on log prices (`y_t = ln(A)`, `x_t = ln(B)`).
 */
data class EngleGrangerResult(
    val sampleSize: Int,
    /** Static OLS long-run intercept (`δ0` in `y_t = δ0 + δ1 * x_t + u_t`). */
    val intercept: Double,
    /** Static OLS long-run hedge ratio / elasticity (`δ1`). */
    val hedgeRatio: Double,
    /** ADF test statistic on static residuals `u_t`. */
    val adfTStat: Double,
    /** MacKinnon (1991) finite-sample 1%, 5%, and 10% critical values (`n = 2`, constant included). */
    val critical1Pct: Double,
    val critical5Pct: Double,
    val critical10Pct: Double,
    /** True when `adfTStat < critical5Pct` (rejects unit root in residuals at 5%). */
    val isStationary5Pct: Boolean,
    val isStationary10Pct: Boolean,
    /** Error-Correction Model adjustment speed `α` (`Δy_t = φ0 + φ1 Δy_{t-1} + θ1 Δx_{t-1} + α û_{t-1} + ε_t`). Must be negative. */
    val ecmAlpha: Double,
    val ecmAlphaTStat: Double,
    val ecmAlphaNegative: Boolean,
    /** Dynamic ADL(1,1) long-run hedge ratio `(β0 + β1) / (1 - γ)` reducing small-sample OLS bias. */
    val adlLongRunHedgeRatio: Double?,
    val adlGamma: Double?,
    /** Current disequilibrium residual `û_t = y_t - δ0 - δ1 * x_t`. */
    val latestResidual: Double,
    /** Z-Score of the current disequilibrium residual relative to its full-sample std dev. */
    val residualZScore: Double,
    /** True when raw correlation looks strong (`|r| >= 0.60`) yet residuals fail stationarity / ECM — classic spurious regression trap. */
    val isSpuriousRisk: Boolean,
    /** Plain-English verdict string for UI display. */
    val verdict: String
)

/**
 * Full statistical pair-trading analytics snapshot including correlation, true Engle-Granger
 * cointegration (`ADF + MacKinnon 1991 + ECM + ADL(1,1)`), AR(1) mean-reversion half-life,
 * live Z-Score, and actionable signal.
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
    val series: List<PairRatioPoint>,
    val engleGranger: EngleGrangerResult? = null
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
            series = emptyList(),
            engleGranger = null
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
 * - **Engle & Granger (1987) two-step Cointegration**:
 *   1. Static OLS long-run regression on log prices (`y_t = δ0 + δ1 * x_t + u_t`)
 *   2. ADF unit-root test on residuals vs **MacKinnon (1991)** finite-sample critical values (`n=2`)
 *   3. **Error Correction Model (ECM)** verifying negative adjustment coefficient `α < 0`
 *   4. **Dynamic ADL(1,1)** long-run elasticity reducing small-sample bias
 * - Spurious-regression warning when raw correlation is high yet residuals fail stationarity
 * - **Dollar-Neutral Position Sizing** and **Combined Pair P&L Tracking** (`BigDecimal`)
 */
object PairTradingEngine {

    /**
     * Analyzes two OHLCV candle series to compute rolling Z-Score, correlation, AR(1) half-life,
     * Engle-Granger cointegration diagnostics (ADF + ECM + ADL), and mean-reversion signal.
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
        val eg = runEngleGrangerTest(closesA.map { ln(it) }, closesB.map { ln(it) }, corr)
        val residualSeries = eg?.let { res ->
            closesA.indices.map { i -> ln(closesA[i]) - res.intercept - res.hedgeRatio * ln(closesB[i]) }
        }
        val halfLife = estimateHalfLifeBars(residualSeries ?: ratios)

        val halfLifeScore = when {
            halfLife == null -> 0.0
            halfLife in 2.0..40.0 -> 1.0 - (halfLife / 50.0)
            halfLife > 40.0 -> 0.15
            else -> 0.0
        }
        val isCointegrated = if (eg != null && eg.sampleSize >= 25) {
            eg.isStationary5Pct && eg.ecmAlphaNegative
        } else {
            abs(corr) >= 0.60 && halfLife != null && halfLife in 1.5..60.0
        }
        val stationarityScore = if (eg != null) {
            val adfStrength = ((-eg.adfTStat) / (-eg.critical1Pct)).coerceIn(0.0, 1.0)
            val ecmBonus = if (eg.ecmAlphaNegative) 0.25 else 0.0
            ((adfStrength * 0.55) + (halfLifeScore * 0.20) + ecmBonus).coerceIn(0.0, 1.0)
        } else {
            ((abs(corr) * 0.55) + (halfLifeScore * 0.45)).coerceIn(0.0, 1.0)
        }

        val lastPt = points.last()
        val lastMean = lastPt.rollingMean ?: ratios.average()
        val lastWindow = ratios.takeLast(win)
        val lastStd = sqrt(lastWindow.sumOf { (it - lastMean) * (it - lastMean) } / max(1, lastWindow.size))
        val z = eg?.residualZScore ?: lastPt.zScore ?: 0.0

        val signal = when {
            eg != null && eg.isSpuriousRisk -> PairTradingSignal.NEUTRAL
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
            series = points,
            engleGranger = eg
        )
    }

    /**
     * Runs the complete **Engle-Granger two-step cointegration test**, **ECM**, and **Dynamic ADL(1,1)**
     * on two aligned log-price series `y` (`A`) and `x` (`B`). Returns `null` if fewer than 20 bars.
     */
    fun runEngleGrangerTest(
        logY: List<Double>,
        logX: List<Double>,
        rawCorrelation: Double = 0.0
    ): EngleGrangerResult? {
        val n = minOf(logY.size, logX.size)
        if (n < 20) return null
        val y = logY.takeLast(n)
        val x = logX.takeLast(n)

        // Step 1: Static long-run OLS regression y_t = δ0 + δ1 * x_t + u_t
        val meanX = x.average()
        val meanY = y.average()
        var sxx = 0.0
        var sxy = 0.0
        for (i in 0 until n) {
            val dx = x[i] - meanX
            sxx += dx * dx
            sxy += dx * (y[i] - meanY)
        }
        if (sxx < 1e-12) return null
        val hedgeRatio = sxy / sxx
        val intercept = meanY - hedgeRatio * meanX
        val u = DoubleArray(n) { i -> y[i] - intercept - hedgeRatio * x[i] }

        // Residual Z-score
        val uMean = u.average()
        val uStd = sqrt(u.sumOf { (it - uMean) * (it - uMean) } / max(1, n - 2))
        val latestU = u.last()
        val resZ = if (uStd > 1e-9) (latestU - uMean) / uStd else 0.0

        // Step 1b: ADF test on residuals Δu_t = γ * u_{t-1} + φ1 * Δu_{t-1} + e_t (no constant: residuals are zero-mean)
        val m = n - 2
        val adfRows = Array(m) { DoubleArray(2) }
        val adfTarget = DoubleArray(m)
        for (i in 0 until m) {
            val t = i + 2
            adfTarget[i] = u[t] - u[t - 1]
            adfRows[i][0] = u[t - 1]
            adfRows[i][1] = u[t - 1] - u[t - 2]
        }
        val adfOls = solveOls(adfRows, adfTarget)
        val adfTStat = adfOls?.tStats?.getOrNull(0) ?: run {
            // Fallback pure DF(0): Δu_t = γ * u_{t-1}
            var num = 0.0
            var den = 0.0
            for (t in 1 until n) {
                val du = u[t] - u[t - 1]
                num += u[t - 1] * du
                den += u[t - 1] * u[t - 1]
            }
            if (den < 1e-12) 0.0 else {
                val g = num / den
                var rss = 0.0
                for (t in 1 until n) {
                    val e = (u[t] - u[t - 1]) - g * u[t - 1]
                    rss += e * e
                }
                val se = sqrt((rss / max(1, n - 2)) / den)
                if (se > 1e-12) g / se else 0.0
            }
        }

        // MacKinnon (1991) finite-sample critical values for Engle-Granger cointegration (n = 2, constant)
        val tDouble = n.toDouble()
        val t2 = tDouble * tDouble
        val crit1 = -3.9001 - (10.534 / tDouble) - (30.03 / t2)
        val crit5 = -3.3377 - (5.967 / tDouble) - (8.98 / t2)
        val crit10 = -3.0462 - (4.069 / tDouble) - (5.73 / t2)
        val stat5 = adfTStat < crit5
        val stat10 = adfTStat < crit10

        // Step 2: Error Correction Model (ECM) Δy_t = φ0 + φ1 Δy_{t-1} + θ1 Δx_{t-1} + α * u_{t-1} + ε_t
        val ecmRows = Array(m) { DoubleArray(4) }
        val ecmTarget = DoubleArray(m)
        for (i in 0 until m) {
            val t = i + 2
            ecmTarget[i] = y[t] - y[t - 1]
            ecmRows[i][0] = 1.0
            ecmRows[i][1] = y[t - 1] - y[t - 2]
            ecmRows[i][2] = x[t - 1] - x[t - 2]
            ecmRows[i][3] = u[t - 1]
        }
        val ecmOls = solveOls(ecmRows, ecmTarget)
        val ecmAlpha = ecmOls?.beta?.getOrNull(3) ?: 0.0
        val ecmAlphaT = ecmOls?.tStats?.getOrNull(3) ?: 0.0
        val ecmNegative = ecmAlpha < -1e-4

        // Dynamic ADL(1,1): y_t = c + β0 * x_t + β1 * x_{t-1} + γ * y_{t-1} + ε_t
        val adlRows = Array(n - 1) { DoubleArray(4) }
        val adlTarget = DoubleArray(n - 1)
        for (i in 0 until n - 1) {
            val t = i + 1
            adlTarget[i] = y[t]
            adlRows[i][0] = 1.0
            adlRows[i][1] = x[t]
            adlRows[i][2] = x[t - 1]
            adlRows[i][3] = y[t - 1]
        }
        val adlOls = solveOls(adlRows, adlTarget)
        val adlGamma = adlOls?.beta?.getOrNull(3)
        val adlLongRun = if (adlOls != null && adlGamma != null && abs(1.0 - adlGamma) > 0.05) {
            (adlOls.beta[1] + adlOls.beta[2]) / (1.0 - adlGamma)
        } else null

        val isSpurious = abs(rawCorrelation) >= 0.60 && (!stat5 || !ecmNegative)
        val verdict = when {
            stat5 && ecmNegative -> "Cointegrated (5% MacKinnon, ECM α < 0)"
            stat10 && ecmNegative -> "Borderline (10% MacKinnon, ECM α < 0)"
            isSpurious -> "Spurious Risk (high corr, non-stationary spread)"
            else -> "Not Cointegrated (unit root not rejected)"
        }

        return EngleGrangerResult(
            sampleSize = n,
            intercept = intercept,
            hedgeRatio = hedgeRatio,
            adfTStat = adfTStat,
            critical1Pct = crit1,
            critical5Pct = crit5,
            critical10Pct = crit10,
            isStationary5Pct = stat5,
            isStationary10Pct = stat10,
            ecmAlpha = ecmAlpha,
            ecmAlphaTStat = ecmAlphaT,
            ecmAlphaNegative = ecmNegative,
            adlLongRunHedgeRatio = adlLongRun,
            adlGamma = adlGamma,
            latestResidual = latestU,
            residualZScore = resZ,
            isSpuriousRisk = isSpurious,
            verdict = verdict
        )
    }

    private data class OlsFit(val beta: DoubleArray, val tStats: DoubleArray)

    /** Solves OLS `beta = (X^T X)^{-1} X^T y` with homoscedastic t-stats via Gaussian elimination. */
    private fun solveOls(x: Array<DoubleArray>, y: DoubleArray): OlsFit? {
        val rows = x.size
        val cols = x.firstOrNull()?.size ?: return null
        if (rows <= cols + 1) return null

        val xtx = Array(cols) { DoubleArray(cols) }
        val xty = DoubleArray(cols)
        for (r in 0 until rows) {
            for (i in 0 until cols) {
                xty[i] += x[r][i] * y[r]
                for (j in 0 until cols) {
                    xtx[i][j] += x[r][i] * x[r][j]
                }
            }
        }
        val inv = invertMatrix(xtx) ?: return null
        val beta = DoubleArray(cols) { i ->
            var s = 0.0
            for (j in 0 until cols) s += inv[i][j] * xty[j]
            s
        }
        var rss = 0.0
        for (r in 0 until rows) {
            var pred = 0.0
            for (c in 0 until cols) pred += x[r][c] * beta[c]
            val e = y[r] - pred
            rss += e * e
        }
        val sigma2 = rss / max(1, rows - cols)
        val tStats = DoubleArray(cols) { i ->
            val v = sigma2 * inv[i][i]
            if (v > 1e-18) beta[i] / sqrt(v) else 0.0
        }
        return OlsFit(beta, tStats)
    }

    private fun invertMatrix(matrix: Array<DoubleArray>): Array<DoubleArray>? {
        val n = matrix.size
        val aug = Array(n) { r ->
            DoubleArray(2 * n) { c ->
                when {
                    c < n -> matrix[r][c]
                    c - n == r -> 1.0
                    else -> 0.0
                }
            }
        }
        for (i in 0 until n) {
            var pivotRow = i
            var maxAbs = abs(aug[i][i])
            for (r in i + 1 until n) {
                val a = abs(aug[r][i])
                if (a > maxAbs) {
                    maxAbs = a
                    pivotRow = r
                }
            }
            if (maxAbs < 1e-12) return null
            if (pivotRow != i) {
                val tmp = aug[i]
                aug[i] = aug[pivotRow]
                aug[pivotRow] = tmp
            }
            val pivot = aug[i][i]
            for (c in 0 until 2 * n) aug[i][c] /= pivot
            for (r in 0 until n) {
                if (r == i) continue
                val factor = aug[r][i]
                for (c in 0 until 2 * n) aug[r][c] -= factor * aug[i][c]
            }
        }
        return Array(n) { r -> DoubleArray(n) { c -> aug[r][n + c] } }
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
