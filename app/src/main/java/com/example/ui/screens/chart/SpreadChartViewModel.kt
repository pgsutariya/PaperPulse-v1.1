package com.example.ui.screens.chart

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.local.CandleDao
import com.example.data.local.toDomain
import com.example.data.repository.MarketDataRepository
import com.example.data.signal.SignalRepository
import com.example.domain.chart.ExoticChartTransformers
import com.example.domain.chart.ExoticChartType
import com.example.domain.chart.SpreadChartCalculator
import com.example.domain.chart.SpreadMode
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.ratio.DollarNeutralSizing
import com.example.domain.ratio.PairCointegrationResult
import com.example.domain.ratio.PairTradingEngine
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import com.example.ui.navigation.SpreadChartRoute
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
import java.math.BigDecimal
import javax.inject.Inject

data class SpreadChartUiState(
    val availableInstruments: List<Instrument> = emptyList(),
    val symbolA: String = "RELIANCE",
    val symbolB: String = "NIFTY",
    val instrumentA: Instrument? = null,
    val instrumentB: Instrument? = null,
    val mode: SpreadMode = SpreadMode.RATIO,
    val ratioMultiplierText: String = "1",
    val timeframe: Timeframe = Timeframe.M5,
    val exoticChartType: ExoticChartType = ExoticChartType.CANDLES,
    val candles: List<Candle> = emptyList(),
    val sma20: List<Double?> = emptyList(),
    val showSma20: Boolean = true,
    val showVolume: Boolean = true,
    val isLoading: Boolean = false,
    val statusNote: String = "",
    val pairAnalytics: PairCointegrationResult? = null,
    val pairCapitalText: String = "100000",
    val dollarNeutralSizing: DollarNeutralSizing? = null
) {
    /** Sub-minute intervals are enabled only when BOTH legs are CRYPTO (tick feed). */
    val effectiveSegmentForTimeframes: MarketSegment
        get() = if (instrumentA?.segment == MarketSegment.CRYPTO && instrumentB?.segment == MarketSegment.CRYPTO) {
            MarketSegment.CRYPTO
        } else {
            instrumentA?.segment?.takeIf { it != MarketSegment.CRYPTO }
                ?: instrumentB?.segment?.takeIf { it != MarketSegment.CRYPTO }
                ?: MarketSegment.NSE
        }

    val formulaTitle: String
        get() {
            val k = ratioMultiplierText.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal.ONE
            val kPrefix = if (k.compareTo(BigDecimal.ONE) == 0) "" else "${k.stripTrailingZeros().toPlainString()}×"
            return when (mode) {
                SpreadMode.RATIO -> "$symbolA / $symbolB" + if (kPrefix.isNotEmpty()) " ($kPrefix)" else ""
                SpreadMode.DIFFERENCE -> "$symbolA − $kPrefix$symbolB"
            }
        }
}

@HiltViewModel
class SpreadChartViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    marketDataRepository: MarketDataRepository,
    private val signalRepository: SignalRepository,
    private val candleDao: CandleDao
) : ViewModel() {

    private val route = savedStateHandle.toRoute<SpreadChartRoute>()

    private val _symbolA = MutableStateFlow(route.symbolA.ifBlank { "RELIANCE" })
    private val _symbolB = MutableStateFlow(
        route.symbolB.ifBlank { if (route.symbolA == "NIFTY") "BANKNIFTY" else "NIFTY" }
    )
    private val _mode = MutableStateFlow(SpreadMode.RATIO)
    private val _ratioText = MutableStateFlow("1")
    private val _timeframe = MutableStateFlow(Timeframe.M5)
    private val _exoticType = MutableStateFlow(ExoticChartType.CANDLES)
    private val _showSma20 = MutableStateFlow(true)
    private val _showVolume = MutableStateFlow(true)
    private val _pairCapitalText = MutableStateFlow("100000")
    private val _seriesState = MutableStateFlow(SpreadSeriesFrame())

    private var computeJob: Job? = null

    private val pairFlow = combine(_symbolA, _symbolB, _mode) { a, b, m -> Triple(a, b, m) }
    private val chartCfgFlow = combine(_ratioText, _timeframe, _exoticType) { r, tf, ex -> Triple(r, tf, ex) }

    private val configFlow = combine(pairFlow, chartCfgFlow) { pair, cfg ->
        SpreadConfig(
            symbolA = pair.first,
            symbolB = pair.second,
            mode = pair.third,
            ratioText = cfg.first,
            timeframe = cfg.second,
            exoticType = cfg.third
        )
    }

    private val viewOptionsFlow = combine(_showSma20, _showVolume, _pairCapitalText) { sma, vol, cap ->
        Triple(sma, vol, cap)
    }

    val uiState: StateFlow<SpreadChartUiState> = combine(
        marketDataRepository.instruments,
        configFlow,
        viewOptionsFlow,
        _seriesState
    ) { instruments, cfg, opts, frame ->
        val instA = instruments.firstOrNull { it.symbol.equals(cfg.symbolA, ignoreCase = true) }
        val instB = instruments.firstOrNull { it.symbol.equals(cfg.symbolB, ignoreCase = true) }
        val priceA = instA?.ltp ?: frame.lastPriceA
        val priceB = instB?.ltp ?: frame.lastPriceB
        val capital = opts.third.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal("100000")
        val sizing = if (priceA != null && priceB != null && priceA > BigDecimal.ZERO && priceB > BigDecimal.ZERO) {
            PairTradingEngine.computeDollarNeutralSizing(
                symbolA = cfg.symbolA,
                symbolB = cfg.symbolB,
                priceA = priceA,
                priceB = priceB,
                totalCapital = capital,
                signal = frame.pairAnalytics?.signal ?: com.example.domain.ratio.PairTradingSignal.NEUTRAL
            )
        } else {
            null
        }
        SpreadChartUiState(
            availableInstruments = instruments,
            symbolA = cfg.symbolA,
            symbolB = cfg.symbolB,
            instrumentA = instA,
            instrumentB = instB,
            mode = cfg.mode,
            ratioMultiplierText = cfg.ratioText,
            timeframe = cfg.timeframe,
            exoticChartType = cfg.exoticType,
            candles = frame.candles,
            sma20 = frame.sma20,
            showSma20 = opts.first,
            showVolume = opts.second,
            isLoading = frame.isLoading,
            statusNote = frame.statusNote,
            pairAnalytics = frame.pairAnalytics,
            pairCapitalText = opts.third,
            dollarNeutralSizing = sizing
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SpreadChartUiState(
            symbolA = _symbolA.value,
            symbolB = _symbolB.value
        )
    )

    init {
        recomputeSpread(loadHistoryFirst = true)
    }

    fun selectSymbolA(symbol: String) {
        if (_symbolA.value == symbol) return
        _symbolA.value = symbol
        ensureValidTimeframe()
        recomputeSpread(loadHistoryFirst = true)
    }

    fun selectSymbolB(symbol: String) {
        if (_symbolB.value == symbol) return
        _symbolB.value = symbol
        ensureValidTimeframe()
        recomputeSpread(loadHistoryFirst = true)
    }

    fun swapInstruments() {
        val a = _symbolA.value
        val b = _symbolB.value
        _symbolA.value = b
        _symbolB.value = a
        recomputeSpread(loadHistoryFirst = false)
    }

    fun applyPairPreset(symbolA: String, symbolB: String, mode: SpreadMode = SpreadMode.RATIO) {
        _symbolA.value = symbolA
        _symbolB.value = symbolB
        _mode.value = mode
        _ratioText.value = "1"
        ensureValidTimeframe()
        recomputeSpread(loadHistoryFirst = true)
    }

    fun setSpreadMode(mode: SpreadMode) {
        if (_mode.value == mode) return
        _mode.value = mode
        recomputeSpread(loadHistoryFirst = false)
    }

    fun updateRatioMultiplier(raw: String) {
        val cleaned = sanitizeDecimal(raw)
        _ratioText.value = cleaned
        recomputeSpread(loadHistoryFirst = false)
    }

    fun setTimeframe(tf: Timeframe) {
        val effectiveSeg = uiState.value.effectiveSegmentForTimeframes
        if (!tf.isSupportedFor(effectiveSeg)) return
        if (_timeframe.value == tf) return
        _timeframe.value = tf
        recomputeSpread(loadHistoryFirst = true)
    }

    fun setExoticChartType(type: ExoticChartType) {
        if (_exoticType.value == type) return
        _exoticType.value = type
        recomputeSpread(loadHistoryFirst = false)
    }

    fun toggleSma20() {
        _showSma20.value = !_showSma20.value
    }

    fun toggleVolume() {
        _showVolume.value = !_showVolume.value
    }

    fun updatePairCapital(raw: String) {
        _pairCapitalText.value = sanitizeDecimal(raw)
    }

    fun refresh() {
        recomputeSpread(loadHistoryFirst = true)
    }

    private fun ensureValidTimeframe() {
        val seg = uiState.value.effectiveSegmentForTimeframes
        if (!_timeframe.value.isSupportedFor(seg)) {
            _timeframe.value = Timeframe.M5
        }
    }

    private fun recomputeSpread(loadHistoryFirst: Boolean) {
        computeJob?.cancel()
        val symA = _symbolA.value
        val symB = _symbolB.value
        val tf = _timeframe.value
        val mode = _mode.value
        val k = _ratioText.value.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal.ONE
        val exotic = _exoticType.value

        computeJob = viewModelScope.launch {
            _seriesState.value = SpreadSeriesFrame(isLoading = true, statusNote = "Loading $symA & $symB (${tf.label})…")
            if (loadHistoryFirst) {
                runCatching { signalRepository.loadHistory(symA, tf, force = false) }
                runCatching { signalRepository.loadHistory(symB, tf, force = false) }
                runCatching { signalRepository.backfillGaps(symA, tf) }
                runCatching { signalRepository.backfillGaps(symB, tf) }
            }
            val rawA = loadCandlesWithRoomFallback(symA, tf)
            val rawB = loadCandlesWithRoomFallback(symB, tf)

            val computed = withContext(Dispatchers.Default) {
                val spread = SpreadChartCalculator.compute(
                    candlesA = rawA,
                    candlesB = rawB,
                    mode = mode,
                    ratioMultiplier = k
                )
                val transformed = ExoticChartTransformers.transform(spread, exotic)
                val sma = TechnicalIndicators.sma(transformed.map { it.close }, 20)
                val pairStats = PairTradingEngine.analyzePair(
                    symbolA = symA,
                    symbolB = symB,
                    candlesA = rawA,
                    candlesB = rawB
                )
                Triple(transformed, sma, pairStats)
            }

            val note = when {
                rawA.isEmpty() && rawB.isEmpty() -> "Waiting for candle history for $symA and $symB."
                rawA.isEmpty() -> "No candles loaded yet for $symA (${tf.label})."
                rawB.isEmpty() -> "No candles loaded yet for $symB (${tf.label})."
                computed.first.isEmpty() -> "Unable to align spread candles for $symA & $symB."
                else -> "${computed.first.size} synthetic ${exotic.label} bars • ${mode.label}"
            }
            _seriesState.value = SpreadSeriesFrame(
                candles = computed.first,
                sma20 = computed.second,
                pairAnalytics = computed.third,
                lastPriceA = rawA.lastOrNull()?.close?.let { BigDecimal.valueOf(it) },
                lastPriceB = rawB.lastOrNull()?.close?.let { BigDecimal.valueOf(it) },
                isLoading = false,
                statusNote = note
            )
        }
    }

    private suspend fun loadCandlesWithRoomFallback(symbol: String, tf: Timeframe): List<Candle> {
        val fromMemory = signalRepository.getRecentCandles(symbol, tf)
        if (fromMemory.isNotEmpty()) return fromMemory
        return withContext(Dispatchers.IO) {
            candleDao.getRecent(symbol, tf, limit = 300).reversed().map { it.toDomain() }
        }
    }

    private fun sanitizeDecimal(input: String): String {
        val filtered = input.filter { it.isDigit() || it == '.' }
        val firstDot = filtered.indexOf('.')
        return if (firstDot == -1) filtered else {
            filtered.substring(0, firstDot + 1) + filtered.substring(firstDot + 1).replace(".", "")
        }
    }

    private data class SpreadConfig(
        val symbolA: String,
        val symbolB: String,
        val mode: SpreadMode,
        val ratioText: String,
        val timeframe: Timeframe,
        val exoticType: ExoticChartType
    )

    private data class SpreadSeriesFrame(
        val candles: List<Candle> = emptyList(),
        val sma20: List<Double?> = emptyList(),
        val pairAnalytics: PairCointegrationResult? = null,
        val lastPriceA: BigDecimal? = null,
        val lastPriceB: BigDecimal? = null,
        val isLoading: Boolean = false,
        val statusNote: String = ""
    )
}
