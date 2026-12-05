package com.example.ui.screens.chart

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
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
 * Lipi Script overlay plots, Drawing Tools (H-Lines, Trendlines, Fibonacci, Zones), Trade-on-Chart
 * horizontal lines, and tap-to-price gestures, all rendered natively via
 * [NativeFinancialChartCanvas].
 *
 * Rendering natively in Compose Canvas eliminates WebView GPU surface black-screens on Android
 * emulators and low-memory devices while delivering instant 60fps pan & pinch-zoom.
 *
 * **This is PaperPulse's own renderer, not GoCharting's library.** No GoCharting SDK, script
 * bundle or license is loaded, and nothing here talks to gocharting.com. The screen is named after
 * the layout it imitates. Two parameters (`externalSdkUrl`, `externalLicenseKey`) used to be
 * declared here and silently discarded — they were removed rather than left to imply an
 * integration that does not exist. Wiring the real commercial SDK would mean loading it in a
 * WebView with its own license key and is a separate piece of work.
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
    LaunchedEffect(Unit) {
        onEngineStatus("Native Canvas renderer")
    }

    NativeFinancialChartCanvas(
        candles = candles,
        isDarkTheme = isDarkTheme,
        chartStyle = chartStyle,
        symbol = symbol,
        timeframeLabel = timeframeLabel,
        showHud = true,
        watermarkLabel = "PaperPulse Charts",
        showVolume = true,
        lipiOverlays = overlayPlots,
        compiledDrawings = compiledDrawings,
        tradeLines = tradeLines,
        fitContentSignal = fitSignal,
        onPriceTap = { _, _, price, _ ->
            if (price.isFinite() && price > 0.0) {
                onPriceTap(price)
            }
        },
        modifier = modifier
    )
}

