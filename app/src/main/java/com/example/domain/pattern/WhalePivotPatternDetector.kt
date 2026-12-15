package com.example.domain.pattern

import com.example.domain.orderflow.WhaleOrderflowKind
import com.example.domain.orderflow.WhaleOrderflowSignal
import com.example.domain.orderflow.WhalePivotDeltaFlipEngine
import com.example.domain.signal.Timeframe
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Structured order-flow metadata serialized inside [PatternSignal.reasons] so the
 * **Signals -> Whale / Delta** UI can render the 3-pillar Whale Pivot badge matrix
 * (Absorption, Whale Cluster, Delta Flip), whale zone price/volume, delta transition,
 * and next psychological target without requiring any Room schema migration.
 */
data class WhaleOrderflowSignalMeta(
    val kind: WhaleOrderflowKind,
    val hasAbsorption: Boolean,
    val hasWhaleAggression: Boolean,
    val isDeltaFlip: Boolean,
    val isCvdFlip: Boolean = false,
    val whaleClusterPrice: Double?,
    val whaleClusterVolume: Double,
    val whaleImbalanceRatio: Double,
    val prevDelta: Double,
    val barDelta: Double,
    val deltaPct: Double,
    val prevCvd: Double = 0.0,
    val cumulativeDelta: Double = 0.0,
    val relativeVolume: Double,
    val psychologicalTarget: Double,
    val killZoneLabel: String? = null,
    val isEstimated: Boolean
)

/**
 * Pure, stateless [PatternDetector] for the **Volume Footprint Whale Pivot Model**
 * (Absorption + Whale Aggression Cluster + Delta Flip).
 */
class WhalePivotPatternDetector(
    private val recentBarLookback: Int = DEFAULT_RECENT_BAR_LOOKBACK
) : PatternDetector {

    override val patternType: PatternType = PatternType.WHALE_PIVOT

    override val supportedTimeframes: Set<Timeframe> = SUPPORTED_TIMEFRAMES

    override fun detect(context: PatternDetectionContext): PatternDetectionResult =
        WhaleOrderflowDetectorShared.detectForKind(
            context = context,
            targetKind = WhaleOrderflowKind.WHALE_PIVOT,
            patternType = patternType,
            recentBarLookback = recentBarLookback
        )

    companion object {
        const val DEFAULT_RECENT_BAR_LOOKBACK = 3
        val SUPPORTED_TIMEFRAMES: Set<Timeframe> = setOf(
            Timeframe.M5,
            Timeframe.M15,
            Timeframe.M30,
            Timeframe.H1,
            Timeframe.H4,
            Timeframe.D1
        )
    }
}

/**
 * Pure, stateless [PatternDetector] for standalone **Delta Flip** order-flow signals.
 */
class DeltaFlipPatternDetector(
    private val recentBarLookback: Int = DEFAULT_RECENT_BAR_LOOKBACK
) : PatternDetector {

    override val patternType: PatternType = PatternType.DELTA_FLIP

    override val supportedTimeframes: Set<Timeframe> = WhalePivotPatternDetector.SUPPORTED_TIMEFRAMES

    override fun detect(context: PatternDetectionContext): PatternDetectionResult =
        WhaleOrderflowDetectorShared.detectForKind(
            context = context,
            targetKind = WhaleOrderflowKind.DELTA_FLIP,
            patternType = patternType,
            recentBarLookback = recentBarLookback
        )

    companion object {
        const val DEFAULT_RECENT_BAR_LOOKBACK = 3
    }
}

object WhaleOrderflowDetectorShared {
    private const val META_PREFIX = "[WHALE_META|"
    private const val MIN_CANDLES = 22

    fun detectForKind(
        context: PatternDetectionContext,
        targetKind: WhaleOrderflowKind,
        patternType: PatternType,
        recentBarLookback: Int
    ): PatternDetectionResult {
        val candles = context.closedCandles
        if (candles.size < MIN_CANDLES) return PatternDetectionResult()

        val analysis = WhalePivotDeltaFlipEngine.evaluate(
            candles = candles,
            segment = context.segment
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

            val zoneAnchor = sig.whaleClusterPrice ?: if (sig.isLong) candle.low else candle.high
            val bandHalf = max(risk * 0.18, (candle.high - candle.low) * 0.14)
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
                label = if (targetKind == WhaleOrderflowKind.WHALE_PIVOT) {
                    if (sig.isLong) "WHALE BUY PIVOT" else "WHALE SELL PIVOT"
                } else {
                    if (sig.isLong) "BULL DELTA FLIP" else "BEAR DELTA FLIP"
                },
                colorHex = if (sig.isLong) "#10B981" else "#F43F5E"
            )
            zones += zone

            val metaLine = encodeMeta(sig)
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
                reasons = listOf(metaLine) + sig.reasons
            )
        }

        return PatternDetectionResult(signals = emitted, zones = zones)
    }

    private fun encodeMeta(sig: WhaleOrderflowSignal): String = buildString {
        append(META_PREFIX)
        append(sig.kind.name).append('|')
        append(if (sig.hasAbsorption) "1" else "0").append('|')
        append(if (sig.hasWhaleAggression) "1" else "0").append('|')
        append(if (sig.isDeltaFlip) "1" else "0").append('|')
        append(sig.whaleClusterPrice?.let { String.format(Locale.US, "%.6f", it) } ?: "").append('|')
        append(String.format(Locale.US, "%.2f", sig.whaleClusterVolume)).append('|')
        append(String.format(Locale.US, "%.2f", sig.whaleImbalanceRatio)).append('|')
        append(String.format(Locale.US, "%.2f", sig.prevDelta)).append('|')
        append(String.format(Locale.US, "%.2f", sig.barDelta)).append('|')
        append(String.format(Locale.US, "%.1f", sig.deltaPct)).append('|')
        append(String.format(Locale.US, "%.2f", sig.relativeVolume)).append('|')
        append(String.format(Locale.US, "%.6f", sig.psychologicalTarget)).append('|')
        append(if (sig.isEstimated) "1" else "0").append('|')
        append(if (sig.isCvdFlip) "1" else "0").append('|')
        append(String.format(Locale.US, "%.2f", sig.prevCumulativeDelta)).append('|')
        append(String.format(Locale.US, "%.2f", sig.cumulativeDelta)).append('|')
        append(sig.killZoneLabel.orEmpty().replace("|", "/"))
        append(']')
    }

    fun parseMetadata(signal: PatternSignal): WhaleOrderflowSignalMeta {
        val raw = signal.reasons.firstOrNull { it.startsWith(META_PREFIX) && it.endsWith("]") }
        if (raw != null) {
            val parts = raw.removePrefix(META_PREFIX).removeSuffix("]").split("|")
            if (parts.size >= 13) {
                val kind = runCatching { WhaleOrderflowKind.valueOf(parts[0]) }.getOrDefault(
                    if (signal.patternType == PatternType.WHALE_PIVOT) WhaleOrderflowKind.WHALE_PIVOT else WhaleOrderflowKind.DELTA_FLIP
                )
                return WhaleOrderflowSignalMeta(
                    kind = kind,
                    hasAbsorption = parts[1] == "1",
                    hasWhaleAggression = parts[2] == "1",
                    isDeltaFlip = parts[3] == "1",
                    isCvdFlip = parts.getOrNull(13) == "1",
                    whaleClusterPrice = parts[4].toDoubleOrNull(),
                    whaleClusterVolume = parts[5].toDoubleOrNull() ?: 0.0,
                    whaleImbalanceRatio = parts[6].toDoubleOrNull() ?: 1.0,
                    prevDelta = parts[7].toDoubleOrNull() ?: 0.0,
                    barDelta = parts[8].toDoubleOrNull() ?: 0.0,
                    deltaPct = parts[9].toDoubleOrNull() ?: 0.0,
                    prevCvd = parts.getOrNull(14)?.toDoubleOrNull() ?: 0.0,
                    cumulativeDelta = parts.getOrNull(15)?.toDoubleOrNull() ?: 0.0,
                    relativeVolume = parts[10].toDoubleOrNull() ?: 1.0,
                    psychologicalTarget = parts[11].toDoubleOrNull() ?: signal.target1,
                    killZoneLabel = parts.getOrNull(16)?.takeIf { it.isNotBlank() },
                    isEstimated = parts[12] == "1"
                )
            }
        }
        val isWhale = signal.patternType == PatternType.WHALE_PIVOT
        return WhaleOrderflowSignalMeta(
            kind = if (isWhale) WhaleOrderflowKind.WHALE_PIVOT else WhaleOrderflowKind.DELTA_FLIP,
            hasAbsorption = isWhale,
            hasWhaleAggression = isWhale,
            isDeltaFlip = true,
            isCvdFlip = false,
            whaleClusterPrice = signal.zone?.let { if (signal.side == TradeSide.LONG) it.low else it.high },
            whaleClusterVolume = 0.0,
            whaleImbalanceRatio = if (isWhale) 2.5 else 1.5,
            prevDelta = 0.0,
            barDelta = 0.0,
            deltaPct = 0.0,
            prevCvd = 0.0,
            cumulativeDelta = 0.0,
            relativeVolume = 1.0,
            psychologicalTarget = signal.target1,
            killZoneLabel = null,
            isEstimated = true
        )
    }

    fun displayReasons(signal: PatternSignal): List<String> =
        signal.reasons.filterNot { it.startsWith(META_PREFIX) }

    fun isWhaleOrDeltaFlip(type: PatternType): Boolean =
        type == PatternType.WHALE_PIVOT || type == PatternType.DELTA_FLIP
}
