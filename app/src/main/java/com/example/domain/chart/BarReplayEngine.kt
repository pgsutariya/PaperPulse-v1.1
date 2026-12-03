package com.example.domain.chart

import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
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

/**
 * Immutable UI/domain state for **Bar Replay** mode in Instrument Detail.
 *
 * Strictly advisory: replayed bars are NEVER fed to `ExecutionEngine` and NEVER mutate live
 * positions, orders, or account margin.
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
    val advisoryZones: List<PatternZone> = emptyList()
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
        return state.copy(currentIndex = prevIndex, isPlaying = false)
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
