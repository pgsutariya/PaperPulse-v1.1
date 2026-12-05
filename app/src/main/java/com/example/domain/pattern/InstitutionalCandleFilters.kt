package com.example.domain.pattern

import com.example.domain.signal.Candle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Candlestick qualification gates taken from the *Master Institutional Supply-Demand & Price Action
 * Trading Systems* manual — §1 "Purity of Displacement" and §7.3 "Awareness & Neutral Marubozu
 * Candle Filters".
 *
 * The manual makes these gates a precondition for mapping any zone, not a per-strategy nicety:
 *
 *  - *Purity of Displacement*: "Structural breakouts, key seams, and order blocks must be
 *    established by decisive Marubozu or displacement candles with heavy volume. Formations
 *    characterized by narrow-range, indecisive, or news-spike neutral candles are invalidated."
 *  - *Neutral Marubozu Invalidation*: "A candle that appears to be a Marubozu but features small
 *    equal wicks on both sides and occurs during high-impact news releases or choppy consolidation.
 *    Never use a Neutral Marubozu to map an OCL, CZC, or 30 EMA Center-Cross."
 *  - *Awareness Candles*: "Indecision dojis and spinning tops occurring near key levels… instruct
 *    the trader to stand aside until the sweep candle prints."
 *
 * Pure functions over closed candles only — no state, no I/O.
 */
object InstitutionalCandleFilters {

    private const val EPS = 1e-12

    /** A true Marubozu body occupies at least this share of the candle range. */
    const val MARUBOZU_MIN_BODY_RATIO = 0.80

    /** Neither wick of a true Marubozu may exceed this share of the candle range. */
    const val MARUBOZU_MAX_WICK_RATIO = 0.12

    /** A Marubozu must be at least this multiple of the recent average range to count as decisive. */
    const val MARUBOZU_MIN_RELATIVE_RANGE = 0.90

    /**
     * Two wicks count as "small equal wicks on both sides" when the smaller is at least this
     * fraction of the larger — the symmetry signature of a Neutral Marubozu.
     */
    const val NEUTRAL_WICK_SYMMETRY = 0.65

    /**
     * Each side must carry at least this share of the range for the symmetry test to apply.
     *
     * Deliberately not a token value: a strong directional candle routinely carries ~10% wicks on
     * both ends, and treating that as "neutral" would reject genuine displacement. Requiring 15%
     * per side caps the body at ~70% of the range, which is the indecisive shape the manual means.
     */
    const val NEUTRAL_MIN_WICK_RATIO = 0.15

    /** Range blow-out multiple that marks a high-impact news print. */
    const val NEWS_SPIKE_RANGE_MULTIPLE = 2.50

    /** A news spike keeps its body under this share of its range ("extreme wicks, collapsed body"). */
    const val NEWS_SPIKE_MAX_BODY_RATIO = 0.50

    /** Awareness (indecision) candles keep their body under this share of the range. */
    const val AWARENESS_MAX_BODY_RATIO = 0.25

    /** Awareness candles are also compressed relative to recent ranges. */
    const val AWARENESS_MAX_RELATIVE_RANGE = 0.85

    /**
     * The manual rejects a 30-EMA Center-Cross when "the 30 EMA only skims the top or bottom 25%
     * edge of the candle body", so a valid cross sits inside the central 50% of the body.
     */
    const val CENTER_CROSS_EDGE_EXCLUSION = 0.25

    /** True when the candle's body closed higher than it opened. */
    fun isBullish(candle: Candle): Boolean = candle.close > candle.open

    /** True when the candle's body closed lower than it opened. */
    fun isBearish(candle: Candle): Boolean = candle.close < candle.open

    /** Absolute body size. */
    fun body(candle: Candle): Double = abs(candle.close - candle.open)

    /** Top of the candle body, ignoring wicks. */
    fun bodyHigh(candle: Candle): Double = max(candle.open, candle.close)

    /** Bottom of the candle body, ignoring wicks. */
    fun bodyLow(candle: Candle): Double = min(candle.open, candle.close)

    /**
     * Decisive, clean-bodied displacement candle: body dominates the range, both wicks are
     * negligible, and the range is not compressed against recent history.
     *
     * [averageRange] should be [CandleQuality.averageRange] over the preceding bars. Pass a
     * non-positive value to skip the relative-range leg of the test.
     */
    fun isMarubozu(candle: Candle, averageRange: Double): Boolean {
        val range = candle.high - candle.low
        if (range <= EPS) return false
        val metrics = CandleQuality.analyze(candle, averageRange.takeIf { it > 0.0 })
        if (metrics.bodyRatio < MARUBOZU_MIN_BODY_RATIO) return false
        if (metrics.upperWickRatio > MARUBOZU_MAX_WICK_RATIO) return false
        if (metrics.lowerWickRatio > MARUBOZU_MAX_WICK_RATIO) return false
        if (averageRange > 0.0 && range < averageRange * MARUBOZU_MIN_RELATIVE_RANGE) return false
        return true
    }

    /**
     * Neutral Marubozu — looks like a displacement candle but is disqualified for mapping zones.
     *
     * Two disqualifying shapes are recognised:
     *  1. **Symmetric wicks**: a sizeable body carrying near-equal wicks on both sides, i.e. the
     *     market probed both directions and settled — the choppy-consolidation signature.
     *  2. **News spike**: a range blow-out (>= [NEWS_SPIKE_RANGE_MULTIPLE] x average) whose body
     *     collapsed to under half the range.
     */
    fun isNeutralMarubozu(candle: Candle, averageRange: Double): Boolean {
        val range = candle.high - candle.low
        if (range <= EPS) return false
        val metrics = CandleQuality.analyze(candle, averageRange.takeIf { it > 0.0 })

        if (averageRange > 0.0 &&
            range >= averageRange * NEWS_SPIKE_RANGE_MULTIPLE &&
            metrics.bodyRatio < NEWS_SPIKE_MAX_BODY_RATIO
        ) {
            return true
        }

        val upper = metrics.upperWickRatio
        val lower = metrics.lowerWickRatio
        if (upper < NEUTRAL_MIN_WICK_RATIO || lower < NEUTRAL_MIN_WICK_RATIO) return false
        val larger = max(upper, lower)
        val smaller = min(upper, lower)
        if (larger <= EPS) return false
        // Both wicks are already >= NEUTRAL_MIN_WICK_RATIO here, so the body cannot dominate the
        // range; near-equal wicks on top of that are the Neutral Marubozu signature.
        return (smaller / larger) >= NEUTRAL_WICK_SYMMETRY
    }

    /**
     * Awareness candle — indecision doji or spinning top near a key level. Signals "stand aside
     * until the sweep candle prints", so detectors must not treat it as a trigger.
     */
    fun isAwarenessCandle(candle: Candle, averageRange: Double): Boolean {
        val range = candle.high - candle.low
        if (range <= EPS) return true
        val metrics = CandleQuality.analyze(candle, averageRange.takeIf { it > 0.0 })
        if (metrics.bodyRatio > AWARENESS_MAX_BODY_RATIO) return false
        if (averageRange > 0.0 && range > averageRange * AWARENESS_MAX_RELATIVE_RANGE) return false
        return true
    }

    /**
     * The manual's go/no-go gate for mapping a structural zone from a candle: a decisive Marubozu
     * that is not a Neutral Marubozu.
     */
    fun qualifiesAsDisplacement(candle: Candle, averageRange: Double): Boolean =
        isMarubozu(candle, averageRange) && !isNeutralMarubozu(candle, averageRange)

    /**
     * Where [level] sits inside the candle body, as a fraction from body low (0.0) to body
     * high (1.0). Returns `null` when the level is outside the body entirely, or when the body has
     * no height.
     */
    fun bodyPenetration(candle: Candle, level: Double): Double? {
        if (!level.isFinite()) return null
        val low = bodyLow(candle)
        val high = bodyHigh(candle)
        val height = high - low
        if (height <= EPS) return null
        if (level < low || level > high) return null
        return ((level - low) / height).coerceIn(0.0, 1.0)
    }

    /**
     * 30-EMA Model A gate: the moving average must slice the *vertical centre* of the body, not
     * skim an edge. True when [level] falls inside the central 50% of the candle body.
     */
    fun isCenterCross(candle: Candle, level: Double): Boolean {
        val penetration = bodyPenetration(candle, level) ?: return false
        return penetration >= CENTER_CROSS_EDGE_EXCLUSION &&
            penetration <= 1.0 - CENTER_CROSS_EDGE_EXCLUSION
    }

    /**
     * Hammer / bullish sweep rejection: long lower wick, body parked in the upper portion of the
     * range. Used for demand-side taps (CZC retest, body-seam scalp, PDL sweep).
     */
    fun isHammer(candle: Candle, minLowerWickRatio: Double = 0.50): Boolean {
        val metrics = CandleQuality.analyze(candle)
        if (metrics.range <= EPS) return false
        return metrics.lowerWickRatio >= minLowerWickRatio &&
            metrics.lowerWickRatio > metrics.upperWickRatio &&
            metrics.closeLocation >= 0.50
    }

    /**
     * Shooting Star / Inverted Hammer rejection from above: long upper wick, body parked in the
     * lower portion of the range. Used for supply-side taps (PDH sweep, bearish CZC retest).
     */
    fun isShootingStar(candle: Candle, minUpperWickRatio: Double = 0.50): Boolean {
        val metrics = CandleQuality.analyze(candle)
        if (metrics.range <= EPS) return false
        return metrics.upperWickRatio >= minUpperWickRatio &&
            metrics.upperWickRatio > metrics.lowerWickRatio &&
            metrics.closeLocation <= 0.50
    }

    /**
     * Morning Star: a down candle, a small-bodied indecision candle gapping/stalling below it, then
     * an up candle closing back into the first candle's body. The manual's bullish confirmation
     * pattern for Breaker Blocks, Mitigation Blocks, Golden Zone taps and QFL lower-band entries.
     */
    fun isMorningStar(first: Candle, middle: Candle, last: Candle): Boolean {
        if (!isBearish(first) || !isBullish(last)) return false
        val firstBody = body(first)
        val lastBody = body(last)
        if (firstBody <= EPS || lastBody <= EPS) return false
        val middleBody = body(middle)
        // The star must be the small indecisive candle between two decisive ones.
        if (middleBody > firstBody * 0.5 || middleBody > lastBody * 0.5) return false
        if (bodyHigh(middle) > bodyLow(first)) return false
        return last.close > (first.open + first.close) / 2.0
    }

    /**
     * Evening Star: the bearish mirror of [isMorningStar]. Confirmation for supply-side taps and
     * QFL upper-band exhaustion entries.
     */
    fun isEveningStar(first: Candle, middle: Candle, last: Candle): Boolean {
        if (!isBullish(first) || !isBearish(last)) return false
        val firstBody = body(first)
        val lastBody = body(last)
        if (firstBody <= EPS || lastBody <= EPS) return false
        val middleBody = body(middle)
        if (middleBody > firstBody * 0.5 || middleBody > lastBody * 0.5) return false
        if (bodyLow(middle) < bodyHigh(first)) return false
        return last.close < (first.open + first.close) / 2.0
    }

    /**
     * Authoritative bullish confirmation inside a demand zone: a Hammer, a bullish engulfing of the
     * prior candle, or a Morning Star completing on [index].
     */
    fun hasBullishConfirmation(candles: List<Candle>, index: Int): Boolean {
        val current = candles.getOrNull(index) ?: return false
        if (isHammer(current)) return true
        val prev = candles.getOrNull(index - 1) ?: return false
        if (CandleQuality.isBullishEngulfing(prev, current)) return true
        val prev2 = candles.getOrNull(index - 2) ?: return false
        return isMorningStar(prev2, prev, current)
    }

    /**
     * Authoritative bearish confirmation inside a supply zone: a Shooting Star, a bearish engulfing
     * of the prior candle, or an Evening Star completing on [index].
     */
    fun hasBearishConfirmation(candles: List<Candle>, index: Int): Boolean {
        val current = candles.getOrNull(index) ?: return false
        if (isShootingStar(current)) return true
        val prev = candles.getOrNull(index - 1) ?: return false
        if (CandleQuality.isBearishEngulfing(prev, current)) return true
        val prev2 = candles.getOrNull(index - 2) ?: return false
        return isEveningStar(prev2, prev, current)
    }

    /**
     * Count of consecutive candles immediately before [endIndexExclusive] that share [bullish]
     * body direction. Used for the manual's "minimum 3 consecutive green/red candles" impulse test.
     */
    fun consecutiveRunLength(
        candles: List<Candle>,
        endIndexExclusive: Int,
        bullish: Boolean
    ): Int {
        var count = 0
        var i = endIndexExclusive - 1
        while (i >= 0) {
            val matches = if (bullish) isBullish(candles[i]) else isBearish(candles[i])
            if (!matches) break
            count++
            i--
        }
        return count
    }
}
