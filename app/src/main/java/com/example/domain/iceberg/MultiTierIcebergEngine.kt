package com.example.domain.iceberg

import com.example.domain.model.MarketSegment
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** All 6 signal tiers supported by the Multi-Tier Iceberg Confirmation framework. */
enum class SignalTier(val label: String, val key: String) {
    SNIPER("Sniper", "sniper"),
    SCALP("Scalp", "scalp"),
    HEROZERO("HeroZero", "herozero"),
    INTRADAY("Intraday", "intraday"),
    TRADE("Trade", "trade"),
    SWING("Swing", "swing")
}

enum class TierExitMode(val label: String) {
    TICK_BREAK("Tick Break"),
    CANDLE_CLOSE("Candle Close"),
    HARD_SL_ONLY("Hard SL Only")
}

enum class IcebergSide(val label: String) {
    BUY_ICEBERG("BUY ICEBERG"),
    SELL_ICEBERG("SELL ICEBERG")
}

enum class IcebergStrength(val label: String) {
    STANDARD("Standard"),
    STRONG("Strong")
}

enum class IcebergDetectionStatus(val label: String) {
    ACTIVE("ACTIVE"),
    BROKEN("BROKEN")
}

/** Explicit honesty tag distinguishing true L2/aggressor tape from OHLCV replay proxies. */
enum class IcebergDataSource(val badge: String) {
    REAL_TAPE("LIVE TAPE"),
    SYNTHETIC_PROXY("SYNTHETIC PROXY")
}

data class TierIcebergProfile(
    val tier: SignalTier,
    val timeframe: String,
    val proximityMultiplier: Double,
    val minVolumeMultiplier: Double,
    val exitMode: TierExitMode,
    val beTrailTriggerR: Double?,
    val useUnderlyingFuturesProxy: Boolean
)

data class InstrumentIcebergSpec(
    val key: String,
    val lotSize: Int,
    val freezeQty: Long,
    val minLots: Int,
    val strongLots: Int,
    val maxStallPts: Double,
    val baseProximityPts: Double,
    val tickStep: Double,
    val usePercentTolerance: Boolean = false,
    val maxStallBps: Double = 0.0,
    val proximityBps: Double = 0.0
)

data class TickLevelData(
    val price: Double,
    val bidVol: Long,           // Aggressive market sells hitting bid
    val askVol: Long,           // Aggressive market buys hitting ask
    val maxVisibleTip: Long,    // Peak visible top-of-book size at this price
    val rolling20BarAvgVol: Double,
    val priceBreachPts: Double  // Max adverse penetration inside absorption window
) {
    val totalVol: Long get() = bidVol + askVol
    val delta: Long get() = askVol - bidVol
    val reloadRatio: Double
        get() = if (maxVisibleTip > 0L) totalVol.toDouble() / maxVisibleTip.toDouble() else 0.0
}

data class ActiveIceberg(
    val id: String,
    val symbol: String,
    val side: IcebergSide,
    val price: Double,
    val absorbedLots: Double,
    val reloadRatio: Double,
    val strength: IcebergStrength,
    val status: IcebergDetectionStatus,
    val source: IcebergDataSource,
    val timestampMillis: Long
)

data class FootprintCandle(
    val timestampMillis: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Long,
    val levels: List<TickLevelData>, // Sorted descending by price
    val pocPrice: Double,
    val barDelta: Long,
    val source: IcebergDataSource = IcebergDataSource.SYNTHETIC_PROXY
)

data class IcebergGateDecision(
    val allowed: Boolean,
    val icebergConfirmed: Boolean,
    val tier: SignalTier,
    val evaluatedSymbol: String,
    val usedFuturesProxy: Boolean,
    val icebergLots: Double,
    val icebergPrice: Double?,
    val source: IcebergDataSource?,
    val reason: String
)

enum class TierTradeAction {
    HOLD,
    EXIT_ICEBERG_BROKEN,
    MOVE_SL_BREAKEVEN
}

data class TierTradeManagementResult(
    val action: TierTradeAction,
    val newStopLoss: Double? = null,
    val reason: String
)

data class TierTradeRecord(
    val id: String,
    val symbol: String,
    val tier: SignalTier,
    val isLong: Boolean,
    val entryPrice: Double,
    val stopPrice: Double,
    val exitPrice: Double,
    val riskPts: Double,
    val rawMaeR: Double,
    val mfeR: Double,
    val closedR: Double,
    val closedAtMillis: Long,
    val icebergConfirmed: Boolean,
    val icebergLots: Double = 0.0,
    val icebergPrice: Double? = null,
    val cvdDivergence: CvdDivergenceKind = CvdDivergenceKind.NONE,
    val source: IcebergDataSource = IcebergDataSource.SYNTHETIC_PROXY
) {
    val clampedMaeR: Double get() = MultiTierIcebergEngine.clampMaeR(rawMaeR, closedR <= -0.99)
    val mfePoints: Double get() = mfeR * riskPts
    val maePoints: Double get() = clampedMaeR * riskPts
    val ladderChecks: List<Double> get() = MultiTierIcebergEngine.syncLadderRs(closedR)
}

/**
 * Pure-Kotlin Multi-Tier Iceberg Detection, Gate, Lifecycle & Accounting Engine.
 * Incorporates:
 * - Dec 2026 contract sizes (`NIFTY=65`, `SENSEX=20`, effective-date shift to `25` on 2027-01-01)
 * - Percent/bps tolerances for Crypto & stock-specific ticks (including JPY FX pairs)
 * - Exchange-session multipliers (IST for NSE/BSE/MCX; neutral 1.0x for 24/7 Crypto)
 * - Explicit `REAL_TAPE` vs `SYNTHETIC_PROXY` provenance tagging
 */
object MultiTierIcebergEngine {

    const val MIN_RELOAD_RATIO = 3.5
    const val MIN_RELATIVE_TICK_SPIKE = 2.5
    const val MIN_AGGRESSIVE_SIDE_PCT = 0.70
    const val DIAGONAL_IMBALANCE_RATIO = 3.0
    const val MIN_IMBALANCE_CELL_QTY = 10L

    private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    private val SENSEX_LOT_SHIFT_DATE: LocalDate = LocalDate.of(2027, 1, 1)

    val TIER_PROFILES: Map<SignalTier, TierIcebergProfile> = linkedMapOf(
        SignalTier.SNIPER to TierIcebergProfile(SignalTier.SNIPER, "1m", 1.0, 1.0, TierExitMode.TICK_BREAK, 0.80, false),
        SignalTier.SCALP to TierIcebergProfile(SignalTier.SCALP, "1m", 1.5, 1.0, TierExitMode.CANDLE_CLOSE, 0.75, false),
        SignalTier.HEROZERO to TierIcebergProfile(SignalTier.HEROZERO, "1m", 1.0, 1.2, TierExitMode.HARD_SL_ONLY, 1.20, true),
        SignalTier.INTRADAY to TierIcebergProfile(SignalTier.INTRADAY, "5m", 3.0, 1.8, TierExitMode.CANDLE_CLOSE, 1.00, false),
        SignalTier.TRADE to TierIcebergProfile(SignalTier.TRADE, "15m", 4.5, 2.5, TierExitMode.CANDLE_CLOSE, 1.25, false),
        SignalTier.SWING to TierIcebergProfile(SignalTier.SWING, "1h", 8.0, 4.0, TierExitMode.HARD_SL_ONLY, null, false)
    )

    fun profileFor(tier: SignalTier): TierIcebergProfile =
        TIER_PROFILES[tier] ?: error("Missing profile for $tier")

    /** Resolves effective-date-aware lot size and absorption thresholds per instrument. */
    fun instrumentSpecFor(
        symbol: String,
        segment: MarketSegment,
        referencePrice: Double = 0.0,
        asOfDate: LocalDate = LocalDate.now(IST_ZONE)
    ): InstrumentIcebergSpec {
        val u = symbol.uppercase(Locale.US)
        return when {
            u.contains("SENSEX") -> {
                val lot = if (!asOfDate.isBefore(SENSEX_LOT_SHIFT_DATE)) 25 else 20
                InstrumentIcebergSpec("SENSEX", lot, 1_000L, 35, 100, 4.0, 25.0, 5.0)
            }
            u.contains("NIFTY") ->
                InstrumentIcebergSpec("NIFTY", 65, 1_755L, 50, 150, 1.5, 10.0, 1.0)
            segment == MarketSegment.MCX || u.contains("CRUDE") ->
                InstrumentIcebergSpec("MCX_CRUDE", 100, 10_000L, 40, 120, 2.0, 15.0, 1.0)
            segment == MarketSegment.CRYPTO || u.contains("USDT") || u.contains("BTC") || u.contains("ETH") || u.contains("SOL") -> {
                val px = referencePrice.takeIf { it > 0.0 } ?: 100.0
                val stallPts = max(0.05, px * 0.0002)      // 2 bps
                val proxPts = max(0.25, px * 0.0008)       // 8 bps
                val tick = if (px >= 10_000.0) 5.0 else if (px >= 1_000.0) 1.0 else 0.1
                InstrumentIcebergSpec("CRYPTO", 1, 100_000L, 25, 100, stallPts, proxPts, tick, true, 2.0, 8.0)
            }
            segment == MarketSegment.FOREX || u.contains("USD") && u.length == 6 -> {
                val isJpy = u.contains("JPY")
                val tick = if (isJpy) 0.01 else 0.0001
                InstrumentIcebergSpec("FOREX", 1, 100_000L, 60, 200, tick * 2.0, tick * 10.0, tick)
            }
            else -> InstrumentIcebergSpec("STOCK_FUT", 1, 5_000L, 25, 75, 0.5, 3.0, 0.05)
        }
    }

    /**
     * Maps option contracts (e.g. `NIFTY26DEC24200CE`, `SENSEX26DEC80000PE`) to their underlying
     * index futures proxy when evaluating `HEROZERO` (`useUnderlyingFuturesProxy = true`).
     */
    fun resolveEvaluationSymbol(symbol: String, tier: SignalTier): Pair<String, Boolean> {
        val profile = profileFor(tier)
        if (!profile.useUnderlyingFuturesProxy) return symbol to false
        val u = symbol.uppercase(Locale.US)
        val isOption = u.endsWith("CE") || u.endsWith("PE")
        return when {
            isOption && u.contains("SENSEX") -> "SENSEX" to true
            isOption && u.contains("BANKNIFTY") -> "BANKNIFTY" to true
            isOption && u.contains("FINNIFTY") -> "FINNIFTY" to true
            isOption && u.contains("NIFTY") -> "NIFTY" to true
            else -> symbol to false
        }
    }

    /**
     * Computes IST session floor multiplier for NSE/BSE/MCX; returns `1.0` for 24/7 Crypto/Forex
     * outside global overlap windows so Crypto isn't distorted by IST lunch hours.
     */
    fun sessionMultiplier(timestampMillis: Long, segment: MarketSegment): Double {
        if (segment == MarketSegment.CRYPTO) return 1.0
        val istTime = Instant.ofEpochMilli(timestampMillis).atZone(IST_ZONE).toLocalTime()
        return when {
            !istTime.isBefore(LocalTime.of(9, 15)) && istTime.isBefore(LocalTime.of(10, 15)) -> 1.5
            !istTime.isBefore(LocalTime.of(11, 30)) && istTime.isBefore(LocalTime.of(13, 45)) -> 0.6
            !istTime.isBefore(LocalTime.of(14, 15)) && !istTime.isAfter(LocalTime.of(21, 30)) -> 1.25
            else -> 1.0
        }
    }

    /**
     * 4-Condition Absorption Formula:
     * 1. Reload Ratio (`totalVol / maxVisibleTip`) >= 3.5x
     * 2. Relative Tick Spike (`totalVol / rolling20BarAvgVol`) >= 2.5x
     * 3. One-Sided Aggressive Flow >= 70% (`bidVol` for BUY iceberg, `askVol` for SELL iceberg)
     * 4. Price Containment (`priceBreachPts <= spec.maxStallPts`)
     * Plus: `totalLots >= spec.minLots * sessionMult * tierProfile.minVolumeMultiplier`.
     */
    fun detectIcebergAtLevel(
        symbol: String,
        segment: MarketSegment,
        level: TickLevelData,
        tier: SignalTier,
        timestampMillis: Long,
        referencePrice: Double = level.price,
        source: IcebergDataSource = IcebergDataSource.SYNTHETIC_PROXY
    ): ActiveIceberg? {
        val total = level.totalVol
        if (total <= 0L || level.maxVisibleTip <= 0L || level.rolling20BarAvgVol <= 0.0) return null

        val spec = instrumentSpecFor(symbol, segment, referencePrice)
        val profile = profileFor(tier)
        val sessMult = sessionMultiplier(timestampMillis, segment)
        val requiredLots = spec.minLots.toDouble() * sessMult * profile.minVolumeMultiplier
        val totalLots = total.toDouble() / spec.lotSize.coerceAtLeast(1).toDouble()

        if (totalLots < requiredLots) return null
        if (level.priceBreachPts > spec.maxStallPts) return null
        if (level.reloadRatio < MIN_RELOAD_RATIO) return null
        if ((total.toDouble() / level.rolling20BarAvgVol) < MIN_RELATIVE_TICK_SPIKE) return null

        val bidShare = level.bidVol.toDouble() / total.toDouble()
        val askShare = level.askVol.toDouble() / total.toDouble()
        val side = when {
            bidShare >= MIN_AGGRESSIVE_SIDE_PCT -> IcebergSide.BUY_ICEBERG
            askShare >= MIN_AGGRESSIVE_SIDE_PCT -> IcebergSide.SELL_ICEBERG
            else -> return null
        }

        val strongFloor = spec.strongLots.toDouble() * sessMult * profile.minVolumeMultiplier
        val strength = if (totalLots >= strongFloor) IcebergStrength.STRONG else IcebergStrength.STANDARD

        return ActiveIceberg(
            id = "ICBDET-${symbol.uppercase(Locale.US)}-${tier.key}-${level.price}-$timestampMillis",
            symbol = symbol.uppercase(Locale.US),
            side = side,
            price = level.price,
            absorbedLots = totalLots,
            reloadRatio = level.reloadRatio,
            strength = strength,
            status = IcebergDetectionStatus.ACTIVE,
            source = source,
            timestampMillis = timestampMillis
        )
    }

    /**
     * Checks diagonal Bid/Ask footprint imbalance (>= 3.0x) with zero-denominator safety
     * and minimum cell quantity floor so tiny prints don't trigger noise.
     */
    fun isDiagonalImbalance(aggressorQty: Long, opposingDiagonalQty: Long): Boolean {
        if (aggressorQty < MIN_IMBALANCE_CELL_QTY) return false
        if (opposingDiagonalQty <= 0L) return aggressorQty >= MIN_IMBALANCE_CELL_QTY * 2L
        return (aggressorQty.toDouble() / opposingDiagonalQty.toDouble()) >= DIAGONAL_IMBALANCE_RATIO
    }

    /**
     * Tier-aware entry confirmation gate. When [requireConfirmation] is `false`,
     * all signals are allowed through while still tagged with iceberg confirmation details.
     */
    fun validateSignalWithIceberg(
        symbol: String,
        segment: MarketSegment,
        tier: SignalTier,
        isLong: Boolean,
        entryPrice: Double,
        activeIcebergs: List<ActiveIceberg>,
        requireConfirmation: Boolean
    ): IcebergGateDecision {
        val profile = profileFor(tier)
        val (evalSym, usedProxy) = resolveEvaluationSymbol(symbol, tier)
        val spec = instrumentSpecFor(evalSym, segment, entryPrice)
        val proximity = spec.baseProximityPts * profile.proximityMultiplier
        val neededSide = if (isLong) IcebergSide.BUY_ICEBERG else IcebergSide.SELL_ICEBERG

        val match = activeIcebergs
            .filter {
                it.status == IcebergDetectionStatus.ACTIVE &&
                    it.side == neededSide &&
                    it.symbol.equals(evalSym, ignoreCase = true) &&
                    abs(it.price - entryPrice) <= proximity
            }
            .maxByOrNull { it.absorbedLots }

        val confirmed = match != null
        val allowed = !requireConfirmation || confirmed
        val reason = when {
            confirmed -> "Confirmed: ${match!!.absorbedLots.toInt()}L ${match.side.label} @ ${String.format(Locale.US, "%.2f", match.price)} (${match.source.badge})"
            requireConfirmation -> "Blocked (${tier.label}): no active ${neededSide.label} within ±${String.format(Locale.US, "%.2f", proximity)} of entry"
            else -> "Unconfirmed (${tier.label} gate OFF — allowed)"
        }
        return IcebergGateDecision(
            allowed = allowed,
            icebergConfirmed = confirmed,
            tier = tier,
            evaluatedSymbol = evalSym,
            usedFuturesProxy = usedProxy,
            icebergLots = match?.absorbedLots ?: 0.0,
            icebergPrice = match?.price,
            source = match?.source,
            reason = reason
        )
    }

    /**
     * Evaluates tier-scaled lifecycle exits & trailing breakeven rules on each price tick
     * (or completed candle close for `CANDLE_CLOSE` tiers).
     */
    fun manageOpenTierTrade(
        symbol: String,
        segment: MarketSegment,
        tier: SignalTier,
        isLong: Boolean,
        entryPrice: Double,
        currentStopLoss: Double,
        currentPrice: Double,
        closedCandlePrice: Double? = null,
        currentMfeR: Double,
        supportingIcebergPrice: Double?,
        supportingIcebergStatus: IcebergDetectionStatus? = null,
        opposingActiveIceberg: ActiveIceberg? = null
    ): TierTradeManagementResult {
        val profile = profileFor(tier)
        val spec = instrumentSpecFor(symbol, segment, currentPrice)
        // Use maxStallPts buffer (safe against 0.05 tick whipsaws on NIFTY/SENSEX)
        val breachBuffer = max(spec.tickStep * 2.0, spec.maxStallPts * 0.75)

        // 1. Invalidation exit check by tier exitMode
        if (supportingIcebergPrice != null && profile.exitMode != TierExitMode.HARD_SL_ONLY) {
            val checkPrice = if (profile.exitMode == TierExitMode.CANDLE_CLOSE) closedCandlePrice else currentPrice
            if (checkPrice != null) {
                val brokenByPrice = if (isLong) {
                    checkPrice < supportingIcebergPrice - breachBuffer
                } else {
                    checkPrice > supportingIcebergPrice + breachBuffer
                }
                if (brokenByPrice || supportingIcebergStatus == IcebergDetectionStatus.BROKEN) {
                    return TierTradeManagementResult(
                        action = TierTradeAction.EXIT_ICEBERG_BROKEN,
                        reason = "${tier.label} (${profile.exitMode.label}): supporting iceberg broken @ ${String.format(Locale.US, "%.2f", supportingIcebergPrice)}"
                    )
                }
            }
        }

        // 2. Opposing wall breakeven trail (moves SL to entryPrice once MFE >= beTrailTriggerR)
        val triggerR = profile.beTrailTriggerR
        val alreadyAtBe = if (isLong) currentStopLoss >= entryPrice else currentStopLoss <= entryPrice
        if (triggerR != null && currentMfeR >= triggerR && !alreadyAtBe && opposingActiveIceberg != null) {
            val isOpposing = if (isLong) {
                opposingActiveIceberg.side == IcebergSide.SELL_ICEBERG && opposingActiveIceberg.price >= currentPrice
            } else {
                opposingActiveIceberg.side == IcebergSide.BUY_ICEBERG && opposingActiveIceberg.price <= currentPrice
            }
            if (isOpposing && opposingActiveIceberg.status == IcebergDetectionStatus.ACTIVE) {
                return TierTradeManagementResult(
                    action = TierTradeAction.MOVE_SL_BREAKEVEN,
                    newStopLoss = entryPrice,
                    reason = "${tier.label}: opposing wall @ ${String.format(Locale.US, "%.2f", opposingActiveIceberg.price)} after +${String.format(Locale.US, "%.2fR", currentMfeR)} MFE -> SL to BE"
                )
            }
        }

        return TierTradeManagementResult(TierTradeAction.HOLD, reason = "Holding")
    }

    /**
     * Clamps closed-trade MAE R so post-exit candle wicks past the actual stop-loss fill
     * never produce values worse than `-1.00R` on standard stop-outs.
     */
    fun clampMaeR(rawMaeR: Double, standardStopOut: Boolean): Double {
        val negativeOrZero = min(0.0, rawMaeR)
        return if (standardStopOut) max(-1.0, negativeOrZero) else negativeOrZero
    }

    /**
     * Synchronizes L1–L4 ladder R-values strictly from the single closed trade exit state
     * so profitable trades (`closedR > 0`) never log `-1.00 (0/5)`.
     */
    fun syncLadderRs(closedR: Double, rungs: Int = 4): List<Double> {
        val safeR = if (closedR.isFinite()) closedR else 0.0
        return List(rungs.coerceAtLeast(1)) { safeR }
    }
}
