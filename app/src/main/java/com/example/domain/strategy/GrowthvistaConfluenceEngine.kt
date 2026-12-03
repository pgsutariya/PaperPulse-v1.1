package com.example.domain.strategy

import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.indicators.ExpandedIndicatorLibrary
import com.example.domain.model.OrderSide
import com.example.domain.signal.Candle
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Individual step evaluation in Growthvista's 4-step intraday entry confluence model.
 */
data class ConfluenceStepResult(
    val stepNumber: Int,
    val title: String,
    val metricSummary: String,
    val statusLabel: String,
    val aligned: Boolean
)

/**
 * Real-time Growthvista 4-step Signal Confluence snapshot rendered in the Analytical Chart View
 * side-panel (VWAP + 9/20 EMA, RSI, MACD, and Volume/Derivative trend alignment).
 */
data class GrowthvistaConfluenceSnapshot(
    val symbol: String,
    val dominantSide: OrderSide,
    val alignedCount: Int,
    val totalSteps: Int = 4,
    val isEntryQualified: Boolean,
    val verdictLabel: String,
    val steps: List<ConfluenceStepResult>,
    val lastClose: Double,
    val vwap: Double,
    val ema9: Double,
    val ema20: Double,
    val rsi14: Double,
    val rsiTrendLabel: String,
    val macdLine: Double,
    val macdSignal: Double,
    val macdHistogram: Double,
    val macdTrendLabel: String,
    val volumeRatio: Double,
    val volumeTrendLabel: String,
    val spotPcr: Double? = null
)

/**
 * Near-the-Money (NTM) Option Chain analytics summary aligned with Growthvista's derivative
 * methodology (ATM-centered strikes, Call/Put OI walls, volume activity, and PCR bias).
 */
data class GrowthvistaDerivativeSummary(
    val underlying: String,
    val expiry: String,
    val spotPrice: BigDecimal,
    val atmStrike: BigDecimal,
    val ntmRows: List<OptionChainRow>,
    val maxCallOiStrike: BigDecimal?,
    val maxCallOi: Long,
    val maxPutOiStrike: BigDecimal?,
    val maxPutOi: Long,
    val totalNtmCallVolume: Long,
    val totalNtmPutVolume: Long,
    val pcr: Double,
    val biasLabel: String,
    val biasSide: OrderSide?
)

/**
 * Pure-Kotlin evaluator for:
 * 1. **Growthvista 4-Step Entry Confluence** on 5-minute price/premium charts:
 *    - Step 1: VWAP & 9/20 EMA Directional Alignment
 *    - Step 2: RSI (14) Momentum Zone & Slope
 *    - Step 3: MACD (12, 26, 9) Signal & Histogram Expansion
 *    - Step 4: Volume Trend Expansion (≥ 1.15× 20-bar MA) & Optional PCR Confirmation
 * 2. **Growthvista Derivative Analysis** extracting near-the-money Call/Put strikes,
 *    OI resistance/support walls, volume dominance, and PCR bias.
 */
object GrowthvistaConfluenceEngine {

    /**
     * Evaluates Growthvista's 4-step entry rules from chronological OHLCV [candles] (oldest to newest).
     * Returns `null` if fewer than 20 candles are available.
     */
    fun evaluateConfluence(
        symbol: String,
        candles: List<Candle>,
        spotPcr: Double? = null
    ): GrowthvistaConfluenceSnapshot? {
        if (candles.size < 20) return null

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val closes = candles.map { it.close }

        val vwap = computeSessionVwap(candles)
        val ema9Series = ExpandedIndicatorLibrary.ema(closes, 9)
        val ema20Series = ExpandedIndicatorLibrary.ema(closes, 20)
        val ema9 = ema9Series[lastIdx] ?: last.close
        val ema20 = ema20Series[lastIdx] ?: last.close

        val rsiSeries = ExpandedIndicatorLibrary.rsi(closes, 14)
        val rsi14 = rsiSeries[lastIdx] ?: 50.0
        val prevRsi = rsiSeries.getOrNull(lastIdx - 1) ?: rsi14
        val rsiDelta = rsi14 - prevRsi
        val rsiTrendLabel = when {
            rsiDelta >= 0.4 -> "Rising"
            rsiDelta <= -0.4 -> "Falling"
            else -> "Flat"
        }

        val macdSeries = ExpandedIndicatorLibrary.macd(closes, 12, 26, 9)
        val macdLine = macdSeries.macdLine[lastIdx] ?: (ema9 - ema20)
        val macdSignal = macdSeries.signalLine[lastIdx] ?: 0.0
        val macdHist = macdSeries.histogram[lastIdx] ?: (macdLine - macdSignal)
        val prevHist = macdSeries.histogram.getOrNull(lastIdx - 1) ?: macdHist
        val macdTrendLabel = when {
            macdLine >= macdSignal && macdHist >= prevHist -> "Bullish Expanding"
            macdLine >= macdSignal -> "Bullish Positive"
            macdLine < macdSignal && macdHist <= prevHist -> "Bearish Expanding"
            else -> "Bearish Negative"
        }

        val volWindow = candles.subList(max(0, lastIdx - 19), lastIdx + 1)
        val avgVol = volWindow.map { max(it.volume, 0.0) }.average().coerceAtLeast(1.0)
        val volumeRatio = max(last.volume, 0.0) / avgVol
        val volumeExpanded = volumeRatio >= 1.15
        val volumeTrendLabel = when {
            volumeRatio >= 1.5 -> "Strong Surge (${fmt1(volumeRatio)}x)"
            volumeRatio >= 1.15 -> "Expanding (${fmt1(volumeRatio)}x)"
            volumeRatio >= 0.85 -> "Average (${fmt1(volumeRatio)}x)"
            else -> "Muted (${fmt1(volumeRatio)}x)"
        }

        // Determine dominant directional bias across Step 1–3
        val buyTrend = last.close >= vwap && ema9 >= ema20
        val sellTrend = last.close <= vwap && ema9 <= ema20
        val buyMacd = macdLine >= macdSignal && macdHist >= 0.0
        val sellMacd = macdLine <= macdSignal && macdHist <= 0.0
        val buyRsi = (rsi14 in 50.0..76.0 && rsiDelta >= -1.0) || rsi14 <= 36.0
        val sellRsi = rsi14 in 24.0..50.0 && rsiDelta <= 1.0

        val buyVotes = listOf(buyTrend, buyRsi, buyMacd, last.close >= last.open).count { it }
        val sellVotes = listOf(sellTrend, sellRsi, sellMacd, last.close < last.open).count { it }
        val dominantSide = when {
            buyVotes > sellVotes -> OrderSide.BUY
            sellVotes > buyVotes -> OrderSide.SELL
            last.close >= vwap -> OrderSide.BUY
            else -> OrderSide.SELL
        }

        val isBuy = dominantSide == OrderSide.BUY
        val step1Pass = if (isBuy) buyTrend else sellTrend
        val step2Pass = if (isBuy) buyRsi else sellRsi
        val step3Pass = if (isBuy) buyMacd else sellMacd
        val pcrAligned = when {
            spotPcr == null -> true
            isBuy -> spotPcr >= 0.95
            else -> spotPcr <= 1.05
        }
        val candleDirPass = if (isBuy) last.close >= last.open else last.close <= last.open
        val step4Pass = volumeExpanded && candleDirPass && pcrAligned

        val steps = listOf(
            ConfluenceStepResult(
                stepNumber = 1,
                title = "VWAP + 9/20 EMA Ribbon",
                metricSummary = "VWAP ${fmt2(vwap)} • EMA9 ${fmt2(ema9)} / EMA20 ${fmt2(ema20)}",
                statusLabel = if (step1Pass) {
                    if (isBuy) "Above VWAP & 9>20 EMA" else "Below VWAP & 9<20 EMA"
                } else {
                    "Mixed VWAP / EMA alignment"
                },
                aligned = step1Pass
            ),
            ConfluenceStepResult(
                stepNumber = 2,
                title = "RSI (14) Momentum",
                metricSummary = "RSI ${fmt1(rsi14)} ($rsiTrendLabel)",
                statusLabel = if (step2Pass) {
                    if (isBuy && rsi14 <= 36.0) "Oversold Reversion Zone"
                    else if (isBuy) "Bullish Zone (50–76)"
                    else "Bearish Zone (24–50)"
                } else {
                    "Outside ${if (isBuy) "50–76" else "24–50"} zone"
                },
                aligned = step2Pass
            ),
            ConfluenceStepResult(
                stepNumber = 3,
                title = "MACD (12, 26, 9)",
                metricSummary = "MACD ${fmt2(macdLine)} • Sig ${fmt2(macdSignal)} • Hist ${fmt2(macdHist)}",
                statusLabel = macdTrendLabel,
                aligned = step3Pass
            ),
            ConfluenceStepResult(
                stepNumber = 4,
                title = if (spotPcr != null) "Volume & PCR Trend" else "Volume Trend Confirmation",
                metricSummary = buildString {
                    append(volumeTrendLabel)
                    spotPcr?.let { append(" • PCR ${fmt2(it)}") }
                },
                statusLabel = when {
                    step4Pass -> if (isBuy) "Volume + Bullish Pressure" else "Volume + Bearish Pressure"
                    !volumeExpanded -> "Needs ≥ 1.15x avg volume"
                    !pcrAligned -> "PCR diverges from ${dominantSide.name}"
                    else -> "Candle body against bias"
                },
                aligned = step4Pass
            )
        )

        val alignedCount = steps.count { it.aligned }
        val isEntryQualified = alignedCount >= 3 && step1Pass
        val verdictLabel = when {
            alignedCount == 4 -> "4/4 HIGH CONVICTION ${dominantSide.name}"
            alignedCount == 3 && step1Pass -> "3/4 QUALIFIED ${dominantSide.name} SETUP"
            alignedCount >= 2 -> "$alignedCount/4 DEVELOPING — WAIT FOR CONFIRMATION"
            else -> "$alignedCount/4 NO CONFLUENCE — STAY FLAT"
        }

        return GrowthvistaConfluenceSnapshot(
            symbol = symbol,
            dominantSide = dominantSide,
            alignedCount = alignedCount,
            totalSteps = 4,
            isEntryQualified = isEntryQualified,
            verdictLabel = verdictLabel,
            steps = steps,
            lastClose = last.close,
            vwap = vwap,
            ema9 = ema9,
            ema20 = ema20,
            rsi14 = rsi14,
            rsiTrendLabel = rsiTrendLabel,
            macdLine = macdLine,
            macdSignal = macdSignal,
            macdHistogram = macdHist,
            macdTrendLabel = macdTrendLabel,
            volumeRatio = volumeRatio,
            volumeTrendLabel = volumeTrendLabel,
            spotPcr = spotPcr
        )
    }

    /**
     * Extracts Near-the-Money (NTM) Call and Put strikes around ATM (`±radiusStrikes`) and computes
     * Growthvista derivative resistance/support OI walls and PCR directional bias.
     */
    fun summarizeNearTheMoney(
        snapshot: OptionChainSnapshot,
        radiusStrikes: Int = 5
    ): GrowthvistaDerivativeSummary {
        val sortedRows = snapshot.rows.sortedBy { it.strikePrice }
        val atmIdx = sortedRows.indexOfFirst { it.isAtm }.takeIf { it >= 0 }
            ?: sortedRows.indices.minByOrNull { idx ->
                abs(sortedRows[idx].strikePrice.toDouble() - snapshot.spotPrice.toDouble())
            }
            ?: 0

        val start = (atmIdx - radiusStrikes).coerceAtLeast(0)
        val end = (atmIdx + radiusStrikes).coerceAtMost((sortedRows.size - 1).coerceAtLeast(0))
        val ntmRows = if (sortedRows.isEmpty()) emptyList() else sortedRows.subList(start, end + 1)

        val maxCallRow = ntmRows.maxByOrNull { it.call?.openInterest ?: 0L }
        val maxPutRow = ntmRows.maxByOrNull { it.put?.openInterest ?: 0L }
        val totalCallVol = ntmRows.sumOf { it.call?.volume ?: 0L }
        val totalPutVol = ntmRows.sumOf { it.put?.volume ?: 0L }

        val (biasLabel, biasSide) = when {
            snapshot.pcr >= 1.10 -> "Bullish Put Support (PCR ${fmt2(snapshot.pcr)})" to OrderSide.BUY
            snapshot.pcr <= 0.85 -> "Bearish Call Resistance (PCR ${fmt2(snapshot.pcr)})" to OrderSide.SELL
            else -> "Balanced / Range-Bound (PCR ${fmt2(snapshot.pcr)})" to null
        }

        return GrowthvistaDerivativeSummary(
            underlying = snapshot.underlying,
            expiry = snapshot.expiry,
            spotPrice = snapshot.spotPrice,
            atmStrike = snapshot.atmStrike,
            ntmRows = ntmRows,
            maxCallOiStrike = maxCallRow?.strikePrice,
            maxCallOi = maxCallRow?.call?.openInterest ?: 0L,
            maxPutOiStrike = maxPutRow?.strikePrice,
            maxPutOi = maxPutRow?.put?.openInterest ?: 0L,
            totalNtmCallVolume = totalCallVol,
            totalNtmPutVolume = totalPutVol,
            pcr = snapshot.pcr,
            biasLabel = biasLabel,
            biasSide = biasSide
        )
    }

    private fun computeSessionVwap(candles: List<Candle>): Double {
        var pv = 0.0
        var vol = 0.0
        for (c in candles) {
            val tp = (c.high + c.low + c.close) / 3.0
            val v = max(c.volume, 1.0)
            pv += tp * v
            vol += v
        }
        return if (vol > 0.0) pv / vol else candles.last().close
    }

    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
