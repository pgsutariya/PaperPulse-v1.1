package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Refined, anti-chop engines for the 4 YouTube Shorts trading strategies:
 * 1. Inside Bar 5m Pro (expansion mother + pin-bar rejection pause + breakout trigger)
 * 2. 5 EMA Reversal 15m Pro (detached alert candle + ATR stretch + RSI filter + 1:3 R:R)
 * 3. 3 Types of FVG (Breakaway, Continuation, Exhaustion) + Inverse FVG (IFVG)
 * 4. Liquidity Sweep & Anti-50/50 Dealing Range Filter (rejects 35%–65% mid-range chop)
 */

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 1. Inside Bar 5m Pro
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class InsideBarProSignal(
    val motherIndex: Int,
    val insideIndex: Int,
    val triggerIndex: Int?, // null while waiting for breakout
    val isLong: Boolean,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val qualityScore: Int, // 0..100
    val hasRejectionPin: Boolean,
    val reason: String
)

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 2. 5 EMA Reversal 15m Pro
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class FiveEmaReversalSignal(
    val alertIndex: Int,
    val triggerIndex: Int,
    val isLong: Boolean,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double, // 1:1.5 R:R
    val target2: Double, // 1:3 R:R
    val stretchAtr: Double,
    val rsiAtAlert: Double?,
    val qualityScore: Int // 0..100
)

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 3. 3 Types of FVG + Inverse FVG (IFVG)
// ──────────────────────────────────────────────────────────────────────────────────────────────

enum class FvgClassification(val shortLabel: String, val label: String) {
    BREAKAWAY("BRK", "Breakaway FVG"),
    CONTINUATION("CONT", "Continuation FVG"),
    EXHAUSTION("EXH", "Exhaustion FVG"),
    INVERSE_BULL("IFVG+", "Inverse Bull FVG"),
    INVERSE_BEAR("IFVG-", "Inverse Bear FVG")
}

data class RefinedFvgZone(
    val startIndex: Int,
    val endIndex: Int?, // mitigation / close index; null while active
    val low: Double,
    val high: Double,
    val isBullish: Boolean,
    val kind: FvgClassification,
    val gapAtr: Double,
    val isInverted: Boolean = false
)

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 4. Liquidity Sweep & Anti-50/50 Filter
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class Anti5050SweepSignal(
    val index: Int,
    val isLong: Boolean,
    val sweepLevel: Double,
    val entryPrice: Double,
    val stopLoss: Double,
    val targetPrice: Double,
    val rangePositionPct: Double, // 0% = range low, 100% = range high
    val rr: Double,
    val grade: String, // "A+" or "A" or "B"
    val sourceLabel: String // "PDH", "PDL", "EQH", "EQL", "SWG"
)

data class RefinedShortsSnapshot(
    val ema5: List<Double?> = emptyList(),
    val insideBars: List<InsideBarProSignal> = emptyList(),
    val fiveEmaSignals: List<FiveEmaReversalSignal> = emptyList(),
    val fvgs: List<RefinedFvgZone> = emptyList(),
    val sweepSignals: List<Anti5050SweepSignal> = emptyList(),
    val blocked5050Count: Int = 0,
    val rangeLow: Double = 0.0,
    val rangeHigh: Double = 0.0,
    val currentRangePct: Double = 50.0
) {
    val hasData: Boolean get() =
        insideBars.isNotEmpty() || fiveEmaSignals.isNotEmpty() || fvgs.isNotEmpty() || sweepSignals.isNotEmpty()
    val inNoTrade5050Zone: Boolean get() = currentRangePct in 35.0..65.0
    val latestInsideBar: InsideBarProSignal? get() = insideBars.lastOrNull()
    val latestFiveEma: FiveEmaReversalSignal? get() = fiveEmaSignals.lastOrNull()
    val latestSweep: Anti5050SweepSignal? get() = sweepSignals.lastOrNull()
    val activeFvgs: List<RefinedFvgZone> get() = fvgs.filter { it.endIndex == null }
}

object RefinedShortsStrategiesEngine {
    private val IST = ZoneId.of("Asia/Kolkata")
    private val UTC = ZoneId.of("UTC")
    private val NY = ZoneId.of("America/New_York")

    fun compute(candles: List<Candle>, segment: MarketSegment? = null): RefinedShortsSnapshot {
        val n = candles.size
        if (n < 20) return RefinedShortsSnapshot()

        val closes = candles.map { it.close }
        val ema5 = TechnicalIndicators.ema(closes, 5)
        val ema21 = TechnicalIndicators.ema(closes, 21)
        val ema50 = TechnicalIndicators.ema(closes, 50)
        val atr14 = TechnicalIndicators.atr(candles, min(14, max(5, n / 4)))
        val rsi14 = TechnicalIndicators.rsi(closes, min(14, max(5, n / 4)))
        val volMa = volumeSma(candles, min(20, max(5, n / 3)))

        val zone = when (segment) {
            MarketSegment.CRYPTO -> UTC
            MarketSegment.FOREX, MarketSegment.US_STOCK -> NY
            else -> IST
        }

        // Compute previous-day close/high/low map for confluence
        val prevDayLevels = computePrevDayLevels(candles, zone)

        val insideBars = detectInsideBarPro(candles, atr14, volMa, prevDayLevels)
        val fiveEma = detectFiveEmaReversal(candles, ema5, atr14, rsi14)
        val fvgs = detectClassifiedFvgsAndIfvgs(candles, ema21, ema50, atr14, rsi14, volMa)
        val (sweeps, blocked5050, rLow, rHigh, curPct) = detectAnti5050Sweeps(candles, atr14, prevDayLevels)

        return RefinedShortsSnapshot(
            ema5 = ema5,
            insideBars = insideBars.takeLast(16),
            fiveEmaSignals = fiveEma.takeLast(14),
            fvgs = fvgs.takeLast(24),
            sweepSignals = sweeps.takeLast(14),
            blocked5050Count = blocked5050,
            rangeLow = rLow,
            rangeHigh = rHigh,
            currentRangePct = curPct
        )
    }

    private data class DayLevels(val pdh: Double, val pdl: Double, val pdc: Double)

    private fun computePrevDayLevels(candles: List<Candle>, zone: ZoneId): List<DayLevels?> {
        val out = arrayOfNulls<DayLevels>(candles.size)
        var curDay = ""
        var dayHigh = 0.0
        var dayLow = Double.POSITIVE_INFINITY
        var dayClose = 0.0
        var prev: DayLevels? = null
        for (i in candles.indices) {
            val c = candles[i]
            val d = Instant.ofEpochMilli(c.timestamp.toEpochMilli()).atZone(zone).toLocalDate().toString()
            if (curDay.isNotEmpty() && d != curDay) {
                prev = DayLevels(dayHigh, dayLow, dayClose)
                dayHigh = c.high
                dayLow = c.low
            } else {
                dayHigh = max(dayHigh, c.high)
                dayLow = min(dayLow, c.low)
            }
            dayClose = c.close
            curDay = d
            out[i] = prev
        }
        return out.toList()
    }

    private fun detectInsideBarPro(
        candles: List<Candle>,
        atr: List<Double?>,
        volMa: List<Double?>,
        prevDays: List<DayLevels?>
    ): List<InsideBarProSignal> {
        val out = mutableListOf<InsideBarProSignal>()
        for (i in 2 until candles.size) {
            val mother = candles[i - 1]
            val inside = candles[i]
            val a = atr[i] ?: max(mother.high - mother.low, mother.close * 0.004)
            val mRange = mother.high - mother.low
            val iRange = inside.high - inside.low
            if (mRange < a * 0.95 || iRange <= 1e-9) continue

            val motherBodyRatio = abs(mother.close - mother.open) / mRange
            val strictlyInside = inside.high <= mother.high && inside.low >= mother.low
            val compactPause = iRange <= mRange * 0.65
            if (!strictlyInside || !compactPause || motherBodyRatio < 0.50) continue

            val motherBearish = mother.close < mother.open
            val isShort = motherBearish
            val upperWick = inside.high - max(inside.open, inside.close)
            val lowerWick = min(inside.open, inside.close) - inside.low
            val wickRatio = (if (isShort) upperWick else lowerWick) / iRange
            val hasPin = wickRatio >= 0.35

            // Look ahead up to 3 bars for breakout confirmation outside the inside bar
            var trigIdx: Int? = null
            val limit = min(candles.lastIndex, i + 3)
            for (k in (i + 1)..limit) {
                val ck = candles[k]
                if (isShort && ck.close < inside.low) {
                    trigIdx = k
                    break
                } else if (!isShort && ck.close > inside.high) {
                    trigIdx = k
                    break
                }
            }

            // Quality scoring (0..100), hide weak noise < 55
            var score = 40
            if (hasPin) score += 20
            if (trigIdx != null) score += 18
            if (iRange <= mRange * 0.45) score += 10
            val vMa = volMa[i - 1]
            if (vMa != null && vMa > 0.0 && mother.volume >= vMa * 1.15) score += 7
            val pd = prevDays[i]
            if (pd != null) {
                val nearPdc = abs(mother.open - pd.pdc) <= a * 1.2 || abs(mother.high - pd.pdc) <= a * 0.8
                if (nearPdc) score += 10
            }
            score = score.coerceIn(0, 100)
            if (score < 55) continue

            val entry = if (isShort) inside.low else inside.high
            val sl = if (isShort) inside.high else inside.low
            val risk = max(abs(entry - sl), a * 0.25)
            val t1 = if (isShort) entry - risk * 1.5 else entry + risk * 1.5
            val t2 = if (isShort) entry - risk * 2.5 else entry + risk * 2.5
            val reason = buildString {
                append(if (isShort) "Bear" else "Bull")
                append(" IB")
                if (hasPin) append(" + Pin")
                if (trigIdx != null) append(" ✓")
            }

            out += InsideBarProSignal(
                motherIndex = i - 1,
                insideIndex = i,
                triggerIndex = trigIdx,
                isLong = !isShort,
                entryPrice = entry,
                stopLoss = sl,
                target1 = t1,
                target2 = t2,
                qualityScore = score,
                hasRejectionPin = hasPin,
                reason = reason
            )
        }
        return out
    }

    private fun detectFiveEmaReversal(
        candles: List<Candle>,
        ema5: List<Double?>,
        atr: List<Double?>,
        rsi: List<Double?>
    ): List<FiveEmaReversalSignal> {
        val out = mutableListOf<FiveEmaReversalSignal>()
        var lastAlertIdx = -99

        for (i in 10 until candles.size - 1) {
            val c = candles[i]
            val e5 = ema5[i] ?: continue
            val a = atr[i] ?: max(c.high - c.low, c.close * 0.004)
            val r = rsi[i]

            // Short alert: entire candle (including low wick) completely above EMA5
            val aboveStretch = c.low - e5
            // Long alert: entire candle (including high wick) completely below EMA5
            val belowStretch = e5 - c.high
            val minStretch = a * 0.22

            val isShortAlert = aboveStretch >= minStretch
            val isLongAlert = belowStretch >= minStretch
            if (!isShortAlert && !isLongAlert) continue
            if (i - lastAlertIdx < 4) continue // avoid clustered duplicate alerts

            val isLong = isLongAlert
            val stretch = if (isLong) belowStretch else aboveStretch
            val next = candles[i + 1]
            val triggered = if (isLong) next.high > c.high else next.low < c.low
            if (!triggered) continue

            // Anti-chop refinement: require either RSI stretch or strong wick rejection
            val range = max(c.high - c.low, 1e-9)
            val rejWick = if (isLong) (min(c.open, c.close) - c.low) / range else (c.high - max(c.open, c.close)) / range
            val rsiOk = when {
                r == null -> true
                isLong -> r <= 42.0
                else -> r >= 58.0
            }
            if (!rsiOk && rejWick < 0.30) continue

            val entry = if (isLong) c.high else c.low
            val rawSl = if (isLong) c.low else c.high
            val risk = max(abs(entry - rawSl), a * 0.35).coerceAtMost(a * 2.2)
            val sl = if (isLong) entry - risk else entry + risk
            val t1 = if (isLong) entry + risk * 1.5 else entry - risk * 1.5
            val t2 = if (isLong) entry + risk * 3.0 else entry - risk * 3.0

            var score = 55
            if (stretch >= a * 0.50) score += 15
            if (rsiOk && r != null) score += 15
            if (rejWick >= 0.30) score += 10
            lastAlertIdx = i

            out += FiveEmaReversalSignal(
                alertIndex = i,
                triggerIndex = i + 1,
                isLong = isLong,
                entryPrice = entry,
                stopLoss = sl,
                target1 = t1,
                target2 = t2,
                stretchAtr = stretch / max(a, 1e-9),
                rsiAtAlert = r,
                qualityScore = score.coerceIn(0, 100)
            )
        }
        return out
    }

    private fun detectClassifiedFvgsAndIfvgs(
        candles: List<Candle>,
        ema21: List<Double?>,
        ema50: List<Double?>,
        atr: List<Double?>,
        rsi: List<Double?>,
        volMa: List<Double?>
    ): List<RefinedFvgZone> {
        val raw = mutableListOf<RefinedFvgZone>()
        for (i in 2 until candles.size) {
            val c0 = candles[i - 2]
            val c1 = candles[i - 1]
            val c2 = candles[i]
            val a = atr[i] ?: max(c1.high - c1.low, c1.close * 0.004)
            val minGap = a * 0.25

            val bullGap = c2.low - c0.high
            val bearGap = c0.low - c2.high
            if (bullGap < minGap && bearGap < minGap) continue

            val isBull = bullGap >= minGap
            val gapLow = if (isBull) c0.high else c2.high
            val gapHigh = if (isBull) c2.low else c0.low
            val gapSize = gapHigh - gapLow

            // Classify into Breakaway / Continuation / Exhaustion
            val lookbackStart = max(0, i - 14)
            val priorHigh = candles.subList(lookbackStart, max(lookbackStart + 1, i - 2)).maxOf { it.high }
            val priorLow = candles.subList(lookbackStart, max(lookbackStart + 1, i - 2)).minOf { it.low }
            val brokeStructure = if (isBull) c1.close > priorHigh else c1.close < priorLow
            val e21 = ema21[i]
            val e50 = ema50[i]
            val trendAligned = e21 != null && e50 != null && if (isBull) e21 > e50 else e21 < e50
            val r = rsi[i]
            val extendedRsi = r != null && if (isBull) r >= 72.0 else r <= 28.0
            val vMa = volMa[i - 1]
            val climacticVol = vMa != null && vMa > 0.0 && c1.volume >= vMa * 1.9

            val kind = when {
                extendedRsi && climacticVol -> FvgClassification.EXHAUSTION
                brokeStructure -> FvgClassification.BREAKAWAY
                trendAligned -> FvgClassification.CONTINUATION
                else -> FvgClassification.BREAKAWAY
            }

            raw += RefinedFvgZone(
                startIndex = i,
                endIndex = null,
                low = gapLow,
                high = gapHigh,
                isBullish = isBull,
                kind = kind,
                gapAtr = gapSize / max(a, 1e-9),
                isInverted = false
            )
        }

        // Resolve mitigation and spawn Inverse FVGs (IFVG) when cleanly closed through!
        val result = mutableListOf<RefinedFvgZone>()
        for (z in raw) {
            var endIdx: Int? = null
            var invertedAt: Int? = null
            for (k in (z.startIndex + 1) until candles.size) {
                val ck = candles[k]
                if (z.isBullish && ck.close < z.low) {
                    endIdx = k
                    invertedAt = k
                    break
                } else if (!z.isBullish && ck.close > z.high) {
                    endIdx = k
                    invertedAt = k
                    break
                }
            }
            result += z.copy(endIndex = endIdx)
            if (invertedAt != null) {
                val invBull = !z.isBullish
                var invEnd: Int? = null
                for (m in (invertedAt + 1) until candles.size) {
                    val cm = candles[m]
                    if (invBull && cm.close < z.low) {
                        invEnd = m
                        break
                    } else if (!invBull && cm.close > z.high) {
                        invEnd = m
                        break
                    }
                }
                result += RefinedFvgZone(
                    startIndex = invertedAt,
                    endIndex = invEnd,
                    low = z.low,
                    high = z.high,
                    isBullish = invBull,
                    kind = if (invBull) FvgClassification.INVERSE_BULL else FvgClassification.INVERSE_BEAR,
                    gapAtr = z.gapAtr,
                    isInverted = true
                )
            }
        }
        return result
    }

    private data class SweepScanResult(
        val signals: List<Anti5050SweepSignal>,
        val blocked5050: Int,
        val rangeLow: Double,
        val rangeHigh: Double,
        val currentRangePct: Double
    )

    private fun detectAnti5050Sweeps(
        candles: List<Candle>,
        atr: List<Double?>,
        prevDays: List<DayLevels?>
    ): SweepScanResult {
        val out = mutableListOf<Anti5050SweepSignal>()
        var blocked = 0
        val lookback = min(30, max(12, candles.size / 3))

        for (i in lookback until candles.size) {
            val c = candles[i]
            val window = candles.subList(i - lookback, i)
            val rHigh = window.maxOf { it.high }
            val rLow = window.minOf { it.low }
            val rSpan = max(rHigh - rLow, 1e-9)
            val posPct = ((c.close - rLow) / rSpan * 100.0).coerceIn(0.0, 100.0)
            val cRange = max(c.high - c.low, 1e-9)
            val a = atr[i] ?: cRange

            val pd = prevDays[i]
            val upperPool = if (pd != null && abs(pd.pdh - rHigh) <= a * 1.5) "PDH" else "EQH"
            val lowerPool = if (pd != null && abs(pd.pdl - rLow) <= a * 1.5) "PDL" else "EQL"

            val sweptHigh = c.high > rHigh && c.close < rHigh && (c.high - max(c.open, c.close)) / cRange >= 0.35
            val sweptLow = c.low < rLow && c.close > rLow && (min(c.open, c.close) - c.low) / cRange >= 0.35

            // Track mid-range 50/50 rejections so users can see the filter working!
            if (!sweptHigh && !sweptLow && posPct in 35.0..65.0) {
                if (cRange >= a * 1.1) blocked++
                continue
            }

            if (sweptHigh || sweptLow) {
                val isLong = sweptLow
                // Strictly forbid signals whose close lands inside 35%–65% 50/50 chop zone
                if (posPct in 35.0..65.0) {
                    blocked++
                    continue
                }
                val entry = c.close
                val sl = if (isLong) c.low - a * 0.15 else c.high + a * 0.15
                val risk = max(abs(entry - sl), a * 0.25)
                val target = if (isLong) rHigh else rLow
                val rr = abs(target - entry) / risk
                if (rr < 1.8) continue
                val grade = when {
                    rr >= 3.0 && (posPct <= 22.0 || posPct >= 78.0) -> "A+"
                    rr >= 2.2 -> "A"
                    else -> "B"
                }
                out += Anti5050SweepSignal(
                    index = i,
                    isLong = isLong,
                    sweepLevel = if (isLong) rLow else rHigh,
                    entryPrice = entry,
                    stopLoss = sl,
                    targetPrice = target,
                    rangePositionPct = posPct,
                    rr = rr,
                    grade = grade,
                    sourceLabel = if (isLong) lowerPool else upperPool
                )
            }
        }

        val lastWindow = candles.takeLast(lookback)
        val curLow = lastWindow.minOf { it.low }
        val curHigh = lastWindow.maxOf { it.high }
        val curPct = if (curHigh - curLow > 1e-9) {
            ((candles.last().close - curLow) / (curHigh - curLow) * 100.0).coerceIn(0.0, 100.0)
        } else 50.0

        return SweepScanResult(out, blocked, curLow, curHigh, curPct)
    }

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
}
