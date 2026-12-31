package com.example.data.repository

import com.example.data.cache.LivePriceCache
import com.example.data.cache.PriceFreshness
import com.example.data.feed.live.AngelScripSearchResult
import com.example.data.feed.live.BrokerFeedSettings
import com.example.data.feed.live.FeedType
import com.example.data.feed.live.LiveConnectionStatus
import com.example.data.feed.live.SegmentFeedConfig
import com.example.data.feed.live.SegmentFeedStatus
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionLegQuote
import com.example.domain.engine.TokenLiveTick
import com.example.domain.model.FeedConnectionState
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.PriceTick
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import java.math.BigDecimal

interface MarketDataRepository {
    val instruments: Flow<List<Instrument>>
    val ticks: Flow<PriceTick>
    /** Unthrottled accepted live tick stream (one event per received valid tick). */
    val rawTicks: Flow<PriceTick> get() = ticks
    /** Process-wide thread-safe live price cache keyed by (exchange, token). */
    val livePriceCache: LivePriceCache get() = fallbackEmptyCache
    val connectionState: StateFlow<FeedConnectionState>

    val segmentConfigs: StateFlow<Map<MarketSegment, SegmentFeedConfig>>
    val activeFeedType: StateFlow<FeedType>
    val liveConnectionStatus: StateFlow<LiveConnectionStatus>
    val liveStatusMessage: StateFlow<String>
    val segmentStatuses: StateFlow<Map<MarketSegment, SegmentFeedStatus>>
    val riskControlsSuspended: StateFlow<Boolean>
    val suspendedSegments: StateFlow<Set<MarketSegment>>
    val suspendedBannerMessage: StateFlow<String>
    val brokerSettings: StateFlow<BrokerFeedSettings>

    fun observeInstrument(symbol: String): Flow<Instrument?>
    fun observeFeedStatus(): Flow<Map<FeedType, LiveConnectionStatus>>
    fun setFeedForSegment(segment: MarketSegment, feedType: FeedType)
    fun enableFeed(feedType: FeedType)
    fun disableFeed(feedType: FeedType)

    suspend fun ensureSeeded()
    suspend fun setActiveFeed(feedType: FeedType)
    suspend fun enableLiveForAllSupportedSegments()
    suspend fun updateBrokerSettings(settings: BrokerFeedSettings)
    suspend fun reconnectActiveFeed()
    suspend fun reconnectSegment(segment: MarketSegment)
    suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal)

    suspend fun searchLiveInstruments(
        query: String,
        segmentFilter: MarketSegment? = null,
        typeFilter: InstrumentType? = null
    ): Result<List<AngelScripSearchResult>> = Result.success(emptyList())

    suspend fun addLiveInstrument(result: AngelScripSearchResult): Result<Instrument> =
        Result.failure(UnsupportedOperationException("Live instrument search unavailable"))

    suspend fun addCustomInstrument(
        symbol: String,
        segment: MarketSegment = MarketSegment.NSE,
        displayName: String? = null
    ): Result<Instrument> =
        Result.failure(UnsupportedOperationException("Custom instrument creation unavailable"))

    /**
     * Ensures [symbol] exists in the live instrument universe (matching exact symbols, common
     * index/MCX aliases, or creating & subscribing a new instrument entry with optional
     * [fallbackPrice] when offline). Never blocks indefinitely on network latency.
     */
    suspend fun ensureInstrumentAvailable(
        symbol: String,
        preferredSegment: MarketSegment? = null,
        fallbackPrice: Double? = null
    ): Result<Instrument> =
        addCustomInstrument(symbol, preferredSegment ?: MarketSegment.NSE)

    suspend fun fetchLiveOptionChain(
        underlying: String,
        expiry: String? = null,
        strikeWindow: Int = 12,
        previousOiMap: Map<String, Long> = emptyMap()
    ): Result<OptionChainSnapshot> =
        Result.failure(UnsupportedOperationException("Live Option Chain unavailable"))

    suspend fun addOptionLegToWatchlist(leg: OptionLegQuote): Result<Instrument> =
        Result.failure(UnsupportedOperationException("Cannot add option contract"))

    fun observeOptionTokenTicks(): Flow<TokenLiveTick> = emptyFlow()

    suspend fun refreshScripMaster(): Result<Int> = Result.success(0)

    suspend fun ensureEquityInstrument(
        symbol: String,
        displayName: String,
        ltp: BigDecimal,
        previousClose: BigDecimal,
        dayHigh: BigDecimal,
        dayLow: BigDecimal,
        volume: Long,
        segment: MarketSegment = MarketSegment.NSE
    ) = Unit

    /**
     * True when [symbol] has received a real live quote (from a connected broker/FX/crypto feed
     * or live public market API) rather than only static seed/simulated drift values.
     */
    fun hasLiveQuote(symbol: String): Boolean = false

    /**
     * Evaluates whether [symbol]'s latest cached price is LIVE, STALE (>5s in market hours or
     * reloaded from disk after restart), or CLOSED (outside session hours).
     */
    fun getPriceFreshness(
        symbol: String,
        segment: MarketSegment,
        instrumentType: InstrumentType = InstrumentType.STOCK,
        nowMillis: Long = System.currentTimeMillis()
    ): PriceFreshness = PriceFreshness.LIVE

    /**
     * Updates the exact set of broker-fed symbols currently needed (watchlist, armed signals,
     * open paper trades, active chart) so WebSocket subscribes only to active symbols and
     * unsubscribes unused ones.
     */
    fun updateNeededBrokerSymbols(symbols: Collection<String>) = Unit

    /**
     * Pushes live spot index quotes (e.g. from Global Markets live refresh) into the repository
     * for segments not already driven by a connected live broker feed so Indices Spot and
     * Global Markets stay strictly synchronized.
     */
    suspend fun syncLiveSpotQuotes(ticks: List<PriceTick>) = Unit
}

private val fallbackEmptyCache = LivePriceCache()
