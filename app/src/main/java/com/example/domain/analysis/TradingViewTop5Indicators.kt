package com.example.domain.analysis

import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/**
 * Shared target-hit record used by HalfTrend Long/Short Engine and Trend Target Ribbon.
 */
data class IndicatorTargetHit(
    val targetNumber: Int, // 1, 2, or 3
    val price: Double,
    val hitIndex: Int? // null while pending
)

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 5. HalfTrend Long/Short Signal Engine (BigBeluga style)
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class HalfTrendSignal(
    val index: Int,
    val isLong: Boolean,
    val entryPrice: Double,
    val stopLoss: Double,
    val targets: List<IndicatorTargetHit> // always 3 targets: T1 (1R), T2 (2R), T3 (3R)
)

data class HalfTrendSnapshot(
    val line: List<Double?> = emptyList(),
    val isBullish: List<Boolean> = emptyList(),
    val signals: List<HalfTrendSignal> = emptyList()
) {
    val hasData: Boolean get() = line.any { it != null }
    val latestSignal: HalfTrendSignal? get() = signals.lastOrNull()
}

object HalfTrendSignalEngine {
    fun compute(
        candles: List<Candle>,
        amplitude: Int = 2,
        atrMultiplier: Double = 1.5
    ): HalfTrendSnapshot {
        val n = candles.size
        if (n < 10) return HalfTrendSnapshot()

        val amp = amplitude.coerceIn(1, 10)
        val atrSeries = TechnicalIndicators.atr(candles, min(14, max(5, n / 4)))
        val htLine = arrayOfNulls<Double>(n)
        val bullState = BooleanArray(n)
        val rawSignals = mutableListOf<HalfTrendSignal>()

        var trend = 0 // 0 = up, 1 = down
        var nextTrend = 0
        var maxLowPrice = candles[0].low
        var minHighPrice = candles[0].high
        var up = candles[0].low
        var down = candles[0].high

        for (i in 0 until n) {
            val start = max(0, i - amp + 1)
            var highPrice = Double.NEGATIVE_INFINITY
            var lowPrice = Double.POSITIVE_INFINITY
            var highMaSum = 0.0
            var lowMaSum = 0.0
            val count = (i - start + 1).coerceAtLeast(1)
            for (j in start..i) {
                highPrice = max(highPrice, candles[j].high)
                lowPrice = min(lowPrice, candles[j].low)
                highMaSum += candles[j].high
                lowMaSum += candles[j].low
            }
            val highMa = highMaSum / count
            val lowMa = lowMaSum / count

            val prevLow = if (i > 0) candles[i - 1].low else candles[i].low
            val prevHigh = if (i > 0) candles[i - 1].high else candles[i].high

            if (nextTrend == 1) {
                maxLowPrice = max(lowPrice, maxLowPrice)
                if (highMa < maxLowPrice && candles[i].close < prevLow) {
                    trend = 1
                    nextTrend = 0
                    minHighPrice = highPrice
                }
            } else {
                minHighPrice = min(highPrice, minHighPrice)
                if (lowMa > minHighPrice && candles[i].close > prevHigh) {
                    trend = 0
                    nextTrend = 1
                    maxLowPrice = lowPrice
                }
            }

            if (trend == 0) {
                if (i > 0 && !bullState[i - 1]) {
                    up = down
                    val entry = candles[i].close
                    val atr = atrSeries[i] ?: max((candles[i].high - candles[i].low), entry * 0.004)
                    val risk = max(atr * atrMultiplier, entry * 0.0015)
                    val sl = entry - risk
                    rawSignals += HalfTrendSignal(
                        index = i,
                        isLong = true,
                        entryPrice = entry,
                        stopLoss = sl,
                        targets = listOf(
                            IndicatorTargetHit(1, entry + risk * 1.0, null),
                            IndicatorTargetHit(2, entry + risk * 2.0, null),
                            IndicatorTargetHit(3, entry + risk * 3.0, null)
                        )
                    )
                } else {
                    up = if (i == 0) maxLowPrice else max(maxLowPrice, up)
                }
                htLine[i] = up
                bullState[i] = true
            } else {
                if (i > 0 && bullState[i - 1]) {
                    down = up
                    val entry = candles[i].close
                    val atr = atrSeries[i] ?: max((candles[i].high - candles[i].low), entry * 0.004)
                    val risk = max(atr * atrMultiplier, entry * 0.0015)
                    val sl = entry + risk
                    rawSignals += HalfTrendSignal(
                        index = i,
                        isLong = false,
                        entryPrice = entry,
                        stopLoss = sl,
                        targets = listOf(
                            IndicatorTargetHit(1, entry - risk * 1.0, null),
                            IndicatorTargetHit(2, entry - risk * 2.0, null),
                            IndicatorTargetHit(3, entry - risk * 3.0, null)
                        )
                    )
                } else {
                    down = if (i == 0) minHighPrice else min(minHighPrice, down)
                }
                htLine[i] = down
                bullState[i] = false
            }
        }

        val resolvedSignals = resolveTargetHits(candles, rawSignals)
        return HalfTrendSnapshot(
            line = htLine.toList(),
            isBullish = bullState.toList(),
            signals = resolvedSignals
        )
    }

    private fun resolveTargetHits(
        candles: List<Candle>,
        signals: List<HalfTrendSignal>
    ): List<HalfTrendSignal> = signals.mapIndexed { sIdx, sig ->
        val endIdx = signals.getOrNull(sIdx + 1)?.index ?: candles.size
        val updatedTargets = sig.targets.map { t ->
            var hit: Int? = null
            for (bar in (sig.index + 1) until min(endIdx, candles.size)) {
                val c = candles[bar]
                // Stop out cancels further targets
                if (sig.isLong && c.low <= sig.stopLoss) break
                if (!sig.isLong && c.high >= sig.stopLoss) break
                if (sig.isLong && c.high >= t.price) {
                    hit = bar
                    break
                }
                if (!sig.isLong && c.low <= t.price) {
                    hit = bar
                    break
                }
            }
            t.copy(hitIndex = hit)
        }
        sig.copy(targets = updatedTargets)
    }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 4. Luxy UT God Mode (orenluxy style — UT Bot + Choppy Filter + Confidence Score)
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class LuxyUtSignal(
    val index: Int,
    val isLong: Boolean,
    val price: Double,
    val stopLevel: Double,
    val confidenceScore: Int, // 0..100
    val isFilteredChop: Boolean,
    val chopIndex: Double
)

data class LuxyUtSnapshot(
    val trailLine: List<Double?> = emptyList(),
    val isBullish: List<Boolean> = emptyList(),
    val signals: List<LuxyUtSignal> = emptyList(),
    val latestChopIndex: Double = 50.0
) {
    val hasData: Boolean get() = trailLine.any { it != null }
    val actionableSignals: List<LuxyUtSignal> get() = signals.filterNot { it.isFilteredChop }
    val latestSignal: LuxyUtSignal? get() = actionableSignals.lastOrNull() ?: signals.lastOrNull()
}

object LuxyUtGodModeEngine {
    fun compute(
        candles: List<Candle>,
        keyValue: Double = 2.0,
        atrPeriod: Int = 10,
        chopThreshold: Double = 58.0
    ): LuxyUtSnapshot {
        val n = candles.size
        if (n < 15) return LuxyUtSnapshot()

        val closes = candles.map { it.close }
        val atrSeries = TechnicalIndicators.atr(candles, atrPeriod)
        val ema21 = TechnicalIndicators.ema(closes, 21)
        val ema50 = TechnicalIndicators.ema(closes, 50)
        val rsi14 = TechnicalIndicators.rsi(closes, 14)
        val volMa = volumeSma(candles, 20)
        val chopSeries = choppinessIndex(candles, 14)

        val trail = arrayOfNulls<Double>(n)
        val bullState = BooleanArray(n)
        val signals = mutableListOf<LuxyUtSignal>()

        for (i in 0 until n) {
            val src = candles[i].close
            val atr = atrSeries[i] ?: max(candles[i].high - candles[i].low, src * 0.003)
            val nLoss = keyValue * atr
            val prevStop = if (i > 0) trail[i - 1] ?: (src - nLoss) else (src - nLoss)
            val prevSrc = if (i > 0) candles[i - 1].close else src

            val stop = when {
                src > prevStop && prevSrc > prevStop -> max(prevStop, src - nLoss)
                src < prevStop && prevSrc < prevStop -> min(prevStop, src + nLoss)
                src > prevStop -> src - nLoss
                else -> src + nLoss
            }
            trail[i] = stop
            val bull = src > stop
            bullState[i] = bull

            if (i > 0 && bull != bullState[i - 1]) {
                val chop = chopSeries[i] ?: 50.0
                val isChop = chop > chopThreshold
                val e21 = ema21[i] ?: src
                val e50 = ema50[i] ?: e21
                val rsi = rsi14[i] ?: 50.0
                val rvol = volMa[i]?.takeIf { it > 0.0 }?.let { candles[i].volume / it } ?: 1.0
                val range = max(candles[i].high - candles[i].low, 1e-9)
                val closeStrength = if (bull) (src - candles[i].low) / range else (candles[i].high - src) / range

                var score = 35
                if ((bull && src > e21) || (!bull && src < e21)) score += 12
                if ((bull && e21 >= e50) || (!bull && e21 <= e50)) score += 13
                if (chop < 45.0) score += 15 else if (chop < chopThreshold) score += 8 else score -= 18
                if ((bull && rsi in 48.0..70.0) || (!bull && rsi in 30.0..52.0)) score += 10
                if (rvol >= 1.25) score += 8
                if (closeStrength >= 0.68) score += 7

                signals += LuxyUtSignal(
                    index = i,
                    isLong = bull,
                    price = src,
                    stopLevel = stop,
                    confidenceScore = score.coerceIn(10, 99),
                    isFilteredChop = isChop,
                    chopIndex = chop
                )
            }
        }

        return LuxyUtSnapshot(
            trailLine = trail.toList(),
            isBullish = bullState.toList(),
            signals = signals,
            latestChopIndex = chopSeries.lastOrNull() ?: 50.0
        )
    }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 3. Trend Target Ribbon (BOSWaves style — 5-EMA ribbon + targets with ✓ checkmarks)
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class TrendRibbonSignal(
    val index: Int,
    val isLong: Boolean,
    val entryPrice: Double,
    val stopLoss: Double,
    val targets: List<IndicatorTargetHit>
)

data class TrendTargetRibbonSnapshot(
    val ema8: List<Double?> = emptyList(),
    val ema13: List<Double?> = emptyList(),
    val ema21: List<Double?> = emptyList(),
    val ema34: List<Double?> = emptyList(),
    val ema55: List<Double?> = emptyList(),
    val ribbonTrend: List<Int> = emptyList(), // 1 = bull, -1 = bear, 0 = neutral
    val signals: List<TrendRibbonSignal> = emptyList()
) {
    val hasData: Boolean get() = ema8.any { it != null } && ema34.any { it != null }
    val latestSignal: TrendRibbonSignal? get() = signals.lastOrNull()
}

object TrendTargetRibbonEngine {
    fun compute(candles: List<Candle>): TrendTargetRibbonSnapshot {
        val n = candles.size
        if (n < 20) return TrendTargetRibbonSnapshot()

        val closes = candles.map { it.close }
        val e8 = TechnicalIndicators.ema(closes, 8)
        val e13 = TechnicalIndicators.ema(closes, 13)
        val e21 = TechnicalIndicators.ema(closes, 21)
        val e34 = TechnicalIndicators.ema(closes, 34)
        val e55 = TechnicalIndicators.ema(closes, 55)
        val atr14 = TechnicalIndicators.atr(candles, 14)

        val trend = IntArray(n)
        val rawSignals = mutableListOf<TrendRibbonSignal>()

        for (i in 0 until n) {
            val fast = e8[i]
            val mid = e21[i]
            val slow = e34[i] ?: e21[i]
            val cur = when {
                fast != null && mid != null && slow != null && fast > mid && mid > slow -> 1
                fast != null && mid != null && slow != null && fast < mid && mid < slow -> -1
                else -> 0
            }
            trend[i] = cur

            val prev = if (i > 0) trend[i - 1] else 0
            if (cur != 0 && cur != prev && i >= 12) {
                val entry = candles[i].close
                val atr = atr14[i] ?: max(candles[i].high - candles[i].low, entry * 0.004)
                val isLong = cur == 1
                val swingStart = max(0, i - 5)
                val sl = if (isLong) {
                    val swingLow = (swingStart..i).minOf { candles[it].low }
                    min(swingLow - atr * 0.25, entry - atr * 0.9)
                } else {
                    val swingHigh = (swingStart..i).maxOf { candles[it].high }
                    max(swingHigh + atr * 0.25, entry + atr * 0.9)
                }
                val risk = max(abs(entry - sl), entry * 0.0015)
                val sign = if (isLong) 1.0 else -1.0
                rawSignals += TrendRibbonSignal(
                    index = i,
                    isLong = isLong,
                    entryPrice = entry,
                    stopLoss = sl,
                    targets = listOf(
                        IndicatorTargetHit(1, entry + sign * risk * 1.0, null),
                        IndicatorTargetHit(2, entry + sign * risk * 2.0, null),
                        IndicatorTargetHit(3, entry + sign * risk * 3.0, null)
                    )
                )
            }
        }

        val resolved = rawSignals.mapIndexed { sIdx, sig ->
            val endIdx = rawSignals.getOrNull(sIdx + 1)?.index ?: candles.size
            val updated = sig.targets.map { t ->
                var hit: Int? = null
                for (bar in (sig.index + 1) until min(endIdx, candles.size)) {
                    val c = candles[bar]
                    if (sig.isLong && c.low <= sig.stopLoss) break
                    if (!sig.isLong && c.high >= sig.stopLoss) break
                    if (sig.isLong && c.high >= t.price) {
                        hit = bar
                        break
                    }
                    if (!sig.isLong && c.low <= t.price) {
                        hit = bar
                        break
                    }
                }
                t.copy(hitIndex = hit)
            }
            sig.copy(targets = updated)
        }

        return TrendTargetRibbonSnapshot(
            ema8 = e8,
            ema13 = e13,
            ema21 = e21,
            ema34 = e34,
            ema55 = e55,
            ribbonTrend = trend.toList(),
            signals = resolved
        )
    }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 2. Self-Aware Trend System (WillyAlgoTrader style — Adaptive SuperTrend + 0..100 Score)
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class SelfAwareTrendSignal(
    val index: Int,
    val isLong: Boolean,
    val price: Double,
    val stopLevel: Double,
    val cleanlinessScore: Int, // 0..100
    val efficiencyRatio: Double,
    val adaptiveMultiplier: Double
)

data class SelfAwareTrendSnapshot(
    val trailLine: List<Double?> = emptyList(),
    val isBullish: List<Boolean> = emptyList(),
    val efficiencyRatios: List<Double> = emptyList(),
    val signals: List<SelfAwareTrendSignal> = emptyList()
) {
    val hasData: Boolean get() = trailLine.any { it != null }
    val latestSignal: SelfAwareTrendSignal? get() = signals.lastOrNull()
    val latestEfficiency: Double get() = efficiencyRatios.lastOrNull() ?: 0.5
}

object SelfAwareTrendEngine {
    fun compute(
        candles: List<Candle>,
        erPeriod: Int = 10,
        atrPeriod: Int = 14
    ): SelfAwareTrendSnapshot {
        val n = candles.size
        if (n < 16) return SelfAwareTrendSnapshot()

        val closes = candles.map { it.close }
        val atrSeries = TechnicalIndicators.atr(candles, atrPeriod)
        val erSeries = efficiencyRatioSeries(closes, erPeriod)
        val volMa = volumeSma(candles, 20)

        val upperBand = DoubleArray(n)
        val lowerBand = DoubleArray(n)
        val trail = arrayOfNulls<Double>(n)
        val isBull = BooleanArray(n)
        val signals = mutableListOf<SelfAwareTrendSignal>()

        for (i in 0 until n) {
            val c = candles[i]
            val hl2 = (c.high + c.low) * 0.5
            val er = erSeries[i].coerceIn(0.0, 1.0)
            // High ER (clean trend) tightens stop to 1.8x ATR; choppy ER widens to 3.8x ATR.
            val mult = 3.8 - er * 2.0
            val atr = atrSeries[i] ?: max(c.high - c.low, c.close * 0.004)
            val basicUpper = hl2 + mult * atr
            val basicLower = hl2 - mult * atr

            if (i == 0) {
                upperBand[i] = basicUpper
                lowerBand[i] = basicLower
                isBull[i] = true
                trail[i] = lowerBand[i]
            } else {
                val prevClose = candles[i - 1].close
                upperBand[i] = if (basicUpper < upperBand[i - 1] || prevClose > upperBand[i - 1]) {
                    basicUpper
                } else upperBand[i - 1]
                lowerBand[i] = if (basicLower > lowerBand[i - 1] || prevClose < lowerBand[i - 1]) {
                    basicLower
                } else lowerBand[i - 1]

                val prevBull = isBull[i - 1]
                val bull = when {
                    prevBull && c.close < lowerBand[i] -> false
                    !prevBull && c.close > upperBand[i] -> true
                    else -> prevBull
                }
                isBull[i] = bull
                trail[i] = if (bull) lowerBand[i] else upperBand[i]

                if (bull != prevBull) {
                    val rvol = volMa[i]?.takeIf { it > 0.0 }?.let { c.volume / it } ?: 1.0
                    val range = max(c.high - c.low, 1e-9)
                    val closePos = if (bull) (c.close - c.low) / range else (c.high - c.close) / range
                    // Trend persistence: count last 5 bars agreeing with direction
                    var aligned = 0
                    val look = max(0, i - 4)
                    for (k in look..i) {
                        if (bull && candles[k].close >= candles[k].open) aligned++
                        if (!bull && candles[k].close <= candles[k].open) aligned++
                    }
                    val rawScore = (er * 48.0) +
                        (closePos * 20.0) +
                        ((aligned / 5.0) * 18.0) +
                        (if (rvol >= 1.3) 14.0 else if (rvol >= 1.0) 8.0 else 3.0)
                    signals += SelfAwareTrendSignal(
                        index = i,
                        isLong = bull,
                        price = c.close,
                        stopLevel = trail[i] ?: c.close,
                        cleanlinessScore = rawScore.toInt().coerceIn(15, 99),
                        efficiencyRatio = er,
                        adaptiveMultiplier = mult
                    )
                }
            }
        }

        return SelfAwareTrendSnapshot(
            trailLine = trail.toList(),
            isBullish = isBull.toList(),
            efficiencyRatios = erSeries,
            signals = signals
        )
    }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 1. Precision Sniper (WillyAlgoTrader style — Multi-Evidence Confluence Graded A+ / A / B)
// ──────────────────────────────────────────────────────────────────────────────────────────────

enum class SniperGrade(val label: String, val minScore: Int) {
    A_PLUS("A+", 82),
    A("A", 70),
    B("B", 58)
}

data class PrecisionSniperSignal(
    val index: Int,
    val isLong: Boolean,
    val grade: SniperGrade,
    val score: Int,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val rr: Double,
    val evidenceSummary: String
)

data class PrecisionSniperSnapshot(
    val signals: List<PrecisionSniperSignal> = emptyList(),
    val hiddenWeakCount: Int = 0
) {
    val hasData: Boolean get() = signals.isNotEmpty()
    val latestSignal: PrecisionSniperSignal? get() = signals.lastOrNull()
}

object PrecisionSniperEngine {
    fun compute(candles: List<Candle>): PrecisionSniperSnapshot {
        val n = candles.size
        if (n < 30) return PrecisionSniperSnapshot()

        val closes = candles.map { it.close }
        val e9 = TechnicalIndicators.ema(closes, 9)
        val e21 = TechnicalIndicators.ema(closes, 21)
        val e50 = TechnicalIndicators.ema(closes, 50)
        val rsi14 = TechnicalIndicators.rsi(closes, 14)
        val atr14 = TechnicalIndicators.atr(candles, 14)
        val chop14 = choppinessIndex(candles, 14)
        val er10 = efficiencyRatioSeries(closes, 10)
        val volMa = volumeSma(candles, 20)
        val hasVol = candles.any { it.volume > 0.0 }

        val signals = mutableListOf<PrecisionSniperSignal>()
        var hiddenWeak = 0
        var lastSignalBar = -10

        for (i in 22 until n) {
            if (i - lastSignalBar < 4) continue
            val c = candles[i]
            val prev = candles[i - 1]
            val ema9 = e9[i] ?: continue
            val ema21 = e21[i] ?: continue
            val ema50 = e50[i] ?: ema21
            val rsi = rsi14[i] ?: continue
            val prevRsi = rsi14[i - 1] ?: rsi
            val atr = atr14[i] ?: max(c.high - c.low, c.close * 0.004)
            val chop = chop14[i] ?: 55.0
            val er = er10[i]
            val rvol = volMa[i]?.takeIf { it > 0.0 }?.let { c.volume / it } ?: 1.0

            val range = max(c.high - c.low, 1e-9)
            val isBullTrigger = c.close > c.open &&
                c.close > prev.high &&
                ema9 > ema21 &&
                prev.low <= ema21 * 1.004
            val isBearTrigger = c.close < c.open &&
                c.close < prev.low &&
                ema9 < ema21 &&
                prev.high >= ema21 * 0.996

            if (!isBullTrigger && !isBearTrigger) continue
            val isLong = isBullTrigger

            val tags = mutableListOf<String>()
            var score = 0

            // 1. Trend stack alignment (up to 24)
            val htfAligned = if (isLong) ema21 >= ema50 else ema21 <= ema50
            if (htfAligned) {
                score += 24
                tags += "EMA"
            } else {
                score += 10
            }

            // 2. Non-choppy / Clean Trend gate (up to 22)
            if (chop < 48.0 && er >= 0.35) {
                score += 22
                tags += "CLEAN"
            } else if (chop < 58.0) {
                score += 12
            }

            // 3. Momentum RSI confirmation (up to 18)
            val momOk = if (isLong) rsi in 48.0..68.0 && rsi >= prevRsi else rsi in 32.0..52.0 && rsi <= prevRsi
            if (momOk) {
                score += 18
                tags += "MOM"
            } else {
                score += 6
            }

            // 4. Close quality (up to 18)
            val closeLoc = if (isLong) (c.close - c.low) / range else (c.high - c.close) / range
            if (closeLoc >= 0.72) {
                score += 18
                tags += "CLOSE"
            } else if (closeLoc >= 0.55) {
                score += 9
            }

            // 5. Volume / RVOL confirmation (up to 18; neutral credit when asset has no volume feed)
            if (!hasVol) {
                score += 10
            } else if (rvol >= 1.35) {
                score += 18
                tags += "RVOL"
            } else if (rvol >= 1.05) {
                score += 10
            }

            val grade = when {
                score >= SniperGrade.A_PLUS.minScore -> SniperGrade.A_PLUS
                score >= SniperGrade.A.minScore -> SniperGrade.A
                score >= SniperGrade.B.minScore -> SniperGrade.B
                else -> {
                    hiddenWeak++
                    continue // Strictly hide weaker (< B) setups
                }
            }

            val sign = if (isLong) 1.0 else -1.0
            val sl = if (isLong) min(c.low, prev.low) - atr * 0.2 else max(c.high, prev.high) + atr * 0.2
            val risk = max(abs(c.close - sl), c.close * 0.0015)
            val t1 = c.close + sign * risk * 1.8
            val t2 = c.close + sign * risk * 3.0

            signals += PrecisionSniperSignal(
                index = i,
                isLong = isLong,
                grade = grade,
                score = score.coerceIn(58, 99),
                entryPrice = c.close,
                stopLoss = sl,
                target1 = t1,
                target2 = t2,
                rr = abs(t1 - c.close) / risk,
                evidenceSummary = tags.joinToString(" · ")
            )
            lastSignalBar = i
        }

        return PrecisionSniperSnapshot(signals = signals, hiddenWeakCount = hiddenWeak)
    }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// Combined snapshot for ChartAnalysis
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class TradingViewTop5Snapshot(
    val halfTrend: HalfTrendSnapshot = HalfTrendSnapshot(),
    val luxyUt: LuxyUtSnapshot = LuxyUtSnapshot(),
    val trendRibbon: TrendTargetRibbonSnapshot = TrendTargetRibbonSnapshot(),
    val selfAwareTrend: SelfAwareTrendSnapshot = SelfAwareTrendSnapshot(),
    val precisionSniper: PrecisionSniperSnapshot = PrecisionSniperSnapshot()
)

// ──────────────────────────────────────────────────────────────────────────────────────────────
// Shared pure math helpers
// ──────────────────────────────────────────────────────────────────────────────────────────────

private fun volumeSma(candles: List<Candle>, period: Int): List<Double?> {
    val out = arrayOfNulls<Double>(candles.size)
    var sum = 0.0
    for (i in candles.indices) {
        sum += candles[i].volume
        if (i >= period) sum -= candles[i - period].volume
        if (i >= period - 1) out[i] = sum / period
    }
    return out.toList()
}

private fun efficiencyRatioSeries(closes: List<Double>, period: Int): List<Double> {
    val out = MutableList(closes.size) { 0.5 }
    if (closes.size <= period) return out
    for (i in period until closes.size) {
        val change = abs(closes[i] - closes[i - period])
        var vol = 0.0
        for (j in (i - period + 1)..i) {
            vol += abs(closes[j] - closes[j - 1])
        }
        out[i] = if (vol > 1e-12) (change / vol).coerceIn(0.0, 1.0) else 0.0
    }
    return out
}

private fun choppinessIndex(candles: List<Candle>, period: Int): List<Double?> {
    val out = arrayOfNulls<Double>(candles.size)
    if (candles.size <= period) return out.toList()
    val denom = log10(period.toDouble()).coerceAtLeast(1e-6)
    for (i in period until candles.size) {
        var trSum = 0.0
        var maxH = Double.NEGATIVE_INFINITY
        var minL = Double.POSITIVE_INFINITY
        for (j in (i - period + 1)..i) {
            val c = candles[j]
            val prevC = candles[j - 1].close
            val tr = max(c.high - c.low, max(abs(c.high - prevC), abs(c.low - prevC)))
            trSum += tr
            maxH = max(maxH, c.high)
            minL = min(minL, c.low)
        }
        val span = maxH - minL
        out[i] = if (span > 1e-12 && trSum > 1e-12) {
            (100.0 * (log10(trSum / span) / denom)).coerceIn(0.0, 100.0)
        } else {
            50.0
        }
    }
    return out.toList()
}
