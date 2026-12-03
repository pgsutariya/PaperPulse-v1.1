package com.example.domain.chart

import com.example.domain.signal.Candle
import java.math.BigDecimal
import kotlin.math.max
import kotlin.math.min

/**
 * Formula used by [SpreadChartCalculator] to combine two instruments' OHLCV series.
 */
enum class SpreadMode(val label: String, val operatorSymbol: String) {
    /** Plots `(A / B) * multiplier` (e.g. `RELIANCE / NIFTY`). */
    RATIO("Ratio (A / B)", "÷"),

    /** Plots `A - (multiplier * B)` (pairs-trading linear spread). */
    DIFFERENCE("Spread (A − k·B)", "−")
}

/**
 * Pure-Kotlin synthetic spread / ratio candlestick calculator for two instruments.
 *
 * Aligns two candle streams by timestamp (exact bucket match, with fallback to index alignment
 * when live/synthetic history timestamps differ slightly across exchanges) and produces valid
 * OHLCV [Candle]s ready for Lightweight Charts rendering.
 */
object SpreadChartCalculator {

    fun compute(
        candlesA: List<Candle>,
        candlesB: List<Candle>,
        mode: SpreadMode,
        ratioMultiplier: BigDecimal = BigDecimal.ONE
    ): List<Candle> {
        if (candlesA.isEmpty() || candlesB.isEmpty()) return emptyList()
        val k = ratioMultiplier.toDouble().takeIf { it.isFinite() && it > 0.0 } ?: 1.0

        val sortedA = candlesA.sortedBy { it.timestamp.toEpochMilli() }
        val sortedB = candlesB.sortedBy { it.timestamp.toEpochMilli() }

        val byTimestampB = sortedB.associateBy { it.timestamp.epochSecond }
        val exactPairs = sortedA.mapNotNull { a ->
            val b = byTimestampB[a.timestamp.epochSecond] ?: return@mapNotNull null
            a to b
        }

        // If exchanges have distinct session boundaries (e.g. NSE vs Crypto) and overlap < 5 bars,
        // align the overlapping tail index-by-index so the user still gets a valid spread series.
        val pairs = if (exactPairs.size >= 5) {
            exactPairs
        } else {
            val overlap = min(sortedA.size, sortedB.size)
            val tailA = sortedA.takeLast(overlap)
            val tailB = sortedB.takeLast(overlap)
            tailA.zip(tailB)
        }

        val out = ArrayList<Candle>(pairs.size)
        for ((a, b) in pairs) {
            val open: Double
            val close: Double
            val extreme1: Double
            val extreme2: Double

            when (mode) {
                SpreadMode.RATIO -> {
                    if (b.open <= 0.0 || b.high <= 0.0 || b.low <= 0.0 || b.close <= 0.0) continue
                    open = (a.open / b.open) * k
                    close = (a.close / b.close) * k
                    extreme1 = (a.high / b.low) * k
                    extreme2 = (a.low / b.high) * k
                }
                SpreadMode.DIFFERENCE -> {
                    open = a.open - k * b.open
                    close = a.close - k * b.close
                    extreme1 = a.high - k * b.low
                    extreme2 = a.low - k * b.high
                }
            }

            if (!open.isFinite() || !close.isFinite() || !extreme1.isFinite() || !extreme2.isFinite()) continue
            val high = max(max(open, close), max(extreme1, extreme2))
            val low = min(min(open, close), min(extreme1, extreme2))

            out += Candle(
                timestamp = a.timestamp,
                open = open,
                high = high,
                low = low,
                close = close,
                volume = (a.volume + b.volume).coerceAtLeast(0.0)
            )
        }
        return out
    }
}
