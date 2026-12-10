package com.example.ui.screens.chart

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Which chart library draws the app's web-rendered charts: the main Chart screen's TradingView
 * panel, the GoCharting desk, instrument detail, multi-chart and spread charts.
 *
 * This is a different setting from the Chart screen's "Canvas | TradingView" toggle, which picks
 * between that screen's native canvas and its web panel. This one picks what the web panel — and
 * every other web chart — is drawn with.
 *
 * Every library runs from the same page, web/shared/chart.html, selected by [engineId]; the web
 * app embeds that same page, so the two apps offer the same list. All of them are bundled and
 * pinned by tools/chart-vendor. [NATIVE] skips the WebView and draws the app's own canvas.
 */
enum class ChartLibrary(
    val engineId: String,
    val label: String,
    val summary: String,
    val license: String
) {
    LIGHTWEIGHT(
        engineId = "lightweight",
        label = "TradingView Lightweight Charts",
        summary = "The default. Fast TradingView chart with built-in Candlekit drawing tools " +
            "(trendlines, rays, Fibonacci, channels, rectangles), every overlay, and tap-to-trade. Saved per symbol.",
        license = "Apache-2.0 · TradingView + MIT · Candlekit 0.2.1"
    ),
    KLINECHARTS(
        engineId = "klinecharts",
        label = "KLineCharts (Advanced)",
        summary = "Closest to TradingView Advanced Charts: on-chart indicator picker (Volume Profile with POC/HVNs, EMA, BOLL, RSI, MACD, KDJ & more in separate sub-panes), " +
            "draggable drawing tools with live thickness/color/opacity popup, and OHLC + indicator legend.",
        license = "Apache-2.0 · KLineCharts 10.1.1"
    ),
    OPENALGO(
        engineId = "openalgo",
        label = "OpenAlgo Charts",
        summary = "Its own canvas engine, with a separate volume pane. Zone boxes are not drawn.",
        license = "Apache-2.0 · openalgo-charts 2.7.5"
    ),
    ECHARTS(
        engineId = "echarts",
        label = "Apache ECharts",
        summary = "General-purpose charting with a volume grid and labelled levels.",
        license = "Apache-2.0 · ECharts 6.1.0"
    ),
    UPLOT(
        engineId = "uplot",
        label = "uPlot",
        summary = "The smallest and fastest. Drag to zoom, double-tap to reset.",
        license = "MIT · uPlot 1.6.32"
    ),
    NATIVE(
        engineId = "native",
        label = "Native canvas",
        summary = "No WebView at all: the app's own Compose chart.",
        license = "PaperPulse"
    );

    companion object {
        val DEFAULT = LIGHTWEIGHT

        /** The stored name, or the default for anything unknown — a removed library included. */
        fun fromStored(name: String?): ChartLibrary =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/**
 * The library chosen in Settings, provided once at the root (MainActivity) so every chart honours
 * it without each screen threading the preference through.
 */
val LocalChartLibrary = staticCompositionLocalOf { ChartLibrary.DEFAULT }
