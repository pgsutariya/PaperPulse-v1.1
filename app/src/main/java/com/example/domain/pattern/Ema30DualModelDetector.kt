package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class Ema30DualModelConfig(
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M1,
        Timeframe.M3,
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1,
        Timeframe.H4
    ),
    /** Manual: "Apply an Exponential Moving Average with Length = 30, calculated on Close." */
    val emaPeriod: Int = 30,
    /** Manual: "mandatory 1:2 Risk-to-Reward minimum target". */
    val riskRewardT1: Double = 2.0,
    /** Manual: "with an allowable expansion to 1:3 RR". */
    val riskRewardT2: Double = 3.0,
    /** Stop buffer as a multiple of the recent average range. */
    val stopBufferAtrMultiple: Double = 0.12
)

/** Which of the manual's two 30-EMA entry models produced a signal. */
enum class Ema30Model(val label: String) {
    /** Model A — decisive Marubozu whose body centre is sliced by the 30 EMA. */
    CENTER_CROSS("Model A • Center-Cross Marubozu"),

    /** Model B — rejection wick bounce off the 30 EMA with the body held on the trend side. */
    REJECTION_BOUNCE("Model B • Rejection Wick Bounce")
}

/**
 * **30 EMA Dual-Model System** — manual §3.2.
 *
 * The 30 EMA is used as a standalone institutional trend boundary rather than as one half of a
 * lagging crossover pair. Two distinct entry models are recognised:
 *
 *  - **Model A — Center-Cross Marubozu**: a clean, decisive Marubozu whose body is sliced through
 *    its *vertical centre* by the 30 EMA, closing decisively on the breakout side. The manual's
 *    filtering rule is explicit: "If the 30 EMA only skims the top or bottom 25% edge of the candle
 *    body, reject the setup as a retail trap" — enforced by
 *    [InstitutionalCandleFilters.isCenterCross].
 *  - **Model B — Rejection Wick Bounce**: during an established trend price pulls back to touch the
 *    30 EMA and prints a pronounced rejection wick (Hammer bouncing up off the EMA, Shooting Star /
 *    Inverted Hammer bouncing down off its underside). "The candle body must remain strictly on the
 *    trending side of the moving average; no body closure through the EMA is permitted."
 *
 * Risk per manual: Model A stops just beyond the opposite side of the Marubozu, Model B behind the
 * tip of the rejection wick. Targets are a mandatory 1:2 RR minimum expanding to 1:3.
 */
class Ema30DualModelDetector(
    private val config: Ema30DualModelConfig = Ema30DualModelConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.EMA30_DUAL
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < config.emaPeriod + 3) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val emaSeries = TechnicalIndicators.ema(candles.map { it.close }, config.emaPeriod)
        val ema = emaSeries.getOrNull(lastIdx) ?: return PatternDetectionResult()
        val prevEma = emaSeries.getOrNull(lastIdx - 1) ?: return PatternDetectionResult()
        if (!ema.isFinite() || !prevEma.isFinite()) return PatternDetectionResult()

        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        // Awareness candles mean "stand aside until the sweep candle prints".
        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) return PatternDetectionResult()

        val signal = evaluateCenterCross(context, candles, lastIdx, ema, prevEma, avgRange)
            ?: evaluateRejectionBounce(context, candles, lastIdx, ema, avgRange)

        return PatternDetectionResult(signals = listOfNotNull(signal))
    }

    /** Model A — the EMA must slice the central 50% of a genuine Marubozu body. */
    private fun evaluateCenterCross(
        context: PatternDetectionContext,
        candles: List<Candle>,
        lastIdx: Int,
        ema: Double,
        prevEma: Double,
        avgRange: Double
    ): PatternSignal? {
        val last = candles[lastIdx]
        val prev = candles[lastIdx - 1]

        // §7.3: a Neutral Marubozu may never map a 30 EMA Center-Cross.
        if (!InstitutionalCandleFilters.qualifiesAsDisplacement(last, avgRange)) return null
        if (!InstitutionalCandleFilters.isCenterCross(last, ema)) return null

        val isLong = InstitutionalCandleFilters.isBullish(last)
        val side = if (isLong) TradeSide.LONG else TradeSide.SHORT

        // Body must close decisively on the breakout side, having arrived from the other side.
        if (isLong) {
            if (last.close <= ema) return null
            if (prev.close > prevEma) return null
        } else {
            if (last.close >= ema) return null
            if (prev.close < prevEma) return null
        }

        val entry = last.close
        val buffer = avgRange * config.stopBufferAtrMultiple
        val stop = if (isLong) last.low - buffer else last.high + buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return null

        return buildSignal(
            context = context,
            model = Ema30Model.CENTER_CROSS,
            side = side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            avgRange = avgRange,
            ema = ema,
            reasons = listOf(
                "${Ema30Model.CENTER_CROSS.label}: 30 EMA ${fmt(ema)} slices the vertical centre of a " +
                    "decisive ${if (isLong) "bullish" else "bearish"} Marubozu",
                "Body closed on the breakout side at ${fmt(entry)} after arriving from the " +
                    "${if (isLong) "underside" else "topside"} of the average",
                "SL just beyond the opposite Marubozu boundary ${fmt(stop)} • mandatory 1:2 RR, " +
                    "expandable to 1:3"
            )
        )
    }

    /** Model B — rejection wick off the EMA with the body held strictly on the trending side. */
    private fun evaluateRejectionBounce(
        context: PatternDetectionContext,
        candles: List<Candle>,
        lastIdx: Int,
        ema: Double,
        avgRange: Double
    ): PatternSignal? {
        val last = candles[lastIdx]

        // Price must actually interact with the average on this bar.
        if (last.low > ema || last.high < ema) return null

        val bodyHigh = InstitutionalCandleFilters.bodyHigh(last)
        val bodyLow = InstitutionalCandleFilters.bodyLow(last)

        val longSetup = bodyLow >= ema &&
            InstitutionalCandleFilters.isHammer(last) &&
            TrendFilter.isAligned(candles, TradeSide.LONG)
        val shortSetup = bodyHigh <= ema &&
            InstitutionalCandleFilters.isShootingStar(last) &&
            TrendFilter.isAligned(candles, TradeSide.SHORT)

        if (!longSetup && !shortSetup) return null
        val isLong = longSetup
        val side = if (isLong) TradeSide.LONG else TradeSide.SHORT

        val entry = last.close
        val buffer = avgRange * config.stopBufferAtrMultiple
        val stop = if (isLong) last.low - buffer else last.high + buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return null

        return buildSignal(
            context = context,
            model = Ema30Model.REJECTION_BOUNCE,
            side = side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            avgRange = avgRange,
            ema = ema,
            reasons = listOf(
                "${Ema30Model.REJECTION_BOUNCE.label}: ${if (isLong) "Hammer" else "Shooting Star"} " +
                    "rejected the 30 EMA ${fmt(ema)} with no body closure through it",
                "Body held strictly on the ${if (isLong) "bullish" else "bearish"} side • entry on the " +
                    "validated rejection close ${fmt(entry)}",
                "SL behind the rejection wick tip ${fmt(stop)} • 1:2 RR minimum, trail along the EMA " +
                    "slope after 1:2"
            )
        )
    }

    private fun buildSignal(
        context: PatternDetectionContext,
        model: Ema30Model,
        side: TradeSide,
        barIndex: Int,
        candle: Candle,
        entry: Double,
        stop: Double,
        avgRange: Double,
        ema: Double,
        reasons: List<String>
    ): PatternSignal {
        val isLong = side == TradeSide.LONG
        val risk = abs(entry - stop)
        val target1 = if (isLong) entry + risk * config.riskRewardT1 else entry - risk * config.riskRewardT1
        val target2 = if (isLong) entry + risk * config.riskRewardT2 else entry - risk * config.riskRewardT2
        val ts = candle.timestamp.toEpochMilli()
        val metrics = CandleQuality.analyze(candle, avgRange)

        var confidence = when (model) {
            Ema30Model.CENTER_CROSS -> 70
            Ema30Model.REJECTION_BOUNCE -> 62
        }
        confidence += when (metrics.grade) {
            CandleGrade.IMPULSE -> 15
            CandleGrade.SOLID -> 8
            CandleGrade.REJECTION -> if (model == Ema30Model.REJECTION_BOUNCE) 12 else 0
            CandleGrade.INDECISION -> -10
        }

        return PatternSignal(
            id = "${PatternType.EMA30_DUAL.name}_${context.symbol}_${context.timeframe.name}_" +
                "${side.name}_${ts}_${model.name}",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.EMA30_DUAL,
            side = side,
            barIndex = barIndex,
            signalTimestampMillis = ts,
            entryPrice = entry,
            stopLoss = stop,
            target1 = target1,
            target2 = target2,
            riskDistance = risk,
            riskPercent = if (entry != 0.0) risk / abs(entry) * 100.0 else 0.0,
            confidenceScore = confidence.coerceIn(0, 100),
            isSecondEntry = model == Ema30Model.REJECTION_BOUNCE,
            zone = PatternZone(
                id = "${PatternType.EMA30_DUAL.name}_${context.symbol}_${context.timeframe.name}_$ts",
                symbol = context.symbol,
                segment = context.segment,
                timeframe = context.timeframe,
                patternType = PatternType.EMA30_DUAL,
                side = side,
                high = maxOf(ema, entry),
                low = minOf(ema, entry),
                startTimeMillis = ts,
                endTimeMillis = ts,
                label = model.label,
                colorHex = if (isLong) "#26A69A" else "#EF5350"
            ),
            reasons = reasons
        )
    }

    private fun fmt(value: Double): String = String.format(java.util.Locale.US, "%.2f", value)
}
