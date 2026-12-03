package com.example.ui.screens.chart

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.domain.chart.ExoticChartType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs

/**
 * Pure WebView wrapper around `file:///android_asset/chart.html` (TradingView Lightweight Charts).
 *
 * Gesture dead-zone prevention rules:
 * - Renders ONLY the WebView with ZERO Compose overlays on top of its touch surface.
 * - Must be placed inside a fixed-height container (e.g. `Modifier.fillMaxWidth().height(360.dp)`),
 *   NEVER inside a `verticalScroll` Column.
 * - Crosshair OHLC readouts are emitted via [bridge.crosshairState] and rendered in
 *   [ChartOhlcHeaderRow] ABOVE the chart.
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun LightweightChartWebView(
    candles: List<Candle>,
    sma20: List<Double?>,
    showSma20: Boolean,
    showVolume: Boolean,
    showRenkoTrail: Boolean = false,
    renkoBullLine: List<Double?> = emptyList(),
    renkoBearLine: List<Double?> = emptyList(),
    priceLines: List<ChartPriceLineSpec> = emptyList(),
    zoneBoxes: List<ChartZoneBoxSpec> = emptyList(),
    fitContentSignal: Int = 0,
    bridge: PaperPulseBridgeImpl,
    webViewTestTag: String = "lightweight_chart_webview",
    modifier: Modifier = Modifier
        .fillMaxWidth()
        .height(360.dp)
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isPageReady by remember { mutableStateOf(false) }

    val candlesJson = remember(candles) { LightweightChartJsCommands.candlesJson(candles) }
    val sma20Json = remember(candles, sma20, showSma20) {
        if (showSma20) LightweightChartJsCommands.lineSeriesJson(candles, sma20) else "[]"
    }
    val volumeJson = remember(candles, showVolume) {
        if (showVolume) LightweightChartJsCommands.volumeJson(candles) else "[]"
    }
    val renkoBullJson = remember(candles, renkoBullLine, showRenkoTrail) {
        if (showRenkoTrail) LightweightChartJsCommands.lineSeriesJson(candles, renkoBullLine) else "[]"
    }
    val renkoBearJson = remember(candles, renkoBearLine, showRenkoTrail) {
        if (showRenkoTrail) LightweightChartJsCommands.lineSeriesJson(candles, renkoBearLine) else "[]"
    }
    val visibilityJson = remember(showSma20, showVolume, showRenkoTrail) {
        LightweightChartJsCommands.visibilityJson(
            sma20 = showSma20,
            volume = showVolume,
            renko = showRenkoTrail
        )
    }

    val latestPush = rememberUpdatedState { wv: WebView ->
        wv.evaluateJavascript(LightweightChartJsCommands.setCandlesJs(candlesJson), null)
        wv.evaluateJavascript(LightweightChartJsCommands.setSma20Js(sma20Json), null)
        wv.evaluateJavascript(LightweightChartJsCommands.setVolumeJs(volumeJson), null)
        wv.evaluateJavascript(LightweightChartJsCommands.setRenkoTrailJs(renkoBullJson, renkoBearJson), null)
        wv.evaluateJavascript(LightweightChartJsCommands.setVisibilityJs(visibilityJson), null)
        wv.evaluateJavascript(LightweightChartJsCommands.clearOverlaysJs(), null)
        priceLines.forEach { spec ->
            wv.evaluateJavascript(LightweightChartJsCommands.addPriceLineJs(spec), null)
        }
        zoneBoxes.forEach { box ->
            wv.evaluateJavascript(LightweightChartJsCommands.addZoneBoxJs(box), null)
        }
    }

    LaunchedEffect(
        isPageReady,
        candlesJson,
        sma20Json,
        volumeJson,
        renkoBullJson,
        renkoBearJson,
        visibilityJson,
        priceLines,
        zoneBoxes
    ) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!isPageReady) return@LaunchedEffect
        latestPush.value(wv)
    }

    LaunchedEffect(isPageReady, fitContentSignal) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!isPageReady || fitContentSignal <= 0) return@LaunchedEffect
        wv.evaluateJavascript(LightweightChartJsCommands.fitContentJs(), null)
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                wv.removeJavascriptInterface("PaperPulseBridge")
                wv.stopLoading()
                wv.destroy()
            }
            webViewRef = null
        }
    }

    AndroidView(
        modifier = modifier.testTag(webViewTestTag),
        factory = { context ->
            WebView(context).apply {
                isFocusable = true
                isFocusableInTouchMode = true
                isClickable = true
                isLongClickable = true
                overScrollMode = View.OVER_SCROLL_NEVER

                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                // chart.html is a local asset holding the `PaperPulseBridge` native interface.
                // Lock down everything it does not need so a (CDN-fallback) script can never
                // navigate, open a window, phone home over cleartext or touch local content.
                settings.databaseEnabled = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.setGeolocationEnabled(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                settings.setSupportZoom(false)
                settings.builtInZoomControls = false
                settings.displayZoomControls = false
                settings.loadWithOverviewMode = false
                settings.useWideViewPort = true
                settings.mediaPlaybackRequiresUserGesture = false

                // Prevent any ancestor view from intercepting horizontal pan / pinch / price-scale drags
                setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN,
                        MotionEvent.ACTION_MOVE,
                        MotionEvent.ACTION_POINTER_DOWN -> v.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL -> v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }

                addJavascriptInterface(bridge, "PaperPulseBridge")
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        isPageReady = true
                        view?.let { latestPush.value(it) }
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean = true // Block every navigation away from the bundled chart page.
                }
                loadUrl("file:///android_asset/chart.html")
                webViewRef = this
            }
        }
    )
}

/**
 * Helper to create a remembered [PaperPulseBridgeImpl] that marshals callbacks safely onto the
 * Android main thread so Compose state and ViewModel actions never run on the WebView binder thread.
 */
@Composable
fun rememberPaperPulseBridge(
    bridgeId: String = "chart_bridge_default",
    onChartClick: (ChartClickEvent) -> Unit = {},
    onLastPriceLabelTapped: (Double) -> Unit = {},
    onLastPriceLabelDragged: (Double) -> Unit = {},
    onVisibleRangeChanged: (VisibleLogicalRange) -> Unit = {}
): PaperPulseBridgeImpl {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val clickState by rememberUpdatedState(onChartClick)
    val tapState by rememberUpdatedState(onLastPriceLabelTapped)
    val dragState by rememberUpdatedState(onLastPriceLabelDragged)
    val rangeState by rememberUpdatedState(onVisibleRangeChanged)

    return remember(bridgeId) {
        PaperPulseBridgeImpl(
            onChartClickCallback = { ev -> mainHandler.post { clickState(ev) } },
            onLastPriceLabelTappedCallback = { price -> mainHandler.post { tapState(price) } },
            onLastPriceLabelDraggedCallback = { dy -> mainHandler.post { dragState(dy) } },
            onVisibleRangeChangedCallback = { r -> mainHandler.post { rangeState(r) } },
            bridgeId = bridgeId
        )
    }
}

private val CHART_INTERVALS: List<Timeframe> = listOf(
    Timeframe.S1,
    Timeframe.S5,
    Timeframe.S15,
    Timeframe.S30,
    Timeframe.M1,
    Timeframe.M3,
    Timeframe.M5,
    Timeframe.M15,
    Timeframe.M30,
    Timeframe.H1,
    Timeframe.H4,
    Timeframe.D1,
    Timeframe.W1
)

/**
 * Compact OHLC readout, interval toolbar, exotic chart-type strip, and Bar Replay toggle placed
 * ABOVE [LightweightChartWebView] so zero Compose views ever sit on top of the chart surface.
 */
@Composable
fun ChartOhlcHeaderRow(
    crosshair: CrosshairState,
    fallbackCandle: Candle?,
    selectedTimeframe: Timeframe,
    onSelectTimeframe: (Timeframe) -> Unit,
    onFitContent: () -> Unit,
    onOpenIndicatorSettings: (() -> Unit)? = null,
    hasUnsavedPresetChanges: Boolean = false,
    segment: MarketSegment? = null,
    selectedChartType: ExoticChartType = ExoticChartType.CANDLES,
    onSelectChartType: ((ExoticChartType) -> Unit)? = null,
    isReplayActive: Boolean = false,
    onToggleReplay: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val o = if (crosshair.hasData) crosshair.open else (fallbackCandle?.open ?: 0.0)
    val h = if (crosshair.hasData) crosshair.high else (fallbackCandle?.high ?: 0.0)
    val l = if (crosshair.hasData) crosshair.low else (fallbackCandle?.low ?: 0.0)
    val c = if (crosshair.hasData) crosshair.close else (fallbackCandle?.close ?: 0.0)
    val v = if (crosshair.hasData) crosshair.volume else (fallbackCandle?.volume ?: 0.0)
    val isBull = c >= o
    val ohlcColor = if (isBull) tradingColors.bullish else tradingColors.bearish

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .testTag("chart_ohlc_header_row"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (c > 0.0) {
                    "O ${fmtOhlc(o)}  H ${fmtOhlc(h)}  L ${fmtOhlc(l)}  C ${fmtOhlc(c)}  V ${fmtVol(v)}"
                } else {
                    "Loading chart candles…"
                },
                style = MonoPriceSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (c > 0.0) ohlcColor else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("chart_ohlc_readout_text")
            )
            if (onToggleReplay != null) {
                IconButton(
                    onClick = onToggleReplay,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("detail_bar_replay_toggle")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = if (isReplayActive) "Exit Bar Replay" else "Start Bar Replay",
                        tint = if (isReplayActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            IconButton(
                onClick = onFitContent,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("chart_fit_content_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.FitScreen,
                    contentDescription = "Fit chart content",
                    modifier = Modifier.size(20.dp)
                )
            }
            if (onOpenIndicatorSettings != null) {
                IconButton(
                    onClick = onOpenIndicatorSettings,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("detail_chart_indicator_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Chart indicator settings",
                        tint = if (hasUnsavedPresetChanges) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .testTag("detail_chart_timeframe_row"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CHART_INTERVALS.forEach { tf ->
                val supported = tf.isSupportedFor(segment)
                FilterChip(
                    selected = selectedTimeframe == tf,
                    enabled = supported,
                    onClick = { if (supported) onSelectTimeframe(tf) },
                    label = { Text(tf.label, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("detail_tf_${tf.name}")
                )
            }
        }

        if (segment != null && segment != MarketSegment.CRYPTO) {
            Text(
                text = "1s–30s disabled for ${segment.label} — requires tick feed",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("detail_subminute_gate_hint")
            )
        }

        if (onSelectChartType != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("detail_exotic_chart_type_row"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ExoticChartType.entries.forEach { chartType ->
                    FilterChip(
                        selected = selectedChartType == chartType,
                        onClick = { onSelectChartType(chartType) },
                        label = { Text(chartType.shortLabel, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("detail_chart_type_${chartType.name}")
                    )
                }
            }
        }
    }
}

private fun fmtOhlc(value: Double): String = when {
    abs(value) >= 1000.0 -> String.format(Locale.US, "%,.2f", value)
    abs(value) >= 1.0 -> String.format(Locale.US, "%.2f", value)
    else -> String.format(Locale.US, "%.4f", value)
}

private fun fmtVol(value: Double): String = when {
    abs(value) >= 1e7 -> String.format(Locale.US, "%.2fCr", value / 1e7)
    abs(value) >= 1e5 -> String.format(Locale.US, "%.2fL", value / 1e5)
    abs(value) >= 1e3 -> String.format(Locale.US, "%.1fK", value / 1e3)
    else -> String.format(Locale.US, "%.0f", value)
}
