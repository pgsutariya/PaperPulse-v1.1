package com.example.ui.screens.chart

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * The outcome of the most recent web-chart health check, app-wide, so Settings can show it.
 *
 * A web chart can fail on one phone and work everywhere else, and the WebView's own console only
 * reaches logcat. Putting the last result on screen lets a user report what their device saw.
 */
object ChartHealthLog {
    private val _last = MutableStateFlow<String?>(null)
    val last: StateFlow<String?> = _last.asStateFlow()

    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun record(line: String) {
        Log.i("PaperPulseChart", "Chart health: $line")
        _last.value = "${clock.format(ZonedDateTime.now(ZoneId.of("Asia/Kolkata")))} IST · $line"
    }
}

/** What a health check concluded: a line for [ChartHealthLog], and why to fall back, if at all. */
data class ChartHealthVerdict(val summary: String, val failure: String?)

/**
 * Judges the result of `window.PaperPulseHealth()` in chart.html, as returned by
 * `evaluateJavascript` — JSON, or `null` when the page's script never got that far.
 *
 * Colours are only required once there are bars to draw: an empty chart may paint little more
 * than its background.
 */
internal fun judgeChartHealth(raw: String?, expectBars: Boolean, viewWidth: Int, viewHeight: Int): ChartHealthVerdict {
    val view = "view ${viewWidth}×${viewHeight}px"
    val obj = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw ?: "null") }
        .getOrNull() as? kotlinx.serialization.json.JsonObject
        ?: return ChartHealthVerdict("FAILED · the page's script never ran · $view", "the chart page's script never ran")

    fun prim(key: String) = obj[key] as? kotlinx.serialization.json.JsonPrimitive
    fun int(key: String) = prim(key)?.content?.toDoubleOrNull()?.toInt()
    val engine = prim("engine")?.content ?: "?"
    val built = prim("built")?.content == "true"
    val w = int("w") ?: 0
    val h = int("h") ?: 0
    val canvases = int("canvases") ?: 0
    val colours = int("colours") ?: 0
    val bars = int("bars")
    val chrome = prim("chrome")?.content.orEmpty()
    val errors = (obj["errors"] as? kotlinx.serialization.json.JsonArray)
        ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
        .orEmpty()

    val facts = buildString {
        append("$engine · page ${w}×${h} · $view · $canvases canvases · $colours colours")
        if (bars != null) append(" · $bars bars")
        if (chrome.isNotEmpty()) append(" · WebView $chrome")
        if (errors.isNotEmpty()) append(" · error: ${errors.last()}")
    }
    val failure = when {
        !built -> "no chart was built"
        w < 2 || h < 2 -> "the chart had no size (${w}×${h})"
        canvases == 0 -> "the chart drew nothing"
        expectBars && colours < 3 -> "the chart drew nothing"
        else -> null
    }?.let { if (errors.isNotEmpty()) "$it: ${errors.last()}" else it }
    return ChartHealthVerdict((if (failure == null) "OK · " else "FAILED · ") + facts, failure)
}
