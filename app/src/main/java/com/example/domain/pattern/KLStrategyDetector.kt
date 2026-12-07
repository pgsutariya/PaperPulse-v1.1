package com.example.domain.pattern

import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class KLStrategyConfig(
    val swingLeftBars: Int = 2,
    val swingRightBars: Int = 2,
    val clusterAtrTolerance: Double = 0.40,
    val zoneThicknessAtr: Double = 0.30,
    val maxLookbackBars: Int = 60,
    val riskRewardT1: Double = 2.0,
    val riskRewardT2: Double = 3.0
)

/**
 * KL Strategy Detector — strictly 30-minute (`Timeframe.M30`), strictly bearish-only (`TradeSide.SHORT`).
 *
 * Identifies confirmed Key Level (KL) resistance from swing highs, waits for price to tap or sweep
 * the resistance band and close back below with bearish candle confirmation (rejection pinbar,
 * bearish engulfing, or strong bearish close), and calculates a micro stop-loss above the sweep high.
 */
class KLStrategyDetector(
    private val config: KLStrategyConfig = KLStrategyConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.KL_STRATEGY
    override val supportedTimeframes: Set<Timeframe> = setOf(Timeframe.M30)

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe != Timeframe.M30) return PatternDetectionResult()
        val candles = context.closedCandles
        val minRequired = config.swingLeftBars + config.swingRightBars + 4
        if (candles.size < minRequired) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val prev = candles[lastIdx - 1]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(last.close * 0.001)
        val atr = TechnicalIndicators.atr(candles, 14).lastOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?: avgRange

        // Detect confirmed swing highs strictly prior to the trigger bar
        val swingHighs = SwingDetector.detectSwingHighs(
            candles = candles,
            leftBars = config.swingLeftBars,
            rightBars = config.swingRightBars
        ).filter { swing ->
            swing.index <= lastIdx - config.swingRightBars - 1 &&
                (lastIdx - swing.index) <= config.maxLookbackBars
        }
        if (swingHighs.isEmpty()) return PatternDetectionResult()

        // Cluster nearby swing highs into Key Level resistance bands
        val tolerance = atr * config.clusterAtrTolerance
        val clusters = mutableListOf<MutableList<SwingPoint>>()
        for (swing in swingHighs) {
            val existing = clusters.firstOrNull { cluster ->
                val anchor = cluster.map { it.price }.average()
                abs(swing.price - anchor) <= tolerance
            }
            if (existing != null) {
                existing += swing
            } else {
                clusters += mutableListOf(swing)
            }
        }

        // Convert clusters to resistance zones, prioritizing multi-touch / most relevant KL near price
        val zones = clusters.map { cluster ->
            val klHigh = cluster.maxOf { it.price }
            val clusterMin = cluster.minOf { it.price }
            val klLow = min(clusterMin, klHigh - atr * config.zoneThicknessAtr)
            val startTs = cluster.minOf { it.timestampMillis }
            val touches = cluster.size
            PatternZone(
                id = "${PatternType.KL_STRATEGY.name}_${context.symbol}_${context.timeframe.name}_SHORT_$startTs",
                symbol = context.symbol,
                segment = context.segment,
                timeframe = context.timeframe,
                patternType = PatternType.KL_STRATEGY,
                side = TradeSide.SHORT,
                high = klHigh,
                low = klLow,
                startTimeMillis = startTs,
                endTimeMillis = last.timestamp.toEpochMilli(),
                label = if (touches > 1) "KL Res (${touches}x)" else "KL Res",
                colorHex = "#EF5350",
                isInvalidated = false
            )
        }

        // Pick the KL zone tapped or swept by the latest closed candle
        val matchedZone = zones
            .filter { zone -> last.high >= zone.low && last.close < zone.high }
            .maxByOrNull { zone ->
                val isSweep = if (last.high > zone.high) 1 else 0
                isSweep * 10_000.0 + zone.high
            }
            ?: return PatternDetectionResult(zones = zones)

        // Require bearish candle confirmation
        val isRejection = CandleQuality.isBearishRejection(last)
        val isEngulfing = CandleQuality.isBearishEngulfing(prev, last)
        val isStrongBear = CandleQuality.isStrongBearish(last, averageRange = avgRange)
        if (!isRejection && !isEngulfing && !isStrongBear) {
            return PatternDetectionResult(zones = zones)
        }

        val isLiquiditySweep = last.high > matchedZone.high && last.close < matchedZone.high
        val trend = TrendFilter.assess(candles)
        // Avoid shorting into a strong bullish trend unless price executed an outright liquidity sweep
        if (trend.bias == TrendBias.BULLISH && !isLiquiditySweep) {
            return PatternDetectionResult(zones = zones)
        }

        val profile = MicroSLCalculator.resolveProfile(context.symbol, context.segment)
        val slResult = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = TradeSide.SHORT,
                entryPrice = last.close,
                structureExtreme = max(last.high, matchedZone.high),
                atr = atr,
                profile = profile,
                riskRewardT1 = config.riskRewardT1,
                riskRewardT2 = config.riskRewardT2
            )
        )

        val candleMetrics = CandleQuality.analyze(last, avgRange)
        val confidence = buildConfidence(
            candleScore = candleMetrics.qualityScore,
            isLiquiditySweep = isLiquiditySweep,
            isBearishTrend = trend.bias == TrendBias.BEARISH,
            isEngulfing = isEngulfing
        )

        val reasons = buildList {
            if (isLiquiditySweep) {
                add("30m KL liquidity sweep above resistance (${fmt(matchedZone.high)}) and close back inside")
            } else {
                add("30m KL resistance rejection inside zone ${fmt(matchedZone.low)}–${fmt(matchedZone.high)}")
            }
            when {
                isRejection -> add("Bearish rejection pinbar confirmation (score ${candleMetrics.qualityScore})")
                isEngulfing -> add("Bearish engulfing confirmation at Key Level")
                else -> add("Strong bearish displacement candle below KL")
            }
            add("Trend filter: ${trend.bias.name} • Micro SL ${fmt(slResult.stopLoss)} (${profile.name})")
        }

        val tsMillis = last.timestamp.toEpochMilli()
        val signal = PatternSignal(
            id = "${PatternType.KL_STRATEGY.name}_${context.symbol}_${context.timeframe.name}_SHORT_${tsMillis}_E1",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.KL_STRATEGY,
            side = TradeSide.SHORT,
            barIndex = lastIdx,
            signalTimestampMillis = tsMillis,
            entryPrice = last.close,
            stopLoss = slResult.stopLoss,
            target1 = slResult.target1,
            target2 = slResult.target2,
            target3 = slResult.target3,
            riskDistance = slResult.riskDistance,
            riskPercent = slResult.riskPercent,
            confidenceScore = confidence,
            isSecondEntry = false,
            zone = matchedZone,
            reasons = reasons
        )

        return PatternDetectionResult(
            signals = listOf(signal),
            zones = zones
        )
    }

    private fun buildConfidence(
        candleScore: Int,
        isLiquiditySweep: Boolean,
        isBearishTrend: Boolean,
        isEngulfing: Boolean
    ): Int {
        var score = 50 + (candleScore * 0.25).toInt()
        if (isLiquiditySweep) score += 12
        if (isBearishTrend) score += 10
        if (isEngulfing) score += 6
        return score.coerceIn(40, 95)
    }

    private fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.2f", v)
}
