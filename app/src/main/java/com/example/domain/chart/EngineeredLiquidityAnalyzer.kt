package com.example.domain.chart

import com.example.domain.analysis.AdvancedIndicators
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.TechnicalIndicators
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class EngineeredPoolKind(val shortLabel: String) {
    EQUAL_HIGHS("$$$ EQH"),
    EQUAL_LOWS("$$$ EQL")
}

enum class EngineeredPoolStatus(val label: String) {
    RESTING("Resting"),
    SWEPT("Swept"),
    BROKEN("Broken")
}

data class EngineeredLiquidityCluster(
    val kind: EngineeredPoolKind,
    val price: Double,
    val touchIndices: List<Int>,
    val status: EngineeredPoolStatus,
    val sweepIndex: Int? = null
) {
    val startIndex: Int get() = touchIndices.minOrNull() ?: 0
    val isBuySide: Boolean get() = kind == EngineeredPoolKind.EQUAL_HIGHS
}

/**
 * Clean diagonal liquidity trendline (3+ swing touches with tight residual error)
 * where retail stop orders accumulate behind the trendline.
 */
data class EngineeredTrendline(
    val isBuySide: Boolean, // true = descending highs (BSL above), false = ascending lows (SSL below)
    val startIndex: Int,
    val startPrice: Double,
    val endIndex: Int,
    val endPrice: Double,
    val touchCount: Int,
    val sweptAtIndex: Int? = null
) {
    fun priceAt(index: Int): Double {
        if (endIndex == startIndex) return endPrice
        val slope = (endPrice - startPrice) / (endIndex - startIndex).toDouble()
        return startPrice + slope * (index - startIndex).toDouble()
    }
}

/**
 * Tight Support & Resistance consolidation box where stop-losses cluster above resistance
 * and below support before an engineered sweep.
 */
data class LiquidityConsolidationBox(
    val startIndex: Int,
    val endIndex: Int,
    val high: Double,
    val low: Double,
    val sweptSide: SignalDirection? = null,
    val sweepIndex: Int? = null
)

/**
 * Confirmed liquidity sweep + displacement + internal structure shift (MSS/CHoCH),
 * distinct from minor micro-inducement wicks.
 */
data class LiquiditySweepEvent(
    val index: Int,
    val direction: SignalDirection, // LONG = sell-side swept then bullish displacement; SHORT = buy-side swept then bearish displacement
    val sweptPrice: Double,
    val sweepExtreme: Double,
    val sourceLabel: String, // e.g., "EQL Sweep + MSS", "EQH Sweep + MSS", "TL Sweep"
    val displacementConfirmed: Boolean,
    val mssConfirmed: Boolean
)

data class EngineeredLiquidityOverlay(
    val clusters: List<EngineeredLiquidityCluster> = emptyList(),
    val trendlines: List<EngineeredTrendline> = emptyList(),
    val boxes: List<LiquidityConsolidationBox> = emptyList(),
    val sweeps: List<LiquiditySweepEvent> = emptyList(),
    val latestBias: SignalDirection? = null,
    val summary: String = "Scanning for engineered stop pools"
) {
    val hasSignals: Boolean
        get() = clusters.isNotEmpty() || trendlines.isNotEmpty() || boxes.isNotEmpty() || sweeps.isNotEmpty()
}

/**
 * ICT / Smart Money Engineered Liquidity analyzer.
 *
 * Identifies:
 * 1. Equal Highs (EQH) & Equal Lows (EQL) stop pools within ATR-adaptive tolerance.
 * 2. Clean 3+ touch diagonal liquidity trendlines.
 * 3. Tight S&R consolidation boxes accumulating buy/sell stops.
 * 4. Engineered Sweeps followed by institutional displacement & internal MSS/CHoCH.
 */
object EngineeredLiquidityAnalyzer {

    fun analyze(candles: List<Candle>, lookback: Int = 140): EngineeredLiquidityOverlay {
        if (candles.size < 16) return EngineeredLiquidityOverlay()
        val windowStart = (candles.size - lookback).coerceAtLeast(0)
        val atrSeries = TechnicalIndicators.atr(candles, 14)
        val avgAtr = atrSeries.filterNotNull().takeLast(40).average()
            .takeIf { it.isFinite() && it > 0.0 }
            ?: candles.takeLast(20).map { it.high - it.low }.average().coerceAtLeast(1e-6)

        val swings = AdvancedIndicators.swingPoints(candles, left = 2, right = 2)
            .filter { it.index >= windowStart }

        val swingHighs = swings.filter { it.isHigh }
        val swingLows = swings.filter { !it.isHigh }

        val clusters = mutableListOf<EngineeredLiquidityCluster>()
        val sweeps = mutableListOf<LiquiditySweepEvent>()

        // 1. Equal Highs (EQH) & Equal Lows (EQL)
        clusters += detectEqualClusters(
            candles = candles,
            swings = swingHighs,
            kind = EngineeredPoolKind.EQUAL_HIGHS,
            avgAtr = avgAtr,
            sweepsOut = sweeps
        )
        clusters += detectEqualClusters(
            candles = candles,
            swings = swingLows,
            kind = EngineeredPoolKind.EQUAL_LOWS,
            avgAtr = avgAtr,
            sweepsOut = sweeps
        )

        // 2. Clean Liquidity Trendlines (3+ taps)
        val trendlines = mutableListOf<EngineeredTrendline>()
        detectCleanTrendline(candles, swingLows, isBuySide = false, avgAtr = avgAtr, sweepsOut = sweeps)?.let {
            trendlines += it
        }
        detectCleanTrendline(candles, swingHighs, isBuySide = true, avgAtr = avgAtr, sweepsOut = sweeps)?.let {
            trendlines += it
        }

        // 3. Tight S&R Consolidation Liquidity Boxes
        val boxes = detectConsolidationBoxes(candles, windowStart, avgAtr, sweeps)

        val sortedSweeps = sweeps
            .distinctBy { "${it.index}_${it.direction}" }
            .sortedBy { it.index }
            .takeLast(6)

        val latestSweep = sortedSweeps.lastOrNull()
        val restingEqh = clusters.count { it.isBuySide && it.status == EngineeredPoolStatus.RESTING }
        val restingEql = clusters.count { !it.isBuySide && it.status == EngineeredPoolStatus.RESTING }

        val summary = when {
            latestSweep != null -> {
                val sideStr = if (latestSweep.direction == SignalDirection.LONG) "Bullish" else "Bearish"
                "$sideStr ${latestSweep.sourceLabel} • $restingEqh EQH / $restingEql EQL resting"
            }
            restingEqh > 0 || restingEql > 0 ->
                "$restingEqh EQH (BSL) • $restingEql EQL (SSL) resting pools"
            trendlines.isNotEmpty() ->
                "${trendlines.size} clean liquidity trendline(s) building stops"
            else -> "No engineered stop pool detected in current window"
        }

        return EngineeredLiquidityOverlay(
            clusters = clusters.sortedByDescending { it.touchIndices.maxOrNull() ?: 0 }.take(6),
            trendlines = trendlines,
            boxes = boxes.takeLast(2),
            sweeps = sortedSweeps,
            latestBias = latestSweep?.direction,
            summary = summary
        )
    }

    private fun detectEqualClusters(
        candles: List<Candle>,
        swings: List<com.example.domain.analysis.SwingPoint>,
        kind: EngineeredPoolKind,
        avgAtr: Double,
        sweepsOut: MutableList<LiquiditySweepEvent>
    ): List<EngineeredLiquidityCluster> {
        if (swings.size < 2) return emptyList()
        val isHigh = kind == EngineeredPoolKind.EQUAL_HIGHS
        val used = BooleanArray(swings.size)
        val out = mutableListOf<EngineeredLiquidityCluster>()

        for (i in swings.indices) {
            if (used[i]) continue
            val base = swings[i]
            val tol = max(avgAtr * 0.25, base.price * 0.0014)
            val groupIndices = mutableListOf(base.index)
            var sumPrice = base.price
            var lastIdx = base.index
            used[i] = true

            for (j in (i + 1) until swings.size) {
                if (used[j]) continue
                val cand = swings[j]
                if (cand.index - lastIdx < 3) continue
                val mean = sumPrice / groupIndices.size
                if (abs(cand.price - mean) <= tol) {
                    groupIndices.add(cand.index)
                    sumPrice += cand.price
                    lastIdx = cand.index
                    used[j] = true
                }
            }

            if (groupIndices.size >= 2) {
                val level = sumPrice / groupIndices.size
                val afterIdx = groupIndices.last() + 1
                var status = EngineeredPoolStatus.RESTING
                var sweepIdx: Int? = null

                for (k in afterIdx until candles.size) {
                    val c = candles[k]
                    val penetrated = if (isHigh) c.high > level + tol * 0.15 else c.low < level - tol * 0.15
                    if (!penetrated) continue

                    val closedBackInside = if (isHigh) c.close < level else c.close > level
                    val displacement = checkDisplacementAndMss(
                        candles = candles,
                        sweepIndex = k,
                        bullishAfterSweep = !isHigh,
                        avgAtr = avgAtr
                    )
                    if (closedBackInside || displacement.first) {
                        status = EngineeredPoolStatus.SWEPT
                        sweepIdx = k
                        val dir = if (isHigh) SignalDirection.SHORT else SignalDirection.LONG
                        val label = buildString {
                            append(if (isHigh) "EQH Sweep" else "EQL Sweep")
                            if (displacement.second) append(" + MSS")
                            else if (displacement.first) append(" + Disp")
                        }
                        sweepsOut += LiquiditySweepEvent(
                            index = k,
                            direction = dir,
                            sweptPrice = level,
                            sweepExtreme = if (isHigh) c.high else c.low,
                            sourceLabel = label,
                            displacementConfirmed = displacement.first,
                            mssConfirmed = displacement.second
                        )
                        break
                    } else {
                        val strongBreak = if (isHigh) c.close > level + avgAtr * 0.5 else c.close < level - avgAtr * 0.5
                        if (strongBreak) {
                            status = EngineeredPoolStatus.BROKEN
                            break
                        }
                    }
                }

                out += EngineeredLiquidityCluster(
                    kind = kind,
                    price = level,
                    touchIndices = groupIndices,
                    status = status,
                    sweepIndex = sweepIdx
                )
            }
        }
        return out
    }

    private fun detectCleanTrendline(
        candles: List<Candle>,
        swings: List<com.example.domain.analysis.SwingPoint>,
        isBuySide: Boolean,
        avgAtr: Double,
        sweepsOut: MutableList<LiquiditySweepEvent>
    ): EngineeredTrendline? {
        if (swings.size < 3) return null
        val recent = swings.takeLast(10)
        var best: EngineeredTrendline? = null
        val residualTol = avgAtr * 0.35

        for (i in 0 until recent.size - 2) {
            for (j in (i + 1) until recent.size - 1) {
                val p1 = recent[i]
                val p2 = recent[j]
                val dx = (p2.index - p1.index).toDouble()
                if (dx < 4.0) continue
                val slope = (p2.price - p1.price) / dx
                // Descending trendline for BSL highs, ascending trendline for SSL lows
                if (isBuySide && slope >= 0.0) continue
                if (!isBuySide && slope <= 0.0) continue

                var touches = 2
                var lastTouchIdx = p2.index
                for (k in (j + 1) until recent.size) {
                    val pk = recent[k]
                    val projected = p1.price + slope * (pk.index - p1.index)
                    if (abs(pk.price - projected) <= residualTol) {
                        touches++
                        lastTouchIdx = pk.index
                    }
                }
                if (touches >= 3) {
                    val endIdx = min(candles.lastIndex, lastTouchIdx + 12)
                    val endPrice = p1.price + slope * (endIdx - p1.index)
                    var sweptAt: Int? = null
                    for (b in (lastTouchIdx + 1)..endIdx) {
                        val c = candles[b]
                        val lineVal = p1.price + slope * (b - p1.index)
                        val swept = if (isBuySide) {
                            c.high > lineVal + avgAtr * 0.1 && c.close < lineVal
                        } else {
                            c.low < lineVal - avgAtr * 0.1 && c.close > lineVal
                        }
                        if (swept) {
                            sweptAt = b
                            val disp = checkDisplacementAndMss(candles, b, bullishAfterSweep = !isBuySide, avgAtr = avgAtr)
                            sweepsOut += LiquiditySweepEvent(
                                index = b,
                                direction = if (isBuySide) SignalDirection.SHORT else SignalDirection.LONG,
                                sweptPrice = lineVal,
                                sweepExtreme = if (isBuySide) c.high else c.low,
                                sourceLabel = if (disp.second) "TL Sweep + MSS" else "TL Liquidity Sweep",
                                displacementConfirmed = disp.first,
                                mssConfirmed = disp.second
                            )
                            break
                        }
                    }
                    val candidate = EngineeredTrendline(
                        isBuySide = isBuySide,
                        startIndex = p1.index,
                        startPrice = p1.price,
                        endIndex = endIdx,
                        endPrice = endPrice,
                        touchCount = touches,
                        sweptAtIndex = sweptAt
                    )
                    if (best == null || candidate.touchCount > best.touchCount ||
                        (candidate.touchCount == best.touchCount && candidate.startIndex > best.startIndex)
                    ) {
                        best = candidate
                    }
                }
            }
        }
        return best
    }

    private fun detectConsolidationBoxes(
        candles: List<Candle>,
        windowStart: Int,
        avgAtr: Double,
        sweepsOut: MutableList<LiquiditySweepEvent>
    ): List<LiquidityConsolidationBox> {
        val boxes = mutableListOf<LiquidityConsolidationBox>()
        val minBars = 6
        val maxRange = avgAtr * 2.3
        var i = windowStart
        while (i + minBars < candles.size - 1) {
            var hi = candles[i].high
            var lo = candles[i].low
            var end = i
            var j = i + 1
            while (j < candles.size - 1 && (j - i) < 20) {
                val nextHi = max(hi, candles[j].high)
                val nextLo = min(lo, candles[j].low)
                if (nextHi - nextLo <= maxRange) {
                    hi = nextHi
                    lo = nextLo
                    end = j
                    j++
                } else {
                    break
                }
            }
            if (end - i + 1 >= minBars) {
                var sweptSide: SignalDirection? = null
                var sweepIdx: Int? = null
                val inspectEnd = min(candles.lastIndex, end + 6)
                for (k in (end + 1)..inspectEnd) {
                    val c = candles[k]
                    if (c.high > hi && c.close < hi) {
                        sweptSide = SignalDirection.SHORT
                        sweepIdx = k
                        val disp = checkDisplacementAndMss(candles, k, bullishAfterSweep = false, avgAtr = avgAtr)
                        sweepsOut += LiquiditySweepEvent(
                            index = k,
                            direction = SignalDirection.SHORT,
                            sweptPrice = hi,
                            sweepExtreme = c.high,
                            sourceLabel = if (disp.second) "Box High Sweep + MSS" else "Box High Sweep",
                            displacementConfirmed = disp.first,
                            mssConfirmed = disp.second
                        )
                        break
                    } else if (c.low < lo && c.close > lo) {
                        sweptSide = SignalDirection.LONG
                        sweepIdx = k
                        val disp = checkDisplacementAndMss(candles, k, bullishAfterSweep = true, avgAtr = avgAtr)
                        sweepsOut += LiquiditySweepEvent(
                            index = k,
                            direction = SignalDirection.LONG,
                            sweptPrice = lo,
                            sweepExtreme = c.low,
                            sourceLabel = if (disp.second) "Box Low Sweep + MSS" else "Box Low Sweep",
                            displacementConfirmed = disp.first,
                            mssConfirmed = disp.second
                        )
                        break
                    }
                }
                boxes += LiquidityConsolidationBox(
                    startIndex = i,
                    endIndex = end,
                    high = hi,
                    low = lo,
                    sweptSide = sweptSide,
                    sweepIndex = sweepIdx
                )
                i = end + 2
            } else {
                i++
            }
        }
        return boxes
    }

    /**
     * Checks within [sweepIndex, sweepIndex + 4] for:
     * - Displacement: candle body >= 0.75 * ATR in the reversal direction
     * - Internal MSS/CHoCH: close breaking the immediate opposing swing of the prior 4 bars
     */
    private fun checkDisplacementAndMss(
        candles: List<Candle>,
        sweepIndex: Int,
        bullishAfterSweep: Boolean,
        avgAtr: Double
    ): Pair<Boolean, Boolean> {
        val refStart = (sweepIndex - 4).coerceAtLeast(0)
        val priorHigh = candles.subList(refStart, sweepIndex + 1).maxOf { it.high }
        val priorLow = candles.subList(refStart, sweepIndex + 1).minOf { it.low }

        var displacement = false
        var mss = false
        val endCheck = min(candles.lastIndex, sweepIndex + 4)
        for (k in sweepIndex..endCheck) {
            val c = candles[k]
            val body = abs(c.close - c.open)
            val rightDir = if (bullishAfterSweep) c.close > c.open else c.close < c.open
            if (rightDir && body >= avgAtr * 0.70) {
                displacement = true
            }
            if (bullishAfterSweep && c.close > priorHigh) {
                mss = true
            } else if (!bullishAfterSweep && c.close < priorLow) {
                mss = true
            }
        }
        return displacement to mss
    }
}
