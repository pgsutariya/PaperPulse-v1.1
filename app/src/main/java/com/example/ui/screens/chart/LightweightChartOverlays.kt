package com.example.ui.screens.chart

import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.EngineeredLiquidityOverlay
import com.example.domain.chart.EngineeredPoolStatus
import com.example.domain.chart.FibonacciLevels
import com.example.domain.chart.TrendikaterrTtcResult
import com.example.domain.chart.TtcMarkerKind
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
 * Colours, dash styles and emphasis follow the native canvas exactly, so a level reads the same on
 * either renderer. Overlays address bars by index into [Candle] lists; every index is resolved
 * against the same candles the chart is given and anything out of range is dropped rather than
 * guessed.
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
        tradeLines: List<GoChartTradeLine> = emptyList()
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

        return LightweightOverlayPayload(
            priceLines = priceLines,
            zoneBoxes = zoneBoxes,
            lineOverlays = lines.filter { overlay -> overlay.points.any { it.value != null } },
            markers = markers
        )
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
