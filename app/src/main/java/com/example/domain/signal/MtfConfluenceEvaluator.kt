package com.example.domain.signal

enum class MtfConfluenceStatus {
    ALIGNED,
    COUNTER_TREND,
    UNAVAILABLE
}

data class MtfConfluenceResult(
    val status: MtfConfluenceStatus,
    val label: String,
    val m15Bullish: Boolean? = null,
    val h1Bullish: Boolean? = null
)

/**
 * Evaluates higher-timeframe trend alignment (15m + 1H) using EMA 21 / EMA 50 and session VWAP
 * so intraday signals and setups can enforce strict multi-timeframe confluence.
 */
object MtfConfluenceEvaluator {

    fun evaluateForSymbol(
        directionIsLong: Boolean,
        candlesByTimeframe: Map<Timeframe, List<Candle>>
    ): MtfConfluenceResult = evaluate(
        directionIsLong = directionIsLong,
        m15Candles = candlesByTimeframe[Timeframe.M15].orEmpty(),
        h1Candles = candlesByTimeframe[Timeframe.H1].orEmpty()
    )

    fun evaluate(
        directionIsLong: Boolean,
        m15Candles: List<Candle>,
        h1Candles: List<Candle>
    ): MtfConfluenceResult {
        val m15Bias = evaluateSingleTfBias(m15Candles)
        val h1Bias = evaluateSingleTfBias(h1Candles)

        if (m15Bias == null && h1Bias == null) {
            return MtfConfluenceResult(
                status = MtfConfluenceStatus.UNAVAILABLE,
                label = "MTF N/A",
                m15Bullish = null,
                h1Bullish = null
            )
        }

        val m15Aligned = m15Bias?.let { it == directionIsLong }
        val h1Aligned = h1Bias?.let { it == directionIsLong }

        val aligned = when {
            m15Aligned != null && h1Aligned != null -> m15Aligned && h1Aligned
            m15Aligned != null -> m15Aligned
            else -> h1Aligned == true
        }

        val label = when {
            aligned && m15Bias != null && h1Bias != null -> "MTF ✓ 15m+1H"
            aligned && m15Bias != null -> "MTF ✓ 15m"
            aligned -> "MTF ✓ 1H"
            m15Aligned == false && h1Aligned == false -> "MTF ✗ 15m+1H"
            m15Aligned == false -> "MTF ✗ 15m"
            else -> "MTF ✗ 1H"
        }

        return MtfConfluenceResult(
            status = if (aligned) MtfConfluenceStatus.ALIGNED else MtfConfluenceStatus.COUNTER_TREND,
            label = label,
            m15Bullish = m15Bias,
            h1Bullish = h1Bias
        )
    }

    internal fun evaluateSingleTfBias(candles: List<Candle>): Boolean? {
        if (candles.size < 22) return null
        val closes = candles.map { it.close }
        val lastClose = closes.last()
        val ema21 = TechnicalIndicators.ema(closes, 21).lastOrNull() ?: return null
        val ema50 = if (closes.size >= 50) TechnicalIndicators.ema(closes, 50).lastOrNull() else null
        val vwap = TechnicalIndicators.vwap(candles.takeLast(60)).lastOrNull()

        return if (ema50 != null) {
            when {
                ema21 > ema50 && lastClose >= ema21 * 0.998 && (vwap == null || lastClose >= vwap * 0.997) -> true
                ema21 < ema50 && lastClose <= ema21 * 1.002 && (vwap == null || lastClose <= vwap * 1.003) -> false
                vwap != null && lastClose > vwap && ema21 > vwap -> true
                vwap != null && lastClose < vwap && ema21 < vwap -> false
                else -> null
            }
        } else {
            when {
                lastClose > ema21 && (vwap == null || lastClose >= vwap * 0.998) -> true
                lastClose < ema21 && (vwap == null || lastClose <= vwap * 1.002) -> false
                else -> null
            }
        }
    }
}
