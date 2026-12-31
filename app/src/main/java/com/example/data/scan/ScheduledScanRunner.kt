package com.example.data.scan

import com.example.data.alerts.AlertScannerService
import com.example.data.notifications.TradeNotificationManager
import com.example.data.pattern.PatternSignalService
import com.example.data.repository.MarketDataRepository
import com.example.data.score.OptionScoreService
import com.example.data.signal.CandleAggregator
import com.example.data.strategy.GammaBlastCoordinator
import com.example.data.strategy.MicroSlCoordinator
import com.example.domain.analysis.SessionCalendar
import com.example.domain.calendar.EconomicCalendarRepository
import com.example.domain.calendar.EconomicEvent
import com.example.domain.calendar.EventRiskWindow
import com.example.domain.engine.MarketClock
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.options.ChainRefreshPlan
import com.example.domain.options.FootprintOptionStrikeMapper
import com.example.domain.options.FootprintOptionStyle
import com.example.domain.options.OptionChainEligibility
import com.example.domain.pattern.OptionScalpDetectorShared
import com.example.domain.pattern.PatternSignal
import com.example.domain.pattern.PatternType
import com.example.domain.pattern.TradeSide
import com.example.domain.pattern.WhaleOrderflowDetectorShared
import com.example.domain.scalp.OptionScalpEngine
import com.example.domain.scan.ScanSchedule
import com.example.domain.scan.ScanUniverse
import com.example.domain.score.ChainSetupScope
import com.example.domain.score.ChainTierProposals
import com.example.domain.score.CompositeScore
import com.example.domain.score.LiqDeltaSetupScope
import com.example.domain.score.OptionScalpSetupScope
import com.example.domain.score.SetupProposals
import com.example.domain.score.SetupTier
import com.example.domain.score.SetupTracker
import com.example.domain.score.TierPolicies
import com.example.domain.score.WhaleFootprintSetupScope
import com.example.domain.signal.Candle
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Performs one scheduled scan: resolve the universe, evaluate the pattern detectors over it, run
 * the alert rules, follow everything already armed, and raise a pop-up for anything new.
 *
 * Deliberately built on [PatternSignalService] and [AlertScannerService] rather than re-running
 * detectors itself. Both already own deduplication, feed-health gating and persistence; a second
 * evaluation path would duplicate the first and drift from it.
 */
@Singleton
class ScheduledScanRunner @Inject constructor(
    private val patternSignalService: PatternSignalService,
    private val alertScannerService: AlertScannerService,
    private val marketDataRepository: MarketDataRepository,
    private val notificationManager: TradeNotificationManager,
    private val candleAggregator: CandleAggregator,
    private val setupTracker: SetupTrackerRepository,
    private val optionScoreService: OptionScoreService,
    private val economicCalendar: EconomicCalendarRepository,
    private val microSlCoordinator: MicroSlCoordinator,
    private val gammaBlastCoordinator: GammaBlastCoordinator
) {

    private val cycle = AtomicLong(0L)
    private val lastFullScanAtMillis = AtomicLong(0L)
    private val notified = LinkedHashSet<String>()
    private val scanMutex = Mutex()
    private val trackerMutex = Mutex()
    private val liveBridgeStarted = AtomicBoolean(false)

    /** What one scan did, for logging and for the service's status line. */
    data class ScanOutcome(
        val cycle: Long,
        val symbolsScanned: Int,
        val setupsFound: Int,
        val alertsFired: Int,
        /** Setups armed, triggered, advanced or closed on this run. */
        val setupsTracked: Int = 0,
        /** Option chains refreshed and scored on this run. */
        val chainsScored: Int = 0,
        val skipped: Boolean = false,
        /** Actionable broker/network error surfaced when option-chain scoring yields 0 results. */
        val errorMessage: String? = null
    )

    /**
     * Subscribes to live closed-candle pattern batches AND runs a resilient in-process live
     * tracker loop so both Signals -> Setups and Data Dash continuously arm setups into Open,
     * trigger WAITING -> ACTIVE, trail stops, and close setups into Journal even when Android
     * restricts background foreground services or only 24/7 markets (Crypto) are open.
     */
    fun startLiveBridge(scope: CoroutineScope) {
        if (!liveBridgeStarted.compareAndSet(false, true)) return
        scope.launch {
            patternSignalService.emittedBatches.collect { batch ->
                if (batch.isEmpty()) return@collect
                ingestLiveSignals(batch)
            }
        }
        scope.launch {
            delay(LIVE_TRACKER_INITIAL_DELAY_MILLIS)
            while (true) {
                val nowMs = System.currentTimeMillis()
                runCatching { syncLiveTrackerNow(nowMs) }
                runCatching { microSlCoordinator.syncBackgroundIfEnabled(nowMs) }
                runCatching { gammaBlastCoordinator.syncBackgroundIfEnabled(nowMs) }
                val cadenceMs = ScanSchedule.CADENCE_MINUTES * 60_000L
                if (ScanSchedule.shouldScan(nowMs) && nowMs - lastFullScanAtMillis.get() >= cadenceMs) {
                    runCatching { runOnce(nowMs) }
                }
                delay(LIVE_TRACKER_POLL_MILLIS)
            }
        }
    }

    /**
     * Synchronizes all currently open setups (both Pattern Setups and Data Dash option-chain
     * setups) AND all fresh stored signals/chain reads against live prices immediately, advancing
     * WAITING -> ACTIVE -> AT_T1 -> AT_T2 -> CLOSED (Journal) and arming eligible setups.
     */
    suspend fun syncLiveTrackerNow(nowMillis: Long = System.currentTimeMillis()): Int {
        val instruments = runCatching {
            marketDataRepository.instruments.first()
        }.getOrDefault(emptyList())
        val quotesMap = instruments.associateBy { it.symbol.uppercase(Locale.US) }
        val instrumentSegments = instruments.associate { it.symbol.uppercase(Locale.US) to it.segment }

        val openSetups = runCatching { setupTracker.openSetups.first() }.getOrDefault(emptyList())
        val storedSignalsBySymbol = runCatching {
            patternSignalService.signals.first().groupBy { it.symbol.uppercase(Locale.US) }
        }.getOrDefault(emptyMap())
        val freshScores = freshStoredScores(nowMillis)
        val calendar = runCatching { economicCalendar.events.first() }.getOrDefault(emptyList())

        var totalTracked = 0

        // 1. Pattern Setups (Signals -> Setups): track every symbol with an open setup OR stored signal.
        val storedPatternBySymbol = storedSignalsBySymbol
            .mapValues { (_, list) ->
                list.filter {
                    it.patternType != PatternType.LIQUIDITY_DELTA_HTF &&
                        !WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) &&
                        !OptionScalpDetectorShared.isOptionScalpPattern(it.patternType)
                }
            }
            .filterValues { it.isNotEmpty() }
        val storedLiqDeltaBySymbol = storedSignalsBySymbol
            .mapValues { (_, list) -> list.filter { it.patternType == PatternType.LIQUIDITY_DELTA_HTF } }
            .filterValues { it.isNotEmpty() }
        val storedWhaleBySymbol = storedSignalsBySymbol
            .mapValues { (_, list) ->
                list.filter { WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) }
            }
            .filterValues { it.isNotEmpty() }
        val storedOptionScalpBySymbol = storedSignalsBySymbol
            .mapValues { (_, list) ->
                list.filter { OptionScalpDetectorShared.isOptionScalpPattern(it.patternType) }
            }
            .filterValues { it.isNotEmpty() }

        val openPatternByKey = openSetups
            .filter {
                !ChainSetupScope.isChainSetup(it) &&
                    !LiqDeltaSetupScope.isLiqDeltaSetup(it) &&
                    !WhaleFootprintSetupScope.isWhaleFootprintSetup(it) &&
                    !OptionScalpSetupScope.isOptionScalpSetup(it)
            }
            .groupBy { it.symbol.uppercase(Locale.US) }
        val patternSymbolByKey = LinkedHashMap<String, String>()
        for ((key, list) in openPatternByKey) {
            patternSymbolByKey[key] = list.first().symbol
        }
        for ((key, list) in storedPatternBySymbol) {
            if (key !in patternSymbolByKey) {
                patternSymbolByKey[key] = list.first().symbol
            }
        }

        for ((key, symbol) in patternSymbolByKey) {
            val openForSymbol = openPatternByKey[key].orEmpty()
            val stored = storedPatternBySymbol[key].orEmpty()
            val segment = instrumentSegments[key]
                ?: stored.firstOrNull()?.segment
                ?: ScanUniverse.defaultSegment(symbol)
            val isOpenForSignals = MarketClock.isExchangeOpenForSignals(segment, nowMillis)
            if (!isOpenForSignals && openForSymbol.isEmpty()) continue

            val activeSignals = if (isOpenForSignals) {
                mergeActiveSignals(
                    freshlyEmitted = emptyList(),
                    stored = stored,
                    segment = segment,
                    nowMillis = nowMillis
                )
            } else {
                emptyList()
            }
            if (activeSignals.isEmpty() && openForSymbol.isEmpty()) continue

            totalTracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = symbol,
                    segment = segment,
                    signals = activeSignals,
                    nowMillis = nowMillis,
                    score = scoreFor(symbol, freshScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    fallbackSpot = openForSymbol.firstOrNull()?.trigger
                )
            }
        }

        // 1b. Liquidity Delta + HTF Setups (LIQDELTA:): isolated lifecycle matching Setups.
        val openLiqDeltaByKey = openSetups
            .filter { LiqDeltaSetupScope.isLiqDeltaSetup(it) }
            .groupBy { LiqDeltaSetupScope.displaySymbol(it.symbol).uppercase(Locale.US) }
        val liqDeltaSymbolByKey = LinkedHashMap<String, String>()
        for ((key, list) in openLiqDeltaByKey) {
            liqDeltaSymbolByKey[key] = LiqDeltaSetupScope.displaySymbol(list.first().symbol)
        }
        for ((key, list) in storedLiqDeltaBySymbol) {
            if (key !in liqDeltaSymbolByKey) {
                liqDeltaSymbolByKey[key] = list.first().symbol
            }
        }

        for ((key, symbol) in liqDeltaSymbolByKey) {
            val openForSymbol = openLiqDeltaByKey[key].orEmpty()
            val stored = storedLiqDeltaBySymbol[key].orEmpty()
            val segment = instrumentSegments[key]
                ?: stored.firstOrNull()?.segment
                ?: ScanUniverse.defaultSegment(symbol)
            val isOpenForSignals = MarketClock.isExchangeOpenForSignals(segment, nowMillis)
            if (!isOpenForSignals && openForSymbol.isEmpty()) continue

            val activeSignals = if (isOpenForSignals) {
                mergeActiveSignals(
                    freshlyEmitted = emptyList(),
                    stored = stored,
                    segment = segment,
                    nowMillis = nowMillis
                )
            } else {
                emptyList()
            }
            if (activeSignals.isEmpty() && openForSymbol.isEmpty()) continue

            totalTracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = symbol,
                    segment = segment,
                    signals = activeSignals,
                    nowMillis = nowMillis,
                    score = scoreFor(symbol, freshScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    fallbackSpot = openForSymbol.firstOrNull()?.trigger,
                    trackerKey = LiqDeltaSetupScope.trackerKey(symbol)
                )
            }
        }

        // 1c. Volume Footprint Whale Pivot & Delta Flip Setups (WHALEFP:): isolated lifecycle.
        val openWhaleByKey = openSetups
            .filter { WhaleFootprintSetupScope.isWhaleFootprintSetup(it) }
            .groupBy { WhaleFootprintSetupScope.displaySymbol(it.symbol).uppercase(Locale.US) }
        val whaleSymbolByKey = LinkedHashMap<String, String>()
        for ((key, list) in openWhaleByKey) {
            whaleSymbolByKey[key] = WhaleFootprintSetupScope.displaySymbol(list.first().symbol)
        }
        for ((key, list) in storedWhaleBySymbol) {
            if (key !in whaleSymbolByKey) {
                whaleSymbolByKey[key] = list.first().symbol
            }
        }
        for ((key, symbol) in whaleSymbolByKey) {
            val openForSymbol = openWhaleByKey[key].orEmpty()
            val stored = storedWhaleBySymbol[key].orEmpty()
            val segment = instrumentSegments[key]
                ?: stored.firstOrNull()?.segment
                ?: ScanUniverse.defaultSegment(symbol)
            val isOpenForSignals = MarketClock.isExchangeOpenForSignals(segment, nowMillis)
            if (!isOpenForSignals && openForSymbol.isEmpty()) continue

            val activeSignals = if (isOpenForSignals) {
                mergeActiveSignals(
                    freshlyEmitted = emptyList(),
                    stored = stored,
                    segment = segment,
                    nowMillis = nowMillis
                )
            } else {
                emptyList()
            }
            if (activeSignals.isEmpty() && openForSymbol.isEmpty()) continue

            totalTracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = symbol,
                    segment = segment,
                    signals = activeSignals,
                    nowMillis = nowMillis,
                    score = scoreFor(symbol, freshScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    fallbackSpot = openForSymbol.firstOrNull()?.trigger,
                    trackerKey = WhaleFootprintSetupScope.trackerKey(symbol)
                )
            }
        }

        // 1d. Option Scalper Setups (OPTSCALP:): VWAP+9/21+RSI5 & 11 EMA+Pivot isolated lifecycle.
        val openOptionScalpByKey = openSetups
            .filter { OptionScalpSetupScope.isOptionScalpSetup(it) }
            .groupBy { OptionScalpSetupScope.displaySymbol(it.symbol).uppercase(Locale.US) }
        val optionScalpSymbolByKey = LinkedHashMap<String, String>()
        for ((key, list) in openOptionScalpByKey) {
            optionScalpSymbolByKey[key] = OptionScalpSetupScope.displaySymbol(list.first().symbol)
        }
        for ((key, list) in storedOptionScalpBySymbol) {
            if (key !in optionScalpSymbolByKey) {
                optionScalpSymbolByKey[key] = list.first().symbol
            }
        }
        for ((key, symbol) in optionScalpSymbolByKey) {
            val openForSymbol = openOptionScalpByKey[key].orEmpty()
            val stored = storedOptionScalpBySymbol[key].orEmpty()
            val segment = instrumentSegments[key]
                ?: stored.firstOrNull()?.segment
                ?: ScanUniverse.defaultSegment(symbol)
            val isOpenForSignals = MarketClock.isExchangeOpenForSignals(segment, nowMillis)
            if (!isOpenForSignals && openForSymbol.isEmpty()) continue
            val activeSignals = if (isOpenForSignals) {
                mergeActiveSignals(emptyList(), stored, segment, nowMillis)
            } else {
                emptyList()
            }
            if (activeSignals.isEmpty() && openForSymbol.isEmpty()) continue
            totalTracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = symbol,
                    segment = segment,
                    signals = activeSignals,
                    nowMillis = nowMillis,
                    score = scoreFor(symbol, freshScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    fallbackSpot = openForSymbol.firstOrNull()?.trigger,
                    trackerKey = OptionScalpSetupScope.trackerKey(symbol)
                )
            }
        }

        // 2. Data Dash Chain Setups (CHAIN:): track every underlying with an open chain setup OR fresh score.
        val openChainByKey = openSetups
            .filter { ChainSetupScope.isChainSetup(it) }
            .groupBy { ChainSetupScope.displaySymbol(it.symbol).uppercase(Locale.US) }
        val freshScoreByKey = freshScores.entries.associate { it.key.uppercase(Locale.US) to it.value }
        val chainUnderlyingByKey = LinkedHashMap<String, String>()
        for ((key, list) in openChainByKey) {
            chainUnderlyingByKey[key] = ChainSetupScope.displaySymbol(list.first().symbol)
        }
        for (underlying in freshScores.keys) {
            val key = underlying.uppercase(Locale.US)
            if (key !in chainUnderlyingByKey) {
                chainUnderlyingByKey[key] = underlying
            }
        }

        for ((key, underlying) in chainUnderlyingByKey) {
            val openForUnderlying = openChainByKey[key].orEmpty()
            val segment = instrumentSegments[key] ?: optionScoreService.segmentFor(underlying)
            val isOpenForSignals = MarketClock.isExchangeOpenForSignals(segment, nowMillis)
            val chainScore = if (isOpenForSignals) freshScoreByKey[key] else null
            if (chainScore == null && openForUnderlying.isEmpty()) continue

            totalTracked += trackerMutex.withLock {
                trackChainUnderlying(
                    underlying = underlying,
                    segment = segment,
                    nowMillis = nowMillis,
                    score = chainScore,
                    calendar = calendar,
                    quotesMap = quotesMap,
                    fallbackSpot = openForUnderlying.firstOrNull()?.trigger
                )
            }
        }

        return totalTracked
    }

    /**
     * Forwards a live signal batch into the setup tracker for every segment currently open for
     * signals (including NSE, BSE, MCX, US_STOCK, FOREX, and 24/7 CRYPTO), while keeping closed
     * exchanges strictly quiet.
     */
    suspend fun ingestLiveSignals(
        signals: List<PatternSignal>,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val eligible = signals.filter { MarketClock.isExchangeOpenForSignals(it.segment, nowMillis) }
        if (eligible.isEmpty()) return 0

        val instruments = runCatching {
            marketDataRepository.instruments.first()
        }.getOrDefault(emptyList())
        val quotesMap = instruments.associateBy { it.symbol.uppercase(Locale.US) }
        val storedScores = freshStoredScores(nowMillis)
        val calendar = runCatching { economicCalendar.events.first() }.getOrDefault(emptyList())
        val allStoredBySymbol = runCatching {
            patternSignalService.signals.first().groupBy { it.symbol.uppercase(Locale.US) }
        }.getOrDefault(emptyMap())

        var totalTracked = 0
        val liqDeltaEligible = eligible.filter { it.patternType == PatternType.LIQUIDITY_DELTA_HTF }
        val whaleEligible = eligible.filter { WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) }
        val optionScalpEligible = eligible.filter { OptionScalpDetectorShared.isOptionScalpPattern(it.patternType) }
        val patternEligible = eligible.filter {
            it.patternType != PatternType.LIQUIDITY_DELTA_HTF &&
                !WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) &&
                !OptionScalpDetectorShared.isOptionScalpPattern(it.patternType)
        }
        for ((symbolKey, batchForSymbol) in patternEligible.groupBy { it.symbol.uppercase(Locale.US) }) {
            val sample = batchForSymbol.first()
            val storedNonScoped = allStoredBySymbol[symbolKey]
                .orEmpty()
                .filter {
                    it.patternType != PatternType.LIQUIDITY_DELTA_HTF &&
                        !WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) &&
                        !OptionScalpDetectorShared.isOptionScalpPattern(it.patternType)
                }
            val merged = mergeActiveSignals(
                freshlyEmitted = batchForSymbol,
                stored = storedNonScoped,
                segment = sample.segment,
                nowMillis = nowMillis
            )
            totalTracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = sample.symbol,
                    segment = sample.segment,
                    signals = merged,
                    nowMillis = nowMillis,
                    score = scoreFor(sample.symbol, storedScores),
                    calendar = calendar,
                    quotesMap = quotesMap
                )
            }
        }
        for ((symbolKey, batchForSymbol) in liqDeltaEligible.groupBy { it.symbol.uppercase(Locale.US) }) {
            val sample = batchForSymbol.first()
            val storedLiq = allStoredBySymbol[symbolKey]
                .orEmpty()
                .filter { it.patternType == PatternType.LIQUIDITY_DELTA_HTF }
            val merged = mergeActiveSignals(
                freshlyEmitted = batchForSymbol,
                stored = storedLiq,
                segment = sample.segment,
                nowMillis = nowMillis
            )
            totalTracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = sample.symbol,
                    segment = sample.segment,
                    signals = merged,
                    nowMillis = nowMillis,
                    score = scoreFor(sample.symbol, storedScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    trackerKey = LiqDeltaSetupScope.trackerKey(sample.symbol)
                )
            }
        }
        for ((symbolKey, batchForSymbol) in whaleEligible.groupBy { it.symbol.uppercase(Locale.US) }) {
            val sample = batchForSymbol.first()
            val storedWhale = allStoredBySymbol[symbolKey]
                .orEmpty()
                .filter { WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) }
            val merged = mergeActiveSignals(
                freshlyEmitted = batchForSymbol,
                stored = storedWhale,
                segment = sample.segment,
                nowMillis = nowMillis
            )
            totalTracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = sample.symbol,
                    segment = sample.segment,
                    signals = merged,
                    nowMillis = nowMillis,
                    score = scoreFor(sample.symbol, storedScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    trackerKey = WhaleFootprintSetupScope.trackerKey(sample.symbol)
                )
            }
            // Immediately notify on live closed-candle Whale Pivot & rapid Cumulative Delta (CVD) Flips.
            for (sig in batchForSymbol) {
                if (!markNotified(sig)) continue
                runCatching {
                    notificationManager.notifySetup(
                        title = titleFor(sig),
                        body = bodyFor(sig),
                        confidencePercent = sig.confidenceScore
                    )
                }
            }
        }
        for ((symbolKey, batchForSymbol) in optionScalpEligible.groupBy { it.symbol.uppercase(Locale.US) }) {
            val sample = batchForSymbol.first()
            val storedScalp = allStoredBySymbol[symbolKey]
                .orEmpty()
                .filter { OptionScalpDetectorShared.isOptionScalpPattern(it.patternType) }
            val merged = mergeActiveSignals(
                freshlyEmitted = batchForSymbol,
                stored = storedScalp,
                segment = sample.segment,
                nowMillis = nowMillis
            )
            totalTracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = sample.symbol,
                    segment = sample.segment,
                    signals = merged,
                    nowMillis = nowMillis,
                    score = scoreFor(sample.symbol, storedScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    trackerKey = OptionScalpSetupScope.trackerKey(sample.symbol)
                )
            }
            for (sig in batchForSymbol) {
                if (!markNotified(sig)) continue
                runCatching {
                    notificationManager.notifySetup(
                        title = titleFor(sig),
                        body = bodyFor(sig),
                        confidencePercent = sig.confidenceScore
                    )
                }
            }
        }
        return totalTracked
    }

    /** On-demand scan triggered from Data Dash; uses a priority chain budget and hard timeouts. */
    suspend fun runManualScan(nowMillis: Long = System.currentTimeMillis()): ScanOutcome =
        runOnce(nowMillis = nowMillis, isManual = true)

    /**
     * Runs a scan if any scheduled market is open.
     *
     * Returns a skipped outcome outside market hours rather than scanning anyway: evaluating stale
     * candles produces setups against prices nobody can trade.
     *
     * Uses [scanMutex] so background schedulers (`MarketScanService`, `startLiveBridge`,
     * `MarketScanWorker`) never overlap and contend on Angel One's per-second rate gates.
     */
    suspend fun runOnce(
        nowMillis: Long = System.currentTimeMillis(),
        isManual: Boolean = false
    ): ScanOutcome {
        if (!isManual) {
            if (!scanMutex.tryLock()) {
                return ScanOutcome(
                    cycle = cycle.get(),
                    symbolsScanned = 0,
                    setupsFound = 0,
                    alertsFired = 0,
                    skipped = true
                )
            }
            return try {
                executeScan(nowMillis = nowMillis, isManual = false)
            } finally {
                scanMutex.unlock()
            }
        }

        val acquired = withTimeoutOrNull(MANUAL_LOCK_WAIT_MILLIS) {
            scanMutex.lock()
            true
        } == true

        if (acquired) {
            return try {
                executeScan(nowMillis = nowMillis, isManual = true)
            } finally {
                scanMutex.unlock()
            }
        }

        // A background scan is already running on a slow network; do not block the UI waiting on it.
        // Run a fast priority chain refresh + live tracker sync immediately.
        val openSegments = ScanSchedule.openSegments(nowMillis).toSet()
        if (openSegments.isEmpty()) {
            return ScanOutcome(cycle.get(), symbolsScanned = 0, setupsFound = 0, alertsFired = 0, skipped = true)
        }
        val n = cycle.incrementAndGet()
        val instruments = runCatching { marketDataRepository.instruments.first() }.getOrDefault(emptyList())
        val watchlist = instruments.map { it.symbol }
        val (chainScores, chainError) = refreshOptionChainsBounded(
            cycle = n,
            watchlist = watchlist,
            openSegments = openSegments,
            nowMillis = nowMillis,
            isManual = true
        )
        val tracked = runCatching { syncLiveTrackerNow(nowMillis) }.getOrDefault(0)
        return ScanOutcome(
            cycle = n,
            symbolsScanned = 0,
            setupsFound = 0,
            alertsFired = 0,
            setupsTracked = tracked,
            chainsScored = chainScores.size,
            errorMessage = if (chainScores.isEmpty()) chainError else null
        )
    }

    private suspend fun refreshOptionChainsBounded(
        cycle: Long,
        watchlist: List<String>,
        openSegments: Set<MarketSegment>,
        nowMillis: Long,
        isManual: Boolean
    ): Pair<Map<String, CompositeScore>, String?> {
        if (!shouldRefreshIndianOptionChains(openSegments)) {
            return emptyMap<String, CompositeScore>() to
                "Indian option markets (NSE/BSE/MCX) are closed right now — showing latest stored scores."
        }
        val callBudget = if (isManual) MANUAL_SCAN_CALL_BUDGET else ChainRefreshPlan.DEFAULT_CALL_BUDGET
        val timeoutMs = if (isManual) MANUAL_CHAIN_SCAN_TIMEOUT_MILLIS else BACKGROUND_CHAIN_SCAN_TIMEOUT_MILLIS
        return try {
            val cycleResult = withTimeoutOrNull(timeoutMs) {
                optionScoreService.refreshCycle(
                    cycle = cycle,
                    watchlistSymbols = watchlist,
                    callBudget = callBudget,
                    nowMillis = nowMillis
                )
            }
            if (cycleResult == null) {
                emptyMap<String, CompositeScore>() to
                    "Angel One option-chain scan timed out on slow mobile network"
            } else {
                cycleResult.scored to cycleResult.lastFailureReason
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            emptyMap<String, CompositeScore>() to
                (t.message?.takeIf { it.isNotBlank() } ?: "Angel One option-chain scan failed")
        }
    }

    private suspend fun executeScan(nowMillis: Long, isManual: Boolean): ScanOutcome {
        val n = cycle.incrementAndGet()
        val openSegments = ScanSchedule.openSegments(nowMillis).toSet()
        if (openSegments.isEmpty()) {
            return ScanOutcome(n, symbolsScanned = 0, setupsFound = 0, alertsFired = 0, skipped = true)
        }
        lastFullScanAtMillis.set(nowMillis)

        val instruments = runCatching {
            marketDataRepository.instruments.first()
        }.getOrDefault(emptyList())
        val quotesMap = instruments.associateBy { it.symbol.uppercase(Locale.US) }
        val watchlist = instruments.map { it.symbol }
        val instrumentSegments = instruments.associate { it.symbol.uppercase(Locale.US) to it.segment }

        // The equity tier comes from the broker's scrip master — every stock with option contracts
        // — rather than a hand-maintained large-cap list. F&O membership is the liquidity filter a
        // scanner actually wants, and it is restated by a file the app already downloads daily.
        val foStocks = runCatching { optionScoreService.candidates(watchlist).rotating }
            .getOrDefault(emptyList())
        // Three tiers, not one rotation. The indices and the user's own watchlist are scanned
        // every cycle; the large-cap core sweeps in three cycles; the rest of the F&O universe
        // sweeps slowly behind them. Under the previous flat rotation a watchlist symbol and the
        // 180th F&O stock shared one queue, so a name the user had explicitly added was looked at
        // roughly every 105 minutes — twice a session, which is not tracking it.
        val tiers = ScanUniverse.tiers(watchlist, foStocks)
        val slice = ScanUniverse.slice(tiers, n)

        // Score Indian option chains whenever NSE, BSE, or MCX is open.
        // OptionScoreService.refreshCycle filters each underlying by its own exchange session
        // (via ChainRefreshPlan's isTradeable gate), so closed NSE/BSE chains are skipped during
        // MCX evening hours while live MCX commodity chains continue refreshing and scoring.
        val (chainScores, chainError) = refreshOptionChainsBounded(
            cycle = n,
            watchlist = watchlist,
            openSegments = openSegments,
            nowMillis = nowMillis,
            isManual = isManual
        )

        // Fall back to previously stored chain scores when a rotating symbol was not refreshed
        // during this cycle, so setups keep their latest option-chain context -- but only while
        // that context is still worth something. See [freshStoredScores].
        val effectiveScores = freshStoredScores(nowMillis) + chainScores

        // The calendar is refreshed here rather than on its own timer: this is the only place that
        // already runs on a market-hours clock. The repository enforces its own six-hour minimum
        // interval, so the five-minute cadence does not become five-minute polling of a feed that
        // rate-limits.
        runCatching {
            withTimeoutOrNull(CALENDAR_REFRESH_TIMEOUT_MILLIS) {
                economicCalendar.refresh(nowMillis = nowMillis)
            }
        }
        val calendar = runCatching { economicCalendar.events.first() }.getOrDefault(emptyList())

        // Snapshot persisted pattern signals once per cycle so signals previously emitted by the
        // live closed-candle listener (and deduplicated by PatternSignalEngine on later runs)
        // continue feeding SetupTracker's multi-run confirmation streaks for INTRADAY and TRADE.
        val storedSignalsBySymbol = runCatching {
            patternSignalService.signals.first().groupBy { it.symbol.uppercase(Locale.US) }
        }.getOrDefault(emptyMap())
        val openSetups = runCatching { setupTracker.openSetups.first() }.getOrDefault(emptyList())

        val found = mutableListOf<PatternSignal>()
        var tracked = 0
        var scannedCount = 0
        val trackedPatternKeys = mutableSetOf<String>()
        val trackedLiqDeltaKeys = mutableSetOf<String>()
        val trackedWhaleKeys = mutableSetOf<String>()
        val trackedOptionScalpKeys = mutableSetOf<String>()
        val storedPatternBySymbol = storedSignalsBySymbol
            .mapValues { (_, list) ->
                list.filter {
                    it.patternType != PatternType.LIQUIDITY_DELTA_HTF &&
                        !WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) &&
                        !OptionScalpDetectorShared.isOptionScalpPattern(it.patternType)
                }
            }
            .filterValues { it.isNotEmpty() }
        val storedLiqDeltaBySymbol = storedSignalsBySymbol
            .mapValues { (_, list) -> list.filter { it.patternType == PatternType.LIQUIDITY_DELTA_HTF } }
            .filterValues { it.isNotEmpty() }
        val storedWhaleBySymbol = storedSignalsBySymbol
            .mapValues { (_, list) ->
                list.filter { WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) }
            }
            .filterValues { it.isNotEmpty() }
        val storedOptionScalpBySymbol = storedSignalsBySymbol
            .mapValues { (_, list) ->
                list.filter { OptionScalpDetectorShared.isOptionScalpPattern(it.patternType) }
            }
            .filterValues { it.isNotEmpty() }
        val openLiqDeltaByKey = openSetups
            .filter { LiqDeltaSetupScope.isLiqDeltaSetup(it) }
            .groupBy { LiqDeltaSetupScope.displaySymbol(it.symbol).uppercase(Locale.US) }
        val openWhaleByKey = openSetups
            .filter { WhaleFootprintSetupScope.isWhaleFootprintSetup(it) }
            .groupBy { WhaleFootprintSetupScope.displaySymbol(it.symbol).uppercase(Locale.US) }
        val openOptionScalpByKey = openSetups
            .filter { OptionScalpSetupScope.isOptionScalpSetup(it) }
            .groupBy { OptionScalpSetupScope.displaySymbol(it.symbol).uppercase(Locale.US) }

        for (symbol in slice) {
            val key = symbol.uppercase(Locale.US)
            val segment = instrumentSegments[key]
                ?: ScanUniverse.defaultSegment(symbol)
            if (segment !in openSegments) continue
            scannedCount++
            val perSymbol = mutableListOf<PatternSignal>()
            for (timeframe in SCAN_TIMEFRAMES) {
                val outcome = runCatching {
                    patternSignalService.evaluateClosedHistory(
                        symbol = symbol,
                        segment = segment,
                        timeframe = timeframe,
                        nowMillis = nowMillis,
                        notifyLiveBridge = false
                    )
                }.getOrNull() ?: continue
                perSymbol += outcome.emittedSignals
            }
            found += perSymbol
            val liqFresh = perSymbol.filter { it.patternType == PatternType.LIQUIDITY_DELTA_HTF }
            val whaleFresh = perSymbol.filter { WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) }
            val optionScalpFresh = perSymbol.filter { OptionScalpDetectorShared.isOptionScalpPattern(it.patternType) }
            val patternFresh = perSymbol.filter {
                it.patternType != PatternType.LIQUIDITY_DELTA_HTF &&
                    !WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(it.patternType) &&
                    !OptionScalpDetectorShared.isOptionScalpPattern(it.patternType)
            }
            val activeSignals = mergeActiveSignals(
                freshlyEmitted = patternFresh,
                stored = storedPatternBySymbol[key].orEmpty(),
                segment = segment,
                nowMillis = nowMillis
            )
            trackedPatternKeys += key
            tracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = symbol,
                    segment = segment,
                    signals = activeSignals,
                    nowMillis = nowMillis,
                    score = scoreFor(symbol, effectiveScores),
                    calendar = calendar,
                    quotesMap = quotesMap
                )
            }

            val liqActive = mergeActiveSignals(
                freshlyEmitted = liqFresh,
                stored = storedLiqDeltaBySymbol[key].orEmpty(),
                segment = segment,
                nowMillis = nowMillis
            )
            if (liqActive.isNotEmpty() || key in openLiqDeltaByKey) {
                trackedLiqDeltaKeys += key
                tracked += trackerMutex.withLock {
                    trackSymbol(
                        symbol = symbol,
                        segment = segment,
                        signals = liqActive,
                        nowMillis = nowMillis,
                        score = scoreFor(symbol, effectiveScores),
                        calendar = calendar,
                        quotesMap = quotesMap,
                        fallbackSpot = openLiqDeltaByKey[key]?.firstOrNull()?.trigger,
                        trackerKey = LiqDeltaSetupScope.trackerKey(symbol)
                    )
                }
            }

            val whaleActive = mergeActiveSignals(
                freshlyEmitted = whaleFresh,
                stored = storedWhaleBySymbol[key].orEmpty(),
                segment = segment,
                nowMillis = nowMillis
            )
            if (whaleActive.isNotEmpty() || key in openWhaleByKey) {
                trackedWhaleKeys += key
                tracked += trackerMutex.withLock {
                    trackSymbol(
                        symbol = symbol,
                        segment = segment,
                        signals = whaleActive,
                        nowMillis = nowMillis,
                        score = scoreFor(symbol, effectiveScores),
                        calendar = calendar,
                        quotesMap = quotesMap,
                        fallbackSpot = openWhaleByKey[key]?.firstOrNull()?.trigger,
                        trackerKey = WhaleFootprintSetupScope.trackerKey(symbol)
                    )
                }
            }

            val optionScalpActive = mergeActiveSignals(
                freshlyEmitted = optionScalpFresh,
                stored = storedOptionScalpBySymbol[key].orEmpty(),
                segment = segment,
                nowMillis = nowMillis
            )
            if (optionScalpActive.isNotEmpty() || key in openOptionScalpByKey) {
                trackedOptionScalpKeys += key
                tracked += trackerMutex.withLock {
                    trackSymbol(
                        symbol = symbol,
                        segment = segment,
                        signals = optionScalpActive,
                        nowMillis = nowMillis,
                        score = scoreFor(symbol, effectiveScores),
                        calendar = calendar,
                        quotesMap = quotesMap,
                        fallbackSpot = openOptionScalpByKey[key]?.firstOrNull()?.trigger,
                        trackerKey = OptionScalpSetupScope.trackerKey(symbol)
                    )
                }
            }
        }

        // Advance any open pattern setups or stored open-market signals (e.g. CRYPTO or symbols
        // outside this cycle's rotating slice) so no open setup is ever orphaned.
        val remainingOpenPatternByKey = openSetups
            .filter {
                !ChainSetupScope.isChainSetup(it) &&
                    !LiqDeltaSetupScope.isLiqDeltaSetup(it) &&
                    !WhaleFootprintSetupScope.isWhaleFootprintSetup(it) &&
                    !OptionScalpSetupScope.isOptionScalpSetup(it)
            }
            .groupBy { it.symbol.uppercase(Locale.US) }
        val extraPatternSymbols = LinkedHashMap<String, String>()
        for ((key, list) in remainingOpenPatternByKey) {
            if (key !in trackedPatternKeys) extraPatternSymbols[key] = list.first().symbol
        }
        for ((key, list) in storedPatternBySymbol) {
            if (key !in trackedPatternKeys && key !in extraPatternSymbols) {
                extraPatternSymbols[key] = list.first().symbol
            }
        }
        for ((key, symbol) in extraPatternSymbols) {
            val openForSymbol = remainingOpenPatternByKey[key].orEmpty()
            val stored = storedPatternBySymbol[key].orEmpty()
            val segment = instrumentSegments[key]
                ?: stored.firstOrNull()?.segment
                ?: ScanUniverse.defaultSegment(symbol)
            val isOpenForSignals = MarketClock.isExchangeOpenForSignals(segment, nowMillis)
            if (!isOpenForSignals && openForSymbol.isEmpty()) continue
            val activeSignals = if (isOpenForSignals) {
                mergeActiveSignals(emptyList(), stored, segment, nowMillis)
            } else {
                emptyList()
            }
            if (activeSignals.isEmpty() && openForSymbol.isEmpty()) continue
            tracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = symbol,
                    segment = segment,
                    signals = activeSignals,
                    nowMillis = nowMillis,
                    score = scoreFor(symbol, effectiveScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    fallbackSpot = openForSymbol.firstOrNull()?.trigger
                )
            }
        }

        // Advance any remaining open Liquidity Delta + HTF setups or stored signals outside slice.
        val extraLiqDeltaSymbols = LinkedHashMap<String, String>()
        for ((key, list) in openLiqDeltaByKey) {
            if (key !in trackedLiqDeltaKeys) {
                extraLiqDeltaSymbols[key] = LiqDeltaSetupScope.displaySymbol(list.first().symbol)
            }
        }
        for ((key, list) in storedLiqDeltaBySymbol) {
            if (key !in trackedLiqDeltaKeys && key !in extraLiqDeltaSymbols) {
                extraLiqDeltaSymbols[key] = list.first().symbol
            }
        }
        for ((key, symbol) in extraLiqDeltaSymbols) {
            val openForSymbol = openLiqDeltaByKey[key].orEmpty()
            val stored = storedLiqDeltaBySymbol[key].orEmpty()
            val segment = instrumentSegments[key]
                ?: stored.firstOrNull()?.segment
                ?: ScanUniverse.defaultSegment(symbol)
            val isOpenForSignals = MarketClock.isExchangeOpenForSignals(segment, nowMillis)
            if (!isOpenForSignals && openForSymbol.isEmpty()) continue
            val activeSignals = if (isOpenForSignals) {
                mergeActiveSignals(emptyList(), stored, segment, nowMillis)
            } else {
                emptyList()
            }
            if (activeSignals.isEmpty() && openForSymbol.isEmpty()) continue
            tracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = symbol,
                    segment = segment,
                    signals = activeSignals,
                    nowMillis = nowMillis,
                    score = scoreFor(symbol, effectiveScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    fallbackSpot = openForSymbol.firstOrNull()?.trigger,
                    trackerKey = LiqDeltaSetupScope.trackerKey(symbol)
                )
            }
        }

        // Advance any remaining open Whale Pivot & Delta Flip setups or stored signals outside slice.
        val extraWhaleSymbols = LinkedHashMap<String, String>()
        for ((key, list) in openWhaleByKey) {
            if (key !in trackedWhaleKeys) {
                extraWhaleSymbols[key] = WhaleFootprintSetupScope.displaySymbol(list.first().symbol)
            }
        }
        for ((key, list) in storedWhaleBySymbol) {
            if (key !in trackedWhaleKeys && key !in extraWhaleSymbols) {
                extraWhaleSymbols[key] = list.first().symbol
            }
        }
        for ((key, symbol) in extraWhaleSymbols) {
            val openForSymbol = openWhaleByKey[key].orEmpty()
            val stored = storedWhaleBySymbol[key].orEmpty()
            val segment = instrumentSegments[key]
                ?: stored.firstOrNull()?.segment
                ?: ScanUniverse.defaultSegment(symbol)
            val isOpenForSignals = MarketClock.isExchangeOpenForSignals(segment, nowMillis)
            if (!isOpenForSignals && openForSymbol.isEmpty()) continue
            val activeSignals = if (isOpenForSignals) {
                mergeActiveSignals(emptyList(), stored, segment, nowMillis)
            } else {
                emptyList()
            }
            if (activeSignals.isEmpty() && openForSymbol.isEmpty()) continue
            tracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = symbol,
                    segment = segment,
                    signals = activeSignals,
                    nowMillis = nowMillis,
                    score = scoreFor(symbol, effectiveScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    fallbackSpot = openForSymbol.firstOrNull()?.trigger,
                    trackerKey = WhaleFootprintSetupScope.trackerKey(symbol)
                )
            }
        }

        // Advance any remaining open Option Scalper setups or stored signals outside slice.
        val extraOptionScalpSymbols = LinkedHashMap<String, String>()
        for ((key, list) in openOptionScalpByKey) {
            if (key !in trackedOptionScalpKeys) {
                extraOptionScalpSymbols[key] = OptionScalpSetupScope.displaySymbol(list.first().symbol)
            }
        }
        for ((key, list) in storedOptionScalpBySymbol) {
            if (key !in trackedOptionScalpKeys && key !in extraOptionScalpSymbols) {
                extraOptionScalpSymbols[key] = list.first().symbol
            }
        }
        for ((key, symbol) in extraOptionScalpSymbols) {
            val openForSymbol = openOptionScalpByKey[key].orEmpty()
            val stored = storedOptionScalpBySymbol[key].orEmpty()
            val segment = instrumentSegments[key]
                ?: stored.firstOrNull()?.segment
                ?: ScanUniverse.defaultSegment(symbol)
            val isOpenForSignals = MarketClock.isExchangeOpenForSignals(segment, nowMillis)
            if (!isOpenForSignals && openForSymbol.isEmpty()) continue
            val activeSignals = if (isOpenForSignals) {
                mergeActiveSignals(emptyList(), stored, segment, nowMillis)
            } else {
                emptyList()
            }
            if (activeSignals.isEmpty() && openForSymbol.isEmpty()) continue
            tracked += trackerMutex.withLock {
                trackSymbol(
                    symbol = symbol,
                    segment = segment,
                    signals = activeSignals,
                    nowMillis = nowMillis,
                    score = scoreFor(symbol, effectiveScores),
                    calendar = calendar,
                    quotesMap = quotesMap,
                    fallbackSpot = openForSymbol.firstOrNull()?.trigger,
                    trackerKey = OptionScalpSetupScope.trackerKey(symbol)
                )
            }
        }

        // Track all option-chain-generated tiers (Trade, Intraday, Scalp, Sniper, Swing, Hero Zero)
        // for every scored underlying whose market is currently open, isolated under ChainSetupScope.
        val trackedChainKeys = mutableSetOf<String>()
        for ((underlying, chainScore) in effectiveScores) {
            val key = underlying.uppercase(Locale.US)
            val segment = instrumentSegments[key]
                ?: optionScoreService.segmentFor(underlying)
            if (segment !in openSegments) continue
            trackedChainKeys += key
            tracked += trackerMutex.withLock {
                trackChainUnderlying(
                    underlying = underlying,
                    segment = segment,
                    nowMillis = nowMillis,
                    score = chainScore,
                    calendar = calendar,
                    quotesMap = quotesMap
                )
            }
        }

        // Also advance any remaining open CHAIN: setups whose score aged out or whose market
        // closed so they cleanly hit stops, targets, or square-off into the Journal.
        val remainingOpenChainByKey = openSetups
            .filter { ChainSetupScope.isChainSetup(it) }
            .groupBy { ChainSetupScope.displaySymbol(it.symbol).uppercase(Locale.US) }
        for ((key, openForUnderlying) in remainingOpenChainByKey) {
            if (key in trackedChainKeys) continue
            val underlying = ChainSetupScope.displaySymbol(openForUnderlying.first().symbol)
            val segment = instrumentSegments[key] ?: optionScoreService.segmentFor(underlying)
            tracked += trackerMutex.withLock {
                trackChainUnderlying(
                    underlying = underlying,
                    segment = segment,
                    nowMillis = nowMillis,
                    score = null,
                    calendar = calendar,
                    quotesMap = quotesMap,
                    fallbackSpot = openForUnderlying.firstOrNull()?.trigger
                )
            }
        }

        val alerts = runCatching {
            withTimeoutOrNull(ALERT_SCAN_TIMEOUT_MILLIS) { alertScannerService.scanAllNow() }
        }.getOrNull() ?: 0

        for (signal in found) {
            if (!markNotified(signal)) continue
            runCatching { notificationManager.notifySetup(titleFor(signal), bodyFor(signal)) }
        }

        return ScanOutcome(
            cycle = n,
            symbolsScanned = scannedCount,
            setupsFound = found.size,
            alertsFired = alerts,
            setupsTracked = tracked,
            chainsScored = chainScores.size,
            errorMessage = if (chainScores.isEmpty()) chainError else null
        )
    }

    /**
     * Runs the symbol's tracker for this interval and raises a pop-up for every state change.
     *
     * This runs even when the symbol produced no signal, because an already-armed setup still has to
     * be advanced, timed out or stopped. Skipping quiet symbols is exactly how a tracker ends up
     * reporting a trade that was closed hours earlier.
     */
    private suspend fun trackSymbol(
        symbol: String,
        segment: MarketSegment,
        signals: List<PatternSignal>,
        nowMillis: Long,
        score: CompositeScore?,
        calendar: List<EconomicEvent>,
        quotesMap: Map<String, Instrument> = emptyMap(),
        fallbackSpot: Double? = null,
        trackerKey: String = symbol
    ): Int {
        val candles = runCatching {
            candleAggregator.getCandles(symbol, includeInProgress = true)
        }.getOrNull().orEmpty()

        val latest = latestCandle(candles)
        val liveQuoteInst = if (quotesMap.isNotEmpty()) {
            val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(symbol)
            com.example.ui.components.resolveLiveInstrument(symbol, quotesMap, underlying)
        } else {
            null
        }
        val liveLtp = liveQuoteInst?.ltp?.toDouble()?.takeIf { it > 0.0 }
        val spot = liveLtp
            ?: latest?.close?.takeIf { it > 0.0 }
            ?: signals.firstOrNull()?.entryPrice?.takeIf { it > 0.0 }
            ?: fallbackSpot?.takeIf { it > 0.0 }
            ?: return 0

        val day = candles[Timeframe.D1]?.lastOrNull()
        val liveHigh = liveQuoteInst?.dayHigh?.toDouble()?.takeIf { it > 0.0 }
        val liveLow = liveQuoteInst?.dayLow?.toDouble()?.takeIf { it > 0.0 }
        val dayHigh = listOfNotNull(day?.high, liveHigh, spot).maxOrNull()
        val dayLow = listOfNotNull(day?.low, liveLow, spot).minOrNull()

        // The gate is applied only where the connected feed can actually see the events that matter
        // to the segment. It publishes no INR rows, so for NSE / BSE / MCX it cannot see an RBI
        // decision — the one scheduled event an Indian setup most needs to dodge. Gating those
        // segments on it would look like protection and provide none, which is worse than leaving
        // them ungated and saying so on the calendar screen.
        val blackout = if (EventRiskWindow.hasFeedCoverage(segment, economicCalendar.coveredRegions)) {
            EventRiskWindow.blackoutEvent(calendar, segment, nowMillis)
        } else {
            null
        }

        val resolvedType = liveQuoteInst?.type ?: com.example.domain.model.InstrumentType.STOCK
        val isExpiringIdx = (segment == MarketSegment.NSE || segment == MarketSegment.BSE) &&
            (resolvedType == com.example.domain.model.InstrumentType.FUTURES ||
                resolvedType == com.example.domain.model.InstrumentType.OPTIONS) &&
            score != null &&
            com.example.domain.options.OptionChainEligibility.resolveUnderlyingForSymbol(symbol) in
                com.example.domain.options.OptionChainEligibility.indexUnderlyings &&
            score.daysToExpiry == 0
        val update = runCatching {
            setupTracker.run(
                symbol = trackerKey,
                segment = segment,
                nowMillis = nowMillis,
                spot = spot,
                dayHigh = dayHigh,
                dayLow = dayLow,
                dayOpen = day?.open,
                // Nothing new is armed inside a high-impact event's blackout window, while
                // everything already open is still advanced, trailed and exited. A setup armed
                // ninety seconds before a CPI print is not a read of the chart; the next candle is
                // decided by a number nobody has seen. An empty proposal map is the path a quiet
                // symbol already takes, so this adds no new state.
                proposals = if (blackout == null) {
                    // Arm closed-candle pattern tiers (SCALP/INTRADAY/TRADE/SWING) with option-chain
                    // score attached as confluence for Signals -> Setups. Purely option-chain 5-tier
                    // setups are tracked separately in trackChainUnderlying() for Data Dash.
                    SetupProposals.fromSignals(signals, score)
                } else {
                    emptyMap()
                },
                instrumentType = resolvedType,
                isExpiringIndexDerivative = isExpiringIdx
            )
        }.getOrNull() ?: return 0

        for (event in update.events) {
            val (title, body) = describe(event) ?: continue
            runCatching {
                notificationManager.notifySetup(
                    title = title,
                    body = body,
                    chainScoreAbs = event.setup.compositeScore?.let { kotlin.math.abs(it) }
                )
            }
        }
        return update.events.size
    }

    /**
     * Runs the purely option-chain tracker (Trade, Intraday, Scalp, Sniper, Swing, Hero Zero) for
     * one underlying using [ChainTierProposals] under [ChainSetupScope.trackerKey]. When [score] is
     * null (e.g. score stale or market closed), passes empty proposals so already-open setups still
     * advance stops, targets, and time exits into the Journal without arming anything new.
     */
    private suspend fun trackChainUnderlying(
        underlying: String,
        segment: MarketSegment,
        nowMillis: Long,
        score: CompositeScore?,
        calendar: List<EconomicEvent>,
        quotesMap: Map<String, Instrument> = emptyMap(),
        fallbackSpot: Double? = null
    ): Int {
        val candles = runCatching {
            candleAggregator.getCandles(underlying, includeInProgress = true)
        }.getOrNull()
        val latest = candles?.let { latestCandle(it) }
        val resolvedQuotes = if (quotesMap.isNotEmpty()) {
            quotesMap
        } else {
            runCatching {
                marketDataRepository.instruments.first().associateBy { it.symbol.uppercase(Locale.US) }
            }.getOrDefault(emptyMap())
        }
        val liveQuoteInst = com.example.ui.components.resolveLiveInstrument(underlying, resolvedQuotes, underlying)
        val liveLtp = liveQuoteInst?.ltp?.toDouble()?.takeIf { it > 0.0 }
        val spot = liveLtp
            ?: latest?.close?.takeIf { it > 0.0 }
            ?: score?.spot?.takeIf { it > 0.0 }
            ?: fallbackSpot?.takeIf { it > 0.0 }
            ?: return 0
        val day = candles?.get(Timeframe.D1)?.lastOrNull()
        val dayHigh = maxOf(day?.high ?: spot, liveQuoteInst?.dayHigh?.toDouble() ?: spot)
        val dayLow = minOf(day?.low ?: spot, liveQuoteInst?.dayLow?.toDouble()?.takeIf { it > 0.0 } ?: spot)

        val blackout = if (EventRiskWindow.hasFeedCoverage(segment, economicCalendar.coveredRegions)) {
            EventRiskWindow.blackoutEvent(calendar, segment, nowMillis)
        } else {
            null
        }

        val isExpiringIdx = (segment == MarketSegment.NSE || segment == MarketSegment.BSE) &&
            score != null &&
            com.example.domain.options.OptionChainEligibility.resolveUnderlyingForSymbol(underlying) in
                com.example.domain.options.OptionChainEligibility.indexUnderlyings &&
            score.daysToExpiry == 0
        val update = runCatching {
            setupTracker.run(
                symbol = ChainSetupScope.trackerKey(underlying),
                segment = segment,
                nowMillis = nowMillis,
                spot = spot,
                dayHigh = dayHigh,
                dayLow = dayLow,
                dayOpen = day?.open,
                proposals = if (blackout == null && score != null) {
                    ChainTierProposals.proposeAll(score = score, segment = segment, nowMillis = nowMillis)
                } else {
                    emptyMap()
                },
                instrumentType = com.example.domain.model.InstrumentType.OPTIONS,
                isExpiringIndexDerivative = isExpiringIdx
            )
        }.getOrNull() ?: return 0

        for (event in update.events) {
            val (title, body) = describe(event) ?: continue
            runCatching {
                notificationManager.notifyDataDash(
                    title = title,
                    body = body,
                    tierName = event.setup.tier.name,
                    chainScoreAbs = event.setup.compositeScore?.let { kotlin.math.abs(it) }
                )
            }
        }
        return update.events.size
    }

    /**
     * Persisted chain reads that are still recent enough to reason from, keyed by underlying.
     *
     * The score table is never pruned — [OptionScoreService.prune] only drops risk-reversal
     * samples — so reading it whole hands back every underlying ever scored, including Friday's
     * rows on Monday morning. That matters more than it used to: these scores now arm the five
     * Data Dash tiers, so an unfiltered read would propose setups off day-old walls and a day-old
     * spot, and fire a notification for each one.
     *
     * [OptionScoreService.StoredScore.isStale] already defines the cutoff — four scan cycles,
     * twenty minutes — and its own KDoc promises "a stale reading cannot pass for a live one".
     * This is the call that keeps that promise.
     */
    private suspend fun freshStoredScores(nowMillis: Long): Map<String, CompositeScore> =
        runCatching { freshOnly(optionScoreService.scores.first(), nowMillis) }
            .getOrDefault(emptyMap())

    /**
     * The chain score for a scanned symbol, matched by its option-chain underlying.
     *
     * A symbol and its underlying are usually the same string, but not always — an index trades as
     * "NIFTY 50" and scores as "NIFTY" — so resolve rather than look up the raw symbol. A symbol
     * with no chain, or one whose chain was not in this cycle's budget, simply has no score, and the
     * setup is still tracked without one.
     */
    private fun scoreFor(symbol: String, scores: Map<String, CompositeScore>): CompositeScore? {
        if (scores.isEmpty()) return null
        val underlying = OptionChainEligibility.resolveUnderlyingForSymbol(symbol) ?: return null
        return scores[underlying]
    }

    /**
     * The freshest candle across the scanned timeframes.
     *
     * The shortest timeframe usually holds it, but not always: a symbol may have no 5-minute history
     * yet while its hourly series is populated, so the newest bar is taken by timestamp rather than
     * by assuming which series leads.
     */
    private fun latestCandle(candles: Map<Timeframe, List<Candle>>): Candle? =
        (SCAN_TIMEFRAMES + Timeframe.D1).mapNotNull { candles[it]?.lastOrNull() }
            .maxByOrNull { it.timestamp.toEpochMilli() }

    /** A tracker event as a notification, or null for events not worth interrupting the user. */
    private fun describe(event: SetupTracker.Event): Pair<String, String>? {
        val setup = event.setup
        val displaySym = OptionScalpSetupScope.displaySymbol(
            WhaleFootprintSetupScope.displaySymbol(
                LiqDeltaSetupScope.displaySymbol(ChainSetupScope.displaySymbol(setup.symbol))
            )
        )
        val head = "$displaySym · ${setup.title}"
        return when (event) {
            is SetupTracker.Event.Armed -> head to buildString {
                append("Trigger ${fmt(setup.trigger)} · SL ${fmt(setup.initialStop)}")
                append("\nT1 ${fmt(setup.target1)} · T2 ${fmt(setup.target2)} · T3 ${fmt(setup.target3)}")
                append("\nValid ${event.validity}")
                setup.compositeScore?.let { score ->
                    append("\nChain $score")
                    // Say which way the chain leans relative to this trade rather than just the
                    // number: "+62" means nothing to a reader holding a short.
                    when (SetupProposals.chainAgreement(score, setup.direction)) {
                        true -> append(" — agrees")
                        false -> append(" — disagrees")
                        null -> append(" — neutral")
                    }
                }
            }

            is SetupTracker.Event.Triggered ->
                "$head triggered" to "In at ${fmt(setup.trigger)} · SL ${fmt(setup.stop)}"

            is SetupTracker.Event.TargetBooked ->
                "$head: T${event.target} hit" to
                    "Booked at ${fmt(event.price)} (${rMultiple(event.r)}) · stop now ${fmt(setup.stop)}"

            is SetupTracker.Event.StopToCost ->
                "$head: SL moved to cost" to
                    "Stop moved cost-to-cost (${fmt(setup.trigger)}) after 50% move (${rMultiple(event.mfe)})"

            is SetupTracker.Event.OpposingSignal ->
                "$head: opposite signal" to
                    "The bias has flipped while the trade is open. Levels are unchanged."

            // Expired, cancelled and invalidated setups never became trades. They belong in the
            // journal, not in a notification that interrupts the user to report nothing happening.
            is SetupTracker.Event.Closed ->
                if (setup.status.isTriggered) "$head closed" to event.headline else null
        }
    }

    private fun rMultiple(r: Double): String = String.format(Locale.US, "%+.2fR", r)

    /**
     * True the first time a signal id is seen. The engine already deduplicates within its bar
     * window; this stops a *notification* repeating when a still-valid setup is re-emitted by a
     * later scan of the same bar.
     */
    private fun markNotified(signal: PatternSignal): Boolean = synchronized(notified) {
        if (!notified.add(signal.id)) return@synchronized false
        while (notified.size > MAX_NOTIFIED_IDS) {
            val oldest = notified.firstOrNull() ?: break
            notified.remove(oldest)
        }
        true
    }

    private fun titleFor(signal: PatternSignal): String {
        val side = if (signal.side == TradeSide.LONG) "BUY" else "SELL"
        val badge = when {
            WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(signal.patternType) -> {
                val meta = WhaleOrderflowDetectorShared.parseMetadata(signal)
                when {
                    signal.patternType == PatternType.WHALE_PIVOT && meta.isCvdFlip -> "WHALE PIVOT · CVD FLIP"
                    meta.isCvdFlip -> "CVD FLIP"
                    else -> signal.patternType.shortLabel
                }
            }
            OptionScalpDetectorShared.isOptionScalpPattern(signal.patternType) -> {
                val callPut = if (signal.side == TradeSide.LONG) "CALL" else "PUT"
                "${signal.patternType.shortLabel} $callPut"
            }
            else -> signal.patternType.shortLabel
        }
        return "${signal.symbol} $side · $badge (${signal.timeframe.label})"
    }

    private fun bodyFor(signal: PatternSignal): String {
        val risk = abs(signal.entryPrice - signal.stopLoss)
        val r = { target: Double -> if (risk > 0.0) abs(target - signal.entryPrice) / risk else 0.0 }
        val isWhaleOrDelta = WhaleOrderflowDetectorShared.isWhaleOrDeltaFlip(signal.patternType)
        val isOptionScalp = OptionScalpDetectorShared.isOptionScalpPattern(signal.patternType)
        val cleanReason = when {
            isWhaleOrDelta -> WhaleOrderflowDetectorShared.displayReasons(signal).firstOrNull()
            isOptionScalp -> OptionScalpDetectorShared.displayReasons(signal).firstOrNull()
            else -> signal.reasons.firstOrNull()
        }
        val optionPlan = if (isWhaleOrDelta) {
            val meta = WhaleOrderflowDetectorShared.parseMetadata(signal)
            FootprintOptionStrikeMapper.mapSignalToOption(
                symbol = signal.symbol,
                segment = signal.segment,
                spotOrFuturesPrice = signal.entryPrice,
                futuresStopLoss = signal.stopLoss,
                isLong = signal.side == TradeSide.LONG,
                style = FootprintOptionStyle.SNIPER,
                hasConfirmed15mSweep = meta.killZoneLabel != null
            )
        } else null
        val scalpContractPlan = if (isOptionScalp) {
            val meta = OptionScalpDetectorShared.parseMetadata(signal)
            OptionScalpEngine.buildContractPlan(
                symbol = signal.symbol,
                segment = signal.segment,
                spotPrice = signal.entryPrice,
                spotStopLoss = signal.stopLoss,
                isLong = signal.side == TradeSide.LONG,
                strategyKind = meta.kind
            )
        } else null

        return buildString {
            append("Entry ${fmt(signal.entryPrice)} · SL ${fmt(signal.stopLoss)} (${fmt(risk)} pts)")
            append("\nT1 ${fmt(signal.target1)} (${rr(r(signal.target1))})")
            append(" · T2 ${fmt(signal.target2)} (${rr(r(signal.target2))})")
            if (signal.target3 != signal.target2) {
                append(" · T3 ${fmt(signal.target3)} (${rr(r(signal.target3))})")
            }
            optionPlan?.let { opt ->
                val riskText = com.example.domain.options.FootprintOptionPlan.formatMetric(
                    opt.expectedOptionLossPoints,
                    opt.unitLabel
                )
                val label = if (opt.hasOptionOverlay) "Exec ${opt.contractSummary}" else opt.contractSummary
                append("\n$label (${opt.targetDeltaRangeLabel}) · 1R ~$riskText")
                if (opt.limitOrderOnly) append(" · LIMIT ONLY")
            }
            scalpContractPlan?.let { sc ->
                append("\nOpt ${sc.underlying} ${sc.contractLabel} · SL ~${String.format(Locale.US, "%.0f", sc.optionStopPoints)} pts · T1 +${String.format(Locale.US, "%.0f", sc.optionTarget1Points)} pts")
                if (sc.limitOrderOnly) append(" · LIMIT ONLY")
            }
            append("\nConfidence ${signal.confidenceScore}")
            cleanReason?.let { append(" · ").append(it) }
        }
    }

    private fun fmt(value: Double): String = String.format(Locale.US, "%,.2f", value)

    private fun rr(multiple: Double): String = String.format(Locale.US, "1:%.1f", multiple)

    companion object {
        /**
         * Timeframes evaluated per symbol. Kept short on purpose: each one is a full detector pass
         * over the symbol's closed history, and the detectors themselves decide which timeframes
         * they support, so adding more here mostly adds work that is immediately discarded.
         */
        val SCAN_TIMEFRAMES: List<Timeframe> = listOf(
            Timeframe.M5,
            Timeframe.M15,
            Timeframe.M30,
            Timeframe.H1
        )

        private const val MAX_NOTIFIED_IDS = 500
        private const val LIVE_TRACKER_INITIAL_DELAY_MILLIS = 8_000L
        private const val LIVE_TRACKER_POLL_MILLIS = 45_000L
        private const val MIN_ACTIVE_WINDOW_MILLIS = 30L * 60_000L
        private const val SWING_ACTIVE_WINDOW_MILLIS = 36L * 60L * 60_000L
        internal const val MANUAL_SCAN_CALL_BUDGET = 24
        private const val MANUAL_LOCK_WAIT_MILLIS = 2_500L
        private const val MANUAL_CHAIN_SCAN_TIMEOUT_MILLIS = 35_000L
        private const val BACKGROUND_CHAIN_SCAN_TIMEOUT_MILLIS = 90_000L
        private const val CALENDAR_REFRESH_TIMEOUT_MILLIS = 6_000L
        private const val ALERT_SCAN_TIMEOUT_MILLIS = 8_000L

        /**
         * Merges signals emitted on this pass with still-fresh stored signals from the same
         * session so signals already saved by the real-time listener (or deduplicated by
         * PatternSignalEngine on consecutive runs) continue feeding SetupTracker's streak rules.
         */
        internal fun mergeActiveSignals(
            freshlyEmitted: List<PatternSignal>,
            stored: List<PatternSignal>,
            segment: MarketSegment,
            nowMillis: Long
        ): List<PatternSignal> {
            val zone = SessionCalendar.zoneFor(segment)
            val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
            val freshStored = stored.filter { sig ->
                val age = nowMillis - sig.signalTimestampMillis
                if (age < 0L || age > activeWindowMillis(sig.timeframe)) return@filter false
                if (!sig.timeframe.isIntraday) return@filter true
                val sigDate = Instant.ofEpochMilli(sig.signalTimestampMillis).atZone(zone).toLocalDate()
                sigDate == today
            }
            val combined = (freshlyEmitted + freshStored)
                .sortedByDescending { it.signalTimestampMillis }
                .distinctBy { Triple(it.timeframe, it.patternType, it.side) }
            // Within each SetupTier, let a strictly newer bar's clear direction supersede stale
            // opposing signals from earlier bars, while preserving same-bar contradictions so
            // SetupProposals.fromSignals still drops genuine simultaneous conflicts.
            return combined
                .groupBy { SetupProposals.tierFor(it.timeframe) }
                .values
                .flatMap { tierSignals ->
                    val latestTs = tierSignals.maxOfOrNull { it.signalTimestampMillis } ?: return@flatMap tierSignals
                    val latestSides = tierSignals
                        .filter { it.signalTimestampMillis == latestTs }
                        .map { it.side }
                        .toSet()
                    if (latestSides.size == 1) {
                        val dominantSide = latestSides.first()
                        tierSignals.filter { it.side == dominantSide }
                    } else {
                        tierSignals
                    }
                }
                .sortedByDescending { it.signalTimestampMillis }
        }

        /**
         * The chain reads in [scores] still recent enough to act on, keyed by underlying.
         *
         * Split out from [freshStoredScores] so the cutoff can be tested without a database: the
         * rule is the whole point, and getting it wrong is silent — a dropped row simply means no
         * setup, and a kept one means a setup armed off prices that have moved on.
         */
        internal fun freshOnly(
            scores: List<OptionScoreService.StoredScore>,
            nowMillis: Long
        ): Map<String, CompositeScore> = scores
            .filterNot { it.isStale(nowMillis) }
            .associate { it.underlying to it.chainRead() }

        /**
         * Returns true whenever any Indian option-chain exchange (NSE, BSE, or MCX) is in its
         * regular trading session. Closed exchanges are filtered out per underlying inside
         * [OptionScoreService.refreshCycle].
         */
        internal fun shouldRefreshIndianOptionChains(openSegments: Set<MarketSegment>): Boolean =
            MarketSegment.NSE in openSegments ||
                MarketSegment.BSE in openSegments ||
                MarketSegment.MCX in openSegments

        internal fun activeWindowMillis(timeframe: Timeframe): Long =
            if (timeframe.isIntraday) {
                maxOf(timeframe.durationMillis * 3L, MIN_ACTIVE_WINDOW_MILLIS)
            } else {
                SWING_ACTIVE_WINDOW_MILLIS
            }
    }
}
