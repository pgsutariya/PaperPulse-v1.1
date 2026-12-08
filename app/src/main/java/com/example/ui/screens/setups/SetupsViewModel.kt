package com.example.ui.screens.setups

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.pattern.PatternSignalService
import com.example.data.scan.ScheduledScanRunner
import com.example.data.scan.SetupTrackerRepository
import com.example.data.score.OptionScoreService
import com.example.domain.model.MarketSegment
import com.example.domain.options.OptionChainEligibility
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.TradeSide
import com.example.domain.scan.ScanSchedule
import com.example.domain.scan.ScanUniverse
import com.example.domain.score.SetupBoard
import com.example.domain.score.SetupProposals
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.SetupTracker
import com.example.domain.score.TrackedSetup
import com.example.domain.signal.Timeframe
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject

/**
 * Unified signal row shown inside the Setups dashboard's dedicated Signals tab.
 *
 * Bridges closed-candle pattern signals (mapped to their SetupTier horizon) and live option-chain
 * Sniper setups, enriched with option-chain agreement and live tracker status.
 */
data class SetupSignalItem(
    val id: String,
    val symbol: String,
    val segment: MarketSegment,
    val tier: SetupTier,
    val isLong: Boolean,
    val title: String,
    val timeframeLabel: String,
    val timeframeName: String,
    val entryPrice: Double,
    val stopLoss: Double,
    val target1: Double,
    val target2: Double,
    val target3: Double,
    val confidenceScore: Int,
    val reasons: List<String>,
    val timestampMillis: Long,
    val chainScore: Int? = null,
    val chainAgreement: Boolean? = null,
    val trackedStatus: SetupStatus? = null,
    val isSniper: Boolean = false
)

/**
 * State for the setups dashboard: live scanner signals, what is armed/open, how each tier has done,
 * what the option chains currently read, and closed tracker journal.
 */
data class SetupsUiState(
    val signals: List<SetupSignalItem> = emptyList(),
    val selectedSignalTier: SetupTier? = null,
    val open: List<TrackedSetup> = emptyList(),
    val journal: List<TrackedSetup> = emptyList(),
    val tierRows: List<SetupBoard.TierRow> = emptyList(),
    val summary: SetupBoard.Summary = SetupBoard.Summary(
        openCount = 0,
        liveCount = 0,
        tally = SetupTracker.Tally(0, 0, 0, 0.0),
        expectancyR = null,
        worstOpenDrawdownR = null
    ),
    val scores: List<OptionScoreService.StoredScore> = emptyList(),
    val isScanning: Boolean = false,
    val scanStatusLabel: String? = null,
    val lastScanAtMillis: Long? = null,
    val sessionStatusLabel: String = ScanSchedule.statusLabel() ?: "Markets closed",
    val isLoaded: Boolean = false
) {
    val filteredSignals: List<SetupSignalItem>
        get() = if (selectedSignalTier == null) {
            signals
        } else {
            signals.filter { it.tier == selectedSignalTier }
        }

    /**
     * True when nothing has ever been tracked, as opposed to nothing being open right now.
     */
    val isEmpty: Boolean get() = open.isEmpty() && journal.isEmpty()
}

private data class SetupsControlState(
    val selectedSignalTier: SetupTier? = null,
    val isScanning: Boolean = false,
    val scanStatusLabel: String? = null,
    val lastScanAtMillis: Long? = null
)

@HiltViewModel
class SetupsViewModel @Inject constructor(
    setupTracker: SetupTrackerRepository,
    optionScoreService: OptionScoreService,
    patternSignalService: PatternSignalService,
    private val scheduledScanRunner: ScheduledScanRunner
) : ViewModel() {

    private val controlState = MutableStateFlow(SetupsControlState())

    val uiState: StateFlow<SetupsUiState> = combine(
        setupTracker.openSetups,
        setupTracker.closedSetups,
        optionScoreService.scores,
        patternSignalService.signals,
        controlState
    ) { open, closed, scores, patternSignals, controls ->
        val orderedOpen = SetupBoard.openOrdered(open)
        val orderedScores = SetupBoard.byConviction(scores) { it.score }
        val signalItems = buildSetupSignals(
            patternSignals = patternSignals,
            openSetups = orderedOpen,
            scores = orderedScores
        )

        val latestDataTimestamp = listOfNotNull(
            controls.lastScanAtMillis,
            orderedScores.maxOfOrNull { it.updatedAtMillis },
            orderedOpen.maxOfOrNull { maxOf(it.armedAtMillis, it.triggeredAtMillis ?: 0L) },
            closed.maxOfOrNull { it.closedAtMillis ?: it.armedAtMillis },
            signalItems.maxOfOrNull { it.timestampMillis }
        ).filter { it > 0L }.maxOrNull()

        SetupsUiState(
            signals = signalItems,
            selectedSignalTier = controls.selectedSignalTier,
            open = orderedOpen,
            journal = SetupBoard.journalOrdered(closed),
            tierRows = SetupBoard.tierRows(open, closed),
            summary = SetupBoard.summary(open, closed),
            scores = orderedScores,
            isScanning = controls.isScanning,
            scanStatusLabel = controls.scanStatusLabel,
            lastScanAtMillis = latestDataTimestamp,
            sessionStatusLabel = ScanSchedule.statusLabel() ?: "Markets closed",
            isLoaded = true
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SetupsUiState()
    )

    fun selectSignalTier(tier: SetupTier?) {
        controlState.value = controlState.value.copy(selectedSignalTier = tier)
    }

    fun scanNow() {
        if (controlState.value.isScanning) return
        controlState.value = controlState.value.copy(
            isScanning = true,
            scanStatusLabel = "Scanning open markets…"
        )
        viewModelScope.launch {
            val summary = try {
                val outcome = withContext(Dispatchers.Default) {
                    scheduledScanRunner.runManualScan()
                }
                if (outcome.skipped) {
                    "No regular markets open right now — live scan resumes at session open."
                } else {
                    buildString {
                        append("Scanned ${outcome.symbolsScanned} symbols · ${outcome.setupsFound} new signals")
                        if (outcome.setupsTracked > 0) append(" · ${outcome.setupsTracked} tracker updates")
                        if (outcome.chainsScored > 0) append(" · ${outcome.chainsScored} chains")
                    }
                }
            } catch (_: Exception) {
                "Scan paused — check market feed connection and retry."
            }
            controlState.value = controlState.value.copy(
                isScanning = false,
                scanStatusLabel = summary,
                lastScanAtMillis = System.currentTimeMillis()
            )
        }
    }

    companion object {
        internal fun buildSetupSignals(
            patternSignals: List<PatternSignal>,
            openSetups: List<TrackedSetup>,
            scores: List<OptionScoreService.StoredScore>
        ): List<SetupSignalItem> {
            val scoreByUnderlying = scores.associateBy { it.underlying.uppercase(Locale.US) }
            val openBySymbolTier = openSetups.associateBy {
                it.symbol.uppercase(Locale.US) to it.tier
            }

            // 1. Live option-chain Sniper setups currently armed or active in the tracker.
            val sniperItems = openSetups
                .filter { it.tier == SetupTier.SNIPER }
                .map { setup ->
                    val direction = if (setup.isLong) 1 else -1
                    SetupSignalItem(
                        id = "sniper_${setup.id}",
                        symbol = setup.symbol,
                        segment = ScanUniverse.defaultSegment(setup.symbol),
                        tier = SetupTier.SNIPER,
                        isLong = setup.isLong,
                        title = setup.label.ifBlank { "Option Chain Sniper" },
                        timeframeLabel = "Chain",
                        timeframeName = Timeframe.M5.name,
                        entryPrice = setup.trigger,
                        stopLoss = setup.stop,
                        target1 = setup.target1,
                        target2 = setup.target2,
                        target3 = setup.target3,
                        confidenceScore = (setup.strength ?: 70).coerceIn(50, 99),
                        reasons = listOfNotNull(
                            setup.compositeScore?.let { "Option Chain score $it" },
                            setup.note.takeIf { it.isNotBlank() }
                        ),
                        timestampMillis = setup.armedAtMillis,
                        chainScore = setup.compositeScore,
                        chainAgreement = SetupProposals.chainAgreement(setup.compositeScore, direction),
                        trackedStatus = setup.status,
                        isSniper = true
                    )
                }

            // 2. Closed-candle pattern signals that feed Scalp, Intraday, Trade, and Swing tiers.
            val patternItems = patternSignals.map { sig ->
                val tier = SetupProposals.tierFor(sig.timeframe)
                val isLong = sig.side == TradeSide.LONG
                val direction = if (isLong) 1 else -1
                val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(sig.symbol)
                val chain = underlying?.let { scoreByUnderlying[it.uppercase(Locale.US)] }
                val tracked = openBySymbolTier[sig.symbol.uppercase(Locale.US) to tier]
                val effectiveScore = tracked?.compositeScore ?: chain?.score

                SetupSignalItem(
                    id = sig.id,
                    symbol = sig.symbol,
                    segment = sig.segment,
                    tier = tier,
                    isLong = isLong,
                    title = sig.patternType.shortLabel,
                    timeframeLabel = sig.timeframe.label,
                    timeframeName = sig.timeframe.name,
                    entryPrice = sig.entryPrice,
                    stopLoss = sig.stopLoss,
                    target1 = sig.target1,
                    target2 = sig.target2,
                    target3 = sig.target3,
                    confidenceScore = sig.confidenceScore,
                    reasons = sig.reasons,
                    timestampMillis = sig.signalTimestampMillis,
                    chainScore = effectiveScore,
                    chainAgreement = SetupProposals.chainAgreement(effectiveScore, direction),
                    trackedStatus = tracked?.status,
                    isSniper = false
                )
            }

            return (sniperItems + patternItems)
                .sortedWith(
                    compareByDescending<SetupSignalItem> { it.trackedStatus != null }
                        .thenByDescending { it.timestampMillis }
                )
        }
    }
}
