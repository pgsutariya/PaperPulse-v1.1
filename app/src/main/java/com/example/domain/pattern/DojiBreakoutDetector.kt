package com.example.domain.pattern

import com.example.domain.analysis.MultiAssetVwapBandsEngine
import com.example.domain.analysis.VwapCandlePatternKind
import com.example.domain.analysis.VwapCandlestickConfluenceEngine
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe

/**
 * First-class **Doji Breakout + RVOL + VWAP/Zone** [PatternDetector].
 *
 * Unlike [DojiDetector] (which remains zone-only because a lone doji names no direction), this
 * detector fires only after a **closed confirmation candle** breaks cleanly beyond the doji's
 * high/low with elevated RVOL (`>= 1.35x` when volume exists) and VWAP-band or swing-zone
 * confluence.
 */
class DojiBreakoutDetector(
    private val config: ClassicCandlestickConfig = ClassicCandlestickConfig()
) : PatternDetector {

    override val patternType: PatternType = PatternType.DOJI_BREAKOUT
    override val supportedTimeframes: Set<Timeframe> = config.allowedTimeframes

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in config.allowedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < 20) return PatternDetectionResult()

        val lastIdx = candles.lastIndex
        val vwapSnap = MultiAssetVwapBandsEngine.compute(
            candles = candles,
            timeframe = context.timeframe,
            segment = context.segment,
            symbol = context.symbol
        )
        val match = VwapCandlestickConfluenceEngine.scan(
            candles = candles,
            vwapSnapshot = vwapSnap,
            segment = context.segment,
            symbol = context.symbol
        ).lastOrNull {
            it.index == lastIdx &&
                (it.kind == VwapCandlePatternKind.DOJI_BREAKOUT_LONG ||
                    it.kind == VwapCandlePatternKind.DOJI_BREAKOUT_SHORT)
        } ?: return PatternDetectionResult()

        val side = if (match.isLong) TradeSide.LONG else TradeSide.SHORT
        val dojiBar = candles[lastIdx - 1]
        val triggerBar = candles[lastIdx]
        val avgRange = CandleQuality.averageRange(candles, endIndex = lastIdx, lookback = 14)
        val atr = TechnicalIndicators.atr(candles, 14).lastOrNull()
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?: avgRange.coerceAtLeast(1e-6)

        val slResult = MicroSLCalculator.calculate(
            MicroSLRequest(
                side = side,
                entryPrice = triggerBar.close,
                structureExtreme = if (side == TradeSide.LONG) minOf(dojiBar.low, triggerBar.low) else maxOf(dojiBar.high, triggerBar.high),
                atr = atr,
                profile = MicroSLCalculator.resolveProfile(context.symbol, context.segment),
                riskRewardT1 = config.riskRewardT1,
                riskRewardT2 = config.riskRewardT2,
                riskRewardT3 = config.riskRewardT3
            )
        )

        val zone = ManualSetupSupport.zone(
            context = context,
            type = PatternType.DOJI_BREAKOUT,
            side = side,
            high = maxOf(dojiBar.high, triggerBar.high),
            low = minOf(dojiBar.low, triggerBar.low),
            startTimeMillis = dojiBar.timestamp.toEpochMilli(),
            endTimeMillis = triggerBar.timestamp.toEpochMilli(),
            label = "Doji BO ${if (match.isLong) "↑" else "↓"} (${match.vwapZoneLabel})"
        )

        val signal = ManualSetupSupport.signal(
            context = context,
            type = PatternType.DOJI_BREAKOUT,
            side = side,
            barIndex = lastIdx,
            candle = triggerBar,
            entry = slResult.entryPrice,
            stop = slResult.stopLoss,
            target1 = slResult.target1,
            target2 = slResult.target2,
            target3 = slResult.target3,
            confidence = match.confidenceScore,
            zone = zone,
            reasons = listOf(
                match.reason,
                "Confirmation bar closed cleanly beyond doji ${if (match.isLong) "high" else "low"} " +
                    "(${ManualSetupSupport.fmt(if (match.isLong) dojiBar.high else dojiBar.low)})",
                "Entry ${ManualSetupSupport.fmt(slResult.entryPrice)} • SL ${ManualSetupSupport.fmt(slResult.stopLoss)} • " +
                    "T1 ${ManualSetupSupport.fmt(slResult.target1)} • T2 ${ManualSetupSupport.fmt(slResult.target2)}"
            )
        ) ?: return PatternDetectionResult()

        return PatternDetectionResult(signals = listOf(signal), zones = listOf(zone))
    }
}
