package com.example.domain.pattern

import com.example.domain.signal.Candle

enum class SwingType {
    HIGH,
    LOW
}

data class SwingPoint(
    val index: Int,
    val type: SwingType,
    val price: Double,
    val timestampMillis: Long,
    val strength: Int
)

enum class MarketStructureState {
    BULLISH,
    BEARISH,
    RANGING
}

enum class StructureBreakDirection {
    BULLISH,
    BEARISH
}

data class StructureBreak(
    val index: Int,
    val direction: StructureBreakDirection,
    val brokenSwing: SwingPoint,
    val breakClose: Double,
    val timestampMillis: Long
)

/**
 * Pure-Kotlin fractal swing & Break-of-Structure (BoS) detector.
 *
 * A swing at index `i` is only confirmed once `rightBars` subsequent closed bars exist,
 * preventing lookahead bias and equal-level duplicate pivots.
 */
object SwingDetector {

    fun detectSwings(
        candles: List<Candle>,
        leftBars: Int = 2,
        rightBars: Int = 2
    ): List<SwingPoint> {
        val left = leftBars.coerceAtLeast(1)
        val right = rightBars.coerceAtLeast(1)
        if (candles.size < left + right + 1) return emptyList()

        val strength = minOf(left, right)
        val swings = mutableListOf<SwingPoint>()
        val lastCandidate = candles.size - right - 1

        for (i in left..lastCandidate) {
            val pivot = candles[i]
            val ts = pivot.timestamp.toEpochMilli()

            var isHigh = true
            for (j in (i - left) until i) {
                if (pivot.high <= candles[j].high) {
                    isHigh = false
                    break
                }
            }
            if (isHigh) {
                for (j in (i + 1)..(i + right)) {
                    if (pivot.high < candles[j].high) {
                        isHigh = false
                        break
                    }
                }
            }
            if (isHigh) {
                swings += SwingPoint(
                    index = i,
                    type = SwingType.HIGH,
                    price = pivot.high,
                    timestampMillis = ts,
                    strength = strength
                )
            }

            var isLow = true
            for (j in (i - left) until i) {
                if (pivot.low >= candles[j].low) {
                    isLow = false
                    break
                }
            }
            if (isLow) {
                for (j in (i + 1)..(i + right)) {
                    if (pivot.low > candles[j].low) {
                        isLow = false
                        break
                    }
                }
            }
            if (isLow) {
                swings += SwingPoint(
                    index = i,
                    type = SwingType.LOW,
                    price = pivot.low,
                    timestampMillis = ts,
                    strength = strength
                )
            }
        }

        return swings
    }

    fun detectSwingHighs(
        candles: List<Candle>,
        leftBars: Int = 2,
        rightBars: Int = 2
    ): List<SwingPoint> = detectSwings(candles, leftBars, rightBars).filter { it.type == SwingType.HIGH }

    fun detectSwingLows(
        candles: List<Candle>,
        leftBars: Int = 2,
        rightBars: Int = 2
    ): List<SwingPoint> = detectSwings(candles, leftBars, rightBars).filter { it.type == SwingType.LOW }

    fun latestSwingHigh(
        candles: List<Candle>,
        leftBars: Int = 2,
        rightBars: Int = 2
    ): SwingPoint? = detectSwingHighs(candles, leftBars, rightBars).lastOrNull()

    fun latestSwingLow(
        candles: List<Candle>,
        leftBars: Int = 2,
        rightBars: Int = 2
    ): SwingPoint? = detectSwingLows(candles, leftBars, rightBars).lastOrNull()

    /**
     * Classifies market structure from the last two swing highs and last two swing lows:
     * - HH + HL -> BULLISH
     * - LH + LL -> BEARISH
     * - Mixed or insufficient pivots -> RANGING
     */
    fun classifyStructure(swings: List<SwingPoint>): MarketStructureState {
        val highs = swings.filter { it.type == SwingType.HIGH }
        val lows = swings.filter { it.type == SwingType.LOW }
        if (highs.size < 2 || lows.size < 2) return MarketStructureState.RANGING

        val prevHigh = highs[highs.size - 2].price
        val lastHigh = highs[highs.size - 1].price
        val prevLow = lows[lows.size - 2].price
        val lastLow = lows[lows.size - 1].price

        return when {
            lastHigh > prevHigh && lastLow > prevLow -> MarketStructureState.BULLISH
            lastHigh < prevHigh && lastLow < prevLow -> MarketStructureState.BEARISH
            else -> MarketStructureState.RANGING
        }
    }

    /**
     * Detects chronological candle-close Breaks of Structure (BoS) strictly against already-confirmed
     * swings (`swing.index + rightBars <= barIndex`). Each swing can only trigger one BoS event.
     */
    fun detectBreakOfStructure(
        candles: List<Candle>,
        leftBars: Int = 2,
        rightBars: Int = 2
    ): List<StructureBreak> {
        val right = rightBars.coerceAtLeast(1)
        val swings = detectSwings(candles, leftBars, right)
        if (swings.isEmpty()) return emptyList()

        val breaks = mutableListOf<StructureBreak>()
        var swingCursor = 0
        var activeHigh: SwingPoint? = null
        var activeLow: SwingPoint? = null
        var highBroken = false
        var lowBroken = false

        for (i in candles.indices) {
            while (swingCursor < swings.size && swings[swingCursor].index + right <= i) {
                val confirmed = swings[swingCursor]
                if (confirmed.type == SwingType.HIGH) {
                    activeHigh = confirmed
                    highBroken = false
                } else {
                    activeLow = confirmed
                    lowBroken = false
                }
                swingCursor++
            }

            val close = candles[i].close
            val ts = candles[i].timestamp.toEpochMilli()

            val h = activeHigh
            if (h != null && !highBroken && close > h.price) {
                breaks += StructureBreak(
                    index = i,
                    direction = StructureBreakDirection.BULLISH,
                    brokenSwing = h,
                    breakClose = close,
                    timestampMillis = ts
                )
                highBroken = true
            }

            val l = activeLow
            if (l != null && !lowBroken && close < l.price) {
                breaks += StructureBreak(
                    index = i,
                    direction = StructureBreakDirection.BEARISH,
                    brokenSwing = l,
                    breakClose = close,
                    timestampMillis = ts
                )
                lowBroken = true
            }
        }

        return breaks
    }
}
