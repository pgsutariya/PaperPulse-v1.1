package com.example.ui.screens.hub

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.domain.tools.Buy
import com.example.domain.tools.CalcResult
import com.example.domain.tools.PivotMethod
import com.example.domain.tools.StopMethod
import com.example.domain.tools.TradeDirection
import com.example.domain.tools.TradingCalculators
import com.example.domain.tools.ZoneContext
import com.example.domain.tools.ZoneFreshness
import com.example.domain.tools.ZoneLegOut
import com.example.ui.theme.LocalTradingColors
import java.util.Locale

private fun num(s: String): Double? = s.trim().replace(",", "").toDoubleOrNull()
private fun f2(v: Double) = String.format(Locale.US, "%.2f", v)
private fun trimNum(v: Double): String =
    if (!v.isFinite()) "—" else java.math.BigDecimal.valueOf(v).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
private val money = TradingCalculators::money

private enum class Calculator(val title: String, val blurb: String) {
    POSITION("Position size", "Capital, risk %, entry and stop → shares to buy"),
    RISK_REWARD("Risk-reward", "Reward:risk, break-even win rate, 1R–3R targets"),
    STOP_TARGET("Stop loss & target", "From a zone, a percentage or ATR"),
    AVERAGE("Stock average", "Average price of up to 10 buys, shares to average down"),
    PIVOTS("Pivot points", "Classic, Fibonacci, Camarilla, Woodie and CPR"),
    FIBONACCI("Fibonacci", "Retracements 23.6–78.6% and 127.2/161.8% extensions"),
    ZONE_SCORE("Zone score", "Rate a demand or supply zone out of 7")
}

@Composable
fun CalculatorsTab(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(Calculator.POSITION.name) }
    LazyColumn(
        modifier = modifier.testTag("hub_calculators"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(Calculator.entries) { calc ->
            CalcCard(
                calc = calc,
                expanded = open == calc.name,
                onToggle = { open = if (open == calc.name) "" else calc.name }
            )
        }
        item {
            Text(
                "Calculators for study and planning, not investment advice. Nothing you type leaves the app.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(8.dp)
            )
        }
    }
}

@Composable
private fun CalcCard(calc: Calculator, expanded: Boolean, onToggle: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, LocalTradingColors.current.border),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag("calc_${calc.name.lowercase(Locale.US)}")
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.fillMaxWidth().clickable(onClick = onToggle)) {
                Text(calc.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(calc.blurb, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (expanded) {
                when (calc) {
                    Calculator.POSITION -> PositionSizeCalc()
                    Calculator.RISK_REWARD -> RiskRewardCalc()
                    Calculator.STOP_TARGET -> StopTargetCalc()
                    Calculator.AVERAGE -> StockAverageCalc()
                    Calculator.PIVOTS -> PivotCalc()
                    Calculator.FIBONACCI -> FibonacciCalc()
                    Calculator.ZONE_SCORE -> ZoneScoreCalc()
                }
            }
        }
    }
}

@Composable
internal fun NumField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
    )
}

@Composable
internal fun FieldRow(content: @Composable (Modifier) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        content(Modifier.weight(1f))
    }
}

@Composable
internal fun ResultLine(label: String, value: String, strong: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
internal fun ErrorLine(message: String) {
    Text(message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun Notes(notes: List<String>) {
    notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = LocalTradingColors.current.amber) }
}

@Composable
internal fun DirectionChips(direction: TradeDirection, onPick: (TradeDirection) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = direction == TradeDirection.LONG, onClick = { onPick(TradeDirection.LONG) }, label = { Text("Long") })
        FilterChip(selected = direction == TradeDirection.SHORT, onClick = { onPick(TradeDirection.SHORT) }, label = { Text("Short") })
    }
}

/** Shows nothing until every field has something in it, then the result or its error. */
@Composable
private fun <T> Outcome(ready: Boolean, result: () -> CalcResult<T>, content: @Composable (T) -> Unit) {
    if (!ready) return
    when (val r = result()) {
        is CalcResult.Ok -> content(r.value)
        is CalcResult.Error -> ErrorLine(r.message)
    }
}

@Composable
private fun PositionSizeCalc() {
    var capital by rememberSaveable { mutableStateOf("500000") }
    var risk by rememberSaveable { mutableStateOf("1") }
    var entry by rememberSaveable { mutableStateOf("") }
    var stop by rememberSaveable { mutableStateOf("") }
    var lot by rememberSaveable { mutableStateOf("1") }
    FieldRow { m -> NumField("Capital (₹)", capital, { capital = it }, m); NumField("Risk per trade %", risk, { risk = it }, m) }
    FieldRow { m -> NumField("Entry", entry, { entry = it }, m); NumField("Stop loss", stop, { stop = it }, m) }
    NumField("Lot size", lot, { lot = it }, Modifier.fillMaxWidth())
    Outcome(entry.isNotBlank() && stop.isNotBlank(), { TradingCalculators.positionSize(num(capital), num(risk), num(entry), num(stop), num(lot)) }) { r ->
        ResultLine("Quantity", r.quantity.toString(), strong = true)
        ResultLine("Risk budget", money(r.riskBudget))
        ResultLine("Risk per share", money(r.riskPerShare))
        ResultLine("Loss if stopped", "${money(r.actualRisk)} (${f2(r.actualRiskPct)}%)")
        ResultLine("Capital required", "${money(r.capitalRequired)} (${f2(r.capitalUsedPct)}%)")
        Notes(r.notes)
    }
}

@Composable
private fun RiskRewardCalc() {
    var dir by rememberSaveable { mutableStateOf(TradeDirection.LONG) }
    var entry by rememberSaveable { mutableStateOf("") }
    var stop by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf("") }
    DirectionChips(dir) { dir = it }
    FieldRow { m -> NumField("Entry", entry, { entry = it }, m); NumField("Stop", stop, { stop = it }, m); NumField("Target", target, { target = it }, m) }
    Outcome(entry.isNotBlank() && stop.isNotBlank() && target.isNotBlank(), { TradingCalculators.riskReward(dir, num(entry), num(stop), num(target)) }) { r ->
        ResultLine("Reward : risk", "1 : ${f2(r.ratio)}", strong = true)
        ResultLine("Break-even win rate", "${f2(r.breakEvenWinRate)}%")
        ResultLine("Risk / reward per share", "${money(r.risk)} / ${money(r.reward)}")
        r.targets.forEach { ResultLine("${it.name} target", money(it.price)) }
    }
}

@Composable
private fun StopTargetCalc() {
    var dir by rememberSaveable { mutableStateOf(TradeDirection.LONG) }
    var method by rememberSaveable { mutableStateOf(StopMethod.ZONE) }
    var entry by rememberSaveable { mutableStateOf("") }
    var distal by rememberSaveable { mutableStateOf("") }
    var buffer by rememberSaveable { mutableStateOf("0.1") }
    var pct by rememberSaveable { mutableStateOf("2") }
    var atr by rememberSaveable { mutableStateOf("") }
    var mult by rememberSaveable { mutableStateOf("1.5") }
    DirectionChips(dir) { dir = it }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StopMethod.entries.forEach { m ->
            FilterChip(selected = method == m, onClick = { method = m }, label = { Text(m.name.lowercase(Locale.US).replaceFirstChar { it.uppercase() }) })
        }
    }
    NumField("Entry", entry, { entry = it }, Modifier.fillMaxWidth())
    when (method) {
        StopMethod.ZONE -> FieldRow { m -> NumField("Distal line", distal, { distal = it }, m); NumField("Buffer %", buffer, { buffer = it }, m) }
        StopMethod.PERCENT -> NumField("Stop distance %", pct, { pct = it }, Modifier.fillMaxWidth())
        StopMethod.ATR -> FieldRow { m -> NumField("ATR", atr, { atr = it }, m); NumField("Multiple", mult, { mult = it }, m) }
    }
    val ready = entry.isNotBlank() && when (method) {
        StopMethod.ZONE -> distal.isNotBlank()
        StopMethod.PERCENT -> pct.isNotBlank()
        StopMethod.ATR -> atr.isNotBlank()
    }
    Outcome(ready, { TradingCalculators.stopLossTarget(method, dir, num(entry), num(distal), num(buffer), num(pct), num(atr), num(mult)) }) { r ->
        ResultLine("Stop loss", money(r.stop), strong = true)
        ResultLine("Risk per share", "${money(r.risk)} (${f2(r.riskPct)}%)")
        r.targets.forEach { ResultLine("Target ${it.name} (1:${it.name.dropLast(1)})", money(it.price)) }
    }
}

@Composable
private fun StockAverageCalc() {
    val prices = remember { mutableStateListOf("", "") }
    val qtys = remember { mutableStateListOf("", "") }
    var market by rememberSaveable { mutableStateOf("") }
    var targetAvg by rememberSaveable { mutableStateOf("") }
    prices.indices.forEach { i ->
        FieldRow { m ->
            NumField("Buy ${i + 1} price", prices[i], { prices[i] = it }, m)
            NumField("Quantity", qtys[i], { qtys[i] = it }, m)
        }
    }
    if (prices.size < 10) {
        OutlinedButton(onClick = { prices.add(""); qtys.add("") }) { Text("Add a buy") }
    }
    FieldRow { m -> NumField("Market price (optional)", market, { market = it }, m); NumField("Target average (optional)", targetAvg, { targetAvg = it }, m) }
    val buys = prices.indices.mapNotNull { i -> val p = num(prices[i]); val q = num(qtys[i]); if (p != null && q != null) Buy(p, q) else null }
    Outcome(buys.isNotEmpty(), { TradingCalculators.stockAverage(buys, num(market), num(targetAvg)) }) { r ->
        ResultLine("Average price", money(r.average), strong = true)
        ResultLine("Total shares", trimNum(r.quantity))
        ResultLine("Total invested", money(r.invested))
        if (r.pnl != null) ResultLine("Unrealised P&L", "${money(r.pnl)} (${f2(r.pnlPct ?: 0.0)}%)")
        r.averaging?.let { a ->
            if (a.possible) {
                ResultLine("Shares to buy at market", a.shares.toString(), strong = true)
                ResultLine("Cost", money(a.cost))
                ResultLine("New average", money(a.newAverage))
            } else {
                ErrorLine(a.reason)
            }
        }
    }
}

@Composable
private fun PivotCalc() {
    var method by rememberSaveable { mutableStateOf(PivotMethod.CLASSIC) }
    var high by rememberSaveable { mutableStateOf("") }
    var low by rememberSaveable { mutableStateOf("") }
    var close by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 2.dp)) {
        PivotMethod.entries.forEach { m -> FilterChip(selected = method == m, onClick = { method = m }, label = { Text(m.label) }) }
    }
    FieldRow { m -> NumField("Prev high", high, { high = it }, m); NumField("Prev low", low, { low = it }, m); NumField("Prev close", close, { close = it }, m) }
    Outcome(high.isNotBlank() && low.isNotBlank() && close.isNotBlank(), { TradingCalculators.pivots(num(high), num(low), num(close), method) }) { r ->
        r.levels.forEach { ResultLine(it.name, money(it.price), strong = it.name == "P" || it.name == "Pivot") }
        r.cprWidthPct?.let { ResultLine("CPR width", "${f2(it)}% ${if (it < 0.25) "(narrow: trending day more likely)" else ""}") }
    }
}

@Composable
private fun FibonacciCalc() {
    var up by rememberSaveable { mutableStateOf(true) }
    var high by rememberSaveable { mutableStateOf("") }
    var low by rememberSaveable { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = up, onClick = { up = true }, label = { Text("Up move (low → high)") })
        FilterChip(selected = !up, onClick = { up = false }, label = { Text("Down move") })
    }
    FieldRow { m -> NumField("Swing high", high, { high = it }, m); NumField("Swing low", low, { low = it }, m) }
    Outcome(high.isNotBlank() && low.isNotBlank(), { TradingCalculators.fibonacci(num(high), num(low), up) }) { r ->
        Text("Retracements", style = MaterialTheme.typography.labelLarge)
        r.retracements.forEach { ResultLine("${trimNum(it.ratio * 100)}%", money(it.price), strong = it.ratio == 0.618) }
        Text("Extensions", style = MaterialTheme.typography.labelLarge)
        r.extensions.forEach { ResultLine("${trimNum(it.ratio * 100)}%", money(it.price)) }
    }
}

@Composable
private fun ZoneScoreCalc() {
    var fresh by rememberSaveable { mutableStateOf(ZoneFreshness.FRESH) }
    var legOut by rememberSaveable { mutableStateOf(ZoneLegOut.TWO) }
    var bases by rememberSaveable { mutableStateOf("2") }
    var ctx by rememberSaveable { mutableStateOf(ZoneContext.NONE) }
    Text("Freshness", style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = fresh == ZoneFreshness.FRESH, onClick = { fresh = ZoneFreshness.FRESH }, label = { Text("Fresh") })
        FilterChip(selected = fresh == ZoneFreshness.ONCE, onClick = { fresh = ZoneFreshness.ONCE }, label = { Text("Tested once") })
        FilterChip(selected = fresh == ZoneFreshness.MORE, onClick = { fresh = ZoneFreshness.MORE }, label = { Text("2+ tests") })
    }
    Text("Leg-out", style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = legOut == ZoneLegOut.TWO, onClick = { legOut = ZoneLegOut.TWO }, label = { Text("2+ exciting") })
        FilterChip(selected = legOut == ZoneLegOut.ONE_GAP, onClick = { legOut = ZoneLegOut.ONE_GAP }, label = { Text("1 + gap") })
        FilterChip(selected = legOut == ZoneLegOut.ONE, onClick = { legOut = ZoneLegOut.ONE }, label = { Text("1 exciting") })
    }
    NumField("Base candles (1–6)", bases, { bases = it }, Modifier.fillMaxWidth())
    Text("Higher-timeframe zone", style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = ctx == ZoneContext.FULL, onClick = { ctx = ZoneContext.FULL }, label = { Text("Fully inside") })
        FilterChip(selected = ctx == ZoneContext.PARTIAL, onClick = { ctx = ZoneContext.PARTIAL }, label = { Text("Partly") })
        FilterChip(selected = ctx == ZoneContext.NONE, onClick = { ctx = ZoneContext.NONE }, label = { Text("None") })
    }
    val n = bases.trim().toIntOrNull()
    if (n == null) {
        if (bases.isNotBlank()) ErrorLine("Enter a whole number of base candles.")
        return
    }
    Outcome(true, { TradingCalculators.zoneScore(fresh, legOut, n, ctx) }) { r ->
        ResultLine("Score", "${trimNum(r.total)}/7 · grade ${r.grade}", strong = true)
        ResultLine("Freshness", "${r.freshness}")
        ResultLine("Leg-out", "${r.legOut}")
        ResultLine("Time at base", "${r.base}")
        Notes(r.notes)
    }
}

/** The alert planner: write down one setup, check the arithmetic, export it. */
@Composable
fun PlannerTab(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var symbol by rememberSaveable { mutableStateOf("") }
    var dir by rememberSaveable { mutableStateOf(TradeDirection.LONG) }
    var entry by rememberSaveable { mutableStateOf("") }
    var stop by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf("") }
    var budget by rememberSaveable { mutableStateOf("") }
    LazyColumn(modifier = modifier.testTag("hub_planner"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(
                "Write down one setup with your own levels. The planner checks the arithmetic and lists the price alerts to set.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item {
            OutlinedTextField(value = symbol, onValueChange = { symbol = it }, label = { Text("Symbol") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item { DirectionChips(dir) { dir = it } }
        item { FieldRow { m -> NumField("Entry", entry, { entry = it }, m); NumField("Stop loss", stop, { stop = it }, m); NumField("Target", target, { target = it }, m) } }
        item { NumField("Risk budget ₹ (optional)", budget, { budget = it }, Modifier.fillMaxWidth()) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Outcome(entry.isNotBlank() && stop.isNotBlank() && target.isNotBlank(), {
                    TradingCalculators.plan(symbol, dir, num(entry), num(stop), num(target), num(budget))
                }) { p ->
                    ResultLine("Reward : risk", "1 : ${f2(p.ratio)}", strong = true)
                    ResultLine("Risk per share", "${money(p.riskPerShare)} (${f2(p.stopPct)}%)")
                    ResultLine("Reward per share", "${money(p.rewardPerShare)} (${f2(p.targetPct)}%)")
                    if (p.quantity != null) {
                        ResultLine("Quantity for budget", p.quantity.toString(), strong = true)
                        ResultLine("Total risk / reward", "${money(p.totalRisk)} / ${money(p.totalReward)}")
                        ResultLine("Capital required", money(p.capitalRequired))
                    }
                    if (p.ratio < 2.0) Notes(listOf("Below 1:2: you need to win more than a third of trades just to break even."))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { clipboard.setText(AnnotatedString(TradingCalculators.planText(p))) }) { Text("Copy plan") }
                        OutlinedButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Trade plan ${p.symbol}".trim())
                                putExtra(Intent.EXTRA_TEXT, TradingCalculators.planText(p))
                            }
                            context.startActivity(Intent.createChooser(send, "Export plan"))
                        }) { Text("Export plan") }
                    }
                }
            }
        }
    }
}
