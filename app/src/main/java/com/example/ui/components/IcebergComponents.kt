package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.iceberg.DetectedIcebergMarker
import com.example.domain.iceberg.DetectedIcebergStatus
import com.example.domain.iceberg.DomDepthSnapshot
import com.example.domain.iceberg.IcebergOrder
import com.example.domain.iceberg.IcebergOrderEngine
import com.example.domain.iceberg.IcebergOrderStatus
import com.example.domain.iceberg.IcebergSliceMode
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Module 1: Full Iceberg Order entry modal bottom sheet supporting Total Qty, Limit Price,
 * Disclosed Qty vs Split Legs (2..20), and NSE/BSE F&O Freeze Limit auto-splitting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IcebergOrderTicketSheet(
    symbol: String,
    segment: MarketSegment,
    defaultSide: OrderSide,
    defaultLimitPrice: Double,
    lotSize: Int,
    onSubmit: (
        side: OrderSide,
        limitPrice: Double,
        totalQty: Long,
        sliceMode: IcebergSliceMode,
        disclosedQty: Long?,
        splitLegs: Int?,
        applyFreezeAutoSplit: Boolean
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val safeLot = lotSize.coerceAtLeast(1)
    val freezeLimit = remember(symbol, segment) { IcebergOrderEngine.freezeLimitFor(symbol, segment) }

    var side by remember { mutableStateOf(defaultSide) }
    var totalQtyText by remember { mutableStateOf((safeLot * 10).toString()) }
    var limitPriceText by remember { mutableStateOf(String.format(Locale.US, "%.2f", defaultLimitPrice.coerceAtLeast(0.05))) }
    var sliceMode by remember { mutableStateOf(IcebergSliceMode.DISCLOSED_QTY) }
    var disclosedQtyText by remember { mutableStateOf((safeLot * 2).toString()) }
    var splitLegsSlider by remember { mutableFloatStateOf(5f) }
    var applyFreezeSplit by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val parsedTotal = totalQtyText.toLongOrNull() ?: 0L
    val parsedLimit = limitPriceText.toDoubleOrNull() ?: 0.0
    val parsedDisclosed = disclosedQtyText.toLongOrNull() ?: 0L
    val parsedLegs = splitLegsSlider.roundToInt().coerceIn(2, 20)

    val preview = remember(parsedTotal, parsedLimit, sliceMode, parsedDisclosed, parsedLegs, applyFreezeSplit, symbol, segment, safeLot) {
        if (parsedTotal > 0L && parsedLimit > 0.0) {
            IcebergOrderEngine.createIcebergOrder(
                symbol = symbol,
                segment = segment,
                side = side,
                limitPrice = parsedLimit,
                totalQty = parsedTotal,
                sliceMode = sliceMode,
                disclosedQtyInput = parsedDisclosed.takeIf { it > 0L },
                splitLegCountInput = parsedLegs,
                lotSize = safeLot,
                applyFreezeAutoSplit = applyFreezeSplit
            ).getOrNull()
        } else null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("iceberg_ticket_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.AcUnit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text("Iceberg Order — $symbol", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "${segment.label} • Lot $safeLot • Hidden reserve auto-reload",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Buy / Sell Side Toggle
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrderSide.entries.forEach { s ->
                    val selected = side == s
                    val activeColor = if (s == OrderSide.BUY) tradingColors.bullish else tradingColors.bearish
                    FilterChip(
                        selected = selected,
                        onClick = { side = s },
                        label = {
                            Text(
                                text = if (s == OrderSide.BUY) "BUY ICEBERG" else "SELL ICEBERG",
                                fontWeight = FontWeight.Bold
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("iceberg_side_${s.name.lowercase()}"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = activeColor.copy(alpha = 0.16f),
                            selectedLabelColor = activeColor
                        )
                    )
                }
            }

            // Total Qty & Limit Price
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = totalQtyText,
                    onValueChange = {
                        totalQtyText = it.filter(Char::isDigit)
                        errorText = null
                    },
                    label = { Text("Total Qty") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("iceberg_total_qty_input")
                )
                OutlinedTextField(
                    value = limitPriceText,
                    onValueChange = {
                        limitPriceText = it.filter { ch -> ch.isDigit() || ch == '.' }
                        errorText = null
                    },
                    label = { Text("Limit Price (${segment.currencySymbol})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("iceberg_limit_price_input")
                )
            }

            // Disclosed Qty vs Split N Legs Toggle
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IcebergSliceMode.entries.forEach { mode ->
                    FilterChip(
                        selected = sliceMode == mode,
                        onClick = {
                            sliceMode = mode
                            applyFreezeSplit = false
                        },
                        label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("iceberg_slice_mode_${mode.name.lowercase()}")
                    )
                }
            }

            if (sliceMode == IcebergSliceMode.DISCLOSED_QTY) {
                OutlinedTextField(
                    value = disclosedQtyText,
                    onValueChange = {
                        disclosedQtyText = it.filter(Char::isDigit)
                        applyFreezeSplit = false
                        errorText = null
                    },
                    label = { Text("Disclosed Qty per Leg") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("iceberg_disclosed_qty_input")
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Number of Equal Legs", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Text("$parsedLegs legs", style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                    Slider(
                        value = splitLegsSlider,
                        onValueChange = {
                            splitLegsSlider = it
                            applyFreezeSplit = false
                        },
                        valueRange = 2f..20f,
                        steps = 17,
                        modifier = Modifier.testTag("iceberg_split_legs_slider")
                    )
                }
            }

            // Indian Market Freeze Quantity Auto-Split Helper
            if (freezeLimit != null) {
                val exceeds = parsedTotal > freezeLimit
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (exceeds) tradingColors.amberContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, if (exceeds) tradingColors.amber.copy(alpha = 0.5f) else tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Exchange Freeze Limit: %,d".format(Locale.US, freezeLimit),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (exceeds) tradingColors.amber else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (exceeds) "Exceeds NSE/BSE freeze limit — tap to auto-slice." else "Order within single-leg freeze limit.",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(
                            onClick = {
                                val split = IcebergOrderEngine.autoSplitFreezeLimit(parsedTotal, symbol, segment, safeLot)
                                if (split != null) {
                                    sliceMode = IcebergSliceMode.DISCLOSED_QTY
                                    disclosedQtyText = split.first.toString()
                                    applyFreezeSplit = true
                                    errorText = null
                                }
                            },
                            enabled = parsedTotal > 0L,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("iceberg_auto_split_freeze_btn")
                        ) {
                            Text("Auto-Split", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Live Slice Breakdown Preview
            preview?.let { p ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, tradingColors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IcebergStat("Active Leg 1", "%,d".format(Locale.US, p.activeLegQty), MaterialTheme.colorScheme.primary)
                        IcebergStat("Hidden Reserve", "%,d".format(Locale.US, p.hiddenReserveQty), tradingColors.violet)
                        IcebergStat("Total Legs", "${p.splitLegCount}", MaterialTheme.colorScheme.onSurface)
                    }
                }
            }

            errorText?.let { err ->
                Text(err, style = MaterialTheme.typography.labelSmall, color = tradingColors.bearish, fontWeight = FontWeight.SemiBold)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = {
                        when {
                            parsedTotal <= 0L -> errorText = "Enter a valid Total Quantity."
                            parsedLimit <= 0.0 -> errorText = "Enter a valid Limit Price."
                            sliceMode == IcebergSliceMode.DISCLOSED_QTY && parsedDisclosed <= 0L ->
                                errorText = "Enter a valid Disclosed Quantity."
                            else -> {
                                onSubmit(
                                    side,
                                    parsedLimit,
                                    parsedTotal,
                                    sliceMode,
                                    parsedDisclosed.takeIf { sliceMode == IcebergSliceMode.DISCLOSED_QTY },
                                    parsedLegs.takeIf { sliceMode == IcebergSliceMode.SPLIT_LEGS },
                                    applyFreezeSplit
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1.4f)
                        .heightIn(min = 48.dp)
                        .testTag("iceberg_submit_btn")
                ) {
                    Icon(Icons.Rounded.AcUnit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Place Iceberg", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * Module 1: Open Orders Iceberg tracking cards with progress bar,
 * `Filled: X / Total | Active Leg: Y | Hidden: Z`, Sim Fill Tick, and Cancel action.
 */
@Composable
fun IcebergOpenOrdersSection(
    orders: List<IcebergOrder>,
    onSimulateFillTick: (IcebergOrder) -> Unit,
    onCancelOrder: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (orders.isEmpty()) return
    val tradingColors = LocalTradingColors.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("iceberg_open_orders_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Rounded.AcUnit, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Text(
                text = "ICEBERG PARENT ORDERS (${orders.size})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        orders.forEach { order ->
            val isBuy = order.side == OrderSide.BUY
            val sideColor = if (isBuy) tradingColors.bullish else tradingColors.bearish
            val statusColor = when (order.status) {
                IcebergOrderStatus.ACTIVE -> MaterialTheme.colorScheme.primary
                IcebergOrderStatus.PARTIALLY_FILLED -> tradingColors.amber
                IcebergOrderStatus.COMPLETED -> tradingColors.bullish
                IcebergOrderStatus.CANCELED -> tradingColors.bearish
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("iceberg_order_card_${order.id}")
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(shape = RoundedCornerShape(5.dp), color = sideColor.copy(alpha = 0.14f)) {
                                Text(
                                    text = "${order.side.name} ICEBERG",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = sideColor,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Text(order.symbol, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                text = "@ ${order.segment.currencySymbol}${String.format(Locale.US, "%.2f", order.limitPrice)}",
                                style = MonoPriceSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(shape = RoundedCornerShape(5.dp), color = statusColor.copy(alpha = 0.14f)) {
                            Text(
                                text = order.status.label,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = statusColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    LinearProgressIndicator(
                        progress = { order.fillProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = statusColor,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    )

                    Text(
                        text = order.progressSummary(),
                        style = MonoPriceSmall,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Leg ${order.activeLegNumber}/${order.splitLegCount} • Slice %,d".format(Locale.US, order.disclosedQty) +
                                if (order.autoSplitFreezeLimit) " • Freeze-Split" else "",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!order.isTerminal) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = { onSimulateFillTick(order) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("iceberg_sim_tick_${order.id}")
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Text(" Fill Leg", fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = { onCancelOrder(order.id) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("iceberg_cancel_${order.id}")
                                ) {
                                    Icon(Icons.Rounded.Cancel, contentDescription = null, modifier = Modifier.size(14.dp), tint = tradingColors.bearish)
                                    Text(" Cancel", fontSize = 11.sp, color = tradingColors.bearish)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Module 2: Chart Iceberg Absorption Zones Overlay Card rendering horizontal dashed lines
 * & shaded absorption markers mapped by exact price level, side, absorbed volume, and status.
 */
@Composable
fun IcebergChartOverlayPanel(
    symbol: String,
    currentPrice: Double,
    currencySymbol: String,
    markers: List<DetectedIcebergMarker>,
    onOpenDomLadder: () -> Unit,
    onSimulateAbsorptionTick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tradingColors = LocalTradingColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tradingColors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("iceberg_chart_overlay_panel")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.AcUnit, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Column {
                        Text("Iceberg Detection Zones — $symbol", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "Simulated institutional absorption walls (Paper DOM)",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedButton(
                    onClick = onOpenDomLadder,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("iceberg_open_dom_btn")
                ) {
                    Icon(Icons.Rounded.Layers, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("DOM 5/20", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (markers.isNotEmpty()) {
                val allPrices = markers.map { it.priceLevel } + currentPrice
                val minP = allPrices.minOrNull() ?: currentPrice
                val maxP = allPrices.maxOrNull() ?: currentPrice
                val pad = ((maxP - minP) * 0.15).coerceAtLeast(currentPrice * 0.001)
                val lo = minP - pad
                val hi = maxP + pad
                val span = (hi - lo).coerceAtLeast(0.01)

                val bullColor = tradingColors.bullish
                val bearColor = tradingColors.bearish
                val currentLineColor = MaterialTheme.colorScheme.primary

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .padding(6.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                        markers.forEach { m ->
                            val y = size.height - (((m.priceLevel - lo) / span).toFloat() * size.height)
                            val c = if (m.side == OrderSide.BUY) bullColor else bearColor
                            val alpha = when (m.status) {
                                DetectedIcebergStatus.ACTIVE -> 0.90f
                                DetectedIcebergStatus.EXHAUSTED -> 0.45f
                                DetectedIcebergStatus.BROKEN -> 0.30f
                            }
                            drawRect(
                                color = c.copy(alpha = alpha * 0.18f),
                                topLeft = Offset(0f, (y - 6f).coerceAtLeast(0f)),
                                size = Size(size.width, 12f)
                            )
                            drawLine(
                                color = c.copy(alpha = alpha),
                                start = Offset(0f, y),
                                end = Offset(size.width, y),
                                strokeWidth = 2.5f,
                                pathEffect = dash
                            )
                        }
                        val ltpY = size.height - (((currentPrice - lo) / span).toFloat() * size.height)
                        drawLine(
                            color = currentLineColor,
                            start = Offset(0f, ltpY),
                            end = Offset(size.width, ltpY),
                            strokeWidth = 2.5f
                        )
                    }
                }

                // Exact marker badges
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    markers.sortedByDescending { it.priceLevel }.forEach { m ->
                        val sideColor = if (m.side == OrderSide.BUY) bullColor else bearColor
                        val statusColor = when (m.status) {
                            DetectedIcebergStatus.ACTIVE -> tradingColors.bullish
                            DetectedIcebergStatus.EXHAUSTED -> tradingColors.amber
                            DetectedIcebergStatus.BROKEN -> tradingColors.bearish
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = sideColor.copy(alpha = 0.08f),
                            border = BorderStroke(0.8.dp, sideColor.copy(alpha = 0.3f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${if (m.side == OrderSide.BUY) "BUY" else "SELL"} Iceberg • ${m.levelTag.label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = sideColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "$currencySymbol${String.format(Locale.US, "%.2f", m.priceLevel)} • Abs %,d".format(Locale.US, m.absorbedVolume),
                                    style = MonoPriceSmall,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(Modifier.width(6.dp))
                                Surface(shape = RoundedCornerShape(4.dp), color = statusColor.copy(alpha = 0.16f)) {
                                    Text(
                                        text = m.status.label,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = statusColor,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onSimulateAbsorptionTick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("iceberg_simulate_absorption_btn")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Simulate Absorption Hit Tick")
                }
            }
        }
    }
}

/**
 * Module 2: 5-depth / 20-depth Bid-Ask Order Book (DOM) ladder highlighting reloaded
 * iceberg rows with absorbed volume vs. displayed size counters.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IcebergDomLadderSheet(
    snapshot: DomDepthSnapshot,
    currencySymbol: String,
    selectedDepth: Int,
    onSelectDepth: (Int) -> Unit,
    onSimulateHit: () -> Unit,
    onRespawnWalls: () -> Unit,
    onDismiss: () -> Unit
) {
    val tradingColors = LocalTradingColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val maxQty = remember(snapshot.rows) {
        snapshot.rows.maxOfOrNull { maxOf(it.bidDisplayedQty, it.askDisplayedQty) }?.coerceAtLeast(1L) ?: 1L
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("iceberg_dom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("DOM Ladder — ${snapshot.symbol}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Mid $currencySymbol${String.format(Locale.US, "%.2f", snapshot.midPrice)} • ${snapshot.activeMarkersCount} active simulated walls",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 20).forEach { d ->
                        FilterChip(
                            selected = selectedDepth == d,
                            onClick = { onSelectDepth(d) },
                            label = { Text("${d}D", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.testTag("dom_depth_$d")
                        )
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onSimulateHit,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("dom_sim_hit_btn")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text(" Hit Tick", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = onRespawnWalls,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("dom_respawn_btn")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text(" Respawn", fontSize = 11.sp)
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("BID (Disp / Abs)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tradingColors.bullish, modifier = Modifier.weight(1f))
                Text("PRICE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("ASK (Disp / Abs)", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = tradingColors.bearish, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
            HorizontalDivider(color = tradingColors.border)

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("dom_ladder_list"),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                itemsIndexed(snapshot.rows, key = { idx, it -> "${idx}_${it.price}_${it.bidDisplayedQty}_${it.askDisplayedQty}" }) { _, row ->
                    val isBidRow = row.bidDisplayedQty > 0L
                    val highlight = row.hasBidIceberg || row.hasAskIceberg || row.isUserIcebergLevel
                    val rowBg = when {
                        row.isUserIcebergLevel -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        row.hasBidIceberg -> tradingColors.bullish.copy(alpha = 0.14f)
                        row.hasAskIceberg -> tradingColors.bearish.copy(alpha = 0.14f)
                        else -> MaterialTheme.colorScheme.surfaceContainerLowest
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = rowBg,
                        border = if (highlight) BorderStroke(0.8.dp, if (isBidRow) tradingColors.bullish.copy(alpha = 0.4f) else tradingColors.bearish.copy(alpha = 0.4f)) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Bid side
                            Box(modifier = Modifier.weight(1f)) {
                                if (row.bidDisplayedQty > 0L) {
                                    val barFrac = (row.bidDisplayedQty.toFloat() / maxQty.toFloat()).coerceIn(0.05f, 1f)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(barFrac)
                                            .height(18.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(tradingColors.bullish.copy(alpha = 0.22f))
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = if (row.bidAbsorbedQty > 0L) "%,d / Abs %,d".format(Locale.US, row.bidDisplayedQty, row.bidAbsorbedQty) else "%,d".format(Locale.US, row.bidDisplayedQty),
                                            style = MonoPriceSmall,
                                            fontSize = 10.sp,
                                            fontWeight = if (row.hasBidIceberg) FontWeight.Bold else FontWeight.Medium,
                                            color = tradingColors.bullish
                                        )
                                        if (row.hasBidIceberg) {
                                            Text("🧊×${row.bidReloadCount}", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }

                            // Price center
                            Text(
                                text = String.format(Locale.US, "%.2f", row.price),
                                style = MonoPriceSmall,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (abs(row.price - snapshot.midPrice) <= snapshot.tickSize) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )

                            // Ask side
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                                if (row.askDisplayedQty > 0L) {
                                    val barFrac = (row.askDisplayedQty.toFloat() / maxQty.toFloat()).coerceIn(0.05f, 1f)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(barFrac)
                                            .height(18.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(tradingColors.bearish.copy(alpha = 0.22f))
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (row.hasAskIceberg) {
                                            Text("🧊×${row.askReloadCount}", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Text(
                                            text = if (row.askAbsorbedQty > 0L) "%,d / Abs %,d".format(Locale.US, row.askDisplayedQty, row.askAbsorbedQty) else "%,d".format(Locale.US, row.askDisplayedQty),
                                            style = MonoPriceSmall,
                                            fontSize = 10.sp,
                                            fontWeight = if (row.hasAskIceberg) FontWeight.Bold else FontWeight.Medium,
                                            color = tradingColors.bearish
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IcebergStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(label, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MonoPriceSmall, fontWeight = FontWeight.Bold, color = color)
    }
}
