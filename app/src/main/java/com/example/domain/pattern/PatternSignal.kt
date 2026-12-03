package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe

enum class PatternType(val displayName: String, val shortLabel: String) {
    KL_STRATEGY("KL Strategy (30m Bearish)", "KL 30m"),
    CZC("Consolidation Zone Continuation", "CZC"),
    BLOCK("Order Block BoS (30m)", "BLOCK 30m")
}

/**
 * Chartable price-time zone produced by a [PatternDetector] (persisted in Room and rendered
 * via Lightweight Charts `addZoneBox(...)`).
 */
data class PatternZone(
    val id: String,
    val symbol: String,
    val segment: MarketSegment,
    val timeframe: Timeframe,
    val patternType: PatternType,
    val side: TradeSide,
    val high: Double,
    val low: Double,
    val startTimeMillis: Long,
    val endTimeMillis: Long,
    val label: String,
    val colorHex: String,
    val isInvalidated: Boolean = false,
    val invalidatedAtMillis: Long? = null
)

/**
 * Dedicated advisory pattern setup signal emitted by [PatternDetector] implementations.
 * Intentionally decoupled from legacy `TradeSignal` and `SignalEngine`.
 */
data class PatternSignal(
    val id: String,
    val symbol: String,
    val segment: MarketSegment,
    val timeframe: Timeframe,
    val patternType: PatternType,
    val side: TradeSide,
    val barIndex: Int,
    val signalTimestampMillis: Long,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val riskDistance: Double,
    val riskPercent: Double,
    val confidenceScore: Int,
    val isSecondEntry: Boolean = false,
    val zone: PatternZone? = null,
    val reasons: List<String> = emptyList()
)

data class PatternDetectionContext(
    val symbol: String,
    val segment: MarketSegment,
    val timeframe: Timeframe,
    val closedCandles: List<Candle>
)

data class PatternDetectionResult(
    val signals: List<PatternSignal> = emptyList(),
    val zones: List<PatternZone> = emptyList()
)

/**
 * Pure, stateless detector contract operating strictly on closed candles.
 */
interface PatternDetector {
    val patternType: PatternType
    val supportedTimeframes: Set<Timeframe>

    fun detect(context: PatternDetectionContext): PatternDetectionResult
}
