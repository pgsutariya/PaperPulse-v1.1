package com.example.ui.screens.chart

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.core.graphics.toColorInt
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import com.example.domain.analysis.SmcPlaybookSnapshot
import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.CompiledDrawingSet
import com.example.domain.chart.EngineeredLiquidityOverlay
import com.example.domain.chart.ExoticChartType
import com.example.domain.chart.FibonacciLevels
import com.example.domain.chart.LiquidityDeltaProfilerResult
import com.example.domain.chart.TrendikaterrTtcResult
import com.example.domain.model.MarketSegment
import com.example.domain.pattern.OteFibonacciEvaluation
import com.example.domain.scripting.LipiPlotSeries
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs

/** Time zone the chart labels its axis in when the caller does not name one; IST, as everywhere else. */
const val DEFAULT_CHART_TIME_ZONE = "Asia/Kolkata"

/**
 * How long the page may take to report a built chart before the native canvas takes over. A local
 * asset normally reports in well under a second; this only has to outlast a cold WebView start.
 */
private const val CHART_READY_TIMEOUT_MS = 8_000L
private const val CHART_HEALTH_PROBE_DELAY_MS = 5_000L
private const val CHART_HEALTH_PROBE_ATTEMPTS = 3

/**
 * The app's web chart — TradingView Lightweight Charts by default, or whichever [ChartLibrary] is
 * chosen in Settings — in a WebView, with the native canvas as an automatic fallback. The page and
 * every library live in `web/shared`, packaged as app assets and served as-is by the web app.
 *
 * The app moved off this WebView once before, because a WebView chart could come up black. So it
 * now keeps watching: if the page reports that it could not build a chart, never reports in at
 * all, the WebView cannot be created, or its renderer process dies, this composable draws
 * [NativeFinancialChartCanvas] with the same data instead. Users get a chart either way.
 *
 * Gesture rules, unchanged from the original wrapper:
 * - nothing from Compose is drawn over the WebView's touch surface;
 * - it needs a fixed-height container, never a `verticalScroll` Column;
 * - the crosshair OHLC readout comes out through [PaperPulseBridgeImpl.crosshairState] and is drawn
 *   by [ChartOhlcHeaderRow] above the chart.
 *
 * Licence: Lightweight Charts is Apache-2.0. Its NOTICE ships as
 * `assets/LIGHTWEIGHT_CHARTS_NOTICE.txt`, and the page keeps the library's attribution logo, which
 * links to tradingview.com, switched on.
 */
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
    camarillaLevels: CamarillaLevels? = null,
    fibonacciLevels: FibonacciLevels? = null,
    engineeredLiquidity: EngineeredLiquidityOverlay? = null,
    trendikaterrTtc: TrendikaterrTtcResult? = null,
    liquidityProfiler: LiquidityDeltaProfilerResult? = null,
    oteEvaluation: OteFibonacciEvaluation? = null,
    tradeLines: List<GoChartTradeLine> = emptyList(),
    drawings: CompiledDrawingSet = CompiledDrawingSet(),
    lipiOverlays: List<LipiPlotSeries> = emptyList(),
    smcPlaybook: SmcPlaybookSnapshot? = null,
    extraMarkers: List<ChartMarkerSpec> = emptyList(),
    chartStyle: LightweightChartStyle = LightweightChartStyle.CANDLES,
    heikinAshi: Boolean = false,
    logScale: Boolean = false,
    magnetCrosshair: Boolean = false,
    timeZoneId: String = DEFAULT_CHART_TIME_ZONE,
    watermark: String = "",
    fitContentSignal: Int = 0,
    bridge: PaperPulseBridgeImpl,
    webViewTestTag: String = "lightweight_chart_webview",
    /** Overrides the app theme's dark/light flag, for a screen that decides it differently. */
    isDarkTheme: Boolean? = null,
    /** Instrument on screen, so drawings made with the Candlekit library are saved per symbol. */
    symbol: String = "",
    /** Which library draws the chart; Settings sets it app-wide through [LocalChartLibrary]. */
    library: ChartLibrary = LocalChartLibrary.current,
    modifier: Modifier = Modifier
        .fillMaxWidth()
        .height(360.dp)
) {
    val isDark = isDarkTheme ?: LocalTradingColors.current.isDark
    val status by bridge.status.collectAsState()

    // Choosing another library in Settings deserves a fresh attempt even if the last one fell back
    // to native. Only a *change* resets: resetting on the first run could land after the page had
    // already reported ready and send a working chart to the native fallback eight seconds later.
    val firstLibraryRun = remember(bridge) { mutableStateOf(true) }
    LaunchedEffect(bridge, library) {
        if (firstLibraryRun.value) firstLibraryRun.value = false else bridge.resetForNewPage()
    }

    if (library == ChartLibrary.NATIVE || status == ChartRenderStatus.FAILED) {
        val failureReason by bridge.failureReason.collectAsState()
        Box(modifier = modifier) {
            NativeChartFallback(
                candles = candles,
                isDark = isDark,
                chartStyle = when {
                    heikinAshi -> GoChartStyle.HEIKIN_ASHI
                    chartStyle == LightweightChartStyle.AREA || chartStyle == LightweightChartStyle.LINE -> GoChartStyle.LINE
                    else -> GoChartStyle.CANDLES
                },
                sma20 = sma20,
                showSma20 = showSma20,
                showVolume = showVolume,
                showRenkoTrail = showRenkoTrail,
                renkoBullLine = renkoBullLine,
                renkoBearLine = renkoBearLine,
                priceLines = priceLines,
                zoneBoxes = zoneBoxes,
                camarillaLevels = camarillaLevels,
                fibonacciLevels = fibonacciLevels,
                engineeredLiquidity = engineeredLiquidity,
                trendikaterrTtc = trendikaterrTtc,
                liquidityProfiler = liquidityProfiler,
                oteEvaluation = oteEvaluation,
                tradeLines = tradeLines,
                drawings = drawings,
                lipiOverlays = lipiOverlays,
                fitContentSignal = fitContentSignal,
                bridge = bridge,
                modifier = Modifier.fillMaxSize().testTag(webViewTestTag)
            )
            if (library != ChartLibrary.NATIVE) {
                WebChartFallbackNote(
                    library = library,
                    reason = failureReason,
                    modifier = Modifier.align(Alignment.TopStart)
                )
            }
        }
        return
    }

    // Heikin-Ashi is ordinary candles over transformed bars. Volume and timestamps are the real ones.
    val displayCandles = remember(candles, heikinAshi) {
        if (!heikinAshi) {
            candles
        } else {
            TechnicalIndicators.heikinAshi(candles).mapIndexed { i, ha ->
                Candle(ha.timestamp, ha.open, ha.high, ha.low, ha.close, candles[i].volume)
            }
        }
    }
    val overlays = remember(
        candles, isDark, camarillaLevels, fibonacciLevels, engineeredLiquidity, trendikaterrTtc, liquidityProfiler, oteEvaluation, tradeLines,
        drawings, lipiOverlays, smcPlaybook
    ) {
        LightweightChartOverlays.build(
            candles = candles,
            isDark = isDark,
            camarilla = camarillaLevels,
            fibonacci = fibonacciLevels,
            liquidity = engineeredLiquidity,
            trendikaterr = trendikaterrTtc,
            liquidityProfiler = liquidityProfiler,
            oteEvaluation = oteEvaluation,
            tradeLines = tradeLines,
            drawings = drawings,
            lipiPlots = lipiOverlays,
            smcPlaybook = smcPlaybook
        )
    }

    val dataScript = remember(displayCandles, sma20, showSma20, showVolume, showRenkoTrail, renkoBullLine, renkoBearLine) {
        buildString {
            appendLine(LightweightChartJsCommands.setCandlesJs(LightweightChartJsCommands.candlesJson(displayCandles)))
            appendLine(
                LightweightChartJsCommands.setSma20Js(
                    if (showSma20) LightweightChartJsCommands.lineSeriesJson(displayCandles, sma20) else "[]"
                )
            )
            appendLine(
                LightweightChartJsCommands.setVolumeJs(
                    if (showVolume) LightweightChartJsCommands.volumeJson(displayCandles) else "[]"
                )
            )
            appendLine(
                LightweightChartJsCommands.setRenkoTrailJs(
                    if (showRenkoTrail) LightweightChartJsCommands.lineSeriesJson(displayCandles, renkoBullLine) else "[]",
                    if (showRenkoTrail) LightweightChartJsCommands.lineSeriesJson(displayCandles, renkoBearLine) else "[]"
                )
            )
            appendLine(
                LightweightChartJsCommands.setVisibilityJs(
                    LightweightChartJsCommands.visibilityJson(sma20 = showSma20, volume = showVolume, renko = showRenkoTrail)
                )
            )
        }
    }
    val overlayScript = remember(overlays, priceLines, zoneBoxes, extraMarkers) {
        val mergedMarkers = if (extraMarkers.isEmpty()) {
            overlays.markers
        } else {
            (overlays.markers + extraMarkers).sortedBy { it.timeSec }
        }
        buildString {
            appendLine(LightweightChartJsCommands.clearOverlaysJs())
            (priceLines + overlays.priceLines).forEach { appendLine(LightweightChartJsCommands.addPriceLineJs(it)) }
            (zoneBoxes + overlays.zoneBoxes).forEach { appendLine(LightweightChartJsCommands.addZoneBoxJs(it)) }
            appendLine(LightweightChartJsCommands.setLineOverlaysJs(LightweightChartJsCommands.lineOverlaysJson(overlays.lineOverlays)))
            appendLine(LightweightChartJsCommands.setMarkersJs(LightweightChartJsCommands.markersJson(mergedMarkers)))
        }
    }
    val appearanceScript = remember(isDark, chartStyle, logScale, magnetCrosshair, timeZoneId, watermark, symbol) {
        buildString {
            appendLine(LightweightChartJsCommands.setSymbolJs(symbol))
            appendLine(LightweightChartJsCommands.setThemeJs(isDark))
            appendLine(LightweightChartJsCommands.setTimeZoneJs(timeZoneId))
            appendLine(LightweightChartJsCommands.setChartStyleJs(chartStyle))
            appendLine(LightweightChartJsCommands.setLogScaleJs(logScale))
            appendLine(LightweightChartJsCommands.setMagnetJs(magnetCrosshair))
            appendLine(LightweightChartJsCommands.setWatermarkJs(watermark))
        }
    }

    // The page registers with one bridge when it is created and reports only to that one. If the
    // caller hands over a different bridge, a fresh page is the only way it will ever hear "ready".
    key(bridge, library) {
        LightweightChartWebViewSurface(
            bridge = bridge,
            pageUrl = LightweightChartJsCommands.pageUrl(library),
            isDark = isDark,
            appearanceScript = appearanceScript,
            dataScript = dataScript,
            overlayScript = overlayScript,
            fitContentSignal = fitContentSignal,
            expectBars = displayCandles.isNotEmpty(),
            modifier = modifier.testTag(webViewTestTag)
        )
    }
}

/**
 * The WebView itself. Three scripts are pushed separately so that a tick, which changes only the
 * data, does not also re-send every overlay and appearance setting.
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun LightweightChartWebViewSurface(
    bridge: PaperPulseBridgeImpl,
    pageUrl: String,
    isDark: Boolean,
    appearanceScript: String,
    dataScript: String,
    overlayScript: String,
    fitContentSignal: Int,
    expectBars: Boolean,
    modifier: Modifier
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val expectBarsNow by rememberUpdatedState(expectBars)
    var isPageLoaded by remember { mutableStateOf(false) }

    var initialDataPushed by remember(bridge) { mutableStateOf(false) }
    var initialOverlayPushed by remember(bridge) { mutableStateOf(false) }
    var lastPushedAppearance by remember(bridge) { mutableStateOf<String?>(null) }
    var lastPushedData by remember(bridge) { mutableStateOf<String?>(null) }
    var lastPushedOverlay by remember(bridge) { mutableStateOf<String?>(null) }

    LaunchedEffect(isPageLoaded, appearanceScript) {
        if (isPageLoaded && appearanceScript != lastPushedAppearance) {
            val wv = webViewRef ?: return@LaunchedEffect
            lastPushedAppearance = appearanceScript
            runCatching { wv.evaluateJavascript(appearanceScript, null) }
        }
    }
    LaunchedEffect(isPageLoaded, dataScript) {
        if (!isPageLoaded || dataScript == lastPushedData) return@LaunchedEffect
        if (initialDataPushed) delay(220L)
        if (dataScript != lastPushedData) {
            val wv = webViewRef ?: return@LaunchedEffect
            lastPushedData = dataScript
            runCatching { wv.evaluateJavascript(dataScript, null) }
        }
        initialDataPushed = true
    }
    LaunchedEffect(isPageLoaded, overlayScript) {
        if (!isPageLoaded || overlayScript == lastPushedOverlay) return@LaunchedEffect
        if (initialOverlayPushed) delay(220L)
        if (overlayScript != lastPushedOverlay) {
            val wv = webViewRef ?: return@LaunchedEffect
            lastPushedOverlay = overlayScript
            runCatching { wv.evaluateJavascript(overlayScript, null) }
        }
        initialOverlayPushed = true
    }
    LaunchedEffect(isPageLoaded, fitContentSignal) {
        if (isPageLoaded && fitContentSignal > 0) {
            val wv = webViewRef ?: return@LaunchedEffect
            runCatching { wv.evaluateJavascript(LightweightChartJsCommands.fitContentJs(), null) }
        }
    }

    // A page that never reports a built chart is treated exactly like one that reports failure.
    LaunchedEffect(bridge) {
        delay(CHART_READY_TIMEOUT_MS)
        if (bridge.status.value == ChartRenderStatus.LOADING) {
            Log.w(CHART_LOG_TAG, "Lightweight Charts page did not report ready; using the native chart")
            ChartHealthLog.record("FAILED · the chart page never reported ready")
            bridge.markFailed("the chart page never reported ready")
        }
    }

    // A page can report ready and still show nothing: no size, or a paint that throws. So a few
    // seconds after it loads, ask it what it actually drew (PaperPulseHealth in chart.html) and
    // fall back if the answer is nothing. The result also goes to Settings, so a phone where web
    // charts fail can say why.
    //
    // Only a chart that is on screen is judged: one scrolled out of view gets no frames, paints
    // nothing, and would otherwise be failed for it.
    LaunchedEffect(isPageLoaded) {
        if (!isPageLoaded) return@LaunchedEffect
        var healthConfirmed = false
        repeat(CHART_HEALTH_PROBE_ATTEMPTS) { attempt ->
            delay(CHART_HEALTH_PROBE_DELAY_MS)
            if (healthConfirmed) return@LaunchedEffect
            val view = webViewRef ?: return@LaunchedEffect
            if (bridge.status.value == ChartRenderStatus.FAILED) return@LaunchedEffect
            if (!view.isShown || view.width < 2 || view.height < 2 || !view.getGlobalVisibleRect(android.graphics.Rect())) {
                return@repeat
            }
            val isLastAttempt = attempt == CHART_HEALTH_PROBE_ATTEMPTS - 1
            runCatching {
                view.evaluateJavascript("window.PaperPulseHealth ? window.PaperPulseHealth() : null") { raw ->
                    if (webViewRef !== view) return@evaluateJavascript
                    val verdict = judgeChartHealth(raw, expectBarsNow, view.width, view.height)
                    ChartHealthLog.record(verdict.summary)
                    if (verdict.failure == null) {
                        healthConfirmed = true
                    } else if (isLastAttempt && bridge.status.value != ChartRenderStatus.FAILED) {
                        Log.w(CHART_LOG_TAG, "Web chart unhealthy (${verdict.summary}); using the native chart")
                        bridge.markFailed(verdict.failure)
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val wv = webViewRef
            webViewRef = null
            isPageLoaded = false
            if (wv != null) {
                safeDestroyWebView(wv)
            }
        }
    }

    val background = if (isDark) "#0B1220" else "#F8FAFC"
    AndroidView(
        modifier = modifier,
        factory = { context ->
            val created = runCatching { WebView(context) }.getOrElse { error ->
                // No WebView provider, or it failed to initialise: nothing to show here.
                Log.w(CHART_LOG_TAG, "WebView unavailable; using the native chart", error)
                ChartHealthLog.record("FAILED · no working WebView: ${error.javaClass.simpleName}")
                bridge.markFailed("this phone has no working WebView")
                return@AndroidView View(context)
            }
            created.apply {
                // Explicit MATCH_PARENT layout params are mandatory inside Compose AndroidView:
                // without them AndroidViewHolder defaults to WRAP_CONTENT, which collapses a
                // 100%-height HTML canvas page to 0px height ("the chart had no size").
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                // Painted before the page loads, so the first frame is the chart background rather
                // than a white or black flash.
                setBackgroundColor(background.toColorInt())
                isFocusable = true
                isFocusableInTouchMode = true
                isClickable = true
                isLongClickable = true
                overScrollMode = View.OVER_SCROLL_NEVER
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true)
                }

                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                // chart.html holds the `PaperPulseBridge` interface, so it gets nothing it does not
                // need: no navigation, windows, cleartext, geolocation or file/content access. The
                // bundled assets load regardless, since file:///android_asset is always readable.
                settings.allowFileAccess = false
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

                // Keep ancestors from stealing horizontal pan, pinch and price-scale drags.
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

                bridge.resetForNewPage()
                addJavascriptInterface(bridge, "PaperPulseBridge")
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
                        // chart.html logs a command that threw instead of swallowing it.
                        if (message != null && message.messageLevel() != ConsoleMessage.MessageLevel.LOG) {
                            Log.w(CHART_LOG_TAG, "${message.message()} (line ${message.lineNumber()})")
                        }
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        isPageLoaded = true
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean = true // The page may never navigate away.

                    // Without this the death of the WebView's renderer process takes the app with
                    // it. Returning true keeps the app alive; the chart falls back to native.
                    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                        val didCrash = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                            detail?.didCrash() == true
                        } else {
                            false
                        }
                        Log.w(CHART_LOG_TAG, "Chart WebView renderer gone (didCrash=$didCrash); using the native chart")
                        if (webViewRef === view) {
                            webViewRef = null
                            isPageLoaded = false
                        }
                        if (view != null) {
                            safeDestroyWebView(view)
                        }
                        ChartHealthLog.record("FAILED · the WebView's renderer stopped")
                        bridge.markFailed("the WebView's renderer stopped")
                        return true
                    }
                }
                loadUrl(pageUrl)
                webViewRef = this
            }
        },
        update = { view ->
            val lp = view.layoutParams
            if (lp == null || lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                view.layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        }
    )
}

private const val CHART_LOG_TAG = "PaperPulseChart"

/**
 * Safely tears down a [WebView] by clearing its bridge and clients, detaching it from its parent
 * container, and invoking `destroy()` inside a guard. Destroying a still-attached WebView inside
 * `onRenderProcessGone` can throw or crash Chromium on Android.
 */
internal fun safeDestroyWebView(view: WebView, jsInterfaceName: String? = "PaperPulseBridge") {
    runCatching {
        if (!jsInterfaceName.isNullOrBlank()) {
            view.removeJavascriptInterface(jsInterfaceName)
        }
        view.stopLoading()
        view.clearHistory()
        view.webChromeClient = null
        view.webViewClient = WebViewClient()
        view.removeAllViews()
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }
}

/** Says, over the native fallback, that the chosen library is not what is drawing, and why. */
@Composable
private fun WebChartFallbackNote(library: ChartLibrary, reason: String?, modifier: Modifier = Modifier) {
    Text(
        text = "${library.label} unavailable" + (reason?.let { ": $it" } ?: "") + ". Showing the built-in chart.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .padding(6.dp)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp)
            .testTag("web_chart_fallback_note")
    )
}

/** The native canvas, wired to the same bridge so the crosshair readout and taps keep working. */
@Composable
private fun NativeChartFallback(
    candles: List<Candle>,
    isDark: Boolean,
    chartStyle: GoChartStyle,
    sma20: List<Double?>,
    showSma20: Boolean,
    showVolume: Boolean,
    showRenkoTrail: Boolean,
    renkoBullLine: List<Double?>,
    renkoBearLine: List<Double?>,
    priceLines: List<ChartPriceLineSpec>,
    zoneBoxes: List<ChartZoneBoxSpec>,
    camarillaLevels: CamarillaLevels?,
    fibonacciLevels: FibonacciLevels?,
    engineeredLiquidity: EngineeredLiquidityOverlay?,
    trendikaterrTtc: TrendikaterrTtcResult?,
    liquidityProfiler: LiquidityDeltaProfilerResult?,
    oteEvaluation: OteFibonacciEvaluation? = null,
    tradeLines: List<GoChartTradeLine>,
    drawings: CompiledDrawingSet,
    lipiOverlays: List<LipiPlotSeries>,
    fitContentSignal: Int,
    bridge: PaperPulseBridgeImpl,
    modifier: Modifier
) {
    NativeFinancialChartCanvas(
        candles = candles,
        isDarkTheme = isDark,
        chartStyle = chartStyle,
        showHud = false,
        sma20 = sma20,
        showSma20 = showSma20,
        showVolume = showVolume,
        showRenkoTrail = showRenkoTrail,
        renkoBullLine = renkoBullLine,
        renkoBearLine = renkoBearLine,
        priceLines = priceLines,
        zoneBoxes = zoneBoxes,
        tradeLines = tradeLines,
        lipiOverlays = lipiOverlays,
        compiledDrawings = drawings,
        camarillaLevels = camarillaLevels,
        fibonacciLevels = fibonacciLevels,
        engineeredLiquidity = engineeredLiquidity,
        trendikaterrTtc = trendikaterrTtc,
        liquidityProfiler = liquidityProfiler,
        oteEvaluation = oteEvaluation,
        fitContentSignal = fitContentSignal,
        onCrosshairCandle = { bar, isHovering ->
            bridge.onCrosshairMove(
                time = bar.timestamp.epochSecond.toDouble(),
                open = bar.open,
                high = bar.high,
                low = bar.low,
                close = bar.close,
                volume = bar.volume,
                isHovering = isHovering
            )
        },
        onPriceTap = { x, y, price, timeSec ->
            bridge.onChartClick(x.toDouble(), y.toDouble(), price, timeSec.toDouble())
        },
        onLastPriceTapped = { price ->
            bridge.onLastPriceLabelTapped(price)
        },
        onVisibleRangeChanged = { from, to ->
            bridge.onVisibleRangeChanged(from, to)
        },
        modifier = modifier
    )
}

/**
 * One-line OHLC of the bar under the crosshair, or of the latest bar when there is no crosshair.
 *
 * The native canvas drew this as a HUD inside the chart. Nothing may sit over the WebView's touch
 * surface, so with Lightweight Charts it is a row above the chart, fed by the bridge.
 */
@Composable
fun ChartOhlcReadout(
    symbol: String,
    timeframeLabel: String,
    candles: List<Candle>,
    bridge: PaperPulseBridgeImpl,
    modifier: Modifier = Modifier
) {
    val crosshair by bridge.crosshairState.collectAsState()
    val readout: CrosshairState = when {
        crosshair.hasData -> crosshair
        else -> candles.lastOrNull()?.let {
            CrosshairState(it.timestamp.epochSecond, it.open, it.high, it.low, it.close, it.volume)
        } ?: return
    }
    val colors = LocalTradingColors.current
    Text(
        text = "$symbol $timeframeLabel   O ${fmtOhlc(readout.open)}  H ${fmtOhlc(readout.high)}  " +
            "L ${fmtOhlc(readout.low)}  C ${fmtOhlc(readout.close)}",
        style = MonoPriceSmall,
        color = if (readout.isBullish) colors.bullish else colors.bearish,
        maxLines = 1,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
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
    Timeframe.M75,
    Timeframe.M125,
    Timeframe.H4,
    Timeframe.D1,
    Timeframe.W1,
    Timeframe.MN1,
    Timeframe.Q1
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

internal fun fmtOhlc(value: Double): String =
    if (abs(value) >= 1000.0) String.format(Locale.US, "%,.2f", value)
    else String.format(Locale.US, "%.2f", value)

private fun fmtVol(value: Double): String = when {
    abs(value) >= 1e7 -> String.format(Locale.US, "%.2fCr", value / 1e7)
    abs(value) >= 1e5 -> String.format(Locale.US, "%.2fL", value / 1e5)
    abs(value) >= 1e3 -> String.format(Locale.US, "%.1fK", value / 1e3)
    else -> String.format(Locale.US, "%.0f", value)
}
