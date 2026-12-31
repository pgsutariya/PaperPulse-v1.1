package com.example.domain.analysis

import com.example.domain.signal.Candle
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * HeatCharting-inspired (https://heatcharting.com/guide) Volume Heatmap, Delta Heatmap,
 * and Unified Dual-Spine Volume/Delta Profile engine.
 *
 * Uses true bid/ask [TradingViewFootprintSnapshot] ladder rows whenever available, and falls back
 * to a deterministic OHLCV intra-bar distribution clearly tagged with [isEstimated] = true when
 * tick-level order book depth is unavailable.
 */

data class HeatmapLiquidityWall(
    val priceLow: Double,
    val priceHigh: Double,
    val priceMid: Double,
    val intensity: Float, // 0..1
    val startIndex: Int,
    val isAbsorption: Boolean,
    val isBuyDominant: Boolean
)

data class HeatmapTradeBubble(
    val barIndex: Int,
    val price: Double,
    val isBuy: Boolean,
    val relativeSize: Float, // 0..1
    val volume: Double,
    val delta: Double
)

data class HeatmapAbsorptionNode(
    val barIndex: Int,
    val price: Double,
    val isBullishAbsorption: Boolean, // Heavy selling absorbed near low
    val strength: Float // 0..1
)

data class HeatmapGridSnapshot(
    val startIndex: Int = 0,
    val endIndexInclusive: Int = -1,
    val rowCount: Int = 0,
    val priceLow: Double = 0.0,
    val priceHigh: Double = 0.0,
    val rowLows: DoubleArray = DoubleArray(0),
    val rowHighs: DoubleArray = DoubleArray(0),
    val rowMids: DoubleArray = DoubleArray(0),
    val volumeNorm: FloatArray = FloatArray(0), // [barOffset * rowCount + row] in 0..1
    val deltaNorm: FloatArray = FloatArray(0), // [barOffset * rowCount + row] in -1..1
    val liquidityWalls: List<HeatmapLiquidityWall> = emptyList(),
    val tradeBubbles: List<HeatmapTradeBubble> = emptyList(),
    val absorptionNodes: List<HeatmapAbsorptionNode> = emptyList(),
    val hasVolumeFeed: Boolean = false,
    val isEstimated: Boolean = true
) {
    val barCount: Int get() = if (endIndexInclusive >= startIndex) endIndexInclusive - startIndex + 1 else 0
    val hasData: Boolean get() = barCount > 0 && rowCount > 0 && priceHigh > priceLow

    fun volAt(barOffset: Int, row: Int): Float =
        volumeNorm.getOrElse(barOffset * rowCount + row) { 0f }

    fun deltaAt(barOffset: Int, row: Int): Float =
        deltaNorm.getOrElse(barOffset * rowCount + row) { 0f }
}

data class DualSpineProfileBin(
    val priceLow: Double,
    val priceHigh: Double,
    val buyVolume: Double,
    val sellVolume: Double,
    val totalVolume: Double,
    val delta: Double,
    val isPoc: Boolean,
    val isDeltaPoc: Boolean,
    val inValueArea: Boolean,
    val isHvn: Boolean
)

data class DualSpineProfileSnapshot(
    val bins: List<DualSpineProfileBin> = emptyList(),
    val priceLow: Double = 0.0,
    val priceHigh: Double = 0.0,
    val pocPrice: Double = 0.0,
    val deltaPocPrice: Double = 0.0,
    val vahPrice: Double = 0.0,
    val valPrice: Double = 0.0,
    val totalVolume: Double = 0.0,
    val netDelta: Double = 0.0,
    val maxVolume: Double = 0.0,
    val maxAbsDelta: Double = 0.0,
    val maxSideVolume: Double = 0.0,
    val isEstimated: Boolean = true,
    val hasVolumeFeed: Boolean = false
) {
    val hasData: Boolean get() = bins.isNotEmpty() && maxVolume > 0.0
}

object VolumeDeltaHeatmapEngine {

    /**
     * Computes a price × time Volume & Delta heatmap grid over [startIdx]..[endIdxExclusive).
     * Applies light temporal persistence across neighboring columns so heavy resting liquidity
     * zones render as smooth horizontal HeatCharting-style bands.
     */
    fun computeHeatmap(
        candles: List<Candle>,
        footprint: TradingViewFootprintSnapshot,
        startIdx: Int,
        endIdxExclusive: Int,
        rowCount: Int = 28
    ): HeatmapGridSnapshot {
        if (candles.isEmpty() || endIdxExclusive <= startIdx) return HeatmapGridSnapshot()
        val s = startIdx.coerceIn(0, candles.lastIndex)
        val eIncl = (endIdxExclusive - 1).coerceIn(s, candles.lastIndex)
        val nBars = eIncl - s + 1
        val rows = rowCount.coerceIn(12, 44)

        var pLow = Double.POSITIVE_INFINITY
        var pHigh = Double.NEGATIVE_INFINITY
        var anyVol = false
        for (i in s..eIncl) {
            val c = candles[i]
            if (!c.low.isFinite() || !c.high.isFinite()) continue
            if (c.low < pLow) pLow = c.low
            if (c.high > pHigh) pHigh = c.high
            if (c.volume > 0.0) anyVol = true
        }
        if (!pLow.isFinite() || !pHigh.isFinite() || pHigh <= pLow) return HeatmapGridSnapshot()

        val span = pHigh - pLow
        val step = span / rows
        val rowLows = DoubleArray(rows) { r -> pLow + r * step }
        val rowHighs = DoubleArray(rows) { r -> pLow + (r + 1) * step }
        val rowMids = DoubleArray(rows) { r -> pLow + (r + 0.5) * step }

        val rawVol = DoubleArray(nBars * rows)
        val rawBuy = DoubleArray(nBars * rows)
        val rawSell = DoubleArray(nBars * rows)
        val fpByIdx = footprint.bars.associateBy { it.index }
        var usedTickData = false

        val barVolumes = DoubleArray(nBars)
        val barDeltas = DoubleArray(nBars)

        for (off in 0 until nBars) {
            val idx = s + off
            val c = candles[idx]
            val vol = c.volume.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            barVolumes[off] = vol

            val fpBar = fpByIdx[idx]
            if (fpBar != null && fpBar.rows.isNotEmpty() && fpBar.totalVolume > 0.0) {
                if (!fpBar.isEstimated) usedTickData = true
                var barD = 0.0
                fpBar.rows.forEach { lr ->
                    val r = floor((lr.priceMid - pLow) / step).toInt().coerceIn(0, rows - 1)
                    val cell = off * rows + r
                    rawVol[cell] += lr.totalVolume
                    rawBuy[cell] += lr.askVolume
                    rawSell[cell] += lr.bidVolume
                    barD += lr.delta
                }
                barDeltas[off] = barD
            } else {
                // Deterministic OHLCV intra-bar Gaussian/triangular distribution
                val rng = (c.high - c.low).coerceAtLeast(step * 0.5)
                val firstR = floor((c.low - pLow) / step).toInt().coerceIn(0, rows - 1)
                val lastR = floor((c.high - pLow) / step).toInt().coerceIn(firstR, rows - 1)
                val closePos = ((c.close - c.low) / rng).coerceIn(0.0, 1.0)
                val barDeltaRatio = ((c.close - c.open) / rng).coerceIn(-1.0, 1.0)
                val buyBias = (0.5 + 0.32 * barDeltaRatio).coerceIn(0.12, 0.88)

                var weightSum = 0.0
                val weights = DoubleArray(lastR - firstR + 1)
                val typ = (c.high + c.low + 2.0 * c.close) * 0.25
                for (r in firstR..lastR) {
                    val mid = rowMids[r]
                    val dist = abs(mid - typ) / rng
                    val w = max(0.18, 1.0 - dist * 0.72)
                    weights[r - firstR] = w
                    weightSum += w
                }
                val safeW = max(weightSum, 1e-9)
                var barD = 0.0
                for (r in firstR..lastR) {
                    val share = weights[r - firstR] / safeW
                    val cellVol = vol * share
                    // Higher rows receive slightly more aggressive ask-lifting when bullish close
                    val localBias = (buyBias + ((rowMids[r] - c.low) / rng - closePos) * 0.14).coerceIn(0.08, 0.92)
                    val b = cellVol * localBias
                    val sl = cellVol - b
                    val cell = off * rows + r
                    rawVol[cell] += cellVol
                    rawBuy[cell] += b
                    rawSell[cell] += sl
                    barD += (b - sl)
                }
                barDeltas[off] = c.delta ?: barD
            }
        }

        // Temporal decay smoothing to reveal resting liquidity bands (HeatCharting style)
        val smoothedVol = DoubleArray(nBars * rows)
        val rowTotals = DoubleArray(rows)
        val rowDeltaTotals = DoubleArray(rows)
        for (r in 0 until rows) {
            var ema = 0.0
            for (off in 0 until nBars) {
                val cell = off * rows + r
                val v = rawVol[cell]
                ema = max(v, ema * 0.68)
                smoothedVol[cell] = v * 0.62 + ema * 0.38
                rowTotals[r] += v
                rowDeltaTotals[r] += (rawBuy[cell] - rawSell[cell])
            }
        }

        // Use 96th-percentile cap so one spike bar doesn't flatten the entire heatmap
        val nonZeroVols = smoothedVol.filter { it > 0.0 }.sorted()
        val volRef = if (nonZeroVols.isNotEmpty()) {
            nonZeroVols[((nonZeroVols.size - 1) * 0.96).toInt()].coerceAtLeast(1e-6)
        } else 1.0

        val absDeltas = ArrayList<Double>(nBars * rows / 2)
        for (i in rawVol.indices) {
            val ad = abs(rawBuy[i] - rawSell[i])
            if (ad > 0.0) absDeltas.add(ad)
        }
        absDeltas.sort()
        val deltaRef = if (absDeltas.isNotEmpty()) {
            absDeltas[((absDeltas.size - 1) * 0.95).toInt()].coerceAtLeast(1e-6)
        } else 1.0

        val volNorm = FloatArray(nBars * rows) { idx ->
            val v = smoothedVol[idx]
            if (v <= 0.0) 0f else sqrt((v / volRef).coerceIn(0.0, 1.0)).toFloat()
        }
        val deltaNorm = FloatArray(nBars * rows) { idx ->
            val d = rawBuy[idx] - rawSell[idx]
            if (abs(d) < deltaRef * 0.06) 0f
            else (d / deltaRef).coerceIn(-1.0, 1.0).toFloat()
        }

        // Extract top resting Liquidity Walls (Holding vs Absorption)
        val maxRowTot = rowTotals.maxOrNull()?.coerceAtLeast(1e-6) ?: 1.0
        val avgBarVol = (barVolumes.sum() / max(1, nBars)).coerceAtLeast(1e-6)
        val wallCandidates = (0 until rows)
            .filter { rowTotals[it] >= maxRowTot * 0.56 }
            .sortedByDescending { rowTotals[it] }
            .take(5)
            .map { r ->
                var firstActive = nBars - 1
                var maxCellBarVol = 0.0
                for (off in 0 until nBars) {
                    val v = rawVol[off * rows + r]
                    if (v > maxRowTot * 0.05 && off < firstActive) firstActive = off
                    if (v > maxCellBarVol) maxCellBarVol = v
                }
                val isAbsorb = maxCellBarVol > avgBarVol * 0.55 && abs(rowDeltaTotals[r]) < rowTotals[r] * 0.25
                HeatmapLiquidityWall(
                    priceLow = rowLows[r],
                    priceHigh = rowHighs[r],
                    priceMid = rowMids[r],
                    intensity = (rowTotals[r] / maxRowTot).toFloat().coerceIn(0f, 1f),
                    startIndex = s + firstActive.coerceIn(0, nBars - 1),
                    isAbsorption = isAbsorb,
                    isBuyDominant = rowDeltaTotals[r] >= 0.0
                )
            }

        // Aggressive Trade Bubbles (HeatCharting-style buy/sell circles on standout bars)
        val bubbles = ArrayList<HeatmapTradeBubble>()
        val absorptionNodes = ArrayList<HeatmapAbsorptionNode>()
        val sortedBarVols = barVolumes.sorted()
        val bubbleThresh = sortedBarVols[((sortedBarVols.size - 1) * 0.68).toInt().coerceIn(0, sortedBarVols.lastIndex)]
        val maxBarVol = barVolumes.maxOrNull()?.coerceAtLeast(1e-6) ?: 1.0

        for (off in 0 until nBars) {
            val bv = barVolumes[off]
            val bd = barDeltas[off]
            val c = candles[s + off]
            if (bv >= bubbleThresh && bv > 0.0) {
                val rel = ((bv - bubbleThresh * 0.7) / (maxBarVol - bubbleThresh * 0.7).coerceAtLeast(1e-6))
                    .toFloat().coerceIn(0.15f, 1f)
                val priceAnchor = (c.high + c.low + c.close) / 3.0
                bubbles += HeatmapTradeBubble(
                    barIndex = s + off,
                    price = priceAnchor,
                    isBuy = bd >= 0.0,
                    relativeSize = rel,
                    volume = bv,
                    delta = bd
                )
            }
            // Absorption / Exhaustion: high volume inside narrow body with opposing wick or counter delta
            val barRange = (c.high - c.low).coerceAtLeast(step * 0.5)
            val bodyRatio = abs(c.close - c.open) / barRange
            if (bv >= avgBarVol * 1.45 && bodyRatio <= 0.42) {
                val bullAbsorb = c.close >= (c.high + c.low) * 0.5
                absorptionNodes += HeatmapAbsorptionNode(
                    barIndex = s + off,
                    price = if (bullAbsorb) c.low else c.high,
                    isBullishAbsorption = bullAbsorb,
                    strength = (bv / maxBarVol).toFloat().coerceIn(0.3f, 1f)
                )
            }
        }

        return HeatmapGridSnapshot(
            startIndex = s,
            endIndexInclusive = eIncl,
            rowCount = rows,
            priceLow = pLow,
            priceHigh = pHigh,
            rowLows = rowLows,
            rowHighs = rowHighs,
            rowMids = rowMids,
            volumeNorm = volNorm,
            deltaNorm = deltaNorm,
            liquidityWalls = wallCandidates,
            tradeBubbles = bubbles.takeLast(28),
            absorptionNodes = absorptionNodes.takeLast(14),
            hasVolumeFeed = anyVol,
            isEstimated = !usedTickData
        )
    }

    /**
     * Computes a unified back-to-back Dual-Spine Profile (left = aggressive Sell/Buy Delta,
     * right = Volume Profile with 70% Value Area, POC, and Δ POC) over the active window.
     * Works on **every** instrument and timeframe regardless of AMD POC compatibility gates.
     */
    fun computeDualSpineProfile(
        candles: List<Candle>,
        footprint: TradingViewFootprintSnapshot,
        startIdx: Int,
        endIdxExclusive: Int,
        binCount: Int = 34
    ): DualSpineProfileSnapshot {
        if (candles.isEmpty() || endIdxExclusive <= startIdx) return DualSpineProfileSnapshot()
        val s = startIdx.coerceIn(0, candles.lastIndex)
        val eIncl = (endIdxExclusive - 1).coerceIn(s, candles.lastIndex)
        val binsN = binCount.coerceIn(16, 60)

        var pLow = Double.POSITIVE_INFINITY
        var pHigh = Double.NEGATIVE_INFINITY
        var anyVol = false
        for (i in s..eIncl) {
            val c = candles[i]
            if (!c.low.isFinite() || !c.high.isFinite()) continue
            if (c.low < pLow) pLow = c.low
            if (c.high > pHigh) pHigh = c.high
            if (c.volume > 0.0) anyVol = true
        }
        if (!pLow.isFinite() || !pHigh.isFinite() || pHigh <= pLow) return DualSpineProfileSnapshot()

        val step = (pHigh - pLow) / binsN
        val buyArr = DoubleArray(binsN)
        val sellArr = DoubleArray(binsN)
        val fpByIdx = footprint.bars.associateBy { it.index }
        var usedTickData = false

        for (i in s..eIncl) {
            val c = candles[i]
            val fpBar = fpByIdx[i]
            if (fpBar != null && fpBar.rows.isNotEmpty() && fpBar.totalVolume > 0.0) {
                if (!fpBar.isEstimated) usedTickData = true
                fpBar.rows.forEach { lr ->
                    val b = floor((lr.priceMid - pLow) / step).toInt().coerceIn(0, binsN - 1)
                    buyArr[b] += lr.askVolume
                    sellArr[b] += lr.bidVolume
                }
            } else {
                val vol = c.volume.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
                val rng = (c.high - c.low).coerceAtLeast(step * 0.5)
                val firstB = floor((c.low - pLow) / step).toInt().coerceIn(0, binsN - 1)
                val lastB = floor((c.high - pLow) / step).toInt().coerceIn(firstB, binsN - 1)
                val deltaRatio = ((c.close - c.open) / rng).coerceIn(-1.0, 1.0)
                val buyFrac = (0.5 + 0.34 * deltaRatio).coerceIn(0.10, 0.90)
                val spanB = (lastB - firstB + 1).toDouble()
                val each = vol / spanB
                for (b in firstB..lastB) {
                    buyArr[b] += each * buyFrac
                    sellArr[b] += each * (1.0 - buyFrac)
                }
            }
        }

        val totArr = DoubleArray(binsN) { buyArr[it] + sellArr[it] }
        val deltaArr = DoubleArray(binsN) { buyArr[it] - sellArr[it] }
        val totalVol = totArr.sum()
        if (totalVol <= 0.0) return DualSpineProfileSnapshot()

        var pocIdx = 0
        var deltaPocIdx = 0
        var maxV = 0.0
        var maxAbsD = 0.0
        var maxSide = 0.0
        for (b in 0 until binsN) {
            if (totArr[b] > maxV) {
                maxV = totArr[b]
                pocIdx = b
            }
            if (abs(deltaArr[b]) > maxAbsD) {
                maxAbsD = abs(deltaArr[b])
                deltaPocIdx = b
            }
            maxSide = max(maxSide, max(buyArr[b], sellArr[b]))
        }

        // Standard 70% Value Area expansion around POC
        val vaTarget = totalVol * 0.70
        val inVa = BooleanArray(binsN)
        inVa[pocIdx] = true
        var acc = totArr[pocIdx]
        var loIdx = pocIdx
        var hiIdx = pocIdx
        while (acc < vaTarget && (loIdx > 0 || hiIdx < binsN - 1)) {
            val downVol = if (loIdx > 0) totArr[loIdx - 1] else -1.0
            val upVol = if (hiIdx < binsN - 1) totArr[hiIdx + 1] else -1.0
            if (upVol >= downVol && hiIdx < binsN - 1) {
                hiIdx++
                inVa[hiIdx] = true
                acc += totArr[hiIdx]
            } else if (loIdx > 0) {
                loIdx--
                inVa[loIdx] = true
                acc += totArr[loIdx]
            } else break
        }

        val avgBin = totalVol / binsN
        val bins = List(binsN) { b ->
            DualSpineProfileBin(
                priceLow = pLow + b * step,
                priceHigh = pLow + (b + 1) * step,
                buyVolume = buyArr[b],
                sellVolume = sellArr[b],
                totalVolume = totArr[b],
                delta = deltaArr[b],
                isPoc = b == pocIdx,
                isDeltaPoc = b == deltaPocIdx,
                inValueArea = inVa[b],
                isHvn = totArr[b] >= max(avgBin * 1.45, maxV * 0.65)
            )
        }

        return DualSpineProfileSnapshot(
            bins = bins,
            priceLow = pLow,
            priceHigh = pHigh,
            pocPrice = pLow + (pocIdx + 0.5) * step,
            deltaPocPrice = pLow + (deltaPocIdx + 0.5) * step,
            vahPrice = pLow + (hiIdx + 1) * step,
            valPrice = pLow + loIdx * step,
            totalVolume = totalVol,
            netDelta = deltaArr.sum(),
            maxVolume = maxV,
            maxAbsDelta = maxAbsD.coerceAtLeast(1e-6),
            maxSideVolume = maxSide.coerceAtLeast(1e-6),
            isEstimated = !usedTickData,
            hasVolumeFeed = anyVol
        )
    }
}
