package com.example.domain.analysis

import com.example.domain.model.Instrument
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * High-level grouping for the dedicated **TV Suite** tab in Signals.
 */
enum class TvSuiteCategory(val label: String) {
    ALL("All"),
    TOP_5("Top 5"),
    SHORTS_4("4 Shorts"),
    ORDERFLOW("Footprint & VP"),
    PLAYBOOK("Playbook")
}

/**
 * Every indicator / strategy added in the TradingView Top 5, Volume Footprint & SVP,
 * and Refined 4 YouTube Shorts suite.
 */
enum class TvSuiteSource(
    val shortLabel: String,
    val displayName: String,
    val category: TvSuiteCategory,
    val subtitle: String
) {
    PRECISION_SNIPER(
        "Sniper",
        "Precision Sniper",
        TvSuiteCategory.TOP_5,
        "Multi-evidence A+ / A / B confluence"
    ),
    HALF_TREND(
        "HalfTrend",
        "HalfTrend Signal Engine",
        TvSuiteCategory.TOP_5,
        "Trend flips with SL & 3 auto targets"
    ),
    LUXY_UT(
        "Luxy UT",
        "Luxy UT God Mode",
        TvSuiteCategory.TOP_5,
        "Chop-filtered UT Bot + confidence score"
    ),
    TARGET_RIBBON(
        "Ribbon",
        "Trend Target Ribbon",
        TvSuiteCategory.TOP_5,
        "5-EMA ribbon flip with hit markers"
    ),
    SELF_AWARE_ST(
        "Self-Aware",
        "Self-Aware Trend System",
        TvSuiteCategory.TOP_5,
        "ER-adaptive SuperTrend cleanliness score"
    ),
    INSIDE_BAR_PRO(
        "Inside Bar",
        "Inside Bar 5m Pro",
        TvSuiteCategory.SHORTS_4,
        "Expansion mother + pin pause + breakout"
    ),
    FIVE_EMA_15M(
        "5 EMA 15m",
        "5 EMA Reversal 15m Pro",
        TvSuiteCategory.SHORTS_4,
        "Detached alert candle + 1:3 R:R"
    ),
    FVG_IFVG(
        "FVG/IFVG",
        "FVG Types + Inverse FVG",
        TvSuiteCategory.SHORTS_4,
        "Breakaway / Cont / Exhaustion & IFVG flips"
    ),
    SWEEP_NO_5050(
        "Sweep",
        "Liquidity Sweep (No 50/50)",
        TvSuiteCategory.SHORTS_4,
        "PDH/PDL/EQH/EQL blocking mid-range chop"
    ),
    FOOTPRINT_STACKED(
        "Footprint",
        "Footprint Stacked Δ",
        TvSuiteCategory.ORDERFLOW,
        "300% stacked imbalance rays & UA extremes"
    ),
    SESSION_VP(
        "Session VP",
        "Session Volume Profile",
        TvSuiteCategory.ORDERFLOW,
        "Value Area breakout / POC reclaim"
    ),
    SMC_PLAYBOOK(
        "Playbook",
        "SMC Playbook (3+ Conf)",
        TvSuiteCategory.PLAYBOOK,
        "3+ confluences, Breakers, Wedge (5+), FVG→OB, Fakeout S/D"
    ),
    FIRST_CONFIRM_CLOSE(
        "1st Close",
        "First Confirmation Close",
        TvSuiteCategory.PLAYBOOK,
        "Sweep + FVG/BOS + confirming close gate"
    ),
    LIQUIDITY_6_TYPE(
        "6-Type Liq",
        "6-Type Liquidity Sweep",
        TvSuiteCategory.PLAYBOOK,
        "BSL, SSL, EQH, EQL, Internal & External sweeps"
    ),
    CVD_VWAP_TRAP(
        "CVD Trap",
        "CVD + VWAP Trap Check",
        TvSuiteCategory.ORDERFLOW,
        "Price-vs-CVD bounce traps & dip absorption"
    )
}

/**
 * Normalized closed-bar signal card produced by [TvSuiteSignalScanner].
 */
data class TvSuiteSignalItem(
    val id: String,
    val symbol: String,
    val displayName: String,
    val assetGroup: VwapAssetGroup,
    val timeframe: Timeframe,
    val tickSize: Double,
    val source: TvSuiteSource,
    val isLong: Boolean,
    val grade: String,          // "A+", "A", "B", "EST", "LIVE", "POC"
    val score: Int,             // 0..100
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double? = null,
    val target3: Double? = null,
    val rr: Double,
    val barsAgo: Int,
    val badgeLine: String,      // e.g. "T1✓ · 2/3 hits" or "EST · UA High"
    val summaryLine: String,    // concise reason text
    val dataTag: String? = null, // e.g. "EST" or "LIVE Δ" for orderflow honesty
    val signalTimestampMillis: Long = 0L
) {
    val isHighGrade: Boolean get() = grade == "A+" || grade == "A" || score >= 75
    val category: TvSuiteCategory get() = source.category
}

/**
 * Scans any list of candles for fresh signals across all 11 TradingView Suite indicators
 * (Top 5 Buy/Sell, Refined 4 YouTube Shorts, Volume Footprint & Session Volume Profile).
 */
object TvSuiteSignalScanner {

    fun scanInstrument(
        instrument: Instrument,
        candles: List<Candle>,
        timeframe: Timeframe,
        maxRecencyBars: Int = 8
    ): List<TvSuiteSignalItem> {
        if (candles.size < 30) return emptyList()
        val lastIdx = candles.lastIndex
        val group = VwapAssetGroup.fromSegment(instrument.segment, instrument.symbol)
        val tick = MultiAssetVwapBandsEngine.tickSizeFor(instrument.segment, instrument.symbol)
        val out = mutableListOf<TvSuiteSignalItem>()

        fun addItem(
            source: TvSuiteSource,
            sigIdx: Int,
            isLong: Boolean,
            grade: String,
            score: Int,
            entry: Double,
            sl: Double,
            t1: Double,
            t2: Double? = null,
            t3: Double? = null,
            badgeLine: String,
            summaryLine: String,
            dataTag: String? = null
        ) {
            val barsAgo = (lastIdx - sigIdx).coerceAtLeast(0)
            if (barsAgo > maxRecencyBars) return
            val dir = if (isLong) 1.0 else -1.0
            val risk = max(abs(entry - sl), tick)
            val rr = abs(t1 - entry) / risk
            val resolvedT2 = t2 ?: (entry + dir * max(risk * 2.0, abs(t1 - entry) * 1.65))
            val resolvedT3 = t3 ?: (resolvedT2 + dir * max(risk, abs(resolvedT2 - t1)))
            val sigTs = candles.getOrNull(sigIdx.coerceIn(0, lastIdx))?.timestamp?.toEpochMilli() ?: 0L
            out += TvSuiteSignalItem(
                id = "${instrument.symbol}_${timeframe.name}_${source.name}_$sigIdx",
                symbol = instrument.symbol,
                displayName = instrument.displayName.ifBlank { instrument.symbol },
                assetGroup = group,
                timeframe = timeframe,
                tickSize = tick,
                source = source,
                isLong = isLong,
                grade = grade,
                score = score.coerceIn(0, 100),
                entryPrice = entry,
                stopLoss = sl,
                target1 = t1,
                target2 = resolvedT2,
                target3 = resolvedT3,
                rr = rr,
                barsAgo = barsAgo,
                badgeLine = badgeLine,
                summaryLine = summaryLine,
                dataTag = dataTag,
                signalTimestampMillis = sigTs
            )
        }

        // 1. Top 5 TradingView Indicators
        HalfTrendSignalEngine.compute(candles).latestSignal?.let { s ->
            val hits = s.targets.count { it.hitIndex != null }
            val t1 = s.targets.getOrNull(0)?.price ?: s.entryPrice
            val t2 = s.targets.getOrNull(1)?.price
            val t3 = s.targets.getOrNull(2)?.price
            addItem(
                source = TvSuiteSource.HALF_TREND,
                sigIdx = s.index,
                isLong = s.isLong,
                grade = if (hits >= 1) "A" else "B",
                score = if (hits >= 1) 76 else 68,
                entry = s.entryPrice,
                sl = s.stopLoss,
                t1 = t1,
                t2 = t2,
                t3 = t3,
                badgeLine = "$hits/3 TP✓",
                summaryLine = "HalfTrend ${if (s.isLong) "bull" else "bear"} flip with auto SL & 3 R-targets"
            )
        }

        LuxyUtGodModeEngine.compute(candles).actionableSignals.lastOrNull()?.let { s ->
            val risk = max(abs(s.price - s.stopLevel), s.price * 0.002)
            val t1 = if (s.isLong) s.price + risk * 2.0 else s.price - risk * 2.0
            val grade = when {
                s.confidenceScore >= 82 -> "A+"
                s.confidenceScore >= 68 -> "A"
                else -> "B"
            }
            addItem(
                source = TvSuiteSource.LUXY_UT,
                sigIdx = s.index,
                isLong = s.isLong,
                grade = grade,
                score = s.confidenceScore,
                entry = s.price,
                sl = s.stopLevel,
                t1 = t1,
                badgeLine = "Conf ${s.confidenceScore} · Chop ${String.format(Locale.US, "%.0f", s.chopIndex)}",
                summaryLine = "UT Bot signal passed choppy-market filter"
            )
        }

        TrendTargetRibbonEngine.compute(candles).latestSignal?.let { s ->
            val hits = s.targets.count { it.hitIndex != null }
            val t1 = s.targets.getOrNull(0)?.price ?: s.entryPrice
            val t2 = s.targets.getOrNull(1)?.price
            val t3 = s.targets.getOrNull(2)?.price
            addItem(
                source = TvSuiteSource.TARGET_RIBBON,
                sigIdx = s.index,
                isLong = s.isLong,
                grade = if (hits >= 1) "A" else "B",
                score = if (hits >= 1) 74 else 65,
                entry = s.entryPrice,
                sl = s.stopLoss,
                t1 = t1,
                t2 = t2,
                t3 = t3,
                badgeLine = "5-EMA · $hits/3 TP✓",
                summaryLine = "Color-changing 5-EMA ribbon flip with auto targets"
            )
        }

        SelfAwareTrendEngine.compute(candles).latestSignal?.let { s ->
            val risk = max(abs(s.price - s.stopLevel), s.price * 0.002)
            val t1 = if (s.isLong) s.price + risk * 2.0 else s.price - risk * 2.0
            val grade = when {
                s.cleanlinessScore >= 80 -> "A+"
                s.cleanlinessScore >= 68 -> "A"
                else -> "B"
            }
            addItem(
                source = TvSuiteSource.SELF_AWARE_ST,
                sigIdx = s.index,
                isLong = s.isLong,
                grade = grade,
                score = s.cleanlinessScore,
                entry = s.price,
                sl = s.stopLevel,
                t1 = t1,
                badgeLine = "Clean ${s.cleanlinessScore} · ER ${String.format(Locale.US, "%.0f%%", s.efficiencyRatio * 100)}",
                summaryLine = "Adaptive SuperTrend multiplier ${String.format(Locale.US, "%.2f", s.adaptiveMultiplier)}x"
            )
        }

        PrecisionSniperEngine.compute(candles).latestSignal?.let { s ->
            addItem(
                source = TvSuiteSource.PRECISION_SNIPER,
                sigIdx = s.index,
                isLong = s.isLong,
                grade = s.grade.label,
                score = s.score,
                entry = s.entryPrice,
                sl = s.stopLoss,
                t1 = s.target1,
                t2 = s.target2,
                badgeLine = "${s.grade.label} · ${s.score}/100",
                summaryLine = s.evidenceSummary
            )
        }

        // 2. Refined 4 YouTube Shorts Strategies
        val shorts = RefinedShortsStrategiesEngine.compute(candles, instrument.segment)

        shorts.latestInsideBar?.let { ib ->
            val refIdx = ib.triggerIndex ?: ib.insideIndex
            val grade = when {
                ib.qualityScore >= 82 -> "A+"
                ib.qualityScore >= 68 -> "A"
                else -> "B"
            }
            addItem(
                source = TvSuiteSource.INSIDE_BAR_PRO,
                sigIdx = refIdx,
                isLong = ib.isLong,
                grade = grade,
                score = ib.qualityScore,
                entry = ib.entryPrice,
                sl = ib.stopLoss,
                t1 = ib.target1,
                t2 = ib.target2,
                badgeLine = ib.reason,
                summaryLine = if (ib.triggerIndex != null) "Confirmed breakout past inside bar pause" else "Compression pause waiting for breakout close"
            )
        }

        shorts.latestFiveEma?.let { fe ->
            val grade = when {
                fe.qualityScore >= 82 -> "A+"
                fe.qualityScore >= 70 -> "A"
                else -> "B"
            }
            addItem(
                source = TvSuiteSource.FIVE_EMA_15M,
                sigIdx = fe.triggerIndex,
                isLong = fe.isLong,
                grade = grade,
                score = fe.qualityScore,
                entry = fe.entryPrice,
                sl = fe.stopLoss,
                t1 = fe.target1,
                t2 = fe.target2,
                badgeLine = "Stretch ${String.format(Locale.US, "%.2f", fe.stretchAtr)}×ATR · 1:3",
                summaryLine = fe.rsiAtAlert?.let { "Detached alert candle (RSI ${String.format(Locale.US, "%.0f", it)})" }
                    ?: "Detached alert candle reversal trigger"
            )
        }

        shorts.activeFvgs.lastOrNull()?.let { z ->
            val mid = (z.low + z.high) * 0.5
            val height = max(z.high - z.low, tick * 4.0)
            val isLong = if (z.kind == FvgClassification.EXHAUSTION) !z.isBullish else z.isBullish
            val sl = if (isLong) z.low - height * 0.4 else z.high + height * 0.4
            val risk = max(abs(mid - sl), tick * 2.0)
            val t1 = if (isLong) mid + risk * 2.0 else mid - risk * 2.0
            val grade = if (z.isInverted || z.kind == FvgClassification.BREAKAWAY) "A" else "B"
            val score = when (z.kind) {
                FvgClassification.INVERSE_BULL, FvgClassification.INVERSE_BEAR -> 80
                FvgClassification.BREAKAWAY -> 76
                FvgClassification.CONTINUATION -> 68
                FvgClassification.EXHAUSTION -> 64
            }
            addItem(
                source = TvSuiteSource.FVG_IFVG,
                sigIdx = z.startIndex,
                isLong = isLong,
                grade = grade,
                score = score,
                entry = mid,
                sl = sl,
                t1 = t1,
                badgeLine = "${z.kind.shortLabel} · ${String.format(Locale.US, "%.2f", z.gapAtr)}×ATR",
                summaryLine = if (z.isInverted) "${z.kind.label} flipped after clean close-through" else "${z.kind.label} retest zone active"
            )
        }

        shorts.latestSweep?.let { sw ->
            addItem(
                source = TvSuiteSource.SWEEP_NO_5050,
                sigIdx = sw.index,
                isLong = sw.isLong,
                grade = sw.grade,
                score = when (sw.grade) {
                    "A+" -> 86
                    "A" -> 76
                    else -> 64
                },
                entry = sw.entryPrice,
                sl = sw.stopLoss,
                t1 = sw.targetPrice,
                badgeLine = "${sw.sourceLabel} · Range ${String.format(Locale.US, "%.0f%%", sw.rangePositionPct)}",
                summaryLine = "Extreme liquidity sweep (${shorts.blocked5050Count} mid-range 50/50 blocked)"
            )
        }

        // 3. Volume Footprint (Stacked Imbalance Rays / Unfinished Auctions) & Session VP
        val fp = TradingViewFootprintEngine.compute(candles, instrument.segment, instrument.symbol)
        if (fp.hasVolumeFeed) {
            fp.activeStackedZones.lastOrNull()?.let { z ->
                val srcTag = if (fp.latestBar?.isEstimated == false) "LIVE Δ" else "EST"
                val mid = (z.priceLow + z.priceHigh) * 0.5
                val h = max(z.priceHigh - z.priceLow, tick * 4.0)
                val sl = if (z.isBuy) z.priceLow - h * 0.5 else z.priceHigh + h * 0.5
                val risk = max(abs(mid - sl), tick * 2.0)
                val t1 = if (z.isBuy) mid + risk * 2.0 else mid - risk * 2.0
                val lastBar = fp.latestBar
                val uaNote = when {
                    lastBar?.unfinishedHigh == true -> " · UA High"
                    lastBar?.unfinishedLow == true -> " · UA Low"
                    else -> ""
                }
                addItem(
                    source = TvSuiteSource.FOOTPRINT_STACKED,
                    sigIdx = z.startIndex,
                    isLong = z.isBuy,
                    grade = if (z.levelCount >= 4) "A" else "B",
                    score = if (z.levelCount >= 4) 76 else 67,
                    entry = mid,
                    sl = sl,
                    t1 = t1,
                    badgeLine = "${z.levelCount}x Stacked · ${(fp.imbalanceRatio * 100).toInt()}%$uaNote",
                    summaryLine = "Active ${if (z.isBuy) "buy" else "sell"} imbalance ray holding unmitigated",
                    dataTag = srcTag
                )
            }
        }

        val svp = SessionVolumeProfileEngine.compute(candles, timeframe, instrument.segment)
        svp.latestSession?.let { s ->
            val lastClose = candles.last().close
            val prevClose = candles.getOrNull(candles.lastIndex - 1)?.close ?: lastClose
            val brokeVah = prevClose <= s.vahPrice && lastClose > s.vahPrice
            val brokeVal = prevClose >= s.valPrice && lastClose < s.valPrice
            val reclaimedPoc = (prevClose < s.pocPrice && lastClose >= s.pocPrice) ||
                (prevClose > s.pocPrice && lastClose <= s.pocPrice)
            if (brokeVah || brokeVal || reclaimedPoc) {
                val isLong = brokeVah || (reclaimedPoc && lastClose >= prevClose)
                val vaSpan = max(s.vahPrice - s.valPrice, tick * 6.0)
                val sl = if (brokeVah) s.pocPrice else if (brokeVal) s.pocPrice else (if (isLong) s.valPrice else s.vahPrice)
                val risk = max(abs(lastClose - sl), vaSpan * 0.25)
                val t1 = if (isLong) lastClose + risk * 1.8 else lastClose - risk * 1.8
                addItem(
                    source = TvSuiteSource.SESSION_VP,
                    sigIdx = lastIdx,
                    isLong = isLong,
                    grade = if (s.hasVolumeFeed) "A" else "B",
                    score = if (s.hasVolumeFeed) 72 else 62,
                    entry = lastClose,
                    sl = sl,
                    t1 = t1,
                    badgeLine = when {
                        brokeVah -> "VAH Breakout"
                        brokeVal -> "VAL Breakdown"
                        else -> "POC Reclaim"
                    },
                    summaryLine = "Session ${s.sessionLabel} POC ${String.format(Locale.US, "%.2f", s.pocPrice)}",
                    dataTag = if (s.hasVolumeFeed) "VOL" else "TPO"
                )
            }
        }

        // 4. 6-Type Liquidity, SMC Playbook (incl. 1st Confirmation Close), and CVD + VWAP Trap
        val smcSnap = SmcAnalyzer.analyze(candles, timeframe, instrument.segment)
        val sixLiq = SmcPlaybookConfluenceEngine.computeSixLiquidity(candles, smcSnap)
        val playbook = SmcPlaybookConfluenceEngine.computePlaybook(candles, smcSnap, shorts, sixLiq)
        val doublePoc = SmcPlaybookConfluenceEngine.computeDoublePoc(candles, fp)

        playbook.signals.firstOrNull { it.kind == PlaybookSetupKind.FIRST_CONFIRM_CLOSE }?.let { s ->
            val t2 = s.target2.takeIf { it.isFinite() }
            addItem(
                source = TvSuiteSource.FIRST_CONFIRM_CLOSE,
                sigIdx = s.index,
                isLong = s.isLong,
                grade = s.grade,
                score = s.score,
                entry = s.entryPrice,
                sl = s.stopLoss,
                t1 = s.target1,
                t2 = t2,
                badgeLine = "${s.confluenceCount} Conf · ${s.kind.shortLabel}",
                summaryLine = s.reasons
            )
        }
        playbook.signals.firstOrNull { it.kind != PlaybookSetupKind.FIRST_CONFIRM_CLOSE }?.let { s ->
            val balNote = if (doublePoc.isDoublePoc) " · 2×POC" else ""
            addItem(
                source = TvSuiteSource.SMC_PLAYBOOK,
                sigIdx = s.index,
                isLong = s.isLong,
                grade = s.grade,
                score = s.score,
                entry = s.entryPrice,
                sl = s.stopLoss,
                t1 = s.target1,
                t2 = s.target2.takeIf { it.isFinite() },
                badgeLine = "${s.kind.shortLabel} · ${s.confluenceCount} Conf$balNote",
                summaryLine = s.reasons
            )
        }
        sixLiq.latestSweep?.let { sw ->
            val sIdx = sw.sweepIndex ?: lastIdx
            val isLong = !sw.isAboveRangeOrPrice
            val entry = candles[sIdx].close
            val sl = if (isLong) minOf(candles[sIdx].low, sw.price) - tick * 8.0 else maxOf(candles[sIdx].high, sw.price) + tick * 8.0
            val risk = max(abs(entry - sl), tick * 4.0)
            val t1 = if (isLong) entry + risk * 2.0 else entry - risk * 2.0
            val t2 = if (isLong) entry + risk * 3.0 else entry - risk * 3.0
            addItem(
                source = TvSuiteSource.LIQUIDITY_6_TYPE,
                sigIdx = sIdx,
                isLong = isLong,
                grade = if (sw.kind == SixLiquidityKind.EQH || sw.kind == SixLiquidityKind.EQL || sw.kind == SixLiquidityKind.EXTERNAL) "A" else "B",
                score = if (sw.kind == SixLiquidityKind.EQH || sw.kind == SixLiquidityKind.EQL) 78 else 70,
                entry = entry,
                sl = sl,
                t1 = t1,
                t2 = t2,
                badgeLine = "${sw.kind.shortLabel} Swept · ×${sw.touchCount}",
                summaryLine = "${sw.kind.label} liquidity grab reclaimed"
            )
        }

        val cumDelta = AdvancedIndicators.cumulativeDelta(candles, instrument.segment, resetEachSession = timeframe.isIntraday)
        val vwapPts = AdvancedIndicators.vwapWithBands(candles, instrument.segment, resetEachSession = timeframe.isIntraday)
        val traps = SmcPlaybookConfluenceEngine.computeCvdVwapTraps(candles, cumDelta, vwapPts, fp)
        traps.latest?.let { tr ->
            val srcTag = if (tr.isEstimated) "EST" else "LIVE Δ"
            addItem(
                source = TvSuiteSource.CVD_VWAP_TRAP,
                sigIdx = tr.index,
                isLong = tr.kind.isBullish,
                grade = if (tr.isEstimated) "B" else "A",
                score = if (tr.isEstimated) 68 else 79,
                entry = tr.price,
                sl = tr.stopLoss,
                t1 = tr.target1,
                badgeLine = "${tr.kind.shortLabel} · $srcTag",
                summaryLine = tr.summary,
                dataTag = srcTag
            )
        }

        return out
    }

    fun sortItems(items: List<TvSuiteSignalItem>): List<TvSuiteSignalItem> =
        items.sortedWith(
            compareBy<TvSuiteSignalItem> { it.barsAgo > 2 }
                .thenByDescending { it.score }
                .thenBy { it.barsAgo }
                .thenBy { it.symbol }
        )
}
