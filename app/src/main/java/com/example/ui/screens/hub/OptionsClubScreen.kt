package com.example.ui.screens.hub

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.hub.ToolDestination
import com.example.ui.theme.LocalTradingColors
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val PREFS_OPTIONS_CLUB = "options_club_prefs"

private data class ClubSessionModule(
    val id: String,
    val title: String,
    val track: String,
    val cadence: String,
    val summary: String,
    val keyRules: List<String>,
    val targetLabel: String,
    val destination: ToolDestination
)

private data class ClubChecklistItem(
    val id: String,
    val phase: String,
    val label: String
)

private data class CustomClubSession(
    val id: String,
    val title: String,
    val track: String,
    val dateTimeLabel: String,
    val meetingUrl: String,
    val completed: Boolean
)

private data class ClubDrillQuestion(
    val id: String,
    val prompt: String,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String
)

private val CLUB_MODULES = listOf(
    ClubSessionModule(
        id = "expiry_herozero",
        title = "Expiry-Day HeroZero & Futures Proxy",
        track = "Expiry Lab",
        cadence = "Weekly Thu/Tue • 09:00 IST",
        summary = "Map ATM/OTM gamma spikes to underlying NIFTY/SENSEX futures icebergs to avoid thin option-book traps.",
        keyRules = listOf(
            "Evaluate iceberg walls on the underlying index futures symbol—not illiquid option premiums.",
            "Keep exit mode on Hard SL Only during gamma whipsaws; trail to BE at +1.20R only if futures also meets an opposing wall.",
            "Size HeroZero lots strictly as defined-risk premium allocation (≤0.5%–1.0% of account capital)."
        ),
        targetLabel = "Open Option Chain",
        destination = ToolDestination.OptionChain("NIFTY", initialTab = 0)
    ),
    ClubSessionModule(
        id = "vrp_selling",
        title = "VRP Iron Condor & Skew Adjustments",
        track = "Option Selling",
        cadence = "Bi-weekly • Volatility Desk",
        summary = "Harvest rich implied vs. realized volatility using Vol Grid curvature, 1×2 repair ratios, and delta neutrality.",
        keyRules = listOf(
            "Sell premium when IV > HV (positive VRP) and skew/butterfly curvature compensates wing risk.",
            "Pre-define repair triggers in Strategy Repair before the short strike delta crosses 0.35.",
            "Always check F&O Ban List (≥95% MWPL) and upcoming Result Calendar dates before holding overnight."
        ),
        targetLabel = "Open Vol & Quant Lab",
        destination = ToolDestination.OptionChain("NIFTY", initialTab = 7)
    ),
    ClubSessionModule(
        id = "footprint_iceberg",
        title = "Order Flow, CVD & Iceberg Absorption",
        track = "Execution",
        cadence = "Daily Prep • 09:05 IST",
        summary = "Run the 4-condition absorption filter, diagonal imbalances, and 09:15 IST CVD resets before scaling lots.",
        keyRules = listOf(
            "Confirm all 4 criteria: Reload ≥ 3.5×, Tick Spike ≥ 2.5×, One-Sided Flow ≥ 70%, and Price Breach within max stall buffer.",
            "Use session-scaled floors: 1.5× at open (09:15–10:15 IST), 0.6× during lunch lull (11:30–13:45 IST).",
            "Treat SYNTHETIC PROXY replay results separately from live L2 tape before committing real capital."
        ),
        targetLabel = "Open Chart & Icebergs",
        destination = ToolDestination.ChartActive
    ),
    ClubSessionModule(
        id = "nse_eod_desk",
        title = "FII/Pro Participant OI & MWPL Playbook",
        track = "Institutional EOD",
        cadence = "Post-Market • 18:30 IST",
        summary = "Review F&O ban entrants, rollover cost %, and 90-day historical OI cycles before planning overnight spreads.",
        keyRules = listOf(
            "Compare FII + Pro net index futures and options shifts against Client positioning for contrarian crowding.",
            "Watch rollover % and roll cost basis into expiry week to detect conviction longs vs. short rolls.",
            "Use 90-day OI percentiles to spot extremes instead of reacting to a single session spike."
        ),
        targetLabel = "Open NSE EOD Desk",
        destination = ToolDestination.NseEodDesk(initialTab = 1)
    ),
    ClubSessionModule(
        id = "broker_relay",
        title = "SEBI Static IP Broker Relay Setup",
        track = "Infrastructure",
        cadence = "Self-Paced Workshop",
        summary = "Connect your HTTPS VPS relay, validate your static IPv4, set ≤10 ops/sec throttling, and arm the kill switch.",
        keyRules = listOf(
            "Inject Angel One / Kite / Upstox tokens only via VPS environment secrets—never inside APK source code.",
            "Verify HTTPS TLS, valid non-loopback public IPv4, algo tag, and kill switch before switching off Paper Only.",
            "Auto-slice orders exceeding NIFTY freeze limits (1,755 qty / 27 lots) into compliant disclosed iceberg legs."
        ),
        targetLabel = "Open Broker Router",
        destination = ToolDestination.BrokerRouter
    )
)

private val CLUB_CHECKLIST = listOf(
    ClubChecklistItem("chk_eod", "Pre-Market", "Check F&O Ban List (≥95% MWPL) & Participant OI positioning"),
    ClubChecklistItem("chk_vix", "Pre-Market", "Verify India VIX, GIFT Nifty gap & major economic releases"),
    ClubChecklistItem("chk_cvd", "Intraday", "Confirm 09:15 IST CVD reset & key VWAP / Iceberg walls"),
    ClubChecklistItem("chk_risk", "Intraday", "Cap per-trade risk at ≤1% of paper/live capital with SL attached"),
    ClubChecklistItem("chk_relay", "Broker API", "Verify Static IP relay /health & kill-switch state before live lots"),
    ClubChecklistItem("chk_journal", "Post-Market", "Log closed R-multiples, clamped MAE & discipline review in Journal")
)

private val CLUB_DRILLS = listOf(
    ClubDrillQuestion(
        id = "q_herozero_proxy",
        prompt = "Why does HeroZero map option entries to the underlying futures for iceberg detection?",
        options = listOf(
            "Option premiums are thin and distorted by IV/theta",
            "Futures have zero volatility risk",
            "Exchanges hide futures volume from scanners"
        ),
        correctIndex = 0,
        explanation = "Underlying futures carry cleaner institutional liquidity than thin, gamma/IV-skewed expiry option books."
    ),
    ClubDrillQuestion(
        id = "q_freeze_nifty",
        prompt = "For a 3,510-qty NIFTY order (lot size 65, freeze limit 1,755), how should the relay send it?",
        options = listOf(
            "One single 3,510-qty market order",
            "Split into 2 compliant 1,755-qty legs",
            "Wait until market close"
        ),
        correctIndex = 1,
        explanation = "3,510 / 1,755 = 2 exchange-compliant iceberg legs of 27 lots each."
    ),
    ClubDrillQuestion(
        id = "q_sebi_rate",
        prompt = "What safety requirement must pass before enabling LIVE RELAY in Static IP Broker Router?",
        options = listOf(
            "Plain HTTP endpoint with loopback IP",
            "Hardcode broker secret token in Kotlin code",
            "HTTPS relay, public static IPv4, ≤10 ops/sec & kill switch armed"
        ),
        correctIndex = 2,
        explanation = "SEBI-aligned retail relay execution requires encrypted HTTPS, whitelisted static IPv4, rate caps, and an armed kill switch."
    )
)

private fun loadStringSet(context: Context, key: String): Set<String> =
    context.getSharedPreferences(PREFS_OPTIONS_CLUB, Context.MODE_PRIVATE)
        .getStringSet(key, emptySet())?.toSet() ?: emptySet()

private fun saveStringSet(context: Context, key: String, values: Set<String>) {
    context.getSharedPreferences(PREFS_OPTIONS_CLUB, Context.MODE_PRIVATE)
        .edit()
        .putStringSet(key, values)
        .apply()
}

private fun loadCustomSessions(context: Context): List<CustomClubSession> {
    val raw = context.getSharedPreferences(PREFS_OPTIONS_CLUB, Context.MODE_PRIVATE)
        .getString("custom_sessions_json", "[]") ?: "[]"
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                add(
                    CustomClubSession(
                        id = obj.optString("id"),
                        title = obj.optString("title"),
                        track = obj.optString("track", "Expiry Lab"),
                        dateTimeLabel = obj.optString("dt"),
                        meetingUrl = obj.optString("url"),
                        completed = obj.optBoolean("done", false)
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

private fun saveCustomSessions(context: Context, sessions: List<CustomClubSession>) {
    val arr = JSONArray()
    sessions.forEach { s ->
        arr.put(
            JSONObject().apply {
                put("id", s.id)
                put("title", s.title)
                put("track", s.track)
                put("dt", s.dateTimeLabel)
                put("url", s.meetingUrl)
                put("done", s.completed)
            }
        )
    }
    context.getSharedPreferences(PREFS_OPTIONS_CLUB, Context.MODE_PRIVATE)
        .edit()
        .putString("custom_sessions_json", arr.toString())
        .apply()
}

private fun isSafeHttpsUrl(url: String): Boolean {
    val clean = url.trim().lowercase()
    return clean.startsWith("https://") && clean.length > 10
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionsClubScreen(
    onBack: () -> Unit,
    onOpenDestination: (ToolDestination) -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val tradingColors = LocalTradingColors.current

    var bookmarkedIds by remember { mutableStateOf(loadStringSet(context, "bookmarked_sessions")) }
    var checkedIds by remember { mutableStateOf(loadStringSet(context, "checked_items")) }
    var customSessions by remember { mutableStateOf(loadCustomSessions(context)) }
    var expandedModuleId by remember { mutableStateOf<String?>(CLUB_MODULES.first().id) }
    var selectedTrack by remember { mutableStateOf("All") }
    var showAddSessionSheet by remember { mutableStateOf(false) }

    var showDrills by remember { mutableStateOf(false) }
    var drillIndex by remember { mutableIntStateOf(0) }
    var selectedOption by remember { mutableStateOf<Int?>(null) }
    var drillScore by remember { mutableIntStateOf(0) }
    var drillsAnswered by remember { mutableIntStateOf(0) }

    val tracks = listOf("All", "Expiry Lab", "Option Selling", "Execution", "Institutional EOD", "Infrastructure")
    val visibleModules = remember(selectedTrack) {
        if (selectedTrack == "All") CLUB_MODULES else CLUB_MODULES.filter { it.track == selectedTrack }
    }
    val checklistProgress = (checkedIds.size.toFloat() / CLUB_CHECKLIST.size.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Groups, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Options Club & Sessions", fontWeight = FontWeight.Bold)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("options_club_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showAddSessionSheet = true },
                        modifier = Modifier.testTag("club_add_session_top")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Schedule personal session")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Overview Progress Card
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Structured Playbook & Session Planner", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            text = "Expand any playbook for step-by-step rules, schedule your own study/webinar links locally, and launch each live desk directly.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LinearProgressIndicator(
                            progress = { checklistProgress },
                            modifier = Modifier.fillMaxWidth().testTag("club_checklist_progress")
                        )
                        Text(
                            text = "Saved: ${bookmarkedIds.size}/${CLUB_MODULES.size} • Routine: ${checkedIds.size}/${CLUB_CHECKLIST.size} • My Sessions: ${customSessions.size}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Track Filter Row
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(tracks) { track ->
                        FilterChip(
                            selected = selectedTrack == track,
                            onClick = { selectedTrack = track },
                            label = { Text(track, fontSize = 11.sp) },
                            modifier = Modifier.testTag("club_track_${track.lowercase().replace(" ", "_")}")
                        )
                    }
                }
            }

            // Expandable Playbook Modules
            items(visibleModules, key = { it.id }) { mod ->
                val saved = mod.id in bookmarkedIds
                val expanded = expandedModuleId == mod.id
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, if (expanded) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else tradingColors.border),
                    modifier = Modifier.fillMaxWidth().testTag("club_module_${mod.id}")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { expandedModuleId = if (expanded) null else mod.id },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mod.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    text = "${mod.track} • ${mod.cadence}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = {
                                    val next = if (saved) bookmarkedIds - mod.id else bookmarkedIds + mod.id
                                    bookmarkedIds = next
                                    saveStringSet(context, "bookmarked_sessions", next)
                                },
                                modifier = Modifier.testTag("club_bookmark_${mod.id}")
                            ) {
                                Icon(
                                    imageVector = if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                    contentDescription = if (saved) "Remove bookmark" else "Bookmark session",
                                    tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (expanded) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(mod.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                        AnimatedVisibility(visible = expanded) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                                HorizontalDivider(color = tradingColors.border)
                                Text("Key Playbook Rules", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                                mod.keyRules.forEachIndexed { idx, rule ->
                                    Text(
                                        text = "${idx + 1}. $rule",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = { onOpenDestination(mod.destination) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("club_open_${mod.id}")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(mod.targetLabel, fontSize = 12.sp)
                        }
                    }
                }
            }

            // Personal Session Scheduler (local, zero fake streams)
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth().testTag("club_custom_sessions_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Text("My Scheduled Sessions", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { showAddSessionSheet = true },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("club_schedule_btn")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add", fontSize = 12.sp)
                            }
                        }
                        if (customSessions.isEmpty()) {
                            Text(
                                text = "No personal review or webinar sessions scheduled yet. Tap Add to save your own session date and optional HTTPS link.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            customSessions.forEach { session ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = session.completed,
                                            onCheckedChange = { done ->
                                                val updated = customSessions.map { if (it.id == session.id) it.copy(completed = done) else it }
                                                customSessions = updated
                                                saveCustomSessions(context, updated)
                                            },
                                            modifier = Modifier.testTag("club_session_done_${session.id}")
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(session.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                            Text(
                                                text = "${session.track} • ${session.dateTimeLabel.ifBlank { "Flexible" }}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (isSafeHttpsUrl(session.meetingUrl)) {
                                            IconButton(
                                                onClick = { runCatching { uriHandler.openUri(session.meetingUrl.trim()) } },
                                                modifier = Modifier.testTag("club_session_link_${session.id}")
                                            ) {
                                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open session link", tint = MaterialTheme.colorScheme.primary)
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                val updated = customSessions.filterNot { it.id == session.id }
                                                customSessions = updated
                                                saveCustomSessions(context, updated)
                                            },
                                            modifier = Modifier.testTag("club_session_del_${session.id}")
                                        ) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete session", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Quick Readiness Drill Quiz
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth().testTag("club_drill_card")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { showDrills = !showDrills },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.Quiz, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                Text("Quick Readiness Drill ($drillScore/$drillsAnswered)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            }
                            Icon(if (showDrills) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
                        }
                        AnimatedVisibility(visible = showDrills) {
                            val q = CLUB_DRILLS[drillIndex % CLUB_DRILLS.size]
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(q.prompt, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                q.options.forEachIndexed { optIdx, text ->
                                    val isChosen = selectedOption == optIdx
                                    val isRight = optIdx == q.correctIndex
                                    val borderCol = when {
                                        selectedOption == null -> tradingColors.border
                                        isRight -> tradingColors.bullish
                                        isChosen -> tradingColors.bearish
                                        else -> tradingColors.border
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(1.dp, borderCol),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clickable(enabled = selectedOption == null) {
                                                selectedOption = optIdx
                                                drillsAnswered++
                                                if (optIdx == q.correctIndex) drillScore++
                                            }
                                            .testTag("club_drill_opt_$optIdx")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            if (selectedOption != null && isRight) {
                                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = tradingColors.bullish, modifier = Modifier.size(16.dp))
                                            }
                                            Text(text, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                                if (selectedOption != null) {
                                    Text(q.explanation, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    OutlinedButton(
                                        onClick = {
                                            selectedOption = null
                                            drillIndex = (drillIndex + 1) % CLUB_DRILLS.size
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("club_drill_next")
                                    ) {
                                        Text("Next Drill Question", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Daily Club Routine Checklist
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Daily Club Routine Checklist", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            IconButton(
                                onClick = {
                                    checkedIds = emptySet()
                                    saveStringSet(context, "checked_items", emptySet())
                                },
                                modifier = Modifier.testTag("club_checklist_reset")
                            ) {
                                Icon(Icons.Rounded.RestartAlt, contentDescription = "Reset checklist")
                            }
                        }
                        HorizontalDivider(color = tradingColors.border)
                        CLUB_CHECKLIST.forEach { item ->
                            val isChecked = item.id in checkedIds
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        val next = if (checked) checkedIds + item.id else checkedIds - item.id
                                        checkedIds = next
                                        saveStringSet(context, "checked_items", next)
                                    },
                                    modifier = Modifier.testTag("club_chk_${item.id}")
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.label, style = MaterialTheme.typography.bodySmall)
                                    Text(item.phase, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSessionSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var title by remember { mutableStateOf("") }
        var dtLabel by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var track by remember { mutableStateOf("Expiry Lab") }

        ModalBottomSheet(
            onDismissRequest = { showAddSessionSheet = false },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Schedule Club / Review Session", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Session Title") },
                    placeholder = { Text("Thursday Expiry Review") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("club_new_title")
                )
                OutlinedTextField(
                    value = dtLabel,
                    onValueChange = { dtLabel = it },
                    label = { Text("Date & Time (IST)") },
                    placeholder = { Text("Thu 19:00 IST") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("club_new_dt")
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Optional HTTPS Link") },
                    placeholder = { Text("https://...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("club_new_url")
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(tracks.drop(1)) { t ->
                        FilterChip(selected = track == t, onClick = { track = t }, label = { Text(t, fontSize = 11.sp) })
                    }
                }
                Button(
                    onClick = {
                        if (title.isNotBlank()) {
                            val newSession = CustomClubSession(
                                id = UUID.randomUUID().toString().take(8),
                                title = title.trim(),
                                track = track,
                                dateTimeLabel = dtLabel.trim(),
                                meetingUrl = url.trim(),
                                completed = false
                            )
                            val updated = listOf(newSession) + customSessions
                            customSessions = updated
                            saveCustomSessions(context, updated)
                            showAddSessionSheet = false
                        }
                    },
                    enabled = title.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(bottom = 16.dp).testTag("club_save_session")
                ) {
                    Text("Save Session")
                }
            }
        }
    }
}
