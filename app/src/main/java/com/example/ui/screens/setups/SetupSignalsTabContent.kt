package com.example.ui.screens.setups

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.OrderSide
import com.example.domain.options.FnoPlan
import com.example.domain.options.FnoStructure
import com.example.domain.options.HeroZeroPlan
import com.example.domain.score.ChainConfluenceSummary
import com.example.domain.score.ConfluenceAlignment
import com.example.domain.score.SetupStatus
import com.example.domain.score.SetupTier
import com.example.domain.signal.SignalStopManager
import com.example.domain.signal.Timeframe
import com.example.ui.components.SignalLivePriceHeader
import com.example.ui.components.SignalProgressMath
import com.example.ui.components.SignalThesisPanel
import com.example.ui.components.StopEntryTargetProgressSection
import com.example.ui.components.formatSignalCurrencyPrice
import com.example.ui.navigation.InstrumentDetailRoute
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.TradingExtendedColors
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun SetupSignalsTabContent(
    allSignals: List<DataDashSignalItem>,
    filteredSignals: List<DataDashSignalItem>,
    upcomingHeroZeroSignals: List<DataDashSignalItem> = emptyList(),
    selectedFilter: DataDashSignalFilter,
    isScanning: Boolean,
    onSelectFilter: (DataDashSignalFilter) -> Unit,
    onScanNow: () -> Unit,
    onOpenInstrument: (symbol: String) -> Unit,
    onOpenOptionChain: (underlying: String) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onCreateOrder: (InstrumentDetailRoute) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Filter chips: All | Hero Zero | Trade | Intraday | Scalp | Sniper | Swing | Buy Option | Futures | Credit Spread
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DataDashSignalFilter.entries.forEach { filter ->
                val liveCount = allSignals.count { it.matches(filter) }
                val count = if (filter == DataDashSignalFilter.HERO_ZERO && liveCount == 0) {
                    upcomingHeroZeroSignals.size
                } else {
                    liveCount
                }
                FilterChip(
                    selected = selectedFilter == filter,
                    onClick = { onSelectFilter(filter) },
                    label = { Text("${filter.label} ($count)") },
                    modifier = Modifier.testTag("setups_signal_filter_${filter.name.lowercase(Locale.US)}")
                )
            }
        }

        val displayedSignals = if (filteredSignals.isEmpty() && selectedFilter == DataDashSignalFilter.HERO_ZERO) {
            upcomingHeroZeroSignals
        } else {
            filteredSignals
        }

        if (displayedSignals.isEmpty()) {
            SignalsEmptyState(
                hasFilter = selectedFilter != DataDashSignalFilter.ALL,
                filterLabel = selectedFilter.label,
                isScanning = isScanning,
                onClearFilter = { onSelectFilter(DataDashSignalFilter.ALL) },
                onScanNow = onScanNow
            )
            return
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("setups_signals_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(displayedSignals, key = { it.id }) { item ->
                DataDashSignalCard(
                    item = item,
                    onOpenInstrument = onOpenInstrument,
                    onOpenOptionChain = onOpenOptionChain,
                    onOpenChart = onOpenChart,
                    onCreateOrder = onCreateOrder
                )
            }
        }
    }
}

@Composable
private fun SignalsEmptyState(
    hasFilter: Boolean,
    filterLabel: String,
    isScanning: Boolean,
    onClearFilter: () -> Unit,
    onScanNow: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp)
            .testTag("setups_signals_empty"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Rounded.Hub,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(40.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (hasFilter) {
                "No $filterLabel signals right now"
            } else {
                "No option-chain signals yet"
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (hasFilter) {
                "Switch back to All to inspect every Hero Zero, Trade, Intraday, Scalp, Sniper, Swing, and F&O Structure Plan signal."
            } else {
                "Hero Zero (0d DTE), Trade, Intraday, Scalp, Sniper, Swing setups and actionable F&O Structure Plans generate automatically as option chains are scored during open market hours."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))
        if (hasFilter) {
            OutlinedButton(
                onClick = onClearFilter,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("setups_signals_clear_filter_button")
            ) {
                Text("Show All Signals")
            }
        } else {
            Button(
                onClick = onScanNow,
                enabled = !isScanning,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("setups_signals_empty_scan_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Scan option chains",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(if (isScanning) "Scanning…" else "Scan Now")
            }
        }
    }
}

@Composable
private fun DataDashSignalCard(
    item: DataDashSignalItem,
    onOpenInstrument: (symbol: String) -> Unit,
    onOpenOptionChain: (underlying: String) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit,
    onCreateOrder: (InstrumentDetailRoute) -> Unit
) {
    val colors = LocalTradingColors.current
    val accentColor = when {
        item.direction > 0 -> colors.bullish
        item.direction < 0 -> colors.bearish
        else -> colors.amber
    }
    val timeText = remember(item.timestampMillis) { formatIstTimestamp(item.timestampMillis) }
    val displayPrice = item.liveLtp ?: item.spotPrice ?: item.triggerPrice
    val displayPriceText = displayPrice?.let { formatSignalCurrencyPrice(it, item.segment) } ?: "—"
    val tierTag = item.tier?.label ?: "F&O Plan"

    val subtitle = remember(item.instrumentName, item.underlying, tierTag, item.pcr) {
        buildString {
            append(item.instrumentName?.takeIf { it.isNotBlank() } ?: "${item.underlying} Chain")
            append(" · ")
            append(tierTag)
            item.pcr?.let { append(" · PCR ${String.format(Locale.US, "%.2f", it)}") }
        }
    }

    val isLong = item.direction >= 0
    val ladderProgress = if (item.triggerPrice != null && item.stopLoss != null && item.target1 != null) {
        SignalProgressMath.compute(
            entry = item.triggerPrice,
            stop = item.stopLoss,
            target = item.target1,
            liveLtp = item.liveLtp ?: item.spotPrice ?: item.triggerPrice,
            isLong = isLong
        )
    } else {
        null
    }

    val wallProgress = if (ladderProgress == null && item.spotPrice != null && item.supportWall != null && item.resistanceWall != null) {
        val stop = if (isLong) item.supportWall else item.resistanceWall
        val target = if (isLong) item.resistanceWall else item.supportWall
        SignalProgressMath.compute(
            entry = item.spotPrice,
            stop = stop,
            target = target,
            liveLtp = item.liveLtp ?: item.spotPrice,
            isLong = isLong
        )
    } else {
        null
    }

    val activeMetrics = ladderProgress ?: wallProgress
    val convictionPill = buildString {
        append(tierTag)
        item.chainScore?.let { append(" · ${if (it > 0) "+" else ""}$it") }
    }
    val statusBadge = item.trackedStatus?.let { trackedStatusLabel(it, item.isStopAtCost) }
        ?: if (item.isHeroZero && (item.daysToExpiry ?: 0) > 0) {
            "${item.daysToExpiry}d DTE"
        } else if (item.tier != null) {
            "Chain ${item.tier.label}"
        } else {
            item.daysToExpiry?.let { "${it}d DTE" }
        }

    Card(
        onClick = { onOpenInstrument(item.symbol) },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("setup_signal_card_${item.id}"),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (item.isTracked) accentColor.copy(alpha = 0.45f) else colors.border
        ),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Live Header: Symbol + Tier/PCR Subtitle + Live LTP + Day Change %
            SignalLivePriceHeader(
                symbol = item.symbol,
                subtitle = subtitle,
                liveLtpText = displayPriceText,
                dayChangePercent = item.dayChangePercent,
                isLiveQuote = item.liveLtp != null,
                direction = item.direction
            )

            // 2. Soft Thesis Box: Headline + Direction / Tier & Score / Max Return pills + Valid Till
            SignalThesisPanel(
                headline = item.headline,
                direction = item.direction,
                convictionLabel = convictionPill,
                maxReturnPct = activeMetrics?.maxReturnPct,
                validTillText = item.validTillText,
                extraBadgeText = statusBadge
            )

            // 3. Option-Chain Confluence Strip (Alignment, Factor Agreement, Wall Context)
            ChainConfluenceBanner(
                confluence = item.chainConfluence,
                colors = colors
            )

            // 4. Center-Zero Stop — Entry — Target Live Progress Track
            if (ladderProgress != null && item.triggerPrice != null && item.stopLoss != null && item.target1 != null) {
                val baseStop = item.initialStopLoss ?: item.stopLoss
                val risk = abs(item.triggerPrice - baseStop)
                val rrText = if (risk > 0.0 && item.target3 != null) {
                    " · R:R 1:${String.format(Locale.US, "%.1f", abs(item.target3 - item.triggerPrice) / risk)}"
                } else {
                    ""
                }
                val origSlText = if (item.isStopAtCost && item.initialStopLoss != null &&
                    abs(item.initialStopLoss - item.stopLoss) > 1e-6
                ) {
                    " · Orig SL ${formatSignalCurrencyPrice(item.initialStopLoss, item.segment)}"
                } else {
                    ""
                }
                val hz = item.heroZeroPlan
                val t2t3 = buildString {
                    if (hz != null) {
                        append("2x ${formatSignalCurrencyPrice(hz.target2Spot, item.segment)}")
                        append(" · 3x ${formatSignalCurrencyPrice(hz.target3Spot, item.segment)}")
                        append(" · 4x ${formatSignalCurrencyPrice(hz.target4Spot, item.segment)}")
                        append(" · 5x ${formatSignalCurrencyPrice(hz.target5Spot, item.segment)}")
                    } else {
                        item.target2?.let { append("T2 ${formatSignalCurrencyPrice(it, item.segment)}") }
                        item.target3?.let {
                            if (isNotEmpty()) append(" · ")
                            append("T3 ${formatSignalCurrencyPrice(it, item.segment)}")
                        }
                    }
                    append(rrText)
                    append(origSlText)
                }
                val isTrailingLive = item.trackedStatus == SetupStatus.AT_T1 ||
                    item.trackedStatus == SetupStatus.AT_T2 ||
                    (item.trackedStatus == SetupStatus.ACTIVE &&
                        item.direction * (item.stopLoss - item.triggerPrice) > 1e-6)
                val stopLabel = when {
                    isTrailingLive -> "Trail SL (-0.5R)"
                    item.isStopAtCost -> "SL (Cost)"
                    else -> "Stop"
                }
                StopEntryTargetProgressSection(
                    metrics = ladderProgress,
                    stopText = formatSignalCurrencyPrice(item.stopLoss, item.segment),
                    entryText = formatSignalCurrencyPrice(item.triggerPrice, item.segment),
                    targetText = formatSignalCurrencyPrice(item.target1, item.segment),
                    stopLabel = stopLabel,
                    targetLabel = if (hz != null) "T1 (1x)" else "Target 1",
                    secondaryTargetsNote = t2t3.ifBlank { null }
                )
            } else if (wallProgress != null && item.spotPrice != null && item.supportWall != null && item.resistanceWall != null) {
                val stopVal = if (isLong) item.supportWall else item.resistanceWall
                val targetVal = if (isLong) item.resistanceWall else item.supportWall
                StopEntryTargetProgressSection(
                    metrics = wallProgress,
                    stopText = formatSignalCurrencyPrice(stopVal, item.segment),
                    entryText = formatSignalCurrencyPrice(item.spotPrice, item.segment),
                    targetText = formatSignalCurrencyPrice(targetVal, item.segment),
                    stopLabel = if (isLong) "Put Wall" else "Call Wall",
                    entryLabel = "Spot",
                    targetLabel = if (isLong) "Call Wall" else "Put Wall",
                    secondaryTargetsNote = item.maxPain?.let {
                        "Max Pain ${formatSignalCurrencyPrice(it, item.segment)}"
                    }
                )
            }

            // 5. F&O Structure Plan section (Tier-matched + Intraday & Positional)
            if (item.heroZeroPlan != null || item.tierPlan != null || item.intradayPlan != null || item.positionalPlan != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, colors.border.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (item.tier != null) {
                                    "F&O Structure Plan · ${item.tier.label}"
                                } else {
                                    "F&O Structure Plan"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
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
                                    text = timeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (item.heroZeroPlan != null) {
                            HeroZeroPlanRow(
                                plan = item.heroZeroPlan,
                                segment = item.segment,
                                colors = colors
                            )
                        } else if (item.tier != null && item.tierPlan != null) {
                            FnoPlanRow(horizon = item.tier.label, plan = item.tierPlan, colors = colors)
                            // Show the alternate horizon when its structure differs (e.g., Buy Option vs Futures).
                            val altHorizon = if (item.tier == SetupTier.SWING || item.tier == SetupTier.TRADE) {
                                "Intraday" to item.intradayPlan
                            } else {
                                "Positional" to item.positionalPlan
                            }
                            val (altLabel, altPlan) = altHorizon
                            if (altPlan != null && altPlan.structure != item.tierPlan.structure) {
                                FnoPlanRow(horizon = altLabel, plan = altPlan, colors = colors)
                            }
                        } else {
                            item.intradayPlan?.let { plan ->
                                FnoPlanRow(horizon = "Intraday", plan = plan, colors = colors)
                            }
                            item.positionalPlan?.let { plan ->
                                FnoPlanRow(horizon = "Positional", plan = plan, colors = colors)
                            }
                        }
                    }
                }
            }

            // 5b. Armed / Triggered / SL-to-cost IST timing line (matching Data Dash Open tab)
            val timingLine = remember(
                item.armedAtMillis,
                item.triggeredAtMillis,
                item.breakEvenAtMillis
            ) {
                SignalStopManager.formatTimingLine(
                    armedAtMillis = item.armedAtMillis,
                    triggeredAtMillis = item.triggeredAtMillis,
                    breakEvenAtMillis = item.breakEvenAtMillis
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("setup_signal_timing_${item.id}"),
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
                    text = timingLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(color = colors.border.copy(alpha = 0.55f))

            // 6. Actions: Option Chain, Chart, Trade
            val chartTimeframe = when (item.tier) {
                SetupTier.SCALP, SetupTier.HERO_ZERO -> Timeframe.M5.name
                SetupTier.INTRADAY, SetupTier.SNIPER -> Timeframe.M15.name
                SetupTier.TRADE -> Timeframe.H1.name
                SetupTier.SWING -> Timeframe.D1.name
                null -> Timeframe.M15.name
            }
            val defaultProduct = when (item.tier) {
                SetupTier.SWING, SetupTier.TRADE -> "CARRY_FORWARD"
                else -> "INTRADAY"
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onOpenOptionChain(item.underlying) },
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("setup_signal_chain_${item.id}"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GridOn,
                        contentDescription = "Open option chain for ${item.underlying}",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Chain", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = { onOpenChart(item.symbol, chartTimeframe) },
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("setup_signal_chart_${item.id}"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CandlestickChart,
                        contentDescription = "Open chart for ${item.symbol}",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Chart", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                Button(
                    onClick = {
                        val side = if (item.direction < 0) OrderSide.SELL.name else OrderSide.BUY.name
                        onCreateOrder(
                            InstrumentDetailRoute(
                                symbol = item.symbol,
                                prefillSide = side,
                                prefillEntry = (item.triggerPrice ?: item.liveLtp ?: item.spotPrice)
                                    ?.let { String.format(Locale.US, "%.2f", it) },
                                prefillSl = item.stopLoss?.let { String.format(Locale.US, "%.2f", it) },
                                prefillTarget = item.target1?.let { String.format(Locale.US, "%.2f", it) },
                                prefillProduct = defaultProduct
                            )
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                    modifier = Modifier
                        .weight(1.1f)
                        .minimumInteractiveComponentSize()
                        .testTag("setup_signal_trade_${item.id}"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoGraph,
                        contentDescription = "Trade ${item.symbol}",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Trade", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun ChainConfluenceBanner(
    confluence: ChainConfluenceSummary,
    colors: TradingExtendedColors,
    modifier: Modifier = Modifier
) {
    if (confluence.alignment == ConfluenceAlignment.UNAVAILABLE) return
    val toneColor = when (confluence.alignment) {
        ConfluenceAlignment.AGREES -> colors.bullish
        ConfluenceAlignment.DISAGREES -> colors.bearish
        ConfluenceAlignment.NEUTRAL -> colors.amber
        ConfluenceAlignment.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val icon = when (confluence.alignment) {
        ConfluenceAlignment.AGREES -> Icons.Rounded.CheckCircle
        ConfluenceAlignment.DISAGREES -> Icons.Rounded.WarningAmber
        ConfluenceAlignment.NEUTRAL, ConfluenceAlignment.UNAVAILABLE -> Icons.Rounded.Info
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = toneColor.copy(alpha = 0.09f),
        border = BorderStroke(1.dp, toneColor.copy(alpha = 0.28f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = confluence.alignment.label,
                    tint = toneColor,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = confluence.badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = toneColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (confluence.factorDetails.isNotBlank()) {
                Text(
                    text = confluence.factorDetails,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (confluence.wallContext.isNotBlank()) {
                Text(
                    text = confluence.wallContext,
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
private fun FnoPlanRow(
    horizon: String,
    plan: FnoPlan,
    colors: TradingExtendedColors
) {
    val planColor = when {
        plan.structure == FnoStructure.NONE -> MaterialTheme.colorScheme.onSurfaceVariant
        plan.direction > 0 -> colors.bullish
        else -> colors.bearish
    }
    val headline = when {
        plan.structure == FnoStructure.NONE -> plan.structure.label
        plan.structure == FnoStructure.LONG_OPTION && plan.optionStrike != null && plan.optionType != null -> {
            val strikeText = if (plan.optionStrike == plan.optionStrike.toLong().toDouble()) {
                plan.optionStrike.toLong().toString()
            } else {
                formatPrice(plan.optionStrike)
            }
            "Buy $strikeText ${plan.optionType}"
        }
        plan.structure == FnoStructure.LONG_OPTION && plan.optionType != null ->
            "Buy ATM ${plan.optionType}"
        plan.shortStrike != null && plan.longStrike != null ->
            "${plan.structure.label} ${formatPrice(plan.shortStrike)}/${formatPrice(plan.longStrike)}"
        plan.direction > 0 -> "${plan.structure.label} · Long"
        else -> "${plan.structure.label} · Short"
    }
    val cover = if (plan.decayCover.isFinite()) {
        " · cover ${String.format(Locale.US, "%.1f", plan.decayCover)}x"
    } else {
        ""
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "$horizon: $headline$cover",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = planColor
        )
        if (plan.rationale.isNotBlank()) {
            Text(
                text = plan.rationale,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HeroZeroPlanRow(
    plan: HeroZeroPlan,
    segment: com.example.domain.model.MarketSegment,
    colors: TradingExtendedColors
) {
    val planColor = if (plan.isBullish) colors.bullish else colors.bearish
    val estOtm = formatSignalCurrencyPrice(plan.estimatedOptionPremium, segment)
    val t1x = formatSignalCurrencyPrice(plan.target1xPremium, segment)
    val t2x = formatSignalCurrencyPrice(plan.target2xPremium, segment)
    val t3x = formatSignalCurrencyPrice(plan.target3xPremium, segment)
    val t4x = formatSignalCurrencyPrice(plan.target4xPremium, segment)
    val t5x = formatSignalCurrencyPrice(plan.target5xPremium, segment)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = "Hero Zero: ${plan.contractLabel} · Est. $estOtm",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = planColor
        )
        Text(
            text = "Ladder: 1x $t1x · 2x $t2x · 3x $t3x · 4x $t4x · 5x $t5x",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = "${plan.catalyst} · ${plan.exitRule}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatPrice(value: Double): String = String.format(Locale.US, "%,.2f", value)

private fun trackedStatusLabel(status: SetupStatus, isStopAtCost: Boolean = false): String = when (status) {
    SetupStatus.WAITING -> "Waiting"
    SetupStatus.ACTIVE -> if (isStopAtCost) "SL at Cost" else "In trade"
    SetupStatus.AT_T1 -> "T1 · Trail 0.5R"
    SetupStatus.AT_T2 -> "T2 · Trail 0.5R"
    else -> status.name
}
