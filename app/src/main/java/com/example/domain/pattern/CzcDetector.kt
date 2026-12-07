package com.example.domain.pattern

import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import kotlin.math.max
import kotlin.math.min

data class CzcConfig(
    val allowedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1
    ),
    val minConsolidationBars: Int = 4,
    val maxConsolidationBars: Int = 16,
    val maxZoneAtrMultiple: Double = 1.60,
    val enableSecondEntry: Boolean = true,
    val maxSecondEntryBarsAfterZone: Int = 10,
    val retestToleranceAtr: Double = 0.25,
    val goldZoneAtrMultiplier: Double = 1.25,
    val btcZoneAtrMultiplier: Double = 1.35,
    val goldSlBufferMultiplier: Double = 0.30,
    val btcSlBufferMultiplier: Double = 0.35,
    val riskRewardT1: Double = 2.0,
    val riskRewardT2: Double = 3.0
)

/**
 * Consolidation Zone Continuation (CZC) Detector.
 *
 * - Configurable timeframe (`allowedTimeframes`).
 * - Supports both LONG and SHORT setups.
 * - Detects First Entry (impulsive breakout from tight consolidation) AND Second Entry
 *   (pullback retest of broken CZC boundary with continuation/rejection confirmation).
 * - Applies Gold (`GOLD`/`XAU`) and BTC/Crypto volatility & stop-buffer multipliers.
 */
class CzcDetector(
    private val config: CzcConfig = CzcConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.CZC
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        val minBars = config.minConsolidationBars + 2
        if (candles.size < minBars) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val last = candles[lastIdx]
        val prev = candles[lastIdx - 1]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
            .coerceAtLeast(last.close * 0.001)
        val atr = TechnicalIndicators.atr(candles, 14).lastOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?: avgRange

        val profile = MicroSLCalculator.resolveProfile(context.symbol, context.segment)
        val zoneMult = zoneAtrMultiplierFor(profile)
        val customSlBuffer = slBufferMultiplierFor(profile)
        val maxZoneHeight = atr * config.maxZoneAtrMultiple * zoneMult
        val trend = TrendFilter.assess(candles)

        // 1. Check First Entry: consolidation ending on bar (lastIdx - 1) broken by `last`
        val immediateZone = findTightestZoneEndingAt(
            candles = candles,
            endIdx = lastIdx - 1,
            maxHeight = maxZoneHeight
        )
        if (immediateZone != null) {
            val firstEntry = evaluateFirstEntry(
                context = context,
                zoneWindow = immediateZone,
                prev = prev,
                last = last,
                lastIdx = lastIdx,
                avgRange = avgRange,
                atr = atr,
                profile = profile,
                customSlBuffer = customSlBuffer,
                zoneMult = zoneMult,
                trend = trend
            )
            if (firstEntry != null) return firstEntry
        }

        // 2. Check Second Entry: prior consolidation broke out, then `last` retests & confirms continuation
        if (config.enableSecondEntry) {
            val earliestEnd = (lastIdx - config.maxSecondEntryBarsAfterZone).coerceAtLeast(config.minConsolidationBars - 1)
            for (endIdx in (lastIdx - 2) downTo earliestEnd) {
                val priorZone = findTightestZoneEndingAt(
                    candles = candles,
                    endIdx = endIdx,
                    maxHeight = maxZoneHeight
                ) ?: continue

                val secondEntry = evaluateSecondEntry(
                    context = context,
                    candles = candles,
                    zoneWindow = priorZone,
                    lastIdx = lastIdx,
                    avgRange = avgRange,
                    atr = atr,
                    profile = profile,
                    customSlBuffer = customSlBuffer,
                    zoneMult = zoneMult,
                    trend = trend
                )
                if (secondEntry != null) return secondEntry
            }
        }

        // Return passive active consolidation zone if present for chart context
        val passiveZones = immediateZone?.let { w ->
            listOf(
                buildZone(
                    context = context,
                    window = w,
                    side = if (trend.bias == TrendBias.BEARISH) TradeSide.SHORT else TradeSide.LONG,
                    endTimeMillis = last.timestamp.toEpochMilli(),
                    label = "CZC Zone"
                )
            )
        } ?: emptyList()

        return PatternDetectionResult(zones = passiveZones)
    }

    internal fun zoneAtrMultiplierFor(profile: InstrumentRiskProfile): Double = when (profile) {
        InstrumentRiskProfile.GOLD -> config.goldZoneAtrMultiplier
        InstrumentRiskProfile.BTC_CRYPTO -> config.btcZoneAtrMultiplier
        else -> 1.0
    }

    internal fun slBufferMultiplierFor(profile: InstrumentRiskProfile): Double? = when (profile) {
        InstrumentRiskProfile.GOLD -> config.goldSlBufferMultiplier
        InstrumentRiskProfile.BTC_CRYPTO -> config.btcSlBufferMultiplier
        else -> null
    }

    private data class ZoneWindow(
        val startIdx: Int,
        val endIdx: Int,
        val high: Double,
        val low: Double,
        val startTimeMillis: Long
    )

    private fun findTightestZoneEndingAt(
        candles: List<Candle>,
        endIdx: Int,
        maxHeight: Double
    ): ZoneWindow? {
        val maxLen = min(config.maxConsolidationBars, endIdx + 1)
        if (maxLen < config.minConsolidationBars) return null

        var best: ZoneWindow? = null
        // Prefer the longest valid tight consolidation window ending at `endIdx`
        for (len in maxLen downTo config.minConsolidationBars) {
            val startIdx = endIdx - len + 1
            var zHigh = Double.NEGATIVE_INFINITY
            var zLow = Double.POSITIVE_INFINITY
            for (i in startIdx..endIdx) {
                zHigh = max(zHigh, candles[i].high)
                zLow = min(zLow, candles[i].low)
            }
            val height = zHigh - zLow
            if (height > 1e-9 && height <= maxHeight) {
                best = ZoneWindow(
                    startIdx = startIdx,
                    endIdx = endIdx,
                    high = zHigh,
                    low = zLow,
                    startTimeMillis = candles[startIdx].timestamp.toEpochMilli()
                )
                break
            }
        }
        return best
    }

    private fun evaluateFirstEntry(
        context: PatternDetectionContext,
        zoneWindow: ZoneWindow,
        prev: Candle,
        last: Candle,
        lastIdx: Int,
        avgRange: Double,
        atr: Double,
        profile: InstrumentRiskProfile,
        customSlBuffer: Double?,
        zoneMult: Double,
        trend: TrendAssessment
    ): PatternDetectionResult? {
        val bullBreak = last.close > zoneWindow.high &&
            (CandleQuality.isStrongBullish(last, avgRange) || CandleQuality.isBullishEngulfing(prev, last)) &&
            trend.bias != TrendBias.BEARISH

        val bearBreak = last.close < zoneWindow.low &&
            (CandleQuality.isStrongBearish(last, avgRange) || CandleQuality.isBearishEngulfing(prev, last)) &&
            trend.bias != TrendBias.BULLISH

        val side = when {
            bullBreak -> TradeSide.LONG
            bearBreak -> TradeSide.SHORT
            else -> return null
        }

        val zone = buildZone(
            context = context,
            window = zoneWindow,
            side = side,
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = "CZC ${if (side == TradeSide.LONG) "Bull" else "Bear"}"
        )

        val structureExtreme = if (side == TradeSide.LONG) {
            min(last.low, zoneWindow.low)
        } else {
            max(last.high, zoneWindow.high)
        }

        val slResult = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = side,
                entryPrice = last.close,
                structureExtreme = structureExtreme,
                atr = atr,
                profile = profile,
                riskRewardT1 = config.riskRewardT1,
                riskRewardT2 = config.riskRewardT2,
                customBufferMultiplier = customSlBuffer
            )
        )

        val metrics = CandleQuality.analyze(last, avgRange)
        val trendAligned = (side == TradeSide.LONG && trend.bias == TrendBias.BULLISH) ||
            (side == TradeSide.SHORT && trend.bias == TrendBias.BEARISH)
        val confidence = (54 + (metrics.qualityScore * 0.25).toInt() + if (trendAligned) 10 else 0)
            .coerceIn(45, 95)

        val ts = last.timestamp.toEpochMilli()
        val signal = PatternSignal(
            id = "${PatternType.CZC.name}_${context.symbol}_${context.timeframe.name}_${side.name}_${ts}_E1",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.CZC,
            side = side,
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
                "CZC first-entry ${side.name} breakout from ${zoneWindow.endIdx - zoneWindow.startIdx + 1}-bar box (${fmt(zoneWindow.low)}–${fmt(zoneWindow.high)})",
                "Profile ${profile.name} (zone mult ${fmt(zoneMult)}x • SL buffer ${fmt(slResult.bufferApplied)})",
                "Candle grade: ${metrics.grade.name} (score ${metrics.qualityScore}) • Trend: ${trend.bias.name}"
            )
        )

        return PatternDetectionResult(signals = listOf(signal), zones = listOf(zone))
    }

    private fun evaluateSecondEntry(
        context: PatternDetectionContext,
        candles: List<Candle>,
        zoneWindow: ZoneWindow,
        lastIdx: Int,
        avgRange: Double,
        atr: Double,
        profile: InstrumentRiskProfile,
        customSlBuffer: Double?,
        zoneMult: Double,
        trend: TrendAssessment
    ): PatternDetectionResult? {
        val last = candles[lastIdx]
        val prev = candles[lastIdx - 1]
        val retestTol = atr * config.retestToleranceAtr * zoneMult

        // Check if an earlier bar in (endIdx+1 until lastIdx) broke out cleanly without invalidation
        var priorBullBreak = false
        var bullInvalidated = false
        var priorBearBreak = false
        var bearInvalidated = false

        for (k in (zoneWindow.endIdx + 1) until lastIdx) {
            val bar = candles[k]
            if (bar.close > zoneWindow.high) priorBullBreak = true
            if (priorBullBreak && bar.close < zoneWindow.low) bullInvalidated = true
            if (bar.close < zoneWindow.low) priorBearBreak = true
            if (priorBearBreak && bar.close > zoneWindow.high) bearInvalidated = true
        }

        val bullSecondEntry = priorBullBreak && !bullInvalidated &&
            last.low <= zoneWindow.high + retestTol &&
            last.close > zoneWindow.high &&
            (CandleQuality.isBullishRejection(last) ||
                CandleQuality.isStrongBullish(last, avgRange) ||
                CandleQuality.isBullishEngulfing(prev, last)) &&
            trend.bias != TrendBias.BEARISH

        val bearSecondEntry = priorBearBreak && !bearInvalidated &&
            last.high >= zoneWindow.low - retestTol &&
            last.close < zoneWindow.low &&
            (CandleQuality.isBearishRejection(last) ||
                CandleQuality.isStrongBearish(last, avgRange) ||
                CandleQuality.isBearishEngulfing(prev, last)) &&
            trend.bias != TrendBias.BULLISH

        val side = when {
            bullSecondEntry -> TradeSide.LONG
            bearSecondEntry -> TradeSide.SHORT
            else -> return null
        }

        val zone = buildZone(
            context = context,
            window = zoneWindow,
            side = side,
            endTimeMillis = last.timestamp.toEpochMilli(),
            label = "CZC 2nd Entry (${side.name})"
        )

        val structureExtreme = if (side == TradeSide.LONG) {
            min(last.low, zoneWindow.low)
        } else {
            max(last.high, zoneWindow.high)
        }

        val slResult = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = side,
                entryPrice = last.close,
                structureExtreme = structureExtreme,
                atr = atr,
                profile = profile,
                riskRewardT1 = config.riskRewardT1,
                riskRewardT2 = config.riskRewardT2,
                customBufferMultiplier = customSlBuffer
            )
        )

        val metrics = CandleQuality.analyze(last, avgRange)
        val trendAligned = (side == TradeSide.LONG && trend.bias == TrendBias.BULLISH) ||
            (side == TradeSide.SHORT && trend.bias == TrendBias.BEARISH)
        // Second-entry retests receive a +6 conviction bonus
        val confidence = (60 + (metrics.qualityScore * 0.25).toInt() + if (trendAligned) 10 else 0)
            .coerceIn(50, 96)

        val ts = last.timestamp.toEpochMilli()
        val signal = PatternSignal(
            id = "${PatternType.CZC.name}_${context.symbol}_${context.timeframe.name}_${side.name}_${ts}_E2",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.CZC,
            side = side,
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
            isSecondEntry = true,
            zone = zone,
            reasons = listOf(
                "CZC second-entry ${side.name} retest of broken box (${fmt(zoneWindow.low)}–${fmt(zoneWindow.high)})",
                "Profile ${profile.name} (zone mult ${fmt(zoneMult)}x • SL buffer ${fmt(slResult.bufferApplied)})",
                "Retest confirmation: ${metrics.grade.name} (score ${metrics.qualityScore}) • Trend: ${trend.bias.name}"
            )
        )

        return PatternDetectionResult(signals = listOf(signal), zones = listOf(zone))
    }

    private fun buildZone(
        context: PatternDetectionContext,
        window: ZoneWindow,
        side: TradeSide,
        endTimeMillis: Long,
        label: String
    ): PatternZone = PatternZone(
        id = "${PatternType.CZC.name}_${context.symbol}_${context.timeframe.name}_${side.name}_${window.startTimeMillis}",
        symbol = context.symbol,
        segment = context.segment,
        timeframe = context.timeframe,
        patternType = PatternType.CZC,
        side = side,
        high = window.high,
        low = window.low,
        startTimeMillis = window.startTimeMillis,
        endTimeMillis = endTimeMillis,
        label = label,
        colorHex = if (side == TradeSide.LONG) "#26A69A" else "#EF5350",
        isInvalidated = false
    )

    private fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.2f", v)
}
