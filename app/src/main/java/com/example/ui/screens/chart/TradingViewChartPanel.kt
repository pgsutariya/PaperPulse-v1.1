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
import com.example.domain.analysis.VwapBandsConfig
import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.EngineeredLiquidityOverlay
import com.example.domain.chart.FibonacciLevels
import com.example.domain.chart.LiquidityDeltaProfilerResult
import com.example.domain.chart.TrendikaterrTtcResult
import com.example.domain.pattern.OteFibonacciEvaluation
import com.example.domain.scripting.LipiPlotSeries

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
    priceAlertLines: List<ChartPriceAlertLine> = emptyList(),
    camarillaLevels: CamarillaLevels? = null,
    /** Demand/supply zone boxes (D/S Zones toggle), drawn by either renderer. */
    sdZoneBoxes: List<ChartZoneBoxSpec> = emptyList(),
    fibonacciLevels: FibonacciLevels? = null,
    engineeredLiquidity: EngineeredLiquidityOverlay? = null,
    trendikaterrTtc: TrendikaterrTtcResult? = null,
    liquidityProfiler: LiquidityDeltaProfilerResult? = null,
    oteEvaluation: OteFibonacciEvaluation? = null,
    vwapBandsConfig: VwapBandsConfig = VwapBandsConfig()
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
    val mappedTradeLines = remember(tradeOverlayLines, overlays.vwapProBands, vwapBandsConfig.showSignals, analysis.vwapPro.latestSignal) {
        val base = tradeOverlayLines.map { tl ->
            GoChartTradeLine(
                price = tl.price,
                label = tl.label,
                colorHex = tl.colorHex,
                dashed = tl.dashed,
                lineWidth = 1.6
            )
        }
        val sig = analysis.vwapPro.latestSignal
        if (overlays.vwapProBands && vwapBandsConfig.showSignals && sig != null) {
            base + listOf(
                GoChartTradeLine(sig.stopLoss, "${sig.kind.chartTag} SL", "#EF5350", dashed = true, lineWidth = 1.3),
                GoChartTradeLine(sig.target1, "${sig.kind.chartTag} T1", "#26A69A", dashed = true, lineWidth = 1.3),
                GoChartTradeLine(sig.target2, "${sig.kind.chartTag} T2", "#00E676", dashed = true, lineWidth = 1.2)
            )
        } else base
    }
    val vwapLipiOverlays = remember(overlays.vwapProBands, vwapBandsConfig, analysis.vwapPro) {
        if (!overlays.vwapProBands || !analysis.vwapPro.hasData) {
            emptyList()
        } else {
            val pro = analysis.vwapPro
            buildList {
                add(LipiPlotSeries(if (pro.isPercentageFallback) "VWAP%" else "VWAP Pro", "#2962FF", pro.sessionBands.map { it?.vwap }, true))
                if (vwapBandsConfig.showBand1) {
                    add(LipiPlotSeries("+1 SD", "#00897B", pro.sessionBands.map { it?.upper(vwapBandsConfig.mult1) }, true))
                    add(LipiPlotSeries("-1 SD", "#00897B", pro.sessionBands.map { it?.lower(vwapBandsConfig.mult1) }, true))
                }
                if (vwapBandsConfig.showBand2) {
                    add(LipiPlotSeries("+2 SD", "#E53935", pro.sessionBands.map { it?.upper(vwapBandsConfig.mult2) }, true))
                    add(LipiPlotSeries("-2 SD", "#E53935", pro.sessionBands.map { it?.lower(vwapBandsConfig.mult2) }, true))
                }
                if (vwapBandsConfig.showBand3) {
                    add(LipiPlotSeries("+3 SD", "#AB47BC", pro.sessionBands.map { it?.upper(vwapBandsConfig.mult3) }, true))
                    add(LipiPlotSeries("-3 SD", "#AB47BC", pro.sessionBands.map { it?.lower(vwapBandsConfig.mult3) }, true))
                }
                if (vwapBandsConfig.showWeekly && pro.weeklyBands.any { it != null }) {
                    add(LipiPlotSeries("Weekly VWAP", "#FF6D00", pro.weeklyBands, true))
                }
                if (vwapBandsConfig.showMcxUsAnchor && pro.eventAnchorBands.any { it != null }) {
                    add(LipiPlotSeries("MCX US 17:00", "#E040FB", pro.eventAnchorBands.map { it?.vwap }, true))
                }
            }
        }
    }
    val mappedAlertLines = remember(priceAlertLines) {
        priceAlertLines.map { al ->
            ChartPriceLineSpec(
                id = "alert_${al.id}",
                price = al.price,
                colorHex = al.colorHex,
                title = al.label,
                lineStyle = if (al.isRecentlyCrossed) 0 else 2,
                lineWidth = if (al.isRecentlyCrossed) 2 else 1
            )
        }
    }

    val htfZoneBoxes = remember(overlays.htfShadow, analysis.htfCandles, analysis.candles, analysis.higherTimeframe) {
        if (!overlays.htfShadow || analysis.htfCandles.isEmpty() || analysis.candles.isEmpty()) {
            emptyList()
        } else {
            val htfLabel = analysis.higherTimeframe?.label ?: "HTF"
            val lastIdx = analysis.candles.lastIndex
            analysis.htfCandles.takeLast(40).mapIndexedNotNull { idx, h ->
                val startIdx = h.firstBaseIndex.coerceIn(0, lastIdx)
                val endIdx = h.lastBaseIndex.coerceIn(startIdx, lastIdx)
                val startSec = analysis.candles[startIdx].timestamp.epochSecond
                val endSec = analysis.candles[endIdx].timestamp.epochSecond
                val c = h.candle
                if (startSec <= 0L || !c.high.isFinite() || !c.low.isFinite()) return@mapIndexedNotNull null
                val bull = c.close >= c.open
                ChartZoneBoxSpec(
                    id = "htf_box_${idx}_$startSec",
                    high = c.high,
                    low = c.low,
                    startTimeSec = startSec,
                    endTimeSec = endSec,
                    colorHex = if (bull) "#26A69A" else "#EF5350",
                    label = if (h.isComplete) {
                        "$htfLabel ${if (bull) "▲" else "▼"}"
                    } else {
                        "$htfLabel*"
                    }
                )
            }
        }
    }
    val combinedZoneBoxes = remember(sdZoneBoxes, htfZoneBoxes) {
        if (htfZoneBoxes.isEmpty()) sdZoneBoxes else sdZoneBoxes + htfZoneBoxes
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

        // OHLC readout. The native canvas drew this as a HUD inside the chart.
        ChartOhlcReadout(
            symbol = symbol,
            timeframeLabel = analysis.timeframe.label,
            candles = analysis.candles,
            bridge = chartBridge,
            modifier = Modifier.testTag("tv_ohlc_readout")
        )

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
                priceLines = mappedAlertLines,
                tradeLines = mappedTradeLines,
                zoneBoxes = combinedZoneBoxes,
                camarillaLevels = if (overlays.camarillaLevels) camarillaLevels else null,
                fibonacciLevels = if (overlays.fibonacciLevels) fibonacciLevels else null,
                engineeredLiquidity = if (overlays.engineeredLiquidity) engineeredLiquidity else null,
                trendikaterrTtc = if (overlays.trendikaterrTtc) trendikaterrTtc else null,
                liquidityProfiler = if (overlays.liquidityDeltaProfiler) liquidityProfiler else null,
                oteEvaluation = if (overlays.oteFib) oteEvaluation else null,
                lipiOverlays = vwapLipiOverlays,
                chartStyle = seriesStyle,
                heikinAshi = chartStyle == TvChartStyle.HEIKIN_ASHI,
                logScale = logScale,
                magnetCrosshair = magnetCrosshair,
                watermark = "$symbol · ${analysis.timeframe.label}",
                fitContentSignal = fitNonce,
                bridge = chartBridge,
                webViewTestTag = "tradingview_lightweight_chart",
                symbol = symbol,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

