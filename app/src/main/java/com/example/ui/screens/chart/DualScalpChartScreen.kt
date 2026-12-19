package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.chart.SpotAlignmentStatus
import com.example.domain.chart.TrendEmaState
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import com.example.domain.pattern.TradeSide
import com.example.domain.signal.Timeframe
import com.example.ui.components.LiveFloatingPnlPill
import com.example.ui.components.SetPriceAlertDialog
import com.example.ui.theme.LocalTradingColors
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

private val DUAL_SCALP_TIMEFRAMES = listOf(
    Timeframe.M1,
    Timeframe.M3,
    Timeframe.M5,
    Timeframe.M15
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DualScalpChartScreen(
    onBack: () -> Unit,
    viewModel: DualScalpChartViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val colors = LocalTradingColors.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showAlertMenu by remember { mutableStateOf(false) }
    var alertTargetIsOption by remember { mutableStateOf<Boolean?>(null) }

    val activeAlertCount = remember(state.spotPriceAlerts, state.optionPriceAlerts) {
        state.spotPriceAlerts.count { it.isActive } + state.optionPriceAlerts.count { it.isActive }
    }
    val spotAlertLines = remember(
        state.spotPriceAlerts,
        state.spotSymbol,
        state.spotInstrument?.segment,
        state.recentlyCrossedAlertIds
    ) {
        buildChartPriceAlertLines(
            alerts = state.spotPriceAlerts,
            symbol = state.spotSymbol,
            segment = state.spotInstrument?.segment ?: MarketSegment.NSE,
            recentlyCrossedIds = state.recentlyCrossedAlertIds
        )
    }
    val optionAlertSymbol = state.selectedLeg?.tradingSymbol.orEmpty()
    val optionAlertLines = remember(
        state.optionPriceAlerts,
        optionAlertSymbol,
        state.optionInstrument?.segment,
        state.recentlyCrossedAlertIds
    ) {
        buildChartPriceAlertLines(
            alerts = state.optionPriceAlerts,
            symbol = optionAlertSymbol,
            segment = state.optionInstrument?.segment ?: MarketSegment.NSE,
            recentlyCrossedIds = state.recentlyCrossedAlertIds
        )
    }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Dual Scalp",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = (if (state.isSeededFallback) colors.amber else colors.bullish).copy(alpha = 0.16f)
                        ) {
                            Text(
                                text = if (state.isSeededFallback) "SEEDED" else "LIVE",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (state.isSeededFallback) colors.amber else colors.bullish,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("dual_scalp_back_btn")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    Box {
                        IconButton(
                            onClick = {
                                if (state.optionInstrument != null || state.selectedLeg != null) {
                                    showAlertMenu = true
                                } else {
                                    alertTargetIsOption = false
                                }
                            },
                            modifier = Modifier.testTag("dual_scalp_price_alert_btn")
                        ) {
                            Icon(
                                imageVector = if (activeAlertCount > 0) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone,
                                contentDescription = "Manage Spot and Option price alerts",
                                tint = if (activeAlertCount > 0) colors.amber else MaterialTheme.colorScheme.onSurface
                            )
                        }
                        DropdownMenu(
                            expanded = showAlertMenu,
                            onDismissRequest = { showAlertMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Spot Alert (${state.spotSymbol})") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.NotificationsActive, contentDescription = null)
                                },
                                onClick = {
                                    showAlertMenu = false
                                    alertTargetIsOption = false
                                },
                                modifier = Modifier.testTag("dual_scalp_alert_menu_spot")
                            )
                            DropdownMenuItem(
                                text = { Text("Option Alert (${state.selectedLeg?.tradingSymbol ?: "Contract"})") },
                                leadingIcon = {
                                    Icon(Icons.Rounded.NotificationsActive, contentDescription = null)
                                },
                                onClick = {
                                    showAlertMenu = false
                                    alertTargetIsOption = true
                                },
                                modifier = Modifier.testTag("dual_scalp_alert_menu_option")
                            )
                        }
                    }
                    IconButton(
                        onClick = viewModel::refreshAll,
                        modifier = Modifier.testTag("dual_scalp_refresh_btn")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Spot and Option Chain")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            DualScalpExecutionDock(
                state = state,
                onSelectRiskPreset = viewModel::selectRiskPreset,
                onDecrementLots = viewModel::decrementLots,
                onIncrementLots = viewModel::incrementLots,
                onApplyRiskLots = viewModel::applyRiskSizedLots,
                onQuickScalpOrder = viewModel::quickScalpOrder,
                onExitOption = viewModel::exitOpenOptionPosition,
                onPartialBookHalf = viewModel::partialBookHalfOptionPosition,
                onToggleOrRatchetTsl = viewModel::toggleOrRatchetTrailingSl,
                onVirtualReplayBuy = viewModel::virtualReplayBuyOption,
                onVirtualReplayExit = viewModel::virtualReplayCloseOption
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            LiveFloatingPnlPill(modifier = Modifier.fillMaxWidth())
            if (state.isLoadingChain) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            // Row 1: Spot Index + Synced Timeframe selectors
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SPOT_INDEX_SYMBOLS.forEach { sym ->
                    FilterChip(
                        selected = state.spotSymbol == sym,
                        onClick = { viewModel.selectSpotSymbol(sym) },
                        label = { Text(sym, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("dual_scalp_spot_${sym.lowercase(Locale.US)}")
                    )
                }
                Spacer(Modifier.width(4.dp))
                DUAL_SCALP_TIMEFRAMES.forEach { tf ->
                    FilterChip(
                        selected = state.timeframe == tf,
                        onClick = { viewModel.selectTimeframe(tf) },
                        label = { Text(tf.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("dual_scalp_tf_${tf.label}")
                    )
                }
            }

            // Row 2: CE/PE + Strike Offset + Contract Quote pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OptionType.entries.forEach { optType ->
                    val isSelected = state.optionType == optType
                    val accent = if (optType == OptionType.CE) colors.bullish else colors.bearish
                    FilterChip(
                        selected = isSelected,
                        onClick = { viewModel.selectOptionType(optType) },
                        label = {
                            Text(
                                text = optType.name,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accent.copy(alpha = 0.18f),
                            selectedLabelColor = accent
                        ),
                        modifier = Modifier.testTag("dual_scalp_type_${optType.name.lowercase(Locale.US)}")
                    )
                }
                StrikeOffsetPreset.entries.forEach { offset ->
                    FilterChip(
                        selected = state.selectedCustomOptionSymbol == null && state.strikeOffset == offset,
                        onClick = { viewModel.selectStrikeOffset(offset) },
                        label = { Text(offset.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("dual_scalp_strike_${offset.name.lowercase(Locale.US)}")
                    )
                }
                val hasOteZone = state.spotOteEvaluation != null || state.optionOteEvaluation != null
                FilterChip(
                    selected = state.showOteFib,
                    onClick = viewModel::toggleOteFib,
                    label = {
                        Text(
                            text = if (hasOteZone) "OTE Fib •" else "OTE Fib",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    modifier = Modifier.testTag("dual_scalp_ote_toggle")
                )
                FilterChip(
                    selected = state.showRange26,
                    onClick = viewModel::toggleRange26,
                    label = { Text("2.6 Range", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("dual_scalp_range26_toggle")
                )
                FilterChip(
                    selected = state.isReplayActive,
                    onClick = viewModel::toggleReplayMode,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = "Toggle Synced Bar Replay",
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (state.isReplayActive) "Exit Replay" else "Replay",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    modifier = Modifier.testTag("dual_scalp_replay_toggle")
                )
                FilterChip(
                    selected = activeAlertCount > 0,
                    onClick = {
                        if (state.optionInstrument != null || state.selectedLeg != null) {
                            showAlertMenu = true
                        } else {
                            alertTargetIsOption = false
                        }
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (activeAlertCount > 0) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone,
                            contentDescription = "Manage price alerts",
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = if (activeAlertCount > 0) "Alerts ($activeAlertCount)" else "Alert",
                            style = MaterialTheme.typography.labelSmall
                        )
                    },
                    modifier = Modifier.testTag("dual_scalp_alert_chip")
                )
            }

            if (state.watchlistOptionSymbols.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Watchlist Opts:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    state.watchlistOptionSymbols.forEach { optInst ->
                        val isPicked = state.selectedCustomOptionSymbol.equals(optInst.symbol, ignoreCase = true)
                        FilterChip(
                            selected = isPicked,
                            onClick = {
                                viewModel.selectCustomWatchlistOption(if (isPicked) null else optInst.symbol)
                            },
                            label = {
                                Text(
                                    text = "${optInst.symbol} (${RiskMath.formatPrice(optInst.ltp, optInst.segment)})",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            modifier = Modifier.testTag("dual_scalp_custom_opt_${optInst.symbol}")
                        )
                    }
                }
            }

            if (state.isReplayActive) {
                DualScalpReplayStrip(
                    state = state,
                    onStepBack = viewModel::replayStepBack,
                    onTogglePlay = viewModel::replayTogglePlay,
                    onStepForward = viewModel::replayStepForward,
                    onCycleSpeed = viewModel::cycleReplaySpeed,
                    onJumpToLive = viewModel::replayJumpToLive,
                    onResetVirtual = viewModel::virtualReplayReset
                )
            }

            // Pivot Room-to-Move Clearance Banner
            state.pivotRoomWarning?.let { warn ->
                val bannerColor = if (warn.isTight) colors.amber else colors.bullish
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = bannerColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dual_scalp_pivot_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (warn.isTight) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = "Tight pivot room",
                                tint = colors.amber,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        val statusText = if (warn.isTight) {
                            "Tight Room to ${warn.wallLabel}: ${String.format(Locale.US, "%.1f", warn.distancePoints)} pts (${String.format(Locale.US, "%.1f", warn.wallPrice)})"
                        } else {
                            "Room Clear to ${warn.wallLabel}: +${String.format(Locale.US, "%.1f", warn.distancePoints)} pts (${String.format(Locale.US, "%.1f", warn.wallPrice)})"
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = bannerColor,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            ChartAlertCrossedBanner(
                event = state.triggeredAlertBanner,
                onRearm = viewModel::rearmPriceAlert,
                onDismiss = viewModel::clearTriggeredAlertBanner
            )

            // Responsive Dual Chart Panes: vertical split on compact phones, side-by-side on wide screens
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val isWide = maxWidth >= 700.dp
                if (isWide) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SpotPaneCard(
                            state = state,
                            alertLines = spotAlertLines,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                        OptionPaneCard(
                            state = state,
                            alertLines = optionAlertLines,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SpotPaneCard(
                            state = state,
                            alertLines = spotAlertLines,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                        OptionPaneCard(
                            state = state,
                            alertLines = optionAlertLines,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                    }
                }
            }
        }
    }

    alertTargetIsOption?.let { isOption ->
        val spotSeg = if (state.spotSymbol == "SENSEX") MarketSegment.BSE else MarketSegment.NSE
        val spotFallbackPx = BigDecimal.valueOf(
            state.spotCandles.lastOrNull()?.close?.takeIf { it > 0.0 } ?: 24000.0
        ).setScale(2, RoundingMode.HALF_UP)
        val spotInst = state.spotInstrument ?: Instrument(
            symbol = state.spotSymbol,
            displayName = state.spotSymbol,
            segment = spotSeg,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = BigDecimal("0.05"),
            ltp = spotFallbackPx,
            previousClose = spotFallbackPx,
            dayHigh = spotFallbackPx,
            dayLow = spotFallbackPx,
            volume = 0L
        )
        val dialogInst = if (isOption) {
            state.optionInstrument ?: spotInst
        } else {
            spotInst
        }
        val dialogAlerts = if (isOption && state.optionInstrument != null) {
            state.optionPriceAlerts
        } else {
            state.spotPriceAlerts
        }
        SetPriceAlertDialog(
            instrument = dialogInst,
            existingAlerts = dialogAlerts,
            hasNotificationPermission = state.hasNotificationPermission,
            onCreateAlert = { targetPrice, condition, note ->
                viewModel.createPriceAlert(dialogInst, targetPrice, condition, note)
            },
            onDeleteAlert = viewModel::deletePriceAlert,
            onRearmAlert = viewModel::rearmPriceAlert,
            onDismiss = { alertTargetIsOption = null }
        )
    }
}

@Composable
private fun SpotPaneCard(
    state: DualScalpChartUiState,
    alertLines: List<ChartPriceAlertLine>,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val emaState = state.spotTtc?.hud?.currentEmaState
    val emaLabel = when (emaState) {
        TrendEmaState.BULLISH_BLUE -> "11 EMA BULL"
        TrendEmaState.RECOVERY_GREEN -> "11 EMA RECOV"
        TrendEmaState.BEARISH_RED -> "11 EMA BEAR"
        null -> "11 EMA"
    }
    val emaColor = when (emaState) {
        TrendEmaState.BULLISH_BLUE -> MaterialTheme.colorScheme.primary
        TrendEmaState.RECOVERY_GREEN -> colors.bullish
        TrendEmaState.BEARISH_RED -> colors.bearish
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val spotPrice = state.spotInstrument?.ltp?.toDouble()
        ?: state.spotCandles.lastOrNull()?.close
        ?: 0.0

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier.testTag("dual_scalp_spot_pane")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "SPOT · ${state.spotSymbol} (${String.format(Locale.US, "%.2f", spotPrice)})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                val spotOteBadge = if (state.showOteFib) {
                    state.spotOteEvaluation?.let { ote ->
                        val sideShort = if (ote.side == TradeSide.LONG) "BULL" else "BEAR"
                        " · OTE $sideShort"
                    }.orEmpty()
                } else ""
                Text(
                    text = "$emaLabel · VWAP · Cam$spotOteBadge",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = emaColor
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                NativeFinancialChartCanvas(
                    candles = state.spotCandles,
                    isDarkTheme = state.isDarkTheme,
                    symbol = state.spotSymbol,
                    timeframeLabel = state.timeframe.label,
                    showHud = false,
                    showVolume = false,
                    camarillaLevels = state.spotCamarilla,
                    trendikaterrTtc = state.spotTtc,
                    vwapSeries = state.spotVwap,
                    showVwap = true,
                    oteEvaluation = if (state.showOteFib) state.spotOteEvaluation else null,
                    range26Result = if (state.showRange26) state.spotRange26 else null,
                    priceAlertLines = alertLines,
                    enableLivePulse = !state.isReplayActive,
                    fitContentSignal = state.fitSignal,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun OptionPaneCard(
    state: DualScalpChartUiState,
    alertLines: List<ChartPriceAlertLine>,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val leg = state.selectedLeg
    val legLtp = state.optionInstrument?.ltp ?: leg?.ltp ?: BigDecimal.ZERO
    val spotStatus = state.optionTtc?.hud?.spotStatus
    val alignColor = when (spotStatus) {
        SpotAlignmentStatus.ALIGNED -> colors.bullish
        SpotAlignmentStatus.BLOCKED -> colors.bearish
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier.testTag("dual_scalp_option_pane")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val contractTitle = leg?.let {
                    "${state.spotSymbol} ${it.strikePrice.stripTrailingZeros().toPlainString()} ${it.optionType.name} @ ${RiskMath.formatPrice(legLtp, it.segment)}"
                } ?: "Loading Option Contract..."
                Text(
                    text = contractTitle,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                val optOteBadge = if (state.showOteFib) {
                    state.optionOteEvaluation?.let { " · OTE 0.705" }.orEmpty()
                } else ""
                Text(
                    text = "Spot: ${spotStatus?.label ?: "--"}$optOteBadge",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = alignColor
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                NativeFinancialChartCanvas(
                    candles = state.optionCandles,
                    isDarkTheme = state.isDarkTheme,
                    symbol = leg?.tradingSymbol ?: "${state.spotSymbol}_OPT",
                    timeframeLabel = state.timeframe.label,
                    showHud = false,
                    showVolume = true,
                    trendikaterrTtc = state.optionTtc,
                    vwapSeries = state.optionVwap,
                    showVwap = true,
                    oteEvaluation = if (state.showOteFib) state.optionOteEvaluation else null,
                    range26Result = if (state.showRange26) state.optionRange26 else null,
                    tradeLines = state.optionTradeLines,
                    priceAlertLines = alertLines,
                    enableLivePulse = !state.isReplayActive,
                    fitContentSignal = state.fitSignal,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
internal fun DualScalpExecutionDock(
    state: DualScalpChartUiState,
    onSelectRiskPreset: (ScalpSlTargetPreset) -> Unit,
    onDecrementLots: () -> Unit,
    onIncrementLots: () -> Unit,
    onApplyRiskLots: () -> Unit,
    onQuickScalpOrder: (OptionType) -> Unit,
    onExitOption: () -> Unit,
    onPartialBookHalf: () -> Unit = {},
    onToggleOrRatchetTsl: () -> Unit = {},
    onVirtualReplayBuy: () -> Unit = {},
    onVirtualReplayExit: () -> Unit = {}
) {
    val colors = LocalTradingColors.current
    val leg = state.selectedLeg
    val ceLeg = state.ceLeg
    val peLeg = state.peLeg
    val qty = state.lots * (leg?.lotSize ?: ceLeg?.lotSize ?: peLeg?.lotSize ?: 1).coerceAtLeast(1)
    val ceQty = state.lots * (ceLeg?.lotSize ?: leg?.lotSize ?: 1).coerceAtLeast(1)
    val peQty = state.lots * (peLeg?.lotSize ?: leg?.lotSize ?: 1).coerceAtLeast(1)
    val guardrailBlocked = state.guardrailStatus.isLocked

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (guardrailBlocked) {
                Text(
                    text = state.guardrailStatus.primaryReason ?: "Daily risk guardrail active",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.bearish,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("dual_scalp_guardrail_banner")
                )
            }

            // SL/Target presets + Risk-sized lots chip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ScalpSlTargetPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = state.riskPreset == preset,
                        onClick = { onSelectRiskPreset(preset) },
                        label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("dual_scalp_preset_${preset.name.lowercase(Locale.US)}")
                    )
                }
                AssistChip(
                    onClick = onApplyRiskLots,
                    label = {
                        Text(
                            text = "Risk ${state.suggestedRiskLots}L",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    modifier = Modifier.testTag("dual_scalp_use_risk_lots_btn")
                )
            }

            // Lots stepper + Exit button (when position open)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, colors.border)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onDecrementLots,
                            modifier = Modifier.testTag("dual_scalp_lots_minus")
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = "Decrease lots")
                        }
                        Text(
                            text = "${state.lots}L ($qty)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        IconButton(
                            onClick = onIncrementLots,
                            modifier = Modifier.testTag("dual_scalp_lots_plus")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Increase lots")
                        }
                    }
                }

                val openPos = state.openPosition
                val virtualOpen = state.optionReplayState.virtualTrade.openPosition
                if (state.isReplayActive) {
                    if (virtualOpen != null) {
                        Button(
                            onClick = onVirtualReplayExit,
                            colors = ButtonDefaults.buttonColors(containerColor = colors.bearish),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("dual_scalp_virtual_exit_btn")
                        ) {
                            Text("EXIT VIRTUAL", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else {
                        Button(
                            onClick = onVirtualReplayBuy,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("dual_scalp_virtual_buy_btn")
                        ) {
                            Text("REPLAY BUY OPT", fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                } else if (openPos != null) {
                    val canPartial = (openPos.quantity / openPos.lotSize.coerceAtLeast(1)) >= 2 ||
                        (openPos.lotSize <= 1 && openPos.quantity >= 2)
                    AssistChip(
                        onClick = onToggleOrRatchetTsl,
                        label = {
                            Text(
                                text = if (openPos.isTslEnabled) "TSL Ratchet" else "Arm TSL",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (openPos.isTslEnabled) colors.bullish else MaterialTheme.colorScheme.primary
                            )
                        },
                        modifier = Modifier.testTag("dual_scalp_tsl_btn")
                    )
                    if (canPartial) {
                        AssistChip(
                            onClick = onPartialBookHalf,
                            enabled = !state.isSubmittingOrder,
                            label = {
                                Text(
                                    text = "Book 50%",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.amber
                                )
                            },
                            modifier = Modifier.testTag("dual_scalp_partial_exit_btn")
                        )
                    }
                    Button(
                        onClick = onExitOption,
                        enabled = !state.isSubmittingOrder,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.bearish),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("dual_scalp_exit_btn")
                    ) {
                        Text(
                            text = "EXIT ${openPos.quantity}",
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    val oteHint = if (state.showOteFib && state.spotOteEvaluation != null) {
                        val side = if (state.spotOteEvaluation.side == TradeSide.LONG) "BULL OTE" else "BEAR OTE"
                        "Signal: $side • 1-Click Ready"
                    } else {
                        "SL ${state.riskPreset.label}"
                    }
                    Text(
                        text = oteHint,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 1-Click CE & PE Scalp Order Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val ceStrikeText = ceLeg?.strikePrice?.stripTrailingZeros()?.toPlainString() ?: "--"
                val peStrikeText = peLeg?.strikePrice?.stripTrailingZeros()?.toPlainString() ?: "--"
                Button(
                    onClick = { onQuickScalpOrder(OptionType.CE) },
                    enabled = !state.isSubmittingOrder && ceLeg != null && !guardrailBlocked,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.bullish),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dual_scalp_buy_ce_btn")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = "1-click Buy Call",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = "BUY CE $ceStrikeText ($ceQty)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = { onQuickScalpOrder(OptionType.PE) },
                    enabled = !state.isSubmittingOrder && peLeg != null && !guardrailBlocked,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.bearish),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dual_scalp_buy_pe_btn")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = "1-click Buy Put",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = "BUY PE $peStrikeText ($peQty)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun DualScalpReplayStrip(
    state: DualScalpChartUiState,
    onStepBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onStepForward: () -> Unit,
    onCycleSpeed: () -> Unit,
    onJumpToLive: () -> Unit,
    onResetVirtual: () -> Unit
) {
    val colors = LocalTradingColors.current
    val vTrade = state.optionReplayState.virtualTrade
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dual_scalp_replay_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onStepBack,
                enabled = state.spotReplayState.canStepBackward && state.optionReplayState.canStepBackward,
                modifier = Modifier.testTag("dual_scalp_replay_back")
            ) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Step Back One Bar")
            }
            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier.testTag("dual_scalp_replay_play")
            ) {
                Icon(
                    imageVector = if (state.isReplayPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (state.isReplayPlaying) "Pause Replay" else "Play Replay"
                )
            }
            IconButton(
                onClick = onStepForward,
                enabled = state.spotReplayState.canStepForward && state.optionReplayState.canStepForward,
                modifier = Modifier.testTag("dual_scalp_replay_forward")
            ) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Step Forward One Bar")
            }
            AssistChip(
                onClick = onCycleSpeed,
                label = { Text(state.replaySpeed.label, style = MaterialTheme.typography.labelSmall) }
            )
            val totalVirtualPnl = vTrade.totalRealizedPnl + vTrade.unrealizedPnl
            val pnlCol = if (totalVirtualPnl >= 0.0) colors.bullish else colors.bearish
            Text(
                text = "Sim PnL: ${if (totalVirtualPnl >= 0.0) "+" else "-"}${String.format(Locale.US, "%.0f", kotlin.math.abs(totalVirtualPnl))}",
                style = MaterialTheme.typography.labelSmall,
                color = pnlCol,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            if (vTrade.closedTrades.isNotEmpty() || vTrade.openPosition != null) {
                AssistChip(
                    onClick = onResetVirtual,
                    label = { Text("Reset Sim", style = MaterialTheme.typography.labelSmall) }
                )
            }
            AssistChip(
                onClick = onJumpToLive,
                label = { Text("Live", style = MaterialTheme.typography.labelSmall) },
                modifier = Modifier.testTag("dual_scalp_replay_live")
            )
        }
    }
}
