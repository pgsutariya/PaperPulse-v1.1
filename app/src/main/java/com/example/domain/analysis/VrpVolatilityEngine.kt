package com.example.domain.analysis

import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionLegQuote
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class VrpTradeMode(val label: String) {
    ALL("All"),
    BUYER("Buyer"),
    SELLER("Seller")
}

enum class VrpSegmentFilter(val label: String) {
    ALL("All Markets"),
    STOCKS_INDEX("Stocks/Idx"),
    MCX("MCX"),
    CRYPTO("Crypto"),
    FOREX("FX");

    fun matches(segment: MarketSegment): Boolean = when (this) {
        ALL -> true
        STOCKS_INDEX -> segment == MarketSegment.NSE || segment == MarketSegment.BSE || segment == MarketSegment.US_STOCK
        MCX -> segment == MarketSegment.MCX
        CRYPTO -> segment == MarketSegment.CRYPTO
        FOREX -> segment == MarketSegment.FOREX
    }
}

enum class VrpRegimeTag(val label: String, val shortLabel: String) {
    BUYER_BREAKOUT("Buyer Breakout", "BUY BRK"),
    BUYER_CHEAP_IV("Cheap IV Buyer", "CHEAP IV"),
    SELLER_POSITIONAL("Positional Seller", "SELL POS"),
    SELLER_INTRADAY_GAP("Intraday Seller (Gap Risk)", "INTRADAY"),
    WIDE_IRON_CONDOR("Wide Iron Condor", "WIDE IC"),
    NO_EDGE("Neutral / No Edge", "NEUTRAL")
}

@Serializable
data class VrpSignalFilterConfig(
    val enabled: Boolean = false,
    val blockHighGapOvernight: Boolean = true,
    val minSellerVrp: Double = 1.5,
    val maxBuyerVrp: Double = -0.5,
    val minRvAccelRatio: Double = 1.05,
    val maxJumpRatio: Double = 1.25
) {
    fun sanitized(): VrpSignalFilterConfig = copy(
        minSellerVrp = minSellerVrp.coerceIn(0.5, 10.0),
        maxBuyerVrp = maxBuyerVrp.coerceIn(-10.0, 1.0),
        minRvAccelRatio = minRvAccelRatio.coerceIn(0.85, 1.8),
        maxJumpRatio = maxJumpRatio.coerceIn(1.05, 2.5)
    )

    companion object {
        val DEFAULT = VrpSignalFilterConfig()
    }
}

data class MultiEstimatorVolPoint(
    val timestampMillis: Long,
    val yzRv: Double,
    val gkRv: Double,
    val parkinsonRv: Double,
    val overnightRv: Double,
    val intradayRv: Double,
    val gapSharePct: Double,
    val chopSharePct: Double
)

data class RvConeBucket(
    val windowBars: Int,
    val minRv: Double,
    val p25Rv: Double,
    val medianRv: Double,
    val p75Rv: Double,
    val maxRv: Double,
    val currentYz: Double,
    val currentGk: Double,
    val currentPk: Double
)

data class MultiEstimatorVolSnapshot(
    val symbol: String = "",
    val segment: MarketSegment = MarketSegment.NSE,
    val isContinuousMarket: Boolean = false,
    val yzRv: Double = 0.0,
    val yz5dRv: Double = 0.0,
    val gkRv: Double = 0.0,
    val parkinsonRv: Double = 0.0,
    val overnightRv: Double = 0.0,
    val intradayRv: Double = 0.0,
    val rvAccelRatio: Double = 1.0,
    val jumpRatio: Double = 1.0,
    val gapSharePct: Double = 0.0,
    val chopSharePct: Double = 100.0,
    val rvDriverLabel: String = "Balanced",
    val coneBuckets: List<RvConeBucket> = emptyList(),
    val latestSeries: List<MultiEstimatorVolPoint> = emptyList(),
    val pricingModelNote: String = "Black-Scholes (r = 6.5%)"
)

data class VrpScanRow(
    val symbol: String,
    val segment: MarketSegment,
    val spotPrice: Double,
    val liveAtmIvPercent: Double?,
    val hasLiveIv: Boolean,
    val vrpYz: Double?,
    val vrpGk: Double?,
    val vol: MultiEstimatorVolSnapshot,
    val regimeTag: VrpRegimeTag,
    val recommendedStructure: String,
    val confidenceAdjustment: Int,
    val suggestedActionLabel: String,
    val trendDirection: String,
    val ret5dPercent: Double,
    val dteWarning: String?,
    val expiryLabel: String?,
    val lotSize: Int = 1,
    val condorSummary: String? = null,
    val buyerTradeSummary: String? = null
) {
    val isBuyerSetup: Boolean
        get() = regimeTag == VrpRegimeTag.BUYER_BREAKOUT || regimeTag == VrpRegimeTag.BUYER_CHEAP_IV

    val isSellerSetup: Boolean
        get() = regimeTag == VrpRegimeTag.SELLER_POSITIONAL ||
            regimeTag == VrpRegimeTag.SELLER_INTRADAY_GAP ||
            regimeTag == VrpRegimeTag.WIDE_IRON_CONDOR

    val isHighGapWarning: Boolean
        get() = !vol.isContinuousMarket && (vol.jumpRatio >= 1.25 || vol.gapSharePct >= 35.0)
}

data class VrpSignalBadge(
    val shortLabel: String,
    val detailNote: String,
    val structureHint: String,
    val confidenceDelta: Int,
    val isFavorable: Boolean,
    val isGapWarning: Boolean,
    val passesFilter: Boolean
)

/**
 * Multi-Asset Volatility & Variance Risk Premium (VRP) Engine.
 * Computes Yang-Zhang (YZ), Garman-Klass (GK), Parkinson (PK), Overnight Gap Share,
 * Jump Ratio (YZ/GK), 5-bar / 20-bar RV Acceleration, and Rolling RV Cones across
 * NSE/BSE Stocks & Indices, MCX Futures (Black-76 r = 0.0 note), Crypto (24/7), and Forex (24/5).
 */
object VrpVolatilityEngine {

    private val TWO_LN2_MINUS_1 = 2.0 * ln(2.0) - 1.0
    private val FOUR_LN2 = 4.0 * ln(2.0)
    private const val MIN_RV_FLOOR = 0.01
    private val CONE_WINDOWS = listOf(5, 10, 20, 30, 60)

    fun barsPerYear(timeframe: Timeframe, segment: MarketSegment): Double {
        val tradingDays = when (segment) {
            MarketSegment.CRYPTO -> 365.0
            MarketSegment.FOREX -> 260.0
            else -> 252.0
        }
        val sessionHours = when (segment) {
            MarketSegment.CRYPTO, MarketSegment.FOREX -> 24.0
            MarketSegment.MCX -> 14.0
            MarketSegment.US_STOCK -> 6.5
            MarketSegment.NSE, MarketSegment.BSE -> 6.25
        }
        val sessionMinutes = sessionHours * 60.0
        return when (timeframe) {
            Timeframe.S1 -> tradingDays * sessionMinutes * 60.0
            Timeframe.S5 -> tradingDays * sessionMinutes * 12.0
            Timeframe.S15 -> tradingDays * sessionMinutes * 4.0
            Timeframe.S30 -> tradingDays * sessionMinutes * 2.0
            Timeframe.M1 -> tradingDays * sessionMinutes
            Timeframe.M3 -> tradingDays * (sessionMinutes / 3.0)
            Timeframe.M5 -> tradingDays * (sessionMinutes / 5.0)
            Timeframe.M10 -> tradingDays * (sessionMinutes / 10.0)
            Timeframe.M15 -> tradingDays * (sessionMinutes / 15.0)
            Timeframe.M30 -> tradingDays * (sessionMinutes / 30.0)
            Timeframe.M45 -> tradingDays * (sessionMinutes / 45.0)
            Timeframe.H1 -> tradingDays * sessionHours
            Timeframe.M75 -> tradingDays * (sessionMinutes / 75.0)
            Timeframe.M125 -> tradingDays * (sessionMinutes / 125.0)
            Timeframe.H4 -> tradingDays * (sessionHours / 4.0)
            Timeframe.D1 -> tradingDays
            Timeframe.W1 -> 52.0
            Timeframe.MN1 -> 12.0
            Timeframe.Q1 -> 4.0
        }
    }

    fun isContinuousMarket(segment: MarketSegment): Boolean =
        segment == MarketSegment.CRYPTO || segment == MarketSegment.FOREX

    fun pricingModelNote(segment: MarketSegment): String = when (segment) {
        MarketSegment.MCX -> "Black-76 futures pricing (r = 0.0, watch 4-DTE tender)"
        MarketSegment.CRYPTO -> "24/7 Continuous (GK/PK + RV Accel, no overnight gap)"
        MarketSegment.FOREX -> "24/5 FX Session (GK/PK + RV Accel, weekend gap only)"
        MarketSegment.US_STOCK -> "Black-Scholes equity session (6.5h)"
        MarketSegment.NSE, MarketSegment.BSE -> "Black-Scholes India F&O (r = 6.5%)"
    }

    fun computeMultiEstimator(
        symbol: String,
        segment: MarketSegment,
        timeframe: Timeframe,
        candles: List<Candle>,
        window: Int = 20,
        maxSeriesPoints: Int = 60
    ): MultiEstimatorVolSnapshot {
        val continuous = isContinuousMarket(segment)
        val note = pricingModelNote(segment)
        if (candles.size < 6) {
            return MultiEstimatorVolSnapshot(
                symbol = symbol,
                segment = segment,
                isContinuousMarket = continuous,
                pricingModelNote = note
            )
        }

        val annualFactor = barsPerYear(timeframe, segment)
        val safeWindow = window.coerceIn(5, max(5, candles.size - 1))
        val fastWindow = min(5, safeWindow)

        val endIdx = candles.lastIndex
        val yz20 = computeWindowStats(candles, endIdx, safeWindow, annualFactor, continuous)
        val yz5 = computeWindowStats(candles, endIdx, fastWindow, annualFactor, continuous)

        val seriesStart = max(safeWindow, candles.size - maxSeriesPoints)
        val series = ArrayList<MultiEstimatorVolPoint>((endIdx - seriesStart + 1).coerceAtLeast(0))
        if (candles.size > safeWindow) {
            for (i in seriesStart..endIdx) {
                val st = computeWindowStats(candles, i, safeWindow, annualFactor, continuous)
                series.add(
                    MultiEstimatorVolPoint(
                        timestampMillis = candles[i].timestamp.toEpochMilli(),
                        yzRv = st.yzRv,
                        gkRv = st.gkRv,
                        parkinsonRv = st.parkinsonRv,
                        overnightRv = st.overnightRv,
                        intradayRv = st.intradayRv,
                        gapSharePct = st.gapSharePct,
                        chopSharePct = st.chopSharePct
                    )
                )
            }
        }

        val coneBuckets = computeRvConeBuckets(candles, annualFactor, continuous)

        val rvAccel = (yz5.yzRv / max(yz20.yzRv, MIN_RV_FLOOR)).coerceIn(0.3, 3.0)
        val rawJumpRatio = if (continuous) 1.0 else (yz20.yzRv / max(yz20.gkRv, MIN_RV_FLOOR)).coerceIn(0.5, 3.0)

        val driverLabel = when {
            segment == MarketSegment.CRYPTO -> "24/7 Continuous"
            segment == MarketSegment.FOREX -> "24/5 FX Continuous"
            yz20.gapSharePct >= 40.0 -> "Gap Driven"
            rawJumpRatio >= 1.25 -> "Jump / Event Risk"
            yz20.chopSharePct >= 75.0 -> "Intraday Chop"
            else -> "Balanced"
        }

        return MultiEstimatorVolSnapshot(
            symbol = symbol,
            segment = segment,
            isContinuousMarket = continuous,
            yzRv = yz20.yzRv,
            yz5dRv = yz5.yzRv,
            gkRv = yz20.gkRv,
            parkinsonRv = yz20.parkinsonRv,
            overnightRv = yz20.overnightRv,
            intradayRv = yz20.intradayRv,
            rvAccelRatio = rvAccel,
            jumpRatio = rawJumpRatio,
            gapSharePct = yz20.gapSharePct,
            chopSharePct = yz20.chopSharePct,
            rvDriverLabel = driverLabel,
            coneBuckets = coneBuckets,
            latestSeries = series,
            pricingModelNote = note
        )
    }

    fun evaluateSymbolForScanner(
        symbol: String,
        segment: MarketSegment,
        timeframe: Timeframe,
        candles: List<Candle>,
        optionChain: OptionChainSnapshot? = null,
        config: VrpSignalFilterConfig = VrpSignalFilterConfig.DEFAULT,
        lotSize: Int = 1,
        nowMillis: Long = System.currentTimeMillis()
    ): VrpScanRow {
        val cleanCfg = config.sanitized()
        val vol = computeMultiEstimator(symbol, segment, timeframe, candles, window = 20)
        val spot = optionChain?.spotPrice?.toDouble()?.takeIf { it > 0.0 }
            ?: candles.lastOrNull()?.close?.takeIf { it > 0.0 }
            ?: 0.0

        val liveIv = optionChain?.atmIvPercent?.takeIf { it.isFinite() && it > 0.5 && it < 300.0 }
        val hasLiveIv = liveIv != null
        val vrpYz = liveIv?.let { it - vol.yzRv }
        val vrpGk = liveIv?.let { it - vol.gkRv }

        val closes = candles.map { it.close }
        val ema20 = TechnicalIndicators.ema(closes, min(20, max(5, closes.size / 2))).lastOrNull() ?: spot
        val ret5d = if (candles.size >= 6 && candles[candles.size - 6].close > 0.0) {
            ((candles.last().close - candles[candles.size - 6].close) / candles[candles.size - 6].close) * 100.0
        } else {
            0.0
        }
        val trend = if (spot >= ema20 && ret5d >= -0.25) "BULLISH" else if (spot < ema20 && ret5d <= 0.25) "BEARISH" else "NEUTRAL"

        val dteDays = optionChain?.expiry?.let { parseDteDays(it, nowMillis) }
        val dteWarning = when {
            dteDays == null -> null
            segment == MarketSegment.MCX && dteDays <= 4 -> "Tender/Roll Risk: ${dteDays}d to expiry"
            (segment == MarketSegment.NSE || segment == MarketSegment.BSE) && dteDays <= 4 -> "Gamma/Roll Guard: ${dteDays}d DTE"
            else -> null
        }

        val highGap = !vol.isContinuousMarket && (vol.jumpRatio >= cleanCfg.maxJumpRatio || vol.gapSharePct >= 35.0)
        val (regimeTag, structure, confDelta, actionLabel) = classifyRegime(
            segment = segment,
            isContinuous = vol.isContinuousMarket,
            hasLiveIv = hasLiveIv,
            vrpYz = vrpYz,
            rvAccel = vol.rvAccelRatio,
            jumpRatio = vol.jumpRatio,
            highGap = highGap,
            trend = trend,
            cfg = cleanCfg
        )

        val condorSummary = if (optionChain != null && optionChain.rows.isNotEmpty() && isSellerTag(regimeTag)) {
            buildCondorSummary(optionChain, spot)
        } else {
            null
        }
        val buyerSummary = if (optionChain != null && optionChain.rows.isNotEmpty() && isBuyerTag(regimeTag)) {
            buildBuyerTradeSummary(optionChain, isBullish = trend != "BEARISH")
        } else {
            null
        }

        return VrpScanRow(
            symbol = symbol,
            segment = segment,
            spotPrice = spot,
            liveAtmIvPercent = liveIv,
            hasLiveIv = hasLiveIv,
            vrpYz = vrpYz,
            vrpGk = vrpGk,
            vol = vol,
            regimeTag = regimeTag,
            recommendedStructure = structure,
            confidenceAdjustment = confDelta,
            suggestedActionLabel = actionLabel,
            trendDirection = trend,
            ret5dPercent = ret5d,
            dteWarning = dteWarning,
            expiryLabel = optionChain?.expiry,
            lotSize = lotSize.coerceAtLeast(1),
            condorSummary = condorSummary,
            buyerTradeSummary = buyerSummary
        )
    }

    fun evaluateSignalBadge(
        directionIsLong: Boolean,
        segment: MarketSegment,
        candles: List<Candle>,
        liveAtmIvPercent: Double? = null,
        timeframe: Timeframe = Timeframe.M5,
        config: VrpSignalFilterConfig = VrpSignalFilterConfig.DEFAULT
    ): VrpSignalBadge {
        val cleanCfg = config.sanitized()
        if (candles.size < 8) {
            return VrpSignalBadge(
                shortLabel = "RV --",
                detailNote = "Insufficient bars for YZ/GK volatility estimate.",
                structureHint = "Standard directional",
                confidenceDelta = 0,
                isFavorable = true,
                isGapWarning = false,
                passesFilter = true
            )
        }

        val vol = computeMultiEstimator(
            symbol = "",
            segment = segment,
            timeframe = timeframe,
            candles = candles,
            window = min(20, candles.size - 1),
            maxSeriesPoints = 10
        )
        val vrpYz = liveAtmIvPercent?.takeIf { it.isFinite() && it > 0.5 }?.let { it - vol.yzRv }
        val isGapWarn = !vol.isContinuousMarket && (vol.jumpRatio >= cleanCfg.maxJumpRatio || vol.gapSharePct >= 38.0)
        val rvExpanding = vol.rvAccelRatio >= cleanCfg.minRvAccelRatio
        val sideWord = if (directionIsLong) "CE/Long" else "PE/Short"

        return when {
            isGapWarn -> {
                val passes = !cleanCfg.enabled || !cleanCfg.blockHighGapOvernight
                VrpSignalBadge(
                    shortLabel = "Gap ${fmt2(vol.jumpRatio)}x · Intraday",
                    detailNote = "Overnight jumps drive ${fmt1(vol.gapSharePct)}% of YZ RV. Avoid naked overnight carry.",
                    structureHint = "Intraday only / defined-risk spread",
                    confidenceDelta = -8,
                    isFavorable = false,
                    isGapWarning = true,
                    passesFilter = passes
                )
            }
            vrpYz != null && vrpYz <= cleanCfg.maxBuyerVrp && rvExpanding -> {
                VrpSignalBadge(
                    shortLabel = "VRP ${signedPct(vrpYz)} · Accel ${fmt2(vol.rvAccelRatio)}x",
                    detailNote = "Cheap IV vs Yang-Zhang RV with accelerating 5/20 RV — favors $sideWord breakout.",
                    structureHint = "ATM $sideWord or Debit Spread",
                    confidenceDelta = 8,
                    isFavorable = true,
                    isGapWarning = false,
                    passesFilter = true
                )
            }
            vrpYz != null && vrpYz >= cleanCfg.minSellerVrp && !rvExpanding -> {
                VrpSignalBadge(
                    shortLabel = "VRP ${signedPct(vrpYz)} · Spread",
                    detailNote = "Rich IV over realized volatility with calm jumps (YZ/GK ${fmt2(vol.jumpRatio)}x).",
                    structureHint = if (directionIsLong) "Bull Put Spread" else "Bear Call Spread",
                    confidenceDelta = 4,
                    isFavorable = true,
                    isGapWarning = false,
                    passesFilter = true
                )
            }
            vrpYz != null && vrpYz >= cleanCfg.minSellerVrp && rvExpanding -> {
                VrpSignalBadge(
                    shortLabel = "VRP ${signedPct(vrpYz)} · Elevated",
                    detailNote = "IV is rich but RV is expanding (${fmt2(vol.rvAccelRatio)}x). Avoid naked option buying.",
                    structureHint = "Debit/Credit Spread over naked buy",
                    confidenceDelta = -4,
                    isFavorable = false,
                    isGapWarning = false,
                    passesFilter = !cleanCfg.enabled
                )
            }
            rvExpanding -> {
                VrpSignalBadge(
                    shortLabel = "RV ${fmt2(vol.rvAccelRatio)}x ↑",
                    detailNote = "5-bar YZ RV accelerating over 20-bar baseline (GK ${fmt1(vol.gkRv)}%).",
                    structureHint = if (vol.isContinuousMarket) "Momentum $sideWord (24/7 RV)" else "Momentum $sideWord",
                    confidenceDelta = 6,
                    isFavorable = true,
                    isGapWarning = false,
                    passesFilter = true
                )
            }
            else -> {
                val label = if (vrpYz != null) {
                    "VRP ${signedPct(vrpYz)}"
                } else {
                    "GK ${fmt1(vol.gkRv)}%"
                }
                VrpSignalBadge(
                    shortLabel = label,
                    detailNote = "Neutral volatility regime (YZ/GK ${fmt2(vol.jumpRatio)}x, Accel ${fmt2(vol.rvAccelRatio)}x).",
                    structureHint = "Standard risk-sized $sideWord",
                    confidenceDelta = 0,
                    isFavorable = true,
                    isGapWarning = false,
                    passesFilter = true
                )
            }
        }
    }

    private data class RegimeClassification(
        val tag: VrpRegimeTag,
        val structure: String,
        val confDelta: Int,
        val actionLabel: String
    )

    private fun classifyRegime(
        segment: MarketSegment,
        isContinuous: Boolean,
        hasLiveIv: Boolean,
        vrpYz: Double?,
        rvAccel: Double,
        jumpRatio: Double,
        highGap: Boolean,
        trend: String,
        cfg: VrpSignalFilterConfig
    ): RegimeClassification {
        val dirHint = if (trend == "BEARISH") "Put / Short" else "Call / Long"
        val spreadHint = if (trend == "BEARISH") "Bear Call Spread" else "Bull Put Spread"

        if (hasLiveIv && vrpYz != null) {
            return when {
                vrpYz <= cfg.maxBuyerVrp && rvAccel >= cfg.minRvAccelRatio -> RegimeClassification(
                    tag = VrpRegimeTag.BUYER_BREAKOUT,
                    structure = "ATM $dirHint / Debit Spread",
                    confDelta = 10,
                    actionLabel = "BUY VOL"
                )
                vrpYz <= cfg.maxBuyerVrp -> RegimeClassification(
                    tag = VrpRegimeTag.BUYER_CHEAP_IV,
                    structure = "Debit Spread ($dirHint)",
                    confDelta = 5,
                    actionLabel = "BUY SPREAD"
                )
                vrpYz >= cfg.minSellerVrp && highGap -> RegimeClassification(
                    tag = VrpRegimeTag.SELLER_INTRADAY_GAP,
                    structure = "Intraday Only Short Strangle / $spreadHint",
                    confDelta = -4,
                    actionLabel = "INTRADAY"
                )
                vrpYz >= cfg.minSellerVrp && jumpRatio <= cfg.maxJumpRatio -> RegimeClassification(
                    tag = VrpRegimeTag.SELLER_POSITIONAL,
                    structure = "Positional 1-SD Iron Condor",
                    confDelta = 9,
                    actionLabel = "SELL IC"
                )
                vrpYz >= 0.75 && rvAccel <= 1.02 -> RegimeClassification(
                    tag = VrpRegimeTag.WIDE_IRON_CONDOR,
                    structure = "Wide 16Δ Iron Condor",
                    confDelta = 4,
                    actionLabel = "WIDE IC"
                )
                else -> RegimeClassification(
                    tag = VrpRegimeTag.NO_EDGE,
                    structure = "No Vol Edge — Follow Price Action",
                    confDelta = 0,
                    actionLabel = "WATCH"
                )
            }
        }

        // Continuous / No-IV fallback (Crypto, Forex, or offline option chains)
        return when {
            rvAccel >= max(1.12, cfg.minRvAccelRatio) -> RegimeClassification(
                tag = VrpRegimeTag.BUYER_BREAKOUT,
                structure = if (isContinuous) "Perp / Spot Momentum ($dirHint)" else "Momentum $dirHint (No Live IV)",
                confDelta = 7,
                actionLabel = "MOMENTUM"
            )
            rvAccel <= 0.85 -> RegimeClassification(
                tag = VrpRegimeTag.WIDE_IRON_CONDOR,
                structure = if (isContinuous) "Mean-Reversion / Range Grid" else "Range-Bound / Wait Breakout",
                confDelta = 2,
                actionLabel = "RANGE"
            )
            highGap -> RegimeClassification(
                tag = VrpRegimeTag.SELLER_INTRADAY_GAP,
                structure = "Gap-Heavy — Intraday Stops Tight",
                confDelta = -5,
                actionLabel = "CAUTION"
            )
            segment == MarketSegment.MCX -> RegimeClassification(
                tag = VrpRegimeTag.NO_EDGE,
                structure = "MCX RV Monitor (Open Chain for Black-76 IV)",
                confDelta = 0,
                actionLabel = "CHECK IV"
            )
            else -> RegimeClassification(
                tag = VrpRegimeTag.NO_EDGE,
                structure = "Neutral RV (${if (isContinuous) "GK/PK Mode" else "Fetch IV"})",
                confDelta = 0,
                actionLabel = "NEUTRAL"
            )
        }
    }

    private data class WindowStats(
        val yzRv: Double,
        val gkRv: Double,
        val parkinsonRv: Double,
        val overnightRv: Double,
        val intradayRv: Double,
        val gapSharePct: Double,
        val chopSharePct: Double
    )

    private fun computeWindowStats(
        candles: List<Candle>,
        endIdx: Int,
        window: Int,
        annualFactor: Double,
        isContinuous: Boolean
    ): WindowStats {
        val w = window.coerceAtLeast(2)
        val start = max(1, endIdx - w + 1)
        val count = (endIdx - start + 1).coerceAtLeast(1)

        var pkSum = 0.0
        var gkSum = 0.0
        var rsSum = 0.0

        val overnightReturns = DoubleArray(count)
        val openCloseReturns = DoubleArray(count)
        var validCount = 0

        for (i in start..endIdx) {
            val prevC = candles[i - 1].close
            val cur = candles[i]
            val o = cur.open
            val h = max(cur.high, max(o, cur.close))
            val l = min(cur.low, min(o, cur.close))
            val c = cur.close
            if (prevC <= 0.0 || o <= 0.0 || h <= 0.0 || l <= 0.0 || c <= 0.0) continue

            val lnHL = ln(h / l)
            val lnCO = ln(c / o)
            val lnHO = ln(h / o)
            val lnLO = ln(l / o)
            val lnHC = ln(h / c)
            val lnLC = ln(l / c)
            val lnOC = if (isContinuous) 0.0 else ln(o / prevC)

            pkSum += (lnHL * lnHL) / FOUR_LN2
            gkSum += (0.5 * lnHL * lnHL - TWO_LN2_MINUS_1 * lnCO * lnCO).coerceAtLeast(0.0)
            rsSum += (lnHC * lnHO + lnLC * lnLO).coerceAtLeast(0.0)

            overnightReturns[validCount] = lnOC
            openCloseReturns[validCount] = lnCO
            validCount++
        }

        if (validCount < 2) {
            return WindowStats(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 100.0)
        }

        val pkVar = (pkSum / validCount).coerceAtLeast(0.0)
        val gkVar = (gkSum / validCount).coerceAtLeast(0.0)
        val rsVar = (rsSum / validCount).coerceAtLeast(0.0)
        val oVar = if (isContinuous) 0.0 else sampleVariance(overnightReturns, validCount)
        val cVar = sampleVariance(openCloseReturns, validCount)

        // Yang-Zhang weighting coefficient k = 0.34 / (1.34 + (N + 1) / (N - 1))
        val k = 0.34 / (1.34 + (validCount + 1.0) / max(1.0, (validCount - 1.0)))
        val yzVar = if (isContinuous) {
            gkVar
        } else {
            (oVar + k * cVar + (1.0 - k) * rsVar).coerceAtLeast(0.0)
        }

        val pkRv = (sqrt(pkVar * annualFactor) * 100.0).coerceIn(0.0, 350.0)
        val gkRv = (sqrt(gkVar * annualFactor) * 100.0).coerceIn(0.0, 350.0)
        val yzRv = (sqrt(yzVar * annualFactor) * 100.0).coerceIn(0.0, 350.0)
        val onRv = (sqrt(oVar * annualFactor) * 100.0).coerceIn(0.0, 350.0)
        val idRv = (sqrt(cVar * annualFactor) * 100.0).coerceIn(0.0, 350.0)

        val totalVar = (oVar + max(cVar, rsVar * 0.5)).coerceAtLeast(1e-12)
        val gapShare = if (isContinuous) 0.0 else ((oVar / totalVar) * 100.0).coerceIn(0.0, 100.0)
        val chopShare = (100.0 - gapShare).coerceIn(0.0, 100.0)

        return WindowStats(
            yzRv = yzRv,
            gkRv = gkRv,
            parkinsonRv = pkRv,
            overnightRv = onRv,
            intradayRv = idRv,
            gapSharePct = gapShare,
            chopSharePct = chopShare
        )
    }

    private fun computeRvConeBuckets(
        candles: List<Candle>,
        annualFactor: Double,
        isContinuous: Boolean
    ): List<RvConeBucket> {
        val buckets = mutableListOf<RvConeBucket>()
        val n = candles.size
        for (w in CONE_WINDOWS) {
            if (n < w + 4) continue
            val step = max(1, (n - w) / 40)
            val samples = mutableListOf<Double>()
            var lastStats: WindowStats? = null
            var i = w
            while (i <= candles.lastIndex) {
                val st = computeWindowStats(candles, i, w, annualFactor, isContinuous)
                if (st.yzRv > 0.0) samples.add(st.yzRv)
                lastStats = st
                i += step
            }
            val finalStats = computeWindowStats(candles, candles.lastIndex, w, annualFactor, isContinuous)
            if (samples.isEmpty()) continue
            val sorted = samples.sorted()
            buckets.add(
                RvConeBucket(
                    windowBars = w,
                    minRv = sorted.first(),
                    p25Rv = percentile(sorted, 0.25),
                    medianRv = percentile(sorted, 0.50),
                    p75Rv = percentile(sorted, 0.75),
                    maxRv = sorted.last(),
                    currentYz = finalStats.yzRv,
                    currentGk = finalStats.gkRv,
                    currentPk = finalStats.parkinsonRv
                )
            )
            @Suppress("UNUSED_EXPRESSION")
            lastStats
        }
        return buckets
    }

    private fun sampleVariance(values: DoubleArray, count: Int): Double {
        if (count < 2) return 0.0
        var sum = 0.0
        for (i in 0 until count) sum += values[i]
        val mean = sum / count
        var sq = 0.0
        for (i in 0 until count) {
            val d = values[i] - mean
            sq += d * d
        }
        return (sq / (count - 1)).coerceAtLeast(0.0)
    }

    private fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val idx = ((sorted.size - 1) * p).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    private fun isSellerTag(tag: VrpRegimeTag): Boolean =
        tag == VrpRegimeTag.SELLER_POSITIONAL ||
            tag == VrpRegimeTag.SELLER_INTRADAY_GAP ||
            tag == VrpRegimeTag.WIDE_IRON_CONDOR

    private fun isBuyerTag(tag: VrpRegimeTag): Boolean =
        tag == VrpRegimeTag.BUYER_BREAKOUT || tag == VrpRegimeTag.BUYER_CHEAP_IV

    private fun buildCondorSummary(chain: OptionChainSnapshot, spot: Double): String? {
        val calls = chain.rows.mapNotNull { it.call }.filter { it.strikePrice.toDouble() > spot }
        val puts = chain.rows.mapNotNull { it.put }.filter { it.strikePrice.toDouble() < spot }
        if (calls.size < 2 || puts.size < 2) return null

        val shortCall = calls.minByOrNull { abs((it.greeks?.delta ?: 0.5) - 0.16) } ?: return null
        val shortPut = puts.minByOrNull { abs(abs(it.greeks?.delta ?: -0.5) - 0.16) } ?: return null
        val longCall = calls.firstOrNull { it.strikePrice > shortCall.strikePrice } ?: calls.last()
        val longPut = puts.lastOrNull { it.strikePrice < shortPut.strikePrice } ?: puts.first()

        val credit = (shortCall.ltp.toDouble() + shortPut.ltp.toDouble()) -
            (longCall.ltp.toDouble() + longPut.ltp.toDouble())
        val sc = formatStrike(shortCall)
        val sp = formatStrike(shortPut)
        val lc = formatStrike(longCall)
        val lp = formatStrike(longPut)
        val creditText = if (credit > 0.0) " · Cr ${fmt1(credit)}" else ""
        return "IC: -$sp/+$lp PE · -$sc/+$lc CE$creditText"
    }

    private fun buildBuyerTradeSummary(chain: OptionChainSnapshot, isBullish: Boolean): String? {
        val legs = if (isBullish) {
            chain.rows.mapNotNull { it.call }
        } else {
            chain.rows.mapNotNull { it.put }
        }
        if (legs.isEmpty()) return null
        val atm = legs.minByOrNull { abs(abs(it.greeks?.delta ?: 0.5) - 0.50) } ?: return null
        val hedge = if (isBullish) {
            legs.filter { it.strikePrice > atm.strikePrice }
                .minByOrNull { abs(abs(it.greeks?.delta ?: 0.25) - 0.25) }
        } else {
            legs.filter { it.strikePrice < atm.strikePrice }
                .minByOrNull { abs(abs(it.greeks?.delta ?: 0.25) - 0.25) }
        }
        val optType = if (isBullish) "CE" else "PE"
        return if (hedge != null && hedge.strikePrice != atm.strikePrice) {
            val debit = (atm.ltp.toDouble() - hedge.ltp.toDouble()).coerceAtLeast(0.0)
            "Spread: +${formatStrike(atm)}/-${formatStrike(hedge)} $optType · Dr ${fmt1(debit)}"
        } else {
            "ATM Long: ${formatStrike(atm)} $optType @ ${fmt1(atm.ltp.toDouble())}"
        }
    }

    private fun formatStrike(leg: OptionLegQuote): String {
        val v = leg.strikePrice.toDouble()
        return if (abs(v - v.toInt()) < 0.01) v.toInt().toString() else String.format(Locale.US, "%.1f", v)
    }

    private fun parseDteDays(expiry: String, nowMillis: Long): Int? {
        val formats = listOf("ddMMMyyyy", "dd-MMM-yyyy", "yyyy-MM-dd", "dd MMM yyyy")
        for (pattern in formats) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("Asia/Kolkata")
                    isLenient = true
                }.parse(expiry.trim())
            }.getOrNull()
            if (parsed != null) {
                val diffMs = parsed.time - nowMillis
                return ((diffMs / 86_400_000L).toInt()).coerceAtLeast(0)
            }
        }
        return null
    }

    private fun signedPct(v: Double): String =
        if (v >= 0.0) "+${fmt1(v)}%" else "${fmt1(v)}%"

    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
