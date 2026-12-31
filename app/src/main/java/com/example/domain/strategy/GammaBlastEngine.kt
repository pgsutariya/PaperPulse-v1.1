package com.example.domain.strategy

import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.engine.RiskMath
import com.example.domain.model.InstrumentType
import com.example.domain.model.OrderSide
import com.example.domain.model.ProductType
import com.example.domain.options.BlastAssetClass
import com.example.domain.options.BlastAssetRegistry
import com.example.domain.options.BlastExecutionVehicle
import com.example.domain.options.ChainExposureSummary
import com.example.domain.options.ChainGreeksEngine
import com.example.domain.options.HybridExecutionRouter
import com.example.domain.options.HybridRouteDecision
import com.example.domain.options.IndexContractRegistry
import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Pure Kotlin Phase-1 Gamma Blast & OI Squeeze Detection, Pricing, and Paper-Execution Engine
 * for Nifty 50 (NSE) and BSE Sensex (BSE) expiry-day options.
 *
 * Mirrors [MicroSlEngine] design so it runs as a completely isolated paper book with:
 * - 5-Factor Gamma Blast Readiness Scorer (0–100 pts, 20 pts per factor)
 * - Hard Gates: 0-DTE/1-DTE check, 13:45–15:05 IST window, <= 0.65% morning compression, spread guard
 * - Realistic dynamic spread expansion + slippage + statutory charges via [RiskMath]
 * - Full-loss 0-DTE sizing: skips entry if `Ask * lotSize > riskBudgetInr`
 * - Exit ladder: -45% Hard SL, +100% Partial (50% book + BE lock), +200% Trail lock, 15:20 IST square-off
 * - 3:00–3:30 PM weighted-average settlement dampening helper for late-session marks
 */
object GammaBlastEngine {

    val IST_ZONE = IndexContractRegistry.IST_ZONE
    val WINDOW_START: LocalTime = LocalTime.of(13, 45)
    val WINDOW_END: LocalTime = LocalTime.of(15, 5)
    val SETTLEMENT_VWAP_START: LocalTime = LocalTime.of(15, 0)
    val MANDATORY_SQUAREOFF: LocalTime = LocalTime.of(15, 20)

    const val MAX_MORNING_RANGE_PCT: Double = 0.0065 // 0.65%
    const val FULL_SCORE_RANGE_PCT: Double = 0.0045 // 0.45%
    const val MIN_READINESS_SCORE: Int = 80
    const val MIN_GAMMA_DTE_MINUTES: Double = 15.0 // Block final 15 mins (3:15–3:30 PM VWAP trap)
    const val MAX_TRADES_PER_SYM_DAY: Int = 2
    const val MAX_LOSSES_PER_SYM_DAY: Int = 1

    const val HARD_SL_PCT: Double = -0.45      // baseline fallback; live entries use dynamic regime/IV/DTE SL
    const val PARTIAL_T1_PCT: Double = 1.00    // baseline fallback; live entries use dynamic T1
    const val TRAIL_START_PCT: Double = 2.00   // baseline fallback; live entries use dynamic trail activation
    const val TRAIL_GIVEBACK_FRAC: Double = 0.30 // baseline fallback; live entries use dynamic giveback fraction

    data class DynamicRiskProfile(
        val initialSlPct: Double,
        val targetT1Pct: Double,
        val trailStartPct: Double,
        val trailGivebackFrac: Double
    )

    /**
     * Computes regime-, volatility-, DTE-, and ATR-scaled SL, T1 partial target, and trailing stop
     * parameters for both Options and linear Futures/Perps/FX.
     */
    fun computeDynamicRiskProfile(
        setup: GammaBlastSetup,
        input: GammaBlastMarketInput,
        isFutures: Boolean,
        tradingDaysToExpiry: Int = input.tradingDaysToExpiry,
        assetClass: BlastAssetClass = input.assetClass
    ): DynamicRiskProfile {
        if (isFutures) {
            val atrPct = if (input.atr5m > 0.0 && input.spot > 0.0) (input.atr5m * 1.2) / input.spot else 0.0
            val defaultRiskPct = if (assetClass == BlastAssetClass.FOREX) 0.0035 else 0.0060
            val riskPct = if (atrPct > 0.0) atrPct.coerceIn(0.0020, 0.0150) else defaultRiskPct
            val t1Multiple = when (setup) {
                GammaBlastSetup.CHARM_BLAST -> 1.5
                GammaBlastSetup.VANNA_BLAST, GammaBlastSetup.SKEW_FLIP_BLAST -> 1.8
                GammaBlastSetup.GAMMA_BLAST, GammaBlastSetup.VOMMA_BLAST, GammaBlastSetup.GAMMA_SQUEEZE -> 2.4
                GammaBlastSetup.VEGA_BLAST, GammaBlastSetup.OI_SQUEEZE -> 2.0
            }
            val t1Pct = (riskPct * t1Multiple).coerceIn(0.0040, 0.0360)
            val trailStartPct = (riskPct * t1Multiple * 2.0).coerceIn(0.0080, 0.0720)
            val giveback = when (setup) {
                GammaBlastSetup.CHARM_BLAST -> 0.25
                GammaBlastSetup.GAMMA_BLAST, GammaBlastSetup.VOMMA_BLAST -> 0.35
                else -> 0.30
            }
            return DynamicRiskProfile(
                initialSlPct = -riskPct,
                targetT1Pct = t1Pct,
                trailStartPct = trailStartPct,
                trailGivebackFrac = giveback
            )
        }

        // Options path: scale regime base profile by live ATM IV vs 16% reference + 0-DTE convexity boost
        val (baseSl, baseT1, baseTrail, baseGiveback) = when (setup) {
            GammaBlastSetup.GAMMA_BLAST -> Quad(-0.45, 1.00, 2.00, 0.30)
            GammaBlastSetup.VOMMA_BLAST -> Quad(-0.40, 1.50, 2.60, 0.35)
            GammaBlastSetup.VEGA_BLAST -> Quad(-0.35, 0.80, 1.60, 0.28)
            GammaBlastSetup.VANNA_BLAST -> Quad(-0.32, 0.70, 1.40, 0.26)
            GammaBlastSetup.CHARM_BLAST -> Quad(-0.28, 0.50, 1.00, 0.22)
            GammaBlastSetup.OI_SQUEEZE -> Quad(-0.38, 0.90, 1.80, 0.28)
            GammaBlastSetup.GAMMA_SQUEEZE -> Quad(-0.38, 1.10, 2.20, 0.32)
            GammaBlastSetup.SKEW_FLIP_BLAST -> Quad(-0.32, 0.75, 1.50, 0.26)
        }
        val ivRef = if (input.atmIvDecimal > 0.0) input.atmIvDecimal else 0.16
        val ivFactor = (ivRef / 0.16).coerceIn(0.75, 1.35)
        val zeroDteBoost = if (tradingDaysToExpiry == 0 && assetClass == BlastAssetClass.INDICES && setup != GammaBlastSetup.CHARM_BLAST) 1.10 else 1.0

        return DynamicRiskProfile(
            initialSlPct = (baseSl * ivFactor.coerceIn(0.85, 1.15)).coerceIn(-0.50, -0.22),
            targetT1Pct = (baseT1 * ivFactor * zeroDteBoost).coerceIn(0.45, 2.00),
            trailStartPct = (baseTrail * ivFactor * zeroDteBoost).coerceIn(0.90, 3.20),
            trailGivebackFrac = baseGiveback.coerceIn(0.20, 0.38)
        )
    }

    private data class Quad(val a: Double, val b: Double, val c: Double, val d: Double)

    private const val BASE_SLIPPAGE_TICKS = 1
    private val ISO_FMT: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME
    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    private val ID_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US)

    fun roundToTick(value: Double, tick: Double = 0.05): Double {
        if (!value.isFinite()) return 0.0
        val rounded = round(value / tick) * tick
        return BigDecimal.valueOf(rounded).setScale(2, RoundingMode.HALF_UP).toDouble()
    }

    /**
     * Evaluates all Hard Gates and the 5-Factor Gamma Blast Readiness Score (0–100) for a snapshot.
     */
    fun evaluateReadiness(
        input: GammaBlastMarketInput,
        now: ZonedDateTime = ZonedDateTime.now(IST_ZONE),
        allow1DteMode: Boolean = false,
        bypassWindowForSim: Boolean = false
    ): GammaBlastReadiness {
        val ist = now.withZoneSameInstant(IST_ZONE)
        val localTime = ist.toLocalTime()
        val spec = BlastAssetRegistry.specFor(input.symbol, ist.toLocalDate())
        val summary = input.exposure
        val expectedMovePct = input.atmIvDecimal * sqrt(
            ChainGreeksEngine.sessionMinutesFor(spec.segment) / ChainGreeksEngine.annualMinutesFor(spec.segment)
        )
        val compressionCapPct = if (spec.assetClass == BlastAssetClass.INDICES) {
            MAX_MORNING_RANGE_PCT
        } else {
            max(0.0040, expectedMovePct * 0.65)
        }
        val minutesToExpiry = summary?.minutesRemaining ?: if (input.tradingDaysToExpiry == 0) {
            when {
                spec.is24x7 -> max(1.0, java.time.temporal.ChronoUnit.SECONDS.between(localTime, LocalTime.of(23, 59, 59)) / 60.0)
                spec.sessionCloseIst.isBefore(spec.sessionOpenIst) -> {
                    // Overnight IST session (e.g., US stocks 19:00–01:30 IST)
                    if (localTime.isBefore(spec.sessionCloseIst)) {
                        max(1.0, java.time.temporal.ChronoUnit.SECONDS.between(localTime, spec.sessionCloseIst) / 60.0)
                    } else if (!localTime.isBefore(spec.sessionOpenIst)) {
                        max(1.0, java.time.temporal.ChronoUnit.SECONDS.between(localTime, LocalTime.MAX) / 60.0 + spec.sessionCloseIst.toSecondOfDay() / 60.0)
                    } else {
                        ChainGreeksEngine.sessionMinutesFor(spec.segment)
                    }
                }
                else -> max(1.0, java.time.temporal.ChronoUnit.SECONDS.between(localTime, spec.sessionCloseIst) / 60.0)
            }
        } else {
            input.tradingDaysToExpiry * ChainGreeksEngine.sessionMinutesFor(spec.segment)
        }

        val dteOk = if (!spec.supportsOptionsChain || spec.is24x7) true
        else if (allow1DteMode) input.tradingDaysToExpiry <= 1 else input.tradingDaysToExpiry == 0
        val notLateTrap = bypassWindowForSim || spec.is24x7 ||
            (spec.assetClass != BlastAssetClass.INDICES && spec.assetClass != BlastAssetClass.MCX) ||
            input.tradingDaysToExpiry > 0 ||
            minutesToExpiry >= MIN_GAMMA_DTE_MINUTES
        val inAssetSession = BlastAssetRegistry.isInSession(spec, ist)
        val windowOk = bypassWindowForSim || if (spec.assetClass == BlastAssetClass.INDICES) {
            !localTime.isBefore(WINDOW_START) && !localTime.isAfter(WINDOW_END) && notLateTrap
        } else if (spec.assetClass == BlastAssetClass.MCX) {
            inAssetSession && notLateTrap
        } else {
            inAssetSession
        }
        val compressionOk = input.morningRangePct <= compressionCapPct
        val spreadOk = input.estimatedSpreadPct <= spec.maxSpreadPct
        val liqOk = !spec.supportsOptionsChain || input.atmStrikeOi >= spec.minStrikeOi || summary == null

        val winLabel = when {
            spec.assetClass == BlastAssetClass.INDICES -> "13:45–15:05 IST"
            spec.assetClass == BlastAssetClass.MCX -> "09:00–23:30 IST"
            spec.is24x7 -> "24/7 Live"
            else -> "Session Live"
        }
        val cmpLabel = if (spec.assetClass == BlastAssetClass.INDICES) {
            "Range ≤ ${fmt2(compressionCapPct * 100.0)}%"
        } else {
            "Range ≤ 0.65×EM (${fmt2(compressionCapPct * 100.0)}%)"
        }
        val hardGates = listOf(
            GammaGateStatus("DTE", if (allow1DteMode) "0–1 DTE" else "Expiry", dteOk, if (!spec.supportsOptionsChain) "FUT" else "${input.tradingDaysToExpiry}d"),
            GammaGateStatus("WIN", winLabel, windowOk, if (!notLateTrap) "${localTime.format(DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH))} (<15m)" else localTime.format(DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH))),
            GammaGateStatus("CMP", cmpLabel, compressionOk, "${fmt2(input.morningRangePct * 100.0)}%"),
            GammaGateStatus("SPR", "Spread ≤ ${fmt1(spec.maxSpreadPct)}%", spreadOk && liqOk, "${fmt2(input.estimatedSpreadPct)}%")
        )
        val allGatesPass = hardGates.all { it.passed }

        // Factor 1: Range Compression Tightness (20 pts) normalized to compressionCapPct
        val fullScoreCap = compressionCapPct * (FULL_SCORE_RANGE_PCT / MAX_MORNING_RANGE_PCT)
        val f1Range = when {
            input.morningRangePct <= fullScoreCap -> 20
            input.morningRangePct >= compressionCapPct -> 0
            else -> {
                val frac = (compressionCapPct - input.morningRangePct) / max(0.0001, compressionCapPct - fullScoreCap)
                (frac * 20.0).toInt().coerceIn(0, 20)
            }
        }

        // Factor 2: OI Wall Proximity & Straddle Pin (20 pts)
        val nearestPinDistPct = if (summary != null && input.spot > 0.0) {
            val dPin = abs(input.spot - summary.straddlePinStrike) / input.spot
            val dCall = abs(input.spot - summary.maxCallOiStrike) / input.spot
            val dPut = abs(input.spot - summary.maxPutOiStrike) / input.spot
            min(dPin, min(dCall, dPut))
        } else 0.0025
        val f2Pin = when {
            nearestPinDistPct <= 0.0015 -> 20
            nearestPinDistPct <= 0.0030 -> 14
            nearestPinDistPct <= 0.0050 -> 8
            else -> 0
        }

        // Factor 3: Intraday IV & VIX Expansion over 15m (20 pts)
        val f3Iv = when {
            input.ivChange15mPct >= 1.5 -> 20
            input.ivChange15mPct >= 0.8 -> 14
            input.ivChange15mPct >= 0.2 -> 8
            input.ivChange15mPct > -0.2 -> 4
            else -> 0
        }

        // Factor 4: Breakout Candle Confirmation (20 pts)
        val rangeBreakDir = when {
            input.morningHigh > 0.0 && input.spot > input.morningHigh -> 1
            input.morningLow > 0.0 && input.spot < input.morningLow -> -1
            input.move15m > 0.0 -> 1
            input.move15m < 0.0 -> -1
            else -> 0
        }
        val brokeRange = (input.morningHigh > 0.0 && input.spot > input.morningHigh) ||
            (input.morningLow > 0.0 && input.spot < input.morningLow)
        val bodyStrong = input.candleBodyRatio >= 0.60
        val volSurge = input.volumeRatio >= 1.35
        val f4Breakout = (if (brokeRange) 10 else if (abs(input.move15m) >= input.spot * 0.0018) 6 else 0) +
            (if (bodyStrong) 5 else 2) +
            (if (volSurge) 5 else 0)

        // Factor 5: Net Dealer GEX & OI Flow Alignment (20 pts)
        val nearOrShortGamma = summary?.zeroGammaFlip?.let { flip ->
            val belowFlip = input.spot <= flip
            val nearFlip = abs(input.spot - flip) / input.spot <= 0.0025
            belowFlip || nearFlip
        } ?: (input.oiFlow != 0.0)
        val oiAligned = (rangeBreakDir > 0 && input.oiFlow >= 0.10) ||
            (rangeBreakDir < 0 && input.oiFlow <= -0.10)
        val f5Gex = (if (nearOrShortGamma) 10 else 4) +
            (if (oiAligned) 10 else if (abs(input.oiFlow) >= 0.05) 5 else 0)

        val factors = listOf(
            GammaScoreFactor("Range Tightness", f1Range, 20, "Range ${fmt2(input.morningRangePct * 100.0)}% / ${fmt2(compressionCapPct * 100.0)}%"),
            GammaScoreFactor("OI Wall / Pin", f2Pin, 20, "Dist ${fmt2(nearestPinDistPct * 100.0)}%"),
            GammaScoreFactor("IV 15m Expansion", f3Iv, 20, "${signedPct(input.ivChange15mPct)}"),
            GammaScoreFactor("Breakout Candle", f4Breakout.coerceIn(0, 20), 20, "Body ${fmt0(input.candleBodyRatio * 100)}% • Vol ${fmt1(input.volumeRatio)}×"),
            GammaScoreFactor("GEX & OI Flow", f5Gex.coerceIn(0, 20), 20, "Flow ${signed2(input.oiFlow)}")
        )
        val totalScore = factors.sumOf { it.points }.coerceIn(0, 100)

        // Phase 2/3 Master Regime Arbitrator: score all 8 Blast types independently
        val regimeSignals = evaluateAllRegimes(
            input = input,
            ist = ist,
            gammaScore = totalScore,
            gammaGatesPass = allGatesPass,
            rangeBreakDir = rangeBreakDir,
            dteOk = dteOk,
            windowOk = windowOk,
            spreadOk = spreadOk,
            allow1DteMode = allow1DteMode,
            bypassWindowForSim = bypassWindowForSim,
            minutesToExpiry = minutesToExpiry
        )

        val liqFactor = (1.0 - (input.estimatedSpreadPct / max(0.5, spec.maxSpreadPct) * 0.30)).coerceIn(0.70, 1.0)
        val arbitration = arbitrateActiveRegimes(
            signals = regimeSignals,
            input = input,
            minutesToExpiry = minutesToExpiry,
            liquidityQualityFactor = liqFactor
        )
        val dominant = arbitration.dominant

        val suggestedSetup: GammaBlastSetup? = dominant?.setup
        val direction = dominant?.direction ?: rangeBreakDir

        val atmPrem = summary?.atmStraddleInr?.div(2.0) ?: input.estimatedAtmPremium
        val inSweetSpot = atmPrem in spec.sweetSpotLow..spec.sweetSpotHigh
        val route = input.executionRoute ?: HybridExecutionRouter.route(
            spec = spec,
            spot = input.spot,
            direction = direction,
            setup = suggestedSetup,
            hasLiveOptionChain = input.hasLiveOptionChain || summary != null,
            estimatedSpreadPct = input.estimatedSpreadPct,
            atmStrikeOi = input.atmStrikeOi
        )

        return GammaBlastReadiness(
            symbol = input.symbol.uppercase(Locale.US),
            totalScore = totalScore,
            allGatesPass = allGatesPass,
            factors = factors,
            hardGates = hardGates,
            triggeredSetup = suggestedSetup,
            direction = direction,
            inSweetSpotBand = inSweetSpot,
            sweetSpotBandLabel = "${spec.currencySymbol}${fmt1(spec.sweetSpotLow)}–${spec.currencySymbol}${fmt1(spec.sweetSpotHigh)}",
            estimatedAtmPremium = atmPrem,
            regimeSignals = regimeSignals,
            dominantRegime = dominant,
            executionRoute = route,
            suppressedRegimes = arbitration.suppressed,
            arbitrationWindowLabel = arbitration.windowLabel
        )
    }

    /**
     * Scores all 8 Blast Regimes independently using exact live Greeks, rolling 15m deltas,
     * time-of-day windows, and OI positioning proxies.
     */
    fun evaluateAllRegimes(
        input: GammaBlastMarketInput,
        ist: ZonedDateTime,
        gammaScore: Int,
        gammaGatesPass: Boolean,
        rangeBreakDir: Int,
        dteOk: Boolean,
        windowOk: Boolean,
        spreadOk: Boolean,
        allow1DteMode: Boolean,
        bypassWindowForSim: Boolean,
        minutesToExpiry: Double = if (input.tradingDaysToExpiry == 0) 90.0 else {
            val seg = BlastAssetRegistry.specFor(input.symbol, ist.toLocalDate()).segment
            input.tradingDaysToExpiry * ChainGreeksEngine.sessionMinutesFor(seg)
        }
    ): List<BlastRegimeSignal> {
        val localTime = ist.toLocalTime()
        val spec = BlastAssetRegistry.specFor(input.symbol, ist.toLocalDate())
        val summary = input.exposure
        val isWeekendOrClose = ist.dayOfWeek == java.time.DayOfWeek.FRIDAY || input.tradingDaysToExpiry == 0
        val isMcx = spec.assetClass == BlastAssetClass.MCX
        val charmStart = if (isMcx) LocalTime.of(21, 30) else LocalTime.of(13, 30)
        val charmEnd = if (isMcx) LocalTime.of(23, 20) else MANDATORY_SQUAREOFF
        val inFinalTwoHours = bypassWindowForSim || (!localTime.isBefore(charmStart) && !localTime.isAfter(charmEnd))
        val notLateTrap = bypassWindowForSim ||
            (spec.assetClass != BlastAssetClass.INDICES && !isMcx) ||
            input.tradingDaysToExpiry > 0 ||
            minutesToExpiry >= MIN_GAMMA_DTE_MINUTES

        // 1. Gamma Blast (0-DTE ATM / 1-OTM Option) — block final 15 min settlement VWAP trap
        val gammaStatus = when {
            !notLateTrap -> BlastRegimeStatus.OFF_WINDOW
            gammaGatesPass && gammaScore >= MIN_READINESS_SCORE && rangeBreakDir != 0 -> BlastRegimeStatus.TRIGGERED
            dteOk && gammaScore >= 60 -> BlastRegimeStatus.ARMED
            dteOk || allow1DteMode -> BlastRegimeStatus.WATCH
            else -> BlastRegimeStatus.OFF_WINDOW
        }
        val gammaSig = BlastRegimeSignal(
            setup = GammaBlastSetup.GAMMA_BLAST,
            score = gammaScore,
            direction = rangeBreakDir,
            status = gammaStatus,
            rationale = when {
                !notLateTrap -> if (isMcx) "Blocked: final 15m MCX close trap (23:15–23:30 IST)" else "Blocked: final 15m settlement VWAP distortion trap"
                gammaGatesPass -> "Gates clear · Score $gammaScore/100"
                isMcx -> "Needs 0-DTE, 09:00–23:30 IST & tight range"
                else -> "Needs 0-DTE, 13:45–15:05 IST & tight range"
            }
        )

        // 2. Vega Blast (OTM Strangle / Longer-DTE Option) — requires DTE >= 1 & coiled IV when known
        val coiledIvOk = input.ivRankPct == null || input.ivRankPct <= 40.0
        val vixSpikePts = when {
            input.vixChange15mPct >= 4.0 -> 45
            input.vixChange15mPct >= 2.0 -> 32
            input.vixChange15mPct >= 1.0 -> 18
            else -> 6
        }
        val ivJumpPts = when {
            input.ivChange15mPct >= 3.0 -> 35
            input.ivChange15mPct >= 1.5 -> 24
            input.ivChange15mPct >= 0.5 -> 12
            else -> 4
        }
        val vegaDtePts = if (input.tradingDaysToExpiry in 3..30) 20 else if (input.tradingDaysToExpiry in 1..2) 12 else 4
        val vegaScore = (vixSpikePts + ivJumpPts + vegaDtePts).coerceIn(0, 100)
        val vegaDir = if (input.move15m < 0.0) -1 else 1
        val vegaDteOk = input.tradingDaysToExpiry >= 1 || input.assetClass == BlastAssetClass.CRYPTO || input.assetClass == BlastAssetClass.FOREX
        val vegaStatus = when {
            vegaScore >= 75 && spreadOk && vegaDteOk && coiledIvOk && input.ivChange15mPct > 0.0 -> BlastRegimeStatus.TRIGGERED
            vegaScore >= 50 -> BlastRegimeStatus.ARMED
            else -> BlastRegimeStatus.WATCH
        }
        val vegaSig = BlastRegimeSignal(
            setup = GammaBlastSetup.VEGA_BLAST,
            score = vegaScore,
            direction = vegaDir,
            status = vegaStatus,
            rationale = "ΔVIX ${signedPct(input.vixChange15mPct)} · ΔIV ${signedPct(input.ivChange15mPct)} · DTE ${input.tradingDaysToExpiry}d${if (!coiledIvOk) " (IV high)" else ""}"
        )

        // 3. Vanna Blast (Post-panic IV crush + spot recovery + VWAP reclaim + positive VEX)
        val ivCrushPts = when {
            input.ivChange15mPct <= -4.0 -> 45
            input.ivChange15mPct <= -2.0 -> 36
            input.ivChange15mPct <= -1.0 -> 26
            input.ivChange15mPct <= -0.5 -> 14
            else -> 4
        }
        val reboundPts = when {
            input.spot > 0.0 && input.move15m / input.spot >= 0.0020 -> 35
            input.move15m > 0.0 -> 20
            else -> 5
        }
        val netVex = summary?.totalNetVexCr ?: 0.0
        val vexPts = if (netVex > 0.0) 20 else if (summary == null) 12 else 0
        val vannaScore = (ivCrushPts + reboundPts + vexPts).coerceIn(0, 100)
        val vwapOk = input.aboveVwap != false
        val vexOk = summary == null || netVex >= 0.0
        val vannaStatus = when {
            vannaScore >= 75 && input.ivChange15mPct <= -1.0 && input.move15m > 0.0 && vwapOk && vexOk -> BlastRegimeStatus.TRIGGERED
            vannaScore >= 50 -> BlastRegimeStatus.ARMED
            else -> BlastRegimeStatus.WATCH
        }
        val vannaSig = BlastRegimeSignal(
            setup = GammaBlastSetup.VANNA_BLAST,
            score = vannaScore,
            direction = 1,
            status = vannaStatus,
            rationale = "ΔIV ${signedPct(input.ivChange15mPct)} · 15m ${signed2(input.move15m)} pt · VEX ${summary?.let { signed1(it.totalNetVexCr) } ?: "—"} Cr${if (!vwapOk) " · <VWAP" else ""}"
        )

        // 4. Charm Blast (Final 2 hours pre-weekend / expiry, pinning toward max OI)
        val pinDistPct = if (summary != null && input.spot > 0.0) abs(input.spot - summary.straddlePinStrike) / input.spot else 0.01
        val charmTimePts = if (inFinalTwoHours && isWeekendOrClose) 40 else if (inFinalTwoHours) 20 else 5
        val charmPinPts = when {
            pinDistPct <= 0.0015 -> 35
            pinDistPct <= 0.0035 -> 22
            else -> 8
        }
        val charmRangePts = if (input.morningRangePct <= 0.0065) 25 else if (input.morningRangePct <= 0.010) 14 else 4
        val charmScore = (charmTimePts + charmPinPts + charmRangePts).coerceIn(0, 100)
        val charmDir = if (summary != null && summary.straddlePinStrike < input.spot) -1 else 1
        val charmStatus = when {
            charmScore >= 80 && inFinalTwoHours && isWeekendOrClose -> BlastRegimeStatus.TRIGGERED
            charmScore >= 55 && inFinalTwoHours -> BlastRegimeStatus.ARMED
            !inFinalTwoHours -> BlastRegimeStatus.OFF_WINDOW
            else -> BlastRegimeStatus.WATCH
        }
        val charmSig = BlastRegimeSignal(
            setup = GammaBlastSetup.CHARM_BLAST,
            score = charmScore,
            direction = charmDir,
            status = charmStatus,
            rationale = "Pin ${summary?.let { fmt0(it.straddlePinStrike) } ?: "—"} (${fmt2(pinDistPct * 100)}%) · CEX ${summary?.let { signed1(it.totalNetCexCr) } ?: "—"} Cr"
        )

        // 5. Vomma Blast (Extreme tail shock / butterfly curvature spike)
        // HARD IV-CRUSH GUARD: Never fire Vomma when ATM IV is flat or crushing (negative-control trap fix!)
        val bfExpanded = input.butterflyChangePct >= 25.0 || input.butterflyZScore >= 2.0
        val volOfVolPts = when {
            bfExpanded -> 40
            input.volOfVolPct >= 4.0 -> 36
            input.volOfVolPct >= 2.2 -> 24
            input.volOfVolPct >= 1.2 -> 14
            else -> 5
        }
        val tailRangePts = when {
            input.morningRangePct >= 0.016 -> 30
            input.morningRangePct >= 0.010 -> 18
            else -> 8
        }
        val ivRisingPts = when {
            input.ivChange15mPct >= 1.5 -> 30
            input.ivChange15mPct > 0.0 -> 18
            else -> 0
        }
        val vommaScore = (volOfVolPts + tailRangePts + ivRisingPts).coerceIn(0, 100)
        val vommaDir = if (input.move15m < 0.0) -1 else 1
        val vommaStatus = when {
            input.ivChange15mPct <= 0.0 -> BlastRegimeStatus.WATCH // Hard reject IV-crush trap
            vommaScore >= 76 && (bfExpanded || input.volOfVolPct >= 2.2) && input.ivChange15mPct > 0.0 -> BlastRegimeStatus.TRIGGERED
            vommaScore >= 52 -> BlastRegimeStatus.ARMED
            else -> BlastRegimeStatus.WATCH
        }
        val vommaSig = BlastRegimeSignal(
            setup = GammaBlastSetup.VOMMA_BLAST,
            score = vommaScore,
            direction = vommaDir,
            status = vommaStatus,
            rationale = if (input.ivChange15mPct <= 0.0) {
                "Guarded: ATM IV flat/crushing (${signedPct(input.ivChange15mPct)})"
            } else {
                "BF Δ${signed1(input.butterflyChangePct)}% (Z ${signed1(input.butterflyZScore)}) · Vol/Vol ${fmt1(input.volOfVolPct)}% · Vomma ${summary?.let { signed1(it.totalNetVommaCr) } ?: "—"} Cr"
            }
        )

        // 6. OI Short Squeeze (Breached Call/Put OI wall + 2-bar close + >=6% unwind)
        val callBreach = summary != null && summary.maxCallOiStrike > 0.0 && input.spot > summary.maxCallOiStrike
        val putBreach = summary != null && summary.maxPutOiStrike > 0.0 && input.spot < summary.maxPutOiStrike
        val nearCallWall = summary != null && summary.maxCallOiStrike > 0.0 && abs(input.spot - summary.maxCallOiStrike) / input.spot <= 0.0025
        val nearPutWall = summary != null && summary.maxPutOiStrike > 0.0 && abs(input.spot - summary.maxPutOiStrike) / input.spot <= 0.0025
        val twoBarOk = input.consecutiveWallCloses == null || input.consecutiveWallCloses >= 2
        val unwindPctOk = input.oiUnwindPct == null || input.oiUnwindPct >= 6.0
        val squeezeScore = ((if (callBreach || putBreach) 45 else if (nearCallWall || nearPutWall) 22 else 5) +
            (if ((callBreach && input.callOiUnwind) || (putBreach && input.putOiUnwind)) 35 else if (input.callOiUnwind || input.putOiUnwind) 18 else 5) +
            (if (input.volumeRatio >= 1.35) 20 else if (input.volumeRatio >= 1.15) 12 else 4)).coerceIn(0, 100)
        val squeezeDir = when {
            callBreach || nearCallWall -> 1
            putBreach || nearPutWall -> -1
            else -> rangeBreakDir
        }
        val squeezeStatus = when {
            (callBreach && input.callOiUnwind || putBreach && input.putOiUnwind) &&
                input.volumeRatio >= 1.25 && spreadOk && twoBarOk && unwindPctOk -> BlastRegimeStatus.TRIGGERED
            squeezeScore >= 55 -> BlastRegimeStatus.ARMED
            else -> BlastRegimeStatus.WATCH
        }
        val squeezeSig = BlastRegimeSignal(
            setup = GammaBlastSetup.OI_SQUEEZE,
            score = squeezeScore,
            direction = squeezeDir,
            status = squeezeStatus,
            rationale = when {
                callBreach -> "Above Call Wall ${fmt0(summary!!.maxCallOiStrike)} · Vol ${fmt1(input.volumeRatio)}×${if (!twoBarOk) " (wait 2nd bar)" else ""}"
                putBreach -> "Below Put Wall ${fmt0(summary!!.maxPutOiStrike)} · Vol ${fmt1(input.volumeRatio)}×${if (!twoBarOk) " (wait 2nd bar)" else ""}"
                else -> "Inside OI walls · Vol ${fmt1(input.volumeRatio)}×"
            }
        )

        // 7. Gamma Squeeze (Sustained OTM call accumulation + rising spot)
        val otmCallAccumPts = when {
            input.otmCallAccumPct >= 10.0 -> 45
            input.otmCallAccumPct >= 4.0 -> 30
            input.otmCallAccumPct >= 1.5 -> 16
            else -> 4
        }
        val upTrendPts = if (input.move15m > 0.0 && input.oiFlow >= 0.0) 30 else if (input.move15m > 0.0) 15 else 4
        val gexLiftPts = if (summary != null && summary.totalNetGexCr > 0.0) 25 else 10
        val gsScore = (otmCallAccumPts + upTrendPts + gexLiftPts).coerceIn(0, 100)
        val gsStatus = when {
            gsScore >= 76 && input.otmCallAccumPct >= 4.0 && input.move15m > 0.0 -> BlastRegimeStatus.TRIGGERED
            gsScore >= 50 -> BlastRegimeStatus.ARMED
            else -> BlastRegimeStatus.WATCH
        }
        val gsSig = BlastRegimeSignal(
            setup = GammaBlastSetup.GAMMA_SQUEEZE,
            score = gsScore,
            direction = 1,
            status = gsStatus,
            rationale = "OTM Call OI ${signedPct(input.otmCallAccumPct)} · 15m ${signed2(input.move15m)} pt"
        )

        // 8. Skew Flip Blast (25-Delta Risk Reversal inversion / Z-score shock — rejects illiquid wings!)
        val effectiveSkew = if (summary != null && summary.hasLiquidWings) summary.skew25dPct else input.putCallSkewPct
        val liquidWingsOk = summary?.hasLiquidWings ?: true
        val absSkewChg = abs(input.skewChange15mPct)
        val absSkewZ = abs(input.skewZScore)
        val skewFlipPts = when {
            absSkewZ >= 2.5 || input.skewZeroCross -> 50
            absSkewChg >= 2.0 || absSkewZ >= 1.8 -> 42
            absSkewChg >= 1.0 -> 32
            absSkewChg >= 0.5 -> 18
            else -> 5
        }
        val extremeSkewPts = when {
            abs(effectiveSkew) >= 3.5 || input.skewZeroCross -> 30
            abs(effectiveSkew) >= 2.0 -> 18
            else -> 6
        }
        val revPts = if (input.candleBodyRatio >= 0.55) 20 else 8
        val skewScore = (skewFlipPts + extremeSkewPts + revPts).coerceIn(0, 100)
        val skewDir = if (input.skewChange15mPct < 0.0 || input.skewZScore < 0.0) 1 else -1 // falling put skew = bullish flip
        val skewStatus = when {
            !liquidWingsOk -> BlastRegimeStatus.WATCH // Reject illiquid deep-OTM wing fakeouts
            skewScore >= 76 && (absSkewChg >= 1.0 || absSkewZ >= 2.0 || input.skewZeroCross) -> BlastRegimeStatus.TRIGGERED
            skewScore >= 50 -> BlastRegimeStatus.ARMED
            else -> BlastRegimeStatus.WATCH
        }
        val skewSig = BlastRegimeSignal(
            setup = GammaBlastSetup.SKEW_FLIP_BLAST,
            score = skewScore,
            direction = skewDir,
            status = skewStatus,
            rationale = if (!liquidWingsOk) {
                "Guarded: illiquid 25Δ wings"
            } else {
                "25Δ RR ${signed2(effectiveSkew)}pp · Δ15m ${signed2(input.skewChange15mPct)}pp · Z ${signed1(input.skewZScore)}${if (input.skewZeroCross) " (0-CROSS)" else ""}"
            }
        )

        return listOf(gammaSig, vegaSig, vannaSig, charmSig, vommaSig, squeezeSig, gsSig, skewSig)
    }

    data class ArbitrationResult(
        val dominant: BlastRegimeSignal?,
        val suppressed: List<GammaBlastSetup>,
        val windowLabel: String
    )

    /**
     * Deterministic 4-Window Priority Orchestrator eliminating conflicting simultaneous trades:
     * - Window A (dte <= 120m): GAMMA > OI_SQUEEZE > SKEW_FLIP > CHARM (suppresses Vomma/Vega near expiry)
     * - Window B (dte > 120m & BF shock): VOMMA > SKEW_FLIP > VEGA > OI_SQUEEZE
     * - Window C (|Z_skew| >= 2.5 or 0-cross): SKEW_FLIP > VANNA > OI_SQUEEZE > VEGA
     * - Window D (Standard non-expiry): VANNA (if crushing) > VEGA (if expanding) > GAMMA_SQUEEZE > OI_SQUEEZE > CHARM
     * Tie-breaker: score * liquidityQualityFactor.
     */
    fun arbitrateActiveRegimes(
        signals: List<BlastRegimeSignal>,
        input: GammaBlastMarketInput,
        minutesToExpiry: Double,
        liquidityQualityFactor: Double = 1.0
    ): ArbitrationResult {
        val triggered = signals.filter { it.status == BlastRegimeStatus.TRIGGERED }
        val isBfShock = input.butterflyZScore >= 2.0 || input.butterflyChangePct >= 25.0
        val isSkewShock = abs(input.skewZScore) >= 2.5 || input.skewZeroCross

        val (windowLabel, precedence, excluded) = when {
            minutesToExpiry <= 120.0 -> Triple(
                "Window A · Expiry (≤120m)",
                listOf(
                    GammaBlastSetup.GAMMA_BLAST,
                    GammaBlastSetup.OI_SQUEEZE,
                    GammaBlastSetup.SKEW_FLIP_BLAST,
                    GammaBlastSetup.CHARM_BLAST,
                    GammaBlastSetup.VANNA_BLAST
                ),
                setOf(GammaBlastSetup.VOMMA_BLAST, GammaBlastSetup.VEGA_BLAST)
            )
            isBfShock -> Triple(
                "Window B · Vol-of-Vol Shock",
                listOf(
                    GammaBlastSetup.VOMMA_BLAST,
                    GammaBlastSetup.SKEW_FLIP_BLAST,
                    GammaBlastSetup.VEGA_BLAST,
                    GammaBlastSetup.OI_SQUEEZE,
                    GammaBlastSetup.GAMMA_SQUEEZE
                ),
                emptySet()
            )
            isSkewShock -> Triple(
                "Window C · Skew Shock",
                listOf(
                    GammaBlastSetup.SKEW_FLIP_BLAST,
                    GammaBlastSetup.VANNA_BLAST,
                    GammaBlastSetup.OI_SQUEEZE,
                    GammaBlastSetup.VEGA_BLAST,
                    GammaBlastSetup.GAMMA_SQUEEZE
                ),
                emptySet()
            )
            else -> Triple(
                "Window D · Standard Non-Expiry",
                if (input.ivChange15mPct <= -1.0) {
                    listOf(
                        GammaBlastSetup.VANNA_BLAST,
                        GammaBlastSetup.OI_SQUEEZE,
                        GammaBlastSetup.GAMMA_SQUEEZE,
                        GammaBlastSetup.SKEW_FLIP_BLAST,
                        GammaBlastSetup.VEGA_BLAST,
                        GammaBlastSetup.CHARM_BLAST
                    )
                } else {
                    listOf(
                        GammaBlastSetup.VEGA_BLAST,
                        GammaBlastSetup.GAMMA_SQUEEZE,
                        GammaBlastSetup.OI_SQUEEZE,
                        GammaBlastSetup.SKEW_FLIP_BLAST,
                        GammaBlastSetup.VANNA_BLAST,
                        GammaBlastSetup.CHARM_BLAST
                    )
                },
                emptySet()
            )
        }

        val eligible = triggered.filterNot { it.setup in excluded }
        if (eligible.isEmpty()) {
            return ArbitrationResult(
                dominant = null,
                suppressed = triggered.map { it.setup },
                windowLabel = windowLabel
            )
        }
        val winner = eligible.minWithOrNull(
            compareBy<BlastRegimeSignal> { sig ->
                val idx = precedence.indexOf(sig.setup)
                if (idx >= 0) idx else Int.MAX_VALUE
            }.thenByDescending { it.score * liquidityQualityFactor }
        )
        val suppressed = triggered.filter { it.setup != winner?.setup }.map { it.setup }
        return ArbitrationResult(dominant = winner, suppressed = suppressed, windowLabel = windowLabel)
    }

    /**
     * Evaluates a live snapshot, manages any open trade (SL, Partial T1, Trail, 15:20 Square-off),
     * or enters a new paper trade if gates & full-loss risk budget pass.
     */
    fun sync(
        trades: List<GammaBlastTrade>,
        input: GammaBlastMarketInput,
        riskBudgetInr: Double = 5_000.0,
        now: ZonedDateTime = ZonedDateTime.now(IST_ZONE),
        allow1DteMode: Boolean = false,
        bypassWindowForSim: Boolean = false,
        enforceDailyLimits: Boolean = true,
        enforceRiskBudget: Boolean = true,
        maxTradesPerSymDay: Int = MAX_TRADES_PER_SYM_DAY,
        maxLossesPerSymDay: Int = MAX_LOSSES_PER_SYM_DAY
    ): GammaBlastSyncResult {
        val sym = input.symbol.trim().uppercase(Locale.US)
        val ist = now.withZoneSameInstant(IST_ZONE)
        val today = ist.format(DATE_FMT)
        val readiness = evaluateReadiness(input, ist, allow1DteMode, bypassWindowForSim)

        if (input.spot <= 0.0 || !input.spot.isFinite()) {
            return GammaBlastSyncResult(trades, null, readiness, "Invalid spot price")
        }

        val mutable = trades.toMutableList()
        val openIdx = mutable.indexOfFirst { it.symbol == sym && it.status == GammaBlastTradeStatus.OPEN }
        if (openIdx >= 0) {
            val prev = mutable[openIdx]
            val updated = manageOpenTrade(prev, input, ist)
            mutable[openIdx] = updated
            val ev = when {
                updated.status == GammaBlastTradeStatus.CLOSED -> GammaBlastEvent(
                    kind = GammaBlastEventKind.EXIT,
                    symbol = sym,
                    setup = updated.setup,
                    summary = "${updated.exitReason} • Net ${signedR(updated.netR)} (${signedInr(updated.netInr)})"
                )
                updated.stage > prev.stage -> GammaBlastEvent(
                    kind = GammaBlastEventKind.TRAIL_STAGE,
                    symbol = sym,
                    setup = updated.setup,
                    summary = "${stageLabel(updated.stage)} • Opt ₹${fmt2(updated.lastMarkOptPx)}${if (updated.halfBooked && !prev.halfBooked) " (50% booked)" else ""}"
                )
                else -> null
            }
            return GammaBlastSyncResult(mutable, ev, readiness)
        }

        // Optional daily caps (user-togglable; default OFF in app preferences)
        if (enforceDailyLimits) {
            val safeMaxTrades = maxTradesPerSymDay.coerceAtLeast(1)
            val safeMaxLosses = maxLossesPerSymDay.coerceAtLeast(1)
            val todayTrades = mutable.filter { it.symbol == sym && it.date == today }
            if (todayTrades.size >= safeMaxTrades) {
                return GammaBlastSyncResult(mutable, null, readiness, "Max $safeMaxTrades trades/day reached for $sym")
            }
            val todayLosses = todayTrades.count { it.status == GammaBlastTradeStatus.CLOSED && it.netR < 0.0 }
            if (todayLosses >= safeMaxLosses) {
                return GammaBlastSyncResult(mutable, null, readiness, "Daily loss stop hit ($todayLosses/$safeMaxLosses for $sym)")
            }
        }

        val setup = readiness.triggeredSetup
            ?: return GammaBlastSyncResult(
                mutable,
                null,
                readiness,
                if (!readiness.allGatesPass) "Hard gates blocked (${readiness.hardGates.filterNot { it.passed }.joinToString { it.code }})"
                else "Score ${readiness.totalScore}/100 < $MIN_READINESS_SCORE threshold"
            )

        val spec = BlastAssetRegistry.specFor(sym, ist.toLocalDate())
        val dir = if (readiness.direction >= 0) 1 else -1
        val route = readiness.executionRoute ?: HybridExecutionRouter.route(
            spec = spec,
            spot = input.spot,
            direction = dir,
            setup = setup,
            hasLiveOptionChain = input.hasLiveOptionChain || input.exposure != null,
            estimatedSpreadPct = input.estimatedSpreadPct,
            atmStrikeOi = input.atmStrikeOi
        )
        val lotSize = input.lotSize.takeIf { it > 0 } ?: spec.fallbackLotSize
        val ts = ist.format(ISO_FMT)
        val ccy = spec.currencySymbol

        val trade = if (route.vehicle == BlastExecutionVehicle.FUTURES) {
            // Hybrid Linear Futures / Perpetual / FX execution path with dynamic ATR risk & R-multiple targets
            val slipPerUnit = roundToTick(input.spot * (spec.futuresFeeBpsPerLeg / 10_000.0), 0.0001)
            val fillEntry = if (dir > 0) input.spot + slipPerUnit else input.spot - slipPerUnit
            val riskProfile = computeDynamicRiskProfile(setup, input, isFutures = true, assetClass = spec.assetClass)
            val riskPct = abs(riskProfile.initialSlPct)
            val slPrice = roundToTick(fillEntry * (1.0 - dir * riskPct), if (input.spot < 10.0) 0.0001 else 0.05)
            val riskPerUnit = max(abs(fillEntry - slPrice), fillEntry * 0.001)
            val unitQty = if (enforceRiskBudget) {
                max(1, (riskBudgetInr / riskPerUnit).toInt()).coerceAtMost(max(lotSize * 10, 1))
            } else {
                max(1, lotSize)
            }
            val qty = if (spec.assetClass == BlastAssetClass.CRYPTO || spec.assetClass == BlastAssetClass.FOREX) {
                unitQty
            } else {
                lotSize
            }
            GammaBlastTrade(
                tradeId = "BL-$sym-${ist.format(ID_FMT)}",
                date = today,
                symbol = sym,
                setup = setup,
                direction = dir,
                status = GammaBlastTradeStatus.OPEN,
                entryTime = ts,
                lastCheckTime = ts,
                readinessScore = readiness.dominantRegime?.score ?: readiness.totalScore,
                entrySpot = input.spot,
                strike = 0,
                optType = if (dir > 0) "FUT-L" else "FUT-S",
                lotSize = lotSize,
                lots = max(1, qty / max(1, lotSize)),
                qty = qty,
                priceSource = "HYBRID_FUTURES",
                entryOptPx = fillEntry,
                entryMidPx = input.spot,
                entrySlippagePerUnit = slipPerUnit,
                peakOptPx = fillEntry,
                activeSlOptPx = slPrice,
                riskBudgetInr = roundToTick(riskPerUnit * qty),
                stage = 0,
                highestStage = 0,
                halfBooked = false,
                lastMarkSpot = input.spot,
                lastMarkOptPx = fillEntry,
                assetClass = spec.assetClass.name,
                executionVehicle = BlastExecutionVehicle.FUTURES.name,
                currencySymbol = ccy,
                routeReason = route.reason,
                entryIvDecimal = input.atmIvDecimal,
                entrySkewPct = input.exposure?.skew25dPct ?: input.putCallSkewPct,
                initialSlPct = riskProfile.initialSlPct,
                targetT1Pct = riskProfile.targetT1Pct,
                trailStartPct = riskProfile.trailStartPct,
                trailGivebackFrac = riskProfile.trailGivebackFrac
            )
        } else {
            // Options execution path with dynamic regime / IV / DTE-scaled SL, T1 & trailing profile
            val optType = if (dir > 0) "CE" else "PE"
            val strike = (round(input.spot / max(1.0, spec.strikeInterval)) * max(1.0, spec.strikeInterval)).toInt()
            val (midPx, pxSrc) = priceOptionMid(sym, input, strike, optType, ist)
            if (midPx <= 0.10) {
                return GammaBlastSyncResult(mutable, null, readiness, "Option price unavailable for $sym $strike$optType")
            }
            val halfSpread = midPx * (input.estimatedSpreadPct / 100.0) * 0.5
            val slippage = estimateSlippageInr(midPx, input.volumeRatio, input.estimatedSpreadPct)
            val fillEntryPx = roundToTick(midPx + halfSpread + slippage)
            val costPerLot = fillEntryPx * lotSize
            if (enforceRiskBudget && costPerLot > riskBudgetInr) {
                return GammaBlastSyncResult(
                    mutable,
                    null,
                    readiness,
                    "SKIPPED_INSUFFICIENT_RISK_BUDGET: 1 lot $ccy${fmt0(costPerLot)} > budget $ccy${fmt0(riskBudgetInr)}"
                )
            }
            val lots = if (enforceRiskBudget) {
                max(1, (riskBudgetInr / costPerLot).toInt()).coerceAtMost(10)
            } else {
                1
            }
            val qty = lots * lotSize
            val riskProfile = computeDynamicRiskProfile(
                setup = setup,
                input = input,
                isFutures = false,
                tradingDaysToExpiry = input.tradingDaysToExpiry,
                assetClass = spec.assetClass
            )
            val slOptPx = roundToTick(fillEntryPx * (1.0 + riskProfile.initialSlPct))
            GammaBlastTrade(
                tradeId = "BL-$sym-${ist.format(ID_FMT)}",
                date = today,
                symbol = sym,
                setup = setup,
                direction = dir,
                status = GammaBlastTradeStatus.OPEN,
                entryTime = ts,
                lastCheckTime = ts,
                readinessScore = readiness.dominantRegime?.score ?: readiness.totalScore,
                entrySpot = roundToTick(input.spot),
                strike = strike,
                optType = optType,
                lotSize = lotSize,
                lots = lots,
                qty = qty,
                priceSource = pxSrc,
                entryOptPx = fillEntryPx,
                entryMidPx = midPx,
                entrySlippagePerUnit = roundToTick(slippage),
                peakOptPx = fillEntryPx,
                activeSlOptPx = slOptPx,
                riskBudgetInr = roundToTick(costPerLot * lots),
                stage = 0,
                highestStage = 0,
                halfBooked = false,
                lastMarkSpot = roundToTick(input.spot),
                lastMarkOptPx = fillEntryPx,
                assetClass = spec.assetClass.name,
                executionVehicle = BlastExecutionVehicle.OPTION.name,
                currencySymbol = ccy,
                routeReason = route.reason,
                entryIvDecimal = input.atmIvDecimal,
                entrySkewPct = input.exposure?.skew25dPct ?: input.putCallSkewPct,
                initialSlPct = riskProfile.initialSlPct,
                targetT1Pct = riskProfile.targetT1Pct,
                trailStartPct = riskProfile.trailStartPct,
                trailGivebackFrac = riskProfile.trailGivebackFrac
            )
        }
        mutable.add(trade)
        val contractSummary = if (trade.executionVehicle == BlastExecutionVehicle.FUTURES.name) {
            "$sym ${trade.optType} ×${trade.qty} @ $ccy${fmt2(trade.entryOptPx)}"
        } else {
            "$sym ${trade.strike}${trade.optType} ×${trade.lots} @ $ccy${fmt2(trade.entryOptPx)}"
        }
        val slPctLabel = "${fmt1(abs(trade.initialSlPct) * 100)}%"
        val t1PctLabel = "+${fmt1(trade.targetT1Pct * 100)}%"
        return GammaBlastSyncResult(
            trades = mutable,
            event = GammaBlastEvent(
                kind = GammaBlastEventKind.ENTRY,
                symbol = sym,
                setup = setup,
                summary = "$contractSummary (${setup.code} ${trade.readinessScore}) • SL $ccy${fmt2(trade.activeSlOptPx)} (-$slPctLabel) • T1 $t1PctLabel"
            ),
            readiness = readiness
        )
    }

    fun forceClose(
        trades: List<GammaBlastTrade>,
        tradeId: String,
        exitSpot: Double,
        exitMidPx: Double?,
        now: ZonedDateTime = ZonedDateTime.now(IST_ZONE),
        reason: String = "MANUAL_EXIT"
    ): List<GammaBlastTrade> {
        val ist = now.withZoneSameInstant(IST_ZONE)
        return trades.map { tr ->
            if (tr.tradeId != tradeId || tr.status != GammaBlastTradeStatus.OPEN) return@map tr
            val isFut = tr.executionVehicle == BlastExecutionVehicle.FUTURES.name
            val mid = if (isFut) {
                exitSpot.takeIf { it > 0.0 } ?: tr.lastMarkSpot
            } else {
                exitMidPx?.takeIf { it > 0.0 } ?: tr.lastMarkOptPx.takeIf { it > 0.0 } ?: tr.entryOptPx
            }
            val exitFill = if (isFut) mid else max(0.05, roundToTick(mid - estimateSlippageInr(mid, 1.0, 2.0)))
            closeTrade(tr, ist, exitSpot.takeIf { it > 0.0 } ?: tr.lastMarkSpot, exitFill, reason)
        }
    }

    private fun manageOpenTrade(
        tr: GammaBlastTrade,
        input: GammaBlastMarketInput,
        ist: ZonedDateTime
    ): GammaBlastTrade {
        val isFutures = tr.executionVehicle == BlastExecutionVehicle.FUTURES.name
        val spec = BlastAssetRegistry.specFor(tr.symbol, ist.toLocalDate())

        if (isFutures) {
            val d = tr.direction
            val markPx = input.spot
            val peakPx = if ((markPx - tr.peakOptPx) * d > 0.0) markPx else tr.peakOptPx
            var activeSl = tr.activeSlOptPx
            var stage = tr.stage
            var highestStage = tr.highestStage
            var halfBooked = tr.halfBooked
            var t1ExitPx = tr.t1ExitOptPx
            var t1ExitTime = tr.t1ExitTime

            val base = tr.copy(
                lastCheckTime = ist.format(ISO_FMT),
                peakOptPx = peakPx,
                lastMarkSpot = markPx,
                lastMarkOptPx = markPx
            )

            // Asset-specific mandatory square-off (10 mins prior to settlement)
            val squareOff = BlastAssetRegistry.squareOffTimeIst(spec)
            if (squareOff != null && !ist.toLocalTime().isBefore(squareOff)) {
                val closeCode = if (spec.segment == com.example.domain.model.MarketSegment.MCX) "MCX_SQUAREOFF_2320"
                else if (spec.segment == com.example.domain.model.MarketSegment.US_STOCK) "US_SQUAREOFF_0120"
                else "EOD_SQUAREOFF_1520"
                return closeTrade(base, ist, markPx, markPx, closeCode)
            }
            if ((markPx - activeSl) * d <= 0.0) {
                val reason = when (stage) {
                    0 -> "FUT_SL_HIT"
                    1 -> "FUT_BE_STOP"
                    else -> "FUT_TRAIL_STOP"
                }
                return closeTrade(base, ist, markPx, markPx, reason)
            }
            val pctGain = ((markPx - tr.entryOptPx) * d) / max(0.0001, tr.entryOptPx)
            val dynT1 = if (tr.targetT1Pct in 0.001..0.20) tr.targetT1Pct else 0.012
            val dynTrailStart = if (tr.trailStartPct in 0.002..0.40) tr.trailStartPct else 0.024
            val dynGiveback = tr.trailGivebackFrac.coerceIn(0.15, 0.45)
            if (!halfBooked && pctGain >= dynT1) {
                halfBooked = true
                t1ExitPx = markPx
                t1ExitTime = ist.format(ISO_FMT)
                activeSl = if (d > 0) max(activeSl, tr.entryOptPx) else min(activeSl, tr.entryOptPx)
                stage = 1
                highestStage = max(highestStage, 1)
            }
            if (((peakPx - tr.entryOptPx) * d) / max(0.0001, tr.entryOptPx) >= dynTrailStart) {
                val trail = tr.entryOptPx + (peakPx - tr.entryOptPx) * (1.0 - dynGiveback)
                if ((trail - activeSl) * d > 0.0) activeSl = trail
                stage = 2
                highestStage = max(highestStage, 2)
            }
            val riskDenom = max(1.0, tr.riskBudgetInr)
            val unrealGross = if (halfBooked) {
                val q1 = tr.qty / 2
                val q2 = tr.qty - q1
                (t1ExitPx - tr.entryOptPx) * d * q1 + (markPx - tr.entryOptPx) * d * q2
            } else {
                (markPx - tr.entryOptPx) * d * tr.qty
            }
            return base.copy(
                activeSlOptPx = activeSl,
                stage = stage,
                highestStage = highestStage,
                halfBooked = halfBooked,
                t1ExitOptPx = t1ExitPx,
                t1ExitTime = t1ExitTime,
                unrealizedInr = roundToTick(unrealGross),
                unrealizedR = roundToTick(unrealGross / riskDenom, 0.01)
            )
        }

        // Options lifecycle path
        val (midPx, _) = priceOptionMid(tr.symbol, input, tr.strike, tr.optType, ist)
        val markMid = if (spec.assetClass == BlastAssetClass.INDICES && !ist.toLocalTime().isBefore(SETTLEMENT_VWAP_START)) {
            roundToTick(0.65 * tr.lastMarkOptPx + 0.35 * midPx)
        } else {
            midPx
        }
        val halfSpread = markMid * (input.estimatedSpreadPct / 100.0) * 0.5
        val sellSlip = estimateSlippageInr(markMid, input.volumeRatio, input.estimatedSpreadPct)
        val bidFillPx = max(0.05, roundToTick(markMid - halfSpread - sellSlip))

        var peakOpt = max(tr.peakOptPx, markMid)
        var activeSlOpt = tr.activeSlOptPx
        var stage = tr.stage
        var highestStage = tr.highestStage
        var halfBooked = tr.halfBooked
        var t1ExitOptPx = tr.t1ExitOptPx
        var t1ExitTime = tr.t1ExitTime

        val base = tr.copy(
            lastCheckTime = ist.format(ISO_FMT),
            peakOptPx = roundToTick(peakOpt),
            lastMarkSpot = roundToTick(input.spot),
            lastMarkOptPx = bidFillPx
        )

        val optSquareOff = BlastAssetRegistry.squareOffTimeIst(spec)
        if (optSquareOff != null && !ist.toLocalTime().isBefore(optSquareOff)) {
            val closeCode = if (spec.segment == com.example.domain.model.MarketSegment.MCX) "MCX_SQUAREOFF_2320"
            else if (spec.segment == com.example.domain.model.MarketSegment.US_STOCK) "US_SQUAREOFF_0120"
            else "EOD_SQUAREOFF_1520"
            return closeTrade(base, ist, input.spot, bidFillPx, closeCode)
        }

        // Strategy-specific exits to protect edge across regimes
        val curIv = input.exposure?.atmIvDecimal ?: input.atmIvDecimal
        val curSkew = input.exposure?.skew25dPct ?: input.putCallSkewPct
        if (tr.setup == GammaBlastSetup.VEGA_BLAST && tr.entryIvDecimal > 0.0 && curIv <= tr.entryIvDecimal * 0.88) {
            return closeTrade(base, ist, input.spot, bidFillPx, "VEGA_IV_COLLAPSE_EXIT")
        }
        if (tr.setup == GammaBlastSetup.VANNA_BLAST && tr.entryIvDecimal > 0.0 && curIv >= tr.entryIvDecimal * 1.12) {
            return closeTrade(base, ist, input.spot, bidFillPx, "VANNA_IV_RESPIKE_EXIT")
        }
        if (tr.setup == GammaBlastSetup.SKEW_FLIP_BLAST && tr.entrySkewPct != 0.0) {
            val reversedBack = (tr.direction > 0 && curSkew >= tr.entrySkewPct + 2.0) ||
                (tr.direction < 0 && curSkew <= tr.entrySkewPct - 2.0)
            if (reversedBack) {
                return closeTrade(base, ist, input.spot, bidFillPx, "SKEW_MEAN_REVERT_EXIT")
            }
        }

        if (bidFillPx <= activeSlOpt) {
            val reason = when (stage) {
                0 -> "DYNAMIC_SL_${fmt0(abs(tr.initialSlPct) * 100)}PCT"
                1 -> "BE_STOP_AFTER_T1"
                else -> "DYNAMIC_TRAIL_STOP"
            }
            return closeTrade(base, ist, input.spot, bidFillPx, reason)
        }
        val gainPct = (markMid - tr.entryOptPx) / max(0.05, tr.entryOptPx)
        val dynT1 = if (tr.targetT1Pct > 0.10) tr.targetT1Pct else PARTIAL_T1_PCT
        val dynTrailStart = if (tr.trailStartPct > 0.20) tr.trailStartPct else TRAIL_START_PCT
        val dynGiveback = tr.trailGivebackFrac.coerceIn(0.15, 0.45)
        if (!halfBooked && gainPct >= dynT1) {
            halfBooked = true
            t1ExitOptPx = bidFillPx
            t1ExitTime = ist.format(ISO_FMT)
            activeSlOpt = max(activeSlOpt, tr.entryOptPx)
            stage = 1
            highestStage = max(highestStage, 1)
        }
        val peakGain = peakOpt - tr.entryOptPx
        if (peakGain >= tr.entryOptPx * dynTrailStart) {
            val trailPx = roundToTick(tr.entryOptPx + peakGain * (1.0 - dynGiveback))
            if (trailPx > activeSlOpt) activeSlOpt = trailPx
            stage = 2
            highestStage = max(highestStage, 2)
        }
        val riskDenom = max(1.0, tr.riskBudgetInr * abs(tr.initialSlPct).coerceIn(0.15, 0.60))
        val unrealGross = if (halfBooked) {
            val q1 = tr.qty / 2
            val q2 = tr.qty - q1
            (t1ExitOptPx - tr.entryOptPx) * q1 + (bidFillPx - tr.entryOptPx) * q2
        } else {
            (bidFillPx - tr.entryOptPx) * tr.qty
        }
        return base.copy(
            activeSlOptPx = roundToTick(activeSlOpt),
            stage = stage,
            highestStage = highestStage,
            halfBooked = halfBooked,
            t1ExitOptPx = roundToTick(t1ExitOptPx),
            t1ExitTime = t1ExitTime,
            unrealizedInr = roundToTick(unrealGross),
            unrealizedR = roundToTick(unrealGross / riskDenom, 0.01)
        )
    }

    private fun closeTrade(
        tr: GammaBlastTrade,
        ist: ZonedDateTime,
        exitSpot: Double,
        exitOptPx: Double,
        reason: String
    ): GammaBlastTrade {
        val spec = BlastAssetRegistry.specFor(tr.symbol, ist.toLocalDate())
        val isFutures = tr.executionVehicle == BlastExecutionVehicle.FUTURES.name
        val instType = if (isFutures) InstrumentType.FUTURES else InstrumentType.OPTIONS
        val d = if (isFutures) tr.direction else 1
        val gross: Double
        val costs: Double
        val orders: Int

        fun legFee(turnover: Double, side: OrderSide, qty: Int): Double {
            return when {
                spec.segment == com.example.domain.model.MarketSegment.MCX && !isFutures -> {
                    // Accurate MCX option charges: ₹20 brokerage + 0.05% CTT on sell + exch 0.0418% + stamp 0.003% + GST 18%
                    val brok = 20.0
                    val ctt = if (side == OrderSide.SELL) turnover * 0.0005 else 0.0
                    val exch = turnover * 0.000418
                    val sebi = turnover * 0.000001
                    val stamp = if (side == OrderSide.BUY) turnover * 0.00003 else 0.0
                    val gst = (brok + exch + sebi) * 0.18
                    brok + ctt + exch + sebi + stamp + gst
                }
                spec.segment == com.example.domain.model.MarketSegment.BSE && !isFutures -> {
                    // BSE option fee schedule: slightly lower exchange txn charge (0.0325% vs NSE 0.03503%)
                    val brok = 20.0
                    val stt = if (side == OrderSide.SELL) turnover * 0.001 else 0.0
                    val exch = turnover * 0.000325
                    val sebi = turnover * 0.000001
                    val stamp = if (side == OrderSide.BUY) turnover * 0.00003 else 0.0
                    val gst = (brok + exch + sebi) * 0.18
                    brok + stt + exch + sebi + stamp + gst
                }
                spec.segment.isIndianExchange -> {
                    RiskMath.calculateOrderCharges(
                        spec.segment, instType, ProductType.INTRADAY, side, BigDecimal.valueOf(turnover)
                    ).total.toDouble()
                }
                spec.segment == com.example.domain.model.MarketSegment.CRYPTO && !isFutures -> {
                    // Deribit / Delta style crypto option taker: 0.03% of underlying, capped at 12.5% of option premium
                    val notional = tr.entrySpot * qty
                    min(notional * 0.0003, turnover * 0.125)
                }
                else -> {
                    turnover * (spec.futuresFeeBpsPerLeg / 10_000.0)
                }
            }
        }

        if (tr.halfBooked) {
            val q1 = tr.qty / 2
            val q2 = tr.qty - q1
            gross = (tr.t1ExitOptPx - tr.entryOptPx) * d * q1 + (exitOptPx - tr.entryOptPx) * d * q2
            costs = legFee(tr.entryOptPx * tr.qty, if (d > 0) OrderSide.BUY else OrderSide.SELL, tr.qty) +
                legFee(tr.t1ExitOptPx * q1, if (d > 0) OrderSide.SELL else OrderSide.BUY, q1) +
                legFee(exitOptPx * q2, if (d > 0) OrderSide.SELL else OrderSide.BUY, q2)
            orders = 3
        } else {
            gross = (exitOptPx - tr.entryOptPx) * d * tr.qty
            costs = legFee(tr.entryOptPx * tr.qty, if (d > 0) OrderSide.BUY else OrderSide.SELL, tr.qty) +
                legFee(exitOptPx * tr.qty, if (d > 0) OrderSide.SELL else OrderSide.BUY, tr.qty)
            orders = 2
        }

        val net = gross - costs
        val denom = if (isFutures) max(1.0, tr.riskBudgetInr) else max(1.0, tr.riskBudgetInr * 0.45)
        return tr.copy(
            status = GammaBlastTradeStatus.CLOSED,
            exitTime = ist.format(ISO_FMT),
            exitSpot = roundToTick(exitSpot),
            exitOptPx = roundToTick(exitOptPx),
            exitReason = reason,
            orders = orders,
            grossInr = roundToTick(gross),
            costsInr = roundToTick(costs),
            netInr = roundToTick(net),
            netR = roundToTick(net / denom, 0.001),
            unrealizedInr = 0.0,
            unrealizedR = 0.0
        )
    }

    fun priceOptionMid(
        symbol: String,
        input: GammaBlastMarketInput,
        strike: Int,
        optType: String,
        ist: ZonedDateTime
    ): Pair<Double, String> {
        val strikeEntry = input.exposure?.strikes?.firstOrNull { abs(it.strike - strike.toDouble()) < 0.5 }
        val liveLtp = if (optType == "CE") strikeEntry?.callLtp ?: 0.0 else strikeEntry?.putLtp ?: 0.0
        if (liveLtp > 0.05) {
            return roundToTick(liveLtp) to "LIVE_CHAIN"
        }
        val expiry = input.exposure?.expiryDate ?: IndexContractRegistry.nextWeeklyExpiryDate(symbol, ist.toLocalDate())
        val mins = IndexContractRegistry.tradingMinutesRemaining(ist, expiry)
        val tYears = mins / IndexContractRegistry.ANNUAL_TRADING_MINUTES
        val iv = input.exposure?.atmIvDecimal ?: input.atmIvDecimal
        val px = OptionGreeksCalculator.blackScholesPrice(
            spot = input.spot,
            strike = strike.toDouble(),
            t = max(tYears, 1.0 / IndexContractRegistry.ANNUAL_TRADING_MINUTES),
            r = ChainGreeksEngine.DEFAULT_RISK_FREE_RATE,
            sigma = iv.coerceIn(0.05, 2.0),
            isCall = optType == "CE"
        )
        return max(0.05, roundToTick(px)) to "B76_MODEL"
    }

    private fun estimateSlippageInr(midPx: Double, volumeRatio: Double, spreadPct: Double): Double {
        val volMult = if (volumeRatio >= 1.5) 1.5 else 1.0
        val spreadFactor = (spreadPct / 4.0).coerceIn(0.5, 2.5)
        return max(0.05 * BASE_SLIPPAGE_TICKS, roundToTick(midPx * 0.004 * volMult * spreadFactor))
    }

    fun stageLabel(stage: Int): String = when (stage) {
        0 -> "S0_ENTRY"
        1 -> "S1_T1_100%"
        2 -> "S2_TRAIL_200%"
        else -> "S$stage"
    }

    fun computeEdgeCheckRows(
        trades: List<GammaBlastTrade>,
        replays: Int = 1_000,
        seed: Int = 108
    ): List<GammaBlastEdgeRow> {
        val rows = mutableListOf<GammaBlastEdgeRow>()
        rows += summarizeBucket("ALL BLAST", trades, replays, seed)
        GammaBlastSetup.entries.forEachIndexed { idx, setup ->
            rows += summarizeBucket(setup.label, trades.filter { it.setup == setup }, replays, seed + idx + 1)
        }
        return rows
    }

    private fun summarizeBucket(
        label: String,
        subset: List<GammaBlastTrade>,
        replays: Int,
        seed: Int
    ): GammaBlastEdgeRow {
        val closed = subset.filter { it.status == GammaBlastTradeStatus.CLOSED }
        val openCount = subset.count { it.status == GammaBlastTradeStatus.OPEN }
        val n = closed.size
        if (n == 0) {
            return GammaBlastEdgeRow(
                label = label, closedCount = 0, openCount = openCount, winRatePct = 0.0,
                avgNetR = 0.0, totalNetR = 0.0, totalNetInr = 0.0, profitFactor = 0.0,
                ci90LowR = 0.0, ci90HighR = 0.0, kellyPct = 0.0, mcProbProfitPct = 0.0,
                mcMedianR = 0.0, mcP95MaxDdR = 0.0, maxStageLabel = "—"
            )
        }
        val rs = closed.map { it.netR }
        val wins = closed.filter { it.netR > 0.0 }
        val losses = closed.filter { it.netR <= 0.0 }
        val winRate = wins.size.toDouble() / n.toDouble()
        val totalR = rs.sum()
        val avgR = totalR / n
        val totalInr = closed.sumOf { it.netInr }
        val grossWin = wins.sumOf { it.netInr }
        val grossLoss = abs(losses.sumOf { it.netInr })
        val pf = if (grossLoss > 0.0) grossWin / grossLoss else if (grossWin > 0.0) 99.9 else 0.0

        val variance = if (n > 1) rs.sumOf { (it - avgR) * (it - avgR) } / (n - 1) else 0.0
        val se = sqrt(variance / n)
        val ciLo = avgR - 1.645 * se
        val ciHi = avgR + 1.645 * se

        val avgWinR = if (wins.isNotEmpty()) wins.map { it.netR }.average() else 0.0
        val avgLossAbsR = if (losses.isNotEmpty()) abs(losses.map { it.netR }.average()) else 1.0
        val payoff = if (avgLossAbsR > 0.0) avgWinR / avgLossAbsR else 0.0
        val kellyPct = ((if (payoff > 0.0) winRate - (1.0 - winRate) / payoff else 0.0) * 100.0).coerceIn(0.0, 50.0)

        val horizon = max(n, 20)
        val rng = Random(seed)
        val totals = DoubleArray(replays)
        val maxDds = DoubleArray(replays)
        var profitable = 0
        for (i in 0 until replays) {
            var eq = 0.0
            var peak = 0.0
            var dd = 0.0
            repeat(horizon) {
                eq += rs[rng.nextInt(n)]
                if (eq > peak) peak = eq
                val curDd = peak - eq
                if (curDd > dd) dd = curDd
            }
            totals[i] = eq
            maxDds[i] = dd
            if (eq > 0.0) profitable++
        }
        totals.sort()
        maxDds.sort()

        return GammaBlastEdgeRow(
            label = label,
            closedCount = n,
            openCount = openCount,
            winRatePct = winRate * 100.0,
            avgNetR = avgR,
            totalNetR = totalR,
            totalNetInr = totalInr,
            profitFactor = pf,
            ci90LowR = ciLo,
            ci90HighR = ciHi,
            kellyPct = kellyPct,
            mcProbProfitPct = profitable * 100.0 / replays,
            mcMedianR = totals[replays / 2],
            mcP95MaxDdR = maxDds[((replays - 1) * 0.95).toInt()],
            maxStageLabel = stageLabel(subset.maxOfOrNull { it.highestStage } ?: 0)
        )
    }

    fun toLogCsv(trades: List<GammaBlastTrade>): String {
        val sb = StringBuilder()
        sb.appendLine(
            "TradeID,Date,AssetClass,Vehicle,Currency,Symbol,Setup,Dir,Status,Score,EntryTime,ExitTime,EntrySpot,ExitSpot," +
                "Contract,Lots,Qty,PxSrc,EntryPx,T1Px,ExitPx,ActiveSL,PeakPx,Orders,Gross,Costs,Net,NetR,ExitReason,RouteReason"
        )
        trades.asReversed().forEach { t ->
            sb.appendLine(
                listOf(
                    t.tradeId, t.date, t.assetClass, t.executionVehicle, t.currencySymbol, t.symbol, t.setup.label,
                    if (t.direction > 0) "LONG" else "SHORT", t.status.name, t.readinessScore,
                    t.entryTime, t.exitTime, t.entrySpot, t.exitSpot,
                    if (t.executionVehicle == BlastExecutionVehicle.FUTURES.name) "${t.symbol} ${t.optType}" else "${t.symbol} ${t.strike}${t.optType}",
                    t.lots, t.qty, t.priceSource,
                    t.entryOptPx, t.t1ExitOptPx, t.exitOptPx, t.activeSlOptPx, t.peakOptPx,
                    t.orders, t.grossInr, t.costsInr, t.netInr, t.netR, t.exitReason, t.routeReason
                ).joinToString(",")
            )
        }
        return sb.toString()
    }

    private fun fmt0(v: Double): String = String.format(Locale.US, "%.0f", v)
    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)
    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
    private fun signed1(v: Double): String = (if (v >= 0.0) "+" else "") + fmt1(v)
    private fun signed2(v: Double): String = (if (v >= 0.0) "+" else "") + fmt2(v)
    private fun signedPct(v: Double): String = (if (v >= 0.0) "+" else "") + fmt2(v) + "%"
    private fun signedR(v: Double): String = (if (v >= 0.0) "+" else "") + fmt2(v) + "R"
    private fun signedInr(v: Double): String = (if (v >= 0.0) "+₹" else "-₹") + fmt0(abs(v))
}

@Serializable
enum class GammaBlastSetup(
    val label: String,
    val code: String,
    val primaryCatalyst: String,
    val typicalTiming: String,
    val bestVehicle: String
) {
    GAMMA_BLAST(
        label = "Gamma Blast",
        code = "GB",
        primaryCatalyst = "Spot breakout + peak 0-DTE Gamma",
        typicalTiming = "Final 90–120 mins of expiry",
        bestVehicle = "0-DTE ATM / 1-OTM Option"
    ),
    VEGA_BLAST(
        label = "Vega Blast",
        code = "VB",
        primaryCatalyst = "Sudden VIX / IV spike on news/fear",
        typicalTiming = "Any time (3–30 DTE)",
        bestVehicle = "OTM Strangle / Longer-DTE Option"
    ),
    VANNA_BLAST(
        label = "Vanna Blast",
        code = "VN",
        primaryCatalyst = "Post-panic / post-event IV crush + recovery",
        typicalTiming = "Immediately after event / low",
        bestVehicle = "Debit Spread or Futures"
    ),
    CHARM_BLAST(
        label = "Charm Blast",
        code = "CH",
        primaryCatalyst = "Accelerated delta decay into close",
        typicalTiming = "Final 2 hours pre-weekend / expiry",
        bestVehicle = "ATM Pin Butterfly / Spread"
    ),
    VOMMA_BLAST(
        label = "Vomma Blast",
        code = "VM",
        primaryCatalyst = "Extreme tail shock (vol-of-vol spike)",
        typicalTiming = "Black-swan / macro shock",
        bestVehicle = "Far-OTM Wings"
    ),
    OI_SQUEEZE(
        label = "OI Short Squeeze",
        code = "OS",
        primaryCatalyst = "Breached psychological OI wall",
        typicalTiming = "Any intraday session",
        bestVehicle = "1-ITM Option or Futures"
    ),
    GAMMA_SQUEEZE(
        label = "Gamma Squeeze",
        code = "GS",
        primaryCatalyst = "Sustained OTM call accumulation",
        typicalTiming = "Multi-day trend (Stocks / Crypto)",
        bestVehicle = "Call Debit Spread / Underlying"
    ),
    SKEW_FLIP_BLAST(
        label = "Skew Flip Blast",
        code = "SF",
        primaryCatalyst = "Sudden Put-Call IV imbalance",
        typicalTiming = "Sharp reversals / gap opens",
        bestVehicle = "Risk Reversal / Diagonal Spread"
    )
}

enum class BlastRegimeStatus(val label: String) {
    TRIGGERED("TRIGGERED"),
    ARMED("ARMED"),
    WATCH("WATCH"),
    OFF_WINDOW("OFF WINDOW")
}

data class BlastRegimeSignal(
    val setup: GammaBlastSetup,
    val score: Int,
    val direction: Int,
    val status: BlastRegimeStatus,
    val rationale: String
)

@Serializable
enum class GammaBlastTradeStatus { OPEN, CLOSED }

@Serializable
data class GammaBlastTrade(
    val tradeId: String,
    val date: String,
    val symbol: String,
    val setup: GammaBlastSetup,
    val direction: Int,
    val status: GammaBlastTradeStatus = GammaBlastTradeStatus.OPEN,
    val entryTime: String,
    val lastCheckTime: String,
    val readinessScore: Int = 0,
    val entrySpot: Double,
    val strike: Int,
    val optType: String,
    val lotSize: Int,
    val lots: Int,
    val qty: Int,
    val priceSource: String,
    val entryOptPx: Double,
    val entryMidPx: Double = 0.0,
    val entrySlippagePerUnit: Double = 0.0,
    val peakOptPx: Double = 0.0,
    val activeSlOptPx: Double = 0.0,
    val riskBudgetInr: Double = 0.0,
    val stage: Int = 0,
    val highestStage: Int = 0,
    val halfBooked: Boolean = false,
    val t1ExitOptPx: Double = 0.0,
    val t1ExitTime: String = "",
    val exitTime: String = "",
    val exitSpot: Double = 0.0,
    val exitOptPx: Double = 0.0,
    val exitReason: String = "",
    val orders: Int = 2,
    val grossInr: Double = 0.0,
    val costsInr: Double = 0.0,
    val netInr: Double = 0.0,
    val netR: Double = 0.0,
    val lastMarkSpot: Double = 0.0,
    val lastMarkOptPx: Double = 0.0,
    val unrealizedInr: Double = 0.0,
    val unrealizedR: Double = 0.0,
    val assetClass: String = "INDICES",
    val executionVehicle: String = "OPTION",
    val currencySymbol: String = "₹",
    val routeReason: String = "",
    val entryIvDecimal: Double = 0.0,
    val entrySkewPct: Double = 0.0,
    val initialSlPct: Double = GammaBlastEngine.HARD_SL_PCT,
    val targetT1Pct: Double = GammaBlastEngine.PARTIAL_T1_PCT,
    val trailStartPct: Double = GammaBlastEngine.TRAIL_START_PCT,
    val trailGivebackFrac: Double = GammaBlastEngine.TRAIL_GIVEBACK_FRAC
)

data class GammaBlastMarketInput(
    val symbol: String,
    val spot: Double,
    val vix: Double = 14.0,
    val morningOpen: Double = 0.0,
    val morningHigh: Double = 0.0,
    val morningLow: Double = 0.0,
    val morningRangePct: Double = 0.005,
    val move15m: Double = 0.0,
    val candleBodyRatio: Double = 0.5,
    val volumeRatio: Double = 1.0,
    val atmIvDecimal: Double = 0.14,
    val ivChange15mPct: Double = 0.0,
    val vixChange15mPct: Double = 0.0,
    val volOfVolPct: Double = 0.0,
    val putCallSkewPct: Double = 0.0,
    val skewChange15mPct: Double = 0.0,
    val otmCallAccumPct: Double = 0.0,
    val estimatedSpreadPct: Double = 2.0,
    val estimatedAtmPremium: Double = 20.0,
    val atmStrikeOi: Long = 0L,
    val oiFlow: Double = 0.0,
    val callOiUnwind: Boolean = false,
    val putOiUnwind: Boolean = false,
    val tradingDaysToExpiry: Int = 0,
    val lotSize: Int = 0,
    val exposure: ChainExposureSummary? = null,
    val assetClass: BlastAssetClass = BlastAssetClass.INDICES,
    val currencySymbol: String = "₹",
    val hasLiveOptionChain: Boolean = false,
    val executionRoute: HybridRouteDecision? = null,
    val butterflyChangePct: Double = 0.0,
    val butterflyZScore: Double = 0.0,
    val skewZScore: Double = 0.0,
    val skewZeroCross: Boolean = false,
    val atr5m: Double = 0.0,
    val aboveVwap: Boolean? = null,
    val ivRankPct: Double? = null,
    val consecutiveWallCloses: Int? = null,
    val oiUnwindPct: Double? = null
)

data class GammaScoreFactor(
    val label: String,
    val points: Int,
    val maxPoints: Int,
    val detail: String
)

data class GammaGateStatus(
    val code: String,
    val label: String,
    val passed: Boolean,
    val detail: String
)

data class GammaBlastReadiness(
    val symbol: String,
    val totalScore: Int,
    val allGatesPass: Boolean,
    val factors: List<GammaScoreFactor>,
    val hardGates: List<GammaGateStatus>,
    val triggeredSetup: GammaBlastSetup?,
    val direction: Int,
    val inSweetSpotBand: Boolean,
    val sweetSpotBandLabel: String,
    val estimatedAtmPremium: Double,
    val regimeSignals: List<BlastRegimeSignal> = emptyList(),
    val dominantRegime: BlastRegimeSignal? = null,
    val executionRoute: HybridRouteDecision? = null,
    val suppressedRegimes: List<GammaBlastSetup> = emptyList(),
    val arbitrationWindowLabel: String = ""
)

enum class GammaBlastEventKind { ENTRY, TRAIL_STAGE, EXIT }

data class GammaBlastEvent(
    val kind: GammaBlastEventKind,
    val symbol: String,
    val setup: GammaBlastSetup,
    val summary: String
)

data class GammaBlastSyncResult(
    val trades: List<GammaBlastTrade>,
    val event: GammaBlastEvent?,
    val readiness: GammaBlastReadiness,
    val skippedReason: String? = null
)

data class GammaBlastEdgeRow(
    val label: String,
    val closedCount: Int,
    val openCount: Int,
    val winRatePct: Double,
    val avgNetR: Double,
    val totalNetR: Double,
    val totalNetInr: Double,
    val profitFactor: Double,
    val ci90LowR: Double,
    val ci90HighR: Double,
    val kellyPct: Double,
    val mcProbProfitPct: Double,
    val mcMedianR: Double,
    val mcP95MaxDdR: Double,
    val maxStageLabel: String
)
