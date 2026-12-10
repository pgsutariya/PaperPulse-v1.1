package com.example.domain.tools

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Trading calculators: position size, risk-reward, stop loss and target, stock average, pivot
 * points, Fibonacci levels, zone score and the alert planner.
 *
 * Kotlin twin of `web/shared/calculators.js`; the tests on both sides use the same cases.
 * Each function returns [CalcResult.Ok] or [CalcResult.Error] with a message for the user.
 */
sealed interface CalcResult<out T> {
    data class Ok<T>(val value: T) : CalcResult<T>
    data class Error(val message: String) : CalcResult<Nothing>
}

enum class TradeDirection { LONG, SHORT }

data class PriceLevel(val name: String, val price: Double)

data class PositionSizeResult(
    val riskBudget: Double,
    val riskPerShare: Double,
    val quantity: Long,
    val capitalRequired: Double,
    val actualRisk: Double,
    val actualRiskPct: Double,
    val capitalUsedPct: Double,
    val notes: List<String>
)

data class RiskRewardResult(
    val risk: Double,
    val reward: Double,
    val ratio: Double,
    val breakEvenWinRate: Double,
    val riskPct: Double,
    val rewardPct: Double,
    val targets: List<PriceLevel>
)

data class StopTargetResult(val stop: Double, val risk: Double, val riskPct: Double, val targets: List<PriceLevel>)

enum class StopMethod { ZONE, PERCENT, ATR }

data class Buy(val price: Double, val quantity: Double)

data class Averaging(val possible: Boolean, val shares: Long = 0, val cost: Double = 0.0, val newAverage: Double = 0.0, val reason: String = "")

data class StockAverageResult(
    val quantity: Double,
    val invested: Double,
    val average: Double,
    val marketValue: Double?,
    val pnl: Double?,
    val pnlPct: Double?,
    val averaging: Averaging?
)

enum class PivotMethod(val label: String) {
    CLASSIC("Classic"), FIBONACCI("Fibonacci"), CAMARILLA("Camarilla"), WOODIE("Woodie"), CPR("CPR")
}

data class PivotResult(val method: PivotMethod, val levels: List<PriceLevel>, val cprWidthPct: Double? = null)

data class FibLevel(val ratio: Double, val price: Double)

data class FibonacciResult(val range: Double, val retracements: List<FibLevel>, val extensions: List<FibLevel>)

enum class ZoneFreshness { FRESH, ONCE, MORE }
enum class ZoneLegOut { TWO, ONE_GAP, ONE }
enum class ZoneContext { FULL, PARTIAL, NONE }

data class ZoneScoreResult(
    val freshness: Double,
    val legOut: Double,
    val base: Double,
    val total: Double,
    val grade: String,
    val notes: List<String>
)

data class TradePlanResult(
    val symbol: String,
    val direction: TradeDirection,
    val entry: Double,
    val stop: Double,
    val target: Double,
    val riskPerShare: Double,
    val rewardPerShare: Double,
    val ratio: Double,
    val stopPct: Double,
    val targetPct: Double,
    val quantity: Long?,
    val totalRisk: Double?,
    val totalReward: Double?,
    val capitalRequired: Double?
)

object TradingCalculators {

    private fun pos(v: Double?) = v != null && v.isFinite() && v > 0.0

    private fun checkLevels(direction: TradeDirection, entry: Double?, stop: Double?, target: Double?): String? {
        if (!pos(entry) || !pos(stop)) return "Enter a positive entry and stop loss."
        if (target != null && !pos(target)) return "Enter a positive target."
        val e = entry!!
        val s = stop!!
        val long = direction == TradeDirection.LONG
        if (long && s >= e) return "For a long trade the stop loss must be below the entry."
        if (!long && s <= e) return "For a short trade the stop loss must be above the entry."
        if (target != null && long && target <= e) return "For a long trade the target must be above the entry."
        if (target != null && !long && target >= e) return "For a short trade the target must be below the entry."
        return null
    }

    private fun ladder(entry: Double, risk: Double, long: Boolean) =
        (1..3).map { r -> PriceLevel("${r}R", entry + (if (long) 1 else -1) * r * risk) }

    fun positionSize(capital: Double?, riskPct: Double?, entry: Double?, stop: Double?, lotSize: Double? = 1.0): CalcResult<PositionSizeResult> {
        if (!pos(capital)) return CalcResult.Error("Enter your trading capital.")
        if (!pos(riskPct) || riskPct!! > 100.0) return CalcResult.Error("Risk per trade must be between 0 and 100%.")
        if (!pos(entry) || !pos(stop) || entry == stop) return CalcResult.Error("Entry and stop loss must be different positive prices.")
        val cap = capital!!
        val lot = if (pos(lotSize)) floor(lotSize!!).toLong().coerceAtLeast(1L) else 1L
        val budget = cap * riskPct / 100.0
        val perShare = abs(entry!! - stop!!)
        val byRisk = floor(budget / perShare / lot).toLong() * lot
        val byCapital = floor(cap / entry / lot).toLong() * lot
        val qty = max(0L, min(byRisk, byCapital))
        val notes = ArrayList<String>()
        if (byCapital < byRisk) notes += "Capital, not risk, limits the size: the full risk budget would need more money than you have."
        if (qty == 0L) notes += "The stop is too wide for this risk budget to buy even one lot."
        return CalcResult.Ok(
            PositionSizeResult(
                riskBudget = budget,
                riskPerShare = perShare,
                quantity = qty,
                capitalRequired = qty * entry,
                actualRisk = qty * perShare,
                actualRiskPct = qty * perShare / cap * 100.0,
                capitalUsedPct = qty * entry / cap * 100.0,
                notes = notes
            )
        )
    }

    fun riskReward(direction: TradeDirection, entry: Double?, stop: Double?, target: Double?): CalcResult<RiskRewardResult> {
        checkLevels(direction, entry, stop, target)?.let { return CalcResult.Error(it) }
        if (!pos(target)) return CalcResult.Error("Enter a target.")
        val e = entry!!
        val risk = abs(e - stop!!)
        val reward = abs(target!! - e)
        val ratio = reward / risk
        return CalcResult.Ok(
            RiskRewardResult(
                risk = risk,
                reward = reward,
                ratio = ratio,
                breakEvenWinRate = 1.0 / (1.0 + ratio) * 100.0,
                riskPct = risk / e * 100.0,
                rewardPct = reward / e * 100.0,
                targets = ladder(e, risk, direction == TradeDirection.LONG)
            )
        )
    }

    fun stopLossTarget(
        method: StopMethod,
        direction: TradeDirection,
        entry: Double?,
        distal: Double? = null,
        bufferPct: Double? = 0.1,
        pct: Double? = null,
        atr: Double? = null,
        multiple: Double? = 1.5
    ): CalcResult<StopTargetResult> {
        if (!pos(entry)) return CalcResult.Error("Enter the entry price.")
        val e = entry!!
        val long = direction == TradeDirection.LONG
        val stop: Double = when (method) {
            StopMethod.ZONE -> {
                if (!pos(distal)) return CalcResult.Error("Enter the zone's distal line.")
                val d = distal!!
                if (if (long) d >= e else d <= e) {
                    return CalcResult.Error(
                        if (long) "For a long trade the distal line must be below the entry." else "For a short trade the distal line must be above the entry."
                    )
                }
                val buf = (bufferPct?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0) / 100.0
                if (long) d * (1 - buf) else d * (1 + buf)
            }
            StopMethod.PERCENT -> {
                if (!pos(pct) || pct!! >= 100.0) return CalcResult.Error("Enter a stop distance between 0 and 100%.")
                if (long) e * (1 - pct / 100.0) else e * (1 + pct / 100.0)
            }
            StopMethod.ATR -> {
                if (!pos(atr)) return CalcResult.Error("Enter the ATR value.")
                if (!pos(multiple)) return CalcResult.Error("Enter an ATR multiple.")
                val s = if (long) e - atr!! * multiple!! else e + atr!! * multiple!!
                if (s <= 0.0) return CalcResult.Error("That ATR stop would be below zero.")
                s
            }
        }
        val risk = abs(e - stop)
        return CalcResult.Ok(StopTargetResult(stop, risk, risk / e * 100.0, ladder(e, risk, long)))
    }

    fun stockAverage(buys: List<Buy>, marketPrice: Double? = null, targetAverage: Double? = null): CalcResult<StockAverageResult> {
        val rows = buys.filter { pos(it.price) && pos(it.quantity) }
        if (rows.isEmpty()) return CalcResult.Error("Add at least one buy with a price and quantity.")
        if (rows.size > 10) return CalcResult.Error("Up to ten buys.")
        val qty = rows.sumOf { it.quantity }
        val invested = rows.sumOf { it.price * it.quantity }
        val avg = invested / qty
        val mv = if (pos(marketPrice)) qty * marketPrice!! else null
        val pnl = mv?.let { it - invested }
        val averaging = if (pos(marketPrice) && pos(targetAverage)) {
            val m = marketPrice!!
            val t = targetAverage!!
            if ((t - avg) * (t - m) >= 0) {
                Averaging(false, reason = "The target average must lie between your current average and the market price.")
            } else {
                val shares = ceil(qty * (avg - t) / (t - m)).toLong()
                Averaging(true, shares, shares * m, (invested + shares * m) / (qty + shares))
            }
        } else null
        return CalcResult.Ok(StockAverageResult(qty, invested, avg, mv, pnl, pnl?.let { it / invested * 100.0 }, averaging))
    }

    fun pivots(high: Double?, low: Double?, close: Double?, method: PivotMethod): CalcResult<PivotResult> {
        if (!pos(high) || !pos(low) || !pos(close)) return CalcResult.Error("Enter the previous high, low and close.")
        val h = high!!
        val l = low!!
        val c = close!!
        if (h < l) return CalcResult.Error("High must be at or above low.")
        if (c > h || c < l) return CalcResult.Error("Close must lie between the high and the low.")
        val range = h - l
        val out = ArrayList<PriceLevel>()
        fun add(n: String, p: Double) { out += PriceLevel(n, p) }
        when (method) {
            PivotMethod.CLASSIC -> {
                val p = (h + l + c) / 3
                add("R3", h + 2 * (p - l)); add("R2", p + range); add("R1", 2 * p - l)
                add("P", p)
                add("S1", 2 * p - h); add("S2", p - range); add("S3", l - 2 * (h - p))
            }
            PivotMethod.FIBONACCI -> {
                val p = (h + l + c) / 3
                add("R3", p + range); add("R2", p + 0.618 * range); add("R1", p + 0.382 * range)
                add("P", p)
                add("S1", p - 0.382 * range); add("S2", p - 0.618 * range); add("S3", p - range)
            }
            PivotMethod.CAMARILLA -> {
                add("R4", c + range * 1.1 / 2); add("R3", c + range * 1.1 / 4)
                add("R2", c + range * 1.1 / 6); add("R1", c + range * 1.1 / 12)
                add("S1", c - range * 1.1 / 12); add("S2", c - range * 1.1 / 6)
                add("S3", c - range * 1.1 / 4); add("S4", c - range * 1.1 / 2)
            }
            PivotMethod.WOODIE -> {
                val p = (h + l + 2 * c) / 4
                add("R2", p + range); add("R1", 2 * p - l)
                add("P", p)
                add("S1", 2 * p - h); add("S2", p - range)
            }
            PivotMethod.CPR -> {
                val p = (h + l + c) / 3
                val bc = (h + l) / 2
                val tc = 2 * p - bc
                add("TC", max(tc, bc)); add("Pivot", p); add("BC", min(tc, bc))
                add("R1", 2 * p - l); add("S1", 2 * p - h)
                return CalcResult.Ok(PivotResult(method, out, abs(tc - bc) / p * 100.0))
            }
        }
        return CalcResult.Ok(PivotResult(method, out))
    }

    val RETRACEMENTS = listOf(0.236, 0.382, 0.5, 0.618, 0.786)
    val EXTENSIONS = listOf(1.272, 1.618)

    /** [up] means price rose from the low to the high, so retracements sit below the high. */
    fun fibonacci(swingHigh: Double?, swingLow: Double?, up: Boolean): CalcResult<FibonacciResult> {
        if (!pos(swingHigh) || !pos(swingLow)) return CalcResult.Error("Enter the swing high and swing low.")
        val hi = swingHigh!!
        val lo = swingLow!!
        if (hi <= lo) return CalcResult.Error("The swing high must be above the swing low.")
        val range = hi - lo
        return CalcResult.Ok(
            FibonacciResult(
                range = range,
                retracements = RETRACEMENTS.map { r -> FibLevel(r, if (up) hi - r * range else lo + r * range) },
                extensions = EXTENSIONS.map { e -> FibLevel(e, if (up) lo + e * range else hi - e * range) }
            )
        )
    }

    fun zoneScore(freshness: ZoneFreshness, legOut: ZoneLegOut, baseCount: Int, context: ZoneContext = ZoneContext.NONE): CalcResult<ZoneScoreResult> {
        if (baseCount < 1) return CalcResult.Error("A zone has at least one base candle.")
        if (baseCount > 6) return CalcResult.Error("More than six base candles is not a zone.")
        val f = when (freshness) { ZoneFreshness.FRESH -> 3.0; ZoneFreshness.ONCE -> 1.5; ZoneFreshness.MORE -> 0.0 }
        val l = if (legOut == ZoneLegOut.ONE) 1.0 else 2.0
        val b = when { baseCount <= 3 -> 2.0; baseCount <= 5 -> 1.0; else -> 0.0 }
        val total = f + l + b
        val grade = when { total >= 6.0 -> "A"; total >= 4.5 -> "B"; total >= 3.0 -> "C"; else -> "D" }
        val notes = ArrayList<String>()
        if (freshness == ZoneFreshness.MORE) notes += "Tested twice or more: most of the waiting orders are likely used up."
        if (context == ZoneContext.FULL) notes += "Sits fully inside a higher-timeframe zone: it can rank above a higher score that stands alone."
        if (context == ZoneContext.PARTIAL) notes += "Partly overlaps a higher-timeframe zone."
        return CalcResult.Ok(ZoneScoreResult(f, l, b, total, grade, notes))
    }

    fun plan(symbol: String, direction: TradeDirection, entry: Double?, stop: Double?, target: Double?, budget: Double? = null): CalcResult<TradePlanResult> {
        checkLevels(direction, entry, stop, target)?.let { return CalcResult.Error(it) }
        if (!pos(target)) return CalcResult.Error("Enter a target.")
        val e = entry!!
        val risk = abs(e - stop!!)
        val reward = abs(target!! - e)
        val qty = if (pos(budget)) floor(budget!! / risk).toLong() else null
        return CalcResult.Ok(
            TradePlanResult(
                symbol = symbol.trim().uppercase(),
                direction = direction,
                entry = e,
                stop = stop,
                target = target,
                riskPerShare = risk,
                rewardPerShare = reward,
                ratio = reward / risk,
                stopPct = risk / e * 100.0,
                targetPct = reward / e * 100.0,
                quantity = qty,
                totalRisk = qty?.let { it * risk },
                totalReward = qty?.let { it * reward },
                capitalRequired = qty?.let { it * e }
            )
        )
    }

    fun money(v: Double?): String {
        if (v == null || !v.isFinite()) return "—"
        val nf = java.text.NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag("en-IN"))
        nf.minimumFractionDigits = 2
        nf.maximumFractionDigits = 2
        return (if (v < 0) "-" else "") + "₹" + nf.format(kotlin.math.abs(v))
    }

    fun planText(p: TradePlanResult, writtenAt: java.time.Instant = java.time.Instant.now()): String = buildString {
        appendLine("PaperPulse trade plan" + if (p.symbol.isNotEmpty()) " — ${p.symbol}" else "")
        appendLine("Written: ${writtenAt.toString().take(16).replace('T', ' ')} UTC")
        appendLine("Direction: ${if (p.direction == TradeDirection.SHORT) "Short" else "Long"}")
        appendLine("Entry: ${money(p.entry)}")
        appendLine("Stop loss: ${money(p.stop)} (${String.format(java.util.Locale.US, "%.2f", p.stopPct)}% from entry)")
        appendLine("Target: ${money(p.target)} (${String.format(java.util.Locale.US, "%.2f", p.targetPct)}% from entry)")
        appendLine("Risk per share: ${money(p.riskPerShare)} · Reward per share: ${money(p.rewardPerShare)}")
        appendLine("Reward:risk: 1:${String.format(java.util.Locale.US, "%.2f", p.ratio)}")
        if (p.quantity != null) {
            appendLine("Quantity for the risk budget: ${p.quantity}")
            appendLine("Total risk: ${money(p.totalRisk)} · Total reward: ${money(p.totalReward)} · Capital: ${money(p.capitalRequired)}")
        }
        appendLine()
        appendLine("Price alerts to set:")
        appendLine("- Entry: price reaches ${money(p.entry)}")
        appendLine("- Stop loss: price reaches ${money(p.stop)}")
        appendLine("- Target: price reaches ${money(p.target)}")
        appendLine()
        append("Your own levels; not a recommendation.")
    }
}
