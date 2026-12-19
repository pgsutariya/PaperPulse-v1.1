package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.AutoGraph
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CandlestickChart
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Splitscreen
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.chart.ChartIndicator
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.ui.theme.LocalTradingColors
import com.example.ui.theme.MonoPriceSmall
import java.util.Locale

enum class GlobalSearchCategory(val label: String) {
    ALL("All"),
    SYMBOLS("Symbols & F&O"),
    TOOLS("Desks & Tools"),
    INDICATORS("Indicators")
}

enum class GlobalAppToolId {
    DUAL_SCALP,
    OPTION_CHAIN,
    STRATEGY_WORKBENCH,
    QUANT_DESK,
    SIGNALS,
    JOURNAL,
    HEATMAPS,
    DATA_DASH,
    LIPI_STUDIO,
    MULTI_CHART,
    STUDY_HUB,
    AI_COACHES,
    MARKET_PULSE,
    FEED_SETTINGS
}

data class GlobalToolEntry(
    val id: GlobalAppToolId,
    val title: String,
    val subtitle: String,
    val keywords: String,
    val icon: ImageVector
)

private val GLOBAL_TOOL_CATALOG = listOf(
    GlobalToolEntry(
        id = GlobalAppToolId.DUAL_SCALP,
        title = "Dual Spot + Option Scalp",
        subtitle = "Synced 2-chart scalper with OTE Fib & replay",
        keywords = "dual scalp option spot ce pe replay",
        icon = Icons.Rounded.Splitscreen
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.OPTION_CHAIN,
        title = "Option Chain & Strategy Builder",
        subtitle = "Live strikes, OI walls, payoff chart & portfolio Greeks",
        keywords = "option chain spread builder straddle strangle iron condor greeks payoff",
        icon = Icons.Rounded.GridOn
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.STRATEGY_WORKBENCH,
        title = "Strategy Backtester & Workbench",
        subtitle = "Multi-day backtest, Walk-Forward, Monte Carlo & OTE rules",
        keywords = "backtest walk forward monte carlo strategy workbench drawdown",
        icon = Icons.Rounded.Science
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.QUANT_DESK,
        title = "Quant, Growthvista & Ratio Desk",
        subtitle = "Pair spreads, confluence factor screens & divergences",
        keywords = "quant growthvista ratio pair divergence",
        icon = Icons.Rounded.AutoGraph
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.SIGNALS,
        title = "Signals & Auto Paper Execution",
        subtitle = "Live trade scanner, morning plan & auto-paper controls",
        keywords = "signals scanner morning plan auto trade",
        icon = Icons.Rounded.Bolt
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.JOURNAL,
        title = "Trading Journal & EOD Debrief",
        subtitle = "Equity curve, setup win-rate & Gemini end-of-day debrief",
        keywords = "journal pnl equity curve debrief eod review",
        icon = Icons.AutoMirrored.Rounded.TrendingUp
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.LIPI_STUDIO,
        title = "Lipi Script & Custom Indicators",
        subtitle = "Custom formula compiler & 32+ technical overlays",
        keywords = "lipi script code formula custom indicator",
        icon = Icons.Rounded.Code
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.MULTI_CHART,
        title = "Multi-Chart Workspace (2×2)",
        subtitle = "4-pane synchronized chart grid",
        keywords = "multi chart grid quad layout",
        icon = Icons.Rounded.CandlestickChart
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.HEATMAPS,
        title = "Market Heatmaps",
        subtitle = "Sector breadth and intraday gainers/losers map",
        keywords = "heatmap sector breadth movers",
        icon = Icons.Rounded.Insights
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.DATA_DASH,
        title = "F&O Data Dash",
        subtitle = "Live PCR, OI change, max pain & sniper setups",
        keywords = "data dash pcr oi max pain futures options",
        icon = Icons.Rounded.Bolt
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.STUDY_HUB,
        title = "Calculators, 2.6 Range & Study Hub",
        subtitle = "2.6 range calculator, pivot finder, position sizing",
        keywords = "calculator 2.6 range pivot size study lessons",
        icon = Icons.Rounded.School
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.MARKET_PULSE,
        title = "Market Pulse & Global Indices",
        subtitle = "Global futures, FII/DII institutional flow & breadth",
        keywords = "market pulse global nasdaq gift nifty fii dii",
        icon = Icons.Rounded.Insights
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.AI_COACHES,
        title = "AI Strategy Coaches",
        subtitle = "Gemini post-trade coach & risk review",
        keywords = "ai coach gemini review mentor",
        icon = Icons.Rounded.Science
    ),
    GlobalToolEntry(
        id = GlobalAppToolId.FEED_SETTINGS,
        title = "Feed, Risk Guardrails & Cloud Sync",
        subtitle = "Daily max-loss lock, cooldowns, square-off & Google backup",
        keywords = "settings risk max loss cooldown square off cloud sync backup",
        icon = Icons.Rounded.Tune
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GlobalSearchSheet(
    instruments: List<Instrument>,
    onDismiss: () -> Unit,
    onOpenChart: (String) -> Unit,
    onOpenOrderTicket: (String) -> Unit,
    onSelectIndicator: (ChartIndicator) -> Unit,
    onSelectTool: (GlobalAppToolId) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(GlobalSearchCategory.ALL) }
    val colors = LocalTradingColors.current

    val normalized = query.trim().lowercase(Locale.US)
    val matchedSymbols = remember(instruments, normalized, category) {
        if (category != GlobalSearchCategory.ALL && category != GlobalSearchCategory.SYMBOLS) emptyList()
        else instruments.filter { inst ->
            normalized.isBlank() ||
                inst.symbol.lowercase(Locale.US).contains(normalized) ||
                inst.displayName.lowercase(Locale.US).contains(normalized) ||
                inst.segment.label.lowercase(Locale.US).contains(normalized)
        }.take(if (normalized.isBlank()) 8 else 20)
    }

    val matchedTools = remember(normalized, category) {
        if (category != GlobalSearchCategory.ALL && category != GlobalSearchCategory.TOOLS) emptyList()
        else GLOBAL_TOOL_CATALOG.filter { tool ->
            normalized.isBlank() ||
                tool.title.lowercase(Locale.US).contains(normalized) ||
                tool.subtitle.lowercase(Locale.US).contains(normalized) ||
                tool.keywords.contains(normalized)
        }.take(if (normalized.isBlank()) 6 else 14)
    }

    val matchedIndicators = remember(normalized, category) {
        if (category != GlobalSearchCategory.ALL && category != GlobalSearchCategory.INDICATORS) emptyList()
        else ChartIndicator.entries.filter { ind ->
            normalized.isBlank() ||
                ind.displayName.lowercase(Locale.US).contains(normalized) ||
                ind.subtitle.lowercase(Locale.US).contains(normalized)
        }.take(if (normalized.isBlank()) 5 else 15)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("global_search_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Unified Command & Search",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search symbol, strike, 11 EMA, backtester, spreads…") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("global_search_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GlobalSearchCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = category == cat,
                        onClick = { category = cat },
                        label = { Text(cat.label, maxLines = 1) },
                        modifier = Modifier.testTag("global_search_cat_${cat.name.lowercase()}")
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (matchedSymbols.isNotEmpty()) {
                    item(key = "hdr_symbols") {
                        Text(
                            text = "INSTRUMENTS & F&O",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    items(matchedSymbols, key = { "sym_${it.symbol}" }) { inst ->
                        val chgPct = inst.changePercent.toDouble()
                        val chgCol = if (chgPct >= 0.0) colors.bullish else colors.bearish
                        val sign = if (chgPct >= 0.0) "+" else ""
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable {
                                    onDismiss()
                                    onOpenChart(inst.symbol)
                                }
                                .testTag("global_search_sym_${inst.symbol.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = inst.symbol,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (inst.type != InstrumentType.STOCK) {
                                            Text(
                                                text = inst.type.name,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    Text(
                                        text = "${inst.segment.label} • ${RiskMath.formatPrice(inst.ltp, inst.segment)} ($sign${String.format(Locale.US, "%.2f", chgPct)}%)",
                                        style = MonoPriceSmall,
                                        color = chgCol,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FilterChip(
                                    selected = false,
                                    onClick = {
                                        onDismiss()
                                        onOpenOrderTicket(inst.symbol)
                                    },
                                    label = { Text("Trade", style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }

                if (matchedTools.isNotEmpty()) {
                    item(key = "hdr_tools") {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "TOOLS & WORKSPACES",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    items(matchedTools, key = { "tool_${it.id.name}" }) { tool ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable {
                                    onDismiss()
                                    onSelectTool(tool.id)
                                }
                                .testTag("global_search_tool_${tool.id.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = tool.icon,
                                    contentDescription = tool.title,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tool.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = tool.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                if (matchedIndicators.isNotEmpty()) {
                    item(key = "hdr_ind") {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "CHART INDICATORS & OVERLAYS",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    items(matchedIndicators, key = { "ind_${it.name}" }) { ind ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable {
                                    onDismiss()
                                    onSelectIndicator(ind)
                                }
                                .testTag("global_search_ind_${ind.name.lowercase()}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CandlestickChart,
                                    contentDescription = ind.displayName,
                                    tint = colors.amber,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = ind.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = ind.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                if (matchedSymbols.isEmpty() && matchedTools.isEmpty() && matchedIndicators.isEmpty()) {
                    item(key = "empty_search") {
                        Text(
                            text = "No matching instruments, tools, or indicators for \"$query\".",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 16.dp)
                        )
                    }
                }

                item(key = "bottom_spacer") { Spacer(Modifier.height(18.dp)) }
            }
        }
    }
}
