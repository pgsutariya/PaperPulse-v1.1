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
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.ChallengeBookConfig
import com.example.domain.model.CustomSquareOffConfig
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.roundToInt

private val EQ_SQUARE_OFF_PRESETS = listOf(14 to 45, 15 to 0, 15 to 15, 15 to 25)
private val OPT_SQUARE_OFF_PRESETS = listOf(15 to 10, 15 to 25, 15 to 40, 15 to 44)

@Composable
fun CustomSquareOffAndChallengeCard(
    squareOff: CustomSquareOffConfig,
    challenge: ChallengeBookConfig,
    onUpdateSquareOff: (CustomSquareOffConfig) -> Unit,
    onUpdateChallenge: (ChallengeBookConfig) -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("custom_squareoff_challenge_card"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "CUSTOM INTRADAY SQUARE-OFF",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (squareOff.enabled) {
                                "${squareOff.formatEqLabel()} Eq • ${squareOff.formatOptLabel()}"
                            } else {
                                "Using exchange defaults (15:15 Eq • 15:40 Opt IST)"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = squareOff.enabled,
                    onCheckedChange = { enabled ->
                        onUpdateSquareOff(squareOff.copy(enabled = enabled).sanitized())
                    },
                    modifier = Modifier.testTag("custom_square_off_switch")
                )
            }

            AnimatedVisibility(visible = squareOff.enabled) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Equity / Futures Square-Off (IST)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        EQ_SQUARE_OFF_PRESETS.forEach { (h, m) ->
                            val selected = squareOff.indiaEqHourIst == h && squareOff.indiaEqMinuteIst == m
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    onUpdateSquareOff(
                                        squareOff.copy(
                                            enabled = true,
                                            indiaEqHourIst = h,
                                            indiaEqMinuteIst = m
                                        ).sanitized()
                                    )
                                },
                                label = { Text(String.format(Locale.US, "%02d:%02d", h, m)) },
                                modifier = Modifier.testTag("eq_square_off_${h}_${m}")
                            )
                        }
                    }

                    Text(
                        text = "Options Intraday Square-Off (IST)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OPT_SQUARE_OFF_PRESETS.forEach { (h, m) ->
                            val selected = squareOff.indiaOptionsHourIst == h && squareOff.indiaOptionsMinuteIst == m
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    onUpdateSquareOff(
                                        squareOff.copy(
                                            enabled = true,
                                            indiaOptionsHourIst = h,
                                            indiaOptionsMinuteIst = m
                                        ).sanitized()
                                    )
                                },
                                label = { Text(String.format(Locale.US, "%02d:%02d", h, m)) },
                                modifier = Modifier.testTag("opt_square_off_${h}_${m}")
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = tradingColors.border)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.EmojiEvents,
                    contentDescription = null,
                    tint = tradingColors.amber,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = "CHALLENGE PAPER BOOK RULES",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Evaluation targets when trading in the Challenge book",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Profit Target", style = MaterialTheme.typography.labelMedium)
                    Text(
                        text = String.format(Locale.US, "%.1f%%", challenge.targetProfitPercent),
                        style = MonoPriceSmall,
                        color = tradingColors.bullish,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = challenge.targetProfitPercent.toFloat(),
                    onValueChange = { v ->
                        val rounded = ((v * 2f).roundToInt() / 2.0).coerceIn(2.0, 30.0)
                        onUpdateChallenge(challenge.copy(targetProfitPercent = rounded).sanitized())
                    },
                    valueRange = 2f..30f,
                    modifier = Modifier.testTag("challenge_target_slider")
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Max Trailing Drawdown", style = MaterialTheme.typography.labelMedium)
                    Text(
                        text = String.format(Locale.US, "%.1f%%", challenge.maxDrawdownPercent),
                        style = MonoPriceSmall,
                        color = tradingColors.bearish,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = challenge.maxDrawdownPercent.toFloat(),
                    onValueChange = { v ->
                        val rounded = ((v * 2f).roundToInt() / 2.0).coerceIn(1.0, 20.0)
                        onUpdateChallenge(challenge.copy(maxDrawdownPercent = rounded).sanitized())
                    },
                    valueRange = 1f..20f,
                    modifier = Modifier.testTag("challenge_dd_slider")
                )
            }
        }
    }
}
