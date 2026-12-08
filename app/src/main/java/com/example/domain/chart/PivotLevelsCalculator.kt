package com.example.domain.chart

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import kotlin.math.abs

/**
 * Prior-session H/L/C reference extracted for daily Camarilla & Fibonacci pivot calculations.
 */
data class SessionHlc(
    val high: Double,
    val low: Double,
    val close: Double,
    val isPriorSession: Boolean
) {
    val range: Double get() = (high - low).coerceAtLeast(0.0)
}

/**
 * Full Camarilla Pivot Levels (PP, H1–H4, L1–L4) derived from prior-session High, Low, Close.
 */
data class CamarillaLevels(
    val pp: Double,
    val h1: Double,
    val h2: Double,
    val h3: Double,
    val h4: Double,
    val l1: Double,
    val l2: Double,
    val l3: Double,
    val l4: Double,
    val priorHigh: Double,
    val priorLow: Double,
    val priorClose: Double,
    val isPriorSession: Boolean
) {
    /** Named levels in descending price order for rendering and inspection. */
    fun namedLevels(): List<Pair<String, Double>> = listOf(
        "H4" to h4,
        "H3" to h3,
        "H2" to h2,
        "H1" to h1,
        "PP" to pp,
        "L1" to l1,
        "L2" to l2,
        "L3" to l3,
        "L4" to l4
    )

    companion object {
        fun fromHlc(h: Double, l: Double, c: Double, isPriorSession: Boolean = true): CamarillaLevels {
            val r = (h - l).coerceAtLeast(0.0)
            val pp = (h + l + c) / 3.0
            return CamarillaLevels(
                pp = pp,
                h1 = c + r * 1.1 / 12.0,
                h2 = c + r * 1.1 / 6.0,
                h3 = c + r * 1.1 / 4.0,
                h4 = c + r * 1.1 / 2.0,
                l1 = c - r * 1.1 / 12.0,
                l2 = c - r * 1.1 / 6.0,
                l3 = c - r * 1.1 / 4.0,
                l4 = c - r * 1.1 / 2.0,
                priorHigh = h,
                priorLow = l,
                priorClose = c,
                isPriorSession = isPriorSession
            )
        }
    }
}

data class FibRetracementLevel(
    val ratio: Double,
    val label: String,
    val price: Double
)

/**
 * Combined Daily Fibonacci Pivot Levels (P, R1–R3, S1–S3) and recent Swing Fibonacci Retracements.
 */
data class FibonacciLevels(
    val pivot: Double,
    val r1: Double,
    val r2: Double,
    val r3: Double,
    val s1: Double,
    val s2: Double,
    val s3: Double,
    val swingHigh: Double,
    val swingLow: Double,
    val swingHighIndex: Int,
    val swingLowIndex: Int,
    val isUptrendSwing: Boolean,
    val retracements: List<FibRetracementLevel>,
    val isPriorSession: Boolean
) {
    /** Daily Fibonacci pivot levels in descending order. */
    fun pivotNamedLevels(): List<Pair<String, Double>> = listOf(
        "Fib R3" to r3,
        "Fib R2" to r2,
        "Fib R1" to r1,
        "Fib P" to pivot,
        "Fib S1" to s1,
        "Fib S2" to s2,
        "Fib S3" to s3
    )

    companion object {
        private val RETRACEMENT_RATIOS = listOf(
            0.236 to "23.6%",
            0.382 to "38.2%",
            0.500 to "50.0%",
            0.618 to "61.8%",
            0.786 to "78.6%"
        )

        fun fromHlcAndSwing(
            h: Double,
            l: Double,
            c: Double,
            swingHigh: Double,
            swingLow: Double,
            swingHighIndex: Int,
            swingLowIndex: Int,
            isPriorSession: Boolean = true
        ): FibonacciLevels {
            val p = (h + l + c) / 3.0
            val r = (h - l).coerceAtLeast(0.0)
            val isUptrend = swingHighIndex >= swingLowIndex
            val swingSpan = (swingHigh - swingLow).coerceAtLeast(0.0)
            val retracements = RETRACEMENT_RATIOS.map { (ratio, pctLabel) ->
                val price = if (isUptrend) {
                    swingHigh - swingSpan * ratio
                } else {
                    swingLow + swingSpan * ratio
                }
                FibRetracementLevel(
                    ratio = ratio,
                    label = "Fib $pctLabel",
                    price = price
                )
            }
            return FibonacciLevels(
                pivot = p,
                r1 = p + 0.382 * r,
                r2 = p + 0.618 * r,
                r3 = p + 1.000 * r,
                s1 = p - 0.382 * r,
                s2 = p - 0.618 * r,
                s3 = p - 1.000 * r,
                swingHigh = swingHigh,
                swingLow = swingLow,
                swingHighIndex = swingHighIndex,
                swingLowIndex = swingLowIndex,
                isUptrendSwing = isUptrend,
                retracements = retracements,
                isPriorSession = isPriorSession
            )
        }
    }
}

/**
 * Pure calculator for Camarilla Pivots (PP, H1–H4, L1–L4) and Fibonacci Pivots + Swing Retracements.
 */
object PivotLevelsCalculator {

    fun extractPriorSessionHlc(
        candles: List<Candle>,
        segment: MarketSegment?
    ): SessionHlc? {
        if (candles.size < 4) return null
        val grouped = LinkedHashMap<Long, MutableList<Candle>>()
        for (c in candles) {
            val dayKey = SessionCalendar.sessionDayKey(c.timestamp.toEpochMilli(), segment)
            grouped.getOrPut(dayKey) { mutableListOf() }.add(c)
        }
        val dayLists = grouped.values.toList()
        if (dayLists.size >= 2) {
            val priorDay = dayLists[dayLists.size - 2]
            val h = priorDay.maxOf { it.high }
            val l = priorDay.minOf { it.low }
            val c = priorDay.last().close
            if (h.isFinite() && l.isFinite() && c.isFinite() && h > l) {
                return SessionHlc(high = h, low = l, close = c, isPriorSession = true)
            }
        }
        // Single-session intraday fallback: use the first half of loaded bars as reference block
        val split = (candles.size / 2).coerceAtLeast(2)
        val ref = candles.subList(0, split)
        val h = ref.maxOf { it.high }
        val l = ref.minOf { it.low }
        val c = ref.last().close
        if (!h.isFinite() || !l.isFinite() || !c.isFinite() || abs(h - l) < 1e-9) return null
        return SessionHlc(high = h, low = l, close = c, isPriorSession = false)
    }

    fun computeCamarilla(
        candles: List<Candle>,
        segment: MarketSegment?
    ): CamarillaLevels? {
        val hlc = extractPriorSessionHlc(candles, segment) ?: return null
        return CamarillaLevels.fromHlc(
            h = hlc.high,
            l = hlc.low,
            c = hlc.close,
            isPriorSession = hlc.isPriorSession
        )
    }

    fun computeFibonacci(
        candles: List<Candle>,
        segment: MarketSegment?,
        swingLookback: Int = 80
    ): FibonacciLevels? {
        val hlc = extractPriorSessionHlc(candles, segment) ?: return null
        val start = (candles.size - swingLookback).coerceAtLeast(0)
        var hi = Double.NEGATIVE_INFINITY
        var lo = Double.POSITIVE_INFINITY
        var hiIdx = start
        var loIdx = start
        for (i in start until candles.size) {
            val c = candles[i]
            if (c.high > hi) {
                hi = c.high
                hiIdx = i
            }
            if (c.low < lo) {
                lo = c.low
                loIdx = i
            }
        }
        if (!hi.isFinite() || !lo.isFinite() || hi <= lo) {
            hi = hlc.high
            lo = hlc.low
            hiIdx = start
            loIdx = candles.lastIndex
        }
        return FibonacciLevels.fromHlcAndSwing(
            h = hlc.high,
            l = hlc.low,
            c = hlc.close,
            swingHigh = hi,
            swingLow = lo,
            swingHighIndex = hiIdx,
            swingLowIndex = loIdx,
            isPriorSession = hlc.isPriorSession
        )
    }
}
