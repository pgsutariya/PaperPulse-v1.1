package com.example.domain.analysis

import com.example.domain.engine.MarketClock
import com.example.domain.model.MarketSegment
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

@Serializable
data class BreadthFilterConfig(
    val enabled: Boolean = false,
    val thresholdPct: Double = 0.50,
    val requireBig10Conviction: Boolean = false,
    val blockTrapDivergence: Boolean = true,
    val alertsEnabled: Boolean = true,
    val suppressOpeningNoise: Boolean = true,
    val mcxDutyFactor: Double = 1.06,
    val cooldownMinutes: Int = 30
) {
    fun sanitized(): BreadthFilterConfig = copy(
        thresholdPct = thresholdPct.coerceIn(0.20, 1.50),
        mcxDutyFactor = mcxDutyFactor.coerceIn(1.00, 1.20),
        cooldownMinutes = cooldownMinutes.coerceIn(5, 120)
    )

    companion object {
        val DEFAULT = BreadthFilterConfig()
    }
}

enum class AlignmentDirection(val label: String) {
    BULLISH("BULLISH"),
    BEARISH("BEARISH"),
    MIXED("MIXED"),
    NEUTRAL("NEUTRAL")
}

enum class IndexRadarMode(val label: String) {
    BIG3_BIG10("Big 3 + Big 10"),
    BIG2_BIG5_BANKS("Big 2 / Big 5 Banks"),
    FIN_BIG5("Fin Big 5 + NBFC"),
    EQUAL_WEIGHT_BREADTH("Equal-Weight Breadth")
}

enum class TrackedIndianIndex(
    val symbol: String,
    val displayName: String,
    val mode: IndexRadarMode,
    val fallbackSpot: Double
) {
    NIFTY("NIFTY", "NIFTY 50", IndexRadarMode.BIG3_BIG10, 24150.0),
    SENSEX("SENSEX", "BSE SENSEX", IndexRadarMode.BIG3_BIG10, 79840.0),
    BANKNIFTY("BANKNIFTY", "BANK NIFTY", IndexRadarMode.BIG2_BIG5_BANKS, 51890.0),
    FINNIFTY("FINNIFTY", "FIN NIFTY", IndexRadarMode.FIN_BIG5, 23620.0),
    BANKEX("BANKEX", "BSE BANKEX", IndexRadarMode.BIG2_BIG5_BANKS, 58420.0),
    MIDCPNIFTY("MIDCPNIFTY", "MIDCAP SELECT", IndexRadarMode.EQUAL_WEIGHT_BREADTH, 12480.0),
    NIFTYNXT50("NIFTYNXT50", "NIFTY NEXT 50", IndexRadarMode.EQUAL_WEIGHT_BREADTH, 68250.0)
}

data class ConstituentQuoteInput(
    val symbol: String,
    val ltp: Double,
    val prevClose: Double,
    val dayOpen: Double? = null,
    val isLive: Boolean = false
) {
    val pctVsPrevClose: Double
        get() = if (prevClose > 0.0) ((ltp - prevClose) / prevClose) * 100.0 else 0.0

    val pctVsDayOpen: Double?
        get() = dayOpen?.takeIf { it > 0.0 }?.let { ((ltp - it) / it) * 100.0 }

    val isGapOpenIllusion: Boolean
        get() {
            val intra = pctVsDayOpen ?: return false
            return (pctVsPrevClose >= 0.45 && intra <= -0.15) ||
                (pctVsPrevClose <= -0.45 && intra >= 0.15)
        }
}

data class ConstituentContribution(
    val symbol: String,
    val weightPercent: Double,
    val ltp: Double,
    val pctChange: Double,
    val intradayPctChange: Double?,
    val indexPoints: Double,
    val isHeavyweight: Boolean,
    val isLive: Boolean,
    val gapIllusion: Boolean
)

data class BasketAlignmentSummary(
    val label: String,
    val alignedBullish: Int,
    val alignedBearish: Int,
    val totalCount: Int,
    val netPoints: Double,
    val avgPct: Double,
    val direction: AlignmentDirection,
    val summaryText: String
)

data class IndexBreadthSnapshot(
    val index: TrackedIndianIndex,
    val spotPrice: Double,
    val thresholdPct: Double,
    val weightedBreadthPct: Double,       // 0..100 (% of index weight advancing)
    val equalWeightBreadthPct: Double,    // 0..100 (% of tracked stocks advancing)
    val netPointsContribution: Double,
    val top5ConcentrationPct: Double,     // Share of abs point movement driven by top 5 stocks
    val advancingCount: Int,
    val decliningCount: Int,
    val trackedCount: Int,
    val liveCount: Int,
    val primaryGroup: BasketAlignmentSummary,   // Big 3 or Big 2 or Equal-Weight
    val secondaryGroup: BasketAlignmentSummary?, // Big 10 or Big 5 or Pvt/PSU
    val spreadMetricLabel: String? = null,       // e.g. "Pvt - PSU Spread" or "Rest-of-Index"
    val spreadMetricValue: Double? = null,
    val overallDirection: AlignmentDirection,
    val regimeHeadline: String,
    val isTrapDivergence: Boolean,
    val isOpeningNoiseWindow: Boolean,
    val gapIllusionCount: Int,
    val contributors: List<ConstituentContribution>
)

data class CryptoBreadthSnapshot(
    val btcPct: Double?,
    val ethPct: Double?,
    val solPct: Double?,
    val btcPerpBasisBps: Double?,
    val ethPerpBasisBps: Double?,
    val altBreadthPct: Double,
    val alignedCount: Int,
    val direction: AlignmentDirection,
    val regimeLabel: String,
    val warningNote: String?
)

data class CurrencyStrengthRow(
    val code: String,
    val strengthPct: Double, // Positive = stronger vs basket
    val pairCount: Int
)

data class ForexUsdBasketSnapshot(
    val usdIndexChangePct: Double,
    val alignedUsdPairs: Int,
    val totalPairs: Int,
    val direction: AlignmentDirection,
    val sessionLabel: String,
    val isHighConvictionSession: Boolean,
    val regimeLabel: String,
    val pairBreakdown: List<Pair<String, Double>>, // pair -> USD-normalized % move
    val currencyRankings: List<CurrencyStrengthRow>
)

data class McxDriverRow(
    val label: String,
    val symbol: String,
    val price: Double,
    val changePct: Double,
    val role: String,
    val isLive: Boolean
)

data class McxMacroRadarSnapshot(
    val goldParityFairValueInr: Double?,
    val mcxGoldLtp: Double?,
    val goldParityPremiumPct: Double?,
    val dutyFactor: Double,
    val bullionBias: AlignmentDirection,
    val energyBias: AlignmentDirection,
    val metalsBias: AlignmentDirection,
    val usdInrPct: Double?,
    val headline: String,
    val drivers: List<McxDriverRow>
)

data class BreadthRadarBundle(
    val indexSnapshots: Map<TrackedIndianIndex, IndexBreadthSnapshot> = emptyMap(),
    val crypto: CryptoBreadthSnapshot? = null,
    val forex: ForexUsdBasketSnapshot? = null,
    val mcx: McxMacroRadarSnapshot? = null,
    val updatedAtMillis: Long = 0L
)

data class AlignmentAlertState(
    val lastDirections: Map<String, AlignmentDirection> = emptyMap(),
    val lastAlertTimestamps: Map<String, Long> = emptyMap()
)

data class AlignmentAlertEvent(
    val key: String,
    val title: String,
    val body: String,
    val direction: AlignmentDirection
)

data class BreadthConfluenceBadge(
    val shortLabel: String,
    val detailNote: String,
    val confidenceDelta: Int,
    val isTrapWarning: Boolean,
    val passesFilter: Boolean
)

/**
 * Pure-Kotlin Multi-Asset Breadth, Weight-Contribution & Macro Driver Alignment Engine.
 * Covers:
 * - Indian Equity Indices (NIFTY, SENSEX, BANKNIFTY, FINNIFTY, BANKEX, MIDCPNIFTY, NIFTYNXT50)
 * - Crypto Big 3 (BTC/ETH/SOL) + Altcoin Rotation + Perp Basis
 * - Forex Synthetic USD Strength Basket (DXY weights) + Currency Strength Meter + IST Session Gate
 * - MCX Macro Driver Alignment (XAUUSD, USDINR, DXY, WTI/Brent, NatGas, Copper) + Gold Import Parity
 */
object IndexBreadthAlignmentEngine {

    // Approximate free-float market-cap weights (semi-annual rebalance baseline; normalized to 100%)
    private val NIFTY50_WEIGHTS: Map<String, Double> = linkedMapOf(
        "HDFCBANK" to 12.10, "ICICIBANK" to 8.45, "RELIANCE" to 8.20, "INFY" to 6.05,
        "BHARTIARTL" to 4.15, "LT" to 3.95, "TCS" to 3.90, "ITC" to 3.85,
        "SBIN" to 3.20, "AXISBANK" to 3.05, "KOTAKBANK" to 2.75, "M&M" to 2.40,
        "BAJFINANCE" to 2.05, "HINDUNILVR" to 2.00, "SUNPHARMA" to 1.85, "NTPC" to 1.75,
        "MARUTI" to 1.65, "HCLTECH" to 1.65, "TATAMOTORS" to 1.50, "TITAN" to 1.45,
        "POWERGRID" to 1.35, "ULTRACEMCO" to 1.30, "ONGC" to 1.15, "ADANIPORTS" to 1.10,
        "COALINDIA" to 1.05, "BEL" to 1.00, "TATASTEEL" to 0.95, "BAJAJFINSV" to 0.95,
        "TRENT" to 0.95, "JSWSTEEL" to 0.90, "BAJAJ-AUTO" to 0.90, "HINDALCO" to 0.85,
        "TECHM" to 0.85, "GRASIM" to 0.80, "ASIANPAINT" to 0.80, "CIPLA" to 0.75,
        "DRREDDY" to 0.70, "EICHERMOT" to 0.65, "INDIGO" to 0.65, "APOLLOHOSP" to 0.65,
        "NESTLEIND" to 0.65, "SBILIFE" to 0.60, "HDFCLIFE" to 0.60, "ADANIENT" to 0.60,
        "SHRIRAMFIN" to 0.55, "TATACONSUM" to 0.55, "JIOFIN" to 0.55, "MAXHEALTH" to 0.45,
        "HAL" to 0.40, "BSE" to 0.35
    )

    private val SENSEX_WEIGHTS: Map<String, Double> = linkedMapOf(
        "HDFCBANK" to 14.30, "ICICIBANK" to 10.10, "RELIANCE" to 9.85, "INFY" to 7.20,
        "BHARTIARTL" to 4.95, "LT" to 4.80, "TCS" to 4.70, "ITC" to 4.60,
        "SBIN" to 3.85, "AXISBANK" to 3.65, "KOTAKBANK" to 3.30, "M&M" to 2.85,
        "BAJFINANCE" to 2.45, "HINDUNILVR" to 2.35, "SUNPHARMA" to 2.20, "NTPC" to 2.10,
        "MARUTI" to 1.95, "HCLTECH" to 1.95, "TATAMOTORS" to 1.80, "TITAN" to 1.70,
        "POWERGRID" to 1.60, "ULTRACEMCO" to 1.55, "BAJAJFINSV" to 1.15, "TATASTEEL" to 1.15,
        "ASIANPAINT" to 1.00, "TECHM" to 1.00, "ADANIPORTS" to 0.90, "NESTLEIND" to 0.80,
        "INDUSINDBK" to 0.70, "JSWSTEEL" to 0.70
    )

    private val BANKNIFTY_WEIGHTS: Map<String, Double> = linkedMapOf(
        "HDFCBANK" to 28.50, "ICICIBANK" to 24.00, "SBIN" to 10.40, "KOTAKBANK" to 10.00,
        "AXISBANK" to 9.80, "INDUSINDBK" to 5.40, "BANKBARODA" to 2.80, "FEDERALBNK" to 2.20,
        "PNB" to 2.10, "AUBANK" to 2.00, "IDFCFIRSTB" to 1.70, "BANDHANBNK" to 1.10
    )

    private val FINNIFTY_WEIGHTS: Map<String, Double> = linkedMapOf(
        "HDFCBANK" to 31.20, "ICICIBANK" to 21.80, "BAJFINANCE" to 8.40, "SBIN" to 7.80,
        "KOTAKBANK" to 7.20, "AXISBANK" to 6.50, "BAJAJFINSV" to 3.40, "JIOFIN" to 2.80,
        "SHRIRAMFIN" to 2.50, "SBILIFE" to 2.40, "HDFCLIFE" to 2.20, "CHOLAFIN" to 1.80,
        "RECLTD" to 1.10, "PFC" to 0.90
    )

    private val BANKEX_WEIGHTS: Map<String, Double> = linkedMapOf(
        "HDFCBANK" to 29.80, "ICICIBANK" to 24.40, "SBIN" to 11.20, "AXISBANK" to 10.60,
        "KOTAKBANK" to 9.80, "INDUSINDBK" to 4.80, "BANKBARODA" to 3.20, "FEDERALBNK" to 2.40,
        "YESBANK" to 2.10, "CANBK" to 1.70
    )

    private val MIDCP_SYMBOLS = listOf(
        "HAL", "BEL", "DIXON", "TRENT", "INDIGO", "MAXHEALTH", "SHRIRAMFIN",
        "VOLTAS", "PERSISTENT", "COFORGE", "POLYCAB", "PIIND", "CUMMINSIND", "AUBANK",
        "FEDERALBNK", "LUPIN", "AUROPHARMA", "MUTHOOTFIN", "SRF", "BHARATFORG"
    )

    private val NEXT50_SYMBOLS = listOf(
        "HAL", "BEL", "TRENT", "INDIGO", "BAJAJHLDNG", "DLF", "DMART", "GODREJCP",
        "HAVELLS", "ICICIGI", "IRFC", "IOC", "JINDALSTEL", "PIDILITIND", "PNB",
        "RECLTD", "PFC", "SIEMENS", "TVSMOTOR", "VEDL", "ZOMATO", "CHOLAFIN",
        "BANKBARODA", "GAIL", "AMBUJACEM"
    )

    private val NIFTY_BIG3 = listOf("HDFCBANK", "ICICIBANK", "RELIANCE")
    private val NIFTY_BIG10 = listOf(
        "HDFCBANK", "ICICIBANK", "RELIANCE", "INFY", "BHARTIARTL",
        "LT", "TCS", "ITC", "SBIN", "AXISBANK"
    )
    private val BANK_BIG2 = listOf("HDFCBANK", "ICICIBANK")
    private val BANK_BIG5 = listOf("HDFCBANK", "ICICIBANK", "SBIN", "KOTAKBANK", "AXISBANK")
    private val FIN_BIG5 = listOf("HDFCBANK", "ICICIBANK", "BAJFINANCE", "SBIN", "AXISBANK")
    private val PSU_BANKS = setOf("SBIN", "BANKBARODA", "PNB", "CANBK")
    private val PRIVATE_BANKS = setOf("HDFCBANK", "ICICIBANK", "KOTAKBANK", "AXISBANK", "INDUSINDBK")

    // DXY-calibrated synthetic USD strength weights (normalized to 1.0)
    private data class FxWeightSpec(val pair: String, val weight: Double, val usdSign: Double, val quoteCcy: String)
    private val FX_USD_SPECS = listOf(
        FxWeightSpec("EURUSD", 0.576, usdSign = -1.0, quoteCcy = "EUR"),
        FxWeightSpec("USDJPY", 0.136, usdSign = +1.0, quoteCcy = "JPY"),
        FxWeightSpec("GBPUSD", 0.119, usdSign = -1.0, quoteCcy = "GBP"),
        FxWeightSpec("USDCAD", 0.091, usdSign = +1.0, quoteCcy = "CAD"),
        FxWeightSpec("AUDUSD", 0.042, usdSign = -1.0, quoteCcy = "AUD"),
        FxWeightSpec("USDCHF", 0.036, usdSign = +1.0, quoteCcy = "CHF")
    )

    fun isOpeningNoiseWindow(nowMillis: Long): Boolean {
        val istTime = Instant.ofEpochMilli(nowMillis).atZone(MarketClock.IST_ZONE).toLocalTime()
        return !istTime.isBefore(LocalTime.of(9, 15)) && istTime.isBefore(LocalTime.of(9, 20))
    }

    fun evaluateIndexBreadth(
        index: TrackedIndianIndex,
        spotPrice: Double,
        quotesBySymbol: Map<String, ConstituentQuoteInput>,
        config: BreadthFilterConfig = BreadthFilterConfig.DEFAULT,
        nowMillis: Long = System.currentTimeMillis()
    ): IndexBreadthSnapshot {
        val cleanCfg = config.sanitized()
        val rawWeights = when (index) {
            TrackedIndianIndex.NIFTY -> NIFTY50_WEIGHTS
            TrackedIndianIndex.SENSEX -> SENSEX_WEIGHTS
            TrackedIndianIndex.BANKNIFTY -> BANKNIFTY_WEIGHTS
            TrackedIndianIndex.FINNIFTY -> FINNIFTY_WEIGHTS
            TrackedIndianIndex.BANKEX -> BANKEX_WEIGHTS
            TrackedIndianIndex.MIDCPNIFTY -> MIDCP_SYMBOLS.associateWith { 100.0 / MIDCP_SYMBOLS.size }
            TrackedIndianIndex.NIFTYNXT50 -> NEXT50_SYMBOLS.associateWith { 100.0 / NEXT50_SYMBOLS.size }
        }
        val effectiveSpot = spotPrice.takeIf { it > 0.0 } ?: index.fallbackSpot
        val threshold = cleanCfg.thresholdPct

        val heavySet = when (index.mode) {
            IndexRadarMode.BIG3_BIG10 -> NIFTY_BIG3.toSet()
            IndexRadarMode.BIG2_BIG5_BANKS -> BANK_BIG2.toSet()
            IndexRadarMode.FIN_BIG5 -> FIN_BIG5.toSet()
            IndexRadarMode.EQUAL_WEIGHT_BREADTH -> emptySet()
        }

        val contributions = mutableListOf<ConstituentContribution>()
        var availableWeightSum = 0.0
        var advWeight = 0.0
        var advCount = 0
        var decCount = 0
        var liveCount = 0
        var gapIllusionCount = 0

        for ((sym, w) in rawWeights) {
            val q = quotesBySymbol[sym.uppercase(Locale.US)] ?: continue
            if (q.ltp <= 0.0 || q.prevClose <= 0.0) continue
            availableWeightSum += w
            val pct = q.pctVsPrevClose
            val pts = effectiveSpot * (w / 100.0) * (pct / 100.0)
            if (pct > 0.0) {
                advWeight += w
                advCount++
            } else if (pct < 0.0) {
                decCount++
            }
            if (q.isLive) liveCount++
            val gapIllusion = q.isGapOpenIllusion
            if (gapIllusion) gapIllusionCount++
            contributions.add(
                ConstituentContribution(
                    symbol = sym,
                    weightPercent = w,
                    ltp = q.ltp,
                    pctChange = pct,
                    intradayPctChange = q.pctVsDayOpen,
                    indexPoints = pts,
                    isHeavyweight = sym in heavySet,
                    isLive = q.isLive,
                    gapIllusion = gapIllusion
                )
            )
        }

        val sorted = contributions.sortedByDescending { abs(it.indexPoints) }
        val totalPts = contributions.sumOf { it.indexPoints }
        val totalAbsPts = contributions.sumOf { abs(it.indexPoints) }.coerceAtLeast(1e-6)
        val top5AbsPts = sorted.take(5).sumOf { abs(it.indexPoints) }
        val top5Share = ((top5AbsPts / totalAbsPts) * 100.0).coerceIn(0.0, 100.0)

        val wBreadth = if (availableWeightSum > 0.0) ((advWeight / availableWeightSum) * 100.0).coerceIn(0.0, 100.0) else 50.0
        val eqBreadth = if (contributions.isNotEmpty()) ((advCount.toDouble() / contributions.size) * 100.0).coerceIn(0.0, 100.0) else 50.0
        val bySym = contributions.associateBy { it.symbol }

        fun summarizeGroup(label: String, symbols: List<String>): BasketAlignmentSummary {
            val rows = symbols.mapNotNull { bySym[it] }
            val bull = rows.count { it.pctChange >= threshold }
            val bear = rows.count { it.pctChange <= -threshold }
            val pts = rows.sumOf { it.indexPoints }
            val avg = if (rows.isNotEmpty()) rows.map { it.pctChange }.average() else 0.0
            val dir = when {
                rows.isEmpty() -> AlignmentDirection.NEUTRAL
                bull == rows.size -> AlignmentDirection.BULLISH
                bear == rows.size -> AlignmentDirection.BEARISH
                bull >= ((rows.size * 0.7).toInt().coerceAtLeast(1)) && pts > 0.0 -> AlignmentDirection.BULLISH
                bear >= ((rows.size * 0.7).toInt().coerceAtLeast(1)) && pts < 0.0 -> AlignmentDirection.BEARISH
                bull > 0 && bear > 0 -> AlignmentDirection.MIXED
                else -> AlignmentDirection.NEUTRAL
            }
            val text = when {
                rows.isEmpty() -> "Waiting for constituent quotes"
                dir == AlignmentDirection.BULLISH -> "$bull/${rows.size} ≥ +${fmt2(threshold)}% (${signedPts(pts)})"
                dir == AlignmentDirection.BEARISH -> "$bear/${rows.size} ≤ -${fmt2(threshold)}% (${signedPts(pts)})"
                else -> "$bull↑ / $bear↓ of ${rows.size} (${signedPts(pts)})"
            }
            return BasketAlignmentSummary(label, bull, bear, rows.size, pts, avg, dir, text)
        }

        var spreadLabel: String? = null
        var spreadValue: Double? = null
        val primary: BasketAlignmentSummary
        val secondary: BasketAlignmentSummary?
        val isTrap: Boolean
        val overallDir: AlignmentDirection
        val headline: String

        when (index.mode) {
            IndexRadarMode.BIG3_BIG10 -> {
                primary = summarizeGroup("Big 3 Pulse", NIFTY_BIG3)
                secondary = summarizeGroup("Big 10 Conviction", NIFTY_BIG10)
                val restRows = contributions.filter { it.symbol !in NIFTY_BIG10 }
                    .ifEmpty { contributions.filter { it.symbol !in NIFTY_BIG3 } }
                val restAvg = if (restRows.isNotEmpty()) restRows.map { it.pctChange }.average() else 0.0
                spreadLabel = "Rest Avg %"
                spreadValue = restAvg
                val big3Bull = primary.direction == AlignmentDirection.BULLISH
                val big3Bear = primary.direction == AlignmentDirection.BEARISH
                isTrap = (big3Bull && (wBreadth < 45.0 || restAvg < -0.15)) ||
                    (big3Bear && (wBreadth > 55.0 || restAvg > 0.15))
                overallDir = when {
                    isTrap -> AlignmentDirection.MIXED
                    secondary.direction == AlignmentDirection.BULLISH && wBreadth >= 55.0 -> AlignmentDirection.BULLISH
                    secondary.direction == AlignmentDirection.BEARISH && wBreadth <= 45.0 -> AlignmentDirection.BEARISH
                    big3Bull && secondary.alignedBullish >= 6 -> AlignmentDirection.BULLISH
                    big3Bear && secondary.alignedBearish >= 6 -> AlignmentDirection.BEARISH
                    big3Bull || big3Bear -> primary.direction
                    else -> AlignmentDirection.NEUTRAL
                }
                headline = when {
                    isTrap -> "Narrow Trap: Big 3 diverges from broader basket"
                    secondary.direction == AlignmentDirection.BULLISH && wBreadth >= 65.0 -> "Broad Institutional Rally (Big 10 + Breadth)"
                    secondary.direction == AlignmentDirection.BEARISH && wBreadth <= 35.0 -> "Broad Institutional Selloff (Big 10 + Breadth)"
                    primary.direction == AlignmentDirection.BULLISH -> "Big 3 Bullish Alignment"
                    primary.direction == AlignmentDirection.BEARISH -> "Big 3 Bearish Alignment"
                    else -> "Balanced / Rotational Tape"
                }
            }
            IndexRadarMode.BIG2_BIG5_BANKS -> {
                primary = summarizeGroup("Bank Big 2 (HDFC+ICICI)", BANK_BIG2)
                secondary = summarizeGroup("Bank Big 5", BANK_BIG5)
                val pvtAvg = contributions.filter { it.symbol in PRIVATE_BANKS }.map { it.pctChange }.average().takeIf { !it.isNaN() } ?: 0.0
                val psuAvg = contributions.filter { it.symbol in PSU_BANKS }.map { it.pctChange }.average().takeIf { !it.isNaN() } ?: 0.0
                spreadLabel = "Pvt−PSU %"
                spreadValue = pvtAvg - psuAvg
                isTrap = (primary.direction == AlignmentDirection.BULLISH && psuAvg < -0.35) ||
                    (primary.direction == AlignmentDirection.BEARISH && psuAvg > 0.35)
                overallDir = when {
                    isTrap -> AlignmentDirection.MIXED
                    secondary.direction == AlignmentDirection.BULLISH -> AlignmentDirection.BULLISH
                    secondary.direction == AlignmentDirection.BEARISH -> AlignmentDirection.BEARISH
                    else -> primary.direction
                }
                headline = when {
                    isTrap -> "Private vs PSU Split — Caution on Bank Breakouts"
                    secondary.direction == AlignmentDirection.BULLISH -> "Bank Big 5 Aligned Bullish"
                    secondary.direction == AlignmentDirection.BEARISH -> "Bank Big 5 Aligned Bearish"
                    primary.direction == AlignmentDirection.BULLISH -> "HDFC + ICICI Leading Up"
                    primary.direction == AlignmentDirection.BEARISH -> "HDFC + ICICI Dragging Down"
                    else -> "Bank Basket Rotational"
                }
            }
            IndexRadarMode.FIN_BIG5 -> {
                primary = summarizeGroup("Fin Big 5", FIN_BIG5)
                secondary = summarizeGroup("NBFC / Ins", listOf("BAJFINANCE", "BAJAJFINSV", "JIOFIN", "SHRIRAMFIN", "SBILIFE", "HDFCLIFE"))
                isTrap = primary.direction != AlignmentDirection.NEUTRAL &&
                    primary.direction != AlignmentDirection.MIXED &&
                    secondary.direction != AlignmentDirection.NEUTRAL &&
                    primary.direction != secondary.direction
                overallDir = if (isTrap) AlignmentDirection.MIXED else primary.direction
                headline = when {
                    isTrap -> "Banks vs NBFC/Insurance Divergence"
                    overallDir == AlignmentDirection.BULLISH -> "Financials Broad Alignment Up"
                    overallDir == AlignmentDirection.BEARISH -> "Financials Broad Alignment Down"
                    else -> "Mixed Financial Flows"
                }
            }
            IndexRadarMode.EQUAL_WEIGHT_BREADTH -> {
                val thrustBull = contributions.count { it.pctChange >= threshold * 0.6 }
                val thrustBear = contributions.count { it.pctChange <= -threshold * 0.6 }
                val eqDir = when {
                    eqBreadth >= 68.0 -> AlignmentDirection.BULLISH
                    eqBreadth <= 32.0 -> AlignmentDirection.BEARISH
                    else -> AlignmentDirection.NEUTRAL
                }
                primary = BasketAlignmentSummary(
                    label = "Equal-Weight Thrust",
                    alignedBullish = thrustBull,
                    alignedBearish = thrustBear,
                    totalCount = contributions.size,
                    netPoints = totalPts,
                    avgPct = if (contributions.isNotEmpty()) contributions.map { it.pctChange }.average() else 0.0,
                    direction = eqDir,
                    summaryText = "$advCount↑ / $decCount↓ (${fmt1(eqBreadth)}% green)"
                )
                secondary = null
                isTrap = false
                overallDir = eqDir
                headline = when (eqDir) {
                    AlignmentDirection.BULLISH -> "Broad Midcap/Next50 Participation Up"
                    AlignmentDirection.BEARISH -> "Broad Midcap/Next50 Selling"
                    else -> "Dispersed Stock-Picker Tape (No Big 3)"
                }
            }
        }

        return IndexBreadthSnapshot(
            index = index,
            spotPrice = effectiveSpot,
            thresholdPct = threshold,
            weightedBreadthPct = wBreadth,
            equalWeightBreadthPct = eqBreadth,
            netPointsContribution = totalPts,
            top5ConcentrationPct = top5Share,
            advancingCount = advCount,
            decliningCount = decCount,
            trackedCount = contributions.size,
            liveCount = liveCount,
            primaryGroup = primary,
            secondaryGroup = secondary,
            spreadMetricLabel = spreadLabel,
            spreadMetricValue = spreadValue,
            overallDirection = overallDir,
            regimeHeadline = headline,
            isTrapDivergence = isTrap,
            isOpeningNoiseWindow = isOpeningNoiseWindow(nowMillis),
            gapIllusionCount = gapIllusionCount,
            contributors = sorted
        )
    }

    fun evaluateCryptoBreadth(
        btcSpot: ConstituentQuoteInput?,
        ethSpot: ConstituentQuoteInput?,
        solSpot: ConstituentQuoteInput?,
        btcPerpLtp: Double?,
        ethPerpLtp: Double?,
        altQuotes: List<ConstituentQuoteInput> = emptyList(),
        thresholdPct: Double = 0.75
    ): CryptoBreadthSnapshot {
        val btcPct = btcSpot?.pctVsPrevClose
        val ethPct = ethSpot?.pctVsPrevClose
        val solPct = solSpot?.pctVsPrevClose
        val big3 = listOfNotNull(btcPct, ethPct, solPct)

        val btcBasis = if (btcSpot != null && btcSpot.ltp > 0.0 && btcPerpLtp != null && btcPerpLtp > 0.0) {
            ((btcPerpLtp - btcSpot.ltp) / btcSpot.ltp) * 10_000.0
        } else null
        val ethBasis = if (ethSpot != null && ethSpot.ltp > 0.0 && ethPerpLtp != null && ethPerpLtp > 0.0) {
            ((ethPerpLtp - ethSpot.ltp) / ethSpot.ltp) * 10_000.0
        } else null

        val allAlts = (listOfNotNull(ethSpot, solSpot) + altQuotes).distinctBy { it.symbol }
        val altBreadth = if (allAlts.isNotEmpty()) {
            (allAlts.count { it.pctVsPrevClose > 0.0 }.toDouble() / allAlts.size) * 100.0
        } else 50.0

        val bullCount = big3.count { it >= thresholdPct }
        val bearCount = big3.count { it <= -thresholdPct }

        val dir = when {
            big3.size >= 3 && bullCount == 3 -> AlignmentDirection.BULLISH
            big3.size >= 3 && bearCount == 3 -> AlignmentDirection.BEARISH
            btcPct != null && btcPct >= thresholdPct && (ethPct ?: 0.0) < 0.0 -> AlignmentDirection.MIXED
            bullCount > 0 && bearCount > 0 -> AlignmentDirection.MIXED
            else -> AlignmentDirection.NEUTRAL
        }

        val btcOnlyDefensive = btcPct != null && btcPct >= thresholdPct &&
            ((ethPct ?: 0.0) <= -0.25 || (solPct ?: 0.0) <= -0.25)
        val overheatedPerp = (btcBasis != null && abs(btcBasis) >= 15.0) || (ethBasis != null && abs(ethBasis) >= 15.0)

        val regime = when {
            dir == AlignmentDirection.BULLISH && overheatedPerp -> "Aligned Up · Overheated Perp Basis"
            dir == AlignmentDirection.BULLISH -> "Crypto Big 3 Aligned Bullish"
            dir == AlignmentDirection.BEARISH -> "Crypto Big 3 Aligned Bearish"
            btcOnlyDefensive -> "Defensive BTC-Only Rally (Avoid Alts)"
            else -> "Rotational Crypto Market"
        }
        val warning = when {
            overheatedPerp -> "Perp basis stretched (${signedNum(btcBasis ?: ethBasis ?: 0.0)} bps) — squeeze/reversal risk"
            btcOnlyDefensive -> "BTC rising while ETH/SOL lag — BTC dominance spike"
            else -> null
        }

        return CryptoBreadthSnapshot(
            btcPct = btcPct,
            ethPct = ethPct,
            solPct = solPct,
            btcPerpBasisBps = btcBasis,
            ethPerpBasisBps = ethBasis,
            altBreadthPct = altBreadth,
            alignedCount = max(bullCount, bearCount),
            direction = dir,
            regimeLabel = regime,
            warningNote = warning
        )
    }

    fun evaluateForexUsdBasket(
        pairQuotes: Map<String, ConstituentQuoteInput>,
        thresholdPct: Double = 0.20,
        nowMillis: Long = System.currentTimeMillis()
    ): ForexUsdBasketSnapshot {
        var weightedSum = 0.0
        var totalWeight = 0.0
        var usdBull = 0
        var usdBear = 0
        val breakdown = mutableListOf<Pair<String, Double>>()

        val ccyAccum = linkedMapOf(
            "USD" to mutableListOf<Double>(),
            "EUR" to mutableListOf<Double>(),
            "GBP" to mutableListOf<Double>(),
            "JPY" to mutableListOf<Double>(),
            "CAD" to mutableListOf<Double>(),
            "AUD" to mutableListOf<Double>(),
            "CHF" to mutableListOf<Double>()
        )

        for (spec in FX_USD_SPECS) {
            val q = pairQuotes[spec.pair] ?: continue
            if (q.ltp <= 0.0 || q.prevClose <= 0.0) continue
            val usdMove = q.pctVsPrevClose * spec.usdSign
            weightedSum += usdMove * spec.weight
            totalWeight += spec.weight
            if (usdMove >= thresholdPct) usdBull++
            if (usdMove <= -thresholdPct) usdBear++
            breakdown.add(spec.pair to usdMove)
            ccyAccum["USD"]?.add(usdMove)
            ccyAccum[spec.quoteCcy]?.add(-usdMove)
        }

        val dxyChg = if (totalWeight > 0.0) weightedSum / totalWeight else 0.0
        val totalPairs = breakdown.size
        val dir = when {
            totalPairs >= 3 && usdBull >= ((totalPairs * 0.67).toInt().coerceAtLeast(3)) -> AlignmentDirection.BULLISH
            totalPairs >= 3 && usdBear >= ((totalPairs * 0.67).toInt().coerceAtLeast(3)) -> AlignmentDirection.BEARISH
            usdBull > 0 && usdBear > 0 -> AlignmentDirection.MIXED
            else -> AlignmentDirection.NEUTRAL
        }

        val istTime = Instant.ofEpochMilli(nowMillis).atZone(MarketClock.IST_ZONE).toLocalTime()
        val (sessionLabel, highConv) = when {
            !istTime.isBefore(LocalTime.of(18, 30)) && istTime.isBefore(LocalTime.of(22, 30)) ->
                "London–NY Overlap" to true
            !istTime.isBefore(LocalTime.of(13, 30)) && istTime.isBefore(LocalTime.of(18, 30)) ->
                "London Session" to true
            !istTime.isBefore(LocalTime.of(22, 30)) || istTime.isBefore(LocalTime.of(2, 30)) ->
                "NY Late Session" to false
            else -> "Asian Session (Low Conviction)" to false
        }

        val regime = when {
            dir == AlignmentDirection.BULLISH -> "Broad Macro USD Strength"
            dir == AlignmentDirection.BEARISH -> "Broad Macro USD Weakness"
            usdBull == 1 && usdBear == 0 -> "Isolated Pair Move (Noise Risk)"
            else -> "Mixed FX Cross Flows"
        }

        val rankings = ccyAccum.entries
            .filter { it.value.isNotEmpty() }
            .map { (code, vals) -> CurrencyStrengthRow(code, vals.average(), vals.size) }
            .sortedByDescending { it.strengthPct }

        return ForexUsdBasketSnapshot(
            usdIndexChangePct = dxyChg,
            alignedUsdPairs = max(usdBull, usdBear),
            totalPairs = totalPairs,
            direction = dir,
            sessionLabel = sessionLabel,
            isHighConvictionSession = highConv,
            regimeLabel = regime,
            pairBreakdown = breakdown,
            currencyRankings = rankings
        )
    }

    fun evaluateMcxMacroRadar(
        drivers: List<McxDriverRow>,
        mcxGoldLtp: Double? = null,
        dutyFactor: Double = 1.06
    ): McxMacroRadarSnapshot {
        val byRole = drivers.associateBy { it.symbol.uppercase(Locale.US) }
        val xau = byRole["XAUUSD"] ?: byRole["GOLD"] ?: drivers.firstOrNull { it.symbol.contains("GOLD", true) || it.symbol.contains("XAU", true) }
        val usdInr = byRole["USDINR"] ?: byRole["USD/INR"] ?: drivers.firstOrNull { it.symbol.contains("INR", true) }
        val dxy = byRole["DXY"] ?: drivers.firstOrNull { it.symbol.contains("DXY", true) }
        val wti = byRole["CRUDE WTI"] ?: byRole["CL=F"] ?: drivers.firstOrNull { it.symbol.contains("CRUDE", true) || it.symbol.contains("WTI", true) }
        val copper = byRole["COPPER"] ?: drivers.firstOrNull { it.symbol.contains("COPPER", true) }

        val cleanDuty = dutyFactor.coerceIn(1.00, 1.20)
        val fairInr10g = if (xau != null && xau.price > 0.0 && usdInr != null && usdInr.price > 0.0) {
            (xau.price * usdInr.price / 31.1035) * 10.0 * cleanDuty
        } else null

        val premPct = if (fairInr10g != null && fairInr10g > 0.0 && mcxGoldLtp != null && mcxGoldLtp > 0.0) {
            ((mcxGoldLtp - fairInr10g) / fairInr10g) * 100.0
        } else null

        val bullionScore = (xau?.changePct ?: 0.0) + (usdInr?.changePct ?: 0.0) - ((dxy?.changePct ?: 0.0) * 0.5)
        val energyScore = (wti?.changePct ?: 0.0) + (usdInr?.changePct ?: 0.0)
        val metalsScore = (copper?.changePct ?: 0.0) + (usdInr?.changePct ?: 0.0) - ((dxy?.changePct ?: 0.0) * 0.3)

        fun toDir(score: Double): AlignmentDirection = when {
            score >= 0.35 -> AlignmentDirection.BULLISH
            score <= -0.35 -> AlignmentDirection.BEARISH
            else -> AlignmentDirection.NEUTRAL
        }

        val bullionBias = toDir(bullionScore)
        val headline = when {
            premPct != null && abs(premPct) >= 1.5 ->
                "Gold Import Parity Alert: MCX ${if (premPct > 0) "rich" else "cheap"} by ${fmt1(abs(premPct))}%"
            bullionBias == AlignmentDirection.BULLISH -> "Macro Tailwind for MCX Bullion (XAU + USDINR)"
            bullionBias == AlignmentDirection.BEARISH -> "Macro Headwind for MCX Bullion"
            else -> "Neutral MCX Macro Drivers"
        }

        return McxMacroRadarSnapshot(
            goldParityFairValueInr = fairInr10g,
            mcxGoldLtp = mcxGoldLtp,
            goldParityPremiumPct = premPct,
            dutyFactor = cleanDuty,
            bullionBias = bullionBias,
            energyBias = toDir(energyScore),
            metalsBias = toDir(metalsScore),
            usdInrPct = usdInr?.changePct,
            headline = headline,
            drivers = drivers
        )
    }

    /**
     * Evaluates whether an alignment flip or cooldown expiry should fire an alert.
     */
    fun evaluateAlertTransition(
        alertKey: String,
        titleLabel: String,
        direction: AlignmentDirection,
        detailLine: String,
        state: AlignmentAlertState,
        config: BreadthFilterConfig,
        nowMillis: Long = System.currentTimeMillis()
    ): Pair<AlignmentAlertEvent?, AlignmentAlertState> {
        if (!config.alertsEnabled) return null to state
        if (config.suppressOpeningNoise && isOpeningNoiseWindow(nowMillis)) return null to state
        if (direction != AlignmentDirection.BULLISH && direction != AlignmentDirection.BEARISH) {
            return null to state
        }

        val prevDir = state.lastDirections[alertKey]
        val prevTs = state.lastAlertTimestamps[alertKey] ?: 0L
        val cooldownMs = config.cooldownMinutes.coerceIn(5, 120) * 60_000L
        val isFlip = prevDir != null && prevDir != direction
        val cooldownOver = (nowMillis - prevTs) >= cooldownMs

        return if (isFlip || cooldownOver) {
            val icon = if (direction == AlignmentDirection.BULLISH) "BULLISH" else "BEARISH"
            val event = AlignmentAlertEvent(
                key = alertKey,
                title = "$titleLabel Aligned $icon",
                body = detailLine,
                direction = direction
            )
            val nextState = state.copy(
                lastDirections = state.lastDirections + (alertKey to direction),
                lastAlertTimestamps = state.lastAlertTimestamps + (alertKey to nowMillis)
            )
            event to nextState
        } else {
            null to state
        }
    }

    /**
     * Evaluates live Breadth / Macro Driver confluence badge for any Signal Card across
     * NSE/BSE Indices & Equities, Crypto, Forex, and MCX.
     */
    fun evaluateSignalBreadthBadge(
        symbol: String,
        segment: MarketSegment,
        directionIsLong: Boolean,
        bundle: BreadthRadarBundle,
        config: BreadthFilterConfig = BreadthFilterConfig.DEFAULT
    ): BreadthConfluenceBadge {
        val cleanCfg = config.sanitized()
        val upper = symbol.uppercase(Locale.US)

        return when (segment) {
            MarketSegment.NSE, MarketSegment.BSE -> {
                val targetIdx = when {
                    upper.contains("BANKNIFTY") -> TrackedIndianIndex.BANKNIFTY
                    upper.contains("FINNIFTY") -> TrackedIndianIndex.FINNIFTY
                    upper.contains("BANKEX") -> TrackedIndianIndex.BANKEX
                    upper.contains("MIDCP") -> TrackedIndianIndex.MIDCPNIFTY
                    upper.contains("NEXT50") || upper.contains("NXT50") -> TrackedIndianIndex.NIFTYNXT50
                    upper.contains("SENSEX") -> TrackedIndianIndex.SENSEX
                    else -> TrackedIndianIndex.NIFTY
                }
                val snap = bundle.indexSnapshots[targetIdx]
                    ?: return neutralBadge("Breadth --")
                val wantDir = if (directionIsLong) AlignmentDirection.BULLISH else AlignmentDirection.BEARISH
                val aligns = snap.overallDirection == wantDir
                val opposes = (wantDir == AlignmentDirection.BULLISH && snap.overallDirection == AlignmentDirection.BEARISH) ||
                    (wantDir == AlignmentDirection.BEARISH && snap.overallDirection == AlignmentDirection.BULLISH)
                val trap = snap.isTrapDivergence
                val shortTag = when {
                    trap -> "${targetIdx.symbol} Trap"
                    aligns -> "${targetIdx.symbol} ${if (directionIsLong) "Aligned↑" else "Aligned↓"}"
                    opposes -> "${targetIdx.symbol} Opposes"
                    else -> "WB ${fmt1(snap.weightedBreadthPct)}%"
                }
                val blocks = cleanCfg.enabled && (
                    (cleanCfg.blockTrapDivergence && trap) ||
                        (cleanCfg.requireBig10Conviction && opposes)
                    )
                BreadthConfluenceBadge(
                    shortLabel = shortTag,
                    detailNote = snap.regimeHeadline,
                    confidenceDelta = when {
                        trap -> -8
                        aligns -> 7
                        opposes -> -6
                        else -> 0
                    },
                    isTrapWarning = trap || opposes,
                    passesFilter = !blocks
                )
            }
            MarketSegment.CRYPTO -> {
                val c = bundle.crypto ?: return neutralBadge("Crypto --")
                val wantDir = if (directionIsLong) AlignmentDirection.BULLISH else AlignmentDirection.BEARISH
                val aligns = c.direction == wantDir
                val isAltLongTrap = directionIsLong && !upper.startsWith("BTC") && c.warningNote?.contains("BTC dominance") == true
                val label = when {
                    isAltLongTrap -> "BTC-Only Rally"
                    aligns -> "Big3 Crypto ${if (directionIsLong) "↑" else "↓"}"
                    c.warningNote?.contains("basis", true) == true -> "Perp Hot"
                    else -> "AltB ${fmt1(c.altBreadthPct)}%"
                }
                val blocks = cleanCfg.enabled && cleanCfg.blockTrapDivergence && isAltLongTrap
                BreadthConfluenceBadge(
                    shortLabel = label,
                    detailNote = c.warningNote ?: c.regimeLabel,
                    confidenceDelta = if (isAltLongTrap) -8 else if (aligns) 6 else 0,
                    isTrapWarning = isAltLongTrap,
                    passesFilter = !blocks
                )
            }
            MarketSegment.FOREX -> {
                val fx = bundle.forex ?: return neutralBadge("USD --")
                val isUsdBase = upper.startsWith("USD")
                val wantsUsdStrength = if (isUsdBase) directionIsLong else !directionIsLong
                val usdMatches = (wantsUsdStrength && fx.direction == AlignmentDirection.BULLISH) ||
                    (!wantsUsdStrength && fx.direction == AlignmentDirection.BEARISH)
                val label = when {
                    usdMatches -> "USD Macro ✓"
                    !fx.isHighConvictionSession -> "Asia FX"
                    else -> "USD ${signedNum(fx.usdIndexChangePct)}%"
                }
                BreadthConfluenceBadge(
                    shortLabel = label,
                    detailNote = "${fx.regimeLabel} · ${fx.sessionLabel}",
                    confidenceDelta = if (usdMatches && fx.isHighConvictionSession) 6 else if (!fx.isHighConvictionSession) -3 else 0,
                    isTrapWarning = !fx.isHighConvictionSession,
                    passesFilter = true
                )
            }
            MarketSegment.MCX -> {
                val m = bundle.mcx ?: return neutralBadge("Macro --")
                val bias = when {
                    upper.contains("GOLD") || upper.contains("SILVER") -> m.bullionBias
                    upper.contains("CRUDE") || upper.contains("NAT") -> m.energyBias
                    else -> m.metalsBias
                }
                val wantDir = if (directionIsLong) AlignmentDirection.BULLISH else AlignmentDirection.BEARISH
                val aligns = bias == wantDir
                val premWarn = upper.contains("GOLD") && (m.goldParityPremiumPct?.let { abs(it) >= 1.5 } == true)
                BreadthConfluenceBadge(
                    shortLabel = if (premWarn) "Parity Skew" else if (aligns) "Macro ✓" else "Macro ${bias.name.take(4)}",
                    detailNote = m.headline,
                    confidenceDelta = if (premWarn) -5 else if (aligns) 5 else 0,
                    isTrapWarning = premWarn,
                    passesFilter = true
                )
            }
            MarketSegment.US_STOCK -> neutralBadge("US Tape")
        }
    }

    private fun neutralBadge(label: String) = BreadthConfluenceBadge(
        shortLabel = label,
        detailNote = "Waiting for live constituent/macro quotes",
        confidenceDelta = 0,
        isTrapWarning = false,
        passesFilter = true
    )

    private fun signedPts(v: Double): String = if (v >= 0.0) "+${fmt1(v)} pts" else "${fmt1(v)} pts"
    private fun signedNum(v: Double): String = if (v >= 0.0) "+${fmt2(v)}" else fmt2(v)
    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
