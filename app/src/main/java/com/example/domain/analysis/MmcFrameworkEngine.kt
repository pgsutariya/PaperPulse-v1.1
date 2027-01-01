package com.example.domain.analysis

import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Execution mode for the Mirror Market Concept (MMC) framework.
 * Maps the exact 5-minute intraday scalping vs 1-hour / daily swing parameters.
 */
enum class MmcTradingMode(
    val label: String,
    val shortLabel: String,
    val defaultTimeframe: Timeframe,
    val htfMapLabel: String,
    val atrBufferMult: Double,
    val atrBufferRangeLabel: String,
    val defaultRr: Double,
    val rrRangeLabel: String,
    val maxTradesPerDay: Int,
    val maxLossesBeforeCooloff: Int
) {
    SCALP_5M(
        label = "5m Intraday Scalp",
        shortLabel = "5m Scalp",
        defaultTimeframe = Timeframe.M5,
        htfMapLabel = "1H / 15m",
        atrBufferMult = 0.20,
        atrBufferRangeLabel = "0.15x–0.25x ATR",
        defaultRr = 2.0,
        rrRangeLabel = "1:2 to 1:2.5",
        maxTradesPerDay = 3,
        maxLossesBeforeCooloff = 2
    ),
    SWING_H1_D1(
        label = "1H / Daily Swing",
        shortLabel = "1H/1D Swing",
        defaultTimeframe = Timeframe.H1,
        htfMapLabel = "1W / 1D",
        atrBufferMult = 0.35,
        atrBufferRangeLabel = "0.25x–0.50x ATR",
        defaultRr = 3.0,
        rrRangeLabel = "1:3 to 1:5+",
        maxTradesPerDay = 4,
        maxLossesBeforeCooloff = 2
    )
}

enum class MmcDirection(val label: String, val optionType: String, val isLong: Boolean) {
    BULLISH("BULLISH", "CE", true),
    BEARISH("BEARISH", "PE", false)
}

enum class MmcGapType(val label: String, val isInverse: Boolean = false) {
    NONE("No Gap"),
    COMMON("Common Gap"),
    BREAKAWAY("Breakaway Gap"),
    CONTINUATION("Continuation Gap"),
    EXHAUSTION("Exhaustion Gap"),
    BULLISH_FVG("Bullish Void (FVG)"),
    BEARISH_FVG("Bearish Void (FVG)"),
    INVERSE_BULLISH("Inverse Gapism ↑", true),
    INVERSE_BEARISH("Inverse Gapism ↓", true)
}

enum class MmcTradeStatus(val badgeLabel: String, val isClosed: Boolean) {
    WATCH("WATCH", false),
    ARMED("ARMED", false),
    LIVE("LIVE", false),
    LIVE_T1("LIVE · T1", false),
    LIVE_T2("LIVE · T2", false),
    CLOSED_T3("CLOSED · T3", true),
    CLOSED_SL("CLOSED · SL", true)
}

enum class MmcConceptId(val shortLabel: String, val fullName: String) {
    MIRROR_LOGIC("Mirror", "Mirror Market Logic"),
    QFL("QFL", "QFL (Quantity Following Line)"),
    ROS("ROS", "ROS (Repetition of Structures)"),
    GAPISM("Gapism", "Gapism"),
    INVERSE_GAPISM("Inv Gap", "Inverse Gapism"),
    WICK_LINE("Wick 50%", "Wick Line Concept"),
    FM_BMS("FM & BMS", "FM & BMS"),
    CCP_SPRING("Trap+CCP", "CCPs & Spring Traps"),
    RANGE_TIME("Range/Time", "Range & Time Analysis"),
    INSIDER_SD("Insider S/D", "Insider Supply & Demand"),
    ADVANCED_VOL("Adv Vol", "Advanced Volume Analysis"),
    RMS_CMS("RMS/CMS", "Risk & Capital Management"),
    BAR_REPLAY("Replay", "Directional Bar Replay")
}

data class MmcConceptCheck(
    val id: MmcConceptId,
    val passed: Boolean,
    val detail: String,
    val bias: MmcDirection? = null
)

data class MmcAssetProfile(
    val group: VwapAssetGroup,
    val marketTitle: String,
    val sessionLabel: String,
    val gapNote: String,
    val volumeNote: String,
    val windowsIstLabel: String,
    val activeMinuteRangesIst: List<IntRange>,
    val derivativesRule: String
)

data class MmcConceptGuide(
    val id: MmcConceptId,
    val phaseGroup: String,
    val proprietaryView: String,
    val traditionalEquivalent: String,
    val researchNote: String
)

data class MmcGapSnapshot(
    val type: MmcGapType,
    val zoneLow: Double,
    val zoneHigh: Double,
    val gapSizePct: Double,
    val startIndex: Int = 0,
    val flippedToPolarity: MmcDirection? = null,
    val summary: String
)

data class MmcSizingInput(
    val capital: Double = 100_000.0,
    val riskPct: Double = 1.0,
    val entryPrice: Double = 24_505.0,
    val structuralSl: Double = 24_480.0,
    val atr14: Double = 25.0,
    val mode: MmcTradingMode = MmcTradingMode.SCALP_5M,
    val optionDelta: Double = 0.50,
    val lotSize: Int = 25,
    val commissionPct: Double = 0.03
)

data class MmcSizingResult(
    val isValid: Boolean,
    val isLong: Boolean,
    val riskAmount: Double,
    val structuralDistance: Double,
    val atrBuffer: Double,
    val hardSl: Double,
    val totalRiskPoints: Double,
    val rawUnits: Double,
    val wholeUnits: Int,
    val optionRiskPoints: Double,
    val rawOptionQty: Double,
    val lotRoundedOptionQty: Int,
    val lotCount: Int,
    val positionValue: Double,
    val estimatedFees: Double,
    val target1to2: Double,
    val target1to2_5: Double,
    val target1to3: Double,
    val target1to5: Double,
    val maxLossAtLots: Double,
    val errorMessage: String? = null
)

data class MmcReplaySummary(
    val trades: Int = 0,
    val wins: Int = 0,
    val losses: Int = 0,
    val winRatePct: Double = 0.0,
    val avgWinR: Double = 0.0,
    val expectancyR: Double = 0.0,
    val netReturnPct: Double = 0.0,
    val maxConsecutiveLosses: Int = 0,
    val cooloffTriggered: Boolean = false
)

/**
 * Signal lifecycle + multi-target ladder matching PaperPulse's rich signal card layout.
 */
data class MmcTradePlan(
    val isLong: Boolean,
    val entryIndex: Int,
    val entryPrice: Double,
    val origSl: Double,
    val trailSl: Double,
    val trailLabel: String,
    val t1: Double,
    val t2: Double,
    val t3: Double,
    val rrRatio: Double,
    val currentPrice: Double,
    val currentReturnPct: Double,
    val progressPct: Double,
    val status: MmcTradeStatus,
    val slMovedToCost: Boolean,
    val armedIst: String,
    val triggeredIst: String?,
    val slToCostIst: String?,
    val closedIst: String?,
    val validTillIst: String = "—"
)

data class MmcChartMarker(
    val index: Int,
    val price: Double,
    val label: String,
    val isBullish: Boolean,
    val concept: MmcConceptId
)

data class MmcZoneBox(
    val startIndex: Int,
    val endIndex: Int,
    val low: Double,
    val high: Double,
    val label: String,
    val concept: MmcConceptId,
    val isBullish: Boolean
)

/**
 * Complete bar-indexed overlay bundle for drawing all 11 MMC concepts + Trade SL/T1/T2/T3
 * directly on the PaperPulse ChartCanvas and TradingViewParityOverlays.
 */
data class MmcChartOverlaySnapshot(
    val hasData: Boolean = false,
    val qflLevel: Double? = null,
    val qflStartIndex: Int = 0,
    val gapismZone: MmcZoneBox? = null,
    val inverseGapismZone: MmcZoneBox? = null,
    val insiderZone: MmcZoneBox? = null,
    val rangeBox: MmcZoneBox? = null,
    val wickLine50: Double? = null,
    val wickExtreme: Double? = null,
    val wickStartIndex: Int = 0,
    val mirrorRatio: Double = 1.0,
    val mirrorPassed: Boolean = false,
    val inActiveWindow: Boolean = false,
    val vsaLabel: String = "",
    val markers: List<MmcChartMarker> = emptyList(),
    val tradePlan: MmcTradePlan? = null
)

data class MmcScanItem(
    val symbol: String,
    val name: String,
    val segment: MarketSegment,
    val group: VwapAssetGroup,
    val timeframe: Timeframe,
    val mode: MmcTradingMode,
    val spotPrice: Double,
    val tickSize: Double,
    val activeDirection: MmcDirection?,
    val confluenceScore: Int,
    val inActiveWindow: Boolean,
    val sessionWindowLabel: String,
    val qflLevel: Double?,
    val wickLine50: Double?,
    val wickExtreme: Double?,
    val insiderZoneLow: Double?,
    val insiderZoneHigh: Double?,
    val rangeLow: Double,
    val rangeHigh: Double,
    val atr14: Double,
    val atrBuffer: Double,
    val entryPrice: Double,
    val hardSl: Double,
    val targetPrice: Double,
    val rewardRatio: Double,
    val relVolume: Double,
    val mirrorRatio: Double,
    val gap: MmcGapSnapshot,
    val inverseGap: MmcGapSnapshot?,
    val checks: List<MmcConceptCheck>,
    val replay: MmcReplaySummary,
    val tradePlan: MmcTradePlan,
    val headlineSummary: String,
    val isDerivativeHint: Boolean
) {
    val hasGapismSignal: Boolean get() = gap.type != MmcGapType.NONE
    val hasInverseGapism: Boolean get() = inverseGap != null || gap.type.isInverse
    val passedCount: Int get() = checks.count { it.passed }
    val corePassedCount: Int
        get() = checks.count { it.passed && it.id != MmcConceptId.RMS_CMS && it.id != MmcConceptId.BAR_REPLAY }
}

object MmcFrameworkEngine {

    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    private val IST_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss 'IST'", Locale.US)

    val assetProfiles: List<MmcAssetProfile> = listOf(
        MmcAssetProfile(
            group = VwapAssetGroup.INDIA,
            marketTitle = "NSE / BSE Indices & Equities",
            sessionLabel = "9:15 AM – 3:30 PM IST",
            gapNote = "High impact. Overnight gaps occur daily at 9:15 AM. Chart the underlying index/stock spot—never the option premium chart (theta/IV distortion).",
            volumeNote = "Spot/Futures volume only. Indices have no direct volume; validate QFLs and VSA with index futures volume.",
            windowsIstLabel = "Open 09:15–10:30 · Close 14:15–15:15 IST (skip 11:30–13:30 chop)",
            activeMinuteRangesIst = listOf((9 * 60 + 15)..(10 * 60 + 30), (14 * 60 + 15)..(15 * 60 + 15)),
            derivativesRule = "Chart underlying · Execute ATM (~0.50Δ) · Widen SL on expiry-day gamma"
        ),
        MmcAssetProfile(
            group = VwapAssetGroup.MCX,
            marketTitle = "MCX Commodities (Futures & Options)",
            sessionLabel = "9:00 AM – 11:30/11:55 PM IST",
            gapNote = "Dual-session gaps: minor cues at 9:00 AM, major volatility/gaps at 5:00–6:00 PM COMEX/US overlap. Use continuous back-adjusted futures.",
            volumeNote = "High reliability on Crude Oil, Gold, and Natural Gas futures for institutional QFL spikes.",
            windowsIstLabel = "Morning 09:00–11:00 · US Overlap 17:30–21:30 IST",
            activeMinuteRangesIst = listOf((9 * 60)..(11 * 60), (17 * 60 + 30)..(21 * 60 + 30)),
            derivativesRule = "Back-adjust rollover gaps · Account for CTT & turnover fees"
        ),
        MmcAssetProfile(
            group = VwapAssetGroup.FOREX,
            marketTitle = "Forex (Spot / CFDs)",
            sessionLabel = "24/5 Decentralized",
            gapNote = "Weekend gaps only; intraday rarely gaps except major central bank events. Prioritize Wick Lines & Spring Traps at session highs/lows.",
            volumeNote = "Tick volume only—decentralized FX lacks centralized volume. Weight BMS and ROS higher than VSA.",
            windowsIstLabel = "London 13:30–16:30 · NY Overlap 18:30–22:30 IST",
            activeMinuteRangesIst = listOf((13 * 60 + 30)..(16 * 60 + 30), (18 * 60 + 30)..(22 * 60 + 30)),
            derivativesRule = "Spread widens during news · Use pip-aware ATR buffer"
        ),
        MmcAssetProfile(
            group = VwapAssetGroup.CRYPTO,
            marketTitle = "Crypto (Spot, Futures & Options)",
            sessionLabel = "24/7 Continuous",
            gapNote = "No spot close gaps—track CME BTC/ETH weekend gaps and sharp intraday liquidation Wick Lines.",
            volumeNote = "Aggregated perpetual futures volume reveals Insider Supply/Demand and Spring Trap cascades.",
            windowsIstLabel = "US Session 19:00–01:30 IST (highest institutional flow)",
            activeMinuteRangesIst = listOf((19 * 60)..(23 * 60 + 59), 0..(1 * 60 + 30)),
            derivativesRule = "Check funding & expiry gamma · Manage counterparty/VDA tax friction"
        ),
        MmcAssetProfile(
            group = VwapAssetGroup.US,
            marketTitle = "US Equities",
            sessionLabel = "7:00 PM – 1:30 AM IST",
            gapNote = "Strong earnings/macro opening gaps. Avoid unadjusted splits and low-float premarket noise.",
            volumeNote = "High centralized tape volume validates QFL breakouts and VSA absorption.",
            windowsIstLabel = "NY Open 19:00–21:00 · Power Hour 00:30–01:30 IST",
            activeMinuteRangesIst = listOf((19 * 60)..(21 * 60), 30..(1 * 60 + 30)),
            derivativesRule = "Size down into earnings & FOMC announcements"
        )
    )

    val conceptCatalog: List<MmcConceptGuide> = listOf(
        MmcConceptGuide(
            id = MmcConceptId.MIRROR_LOGIC,
            phaseGroup = "Core Mechanics",
            proprietaryView = "Price legs reflect symmetrically—left-side rally/drop/base patterns tend to mirror or invert on the right after a pivot.",
            traditionalEquivalent = "Chart symmetry, measured moves, Head & Shoulders / Double Top reflections.",
            researchNote = "Treat measured-move symmetry as a target projection area, not a deterministic law; combine with BMS before fading."
        ),
        MmcConceptGuide(
            id = MmcConceptId.QFL,
            phaseGroup = "Core Mechanics",
            proprietaryView = "Horizontal base line where strong volume ('quantity') sparked a decisive breakout/breakdown; revisit triggers bounce or flip.",
            traditionalEquivalent = "High-volume S/R flips, Necklines, Quickfingers Luc base-cracking, or Quasimodo / Quick Fall Level.",
            researchNote = "Independent research notes QFL carries two usages in retail price-action circles: high-volume base flips and Quasimodo shoulder traps."
        ),
        MmcConceptGuide(
            id = MmcConceptId.ROS,
            phaseGroup = "Core Mechanics",
            proprietaryView = "Repetition of Structures—repeating accumulation, manipulation, and distribution motifs across HTF and LTF.",
            traditionalEquivalent = "Market fractals & Wyckoff schematics.",
            researchNote = "Works best when aligning a 15m/1H structural sequence with a 5m confirmation leg."
        ),
        MmcConceptGuide(
            id = MmcConceptId.GAPISM,
            phaseGroup = "Core Mechanics",
            proprietaryView = "Overnight opening gaps & candle-wick voids (Breakaway, Continuation, Exhaustion, Common, and FVG imbalances).",
            traditionalEquivalent = "Classic gap theory + ICT Fair Value Gaps (FVG).",
            researchNote = "Always back-adjust futures so contract rollovers aren't misread as genuine Gapism setups."
        ),
        MmcConceptGuide(
            id = MmcConceptId.INVERSE_GAPISM,
            phaseGroup = "Core Mechanics",
            proprietaryView = "When strong momentum closes cleanly through an existing Gapism void, the zone flips polarity (support ↔ resistance).",
            traditionalEquivalent = "ICT Inverse Fair Value Gap (IFVG).",
            researchNote = "Confirmed by independent sources: failed bullish gap becomes resistance; failed bearish gap becomes support on retest."
        ),
        MmcConceptGuide(
            id = MmcConceptId.WICK_LINE,
            phaseGroup = "Core Mechanics",
            proprietaryView = "Extended candle wicks mark active liquidity sweeps; the extreme tip and 50% mark act as sniper reaction lines.",
            traditionalEquivalent = "Rejection tails, pin bars, and ICT Consequent Encroachment (50% of wick/gap).",
            researchNote = "50% wick entries tighten R:R, but require a small ATR buffer beyond the extreme to survive spread/gamma noise."
        ),
        MmcConceptGuide(
            id = MmcConceptId.FM_BMS,
            phaseGroup = "Core Mechanics",
            proprietaryView = "FM reads body-to-wick psychology; BMS marks the decisive candle close breaking a prior swing high or low.",
            traditionalEquivalent = "Break of Structure (BOS) & Change of Character (CHoCH).",
            researchNote = "Require a body close (not a wick poke) past the swing to cut false breakouts in sideways chop."
        ),
        MmcConceptGuide(
            id = MmcConceptId.CCP_SPRING,
            phaseGroup = "Core Mechanics",
            proprietaryView = "Spring Traps sweep obvious highs/lows for retail stops; CCP confirms the snap-back before entry.",
            traditionalEquivalent = "Wyckoff Springs/Upthrusts, liquidity sweeps, false breakouts, engulfing confirmations.",
            researchNote = "CCP is taught both as Confirmation Candle Pattern and, in some summaries, Change of Character / Core Control Point."
        ),
        MmcConceptGuide(
            id = MmcConceptId.RANGE_TIME,
            phaseGroup = "Structure & Volume",
            proprietaryView = "Box sideways consolidation and restrict entries to high-volume session windows.",
            traditionalEquivalent = "Time-of-day volatility filters & Darvas boxes.",
            researchNote = "Avoiding mid-day chop (e.g., 11:30–13:30 IST on NSE) is one of the highest-impact empirical intraday filters."
        ),
        MmcConceptGuide(
            id = MmcConceptId.INSIDER_SD,
            phaseGroup = "Structure & Volume",
            proprietaryView = "Last opposing candle before a forceful, high-volume impulse leaving a gap or BMS ('full demand/supply').",
            traditionalEquivalent = "Order Blocks (OB) & institutional Supply/Demand zones.",
            researchNote = "Unmitigated (fresh) zones paired with an FVG/Gapism void hold higher interest than repeatedly tested levels."
        ),
        MmcConceptGuide(
            id = MmcConceptId.ADVANCED_VOL,
            phaseGroup = "Structure & Volume",
            proprietaryView = "Compare relative volume bars to candle spread; huge volume on a narrow bar signals hidden absorption.",
            traditionalEquivalent = "Volume Spread Analysis (VSA).",
            researchNote = "Use futures volume for indices/commodities and perpetual volume for crypto; avoid trusting spot FX tick volume alone."
        ),
        MmcConceptGuide(
            id = MmcConceptId.RMS_CMS,
            phaseGroup = "Execution & Psychology",
            proprietaryView = "RMS caps risk per trade (1–2%) with daily loss limits; CMS scales lots at equity milestones and locks profits.",
            traditionalEquivalent = "Fixed-fractional position sizing, drawdown circuit-breakers, ATR stop buffers.",
            researchNote = "On options, translate underlying SL distance by ~0.50 ATM Delta and round lot sizes down so max loss never exceeds risk budget."
        ),
        MmcConceptGuide(
            id = MmcConceptId.BAR_REPLAY,
            phaseGroup = "Execution & Psychology",
            proprietaryView = "Step-by-step historical replay without hindsight bias + journaling & 2-loss streak cool-off.",
            traditionalEquivalent = "Manual out-of-sample walk-forward testing & expectancy validation.",
            researchNote = "Aim for 100 single-variable trades with fees/slippage deducted; live systems require positive expectancy: (W × avgWinR) − (L × 1)."
        )
    )

    fun profileFor(group: VwapAssetGroup): MmcAssetProfile =
        assetProfiles.firstOrNull { it.group == group } ?: assetProfiles.first()

    fun isInActiveWindow(group: VwapAssetGroup, epochMs: Long): Boolean {
        val t = Instant.ofEpochMilli(epochMs).atZone(IST).toLocalTime()
        val minute = t.hour * 60 + t.minute
        return profileFor(group).activeMinuteRangesIst.any { minute in it }
    }

    /**
     * Exact backward position-sizing math (RMS & CMS) with ATR buffer and ATM option delta adjustment.
     */
    fun calculatePositionSize(input: MmcSizingInput): MmcSizingResult {
        val capital = input.capital.coerceAtLeast(0.0)
        val riskPct = input.riskPct.coerceIn(0.05, 10.0)
        val entry = input.entryPrice
        val rawSl = input.structuralSl
        val atr = input.atr14.coerceAtLeast(0.0)
        val delta = input.optionDelta.coerceIn(0.05, 1.0)
        val lot = input.lotSize.coerceAtLeast(1)

        if (capital <= 0.0 || entry <= 0.0 || rawSl <= 0.0 || abs(entry - rawSl) < 1e-9) {
            return MmcSizingResult(
                isValid = false,
                isLong = true,
                riskAmount = 0.0,
                structuralDistance = 0.0,
                atrBuffer = 0.0,
                hardSl = rawSl,
                totalRiskPoints = 0.0,
                rawUnits = 0.0,
                wholeUnits = 0,
                optionRiskPoints = 0.0,
                rawOptionQty = 0.0,
                lotRoundedOptionQty = 0,
                lotCount = 0,
                positionValue = 0.0,
                estimatedFees = 0.0,
                target1to2 = entry,
                target1to2_5 = entry,
                target1to3 = entry,
                target1to5 = entry,
                maxLossAtLots = 0.0,
                errorMessage = "Entry and Structural SL must be positive and different."
            )
        }

        val isLong = entry > rawSl
        val riskAmount = capital * (riskPct / 100.0)
        val structuralDistance = abs(entry - rawSl)
        val atrBuffer = atr * input.mode.atrBufferMult
        val hardSl = if (isLong) rawSl - atrBuffer else rawSl + atrBuffer
        val totalRiskPoints = abs(entry - hardSl)
        val rawUnits = riskAmount / totalRiskPoints
        val wholeUnits = floor(rawUnits).toInt().coerceAtLeast(0)
        val optionRiskPoints = totalRiskPoints * delta
        val rawOptionQty = if (optionRiskPoints > 1e-9) riskAmount / optionRiskPoints else 0.0
        val lotCount = floor(rawOptionQty / lot).toInt().coerceAtLeast(0)
        val lotRoundedOptionQty = lotCount * lot
        val positionValue = wholeUnits * entry
        val estimatedFees = positionValue * (input.commissionPct.coerceAtLeast(0.0) / 100.0) * 2.0
        val dirSign = if (isLong) 1.0 else -1.0

        return MmcSizingResult(
            isValid = true,
            isLong = isLong,
            riskAmount = riskAmount,
            structuralDistance = structuralDistance,
            atrBuffer = atrBuffer,
            hardSl = hardSl,
            totalRiskPoints = totalRiskPoints,
            rawUnits = rawUnits,
            wholeUnits = wholeUnits,
            optionRiskPoints = optionRiskPoints,
            rawOptionQty = rawOptionQty,
            lotRoundedOptionQty = lotRoundedOptionQty,
            lotCount = lotCount,
            positionValue = positionValue,
            estimatedFees = estimatedFees,
            target1to2 = entry + dirSign * totalRiskPoints * 2.0,
            target1to2_5 = entry + dirSign * totalRiskPoints * 2.5,
            target1to3 = entry + dirSign * totalRiskPoints * 3.0,
            target1to5 = entry + dirSign * totalRiskPoints * 5.0,
            maxLossAtLots = lotRoundedOptionQty * optionRiskPoints
        )
    }

    /**
     * Evaluates a single instrument across all 13 checks (11 core MMC concepts + RMS/CMS + Replay)
     * and constructs the complete trade plan with Entry, Orig SL, Trail SL, T1–T3, and IST timestamps.
     */
    fun evaluateInstrument(
        instrument: Instrument,
        candles: List<Candle>,
        timeframe: Timeframe,
        mode: MmcTradingMode,
        nowMs: Long = System.currentTimeMillis()
    ): MmcScanItem? {
        if (candles.size < 25) return null
        val sorted = candles.sortedBy { it.timestamp }
        val group = VwapAssetGroup.fromSegment(instrument.segment, instrument.symbol)
        val profile = profileFor(group)
        val evaluated = analyzeCore(sorted, group, mode, nowMs) ?: return null

        val last = sorted.last()
        val replay = runBarReplayValidation(sorted, mode, evaluated.atr14, commissionPct = 0.03)
        val tradePlan = buildTradePlan(
            bars = sorted,
            isLong = evaluated.isLong,
            hasSignal = evaluated.activeDirection != null,
            entryPrice = evaluated.entryPrice,
            origSl = evaluated.hardSl,
            mode = mode
        )

        val checks = listOf(
            MmcConceptCheck(
                id = MmcConceptId.MIRROR_LOGIC,
                passed = evaluated.mirrorPassed,
                detail = String.format(
                    Locale.US,
                    "Leg ratio %.2fx (%s)",
                    evaluated.mirrorRatio,
                    if (evaluated.mirrorPassed) "symmetrical" else "skewed"
                )
            ),
            MmcConceptCheck(
                id = MmcConceptId.QFL,
                passed = evaluated.qfl.level != null,
                detail = evaluated.qfl.detail,
                bias = evaluated.qfl.bias
            ),
            MmcConceptCheck(
                id = MmcConceptId.ROS,
                passed = evaluated.rosPassed,
                detail = if (evaluated.rosPassed) "Repeating 3-step fractal detected" else "No clear fractal echo"
            ),
            MmcConceptCheck(
                id = MmcConceptId.GAPISM,
                passed = evaluated.normalGap != null && evaluated.normalGap.type != MmcGapType.NONE,
                detail = evaluated.normalGap?.summary ?: "No unfilled Gapism void",
                bias = null
            ),
            MmcConceptCheck(
                id = MmcConceptId.INVERSE_GAPISM,
                passed = evaluated.inverseGap != null,
                detail = evaluated.inverseGap?.summary ?: "No flipped IFVG polarity",
                bias = evaluated.inverseGap?.flippedToPolarity
            ),
            MmcConceptCheck(
                id = MmcConceptId.WICK_LINE,
                passed = evaluated.wick.wickLine50 != null,
                detail = evaluated.wick.detail,
                bias = evaluated.wick.bias
            ),
            MmcConceptCheck(
                id = MmcConceptId.FM_BMS,
                passed = evaluated.bms.passed,
                detail = evaluated.bms.detail,
                bias = evaluated.bms.bias
            ),
            MmcConceptCheck(
                id = MmcConceptId.CCP_SPRING,
                passed = evaluated.trap.passed,
                detail = evaluated.trap.detail,
                bias = evaluated.trap.bias
            ),
            MmcConceptCheck(
                id = MmcConceptId.RANGE_TIME,
                passed = evaluated.inActiveWindow,
                detail = if (evaluated.inActiveWindow) {
                    "Inside active window" + if (evaluated.isTightRange) " · Tight box" else ""
                } else {
                    "Outside peak IST window"
                }
            ),
            MmcConceptCheck(
                id = MmcConceptId.INSIDER_SD,
                passed = evaluated.insider.low != null,
                detail = evaluated.insider.detail,
                bias = evaluated.insider.bias
            ),
            MmcConceptCheck(
                id = MmcConceptId.ADVANCED_VOL,
                passed = evaluated.vsaPassed,
                detail = evaluated.vsaDetail
            ),
            MmcConceptCheck(
                id = MmcConceptId.RMS_CMS,
                passed = abs(tradePlan.entryPrice - tradePlan.origSl) > 0.0,
                detail = String.format(Locale.US, "1%% risk • %s buffer • max %d/day", mode.atrBufferRangeLabel, mode.maxTradesPerDay)
            ),
            MmcConceptCheck(
                id = MmcConceptId.BAR_REPLAY,
                passed = replay.trades >= 3 && replay.expectancyR > 0.0,
                detail = if (replay.trades > 0) {
                    String.format(Locale.US, "%d trades · %.0f%% WR · %+.2fR exp", replay.trades, replay.winRatePct, replay.expectancyR)
                } else {
                    "Need more bars for replay sample"
                }
            )
        )

        var score = 0
        checks.forEach { c ->
            if (c.passed) {
                score += when (c.id) {
                    MmcConceptId.INVERSE_GAPISM -> 16
                    MmcConceptId.CCP_SPRING -> 13
                    MmcConceptId.FM_BMS -> 11
                    MmcConceptId.GAPISM -> 10
                    MmcConceptId.QFL -> 9
                    MmcConceptId.WICK_LINE -> 8
                    MmcConceptId.INSIDER_SD -> 8
                    MmcConceptId.RANGE_TIME -> 7
                    MmcConceptId.ADVANCED_VOL -> 6
                    MmcConceptId.MIRROR_LOGIC -> 4
                    MmcConceptId.ROS -> 4
                    MmcConceptId.RMS_CMS -> 2
                    MmcConceptId.BAR_REPLAY -> 2
                }
            }
        }
        score = score.coerceIn(0, 100)

        val primaryGap = evaluated.inverseGap ?: evaluated.normalGap ?: MmcGapSnapshot(
            type = MmcGapType.NONE,
            zoneLow = last.low,
            zoneHigh = last.high,
            gapSizePct = 0.0,
            summary = "No unfilled gap / IFVG"
        )

        val headline = when {
            evaluated.inverseGap != null -> "${evaluated.inverseGap.type.label} · ${if (evaluated.bms.passed) "BMS Confirmed" else "Watch Retest"}"
            evaluated.trap.passed -> "Spring Trap + CCP · ${evaluated.trap.bias?.label.orEmpty()}"
            evaluated.bms.passed -> "FM & BMS Shift · ${evaluated.bms.bias?.label.orEmpty()}"
            evaluated.normalGap != null -> evaluated.normalGap.type.label
            evaluated.wick.wickLine50 != null -> "50% Wick Line Reaction"
            evaluated.qfl.level != null -> "Testing QFL Base"
            else -> "Monitoring MMC Structure"
        }

        val isDerivHint = group == VwapAssetGroup.INDIA || group == VwapAssetGroup.MCX || group == VwapAssetGroup.CRYPTO

        return MmcScanItem(
            symbol = instrument.symbol,
            name = instrument.displayName,
            segment = instrument.segment,
            group = group,
            timeframe = timeframe,
            mode = mode,
            spotPrice = last.close,
            tickSize = instrument.tickSize.toDouble().takeIf { it > 0.0 } ?: 0.05,
            activeDirection = evaluated.activeDirection,
            confluenceScore = score,
            inActiveWindow = evaluated.inActiveWindow,
            sessionWindowLabel = profile.windowsIstLabel,
            qflLevel = evaluated.qfl.level,
            wickLine50 = evaluated.wick.wickLine50,
            wickExtreme = evaluated.wick.extreme,
            insiderZoneLow = evaluated.insider.low,
            insiderZoneHigh = evaluated.insider.high,
            rangeLow = evaluated.rangeLow,
            rangeHigh = evaluated.rangeHigh,
            atr14 = evaluated.atr14,
            atrBuffer = evaluated.atrBuffer,
            entryPrice = tradePlan.entryPrice,
            hardSl = tradePlan.origSl,
            targetPrice = tradePlan.t1,
            rewardRatio = tradePlan.rrRatio,
            relVolume = evaluated.relVol,
            mirrorRatio = evaluated.mirrorRatio,
            gap = primaryGap,
            inverseGap = evaluated.inverseGap,
            checks = checks,
            replay = replay,
            tradePlan = tradePlan,
            headlineSummary = headline,
            isDerivativeHint = isDerivHint
        )
    }

    /**
     * Generates the chart-overlay bundle containing all 11 MMC concepts + drawn Trade box (SL + T1/T2/T3)
     * directly from live chart candles. Non-repainting and safe on small series.
     */
    fun analyzeForChart(
        candles: List<Candle>,
        segment: MarketSegment?,
        timeframe: Timeframe,
        symbol: String = "",
        mode: MmcTradingMode = if (timeframe.isIntraday && timeframe.durationMillis <= Timeframe.M15.durationMillis) {
            MmcTradingMode.SCALP_5M
        } else {
            MmcTradingMode.SWING_H1_D1
        },
        nowMs: Long = candles.lastOrNull()?.timestamp?.toEpochMilli() ?: System.currentTimeMillis()
    ): MmcChartOverlaySnapshot {
        if (candles.size < 25) return MmcChartOverlaySnapshot(hasData = false)
        val group = VwapAssetGroup.fromSegment(segment, symbol)
        val evaluated = analyzeCore(candles, group, mode, nowMs) ?: return MmcChartOverlaySnapshot(hasData = false)
        val lastIdx = candles.lastIndex

        val tradePlan = buildTradePlan(
            bars = candles,
            isLong = evaluated.isLong,
            hasSignal = evaluated.activeDirection != null,
            entryPrice = evaluated.entryPrice,
            origSl = evaluated.hardSl,
            mode = mode
        )

        val markers = mutableListOf<MmcChartMarker>()
        if (evaluated.bms.passed) {
            markers += MmcChartMarker(
                index = lastIdx,
                price = if (evaluated.bms.bias?.isLong == true) candles[lastIdx].low else candles[lastIdx].high,
                label = "FM·BMS",
                isBullish = evaluated.bms.bias?.isLong ?: true,
                concept = MmcConceptId.FM_BMS
            )
        }
        if (evaluated.trap.passed) {
            markers += MmcChartMarker(
                index = max(0, lastIdx - 1),
                price = if (evaluated.trap.bias?.isLong == true) candles[lastIdx].low else candles[lastIdx].high,
                label = "TRAP+CCP",
                isBullish = evaluated.trap.bias?.isLong ?: true,
                concept = MmcConceptId.CCP_SPRING
            )
        }
        if (evaluated.rosPassed) {
            markers += MmcChartMarker(
                index = max(0, lastIdx - 3),
                price = candles[max(0, lastIdx - 3)].high,
                label = "ROS",
                isBullish = evaluated.isLong,
                concept = MmcConceptId.ROS
            )
        }
        if (evaluated.mirrorPassed) {
            markers += MmcChartMarker(
                index = max(0, lastIdx - 8),
                price = candles[max(0, lastIdx - 8)].high,
                label = String.format(Locale.US, "MIR %.1fx", evaluated.mirrorRatio),
                isBullish = evaluated.isLong,
                concept = MmcConceptId.MIRROR_LOGIC
            )
        }
        if (evaluated.vsaPassed) {
            markers += MmcChartMarker(
                index = max(0, lastIdx - 2),
                price = candles[max(0, lastIdx - 2)].low,
                label = "VSA",
                isBullish = evaluated.isLong,
                concept = MmcConceptId.ADVANCED_VOL
            )
        }

        val gapBox = evaluated.normalGap?.takeIf { it.type != MmcGapType.NONE }?.let { g ->
            MmcZoneBox(
                startIndex = g.startIndex.coerceIn(0, lastIdx),
                endIndex = lastIdx,
                low = g.zoneLow,
                high = g.zoneHigh,
                label = g.type.label,
                concept = MmcConceptId.GAPISM,
                isBullish = g.type == MmcGapType.BULLISH_FVG || g.type == MmcGapType.BREAKAWAY
            )
        }
        val invBox = evaluated.inverseGap?.let { g ->
            MmcZoneBox(
                startIndex = g.startIndex.coerceIn(0, lastIdx),
                endIndex = lastIdx,
                low = g.zoneLow,
                high = g.zoneHigh,
                label = g.type.label,
                concept = MmcConceptId.INVERSE_GAPISM,
                isBullish = g.flippedToPolarity?.isLong ?: false
            )
        }
        val obBox = if (evaluated.insider.low != null && evaluated.insider.high != null) {
            MmcZoneBox(
                startIndex = evaluated.insider.barIndex.coerceIn(0, lastIdx),
                endIndex = lastIdx,
                low = evaluated.insider.low,
                high = evaluated.insider.high,
                label = if (evaluated.insider.bias?.isLong == true) "Insider Demand" else "Insider Supply",
                concept = MmcConceptId.INSIDER_SD,
                isBullish = evaluated.insider.bias?.isLong ?: true
            )
        } else {
            null
        }
        val rangeBox = MmcZoneBox(
            startIndex = max(0, lastIdx - 12),
            endIndex = max(0, lastIdx - 1),
            low = evaluated.rangeLow,
            high = evaluated.rangeHigh,
            label = if (evaluated.inActiveWindow) "Range·Peak IST" else "Range Box",
            concept = MmcConceptId.RANGE_TIME,
            isBullish = evaluated.inActiveWindow
        )

        return MmcChartOverlaySnapshot(
            hasData = true,
            qflLevel = evaluated.qfl.level,
            qflStartIndex = evaluated.qfl.barIndex.coerceIn(0, lastIdx),
            gapismZone = gapBox,
            inverseGapismZone = invBox,
            insiderZone = obBox,
            rangeBox = rangeBox,
            wickLine50 = evaluated.wick.wickLine50,
            wickExtreme = evaluated.wick.extreme,
            wickStartIndex = evaluated.wick.barIndex.coerceIn(0, lastIdx),
            mirrorRatio = evaluated.mirrorRatio,
            mirrorPassed = evaluated.mirrorPassed,
            inActiveWindow = evaluated.inActiveWindow,
            vsaLabel = evaluated.vsaDetail,
            markers = markers,
            tradePlan = tradePlan
        )
    }

    fun sortItems(items: List<MmcScanItem>): List<MmcScanItem> = items.sortedWith(
        compareByDescending<MmcScanItem> { it.activeDirection != null }
            .thenByDescending { it.hasInverseGapism }
            .thenByDescending { it.confluenceScore }
            .thenByDescending { it.inActiveWindow }
            .thenBy { it.symbol }
    )

    internal fun buildTradePlan(
        bars: List<Candle>,
        isLong: Boolean,
        hasSignal: Boolean,
        entryPrice: Double,
        origSl: Double,
        mode: MmcTradingMode
    ): MmcTradePlan {
        val last = bars.last()
        val risk = abs(entryPrice - origSl).coerceAtLeast(abs(entryPrice) * 0.001)
        val sign = if (isLong) 1.0 else -1.0
        val t1 = entryPrice + sign * risk * mode.defaultRr
        val t2 = entryPrice + sign * risk * (mode.defaultRr + 0.75)
        val t3 = entryPrice + sign * risk * (mode.defaultRr + 1.75)

        // Look back up to 8 bars to derive realistic lifecycle timestamps & hits
        val lookbackStart = max(0, bars.lastIndex - 7)
        val armedIdx = max(0, lookbackStart - 1)
        val entryIdx = max(lookbackStart, bars.lastIndex - 3)
        var t1Hit = false
        var t2Hit = false
        var t3Hit = false
        var slHit = false
        var triggeredIdx: Int? = if (hasSignal) entryIdx else null
        var slToCostIdx: Int? = null
        var closedIdx: Int? = null

        if (hasSignal && entryIdx < bars.lastIndex) {
            for (i in (entryIdx + 1)..bars.lastIndex) {
                val b = bars[i]
                if (isLong) {
                    if (!t1Hit && b.low <= origSl) {
                        slHit = true
                        closedIdx = i
                        break
                    }
                    if (!t1Hit && b.high >= t1) {
                        t1Hit = true
                        slToCostIdx = i
                    }
                    if (t1Hit && !t2Hit && b.high >= t2) t2Hit = true
                    if (t2Hit && !t3Hit && b.high >= t3) {
                        t3Hit = true
                        if (slToCostIdx == null || i > slToCostIdx) {
                            closedIdx = i
                            break
                        }
                    }
                } else {
                    if (!t1Hit && b.high >= origSl) {
                        slHit = true
                        closedIdx = i
                        break
                    }
                    if (!t1Hit && b.low <= t1) {
                        t1Hit = true
                        slToCostIdx = i
                    }
                    if (t1Hit && !t2Hit && b.low <= t2) t2Hit = true
                    if (t2Hit && !t3Hit && b.low <= t3) {
                        t3Hit = true
                        if (slToCostIdx == null || i > slToCostIdx) {
                            closedIdx = i
                            break
                        }
                    }
                }
            }
        }

        val slMovedToCost = t1Hit
        val trailSl = when {
            t2Hit -> t1
            t1Hit -> entryPrice
            else -> origSl
        }
        val trailLabel = when {
            t2Hit -> "Trail SL (T1)"
            t1Hit -> "SL to cost (BE)"
            else -> "Hard SL"
        }
        val status = when {
            !hasSignal -> MmcTradeStatus.WATCH
            slHit -> MmcTradeStatus.CLOSED_SL
            t3Hit -> MmcTradeStatus.CLOSED_T3
            t2Hit -> MmcTradeStatus.LIVE_T2
            t1Hit -> MmcTradeStatus.LIVE_T1
            triggeredIdx != null -> MmcTradeStatus.LIVE
            else -> MmcTradeStatus.ARMED
        }

        val currentPrice = last.close
        val rawMove = if (isLong) (currentPrice - entryPrice) else (entryPrice - currentPrice)
        val returnPct = (rawMove / entryPrice.coerceAtLeast(1e-9)) * 100.0
        val progressPct = ((rawMove / risk) / mode.defaultRr) * 100.0

        fun fmtIst(idx: Int?): String? =
            idx?.let { bars.getOrNull(it)?.timestamp?.atZone(IST)?.format(IST_TIME_FMT) }

        val validTillIst = if (mode == MmcTradingMode.SCALP_5M) {
            "15:15 IST (Intraday)"
        } else {
            val expDate = last.timestamp.atZone(IST).plusDays(5)
            String.format(Locale.US, "%02d %s EOD", expDate.dayOfMonth, expDate.month.name.take(3))
        }

        return MmcTradePlan(
            isLong = isLong,
            entryIndex = entryIdx,
            entryPrice = entryPrice,
            origSl = origSl,
            trailSl = trailSl,
            trailLabel = trailLabel,
            t1 = t1,
            t2 = t2,
            t3 = t3,
            rrRatio = mode.defaultRr,
            currentPrice = currentPrice,
            currentReturnPct = returnPct,
            progressPct = progressPct,
            status = status,
            slMovedToCost = slMovedToCost,
            armedIst = fmtIst(armedIdx) ?: "—",
            triggeredIst = fmtIst(triggeredIdx),
            slToCostIst = fmtIst(slToCostIdx),
            closedIst = fmtIst(closedIdx),
            validTillIst = validTillIst
        )
    }

    private data class CoreEvaluation(
        val atr14: Double,
        val atrBuffer: Double,
        val relVol: Double,
        val rangeLow: Double,
        val rangeHigh: Double,
        val isTightRange: Boolean,
        val mirrorRatio: Double,
        val mirrorPassed: Boolean,
        val qfl: QflResult,
        val rosPassed: Boolean,
        val normalGap: MmcGapSnapshot?,
        val inverseGap: MmcGapSnapshot?,
        val wick: WickInfo,
        val bms: SimpleCheck,
        val trap: SimpleCheck,
        val inActiveWindow: Boolean,
        val insider: InsiderZone,
        val vsaPassed: Boolean,
        val vsaDetail: String,
        val activeDirection: MmcDirection?,
        val isLong: Boolean,
        val entryPrice: Double,
        val hardSl: Double
    )

    private fun analyzeCore(
        sorted: List<Candle>,
        group: VwapAssetGroup,
        mode: MmcTradingMode,
        nowMs: Long
    ): CoreEvaluation? {
        val last = sorted.last()
        val prev = sorted[sorted.lastIndex - 1]
        val atr14 = computeAtr(sorted, 14)
        if (atr14 <= 1e-9) return null

        val avgVol = sorted.takeLast(21).dropLast(1).map { it.volume }.filter { it > 0.0 }
            .let { if (it.isNotEmpty()) it.average() else 1.0 }
        val relVol = if (avgVol > 1e-9) last.volume / avgVol else 1.0

        val rangeWindow = sorted.dropLast(1).takeLast(12)
        val rangeHigh = rangeWindow.maxOf { it.high }
        val rangeLow = rangeWindow.minOf { it.low }
        val rangeWidth = (rangeHigh - rangeLow).coerceAtLeast(1e-9)

        val mirrorRatio = computeMirrorRatio(sorted)
        val mirrorPassed = mirrorRatio in 0.72..1.38
        val qflResult = detectQfl(sorted, avgVol, atr14)
        val rosPassed = detectRosFractal(sorted)

        val (normalGap, inverseGap) = detectGapismPair(sorted, atr14, group)
        val wickInfo = detectWickLine(sorted, last, prev, atr14)
        val bmsResult = detectFmAndBms(sorted, last)
        val trapResult = detectSpringTrapAndCcp(last, rangeHigh, rangeLow, relVol)

        val inActiveWindow = isInActiveWindow(group, nowMs)
        val isTightRange = (rangeWidth / last.close.coerceAtLeast(1e-9)) * 100.0 <=
            if (mode == MmcTradingMode.SCALP_5M) 1.6 else 6.0

        val insiderZone = detectInsiderOrderBlock(sorted, avgVol, atr14)

        val avgSpread = sorted.takeLast(21).dropLast(1).map { it.high - it.low }.average().coerceAtLeast(1e-9)
        val lastSpread = (last.high - last.low).coerceAtLeast(1e-9)
        val isVsaAbsorption = relVol >= 1.4 && lastSpread <= avgSpread * 0.85
        val isVsaExpansion = relVol >= 1.5 && lastSpread >= avgSpread * 1.1
        val vsaPassed = if (group == VwapAssetGroup.FOREX) false else (isVsaAbsorption || isVsaExpansion)
        val vsaDetail = when {
            group == VwapAssetGroup.FOREX -> "Tick vol only (rely on BMS/ROS)"
            isVsaAbsorption -> String.format(Locale.US, "Absorption %.1fx vol on tight spread", relVol)
            isVsaExpansion -> String.format(Locale.US, "Expansion %.1fx vol breakout", relVol)
            else -> String.format(Locale.US, "Rel vol %.1fx (normal)", relVol)
        }

        var bullPts = 0
        var bearPts = 0
        if (bmsResult.bias == MmcDirection.BULLISH) bullPts += 2
        if (bmsResult.bias == MmcDirection.BEARISH) bearPts += 2
        if (trapResult.bias == MmcDirection.BULLISH) bullPts += 3
        if (trapResult.bias == MmcDirection.BEARISH) bearPts += 3
        if (inverseGap?.flippedToPolarity == MmcDirection.BULLISH) bullPts += 3
        if (inverseGap?.flippedToPolarity == MmcDirection.BEARISH) bearPts += 3
        if (normalGap?.type == MmcGapType.BULLISH_FVG) bullPts += 1
        if (normalGap?.type == MmcGapType.BEARISH_FVG) bearPts += 1
        if (wickInfo.bias == MmcDirection.BULLISH) bullPts += 1
        if (wickInfo.bias == MmcDirection.BEARISH) bearPts += 1
        if (qflResult.bias == MmcDirection.BULLISH) bullPts += 1
        if (qflResult.bias == MmcDirection.BEARISH) bearPts += 1
        if (insiderZone.bias == MmcDirection.BULLISH) bullPts += 1
        if (insiderZone.bias == MmcDirection.BEARISH) bearPts += 1

        val activeDirection: MmcDirection? = when {
            bullPts >= 3 && bullPts > bearPts -> MmcDirection.BULLISH
            bearPts >= 3 && bearPts > bullPts -> MmcDirection.BEARISH
            else -> null
        }

        val isLong = activeDirection?.isLong ?: (last.close >= (rangeHigh + rangeLow) * 0.5)
        val entryPrice = wickInfo.wickLine50?.takeIf {
            abs(last.close - it) <= atr14 * 0.9
        } ?: last.close
        val structuralExtreme = if (isLong) min(last.low, prev.low) else max(last.high, prev.high)
        val minStructDist = atr14 * 0.65
        val rawSl = if (isLong) {
            min(structuralExtreme, entryPrice - minStructDist)
        } else {
            max(structuralExtreme, entryPrice + minStructDist)
        }
        val atrBuffer = atr14 * mode.atrBufferMult
        val hardSl = if (isLong) rawSl - atrBuffer else rawSl + atrBuffer

        return CoreEvaluation(
            atr14 = atr14,
            atrBuffer = atrBuffer,
            relVol = relVol,
            rangeLow = rangeLow,
            rangeHigh = rangeHigh,
            isTightRange = isTightRange,
            mirrorRatio = mirrorRatio,
            mirrorPassed = mirrorPassed,
            qfl = qflResult,
            rosPassed = rosPassed,
            normalGap = normalGap,
            inverseGap = inverseGap,
            wick = wickInfo,
            bms = bmsResult,
            trap = trapResult,
            inActiveWindow = inActiveWindow,
            insider = insiderZone,
            vsaPassed = vsaPassed,
            vsaDetail = vsaDetail,
            activeDirection = activeDirection,
            isLong = isLong,
            entryPrice = entryPrice,
            hardSl = hardSl
        )
    }

    internal fun detectGapismAndInverse(
        bars: List<Candle>,
        atr14: Double,
        group: VwapAssetGroup
    ): MmcGapSnapshot {
        val (normal, inverse) = detectGapismPair(bars, atr14, group)
        return inverse ?: normal ?: MmcGapSnapshot(
            type = MmcGapType.NONE,
            zoneLow = bars.last().low,
            zoneHigh = bars.last().high,
            gapSizePct = 0.0,
            startIndex = bars.lastIndex,
            summary = "No unfilled gap / IFVG"
        )
    }

    private fun detectGapismPair(
        bars: List<Candle>,
        atr14: Double,
        group: VwapAssetGroup
    ): Pair<MmcGapSnapshot?, MmcGapSnapshot?> {
        val last = bars.last()
        val prev = bars[bars.lastIndex - 1]
        val minGap = atr14 * 0.15

        var latestGap: MmcGapSnapshot? = null
        var inverseGap: MmcGapSnapshot? = null
        val startIdx = max(2, bars.lastIndex - 18)
        for (i in bars.lastIndex downTo startIdx) {
            val c1 = bars[i - 2]
            val c3 = bars[i]
            if (c3.low - c1.high >= minGap) {
                val low = c1.high
                val high = c3.low
                val pct = ((high - low) / last.close.coerceAtLeast(1e-9)) * 100.0
                val brokenBelow = (i < bars.lastIndex) && last.close < low &&
                    prev.close <= high + atr14 * 0.25
                if (brokenBelow && inverseGap == null) {
                    inverseGap = MmcGapSnapshot(
                        type = MmcGapType.INVERSE_BEARISH,
                        zoneLow = low,
                        zoneHigh = high,
                        gapSizePct = pct,
                        startIndex = i - 2,
                        flippedToPolarity = MmcDirection.BEARISH,
                        summary = String.format(Locale.US, "Bull void broken → resistance (%.2f%%)", pct)
                    )
                } else if (latestGap == null) {
                    latestGap = MmcGapSnapshot(
                        type = MmcGapType.BULLISH_FVG,
                        zoneLow = low,
                        zoneHigh = high,
                        gapSizePct = pct,
                        startIndex = i - 2,
                        flippedToPolarity = null,
                        summary = String.format(Locale.US, "Bullish FVG void (%.2f%%)", pct)
                    )
                }
            }
            if (c1.low - c3.high >= minGap) {
                val low = c3.high
                val high = c1.low
                val pct = ((high - low) / last.close.coerceAtLeast(1e-9)) * 100.0
                val brokenAbove = (i < bars.lastIndex) && last.close > high &&
                    prev.close >= low - atr14 * 0.25
                if (brokenAbove && inverseGap == null) {
                    inverseGap = MmcGapSnapshot(
                        type = MmcGapType.INVERSE_BULLISH,
                        zoneLow = low,
                        zoneHigh = high,
                        gapSizePct = pct,
                        startIndex = i - 2,
                        flippedToPolarity = MmcDirection.BULLISH,
                        summary = String.format(Locale.US, "Bear void broken → support (%.2f%%)", pct)
                    )
                } else if (latestGap == null) {
                    latestGap = MmcGapSnapshot(
                        type = MmcGapType.BEARISH_FVG,
                        zoneLow = low,
                        zoneHigh = high,
                        gapSizePct = pct,
                        startIndex = i - 2,
                        flippedToPolarity = null,
                        summary = String.format(Locale.US, "Bearish FVG void (%.2f%%)", pct)
                    )
                }
            }
            if (inverseGap != null && latestGap != null) break
        }

        if (group != VwapAssetGroup.CRYPTO) {
            for (i in bars.lastIndex downTo max(1, bars.lastIndex - 15)) {
                val cur = bars[i]
                val pre = bars[i - 1]
                val dCur: LocalDate = cur.timestamp.atZone(IST).toLocalDate()
                val dPre: LocalDate = pre.timestamp.atZone(IST).toLocalDate()
                if (dCur != dPre) {
                    val gapSize = abs(cur.open - pre.close)
                    val gapPct = (gapSize / pre.close.coerceAtLeast(1e-9)) * 100.0
                    if (gapSize >= atr14 * 0.4 && gapPct >= 0.15) {
                        val isUpGap = cur.open > pre.close
                        val zoneLow = min(pre.close, cur.open)
                        val zoneHigh = max(pre.close, cur.open)
                        val filledInverse = (isUpGap && last.close < pre.close) || (!isUpGap && last.close > pre.close)
                        if (filledInverse) {
                            inverseGap = MmcGapSnapshot(
                                type = if (isUpGap) MmcGapType.INVERSE_BEARISH else MmcGapType.INVERSE_BULLISH,
                                zoneLow = zoneLow,
                                zoneHigh = zoneHigh,
                                gapSizePct = gapPct,
                                startIndex = i,
                                flippedToPolarity = if (isUpGap) MmcDirection.BEARISH else MmcDirection.BULLISH,
                                summary = String.format(Locale.US, "Session gap inverted %.2f%%", gapPct)
                            )
                        } else {
                            val priorWindow = bars.subList(max(0, i - 10), i)
                            val pHigh = priorWindow.maxOf { it.high }
                            val pLow = priorWindow.minOf { it.low }
                            val gType = when {
                                (isUpGap && cur.open > pHigh) || (!isUpGap && cur.open < pLow) -> MmcGapType.BREAKAWAY
                                gapPct >= 1.2 -> MmcGapType.EXHAUSTION
                                gapPct >= 0.45 -> MmcGapType.CONTINUATION
                                else -> MmcGapType.COMMON
                            }
                            latestGap = MmcGapSnapshot(
                                type = gType,
                                zoneLow = zoneLow,
                                zoneHigh = zoneHigh,
                                gapSizePct = gapPct,
                                startIndex = i,
                                flippedToPolarity = null,
                                summary = String.format(Locale.US, "%s %.2f%% (%s)", gType.label, gapPct, if (isUpGap) "↑" else "↓")
                            )
                        }
                    }
                    break
                }
            }
        }

        return latestGap to inverseGap
    }

    private data class QflResult(val level: Double?, val bias: MmcDirection?, val detail: String, val barIndex: Int = 0)

    private fun detectQfl(bars: List<Candle>, avgVol: Double, atr14: Double): QflResult {
        val last = bars.last()
        val searchEnd = max(1, bars.lastIndex - 3)
        val searchStart = max(1, bars.lastIndex - 26)
        var bestIdx = -1
        var bestVol = 0.0
        for (i in searchStart until searchEnd) {
            val b = bars[i]
            val body = abs(b.close - b.open)
            if (b.volume >= avgVol * 1.25 && body >= atr14 * 0.45 && b.volume > bestVol) {
                bestVol = b.volume
                bestIdx = i
            }
        }
        if (bestIdx < 0) return QflResult(null, null, "No high-vol QFL base", 0)
        val origin = bars[bestIdx]
        val qflLevel = origin.open
        val distAtr = abs(last.close - qflLevel) / atr14
        val bias = if (last.close >= qflLevel) MmcDirection.BULLISH else MmcDirection.BEARISH
        val tag = if (distAtr <= 0.75) "Retesting QFL" else "Active QFL"
        return QflResult(
            level = qflLevel,
            bias = if (distAtr <= 1.2) bias else null,
            detail = String.format(Locale.US, "%s %.2f (%.1fx ATR)", tag, qflLevel, distAtr),
            barIndex = bestIdx
        )
    }

    private data class WickInfo(val wickLine50: Double?, val extreme: Double?, val bias: MmcDirection?, val detail: String, val barIndex: Int = 0)

    private fun detectWickLine(bars: List<Candle>, last: Candle, prev: Candle, atr14: Double): WickInfo {
        fun checkBar(b: Candle, idx: Int, label: String): WickInfo? {
            val range = (b.high - b.low).coerceAtLeast(1e-9)
            if (range < atr14 * 0.5) return null
            val bodyHigh = max(b.open, b.close)
            val bodyLow = min(b.open, b.close)
            val upperWick = b.high - bodyHigh
            val lowerWick = bodyLow - b.low
            return when {
                lowerWick / range >= 0.45 -> {
                    val ce50 = b.low + lowerWick * 0.5
                    WickInfo(ce50, b.low, MmcDirection.BULLISH, "$label lower wick 50% CE", idx)
                }
                upperWick / range >= 0.45 -> {
                    val ce50 = b.high - upperWick * 0.5
                    WickInfo(ce50, b.high, MmcDirection.BEARISH, "$label upper wick 50% CE", idx)
                }
                else -> null
            }
        }
        return checkBar(last, bars.lastIndex, "Live")
            ?: checkBar(prev, max(0, bars.lastIndex - 1), "Prior")
            ?: WickInfo(null, null, null, "No ≥45% rejection wick", bars.lastIndex)
    }

    private data class SimpleCheck(val passed: Boolean, val bias: MmcDirection?, val detail: String)

    private fun detectFmAndBms(bars: List<Candle>, last: Candle): SimpleCheck {
        val swingWindow = bars.dropLast(1).takeLast(10)
        val swingHigh = swingWindow.maxOf { it.high }
        val swingLow = swingWindow.minOf { it.low }
        val range = (last.high - last.low).coerceAtLeast(1e-9)
        val bodyRatio = abs(last.close - last.open) / range
        val strongFm = bodyRatio >= 0.55
        return when {
            last.close > swingHigh -> SimpleCheck(
                passed = true,
                bias = MmcDirection.BULLISH,
                detail = "Bullish BMS close > swing high" + if (strongFm) " · Strong FM" else ""
            )
            last.close < swingLow -> SimpleCheck(
                passed = true,
                bias = MmcDirection.BEARISH,
                detail = "Bearish BMS close < swing low" + if (strongFm) " · Strong FM" else ""
            )
            else -> SimpleCheck(false, null, String.format(Locale.US, "Inside structure (FM %.0f%% body)", bodyRatio * 100))
        }
    }

    private fun detectSpringTrapAndCcp(
        last: Candle,
        rangeHigh: Double,
        rangeLow: Double,
        relVol: Double
    ): SimpleCheck {
        val bullSweep = last.low < rangeLow && last.close > rangeLow && last.close > last.open
        val bearSweep = last.high > rangeHigh && last.close < rangeHigh && last.close < last.open
        return when {
            bullSweep -> SimpleCheck(
                passed = true,
                bias = MmcDirection.BULLISH,
                detail = String.format(Locale.US, "Bull Spring Trap + CCP (%.1fx vol)", relVol)
            )
            bearSweep -> SimpleCheck(
                passed = true,
                bias = MmcDirection.BEARISH,
                detail = String.format(Locale.US, "Bear Upthrust + CCP (%.1fx vol)", relVol)
            )
            else -> SimpleCheck(false, null, "No liquidity sweep + CCP")
        }
    }

    private data class InsiderZone(val low: Double?, val high: Double?, val bias: MmcDirection?, val detail: String, val barIndex: Int = 0)

    private fun detectInsiderOrderBlock(bars: List<Candle>, avgVol: Double, atr14: Double): InsiderZone {
        val start = max(1, bars.lastIndex - 15)
        for (i in (bars.lastIndex - 1) downTo start) {
            val prev = bars[i - 1]
            val imp = bars[i]
            val impBody = abs(imp.close - imp.open)
            val volOk = imp.volume >= avgVol * 1.15 || avgVol <= 1.0
            if (impBody >= atr14 * 1.0 && volOk) {
                if (imp.close > imp.open && prev.close < prev.open) {
                    return InsiderZone(prev.low, prev.high, MmcDirection.BULLISH, "Bullish Insider Demand OB", i - 1)
                }
                if (imp.close < imp.open && prev.close > prev.open) {
                    return InsiderZone(prev.low, prev.high, MmcDirection.BEARISH, "Bearish Insider Supply OB", i - 1)
                }
            }
        }
        return InsiderZone(null, null, null, "No fresh Insider OB", 0)
    }

    private fun computeMirrorRatio(bars: List<Candle>): Double {
        if (bars.size < 20) return 1.0
        val mid = bars.size - 10
        val left = bars.subList(max(0, mid - 10), mid)
        val right = bars.subList(mid, bars.size)
        val leftMove = (left.maxOf { it.high } - left.minOf { it.low }).coerceAtLeast(1e-9)
        val rightMove = (right.maxOf { it.high } - right.minOf { it.low }).coerceAtLeast(1e-9)
        return rightMove / leftMove
    }

    private fun detectRosFractal(bars: List<Candle>): Boolean {
        if (bars.size < 16) return false
        fun dirSeq(start: Int): Int =
            bars.subList(start, start + 3).count { it.close >= it.open }
        return dirSeq(bars.size - 3) == dirSeq(bars.size - 9) &&
            dirSeq(bars.size - 6) != dirSeq(bars.size - 3)
    }

    internal fun runBarReplayValidation(
        bars: List<Candle>,
        mode: MmcTradingMode,
        atr14: Double,
        commissionPct: Double = 0.03
    ): MmcReplaySummary {
        if (bars.size < 28) return MmcReplaySummary()
        var wins = 0
        var losses = 0
        var winRTotal = 0.0
        var netPct = 0.0
        var curLossStreak = 0
        var maxLossStreak = 0
        var i = 16
        while (i < bars.lastIndex - 3) {
            val winBars = bars.subList(i - 12, i)
            val rHigh = winBars.maxOf { it.high }
            val rLow = winBars.minOf { it.low }
            val bar = bars[i]
            val bullSignal = (bar.low < rLow && bar.close > rLow && bar.close > bar.open) || bar.close > rHigh
            val bearSignal = (bar.high > rHigh && bar.close < rHigh && bar.close < bar.open) || bar.close < rLow
            if (!bullSignal && !bearSignal) {
                i++
                continue
            }
            val isLong = bullSignal
            val entry = bar.close
            val rawSl = if (isLong) bar.low - atr14 * mode.atrBufferMult else bar.high + atr14 * mode.atrBufferMult
            val risk = abs(entry - rawSl).coerceAtLeast(atr14 * 0.4)
            val target = if (isLong) entry + risk * mode.defaultRr else entry - risk * mode.defaultRr
            val feeR = ((entry * commissionPct / 100.0) * 2.0) / risk

            var exitR = 0.0
            var exitPrice = entry
            var exitIdx = min(bars.lastIndex, i + 6)
            for (j in (i + 1)..exitIdx) {
                val f = bars[j]
                if (isLong) {
                    if (f.low <= rawSl) {
                        exitR = -1.0
                        exitPrice = rawSl
                        exitIdx = j
                        break
                    }
                    if (f.high >= target) {
                        exitR = mode.defaultRr
                        exitPrice = target
                        exitIdx = j
                        break
                    }
                } else {
                    if (f.high >= rawSl) {
                        exitR = -1.0
                        exitPrice = rawSl
                        exitIdx = j
                        break
                    }
                    if (f.low <= target) {
                        exitR = mode.defaultRr
                        exitPrice = target
                        exitIdx = j
                        break
                    }
                }
                if (j == exitIdx) {
                    exitPrice = f.close
                    exitR = (if (isLong) (exitPrice - entry) else (entry - exitPrice)) / risk
                }
            }
            val netR = exitR - feeR
            if (netR >= 0.0) {
                wins++
                winRTotal += netR
                curLossStreak = 0
            } else {
                losses++
                curLossStreak++
                maxLossStreak = max(maxLossStreak, curLossStreak)
            }
            val rawRetPct = ((if (isLong) (exitPrice - entry) else (entry - exitPrice)) / entry.coerceAtLeast(1e-9)) * 100.0
            netPct += (rawRetPct - commissionPct * 2.0)
            i = exitIdx + 1
        }
        val total = wins + losses
        if (total == 0) return MmcReplaySummary()
        val wr = wins.toDouble() / total
        val lr = losses.toDouble() / total
        val avgWinR = if (wins > 0) winRTotal / wins else 0.0
        val expectancy = (wr * avgWinR) - (lr * 1.0)
        return MmcReplaySummary(
            trades = total,
            wins = wins,
            losses = losses,
            winRatePct = wr * 100.0,
            avgWinR = avgWinR,
            expectancyR = expectancy,
            netReturnPct = netPct,
            maxConsecutiveLosses = maxLossStreak,
            cooloffTriggered = maxLossStreak >= mode.maxLossesBeforeCooloff
        )
    }

    internal fun computeAtr(bars: List<Candle>, period: Int): Double {
        if (bars.size < 2) return 0.0
        val trs = ArrayList<Double>(bars.size - 1)
        for (i in 1 until bars.size) {
            val c = bars[i]
            val p = bars[i - 1]
            trs.add(max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close))))
        }
        val slice = trs.takeLast(period.coerceAtLeast(1))
        return if (slice.isNotEmpty()) slice.average() else 0.0
    }
}
