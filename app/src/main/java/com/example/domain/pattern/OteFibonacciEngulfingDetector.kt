package com.example.domain.pattern

import com.example.domain.analysis.OteFibConfig
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure geometry & rule evaluation for the 5-minute OTE Fibonacci (0.618 / 0.705 / 0.79) +
 * Engulfing strategy with EMA 21/50 trend & non-chop filtering and 1.00 swing-origin invalidation.
 *
 * Shared by both [OteFibonacciEngulfingDetector] (Signals -> Setups) and
 * `StrategyBacktesterEngine` (Signals -> Performance -> Strategy Backtester) so live setups and
 * walk-forward backtests use identical rules.
 */
data class OteFibonacciEvaluation(
    val side: TradeSide,
    val barIndex: Int,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val target3: Double,
    val riskDistance: Double,
    val swingOrigin: Double,
    val swingExtreme: Double,
    val level618: Double,
    val level705: Double,
    val level790: Double,
    val brokenLevel: Double,
    val bosBarIndex: Int,
    val originBarIndex: Int,
    val extremeBarIndex: Int,
    val atr14: Double,
    val confidenceScore: Int,
    val touchedSweetSpot705: Boolean,
    val reasons: List<String>
)

object OteFibonacciAnalyzer {

    private const val MIN_BARS = 55
    private const val CHOP_LOOKBACK = 16
    private const val MAX_EMA_CROSSES_IN_CHOP = 2
    private const val MIN_EMA_SEPARATION_ATR = 0.08
    private const val MIN_IMPULSE_ATR = 1.6
    private const val MIN_ENGULFING_BODY_RATIO = 0.45

    fun evaluateAtLastBar(
        candles: List<Candle>,
        ema21Series: List<Double?>? = null,
        ema50Series: List<Double?>? = null,
        atr14Series: List<Double?>? = null,
        config: OteFibConfig = OteFibConfig()
    ): OteFibonacciEvaluation? {
        if (candles.size < MIN_BARS) return null
        val cleanCfg = config.sanitized()
        val lastIdx = candles.lastIndex
        val closes = if (ema21Series == null || ema50Series == null) candles.map { it.close } else emptyList()
        val ema21 = ema21Series ?: TechnicalIndicators.ema(closes, 21)
        val ema50 = ema50Series ?: TechnicalIndicators.ema(closes, 50)
        val atr14 = atr14Series ?: TechnicalIndicators.atr(candles, 14)

        val e21 = ema21.getOrNull(lastIdx) ?: return null
        val e21Prev = ema21.getOrNull(lastIdx - 3) ?: return null
        val e50 = ema50.getOrNull(lastIdx) ?: return null
        val atr = atr14.getOrNull(lastIdx) ?: return null
        val curr = candles[lastIdx]
        val prev = candles[lastIdx - 1]
        if (atr <= 1e-9 || curr.close <= 1e-9) return null

        val sepAtr = abs(e21 - e50) / atr
        val chopStart = max(1, lastIdx - CHOP_LOOKBACK)
        var crossCount = 0
        for (idx in (chopStart + 1)..lastIdx) {
            val prevDiff = (ema21.getOrNull(idx - 1) ?: continue) - (ema50.getOrNull(idx - 1) ?: continue)
            val curDiff = (ema21.getOrNull(idx) ?: continue) - (ema50.getOrNull(idx) ?: continue)
            if ((prevDiff > 0.0 && curDiff < 0.0) || (prevDiff < 0.0 && curDiff > 0.0)) {
                crossCount++
            }
        }

        if (cleanCfg.requireTrendFilter) {
            // 1. Non-chop filter: reject oscillating EMA 21/50 whipsaw regimes and flat compression.
            if (sepAtr < MIN_EMA_SEPARATION_ATR) return null
            if (crossCount > MAX_EMA_CROSSES_IN_CHOP) return null
        }

        val trendLong = if (cleanCfg.requireTrendFilter) e21 > e50 && e21 >= e21Prev * 0.9998 else true
        val trendShort = if (cleanCfg.requireTrendFilter) e21 < e50 && e21 <= e21Prev * 1.0002 else true

        // 2. Strong engulfing candle confirmation on last closed bar.
        val currRange = (curr.high - curr.low).coerceAtLeast(1e-9)
        val currBody = abs(curr.close - curr.open)
        val bodyRatio = currBody / currRange
        if (bodyRatio < cleanCfg.minEngulfingBodyRatio) return null

        val bullishEngulfing = trendLong &&
            curr.close > curr.open &&
            prev.close < prev.open &&
            curr.close >= prev.open &&
            curr.open <= prev.close + currRange * 0.08 &&
            curr.close > prev.close

        val bearishEngulfing = trendShort &&
            curr.close < curr.open &&
            prev.close > prev.open &&
            curr.close <= prev.open &&
            curr.open >= prev.close - currRange * 0.08 &&
            curr.close < prev.close

        return when {
            bullishEngulfing -> evaluateLong(candles, lastIdx, atr, sepAtr, crossCount, bodyRatio, cleanCfg)
            bearishEngulfing -> evaluateShort(candles, lastIdx, atr, sepAtr, crossCount, bodyRatio, cleanCfg)
            else -> null
        }
    }

    private fun evaluateLong(
        candles: List<Candle>,
        lastIdx: Int,
        atr: Double,
        sepAtr: Double,
        crossCount: Int,
        bodyRatio: Double,
        config: OteFibConfig
    ): OteFibonacciEvaluation? {
        val searchExtremeStart = max(6, lastIdx - 16)
        val searchExtremeEnd = lastIdx - 2
        if (searchExtremeStart > searchExtremeEnd) return null

        var extremeIdx = -1
        var extremeHigh = Double.NEGATIVE_INFINITY
        for (i in searchExtremeStart..searchExtremeEnd) {
            if (candles[i].high > extremeHigh) {
                extremeHigh = candles[i].high
                extremeIdx = i
            }
        }
        if (extremeIdx <= 3) return null

        var originIdx = -1
        var originLow = Double.POSITIVE_INFINITY
        var structHighPivotIdx = -1
        var structureHigh = Double.NEGATIVE_INFINITY
        var bosBarIdx = -1

        val pivotSearchStart = max(1, extremeIdx - 18)
        for (p in (extremeIdx - 2) downTo pivotSearchStart) {
            val left = candles[p - 1].high
            val right = candles[p + 1].high
            val pivotHigh = candles[p].high
            if (pivotHigh >= left && pivotHigh >= right && pivotHigh < extremeHigh) {
                var candidateOriginIdx = -1
                var candidateOriginLow = Double.POSITIVE_INFINITY
                for (k in (p + 1) until extremeIdx) {
                    if (candles[k].low < candidateOriginLow) {
                        candidateOriginLow = candles[k].low
                        candidateOriginIdx = k
                    }
                }
                if (candidateOriginIdx > p && (pivotHigh - candidateOriginLow) >= 0.30 * atr) {
                    var candidateBos = -1
                    for (b in candidateOriginIdx..extremeIdx) {
                        if (candles[b].close > pivotHigh) {
                            candidateBos = b
                            break
                        }
                    }
                    if (candidateBos >= 0) {
                        structHighPivotIdx = p
                        structureHigh = pivotHigh
                        originIdx = candidateOriginIdx
                        originLow = candidateOriginLow
                        bosBarIdx = candidateBos
                        break
                    }
                }
            }
        }
        if (structHighPivotIdx < 0 || originIdx <= 1 || bosBarIdx < 0) return null

        val impulseRange = extremeHigh - originLow
        if (impulseRange < MIN_IMPULSE_ATR * atr) return null

        // Fibonacci retracement from Swing Low (1.00 = originLow) -> Swing High (0.00 = extremeHigh).
        val level618 = extremeHigh - config.fibLow * impulseRange
        val level705 = extremeHigh - config.fibMid * impulseRange
        val level790 = extremeHigh - config.fibHigh * impulseRange

        // Ensure pullback stayed structurally intact above 1.00 origin and reached inside the OTE pocket.
        var minPullbackLow = Double.POSITIVE_INFINITY
        for (k in (extremeIdx + 1)..lastIdx) {
            val bar = candles[k]
            if (bar.close < originLow) return null
            if (bar.low < minPullbackLow) minPullbackLow = bar.low
        }
        if (minPullbackLow < originLow - 0.05 * atr) return null

        val curr = candles[lastIdx]
        val prev = candles[lastIdx - 1]
        val tol = 0.15 * atr
        val touchedZone = (curr.low <= level618 && curr.low >= level790 - tol) ||
            (prev.low <= level618 && prev.low >= level790 - tol)
        if (!touchedZone) return null
        if (curr.close < level790 - 0.05 * atr || curr.close > extremeHigh - 0.30 * impulseRange) return null

        val entry = curr.close
        val stopLoss = min(originLow, minPullbackLow) - 0.15 * atr
        val risk = entry - stopLoss
        if (risk <= 0.25 * atr || risk > entry * 0.08) return null

        val target1 = entry + config.riskRewardRatio * risk
        val target2 = entry + (config.riskRewardRatio + 1.0) * risk
        val target3 = entry + (config.riskRewardRatio + 2.0) * risk
        val touched705 = curr.low <= level705 || prev.low <= level705
        val conf = scoreConfidence(
            touched705 = touched705,
            bodyRatio = bodyRatio,
            sepAtr = sepAtr,
            crossCount = crossCount,
            impulseAtr = impulseRange / atr
        )

        return OteFibonacciEvaluation(
            side = TradeSide.LONG,
            barIndex = lastIdx,
            entryPrice = entry,
            stopLoss = stopLoss,
            target1 = target1,
            target2 = target2,
            target3 = target3,
            riskDistance = risk,
            swingOrigin = originLow,
            swingExtreme = extremeHigh,
            level618 = level618,
            level705 = level705,
            level790 = level790,
            brokenLevel = structureHigh,
            bosBarIndex = bosBarIdx,
            originBarIndex = originIdx,
            extremeBarIndex = extremeIdx,
            atr14 = atr,
            confidenceScore = conf,
            touchedSweetSpot705 = touched705,
            reasons = listOf(
                "Uptrend filter: EMA 21 > EMA 50 (${String.format(Locale.US, "%.2f", sepAtr)}x ATR, crosses=$crossCount)",
                "BoS confirmed above swing high ${fmtLevel(structureHigh)} → impulse ${fmtLevel(originLow)}→${fmtLevel(extremeHigh)}",
                "OTE Golden Zone: 0.618=${fmtLevel(level618)}, 0.705=${fmtLevel(level705)}, 0.79=${fmtLevel(level790)}" +
                    if (touched705) " (0.705 sweet-spot tapped)" else "",
                "Bullish engulfing (${(bodyRatio * 100).roundToInt()}% body) rejecting inside OTE pocket",
                "Protected 1.00 swing SL ${fmtLevel(stopLoss)} • T1 1:2R (${fmtLevel(target1)}), T2 1:3R (${fmtLevel(target2)})"
            )
        )
    }

    private fun evaluateShort(
        candles: List<Candle>,
        lastIdx: Int,
        atr: Double,
        sepAtr: Double,
        crossCount: Int,
        bodyRatio: Double,
        config: OteFibConfig
    ): OteFibonacciEvaluation? {
        val searchExtremeStart = max(6, lastIdx - 16)
        val searchExtremeEnd = lastIdx - 2
        if (searchExtremeStart > searchExtremeEnd) return null

        var extremeIdx = -1
        var extremeLow = Double.POSITIVE_INFINITY
        for (i in searchExtremeStart..searchExtremeEnd) {
            if (candles[i].low < extremeLow) {
                extremeLow = candles[i].low
                extremeIdx = i
            }
        }
        if (extremeIdx <= 3) return null

        var originIdx = -1
        var originHigh = Double.NEGATIVE_INFINITY
        var structLowPivotIdx = -1
        var structureLow = Double.POSITIVE_INFINITY
        var bosBarIdx = -1

        val pivotSearchStart = max(1, extremeIdx - 18)
        for (p in (extremeIdx - 2) downTo pivotSearchStart) {
            val left = candles[p - 1].low
            val right = candles[p + 1].low
            val pivotLow = candles[p].low
            if (pivotLow <= left && pivotLow <= right && pivotLow > extremeLow) {
                var candidateOriginIdx = -1
                var candidateOriginHigh = Double.NEGATIVE_INFINITY
                for (k in (p + 1) until extremeIdx) {
                    if (candles[k].high > candidateOriginHigh) {
                        candidateOriginHigh = candles[k].high
                        candidateOriginIdx = k
                    }
                }
                if (candidateOriginIdx > p && (candidateOriginHigh - pivotLow) >= 0.30 * atr) {
                    var candidateBos = -1
                    for (b in candidateOriginIdx..extremeIdx) {
                        if (candles[b].close < pivotLow) {
                            candidateBos = b
                            break
                        }
                    }
                    if (candidateBos >= 0) {
                        structLowPivotIdx = p
                        structureLow = pivotLow
                        originIdx = candidateOriginIdx
                        originHigh = candidateOriginHigh
                        bosBarIdx = candidateBos
                        break
                    }
                }
            }
        }
        if (structLowPivotIdx < 0 || originIdx <= 1 || bosBarIdx < 0) return null

        val impulseRange = originHigh - extremeLow
        if (impulseRange < MIN_IMPULSE_ATR * atr) return null

        // Fibonacci retracement from Swing High (1.00 = originHigh) -> Swing Low (0.00 = extremeLow).
        val level618 = extremeLow + config.fibLow * impulseRange
        val level705 = extremeLow + config.fibMid * impulseRange
        val level790 = extremeLow + config.fibHigh * impulseRange

        var maxPullbackHigh = Double.NEGATIVE_INFINITY
        for (k in (extremeIdx + 1)..lastIdx) {
            val bar = candles[k]
            if (bar.close > originHigh) return null
            if (bar.high > maxPullbackHigh) maxPullbackHigh = bar.high
        }
        if (maxPullbackHigh > originHigh + 0.05 * atr) return null

        val curr = candles[lastIdx]
        val prev = candles[lastIdx - 1]
        val tol = 0.15 * atr
        val touchedZone = (curr.high >= level618 && curr.high <= level790 + tol) ||
            (prev.high >= level618 && prev.high <= level790 + tol)
        if (!touchedZone) return null
        if (curr.close > level790 + 0.05 * atr || curr.close < extremeLow + 0.30 * impulseRange) return null

        val entry = curr.close
        val stopLoss = max(originHigh, maxPullbackHigh) + 0.15 * atr
        val risk = stopLoss - entry
        if (risk <= 0.25 * atr || risk > entry * 0.08) return null

        val target1 = entry - config.riskRewardRatio * risk
        val target2 = entry - (config.riskRewardRatio + 1.0) * risk
        val target3 = entry - (config.riskRewardRatio + 2.0) * risk
        val touched705 = curr.high >= level705 || prev.high >= level705
        val conf = scoreConfidence(
            touched705 = touched705,
            bodyRatio = bodyRatio,
            sepAtr = sepAtr,
            crossCount = crossCount,
            impulseAtr = impulseRange / atr
        )

        return OteFibonacciEvaluation(
            side = TradeSide.SHORT,
            barIndex = lastIdx,
            entryPrice = entry,
            stopLoss = stopLoss,
            target1 = target1,
            target2 = target2,
            target3 = target3,
            riskDistance = risk,
            swingOrigin = originHigh,
            swingExtreme = extremeLow,
            level618 = level618,
            level705 = level705,
            level790 = level790,
            brokenLevel = structureLow,
            bosBarIndex = bosBarIdx,
            originBarIndex = originIdx,
            extremeBarIndex = extremeIdx,
            atr14 = atr,
            confidenceScore = conf,
            touchedSweetSpot705 = touched705,
            reasons = listOf(
                "Downtrend filter: EMA 21 < EMA 50 (${String.format(Locale.US, "%.2f", sepAtr)}x ATR, crosses=$crossCount)",
                "BoS confirmed below swing low ${fmtLevel(structureLow)} → impulse ${fmtLevel(originHigh)}→${fmtLevel(extremeLow)}",
                "OTE Golden Zone: 0.618=${fmtLevel(level618)}, 0.705=${fmtLevel(level705)}, 0.79=${fmtLevel(level790)}" +
                    if (touched705) " (0.705 sweet-spot tapped)" else "",
                "Bearish engulfing (${(bodyRatio * 100).roundToInt()}% body) rejecting inside OTE pocket",
                "Protected 1.00 swing SL ${fmtLevel(stopLoss)} • T1 1:2R (${fmtLevel(target1)}), T2 1:3R (${fmtLevel(target2)})"
            )
        )
    }

    private fun scoreConfidence(
        touched705: Boolean,
        bodyRatio: Double,
        sepAtr: Double,
        crossCount: Int,
        impulseAtr: Double
    ): Int {
        var score = 68
        if (touched705) score += 6
        if (bodyRatio >= 0.65) score += 5 else if (bodyRatio >= 0.52) score += 3
        if (sepAtr >= 0.45) score += 5 else if (sepAtr >= 0.22) score += 3
        if (crossCount == 0) score += 5
        if (impulseAtr >= 2.5) score += 3
        return score.coerceIn(66, 92)
    }

    /**
     * Scans backwards from `candles.lastIndex` up to [maxLookbackBars] to locate the most recent
     * confirmed OTE Fibonacci + Engulfing setup without looking ahead past the end of [candles].
     */
    fun findMostRecent(
        candles: List<Candle>,
        maxLookbackBars: Int = 24,
        config: OteFibConfig = OteFibConfig()
    ): OteFibonacciEvaluation? {
        if (candles.size < 55) return null
        val minEnd = max(54, candles.lastIndex - maxLookbackBars.coerceAtLeast(0))
        for (endIdx in candles.lastIndex downTo minEnd) {
            val slice = if (endIdx == candles.lastIndex) candles else candles.subList(0, endIdx + 1)
            val eval = evaluateAtLastBar(slice, config = config)
            if (eval != null) return eval
        }
        return null
    }

    private fun fmtLevel(v: Double): String = when {
        abs(v) >= 1000.0 -> String.format(Locale.US, "%.2f", v)
        abs(v) >= 10.0 -> String.format(Locale.US, "%.2f", v)
        else -> String.format(Locale.US, "%.4f", v)
    }
}

class OteFibonacciEngulfingDetector : PatternDetector {
    override val patternType: PatternType = PatternType.OTE_FIB_ENGULFING
    override val supportedTimeframes: Set<Timeframe> = setOf(Timeframe.M5, Timeframe.M15)

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        val candles = context.closedCandles
        val eval = OteFibonacciAnalyzer.evaluateAtLastBar(candles) ?: return PatternDetectionResult()
        val lastBar = candles[eval.barIndex]
        val ts = lastBar.timestamp.toEpochMilli()
        val originTs = candles[eval.originBarIndex].timestamp.toEpochMilli()

        val zone = PatternZone(
            id = "${patternType.name}_${context.symbol}_${context.timeframe.name}_${eval.side.name}_$ts",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = patternType,
            side = eval.side,
            high = max(eval.level618, eval.level790),
            low = min(eval.level618, eval.level790),
            startTimeMillis = originTs,
            endTimeMillis = ts + context.timeframe.durationMillis * 4L,
            label = "OTE 0.618–0.79 (${if (eval.side == TradeSide.LONG) "BUY" else "SELL"})",
            colorHex = "#F59E0B"
        )

        val signal = PatternSignal(
            id = "${patternType.name}_${context.symbol}_${context.timeframe.name}_${eval.side.name}_$ts",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = patternType,
            side = eval.side,
            barIndex = eval.barIndex,
            signalTimestampMillis = ts,
            entryPrice = eval.entryPrice,
            stopLoss = eval.stopLoss,
            target1 = eval.target1,
            target2 = eval.target2,
            target3 = eval.target3,
            riskDistance = eval.riskDistance,
            riskPercent = (eval.riskDistance / eval.entryPrice) * 100.0,
            confidenceScore = eval.confidenceScore,
            zone = zone,
            reasons = eval.reasons
        )

        return PatternDetectionResult(
            signals = listOf(signal),
            zones = listOf(zone)
        )
    }
}
