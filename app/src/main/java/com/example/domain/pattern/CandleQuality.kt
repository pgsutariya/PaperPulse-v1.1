package com.example.domain.pattern

import com.example.domain.signal.Candle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class CandleDirection {
    BULLISH,
    BEARISH,
    DOJI
}

enum class CandleGrade {
    IMPULSE,
    SOLID,
    REJECTION,
    INDECISION
}

data class CandleMetrics(
    val direction: CandleDirection,
    val range: Double,
    val body: Double,
    val upperWick: Double,
    val lowerWick: Double,
    val bodyRatio: Double,
    val upperWickRatio: Double,
    val lowerWickRatio: Double,
    val closeLocation: Double,
    val relativeRange: Double,
    val grade: CandleGrade,
    val qualityScore: Int
)

/**
 * Pure-Kotlin candlestick anatomy & conviction evaluator for pattern detectors.
 */
object CandleQuality {

    private const val EPS = 1e-12
    private const val DEFAULT_DOJI_RATIO = 0.12

    fun analyze(candle: Candle, averageRange: Double? = null): CandleMetrics {
        val range = (candle.high - candle.low).coerceAtLeast(0.0)
        if (range <= EPS) {
            return CandleMetrics(
                direction = CandleDirection.DOJI,
                range = 0.0,
                body = 0.0,
                upperWick = 0.0,
                lowerWick = 0.0,
                bodyRatio = 0.0,
                upperWickRatio = 0.0,
                lowerWickRatio = 0.0,
                closeLocation = 0.5,
                relativeRange = 0.0,
                grade = CandleGrade.INDECISION,
                qualityScore = 0
            )
        }

        val body = abs(candle.close - candle.open)
        val upperWick = (candle.high - max(candle.open, candle.close)).coerceAtLeast(0.0)
        val lowerWick = (min(candle.open, candle.close) - candle.low).coerceAtLeast(0.0)

        val bodyRatio = (body / range).coerceIn(0.0, 1.0)
        val upperWickRatio = (upperWick / range).coerceIn(0.0, 1.0)
        val lowerWickRatio = (lowerWick / range).coerceIn(0.0, 1.0)
        val closeLocation = ((candle.close - candle.low) / range).coerceIn(0.0, 1.0)
        val relativeRange = if (averageRange != null && averageRange > EPS) {
            range / averageRange
        } else {
            1.0
        }

        val direction = when {
            bodyRatio <= DEFAULT_DOJI_RATIO -> CandleDirection.DOJI
            candle.close > candle.open -> CandleDirection.BULLISH
            else -> CandleDirection.BEARISH
        }

        val bodyFloor = max(body, range * 0.05)
        val bullishPin = lowerWickRatio >= 0.55 && lowerWick >= 2.0 * bodyFloor && upperWickRatio <= 0.25
        val bearishPin = upperWickRatio >= 0.55 && upperWick >= 2.0 * bodyFloor && lowerWickRatio <= 0.25

        val grade = when {
            bullishPin || bearishPin -> CandleGrade.REJECTION
            direction != CandleDirection.DOJI && bodyRatio >= 0.60 && relativeRange >= 1.10 -> CandleGrade.IMPULSE
            direction != CandleDirection.DOJI && bodyRatio >= 0.45 -> CandleGrade.SOLID
            else -> CandleGrade.INDECISION
        }

        val qualityScore = computeScore(
            direction = direction,
            grade = grade,
            bodyRatio = bodyRatio,
            upperWickRatio = upperWickRatio,
            lowerWickRatio = lowerWickRatio,
            closeLocation = closeLocation,
            relativeRange = relativeRange
        )

        return CandleMetrics(
            direction = direction,
            range = range,
            body = body,
            upperWick = upperWick,
            lowerWick = lowerWick,
            bodyRatio = bodyRatio,
            upperWickRatio = upperWickRatio,
            lowerWickRatio = lowerWickRatio,
            closeLocation = closeLocation,
            relativeRange = relativeRange,
            grade = grade,
            qualityScore = qualityScore
        )
    }

    /**
     * Mean `(high - low)` of the `lookback` bars strictly prior to `endIndex`
     * (falling back to `candles[0]` range if `endIndex <= 0`).
     */
    fun averageRange(
        candles: List<Candle>,
        endIndex: Int = candles.lastIndex,
        lookback: Int = 14
    ): Double {
        if (candles.isEmpty()) return 0.0
        val safeEnd = endIndex.coerceIn(0, candles.lastIndex)
        if (safeEnd == 0) return (candles[0].high - candles[0].low).coerceAtLeast(0.0)
        val safeLookback = lookback.coerceAtLeast(1)
        val start = (safeEnd - safeLookback).coerceAtLeast(0)
        var sum = 0.0
        for (i in start until safeEnd) {
            sum += (candles[i].high - candles[i].low).coerceAtLeast(0.0)
        }
        return sum / (safeEnd - start)
    }

    fun isStrongBullish(
        candle: Candle,
        averageRange: Double? = null,
        minBodyRatio: Double = 0.55
    ): Boolean {
        val m = analyze(candle, averageRange)
        return m.direction == CandleDirection.BULLISH &&
            m.bodyRatio >= minBodyRatio &&
            m.closeLocation >= 0.70 &&
            (averageRange == null || m.relativeRange >= 0.85)
    }

    fun isStrongBearish(
        candle: Candle,
        averageRange: Double? = null,
        minBodyRatio: Double = 0.55
    ): Boolean {
        val m = analyze(candle, averageRange)
        return m.direction == CandleDirection.BEARISH &&
            m.bodyRatio >= minBodyRatio &&
            m.closeLocation <= 0.30 &&
            (averageRange == null || m.relativeRange >= 0.85)
    }

    fun isBullishRejection(candle: Candle, minLowerWickRatio: Double = 0.55): Boolean {
        val m = analyze(candle)
        return m.range > EPS &&
            m.lowerWickRatio >= minLowerWickRatio &&
            m.upperWickRatio <= 0.25 &&
            m.closeLocation >= 0.55
    }

    fun isBearishRejection(candle: Candle, minUpperWickRatio: Double = 0.55): Boolean {
        val m = analyze(candle)
        return m.range > EPS &&
            m.upperWickRatio >= minUpperWickRatio &&
            m.lowerWickRatio <= 0.25 &&
            m.closeLocation <= 0.45
    }

    fun isBullishEngulfing(previous: Candle, current: Candle): Boolean {
        val prevBearish = previous.close < previous.open
        val currBullish = current.close > current.open
        if (!prevBearish || !currBullish) return false
        val prevBody = previous.open - previous.close
        val currBody = current.close - current.open
        return current.open <= previous.close + prevBody * 0.10 &&
            current.close >= previous.open &&
            currBody > prevBody
    }

    fun isBearishEngulfing(previous: Candle, current: Candle): Boolean {
        val prevBullish = previous.close > previous.open
        val currBearish = current.close < current.open
        if (!prevBullish || !currBearish) return false
        val prevBody = previous.close - previous.open
        val currBody = current.open - current.close
        return current.open >= previous.close - prevBody * 0.10 &&
            current.close <= previous.open &&
            currBody > prevBody
    }

    fun isDoji(candle: Candle, maxBodyRatio: Double = DEFAULT_DOJI_RATIO): Boolean {
        val range = candle.high - candle.low
        if (range <= EPS) return true
        return abs(candle.close - candle.open) / range <= maxBodyRatio
    }

    private fun computeScore(
        direction: CandleDirection,
        grade: CandleGrade,
        bodyRatio: Double,
        upperWickRatio: Double,
        lowerWickRatio: Double,
        closeLocation: Double,
        relativeRange: Double
    ): Int {
        val rangePoints = (relativeRange.coerceIn(0.3, 1.8) / 1.8) * 25.0
        if (grade == CandleGrade.REJECTION) {
            val dominantWick = max(upperWickRatio, lowerWickRatio)
            val opposingWick = min(upperWickRatio, lowerWickRatio)
            val wickPoints = dominantWick.coerceIn(0.0, 0.85) / 0.85 * 55.0
            val cleanliness = (1.0 - opposingWick.coerceIn(0.0, 0.5) / 0.5) * 20.0
            return (wickPoints + cleanliness + rangePoints).roundToInt().coerceIn(0, 100)
        }

        if (direction == CandleDirection.DOJI) {
            return (rangePoints * 0.6).roundToInt().coerceIn(0, 25)
        }

        val bodyPoints = bodyRatio * 45.0
        val closeConviction = if (direction == CandleDirection.BULLISH) closeLocation else (1.0 - closeLocation)
        val closePoints = closeConviction * 30.0
        return (bodyPoints + closePoints + rangePoints).roundToInt().coerceIn(0, 100)
    }
}
