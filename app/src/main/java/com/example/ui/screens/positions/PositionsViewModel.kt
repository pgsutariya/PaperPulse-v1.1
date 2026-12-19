package com.example.ui.screens.positions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiConnectionStatus
import com.example.data.ai.AiMarketRepository
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.SegmentBadgeMode
import com.example.data.feed.live.SegmentFeedStatus
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingPreferencesRepository
import com.example.data.repository.TradingRepository
import com.example.domain.engine.MarketClock
import com.example.domain.engine.RiskMath
import com.example.domain.model.AccountState
import com.example.domain.model.CapitalTransaction
import com.example.domain.model.ChallengeBookConfig
import com.example.domain.model.ChallengeBookEvaluator
import com.example.domain.model.ChallengeBookProgress
import com.example.domain.model.CustomSquareOffConfig
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.model.PaperBook
import com.example.domain.model.Position
import com.example.domain.model.TradeJournalEntry
import com.example.domain.model.TrailMode
import com.example.domain.options.PortfolioGreeksCalculator
import com.example.domain.options.PortfolioGreeksSummary
import com.example.domain.signal.AiSignalSecondOpinion
import com.example.domain.signal.AiUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import javax.inject.Inject

/**
 * Isolated draft state for editing a specific open position's SL & Target.
 * Held strictly by [positionId] outside [PositionsUiState] so 1-second live LTP ticks never
 * reset typed prices, lose focus, or close the editor modal prematurely.
 */
data class PositionRiskEditorDraft(
    val positionId: String,
    val symbol: String,
    val segment: MarketSegment,
    val side: OrderSide,
    val averageEntryPrice: BigDecimal,
    val slText: String,
    val targetText: String,
    val tslEnabled: Boolean,
    val tslMode: TrailMode,
    val tslValueText: String,
    val ttEnabled: Boolean,
    val ttMode: TrailMode,
    val ttValueText: String,
    val isSaving: Boolean = false,
    val validationError: String? = null
)

data class PositionWithLivePnl(
    val position: Position,
    val ltp: BigDecimal,
    val unrealisedPnl: BigDecimal,
    val supportsCarryForward: Boolean,
    val feedBadge: SegmentBadgeMode = SegmentBadgeMode.SIMULATED
)

data class PositionsUiState(
    val items: List<PositionWithLivePnl> = emptyList(),
    val filteredItems: List<PositionWithLivePnl> = emptyList(),
    val selectedBookFilter: PaperBook? = null,
    val countsByBook: Map<PaperBook, Int> = emptyMap(),
    val challengeProgress: ChallengeBookProgress = ChallengeBookProgress(),
    val customSquareOffConfig: CustomSquareOffConfig = CustomSquareOffConfig.DEFAULT,
    val portfolioGreeks: PortfolioGreeksSummary = PortfolioGreeksSummary(),
    val totalUnrealisedPnl: BigDecimal = BigDecimal.ZERO,
    val cryptoUnrealisedPnl: BigDecimal = BigDecimal.ZERO,
    val realisedPnl: BigDecimal = BigDecimal.ZERO,
    val cryptoRealisedPnl: BigDecimal = BigDecimal.ZERO,
    val virtualCapital: BigDecimal = BigDecimal.ZERO,
    val availableMargin: BigDecimal = BigDecimal.ZERO,
    val cryptoVirtualCapital: BigDecimal = BigDecimal.ZERO,
    val cryptoAvailableMargin: BigDecimal = BigDecimal.ZERO,
    val capitalTransactions: List<CapitalTransaction> = emptyList(),
    val riskControlsSuspended: Boolean = false,
    val suspendedBannerMessage: String = "",
    val liveStatusMessage: String = "",
    val aiRiskAuditState: AiUiState<AiSignalSecondOpinion> = AiUiState.Idle,
    val aiConnectionStatus: AiConnectionStatus = AiConnectionStatus()
)

@HiltViewModel
class PositionsViewModel @Inject constructor(
    private val tradingRepository: TradingRepository,
    private val marketDataRepository: MarketDataRepository,
    private val aiMarketRepository: AiMarketRepository,
    private val prefsRepository: TradingPreferencesRepository
) : ViewModel() {

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()
    private val _aiRiskAuditState = MutableStateFlow<AiUiState<AiSignalSecondOpinion>>(AiUiState.Idle)
    private val _riskEditorDraft = MutableStateFlow<PositionRiskEditorDraft?>(null)
    val riskEditorDraft: StateFlow<PositionRiskEditorDraft?> = _riskEditorDraft.asStateFlow()
    private val _selectedBookFilter = MutableStateFlow<PaperBook?>(null)

    private var latestAuditSnapshot = AuditSnapshot()

    private val feedHealthFlow = combine(
        marketDataRepository.segmentStatuses,
        marketDataRepository.riskControlsSuspended,
        marketDataRepository.suspendedBannerMessage,
        marketDataRepository.liveStatusMessage
    ) { statuses, suspended, bannerMsg, msg -> FeedHealthData(statuses, suspended, bannerMsg, msg) }

    private val aiFlow = combine(
        _aiRiskAuditState,
        aiMarketRepository.connectionStatus
    ) { audit, status -> audit to status }

    private val bookPrefsFlow = combine(
        _selectedBookFilter,
        tradingRepository.journalEntries,
        prefsRepository.challengeBookConfigFlow,
        prefsRepository.customSquareOffConfigFlow
    ) { bookFilter, journalEntries, challengeCfg, squareOffCfg ->
        BookAuxData(bookFilter, journalEntries, challengeCfg, squareOffCfg)
    }

    val uiState: StateFlow<PositionsUiState> = combine(
        tradingRepository.positions,
        marketDataRepository.instruments,
        tradingRepository.accountState,
        tradingRepository.capitalTransactions,
        feedHealthFlow,
        aiFlow,
        bookPrefsFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val positions = values[0] as List<Position>
        @Suppress("UNCHECKED_CAST")
        val instruments = values[1] as List<Instrument>
        val account = values[2] as AccountState
        @Suppress("UNCHECKED_CAST")
        val capitalTxns = values[3] as List<CapitalTransaction>
        val health = values[4] as FeedHealthData
        @Suppress("UNCHECKED_CAST")
        val aiPair = values[5] as Pair<AiUiState<AiSignalSecondOpinion>, AiConnectionStatus>
        val bookAux = values[6] as BookAuxData

        latestAuditSnapshot = AuditSnapshot(account, positions, instruments)
        val instMap: Map<String, Instrument> = instruments.associateBy { it.symbol }
        val segStatuses = health.statuses
        var indiaUnrealised = BigDecimal.ZERO
        var cryptoUnrealised = BigDecimal.ZERO
        val enriched = positions.map { pos ->
            val inst = instMap[pos.symbol]
            val ltp = inst?.ltp ?: pos.averageEntryPrice
            val pnl = RiskMath.calculateUnrealisedPnl(
                entryPrice = pos.averageEntryPrice,
                ltp = ltp,
                quantity = pos.quantity,
                isLong = pos.side == OrderSide.BUY
            )
            // USD books (CRYPTO + US_STOCK + FOREX) accumulate into the USD wallet, not the INR one.
            if (pos.segment.isUsdDenominated) {
                cryptoUnrealised = cryptoUnrealised.add(pnl)
            } else {
                indiaUnrealised = indiaUnrealised.add(pnl)
            }
            PositionWithLivePnl(
                position = pos,
                ltp = ltp,
                unrealisedPnl = pnl,
                supportsCarryForward = inst?.supportsCarryForward ?: true,
                feedBadge = segStatuses[pos.segment]?.badge ?: SegmentBadgeMode.SIMULATED
            )
        }

        val countsByBook = PaperBook.entries.associateWith { book ->
            enriched.count { it.position.paperBook == book }
        }
        val filtered = bookAux.bookFilter?.let { targetBook ->
            enriched.filter { it.position.paperBook == targetBook }
        } ?: enriched

        val challengeEntries = bookAux.journalEntries.filter { it.paperBook == PaperBook.CHALLENGE }
        val openChallengeInr = enriched
            .filter { it.position.paperBook == PaperBook.CHALLENGE && !it.position.segment.isUsdDenominated }
            .fold(BigDecimal.ZERO) { acc, it -> acc.add(it.unrealisedPnl) }
        val openChallengeUsd = enriched
            .filter { it.position.paperBook == PaperBook.CHALLENGE && it.position.segment.isUsdDenominated }
            .fold(BigDecimal.ZERO) { acc, it -> acc.add(it.unrealisedPnl) }
        val challengeProgress = ChallengeBookEvaluator.evaluate(
            config = bookAux.challengeConfig,
            challengeEntries = challengeEntries,
            openChallengeUnrealisedInr = openChallengeInr,
            openChallengeUnrealisedUsd = openChallengeUsd
        )

        val spotByUnderlying = instruments.associateBy { it.symbol.uppercase() }
        val portfolioGreeks = PortfolioGreeksCalculator.computeForPositions(
            positionsWithLtp = filtered.map { it.position to it.ltp },
            spotLookup = { underlying -> spotByUnderlying[underlying.uppercase()]?.ltp }
        )

        PositionsUiState(
            items = enriched,
            filteredItems = filtered,
            selectedBookFilter = bookAux.bookFilter,
            countsByBook = countsByBook,
            challengeProgress = challengeProgress,
            customSquareOffConfig = bookAux.squareOffConfig,
            portfolioGreeks = portfolioGreeks,
            totalUnrealisedPnl = indiaUnrealised,
            cryptoUnrealisedPnl = cryptoUnrealised,
            realisedPnl = account.realisedPnl,
            cryptoRealisedPnl = account.cryptoRealisedPnl,
            virtualCapital = account.virtualCapital,
            availableMargin = account.availableMargin,
            cryptoVirtualCapital = account.cryptoVirtualCapital,
            cryptoAvailableMargin = account.cryptoAvailableMargin,
            capitalTransactions = capitalTxns,
            riskControlsSuspended = health.suspended,
            suspendedBannerMessage = health.bannerMsg,
            liveStatusMessage = health.msg,
            aiRiskAuditState = aiPair.first,
            aiConnectionStatus = aiPair.second
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PositionsUiState()
    )

    fun selectBookFilter(book: PaperBook?) {
        _selectedBookFilter.value = book
    }

    fun quickUpdateInlineTsl(
        positionId: String,
        enabled: Boolean,
        slPrice: BigDecimal?,
        trailPct: BigDecimal
    ) {
        val pos = uiState.value.items.firstOrNull { it.position.id == positionId }?.position ?: return
        viewModelScope.launch {
            val res = tradingRepository.updatePositionRiskControls(
                positionId = positionId,
                newSlPrice = if (enabled) (slPrice ?: pos.activeSlPrice) else pos.activeSlPrice,
                newTargetPrice = pos.activeTargetPrice,
                isTslEnabled = enabled,
                tslMode = TrailMode.PERCENT,
                tslValue = trailPct,
                isTrailingTargetEnabled = pos.isTrailingTargetEnabled,
                trailingTargetMode = pos.trailingTargetTrailMode,
                trailingTargetValue = pos.trailingTargetTrailValue
            )
            res.onSuccess {
                _messages.emit(
                    if (enabled) "Trailing SL (${trailPct.stripTrailingZeros().toPlainString()}%) active for ${pos.symbol}"
                    else "Trailing SL paused for ${pos.symbol}"
                )
            }.onFailure { _messages.emit(it.message ?: "Failed to update TSL") }
        }
    }

    fun partialClosePosition(positionId: String, closeQuantity: Int) {
        viewModelScope.launch {
            tradingRepository.partialClosePosition(positionId, closeQuantity)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Partial exit failed") }
        }
    }

    fun switchAiModel(modelName: String) {
        aiMarketRepository.switchActiveModel(modelName)
    }

    fun runAiPortfolioRiskAudit() {
        val snap = latestAuditSnapshot
        viewModelScope.launch {
            _aiRiskAuditState.value = AiUiState.Loading
            val res = aiMarketRepository.auditOpenPositions(
                account = snap.account,
                positions = snap.positions,
                instruments = snap.instruments
            )
            _aiRiskAuditState.value = res.fold(
                onSuccess = { AiUiState.Success(it) },
                onFailure = { AiUiState.Error(it.message ?: "AI portfolio risk audit failed.") }
            )
        }
    }

    fun openRiskEditor(positionId: String) {
        val pos = uiState.value.items.firstOrNull { it.position.id == positionId }?.position ?: return
        _riskEditorDraft.value = PositionRiskEditorDraft(
            positionId = pos.id,
            symbol = pos.symbol,
            segment = pos.segment,
            side = pos.side,
            averageEntryPrice = pos.averageEntryPrice,
            slText = pos.activeSlPrice?.toPlainString() ?: "",
            targetText = pos.activeTargetPrice?.toPlainString() ?: "",
            tslEnabled = pos.isTslEnabled,
            tslMode = pos.tslTrailMode,
            tslValueText = pos.tslTrailValue.takeIf { it > BigDecimal.ZERO }?.toPlainString() ?: "0.8",
            ttEnabled = pos.isTrailingTargetEnabled,
            ttMode = pos.trailingTargetTrailMode,
            ttValueText = pos.trailingTargetTrailValue.takeIf { it > BigDecimal.ZERO }?.toPlainString() ?: "0.8"
        )
    }

    fun dismissRiskEditor() {
        if (_riskEditorDraft.value?.isSaving == true) return
        _riskEditorDraft.value = null
    }

    fun updateRiskEditorSl(text: String) {
        _riskEditorDraft.update { it?.copy(slText = sanitizeDecimal(text), validationError = null) }
    }

    fun updateRiskEditorTarget(text: String) {
        _riskEditorDraft.update { it?.copy(targetText = sanitizeDecimal(text), validationError = null) }
    }

    fun applyRiskEditorPreset(slPrice: BigDecimal? = null, targetPrice: BigDecimal? = null) {
        _riskEditorDraft.update { cur ->
            cur?.copy(
                slText = slPrice?.setScale(2, RoundingMode.HALF_UP)?.toPlainString() ?: cur.slText,
                targetText = targetPrice?.setScale(2, RoundingMode.HALF_UP)?.toPlainString() ?: cur.targetText,
                validationError = null
            )
        }
    }

    fun toggleRiskEditorTsl(enabled: Boolean) {
        _riskEditorDraft.update { it?.copy(tslEnabled = enabled, validationError = null) }
    }

    fun setRiskEditorTslMode(mode: TrailMode) {
        _riskEditorDraft.update { it?.copy(tslMode = mode, validationError = null) }
    }

    fun updateRiskEditorTslValue(text: String) {
        _riskEditorDraft.update { it?.copy(tslValueText = sanitizeDecimal(text), validationError = null) }
    }

    fun toggleRiskEditorTrailingTarget(enabled: Boolean) {
        _riskEditorDraft.update { it?.copy(ttEnabled = enabled, validationError = null) }
    }

    fun setRiskEditorTrailingTargetMode(mode: TrailMode) {
        _riskEditorDraft.update { it?.copy(ttMode = mode, validationError = null) }
    }

    fun updateRiskEditorTrailingTargetValue(text: String) {
        _riskEditorDraft.update { it?.copy(ttValueText = sanitizeDecimal(text), validationError = null) }
    }

    fun saveRiskEditor() {
        val draft = _riskEditorDraft.value ?: return
        if (draft.isSaving) return

        val isBuy = draft.side == OrderSide.BUY
        val trimmedSl = draft.slText.trim()
        val trimmedTgt = draft.targetText.trim()
        val slVal = if (trimmedSl.isEmpty()) null else trimmedSl.toBigDecimalOrNull()
        val tgtVal = if (trimmedTgt.isEmpty()) null else trimmedTgt.toBigDecimalOrNull()

        val clientErr = when {
            trimmedSl.isNotEmpty() && (slVal == null || slVal <= BigDecimal.ZERO) ->
                "Enter a valid Stop Loss price greater than 0 (or leave blank to remove)."
            trimmedTgt.isNotEmpty() && (tgtVal == null || tgtVal <= BigDecimal.ZERO) ->
                "Enter a valid Target price greater than 0 (or leave blank to remove)."
            slVal != null && tgtVal != null && isBuy && slVal >= tgtVal ->
                "For a BUY trade, Stop Loss must be lower than Target."
            slVal != null && tgtVal != null && !isBuy && slVal <= tgtVal ->
                "For a SELL trade, Stop Loss must be higher than Target."
            else -> null
        }
        if (clientErr != null) {
            _riskEditorDraft.update { it?.copy(validationError = clientErr) }
            return
        }

        val tslVal = draft.tslValueText.trim().toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal("1")
        val ttVal = draft.ttValueText.trim().toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal("1")

        _riskEditorDraft.update { it?.copy(isSaving = true, validationError = null) }
        viewModelScope.launch {
            val res = tradingRepository.updatePositionRiskControls(
                positionId = draft.positionId,
                newSlPrice = slVal,
                newTargetPrice = tgtVal,
                isTslEnabled = draft.tslEnabled,
                tslMode = draft.tslMode,
                tslValue = tslVal,
                isTrailingTargetEnabled = draft.ttEnabled,
                trailingTargetMode = draft.ttMode,
                trailingTargetValue = ttVal
            )
            res.onSuccess {
                _riskEditorDraft.value = null
                _messages.emit("Updated SL/Target for ${draft.symbol}")
            }.onFailure { err ->
                val msg = err.message ?: "Failed to update risk controls"
                _riskEditorDraft.update { it?.copy(isSaving = false, validationError = msg) }
                _messages.emit(msg)
            }
        }
    }

    fun saveInlineRiskControls(
        positionId: String,
        slPrice: BigDecimal?,
        targetPrice: BigDecimal?,
        isTslEnabled: Boolean,
        tslMode: TrailMode,
        tslValue: BigDecimal,
        isTrailingTargetEnabled: Boolean,
        trailingTargetMode: TrailMode,
        trailingTargetValue: BigDecimal
    ) {
        viewModelScope.launch {
            val res = tradingRepository.updatePositionRiskControls(
                positionId = positionId,
                newSlPrice = slPrice,
                newTargetPrice = targetPrice,
                isTslEnabled = isTslEnabled,
                tslMode = tslMode,
                tslValue = tslValue,
                isTrailingTargetEnabled = isTrailingTargetEnabled,
                trailingTargetMode = trailingTargetMode,
                trailingTargetValue = trailingTargetValue
            )
            res.onSuccess { _messages.emit("Updated OCO risk controls") }
                .onFailure { _messages.emit(it.message ?: "Failed to update risk controls") }
        }
    }

    private fun sanitizeDecimal(input: String): String {
        val filtered = input.filter { it.isDigit() || it == '.' }
        val firstDot = filtered.indexOf('.')
        return if (firstDot == -1) filtered else {
            filtered.substring(0, firstDot + 1) + filtered.substring(firstDot + 1).replace(".", "")
        }
    }

    fun averagePosition(positionId: String, additionalQuantity: Int) {
        viewModelScope.launch {
            tradingRepository.averageRunningPosition(positionId, additionalQuantity)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Averaging failed") }
        }
    }

    fun addCapital(amount: BigDecimal, note: String) {
        viewModelScope.launch {
            tradingRepository.addCapital(amount, note)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Failed to add funds") }
        }
    }

    fun reduceCapital(amount: BigDecimal, note: String) {
        viewModelScope.launch {
            tradingRepository.reduceCapital(amount, note)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Failed to reduce funds") }
        }
    }

    fun addCryptoCapital(amount: BigDecimal, note: String) {
        viewModelScope.launch {
            tradingRepository.addCryptoCapital(amount, note)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Failed to add USD funds") }
        }
    }

    fun reduceCryptoCapital(amount: BigDecimal, note: String) {
        viewModelScope.launch {
            tradingRepository.reduceCryptoCapital(amount, note)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Failed to reduce USD funds") }
        }
    }

    fun resetAccount(
        newCapital: BigDecimal,
        newCryptoCapital: BigDecimal = BigDecimal("10000.00")
    ) {
        viewModelScope.launch {
            tradingRepository.resetPaperAccount(newCapital, newCryptoCapital)
            _messages.emit(
                "Paper account reset: ${RiskMath.formatPortfolioInr(newCapital)} & ${RiskMath.formatPortfolioUsd(newCryptoCapital)}"
            )
        }
    }

    fun convertToCarryForward(positionId: String) {
        viewModelScope.launch {
            tradingRepository.convertProductToCarryForward(positionId)
                .onSuccess { _messages.emit(it) }
                .onFailure { _messages.emit(it.message ?: "Conversion failed") }
        }
    }

    fun exitPosition(positionId: String) {
        viewModelScope.launch {
            tradingRepository.exitPositionAtMarket(positionId)
                .onSuccess { _messages.emit("Position squared off at market") }
                .onFailure { _messages.emit(it.message ?: "Exit failed") }
        }
    }

    fun simulateIntradaySquareOff() {
        viewModelScope.launch {
            val sqOffCfg = prefsRepository.getCustomSquareOffConfig()
            val sqOffDesc = if (sqOffCfg.enabled) {
                "${sqOffCfg.formatEqLabel()} • ${sqOffCfg.formatOptLabel()}"
            } else {
                "15:15 Eq/Fut • 15:40 Opt"
            }
            val count = tradingRepository.triggerSimulatedSquareOff()
            _messages.emit(
                if (count > 0) "Intraday Square-Off ($sqOffDesc) executed for $count position(s)"
                else "No open Intraday positions; DAY orders cancelled"
            )
        }
    }

    fun reconnectFeed() {
        viewModelScope.launch {
            marketDataRepository.reconnectActiveFeed()
            _messages.emit("Reconnecting live price feed...")
        }
    }

    fun switchToSimulatedFeed() {
        viewModelScope.launch {
            marketDataRepository.setActiveFeed(FeedType.SIMULATED)
            _messages.emit("Switched suspended segments to Simulated Feed")
        }
    }

    private data class FeedHealthData(
        val statuses: Map<MarketSegment, SegmentFeedStatus>,
        val suspended: Boolean,
        val bannerMsg: String,
        val msg: String
    )

    private data class BookAuxData(
        val bookFilter: PaperBook?,
        val journalEntries: List<TradeJournalEntry>,
        val challengeConfig: ChallengeBookConfig,
        val squareOffConfig: CustomSquareOffConfig
    )

    private data class AuditSnapshot(
        val account: AccountState = AccountState(BigDecimal("1000000"), BigDecimal("1000000"), BigDecimal.ZERO),
        val positions: List<Position> = emptyList(),
        val instruments: List<Instrument> = emptyList()
    )
}
