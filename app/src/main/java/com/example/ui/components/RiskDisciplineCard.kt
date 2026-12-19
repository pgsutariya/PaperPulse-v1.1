package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.engine.RiskMath
import com.example.domain.strategy.RiskGuardrailConfig
import com.example.domain.strategy.RiskGuardrailStatus
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Interactive Daily Risk Guardrails & Discipline card for Journal.
 * Shows live daily max-loss meter, consecutive loss streak cooldown, daily trade cap,
 * and inline sliders + 15m temporary override toggle.
 */
@Composable
fun RiskDisciplineCard(
    config: RiskGuardrailConfig,
    indiaStatus: RiskGuardrailStatus,
    cryptoStatus: RiskGuardrailStatus,
    onUpdateConfig: (RiskGuardrailConfig) -> Unit,
    onGrantOverride15m: () -> Unit,
    onClearOverride: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    var showRulesEditor by remember { mutableStateOf(false) }

    val anyLocked = indiaStatus.isLocked || cryptoStatus.isLocked
    val overrideActive = indiaStatus.manualOverrideActive || cryptoStatus.manualOverrideActive
    val badgeBg = when {
        !config.enabled -> MaterialTheme.colorScheme.surfaceContainerHighest
        anyLocked -> tradingColors.bearishContainer
        overrideActive -> tradingColors.amberContainer
        else -> tradingColors.bullishContainer
    }
    val badgeFg = when {
        !config.enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        anyLocked -> tradingColors.bearish
        overrideActive -> tradingColors.amber
        else -> tradingColors.bullish
    }
    val badgeLabel = when {
        !config.enabled -> "PAUSED"
        anyLocked -> "ENTRIES LOCKED"
        overrideActive -> "15M OVERRIDE"
        else -> "GUARD ACTIVE"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("risk_discipline_card"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (anyLocked) 1.5.dp else 1.dp,
            color = if (anyLocked) tradingColors.bearish else tradingColors.border
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (anyLocked) Icons.Rounded.Lock else Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = badgeFg,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "DAILY RISK GUARDRAILS",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Exits & SLs never blocked • Protects capital from tilt",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Surface(shape = RoundedCornerShape(8.dp), color = badgeBg) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            // Today's metrics summary
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val todayInrColor = if (indiaStatus.todayRealizedPnlInr >= BigDecimal.ZERO) {
                    tradingColors.bullish
                } else {
                    tradingColors.bearish
                }
                Column {
                    Text("Today Net (India)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = RiskMath.formatPortfolioInr(indiaStatus.todayRealizedPnlInr, signed = true),
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = todayInrColor
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Loss Streak", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = "${maxOf(indiaStatus.consecutiveLossesToday, cryptoStatus.consecutiveLossesToday)} / ${config.maxConsecutiveLosses}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Trades Today", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = "${indiaStatus.tradesCountToday + cryptoStatus.tradesCountToday} / ${config.maxTradesPerDay}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            val maxLossRatio = (maxOf(indiaStatus.todayLossUsedPercent, cryptoStatus.todayLossUsedPercent) /
                config.maxDailyLossPercent.coerceAtLeast(0.5)).toFloat().coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "Daily Loss Budget Used",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "%.2f%% / %.1f%%",
                            maxOf(indiaStatus.todayLossUsedPercent, cryptoStatus.todayLossUsedPercent),
                            config.maxDailyLossPercent
                        ),
                        style = MonoPriceSmall,
                        color = if (maxLossRatio >= 0.85f) tradingColors.bearish else MaterialTheme.colorScheme.onSurface
                    )
                }
                LinearProgressIndicator(
                    progress = { maxLossRatio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp)),
                    color = if (maxLossRatio >= 0.85f) tradingColors.bearish else MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }

            val activeReasons = (indiaStatus.reasons + cryptoStatus.reasons).distinct()
            if (activeReasons.isNotEmpty() && config.enabled) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (overrideActive) tradingColors.amberContainer else tradingColors.bearishContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        activeReasons.forEach { reason ->
                            Text(
                                text = "• $reason",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (overrideActive) tradingColors.amber else tradingColors.bearish,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            if (overrideActive) {
                                TextButton(
                                    onClick = onClearOverride,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.testTag("guardrail_relock_button")
                                ) {
                                    Text("Re-enable Lock", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onGrantOverride15m,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                    modifier = Modifier.testTag("guardrail_override_15m_button")
                                ) {
                                    Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Text(" Override 15m", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        "Risk %.2f%%/trade • Cooldown %dm",
                        config.riskPerTradePercent,
                        config.cooldownMinutes
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = { showRulesEditor = !showRulesEditor },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.testTag("guardrail_toggle_editor_button")
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text(if (showRulesEditor) " Done" else " Configure", style = MaterialTheme.typography.labelSmall)
                }
            }

            AnimatedVisibility(visible = showRulesEditor) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Enforce Daily Lock & Cooldown", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Switch(
                            checked = config.enabled,
                            onCheckedChange = { onUpdateConfig(config.copy(enabled = it)) },
                            modifier = Modifier.testTag("guardrail_enabled_switch")
                        )
                    }

                    Text(
                        text = String.format(Locale.US, "Max Daily Loss: %.1f%%", config.maxDailyLossPercent),
                        style = MaterialTheme.typography.labelSmall
                    )
                    Slider(
                        value = config.maxDailyLossPercent.toFloat(),
                        onValueChange = {
                            val snapped = (it * 2).roundToInt() / 2.0
                            onUpdateConfig(config.copy(maxDailyLossPercent = snapped))
                        },
                        valueRange = 1.0f..10.0f
                    )

                    Text(
                        text = String.format(Locale.US, "Default Risk / Trade: %.2f%% (1-Tap Order Sizing)", config.riskPerTradePercent),
                        style = MaterialTheme.typography.labelSmall
                    )
                    Slider(
                        value = config.riskPerTradePercent.toFloat(),
                        onValueChange = {
                            val snapped = (it * 4).roundToInt() / 4.0
                            onUpdateConfig(config.copy(riskPerTradePercent = snapped))
                        },
                        valueRange = 0.25f..3.0f
                    )

                    Text(
                        text = "Cooldown After ${config.maxConsecutiveLosses} Losses: ${config.cooldownMinutes} min",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0, 15, 30, 60).forEach { mins ->
                            FilterChip(
                                selected = config.cooldownMinutes == mins,
                                onClick = { onUpdateConfig(config.copy(cooldownMinutes = mins)) },
                                label = { Text(if (mins == 0) "Off" else "${mins}m") }
                            )
                        }
                    }

                    Text(
                        text = "Max Trades / Day: ${config.maxTradesPerDay}",
                        style = MaterialTheme.typography.labelSmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(5, 10, 15, 25).forEach { cap ->
                            FilterChip(
                                selected = config.maxTradesPerDay == cap,
                                onClick = { onUpdateConfig(config.copy(maxTradesPerDay = cap)) },
                                label = { Text("$cap") }
                            )
                        }
                    }
                }
            }
        }
    }
}
