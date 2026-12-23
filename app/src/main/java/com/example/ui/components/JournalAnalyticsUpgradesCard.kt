package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.analytics.EngineComparisonSide
import com.example.domain.analytics.JournalDisciplineSummary
import com.example.domain.analytics.JournalInsightsEngine
import com.example.domain.analytics.MicroSlVsTiersComparison
import com.example.domain.analytics.RMultipleStats
import com.example.domain.engine.RiskMath
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceMedium
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DisciplineAndRMultipleCard(
    rStats: RMultipleStats,
    discipline: JournalDisciplineSummary,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    val scoreColor = when {
        discipline.score >= 80 -> colors.bullish
        discipline.score >= 60 -> colors.amber
        else -> colors.bearish
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("journal_discipline_r_card"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Psychology,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "DISCIPLINE & R-MULTIPLE",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (rStats.tradeCount == 0) "Close trades to score execution"
                            else "1R ≈ ${RiskMath.formatPortfolioInr(BigDecimal.valueOf(rStats.rUnit))} baseline",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = scoreColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, scoreColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "${discipline.score}/100 · ${discipline.grade}",
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = scoreColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { (discipline.score / 100f).coerceIn(0f, 1f) },
                color = scoreColor,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp))
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                RStatCell("AVG R", JournalInsightsEngine.formatR(rStats.avgR), if (rStats.avgR >= 0) colors.bullish else colors.bearish)
                RStatCell("EXPECTANCY", JournalInsightsEngine.formatR(rStats.expectancyR), if (rStats.expectancyR >= 0) colors.bullish else colors.bearish)
                RStatCell("BEST", JournalInsightsEngine.formatR(rStats.bestR), colors.bullish)
                RStatCell("WORST", JournalInsightsEngine.formatR(rStats.worstR), colors.bearish)
            }

            if (discipline.mistakeCounts.isNotEmpty()) {
                HorizontalDivider(color = colors.border)
                Text(
                    text = "AUTO-TAGGED MISTAKES (${discipline.taggedTradeCount}/${discipline.totalTrades} trades)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    discipline.mistakeCounts.forEach { (tag, count) ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.bearishContainer.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, colors.bearish.copy(alpha = 0.35f))
                        ) {
                            Text(
                                text = "${tag.label} · $count",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.bearish,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RStatCell(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
fun MicroSlVsTiersCard(
    comparison: MicroSlVsTiersComparison,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("journal_micro_sl_vs_tiers_card"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.CompareArrows,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "MICRO SL VS TIERS COMPARISON",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EngineColumn(comparison.microSl, Modifier.weight(1f))
                EngineColumn(comparison.tiersJournal, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun EngineColumn(side: EngineComparisonSide, modifier: Modifier = Modifier) {
    val colors = LocalTradingColors.current
    val pnlColor = if (side.netPnlInr >= 0.0) colors.bullish else colors.bearish
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.border)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(side.label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Text(
                text = RiskMath.formatPortfolioInr(BigDecimal.valueOf(side.netPnlInr), signed = true),
                style = MonoPriceMedium,
                color = pnlColor,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "${side.closedTrades} closed · WR ${String.format(Locale.US, "%.0f%%", side.winRatePercent)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Avg ${JournalInsightsEngine.formatR(side.avgR)} · DD -${RiskMath.formatPortfolioInr(BigDecimal.valueOf(side.maxDrawdownInr))}",
                style = MonoPriceSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun JournalExportStrip(
    onExportCsv: () -> Unit,
    onExportJson: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(
            onClick = onExportCsv,
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("journal_export_csv_btn")
        ) {
            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Export CSV", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
        OutlinedButton(
            onClick = onExportJson,
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("journal_export_json_btn")
        ) {
            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Backup JSON", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
    }
}
