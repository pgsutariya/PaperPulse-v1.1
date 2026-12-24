package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe

enum class PatternType(
    val displayName: String,
    val shortLabel: String,
    /**
     * Directional bias a pattern alert should suggest when the setup fires without a side of its
     * own. Declared per entry rather than resolved by a `when` at each call site, so that adding a
     * setup does not break unrelated code.
     *
     * It is a boolean, so a genuinely two-sided or neutral setup falls through to the buy side.
     * That is the existing contract of `AlertConditionEvaluator`; a neutral setup that needs a
     * real third state should change this to an enum rather than lie about its bias here.
     */
    val suggestsSellBias: Boolean = false
) {
    KL_STRATEGY("KL Strategy (30m Bearish)", "KL 30m", suggestsSellBias = true),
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
    SR_PRO("SR Pro / SRR Execution Box", "SR PRO"),

    // ------------------------------------------------------------------------------------------
    // Classic Japanese candlestick reversal patterns (Nison). Unlike the setups above, these are
    // read off candle anatomy alone plus the leg they interrupt, with no mapped zone behind them.
    // Thresholds and the reasoning for each live in CandlestickGeometry.
    // ------------------------------------------------------------------------------------------

    /** Lower pin bar at the low of a decline — bullish reversal. */
    HAMMER("Hammer", "HAMMER"),

    /** Upper pin bar at the low of a decline — bullish reversal needing follow-through. */
    INVERTED_HAMMER("Inverted Hammer", "INV HAMMER"),

    /** Upper pin bar at the high of an advance — bearish reversal. */
    SHOOTING_STAR("Shooting Star", "SHOOT STAR", suggestsSellBias = true),

    /** Lower pin bar at the high of an advance — bearish reversal despite the bullish shadow. */
    HANGING_MAN("Hanging Man", "HANG MAN", suggestsSellBias = true),

    /** A white body swallowing the prior black body at the low of a decline. */
    BULLISH_ENGULFING("Bullish Engulfing", "BULL ENGULF"),

    /** A black body swallowing the prior white body at the high of an advance. */
    BEARISH_ENGULFING("Bearish Engulfing", "BEAR ENGULF", suggestsSellBias = true),

    /** A white body reclaiming more than half of the prior black body, but not all of it. */
    PIERCING_LINE("Piercing Line", "PIERCING"),

    /** A black body giving back more than half of the prior white body, but not all of it. */
    DARK_CLOUD_COVER("Dark Cloud Cover", "DARK CLOUD", suggestsSellBias = true),

    /** Long black body, isolated small-bodied star, long white body reclaiming the first. */
    MORNING_STAR("Morning Star", "MORN STAR"),

    /** Long white body, isolated small-bodied star, long black body giving back the first. */
    EVENING_STAR("Evening Star", "EVE STAR", suggestsSellBias = true),

    /** Three orderly white bodies, each opening inside the last and closing near its high. */
    THREE_WHITE_SOLDIERS("Three White Soldiers", "3 SOLDIERS"),

    /** Three orderly black bodies, each opening inside the last and closing near its low. */
    THREE_BLACK_CROWS("Three Black Crows", "3 CROWS", suggestsSellBias = true),

    /** Two adjacent candles rejecting from a shared high, sellers taking over. */
    TWEEZER_TOP("Tweezer Top", "TWEEZER T", suggestsSellBias = true),

    /** Two adjacent candles rejecting from a shared low, buyers taking over. */
    TWEEZER_BOTTOM("Tweezer Bottom", "TWEEZER B"),

    /**
     * Cross-shaped indecision bar interrupting a trend. Emits a chart zone only and never a
     * directional signal, because a standard doji names no side — see `DojiDetector`.
     */
    DOJI("Doji (Indecision)", "DOJI"),

    /** T-shaped doji with a long lower shadow at the low of a decline. */
    DRAGONFLY_DOJI("Dragonfly Doji", "DRAGONFLY"),

    /** Inverted-T doji with a long upper shadow at the high of an advance. */
    GRAVESTONE_DOJI("Gravestone Doji", "GRAVESTONE", suggestsSellBias = true),

    /**
     * Standard/T doji interrupting a trend or sitting at a key VWAP/swing zone, confirmed by a
     * strong directional follow-up close beyond the doji's range with elevated RVOL.
     */
    DOJI_BREAKOUT("Doji Breakout (RVOL + VWAP)", "DOJI BO"),

    /** Pradip-Universal Auto-Adaptive Liquidity Delta + HTF Overlay [India/MCX/Crypto/Forex] v6. */
    LIQUIDITY_DELTA_HTF("Universal Liquidity Delta + HTF", "LIQ DELTA"),

    /** Volume Footprint Whale Pivot Model: Absorption + Whale Aggression Cluster + Delta Flip. */
    WHALE_PIVOT("Whale Pivot (Footprint)", "WHALE PIVOT"),

    /** Decisive Orderflow Delta Flip confirmed at candle close. */
    DELTA_FLIP("Delta Flip Orderflow", "DELTA FLIP"),

    /** 1m/3m VWAP + 9/21 EMA Momentum Pullback + RSI(5) Curl Option Scalper. */
    VWAP_EMA9_21_RSI5_SCALP("VWAP + 9/21 EMA + RSI(5) Scalp", "VWAP·RSI5"),

    /** 3m/5m Sloped 11 EMA + VWAP + Camarilla/Traditional Pivot Reaction Option Scalper. */
    EMA11_PIVOT_SCALP("11 EMA + Pivot Reaction Scalp", "11 EMA·PIVOT"),

    /** 5m/15m Break-of-Structure + OTE Fibonacci (0.618–0.705–0.79) + Engulfing setup. */
    OTE_FIB_ENGULFING("OTE Fib (0.618–0.79) + Engulfing", "OTE FIB");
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
