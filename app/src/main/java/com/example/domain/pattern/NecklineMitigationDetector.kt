package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class NecklineMitigationConfig(
    /** Manual: "1-Minute, 5-Minute, 15-Minute". */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M1,
        Timeframe.M3,
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30
    ),
    val swingLeftBars: Int = 2,
    val swingRightBars: Int = 2,
    /** The two pattern legs must be separated by at least this many bars. */
    val minLegSeparation: Int = 3,
    /** The structural tilt must be real, not noise. */
    val minTiltAtrMultiple: Double = 0.10,
    val maxBarsSinceBreakout: Int = 40,
    val stopBufferAtrMultiple: Double = 0.15
)

/**
 * **W-Pattern & M-Pattern Neckline Mitigation Blocks** — manual §5.4.
 *
 * A Mitigation Block is a neckline that failed to hold and flipped polarity on retest. Applied to
 * double-bottom (W) and double-top (M) structures it gives a low-risk continuation entry after a
 * confirmed breakout.
 *
 * The manual insists on *asymmetry*, which is what distinguishes this from a textbook double bottom:
 *  - **Bullish (W)** — the **Left Low is lower and the Right Low is higher**, an upward structural
 *    tilt;
 *  - **Bearish (M)** — the **Left High is higher and the Right High is lower**, a downward tilt.
 *
 * Price must break the central neckline with displacement, then tap the Mitigation Block **without
 * violating the originating swing low/high of the pattern** — "If price breaches the originating
 * pattern extreme before retesting the neckline, the setup is invalidated."
 */
class NecklineMitigationDetector(
    private val config: NecklineMitigationConfig = NecklineMitigationConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.NECKLINE_MITIGATION
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    private data class MitigationBlock(
        val side: TradeSide,
        val blockHigh: Double,
        val blockLow: Double,
        val breakoutIndex: Int,
        /** Originating pattern extreme whose violation invalidates the setup. */
        val patternExtreme: Double,
        /** Supply/demand wave preceding the pattern, used as the terminal target. */
        val precedingWave: Double
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 20) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val block = findBlock(candles, avgRange, lastIdx) ?: return PatternDetectionResult()
        val isLong = block.side == TradeSide.LONG

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.NECKLINE_MITIGATION,
            side = block.side,
            high = block.blockHigh,
            low = block.blockLow,
            startTimeMillis = candles[block.breakoutIndex].timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = if (isLong) "W neckline Mitigation Block" else "M neckline Mitigation Block"
        )

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = listOf(zone))
        }

        // Invalidation: the originating pattern extreme must survive until the retest.
        val violated = ((block.breakoutIndex + 1)..lastIdx).any { i ->
            if (isLong) candles[i].low < block.patternExtreme else candles[i].high > block.patternExtreme
        }
        if (violated) {
            return PatternDetectionResult(
                zones = listOf(
                    zone.copy(isInvalidated = true, invalidatedAtMillis = last.timestamp.toEpochMilli())
                )
            )
        }

        val tapped = last.low <= block.blockHigh && last.high >= block.blockLow
        if (!tapped) return PatternDetectionResult(zones = listOf(zone))

        val confirmed = if (isLong) {
            InstitutionalCandleFilters.hasBullishConfirmation(candles, lastIdx)
        } else {
            InstitutionalCandleFilters.hasBearishConfirmation(candles, lastIdx)
        }
        if (!confirmed) return PatternDetectionResult(zones = listOf(zone))

        val buffer = avgRange * config.stopBufferAtrMultiple
        val entry = last.close
        val stop = if (isLong) {
            minOf(block.blockLow, last.low) - buffer
        } else {
            maxOf(block.blockHigh, last.high) + buffer
        }
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult(zones = listOf(zone))

        // T1: nearest intermediate BOS. T2: the full preceding supply/demand wave.
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        val bos = if (isLong) {
            swings.filter { it.type == SwingType.HIGH && it.price > entry }.minByOrNull { it.price }?.price
        } else {
            swings.filter { it.type == SwingType.LOW && it.price < entry }.maxByOrNull { it.price }?.price
        }
        val target1 = bos ?: ManualSetupSupport.rrTarget(entry, risk, 2.0, isLong)
        val target2 = block.precedingWave

        val metrics = CandleQuality.analyze(last, avgRange)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.NECKLINE_MITIGATION,
            side = block.side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(63, metrics, abs(target1 - entry) / risk),
            zone = zone,
            isSecondEntry = true,
            reasons = listOf(
                "${if (isLong) "W-pattern (Left Low lower, Right Low higher)" else "M-pattern (Left High higher, Right High lower)"} " +
                    "broke its neckline with displacement; the breakout range " +
                    "${ManualSetupSupport.fmt(block.blockLow)}-${ManualSetupSupport.fmt(block.blockHigh)} " +
                    "is the Mitigation Block",
                "Retest tapped the block with the originating pattern extreme " +
                    "${ManualSetupSupport.fmt(block.patternExtreme)} still intact",
                "Entry ${ManualSetupSupport.fmt(entry)} • SL ${ManualSetupSupport.fmt(stop)} • " +
                    "T1 BOS ${ManualSetupSupport.fmt(target1)} (50% partial, then CTC) • " +
                    "T2 full preceding wave ${ManualSetupSupport.fmt(target2)}"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }

    private fun findBlock(candles: List<Candle>, avgRange: Double, lastIdx: Int): MitigationBlock? {
        val swings = SwingDetector.detectSwings(candles, config.swingLeftBars, config.swingRightBars)
        if (swings.size < 3) return null
        val minTilt = avgRange * config.minTiltAtrMultiple
        val earliest = (lastIdx - config.maxBarsSinceBreakout).coerceAtLeast(2)

        val lows = swings.filter { it.type == SwingType.LOW }
        val highs = swings.filter { it.type == SwingType.HIGH }

        // Bullish W: left low lower, right low higher, neckline = the high between them.
        for (i in lows.indices.reversed()) {
            for (j in (i - 1) downTo 0) {
                val right = lows[i]
                val left = lows[j]
                if (right.index - left.index < config.minLegSeparation) continue
                if (right.price - left.price < minTilt) continue // needs the upward tilt
                val neckline = highs.filter { it.index in (left.index + 1) until right.index }
                    .maxByOrNull { it.price } ?: continue

                val breakoutIdx = ((right.index + 1)..lastIdx).firstOrNull { k ->
                    candles[k].close > neckline.price &&
                        InstitutionalCandleFilters.qualifiesAsDisplacement(candles[k], avgRange)
                } ?: continue
                if (breakoutIdx < earliest || breakoutIdx >= lastIdx) continue

                val breakout = candles[breakoutIdx]
                val preceding = (0 until left.index).maxOfOrNull { candles[it].high } ?: continue
                return MitigationBlock(
                    side = TradeSide.LONG,
                    blockHigh = maxOf(neckline.price, InstitutionalCandleFilters.bodyLow(breakout)),
                    blockLow = minOf(neckline.price, breakout.low),
                    breakoutIndex = breakoutIdx,
                    patternExtreme = left.price,
                    precedingWave = preceding
                )
            }
        }

        // Bearish M: left high higher, right high lower, neckline = the low between them.
        for (i in highs.indices.reversed()) {
            for (j in (i - 1) downTo 0) {
                val right = highs[i]
                val left = highs[j]
                if (right.index - left.index < config.minLegSeparation) continue
                if (left.price - right.price < minTilt) continue // needs the downward tilt
                val neckline = lows.filter { it.index in (left.index + 1) until right.index }
                    .minByOrNull { it.price } ?: continue

                val breakoutIdx = ((right.index + 1)..lastIdx).firstOrNull { k ->
                    candles[k].close < neckline.price &&
                        InstitutionalCandleFilters.qualifiesAsDisplacement(candles[k], avgRange)
                } ?: continue
                if (breakoutIdx < earliest || breakoutIdx >= lastIdx) continue

                val breakout = candles[breakoutIdx]
                val preceding = (0 until left.index).minOfOrNull { candles[it].low } ?: continue
                return MitigationBlock(
                    side = TradeSide.SHORT,
                    blockHigh = maxOf(neckline.price, breakout.high),
                    blockLow = minOf(neckline.price, InstitutionalCandleFilters.bodyHigh(breakout)),
                    breakoutIndex = breakoutIdx,
                    patternExtreme = left.price,
                    precedingWave = preceding
                )
            }
        }
        return null
    }
}
