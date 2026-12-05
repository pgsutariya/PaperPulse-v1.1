package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class CurveLineConfig(
    /** Manual: "15-Minute, 1-Hour". */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1
    ),
    val swingLeftBars: Int = 2,
    val swingRightBars: Int = 2,
    /** Three consecutive pivots are the minimum needed to read curvature. */
    val minPivots: Int = 3,
    /** The decelerating leg must be genuinely negative-sloped (price units per bar). */
    val minSlopeMagnitudeAtrMultiple: Double = 0.04,
    val maxBarsSinceBreakout: Int = 25,
    val retestAtrTolerance: Double = 0.35,
    val stopBufferAtrMultiple: Double = 0.18
)

/**
 * **Normal Bending & Advanced Curve Line Strategy** — manual §6.2.
 *
 * During institutional markup or markdown, momentum accelerates non-linearly, so a straight
 * trendline misreads the structure. The manual tracks the curvature with the Info Line tool: an
 * initially steep negative readout (its example is -41 degrees) means momentum is still
 * decelerating; once the angle flips positive, the curving foundation is validated and expansion
 * follows.
 *
 * Implemented as slope sign analysis across consecutive confirmed pivots — the slope between the
 * first two pivots must be negative and the slope into the newest pivot positive (mirrored for a
 * rolling top). On the breakout of the curve, the preceding supply leg is measured and projected,
 * subdivided into the manual's 50% and 100% levels, giving its four-stage target ladder:
 * **TP1 at the 50% box level, TP2 at 100%, TP3 at 1.5x and TP4 at the 2.0x full impulse
 * projection.**
 */
class CurveLineDetector(
    private val config: CurveLineConfig = CurveLineConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.CURVE_LINE
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    private data class Curve(
        val side: TradeSide,
        /** Price level whose break validates the curve. */
        val breakoutLevel: Double,
        val breakoutIndex: Int,
        /** Vertical span of the preceding supply/demand leg. */
        val legHeight: Double,
        val boxLow: Double,
        val boxHigh: Double,
        val curveFloor: Double
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 25) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val curve = findCurve(candles, avgRange, lastIdx) ?: return PatternDetectionResult()
        val isLong = curve.side == TradeSide.LONG

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.CURVE_LINE,
            side = curve.side,
            high = curve.boxHigh,
            low = curve.boxLow,
            startTimeMillis = candles[curve.breakoutIndex].timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = if (isLong) "Curve breakout projection box" else "Curve breakdown projection box"
        )

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = listOf(zone))
        }

        // Entry is the retest of the curve or the near boundary of the projected box.
        val tolerance = avgRange * config.retestAtrTolerance
        // The broken level itself is the retest line in both directions.
        val retestLevel = curve.breakoutLevel
        val retested = last.low <= retestLevel + tolerance && last.high >= retestLevel - tolerance
        if (!retested) return PatternDetectionResult(zones = listOf(zone))

        val confirmed = if (isLong) {
            InstitutionalCandleFilters.hasBullishConfirmation(candles, lastIdx)
        } else {
            InstitutionalCandleFilters.hasBearishConfirmation(candles, lastIdx)
        }
        if (!confirmed) return PatternDetectionResult(zones = listOf(zone))

        val buffer = avgRange * config.stopBufferAtrMultiple
        val entry = last.close
        // Behind the curved support line (or the 50% box level, whichever is nearer the trade).
        val stop = if (isLong) curve.curveFloor - buffer else curve.curveFloor + buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult(zones = listOf(zone))

        // TP1 = 50% box, TP2 = 100% box. TP3/TP4 (1.5x / 2.0x) are published in the rationale.
        val half = curve.legHeight * 0.5
        val target1 = if (isLong) curve.breakoutLevel + half else curve.breakoutLevel - half
        val target2 = if (isLong) {
            curve.breakoutLevel + curve.legHeight
        } else {
            curve.breakoutLevel - curve.legHeight
        }
        val tp3 = if (isLong) {
            curve.breakoutLevel + curve.legHeight * 1.5
        } else {
            curve.breakoutLevel - curve.legHeight * 1.5
        }
        val tp4 = if (isLong) {
            curve.breakoutLevel + curve.legHeight * 2.0
        } else {
            curve.breakoutLevel - curve.legHeight * 2.0
        }

        val metrics = CandleQuality.analyze(last, avgRange)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.CURVE_LINE,
            side = curve.side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(58, metrics, abs(target1 - entry) / risk),
            zone = zone,
            isSecondEntry = true,
            reasons = listOf(
                "Pivot slope flipped from decelerating-negative to positive: the curving " +
                    "${if (isLong) "base" else "top"} is validated and the curve broke at " +
                    "${ManualSetupSupport.fmt(curve.breakoutLevel)}",
                "Preceding leg ${ManualSetupSupport.fmt(curve.legHeight)} projected onto the breakout, " +
                    "subdivided at 50% and 100%",
                "Entry on the curve retest ${ManualSetupSupport.fmt(entry)} • SL behind the curve " +
                    "${ManualSetupSupport.fmt(stop)} • TP1 ${ManualSetupSupport.fmt(target1)} • " +
                    "TP2 ${ManualSetupSupport.fmt(target2)} • TP3 ${ManualSetupSupport.fmt(tp3)} • " +
                    "TP4 ${ManualSetupSupport.fmt(tp4)}"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }

    private fun findCurve(candles: List<Candle>, avgRange: Double, lastIdx: Int): Curve? {
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        if (swings.size < config.minPivots) return null
        val minSlope = avgRange * config.minSlopeMagnitudeAtrMultiple
        val earliest = (lastIdx - config.maxBarsSinceBreakout).coerceAtLeast(2)

        // Rolling base: successive lows decelerate then turn up.
        val lows = swings.filter { it.type == SwingType.LOW }
        if (lows.size >= config.minPivots) {
            val p = lows.takeLast(config.minPivots)
            val slopes = p.zipWithNext { a, b ->
                val bars = (b.index - a.index).coerceAtLeast(1)
                (b.price - a.price) / bars
            }
            if (slopes.first() < -minSlope && slopes.last() > minSlope) {
                val baseStart = p.first().index
                val ceiling = swings
                    .filter { it.type == SwingType.HIGH && it.index > baseStart }
                    .maxByOrNull { it.price }
                if (ceiling != null) {
                    val breakoutIdx = ((ceiling.index + 1)..lastIdx).firstOrNull {
                        candles[it].close > ceiling.price
                    }
                    if (breakoutIdx != null && breakoutIdx >= earliest && breakoutIdx < lastIdx) {
                        val legHigh = (0 until baseStart).maxOfOrNull { candles[it].high }
                        val curveFloor = p.minOf { it.price }
                        if (legHigh != null && legHigh > curveFloor) {
                            val legHeight = legHigh - curveFloor
                            return Curve(
                                side = TradeSide.LONG,
                                breakoutLevel = ceiling.price,
                                breakoutIndex = breakoutIdx,
                                legHeight = legHeight,
                                boxLow = ceiling.price,
                                boxHigh = ceiling.price + legHeight,
                                curveFloor = curveFloor
                            )
                        }
                    }
                }
            }
        }

        // Rolling top: successive highs decelerate then turn down.
        val highs = swings.filter { it.type == SwingType.HIGH }
        if (highs.size >= config.minPivots) {
            val p = highs.takeLast(config.minPivots)
            val slopes = p.zipWithNext { a, b ->
                val bars = (b.index - a.index).coerceAtLeast(1)
                (b.price - a.price) / bars
            }
            if (slopes.first() > minSlope && slopes.last() < -minSlope) {
                val topStart = p.first().index
                val floor = swings
                    .filter { it.type == SwingType.LOW && it.index > topStart }
                    .minByOrNull { it.price }
                if (floor != null) {
                    val breakoutIdx = ((floor.index + 1)..lastIdx).firstOrNull {
                        candles[it].close < floor.price
                    }
                    if (breakoutIdx != null && breakoutIdx >= earliest && breakoutIdx < lastIdx) {
                        val legLow = (0 until topStart).minOfOrNull { candles[it].low }
                        val curveCeiling = p.maxOf { it.price }
                        if (legLow != null && curveCeiling > legLow) {
                            val legHeight = curveCeiling - legLow
                            return Curve(
                                side = TradeSide.SHORT,
                                breakoutLevel = floor.price,
                                breakoutIndex = breakoutIdx,
                                legHeight = legHeight,
                                boxLow = floor.price - legHeight,
                                boxHigh = floor.price,
                                curveFloor = curveCeiling
                            )
                        }
                    }
                }
            }
        }
        return null
    }
}
