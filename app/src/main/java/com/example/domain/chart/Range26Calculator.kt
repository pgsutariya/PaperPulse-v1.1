package com.example.domain.chart

import com.example.domain.signal.Candle
import kotlin.math.abs

/**
 * Automated 2.6 Range Calculator for intraday impulse & breakout scalping.
 *
 * Splits the detected high-momentum anchor candle's range `(High - Low)` by `2.6`
 * (`step = range / 2.6`) and projects upside/downside expansion tiers (`+1.0x`, `+2.0x`, `+2.6x`).
 */
data class Range26Result(
    val anchorIndex: Int,
    val anchorTimestampMillis: Long,
    val anchorHigh: Double,
    val anchorLow: Double,
    val anchorRange: Double,
    val step26: Double,
    val midPivot: Double,
    val bullLevel1: Double,
    val bullLevel2: Double,
    val bullLevel26: Double,
    val bearLevel1: Double,
    val bearLevel2: Double,
    val bearLevel26: Double,
    val isBullishAnchor: Boolean
)

object Range26Calculator {
    const val RANGE_DIVISOR = 2.6

    fun calculateForCandle(candle: Candle, index: Int): Range26Result? {
        if (!candle.high.isFinite() || !candle.low.isFinite()) return null
        val range = (candle.high - candle.low)
        if (!range.isFinite() || range <= 1e-9) return null
        val step = range / RANGE_DIVISOR
        val mid = (candle.high + candle.low) * 0.5
        return Range26Result(
            anchorIndex = index,
            anchorTimestampMillis = candle.timestamp.toEpochMilli(),
            anchorHigh = candle.high,
            anchorLow = candle.low,
            anchorRange = range,
            step26 = step,
            midPivot = mid,
            bullLevel1 = candle.high + step,
            bullLevel2 = candle.high + step * 2.0,
            bullLevel26 = candle.high + step * RANGE_DIVISOR,
            bearLevel1 = (candle.low - step).coerceAtLeast(0.0),
            bearLevel2 = (candle.low - step * 2.0).coerceAtLeast(0.0),
            bearLevel26 = (candle.low - step * RANGE_DIVISOR).coerceAtLeast(0.0),
            isBullishAnchor = candle.close >= candle.open
        )
    }

    /**
     * Automatically selects the strongest recent impulse anchor candle inside the trailing
     * [lookbackBars] (scoring true candle body + range expansion relative to average range).
     */
    fun computeLatest(
        candles: List<Candle>,
        lookbackBars: Int = 24
    ): Range26Result? {
        if (candles.size < 5) return null
        val avgRange = candles.takeLast(minOf(candles.size, 30))
            .map { (it.high - it.low).coerceAtLeast(0.0) }
            .average()
            .coerceAtLeast(1e-9)

        val startIdx = (candles.size - lookbackBars).coerceAtLeast(0)
        // Prefer completed bars up to the penultimate bar so live forming wick noise doesn't jump wildly,
        // falling back to lastIndex if needed.
        val endIdx = if (candles.size >= 8) candles.lastIndex - 1 else candles.lastIndex
        var bestIdx = endIdx
        var bestScore = -1.0

        for (i in startIdx..endIdx) {
            val c = candles[i]
            val range = (c.high - c.low).coerceAtLeast(0.0)
            if (range <= 1e-9) continue
            val body = abs(c.close - c.open)
            val bodyRatio = (body / range).coerceIn(0.0, 1.0)
            val expansion = range / avgRange
            val recencyWeight = 1.0 + ((i - startIdx).toDouble() / lookbackBars.coerceAtLeast(1)) * 0.35
            val score = expansion * (0.55 + bodyRatio * 0.75) * recencyWeight
            if (score > bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return calculateForCandle(candles[bestIdx], bestIdx)
    }
}
