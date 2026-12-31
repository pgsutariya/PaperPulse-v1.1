package com.example.ui.screens.chart

import com.example.domain.analysis.SmcPlaybookSnapshot
import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.CompiledDrawingSet
import com.example.domain.chart.EngineeredLiquidityOverlay
import com.example.domain.chart.EngineeredPoolStatus
import com.example.domain.chart.FibonacciLevels
import com.example.domain.chart.LiquidityDeltaProfilerResult
import com.example.domain.chart.TrendikaterrTtcResult
import com.example.domain.chart.TtcMarkerKind
import com.example.domain.pattern.OteFibonacciEvaluation
import com.example.domain.scripting.LipiPlotSeries
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import java.util.Locale
import kotlin.math.roundToInt

/** Everything the Lightweight Charts page needs to draw the app's analysis overlays. */
data class LightweightOverlayPayload(
    val priceLines: List<ChartPriceLineSpec> = emptyList(),
    val zoneBoxes: List<ChartZoneBoxSpec> = emptyList(),
    val lineOverlays: List<ChartLineOverlaySpec> = emptyList(),
    val markers: List<ChartMarkerSpec> = emptyList()
)

/**
 * Translates the analysis overlays [NativeFinancialChartCanvas] draws by hand into the primitives
 * Lightweight Charts provides, so switching renderer does not lose any of them:
 *
 * - Camarilla and Fibonacci levels → price lines, which also get an axis label for free
 * - engineered-liquidity boxes → zone boxes
 * - liquidity trendlines and stop-pool levels → line overlays
 * - liquidity sweeps and Trendikaterr trade marks → series markers
 * - the Trendikaterr EMA, breakout, stop and target series → line overlays, the EMA coloured
 *   point by point by its trend state
 *
 * - the GoCharting desk's user drawings → price lines (horizontal lines, Fibonacci levels), line
 *   overlays (trendlines and rays) and zone boxes
 * - Lipi script overlay plots → line overlays
 *
 * Colours, dash styles and emphasis follow the native canvas exactly, so a level reads the same on
 * either renderer. Overlays address bars by index into [Candle] lists; every index is resolved
 * against the same candles the chart is given and anything out of range is dropped rather than
 * guessed.
 *
 * Drawings are the exception: they are anchored by time, not index, and a drawing made on one
 * timeframe outlives a switch to another. Each anchor is snapped to the nearest bar, as the native
 * canvas does. That matters more here than it did there: a point at a time with no bar would make
 * Lightweight Charts insert an empty slot into the time scale and shift every bar after it.
 */
object LightweightChartOverlays {

    private const val AMBER = "#F59E0B"
    private const val SKY = "#38BDF8"
    private const val SLATE = "#94A3B8"
    private const val PURPLE = "#A855F7"
    private const val ROYAL_BLUE = "#2962FF"
    private const val TTC_GREEN = "#00E676"
    private const val TTC_RED = "#FF1744"
    private const val TTC_TRAIL = "#E040FB"

    private const val PROFILER_BSL = "#FF3B5C"
    private const val PROFILER_SSL = "#00C896"
    private const val PROFILER_HTF_BSL = "#FF9100"
    private const val PROFILER_HTF_SSL = "#00B0FF"
    private const val PROFILER_VWAP = "#FFB703"

    /** Theme-dependent bull and bear colours, the same pair the native canvas uses. */
    fun bullColor(isDark: Boolean): String = if (isDark) "#26A69A" else "#0F9D82"
    fun bearColor(isDark: Boolean): String = if (isDark) "#EF5350" else "#E02F3F"

    fun build(
        candles: List<Candle>,
        isDark: Boolean,
        camarilla: CamarillaLevels? = null,
        fibonacci: FibonacciLevels? = null,
        liquidity: EngineeredLiquidityOverlay? = null,
        trendikaterr: TrendikaterrTtcResult? = null,
        liquidityProfiler: LiquidityDeltaProfilerResult? = null,
        oteEvaluation: OteFibonacciEvaluation? = null,
        tradeLines: List<GoChartTradeLine> = emptyList(),
        drawings: CompiledDrawingSet = CompiledDrawingSet(),
        lipiPlots: List<LipiPlotSeries> = emptyList(),
        smcPlaybook: SmcPlaybookSnapshot? = null
    ): LightweightOverlayPayload {
        if (candles.isEmpty()) return LightweightOverlayPayload()
        val bull = bullColor(isDark)
        val bear = bearColor(isDark)
        val timeAt: (Int) -> Long? = { i -> candles.getOrNull(i)?.timestamp?.epochSecond }

        val priceLines = ArrayList<ChartPriceLineSpec>()
        val zoneBoxes = ArrayList<ChartZoneBoxSpec>()
        val lines = ArrayList<ChartLineOverlaySpec>()
        val markers = ArrayList<ChartMarkerSpec>()

        tradeLines.forEachIndexed { i, tl ->
            if (!tl.price.isFinite()) return@forEachIndexed
            priceLines += ChartPriceLineSpec(
                id = "trade_$i",
                price = tl.price,
                colorHex = tl.colorHex,
                title = tl.label,
                lineStyle = if (tl.dashed) LINE_STYLE_DASHED else LINE_STYLE_SOLID,
                lineWidth = tl.lineWidth.roundToInt().coerceIn(1, 4)
            )
        }

        camarilla?.namedLevels()?.forEach { (name, level) ->
            val base = when (name) {
                "H4", "H3" -> bear
                "H2", "H1" -> AMBER
                "PP" -> SLATE
                "L1", "L2" -> SKY
                else -> bull
            }
            val strong = name in setOf("H4", "H3", "L3", "L4", "PP")
            priceLines += ChartPriceLineSpec(
                id = "cam_$name",
                price = level,
                colorHex = rgba(base, if (strong) 0.9 else 0.55),
                title = "Cam $name",
                lineStyle = if (name == "PP") LINE_STYLE_SOLID else LINE_STYLE_DASHED,
                lineWidth = if (name == "PP") 2 else 1
            )
        }

        fibonacci?.let { fib ->
            fib.retracements.forEachIndexed { i, ret ->
                val golden = ret.ratio == 0.382 || ret.ratio == 0.5 || ret.ratio == 0.618
                priceLines += ChartPriceLineSpec(
                    id = "fibret_$i",
                    price = ret.price,
                    colorHex = if (golden) rgba(AMBER, 0.78) else rgba(PURPLE, 0.5),
                    title = ret.label,
                    lineStyle = LINE_STYLE_DASHED,
                    lineWidth = 1
                )
            }
            fib.pivotNamedLevels().forEach { (name, level) ->
                val base = when {
                    name.contains("R") -> bear
                    name.contains("S") -> bull
                    else -> ROYAL_BLUE
                }
                val isPivot = name == "Fib P"
                priceLines += ChartPriceLineSpec(
                    id = "fibpiv_$name",
                    price = level,
                    colorHex = rgba(base, 0.8),
                    title = name,
                    lineStyle = if (isPivot) LINE_STYLE_SOLID else LINE_STYLE_DASHED,
                    lineWidth = if (isPivot) 2 else 1
                )
            }
        }

        liquidity?.let { liq ->
            val lastIndex = candles.lastIndex
            liq.boxes.forEachIndexed { i, box ->
                val start = timeAt(box.startIndex.coerceIn(0, lastIndex)) ?: return@forEachIndexed
                val end = timeAt(box.endIndex.coerceIn(0, lastIndex)) ?: 0L
                zoneBoxes += ChartZoneBoxSpec(
                    id = "liqbox_$i",
                    high = box.high,
                    low = box.low,
                    startTimeSec = start,
                    endTimeSec = end,
                    colorHex = SKY
                )
            }
            liq.trendlines.forEachIndexed { i, tl ->
                val s = tl.startIndex.coerceIn(0, lastIndex)
                val e = tl.endIndex.coerceIn(s, lastIndex)
                val ts = timeAt(s) ?: return@forEachIndexed
                val te = timeAt(e) ?: return@forEachIndexed
                if (te <= ts) return@forEachIndexed
                lines += ChartLineOverlaySpec(
                    id = "liqtl_$i",
                    colorHex = if (tl.isBuySide) bear else bull,
                    points = listOf(ChartLinePoint(ts, tl.priceAt(s)), ChartLinePoint(te, tl.priceAt(e))),
                    width = 2,
                    lineStyle = LINE_STYLE_DASHED
                )
            }
            liq.clusters.forEachIndexed { i, cl ->
                // The native canvas draws a stop pool from its first touch to the right edge.
                val s = cl.startIndex.coerceIn(0, lastIndex)
                val ts = timeAt(s) ?: return@forEachIndexed
                val te = timeAt(lastIndex) ?: return@forEachIndexed
                if (te <= ts || !cl.price.isFinite()) return@forEachIndexed
                val base = when {
                    cl.status == EngineeredPoolStatus.SWEPT -> AMBER
                    cl.isBuySide -> bear
                    else -> bull
                }
                lines += ChartLineOverlaySpec(
                    id = "liqcl_$i",
                    colorHex = rgba(base, 0.85),
                    points = listOf(ChartLinePoint(ts, cl.price), ChartLinePoint(te, cl.price)),
                    width = 1,
                    lineStyle = LINE_STYLE_DASHED
                )
            }
            liq.sweeps.forEach { sw ->
                val t = timeAt(sw.index) ?: return@forEach
                markers += ChartMarkerSpec(
                    timeSec = t,
                    colorHex = if (sw.direction == SignalDirection.LONG) bull else bear,
                    shape = "circle",
                    position = "atPriceMiddle",
                    price = sw.sweepExtreme
                )
            }
        }

        trendikaterr?.let { ttc ->
            lines += seriesOverlay(
                id = "ttc_ema11",
                candles = candles,
                values = ttc.ema11,
                colorHex = ROYAL_BLUE,
                width = 2,
                pointColor = { i -> ttc.emaStates.getOrNull(i)?.colorHex ?: SLATE }
            )
            lines += seriesOverlay("ttc_breakout", candles, ttc.breakoutLevelSeries, rgba(AMBER, 0.85), width = 1)
            lines += seriesOverlay("ttc_sl", candles, ttc.activeSlSeries, TTC_TRAIL, width = 2)
            lines += seriesOverlay("ttc_tp", candles, ttc.activeTpSeries, TTC_GREEN, width = 1)

            // The native canvas shows the ten most recent trade marks, so does this.
            ttc.markers.takeLast(10).forEach { mk ->
                val t = timeAt(mk.index) ?: return@forEach
                markers += ChartMarkerSpec(
                    timeSec = t,
                    colorHex = when (mk.kind) {
                        TtcMarkerKind.BUY -> ROYAL_BLUE
                        TtcMarkerKind.SELL -> TTC_RED
                        TtcMarkerKind.EXIT_TP -> TTC_GREEN
                        TtcMarkerKind.EXIT_TRAIL -> TTC_TRAIL
                        TtcMarkerKind.EXIT_SL -> bear
                        TtcMarkerKind.EXIT_EOD -> AMBER
                    },
                    shape = "circle",
                    position = "atPriceMiddle",
                    price = mk.price,
                    text = mk.kind.label
                )
            }
        }

        liquidityProfiler?.let { prof ->
            val lastIndex = candles.lastIndex
            if (prof.vwapSeries.any { it != null && it.isFinite() }) {
                lines += seriesOverlay(
                    id = "liqprof_vwap",
                    candles = candles,
                    values = prof.vwapSeries,
                    colorHex = PROFILER_VWAP,
                    width = 2
                )
            }
            prof.allZones.forEach { zone ->
                val start = timeAt(zone.startIndex.coerceIn(0, lastIndex)) ?: return@forEach
                val end = timeAt(zone.endIndex.coerceIn(0, lastIndex)) ?: 0L
                val zColor = when {
                    zone.isSwept -> SLATE
                    zone.isHtf && zone.isBsl -> PROFILER_HTF_BSL
                    zone.isHtf -> PROFILER_HTF_SSL
                    zone.isBsl -> PROFILER_BSL
                    else -> PROFILER_SSL
                }
                zoneBoxes += ChartZoneBoxSpec(
                    id = "liqprof_${zone.id}",
                    high = zone.top,
                    low = zone.bottom,
                    startTimeSec = start,
                    endTimeSec = end,
                    colorHex = zColor,
                    label = zone.labelText
                )
            }
            prof.signals.takeLast(12).forEach { sig ->
                val t = timeAt(sig.index) ?: return@forEach
                val isLong = sig.direction == SignalDirection.LONG
                val sigColor = when {
                    isLong && sig.isHtfConfluent -> TTC_GREEN
                    isLong -> PROFILER_SSL
                    sig.isHtfConfluent -> TTC_RED
                    else -> PROFILER_BSL
                }
                markers += ChartMarkerSpec(
                    timeSec = t,
                    colorHex = sigColor,
                    shape = if (isLong) "arrowUp" else "arrowDown",
                    position = if (isLong) "belowBar" else "aboveBar",
                    price = sig.markerPrice,
                    text = sig.tagText
                )
            }
            if (prof.config.showLevels) {
                prof.activeTradeLevels?.let { lvl ->
                    val slColor = if (lvl.isBeLocked) PROFILER_VWAP else PROFILER_BSL
                    val slTitle = if (lvl.isBeLocked) "BE SL (LOCKED)" else "SL"
                    if (lvl.entry.isFinite()) {
                        priceLines += ChartPriceLineSpec(
                            id = "liqprof_entry",
                            price = lvl.entry,
                            colorHex = ROYAL_BLUE,
                            title = "ENTRY",
                            lineStyle = LINE_STYLE_SOLID,
                            lineWidth = 2
                        )
                    }
                    if (lvl.currentSl.isFinite()) {
                        priceLines += ChartPriceLineSpec(
                            id = "liqprof_sl",
                            price = lvl.currentSl,
                            colorHex = slColor,
                            title = slTitle,
                            lineStyle = LINE_STYLE_DASHED,
                            lineWidth = 2
                        )
                    }
                    if (lvl.tp1.isFinite()) {
                        priceLines += ChartPriceLineSpec(
                            id = "liqprof_tp1",
                            price = lvl.tp1,
                            colorHex = PROFILER_SSL,
                            title = "TP1 (${String.format(Locale.US, "%.2g", lvl.tp1Mult)}R)",
                            lineStyle = LINE_STYLE_DASHED,
                            lineWidth = 1
                        )
                    }
                    if (lvl.tp2.isFinite()) {
                        priceLines += ChartPriceLineSpec(
                            id = "liqprof_tp2",
                            price = lvl.tp2,
                            colorHex = PROFILER_SSL,
                            title = "TP2 (${String.format(Locale.US, "%.2g", lvl.tp2Mult)}R)",
                            lineStyle = LINE_STYLE_DASHED,
                            lineWidth = 1
                        )
                    }
                    if (lvl.tp3.isFinite()) {
                        priceLines += ChartPriceLineSpec(
                            id = "liqprof_tp3",
                            price = lvl.tp3,
                            colorHex = TTC_GREEN,
                            title = "TP3 (${String.format(Locale.US, "%.2g", lvl.tp3Mult)}R)",
                            lineStyle = LINE_STYLE_SOLID,
                            lineWidth = 2
                        )
                    }
                }
            }
        }

        oteEvaluation?.let { ote ->
            val lastIndex = candles.lastIndex
            val originTime = timeAt(ote.originBarIndex.coerceIn(0, lastIndex))
            val endTime = timeAt(lastIndex)
            if (originTime != null && endTime != null) {
                zoneBoxes += ChartZoneBoxSpec(
                    id = "ote_golden_zone",
                    high = maxOf(ote.level618, ote.level790),
                    low = minOf(ote.level618, ote.level790),
                    startTimeSec = originTime,
                    endTimeSec = endTime,
                    colorHex = AMBER,
                    label = "OTE 0.618-0.79"
                )
            }
            listOf(
                Triple("ote_618", ote.level618, AMBER to "OTE 0.618"),
                Triple("ote_705", ote.level705, PROFILER_VWAP to "OTE 0.705"),
                Triple("ote_790", ote.level790, AMBER to "OTE 0.790"),
                Triple("ote_bos", ote.brokenLevel, SKY to "BoS"),
                Triple("ote_sl", ote.stopLoss, bear to "OTE 1.00 SL"),
                Triple("ote_ent", ote.entryPrice, ROYAL_BLUE to "OTE Entry"),
                Triple("ote_t1", ote.target1, bull to "OTE T1"),
                Triple("ote_t2", ote.target2, bull to "OTE T2")
            ).forEach { (id, price, colorTitle) ->
                if (price.isFinite()) {
                    priceLines += ChartPriceLineSpec(
                        id = id,
                        price = price,
                        colorHex = colorTitle.first,
                        title = colorTitle.second,
                        lineStyle = if (id == "ote_705" || id == "ote_ent") LINE_STYLE_SOLID else LINE_STYLE_DASHED,
                        lineWidth = if (id == "ote_705" || id == "ote_ent") 2 else 1
                    )
                }
            }
        }

        addDrawings(candles, drawings, priceLines, lines, zoneBoxes)

        // Only overlay plots belong on the price chart; the native canvas draws no others either.
        lipiPlots.filter { it.isOverlay }.forEachIndexed { i, plot ->
            lines += seriesOverlay("lipi_$i", candles, plot.values, plot.colorHex, width = 2)
        }

        smcPlaybook?.let { pb ->
            val lastIndex = candles.lastIndex
            fun addPlaybookDiagonal(
                id: String,
                startIdxRaw: Int,
                endIdxRaw: Int,
                startPrice: Double,
                endPrice: Double,
                colorHex: String,
                lineStyle: Int,
                width: Int = 2
            ) {
                val s = startIdxRaw.coerceIn(0, lastIndex)
                val e = endIdxRaw.coerceIn(s, lastIndex)
                val ts = timeAt(s) ?: return
                val te = timeAt(e) ?: return
                if (te <= ts || !startPrice.isFinite() || !endPrice.isFinite()) return
                lines += ChartLineOverlaySpec(
                    id = id,
                    colorHex = colorHex,
                    points = listOf(
                        ChartLinePoint(ts, startPrice),
                        ChartLinePoint(te, endPrice)
                    ),
                    width = width,
                    lineStyle = lineStyle
                )
            }
            pb.channel?.let { ch ->
                addPlaybookDiagonal("pb_ch_upper", ch.startIndex, ch.endIndex, ch.upperStartPrice, ch.upperEndPrice, "#EF5350", LINE_STYLE_DASHED, width = 2)
                addPlaybookDiagonal("pb_ch_lower", ch.startIndex, ch.endIndex, ch.lowerStartPrice, ch.lowerEndPrice, "#26A69A", LINE_STYLE_DASHED, width = 2)
            }
            pb.wedge?.let { wd ->
                addPlaybookDiagonal("pb_wd_upper", wd.startIndex, wd.endIndex, wd.upperStartPrice, wd.upperEndPrice, "#FF9100", LINE_STYLE_SOLID, width = 2)
                addPlaybookDiagonal("pb_wd_lower", wd.startIndex, wd.endIndex, wd.lowerStartPrice, wd.lowerEndPrice, "#00E5FF", LINE_STYLE_SOLID, width = 2)
            }
        }

        return LightweightOverlayPayload(
            priceLines = priceLines,
            zoneBoxes = zoneBoxes,
            lineOverlays = lines.filter { overlay -> overlay.points.any { it.value != null } },
            markers = markers
        )
    }

    private fun addDrawings(
        candles: List<Candle>,
        drawings: CompiledDrawingSet,
        priceLines: MutableList<ChartPriceLineSpec>,
        lines: MutableList<ChartLineOverlaySpec>,
        zoneBoxes: MutableList<ChartZoneBoxSpec>
    ) {
        drawings.horizontalLevels.forEach { lvl ->
            val price = lvl.price.toDouble()
            if (!price.isFinite()) return@forEach
            priceLines += ChartPriceLineSpec(
                id = "draw_${lvl.id}",
                price = price,
                colorHex = lvl.colorHex,
                title = lvl.label,
                lineStyle = if (lvl.dashed) LINE_STYLE_DASHED else LINE_STYLE_SOLID,
                lineWidth = 1
            )
        }

        val lastIndex = candles.lastIndex
        drawings.trendSegments.forEach { seg ->
            var i1 = nearestIndex(candles, seg.timeStartSec)
            var i2 = nearestIndex(candles, seg.timeEndSec)
            var p1 = seg.priceStart.toDouble()
            var p2 = seg.priceEnd.toDouble()
            if (i1 > i2) {
                // Drawn right to left: same line, but the series needs ascending time.
                i1 = i2.also { i2 = i1 }
                p1 = p2.also { p2 = p1 }
            }
            // Both anchors on one bar: a vertical line, which a time series cannot draw.
            if (i1 == i2 || !p1.isFinite() || !p2.isFinite()) return@forEach
            if (seg.extendRight && i2 < lastIndex) {
                // A ray continues at the same slope per bar to the newest bar, as the native canvas
                // extends it to the right edge.
                val slopePerBar = (p2 - p1) / (i2 - i1)
                p2 += slopePerBar * (lastIndex - i2)
                i2 = lastIndex
            }
            lines += ChartLineOverlaySpec(
                id = "draw_${seg.id}",
                colorHex = seg.colorHex,
                points = listOf(
                    ChartLinePoint(candles[i1].timestamp.epochSecond, p1),
                    ChartLinePoint(candles[i2].timestamp.epochSecond, p2)
                ),
                width = 2
            )
        }

        drawings.zones.forEach { z ->
            val i1 = nearestIndex(candles, minOf(z.timeStartSec, z.timeEndSec))
            zoneBoxes += ChartZoneBoxSpec(
                id = "draw_${z.id}",
                high = z.priceHigh.toDouble(),
                low = z.priceLow.toDouble(),
                startTimeSec = candles[i1].timestamp.epochSecond,
                // A supply/demand zone projects forward: it runs from its first anchor to the right
                // edge. (The native canvas spans the whole width, left edge included.)
                endTimeSec = 0L,
                colorHex = z.colorHex,
                label = z.label
            )
        }
    }

    /** Index of the bar whose time is closest to [timeSec]; [candles] must be in time order. */
    internal fun nearestIndex(candles: List<Candle>, timeSec: Long): Int {
        var lo = 0
        var hi = candles.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (candles[mid].timestamp.epochSecond < timeSec) lo = mid + 1 else hi = mid
        }
        // lo is the first bar at or after timeSec; the one before it may be closer.
        if (lo > 0) {
            val before = timeSec - candles[lo - 1].timestamp.epochSecond
            val after = candles[lo].timestamp.epochSecond - timeSec
            if (before <= after) return lo - 1
        }
        return lo
    }

    /**
     * A per-bar series as a line overlay. Nulls inside the series become gaps, so a stop line that
     * exists only while a trade is open is not joined to the next trade's by a diagonal; leading and
     * trailing nulls are trimmed so the payload carries no dead points.
     */
    private fun seriesOverlay(
        id: String,
        candles: List<Candle>,
        values: List<Double?>,
        colorHex: String,
        width: Int,
        pointColor: ((Int) -> String)? = null
    ): ChartLineOverlaySpec {
        val first = values.indexOfFirst { it != null && it.isFinite() }
        val last = values.indexOfLast { it != null && it.isFinite() }
        val points = if (first < 0) {
            emptyList()
        } else {
            (first..minOf(last, candles.lastIndex)).map { i ->
                val v = values[i]?.takeIf { it.isFinite() }
                ChartLinePoint(
                    timeSec = candles[i].timestamp.epochSecond,
                    value = v,
                    colorHex = if (v != null) pointColor?.invoke(i) else null
                )
            }
        }
        return ChartLineOverlaySpec(id = id, colorHex = colorHex, points = points, width = width)
    }

    /** `#RRGGBB` plus an alpha as a CSS `rgba(...)` string; anything else passes through unchanged. */
    fun rgba(hex: String, alpha: Double): String {
        val h = hex.removePrefix("#")
        if (h.length != 6) return hex
        val r = h.substring(0, 2).toIntOrNull(16) ?: return hex
        val g = h.substring(2, 4).toIntOrNull(16) ?: return hex
        val b = h.substring(4, 6).toIntOrNull(16) ?: return hex
        return "rgba($r,$g,$b,${String.format(Locale.ROOT, "%.2f", alpha.coerceIn(0.0, 1.0))})"
    }
}
