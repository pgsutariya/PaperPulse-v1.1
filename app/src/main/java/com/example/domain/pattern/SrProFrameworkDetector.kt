package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class SrProFrameworkConfig(
    /** Manual: the indicator "identifies structural displacement across multiple timeframes". */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1,
        Timeframe.H4
    ),
    val swingLeftBars: Int = 2,
    val swingRightBars: Int = 2,
    /** Manual: "a pre-calculated 1:4 Risk-to-Reward target line". */
    val targetRr: Double = 4.0,
    /** Manual: "close 50% volume at 1:2 RR and move the protective stop to Cost-to-Cost". */
    val partialRr: Double = 2.0,
    val stopBufferAtrMultiple: Double = 0.15,
    /** The displacement candle must clear the broken structure by this much to count. */
    val minBreakAtrMultiple: Double = 0.05
)

/**
 * **SR Pro / SRR Framework** — manual §7.2.
 *
 * The manual describes this as the author's own synthesis: *"the creator synthesized these manual
 * price action, displacement, and OCL rules into a proprietary automated indicator known as SR Pro /
 * SRR. The indicator codifies institutional displacement algorithms into direct on-screen execution
 * boxes."*
 *
 * So this detector is deliberately a composite of the primitives the rest of the manual establishes,
 * rather than a new pattern:
 *  - structural displacement — a qualifying Marubozu (not a Neutral Marubozu, per §7.3) that closes
 *    through a confirmed swing, i.e. a Break of Structure;
 *  - trend alignment, so boxes are not printed against the prevailing structure;
 *  - an execution box drawn from the displacement candle's body, with an **integrated stop-loss
 *    boundary** at its opposite extreme and a **pre-calculated 1:4 target line**.
 *
 * Per the manual's execution discipline, entry is the **bar close of the printed signal box**, and
 * the 1:2 partial plus Cost-to-Cost instruction is carried in the signal rationale.
 */
class SrProFrameworkDetector(
    private val config: SrProFrameworkConfig = SrProFrameworkConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.SR_PRO
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 15) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        // The box only prints off genuine displacement.
        if (!InstitutionalCandleFilters.qualifiesAsDisplacement(last, avgRange)) {
            return PatternDetectionResult()
        }

        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        if (swings.isEmpty()) return PatternDetectionResult()
        val minBreak = avgRange * config.minBreakAtrMultiple

        val isLong = InstitutionalCandleFilters.isBullish(last)
        val side = if (isLong) TradeSide.LONG else TradeSide.SHORT
        if (!TrendFilter.isAligned(candles, side, allowNeutral = true)) return PatternDetectionResult()

        // Structural displacement: the close must break the most recent opposing confirmed swing.
        val broken = if (isLong) {
            swings.filter { it.type == SwingType.HIGH && it.index < lastIdx }
                .lastOrNull()
                ?.takeIf { last.close > it.price + minBreak }
        } else {
            swings.filter { it.type == SwingType.LOW && it.index < lastIdx }
                .lastOrNull()
                ?.takeIf { last.close < it.price - minBreak }
        } ?: return PatternDetectionResult()

        val buffer = avgRange * config.stopBufferAtrMultiple
        val entry = last.close
        // Integrated stop boundary at the opposite extreme of the displacement candle.
        val stop = if (isLong) last.low - buffer else last.high + buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult()

        val target1 = ManualSetupSupport.rrTarget(entry, risk, config.targetRr, isLong)
        val partial = ManualSetupSupport.rrTarget(entry, risk, config.partialRr, isLong)

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.SR_PRO,
            side = side,
            high = InstitutionalCandleFilters.bodyHigh(last),
            low = InstitutionalCandleFilters.bodyLow(last),
            startTimeMillis = last.timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = if (isLong) "SR Pro Buy Box" else "SR Pro Sell Box"
        )

        val metrics = CandleQuality.analyze(last, avgRange)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.SR_PRO,
            side = side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            // The 1:2 partial line travels as target2 so the UI can show both milestones.
            target2 = partial,
            confidence = ManualSetupSupport.confidence(64, metrics, config.targetRr),
            zone = zone,
            reasons = listOf(
                "${if (isLong) "Buy" else "Sell"} Box: displacement Marubozu closed through the " +
                    "confirmed swing ${ManualSetupSupport.fmt(broken.price)} — structural " +
                    "Break of Structure in an aligned trend",
                "Integrated stop boundary ${ManualSetupSupport.fmt(stop)} at the opposite candle " +
                    "extreme • pre-calculated 1:4 target ${ManualSetupSupport.fmt(target1)}",
                "Execution discipline: market order on this bar close, close 50% at the 1:2 line " +
                    "${ManualSetupSupport.fmt(partial)} and move the stop to Cost-to-Cost"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }
}
