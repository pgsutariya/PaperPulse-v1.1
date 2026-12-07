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
    PDH_PDL_SWEEP("PDH / PDL Sweep (Turtle Soup)", "PDH/PDL"),

    /** Manual §3.4 — Candle Character / single repeating candlestick. */
    CANDLE_CHARACTER("Candle Character (Repeating)", "CC"),

    /** Manual §4.1 — Breaker Block: a violated order block whose polarity has inverted. */
    BREAKER_BLOCK("Breaker Block Confirmation", "BREAKER"),

    /** Manual §4.2 — Breakout Fair Value Gap 2-point resistance trap. */
    BFVG_TRAP("Breakout FVG 2-Point Trap", "BFVG"),

    /** Manual §4.4 — Needed Volume liquidity vacuum. */
    NEEDED_VOLUME("Needed Volume Liquidity Vacuum", "NV"),

    /** Manual §4.5 — Internal / External Range Liquidity dual-line gap. */
    IRL_ERL("IRL / ERL Liquidity Gap", "IRL/ERL"),

    /** Manual §5.1 — Open-Close Level / MSNR key seam. */
    OCL("Open-Close Level (MSNR Seam)", "OCL"),

    /** Manual §5.2 — Classic A / Classic V advanced MSNR seams. */
    CLASSIC_AV("Classic A / Classic V Level", "CLASSIC"),

    /** Manual §5.4 — W / M neckline Mitigation Block. */
    NECKLINE_MITIGATION("W / M Neckline Mitigation Block", "NECKLINE"),

    /** Manual §5.5 — Double CHoCH date & price range projection. */
    DOUBLE_CHOCH("Double CHoCH Range Projection", "2xCHOCH"),

    /** Manual §6.2 — Normal bending / advanced curve line. */
    CURVE_LINE("Curve Line Measured Move", "CURVE"),

    /** Manual §6.4 — Range analysis / time-matched session cycles. */
    TIME_MATCHED_RANGE("Time-Matched Range Reversal", "TIME"),

    /** Manual §6.5 — QFL flotation bands. */
    QFL("QFL Flotation Bands", "QFL"),

    /** Manual §7.2 — SR Pro / SRR displacement execution boxes. */
    SR_PRO("SR Pro / SRR Execution Box", "SR PRO");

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
    /**
     * Runner target beyond T2, sized from the same risk distance. Defaults to T2 so a detector
     * that publishes only two targets keeps its existing geometry.
     */
    val target3: Double = target2,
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
