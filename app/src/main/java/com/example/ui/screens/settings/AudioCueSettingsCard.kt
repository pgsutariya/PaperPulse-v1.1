package com.example.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.audio.AudioCueEvent
import com.example.domain.audio.AudioCuePreset
import com.example.domain.audio.AudioCueProfile
import com.example.domain.audio.AudioCueSettings
import com.example.domain.audio.AudioWaveform
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Reusable customizable Web Audio API cue control card used in both Settings and the
 * Signals quick-access Audio Cues sheet.
 */
@Composable
fun AudioCueSettingsCard(
    settings: AudioCueSettings,
    engineStatus: String,
    onUpdateSettings: (AudioCueSettings) -> Unit,
    onPreviewEvent: (AudioCueEvent) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    var expandedEvent by remember { mutableStateOf<AudioCueEvent?>(AudioCueEvent.ORDER_FILLED) }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("audio_cue_settings_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header row: Web Audio API badge + Reset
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
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "WEB AUDIO API CUES",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = engineStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = tradingColors.bullish
                        )
                    }
                }
                TextButton(
                    onClick = onResetDefaults,
                    modifier = Modifier.testTag("audio_cues_reset_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = "Reset audio cues to defaults",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Reset", style = MaterialTheme.typography.labelMedium)
                }
            }

            // Master toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Enable Synthesized Audio Cues",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Instant oscillator chimes for triggered orders & high-probability signals",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.masterEnabled,
                    onCheckedChange = { onUpdateSettings(settings.copy(masterEnabled = it)) },
                    modifier = Modifier.testTag("audio_cues_master_switch")
                )
            }

            AnimatedVisibility(visible = settings.masterEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Master Volume Slider
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (settings.masterVolume <= 0.01f) {
                                        Icons.AutoMirrored.Rounded.VolumeOff
                                    } else {
                                        Icons.AutoMirrored.Rounded.VolumeUp
                                    },
                                    contentDescription = "Master volume",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Master Volume",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                            Text(
                                text = "${(settings.masterVolume * 100f).roundToInt()}%",
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = settings.masterVolume,
                            onValueChange = { vol ->
                                onUpdateSettings(settings.copy(masterVolume = vol.coerceIn(0f, 1f)))
                            },
                            valueRange = 0f..1f,
                            modifier = Modifier.testTag("audio_cues_volume_slider")
                        )
                    }

                    // High-Probability Signal Gate Threshold
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "High-Probability Signal Audio Gate (${settings.minHighProbPercent}%+ Win)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AudioCueSettings.HIGH_PROB_THRESHOLDS.forEach { pct ->
                                FilterChip(
                                    selected = settings.minHighProbPercent == pct,
                                    onClick = {
                                        onUpdateSettings(settings.copy(minHighProbPercent = pct))
                                    },
                                    label = { Text("$pct%+") },
                                    modifier = Modifier.testTag("audio_high_prob_gate_$pct"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = tradingColors.bullishContainer,
                                        selectedLabelColor = tradingColors.bullish
                                    )
                                )
                            }
                        }
                    }

                    // Price Volatility Spike % Threshold
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Volatility Spike Alert Threshold (${String.format(Locale.US, "%.2f", settings.volatilityThresholdPct)}% / 30s)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AudioCueSettings.VOLATILITY_THRESHOLDS_PCT.forEach { pct ->
                                val selected = kotlin.math.abs(settings.volatilityThresholdPct - pct) < 0.001
                                val tagKey = String.format(Locale.US, "%.2f", pct).replace(".", "_")
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        onUpdateSettings(settings.copy(volatilityThresholdPct = pct))
                                    },
                                    label = { Text("${String.format(Locale.US, "%.2f", pct)}%") },
                                    modifier = Modifier.testTag("audio_volatility_threshold_$tagKey"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = tradingColors.amber.copy(alpha = 0.18f),
                                        selectedLabelColor = tradingColors.amber
                                    )
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = tradingColors.border.copy(alpha = 0.6f))

                    // Per-Event Sound Customizer Rows
                    AudioCueEvent.entries.forEach { event ->
                        val profile = settings.profileFor(event)
                        val isExpanded = expandedEvent == event
                        AudioCueEventRow(
                            event = event,
                            profile = profile,
                            isExpanded = isExpanded,
                            onToggleExpand = {
                                expandedEvent = if (isExpanded) null else event
                            },
                            onUpdateProfile = { updated ->
                                onUpdateSettings(settings.withProfile(event, updated))
                            },
                            onPreview = { onPreviewEvent(event) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioCueEventRow(
    event: AudioCueEvent,
    profile: AudioCueProfile,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onUpdateProfile: (AudioCueProfile) -> Unit,
    onPreview: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val eventKey = event.name.lowercase(Locale.US)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = 1.dp,
            color = if (isExpanded) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else tradingColors.border.copy(alpha = 0.5f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("audio_cue_row_$eventKey")
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = event.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${profile.preset.label} · ${profile.waveform.label} · ${String.format(Locale.US, "%.2fx", profile.pitchMultiplier)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onPreview,
                        enabled = profile.enabled && profile.preset != AudioCuePreset.SILENT,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("audio_cue_preview_$eventKey")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Preview ${event.label} sound",
                            tint = if (profile.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Switch(
                        checked = profile.enabled,
                        onCheckedChange = { onUpdateProfile(profile.copy(enabled = it)) },
                        modifier = Modifier.testTag("audio_cue_switch_$eventKey")
                    )

                    Icon(
                        imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse sound options" else "Customize sound options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            AnimatedVisibility(visible = isExpanded && profile.enabled) {
                Column(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = event.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    // Sound Preset chips
                    Text(
                        text = "Tone Pattern",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AudioCuePreset.entries.filter { it != AudioCuePreset.SILENT }.forEach { preset ->
                            FilterChip(
                                selected = profile.preset == preset,
                                onClick = {
                                    onUpdateProfile(
                                        profile.copy(
                                            preset = preset,
                                            waveform = preset.defaultWaveform
                                        )
                                    )
                                },
                                label = { Text(preset.label) },
                                modifier = Modifier.testTag("audio_preset_${eventKey}_${preset.name.lowercase(Locale.US)}")
                            )
                        }
                    }

                    // Web Audio Oscillator Waveform chips
                    Text(
                        text = "Oscillator Waveform (Web Audio API)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AudioWaveform.entries.forEach { wf ->
                            FilterChip(
                                selected = profile.waveform == wf,
                                onClick = { onUpdateProfile(profile.copy(waveform = wf)) },
                                label = { Text(wf.label) },
                                modifier = Modifier.testTag("audio_wave_${eventKey}_${wf.name.lowercase(Locale.US)}")
                            )
                        }
                    }

                    // Pitch multiplier slider
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Pitch Shift",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = String.format(Locale.US, "%.2fx", profile.pitchMultiplier),
                                style = MonoPriceSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = profile.pitchMultiplier,
                            onValueChange = { pitch ->
                                val stepped = (pitch * 20f).roundToInt() / 20f
                                onUpdateProfile(profile.copy(pitchMultiplier = stepped.coerceIn(0.75f, 1.50f)))
                            },
                            valueRange = 0.75f..1.50f,
                            modifier = Modifier.testTag("audio_pitch_$eventKey")
                        )
                    }
                }
            }
        }
    }
}
