package com.example.domain.orderflow

import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Strategy family produced by [WhalePivotDeltaFlipEngine]. */
enum class WhaleOrderflowKind(val label: String, val shortBadge: String) {
    /** Full 3-pillar Volume Footprint model: Absorption + Whale Aggression Cluster + Delta Flip. */
    WHALE_PIVOT("Whale Pivot Model", "WHALE PIVOT"),

    /** Decisive bar-to-bar orderflow polarity shift confirmed at candle close. */
    DELTA_FLIP("Delta Flip", "DELTA FLIP")
}

/** Single quantized price row inside a bar's volume footprint profile. */
data class FootprintClusterLevel(
    val price: Double,
    val bidVolume: Double,
    val askVolume: Double,
    val delta: Double,
    val totalVolume: Double,
    val imbalanceRatio: Double,
    val isWhaleCluster: Boolean,
    val isPoc: Boolean
)

/** Session structural Kill Zones (15m / daily context) used to filter real absorption from mid-range chop. */
data class SessionKillZones(
    val pdh: Double? = null,
    val pdl: Double? = null,
    val ibHigh: Double? = null,
    val ibLow: Double? = null,
    val sessionVwap: Double? = null
) {
    val hasAnyLevel: Boolean
        get() = pdh != null || pdl != null || ibHigh != null || ibLow != null || sessionVwap != null

    companion object {
        val EMPTY = SessionKillZones()
    }
}

/** Market-calibrated manual Volume Footprint row size & peak IST liquidity window. */
data class FootprintRowCalibration(
    val instrumentLabel: String,
    val ticksPerRow: Int,
    val pointStep: Double,
    val peakWindowIst: String
)

/** Per-bar order-flow decomposition used by both the Chart Orderflow Suite and Signal Detectors. */
data class WhaleBarRead(
    val barIndex: Int,
    val timestampMillis: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val avgVolume20: Double,
    val barDelta: Double,
    val prevDelta: Double,
    /** Net bar delta as a signed percentage of total bar volume (`-100..+100`). */
    val deltaPct: Double,
    val cumulativeDelta: Double,
    val prevCumulativeDelta: Double = 0.0,
    val hasAbsorption: Boolean,
    /** `+1` bullish buy absorption in lower wick, `-1` bearish sell absorption in upper wick, `0` none. */
    val absorptionSide: Int,
    val hasWhaleAggression: Boolean,
    /** `+1` whale buyer cluster, `-1` whale seller cluster, `0` none. */
    val whaleSide: Int,
    val whaleClusterPrice: Double?,
    val whaleClusterVolume: Double,
    val whaleImbalanceRatio: Double,
    val isDeltaFlip: Boolean,
    /** `+1` flipped negative -> positive, `-1` flipped positive -> negative, `0` no flip. */
    val deltaFlipSide: Int,
    /** True when session Cumulative Volume Delta (CVD) rapidly flipped polarity or reversed steep momentum. */
    val isCvdFlip: Boolean = false,
    /** `+1` bullish CVD flip, `-1` bearish CVD flip, `0` none. */
    val cvdFlipSide: Int = 0,
    val killZoneLabel: String? = null,
    val failedAbsorptionWarning: String? = null,
    val pocPrice: Double,
    val isEstimated: Boolean,
    val levels: List<FootprintClusterLevel>
)

/** Actionable closed-candle setup produced by the Volume Footprint Whale Pivot or Delta Flip model. */
data class WhaleOrderflowSignal(
    val kind: WhaleOrderflowKind,
    val barIndex: Int,
    val timestampMillis: Long,
    /** `+1` for LONG / BUY, `-1` for SHORT / SELL. */
    val direction: Int,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val target3: Double,
    val psychologicalTarget: Double,
    val whaleClusterPrice: Double?,
    val whaleClusterVolume: Double,
    val whaleImbalanceRatio: Double,
    val barDelta: Double,
    val prevDelta: Double,
    val deltaPct: Double,
    val prevCumulativeDelta: Double = 0.0,
    val cumulativeDelta: Double = 0.0,
    val relativeVolume: Double,
    val hasAbsorption: Boolean,
    val hasWhaleAggression: Boolean,
    val isDeltaFlip: Boolean,
    val isCvdFlip: Boolean = false,
    val killZoneLabel: String? = null,
    val isEstimated: Boolean,
    val confidenceScore: Int,
    val headline: String,
    val reasons: List<String>
) {
    val isLong: Boolean get() = direction > 0
}

/** Complete Volume Footprint Whale Pivot & Delta Flip analysis snapshot for a symbol/timeframe. */
data class WhalePivotAnalysis(
    val bars: List<WhaleBarRead> = emptyList(),
    val signals: List<WhaleOrderflowSignal> = emptyList(),
    val latestBar: WhaleBarRead? = null,
    val latestSignal: WhaleOrderflowSignal? = null,
    val whalePivotCount: Int = 0,
    val deltaFlipCount: Int = 0,
    val cvdFlipCount: Int = 0,
    val killZones: SessionKillZones = SessionKillZones.EMPTY,
    val failedAbsorptionWarning: String? = null,
    val isEstimated: Boolean = true
) {
    companion object {
        val EMPTY = WhalePivotAnalysis()
    }
}

/**
 * Pure-Kotlin order-flow engine implementing the **Volume Footprint Whale Pivot Model**
 * (Absorption + Whale Aggression Cluster + Delta Flip) and standalone **Delta Flip** signals.
 *
 * Uses live exchange-reported [FootprintBar] clusters whenever tick aggressor data is available,
 * and gracefully decomposes OHLCV candles into quantized intrabar bid/ask footprint clusters
 * (honestly flagged `isEstimated = true`) on LTP/OHLCV feeds (NSE/BSE/MCX/Forex/US).
 */
object WhalePivotDeltaFlipEngine {

    private const val MIN_BARS = 20
    private const val LEVEL_COUNT = 6

    fun evaluate(
        candles: List<Candle>,
        footprintBars: List<FootprintBar> = emptyList(),
        segment: MarketSegment? = null
    ): WhalePivotAnalysis {
        if (candles.size < 5) return WhalePivotAnalysis.EMPTY

        val sorted = candles.sortedBy { it.timestamp.toEpochMilli() }
        val exactFootprintByStart = footprintBars
            .filter { !it.isAggressorEstimated && it.sortedPriceLevelsDesc.isNotEmpty() }
            .associateBy { it.barStartMillis }

        val atr14 = computeAtr14(sorted)
        val smaVol20 = computeVolumeSma20(sorted)

        val bars = ArrayList<WhaleBarRead>(sorted.size)
        val signals = mutableListOf<WhaleOrderflowSignal>()
        var runningCvd = 0.0
        var lastSessionDay: Long? = null
        var prevSessionHigh: Double? = null
        var prevSessionLow: Double? = null
        var currSessionHigh: Double? = null
        var currSessionLow: Double? = null
        var currIbHigh: Double? = null
        var currIbLow: Double? = null
        var vwapNum = 0.0
        var vwapDen = 0.0
        var latestKillZones = SessionKillZones.EMPTY

        for (i in sorted.indices) {
            val c = sorted[i]
            val ts = c.timestamp.toEpochMilli()
            val sessionDay = SessionCalendar.sessionDayKey(ts, segment)
            if (lastSessionDay != null && sessionDay != lastSessionDay) {
                prevSessionHigh = currSessionHigh
                prevSessionLow = currSessionLow
                currSessionHigh = null
                currSessionLow = null
                currIbHigh = null
                currIbLow = null
                vwapNum = 0.0
                vwapDen = 0.0
                runningCvd = 0.0
            }
            lastSessionDay = sessionDay
            currSessionHigh = if (currSessionHigh == null) c.high else max(currSessionHigh, c.high)
            currSessionLow = if (currSessionLow == null) c.low else min(currSessionLow, c.low)
            if (isInInitialBalanceWindow(ts, segment)) {
                currIbHigh = if (currIbHigh == null) c.high else max(currIbHigh, c.high)
                currIbLow = if (currIbLow == null) c.low else min(currIbLow, c.low)
            }
            val typical = (c.high + c.low + c.close) / 3.0
            val volSafe = c.volume.coerceAtLeast(0.0)
            if (volSafe > 0.0) {
                vwapNum += typical * volSafe
                vwapDen += volSafe
            }
            val sessionVwap = if (vwapDen > 0.0) vwapNum / vwapDen else null
            latestKillZones = SessionKillZones(
                pdh = prevSessionHigh,
                pdl = prevSessionLow,
                ibHigh = currIbHigh,
                ibLow = currIbLow,
                sessionVwap = sessionVwap
            )

            val avgVol = smaVol20[i].coerceAtLeast(1.0)
            val vol = c.volume.coerceAtLeast(0.0)
            val relVol = if (avgVol > 0.0) vol / avgVol else 1.0
            val range = max(c.high - c.low, 1e-9)
            val bodyHigh = max(c.open, c.close)
            val bodyLow = min(c.open, c.close)
            val lowerWick = max(0.0, bodyLow - c.low)
            val upperWick = max(0.0, c.high - bodyHigh)
            val closeLoc = ((c.close - c.low) / range).coerceIn(0.0, 1.0)

            val exactFp = exactFootprintByStart[ts]
            val barDelta: Double
            val isEstimated: Boolean
            val levels: List<FootprintClusterLevel>
            val pocPrice: Double

            if (exactFp != null) {
                barDelta = exactFp.delta
                isEstimated = false
                levels = buildLevelsFromExactFootprint(exactFp)
                pocPrice = exactFp.pocPrice?.toDouble() ?: levels.maxByOrNull { it.totalVolume }?.price ?: c.close
            } else {
                val exactDelta = c.delta
                isEstimated = exactDelta == null
                barDelta = if (exactDelta != null && exactDelta.isFinite()) {
                    exactDelta
                } else {
                    estimateIntrabarDelta(c, closeLoc, range)
                }
                levels = synthesizeFootprintLevels(
                    candle = c,
                    barDelta = barDelta,
                    lowerWickRatio = lowerWick / range,
                    upperWickRatio = upperWick / range
                )
                pocPrice = levels.maxByOrNull { it.totalVolume }?.price ?: c.close
            }

            val prevCvd = runningCvd
            runningCvd += barDelta
            val deltaPct = if (vol > 0.0) ((barDelta / vol) * 100.0).coerceIn(-100.0, 100.0) else 0.0
            val prevBar = bars.lastOrNull()
            val prevDelta = prevBar?.barDelta ?: 0.0
            val prev2Bar = if (bars.size >= 2) bars[bars.size - 2] else null
            val prev3Bar = if (bars.size >= 3) bars[bars.size - 3] else null

            // Pillar 1: Absorption (passive limit orders absorbing aggressive market flow at extremes)
            val bullWickAbsorb = (lowerWick / range) >= 0.30 && closeLoc >= 0.50 && relVol >= 1.15
            val bearWickAbsorb = (upperWick / range) >= 0.30 && closeLoc <= 0.50 && relVol >= 1.15
            val bullTwoBarAbsorb = prevBar != null &&
                prevBar.barDelta < 0.0 &&
                prevBar.close < prevBar.open &&
                prevBar.volume >= prevBar.avgVolume20 * 1.15 &&
                c.low <= prevBar.low * 1.0015 &&
                c.close > prevBar.open &&
                barDelta > 0.0
            val bearTwoBarAbsorb = prevBar != null &&
                prevBar.barDelta > 0.0 &&
                prevBar.close > prevBar.open &&
                prevBar.volume >= prevBar.avgVolume20 * 1.15 &&
                c.high >= prevBar.high * 0.9985 &&
                c.close < prevBar.open &&
                barDelta < 0.0

            val absorptionSide = when {
                (bullWickAbsorb || bullTwoBarAbsorb) && !(bearWickAbsorb || bearTwoBarAbsorb) -> 1
                (bearWickAbsorb || bearTwoBarAbsorb) && !(bullWickAbsorb || bullTwoBarAbsorb) -> -1
                bullWickAbsorb && barDelta > 0.0 -> 1
                bearWickAbsorb && barDelta < 0.0 -> -1
                else -> 0
            }
            val hasAbsorption = absorptionSide != 0

            // Pillar 2: Whale Aggression Cluster (heavy imbalanced volume node inside the footprint)
            val whaleLevel = levels
                .filter { it.isWhaleCluster }
                .maxByOrNull { it.totalVolume * it.imbalanceRatio }
            val whaleSide = when {
                whaleLevel == null || relVol < 1.15 -> 0
                whaleLevel.askVolume > whaleLevel.bidVolume -> 1
                whaleLevel.bidVolume > whaleLevel.askVolume -> -1
                else -> 0
            }
            val hasWhaleAggression = whaleSide != 0 && whaleLevel != null

            // Pillar 3A: Single-bar Delta Flip (decisive polarity reversal across zero right at candle close)
            val prevBearishFlow = prevBar != null && (
                prevBar.barDelta < -prevBar.volume * 0.05 ||
                    (prev2Bar != null && (prevBar.barDelta + prev2Bar.barDelta) < -avgVol * 0.12)
                )
            val prevBullishFlow = prevBar != null && (
                prevBar.barDelta > prevBar.volume * 0.05 ||
                    (prev2Bar != null && (prevBar.barDelta + prev2Bar.barDelta) > avgVol * 0.12)
                )
            val bullDeltaFlip = prevBearishFlow &&
                barDelta > 0.0 &&
                deltaPct >= 20.0 &&
                (c.close >= c.open || closeLoc >= 0.58)
            val bearDeltaFlip = prevBullishFlow &&
                barDelta < 0.0 &&
                deltaPct <= -20.0 &&
                (c.close <= c.open || closeLoc <= 0.42)

            // Pillar 3B: Rapid Cumulative Delta (CVD) Flip — session CVD crosses zero OR reverses
            // a steep 2–3 bar cumulative pressure slope on elevated volume.
            val cvdZeroCrossBull = prevCvd < -avgVol * 0.15 &&
                runningCvd > avgVol * 0.08 &&
                barDelta >= avgVol * 0.45 &&
                (c.close >= c.open || closeLoc >= 0.55)
            val cvdZeroCrossBear = prevCvd > avgVol * 0.15 &&
                runningCvd < -avgVol * 0.08 &&
                barDelta <= -avgVol * 0.45 &&
                (c.close <= c.open || closeLoc <= 0.45)

            val priorSlope = if (prevBar != null && prev3Bar != null) {
                prevBar.cumulativeDelta - prev3Bar.cumulativeDelta
            } else {
                0.0
            }
            val recentCvdSwing = if (prev2Bar != null) runningCvd - prev2Bar.cumulativeDelta else barDelta
            val cvdMomentumFlipBull = priorSlope < -avgVol * 0.65 &&
                recentCvdSwing > avgVol * 0.75 &&
                barDelta > avgVol * 0.40 &&
                deltaPct >= 22.0 &&
                c.close > c.open
            val cvdMomentumFlipBear = priorSlope > avgVol * 0.65 &&
                recentCvdSwing < -avgVol * 0.75 &&
                barDelta < -avgVol * 0.40 &&
                deltaPct <= -22.0 &&
                c.close < c.open

            val cvdFlipSide = when {
                cvdZeroCrossBull || cvdMomentumFlipBull -> 1
                cvdZeroCrossBear || cvdMomentumFlipBear -> -1
                else -> 0
            }
            val isCvdFlip = cvdFlipSide != 0

            val deltaFlipSide = when {
                bullDeltaFlip -> 1
                bearDeltaFlip -> -1
                cvdFlipSide != 0 -> cvdFlipSide
                else -> 0
            }
            val isDeltaFlip = deltaFlipSide != 0

            val atr = atr14[i].coerceAtLeast(range * 0.5).coerceAtLeast(c.close * 0.0005)
            val killZoneLabel = matchKillZone(
                candle = c,
                killZones = latestKillZones,
                tolerance = max(atr * 0.35, c.close * 0.0012),
                directionHint = if (deltaFlipSide != 0) deltaFlipSide else absorptionSide
            )

            // Failed Absorption / Early POC Migration detector (Playbook 4-warning checklist)
            val failedAbsorptionWarning = detectFailedAbsorption(
                current = c,
                currentPoc = pocPrice,
                currentDelta = barDelta,
                prevBar = prevBar,
                prev2Bar = prev2Bar
            )

            val barRead = WhaleBarRead(
                barIndex = i,
                timestampMillis = ts,
                open = c.open,
                high = c.high,
                low = c.low,
                close = c.close,
                volume = vol,
                avgVolume20 = avgVol,
                barDelta = barDelta,
                prevDelta = prevDelta,
                deltaPct = deltaPct,
                cumulativeDelta = runningCvd,
                prevCumulativeDelta = prevCvd,
                hasAbsorption = hasAbsorption,
                absorptionSide = absorptionSide,
                hasWhaleAggression = hasWhaleAggression,
                whaleSide = whaleSide,
                whaleClusterPrice = whaleLevel?.price,
                whaleClusterVolume = whaleLevel?.totalVolume ?: 0.0,
                whaleImbalanceRatio = whaleLevel?.imbalanceRatio ?: 1.0,
                isDeltaFlip = isDeltaFlip,
                deltaFlipSide = deltaFlipSide,
                isCvdFlip = isCvdFlip,
                cvdFlipSide = cvdFlipSide,
                killZoneLabel = killZoneLabel,
                failedAbsorptionWarning = failedAbsorptionWarning,
                pocPrice = pocPrice,
                isEstimated = isEstimated,
                levels = levels
            )
            bars += barRead

            if (i < MIN_BARS - 1) continue
            val isLocalLowPivot = isNearLocalSwing(sorted, i, lookback = 8, isLow = true)
            val isLocalHighPivot = isNearLocalSwing(sorted, i, lookback = 8, isLow = false)

            // 1) Whale Pivot Model: Whale Aggression Cluster + Delta Flip + (Absorption OR Swing Pivot)
            val whalePivotLong = isDeltaFlip && deltaFlipSide == 1 &&
                hasWhaleAggression && whaleSide == 1 &&
                (absorptionSide == 1 || isLocalLowPivot)
            val whalePivotShort = isDeltaFlip && deltaFlipSide == -1 &&
                hasWhaleAggression && whaleSide == -1 &&
                (absorptionSide == -1 || isLocalHighPivot)

            if (whalePivotLong || whalePivotShort) {
                val dir = if (whalePivotLong) 1 else -1
                val entry = c.close
                val whaleAnchor = whaleLevel.price
                val rawStop = if (dir > 0) {
                    min(whaleAnchor, c.low) - atr * 0.25
                } else {
                    max(whaleAnchor, c.high) + atr * 0.25
                }
                val (sl, risk) = clampStop(entry, rawStop, dir, atr)
                val psychTarget = nextPsychologicalLevel(entry, dir, minDistance = risk * 1.25)
                val (t1, t2, t3) = buildTargets(entry, dir, risk, psychTarget)

                val conf = computeConfidence(
                    kind = WhaleOrderflowKind.WHALE_PIVOT,
                    hasAbsorption = absorptionSide == dir,
                    hasWhale = true,
                    relVol = relVol,
                    absDeltaPct = abs(deltaPct),
                    imbalanceRatio = whaleLevel.imbalanceRatio,
                    isPivot = if (dir > 0) isLocalLowPivot else isLocalHighPivot,
                    isEstimated = isEstimated
                )

                val sideWord = if (dir > 0) "LONG" else "SHORT"
                val whaleWord = if (dir > 0) "Whale Buyer" else "Whale Seller"
                val reasons = buildList {
                    add(
                        "Whale Pivot $sideWord: $whaleWord cluster (${formatCompact(whaleLevel.totalVolume)} vol, " +
                            "${String.format(Locale.US, "%.1fx", whaleLevel.imbalanceRatio)} imbalance) @ ${formatPrice(whaleAnchor)}"
                    )
                    add(
                        "Delta Flip confirmed at close: ${formatSigned(prevDelta)} → ${formatSigned(barDelta)} " +
                            "(${String.format(Locale.US, "%+.0f%%", deltaPct)} bar delta)"
                    )
                    if (isCvdFlip && cvdFlipSide == dir) {
                        add("Rapid Cumulative Delta (CVD) Flip: ${formatSigned(prevCvd)} → ${formatSigned(runningCvd)}")
                    }
                    if (killZoneLabel != null) {
                        add("Kill Zone confluence: $killZoneLabel")
                    }
                    if (absorptionSide == dir) {
                        add(
                            if (dir > 0) "Passive buy absorption defended lower footprint wick (${String.format(Locale.US, "%.1fx", relVol)} avg vol)"
                            else "Passive sell absorption capped upper footprint wick (${String.format(Locale.US, "%.1fx", relVol)} avg vol)"
                        )
                    }
                    add("SL anchored beyond whale footprint zone (${formatPrice(sl)}); key psychological target ${formatPrice(psychTarget)}")
                }

                signals += WhaleOrderflowSignal(
                    kind = WhaleOrderflowKind.WHALE_PIVOT,
                    barIndex = i,
                    timestampMillis = ts,
                    direction = dir,
                    entryPrice = entry,
                    stopLoss = sl,
                    target1 = t1,
                    target2 = t2,
                    target3 = t3,
                    psychologicalTarget = psychTarget,
                    whaleClusterPrice = whaleAnchor,
                    whaleClusterVolume = whaleLevel.totalVolume,
                    whaleImbalanceRatio = whaleLevel.imbalanceRatio,
                    barDelta = barDelta,
                    prevDelta = prevDelta,
                    deltaPct = deltaPct,
                    prevCumulativeDelta = prevCvd,
                    cumulativeDelta = runningCvd,
                    relativeVolume = relVol,
                    hasAbsorption = absorptionSide == dir,
                    hasWhaleAggression = true,
                    isDeltaFlip = true,
                    isCvdFlip = isCvdFlip && cvdFlipSide == dir,
                    killZoneLabel = killZoneLabel,
                    isEstimated = isEstimated,
                    confidenceScore = (conf + (if (killZoneLabel != null) 3 else 0) + (if (isCvdFlip && cvdFlipSide == dir) 3 else 0)).coerceIn(58, 96),
                    headline = if (isCvdFlip && cvdFlipSide == dir) {
                        "Whale Pivot $sideWord · CVD Flip"
                    } else {
                        "Whale Pivot $sideWord · Delta Flip"
                    },
                    reasons = reasons
                )
            } else if ((isDeltaFlip && relVol >= 1.15 && abs(deltaPct) >= 26.0) || (isCvdFlip && relVol >= 1.10)) {
                // 2) Standalone Delta Flip or Rapid Cumulative Delta (CVD) Flip Signal
                val dir = if (isCvdFlip) cvdFlipSide else deltaFlipSide
                val entry = c.close
                val rawStop = if (dir > 0) c.low - atr * 0.30 else c.high + atr * 0.30
                val (sl, risk) = clampStop(entry, rawStop, dir, atr)
                val psychTarget = nextPsychologicalLevel(entry, dir, minDistance = risk * 1.25)
                val (t1, t2, t3) = buildTargets(entry, dir, risk, psychTarget)

                val conf = computeConfidence(
                    kind = WhaleOrderflowKind.DELTA_FLIP,
                    hasAbsorption = absorptionSide == dir,
                    hasWhale = whaleSide == dir,
                    relVol = relVol,
                    absDeltaPct = abs(deltaPct),
                    imbalanceRatio = whaleLevel?.imbalanceRatio ?: 1.5,
                    isPivot = if (dir > 0) isLocalLowPivot else isLocalHighPivot,
                    isEstimated = isEstimated
                )

                val sideWord = if (dir > 0) "LONG" else "SHORT"
                val flipLabel = when {
                    isCvdFlip && dir > 0 -> "Bullish CVD Flip"
                    isCvdFlip && dir < 0 -> "Bearish CVD Flip"
                    dir > 0 -> "Bullish Delta Flip"
                    else -> "Bearish Delta Flip"
                }
                val reasons = buildList {
                    if (isCvdFlip) {
                        add(
                            "Rapid Cumulative Delta (CVD) Flip: ${formatSigned(prevCvd)} → ${formatSigned(runningCvd)} " +
                                "(bar ${formatSigned(barDelta)}, ${String.format(Locale.US, "%+.0f%%", deltaPct)})"
                        )
                    } else {
                        add(
                            "$flipLabel at candle close: ${formatSigned(prevDelta)} → ${formatSigned(barDelta)} " +
                                "(${String.format(Locale.US, "%+.0f%%", deltaPct)} net delta)"
                        )
                    }
                    if (killZoneLabel != null) {
                        add("Kill Zone confluence: $killZoneLabel")
                    }
                    add("Volume surge ${String.format(Locale.US, "%.1fx", relVol)} 20-bar average · Bar POC @ ${formatPrice(pocPrice)}")
                    if (absorptionSide == dir) {
                        add("Confirmed with opposing-wick absorption at footprint extreme")
                    }
                    add("SL beyond flip bar extreme (${formatPrice(sl)}); next psychological magnet ${formatPrice(psychTarget)}")
                }

                signals += WhaleOrderflowSignal(
                    kind = WhaleOrderflowKind.DELTA_FLIP,
                    barIndex = i,
                    timestampMillis = ts,
                    direction = dir,
                    entryPrice = entry,
                    stopLoss = sl,
                    target1 = t1,
                    target2 = t2,
                    target3 = t3,
                    psychologicalTarget = psychTarget,
                    whaleClusterPrice = whaleLevel?.takeIf { whaleSide == dir }?.price,
                    whaleClusterVolume = whaleLevel?.takeIf { whaleSide == dir }?.totalVolume ?: 0.0,
                    whaleImbalanceRatio = whaleLevel?.takeIf { whaleSide == dir }?.imbalanceRatio ?: 1.0,
                    barDelta = barDelta,
                    prevDelta = prevDelta,
                    deltaPct = deltaPct,
                    prevCumulativeDelta = prevCvd,
                    cumulativeDelta = runningCvd,
                    relativeVolume = relVol,
                    hasAbsorption = absorptionSide == dir,
                    hasWhaleAggression = whaleSide == dir,
                    isDeltaFlip = true,
                    isCvdFlip = isCvdFlip,
                    killZoneLabel = killZoneLabel,
                    isEstimated = isEstimated,
                    confidenceScore = (conf + (if (isCvdFlip) 4 else 0) + (if (killZoneLabel != null) 3 else 0)).coerceIn(58, 95),
                    headline = "$flipLabel ($sideWord)",
                    reasons = reasons
                )
            }
        }

        val latestWarning = bars.lastOrNull()?.failedAbsorptionWarning
        return WhalePivotAnalysis(
            bars = bars,
            signals = signals,
            latestBar = bars.lastOrNull(),
            latestSignal = signals.lastOrNull(),
            whalePivotCount = signals.count { it.kind == WhaleOrderflowKind.WHALE_PIVOT },
            deltaFlipCount = signals.count { it.kind == WhaleOrderflowKind.DELTA_FLIP },
            cvdFlipCount = signals.count { it.isCvdFlip },
            killZones = latestKillZones,
            failedAbsorptionWarning = latestWarning,
            isEstimated = bars.any { it.isEstimated }
        )
    }

    /**
     * Returns market-calibrated manual Volume Footprint row-size settings and peak IST liquidity
     * window for NSE/BSE Index Futures, MCX Commodities, Crypto Perps, and Forex Futures proxies.
     */
    fun calibrationFor(
        symbol: String,
        segment: MarketSegment? = null,
        timeframe: Timeframe = Timeframe.M5
    ): FootprintRowCalibration {
        val norm = symbol.trim().uppercase(Locale.US)
        val scale = when (timeframe) {
            Timeframe.M1, Timeframe.M3 -> 0.5
            Timeframe.M5 -> 1.0
            Timeframe.M15, Timeframe.M30 -> 2.0
            else -> 3.0
        }
        val compact = norm.replace(" ", "").replace("/", "").replace("-", "").replace("_", "")
        val (label, baseTicks, baseStep, window) = when {
            // Specific Indian indices first (before generic NIFTY / SENSEX)
            "BANKNIFTY" in compact || "NIFTYBANK" in compact ->
                Quad("BANKNIFTY", 100, 10.0, "9:30–11:00 & 13:45–15:00 IST")
            "FINNIFTY" in compact || "NIFTYFIN" in compact ->
                Quad("FINNIFTY", 50, 5.0, "9:30–11:00 & 13:45–15:00 IST")
            "MIDCPNIFTY" in compact || "NIFTYMIDSELECT" in compact ->
                Quad("MIDCPNIFTY", 25, 2.5, "9:30–11:00 & 13:45–15:00 IST")
            "NIFTYNXT50" in compact || "NIFTYNEXT50" in compact ->
                Quad("NIFTYNXT50", 100, 10.0, "9:30–11:00 & 13:45–15:00 IST")
            "BANKEX" in compact ->
                Quad("BANKEX", 100, 10.0, "9:30–11:00 & 13:45–15:00 IST")
            "SENSEX50" in compact ->
                Quad("SENSEX50", 50, 5.0, "9:30–11:00 & 13:45–15:00 IST")
            "NIFTY" in compact ->
                Quad("NIFTY", 50, 5.0, "9:30–11:00 & 13:45–15:00 IST")
            "SENSEX" in compact ->
                Quad("SENSEX", 300, 15.0, "9:30–11:00 & 13:45–15:00 IST")
            // MCX Commodities
            "CRUDE" in compact ->
                Quad("CRUDEOIL", 5, 5.0, "18:00–22:30 IST")
            "NATURALGAS" in compact || "NATGAS" in compact ->
                Quad("NATURALGAS", 5, 0.50, "18:00–22:30 IST")
            "COPPER" in compact && (segment == null || segment == MarketSegment.MCX) ->
                Quad("MCX COPPER", 10, 0.50, "18:00–22:30 IST")
            "ZINC" in compact && (segment == null || segment == MarketSegment.MCX) ->
                Quad("MCX ZINC", 10, 0.50, "18:00–22:30 IST")
            "GOLD" in compact && segment == MarketSegment.MCX ->
                Quad("MCX GOLD", 25, 25.0, "17:30–22:30 IST")
            "SILVER" in compact && (segment == null || segment == MarketSegment.MCX) ->
                Quad("MCX SILVER", 50, 50.0, "17:30–22:30 IST")
            // NSE CDS Currency Derivatives
            "USDINR" in compact || "EURINR" in compact || "GBPINR" in compact || "JPYINR" in compact ->
                Quad("NSE CDS", 10, 0.025, "09:15–11:30 & 14:00–16:45 IST")
            // Crypto Perpetuals
            "BTC" in compact ->
                Quad("BTC PERP", 250, 25.0, "18:30–01:30 IST (US)")
            "ETH" in compact ->
                Quad("ETH PERP", 200, 2.0, "18:30–01:30 IST (US)")
            "SOL" in compact ->
                Quad("SOL PERP", 20, 0.20, "18:30–01:30 IST (US)")
            // Spot Metals & Global Forex (CME Futures Proxy)
            "XAU" in compact || "GOLD" in compact ->
                Quad("COMEX GC1!", 10, 1.0, "17:30–22:30 IST")
            "XAG" in compact ->
                Quad("COMEX SI1!", 10, 0.05, "17:30–22:30 IST")
            "EURUSD" in compact || "GBPUSD" in compact || "AUDUSD" in compact ||
                "USDCAD" in compact || "USDCHF" in compact || "NZDUSD" in compact ->
                Quad("CME FX", 5, 0.00025, "12:30–15:30 & 17:30–21:30 IST")
            "USDJPY" in compact || "EURJPY" in compact || "GBPJPY" in compact ->
                Quad("CME 6J", 5, 0.025, "12:30–15:30 & 17:30–21:30 IST")
            // US & Indian Equities / Stock F&O
            segment == MarketSegment.US_STOCK ->
                Quad(norm.take(10), 25, 0.25, "19:00–22:30 IST (NY)")
            else -> Quad(
                norm.take(10),
                when (segment) {
                    MarketSegment.FOREX -> 5
                    MarketSegment.CRYPTO -> 20
                    else -> 20
                },
                when (segment) {
                    MarketSegment.FOREX -> 0.0005
                    MarketSegment.CRYPTO -> 0.50
                    MarketSegment.NSE, MarketSegment.BSE -> 1.0
                    else -> 2.5
                },
                when (segment) {
                    MarketSegment.MCX -> "17:30–22:30 IST"
                    MarketSegment.CRYPTO -> "18:30–01:30 IST (US)"
                    MarketSegment.FOREX -> "12:30–15:30 & 17:30–21:30 IST"
                    else -> "9:30–11:00 & 13:45–15:00 IST"
                }
            )
        }
        return FootprintRowCalibration(
            instrumentLabel = label,
            ticksPerRow = max(1, (baseTicks * scale).roundToInt()),
            pointStep = baseStep * scale,
            peakWindowIst = window
        )
    }

    private data class Quad(val a: String, val b: Int, val c: Double, val d: String)

    private fun isInInitialBalanceWindow(tsMillis: Long, segment: MarketSegment?): Boolean {
        val ist = Instant.ofEpochMilli(tsMillis).atZone(ZoneId.of("Asia/Kolkata")).toLocalTime()
        return when (segment) {
            MarketSegment.MCX, MarketSegment.FOREX ->
                !ist.isBefore(LocalTime.of(17, 30)) && ist.isBefore(LocalTime.of(18, 30))
            MarketSegment.CRYPTO ->
                !ist.isBefore(LocalTime.of(19, 0)) && ist.isBefore(LocalTime.of(20, 0))
            MarketSegment.US_STOCK ->
                !ist.isBefore(LocalTime.of(19, 0)) && ist.isBefore(LocalTime.of(20, 0))
            else ->
                !ist.isBefore(LocalTime.of(9, 15)) && ist.isBefore(LocalTime.of(10, 15))
        }
    }

    private fun matchKillZone(
        candle: Candle,
        killZones: SessionKillZones,
        tolerance: Double,
        directionHint: Int
    ): String? {
        val lo = candle.low - tolerance
        val hi = candle.high + tolerance
        if (directionHint >= 0) {
            killZones.pdl?.let { pdl ->
                if (candle.low <= pdl + tolerance && candle.close >= pdl - tolerance * 0.5) return "PDL Sweep"
            }
            killZones.ibLow?.let { ibl ->
                if (candle.low <= ibl + tolerance && candle.close >= ibl - tolerance * 0.5) return "IB Low Sweep"
            }
        }
        if (directionHint <= 0) {
            killZones.pdh?.let { pdh ->
                if (candle.high >= pdh - tolerance && candle.close <= pdh + tolerance * 0.5) return "PDH Sweep"
            }
            killZones.ibHigh?.let { ibh ->
                if (candle.high >= ibh - tolerance && candle.close <= ibh + tolerance * 0.5) return "IB High Sweep"
            }
        }
        killZones.sessionVwap?.let { vwap ->
            if (vwap in lo..hi) return "Session VWAP"
        }
        return null
    }

    private fun detectFailedAbsorption(
        current: Candle,
        currentPoc: Double,
        currentDelta: Double,
        prevBar: WhaleBarRead?,
        prev2Bar: WhaleBarRead?
    ): String? {
        val anchor = listOfNotNull(prevBar, prev2Bar).firstOrNull { it.hasAbsorption } ?: return null
        val anchorRange = max(anchor.high - anchor.low, 1e-6)
        return when (anchor.absorptionSide) {
            1 -> {
                val lowerWickZone = anchor.low + anchorRange * 0.30
                val retestedWick = current.low <= lowerWickZone
                val pocMigratedDown = currentPoc < anchor.pocPrice
                val brokeBelowWick = current.close < anchor.low && currentDelta < 0.0
                when {
                    brokeBelowWick -> "FAILED BUY ABSORPTION · Closed below wick — Trap-Flip SHORT valid"
                    retestedWick && pocMigratedDown && currentDelta < 0.0 ->
                        "EARLY EXIT WARNING · POC migrated into lower absorption wick"
                    else -> null
                }
            }
            -1 -> {
                val upperWickZone = anchor.high - anchorRange * 0.30
                val retestedWick = current.high >= upperWickZone
                val pocMigratedUp = currentPoc > anchor.pocPrice
                val brokeAboveWick = current.close > anchor.high && currentDelta > 0.0
                when {
                    brokeAboveWick -> "FAILED SELL ABSORPTION · Closed above wick — Trap-Flip LONG valid"
                    retestedWick && pocMigratedUp && currentDelta > 0.0 ->
                        "EARLY EXIT WARNING · POC migrated into upper absorption wick"
                    else -> null
                }
            }
            else -> null
        }
    }

    /**
     * Finds the next clean psychological round level in [direction] (`+1` above, `-1` below)
     * at least [minDistance] away from [entryPrice] (e.g. `600`, `24,500`, `100,000`, `1.1000`).
     */
    fun nextPsychologicalLevel(entryPrice: Double, direction: Int, minDistance: Double): Double {
        if (!entryPrice.isFinite() || entryPrice <= 0.0) return entryPrice
        val safeDist = max(minDistance, entryPrice * 0.002)
        val step = psychologicalStepFor(entryPrice)
        val targetMin = if (direction > 0) entryPrice + safeDist else entryPrice - safeDist
        return if (direction > 0) {
            ceil(targetMin / step) * step
        } else {
            max(step, floor(targetMin / step) * step)
        }
    }

    internal fun psychologicalStepFor(price: Double): Double {
        val absP = abs(price).coerceAtLeast(1e-6)
        return when {
            absP >= 50_000.0 -> 500.0
            absP >= 10_000.0 -> 100.0
            absP >= 2_000.0 -> 50.0
            absP >= 500.0 -> 25.0
            absP >= 100.0 -> 10.0
            absP >= 20.0 -> 2.0
            absP >= 5.0 -> 0.5
            absP >= 0.5 -> 0.005
            else -> {
                val mag = 10.0.pow(floor(log10(absP)) - 1.0)
                max(mag * 0.5, 0.0005)
            }
        }
    }

    private fun estimateIntrabarDelta(candle: Candle, closeLoc: Double, range: Double): Double {
        val vol = candle.volume.coerceAtLeast(0.0)
        if (vol <= 0.0) return 0.0
        val bodyNorm = ((candle.close - candle.open) / range).coerceIn(-1.0, 1.0)
        // Combines close location within high-low range with candle body polarity.
        val pressure = ((closeLoc - 0.5) * 1.45 + bodyNorm * 0.55).coerceIn(-0.92, 0.92)
        return vol * pressure
    }

    private fun buildLevelsFromExactFootprint(fp: FootprintBar): List<FootprintClusterLevel> {
        val prices = fp.sortedPriceLevelsDesc
        if (prices.isEmpty()) return emptyList()
        val totals = prices.map { (fp.bidVolumeByPrice[it] ?: 0.0) + (fp.askVolumeByPrice[it] ?: 0.0) }
        val avgLevelVol = (totals.sum() / prices.size.coerceAtLeast(1)).coerceAtLeast(1e-6)
        val poc = fp.pocPrice

        return prices.map { p ->
            val bid = fp.bidVolumeByPrice[p] ?: 0.0
            val ask = fp.askVolumeByPrice[p] ?: 0.0
            val total = bid + ask
            val ratio = imbalanceRatio(bid, ask)
            val isWhale = total >= avgLevelVol * 1.55 && ratio >= 2.1
            FootprintClusterLevel(
                price = p.toDouble(),
                bidVolume = bid,
                askVolume = ask,
                delta = ask - bid,
                totalVolume = total,
                imbalanceRatio = ratio,
                isWhaleCluster = isWhale,
                isPoc = poc != null && poc.compareTo(p) == 0
            )
        }
    }

    private fun synthesizeFootprintLevels(
        candle: Candle,
        barDelta: Double,
        lowerWickRatio: Double,
        upperWickRatio: Double
    ): List<FootprintClusterLevel> {
        val totalVol = candle.volume.coerceAtLeast(0.0)
        val range = max(candle.high - candle.low, 1e-9)
        val isBullish = barDelta >= 0.0
        val baseAskShare = if (totalVol > 0.0) {
            ((totalVol + barDelta) / (2.0 * totalVol)).coerceIn(0.06, 0.94)
        } else {
            0.5
        }

        // Concentrate volume around the body + absorption wick extreme so the footprint reflects
        // where aggressive orders stepped in (lower half for whale buyers, upper half for whale sellers).
        val rawLevels = (0 until LEVEL_COUNT).map { idx ->
            val fracFromTop = idx.toDouble() / (LEVEL_COUNT - 1).toDouble()
            val price = candle.high - fracFromTop * range
            val inBody = price in min(candle.open, candle.close)..max(candle.open, candle.close)
            val nearLow = fracFromTop >= 0.65
            val nearHigh = fracFromTop <= 0.35

            val weight = when {
                isBullish && nearLow && lowerWickRatio >= 0.25 -> 2.15
                !isBullish && nearHigh && upperWickRatio >= 0.25 -> 2.15
                isBullish && idx == LEVEL_COUNT - 2 -> 1.85
                !isBullish && idx == 1 -> 1.85
                inBody -> 1.35
                else -> 0.72
            }
            // Tilt imbalance sharpest at the whale entry zone.
            val localAskShare = when {
                isBullish && (nearLow || idx == LEVEL_COUNT - 2) -> (baseAskShare + 0.14).coerceIn(0.10, 0.94)
                !isBullish && (nearHigh || idx == 1) -> (baseAskShare - 0.14).coerceIn(0.06, 0.90)
                else -> baseAskShare
            }
            Triple(price, weight, localAskShare)
        }

        val weightSum = rawLevels.sumOf { it.second }.coerceAtLeast(1e-6)
        val avgLevelVol = (totalVol / LEVEL_COUNT.toDouble()).coerceAtLeast(1e-6)
        val prelim = rawLevels.map { (price, weight, askShare) ->
            val levelVol = totalVol * (weight / weightSum)
            val ask = levelVol * askShare
            val bid = levelVol * (1.0 - askShare)
            val ratio = imbalanceRatio(bid, ask)
            val isWhale = levelVol >= avgLevelVol * 1.40 && ratio >= 2.0
            FootprintClusterLevel(
                price = price,
                bidVolume = bid,
                askVolume = ask,
                delta = ask - bid,
                totalVolume = levelVol,
                imbalanceRatio = ratio,
                isWhaleCluster = isWhale,
                isPoc = false
            )
        }
        val pocIdx = prelim.indices.maxByOrNull { prelim[it].totalVolume } ?: 0
        return prelim.mapIndexed { idx, lvl ->
            if (idx == pocIdx) lvl.copy(isPoc = true) else lvl
        }
    }

    private fun imbalanceRatio(bid: Double, ask: Double): Double {
        val hi = max(bid, ask)
        val lo = min(bid, ask)
        if (hi <= 0.0) return 1.0
        if (lo <= 1e-6) return 9.9
        return (hi / lo).coerceAtMost(9.9)
    }

    private fun isNearLocalSwing(
        candles: List<Candle>,
        index: Int,
        lookback: Int,
        isLow: Boolean
    ): Boolean {
        val start = (index - lookback).coerceAtLeast(0)
        val window = candles.subList(start, index + 1)
        if (window.size < 3) return false
        val current = candles[index]
        return if (isLow) {
            val minLow = window.minOf { it.low }
            val recentMin = candles.subList((index - 2).coerceAtLeast(start), index + 1).minOf { it.low }
            recentMin <= minLow * 1.0015 || current.low <= minLow * 1.0025
        } else {
            val maxHigh = window.maxOf { it.high }
            val recentMax = candles.subList((index - 2).coerceAtLeast(start), index + 1).maxOf { it.high }
            recentMax >= maxHigh * 0.9985 || current.high >= maxHigh * 0.9975
        }
    }

    private fun clampStop(
        entry: Double,
        rawStop: Double,
        direction: Int,
        atr: Double
    ): Pair<Double, Double> {
        val minRisk = max(atr * 0.40, entry * 0.0012)
        val maxRisk = max(atr * 2.40, minRisk * 1.5)
        val rawDist = if (direction > 0) entry - rawStop else rawStop - entry
        val risk = rawDist.coerceIn(minRisk, maxRisk)
        val sl = if (direction > 0) entry - risk else entry + risk
        return sl to risk
    }

    private fun buildTargets(
        entry: Double,
        direction: Int,
        risk: Double,
        psychTarget: Double
    ): Triple<Double, Double, Double> {
        val psychDist = if (direction > 0) psychTarget - entry else entry - psychTarget
        val psychR = if (risk > 0.0) psychDist / risk else 0.0
        val t1Dist = if (psychR in 1.25..2.10) psychDist else risk * 1.5
        val t2Dist = max(t1Dist + risk * 0.85, risk * 2.5)
        val t3Dist = max(t2Dist + risk * 1.0, risk * 3.5)
        return if (direction > 0) {
            Triple(entry + t1Dist, entry + t2Dist, entry + t3Dist)
        } else {
            Triple(max(0.01, entry - t1Dist), max(0.01, entry - t2Dist), max(0.01, entry - t3Dist))
        }
    }

    private fun computeConfidence(
        kind: WhaleOrderflowKind,
        hasAbsorption: Boolean,
        hasWhale: Boolean,
        relVol: Double,
        absDeltaPct: Double,
        imbalanceRatio: Double,
        isPivot: Boolean,
        isEstimated: Boolean
    ): Int {
        var score = if (kind == WhaleOrderflowKind.WHALE_PIVOT) 72 else 64
        if (hasAbsorption) score += 7
        if (hasWhale) score += 6
        if (isPivot) score += 4
        if (relVol >= 1.8) score += 5 else if (relVol >= 1.4) score += 3
        if (absDeltaPct >= 45.0) score += 4 else if (absDeltaPct >= 32.0) score += 2
        if (imbalanceRatio >= 3.0) score += 3
        if (!isEstimated) score += 3
        return score.coerceIn(58, 95)
    }

    private fun computeAtr14(candles: List<Candle>): DoubleArray {
        val out = DoubleArray(candles.size)
        var prevAtr = 0.0
        for (i in candles.indices) {
            val c = candles[i]
            val tr = if (i == 0) {
                c.high - c.low
            } else {
                val prevClose = candles[i - 1].close
                max(c.high - c.low, max(abs(c.high - prevClose), abs(c.low - prevClose)))
            }
            prevAtr = when {
                i == 0 -> tr
                i < 14 -> ((prevAtr * i) + tr) / (i + 1)
                else -> (prevAtr * 13.0 + tr) / 14.0
            }
            out[i] = prevAtr
        }
        return out
    }

    private fun computeVolumeSma20(candles: List<Candle>): DoubleArray {
        val out = DoubleArray(candles.size)
        var sum = 0.0
        for (i in candles.indices) {
            sum += candles[i].volume.coerceAtLeast(0.0)
            if (i >= 20) {
                sum -= candles[i - 20].volume.coerceAtLeast(0.0)
            }
            val count = (i + 1).coerceAtMost(20)
            out[i] = sum / count.toDouble()
        }
        return out
    }

    internal fun formatCompact(v: Double): String {
        val a = abs(v)
        return when {
            a >= 1_000_000.0 -> String.format(Locale.US, "%.1fM", v / 1_000_000.0)
            a >= 1_000.0 -> String.format(Locale.US, "%.1fK", v / 1_000.0)
            else -> v.roundToInt().toString()
        }
    }

    internal fun formatSigned(v: Double): String {
        val sign = if (v >= 0.0) "+" else "-"
        return "$sign${formatCompact(abs(v))}"
    }

    private fun formatPrice(v: Double): String = when {
        abs(v) >= 100.0 -> String.format(Locale.US, "%,.2f", v)
        abs(v) >= 1.0 -> String.format(Locale.US, "%.3f", v)
        else -> String.format(Locale.US, "%.4f", v)
    }
}
