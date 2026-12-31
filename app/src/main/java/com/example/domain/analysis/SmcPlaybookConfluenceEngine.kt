package com.example.domain.analysis

import com.example.domain.model.MarketSegment
import com.example.domain.orderflow.ProfileCalculator
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Unified pure-Kotlin engine implementing:
 * 1. 6-Type Liquidity Map (BSL, SSL, EQH, EQL, Internal, External) — from r-qspM6Id9U.
 * 2. SMC & Price Action Playbook Suite — from the 11 community-post charts + DaCeS-ymWGI:
 *    - Multiple Confluences (>=3: trendline 3rd touch + S/R + engulfing)
 *    - Swing Points & projected S/R zones
 *    - Parallel Ascending/Descending Channels + Fib retracement/extension levels
 *    - Rising/Falling Wedges (5+ touches) with measured-move target
 *    - Drop-Base-Rally / Rally-Base-Drop + Fakeout S/D
 *    - Breaker Blocks (+BB / -BB), Inducement (IDM), Order Flow (OF) legs, Fill FVG->OB
 *    - False Breakout / Trap reversals
 *    - First Confirmation Close gate (FVG + Sweep + BOS/CHoCH + confirming close)
 * 3. Double POC Balance Check (TPO POC vs Volume POC) — from DPBH_C8nqG8.
 * 4. Multi-Timeframe (HTF) Volume Profile — from u8qHlDe4H9s.
 * 5. CVD vs VWAP Bounce Trap / Absorption check — from Civ0SkovF5Q.
 */

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 1. Six Liquidity Types (BSL, SSL, EQH, EQL, Internal, External)
// ──────────────────────────────────────────────────────────────────────────────────────────────

enum class SixLiquidityKind(val shortLabel: String, val label: String, val isBuySide: Boolean) {
    BSL("BSL", "Buy Side Liquidity", true),
    SSL("SSL", "Sell Side Liquidity", false),
    EQH("EQH", "Equal Highs", true),
    EQL("EQL", "Equal Lows", false),
    INTERNAL("INT", "Internal Liquidity", true),
    EXTERNAL("EXT", "External Liquidity", true)
}

data class SixLiquidityLevel(
    val kind: SixLiquidityKind,
    val price: Double,
    val startIndex: Int,
    val endIndex: Int?, // null while resting unswept
    val touchCount: Int,
    val isAboveRangeOrPrice: Boolean,
    val isSwept: Boolean,
    val sweepIndex: Int? = null
)

data class SixLiquidityMap(
    val levels: List<SixLiquidityLevel> = emptyList(),
    val rangeHigh: Double = 0.0,
    val rangeLow: Double = 0.0,
    val latestSweep: SixLiquidityLevel? = null
) {
    val hasData: Boolean get() = levels.isNotEmpty()
    val restingCount: Int get() = levels.count { !it.isSwept }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 2. SMC Playbook & Chart Structure Suite
// ──────────────────────────────────────────────────────────────────────────────────────────────

enum class PlaybookSetupKind(val shortLabel: String, val label: String) {
    CONFLUENCE_3PLUS("3+ CONF", "3+ Confluence Setup"),
    FILL_FVG_TO_OB("FVG→OB", "Fill FVG to Order Block"),
    DBR_RBD_FAKEOUT("FAKEOUT SD", "DBR/RBD Fakeout S/D"),
    BREAKER_BLOCK("BREAKER", "Breaker Block Flip"),
    WEDGE_BREAKOUT("WEDGE", "Rising/Falling Wedge (5+)"),
    FALSE_BREAKOUT_TRAP("TRAP", "False Breakout Reversal"),
    FIRST_CONFIRM_CLOSE("1ST CLOSE", "First Confirmation Close"),
    CHANNEL_PULLBACK("CH PB", "Channel / Fib Pullback")
}

data class PlaybookSwingZone(
    val index: Int,
    val price: Double,
    val isHigh: Boolean,
    val zoneLow: Double,
    val zoneHigh: Double
)

data class PlaybookTrendChannel(
    val startIndex: Int,
    val endIndex: Int,
    val upperStartPrice: Double,
    val upperEndPrice: Double,
    val lowerStartPrice: Double,
    val lowerEndPrice: Double,
    val isAscending: Boolean,
    val isWedge: Boolean,
    val touchCount: Int,
    val breakoutIndex: Int? = null,
    val breakoutBullish: Boolean? = null,
    val measuredMoveTarget: Double? = null,
    val fibLevels: List<Pair<String, Double>> = emptyList()
)

data class PlaybookBreakerBlock(
    val startIndex: Int,
    val flipIndex: Int,
    val low: Double,
    val high: Double,
    val isBullish: Boolean // true = +BB (support), false = -BB (resistance)
)

data class PlaybookMarker(
    val index: Int,
    val price: Double,
    val label: String, // "IDM", "OF", "MSS", "TRAP"
    val isBullish: Boolean
)

data class PlaybookLineSrLevel(
    val price: Double,
    val touchCount: Int,
    val isResistanceBias: Boolean
)

data class PlaybookSignal(
    val id: String,
    val kind: PlaybookSetupKind,
    val index: Int,
    val isLong: Boolean,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val grade: String, // "A+", "A", "B"
    val score: Int,
    val confluenceCount: Int,
    val reasons: String,
    val immediateRebalance: Boolean = false,
    val sessionTpPrice: Double? = null,
    val sessionTpLabel: String? = null
)

data class SmcPlaybookSnapshot(
    val swingZones: List<PlaybookSwingZone> = emptyList(),
    val lineChartSrLevels: List<PlaybookLineSrLevel> = emptyList(),
    val channel: PlaybookTrendChannel? = null,
    val wedge: PlaybookTrendChannel? = null,
    val breakers: List<PlaybookBreakerBlock> = emptyList(),
    val markers: List<PlaybookMarker> = emptyList(),
    val signals: List<PlaybookSignal> = emptyList(),
    val pdh: Double? = null,
    val pdl: Double? = null
) {
    val hasData: Boolean get() =
        swingZones.isNotEmpty() || lineChartSrLevels.isNotEmpty() || channel != null || wedge != null || breakers.isNotEmpty() || signals.isNotEmpty()
    val latestSignal: PlaybookSignal? get() = signals.maxByOrNull { it.index }
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 3. Double POC Balance Check (TPO POC == Volume POC)
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class DoublePocBalanceSnapshot(
    val tpoPocPrice: Double = 0.0,
    val volPocPrice: Double = 0.0,
    val distancePct: Double = 100.0,
    val isDoublePoc: Boolean = false,
    val balancePrice: Double = 0.0,
    val hasData: Boolean = false,
    val isVolumeEstimated: Boolean = true,
    val note: String = ""
)

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 4. Multi-Timeframe (HTF) Volume Profile
// ──────────────────────────────────────────────────────────────────────────────────────────────

data class MultiTfProfileBin(
    val priceLow: Double,
    val priceHigh: Double,
    val volume: Double,
    val inValueArea: Boolean,
    val isPoc: Boolean
)

data class MultiTfProfileSnapshot(
    val htfLabel: String = "HTF",
    val bins: List<MultiTfProfileBin> = emptyList(),
    val priceLow: Double = 0.0,
    val priceHigh: Double = 0.0,
    val pocPrice: Double = 0.0,
    val vahPrice: Double = 0.0,
    val valPrice: Double = 0.0,
    val maxVolume: Double = 0.0,
    val isEstimated: Boolean = true
) {
    val hasData: Boolean get() = bins.isNotEmpty() && maxVolume > 0.0
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// 5. CVD vs VWAP Bounce Trap / Absorption Reality Check
// ──────────────────────────────────────────────────────────────────────────────────────────────

enum class CvdTrapKind(val shortLabel: String, val label: String, val isBullish: Boolean) {
    BOUNCE_TRAP_BEAR("TRAP ↓", "Bounce Trap (Price↑ CVD↓)", false),
    ABSORPTION_BULL("ABS ↑", "Dip Absorption (Price↓ CVD↑)", true),
    VWAP_REJECT_BEAR("VWAP ↓", "VWAP CVD Reject", false),
    VWAP_RECLAIM_BULL("VWAP ↑", "VWAP CVD Reclaim", true)
}

data class CvdVwapTrapSignal(
    val index: Int,
    val kind: CvdTrapKind,
    val price: Double,
    val vwap: Double?,
    val cvdDeltaChange: Double,
    val isEstimated: Boolean,
    val stopLoss: Double,
    val target1: Double,
    val summary: String
)

data class CvdVwapTrapSnapshot(
    val signals: List<CvdVwapTrapSignal> = emptyList(),
    val isEstimated: Boolean = true
) {
    val hasData: Boolean get() = signals.isNotEmpty()
    val latest: CvdVwapTrapSignal? get() = signals.lastOrNull()
}

// ──────────────────────────────────────────────────────────────────────────────────────────────
// Unified Engine
// ──────────────────────────────────────────────────────────────────────────────────────────────

object SmcPlaybookConfluenceEngine {

    fun computeSixLiquidity(candles: List<Candle>, smc: SmcSnapshot): SixLiquidityMap {
        if (candles.size < 20) return SixLiquidityMap()
        val lastIdx = candles.lastIndex
        val lookbackStart = max(0, candles.size - 120)
        val window = candles.subList(lookbackStart, candles.size)
        val rangeHigh = window.maxOf { it.high }
        val rangeLow = window.minOf { it.low }
        val rangeSpan = (rangeHigh - rangeLow).coerceAtLeast(1e-6)
        val eqTol = rangeSpan * 0.012 // 1.2% of dealing range defines Equal Highs/Lows

        val swingsHigh = mutableListOf<Pair<Int, Double>>()
        val swingsLow = mutableListOf<Pair<Int, Double>>()
        val pivot = 3
        for (i in (lookbackStart + pivot)..(lastIdx - pivot)) {
            val h = candles[i].high
            val l = candles[i].low
            var isH = true
            var isL = true
            for (k in 1..pivot) {
                if (candles[i - k].high >= h || candles[i + k].high > h) isH = false
                if (candles[i - k].low <= l || candles[i + k].low < l) isL = false
            }
            if (isH) swingsHigh += i to h
            if (isL) swingsLow += i to l
        }

        val out = mutableListOf<SixLiquidityLevel>()

        // External Liquidity (range extremes)
        val extHighIdx = window.indices.maxByOrNull { window[it].high }?.plus(lookbackStart) ?: lookbackStart
        val extLowIdx = window.indices.minByOrNull { window[it].low }?.plus(lookbackStart) ?: lookbackStart
        out += SixLiquidityLevel(
            kind = SixLiquidityKind.EXTERNAL,
            price = rangeHigh,
            startIndex = extHighIdx,
            endIndex = null,
            touchCount = 1,
            isAboveRangeOrPrice = true,
            isSwept = false
        )
        out += SixLiquidityLevel(
            kind = SixLiquidityKind.EXTERNAL,
            price = rangeLow,
            startIndex = extLowIdx,
            endIndex = null,
            touchCount = 1,
            isAboveRangeOrPrice = false,
            isSwept = false
        )

        fun buildLevel(kind: SixLiquidityKind, price: Double, startIdx: Int, touches: Int, isAbove: Boolean): SixLiquidityLevel {
            var sweepIdx: Int? = null
            for (j in (startIdx + 2)..lastIdx) {
                val c = candles[j]
                val swept = if (isAbove) c.high > price && c.close < price else c.low < price && c.close > price
                if (swept) {
                    sweepIdx = j
                    break
                }
            }
            return SixLiquidityLevel(
                kind = kind,
                price = price,
                startIndex = startIdx,
                endIndex = sweepIdx,
                touchCount = touches,
                isAboveRangeOrPrice = isAbove,
                isSwept = sweepIdx != null,
                sweepIndex = sweepIdx
            )
        }

        // EQH / BSL
        val usedH = BooleanArray(swingsHigh.size)
        for (a in swingsHigh.indices) {
            if (usedH[a]) continue
            val cluster = mutableListOf(swingsHigh[a])
            usedH[a] = true
            for (b in a + 1 until swingsHigh.size) {
                if (!usedH[b] && abs(swingsHigh[b].second - swingsHigh[a].second) <= eqTol) {
                    cluster += swingsHigh[b]
                    usedH[b] = true
                }
            }
            val avgP = cluster.map { it.second }.average()
            val posPct = ((avgP - rangeLow) / rangeSpan) * 100.0
            val kind = when {
                cluster.size >= 2 -> SixLiquidityKind.EQH
                posPct in 15.0..85.0 -> SixLiquidityKind.INTERNAL
                else -> SixLiquidityKind.BSL
            }
            out += buildLevel(kind, avgP, cluster.first().first, cluster.size, isAbove = true)
        }

        // EQL / SSL
        val usedL = BooleanArray(swingsLow.size)
        for (a in swingsLow.indices) {
            if (usedL[a]) continue
            val cluster = mutableListOf(swingsLow[a])
            usedL[a] = true
            for (b in a + 1 until swingsLow.size) {
                if (!usedL[b] && abs(swingsLow[b].second - swingsLow[a].second) <= eqTol) {
                    cluster += swingsLow[b]
                    usedL[b] = true
                }
            }
            val avgP = cluster.map { it.second }.average()
            val posPct = ((avgP - rangeLow) / rangeSpan) * 100.0
            val kind = when {
                cluster.size >= 2 -> SixLiquidityKind.EQL
                posPct in 15.0..85.0 -> SixLiquidityKind.INTERNAL
                else -> SixLiquidityKind.SSL
            }
            out += buildLevel(kind, avgP, cluster.first().first, cluster.size, isAbove = false)
        }

        // Prioritize keeping the most informative resting & recently swept levels
        val sweptRecent = out.filter { it.isSwept && (it.sweepIndex ?: 0) >= lastIdx - 10 }
            .maxByOrNull { it.sweepIndex ?: 0 }
        val trimmed = (
            out.filter { it.kind == SixLiquidityKind.EXTERNAL } +
                out.filter { it.kind == SixLiquidityKind.EQH || it.kind == SixLiquidityKind.EQL }.takeLast(4) +
                out.filter { it.kind == SixLiquidityKind.BSL || it.kind == SixLiquidityKind.SSL }.takeLast(4) +
                out.filter { it.kind == SixLiquidityKind.INTERNAL }.takeLast(3)
            ).distinctBy { "${it.kind}_${it.startIndex}" }

        return SixLiquidityMap(
            levels = trimmed,
            rangeHigh = rangeHigh,
            rangeLow = rangeLow,
            latestSweep = sweptRecent
        )
    }

    fun computePlaybook(
        candles: List<Candle>,
        smc: SmcSnapshot,
        refinedShorts: RefinedShortsSnapshot,
        sixLiq: SixLiquidityMap
    ): SmcPlaybookSnapshot {
        if (candles.size < 25) return SmcPlaybookSnapshot()
        val lastIdx = candles.lastIndex
        val atrSeries = TechnicalIndicators.atr(candles, 14)
        val atr = atrSeries.lastOrNull()?.takeIf { it > 0.0 }
            ?: (candles.takeLast(14).map { it.high - it.low }.average()).coerceAtLeast(1e-6)
        val lookbackStart = max(0, candles.size - 120)

        // 1. Swing Points & horizontal S/R zones
        val highs = mutableListOf<PlaybookSwingZone>()
        val lows = mutableListOf<PlaybookSwingZone>()
        val p = 3
        for (i in (lookbackStart + p)..(lastIdx - p)) {
            val h = candles[i].high
            val l = candles[i].low
            var isH = true
            var isL = true
            for (k in 1..p) {
                if (candles[i - k].high >= h || candles[i + k].high > h) isH = false
                if (candles[i - k].low <= l || candles[i + k].low < l) isL = false
            }
            val zonePad = atr * 0.22
            if (isH) highs += PlaybookSwingZone(i, h, true, h - zonePad, h + zonePad * 0.5)
            if (isL) lows += PlaybookSwingZone(i, l, false, l - zonePad * 0.5, l + zonePad)
        }
        val swingZones = (highs.takeLast(4) + lows.takeLast(4)).sortedBy { it.index }

        // 1b. Line-chart close-price S/R cluster levels (levels interacted >= 3 times)
        val windowCloses = candles.subList(lookbackStart, candles.size)
        val clusterTol = (atr * 0.35).coerceAtLeast(1e-6)
        val closeBuckets = mutableListOf<MutableList<Double>>()
        windowCloses.forEach { bar ->
            val match = closeBuckets.firstOrNull { bucket -> abs(bucket.average() - bar.close) <= clusterTol }
            if (match != null) match += bar.close else closeBuckets += mutableListOf(bar.close)
        }
        val lastClose = candles[lastIdx].close
        val lineChartSrLevels = closeBuckets
            .filter { it.size >= 3 }
            .sortedByDescending { it.size }
            .take(3)
            .map { bucket ->
                val avgP = bucket.average()
                PlaybookLineSrLevel(
                    price = avgP,
                    touchCount = bucket.size,
                    isResistanceBias = avgP >= lastClose
                )
            }

        // Previous-day PDH / PDL (grouped by UTC/local calendar date of candle timestamp)
        val byDate = candles.groupBy { it.timestamp.atZone(java.time.ZoneId.of("Asia/Kolkata")).toLocalDate() }
        val sortedDates = byDate.keys.sorted()
        val prevDayBars = if (sortedDates.size >= 2) byDate[sortedDates[sortedDates.size - 2]] else null
        val pdh = prevDayBars?.maxOfOrNull { it.high }
        val pdl = prevDayBars?.minOfOrNull { it.low }

        // 2. Parallel Channel + Rising/Falling Wedge (5+ touch points)
        var channel: PlaybookTrendChannel? = null
        var wedge: PlaybookTrendChannel? = null
        if (highs.size >= 2 && lows.size >= 2) {
            val h1 = highs[highs.size - 2]
            val h2 = highs.last()
            val l1 = lows[lows.size - 2]
            val l2 = lows.last()
            if (h2.index > h1.index && l2.index > l1.index) {
                val uSlope = (h2.price - h1.price) / (h2.index - h1.index).toDouble()
                val lSlope = (l2.price - l1.price) / (l2.index - l1.index).toDouble()
                val sIdx = min(h1.index, l1.index)
                val eIdx = lastIdx
                val uStart = h1.price + uSlope * (sIdx - h1.index)
                val uEnd = h1.price + uSlope * (eIdx - h1.index)
                val lStart = l1.price + lSlope * (sIdx - l1.index)
                val lEnd = l1.price + lSlope * (eIdx - l1.index)
                val avgSlope = (uSlope + lSlope) * 0.5
                val slopeDiff = abs(uSlope - lSlope)
                val isAscending = avgSlope > 0.0

                // Count touch points across recent highs/lows
                var touches = 0
                highs.takeLast(5).forEach { sw ->
                    val line = h1.price + uSlope * (sw.index - h1.index)
                    if (abs(sw.price - line) <= atr * 0.85) touches++
                }
                lows.takeLast(5).forEach { sw ->
                    val line = l1.price + lSlope * (sw.index - l1.index)
                    if (abs(sw.price - line) <= atr * 0.85) touches++
                }

                // Fib levels from swing leg (Pick Your Trade & Technical Analysis 2.0)
                val legHi = max(h1.price, h2.price)
                val legLo = min(l1.price, l2.price)
                val legSpan = (legHi - legLo).coerceAtLeast(atr)
                val fibs = if (isAscending) {
                    listOf(
                        "0.382" to (legHi - legSpan * 0.382),
                        "0.5" to (legHi - legSpan * 0.5),
                        "0.618" to (legHi - legSpan * 0.618),
                        "-0.27" to (legHi + legSpan * 0.27),
                        "-0.618" to (legHi + legSpan * 0.618),
                        "-1.0" to (legHi + legSpan)
                    )
                } else {
                    listOf(
                        "0.382" to (legLo + legSpan * 0.382),
                        "0.5" to (legLo + legSpan * 0.5),
                        "0.618" to (legLo + legSpan * 0.618),
                        "0.786" to (legLo + legSpan * 0.786),
                        "-0.27" to (legLo - legSpan * 0.27),
                        "-0.618" to (legLo - legSpan * 0.618)
                    )
                }

                // Rising wedge = both sloping up & converging (uSlope < lSlope)
                // Falling wedge = both sloping down & converging (uSlope < lSlope numerically negative steeper)
                val converging = (uSlope > 0 && lSlope > 0 && lSlope > uSlope * 1.15) ||
                    (uSlope < 0 && lSlope < 0 && uSlope < lSlope * 1.15)
                val baseHeight = abs(uStart - lStart).coerceAtLeast(atr)

                var boIdx: Int? = null
                var boBull: Boolean? = null
                for (j in max(h2.index, l2.index) + 1..lastIdx) {
                    val uAt = h1.price + uSlope * (j - h1.index)
                    val lAt = l1.price + lSlope * (j - l1.index)
                    if (candles[j].close > uAt + atr * 0.15) {
                        boIdx = j; boBull = true; break
                    } else if (candles[j].close < lAt - atr * 0.15) {
                        boIdx = j; boBull = false; break
                    }
                }
                val measuredTarget = boIdx?.let {
                    val ref = candles[it].close
                    if (boBull == true) ref + baseHeight else ref - baseHeight
                }

                val built = PlaybookTrendChannel(
                    startIndex = sIdx,
                    endIndex = eIdx,
                    upperStartPrice = uStart,
                    upperEndPrice = uEnd,
                    lowerStartPrice = lStart,
                    lowerEndPrice = lEnd,
                    isAscending = isAscending,
                    isWedge = converging && touches >= 5,
                    touchCount = touches,
                    breakoutIndex = boIdx,
                    breakoutBullish = boBull,
                    measuredMoveTarget = measuredTarget,
                    fibLevels = fibs
                )
                if (converging && touches >= 5 && slopeDiff > 0.0) {
                    wedge = built
                } else {
                    channel = built
                }
            }
        }

        val markers = mutableListOf<PlaybookMarker>()
        val signals = mutableListOf<PlaybookSignal>()
        val breakers = mutableListOf<PlaybookBreakerBlock>()

        fun addSig(
            kind: PlaybookSetupKind,
            idx: Int,
            isLong: Boolean,
            entry: Double,
            sl: Double,
            t1: Double,
            t2: Double,
            confluences: Int,
            reasons: String,
            immediateRebalance: Boolean = false,
            sessionTpPrice: Double? = null,
            sessionTpLabel: String? = null
        ) {
            val risk = abs(entry - sl)
            if (risk <= 1e-6 || !entry.isFinite() || !sl.isFinite() || !t1.isFinite()) return
            val score = (58 + confluences * 9 + (if (idx >= lastIdx - 3) 6 else 0) + (if (immediateRebalance) 4 else 0)).coerceIn(55, 98)
            val grade = when {
                score >= 85 -> "A+"
                score >= 74 -> "A"
                else -> "B"
            }
            signals += PlaybookSignal(
                id = "${kind.name}_${idx}_${if (isLong) "L" else "S"}",
                kind = kind,
                index = idx,
                isLong = isLong,
                entryPrice = entry,
                stopLoss = sl,
                target1 = t1,
                target2 = t2,
                grade = grade,
                score = score,
                confluenceCount = confluences,
                reasons = reasons,
                immediateRebalance = immediateRebalance,
                sessionTpPrice = sessionTpPrice,
                sessionTpLabel = sessionTpLabel
            )
        }

        // 3. Breaker Blocks (+BB / -BB): failed Order Blocks closed decisively through
        smc.zones.filter { it.kind == ZoneKind.DEMAND_OB || it.kind == ZoneKind.SUPPLY_OB }
            .takeLast(12)
            .forEach { ob ->
                val wasBull = ob.kind == ZoneKind.DEMAND_OB
                for (j in (ob.originIndex + 2)..lastIdx) {
                    val c = candles[j]
                    val flipped = if (wasBull) c.close < ob.bottom - atr * 0.1 else c.close > ob.top + atr * 0.1
                    if (flipped) {
                        val bb = PlaybookBreakerBlock(
                            startIndex = ob.originIndex,
                            flipIndex = j,
                            low = ob.bottom,
                            high = ob.top,
                            isBullish = !wasBull
                        )
                        breakers += bb
                        markers += PlaybookMarker(j, if (bb.isBullish) bb.low else bb.high, "MSS", bb.isBullish)
                        if (j >= lastIdx - 18) {
                            val entry = if (bb.isBullish) bb.high else bb.low
                            val sl = if (bb.isBullish) bb.low - atr * 0.5 else bb.high + atr * 0.5
                            val risk = abs(entry - sl).coerceAtLeast(atr * 0.4)
                            // Immediate Rebalance check: next 1-2 bars swiftly re-test the breaker band
                            val immRebal = (j + 1..min(j + 2, lastIdx)).any { k ->
                                val bar = candles[k]
                                bar.low <= bb.high && bar.high >= bb.low
                            }
                            val sessTp = if (bb.isBullish) pdh?.takeIf { it > entry } else pdl?.takeIf { it < entry }
                            val sessLbl = if (sessTp != null) (if (bb.isBullish) "PDH TP" else "PDL TP") else null
                            val extra = buildString {
                                append(if (bb.isBullish) "+BB" else "-BB")
                                append(" flip after MSS")
                                if (immRebal) append(" · Imm. Rebal")
                                if (sessLbl != null) append(" · $sessLbl")
                            }
                            addSig(
                                kind = PlaybookSetupKind.BREAKER_BLOCK,
                                idx = j,
                                isLong = bb.isBullish,
                                entry = entry,
                                sl = sl,
                                t1 = if (bb.isBullish) entry + risk * 2.0 else entry - risk * 2.0,
                                t2 = sessTp ?: if (bb.isBullish) entry + risk * 3.0 else entry - risk * 3.0,
                                confluences = if (immRebal) 4 else 3,
                                reasons = extra,
                                immediateRebalance = immRebal,
                                sessionTpPrice = sessTp,
                                sessionTpLabel = sessLbl
                            )
                        }
                        break
                    }
                }
            }

        // 4. Inducement (IDM) & Order Flow (OF) markers
        val recentLow = lows.lastOrNull()
        val recentHigh = highs.lastOrNull()
        if (recentLow != null && recentLow.index < lastIdx) {
            for (j in (recentLow.index + 2)..lastIdx) {
                if (candles[j].low < recentLow.price && candles[j].close > recentLow.price) {
                    markers += PlaybookMarker(j, candles[j].low, "IDM", true)
                    break
                }
            }
        }
        if (recentHigh != null && recentHigh.index < lastIdx) {
            for (j in (recentHigh.index + 2)..lastIdx) {
                if (candles[j].high > recentHigh.price && candles[j].close < recentHigh.price) {
                    markers += PlaybookMarker(j, candles[j].high, "IDM", false)
                    break
                }
            }
        }
        smc.structureBreaks.takeLast(3).forEach { st ->
            markers += PlaybookMarker(st.index, st.level, "OF", st.bullish)
        }

        // 5. Fill FVG to Order Block confluence
        val activeObs = smc.zones.filter { it.isActive && (it.kind == ZoneKind.DEMAND_OB || it.kind == ZoneKind.SUPPLY_OB) }
        refinedShorts.activeFvgs.takeLast(6).forEach { fvg ->
            val matchingOb = activeObs.firstOrNull { ob ->
                val sameSide = (fvg.isBullish && ob.kind == ZoneKind.DEMAND_OB) ||
                    (!fvg.isBullish && ob.kind == ZoneKind.SUPPLY_OB)
                val closeGap = if (fvg.isBullish) {
                    fvg.low >= ob.bottom - atr * 0.5 && fvg.low <= ob.top + atr * 1.4
                } else {
                    fvg.high <= ob.top + atr * 0.5 && fvg.high >= ob.bottom - atr * 1.4
                }
                sameSide && closeGap
            }
            if (matchingOb != null) {
                val entry = if (fvg.isBullish) matchingOb.top else matchingOb.bottom
                val sl = if (fvg.isBullish) matchingOb.bottom - atr * 0.4 else matchingOb.top + atr * 0.4
                val risk = abs(entry - sl).coerceAtLeast(atr * 0.4)
                val immRebal = (fvg.startIndex + 1..min(fvg.startIndex + 2, lastIdx)).any { k ->
                    val bar = candles[k]
                    bar.low <= fvg.high && bar.high >= fvg.low
                }
                val sessTp = if (fvg.isBullish) pdh?.takeIf { it > entry } else pdl?.takeIf { it < entry }
                val sessLbl = if (sessTp != null) (if (fvg.isBullish) "PDH TP" else "PDL TP") else null
                val note = buildString {
                    append("${fvg.kind.shortLabel} resting above/below active OB")
                    if (immRebal) append(" · Imm. Rebal")
                    if (sessLbl != null) append(" · $sessLbl")
                }
                addSig(
                    kind = PlaybookSetupKind.FILL_FVG_TO_OB,
                    idx = fvg.startIndex,
                    isLong = fvg.isBullish,
                    entry = entry,
                    sl = sl,
                    t1 = if (fvg.isBullish) entry + risk * 2.2 else entry - risk * 2.2,
                    t2 = sessTp ?: if (fvg.isBullish) entry + risk * 3.2 else entry - risk * 3.2,
                    confluences = if (immRebal) 5 else 4,
                    reasons = note,
                    immediateRebalance = immRebal,
                    sessionTpPrice = sessTp,
                    sessionTpLabel = sessLbl
                )
            }
        }

        // 6. Multiple Confluences (>=3: trendline/channel + S/R + engulfing candle)
        for (i in max(lookbackStart + 5, lastIdx - 12)..lastIdx) {
            val prev = candles[i - 1]
            val cur = candles[i]
            val bullEngulf = prev.close < prev.open && cur.close > cur.open &&
                cur.close >= prev.open && cur.open <= prev.close
            val bearEngulf = prev.close > prev.open && cur.close < cur.open &&
                cur.close <= prev.open && cur.open >= prev.close
            if (!bullEngulf && !bearEngulf) continue

            val hits = mutableListOf<String>()
            hits += if (bullEngulf) "Bull Engulf" else "Bear Engulf"
            val nearSr = swingZones.any { z ->
                (cur.low <= z.zoneHigh && cur.high >= z.zoneLow) && (z.isHigh == bearEngulf)
            }
            if (nearSr) hits += "S/R Zone"
            val refCh = channel ?: wedge
            if (refCh != null && refCh.endIndex >= refCh.startIndex) {
                val frac = ((i - refCh.startIndex).toDouble() / max(1, refCh.endIndex - refCh.startIndex)).coerceIn(0.0, 1.2)
                val lo = refCh.lowerStartPrice + (refCh.lowerEndPrice - refCh.lowerStartPrice) * frac
                val hi = refCh.upperStartPrice + (refCh.upperEndPrice - refCh.upperStartPrice) * frac
                if (bullEngulf && abs(cur.low - lo) <= atr * 1.1) hits += "Trendline 3rd Touch"
                if (bearEngulf && abs(cur.high - hi) <= atr * 1.1) hits += "Trendline 3rd Touch"
            }
            val sweptRecently = sixLiq.levels.any { it.isSwept && it.sweepIndex != null && i - it.sweepIndex in 0..3 }
            if (sweptRecently) hits += "Liq Sweep"

            if (hits.size >= 3) {
                val entry = cur.close
                val sl = if (bullEngulf) min(cur.low, prev.low) - atr * 0.25 else max(cur.high, prev.high) + atr * 0.25
                val risk = abs(entry - sl).coerceAtLeast(atr * 0.35)
                addSig(
                    kind = PlaybookSetupKind.CONFLUENCE_3PLUS,
                    idx = i,
                    isLong = bullEngulf,
                    entry = entry,
                    sl = sl,
                    t1 = if (bullEngulf) entry + risk * 2.0 else entry - risk * 2.0,
                    t2 = if (bullEngulf) entry + risk * 3.0 else entry - risk * 3.0,
                    confluences = hits.size,
                    reasons = hits.joinToString(" + ")
                )
            }
        }

        // 7. Drop-Base-Rally / Rally-Base-Drop + Fakeout S/D
        smc.zones.filter { it.kind == ZoneKind.DEMAND_BASE || it.kind == ZoneKind.SUPPLY_BASE }
            .takeLast(6)
            .forEach { base ->
                val isDemand = base.kind == ZoneKind.DEMAND_BASE
                for (j in max(base.originIndex + 3, lastIdx - 15)..lastIdx) {
                    val c = candles[j]
                    val fakeout = if (isDemand) {
                        c.low < base.top && c.close > base.top && c.close > c.open
                    } else {
                        c.high > base.bottom && c.close < base.bottom && c.close < c.open
                    }
                    if (fakeout) {
                        val sl = if (isDemand) min(c.low, base.bottom) - atr * 0.25 else max(c.high, base.top) + atr * 0.25
                        val risk = abs(c.close - sl).coerceAtLeast(atr * 0.35)
                        addSig(
                            kind = PlaybookSetupKind.DBR_RBD_FAKEOUT,
                            idx = j,
                            isLong = isDemand,
                            entry = c.close,
                            sl = sl,
                            t1 = if (isDemand) c.close + risk * 2.2 else c.close - risk * 2.2,
                            t2 = if (isDemand) c.close + risk * 3.2 else c.close - risk * 3.2,
                            confluences = 3,
                            reasons = "${if (isDemand) "DBR" else "RBD"} base + fakeout reclaim"
                        )
                        markers += PlaybookMarker(j, if (isDemand) c.low else c.high, "TRAP", isDemand)
                        break
                    }
                }
            }

        // 8. Wedge breakout with measured move target
        wedge?.let { w ->
            val boIdx = w.breakoutIndex
            val boBull = w.breakoutBullish
            val tgt = w.measuredMoveTarget
            if (boIdx != null && boBull != null && tgt != null && boIdx >= lastIdx - 16) {
                val entry = candles[boIdx].close
                val sl = if (boBull) candles[boIdx].low - atr * 0.5 else candles[boIdx].high + atr * 0.5
                val risk = abs(entry - sl).coerceAtLeast(atr * 0.5)
                val t1 = if (boBull) entry + risk * 1.6 else entry - risk * 1.6
                addSig(
                    kind = PlaybookSetupKind.WEDGE_BREAKOUT,
                    idx = boIdx,
                    isLong = boBull,
                    entry = entry,
                    sl = sl,
                    t1 = t1,
                    t2 = tgt,
                    confluences = 3,
                    reasons = "${if (boBull) "Falling" else "Rising"} wedge (${w.touchCount} touches) · measured move"
                )
            }
        }

        // 9. False Breakout Trap reversal at swing S/R
        for (i in max(lookbackStart + 6, lastIdx - 10)..lastIdx) {
            val c = candles[i]
            val sweptHigh = highs.lastOrNull { it.index < i - 1 && c.high > it.price && c.close < it.price }
            val sweptLow = lows.lastOrNull { it.index < i - 1 && c.low < it.price && c.close > it.price }
            if (sweptHigh != null && c.close < c.open) {
                val sl = c.high + atr * 0.25
                val risk = abs(sl - c.close).coerceAtLeast(atr * 0.35)
                addSig(
                    kind = PlaybookSetupKind.FALSE_BREAKOUT_TRAP,
                    idx = i,
                    isLong = false,
                    entry = c.close,
                    sl = sl,
                    t1 = c.close - risk * 2.0,
                    t2 = c.close - risk * 3.0,
                    confluences = 3,
                    reasons = "False breakout above R + bearish reject"
                )
                break
            } else if (sweptLow != null && c.close > c.open) {
                val sl = c.low - atr * 0.25
                val risk = abs(c.close - sl).coerceAtLeast(atr * 0.35)
                addSig(
                    kind = PlaybookSetupKind.FALSE_BREAKOUT_TRAP,
                    idx = i,
                    isLong = true,
                    entry = c.close,
                    sl = sl,
                    t1 = c.close + risk * 2.0,
                    t2 = c.close + risk * 3.0,
                    confluences = 3,
                    reasons = "False breakdown below S + bullish reclaim"
                )
                break
            }
        }

        // 10. DaCeS-ymWGI: First Confirmation Close Gate (FVG/Sweep + BOS/CHoCH + First Close in direction)
        refinedShorts.latestSweep?.let { sw ->
            val waitStart = (sw.index + 1).coerceAtMost(lastIdx)
            val waitEnd = min(lastIdx, sw.index + 5)
            for (j in waitStart..waitEnd) {
                val cur = candles[j]
                val prev = candles[j - 1]
                val confirmedClose = if (sw.isLong) {
                    cur.close > cur.open && cur.close > prev.high
                } else {
                    cur.close < cur.open && cur.close < prev.low
                }
                if (confirmedClose) {
                    val hasFvg = refinedShorts.fvgs.any { it.isBullish == sw.isLong && abs(it.startIndex - j) <= 12 }
                    val hasBos = smc.structureBreaks.any {
                        it.bullish == sw.isLong && abs(it.index - j) <= 16
                    }
                    val confCount = 2 + (if (hasFvg) 1 else 0) + (if (hasBos) 1 else 0)
                    val sl = if (sw.isLong) min(sw.stopLoss, cur.low - atr * 0.2) else max(sw.stopLoss, cur.high + atr * 0.2)
                    val risk = abs(cur.close - sl).coerceAtLeast(atr * 0.35)
                    addSig(
                        kind = PlaybookSetupKind.FIRST_CONFIRM_CLOSE,
                        idx = j,
                        isLong = sw.isLong,
                        entry = cur.close,
                        sl = sl,
                        t1 = if (sw.isLong) cur.close + risk * 2.0 else cur.close - risk * 2.0,
                        t2 = if (sw.isLong) cur.close + risk * 3.0 else cur.close - risk * 3.0,
                        confluences = confCount,
                        reasons = "Sweep (${sw.sourceLabel})${if (hasFvg) " + FVG" else ""}${if (hasBos) " + BOS" else ""} + 1st ${if (sw.isLong) "Bull" else "Bear"} Close"
                    )
                    break
                }
            }
        }

        // 11. Channel / Fib pullback ("Pick Your Trade": 38.2% or 78.6% pullback)
        channel?.let { ch ->
            val lastClose = candles.last().close
            val fibHit = ch.fibLevels.firstOrNull { (lbl, px) ->
                (lbl == "0.382" || lbl == "0.5" || lbl == "0.618" || lbl == "0.786") &&
                    abs(lastClose - px) <= atr * 0.55
            }
            if (fibHit != null) {
                val isLong = ch.isAscending
                val sl = if (isLong) lastClose - atr * 1.1 else lastClose + atr * 1.1
                val risk = abs(lastClose - sl)
                addSig(
                    kind = PlaybookSetupKind.CHANNEL_PULLBACK,
                    idx = lastIdx,
                    isLong = isLong,
                    entry = lastClose,
                    sl = sl,
                    t1 = if (isLong) lastClose + risk * 2.0 else lastClose - risk * 2.0,
                    t2 = if (isLong) lastClose + risk * 3.0 else lastClose - risk * 3.0,
                    confluences = 3,
                    reasons = "${if (isLong) "Ascending" else "Descending"} channel + ${fibHit.first} Fib pullback"
                )
            }
        }

        return SmcPlaybookSnapshot(
            swingZones = swingZones,
            lineChartSrLevels = lineChartSrLevels,
            channel = channel,
            wedge = wedge,
            breakers = breakers.takeLast(6),
            markers = markers.distinctBy { "${it.index}_${it.label}" }.takeLast(14),
            signals = signals.distinctBy { it.kind }.sortedByDescending { it.score },
            pdh = pdh,
            pdl = pdl
        )
    }

    fun computeDoublePoc(
        candles: List<Candle>,
        footprint: TradingViewFootprintSnapshot
    ): DoublePocBalanceSnapshot {
        if (candles.size < 10) return DoublePocBalanceSnapshot()
        val window = candles.takeLast(min(candles.size, 120))
        val tpo = ProfileCalculator.computeMarketProfileTpo(window, rowCount = 24)
        val vp = VolumeDeltaHeatmapEngine.computeDualSpineProfile(
            candles = window,
            footprint = footprint,
            startIdx = 0,
            endIdxExclusive = window.size,
            binCount = 24
        )
        if (tpo.rows.isEmpty() || !vp.hasData) return DoublePocBalanceSnapshot()

        val tpoPoc = tpo.pocPrice?.toDouble() ?: return DoublePocBalanceSnapshot()
        val volPoc = vp.pocPrice
        val mid = ((tpoPoc + volPoc) * 0.5).coerceAtLeast(1e-6)
        val span = (vp.priceHigh - vp.priceLow).coerceAtLeast(1e-6)
        val binTol = span / 24.0 * 1.5
        val diff = abs(tpoPoc - volPoc)
        val distPct = (diff / mid) * 100.0
        val isDouble = diff <= binTol || distPct <= 0.15

        return DoublePocBalanceSnapshot(
            tpoPocPrice = tpoPoc,
            volPocPrice = volPoc,
            distancePct = distPct,
            isDoublePoc = isDouble,
            balancePrice = mid,
            hasData = true,
            isVolumeEstimated = vp.isEstimated,
            note = if (isDouble) {
                "2×POC Balance (TPO≈VOL): expect sweep/breakout, not guaranteed reversal"
            } else {
                "Split POC (${String.format(Locale.US, "%.2f%%", distPct)} apart): directional imbalance"
            }
        )
    }

    fun computeMultiTfProfile(
        candles: List<Candle>,
        htfCandles: List<HtfCandle>,
        higherTimeframe: Timeframe?,
        timeframe: Timeframe
    ): MultiTfProfileSnapshot {
        val source = if (htfCandles.size >= 4) {
            htfCandles.takeLast(30).map { it.candle }
        } else {
            candles.takeLast(min(candles.size, 240))
        }
        if (source.size < 4) return MultiTfProfileSnapshot()
        val pLow = source.minOf { it.low }
        val pHigh = source.maxOf { it.high }
        val span = pHigh - pLow
        if (span <= 1e-9) return MultiTfProfileSnapshot()

        val hasVol = source.any { it.volume > 0.0 }
        val binCount = 24
        val step = span / binCount
        val vols = DoubleArray(binCount)
        source.forEach { c ->
            val v = if (hasVol) c.volume.coerceAtLeast(0.0) else 1.0
            val lo = ((c.low - pLow) / step).toInt().coerceIn(0, binCount - 1)
            val hi = ((c.high - pLow) / step).toInt().coerceIn(lo, binCount - 1)
            val share = v / (hi - lo + 1)
            for (b in lo..hi) vols[b] += share
        }
        val total = vols.sum()
        if (total <= 0.0) return MultiTfProfileSnapshot()

        val pocIdx = vols.indices.maxByOrNull { vols[it] } ?: 0
        var vaVol = vols[pocIdx]
        var loIdx = pocIdx
        var hiIdx = pocIdx
        val target = total * 0.70
        while (vaVol < target && (loIdx > 0 || hiIdx < binCount - 1)) {
            val left = if (loIdx > 0) vols[loIdx - 1] else -1.0
            val right = if (hiIdx < binCount - 1) vols[hiIdx + 1] else -1.0
            if (right >= left && hiIdx < binCount - 1) {
                hiIdx++
                vaVol += vols[hiIdx]
            } else if (loIdx > 0) {
                loIdx--
                vaVol += vols[loIdx]
            } else break
        }
        val maxV = vols.maxOrNull() ?: 0.0
        val bins = (0 until binCount).map { i ->
            MultiTfProfileBin(
                priceLow = pLow + i * step,
                priceHigh = pLow + (i + 1) * step,
                volume = vols[i],
                inValueArea = i in loIdx..hiIdx,
                isPoc = i == pocIdx
            )
        }
        val htfLabel = higherTimeframe?.label ?: when (timeframe) {
            Timeframe.M1, Timeframe.M3 -> "15m"
            Timeframe.M5 -> "1H"
            Timeframe.M15 -> "4H"
            else -> "HTF"
        }
        return MultiTfProfileSnapshot(
            htfLabel = htfLabel,
            bins = bins,
            priceLow = pLow,
            priceHigh = pHigh,
            pocPrice = pLow + (pocIdx + 0.5) * step,
            vahPrice = pLow + (hiIdx + 1.0) * step,
            valPrice = pLow + loIdx * step,
            maxVolume = maxV,
            isEstimated = !hasVol
        )
    }

    fun computeCvdVwapTraps(
        candles: List<Candle>,
        cumulativeDelta: List<Double>,
        vwap: List<VwapPoint?>,
        footprint: TradingViewFootprintSnapshot
    ): CvdVwapTrapSnapshot {
        if (candles.size < 16 || cumulativeDelta.size != candles.size) return CvdVwapTrapSnapshot()
        val isEst = footprint.latestBar?.isEstimated != false
        val atr = TechnicalIndicators.atr(candles, 14).lastOrNull()?.takeIf { it > 0.0 }
            ?: candles.takeLast(14).map { it.high - it.low }.average().coerceAtLeast(1e-6)
        val lookback = 5
        val out = mutableListOf<CvdVwapTrapSignal>()
        val start = max(lookback + 2, candles.size - 40)

        for (i in start until candles.size) {
            val c = candles[i]
            val pPrev = candles[i - lookback].close
            val dChange = cumulativeDelta[i] - cumulativeDelta[i - lookback]
            val vPoint = vwap.getOrNull(i)?.vwap
            val priceUp = c.close > pPrev + atr * 0.35
            val priceDown = c.close < pPrev - atr * 0.35
            val cvdDown = dChange < 0.0
            val cvdUp = dChange > 0.0

            val kind = when {
                vPoint != null && c.high > vPoint && c.close < vPoint && cvdDown -> CvdTrapKind.VWAP_REJECT_BEAR
                vPoint != null && c.low < vPoint && c.close > vPoint && cvdUp -> CvdTrapKind.VWAP_RECLAIM_BULL
                priceUp && cvdDown -> CvdTrapKind.BOUNCE_TRAP_BEAR
                priceDown && cvdUp -> CvdTrapKind.ABSORPTION_BULL
                else -> null
            } ?: continue

            // Deduplicate consecutive bars of same kind
            if (out.lastOrNull()?.let { it.kind == kind && i - it.index < 4 } == true) continue

            val sl = if (kind.isBullish) c.low - atr * 0.5 else c.high + atr * 0.5
            val risk = abs(c.close - sl).coerceAtLeast(atr * 0.4)
            val t1 = if (kind.isBullish) c.close + risk * 2.0 else c.close - risk * 2.0
            val src = if (isEst) "EST" else "TICK"
            out += CvdVwapTrapSignal(
                index = i,
                kind = kind,
                price = c.close,
                vwap = vPoint,
                cvdDeltaChange = dChange,
                isEstimated = isEst,
                stopLoss = sl,
                target1 = t1,
                summary = "${kind.label} ($src Δ ${String.format(Locale.US, "%+.0f", dChange)})"
            )
        }
        return CvdVwapTrapSnapshot(signals = out.takeLast(8), isEstimated = isEst)
    }
}
