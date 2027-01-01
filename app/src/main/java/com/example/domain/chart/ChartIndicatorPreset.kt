package com.example.domain.chart

import kotlinx.serialization.Serializable

/**
 * Indicators available on the Instrument Detail / Chart views.
 * Only the four indicators in [ChartIndicatorPreset.DEFAULT_ENABLED] are enabled by default.
 */
@Serializable
enum class ChartIndicator(
    val displayName: String,
    val subtitle: String,
    val category: ChartIndicatorCategory
) {
    AI_PATTERNS(
        displayName = "AI Patterns",
        subtitle = "Auto-detected chart patterns, breakout & target levels",
        category = ChartIndicatorCategory.DEFAULT_CORE
    ),
    AI_RENKO_ST(
        displayName = "AI Renko ST",
        subtitle = "Adaptive ATR Renko Supertrend trail & signals",
        category = ChartIndicatorCategory.DEFAULT_CORE
    ),
    VOLUME(
        displayName = "Volume",
        subtitle = "Volume histogram & 20-bar volume average",
        category = ChartIndicatorCategory.DEFAULT_CORE
    ),
    SMA_20(
        displayName = "20-Period SMA",
        subtitle = "Simple moving average over 20 closes",
        category = ChartIndicatorCategory.DEFAULT_CORE
    ),
    EMA_9(
        displayName = "EMA 9",
        subtitle = "Fast 9-period exponential moving average",
        category = ChartIndicatorCategory.MOVING_AVERAGES
    ),
    EMA_20(
        displayName = "EMA 20",
        subtitle = "Growthvista 20-period exponential moving average",
        category = ChartIndicatorCategory.MOVING_AVERAGES
    ),
    EMA_21(
        displayName = "EMA 21",
        subtitle = "Swing 21-period exponential moving average",
        category = ChartIndicatorCategory.MOVING_AVERAGES
    ),
    EMA_50(
        displayName = "EMA 50",
        subtitle = "Medium-term 50-period exponential moving average",
        category = ChartIndicatorCategory.MOVING_AVERAGES
    ),
    BOLLINGER(
        displayName = "Bollinger Bands",
        subtitle = "20-period ±2σ volatility envelope",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    VWAP(
        displayName = "VWAP",
        subtitle = "Session volume-weighted average price",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    RSI(
        displayName = "RSI (14)",
        subtitle = "14-period relative strength oscillator",
        category = ChartIndicatorCategory.OSCILLATORS
    ),
    MACD(
        displayName = "MACD (12, 26, 9)",
        subtitle = "Moving average convergence divergence histogram",
        category = ChartIndicatorCategory.OSCILLATORS
    ),
    ATR(
        displayName = "ATR (7 / 14)",
        subtitle = "Average true range volatility pane",
        category = ChartIndicatorCategory.OSCILLATORS
    ),
    STOCHASTIC(
        displayName = "Stochastic (14, 3)",
        subtitle = "Momentum %K / %D oscillator",
        category = ChartIndicatorCategory.OSCILLATORS
    ),
    CAMARILLA_LEVELS(
        displayName = "Camarilla Levels",
        subtitle = "Prior-session PP, H1–H4 & L1–L4 breakout and reversal pivots",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    FIBONACCI_LEVELS(
        displayName = "Fibonacci Levels",
        subtitle = "Daily Fibonacci pivots (P, R1–R3, S1–S3) & swing retracements",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    ENGINEERED_LIQUIDITY(
        displayName = "Engineered Liquidity",
        subtitle = "ICT equal highs/lows, clean trendlines, S&R boxes & sweeps",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    TRENDIKATERR_TTC(
        displayName = "Trendikaterr + TTC (11 EMA)",
        subtitle = "3-color 11 EMA (Blue/Green/Red), TTC targets, 11 EMA trail SL & HUD",
        category = ChartIndicatorCategory.MOVING_AVERAGES
    ),
    LIQUIDITY_DELTA_PROFILER(
        displayName = "Uni Liq-Delta + HTF v6",
        subtitle = "Universal India/MCX/Crypto/Forex LTF+HTF BSL/SSL zones, A+ sweeps, BE trail & sizing HUD",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    PIVOTS(
        displayName = "Standard Pivots & CPR",
        subtitle = "Prior-session Pivot P, S1–S3, R1–R3 & Central Pivot Range (BC/TC)",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    OTE_FIB(
        displayName = "OTE Fib 5m (0.618–0.79)",
        subtitle = "5m Optimal Trade Entry Golden Zone, 0.705 sweet spot, 1.00 SL & 1:2/1:3 targets",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    RANGE_2_6(
        displayName = "2.6 Range Calculator",
        subtitle = "Auto impulse range ÷ 2.6 projected ±1x, ±2x & ±2.6x scalp targets",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    VWAP_PRO_BANDS(
        displayName = "VWAP Bands Pro (±1/2/3σ)",
        subtitle = "Welford multi-asset VWAP, 3 SD bands, weekly/MCX 17:00 anchor & signals",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    HALF_TREND_ENGINE(
        displayName = "HalfTrend Signal Engine",
        subtitle = "BigBeluga-style HalfTrend flips with auto SL & 3 target levels",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    LUXY_UT_GOD_MODE(
        displayName = "Luxy UT God Mode",
        subtitle = "UT Bot ATR trail with choppy-market filter & 0–100 confidence score",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    TREND_TARGET_RIBBON(
        displayName = "Trend Target Ribbon",
        subtitle = "5-EMA color-changing ribbon with auto targets & hit checkmarks (✓)",
        category = ChartIndicatorCategory.MOVING_AVERAGES
    ),
    SELF_AWARE_TREND(
        displayName = "Self-Aware Trend System",
        subtitle = "ER-adaptive SuperTrend scoring every signal out of 100",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    PRECISION_SNIPER(
        displayName = "Precision Sniper",
        subtitle = "Multi-evidence confluence grading signals A+ / A / B (hides weak)",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    SESSION_VOLUME_PROFILE(
        displayName = "Session Volume Profile",
        subtitle = "Per-session Up/Down histogram, POC, 70% VAH/VAL, HVN/LVN & dev POC",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    VOLUME_FOOTPRINT_DELTA(
        displayName = "Volume Footprint & Delta",
        subtitle = "Bid×Ask ladder, 300% diagonal imbalances, bar POC & session CVD",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    INSIDE_BAR_PRO(
        displayName = "Inside Bar 5m Pro",
        subtitle = "Expansion mother bar + pin-bar inside pause + confirmed breakout",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    FIVE_EMA_REVERSAL(
        displayName = "5 EMA Reversal 15m Pro",
        subtitle = "Detached alert candle + RSI/wick filter + 1:3 R:R target",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    FVG_IFVG_PRO(
        displayName = "FVG Types + IFVG",
        subtitle = "Breakaway, Continuation & Exhaustion FVGs + Inverse FVG flips",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    LIQUIDITY_SWEEP_PRO(
        displayName = "Liquidity Sweep (No 50/50)",
        subtitle = "PDH/PDL/EQH/EQL sweeps blocking mid-range 35%–65% chop",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    VOLUME_PROFILE(
        displayName = "Volume Profile (VP)",
        subtitle = "Dual-spine horizontal volume histogram with POC & 70% VAH/VAL",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    DELTA_PROFILE(
        displayName = "Delta Profile (ΔP)",
        subtitle = "Aggressive buy vs sell delta histogram with Δ POC on every chart",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    VOLUME_HEATMAP(
        displayName = "Volume Heatmap",
        subtitle = "HeatCharting-style liquidity walls, volume intensity bands & trade bubbles",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    DELTA_HEATMAP(
        displayName = "Delta Heatmap",
        subtitle = "Diverging buy/sell aggressor pressure heatmap & absorption markers",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    LIQUIDITY_6_TYPES(
        displayName = "6-Type Liquidity Map",
        subtitle = "BSL, SSL, EQH, EQL, Internal & External dealing-range liquidity",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    SMC_PLAYBOOK(
        displayName = "SMC Playbook & Confluences",
        subtitle = "3+ confluences, Channels, Wedges (5+), Breakers, IDM/OF, FVG→OB, 1st Close",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    MULTI_TF_VP(
        displayName = "Multi-TF Volume Profile",
        subtitle = "Higher-timeframe VP overlay with HTF POC & 70% Value Area",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    DOUBLE_POC(
        displayName = "Double POC Balance",
        subtitle = "Flags TPO POC ≈ Volume POC balance zone (sweep/breakout alert)",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    CVD_VWAP_TRAP(
        displayName = "CVD + VWAP Trap Check",
        subtitle = "Flags price-vs-CVD bounce traps, dip absorption & VWAP rejects",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    MMC_CONCEPTS(
        displayName = "MMC Suite (11 Concepts + Trade)",
        subtitle = "Mirror, QFL, ROS, Gapism, Inv Gap, Wick 50%, FM·BMS, Trap+CCP, Range/Time, Insider S/D, VSA + SL/T1–T3",
        category = ChartIndicatorCategory.OVERLAYS
    ),
    ZONEX_SCANNERS(
        displayName = "Zonex Scanners (77 + Trade Levels)",
        subtitle = "Multi-asset patterns & SMC box + Entry, SL, Trail SL & Targets T1–T3 on every chart",
        category = ChartIndicatorCategory.OVERLAYS
    )
}

enum class ChartIndicatorCategory(val title: String) {
    DEFAULT_CORE("Core Preset"),
    MOVING_AVERAGES("Moving Averages"),
    OVERLAYS("Price Overlays"),
    OSCILLATORS("Oscillators & Volatility")
}

/**
 * Persisted default indicator selection for charts.
 * In-chart toggles modify only the active session state until the user invokes "Save as default".
 */
@Serializable
data class ChartIndicatorPreset(
    val enabled: Set<ChartIndicator> = DEFAULT_ENABLED
) {
    fun isEnabled(indicator: ChartIndicator): Boolean = indicator in enabled

    fun toggle(indicator: ChartIndicator): ChartIndicatorPreset =
        if (indicator in enabled) copy(enabled = enabled - indicator)
        else copy(enabled = enabled + indicator)

    fun withEnabled(indicator: ChartIndicator, active: Boolean): ChartIndicatorPreset =
        if (active) copy(enabled = enabled + indicator)
        else copy(enabled = enabled - indicator)

    companion object {
        val DEFAULT_ENABLED: Set<ChartIndicator> = setOf(
            ChartIndicator.AI_PATTERNS,
            ChartIndicator.AI_RENKO_ST,
            ChartIndicator.VOLUME,
            ChartIndicator.SMA_20
        )

        val DEFAULT: ChartIndicatorPreset = ChartIndicatorPreset(DEFAULT_ENABLED)

        /** Growthvista 5-minute analytical indicator suite: VWAP, 9/20 EMA, MACD, RSI + Volume. */
        val GROWTHVISTA_ANALYTICAL_ENABLED: Set<ChartIndicator> = setOf(
            ChartIndicator.VWAP,
            ChartIndicator.EMA_9,
            ChartIndicator.EMA_20,
            ChartIndicator.MACD,
            ChartIndicator.RSI,
            ChartIndicator.VOLUME
        )

        /** 11 EMA + VWAP + Camarilla & Standard Pivots scalping preset. */
        val SCALP_11EMA_VWAP_PIVOTS: Set<ChartIndicator> = setOf(
            ChartIndicator.TRENDIKATERR_TTC,
            ChartIndicator.VWAP,
            ChartIndicator.PIVOTS,
            ChartIndicator.CAMARILLA_LEVELS,
            ChartIndicator.VOLUME
        )

        /** 5-minute OTE Fibonacci Golden Zone (0.618 / 0.705 / 0.79) + EMA 21/50 + Volume preset. */
        val OTE_FIB_5M: Set<ChartIndicator> = setOf(
            ChartIndicator.OTE_FIB,
            ChartIndicator.EMA_21,
            ChartIndicator.EMA_50,
            ChartIndicator.VOLUME
        )
    }
}
