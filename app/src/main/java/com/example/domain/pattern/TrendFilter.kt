package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import kotlin.math.abs

enum class TrendBias {
    BULLISH,
    BEARISH,
    NEUTRAL
}

data class TrendFilterConfig(
    val fastEmaPeriod: Int = 20,
    val slowEmaPeriod: Int = 50,
    val slopeLookback: Int = 5,
    val swingLeftBars: Int = 2,
    val swingRightBars: Int = 2,
    val minEmaSeparationPct: Double = 0.05
)

data class TrendAssessment(
    val bias: TrendBias,
    val fastEma: Double?,
    val slowEma: Double?,
    val emaSeparationPct: Double,
    val slowEmaSlopePct: Double,
    val structureState: MarketStructureState,
    val strengthScore: Int,
    val allowsLong: Boolean,
    val allowsShort: Boolean
)

/**
 * Pure-Kotlin multi-factor trend bias filter combining EMA alignment, slow-EMA slope,
 * price location, and confirmed swing market structure.
 */
object TrendFilter {

    fun assess(
        candles: List<Candle>,
        config: TrendFilterConfig = TrendFilterConfig()
    ): TrendAssessment {
        val fastPeriod = config.fastEmaPeriod.coerceAtLeast(2)
        val slowPeriod = config.slowEmaPeriod.coerceAtLeast(fastPeriod + 1)
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        val structure = SwingDetector.classifyStructure(swings)

        if (candles.size < slowPeriod) {
            val fallbackBias = when (structure) {
                MarketStructureState.BULLISH -> TrendBias.BULLISH
                MarketStructureState.BEARISH -> TrendBias.BEARISH
                MarketStructureState.RANGING -> TrendBias.NEUTRAL
            }
            return TrendAssessment(
                bias = fallbackBias,
                fastEma = null,
                slowEma = null,
                emaSeparationPct = 0.0,
                slowEmaSlopePct = 0.0,
                structureState = structure,
                strengthScore = if (fallbackBias == TrendBias.NEUTRAL) 0 else 40,
                allowsLong = fallbackBias == TrendBias.BULLISH,
                allowsShort = fallbackBias == TrendBias.BEARISH
            )
        }

        val closes = candles.map { it.close }
        val fastSeries = TechnicalIndicators.ema(closes, fastPeriod)
        val slowSeries = TechnicalIndicators.ema(closes, slowPeriod)

        val lastIdx = candles.lastIndex
        val lastClose = closes[lastIdx]
        val fastNow = fastSeries[lastIdx]
        val slowNow = slowSeries[lastIdx]

        if (fastNow == null || slowNow == null || abs(slowNow) < 1e-12) {
            return TrendAssessment(
                bias = TrendBias.NEUTRAL,
                fastEma = fastNow,
                slowEma = slowNow,
                emaSeparationPct = 0.0,
                slowEmaSlopePct = 0.0,
                structureState = structure,
                strengthScore = 0,
                allowsLong = false,
                allowsShort = false
            )
        }

        val sepPct = ((fastNow - slowNow) / slowNow) * 100.0
        val slopeIdx = (lastIdx - config.slopeLookback.coerceAtLeast(1)).coerceAtLeast(slowPeriod - 1)
        val slowPrior = slowSeries[slopeIdx] ?: slowNow
        val slopePct = if (abs(slowPrior) > 1e-12) ((slowNow - slowPrior) / slowPrior) * 100.0 else 0.0

        val hasSeparation = abs(sepPct) >= config.minEmaSeparationPct
        val bullishEma = fastNow > slowNow && hasSeparation && lastClose >= slowNow &&
            (slopePct >= 0.0 || (structure == MarketStructureState.BULLISH && lastClose > fastNow))
        val bearishEma = fastNow < slowNow && hasSeparation && lastClose <= slowNow &&
            (slopePct <= 0.0 || (structure == MarketStructureState.BEARISH && lastClose < fastNow))

        val bias = when {
            bullishEma && structure != MarketStructureState.BEARISH -> TrendBias.BULLISH
            bearishEma && structure != MarketStructureState.BULLISH -> TrendBias.BEARISH
            else -> TrendBias.NEUTRAL
        }

        var score = 0
        when (bias) {
            TrendBias.BULLISH -> {
                score += 35 // EMA stack aligned
                if (lastClose > fastNow) score += 20
                if (slopePct > 0.05) score += 20 else if (slopePct >= 0.0) score += 10
                if (structure == MarketStructureState.BULLISH) score += 25
            }
            TrendBias.BEARISH -> {
                score += 35 // EMA stack aligned
                if (lastClose < fastNow) score += 20
                if (slopePct < -0.05) score += 20 else if (slopePct <= 0.0) score += 10
                if (structure == MarketStructureState.BEARISH) score += 25
            }
            TrendBias.NEUTRAL -> {
                score = 15
            }
        }

        return TrendAssessment(
            bias = bias,
            fastEma = fastNow,
            slowEma = slowNow,
            emaSeparationPct = sepPct,
            slowEmaSlopePct = slopePct,
            structureState = structure,
            strengthScore = score.coerceIn(0, 100),
            allowsLong = bias == TrendBias.BULLISH,
            allowsShort = bias == TrendBias.BEARISH
        )
    }

    fun isAligned(
        candles: List<Candle>,
        side: TradeSide,
        config: TrendFilterConfig = TrendFilterConfig(),
        allowNeutral: Boolean = false
    ): Boolean {
        val assessment = assess(candles, config)
        return when (side) {
            TradeSide.LONG -> assessment.allowsLong || (allowNeutral && assessment.bias == TrendBias.NEUTRAL)
            TradeSide.SHORT -> assessment.allowsShort || (allowNeutral && assessment.bias == TrendBias.NEUTRAL)
        }
    }
}
