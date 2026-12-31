package com.example.ui.screens.signals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.signal.SignalUiItem
import com.example.domain.signal.SignalConfidence
import com.example.ui.theme.LocalTradingColors

/**
 * Real-time Tiers breakdown for Active Signals (`SignalsTab.ACTIVE`).
 * Groups live active signals by [SignalConfidence] and Timeframe using real state counts only.
 */
internal fun LazyListScope.activeSignalsTiersItems(
    items: List<SignalUiItem>
) {
    item(key = "active_tiers_header") {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("active_signals_tiers_header")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "Active Signals by Confidence Tier",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "${items.size} active signal(s) grouped by conviction tier and timeframe.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    items(SignalConfidence.entries.sortedByDescending { it.rank }, key = { "active_tier_${it.name}" }) { conf ->
        val group = items.filter { it.signal.confidence == conf }
        val triggered = group.count { it.triggeredAtMillis != null }
        val breakEven = group.count { it.breakEvenAtMillis != null }
        val t1Reached = group.count { it.t1ReachedAtMillis != null }
        ActiveTierCard(
            title = "${conf.label} Confidence",
            total = group.size,
            triggered = triggered,
            breakEven = breakEven,
            t1Reached = t1Reached,
            testTag = "active_tier_card_${conf.name.lowercase()}"
        )
    }

    val byTimeframe = items.groupBy { it.signal.timeframe }
        .entries
        .sortedBy { it.key.ordinal }
    if (byTimeframe.isNotEmpty()) {
        item(key = "active_tiers_tf_card") {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "By Timeframe",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    byTimeframe.forEachIndexed { idx, (tf, group) ->
                        if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                tf.label,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "${group.size} active • ${group.count { it.triggeredAtMillis != null }} triggered",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveTierCard(
    title: String,
    total: Int,
    triggered: Int,
    breakEven: Int,
    t1Reached: Int,
    testTag: String
) {
    val colors = LocalTradingColors.current
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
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
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        "$total live",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TierStatCol("Armed", "${(total - triggered).coerceAtLeast(0)}")
                TierStatCol("Triggered", "$triggered")
                TierStatCol("SL at Cost", "$breakEven")
                TierStatCol("T1 Reached", "$t1Reached")
            }
        }
    }
}

@Composable
private fun TierStatCol(label: String, value: String) {
    Column {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold
        )
    }
}
