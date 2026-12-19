package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.caveman.CavePaintingTradeNote
import com.example.domain.caveman.CavemanGateResult
import com.example.domain.caveman.CavemanGateTier
import com.example.domain.caveman.CavemanTradingEngine
import com.example.domain.caveman.DailyLossLockStatus
import com.example.domain.caveman.DailyTribeCheck
import com.example.domain.caveman.ShinyRockSizingInput
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Reusable expandable **7/7 Caveman Pre-Trade Gate** card for Signals and Order Tickets.
 */
@Composable
fun CavemanGateCard(
    gate: CavemanGateResult,
    initiallyExpanded: Boolean = false,
    testTagPrefix: String = "caveman_gate",
    modifier: Modifier = Modifier
) {
    val tc = LocalTradingColors.current
    var expanded by remember(initiallyExpanded) { mutableStateOf(initiallyExpanded) }
    val accent = when (gate.tier) {
        CavemanGateTier.READY -> tc.bullish
        CavemanGateTier.CAUTION -> tc.amber
        CavemanGateTier.SKIP -> tc.bearish
    }
    val containerBg = when (gate.tier) {
        CavemanGateTier.READY -> tc.bullishContainer.copy(alpha = 0.35f)
        CavemanGateTier.CAUTION -> tc.amberContainer.copy(alpha = 0.35f)
        CavemanGateTier.SKIP -> tc.bearishContainer.copy(alpha = 0.35f)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("${testTagPrefix}_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = "Caveman Pre-Trade Gate",
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Caveman Pre-Trade Gate",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (gate.isAllClear) "All 7 rules aligned — hunt ready" else "${gate.passedCount} of ${gate.totalCount} rules passed · ${gate.tier.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = containerBg
                ) {
                    Text(
                        text = "${gate.passedCount}/${gate.totalCount}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse gate" else "Expand gate",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            // 7-slot visual progress bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                gate.checks.forEach { check ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (check.passed) tc.bullish else tc.border)
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(color = tc.border)
                    gate.checks.forEach { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (item.passed) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel,
                                contentDescription = if (item.passed) "Passed" else "Pending",
                                tint = if (item.passed) tc.bullish else tc.bearish.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${item.index}. ${item.title}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = item.detail,
                                    style = MonoPriceSmall,
                                    color = if (item.passed) tc.bullish else tc.amber
                                )
                                Text(
                                    text = item.cavemanHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    gate.caveat?.let { note ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = tc.amberContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = tc.amber, modifier = Modifier.size(15.dp))
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tc.amber,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Interactive **1% Shiny Rock Position Sizer** card for the Order Ticket.
 * Handles cash/margin capping, lot rounding, and optional underlying-futures SL translation for Options.
 */
@Composable
fun ShinyRockPositionSizerCard(
    capital: BigDecimal,
    currencySymbol: String,
    entryPrice: BigDecimal,
    stopLossPrice: BigDecimal?,
    lotSize: Int,
    isOption: Boolean,
    availableMargin: BigDecimal? = null,
    onApplyQty: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val tc = LocalTradingColors.current
    var selectedRiskPct by remember { mutableDoubleStateOf(1.0) }
    var useUnderlyingSl by remember(isOption) { mutableStateOf(isOption) }
    var underlyingEntryText by remember { mutableStateOf("") }
    var underlyingSlText by remember { mutableStateOf("") }
    var deltaText by remember { mutableStateOf("0.50") }

    val sizing = remember(
        capital,
        selectedRiskPct,
        entryPrice,
        stopLossPrice,
        lotSize,
        isOption,
        useUnderlyingSl,
        underlyingEntryText,
        underlyingSlText,
        deltaText,
        availableMargin
    ) {
        CavemanTradingEngine.calculateShinyRockSize(
            ShinyRockSizingInput(
                capital = capital,
                riskPercent = selectedRiskPct,
                entryPrice = entryPrice,
                stopLossPrice = stopLossPrice ?: BigDecimal.ZERO,
                lotSize = lotSize,
                isOption = isOption && useUnderlyingSl,
                underlyingEntry = underlyingEntryText.toDoubleOrNull(),
                underlyingStopLoss = underlyingSlText.toDoubleOrNull(),
                optionDelta = deltaText.toDoubleOrNull() ?: 0.50,
                availableMargin = availableMargin
            )
        )
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tc.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("shiny_rock_sizer_card")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "1% SHINY ROCK SIZER",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Max risk ${currencySymbol}${String.format(Locale.US, "%.0f", sizing.maxRiskAmount.toDouble())} from ${currencySymbol}${String.format(Locale.US, "%.0f", capital.toDouble())} pile",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (sizing.wasCappedByCapital) {
                    Surface(shape = RoundedCornerShape(6.dp), color = tc.amberContainer) {
                        Text(
                            text = "CASH CAP",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = tc.amber,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(1.0, 1.5, 2.0).forEach { pct ->
                    FilterChip(
                        selected = selectedRiskPct == pct,
                        onClick = { selectedRiskPct = pct },
                        label = { Text("${String.format(Locale.US, "%.1f", pct)}% Risk") },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("shiny_rock_pct_${pct.toString().replace('.', '_')}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tc.bullishContainer,
                            selectedLabelColor = tc.bullish
                        )
                    )
                }
            }

            if (isOption) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Translate SL from Underlying Futures", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text("Avoid theta noise on option premium charts", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = useUnderlyingSl,
                        onCheckedChange = { useUnderlyingSl = it },
                        modifier = Modifier.testTag("shiny_rock_option_sl_switch")
                    )
                }
                if (useUnderlyingSl) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = underlyingEntryText,
                            onValueChange = { underlyingEntryText = it },
                            label = { Text("Fut Entry") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("shiny_rock_fut_entry")
                        )
                        OutlinedTextField(
                            value = underlyingSlText,
                            onValueChange = { underlyingSlText = it },
                            label = { Text("Fut SL") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f).testTag("shiny_rock_fut_sl")
                        )
                        OutlinedTextField(
                            value = deltaText,
                            onValueChange = { deltaText = it },
                            label = { Text("Delta") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(0.75f).testTag("shiny_rock_delta")
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (sizing.isValid) {
                                if (lotSize > 1) "${sizing.recommendedLots} lot(s) · ${sizing.recommendedQty} qty"
                                else "${sizing.recommendedQty} units"
                            } else "Set Stop-Loss",
                            style = MonoPriceMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (sizing.isValid) tc.bullish else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (sizing.isValid) {
                                "Actual risk ${currencySymbol}${String.format(Locale.US, "%.0f", sizing.actualRiskAmount.toDouble())} (${String.format(Locale.US, "%.2f", sizing.actualRiskPercent)}%) · Notional ${currencySymbol}${String.format(Locale.US, "%.0f", sizing.estimatedNotional.toDouble())}"
                            } else sizing.explanation,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onApplyQty(sizing.recommendedQty) },
                        enabled = sizing.isValid,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("shiny_rock_apply_qty_button")
                    ) {
                        Text("Use Qty", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * **Daily Tribe Check & 2% Daily Loss Lock** card shown on the Journal screen.
 */
@Composable
fun DailyTribeCheckCard(
    lockStatus: DailyLossLockStatus,
    currentCheck: DailyTribeCheck,
    currencySymbol: String,
    onSaveCheck: (DailyTribeCheck) -> Unit,
    modifier: Modifier = Modifier
) {
    val tc = LocalTradingColors.current
    var expanded by remember { mutableStateOf(false) }
    var mentalScore by remember(currentCheck.mentalStateScore) { mutableIntStateOf(currentCheck.mentalStateScore) }
    var hasDangerNews by remember(currentCheck.hasDangerNews) { mutableStateOf(currentCheck.hasDangerNews) }
    var weatherNote by remember(currentCheck.dangerWeatherNote) { mutableStateOf(currentCheck.dangerWeatherNote) }

    val statusColor = when {
        lockStatus.isLocked -> tc.bearish
        !lockStatus.mentalScoreOk || lockStatus.hasDangerNews -> tc.amber
        else -> tc.bullish
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.55f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("daily_tribe_check_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { expanded = !expanded }
                    .padding(14.dp)
                    .testTag("daily_tribe_check_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (lockStatus.isLocked) Icons.Rounded.Lock else Icons.Rounded.Shield,
                    contentDescription = "Daily Tribe Check",
                    tint = statusColor,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Daily Tribe Check · ${lockStatus.dateIst}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = lockStatus.headline,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "${currentCheck.mentalStateScore}/10",
                    style = MonoPriceSmall,
                    fontWeight = FontWeight.Bold,
                    color = statusColor
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Toggle check-in",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            // 2% Daily Loss Budget meter
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "2% Daily Loss Lock (${currencySymbol}${String.format(Locale.US, "%.0f", lockStatus.maxLossLimitAmount)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Used ${String.format(Locale.US, "%.0f", lockStatus.lossUsedPct.coerceAtMost(100.0))}%",
                        style = MonoPriceSmall,
                        color = statusColor
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    val fillFrac = (lockStatus.lossUsedPct / 100.0).coerceIn(0.0, 1.0).toFloat()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fillFrac)
                            .height(6.dp)
                            .background(statusColor)
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider(color = tc.border)
                    Column {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Mental State (min 7 to hunt)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Text("$mentalScore / 10", style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = if (mentalScore >= 7) tc.bullish else tc.amber)
                        }
                        Slider(
                            value = mentalScore.toFloat(),
                            onValueChange = { mentalScore = it.roundToInt().coerceIn(1, 10) },
                            valueRange = 1f..10f,
                            steps = 8,
                            modifier = Modifier.testTag("tribe_mental_slider")
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Danger Weather Today", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            Text("RBI / CPI / FOMC / Crude Inventory / Expiry", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = hasDangerNews,
                            onCheckedChange = { hasDangerNews = it },
                            modifier = Modifier.testTag("tribe_danger_news_switch")
                        )
                    }
                    OutlinedTextField(
                        value = weatherNote,
                        onValueChange = { weatherNote = it },
                        label = { Text("Pre-market plan / news note") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("tribe_weather_note_input")
                    )
                    Button(
                        onClick = {
                            onSaveCheck(
                                currentCheck.copy(
                                    mentalStateScore = mentalScore,
                                    hasDangerNews = hasDangerNews,
                                    dangerWeatherNote = weatherNote.trim(),
                                    checkedAtMillis = System.currentTimeMillis()
                                )
                            )
                            expanded = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("tribe_save_button")
                    ) {
                        Text("Save Daily Tribe Check", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * Per-trade **Cave Painting Notes & R-Multiple** expandable block inside each `JournalEntryCard`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CavePaintingEntrySection(
    tradeId: String,
    netPnl: Double,
    currencySymbol: String,
    existingNote: CavePaintingTradeNote?,
    onSaveNote: (CavePaintingTradeNote) -> Unit,
    modifier: Modifier = Modifier
) {
    val tc = LocalTradingColors.current
    var editing by remember { mutableStateOf(false) }
    var setupType by remember(existingNote?.setupType) { mutableStateOf(existingNote?.setupType.orEmpty()) }
    var plannedRiskText by remember(existingNote?.plannedRiskAmount) {
        mutableStateOf(existingNote?.plannedRiskAmount?.let { String.format(Locale.US, "%.0f", it) }.orEmpty())
    }
    var whyEntered by remember(existingNote?.whyEntered) { mutableStateOf(existingNote?.whyEntered.orEmpty()) }
    var feltText by remember(existingNote?.feltDuringTrade) { mutableStateOf(existingNote?.feltDuringTrade.orEmpty()) }
    var ruleFlag by remember(existingNote?.ruleBreakFlag) { mutableStateOf(existingNote?.ruleBreakFlag.orEmpty()) }

    val rMultiple = remember(netPnl, existingNote?.plannedRiskAmount) {
        CavemanTradingEngine.computeRMultiple(netPnl, existingNote?.plannedRiskAmount)
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState())
            ) {
                rMultiple?.let { r ->
                    val rColor = if (r >= 0) tc.bullish else tc.bearish
                    Surface(shape = RoundedCornerShape(6.dp), color = rColor.copy(alpha = 0.16f)) {
                        Text(
                            text = String.format(Locale.US, "%+.2fR", r),
                            style = MonoPriceSmall,
                            fontWeight = FontWeight.Bold,
                            color = rColor,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                existingNote?.setupType?.takeIf { it.isNotBlank() }?.let { setup ->
                    Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Text(
                            text = setup,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                existingNote?.ruleBreakFlag?.takeIf { it.isNotBlank() }?.let { flag ->
                    val flagColor = if (flag == "Clean") tc.bullish else tc.amber
                    Surface(shape = RoundedCornerShape(6.dp), color = flagColor.copy(alpha = 0.16f)) {
                        Text(
                            text = flag,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = flagColor,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            TextButton(
                onClick = { editing = !editing },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("cave_painting_toggle_$tradeId")
            ) {
                Text(
                    text = if (editing) "Close" else if (existingNote != null) "Edit Cave Log" else "+ Cave Log",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        AnimatedVisibility(visible = editing) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, tc.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Setup Type", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CavemanTradingEngine.SETUP_TYPES.forEach { st ->
                            FilterChip(
                                selected = setupType == st,
                                onClick = { setupType = if (setupType == st) "" else st },
                                label = { Text(st, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = plannedRiskText,
                        onValueChange = { plannedRiskText = it },
                        label = { Text("Planned 1R Risk ($currencySymbol)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("cave_planned_risk_$tradeId")
                    )
                    OutlinedTextField(
                        value = whyEntered,
                        onValueChange = { whyEntered = it },
                        label = { Text("Why did I enter? (Footprint / wall)") },
                        modifier = Modifier.fillMaxWidth().testTag("cave_why_$tradeId")
                    )
                    OutlinedTextField(
                        value = feltText,
                        onValueChange = { feltText = it },
                        label = { Text("How did I feel during the trade?") },
                        modifier = Modifier.fillMaxWidth().testTag("cave_felt_$tradeId")
                    )
                    Text("Rule Break Flag", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CavemanTradingEngine.RULE_BREAK_FLAGS.forEach { fl ->
                            FilterChip(
                                selected = ruleFlag == fl,
                                onClick = { ruleFlag = if (ruleFlag == fl) "" else fl },
                                label = { Text(fl, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = if (fl == "Clean") tc.bullishContainer else tc.amberContainer,
                                    selectedLabelColor = if (fl == "Clean") tc.bullish else tc.amber
                                )
                            )
                        }
                    }
                    Button(
                        onClick = {
                            onSaveNote(
                                CavePaintingTradeNote(
                                    tradeId = tradeId,
                                    setupType = setupType,
                                    plannedRiskAmount = plannedRiskText.toDoubleOrNull()?.takeIf { it > 0.0 },
                                    whyEntered = whyEntered.trim(),
                                    feltDuringTrade = feltText.trim(),
                                    ruleBreakFlag = ruleFlag,
                                    updatedAtMillis = System.currentTimeMillis()
                                )
                            )
                            editing = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("cave_save_note_$tradeId")
                    ) {
                        Text("Save Cave Log", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
