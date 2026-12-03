package com.example.ui.screens.market

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.market.MarketIntelligenceRepository
import com.example.data.repository.MarketDataRepository
import com.example.domain.indicators.ExpandedIndicatorLibrary
import com.example.domain.market.GlobalMarketQuote
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.GrowthvistaSegment
import com.example.domain.strategy.GrowthvistaSignal
import com.example.domain.strategy.GrowthvistaStrategyEngine
import com.example.ui.navigation.GlobalInstrumentDetailRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Technical snapshot computed purely in Kotlin for a single [GlobalMarketQuote]. */
data class GlobalTechnicalSnapshot(
    val overallBias: String = "NEUTRAL",
    val rsi14: Double? = null,
    val williamsR14: Double? = null,
    val adx14: Double? = null,
    val atr14: Double? = null,
    val macdHistogram: Double? = null,
    val ema9: Double? = null,
    val ema20: Double? = null,
    val sma20: Double? = null,
    val sma50: Double? = null,
    val bbUpper: Double? = null,
    val bbLower: Double? = null,
    val periodHigh: Double? = null,
    val periodLow: Double? = null,
    val pivot: Double? = null,
    val r1: Double? = null,
    val r2: Double? = null,
    val s1: Double? = null,
    val s2: Double? = null,
    val annualizedVolPercent: Double? = null,
    val growthvistaSignal: GrowthvistaSignal? = null
)

data class GlobalInstrumentDetailUiState(
    val symbol: String = "",
    val quote: GlobalMarketQuote? = null,
    val peerQuotes: List<GlobalMarketQuote> = emptyList(),
    val mappedLocalSymbol: String? = null,
    val timeframe: Timeframe = Timeframe.M15,
    val showChart: Boolean = true,
    val showSma20: Boolean = true,
    val showVolume: Boolean = true,
    val candles: List<Candle> = emptyList(),
    val sma20Series: List<Double?> = emptyList(),
    val isLiveHistory: Boolean = false,
    val isLoading: Boolean = false,
    val technicals: GlobalTechnicalSnapshot = GlobalTechnicalSnapshot()
)

@HiltViewModel
class GlobalInstrumentDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketIntelligenceRepository: MarketIntelligenceRepository,
    marketDataRepository: MarketDataRepository
) : ViewModel() {

    private val route = savedStateHandle.toRoute<GlobalInstrumentDetailRoute>()

    private val _activeSymbol = MutableStateFlow(route.symbol)
    private val _timeframe = MutableStateFlow(Timeframe.M15)
    private val _showChart = MutableStateFlow(true)
    private val _showSma20 = MutableStateFlow(true)
    private val _showVolume = MutableStateFlow(true)
    private val _historyState = MutableStateFlow(HistoryFrame())

    private var loadJob: Job? = null

    private val configFlow = combine(
        _activeSymbol,
        _timeframe,
        _showChart,
        _showSma20,
        _showVolume
    ) { sym, tf, chart, sma, vol ->
        ConfigFrame(sym, tf, chart, sma, vol)
    }

    val uiState: StateFlow<GlobalInstrumentDetailUiState> = combine(
        marketIntelligenceRepository.globalMarkets,
        marketDataRepository.instruments,
        configFlow,
        _historyState
    ) { quotes, localInstruments, cfg, hist ->
        val selected = quotes.firstOrNull { it.symbol.equals(cfg.symbol, ignoreCase = true) }
            ?: quotes.firstOrNull()
        val peers = selected?.let { sel ->
            quotes.filter { it.region == sel.region && !it.symbol.equals(sel.symbol, ignoreCase = true) }
                .ifEmpty { quotes.filterNot { it.symbol.equals(sel.symbol, ignoreCase = true) }.take(6) }
        }.orEmpty()
        val localSymbol = selected?.let { resolveLocalTradableSymbol(it.symbol, localInstruments.map { i -> i.symbol }) }

        GlobalInstrumentDetailUiState(
            symbol = selected?.symbol ?: cfg.symbol,
            quote = selected,
            peerQuotes = peers,
            mappedLocalSymbol = localSymbol,
            timeframe = cfg.timeframe,
            showChart = cfg.showChart,
            showSma20 = cfg.showSma20,
            showVolume = cfg.showVolume,
            candles = hist.candles,
            sma20Series = hist.sma20,
            isLiveHistory = hist.isLiveHistory,
            isLoading = hist.isLoading,
            technicals = hist.technicals
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GlobalInstrumentDetailUiState(symbol = route.symbol, isLoading = true)
    )

    init {
        loadForCurrentSymbol(refreshQuoteFirst = false)
    }

    fun selectGlobalSymbol(symbol: String) {
        if (_activeSymbol.value.equals(symbol, ignoreCase = true)) return
        _activeSymbol.value = symbol
        loadForCurrentSymbol(refreshQuoteFirst = false)
    }

    fun selectTimeframe(tf: Timeframe) {
        if (_timeframe.value == tf) return
        _timeframe.value = tf
        loadForCurrentSymbol(refreshQuoteFirst = false)
    }

    fun toggleChartVisible() {
        _showChart.value = !_showChart.value
    }

    fun toggleSma20() {
        _showSma20.value = !_showSma20.value
    }

    fun toggleVolume() {
        _showVolume.value = !_showVolume.value
    }

    fun refresh() {
        loadForCurrentSymbol(refreshQuoteFirst = true)
    }

    private fun loadForCurrentSymbol(refreshQuoteFirst: Boolean) {
        loadJob?.cancel()
        val sym = _activeSymbol.value
        val tf = _timeframe.value
        loadJob = viewModelScope.launch {
            _historyState.value = _historyState.value.copy(isLoading = true)
            if (refreshQuoteFirst) {
                runCatching { marketIntelligenceRepository.refreshAll() }
            }
            val quote = marketIntelligenceRepository.globalMarkets.value
                .firstOrNull { it.symbol.equals(sym, ignoreCase = true) }
                ?: marketIntelligenceRepository.globalMarkets.value.firstOrNull()

            if (quote == null) {
                _historyState.value = HistoryFrame(isLoading = false)
                return@launch
            }

            val (candles, isLive) = marketIntelligenceRepository.fetchGlobalInstrumentHistory(quote, tf)
            val computed = withContext(Dispatchers.Default) {
                val closes: List<Double?> = candles.map { it.close }
                val sma20 = ExpandedIndicatorLibrary.sma(closes, 20)
                val sma50 = ExpandedIndicatorLibrary.sma(closes, 50)
                val ema9 = ExpandedIndicatorLibrary.ema(closes, 9)
                val ema20 = ExpandedIndicatorLibrary.ema(closes, 20)
                val rsi14 = ExpandedIndicatorLibrary.rsi(closes, 14)
                val williamsR = ExpandedIndicatorLibrary.williamsR(candles, 14)
                val macd = ExpandedIndicatorLibrary.macd(closes, 12, 26, 9)
                val adx = ExpandedIndicatorLibrary.adx(candles, 14).adx
                val atr = ExpandedIndicatorLibrary.atr(candles, 14)
                val bb = ExpandedIndicatorLibrary.bollingerBands(closes, 20, 2.0)
                val hv = ExpandedIndicatorLibrary.historicalVolatility(candles, 20)
                val gv = GrowthvistaStrategyEngine.evaluate(
                    symbol = quote.symbol,
                    segment = GrowthvistaSegment.INDEX_FUTURES,
                    candles = candles
                )

                val lastIdx = candles.lastIndex
                val lastClose = candles.lastOrNull()?.close ?: quote.price
                val periodHigh = candles.maxOfOrNull { it.high }
                val periodLow = candles.minOfOrNull { it.low }

                // Classic Floor Pivots from trailing session range
                val pivotSlice = candles.takeLast(minOf(24, candles.size))
                val pHigh = pivotSlice.maxOfOrNull { it.high } ?: lastClose
                val pLow = pivotSlice.minOfOrNull { it.low } ?: lastClose
                val pClose = pivotSlice.lastOrNull()?.close ?: lastClose
                val pivot = (pHigh + pLow + pClose) / 3.0
                val r1 = 2.0 * pivot - pLow
                val s1 = 2.0 * pivot - pHigh
                val r2 = pivot + (pHigh - pLow)
                val s2 = pivot - (pHigh - pLow)

                val e9 = ema9.getOrNull(lastIdx)
                val e20 = ema20.getOrNull(lastIdx)
                val rVal = rsi14.getOrNull(lastIdx)
                val mHist = macd.histogram.getOrNull(lastIdx)

                val bullVotes = listOf(
                    (e9 != null && e20 != null && e9 > e20),
                    (rVal != null && rVal > 52.0),
                    (mHist != null && mHist > 0.0),
                    (quote.changePercent > 0.0)
                ).count { it }
                val bias = when {
                    bullVotes >= 3 -> "BULLISH"
                    bullVotes <= 1 -> "BEARISH"
                    else -> "NEUTRAL"
                }

                val snap = GlobalTechnicalSnapshot(
                    overallBias = bias,
                    rsi14 = rVal,
                    williamsR14 = williamsR.getOrNull(lastIdx),
                    adx14 = adx.getOrNull(lastIdx),
                    atr14 = atr.getOrNull(lastIdx),
                    macdHistogram = mHist,
                    ema9 = e9,
                    ema20 = e20,
                    sma20 = sma20.getOrNull(lastIdx),
                    sma50 = sma50.getOrNull(lastIdx),
                    bbUpper = bb.upper.getOrNull(lastIdx),
                    bbLower = bb.lower.getOrNull(lastIdx),
                    periodHigh = periodHigh,
                    periodLow = periodLow,
                    pivot = pivot,
                    r1 = r1,
                    r2 = r2,
                    s1 = s1,
                    s2 = s2,
                    annualizedVolPercent = hv.getOrNull(lastIdx),
                    growthvistaSignal = gv
                )
                sma20 to snap
            }

            _historyState.value = HistoryFrame(
                candles = candles,
                sma20 = computed.first,
                isLiveHistory = isLive,
                isLoading = false,
                technicals = computed.second
            )
        }
    }

    private fun resolveLocalTradableSymbol(globalSymbol: String, localSymbols: List<String>): String? {
        val upper = globalSymbol.uppercase()
        val candidate = when (upper) {
            "NIFTY 50", "GIFT NIFTY" -> "NIFTY"
            "BANKNIFTY" -> "BANKNIFTY"
            "SENSEX" -> "SENSEX"
            "GOLD" -> "GOLD"
            "CRUDE WTI" -> "CRUDEOIL"
            else -> upper
        }
        return localSymbols.firstOrNull { it.equals(candidate, ignoreCase = true) }
    }

    private data class ConfigFrame(
        val symbol: String,
        val timeframe: Timeframe,
        val showChart: Boolean,
        val showSma20: Boolean,
        val showVolume: Boolean
    )

    private data class HistoryFrame(
        val candles: List<Candle> = emptyList(),
        val sma20: List<Double?> = emptyList(),
        val isLiveHistory: Boolean = false,
        val isLoading: Boolean = false,
        val technicals: GlobalTechnicalSnapshot = GlobalTechnicalSnapshot()
    )
}
