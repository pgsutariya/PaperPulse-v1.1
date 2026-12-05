package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe

enum class PatternType(val displayName: String, val shortLabel: String) {
    KL_STRATEGY("KL Strategy (30m Bearish)", "KL 30m"),
    CZC("Consolidation Zone Continuation", "CZC"),
    BLOCK("Order Block BoS (30m)", "BLOCK 30m"),

    // Setups from the Master Institutional Supply-Demand & Price Action manual.
    /** Manual §3.1 — Central Zone Concept / Central Order Block (mid-trend absorption candle). */
    COB("Central Zone Concept / Central OB", "COB"),

    /** Manual §3.2 — 30 EMA Dual-Model (center-cross Marubozu + rejection wick bounce). */
    EMA30_DUAL("30 EMA Dual-Model System", "30EMA"),

    /** Manual §3.5 — 2-candle body seam liquidity scalp. */
    BODY_SEAM("2-Candle Body Seam Scalp", "SEAM"),

    /** Manual §4.3 — Previous Day High/Low sweep (Turtle Soup non-acceptance). */
    PDH_PDL_SWEEP("PDH / PDL Sweep (Turtle Soup)", "PDH/PDL");

    /**
     * Directional bias a pattern alert should suggest when the setup fires without a side of its
     * own. Expressed as a property rather than a `when` at each call site so that adding a setup
     * does not break unrelated code.
     */
    val suggestsSellBias: Boolean
        get() = this == KL_STRATEGY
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
