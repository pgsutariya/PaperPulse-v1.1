package com.example.ui.screens.chart

import android.annotation.SuppressLint
import android.graphics.Color
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.domain.chart.CompiledDrawingSet
import com.example.domain.scripting.LipiPlotSeries
import com.example.domain.signal.Candle
import org.json.JSONArray
import org.json.JSONObject

/** Chart style modes supported by the GoCharting Open-Source Chart WebView. */
enum class GoChartStyle(val label: String, val jsName: String) {
    CANDLES("Candles", "CANDLES"),
    HEIKIN_ASHI("Heikin-Ashi", "HEIKIN_ASHI"),
    LINE("Line", "LINE")
}

private class GoChartingJsBridge(
    private val onReady: () -> Unit,
    private val onStatus: (String) -> Unit
) {
    @JavascriptInterface
    fun onChartReady() = onReady()

    @JavascriptInterface
    fun onEngineStatus(status: String) = onStatus(status)
}

/**
 * Isolated WebView hosting `assets/gocharting_chart.html` — GoCharting open-source charting
 * surface that coexists alongside (and NEVER replaces) TradingView Lightweight Charts.
 *
 * Strictly zero Compose overlays should be placed above this composable; all OHLC HUDs,
 * Lipi plots, and Drawing Tools render directly inside the WebView canvas.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoChartingWebView(
    symbol: String,
    timeframeLabel: String,
    candles: List<Candle>,
    overlayPlots: List<LipiPlotSeries>,
    compiledDrawings: CompiledDrawingSet,
    chartStyle: GoChartStyle,
    isDarkTheme: Boolean,
    fitSignal: Int,
    externalSdkUrl: String = "",
    externalLicenseKey: String = "",
    onEngineStatus: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isPageReady by remember { mutableStateOf(false) }

    val bridge = remember {
        GoChartingJsBridge(
            onReady = { isPageReady = true },
            onStatus = onEngineStatus
        )
    }

    LaunchedEffect(isPageReady, isDarkTheme) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (isPageReady) {
            wv.evaluateJavascript("window.GoChartingHost && window.GoChartingHost.setChartTheme($isDarkTheme);", null)
        }
    }

    LaunchedEffect(isPageReady, chartStyle) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (isPageReady) {
            wv.evaluateJavascript("window.GoChartingHost && window.GoChartingHost.setChartStyle(${JSONObject.quote(chartStyle.jsName)});", null)
        }
    }

    LaunchedEffect(isPageReady, symbol, timeframeLabel, candles) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!isPageReady) return@LaunchedEffect
        val arr = JSONArray()
        candles.forEach { c ->
            arr.put(
                JSONObject().apply {
                    put("time", c.timestamp.epochSecond)
                    put("open", c.open)
                    put("high", c.high)
                    put("low", c.low)
                    put("close", c.close)
                    put("volume", c.volume)
                }
            )
        }
        val js = "window.GoChartingHost && window.GoChartingHost.setCandles(" +
            "${JSONObject.quote(symbol)}, ${JSONObject.quote(timeframeLabel)}, ${JSONObject.quote(arr.toString())});"
        wv.evaluateJavascript(js, null)
    }

    LaunchedEffect(isPageReady, overlayPlots) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!isPageReady) return@LaunchedEffect
        val arr = JSONArray()
        overlayPlots.filter { it.isOverlay }.forEach { plot ->
            val vals = JSONArray()
            plot.values.forEach { v ->
                if (v != null && v.isFinite()) vals.put(v) else vals.put(JSONObject.NULL)
            }
            arr.put(
                JSONObject().apply {
                    put("title", plot.title)
                    put("color", plot.colorHex)
                    put("values", vals)
                }
            )
        }
        val js = "window.GoChartingHost && window.GoChartingHost.setOverlayLines(${JSONObject.quote(arr.toString())});"
        wv.evaluateJavascript(js, null)
    }

    LaunchedEffect(isPageReady, compiledDrawings) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!isPageReady) return@LaunchedEffect
        val root = JSONObject().apply {
            put("horizontalLevels", JSONArray().apply {
                compiledDrawings.horizontalLevels.forEach { h ->
                    put(
                        JSONObject().apply {
                            put("id", h.id)
                            put("price", h.price.toDouble())
                            put("label", h.label)
                            put("color", h.colorHex)
                            put("dashed", h.dashed)
                        }
                    )
                }
            })
            put("trendSegments", JSONArray().apply {
                compiledDrawings.trendSegments.forEach { s ->
                    put(
                        JSONObject().apply {
                            put("id", s.id)
                            put("timeStartSec", s.timeStartSec)
                            put("priceStart", s.priceStart.toDouble())
                            put("timeEndSec", s.timeEndSec)
                            put("priceEnd", s.priceEnd.toDouble())
                            put("extendRight", s.extendRight)
                            put("label", s.label)
                            put("color", s.colorHex)
                        }
                    )
                }
            })
            put("zones", JSONArray().apply {
                compiledDrawings.zones.forEach { z ->
                    put(
                        JSONObject().apply {
                            put("id", z.id)
                            put("timeStartSec", z.timeStartSec)
                            put("timeEndSec", z.timeEndSec)
                            put("priceHigh", z.priceHigh.toDouble())
                            put("priceLow", z.priceLow.toDouble())
                            put("label", z.label)
                            put("color", z.colorHex)
                        }
                    )
                }
            })
        }
        val js = "window.GoChartingHost && window.GoChartingHost.setDrawings(${JSONObject.quote(root.toString())});"
        wv.evaluateJavascript(js, null)
    }

    LaunchedEffect(isPageReady, fitSignal) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (isPageReady && fitSignal > 0) {
            wv.evaluateJavascript("window.GoChartingHost && window.GoChartingHost.fitContent();", null)
        }
    }

    LaunchedEffect(isPageReady, externalSdkUrl, externalLicenseKey) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (isPageReady && externalSdkUrl.isNotBlank()) {
            val js = "window.GoChartingHost && window.GoChartingHost.connectExternalSdk(" +
                "${JSONObject.quote(externalSdkUrl)}, ${JSONObject.quote(externalLicenseKey)});"
            wv.evaluateJavascript(js, null)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                removeJavascriptInterface("GoChartingBridge")
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(if (isDarkTheme) Color.parseColor("#0B1220") else Color.parseColor("#F8FAFC"))
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.cacheMode = WebSettings.LOAD_DEFAULT
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                // The page is a local asset with a native bridge attached: it must never be able
                // to load or navigate to anything else.
                settings.databaseEnabled = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.setGeolocationEnabled(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        isPageReady = true
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean = true // Block every navigation away from the bundled chart page.
                }
                addJavascriptInterface(bridge, "GoChartingBridge")
                loadUrl("file:///android_asset/gocharting_chart.html")
                webViewRef = this
            }
        }
    )
}
