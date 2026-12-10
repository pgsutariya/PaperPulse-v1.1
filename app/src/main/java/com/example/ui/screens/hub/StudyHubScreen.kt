package com.example.ui.screens.hub

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.data.repository.MarketDataRepository
import com.example.data.zones.ZoneScanRepository
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.example.data.zones.ZoneScanState
import com.example.domain.zones.ZoneScanRow
import com.example.ui.theme.LocalTradingColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class StudyHubViewModel @Inject constructor(
    private val scans: ZoneScanRepository,
    private val market: MarketDataRepository
) : ViewModel() {
    val scan = scans.state
    private val _openError = MutableStateFlow<String?>(null)
    val openError: StateFlow<String?> = _openError.asStateFlow()

    fun runScan() = scans.runScan()
    fun cancelScan() = scans.cancel()
    fun loadPublished() = scans.loadPublished()

    /**
     * Opens a scanned stock's chart. Most Nifty 100 names are not in the app's instrument list,
     * so the NSE cash instrument is added from Angel One's catalogue first.
     */
    fun openChart(symbol: String, onReady: (String) -> Unit) {
        _openError.value = null
        viewModelScope.launch {
            val hit = market.searchLiveInstruments(symbol, MarketSegment.NSE, InstrumentType.STOCK).getOrNull().orEmpty()
                .firstOrNull { it.exchange == "NSE" && it.tradingSymbol.equals("$symbol-EQ", ignoreCase = true) }
            if (hit == null) {
                _openError.value = "Could not find $symbol on NSE. Connect Angel One in Feed Settings to open scanned stocks."
                return@launch
            }
            market.addLiveInstrument(hit)
                .onSuccess { onReady(it.symbol) }
                .onFailure { _openError.value = "Could not add $symbol: ${it.message}" }
        }
    }
}

private val HUB_TABS = listOf("Calculators", "Planner", "Zone scan", "Learn")

/** Calculators, the alert planner, the Nifty 100 zone scan and the lessons, in one place. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudyHubScreen(
    initialTab: Int = 0,
    onBack: () -> Unit,
    onOpenChart: (String) -> Unit,
    viewModel: StudyHubViewModel = hiltViewModel()
) {
    var tab by rememberSaveable { mutableStateOf(initialTab.coerceIn(0, HUB_TABS.lastIndex)) }
    var openLesson by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = openLesson != null) { openLesson = null }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (openLesson != null) "Learn" else "Study hub") },
                navigationIcon = {
                    IconButton(onClick = { if (openLesson != null) openLesson = null else onBack() }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (openLesson == null) {
                TabRow(selectedTabIndex = tab) {
                    HUB_TABS.forEachIndexed { i, title ->
                        Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title, maxLines = 1) }, modifier = Modifier.testTag("hub_tab_$i"))
                    }
                }
            }
            val body = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp)
            when {
                openLesson != null -> LessonReader(openLesson!!, onLesson = { openLesson = it }, modifier = body)
                tab == 0 -> CalculatorsTab(body)
                tab == 1 -> PlannerTab(body)
                tab == 2 -> {
                    val scan by viewModel.scan.collectAsStateWithLifecycle()
                    val openError by viewModel.openError.collectAsStateWithLifecycle()
                    ZoneScanTab(
                        state = if (openError != null) scan.copy(error = openError) else scan,
                        onRun = viewModel::runScan,
                        onCancel = viewModel::cancelScan,
                        onLoadPublished = viewModel::loadPublished,
                        onOpenChart = { sym -> viewModel.openChart(sym, onOpenChart) },
                        modifier = body
                    )
                }
                else -> LearnIndex(onLesson = { openLesson = it }, modifier = body)
            }
        }
    }
}

// ------------------------------------------------------------------ Zone scan

@Composable
private fun ZoneScanTab(
    state: ZoneScanState,
    onRun: () -> Unit,
    onCancel: () -> Unit,
    onLoadPublished: () -> Unit,
    onOpenChart: (String) -> Unit,
    modifier: Modifier
) {
    var frame by rememberSaveable { mutableStateOf("daily") }
    var kind by rememberSaveable { mutableStateOf("demand") }
    var filter by rememberSaveable { mutableStateOf("") }
    val doc = state.document
    val rows: List<ZoneScanRow> = remember(doc, frame, kind, filter) {
        val sides = doc?.frames?.get(frame)
        val list = if (kind == "demand") sides?.demand.orEmpty() else sides?.supply.orEmpty()
        val q = filter.trim().lowercase(Locale.US)
        if (q.isEmpty()) list else list.filter { "${it.symbol} ${it.name} ${it.industry}".lowercase(Locale.US).contains(q) }
    }
    LazyColumn(modifier.testTag("hub_zone_scan"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(
                "Nifty 100 stocks inside or within 3% of a fresh or once-tested zone, from end-of-day candles. " +
                    "A study list, not a recommendation.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onRun, enabled = !state.running, modifier = Modifier.testTag("scan_run")) { Text(if (doc == null) "Run scan" else "Rescan") }
                if (state.running) OutlinedButton(onClick = onCancel) { Text("Stop") }
                else OutlinedButton(onClick = onLoadPublished) { Text("Load published") }
            }
        }
        if (state.running) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { if (state.total > 0) state.done.toFloat() / state.total else 0f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Loading daily history ${state.done}/${state.total} (Angel One allows 40 requests a minute, so this takes about three minutes)…",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
        state.error?.let { item { ErrorLine(it) } }
        if (doc != null) {
            item {
                Text(
                    "As of ${doc.asOf ?: "—"} · ${doc.universe.scanned}/${doc.universe.count} scanned · " +
                        (if (state.origin == "published") "published scan" else "scanned on this device"),
                    style = MaterialTheme.typography.labelMedium
                )
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("demand" to "Demand", "supply" to "Supply").forEach { (k, l) -> FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(l) }) }
                    listOf("daily" to "Daily", "weekly" to "Weekly", "monthly" to "Monthly").forEach { (k, l) -> FilterChip(selected = frame == k, onClick = { frame = k }, label = { Text(l) }) }
                }
            }
            item {
                OutlinedTextField(value = filter, onValueChange = { filter = it }, label = { Text("Filter by symbol, company or sector") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            item { Text("${rows.size} stocks near a $frame $kind zone", style = MaterialTheme.typography.labelLarge) }
            items(rows, key = { "${frame}_${kind}_${it.symbol}" }) { r -> ScanRowCard(r, kind == "demand", onOpenChart) }
        } else if (!state.running) {
            item {
                Text(
                    "No scan yet. Run it here with your Angel One login (Feed Settings), or load the published one if the scheduled job has produced it.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun ScanRowCard(r: ZoneScanRow, demand: Boolean, onOpenChart: (String) -> Unit) {
    val colors = LocalTradingColors.current
    val tint = if (demand) colors.bullish else colors.bearish
    Surface(
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, colors.border),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clickable { onOpenChart(r.symbol) }
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(r.symbol, fontWeight = FontWeight.Bold)
                Text(
                    "${r.pattern} · ${fmtScore(r.score)}/7 · ${if (r.tests == 0) "Fresh" else "Tested once"}",
                    color = tint,
                    style = MaterialTheme.typography.labelLarge
                )
            }
            if (r.name.isNotBlank()) Text(r.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "Close ${fmtPrice(r.close)} · proximal ${fmtPrice(r.proximal)} · distal ${fmtPrice(r.distal)} · " +
                    (if (r.inside) "inside zone" else "${String.format(Locale.US, "%.2f", r.distancePct)}% away"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun fmtScore(v: Double) = if (v == Math.floor(v)) v.toLong().toString() else String.format(Locale.US, "%.1f", v)
private fun fmtPrice(v: Double) = String.format(Locale.US, "%,.2f", v)

// ------------------------------------------------------------------ Learn

@Serializable
data class LearnItem(val slug: String, val title: String, val summary: String = "")

@Serializable
data class LearnSection(val id: String, val title: String, val items: List<LearnItem>)

@Serializable
data class LearnIndexDoc(val sections: List<LearnSection>)

private val learnJson = Json { ignoreUnknownKeys = true }

private fun readAsset(context: Context, path: String): String? =
    runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()

@Composable
private fun LearnIndex(onLesson: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val index = remember {
        readAsset(context, "learn/index.json")?.let { runCatching { learnJson.decodeFromString(LearnIndexDoc.serializer(), it) }.getOrNull() }
    }
    var filter by rememberSaveable { mutableStateOf("") }
    if (index == null) {
        Text("Lessons are missing from this build.", modifier = modifier)
        return
    }
    val q = filter.trim().lowercase(Locale.US)
    LazyColumn(modifier.testTag("hub_learn"), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            OutlinedTextField(value = filter, onValueChange = { filter = it }, label = { Text("Search lessons") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        index.sections.forEach { section ->
            val items = section.items.filter { q.isEmpty() || "${it.title} ${it.summary}".lowercase(Locale.US).contains(q) }
            if (items.isEmpty()) return@forEach
            item(key = "s_${section.id}") {
                Text(section.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            }
            items(items, key = { "l_${section.id}_${it.slug}" }) { item ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, LocalTradingColors.current.border),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().clickable { onLesson(item.slug) }.testTag("lesson_${item.slug}")
                ) {
                    Column(Modifier.padding(10.dp)) {
                        Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        if (item.summary.isNotBlank()) {
                            Text(item.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LessonReader(slug: String, onLesson: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val md = remember(slug) { readAsset(context, "learn/${slug.filter { it.isLetterOrDigit() || it == '-' }}.md") }
    val scroll = rememberScrollState()
    androidx.compose.runtime.LaunchedEffect(slug) { scroll.scrollTo(0) }
    Column(modifier.verticalScroll(scroll).testTag("lesson_reader")) {
        if (md == null) Text("This lesson is missing from this build.")
        else MarkdownView(md, onLesson, Modifier.padding(bottom = 32.dp))
    }
}
