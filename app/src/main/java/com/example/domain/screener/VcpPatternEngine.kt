package com.example.domain.screener

import java.util.Locale
import kotlin.math.abs

/** Pure daily OHLCV bar used strictly by the read-only VCP contraction scorer. */
data class DailyOhlcvBar(
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val epochDay: Long = 0L
)

enum class VcpStage(val label: String) {
    VCP_READY("VCP Ready"),
    FORMING("Forming"),
    WATCH("Watch"),
    NO_PATTERN("No VCP"),
    INSUFFICIENT_DATA("No Data")
}

/**
 * Transparent Mark Minervini-style Volatility Contraction Pattern (VCP) evaluation.
 * Computed strictly from historical daily OHLCV bars — never generates orders, alerts, or signals.
 */
data class VcpEvaluation(
    val score: Int,
    val stage: VcpStage,
    val contractionsPct: List<Double>,
    val finalTightnessPct: Double?,
    val volumeDryUpRatio: Double?,
    val pivotPrice: Double?,
    val distFromPivotPct: Double?,
    val trendTemplatePassed: Int,
    val trendTemplateTotal: Int,
    val barCount: Int,
    val summaryLine: String
)

object VcpPatternEngine {

    private const val MIN_BARS_REQUIRED = 30
    private const val FULL_TREND_BARS = 200

    /**
     * Evaluates daily OHLCV bars ordered oldest → newest and returns a 0–100 VCP contraction score.
     * When fewer than 30 valid bars are available, returns [VcpStage.INSUFFICIENT_DATA] honestly.
     */
    fun evaluate(bars: List<DailyOhlcvBar>): VcpEvaluation {
        val valid = bars.filter {
            it.high.isFinite() && it.low.isFinite() && it.close.isFinite() &&
                it.high > 0.0 && it.low > 0.0 && it.close > 0.0 && it.high >= it.low
        }
        if (valid.size < MIN_BARS_REQUIRED) {
            return VcpEvaluation(
                score = 0,
                stage = VcpStage.INSUFFICIENT_DATA,
                contractionsPct = emptyList(),
                finalTightnessPct = null,
                volumeDryUpRatio = null,
                pivotPrice = null,
                distFromPivotPct = null,
                trendTemplatePassed = 0,
                trendTemplateTotal = 0,
                barCount = valid.size,
                summaryLine = "Needs ≥ $MIN_BARS_REQUIRED daily bars for VCP check (${valid.size} available)"
            )
        }

        val lastClose = valid.last().close
        val closes = valid.map { it.close }

        // 1. Trend Template (up to 40 pts)
        val sma50 = sma(closes, 50)
        val sma150 = sma(closes, 150)
        val sma200 = sma(closes, FULL_TREND_BARS)
        val high52 = valid.maxOf { it.high }
        val low52 = valid.minOf { it.low }

        var trendPassed = 0
        var trendTotal = 0
        var trendPts = 0

        if (sma50 != null) {
            trendTotal++
            if (lastClose > sma50) {
                trendPassed++
                trendPts += 10
            }
        }
        if (sma150 != null && sma200 != null) {
            trendTotal++
            if (lastClose > sma150 && lastClose > sma200) {
                trendPassed++
                trendPts += 10
            }
            trendTotal++
            if (sma50 != null && sma50 > sma150 && sma150 > sma200) {
                trendPassed++
                trendPts += 10
            }
        }
        if (low52 > 0.0) {
            trendTotal++
            if (lastClose >= low52 * 1.25) {
                trendPassed++
                trendPts += 5
            }
        }
        if (high52 > 0.0) {
            trendTotal++
            if (lastClose >= high52 * 0.75) {
                trendPassed++
                trendPts += 5
            }
        }
        val normalizedTrendPts = if (trendTotal > 0 && valid.size < FULL_TREND_BARS) {
            ((trendPts.toDouble() / 20.0) * 30.0).toInt().coerceIn(0, 30)
        } else {
            trendPts.coerceIn(0, 40)
        }

        // 2. Progressive Volatility Contraction across 3 consecutive windows (up to 35 pts)
        val windowLen = when {
            valid.size >= 60 -> 20
            valid.size >= 45 -> 15
            else -> 10
        }
        val c1Bars = valid.subList(valid.size - windowLen * 3, valid.size - windowLen * 2)
        val c2Bars = valid.subList(valid.size - windowLen * 2, valid.size - windowLen)
        val c3Bars = valid.subList(valid.size - windowLen, valid.size)

        val c1 = rangeDepthPct(c1Bars)
        val c2 = rangeDepthPct(c2Bars)
        val c3 = rangeDepthPct(c3Bars)
        val contractions = listOf(c1, c2, c3)

        var contractionPts = 0
        when {
            c3 < c2 && c2 < c1 -> contractionPts += 20
            c3 < c1 && c3 <= c2 * 1.05 -> contractionPts += 12
            c3 < c1 -> contractionPts += 8
        }
        when {
            c3 <= 10.0 -> contractionPts += 15
            c3 <= 15.0 -> contractionPts += 9
            c3 <= 20.0 -> contractionPts += 4
        }
        contractionPts = contractionPts.coerceIn(0, 35)

        // 3. Volume Dry-Up (last 10 vs last 50 bars, up to 15 pts)
        val volList = valid.map { it.volume }.filter { it.isFinite() && it >= 0.0 }
        val avgVol10 = if (volList.size >= 10) volList.takeLast(10).average() else null
        val avgVol50 = if (volList.size >= 20) volList.takeLast(minOf(50, volList.size)).average() else null
        val volRatio = if (avgVol10 != null && avgVol50 != null && avgVol50 > 0.0) {
            avgVol10 / avgVol50
        } else null
        val volPts = when {
            volRatio == null -> 0
            volRatio <= 0.70 -> 15
            volRatio <= 0.90 -> 9
            volRatio <= 1.05 -> 4
            else -> 0
        }

        // 4. Pivot Proximity (highest high in last 30 sessions, up to 10 pts)
        val pivotWindow = valid.takeLast(minOf(30, valid.size))
        val pivotPrice = pivotWindow.maxOf { it.high }
        val distFromPivotPct = if (pivotPrice > 0.0) {
            ((lastClose - pivotPrice) / pivotPrice) * 100.0
        } else null
        val pivotPts = when {
            distFromPivotPct == null -> 0
            distFromPivotPct in -5.0..3.0 -> 10
            distFromPivotPct in -10.0..-5.0 -> 6
            distFromPivotPct in -15.0..-10.0 -> 3
            else -> 0
        }

        val totalScore = (normalizedTrendPts + contractionPts + volPts + pivotPts).coerceIn(0, 100)
        val stage = when {
            totalScore >= 75 -> VcpStage.VCP_READY
            totalScore >= 55 -> VcpStage.FORMING
            totalScore >= 35 -> VcpStage.WATCH
            else -> VcpStage.NO_PATTERN
        }

        val contrText = contractions.joinToString(" → ") {
            String.format(Locale.ENGLISH, "%.1f%%", it)
        }
        val summary = buildString {
            append(contrText)
            if (volRatio != null) {
                append(" • Vol ${String.format(Locale.ENGLISH, "%.2f×", volRatio)}")
            }
            append(" • Pivot ${ScreenerFormatters.formatInrPrice(pivotPrice)}")
            if (distFromPivotPct != null) {
                val sign = if (distFromPivotPct >= 0.0) "+" else ""
                append(" ($sign${String.format(Locale.ENGLISH, "%.1f%%", distFromPivotPct)})")
            }
            if (abs(totalScore) >= 0) {
                append(" • Trend $trendPassed/$trendTotal")
            }
        }

        return VcpEvaluation(
            score = totalScore,
            stage = stage,
            contractionsPct = contractions,
            finalTightnessPct = c3,
            volumeDryUpRatio = volRatio,
            pivotPrice = pivotPrice,
            distFromPivotPct = distFromPivotPct,
            trendTemplatePassed = trendPassed,
            trendTemplateTotal = trendTotal,
            barCount = valid.size,
            summaryLine = summary
        )
    }

    private fun sma(values: List<Double>, period: Int): Double? {
        if (values.size < period || period <= 0) return null
        return values.takeLast(period).average()
    }

    private fun rangeDepthPct(bars: List<DailyOhlcvBar>): Double {
        if (bars.isEmpty()) return 0.0
        val maxHigh = bars.maxOf { it.high }
        val minLow = bars.minOf { it.low }
        if (maxHigh <= 0.0) return 0.0
        return ((maxHigh - minLow) / maxHigh) * 100.0
    }
}
