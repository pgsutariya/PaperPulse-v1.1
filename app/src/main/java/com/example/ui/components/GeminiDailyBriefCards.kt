package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NightlightRound
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.signal.AiUiState
import com.example.ui.theme.LocalTradingColors

@Composable
fun GeminiMorningTradePlanCard(
    planState: AiUiState<String>,
    activeSignalCount: Int,
    onGeneratePlan: () -> Unit,
    onClearPlan: () -> Unit,
    onOpenAiSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    GeminiDailyBriefCard(
        title = "Morning Gemini Trade Plan",
        subtitle = "Synthesizes top $activeSignalCount active signal(s), movers & risk budget",
        buttonLabel = if (planState is AiUiState.Success) "Refresh Morning Plan" else "Generate Morning Trade Plan",
        loadingLabel = "Drafting pre-market bias, priority setups & risk limits...",
        icon = Icons.Rounded.WbSunny,
        state = planState,
        enabled = planState !is AiUiState.Loading,
        cardTag = "signals_morning_plan_card",
        buttonTag = "signals_generate_morning_plan_btn",
        onRun = onGeneratePlan,
        onClear = onClearPlan,
        onOpenAiSettings = onOpenAiSettings,
        modifier = modifier
    )
}

@Composable
fun GeminiEodDebriefCard(
    debriefState: AiUiState<String>,
    todayTradeCount: Int,
    totalTradeCount: Int,
    onGenerateDebrief: () -> Unit,
    onClearDebrief: () -> Unit,
    onOpenAiSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val subtitle = if (todayTradeCount > 0) {
        "Scores today's $todayTradeCount closed trade(s), discipline & overnight risk"
    } else {
        "Reviews your latest session ($totalTradeCount archived) & overnight carry risk"
    }
    GeminiDailyBriefCard(
        title = "Gemini End-of-Day Debrief",
        subtitle = subtitle,
        buttonLabel = if (debriefState is AiUiState.Success) "Refresh EOD Debrief" else "Generate EOD Debrief Card",
        loadingLabel = "Auditing today's execution grade, best/worst calls & prep checklist...",
        icon = Icons.Rounded.NightlightRound,
        state = debriefState,
        enabled = debriefState !is AiUiState.Loading && (todayTradeCount > 0 || totalTradeCount > 0),
        cardTag = "journal_eod_debrief_card",
        buttonTag = "journal_run_eod_debrief_btn",
        onRun = onGenerateDebrief,
        onClear = onClearDebrief,
        onOpenAiSettings = onOpenAiSettings,
        modifier = modifier
    )
}

@Composable
private fun GeminiDailyBriefCard(
    title: String,
    subtitle: String,
    buttonLabel: String,
    loadingLabel: String,
    icon: ImageVector,
    state: AiUiState<String>,
    enabled: Boolean,
    cardTag: String,
    buttonTag: String,
    onRun: () -> Unit,
    onClear: () -> Unit,
    onOpenAiSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(cardTag),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.violet.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                        imageVector = icon,
                        contentDescription = null,
                        tint = tradingColors.amber,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (state is AiUiState.Success || state is AiUiState.Error) {
                    IconButton(onClick = onClear) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear Gemini brief",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Button(
                onClick = onRun,
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(buttonTag)
            ) {
                Icon(
                    imageVector = if (state is AiUiState.Success) Icons.Rounded.Refresh else Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = buttonLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            when (state) {
                AiUiState.Idle -> Unit
                AiUiState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            text = loadingLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                is AiUiState.Streaming -> {
                    HorizontalDivider(color = tradingColors.border)
                    Text(
                        text = state.partialText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                is AiUiState.Success -> {
                    HorizontalDivider(color = tradingColors.border)
                    Text(
                        text = state.data,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                is AiUiState.Error -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = tradingColors.bearishContainer
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = "Brief error",
                                    tint = tradingColors.bearish,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tradingColors.bearish
                                )
                            }
                            OutlinedButton(
                                onClick = onOpenAiSettings,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Configure AI Provider", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
