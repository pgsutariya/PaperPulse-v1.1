package com.example.ui.screens.chart

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.model.Order
import com.example.domain.model.OrderSide
import com.example.domain.model.OrderStatus
import com.example.domain.model.OrderType
import com.example.domain.model.Position
import com.example.domain.model.ProductType
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import com.example.ui.theme.LocalTradingColors
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

val SPOT_INDEX_SYMBOLS: List<String> = listOf(
    "NIFTY",
    "BANKNIFTY",
    "FINNIFTY",
    "SENSEX",
    "MIDCPNIFTY"
)

enum class ChartTapPickTarget(val label: String) {
    NONE("Off"),
    LIMIT_ENTRY("Entry"),
    STOP_LOSS("SL"),
    TARGET("Target")
}

enum class QuickRiskPreset(
    val label: String,
    val slPercent: Double?,
    val targetPercent: Double?
) {
    OFF("No SL/Tgt", null, null),
    SCALP("0.5% / 1%", 0.5, 1.0),
    INTRADAY("1% / 2%", 1.0, 2.0),
    SWING("2% / 4%", 2.0, 4.0)
}

data class TradeOnChartState(
    val expanded: Boolean = true,
    val lots: Int = 1,
    val productType: ProductType = ProductType.INTRADAY,
    val orderType: OrderType = OrderType.MARKET,
    val riskPreset: QuickRiskPreset = QuickRiskPreset.INTRADAY,
    val draftLimitPrice: Double? = null,
    val draftSlPrice: Double? = null,
    val draftTargetPrice: Double? = null,
    val activePickTarget: ChartTapPickTarget = ChartTapPickTarget.NONE,
    val directTapTradeMode: Boolean = true,
    val tappedOrderPrice: Double? = null,
    val isSubmitting: Boolean = false,
    val statusMessage: String? = null,
    val statusIsError: Boolean = false
)

/** Unified horizontal price line drawn on Native Canvas, TradingView, and GoCharting. */
data class ChartTradeOverlayLine(
    val price: Double,
    val label: String,
    val colorHex: String,
    val dashed: Boolean = true,
    val lineWidth: Float = 1.8f
)

fun buildTradeOverlayLines(
    position: Position?,
    ltp: BigDecimal?,
    tradeState: TradeOnChartState,
    segment: MarketSegment = MarketSegment.NSE,
    pendingOrders: List<Order> = emptyList()
): List<ChartTradeOverlayLine> {
    val lines = mutableListOf<ChartTradeOverlayLine>()
    if (position != null) {
        val avg = position.averageEntryPrice.toDouble()
        val pnl = ltp?.let {
            val diff = if (position.side == OrderSide.BUY) {
                it.subtract(position.averageEntryPrice)
            } else {
                position.averageEntryPrice.subtract(it)
            }
            diff.multiply(BigDecimal.valueOf(position.quantity.toLong()))
        }
        val pnlText = pnl?.let {
            val sign = if (it >= BigDecimal.ZERO) "+" else ""
            " $sign${RiskMath.formatCurrency(it, segment)}"
        }.orEmpty()
        lines += ChartTradeOverlayLine(
            price = avg,
            label = "${position.side.name} ${position.quantity}$pnlText",
            colorHex = if (position.side == OrderSide.BUY) "#22C55E" else "#EF4444",
            dashed = false,
            lineWidth = 2.2f
        )
        position.activeSlPrice?.let { sl ->
            lines += ChartTradeOverlayLine(
                price = sl.toDouble(),
                label = "POS SL",
                colorHex = "#EF4444",
                dashed = true,
                lineWidth = 1.6f
            )
        }
        position.activeTargetPrice?.let { tgt ->
            lines += ChartTradeOverlayLine(
                price = tgt.toDouble(),
                label = "POS TGT",
                colorHex = "#10B981",
                dashed = true,
                lineWidth = 1.6f
            )
        }
    }
    // Persistent horizontal lines for all active PENDING orders on this symbol
    pendingOrders
        .filter { it.status == OrderStatus.PENDING }
        .forEach { order ->
            val ordPrice = (order.limitPrice ?: order.triggerPrice)?.toDouble() ?: return@forEach
            if (ordPrice.isFinite() && ordPrice > 0.0) {
                lines += ChartTradeOverlayLine(
                    price = ordPrice,
                    label = "PEND ${order.side.name} ${order.orderType.label} ${order.quantity}",
                    colorHex = if (order.side == OrderSide.BUY) "#0EA5E9" else "#F59E0B",
                    dashed = true,
                    lineWidth = 1.8f
                )
            }
        }
    tradeState.tappedOrderPrice?.takeIf { it > 0.0 }?.let { tp ->
        lines += ChartTradeOverlayLine(
            price = tp,
            label = "TAP ORDER",
            colorHex = "#38BDF8",
            dashed = true,
            lineWidth = 1.9f
        )
    }
    tradeState.draftLimitPrice?.takeIf { it > 0.0 }?.let { lp ->
        lines += ChartTradeOverlayLine(
            price = lp,
            label = "DRAFT LMT",
            colorHex = "#38BDF8",
            dashed = true,
            lineWidth = 1.8f
        )
    }
    tradeState.draftSlPrice?.takeIf { it > 0.0 }?.let { sl ->
        lines += ChartTradeOverlayLine(
            price = sl,
            label = "DRAFT SL",
            colorHex = "#F97316",
            dashed = true,
            lineWidth = 1.6f
        )
    }
    tradeState.draftTargetPrice?.takeIf { it > 0.0 }?.let { tgt ->
        lines += ChartTradeOverlayLine(
            price = tgt,
            label = "DRAFT TGT",
            colorHex = "#14B8A6",
            dashed = true,
            lineWidth = 1.6f
        )
    }
    return lines
}

/**
 * Generates realistic OHLCV seed bars anchored to an instrument's live quote when local history
 * has not yet arrived, guaranteeing GoCharting and Indices Spot charts never render blank.
 */
object FallbackCandleSynthesizer {
    fun synthesize(
        symbol: String,
        timeframe: Timeframe,
        instrument: Instrument?,
        count: Int = 90
    ): List<Candle> {
        val anchor = instrument?.ltp?.toDouble()?.takeIf { it > 0.0 }
            ?: defaultAnchorFor(symbol)
        val prev = instrument?.previousClose?.toDouble()?.takeIf { it > 0.0 } ?: (anchor * 0.996)
        val stepSec = (timeframe.durationMillis / 1_000L).coerceAtLeast(60L)
        val nowSec = (Instant.now().epochSecond / stepSec) * stepSec
        val seed = abs(symbol.hashCode()) % 97
        val volBase = (instrument?.volume ?: 150_000L).coerceAtLeast(5_000L).toDouble() / count.coerceAtLeast(1)

        val bars = ArrayList<Candle>(count)
        var runningClose = prev
        for (i in 0 until count) {
            val t = i.toDouble() / (count - 1).coerceAtLeast(1)
            val targetMid = prev + (anchor - prev) * t
            val wave1 = sin((i + seed) * 0.28) * anchor * 0.0028
            val wave2 = sin((i * 0.73) + seed * 0.5) * anchor * 0.0014
            val open = runningClose
            val close = if (i == count - 1) anchor else (targetMid + wave1 + wave2).coerceAtLeast(anchor * 0.85)
            val bodyHi = max(open, close)
            val bodyLo = min(open, close)
            val wick = max(abs(close - open) * 0.45, anchor * 0.0008)
            val high = bodyHi + wick * (0.6 + 0.4 * abs(sin(i * 1.1 + seed)))
            val low = (bodyLo - wick * (0.6 + 0.4 * abs(sin(i * 0.9 + seed)))).coerceAtLeast(0.05)
            val volume = volBase * (0.7 + 0.6 * abs(sin(i * 0.65 + seed)))
            bars += Candle(
                timestamp = Instant.ofEpochSecond(nowSec - (count - 1 - i) * stepSec),
                open = round2(open),
                high = round2(high),
                low = round2(low),
                close = round2(close),
                volume = round2(volume)
            )
            runningClose = close
        }
        return bars
    }

    private fun round2(v: Double): Double =
        BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).toDouble()

    private fun defaultAnchorFor(symbol: String): Double = when (symbol.uppercase()) {
        "NIFTY" -> 24435.50
        "BANKNIFTY" -> 52080.00
        "FINNIFTY" -> 23842.60
        "SENSEX" -> 80245.30
        "MIDCPNIFTY" -> 12685.40
        "BTCUSDT" -> 91420.50
        "ETHUSDT" -> 3184.20
        else -> 1250.00
    }
}

/**
 * Horizontal live Indices Spot Chart selector strip (NIFTY, BANKNIFTY, FINNIFTY, SENSEX, MIDCPNIFTY).
 */
@Composable
fun IndicesSpotChartStrip(
    spotInstruments: List<Instrument>,
    selectedSymbol: String,
    onSelectSpotSymbol: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (spotInstruments.isEmpty()) return
    val tradingColors = LocalTradingColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "INDICES SPOT",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        spotInstruments.forEach { inst ->
            val isSelected = inst.symbol.equals(selectedSymbol, ignoreCase = true)
            val pct = inst.changePercent.toDouble()
            val pctColor = if (pct >= 0.0) tradingColors.bullish else tradingColors.bearish
            val sign = if (pct >= 0.0) "+" else ""
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = BorderStroke(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .clickable { onSelectSpotSymbol(inst.symbol) }
                    .testTag("spot_index_chip_${inst.symbol.lowercase()}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = inst.symbol,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = RiskMath.formatPrice(inst.ltp, inst.segment),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "$sign${String.format(Locale.US, "%.2f", pct)}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = pctColor
                    )
                }
            }
        }
    }
}

/**
 * Compact scrollable Watchlist strip inside ChartScreen for 1-tap symbol switching without
 * leaving the active chart.
 */
@Composable
fun QuickWatchlistSwitchStrip(
    instruments: List<Instrument>,
    selectedSymbol: String,
    onSelectSymbol: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (instruments.isEmpty()) return
    val tradingColors = LocalTradingColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "WATCHLIST",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.secondary
        )
        instruments.forEach { inst ->
            val isSelected = inst.symbol.equals(selectedSymbol, ignoreCase = true)
            val pct = inst.changePercent.toDouble()
            val pctColor = if (pct >= 0.0) tradingColors.bullish else tradingColors.bearish
            val sign = if (pct >= 0.0) "+" else ""
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = BorderStroke(
                    width = if (isSelected) 1.5.dp else 1.dp,
                    color = if (isSelected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .clickable { onSelectSymbol(inst.symbol) }
                    .testTag("chart_quick_watchlist_${inst.symbol.lowercase()}")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = inst.symbol,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = RiskMath.formatPrice(inst.ltp, inst.segment),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "$sign${String.format(Locale.US, "%.2f", pct)}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = pctColor
                    )
                }
            }
        }
    }
}

/**
 * Interactive Trade-on-Chart dock placed strictly BELOW the chart surface (never overlapping WebView).
 * Supports 1-tap Market/Limit BUY & SELL, tap-on-chart Entry/SL/Target line picking, quick lot &
 * risk presets, and a live Open Position P&L bar with 1-tap Exit.
 */
@Composable
fun TradeOnChartDock(
    symbol: String,
    instrument: Instrument?,
    openPosition: Position?,
    state: TradeOnChartState,
    onAdjustLots: (Int) -> Unit,
    onSelectOrderType: (OrderType) -> Unit,
    onToggleProduct: () -> Unit,
    onSelectRiskPreset: (QuickRiskPreset) -> Unit,
    onSelectPickTarget: (ChartTapPickTarget) -> Unit,
    onClearDraftLevels: () -> Unit,
    onPlaceOrder: (OrderSide) -> Unit,
    onExitPosition: () -> Unit,
    onOpenFullTicket: (() -> Unit)? = null,
    pendingOrders: List<Order> = emptyList(),
    onCancelPendingOrder: ((String) -> Unit)? = null,
    onToggleDirectTapTrade: (() -> Unit)? = null,
    priceFreshness: com.example.data.cache.PriceFreshness = com.example.data.cache.PriceFreshness.LIVE,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    val seg = instrument?.segment ?: MarketSegment.NSE
    val ltp = instrument?.ltp
    val lotSize = (instrument?.lotSize ?: 1).coerceAtLeast(1)
    val totalQty = state.lots * lotSize

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("trade_on_chart_dock"),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Live Open Position Bar (if active on this symbol)
            if (openPosition != null) {
                val pnl = ltp?.let {
                    val diff = if (openPosition.side == OrderSide.BUY) {
                        it.subtract(openPosition.averageEntryPrice)
                    } else {
                        openPosition.averageEntryPrice.subtract(it)
                    }
                    diff.multiply(BigDecimal.valueOf(openPosition.quantity.toLong()))
                } ?: BigDecimal.ZERO
                val pnlColor = if (pnl >= BigDecimal.ZERO) tradingColors.bullish else tradingColors.bearish
                val sign = if (pnl >= BigDecimal.ZERO) "+" else ""
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = pnlColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, pnlColor.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "OPEN ${openPosition.side.name} • Qty ${openPosition.quantity} @ ${RiskMath.formatPrice(openPosition.averageEntryPrice, seg)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Live P&L: $sign${RiskMath.formatCurrency(pnl, seg)}" +
                                    (openPosition.activeSlPrice?.let { " • SL ${RiskMath.formatPrice(it, seg)}" }.orEmpty()) +
                                    (openPosition.activeTargetPrice?.let { " • Tgt ${RiskMath.formatPrice(it, seg)}" }.orEmpty()),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = pnlColor
                            )
                        }
                        Button(
                            onClick = onExitPosition,
                            enabled = !state.isSubmitting,
                            colors = ButtonDefaults.buttonColors(containerColor = tradingColors.bearish),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("trade_on_chart_exit_button")
                        ) {
                            Text("EXIT", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Active Pending Orders Strip (drawn as persistent horizontal lines on chart)
            val activePending = pendingOrders.filter { it.status == OrderStatus.PENDING }
            if (activePending.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    activePending.forEach { ord ->
                        val ordPrice = ord.limitPrice ?: ord.triggerPrice
                        val badgeCol = if (ord.side == OrderSide.BUY) Color(0xFF0EA5E9) else tradingColors.amber
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = badgeCol.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, badgeCol.copy(alpha = 0.45f)),
                            modifier = Modifier.testTag("toc_pending_order_${ord.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "PEND ${ord.side.name} ${ord.orderType.label} ${ord.quantity}" +
                                        (ordPrice?.let { " @ ${RiskMath.formatPrice(it, seg)}" }.orEmpty()),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (onCancelPendingOrder != null) {
                                    IconButton(
                                        onClick = { onCancelPendingOrder(ord.id) },
                                        modifier = Modifier.size(24.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = "Cancel pending order",
                                            tint = tradingColors.bearish,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Row 1: Lots stepper + Order Type (MKT/LMT) + Product + Full Ticket shortcut
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onAdjustLots((state.lots - 1).coerceAtLeast(1)) },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("toc_lots_minus")
                        ) {
                            Icon(Icons.Rounded.Remove, contentDescription = "Decrease lots", modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = if (lotSize > 1) "${state.lots}L ($totalQty)" else "Qty $totalQty",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        IconButton(
                            onClick = { onAdjustLots((state.lots + 1).coerceAtMost(100)) },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("toc_lots_plus")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = "Increase lots", modifier = Modifier.size(16.dp))
                        }
                    }
                }

                FilterChip(
                    selected = state.orderType == OrderType.MARKET,
                    onClick = { onSelectOrderType(OrderType.MARKET) },
                    label = { Text("MKT", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("toc_order_market")
                )
                FilterChip(
                    selected = state.orderType == OrderType.LIMIT,
                    onClick = { onSelectOrderType(OrderType.LIMIT) },
                    label = {
                        val txt = state.draftLimitPrice?.let { "LMT ${String.format(Locale.US, "%.1f", it)}" } ?: "LMT"
                        Text(txt, style = MaterialTheme.typography.labelSmall)
                    },
                    modifier = Modifier.testTag("toc_order_limit")
                )
                FilterChip(
                    selected = state.productType == ProductType.INTRADAY,
                    onClick = onToggleProduct,
                    label = { Text(if (state.productType == ProductType.INTRADAY) "MIS" else "NRML", style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("toc_product_toggle")
                )

                QuickRiskPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = state.riskPreset == preset && state.draftSlPrice == null && state.draftTargetPrice == null,
                        onClick = { onSelectRiskPreset(preset) },
                        label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("toc_risk_${preset.name.lowercase()}")
                    )
                }

                if (onOpenFullTicket != null) {
                    OutlinedButton(
                        onClick = onOpenFullTicket,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier
                            .height(34.dp)
                            .testTag("toc_full_ticket_button")
                    ) {
                        Text("Ticket", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            // Row 2: Tap-on-Chart Price Pickers (Entry / SL / Target)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.TouchApp,
                    contentDescription = "Tap chart to set price",
                    modifier = Modifier.size(16.dp),
                    tint = if (state.activePickTarget != ChartTapPickTarget.NONE) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Text(
                    text = if (state.activePickTarget != ChartTapPickTarget.NONE) {
                        "Tap chart for ${state.activePickTarget.label}:"
                    } else {
                        "Tap Chart:"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.activePickTarget != ChartTapPickTarget.NONE) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                if (onToggleDirectTapTrade != null) {
                    FilterChip(
                        selected = state.directTapTradeMode,
                        onClick = onToggleDirectTapTrade,
                        label = {
                            Text(
                                text = if (state.directTapTradeMode) "⚡ Tap-to-Order ON" else "Tap-to-Order",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (state.directTapTradeMode) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        modifier = Modifier.testTag("toc_direct_tap_trade_toggle")
                    )
                }
                listOf(
                    ChartTapPickTarget.LIMIT_ENTRY to state.draftLimitPrice,
                    ChartTapPickTarget.STOP_LOSS to state.draftSlPrice,
                    ChartTapPickTarget.TARGET to state.draftTargetPrice
                ).forEach { (target, priceVal) ->
                    val isPicking = state.activePickTarget == target
                    val valueText = priceVal?.let { " ${String.format(Locale.US, "%.1f", it)}" }.orEmpty()
                    FilterChip(
                        selected = isPicking || priceVal != null,
                        onClick = {
                            onSelectPickTarget(if (isPicking) ChartTapPickTarget.NONE else target)
                        },
                        label = {
                            Text(
                                text = "${target.label}$valueText",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isPicking) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = when (target) {
                                ChartTapPickTarget.STOP_LOSS -> tradingColors.bearish.copy(alpha = 0.2f)
                                ChartTapPickTarget.TARGET -> tradingColors.bullish.copy(alpha = 0.2f)
                                else -> MaterialTheme.colorScheme.primaryContainer
                            }
                        ),
                        modifier = Modifier.testTag("toc_pick_${target.name.lowercase()}")
                    )
                }
                if (state.draftLimitPrice != null || state.draftSlPrice != null || state.draftTargetPrice != null) {
                    IconButton(
                        onClick = onClearDraftLevels,
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("toc_clear_levels")
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear draft chart lines", modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Status / feedback banner
            if (!state.statusMessage.isNullOrBlank()) {
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.statusIsError) tradingColors.bearish else tradingColors.bullish
                )
            }

            // Row 3: 1-Tap BUY / SELL execution buttons (with STALE/CLOSED indicator when non-live)
            if (priceFreshness != com.example.data.cache.PriceFreshness.LIVE) {
                val badgeColor = if (priceFreshness == com.example.data.cache.PriceFreshness.STALE) {
                    tradingColors.amber
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("trade_on_chart_freshness_badge")
                ) {
                    Text(
                        text = if (priceFreshness == com.example.data.cache.PriceFreshness.STALE) {
                            "STALE PRICE — Waiting for live tick (orders/triggers paused)"
                        } else {
                            "MARKET CLOSED — Showing last traded price"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            val priceTag = when {
                state.orderType == OrderType.LIMIT && state.draftLimitPrice != null ->
                    "@ ${String.format(Locale.US, "%.2f", state.draftLimitPrice)}"
                ltp != null -> "@ ${RiskMath.formatPrice(ltp, seg)}"
                else -> "MKT"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { onPlaceOrder(OrderSide.BUY) },
                    enabled = !state.isSubmitting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tradingColors.bullish,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("trade_on_chart_buy_button")
                ) {
                    Text(
                        text = "BUY $symbol $priceTag",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                Button(
                    onClick = { onPlaceOrder(OrderSide.SELL) },
                    enabled = !state.isSubmitting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tradingColors.bearish,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("trade_on_chart_sell_button")
                ) {
                    Text(
                        text = "SELL $symbol $priceTag",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Interactive floating overlay shown over the native PriceChartCanvas when the user taps a Y-axis
 * price coordinate in Tap-to-Order mode, enabling 1-tap Buy/Sell Limit or SL-M placement.
 */
@Composable
fun ChartTapOrderOverlayBar(
    symbol: String,
    tappedPrice: Double,
    ltp: Double?,
    lots: Int,
    lotSize: Int,
    segment: MarketSegment,
    isSubmitting: Boolean,
    onPlaceOrder: (OrderSide) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onSetPriceAlert: (() -> Unit)? = null
) {
    val colors = LocalTradingColors.current
    val qty = (lots * lotSize.coerceAtLeast(1)).coerceAtLeast(1)
    val isBelowLtp = ltp == null || tappedPrice <= ltp
    val buyLabel = if (isBelowLtp) "BUY LIMIT" else "BUY SL-M"
    val sellLabel = if (isBelowLtp) "SELL SL-M" else "SELL LIMIT"
    val formattedPrice = RiskMath.formatPrice(BigDecimal.valueOf(tappedPrice).setScale(2, RoundingMode.HALF_UP), segment)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
        shadowElevation = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("chart_tap_order_overlay")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Tap Order • $symbol @ $formattedPrice (Qty $qty)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (onSetPriceAlert != null) {
                    IconButton(
                        onClick = onSetPriceAlert,
                        modifier = Modifier.testTag("chart_tap_set_alert")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = "Set price alert at $formattedPrice",
                            tint = colors.amber,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("chart_tap_order_dismiss")
                ) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Dismiss chart tap order",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onPlaceOrder(OrderSide.BUY) },
                    enabled = !isSubmitting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.bullish,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("chart_tap_order_buy")
                ) {
                    Text(
                        text = "$buyLabel @ $formattedPrice",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                Button(
                    onClick = { onPlaceOrder(OrderSide.SELL) },
                    enabled = !isSubmitting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.bearish,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("chart_tap_order_sell")
                ) {
                    Text(
                        text = "$sellLabel @ $formattedPrice",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

