package com.example.domain.pattern

import com.example.domain.signal.Candle

/*
 * The four classic single-candle pin-bar reversals.
 *
 * Only two drawings exist between them — a body at the top of a long lower shadow, and a body at the
 * bottom of a long upper shadow — and each drawing means the opposite thing depending on the leg it
 * interrupts. So the pairs share [CandlestickGeometry.isLowerPin] / [CandlestickGeometry.isUpperPin]
 * and are separated purely by [ClassicCandlestickDetector.hasPriorLeg]:
 *
 * | shape      | at the low of a decline | at the high of an advance |
 * |------------|-------------------------|---------------------------|
 * | lower pin  | Hammer (bullish)        | Hanging Man (bearish)     |
 * | upper pin  | Inverted Hammer (bull)  | Shooting Star (bearish)   |
 *
 * That table is the whole reason the trend test is mandatory rather than a filter: without it the
 * same bar would fire two opposite signals.
 */
private fun lowerPinReasons(candle: Candle, patternName: String, bullish: Boolean): List<String> {
    val m = CandleQuality.analyze(candle)
    val favourableColour = if (bullish) {
        InstitutionalCandleFilters.isBullish(candle)
    } else {
        InstitutionalCandleFilters.isBearish(candle)
    }
    return listOf(
        "$patternName: body ${CandlestickGeometry.pct(m.bodyRatio)} of the range sitting at the top, " +
            "lower shadow ${CandlestickGeometry.pct(m.lowerWickRatio)} and " +
            "${ManualSetupSupport.fmt(m.lowerWick / m.body.coerceAtLeast(1e-9))}x the body " +
            "(needs ${CandlestickGeometry.PIN_MIN_WICK_TO_BODY}x)",
        "Upper shadow ${CandlestickGeometry.pct(m.upperWickRatio)} — at or under the " +
            "${CandlestickGeometry.pct(CandlestickGeometry.PIN_MAX_OPPOSITE_WICK_RATIO)} cap, so the " +
            "candle gave back nothing at the other end" +
            (if (favourableColour) ", and it closed in the favourable direction" else "")
    )
}

private fun upperPinReasons(candle: Candle, patternName: String, bullish: Boolean): List<String> {
    val m = CandleQuality.analyze(candle)
    val favourableColour = if (bullish) {
        InstitutionalCandleFilters.isBullish(candle)
    } else {
        InstitutionalCandleFilters.isBearish(candle)
    }
    return listOf(
        "$patternName: body ${CandlestickGeometry.pct(m.bodyRatio)} of the range sitting at the " +
            "bottom, upper shadow ${CandlestickGeometry.pct(m.upperWickRatio)} and " +
            "${ManualSetupSupport.fmt(m.upperWick / m.body.coerceAtLeast(1e-9))}x the body " +
            "(needs ${CandlestickGeometry.PIN_MIN_WICK_TO_BODY}x)",
        "Lower shadow ${CandlestickGeometry.pct(m.lowerWickRatio)} — at or under the " +
            "${CandlestickGeometry.pct(CandlestickGeometry.PIN_MAX_OPPOSITE_WICK_RATIO)} cap, so the " +
            "rejection from above was not met with any defence below" +
            (if (favourableColour) ", and it closed in the favourable direction" else "")
    )
}

/**
 * **Hammer** — a lower pin bar printing the low of a decline.
 *
 * Sellers drove price well below the open and lost all of it back by the close. The classic reading
 * is that the supply that produced the leg has been absorbed at that shadow's low, which is exactly
 * where the stop belongs.
 */
class HammerDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.HAMMER
    override val patternBars: Int = 1
    override val side: TradeSide = TradeSide.LONG
    override val zoneLabel: String = "Hammer (demand rejection)"
    override val confidenceBase: Int = 54

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val candle = window.last()
        if (!CandlestickGeometry.isLowerPin(candle)) return null
        return lowerPinReasons(candle, "Hammer", bullish = true)
    }
}

/**
 * **Hanging Man** — the same lower pin bar, but printing the high of an advance.
 *
 * The identical drawing reads bearishly here: after a rally, a deep intraday break that had to be
 * bought back shows that supply has started to appear where there was none. The literature treats it
 * as the weaker of the two readings, which is why its confidence floor sits below the Hammer's.
 */
class HangingManDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.HANGING_MAN
    override val patternBars: Int = 1
    override val side: TradeSide = TradeSide.SHORT
    override val zoneLabel: String = "Hanging Man (supply warning)"
    override val confidenceBase: Int = 48

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val candle = window.last()
        if (!CandlestickGeometry.isLowerPin(candle)) return null
        return lowerPinReasons(candle, "Hanging Man", bullish = false)
    }
}

/**
 * **Inverted Hammer** — an upper pin bar printing the low of a decline.
 *
 * Buyers managed a sharp probe up and could not hold it, so on its own the bar is ambiguous; it is
 * the fact that it printed the low of the leg that makes it bullish. Nison asks for confirmation on
 * the following bar, so its confidence floor matches the Hanging Man's rather than the Hammer's.
 */
class InvertedHammerDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.INVERTED_HAMMER
    override val patternBars: Int = 1
    override val side: TradeSide = TradeSide.LONG
    override val zoneLabel: String = "Inverted Hammer (demand probe)"
    override val confidenceBase: Int = 48

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val candle = window.last()
        if (!CandlestickGeometry.isUpperPin(candle)) return null
        return upperPinReasons(candle, "Inverted Hammer", bullish = true)
    }
}

/**
 * **Shooting Star** — an upper pin bar printing the high of an advance.
 *
 * Price was taken well above the open and rejected outright, leaving the whole excursion unsold
 * above. The best-documented of the four shapes, and the one whose shadow high gives the cleanest
 * invalidation level.
 */
class ShootingStarDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.SHOOTING_STAR
    override val patternBars: Int = 1
    override val side: TradeSide = TradeSide.SHORT
    override val zoneLabel: String = "Shooting Star (supply rejection)"
    override val confidenceBase: Int = 54

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val candle = window.last()
        if (!CandlestickGeometry.isUpperPin(candle)) return null
        return upperPinReasons(candle, "Shooting Star", bullish = false)
    }
}
