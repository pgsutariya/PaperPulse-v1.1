package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlin.math.abs

data class IrlErlGapConfig(
    /** Manual: "Pattern Isolation (15-Minute or 1-Hour Chart)". */
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1,
        Timeframe.H4
    ),
    /** The un-swept wick must be a real channel, not a rounding artefact. */
    val minChannelAtrMultiple: Double = 0.08,
    val maxBarsSinceEngulfing: Int = 40,
    val stopBufferAtrMultiple: Double = 0.12
)

/**
 * **IRL & ERL (Internal / External Range Liquidity) Dual-Line Gap Model** — manual §4.5.
 *
 * Auctions alternate between Internal Range Liquidity (fair value gaps, unmitigated bodies,
 * consolidation midpoints) and External Range Liquidity (structural swing extremes, session highs
 * and lows). When an engulfing structure reverses price *without sweeping the prior candle's outer
 * wick*, it leaves an untreated liquidity channel between two parallel boundaries that acts as an
 * institutional conduit.
 *
 * Dual-line construction, per the manual:
 *  - **Line 1 (Internal Liquidity Line)** at the closing boundary of the un-engulfed wick;
 *  - **Line 2 (External Liquidity Line)** at the outer extreme of the structural formation.
 *
 * Entry is a sharp rejection wick off either boundary when price returns to tap the channel, the
 * stop sits tightly behind the outer boundary, and the target is the opposing range extreme.
 */
class IrlErlGapDetector(
    private val config: IrlErlGapConfig = IrlErlGapConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.IRL_ERL
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    private data class LiquidityChannel(
        val side: TradeSide,
        /** Line 1 — body boundary above (long) / below (short) the untreated wick. */
        val internalLine: Double,
        /** Line 2 — the outer wick extreme that was never swept. */
        val externalLine: Double,
        val engulfingIndex: Int,
        /** Opposing range extreme used as the take-profit. */
        val opposingExtreme: Double
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 12) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(abs(last.close) * 0.0005)

        val channel = findChannel(candles, avgRange, lastIdx) ?: return PatternDetectionResult()
        val isLong = channel.side == TradeSide.LONG

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.IRL_ERL,
            side = channel.side,
            high = maxOf(channel.internalLine, channel.externalLine),
            low = minOf(channel.internalLine, channel.externalLine),
            startTimeMillis = candles[channel.engulfingIndex].timestamp.toEpochMilli(),
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = "IRL/ERL liquidity gap"
        )

        if (InstitutionalCandleFilters.isAwarenessCandle(last, avgRange)) {
            return PatternDetectionResult(zones = listOf(zone))
        }

        val channelHigh = maxOf(channel.internalLine, channel.externalLine)
        val channelLow = minOf(channel.internalLine, channel.externalLine)

        // Price must tap into the channel on this bar.
        val tapped = last.low <= channelHigh && last.high >= channelLow
        if (!tapped) return PatternDetectionResult(zones = listOf(zone))

        // A sharp rejection wick off either boundary is the trigger.
        val rejected = if (isLong) {
            InstitutionalCandleFilters.isHammer(last) &&
                InstitutionalCandleFilters.bodyLow(last) >= channelLow
        } else {
            InstitutionalCandleFilters.isShootingStar(last) &&
                InstitutionalCandleFilters.bodyHigh(last) <= channelHigh
        }
        if (!rejected) return PatternDetectionResult(zones = listOf(zone))

        val buffer = avgRange * config.stopBufferAtrMultiple
        val entry = last.close
        // Tightly behind the outer boundary of the tapped liquidity line.
        val stop = if (isLong) channel.externalLine - buffer else channel.externalLine + buffer
        val risk = abs(entry - stop)
        if (risk <= 0.0) return PatternDetectionResult(zones = listOf(zone))

        val target1 = channel.opposingExtreme
        val target2 = ManualSetupSupport.rrTarget(entry, risk, 4.0, isLong)

        val metrics = CandleQuality.analyze(last, avgRange)
        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.IRL_ERL,
            side = channel.side,
            barIndex = lastIdx,
            candle = last,
            entry = entry,
            stop = stop,
            target1 = target1,
            target2 = target2,
            confidence = ManualSetupSupport.confidence(60, metrics, abs(target1 - entry) / risk),
            zone = zone,
            reasons = listOf(
                "Engulfing reversal took the prior body but never swept its outer wick, leaving an " +
                    "untreated channel: IRL ${ManualSetupSupport.fmt(channel.internalLine)} / " +
                    "ERL ${ManualSetupSupport.fmt(channel.externalLine)}",
                "Price tapped the conduit and printed a sharp " +
                    "${if (isLong) "Hammer" else "Shooting Star"} rejection off the boundary",
                "Entry ${ManualSetupSupport.fmt(entry)} • SL tight behind the outer line " +
                    "${ManualSetupSupport.fmt(stop)} • TP at the opposing range extreme " +
                    "${ManualSetupSupport.fmt(target1)}"
            )
        )

        return PatternDetectionResult(signals = listOfNotNull(signal), zones = listOf(zone))
    }

    /**
     * Finds the most recent engulfing structure whose body engulfed the prior body but left the
     * prior candle's outer wick untouched.
     */
    private fun findChannel(candles: List<Candle>, avgRange: Double, lastIdx: Int): LiquidityChannel? {
        val minChannel = avgRange * config.minChannelAtrMultiple
        val earliest = (lastIdx - config.maxBarsSinceEngulfing).coerceAtLeast(1)

        for (i in (lastIdx - 1) downTo earliest) {
            val prev = candles.getOrNull(i - 1) ?: continue
            val current = candles[i]

            if (CandleQuality.isBullishEngulfing(prev, current)) {
                // The reversal failed to sweep the prior low: that wick is the untreated liquidity.
                if (current.low <= prev.low) continue
                val internal = InstitutionalCandleFilters.bodyLow(prev)
                val external = prev.low
                if (internal - external < minChannel) continue
                val opposing = ((i + 1)..lastIdx).maxOfOrNull { candles[it].high }
                    ?: current.high
                if (opposing <= internal) continue
                return LiquidityChannel(
                    side = TradeSide.LONG,
                    internalLine = internal,
                    externalLine = external,
                    engulfingIndex = i,
                    opposingExtreme = opposing
                )
            }

            if (CandleQuality.isBearishEngulfing(prev, current)) {
                if (current.high >= prev.high) continue
                val internal = InstitutionalCandleFilters.bodyHigh(prev)
                val external = prev.high
                if (external - internal < minChannel) continue
                val opposing = ((i + 1)..lastIdx).minOfOrNull { candles[it].low }
                    ?: current.low
                if (opposing >= internal) continue
                return LiquidityChannel(
                    side = TradeSide.SHORT,
                    internalLine = internal,
                    externalLine = external,
                    engulfingIndex = i,
                    opposingExtreme = opposing
                )
            }
        }
        return null
    }
}
