package com.example.ui.screens.detail

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.ai.AiConnectionStatus
import com.example.data.ai.AiMarketRepository
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.SegmentBadgeMode
import com.example.data.feed.live.SegmentFeedStatus
import com.example.data.iceberg.IcebergOrderStore
import com.example.data.local.CandleDao
import com.example.data.local.toDomain
import com.example.data.pattern.PatternSignalService
import com.example.data.repository.MarketDataRepository
import com.example.domain.iceberg.IcebergSliceMode
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.SignalRepository
import com.example.data.signal.SignalUiItem
import com.example.domain.analysis.ChartAnalysis
import com.example.domain.analysis.MarketAnalyzer
import com.example.domain.chart.BarReplayEngine
import com.example.domain.chart.BarReplayState
import com.example.domain.chart.ChartIndicator
import com.example.domain.chart.ChartIndicatorPreset
import com.example.domain.chart.ExoticChartTransformers
import com.example.domain.chart.ExoticChartType
import com.example.domain.pattern.PatternZone
import com.example.domain.engine.MarketClock
import com.example.domain.engine.PriceAwareExecutionPlan
import com.example.domain.engine.PriceAwareExecutionService
import com.example.domain.engine.RiskMath
import com.example.domain.model.AccountState
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderPlacementRequest
import com.example.domain.model.OrderSide
import com.example.domain.strategy.PreTradeRiskGate
import com.example.domain.strategy.RiskGuardrailEvaluator
import com.example.domain.strategy.RiskGuardrailStatus
import com.example.domain.strategy.TraderRules
import com.example.domain.model.OrderType
import com.example.domain.model.CustomSquareOffConfig
import com.example.domain.model.PaperBook
import com.example.domain.model.ProductType
import com.example.domain.model.RiskInputMode
import com.example.domain.model.TrailMode
import com.example.domain.model.TradingConfig
import com.example.domain.model.ValidityType
import com.example.domain.signal.AiSignalSecondOpinion
import com.example.domain.signal.AiUiState
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalEngine
import com.example.domain.signal.TechnicalIndicators
import com.example.domain.signal.Timeframe
import com.example.domain.signal.TradeSignal
import com.example.ui.navigation.InstrumentDetailRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.math.BigDecimal
import java.math.RoundingMode
import javax.inject.Inject

data class OrderTicketDraft(
    val side: OrderSide = OrderSide.BUY,
    val orderType: OrderType = OrderType.MARKET,
    val productType: ProductType = ProductType.INTRADAY,
    val quantityText: String = "1",
    val limitPriceText: String = "",
    val triggerPriceText: String = "",
    val slEnabled: Boolean = false,
    val slMode: RiskInputMode = RiskInputMode.PERCENT,
    val slValueText: String = "1.5",
    val tslEnabled: Boolean = false,
    val tslMode: TrailMode = TrailMode.PERCENT,
    val tslValueText: String = "0.8",
    val targetEnabled: Boolean = false,
    val targetMode: RiskInputMode = RiskInputMode.PERCENT,
    val targetValueText: String = "3.0",
    val trailingTargetEnabled: Boolean = false,
    val trailingTargetMode: TrailMode = TrailMode.PERCENT,
    val trailingTargetValueText: String = "0.8",
    val validityType: ValidityType = ValidityType.DAY,
    val gttDaysText: String = "7",
    val gtdDateMillis: Long = System.currentTimeMillis() + 86_400_000L * 3L,
    val signalTargetEntryPrice: BigDecimal? = null,
    val priceAwareGuardEnabled: Boolean = true,
    val slippageTolerancePercent: Double = PriceAwareExecutionService.DEFAULT_SLIPPAGE_TOLERANCE_PERCENT,
    val strategyTag: String? = null,
    val bookId: String = PaperBook.MAIN.id,
    val scheduledDelayMinutes: Int? = null,
    val initializedDefaults: Boolean = false
)

data class InstrumentDetailUiState(
    val instrument: Instrument? = null,
    val accountState: AccountState? = null,
    val config: TradingConfig = TradingConfig(),
    val draft: OrderTicketDraft = OrderTicketDraft(),
    val priceAwarePlan: PriceAwareExecutionPlan? = null,
    val isSubmitting: Boolean = false,
    val feedBadge: SegmentBadgeMode = SegmentBadgeMode.SIMULATED,
    val riskControlsSuspended: Boolean = false,
    val liveStatusMessage: String = "",
    val symbolSignals: List<SignalUiItem> = emptyList(),
    val prefilledFromSignal: Boolean = false,
    val aiAuditState: AiUiState<AiSignalSecondOpinion> = AiUiState.Idle,
    val aiConnectionStatus: AiConnectionStatus = AiConnectionStatus(),
    val orderFeedbackMessage: String? = null,
    val orderFeedbackIsError: Boolean = false,
    /**
     * Advisory pre-trade check from [com.example.domain.strategy.PreTradeRiskGate]
     * (ported from the trader skill packs). Null until there is enough of a ticket to judge.
     */
    val riskCheck: PreTradeRiskGate.Result? = null,
    val chartTimeframe: Timeframe = Timeframe.M5,
    val chartCandles: List<Candle> = emptyList(),
    val chartSma20: List<Double?> = emptyList(),
    val chartAnalysis: ChartAnalysis? = null,
    val activeIndicators: Set<ChartIndicator> = ChartIndicatorPreset.DEFAULT_ENABLED,
    val savedDefaultPreset: ChartIndicatorPreset = ChartIndicatorPreset.DEFAULT,
    val hasUnsavedPresetChanges: Boolean = false,
    val presetSavedFeedback: String? = null,
    val patternZones: List<PatternZone> = emptyList(),
    val exoticChartType: ExoticChartType = ExoticChartType.CANDLES,
    val barReplay: BarReplayState = BarReplayState(),
    val riskGuardrailStatus: RiskGuardrailStatus? = null,
    val customSquareOffConfig: CustomSquareOffConfig = CustomSquareOffConfig.DEFAULT
)

sealed interface DetailEvent {
    data class ShowMessage(val message: String, val isError: Boolean = false) : DetailEvent
    data class OrderPlaced(val message: String, val goToOrdersTab: Boolean) : DetailEvent
}

@HiltViewModel
class InstrumentDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketDataRepository: MarketDataRepository,
    private val tradingRepository: TradingRepository,
    private val signalRepository: SignalRepository,
    private val aiMarketRepository: AiMarketRepository,
    private val prefsRepository: TradingPreferencesRepository,
    private val patternSignalService: PatternSignalService,
    private val signalEngine: SignalEngine,
    private val candleDao: CandleDao,
    private val icebergOrderStore: IcebergOrderStore
) : ViewModel() {

    fun submitIcebergOrder(
        side: OrderSide,
        limitPrice: Double,
        totalQty: Long,
        sliceMode: IcebergSliceMode,
        disclosedQty: Long?,
        splitLegs: Int?,
        applyFreezeAutoSplit: Boolean,
        onDone: () -> Unit
    ) {
        val inst = uiState.value.instrument ?: return
        viewModelScope.launch {
            icebergOrderStore.placeIcebergOrder(
                symbol = inst.symbol,
                segment = inst.segment,
                side = side,
                limitPrice = limitPrice,
                totalQty = totalQty,
                sliceMode = sliceMode,
                disclosedQty = disclosedQty,
                splitLegCount = splitLegs,
                lotSize = inst.lotSize,
                applyFreezeAutoSplit = applyFreezeAutoSplit
            ).onSuccess { order ->
                onDone()
                _events.emit(
                    DetailEvent.OrderPlaced(
                        message = "Iceberg placed: ${order.symbol} ${order.side.name} %,d (Leg 1: %,d | Hidden: %,d)"
                            .format(order.totalQty, order.activeLegQty, order.hiddenReserveQty),
                        goToOrdersTab = true
                    )
                )
            }.onFailure { err ->
                _events.emit(DetailEvent.ShowMessage(err.message ?: "Failed to place Iceberg order", isError = true))
            }
        }
    }

    private val route = savedStateHandle.toRoute<InstrumentDetailRoute>()
    private val symbol: String = route.symbol
    private val hasSignalPrefill: Boolean = route.prefillSl != null || route.prefillTarget != null || route.prefillSide != null

    private val _draft = MutableStateFlow(OrderTicketDraft())
    private val _isSubmitting = MutableStateFlow(false)
    private val _aiAuditState = MutableStateFlow<AiUiState<AiSignalSecondOpinion>>(AiUiState.Idle)
    private val _orderFeedback = MutableStateFlow<Pair<String, Boolean>?>(null)
    private val _events = MutableSharedFlow<DetailEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<DetailEvent> = _events.asSharedFlow()

    private val _chartTimeframe = MutableStateFlow(Timeframe.M5)
    private val _chartData = MutableStateFlow(DetailChartFrame())
    private val _activeIndicators = MutableStateFlow(ChartIndicatorPreset.DEFAULT_ENABLED)
    private val _savedDefaultPreset = MutableStateFlow(ChartIndicatorPreset.DEFAULT)
    private val _presetSavedFeedback = MutableStateFlow<String?>(null)
    private val _exoticChartType = MutableStateFlow(ExoticChartType.CANDLES)
    private val _barReplay = MutableStateFlow(BarReplayState())
    private var chartRefreshJob: Job? = null
    private var replayPlaybackJob: Job? = null

    private val feedHealthFlow = combine(
        marketDataRepository.segmentStatuses,
        marketDataRepository.riskControlsSuspended,
        marketDataRepository.liveStatusMessage,
        signalRepository.observeSignalsForSymbol(symbol)
    ) { statuses, suspended, msg, sigs -> Quadruple(statuses, suspended, msg, sigs) }

    private val aiCombinedFlow = combine(
        _aiAuditState,
        aiMarketRepository.connectionStatus,
        prefsRepository.riskGuardrailConfigFlow,
        tradingRepository.journalEntries,
        prefsRepository.customSquareOffConfigFlow
    ) { audit, status, guardCfg, journalEntries, sqOff ->
        Quintuple(audit, status, guardCfg, journalEntries, sqOff)
    }

    private val chartRenderFlow = combine(
        _chartData,
        _exoticChartType,
        _barReplay
    ) { frame, exoticType, replay ->
        val baseCandles = if (replay.isActive) replay.replayedCandles else frame.candles
        val transformed = ExoticChartTransformers.transform(baseCandles, exoticType)
        val sma = if (exoticType == ExoticChartType.CANDLES && !replay.isActive) {
            frame.sma20
        } else {
            TechnicalIndicators.sma(transformed.map { it.close }, 20)
        }
        Triple(
            DetailChartFrame(
                candles = transformed,
                sma20 = sma,
                analysis = if (replay.isActive) null else frame.analysis
            ),
            exoticType,
            replay
        )
    }

    private val chartCombinedFlow = combine(
        _chartTimeframe,
        chartRenderFlow,
        _activeIndicators,
        _savedDefaultPreset,
        _presetSavedFeedback,
        patternSignalService.observeZones(symbol)
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val renderTriple = arr[1] as Triple<DetailChartFrame, ExoticChartType, BarReplayState>
        @Suppress("UNCHECKED_CAST")
        val activeIndicators = arr[2] as Set<ChartIndicator>
        @Suppress("UNCHECKED_CAST")
        val liveZones = arr[5] as List<PatternZone>
        val replay = renderTriple.third
        DetailChartUiBundle(
            timeframe = arr[0] as Timeframe,
            frame = renderTriple.first,
            activeIndicators = activeIndicators,
            savedDefaultPreset = arr[3] as ChartIndicatorPreset,
            presetSavedFeedback = arr[4] as String?,
            patternZones = if (replay.isActive) replay.advisoryZones else liveZones,
            exoticChartType = renderTriple.second,
            barReplay = replay
        )
    }

    val uiState: StateFlow<InstrumentDetailUiState> = combine(
        marketDataRepository.observeInstrument(symbol),
        tradingRepository.accountState,
        prefsRepository.configFlow,
        _draft,
        _isSubmitting,
        feedHealthFlow,
        aiCombinedFlow,
        _orderFeedback,
        chartCombinedFlow
    ) { values ->
        val inst = values[0] as Instrument?
        val account = values[1] as AccountState?
        val config = values[2] as TradingConfig
        val draft = values[3] as OrderTicketDraft
        val submitting = values[4] as Boolean
        @Suppress("UNCHECKED_CAST")
        val health = values[5] as Quadruple<Map<MarketSegment, SegmentFeedStatus>, Boolean, String, List<SignalUiItem>>
        @Suppress("UNCHECKED_CAST")
        val aiPair = values[6] as Quintuple<AiUiState<AiSignalSecondOpinion>, AiConnectionStatus, com.example.domain.strategy.RiskGuardrailConfig, List<com.example.domain.model.TradeJournalEntry>, CustomSquareOffConfig>
        @Suppress("UNCHECKED_CAST")
        val feedback = values[7] as Pair<String, Boolean>?
        val chartBundle = values[8] as DetailChartUiBundle

        if (inst != null && !draft.initializedDefaults) {
            val qtyDefault = inst.lotSize.coerceAtLeast(1).toString()
            val preSide = route.prefillSide?.let { runCatching { OrderSide.valueOf(it) }.getOrNull() } ?: draft.side
            val preProduct = route.prefillProduct?.let { runCatching { ProductType.valueOf(it) }.getOrNull() }
                ?.takeIf { it != ProductType.CARRY_FORWARD || inst.supportsCarryForward }
                ?: draft.productType
            val preValidity = route.prefillValidity?.let { runCatching { ValidityType.valueOf(it) }.getOrNull() }
                ?: draft.validityType
            val preSl = route.prefillSl
            val preTarget = route.prefillTarget
            val preEntryDecimal = route.prefillEntry?.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
            val defaultOrderType = if (hasSignalPrefill) OrderType.BRACKET else draft.orderType
            val preLimit = when {
                route.prefillEntry != null -> route.prefillEntry
                defaultOrderType == OrderType.MARKET || defaultOrderType == OrderType.BRACKET -> ""
                else -> inst.ltp.toPlainString()
            }
            val preTrigger = route.prefillEntry ?: inst.ltp.toPlainString()

            _draft.update {
                it.copy(
                    side = preSide,
                    orderType = defaultOrderType,
                    productType = preProduct,
                    validityType = preValidity,
                    quantityText = route.prefillQuantity
                        ?.toIntOrNull()
                        ?.takeIf { qty -> qty > 0 }
                        ?.toString()
                        ?: qtyDefault,
                    limitPriceText = preLimit,
                    triggerPriceText = preTrigger,
                    slEnabled = preSl != null || it.slEnabled,
                    slMode = if (preSl != null) RiskInputMode.PRICE else it.slMode,
                    slValueText = preSl ?: it.slValueText,
                    targetEnabled = preTarget != null || it.targetEnabled,
                    targetMode = if (preTarget != null) RiskInputMode.PRICE else it.targetMode,
                    targetValueText = preTarget ?: it.targetValueText,
                    signalTargetEntryPrice = preEntryDecimal,
                    priceAwareGuardEnabled = preEntryDecimal != null || it.priceAwareGuardEnabled,
                    strategyTag = route.prefillStrategyTag?.trim()?.trimStart('#')?.takeIf { t -> t.isNotEmpty() } ?: it.strategyTag,
                    initializedDefaults = true
                )
            }
        }
        val livePlan = inst?.let { liveInst ->
            val targetEntry = draft.signalTargetEntryPrice
                ?: draft.limitPriceText.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO && draft.orderType in setOf(OrderType.LIMIT, OrderType.BRACKET) }
            val qty = (draft.quantityText.toIntOrNull() ?: liveInst.lotSize).coerceAtLeast(1)
            PriceAwareExecutionService.evaluate(
                instrument = liveInst,
                side = draft.side,
                quantity = qty,
                requestedOrderType = draft.orderType,
                targetEntryPrice = targetEntry,
                userLimitPrice = draft.limitPriceText.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO },
                userTriggerPrice = draft.triggerPriceText.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO },
                slippageTolerancePercent = draft.slippageTolerancePercent,
                priceAwareGuardEnabled = draft.priceAwareGuardEnabled && draft.signalTargetEntryPrice != null
            )
        }
        val segStatus = inst?.let { health.first[it.segment] }
        val segBadge = segStatus?.badge ?: SegmentBadgeMode.SIMULATED
        val statusMsg = segStatus?.detail?.takeIf { segBadge == SegmentBadgeMode.SUSPENDED } ?: health.third
        val riskCheck = if (inst != null && account != null) {
            buildRiskCheck(inst, draft, account)
        } else {
            null
        }
        val guardrailStatus = if (inst != null && account != null) {
            RiskGuardrailEvaluator.evaluate(
                config = aiPair.third,
                accountState = account,
                journalEntries = aiPair.fourth,
                isUsdBook = inst.segment.isUsdDenominated
            )
        } else null
        InstrumentDetailUiState(
            instrument = inst,
            accountState = account,
            config = config,
            draft = draft,
            priceAwarePlan = livePlan,
            isSubmitting = submitting,
            feedBadge = segBadge,
            riskControlsSuspended = health.second && segBadge == SegmentBadgeMode.SUSPENDED,
            liveStatusMessage = statusMsg,
            symbolSignals = health.fourth,
            prefilledFromSignal = hasSignalPrefill || draft.signalTargetEntryPrice != null,
            aiAuditState = aiPair.first,
            aiConnectionStatus = aiPair.second,
            orderFeedbackMessage = feedback?.first,
            orderFeedbackIsError = feedback?.second ?: false,
            riskCheck = riskCheck,
            chartTimeframe = chartBundle.timeframe,
            chartCandles = chartBundle.frame.candles,
            chartSma20 = chartBundle.frame.sma20,
            chartAnalysis = chartBundle.frame.analysis,
            activeIndicators = chartBundle.activeIndicators,
            savedDefaultPreset = chartBundle.savedDefaultPreset,
            hasUnsavedPresetChanges = chartBundle.activeIndicators != chartBundle.savedDefaultPreset.enabled,
            presetSavedFeedback = chartBundle.presetSavedFeedback,
            patternZones = chartBundle.patternZones,
            exoticChartType = chartBundle.exoticChartType,
            barReplay = chartBundle.barReplay,
            riskGuardrailStatus = guardrailStatus,
            customSquareOffConfig = aiPair.fifth
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = InstrumentDetailUiState()
    )

    init {
        viewModelScope.launch {
            val activeBook = prefsRepository.activePaperBookFlow.first()
            _draft.update { if (it.bookId == PaperBook.MAIN.id) it.copy(bookId = activeBook.id) else it }
        }
        viewModelScope.launch {
            val existing = marketDataRepository.observeInstrument(symbol).first()
            if (existing == null) {
                val segment = com.example.domain.scan.ScanUniverse.defaultSegment(symbol)
                val fallbackPrice = route.prefillEntry?.toDoubleOrNull()?.takeIf { it > 0.0 }
                marketDataRepository.ensureInstrumentAvailable(
                    symbol = symbol,
                    preferredSegment = segment,
                    fallbackPrice = fallbackPrice
                )
            }
        }
        viewModelScope.launch {
            val initialPreset = prefsRepository.chartIndicatorPresetFlow.first()
            _savedDefaultPreset.value = initialPreset
            _activeIndicators.value = initialPreset.enabled
            prefsRepository.chartIndicatorPresetFlow.collect { saved ->
                _savedDefaultPreset.value = saved
            }
        }
        startChartRefreshLoop(loadHistoryFirst = true)
    }

    fun setChartTimeframe(tf: Timeframe) {
        val segment = uiState.value.instrument?.segment
        if (!tf.isSupportedFor(segment)) {
            _events.tryEmit(DetailEvent.ShowMessage("${tf.label} requires tick feed (available for Crypto only)", isError = true))
            return
        }
        if (_chartTimeframe.value == tf) return
        _chartTimeframe.value = tf
        if (_barReplay.value.isActive) {
            enterBarReplay(dateMillis = _barReplay.value.selectedDateMillis)
        } else {
            startChartRefreshLoop(loadHistoryFirst = true)
        }
    }

    fun setExoticChartType(type: ExoticChartType) {
        _exoticChartType.value = type
    }

    fun toggleBarReplay() {
        if (_barReplay.value.isActive) {
            exitBarReplay()
        } else {
            enterBarReplay(dateMillis = null)
        }
    }

    /**
     * Enters advisory-only Bar Replay mode for the active timeframe.
     * Loads historical candles from the feed adapter cache when available, falling back to
     * the local Room [CandleDao] cache. Never feeds replayed ticks into `ExecutionEngine`.
     */
    fun enterBarReplay(dateMillis: Long? = null) {
        replayPlaybackJob?.cancel()
        val tf = _chartTimeframe.value
        viewModelScope.launch {
            runCatching { signalRepository.loadHistory(symbol, tf, force = false) }
            val feedCandles = signalRepository.getRecentCandles(symbol, tf)
            val (candles, sourceLabel) = if (feedCandles.isNotEmpty()) {
                feedCandles to "Historical exchange feed"
            } else {
                val roomCandles = withContext(Dispatchers.IO) {
                    candleDao.getRecent(symbol, tf, limit = 500).reversed().map { it.toDomain() }
                }
                roomCandles to "Room local candle cache"
            }
            if (candles.isEmpty()) {
                _events.tryEmit(
                    DetailEvent.ShowMessage("No historical candles available yet for Bar Replay (${tf.label})", isError = true)
                )
                return@launch
            }
            val started = BarReplayEngine.start(
                candles = candles,
                selectedDateMillis = dateMillis,
                dataSourceLabel = sourceLabel
            )
            _barReplay.value = started
            evaluateReplayAdvisory(started, tf)
        }
    }

    fun setReplayDate(dateMillis: Long) {
        replayPlaybackJob?.cancel()
        val current = _barReplay.value
        if (!current.isActive) {
            enterBarReplay(dateMillis = dateMillis)
            return
        }
        val idx = BarReplayEngine.indexForDate(current.allCandles, dateMillis)
        val updated = current.copy(
            currentIndex = idx,
            isPlaying = false,
            selectedDateMillis = dateMillis
        )
        _barReplay.value = updated
        viewModelScope.launch { evaluateReplayAdvisory(updated, _chartTimeframe.value) }
    }

    fun exitBarReplay() {
        replayPlaybackJob?.cancel()
        _barReplay.value = BarReplayState()
        startChartRefreshLoop(loadHistoryFirst = false)
    }

    fun stepReplayForward() {
        replayPlaybackJob?.cancel()
        val next = BarReplayEngine.stepForward(_barReplay.value).copy(isPlaying = false)
        _barReplay.value = next
        viewModelScope.launch { evaluateReplayAdvisory(next, _chartTimeframe.value) }
    }

    fun stepReplayBackward() {
        replayPlaybackJob?.cancel()
        val prev = BarReplayEngine.stepBackward(_barReplay.value)
        _barReplay.value = prev
        viewModelScope.launch { evaluateReplayAdvisory(prev, _chartTimeframe.value) }
    }

    fun toggleReplayPlayPause() {
        val current = _barReplay.value
        if (!current.isActive) return
        if (current.isPlaying) {
            replayPlaybackJob?.cancel()
            _barReplay.value = current.copy(isPlaying = false)
            return
        }
        if (!current.canStepForward) return
        _barReplay.value = current.copy(isPlaying = true)
        replayPlaybackJob?.cancel()
        replayPlaybackJob = viewModelScope.launch {
            while (isActive && _barReplay.value.isPlaying && _barReplay.value.canStepForward) {
                delay(_barReplay.value.speedMs)
                val next = BarReplayEngine.stepForward(_barReplay.value)
                _barReplay.value = next
                evaluateReplayAdvisory(next, _chartTimeframe.value)
                if (!next.canStepForward) break
            }
            _barReplay.update { it.copy(isPlaying = false) }
        }
    }

    fun cycleReplaySpeed() {
        _barReplay.update { st ->
            val nextSpeed = when (st.speedMs) {
                BarReplayState.SLOW_SPEED_MS -> BarReplayState.DEFAULT_SPEED_MS
                BarReplayState.DEFAULT_SPEED_MS -> BarReplayState.FAST_SPEED_MS
                else -> BarReplayState.SLOW_SPEED_MS
            }
            st.copy(speedMs = nextSpeed)
        }
    }

    private suspend fun evaluateReplayAdvisory(state: BarReplayState, tf: Timeframe) {
        if (!state.isActive) return
        val inst = uiState.value.instrument ?: signalRepository.getInstrumentSnapshot(symbol)
        val segment = inst?.segment ?: MarketSegment.NSE
        val type = inst?.type ?: InstrumentType.STOCK
        val outcome = withContext(Dispatchers.Default) {
            BarReplayEngine.evaluateAdvisory(
                symbol = symbol,
                segment = segment,
                instrumentType = type,
                timeframe = tf,
                replayedCandles = state.replayedCandles,
                signalEngine = signalEngine
            )
        }
        _barReplay.update { cur ->
            if (cur.isActive && cur.currentIndex == state.currentIndex) {
                cur.copy(
                    advisorySignals = outcome.signals,
                    advisoryPatterns = outcome.patternSignals,
                    advisoryZones = outcome.patternZones
                )
            } else {
                cur
            }
        }
    }

    fun toggleChartIndicator(indicator: ChartIndicator) {
        _presetSavedFeedback.value = null
        _activeIndicators.update { current ->
            if (indicator in current) current - indicator else current + indicator
        }
    }

    fun saveChartIndicatorsAsDefault() {
        val toSave = ChartIndicatorPreset(enabled = _activeIndicators.value)
        viewModelScope.launch {
            prefsRepository.updateChartIndicatorPreset(toSave)
            _savedDefaultPreset.value = toSave
            _presetSavedFeedback.value = "Default preset saved (${toSave.enabled.size} indicators)."
        }
    }

    fun resetChartIndicatorsToDefault() {
        val defaultPreset = ChartIndicatorPreset.DEFAULT
        _activeIndicators.value = defaultPreset.enabled
        viewModelScope.launch {
            prefsRepository.resetChartIndicatorPreset()
            _savedDefaultPreset.value = defaultPreset
            _presetSavedFeedback.value = "Reset to default preset (AI Patterns, AI Renko ST, Volume, SMA 20)."
        }
    }

    fun dismissChartPresetFeedback() {
        _presetSavedFeedback.value = null
    }

    fun onLastPriceLabelTapped(lastPrice: Double) {
        val inst = uiState.value.instrument ?: return
        if (!lastPrice.isFinite() || lastPrice <= 0.0) return
        val rounded = RiskMath.roundToTick(BigDecimal.valueOf(lastPrice), inst.tickSize)
        _orderFeedback.value = null
        _draft.update { d ->
            val nextType = if (d.orderType == OrderType.MARKET) OrderType.LIMIT else d.orderType
            d.copy(
                orderType = nextType,
                limitPriceText = rounded.toPlainString(),
                triggerPriceText = rounded.toPlainString()
            )
        }
        _events.tryEmit(
            DetailEvent.ShowMessage(
                "Loaded chart price ${RiskMath.formatPrice(rounded, inst.segment)} into order ticket"
            )
        )
    }

    private var lastChartSignature: String? = null

    private fun startChartRefreshLoop(loadHistoryFirst: Boolean) {
        chartRefreshJob?.cancel()
        chartRefreshJob = viewModelScope.launch {
            val tf = _chartTimeframe.value
            if (loadHistoryFirst) {
                runCatching { signalRepository.loadHistory(symbol, tf, force = false) }
            }
            while (isActive) {
                val appStarted = runCatching {
                    ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                }.getOrDefault(true)
                if (appStarted) {
                    refreshChartData(tf)
                }
                delay(4_000L)
            }
        }
    }

    private suspend fun refreshChartData(tf: Timeframe) {
        val candles = signalRepository.getRecentCandles(symbol, tf)
        val segment = signalRepository.getInstrumentSnapshot(symbol)?.segment
        val last = candles.lastOrNull()
        val sig = "$symbol|${tf.name}|${segment?.name}|${candles.size}|${last?.timestamp?.toEpochMilli()}|${last?.close}|${last?.high}|${last?.low}|${last?.volume}"
        if (sig == lastChartSignature) return
        lastChartSignature = sig
        val frame = withContext(Dispatchers.Default) {
            val closes = candles.map { it.close }
            val sma20 = TechnicalIndicators.sma(closes, 20)
            val analysis = if (candles.size >= 30) {
                runCatching {
                    MarketAnalyzer.analyze(
                        candles = candles,
                        timeframe = tf,
                        segment = segment,
                        higherTimeframe = null,
                        symbol = symbol
                    )
                }.getOrNull()
            } else {
                null
            }
            DetailChartFrame(candles = candles, sma20 = sma20, analysis = analysis)
        }
        _chartData.value = frame
        if (segment != null) {
            runCatching { patternSignalService.evaluateClosedHistory(symbol, segment, tf) }
            if (tf != Timeframe.M30) {
                runCatching { patternSignalService.evaluateClosedHistory(symbol, segment, Timeframe.M30) }
            }
        }
    }

    fun switchAiModel(modelName: String) {
        aiMarketRepository.switchActiveModel(modelName)
    }

    /**
     * Run the ported pre-trade gate over the ticket as it currently stands.
     *
     * Advisory only - it reports which of the trader's own rules the order would break,
     * it does not stop the order. The engine's budget-based limits are scaled to the paper
     * account so they mean something without the trader configuring anything first.
     */
    private fun buildRiskCheck(
        inst: Instrument,
        d: OrderTicketDraft,
        account: AccountState
    ): PreTradeRiskGate.Result? {
        val quantity = d.quantityText.toIntOrNull() ?: return null
        if (quantity <= 0) return null
        val entry = resolveEntry(inst, d)
        if (entry <= BigDecimal.ZERO) return null

        val isCrypto = inst.segment.isUsdDenominated
        val capital = if (isCrypto) account.cryptoVirtualCapital else account.virtualCapital
        val cash = if (isCrypto) account.cryptoAvailableMargin else account.availableMargin
        if (capital <= BigDecimal.ZERO) return null

        // Percentage limits come from the rule-book; the rupee ones scale off the paper
        // capital so a Rs 10,00,000 account is not judged against a Rs 1,00,000 default.
        val rules = TraderRules(
            budget = capital,
            maxOrderInr = capital.multiply(BigDecimal("0.5")),
            minOrderInr = BigDecimal.ZERO,
            maxLossPerTradeInr = capital.multiply(BigDecimal("0.01")),
            maxDailyLossInr = capital.multiply(BigDecimal("0.03")),
            maxTradesPerDay = Int.MAX_VALUE,
            maxOrdersPerDay = Int.MAX_VALUE,
            requireStop = false,
            allowShort = true,
            noEntriesBefore = LocalTime.MIDNIGHT,
            noEntriesAfter = LocalTime.of(23, 59)
        )

        return PreTradeRiskGate.check(
            order = PreTradeRiskGate.ProposedOrder(
                symbol = inst.symbol,
                isBuy = d.side == OrderSide.BUY,
                quantity = quantity,
                entry = entry,
                stop = resolveStopPrice(entry, d),
                target = resolveTargetPrice(entry, d),
                isEntry = true
            ),
            rules = rules,
            account = PreTradeRiskGate.AccountSnapshot(cash = cash, equity = capital),
            livePrice = inst.ltp,
            currencySymbol = if (isCrypto) "$" else "Rs"
        )
    }

    /** The ticket's entry price: live LTP for Market, trigger price for SL-M/TGT-M, limit price otherwise. */
    private fun resolveEntry(inst: Instrument, d: OrderTicketDraft): BigDecimal = when (d.orderType) {
        OrderType.MARKET -> inst.ltp
        OrderType.SL_M, OrderType.TGT_M ->
            d.triggerPriceText.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: inst.ltp
        else ->
            d.limitPriceText.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: inst.ltp
    }

    /** The ticket's stop in absolute price terms, or null when no stop is attached. */
    private fun resolveStopPrice(entry: BigDecimal, d: OrderTicketDraft): BigDecimal? {
        if (!d.slEnabled) return null
        val raw = d.slValueText.toBigDecimalOrNull() ?: return null
        if (raw <= BigDecimal.ZERO) return null
        if (d.slMode == RiskInputMode.PRICE) return raw
        val factor = raw.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP)
        return if (d.side == OrderSide.BUY) {
            entry.multiply(BigDecimal.ONE.subtract(factor))
        } else {
            entry.multiply(BigDecimal.ONE.add(factor))
        }
    }

    /** The ticket's target in absolute price terms, or null when no target is attached. */
    private fun resolveTargetPrice(entry: BigDecimal, d: OrderTicketDraft): BigDecimal? {
        if (!d.targetEnabled) return null
        val raw = d.targetValueText.toBigDecimalOrNull() ?: return null
        if (raw <= BigDecimal.ZERO) return null
        if (d.targetMode == RiskInputMode.PRICE) return raw
        val factor = raw.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP)
        return if (d.side == OrderSide.BUY) {
            entry.multiply(BigDecimal.ONE.add(factor))
        } else {
            entry.multiply(BigDecimal.ONE.subtract(factor))
        }
    }

    fun runAiSetupAudit() {
        val current = uiState.value
        val inst = current.instrument ?: return
        val d = current.draft
        val entry = resolveEntry(inst, d)
        val sl = resolveStopPrice(entry, d)
        val target = resolveTargetPrice(entry, d)

        viewModelScope.launch {
            _aiAuditState.value = AiUiState.Loading
            val candles = signalRepository.getRecentCandles(inst.symbol, Timeframe.M5)
            val result = aiMarketRepository.analyzeInstrumentSetup(
                instrument = inst,
                side = d.side,
                productType = d.productType,
                entryPrice = entry,
                slPrice = sl,
                targetPrice = target,
                activeSignals = current.symbolSignals.map { it.signal },
                recentCandles = candles
            )
            _aiAuditState.value = result.fold(
                onSuccess = { AiUiState.Success(it) },
                onFailure = { AiUiState.Error(it.message ?: "AI setup audit failed.") }
            )
        }
    }

    fun applySignalToTicket(signal: TradeSignal, useTarget2: Boolean = false) {
        val inst = uiState.value.instrument
        val side = if (signal.direction == SignalDirection.LONG) OrderSide.BUY else OrderSide.SELL
        val rawProduct = if (signal.strategy.prefersCarryForward) ProductType.CARRY_FORWARD else ProductType.INTRADAY
        val product = if (rawProduct == ProductType.CARRY_FORWARD && inst?.supportsCarryForward == false) {
            ProductType.INTRADAY
        } else {
            rawProduct
        }
        val validity = if (product == ProductType.CARRY_FORWARD) ValidityType.GTT else ValidityType.DAY
        val target = if (useTarget2) signal.target2 else signal.target1
        _orderFeedback.value = null
        _draft.update { d ->
            d.copy(
                side = side,
                orderType = OrderType.BRACKET,
                productType = product,
                validityType = validity,
                limitPriceText = signal.entryPrice.toPlainString(),
                triggerPriceText = signal.entryPrice.toPlainString(),
                signalTargetEntryPrice = signal.entryPrice,
                priceAwareGuardEnabled = true,
                slEnabled = true,
                slMode = RiskInputMode.PRICE,
                slValueText = signal.stopLoss.toPlainString(),
                targetEnabled = true,
                targetMode = RiskInputMode.PRICE,
                targetValueText = target.toPlainString(),
                strategyTag = signal.strategy.shortLabel
            )
        }
        _events.tryEmit(DetailEvent.ShowMessage("Applied ${signal.strategy.shortLabel} signal @ Entry ${RiskMath.formatPrice(signal.entryPrice, signal.segment)} — Price-Aware Guard active"))
    }

    fun togglePriceAwareGuard(enabled: Boolean) {
        _orderFeedback.value = null
        _draft.update { it.copy(priceAwareGuardEnabled = enabled) }
    }

    fun updateSlippageTolerance(percent: Double) {
        _orderFeedback.value = null
        _draft.update { it.copy(slippageTolerancePercent = percent.coerceIn(0.10, 2.50)) }
    }

    fun clearSignalTargetEntry() {
        _orderFeedback.value = null
        _draft.update { it.copy(signalTargetEntryPrice = null, priceAwareGuardEnabled = false) }
    }

    fun setSide(side: OrderSide) {
        _orderFeedback.value = null
        _draft.update { it.copy(side = side) }
    }

    fun setOrderType(type: OrderType) {
        _orderFeedback.value = null
        val ltpText = uiState.value.instrument?.ltp?.takeIf { it > BigDecimal.ZERO }?.toPlainString().orEmpty()
        _draft.update { d ->
            val enableBracketLegs = type == OrderType.BRACKET
            val nextLimit = when (type) {
                OrderType.BRACKET -> d.signalTargetEntryPrice?.toPlainString() ?: ""
                OrderType.LIMIT, OrderType.SL_L, OrderType.TGT_L -> d.limitPriceText.ifBlank { d.signalTargetEntryPrice?.toPlainString() ?: ltpText }
                else -> d.limitPriceText
            }
            val nextTrigger = when (type) {
                OrderType.SL_M, OrderType.SL_L, OrderType.TGT_M, OrderType.TGT_L -> d.triggerPriceText.ifBlank { d.signalTargetEntryPrice?.toPlainString() ?: ltpText }
                else -> d.triggerPriceText
            }
            d.copy(
                orderType = type,
                limitPriceText = nextLimit,
                triggerPriceText = nextTrigger,
                slEnabled = if (enableBracketLegs) true else d.slEnabled,
                targetEnabled = if (enableBracketLegs) true else d.targetEnabled
            )
        }
    }

    fun setProductType(productType: ProductType) {
        _orderFeedback.value = null
        _draft.update { d ->
            val nextValidity = if (productType == ProductType.CARRY_FORWARD && d.validityType == ValidityType.DAY) {
                ValidityType.GTT
            } else {
                d.validityType
            }
            d.copy(productType = productType, validityType = nextValidity)
        }
    }

    fun stepQuantity(deltaLots: Int) {
        _orderFeedback.value = null
        val lot = uiState.value.instrument?.lotSize ?: 1
        val current = _draft.value.quantityText.toIntOrNull() ?: lot
        val next = (current + deltaLots * lot).coerceAtLeast(lot)
        _draft.update { it.copy(quantityText = next.toString()) }
    }

    fun updateQuantity(text: String) {
        _orderFeedback.value = null
        _draft.update { it.copy(quantityText = text.filter { ch -> ch.isDigit() }) }
    }

    fun updateLimitPrice(text: String) {
        _orderFeedback.value = null
        _draft.update { it.copy(limitPriceText = sanitizeDecimal(text)) }
    }

    fun updateTriggerPrice(text: String) {
        _orderFeedback.value = null
        _draft.update { it.copy(triggerPriceText = sanitizeDecimal(text)) }
    }

    fun setLots(lots: Int) {
        val lotSize = (uiState.value.instrument?.lotSize ?: 1).coerceAtLeast(1)
        val qty = (lots.coerceIn(1, 500) * lotSize).toString()
        _orderFeedback.value = null
        _draft.update { it.copy(quantityText = qty) }
    }

    fun applyQuickRiskPreset(slPercent: Double?, targetPercent: Double?) {
        _orderFeedback.value = null
        _draft.update { d ->
            if (slPercent == null || targetPercent == null) {
                d.copy(
                    slEnabled = false,
                    targetEnabled = false,
                    tslEnabled = false,
                    trailingTargetEnabled = false
                )
            } else {
                d.copy(
                    slEnabled = true,
                    slMode = RiskInputMode.PERCENT,
                    slValueText = slPercent.toString(),
                    targetEnabled = true,
                    targetMode = RiskInputMode.PERCENT,
                    targetValueText = targetPercent.toString()
                )
            }
        }
    }

    fun selectLimitPriceFromDepth(price: BigDecimal, tappedBookSide: OrderSide) {
        val inst = uiState.value.instrument ?: return
        val rounded = RiskMath.roundToTick(price, inst.tickSize)
        _orderFeedback.value = null
        _draft.update { d ->
            val nextType = if (d.orderType == OrderType.MARKET) OrderType.LIMIT else d.orderType
            d.copy(
                orderType = nextType,
                limitPriceText = rounded.toPlainString()
            )
        }
        val sideTag = if (tappedBookSide == OrderSide.BUY) "Bid" else "Ask"
        _events.tryEmit(
            DetailEvent.ShowMessage(
                "Limit price set to ${RiskMath.formatPrice(rounded, inst.segment)} from $sideTag depth"
            )
        )
    }

    fun toggleSl(enabled: Boolean) {
        val ltp = uiState.value.instrument?.ltp
        _draft.update { d ->
            val defaultVal = if (d.slMode == RiskInputMode.PRICE && ltp != null) {
                val factor = if (d.side == OrderSide.BUY) BigDecimal("0.985") else BigDecimal("1.015")
                ltp.multiply(factor).setScale(2, RoundingMode.HALF_UP).toPlainString()
            } else {
                d.slValueText.ifBlank { "1.5" }
            }
            d.copy(
                slEnabled = enabled,
                slValueText = defaultVal,
                tslEnabled = if (!enabled) false else d.tslEnabled
            )
        }
    }

    fun setSlMode(mode: RiskInputMode) {
        val ltp = uiState.value.instrument?.ltp
        _draft.update { d ->
            val nextVal = when (mode) {
                RiskInputMode.PERCENT -> "1.5"
                RiskInputMode.PRICE -> if (ltp != null) {
                    val factor = if (d.side == OrderSide.BUY) BigDecimal("0.985") else BigDecimal("1.015")
                    ltp.multiply(factor).setScale(2, RoundingMode.HALF_UP).toPlainString()
                } else ""
            }
            d.copy(slMode = mode, slValueText = nextVal)
        }
    }

    fun updateSlValue(text: String) = _draft.update { it.copy(slValueText = sanitizeDecimal(text)) }
    fun toggleTsl(enabled: Boolean) = _draft.update { it.copy(tslEnabled = enabled) }
    fun setTslMode(mode: TrailMode) = _draft.update {
        it.copy(tslMode = mode, tslValueText = if (mode == TrailMode.PERCENT) "0.8" else "5.0")
    }
    fun updateTslValue(text: String) = _draft.update { it.copy(tslValueText = sanitizeDecimal(text)) }

    fun toggleTarget(enabled: Boolean) {
        val ltp = uiState.value.instrument?.ltp
        _draft.update { d ->
            val defaultVal = if (d.targetMode == RiskInputMode.PRICE && ltp != null) {
                val factor = if (d.side == OrderSide.BUY) BigDecimal("1.03") else BigDecimal("0.97")
                ltp.multiply(factor).setScale(2, RoundingMode.HALF_UP).toPlainString()
            } else {
                d.targetValueText.ifBlank { "3.0" }
            }
            d.copy(
                targetEnabled = enabled,
                targetValueText = defaultVal,
                trailingTargetEnabled = if (!enabled) false else d.trailingTargetEnabled
            )
        }
    }

    fun setTargetMode(mode: RiskInputMode) {
        val ltp = uiState.value.instrument?.ltp
        _draft.update { d ->
            val nextVal = when (mode) {
                RiskInputMode.PERCENT -> "3.0"
                RiskInputMode.PRICE -> if (ltp != null) {
                    val factor = if (d.side == OrderSide.BUY) BigDecimal("1.03") else BigDecimal("0.97")
                    ltp.multiply(factor).setScale(2, RoundingMode.HALF_UP).toPlainString()
                } else ""
            }
            d.copy(targetMode = mode, targetValueText = nextVal)
        }
    }

    fun updateTargetValue(text: String) = _draft.update { it.copy(targetValueText = sanitizeDecimal(text)) }
    fun toggleTrailingTarget(enabled: Boolean) = _draft.update { it.copy(trailingTargetEnabled = enabled) }
    fun setTrailingTargetMode(mode: TrailMode) = _draft.update {
        it.copy(trailingTargetMode = mode, trailingTargetValueText = if (mode == TrailMode.PERCENT) "0.8" else "5.0")
    }
    fun updateTrailingTargetValue(text: String) = _draft.update { it.copy(trailingTargetValueText = sanitizeDecimal(text)) }

    fun setValidityType(type: ValidityType) = _draft.update { it.copy(validityType = type) }
    fun updateGttDays(text: String) = _draft.update { it.copy(gttDaysText = text.filter { ch -> ch.isDigit() }) }
    fun updateGtdDateMillis(millis: Long) = _draft.update { it.copy(gtdDateMillis = millis) }
    fun setOrderBook(book: PaperBook) {
        _orderFeedback.value = null
        _draft.update { it.copy(bookId = book.id) }
        viewModelScope.launch { prefsRepository.updateActivePaperBook(book) }
    }
    fun setScheduledDelayMinutes(minutes: Int?) {
        _orderFeedback.value = null
        _draft.update { it.copy(scheduledDelayMinutes = minutes) }
    }

    fun nudgePrice(percentDelta: BigDecimal) {
        val targetSymbol = uiState.value.instrument?.symbol ?: symbol
        viewModelScope.launch {
            marketDataRepository.nudgePrice(targetSymbol, percentDelta)
        }
    }

    fun reconnectFeed() {
        viewModelScope.launch {
            marketDataRepository.reconnectActiveFeed()
        }
    }

    fun switchToSimulatedFeed() {
        viewModelScope.launch {
            marketDataRepository.setActiveFeed(FeedType.SIMULATED)
        }
    }

    private fun rejectInput(message: String) {
        _orderFeedback.value = message to true
        _events.tryEmit(DetailEvent.ShowMessage(message, isError = true))
    }

    fun placeOrder() {
        val inst = uiState.value.instrument
        if (inst == null) {
            rejectInput("Instrument data is still loading. Please try again.")
            return
        }
        if (inst.ltp <= BigDecimal.ZERO) {
            rejectInput("Waiting for valid quote (LTP) before placing paper order.")
            return
        }
        val d = _draft.value
        val qty = d.quantityText.toIntOrNull()
        if (qty == null || qty <= 0) {
            rejectInput("Enter a valid quantity")
            return
        }

        val needsLimit = d.orderType in setOf(OrderType.LIMIT, OrderType.SL_L, OrderType.TGT_L)
        val needsTrigger = d.orderType in setOf(OrderType.SL_M, OrderType.SL_L, OrderType.TGT_M, OrderType.TGT_L)

        val limitPrice = d.limitPriceText.toBigDecimalOrNull()
        val triggerPrice = d.triggerPriceText.toBigDecimalOrNull()

        if (needsLimit && (limitPrice == null || limitPrice <= BigDecimal.ZERO)) {
            rejectInput("Enter a valid limit price")
            return
        }
        if (needsTrigger && (triggerPrice == null || triggerPrice <= BigDecimal.ZERO)) {
            rejectInput("Enter a valid trigger price")
            return
        }

        val slVal = if (d.slEnabled) d.slValueText.toBigDecimalOrNull() else null
        if (d.slEnabled && (slVal == null || slVal <= BigDecimal.ZERO)) {
            rejectInput("Enter a valid Stop Loss value")
            return
        }

        val targetVal = if (d.targetEnabled) d.targetValueText.toBigDecimalOrNull() else null
        if (d.targetEnabled && (targetVal == null || targetVal <= BigDecimal.ZERO)) {
            rejectInput("Enter a valid Target value")
            return
        }

        val tslVal = if (d.slEnabled && d.tslEnabled) d.tslValueText.toBigDecimalOrNull() else null
        if (d.slEnabled && d.tslEnabled && (tslVal == null || tslVal <= BigDecimal.ZERO)) {
            rejectInput("Enter a valid Trailing SL amount")
            return
        }

        val ttVal = if (d.targetEnabled && d.trailingTargetEnabled) d.trailingTargetValueText.toBigDecimalOrNull() else null
        if (d.targetEnabled && d.trailingTargetEnabled && (ttVal == null || ttVal <= BigDecimal.ZERO)) {
            rejectInput("Enter a valid Trailing Target amount")
            return
        }

        val gttDays = (d.gttDaysText.toIntOrNull() ?: 7).coerceIn(1, 365)

        val bracketLimit = when (d.orderType) {
            OrderType.BRACKET -> d.limitPriceText.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
            OrderType.MARKET -> null
            else -> limitPrice
        }
        val effectiveTriggerPrice = if (needsTrigger) triggerPrice else null

        val usePriceAwareGuard = d.priceAwareGuardEnabled && d.signalTargetEntryPrice != null
        val previewPlan = if (usePriceAwareGuard) {
            PriceAwareExecutionService.evaluate(
                instrument = inst,
                side = d.side,
                quantity = qty,
                requestedOrderType = d.orderType,
                targetEntryPrice = d.signalTargetEntryPrice,
                userLimitPrice = bracketLimit,
                userTriggerPrice = effectiveTriggerPrice,
                slippageTolerancePercent = d.slippageTolerancePercent,
                priceAwareGuardEnabled = true
            )
        } else null

        val finalOrderType = previewPlan?.effectiveOrderType ?: d.orderType
        val finalLimit = previewPlan?.effectiveLimitPrice ?: bracketLimit
        val scheduledAtMillis = d.scheduledDelayMinutes?.takeIf { it > 0 }?.let { mins ->
            System.currentTimeMillis() + mins * 60_000L
        }
        val isImmediateFill = (scheduledAtMillis == null) &&
            (finalOrderType == OrderType.MARKET || (finalOrderType == OrderType.BRACKET && finalLimit == null))

        viewModelScope.launch {
            _orderFeedback.value = null
            _isSubmitting.value = true
            try {
                val result = tradingRepository.placeOrder(
                    OrderPlacementRequest(
                        symbol = inst.symbol,
                        side = d.side,
                        orderType = d.orderType,
                        productType = d.productType,
                        quantity = qty,
                        limitPrice = bracketLimit,
                        triggerPrice = effectiveTriggerPrice,
                        slEnabled = d.slEnabled,
                        slMode = d.slMode,
                        slValue = slVal,
                        targetEnabled = d.targetEnabled,
                        targetMode = d.targetMode,
                        targetValue = targetVal,
                        tslEnabled = d.tslEnabled,
                        tslMode = d.tslMode,
                        tslValue = tslVal,
                        trailingTargetEnabled = d.trailingTargetEnabled,
                        trailingTargetMode = d.trailingTargetMode,
                        trailingTargetValue = ttVal,
                        validityType = d.validityType,
                        gttDays = gttDays,
                        gtdDateMillis = d.gtdDateMillis,
                        targetEntryPrice = d.signalTargetEntryPrice,
                        slippageTolerancePercent = d.slippageTolerancePercent,
                        priceAwareGuardEnabled = usePriceAwareGuard,
                        strategyTag = d.strategyTag,
                        bookId = d.bookId,
                        scheduledActivationMillis = scheduledAtMillis
                    )
                )
                result.onSuccess { msg ->
                    _orderFeedback.value = msg to false
                    _events.emit(DetailEvent.OrderPlaced(message = msg, goToOrdersTab = !isImmediateFill))
                }.onFailure { err ->
                    val errMsg = err.message?.takeIf { it.isNotBlank() } ?: "Order rejected"
                    _orderFeedback.value = errMsg to true
                    _events.emit(DetailEvent.ShowMessage(errMsg, isError = true))
                }
            } catch (t: Throwable) {
                val errMsg = t.message?.takeIf { it.isNotBlank() } ?: "Order failed (${t.javaClass.simpleName})"
                _orderFeedback.value = errMsg to true
                _events.emit(DetailEvent.ShowMessage(errMsg, isError = true))
            } finally {
                _isSubmitting.value = false
            }
        }
    }

    private fun sanitizeDecimal(input: String): String {
        val filtered = input.filter { it.isDigit() || it == '.' }
        val firstDot = filtered.indexOf('.')
        return if (firstDot == -1) filtered else {
            filtered.substring(0, firstDot + 1) + filtered.substring(firstDot + 1).replace(".", "")
        }
    }

    private data class DetailChartFrame(
        val candles: List<Candle> = emptyList(),
        val sma20: List<Double?> = emptyList(),
        val analysis: ChartAnalysis? = null
    )

    private data class DetailChartUiBundle(
        val timeframe: Timeframe,
        val frame: DetailChartFrame,
        val activeIndicators: Set<ChartIndicator>,
        val savedDefaultPreset: ChartIndicatorPreset,
        val presetSavedFeedback: String?,
        val patternZones: List<PatternZone> = emptyList(),
        val exoticChartType: ExoticChartType = ExoticChartType.CANDLES,
        val barReplay: BarReplayState = BarReplayState()
    )

    private data class Quadruple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D
    )

    private data class Quintuple<A, B, C, D, E>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E
    )
}
