package com.example.data.repository

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.example.data.cache.CacheUpdateResult
import com.example.data.cache.ExchangeTokenKey
import com.example.data.cache.LivePriceCache
import com.example.data.cache.PriceFreshness
import com.example.data.depth.MarketDepthRepositoryImpl
import com.example.data.feed.SimulatedFeed
import com.example.data.feed.live.ActiveFeedInstance
import com.example.data.feed.live.AngelOnePriceFeed
import com.example.data.feed.live.AngelScripSearchResult
import com.example.data.feed.live.BrokerFeedSettings
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.LiveConnectionStatus
import com.example.data.feed.live.LiveFeedFactory
import com.example.data.feed.live.SecureBrokerCredentialsStore
import com.example.data.feed.live.SegmentBadgeMode
import com.example.data.feed.live.SegmentFeedConfig
import com.example.data.feed.live.SegmentFeedStatus
import com.example.data.local.AccountDao
import com.example.data.local.InstrumentDao
import com.example.data.local.InstrumentEntity
import com.example.data.local.PositionDao
import com.example.data.local.SeedData
import com.example.data.local.toDomain
import com.example.domain.depth.DepthCapability
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionLegQuote
import com.example.domain.engine.RiskMath
import com.example.domain.engine.TokenLiveTick
import com.example.domain.model.FeedConnectionState
import com.example.domain.model.FeedSourceType
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.PriceTick
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.math.BigDecimal
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MarketDataRepositoryImpl private constructor(
    private val instrumentDao: InstrumentDao,
    private val positionDao: PositionDao,
    private val accountDao: AccountDao,
    private val simulatedFeed: SimulatedFeed,
    private val feedFactory: LiveFeedFactory,
    private val credentialsStore: SecureBrokerCredentialsStore,
    private val appScope: CoroutineScope,
    private val marketDepthRepository: MarketDepthRepositoryImpl?,
    override val livePriceCache: LivePriceCache,
    @Suppress("UNUSED_PARAMETER") internalTag: Boolean
) : MarketDataRepository {

    @Inject
    constructor(
        instrumentDao: InstrumentDao,
        positionDao: PositionDao,
        accountDao: AccountDao,
        simulatedFeed: SimulatedFeed,
        feedFactory: LiveFeedFactory,
        credentialsStore: SecureBrokerCredentialsStore,
        appScope: CoroutineScope,
        marketDepthRepository: MarketDepthRepositoryImpl,
        livePriceCache: LivePriceCache
    ) : this(
        instrumentDao = instrumentDao,
        positionDao = positionDao,
        accountDao = accountDao,
        simulatedFeed = simulatedFeed,
        feedFactory = feedFactory,
        credentialsStore = credentialsStore,
        appScope = appScope,
        marketDepthRepository = marketDepthRepository,
        livePriceCache = livePriceCache,
        internalTag = true
    )

    constructor(
        instrumentDao: InstrumentDao,
        positionDao: PositionDao,
        accountDao: AccountDao,
        simulatedFeed: SimulatedFeed,
        feedFactory: LiveFeedFactory,
        credentialsStore: SecureBrokerCredentialsStore,
        appScope: CoroutineScope
    ) : this(
        instrumentDao = instrumentDao,
        positionDao = positionDao,
        accountDao = accountDao,
        simulatedFeed = simulatedFeed,
        feedFactory = feedFactory,
        credentialsStore = credentialsStore,
        appScope = appScope,
        marketDepthRepository = null,
        livePriceCache = LivePriceCache(),
        internalTag = false
    )

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _rawTicks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val rawTicks: Flow<PriceTick> = _rawTicks.asSharedFlow()

    private val _segmentConfigs = MutableStateFlow(credentialsStore.getCurrent().segmentConfigs)
    override val segmentConfigs: StateFlow<Map<MarketSegment, SegmentFeedConfig>> =
        _segmentConfigs.asStateFlow()

    private val _activeFeedType = MutableStateFlow(credentialsStore.getCurrent().selectedFeed)
    override val activeFeedType: StateFlow<FeedType> = _activeFeedType.asStateFlow()

    private val _liveConnectionStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    override val liveConnectionStatus: StateFlow<LiveConnectionStatus> =
        _liveConnectionStatus.asStateFlow()

    private val _liveStatusMessage = MutableStateFlow("Multi-segment orchestrator initialized")
    override val liveStatusMessage: StateFlow<String> = _liveStatusMessage.asStateFlow()

    private val _riskControlsSuspended = MutableStateFlow(false)
    override val riskControlsSuspended: StateFlow<Boolean> = _riskControlsSuspended.asStateFlow()

    private val _suspendedSegments = MutableStateFlow<Set<MarketSegment>>(emptySet())
    override val suspendedSegments: StateFlow<Set<MarketSegment>> = _suspendedSegments.asStateFlow()

    private val _suspendedBannerMessage = MutableStateFlow("")
    override val suspendedBannerMessage: StateFlow<String> = _suspendedBannerMessage.asStateFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Connected(FeedSourceType.SIMULATED, "Multi-Segment Feeds")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _feedStatusMap = MutableStateFlow(
        FeedType.entries.associateWith { LiveConnectionStatus.DISCONNECTED }
    )

    private val _segmentStatuses = MutableStateFlow(
        MarketSegment.entries.associateWith { seg ->
            SegmentFeedStatus(
                segment = seg,
                badge = SegmentBadgeMode.SIMULATED,
                lastTickMillis = null,
                detail = "Initializing..."
            )
        }
    )
    override val segmentStatuses: StateFlow<Map<MarketSegment, SegmentFeedStatus>> =
        _segmentStatuses.asStateFlow()

    override val brokerSettings: StateFlow<BrokerFeedSettings> = credentialsStore.settings

    private val instrumentCache = ConcurrentHashMap<String, InstrumentEntity>()
    private val dirtySymbols = ConcurrentHashMap.newKeySet<String>()
    private val liveSyncedSymbols = ConcurrentHashMap.newKeySet<String>()
    private val uiSnapshotDirty = AtomicBoolean(false)
    private val healthRefreshDirty = AtomicBoolean(false)
    private val _instrumentsState = MutableStateFlow<List<Instrument>>(emptyList())

    override val instruments: Flow<List<Instrument>> = _instrumentsState.asStateFlow()

    private val activeInstances = ConcurrentHashMap<MarketSegment, ActiveFeedInstance>()
    private val segmentLiveStatuses = ConcurrentHashMap<MarketSegment, Pair<LiveConnectionStatus, String>>()
    private val symbolToSegment = ConcurrentHashMap<String, MarketSegment>()
    private val lastTickTimestamps = ConcurrentHashMap<MarketSegment, Long>()
    private val _openPositionSegments = MutableStateFlow<Set<MarketSegment>>(emptySet())

    @Volatile
    private var cachedUniverse: List<Instrument> = emptyList()

    @Volatile
    private var isAppInBackground = false

    @Volatile
    private var fallbackSimRunning = false

    private val healthRefreshLock = Any()

    @Volatile
    private var lastHealthRefreshMillis = 0L

    init {
        attachProcessLifecycleObserver()

        // Coalesce high-frequency tick updates into a single shared UI snapshot (max ~2 Hz)
        // and throttle steady-state feed health recomputations to at most 1 Hz.
        appScope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(if (isAppInBackground) BACKGROUND_POLL_SLEEP_MS else UI_SNAPSHOT_INTERVAL_MS)
                if (isAppInBackground) continue
                if (uiSnapshotDirty.compareAndSet(true, false)) {
                    publishInstrumentsSnapshot()
                }
                if (healthRefreshDirty.get() &&
                    System.currentTimeMillis() - lastHealthRefreshMillis >= HEALTH_REFRESH_MIN_INTERVAL_MS
                ) {
                    if (healthRefreshDirty.compareAndSet(true, false)) {
                        refreshFeedHealthState()
                    }
                }
            }
        }

        // Batch dirty instrument price updates into a single Room transaction every 3 seconds
        // instead of executing 50-100 individual SQLite UPDATEs + Room invalidations per second.
        appScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(if (isAppInBackground) BACKGROUND_DB_FLUSH_SLEEP_MS else DB_FLUSH_INTERVAL_MS)
                if (!isAppInBackground || dirtySymbols.isNotEmpty()) {
                    guarded("flushing batched instrument updates") {
                        flushDirtyInstrumentsToDb()
                    }
                }
            }
        }

        // Seed initial data, populate universe, and start all configured segment feeds concurrently
        appScope.launch(Dispatchers.IO) {
            guarded("seeding the instrument universe") {
                ensureSeeded()
                val entities = instrumentDao.getAllOnce()
                syncCacheFromEntities(entities)
                populateUniverse(entities.map { it.toDomain() })

                val savedSettings = credentialsStore.awaitLoaded()
                _segmentConfigs.value = savedSettings.segmentConfigs
                _activeFeedType.value = savedSettings.selectedFeed
                simulatedFeed.tickIntervalMs = savedSettings.simulatedTickIntervalMs

                val currentConfigs = _segmentConfigs.value
                currentConfigs.values.forEach { cfg ->
                    if (cfg.isEnabled && !activeInstances.containsKey(cfg.segment)) {
                        startSegmentInstance(cfg.segment, cfg.feedType)
                    } else if (!cfg.isEnabled && !segmentLiveStatuses.containsKey(cfg.segment)) {
                        segmentLiveStatuses[cfg.segment] = LiveConnectionStatus.DISCONNECTED to "Disabled"
                    }
                }
                refreshFeedHealthState()
            }
        }

        // Observe open position segments for per-segment safety suspension checks
        appScope.launch(Dispatchers.IO) {
            positionDao.observeAll().collect { positions ->
                guarded("recomputing open position segments") {
                    _openPositionSegments.value = positions.map { it.segment }.toSet()
                    val indianOpenSymbols = positions
                        .filter {
                            it.segment == MarketSegment.NSE ||
                                it.segment == MarketSegment.BSE ||
                                it.segment == MarketSegment.MCX
                        }
                        .map { it.symbol }
                        .distinct()
                    feedFactory.getAngelOneFeed()?.updatePriorityPositionSymbols(indianOpenSymbols)
                    refreshFeedHealthState()
                }
            }
        }

        // Fallback simulator ticks (used ONLY for live-configured segments that dropped with NO open positions)
        appScope.launch(Dispatchers.IO) {
            simulatedFeed.ticks.collect { tick ->
                // Guarded per tick, not per collector. An exception escaping here ends the collect
                // for the rest of the process: the app would keep reporting a healthy feed while
                // never updating another price. Dropping the one bad tick is the correct trade.
                guarded("handling a simulated tick for ${tick.symbol}") {
                    handleIncomingTick(tick, fromLiveFeed = false, fromFallbackSimulator = true)
                }
            }
        }
    }

    /**
     * Runs [block], logging and surviving any failure except cancellation.
     *
     * A bare `runCatching` would also swallow [CancellationException], which is how a collector ends
     * up refusing to stop when its scope is cancelled — and, in tests, how it outlives the database
     * it is querying and reports a closed connection pool as an uncaught exception.
     */
    private suspend fun guarded(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            Log.w(TAG, "Recovered from a failure while $what", failure)
        }
    }

    override fun observeInstrument(symbol: String): Flow<Instrument?> {
        return _instrumentsState
            .map { list ->
                list.firstOrNull { it.symbol == symbol }
                    ?: list.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
                    ?: run {
                        val quotesMap = list.associateBy { it.symbol.uppercase(Locale.US) }
                        val underlying = com.example.domain.options.OptionChainEligibility
                            .resolveUnderlyingForSymbol(symbol) ?: symbol
                        com.example.ui.components.resolveLiveInstrument(symbol, quotesMap, underlying)
                    }
            }
            .distinctUntilChanged()
    }

    override fun observeFeedStatus(): Flow<Map<FeedType, LiveConnectionStatus>> =
        _feedStatusMap.asStateFlow()

    override suspend fun ensureSeeded() {
        if (instrumentDao.count() == 0) {
            instrumentDao.upsertAll(
                SeedData.spotIndexInstruments() +
                    SeedData.seedInstruments() +
                    SeedData.extendedSegmentInstruments()
            )
        } else {
            val existingSymbols = instrumentDao.getAllOnce().map { it.symbol }.toSet()
            val missingExtras = (
                SeedData.spotIndexInstruments() +
                    SeedData.seedInstruments() +
                    SeedData.stockOptionInstruments() +
                    SeedData.extendedSegmentInstruments()
                ).distinctBy { it.symbol }.filter { it.symbol !in existingSymbols }
            if (missingExtras.isNotEmpty()) {
                instrumentDao.upsertAll(missingExtras)
            }
        }
        if (accountDao.getAccount() == null) {
            accountDao.upsert(SeedData.defaultAccount())
        }
        ensureUniverseLoaded()
    }

    override fun setFeedForSegment(segment: MarketSegment, feedType: FeedType) {
        if (!feedType.supportsSegment(segment)) return
        val newCfg = SegmentFeedConfig(segment = segment, feedType = feedType, isEnabled = true)
        val updated = _segmentConfigs.value.toMutableMap().apply { put(segment, newCfg) }
        _segmentConfigs.value = updated
        credentialsStore.updateSegmentConfig(newCfg)

        if (!isAppInBackground) {
            startSegmentInstance(segment, feedType)
        }
        refreshFeedHealthState()
    }

    override fun enableFeed(feedType: FeedType) {
        val updated = _segmentConfigs.value.toMutableMap()
        feedType.coveredSegments.forEach { seg ->
            val newCfg = SegmentFeedConfig(segment = seg, feedType = feedType, isEnabled = true)
            updated[seg] = newCfg
            if (!isAppInBackground) {
                startSegmentInstance(seg, feedType)
            }
        }
        _segmentConfigs.value = updated
        credentialsStore.updateSegmentConfigs(updated)
        refreshFeedHealthState()
    }

    override fun disableFeed(feedType: FeedType) {
        val updated = _segmentConfigs.value.toMutableMap()
        MarketSegment.entries.forEach { seg ->
            val current = updated[seg]
            if (current != null && current.feedType == feedType) {
                updated[seg] = current.copy(isEnabled = false)
                activeInstances.remove(seg)?.stop()
                if (seg == MarketSegment.CRYPTO) {
                    marketDepthRepository?.stopCryptoDepth()
                }
                segmentLiveStatuses[seg] = LiveConnectionStatus.DISCONNECTED to "Feed disabled"
            }
        }
        _segmentConfigs.value = updated
        credentialsStore.updateSegmentConfigs(updated)
        refreshFeedHealthState()
    }

    override suspend fun setActiveFeed(feedType: FeedType) {
        if (feedType == FeedType.SIMULATED) {
            // Switch any suspended/live segments cleanly to SIMULATED when requested from warning banner
            val targets = _suspendedSegments.value.ifEmpty { MarketSegment.entries.toSet() }
            targets.forEach { seg ->
                setFeedForSegment(seg, FeedType.SIMULATED)
            }
        } else {
            enableFeed(feedType)
        }
    }

    override suspend fun enableLiveForAllSupportedSegments() {
        val updated = _segmentConfigs.value.toMutableMap().apply {
            put(MarketSegment.NSE, SegmentFeedConfig(MarketSegment.NSE, FeedType.ANGEL_ONE_LIVE, true))
            put(MarketSegment.BSE, SegmentFeedConfig(MarketSegment.BSE, FeedType.ANGEL_ONE_LIVE, true))
            put(MarketSegment.MCX, SegmentFeedConfig(MarketSegment.MCX, FeedType.ANGEL_ONE_LIVE, true))
            put(MarketSegment.CRYPTO, SegmentFeedConfig(MarketSegment.CRYPTO, FeedType.BINANCE_LIVE, true))
            put(MarketSegment.US_STOCK, SegmentFeedConfig(MarketSegment.US_STOCK, FeedType.US_STOCKS_LIVE, true))
            put(MarketSegment.FOREX, SegmentFeedConfig(MarketSegment.FOREX, FeedType.FOREX_LIVE, true))
        }
        _segmentConfigs.value = updated
        credentialsStore.updateSegmentConfigs(updated)
        if (!isAppInBackground) {
            // Stop previous non-matching segment handles cleanly before starting live handles
            listOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX).forEach { seg ->
                activeInstances.remove(seg)?.stop()
            }
            listOf(MarketSegment.NSE, MarketSegment.BSE, MarketSegment.MCX).forEach { seg ->
                startSegmentInstance(seg, FeedType.ANGEL_ONE_LIVE)
            }
            if (activeInstances[MarketSegment.CRYPTO]?.feedType != FeedType.BINANCE_LIVE) {
                startSegmentInstance(MarketSegment.CRYPTO, FeedType.BINANCE_LIVE)
            }
            if (activeInstances[MarketSegment.US_STOCK]?.feedType != FeedType.US_STOCKS_LIVE) {
                startSegmentInstance(MarketSegment.US_STOCK, FeedType.US_STOCKS_LIVE)
            }
            if (activeInstances[MarketSegment.FOREX]?.feedType != FeedType.FOREX_LIVE) {
                startSegmentInstance(MarketSegment.FOREX, FeedType.FOREX_LIVE)
            }
        }
        refreshFeedHealthState()
    }

    override suspend fun updateBrokerSettings(settings: BrokerFeedSettings) {
        credentialsStore.updateSettings(settings)
        simulatedFeed.tickIntervalMs = settings.simulatedTickIntervalMs
        _segmentConfigs.value = settings.segmentConfigs
        ensureUniverseLoaded()

        // Phase 1: Stop all existing segment instances first so shared broker ref-counts reach 0
        // and flush stale session tokens before re-authenticating once with updated credentials.
        settings.segmentConfigs.values.forEach { cfg ->
            activeInstances.remove(cfg.segment)?.stop()
            if (!cfg.isEnabled) {
                segmentLiveStatuses[cfg.segment] = LiveConnectionStatus.DISCONNECTED to "Disabled"
            }
        }
        // Phase 2: Start enabled segment instances
        if (!isAppInBackground) {
            settings.segmentConfigs.values.forEach { cfg ->
                if (cfg.isEnabled) {
                    startSegmentInstance(cfg.segment, cfg.feedType)
                }
            }
        }
        refreshFeedHealthState()
    }

    override suspend fun reconnectActiveFeed() {
        if (isAppInBackground) return
        val liveSegments = MarketSegment.entries.mapNotNull { seg ->
            val cfg = _segmentConfigs.value[seg]
            if (cfg != null && cfg.isEnabled && cfg.feedType != FeedType.SIMULATED) cfg else null
        }
        // Phase 1: Stop all active live handles first so shared broker ref-counts reach 0 cleanly
        liveSegments.forEach { cfg ->
            activeInstances.remove(cfg.segment)?.stop()
        }
        // Phase 2: Re-open one clean connection per shared FeedType
        liveSegments.forEach { cfg ->
            startSegmentInstance(cfg.segment, cfg.feedType)
        }
        refreshFeedHealthState()
    }

    override suspend fun reconnectSegment(segment: MarketSegment) {
        val cfg = _segmentConfigs.value[segment] ?: return
        val enabledCfg = cfg.copy(isEnabled = true)
        val updated = _segmentConfigs.value.toMutableMap().apply { put(segment, enabledCfg) }
        _segmentConfigs.value = updated
        credentialsStore.updateSegmentConfig(enabledCfg)
        if (!isAppInBackground) {
            if (enabledCfg.feedType == FeedType.SIMULATED) {
                startSegmentInstance(segment, enabledCfg.feedType)
            } else {
                // Shared broker feeds (e.g. Angel One across NSE/BSE/MCX) are reference-counted;
                // stop all segments sharing this feedType first so ref-count reaches 0 cleanly.
                val peerSegments = updated.values
                    .filter { it.isEnabled && it.feedType == enabledCfg.feedType }
                    .map { it.segment }
                peerSegments.forEach { seg -> activeInstances.remove(seg)?.stop() }
                peerSegments.forEach { seg -> startSegmentInstance(seg, enabledCfg.feedType) }
            }
        }
        refreshFeedHealthState()
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val segment = symbolToSegment[symbol] ?: instrumentDao.getBySymbol(symbol)?.segment ?: return
        val instance = activeInstances[segment]
        val cfg = _segmentConfigs.value[segment]
        val status = segmentLiveStatuses[segment]?.first ?: LiveConnectionStatus.DISCONNECTED
        if (instance != null && cfg != null && (cfg.feedType == FeedType.SIMULATED || status == LiveConnectionStatus.CONNECTED)) {
            instance.nudgePrice(symbol, percentDelta)
        } else {
            simulatedFeed.nudgePrice(symbol, percentDelta)
        }
    }

    override suspend fun searchLiveInstruments(
        query: String,
        segmentFilter: MarketSegment?,
        typeFilter: InstrumentType?
    ): Result<List<AngelScripSearchResult>> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return Result.success(emptyList())

        val combined = LinkedHashMap<String, AngelScripSearchResult>()
        val wantsIndianExchange = segmentFilter == null ||
            segmentFilter == MarketSegment.NSE ||
            segmentFilter == MarketSegment.BSE ||
            segmentFilter == MarketSegment.MCX

        var angelError: Throwable? = null
        if (wantsIndianExchange) {
            val angel = feedFactory.getAngelOneFeed()
            if (angel != null) {
                angel.searchLiveScrips(trimmed, segmentFilter, typeFilter)
                    .onSuccess { list ->
                        list.forEach { item ->
                            combined.putIfAbsent(item.symbol.uppercase(), item)
                        }
                    }
                    .onFailure { err ->
                        angelError = err
                    }
            }
        }

        // Supplement with public Yahoo Finance global/NSE/BSE/Crypto/Forex search when Angel One
        // returned fewer than 12 results or when searching global/crypto/forex segments.
        if (combined.size < 12) {
            val yahooResults = runCatching {
                com.example.data.feed.live.PublicInstrumentSearchClient.search(
                    rawQuery = trimmed,
                    segmentFilter = segmentFilter,
                    typeFilter = typeFilter,
                    limit = 20
                )
            }.getOrDefault(emptyList())
            yahooResults.forEach { item ->
                combined.putIfAbsent(item.symbol.uppercase(), item)
            }
        }

        return if (combined.isNotEmpty() || angelError == null) {
            Result.success(combined.values.take(35))
        } else {
            // Return empty list rather than blocking UI with credential error when offline
            Result.success(emptyList())
        }
    }

    override suspend fun addLiveInstrument(result: AngelScripSearchResult): Result<Instrument> {
        val existing = instrumentDao.getBySymbol(result.symbol)
        val isYahooToken = result.symbolToken.startsWith(com.example.data.feed.live.PublicInstrumentSearchClient.YAHOO_TOKEN_PREFIX)
        val isCustomToken = result.symbolToken.startsWith(com.example.data.feed.live.PublicInstrumentSearchClient.CUSTOM_TOKEN_PREFIX)
        val angel = feedFactory.getAngelOneFeed()

        val quote = when {
            isYahooToken -> {
                val yahooSym = result.symbolToken.removePrefix(com.example.data.feed.live.PublicInstrumentSearchClient.YAHOO_TOKEN_PREFIX)
                com.example.data.feed.live.PublicInstrumentSearchClient.fetchPublicQuote(yahooSym)
            }
            isCustomToken -> {
                val yahooSym = com.example.data.feed.live.PublicInstrumentSearchClient.resolveYahooSymbolForAppSymbol(
                    result.symbol,
                    result.segment
                )
                com.example.data.feed.live.PublicInstrumentSearchClient.fetchPublicQuote(yahooSym)
            }
            else -> {
                val angelQuote = runCatching {
                    angel?.fetchQuoteForToken(result.exchange, result.symbolToken)
                }.getOrNull()
                angelQuote ?: run {
                    val yahooSym = com.example.data.feed.live.PublicInstrumentSearchClient.resolveYahooSymbolForAppSymbol(
                        result.symbol,
                        result.segment
                    )
                    com.example.data.feed.live.PublicInstrumentSearchClient.fetchPublicQuote(yahooSym)
                }
            }
        }

        val resolvedLtp = quote?.ltp?.takeIf { it > BigDecimal.ZERO }
            ?: existing?.ltp?.takeIf { it > BigDecimal.ZERO }
            ?: BigDecimal("100.00")
        val resolvedPrevClose = quote?.close?.takeIf { it > BigDecimal.ZERO }
            ?: existing?.previousClose?.takeIf { it > BigDecimal.ZERO }
            ?: resolvedLtp
        val resolvedHigh = quote?.high?.takeIf { it > BigDecimal.ZERO }
            ?: existing?.dayHigh?.max(resolvedLtp)
            ?: resolvedLtp
        val resolvedLow = quote?.low?.takeIf { it > BigDecimal.ZERO }
            ?: existing?.dayLow?.min(resolvedLtp)
            ?: resolvedLtp

        val initialSpark = existing?.sparkline?.takeIf { it.size >= 4 }
            ?: listOf(resolvedPrevClose, resolvedLow, resolvedHigh, resolvedLtp)

        val entity = InstrumentEntity(
            symbol = result.symbol,
            displayName = result.displayName,
            segment = result.segment,
            type = result.instrumentType,
            lotSize = result.lotSize.coerceAtLeast(1),
            tickSize = result.tickSize,
            ltp = resolvedLtp,
            previousClose = resolvedPrevClose,
            dayHigh = resolvedHigh,
            dayLow = resolvedLow,
            volume = quote?.tradeVolume ?: existing?.volume ?: 0L,
            expiryLabel = result.expiryLabel,
            strikePrice = result.strikePrice,
            optionType = result.optionType,
            supportsIntraday = true,
            supportsCarryForward = true,
            sparkline = initialSpark,
            lastTickDirection = resolvedLtp.compareTo(resolvedPrevClose)
        )

        instrumentDao.upsertAll(listOf(entity))
        instrumentCache[entity.symbol] = entity
        publishInstrumentsSnapshot()
        val updatedUniverse = instrumentCache.values.map { it.toDomain() }
        populateUniverse(updatedUniverse)

        if (!isYahooToken && !isCustomToken && angel != null && result.exchangeTypeCode > 0) {
            runCatching {
                angel.registerAndSubscribeToken(
                    AngelOnePriceFeed.SmartApiTokenMapping(
                        symbol = result.symbol,
                        exchangeType = result.exchangeTypeCode,
                        token = result.symbolToken
                    )
                )
            }
        }

        if (quote?.ltp != null && quote.ltp > BigDecimal.ZERO && result.segment !in _suspendedSegments.value) {
            _ticks.emit(
                PriceTick(
                    symbol = result.symbol,
                    ltp = resolvedLtp,
                    timestampMillis = System.currentTimeMillis(),
                    previousClose = resolvedPrevClose,
                    dayHigh = resolvedHigh,
                    dayLow = resolvedLow,
                    volume = quote.tradeVolume
                )
            )
        }

        return Result.success(entity.toDomain())
    }

    override suspend fun addCustomInstrument(
        symbol: String,
        segment: MarketSegment,
        displayName: String?
    ): Result<Instrument> {
        val clean = symbol.trim().uppercase()
        if (clean.length < 2) {
            return Result.failure(IllegalArgumentException("Enter at least 2 characters for symbol"))
        }
        val existing = instrumentDao.getBySymbol(clean)
        if (existing != null) {
            return Result.success(existing.toDomain())
        }
        val inferredType = when {
            clean.endsWith("CE") || clean.endsWith("PE") -> InstrumentType.OPTIONS
            clean.endsWith("FUT") -> InstrumentType.FUTURES
            else -> InstrumentType.STOCK
        }
        val synthetic = AngelScripSearchResult(
            exchange = segment.label,
            tradingSymbol = clean,
            symbol = clean,
            symbolToken = "${com.example.data.feed.live.PublicInstrumentSearchClient.CUSTOM_TOKEN_PREFIX}$clean",
            displayName = displayName?.takeIf { it.isNotBlank() } ?: "$clean (${segment.label})",
            segment = segment,
            instrumentType = inferredType,
            lotSize = 1,
            tickSize = if (segment == MarketSegment.FOREX) BigDecimal("0.0001") else BigDecimal("0.05"),
            expiryLabel = null,
            strikePrice = null,
            optionType = null,
            exchangeTypeCode = 0
        )
        return addLiveInstrument(synthetic)
    }

    override suspend fun ensureInstrumentAvailable(
        symbol: String,
        preferredSegment: MarketSegment?,
        fallbackPrice: Double?
    ): Result<Instrument> {
        val clean = symbol.trim().uppercase(Locale.US)
        if (clean.length < 2) {
            return Result.failure(IllegalArgumentException("Invalid symbol: $symbol"))
        }

        // 1. Check in-memory cache first (exact, case-insensitive, or index/MCX alias).
        val cachedList = instrumentCache.values.map { it.toDomain() }
        val existingCached = cachedList.firstOrNull { it.symbol.equals(clean, ignoreCase = true) }
            ?: run {
                val quotesMap = cachedList.associateBy { it.symbol.uppercase(Locale.US) }
                val underlying = com.example.domain.options.OptionChainEligibility
                    .resolveUnderlyingForSymbol(clean) ?: clean
                com.example.ui.components.resolveLiveInstrument(clean, quotesMap, underlying)
            }
        if (existingCached != null) {
            return Result.success(existingCached)
        }

        // 2. Check Room DB directly in case initial seeding hasn't published yet.
        val fromDb = instrumentDao.getBySymbol(clean)
        if (fromDb != null) {
            instrumentCache[fromDb.symbol] = fromDb
            publishInstrumentsSnapshot()
            return Result.success(fromDb.toDomain())
        }

        // 3. Create & register the instrument immediately so UI never stalls on "Loading instrument...",
        //    and asynchronously refresh live quote + Angel One subscription in the background.
        val segment = preferredSegment ?: com.example.domain.scan.ScanUniverse.defaultSegment(clean)
        val inferredType = when {
            clean.endsWith("CE") || clean.endsWith("PE") -> InstrumentType.OPTIONS
            clean.endsWith("FUT") -> InstrumentType.FUTURES
            segment == MarketSegment.MCX -> InstrumentType.FUTURES
            else -> InstrumentType.STOCK
        }
        val tickSize = when (segment) {
            MarketSegment.FOREX -> BigDecimal("0.0001")
            MarketSegment.MCX -> BigDecimal("0.10")
            else -> BigDecimal("0.05")
        }

        val quickQuote = if (fallbackPrice == null || fallbackPrice <= 0.0) {
            withTimeoutOrNull(1_500L) {
                runCatching {
                    val yahooSym = com.example.data.feed.live.PublicInstrumentSearchClient
                        .resolveYahooSymbolForAppSymbol(clean, segment)
                    com.example.data.feed.live.PublicInstrumentSearchClient.fetchPublicQuote(yahooSym)
                }.getOrNull()
            }
        } else {
            null
        }

        val initialLtp = quickQuote?.ltp?.takeIf { it > BigDecimal.ZERO }
            ?: fallbackPrice?.takeIf { it.isFinite() && it > 0.0 }
                ?.let { RiskMath.roundToTick(BigDecimal.valueOf(it), tickSize) }
            ?: BigDecimal("100.00")
        val initialPrevClose = quickQuote?.close?.takeIf { it > BigDecimal.ZERO } ?: initialLtp
        val initialHigh = quickQuote?.high?.takeIf { it > BigDecimal.ZERO } ?: initialLtp
        val initialLow = quickQuote?.low?.takeIf { it > BigDecimal.ZERO } ?: initialLtp

        val entity = InstrumentEntity(
            symbol = clean,
            displayName = "$clean (${segment.label})",
            segment = segment,
            type = inferredType,
            lotSize = 1,
            tickSize = tickSize,
            ltp = initialLtp,
            previousClose = initialPrevClose,
            dayHigh = initialHigh,
            dayLow = initialLow,
            volume = quickQuote?.tradeVolume ?: 0L,
            expiryLabel = null,
            strikePrice = null,
            optionType = null,
            supportsIntraday = true,
            supportsCarryForward = true,
            sparkline = listOf(initialPrevClose, initialLow, initialHigh, initialLtp),
            lastTickDirection = initialLtp.compareTo(initialPrevClose)
        )

        instrumentDao.upsertAll(listOf(entity))
        instrumentCache[entity.symbol] = entity
        publishInstrumentsSnapshot()
        populateUniverse(instrumentCache.values.map { it.toDomain() })

        // Background live quote refresh & broker subscription for immediate ticking.
        appScope.launch(Dispatchers.IO) {
            guarded("subscribing newly ensured instrument $clean") {
                if (segment == MarketSegment.NSE || segment == MarketSegment.BSE || segment == MarketSegment.MCX) {
                    feedFactory.getAngelOneFeed()?.ensureSymbolsSubscribed(listOf(clean))
                }
                if (quickQuote == null) {
                    val yahooSym = com.example.data.feed.live.PublicInstrumentSearchClient
                        .resolveYahooSymbolForAppSymbol(clean, segment)
                    val fetched = com.example.data.feed.live.PublicInstrumentSearchClient.fetchPublicQuote(yahooSym)
                    if (fetched?.ltp != null && fetched.ltp > BigDecimal.ZERO) {
                        handleIncomingTick(
                            tick = PriceTick(
                                symbol = clean,
                                ltp = RiskMath.roundToTick(fetched.ltp, tickSize),
                                timestampMillis = System.currentTimeMillis(),
                                previousClose = fetched.close?.let { RiskMath.roundToTick(it, tickSize) },
                                dayHigh = fetched.high?.let { RiskMath.roundToTick(it, tickSize) },
                                dayLow = fetched.low?.let { RiskMath.roundToTick(it, tickSize) },
                                volume = fetched.tradeVolume
                            ),
                            fromLiveFeed = false,
                            fromFallbackSimulator = false
                        )
                    }
                }
            }
        }

        return Result.success(entity.toDomain())
    }

    override suspend fun fetchLiveOptionChain(
        underlying: String,
        expiry: String?,
        strikeWindow: Int,
        previousOiMap: Map<String, Long>
    ): Result<OptionChainSnapshot> {
        val angel = feedFactory.getAngelOneFeed()
            ?: return Result.failure(IllegalStateException("Angel One live feed unavailable"))
        return angel.fetchLiveOptionChainSnapshot(
            underlying = underlying,
            requestedExpiry = expiry,
            strikeWindow = strikeWindow,
            previousOiMap = previousOiMap
        )
    }

    override suspend fun addOptionLegToWatchlist(leg: OptionLegQuote): Result<Instrument> {
        val result = addLiveInstrument(
            AngelScripSearchResult(
                exchange = leg.exchange,
                tradingSymbol = leg.tradingSymbol,
                symbol = leg.symbol,
                symbolToken = leg.symbolToken,
                displayName = "${leg.exchange} Option • ${leg.tradingSymbol}",
                segment = leg.segment,
                instrumentType = InstrumentType.OPTIONS,
                lotSize = leg.lotSize,
                tickSize = leg.tickSize,
                expiryLabel = leg.expiryLabel,
                strikePrice = leg.strikePrice,
                optionType = leg.optionType,
                exchangeTypeCode = leg.exchangeTypeCode
            )
        )
        if (result.isSuccess && leg.ltp > BigDecimal.ZERO && leg.symbolToken.startsWith("SEED_", ignoreCase = true)) {
            val inst = result.getOrNull()
            if (inst != null) {
                val rounded = RiskMath.roundToTick(leg.ltp, leg.tickSize)
                handleIncomingTick(
                    tick = PriceTick(
                        symbol = inst.symbol,
                        ltp = rounded,
                        timestampMillis = System.currentTimeMillis(),
                        previousClose = rounded,
                        dayHigh = rounded,
                        dayLow = rounded,
                        volume = leg.volume.coerceAtLeast(1_000L)
                    ),
                    fromLiveFeed = false,
                    fromFallbackSimulator = true
                )
                return Result.success(inst.copy(ltp = rounded, previousClose = rounded, dayHigh = rounded, dayLow = rounded))
            }
        }
        return result
    }

    override fun observeOptionTokenTicks(): Flow<TokenLiveTick> {
        return feedFactory.getAngelOneFeed()?.tokenTicks ?: emptyFlow()
    }

    override suspend fun refreshScripMaster(): Result<Int> {
        val angel = feedFactory.getAngelOneFeed()
            ?: return Result.failure(IllegalStateException("Angel One live feed unavailable"))
        return angel.ensureScripMasterLoaded(forceRefresh = true)
    }

    fun onAppBackground() {
        isAppInBackground = true
        activeInstances.values.forEach { instance ->
            instance.stop()
        }
        refreshFeedHealthState()
        marketDepthRepository?.stopCryptoDepth()
        appScope.launch(Dispatchers.IO) {
            guarded("flushing instruments on background") {
                flushDirtyInstrumentsToDb()
            }
        }
    }

    fun onAppForeground() {
        isAppInBackground = false
        _segmentConfigs.value.values.forEach { cfg ->
            if (cfg.isEnabled) {
                startSegmentInstance(cfg.segment, cfg.feedType)
            }
        }
        refreshFeedHealthState()
    }

    private fun startSegmentInstance(segment: MarketSegment, feedType: FeedType) {
        activeInstances.remove(segment)?.stop()
        val bundle = feedFactory.create(
            feedType = feedType,
            simulatedTickIntervalMs = credentialsStore.getCurrent().simulatedTickIntervalMs
        )
        val instance = ActiveFeedInstance(
            segment = segment,
            feedType = feedType,
            feed = bundle.feed,
            liveStatusSource = bundle.liveStatusSource,
            statusDetailSource = bundle.statusDetailSource,
            scope = appScope,
            symbolToSegment = { symbol -> symbolToSegment[symbol] },
            onTick = { tick, fromLiveFeed ->
                // Same reasoning as the fallback collector, and it matters more here: this is the
                // real feed, and the flow collecting it dies with the first exception that escapes.
                guarded("handling a ${segment.name} tick for ${tick.symbol}") {
                    handleIncomingTick(tick, fromLiveFeed = fromLiveFeed, fromFallbackSimulator = false)
                }
            },
            onStatusUpdated = { seg, status, detail ->
                val prev = segmentLiveStatuses.put(seg, status to detail)
                if (prev?.first != status) {
                    refreshFeedHealthState()
                } else if (prev.second != detail) {
                    healthRefreshDirty.set(true)
                }
            }
        )
        if (cachedUniverse.isNotEmpty()) {
            instance.setUniverse(cachedUniverse)
        }
        activeInstances[segment] = instance
        instance.start()

        if (segment == MarketSegment.CRYPTO) {
            if (feedType == FeedType.BINANCE_LIVE || feedType == FeedType.CRYPTO_FO_LIVE) {
                val cryptoSymbols = cachedUniverse
                    .filter { it.segment == MarketSegment.CRYPTO }
                    .map { it.symbol }
                marketDepthRepository?.startCryptoDepth(cryptoSymbols)
            } else {
                marketDepthRepository?.stopCryptoDepth()
            }
        }
    }

    private suspend fun ensureUniverseLoaded() {
        if (cachedUniverse.isEmpty() || symbolToSegment.isEmpty() || instrumentCache.isEmpty()) {
            val entities = instrumentDao.getAllOnce()
            syncCacheFromEntities(entities)
            populateUniverse(entities.map { it.toDomain() })
        }
    }

    private fun syncCacheFromEntities(entities: List<InstrumentEntity>) {
        entities.forEach { entity ->
            instrumentCache.putIfAbsent(entity.symbol, entity)
            livePriceCache.seedReloadedFromDisk(
                key = ExchangeTokenKey.forSymbol(entity.segment, entity.symbol),
                symbol = entity.symbol,
                ltp = entity.ltp,
                lastKnownExchangeTs = 0L,
                previousClose = entity.previousClose,
                dayHigh = entity.dayHigh,
                dayLow = entity.dayLow,
                volume = entity.volume
            )
        }
        publishInstrumentsSnapshot()
    }

    private fun publishInstrumentsSnapshot() {
        val snapshot = instrumentCache.values
            .asSequence()
            .map { it.toDomain() }
            .sortedWith(compareBy<Instrument>({ it.segment.name }, { it.symbol }))
            .toList()
        _instrumentsState.value = snapshot
    }

    private suspend fun flushDirtyInstrumentsToDb() {
        if (dirtySymbols.isEmpty()) return
        val batch = ArrayList<InstrumentEntity>()
        val iterator = dirtySymbols.iterator()
        while (iterator.hasNext()) {
            val sym = iterator.next()
            iterator.remove()
            instrumentCache[sym]?.let { batch.add(it) }
        }
        if (batch.isNotEmpty()) {
            instrumentDao.upsertAll(batch)
        }
    }

    private fun syncFallbackSimulatorRunning() {
        synchronized(healthRefreshLock) {
            val needsFallback = !isAppInBackground && _segmentConfigs.value.values.any { cfg ->
                if (cfg.feedType == FeedType.SIMULATED) return@any false
                val status = segmentLiveStatuses[cfg.segment]?.first ?: LiveConnectionStatus.DISCONNECTED
                val connectedLive = cfg.isEnabled && status == LiveConnectionStatus.CONNECTED
                !connectedLive && cfg.segment !in _openPositionSegments.value
            }
            if (needsFallback && !fallbackSimRunning) {
                fallbackSimRunning = true
                simulatedFeed.start()
            } else if (!needsFallback && fallbackSimRunning) {
                fallbackSimRunning = false
                simulatedFeed.stop()
            }
        }
    }

    private fun populateUniverse(universe: List<Instrument>) {
        cachedUniverse = universe
        universe.forEach { symbolToSegment[it.symbol] = it.segment }
        simulatedFeed.setUniverse(universe)
        activeInstances.values.forEach { it.setUniverse(universe) }
    }

    private fun attachProcessLifecycleObserver() {
        runCatching {
            val mainLooper = Looper.getMainLooper()
            if (mainLooper != null) {
                Handler(mainLooper).post {
                    runCatching {
                        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
                            override fun onStart(owner: LifecycleOwner) = onAppForeground()
                            override fun onStop(owner: LifecycleOwner) = onAppBackground()
                        })
                    }
                }
            }
        }
    }

    private suspend fun handleIncomingTick(
        tick: PriceTick,
        fromLiveFeed: Boolean,
        fromFallbackSimulator: Boolean
    ) {
        val existing = instrumentCache[tick.symbol]
            ?: instrumentDao.getBySymbol(tick.symbol)?.also { instrumentCache[it.symbol] = it }
        val segment = symbolToSegment[tick.symbol] ?: existing?.segment?.also {
            symbolToSegment[tick.symbol] = it
        }
        val config = segment?.let { _segmentConfigs.value[it] }
        val liveStatus = segment?.let { segmentLiveStatuses[it]?.first } ?: LiveConnectionStatus.DISCONNECTED

        val allowed = shouldEmitSegmentTick(
            segment = segment,
            fromLiveFeed = fromLiveFeed,
            fromFallbackSimulator = fromFallbackSimulator,
            config = config,
            liveStatus = liveStatus,
            openPositionSegments = _openPositionSegments.value
        )
        if (!allowed || segment == null) return

        val receiveTime = if (tick.receiveTimeMillis > 0L) tick.receiveTimeMillis else System.currentTimeMillis()
        val ts = tick.timestampMillis.takeIf { it > 0L } ?: receiveTime
        val cacheKey = if (!tick.exchange.isNullOrBlank() && !tick.token.isNullOrBlank()) {
            ExchangeTokenKey.of(tick.exchange, tick.token)
        } else {
            ExchangeTokenKey.forSymbol(segment, tick.symbol)
        }
        val cacheResult = livePriceCache.putTick(
            key = cacheKey,
            symbol = tick.symbol,
            ltp = tick.ltp,
            exchangeTimestampMillis = ts,
            receiveTimeMillis = receiveTime,
            previousClose = tick.previousClose,
            dayHigh = tick.dayHigh,
            dayLow = tick.dayLow,
            volume = tick.volume,
            source = if (fromLiveFeed) "live-feed" else if (fromFallbackSimulator) "fallback-sim" else "sim",
            isSimulated = !fromLiveFeed
        )
        when (cacheResult) {
            is CacheUpdateResult.IgnoredOutOfOrder -> {
                Log.d(TAG, "Ignored out-of-order tick for ${tick.symbol}: incoming=${cacheResult.incomingExchangeTs} < cached=${cacheResult.cachedExchangeTs}")
                return
            }
            is CacheUpdateResult.IgnoredInvalid -> {
                Log.w(TAG, "Ignored invalid tick for ${tick.symbol}: ${cacheResult.reason}")
                return
            }
            is CacheUpdateResult.Accepted -> Unit
        }

        lastTickTimestamps[segment] = ts
        if (fromLiveFeed || (!fromFallbackSimulator && tick.previousClose != null)) {
            liveSyncedSymbols.add(tick.symbol.uppercase())
        }

        if (existing != null) {
            val direction = tick.ltp.compareTo(existing.ltp)
            val updatedSpark = when {
                tick.sparkline != null && tick.sparkline.size >= 4 -> tick.sparkline
                direction != 0 -> (existing.sparkline + tick.ltp).takeLast(24)
                else -> existing.sparkline
            }
            val updated = existing.copy(
                ltp = tick.ltp,
                previousClose = tick.previousClose ?: existing.previousClose,
                dayHigh = tick.dayHigh ?: existing.dayHigh.max(tick.ltp),
                dayLow = tick.dayLow ?: existing.dayLow.min(tick.ltp),
                volume = tick.volume ?: existing.volume,
                sparkline = updatedSpark,
                lastTickDirection = if (direction != 0) direction else existing.lastTickDirection
            )
            instrumentCache[tick.symbol] = updated
            dirtySymbols.add(tick.symbol)
            uiSnapshotDirty.set(true)
        }

        val enrichedTick = if (tick.receiveTimeMillis > 0L && tick.timestampMillis > 0L) {
            tick
        } else {
            tick.copy(timestampMillis = ts, receiveTimeMillis = receiveTime)
        }
        healthRefreshDirty.set(true)
        _rawTicks.emit(enrichedTick)
        _ticks.emit(enrichedTick)
    }

    private fun refreshFeedHealthState() = synchronized(healthRefreshLock) {
        lastHealthRefreshMillis = System.currentTimeMillis()
        healthRefreshDirty.set(false)
        val configs = _segmentConfigs.value
        val openSegs = _openPositionSegments.value
        val suspendedSet = mutableSetOf<MarketSegment>()

        val segMap = MarketSegment.entries.associateWith { seg ->
            val cfg = configs[seg] ?: SegmentFeedConfig(seg, FeedType.SIMULATED, true)
            val (rawStatus, rawDetail) = segmentLiveStatuses[seg] ?: (
                if (cfg.feedType == FeedType.SIMULATED && cfg.isEnabled) {
                    LiveConnectionStatus.CONNECTED to "Simulated 1s feed"
                } else {
                    LiveConnectionStatus.DISCONNECTED to "Disconnected"
                }
                )
            val ts = lastTickTimestamps[seg]
            val activeInstance = activeInstances[seg]
            val isDelayedFeed = activeInstance?.isDelayedSource ?: cfg.feedType.isDelayedByDefault
            val depthCap = if (!cfg.isEnabled) {
                DepthCapability.NONE
            } else {
                activeInstance?.depthCapability ?: cfg.feedType.defaultDepthCapability
            }
            marketDepthRepository?.updateSegmentCapability(seg, depthCap)

            val badge = when {
                cfg.feedType == FeedType.SIMULATED && cfg.isEnabled -> SegmentBadgeMode.SIMULATED
                cfg.isEnabled && rawStatus == LiveConnectionStatus.CONNECTED && isDelayedFeed -> SegmentBadgeMode.DELAYED
                cfg.isEnabled && rawStatus == LiveConnectionStatus.CONNECTED -> SegmentBadgeMode.LIVE
                seg in openSegs && rawStatus != LiveConnectionStatus.CONNECTING -> {
                    suspendedSet.add(seg)
                    SegmentBadgeMode.SUSPENDED
                }
                else -> SegmentBadgeMode.DELAYED
            }

            val detail = when (badge) {
                SegmentBadgeMode.LIVE -> "${cfg.feedType.label} Live"
                SegmentBadgeMode.SIMULATED -> "Simulated 1s feed"
                SegmentBadgeMode.SUSPENDED -> "FEED LOST — ${seg.label} risk controls suspended ($rawDetail)"
                SegmentBadgeMode.DELAYED -> when {
                    !cfg.isEnabled -> "Feed disabled — simulated fallback"
                    rawStatus == LiveConnectionStatus.CONNECTED && isDelayedFeed ->
                        rawDetail.ifBlank { "${cfg.feedType.label} — delayed public quotes" }
                    rawStatus == LiveConnectionStatus.CONNECTING && seg in openSegs ->
                        "${cfg.feedType.label} connecting (risk controls paused during handshake)"
                    rawStatus == LiveConnectionStatus.CONNECTING ->
                        "${cfg.feedType.label} connecting..."
                    else -> "${cfg.feedType.label} offline ($rawDetail) — simulated fallback"
                }
            }

            SegmentFeedStatus(
                segment = seg,
                badge = badge,
                lastTickMillis = ts,
                detail = detail,
                activeFeedType = cfg.feedType,
                connectionStatus = if (cfg.feedType == FeedType.SIMULATED && cfg.isEnabled) {
                    LiveConnectionStatus.CONNECTED
                } else {
                    rawStatus
                },
                isEnabled = cfg.isEnabled,
                depthCapability = depthCap
            )
        }

        _segmentStatuses.value = segMap
        _suspendedSegments.value = suspendedSet
        _riskControlsSuspended.value = suspendedSet.isNotEmpty()
        _suspendedBannerMessage.value = if (suspendedSet.isNotEmpty()) {
            val names = MarketSegment.entries.filter { it in suspendedSet }.joinToString("/") { it.label }
            "FEED LOST — $names risk controls suspended."
        } else {
            ""
        }

        // Update independent per-FeedType connection status map
        val feedStatusMap = FeedType.entries.associateWith { ft ->
            val matching = segMap.values.filter { it.activeFeedType == ft && it.isEnabled }
            when {
                matching.isEmpty() -> LiveConnectionStatus.DISCONNECTED
                matching.any { it.connectionStatus == LiveConnectionStatus.CONNECTED } -> LiveConnectionStatus.CONNECTED
                matching.any { it.connectionStatus == LiveConnectionStatus.RECONNECTING } -> LiveConnectionStatus.RECONNECTING
                matching.any { it.connectionStatus == LiveConnectionStatus.CONNECTING } -> LiveConnectionStatus.CONNECTING
                matching.any { it.connectionStatus == LiveConnectionStatus.ERROR } -> LiveConnectionStatus.ERROR
                else -> LiveConnectionStatus.DISCONNECTED
            }
        }
        _feedStatusMap.value = feedStatusMap

        // Summary connection status for legacy header/badges
        val anyLiveConnected = segMap.values.any { it.badge == SegmentBadgeMode.LIVE }
        val anyConnecting = segMap.values.any {
            it.activeFeedType != FeedType.SIMULATED &&
                it.isEnabled &&
                (it.connectionStatus == LiveConnectionStatus.CONNECTING ||
                    it.connectionStatus == LiveConnectionStatus.RECONNECTING)
        }
        _liveConnectionStatus.value = when {
            anyLiveConnected -> LiveConnectionStatus.CONNECTED
            anyConnecting -> LiveConnectionStatus.RECONNECTING
            suspendedSet.isNotEmpty() -> LiveConnectionStatus.ERROR
            else -> LiveConnectionStatus.DISCONNECTED
        }

        val liveLabels = segMap.values
            .filter { it.badge == SegmentBadgeMode.LIVE }
            .map { "${it.segment.label}: ${it.activeFeedType.label}" }
        _liveStatusMessage.value = when {
            suspendedSet.isNotEmpty() -> _suspendedBannerMessage.value
            liveLabels.isNotEmpty() -> liveLabels.joinToString(" • ")
            else -> "Simulated / fallback active"
        }

        val primaryLive = segMap.values.firstOrNull { it.badge == SegmentBadgeMode.LIVE }?.activeFeedType
            ?: FeedType.SIMULATED
        _activeFeedType.value = primaryLive
        _connectionState.value = when {
            suspendedSet.isNotEmpty() -> FeedConnectionState.Disconnected(
                FeedSourceType.SIMULATED,
                _suspendedBannerMessage.value
            )
            anyConnecting && !anyLiveConnected -> FeedConnectionState.Connecting(FeedSourceType.SIMULATED)
            else -> FeedConnectionState.Connected(
                FeedSourceType.SIMULATED,
                _liveStatusMessage.value
            )
        }
        syncFallbackSimulatorRunning()
    }

    override suspend fun ensureEquityInstrument(
        symbol: String,
        displayName: String,
        ltp: BigDecimal,
        previousClose: BigDecimal,
        dayHigh: BigDecimal,
        dayLow: BigDecimal,
        volume: Long,
        segment: MarketSegment
    ) {
        val cleanSymbol = symbol.trim().uppercase()
        if (cleanSymbol.isBlank()) return
        val existing = instrumentCache[cleanSymbol] ?: instrumentDao.getBySymbol(cleanSymbol)
        if (existing != null) return
        val safeLtp = ltp.max(BigDecimal("0.05"))
        val safePrev = previousClose.takeIf { it > BigDecimal.ZERO } ?: safeLtp
        val safeHigh = dayHigh.max(safeLtp)
        val safeLow = dayLow.takeIf { it > BigDecimal.ZERO }?.min(safeLtp) ?: safeLtp
        val spark = listOf(
            safePrev,
            safePrev.add(safeLtp).divide(BigDecimal("2"), 2, java.math.RoundingMode.HALF_UP),
            safeLow,
            safeHigh,
            safeLtp
        )
        val entity = InstrumentEntity(
            symbol = cleanSymbol,
            displayName = displayName.ifBlank { cleanSymbol },
            segment = segment,
            type = InstrumentType.STOCK,
            lotSize = 1,
            tickSize = BigDecimal("0.05"),
            ltp = safeLtp,
            previousClose = safePrev,
            dayHigh = safeHigh,
            dayLow = safeLow,
            volume = volume.coerceAtLeast(1L),
            expiryLabel = null,
            strikePrice = null,
            optionType = null,
            supportsIntraday = true,
            supportsCarryForward = true,
            sparkline = spark,
            lastTickDirection = if (safeLtp >= safePrev) 1 else -1
        )
        instrumentDao.upsertAll(listOf(entity))
        instrumentCache[entity.symbol] = entity
        publishInstrumentsSnapshot()
        val updatedUniverse = instrumentCache.values.map { it.toDomain() }
        populateUniverse(updatedUniverse)
    }

    override fun hasLiveQuote(symbol: String): Boolean {
        val clean = symbol.trim().uppercase()
        if (clean in liveSyncedSymbols) return true
        val seg = symbolToSegment[clean] ?: instrumentCache[clean]?.segment ?: return false
        val cfg = _segmentConfigs.value[seg] ?: return false
        val status = segmentLiveStatuses[seg]?.first ?: LiveConnectionStatus.DISCONNECTED
        return cfg.isEnabled && cfg.feedType != FeedType.SIMULATED && status == LiveConnectionStatus.CONNECTED
    }

    override fun getPriceFreshness(
        symbol: String,
        segment: MarketSegment,
        instrumentType: InstrumentType,
        nowMillis: Long
    ): PriceFreshness {
        val cfg = _segmentConfigs.value[segment]
        val isSimulated = cfg?.feedType == FeedType.SIMULATED
        return livePriceCache.freshnessForSymbol(
            symbol = symbol,
            segment = segment,
            nowMillis = nowMillis,
            instrumentType = instrumentType,
            isSimulatedSegment = isSimulated
        )
    }

    override fun updateNeededBrokerSymbols(symbols: Collection<String>) {
        feedFactory.getAngelOneFeed()?.updateNeededSymbols(symbols)
    }

    override suspend fun syncLiveSpotQuotes(ticks: List<PriceTick>) {
        if (ticks.isEmpty()) return
        ensureUniverseLoaded()
        var changed = false
        for (tick in ticks) {
            if (tick.ltp <= BigDecimal.ZERO) continue
            val clean = tick.symbol.trim().uppercase()
            val existing = instrumentCache[clean] ?: instrumentDao.getBySymbol(clean)?.also {
                instrumentCache[it.symbol] = it
            } ?: continue
            val cfg = _segmentConfigs.value[existing.segment]
            val liveStatus = segmentLiveStatuses[existing.segment]?.first ?: LiveConnectionStatus.DISCONNECTED
            // Never overwrite a segment that is actively connected to a real-time broker/FX WebSocket feed.
            val hasConnectedLiveFeed = cfg != null &&
                cfg.isEnabled &&
                cfg.feedType != FeedType.SIMULATED &&
                liveStatus == LiveConnectionStatus.CONNECTED
            if (hasConnectedLiveFeed) continue

            val roundedLtp = RiskMath.roundToTick(tick.ltp.max(existing.tickSize), existing.tickSize)
            val roundedPrev = tick.previousClose
                ?.takeIf { it > BigDecimal.ZERO }
                ?.let { RiskMath.roundToTick(it, existing.tickSize) }
                ?: existing.previousClose
            val roundedHigh = tick.dayHigh
                ?.takeIf { it > BigDecimal.ZERO }
                ?.let { RiskMath.roundToTick(it, existing.tickSize).max(roundedLtp) }
                ?: existing.dayHigh.max(roundedLtp)
            val roundedLow = tick.dayLow
                ?.takeIf { it > BigDecimal.ZERO }
                ?.let { RiskMath.roundToTick(it, existing.tickSize).min(roundedLtp) }
                ?: existing.dayLow.min(roundedLtp)
            val direction = roundedLtp.compareTo(existing.ltp)
            val updatedSpark = if (direction != 0) {
                (existing.sparkline + roundedLtp).takeLast(24)
            } else {
                existing.sparkline
            }
            val updated = existing.copy(
                ltp = roundedLtp,
                previousClose = roundedPrev,
                dayHigh = roundedHigh,
                dayLow = roundedLow,
                volume = tick.volume ?: existing.volume,
                sparkline = updatedSpark,
                lastTickDirection = if (direction != 0) direction else existing.lastTickDirection
            )
            instrumentCache[clean] = updated
            livePriceCache.putTick(
                key = ExchangeTokenKey.forSymbol(existing.segment, clean),
                symbol = clean,
                ltp = roundedLtp,
                exchangeTimestampMillis = tick.timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                receiveTimeMillis = System.currentTimeMillis(),
                previousClose = roundedPrev,
                dayHigh = roundedHigh,
                dayLow = roundedLow,
                volume = tick.volume,
                source = "spot-sync",
                isSimulated = false
            )
            liveSyncedSymbols.add(clean)
            dirtySymbols.add(clean)
            simulatedFeed.updatePublicAnchor(clean, roundedLtp)
            feedFactory.updateSimulatedPublicAnchor(clean, roundedLtp)
            changed = true
        }
        if (changed) {
            publishInstrumentsSnapshot()
        }
    }

    companion object {
        private const val TAG = "MarketDataRepository"
        private const val UI_SNAPSHOT_INTERVAL_MS = 500L
        private const val BACKGROUND_POLL_SLEEP_MS = 2_500L
        private const val DB_FLUSH_INTERVAL_MS = 3_000L
        private const val BACKGROUND_DB_FLUSH_SLEEP_MS = 10_000L
        private const val HEALTH_REFRESH_MIN_INTERVAL_MS = 1_000L

        /**
         * Pure per-segment tick routing & safety predicate:
         * - Simulated-configured segment accepts ticks only from its Simulated ActiveFeedInstance.
         * - Live-configured segment accepts live ticks when enabled.
         * - Fallback SimulatedFeed ticks for a live-configured segment are allowed ONLY when:
         *   (live feed is disabled OR not CONNECTED) AND NO open positions exist in THIS segment.
         *   If open positions exist in THIS segment, fallback is blocked so ExecutionEngine pauses
         *   risk evaluation for this segment without affecting other segments.
         */
        internal fun shouldEmitSegmentTick(
            segment: MarketSegment?,
            fromLiveFeed: Boolean,
            fromFallbackSimulator: Boolean,
            config: SegmentFeedConfig?,
            liveStatus: LiveConnectionStatus,
            openPositionSegments: Set<MarketSegment>
        ): Boolean {
            if (segment == null || config == null) return false
            if (config.feedType == FeedType.SIMULATED) {
                return config.isEnabled && !fromLiveFeed && !fromFallbackSimulator
            }
            if (fromLiveFeed) {
                return config.isEnabled
            }
            if (!fromFallbackSimulator) return false
            if (config.isEnabled && liveStatus == LiveConnectionStatus.CONNECTED) return false
            return segment !in openPositionSegments
        }
    }
}
