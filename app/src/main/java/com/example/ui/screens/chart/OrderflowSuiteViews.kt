package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.depth.DepthCapability
import com.example.domain.depth.DepthLevel
import com.example.domain.depth.DepthSnapshot
import com.example.domain.orderflow.AggressorSide
import com.example.domain.orderflow.CotAvailability
import com.example.domain.orderflow.MarketProfileResult
import com.example.domain.orderflow.OrderflowTradeEvent
import com.example.domain.orderflow.PowerTradeBar
import com.example.domain.orderflow.VolumeProfileResult
import com.example.ui.theme.LocalTradingColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val IST_TIME_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
private val TAPE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ENGLISH)
private val POWER_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm:ss", Locale.ENGLISH)

private enum class ProfileMode(val label: String) {
    VOLUME_PROFILE("Volume Profile"),
    MARKET_PROFILE("Market Profile (TPO)")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VolumeAndMarketProfileSection(
    volumeProfile: VolumeProfileResult,
    marketProfile: MarketProfileResult
) {
    var mode by rememberSaveable { mutableStateOf(ProfileMode.VOLUME_PROFILE) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            ProfileMode.entries.forEachIndexed { idx, option ->
                SegmentedButton(
                    selected = mode == option,
                    onClick = { mode = option },
                    shape = SegmentedButtonDefaults.itemShape(idx, ProfileMode.entries.size),
                    modifier = Modifier.testTag("orderflow_profile_mode_${option.name.lowercase(Locale.US)}")
                ) {
                    Text(option.label, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        when (mode) {
            ProfileMode.VOLUME_PROFILE -> VolumeProfileHistogram(volumeProfile)
            ProfileMode.MARKET_PROFILE -> MarketProfileTpoView(marketProfile)
        }
    }
}

@Composable
private fun VolumeProfileHistogram(profile: VolumeProfileResult) {
    val colors = LocalTradingColors.current
    if (profile.bins.isEmpty()) {
        Text(
            text = "Insufficient OHLCV candles to build visible-range Volume Profile.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }

    val maxBin = profile.maxBinVolume.coerceAtLeast(1e-6)
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.testTag("orderflow_volume_profile_view")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            StatPill("POC", formatOrderflowPrice(profile.pocPrice), colors.amber)
            StatPill("VAH (70%)", formatOrderflowPrice(profile.valueAreaHigh), colors.bullish)
            StatPill("VAL (70%)", formatOrderflowPrice(profile.valueAreaLow), colors.bearish)
            StatPill("Range Vol", formatCompactVol(profile.totalVolume))
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                profile.bins.take(18).forEach { bin ->
                    val fraction = (bin.volume / maxBin).toFloat().coerceIn(0.02f, 1f)
                    val barColor = when {
                        bin.isPoc -> colors.amber
                        bin.inValueArea -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.30f)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = formatOrderflowPrice(bin.priceLevel),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = if (bin.isPoc) FontWeight.Bold else FontWeight.Normal,
                            color = if (bin.isPoc) colors.amber else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.width(64.dp)
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(12.dp)
                                .background(
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                    RoundedCornerShape(3.dp)
                                )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction)
                                    .fillMaxHeight()
                                    .background(barColor, RoundedCornerShape(3.dp))
                            )
                        }
                        Text(
                            text = formatCompactVol(bin.volume),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(44.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarketProfileTpoView(profile: MarketProfileResult) {
    val colors = LocalTradingColors.current
    if (profile.rows.isEmpty()) {
        Text(
            text = "Insufficient OHLCV candles to build Market Profile (TPO).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.testTag("orderflow_market_profile_tpo_view")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            StatPill("TPO POC", formatOrderflowPrice(profile.pocPrice), colors.amber)
            StatPill("VAH", formatOrderflowPrice(profile.valueAreaHigh), colors.bullish)
            StatPill("VAL", formatOrderflowPrice(profile.valueAreaLow), colors.bearish)
            StatPill("30m Brackets", "${profile.bracketCount}")
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                profile.rows.take(18).forEach { row ->
                    val letterColor = when {
                        row.isPoc -> colors.amber
                        row.inValueArea -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = formatOrderflowPrice(row.priceLevel),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            fontWeight = if (row.isPoc) FontWeight.Bold else FontWeight.Normal,
                            color = if (row.isPoc) colors.amber else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.width(64.dp)
                        )
                        Text(
                            text = row.letters.ifEmpty { "·" },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = if (row.isPoc) FontWeight.Bold else FontWeight.Medium,
                            color = letterColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${row.count}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DomAndTimeSalesSection(
    depthCapability: DepthCapability,
    depthSnapshot: DepthSnapshot?,
    hasTickFeed: Boolean,
    recentTrades: List<OrderflowTradeEvent>
) {
    val colors = LocalTradingColors.current

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 1. Depth of Market (DOM) — strictly gated behind L2/L3 capability
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "DOM (Level 2 Order Book)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    OrderflowBadge(
                        text = depthCapability.shortLabel,
                        container = if (depthCapability.supportsDom) colors.bullish.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.surfaceVariant,
                        content = if (depthCapability.supportsDom) colors.bullish
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!depthCapability.supportsDom) {
                    GatedFeatureNotice(
                        headline = "Requires L2 depth — upgrade feed",
                        detail = "Current segment provides ${depthCapability.label}. Switch to a Crypto pair with Binance Live enabled, or upgrade Indian SmartStream to Full/Quote mode when available.",
                        testTag = "orderflow_dom_gated_notice"
                    )
                } else if (depthSnapshot == null || (depthSnapshot.bids.isEmpty() && depthSnapshot.asks.isEmpty())) {
                    Text(
                        text = "Connected to L2 depth — waiting for initial order-book snapshot…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("orderflow_dom_waiting_notice")
                    )
                } else {
                    DomLadderTable(snapshot = depthSnapshot)
                }
            }
        }

        // 2. Time & Sales — strictly gated behind real tick/trade feed
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Time & Sales (Trade Tape)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )

                if (!hasTickFeed) {
                    GatedFeatureNotice(
                        headline = "Requires tick feed",
                        detail = "Individual trade prints with aggressor side are available on tick-streaming feeds (e.g., Crypto via Binance @trade).",
                        testTag = "orderflow_tape_gated_notice"
                    )
                } else if (recentTrades.isEmpty()) {
                    Text(
                        text = "Tick stream active — waiting for next executed trade print…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("orderflow_tape_waiting_notice")
                    )
                } else {
                    TimeAndSalesList(trades = recentTrades.take(15))
                }
            }
        }
    }
}

@Composable
private fun DomLadderTable(snapshot: DepthSnapshot) {
    val colors = LocalTradingColors.current
    val asks = snapshot.asks.take(8).reversed() // Highest ask on top, best ask right above spread
    val bids = snapshot.bids.take(8)            // Best bid right below spread
    val maxQty = (asks + bids).maxOfOrNull { it.quantity.toDouble() }?.coerceAtLeast(1e-6) ?: 1.0

    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.testTag("orderflow_dom_ladder")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Price", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Quantity", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        asks.forEach { level ->
            DomLevelRow(level = level, maxQty = maxQty, barColor = colors.bearish)
        }
        Surface(
            shape = RoundedCornerShape(4.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Spread: ${formatOrderflowPrice(snapshot.spread)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Bids ${formatCompactVol(snapshot.totalBidQuantity.toDouble())} / Asks ${formatCompactVol(snapshot.totalAskQuantity.toDouble())}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        bids.forEach { level ->
            DomLevelRow(level = level, maxQty = maxQty, barColor = colors.bullish)
        }
    }
}

@Composable
private fun DomLevelRow(
    level: DepthLevel,
    maxQty: Double,
    barColor: Color
) {
    val fraction = (level.quantity.toDouble() / maxQty).toFloat().coerceIn(0.04f, 1f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(20.dp)
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .background(barColor.copy(alpha = 0.16f), RoundedCornerShape(3.dp))
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp)
                .align(Alignment.Center),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = formatOrderflowPrice(level.price),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = barColor
            )
            Text(
                text = formatCompactVol(level.quantity.toDouble()),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun TimeAndSalesList(trades: List<OrderflowTradeEvent>) {
    val colors = LocalTradingColors.current
    Column(
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.testTag("orderflow_time_and_sales_list")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Time (IST)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Price", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Size", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Side", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(color = colors.border)
        trades.forEach { trade ->
            val ts = Instant.ofEpochMilli(trade.timestampMillis).atZone(IST_TIME_ZONE).format(TAPE_TIME_FMT)
            val sideColor = when (trade.aggressorSide) {
                AggressorSide.BUY -> colors.bullish
                AggressorSide.SELL -> colors.bearish
                AggressorSide.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val sideLabel = when (trade.aggressorSide) {
                AggressorSide.BUY -> "BUY"
                AggressorSide.SELL -> "SELL"
                AggressorSide.UNKNOWN -> "EST"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 1.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(ts, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(formatOrderflowPrice(trade.price), fontFamily = FontFamily.Monospace, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = sideColor)
                Text(formatCompactVol(trade.volume), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface)
                Text(sideLabel, fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = sideColor)
            }
        }
    }
}

@Composable
internal fun PowerTradesAndCotSection(
    powerTrades: List<PowerTradeBar>,
    cotAvailability: CotAvailability
) {
    val colors = LocalTradingColors.current

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Power Trades card
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("orderflow_power_trades_card")
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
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
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = "Power Trades",
                            tint = colors.amber,
                            modifier = Modifier.height(18.dp)
                        )
                        Text(
                            text = "Power Trades (Vol > 3× Avg20 & Range > 2× ATR)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OrderflowBadge(
                        text = "${powerTrades.size}",
                        container = colors.amber.copy(alpha = 0.16f),
                        content = colors.amber
                    )
                }

                if (powerTrades.isEmpty()) {
                    Text(
                        text = "No bars in the visible window exceed both 3× 20-bar average volume and 2× ATR(14).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    powerTrades.takeLast(8).reversed().forEach { bar ->
                        val ts = Instant.ofEpochMilli(bar.barStartMillis).atZone(IST_TIME_ZONE).format(POWER_TIME_FMT)
                        val dirColor = if (bar.isBullish) colors.bullish else colors.bearish
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = dirColor.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, dirColor.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "${if (bar.isBullish) "BULL" else "BEAR"} • ${formatOrderflowPrice(bar.closePrice)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = dirColor
                                    )
                                    Text(
                                        text = ts,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = String.format(Locale.US, "Vol %.1f× Avg20", bar.volumeMultiple),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = String.format(Locale.US, "Range %.1f× ATR", bar.rangeAtrMultiple),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Honest COT Placeholder Card
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("orderflow_cot_unavailable_card")
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "COT (Commitment of Traders)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    OrderflowBadge(
                        text = cotAvailability.statusLabel,
                        container = MaterialTheme.colorScheme.surfaceVariant,
                        content = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "COT data unavailable",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.height(18.dp)
                    )
                    Text(
                        text = cotAvailability.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun GatedFeatureNotice(
    headline: String,
    detail: String,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = headline,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
