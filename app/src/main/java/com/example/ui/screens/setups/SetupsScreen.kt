package com.example.ui.screens.setups

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.score.OptionScoreService
import com.example.domain.analysis.SessionCalendar
import com.example.domain.options.FnoPlan
import com.example.domain.options.FnoStructure
import com.example.domain.options.FnoStructurePlan
import com.example.domain.options.OptionChainEligibility
import com.example.domain.scan.ScanSchedule
import com.example.domain.scan.ScanUniverse
import com.example.domain.score.ChainConfluenceEvaluator
import com.example.domain.score.ChainTierProposals
import com.example.domain.score.SetupBoard
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.score.TierPolicies
import com.example.domain.score.TrackedSetup
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.theme.LocalTradingColors
import com.example.ui.components.SignalSectionEmptyState
import com.example.ui.components.SignalSubTabBar
import com.example.ui.components.SignalSubTabItem
import com.example.ui.screens.signals.computePatternSetupsPerformance
import com.example.ui.theme.TradingExtendedColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class SetupsTab(val label: String) {
    SIGNALS("Signals"),
    OPEN("Open"),
    TIERS("Tiers"),
    CHAINS("Chains"),
    JOURNAL("Journal"),
    PERFORMANCE("Performance")
}

/**
 * Data Dash: purely option-chain / F&O workspace covering all 5 tiers (Trade, Intraday, Scalp,
 * Sniper, Swing), factor-level Chain Confluence, F&O Structure Plans, and scored option chains.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupsScreen(
    onOpenInstrument: (String) -> Unit = {},
    onOpenOptionChain: (String) -> Unit = {},
    onOpenChart: (symbol: String, timeframe: String) -> Unit = { _, _ -> },
    onCreateOrderFromSetup: (InstrumentDetailRoute) -> Unit = { onOpenInstrument(it.symbol) },
    strictMtfConfluence: Boolean = false,
    onToggleStrictMtf: ((Boolean) -> Unit)? = null,
    autoPaperTradeConfig: com.example.domain.strategy.AutoPaperTradeConfig? = null,
    autoTradeStatus: String? = null,
    onOpenAutoTradeSettings: (() -> Unit)? = null,
    viewModel: SetupsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SetupsTab.SIGNALS) }
    var showNotificationPrefsSheet by remember { mutableStateOf(false) }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            viewModel.updateNotificationPreferences(
                state.notificationPreferences.copy(allNotificationsEnabled = false)
            )
        }
    }

    val dataDashNotifOn = state.notificationPreferences.allNotificationsEnabled &&
        state.notificationPreferences.dataDashNotificationsEnabled

    Column(modifier = Modifier.fillMaxSize().testTag("setups_screen")) {
        SummaryStrip(state.summary)

        ScannerStatusBar(
            sessionStatusLabel = state.sessionStatusLabel,
            scanStatusLabel = state.scanStatusLabel,
            lastScanAtMillis = state.lastScanAtMillis,
            isScanning = state.isScanning,
            dataDashNotificationsEnabled = dataDashNotifOn,
            onOpenNotificationSettings = { showNotificationPrefsSheet = true },
            onScanNow = viewModel::scanNow
        )

        if (onToggleStrictMtf != null || (autoPaperTradeConfig != null && onOpenAutoTradeSettings != null)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onToggleStrictMtf != null) {
                    FilterChip(
                        selected = strictMtfConfluence,
                        onClick = { onToggleStrictMtf(!strictMtfConfluence) },
                        label = {
                            Text(if (strictMtfConfluence) "Strict MTF: ON (15m+1H)" else "Strict MTF: OFF")
                        },
                        modifier = Modifier.testTag("datadash_strict_mtf_chip")
                    )
                }
                if (autoPaperTradeConfig != null && onOpenAutoTradeSettings != null) {
                    val fnoAutoOn = autoPaperTradeConfig.isTabEnabled("FNO_DATA_DASH")
                    FilterChip(
                        selected = fnoAutoOn,
                        onClick = onOpenAutoTradeSettings,
                        label = {
                            Text(
                                if (fnoAutoOn) {
                                    "Auto Trade: ON (${autoPaperTradeConfig.minConfidenceScore}%+)"
                                } else {
                                    "Auto Paper-Trade: OFF"
                                }
                            )
                        },
                        modifier = Modifier.testTag("datadash_auto_trade_chip")
                    )
                }
                if (!autoTradeStatus.isNullOrBlank()) {
                    Text(
                        text = autoTradeStatus,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        val subTabItems = remember(state.signals.size, state.open.size, state.scores.size, state.journal.size) {
            SetupsTab.entries.map { entry ->
                val count = when (entry) {
                    SetupsTab.SIGNALS -> state.signals.size
                    SetupsTab.OPEN -> state.open.size
                    SetupsTab.TIERS -> null
                    SetupsTab.CHAINS -> state.scores.size
                    SetupsTab.JOURNAL -> state.journal.size
                    SetupsTab.PERFORMANCE -> state.journal.count { it.status.isTriggered }
                }
                SignalSubTabItem(
                    key = entry.name,
                    label = entry.label,
                    count = count,
                    testTag = "setups_tab_${entry.name.lowercase(Locale.US)}"
                )
            }
        }
        SignalSubTabBar(
            items = subTabItems,
            selectedIndex = tab.ordinal,
            onSelect = { idx -> tab = SetupsTab.entries[idx] },
            modifier = Modifier.testTag("setups_subtabs_bar")
        )

        when (tab) {
            SetupsTab.SIGNALS -> SetupSignalsTabContent(
                allSignals = state.signals,
                filteredSignals = state.filteredSignals,
                upcomingHeroZeroSignals = state.upcomingHeroZeroSignals,
                selectedFilter = state.selectedFilter,
                isScanning = state.isScanning,
                onSelectFilter = viewModel::selectFilter,
                onScanNow = viewModel::scanNow,
                onOpenInstrument = onOpenInstrument,
                onOpenOptionChain = onOpenOptionChain,
                onOpenChart = onOpenChart,
                onCreateOrder = onCreateOrderFromSetup
            )

            SetupsTab.OPEN -> SetupList(
                setups = state.open,
                quotesBySymbol = state.quotesBySymbol,
                scoresByUnderlying = state.scoresByUnderlying,
                emptyMessage = if (state.isEmpty) {
                    "No option-chain setups tracked yet. Hero Zero, Trade, Intraday, Scalp, Sniper, and Swing chain setups arm automatically while markets are open, or tap Scan Now above."
                } else {
                    "No option-chain setups open right now."
                },
                testTag = "setups_open_list",
                onOpenInstrument = onOpenInstrument
            )

            SetupsTab.TIERS -> TierList(
                rows = state.tierRows,
                signalCountByTier = state.signalCountByTier,
                onSelectTier = { tier ->
                    viewModel.selectFilter(DataDashSignalFilter.forTier(tier))
                    tab = SetupsTab.SIGNALS
                }
            )

            SetupsTab.CHAINS -> ChainList(
                scores = state.scores,
                onOpenOptionChain = onOpenOptionChain
            )

            SetupsTab.JOURNAL -> SetupList(
                setups = state.journal,
                quotesBySymbol = state.quotesBySymbol,
                scoresByUnderlying = state.scoresByUnderlying,
                emptyMessage = "No option-chain setups have closed yet.",
                testTag = "setups_journal_list",
                onOpenInstrument = onOpenInstrument
            )

            SetupsTab.PERFORMANCE -> {
                val perf = remember(state.journal) { computePatternSetupsPerformance(state.journal) }
                if (perf.triggeredCount == 0) {
                    SignalSectionEmptyState(
                        title = "No Closed Chain Performance Yet",
                        message = "Triggered F&O option-chain setups appear here once they close. No metrics are simulated.",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp)
                            .testTag("setups_performance_empty")
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().testTag("setups_performance_list"),
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item(key = "setups_perf_summary") {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "Closed Chain Setups · ${perf.triggeredCount} Trades",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Win Rate: ${String.format(Locale.US, "%.1f%%", perf.winRatePercent)} (${perf.wins}W / ${perf.losses}L / ${perf.flat}F)",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        text = "Net R: ${String.format(Locale.US, "%+.2fR", perf.netR)} · Exp: ${perf.expectancyR?.let { String.format(Locale.US, "%+.2fR", it) } ?: "—"} · PF: ${perf.profitFactor?.let { if (it.isInfinite()) "∞" else String.format(Locale.US, "%.2f", it) } ?: "—"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        items(perf.byPatternLabel, key = { "perf_${it.label}" }) { row ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(row.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${row.wins}W/${row.losses}L · ${row.hitRatePercent}% · ${String.format(Locale.US, "%+.2fR", row.netR)}",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showNotificationPrefsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showNotificationPrefsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 28.dp)
            ) {
                com.example.ui.screens.settings.NotificationPreferencesCard(
                    preferences = state.notificationPreferences,
                    onUpdatePreferences = viewModel::updateNotificationPreferences,
                    onResetDefaults = viewModel::resetNotificationPreferences,
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun ScannerStatusBar(
    sessionStatusLabel: String,
    scanStatusLabel: String?,
    lastScanAtMillis: Long?,
    isScanning: Boolean,
    dataDashNotificationsEnabled: Boolean,
    onOpenNotificationSettings: () -> Unit,
    onScanNow: () -> Unit
) {
    val colors = LocalTradingColors.current
    val now = System.currentTimeMillis()
    val timingLine = buildString {
        if (lastScanAtMillis != null) {
            append("Updated ${formatIstTimestamp(lastScanAtMillis)}")
        } else {
            append("Now ${formatIstTimeOnly(now)}")
        }
        if (ScanSchedule.shouldScan(now)) {
            val nextTick = now + ScanSchedule.millisUntilNextTick(now)
            append(" · Next ${formatIstShortTime(nextTick)}")
        }
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setups_scanner_bar"),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Radar,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = sessionStatusLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = timingLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!scanStatusLabel.isNullOrBlank()) {
                            Text(
                                text = scanStatusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = onOpenNotificationSettings,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("data_dash_notifications_button")
                ) {
                    Icon(
                        imageVector = if (dataDashNotificationsEnabled) {
                            Icons.Rounded.NotificationsActive
                        } else {
                            Icons.Rounded.NotificationsOff
                        },
                        contentDescription = "Data Dash & Notification Preferences",
                        tint = if (dataDashNotificationsEnabled) {
                            colors.bullish
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                FilledTonalButton(
                    onClick = onScanNow,
                    enabled = !isScanning,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("setups_scan_now_button")
                ) {
                    if (isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Scan now",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isScanning) "Scanning" else "Scan Now",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            HorizontalDivider(color = colors.border.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun SummaryStrip(summary: SetupBoard.Summary) {
    val colors = LocalTradingColors.current
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("setups_summary"),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // "Open" and "Live" are deliberately separate: a waiting setup has nothing at risk, and
            // showing one number would overstate exposure.
            Metric("Open", summary.openCount.toString())
            Metric("Live", summary.liveCount.toString())
            Metric(
                label = "Net",
                value = signedR(summary.tally.netR),
                color = rColor(summary.tally.netR, colors.bullish, colors.bearish)
            )
            Metric(
                label = "Expectancy",
                value = summary.expectancyR?.let { signedR(it) } ?: "—",
                color = summary.expectancyR?.let { rColor(it, colors.bullish, colors.bearish) }
            )
            Metric(
                label = "Worst open",
                value = summary.worstOpenDrawdownR?.let { signedR(it) } ?: "—",
                color = summary.worstOpenDrawdownR?.let { colors.bearish }
            )
        }
    }
}

@Composable
private fun Metric(label: String, value: String, color: Color? = null) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = color ?: MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SetupList(
    setups: List<TrackedSetup>,
    quotesBySymbol: Map<String, com.example.domain.model.Instrument>,
    scoresByUnderlying: Map<String, OptionScoreService.StoredScore>,
    emptyMessage: String,
    testTag: String,
    onOpenInstrument: (String) -> Unit
) {
    if (setups.isEmpty()) {
        EmptyState(emptyMessage)
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(testTag),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(setups, key = { it.id }) { setup ->
            val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(setup.symbol)
                ?: setup.symbol.uppercase(Locale.US)
            SetupCard(
                setup = setup,
                liveInstrument = com.example.ui.components.resolveLiveInstrument(setup.symbol, quotesBySymbol, underlying),
                chainScore = scoresByUnderlying[underlying.uppercase(Locale.US)],
                onOpenInstrument = onOpenInstrument
            )
        }
    }
}

@Composable
private fun SetupCard(
    setup: TrackedSetup,
    liveInstrument: com.example.domain.model.Instrument?,
    chainScore: OptionScoreService.StoredScore?,
    onOpenInstrument: (String) -> Unit
) {
    val colors = LocalTradingColors.current
    val segment = remember(setup.symbol) { ScanUniverse.defaultSegment(setup.symbol) }
    val livePrice = liveInstrument?.ltp?.toDouble()
    val movedToCostLive = setup.status.isOpen &&
        livePrice != null &&
        SetupsViewModel.isLiveBreakEvenReached(setup, livePrice)
    val isStopAtCost = setup.isStopAtCostOrBetter || movedToCostLive
    val effectiveStop = if (setup.status.isOpen) {
        SetupsViewModel.effectiveLiveStop(setup, livePrice)
    } else {
        setup.stop
    }
    val referencePrice = if (setup.status.isOpen) {
        livePrice ?: setup.trigger
    } else {
        setup.exitPrice ?: livePrice ?: setup.trigger
    }
    val progress = remember(setup.trigger, effectiveStop, setup.target1, referencePrice, setup.isLong) {
        com.example.ui.components.SignalProgressMath.compute(
            entry = setup.trigger,
            stop = effectiveStop,
            target = setup.target1,
            liveLtp = referencePrice,
            isLong = setup.isLong
        )
    }
    val validTill = remember(setup.id, setup.status, effectiveStop) {
        if (setup.status.isOpen) {
            com.example.ui.components.formatTierValidTill(
                tier = setup.tier,
                armedAtMillis = setup.armedAtMillis,
                triggeredAtMillis = setup.triggeredAtMillis,
                segment = segment,
                stopPrice = effectiveStop,
                isLong = setup.isLong
            )
        } else {
            setupTimingLine(setup)
        }
    }
    val confluence = remember(setup.id, setup.compositeScore, setup.strength, setup.direction, chainScore) {
        chainScore?.let {
            ChainConfluenceEvaluator.evaluate(it.chainRead(), setup.direction)
        } ?: ChainConfluenceEvaluator.evaluateFromStoredScore(
            compositeScore = setup.compositeScore,
            strength = setup.strength,
            direction = setup.direction
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setup_card_${setup.id}")
            .border(1.dp, colors.border, RoundedCornerShape(16.dp))
            .clickable { onOpenInstrument(setup.symbol) },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            com.example.ui.components.SignalLivePriceHeader(
                symbol = setup.symbol,
                subtitle = "${liveInstrument?.displayName ?: setup.title} · ${setup.tier.label}",
                liveLtpText = com.example.ui.components.formatSignalCurrencyPrice(referencePrice, segment),
                dayChangePercent = if (setup.status.isOpen) liveInstrument?.changePercent?.toDouble() else null,
                isLiveQuote = setup.status.isOpen && liveInstrument != null,
                direction = setup.direction
            )

            com.example.ui.components.SignalThesisPanel(
                headline = setup.note.ifBlank { setup.title },
                direction = setup.direction,
                convictionLabel = setup.compositeScore?.let { "${setup.tier.label} · ${if (it > 0) "+" else ""}$it" } ?: setup.tier.label,
                maxReturnPct = progress.maxReturnPct,
                validTillText = validTill,
                extraBadgeText = statusLabel(setup.status, isStopAtCost)
            )

            ChainConfluenceBanner(
                confluence = confluence,
                colors = colors
            )

            val stopLabel = when {
                setup.status == SetupStatus.AT_T1 || setup.status == SetupStatus.AT_T2 -> "Trail SL (-0.5R)"
                isStopAtCost -> "SL (Cost)"
                else -> "Stop"
            }
            val origSlSuffix = if (isStopAtCost && kotlin.math.abs(setup.initialStop - effectiveStop) > 1e-6) {
                " · Orig SL ${com.example.ui.components.formatSignalCurrencyPrice(setup.initialStop, segment)}"
            } else {
                ""
            }
            com.example.ui.components.StopEntryTargetProgressSection(
                metrics = progress,
                stopText = com.example.ui.components.formatSignalCurrencyPrice(effectiveStop, segment),
                entryText = com.example.ui.components.formatSignalCurrencyPrice(setup.trigger, segment),
                targetText = com.example.ui.components.formatSignalCurrencyPrice(setup.target1, segment),
                stopLabel = stopLabel,
                secondaryTargetsNote = "T2 ${com.example.ui.components.formatSignalCurrencyPrice(setup.target2, segment)} · " +
                    "T3 ${com.example.ui.components.formatSignalCurrencyPrice(setup.target3, segment)}$origSlSuffix"
            )

            if (setup.status.isTriggered) {
                Text(
                    text = "Best ${signedR(setup.mfe)} · worst ${signedR(setup.mae)}" +
                        if (setup.status.isOpen) "" else " · result ${signedR(setup.resultR)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = rColor(
                        if (setup.status.isOpen) setup.mfe else setup.resultR,
                        colors.bullish,
                        colors.bearish
                    )
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = setupTimingLine(setup),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun TierList(
    rows: List<SetupBoard.TierRow>,
    signalCountByTier: Map<SetupTier, Int>,
    onSelectTier: (SetupTier) -> Unit
) {
    val colors = LocalTradingColors.current
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("setups_tier_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(rows, key = { it.tier.name }) { row ->
            val signalCount = signalCountByTier[row.tier] ?: 0
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tier_row_${row.tier.name}")
                    .border(1.dp, colors.border, RoundedCornerShape(14.dp))
                    .clickable { onSelectTier(row.tier) },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = row.tier.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = ChainTierProposals.tierStrategySubtitle(row.tier),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (signalCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = "$signalCount signals",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            if (row.openCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                                ) {
                                    Text(
                                        text = "${row.openCount} open",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = TierPolicies.validityLabel(row.tier),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (row.tally.triggered == 0) {
                            "No closed trades yet"
                        } else {
                            row.tally.label
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (row.tally.triggered == 0) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            rColor(row.tally.netR, colors.bullish, colors.bearish)
                        }
                    )
                    if (row.expectancyR != null && row.hitRatePercent != null) {
                        // Both, always. A tier can win four in five and still lose money, which is
                        // exactly what a three-target ladder is prone to.
                        Text(
                            text = "Hit ${row.hitRatePercent}% · expectancy ${signedR(row.expectancyR)}/trade",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChainList(
    scores: List<com.example.data.score.OptionScoreService.StoredScore>,
    onOpenOptionChain: (String) -> Unit
) {
    if (scores.isEmpty()) {
        EmptyState("No chains scored yet. Index chains are read every scan cycle.")
        return
    }
    val colors = LocalTradingColors.current
    val now = System.currentTimeMillis()
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("setups_chain_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(scores, key = { it.underlying }) { score ->
            Card(
                onClick = { onOpenOptionChain(score.underlying) },
                modifier = Modifier.fillMaxWidth().testTag("chain_row_${score.underlying}"),
                colors = CardDefaults.cardColors(containerColor = colors.cardElevated)
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = score.underlying,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${score.score} · ${score.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = rColor(score.score.toDouble(), colors.bullish, colors.bearish)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "PCR ${"%.2f".format(Locale.US, score.pcr)} · " +
                            "support ${score.support?.let { price(it) } ?: "—"} · " +
                            "resistance ${score.resistance?.let { price(it) } ?: "—"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Strength ${score.strength} · ${score.daysToExpiry}d to expiry",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    // Two horizons rather than one, because the structure genuinely differs
                    // between them and the difference is the whole point: the same read on a
                    // chain expiring tomorrow is a long option for an hour and a futures
                    // position for a week, since an option held past its own expiry is time
                    // bought and not used.
                    val segment = remember(score.underlying) {
                        ScanUniverse.defaultSegment(score.underlying)
                    }
                    val sessionMinutes = remember(segment) {
                        SessionCalendar.regularSessionMinutes(segment)
                    }
                    val read = remember(score) { score.chainRead() }
                    val activeTierLabels = remember(read, segment) {
                        ChainTierProposals.proposeAll(read, segment)
                            .filterValues { it != null }
                            .keys
                            .joinToString(" · ") { it.label }
                    }
                    if (activeTierLabels.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Chain tiers: $activeTierLabels",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (score.breakdown.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = score.breakdown,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    StructureLine(
                        "Intraday",
                        FnoStructurePlan.plan(
                            read,
                            TierPolicies[SetupTier.INTRADAY].holdHorizonMinutes(sessionMinutes),
                            sessionMinutes
                        ),
                        colors
                    )
                    StructureLine(
                        "Positional",
                        FnoStructurePlan.plan(
                            read,
                            TierPolicies[SetupTier.SWING].holdHorizonMinutes(sessionMinutes),
                            sessionMinutes
                        ),
                        colors
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = if (score.isStale(now)) colors.amber else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = buildString {
                                append("Updated ${formatIstTimestamp(score.updatedAtMillis)}")
                                if (score.isStale(now)) {
                                    append(" · ${minutesAgo(score.ageMillis(now))}m ago")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (score.isStale(now)) colors.amber else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (score.missingFactors.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "No reading for ${score.missingFactors.joinToString(", ")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/**
 * One line of F&O structure advice.
 *
 * Shows the cover ratio alongside the structure on purpose. "Futures" with no number next to it
 * reads as an arbitrary preference; "Futures · decay cover 1.1x" says the option was considered and
 * rejected, and by how much.
 */
@Composable
private fun StructureLine(horizon: String, plan: FnoPlan, colors: TradingExtendedColors) {
    val detail = when {
        plan.structure == FnoStructure.NONE -> plan.structure.label
        plan.structure == FnoStructure.LONG_OPTION && plan.optionStrike != null && plan.optionType != null -> {
            val strikeText = if (plan.optionStrike == plan.optionStrike.toLong().toDouble()) {
                plan.optionStrike.toLong().toString()
            } else {
                price(plan.optionStrike)
            }
            "Buy $strikeText ${plan.optionType}"
        }
        plan.structure == FnoStructure.LONG_OPTION && plan.optionType != null ->
            "Buy ATM ${plan.optionType}"
        plan.shortStrike != null && plan.longStrike != null ->
            "${plan.structure.label} ${price(plan.shortStrike)}/${price(plan.longStrike)}"
        plan.direction > 0 -> "${plan.structure.label} · long"
        else -> "${plan.structure.label} · short"
    }
    val cover = if (plan.decayCover.isFinite()) {
        " · cover ${"%.1f".format(Locale.US, plan.decayCover)}x"
    } else {
        ""
    }
    Text(
        text = "$horizon: $detail$cover",
        style = MaterialTheme.typography.labelSmall,
        color = when {
            plan.structure == FnoStructure.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
            plan.direction > 0 -> colors.bullish
            else -> colors.bearish
        }
    )
}

@Composable
private fun EmptyState(message: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp).testTag("setups_empty"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ------------------------------------------------------------------ formatting

private fun price(value: Double): String = String.format(Locale.US, "%,.2f", value)

private fun signedR(value: Double): String = String.format(Locale.US, "%+.2fR", value)

private fun minutesAgo(ageMillis: Long): Long = ageMillis / 60_000L

private fun rColor(value: Double, bullish: Color, bearish: Color): Color = when {
    value > 0.0 -> bullish
    value < 0.0 -> bearish
    else -> bullish
}

/** " — agrees" / " — disagrees" / "" when the chain has no opinion at this conviction. */
private fun chainNote(score: Int, direction: Int): String =
    when (com.example.domain.score.SetupProposals.chainAgreement(score, direction)) {
        true -> " — agrees"
        false -> " — disagrees"
        null -> ""
    }

private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
private val IST_TIME_SEC_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)
private val IST_TIME_SHORT_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)
private val IST_DATE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH)

internal fun formatIstTimestamp(millis: Long, nowMillis: Long = System.currentTimeMillis()): String {
    if (millis <= 0L) return "—"
    val ts = Instant.ofEpochMilli(millis).atZone(IST_ZONE)
    val today = Instant.ofEpochMilli(nowMillis).atZone(IST_ZONE).toLocalDate()
    return if (ts.toLocalDate() == today) {
        "${ts.format(IST_TIME_SEC_FMT)} IST"
    } else {
        "${ts.format(IST_DATE_TIME_FMT)} IST"
    }
}

private fun formatIstTimeOnly(millis: Long): String =
    "${Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(IST_TIME_SEC_FMT)} IST"

private fun formatIstShortTime(millis: Long): String =
    "${Instant.ofEpochMilli(millis).atZone(IST_ZONE).format(IST_TIME_SHORT_FMT)} IST"

private fun setupTimingLine(setup: TrackedSetup): String = buildString {
    append("Armed ${formatIstTimestamp(setup.armedAtMillis)}")
    val trigStr = setup.triggeredAtMillis?.let { formatIstTimestamp(it) }
    val beStr = setup.breakEvenAtMillis?.let { formatIstTimestamp(it) }
    val closeStr = setup.closedAtMillis?.let { formatIstTimestamp(it) }
    trigStr?.let { append(" · Triggered $it") }
    if (beStr != null) {
        if (beStr == trigStr) append(" · SL to cost (at fill)") else append(" · SL to cost $beStr")
    }
    if (closeStr != null) {
        if (closeStr == trigStr) append(" · Closed same bar") else append(" · Closed $closeStr")
    }
}

private fun statusLabel(status: SetupStatus, isStopAtCost: Boolean = false): String = when (status) {
    SetupStatus.WAITING -> "Waiting"
    SetupStatus.ACTIVE -> if (isStopAtCost) "SL at Cost" else "In trade"
    SetupStatus.AT_T1 -> "T1 · Trail 0.5R"
    SetupStatus.AT_T2 -> "T2 · Trail 0.5R"
    SetupStatus.WIN -> "Win"
    SetupStatus.STOPPED_AT_T1 -> "Trail SL (post-T2)"
    SetupStatus.STOPPED_AT_COST -> "Trail SL / Cost"
    SetupStatus.LOSS -> "Loss"
    SetupStatus.TIME -> "Time exit"
    SetupStatus.EXPIRED -> "Expired"
    SetupStatus.INVALIDATED -> "Invalidated"
    SetupStatus.CANCELLED -> "Cancelled"
}
