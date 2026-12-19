package com.example.domain.chart

import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OrderSide
import com.example.domain.pattern.BlockDetector
import com.example.domain.pattern.CzcDetector
import com.example.domain.pattern.KLStrategyDetector
import com.example.domain.pattern.PatternDetectionContext
import com.example.domain.pattern.PatternDetector
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternZone
import com.example.domain.signal.Candle
import com.example.domain.signal.SignalContext
import com.example.domain.signal.SignalEngine
import com.example.domain.signal.Timeframe
import com.example.domain.signal.TradeSignal
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class ReplaySpeed(val label: String, val delayMs: Long) {
    SLOW("0.5x", 1_200L),
    NORMAL("1x", 650L),
    FAST("2x", 280L)
}

data class VirtualReplayPosition(
    val side: OrderSide,
    val entryPrice: Double,
    val stopLoss: Double? = null,
    val targetPrice: Double? = null,
    val entryBarIndex: Int = 0,
    val quantity: Int = 1
)

data class VirtualReplayClosedTrade(
    val side: OrderSide,
    val entryPrice: Double,
    val exitPrice: Double,
    val exitReason: String,
    val pnlAmount: Double
)

data class VirtualReplayTradeState(
    val openPosition: VirtualReplayPosition? = null,
    val closedTrades: List<VirtualReplayClosedTrade> = emptyList(),
    val totalRealizedPnl: Double = 0.0,
    val unrealizedPnl: Double = 0.0
)

/**
 * Immutable UI/domain state for **Bar Replay** mode in Instrument Detail & Chart.
 *
 * Strictly advisory: replayed bars and [virtualTrade] are NEVER fed to `ExecutionEngine` and
 * NEVER mutate live positions, orders, Room stores, or account margin.
 */
data class BarReplayState(
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    val allCandles: List<Candle> = emptyList(),
    val currentIndex: Int = 0,
    val speedMs: Long = DEFAULT_SPEED_MS,
    val selectedDateMillis: Long? = null,
    val dataSourceLabel: String = "",
    val advisorySignals: List<TradeSignal> = emptyList(),
    val advisoryPatterns: List<PatternSignal> = emptyList(),
    val advisoryZones: List<PatternZone> = emptyList(),
    val virtualTrade: VirtualReplayTradeState = VirtualReplayTradeState()
) {
    /** Candles visible up to and including [currentIndex]. */
    val replayedCandles: List<Candle>
        get() = if (!isActive || allCandles.isEmpty()) emptyList()
        else allCandles.subList(0, (currentIndex + 1).coerceIn(1, allCandles.size))

    val currentCandle: Candle?
        get() = if (allCandles.isEmpty()) null else allCandles[currentIndex.coerceIn(0, allCandles.lastIndex)]

    val canStepForward: Boolean
        get() = isActive && currentIndex < allCandles.lastIndex

    val canStepBackward: Boolean
        get() = isActive && currentIndex > 0

    val totalBars: Int get() = allCandles.size

    companion object {
        const val DEFAULT_SPEED_MS: Long = 800L
        const val FAST_SPEED_MS: Long = 350L
        const val SLOW_SPEED_MS: Long = 1_500L
    }
}

/**
 * Result of running advisory-only `SignalEngine` and `PatternDetector`s on a replayed candle window.
 */
data class BarReplayAdvisoryOutcome(
    val signals: List<TradeSignal>,
    val patternSignals: List<PatternSignal>,
    val patternZones: List<PatternZone>
)

/**
 * Pure-Kotlin Bar Replay stepper and advisory-only signal evaluator.
 *
 * Guarantees that replayed bars are isolated from `ExecutionEngine` and live paper-trading state.
 */
object BarReplayEngine {

    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")

    private val defaultPatternDetectors: List<PatternDetector> = listOf(
        KLStrategyDetector(),
        CzcDetector(),
        BlockDetector()
    )

    /**
     * Resolves the starting replay bar index corresponding to [selectedDateMillis] (end of the
     * selected calendar date in IST), ensuring at least [minVisibleBars] bars are shown when possible.
     */
    fun indexForDate(
        candles: List<Candle>,
        selectedDateMillis: Long,
        minVisibleBars: Int = 20
    ): Int {
        if (candles.isEmpty()) return 0
        val selectedDate: LocalDate = Instant.ofEpochMilli(selectedDateMillis).atZone(IST).toLocalDate()
        val endOfDayMillis = selectedDate.plusDays(1).atStartOfDay(IST).toInstant().toEpochMilli() - 1L
        val lastMatching = candles.indexOfLast { it.timestamp.toEpochMilli() <= endOfDayMillis }
        val minIdx = (minVisibleBars - 1).coerceAtMost(candles.lastIndex)
        return when {
            lastMatching < 0 -> minIdx
            lastMatching < minIdx -> minIdx
            else -> lastMatching.coerceAtMost(candles.lastIndex)
        }
    }

    /**
     * Creates an active [BarReplayState] positioned at [selectedDateMillis] (or the midpoint of
     * [candles] when [selectedDateMillis] is `null`).
     */
    fun start(
        candles: List<Candle>,
        selectedDateMillis: Long? = null,
        dataSourceLabel: String = "Historical cache"
    ): BarReplayState {
        if (candles.isEmpty()) return BarReplayState(isActive = false)
        val sorted = candles.sortedBy { it.timestamp.toEpochMilli() }
        val startIdx = if (selectedDateMillis != null) {
            indexForDate(sorted, selectedDateMillis)
        } else {
            (sorted.size / 2).coerceIn(0, sorted.lastIndex)
        }
        return BarReplayState(
            isActive = true,
            isPlaying = false,
            allCandles = sorted,
            currentIndex = startIdx,
            selectedDateMillis = selectedDateMillis ?: sorted[startIdx].timestamp.toEpochMilli(),
            dataSourceLabel = dataSourceLabel
        )
    }

    /** Advances replay by exactly one candle, automatically pausing upon reaching the last bar. */
    fun stepForward(state: BarReplayState): BarReplayState {
        if (!state.isActive || state.allCandles.isEmpty()) return state
        val nextIndex = (state.currentIndex + 1).coerceAtMost(state.allCandles.lastIndex)
        val reachedEnd = nextIndex >= state.allCandles.lastIndex
        return state.copy(
            currentIndex = nextIndex,
            isPlaying = if (reachedEnd) false else state.isPlaying
        )
    }

    /** Steps replay back by one candle and pauses playback. */
    fun stepBackward(state: BarReplayState): BarReplayState {
        if (!state.isActive || state.allCandles.isEmpty()) return state
        val prevIndex = (state.currentIndex - 1).coerceAtLeast(0)
        val bar = state.allCandles[prevIndex]
        val openPos = state.virtualTrade.openPosition
        val updatedVirtual = if (openPos != null && prevIndex < openPos.entryBarIndex) {
            state.virtualTrade.copy(openPosition = null, unrealizedPnl = 0.0)
        } else if (openPos != null) {
            state.virtualTrade.copy(unrealizedPnl = computePnl(openPos, bar.close))
        } else {
            state.virtualTrade
        }
        return state.copy(
            currentIndex = prevIndex,
            isPlaying = false,
            virtualTrade = updatedVirtual
        )
    }

    /** Opens an in-memory virtual practice position on the current replay bar. */
    fun openVirtualTrade(
        state: BarReplayState,
        side: OrderSide,
        quantity: Int = 1,
        stopLoss: Double? = null,
        targetPrice: Double? = null
    ): BarReplayState {
        if (!state.isActive) return state
        val bar = state.currentCandle ?: return state
        val entry = bar.close
        if (!entry.isFinite() || entry <= 0.0) return state
        // Close any existing virtual trade first at current close before opening the new side.
        val settledState = if (state.virtualTrade.openPosition != null) {
            closeVirtualTrade(state, reason = "Reversed")
        } else {
            state
        }
        val pos = VirtualReplayPosition(
            side = side,
            entryPrice = entry,
            stopLoss = stopLoss?.takeIf { it.isFinite() && it > 0.0 },
            targetPrice = targetPrice?.takeIf { it.isFinite() && it > 0.0 },
            entryBarIndex = settledState.currentIndex,
            quantity = quantity.coerceAtLeast(1)
        )
        return settledState.copy(
            virtualTrade = settledState.virtualTrade.copy(
                openPosition = pos,
                unrealizedPnl = 0.0
            )
        )
    }

    /** Manually closes an active virtual replay position at current bar close (or [exitPrice]). */
    fun closeVirtualTrade(
        state: BarReplayState,
        exitPrice: Double? = null,
        reason: String = "Manual Exit"
    ): BarReplayState {
        val openPos = state.virtualTrade.openPosition ?: return state
        val bar = state.currentCandle ?: return state
        val resolvedExit = (exitPrice ?: bar.close).takeIf { it.isFinite() && it > 0.0 } ?: return state
        val pnl = computePnl(openPos, resolvedExit)
        val closed = VirtualReplayClosedTrade(
            side = openPos.side,
            entryPrice = openPos.entryPrice,
            exitPrice = resolvedExit,
            exitReason = reason,
            pnlAmount = pnl
        )
        return state.copy(
            virtualTrade = state.virtualTrade.copy(
                openPosition = null,
                closedTrades = state.virtualTrade.closedTrades + closed,
                totalRealizedPnl = state.virtualTrade.totalRealizedPnl + pnl,
                unrealizedPnl = 0.0
            )
        )
    }

    /** Advances replay by 1 bar and settles SL / Target hits or updates virtual unrealized P&L. */
    fun stepForwardWithVirtualTrade(state: BarReplayState): BarReplayState {
        if (!state.isActive || state.allCandles.isEmpty() || !state.canStepForward) {
            return stepForward(state)
        }
        val stepped = stepForward(state)
        val bar = stepped.currentCandle ?: return stepped
        val openPos = stepped.virtualTrade.openPosition ?: return stepped

        val isLong = openPos.side == OrderSide.BUY
        val sl = openPos.stopLoss
        val tp = openPos.targetPrice
        val slHit = sl != null && if (isLong) bar.low <= sl else bar.high >= sl
        val tpHit = tp != null && if (isLong) bar.high >= tp else bar.low <= tp

        return when {
            slHit -> closeVirtualTrade(stepped, exitPrice = sl, reason = "SL Hit")
            tpHit -> closeVirtualTrade(stepped, exitPrice = tp, reason = "Target Hit")
            else -> stepped.copy(
                virtualTrade = stepped.virtualTrade.copy(
                    unrealizedPnl = computePnl(openPos, bar.close)
                )
            )
        }
    }

    /** Resets all in-memory virtual practice trades while keeping replay active. */
    fun resetVirtualTrades(state: BarReplayState): BarReplayState =
        state.copy(virtualTrade = VirtualReplayTradeState())

    private fun computePnl(pos: VirtualReplayPosition, price: Double): Double {
        val diff = if (pos.side == OrderSide.BUY) price - pos.entryPrice else pos.entryPrice - price
        return diff * pos.quantity
    }

    /**
     * Runs [signalEngine] and the pattern detectors purely in-memory on [replayedCandles]
     * (advisory only — NEVER feeds ticks into `ExecutionEngine` or mutates live Room stores).
     */
    fun evaluateAdvisory(
        symbol: String,
        segment: MarketSegment,
        instrumentType: InstrumentType,
        timeframe: Timeframe,
        replayedCandles: List<Candle>,
        signalEngine: SignalEngine,
        patternDetectors: List<PatternDetector> = defaultPatternDetectors
    ): BarReplayAdvisoryOutcome {
        if (replayedCandles.isEmpty()) {
            return BarReplayAdvisoryOutcome(emptyList(), emptyList(), emptyList())
        }
        val lastBar = replayedCandles.last()
        val signalCtx = SignalContext(
            symbol = symbol,
            segment = segment,
            candlesByTimeframe = mapOf(timeframe to replayedCandles),
            currentLtp = BigDecimal.valueOf(lastBar.close),
            now = lastBar.timestamp,
            instrumentType = instrumentType
        )
        val signals = runCatching { signalEngine.evaluate(signalCtx) }.getOrDefault(emptyList())

        val patCtx = PatternDetectionContext(
            symbol = symbol,
            segment = segment,
            timeframe = timeframe,
            closedCandles = replayedCandles
        )
        val patternSignals = mutableListOf<PatternSignal>()
        val patternZones = mutableListOf<PatternZone>()
        for (detector in patternDetectors) {
            if (timeframe in detector.supportedTimeframes) {
                val res = runCatching { detector.detect(patCtx) }.getOrNull() ?: continue
                patternSignals += res.signals
                patternZones += res.zones
            }
        }
        return BarReplayAdvisoryOutcome(
            signals = signals,
            patternSignals = patternSignals,
            patternZones = patternZones
        )
    }
}
