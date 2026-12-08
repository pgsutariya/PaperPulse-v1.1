package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe

data class ClassicCandlestickConfig(
    /**
     * Classic candlestick reversals are read on bars that represent a real auction. Sub-minute,
     * 1-minute and 3-minute bars are dominated by microstructure, where a "long lower shadow" is
     * usually one thin print rather than a rejection, so the band starts at 5 minutes.
     *
     * It stops at the daily bar on purpose: [PatternSignalEngineConfig.retentionMillis] prunes
     * stored signals after seven days, so a weekly setup would be dropped before its next bar even
     * closed.
     */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1,
        Timeframe.H4,
        Timeframe.D1
    ),
    /**
     * Enough history for all three windows these detectors need at once: a 14-bar average range,
     * the [CandlestickGeometry.PRIOR_TREND_LOOKBACK] bars of prior leg, and up to three pattern
     * bars. Also clears `TechnicalIndicators.atr`'s own `period + 1` minimum.
     */
    val minCandles: Int = 20,
    val atrPeriod: Int = 14,
    val averageRangeLookback: Int = 14,
    val riskRewardT1: Double = 2.0,
    val riskRewardT2: Double = 3.0,
    val riskRewardT3: Double = 4.0
)

/**
 * Shared skeleton for the classic Japanese candlestick reversal detectors.
 *
 * Every one of them does the same five things and differs only in the shape it recognises, so the
 * timeframe gate, the history guard, the average-range and ATR baselines, the prior-trend test, the
 * stop/target geometry and the zone assembly all live here. A subclass supplies its anatomy test and
 * its rationale text; it cannot get the risk geometry wrong because it never touches it.
 *
 * Stops and targets come from [MicroSLCalculator] with the instrument's own risk profile, exactly as
 * [CzcDetector] and [BlockDetector] do, so a Hammer on CRUDEOIL gets a commodity-width stop and the
 * same Hammer on RELIANCE gets an equity-width one. The protective extreme is the pattern's own
 * extreme — the low of every candle in the pattern for a long, the high for a short — which is the
 * price that invalidates the pattern if it trades through.
 */
abstract class ClassicCandlestickDetector(
    protected val config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : PatternDetector {

    override val supportedTimeframes: Set<Timeframe> get() = config.allowedTimeframes

    /** How many candles the pattern occupies, ending on the most recent closed bar. */
    protected abstract val patternBars: Int

    /** The side this pattern always trades; classic reversals are directional by construction. */
    protected abstract val side: TradeSide

    /** Chart label for the zone drawn around the pattern. */
    protected abstract val zoneLabel: String

    /**
     * Confidence floor before [ManualSetupSupport.confidence] adjusts for the trigger candle's
     * grade. Ordered by how much corroboration the pattern carries on its own: three-candle
     * formations highest, then engulfings, then the partial-reclaim pairs, then single pin bars,
     * with the doji variants lowest because a doji is a warning rather than a trigger. All of them
     * stay below the institutional setups' ceiling, which is the right ordering for an advisory
     * feed: a Hammer should never outrank a mapped order block.
     */
    protected abstract val confidenceBase: Int

    /**
     * Returns the rationale lines when [window] — exactly [patternBars] candles ending on the last
     * closed bar — matches this pattern, or `null` when it does not.
     */
    protected abstract fun match(window: List<Candle>, averageRange: Double): List<String>?

    /**
     * Prior-leg requirement. A bullish reversal must stand at the low of a falling leg and a
     * bearish one at the high of a rising leg; subclasses override only if their pattern is neutral.
     */
    protected open fun hasPriorLeg(
        candles: List<Candle>,
        patternStartIndex: Int,
        averageRange: Double,
        patternLow: Double,
        patternHigh: Double
    ): Boolean = if (side == TradeSide.LONG) {
        CandlestickGeometry.hasPriorDownLeg(candles, patternStartIndex, averageRange, patternLow)
    } else {
        CandlestickGeometry.hasPriorUpLeg(candles, patternStartIndex, averageRange, patternHigh)
    }

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < config.minCandles) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val startIdx = lastIdx - patternBars + 1
        if (startIdx <= 0) return PatternDetectionResult()

        val averageRange = CandleQuality.averageRange(
            candles = candles,
            endIndex = lastIdx,
            lookback = config.averageRangeLookback
        )
        if (averageRange <= 0.0) return PatternDetectionResult()

        val window = candles.subList(startIdx, lastIdx + 1)
        val trigger = window.last()
        val patternLow = window.minOf { it.low }
        val patternHigh = window.maxOf { it.high }
        if (patternHigh - patternLow <= 0.0) return PatternDetectionResult()

        // MicroSLCalculator requires positive, finite prices; a feed glitch must not throw here.
        if (!trigger.close.isFinite() || trigger.close <= 0.0) return PatternDetectionResult()
        if (!patternLow.isFinite() || patternLow <= 0.0) return PatternDetectionResult()
        if (!patternHigh.isFinite()) return PatternDetectionResult()

        // A reversal read off a bar materially smaller than its neighbours is reading noise: the
        // rejection it claims to show happened inside a range too small to have rejected anything.
        if ((trigger.high - trigger.low) < averageRange * MIN_TRIGGER_RELATIVE_RANGE) {
            return PatternDetectionResult()
        }

        val reasons = match(window, averageRange) ?: return PatternDetectionResult()
        if (!hasPriorLeg(candles, startIdx, averageRange, patternLow, patternHigh)) {
            return PatternDetectionResult()
        }

        val atr = TechnicalIndicators.atr(candles, config.atrPeriod).lastOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?: averageRange

        val slResult = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = side,
                entryPrice = trigger.close,
                structureExtreme = if (side == TradeSide.LONG) patternLow else patternHigh,
                atr = atr,
                profile = MicroSLCalculator.resolveProfile(context.symbol, context.segment),
                riskRewardT1 = config.riskRewardT1,
                riskRewardT2 = config.riskRewardT2,
                riskRewardT3 = config.riskRewardT3
            )
        )

        val zone = ManualSetupSupport.zone(
            context = context,
            type = patternType,
            side = side,
            high = patternHigh,
            low = patternLow,
            startTimeMillis = window.first().timestamp.toEpochMilli(),
            endTimeMillis = trigger.timestamp.toEpochMilli(),
            label = zoneLabel
        )

        val legTravel = CandlestickGeometry.priorLegTravel(candles, startIdx)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = patternType,
            side = side,
            barIndex = lastIdx,
            candle = trigger,
            entry = slResult.entryPrice,
            stop = slResult.stopLoss,
            target1 = slResult.target1,
            target2 = slResult.target2,
            target3 = slResult.target3,
            confidence = ManualSetupSupport.confidence(
                base = confidenceBase,
                metrics = CandleQuality.analyze(trigger, averageRange),
                rewardMultiple = config.riskRewardT1
            ),
            zone = zone,
            reasons = reasons + listOf(
                "Prints at the ${if (side == TradeSide.LONG) "low" else "high"} of a " +
                    "${CandlestickGeometry.PRIOR_TREND_LOOKBACK}-bar " +
                    "${if (side == TradeSide.LONG) "decline" else "advance"} of " +
                    "${ManualSetupSupport.fmt(legTravel)} — the leg it reverses",
                "Entry at the close ${ManualSetupSupport.fmt(slResult.entryPrice)} • SL beyond the " +
                    "pattern extreme ${ManualSetupSupport.fmt(slResult.stopLoss)} • " +
                    "T1 ${ManualSetupSupport.fmt(slResult.target1)} • " +
                    "T2 ${ManualSetupSupport.fmt(slResult.target2)} • " +
                    "T3 ${ManualSetupSupport.fmt(slResult.target3)}"
            )
        ) ?: return PatternDetectionResult()

        return PatternDetectionResult(signals = listOf(signal), zones = listOf(zone))
    }

    companion object {
        /**
         * Minimum range of the trigger candle against the recent average. At 0.70 the bar is still
         * an ordinary bar; below that it is a compression bar, and a reversal pattern drawn on one
         * is describing a move that never had the size to mean anything.
         */
        const val MIN_TRIGGER_RELATIVE_RANGE = 0.70
    }
}
