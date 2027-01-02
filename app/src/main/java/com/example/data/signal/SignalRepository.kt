package com.example.data.signal

import com.example.data.history.HistoricalCandleRepository
import com.example.data.local.InstrumentDao
import com.example.data.local.SavedSignalDao
import com.example.data.local.SignalDao
import com.example.data.local.SignalEntity
import com.example.data.local.SignalRecordDao
import com.example.data.local.SignalRecordEntity
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.data.local.toSavedEntity
import com.example.data.feed.live.LiveConnectionStatus
import com.example.data.feed.live.SegmentBadgeMode
import com.example.data.notifications.TradeNotificationManager
import com.example.data.repository.MarketDataRepository
import com.example.domain.audio.AudioCueEvent
import com.example.domain.engine.MarketClock
import com.example.domain.engine.RiskMath
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.signal.RsiFilterEvaluation
import com.example.domain.signal.RsiScannerFilter
import com.example.domain.signal.RsiScannerFilterConfig
import com.example.domain.signal.RsiZone
import com.example.domain.signal.SignalAccuracyStats
import com.example.domain.signal.SignalConfidence
import com.example.domain.signal.SignalContext
import com.example.domain.signal.SignalDirection
import com.example.domain.signal.SignalEngine
import com.example.domain.signal.SignalOutcome
import com.example.domain.signal.SignalProbabilityCalculator
import com.example.domain.signal.SignalRecord
import com.example.domain.signal.Timeframe
import com.example.domain.signal.TradeSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.math.BigDecimal
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

import com.example.domain.analysis.AstroTradingEngine
import com.example.domain.analysis.AstroTrendFilterConfig
import com.example.domain.analysis.StrategyCalibrationConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SignalUiItem(
    val signal: TradeSignal,
    val userStatus: String,
    val isSaved: Boolean,
    val winProbabilityPercent: Int = SignalProbabilityCalculator.estimate(signal),
    val concurringCount: Int = 1,
    val sniperConfidenceScore: Int? = null,
    val astroAlignmentLabel: String? = null,
    val rsiValue: Double? = null,
    val rsiZone: RsiZone = RsiZone.UNAVAILABLE,
    val rsiBadgeLabel: String? = null,
    val rsiBypassed: Boolean = false,
    val rsiBypassReason: String? = null,
    val initialStopLoss: BigDecimal = signal.stopLoss,
    val armedAtMillis: Long = signal.generatedAt.toEpochMilli(),
    val triggeredAtMillis: Long? = null,
    val breakEvenAtMillis: Long? = null,
    val t1ReachedAtMillis: Long? = null,
    val bestPrice: BigDecimal? = null
)

@Singleton
class SignalRepository @Inject constructor(
    private val marketDataRepository: MarketDataRepository,
    private val instrumentDao: InstrumentDao,
    private val candleAggregator: CandleAggregator,
    private val signalDao: SignalDao,
    private val savedSignalDao: SavedSignalDao,
    private val signalRecordDao: SignalRecordDao,
    private val signalEngine: SignalEngine,
    private val appScope: CoroutineScope,
    private val historicalCandles: HistoricalCandleRepository,
    private val notificationManager: TradeNotificationManager
) {
    private val instrumentCache = ConcurrentHashMap<String, Instrument>()
    private val lastEvalMillis = ConcurrentHashMap<String, Long>()
    private val dismissedSignatures = ConcurrentHashMap<String, Long>()

    @Volatile
    private var activeSignalSymbols: Set<String> = emptySet()

    @Volatile
    private var recentT1Symbols: Set<String> = emptySet()

    @Volatile
    private var activeSignalCacheReady: Boolean = false

    @Volatile
    private var recentT1CacheReady: Boolean = false

    @Volatile
    private var lastPruneMillis: Long = 0L

    /**
     * One lock per symbol and timeframe, so two screens asking for the same history fetch it once.
     * A single lock for everything would make a chart wait behind the whole startup backfill, which
     * Angel One's 40-a-minute candle limit now paces.
     */
    private val historyLocks = ConcurrentHashMap<String, Mutex>()
    private val historyFetchedAt = ConcurrentHashMap<String, Long>()

    private val _astroFilterConfig = MutableStateFlow(AstroTrendFilterConfig())
    val astroFilterConfig: StateFlow<AstroTrendFilterConfig> = _astroFilterConfig.asStateFlow()

    private val _calibrationConfig = MutableStateFlow(StrategyCalibrationConfig())
    val calibrationConfig: StateFlow<StrategyCalibrationConfig> = _calibrationConfig.asStateFlow()

    private val _rsiFilterConfig = MutableStateFlow(RsiScannerFilterConfig())
    val rsiFilterConfig: StateFlow<RsiScannerFilterConfig> = _rsiFilterConfig.asStateFlow()

    val instrumentsFlow: Flow<List<Instrument>> = marketDataRepository.instruments

    fun updateAstroFilterConfig(config: AstroTrendFilterConfig) {
        _astroFilterConfig.value = config
    }

    fun updateCalibrationConfig(config: StrategyCalibrationConfig) {
        _calibrationConfig.value = config
    }

    fun updateRsiFilterConfig(config: RsiScannerFilterConfig) {
        _rsiFilterConfig.value = config.sanitized()
    }

    /** Re-emits periodically so signals disappear when they expire even without new DB writes. */
    private val expiryClock: Flow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(30_000L)
        }
    }

    val signalRecords: Flow<List<SignalRecord>> = signalRecordDao.observeAll().map { entities ->
        entities.map { it.toDomain() }
    }

    val activeSignals: Flow<List<SignalUiItem>> = combine(
        signalDao.observeAll(),
        savedSignalDao.observeSavedIds(),
        signalRecords,
        expiryClock,
        _rsiFilterConfig
    ) { entities, savedIds, records, _, rsiCfg ->
        val savedSet = savedIds.toSet()
        val now = Instant.now()
        val nowMillis = now.toEpochMilli()
        val livePairs = entities.mapNotNull { entity ->
            if (entity.userStatus == "DISMISSED") return@mapNotNull null
            if (!MarketClock.isExchangeOpenForSignals(entity.segment, entity.generatedAtMillis, entity.instrumentType)) {
                return@mapNotNull null
            }
            if (!MarketClock.isExchangeOpenForSignals(entity.segment, nowMillis, entity.instrumentType) &&
                (entity.triggeredAtMillis == null || entity.timeframe.durationMillis <= Timeframe.H1.durationMillis)
            ) {
                return@mapNotNull null
            }
            val domain = entity.toDomain()
            if (domain.expiresAt != null && !domain.expiresAt.isAfter(now)) {
                return@mapNotNull null
            }
            entity to domain
        }
        // Count how many distinct strategies agree on the same (symbol, direction) for Double Confirmation consensus
        val consensusByKey = livePairs
            .groupBy { (_, d) -> d.symbol to d.direction }
            .mapValues { (_, list) -> list.map { it.second.strategy }.distinct().size }

        val astroNow = AstroTradingEngine.compute(now)
        val astroCfg = _astroFilterConfig.value
        // Only snapshot candles and run RSI when the filter is actually on. RsiScannerFilter
        // computes the whole series before it consults `enabled` (which defaults to false), and
        // getCandles takes the aggregator's per-symbol lock to copy every timeframe's deque — so
        // without this guard an off feature cost one lock plus one RSI series per active signal,
        // on every emission, including the 30-second expiryClock tick.
        val candlesCache = mutableMapOf<String, Map<Timeframe, List<com.example.domain.signal.Candle>>>()
        fun rsiFor(domain: TradeSignal, isSniper: Boolean): RsiFilterEvaluation {
            if (!rsiCfg.enabled) return RsiFilterEvaluation.UNAVAILABLE
            val candlesByTf = candlesCache.getOrPut(domain.symbol) {
                candleAggregator.getCandles(domain.symbol, includeInProgress = false)
            }
            return RsiScannerFilter.evaluateFromMapForSignal(
                candlesByTimeframe = candlesByTf,
                signal = domain,
                config = rsiCfg,
                isSniper = isSniper
            )
        }

        livePairs.map { (entity, domain) ->
            val concurring = consensusByKey[domain.symbol to domain.direction] ?: 1
            val astroEval = AstroTradingEngine.evaluateFilterMatch(astroNow, domain.direction, astroCfg)
            val sniperScore = extractSniperConfidenceScore(domain.reasons)
            val rsiEval = rsiFor(domain, isSniper = sniperScore != null)
            SignalUiItem(
                signal = domain,
                userStatus = entity.userStatus,
                isSaved = domain.id in savedSet,
                winProbabilityPercent = SignalProbabilityCalculator.estimate(
                    signal = domain,
                    historicalRecords = records,
                    concurringSignalCount = concurring
                ),
                concurringCount = concurring,
                sniperConfidenceScore = sniperScore,
                astroAlignmentLabel = astroEval.badgeLabel,
                rsiValue = rsiEval.rsiValue,
                rsiZone = rsiEval.zone,
                rsiBadgeLabel = rsiEval.badgeLabel,
                rsiBypassed = rsiEval.bypassed,
                rsiBypassReason = rsiEval.bypassReason,
                initialStopLoss = entity.initialStopLoss ?: entity.stopLoss,
                armedAtMillis = entity.generatedAtMillis,
                triggeredAtMillis = entity.triggeredAtMillis,
                breakEvenAtMillis = entity.breakEvenAtMillis,
                t1ReachedAtMillis = entity.t1ReachedAtMillis,
                bestPrice = entity.bestPrice
            )
        }.sortedWith(
            compareByDescending<SignalUiItem> { it.winProbabilityPercent }
                .thenByDescending { it.concurringCount }
                .thenByDescending { it.signal.confidence.rank }
                .thenByDescending { it.signal.generatedAt.epochSecond }
        )
    }.flowOn(Dispatchers.Default)

    val savedSignals: Flow<List<SignalUiItem>> = combine(
        savedSignalDao.observeAll(),
        signalRecords
    ) { entities, records ->
        entities.map { entity ->
            val domain = entity.toDomain()
            SignalUiItem(
                signal = domain,
                userStatus = "SAVED",
                isSaved = true,
                winProbabilityPercent = SignalProbabilityCalculator.estimate(domain, records)
            )
        }
    }

    val signalAccuracy: Flow<SignalAccuracyStats> = signalRecords.map { records ->
        SignalAccuracyStats(
            totalResolved = records.size,
            t1Hits = records.count { it.outcome == SignalOutcome.HIT_T1 },
            t2Hits = records.count { it.outcome == SignalOutcome.HIT_T2 },
            slHits = records.count { it.outcome == SignalOutcome.HIT_SL },
            expiredCount = records.count { it.outcome == SignalOutcome.EXPIRED }
        )
    }

    val instrumentSignalPerformance: Flow<List<com.example.domain.signal.InstrumentSignalPerformance>> =
        signalRecords.map { records ->
            records.groupBy { it.symbol }.map { (symbol, list) ->
                val segment = list.first().segment
                val t1 = list.count { it.outcome == SignalOutcome.HIT_T1 }
                val t2 = list.count { it.outcome == SignalOutcome.HIT_T2 }
                val sl = list.count { it.outcome == SignalOutcome.HIT_SL }
                val exp = list.count { it.outcome == SignalOutcome.EXPIRED }
                val avgPnl = if (list.isEmpty()) 0.0 else list.map { it.pnlPercent }.average()
                com.example.domain.signal.InstrumentSignalPerformance(
                    symbol = symbol,
                    segment = segment,
                    totalSignals = list.size,
                    t1Hits = t1,
                    t2Hits = t2,
                    slHits = sl,
                    expiredCount = exp,
                    avgPnlPercent = avgPnl
                )
            }.sortedWith(
                compareByDescending<com.example.domain.signal.InstrumentSignalPerformance> { it.totalSignals }
                    .thenByDescending { it.accuracyPercent }
            )
        }

    fun observeSignalsForSymbol(symbol: String): Flow<List<SignalUiItem>> = combine(
        signalDao.observeForSymbol(symbol),
        savedSignalDao.observeSavedIds(),
        expiryClock
    ) { entities, savedIds, _ ->
        val savedSet = savedIds.toSet()
        val now = Instant.now()
        val nowMillis = now.toEpochMilli()
        entities.mapNotNull { entity ->
            if (entity.userStatus == "DISMISSED") return@mapNotNull null
            if (!MarketClock.isExchangeOpenForSignals(entity.segment, entity.generatedAtMillis, entity.instrumentType)) {
                return@mapNotNull null
            }
            if (!MarketClock.isExchangeOpenForSignals(entity.segment, nowMillis, entity.instrumentType) &&
                (entity.triggeredAtMillis == null || entity.timeframe.durationMillis <= Timeframe.H1.durationMillis)
            ) {
                return@mapNotNull null
            }
            val domain = entity.toDomain()
            if (domain.expiresAt != null && !domain.expiresAt.isAfter(now)) return@mapNotNull null
            SignalUiItem(
                signal = domain,
                userStatus = entity.userStatus,
                isSaved = domain.id in savedSet,
                initialStopLoss = entity.initialStopLoss ?: entity.stopLoss,
                armedAtMillis = entity.generatedAtMillis,
                triggeredAtMillis = entity.triggeredAtMillis,
                breakEvenAtMillis = entity.breakEvenAtMillis,
                t1ReachedAtMillis = entity.t1ReachedAtMillis,
                bestPrice = entity.bestPrice
            )
        }
    }

    init {
        appScope.launch(Dispatchers.IO) {
            signalDao.observeAll().collect { signals ->
                activeSignalSymbols = signals
                    .asSequence()
                    .filter { it.userStatus != "DISMISSED" }
                    .map { it.symbol }
                    .toSet()
                activeSignalCacheReady = true
            }
        }

        appScope.launch(Dispatchers.IO) {
            signalRecordDao.observeAll().collect { records ->
                val cutoff = System.currentTimeMillis() - 24 * 60 * 60_000L
                recentT1Symbols = records
                    .asSequence()
                    .filter { it.outcome == SignalOutcome.HIT_T1 && it.resolvedAtMillis >= cutoff }
                    .map { it.symbol }
                    .toSet()
                recentT1CacheReady = true
            }
        }

        appScope.launch(Dispatchers.Default) {
            marketDataRepository.ensureSeeded()
            val universe = instrumentDao.getAllOnce().map { it.toDomain() }
            universe.forEach {
                instrumentCache[it.symbol] = it
                candleAggregator.registerSegment(it.symbol, it.segment)
                candleAggregator.registerInstrumentType(it.symbol, it.type)
            }
            candleAggregator.warmUpFromDatabaseOrSeed(universe)
            pruneCorruptedSignals()
            archiveAndPruneExpired(System.currentTimeMillis(), force = true)
            universe.forEach { evaluateSymbol(it, Instant.now()) }
            backfillHistory(universe)
        }

        // Automatically backfill real Indian market candles whenever a live broker feed connects
        // OR reconnects after a disconnect (closing any gap created while disconnected).
        appScope.launch(Dispatchers.Default) {
            val wasLiveBySegment = mutableMapOf<MarketSegment, Boolean>()
            val indianSegments = setOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX)
            marketDataRepository.segmentStatuses.collect { statuses ->
                val reconnectedOrFirstLive = indianSegments.filter { seg ->
                    val st = statuses[seg] ?: return@filter false
                    val isLive = st.badge == SegmentBadgeMode.LIVE || st.connectionStatus == LiveConnectionStatus.CONNECTED
                    val wasLive = wasLiveBySegment[seg] == true
                    wasLiveBySegment[seg] = isLive
                    isLive && !wasLive
                }
                if (reconnectedOrFirstLive.isEmpty()) return@collect
                appScope.launch(Dispatchers.Default) {
                    val targets = instrumentDao.getAllOnce()
                        .map { it.toDomain() }
                        .filter { it.segment in reconnectedOrFirstLive }
                    for (inst in targets) {
                        for (tf in RECONNECT_BACKFILL_TIMEFRAMES) {
                            if (!candleAggregator.hasRealHistory(inst.symbol, tf)) {
                                if (tf == Timeframe.M5) {
                                    loadHistory(inst.symbol, tf, force = true, background = true)
                                }
                            } else {
                                backfillGaps(inst.symbol, tf, background = true)
                            }
                        }
                        delay(BACKFILL_THROTTLE_MS)
                    }
                }
            }
        }

        // Collect unthrottled live ticks so brief trigger/SL/T1/T2 touches are never missed
        appScope.launch(Dispatchers.Default) {
            marketDataRepository.rawTicks.collect { tick ->
                val inst = instrumentCache[tick.symbol]
                    ?: instrumentDao.getBySymbol(tick.symbol)?.toDomain()?.also { instrumentCache[it.symbol] = it }
                if (inst != null) {
                    instrumentCache[tick.symbol] = inst.copy(ltp = tick.ltp)
                    if (candleAggregator.segmentOf(tick.symbol) == null) {
                        candleAggregator.registerSegment(tick.symbol, inst.segment)
                    }
                    candleAggregator.registerInstrumentType(tick.symbol, inst.type)
                }
                // Reject ticks without a valid exchange timestamp instead of substituting local clock.
                if (tick.timestampMillis <= 0L) return@collect
                val tickNowMillis = tick.timestampMillis
                val freshnessNow = if (tick.receiveTimeMillis > 0L) tick.receiveTimeMillis else tickNowMillis
                val segment = inst?.segment ?: candleAggregator.segmentOf(tick.symbol)
                val instType = inst?.type ?: InstrumentType.STOCK
                val isFresh = segment != null &&
                    marketDataRepository.getPriceFreshness(tick.symbol, segment, instType, freshnessNow).isActionable

                val marketOpen = segment != null &&
                    MarketClock.isExchangeOpenForSignals(segment, tickNowMillis, instType)
                // On NSE/BSE, equity F&O trades 15:30–15:45 after cash closes at 15:30.
                // Keep routing ticks to evaluateActiveSignalOutcomes for any open F&O signal on
                // that symbol while blocking new cash bars and cash signal evaluations.
                val anySessionOpenForActive = segment != null && (
                    marketOpen || (
                        (segment == MarketSegment.NSE || segment == MarketSegment.BSE) &&
                            MarketClock.isExchangeOpenForSignals(segment, tickNowMillis, InstrumentType.FUTURES)
                        )
                    )

                // Out of hours the tick still has one job: closing the bar the session ended on.
                // onTick only finalizes a bar when a later tick arrives, so dropping post-close
                // ticks outright left 15:15-15:30 unappended, unpersisted and unemitted until the
                // next session's first tick rolled the bucket a day later. Sealing closes it
                // without opening the phantom 15:45 bar that aggregating normally would.
                if (!marketOpen) {
                    candleAggregator.sealElapsedBars(tick.symbol, tickNowMillis)
                    if (anySessionOpenForActive && isFresh) {
                        evaluateActiveSignalOutcomes(tick.symbol, tick.ltp, tickNowMillis)
                    }
                    return@collect
                }

                val completed = candleAggregator.onTick(tick)

                // Track active signal performance (T1 / T2 / SL) only on LIVE non-stale prices
                if (isFresh) {
                    evaluateActiveSignalOutcomes(tick.symbol, tick.ltp, tickNowMillis)
                }

                if (isFresh && completed.isNotEmpty() && inst != null) {
                    val now = Instant.ofEpochMilli(tickNowMillis)
                    val prevEval = lastEvalMillis[tick.symbol] ?: 0L
                    if (tickNowMillis - prevEval >= MIN_EVAL_INTERVAL_MS) {
                        lastEvalMillis[tick.symbol] = tickNowMillis
                        evaluateSymbol(inst.copy(ltp = tick.ltp), now)
                    }
                }
            }
        }
    }

    /**
     * Checks live LTP against active signals for [symbol].
     * - Immediately archives HIT_SL, HIT_T1, or HIT_T2 in signal_records and removes from active signals.
     * - Also upgrades recent HIT_T1 records to HIT_T2 if price continues to target2.
     */
    private suspend fun evaluateActiveSignalOutcomes(symbol: String, ltp: BigDecimal, nowMillis: Long) {
        val checkActive = !activeSignalCacheReady || symbol in activeSignalSymbols
        val checkT1 = !recentT1CacheReady || symbol in recentT1Symbols
        if (!checkActive && !checkT1) return

        if (checkActive) {
            val active = signalDao.getActiveForSymbol(symbol)
            for (entity in active) {
                if (entity.expiresAtMillis != null && entity.expiresAtMillis <= nowMillis) {
                    archiveSignal(entity, SignalOutcome.EXPIRED, ltp, nowMillis)
                    signalDao.deleteById(entity.id)
                    com.example.domain.signal.SignalStopManager.removeMonotonic("signal:${entity.id}")
                    continue
                }
                val isLong = entity.direction == SignalDirection.LONG
                val entryD = entity.entryPrice.toDouble()
                val stopD = entity.stopLoss.toDouble()
                val initialStopD = (entity.initialStopLoss ?: entity.stopLoss).toDouble()
                val t1D = entity.target1.toDouble()
                val ltpD = ltp.toDouble()

                val canTriggerNow = MarketClock.isExchangeOpenForSignals(
                    segment = entity.segment,
                    nowMillis = nowMillis,
                    instrumentType = entity.instrumentType
                )
                // If this signal's segment/instrument is closed, do not trigger or advance outcomes.
                if (!canTriggerNow) {
                    if (entity.triggeredAtMillis == null) {
                        archiveSignal(entity, SignalOutcome.EXPIRED, ltp, nowMillis)
                        signalDao.deleteById(entity.id)
                        com.example.domain.signal.SignalStopManager.removeMonotonic("signal:${entity.id}")
                    }
                    continue
                }
                // Advance trigger timestamp, 50% cost-to-cost SL, and post-T1 0.5R trailing SL monotonically.
                val progress = com.example.domain.signal.SignalStopManager.evaluateMonotonic(
                    key = "signal:${entity.id}",
                    entry = entryD,
                    currentStop = stopD,
                    initialStop = initialStopD,
                    target1 = t1D,
                    isLong = isLong,
                    livePrice = ltpD,
                    nowMillis = nowMillis,
                    prevTriggeredAtMillis = entity.triggeredAtMillis,
                    prevBreakEvenAtMillis = entity.breakEvenAtMillis,
                    prevT1ReachedAtMillis = entity.t1ReachedAtMillis,
                    prevBestPrice = entity.bestPrice?.toDouble(),
                    armedAtMillis = entity.generatedAtMillis,
                    canTrigger = canTriggerNow
                )
                val scale = entity.entryPrice.scale().coerceAtLeast(2)
                val safeStop = if (progress.effectiveStop.isFinite() && progress.effectiveStop > 0.0) {
                    progress.effectiveStop
                } else {
                    stopD
                }
                val nextStopBd = if (safeStop.isFinite()) {
                    BigDecimal.valueOf(safeStop).setScale(scale, java.math.RoundingMode.HALF_UP)
                } else {
                    entity.stopLoss
                }
                val nextBestBd = progress.bestPrice?.takeIf { it.isFinite() }?.let {
                    BigDecimal.valueOf(it).setScale(scale, java.math.RoundingMode.HALF_UP)
                } ?: entity.bestPrice
                val updatedEntity = entity.copy(
                    stopLoss = nextStopBd,
                    initialStopLoss = entity.initialStopLoss ?: entity.stopLoss,
                    triggeredAtMillis = progress.triggeredAtMillis,
                    breakEvenAtMillis = progress.breakEvenAtMillis,
                    t1ReachedAtMillis = progress.t1ReachedAtMillis,
                    bestPrice = nextBestBd
                )

                val hitTarget2 = if (isLong) ltp >= entity.target2 else ltp <= entity.target2
                val hitEffectiveStop = if (isLong) ltp <= nextStopBd else ltp >= nextStopBd
                val outcome = when {
                    hitTarget2 -> SignalOutcome.HIT_T2
                    hitEffectiveStop && progress.t1ReachedAtMillis != null -> SignalOutcome.HIT_T1
                    hitEffectiveStop -> SignalOutcome.HIT_SL
                    else -> null
                }

                if (outcome != null) {
                    archiveSignal(updatedEntity, outcome, ltp, nowMillis)
                    signalDao.deleteById(entity.id)
                    com.example.domain.signal.SignalStopManager.removeMonotonic("signal:${entity.id}")
                    val titlePrefix = if (hitEffectiveStop && progress.t1ReachedAtMillis != null) {
                        "Signal Trail SL Hit (T1 Locked)"
                    } else if (hitEffectiveStop && progress.isStopAtCost) {
                        "Signal Closed at Cost"
                    } else {
                        "Signal ${outcome.label}"
                    }
                    notificationManager.notifySignalEvent(
                        title = "$titlePrefix: ${entity.symbol}",
                        body = "${entity.direction.name} ${entity.strategy.shortLabel} (${entity.timeframe.label}) reached ${RiskMath.formatPrice(ltp, entity.segment)}",
                        cueEvent = AudioCueEvent.SIGNAL_OUTCOME,
                        isOutcome = true
                    )
                } else {
                    val stateChanged = updatedEntity.stopLoss.compareTo(entity.stopLoss) != 0 ||
                        updatedEntity.triggeredAtMillis != entity.triggeredAtMillis ||
                        updatedEntity.breakEvenAtMillis != entity.breakEvenAtMillis ||
                        updatedEntity.t1ReachedAtMillis != entity.t1ReachedAtMillis ||
                        (updatedEntity.bestPrice != null &&
                            (entity.bestPrice == null || updatedEntity.bestPrice.compareTo(entity.bestPrice) != 0))
                    if (stateChanged) {
                        signalDao.upsert(updatedEntity)
                        if (entity.t1ReachedAtMillis == null && updatedEntity.t1ReachedAtMillis != null) {
                            notificationManager.notifySignalEvent(
                                title = "Signal Target 1 Hit — Trail SL (-0.5R): ${entity.symbol}",
                                body = "${entity.direction.name} ${entity.strategy.shortLabel} (${entity.timeframe.label}) • Trailing SL ${RiskMath.formatPrice(nextStopBd, entity.segment)}",
                                cueEvent = AudioCueEvent.SIGNAL_OUTCOME,
                                isOutcome = true
                            )
                        } else if (entity.breakEvenAtMillis == null && updatedEntity.breakEvenAtMillis != null) {
                            notificationManager.notifySignalEvent(
                                title = "SL Moved to Cost: ${entity.symbol}",
                                body = "${entity.direction.name} ${entity.strategy.shortLabel} (${entity.timeframe.label}) reached 50% progress • SL @ ${RiskMath.formatPrice(nextStopBd, entity.segment)}",
                                cueEvent = AudioCueEvent.SIGNAL_OUTCOME,
                                isOutcome = true
                            )
                        }
                    }
                }
            }
        }

        // Upgrade recent T1-hit records to T2-hit if price keeps running to Target 2 within 24h
        if (checkT1) {
            val t1Records = signalRecordDao.getT1HitForSymbol(symbol)
            for (rec in t1Records) {
                if (nowMillis - rec.resolvedAtMillis > 24 * 60 * 60_000L) continue
                if (!MarketClock.isExchangeOpenForSignals(rec.segment, nowMillis, rec.instrumentType)) continue
                val isLong = rec.direction == SignalDirection.LONG
                val hitT2 = if (isLong) ltp >= rec.target2 else ltp <= rec.target2
                if (hitT2) {
                    val pnlPct = computeSignalPnlPercent(rec.entryPrice, ltp, isLong)
                    signalRecordDao.upsert(
                        rec.copy(
                            outcome = SignalOutcome.HIT_T2,
                            resolvedPrice = ltp,
                            pnlPercent = pnlPct,
                            resolvedAtMillis = nowMillis
                        )
                    )
                    notificationManager.notifySignalEvent(
                        title = "Signal Target 2 Hit: ${rec.symbol}",
                        body = "${rec.direction.name} ${rec.strategy.shortLabel} extended to T2 @ ${RiskMath.formatPrice(ltp, rec.segment)}",
                        cueEvent = AudioCueEvent.SIGNAL_OUTCOME,
                        isOutcome = true
                    )
                }
            }
        }
    }

    private suspend fun pruneCorruptedSignals() {
        val all = signalDao.getAllOnce()
        for (s in all) {
            val entry = s.entryPrice.toDouble()
            val sl = s.stopLoss.toDouble()
            if (entry <= 0.0 || sl <= 0.0) {
                signalDao.deleteById(s.id)
                continue
            }
            val riskPct = kotlin.math.abs(entry - sl) / entry
            val maxAllowed = if (s.instrumentType == com.example.domain.model.InstrumentType.OPTIONS) 0.40 else 0.12
            if (riskPct > maxAllowed) {
                signalDao.deleteById(s.id)
            }
        }
    }

    /**
     * Archives expired signals and retires ones whose exchange has since closed.
     *
     * [force] exists because of how often this is reached. It reads the whole signals table twice
     * and runs two market-hours checks per row, and [evaluateSymbol] used to call it
     * unconditionally — so a startup pass over the instrument universe did that once per
     * instrument, and the tick path did it again every [MIN_EVAL_INTERVAL_MS] per ticking symbol.
     * Nothing downstream needs it to be that fresh: [activeSignals] filters expired signals out of
     * what the user sees on its own, and an outcome that resolves on a tick is archived there and
     * then. So the periodic callers coalesce to one pass per [PRUNE_INTERVAL_MS], while the two
     * places a user is waiting on the result — a manual refresh and app start — force it.
     */
    private suspend fun archiveAndPruneExpired(nowMillis: Long, force: Boolean = false) {
        if (!force && nowMillis - lastPruneMillis < PRUNE_INTERVAL_MS) return
        lastPruneMillis = nowMillis
        dismissedSignatures.entries.removeIf { (_, ts) -> nowMillis - ts >= DISMISS_COOLDOWN_MS }
        val expired = signalDao.getExpired(nowMillis)
        for (entity in expired) {
            if (entity.userStatus != "DISMISSED") {
                val ltp = instrumentCache[entity.symbol]?.ltp ?: entity.entryPrice
                archiveSignal(entity, SignalOutcome.EXPIRED, ltp, nowMillis)
            }
        }
        signalDao.deleteExpired(nowMillis)

        // Purge any signal stamped while its exchange was closed (e.g. post-15:30 IST NSE/BSE)
        // and retire stale intraday signals once their exchange closes, while keeping multi-day
        // 4H/1D/1W setups generated during regular market hours.
        val remaining = signalDao.getAllOnce()
        for (entity in remaining) {
            if (!MarketClock.isExchangeOpenForSignals(entity.segment, entity.generatedAtMillis, entity.instrumentType)) {
                signalDao.deleteById(entity.id)
                continue
            }
            val closedNow = !MarketClock.isExchangeOpenForSignals(entity.segment, nowMillis, entity.instrumentType)
            if (closedNow && (entity.triggeredAtMillis == null || entity.timeframe.durationMillis <= Timeframe.H1.durationMillis)) {
                if (entity.userStatus != "DISMISSED") {
                    val ltp = instrumentCache[entity.symbol]?.ltp ?: entity.entryPrice
                    archiveSignal(entity, SignalOutcome.EXPIRED, ltp, nowMillis)
                }
                signalDao.deleteById(entity.id)
                com.example.domain.signal.SignalStopManager.removeMonotonic("signal:${entity.id}")
            }
        }
    }

    private suspend fun archiveSignal(
        entity: SignalEntity,
        outcome: SignalOutcome,
        resolvedPrice: BigDecimal,
        nowMillis: Long
    ) {
        val isLong = entity.direction == SignalDirection.LONG
        val pnlPct = computeSignalPnlPercent(entity.entryPrice, resolvedPrice, isLong)
        signalRecordDao.upsert(
            SignalRecordEntity(
                id = entity.id,
                symbol = entity.symbol,
                segment = entity.segment,
                instrumentType = entity.instrumentType,
                strategy = entity.strategy,
                direction = entity.direction,
                timeframe = entity.timeframe,
                entryPrice = entity.entryPrice,
                stopLoss = entity.stopLoss,
                target1 = entity.target1,
                target2 = entity.target2,
                resolvedPrice = resolvedPrice,
                outcome = outcome,
                pnlPercent = pnlPct,
                confidence = entity.confidence,
                generatedAtMillis = entity.generatedAtMillis,
                resolvedAtMillis = nowMillis
            )
        )
    }

    private fun computeSignalPnlPercent(entry: BigDecimal, exit: BigDecimal, isLong: Boolean): Double {
        if (entry <= BigDecimal.ZERO) return 0.0
        val diff = if (isLong) exit.toDouble() - entry.toDouble() else entry.toDouble() - exit.toDouble()
        return (diff / entry.toDouble()) * 100.0
    }

    suspend fun clearSignalHistory() {
        signalRecordDao.clearAll()
    }

    suspend fun refreshAllSignals() {
        val universe = instrumentDao.getAllOnce().map { it.toDomain() }
        universe.forEach { instrumentCache[it.symbol] = it }
        candleAggregator.warmUpFromDatabaseOrSeed(universe)
        val now = Instant.now()
        archiveAndPruneExpired(now.toEpochMilli(), force = true)
        universe.forEach { evaluateSymbol(it, now) }
    }

    suspend fun acceptSignal(signalId: String) {
        signalDao.updateStatus(signalId, "ACCEPTED")
    }

    suspend fun dismissSignal(signal: TradeSignal) {
        dismissedSignatures[signature(signal)] = System.currentTimeMillis()
        signalDao.updateStatus(signal.id, "DISMISSED")
    }

    suspend fun toggleSaveSignal(signal: TradeSignal, currentlySaved: Boolean) {
        if (currentlySaved) {
            savedSignalDao.remove(signal.id)
        } else {
            savedSignalDao.save(signal.toSavedEntity())
        }
    }

    suspend fun getRecentCandles(symbol: String, timeframe: Timeframe): List<com.example.domain.signal.Candle> {
        return candleAggregator.getCandles(symbol, includeInProgress = true)[timeframe].orEmpty()
    }

    suspend fun loadHistory(
        symbol: String,
        timeframe: Timeframe,
        force: Boolean = false,
        background: Boolean = false
    ): Result<Int> {
        val inst = getInstrumentSnapshot(symbol)
            ?: return Result.failure(IllegalArgumentException("Unknown symbol $symbol"))
        candleAggregator.registerSegment(inst.symbol, inst.segment)
        val key = "$symbol|${timeframe.name}"
        fun fresh() = System.currentTimeMillis() - (historyFetchedAt[key] ?: 0L) < HISTORY_TTL_MS
        if (!force && fresh()) {
            return Result.success(candleAggregator.getCandles(symbol)[timeframe]?.size ?: 0)
        }
        val requestedAt = System.currentTimeMillis()
        return historyLocks.computeIfAbsent(key) { Mutex() }.withLock {
            // Someone else fetched this while we waited for the lock.
            if ((historyFetchedAt[key] ?: 0L) >= requestedAt || (!force && fresh())) {
                return@withLock Result.success(candleAggregator.getCandles(symbol)[timeframe]?.size ?: 0)
            }
            historicalCandles.fetch(inst, timeframe, background = background).map { candles ->
                if (candles.isNotEmpty()) {
                    candleAggregator.seedHistory(symbol, timeframe, candles)
                    candleAggregator.markRealHistory(symbol, timeframe)
                }
                historyFetchedAt[key] = System.currentTimeMillis()
                candles.size
            }
        }
    }

    /**
     * Checks for missing session-valid candle ranges for [symbol]/[timeframe] over the last
     * [lookbackHours] and backfills them from the historical API without deleting valid bars.
     */
    suspend fun backfillGaps(
        symbol: String,
        timeframe: Timeframe,
        lookbackHours: Long = DEFAULT_GAP_LOOKBACK_HOURS,
        background: Boolean = false
    ): Result<Int> {
        val inst = getInstrumentSnapshot(symbol)
            ?: return Result.failure(IllegalArgumentException("Unknown symbol $symbol"))
        candleAggregator.registerSegment(inst.symbol, inst.segment)
        candleAggregator.registerInstrumentType(inst.symbol, inst.type)
        val nowMillis = System.currentTimeMillis()
        val fromMillis = nowMillis - lookbackHours * 3_600_000L
        val gaps = candleAggregator.detectMissingRanges(symbol, timeframe, fromMillis, nowMillis)
        if (gaps.isEmpty()) return Result.success(0)
        var filled = 0
        for (gap in gaps.takeLast(3)) {
            val res = historicalCandles.fetchRange(
                instrument = inst,
                tf = timeframe,
                fromMillis = (gap.fromMillis - timeframe.durationMillis).coerceAtLeast(0L),
                toMillis = gap.toMillis.coerceAtMost(nowMillis),
                background = background
            )
            res.onSuccess { candles ->
                if (candles.isNotEmpty()) {
                    candleAggregator.mergeBackfilledCandles(symbol, timeframe, candles, nowMillis)
                    candleAggregator.markRealHistory(symbol, timeframe)
                    filled += candles.size
                }
            }.onFailure { err ->
                android.util.Log.w("SignalRepository", "Gap backfill failed for $symbol ${timeframe.label}: ${err.message}")
            }
        }
        return Result.success(filled)
    }

    fun hasRealHistory(symbol: String, timeframe: Timeframe): Boolean =
        candleAggregator.hasRealHistory(symbol, timeframe)

    private suspend fun backfillHistory(universe: List<Instrument>) {
        universe.forEach { inst ->
            var anyLoaded = false
            for (tf in BACKFILL_TIMEFRAMES) {
                val res = loadHistory(inst.symbol, tf, background = true)
                if (res.isFailure) break
                if ((res.getOrNull() ?: 0) > 0) anyLoaded = true
                delay(BACKFILL_THROTTLE_MS)
            }
            if (anyLoaded) {
                evaluateSymbol(instrumentCache[inst.symbol] ?: inst, Instant.now())
            }
        }
    }

    fun getCandlesByTimeframe(symbol: String): Map<Timeframe, List<com.example.domain.signal.Candle>> =
        candleAggregator.getCandles(symbol, includeInProgress = false)

    suspend fun getInstrumentSnapshot(symbol: String): Instrument? {
        return instrumentCache[symbol] ?: instrumentDao.getBySymbol(symbol)?.toDomain()?.also {
            instrumentCache[it.symbol] = it
        }
    }

    private suspend fun evaluateSymbol(instrument: Instrument, now: Instant) {
        val nowMillis = now.toEpochMilli()
        archiveAndPruneExpired(nowMillis)
        if (!MarketClock.isExchangeOpenForSignals(instrument.segment, nowMillis, instrument.type)) return
        // Stale or disk-reloaded prices never arm or trigger new signals.
        if (!marketDataRepository.getPriceFreshness(instrument.symbol, instrument.segment, instrument.type, nowMillis).isActionable) return
        val candlesByTf = candleAggregator.getCandles(instrument.symbol, includeInProgress = false)
        val context = SignalContext(
            symbol = instrument.symbol,
            segment = instrument.segment,
            candlesByTimeframe = candlesByTf,
            currentLtp = instrument.ltp,
            now = now,
            instrumentType = instrument.type,
            astroFilterConfig = _astroFilterConfig.value,
            calibrationConfig = _calibrationConfig.value,
            rsiFilterConfig = _rsiFilterConfig.value,
            realHistory = Timeframe.entries.filter { candleAggregator.hasRealHistory(instrument.symbol, it) }.toSet()
        )
        val generated = signalEngine.evaluate(context)
        if (generated.isEmpty()) return

        val existingIds = signalDao.getActiveForSymbol(instrument.symbol).map { it.id }.toSet()
        generated.forEach { rawSig ->
            val sig = rawSig.copy(instrumentType = instrument.type)
            val dismissedAt = dismissedSignatures[signature(sig)]
            val suppressed = dismissedAt != null && (now.toEpochMilli() - dismissedAt) < DISMISS_COOLDOWN_MS
            if (!suppressed) {
                signalDao.replacePreviousActive(sig.symbol, sig.strategy, sig.id)
                signalDao.upsert(sig.toEntity("ACTIVE"))
                if (sig.id !in existingIds && sig.confidence.rank >= SignalConfidence.MEDIUM.rank) {
                    val winProb = SignalProbabilityCalculator.estimate(sig)
                    notificationManager.notifySignalEvent(
                        title = "New ${sig.direction.name} Signal ($winProb% Win): ${sig.symbol}",
                        body = "${sig.strategy.shortLabel} (${sig.timeframe.label}) • Entry ${RiskMath.formatPrice(sig.entryPrice, sig.segment)} • T1 ${RiskMath.formatPrice(sig.target1, sig.segment)} • SL ${RiskMath.formatPrice(sig.stopLoss, sig.segment)}",
                        cueEvent = AudioCueEvent.HIGH_PROB_SIGNAL,
                        winProbabilityPercent = winProb,
                        isOutcome = false
                    )
                }
            }
        }
    }

    private fun signature(signal: TradeSignal): String =
        "${signal.symbol}|${signal.strategy.name}|${signal.direction.name}"

    private fun extractSniperConfidenceScore(reasons: List<String>): Int? {
        for (reason in reasons) {
            val match = SNIPER_SCORE_REGEX.find(reason)
            if (match != null) {
                return match.groupValues[1].toIntOrNull()
            }
        }
        return null
    }

    companion object {
        /**
         * Compiled once, not once per signal.
         *
         * [extractSniperConfidenceScore] is called for every signal in every emission of
         * [activeSignals], and that flow re-emits on each signal write, on each saved-signal
         * change, and unconditionally every 30 seconds from [expiryClock]. Building the Pattern
         * inside the function meant recompiling this regex tens of times per emission to read a
         * number out of a string.
         */
        private val SNIPER_SCORE_REGEX = Regex("""Confidence Score:\s*(\d{2,3})/100""")

        private const val MIN_EVAL_INTERVAL_MS = 3_000L
        private const val PRUNE_INTERVAL_MS = 30_000L
        private const val DISMISS_COOLDOWN_MS = 15 * 60_000L
        private const val HISTORY_TTL_MS = 5 * 60_000L
        private const val DEFAULT_GAP_LOOKBACK_HOURS = 96L
        private const val BACKFILL_THROTTLE_MS = 400L
        private val RECONNECT_BACKFILL_TIMEFRAMES = listOf(Timeframe.M1, Timeframe.M5, Timeframe.M15)
        private val BACKFILL_TIMEFRAMES = listOf(
            Timeframe.M1, Timeframe.M3, Timeframe.M5, Timeframe.M15,
            Timeframe.H1, Timeframe.H4, Timeframe.D1, Timeframe.W1
        )
    }
}
