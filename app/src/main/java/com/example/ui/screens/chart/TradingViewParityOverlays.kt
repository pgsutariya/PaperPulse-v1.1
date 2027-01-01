package com.example.ui.screens.chart

import com.example.domain.analysis.ChartAnalysis
import com.example.domain.analysis.DualSpineProfileSnapshot
import com.example.domain.analysis.FvgClassification
import com.example.domain.analysis.HeatmapGridSnapshot
import com.example.domain.chart.Range26Result
import com.example.domain.analysis.SniperGrade
import com.example.domain.analysis.VwapBandsConfig
import com.example.domain.analysis.VwapSignalKind
import com.example.domain.analysis.VolumeDeltaHeatmapEngine
import com.example.domain.analysis.SixLiquidityKind
import com.example.domain.scripting.LipiPlotSeries
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Translates ALL PaperPulse indicators (including Volume Profile, Delta Profile, Session VP,
 * Volume Footprint & Delta, Top 5 TV indicators, Refined 4 Shorts, 2.6 Range, AI Patterns,
 * AI Renko ST, Volume Heatmap, and Delta Heatmap) into universal LightweightCharts / KLineCharts /
 * OpenAlgo / ECharts / uPlot primitives so EVERY indicator renders on EVERY chart engine and style.
 */
data class ParityOverlayBundle(
    val priceLines: List<ChartPriceLineSpec> = emptyList(),
    val zoneBoxes: List<ChartZoneBoxSpec> = emptyList(),
    val lipiSeries: List<LipiPlotSeries> = emptyList(),
    val markers: List<ChartMarkerSpec> = emptyList()
)

object TradingViewParityOverlays {

    fun build(
        analysis: ChartAnalysis,
        overlays: ChartOverlays,
        range26Result: Range26Result? = null,
        vwapBandsConfig: VwapBandsConfig = VwapBandsConfig(),
        focusSetup: com.example.domain.analysis.EmaCrossSetup? = null
    ): ParityOverlayBundle {
        val candles = analysis.candles
        if (candles.isEmpty()) return ParityOverlayBundle()

        val lastIdx = candles.lastIndex
        val timeAt: (Int) -> Long? = { i -> candles.getOrNull(i)?.timestamp?.epochSecond }
        val priceLines = mutableListOf<ChartPriceLineSpec>()
        val zoneBoxes = mutableListOf<ChartZoneBoxSpec>()
        val lipi = mutableListOf<LipiPlotSeries>()
        val markers = mutableListOf<ChartMarkerSpec>()

        fun addLine(name: String, colorHex: String, values: List<Double?>) {
            if (values.any { it != null && it.isFinite() }) {
                lipi += LipiPlotSeries(name, colorHex, values, true)
            }
        }

        // 1. Core Moving Averages & Bands
        if (overlays.ema9 || overlays.ema921) addLine("EMA 9", "#29B6F6", analysis.ema9)
        if (overlays.ema20) addLine("EMA 20", "#FF9800", analysis.ema20)
        if (overlays.ema21 || overlays.ema921) addLine("EMA 21", "#F59E0B", analysis.ema21)
        if (overlays.ema50 || overlays.ema50200) addLine("EMA 50", "#A855F7", analysis.ema50)
        if (overlays.ema50200) addLine("EMA 200", "#CBD5E1", analysis.ema200)
        if (overlays.bollinger) {
            addLine("BB Upper", "#38BDF8", analysis.bollingerBands.map { it?.upper })
            addLine("BB Mid", "#0284C7", analysis.bollingerBands.map { it?.middle })
            addLine("BB Lower", "#38BDF8", analysis.bollingerBands.map { it?.lower })
        }
        if (overlays.vwap) addLine("VWAP", "#2962FF", analysis.vwap.map { it?.vwap })
        if (overlays.vwapBands) {
            addLine("VWAP +1σ", "#5B8DEF", analysis.vwap.map { it?.upper(1.0) })
            addLine("VWAP -1σ", "#5B8DEF", analysis.vwap.map { it?.lower(1.0) })
            addLine("VWAP +2σ", "#3B65B8", analysis.vwap.map { it?.upper(2.0) })
            addLine("VWAP -2σ", "#3B65B8", analysis.vwap.map { it?.lower(2.0) })
        }

        // 2. VWAP Bands Pro (±1/2/3σ + Weekly + Event Anchor)
        if (overlays.vwapProBands && analysis.vwapPro.hasData) {
            val pro = analysis.vwapPro
            addLine(if (pro.isPercentageFallback) "VWAP%" else "VWAP Pro", "#2962FF", pro.sessionBands.map { it?.vwap })
            if (vwapBandsConfig.showBand1) {
                addLine("+1 SD", "#00897B", pro.sessionBands.map { it?.upper(vwapBandsConfig.mult1) })
                addLine("-1 SD", "#00897B", pro.sessionBands.map { it?.lower(vwapBandsConfig.mult1) })
            }
            if (vwapBandsConfig.showBand2) {
                addLine("+2 SD", "#E53935", pro.sessionBands.map { it?.upper(vwapBandsConfig.mult2) })
                addLine("-2 SD", "#E53935", pro.sessionBands.map { it?.lower(vwapBandsConfig.mult2) })
            }
            if (vwapBandsConfig.showBand3) {
                addLine("+3 SD", "#AB47BC", pro.sessionBands.map { it?.upper(vwapBandsConfig.mult3) })
                addLine("-3 SD", "#AB47BC", pro.sessionBands.map { it?.lower(vwapBandsConfig.mult3) })
            }
            if (vwapBandsConfig.showWeekly) addLine("Weekly VWAP", "#FF6D00", pro.weeklyBands)
            if (vwapBandsConfig.showMcxUsAnchor) addLine("MCX US 17:00", "#E040FB", pro.eventAnchorBands.map { it?.vwap })
            if (vwapBandsConfig.showSignals) {
                analysis.vwapPro.signals.takeLast(14).forEach { sig ->
                    val t = timeAt(sig.index) ?: return@forEach
                    val col = when (sig.kind) {
                        VwapSignalKind.PULLBACK_BUY, VwapSignalKind.FADE_LONG -> "#00E676"
                        VwapSignalKind.SQUEEZE_LONG -> "#00E5FF"
                        VwapSignalKind.PULLBACK_SELL, VwapSignalKind.FADE_SHORT -> "#FF1744"
                        VwapSignalKind.SQUEEZE_SHORT -> "#E040FB"
                    }
                    markers += ChartMarkerSpec(
                        timeSec = t,
                        colorHex = col,
                        shape = if (sig.kind.isLong) "arrowUp" else "arrowDown",
                        position = if (sig.kind.isLong) "belowBar" else "aboveBar",
                        text = sig.kind.chartTag
                    )
                }
            }
        }

        // 3. Standard Pivots & CPR
        if (overlays.pivots) {
            analysis.pivots?.namedLevels()?.forEach { (name, level) ->
                if (!level.isFinite()) return@forEach
                val col = when {
                    name.startsWith("R") -> "#EF5350"
                    name.startsWith("S") -> "#26A69A"
                    else -> "#2962FF"
                }
                priceLines += ChartPriceLineSpec("piv_$name", level, col, name, if (name == "P") LINE_STYLE_SOLID else LINE_STYLE_DASHED, if (name == "P") 2 else 1)
            }
        }

        // 4. SMC Zones, Liquidity & P/D Equilibrium
        if (overlays.smcZones) {
            analysis.smc.pointsOfInterest.take(6).forEachIndexed { idx, z ->
                val startSec = timeAt(z.originIndex.coerceIn(0, lastIdx)) ?: return@forEachIndexed
                val col = if (z.isBullish) "#26A69A" else "#EF5350"
                zoneBoxes += ChartZoneBoxSpec("smc_$idx", z.top, z.bottom, startSec, 0L, col, z.kind.name.replace('_', ' '))
            }
        }
        if (overlays.liquidity) {
            analysis.smc.liquidity.take(6).forEachIndexed { idx, lv ->
                if (!lv.price.isFinite()) return@forEachIndexed
                val col = if (lv.side.name.contains("BUY")) "#EF5350" else "#26A69A"
                priceLines += ChartPriceLineSpec("liq_$idx", lv.price, col, lv.name, LINE_STYLE_DASHED, 1)
            }
        }
        if (overlays.premiumDiscount) {
            analysis.smc.dealingRange?.equilibrium?.takeIf { it.isFinite() }?.let { eq ->
                priceLines += ChartPriceLineSpec("pd_eq", eq, "#94A3B8", "EQ 50%", LINE_STYLE_DASHED, 1)
            }
        }

        // 5. AI Patterns + Focus Setup + Red Bar
        if (overlays.chartPatterns) {
            analysis.chartPatterns.take(3).forEachIndexed { idx, pat ->
                val col = if (pat.isBullish) "#00E5A3" else "#FF5C7C"
                if (pat.breakoutLevel.isFinite()) priceLines += ChartPriceLineSpec("pat_bo_$idx", pat.breakoutLevel, "#F59E0B", "BO ${pat.type.shortBadge}", LINE_STYLE_DASHED, 1)
                if (pat.targetPrice.isFinite()) priceLines += ChartPriceLineSpec("pat_tg_$idx", pat.targetPrice, col, "Tgt ${pat.type.shortBadge}", LINE_STYLE_DASHED, 1)
                timeAt(pat.endIndex)?.let { t ->
                    markers += ChartMarkerSpec(t, col, if (pat.isBullish) "arrowUp" else "arrowDown", if (pat.isBullish) "belowBar" else "aboveBar", text = pat.type.shortBadge)
                }
            }
        }
        if (overlays.setupLevels && focusSetup != null) {
            focusSetup.entry?.takeIf { it.isFinite() }?.let { priceLines += ChartPriceLineSpec("set_e", it, "#2962FF", "Setup Entry", LINE_STYLE_SOLID, 2) }
            focusSetup.stopLoss?.takeIf { it.isFinite() }?.let { priceLines += ChartPriceLineSpec("set_sl", it, "#EF5350", "Setup SL", LINE_STYLE_SOLID, 2) }
            focusSetup.targets.take(2).forEachIndexed { i, t ->
                if (t.price.isFinite()) priceLines += ChartPriceLineSpec("set_t$i", t.price, "#26A69A", t.label, LINE_STYLE_DASHED, 1)
            }
        }
        if (overlays.firstRedRange) {
            analysis.redBar.firstRedRange?.let { fr ->
                if (fr.high.isFinite()) priceLines += ChartPriceLineSpec("fr_h", fr.high, "#EF5350", "1st Red H", LINE_STYLE_DASHED, 1)
                if (fr.low.isFinite()) priceLines += ChartPriceLineSpec("fr_l", fr.low, "#EF5350", "1st Red L", LINE_STYLE_DASHED, 1)
            }
        }
        if (overlays.range26 && range26Result != null) {
            val r26 = range26Result
            val sSec = timeAt(r26.anchorIndex.coerceIn(0, lastIdx)) ?: 0L
            if (sSec > 0L) zoneBoxes += ChartZoneBoxSpec("r26_box", r26.anchorHigh, r26.anchorLow, sSec, 0L, "#29B6F6", "2.6 Range")
            if (r26.bullLevel26.isFinite()) priceLines += ChartPriceLineSpec("r26_bu", r26.bullLevel26, "#26A69A", "+2.6x", LINE_STYLE_DASHED, 1)
            if (r26.bearLevel26.isFinite()) priceLines += ChartPriceLineSpec("r26_be", r26.bearLevel26, "#EF5350", "-2.6x", LINE_STYLE_DASHED, 1)
        }

        // 6. Top 5 TradingView Indicators
        if (overlays.halfTrendEngine && analysis.tvTop5.halfTrend.hasData) {
            val ht = analysis.tvTop5.halfTrend
            addLine("HalfTrend", "#29B6F6", ht.line)
            ht.signals.takeLast(8).forEach { s ->
                timeAt(s.index)?.let { t ->
                    markers += ChartMarkerSpec(t, if (s.isLong) "#00E676" else "#FF5252", if (s.isLong) "arrowUp" else "arrowDown", if (s.isLong) "belowBar" else "aboveBar", text = if (s.isLong) "HT BUY" else "HT SELL")
                }
            }
            ht.latestSignal?.let { s ->
                priceLines += ChartPriceLineSpec("ht_sl", s.stopLoss, "#EF5350", "HT SL", LINE_STYLE_DASHED, 1)
                s.targets.forEachIndexed { idx, th ->
                    priceLines += ChartPriceLineSpec("ht_t$idx", th.price, "#26A69A", "HT T${th.targetNumber}", LINE_STYLE_DASHED, 1)
                }
            }
        }
        if (overlays.luxyUtGodMode && analysis.tvTop5.luxyUt.hasData) {
            val lx = analysis.tvTop5.luxyUt
            addLine("Luxy UT", "#F59E0B", lx.trailLine)
            lx.actionableSignals.takeLast(8).forEach { s ->
                timeAt(s.index)?.let { t ->
                    markers += ChartMarkerSpec(t, if (s.isLong) "#00E676" else "#FF5252", if (s.isLong) "arrowUp" else "arrowDown", if (s.isLong) "belowBar" else "aboveBar", text = "UT ${s.confidenceScore}%")
                }
            }
        }
        if (overlays.trendTargetRibbon && analysis.tvTop5.trendRibbon.hasData) {
            val rb = analysis.tvTop5.trendRibbon
            addLine("Rib 8", "#26A69A", rb.ema8)
            addLine("Rib 21", "#F59E0B", rb.ema21)
            addLine("Rib 55", "#EF5350", rb.ema55)
            rb.latestSignal?.let { s ->
                priceLines += ChartPriceLineSpec("rb_sl", s.stopLoss, "#EF5350", "Rib SL", LINE_STYLE_DASHED, 1)
                s.targets.forEachIndexed { idx, th ->
                    val lbl = if (th.hitIndex != null) "Rib T${th.targetNumber} ✓" else "Rib T${th.targetNumber}"
                    priceLines += ChartPriceLineSpec("rb_t$idx", th.price, "#00E676", lbl, LINE_STYLE_DASHED, 1)
                }
            }
        }
        if (overlays.selfAwareTrend && analysis.tvTop5.selfAwareTrend.hasData) {
            val sa = analysis.tvTop5.selfAwareTrend
            addLine("Self-Aware ST", "#A855F7", sa.trailLine)
            sa.signals.takeLast(8).forEach { s ->
                timeAt(s.index)?.let { t ->
                    markers += ChartMarkerSpec(t, if (s.isLong) "#00E676" else "#FF5252", if (s.isLong) "arrowUp" else "arrowDown", if (s.isLong) "belowBar" else "aboveBar", text = "SA ${s.cleanlinessScore}")
                }
            }
        }
        if (overlays.precisionSniper && analysis.tvTop5.precisionSniper.hasData) {
            val ps = analysis.tvTop5.precisionSniper
            ps.signals.takeLast(8).forEach { s ->
                val col = when (s.grade) {
                    SniperGrade.A_PLUS -> "#00E676"
                    SniperGrade.A -> "#29B6F6"
                    SniperGrade.B -> "#F59E0B"
                }
                timeAt(s.index)?.let { t ->
                    markers += ChartMarkerSpec(t, col, if (s.isLong) "arrowUp" else "arrowDown", if (s.isLong) "belowBar" else "aboveBar", text = "${s.grade.label} ${s.score}")
                }
            }
            ps.latestSignal?.let { s ->
                priceLines += ChartPriceLineSpec("ps_sl", s.stopLoss, "#EF5350", "Sniper SL", LINE_STYLE_DASHED, 1)
                priceLines += ChartPriceLineSpec("ps_t1", s.target1, "#26A69A", "Sniper T1", LINE_STYLE_DASHED, 1)
            }
        }

        // 7. Refined 4 YouTube Shorts
        if (overlays.insideBarPro && analysis.refinedShorts.insideBars.isNotEmpty()) {
            analysis.refinedShorts.insideBars.takeLast(6).forEachIndexed { idx, ib ->
                val t = timeAt(ib.insideIndex.coerceIn(0, lastIdx)) ?: return@forEachIndexed
                markers += ChartMarkerSpec(t, if (ib.isLong) "#00E676" else "#FF5252", "square", if (ib.isLong) "belowBar" else "aboveBar", text = "IB ${ib.qualityScore}")
                if (idx == analysis.refinedShorts.insideBars.takeLast(6).lastIndex) {
                    priceLines += ChartPriceLineSpec("ib_sl", ib.stopLoss, "#EF5350", "IB SL", LINE_STYLE_DASHED, 1)
                    priceLines += ChartPriceLineSpec("ib_t1", ib.target1, "#26A69A", "IB T1", LINE_STYLE_DASHED, 1)
                }
            }
        }
        if (overlays.fiveEmaReversal) {
            addLine("5 EMA", "#F59E0B", analysis.refinedShorts.ema5)
            analysis.refinedShorts.fiveEmaSignals.takeLast(6).forEach { sig ->
                timeAt(sig.triggerIndex)?.let { t ->
                    markers += ChartMarkerSpec(t, if (sig.isLong) "#00E676" else "#FF5252", if (sig.isLong) "arrowUp" else "arrowDown", if (sig.isLong) "belowBar" else "aboveBar", text = "5EMA")
                }
            }
        }
        if (overlays.fvgIfvgPro && analysis.refinedShorts.fvgs.isNotEmpty()) {
            analysis.refinedShorts.fvgs.takeLast(8).forEachIndexed { idx, f ->
                val sSec = timeAt(f.startIndex.coerceIn(0, lastIdx)) ?: return@forEachIndexed
                val eSec = f.endIndex?.let { timeAt(it.coerceIn(0, lastIdx)) } ?: 0L
                val col = when (f.kind) {
                    FvgClassification.INVERSE_BULL, FvgClassification.INVERSE_BEAR -> "#E040FB"
                    else -> if (f.isBullish) "#26A69A" else "#EF5350"
                }
                zoneBoxes += ChartZoneBoxSpec("fvg_$idx", f.high, f.low, sSec, eSec, col, f.kind.shortLabel)
            }
        }
        if (overlays.liquiditySweepPro && analysis.refinedShorts.sweepSignals.isNotEmpty()) {
            analysis.refinedShorts.sweepSignals.takeLast(8).forEach { sw ->
                timeAt(sw.index)?.let { t ->
                    markers += ChartMarkerSpec(t, if (sw.isLong) "#00E5FF" else "#FF9100", "circle", if (sw.isLong) "belowBar" else "aboveBar", text = sw.sourceLabel)
                }
            }
        }

        // 8. Session Volume Profile (SVP)
        if (overlays.sessionVolumeProfile && analysis.sessionVp.hasData) {
            addLine("Dev POC", "#F59E0B", analysis.sessionVp.developingPocLine)
            analysis.sessionVp.sessions.takeLast(4).forEachIndexed { idx, blk ->
                val sSec = timeAt(blk.startIndex.coerceIn(0, lastIdx)) ?: return@forEachIndexed
                val eSec = timeAt(blk.endIndex.coerceIn(0, lastIdx)) ?: 0L
                zoneBoxes += ChartZoneBoxSpec("svp_va_$idx", blk.vahPrice, blk.valPrice, sSec, eSec, "#29B6F6", "${blk.sessionLabel} VA")
            }
            analysis.sessionVp.latestSession?.let { lat ->
                priceLines += ChartPriceLineSpec("svp_poc", lat.pocPrice, "#FF00FF", "SVP POC", LINE_STYLE_SOLID, 2)
                priceLines += ChartPriceLineSpec("svp_vah", lat.vahPrice, "#38BDF8", "SVP VAH", LINE_STYLE_DASHED, 1)
                priceLines += ChartPriceLineSpec("svp_val", lat.valPrice, "#38BDF8", "SVP VAL", LINE_STYLE_DASHED, 1)
            }
        }

        // 9. Volume Footprint & Delta
        if (overlays.volumeFootprintDelta && analysis.tvFootprint.hasData) {
            val pocSeries = Array<Double?>(candles.size) { null }
            analysis.tvFootprint.bars.forEach { b ->
                if (b.index in pocSeries.indices) pocSeries[b.index] = b.pocPrice
            }
            addLine("FP POC", "#FFEA00", pocSeries.toList())
            analysis.tvFootprint.stackedZones.takeLast(6).forEachIndexed { idx, z ->
                val sSec = timeAt(z.startIndex.coerceIn(0, lastIdx)) ?: return@forEachIndexed
                val eSec = z.mitigatedIndex?.let { timeAt(it.coerceIn(0, lastIdx)) } ?: 0L
                zoneBoxes += ChartZoneBoxSpec("fp_imb_$idx", z.priceHigh, z.priceLow, sSec, eSec, if (z.isBuy) "#00E676" else "#FF2D55", if (z.isBuy) "Buy Imb" else "Sell Imb")
            }
        }

        // 10. Unified Dual-Spine Volume Profile & Delta Profile (ALL symbols, NOT gated by AMD!)
        if (overlays.volumeProfile || overlays.deltaProfile) {
            val windowStart = max(0, candles.size - 120)
            val dual: DualSpineProfileSnapshot = VolumeDeltaHeatmapEngine.computeDualSpineProfile(
                candles = candles,
                footprint = analysis.tvFootprint,
                startIdx = windowStart,
                endIdxExclusive = candles.size,
                binCount = 26
            )
            if (dual.hasData) {
                val anchorStart = timeAt(windowStart) ?: 0L
                if (overlays.volumeProfile) {
                    priceLines += ChartPriceLineSpec("vp_poc", dual.pocPrice, "#FF00FF", "POC", LINE_STYLE_SOLID, 2)
                    priceLines += ChartPriceLineSpec("vp_vah", dual.vahPrice, "#38BDF8", "VAH", LINE_STYLE_DASHED, 1)
                    priceLines += ChartPriceLineSpec("vp_val", dual.valPrice, "#38BDF8", "VAL", LINE_STYLE_DASHED, 1)
                    if (anchorStart > 0L) {
                        zoneBoxes += ChartZoneBoxSpec("vp_va_box", dual.vahPrice, dual.valPrice, anchorStart, 0L, "#3B82F6", "VP 70% VA")
                    }
                    // Highlight top HVN bars on WebView engines
                    dual.bins.filter { it.isHvn && !it.isPoc }.take(4).forEachIndexed { i, b ->
                        if (anchorStart > 0L) {
                            zoneBoxes += ChartZoneBoxSpec("vp_hvn_$i", b.priceHigh, b.priceLow, anchorStart, 0L, "#2962FF", "HVN")
                        }
                    }
                }
                if (overlays.deltaProfile) {
                    priceLines += ChartPriceLineSpec("dp_poc", dual.deltaPocPrice, "#FFEA00", "Δ POC", LINE_STYLE_DASHED, 2)
                    // Top dominant buy/sell delta shelves as crisp horizontal bands
                    dual.bins
                        .sortedByDescending { abs(it.delta) }
                        .take(6)
                        .forEachIndexed { i, b ->
                            val col = if (b.delta >= 0.0) "#22C55E" else "#EF4444"
                            val lbl = if (b.delta >= 0.0) "+Δ" else "-Δ"
                            if (anchorStart > 0L) {
                                zoneBoxes += ChartZoneBoxSpec("dp_bin_$i", b.priceHigh, b.priceLow, anchorStart, 0L, col, lbl)
                            }
                        }
                }
            }
        }

        // 11. Volume Heatmap & Delta Heatmap (HeatCharting-style walls, delta bands & bubbles on ALL engines!)
        if (overlays.volumeHeatmap || overlays.deltaHeatmap) {
            val windowStart = max(0, candles.size - 110)
            val heat: HeatmapGridSnapshot = VolumeDeltaHeatmapEngine.computeHeatmap(
                candles = candles,
                footprint = analysis.tvFootprint,
                startIdx = windowStart,
                endIdxExclusive = candles.size,
                rowCount = 24
            )
            if (heat.hasData) {
                if (overlays.volumeHeatmap) {
                    heat.liquidityWalls.forEachIndexed { i, w ->
                        val sSec = timeAt(w.startIndex.coerceIn(0, lastIdx)) ?: return@forEachIndexed
                        val col = if (w.isAbsorption) "#FFD54F" else "#FF9100"
                        val lbl = if (w.isAbsorption) "ABSORB ${(w.intensity * 100).toInt()}%" else "WALL ${(w.intensity * 100).toInt()}%"
                        zoneBoxes += ChartZoneBoxSpec("vh_wall_$i", w.priceHigh, w.priceLow, sSec, 0L, col, lbl)
                    }
                    heat.tradeBubbles.takeLast(12).forEach { b ->
                        timeAt(b.barIndex)?.let { t ->
                            markers += ChartMarkerSpec(
                                timeSec = t,
                                colorHex = if (b.isBuy) "#00E676" else "#FF4D6D",
                                shape = "circle",
                                position = if (b.isBuy) "belowBar" else "aboveBar",
                                text = if (b.isBuy) "●" else "●"
                            )
                        }
                    }
                }
                if (overlays.deltaHeatmap) {
                    // Strongest persistent net-delta bands
                    val rowScores = (0 until heat.rowCount).map { r ->
                        var sum = 0f
                        for (off in 0 until heat.barCount) sum += heat.deltaAt(off, r)
                        r to (sum / max(1, heat.barCount))
                    }.filter { abs(it.second) > 0.14f }
                        .sortedByDescending { abs(it.second) }
                        .take(6)
                    val sSec = timeAt(windowStart) ?: 0L
                    rowScores.forEachIndexed { i, (r, avgD) ->
                        if (sSec > 0L) {
                            zoneBoxes += ChartZoneBoxSpec(
                                id = "dh_band_$i",
                                high = heat.rowHighs[r],
                                low = heat.rowLows[r],
                                startTimeSec = sSec,
                                endTimeSec = 0L,
                                colorHex = if (avgD > 0f) "#00E676" else "#FF2D55",
                                label = if (avgD > 0f) "Δ+ HEAT" else "Δ- HEAT"
                            )
                        }
                    }
                    heat.absorptionNodes.takeLast(8).forEach { n ->
                        timeAt(n.barIndex)?.let { t ->
                            markers += ChartMarkerSpec(
                                timeSec = t,
                                colorHex = if (n.isBullishAbsorption) "#00E5FF" else "#FFD740",
                                shape = "circle",
                                position = if (n.isBullishAbsorption) "belowBar" else "aboveBar",
                                text = "ABS"
                            )
                        }
                    }
                }
            }
        }

        // 12. 6-Type Liquidity Map (BSL, SSL, EQH, EQL, INT, EXT)
        if (overlays.liquidity6Types && analysis.sixLiquidity.hasData) {
            analysis.sixLiquidity.levels.forEachIndexed { idx, lvl ->
                val col = when (lvl.kind) {
                    SixLiquidityKind.EXTERNAL -> "#E040FB"
                    SixLiquidityKind.EQH -> "#FF5252"
                    SixLiquidityKind.EQL -> "#00E676"
                    SixLiquidityKind.BSL -> "#FF7043"
                    SixLiquidityKind.SSL -> "#26A69A"
                    SixLiquidityKind.INTERNAL -> "#38BDF8"
                }
                val tag = "${lvl.kind.shortLabel}${if (lvl.isSwept) " ✕" else ""}"
                priceLines += ChartPriceLineSpec("liq6_$idx", lvl.price, col, tag, LINE_STYLE_DASHED, if (lvl.kind == SixLiquidityKind.EXTERNAL) 2 else 1)
                lvl.sweepIndex?.let { sIdx ->
                    timeAt(sIdx)?.let { t ->
                        markers += ChartMarkerSpec(t, col, "circle", if (lvl.isAboveRangeOrPrice) "aboveBar" else "belowBar", text = "${lvl.kind.shortLabel} SWP")
                    }
                }
            }
        }

        // 13. SMC Playbook Suite (3+ Confluences, Channels, Wedges, Breakers, IDM/OF, FVG->OB, 1st Close)
        if (overlays.smcPlaybook && analysis.smcPlaybook.hasData) {
            val pb = analysis.smcPlaybook
            pb.swingZones.takeLast(6).forEachIndexed { i, z ->
                val sSec = timeAt(z.index.coerceIn(0, lastIdx)) ?: return@forEachIndexed
                zoneBoxes += ChartZoneBoxSpec("pb_sw_$i", z.zoneHigh, z.zoneLow, sSec, 0L, if (z.isHigh) "#FF5252" else "#22C55E", if (z.isHigh) "SH S/R" else "SL S/R")
            }
            pb.lineChartSrLevels.forEachIndexed { i, lvl ->
                priceLines += ChartPriceLineSpec(
                    "pb_lsr_$i",
                    lvl.price,
                    if (lvl.isResistanceBias) "#FB7185" else "#38BDF8",
                    "LINE S/R ×${lvl.touchCount}",
                    LINE_STYLE_DASHED,
                    1
                )
            }
            pb.breakers.forEachIndexed { i, bb ->
                val sSec = timeAt(bb.flipIndex.coerceIn(0, lastIdx)) ?: return@forEachIndexed
                zoneBoxes += ChartZoneBoxSpec("pb_bb_$i", bb.high, bb.low, sSec, 0L, if (bb.isBullish) "#00E676" else "#E040FB", if (bb.isBullish) "+BB" else "-BB")
            }
            pb.wedge?.let { w ->
                w.measuredMoveTarget?.let { tgt ->
                    priceLines += ChartPriceLineSpec("pb_wdg_tgt", tgt, "#FFD54F", "Wedge Tgt", LINE_STYLE_DASHED, 1)
                }
            }
            pb.markers.takeLast(10).forEach { m ->
                timeAt(m.index)?.let { t ->
                    val col = when (m.label) {
                        "IDM" -> "#FFD54F"
                        "TRAP" -> "#FF5252"
                        "MSS" -> "#00E5FF"
                        else -> "#CBD5E1"
                    }
                    markers += ChartMarkerSpec(t, col, "circle", if (m.isBullish) "belowBar" else "aboveBar", text = m.label)
                }
            }
            pb.signals.take(4).forEachIndexed { idx, s ->
                timeAt(s.index)?.let { t ->
                    val irTag = if (s.immediateRebalance) " IR" else ""
                    markers += ChartMarkerSpec(
                        timeSec = t,
                        colorHex = if (s.isLong) "#00E676" else "#FF2D55",
                        shape = if (s.isLong) "arrowUp" else "arrowDown",
                        position = if (s.isLong) "belowBar" else "aboveBar",
                        text = "${s.kind.shortLabel} ${s.grade}$irTag"
                    )
                }
                if (idx == 0) {
                    priceLines += ChartPriceLineSpec("pb_sl", s.stopLoss, "#EF5350", "${s.kind.shortLabel} SL", LINE_STYLE_DASHED, 1)
                    priceLines += ChartPriceLineSpec("pb_t1", s.target1, "#26A69A", "${s.kind.shortLabel} T1", LINE_STYLE_DASHED, 1)
                    s.sessionTpPrice?.let { tp ->
                        priceLines += ChartPriceLineSpec("pb_stp", tp, "#00E5FF", s.sessionTpLabel ?: "SESS TP", LINE_STYLE_DASHED, 1)
                    }
                }
            }
        }

        // 14. Multi-TF Volume Profile
        if (overlays.multiTfVp && analysis.multiTfVp.hasData) {
            val hvp = analysis.multiTfVp
            priceLines += ChartPriceLineSpec("mtf_poc", hvp.pocPrice, "#FF6D00", "${hvp.htfLabel} POC", LINE_STYLE_SOLID, 2)
            priceLines += ChartPriceLineSpec("mtf_vah", hvp.vahPrice, "#A855F7", "${hvp.htfLabel} VAH", LINE_STYLE_DASHED, 1)
            priceLines += ChartPriceLineSpec("mtf_val", hvp.valPrice, "#A855F7", "${hvp.htfLabel} VAL", LINE_STYLE_DASHED, 1)
        }

        // 15. Double POC Balance Badge (TPO POC == Volume POC)
        if (overlays.doublePoc && analysis.doublePoc.hasData) {
            val dp = analysis.doublePoc
            if (dp.isDoublePoc) {
                priceLines += ChartPriceLineSpec("dbl_poc", dp.balancePrice, "#FFEA00", "2×POC BAL", LINE_STYLE_DASHED, 2)
            } else {
                priceLines += ChartPriceLineSpec("tpo_poc", dp.tpoPocPrice, "#94A3B8", "TPO POC", LINE_STYLE_DASHED, 1)
            }
        }

        // 16. CVD + VWAP Bounce Trap / Absorption warnings
        if (overlays.cvdVwapTrap && analysis.cvdVwapTrap.hasData) {
            analysis.cvdVwapTrap.signals.takeLast(8).forEach { sig ->
                timeAt(sig.index)?.let { t ->
                    markers += ChartMarkerSpec(
                        timeSec = t,
                        colorHex = if (sig.kind.isBullish) "#00E5FF" else "#FF5252",
                        shape = "circle",
                        position = if (sig.kind.isBullish) "belowBar" else "aboveBar",
                        text = sig.kind.shortLabel
                    )
                }
            }
        }

        // 17. MMC Suite (11 concepts + Trade SL & Targets T1–T3)
        if (overlays.mmcConcepts && analysis.mmcConcepts.hasData) {
            val mmc = analysis.mmcConcepts
            mmc.qflLevel?.let {
                priceLines += ChartPriceLineSpec("mmc_qfl", it, "#00E5FF", "QFL", LINE_STYLE_SOLID, 2)
            }
            mmc.wickLine50?.let {
                priceLines += ChartPriceLineSpec("mmc_w50", it, "#E2E8F0", "Wick 50%", LINE_STYLE_DASHED, 1)
            }
            mmc.tradePlan?.let { tp ->
                priceLines += ChartPriceLineSpec("mmc_entry", tp.entryPrice, "#60A5FA", "MMC Entry", LINE_STYLE_SOLID, 2)
                priceLines += ChartPriceLineSpec("mmc_sl", tp.origSl, "#EF4444", "MMC SL", LINE_STYLE_DASHED, 2)
                if (kotlin.math.abs(tp.trailSl - tp.origSl) > 1e-6) {
                    priceLines += ChartPriceLineSpec("mmc_trail", tp.trailSl, "#FBBF24", tp.trailLabel, LINE_STYLE_SOLID, 2)
                }
                priceLines += ChartPriceLineSpec("mmc_t1", tp.t1, "#22C55E", "MMC T1", LINE_STYLE_DASHED, 1)
                priceLines += ChartPriceLineSpec("mmc_t2", tp.t2, "#22C55E", "MMC T2", LINE_STYLE_DASHED, 1)
                priceLines += ChartPriceLineSpec("mmc_t3", tp.t3, "#22C55E", "MMC T3", LINE_STYLE_SOLID, 2)
            }
            mmc.markers.forEach { m ->
                timeAt(m.index)?.let { t ->
                    markers += ChartMarkerSpec(
                        timeSec = t,
                        colorHex = if (m.isBullish) "#00E676" else "#FF5252",
                        shape = if (m.isBullish) "arrowUp" else "arrowDown",
                        position = if (m.isBullish) "belowBar" else "aboveBar",
                        text = m.label
                    )
                }
            }
        }

        // 18. Zonex Multi-Asset Scanners (Pattern boxes + trigger markers + Risk/Reward zones + Entry/SL/T1–T3)
        if (overlays.zonexScanners && analysis.zonexOverlay.hasData) {
            val zx = analysis.zonexOverlay
            val endSec = timeAt(lastIdx) ?: 0L
            zx.setups.take(5).forEachIndexed { idx, s ->
                val sStart = timeAt(s.startIndex.coerceIn(0, lastIdx))
                val sEnd = timeAt(s.endIndex.coerceIn(0, lastIdx))
                val colorHex = if (s.isBullish) "#06B6D4" else "#F97316"
                if (sStart != null && sEnd != null && s.patternHigh.isFinite() && s.patternLow.isFinite()) {
                    zoneBoxes += ChartZoneBoxSpec(
                        id = "zonex_box_$idx",
                        high = s.patternHigh,
                        low = s.patternLow,
                        startTimeSec = sStart,
                        endTimeSec = max(sEnd, sStart + 60L),
                        colorHex = colorHex,
                        label = "${s.shortBadge} ${s.confidenceScore}%"
                    )
                }
                if (sEnd != null) {
                    markers += ChartMarkerSpec(
                        timeSec = sEnd,
                        colorHex = if (s.isBullish) "#00E5A3" else "#FF5C7C",
                        shape = if (s.isBullish) "arrowUp" else "arrowDown",
                        position = if (s.isBullish) "belowBar" else "aboveBar",
                        text = "${s.shortBadge} ${s.confidenceScore}%"
                    )
                }
            }
            val primaryPlan = zx.setups.firstOrNull()?.tradePlan ?: zx.tradePlan
            primaryPlan?.let { tp ->
                val eStart = timeAt(tp.entryIndex.coerceIn(0, lastIdx))
                if (eStart != null && endSec >= eStart) {
                    zoneBoxes += ChartZoneBoxSpec(
                        id = "zonex_risk_zone",
                        high = max(tp.entryPrice, tp.origSl),
                        low = min(tp.entryPrice, tp.origSl),
                        startTimeSec = eStart,
                        endTimeSec = endSec,
                        colorHex = "#EF4444",
                        label = "ZX Risk"
                    )
                    zoneBoxes += ChartZoneBoxSpec(
                        id = "zonex_reward_zone",
                        high = max(tp.entryPrice, tp.t3),
                        low = min(tp.entryPrice, tp.t3),
                        startTimeSec = eStart,
                        endTimeSec = endSec,
                        colorHex = "#22C55E",
                        label = "ZX Reward"
                    )
                }
                priceLines += ChartPriceLineSpec("zonex_entry", tp.entryPrice, "#38BDF8", "ZX Entry", LINE_STYLE_SOLID, 2)
                priceLines += ChartPriceLineSpec("zonex_sl", tp.origSl, "#EF4444", "ZX SL", LINE_STYLE_DASHED, 2)
                if (kotlin.math.abs(tp.trailSl - tp.origSl) > 1e-6) {
                    priceLines += ChartPriceLineSpec("zonex_trail", tp.trailSl, "#FBBF24", tp.trailLabel, LINE_STYLE_SOLID, 2)
                }
                priceLines += ChartPriceLineSpec("zonex_t1", tp.t1, "#22C55E", "ZX T1", LINE_STYLE_DASHED, 1)
                priceLines += ChartPriceLineSpec("zonex_t2", tp.t2, "#22C55E", "ZX T2", LINE_STYLE_DASHED, 1)
                priceLines += ChartPriceLineSpec("zonex_t3", tp.t3, "#22C55E", "ZX T3", LINE_STYLE_SOLID, 2)
            }
        }

        return ParityOverlayBundle(
            priceLines = priceLines,
            zoneBoxes = zoneBoxes,
            lipiSeries = lipi,
            markers = markers.sortedBy { it.timeSec }
        )
    }
}
