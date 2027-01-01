package com.example.ui.screens.signals.zonex

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.zonex.ZonexCategory
import com.example.domain.zonex.ZonexDataFreshness
import com.example.domain.zonex.ZonexEvaluationEngine
import com.example.domain.zonex.ZonexFeatureDirectory
import com.example.domain.zonex.ZonexFeatureGroup
import com.example.domain.zonex.ZonexLanguage
import com.example.domain.zonex.ZonexLevel
import com.example.domain.zonex.ZonexPreset
import com.example.domain.zonex.ZonexScannerCatalog
import com.example.domain.zonex.ZonexStudyGuideCatalog
import com.example.domain.zonex.ZonexTimeframe
import com.example.domain.zonex.ZonexView
import com.example.domain.zonex.ZonexWatchlist
import com.example.ui.theme.LocalTradingColors

fun LazyListScope.zonexSavedScannersItems(
    state: ZonexUiState,
    viewModel: ZonexViewModel
) {
    val saved = state.persisted.savedScans.sortedBy { it.displayName.lowercase() }
    item(key = "saved_header") {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("★ My Saved Scanners Workspace", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Run any saved scan in 1 click, launch in a new parallel tab, or edit Watchlist / Timeframe / Preset in-place.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = { viewModel.saveCurrentScan() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Save Current Wizard Setup")
                }
            }
        }
    }

    items(saved, key = { it.id }) { scan ->
        var editing by remember(scan.id) { mutableStateOf(false) }
        val sc = ZonexScannerCatalog.byId(scan.scannerId)
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(scan.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "#${scan.scannerId} ${sc.shortName} · ${scan.watchlist.label} · ${scan.timeframe.label} · ${scan.preset.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { viewModel.deleteSavedScan(scan.id) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete saved scan")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = { viewModel.runSavedScan(scan, inNewTab = false) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Run")
                    }
                    OutlinedButton(onClick = { viewModel.runSavedScan(scan, inNewTab = true) }, modifier = Modifier.weight(1f)) {
                        Text("↗ New Tab", maxLines = 1)
                    }
                    OutlinedButton(onClick = { editing = !editing }) {
                        Text(if (editing) "Done" else "Modify")
                    }
                }
                if (editing) {
                    // Sky-Blue Modify Bar for in-place editing
                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("In-Place Modify Bar", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                ZonexTimeframe.entries.forEach { tf ->
                                    FilterChip(
                                        selected = scan.timeframe == tf,
                                        onClick = { viewModel.updateSavedScan(scan.copy(timeframe = tf)) },
                                        label = { Text(tf.label) }
                                    )
                                }
                            }
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                ZonexWatchlist.entries.forEach { wl ->
                                    FilterChip(
                                        selected = scan.watchlist == wl,
                                        onClick = { viewModel.updateSavedScan(scan.copy(watchlist = wl)) },
                                        label = { Text(wl.label) }
                                    )
                                }
                            }
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                ZonexPreset.entries.forEach { p ->
                                    FilterChip(
                                        selected = scan.preset == p,
                                        onClick = { viewModel.updateSavedScan(scan.copy(preset = p)) },
                                        label = { Text(p.label) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

fun LazyListScope.zonexFavouritesItems(
    state: ZonexUiState,
    viewModel: ZonexViewModel,
    onOpenInAppChart: (String, String) -> Unit,
    onExportCsv: (String, String) -> Unit
) {
    val favs = state.persisted.favouriteSnapshots
    item(key = "fav_header") {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("★ Favourite Stock Chart Snapshots (${favs.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text("Pinned OHLC levels & candle snapshots saved permanently.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(
                    onClick = { onExportCsv("zonex_favourites.csv", ZonexEvaluationEngine.exportFavouritesCsv(favs)) },
                    enabled = favs.isNotEmpty()
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = "Export CSV", modifier = Modifier.size(16.dp))
                }
            }
        }
    }
    if (favs.isEmpty()) {
        item(key = "fav_empty") {
            EmptyNoteCard("Tap ☆ on any matched Stock Chart Card in Results to pin its snapshot permanently here.")
        }
    }
    items(favs, key = { it.id }) { snap ->
        ZonexMatchCard(
            result = snap.result,
            isFavourite = true,
            onToggleFav = { viewModel.removeFavourite(snap.id) },
            onViewLarge = { viewModel.openViewLarge(favs.map { it.result }, favs.indexOf(snap)) },
            onOpenInAppChart = onOpenInAppChart
        )
    }
}

fun LazyListScope.zonexAlertsItems(
    state: ZonexUiState,
    viewModel: ZonexViewModel
) {
    val pbCfg = state.persisted.pullbackAlertConfig
    item(key = "alerts_pullback") {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("🎯 Pullback Monitor Alert Schedule", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Configure Daily EOD (${pbCfg.eodTimeIst} IST) and Live Market Hours Periodic Check (${pbCfg.periodicWindowLabel}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Daily EOD Pullback Check (${pbCfg.eodTimeIst} IST)", style = MaterialTheme.typography.bodySmall)
                    Switch(
                        checked = pbCfg.eodEnabled,
                        onCheckedChange = { viewModel.updatePullbackAlertConfig(pbCfg.copy(eodEnabled = it)) }
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Market Hours Periodic (Every ${pbCfg.periodicIntervalMinutes}m)", style = MaterialTheme.typography.bodySmall)
                    Switch(
                        checked = pbCfg.periodicEnabled,
                        onCheckedChange = { viewModel.updatePullbackAlertConfig(pbCfg.copy(periodicEnabled = it)) }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(15, 30, 60).forEach { min ->
                        FilterChip(
                            selected = pbCfg.periodicIntervalMinutes == min,
                            onClick = { viewModel.updatePullbackAlertConfig(pbCfg.copy(periodicIntervalMinutes = min)) },
                            label = { Text("${min}m") }
                        )
                    }
                }
                Button(onClick = viewModel::sendPullbackAlertNow, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("▶ Run & Preview Pullback Alert Now")
                }
                Text("Status: ${pbCfg.lastStatusNote}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    item(key = "alerts_saved_title") {
        Text("★ Favourite Scans — Per-Scan Schedule (Auto-Saves)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }

    items(state.persisted.savedScans, key = { "al_${it.id}" }) { scan ->
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(scan.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        Text("${scan.timeframe.label} · ${scan.watchlist.label} · IST ${scan.alertTimeIst}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = scan.alertEnabled,
                        onCheckedChange = { viewModel.updateSavedScan(scan.copy(alertEnabled = it)) }
                    )
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = scan.alertOnCandleClose,
                        onClick = { viewModel.updateSavedScan(scan.copy(alertOnCandleClose = !scan.alertOnCandleClose)) },
                        label = { Text("Candle Close +2s") }
                    )
                    FilterChip(
                        selected = scan.alertOnlyIfMatches,
                        onClick = { viewModel.updateSavedScan(scan.copy(alertOnlyIfMatches = !scan.alertOnlyIfMatches)) },
                        label = { Text("Only if matches > 0") }
                    )
                    listOf("09:30", "12:00", "15:20", "15:40").forEach { t ->
                        FilterChip(
                            selected = scan.alertTimeIst == t,
                            onClick = { viewModel.updateSavedScan(scan.copy(alertTimeIst = t)) },
                            label = { Text(t) }
                        )
                    }
                }
            }
        }
    }
}

fun LazyListScope.zonexDataStatusItems(
    state: ZonexUiState,
    viewModel: ZonexViewModel,
    onPickCsvFile: () -> Unit
) {
    item(key = "data_header") {
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("📡 Data Status, Watchlists & Pre-Fetch", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Active cache: ${state.totalCachedSymbols} symbols on ${state.session.selectedWatchlist.label} · ${state.session.selectedTimeframe.label}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ZonexWatchlist.entries.forEach { wl ->
                        FilterChip(
                            selected = state.session.selectedWatchlist == wl,
                            onClick = { viewModel.selectWatchlist(wl); viewModel.refreshDataStatus() },
                            label = { Text(wl.label) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = viewModel::refreshDataStatus, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Pre-Fetch / Check")
                    }
                    OutlinedButton(onClick = onPickCsvFile, modifier = Modifier.weight(1f).testTag("zonex_import_csv")) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import CSV")
                    }
                }
                if (state.isRefreshingData) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                val fresh = state.dataFreshnessRows.count { it.status == ZonexDataFreshness.FRESH }
                val partial = state.dataFreshnessRows.count { it.status == ZonexDataFreshness.PARTIAL }
                val stale = state.dataFreshnessRows.count { it.status == ZonexDataFreshness.STALE }
                val miss = state.dataFreshnessRows.count { it.status == ZonexDataFreshness.MISSING }
                Text(
                    "Fresh: $fresh · Partial: $partial · Stale: $stale · Missing: $miss",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
                if (state.persisted.customCsvSymbols.isNotEmpty()) {
                    Text(
                        "Custom CSV list: ${state.persisted.customCsvSymbols.size} symbols loaded",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }

    items(state.dataFreshnessRows.take(80), key = { "${it.symbol}_${it.timeframe}" }) { row ->
        val trading = LocalTradingColors.current
        val (bg, fg) = when (row.status) {
            ZonexDataFreshness.FRESH -> trading.bullishContainer to trading.bullish
            ZonexDataFreshness.PARTIAL -> trading.amberContainer to trading.amber
            ZonexDataFreshness.STALE, ZonexDataFreshness.MISSING -> trading.bearishContainer to trading.bearish
        }
        Card(shape = RoundedCornerShape(10.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(row.symbol, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                    Text(row.note, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(shape = RoundedCornerShape(6.dp), color = bg) {
                    Text(row.status.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = fg, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
        }
    }
}

fun LazyListScope.zonexAllScannersGuideItems(
    lang: ZonexLanguage,
    query: String,
    onQueryChange: (String) -> Unit,
    selectedCategory: ZonexCategory,
    onCategoryChange: (ZonexCategory) -> Unit,
    favouriteScannerIds: Set<Int>,
    favouritesOnly: Boolean,
    onToggleFavouritesOnly: () -> Unit,
    advancedExpanded: Boolean,
    onToggleAdvanced: () -> Unit,
    onToggleFavouriteScanner: (Int) -> Unit,
    onOpenStudyGuide: (Int) -> Unit,
    onLaunchScanner: (Int) -> Unit
) {
    val baseList = ZonexScannerCatalog.filterBy(selectedCategory, null, query)
    val list = if (favouritesOnly) baseList.filter { it.id in favouriteScannerIds } else baseList
    val basicList = list.filter { it.level == ZonexLevel.BASIC }
    val advList = list.filter { it.level == ZonexLevel.ADVANCED }
    val showAdv = advancedExpanded || query.isNotBlank() || favouritesOnly

    item(key = "guide_hdr") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "📘 All 77 Scanners Explanation & 4-Point Study Guide",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text("Search scanner rule, #id, or keyword…") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("zonex_guide_search")
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = favouritesOnly,
                    onClick = onToggleFavouritesOnly,
                    label = { Text("★ Favourites (${favouriteScannerIds.size})") },
                    modifier = Modifier.testTag("zonex_guide_fav_filter")
                )
                ZonexCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = !favouritesOnly && selectedCategory == cat,
                        onClick = {
                            if (favouritesOnly) onToggleFavouritesOnly()
                            onCategoryChange(cat)
                        },
                        label = { Text("${cat.label} (${ZonexScannerCatalog.countFor(cat)})") }
                    )
                }
            }
        }
    }

    if (list.isEmpty()) {
        item(key = "guide_empty") {
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Text(
                    text = if (favouritesOnly) "No favourite scanners yet. Tap ☆ on any scanner to pin it here."
                    else "No scanners match your search.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }
    }

    if (basicList.isNotEmpty()) {
        item(key = "guide_hdr_basic") {
            Text(
                "Basic Scanners (${basicList.size})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        items(basicList, key = { "g_basic_${it.id}" }) { sc ->
            ZonexGuideScannerCard(
                sc = sc,
                lang = lang,
                isFavourite = sc.id in favouriteScannerIds,
                onToggleFav = { onToggleFavouriteScanner(sc.id) },
                onOpenGuide = { onOpenStudyGuide(sc.id) },
                onLaunch = { onLaunchScanner(sc.id) }
            )
        }
    }

    if (advList.isNotEmpty()) {
        item(key = "guide_hdr_adv_toggle") {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleAdvanced() }
                    .testTag("zonex_guide_adv_accordion")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "⚡ Advanced Scanners / एडवांस्ड स्कैनर्स (${advList.size}) — ${if (showAdv) "Collapse" else "Tap to Expand"}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Icon(
                        imageVector = if (showAdv) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null
                    )
                }
            }
        }
        if (showAdv) {
            items(advList, key = { "g_adv_${it.id}" }) { sc ->
                ZonexGuideScannerCard(
                    sc = sc,
                    lang = lang,
                    isFavourite = sc.id in favouriteScannerIds,
                    onToggleFav = { onToggleFavouriteScanner(sc.id) },
                    onOpenGuide = { onOpenStudyGuide(sc.id) },
                    onLaunch = { onLaunchScanner(sc.id) }
                )
            }
        }
    }
}

@Composable
private fun ZonexGuideScannerCard(
    sc: com.example.domain.zonex.ZonexScannerDef,
    lang: ZonexLanguage,
    isFavourite: Boolean,
    onToggleFav: () -> Unit,
    onOpenGuide: () -> Unit,
    onLaunch: () -> Unit
) {
    val guide = remember(sc.id) { ZonexStudyGuideCatalog.forScanner(sc.id) }
    val trading = LocalTradingColors.current
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "#${sc.id} ${sc.name}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                sc.level.label,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest
                        ) {
                            Text(
                                sc.setupTag,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onToggleFav,
                    modifier = Modifier.testTag("zonex_guide_fav_${sc.id}")
                ) {
                    Icon(
                        imageVector = if (isFavourite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (isFavourite) "Remove from favourite scanners" else "Add to favourite scanners",
                        tint = if (isFavourite) trading.amber else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (lang != ZonexLanguage.HI) {
                Text(guide.setupOverview, style = MaterialTheme.typography.bodySmall)
            }
            if (lang != ZonexLanguage.EN) {
                Text(
                    sc.hindiSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            ZonexSetupDiagram(sc.diagramType, guide.diagramTopLabel, guide.diagramBottomLabel)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenGuide,
                    modifier = Modifier.weight(1.25f).testTag("zonex_open_study_guide_${sc.id}")
                ) {
                    Text("📖 Pattern Study Guide →", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                Button(
                    onClick = onLaunch,
                    modifier = Modifier.weight(0.85f)
                ) {
                    Text("Launch", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }
}

fun LazyListScope.zonexDirectoryItems(
    lang: ZonexLanguage,
    query: String,
    onQueryChange: (String) -> Unit,
    group: ZonexFeatureGroup,
    onGroupChange: (ZonexFeatureGroup) -> Unit,
    onOpenView: (ZonexView) -> Unit
) {
    val q = query.trim().lowercase()
    val filtered = ZonexFeatureDirectory.allFeatures.filter { f ->
        (group == ZonexFeatureGroup.ALL || f.group == group) &&
            (q.isEmpty() || f.titleEn.lowercase().contains(q) || f.titleHi.contains(q) || f.descEn.lowercase().contains(q))
    }
    item(key = "dir_hdr") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("✨ Complete Zonex Directory (${ZonexFeatureDirectory.allFeatures.size} Features)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text("Search feature (Pullback, ATR, View Large…)") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ZonexFeatureGroup.entries.forEach { g ->
                    val cnt = if (g == ZonexFeatureGroup.ALL) ZonexFeatureDirectory.allFeatures.size
                    else ZonexFeatureDirectory.allFeatures.count { it.group == g }
                    FilterChip(
                        selected = group == g,
                        onClick = { onGroupChange(g) },
                        label = { Text("${g.label} ($cnt)") }
                    )
                }
            }
        }
    }
    items(filtered, key = { it.id }) { feat ->
        Card(
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (lang == ZonexLanguage.HI) feat.titleHi else feat.titleEn,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(shape = RoundedCornerShape(6.dp), color = if (feat.isDirectOpen) LocalTradingColors.current.bullishContainer else LocalTradingColors.current.amberContainer) {
                        Text(
                            text = if (feat.isDirectOpen) "Direct" else "Guide",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (feat.isDirectOpen) LocalTradingColors.current.bullish else LocalTradingColors.current.amber,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (lang != ZonexLanguage.HI) Text(feat.descEn, style = MaterialTheme.typography.bodySmall)
                if (lang != ZonexLanguage.EN) Text(feat.descHi, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider()
                Text(
                    "📍 ${if (lang == ZonexLanguage.HI) feat.locationHi else feat.locationEn}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                feat.targetView?.let { tv ->
                    OutlinedButton(onClick = { onOpenView(tv) }) {
                        Text(feat.actionLabel, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
