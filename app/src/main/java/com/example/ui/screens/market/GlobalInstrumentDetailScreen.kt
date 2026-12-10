package com.example.ui.screens.market

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Analytics
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.market.GlobalMarketQuote
import com.example.domain.model.OrderSide
import com.example.domain.options.OptionChainEligibility
import com.example.domain.signal.Timeframe
import com.example.ui.screens.chart.LightweightChartWebView
import com.example.ui.screens.chart.rememberPaperPulseBridge
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceLarge
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale

private val GLOBAL_CHART_TIMEFRAMES = listOf(
    Timeframe.M5,
    Timeframe.M15,
    Timeframe.H1,
    Timeframe.D1
)

/**
 * Dedicated Analytical View & Interactive Chart screen for a specific Global Market instrument
 * (e.g., DOW JONES, NASDAQ, S&P 500, NIFTY 50, SENSEX, GIFT NIFTY, FTSE 100, NIKKEI 225, GOLD, CRUDE WTI).
 *
 * Reuses [LightweightChartWebView] with zero Compose overlays on top of the chart surface,
 * paired with full technical analytics (RSI, MACD, ADX, ATR, EMA/SMA stack, Bollinger, Classic Pivots,
 * Growthvista SOP bias, and one-tap jump to peer benchmarks or local paper-trading contract).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlobalInstrumentDetailScreen(
    onBack: () -> Unit,
    onOpenAllGlobalMarkets: () -> Unit,
    onOpenLocalInstrument: (String) -> Unit,
    onOpenLocalFullChart: (String) -> Unit,
    onOpenOptionChain: (String) -> Unit = {},
    viewModel: GlobalInstrumentDetailViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val tradingColors = LocalTradingColors.current
    val chartBridge = rememberPaperPulseBridge()
    val crosshair by chartBridge.crosshairState.collectAsStateWithLifecycle()
    var fitContentSignal by remember { mutableStateOf(0) }

    val quote = state.quote
    val optionChainUnderlying = remember(quote?.symbol, state.symbol) {
        OptionChainEligibility.resolveUnderlyingForSymbol(quote?.symbol ?: state.symbol)
    }
    val isUp = (quote?.changePercent ?: 0.0) >= 0.0
    val accent = if (isUp) tradingColors.bullish else tradingColors.bearish
    val accentContainer = if (isUp) tradingColors.bullishContainer else tradingColors.bearishContainer

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = quote?.symbol ?: state.symbol,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = quote?.let { "${it.name} • ${it.region.label}" } ?: "Global Instrument Analytics",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("global_detail_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (optionChainUnderlying != null) {
                        IconButton(
                            onClick = { onOpenOptionChain(optionChainUnderlying) },
                            modifier = Modifier.testTag("global_detail_option_chain_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GridOn,
                                contentDescription = "Open Option Chain ($optionChainUnderlying)",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    IconButton(
                        onClick = viewModel::toggleChartVisible,
                        modifier = Modifier.testTag("global_detail_toggle_chart_button")
                    ) {
                        Icon(
                            imageVector = if (state.showChart) Icons.Rounded.Analytics else Icons.Rounded.CandlestickChart,
                            contentDescription = if (state.showChart) "Hide Interactive Chart" else "Show Interactive Chart",
                            tint = if (state.showChart) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = viewModel::refresh,
                        enabled = !state.isLoading,
                        modifier = Modifier.testTag("global_detail_refresh_button")
                    ) {
                        if (state.isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Global Instrument")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .testTag("global_instrument_detail_list"),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.isLoading) {
                item(key = "global_loading") {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            // 1. Hero Quote & Action Bar
            if (quote != null) {
                item(key = "global_quote_hero") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("global_detail_hero_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "${quote.currency}${String.format(Locale.US, "%,.2f", quote.price)}",
                                        style = MonoPriceLarge,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = accentContainer
                                    ) {
                                        Text(
                                            text = String.format(
                                                Locale.US,
                                                "%+.2f (%+.2f%%) • Prev ${quote.currency}%,.2f",
                                                quote.change,
                                                quote.changePercent,
                                                quote.previousClose
                                            ),
                                            style = MonoPriceSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = accent,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (quote.isLive) tradingColors.bullishContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                                    ) {
                                        Text(
                                            text = if (quote.isLive) "LIVE • ${quote.sessionLabel}" else "REF • ${quote.region.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (quote.isLive) tradingColors.bullish else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                        )
                                    }
                                    Text(
                                        text = state.technicals.overallBias,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = when (state.technicals.overallBias) {
                                            "BULLISH" -> tradingColors.bullish
                                            "BEARISH" -> tradingColors.bearish
                                            else -> tradingColors.amber
                                        }
                                    )
                                }
                            }

                            // Primary action buttons: Toggle Chart, Open Full Local Chart / Trade (if mapped), All Global Markets
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = viewModel::toggleChartVisible,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("global_detail_chart_option_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CandlestickChart,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (state.showChart) " Hide Chart" else " Open Chart",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1
                                    )
                                }
                                state.mappedLocalSymbol?.let { localSym ->
                                    OutlinedButton(
                                        onClick = { onOpenLocalFullChart(localSym) },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("global_detail_full_chart_button")
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.ShowChart, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text(" Pro Chart", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { onOpenLocalInstrument(localSym) },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.testTag("global_detail_trade_local_button")
                                    ) {
                                        Text("Trade", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                    }
                                } ?: OutlinedButton(
                                    onClick = onOpenAllGlobalMarkets,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.testTag("global_detail_all_markets_button")
                                ) {
                                    Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" All Global", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                            if (optionChainUnderlying != null) {
                                OutlinedButton(
                                    onClick = { onOpenOptionChain(optionChainUnderlying) },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("global_detail_option_chain_hero_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.GridOn,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = " Open $optionChainUnderlying Option Chain & Strategy Builder",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Interactive Candlestick Chart (Zero Compose overlays on chart surface!)
            if (state.showChart) {
                item(key = "global_interactive_chart") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, tradingColors.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("global_detail_chart_card")
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Chart toolbar & OHLC readout cleanly ABOVE the WebView
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (state.isLiveHistory) "LIVE OHLC CHART (YAHOO)" else "OHLC CHART (QUOTE-ANCHORED)",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (state.isLiveHistory) tradingColors.bullish else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val bar = state.candles.lastOrNull()
                                    val ohlcText = if (crosshair.isHovering && crosshair.hasData) {
                                        String.format(
                                            Locale.US,
                                            "O %.2f H %.2f L %.2f C %.2f",
                                            crosshair.open, crosshair.high, crosshair.low, crosshair.close
                                        )
                                    } else if (bar != null) {
                                        String.format(
                                            Locale.US,
                                            "O %.2f H %.2f L %.2f C %.2f",
                                            bar.open, bar.high, bar.low, bar.close
                                        )
                                    } else {
                                        "Loading bars…"
                                    }
                                    Text(
                                        text = ohlcText,
                                        style = MonoPriceSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    GLOBAL_CHART_TIMEFRAMES.forEach { tf ->
                                        FilterChip(
                                            selected = state.timeframe == tf,
                                            onClick = { viewModel.selectTimeframe(tf) },
                                            label = { Text(tf.label, style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.testTag("global_chart_tf_${tf.label}")
                                        )
                                    }
                                    FilterChip(
                                        selected = state.showSma20,
                                        onClick = viewModel::toggleSma20,
                                        label = { Text("SMA20", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.testTag("global_chart_sma_toggle")
                                    )
                                    FilterChip(
                                        selected = state.showVolume,
                                        onClick = viewModel::toggleVolume,
                                        label = { Text("Vol", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.testTag("global_chart_vol_toggle")
                                    )
                                    FilterChip(
                                        selected = false,
                                        onClick = { fitContentSignal++ },
                                        label = { Text("Fit", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.testTag("global_chart_fit_button")
                                    )
                                }
                            }

                            HorizontalDivider(color = tradingColors.border)

                            // Fixed-height WebView with ZERO overlays over its touch area
                            LightweightChartWebView(
                                candles = state.candles,
                                sma20 = state.sma20Series,
                                showSma20 = state.showSma20,
                                showVolume = state.showVolume,
                                fitContentSignal = fitContentSignal,
                                bridge = chartBridge,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(310.dp)
                                    .testTag("global_detail_lightweight_webview")
                            )
                        }
                    }
                }
            }

            // 3. Technical Analytics & Momentum Matrix
            item(key = "global_technicals_card") {
                GlobalTechnicalsCard(
                    quote = quote,
                    technicals = state.technicals
                )
            }

            // 4. Classic Floor Pivots & Range Structure
            item(key = "global_pivots_card") {
                GlobalPivotsCard(
                    currency = quote?.currency.orEmpty(),
                    technicals = state.technicals
                )
            }

            // 5. Growthvista SOP Institutional Bias Snapshot
            state.technicals.growthvistaSignal?.let { gv ->
                item(key = "global_growthvista_card") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, tradingColors.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("global_detail_growthvista_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "GROWTHVISTA SOP READOUT",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                val sideColor = if (gv.side == OrderSide.BUY) tradingColors.bullish else tradingColors.bearish
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = if (gv.side == OrderSide.BUY) tradingColors.bullishContainer else tradingColors.bearishContainer
                                ) {
                                    Text(
                                        text = "${gv.side.name} • ${gv.checklistScore}/${gv.checklistTotal} • MA ${gv.maAlignedCount}/${gv.maTotalCount}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = sideColor,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            Text(
                                text = gv.rationale,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                MetricMiniCol("Ref Entry", "${quote?.currency.orEmpty()}${gv.entryPrice}")
                                MetricMiniCol("Struct SL", "${quote?.currency.orEmpty()}${gv.stopLoss}", tradingColors.bearish)
                                MetricMiniCol("T1 (50%+Cost)", "${quote?.currency.orEmpty()}${gv.target1}", tradingColors.bullish)
                                MetricMiniCol("T2 (1.85R)", "${quote?.currency.orEmpty()}${gv.target2}", tradingColors.bullish)
                            }
                        }
                    }
                }
            }

            // 6. Regional Peers Quick Switcher
            if (state.peerQuotes.isNotEmpty()) {
                item(key = "global_peers_card") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, tradingColors.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "REGIONAL PEERS (${quote?.region?.label?.uppercase(Locale.US) ?: "GLOBAL"})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                OutlinedButton(
                                    onClick = onOpenAllGlobalMarkets,
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("View All", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                state.peerQuotes.forEach { peer ->
                                    val peerUp = peer.changePercent >= 0.0
                                    val peerColor = if (peerUp) tradingColors.bullish else tradingColors.bearish
                                    OutlinedButton(
                                        onClick = { viewModel.selectGlobalSymbol(peer.symbol) },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, peerColor.copy(alpha = 0.45f)),
                                        modifier = Modifier.testTag("global_peer_${peer.symbol.lowercase().replace(" ", "_")}")
                                    ) {
                                        Column {
                                            Text(peer.symbol, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                            Text(
                                                text = String.format(Locale.US, "%+.2f%%", peer.changePercent),
                                                style = MonoPriceSmall,
                                                color = peerColor
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GlobalTechnicalsCard(
    quote: GlobalMarketQuote?,
    technicals: GlobalTechnicalSnapshot
) {
    val tradingColors = LocalTradingColors.current
    val cur = quote?.currency.orEmpty()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("global_detail_technicals_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "TECHNICAL & MOMENTUM ANALYTICS",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricMiniCol(
                    label = "RSI (14)",
                    value = technicals.rsi14?.let { String.format(Locale.US, "%.1f", it) } ?: "—",
                    valueColor = when {
                        (technicals.rsi14 ?: 50.0) >= 60.0 -> tradingColors.bullish
                        (technicals.rsi14 ?: 50.0) <= 40.0 -> tradingColors.bearish
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                )
                MetricMiniCol(
                    label = "ADX (14)",
                    value = technicals.adx14?.let { String.format(Locale.US, "%.1f", it) } ?: "—"
                )
                MetricMiniCol(
                    label = "MACD Hist",
                    value = technicals.macdHistogram?.let { String.format(Locale.US, "%+.2f", it) } ?: "—",
                    valueColor = if ((technicals.macdHistogram ?: 0.0) >= 0.0) tradingColors.bullish else tradingColors.bearish
                )
                MetricMiniCol(
                    label = "Williams %R",
                    value = technicals.williamsR14?.let { String.format(Locale.US, "%.1f", it) } ?: "—"
                )
            }
            HorizontalDivider(color = tradingColors.border)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricMiniCol("EMA 9", fmtPrice(cur, technicals.ema9))
                MetricMiniCol("EMA 20", fmtPrice(cur, technicals.ema20))
                MetricMiniCol("SMA 50", fmtPrice(cur, technicals.sma50))
                MetricMiniCol("ATR 14", fmtPrice(cur, technicals.atr14))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricMiniCol("BB Upper", fmtPrice(cur, technicals.bbUpper))
                MetricMiniCol("BB Lower", fmtPrice(cur, technicals.bbLower))
                MetricMiniCol(
                    label = "Ann. Vol %",
                    value = technicals.annualizedVolPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—"
                )
                MetricMiniCol("Range High", fmtPrice(cur, technicals.periodHigh))
            }
        }
    }
}

@Composable
private fun GlobalPivotsCard(
    currency: String,
    technicals: GlobalTechnicalSnapshot
) {
    val tradingColors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("global_detail_pivots_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "CLASSIC FLOOR PIVOTS & KEY LEVELS",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetricMiniCol("S2", fmtPrice(currency, technicals.s2), tradingColors.bullish)
                MetricMiniCol("S1", fmtPrice(currency, technicals.s1), tradingColors.bullish)
                MetricMiniCol("PIVOT", fmtPrice(currency, technicals.pivot), MaterialTheme.colorScheme.primary)
                MetricMiniCol("R1", fmtPrice(currency, technicals.r1), tradingColors.bearish)
                MetricMiniCol("R2", fmtPrice(currency, technicals.r2), tradingColors.bearish)
            }
        }
    }
}

@Composable
private fun MetricMiniCol(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MonoPriceMedium,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            maxLines = 1
        )
    }
}

private fun fmtPrice(currency: String, value: Double?): String =
    value?.let { "$currency${String.format(Locale.US, "%,.2f", it)}" } ?: "—"
