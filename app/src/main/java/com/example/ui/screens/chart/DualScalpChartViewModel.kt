package com.example.ui.screens.chart

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.alerts.PriceAlert
import com.example.data.alerts.PriceAlertCondition
import com.example.data.alerts.PriceAlertRepository
import com.example.data.alerts.TriggeredPriceAlertEvent
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.SignalRepository
import com.example.domain.analysis.AdvancedIndicators
import com.example.domain.chart.BarReplayEngine
import com.example.domain.chart.BarReplayState
import com.example.domain.chart.CamarillaLevels
import com.example.domain.chart.PivotLevelsCalculator
import com.example.domain.chart.Range26Calculator
import com.example.domain.chart.Range26Result
import com.example.domain.chart.ReplaySpeed
import com.example.domain.chart.TrendikaterrTtcEngine
import com.example.domain.chart.TrendikaterrTtcResult
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionLegQuote
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import com.example.domain.model.OrderPlacementRequest
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderType
import com.example.domain.model.Position
import com.example.domain.model.ProductType
import com.example.domain.model.RiskInputMode
import com.example.domain.model.ValidityType
import com.example.domain.options.OptionChainEligibility
import com.example.domain.options.SeededOptionChainGenerator
import com.example.domain.pattern.OteFibonacciAnalyzer
import com.example.domain.pattern.OteFibonacciEvaluation
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.Candle
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.RiskGuardrailStatus
import com.example.ui.navigation.DualScalpChartRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs

enum class StrikeOffsetPreset(val label: String, val steps: Int) {
    DEEP_ITM("ITM-2", -2),
    ITM("ITM-1", -1),
    ATM("ATM", 0),
    OTM("OTM+1", 1),
    DEEP_OTM("OTM+2", 2)
}

enum class ScalpSlTargetPreset(
    val label: String,
    val slPercent: Double?,
    val targetPercent: Double?
) {
    TIGHT_8_16("-8% / +16%", 8.0, 16.0),
    SCALP_10_20("-10% / +20%", 10.0, 20.0),
    MOMENTUM_15_30("-15% / +30%", 15.0, 30.0),
    MANUAL("Manual", null, null)
}

@Immutable
data class PivotRoomWarning(
    val wallLabel: String,
    val wallPrice: Double,
    val distancePoints: Double,
    val isTight: Boolean
)

@Immutable
data class DualScalpChartUiState(
    val spotSymbol: String = "NIFTY",
    val timeframe: Timeframe = Timeframe.M3,
    val optionType: OptionType = OptionType.CE,
    val strikeOffset: StrikeOffsetPreset = StrikeOffsetPreset.ATM,
    val isDarkTheme: Boolean = true,
    val isLoadingChain: Boolean = false,
    val isSeededFallback: Boolean = false,
    val spotInstrument: Instrument? = null,
    val spotCandles: List<Candle> = emptyList(),
    val spotVwap: List<Double?> = emptyList(),
    val spotTtc: TrendikaterrTtcResult? = null,
    val spotCamarilla: CamarillaLevels? = null,
    val showOteFib: Boolean = true,
    val showRange26: Boolean = false,
    val spotOteEvaluation: OteFibonacciEvaluation? = null,
    val spotRange26: Range26Result? = null,
    val pivotRoomWarning: PivotRoomWarning? = null,
    val chainSnapshot: OptionChainSnapshot? = null,
    val watchlistOptionSymbols: List<Instrument> = emptyList(),
    val selectedCustomOptionSymbol: String? = null,
    val ceLeg: OptionLegQuote? = null,
    val peLeg: OptionLegQuote? = null,
    val selectedLeg: OptionLegQuote? = null,
    val optionInstrument: Instrument? = null,
    val optionCandles: List<Candle> = emptyList(),
    val optionVwap: List<Double?> = emptyList(),
    val optionTtc: TrendikaterrTtcResult? = null,
    val optionOteEvaluation: OteFibonacciEvaluation? = null,
    val optionRange26: Range26Result? = null,
    val optionTradeLines: List<GoChartTradeLine> = emptyList(),
    val openPosition: Position? = null,
    val lots: Int = 1,
    val suggestedRiskLots: Int = 1,
    val riskPreset: ScalpSlTargetPreset = ScalpSlTargetPreset.SCALP_10_20,
    val availableMargin: BigDecimal = BigDecimal.ZERO,
    val guardrailStatus: RiskGuardrailStatus = RiskGuardrailStatus(),
    val isSubmittingOrder: Boolean = false,
    val fitSignal: Int = 0,
    val isReplayActive: Boolean = false,
    val isReplayPlaying: Boolean = false,
    val replaySpeed: ReplaySpeed = ReplaySpeed.NORMAL,
    val spotReplayState: BarReplayState = BarReplayState(),
    val optionReplayState: BarReplayState = BarReplayState(),
    val spotPriceAlerts: List<PriceAlert> = emptyList(),
    val optionPriceAlerts: List<PriceAlert> = emptyList(),
    val triggeredAlertBanner: TriggeredPriceAlertEvent? = null,
    val recentlyCrossedAlertIds: Set<String> = emptySet(),
    val hasNotificationPermission: Boolean = true
)

@HiltViewModel
class DualScalpChartViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketDataRepository: MarketDataRepository,
    private val tradingRepository: TradingRepository,
    private val signalRepository: SignalRepository,
    private val prefsRepository: TradingPreferencesRepository,
    private val priceAlertRepository: PriceAlertRepository
) : ViewModel() {

    private val route: DualScalpChartRoute = runCatching {
        savedStateHandle.toRoute<DualScalpChartRoute>()
    }.getOrDefault(DualScalpChartRoute())

    private val initialSpot = resolveNormalizedSpot(route.initialSpotSymbol)

    private val _spotSymbol = MutableStateFlow(initialSpot)
    private val _timeframe = MutableStateFlow(Timeframe.M3)
    private val _optionType = MutableStateFlow(OptionType.CE)
    private val _strikeOffset = MutableStateFlow(StrikeOffsetPreset.ATM)
    private val _lots = MutableStateFlow(1)
    private val _riskPreset = MutableStateFlow(ScalpSlTargetPreset.SCALP_10_20)
    private val _chainSnapshot = MutableStateFlow<OptionChainSnapshot?>(null)
    private val _isLoadingChain = MutableStateFlow(false)
    private val _isSeededFallback = MutableStateFlow(false)
    private val _spotRawCandles = MutableStateFlow<List<Candle>>(emptyList())
    private val _optionRawCandles = MutableStateFlow<List<Candle>>(emptyList())
    private val _isSubmitting = MutableStateFlow(false)
    private val _fitSignal = MutableStateFlow(0)
    private val _showOteFib = MutableStateFlow(true)
    private val _showRange26 = MutableStateFlow(false)
    private val _customOptionSymbol = MutableStateFlow<String?>(null)
    private val _spotReplay = MutableStateFlow(BarReplayState())
    private val _optionReplay = MutableStateFlow(BarReplayState())
    private val _replaySpeed = MutableStateFlow(ReplaySpeed.NORMAL)
    private val _triggeredAlertBanner = MutableStateFlow<TriggeredPriceAlertEvent?>(null)
    private val _recentlyCrossedAlertIds = MutableStateFlow<Set<String>>(emptySet())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var chainJob: Job? = null
    private var historyJob: Job? = null
    private var replayPlayJob: Job? = null
    private var alertBannerDismissJob: Job? = null

    private data class ControlTuple(
        val spotSymbol: String,
        val timeframe: Timeframe,
        val optionType: OptionType,
        val strikeOffset: StrikeOffsetPreset,
        val lots: Int,
        val riskPreset: ScalpSlTargetPreset,
        val isLoadingChain: Boolean,
        val isSeededFallback: Boolean,
        val isSubmitting: Boolean,
        val fitSignal: Int,
        val showOteFib: Boolean,
        val showRange26: Boolean,
        val customOptionSymbol: String?,
        val isDarkTheme: Boolean,
        val spotReplay: BarReplayState,
        val optionReplay: BarReplayState,
        val replaySpeed: ReplaySpeed
    )

    private val firstControlsFlow = combine(
        _spotSymbol,
        _timeframe,
        _optionType,
        _strikeOffset,
        _lots
    ) { sym, tf, optType, offset, lots ->
        ControlFirst5(sym, tf, optType, offset, lots)
    }

    private data class ControlFirst5(
        val spotSymbol: String,
        val timeframe: Timeframe,
        val optionType: OptionType,
        val strikeOffset: StrikeOffsetPreset,
        val lots: Int
    )

    private data class ControlSecond5(
        val riskPreset: ScalpSlTargetPreset,
        val isLoadingChain: Boolean,
        val isSeededFallback: Boolean,
        val isSubmitting: Boolean,
        val fitSignal: Int
    )

    private val secondControlsFlow = combine(
        _riskPreset,
        _isLoadingChain,
        _isSeededFallback,
        _isSubmitting,
        _fitSignal
    ) { preset, loading, seeded, sub, fit ->
        ControlSecond5(preset, loading, seeded, sub, fit)
    }

    private val extraControlsFlow = combine(
        _showOteFib,
        _showRange26,
        _customOptionSymbol,
        _spotReplay,
        _optionReplay,
        _replaySpeed,
        prefsRepository.darkThemeFlow
    ) { values ->
        ExtraControls(
            showOteFib = values[0] as Boolean,
            showRange26 = values[1] as Boolean,
            customOptionSymbol = values[2] as String?,
            spotReplay = values[3] as BarReplayState,
            optionReplay = values[4] as BarReplayState,
            replaySpeed = values[5] as ReplaySpeed,
            isDarkTheme = values[6] as Boolean
        )
    }

    private data class ExtraControls(
        val showOteFib: Boolean,
        val showRange26: Boolean,
        val customOptionSymbol: String?,
        val spotReplay: BarReplayState,
        val optionReplay: BarReplayState,
        val replaySpeed: ReplaySpeed,
        val isDarkTheme: Boolean
    )

    private val controlsFlow = combine(
        firstControlsFlow,
        secondControlsFlow,
        extraControlsFlow
    ) { first5, second5, extra ->
        ControlTuple(
            spotSymbol = first5.spotSymbol,
            timeframe = first5.timeframe,
            optionType = first5.optionType,
            strikeOffset = first5.strikeOffset,
            lots = first5.lots,
            riskPreset = second5.riskPreset,
            isLoadingChain = second5.isLoadingChain,
            isSeededFallback = second5.isSeededFallback,
            isSubmitting = second5.isSubmitting,
            fitSignal = second5.fitSignal,
            showOteFib = extra.showOteFib,
            showRange26 = extra.showRange26,
            customOptionSymbol = extra.customOptionSymbol,
            isDarkTheme = extra.isDarkTheme,
            spotReplay = extra.spotReplay,
            optionReplay = extra.optionReplay,
            replaySpeed = extra.replaySpeed
        )
    }

    private data class MarketTuple(
        val instruments: Map<String, Instrument>,
        val chain: OptionChainSnapshot?,
        val spotRaw: List<Candle>,
        val optionRaw: List<Candle>,
        val positions: List<Position>,
        val availableMargin: BigDecimal,
        val riskPercent: Double,
        val guardrail: RiskGuardrailStatus,
        val allAlerts: List<PriceAlert>,
        val triggeredBanner: TriggeredPriceAlertEvent?,
        val recentlyCrossedIds: Set<String>
    )

    private val alertBundleFlow = combine(
        priceAlertRepository.allAlerts,
        _triggeredAlertBanner,
        _recentlyCrossedAlertIds
    ) { alerts, banner, crossedIds ->
        Triple(alerts, banner, crossedIds)
    }

    private val marketFlow = combine(
        combine(marketDataRepository.instruments, _chainSnapshot, _spotRawCandles, _optionRawCandles) { insts, chain, sRaw, oRaw ->
            listOf(insts.associateBy { it.symbol.uppercase(Locale.US) }, chain, sRaw, oRaw)
        },
        combine(
            tradingRepository.positions,
            tradingRepository.accountState,
            prefsRepository.riskGuardrailConfigFlow,
            tradingRepository.observeRiskGuardrailStatus(isUsdBook = false)
        ) { pos, acc, cfg, guardrail ->
            listOf(pos, acc.availableMargin, cfg.riskPerTradePercent, guardrail)
        },
        alertBundleFlow
    ) { m1, m2, alertBundle ->
        @Suppress("UNCHECKED_CAST")
        MarketTuple(
            instruments = m1[0] as Map<String, Instrument>,
            chain = m1[1] as OptionChainSnapshot?,
            spotRaw = m1[2] as List<Candle>,
            optionRaw = m1[3] as List<Candle>,
            positions = m2[0] as List<Position>,
            availableMargin = m2[1] as BigDecimal,
            riskPercent = m2[2] as Double,
            guardrail = m2[3] as RiskGuardrailStatus,
            allAlerts = alertBundle.first,
            triggeredBanner = alertBundle.second,
            recentlyCrossedIds = alertBundle.third
        )
    }

    val uiState: StateFlow<DualScalpChartUiState> = combine(controlsFlow, marketFlow) { ctrl, mkt ->
        val spotInst = mkt.instruments[ctrl.spotSymbol.uppercase(Locale.US)]
        val liveSpotCandles = buildLiveCandles(
            raw = mkt.spotRaw,
            symbol = ctrl.spotSymbol,
            tf = ctrl.timeframe,
            instrument = spotInst
        )
        val isReplay = ctrl.spotReplay.isActive && ctrl.spotReplay.replayedCandles.isNotEmpty()
        val spotCandles = if (isReplay) ctrl.spotReplay.replayedCandles else liveSpotCandles
        val spotVwap = TechnicalIndicators.vwap(spotCandles)
        val spotSeg = spotInst?.segment ?: segmentForSpot(ctrl.spotSymbol)
        val spotTtc = TrendikaterrTtcEngine.evaluate(
            symbol = ctrl.spotSymbol,
            candles = spotCandles,
            segment = spotSeg,
            instrumentType = spotInst?.type ?: InstrumentType.STOCK,
            instrumentLotSize = spotInst?.lotSize
        )
        val spotCamarilla = PivotLevelsCalculator.computeCamarilla(spotCandles, spotSeg)
        val spotOte = if (ctrl.showOteFib) {
            OteFibonacciAnalyzer.findMostRecent(spotCandles, maxLookbackBars = 36)
        } else null
        val spotRange26 = if (ctrl.showRange26) {
            Range26Calculator.computeLatest(spotCandles, lookbackBars = 24)
        } else null
        val spotLtp = spotCandles.lastOrNull()?.close
            ?: spotInst?.ltp?.toDouble()?.takeIf { it > 0.0 }
            ?: 0.0
        val pivotWarning = computePivotRoomWarning(
            spotPrice = spotLtp,
            camarilla = spotCamarilla,
            optionType = ctrl.optionType
        )

        val watchlistOptions = mkt.instruments.values
            .filter { inst ->
                inst.type == InstrumentType.OPTIONS &&
                    (inst.symbol.contains(ctrl.spotSymbol, ignoreCase = true) || mkt.positions.any { it.symbol.equals(inst.symbol, ignoreCase = true) })
            }
            .sortedBy { it.symbol }
            .take(10)

        val customOptInst = ctrl.customOptionSymbol?.let { customSym ->
            mkt.instruments[customSym.uppercase(Locale.US)]
        }

        val ceLeg = pickLeg(
            snapshot = mkt.chain,
            optionType = OptionType.CE,
            offset = ctrl.strikeOffset,
            instruments = mkt.instruments
        )
        val peLeg = pickLeg(
            snapshot = mkt.chain,
            optionType = OptionType.PE,
            offset = ctrl.strikeOffset,
            instruments = mkt.instruments
        )
        val pickedLeg = if (customOptInst != null) {
            OptionLegQuote(
                symbol = customOptInst.symbol,
                tradingSymbol = customOptInst.symbol,
                exchange = if (customOptInst.segment == MarketSegment.BSE) "BFO" else "NFO",
                symbolToken = customOptInst.symbol,
                exchangeTypeCode = if (customOptInst.segment == MarketSegment.BSE) 4 else 2,
                segment = customOptInst.segment,
                lotSize = customOptInst.lotSize,
                tickSize = customOptInst.tickSize,
                strikePrice = customOptInst.strikePrice ?: BigDecimal.ZERO,
                optionType = customOptInst.optionType ?: ctrl.optionType,
                expiryLabel = customOptInst.expiryLabel.orEmpty(),
                ltp = customOptInst.ltp,
                netChange = customOptInst.change,
                changePercent = customOptInst.changePercent,
                openInterest = 0L,
                oiChange = 0L,
                volume = customOptInst.volume,
                greeks = com.example.domain.engine.OptionGreeks(
                    ivPercent = 16.0,
                    delta = if (customOptInst.optionType == OptionType.PE) -0.5 else 0.5,
                    gamma = 0.0,
                    thetaPerDay = 0.0,
                    vega = 0.0
                )
            )
        } else if (ctrl.optionType == OptionType.CE) ceLeg else peLeg

        val legInstrument = customOptInst ?: pickedLeg?.let { leg ->
            mkt.instruments[leg.tradingSymbol.uppercase(Locale.US)] ?: Instrument(
                symbol = leg.tradingSymbol,
                displayName = "${ctrl.spotSymbol} ${leg.strikePrice.stripTrailingZeros().toPlainString()} ${leg.optionType.name}",
                segment = leg.segment,
                type = InstrumentType.OPTIONS,
                ltp = leg.ltp,
                previousClose = maxOf(leg.ltp.subtract(leg.netChange), BigDecimal("0.05")),
                dayHigh = leg.ltp,
                dayLow = leg.ltp,
                volume = leg.volume,
                lotSize = leg.lotSize,
                tickSize = leg.tickSize
            )
        }
        val optionSymbol = pickedLeg?.tradingSymbol ?: "${ctrl.spotSymbol}_OPT"
        val liveOptionCandles = buildLiveCandles(
            raw = mkt.optionRaw,
            symbol = optionSymbol,
            tf = ctrl.timeframe,
            instrument = legInstrument
        )
        val optionCandles = if (isReplay && ctrl.optionReplay.isActive && ctrl.optionReplay.replayedCandles.isNotEmpty()) {
            ctrl.optionReplay.replayedCandles
        } else {
            liveOptionCandles
        }
        val optionVwap = TechnicalIndicators.vwap(optionCandles)
        val optionTtc = if (pickedLeg != null) {
            TrendikaterrTtcEngine.evaluate(
                symbol = pickedLeg.tradingSymbol,
                candles = optionCandles,
                segment = pickedLeg.segment,
                instrumentType = InstrumentType.OPTIONS,
                instrumentLotSize = pickedLeg.lotSize,
                spotCandles = spotCandles,
                accountEquityInr = mkt.availableMargin.toDouble()
            )
        } else null

        val openPos = pickedLeg?.let { leg ->
            mkt.positions.firstOrNull {
                it.symbol.equals(leg.tradingSymbol, ignoreCase = true) && it.quantity != 0
            }
        }
        val optLtp = optionCandles.lastOrNull()?.close
            ?: legInstrument?.ltp?.toDouble()?.takeIf { it > 0.0 }
            ?: 0.0

        val suggestedRiskLots = if (pickedLeg != null && optLtp > 0.0 && ctrl.riskPreset.slPercent != null) {
            val slPrice = optLtp * (1.0 - ctrl.riskPreset.slPercent / 100.0)
            val qty = AdvancedIndicators.positionSizeForRisk(
                capital = mkt.availableMargin.toDouble(),
                riskPercent = mkt.riskPercent,
                entry = optLtp,
                stopLoss = slPrice,
                lotSize = pickedLeg.lotSize
            )
            (qty / pickedLeg.lotSize.coerceAtLeast(1)).coerceAtLeast(1)
        } else {
            1
        }

        val tradeLines = buildOptionTradeLines(
            openPos = if (isReplay) null else openPos,
            ltp = legInstrument?.ltp,
            optLtp = optLtp,
            segment = pickedLeg?.segment ?: spotSeg,
            riskPreset = ctrl.riskPreset
        )

        val optionOte = if (ctrl.showOteFib) {
            OteFibonacciAnalyzer.findMostRecent(optionCandles, maxLookbackBars = 36)
        } else null
        val optionRange26 = if (ctrl.showRange26) {
            Range26Calculator.computeLatest(optionCandles, lookbackBars = 24)
        } else null

        DualScalpChartUiState(
            spotSymbol = ctrl.spotSymbol,
            timeframe = ctrl.timeframe,
            optionType = ctrl.optionType,
            strikeOffset = ctrl.strikeOffset,
            isDarkTheme = ctrl.isDarkTheme,
            isLoadingChain = ctrl.isLoadingChain,
            isSeededFallback = ctrl.isSeededFallback,
            spotInstrument = spotInst,
            spotCandles = spotCandles,
            spotVwap = spotVwap,
            spotTtc = spotTtc,
            spotCamarilla = spotCamarilla,
            showOteFib = ctrl.showOteFib,
            showRange26 = ctrl.showRange26,
            spotOteEvaluation = spotOte,
            spotRange26 = spotRange26,
            pivotRoomWarning = pivotWarning,
            chainSnapshot = mkt.chain,
            watchlistOptionSymbols = watchlistOptions,
            selectedCustomOptionSymbol = ctrl.customOptionSymbol,
            ceLeg = ceLeg,
            peLeg = peLeg,
            selectedLeg = pickedLeg,
            optionInstrument = legInstrument,
            optionCandles = optionCandles,
            optionVwap = optionVwap,
            optionTtc = optionTtc,
            optionOteEvaluation = optionOte,
            optionRange26 = optionRange26,
            optionTradeLines = tradeLines,
            openPosition = openPos,
            lots = ctrl.lots,
            suggestedRiskLots = suggestedRiskLots,
            riskPreset = ctrl.riskPreset,
            availableMargin = mkt.availableMargin,
            guardrailStatus = mkt.guardrail,
            isSubmittingOrder = ctrl.isSubmitting,
            fitSignal = ctrl.fitSignal,
            isReplayActive = isReplay,
            isReplayPlaying = ctrl.spotReplay.isPlaying,
            replaySpeed = ctrl.replaySpeed,
            spotReplayState = ctrl.spotReplay,
            optionReplayState = ctrl.optionReplay,
            spotPriceAlerts = mkt.allAlerts.filter { it.symbol.equals(ctrl.spotSymbol, ignoreCase = true) },
            optionPriceAlerts = mkt.allAlerts.filter { it.symbol.equals(optionSymbol, ignoreCase = true) },
            triggeredAlertBanner = mkt.triggeredBanner,
            recentlyCrossedAlertIds = mkt.recentlyCrossedIds,
            hasNotificationPermission = priceAlertRepository.hasSystemNotificationPermission()
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DualScalpChartUiState(spotSymbol = initialSpot)
    )

    init {
        priceAlertRepository.startMonitoring()
        viewModelScope.launch {
            priceAlertRepository.triggeredEvents.collect { event ->
                val activeSpot = _spotSymbol.value
                val activeOption = uiState.value.selectedLeg?.tradingSymbol
                val matchesPane = event.alert.symbol.equals(activeSpot, ignoreCase = true) ||
                    (!activeOption.isNullOrBlank() && event.alert.symbol.equals(activeOption, ignoreCase = true))
                if (matchesPane) {
                    _triggeredAlertBanner.value = event
                    _recentlyCrossedAlertIds.update { it + event.alert.id }
                    alertBannerDismissJob?.cancel()
                    alertBannerDismissJob = viewModelScope.launch {
                        delay(10_000L)
                        if (_triggeredAlertBanner.value?.alert?.id == event.alert.id) {
                            _triggeredAlertBanner.value = null
                        }
                        delay(6_000L)
                        _recentlyCrossedAlertIds.update { it - event.alert.id }
                    }
                }
            }
        }
        refreshAll()
    }

    fun createPriceAlert(
        instrument: Instrument,
        targetPrice: BigDecimal,
        condition: PriceAlertCondition,
        note: String
    ) {
        viewModelScope.launch {
            priceAlertRepository.startMonitoring()
            val res = priceAlertRepository.createAlert(
                instrument = instrument,
                targetPrice = targetPrice,
                condition = condition,
                note = note
            )
            res.fold(
                onSuccess = { _messages.emit("Alert set for ${instrument.symbol} @ ${RiskMath.formatPrice(targetPrice, instrument.segment)}") },
                onFailure = { err -> _messages.emit(err.message ?: "Unable to create price alert") }
            )
        }
    }

    fun deletePriceAlert(alertId: String) {
        viewModelScope.launch {
            priceAlertRepository.deleteAlert(alertId)
            _recentlyCrossedAlertIds.update { it - alertId }
            if (_triggeredAlertBanner.value?.alert?.id == alertId) {
                _triggeredAlertBanner.value = null
            }
        }
    }

    fun rearmPriceAlert(alert: PriceAlert) {
        viewModelScope.launch {
            val cur = uiState.value
            val ltp = when {
                alert.symbol.equals(cur.spotSymbol, ignoreCase = true) -> cur.spotInstrument?.ltp
                alert.symbol.equals(cur.selectedLeg?.tradingSymbol, ignoreCase = true) ->
                    cur.optionInstrument?.ltp ?: cur.selectedLeg?.ltp
                else -> null
            } ?: alert.targetPrice
            priceAlertRepository.rearmAlert(alert, ltp)
            _recentlyCrossedAlertIds.update { it - alert.id }
            if (_triggeredAlertBanner.value?.alert?.id == alert.id) {
                _triggeredAlertBanner.value = null
            }
        }
    }

    fun clearTriggeredAlertBanner() {
        _triggeredAlertBanner.value = null
    }

    fun selectSpotSymbol(symbol: String) {
        val norm = resolveNormalizedSpot(symbol)
        if (_spotSymbol.value == norm) return
        replayJumpToLive()
        _customOptionSymbol.value = null
        _triggeredAlertBanner.value = null
        _recentlyCrossedAlertIds.value = emptySet()
        _spotSymbol.value = norm
        _lots.value = 1
        refreshAll()
    }

    fun selectTimeframe(tf: Timeframe) {
        if (_timeframe.value == tf) return
        replayJumpToLive()
        _timeframe.value = tf
        loadCandlesForSpotAndLeg()
    }

    fun selectOptionType(type: OptionType) {
        _customOptionSymbol.value = null
        if (_optionType.value == type) return
        _optionType.value = type
        loadOptionHistoryOnly()
    }

    fun selectStrikeOffset(offset: StrikeOffsetPreset) {
        _customOptionSymbol.value = null
        if (_strikeOffset.value == offset) return
        _strikeOffset.value = offset
        loadOptionHistoryOnly()
    }

    fun selectCustomWatchlistOption(symbol: String?) {
        val clean = symbol?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotBlank() }
        if (_customOptionSymbol.value == clean) return
        _customOptionSymbol.value = clean
        if (clean != null) {
            uiState.value.watchlistOptionSymbols
                .firstOrNull { it.symbol.equals(clean, ignoreCase = true) }
                ?.optionType
                ?.let { _optionType.value = it }
        }
        loadOptionHistoryOnly()
    }

    fun incrementLots() {
        _lots.update { (it + 1).coerceAtMost(50) }
    }

    fun decrementLots() {
        _lots.update { (it - 1).coerceAtLeast(1) }
    }

    fun applyRiskSizedLots() {
        val suggested = uiState.value.suggestedRiskLots.coerceIn(1, 50)
        _lots.value = suggested
    }

    fun selectRiskPreset(preset: ScalpSlTargetPreset) {
        _riskPreset.value = preset
    }

    fun toggleOteFib() {
        _showOteFib.update { !it }
    }

    fun toggleRange26() {
        _showRange26.update { !it }
    }

    fun toggleReplayMode() {
        if (uiState.value.isReplayActive) {
            replayJumpToLive()
            return
        }
        val cur = uiState.value
        val spotStarted = BarReplayEngine.start(cur.spotCandles, dataSourceLabel = "Dual Replay")
        val optStarted = BarReplayEngine.start(cur.optionCandles, dataSourceLabel = "Dual Option Replay")
        if (!spotStarted.isActive || !optStarted.isActive) {
            _messages.tryEmit("Need more historical bars to start Dual Replay.")
            return
        }
        val syncedIdx = minOf(spotStarted.currentIndex, optStarted.currentIndex).coerceAtLeast(15)
            .coerceAtMost(minOf(spotStarted.allCandles.lastIndex, optStarted.allCandles.lastIndex))
        _spotReplay.value = spotStarted.copy(currentIndex = syncedIdx)
        _optionReplay.value = optStarted.copy(currentIndex = syncedIdx)
        _fitSignal.update { it + 1 }
    }

    fun replayTogglePlay() {
        val spot = _spotReplay.value
        if (!spot.isActive) return
        if (spot.isPlaying) {
            replayPlayJob?.cancel()
            _spotReplay.update { it.copy(isPlaying = false) }
            _optionReplay.update { it.copy(isPlaying = false) }
        } else {
            _spotReplay.update { it.copy(isPlaying = true) }
            _optionReplay.update { it.copy(isPlaying = true) }
            replayPlayJob?.cancel()
            replayPlayJob = viewModelScope.launch {
                while (isActive && _spotReplay.value.isActive && _spotReplay.value.isPlaying) {
                    delay(_replaySpeed.value.delayMs)
                    val sNext = BarReplayEngine.stepForward(_spotReplay.value)
                    val oNext = BarReplayEngine.stepForwardWithVirtualTrade(_optionReplay.value)
                    _spotReplay.value = sNext
                    _optionReplay.value = oNext
                    if (!sNext.canStepForward || !oNext.canStepForward) {
                        _spotReplay.update { it.copy(isPlaying = false) }
                        _optionReplay.update { it.copy(isPlaying = false) }
                        break
                    }
                }
            }
        }
    }

    fun replayStepForward() {
        if (!_spotReplay.value.isActive) return
        replayPlayJob?.cancel()
        _spotReplay.value = BarReplayEngine.stepForward(_spotReplay.value).copy(isPlaying = false)
        _optionReplay.value = BarReplayEngine.stepForwardWithVirtualTrade(_optionReplay.value).copy(isPlaying = false)
    }

    fun replayStepBack() {
        if (!_spotReplay.value.isActive) return
        replayPlayJob?.cancel()
        _spotReplay.value = BarReplayEngine.stepBackward(_spotReplay.value)
        _optionReplay.value = BarReplayEngine.stepBackward(_optionReplay.value)
    }

    fun cycleReplaySpeed() {
        val values = ReplaySpeed.entries
        val next = values[(values.indexOf(_replaySpeed.value) + 1) % values.size]
        _replaySpeed.value = next
    }

    fun replayJumpToLive() {
        replayPlayJob?.cancel()
        _spotReplay.value = BarReplayState()
        _optionReplay.value = BarReplayState()
        _fitSignal.update { it + 1 }
    }

    fun virtualReplayBuyOption() {
        val optState = _optionReplay.value
        val cur = uiState.value
        if (!optState.isActive) return
        val bar = optState.currentCandle ?: return
        val sl = cur.riskPreset.slPercent?.let { bar.close * (1.0 - it / 100.0) }
        val tp = cur.riskPreset.targetPercent?.let { bar.close * (1.0 + it / 100.0) }
        val qty = cur.lots * (cur.selectedLeg?.lotSize ?: 1).coerceAtLeast(1)
        _optionReplay.value = BarReplayEngine.openVirtualTrade(
            state = optState,
            side = OrderSide.BUY,
            quantity = qty,
            stopLoss = sl,
            targetPrice = tp
        )
    }

    fun virtualReplayCloseOption() {
        val optState = _optionReplay.value
        if (!optState.isActive) return
        _optionReplay.value = BarReplayEngine.closeVirtualTrade(optState, reason = "Manual Replay Exit")
    }

    fun virtualReplayReset() {
        _optionReplay.update { BarReplayEngine.resetVirtualTrades(it) }
    }

    fun refreshAll() {
        loadChainAndCandles()
    }

    private fun loadChainAndCandles() {
        chainJob?.cancel()
        chainJob = viewModelScope.launch {
            val spot = _spotSymbol.value
            _isLoadingChain.value = true
            val live = marketDataRepository.fetchLiveOptionChain(
                underlying = spot,
                expiry = null,
                strikeWindow = 6
            )
            live.onSuccess { snap ->
                _chainSnapshot.value = snap
                _isSeededFallback.value = false
            }.onFailure {
                val seeded = SeededOptionChainGenerator.generateChain(
                    underlying = spot,
                    requestedExpiry = null,
                    strikeCount = 32
                )
                val liveSpot = uiState.value.spotInstrument?.ltp
                _chainSnapshot.value = if (liveSpot != null && liveSpot > BigDecimal.ZERO) {
                    seeded.copy(spotPrice = liveSpot)
                } else seeded
                _isSeededFallback.value = true
            }
            _isLoadingChain.value = false
            loadCandlesForSpotAndLeg()
        }
    }

    private fun loadCandlesForSpotAndLeg() {
        historyJob?.cancel()
        historyJob = viewModelScope.launch {
            val spot = _spotSymbol.value
            val tf = _timeframe.value
            _spotRawCandles.value = signalRepository.getRecentCandles(spot, tf)
            signalRepository.loadHistory(spot, tf, force = false)
            _spotRawCandles.value = signalRepository.getRecentCandles(spot, tf)
            loadOptionCandlesInternal()
            _fitSignal.update { it + 1 }
        }
    }

    private fun loadOptionHistoryOnly() {
        viewModelScope.launch {
            loadOptionCandlesInternal()
            _fitSignal.update { it + 1 }
        }
    }

    private suspend fun loadOptionCandlesInternal() {
        val customSym = _customOptionSymbol.value
        val resolvedSym = if (!customSym.isNullOrBlank()) {
            customSym
        } else {
            val snap = _chainSnapshot.value ?: return
            pickLeg(snap, _optionType.value, _strikeOffset.value, emptyMap())?.tradingSymbol ?: return
        }
        val tf = _timeframe.value
        _optionRawCandles.value = signalRepository.getRecentCandles(resolvedSym, tf)
        signalRepository.loadHistory(resolvedSym, tf, force = false)
        _optionRawCandles.value = signalRepository.getRecentCandles(resolvedSym, tf)
    }

    fun buySelectedOption() {
        quickScalpOrder(uiState.value.optionType)
    }

    fun quickScalpOrder(optionType: OptionType) {
        val cur = uiState.value
        if (cur.isReplayActive) {
            virtualReplayBuyOption()
            return
        }
        val leg = if (!cur.selectedCustomOptionSymbol.isNullOrBlank() && cur.selectedLeg != null) {
            cur.selectedLeg
        } else {
            when (optionType) {
                OptionType.CE -> cur.ceLeg ?: pickLeg(cur.chainSnapshot, OptionType.CE, cur.strikeOffset, emptyMap())
                OptionType.PE -> cur.peLeg ?: pickLeg(cur.chainSnapshot, OptionType.PE, cur.strikeOffset, emptyMap())
            }
        }
        if (leg == null) {
            _messages.tryEmit("${optionType.name} contract unavailable — tap Refresh")
            return
        }
        if (cur.selectedCustomOptionSymbol.isNullOrBlank() && _optionType.value != optionType) {
            _optionType.value = optionType
            loadOptionHistoryOnly()
        }
        val guardrail = cur.guardrailStatus
        if (guardrail.isLocked) {
            _messages.tryEmit(guardrail.primaryReason ?: "Daily risk guardrail active")
            return
        }
        val qty = cur.lots * leg.lotSize.coerceAtLeast(1)
        val slEnabled = cur.riskPreset.slPercent != null
        val targetEnabled = cur.riskPreset.targetPercent != null
        val matchesOte = cur.spotOteEvaluation?.let { ote ->
            (optionType == OptionType.CE && ote.side == TradeSide.LONG) ||
                (optionType == OptionType.PE && ote.side == TradeSide.SHORT)
        } == true
        val strategyTag = if (matchesOte) "OTE_FIB_SCALP" else "11_EMA_SCALP"
        _isSubmitting.value = true
        viewModelScope.launch {
            marketDataRepository.addOptionLegToWatchlist(leg)
            val result = tradingRepository.placeOrder(
                OrderPlacementRequest(
                    symbol = leg.tradingSymbol,
                    side = OrderSide.BUY,
                    orderType = OrderType.MARKET,
                    productType = ProductType.INTRADAY,
                    quantity = qty,
                    slEnabled = slEnabled,
                    slMode = RiskInputMode.PERCENT,
                    slValue = cur.riskPreset.slPercent?.let { BigDecimal.valueOf(it) },
                    targetEnabled = targetEnabled,
                    targetMode = RiskInputMode.PERCENT,
                    targetValue = cur.riskPreset.targetPercent?.let { BigDecimal.valueOf(it) },
                    validityType = ValidityType.DAY,
                    strategyTag = strategyTag
                )
            )
            _isSubmitting.value = false
            result.fold(
                onSuccess = { msg -> _messages.emit(msg) },
                onFailure = { err -> _messages.emit(err.message ?: "Scalp order failed") }
            )
        }
    }

    fun exitOpenOptionPosition() {
        val pos = uiState.value.openPosition ?: return
        _isSubmitting.value = true
        viewModelScope.launch {
            val result = tradingRepository.exitPositionAtMarket(pos.id)
            _isSubmitting.value = false
            result.fold(
                onSuccess = { _messages.emit("Exited ${pos.symbol} at market") },
                onFailure = { err -> _messages.emit(err.message ?: "Exit failed") }
            )
        }
    }

    fun partialBookHalfOptionPosition() {
        val pos = uiState.value.openPosition ?: return
        val lot = pos.lotSize.coerceAtLeast(1)
        val totalLots = (pos.quantity / lot).coerceAtLeast(1)
        if (totalLots < 2 && pos.quantity <= 1) {
            _messages.tryEmit("Need at least 2 lots for partial profit booking")
            return
        }
        val closeLots = (totalLots / 2).coerceAtLeast(1)
        val closeQty = if (lot > 1) closeLots * lot else (pos.quantity / 2).coerceAtLeast(1)
        if (closeQty >= pos.quantity) {
            exitOpenOptionPosition()
            return
        }
        _isSubmitting.value = true
        viewModelScope.launch {
            val result = tradingRepository.partialClosePosition(pos.id, closeQty)
            _isSubmitting.value = false
            result.fold(
                onSuccess = { msg -> _messages.emit(msg) },
                onFailure = { err -> _messages.emit(err.message ?: "Partial booking failed") }
            )
        }
    }

    fun toggleOrRatchetTrailingSl() {
        val pos = uiState.value.openPosition ?: return
        viewModelScope.launch {
            val result = tradingRepository.enableOrRatchetTrailingSl(pos.id)
            result.fold(
                onSuccess = { msg -> _messages.emit(msg) },
                onFailure = { err -> _messages.emit(err.message ?: "Failed to update Trailing SL") }
            )
        }
    }

    private fun resolveNormalizedSpot(raw: String): String {
        val upper = raw.trim().uppercase(Locale.US)
        if (upper in SPOT_INDEX_SYMBOLS) return upper
        TrendikaterrTtcEngine.resolveSpotSymbol(upper)?.let {
            if (it in SPOT_INDEX_SYMBOLS) return it
        }
        val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(upper)?.uppercase(Locale.US)
        return if (underlying != null && underlying in SPOT_INDEX_SYMBOLS) underlying else "NIFTY"
    }

    private fun segmentForSpot(symbol: String): MarketSegment = when (symbol.uppercase(Locale.US)) {
        "SENSEX", "BANKEX", "SENSEX50" -> MarketSegment.BSE
        else -> MarketSegment.NSE
    }

    private fun pickLeg(
        snapshot: OptionChainSnapshot?,
        optionType: OptionType,
        offset: StrikeOffsetPreset,
        instruments: Map<String, Instrument>
    ): OptionLegQuote? {
        if (snapshot == null || snapshot.rows.isEmpty()) return null
        val atmIdx = snapshot.rows.indexOfFirst { it.isAtm }.takeIf { it >= 0 }
            ?: (snapshot.rows.size / 2)
        // Rows are sorted ascending by strike:
        // CE: lower strike = ITM, higher strike = OTM  -> atmIdx + offset.steps
        // PE: higher strike = ITM, lower strike = OTM  -> atmIdx - offset.steps
        val targetIdx = if (optionType == OptionType.CE) {
            (atmIdx + offset.steps).coerceIn(0, snapshot.rows.lastIndex)
        } else {
            (atmIdx - offset.steps).coerceIn(0, snapshot.rows.lastIndex)
        }
        val row = snapshot.rows[targetIdx]
        val baseLeg = if (optionType == OptionType.CE) row.call else row.put
        val fallbackLeg = baseLeg ?: snapshot.rows[atmIdx].let {
            if (optionType == OptionType.CE) it.call else it.put
        } ?: return null

        val liveInst = instruments[fallbackLeg.tradingSymbol.uppercase(Locale.US)]
        return if (liveInst != null && liveInst.ltp > BigDecimal.ZERO) {
            fallbackLeg.copy(ltp = liveInst.ltp)
        } else {
            fallbackLeg
        }
    }

    private fun buildLiveCandles(
        raw: List<Candle>,
        symbol: String,
        tf: Timeframe,
        instrument: Instrument?
    ): List<Candle> {
        val isLiveIndian = instrument?.segment == MarketSegment.NSE ||
            instrument?.segment == MarketSegment.BSE ||
            instrument?.segment == MarketSegment.MCX
        val base = if (raw.isNotEmpty() || isLiveIndian) {
            raw
        } else {
            FallbackCandleSynthesizer.synthesize(symbol, tf, instrument, count = 90)
        }
        val liveLtp = instrument?.ltp?.toDouble()?.takeIf { it.isFinite() && it > 0.0 } ?: return base
        val last = base.lastOrNull() ?: return base
        val updatedLast = last.copy(
            close = liveLtp,
            high = maxOf(last.high, liveLtp),
            low = minOf(last.low, liveLtp)
        )
        return base.dropLast(1) + updatedLast
    }

    private fun computePivotRoomWarning(
        spotPrice: Double,
        camarilla: CamarillaLevels?,
        optionType: OptionType
    ): PivotRoomWarning? {
        if (camarilla == null || spotPrice <= 0.0) return null
        val candidates = if (optionType == OptionType.CE) {
            listOf(
                "Cam PP" to camarilla.pp,
                "Cam H1" to camarilla.h1,
                "Cam H2" to camarilla.h2,
                "Cam H3" to camarilla.h3,
                "Cam H4" to camarilla.h4
            ).filter { it.second > spotPrice }
        } else {
            listOf(
                "Cam PP" to camarilla.pp,
                "Cam L1" to camarilla.l1,
                "Cam L2" to camarilla.l2,
                "Cam L3" to camarilla.l3,
                "Cam L4" to camarilla.l4
            ).filter { it.second < spotPrice }
        }
        val nearest = candidates.minByOrNull { abs(it.second - spotPrice) } ?: return null
        val dist = abs(nearest.second - spotPrice)
        val pct = (dist / spotPrice) * 100.0
        return PivotRoomWarning(
            wallLabel = nearest.first,
            wallPrice = nearest.second,
            distancePoints = dist,
            isTight = pct < 0.18
        )
    }

    private fun buildOptionTradeLines(
        openPos: Position?,
        ltp: BigDecimal?,
        optLtp: Double,
        segment: MarketSegment,
        riskPreset: ScalpSlTargetPreset
    ): List<GoChartTradeLine> {
        val lines = mutableListOf<GoChartTradeLine>()
        if (openPos != null) {
            val avg = openPos.averageEntryPrice.toDouble()
            val pnlText = ltp?.let {
                val diff = if (openPos.side == OrderSide.BUY) {
                    it.subtract(openPos.averageEntryPrice)
                } else {
                    openPos.averageEntryPrice.subtract(it)
                }
                val total = diff.multiply(BigDecimal.valueOf(openPos.quantity.toLong()))
                val sign = if (total >= BigDecimal.ZERO) "+" else ""
                " $sign${RiskMath.formatCurrency(total, segment)}"
            }.orEmpty()
            lines += GoChartTradeLine(
                price = avg,
                label = "${openPos.side.name} ${openPos.quantity}$pnlText",
                colorHex = "#22C55E",
                dashed = false,
                lineWidth = 2.0
            )
            openPos.activeSlPrice?.let { sl ->
                lines += GoChartTradeLine(sl.toDouble(), "POS SL", "#EF4444", dashed = true, lineWidth = 1.6)
            }
            openPos.activeTargetPrice?.let { tgt ->
                lines += GoChartTradeLine(tgt.toDouble(), "POS TGT", "#10B981", dashed = true, lineWidth = 1.6)
            }
            return lines
        }
        if (optLtp > 0.0) {
            riskPreset.slPercent?.let { slPct ->
                val sl = BigDecimal.valueOf(optLtp * (1.0 - slPct / 100.0))
                    .setScale(2, RoundingMode.HALF_UP)
                    .toDouble()
                lines += GoChartTradeLine(sl, "DRAFT SL", "#F97316", dashed = true, lineWidth = 1.5)
            }
            riskPreset.targetPercent?.let { tgtPct ->
                val tgt = BigDecimal.valueOf(optLtp * (1.0 + tgtPct / 100.0))
                    .setScale(2, RoundingMode.HALF_UP)
                    .toDouble()
                lines += GoChartTradeLine(tgt, "DRAFT TGT", "#14B8A6", dashed = true, lineWidth = 1.5)
            }
        }
        return lines
    }
}
