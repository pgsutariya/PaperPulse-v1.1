package com.example.ui.screens.optionchain

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.data.signal.SignalRepository
import com.example.domain.analysis.MultiAssetVwapBandsEngine
import com.example.domain.analysis.VwapOptionChainConfluenceMapper
import com.example.domain.analysis.VwapWallVerdict
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Timeframe
import com.example.domain.strategy.RiskGuardrailConfig
import com.example.domain.strategy.RiskGuardrailStatus
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.engine.OptionLegQuote
import com.example.domain.engine.TokenLiveTick
import com.example.domain.model.OptionType
import com.example.domain.model.OrderPlacementRequest
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderType
import com.example.domain.model.PaperBook
import com.example.domain.model.ProductType
import com.example.domain.model.RiskInputMode
import com.example.domain.options.AdvancedOptionsAnalyticsEngine
import com.example.domain.options.AdvancedOptionsAnalyticsSnapshot
import com.example.domain.options.BasketAndScalperCalculator
import com.example.domain.options.BasketMarginSummary
import com.example.domain.options.BasketOrderLeg
import com.example.domain.options.ExpiredBacktestConfig
import com.example.domain.options.ExpiredBacktestReport
import com.example.domain.options.ExpiredOptionsBacktester
import com.example.domain.options.HistoricalExpiryPreset
import com.example.domain.options.IndexLotSize
import com.example.domain.options.IntradayOptionMinutePoint
import com.example.domain.options.IntradayOptionRecorder
import com.example.domain.options.OptionLegInstrumentType
import com.example.domain.options.OptionStrategyPreset
import com.example.domain.options.OptionsAnalyticsCalculator
import com.example.domain.options.OptionsPayoffCalculator
import com.example.domain.options.PcrPoint
import com.example.domain.options.PortfolioGreeksCalculator
import com.example.domain.options.PortfolioGreeksSummary
import com.example.domain.options.ScalperRiskGuardrails
import com.example.domain.options.ScalperTradeEvaluation
import com.example.domain.options.SeededOptionChainGenerator
import com.example.domain.options.StraddlePoint
import com.example.domain.options.StrategyLeg
import com.example.domain.options.StrategyPayoffAnalysis
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.navigation.OptionChainRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import javax.inject.Inject

/** Display density modes for the Phase 5.1 Option Chain strike ladder. */
enum class OptionChainViewMode(val label: String) {
    ALL("All Columns"),
    OI_LTP("OI • Vol • LTP"),
    GREEKS("IV & Greeks")
}

/** Top-level tabs within the Options & Strategy hub. */
enum class OptionsHubTab(val label: String) {
    CHAIN("Chain"),
    BUILDER("Strategy Builder"),
    ANALYTICS("Analytics"),
    BASKET("Basket"),
    SCALPER_PRO("Scalper Pro"),
    STRADDLE_PCR("Straddle & PCR"),
    EXPIRED_BACKTEST("Backtest"),
    QUANT_LAB("GEX • What-If")
}

/** Immutable UI state for Options Chain, Strategy Builder, Advanced Analytics, Basket, Scalper Pro, Straddle/PCR, and Backtest stub. */
data class OptionChainUiState(
    val activeTab: OptionsHubTab = OptionsHubTab.CHAIN,
    val selectedUnderlying: String = "NIFTY",
    val selectedExpiry: String? = null,
    val strikeCount: Int = 32,
    val viewMode: OptionChainViewMode = OptionChainViewMode.ALL,
    val isLiveAutoRefresh: Boolean = true,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isSeededFallback: Boolean = false,
    val isIntradaySeriesSeeded: Boolean = true,
    val errorMessage: String? = null,
    val snapshot: OptionChainSnapshot? = null,
    val openingToken: String? = null,
    val liveTickCount: Int = 0,
    // Phase 5.2 Strategy Builder
    val strategyLegs: List<StrategyLeg> = emptyList(),
    val payoffAnalysis: StrategyPayoffAnalysis = StrategyPayoffAnalysis.EMPTY,
    val strategyGreeks: PortfolioGreeksSummary = PortfolioGreeksSummary(),
    val selectedStrategyBook: PaperBook = PaperBook.SCALPING,
    val isExecutingStrategy: Boolean = false,
    // Phase 5.3 Straddle & Intraday PCR (per expiry)
    val straddleSeriesByExpiry: Map<String, List<StraddlePoint>> = emptyMap(),
    val pcrSeriesByExpiry: Map<String, List<PcrPoint>> = emptyMap(),
    // Phase 2 local 1-min session recorder (Multi-Strike OI & Straddle/Strangle + VWAP)
    val recordedMinutesByExpiry: Map<String, List<IntradayOptionMinutePoint>> = emptyMap(),
    // Phase 5.4 Expired Options Backtest stub
    val historicalExpiries: List<HistoricalExpiryPreset> = emptyList(),
    val selectedHistoricalExpiry: HistoricalExpiryPreset? = null,
    val backtestPreset: OptionStrategyPreset = OptionStrategyPreset.SHORT_STRADDLE,
    val backtestLegs: List<StrategyLeg> = emptyList(),
    val backtestPayoffAnalysis: StrategyPayoffAnalysis = StrategyPayoffAnalysis.EMPTY,
    val backtestRealizedPnl: BigDecimal = BigDecimal.ZERO,
    val backtestConfig: ExpiredBacktestConfig = ExpiredBacktestConfig(),
    val backtestReport: ExpiredBacktestReport? = null,
    // Advanced Options Analytics (IV Skew, Probability Cone, Multistrike OI)
    val advancedAnalytics: AdvancedOptionsAnalyticsSnapshot = AdvancedOptionsAnalyticsSnapshot.EMPTY,
    // Basket Orders
    val basketLegs: List<BasketOrderLeg> = emptyList(),
    val basketSummary: BasketMarginSummary = BasketMarginSummary.EMPTY,
    val isSubmittingBasket: Boolean = false,
    // Scalper Pro Risk Management
    val scalperGuardrails: ScalperRiskGuardrails = ScalperRiskGuardrails(),
    val dailyGuardrailConfig: RiskGuardrailConfig = RiskGuardrailConfig.DEFAULT,
    val dailyGuardrailStatus: RiskGuardrailStatus = RiskGuardrailStatus(),
    // VWAP ±2 SD OI/GEX wall strike highlight
    val vwapWallStrike: Double? = null,
    val vwapWallVerdict: VwapWallVerdict? = null,
    val vwapWallScore: Int? = null
) {
    /** Active expiry's ATM Straddle intraday series for Phase 5.3. */
    val activeStraddleSeries: List<StraddlePoint>
        get() {
            val exp = snapshot?.expiry ?: selectedExpiry ?: return emptyList()
            return straddleSeriesByExpiry[exp].orEmpty()
        }

    /** Active expiry's Intraday PCR series for Phase 5.3. */
    val activePcrSeries: List<PcrPoint>
        get() {
            val exp = snapshot?.expiry ?: selectedExpiry ?: return emptyList()
            return pcrSeriesByExpiry[exp].orEmpty()
        }

    /** Active expiry's 1-minute recorded snapshots for Multi-Strike OI & Straddle/Strangle VWAP. */
    val activeRecordedMinutes: List<IntradayOptionMinutePoint>
        get() {
            val exp = snapshot?.expiry ?: selectedExpiry ?: return emptyList()
            return recordedMinutesByExpiry[exp].orEmpty()
        }
}

/**
 * Coordinates Phase 5 Options Chain (live Angel One REST + WebSocket with honest seeded fallback),
 * Strategy Builder payoff computation, Straddle/PCR intraday series, and Expired Backtest stub.
 */
@HiltViewModel
class OptionChainViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val marketDataRepository: MarketDataRepository,
    private val tradingRepository: TradingRepository,
    private val prefsRepository: TradingPreferencesRepository,
    private val signalRepository: SignalRepository
) : ViewModel() {

    private val route = runCatching {
        savedStateHandle.toRoute<OptionChainRoute>()
    }.getOrDefault(OptionChainRoute())

    private val initialUnderlying = route.initialUnderlying.ifBlank { "NIFTY" }.uppercase()
    private val initialTab = OptionsHubTab.entries.getOrElse(route.initialTab) { OptionsHubTab.CHAIN }

    private val _uiState = MutableStateFlow(
        OptionChainUiState(
            activeTab = initialTab,
            selectedUnderlying = initialUnderlying
        )
    )
    val uiState: StateFlow<OptionChainUiState> = _uiState.asStateFlow()

    private val _openTradeEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val openTradeEvents: SharedFlow<String> = _openTradeEvents.asSharedFlow()

    private val _sendLegOrderTicketEvents = MutableSharedFlow<InstrumentDetailRoute>(extraBufferCapacity = 4)
    val sendLegOrderTicketEvents: SharedFlow<InstrumentDetailRoute> = _sendLegOrderTicketEvents.asSharedFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    // Baseline OI per contract key ("exchangeType:token") for live session ΔOI tracking
    private val baselineOiMap = HashMap<String, Long>()
    private val liveStraddleByExpiry = HashMap<String, List<StraddlePoint>>()
    private val livePcrByExpiry = HashMap<String, List<PcrPoint>>()
    private val recordedByExpiry = HashMap<String, List<IntradayOptionMinutePoint>>()
    private var pollJob: Job? = null

    init {
        refreshHistoricalBacktestForUnderlying(initialUnderlying)
        observeLiveStreamTicks()
        observeDailyGuardrails()
        observeActivePaperBook()
        startLiveLoop()
    }

    private fun observeActivePaperBook() {
        viewModelScope.launch {
            prefsRepository.activePaperBookFlow.collect { book ->
                _uiState.update { it.copy(selectedStrategyBook = book) }
            }
        }
    }

    private fun observeDailyGuardrails() {
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                prefsRepository.riskGuardrailConfigFlow,
                tradingRepository.observeRiskGuardrailStatus(isUsdBook = false)
            ) { cfg, status -> cfg to status }
                .collect { (cfg, status) ->
                    _uiState.update { it.copy(dailyGuardrailConfig = cfg, dailyGuardrailStatus = status) }
                }
        }
    }

    /** Switches between Chain, Strategy Builder, Straddle & PCR, and Backtest tabs. */
    fun selectTab(tab: OptionsHubTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    /** Switches the active underlying symbol (e.g., NIFTY, BANKNIFTY, RELIANCE). */
    fun selectUnderlying(underlying: String) {
        val clean = underlying.trim().uppercase()
        if (clean.isBlank() || clean == _uiState.value.selectedUnderlying) return
        baselineOiMap.clear()
        liveStraddleByExpiry.clear()
        livePcrByExpiry.clear()
        recordedByExpiry.clear()
        _uiState.update {
            it.copy(
                selectedUnderlying = clean,
                selectedExpiry = null,
                isLoading = true,
                isSeededFallback = false,
                errorMessage = null,
                snapshot = null,
                strategyLegs = emptyList(),
                payoffAnalysis = StrategyPayoffAnalysis.EMPTY,
                straddleSeriesByExpiry = emptyMap(),
                pcrSeriesByExpiry = emptyMap()
            )
        }
        refreshHistoricalBacktestForUnderlying(clean)
        startLiveLoop()
    }

    /** Switches the active option expiry. */
    fun selectExpiry(expiry: String) {
        if (expiry == _uiState.value.selectedExpiry) return
        baselineOiMap.clear()
        _uiState.update {
            it.copy(
                selectedExpiry = expiry,
                isLoading = true,
                errorMessage = null
            )
        }
        startLiveLoop()
    }

    /** Updates the configurable strike ladder count (`32`, `64`, or `128`). */
    fun selectStrikeCount(count: Int) {
        val valid = count.takeIf { it in OptionsAnalyticsCalculator.SUPPORTED_STRIKE_COUNTS } ?: 32
        if (valid == _uiState.value.strikeCount) return
        _uiState.update { it.copy(strikeCount = valid, isRefreshing = true) }
        startLiveLoop()
    }

    /** Changes the Chain table density mode. */
    fun setViewMode(mode: OptionChainViewMode) {
        _uiState.update { it.copy(viewMode = mode) }
    }

    /** Pauses or resumes live Angel One polling. */
    fun toggleAutoRefresh() {
        val next = !_uiState.value.isLiveAutoRefresh
        _uiState.update { it.copy(isLiveAutoRefresh = next) }
        if (next) {
            startLiveLoop()
        } else {
            pollJob?.cancel()
        }
    }

    /** Triggers an immediate refresh from Angel One (with optional scrip master reload). */
    fun manualRefresh(forceMasterReload: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
            if (forceMasterReload) {
                marketDataRepository.refreshScripMaster()
            }
            fetchSnapshotOnce()
        }
    }

    /** Opens a tapped CE/PE contract from the Chain tab inside the Order Ticket (requires user confirmation). */
    fun openLegForPaperTrade(leg: OptionLegQuote) {
        if (_uiState.value.openingToken != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(openingToken = leg.symbolToken) }
            val added = marketDataRepository.addOptionLegToWatchlist(leg)
            _uiState.update { it.copy(openingToken = null) }
            added.onSuccess { inst ->
                _openTradeEvents.emit(inst.symbol)
            }.onFailure {
                val fallbackSymbol = resolveFallbackOrderTicketSymbol(_uiState.value.selectedUnderlying)
                if (fallbackSymbol != null) {
                    _sendLegOrderTicketEvents.emit(
                        InstrumentDetailRoute(
                            symbol = fallbackSymbol,
                            prefillSide = OrderSide.BUY.name,
                            prefillEntry = leg.ltp.toPlainString(),
                            prefillQuantity = leg.lotSize.toString(),
                            prefillProduct = "INTRADAY"
                        )
                    )
                } else {
                    _snackbarEvents.emit("Connect Angel One to open ${leg.tradingSymbol} in Order Ticket")
                }
            }
        }
    }

    /** Adds a leg directly from the Option Chain strike row into the Strategy Builder. */
    fun addLegFromChain(quote: OptionLegQuote, side: OrderSide) {
        val newLeg = StrategyLeg(
            id = UUID.randomUUID().toString(),
            underlying = _uiState.value.selectedUnderlying,
            side = side,
            instrumentType = if (quote.optionType == OptionType.CE) OptionLegInstrumentType.CE else OptionLegInstrumentType.PE,
            strikePrice = quote.strikePrice,
            expiry = quote.expiryLabel,
            lots = 1,
            lotSize = quote.lotSize.coerceAtLeast(1),
            entryPrice = quote.ltp.max(BigDecimal("0.05")).setScale(2, RoundingMode.HALF_UP),
            tradingSymbol = quote.tradingSymbol
        )
        updateStrategyLegs(_uiState.value.strategyLegs + newLeg)
        _snackbarEvents.tryEmit(
            "Added ${side.name} ${quote.strikePrice.stripTrailingZeros().toPlainString()} ${quote.optionType.name} to Builder"
        )
    }

    /** Adds a user-configured leg (BUY/SELL, CE/PE/FUT, strike, expiry, lots, entry price) to the Strategy Builder. */
    fun addCustomLeg(
        side: OrderSide,
        instrumentType: OptionLegInstrumentType,
        strike: BigDecimal,
        expiry: String,
        lots: Int,
        entryPrice: BigDecimal
    ) {
        val snap = _uiState.value.snapshot
        // A bare 50 used to stand in here, which is not the current lot size of any index the app
        // trades. The chain's own rows still win; this only decides the leg size for an underlying
        // whose chain has not loaded a single row yet, and the literal is kept as the last resort
        // so a non-index underlying sizes exactly as it did before.
        val lotSize = snap?.rows?.firstOrNull()?.call?.lotSize
            ?: snap?.rows?.firstOrNull()?.put?.lotSize
            ?: IndexLotSize.forSymbolOrDefault(_uiState.value.selectedUnderlying, default = 50)
        val underlying = _uiState.value.selectedUnderlying
        val safeStrike = if (instrumentType == OptionLegInstrumentType.FUT) BigDecimal.ZERO else strike.setScale(2, RoundingMode.HALF_UP)
        val safePrice = entryPrice.max(BigDecimal("0.05")).setScale(2, RoundingMode.HALF_UP)
        val matchedTradingSymbol = snap?.rows
            ?.firstOrNull { it.strikePrice.compareTo(safeStrike) == 0 }
            ?.let { row ->
                when (instrumentType) {
                    OptionLegInstrumentType.CE -> row.call?.tradingSymbol
                    OptionLegInstrumentType.PE -> row.put?.tradingSymbol
                    OptionLegInstrumentType.FUT -> "$underlying $expiry FUT"
                }
            }
            ?: "$underlying $expiry ${safeStrike.stripTrailingZeros().toPlainString()} ${instrumentType.label}"

        val leg = StrategyLeg(
            id = UUID.randomUUID().toString(),
            underlying = underlying,
            side = side,
            instrumentType = instrumentType,
            strikePrice = safeStrike,
            expiry = expiry.ifBlank { snap?.expiry ?: "WEEKLY" },
            lots = lots.coerceAtLeast(1),
            lotSize = lotSize.coerceAtLeast(1),
            entryPrice = safePrice,
            tradingSymbol = matchedTradingSymbol
        )
        updateStrategyLegs(_uiState.value.strategyLegs + leg)
    }

    /** Removes one leg from the Strategy Builder and recomputes payoff. */
    fun removeStrategyLeg(legId: String) {
        updateStrategyLegs(_uiState.value.strategyLegs.filterNot { it.id == legId })
    }

    /** Clears all legs from the Strategy Builder. */
    fun clearStrategyLegs() {
        updateStrategyLegs(emptyList())
    }

    /** Replaces the Strategy Builder legs with a standard multi-leg preset around the current ATM strike. */
    fun applyStrategyPreset(preset: OptionStrategyPreset) {
        val snap = _uiState.value.snapshot ?: return
        val strikeStep = inferStrikeStep(snap)
        val lotSize = snap.rows.firstOrNull()?.call?.lotSize
            ?: snap.rows.firstOrNull()?.put?.lotSize
            ?: IndexLotSize.forSymbolOrDefault(snap.underlying, default = 50)
        val presetLegs = OptionsPayoffCalculator.buildPresetStrategy(
            preset = preset,
            underlying = snap.underlying,
            expiry = snap.expiry,
            atmStrike = snap.atmStrike,
            strikeStep = strikeStep,
            lotSize = lotSize
        ) { type, strike ->
            lookupChainPrice(snap, type, strike)
        }
        updateStrategyLegs(presetLegs)
    }

    /** Loads externally generated legs (e.g. from Strategy Optimizer) straight into the Builder tab. */
    fun loadLegsIntoBuilder(legs: List<StrategyLeg>, strategyName: String) {
        if (legs.isEmpty()) return
        updateStrategyLegs(legs)
        _uiState.update { it.copy(activeTab = OptionsHubTab.BUILDER) }
        _snackbarEvents.tryEmit("Loaded $strategyName (${legs.size} legs) into Strategy Builder")
    }

    /** Captures an immediate point into the local 1-min Multi-Strike OI & Straddle/Strangle recorder. */
    fun recordSnapshotNow() {
        val snap = _uiState.value.snapshot ?: return
        val exp = snap.expiry
        val updated = IntradayOptionRecorder.recordSnapshot(
            history = recordedByExpiry[exp].orEmpty(),
            snapshot = snap,
            forceNewPoint = true
        )
        recordedByExpiry[exp] = updated
        _uiState.update { state ->
            state.copy(recordedMinutesByExpiry = state.recordedMinutesByExpiry + (exp to updated))
        }
    }

    /** Clears recorded 1-min session points for the currently active expiry. */
    fun clearRecordedSession() {
        val exp = _uiState.value.snapshot?.expiry ?: _uiState.value.selectedExpiry ?: return
        recordedByExpiry.remove(exp)
        _uiState.update { state ->
            state.copy(recordedMinutesByExpiry = state.recordedMinutesByExpiry - exp)
        }
    }

    /**
     * Sends a single strategy leg to the Order Ticket screen pre-filled with side, price, and quantity.
     *
     * Never auto-executes any order — explicit user confirmation inside the Order Ticket is always required.
     */
    fun sendLegToOrderTicket(leg: StrategyLeg) {
        viewModelScope.launch {
            val snap = _uiState.value.snapshot
            val liveQuote = if (!_uiState.value.isSeededFallback && snap != null && leg.instrumentType != OptionLegInstrumentType.FUT) {
                snap.rows.firstOrNull { it.strikePrice.compareTo(leg.strikePrice) == 0 }?.let { row ->
                    if (leg.instrumentType == OptionLegInstrumentType.CE) row.call else row.put
                }
            } else {
                null
            }

            val targetSymbol = if (liveQuote != null) {
                marketDataRepository.addOptionLegToWatchlist(liveQuote).getOrNull()?.symbol
            } else {
                null
            } ?: resolveFallbackOrderTicketSymbol(leg.underlying)

            if (targetSymbol != null) {
                _sendLegOrderTicketEvents.emit(
                    InstrumentDetailRoute(
                        symbol = targetSymbol,
                        prefillSide = leg.side.name,
                        prefillEntry = leg.entryPrice.toPlainString(),
                        prefillQuantity = leg.totalQuantity.toString(),
                        prefillProduct = "INTRADAY"
                    )
                )
            } else {
                _snackbarEvents.emit("No tradable symbol found for ${leg.underlying}. Connect Angel One for live F&O contracts.")
            }
        }
    }

    fun selectStrategyBook(book: PaperBook) {
        _uiState.update { it.copy(selectedStrategyBook = book) }
    }

    /** Executes all Strategy Builder legs into the selected paper trading book after user confirmation. */
    fun executeAllStrategyLegs() {
        val current = _uiState.value
        val legs = current.strategyLegs
        if (legs.isEmpty() || current.isExecutingStrategy) return
        viewModelScope.launch {
            val guardrail = current.dailyGuardrailStatus
            if (guardrail.isLocked) {
                _snackbarEvents.emit(guardrail.primaryReason ?: "Daily Max-Loss / Cooldown lock active")
                return@launch
            }
            _uiState.update { it.copy(isExecutingStrategy = true) }
            val snap = current.snapshot
            val targetBook = current.selectedStrategyBook
            var placedCount = 0
            var firstFailure: String? = null

            for (leg in legs) {
                val matchedQuote = if (snap != null && leg.instrumentType != OptionLegInstrumentType.FUT) {
                    snap.rows.firstOrNull { it.strikePrice.compareTo(leg.strikePrice) == 0 }?.let { row ->
                        if (leg.instrumentType == OptionLegInstrumentType.CE) row.call else row.put
                    }
                } else {
                    null
                }
                val symbol = if (matchedQuote != null) {
                    marketDataRepository.addOptionLegToWatchlist(matchedQuote).getOrNull()?.symbol
                } else {
                    null
                } ?: resolveFallbackOrderTicketSymbol(leg.underlying)

                if (symbol == null) {
                    firstFailure = firstFailure ?: "No tradable symbol found for ${leg.underlying}"
                    continue
                }

                val res = tradingRepository.placeOrder(
                    OrderPlacementRequest(
                        symbol = symbol,
                        side = leg.side,
                        orderType = OrderType.MARKET,
                        productType = ProductType.INTRADAY,
                        quantity = leg.totalQuantity,
                        limitPrice = leg.entryPrice,
                        strategyTag = "MULTI_LEG_SPREAD",
                        bookId = targetBook.id
                    )
                )
                if (res.isSuccess) {
                    placedCount++
                } else {
                    firstFailure = firstFailure ?: res.exceptionOrNull()?.message
                }
            }

            _uiState.update { it.copy(isExecutingStrategy = false) }
            val msg = if (placedCount > 0) {
                "Executed $placedCount/${legs.size} spread leg(s) in ${targetBook.label}" +
                    (firstFailure?.let { " • Note: $it" } ?: "")
            } else {
                firstFailure ?: "Unable to execute spread legs"
            }
            _snackbarEvents.emit(msg)
        }
    }

    /** Selects a historical expiry for the Phase 5.4 Expired Options Backtest stub. */
    fun selectHistoricalExpiry(preset: HistoricalExpiryPreset) {
        recomputeBacktestStub(preset, _uiState.value.backtestPreset)
    }

    /** Selects the strategy preset replayed in the Expired Options Backtest engine. */
    fun selectBacktestPreset(strategyPreset: OptionStrategyPreset) {
        val exp = _uiState.value.selectedHistoricalExpiry ?: return
        recomputeBacktestStub(exp, strategyPreset)
    }

    /** Updates live backtest config (DTE, IV %, SL %, Target %, Slippage, Statutory Charges) and re-runs immediately. */
    fun updateBacktestConfig(transform: (com.example.domain.options.ExpiredBacktestConfig) -> com.example.domain.options.ExpiredBacktestConfig) {
        val next = transform(_uiState.value.backtestConfig)
        _uiState.update { it.copy(backtestConfig = next) }
        val exp = _uiState.value.selectedHistoricalExpiry ?: return
        recomputeBacktestStub(exp, _uiState.value.backtestPreset)
    }

    /** Copies all current Strategy Builder legs into the Basket Order staging list. */
    fun importStrategyLegsToBasket() {
        val converted = _uiState.value.strategyLegs.map { BasketAndScalperCalculator.fromStrategyLeg(it) }
        val summary = BasketAndScalperCalculator.summarizeBasket(converted)
        _uiState.update { it.copy(basketLegs = converted, basketSummary = summary) }
        _snackbarEvents.tryEmit("Staged ${converted.size} legs in Basket. Review & confirm to place.")
    }

    /** Removes one leg from the Basket Order staging list. */
    fun removeBasketLeg(legId: String) {
        val next = _uiState.value.basketLegs.filterNot { it.id == legId }
        _uiState.update {
            it.copy(
                basketLegs = next,
                basketSummary = BasketAndScalperCalculator.summarizeBasket(next)
            )
        }
    }

    /** Clears all legs from the Basket Order staging list. */
    fun clearBasket() {
        _uiState.update { it.copy(basketLegs = emptyList(), basketSummary = BasketMarginSummary.EMPTY) }
    }

    /**
     * Submits all staged basket legs sequentially ONLY after explicit user confirmation in the UI dialog.
     */
    fun confirmAndSubmitBasket() {
        val legs = _uiState.value.basketLegs
        if (legs.isEmpty() || _uiState.value.isSubmittingBasket) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmittingBasket = true) }
            val snap = _uiState.value.snapshot
            var placedCount = 0
            var firstFailure: String? = null

            for (leg in legs) {
                val liveQuote = if (!_uiState.value.isSeededFallback && snap != null && leg.instrumentType != OptionLegInstrumentType.FUT) {
                    snap.rows.firstOrNull { it.strikePrice.compareTo(leg.strikePrice) == 0 }?.let { row ->
                        if (leg.instrumentType == OptionLegInstrumentType.CE) row.call else row.put
                    }
                } else {
                    null
                }
                val symbol = if (liveQuote != null) {
                    marketDataRepository.addOptionLegToWatchlist(liveQuote).getOrNull()?.symbol
                } else {
                    null
                } ?: resolveFallbackOrderTicketSymbol(leg.underlying)

                if (symbol == null) {
                    firstFailure = firstFailure ?: "No tradable symbol found for ${leg.underlying}"
                    continue
                }

                val res = tradingRepository.placeOrder(
                    OrderPlacementRequest(
                        symbol = symbol,
                        side = leg.side,
                        orderType = OrderType.MARKET,
                        productType = ProductType.INTRADAY,
                        quantity = leg.totalQuantity,
                        limitPrice = leg.limitPrice
                    )
                )
                if (res.isSuccess) {
                    placedCount++
                } else {
                    firstFailure = firstFailure ?: res.exceptionOrNull()?.message
                }
            }

            _uiState.update {
                it.copy(
                    isSubmittingBasket = false,
                    basketLegs = if (placedCount == legs.size) emptyList() else it.basketLegs,
                    basketSummary = if (placedCount == legs.size) BasketMarginSummary.EMPTY else it.basketSummary
                )
            }
            val msg = if (placedCount > 0) {
                "Basket placed: $placedCount/${legs.size} paper leg(s) submitted" +
                    (firstFailure?.let { " (Note: $it)" } ?: "")
            } else {
                firstFailure ?: "Unable to submit basket legs"
            }
            _snackbarEvents.emit(msg)
        }
    }

    /** Updates Scalper Pro risk guardrails (max INR risk, SL points, target points, lots). */
    fun updateScalperGuardrails(guardrails: ScalperRiskGuardrails) {
        _uiState.update { it.copy(scalperGuardrails = guardrails) }
    }

    fun updateDailyGuardrailConfig(config: RiskGuardrailConfig) {
        viewModelScope.launch {
            prefsRepository.updateRiskGuardrailConfig(config)
        }
    }

    fun grantDailyGuardrailOverride15m() {
        viewModelScope.launch {
            prefsRepository.grantRiskGuardrailOverride(15)
            _snackbarEvents.emit("15-minute Daily Risk Guardrail override granted")
        }
    }

    fun clearDailyGuardrailOverride() {
        viewModelScope.launch {
            prefsRepository.clearRiskGuardrailOverride()
            _snackbarEvents.emit("Daily Risk Guardrail lock restored")
        }
    }

    /**
     * Places a single Scalper Pro paper order ONLY after explicit user confirmation in the dialog,
     * pre-attaching stop-loss and target levels computed by [BasketAndScalperCalculator].
     */
    fun confirmAndPlaceScalpOrder(
        quote: OptionLegQuote,
        side: OrderSide,
        evaluation: ScalperTradeEvaluation
    ) {
        viewModelScope.launch {
            val guardrail = _uiState.value.dailyGuardrailStatus
            if (guardrail.isLocked) {
                _snackbarEvents.emit(guardrail.primaryReason ?: "Daily Max-Loss / Cooldown lock active")
                return@launch
            }
            val targetSymbol = if (!_uiState.value.isSeededFallback) {
                marketDataRepository.addOptionLegToWatchlist(quote).getOrNull()?.symbol
            } else {
                null
            } ?: resolveFallbackOrderTicketSymbol(_uiState.value.selectedUnderlying)

            if (targetSymbol == null) {
                _snackbarEvents.emit("No tradable symbol found for ${quote.tradingSymbol}")
                return@launch
            }

            // When on seeded fallback without live F&O token, open the Order Ticket prefilled with SL & Target for review
            if (_uiState.value.isSeededFallback) {
                _sendLegOrderTicketEvents.emit(
                    InstrumentDetailRoute(
                        symbol = targetSymbol,
                        prefillSide = side.name,
                        prefillEntry = evaluation.entryPrice.toPlainString(),
                        prefillSl = evaluation.stopLossPrice.toPlainString(),
                        prefillTarget = evaluation.targetPrice.toPlainString(),
                        prefillQuantity = evaluation.quantity.toString(),
                        prefillProduct = ProductType.INTRADAY.name
                    )
                )
                return@launch
            }

            val result = tradingRepository.placeOrder(
                OrderPlacementRequest(
                    symbol = targetSymbol,
                    side = side,
                    orderType = OrderType.MARKET,
                    productType = ProductType.INTRADAY,
                    quantity = evaluation.quantity,
                    slEnabled = evaluation.stopLossPrice > BigDecimal.ZERO,
                    slMode = RiskInputMode.PRICE,
                    slValue = evaluation.stopLossPrice,
                    targetEnabled = evaluation.targetPrice > BigDecimal.ZERO,
                    targetMode = RiskInputMode.PRICE,
                    targetValue = evaluation.targetPrice
                )
            )
            result.fold(
                onSuccess = { msg -> _snackbarEvents.emit("Scalper Pro: $msg") },
                onFailure = { err -> _snackbarEvents.emit("Scalp rejected: ${err.message ?: "Unable to place order"}") }
            )
        }
    }

    private fun refreshHistoricalBacktestForUnderlying(underlying: String) {
        val expiries = SeededOptionChainGenerator.historicalExpiries(underlying)
        val first = expiries.firstOrNull()
        _uiState.update { it.copy(historicalExpiries = expiries, selectedHistoricalExpiry = first) }
        if (first != null) {
            recomputeBacktestStub(first, _uiState.value.backtestPreset)
        }
    }

    private fun recomputeBacktestStub(
        expiry: HistoricalExpiryPreset,
        strategyPreset: OptionStrategyPreset
    ) {
        val tYears = 5.0 / 365.0
        val iv = 0.16
        val legs = OptionsPayoffCalculator.buildPresetStrategy(
            preset = strategyPreset,
            underlying = expiry.underlying,
            expiry = expiry.expiryLabel,
            atmStrike = expiry.atmStrike,
            strikeStep = expiry.strikeStep,
            lotSize = expiry.lotSize
        ) { type, strike ->
            when (type) {
                OptionLegInstrumentType.FUT -> expiry.entrySpot
                OptionLegInstrumentType.CE -> BigDecimal.valueOf(
                    OptionGreeksCalculator.blackScholesPrice(
                        expiry.entrySpot.toDouble(),
                        strike.toDouble(),
                        tYears,
                        0.065,
                        iv,
                        true
                    ).coerceAtLeast(1.0)
                ).setScale(2, RoundingMode.HALF_UP)
                OptionLegInstrumentType.PE -> BigDecimal.valueOf(
                    OptionGreeksCalculator.blackScholesPrice(
                        expiry.entrySpot.toDouble(),
                        strike.toDouble(),
                        tYears,
                        0.065,
                        iv,
                        false
                    ).coerceAtLeast(1.0)
                ).setScale(2, RoundingMode.HALF_UP)
            }
        }
        val analysis = OptionsPayoffCalculator.analyze(legs = legs, spotPrice = expiry.entrySpot)
        val realized = OptionsPayoffCalculator.payoffAtSpot(legs = legs, spot = expiry.settlementSpot)
        val currentState = _uiState.value
        val allExpiries = currentState.historicalExpiries.ifEmpty { listOf(expiry) }
        val report = ExpiredOptionsBacktester.run(
            expiries = allExpiries,
            strategyPreset = strategyPreset,
            config = currentState.backtestConfig
        )
        _uiState.update {
            it.copy(
                selectedHistoricalExpiry = expiry,
                backtestPreset = strategyPreset,
                backtestLegs = legs,
                backtestPayoffAnalysis = analysis,
                backtestRealizedPnl = realized,
                backtestReport = report
            )
        }
    }

    private fun computeSpreadGreeks(
        legs: List<StrategyLeg>,
        snap: OptionChainSnapshot?
    ): PortfolioGreeksSummary {
        val spot = snap?.spotPrice ?: BigDecimal.ZERO
        return PortfolioGreeksCalculator.computeForStrategyLegs(
            legs = legs,
            spotPrice = spot
        ) { leg ->
            if (snap == null || leg.instrumentType == OptionLegInstrumentType.FUT) {
                null
            } else {
                val row = snap.rows.firstOrNull { it.strikePrice.compareTo(leg.strikePrice) == 0 }
                val quote = if (leg.instrumentType == OptionLegInstrumentType.CE) row?.call else row?.put
                quote?.greeks?.ivPercent
            }
        }
    }

    private fun updateStrategyLegs(legs: List<StrategyLeg>) {
        val snap = _uiState.value.snapshot
        val spot = snap?.spotPrice ?: BigDecimal.ZERO
        val analysis = OptionsPayoffCalculator.analyze(legs = legs, spotPrice = spot)
        val greeks = computeSpreadGreeks(legs, snap)
        _uiState.update {
            it.copy(
                strategyLegs = legs,
                payoffAnalysis = analysis,
                strategyGreeks = greeks
            )
        }
    }

    private fun startLiveLoop() {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            fetchSnapshotOnce()
            while (isActive && _uiState.value.isLiveAutoRefresh) {
                delay(4_000L)
                if (_uiState.value.isLiveAutoRefresh) {
                    fetchSnapshotOnce(silent = true)
                }
            }
        }
    }

    private suspend fun fetchSnapshotOnce(silent: Boolean = false) {
        val current = _uiState.value
        if (!silent) {
            _uiState.update {
                it.copy(
                    isLoading = it.snapshot == null,
                    isRefreshing = it.snapshot != null,
                    errorMessage = null
                )
            }
        }
        val strikeWindow = (current.strikeCount / 2).coerceAtLeast(8)
        val result = marketDataRepository.fetchLiveOptionChain(
            underlying = current.selectedUnderlying,
            expiry = current.selectedExpiry,
            strikeWindow = strikeWindow,
            previousOiMap = baselineOiMap.toMap()
        )
        result.onSuccess { snap ->
            snap.rows.forEach { row ->
                row.call?.let { c ->
                    if (c.openInterest > 0L && !baselineOiMap.containsKey(c.tokenKey)) {
                        baselineOiMap[c.tokenKey] = c.openInterest
                    }
                }
                row.put?.let { p ->
                    if (p.openInterest > 0L && !baselineOiMap.containsKey(p.tokenKey)) {
                        baselineOiMap[p.tokenKey] = p.openInterest
                    }
                }
            }
            recordSnapshotAnalytics(snap, isSeeded = false)
        }.onFailure { err ->
            val seeded = SeededOptionChainGenerator.generateChain(
                underlying = current.selectedUnderlying,
                requestedExpiry = current.selectedExpiry,
                strikeCount = current.strikeCount
            )
            recordSnapshotAnalytics(seeded, isSeeded = true, fallbackReason = err.message)
        }
    }

    private fun recordSnapshotAnalytics(
        snap: OptionChainSnapshot,
        isSeeded: Boolean,
        fallbackReason: String? = null
    ) {
        val exp = snap.expiry
        val straddleSeries: List<StraddlePoint>
        val pcrSeries: List<PcrPoint>
        val seriesSeeded: Boolean

        if (isSeeded) {
            straddleSeries = SeededOptionChainGenerator.generateSeededStraddleSeries(snap)
            pcrSeries = SeededOptionChainGenerator.generateSeededPcrSeries(snap)
            seriesSeeded = true
        } else {
            val straddlePt = OptionsAnalyticsCalculator.straddlePointFromSnapshot(snap)
            val pcrPt = OptionsAnalyticsCalculator.pcrPointFromSnapshot(snap)
            val nextStraddle = if (straddlePt != null) {
                OptionsAnalyticsCalculator.appendStraddlePoint(liveStraddleByExpiry[exp].orEmpty(), straddlePt)
            } else {
                liveStraddleByExpiry[exp].orEmpty()
            }
            val nextPcr = OptionsAnalyticsCalculator.appendPcrPoint(livePcrByExpiry[exp].orEmpty(), pcrPt)
            liveStraddleByExpiry[exp] = nextStraddle
            livePcrByExpiry[exp] = nextPcr

            if (nextStraddle.size >= 2 && nextPcr.size >= 2) {
                straddleSeries = nextStraddle
                pcrSeries = nextPcr
                seriesSeeded = false
            } else {
                straddleSeries = SeededOptionChainGenerator.generateSeededStraddleSeries(snap)
                pcrSeries = SeededOptionChainGenerator.generateSeededPcrSeries(snap)
                seriesSeeded = true
            }
        }

        val recordedMinutes = IntradayOptionRecorder.recordSnapshot(
            history = recordedByExpiry[exp].orEmpty(),
            snapshot = snap
        )
        recordedByExpiry[exp] = recordedMinutes

        _uiState.update { state ->
            val nextLegs = state.strategyLegs.ifEmpty {
                OptionsPayoffCalculator.buildPresetStrategy(
                    preset = OptionStrategyPreset.SHORT_STRADDLE,
                    underlying = snap.underlying,
                    expiry = snap.expiry,
                    atmStrike = snap.atmStrike,
                    strikeStep = inferStrikeStep(snap),
                    lotSize = snap.rows.firstOrNull()?.call?.lotSize
                        ?: IndexLotSize.forSymbolOrDefault(snap.underlying, default = 50)
                ) { type, strike -> lookupChainPrice(snap, type, strike) }
            }
            val payoff = OptionsPayoffCalculator.analyze(legs = nextLegs, spotPrice = snap.spotPrice)
            val greeks = computeSpreadGreeks(nextLegs, snap)
            val analytics = AdvancedOptionsAnalyticsEngine.analyzeSnapshot(snap)
            val lotSize = snap.rows.firstOrNull()?.call?.lotSize ?: state.scalperGuardrails.lotSize
            state.copy(
                selectedExpiry = snap.expiry,
                snapshot = snap,
                isLoading = false,
                isRefreshing = false,
                isSeededFallback = isSeeded,
                isIntradaySeriesSeeded = seriesSeeded,
                errorMessage = if (isSeeded) fallbackReason else null,
                strategyLegs = nextLegs,
                payoffAnalysis = payoff,
                strategyGreeks = greeks,
                advancedAnalytics = analytics,
                scalperGuardrails = state.scalperGuardrails.copy(lotSize = lotSize.coerceAtLeast(1)),
                straddleSeriesByExpiry = state.straddleSeriesByExpiry + (exp to straddleSeries),
                pcrSeriesByExpiry = state.pcrSeriesByExpiry + (exp to pcrSeries),
                recordedMinutesByExpiry = state.recordedMinutesByExpiry + (exp to recordedMinutes)
            )
        }
        refreshVwapWallHighlight(snap)
    }

    private fun refreshVwapWallHighlight(snap: OptionChainSnapshot) {
        viewModelScope.launch {
            val result = runCatching {
                val seg = when {
                    snap.exchange.equals("BSE", true) || snap.exchange.equals("BFO", true) -> MarketSegment.BSE
                    snap.exchange.equals("MCX", true) -> MarketSegment.MCX
                    else -> MarketSegment.NSE
                }
                val candles = signalRepository.getRecentCandles(snap.underlying, Timeframe.M5)
                if (candles.size < 25) return@runCatching null
                val cfg = prefsRepository.getVwapBandsPreferences().toEngineConfig()
                val vwapSnap = MultiAssetVwapBandsEngine.compute(
                    candles = candles,
                    timeframe = Timeframe.M5,
                    segment = seg,
                    symbol = snap.underlying,
                    config = cfg
                )
                VwapOptionChainConfluenceMapper.evaluateSnapshot(
                    symbol = snap.underlying,
                    segment = seg,
                    snapshot = snap,
                    vwapSnapshot = vwapSnap,
                    lastClose = candles.lastOrNull()?.close,
                    bandMult = cfg.mult2
                )
            }.getOrNull()
            _uiState.update { state ->
                if (state.snapshot?.underlying == snap.underlying) {
                    state.copy(
                        vwapWallStrike = result?.nearestWallStrike,
                        vwapWallVerdict = result?.verdict,
                        vwapWallScore = result?.score
                    )
                } else state
            }
        }
    }

    private fun observeLiveStreamTicks() {
        viewModelScope.launch {
            marketDataRepository.observeOptionTokenTicks().collect { tick ->
                applyLiveTokenTick(tick)
            }
        }
    }

    private fun applyLiveTokenTick(tick: TokenLiveTick) {
        val current = _uiState.value
        if (current.isSeededFallback) return
        val snap = current.snapshot ?: return
        var matched = false
        val spotDouble = snap.spotPrice.toDouble()
        val timeYears = OptionGreeksCalculator.parseExpiryToYears(snap.expiry, tick.timestampMillis)

        fun patchLeg(leg: OptionLegQuote?): OptionLegQuote? {
            if (leg == null || leg.tokenKey != tick.key) return leg
            matched = true
            val newLtp = tick.ltp.takeIf { it > BigDecimal.ZERO } ?: leg.ltp
            val newOi = tick.openInterest?.takeIf { it > 0L } ?: leg.openInterest
            val baseOi = baselineOiMap[leg.tokenKey] ?: newOi.also {
                if (it > 0L) baselineOiMap[leg.tokenKey] = it
            }
            val newOiDelta = if (newOi > 0L && baseOi > 0L) newOi - baseOi else leg.oiChange
            val newVol = tick.volume?.takeIf { it > 0L } ?: leg.volume
            val updatedGreeks = if (leg.greeks?.isBrokerSupplied == true && newLtp.compareTo(leg.ltp) == 0) {
                leg.greeks
            } else {
                OptionGreeksCalculator.computeGreeks(
                    spot = spotDouble,
                    strike = leg.strikePrice.toDouble(),
                    timeToExpiryYears = timeYears,
                    optionPrice = newLtp.toDouble(),
                    isCall = leg.optionType == OptionType.CE
                )
            }
            return leg.copy(
                ltp = newLtp,
                openInterest = newOi,
                oiChange = newOiDelta,
                volume = newVol,
                greeks = updatedGreeks
            )
        }

        val updatedRows = snap.rows.map { row ->
            val nextCall = patchLeg(row.call)
            val nextPut = patchLeg(row.put)
            if (nextCall !== row.call || nextPut !== row.put) {
                row.copy(call = nextCall, put = nextPut)
            } else {
                row
            }
        }

        if (!matched) return

        val totalCallOi = updatedRows.sumOf { it.call?.openInterest ?: 0L }
        val totalPutOi = updatedRows.sumOf { it.put?.openInterest ?: 0L }
        val pcr = if (totalCallOi > 0L) totalPutOi.toDouble() / totalCallOi.toDouble() else snap.pcr

        val updatedSnap = snap.copy(
            rows = updatedRows,
            totalCallOi = totalCallOi,
            totalPutOi = totalPutOi,
            pcr = pcr,
            updatedAtMillis = tick.timestampMillis
        )
        val exp = updatedSnap.expiry
        OptionsAnalyticsCalculator.straddlePointFromSnapshot(updatedSnap)?.let { pt ->
            liveStraddleByExpiry[exp] = OptionsAnalyticsCalculator.appendStraddlePoint(liveStraddleByExpiry[exp].orEmpty(), pt)
        }
        val pcrPt = OptionsAnalyticsCalculator.pcrPointFromSnapshot(updatedSnap)
        livePcrByExpiry[exp] = OptionsAnalyticsCalculator.appendPcrPoint(livePcrByExpiry[exp].orEmpty(), pcrPt)

        val liveStraddles = liveStraddleByExpiry[exp].orEmpty()
        val livePcrs = livePcrByExpiry[exp].orEmpty()
        val hasLiveHistory = liveStraddles.size >= 2 && livePcrs.size >= 2

        val recordedMinutes = IntradayOptionRecorder.recordSnapshot(
            history = recordedByExpiry[exp].orEmpty(),
            snapshot = updatedSnap
        )
        recordedByExpiry[exp] = recordedMinutes

        _uiState.update { state ->
            state.copy(
                snapshot = updatedSnap,
                liveTickCount = state.liveTickCount + 1,
                isIntradaySeriesSeeded = !hasLiveHistory,
                straddleSeriesByExpiry = if (hasLiveHistory) {
                    state.straddleSeriesByExpiry + (exp to liveStraddles)
                } else {
                    state.straddleSeriesByExpiry
                },
                pcrSeriesByExpiry = if (hasLiveHistory) {
                    state.pcrSeriesByExpiry + (exp to livePcrs)
                } else {
                    state.pcrSeriesByExpiry
                },
                recordedMinutesByExpiry = state.recordedMinutesByExpiry + (exp to recordedMinutes)
            )
        }
    }

    private suspend fun resolveFallbackOrderTicketSymbol(underlying: String): String? {
        val universe = marketDataRepository.instruments.firstOrNull().orEmpty()
        val clean = underlying.uppercase()
        return universe.firstOrNull { it.symbol.equals(clean, ignoreCase = true) }?.symbol
            ?: universe.firstOrNull { it.symbol.startsWith(clean, ignoreCase = true) }?.symbol
            ?: universe.firstOrNull { it.symbol.contains(clean, ignoreCase = true) }?.symbol
            ?: universe.firstOrNull()?.symbol
    }

    private fun inferStrikeStep(snap: OptionChainSnapshot): BigDecimal {
        val sorted = snap.rows.map { it.strikePrice }.distinct().sorted()
        if (sorted.size < 2) return BigDecimal("50")
        return sorted[1].subtract(sorted[0]).abs().takeIf { it > BigDecimal.ZERO } ?: BigDecimal("50")
    }

    private fun lookupChainPrice(
        snap: OptionChainSnapshot,
        type: OptionLegInstrumentType,
        strike: BigDecimal
    ): BigDecimal {
        if (type == OptionLegInstrumentType.FUT) return snap.spotPrice
        val row = snap.rows.minByOrNull { it.strikePrice.subtract(strike).abs() }
        val quote = if (type == OptionLegInstrumentType.CE) row?.call else row?.put
        return quote?.ltp?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal("85.00")
    }

    companion object {
        val PRESET_UNDERLYINGS = listOf(
            "NIFTY",
            "BANKNIFTY",
            "SENSEX",
            "FINNIFTY",
            "MIDCPNIFTY",
            "BANKEX",
            "NATURALGAS",
            "CRUDEOIL",
            "GOLD",
            "SILVER",
            "RELIANCE",
            "HDFCBANK",
            "INFY",
            "SBIN",
            "ICICIBANK",
            "TCS"
        )
    }
}
