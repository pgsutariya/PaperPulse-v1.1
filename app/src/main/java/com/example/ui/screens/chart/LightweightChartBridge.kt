package com.example.ui.screens.chart

import android.webkit.JavascriptInterface
import com.example.domain.signal.Candle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Live crosshair OHLCV readout forwarded from Lightweight Charts to the header ABOVE the chart. */
data class CrosshairState(
    val timeSec: Long = 0L,
    val open: Double = 0.0,
    val high: Double = 0.0,
    val low: Double = 0.0,
    val close: Double = 0.0,
    val volume: Double = 0.0,
    val isHovering: Boolean = false
) {
    val hasData: Boolean get() = timeSec > 0L && close > 0.0
    val isBullish: Boolean get() = close >= open
}

data class ChartClickEvent(
    val x: Float,
    val y: Float,
    val price: Double,
    val timeSec: Long
)

data class VisibleLogicalRange(
    val from: Double,
    val to: Double
)

data class ChartPriceLineSpec(
    val id: String,
    val price: Double,
    val colorHex: String,
    val title: String = "",
    /** Lightweight Charts LineStyle: 0 solid, 1 dotted, 2 dashed. Dashed was the old fixed style. */
    val lineStyle: Int = LINE_STYLE_DASHED,
    val lineWidth: Int = 1
)

const val LINE_STYLE_SOLID = 0
const val LINE_STYLE_DASHED = 2

/**
 * One point of a [ChartLineOverlaySpec]. A null [value] is a deliberate gap: the chart draws
 * nothing there instead of joining the points on either side, which is what keeps a stop-loss line
 * for one trade from being connected to the next trade's by a diagonal across the gap.
 */
data class ChartLinePoint(
    val timeSec: Long,
    val value: Double?,
    val colorHex: String? = null
)

/** A free-form line drawn over the price series: an indicator, a trendline, a trailing stop. */
data class ChartLineOverlaySpec(
    val id: String,
    val colorHex: String,
    val points: List<ChartLinePoint>,
    val width: Int = 2,
    val lineStyle: Int = LINE_STYLE_SOLID
)

/**
 * A marker on the main price series. [position] is one of the library's `aboveBar`, `belowBar`,
 * `inBar`, `atPriceTop`, `atPriceMiddle`, `atPriceBottom`; the `atPrice*` positions use [price].
 */
data class ChartMarkerSpec(
    val timeSec: Long,
    val colorHex: String,
    val shape: String = "circle",
    val position: String = "atPriceMiddle",
    val price: Double? = null,
    val text: String = ""
)

/** Where the WebView chart is in its lifecycle; [FAILED] means "draw the native chart instead". */
enum class ChartRenderStatus { LOADING, READY, FAILED }

data class ChartZoneBoxSpec(
    val id: String,
    val high: Double,
    val low: Double,
    val startTimeSec: Long,
    val endTimeSec: Long = 0L,
    val colorHex: String,
    val label: String = ""
)

/**
 * Android <-> JS bridge exposed to `chart.html` under the name `"PaperPulseBridge"`.
 *
 * Crosshair updates flow into [crosshairState] so Compose renders the OHLC header ABOVE the chart
 * rather than drawing overlays over the WebView touch surface.
 */
class PaperPulseBridgeImpl(
    private val onChartClickCallback: (ChartClickEvent) -> Unit = {},
    private val onLastPriceLabelTappedCallback: (Double) -> Unit = {},
    private val onLastPriceLabelDraggedCallback: (Double) -> Unit = {},
    private val onVisibleRangeChangedCallback: (VisibleLogicalRange) -> Unit = {},
    private val onChartReadyCallback: () -> Unit = {},
    /** Unique per-WebView bridge identifier (strictly distinct per cell in Multi-Chart mode). */
    val bridgeId: String = "chart_bridge_default"
) {
    private val _crosshairState = MutableStateFlow(CrosshairState())
    val crosshairState: StateFlow<CrosshairState> = _crosshairState.asStateFlow()

    private val _status = MutableStateFlow(ChartRenderStatus.LOADING)

    /**
     * Whether the page has built its chart. The WebView host watches this to decide between the
     * Lightweight Charts surface and the native canvas: the native canvas was adopted in the first
     * place because a WebView chart could come up black, so a page that fails, or never reports in,
     * falls back to it rather than leaving an empty rectangle.
     */
    val status: StateFlow<ChartRenderStatus> = _status.asStateFlow()

    private val _failureReason = MutableStateFlow<String?>(null)

    /** Why the web chart was given up on, for the note shown over the native fallback. */
    val failureReason: StateFlow<String?> = _failureReason.asStateFlow()

    /**
     * Called by the host when the page never reported in, drew nothing, or the WebView could not
     * be created.
     */
    fun markFailed(reason: String? = null) {
        if (reason != null) _failureReason.value = reason
        _status.value = ChartRenderStatus.FAILED
    }

    /**
     * A bridge is remembered by its caller and can outlive the WebView it was attached to. A new
     * page starts over, so a READY left behind by the last one cannot vouch for this one.
     */
    fun resetForNewPage() {
        _failureReason.value = null
        _status.value = ChartRenderStatus.LOADING
    }

    @JavascriptInterface
    fun onCrosshairMove(
        time: Double,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double,
        isHovering: Boolean
    ) {
        if (!close.isFinite() || close <= 0.0) return
        _crosshairState.value = CrosshairState(
            timeSec = time.toLong().coerceAtLeast(0L),
            open = if (open.isFinite()) open else close,
            high = if (high.isFinite()) high else close,
            low = if (low.isFinite()) low else close,
            close = close,
            volume = if (volume.isFinite() && volume >= 0.0) volume else 0.0,
            isHovering = isHovering
        )
    }

    @JavascriptInterface
    fun onChartClick(x: Double, y: Double, price: Double, time: Double) {
        if (!x.isFinite() || !y.isFinite()) return
        onChartClickCallback(
            ChartClickEvent(
                x = x.toFloat(),
                y = y.toFloat(),
                price = if (price.isFinite()) price else 0.0,
                timeSec = if (time.isFinite()) time.toLong().coerceAtLeast(0L) else 0L
            )
        )
    }

    @JavascriptInterface
    fun onLastPriceLabelTapped(lastPrice: Double) {
        if (!lastPrice.isFinite() || lastPrice <= 0.0) return
        onLastPriceLabelTappedCallback(lastPrice)
    }

    @JavascriptInterface
    fun onLastPriceLabelDragged(dy: Double) {
        if (!dy.isFinite()) return
        onLastPriceLabelDraggedCallback(dy)
    }

    @JavascriptInterface
    fun onVisibleRangeChanged(from: Double, to: Double) {
        if (!from.isFinite() || !to.isFinite()) return
        onVisibleRangeChangedCallback(VisibleLogicalRange(from = from, to = to))
    }

    @JavascriptInterface
    fun onChartReady() {
        if (_status.value != ChartRenderStatus.FAILED) _status.value = ChartRenderStatus.READY
        onChartReadyCallback()
    }

    /** The page could not build a chart, e.g. the bundled library failed to load. */
    @JavascriptInterface
    fun onChartFailed(reason: String?) {
        android.util.Log.w("PaperPulseChart", "Chart page could not build a chart: $reason")
        val why = "the chart page could not start" + (reason?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
        ChartHealthLog.record("FAILED · $why")
        _failureReason.value = why
        _status.value = ChartRenderStatus.FAILED
    }
}

@Serializable
private data class JsCandlePoint(
    val time: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double
)

@Serializable
private data class JsLinePoint(
    val time: Long,
    /** Null encodes a whitespace point — a gap in the line rather than a join across it. */
    val value: Double?,
    val color: String? = null
)

@Serializable
private data class JsLineOverlay(
    val id: String,
    val color: String,
    val width: Int,
    val style: Int,
    val points: List<JsLinePoint>
)

@Serializable
private data class JsMarker(
    val time: Long,
    val position: String,
    val color: String,
    val shape: String,
    val text: String,
    val price: Double? = null
)

@Serializable
private data class JsVolumePoint(
    val time: Long,
    val value: Double,
    val color: String
)

@Serializable
private data class JsVisibilityOptions(
    val sma20: Boolean,
    val volume: Boolean,
    val renko: Boolean
)

/**
 * Pure-Kotlin JSON & JS command formatter for `window.PaperPulse.*` inside `chart.html`.
 */
object LightweightChartJsCommands {

    private val json = Json { encodeDefaults = true }

    private fun dedupeOrderedIndices(candles: List<Candle>): List<Pair<Long, Int>> {
        val seen = LinkedHashMap<Long, Int>(candles.size)
        candles.forEachIndexed { idx, c ->
            val sec = c.timestamp.epochSecond
            if (sec > 0L && c.open.isFinite() && c.high.isFinite() && c.low.isFinite() && c.close.isFinite()) {
                seen[sec] = idx
            }
        }
        return seen.entries.sortedBy { it.key }.map { it.key to it.value }
    }

    fun candlesJson(candles: List<Candle>): String {
        val points = dedupeOrderedIndices(candles).map { (sec, idx) ->
            val c = candles[idx]
            JsCandlePoint(
                time = sec,
                open = c.open,
                high = c.high,
                low = c.low,
                close = c.close,
                volume = c.volume.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            )
        }
        return json.encodeToString(points)
    }

    /**
     * A line aligned to [candles]. Leading nulls are dropped, but a null after the line has started
     * is kept as a gap. Dropping those too made the chart join the last point before a gap to the
     * first one after it — which for the alternating Renko bull/bear trails meant a straight line
     * drawn right through the phase where that trail does not exist.
     */
    fun lineSeriesJson(candles: List<Candle>, values: List<Double?>): String {
        val points = ArrayList<JsLinePoint>()
        dedupeOrderedIndices(candles).forEach { (sec, idx) ->
            val v = values.getOrNull(idx)?.takeIf { it.isFinite() }
            if (v == null && points.isEmpty()) return@forEach
            points.add(JsLinePoint(time = sec, value = v))
        }
        while (points.isNotEmpty() && points.last().value == null) points.removeAt(points.lastIndex)
        return json.encodeToString(points)
    }

    fun lineOverlaysJson(overlays: List<ChartLineOverlaySpec>): String =
        json.encodeToString(
            overlays.map { o ->
                JsLineOverlay(
                    id = o.id,
                    color = o.colorHex,
                    width = o.width.coerceIn(1, 4),
                    style = o.lineStyle,
                    points = o.points
                        .filter { it.timeSec > 0L }
                        .map { p ->
                            JsLinePoint(
                                time = p.timeSec,
                                value = p.value?.takeIf { it.isFinite() },
                                color = p.colorHex
                            )
                        }
                )
            }
        )

    fun markersJson(markers: List<ChartMarkerSpec>): String =
        json.encodeToString(
            markers
                .filter { it.timeSec > 0L }
                .sortedBy { it.timeSec }
                .map { m ->
                    JsMarker(
                        time = m.timeSec,
                        position = m.position,
                        color = m.colorHex,
                        shape = m.shape,
                        text = m.text,
                        price = m.price?.takeIf { it.isFinite() }
                    )
                }
        )

    fun volumeJson(candles: List<Candle>): String {
        val points = dedupeOrderedIndices(candles).map { (sec, idx) ->
            val c = candles[idx]
            val bull = c.close >= c.open
            JsVolumePoint(
                time = sec,
                value = c.volume.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                color = if (bull) "rgba(38,166,154,0.48)" else "rgba(239,83,80,0.48)"
            )
        }
        return json.encodeToString(points)
    }

    fun visibilityJson(sma20: Boolean, volume: Boolean, renko: Boolean): String =
        json.encodeToString(JsVisibilityOptions(sma20 = sma20, volume = volume, renko = renko))

    fun quoteJsString(raw: String): String = json.encodeToString(raw)

    fun setCandlesJs(candlesJson: String): String =
        "window.PaperPulse && window.PaperPulse.setCandles(${quoteJsString(candlesJson)});"

    fun setSma20Js(smaJson: String): String =
        "window.PaperPulse && window.PaperPulse.setSMA20(${quoteJsString(smaJson)});"

    fun setVolumeJs(volumeJson: String): String =
        "window.PaperPulse && window.PaperPulse.setVolume(${quoteJsString(volumeJson)});"

    fun setRenkoTrailJs(bullJson: String, bearJson: String): String =
        "window.PaperPulse && window.PaperPulse.setRenkoTrail(${quoteJsString(bullJson)}, ${quoteJsString(bearJson)});"

    fun setVisibilityJs(visibilityJson: String): String =
        "window.PaperPulse && window.PaperPulse.setSeriesVisibility(${quoteJsString(visibilityJson)});"

    fun addPriceLineJs(spec: ChartPriceLineSpec): String =
        "window.PaperPulse && window.PaperPulse.addPriceLine(${quoteJsString(spec.id)}, ${spec.price}, ${quoteJsString(spec.colorHex)}, ${quoteJsString(spec.title)}, ${spec.lineStyle}, ${spec.lineWidth.coerceIn(1, 4)});"

    fun setLineOverlaysJs(overlaysJson: String): String =
        "window.PaperPulse && window.PaperPulse.setLineOverlays(${quoteJsString(overlaysJson)});"

    fun setMarkersJs(markersJson: String): String =
        "window.PaperPulse && window.PaperPulse.setMarkers(${quoteJsString(markersJson)});"

    fun setThemeJs(isDark: Boolean): String =
        "window.PaperPulse && window.PaperPulse.setTheme(${quoteJsString(if (isDark) "dark" else "light")});"

    fun setChartStyleJs(style: LightweightChartStyle): String =
        "window.PaperPulse && window.PaperPulse.setChartStyle(${quoteJsString(style.jsName)});"

    fun setLogScaleJs(enabled: Boolean): String =
        "window.PaperPulse && window.PaperPulse.setLogScale($enabled);"

    fun setMagnetJs(enabled: Boolean): String =
        "window.PaperPulse && window.PaperPulse.setMagnet($enabled);"

    fun setTimeZoneJs(zoneId: String): String =
        "window.PaperPulse && window.PaperPulse.setTimeZone(${quoteJsString(zoneId)});"

    fun setWatermarkJs(text: String): String =
        "window.PaperPulse && window.PaperPulse.setWatermark(${quoteJsString(text)});"

    /** The instrument on screen; the Candlekit library saves user drawings per symbol. */
    fun setSymbolJs(symbol: String): String =
        "window.PaperPulse && window.PaperPulse.setSymbol && window.PaperPulse.setSymbol(${quoteJsString(symbol)});"

    /** The page URL for [library]; the engine rides in the fragment, see chart.html. */
    fun pageUrl(library: ChartLibrary): String =
        "file:///android_asset/chart.html#engine=${library.engineId}"

    fun addZoneBoxJs(spec: ChartZoneBoxSpec): String =
        "window.PaperPulse && window.PaperPulse.addZoneBox(${quoteJsString(spec.id)}, ${spec.high}, ${spec.low}, ${spec.startTimeSec}, ${spec.endTimeSec}, ${quoteJsString(spec.colorHex)}, ${quoteJsString(spec.label)});"

    fun clearOverlaysJs(): String =
        "window.PaperPulse && window.PaperPulse.clearOverlays();"

    fun fitContentJs(): String =
        "window.PaperPulse && window.PaperPulse.fitContent();"

    fun setVisibleRangeJs(from: Double, to: Double): String =
        "window.PaperPulse && window.PaperPulse.setVisibleRange($from, $to);"
}

/**
 * How the main price series is drawn. Heikin-Ashi is not listed: it is ordinary candles over
 * transformed bars, so the host transforms the candles and sends [CANDLES].
 */
enum class LightweightChartStyle(val jsName: String) {
    CANDLES("candles"),
    HOLLOW("hollow"),
    AREA("area"),
    /** Closing prices as a plain line: the area series with its fill turned off. */
    LINE("line")
}
