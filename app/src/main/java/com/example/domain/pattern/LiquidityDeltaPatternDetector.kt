package com.example.domain.pattern

import com.example.domain.chart.LiquidityDeltaProfilerConfig
import com.example.domain.chart.LiquidityDeltaProfilerEngine
import com.example.domain.chart.LiquidityProfilerMarket
import com.example.domain.chart.LiquidityProfilerSignal
import com.example.domain.chart.LiquidityProfilerZone
import com.example.domain.chart.LiquiditySweepKind
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.Timeframe
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Structured metadata parsed from a [PatternType.LIQUIDITY_DELTA_HTF] [PatternSignal]'s reasons
 * so the Signals -> Liq Delta HTF UI can filter by market class, highlight `+HTF` A+ setups,
 * and display option strike / position-sizing recommendations without changing the Room schema.
 */
data class LiquidityDeltaSignalMeta(
    val tagText: String,
    val sweepKind: LiquiditySweepKind,
    val isHtfConfluent: Boolean,
    val htfLabel: String,
    val marketClass: LiquidityProfilerMarket,
    val targetInstrumentText: String,
    val recommendedSizeText: String,
    val usesOptionLabels: Boolean
)

/**
 * Pure, stateless [PatternDetector] bridging **Pradip-Universal Auto-Adaptive Liquidity Delta +
 * HTF Overlay [India/MCX/Crypto/Forex] v6** ([LiquidityDeltaProfilerEngine]) into the closed-candle
 * Setups & Tracker pipeline (`Signals -> Liq Delta HTF` and `Signals -> Setups`).
 *
 * Operates strictly on closed candles across `M5`, `M15`, `M30`, `H1`, `H4`, and `D1`, automatically
 * resampling zero-lookahead HTF liquidity zones and emitting fresh sweep reversal signals
 * (`BUY CE/PE [REJ/EXH/ABS+HTF]` for India Index & MCX, `LONG/SHORT [REJ/EXH/ABS+HTF]` for
 * India Stocks, Crypto 24/7, and Forex).
 */
class LiquidityDeltaPatternDetector(
    private val config: LiquidityDeltaProfilerConfig = LiquidityDeltaProfilerConfig(),
    private val recentBarLookback: Int = DEFAULT_RECENT_BAR_LOOKBACK
) : PatternDetector {

    override val patternType: PatternType = PatternType.LIQUIDITY_DELTA_HTF

    override val supportedTimeframes: Set<Timeframe> = setOf(
        Timeframe.M5,
        Timeframe.M15,
        Timeframe.M30,
        Timeframe.H1,
        Timeframe.H4,
        Timeframe.D1
    )

    override fun detect(context: PatternDetectionContext): PatternDetectionResult {
        if (context.timeframe !in supportedTimeframes) return PatternDetectionResult()
        val candles = context.closedCandles
        if (candles.size < MIN_CANDLES) return PatternDetectionResult()

        val result = LiquidityDeltaProfilerEngine.evaluate(
            symbol = context.symbol,
            candles = candles,
            timeframe = context.timeframe,
            segment = context.segment,
            config = config
        )

        val lastIdx = candles.lastIndex
        val earliestEligibleIdx = (lastIdx - recentBarLookback.coerceAtLeast(1) + 1).coerceAtLeast(0)
        val recentSignals = result.signals.filter { it.index in earliestEligibleIdx..lastIdx }
        val dashboard = result.dashboard

        // Map currently active LTF + HTF liquidity zones for chart overlays.
        val mappedZones = (result.allHtfZones + result.allLtfZones)
            .filter { !it.isSwept }
            .takeLast(MAX_EXPORTED_ZONES)
            .mapNotNull { z -> mapZone(context, candles, z) }

        if (recentSignals.isEmpty()) {
            return PatternDetectionResult(signals = emptyList(), zones = mappedZones)
        }

        val emittedSignals = recentSignals.mapNotNull { sig ->
            buildPatternSignal(
                context = context,
                candles = candles,
                sig = sig,
                zones = result.allLtfZones + result.allHtfZones,
                htfLabel = dashboard.activeHtfLabel,
                marketClass = dashboard.activeMarket,
                targetInstrumentText = dashboard.targetInstrumentText,
                recommendedSizeText = dashboard.recommendedSizeText,
                winRatePercent = dashboard.winRatePercent,
                totalHistoricalSignals = dashboard.totalSignals,
                tp1Mult = dashboard.effectiveTp1Mult,
                tp2Mult = dashboard.effectiveTp2Mult,
                tp3Mult = dashboard.effectiveTp3Mult
            )
        }

        return PatternDetectionResult(
            signals = emittedSignals,
            zones = mappedZones
        )
    }

    private fun buildPatternSignal(
        context: PatternDetectionContext,
        candles: List<com.example.domain.signal.Candle>,
        sig: LiquidityProfilerSignal,
        zones: List<LiquidityProfilerZone>,
        htfLabel: String,
        marketClass: LiquidityProfilerMarket,
        targetInstrumentText: String,
        recommendedSizeText: String,
        winRatePercent: Double,
        totalHistoricalSignals: Int,
        tp1Mult: Double,
        tp2Mult: Double,
        tp3Mult: Double
    ): PatternSignal? {
        val bar = candles.getOrNull(sig.index) ?: return null
        val entry = sig.entryPrice
        val stop = sig.stopLoss
        if (!entry.isFinite() || !stop.isFinite() || entry <= 0.0 || stop <= 0.0) return null

        val isLong = sig.direction == SignalDirection.LONG
        val side = if (isLong) TradeSide.LONG else TradeSide.SHORT
        val risk = abs(entry - stop)
        if (!risk.isFinite() || risk <= 1e-9) return null
        if (isLong && stop >= entry) return null
        if (!isLong && stop <= entry) return null

        val tp1 = sig.tp1
        val tp2 = sig.tp2
        val tp3 = sig.tp3
        if (!tp1.isFinite() || !tp2.isFinite() || !tp3.isFinite()) return null
        if (isLong && (tp1 <= entry || tp2 < tp1 || tp3 < tp2)) return null
        if (!isLong && (tp1 >= entry || tp2 > tp1 || tp3 > tp2)) return null

        val ts = bar.timestamp.toEpochMilli()
        val matchedZone = findSweptZone(sig, zones)
        val patternZone = matchedZone?.let { mapZone(context, candles, it) }

        val confidence = computeConfidence(
            sweepKind = sig.sweepKind,
            isHtfConfluent = sig.isHtfConfluent,
            winRatePercent = winRatePercent,
            totalHistoricalSignals = totalHistoricalSignals
        )

        val htfTag = if (sig.isHtfConfluent) "A+ $htfLabel HTF Confluence" else "LTF Liquidity Sweep ($htfLabel HTF)"
        val resolvedTargetInstrument = resolveTargetInstrument(
            symbol = context.symbol,
            marketClass = marketClass,
            usesOptionLabels = sig.usesOptionLabels,
            isLong = isLong,
            entryPrice = entry,
            fallback = targetInstrumentText
        )

        val reasons = buildList {
            add("${sig.tagText} · $htfTag")
            add(
                "${marketClass.label} | ${sig.sweepKind.label} sweep at ${fmt(entry)} · " +
                    "R:R 1:${fmtRr(tp1Mult)} / 1:${fmtRr(tp2Mult)} / 1:${fmtRr(tp3Mult)}"
            )
            add("Target: $resolvedTargetInstrument · Size: $recommendedSizeText")
            add(
                encodeMetaLine(
                    sweepKind = sig.sweepKind,
                    isHtfConfluent = sig.isHtfConfluent,
                    htfLabel = htfLabel,
                    marketClass = marketClass,
                    targetInstrument = resolvedTargetInstrument,
                    recommendedSize = recommendedSizeText,
                    usesOptionLabels = sig.usesOptionLabels,
                    tagText = sig.tagText
                )
            )
        }

        return PatternSignal(
            id = "${PatternType.LIQUIDITY_DELTA_HTF.name}_${context.symbol}_${context.timeframe.name}_${side.name}_$ts",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.LIQUIDITY_DELTA_HTF,
            side = side,
            barIndex = sig.index,
            signalTimestampMillis = ts,
            entryPrice = entry,
            stopLoss = stop,
            target1 = tp1,
            target2 = tp2,
            target3 = tp3,
            riskDistance = risk,
            riskPercent = (risk / entry) * 100.0,
            confidenceScore = confidence,
            isSecondEntry = false,
            zone = patternZone,
            reasons = reasons
        )
    }

    private fun resolveTargetInstrument(
        symbol: String,
        marketClass: LiquidityProfilerMarket,
        usesOptionLabels: Boolean,
        isLong: Boolean,
        entryPrice: Double,
        fallback: String
    ): String {
        if (!usesOptionLabels) {
            return fallback.ifBlank { symbol.uppercase(Locale.US) }
        }
        val spec = LiquidityDeltaProfilerEngine.detectContractSpec(symbol, marketClass)
        val strike = LiquidityDeltaProfilerEngine.calculateOptionStrike(
            price = entryPrice,
            strikeStep = spec.strikeStep,
            strikeOffset = config.strikeOffset,
            isCall = isLong
        )
        val optType = if (isLong) "CE" else "PE"
        return "${spec.baseSymbol} $strike $optType"
    }

    private fun computeConfidence(
        sweepKind: LiquiditySweepKind,
        isHtfConfluent: Boolean,
        winRatePercent: Double,
        totalHistoricalSignals: Int
    ): Int {
        var score = when (sweepKind) {
            LiquiditySweepKind.ABS -> 78
            LiquiditySweepKind.REJ -> 74
            LiquiditySweepKind.EXH -> 71
        }
        if (isHtfConfluent) score += 12
        if (totalHistoricalSignals >= 3) {
            val wrAdj = ((winRatePercent - 50.0) * 0.25).roundToInt().coerceIn(-8, 10)
            score += wrAdj
        }
        return score.coerceIn(55, 97)
    }

    private fun findSweptZone(
        sig: LiquidityProfilerSignal,
        zones: List<LiquidityProfilerZone>
    ): LiquidityProfilerZone? {
        val wantBsl = sig.direction == SignalDirection.SHORT
        return zones
            .asSequence()
            .filter { it.isBsl == wantBsl && sig.index in it.startIndex..max(it.endIndex, sig.index) }
            .sortedWith(compareByDescending<LiquidityProfilerZone> { it.isHtf }.thenByDescending { it.endIndex })
            .firstOrNull()
    }

    private fun mapZone(
        context: PatternDetectionContext,
        candles: List<com.example.domain.signal.Candle>,
        zone: LiquidityProfilerZone
    ): PatternZone? {
        val high = max(zone.top, zone.bottom)
        val low = min(zone.top, zone.bottom)
        if (!high.isFinite() || !low.isFinite() || high <= 0.0 || low <= 0.0) return null
        val startIdx = zone.startIndex.coerceIn(0, candles.lastIndex)
        val endIdx = zone.endIndex.coerceIn(startIdx, candles.lastIndex)
        val startMs = candles[startIdx].timestamp.toEpochMilli()
        val endMs = max(startMs, candles[endIdx].timestamp.toEpochMilli())
        val side = if (zone.isBsl) TradeSide.SHORT else TradeSide.LONG
        val colorHex = when {
            zone.isHtf && zone.isBsl -> "#FF7B00"
            zone.isHtf && !zone.isBsl -> "#00D4FF"
            zone.isBsl -> "#FF3B5C"
            else -> "#00C896"
        }
        return PatternZone(
            id = "${PatternType.LIQUIDITY_DELTA_HTF.name}_${context.symbol}_${context.timeframe.name}_${zone.id}",
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe,
            patternType = PatternType.LIQUIDITY_DELTA_HTF,
            side = side,
            high = high,
            low = low,
            startTimeMillis = startMs,
            endTimeMillis = endMs,
            label = zone.labelText,
            colorHex = colorHex,
            isInvalidated = zone.isSwept
        )
    }

    private fun fmt(value: Double): String =
        String.format(Locale.US, if (abs(value) < 10.0) "%.4f" else "%,.2f", value)

    private fun fmtRr(value: Double): String =
        String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')

    companion object {
        private const val MIN_CANDLES = 25
        private const val DEFAULT_RECENT_BAR_LOOKBACK = 2
        private const val MAX_EXPORTED_ZONES = 12
        private const val META_PREFIX = "LDMETA|"

        private fun encodeMetaLine(
            sweepKind: LiquiditySweepKind,
            isHtfConfluent: Boolean,
            htfLabel: String,
            marketClass: LiquidityProfilerMarket,
            targetInstrument: String,
            recommendedSize: String,
            usesOptionLabels: Boolean,
            tagText: String
        ): String = listOf(
            META_PREFIX.trimEnd('|'),
            sweepKind.name,
            isHtfConfluent.toString(),
            htfLabel,
            marketClass.name,
            targetInstrument.replace("|", "/"),
            recommendedSize.replace("|", "/"),
            usesOptionLabels.toString(),
            tagText.replace("|", "/")
        ).joinToString("|")

        /**
         * Parses structured Liquidity Delta + HTF metadata from a [PatternSignal], falling back
         * gracefully to market detection from the signal's symbol and segment if absent.
         */
        fun parseMetadata(signal: PatternSignal): LiquidityDeltaSignalMeta {
            val encoded = signal.reasons.firstOrNull { it.startsWith(META_PREFIX) }
            if (encoded != null) {
                val parts = encoded.split("|")
                if (parts.size >= 9) {
                    val sweep = runCatching { LiquiditySweepKind.valueOf(parts[1]) }
                        .getOrDefault(LiquiditySweepKind.REJ)
                    val htfConfluent = parts[2].toBooleanStrictOrNull() ?: false
                    val htfLabel = parts[3].ifBlank { "1H" }
                    val market = runCatching { LiquidityProfilerMarket.valueOf(parts[4]) }
                        .getOrDefault(
                            LiquidityDeltaProfilerEngine.detectMarketClass(signal.symbol, signal.segment)
                        )
                    val target = parts[5].ifBlank { signal.symbol }
                    val size = parts[6].ifBlank { "--" }
                    val optLabels = parts[7].toBooleanStrictOrNull() ?: false
                    val tag = parts[8].ifBlank { signal.patternType.shortLabel }
                    return LiquidityDeltaSignalMeta(
                        tagText = tag,
                        sweepKind = sweep,
                        isHtfConfluent = htfConfluent,
                        htfLabel = htfLabel,
                        marketClass = market,
                        targetInstrumentText = target,
                        recommendedSizeText = size,
                        usesOptionLabels = optLabels
                    )
                }
            }
            val detectedMarket = LiquidityDeltaProfilerEngine.detectMarketClass(signal.symbol, signal.segment)
            val usesOpt = detectedMarket == LiquidityProfilerMarket.INDIA_INDEX ||
                detectedMarket == LiquidityProfilerMarket.MCX_COMMODITY
            val isLong = signal.side == TradeSide.LONG
            val isHtf = signal.reasons.any { it.contains("+HTF", ignoreCase = true) }
            val fallbackTag = if (usesOpt) {
                if (isLong) "BUY CE" else "BUY PE"
            } else {
                if (isLong) "LONG" else "SHORT"
            }
            return LiquidityDeltaSignalMeta(
                tagText = fallbackTag,
                sweepKind = LiquiditySweepKind.REJ,
                isHtfConfluent = isHtf,
                htfLabel = LiquidityDeltaProfilerEngine.htfDisplayLabel(
                    LiquidityDeltaProfilerEngine.resolveHtfTimeframe(
                        signal.timeframe,
                        com.example.domain.chart.LiquidityHtfOption.AUTO
                    )
                ),
                marketClass = detectedMarket,
                targetInstrumentText = signal.symbol,
                recommendedSizeText = "--",
                usesOptionLabels = usesOpt
            )
        }

        /** Human-readable reasons list with internal `LDMETA|` transport row stripped out. */
        fun displayReasons(signal: PatternSignal): List<String> =
            signal.reasons.filterNot { it.startsWith(META_PREFIX) }
    }
}
