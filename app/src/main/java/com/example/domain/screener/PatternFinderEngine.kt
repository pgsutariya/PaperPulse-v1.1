package com.example.domain.screener

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

enum class PatternPreset(val label: String, val points: List<Float>) {
    V_RECOVERY(
        "V-Recovery",
        listOf(0.82f, 0.72f, 0.58f, 0.42f, 0.25f, 0.12f, 0.08f, 0.18f, 0.34f, 0.52f, 0.68f, 0.85f, 0.94f)
    ),
    CUP_HANDLE(
        "Cup & Handle",
        listOf(0.85f, 0.68f, 0.45f, 0.26f, 0.18f, 0.18f, 0.28f, 0.48f, 0.72f, 0.84f, 0.74f, 0.72f, 0.92f)
    ),
    ASCENDING_BASE(
        "Ascending Base",
        listOf(0.20f, 0.45f, 0.30f, 0.58f, 0.44f, 0.70f, 0.58f, 0.82f, 0.72f, 0.94f)
    ),
    FLAG_BREAKOUT(
        "Flag BO",
        listOf(0.12f, 0.35f, 0.65f, 0.82f, 0.76f, 0.72f, 0.69f, 0.73f, 0.78f, 0.95f)
    )
}

data class PatternMatch(
    val symbol: String,
    val windowDays: Int,
    val similarityPct: Int,
    val dtwDistance: Double,
    val correlation: Double,
    val normalizedWindow: List<Float>,
    val returnPct: Double
)

/**
 * Pure Kotlin shape-similarity matcher ("Draw a shape, find charts"):
 * - Resamples user sketch to 30 normalized [0..1] points
 * - Runs Dynamic Time Warping (DTW) + Pearson correlation against rolling 30D / 60D closing windows
 *
 * Strictly on-device, zero network calls, zero scraping.
 */
object PatternFinderEngine {

    const val TARGET_POINTS = 30

    fun search(
        sketchPoints: List<Float>,
        barsBySymbol: Map<String, List<DailyOhlcvBar>>,
        windowDays: Int = 30,
        topK: Int = 8
    ): List<PatternMatch> {
        if (sketchPoints.size < 4 || barsBySymbol.isEmpty()) return emptyList()
        val query = normalize(resample(sketchPoints, TARGET_POINTS))
        val winLen = windowDays.coerceIn(15, 90)
        val matches = ArrayList<PatternMatch>()

        for ((symbol, bars) in barsBySymbol) {
            if (bars.size < winLen) continue
            val tail = bars.takeLast(winLen)
            val closes = tail.map { it.close.toFloat() }
            if (closes.any { !it.isFinite() || it <= 0f }) continue
            val normWin = normalize(resample(closes, TARGET_POINTS))
            val dtw = dtwDistance(query, normWin) / TARGET_POINTS.toDouble()
            val corr = pearsonCorrelation(query, normWin)

            // Blend normalized DTW proximity (60%) and Pearson correlation (40%) into 0–100% score
            val dtwScore = (1.0 / (1.0 + dtw * 3.8)) * 100.0
            val corrScore = ((corr + 1.0) / 2.0) * 100.0
            val blended = (dtwScore * 0.60 + corrScore * 0.40).toInt().coerceIn(0, 100)
            val retPct = ((tail.last().close - tail.first().close) / tail.first().close) * 100.0

            matches.add(
                PatternMatch(
                    symbol = symbol,
                    windowDays = winLen,
                    similarityPct = blended,
                    dtwDistance = dtw,
                    correlation = corr,
                    normalizedWindow = normWin,
                    returnPct = retPct
                )
            )
        }

        return matches
            .sortedByDescending { it.similarityPct }
            .take(topK)
    }

    fun resample(input: List<Float>, targetLen: Int): List<Float> {
        if (input.isEmpty()) return List(targetLen) { 0.5f }
        if (input.size == 1) return List(targetLen) { input[0] }
        if (targetLen <= 1) return listOf(input.first())
        val out = ArrayList<Float>(targetLen)
        val maxIdx = input.size - 1
        for (i in 0 until targetLen) {
            val pos = (i.toDouble() / (targetLen - 1).toDouble()) * maxIdx.toDouble()
            val lo = pos.toInt().coerceIn(0, maxIdx)
            val hi = (lo + 1).coerceIn(0, maxIdx)
            val frac = (pos - lo).toFloat()
            out.add(input[lo] * (1f - frac) + input[hi] * frac)
        }
        return out
    }

    fun normalize(input: List<Float>): List<Float> {
        val minV = input.minOrNull() ?: 0f
        val maxV = input.maxOrNull() ?: 1f
        val span = maxV - minV
        if (span <= 1e-6f) return List(input.size) { 0.5f }
        return input.map { ((it - minV) / span).coerceIn(0f, 1f) }
    }

    private fun dtwDistance(a: List<Float>, b: List<Float>): Double {
        val n = a.size
        val m = b.size
        val dp = Array(n + 1) { DoubleArray(m + 1) { Double.POSITIVE_INFINITY } }
        dp[0][0] = 0.0
        for (i in 1..n) {
            for (j in 1..m) {
                val cost = abs(a[i - 1] - b[j - 1]).toDouble()
                dp[i][j] = cost + min(dp[i - 1][j], min(dp[i][j - 1], dp[i - 1][j - 1]))
            }
        }
        return dp[n][m]
    }

    private fun pearsonCorrelation(a: List<Float>, b: List<Float>): Double {
        val n = min(a.size, b.size)
        if (n < 2) return 0.0
        var sumA = 0.0
        var sumB = 0.0
        for (i in 0 until n) {
            sumA += a[i]
            sumB += b[i]
        }
        val meanA = sumA / n
        val meanB = sumB / n
        var num = 0.0
        var denA = 0.0
        var denB = 0.0
        for (i in 0 until n) {
            val da = a[i] - meanA
            val db = b[i] - meanB
            num += da * db
            denA += da * da
            denB += db * db
        }
        val denom = sqrt(denA * denB)
        return if (denom <= 1e-9) 0.0 else (num / denom).coerceIn(-1.0, 1.0)
    }
}
