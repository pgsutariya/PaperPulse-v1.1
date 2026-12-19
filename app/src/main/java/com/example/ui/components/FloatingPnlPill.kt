package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.data.repository.MarketDataRepository
import com.example.data.repository.TradingRepository
import com.example.domain.engine.RiskMath
import com.example.domain.model.OrderSide
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.math.BigDecimal
import javax.inject.Inject

data class FloatingPositionMtmItem(
    val id: String,
    val symbol: String,
    val isLong: Boolean,
    val quantity: Int,
    val isUsd: Boolean,
    val mtmPnl: Double
)

data class FloatingPnlSummary(
    val openCount: Int = 0,
    val indiaCount: Int = 0,
    val indiaMtm: Double = 0.0,
    val cryptoCount: Int = 0,
    val cryptoMtm: Double = 0.0,
    val items: List<FloatingPositionMtmItem> = emptyList()
)

@HiltViewModel
class FloatingPnlPillViewModel @Inject constructor(
    tradingRepository: TradingRepository,
    marketDataRepository: MarketDataRepository
) : ViewModel() {

    val summary: StateFlow<FloatingPnlSummary> = combine(
        tradingRepository.positions,
        marketDataRepository.instruments
    ) { positions, instruments ->
        if (positions.isEmpty()) {
            FloatingPnlSummary()
        } else {
            val ltpBySymbol = HashMap<String, BigDecimal>(instruments.size)
            for (inst in instruments) {
                ltpBySymbol[inst.symbol.uppercase()] = inst.ltp
            }
            var inrCount = 0
            var inrSum = 0.0
            var usdCount = 0
            var usdSum = 0.0
            val items = positions.map { pos ->
                val ltp = ltpBySymbol[pos.symbol.uppercase()] ?: pos.averageEntryPrice
                val isLong = pos.side == OrderSide.BUY
                val mtm = RiskMath.calculateUnrealisedPnl(
                    entryPrice = pos.averageEntryPrice,
                    ltp = ltp,
                    quantity = pos.quantity,
                    isLong = isLong
                ).toDouble()
                val isUsd = pos.segment.isUsdDenominated
                if (isUsd) {
                    usdCount += 1
                    usdSum += mtm
                } else {
                    inrCount += 1
                    inrSum += mtm
                }
                FloatingPositionMtmItem(
                    id = pos.id,
                    symbol = pos.symbol,
                    isLong = isLong,
                    quantity = pos.quantity,
                    isUsd = isUsd,
                    mtmPnl = mtm
                )
            }
            FloatingPnlSummary(
                openCount = positions.size,
                indiaCount = inrCount,
                indiaMtm = inrSum,
                cryptoCount = usdCount,
                cryptoMtm = usdSum,
                items = items
            )
        }
    }
        .flowOn(Dispatchers.Default)
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = FloatingPnlSummary()
        )
}

@Composable
fun LiveFloatingPnlPill(
    modifier: Modifier = Modifier,
    showWhenFlat: Boolean = false,
    viewModel: FloatingPnlPillViewModel = hiltViewModel()
) {
    val summary by viewModel.summary.collectAsStateWithLifecycle()
    if (summary.openCount == 0 && !showWhenFlat) return
    FloatingPnlPill(
        summary = summary,
        modifier = modifier
    )
}

@Composable
fun FloatingPnlPill(
    summary: FloatingPnlSummary,
    modifier: Modifier = Modifier
) {
    val colors = LocalTradingColors.current
    var expanded by remember { mutableStateOf(false) }

    val primaryPnl = when {
        summary.indiaCount > 0 -> summary.indiaMtm
        summary.cryptoCount > 0 -> summary.cryptoMtm
        else -> 0.0
    }
    val hasOpen = summary.openCount > 0
    val accent = when {
        !hasOpen -> MaterialTheme.colorScheme.onSurfaceVariant
        primaryPnl >= 0.0 -> colors.bullish
        else -> colors.bearish
    }
    val container = when {
        !hasOpen -> MaterialTheme.colorScheme.surfaceContainerHigh
        primaryPnl >= 0.0 -> colors.bullishContainer
        else -> colors.bearishContainer
    }

    val summaryLabel = buildString {
        if (!hasOpen) {
            append("FLAT • No Open Pos")
        } else {
            append("${summary.openCount} LIVE")
            if (summary.indiaCount > 0) {
                val sign = if (summary.indiaMtm >= 0.0) "+" else "-"
                append(" • $sign${RiskMath.formatPortfolioInr(BigDecimal.valueOf(kotlin.math.abs(summary.indiaMtm)))}")
            }
            if (summary.cryptoCount > 0) {
                val sign = if (summary.cryptoMtm >= 0.0) "+" else "-"
                append(" • $sign${RiskMath.formatPortfolioUsd(BigDecimal.valueOf(kotlin.math.abs(summary.cryptoMtm)))}")
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = container.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        shadowElevation = 2.dp,
        modifier = modifier
            .testTag("floating_pnl_pill")
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clickable(enabled = hasOpen, role = Role.Button) {
                        expanded = !expanded
                    }
                    .padding(vertical = 2.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ShowChart,
                    contentDescription = "Live Open PnL",
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = summaryLabel,
                    style = MonoPriceSmall,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (hasOpen) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse Live PnL Details" else "Expand Live PnL Details",
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            AnimatedVisibility(visible = expanded && hasOpen) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    HorizontalDivider(color = accent.copy(alpha = 0.25f))
                    summary.items.take(5).forEach { item ->
                        val itemColor = if (item.mtmPnl >= 0.0) colors.bullish else colors.bearish
                        val absVal = BigDecimal.valueOf(kotlin.math.abs(item.mtmPnl))
                        val formatted = (if (item.mtmPnl >= 0.0) "+" else "-") +
                            if (item.isUsd) RiskMath.formatPortfolioUsd(absVal) else RiskMath.formatPortfolioInr(absVal)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${if (item.isLong) "BUY" else "SELL"} ${item.symbol} ×${item.quantity}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = formatted,
                                style = MonoPriceSmall,
                                color = itemColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}
