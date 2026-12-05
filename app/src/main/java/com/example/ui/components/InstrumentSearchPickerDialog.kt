package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.feed.live.AngelScripSearchResult
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import kotlinx.coroutines.delay
import java.math.BigDecimal
import java.util.Locale

/**
 * Reusable full-universe + live exchange/global searchable instrument picker dialog.
 *
 * Replaces fixed/truncated dropdown menus across Multi-Chart, Workspaces, Spread Chart,
 * GoCharting, and Lipi Studio so users can search across ALL local instruments (no cap),
 * search live NSE/BSE/F&O/MCX/US/Crypto/Forex instruments remotely, or add any custom ticker.
 */
@Composable
fun InstrumentSearchPickerDialog(
    title: String,
    instruments: List<Instrument>,
    selectedSymbol: String? = null,
    liveSearchResults: List<AngelScripSearchResult> = emptyList(),
    isLiveSearching: Boolean = false,
    addingToken: String? = null,
    onRemoteSearch: ((query: String, segment: MarketSegment?) -> Unit)? = null,
    onSelectInstrument: (Instrument) -> Unit,
    onSelectLiveResult: ((AngelScripSearchResult) -> Unit)? = null,
    onAddCustomSymbol: ((symbol: String, segment: MarketSegment) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    var query by remember { mutableStateOf("") }
    var selectedSegment by remember { mutableStateOf<MarketSegment?>(null) }

    LaunchedEffect(query, selectedSegment, onRemoteSearch) {
        if (onRemoteSearch != null) {
            val trimmed = query.trim()
            if (trimmed.length >= 2) {
                delay(260L)
                onRemoteSearch(trimmed, selectedSegment)
            } else {
                onRemoteSearch("", selectedSegment)
            }
        }
    }

    val filteredLocal = remember(instruments, query, selectedSegment) {
        val q = query.trim()
        val matching = instruments.filter { inst ->
            val segOk = selectedSegment == null || inst.segment == selectedSegment
            val textOk = q.isBlank() ||
                inst.symbol.contains(q, ignoreCase = true) ||
                inst.displayName.contains(q, ignoreCase = true) ||
                inst.segment.label.contains(q, ignoreCase = true) ||
                inst.type.fullLabel.contains(q, ignoreCase = true) ||
                inst.type.shortLabel.contains(q, ignoreCase = true)
            segOk && textOk
        }
        if (q.isBlank()) {
            matching
        } else {
            matching.sortedWith(
                compareBy<Instrument>(
                    { !it.symbol.equals(q, ignoreCase = true) },
                    { !it.symbol.startsWith(q, ignoreCase = true) },
                    { !it.displayName.startsWith(q, ignoreCase = true) },
                    { it.symbol }
                )
            )
        }
    }

    val localSymbolSet = remember(instruments) {
        instruments.map { it.symbol.uppercase(Locale.US) }.toHashSet()
    }

    val dedupedLiveResults = remember(liveSearchResults, localSymbolSet, selectedSegment) {
        liveSearchResults.filter { res ->
            val segOk = selectedSegment == null || res.segment == selectedSegment
            segOk && res.symbol.uppercase(Locale.US) !in localSymbolSet
        }
    }

    val cleanQueryUpper = remember(query) {
        query.trim().uppercase(Locale.US).replace(" ", "")
    }
    val hasExactLocalMatch = remember(cleanQueryUpper, localSymbolSet) {
        cleanQueryUpper.isNotEmpty() && cleanQueryUpper in localSymbolSet
    }
    val inferredCustomSegment = remember(cleanQueryUpper, selectedSegment) {
        selectedSegment ?: inferSegmentFromQuery(cleanQueryUpper)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 520.dp)
                .heightIn(max = 640.dp)
                .testTag("instrument_search_picker_dialog"),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, tradingColors.border),
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${filteredLocal.size} of ${instruments.size} instruments • Live exchange search",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("instrument_picker_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close instrument picker"
                        )
                    }
                }

                // Search Box
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = {
                        Text(
                            text = "Search any symbol (INFY, NIFTY, NVDA, SOLUSDT...)",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "Search instruments"
                        )
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(
                                onClick = { query = "" },
                                modifier = Modifier.testTag("instrument_picker_clear_search")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear search"
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("instrument_picker_search_input")
                )

                // Segment Filter Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = selectedSegment == null,
                        onClick = { selectedSegment = null },
                        label = { Text("All (${instruments.size})", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("instrument_picker_segment_all"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        )
                    )
                    MarketSegment.entries.forEach { seg ->
                        FilterChip(
                            selected = selectedSegment == seg,
                            onClick = { selectedSegment = if (selectedSegment == seg) null else seg },
                            label = { Text(seg.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("instrument_picker_segment_${seg.name.lowercase()}"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }

                HorizontalDivider(color = tradingColors.border)

                // Results list (ALL local instruments + Live Remote Search + Custom Symbol fallback)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 220.dp, max = 410.dp)
                        .testTag("instrument_picker_results_list"),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (filteredLocal.isNotEmpty()) {
                        items(filteredLocal, key = { "local_${it.symbol}" }) { inst ->
                            val isSelected = selectedSymbol != null && inst.symbol.equals(selectedSymbol, ignoreCase = true)
                            val changePct = computeDayChangePct(inst)
                            val isPositive = changePct >= 0.0

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                },
                                border = if (isSelected) {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                } else {
                                    null
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clickable { onSelectInstrument(inst) }
                                    .testTag("instrument_picker_item_${inst.symbol}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = inst.symbol,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            SegmentBadge(segment = inst.segment)
                                            if (isSelected) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = "Currently selected",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${inst.displayName} • ${inst.type.shortLabel}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Spacer(Modifier.width(8.dp))

                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = formatPickerPrice(inst.ltp, inst.segment),
                                            style = MonoPriceSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = String.format(Locale.US, "%+.2f%%", changePct),
                                            style = MonoPriceSmall,
                                            fontSize = 10.sp,
                                            color = if (isPositive) tradingColors.bullish else tradingColors.bearish
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Live remote exchange/global search section
                    if (query.trim().length >= 2 && (isLiveSearching || dedupedLiveResults.isNotEmpty())) {
                        item(key = "remote_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 8.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Public,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (isLiveSearching) {
                                        "SEARCHING EXCHANGES & GLOBAL MARKETS..."
                                    } else {
                                        "EXCHANGE & GLOBAL MATCHES (${dedupedLiveResults.size})"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isLiveSearching) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp
                                    )
                                }
                            }
                        }

                        if (onSelectLiveResult != null) {
                            items(dedupedLiveResults, key = { "live_${it.exchange}_${it.symbolToken}" }) { res ->
                                val isAdding = addingToken == res.symbolToken
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, tradingColors.border),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .clickable(enabled = addingToken == null) {
                                            onSelectLiveResult(res)
                                        }
                                        .testTag("instrument_picker_live_${res.symbol}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = res.symbol,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                SegmentBadge(segment = res.segment)
                                            }
                                            Text(
                                                text = buildString {
                                                    append(res.displayName)
                                                    if (!res.expiryLabel.isNullOrBlank()) {
                                                        append(" • Exp ${res.expiryLabel}")
                                                    }
                                                    if (res.lotSize > 1) {
                                                        append(" • Lot ${res.lotSize}")
                                                    }
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        Spacer(Modifier.width(8.dp))

                                        if (isAdding) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp
                                            )
                                        } else {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Add,
                                                        contentDescription = "Add and select ${res.symbol}",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Text(
                                                        text = "Add",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Direct custom ticker fallback so any symbol can always be added even offline
                    if (onAddCustomSymbol != null && cleanQueryUpper.length >= 2 && !hasExactLocalMatch) {
                        item(key = "custom_add_row") {
                            Spacer(Modifier.height(4.dp))
                            OutlinedButton(
                                onClick = { onAddCustomSymbol(cleanQueryUpper, inferredCustomSegment) },
                                enabled = addingToken == null,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("instrument_picker_add_custom_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "Add custom symbol $cleanQueryUpper",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Add & Select \"$cleanQueryUpper\" (${inferredCustomSegment.label})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (filteredLocal.isEmpty() && !isLiveSearching && dedupedLiveResults.isEmpty() && cleanQueryUpper.length < 2) {
                        item(key = "empty_hint") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "No instruments in this segment yet. Type 2+ characters to search live exchanges.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun inferSegmentFromQuery(cleanUpper: String): MarketSegment {
    return when {
        cleanUpper.endsWith("USDT") || cleanUpper.endsWith("BTC") || cleanUpper.endsWith("ETH") -> MarketSegment.CRYPTO
        cleanUpper.startsWith("BSE:") -> MarketSegment.BSE
        cleanUpper.length == 6 && cleanUpper.all { it.isLetter() } &&
            (cleanUpper.contains("USD") || cleanUpper.contains("EUR") || cleanUpper.contains("GBP") || cleanUpper.contains("JPY") || cleanUpper.contains("INR")) -> MarketSegment.FOREX
        cleanUpper.contains("GOLD") || cleanUpper.contains("SILVER") || cleanUpper.contains("CRUDE") ||
            cleanUpper.contains("NATURALGAS") || cleanUpper.contains("COPPER") -> MarketSegment.MCX
        else -> MarketSegment.NSE
    }
}

private fun computeDayChangePct(inst: Instrument): Double {
    val prev = inst.previousClose.toDouble()
    if (prev <= 0.0) return 0.0
    return ((inst.ltp.toDouble() - prev) / prev) * 100.0
}

private fun formatPickerPrice(price: BigDecimal, segment: MarketSegment): String {
    val d = price.toDouble()
    val prefix = if (segment.isUsdDenominated) "$" else "₹"
    return when {
        segment == MarketSegment.FOREX -> String.format(Locale.US, "%.4f", d)
        d >= 1000.0 -> String.format(Locale.US, "%s%,.2f", prefix, d)
        d >= 1.0 -> String.format(Locale.US, "%s%.2f", prefix, d)
        else -> String.format(Locale.US, "%s%.4f", prefix, d)
    }
}
