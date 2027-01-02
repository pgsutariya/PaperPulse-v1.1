package com.example.data.pattern

import com.example.data.feed.live.SegmentBadgeMode
import com.example.data.repository.MarketDataRepository
import com.example.data.signal.CandleAggregator
import com.example.domain.engine.MarketClock
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.pattern.ClosedCandleBatch
import com.example.domain.pattern.PatternBatchOutcome
import com.example.domain.pattern.PatternFeedHealth
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternSignalEngine
import com.example.domain.pattern.PatternSignalStore
import com.example.domain.pattern.PatternZone
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Application-scoped Hilt service bridging [CandleAggregator.completedCandles] (strictly closed
 * candles) and [MarketDataRepository.segmentStatuses] into [PatternSignalEngine].
 *
 * Strictly advisory: never submits or mutates orders.
 */
@Singleton
class PatternSignalService @Inject constructor(
    private val candleAggregator: CandleAggregator,
    private val marketDataRepository: MarketDataRepository,
    private val store: PatternSignalStore,
    private val appScope: CoroutineScope
) {
    private val engine = PatternSignalEngine(
        store = store,
        feedHealthProvider = { segment -> resolveFeedHealth(segment) }
    )

    private val _emittedBatches = MutableSharedFlow<List<PatternSignal>>(extraBufferCapacity = 32)
    /** Freshly detected signal batches forwarded to live subscribers such as the setup tracker. */
    val emittedBatches: SharedFlow<List<PatternSignal>> = _emittedBatches.asSharedFlow()

    private val subscriptionJob: Job

    val signals: Flow<List<PatternSignal>> = engine.signals
    val zones: Flow<List<PatternZone>> = engine.zones
    val lastSkippedReason: StateFlow<String?> = engine.lastSkippedReason

    init {
        val closedStream = candleAggregator.completedCandles.mapNotNull { event ->
            val segment = candleAggregator.segmentOf(event.symbol) ?: MarketSegment.NSE
            val barTs = event.candle.timestamp.toEpochMilli()
            val nowMs = System.currentTimeMillis()
            if (!MarketClock.isExchangeOpenForSignals(segment, nowMs) ||
                !MarketClock.isExchangeOpenForSignals(segment, barTs)
            ) {
                return@mapNotNull null
            }
            val closed = candleAggregator
                .getCandles(event.symbol, includeInProgress = false)[event.timeframe]
                .orEmpty()
            if (closed.isEmpty()) return@mapNotNull null
            ClosedCandleBatch(
                symbol = event.symbol,
                segment = segment,
                timeframe = event.timeframe,
                closedCandles = closed,
                closedBarTimestampMillis = barTs
            )
        }
        subscriptionJob = appScope.launch {
            closedStream.collect { batch ->
                val outcome = runCatching { engine.processClosedBatch(batch) }
                    .onFailure { err ->
                        android.util.Log.w(
                            "PatternSignalService",
                            "Skipped batch ${batch.symbol}/${batch.timeframe}: ${err.message}",
                            err
                        )
                    }
                    .getOrNull() ?: return@collect
                if (outcome.emittedSignals.isNotEmpty()) {
                    _emittedBatches.tryEmit(outcome.emittedSignals)
                }
            }
        }
    }

    /**
     * No-op confirmation hook: construction already wired the closed-candle subscription.
     * Called from [com.example.PaperPulseApplication] so the application scope — not whichever
     * screen happens to be opened first — is what brings this service to life.
     */
    fun ensureStarted(): Boolean = subscriptionJob.isActive

    fun observeZones(symbol: String, timeframe: Timeframe? = null): Flow<List<PatternZone>> =
        engine.observeZones(symbol, timeframe)

    /**
     * Evaluates the current closed candle history for a specific symbol & timeframe on demand
     * (strictly closed candles, gated by segment feed health).
     */
    suspend fun evaluateClosedHistory(
        symbol: String,
        segment: MarketSegment,
        timeframe: Timeframe,
        nowMillis: Long = System.currentTimeMillis(),
        notifyLiveBridge: Boolean = true,
        instrumentType: InstrumentType = InstrumentType.STOCK
    ): PatternBatchOutcome {
        if (!MarketClock.isExchangeOpenForSignals(segment, nowMillis, instrumentType)) {
            return PatternBatchOutcome(feedHealth = resolveFeedHealth(segment))
        }
        val closed = candleAggregator
            .getCandles(symbol, includeInProgress = false)[timeframe]
            .orEmpty()
        val lastBarTs = closed.lastOrNull()?.timestamp?.toEpochMilli()
        if (lastBarTs != null && !MarketClock.isExchangeOpenForSignals(segment, lastBarTs, instrumentType)) {
            return PatternBatchOutcome(feedHealth = resolveFeedHealth(segment))
        }
        val outcome = engine.processClosedBatch(
            ClosedCandleBatch(
                symbol = symbol,
                segment = segment,
                timeframe = timeframe,
                closedCandles = closed,
                closedBarTimestampMillis = lastBarTs ?: nowMillis
            )
        )
        if (notifyLiveBridge && outcome.emittedSignals.isNotEmpty()) {
            _emittedBatches.tryEmit(outcome.emittedSignals)
        }
        return outcome
    }

    fun resolveFeedHealth(segment: MarketSegment): PatternFeedHealth {
        val badge = marketDataRepository.segmentStatuses.value[segment]?.badge
            ?: return PatternFeedHealth.SIMULATED
        return mapBadgeToHealth(badge)
    }

    companion object {
        fun mapBadgeToHealth(badge: SegmentBadgeMode): PatternFeedHealth = when (badge) {
            SegmentBadgeMode.LIVE -> PatternFeedHealth.LIVE
            SegmentBadgeMode.SIMULATED -> PatternFeedHealth.SIMULATED
            SegmentBadgeMode.DELAYED -> PatternFeedHealth.DELAYED
            SegmentBadgeMode.SUSPENDED -> PatternFeedHealth.FEED_LOST
        }
    }
}
