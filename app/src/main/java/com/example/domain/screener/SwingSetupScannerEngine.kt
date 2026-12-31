package com.example.domain.screener

import java.util.Locale
import kotlin.math.abs

/**
 * 11 classic read-only swing-trading setup scanners evaluated transparently from daily OHLCV
 * bars (and optional Nifty 50 benchmark bars for RS-line checks).
 *
 * Strictly isolated from intraday signals, paper trades, orders, alerts, and brokers.
 */
enum class SwingSetupTag(
    val label: String,
    val shortLabel: String,
    val description: String
) {
    DARVAS_BOX_BREAKOUT(
        label = "Darvas box breakouts",
        shortLabel = "Darvas Box",
        description = "Closed above a Darvas box top in the last 5 sessions, with strong RS."
    ),
    INSIDE_DARVAS_BOX(
        label = "Inside a Darvas box",
        shortLabel = "Inside Box",
        description = "In a complete box ≤ 15% tall, price within 5% of the top."
    ),
    VCP_SETUP(
        label = "VCP setups",
        shortLabel = "VCP",
        description = "Volatility contracting from base to base, with the right edge tightening."
    ),
    CUP_WITH_HANDLE(
        label = "Cup with handle",
        shortLabel = "Cup & Handle",
        description = "A rounded base followed by a small pullback before the pivot."
    ),
    POCKET_PIVOT(
        label = "Pocket pivots",
        shortLabel = "Pocket Pivot",
        description = "Up days on volume that beats the biggest down-day volume of recent sessions."
    ),
    TIGHT_WEEKS(
        label = "Tight weeks",
        shortLabel = "Tight Weeks",
        description = "3+ weekly closes within 1.5% of each other, above the 50 DMA."
    ),
    MULTI_YEAR_BREAKOUT(
        label = "Multi-year breakout",
        shortLabel = "Multi-Yr BO",
        description = "Clearing a long-term resistance ceiling across available history."
    ),
    NEAR_BREAKOUT(
        label = "Near breakout",
        shortLabel = "Near BO",
        description = "Strong stocks trading within a few percent of their highs."
    ),
    RS_LINE_NEW_HIGH(
        label = "RS line new highs",
        shortLabel = "RS New High",
        description = "The RS line making fresh highs before price does."
    ),
    TREND_TEMPLATE_LEADER(
        label = "Trend template leaders",
        shortLabel = "Trend Leader",
        description = "Stocks meeting the classic trend-template checks."
    ),
    JUST_ENTERED_STAGE_2(
        label = "Just entered Stage 2",
        shortLabel = "Stage 2",
        description = "Names turning from basing to an early uptrend."
    )
}

data class ReturnSnapshot(
    val d1Pct: Double? = null,
    val w1Pct: Double? = null,
    val m1Pct: Double? = null,
    val m3Pct: Double? = null,
    val m6Pct: Double? = null,
    val m9Pct: Double? = null,
    val ytdPct: Double? = null,
    val y1Pct: Double? = null
) {
    /** Equal-weighted 1M / 3M / 6M / 12M return composite used for 1–99 Momentum ranking. */
    val weightedMomentumRaw: Double?
        get() {
            val parts = listOfNotNull(
                m1Pct?.let { it to 0.25 },
                m3Pct?.let { it to 0.25 },
                m6Pct?.let { it to 0.25 },
                y1Pct?.let { it to 0.25 }
            )
            if (parts.isEmpty()) return null
            val wSum = parts.sumOf { it.second }
            return parts.sumOf { it.first * it.second } / wSum
        }

    /** Weighted 3M (40%) + 6M (20%) + 9M (20%) + 12M (20%) composite return for RS Rating. */
    val weightedRsReturnRaw: Double?
        get() {
            val parts = listOfNotNull(
                m3Pct?.let { it to 0.40 },
                m6Pct?.let { it to 0.20 },
                m9Pct?.let { it to 0.20 },
                y1Pct?.let { it to 0.20 }
            )
            if (parts.isEmpty()) return m1Pct
            val wSum = parts.sumOf { it.second }
            return parts.sumOf { it.first * it.second } / wSum
        }
}

data class CupHandleMetadata(
    val cupDepthPct: Double,
    val handleDepthPct: Double,
    val pivotPrice: Double,
    val daysSinceBreakout: Int? = null,
    val matchScore: Int
)

data class DarvasBoxMetadata(
    val boxTop: Double,
    val boxHeightPct: Double,
    val daysSinceBreakout: Int? = null
)

data class SwingSetupResult(
    val tag: SwingSetupTag,
    val matched: Boolean,
    val available: Boolean = true,
    val detail: String
)

data class SwingSetupScan(
    val vcp: VcpEvaluation,
    val results: List<SwingSetupResult>,
    val hasBenchmarkRs: Boolean,
    val barCount: Int,
    val returns: ReturnSnapshot = ReturnSnapshot(),
    val avgTurnoverCr20d: Double? = null,
    val statusTags: List<String> = emptyList(),
    val pivotPrice: Double? = null,
    val pivotDistPct: Double? = null,
    val pivotLabel: String = "Pivot",
    val above20Dma: Boolean? = null,
    val above50Dma: Boolean? = null,
    val above200Dma: Boolean? = null,
    val near52wHigh: Boolean = false,
    val rsRawVsBench: Double? = null,
    val momentumScore: Int? = null,
    val rsRating: Int? = null,
    val cupHandleMeta: CupHandleMetadata? = null,
    val darvasMeta: DarvasBoxMetadata? = null
) {
    val matchedTags: Set<SwingSetupTag> =
        results.filter { it.matched }.mapTo(LinkedHashSet()) { it.tag }

    val matchedResults: List<SwingSetupResult> =
        results.filter { it.matched }

    val matchedCount: Int
        get() = matchedResults.size

    val isLiquid: Boolean
        get() = avgTurnoverCr20d == null || avgTurnoverCr20d >= 1.0

    fun matches(tag: SwingSetupTag): Boolean = tag in matchedTags
}

object SwingSetupScannerEngine {

    private const val MIN_BARS_DARVAS = 35
    private const val MIN_BARS_CUP = 60
    private const val MIN_BARS_POCKET = 15
    private const val MIN_BARS_TIGHT_WEEKS = 50
    private const val MIN_BARS_MULTI_YEAR = 120
    private const val MIN_BARS_NEAR_BO = 50
    private const val MIN_BARS_RS = 50
    private const val MIN_BARS_TREND = 200
    private const val MIN_BARS_STAGE2 = 180

    fun evaluate(
        stockBars: List<DailyOhlcvBar>,
        benchmarkBars: List<DailyOhlcvBar> = emptyList()
    ): SwingSetupScan {
        val bars = stockBars.filter {
            it.high.isFinite() && it.low.isFinite() && it.close.isFinite() &&
                it.high > 0.0 && it.low > 0.0 && it.close > 0.0 && it.high >= it.low
        }
        val bench = benchmarkBars.filter {
            it.close.isFinite() && it.close > 0.0
        }

        val vcp = VcpPatternEngine.evaluate(bars)
        val rsSeries = buildRsSeries(bars, bench)
        val hasBenchmark = rsSeries.size >= MIN_BARS_RS

        val closes = bars.map { it.close }
        val lastClose = closes.lastOrNull()
        val ema21 = ema(closes, 21)
        val sma20 = sma(closes, 20)
        val sma50 = sma(closes, 50)
        val sma200 = sma(closes, 200)
        val high52 = bars.maxOfOrNull { it.high }

        val above20 = if (lastClose != null && sma20 != null) lastClose >= sma20 else null
        val above50 = if (lastClose != null && sma50 != null) lastClose >= sma50 else null
        val above200 = if (lastClose != null && sma200 != null) lastClose >= sma200 else null

        val returns = computeReturns(bars)
        val avgTurnoverCr = computeAvgTurnoverCr20d(bars)
        val rsRaw = computeRsRawScore(returns, rsSeries)

        val (darvasRes, darvasMeta) = evaluateDarvasBoxWithMeta(bars, rsSeries)
        val insideBoxRes = evaluateInsideDarvasBox(bars)
        val vcpRes = evaluateVcp(vcp)
        val (cupRes, cupMeta) = evaluateCupWithHandleWithMeta(bars)
        val pocketRes = evaluatePocketPivot(bars)
        val tightWeeksRes = evaluateTightWeeks(bars)
        val multiYrRes = evaluateMultiYearBreakout(bars)
        val nearBoRes = evaluateNearBreakout(bars)
        val rsHighRes = evaluateRsLineNewHigh(bars, rsSeries)
        val trendRes = evaluateTrendTemplateLeader(bars)
        val stage2Res = evaluateJustEnteredStage2(bars)

        val results = listOf(
            darvasRes,
            insideBoxRes,
            vcpRes,
            cupRes,
            pocketRes,
            tightWeeksRes,
            multiYrRes,
            nearBoRes,
            rsHighRes,
            trendRes,
            stage2Res
        )

        val near52w = high52 != null && lastClose != null && high52 > 0.0 &&
            ((lastClose - high52) / high52) * 100.0 >= -5.0

        val tags = buildList {
            if (darvasRes.matched || multiYrRes.matched) add("Broke out")
            if (pocketRes.matched) add("Pocket pivot")
            if (high52 != null && lastClose != null) {
                val distHigh = ((lastClose - high52) / high52) * 100.0
                when {
                    distHigh >= -1.0 -> add("52w high")
                    distHigh >= -5.0 -> add("Near highs")
                }
            }
            if (ema21 != null && lastClose != null) {
                add(if (lastClose >= ema21) "Above 21 EMA" else "Below 21 EMA")
                if (((lastClose - ema21) / ema21) * 100.0 >= 12.0) add("Extended")
            }
            if (above200 == true) add("Above 200 DMA")
        }

        // Choose most actionable structural pivot (Cup > VCP > Darvas > 21 EMA pullback > 52w High)
        val (pivotPrice, pivotLabel) = when {
            cupMeta != null && cupRes.matched -> cupMeta.pivotPrice to "C&H pivot"
            vcp.pivotPrice != null && vcpRes.matched -> vcp.pivotPrice to "Base pivot"
            darvasMeta != null && darvasRes.matched -> darvasMeta.boxTop to "Box pivot"
            ema21 != null && lastClose != null && lastClose >= ema21 && ((lastClose - ema21) / ema21) * 100.0 <= 3.0 ->
                ema21 to "21 EMA pullback"
            vcp.pivotPrice != null -> vcp.pivotPrice to "Base pivot"
            else -> high52 to "52w high"
        }
        val pivotDistPct = if (lastClose != null && pivotPrice != null && pivotPrice > 0.0) {
            ((lastClose - pivotPrice) / pivotPrice) * 100.0
        } else {
            null
        }

        return SwingSetupScan(
            vcp = vcp,
            results = results,
            hasBenchmarkRs = hasBenchmark,
            barCount = bars.size,
            returns = returns,
            avgTurnoverCr20d = avgTurnoverCr,
            statusTags = tags,
            pivotPrice = pivotPrice,
            pivotDistPct = pivotDistPct,
            pivotLabel = pivotLabel,
            above20Dma = above20,
            above50Dma = above50,
            above200Dma = above200,
            near52wHigh = near52w,
            rsRawVsBench = rsRaw,
            cupHandleMeta = cupMeta,
            darvasMeta = darvasMeta
        )
    }

    /**
     * Computes 0–99 percentile Momentum Score (1M/3M/6M/12M equal weight) and RS Rating across the
     * loaded universe honestly from real OHLCV returns.
     */
    fun rankUniverse(scansBySymbol: Map<String, SwingSetupScan>): Map<String, SwingSetupScan> {
        if (scansBySymbol.isEmpty()) return scansBySymbol
        val momRanked = scansBySymbol.entries
            .mapNotNull { (k, v) -> v.returns.weightedMomentumRaw?.let { k to it } }
            .sortedBy { it.second }
        val rsRanked = scansBySymbol.entries
            .mapNotNull { (k, v) -> v.rsRawVsBench?.let { k to it } }
            .sortedBy { it.second }

        val momPct = toPercentileMap(momRanked)
        val rsPct = toPercentileMap(rsRanked)

        val out = LinkedHashMap<String, SwingSetupScan>(scansBySymbol.size)
        for ((sym, scan) in scansBySymbol) {
            out[sym] = scan.copy(
                momentumScore = momPct[sym],
                rsRating = rsPct[sym]
            )
        }
        return out
    }

    private fun toPercentileMap(sortedAsc: List<Pair<String, Double>>): Map<String, Int> {
        val n = sortedAsc.size
        if (n == 0) return emptyMap()
        if (n == 1) return mapOf(sortedAsc[0].first to 50)
        val out = HashMap<String, Int>(n)
        sortedAsc.forEachIndexed { idx, (sym, _) ->
            val pct = ((idx.toDouble() / (n - 1).toDouble()) * 98.0 + 1.0).toInt().coerceIn(1, 99)
            out[sym] = pct
        }
        return out
    }

    // 1. Darvas box breakouts
    private fun evaluateDarvasBoxWithMeta(
        bars: List<DailyOhlcvBar>,
        rsSeries: List<RsPoint>
    ): Pair<SwingSetupResult, DarvasBoxMetadata?> {
        if (bars.size < MIN_BARS_DARVAS) {
            return unavailable(SwingSetupTag.DARVAS_BOX_BREAKOUT, "Needs ≥ $MIN_BARS_DARVAS daily bars") to null
        }
        val lookback = minOf(25, bars.size - 5)
        val boxBars = bars.subList(bars.size - 5 - lookback, bars.size - 5)
        val boxTop = boxBars.maxOf { it.high }
        val boxBottom = boxBars.minOf { it.low }
        val boxHeightPct = if (boxTop > 0.0) ((boxTop - boxBottom) / boxTop) * 100.0 else 100.0
        val recent5 = bars.takeLast(5)
        val brokeOutRecently = recent5.any { it.close > boxTop } && bars.last().close > boxTop
        val firstBreakIdx = recent5.indexOfFirst { it.close > boxTop }
        val daysSinceBreakout = if (brokeOutRecently && firstBreakIdx >= 0) (recent5.size - 1 - firstBreakIdx) else null
        val tightBox = boxHeightPct in 0.5..18.0

        val high52 = bars.maxOf { it.high }
        val strongRs = if (rsSeries.size >= 40) {
            val nowRs = rsSeries.last().ratio
            val prevRs = rsSeries[rsSeries.size - 40].ratio
            nowRs >= prevRs * 1.02 && nowRs >= rsSeries.takeLast(60).maxOf { it.ratio } * 0.94
        } else {
            val refIdx = maxOf(0, bars.size - 60)
            bars.last().close >= high52 * 0.85 && bars.last().close >= bars[refIdx].close * 1.05
        }

        val matched = tightBox && brokeOutRecently && strongRs
        val pctAbove = if (boxTop > 0.0) ((bars.last().close - boxTop) / boxTop) * 100.0 else 0.0
        val rsNote = if (rsSeries.size >= 40) "RS strong" else "Price RS proxy"
        val dayNote = when (daysSinceBreakout) {
            0 -> "today"
            null -> ""
            else -> "${daysSinceBreakout}d ago"
        }
        val detail = when {
            matched -> "Box ${ScreenerFormatters.formatInrPrice(boxTop)} (+${fmt1(pctAbove)}%, $dayNote) • ${fmt1(boxHeightPct)}% box • $rsNote"
            !tightBox -> "Wide range (${fmt1(boxHeightPct)}% > 18%)"
            !brokeOutRecently -> "No close > ${ScreenerFormatters.formatInrPrice(boxTop)} in 5d"
            else -> "Broke box but RS not strong"
        }
        val meta = DarvasBoxMetadata(boxTop = boxTop, boxHeightPct = boxHeightPct, daysSinceBreakout = daysSinceBreakout)
        return SwingSetupResult(SwingSetupTag.DARVAS_BOX_BREAKOUT, matched, true, detail) to meta
    }

    // 2. Inside a Darvas box: complete box ≤ 15% tall, price within 5% of the top
    private fun evaluateInsideDarvasBox(bars: List<DailyOhlcvBar>): SwingSetupResult {
        if (bars.size < MIN_BARS_DARVAS) {
            return unavailable(SwingSetupTag.INSIDE_DARVAS_BOX, "Needs ≥ $MIN_BARS_DARVAS daily bars")
        }
        val box = bars.takeLast(minOf(25, bars.size))
        val top = box.maxOf { it.high }
        val bottom = box.minOf { it.low }
        val heightPct = if (top > 0.0) ((top - bottom) / top) * 100.0 else 100.0
        val lastClose = bars.last().close
        val distToTopPct = if (top > 0.0) ((top - lastClose) / top) * 100.0 else 100.0
        val inside = lastClose <= top && lastClose >= bottom
        val matched = inside && heightPct in 0.5..15.0 && distToTopPct in 0.0..5.0
        val detail = if (matched) {
            "${fmt1(distToTopPct)}% to box top ${ScreenerFormatters.formatInrPrice(top)} • ${fmt1(heightPct)}% tall"
        } else {
            "Box height ${fmt1(heightPct)}% • ${fmt1(distToTopPct)}% to top"
        }
        return SwingSetupResult(SwingSetupTag.INSIDE_DARVAS_BOX, matched, true, detail)
    }

    // 3. VCP setups
    private fun evaluateVcp(vcp: VcpEvaluation): SwingSetupResult {
        if (vcp.stage == VcpStage.INSUFFICIENT_DATA) {
            return unavailable(SwingSetupTag.VCP_SETUP, vcp.summaryLine)
        }
        val matched = vcp.stage == VcpStage.VCP_READY || vcp.stage == VcpStage.FORMING
        return SwingSetupResult(
            tag = SwingSetupTag.VCP_SETUP,
            matched = matched,
            available = true,
            detail = "Score ${vcp.score} (${vcp.stage.label}) • ${vcp.summaryLine}"
        )
    }

    // 4. Cup with handle
    private fun evaluateCupWithHandleWithMeta(bars: List<DailyOhlcvBar>): Pair<SwingSetupResult, CupHandleMetadata?> {
        if (bars.size < MIN_BARS_CUP) {
            return unavailable(SwingSetupTag.CUP_WITH_HANDLE, "Needs ≥ $MIN_BARS_CUP daily bars") to null
        }
        val window = bars.takeLast(minOf(120, bars.size))
        val n = window.size
        val handleLen = (n * 0.12).toInt().coerceIn(5, 15)
        val cup = window.subList(0, n - handleLen)
        val handle = window.subList(n - handleLen, n)
        if (cup.size < 35) {
            return unavailable(SwingSetupTag.CUP_WITH_HANDLE, "Cup window too short") to null
        }

        val leftEnd = (cup.size * 0.25).toInt().coerceAtLeast(5)
        val rightStart = (cup.size * 0.78).toInt().coerceAtMost(cup.size - 5)
        val leftRimHigh = cup.subList(0, leftEnd).maxOf { it.high }
        val midCup = cup.subList(leftEnd, rightStart)
        val rightRim = cup.subList(rightStart, cup.size)

        val cupLow = midCup.minOf { it.low }
        val lowIndexInMid = midCup.indexOfFirst { it.low == cupLow }
        val lowPosRatio = if (midCup.isNotEmpty()) lowIndexInMid.toDouble() / midCup.size.toDouble() else 0.0
        val rightRimHigh = rightRim.maxOf { it.high }

        val depthPct = if (leftRimHigh > 0.0) ((leftRimHigh - cupLow) / leftRimHigh) * 100.0 else 0.0
        val rimGapPct = if (leftRimHigh > 0.0) ((leftRimHigh - rightRimHigh) / leftRimHigh) * 100.0 else 100.0
        val handleHigh = handle.maxOf { it.high }
        val handleLow = handle.minOf { it.low }
        val handleDepthPct = if (handleHigh > 0.0) ((handleHigh - handleLow) / handleHigh) * 100.0 else 100.0
        val cupMidpoint = cupLow + (rightRimHigh - cupLow) * 0.50
        val pivot = maxOf(leftRimHigh, handleHigh)

        val validDepth = depthPct in 10.0..45.0
        val roundedBottom = lowPosRatio in 0.15..0.85
        val recoveredRight = rimGapPct in -5.0..10.0
        val tightHandle = handleDepthPct in 1.5..15.0 && handleDepthPct < depthPct * 0.65 && handleLow >= cupMidpoint
        val nearPivot = bars.last().close >= handleHigh * 0.90 && bars.last().close >= cupMidpoint

        val matched = validDepth && roundedBottom && recoveredRight && tightHandle && nearPivot
        val breakoutIdx = handle.indexOfFirst { it.close > pivot }
        val daysSinceBreakout = if (breakoutIdx >= 0 && bars.last().close > pivot) handle.size - 1 - breakoutIdx else null
        var score = 0
        if (validDepth) score += 25
        if (roundedBottom) score += 20
        if (recoveredRight) score += 20
        if (tightHandle) score += 20
        if (nearPivot) score += 15
        val meta = CupHandleMetadata(
            cupDepthPct = depthPct,
            handleDepthPct = handleDepthPct,
            pivotPrice = pivot,
            daysSinceBreakout = daysSinceBreakout,
            matchScore = score
        )
        val boNote = when (daysSinceBreakout) {
            0 -> " • Broke out today"
            null -> ""
            else -> " • Broke out ${daysSinceBreakout}d ago"
        }
        val detail = if (matched) {
            "Match $score% • Cup ${fmt1(depthPct)}% • Handle ${fmt1(handleDepthPct)}% • Pivot ${ScreenerFormatters.formatInrPrice(pivot)}$boNote"
        } else {
            "Cup ${fmt1(depthPct)}% • Handle ${fmt1(handleDepthPct)}% (not a tight handle setup)"
        }
        return SwingSetupResult(SwingSetupTag.CUP_WITH_HANDLE, matched, true, detail) to meta
    }

    // 5. Pocket pivots
    private fun evaluatePocketPivot(bars: List<DailyOhlcvBar>): SwingSetupResult {
        if (bars.size < MIN_BARS_POCKET) {
            return unavailable(SwingSetupTag.POCKET_PIVOT, "Needs ≥ $MIN_BARS_POCKET daily bars")
        }
        val lastIdx = bars.lastIndex
        val today = bars[lastIdx]
        val prev = bars[lastIdx - 1]
        val isUpDay = today.close > prev.close
        val priorStart = maxOf(1, lastIdx - 10)
        var maxDownVol = 0.0
        var downDays = 0
        for (i in priorStart until lastIdx) {
            if (bars[i].close < bars[i - 1].close) {
                downDays++
                if (bars[i].volume > maxDownVol) maxDownVol = bars[i].volume
            }
        }
        val beatsVolume = downDays > 0 && maxDownVol > 0.0 && today.volume > maxDownVol
        val closes = bars.map { it.close }
        val sma10 = sma(closes, 10)
        val sma50 = sma(closes, 50)
        val constructive = (sma10 != null && today.close >= sma10 * 0.98) ||
            (sma50 != null && today.close >= sma50 * 0.99)

        val matched = isUpDay && beatsVolume && constructive
        val volMultiple = if (maxDownVol > 0.0) today.volume / maxDownVol else 0.0
        val detail = when {
            matched -> "Up day vol ${String.format(Locale.ENGLISH, "%.2f×", volMultiple)} max 10d down-vol"
            maxDownVol <= 0.0 -> "No volume data for pocket pivot"
            !isUpDay -> "Latest bar is not an up day"
            !beatsVolume -> "Vol ${String.format(Locale.ENGLISH, "%.2f×", volMultiple)} ≤ max 10d down-vol"
            else -> "High vol up day, but extended below MAs"
        }
        return SwingSetupResult(SwingSetupTag.POCKET_PIVOT, matched, maxDownVol > 0.0, detail)
    }

    // 6. Tight weeks: 3+ weekly closes within 1.5% of each other, above 50 DMA
    private fun evaluateTightWeeks(bars: List<DailyOhlcvBar>): SwingSetupResult {
        if (bars.size < MIN_BARS_TIGHT_WEEKS) {
            return unavailable(SwingSetupTag.TIGHT_WEEKS, "Needs ≥ $MIN_BARS_TIGHT_WEEKS daily bars")
        }
        val closes = bars.map { it.close }
        val sma50 = sma(closes, 50) ?: return unavailable(SwingSetupTag.TIGHT_WEEKS, "No SMA50")
        val weeklyCloses = ArrayList<Double>()
        var idx = bars.lastIndex
        while (idx >= 0 && weeklyCloses.size < 4) {
            weeklyCloses.add(bars[idx].close)
            idx -= 5
        }
        val last3 = weeklyCloses.take(3)
        val maxW = last3.maxOrNull() ?: return unavailable(SwingSetupTag.TIGHT_WEEKS, "Insufficient weeks")
        val minW = last3.minOrNull() ?: return unavailable(SwingSetupTag.TIGHT_WEEKS, "Insufficient weeks")
        val spreadPct = if (maxW > 0.0) ((maxW - minW) / maxW) * 100.0 else 100.0
        val tightCount = if (weeklyCloses.size >= 4) {
            val max4 = weeklyCloses.max()
            val min4 = weeklyCloses.min()
            if (max4 > 0.0 && ((max4 - min4) / max4) * 100.0 <= 1.5) 4 else 3
        } else 3
        val above50 = bars.last().close > sma50
        val matched = spreadPct <= 1.5 && above50
        val detail = if (matched) {
            "$tightCount tight weeks (${fmt1(spreadPct)}% spread) • Above 50 DMA"
        } else {
            "3W close spread ${fmt1(spreadPct)}% (target ≤ 1.5%) • ${if (above50) "Above" else "Below"} 50 DMA"
        }
        return SwingSetupResult(SwingSetupTag.TIGHT_WEEKS, matched, true, detail)
    }

    // 7. Multi-year breakout (uses longest available daily history ceiling; labels honesty)
    private fun evaluateMultiYearBreakout(bars: List<DailyOhlcvBar>): SwingSetupResult {
        if (bars.size < MIN_BARS_MULTI_YEAR) {
            return unavailable(SwingSetupTag.MULTI_YEAR_BREAKOUT, "Needs ≥ $MIN_BARS_MULTI_YEAR daily bars")
        }
        val prior = bars.dropLast(10)
        val ceiling = prior.maxOf { it.high }
        val lastClose = bars.last().close
        val distPct = if (ceiling > 0.0) ((lastClose - ceiling) / ceiling) * 100.0 else -100.0
        val cleared = lastClose >= ceiling && distPct <= 15.0
        val spanLabel = if (bars.size >= 240) "52w+" else "${bars.size}d"
        val detail = if (cleared) {
            "Cleared $spanLabel ceiling ${ScreenerFormatters.formatInrPrice(ceiling)} (+${fmt1(distPct)}%)"
        } else {
            "${fmt1(distPct)}% vs $spanLabel ceiling ${ScreenerFormatters.formatInrPrice(ceiling)}"
        }
        return SwingSetupResult(SwingSetupTag.MULTI_YEAR_BREAKOUT, cleared, true, detail)
    }

    // 8. Near breakout
    private fun evaluateNearBreakout(bars: List<DailyOhlcvBar>): SwingSetupResult {
        if (bars.size < MIN_BARS_NEAR_BO) {
            return unavailable(SwingSetupTag.NEAR_BREAKOUT, "Needs ≥ $MIN_BARS_NEAR_BO daily bars")
        }
        val closes = bars.map { it.close }
        val lastClose = bars.last().close
        val high52 = bars.maxOf { it.high }
        val sma50 = sma(closes, 50)
        val sma150 = sma(closes, 150)
        val distPct = if (high52 > 0.0) ((lastClose - high52) / high52) * 100.0 else -100.0
        val trendOk = (sma50 == null || lastClose >= sma50) && (sma150 == null || lastClose >= sma150)
        val withinRange = distPct in -5.0..0.5
        val matched = trendOk && withinRange
        val sign = if (distPct >= 0.0) "+" else ""
        val detail = "${sign}${fmt1(distPct)}% vs high ${ScreenerFormatters.formatInrPrice(high52)}" +
            if (trendOk) " • Above MAs" else " • Below MA"
        return SwingSetupResult(SwingSetupTag.NEAR_BREAKOUT, matched, true, detail)
    }

    // 9. RS line new highs
    private fun evaluateRsLineNewHigh(
        bars: List<DailyOhlcvBar>,
        rsSeries: List<RsPoint>
    ): SwingSetupResult {
        if (rsSeries.size < MIN_BARS_RS) {
            return unavailable(
                SwingSetupTag.RS_LINE_NEW_HIGH,
                "Benchmark RS needs ≥ $MIN_BARS_RS aligned Nifty 50 bars"
            )
        }
        val currentRs = rsSeries.last().ratio
        val priorMaxRs = rsSeries.dropLast(1).maxOf { it.ratio }
        val atRsHigh = priorMaxRs > 0.0 && currentRs >= priorMaxRs * 0.998
        val high52 = bars.maxOf { it.high }
        val lastClose = bars.last().close
        val distPricePct = if (high52 > 0.0) ((lastClose - high52) / high52) * 100.0 else 0.0
        val aheadOfPrice = distPricePct <= -1.0

        val matched = atRsHigh
        val detail = when {
            atRsHigh && aheadOfPrice -> "RS at new high ahead of price (${fmt1(distPricePct)}% from high)"
            atRsHigh -> "RS & price both near highs (${fmt1(distPricePct)}% from high)"
            else -> {
                val gap = ((currentRs - priorMaxRs) / priorMaxRs) * 100.0
                "RS ${fmt1(gap)}% below high (${rsSeries.size} aligned bars)"
            }
        }
        return SwingSetupResult(SwingSetupTag.RS_LINE_NEW_HIGH, matched, true, detail)
    }

    // 10. Trend template leaders
    private fun evaluateTrendTemplateLeader(bars: List<DailyOhlcvBar>): SwingSetupResult {
        if (bars.size < MIN_BARS_TREND) {
            return unavailable(
                SwingSetupTag.TREND_TEMPLATE_LEADER,
                "Needs ≥ $MIN_BARS_TREND daily bars (${bars.size} available)"
            )
        }
        val closes = bars.map { it.close }
        val lastClose = bars.last().close
        val sma50 = sma(closes, 50) ?: return unavailable(SwingSetupTag.TREND_TEMPLATE_LEADER, "No SMA50")
        val sma150 = sma(closes, 150) ?: return unavailable(SwingSetupTag.TREND_TEMPLATE_LEADER, "No SMA150")
        val sma200 = sma(closes, 200) ?: return unavailable(SwingSetupTag.TREND_TEMPLATE_LEADER, "No SMA200")
        val sma200Prev = if (closes.size >= 220) {
            closes.subList(closes.size - 220, closes.size - 20).average()
        } else {
            null
        }
        val high52 = bars.maxOf { it.high }
        val low52 = bars.minOf { it.low }

        var passed = 0
        var total = 0
        fun check(ok: Boolean) { total++; if (ok) passed++ }

        check(lastClose > sma50)
        check(lastClose > sma150)
        check(lastClose > sma200)
        check(sma50 > sma150 && sma150 > sma200)
        if (sma200Prev != null) check(sma200 > sma200Prev)
        check(lastClose >= low52 * 1.25)
        check(lastClose >= high52 * 0.75)

        val matched = passed == total
        val detail = "Template $passed/$total • Close vs 52W low +${fmt1(((lastClose - low52) / low52) * 100.0)}%"
        return SwingSetupResult(SwingSetupTag.TREND_TEMPLATE_LEADER, matched, true, detail)
    }

    // 11. Just entered Stage 2
    private fun evaluateJustEnteredStage2(bars: List<DailyOhlcvBar>): SwingSetupResult {
        if (bars.size < MIN_BARS_STAGE2) {
            return unavailable(
                SwingSetupTag.JUST_ENTERED_STAGE_2,
                "Needs ≥ $MIN_BARS_STAGE2 daily bars (${bars.size} available)"
            )
        }
        val closes = bars.map { it.close }
        val lastClose = bars.last().close
        val sma50Now = sma(closes, 50) ?: return unavailable(SwingSetupTag.JUST_ENTERED_STAGE_2, "No SMA50")
        val sma150Now = sma(closes, 150) ?: return unavailable(SwingSetupTag.JUST_ENTERED_STAGE_2, "No SMA150")
        val sma200Now = sma(closes, minOf(200, closes.size)) ?: sma150Now

        val offset = 25
        val earlierCloses = closes.dropLast(offset)
        val sma50Prev = sma(earlierCloses, 50)
        val sma150Prev = sma(earlierCloses, 150)

        val aboveKeyMas = lastClose > sma50Now && lastClose > sma150Now && lastClose >= sma200Now * 0.99
        val rising50 = sma50Prev != null && sma50Now > sma50Prev
        val recentlyCrossedOrBaseBreak = if (sma50Prev != null && sma150Prev != null) {
            val wasBelowOrFlat = earlierCloses.takeLast(15).any { it <= sma150Prev * 1.02 } ||
                sma50Prev <= sma150Prev * 1.02
            wasBelowOrFlat && sma50Now >= sma150Now * 0.99
        } else {
            false
        }
        val notOverExtended = lastClose <= sma50Now * 1.15

        val matched = aboveKeyMas && rising50 && recentlyCrossedOrBaseBreak && notOverExtended
        val extPct = ((lastClose - sma50Now) / sma50Now) * 100.0
        val detail = if (matched) {
            "Early Stage 2 • +${fmt1(extPct)}% vs SMA50 • Rising base breakout"
        } else if (!aboveKeyMas) {
            "Below SMA50/150/200"
        } else if (!notOverExtended) {
            "Extended (+${fmt1(extPct)}% above SMA50)"
        } else {
            "Not a fresh base-to-Stage-2 turn"
        }
        return SwingSetupResult(SwingSetupTag.JUST_ENTERED_STAGE_2, matched, true, detail)
    }

    private data class RsPoint(val epochDay: Long, val ratio: Double)

    private fun buildRsSeries(
        stockBars: List<DailyOhlcvBar>,
        benchBars: List<DailyOhlcvBar>
    ): List<RsPoint> {
        if (stockBars.isEmpty() || benchBars.isEmpty()) return emptyList()
        val hasDays = stockBars.any { it.epochDay > 0L } && benchBars.any { it.epochDay > 0L }
        return if (hasDays) {
            val benchByDay = benchBars.filter { it.epochDay > 0L && it.close > 0.0 }
                .associateBy { it.epochDay }
            stockBars.mapNotNull { sb ->
                val bb = benchByDay[sb.epochDay] ?: return@mapNotNull null
                if (bb.close <= 0.0) null else RsPoint(sb.epochDay, sb.close / bb.close)
            }
        } else {
            val count = minOf(stockBars.size, benchBars.size)
            val s = stockBars.takeLast(count)
            val b = benchBars.takeLast(count)
            (0 until count).mapNotNull { i ->
                val bc = b[i].close
                if (bc <= 0.0) null else RsPoint(i.toLong(), s[i].close / bc)
            }
        }
    }

    private fun computeReturns(bars: List<DailyOhlcvBar>): ReturnSnapshot {
        val closes = bars.map { it.close }
        fun ret(barsAgo: Int): Double? {
            if (closes.size <= barsAgo || barsAgo <= 0) return null
            val prev = closes[closes.size - 1 - barsAgo]
            val now = closes.last()
            return if (prev > 0.0) ((now - prev) / prev) * 100.0 else null
        }
        val ytd = run {
            val last = bars.lastOrNull() ?: return@run null
            if (last.epochDay <= 0L) return@run null
            val year = java.time.LocalDate.ofEpochDay(last.epochDay).year
            val startOfYearDay = java.time.LocalDate.of(year, 1, 1).toEpochDay()
            val refBar = bars.firstOrNull { it.epochDay >= startOfYearDay && it.close > 0.0 } ?: return@run null
            if (refBar === last) null else ((last.close - refBar.close) / refBar.close) * 100.0
        }
        return ReturnSnapshot(
            d1Pct = ret(1),
            w1Pct = ret(5),
            m1Pct = ret(21),
            m3Pct = ret(63),
            m6Pct = ret(126),
            m9Pct = ret(189),
            ytdPct = ytd,
            y1Pct = if (closes.size >= 200) ret(minOf(252, closes.lastIndex)) else null
        )
    }

    private fun computeAvgTurnoverCr20d(bars: List<DailyOhlcvBar>): Double? {
        val recent = bars.takeLast(minOf(20, bars.size))
            .filter { it.close > 0.0 && it.volume > 0.0 }
        if (recent.isEmpty()) return null
        return recent.map { (it.close * it.volume) / 10_000_000.0 }.average()
    }

    /**
     * Exact disclosed RS Rating weighting: 3M (40%) + 6M (20%) + 9M (20%) + 12M (20%),
     * measured on the aligned RS ratio line vs benchmark when available.
     */
    private fun computeRsRawScore(returns: ReturnSnapshot, rsSeries: List<RsPoint>): Double? {
        if (rsSeries.size >= 64) {
            fun rsRet(ago: Int): Double? {
                if (rsSeries.size <= ago) return null
                val p = rsSeries[rsSeries.size - 1 - ago].ratio
                return if (p > 0.0) ((rsSeries.last().ratio - p) / p) * 100.0 else null
            }
            val parts = listOfNotNull(
                rsRet(63)?.let { it to 0.40 },
                rsRet(126)?.let { it to 0.20 },
                rsRet(189)?.let { it to 0.20 },
                if (rsSeries.size >= 200) rsRet(minOf(252, rsSeries.lastIndex))?.let { it to 0.20 } else null
            )
            if (parts.isNotEmpty()) {
                val w = parts.sumOf { it.second }
                return parts.sumOf { it.first * it.second } / w
            }
        }
        return returns.weightedRsReturnRaw
    }

    private fun unavailable(tag: SwingSetupTag, reason: String) =
        SwingSetupResult(tag = tag, matched = false, available = false, detail = reason)

    private fun sma(values: List<Double>, period: Int): Double? {
        if (values.size < period || period <= 0) return null
        return values.takeLast(period).average()
    }

    private fun ema(values: List<Double>, period: Int): Double? {
        if (values.size < period || period <= 0) return null
        val k = 2.0 / (period + 1.0)
        var emaVal = values.take(period).average()
        for (i in period until values.size) {
            emaVal = values[i] * k + emaVal * (1.0 - k)
        }
        return emaVal
    }

    private fun fmt1(value: Double): String = String.format(Locale.ENGLISH, "%.1f", value)
}

