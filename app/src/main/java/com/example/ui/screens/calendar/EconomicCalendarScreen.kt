package com.example.ui.screens.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.domain.calendar.EconomicCalendarRepository
import com.example.domain.calendar.EconomicEvent
import com.example.domain.calendar.EventImportance
import com.example.domain.calendar.EventRiskWindow
import com.example.domain.engine.MarketClock
import com.example.domain.model.MarketSegment
import com.example.ui.components.EmptyStatePanel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class EconomicCalendarUiState(
    val segment: MarketSegment? = MarketSegment.NSE,
    val events: List<EconomicEvent> = emptyList(),
    val minutesToNextHighImpact: Long? = null,
    val nextHighImpact: EconomicEvent? = null,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    /**
     * False when the connected feed publishes nothing for this segment's regions. Surfaced rather
     * than hidden: the scanner's event gate stands down for exactly these segments, and a user who
     * is not told that would reasonably assume they were covered.
     */
    val feedCoversSegment: Boolean = true,
    val feedConnected: Boolean = true
)

/** Segments offered as filters. Crypto and FX are included because they trade through US prints. */
private val FILTER_SEGMENTS: List<MarketSegment> = listOf(
    MarketSegment.NSE,
    MarketSegment.MCX,
    MarketSegment.US_STOCK,
    MarketSegment.FOREX,
    MarketSegment.CRYPTO
)

@HiltViewModel
class EconomicCalendarViewModel @Inject constructor(
    private val repository: EconomicCalendarRepository
) : ViewModel() {

    private val selectedSegment = MutableStateFlow<MarketSegment?>(MarketSegment.NSE)
    private val refreshing = MutableStateFlow(false)
    private val error = MutableStateFlow<String?>(null)

    val uiState: StateFlow<EconomicCalendarUiState> = combine(
        repository.events,
        selectedSegment,
        refreshing,
        error
    ) { events, segment, isRefreshing, errorMessage ->
        val now = System.currentTimeMillis()
        EconomicCalendarUiState(
            segment = segment,
            events = EventRiskWindow.upcoming(events, segment, now),
            minutesToNextHighImpact = EventRiskWindow.minutesUntilNextHighImpact(events, segment, now),
            nextHighImpact = EventRiskWindow.nextHighImpact(events, segment, now),
            isRefreshing = isRefreshing,
            errorMessage = errorMessage,
            feedCoversSegment = EventRiskWindow.hasFeedCoverage(segment, repository.coveredRegions),
            feedConnected = repository.coveredRegions.isNotEmpty()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EconomicCalendarUiState())

    fun onSegmentChange(segment: MarketSegment?) {
        selectedSegment.value = segment
    }

    fun refresh() {
        if (refreshing.value) return
        viewModelScope.launch {
            refreshing.value = true
            // Forced, because this is a user pressing refresh. The six-hour interval exists to stop
            // the scanner polling, not to argue with someone who just asked.
            val outcome = repository.refresh(force = true)
            error.value = outcome.errorMessage
            refreshing.value = false
        }
    }

    init {
        viewModelScope.launch {
            val outcome = repository.refresh()
            if (!outcome.succeeded) error.value = outcome.errorMessage
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EconomicCalendarScreen(
    onBack: () -> Unit,
    viewModel: EconomicCalendarViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Economic Calendar", fontWeight = FontWeight.Bold)
                        Text(
                            text = state.nextHighImpact?.let { next ->
                                val mins = state.minutesToNextHighImpact
                                if (mins != null) {
                                    "Next high impact: ${next.title} in ${formatMinutes(mins)}"
                                } else {
                                    next.title
                                }
                            } ?: "No high-impact event scheduled",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("economic_calendar_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = viewModel::refresh,
                        enabled = !state.isRefreshing,
                        modifier = Modifier.testTag("economic_calendar_refresh")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh the calendar",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FILTER_SEGMENTS.forEach { segment ->
                    FilterChip(
                        selected = state.segment == segment,
                        onClick = { viewModel.onSegmentChange(segment) },
                        label = { Text(segment.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            CoverageNotice(state)

            state.errorMessage?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Calendar feed: $message",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(Modifier.height(8.dp))

            if (state.events.isEmpty()) {
                EmptyStatePanel(
                    icon = Icons.Rounded.CalendarMonth,
                    title = "Nothing scheduled",
                    subtitle = if (state.feedConnected) {
                        "No events for ${state.segment?.label ?: "any segment"} in the next week. " +
                            "Pull to refresh if this looks wrong."
                    } else {
                        "No economic-calendar feed is connected in this build, so there is nothing " +
                            "to show. The screen, the cache and the scanner's event gate are wired " +
                            "and will fill in as soon as one is."
                    }
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.events, key = { it.id }) { event ->
                        EventRow(event)
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}

@Composable
private fun CoverageNotice(state: EconomicCalendarUiState) {
    if (state.feedCoversSegment || !state.feedConnected) return
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = "Global events only for ${state.segment?.label}",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                // Said out loud on the screen because the scanner's behaviour depends on it: the
                // event blackout is not applied to this segment, and a user who believed otherwise
                // would be relying on a guard that is not there.
                text = "The connected feed publishes no Indian events, so RBI policy and Indian " +
                    "data releases are not listed. The scanner's event blackout is switched off " +
                    "for this segment for the same reason.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun EventRow(event: EconomicEvent) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Importance as a colour bar rather than a word in the row: the list is scanned, not
            // read, and three releases in the same minute need to be told apart at a glance.
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(40.dp)
                    .background(importanceColor(event.importance), RoundedCornerShape(2.dp))
            )
            Column(Modifier.padding(start = 10.dp)) {
                Text(
                    text = "${event.region.code} · ${MarketClock.formatIstShortTime(event.timestampMillis)} IST",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = event.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = buildString {
                        append(event.importance.label)
                        event.forecast?.let { append(" · forecast $it") }
                        event.previous?.let { append(" · prev $it") }
                        // Shown only when present. This feed never supplies an actual, so for now
                        // the line simply stops at the forecast rather than printing "actual —".
                        event.actual?.let { append(" · actual $it") }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun importanceColor(importance: EventImportance): Color = when (importance) {
    EventImportance.HIGH -> Color(0xFFE53935)
    EventImportance.MEDIUM -> Color(0xFFFB8C00)
    EventImportance.LOW -> Color(0xFF9E9E9E)
    EventImportance.HOLIDAY -> Color(0xFF42A5F5)
}

private fun formatMinutes(minutes: Long): String = when {
    minutes < 1 -> "under a minute"
    minutes < 60 -> "$minutes min"
    minutes < 24 * 60 -> "${minutes / 60}h ${minutes % 60}m"
    else -> "${minutes / (24 * 60)}d"
}
