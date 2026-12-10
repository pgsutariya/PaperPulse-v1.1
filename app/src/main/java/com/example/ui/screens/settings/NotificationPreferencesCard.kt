package com.example.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.notifications.NotificationCategory
import com.example.domain.notifications.NotificationPreferences
import com.example.ui.theme.LocalTradingColors
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Complete Material 3 notification preferences center covering:
 * - Master "All Notifications" toggle + Enable All / Mute All quick controls
 * - Every notification type (Setup, Data Dash with 5-tier filter, Signals, Signal Outcomes,
 *   Alert Scanner, Trade Activity, SL/TSL/Target Exits, Price Alerts, Scan Status)
 * - Configurable preference ranges (Signal Win-Probability Range, Setup/Data Dash Score Range,
 *   and Active IST Hours Range) with per-range enable/disable switches.
 */
@Composable
fun NotificationPreferencesCard(
    preferences: NotificationPreferences,
    onUpdatePreferences: (NotificationPreferences) -> Unit,
    onResetDefaults: () -> Unit,
    onRequestNotificationPermission: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val clean = preferences.sanitized()

    fun commit(next: NotificationPreferences) {
        if (next.allNotificationsEnabled && !clean.allNotificationsEnabled) {
            onRequestNotificationPermission?.invoke()
        }
        onUpdatePreferences(next.sanitized())
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("notification_preferences_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Card Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (clean.allNotificationsEnabled) {
                            Icons.Rounded.NotificationsActive
                        } else {
                            Icons.Rounded.NotificationsOff
                        },
                        contentDescription = "Notification preferences",
                        tint = if (clean.allNotificationsEnabled) {
                            tradingColors.bullish
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "NOTIFICATIONS & RANGES",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (clean.allNotificationsEnabled) {
                                val toneLabel = if (clean.notificationToneEnabled) "Tone On" else "Silent"
                                "${clean.enabledCategoryCount}/${clean.totalCategoryCount} active · $toneLabel"
                            } else {
                                "All notifications muted"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                TextButton(
                    onClick = onResetDefaults,
                    modifier = Modifier.testTag("notif_prefs_reset_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = "Reset notification preferences",
                        modifier = Modifier.size(16.dp)
                    )
                    Text(" Reset", style = MaterialTheme.typography.labelSmall)
                }
            }

            // Master "All Notifications" Switch + Quick Enable All / Mute All
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (clean.allNotificationsEnabled) {
                    tradingColors.bullishContainer.copy(alpha = 0.25f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = BorderStroke(
                    1.dp,
                    if (clean.allNotificationsEnabled) {
                        tradingColors.bullish.copy(alpha = 0.4f)
                    } else {
                        tradingColors.border
                    }
                )
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "All Notifications",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Master switch for trade, signal, setup, Data Dash, scanner & price alerts",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = clean.allNotificationsEnabled,
                            onCheckedChange = { enabled ->
                                commit(clean.copy(allNotificationsEnabled = enabled))
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .semantics { contentDescription = "Toggle all notifications" }
                                .testTag("notif_all_master_switch")
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = clean.allNotificationsEnabled && clean.enabledCategoryCount == clean.totalCategoryCount,
                            onClick = { commit(clean.withAllNotifications(true)) },
                            label = { Text("Enable All") },
                            modifier = Modifier.testTag("notif_enable_all_chip"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tradingColors.bullishContainer,
                                selectedLabelColor = tradingColors.bullish
                            )
                        )
                        FilterChip(
                            selected = !clean.allNotificationsEnabled || clean.enabledCategoryCount == 0,
                            onClick = { commit(clean.withAllNotifications(false)) },
                            label = { Text("Disable All") },
                            modifier = Modifier.testTag("notif_disable_all_chip"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = tradingColors.bearishContainer,
                                selectedLabelColor = tradingColors.bearish
                            )
                        )
                    }
                }
            }

            // Notification Tone (Sound / Silent) Switch
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (clean.notificationToneEnabled) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = BorderStroke(
                    1.dp,
                    if (clean.notificationToneEnabled) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    } else {
                        tradingColors.border
                    }
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Icon(
                            imageVector = if (clean.notificationToneEnabled) {
                                Icons.AutoMirrored.Rounded.VolumeUp
                            } else {
                                Icons.AutoMirrored.Rounded.VolumeOff
                            },
                            contentDescription = if (clean.notificationToneEnabled) {
                                "Notification tone enabled"
                            } else {
                                "Notification tone muted"
                            },
                            tint = if (clean.notificationToneEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Notification Tone",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (clean.notificationToneEnabled) {
                                    "On · Play alert sound & notification tone for incoming alerts"
                                } else {
                                    "Off · Deliver notifications silently without tone or sound"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = clean.notificationToneEnabled,
                        onCheckedChange = { enabled ->
                            commit(clean.copy(notificationToneEnabled = enabled))
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .semantics { contentDescription = "Toggle notification tone" }
                            .testTag("notif_tone_switch")
                    )
                }
            }

            // Per-Category Notification Toggles (Setup, Data Dash, Signals, Scanner, Orders, Price Alerts, Scan Status)
            Text(
                text = "NOTIFICATION TYPES",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )

            val orderedCategories = listOf(
                NotificationCategory.SETUPS,
                NotificationCategory.DATA_DASH,
                NotificationCategory.NEW_SIGNALS,
                NotificationCategory.SIGNAL_OUTCOMES,
                NotificationCategory.ALERT_SCANNER,
                NotificationCategory.TRADE_ACTIVITY,
                NotificationCategory.SL_TARGET_EXITS,
                NotificationCategory.PRICE_ALERTS,
                NotificationCategory.SCAN_STATUS
            )

            orderedCategories.forEachIndexed { index, category ->
                val catChecked = clean.allNotificationsEnabled && clean.isCategoryEnabled(category)
                NotificationCategoryRow(
                    title = category.title,
                    description = category.description,
                    checked = catChecked,
                    onCheckedChange = { enabled ->
                        commit(clean.withCategoryEnabled(category, enabled))
                    },
                    testTag = "notif_cat_${category.name.lowercase(Locale.US)}"
                )

                // Data Dash 5-Tier selector right beneath Data Dash Notifications toggle
                if (category == NotificationCategory.DATA_DASH) {
                    AnimatedVisibility(visible = catChecked) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp, bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Data Dash Tiers (${clean.enabledDataDashTiers.size}/5 enabled):",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                NotificationPreferences.ORDERED_DATA_DASH_TIERS.forEach { (key, label) ->
                                    val tierSelected = key in clean.enabledDataDashTiers
                                    FilterChip(
                                        selected = tierSelected,
                                        onClick = { commit(clean.toggleDataDashTier(key)) },
                                        label = { Text(label) },
                                        modifier = Modifier.testTag("notif_datadash_tier_${key.lowercase(Locale.US)}"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.primary
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                if (index < orderedCategories.lastIndex) {
                    HorizontalDivider(color = tradingColors.border.copy(alpha = 0.55f))
                }
            }

            HorizontalDivider(color = tradingColors.border)

            // Notification Preference Ranges
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Notification preference ranges",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "NOTIFICATION PREFERENCE RANGES",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }

            // 1. Signal Win Probability Range
            NotificationRangeCard(
                title = "Signal Win-Probability Range",
                subtitle = if (clean.signalWinProbRangeEnabled) {
                    "Only notify new signals between ${clean.minSignalWinProbPercent}% and ${clean.maxSignalWinProbPercent}% accuracy"
                } else {
                    "Off · All new signal accuracy levels notify"
                },
                enabled = clean.signalWinProbRangeEnabled,
                onToggleEnabled = { on -> commit(clean.copy(signalWinProbRangeEnabled = on)) },
                switchTestTag = "notif_range_winprob_switch"
            ) {
                RangeSlider(
                    value = clean.minSignalWinProbPercent.toFloat()..clean.maxSignalWinProbPercent.toFloat(),
                    onValueChange = { range ->
                        val minV = range.start.roundToInt().coerceIn(0, 100)
                        val maxV = range.endInclusive.roundToInt().coerceIn(minV, 100)
                        commit(
                            clean.copy(
                                minSignalWinProbPercent = minV,
                                maxSignalWinProbPercent = maxV
                            )
                        )
                    },
                    valueRange = 0f..100f,
                    steps = 19,
                    modifier = Modifier.testTag("notif_range_winprob_slider")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Min: ${clean.minSignalWinProbPercent}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Max: ${clean.maxSignalWinProbPercent}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // 2. Setup & Data Dash Chain Score Range
            NotificationRangeCard(
                title = "Setup & Data Dash Score Range",
                subtitle = if (clean.dataDashScoreRangeEnabled) {
                    "Only notify Setup & Data Dash alerts with chain score ${clean.minDataDashScore}–${clean.maxDataDashScore}"
                } else {
                    "Off · All Setup & Data Dash chain scores notify"
                },
                enabled = clean.dataDashScoreRangeEnabled,
                onToggleEnabled = { on -> commit(clean.copy(dataDashScoreRangeEnabled = on)) },
                switchTestTag = "notif_range_datadash_score_switch"
            ) {
                RangeSlider(
                    value = clean.minDataDashScore.toFloat()..clean.maxDataDashScore.toFloat(),
                    onValueChange = { range ->
                        val minV = range.start.roundToInt().coerceIn(0, 100)
                        val maxV = range.endInclusive.roundToInt().coerceIn(minV, 100)
                        commit(
                            clean.copy(
                                minDataDashScore = minV,
                                maxDataDashScore = maxV
                            )
                        )
                    },
                    valueRange = 0f..100f,
                    steps = 19,
                    modifier = Modifier.testTag("notif_range_datadash_score_slider")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Min Score: ${clean.minDataDashScore}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Max Score: ${clean.maxDataDashScore}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // 3. Active Notification Hours Window (IST)
            NotificationRangeCard(
                title = "Active Notification Hours (IST)",
                subtitle = if (clean.activeHoursRangeEnabled) {
                    "Deliver notifications between ${NotificationPreferences.formatHour(clean.activeStartHourIst)} and ${NotificationPreferences.formatHour(clean.activeEndHourIst)} IST"
                } else {
                    "Off · Deliver notifications 24/7 across all sessions"
                },
                enabled = clean.activeHoursRangeEnabled,
                onToggleEnabled = { on -> commit(clean.copy(activeHoursRangeEnabled = on)) },
                switchTestTag = "notif_range_hours_switch"
            ) {
                RangeSlider(
                    value = clean.activeStartHourIst.toFloat()..clean.activeEndHourIst.toFloat(),
                    onValueChange = { range ->
                        val startHr = range.start.roundToInt().coerceIn(0, 23)
                        val endHr = range.endInclusive.roundToInt().coerceIn(startHr, 23)
                        commit(
                            clean.copy(
                                activeStartHourIst = startHr,
                                activeEndHourIst = endHr
                            )
                        )
                    },
                    valueRange = 0f..23f,
                    steps = 22,
                    modifier = Modifier.testTag("notif_range_hours_slider")
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = clean.activeStartHourIst == 9 && clean.activeEndHourIst == 16,
                        onClick = { commit(clean.copy(activeStartHourIst = 9, activeEndHourIst = 16)) },
                        label = { Text("NSE 09–16") }
                    )
                    FilterChip(
                        selected = clean.activeStartHourIst == 9 && clean.activeEndHourIst == 23,
                        onClick = { commit(clean.copy(activeStartHourIst = 9, activeEndHourIst = 23)) },
                        label = { Text("NSE+MCX 09–23") }
                    )
                    FilterChip(
                        selected = clean.activeStartHourIst == 0 && clean.activeEndHourIst == 23,
                        onClick = { commit(clean.copy(activeStartHourIst = 0, activeEndHourIst = 23)) },
                        label = { Text("24/7 Crypto") }
                    )
                }
            }
        }
    }
}

@Composable
private fun NotificationCategoryRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .semantics { contentDescription = "Toggle $title" }
                .testTag(testTag)
        )
    }
}

@Composable
private fun NotificationRangeCard(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    switchTestTag: String,
    sliderContent: @Composable () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (enabled) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            1.dp,
            if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else tradingColors.border
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggleEnabled,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .semantics { contentDescription = "Toggle $title" }
                        .testTag(switchTestTag)
                )
            }
            AnimatedVisibility(visible = enabled) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    sliderContent()
                }
            }
        }
    }
}
