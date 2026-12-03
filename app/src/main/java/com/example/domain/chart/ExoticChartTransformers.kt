package com.example.domain.chart

import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import java.time.Instant
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Supported candlestick series transformations rendered via Lightweight Charts.
 */
enum class ExoticChartType(val label: String, val shortLabel: String) {
    CANDLES("Candles", "OHLC"),
    HEIKIN_ASHI("Heikin Ashi", "HA"),
    RENKO("Renko", "Renko"),
    KAGI("Kagi", "Kagi"),
    POINT_AND_FIGURE("Point & Figure", "P&F")
}

/**
 * Pure-Kotlin OHLCV transformations for exotic chart types (Heikin Ashi, plain Renko, Kagi,
 * and Point & Figure).
 *
 * Every transformation returns strictly timestamp-monotonic [Candle]s with valid OHLC invariants
 * (`low <= min(open, close) <= max(open, close) <= high`) so they render natively through the
 * existing Lightweight Charts candlestick series without modifying `chart.html` or the JS bridge.
 */
object ExoticChartTransformers {

    /**
     * Dispatches [candles] to the requested [type] transformation.
     */
    fun transform(
        candles: List<Candle>,
        type: ExoticChartType,
        brickSize: Double? = null,
        reversalAmount: Double? = null,
        boxSize: Double? = null,
        reversalBoxes: Int = 3
    ): List<Candle> = when (type) {
        ExoticChartType.CANDLES -> candles
        ExoticChartType.HEIKIN_ASHI -> toHeikinAshi(candles)
        ExoticChartType.RENKO -> toRenko(candles, brickSize)
        ExoticChartType.KAGI -> toKagi(candles, reversalAmount)
        ExoticChartType.POINT_AND_FIGURE -> toPointAndFigure(candles, boxSize, reversalBoxes)
    }

    /**
     * Standard Heikin Ashi transformation preserving bar timestamps and volumes.
     */
    fun toHeikinAshi(candles: List<Candle>): List<Candle> {
        if (candles.isEmpty()) return emptyList()
        val out = ArrayList<Candle>(candles.size)
        var prevHaOpen = (candles[0].open + candles[0].close) * 0.5
        var prevHaClose = (candles[0].open + candles[0].high + candles[0].low + candles[0].close) * 0.25

        candles.forEachIndexed { idx, c ->
            val haClose = (c.open + c.high + c.low + c.close) * 0.25
            val haOpen = if (idx == 0) (c.open + c.close) * 0.5 else (prevHaOpen + prevHaClose) * 0.5
            val haHigh = max(c.high, max(haOpen, haClose))
            val haLow = min(c.low, min(haOpen, haClose))
            out += Candle(
                timestamp = c.timestamp,
                open = haOpen,
                high = haHigh,
                low = haLow,
                close = haClose,
                volume = c.volume,
                delta = c.delta
            )
            prevHaOpen = haOpen
            prevHaClose = haClose
        }
        return out
    }

    /**
     * Plain Renko brick series (independent of AI Renko Supertrend).
     *
     * Uses [brickSize] when supplied (`> 0`), otherwise derives a sensible brick size from ATR(14)
     * or `0.5%` of price. Emits strictly monotonic timestamps so Lightweight Charts renders consecutive
     * bricks cleanly.
     */
    fun toRenko(candles: List<Candle>, brickSize: Double? = null): List<Candle> {
        if (candles.isEmpty()) return emptyList()
        val brick = resolveStepSize(candles, brickSize, atrFraction = 0.75)
        if (brick <= 0.0) return candles

        val bricks = mutableListOf<Candle>()
        var anchor = floor(candles.first().close / brick) * brick
        var direction = 0 // +1 up, -1 down, 0 undecided
        var lastTsSec = candles.first().timestamp.epochSecond - 1L

        fun emitBrick(open: Double, close: Double, srcCandle: Candle) {
            val nextSec = max(srcCandle.timestamp.epochSecond, lastTsSec + 1L)
            lastTsSec = nextSec
            bricks += Candle(
                timestamp = Instant.ofEpochSecond(nextSec),
                open = open,
                high = max(open, close),
                low = min(open, close),
                close = close,
                volume = srcCandle.volume,
                delta = srcCandle.delta
            )
        }

        for (c in candles) {
            val price = c.close
            var safety = 0
            while (safety < 100) {
                safety++
                if (direction >= 0 && price >= anchor + brick) {
                    val next = anchor + brick
                    emitBrick(anchor, next, c)
                    anchor = next
                    direction = 1
                } else if (direction <= 0 && price <= anchor - brick) {
                    val next = anchor - brick
                    emitBrick(anchor, next, c)
                    anchor = next
                    direction = -1
                } else if (direction == 1 && price <= anchor - 2.0 * brick) {
                    // Classic Renko reversal requires 2 bricks in the opposite direction
                    val open = anchor - brick
                    val close = anchor - 2.0 * brick
                    emitBrick(open, close, c)
                    anchor = close
                    direction = -1
                } else if (direction == -1 && price >= anchor + 2.0 * brick) {
                    val open = anchor + brick
                    val close = anchor + 2.0 * brick
                    emitBrick(open, close, c)
                    anchor = close
                    direction = 1
                } else {
                    break
                }
            }
        }

        return if (bricks.isEmpty()) listOf(candles.last()) else bricks
    }

    /**
     * Kagi chart transformation into monotonic Yang (bullish) and Yin (bearish) reversal legs.
     *
     * A direction reversal occurs when closing price retraces by at least [reversalAmount] from
     * the current leg extreme. Each leg is emitted as a candlestick bar whose open/close define
     * the leg endpoints (`close > open` = Yang / bullish; `close < open` = Yin / bearish).
     */
    fun toKagi(candles: List<Candle>, reversalAmount: Double? = null): List<Candle> {
        if (candles.size < 2) return candles
        val rev = resolveStepSize(candles, reversalAmount, atrFraction = 1.2)
        if (rev <= 0.0) return candles

        val legs = mutableListOf<Candle>()
        var legStart = candles.first().close
        var extreme = legStart
        var direction = 0 // +1 up (Yang), -1 down (Yin)
        var legVolume = candles.first().volume
        var lastTsSec = candles.first().timestamp.epochSecond - 1L

        fun emitLeg(open: Double, close: Double, vol: Double, ts: Instant) {
            val nextSec = max(ts.epochSecond, lastTsSec + 1L)
            lastTsSec = nextSec
            legs += Candle(
                timestamp = Instant.ofEpochSecond(nextSec),
                open = open,
                high = max(open, close),
                low = min(open, close),
                close = close,
                volume = vol
            )
        }

        for (i in 1 until candles.size) {
            val c = candles[i]
            val p = c.close
            legVolume += c.volume
            when (direction) {
                0 -> {
                    if (p >= legStart + rev) {
                        direction = 1
                        extreme = p
                    } else if (p <= legStart - rev) {
                        direction = -1
                        extreme = p
                    }
                }
                1 -> {
                    if (p > extreme) {
                        extreme = p
                    } else if (p <= extreme - rev) {
                        emitLeg(legStart, extreme, legVolume, c.timestamp)
                        legStart = extreme
                        extreme = p
                        direction = -1
                        legVolume = c.volume
                    }
                }
                -1 -> {
                    if (p < extreme) {
                        extreme = p
                    } else if (p >= extreme + rev) {
                        emitLeg(legStart, extreme, legVolume, c.timestamp)
                        legStart = extreme
                        extreme = p
                        direction = 1
                        legVolume = c.volume
                    }
                }
            }
        }

        // Flush the active leg if movement occurred.
        if (direction != 0 && abs(extreme - legStart) > 1e-9) {
            emitLeg(legStart, extreme, legVolume, candles.last().timestamp)
        }

        return if (legs.isEmpty()) listOf(candles.last()) else legs
    }

    /**
     * Classic Point & Figure (P&F) transformation using fixed [boxSize] and [reversalBoxes]
     * (default 3-box reversal).
     *
     * Each X-column (rising) is rendered as a bullish candle (`open < close`) and each O-column
     * (falling) as a bearish candle (`open > close`) with strictly monotonic timestamps for
     * Lightweight Charts rendering.
     */
    fun toPointAndFigure(
        candles: List<Candle>,
        boxSize: Double? = null,
        reversalBoxes: Int = 3
    ): List<Candle> {
        if (candles.size < 2) return candles
        val box = resolveStepSize(candles, boxSize, atrFraction = 0.65)
        if (box <= 0.0) return candles
        val revDist = box * reversalBoxes.coerceAtLeast(1)

        val columns = mutableListOf<Candle>()
        var colStart = floor(candles.first().close / box) * box
        var colExtreme = colStart
        var direction = 0 // +1 = X column, -1 = O column
        var colVolume = candles.first().volume
        var lastTsSec = candles.first().timestamp.epochSecond - 1L

        fun emitColumn(open: Double, close: Double, vol: Double, ts: Instant) {
            val nextSec = max(ts.epochSecond, lastTsSec + 1L)
            lastTsSec = nextSec
            columns += Candle(
                timestamp = Instant.ofEpochSecond(nextSec),
                open = open,
                high = max(open, close),
                low = min(open, close),
                close = close,
                volume = vol
            )
        }

        for (i in 1 until candles.size) {
            val c = candles[i]
            val hiBox = floor(c.high / box) * box
            val loBox = floor(c.low / box) * box
            colVolume += c.volume

            when (direction) {
                0 -> {
                    if (hiBox >= colStart + box) {
                        direction = 1
                        colExtreme = hiBox
                    } else if (loBox <= colStart - box) {
                        direction = -1
                        colExtreme = loBox
                    }
                }
                1 -> { // X column (rising)
                    if (hiBox >= colExtreme + box) {
                        colExtreme = hiBox
                    } else if (loBox <= colExtreme - revDist) {
                        emitColumn(colStart, colExtreme, colVolume, c.timestamp)
                        colStart = colExtreme - box
                        colExtreme = loBox
                        direction = -1
                        colVolume = c.volume
                    }
                }
                -1 -> { // O column (falling)
                    if (loBox <= colExtreme - box) {
                        colExtreme = loBox
                    } else if (hiBox >= colExtreme + revDist) {
                        emitColumn(colStart, colExtreme, colVolume, c.timestamp)
                        colStart = colExtreme + box
                        colExtreme = hiBox
                        direction = 1
                        colVolume = c.volume
                    }
                }
            }
        }

        if (direction != 0 && abs(colExtreme - colStart) >= box * 0.5) {
            emitColumn(colStart, colExtreme, colVolume, candles.last().timestamp)
        }

        return if (columns.isEmpty()) listOf(candles.last()) else columns
    }

    private fun resolveStepSize(
        candles: List<Candle>,
        explicit: Double?,
        atrFraction: Double
    ): Double {
        if (explicit != null && explicit.isFinite() && explicit > 0.0) return explicit
        val atrSeries = TechnicalIndicators.atr(candles, 14).filterNotNull()
        val atrMean = atrSeries.takeLast(20).average().takeIf { it.isFinite() && it > 0.0 }
        if (atrMean != null) return (atrMean * atrFraction).coerceAtLeast(1e-6)
        val avgClose = candles.map { it.close }.average().takeIf { it.isFinite() && it > 0.0 } ?: 100.0
        return (avgClose * 0.005).coerceAtLeast(1e-6)
    }
}
