package com.example.domain.signal

import com.example.domain.analysis.AstroTrendFilterConfig
import com.example.domain.analysis.StrategyCalibrationConfig
import com.example.domain.model.MarketSegment
import java.math.BigDecimal
import java.time.Instant

/**
 * Chart timeframes. [durationMillis] is exact for intraday/daily/weekly bars and an approximation
 * (30 days) for monthly bars; calendar-correct bucketing lives in
 * [com.example.domain.analysis.SessionCalendar.bucketStart].
 */
enum class Timeframe(val label: String, val durationMillis: Long) {
    S1("1s", 1_000L),
    S5("5s", 5_000L),
    S15("15s", 15_000L),
    S30("30s", 30_000L),
    M1("1m", 60_000L),
    M3("3m", 180_000L),
    M5("5m", 300_000L),
    M10("10m", 600_000L),
    M15("15m", 900_000L),
    M30("30m", 1_800_000L),
    M45("45m", 2_700_000L),
    H1("1H", 3_600_000L),
    /** Five 75-minute bars fill an NSE session: 09:15, 10:30, 11:45, 13:00, 14:15. */
    M75("75m", 4_500_000L),
    /** Three 125-minute bars fill an NSE session: 09:15, 11:20, 13:25. */
    M125("125m", 7_500_000L),
    H4("4H", 14_400_000L),
    D1("1D", 86_400_000L),
    W1("1W", 604_800_000L),
    MN1("1Mo", 2_592_000_000L),
    /** Calendar quarter (Jan, Apr, Jul, Oct). The duration is nominal; buckets follow the calendar. */
    Q1("3Mo", 7_776_000_000L);

    val isSubMinute: Boolean get() = durationMillis < M1.durationMillis

    val isIntraday: Boolean get() = durationMillis < D1.durationMillis

    /**
     * Second-based intervals (`1s`, `5s`, `15s`, `30s`) require a sub-minute tick feed and are
     * enabled only for [MarketSegment.CRYPTO] (Binance `@trade`).
     */
    fun isSupportedFor(segment: MarketSegment?): Boolean =
        !isSubMinute || segment == MarketSegment.CRYPTO

    /**
     * Higher-timeframe overlay choices for this chart timeframe.
     */
    val higherTimeframes: List<Timeframe>
        get() = when (this) {
            S1 -> listOf(S5, S15, M1)
            S5 -> listOf(S15, S30, M1)
            S15 -> listOf(S30, M1, M3)
            S30 -> listOf(M1, M3, M5)
            M1 -> listOf(M3, M5, M10)
            M3 -> listOf(M5, M10, M15)
            M5 -> listOf(M10, M15, M30)
            M10 -> listOf(M15, M30, H1)
            M15 -> listOf(M30, M45, H1)
            M30 -> listOf(M45, H1, H4)
            M45 -> listOf(H1, H4, D1)
            H1 -> listOf(M75, H4, D1)
            M75 -> listOf(M125, D1, W1)
            M125 -> listOf(D1, W1, MN1)
            H4 -> listOf(D1, W1, MN1)
            D1 -> listOf(W1, MN1)
            W1 -> listOf(MN1, Q1)
            MN1 -> listOf(Q1)
            Q1 -> emptyList()
        }
}

data class Candle(
    val timestamp: Instant,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    /**
     * Net aggressor volume (buy-initiated minus sell-initiated) when the feed reports trade side
     * (e.g. Binance trade stream). Null when unknown; analysis then estimates delta from the bar shape.
     */
    val delta: Double? = null
)

enum class SignalStrategy(val label: String, val shortLabel: String) {
    SCALP("Scalping EMA/Mom", "SCALP"),
    INTRADAY("Intraday ORB+VWAP", "INTRADAY"),
    SWING("Swing Heikin Ashi", "SWING"),
    REVERSAL("Reversal Confluence", "REVERSAL"),
    SWIG("Swig HTF+LTF Hybrid", "SWIG"),
    BTST_STBT("BTST / STBT Overnight", "BTST/STBT"),
    EMA_9_21_SCALP("EMA 9/21 Retest • Scalping", "9/21 SCALP"),
    EMA_9_21_SNIPER("EMA 9/21 Retest • Sniper", "9/21 SNIPER"),
    EMA_9_21_INTRADAY("EMA 9/21 Retest • Intraday", "9/21 INTRA"),
    EMA_50_200_SWING("EMA 50/200 Retest • Swing", "50/200 SWING"),
    EMA_50_200_SHORT_TERM("EMA 50/200 Retest • Short-term", "50/200 ST"),
    EMA_50_200_INVESTING("EMA 50/200 Retest • Investing", "50/200 INVEST"),
    EMA_50_200_LONG_TERM("EMA 50/200 Retest • Long-term", "50/200 LT"),
    SMC_ICT("SMC/ICT Sweep + CHoCH + POI", "SMC/ICT"),
    TRAP("Liquidity Trap Reversal", "TRAP"),
    PIVOT("Pivot / CPR Breakout", "PIVOT"),
    QUANT_MEAN_REVERSION("Quant Z-Score Mean Reversion", "QUANT MR"),
    QUANT_BREAKOUT("Quant Donchian + Squeeze Breakout", "QUANT BO"),
    CONFLUENCE_70("70% Confluence (Fib 50% + SMA 5/8-13/20 + EMA 50/200)", "70% CONF"),
    MOMENTUM_BREAKOUT("Momentum Breakout (SMA 10/30 + RSI)", "MOM BO"),
    EMA50_RSI_MACD("50 EMA + RSI + MACD Trend", "EMA50 MACD"),
    ASR_TRADING("ASR Support & Resistance", "ASR"),
    NCL_TRADING("NCL Narrow Candle Breakout", "NCL"),
    AI_RENKO_SUPERTREND("AI Renko Supertrend (Brahmastra)", "RENKO ST"),
    RED_BAR_BREAKOUT("Red Bar / 12:45 Breakout", "RED BAR"),
    DOUBLE_CONFIRMATION("Double Confirmation Pro (HTF + LTF)", "DBL CONF"),
    PULLBACK_SNIPER("Pullback Sniper (VWAP + EMA Bands)", "SNIPER"),
    STOCK_OPTIONS_FLOW("Stock Options Momentum & IV", "STK OPT"),
    DATA_DRIVEN_QUANT("Data-Driven Quant Edge (RVOL + ER + Z)", "DATA QUANT"),
    QUANT_DESK_ALPHA("Quant Multi-Factor Alpha", "QUANT ALPHA"),
    GROWTHVISTA_CONFLUENCE("Growthvista Multi-MA & Confluence", "GROWTHVISTA"),
    ASTRO_CYCLE("Astro Cycle + Price Action Confluence", "ASTRO"),
    AMD_POC_RETEST("AMD + FRVP POC Retest + Delta", "AMD POC"),
    DS_ZONE_RETEST("D/S Zone Retest (fresh zone + MTFA)", "DS ZONE"),
    MTFA_SETUP("MTFA Strong Setup (location + trend + zone)", "MTFA"),
    OTE_FIB_ENGULFING("OTE Fib 5m (0.618–0.79) + Engulfing", "OTE FIB");

    /** Suggested paper-trading product for this strategy family. */
    val prefersCarryForward: Boolean
        get() = when (this) {
            SWING, SWIG, BTST_STBT, EMA_50_200_SWING, EMA_50_200_SHORT_TERM,
            EMA_50_200_INVESTING, EMA_50_200_LONG_TERM, CONFLUENCE_70 -> true
            else -> false
        }
}

enum class SignalDirection {
    LONG,
    SHORT
}

enum class SignalConfidence(val label: String, val rank: Int) {
    LOW("Low", 1),
    MEDIUM("Medium", 2),
    HIGH("High", 3)
}

enum class SignalLifecycleState {
    ACTIVE,
    ACCEPTED,
    DISMISSED,
    EXPIRED
}

enum class SignalOutcome(val label: String) {
    HIT_T1("Target 1 Hit"),
    HIT_T2("Target 2 Hit"),
    HIT_SL("Stop Loss Hit"),
    EXPIRED("Expired")
}

enum class SignalAssetCategory(val label: String) {
    ALL("All"),
    STOCK("Stock"),
    STOCK_OPTIONS("Stock Options"),
    INDEX("Index"),
    FNO("F&O"),
    MCX("MCX"),
    CRYPTO("Crypto"),
    CRYPTO_FNO("Crypto F&O"),
    BTST_STBT("BTST / STBT")
}

data class SignalRecord(
    val id: String,
    val symbol: String,
    val segment: MarketSegment,
    val instrumentType: com.example.domain.model.InstrumentType,
    val strategy: SignalStrategy,
    val direction: SignalDirection,
    val timeframe: Timeframe,
    val entryPrice: BigDecimal,
    val stopLoss: BigDecimal,
    val target1: BigDecimal,
    val target2: BigDecimal,
    val resolvedPrice: BigDecimal,
    val outcome: SignalOutcome,
    val pnlPercent: Double,
    val confidence: SignalConfidence,
    val generatedAtMillis: Long,
    val resolvedAtMillis: Long
)

data class SignalAccuracyStats(
    val totalResolved: Int = 0,
    val t1Hits: Int = 0,
    val t2Hits: Int = 0,
    val slHits: Int = 0,
    val expiredCount: Int = 0
) {
    val wins: Int get() = t1Hits + t2Hits
    val decidedCount: Int get() = wins + slHits
    val accuracyPercent: Double
        get() = if (decidedCount == 0) 0.0 else (wins.toDouble() / decidedCount.toDouble()) * 100.0
    val expiryRatePercent: Double
        get() = if (totalResolved == 0) 0.0 else (expiredCount.toDouble() / totalResolved.toDouble()) * 100.0
}

data class InstrumentSignalPerformance(
    val symbol: String,
    val segment: MarketSegment,
    val totalSignals: Int,
    val t1Hits: Int,
    val t2Hits: Int,
    val slHits: Int,
    val expiredCount: Int,
    val avgPnlPercent: Double
) {
    val wins: Int get() = t1Hits + t2Hits
    val decidedCount: Int get() = wins + slHits
    val accuracyPercent: Double
        get() = if (decidedCount == 0) 0.0 else (wins.toDouble() / decidedCount.toDouble()) * 100.0
}

data class InstrumentTradePerformance(
    val symbol: String,
    val segment: MarketSegment,
    val totalTrades: Int,
    val wins: Int,
    val losses: Int,
    val grossPnl: BigDecimal,
    val totalCharges: BigDecimal,
    val netPnl: BigDecimal
) {
    val winRatePercent: Double
        get() = if (totalTrades == 0) 0.0 else (wins.toDouble() / totalTrades.toDouble()) * 100.0
}

data class SignalFilterCriteria(
    val strategy: SignalStrategy? = null,
    val direction: SignalDirection? = null,
    val segment: MarketSegment? = null,
    val assetCategory: SignalAssetCategory = SignalAssetCategory.ALL,
    val confidence: SignalConfidence? = null,
    val searchQuery: String = ""
)

data class TradeSignal(
    val id: String,
    val symbol: String,
    val segment: MarketSegment,
    val strategy: SignalStrategy,
    val direction: SignalDirection,
    val timeframe: Timeframe,
    val entryPrice: BigDecimal,
    val stopLoss: BigDecimal,
    val target1: BigDecimal,
    val target2: BigDecimal,
    val riskRewardRatio: Double,
    val confidence: SignalConfidence,
    val reasons: List<String>,
    val generatedAt: Instant,
    val expiresAt: Instant?,
    val instrumentType: com.example.domain.model.InstrumentType = com.example.domain.model.InstrumentType.STOCK
)

data class SignalContext(
    val symbol: String,
    val segment: MarketSegment,
    val candlesByTimeframe: Map<Timeframe, List<Candle>>,
    val currentLtp: BigDecimal,
    val now: Instant = Instant.now(),
    val instrumentType: com.example.domain.model.InstrumentType = com.example.domain.model.InstrumentType.STOCK,
    val astroFilterConfig: AstroTrendFilterConfig = AstroTrendFilterConfig(),
    val calibrationConfig: StrategyCalibrationConfig = StrategyCalibrationConfig(),
    val rsiFilterConfig: RsiScannerFilterConfig = RsiScannerFilterConfig(),
    /**
     * Timeframes whose candles are real exchange history rather than the simulator's warm-up
     * bars. Zone and MTFA signals run only on these; the default (none) keeps them silent.
     */
    val realHistory: Set<Timeframe> = emptySet()
) {
    /**
     * Indicator series shared across the evaluators reading this context.
     *
     * Declared in the body rather than as a constructor parameter on purpose: it is derived state,
     * so it stays out of the generated `equals`, `hashCode` and `copy`. A `copy()` therefore gets a
     * fresh cache, which is what you want — the candles it copies may be different ones.
     */
    val indicators: SignalIndicators by lazy { SignalIndicators(candlesByTimeframe, segment) }
}

interface StrategyEvaluator {
    val strategy: SignalStrategy
    fun evaluate(context: SignalContext): TradeSignal?
}

interface SignalEngine {
    fun evaluate(context: SignalContext): List<TradeSignal>
}

enum class AiSignalVerdict(val label: String) {
    ALIGNED("Aligned"),
    CAUTION("Caution"),
    CONFLICTING("Conflicting")
}

enum class AiSignalBias(val label: String) {
    BULLISH("Bullish"),
    BEARISH("Bearish"),
    NEUTRAL("Neutral")
}

data class AiSignalSecondOpinion(
    val referenceId: String,
    val symbol: String,
    val verdict: AiSignalVerdict,
    val bias: AiSignalBias,
    val confidenceScore: Int,
    val summary: String,
    val keyRiskInvalidation: String,
    val executionGuidance: String,
    val riskChecklist: List<String> = emptyList(),
    val generatedAtMillis: Long = System.currentTimeMillis()
)

sealed interface AiUiState<out T> {
    data object Idle : AiUiState<Nothing>
    data object Loading : AiUiState<Nothing>
    data class Streaming(val partialText: String) : AiUiState<Nothing>
    data class Success<T>(val data: T) : AiUiState<T>
    data class Error(val message: String) : AiUiState<Nothing>
}
