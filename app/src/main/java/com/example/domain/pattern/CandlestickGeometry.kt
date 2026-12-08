package com.example.domain.pattern

import com.example.domain.signal.Candle
import java.util.Locale
import kotlin.math.abs

/**
 * Geometry gates for the **classic Japanese candlestick reversal patterns** — the single-, two- and
 * three-candle shapes (Hammer, Engulfing, Piercing Line, Morning Star, Three White Soldiers,
 * Tweezers, Doji variants) described in Steve Nison's *Japanese Candlestick Charting Techniques*.
 *
 * These are deliberately separate from [InstitutionalCandleFilters], which carries loose
 * "is there a rejection wick here" gates used *inside* an already-mapped supply/demand zone
 * (`isHammer` there accepts any 50% lower wick). A classic pattern has to stand on its own with no
 * zone behind it, so it needs the stricter textbook anatomy — a capped opposite shadow, a real body,
 * a body-relative shadow length and a prior trend to reverse. Reusing the loose gates would fire on
 * roughly any bar with a tail. Nothing here changes those gates, because other detectors depend on
 * their current behaviour.
 *
 * Every threshold below is justified in its own doc comment. Ratios are taken against the candle
 * *range* (`high - low`), which is scale- and instrument-free; absolute distances are taken against
 * the recent average range so a gate means the same thing on NIFTY and on BTC.
 *
 * Pure functions over closed candles only — no state, no I/O.
 */
object CandlestickGeometry {

    private const val EPS = 1e-12

    // ------------------------------------------------------------------ body / shadow thresholds

    /**
     * A doji's open and close are "virtually equal". At 10% of the range the body draws as a line
     * at normal chart scale, and it leaves a clean separation from the pin-bar family below, whose
     * bodies must exceed this value — so a single candle can never be both a Doji and a Hammer.
     */
    const val DOJI_MAX_BODY_RATIO = 0.10

    /**
     * The flat end of a T-shaped doji (Dragonfly, Gravestone). Capping the opposite shadow at 10%
     * of the range is what makes the shape a T: with the body also under 10%, the dominant shadow
     * is forced to at least `1 - 0.10 - 0.10 = 80%` of the range, so no separate long-shadow floor
     * is needed (and adding one would never reject anything).
     */
    const val T_SHAPE_MAX_OPPOSITE_WICK_RATIO = 0.10

    /**
     * A *standard* doji is a cross, not a T: both shadows have to be present. Requiring 20% per
     * side caps either shadow at 80% of the range, which is exactly where the shape stops reading
     * as a cross and starts reading as a Dragonfly or Gravestone. The three doji detectors are
     * therefore mutually exclusive by construction.
     */
    const val DOJI_MIN_CROSS_WICK_RATIO = 0.20

    /**
     * A doji whose whole range is under half the recent average is a dead bar, not an indecision
     * print: nobody fought over anything. Deliberately lower than
     * [ClassicCandlestickDetector.MIN_TRIGGER_RELATIVE_RANGE], because a doji is a quiet bar by
     * nature and demanding a full-size range would reject most genuine ones.
     */
    const val DOJI_MIN_RELATIVE_RANGE = 0.50

    /**
     * Nison's pin-bar rule: the shadow must be "two or three times the height of the real body".
     * Two is the documented minimum and the one every charting package screens on.
     *
     * Combined with [PIN_MAX_OPPOSITE_WICK_RATIO] this already forces the dominant shadow to at
     * least 60% of the range — from `l >= 2b` and `b = R - l - u` follows `l >= (2R - 2u) / 3`,
     * which at `u <= 0.10R` gives `l >= 0.60R`. That is why there is no separate shadow-to-range
     * floor here: it would be dead code. (Verified by sweeping the normalised geometry space.)
     */
    const val PIN_MIN_WICK_TO_BODY = 2.0

    /**
     * "Little or no shadow" on the other end of a pin bar. 10% of the range is small enough to read
     * as absent on a chart while surviving tick rounding on an instrument that trades in paise.
     */
    const val PIN_MAX_OPPOSITE_WICK_RATIO = 0.10

    /**
     * A reversal candle that closed well off its own extreme did not hold what it took. Requiring
     * half the range as body is the conventional "long real body" screen and keeps the close inside
     * the better half of the bar.
     */
    const val REVERSAL_MIN_BODY_RATIO = 0.50

    /**
     * The candle being *engulfed* still needs a visible body — engulfing a near-doji is a Harami
     * or a standoff, not a takeover. 30% admits the small, tired bar that typically ends a leg
     * while excluding a spinning top.
     */
    const val ENGULFED_MIN_BODY_RATIO = 0.30

    /**
     * Containment alone (`open <= prior close` and `close >= prior open`) already implies the new
     * body is at least as tall as the one it swallows, so an expansion test only earns its place
     * above 1.0. A 10% margin is what separates a genuine takeover from two bars that merely
     * matched each other.
     */
    const val ENGULFING_MIN_BODY_EXPANSION = 1.10

    /**
     * Piercing Line / Dark Cloud Cover: the close must reclaim more than half of the prior real
     * body. The 50% line is the definition of both patterns, not a tuning knob — under it the
     * shape is the far weaker "On Neck"/"In Neck" line.
     */
    const val MIN_BODY_PENETRATION = 0.50

    /**
     * The middle candle of a star must be small against *both* wings. At half the wing body the
     * bar still reads as an ordinary continuation candle; a third is where it visually becomes a
     * star or spinning top. 0.35 sits just above a third to allow for one tick of slack.
     */
    const val STAR_MAX_BODY_FRACTION_OF_WINGS = 0.35

    /**
     * Each of the Three White Soldiers "closes at or near its high". Capping the shadow beyond the
     * close at a quarter of the range keeps the body ending in the top quarter of the bar, which is
     * what makes the advance look relentless rather than contested.
     */
    const val SOLDIER_MAX_FOLLOW_WICK_RATIO = 0.25

    /**
     * Two Tweezer extremes must agree closely enough to read as one level. Expressed in average
     * ranges rather than price or percent so the gate is instrument-free: at 8% of an average bar
     * the two wicks are under a tenth of a bar apart, which looks like a single line on a chart but
     * still tolerates feed jitter and tick rounding.
     */
    const val TWEEZER_MAX_LEVEL_DEVIATION_ATR = 0.08

    /** Two compressed bars can match extremes by accident; both Tweezer bars need real range. */
    const val TWEEZER_MIN_RELATIVE_RANGE = 0.50

    // ------------------------------------------------------------------ prior-trend thresholds

    /**
     * How many bars before the pattern are measured for the leg it claims to reverse. Five bars is
     * long enough that a single bar cannot define the trend and short enough that the leg is still
     * the move the pattern is standing against.
     */
    const val PRIOR_TREND_LOOKBACK = 5

    /**
     * Net close-to-close travel the prior leg must cover, in average ranges. One average bar of
     * directional travel over five bars is the least that distinguishes a real leg from sideways
     * chop — and a reversal pattern inside chop has nothing to reverse.
     */
    const val PRIOR_TREND_MIN_ATR_TRAVEL = 1.0

    // ------------------------------------------------------------------ single candle

    /** True when the body is small enough for the candle to be some kind of doji. */
    fun hasDojiBody(candle: Candle): Boolean {
        val m = CandleQuality.analyze(candle)
        return m.range > EPS && m.bodyRatio <= DOJI_MAX_BODY_RATIO
    }

    /** Standard (cross / "rickshaw") Doji: negligible body with a real shadow on both ends. */
    fun isStandardDoji(candle: Candle, averageRange: Double): Boolean {
        val m = CandleQuality.analyze(candle)
        if (m.range <= EPS || m.bodyRatio > DOJI_MAX_BODY_RATIO) return false
        if (m.upperWickRatio < DOJI_MIN_CROSS_WICK_RATIO) return false
        if (m.lowerWickRatio < DOJI_MIN_CROSS_WICK_RATIO) return false
        return m.range >= averageRange * DOJI_MIN_RELATIVE_RANGE
    }

    /** Dragonfly Doji: negligible body parked at the top of a long lower shadow. */
    fun isDragonflyDoji(candle: Candle, averageRange: Double): Boolean {
        val m = CandleQuality.analyze(candle)
        if (m.range <= EPS || m.bodyRatio > DOJI_MAX_BODY_RATIO) return false
        if (m.upperWickRatio > T_SHAPE_MAX_OPPOSITE_WICK_RATIO) return false
        return m.range >= averageRange * DOJI_MIN_RELATIVE_RANGE
    }

    /** Gravestone Doji: negligible body parked at the bottom of a long upper shadow. */
    fun isGravestoneDoji(candle: Candle, averageRange: Double): Boolean {
        val m = CandleQuality.analyze(candle)
        if (m.range <= EPS || m.bodyRatio > DOJI_MAX_BODY_RATIO) return false
        if (m.lowerWickRatio > T_SHAPE_MAX_OPPOSITE_WICK_RATIO) return false
        return m.range >= averageRange * DOJI_MIN_RELATIVE_RANGE
    }

    /**
     * The lower pin-bar shape shared by the **Hammer** and the **Hanging Man**: a real body at the
     * top of the range, a shadow at least [PIN_MIN_WICK_TO_BODY] times that body hanging below it,
     * and effectively nothing above. The two patterns are the same drawing — only the trend they
     * interrupt tells them apart, which is why the trend test lives in the detectors.
     *
     * Either body colour qualifies, as the literature allows; the detectors score the favourable
     * colour higher rather than rejecting the other.
     */
    fun isLowerPin(candle: Candle): Boolean {
        val m = CandleQuality.analyze(candle)
        if (m.range <= EPS) return false
        // A body this small makes it a Dragonfly Doji, which has its own detector.
        if (m.bodyRatio <= DOJI_MAX_BODY_RATIO) return false
        if (m.upperWickRatio > PIN_MAX_OPPOSITE_WICK_RATIO) return false
        return m.lowerWick >= m.body * PIN_MIN_WICK_TO_BODY
    }

    /**
     * The upper pin-bar shape shared by the **Inverted Hammer** and the **Shooting Star** — the
     * vertical mirror of [isLowerPin].
     */
    fun isUpperPin(candle: Candle): Boolean {
        val m = CandleQuality.analyze(candle)
        if (m.range <= EPS) return false
        // A body this small makes it a Gravestone Doji, which has its own detector.
        if (m.bodyRatio <= DOJI_MAX_BODY_RATIO) return false
        if (m.lowerWickRatio > PIN_MAX_OPPOSITE_WICK_RATIO) return false
        return m.upperWick >= m.body * PIN_MIN_WICK_TO_BODY
    }

    // ------------------------------------------------------------------ two candles

    /** Bullish Engulfing: a long white body that completely swallows the prior black real body. */
    fun isBullishEngulfing(previous: Candle, current: Candle): Boolean {
        if (!InstitutionalCandleFilters.isBearish(previous)) return false
        if (!InstitutionalCandleFilters.isBullish(current)) return false
        val prevMetrics = CandleQuality.analyze(previous)
        val currMetrics = CandleQuality.analyze(current)
        if (prevMetrics.bodyRatio < ENGULFED_MIN_BODY_RATIO) return false
        if (currMetrics.bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
        if (current.open > previous.close) return false
        if (current.close < previous.open) return false
        return currMetrics.body >= prevMetrics.body * ENGULFING_MIN_BODY_EXPANSION
    }

    /** Bearish Engulfing: the mirror of [isBullishEngulfing]. */
    fun isBearishEngulfing(previous: Candle, current: Candle): Boolean {
        if (!InstitutionalCandleFilters.isBullish(previous)) return false
        if (!InstitutionalCandleFilters.isBearish(current)) return false
        val prevMetrics = CandleQuality.analyze(previous)
        val currMetrics = CandleQuality.analyze(current)
        if (prevMetrics.bodyRatio < ENGULFED_MIN_BODY_RATIO) return false
        if (currMetrics.bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
        if (current.open < previous.close) return false
        if (current.close > previous.open) return false
        return currMetrics.body >= prevMetrics.body * ENGULFING_MIN_BODY_EXPANSION
    }

    /**
     * Share of a prior bearish real body that [current]'s close has reclaimed, or `null` when the
     * pair cannot form a Piercing Line at all. 1.0 means the close landed exactly on the prior open.
     */
    fun bullishPenetration(previous: Candle, current: Candle): Double? {
        if (!InstitutionalCandleFilters.isBearish(previous)) return null
        if (!InstitutionalCandleFilters.isBullish(current)) return null
        val prevBody = InstitutionalCandleFilters.body(previous)
        if (prevBody <= EPS) return null
        return (current.close - previous.close) / prevBody
    }

    /** Share of a prior bullish real body that [current]'s close has given back, or `null`. */
    fun bearishPenetration(previous: Candle, current: Candle): Double? {
        if (!InstitutionalCandleFilters.isBullish(previous)) return null
        if (!InstitutionalCandleFilters.isBearish(current)) return null
        val prevBody = InstitutionalCandleFilters.body(previous)
        if (prevBody <= EPS) return null
        return (previous.close - current.close) / prevBody
    }

    /**
     * **Piercing Line**: a long black body, then a white candle that opens below the prior close
     * and closes back above the midpoint of that body — but not above its open.
     *
     * A close above the prior open is a Bullish Engulfing, which is the stronger pattern and has its
     * own detector, so it is excluded here to stop the same bar being reported twice.
     *
     * Nison has the second candle *gapping below the prior low*. That is a cash-equity, one-session-
     * per-day observation: intraday bars almost never gap, so the test here is that it opens below
     * the prior *close*. That preserves what the gap means — the bar began in the sellers' hands and
     * the buyers still took it back — while leaving the pattern detectable on a 5-minute chart.
     */
    fun isPiercingLine(previous: Candle, current: Candle): Boolean {
        val penetration = bullishPenetration(previous, current) ?: return false
        if (CandleQuality.analyze(previous).bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
        if (CandleQuality.analyze(current).bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
        if (current.open >= previous.close) return false
        // A full reclaim is a Bullish Engulfing, not a Piercing Line.
        if (current.close >= previous.open) return false
        return penetration >= MIN_BODY_PENETRATION
    }

    /** **Dark Cloud Cover**: the mirror of [isPiercingLine]. */
    fun isDarkCloudCover(previous: Candle, current: Candle): Boolean {
        val penetration = bearishPenetration(previous, current) ?: return false
        if (CandleQuality.analyze(previous).bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
        if (CandleQuality.analyze(current).bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
        if (current.open <= previous.close) return false
        // A full give-back is a Bearish Engulfing, not Dark Cloud Cover.
        if (current.close <= previous.open) return false
        return penetration >= MIN_BODY_PENETRATION
    }

    /**
     * **Tweezer Bottom**: two adjacent candles rejecting from the same low, the first falling and
     * the second rising.
     *
     * Matching extremes alone are common mid-range noise, so the opposite colours are required:
     * that is what turns a shared level into a handover from sellers to buyers.
     */
    fun isTweezerBottom(previous: Candle, current: Candle, averageRange: Double): Boolean {
        if (!InstitutionalCandleFilters.isBearish(previous)) return false
        if (!InstitutionalCandleFilters.isBullish(current)) return false
        if (abs(previous.low - current.low) > averageRange * TWEEZER_MAX_LEVEL_DEVIATION_ATR) return false
        if ((previous.high - previous.low) < averageRange * TWEEZER_MIN_RELATIVE_RANGE) return false
        return (current.high - current.low) >= averageRange * TWEEZER_MIN_RELATIVE_RANGE
    }

    /** **Tweezer Top**: the mirror of [isTweezerBottom]. */
    fun isTweezerTop(previous: Candle, current: Candle, averageRange: Double): Boolean {
        if (!InstitutionalCandleFilters.isBullish(previous)) return false
        if (!InstitutionalCandleFilters.isBearish(current)) return false
        if (abs(previous.high - current.high) > averageRange * TWEEZER_MAX_LEVEL_DEVIATION_ATR) return false
        if ((previous.high - previous.low) < averageRange * TWEEZER_MIN_RELATIVE_RANGE) return false
        return (current.high - current.low) >= averageRange * TWEEZER_MIN_RELATIVE_RANGE
    }

    // ------------------------------------------------------------------ three candles

    /**
     * **Morning Star**: a long black body, a small-bodied star isolated below it, then a long white
     * body closing back above the midpoint of the first.
     *
     * Stricter than [InstitutionalCandleFilters.isMorningStar], which exists to confirm a tap
     * inside an already-mapped demand zone and so lets the star's body reach half of each wing and
     * asks nothing of the wings' own body ratios.
     */
    fun isMorningStar(first: Candle, star: Candle, last: Candle): Boolean {
        if (!InstitutionalCandleFilters.isBearish(first)) return false
        if (!InstitutionalCandleFilters.isBullish(last)) return false
        val firstMetrics = CandleQuality.analyze(first)
        val lastMetrics = CandleQuality.analyze(last)
        if (firstMetrics.bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
        if (lastMetrics.bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
        val starBody = InstitutionalCandleFilters.body(star)
        if (starBody > firstMetrics.body * STAR_MAX_BODY_FRACTION_OF_WINGS) return false
        if (starBody > lastMetrics.body * STAR_MAX_BODY_FRACTION_OF_WINGS) return false
        // The star must be isolated below the first body — the exhaustion low of the leg.
        if (InstitutionalCandleFilters.bodyHigh(star) >= InstitutionalCandleFilters.bodyLow(first)) return false
        return last.close > (first.open + first.close) / 2.0
    }

    /** **Evening Star**: the mirror of [isMorningStar]. */
    fun isEveningStar(first: Candle, star: Candle, last: Candle): Boolean {
        if (!InstitutionalCandleFilters.isBullish(first)) return false
        if (!InstitutionalCandleFilters.isBearish(last)) return false
        val firstMetrics = CandleQuality.analyze(first)
        val lastMetrics = CandleQuality.analyze(last)
        if (firstMetrics.bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
        if (lastMetrics.bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
        val starBody = InstitutionalCandleFilters.body(star)
        if (starBody > firstMetrics.body * STAR_MAX_BODY_FRACTION_OF_WINGS) return false
        if (starBody > lastMetrics.body * STAR_MAX_BODY_FRACTION_OF_WINGS) return false
        if (InstitutionalCandleFilters.bodyLow(star) <= InstitutionalCandleFilters.bodyHigh(first)) return false
        return last.close < (first.open + first.close) / 2.0
    }

    /**
     * **Three White Soldiers**: three long white bodies, each closing higher than the last, each
     * opening *inside* the previous real body, each finishing near its own high.
     *
     * The "opens inside the previous body" rule is the pattern's own definition and it is what keeps
     * this distinct from a runaway gapping rally: a staircase of orderly accumulation, not a chase.
     */
    fun isThreeWhiteSoldiers(first: Candle, second: Candle, third: Candle): Boolean {
        val trio = listOf(first, second, third)
        for (candle in trio) {
            if (!InstitutionalCandleFilters.isBullish(candle)) return false
            val m = CandleQuality.analyze(candle)
            if (m.bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
            if (m.upperWickRatio > SOLDIER_MAX_FOLLOW_WICK_RATIO) return false
        }
        for ((previous, current) in listOf(first to second, second to third)) {
            if (current.close <= previous.close) return false
            if (current.open < previous.open || current.open > previous.close) return false
        }
        return true
    }

    /** **Three Black Crows**: the mirror of [isThreeWhiteSoldiers]. */
    fun isThreeBlackCrows(first: Candle, second: Candle, third: Candle): Boolean {
        val trio = listOf(first, second, third)
        for (candle in trio) {
            if (!InstitutionalCandleFilters.isBearish(candle)) return false
            val m = CandleQuality.analyze(candle)
            if (m.bodyRatio < REVERSAL_MIN_BODY_RATIO) return false
            if (m.lowerWickRatio > SOLDIER_MAX_FOLLOW_WICK_RATIO) return false
        }
        for ((previous, current) in listOf(first to second, second to third)) {
            if (current.close >= previous.close) return false
            if (current.open > previous.open || current.open < previous.close) return false
        }
        return true
    }

    // ------------------------------------------------------------------ prior trend leg

    /**
     * True when the [PRIOR_TREND_LOOKBACK] bars immediately before [patternStartIndex] fell by at
     * least [PRIOR_TREND_MIN_ATR_TRAVEL] average ranges *and* the pattern itself printed the lowest
     * low of that stretch.
     *
     * The second half matters as much as the first: a bullish reversal pattern has to be standing at
     * the extreme of the leg it reverses. One that forms half way up a pullback is just a green bar.
     */
    fun hasPriorDownLeg(
        candles: List<Candle>,
        patternStartIndex: Int,
        averageRange: Double,
        patternLow: Double
    ): Boolean {
        val from = patternStartIndex - PRIOR_TREND_LOOKBACK
        if (from < 0 || patternStartIndex > candles.lastIndex) return false
        if (averageRange <= 0.0) return false
        val window = candles.subList(from, patternStartIndex)
        if (window.isEmpty()) return false
        val travel = window.first().close - window.last().close
        if (travel < averageRange * PRIOR_TREND_MIN_ATR_TRAVEL) return false
        return patternLow <= window.minOf { it.low }
    }

    /** The mirror of [hasPriorDownLeg]: a rising leg whose high the pattern has just matched. */
    fun hasPriorUpLeg(
        candles: List<Candle>,
        patternStartIndex: Int,
        averageRange: Double,
        patternHigh: Double
    ): Boolean {
        val from = patternStartIndex - PRIOR_TREND_LOOKBACK
        if (from < 0 || patternStartIndex > candles.lastIndex) return false
        if (averageRange <= 0.0) return false
        val window = candles.subList(from, patternStartIndex)
        if (window.isEmpty()) return false
        val travel = window.last().close - window.first().close
        if (travel < averageRange * PRIOR_TREND_MIN_ATR_TRAVEL) return false
        return patternHigh >= window.maxOf { it.high }
    }

    /** Net close-to-close travel of the prior leg, for the rationale text. */
    fun priorLegTravel(candles: List<Candle>, patternStartIndex: Int): Double {
        val from = patternStartIndex - PRIOR_TREND_LOOKBACK
        if (from < 0 || patternStartIndex > candles.lastIndex) return 0.0
        val window = candles.subList(from, patternStartIndex)
        if (window.isEmpty()) return 0.0
        return abs(window.last().close - window.first().close)
    }

    /** Percentage rendering for rationale text, e.g. `0.7308` -> `"73%"`. */
    fun pct(ratio: Double): String = String.format(Locale.US, "%.0f%%", ratio * 100.0)
}
