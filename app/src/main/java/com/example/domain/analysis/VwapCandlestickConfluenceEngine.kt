package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.pattern.CandleQuality
import com.example.domain.pattern.CandlestickGeometry
import com.example.domain.pattern.InstitutionalCandleFilters
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * High-accuracy candlestick confirmation families gated by VWAP Bands, structural zone
 * proximity, close quality, and RVOL (when volume feed is present).
 */
enum class VwapCandlePatternKind(
    val label: String,
    val chartTag: String,
    val groupKey: String,
    val isLong: Boolean
) {
    DOJI_BREAKOUT_LONG("Doji Breakout Long", "DOJI↑", "DOJI", true),
    DOJI_BREAKOUT_SHORT("Doji Breakout Short", "DOJI↓", "DOJI", false),
    HAMMER_CONFIRMED("Hammer Confirmed", "HAM↑", "PIN", true),
    SHOOTING_STAR_CONFIRMED("Shooting Star Confirmed", "STAR↓", "PIN", false),
    BULLISH_ENGULFING("Bullish Engulfing", "ENG↑", "ENGULF", true),
    BEARISH_ENGULFING("Bearish Engulfing", "ENG↓", "ENGULF", false),
    MORNING_STAR("Morning Star", "M★↑", "STAR", true),
    EVENING_STAR("Evening Star", "E★↓", "STAR", false)
}

/** A single verified, closed-candle VWAP/Zone-confirmed candlestick signal. */
data class VwapConfirmedCandleSignal(
    val index: Int,
    val timestampMillis: Long,
    val kind: VwapCandlePatternKind,
    val price: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val rrToT1: Double,
    val confidenceScore: Int,
    val rvol: Double,
    val vwapZoneLabel: String,
    val confluenceTags: List<String>,
    val reason: String
) {
    val isLong: Boolean get() = kind.isLong
    val riskPoints: Double get() = abs(price - stopLoss)

    /** Maps to [VwapSignalMarker] so the signal can be evaluated by [VwapBacktestEngine]. */
    fun toBacktestMarker(): VwapSignalMarker = VwapSignalMarker(
        index = index,
        timestampMillis = timestampMillis,
        kind = when (kind.groupKey) {
            "DOJI" -> if (isLong) VwapSignalKind.PULLBACK_BUY else VwapSignalKind.PULLBACK_SELL
            else -> if (isLong) VwapSignalKind.FADE_LONG else VwapSignalKind.FADE_SHORT
        },
        price = price,
        stopLoss = stopLoss,
        target1 = target1,
        target2 = target2,
        rrToT1 = rrToT1,
        confidenceScore = confidenceScore,
        rvol = rvol,
        regime = if (kind.groupKey == "DOJI") {
            if (isLong) VwapMarketRegime.TREND_UP else VwapMarketRegime.TREND_DOWN
        } else {
            VwapMarketRegime.BALANCED_RANGE
        },
        reason = reason
    )
}

/** Per-family backtest summary for the 4 confirmed candlestick pattern groups. */
data class CandleFamilyBacktestStats(
    val label: String,
    val groupKey: String,
    val totalTrades: Int = 0,
    val wins: Int = 0,
    val winRatePct: Double = 0.0,
    val netR: Double = 0.0
)

/**
 * Pure Kotlin, zero-lookahead detector for the 4 classic confirmation setups enhanced with:
 * - **VWAP Band / Structural Zone proximity** (VWAP, ±1/2/3 SD, 10-bar swing extreme, or OR H/L)
 * - **RVOL confirmation** (skipped safely on zero-volume fixed-% assets like spot indices/FX)
 * - **Mandatory close-over-wick confirmation** (Doji Breakout & Hammer / Shooting Star)
 * - **Close-location quality gate** (Engulfing top/bottom 25%, Doji BO & Star top/bottom 30%)
 * - **ATR-buffered structure stops** with VWAP/2R/3R target framing
 */
object VwapCandlestickConfluenceEngine {

    private const val EPS = 1e-12
    private const val MIN_DOJI_BO_RVOL = 1.35
    private const val MIN_ENGULF_RVOL = 1.25
    private const val MIN_PIN_CONFIRM_RVOL = 1.15
    private const val MIN_STAR_RVOL = 1.15
    private const val DOJI_MAX_BODY_RATIO = 0.12
    private const val SWING_LOOKBACK = 12
    private const val VOL_LOOKBACK = 20

    fun scan(
        candles: List<Candle>,
        vwapSnapshot: MultiAssetVwapSnapshot,
        segment: MarketSegment? = null,
        symbol: String = "",
        mult1: Double = 1.0,
        mult2: Double = 2.0,
        mult3: Double = 3.0
    ): List<VwapConfirmedCandleSignal> {
        if (candles.size < 20) return emptyList()
        val atrSeries = TechnicalIndicators.atr(candles, 14)
        val tick = MultiAssetVwapBandsEngine.tickSizeFor(segment, symbol)
        val bands = vwapSnapshot.sessionBands
        val hasVolume = !vwapSnapshot.isPercentageFallback && candles.any { it.volume > 0.0 }
        val orHigh = vwapSnapshot.openingRangeHigh
        val orLow = vwapSnapshot.openingRangeLow

        val signals = mutableListOf<VwapConfirmedCandleSignal>()
        // Cooldown prevents noisy back-to-back overlapping signals on identical structure
        var lastEmitIdx = -3

        for (i in 15..candles.lastIndex) {
            if (i - lastEmitIdx < 2) continue
            val bar = candles[i]
            val prev = candles[i - 1]
            val barRange = bar.high - bar.low
            if (barRange <= EPS || !bar.close.isFinite() || bar.close <= 0.0) continue

            val avgRange = CandleQuality.averageRange(candles, endIndex = i, lookback = 14)
            if (avgRange <= EPS) continue
            val atr = atrSeries.getOrNull(i)?.takeIf { it.isFinite() && it > 0.0 } ?: avgRange
            val vwapPt = bands.getOrNull(i)
            val rvol = if (hasVolume) computeRvol(candles, i, VOL_LOOKBACK) else 1.0

            val metrics = CandleQuality.analyze(bar, avgRange)

            // 1. Morning Star / Evening Star (3-bar formation ending on bar i)
            if (i >= 17) {
                val first = candles[i - 2]
                val star = prev
                val starLow = minOf(first.low, star.low, bar.low)
                val starHigh = maxOf(first.high, star.high, bar.high)
                if (CandlestickGeometry.isMorningStar(first, star, bar) &&
                    CandlestickGeometry.hasPriorDownLeg(candles, i - 2, avgRange, starLow) &&
                    metrics.closeLocation >= 0.70 &&
                    (!hasVolume || rvol >= MIN_STAR_RVOL)
                ) {
                    val zone = matchZone(
                        priceLow = starLow,
                        priceHigh = starHigh,
                        isLong = true,
                        vwapPt = vwapPt,
                        candles = candles,
                        zoneIdx = i - 1,
                        atr = atr,
                        orHigh = orHigh,
                        orLow = orLow,
                        mult1 = mult1, mult2 = mult2, mult3 = mult3
                    )
                    if (zone != null) {
                        val sl = MultiAssetVwapBandsEngine.roundToTick(starLow - atr * 0.25, tick)
                        val built = buildSignal(
                            i = i, bar = bar, kind = VwapCandlePatternKind.MORNING_STAR,
                            sl = sl, vwapPt = vwapPt, tick = tick, rvol = rvol,
                            hasVolume = hasVolume, zone = zone, baseScore = 72,
                            detail = "3-bar Morning Star closed >50% into bar 1 at ${zone.label}"
                        )
                        if (built != null) {
                            signals.add(built); lastEmitIdx = i; continue
                        }
                    }
                }
                if (CandlestickGeometry.isEveningStar(first, star, bar) &&
                    CandlestickGeometry.hasPriorUpLeg(candles, i - 2, avgRange, starHigh) &&
                    metrics.closeLocation <= 0.30 &&
                    (!hasVolume || rvol >= MIN_STAR_RVOL)
                ) {
                    val zone = matchZone(
                        priceLow = starLow,
                        priceHigh = starHigh,
                        isLong = false,
                        vwapPt = vwapPt,
                        candles = candles,
                        zoneIdx = i - 1,
                        atr = atr,
                        orHigh = orHigh,
                        orLow = orLow,
                        mult1 = mult1, mult2 = mult2, mult3 = mult3
                    )
                    if (zone != null) {
                        val sl = MultiAssetVwapBandsEngine.roundToTick(starHigh + atr * 0.25, tick)
                        val built = buildSignal(
                            i = i, bar = bar, kind = VwapCandlePatternKind.EVENING_STAR,
                            sl = sl, vwapPt = vwapPt, tick = tick, rvol = rvol,
                            hasVolume = hasVolume, zone = zone, baseScore = 72,
                            detail = "3-bar Evening Star closed >50% into bar 1 at ${zone.label}"
                        )
                        if (built != null) {
                            signals.add(built); lastEmitIdx = i; continue
                        }
                    }
                }
            }

            // 2. Confirmed Hammer / Shooting Star (signal pin on i-1, close confirmation on i!)
            if (CandlestickGeometry.isLowerPin(prev) &&
                CandlestickGeometry.hasPriorDownLeg(candles, i - 1, avgRange, prev.low) &&
                InstitutionalCandleFilters.isBullish(bar) &&
                bar.close > prev.high &&
                metrics.closeLocation >= 0.65 &&
                (!hasVolume || rvol >= MIN_PIN_CONFIRM_RVOL)
            ) {
                val zone = matchZone(
                    priceLow = prev.low,
                    priceHigh = prev.high,
                    isLong = true,
                    vwapPt = vwapPt,
                    candles = candles,
                    zoneIdx = i - 1,
                    atr = atr,
                    orHigh = orHigh,
                    orLow = orLow,
                    mult1 = mult1, mult2 = mult2, mult3 = mult3
                )
                if (zone != null) {
                    val sl = MultiAssetVwapBandsEngine.roundToTick(min(prev.low, bar.low) - atr * 0.20, tick)
                    val built = buildSignal(
                        i = i, bar = bar, kind = VwapCandlePatternKind.HAMMER_CONFIRMED,
                        sl = sl, vwapPt = vwapPt, tick = tick, rvol = rvol,
                        hasVolume = hasVolume, zone = zone, baseScore = 68,
                        detail = "Hammer + bullish close confirmation above pin high at ${zone.label}"
                    )
                    if (built != null) {
                        signals.add(built); lastEmitIdx = i; continue
                    }
                }
            }

            if (CandlestickGeometry.isUpperPin(prev) &&
                CandlestickGeometry.hasPriorUpLeg(candles, i - 1, avgRange, prev.high) &&
                InstitutionalCandleFilters.isBearish(bar) &&
                bar.close < prev.low &&
                metrics.closeLocation <= 0.35 &&
                (!hasVolume || rvol >= MIN_PIN_CONFIRM_RVOL)
            ) {
                val zone = matchZone(
                    priceLow = prev.low,
                    priceHigh = prev.high,
                    isLong = false,
                    vwapPt = vwapPt,
                    candles = candles,
                    zoneIdx = i - 1,
                    atr = atr,
                    orHigh = orHigh,
                    orLow = orLow,
                    mult1 = mult1, mult2 = mult2, mult3 = mult3
                )
                if (zone != null) {
                    val sl = MultiAssetVwapBandsEngine.roundToTick(max(prev.high, bar.high) + atr * 0.20, tick)
                    val built = buildSignal(
                        i = i, bar = bar, kind = VwapCandlePatternKind.SHOOTING_STAR_CONFIRMED,
                        sl = sl, vwapPt = vwapPt, tick = tick, rvol = rvol,
                        hasVolume = hasVolume, zone = zone, baseScore = 68,
                        detail = "Shooting Star + bearish close confirmation below pin low at ${zone.label}"
                    )
                    if (built != null) {
                        signals.add(built); lastEmitIdx = i; continue
                    }
                }
            }

            // 3. High-Accuracy Bullish / Bearish Engulfing (top/bottom 25% close + RVOL + VWAP/Zone)
            if (CandlestickGeometry.isBullishEngulfing(prev, bar) &&
                CandlestickGeometry.hasPriorDownLeg(candles, i - 1, avgRange, min(prev.low, bar.low)) &&
                metrics.closeLocation >= 0.75 &&
                (!hasVolume || rvol >= MIN_ENGULF_RVOL)
            ) {
                val pairLow = min(prev.low, bar.low)
                val pairHigh = max(prev.high, bar.high)
                val zone = matchZone(
                    priceLow = pairLow,
                    priceHigh = pairHigh,
                    isLong = true,
                    vwapPt = vwapPt,
                    candles = candles,
                    zoneIdx = i - 1,
                    atr = atr,
                    orHigh = orHigh,
                    orLow = orLow,
                    mult1 = mult1, mult2 = mult2, mult3 = mult3
                )
                if (zone != null) {
                    val sl = MultiAssetVwapBandsEngine.roundToTick(pairLow - atr * 0.22, tick)
                    val built = buildSignal(
                        i = i, bar = bar, kind = VwapCandlePatternKind.BULLISH_ENGULFING,
                        sl = sl, vwapPt = vwapPt, tick = tick, rvol = rvol,
                        hasVolume = hasVolume, zone = zone, baseScore = 70,
                        detail = "Bullish Engulfing (close top 25%) confirmed at ${zone.label}"
                    )
                    if (built != null) {
                        signals.add(built); lastEmitIdx = i; continue
                    }
                }
            }

            if (CandlestickGeometry.isBearishEngulfing(prev, bar) &&
                CandlestickGeometry.hasPriorUpLeg(candles, i - 1, avgRange, max(prev.high, bar.high)) &&
                metrics.closeLocation <= 0.25 &&
                (!hasVolume || rvol >= MIN_ENGULF_RVOL)
            ) {
                val pairLow = min(prev.low, bar.low)
                val pairHigh = max(prev.high, bar.high)
                val zone = matchZone(
                    priceLow = pairLow,
                    priceHigh = pairHigh,
                    isLong = false,
                    vwapPt = vwapPt,
                    candles = candles,
                    zoneIdx = i - 1,
                    atr = atr,
                    orHigh = orHigh,
                    orLow = orLow,
                    mult1 = mult1, mult2 = mult2, mult3 = mult3
                )
                if (zone != null) {
                    val sl = MultiAssetVwapBandsEngine.roundToTick(pairHigh + atr * 0.22, tick)
                    val built = buildSignal(
                        i = i, bar = bar, kind = VwapCandlePatternKind.BEARISH_ENGULFING,
                        sl = sl, vwapPt = vwapPt, tick = tick, rvol = rvol,
                        hasVolume = hasVolume, zone = zone, baseScore = 70,
                        detail = "Bearish Engulfing (close bottom 25%) confirmed at ${zone.label}"
                    )
                    if (built != null) {
                        signals.add(built); lastEmitIdx = i; continue
                    }
                }
            }

            // 4. Doji Breakout + RVOL + VWAP/Zone (Doji on i-1, strong close beyond range on i!)
            val prevMetrics = CandleQuality.analyze(prev, avgRange)
            val isDoji = prevMetrics.range > EPS &&
                prevMetrics.bodyRatio <= DOJI_MAX_BODY_RATIO &&
                prevMetrics.range >= avgRange * CandlestickGeometry.DOJI_MIN_RELATIVE_RANGE

            if (isDoji && (!hasVolume || rvol >= MIN_DOJI_BO_RVOL)) {
                val brokeUp = InstitutionalCandleFilters.isBullish(bar) &&
                    bar.close > prev.high &&
                    metrics.bodyRatio >= 0.50 &&
                    metrics.closeLocation >= 0.70
                val brokeDown = InstitutionalCandleFilters.isBearish(bar) &&
                    bar.close < prev.low &&
                    metrics.bodyRatio >= 0.50 &&
                    metrics.closeLocation <= 0.30

                if (brokeUp || brokeDown) {
                    val isLong = brokeUp
                    val zone = matchZone(
                        priceLow = prev.low,
                        priceHigh = prev.high,
                        isLong = isLong,
                        vwapPt = vwapPt,
                        candles = candles,
                        zoneIdx = i - 1,
                        atr = atr,
                        orHigh = orHigh,
                        orLow = orLow,
                        mult1 = mult1, mult2 = mult2, mult3 = mult3
                    )
                    // Require VWAP directional confluence unless rejecting an outer ±2/±3 SD band
                    val vwapOk = vwapPt == null || (if (isLong) {
                        bar.close >= vwapPt.vwap || prev.low <= vwapPt.lower(mult2)
                    } else {
                        bar.close <= vwapPt.vwap || prev.high >= vwapPt.upper(mult2)
                    })

                    if (zone != null && vwapOk) {
                        val sl = MultiAssetVwapBandsEngine.roundToTick(
                            if (isLong) prev.low - atr * 0.20 else prev.high + atr * 0.20,
                            tick
                        )
                        val built = buildSignal(
                            i = i, bar = bar,
                            kind = if (isLong) VwapCandlePatternKind.DOJI_BREAKOUT_LONG else VwapCandlePatternKind.DOJI_BREAKOUT_SHORT,
                            sl = sl, vwapPt = vwapPt, tick = tick, rvol = rvol,
                            hasVolume = hasVolume, zone = zone, baseScore = 66,
                            detail = "Doji Breakout close beyond range (${if (isLong) "above high" else "below low"}) at ${zone.label}"
                        )
                        if (built != null) {
                            signals.add(built); lastEmitIdx = i
                        }
                    }
                }
            }
        }

        return signals
    }

    /** Evaluates per-family backtest breakdown across the 4 confirmed candlestick pattern groups. */
    fun computeFamilyBreakdown(
        candles: List<Candle>,
        signals: List<VwapConfirmedCandleSignal>
    ): List<CandleFamilyBacktestStats> {
        if (candles.isEmpty() || signals.isEmpty()) return emptyList()
        val families = listOf(
            "DOJI" to "Doji BO",
            "PIN" to "Pin Confirm",
            "ENGULF" to "Engulfing",
            "STAR" to "M/E Star"
        )
        return families.mapNotNull { (key, label) ->
            val sub = signals.filter { it.kind.groupKey == key }
            if (sub.isEmpty()) return@mapNotNull null
            val rep = VwapBacktestEngine.evaluate(candles, sub.map { it.toBacktestMarker() })
            CandleFamilyBacktestStats(
                label = label,
                groupKey = key,
                totalTrades = rep.totalTrades,
                wins = rep.wins,
                winRatePct = rep.winRatePct,
                netR = rep.netR
            )
        }
    }

    private data class ZoneMatch(val label: String, val bonusScore: Int)

    private fun matchZone(
        priceLow: Double,
        priceHigh: Double,
        isLong: Boolean,
        vwapPt: VwapPoint?,
        candles: List<Candle>,
        zoneIdx: Int,
        atr: Double,
        orHigh: Double?,
        orLow: Double?,
        mult1: Double,
        mult2: Double,
        mult3: Double
    ): ZoneMatch? {
        val tol = max(atr * 0.45, priceLow * 0.0008)
        fun touches(level: Double): Boolean = level >= priceLow - tol && level <= priceHigh + tol

        // Priority 1: Outer VWAP SD bands (±2 SD / ±3 SD) give highest conviction
        if (vwapPt != null && vwapPt.stdDev > 0.0) {
            if (isLong) {
                if (touches(vwapPt.lower(mult3))) return ZoneMatch("-${fmt1(mult3)}SD", 18)
                if (touches(vwapPt.lower(mult2))) return ZoneMatch("-${fmt1(mult2)}SD", 16)
                if (touches(vwapPt.lower(mult1))) return ZoneMatch("-${fmt1(mult1)}SD", 10)
                if (touches(vwapPt.vwap)) return ZoneMatch("VWAP", 12)
                if (touches(vwapPt.upper(mult1))) return ZoneMatch("+${fmt1(mult1)}SD", 10)
            } else {
                if (touches(vwapPt.upper(mult3))) return ZoneMatch("+${fmt1(mult3)}SD", 18)
                if (touches(vwapPt.upper(mult2))) return ZoneMatch("+${fmt1(mult2)}SD", 16)
                if (touches(vwapPt.upper(mult1))) return ZoneMatch("+${fmt1(mult1)}SD", 10)
                if (touches(vwapPt.vwap)) return ZoneMatch("VWAP", 12)
                if (touches(vwapPt.lower(mult1))) return ZoneMatch("-${fmt1(mult1)}SD", 10)
            }
        }

        // Priority 2: Opening Range boundary
        if (orLow != null && isLong && touches(orLow)) return ZoneMatch("OR LOW", 12)
        if (orHigh != null && !isLong && touches(orHigh)) return ZoneMatch("OR HIGH", 12)

        // Priority 3: Prior swing high/low liquidity zone
        val from = (zoneIdx - SWING_LOOKBACK).coerceAtLeast(0)
        val to = (zoneIdx - 1).coerceAtLeast(from)
        if (to > from) {
            val lookbackBars = candles.subList(from, to + 1)
            val swingLow = lookbackBars.minOf { it.low }
            val swingHigh = lookbackBars.maxOf { it.high }
            if (isLong && touches(swingLow)) return ZoneMatch("SWING LOW", 9)
            if (!isLong && touches(swingHigh)) return ZoneMatch("SWING HIGH", 9)
        }
        return null
    }

    private fun buildSignal(
        i: Int,
        bar: Candle,
        kind: VwapCandlePatternKind,
        sl: Double,
        vwapPt: VwapPoint?,
        tick: Double,
        rvol: Double,
        hasVolume: Boolean,
        zone: ZoneMatch,
        baseScore: Int,
        detail: String
    ): VwapConfirmedCandleSignal? {
        val entry = MultiAssetVwapBandsEngine.roundToTick(bar.close, tick)
        val isLong = kind.isLong
        val risk = if (isLong) entry - sl else sl - entry
        if (!risk.isFinite() || risk <= tick * 0.5) return null

        val rawT1 = if (isLong) entry + risk * 2.0 else entry - risk * 2.0
        val rawT2 = if (isLong) entry + risk * 3.0 else entry - risk * 3.0

        // Prefer VWAP mean-reversion magnet as T1 only if it still gives >= 1.25R
        val vwapT1 = vwapPt?.vwap?.takeIf { v ->
            val reward = if (isLong) v - entry else entry - v
            reward >= risk * 1.25 && reward <= risk * 3.0
        }
        val t1 = MultiAssetVwapBandsEngine.roundToTick(vwapT1 ?: rawT1, tick)
        val t2 = MultiAssetVwapBandsEngine.roundToTick(rawT2, tick)
        val rr1 = abs(t1 - entry) / risk

        val rvolBonus = when {
            !hasVolume -> 0
            rvol >= 2.0 -> 12
            rvol >= 1.5 -> 8
            rvol >= 1.25 -> 4
            else -> 0
        }
        val score = (baseScore + zone.bonusScore + rvolBonus).coerceIn(50, 96)
        val tags = buildList {
            add(zone.label)
            if (hasVolume) add("RVOL ${String.format(java.util.Locale.US, "%.1fx", rvol)}")
            if (vwapPt != null) add("VWAP CONF")
        }

        return VwapConfirmedCandleSignal(
            index = i,
            timestampMillis = bar.timestamp.toEpochMilli(),
            kind = kind,
            price = entry,
            stopLoss = sl,
            target1 = t1,
            target2 = t2,
            rrToT1 = rr1,
            confidenceScore = score,
            rvol = rvol,
            vwapZoneLabel = zone.label,
            confluenceTags = tags,
            reason = "$detail (${tags.joinToString(" · ")})"
        )
    }

    internal fun computeRvol(candles: List<Candle>, index: Int, lookback: Int = VOL_LOOKBACK): Double {
        val from = (index - lookback).coerceAtLeast(0)
        if (from >= index) return 1.0
        val avgVol = candles.subList(from, index).map { it.volume.coerceAtLeast(0.0) }.average()
        if (!avgVol.isFinite() || avgVol <= EPS) return 1.0
        return (candles[index].volume.coerceAtLeast(0.0) / avgVol).coerceIn(0.0, 10.0)
    }

    private fun fmt1(v: Double): String = String.format(java.util.Locale.US, "%.1f", v)
}
