package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe

/*
 * The three doji variants.
 *
 * All three share a body under CandlestickGeometry.DOJI_MAX_BODY_RATIO of the range; where the
 * shadows sit is what gives each one its meaning, and the three shapes are mutually exclusive by
 * construction (see the threshold reasoning in CandlestickGeometry).
 *
 * The Dragonfly and the Gravestone are directional — a long shadow on one side with nothing on the
 * other is a rejection, and it names a side. The standard Doji is not, and DojiDetector below
 * publishes a chart zone with no signal rather than inventing one.
 */

/**
 * **Dragonfly Doji** — a T: negligible body at the top of a long lower shadow, at the low of a
 * decline.
 *
 * Geometrically the extreme case of a Hammer, with the body collapsed to a line. Treated separately
 * because the collapsed body is weaker evidence than a Hammer's held body — the session closed
 * exactly where it opened, so the buyers took the level back but finished no further ahead. Hence
 * the lowest confidence floor of the classic set.
 */
class DragonflyDojiDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.DRAGONFLY_DOJI
    override val patternBars: Int = 1
    override val side: TradeSide = TradeSide.LONG
    override val zoneLabel: String = "Dragonfly Doji"
    override val confidenceBase: Int = 46

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val candle = window.last()
        if (!CandlestickGeometry.isDragonflyDoji(candle, averageRange)) return null
        val m = CandleQuality.analyze(candle, averageRange)
        return listOf(
            "Dragonfly Doji: body only ${CandlestickGeometry.pct(m.bodyRatio)} of the range with the " +
                "upper shadow at ${CandlestickGeometry.pct(m.upperWickRatio)}, which forces a lower " +
                "shadow of ${CandlestickGeometry.pct(m.lowerWickRatio)}",
            "Price was driven to ${ManualSetupSupport.fmt(candle.low)} and closed back at " +
                "${ManualSetupSupport.fmt(candle.close)}, level with the open — the low was refused " +
                "outright, though the close finished no further ahead than it started"
        )
    }
}

/**
 * **Gravestone Doji** — the mirror of [DragonflyDojiDetector] at the high of an advance: negligible
 * body at the bottom of a long upper shadow.
 */
class GravestoneDojiDetector(
    config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : ClassicCandlestickDetector(config) {

    override val patternType: PatternType = PatternType.GRAVESTONE_DOJI
    override val patternBars: Int = 1
    override val side: TradeSide = TradeSide.SHORT
    override val zoneLabel: String = "Gravestone Doji"
    override val confidenceBase: Int = 46

    override fun match(window: List<Candle>, averageRange: Double): List<String>? {
        val candle = window.last()
        if (!CandlestickGeometry.isGravestoneDoji(candle, averageRange)) return null
        val m = CandleQuality.analyze(candle, averageRange)
        return listOf(
            "Gravestone Doji: body only ${CandlestickGeometry.pct(m.bodyRatio)} of the range with " +
                "the lower shadow at ${CandlestickGeometry.pct(m.lowerWickRatio)}, which forces an " +
                "upper shadow of ${CandlestickGeometry.pct(m.upperWickRatio)}",
            "Price was marked up to ${ManualSetupSupport.fmt(candle.high)} and closed back at " +
                "${ManualSetupSupport.fmt(candle.close)}, level with the open — the entire excursion " +
                "above was rejected and left unsold"
        )
    }
}

/**
 * **Doji (standard)** — a cross: a negligible body with a real shadow on both ends, interrupting a
 * trend.
 *
 * This detector deliberately emits a chart **zone and no signal**, which is why it does not extend
 * [ClassicCandlestickDetector].
 *
 * A standard doji means the auction finished where it began after trading both ways. That is
 * genuine information — it is how the classic literature marks the point a trend stops being
 * one-sided — but it names no direction. The institutional side of this codebase already treats the
 * shape that way: [InstitutionalCandleFilters.isAwarenessCandle] exists so that detectors *stand
 * aside* when one prints. A [PatternSignal] cannot be built without a [TradeSide], so emitting one
 * here would mean picking a side the pattern does not have and publishing an entry, stop and three
 * targets off it. The zone marks the bar on the chart and leaves the read to the trader.
 *
 * [PatternZone] does require a side for its colour, and that side is taken as the opposite of the
 * leg the doji interrupts — the direction a reversal from here would take — not as a recommendation.
 */
class DojiDetector(
    private val config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.DOJI
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < config.minCandles) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val candle = candles[lastIdx]
        val averageRange = CandleQuality.averageRange(
            candles = candles,
            endIndex = lastIdx,
            lookback = config.averageRangeLookback
        )
        if (averageRange <= 0.0) return PatternDetectionResult()
        if (!CandlestickGeometry.isStandardDoji(candle, averageRange)) return PatternDetectionResult()

        // The side is the direction a reversal from here would take, used only for the zone colour.
        val side = when {
            CandlestickGeometry.hasPriorDownLeg(candles, lastIdx, averageRange, candle.low) ->
                TradeSide.LONG
            CandlestickGeometry.hasPriorUpLeg(candles, lastIdx, averageRange, candle.high) ->
                TradeSide.SHORT
            // A doji inside chop is just another quiet bar; only one interrupting a leg says anything.
            else -> return PatternDetectionResult()
        }

        val metrics = CandleQuality.analyze(candle, averageRange)
        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.DOJI,
            side = side,
            high = candle.high,
            low = candle.low,
            startTimeMillis = candle.timestamp.toEpochMilli(),
            endTimeMillis = candle.timestamp.toEpochMilli(),
            label = "Doji — indecision after a " +
                (if (side == TradeSide.LONG) "decline" else "advance") +
                " (body ${CandlestickGeometry.pct(metrics.bodyRatio)} of range)"
        )

        return PatternDetectionResult(zones = listOf(zone))
    }
}
