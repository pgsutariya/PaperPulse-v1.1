package com.example.domain.analysis

import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Configuration matching the 3-layer Intraday CPR + Momentum + Multi-Target ATR setup.
 * Designed for Indian index/F&O/MCX charts (default IST session windows) while remaining
 * cleanly reusable across Crypto and US markets via exchange-aware session zones.
 */
data class CprMomentumConfig(
    val narrowThresholdPct: Double = 0.25,
    val onlyNarrowCpr: Boolean = false,
    val emaFastLen: Int = 9,
    val emaSlowLen: Int = 21,
    val rsiLen: Int = 14,
    val rsiBullThreshold: Double = 55.0,
    val rsiBearThreshold: Double = 45.0,
    val useVwapFilter: Boolean = true,
    val atrLen: Int = 14,
    val slMult: Double = 1.5,
    val tp1Mult: Double = 1.5,
    val tp2Mult: Double = 3.0,
    val tp3Mult: Double = 4.5,
    val moveBeAfterTp1: Boolean = true,
    val maxTradesPerDay: Int = 2,
    val commissionPct: Double = 0.03,
    val strategyTag: String = "CPR_MOM_V6",
    val entryStartMinuteIst: Int = 9 * 60 + 20, // 09:20 IST
    val entryEndMinuteIst: Int = 14 * 60 + 45,  // 14:45 IST
    val eodExitMinuteIst: Int = 15 * 60 + 15    // 15:15 IST
) {
    fun forSegment(segment: MarketSegment): CprMomentumConfig = when (segment) {
        MarketSegment.MCX -> copy(
            entryStartMinuteIst = 9 * 60 + 30,
            entryEndMinuteIst = 22 * 60 + 30,
            eodExitMinuteIst = 23 * 60 + 15
        )
        else -> this
    }
}

data class CprDailyLevels(
    val pivot: Double,
    val tc: Double,
    val bc: Double,
    val cprTop: Double,
    val cprBottom: Double,
    val cprWidthPct: Double,
    val isNarrow: Boolean,
    val r1: Double,
    val r2: Double,
    val s1: Double,
    val s2: Double,
    val prevHigh: Double,
    val prevLow: Double,
    val prevClose: Double,
    val isPriorSession: Boolean
)

enum class CprSignalDirection(val label: String, val optionType: String, val isLong: Boolean) {
    LONG("BUY CE", "CE", true),
    SHORT("BUY PE", "PE", false)
}

enum class CprWebhookEvent(val eventName: String, val label: String, val defaultAction: String, val defaultQtyPct: Int) {
    ENTRY("ENTRY", "Entry", "BUY", 100),
    TP1_EXIT("TP1_EXIT", "TP1 (50%)", "SELL", 50),
    TP2_EXIT("TP2_EXIT", "TP2 (25%)", "SELL", 25),
    TP3_EXIT("TP3_EXIT", "TP3 (25%)", "SELL", 25),
    SL_EXIT("SL_EXIT", "Stop Loss", "SELL", 100),
    EOD_EXIT("EOD_EXIT", "EOD Exit", "SELL", 100)
}

data class CprSimulatedTrade(
    val symbol: String,
    val direction: CprSignalDirection,
    val entryPrice: Double,
    val exitPrice: Double,
    val slPrice: Double,
    val tp1Price: Double,
    val tp2Price: Double,
    val tp3Price: Double,
    val tp1Hit: Boolean,
    val tp2Hit: Boolean,
    val tp3Hit: Boolean,
    val movedToBreakeven: Boolean,
    val exitReason: String,
    val netReturnPct: Double,
    val exitEpochMs: Long
)

data class CprBacktestSummary(
    val totalTrades: Int = 0,
    val winTrades: Int = 0,
    val lossTrades: Int = 0,
    val winRatePct: Double = 0.0,
    val profitFactor: Double = 0.0,
    val netReturnPct: Double = 0.0,
    val maxDrawdownPct: Double = 0.0,
    val equityCurve: List<Double> = emptyList(),
    val trades: List<CprSimulatedTrade> = emptyList()
)

data class CprScanItem(
    val symbol: String,
    val name: String,
    val segment: MarketSegment,
    val group: VwapAssetGroup,
    val timeframe: Timeframe,
    val tickSize: Double,
    val spotPrice: Double,
    val cpr: CprDailyLevels,
    val emaFast: Double,
    val emaSlow: Double,
    val vwap: Double,
    val rsi: Double,
    val atr: Double,
    val activeDirection: CprSignalDirection?,
    val freshTrigger: Boolean,
    val entryPrice: Double,
    val stopLoss: Double,
    val tp1: Double,
    val tp2: Double,
    val tp3: Double,
    val tp1Hit: Boolean,
    val activeSl: Double,
    val backtest: CprBacktestSummary,
    val evaluatedAtMillis: Long
)

/**
 * Pure Kotlin non-repainting engine implementing the 3-layer Intraday CPR + Momentum +
 * Multi-Target ATR setup (50% TP1, 25% TP2, 25% TP3, Breakeven SL shift after TP1, IST session
 * gating, and exact TradingView-style JSON webhook payload generation).
 */
object CprMomentumAtrEngine {

    private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    private val IST_TS_FMT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(IST_ZONE)

    fun computeCprLevels(
        prevHigh: Double,
        prevLow: Double,
        prevClose: Double,
        narrowThresholdPct: Double = 0.25,
        isPriorSession: Boolean = true
    ): CprDailyLevels {
        val pivot = (prevHigh + prevLow + prevClose) / 3.0
        val bc = (prevHigh + prevLow) / 2.0
        val tc = (pivot - bc) + pivot
        val cprTop = max(tc, bc)
        val cprBottom = min(tc, bc)
        val widthPct = if (pivot > 0.0) ((cprTop - cprBottom) / pivot) * 100.0 else 0.0
        val r1 = (2.0 * pivot) - prevLow
        val s1 = (2.0 * pivot) - prevHigh
        val r2 = pivot + (prevHigh - prevLow)
        val s2 = pivot - (prevHigh - prevLow)
        return CprDailyLevels(
            pivot = pivot,
            tc = tc,
            bc = bc,
            cprTop = cprTop,
            cprBottom = cprBottom,
            cprWidthPct = widthPct,
            isNarrow = widthPct <= narrowThresholdPct,
            r1 = r1,
            r2 = r2,
            s1 = s1,
            s2 = s2,
            prevHigh = prevHigh,
            prevLow = prevLow,
            prevClose = prevClose,
            isPriorSession = isPriorSession
        )
    }

    fun evaluateInstrument(
        instrument: Instrument,
        candles: List<Candle>,
        timeframe: Timeframe,
        baseConfig: CprMomentumConfig = CprMomentumConfig(),
        nowMs: Long = System.currentTimeMillis()
    ): CprScanItem? {
        val clean = candles.filter {
            it.high.isFinite() && it.low.isFinite() && it.close.isFinite() &&
                it.high > 0.0 && it.low > 0.0 && it.close > 0.0 && it.high >= it.low
        }
        val minNeeded = max(baseConfig.emaSlowLen, max(baseConfig.rsiLen, baseConfig.atrLen)) + 10
        if (clean.size < minNeeded) return null

        val cfg = baseConfig.forSegment(instrument.segment)
        val zone = SessionCalendar.zoneFor(instrument.segment)

        // Build per-bar session date keys so CPR always comes from the PRIOR session (non-repainting)
        val sessionDates = clean.map { it.timestamp.atZone(zone).toLocalDate() }
        val barsByDate = clean.indices.groupBy { sessionDates[it] }
        val sortedDates = barsByDate.keys.sorted()

        val cprByDate = HashMap<LocalDate, CprDailyLevels>()
        for ((idx, date) in sortedDates.withIndex()) {
            val refIndices = if (idx > 0) barsByDate[sortedDates[idx - 1]] else barsByDate[date]
            val isPrior = idx > 0
            if (refIndices.isNullOrEmpty()) continue
            val ph = refIndices.maxOf { clean[it].high }
            val pl = refIndices.minOf { clean[it].low }
            val pc = clean[refIndices.last()].close
            cprByDate[date] = computeCprLevels(ph, pl, pc, cfg.narrowThresholdPct, isPriorSession = isPrior)
        }

        val latestDate = sessionDates.last()
        val latestCpr = cprByDate[latestDate] ?: return null

        // Compute indicator series across closed candles
        val closes = clean.map { it.close }
        val emaFastSeries = emaSeries(closes, cfg.emaFastLen)
        val emaSlowSeries = emaSeries(closes, cfg.emaSlowLen)
        val rsiSeries = rsiSeries(closes, cfg.rsiLen)
        val atrSeries = atrSeries(clean, cfg.atrLen)
        val vwapSeries = sessionVwapSeries(clean, sessionDates)

        // Run scaled-exit intraday simulation across all available bars
        var activeDir: CprSignalDirection? = null
        var freshTrigger = false
        var activeEntry = 0.0
        var activeSl = 0.0
        var activeInitialSl = 0.0
        var activeTp1 = 0.0
        var activeTp2 = 0.0
        var activeTp3 = 0.0
        var tp1Hit = false
        var tp2Hit = false
        var tp3Hit = false
        var movedBe = false
        var remainingPct = 0.0
        var tradeRealizedGrossPct = 0.0
        var tradesToday = 0
        var prevDate: LocalDate? = null
        var prevBull = false
        var prevBear = false

        val simTrades = ArrayList<CprSimulatedTrade>()
        val equityCurve = ArrayList<Double>()
        var equity = 100.0
        var peakEquity = 100.0
        var maxDdPct = 0.0

        val enforceIstClock = instrument.segment != MarketSegment.CRYPTO && instrument.segment != MarketSegment.FOREX

        fun finalizeTrade(exitPx: Double, reason: String, exitEpochMs: Long) {
            val dir = activeDir ?: return
            val movePct = if (dir.isLong) {
                ((exitPx - activeEntry) / activeEntry) * 100.0
            } else {
                ((activeEntry - exitPx) / activeEntry) * 100.0
            }
            val totalGross = tradeRealizedGrossPct + (movePct * (remainingPct / 100.0))
            val netPct = totalGross - (cfg.commissionPct * 2.0)
            equity *= (1.0 + netPct / 100.0)
            if (equity > peakEquity) peakEquity = equity
            if (peakEquity > 0.0) {
                val dd = ((peakEquity - equity) / peakEquity) * 100.0
                if (dd > maxDdPct) maxDdPct = dd
            }
            equityCurve.add(equity)
            simTrades.add(
                CprSimulatedTrade(
                    symbol = instrument.symbol,
                    direction = dir,
                    entryPrice = activeEntry,
                    exitPrice = exitPx,
                    slPrice = activeInitialSl,
                    tp1Price = activeTp1,
                    tp2Price = activeTp2,
                    tp3Price = activeTp3,
                    tp1Hit = tp1Hit,
                    tp2Hit = tp2Hit,
                    tp3Hit = tp3Hit,
                    movedToBreakeven = movedBe,
                    exitReason = reason,
                    netReturnPct = netPct,
                    exitEpochMs = exitEpochMs
                )
            )
            activeDir = null
            remainingPct = 0.0
            tradeRealizedGrossPct = 0.0
            tp1Hit = false
            tp2Hit = false
            tp3Hit = false
            movedBe = false
        }

        for (i in clean.indices) {
            val bar = clean[i]
            val date = sessionDates[i]
            val cpr = cprByDate[date] ?: continue
            if (date != prevDate) {
                // Close any lingering intraday trade on session roll
                if (activeDir != null) {
                    finalizeTrade(clean[max(0, i - 1)].close, "Session Roll", clean[max(0, i - 1)].timestamp.toEpochMilli())
                }
                tradesToday = 0
                prevBull = false
                prevBear = false
                prevDate = date
            }

            val ef = emaFastSeries[i]
            val es = emaSlowSeries[i]
            val rsi = rsiSeries[i]
            val atr = atrSeries[i]
            val vwap = vwapSeries[i]
            if (ef == null || es == null || rsi == null || atr == null || atr <= 0.0 || vwap <= 0.0) continue

            val localMin = bar.timestamp.atZone(IST_ZONE).toLocalTime().let { it.hour * 60 + it.minute }
            val inSession = !enforceIstClock || (localMin in cfg.entryStartMinuteIst..cfg.entryEndMinuteIst)
            val isEod = enforceIstClock && localMin >= cfg.eodExitMinuteIst

            // Manage open simulated position first (SL / TP1 50% / BE / TP2 25% / TP3 25% / EOD)
            val curDir = activeDir
            if (curDir != null) {
                if (isEod) {
                    finalizeTrade(bar.close, "EOD Square-Off", bar.timestamp.toEpochMilli())
                } else if (curDir.isLong) {
                    if (bar.low <= activeSl) {
                        val reason = if (movedBe && abs(activeSl - activeEntry) <= 1e-6) "Breakeven SL" else "Stop Loss"
                        finalizeTrade(activeSl, reason, bar.timestamp.toEpochMilli())
                    } else {
                        if (!tp1Hit && bar.high >= activeTp1) {
                            tp1Hit = true
                            val chunk = min(50.0, remainingPct)
                            tradeRealizedGrossPct += ((activeTp1 - activeEntry) / activeEntry) * 100.0 * (chunk / 100.0)
                            remainingPct -= chunk
                            if (cfg.moveBeAfterTp1 && activeSl < activeEntry) {
                                activeSl = activeEntry
                                movedBe = true
                            }
                        }
                        if (activeDir != null && !tp2Hit && bar.high >= activeTp2) {
                            tp2Hit = true
                            val chunk = min(25.0, remainingPct)
                            tradeRealizedGrossPct += ((activeTp2 - activeEntry) / activeEntry) * 100.0 * (chunk / 100.0)
                            remainingPct -= chunk
                        }
                        if (activeDir != null && !tp3Hit && bar.high >= activeTp3) {
                            tp3Hit = true
                            finalizeTrade(activeTp3, "TP3 Full Exit", bar.timestamp.toEpochMilli())
                        }
                    }
                } else {
                    if (bar.high >= activeSl) {
                        val reason = if (movedBe && abs(activeSl - activeEntry) <= 1e-6) "Breakeven SL" else "Stop Loss"
                        finalizeTrade(activeSl, reason, bar.timestamp.toEpochMilli())
                    } else {
                        if (!tp1Hit && bar.low <= activeTp1) {
                            tp1Hit = true
                            val chunk = min(50.0, remainingPct)
                            tradeRealizedGrossPct += ((activeEntry - activeTp1) / activeEntry) * 100.0 * (chunk / 100.0)
                            remainingPct -= chunk
                            if (cfg.moveBeAfterTp1 && activeSl > activeEntry) {
                                activeSl = activeEntry
                                movedBe = true
                            }
                        }
                        if (activeDir != null && !tp2Hit && bar.low <= activeTp2) {
                            tp2Hit = true
                            val chunk = min(25.0, remainingPct)
                            tradeRealizedGrossPct += ((activeEntry - activeTp2) / activeEntry) * 100.0 * (chunk / 100.0)
                            remainingPct -= chunk
                        }
                        if (activeDir != null && !tp3Hit && bar.low <= activeTp3) {
                            tp3Hit = true
                            finalizeTrade(activeTp3, "TP3 Full Exit", bar.timestamp.toEpochMilli())
                        }
                    }
                }
            }

            val vwapBullOk = !cfg.useVwapFilter || bar.close > vwap
            val vwapBearOk = !cfg.useVwapFilter || bar.close < vwap
            val bullCond = bar.close > cpr.cprTop && ef > es && bar.close > ef && vwapBullOk && rsi > cfg.rsiBullThreshold
            val bearCond = bar.close < cpr.cprBottom && ef < es && bar.close < ef && vwapBearOk && rsi < cfg.rsiBearThreshold
            val cprOk = !cfg.onlyNarrowCpr || cpr.isNarrow

            val longTrigger = bullCond && !prevBull && inSession && !isEod && cprOk && tradesToday < cfg.maxTradesPerDay
            val shortTrigger = bearCond && !prevBear && inSession && !isEod && cprOk && tradesToday < cfg.maxTradesPerDay

            freshTrigger = false
            if (activeDir == null && longTrigger) {
                activeDir = CprSignalDirection.LONG
                activeEntry = bar.close
                activeInitialSl = bar.close - atr * cfg.slMult
                activeSl = activeInitialSl
                activeTp1 = bar.close + atr * cfg.tp1Mult
                activeTp2 = bar.close + atr * cfg.tp2Mult
                activeTp3 = bar.close + atr * cfg.tp3Mult
                remainingPct = 100.0
                tradeRealizedGrossPct = 0.0
                tp1Hit = false; tp2Hit = false; tp3Hit = false; movedBe = false
                tradesToday++
                freshTrigger = (i == clean.lastIndex)
            } else if (activeDir == null && shortTrigger) {
                activeDir = CprSignalDirection.SHORT
                activeEntry = bar.close
                activeInitialSl = bar.close + atr * cfg.slMult
                activeSl = activeInitialSl
                activeTp1 = bar.close - atr * cfg.tp1Mult
                activeTp2 = bar.close - atr * cfg.tp2Mult
                activeTp3 = bar.close - atr * cfg.tp3Mult
                remainingPct = 100.0
                tradeRealizedGrossPct = 0.0
                tp1Hit = false; tp2Hit = false; tp3Hit = false; movedBe = false
                tradesToday++
                freshTrigger = (i == clean.lastIndex)
            }

            prevBull = bullCond
            prevBear = bearCond
        }

        val lastIdx = clean.lastIndex
        val lastClose = clean[lastIdx].close
        val lastEf = emaFastSeries[lastIdx] ?: return null
        val lastEs = emaSlowSeries[lastIdx] ?: return null
        val lastRsi = rsiSeries[lastIdx] ?: return null
        val lastAtr = atrSeries[lastIdx] ?: return null
        val lastVwap = vwapSeries[lastIdx]

        // Preview projected levels even when flat (directional hint based on close vs CPR)
        val previewDir = activeDir ?: if (lastClose >= latestCpr.pivot) CprSignalDirection.LONG else CprSignalDirection.SHORT
        val dispEntry = if (activeDir != null) activeEntry else lastClose
        val dispSl = if (activeDir != null) activeInitialSl else if (previewDir.isLong) lastClose - lastAtr * cfg.slMult else lastClose + lastAtr * cfg.slMult
        val dispActiveSl = if (activeDir != null) activeSl else dispSl
        val dispTp1 = if (activeDir != null) activeTp1 else if (previewDir.isLong) lastClose + lastAtr * cfg.tp1Mult else lastClose - lastAtr * cfg.tp1Mult
        val dispTp2 = if (activeDir != null) activeTp2 else if (previewDir.isLong) lastClose + lastAtr * cfg.tp2Mult else lastClose - lastAtr * cfg.tp2Mult
        val dispTp3 = if (activeDir != null) activeTp3 else if (previewDir.isLong) lastClose + lastAtr * cfg.tp3Mult else lastClose - lastAtr * cfg.tp3Mult

        val wins = simTrades.filter { it.netReturnPct > 0.0 }
        val losses = simTrades.filter { it.netReturnPct <= 0.0 }
        val grossWin = wins.sumOf { it.netReturnPct }
        val grossLoss = abs(losses.sumOf { it.netReturnPct })
        val pf = when {
            grossLoss > 0.0 -> grossWin / grossLoss
            grossWin > 0.0 -> 9.99
            else -> 0.0
        }
        val winRate = if (simTrades.isEmpty()) 0.0 else (wins.size.toDouble() / simTrades.size.toDouble()) * 100.0
        val btSummary = CprBacktestSummary(
            totalTrades = simTrades.size,
            winTrades = wins.size,
            lossTrades = losses.size,
            winRatePct = winRate,
            profitFactor = pf,
            netReturnPct = equity - 100.0,
            maxDrawdownPct = maxDdPct,
            equityCurve = if (equityCurve.isEmpty()) emptyList() else listOf(100.0) + equityCurve,
            trades = simTrades.reversed()
        )

        return CprScanItem(
            symbol = instrument.symbol,
            name = instrument.displayName,
            segment = instrument.segment,
            group = VwapAssetGroup.fromSegment(instrument.segment, instrument.symbol),
            timeframe = timeframe,
            tickSize = instrument.tickSize.toDouble().takeIf { it > 0.0 } ?: 0.05,
            spotPrice = lastClose,
            cpr = latestCpr,
            emaFast = lastEf,
            emaSlow = lastEs,
            vwap = lastVwap,
            rsi = lastRsi,
            atr = lastAtr,
            activeDirection = activeDir,
            freshTrigger = freshTrigger,
            entryPrice = dispEntry,
            stopLoss = dispSl,
            tp1 = dispTp1,
            tp2 = dispTp2,
            tp3 = dispTp3,
            tp1Hit = tp1Hit,
            activeSl = dispActiveSl,
            backtest = btSummary,
            evaluatedAtMillis = nowMs
        )
    }

    /**
     * Produces the exact TradingView-compatible JSON webhook payload (uses a secret placeholder —
     * never embeds real credentials).
     */
    fun buildWebhookJson(
        item: CprScanItem,
        event: CprWebhookEvent,
        strategyTag: String = "CPR_MOM_V6",
        secretPlaceholder: String = "{{WEBHOOK_SECRET}}",
        timestampMs: Long = item.evaluatedAtMillis
    ): String {
        val dir = item.activeDirection ?: if (item.spotPrice >= item.cpr.pivot) CprSignalDirection.LONG else CprSignalDirection.SHORT
        val ts = IST_TS_FMT.format(Instant.ofEpochMilli(timestampMs))
        val tfLabel = item.timeframe.label.replace("m", "").replace("H", "60").replace("D", "D")
        fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
        return """
            {
              "secret": "$secretPlaceholder",
              "strategy": "$strategyTag",
              "ticker": "${item.symbol}",
              "exchange": "${item.segment.name}",
              "timeframe": "$tfLabel",
              "event": "${event.eventName}",
              "option_type": "${dir.optionType}",
              "action": "${event.defaultAction}",
              "qty_pct": ${event.defaultQtyPct},
              "spot_price": ${fmt(item.spotPrice)},
              "entry": ${fmt(item.entryPrice)},
              "sl": ${fmt(item.activeSl)},
              "tp1": ${fmt(item.tp1)},
              "tp2": ${fmt(item.tp2)},
              "tp3": ${fmt(item.tp3)},
              "timestamp": "$ts"
            }
        """.trimIndent()
    }

    fun sortItems(items: List<CprScanItem>): List<CprScanItem> =
        items.sortedWith(
            compareByDescending<CprScanItem> { it.freshTrigger }
                .thenByDescending { it.activeDirection != null }
                .thenByDescending { it.cpr.isNarrow }
                .thenBy { it.cpr.cprWidthPct }
                .thenBy { it.symbol }
        )

    private fun emaSeries(values: List<Double>, period: Int): List<Double?> {
        val out = MutableList<Double?>(values.size) { null }
        if (values.size < period || period <= 0) return out
        val k = 2.0 / (period + 1.0)
        var ema = values.take(period).average()
        out[period - 1] = ema
        for (i in period until values.size) {
            ema = values[i] * k + ema * (1.0 - k)
            out[i] = ema
        }
        return out
    }

    private fun rsiSeries(values: List<Double>, period: Int): List<Double?> {
        val out = MutableList<Double?>(values.size) { null }
        if (values.size <= period || period <= 0) return out
        var gainSum = 0.0
        var lossSum = 0.0
        for (i in 1..period) {
            val ch = values[i] - values[i - 1]
            if (ch >= 0) gainSum += ch else lossSum -= ch
        }
        var avgGain = gainSum / period
        var avgLoss = lossSum / period
        out[period] = if (avgLoss <= 1e-12) 100.0 else 100.0 - (100.0 / (1.0 + avgGain / avgLoss))
        for (i in (period + 1) until values.size) {
            val ch = values[i] - values[i - 1]
            val gain = if (ch > 0) ch else 0.0
            val loss = if (ch < 0) -ch else 0.0
            avgGain = (avgGain * (period - 1) + gain) / period
            avgLoss = (avgLoss * (period - 1) + loss) / period
            out[i] = if (avgLoss <= 1e-12) 100.0 else 100.0 - (100.0 / (1.0 + avgGain / avgLoss))
        }
        return out
    }

    private fun atrSeries(candles: List<Candle>, period: Int): List<Double?> {
        val out = MutableList<Double?>(candles.size) { null }
        if (candles.size <= period || period <= 0) return out
        val tr = DoubleArray(candles.size)
        tr[0] = candles[0].high - candles[0].low
        for (i in 1 until candles.size) {
            val c = candles[i]
            val pc = candles[i - 1].close
            tr[i] = max(c.high - c.low, max(abs(c.high - pc), abs(c.low - pc)))
        }
        var atr = (1..period).sumOf { tr[it] } / period
        out[period] = atr
        for (i in (period + 1) until candles.size) {
            atr = (atr * (period - 1) + tr[i]) / period
            out[i] = atr
        }
        return out
    }

    private fun sessionVwapSeries(candles: List<Candle>, dates: List<LocalDate>): List<Double> {
        val out = ArrayList<Double>(candles.size)
        var cumPv = 0.0
        var cumVol = 0.0
        var curDate: LocalDate? = null
        for (i in candles.indices) {
            val c = candles[i]
            val d = dates[i]
            if (d != curDate) {
                cumPv = 0.0
                cumVol = 0.0
                curDate = d
            }
            val typical = (c.high + c.low + c.close) / 3.0
            val vol = if (c.volume > 0.0) c.volume else 1.0
            cumPv += typical * vol
            cumVol += vol
            out.add(if (cumVol > 0.0) cumPv / cumVol else c.close)
        }
        return out
    }
}
