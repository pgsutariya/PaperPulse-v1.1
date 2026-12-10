package com.example.ui.screens.chart

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.example.domain.chart.CompiledDrawingSet
import com.example.domain.scripting.LipiPlotSeries
import com.example.domain.signal.Candle

/** Chart style modes supported by the GoCharting Open-Source Chart surface. */
enum class GoChartStyle(val label: String, val jsName: String) {
    CANDLES("Candles", "CANDLES"),
    HEIKIN_ASHI("Heikin-Ashi", "HEIKIN_ASHI"),
    LINE("Line", "LINE")
}

/** Horizontal Trade-on-Chart line rendered inside the GoCharting canvas (Entry / SL / Target / Draft). */
data class GoChartTradeLine(
    val price: Double,
    val label: String,
    val colorHex: String,
    val dashed: Boolean = true,
    val lineWidth: Double = 1.6
)

/**
 * Chart surface for the GoCharting-style desk screen: Candlesticks, Heikin-Ashi, Line, Volume,
 * Lipi Script overlay plots, Drawing Tools (H-Lines, Trendlines, Rays, Fibonacci, Zones),
 * Trade-on-Chart horizontal lines, and tap-to-price, drawn with TradingView Lightweight Charts
 * through [LightweightChartWebView] — which falls back to [NativeFinancialChartCanvas] by itself if
 * the WebView cannot produce a chart.
 *
 * Drawings arrive already compiled ([CompiledDrawingSet]) and become the library's own primitives:
 * horizontal and Fibonacci levels as price lines, trendlines and rays as two-point lines, zones as
 * zone boxes. Taps come back through the bridge's chart-click callback with the price under the
 * finger, which is all the trade-on-chart pickers need.
 *
 * **This is PaperPulse's own chart, not GoCharting's library.** No GoCharting SDK, script bundle or
 * license is loaded, and nothing here talks to gocharting.com; the screen is named after the layout
 * it imitates. Wiring the real commercial SDK would mean its own WebView and license key, and is a
 * separate piece of work.
 */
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
    tradeLines: List<GoChartTradeLine> = emptyList(),
    onEngineStatus: (String) -> Unit = {},
    onPriceTap: (Double) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val bridge = rememberPaperPulseBridge(
        bridgeId = "gocharting",
        onChartClick = { event ->
            if (event.price.isFinite() && event.price > 0.0) onPriceTap(event.price)
        }
    )

    // The desk shows which renderer is live, so a fallback is visible rather than silent.
    val status by bridge.status.collectAsState()
    LaunchedEffect(status) {
        onEngineStatus(
            when (status) {
                ChartRenderStatus.READY -> "TradingView Lightweight Charts"
                ChartRenderStatus.FAILED -> "Native Canvas renderer (Lightweight Charts unavailable)"
                ChartRenderStatus.LOADING -> "Loading chart…"
            }
        )
    }

    Column(modifier = modifier) {
        ChartOhlcReadout(
            symbol = symbol,
            timeframeLabel = timeframeLabel,
            candles = candles,
            bridge = bridge,
            modifier = Modifier.testTag("gocharting_ohlc_readout")
        )
        LightweightChartWebView(
            candles = candles,
            sma20 = emptyList(),
            showSma20 = false,
            showVolume = true,
            tradeLines = tradeLines,
            drawings = compiledDrawings,
            lipiOverlays = overlayPlots,
            chartStyle = if (chartStyle == GoChartStyle.LINE) LightweightChartStyle.LINE else LightweightChartStyle.CANDLES,
            heikinAshi = chartStyle == GoChartStyle.HEIKIN_ASHI,
            watermark = "$symbol · $timeframeLabel",
            fitContentSignal = fitSignal,
            bridge = bridge,
            webViewTestTag = "gocharting_lightweight_chart",
            symbol = symbol,
            isDarkTheme = isDarkTheme,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )
    }
}
