package com.example.ui.screens.chart

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.analysis.ChartAnalysis
import com.example.domain.analysis.EmaCrossSetup
import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.EngineeredLiquidityOverlay
import com.example.domain.chart.FibonacciLevels
import com.example.domain.chart.TrendikaterrTtcResult
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall

@Composable
fun TradingViewChartPanel(
    symbol: String,
    analysis: ChartAnalysis,
    overlays: ChartOverlays,
    lowerPane: LowerPane,
    focusSetup: EmaCrossSetup?,
    chartStyle: TvChartStyle,
    logScale: Boolean,
    magnetCrosshair: Boolean,
    zoomCommandSeq: Int,
    zoomDirection: Int,
    onSelectChartStyle: (TvChartStyle) -> Unit,
    onToggleLogScale: () -> Unit,
    onToggleMagnetCrosshair: () -> Unit,
    onFallbackToCanvas: () -> Unit,
    modifier: Modifier = Modifier,
    tradeOverlayLines: List<ChartTradeOverlayLine> = emptyList(),
    camarillaLevels: CamarillaLevels? = null,
    fibonacciLevels: FibonacciLevels? = null,
    engineeredLiquidity: EngineeredLiquidityOverlay? = null,
    trendikaterrTtc: TrendikaterrTtcResult? = null
) {
    var fitNonce by remember { mutableIntStateOf(0) }
    // One bridge for the panel's lifetime, not one per symbol: a new symbol is new data pushed into
    // the same page. Keying it on the symbol would hand the existing WebView a bridge it never
    // reported to, which would time out and drop to the native chart on every symbol change.
    val chartBridge = rememberPaperPulseBridge(bridgeId = "tv_panel")

    // Hollow candles and Area are real series styles in Lightweight Charts, so they now draw as
    // what the chips say. The native canvas had only candles, Heikin-Ashi and line, and mapped
    // Hollow to plain candles and Area to a line.
    val seriesStyle = when (chartStyle) {
        TvChartStyle.HOLLOW -> LightweightChartStyle.HOLLOW
        TvChartStyle.AREA -> LightweightChartStyle.AREA
        TvChartStyle.CANDLES, TvChartStyle.HEIKIN_ASHI -> LightweightChartStyle.CANDLES
    }
    val mappedTradeLines = remember(tradeOverlayLines) {
        tradeOverlayLines.map { tl ->
            GoChartTradeLine(
                price = tl.price,
                label = tl.label,
                colorHex = tl.colorHex,
                dashed = tl.dashed,
                lineWidth = 1.6
            )
        }
    }

    Column(
        modifier = modifier.testTag("tradingview_chart_panel"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Advanced Technical Analysis Control Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TvChartStyle.entries.forEach { style ->
                FilterChip(
                    selected = chartStyle == style,
                    onClick = { onSelectChartStyle(style) },
                    label = { Text(style.label, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("tv_style_${style.jsKey}"),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                        selectedLabelColor = MaterialTheme.colorScheme.primary
                    )
                )
            }
            FilterChip(
                selected = logScale,
                onClick = onToggleLogScale,
                label = { Text("Log", style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("tv_log_scale_toggle"),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                    selectedLabelColor = MaterialTheme.colorScheme.primary
                )
            )
            FilterChip(
                selected = magnetCrosshair,
                onClick = onToggleMagnetCrosshair,
                label = { Text("Magnet", style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("tv_magnet_toggle"),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
                    selectedLabelColor = MaterialTheme.colorScheme.primary
                )
            )
            FilterChip(
                selected = false,
                onClick = { fitNonce++ },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.FitScreen,
                        contentDescription = "Fit chart to screen",
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = { Text("Fit", style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("tv_fit_content_button")
            )
        }

        // OHLC of the bar under the crosshair, or the latest bar. The native canvas drew this as a
        // HUD inside the chart; nothing may sit over the WebView's touch surface, so it lives here.
        val crosshair by chartBridge.crosshairState.collectAsState()
        val readout = if (crosshair.hasData) {
            crosshair
        } else {
            analysis.candles.lastOrNull()?.let {
                CrosshairState(it.timestamp.epochSecond, it.open, it.high, it.low, it.close, it.volume)
            }
        }
        if (readout != null) {
            Text(
                text = "$symbol ${analysis.timeframe.label}   O ${fmtOhlc(readout.open)}  H ${fmtOhlc(readout.high)}  " +
                    "L ${fmtOhlc(readout.low)}  C ${fmtOhlc(readout.close)}",
                style = MonoPriceSmall,
                color = if (readout.isBullish) LocalTradingColors.current.bullish else LocalTradingColors.current.bearish,
                maxLines = 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .testTag("tv_ohlc_readout")
            )
        }

        // TradingView Lightweight Charts. If the WebView cannot produce a chart — the reason this
        // panel used to be native-only — LightweightChartWebView draws the native canvas instead.
        // The Log and Magnet chips used to be no-ops on the native canvas; they now drive the
        // price-scale mode and crosshair mode for real.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("tradingview_webview_container")
        ) {
            LightweightChartWebView(
                candles = analysis.candles,
                sma20 = analysis.sma20,
                showSma20 = overlays.sma20,
                showVolume = overlays.volume,
                tradeLines = mappedTradeLines,
                camarillaLevels = if (overlays.camarillaLevels) camarillaLevels else null,
                fibonacciLevels = if (overlays.fibonacciLevels) fibonacciLevels else null,
                engineeredLiquidity = if (overlays.engineeredLiquidity) engineeredLiquidity else null,
                trendikaterrTtc = if (overlays.trendikaterrTtc) trendikaterrTtc else null,
                chartStyle = seriesStyle,
                heikinAshi = chartStyle == TvChartStyle.HEIKIN_ASHI,
                logScale = logScale,
                magnetCrosshair = magnetCrosshair,
                watermark = "$symbol · ${analysis.timeframe.label}",
                fitContentSignal = fitNonce,
                bridge = chartBridge,
                webViewTestTag = "tradingview_lightweight_chart",
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

