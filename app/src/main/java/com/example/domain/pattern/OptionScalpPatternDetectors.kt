package com.example.domain.pattern

import com.example.domain.scalp.OptionScalpEngine
import com.example.domain.scalp.OptionScalpSignal
import com.example.domain.scalp.OptionScalpStrategyKind
import com.example.domain.signal.Timeframe
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Structured Option Scalper metadata serialized inside [PatternSignal.reasons] so the
 * **Signals -> Option Scalper** tab can display live EMA 9/11/21, Session VWAP, RSI(5) curl,
 * Pivot Reaction Zone, Room-to-Move clearance, MCX evening VWAP bypass, and 3-Candle Momentum
 * status with zero Room schema migration.
 */
data class OptionScalpSignalMeta(
    val kind: OptionScalpStrategyKind,
    val ema9: Double,
    val ema11: Double,
    val ema21: Double,
    val vwap: Double,
    val rsi5: Double,
    val prevRsi5: Double,
    val relativeVolume: Double,
    val reactionZoneLabel: String?,
    val nextPivotWallLabel: String?,
    val roomToPivotPoints: Double?,
    val mcxEveningVwapBypassed: Boolean,
    val exhaustionWarning: String?,
    val barsSinceSignal: Int,
    val threeCandleBreakoutConfirmed: Boolean,
    val threeCandleTimeStopTriggered: Boolean
)

/**
 * Pure, stateless [PatternDetector] for **VWAP + 9/21 EMA + RSI(5) Option Scalping** (1m/3m/5m).
 */
class VwapEma921Rsi5ScalpDetector(
    private val recentBarLookback: Int = DEFAULT_RECENT_BAR_LOOKBACK
) : PatternDetector {

    override val patternType: PatternType = PatternType.VWAP_EMA9_21_RSI5_SCALP

    override val supportedTimeframes: Set<Timeframe> = SUPPORTED_TIMEFRAMES

    override fun detect(context: PatternDetectionContext): PatternDetectionResult =
        OptionScalpDetectorShared.detectForKind(
            context = context,
            targetKind = OptionScalpStrategyKind.VWAP_EMA9_21_RSI5,
            patternType = patternType,
            recentBarLookback = recentBarLookback
        )

    companion object {
        const val DEFAULT_RECENT_BAR_LOOKBACK = 3
        val SUPPORTED_TIMEFRAMES: Set<Timeframe> = setOf(
            Timeframe.M1,
            Timeframe.M3,
            Timeframe.M5
        )
    }
}

/**
 * Pure, stateless [PatternDetector] for **11 EMA + VWAP + Camarilla/Traditional Pivot Reaction**
 * ("Current Lagne Wala" zones) Option Scalping (3m primary, 1m fast, 5m structure/MCX Gold).
 */
class Ema11PivotScalpDetector(
    private val recentBarLookback: Int = DEFAULT_RECENT_BAR_LOOKBACK
) : PatternDetector {

    override val patternType: PatternType = PatternType.EMA11_PIVOT_SCALP

    override val supportedTimeframes: Set<Timeframe> = VwapEma921Rsi5ScalpDetector.SUPPORTED_TIMEFRAMES

    override fun detect(context: PatternDetectionContext): PatternDetectionResult =
        OptionScalpDetectorShared.detectForKind(
            context = context,
            targetKind = OptionScalpStrategyKind.EMA11_PIVOT_REACTION,
            patternType = patternType,
            recentBarLookback = recentBarLookback
        )

    companion object {
        const val DEFAULT_RECENT_BAR_LOOKBACK = 3
    }
}

object OptionScalpDetectorShared {
    private const val META_PREFIX = "[SCALP_META|"
    private const val MIN_CANDLES = 24

    fun isOptionScalpPattern(type: PatternType): Boolean =
        type == PatternType.VWAP_EMA9_21_RSI5_SCALP || type == PatternType.EMA11_PIVOT_SCALP

    fun detectForKind(
        context: PatternDetectionContext,
        targetKind: OptionScalpStrategyKind,
        patternType: PatternType,
        recentBarLookback: Int
    ): PatternDetectionResult {
        val candles = context.closedCandles
        if (candles.size < MIN_CANDLES) return PatternDetectionResult()

        val analysis = OptionScalpEngine.evaluate(
            candles = candles,
            symbol = context.symbol,
            segment = context.segment,
            timeframe = context.timeframe
        )

        val lastIdx = candles.lastIndex
        val earliestIdx = (lastIdx - recentBarLookback.coerceAtLeast(1) + 1).coerceAtLeast(0)
        val matching = analysis.signals.filter {
            it.kind == targetKind && it.barIndex in earliestIdx..lastIdx
        }
        if (matching.isEmpty()) return PatternDetectionResult()

        val zones = mutableListOf<PatternZone>()
        val emitted = matching.mapNotNull { sig ->
            val candle = candles.getOrNull(sig.barIndex) ?: return@mapNotNull null
            val side = if (sig.isLong) TradeSide.LONG else TradeSide.SHORT
            val risk = abs(sig.entryPrice - sig.stopLoss)
            if (!risk.isFinite() || risk <= 0.0 || sig.entryPrice <= 0.0) return@mapNotNull null
            val riskPct = (risk / sig.entryPrice) * 100.0

            val zoneAnchor = if (targetKind == OptionScalpStrategyKind.EMA11_PIVOT_REACTION) sig.ema11 else sig.vwap
            val bandHalf = max(risk * 0.22, (candle.high - candle.low) * 0.16)
            val zoneLow = min(zoneAnchor - bandHalf, candle.low).coerceAtLeast(0.0)
            val zoneHigh = max(zoneAnchor + bandHalf, zoneAnchor)
            val endTs = candles.last().timestamp.toEpochMilli() + context.timeframe.durationMillis * 4L

            val zone = PatternZone(
                id = "${patternType.name}_${context.symbol}_${context.timeframe.name}_${side.name}_${sig.timestampMillis}",
                symbol = context.symbol,
                segment = context.segment,
                timeframe = context.timeframe,
                patternType = patternType,
                side = side,
                high = zoneHigh,
                low = zoneLow,
                startTimeMillis = sig.timestampMillis,
                endTimeMillis = endTs,
                label = if (targetKind == OptionScalpStrategyKind.VWAP_EMA9_21_RSI5) {
                    if (sig.isLong) "VWAP·9/21 CALL SCALP" else "VWAP·9/21 PUT SCALP"
                } else {
                    if (sig.isLong) "11 EMA·PIVOT CALL" else "11 EMA·PIVOT PUT"
                },
                colorHex = if (sig.isLong) "#0EA5E9" else "#F43F5E"
            )
            zones += zone

            PatternSignal(
                id = "${patternType.name}_${context.symbol}_${context.timeframe.name}_${side.name}_${sig.timestampMillis}",
                symbol = context.symbol,
                segment = context.segment,
                timeframe = context.timeframe,
                patternType = patternType,
                side = side,
                barIndex = sig.barIndex,
                signalTimestampMillis = sig.timestampMillis,
                entryPrice = sig.entryPrice,
                stopLoss = sig.stopLoss,
                target1 = sig.target1,
                target2 = sig.target2,
                target3 = sig.target3,
                riskDistance = risk,
                riskPercent = riskPct,
                confidenceScore = sig.confidenceScore,
                isSecondEntry = false,
                zone = zone,
                reasons = listOf(encodeMeta(sig)) + sig.reasons
            )
        }

        return PatternDetectionResult(signals = emitted, zones = zones)
    }

    fun displayReasons(signal: PatternSignal): List<String> =
        signal.reasons.filterNot { it.startsWith(META_PREFIX) }

    fun parseMetadata(signal: PatternSignal): OptionScalpSignalMeta {
        val raw = signal.reasons.firstOrNull { it.startsWith(META_PREFIX) }
        val fallbackKind = if (signal.patternType == PatternType.VWAP_EMA9_21_RSI5_SCALP) {
            OptionScalpStrategyKind.VWAP_EMA9_21_RSI5
        } else {
            OptionScalpStrategyKind.EMA11_PIVOT_REACTION
        }
        if (raw != null && raw.endsWith("]")) {
            val body = raw.removePrefix(META_PREFIX).removeSuffix("]")
            val kv = body.split("|")
                .mapNotNull { part ->
                    val idx = part.indexOf('=')
                    if (idx > 0) part.substring(0, idx) to part.substring(idx + 1) else null
                }
                .toMap()
            return OptionScalpSignalMeta(
                kind = kv["kind"]?.let { name ->
                    OptionScalpStrategyKind.entries.firstOrNull { it.name == name }
                } ?: fallbackKind,
                ema9 = kv["e9"]?.toDoubleOrNull() ?: signal.entryPrice,
                ema11 = kv["e11"]?.toDoubleOrNull() ?: signal.entryPrice,
                ema21 = kv["e21"]?.toDoubleOrNull() ?: signal.entryPrice,
                vwap = kv["vwap"]?.toDoubleOrNull() ?: signal.entryPrice,
                rsi5 = kv["r5"]?.toDoubleOrNull() ?: 50.0,
                prevRsi5 = kv["pr5"]?.toDoubleOrNull() ?: 50.0,
                relativeVolume = kv["rvol"]?.toDoubleOrNull() ?: 1.0,
                reactionZoneLabel = kv["rz"]?.takeIf { it.isNotBlank() },
                nextPivotWallLabel = kv["wall"]?.takeIf { it.isNotBlank() },
                roomToPivotPoints = kv["room"]?.toDoubleOrNull(),
                mcxEveningVwapBypassed = kv["mcxbyp"] == "1",
                exhaustionWarning = kv["exh"]?.takeIf { it.isNotBlank() },
                barsSinceSignal = kv["bars"]?.toIntOrNull() ?: 0,
                threeCandleBreakoutConfirmed = kv["c3ok"] == "1",
                threeCandleTimeStopTriggered = kv["c3stop"] == "1"
            )
        }
        return OptionScalpSignalMeta(
            kind = fallbackKind,
            ema9 = signal.entryPrice,
            ema11 = signal.entryPrice,
            ema21 = signal.entryPrice,
            vwap = signal.entryPrice,
            rsi5 = 50.0,
            prevRsi5 = 50.0,
            relativeVolume = 1.0,
            reactionZoneLabel = null,
            nextPivotWallLabel = null,
            roomToPivotPoints = null,
            mcxEveningVwapBypassed = false,
            exhaustionWarning = null,
            barsSinceSignal = 0,
            threeCandleBreakoutConfirmed = false,
            threeCandleTimeStopTriggered = false
        )
    }

    private fun encodeMeta(sig: OptionScalpSignal): String {
        fun f(v: Double): String = String.format(Locale.US, "%.4f", v)
        fun clean(s: String?): String = s.orEmpty().replace("|", "/").replace("]", ")")
        val roomStr = sig.roomToPivotPoints?.let { f(it) }.orEmpty()
        return "${META_PREFIX}kind=${sig.kind.name}|e9=${f(sig.ema9)}|e11=${f(sig.ema11)}|e21=${f(sig.ema21)}" +
            "|vwap=${f(sig.vwap)}|r5=${f(sig.rsi5)}|pr5=${f(sig.prevRsi5)}|rvol=${f(sig.relativeVolume)}" +
            "|rz=${clean(sig.reactionZoneLabel)}|wall=${clean(sig.nextPivotWallLabel)}|room=$roomStr" +
            "|mcxbyp=${if (sig.mcxEveningVwapBypassed) "1" else "0"}|exh=${clean(sig.exhaustionWarning)}" +
            "|bars=${sig.barsSinceSignal}|c3ok=${if (sig.threeCandleBreakoutConfirmed) "1" else "0"}" +
            "|c3stop=${if (sig.threeCandleTimeStopTriggered) "1" else "0"}]"
    }
}
