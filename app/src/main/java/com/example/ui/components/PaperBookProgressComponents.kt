package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.engine.RiskMath
import com.example.domain.model.ChallengeBookProgress
import com.example.domain.model.PaperBook
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.math.BigDecimal
import java.util.Locale

@Composable
fun PaperBookFilterStrip(
    selectedBook: PaperBook?,
    countsByBook: Map<PaperBook, Int>,
    totalCount: Int,
    onSelectBook: (PaperBook?) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(
            selected = selectedBook == null,
            onClick = { onSelectBook(null) },
            leadingIcon = {
                Icon(Icons.Rounded.Book, contentDescription = null, modifier = Modifier.size(15.dp))
            },
            label = { Text("All Books ($totalCount)") },
            modifier = Modifier.testTag("paper_book_filter_all"),
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.primary
            )
        )
        PaperBook.entries.forEach { book ->
            val count = countsByBook[book] ?: 0
            FilterChip(
                selected = selectedBook == book,
                onClick = { onSelectBook(if (selectedBook == book) null else book) },
                label = { Text("${book.shortLabel} ($count)") },
                modifier = Modifier.testTag("paper_book_filter_${book.id.lowercase()}"),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.primary
                )
            )
        }
    }
}

@Composable
fun ChallengeBookProgressCard(
    progress: ChallengeBookProgress,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val statusBg = when {
        progress.breached -> tradingColors.bearishContainer
        progress.passed -> tradingColors.bullishContainer
        else -> tradingColors.amberContainer
    }
    val statusFg = when {
        progress.breached -> tradingColors.bearish
        progress.passed -> tradingColors.bullish
        else -> tradingColors.amber
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("challenge_book_progress_card"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, statusFg.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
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
                        imageVector = Icons.Rounded.EmojiEvents,
                        contentDescription = null,
                        tint = statusFg,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "CHALLENGE ACCOUNT EVALUATION",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Surface(shape = RoundedCornerShape(8.dp), color = statusBg) {
                    Text(
                        text = progress.statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = statusFg,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("Return", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = String.format(Locale.US, "%+.2f%% / %.1f%%", progress.totalReturnPercent, progress.config.targetProfitPercent),
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (progress.totalReturnPercent >= 0.0) tradingColors.bullish else tradingColors.bearish
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Max DD Used", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = String.format(Locale.US, "%.2f%% / %.1f%%", progress.maxDrawdownPercent, progress.config.maxDrawdownPercent),
                        style = MonoPriceSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (progress.breached) tradingColors.bearish else MaterialTheme.colorScheme.onSurface
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Trades • Win%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val pnl = progress.realisedPnlInr.add(progress.unrealisedPnlInr)
                    Text(
                        text = "${progress.tradeCount} • ${progress.winRatePercent}% (${RiskMath.formatPortfolioInr(pnl, signed = true)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (pnl >= BigDecimal.ZERO) tradingColors.bullish else tradingColors.bearish,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Profit Target Progress", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LinearProgressIndicator(
                    progress = { progress.targetProgressRatio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = tradingColors.bullish
                )
                Text("Drawdown Budget Used", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LinearProgressIndicator(
                    progress = { progress.drawdownUsedRatio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = if (progress.drawdownUsedRatio > 0.75f) tradingColors.bearish else tradingColors.amber
                )
            }
        }
    }
}
