package com.example.ui.screens.quant

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.local.CandleDao
import com.example.data.local.toDomain
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.SignalRepository
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.options.IndexLotSize
import com.example.domain.options.StrategyLeg
import com.example.domain.ratio.AssetClassMarginRule
import com.example.domain.ratio.EodBatchSnapshot
import com.example.domain.ratio.MarginEvaluationResult
import com.example.domain.ratio.MultiLegAonValidation
import com.example.domain.ratio.OptionRatioSpreadEngine
import com.example.domain.ratio.PairCointegrationResult
import com.example.domain.ratio.PairTradingEngine
import com.example.domain.ratio.ParentGreeksAggregate
import com.example.domain.ratio.RatioSpreadTemplate
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.ContinuationSetup
import com.example.domain.strategy.GrowthvistaSegment
import com.example.domain.strategy.GrowthvistaSignal
import com.example.domain.strategy.GrowthvistaStrategyEngine
import com.example.domain.strategy.ThreeContinuationDetector
import com.example.ui.navigation.QuantDeskRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import javax.inject.Inject

enum class QuantDeskTab(val label: String) {
    GROWTHVISTA("Growthvista SOP"),
    THREE_CONTINUATION("3-Cont 1:2"),
    RATIO_MARGIN("Ratio & Margin"),
    PAIR_ZSCORE("Pair Z-Score")
}

data class QuantDeskUiState(
    val selectedTab: QuantDeskTab = QuantDeskTab.GROWTHVISTA,
    val selectedTimeframe: Timeframe = Timeframe.M5,
    val isScanning: Boolean = false,
    val growthvistaSignals: List<GrowthvistaSignal> = emptyList(),
    val continuationSetups: List<ContinuationSetup> = emptyList(),
    // Option Ratio Spread + Margin + EOD Batch Lab
    val ratioUnderlying: String = "NIFTY",
    val ratioTemplate: RatioSpreadTemplate = RatioSpreadTemplate.CALL_FRONT_RATIO_1X2,
    val ratioMarginRule: AssetClassMarginRule = AssetClassMarginRule.OPTION_FRONT_RATIO,
    val ratioSpot: BigDecimal = BigDecimal("24500.00"),
    val ratioIvPercent: Double = 14.5,
    val ratioDaysToExpiry: Double = 7.0,
    val ratioLegs: List<StrategyLeg> = emptyList(),
    val parentGreeks: ParentGreeksAggregate? = null,
    val aonValidation: MultiLegAonValidation? = null,
    val marginEvaluation: MarginEvaluationResult? = null,
    val eodSnapshot: EodBatchSnapshot? = null,
    // Pair Z-Score Scanner
    val pairResults: List<PairCointegrationResult> = emptyList(),
    val accountEquity: BigDecimal = BigDecimal("1000000.00")
)

@HiltViewModel
class QuantDeskViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketDataRepository: MarketDataRepository,
    private val signalRepository: SignalRepository,
    private val candleDao: CandleDao,
    private val tradingRepository: TradingRepository
) : ViewModel() {

    private val route = savedStateHandle.toRoute<QuantDeskRoute>()
    private val initialTab = QuantDeskTab.entries.getOrElse(route.initialTab) { QuantDeskTab.GROWTHVISTA }

    private val _uiState = MutableStateFlow(QuantDeskUiState(selectedTab = initialTab))
    val uiState: StateFlow<QuantDeskUiState> = _uiState.asStateFlow()

    private var scanJob: Job? = null

    init {
        recomputeRatioLab()
        runFullScan()
    }

    fun selectTab(tab: QuantDeskTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectTimeframe(tf: Timeframe) {
        if (_uiState.value.selectedTimeframe == tf) return
        _uiState.update { it.copy(selectedTimeframe = tf) }
        runFullScan()
    }

    fun selectRatioTemplate(template: RatioSpreadTemplate) {
        val rule = when (template) {
            RatioSpreadTemplate.CALL_FRONT_RATIO_1X2,
            RatioSpreadTemplate.PUT_FRONT_RATIO_1X2 -> AssetClassMarginRule.OPTION_FRONT_RATIO
            RatioSpreadTemplate.CALL_BACKSPREAD_1X2,
            RatioSpreadTemplate.PUT_BACKSPREAD_1X2 -> AssetClassMarginRule.OPTION_BACKSPREAD
        }
        _uiState.update { it.copy(ratioTemplate = template, ratioMarginRule = rule) }
        recomputeRatioLab()
    }

    fun selectMarginRule(rule: AssetClassMarginRule) {
        _uiState.update { it.copy(ratioMarginRule = rule) }
        recomputeRatioLab()
    }

    fun runFullScan() {
        scanJob?.cancel()
        val tf = _uiState.value.selectedTimeframe
        scanJob = viewModelScope.launch {
            _uiState.update { it.copy(isScanning = true) }
            val instruments: List<Instrument> = marketDataRepository.instruments.first { it.isNotEmpty() }
            val account = tradingRepository.accountState.first()
            val equity = account.virtualCapital.add(account.realisedPnl).coerceAtLeast(BigDecimal("100000"))

            val scanTargets = instruments.take(12)
            val candlesBySymbol = LinkedHashMap<String, List<Candle>>()
            for (inst in scanTargets) {
                val c = loadCandles(inst.symbol, tf)
                if (c.size >= 12) {
                    candlesBySymbol[inst.symbol] = c
                }
            }

            val niftySpot = instruments.firstOrNull { it.symbol.equals("NIFTY", ignoreCase = true) }?.ltp
                ?: BigDecimal("24500.00")

            val computed: Triple<List<GrowthvistaSignal>, List<ContinuationSetup>, List<PairCointegrationResult>> =
                withContext(Dispatchers.Default) {
                    val gvSignals = scanTargets.mapNotNull { inst ->
                        val candles = candlesBySymbol[inst.symbol] ?: return@mapNotNull null
                        val seg = mapSegment(inst)
                        GrowthvistaStrategyEngine.evaluate(
                            symbol = inst.symbol,
                            segment = seg,
                            candles = candles
                        )
                    }.sortedByDescending { it.checklistScore }

                    val contSetups = scanTargets.mapNotNull { inst ->
                        val candles = candlesBySymbol[inst.symbol] ?: return@mapNotNull null
                        ThreeContinuationDetector.detect(
                            symbol = inst.symbol,
                            timeframe = tf,
                            candles = candles
                        )
                    }

                    val pairSpecs = listOf(
                        "RELIANCE" to "NIFTY",
                        "HDFCBANK" to "BANKNIFTY",
                        "TCS" to "INFY",
                        "ETHUSDT" to "BTCUSDT"
                    )
                    val pairs = pairSpecs.mapNotNull { (a, b) ->
                        val ca = candlesBySymbol[a] ?: return@mapNotNull null
                        val cb = candlesBySymbol[b] ?: return@mapNotNull null
                        PairTradingEngine.analyzePair(a, b, ca, cb)
                    }

                    Triple(gvSignals, contSetups, pairs)
                }

            _uiState.update {
                it.copy(
                    isScanning = false,
                    accountEquity = equity,
                    ratioSpot = niftySpot,
                    growthvistaSignals = computed.first,
                    continuationSetups = computed.second,
                    pairResults = computed.third
                )
            }
            recomputeRatioLab()
        }
    }

    private fun recomputeRatioLab() {
        val cur = _uiState.value
        val spot = cur.ratioSpot.max(BigDecimal("100"))
        val step = if (spot > BigDecimal("10000")) BigDecimal("100") else BigDecimal("50")
        val atmStrike = BigDecimal.valueOf(
            (kotlin.math.round(spot.toDouble() / step.toDouble()) * step.toDouble()).toLong()
        )
        // The ratio lab sizes a hypothetical spread, so there is no contract to read a lot size
        // off; it has to come from the underlying's name. The literal 75 that used to be here was
        // NIFTY's lot size until the January 2026 re-cut, and was wrong for every other index even
        // before that. These legs reach a real order ticket as lots x lotSize, so an unrecognized
        // underlying falls back to 1 rather than to an index's lot: understating a paper quantity
        // is recoverable, inventing one 65x too large is not.
        val lotSize = IndexLotSize.forSymbolOrDefault(cur.ratioUnderlying, default = 1)
        val tteYears = (cur.ratioDaysToExpiry / 365.0).coerceAtLeast(1.0 / 365.0)
        val ivDec = (cur.ratioIvPercent / 100.0).coerceIn(0.05, 1.5)

        val legs = OptionRatioSpreadEngine.buildRatioSpread(
            template = cur.ratioTemplate,
            underlying = cur.ratioUnderlying,
            expiry = "NEAR-WK",
            atmStrike = atmStrike,
            strikeStep = step,
            lotSize = lotSize
        ) { type, strike ->
            OptionRatioSpreadEngine.priceBinomialOption(
                spot = spot.toDouble(),
                strike = strike.toDouble(),
                timeToExpiryYears = tteYears,
                ivDecimal = ivDec,
                isCall = type == com.example.domain.options.OptionLegInstrumentType.CE
            ).theoreticalPrice
        }
        val greeks = OptionRatioSpreadEngine.aggregateParentGreeks(
            legs = legs,
            spotPrice = spot,
            timeToExpiryYears = tteYears,
            ivDecimal = ivDec,
            useBinomialModel = true
        )
        val netPerUnit = legs.fold(BigDecimal.ZERO) { acc, leg ->
            val unit = leg.entryPrice.multiply(BigDecimal.valueOf(leg.lots.toLong()))
            if (leg.side == com.example.domain.model.OrderSide.SELL) acc.add(unit) else acc.subtract(unit)
        }
        val aon = OptionRatioSpreadEngine.validateMultiLegAon(
            legs = legs,
            userNetLimitPrice = netPerUnit.subtract(BigDecimal("5.00")),
            assetRule = cur.ratioMarginRule,
            availableBuyingPower = cur.accountEquity
        )
        val margin = OptionRatioSpreadEngine.evaluateMarginByAssetClass(
            assetRule = cur.ratioMarginRule,
            legs = legs,
            accountEquity = cur.accountEquity,
            existingUsedMargin = BigDecimal.ZERO
        )
        val eod = OptionRatioSpreadEngine.simulateEodBatch(
            sessionLabel = "EOD Close Simulation",
            startingEquity = cur.accountEquity,
            legs = legs,
            settlementSpot = spot.multiply(BigDecimal("1.008")),
            cryptoForexNotional = BigDecimal("250000.00")
        )

        _uiState.update {
            it.copy(
                ratioLegs = legs,
                parentGreeks = greeks,
                aonValidation = aon,
                marginEvaluation = margin,
                eodSnapshot = eod
            )
        }
    }

    private suspend fun loadCandles(symbol: String, tf: Timeframe): List<Candle> {
        val mem = signalRepository.getRecentCandles(symbol, tf)
        if (mem.size >= 12) return mem
        runCatching { signalRepository.loadHistory(symbol, tf, force = false) }
        val after = signalRepository.getRecentCandles(symbol, tf)
        if (after.size >= 12) return after
        return withContext(Dispatchers.IO) {
            candleDao.getRecent(symbol, tf, limit = 250).reversed().map { it.toDomain() }
        }
    }

    private fun mapSegment(inst: Instrument): GrowthvistaSegment = when {
        inst.symbol.contains("NIFTY", ignoreCase = true) || inst.symbol.contains("SENSEX", ignoreCase = true) ->
            GrowthvistaSegment.INDEX_FUTURES
        inst.type.name.contains("OPTION") -> GrowthvistaSegment.STOCK_OPTIONS
        inst.type.name.contains("FUTURE") -> GrowthvistaSegment.STOCK_FUTURES
        else -> GrowthvistaSegment.CASH_EQUITY
    }
}
