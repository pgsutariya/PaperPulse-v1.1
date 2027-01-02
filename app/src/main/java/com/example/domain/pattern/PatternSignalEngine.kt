package com.example.domain.pattern

import com.example.domain.model.MarketSegment
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

data class PatternSignalEngineConfig(
    /** Suppresses duplicate setups of the same (symbol, timeframe, patternType, side, entryType) within this many bars. */
    val dedupWindowBars: Int = 3,
    /** Whether SIMULATED feed status is allowed to run detectors (LIVE is always allowed; DELAYED & FEED_LOST are always skipped). */
    val allowSimulatedFeed: Boolean = true,
    /** Maximum retention window for persisted signals/zones before pruning. */
    val retentionMillis: Long = 7L * 24L * 3_600_000L
)

data class PatternBatchOutcome(
    val emittedSignals: List<PatternSignal> = emptyList(),
    val deduplicatedCount: Int = 0,
    val persistedZones: List<PatternZone> = emptyList(),
    val skippedByFeedHealth: Boolean = false,
    val feedHealth: PatternFeedHealth = PatternFeedHealth.LIVE
)

/**
 * Advisory-only coroutine service that subscribes strictly to closed candles, gates on feed health
 * (skipping `DELAYED` and `FEED_LOST` segments), runs all registered pure [PatternDetector]s,
 * deduplicates repeated signals within [PatternSignalEngineConfig.dedupWindowBars] bars, persists
 * accepted signals and zones to [PatternSignalStore], and exposes `Flow<List<PatternSignal>>`.
 *
 * Strictly advisory: holds zero reference to order execution or `ExecutionEngine`.
 */
class PatternSignalEngine(
    private val store: PatternSignalStore,
    private val feedHealthProvider: (MarketSegment) -> PatternFeedHealth,
    private val detectors: List<PatternDetector> = defaultDetectors(),
    private val config: PatternSignalEngineConfig = PatternSignalEngineConfig()
) {

    private data class DedupKey(
        val symbol: String,
        val timeframe: Timeframe,
        val patternType: PatternType,
        val side: TradeSide,
        val isSecondEntry: Boolean
    )

    private val processMutex = Mutex()
    private val lastSignalTimestampByKey = mutableMapOf<DedupKey, Long>()

    private val _lastSkippedReason = MutableStateFlow<String?>(null)
    val lastSkippedReason: StateFlow<String?> = _lastSkippedReason.asStateFlow()

    val signals: Flow<List<PatternSignal>> = store.observeSignals()

    val zones: Flow<List<PatternZone>> = store.observeZones()

    fun observeZones(symbol: String, timeframe: Timeframe? = null): Flow<List<PatternZone>> =
        store.observeZones(symbol = symbol, timeframe = timeframe)

    /**
     * Subscribes to a closed-candle stream inside [scope]. Never processes forming/unclosed ticks.
     */
    fun start(
        scope: CoroutineScope,
        closedCandleStream: Flow<ClosedCandleBatch>
    ): Job = scope.launch {
        closedCandleStream.collect { batch ->
            processClosedBatch(batch)
        }
    }

    /**
     * Processes a single closed-candle batch deterministically (suspendable & unit-testable).
     */
    suspend fun processClosedBatch(batch: ClosedCandleBatch): PatternBatchOutcome = processMutex.withLock {
        val health = feedHealthProvider(batch.segment)
        if (!health.allowsDetection(allowSimulated = config.allowSimulatedFeed)) {
            _lastSkippedReason.value = "Skipped ${batch.symbol} (${batch.timeframe.label}): feed is ${health.name}"
            return@withLock PatternBatchOutcome(
                skippedByFeedHealth = true,
                feedHealth = health
            )
        }

        if (batch.closedCandles.isEmpty()) {
            return@withLock PatternBatchOutcome(feedHealth = health)
        }

        _lastSkippedReason.value = null

        val context = PatternDetectionContext(
            symbol = batch.symbol,
            segment = batch.segment,
            timeframe = batch.timeframe,
            closedCandles = batch.closedCandles
        )

        val candidateSignals = mutableListOf<PatternSignal>()
        val detectedZones = mutableListOf<PatternZone>()

        for (detector in detectors) {
            if (batch.timeframe !in detector.supportedTimeframes) continue
            val result = detector.detect(context)
            candidateSignals += result.signals
            detectedZones += result.zones
        }

        // One instrument-aware risk pass over everything the detectors produced.
        //
        // Only four of the registered detectors size their stop through MicroSLCalculator; the rest
        // derive it from structure alone, which is the right shape for a stop and says nothing
        // about whether the distance suits the contract. Clamping here means each detector keeps
        // owning what it knows — where the structure is, and what R-multiples its setup is worth —
        // while the instrument's volatility band is applied once, where every signal already
        // passes. Signals already inside the band come back untouched, so the four that size
        // themselves are unaffected.
        val normalizedSignals = AtrRiskNormalizer.normalize(
            signals = candidateSignals,
            candles = batch.closedCandles,
            symbol = batch.symbol,
            segment = batch.segment
        )

        if (detectedZones.isNotEmpty()) {
            store.saveZones(detectedZones)
        }

        val acceptedSignals = mutableListOf<PatternSignal>()
        var deduplicated = 0
        val dedupWindowMillis = config.dedupWindowBars.coerceAtLeast(1) * batch.timeframe.durationMillis

        for (candidate in normalizedSignals) {
            val key = DedupKey(
                symbol = candidate.symbol.uppercase(),
                timeframe = candidate.timeframe,
                patternType = candidate.patternType,
                side = candidate.side,
                isSecondEntry = candidate.isSecondEntry
            )

            val lastTs = lastSignalTimestampByKey[key] ?: findLatestStoredTimestamp(candidate)
            if (lastTs != null && abs(candidate.signalTimestampMillis - lastTs) < dedupWindowMillis) {
                deduplicated++
                continue
            }

            lastSignalTimestampByKey[key] = candidate.signalTimestampMillis
            if (lastSignalTimestampByKey.size > 2_000) {
                val victims = lastSignalTimestampByKey.entries
                    .sortedBy { it.value }
                    .take(lastSignalTimestampByKey.size - 1_500)
                    .map { it.key }
                victims.forEach { lastSignalTimestampByKey.remove(it) }
            }
            acceptedSignals += candidate
        }

        if (acceptedSignals.isNotEmpty()) {
            store.saveSignals(acceptedSignals)
            val latestTs = acceptedSignals.maxOf { it.signalTimestampMillis }
            if (config.retentionMillis > 0L && latestTs > config.retentionMillis) {
                store.pruneOlderThan(latestTs - config.retentionMillis)
            }
        }

        PatternBatchOutcome(
            emittedSignals = acceptedSignals,
            deduplicatedCount = deduplicated,
            persistedZones = detectedZones,
            skippedByFeedHealth = false,
            feedHealth = health
        )
    }

    private suspend fun findLatestStoredTimestamp(candidate: PatternSignal): Long? {
        val stored = store.getRecentSignals(
            symbol = candidate.symbol,
            timeframe = candidate.timeframe,
            patternType = candidate.patternType
        )
        return stored
            .asSequence()
            .filter { it.side == candidate.side && it.isSecondEntry == candidate.isSecondEntry }
            .maxOfOrNull { it.signalTimestampMillis }
    }

    companion object {
        fun defaultDetectors(): List<PatternDetector> = listOf(
            KLStrategyDetector(),
            CzcDetector(),
            BlockDetector(),
            // Master Institutional Supply-Demand & Price Action manual setups.
            // Section 3 - momentum & continuation.
            CentralZoneDetector(),
            Ema30DualModelDetector(),
            CandleCharacterDetector(),
            BodySeamScalpDetector(),
            // Section 4 - institutional blocks, breakers and liquidity traps.
            BreakerBlockDetector(),
            BfvgTrapDetector(),
            PdhPdlSweepDetector(),
            NeededVolumeDetector(),
            IrlErlGapDetector(),
            // Section 5 - advanced key levels and structural seams.
            OpenCloseLevelDetector(),
            ClassicAvLevelDetector(),
            NecklineMitigationDetector(),
            DoubleChochRangeDetector(),
            // Section 6 - geometric, time-based and non-linear projections.
            CurveLineDetector(),
            TimeMatchedRangeDetector(),
            QflFlotationDetector(),
            // Section 7 - the author's synthesised execution framework.
            SrProFrameworkDetector(),
            // Classic Japanese candlestick reversals (Nison). Independent of the manual setups
            // above: these read candle anatomy plus the leg they interrupt, with no mapped zone.
            // Single-candle pin bars.
            HammerDetector(),
            InvertedHammerDetector(),
            ShootingStarDetector(),
            HangingManDetector(),
            // Two-candle reversals.
            BullishEngulfingDetector(),
            BearishEngulfingDetector(),
            PiercingLineDetector(),
            DarkCloudCoverDetector(),
            TweezerBottomDetector(),
            TweezerTopDetector(),
            // Three-candle reversals.
            MorningStarDetector(),
            EveningStarDetector(),
            ThreeWhiteSoldiersDetector(),
            ThreeBlackCrowsDetector(),
            // Doji variants. DojiDetector publishes a zone only - a standard doji names no side.
            DojiDetector(),
            DragonflyDojiDetector(),
            GravestoneDojiDetector(),
            DojiBreakoutDetector(),
            // Pradip-Universal Auto-Adaptive Liquidity Delta + HTF Overlay [India/MCX/Crypto/Forex] v6.
            LiquidityDeltaPatternDetector(),
            // Volume Footprint Whale Pivot Model (Absorption + Whale Aggression + Delta Flip) & Delta Flip.
            WhalePivotPatternDetector(),
            DeltaFlipPatternDetector(),
            // Intraday Option Scalper Suite: VWAP + 9/21 EMA + RSI(5) & 11 EMA + Camarilla/Traditional Pivot Reaction.
            VwapEma921Rsi5ScalpDetector(),
            Ema11PivotScalpDetector(),
            // 5m/15m Trend-Filtered BoS + OTE Fibonacci (0.618–0.705–0.79) + Engulfing.
            OteFibonacciEngulfingDetector()
        )
    }
}
