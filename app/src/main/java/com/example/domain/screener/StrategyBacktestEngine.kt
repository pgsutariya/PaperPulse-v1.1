package com.example.domain.screener

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

enum class BacktestEntryRule(val label: String, val summary: String) {
    TREND_MOMENTUM("Trend + Mom", "Close > 50 & 150 DMA + rising 50 DMA + positive 3M momentum"),
    BREAKOUT_20D("20D Breakout", "Close breaks above prior 20-day high while above 50 DMA"),
    PULLBACK_21EMA("21 EMA Pullback", "Uptrend (Close > 200 DMA) dipping near 21 EMA and reversing up"),
    DARVAS_TIGHT("Tight Base BO", "Prior 20D range ≤ 15% followed by close above box top")
}

enum class BacktestExitRule(val label: String, val summary: String) {
    BELOW_50DMA("Close < 50 DMA", "Exit when daily close drops below 50-day moving average"),
    STOP_8_TARGET_20("SL 8% / Tgt 20%", "Fixed -8% stop loss or +20% target from entry"),
    TRAILING_12("Trail 12%", "Exit on 12% pullback from highest close since entry"),
    TIME_30D("Hold 30 Bars", "Time-based swing exit after 30 trading sessions")
}

data class BacktestConfig(
    val entryRule: BacktestEntryRule = BacktestEntryRule.TREND_MOMENTUM,
    val exitRule: BacktestExitRule = BacktestExitRule.BELOW_50DMA,
    val startingCapital: Double = 1_000_000.0,
    val maxPositions: Int = 5,
    val transactionCostPct: Double = 0.10,
    val applyIndianTax: Boolean = true,
    val marketFilterAbove200Dma: Boolean = true
)

data class BacktestTrade(
    val symbol: String,
    val entryEpochDay: Long,
    val exitEpochDay: Long,
    val entryPrice: Double,
    val exitPrice: Double,
    val holdDays: Int,
    val grossPnl: Double,
    val costPaid: Double,
    val taxPaid: Double,
    val netPnl: Double,
    val returnPct: Double,
    val exitReason: String
)

data class BacktestEquityPoint(
    val stepIndex: Int,
    val equity: Double
)

data class BacktestResult(
    val config: BacktestConfig,
    val elapsedMs: Long,
    val barsEvaluated: Int,
    val totalTrades: Int,
    val winTrades: Int,
    val lossTrades: Int,
    val totalReturnPct: Double,
    val postTaxReturnPct: Double,
    val cagrPct: Double,
    val maxDrawdownPct: Double,
    val profitFactor: Double,
    val avgHoldDays: Double,
    val finalEquityPreTax: Double,
    val finalEquityPostTax: Double,
    val totalCostsPaid: Double,
    val totalTaxPaid: Double,
    val stcgTaxPaid: Double,
    val ltcgTaxPaid: Double,
    val equityCurve: List<BacktestEquityPoint>,
    val trades: List<BacktestTrade>
) {
    val winRatePct: Double
        get() = if (totalTrades <= 0) 0.0 else (winTrades.toDouble() / totalTrades.toDouble()) * 100.0
}

/**
 * Pure Kotlin read-only daily-bar strategy backtester implementing:
 * - Fixed fractional position sizing (1/N of starting capital, non-compounded)
 * - 0.1% per-side transaction cost (configurable)
 * - Indian equity capital gains simulation: 20% STCG (< 365 days) / 12.5% LTCG (≥ 365 days)
 * - Optional benchmark Nifty 50 > 200 DMA regime filter
 *
 * Strictly historical research simulation — never places orders or touches paper portfolio.
 */
object StrategyBacktestEngine {

    private const val STCG_RATE = 0.20
    private const val LTCG_RATE = 0.125

    fun run(
        barsBySymbol: Map<String, List<DailyOhlcvBar>>,
        benchmarkBars: List<DailyOhlcvBar>,
        config: BacktestConfig
    ): BacktestResult {
        val startNs = System.nanoTime()
        val eligible = barsBySymbol.entries
            .mapNotNull { (sym, list) ->
                val clean = list.filter { it.close.isFinite() && it.close > 0.0 && it.high >= it.low }
                if (clean.size >= 60) sym to clean else null
            }
        if (eligible.isEmpty()) {
            return emptyResult(config, (System.nanoTime() - startNs) / 1_000_000L)
        }

        // Align on common epoch days when present, otherwise bar index
        val useDays = eligible.all { (_, b) -> b.any { it.epochDay > 0L } }
        val timeline: List<Long> = if (useDays) {
            eligible.flatMap { (_, b) -> b.map { it.epochDay } }.filter { it > 0L }.distinct().sorted()
        } else {
            val maxLen = eligible.maxOf { it.second.size }
            (0L until maxLen.toLong()).toList()
        }
        if (timeline.size < 60) {
            return emptyResult(config, (System.nanoTime() - startNs) / 1_000_000L)
        }

        // Precompute fast lookup maps per symbol
        data class IndexedSeries(
            val symbol: String,
            val bars: List<DailyOhlcvBar>,
            val dayToIdx: Map<Long, Int>
        )
        val seriesList = eligible.map { (sym, bars) ->
            val map = if (useDays) {
                bars.mapIndexedNotNull { i, b -> if (b.epochDay > 0L) b.epochDay to i else null }.toMap()
            } else {
                bars.indices.associateBy { it.toLong() }
            }
            IndexedSeries(sym, bars, map)
        }

        val benchDayToIdx = if (useDays && benchmarkBars.size >= 60) {
            benchmarkBars.mapIndexedNotNull { i, b -> if (b.epochDay > 0L) b.epochDay to i else null }.toMap()
        } else {
            emptyMap()
        }

        data class OpenPos(
            val symbol: String,
            val entryDay: Long,
            val entryIdx: Int,
            val entryPrice: Double,
            val qty: Double,
            val buyCost: Double,
            var highestClose: Double,
            var barsHeld: Int = 0
        )

        val maxN = config.maxPositions.coerceIn(1, 20)
        val slotCapital = config.startingCapital / maxN.toDouble()
        val costRate = (config.transactionCostPct.coerceAtLeast(0.0)) / 100.0

        val openPositions = LinkedHashMap<String, OpenPos>()
        val closedTrades = ArrayList<BacktestTrade>()
        val equityCurve = ArrayList<BacktestEquityPoint>(timeline.size)
        var realizedGrossPnl = 0.0
        var totalCosts = 0.0
        var stcgTax = 0.0
        var ltcgTax = 0.0
        var peakEquity = config.startingCapital
        var maxDdPct = 0.0

        for ((step, day) in timeline.withIndex()) {
            // Check benchmark regime filter (close >= SMA200 or SMA50 when <200 bars)
            val marketOk = if (!config.marketFilterAbove200Dma || benchDayToIdx.isEmpty()) {
                true
            } else {
                val bi = benchDayToIdx[day]
                if (bi == null || bi < 50) {
                    true
                } else {
                    val look = minOf(200, bi + 1)
                    var sum = 0.0
                    for (k in (bi - look + 1)..bi) sum += benchmarkBars[k].close
                    val ma = sum / look.toDouble()
                    benchmarkBars[bi].close >= ma
                }
            }

            // 1. Evaluate exits
            val toExit = ArrayList<Pair<String, String>>()
            for ((sym, pos) in openPositions) {
                val s = seriesList.firstOrNull { it.symbol == sym } ?: continue
                val i = s.dayToIdx[day] ?: continue
                val close = s.bars[i].close
                pos.barsHeld++
                if (close > pos.highestClose) pos.highestClose = close

                val reason = when (config.exitRule) {
                    BacktestExitRule.BELOW_50DMA -> {
                        if (i >= 49) {
                            var sum = 0.0
                            for (k in (i - 49)..i) sum += s.bars[k].close
                            if (close < sum / 50.0) "Below 50 DMA" else null
                        } else null
                    }
                    BacktestExitRule.STOP_8_TARGET_20 -> {
                        val chg = ((close - pos.entryPrice) / pos.entryPrice) * 100.0
                        when {
                            chg <= -8.0 -> "Stop Loss -8%"
                            chg >= 20.0 -> "Target +20%"
                            else -> null
                        }
                    }
                    BacktestExitRule.TRAILING_12 -> {
                        val dd = ((close - pos.highestClose) / pos.highestClose) * 100.0
                        if (dd <= -12.0) "Trail SL -12%" else null
                    }
                    BacktestExitRule.TIME_30D -> {
                        if (pos.barsHeld >= 30) "30-bar exit" else null
                    }
                }
                if (reason != null) toExit.add(sym to reason)
            }

            for ((sym, reason) in toExit) {
                val pos = openPositions.remove(sym) ?: continue
                val s = seriesList.firstOrNull { it.symbol == sym } ?: continue
                val i = s.dayToIdx[day] ?: continue
                val exitPx = s.bars[i].close
                val gross = (exitPx - pos.entryPrice) * pos.qty
                val sellCost = (exitPx * pos.qty) * costRate
                val tradeCost = pos.buyCost + sellCost
                val holdDays = if (useDays) max(1, (day - pos.entryDay).toInt()) else max(1, pos.barsHeld)
                val taxableProfit = max(0.0, gross - tradeCost)
                val tax = if (config.applyIndianTax && taxableProfit > 0.0) {
                    if (holdDays >= 365) {
                        val t = taxableProfit * LTCG_RATE
                        ltcgTax += t
                        t
                    } else {
                        val t = taxableProfit * STCG_RATE
                        stcgTax += t
                        t
                    }
                } else 0.0
                val net = gross - tradeCost - tax
                val retPct = ((exitPx - pos.entryPrice) / pos.entryPrice) * 100.0

                realizedGrossPnl += gross
                totalCosts += tradeCost
                closedTrades.add(
                    BacktestTrade(
                        symbol = sym,
                        entryEpochDay = pos.entryDay,
                        exitEpochDay = day,
                        entryPrice = pos.entryPrice,
                        exitPrice = exitPx,
                        holdDays = holdDays,
                        grossPnl = gross,
                        costPaid = tradeCost,
                        taxPaid = tax,
                        netPnl = net,
                        returnPct = retPct,
                        exitReason = reason
                    )
                )
            }

            // 2. Evaluate entries if slots open & regime permits
            if (marketOk && openPositions.size < maxN && step >= 50) {
                for (s in seriesList) {
                    if (openPositions.size >= maxN) break
                    if (s.symbol in openPositions) continue
                    val i = s.dayToIdx[day] ?: continue
                    if (i < 55) continue
                    val shouldEnter = matchesEntry(s.bars, i, config.entryRule)
                    if (shouldEnter) {
                        val px = s.bars[i].close
                        val qty = slotCapital / px
                        val buyCost = slotCapital * costRate
                        openPositions[s.symbol] = OpenPos(
                            symbol = s.symbol,
                            entryDay = day,
                            entryIdx = i,
                            entryPrice = px,
                            qty = qty,
                            buyCost = buyCost,
                            highestClose = px
                        )
                    }
                }
            }

            // 3. Mark-to-market equity
            var unrealized = 0.0
            for ((sym, pos) in openPositions) {
                val s = seriesList.firstOrNull { it.symbol == sym } ?: continue
                val i = s.dayToIdx[day] ?: continue
                unrealized += (s.bars[i].close - pos.entryPrice) * pos.qty
            }
            val eq = config.startingCapital + realizedGrossPnl - totalCosts + unrealized
            equityCurve.add(BacktestEquityPoint(step, eq))
            if (eq > peakEquity) peakEquity = eq
            if (peakEquity > 0.0) {
                val dd = ((peakEquity - eq) / peakEquity) * 100.0
                if (dd > maxDdPct) maxDdPct = dd
            }
        }

        // Force close remaining positions at last bar for clean summary
        val lastDay = timeline.last()
        for ((sym, pos) in openPositions.toList()) {
            val s = seriesList.firstOrNull { it.symbol == sym } ?: continue
            val exitPx = s.bars.last().close
            val gross = (exitPx - pos.entryPrice) * pos.qty
            val sellCost = (exitPx * pos.qty) * costRate
            val tradeCost = pos.buyCost + sellCost
            val holdDays = if (useDays) max(1, (lastDay - pos.entryDay).toInt()) else max(1, pos.barsHeld)
            val taxableProfit = max(0.0, gross - tradeCost)
            val tax = if (config.applyIndianTax && taxableProfit > 0.0) {
                if (holdDays >= 365) {
                    val t = taxableProfit * LTCG_RATE; ltcgTax += t; t
                } else {
                    val t = taxableProfit * STCG_RATE; stcgTax += t; t
                }
            } else 0.0
            val net = gross - tradeCost - tax
            realizedGrossPnl += gross
            totalCosts += tradeCost
            closedTrades.add(
                BacktestTrade(
                    symbol = sym,
                    entryEpochDay = pos.entryDay,
                    exitEpochDay = lastDay,
                    entryPrice = pos.entryPrice,
                    exitPrice = exitPx,
                    holdDays = holdDays,
                    grossPnl = gross,
                    costPaid = tradeCost,
                    taxPaid = tax,
                    netPnl = net,
                    returnPct = ((exitPx - pos.entryPrice) / pos.entryPrice) * 100.0,
                    exitReason = "End of sample"
                )
            )
        }

        val totalTax = stcgTax + ltcgTax
        val finalPreTax = config.startingCapital + realizedGrossPnl - totalCosts
        val finalPostTax = finalPreTax - totalTax
        val totalRetPct = ((finalPreTax - config.startingCapital) / config.startingCapital) * 100.0
        val postTaxRetPct = ((finalPostTax - config.startingCapital) / config.startingCapital) * 100.0

        val years = max(0.1, if (useDays) (timeline.last() - timeline.first()).toDouble() / 365.25 else timeline.size.toDouble() / 252.0)
        val cagrPct = if (finalPostTax > 0.0 && config.startingCapital > 0.0) {
            ((finalPostTax / config.startingCapital).pow(1.0 / years) - 1.0) * 100.0
        } else 0.0

        val wins = closedTrades.filter { it.netPnl > 0.0 }
        val losses = closedTrades.filter { it.netPnl <= 0.0 }
        val winSum = wins.sumOf { it.netPnl }
        val lossSum = abs(losses.sumOf { it.netPnl })
        val pf = when {
            lossSum > 0.0 -> winSum / lossSum
            winSum > 0.0 -> 9.99
            else -> 0.0
        }
        val avgHold = if (closedTrades.isEmpty()) 0.0 else closedTrades.map { it.holdDays }.average()
        val elapsedMs = max(1L, (System.nanoTime() - startNs) / 1_000_000L)

        // Downsample equity curve to at most 80 points for crisp Canvas rendering
        val compactCurve = if (equityCurve.size <= 80) {
            equityCurve
        } else {
            val step = (equityCurve.size - 1).toDouble() / 79.0
            (0..79).map { k -> equityCurve[(k * step).toInt().coerceIn(0, equityCurve.lastIndex)] }
        }

        return BacktestResult(
            config = config,
            elapsedMs = elapsedMs,
            barsEvaluated = timeline.size,
            totalTrades = closedTrades.size,
            winTrades = wins.size,
            lossTrades = losses.size,
            totalReturnPct = totalRetPct,
            postTaxReturnPct = postTaxRetPct,
            cagrPct = cagrPct,
            maxDrawdownPct = maxDdPct,
            profitFactor = pf,
            avgHoldDays = avgHold,
            finalEquityPreTax = finalPreTax,
            finalEquityPostTax = finalPostTax,
            totalCostsPaid = totalCosts,
            totalTaxPaid = totalTax,
            stcgTaxPaid = stcgTax,
            ltcgTaxPaid = ltcgTax,
            equityCurve = compactCurve,
            trades = closedTrades.reversed()
        )
    }

    private fun matchesEntry(bars: List<DailyOhlcvBar>, i: Int, rule: BacktestEntryRule): Boolean {
        val close = bars[i].close
        fun smaAt(idx: Int, p: Int): Double {
            var sum = 0.0
            for (k in (idx - p + 1)..idx) sum += bars[k].close
            return sum / p.toDouble()
        }
        return when (rule) {
            BacktestEntryRule.TREND_MOMENTUM -> {
                if (i < 63) return false
                val sma50 = smaAt(i, 50)
                val sma50Prev = smaAt(i - 10, 50)
                val ret3m = ((close - bars[i - 63].close) / bars[i - 63].close) * 100.0
                close > sma50 && sma50 > sma50Prev && ret3m > 5.0
            }
            BacktestEntryRule.BREAKOUT_20D -> {
                val sma50 = smaAt(i, 50)
                var priorHigh = 0.0
                for (k in (i - 20) until i) if (bars[k].high > priorHigh) priorHigh = bars[k].high
                close > priorHigh && close > sma50
            }
            BacktestEntryRule.PULLBACK_21EMA -> {
                val k = 2.0 / 22.0
                var ema = bars[i - 40].close
                for (j in (i - 39)..i) ema = bars[j].close * k + ema * (1.0 - k)
                val prevClose = bars[i - 1].close
                val sma50 = smaAt(i, 50)
                close > sma50 && prevClose <= ema * 1.015 && close > prevClose && close >= ema
            }
            BacktestEntryRule.DARVAS_TIGHT -> {
                var boxHigh = 0.0
                var boxLow = Double.MAX_VALUE
                for (k in (i - 20) until i) {
                    if (bars[k].high > boxHigh) boxHigh = bars[k].high
                    if (bars[k].low < boxLow) boxLow = bars[k].low
                }
                val heightPct = if (boxHigh > 0.0) ((boxHigh - boxLow) / boxHigh) * 100.0 else 100.0
                heightPct in 0.5..15.0 && close > boxHigh
            }
        }
    }

    private fun emptyResult(config: BacktestConfig, elapsedMs: Long) = BacktestResult(
        config = config,
        elapsedMs = elapsedMs,
        barsEvaluated = 0,
        totalTrades = 0,
        winTrades = 0,
        lossTrades = 0,
        totalReturnPct = 0.0,
        postTaxReturnPct = 0.0,
        cagrPct = 0.0,
        maxDrawdownPct = 0.0,
        profitFactor = 0.0,
        avgHoldDays = 0.0,
        finalEquityPreTax = config.startingCapital,
        finalEquityPostTax = config.startingCapital,
        totalCostsPaid = 0.0,
        totalTaxPaid = 0.0,
        stcgTaxPaid = 0.0,
        ltcgTaxPaid = 0.0,
        equityCurve = emptyList(),
        trades = emptyList()
    )

    fun formatDate(epochDay: Long): String =
        if (epochDay > 10_000L) LocalDate.ofEpochDay(epochDay).toString() else "Bar #$epochDay"
}
