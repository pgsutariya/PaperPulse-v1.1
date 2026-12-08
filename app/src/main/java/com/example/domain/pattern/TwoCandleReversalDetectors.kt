package com.example.domain.pattern

import com.example.domain.signal.Candle
import kotlin.math.abs

/*
 * The classic two-candle reversals: Engulfing, Piercing Line / Dark Cloud Cover, and Tweezers.
 *
 * The first two families are a spectrum of the same idea — how much of the prior real body the new
 * candle took back. The split is at the prior candle's open: a close beyond it is an Engulfing, a
 * close between the prior body's midpoint and its open is a Piercing Line or Dark Cloud Cover. The
 * boundary is enforced in CandlestickGeometry so one bar can never fire both, which matters because
 * these detectors publish independent alerts and a duplicated setup reads as two confirmations.
 */

/**
 * **Bullish Engulfing** — a white body that swallows the prior black body at the low of a decline.
 *
 * The buyers did not merely defend a level, they erased a full session of selling. The pattern low
 * (the lower of the two candles' lows) is the invalidation.
 */
class BullishEngulfingDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.BULLISH_ENGULFING
    override val patternBars: Int = 2
    override val side: TradeSide = TradeSide.LONG
    override val zoneLabel: String = "Bullish Engulfing"
    override val confidenceBase: Int = 58

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val previous = window[0]
        val current = window[1]
        if (!CandlestickGeometry.isBullishEngulfing(previous, current)) return null
        val prevBody = InstitutionalCandleFilters.body(previous)
        val currBody = InstitutionalCandleFilters.body(current)
        return listOf(
            "Bullish Engulfing: the white body ${ManualSetupSupport.fmt(current.open)}–" +
                "${ManualSetupSupport.fmt(current.close)} contains the prior black body " +
                "${ManualSetupSupport.fmt(previous.close)}–${ManualSetupSupport.fmt(previous.open)} " +
                "end to end",
            "Body expanded ${ManualSetupSupport.fmt(currBody / prevBody.coerceAtLeast(1e-9))}x " +
                "(needs ${CandlestickGeometry.ENGULFING_MIN_BODY_EXPANSION}x), and the engulfing " +
                "candle held " +
                "${CandlestickGeometry.pct(CandleQuality.analyze(current).bodyRatio)} of its range " +
                "as body — a day of selling erased, not just defended"
        )
    }
}

/**
 * **Bearish Engulfing** — the mirror of [BullishEngulfingDetector] at the high of an advance.
 */
class BearishEngulfingDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.BEARISH_ENGULFING
    override val patternBars: Int = 2
    override val side: TradeSide = TradeSide.SHORT
    override val zoneLabel: String = "Bearish Engulfing"
    override val confidenceBase: Int = 58

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val previous = window[0]
        val current = window[1]
        if (!CandlestickGeometry.isBearishEngulfing(previous, current)) return null
        val prevBody = InstitutionalCandleFilters.body(previous)
        val currBody = InstitutionalCandleFilters.body(current)
        return listOf(
            "Bearish Engulfing: the black body ${ManualSetupSupport.fmt(current.open)}–" +
                "${ManualSetupSupport.fmt(current.close)} contains the prior white body " +
                "${ManualSetupSupport.fmt(previous.open)}–${ManualSetupSupport.fmt(previous.close)} " +
                "end to end",
            "Body expanded ${ManualSetupSupport.fmt(currBody / prevBody.coerceAtLeast(1e-9))}x " +
                "(needs ${CandlestickGeometry.ENGULFING_MIN_BODY_EXPANSION}x), and the engulfing " +
                "candle held " +
                "${CandlestickGeometry.pct(CandleQuality.analyze(current).bodyRatio)} of its range " +
                "as body — a day of buying erased, not just capped"
        )
    }
}

/**
 * **Piercing Line** — a white candle opening below the prior close and reclaiming more than half of
 * a long black body, without closing above its open.
 *
 * The partial reclaim is the point: buyers took back the majority of the decline but not all of it,
 * so this is a weaker signal than an Engulfing and carries a lower confidence floor to match.
 */
class PiercingLineDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.PIERCING_LINE
    override val patternBars: Int = 2
    override val side: TradeSide = TradeSide.LONG
    override val zoneLabel: String = "Piercing Line"
    override val confidenceBase: Int = 55

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val previous = window[0]
        val current = window[1]
        if (!CandlestickGeometry.isPiercingLine(previous, current)) return null
        val penetration = CandlestickGeometry.bullishPenetration(previous, current) ?: return null
        return listOf(
            "Piercing Line: opened at ${ManualSetupSupport.fmt(current.open)}, below the prior close " +
                "${ManualSetupSupport.fmt(previous.close)}, then closed at " +
                "${ManualSetupSupport.fmt(current.close)}",
            "That reclaims ${CandlestickGeometry.pct(penetration)} of the prior black body (needs " +
                "over ${CandlestickGeometry.pct(CandlestickGeometry.MIN_BODY_PENETRATION)}) while " +
                "stopping short of its open ${ManualSetupSupport.fmt(previous.open)} — a majority " +
                "reclaim, not the full erasure an Engulfing would show"
        )
    }
}

/**
 * **Dark Cloud Cover** — the mirror of [PiercingLineDetector] at the high of an advance.
 */
class DarkCloudCoverDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.DARK_CLOUD_COVER
    override val patternBars: Int = 2
    override val side: TradeSide = TradeSide.SHORT
    override val zoneLabel: String = "Dark Cloud Cover"
    override val confidenceBase: Int = 55

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val previous = window[0]
        val current = window[1]
        if (!CandlestickGeometry.isDarkCloudCover(previous, current)) return null
        val penetration = CandlestickGeometry.bearishPenetration(previous, current) ?: return null
        return listOf(
            "Dark Cloud Cover: opened at ${ManualSetupSupport.fmt(current.open)}, above the prior " +
                "close ${ManualSetupSupport.fmt(previous.close)}, then closed at " +
                "${ManualSetupSupport.fmt(current.close)}",
            "That gives back ${CandlestickGeometry.pct(penetration)} of the prior white body (needs " +
                "over ${CandlestickGeometry.pct(CandlestickGeometry.MIN_BODY_PENETRATION)}) while " +
                "holding above its open ${ManualSetupSupport.fmt(previous.open)} — a majority " +
                "give-back, not the full erasure an Engulfing would show"
        )
    }
}

/**
 * **Tweezer Bottom** — two adjacent candles rejecting from the same low, the first falling and the
 * second rising.
 *
 * The level is the signal: two independent attempts to break the same price, both refused. Because
 * two wicks will match somewhere on nearly every chart, the pattern only means anything at the
 * extreme of a leg, which [ClassicCandlestickDetector.hasPriorLeg] enforces.
 */
class TweezerBottomDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.TWEEZER_BOTTOM
    override val patternBars: Int = 2
    override val side: TradeSide = TradeSide.LONG
    override val zoneLabel: String = "Tweezer Bottom (matched lows)"
    override val confidenceBase: Int = 50

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val previous = window[0]
        val current = window[1]
        if (!CandlestickGeometry.isTweezerBottom(previous, current, averageRange)) return null
        val deviation = abs(previous.low - current.low)
        return listOf(
            "Tweezer Bottom: lows ${ManualSetupSupport.fmt(previous.low)} and " +
                "${ManualSetupSupport.fmt(current.low)} match within " +
                "${ManualSetupSupport.fmt(deviation)} — " +
                "${CandlestickGeometry.pct(deviation / averageRange)} of the average range, inside " +
                "the ${CandlestickGeometry.pct(CandlestickGeometry.TWEEZER_MAX_LEVEL_DEVIATION_ATR)} " +
                "tolerance",
            "The falling candle handed over to a rising one at that shared low, so the level was " +
                "refused twice by opposite sides rather than merely touched"
        )
    }
}

/**
 * **Tweezer Top** — the mirror of [TweezerBottomDetector] at the high of an advance.
 */
class TweezerTopDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.TWEEZER_TOP
    override val patternBars: Int = 2
    override val side: TradeSide = TradeSide.SHORT
    override val zoneLabel: String = "Tweezer Top (matched highs)"
    override val confidenceBase: Int = 50

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val previous = window[0]
        val current = window[1]
        if (!CandlestickGeometry.isTweezerTop(previous, current, averageRange)) return null
        val deviation = abs(previous.high - current.high)
        return listOf(
            "Tweezer Top: highs ${ManualSetupSupport.fmt(previous.high)} and " +
                "${ManualSetupSupport.fmt(current.high)} match within " +
                "${ManualSetupSupport.fmt(deviation)} — " +
                "${CandlestickGeometry.pct(deviation / averageRange)} of the average range, inside " +
                "the ${CandlestickGeometry.pct(CandlestickGeometry.TWEEZER_MAX_LEVEL_DEVIATION_ATR)} " +
                "tolerance",
            "The rising candle handed over to a falling one at that shared high, so the level was " +
                "refused twice by opposite sides rather than merely touched"
        )
    }
}
