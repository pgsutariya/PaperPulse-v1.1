package com.example.domain.chart

import com.example.domain.analysis.AdvancedIndicators
import com.example.domain.analysis.SessionCalendar
import com.example.domain.engine.MarketClock
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.TechnicalIndicators
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 3-Color state of the Trader Vipul Trendikaterr 11 EMA:
 * - [BULLISH_BLUE]: Close > EMA11 and EMA11 is rising (bullish momentum)
 * - [RECOVERY_GREEN]: Transition / pullback / early recovery state
 * - [BEARISH_RED]: Close <= EMA11 and EMA11 is falling or flat (bearish momentum)
 */
enum class TrendEmaState(val label: String, val colorHex: String) {
    BULLISH_BLUE("BLUE (Bullish)", "#2962FF"),
    RECOVERY_GREEN("GREEN (Recovery)", "#00E676"),
    BEARISH_RED("RED (Bearish)", "#FF1744")
}

enum class TtcChartRole(val label: String) {
    CE_BULLISH("CE_BULLISH"),
    PE_BEARISH("PE_BEARISH"),
    SPOT_EQUITY("SPOT / FUT")
}

enum class SpotAlignmentStatus(val label: String) {
    ALIGNED("ALIGNED"),
    BLOCKED("BLOCKED"),
    UNAVAILABLE("NO SPOT FEED"),
    NOT_APPLICABLE("SPOT MODE")
}

enum class TtcMarkerKind(val label: String) {
    BUY("BUY"),
    SELL("SELL"),
    EXIT_TP("TP"),
    EXIT_SL("SL"),
    EXIT_TRAIL("TRAIL"),
    EXIT_EOD("EOD")
}

data class TtcChartMarker(
    val index: Int,
    val price: Double,
    val kind: TtcMarkerKind,
    val pnlPoints: Double? = null
)

data class TtcSimulatedTrade(
    val entryIndex: Int,
    val exitIndex: Int,
    val direction: SignalDirection,
    val entryPrice: Double,
    val exitPrice: Double,
    val qty: Int,
    val netPoints: Double,
    val netPnlInr: Double,
    val exitReason: TtcMarkerKind
)

data class TrendikaterrConfig(
    val emaLength: Int = 11,
    val rrRatio: Double = 2.0,
    val adxLength: Int = 14,
    val adxThresholdSpot: Double = 20.0,
    val adxThresholdOption: Double = 22.0,
    val volMaLength: Int = 20,
    val volSpikeMultiplier: Double = 1.5,
    val swingHighLookback: Int = 10,
    val useSpotConfirmation: Boolean = true,
    val use11EmaTrailingSl: Boolean = true,
    val riskPercentPerTrade: Double = 2.0,
    val maxDailyLossInr: Double = 3_000.0,
    val maxDailySignals: Int = 4,
    val roundTripCostInr: Double = 100.0,
    val initialEquityInr: Double = 100_000.0
)

/**
 * Live Status & Backtest Performance HUD snapshot rendered on-chart when Trendikaterr + TTC is enabled.
 */
data class TrendikaterrBacktestHud(
    val chartRole: TtcChartRole,
    val resolvedSpotSymbol: String?,
    val spotStatus: SpotAlignmentStatus,
    val currentEmaState: TrendEmaState?,
    val currentEma11: Double?,
    val currentAdx: Double?,
    val currentVwap: Double?,
    val volSpikeActive: Boolean,
    val activeBreakoutLevel: Double?,
    val suggestedLots: Int,
    val suggestedQty: Int,
    val lotSize: Int,
    val totalTrades: Int,
    val wins: Int,
    val losses: Int,
    val winRatePercent: Double,
    val netPoints: Double,
    val netPnlInr: Double,
    val maxDrawdownInr: Double,
    val activeDirection: SignalDirection?,
    val activeEntry: Double?,
    val activeSl: Double?,
    val activeTp: Double?,
    val trailActive: Boolean
)

data class TrendikaterrTtcResult(
    val ema11: List<Double?>,
    val emaStates: List<TrendEmaState?>,
    val breakoutLevelSeries: List<Double?>,
    val activeSlSeries: List<Double?>,
    val activeTpSeries: List<Double?>,
    val markers: List<TtcChartMarker>,
    val trades: List<TtcSimulatedTrade>,
    val hud: TrendikaterrBacktestHud
)

/**
 * Pure-Kotlin implementation of Trader Vipul's **Trendikaterr (3-Color 11 EMA)** +
 * **Trend Trading Calculator (TTC)** strategy & on-chart backtest HUD.
 *
 * Supports both:
 * - **Option Premium Mode** (`CE_BULLISH` / `PE_BEARISH`, Long-Only): 09:15–09:30 IST ORB High +
 *   10-bar Swing High breakout, Option VWAP, ADX >= 22, Volume Spike >= 1.5x 20-SMA,
 *   Spot-Index 11 EMA trend alignment, 11 EMA Trailing SL after 1:1 RR, risk-based lot sizing,
 *   and 15:20 IST square-off.
 * - **Spot / Equity / Index / Futures Mode** (Long & Short): Daily Fibonacci Pivots (P, R1, S1),
 *   Intraday VWAP, ADX >= 20, and 11 EMA Trailing SL after 1:1 RR.
 */
object TrendikaterrTtcEngine {

    private val IST_ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

    fun detectChartRole(symbol: String, instrumentType: InstrumentType?): TtcChartRole {
        val up = symbol.trim().uppercase()
        val optionSuffixMatch = Regex("\\d+(CE|PE)$").find(up)
        val isOption = instrumentType == InstrumentType.OPTIONS || optionSuffixMatch != null
        if (!isOption) return TtcChartRole.SPOT_EQUITY
        return if (up.endsWith("PE")) TtcChartRole.PE_BEARISH else TtcChartRole.CE_BULLISH
    }

    fun resolveSpotSymbol(symbol: String): String? {
        val up = symbol.uppercase()
        return when {
            up.contains("BANKNIFTY") -> "BANKNIFTY"
            up.contains("FINNIFTY") -> "FINNIFTY"
            up.contains("MIDCPNIFTY") -> "MIDCPNIFTY"
            up.contains("SENSEX") -> "SENSEX"
            up.contains("NIFTY") -> "NIFTY"
            else -> null
        }
    }

    fun defaultLotSizeFor(symbol: String, instrumentLotSize: Int?): Int {
        if (instrumentLotSize != null && instrumentLotSize > 1) return instrumentLotSize
        val up = symbol.uppercase()
        return when {
            up.contains("BANKNIFTY") -> 30
            up.contains("SENSEX") -> 20
            up.contains("NIFTY") -> 75
            else -> (instrumentLotSize ?: 1).coerceAtLeast(1)
        }
    }

    fun classifyEmaState(close: Double, ema: Double, prevEma: Double): TrendEmaState = when {
        close > ema && ema > prevEma -> TrendEmaState.BULLISH_BLUE
        close <= ema && ema <= prevEma -> TrendEmaState.BEARISH_RED
        else -> TrendEmaState.RECOVERY_GREEN
    }

    fun evaluate(
        symbol: String,
        candles: List<Candle>,
        segment: MarketSegment? = MarketSegment.NSE,
        instrumentType: InstrumentType? = null,
        instrumentLotSize: Int? = null,
        spotCandles: List<Candle>? = null,
        accountEquityInr: Double? = null,
        config: TrendikaterrConfig = TrendikaterrConfig()
    ): TrendikaterrTtcResult {
        val role = detectChartRole(symbol, instrumentType)
        val isOptionMode = role != TtcChartRole.SPOT_EQUITY
        val spotSym = if (isOptionMode) resolveSpotSymbol(symbol) else null
        val lotSize = defaultLotSizeFor(symbol, instrumentLotSize)
        val startEquity = (accountEquityInr?.takeIf { it.isFinite() && it >= 10_000.0 })
            ?: config.initialEquityInr

        if (candles.size < 15) {
            return TrendikaterrTtcResult(
                ema11 = List(candles.size) { null },
                emaStates = List(candles.size) { null },
                breakoutLevelSeries = List(candles.size) { null },
                activeSlSeries = List(candles.size) { null },
                activeTpSeries = List(candles.size) { null },
                markers = emptyList(),
                trades = emptyList(),
                hud = TrendikaterrBacktestHud(
                    chartRole = role,
                    resolvedSpotSymbol = spotSym,
                    spotStatus = if (isOptionMode) SpotAlignmentStatus.UNAVAILABLE else SpotAlignmentStatus.NOT_APPLICABLE,
                    currentEmaState = null,
                    currentEma11 = null,
                    currentAdx = null,
                    currentVwap = null,
                    volSpikeActive = false,
                    activeBreakoutLevel = null,
                    suggestedLots = 1,
                    suggestedQty = lotSize,
                    lotSize = lotSize,
                    totalTrades = 0,
                    wins = 0,
                    losses = 0,
                    winRatePercent = 0.0,
                    netPoints = 0.0,
                    netPnlInr = 0.0,
                    maxDrawdownInr = 0.0,
                    activeDirection = null,
                    activeEntry = null,
                    activeSl = null,
                    activeTp = null,
                    trailActive = false
                )
            )
        }

        val n = candles.size
        val closes = candles.map { it.close }
        val volumes = candles.map { it.volume.coerceAtLeast(0.0) }
        val ema11 = TechnicalIndicators.ema(closes, config.emaLength)
        val vwapPoints = AdvancedIndicators.vwapWithBands(candles, segment, resetEachSession = true)
        val adxSeries = computeAdx(candles, config.adxLength)
        val volMa20 = TechnicalIndicators.sma(volumes, config.volMaLength)

        val emaStates = MutableList<TrendEmaState?>(n) { null }
        for (i in 1 until n) {
            val cur = ema11[i] ?: continue
            val prev = ema11[i - 1] ?: continue
            emaStates[i] = classifyEmaState(candles[i].close, cur, prev)
        }

        // Spot-Index 11 EMA alignment lookup by nearest timestamp
        val spotTrendAlignedSeries = buildSpotAlignmentSeries(
            candles = candles,
            role = role,
            spotCandles = spotCandles,
            emaLength = config.emaLength
        )
        val hasSpotSeries = spotCandles != null && spotCandles.size >= config.emaLength + 2

        // Precompute daily Fibonacci pivot levels per session day (for Spot/Equity/Futures mode)
        val dayPivots = buildSessionDailyFibPivots(candles, segment)

        // Precompute 09:15-09:30 IST ORB High & 10-bar Swing High per bar (for Option Premium mode)
        val breakoutLevels = MutableList<Double?>(n) { null }
        var curDayKey = Long.MIN_VALUE
        var orbHigh = Double.NaN
        for (i in 0 until n) {
            val c = candles[i]
            val dk = SessionCalendar.sessionDayKey(c.timestamp.toEpochMilli(), segment)
            if (dk != curDayKey) {
                curDayKey = dk
                orbHigh = Double.NaN
            }
            val zdt = c.timestamp.atZone(IST_ZONE)
            val minuteOfDay = zdt.hour * 60 + zdt.minute
            if (minuteOfDay in (9 * 60 + 15)..(9 * 60 + 30)) {
                orbHigh = if (orbHigh.isNaN()) c.high else max(orbHigh, c.high)
            }
            if (isOptionMode) {
                if (i >= config.swingHighLookback) {
                    var swingHi = Double.NEGATIVE_INFINITY
                    for (k in (i - config.swingHighLookback) until i) {
                        swingHi = max(swingHi, candles[k].high)
                    }
                    breakoutLevels[i] = if (!orbHigh.isNaN()) max(orbHigh, swingHi) else swingHi
                }
            } else {
                val pv = dayPivots[dk]
                if (pv != null) {
                    breakoutLevels[i] = when (emaStates[i]) {
                        TrendEmaState.BEARISH_RED -> if (c.close < pv.pivot) pv.s1 else pv.pivot
                        else -> if (c.close > pv.pivot) pv.r1 else pv.pivot
                    }
                }
            }
        }

        // Bar-by-bar backtest & live position simulation
        val activeSlSeries = MutableList<Double?>(n) { null }
        val activeTpSeries = MutableList<Double?>(n) { null }
        val markers = mutableListOf<TtcChartMarker>()
        val trades = mutableListOf<TtcSimulatedTrade>()

        var posDir: SignalDirection? = null
        var posEntry = 0.0
        var posEntryIdx = -1
        var posInitialRisk = 0.0
        var posActiveSl = 0.0
        var posTp = 0.0
        var posQty = lotSize
        var trailActive = false

        var equity = startEquity
        var peakEquity = startEquity
        var maxDrawdownInr = 0.0
        var netPoints = 0.0
        var netPnlInr = 0.0
        var wins = 0
        var losses = 0

        var simDayKey = Long.MIN_VALUE
        var dailySignals = 0
        var dailyPnlInr = 0.0

        val isIndianMarket = segment == null || segment == MarketSegment.NSE || segment == MarketSegment.BSE

        for (i in 1 until n) {
            val c = candles[i]
            val prevC = candles[i - 1]
            val dk = SessionCalendar.sessionDayKey(c.timestamp.toEpochMilli(), segment)
            if (dk != simDayKey) {
                simDayKey = dk
                dailySignals = 0
                dailyPnlInr = 0.0
            }

            val zdt = c.timestamp.atZone(IST_ZONE)
            val minuteOfDay = zdt.hour * 60 + zdt.minute
            val isEodSquareOff = isIndianMarket && minuteOfDay >= (15 * 60 + 20)
            val inEntryWindow = !isIndianMarket || (minuteOfDay in (9 * 60 + 25)..(14 * 60 + 45))

            val curEma = ema11[i]
            val curState = emaStates[i]
            val curVwap = vwapPoints.getOrNull(i)?.vwap
            val curAdx = adxSeries.getOrNull(i)
            val curVolMa = volMa20.getOrNull(i)
            val volSpike = curVolMa != null && curVolMa > 0.0 && c.volume >= curVolMa * config.volSpikeMultiplier

            // 1. Manage open position (trailing SL update + SL/TP/EOD exit check)
            if (posDir != null && curEma != null) {
                val isLong = posDir == SignalDirection.LONG
                if (config.use11EmaTrailingSl && posInitialRisk > 0.0) {
                    if (isLong) {
                        if (c.high >= posEntry + posInitialRisk) {
                            trailActive = true
                        }
                        if (trailActive) {
                            posActiveSl = max(posActiveSl, max(posEntry, curEma))
                        }
                    } else {
                        if (c.low <= posEntry - posInitialRisk) {
                            trailActive = true
                        }
                        if (trailActive) {
                            posActiveSl = min(posActiveSl, min(posEntry, curEma))
                        }
                    }
                }

                activeSlSeries[i] = posActiveSl
                activeTpSeries[i] = posTp

                val hitSl = if (isLong) c.low <= posActiveSl else c.high >= posActiveSl
                val hitTp = if (isLong) c.high >= posTp else c.low <= posTp

                if (hitSl || hitTp || isEodSquareOff) {
                    val (exitPx, exitKind) = when {
                        hitSl -> posActiveSl to (if (trailActive) TtcMarkerKind.EXIT_TRAIL else TtcMarkerKind.EXIT_SL)
                        hitTp -> posTp to TtcMarkerKind.EXIT_TP
                        else -> c.close to TtcMarkerKind.EXIT_EOD
                    }
                    val rawPts = if (isLong) exitPx - posEntry else posEntry - exitPx
                    val tradeCost = if (segment?.isUsdDenominated == true) 0.0 else config.roundTripCostInr
                    val pnlInr = rawPts * posQty - tradeCost
                    netPoints += rawPts
                    netPnlInr += pnlInr
                    dailyPnlInr += pnlInr
                    equity += pnlInr
                    if (equity > peakEquity) peakEquity = equity
                    maxDrawdownInr = max(maxDrawdownInr, peakEquity - equity)
                    if (pnlInr >= 0.0) wins++ else losses++

                    trades += TtcSimulatedTrade(
                        entryIndex = posEntryIdx,
                        exitIndex = i,
                        direction = posDir,
                        entryPrice = posEntry,
                        exitPrice = exitPx,
                        qty = posQty,
                        netPoints = rawPts,
                        netPnlInr = pnlInr,
                        exitReason = exitKind
                    )
                    markers += TtcChartMarker(
                        index = i,
                        price = exitPx,
                        kind = exitKind,
                        pnlPoints = rawPts
                    )
                    posDir = null
                    trailActive = false
                    continue
                }
            }

            // 2. Entry evaluation when flat
            if (posDir != null || curEma == null || curState == null || curVwap == null || !inEntryWindow) {
                continue
            }
            if (dailySignals >= config.maxDailySignals || dailyPnlInr <= -config.maxDailyLossInr) {
                continue
            }

            if (isOptionMode) {
                val brk = breakoutLevels[i] ?: continue
                val prevBrk = breakoutLevels[i - 1] ?: brk
                val adxOk = curAdx == null || curAdx >= config.adxThresholdOption
                val spotOk = !config.useSpotConfirmation || !hasSpotSeries || (spotTrendAlignedSeries[i] == true)
                val crossedUp = prevC.close <= prevBrk && c.close > brk
                if (curState == TrendEmaState.BULLISH_BLUE &&
                    c.close > curVwap &&
                    adxOk &&
                    volSpike &&
                    spotOk &&
                    crossedUp
                ) {
                    val swingLow2 = min(c.low, prevC.low)
                    val initSl = min(curEma, swingLow2)
                    val riskPts = max(c.close - initSl, max(1.5, c.close * 0.008))
                    val finalSl = c.close - riskPts
                    val lots = computeLots(equity, config.riskPercentPerTrade, riskPts, lotSize)
                    posDir = SignalDirection.LONG
                    posEntry = c.close
                    posEntryIdx = i
                    posInitialRisk = riskPts
                    posActiveSl = finalSl
                    posTp = c.close + riskPts * config.rrRatio
                    posQty = lots * lotSize
                    trailActive = false
                    dailySignals++
                    activeSlSeries[i] = posActiveSl
                    activeTpSeries[i] = posTp
                    markers += TtcChartMarker(index = i, price = c.close, kind = TtcMarkerKind.BUY)
                }
            } else {
                val pv = dayPivots[dk] ?: continue
                val adxOk = curAdx == null || curAdx >= config.adxThresholdSpot
                val crossUpP = prevC.close <= pv.pivot && c.close > pv.pivot
                val crossUpR1 = prevC.close <= pv.r1 && c.close > pv.r1
                val crossDownP = prevC.close >= pv.pivot && c.close < pv.pivot
                val crossDownS1 = prevC.close >= pv.s1 && c.close < pv.s1

                if (curState == TrendEmaState.BULLISH_BLUE && c.close > curVwap && adxOk && (crossUpP || crossUpR1)) {
                    val rawSl = min(curEma, min(c.low, prevC.low))
                    val riskPts = max(c.close - rawSl, c.close * 0.003)
                    val lots = computeLots(equity, config.riskPercentPerTrade, riskPts, lotSize)
                    posDir = SignalDirection.LONG
                    posEntry = c.close
                    posEntryIdx = i
                    posInitialRisk = riskPts
                    posActiveSl = c.close - riskPts
                    posTp = c.close + riskPts * config.rrRatio
                    posQty = lots * lotSize
                    trailActive = false
                    dailySignals++
                    activeSlSeries[i] = posActiveSl
                    activeTpSeries[i] = posTp
                    markers += TtcChartMarker(index = i, price = c.close, kind = TtcMarkerKind.BUY)
                } else if (curState == TrendEmaState.BEARISH_RED && c.close < curVwap && adxOk && (crossDownP || crossDownS1)) {
                    val rawSl = max(curEma, max(c.high, prevC.high))
                    val riskPts = max(rawSl - c.close, c.close * 0.003)
                    val lots = computeLots(equity, config.riskPercentPerTrade, riskPts, lotSize)
                    posDir = SignalDirection.SHORT
                    posEntry = c.close
                    posEntryIdx = i
                    posInitialRisk = riskPts
                    posActiveSl = c.close + riskPts
                    posTp = c.close - riskPts * config.rrRatio
                    posQty = lots * lotSize
                    trailActive = false
                    dailySignals++
                    activeSlSeries[i] = posActiveSl
                    activeTpSeries[i] = posTp
                    markers += TtcChartMarker(index = i, price = c.close, kind = TtcMarkerKind.SELL)
                }
            }
        }

        // Compute current-bar HUD readouts
        val lastIdx = n - 1
        val lastCandle = candles[lastIdx]
        val lastEma = ema11[lastIdx]
        val lastVolMa = volMa20[lastIdx]
        val lastVolSpike = lastVolMa != null && lastVolMa > 0.0 && lastCandle.volume >= lastVolMa * config.volSpikeMultiplier
        val estSlDist = if (lastEma != null) {
            max(abs(lastCandle.close - min(lastEma, lastCandle.low)), max(1.5, lastCandle.close * 0.008))
        } else {
            max(1.5, lastCandle.close * 0.01)
        }
        val nextLots = computeLots(equity, config.riskPercentPerTrade, estSlDist, lotSize)
        val spotStatus = when {
            !isOptionMode -> SpotAlignmentStatus.NOT_APPLICABLE
            !hasSpotSeries -> SpotAlignmentStatus.UNAVAILABLE
            spotTrendAlignedSeries[lastIdx] == true -> SpotAlignmentStatus.ALIGNED
            else -> SpotAlignmentStatus.BLOCKED
        }
        val totalTrades = trades.size
        val winRate = if (totalTrades > 0) (wins.toDouble() / totalTrades.toDouble()) * 100.0 else 0.0

        val hud = TrendikaterrBacktestHud(
            chartRole = role,
            resolvedSpotSymbol = spotSym,
            spotStatus = spotStatus,
            currentEmaState = emaStates[lastIdx],
            currentEma11 = lastEma,
            currentAdx = adxSeries[lastIdx],
            currentVwap = vwapPoints.getOrNull(lastIdx)?.vwap,
            volSpikeActive = lastVolSpike,
            activeBreakoutLevel = breakoutLevels[lastIdx],
            suggestedLots = nextLots,
            suggestedQty = nextLots * lotSize,
            lotSize = lotSize,
            totalTrades = totalTrades,
            wins = wins,
            losses = losses,
            winRatePercent = winRate,
            netPoints = netPoints,
            netPnlInr = netPnlInr,
            maxDrawdownInr = maxDrawdownInr,
            activeDirection = posDir,
            activeEntry = if (posDir != null) posEntry else null,
            activeSl = if (posDir != null) posActiveSl else null,
            activeTp = if (posDir != null) posTp else null,
            trailActive = posDir != null && trailActive
        )

        return TrendikaterrTtcResult(
            ema11 = ema11,
            emaStates = emaStates,
            breakoutLevelSeries = breakoutLevels,
            activeSlSeries = activeSlSeries,
            activeTpSeries = activeTpSeries,
            markers = markers,
            trades = trades,
            hud = hud
        )
    }

    internal fun computeLots(equity: Double, riskPct: Double, slPoints: Double, lotSize: Int): Int {
        if (!equity.isFinite() || equity <= 0.0 || !slPoints.isFinite() || slPoints <= 0.0) return 1
        val riskAmount = equity * (riskPct.coerceIn(0.25, 10.0) / 100.0)
        val riskPerLot = slPoints * lotSize.coerceAtLeast(1)
        if (riskPerLot <= 1e-6) return 1
        return max(1, floor(riskAmount / riskPerLot).toInt())
    }

    private fun buildSpotAlignmentSeries(
        candles: List<Candle>,
        role: TtcChartRole,
        spotCandles: List<Candle>?,
        emaLength: Int
    ): List<Boolean?> {
        if (role == TtcChartRole.SPOT_EQUITY || spotCandles == null || spotCandles.size < emaLength + 2) {
            return List(candles.size) { null }
        }
        val spotEma = TechnicalIndicators.ema(spotCandles.map { it.close }, emaLength)
        val out = MutableList<Boolean?>(candles.size) { null }
        var sPtr = 0
        for (i in candles.indices) {
            val ts = candles[i].timestamp.epochSecond
            while (sPtr + 1 < spotCandles.size && spotCandles[sPtr + 1].timestamp.epochSecond <= ts) {
                sPtr++
            }
            val sEma = spotEma.getOrNull(sPtr)
            val sPrevEma = spotEma.getOrNull(sPtr - 1)
            if (sEma != null && sPrevEma != null) {
                val spotClose = spotCandles[sPtr].close
                out[i] = when (role) {
                    TtcChartRole.CE_BULLISH -> spotClose > sEma && sEma > sPrevEma
                    TtcChartRole.PE_BEARISH -> spotClose < sEma && sEma < sPrevEma
                    TtcChartRole.SPOT_EQUITY -> true
                }
            }
        }
        return out
    }

    private data class DailyFibPivot(val pivot: Double, val r1: Double, val r2: Double, val s1: Double, val s2: Double)

    private fun buildSessionDailyFibPivots(
        candles: List<Candle>,
        segment: MarketSegment?
    ): Map<Long, DailyFibPivot> {
        val grouped = LinkedHashMap<Long, MutableList<Candle>>()
        for (c in candles) {
            val dk = SessionCalendar.sessionDayKey(c.timestamp.toEpochMilli(), segment)
            grouped.getOrPut(dk) { mutableListOf() }.add(c)
        }
        val keys = grouped.keys.toList()
        val out = HashMap<Long, DailyFibPivot>()
        for (idx in keys.indices) {
            val refBars = if (idx > 0) grouped.getValue(keys[idx - 1]) else {
                val cur = grouped.getValue(keys[idx])
                if (cur.size >= 8) cur.subList(0, cur.size / 3) else continue
            }
            val h = refBars.maxOf { it.high }
            val l = refBars.minOf { it.low }
            val c = refBars.last().close
            val r = (h - l).coerceAtLeast(0.0)
            val p = (h + l + c) / 3.0
            out[keys[idx]] = DailyFibPivot(
                pivot = p,
                r1 = p + 0.382 * r,
                r2 = p + 0.618 * r,
                s1 = p - 0.382 * r,
                s2 = p - 0.618 * r
            )
        }
        return out
    }

    /** Wilder ADX(length) matching Pine Script `ta.dmi(len, len)`. */
    internal fun computeAdx(candles: List<Candle>, period: Int = 14): List<Double?> {
        val n = candles.size
        if (n < period * 2 + 1 || period <= 1) return List(n) { null }
        val tr = DoubleArray(n)
        val plusDm = DoubleArray(n)
        val minusDm = DoubleArray(n)
        for (i in 1 until n) {
            val c = candles[i]
            val p = candles[i - 1]
            tr[i] = max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close)))
            val upMove = c.high - p.high
            val downMove = p.low - c.low
            plusDm[i] = if (upMove > downMove && upMove > 0.0) upMove else 0.0
            minusDm[i] = if (downMove > upMove && downMove > 0.0) downMove else 0.0
        }
        var smTr = 0.0
        var smPlus = 0.0
        var smMinus = 0.0
        for (i in 1..period) {
            smTr += tr[i]
            smPlus += plusDm[i]
            smMinus += minusDm[i]
        }
        val dx = DoubleArray(n) { Double.NaN }
        fun calcDx(sTr: Double, sP: Double, sM: Double): Double {
            if (sTr <= 1e-9) return 0.0
            val pDi = 100.0 * sP / sTr
            val mDi = 100.0 * sM / sTr
            val sum = pDi + mDi
            return if (sum <= 1e-9) 0.0 else 100.0 * abs(pDi - mDi) / sum
        }
        dx[period] = calcDx(smTr, smPlus, smMinus)
        for (i in (period + 1) until n) {
            smTr = smTr - smTr / period + tr[i]
            smPlus = smPlus - smPlus / period + plusDm[i]
            smMinus = smMinus - smMinus / period + minusDm[i]
            dx[i] = calcDx(smTr, smPlus, smMinus)
        }
        val adx = MutableList<Double?>(n) { null }
        var sumDx = 0.0
        for (i in period until (period * 2)) {
            sumDx += if (dx[i].isFinite()) dx[i] else 0.0
        }
        var prevAdx = sumDx / period
        adx[period * 2 - 1] = prevAdx
        for (i in (period * 2) until n) {
            val d = if (dx[i].isFinite()) dx[i] else prevAdx
            prevAdx = ((prevAdx * (period - 1)) + d) / period
            adx[i] = prevAdx
        }
        return adx
    }
}
