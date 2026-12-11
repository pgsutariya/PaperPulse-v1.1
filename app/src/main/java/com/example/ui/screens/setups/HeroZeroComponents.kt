package com.example.ui.screens.setups

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.MarketSegment
import com.example.domain.options.HeroZeroPlan
import com.example.domain.scan.ScanUniverse
import com.example.domain.signal.Timeframe
import com.example.ui.components.formatSignalCurrencyPrice
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.TradingExtendedColors
import java.util.Locale

/**
 * High-contrast expiry-day Hero Zero Gamma Ticket embedded inside a [DataDashSignalCard].
 *
 * Surfaces the 1–2 step OTM contract strike, Hero Score, active expiry time window,
 * Brenner–Subrahmanyam 0-DTE premium estimate with asymmetric 2x / 3x / 5x payoff ladder,
 * institutional OI-wall/PCR catalyst, and hard pre-close + capital cap rules.
 */
@Composable
internal fun HeroZeroTicketPanel(
    plan: HeroZeroPlan,
    segment: MarketSegment,
    colors: TradingExtendedColors,
    modifier: Modifier = Modifier
) {
    val directionColor = if (plan.isBullish) colors.bullish else colors.bearish
    val sideTag = if (plan.isBullish) "BUY CE" else "BUY PE"

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.amber.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.42f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("hero_zero_ticket_${plan.underlying.lowercase(Locale.US)}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top bar: Bolt + HERO ZERO · 0d DTE + Window Badge + Hero Score
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = "Hero Zero expiry gamma trade",
                        tint = colors.amber,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (plan.isLiveExpiryDay) "HERO ZERO · 0d DTE" else "HERO ZERO · ${plan.daysToExpiry}d DTE",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.amber,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HeroPill(
                        text = plan.window.badge,
                        tint = colors.amber
                    )
                    HeroPill(
                        text = "Score ${plan.heroScore}",
                        tint = directionColor
                    )
                }
            }

            // Contract Callout: Strike + Side Pill + Estimated 0-DTE OTM Premium
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = plan.contractLabel,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        HeroPill(text = sideTag, tint = directionColor)
                    }
                    Text(
                        text = plan.archetype.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "Est. OTM",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = formatSignalCurrencyPrice(plan.estimatedOptionPremium, segment),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.amber
                    )
                }
            }

            // Asymmetric 2x / 3x / 5x Payoff Ladder
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PayoffTargetTile(
                    label = "2x · Book 50%",
                    value = formatSignalCurrencyPrice(plan.target2xPremium, segment),
                    tint = colors.bullish,
                    modifier = Modifier.weight(1f)
                )
                PayoffTargetTile(
                    label = "3x · Trail",
                    value = formatSignalCurrencyPrice(plan.target3xPremium, segment),
                    tint = colors.bullish,
                    modifier = Modifier.weight(1f)
                )
                PayoffTargetTile(
                    label = "5x · Hero",
                    value = formatSignalCurrencyPrice(plan.target5xPremium, segment),
                    tint = colors.amber,
                    modifier = Modifier.weight(1f)
                )
            }

            // Catalyst, Square-Off & Capital Cap Discipline
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = plan.catalyst,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = plan.exitRule,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = "High-risk option premium warning",
                        tint = colors.amber,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = plan.capitalRule,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = colors.amber,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Shown on the Hero Zero filter tab when no 0-DTE expiry-day setups are active yet.
 * Explains the expiry-day activation playbook and displays the nearest upcoming expiries
 * sorted by DTE countdown so traders can track candidate OTM strikes all week.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HeroZeroExpiryRadarView(
    upcomingWatch: List<HeroZeroPlan>,
    isScanning: Boolean,
    onClearFilter: () -> Unit,
    onScanNow: () -> Unit,
    onOpenOptionChain: (underlying: String) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit
) {
    val colors = LocalTradingColors.current

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("hero_zero_expiry_radar"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "hero_zero_playbook_card") {
            Card(
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, colors.amber.copy(alpha = 0.45f)),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.amber.copy(alpha = 0.14f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = "Hero Zero Expiry Radar",
                                tint = colors.amber,
                                modifier = Modifier
                                    .padding(8.dp)
                                    .size(22.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Hero Zero · Expiry Day Radar",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "No live 0d DTE expiry setups active right now",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.amber,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Text(
                        text = "Hero Zero trades fire automatically on 0d DTE (Expiry Day) when OI-wall short covering, PCR traps, or Max Pain breakaways align during the afternoon OI-breakout and final-hour / 3:00 PM gamma blast windows.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HeroPill(text = "0d DTE Only", tint = colors.amber)
                        HeroPill(text = "1–2 Step OTM CE/PE", tint = MaterialTheme.colorScheme.primary)
                        HeroPill(text = "2x / 3x / 5x Ladder", tint = colors.bullish)
                        HeroPill(text = "1–2% Max Risk Cap", tint = colors.bearish)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onClearFilter,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("hero_zero_radar_show_all_button")
                        ) {
                            Text("Show All Signals", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Button(
                            onClick = onScanNow,
                            enabled = !isScanning,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("hero_zero_radar_scan_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Scan option chains",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isScanning) "Scanning…" else "Scan Now")
                        }
                    }
                }
            }
        }

        if (upcomingWatch.isNotEmpty()) {
            item(key = "hero_zero_upcoming_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Upcoming Expiries Watchlist",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${upcomingWatch.size} contracts",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            items(upcomingWatch, key = { "radar_${it.underlying}_${it.expiry}" }) { plan ->
                HeroZeroUpcomingCard(
                    plan = plan,
                    colors = colors,
                    onOpenOptionChain = onOpenOptionChain,
                    onOpenChart = onOpenChart
                )
            }
        }
    }
}

@Composable
private fun HeroZeroUpcomingCard(
    plan: HeroZeroPlan,
    colors: TradingExtendedColors,
    onOpenOptionChain: (underlying: String) -> Unit,
    onOpenChart: (symbol: String, timeframe: String) -> Unit
) {
    val segment = ScanUniverse.defaultSegment(plan.underlying)
    val directionColor = if (plan.isBullish) colors.bullish else colors.bearish
    val biasLabel = if (plan.isBullish) "Bullish CE" else "Bearish PE"

    Card(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, colors.border),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hero_zero_radar_card_${plan.underlying.lowercase(Locale.US)}")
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = plan.contractLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Expiry ${plan.expiry} · Spot ${formatSignalCurrencyPrice(plan.spot, segment)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HeroPill(text = "${plan.daysToExpiry}d DTE", tint = colors.amber)
                    HeroPill(text = biasLabel, tint = directionColor)
                }
            }

            Text(
                text = plan.catalyst,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PayoffTargetTile(
                    label = "Trigger Spot",
                    value = formatSignalCurrencyPrice(plan.breakoutTrigger, segment),
                    tint = directionColor,
                    modifier = Modifier.weight(1f)
                )
                PayoffTargetTile(
                    label = "Est. 0-DTE",
                    value = formatSignalCurrencyPrice(plan.estimatedOptionPremium, segment),
                    tint = colors.amber,
                    modifier = Modifier.weight(1f)
                )
                PayoffTargetTile(
                    label = "Hero Score",
                    value = "${plan.heroScore}/100",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(color = colors.border.copy(alpha = 0.55f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onOpenOptionChain(plan.underlying) },
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("hero_zero_radar_chain_${plan.underlying.lowercase(Locale.US)}"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GridOn,
                        contentDescription = "Open option chain for ${plan.underlying}",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Chain")
                }
                OutlinedButton(
                    onClick = { onOpenChart(plan.underlying, Timeframe.M5.name) },
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("hero_zero_radar_chart_${plan.underlying.lowercase(Locale.US)}"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CandlestickChart,
                        contentDescription = "Open 5m chart for ${plan.underlying}",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Chart")
                }
            }
        }
    }
}

@Composable
private fun HeroPill(
    text: String,
    tint: Color
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = tint.copy(alpha = 0.14f),
        border = BorderStroke(0.75.dp, tint.copy(alpha = 0.35f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun PayoffTargetTile(
    label: String,
    value: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.75.dp, tint.copy(alpha = 0.28f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
