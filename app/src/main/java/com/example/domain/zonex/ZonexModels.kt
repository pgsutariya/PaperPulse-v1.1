package com.example.domain.zonex

import com.example.domain.signal.Timeframe
import kotlinx.serialization.Serializable

@Serializable
enum class ZonexLanguage(val label: String, val shortLabel: String) {
    EN("English", "EN"),
    HI("हिन्दी", "हिं"),
    BOTH("Both (EN+HI)", "Both")
}

@Serializable
enum class ZonexCategory(val label: String, val hiLabel: String) {
    ALL("All Scanners", "सभी स्कैनर्स"),
    PRICE_ACTION("Price Action", "प्राइस एक्शन"),
    INDICATOR("Indicator", "इंडिकेटर"),
    CHART_PATTERN("Chart Patterns", "चार्ट पैटर्न"),
    SMC("Smart Money (SMC)", "स्मार्ट मनी (SMC)"),
    INTRADAY_SPECIAL("Intraday Special", "इंट्राडे स्पेशल")
}

@Serializable
enum class ZonexLevel(val label: String) {
    BASIC("Basic"),
    ADVANCED("Advanced")
}

@Serializable
enum class ZonexPreset(val label: String, val hiLabel: String) {
    STRICT("Strict", "सख्त"),
    MODERATE("Moderate", "संतुलित"),
    RELAXED("Relaxed", "लचीला"),
    CUSTOM("★ Custom", "★ कस्टम")
}

@Serializable
enum class ZonexTimeframe(
    val code: String,
    val label: String,
    val barMinutes: Int,
    val barsPerNseSession: Double,
    val isIntraday: Boolean,
    val calendarDaysPer15Bars: Int,
    val calendarDaysPer30Bars: Int
) {
    M3("3m", "3m", 3, 125.0, true, 1, 1),
    M5("5m", "5m", 5, 75.0, true, 1, 1),
    M15("15m", "15m", 15, 25.0, true, 1, 2),
    M25("25m", "25m", 25, 15.0, true, 2, 3),
    H1("60m", "60m", 60, 6.25, true, 3, 6),
    M75("75m", "75m", 75, 5.0, true, 4, 8),
    M125("125m", "125m", 125, 3.0, true, 7, 14),
    D1("1d", "Daily", 375, 1.0, false, 21, 42),
    W1("1wk", "Weekly", 1875, 0.2, false, 105, 210);

    fun toSignalTimeframe(): Timeframe = when (this) {
        M3 -> Timeframe.M3
        M5 -> Timeframe.M5
        M15 -> Timeframe.M15
        M25 -> Timeframe.M15
        H1 -> Timeframe.H1
        M75 -> Timeframe.M75
        M125 -> Timeframe.M125
        D1 -> Timeframe.D1
        W1 -> Timeframe.W1
    }

    /** Exact higher-timeframe options strictly above this run timeframe. */
    val higherTimeframes: List<ZonexTimeframe>
        get() = entries.filter { it.ordinal > this.ordinal }
}

@Serializable
enum class ZonexAssetScope(val label: String, val shortLabel: String) {
    ALL("All Markets", "All"),
    NSE("NSE", "NSE"),
    BSE("BSE", "BSE"),
    INDEX("Indices", "Index"),
    STOCKS("Stocks / Spot", "Stocks"),
    OPTIONS("Options (CE/PE)", "Options"),
    FUTURES("Futures", "Futures"),
    MCX("MCX Commodities", "MCX"),
    CRYPTO("Crypto (24×7)", "Crypto"),
    FOREX("Forex (24×5)", "Forex"),
    US("US Stocks", "US")
}

@Serializable
enum class ZonexWatchlist(val label: String, val hiLabel: String, val maxSymbols: Int) {
    ALL_MARKETS("All Markets", "सभी बाज़ार", 500),
    NIFTY_50("Nifty 50", "निफ्टी 50", 50),
    NIFTY_100("Nifty 100", "निफ्टी 100", 100),
    NIFTY_200("Nifty 200", "निफ्टी 200", 200),
    NIFTY_500("Nifty 500", "निफ्टी 500", 500),
    FNO("F&O Stocks", "F&O स्टॉक्स", 220),
    INDEX("Indices", "इंडेक्स", 50),
    BSE("BSE", "BSE", 100),
    OPTIONS("Options", "ऑप्शन्स", 200),
    FUTURES("Futures", "फ्यूचर्स", 150),
    MCX("MCX", "MCX", 50),
    CRYPTO("Crypto", "क्रिप्टो", 100),
    FOREX("Forex", "फॉरेक्स", 50),
    US("US Stocks", "US स्टॉक्स", 100),
    CUSTOM_CSV("Custom List (CSV)", "कस्टम लिस्ट (CSV)", 500)
}

@Serializable
enum class ZonexMatchDirection(val label: String, val hiLabel: String) {
    BULLISH("Bullish", "तेज़ी"),
    BEARISH("Bearish", "मंदी")
}

@Serializable
enum class ZonexRangeTier(val label: String, val hiLabel: String, val badge: String) {
    COMPACT_BLUE("Compact (< 1.25 ATR)", "कॉम्पैक्ट (< 1.25 ATR)", "Compact"),
    STANDARD_YELLOW("Standard (1.25–Max ATR)", "स्टैंडर्ड (1.25–Max ATR)", "Standard"),
    WIDE_RED("Wide Range (> Max ATR)", "वाइड रेंज (> Max ATR)", "Wide")
}

@Serializable
enum class ZonexHistoricalStatus(val label: String, val hiLabel: String) {
    LEVEL_CROSSED("Level Crossed", "लेवल क्रॉस हुआ"),
    INSIDE_RANGE("Inside Range", "रेंज के अंदर"),
    BASE_BROKEN("Base Broken", "बेस टूटा")
}

@Serializable
enum class ZonexBacktestMode(val label: String, val hiLabel: String) {
    STEP_EXTENSION_R("Step-Extension R", "स्टेप-एक्सटेंशन R"),
    FIXED_EXTENSION("Fixed Range Ext", "फिक्स्ड रेंज एक्सटेंशन"),
    BASE_RESET_0R("Base Reset (0R)", "बेस रीसेट (0R)")
}

@Serializable
enum class ZonexDataFreshness(val label: String) {
    FRESH("Fresh"),
    PARTIAL("Partial"),
    STALE("Stale"),
    MISSING("Missing")
}

@Serializable
enum class ZonexDiagramType {
    HAMMER_FALL,
    HAMMER_CONSOL,
    ENGULFING,
    PIERCING_DARK,
    MORNING_EVENING_STAR,
    MARUBOZU,
    INSIDE_BAR,
    NR_SQUEEZE,
    EMA_PULLBACK,
    EMA_RECLAIM,
    SWING_BREAKOUT,
    FAILED_TRAP,
    BOS_RETEST,
    GAP_CONTINUATION,
    GAP_FILL,
    FIB_RETRACEMENT,
    VOLUME_SURGE,
    HTF_SR_REVERSAL,
    VCP_BASE,
    STOPPING_VOL,
    EMA_RIBBON,
    RSI_DIVERGENCE,
    BB_SQUEEZE,
    RS_LEADERS,
    MACD_ZERO,
    DOUBLE_SUPERTREND,
    ADX_DI_CROSS,
    BB_EXTREME,
    HIGH_52W,
    RSI_EXTREME,
    DOUBLE_TOP_BOTTOM,
    TRIPLE_TOP_BOTTOM,
    ROUNDING_SAUCER,
    CUP_HANDLE,
    TRIANGLE_ASC,
    TRIANGLE_DESC,
    TRIANGLE_SYM,
    RECTANGLE_BOX,
    CHANNEL_PARALLEL,
    WEDGE,
    HEAD_SHOULDERS,
    FLAG_PENNANT,
    LIQUIDITY_SWEEP,
    FVG_MITIGATION,
    ORDER_BLOCK,
    BREAKER_BLOCK,
    CHOCH,
    EQH_EQL,
    PREMIUM_DISCOUNT,
    SWEEP_MSS_FVG,
    OTE_ZONE,
    CISD,
    VWAP_PULLBACK,
    PDH_PDL,
    ORB
}

@Serializable
data class ZonexRuleParams(
    val minBodyPct: Double = 55.0,
    val maxOppWickPct: Double = 20.0,
    val emaPeriod: Int = 21,
    val minAtrSize: Double = 0.65,
    val maxAtrRange: Double = 3.0,
    val minPriorMoveAtr: Double = 3.5,
    val volSurgeMult: Double = 1.5,
    val lookbackBars: Int = 20,
    val swingLeftRight: Int = 3,
    val rsiOversold: Double = 22.0,
    val rsiOverbought: Double = 78.0,
    val bbPeriod: Int = 20,
    val bbStdDev: Double = 3.0,
    val orbMinutes: Int = 15,
    val minTurnoverCr: Double = 5.0,
    val minRvol: Double = 1.4,
    val requireHtfConfluence: Boolean = false,
    val requireIdNr7: Boolean = false
)

@Serializable
data class ZonexScannerDef(
    val id: Int,
    val name: String,
    val shortName: String,
    val primaryCategory: ZonexCategory,
    val categories: List<ZonexCategory>,
    val level: ZonexLevel,
    val setupTag: String,
    val englishSummary: String,
    val hindiSummary: String,
    val diagramLabel: String,
    val diagramSubLabel: String,
    val diagramType: ZonexDiagramType,
    val strictRules: ZonexRuleParams,
    val moderateRules: ZonexRuleParams,
    val relaxedRules: ZonexRuleParams,
    val supportedTimeframes: List<ZonexTimeframe> = ZonexTimeframe.entries,
    val englishRuleBullets: List<String> = emptyList(),
    val hindiRuleBullets: List<String> = emptyList()
) {
    fun rulesFor(preset: ZonexPreset, custom: ZonexRuleParams?): ZonexRuleParams = when (preset) {
        ZonexPreset.STRICT -> strictRules
        ZonexPreset.MODERATE -> moderateRules
        ZonexPreset.RELAXED -> relaxedRules
        ZonexPreset.CUSTOM -> custom ?: moderateRules
    }
}

@Serializable
data class ZonexMiniCandle(
    val tsMillis: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val ema: Double
)

@Serializable
data class ZonexPatternResult(
    val id: String,
    val symbol: String,
    val exchange: String = "NSE",
    val scannerId: Int,
    val scannerName: String,
    val timeframe: ZonexTimeframe,
    val direction: ZonexMatchDirection,
    val barIndex: Int,
    val timestampMillis: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val emaValue: Double,
    val atr14: Double,
    val patternHigh: Double,
    val patternLow: Double,
    val rangeAtrMultiple: Double,
    val rangeTier: ZonexRangeTier,
    val bodyPct: Double,
    val oppWickPct: Double,
    val emaDistAtr: Double,
    val rvol: Double,
    val levelDetailsText: String,
    val matchReasonStrip: String,
    val studyNote: String,
    val candles: List<ZonexMiniCandle>
) {
    val patternRange: Double get() = (patternHigh - patternLow).coerceAtLeast(0.0)
    val isWideRange: Boolean get() = rangeTier == ZonexRangeTier.WIDE_RED
}

@Serializable
data class ZonexPullbackItem(
    val id: String,
    val symbol: String,
    val scannerId: Int,
    val scannerName: String,
    val timeframe: ZonexTimeframe,
    val direction: ZonexMatchDirection,
    val patternTimestampMillis: Long,
    val currentPrice: Double,
    val patternHigh: Double,
    val patternLow: Double,
    val peakExtensionR: Double,
    val retracementPct: Double,
    val baseIntact: Boolean,
    val barsSincePattern: Int,
    val atr14: Double,
    val resultSnapshot: ZonexPatternResult
)

@Serializable
data class ZonexBacktestRow(
    val id: String,
    val symbol: String,
    val scannerId: Int,
    val scannerName: String,
    val timeframe: ZonexTimeframe,
    val direction: ZonexMatchDirection,
    val timestampMillis: Long,
    val dateLabel: String,
    val patternHigh: Double,
    val patternLow: Double,
    val maxExtensionR: Double,
    val fixedExtOutcome: String,
    val hit1x: Boolean,
    val hit2x: Boolean,
    val activePullback: Boolean,
    val oppositeLevelCrossed: Boolean,
    val oppositeLevelStatus: String,
    val resultSnapshot: ZonexPatternResult
)

@Serializable
data class ZonexDateMatrixRow(
    val dateLabel: String,
    val total: Int,
    val hit1x: Int,
    val hit2x: Int,
    val pullback: Int,
    val baseBroken: Int
)

@Serializable
data class ZonexBacktestSummary(
    val scannerId: Int,
    val scannerName: String,
    val timeframe: ZonexTimeframe,
    val mode: ZonexBacktestMode,
    val lookbackCandles: Int,
    val estimatedSpanLabel: String,
    val totalSignals: Int,
    val hit1xCount: Int,
    val hit2xCount: Int,
    val activePullbackCount: Int,
    val oppositeCrossedCount: Int,
    val avgMaxR: Double,
    val rows: List<ZonexBacktestRow>,
    val dateMatrix: List<ZonexDateMatrixRow>
) {
    val hit1xRatePct: Double get() = if (totalSignals > 0) hit1xCount * 100.0 / totalSignals else 0.0
    val hit2xRatePct: Double get() = if (totalSignals > 0) hit2xCount * 100.0 / totalSignals else 0.0
    val brokenRatePct: Double get() = if (totalSignals > 0) oppositeCrossedCount * 100.0 / totalSignals else 0.0
}

@Serializable
data class ZonexHistoricalRow(
    val id: String,
    val symbol: String,
    val scannerId: Int,
    val scannerName: String,
    val timeframe: ZonexTimeframe,
    val direction: ZonexMatchDirection,
    val dateLabel: String,
    val timestampMillis: Long,
    val triggerPrice: Double,
    val patternHigh: Double,
    val patternLow: Double,
    val currentPrice: Double,
    val status: ZonexHistoricalStatus,
    val resultSnapshot: ZonexPatternResult
)

@Serializable
data class ZonexMasterMatch(
    val symbol: String,
    val timeframe: ZonexTimeframe,
    val direction: ZonexMatchDirection,
    val matchCount: Int,
    val matchedScanners: List<String>,
    val latestClose: Double,
    val avgRangeAtr: Double,
    val latestTimestampMillis: Long,
    val freshness: ZonexDataFreshness,
    val primaryResult: ZonexPatternResult
)

@Serializable
data class ZonexSavedScan(
    val id: String,
    val displayName: String,
    val scannerId: Int,
    val timeframe: ZonexTimeframe,
    val watchlist: ZonexWatchlist,
    val preset: ZonexPreset,
    val customRules: ZonexRuleParams? = null,
    val closedCandleOnly: Boolean = true,
    val createdAtMillis: Long,
    val alertEnabled: Boolean = false,
    val alertTimeIst: String = "15:20",
    val alertOnCandleClose: Boolean = false,
    val alertOnlyIfMatches: Boolean = true
)

@Serializable
data class ZonexFavouriteSnapshot(
    val id: String,
    val savedAtMillis: Long,
    val note: String = "",
    val result: ZonexPatternResult
)

@Serializable
data class ZonexPullbackAlertConfig(
    val eodEnabled: Boolean = false,
    val eodTimeIst: String = "15:40",
    val eodWatchlist: ZonexWatchlist = ZonexWatchlist.FNO,
    val includeReadymadeHtf: Boolean = true,
    val includeManualScans: Boolean = true,
    val periodicEnabled: Boolean = false,
    val periodicIntervalMinutes: Int = 30,
    val periodicWindowLabel: String = "09:30–15:15 IST",
    val checkedScannerIds: List<Int> = emptyList(),
    val lastTriggeredMillis: Long? = null,
    val lastStatusNote: String = "Ready"
)

@Serializable
data class ZonexDataFreshnessRow(
    val symbol: String,
    val watchlist: ZonexWatchlist,
    val timeframe: ZonexTimeframe,
    val barCount: Int,
    val latestTimestampMillis: Long?,
    val status: ZonexDataFreshness,
    val note: String
)

enum class ZonexFeatureGroup(val label: String, val hiLabel: String) {
    ALL("All", "सभी"),
    CORE_USPS("Core USPs", "मुख्य USP"),
    SCANNERS_RULES("Scanners & Rules", "स्कैनर व नियम"),
    CHART_VIEW("Chart Card & View Large", "चार्ट व View Large"),
    BACKTEST_HISTORY("Backtest & History", "बैकटेस्ट व हिस्ट्री"),
    ALERTS_SAVED("Alerts, Saved & Tabs", "अलर्ट, सेव्ड व टैब्स"),
    DATA_HELP("Data & Help", "डेटा व मदद")
}

enum class ZonexView {
    SIGNALS,
    HOME,
    WIZARD,
    RESULTS,
    PULLBACK_MONITOR,
    MASTER_DASHBOARD,
    BACKTEST,
    HISTORICAL_SCAN,
    SAVED_SCANNERS,
    FAVOURITES,
    ALERTS,
    DATA_STATUS,
    ALL_SCANNERS_GUIDE,
    DIRECTORY
}

data class ZonexFeatureEntry(
    val id: String,
    val titleEn: String,
    val titleHi: String,
    val badge: String,
    val isDirectOpen: Boolean,
    val group: ZonexFeatureGroup,
    val descEn: String,
    val descHi: String,
    val locationEn: String,
    val locationHi: String,
    val targetView: ZonexView?,
    val actionLabel: String
)
