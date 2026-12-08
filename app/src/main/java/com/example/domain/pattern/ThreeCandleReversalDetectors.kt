package com.example.domain.pattern

import com.example.domain.signal.Candle

/*
 * The classic three-candle reversals: Morning / Evening Star and Three White Soldiers / Three Black
 * Crows.
 *
 * These carry the highest confidence floors of the classic set, because three bars of corroboration
 * is a great deal harder to produce by accident than one. A single pin bar is one trader's tantrum;
 * a star is a leg that ran out of sellers, paused, and was bought back.
 */

/**
 * **Morning Star** — a long black body, a small-bodied star isolated below it, then a long white
 * body closing back above the midpoint of the first.
 *
 * Three stages in one pattern: capitulation, exhaustion, reversal. The star's low is the extreme of
 * the whole formation and therefore the invalidation.
 */
class MorningStarDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.MORNING_STAR
    override val patternBars: Int = 3
    override val side: TradeSide = TradeSide.LONG
    override val zoneLabel: String = "Morning Star"
    override val confidenceBase: Int = 62

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val first = window[0]
        val star = window[1]
        val last = window[2]
        if (!CandlestickGeometry.isMorningStar(first, star, last)) return null
        val firstBody = InstitutionalCandleFilters.body(first)
        val starBody = InstitutionalCandleFilters.body(star)
        val midpoint = (first.open + first.close) / 2.0
        return listOf(
            "Morning Star: a long black body closing ${ManualSetupSupport.fmt(first.close)}, then a " +
                "star whose whole body (${ManualSetupSupport.fmt(starBody)}, " +
                "${CandlestickGeometry.pct(starBody / firstBody.coerceAtLeast(1e-9))} of the first) " +
                "sits below it",
            "The third candle closed ${ManualSetupSupport.fmt(last.close)}, back above the first " +
                "body's midpoint ${ManualSetupSupport.fmt(midpoint)} — capitulation, exhaustion, " +
                "then reversal across three bars"
        )
    }
}

/**
 * **Evening Star** — the mirror of [MorningStarDetector] at the high of an advance.
 */
class EveningStarDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.EVENING_STAR
    override val patternBars: Int = 3
    override val side: TradeSide = TradeSide.SHORT
    override val zoneLabel: String = "Evening Star"
    override val confidenceBase: Int = 62

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val first = window[0]
        val star = window[1]
        val last = window[2]
        if (!CandlestickGeometry.isEveningStar(first, star, last)) return null
        val firstBody = InstitutionalCandleFilters.body(first)
        val starBody = InstitutionalCandleFilters.body(star)
        val midpoint = (first.open + first.close) / 2.0
        return listOf(
            "Evening Star: a long white body closing ${ManualSetupSupport.fmt(first.close)}, then a " +
                "star whose whole body (${ManualSetupSupport.fmt(starBody)}, " +
                "${CandlestickGeometry.pct(starBody / firstBody.coerceAtLeast(1e-9))} of the first) " +
                "sits above it",
            "The third candle closed ${ManualSetupSupport.fmt(last.close)}, back below the first " +
                "body's midpoint ${ManualSetupSupport.fmt(midpoint)} — blow-off, stall, then " +
                "reversal across three bars"
        )
    }
}

/**
 * **Three White Soldiers** — three long white bodies, each closing higher than the last, each
 * opening inside the previous real body, each finishing near its own high.
 *
 * The "opens inside the previous body" rule is what makes this an accumulation staircase rather
 * than a gapping chase: every bar gave latecomers a worse price than the last close and was bought
 * anyway. A run that gaps away from the prior body is deliberately rejected.
 */
class ThreeWhiteSoldiersDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.THREE_WHITE_SOLDIERS
    override val patternBars: Int = 3
    override val side: TradeSide = TradeSide.LONG
    override val zoneLabel: String = "Three White Soldiers"
    override val confidenceBase: Int = 62

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val first = window[0]
        val second = window[1]
        val third = window[2]
        if (!CandlestickGeometry.isThreeWhiteSoldiers(first, second, third)) return null
        val bodies = window.map { CandleQuality.analyze(it).bodyRatio }
        return listOf(
            "Three White Soldiers: closes ${ManualSetupSupport.fmt(first.close)} → " +
                "${ManualSetupSupport.fmt(second.close)} → ${ManualSetupSupport.fmt(third.close)}, " +
                "bodies ${bodies.joinToString(" / ") { CandlestickGeometry.pct(it) }} of range",
            "Each soldier opened inside the body before it and closed within " +
                "${CandlestickGeometry.pct(CandlestickGeometry.SOLDIER_MAX_FOLLOW_WICK_RATIO)} of " +
                "its own high — an orderly staircase of accumulation, not a gapping chase"
        )
    }
}

/**
 * **Three Black Crows** — the mirror of [ThreeWhiteSoldiersDetector] at the high of an advance.
 */
class ThreeBlackCrowsDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.THREE_BLACK_CROWS
    override val patternBars: Int = 3
    override val side: TradeSide = TradeSide.SHORT
    override val zoneLabel: String = "Three Black Crows"
    override val confidenceBase: Int = 62

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val first = window[0]
        val second = window[1]
        val third = window[2]
        if (!CandlestickGeometry.isThreeBlackCrows(first, second, third)) return null
        val bodies = window.map { CandleQuality.analyze(it).bodyRatio }
        return listOf(
            "Three Black Crows: closes ${ManualSetupSupport.fmt(first.close)} → " +
                "${ManualSetupSupport.fmt(second.close)} → ${ManualSetupSupport.fmt(third.close)}, " +
                "bodies ${bodies.joinToString(" / ") { CandlestickGeometry.pct(it) }} of range",
            "Each crow opened inside the body before it and closed within " +
                "${CandlestickGeometry.pct(CandlestickGeometry.SOLDIER_MAX_FOLLOW_WICK_RATIO)} of " +
                "its own low — distribution held bar after bar, not a single panic print"
        )
    }
}
