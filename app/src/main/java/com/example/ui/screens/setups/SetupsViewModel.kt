package com.example.ui.screens.setups

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.scan.SetupTrackerRepository
import com.example.data.score.OptionScoreService
import com.example.domain.score.SetupBoard
import com.example.domain.score.SetupTracker
import com.example.domain.score.TrackedSetup
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * State for the setups dashboard: what is armed, what is live, how each tier has done, and what the
 * option chains currently read.
 *
 * All the arithmetic lives in [SetupBoard] so it can be tested without an Android runtime; this
 * class only joins three flows and hands the result to Compose.
 */
data class SetupsUiState(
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
    val isLoaded: Boolean = false
) {
    /**
     * True when nothing has ever been tracked, as opposed to nothing being open right now.
     *
     * The screen needs to tell those apart: "no setups yet, the scanner runs every five minutes" is
     * reassuring, while showing it to someone with forty journal entries would look like data loss.
     */
    val isEmpty: Boolean get() = open.isEmpty() && journal.isEmpty()
}

@HiltViewModel
class SetupsViewModel @Inject constructor(
    setupTracker: SetupTrackerRepository,
    optionScoreService: OptionScoreService
) : ViewModel() {

    val uiState: StateFlow<SetupsUiState> = combine(
        setupTracker.openSetups,
        setupTracker.closedSetups,
        optionScoreService.scores
    ) { open, closed, scores ->
        SetupsUiState(
            open = SetupBoard.openOrdered(open),
            journal = SetupBoard.journalOrdered(closed),
            tierRows = SetupBoard.tierRows(open, closed),
            summary = SetupBoard.summary(open, closed),
            // Strongest conviction first, either direction — a -80 chain read is as actionable as
            // a +80 one, and sorting by the signed score would bury every bearish one.
            scores = SetupBoard.byConviction(scores) { it.score },
            isLoaded = true
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SetupsUiState()
    )
}
