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
    val title: String = ""
)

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
        onChartReadyCallback()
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
    val value: Double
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

    fun lineSeriesJson(candles: List<Candle>, values: List<Double?>): String {
        val points = dedupeOrderedIndices(candles).mapNotNull { (sec, idx) ->
            val v = values.getOrNull(idx) ?: return@mapNotNull null
            if (!v.isFinite()) return@mapNotNull null
            JsLinePoint(time = sec, value = v)
        }
        return json.encodeToString(points)
    }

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
        "window.PaperPulse && window.PaperPulse.addPriceLine(${quoteJsString(spec.id)}, ${spec.price}, ${quoteJsString(spec.colorHex)}, ${quoteJsString(spec.title)});"

    fun addZoneBoxJs(spec: ChartZoneBoxSpec): String =
        "window.PaperPulse && window.PaperPulse.addZoneBox(${quoteJsString(spec.id)}, ${spec.high}, ${spec.low}, ${spec.startTimeSec}, ${spec.endTimeSec}, ${quoteJsString(spec.colorHex)}, ${quoteJsString(spec.label)});"

    fun clearOverlaysJs(): String =
        "window.PaperPulse && window.PaperPulse.clearOverlays();"

    fun fitContentJs(): String =
        "window.PaperPulse && window.PaperPulse.fitContent();"

    fun setVisibleRangeJs(from: Double, to: Double): String =
        "window.PaperPulse && window.PaperPulse.setVisibleRange($from, $to);"
}
