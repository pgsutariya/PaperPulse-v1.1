package com.example.domain.pattern

import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import kotlin.math.max
import kotlin.math.min

data class BlockDetectorConfig(
    val swingLeftBars: Int = 2,
    val swingRightBars: Int = 2,
    val originLookbackBars: Int = 8,
    val maxActiveBlockAgeBars: Int = 60,
    val riskRewardT1: Double = 2.0,
    val riskRewardT2: Double = 3.0
)

/**
 * 30m Order Block Detector with Break of Structure (BoS) and explicit zone invalidation.
 *
 * - Strictly 30-minute (`Timeframe.M30`), supports both `LONG` (demand block after bullish BoS)
 *   and `SHORT` (supply block after bearish BoS).
 * - Invalidation: a bullish block is invalidated if any subsequent closed candle closes strictly
 *   below `zone.low`; a bearish block is invalidated if any subsequent closed candle closes strictly
 *   above `zone.high`. Invalidated blocks are returned with `isInvalidated = true` and NEVER emit signals.
 */
class BlockDetector(
    private val config: BlockDetectorConfig = BlockDetectorConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.BLOCK
    override val supportedTimeframes: Set<Timeframe> = setOf(Timeframe.M30)

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe != Timeframe.M30) return PatternDetectionResult()
        val candles = context.closedCandles
        val minRequired = config.swingLeftBars + config.swingRightBars + 3
        if (candles.size < minRequired) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val prev = candles[lastIdx - 1]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(last.close * 0.001)
        val atr = TechnicalIndicators.atr(candles, 14).lastOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?: avgRange

        val structureBreaks = SwingDetector.detectBreakOfStructure(
            candles = candles,
            leftBars = config.swingLeftBars,
            rightBars = config.swingRightBars
        )
        if (structureBreaks.isEmpty()) return PatternDetectionResult()

        data class TrackedBlock(
            val bosIndex: Int,
            val originIndex: Int,
            val zone: PatternZone
        )

        val blocks = mutableListOf<TrackedBlock>()
        val seenIds = mutableSetOf<String>()

        for (bos in structureBreaks) {
            if (lastIdx - bos.index > config.maxActiveBlockAgeBars) continue

            val side = if (bos.direction == StructureBreakDirection.BULLISH) {
                TradeSide.LONG
            } else {
                TradeSide.SHORT
            }

            // Locate the origin opposing candle immediately preceding the BoS impulse leg
            val searchStart = max(0, bos.index - config.originLookbackBars)
            val originIdx = if (side == TradeSide.LONG) {
                ((bos.index - 1) downTo searchStart).firstOrNull { idx ->
                    candles[idx].close < candles[idx].open
                } ?: ((bos.index - 1) downTo searchStart).minByOrNull { candles[it].low }
            } else {
                ((bos.index - 1) downTo searchStart).firstOrNull { idx ->
                    candles[idx].close > candles[idx].open
                } ?: ((bos.index - 1) downTo searchStart).maxByOrNull { candles[it].high }
            } ?: continue

            val originCandle = candles[originIdx]
            val blockHigh = originCandle.high
            val blockLow = originCandle.low
            if (blockHigh <= blockLow) continue

            val startTs = originCandle.timestamp.toEpochMilli()
            val zoneId = "${PatternType.BLOCK.name}_${context.symbol}_${context.timeframe.name}_${side.name}_$startTs"
            if (!seenIds.add(zoneId)) continue

            // Evaluate explicit invalidation across every closed bar strictly after BoS
            var invalidated = false
            var invalidatedAt: Long? = null
            for (k in (bos.index + 1)..lastIdx) {
                val bar = candles[k]
                val violated = if (side == TradeSide.LONG) {
                    bar.close < blockLow
                } else {
                    bar.close > blockHigh
                }
                if (violated) {
                    invalidated = true
                    invalidatedAt = bar.timestamp.toEpochMilli()
                    break
                }
            }

            val zone = PatternZone(
                id = zoneId,
                symbol = context.symbol,
                segment = context.segment,
                timeframe = context.timeframe,
                patternType = PatternType.BLOCK,
                side = side,
                high = blockHigh,
                low = blockLow,
                startTimeMillis = startTs,
                endTimeMillis = invalidatedAt ?: last.timestamp.toEpochMilli(),
                label = if (side == TradeSide.LONG) "Bull OB (BoS)" else "Bear OB (BoS)",
                colorHex = if (side == TradeSide.LONG) "#26A69A" else "#EF5350",
                isInvalidated = invalidated,
                invalidatedAtMillis = invalidatedAt
            )
            blocks += TrackedBlock(bosIndex = bos.index, originIndex = originIdx, zone = zone)
        }

        val allZones = blocks.map { it.zone }

        // Only evaluate active (non-invalidated) blocks created strictly before `lastIdx`
        val activeBlocks = blocks
            .filter { !it.zone.isInvalidated && it.bosIndex < lastIdx }
            .sortedByDescending { it.bosIndex }

        val profile = MicroSLCalculator.resolveProfile(context.symbol, context.segment)
        val trend = TrendFilter.assess(candles)
        val metrics = CandleQuality.analyze(last, avgRange)

        for (candidate in activeBlocks) {
            val zone = candidate.zone
            val triggered = when (zone.side) {
                TradeSide.LONG -> {
                    val mitigated = last.low <= zone.high && last.close >= zone.low
                    val confirmed = CandleQuality.isBullishRejection(last) ||
                        CandleQuality.isStrongBullish(last, avgRange) ||
                        CandleQuality.isBullishEngulfing(prev, last)
                    mitigated && confirmed
                }
                TradeSide.SHORT -> {
                    val mitigated = last.high >= zone.low && last.close <= zone.high
                    val confirmed = CandleQuality.isBearishRejection(last) ||
                        CandleQuality.isStrongBearish(last, avgRange) ||
                        CandleQuality.isBearishEngulfing(prev, last)
                    mitigated && confirmed
                }
            }

            if (!triggered) continue

            val structureExtreme = if (zone.side == TradeSide.LONG) {
                min(zone.low, last.low)
            } else {
                max(zone.high, last.high)
            }

            val slResult = MicroSLCalculator.calculate(
                MicroSLRequest(
                    side = zone.side,
                    entryPrice = last.close,
                    structureExtreme = structureExtreme,
                    atr = atr,
                    profile = profile,
                    riskRewardT1 = config.riskRewardT1,
                    riskRewardT2 = config.riskRewardT2
                )
            )

            val trendAligned = (zone.side == TradeSide.LONG && trend.bias == TrendBias.BULLISH) ||
                (zone.side == TradeSide.SHORT && trend.bias == TrendBias.BEARISH)
            val confidence = (58 + (metrics.qualityScore * 0.25).toInt() + if (trendAligned) 10 else 0)
                .coerceIn(45, 96)

            val ts = last.timestamp.toEpochMilli()
            val signal = PatternSignal(
                id = "${PatternType.BLOCK.name}_${context.symbol}_${context.timeframe.name}_${zone.side.name}_${ts}_E1",
                symbol = context.symbol,
                segment = context.segment,
                timeframe = context.timeframe,
                patternType = PatternType.BLOCK,
                side = zone.side,
                barIndex = lastIdx,
                signalTimestampMillis = ts,
                entryPrice = last.close,
                stopLoss = slResult.stopLoss,
                target1 = slResult.target1,
                target2 = slResult.target2,
                target3 = slResult.target3,
                riskDistance = slResult.riskDistance,
                riskPercent = slResult.riskPercent,
                confidenceScore = confidence,
                isSecondEntry = false,
                zone = zone,
                reasons = listOf(
                    "30m ${if (zone.side == TradeSide.LONG) "Bullish" else "Bearish"} Order Block mitigation after confirmed BoS",
                    "Valid block range ${fmt(zone.low)}–${fmt(zone.high)} • Micro SL ${fmt(slResult.stopLoss)}",
                    "Reaction candle: ${metrics.grade.name} (score ${metrics.qualityScore}) • Trend: ${trend.bias.name}"
                )
            )

            return PatternDetectionResult(
                signals = listOf(signal),
                zones = allZones
            )
        }

        return PatternDetectionResult(zones = allZones)
    }

    private fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.2f", v)
}
