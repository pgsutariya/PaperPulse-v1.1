package com.example.data.feed.live

import android.util.Log
import com.example.data.feed.PriceFeed
import com.example.domain.depth.DepthCapability
import com.example.domain.engine.MarketClock
import com.example.domain.engine.OptionChainRow
import com.example.domain.engine.OptionChainSnapshot
import com.example.domain.engine.OptionGreeks
import com.example.domain.engine.OptionGreeksCalculator
import com.example.domain.engine.OptionLegQuote
import com.example.domain.engine.RiskMath
import com.example.domain.engine.TokenLiveTick
import com.example.domain.model.FeedConnectionState
import com.example.domain.model.FeedSourceType
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.OptionType
import com.example.domain.model.PriceTick
import com.example.domain.options.IndexLotSize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import javax.net.SocketFactory

data class AngelScripSearchResult(
    val exchange: String,       // "NSE", "NFO", "BSE", "BFO", "MCX"
    val tradingSymbol: String,  // Raw SmartAPI tradingsymbol e.g. "INFY-EQ", "NIFTY28NOV2424500CE"
    val symbol: String,         // App symbol e.g. "INFY", "BSE:SBIN", "NIFTY28NOV2424500CE"
    val symbolToken: String,
    val displayName: String,
    val segment: MarketSegment,
    val instrumentType: InstrumentType,
    val lotSize: Int,
    val tickSize: BigDecimal,
    val expiryLabel: String?,
    val strikePrice: BigDecimal?,
    val optionType: OptionType?,
    val exchangeTypeCode: Int   // 1=NSE_CM, 2=NSE_FO, 3=BSE_CM, 4=BSE_FO, 5=MCX_FO
)

data class AngelQuoteSnapshot(
    val ltp: BigDecimal,
    val open: BigDecimal? = null,
    val high: BigDecimal? = null,
    val low: BigDecimal? = null,
    val close: BigDecimal? = null,
    val netChange: BigDecimal? = null,
    val percentChange: BigDecimal? = null,
    val tradeVolume: Long? = null,
    val openInterest: Long? = null
)

/**
 * Angel One SmartAPI WebSocket 2.0 adapter for NSE / BSE / MCX.
 * Performs REST session login (API key + Client Code + PIN + TOTP) then connects to
 * wss://smartapisocket.angelone.in/smart-stream, paired with a periodic per-exchange
 * FULL quote refresh loop and streaming OpenAPIScripMaster lookup for complete MCX
 * commodities, stocks, and live Option Chain (Greeks + OI). Never places real orders.
 *
 * ### Market Depth Capability (Phase-Gated)
 * SmartStream currently subscribes in LTP mode (`DepthCapability.L1_ONLY`).
 * Upgrading NSE/BSE/MCX to live Level 2/3 DOM requires switching the SmartStream
 * subscription mode to **Full / Quote mode** (which requires an Angel One SmartAPI
 * subscription mode change and binary best-five packet parsing). Until that upgrade
 * is implemented, this adapter truthfully advertises [DepthCapability.L1_ONLY] and
 * never fabricates order-book depth.
 */
@Singleton
class AngelOnePriceFeed : PriceFeed {

    /**
     * Returns [DepthCapability.L1_ONLY] because SmartStream runs in LTP mode.
     * Upgrading to Level 2/3 DOM requires an Angel One Full/Quote subscription change.
     */
    override val depthCapability: DepthCapability = DepthCapability.L1_ONLY

    private val okHttpClient: OkHttpClient
    private val credentialsStore: SecureBrokerCredentialsStore
    private val appScope: CoroutineScope
    private val scripMasterStore: AngelScripMasterStore?

    @Inject
    constructor(
        @Named("liveWs") okHttpClient: OkHttpClient,
        credentialsStore: SecureBrokerCredentialsStore,
        appScope: CoroutineScope,
        scripMasterStore: AngelScripMasterStore
    ) {
        this.okHttpClient = okHttpClient
        this.credentialsStore = credentialsStore
        this.appScope = appScope
        this.scripMasterStore = scripMasterStore
        loadInitialTokenMappings()
    }

    constructor(
        okHttpClient: OkHttpClient,
        credentialsStore: SecureBrokerCredentialsStore,
        appScope: CoroutineScope
    ) {
        this.okHttpClient = okHttpClient
        this.credentialsStore = credentialsStore
        this.appScope = appScope
        this.scripMasterStore = null
        loadInitialTokenMappings()
    }

    private val restClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .dns(Ipv4PreferredDns)
            .socketFactory(SocketFactory.getDefault())
            .connectTimeout(9, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .pingInterval(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Angel One SmartStream V2 uses application-level text "ping" / "pong" heartbeats rather than
     * RFC 6455 binary ping control frames; disabling OkHttp's control-frame pingInterval prevents
     * premature SocketTimeoutException disconnects while our stale-socket watchdog catches silent
     * mobile NAT drops within 45s.
     */
    private val smartStreamWsClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .dns(Ipv4PreferredDns)
            .pingInterval(0, TimeUnit.MILLISECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _tokenTicks = MutableSharedFlow<TokenLiveTick>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val tokenTicks: Flow<TokenLiveTick> = _tokenTicks.asSharedFlow()

    private val _reconnectEvents = MutableSharedFlow<Long>(extraBufferCapacity = 16)
    val reconnectEvents: SharedFlow<Long> = _reconnectEvents.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.BROKER_ANGEL_ONE, "Angel One idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Enter Angel One SmartAPI credentials")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val universe = ConcurrentHashMap<String, Instrument>()
    private val prioritySymbols = ConcurrentHashMap.newKeySet<String>()
    private val desiredSymbols = ConcurrentHashMap.newKeySet<String>()
    private val activeSubscribedKeys = ConcurrentHashMap.newKeySet<String>()
    private val registeredTokensBySymbol = ConcurrentHashMap<String, SmartApiTokenMapping>()
    private val registeredSymbolsByKey = ConcurrentHashMap<String, MutableSet<String>>()
    private val sessionMutex = Mutex()
    private val authAttemptCounter = AtomicInteger(0)
    private val hasConnectedOnce = AtomicBoolean(false)
    private val lastWsTickMillis = AtomicLong(0L)

    @Volatile
    private var activeWebSocket: WebSocket? = null

    @Volatile
    private var cachedSession: CachedSession? = null

    @Volatile
    private var lastLoginFailure: LoginFailureState? = null

    @Volatile
    private var serverClockOffsetMs: Long = 0L

    private data class LoginFailureState(
        val fingerprint: String,
        val failedAtMillis: Long,
        val message: String
    )

    private var streamJob: Job? = null
    private var quotePollJob: Job? = null

    private fun loadInitialTokenMappings() {
        TOKEN_MAP.forEach { putTokenMapping(it) }
        credentialsStore.getCustomAngelTokens().forEach { (sym, exch, tok) ->
            putTokenMapping(SmartApiTokenMapping(sym, exch, tok))
        }
    }

    data class SmartApiTokenMapping(
        val symbol: String,
        val exchangeType: Int, // 1=NSE_CM, 2=NSE_FO, 3=BSE_CM, 4=BSE_FO, 5=MCX_FO
        val token: String
    )

    data class AngelSessionTokens(
        val jwtToken: String,
        val feedToken: String
    )

    private data class CachedSession(
        val fingerprint: String,
        val tokens: AngelSessionTokens,
        val createdAtMillis: Long
    )

    internal fun putTokenMapping(mapping: SmartApiTokenMapping) {
        val prev = registeredTokensBySymbol.put(mapping.symbol, mapping)
        if (prev != null && (prev.exchangeType != mapping.exchangeType || prev.token != mapping.token)) {
            registeredSymbolsByKey["${prev.exchangeType}:${prev.token}"]?.remove(mapping.symbol)
        }
        registeredSymbolsByKey
            .computeIfAbsent("${mapping.exchangeType}:${mapping.token}") { CopyOnWriteArraySet() }
            .add(mapping.symbol)
    }

    internal fun mappedSymbolsForKey(key: String): Set<String> =
        registeredSymbolsByKey[key]?.toSet().orEmpty()

    fun registerAndSubscribeToken(mapping: SmartApiTokenMapping) {
        putTokenMapping(mapping)
        credentialsStore.saveCustomAngelToken(mapping.symbol, mapping.exchangeType, mapping.token)
        desiredSymbols.add(mapping.symbol.trim().uppercase(Locale.US))
        syncActiveSubscriptions()
        if (!isWsHealthy()) {
            appScope.launch(Dispatchers.IO) {
                refreshRegisteredQuotesSnapshot(includeClosedExchanges = true)
            }
        }
    }

    /**
     * Replaces the set of high-priority open-position Indian-market symbols and ensures every one
     * has an active Angel One token mapping and SmartStream subscription so live ticks (and SL /
     * Target triggers) never stall behind non-position watchlist chunks.
     */
    fun updatePriorityPositionSymbols(symbols: Collection<String>) {
        prioritySymbols.clear()
        prioritySymbols.addAll(symbols.map { it.trim().uppercase(Locale.US) })
        if (symbols.isEmpty()) {
            syncActiveSubscriptions()
            return
        }
        ensureSymbolsSubscribed(symbols, includeClosedSnapshot = false)
        syncActiveSubscriptions()
    }

    /**
     * Updates the exact set of symbols currently needed (watchlist, armed signals, open paper
     * trades, active chart). Subscribes newly needed tokens and unsubscribes tokens no longer
     * needed, respecting SmartAPI's 1,000 token+mode session limit.
     */
    fun updateNeededSymbols(symbols: Collection<String>) {
        desiredSymbols.clear()
        symbols.forEach { raw ->
            val clean = raw.trim().uppercase(Locale.US)
            if (clean.isNotBlank()) desiredSymbols.add(clean)
        }
        val missing = desiredSymbols.filter { findRegisteredMapping(it) == null }
        if (missing.isNotEmpty()) {
            appScope.launch(Dispatchers.IO) {
                resolveUnmappedTokens(targetSymbols = missing.toSet())
                syncActiveSubscriptions()
            }
        } else {
            syncActiveSubscriptions()
        }
    }

    private fun isWsHealthy(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (activeWebSocket == null || _liveStatus.value != LiveConnectionStatus.CONNECTED) return false
        val lastTick = lastWsTickMillis.get()
        return lastTick > 0L && (nowMillis - lastTick) <= WS_SILENT_FALLBACK_MS
    }

    private fun computeDesiredMappings(): List<SmartApiTokenMapping> {
        val neededSymbols = LinkedHashSet<String>()
        neededSymbols.addAll(prioritySymbols)
        neededSymbols.addAll(desiredSymbols)
        if (neededSymbols.isEmpty()) {
            // Before UI pushes its active set, keep core static indices/equities registered.
            return registeredTokensBySymbol.values
                .distinctBy { "${it.exchangeType}:${it.token}" }
                .take(MAX_WS_SUBSCRIPTIONS)
        }
        val out = LinkedHashMap<String, SmartApiTokenMapping>()
        for (sym in neededSymbols) {
            val mapping = findRegisteredMapping(sym) ?: continue
            val key = "${mapping.exchangeType}:${mapping.token}"
            if (!out.containsKey(key) && out.size < MAX_WS_SUBSCRIPTIONS) {
                out[key] = mapping
            }
        }
        return out.values.toList()
    }

    private fun syncActiveSubscriptions(targetWs: WebSocket? = activeWebSocket) {
        val ws = targetWs ?: return
        val desired = computeDesiredMappings()
        val desiredByKey = desired.associateBy { "${it.exchangeType}:${it.token}" }
        val toUnsubscribeKeys = activeSubscribedKeys.filter { it !in desiredByKey.keys }
        val toSubscribeMappings = desiredByKey.entries
            .filter { (key, _) -> key !in activeSubscribedKeys }
            .map { it.value }

        if (toUnsubscribeKeys.isNotEmpty()) {
            val unsubMappings = toUnsubscribeKeys.mapNotNull { key ->
                val parts = key.split(":", limit = 2)
                if (parts.size != 2) return@mapNotNull null
                val exch = parts[0].toIntOrNull() ?: return@mapNotNull null
                val tok = parts[1].takeIf { it.isNotBlank() } ?: return@mapNotNull null
                SmartApiTokenMapping(symbol = "", exchangeType = exch, token = tok)
            }
            unsubMappings.chunked(45).forEach { batch ->
                ws.send(buildUnsubscriptionPayload(batch, mode = 1))
            }
            activeSubscribedKeys.removeAll(toUnsubscribeKeys.toSet())
        }

        if (toSubscribeMappings.isNotEmpty()) {
            val room = (MAX_WS_SUBSCRIPTIONS - activeSubscribedKeys.size).coerceAtLeast(0)
            val allowed = toSubscribeMappings.take(room)
            if (allowed.size < toSubscribeMappings.size) {
                Log.w(TAG, "SmartStream subscription cap ($MAX_WS_SUBSCRIPTIONS) reached; skipping ${toSubscribeMappings.size - allowed.size} tokens")
            }
            allowed.chunked(45).forEach { batch ->
                ws.send(buildSubscriptionPayload(batch, mode = 1))
            }
            allowed.forEach { activeSubscribedKeys.add("${it.exchangeType}:${it.token}") }
        }
    }

    /**
     * Ensures [symbols] have Angel One token mappings and SmartStream subscriptions without
     * modifying open-position priority symbols.
     */
    fun ensureSymbolsSubscribed(
        symbols: Collection<String>,
        includeClosedSnapshot: Boolean = true
    ) {
        if (symbols.isEmpty()) return

        symbols.forEach { desiredSymbols.add(it.trim().uppercase(Locale.US)) }
        val missing = symbols.filter { findRegisteredMapping(it) == null }
        if (missing.isEmpty()) {
            syncActiveSubscriptions()
            return
        }

        appScope.launch(Dispatchers.IO) {
            val resolved = resolveUnmappedTokens(targetSymbols = missing.toSet())
            syncActiveSubscriptions()
            if (resolved.isNotEmpty() && !isWsHealthy() && _liveStatus.value == LiveConnectionStatus.CONNECTED) {
                refreshRegisteredQuotesSnapshot(includeClosedExchanges = includeClosedSnapshot)
            }
        }
    }

    /**
     * Adopts a freshly captured OAuth JWT + feed token from the in-app broker login dialog so
     * SmartStream and REST calls can reuse the session immediately when credentials match.
     */
    fun adoptOAuthSession(creds: BrokerFeedSettings, jwtToken: String, feedToken: String?) {
        val cleanJwt = normalizeJwtToken(jwtToken)
        val cleanFeed = feedToken?.trim().orEmpty()
        if (cleanJwt.isBlank() || cleanFeed.isBlank()) return
        val fp = buildSessionFingerprint(creds)
        cachedSession = CachedSession(
            fingerprint = fp,
            tokens = AngelSessionTokens(jwtToken = cleanJwt, feedToken = cleanFeed),
            createdAtMillis = System.currentTimeMillis()
        )
    }

    /**
     * Subscribes temporary tokens (e.g. visible Option Chain strikes + spot) on the live SmartStream
     * V2 socket in Snap Quote mode (mode = 3: LTP + OI + Volume) without saving them to Watchlist.
     */
    fun subscribeTemporaryTokens(mappings: List<SmartApiTokenMapping>, mode: Int = 3) {
        if (mappings.isEmpty()) return
        val ws = activeWebSocket ?: return
        mappings.chunked(45).forEach { batch ->
            ws.send(buildSubscriptionPayload(batch, mode = mode))
        }
    }

    override fun setUniverse(instruments: List<Instrument>) {
        val hadUniverse = universe.isNotEmpty()
        var hasUnmappedIndian = false
        instruments.forEach { inst ->
            universe[inst.symbol] = inst
            if (isIndianSegment(inst.segment) && !registeredTokensBySymbol.containsKey(inst.symbol)) {
                hasUnmappedIndian = true
            }
        }
        if (hasUnmappedIndian && _liveStatus.value == LiveConnectionStatus.CONNECTED) {
            appScope.launch(Dispatchers.IO) {
                resolveSeededDerivativeTokens()
                syncActiveSubscriptions()
                if (!hadUniverse && !isWsHealthy()) {
                    refreshRegisteredQuotesSnapshot(includeClosedExchanges = true)
                }
            }
        } else if (!hadUniverse && _liveStatus.value == LiveConnectionStatus.CONNECTED && !isWsHealthy()) {
            appScope.launch(Dispatchers.IO) {
                refreshRegisteredQuotesSnapshot(includeClosedExchanges = true)
            }
        }
    }

    override fun start() {
        if (streamJob?.isActive == true) return
        val creds = credentialsStore.getCurrent()
        if (!creds.hasAngelOneCredentials()) {
            _liveStatus.value = LiveConnectionStatus.ERROR
            _statusDetail.value = "Missing API Key, Client Code, MPIN, or TOTP Secret"
            _connectionState.value = FeedConnectionState.Disconnected(
                FeedSourceType.BROKER_ANGEL_ONE,
                _statusDetail.value
            )
            return
        }

        authAttemptCounter.set(0)
        streamJob = appScope.launch(Dispatchers.Default) {
            reconnectingWebSocketFlow(
                client = smartStreamWsClient,
                backoff = BackoffStrategy(initialDelayMs = 1_500L, maxDelayMs = 30_000L),
                appPingIntervalMs = 15_000L,
                appPingPayload = "ping",
                handshakeTimeoutMs = 10_000L,
                staleTimeoutMs = 45_000L,
                requestProvider = {
                    val latestCreds = credentialsStore.getCurrent()
                    val session = obtainOrRefreshSession(latestCreds)
                    buildSmartStreamRequest(
                        creds = latestCreds,
                        session = session,
                        attemptIndex = authAttemptCounter.getAndIncrement()
                    )
                },
                onFailure = { failure ->
                    activeWebSocket = null
                    if (failure.responseCode == 401 || failure.responseCode == 403) {
                        Log.w(TAG, "SmartStream auth rejected (HTTP ${failure.responseCode}): ${failure.errorHeader}")
                        if (authAttemptCounter.get() % 3 == 0) {
                            // Clear session after cycling through all 3 SmartStream auth variants
                            cachedSession = null
                        }
                    }
                },
                onStatusChange = { status, detail ->
                    _liveStatus.value = status
                    _statusDetail.value = detail
                    _connectionState.value = when (status) {
                        LiveConnectionStatus.CONNECTED -> FeedConnectionState.Connected(
                            FeedSourceType.BROKER_ANGEL_ONE,
                            "Angel One SmartStream LTP"
                        )
                        LiveConnectionStatus.CONNECTING, LiveConnectionStatus.RECONNECTING ->
                            FeedConnectionState.Connecting(FeedSourceType.BROKER_ANGEL_ONE)
                        LiveConnectionStatus.DISCONNECTED, LiveConnectionStatus.ERROR ->
                            FeedConnectionState.Disconnected(FeedSourceType.BROKER_ANGEL_ONE, detail)
                    }
                }
            )
                .transform { event ->
                    when (event) {
                        is WebSocketEvent.Open -> {
                            authAttemptCounter.set(0)
                            activeWebSocket = event.webSocket
                            activeSubscribedKeys.clear()
                            syncActiveSubscriptions(event.webSocket)
                            val wasReconnect = hasConnectedOnce.getAndSet(true)
                            if (wasReconnect) {
                                _reconnectEvents.tryEmit(System.currentTimeMillis())
                            }
                            appScope.launch(Dispatchers.IO) {
                                resolveSeededDerivativeTokens()
                                syncActiveSubscriptions(event.webSocket)
                                // Single initial snapshot only for closed/silent fallback; no steady polling while WS is healthy.
                                if (!isWsHealthy()) {
                                    refreshRegisteredQuotesSnapshot(includeClosedExchanges = !wasReconnect)
                                }
                            }
                            startPeriodicQuotePoller()
                        }
                        is WebSocketEvent.Closed -> {
                            activeWebSocket = null
                            activeSubscribedKeys.clear()
                            startFallbackRestPollerWhenDisconnected()
                        }
                        is WebSocketEvent.TextMessage -> {
                            if (!event.text.equals("pong", ignoreCase = true)) {
                                Log.d(TAG, "SmartStream text frame: ${event.text.take(200)}")
                            }
                        }
                        is WebSocketEvent.BinaryMessage -> {
                            val receiveTime = System.currentTimeMillis()
                            val rawBytes = event.bytes.toByteArray()
                            val rawTick = parseSmartApiBinaryPacket(rawBytes)
                            if (rawTick != null) {
                                lastWsTickMillis.set(receiveTime)
                                _tokenTicks.tryEmit(rawTick)
                                val exchName = exchangeCodeToName(rawTick.exchangeType)
                                val targetSymbols = registeredSymbolsByKey[rawTick.key]
                                    ?.takeIf { it.isNotEmpty() }
                                    ?: TOKEN_TO_SYMBOL[rawTick.token]?.let { setOf(it.symbol) }
                                    ?: emptySet()
                                for (sym in targetSymbols) {
                                    val inst = universe[sym] ?: continue
                                    val rounded = RiskMath.roundToTick(rawTick.ltp, inst.tickSize)
                                    emit(
                                        PriceTick(
                                            symbol = inst.symbol,
                                            ltp = rounded,
                                            timestampMillis = rawTick.timestampMillis,
                                            volume = rawTick.volume,
                                            exchange = exchName.ifBlank { null },
                                            token = rawTick.token,
                                            receiveTimeMillis = receiveTime
                                        )
                                    )
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                .flowOn(Dispatchers.Default)
                .collect { tick ->
                    universe[tick.symbol]?.let { inst ->
                        universe[tick.symbol] = inst.copy(ltp = tick.ltp)
                    }
                    _ticks.emit(tick)
                }
        }
    }

    /**
     * Fallback-only REST quote poller: stays completely silent while WebSocket is connected and
     * delivering ticks. Only queries batched REST quotes (≤50 tokens/req, paced by quoteGate at
     * 1 req/s) if WS is disconnected or silent beyond [WS_SILENT_FALLBACK_MS] during market hours.
     */
    private fun startPeriodicQuotePoller() {
        quotePollJob?.cancel()
        quotePollJob = appScope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(FALLBACK_POLL_INTERVAL_MS)
                val now = System.currentTimeMillis()
                if (isWsHealthy(now)) continue
                val anyIndianOpen = MarketClock.isAngelExchangeOpen("NSE", now) ||
                    MarketClock.isAngelExchangeOpen("BSE", now) ||
                    MarketClock.isAngelExchangeOpen("MCX", now)
                if (!anyIndianOpen) continue
                runCatching {
                    withTimeoutOrNull(12_000L) {
                        refreshRegisteredQuotesSnapshot(includeClosedExchanges = false)
                    }
                }
            }
        }
    }

    private fun startFallbackRestPollerWhenDisconnected() {
        if (quotePollJob?.isActive == true) return
        startPeriodicQuotePoller()
    }

    /**
     * Resolves real active Angel One tokens from OpenAPIScripMaster for:
     * 1. Seeded Futures/MCX aliases (current-month contracts)
     * 2. Open-position priority symbols and any other Indian universe instruments lacking a token
     *    mapping (including custom MCX/NFO contracts and seeded stock/index options).
     */
    private suspend fun resolveSeededDerivativeTokens() {
        val store = scripMasterStore ?: return
        if (store.ensureLoaded().isFailure) return

        val seededAliases = listOf(
            Triple("NIFTY26NOVFUT", "NIFTY", "NFO"),
            Triple("BANKNIFTY26NOVFUT", "BANKNIFTY", "NFO"),
            Triple("SENSEX26NOVFUT", "SENSEX", "BFO"),
            Triple("GOLD26DECFUT", "GOLD", "MCX"),
            Triple("SILVERM26DECFUT", "SILVERM", "MCX"),
            Triple("CRUDEOIL26NOVFUT", "CRUDEOIL", "MCX"),
            Triple("NATURALGAS26NOVFUT", "NATURALGAS", "MCX"),
            Triple("COPPER26NOVFUT", "COPPER", "MCX"),
            Triple("ZINC26NOVSTOCK", "ZINC", "MCX")
        )
        val newlyMapped = mutableListOf<SmartApiTokenMapping>()
        for ((watchlistSym, underlying, exch) in seededAliases) {
            val liveFut = store.findNearestActiveFuture(underlying, exch) ?: continue
            val mapping = SmartApiTokenMapping(
                symbol = watchlistSym,
                exchangeType = liveFut.exchangeTypeCode,
                token = liveFut.symbolToken
            )
            putTokenMapping(mapping)
            newlyMapped.add(mapping)
        }
        newlyMapped.addAll(resolveUnmappedTokens(targetSymbols = null))

        val ws = activeWebSocket
        if (ws != null && newlyMapped.isNotEmpty()) {
            newlyMapped.distinctBy { "${it.exchangeType}:${it.token}" }.chunked(45).forEach { batch ->
                ws.send(buildSubscriptionPayload(batch, mode = 1))
            }
        }
    }

    private suspend fun resolveUnmappedTokens(targetSymbols: Set<String>?): List<SmartApiTokenMapping> {
        val store = scripMasterStore ?: return emptyList()
        if (store.ensureLoaded().isFailure) return emptyList()

        val newlyMapped = mutableListOf<SmartApiTokenMapping>()
        if (targetSymbols != null) {
            for (sym in targetSymbols) {
                if (findRegisteredMapping(sym) != null) continue
                val inst = universe[sym] ?: universe[sym.uppercase(Locale.US)]
                val mapping = if (inst != null) {
                    if (!isIndianSegment(inst.segment)) continue
                    store.findTokenForAppSymbol(
                        symbol = inst.symbol,
                        segment = inst.segment,
                        instrumentType = inst.type
                    )?.let { found ->
                        SmartApiTokenMapping(
                            symbol = inst.symbol,
                            exchangeType = found.exchangeTypeCode,
                            token = found.symbolToken
                        )
                    }
                } else {
                    resolveTokenViaScripMaster(sym, store)
                } ?: continue
                putTokenMapping(mapping)
                newlyMapped.add(mapping)
            }
        } else {
            // Resolve open-position priority symbols first, then remaining unmapped Indian universe rows
            val ordered = LinkedHashSet<Instrument>()
            prioritySymbols.forEach { sym -> universe[sym]?.let { ordered.add(it) } }
            universe.values.forEach { inst -> if (isIndianSegment(inst.segment)) ordered.add(inst) }

            for (inst in ordered) {
                if (!isIndianSegment(inst.segment)) continue
                if (findRegisteredMapping(inst.symbol) != null) continue
                val found = store.findTokenForAppSymbol(
                    symbol = inst.symbol,
                    segment = inst.segment,
                    instrumentType = inst.type
                ) ?: continue
                val mapping = SmartApiTokenMapping(
                    symbol = inst.symbol,
                    exchangeType = found.exchangeTypeCode,
                    token = found.symbolToken
                )
                putTokenMapping(mapping)
                newlyMapped.add(mapping)
            }
        }

        val ws = activeWebSocket
        if (targetSymbols != null && ws != null && newlyMapped.isNotEmpty()) {
            newlyMapped.distinctBy { "${it.exchangeType}:${it.token}" }.chunked(45).forEach { batch ->
                ws.send(buildSubscriptionPayload(batch, mode = 1))
            }
        }
        return newlyMapped
    }

    private fun findRegisteredMapping(symbol: String): SmartApiTokenMapping? {
        val trimmed = symbol.trim()
        return registeredTokensBySymbol[trimmed]
            ?: registeredTokensBySymbol[trimmed.uppercase(Locale.US)]
    }

    private fun resolveTokenViaScripMaster(
        rawSymbol: String,
        store: AngelScripMasterStore
    ): SmartApiTokenMapping? {
        val clean = rawSymbol.trim().uppercase(Locale.US)
        if (clean.isBlank()) return null

        val canonical = AngelScripMasterStore.canonicalUnderlying(clean)
        val inferredSegment = when {
            clean.startsWith("BSE:") || clean.contains("SENSEX") || clean.contains("BANKEX") -> MarketSegment.BSE
            clean.startsWith("MCX:") ||
                canonical in setOf(
                    "GOLD", "GOLDM", "GOLDGUINEA", "GOLDPETAL",
                    "SILVER", "SILVERM", "SILVERMIC",
                    "CRUDEOIL", "CRUDEOILM", "NATURALGAS", "NATGASMINI",
                    "COPPER", "ZINC", "ZINCMINI", "ALUMINIUM", "ALUMINI", "LEAD", "NICKEL"
                ) -> MarketSegment.MCX
            else -> MarketSegment.NSE
        }
        val inferredType = when {
            clean.endsWith("CE") || clean.endsWith("PE") -> InstrumentType.OPTIONS
            clean.endsWith("FUT") || inferredSegment == MarketSegment.MCX -> InstrumentType.FUTURES
            else -> InstrumentType.STOCK
        }

        val byApp = store.findTokenForAppSymbol(clean, inferredSegment, inferredType)
        if (byApp != null) {
            return SmartApiTokenMapping(
                symbol = rawSymbol.trim(),
                exchangeType = byApp.exchangeTypeCode,
                token = byApp.symbolToken
            )
        }
        val bySpot = store.getSpotLookup(clean)
        if (bySpot != null) {
            return SmartApiTokenMapping(
                symbol = rawSymbol.trim(),
                exchangeType = bySpot.exchangeTypeCode,
                token = bySpot.token
            )
        }
        return null
    }

    private suspend fun resolveTokenOnDemand(symbol: String): SmartApiTokenMapping? {
        findRegisteredMapping(symbol)?.let { return it }

        val clean = symbol.trim().uppercase(Locale.US)
        val canonical = AngelScripMasterStore.canonicalUnderlying(clean)
        AngelScripMasterStore.KNOWN_INDEX_SPOTS[canonical]?.let { spot ->
            val mapping = SmartApiTokenMapping(
                symbol = symbol.trim(),
                exchangeType = spot.exchangeTypeCode,
                token = spot.token
            )
            putTokenMapping(mapping)
            return mapping
        }

        val store = scripMasterStore ?: return null
        if (store.ensureLoaded().isFailure && !store.isLoaded()) return null

        val inst = universe[symbol] ?: universe[clean]
        val resolved = if (inst != null && isIndianSegment(inst.segment)) {
            store.findTokenForAppSymbol(inst.symbol, inst.segment, inst.type)?.let { found ->
                SmartApiTokenMapping(
                    symbol = inst.symbol,
                    exchangeType = found.exchangeTypeCode,
                    token = found.symbolToken
                )
            }
        } else {
            null
        } ?: resolveTokenViaScripMaster(symbol, store)

        if (resolved != null) {
            putTokenMapping(resolved)
        }
        return resolved
    }

    private fun isIndianSegment(segment: MarketSegment): Boolean =
        segment == MarketSegment.NSE || segment == MarketSegment.BSE || segment == MarketSegment.MCX

    override fun stop() {
        streamJob?.cancel()
        streamJob = null
        quotePollJob?.cancel()
        quotePollJob = null
        activeWebSocket = null
        activeSubscribedKeys.clear()
        lastWsTickMillis.set(0L)
        // Keep cachedSession (already fingerprinted by apiKey|clientCode|pin and 4h TTL) so
        // immediate reconnects or post-diagnostic live starts do not trigger Angel One's 1 req/s login limit.
        _liveStatus.value = LiveConnectionStatus.DISCONNECTED
        _statusDetail.value = "Disconnected"
        _connectionState.value = FeedConnectionState.Disconnected(
            FeedSourceType.BROKER_ANGEL_ONE,
            "Angel One feed stopped"
        )
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val inst = universe[symbol] ?: return
        val factor = BigDecimal.ONE.add(percentDelta.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        val nudged = RiskMath.roundToTick(inst.ltp.multiply(factor).max(inst.tickSize), inst.tickSize)
        universe[symbol] = inst.copy(ltp = nudged)
        _ticks.emit(PriceTick(symbol, nudged, System.currentTimeMillis()))
    }

    /**
     * Searches live Angel One scrips (NSE/BSE stocks, NFO/BFO index & stock options/futures,
     * and ALL MCX commodities like NATURALGAS, CRUDEOIL, GOLD, SILVER, COPPER, ZINC).
     * Combines the official OpenAPIScripMaster (complete & fast) with SmartAPI REST searchScrip fallback.
     */
    suspend fun searchLiveScrips(
        rawQuery: String,
        segmentFilter: MarketSegment? = null,
        typeFilter: InstrumentType? = null
    ): Result<List<AngelScripSearchResult>> = withContext(Dispatchers.IO) {
        val query = rawQuery.trim()
        if (query.length < 2) return@withContext Result.success(emptyList())

        val combined = LinkedHashMap<String, AngelScripSearchResult>()

        // 1. Primary: Official Angel One OpenAPIScripMaster (covers ALL MCX commodities + full F&O + equities)
        if (scripMasterStore != null) {
            scripMasterStore.ensureLoaded()
            scripMasterStore.search(query, segmentFilter, typeFilter, limit = 30).forEach { item ->
                combined.putIfAbsent("${item.exchange}:${item.symbolToken}", item)
            }
        }

        // 2. Supplement / fallback: Authenticated SmartAPI searchScrip REST endpoint
        val creds = credentialsStore.getCurrent()
        var lastError: String? = null
        if (combined.size < 10 && creds.hasAngelOneCredentials()) {
            val session = runCatching { obtainOrRefreshSession(creds) }.getOrNull()
            if (session != null) {
                val exchanges = chooseSearchExchanges(query, segmentFilter, typeFilter)
                val normalizedQuery = normalizeSearchQuery(query)
                for (exchange in exchanges) {
                    searchGate.acquire()
                    val res = executeSearchScrip(
                        creds = creds,
                        session = session,
                        exchange = exchange,
                        searchText = normalizedQuery
                    )
                    res.onSuccess { list ->
                        list.forEach { item ->
                            if (typeFilter == null || item.instrumentType == typeFilter) {
                                combined.putIfAbsent("${item.exchange}:${item.symbolToken}", item)
                            }
                        }
                    }.onFailure { err ->
                        lastError = err.message
                    }
                    if (combined.size >= 30) break
                }
            }
        } else if (combined.isEmpty() && !creds.hasAngelOneCredentials()) {
            return@withContext Result.failure(
                IllegalStateException("Enter Angel One SmartAPI credentials to search live Indian stocks & options")
            )
        }

        if (combined.isEmpty() && lastError != null) {
            return@withContext Result.failure(IllegalStateException(lastError))
        }

        val upperQ = normalizeSearchQuery(query)
        val sorted = combined.values.sortedWith(
            compareBy<AngelScripSearchResult>(
                { !(it.tradingSymbol.equals(upperQ, ignoreCase = true) || it.symbol.equals(upperQ, ignoreCase = true)) },
                { !(it.tradingSymbol.startsWith(upperQ, ignoreCase = true)) },
                {
                    when (typeFilter) {
                        InstrumentType.OPTIONS -> if (it.instrumentType == InstrumentType.OPTIONS) 0 else 1
                        InstrumentType.FUTURES -> if (it.instrumentType == InstrumentType.FUTURES) 0 else 1
                        InstrumentType.STOCK -> if (it.instrumentType == InstrumentType.STOCK) 0 else 1
                        null -> when {
                            it.exchange == "MCX" && it.instrumentType == InstrumentType.FUTURES -> 0
                            it.tradingSymbol.endsWith("-EQ") -> 0
                            it.instrumentType == InstrumentType.FUTURES -> 1
                            else -> 2
                        }
                    }
                },
                { OptionGreeksCalculator.parseExpiryToMillis(it.expiryLabel.orEmpty()) ?: Long.MAX_VALUE },
                { it.tradingSymbol }
            )
        ).take(30)

        Result.success(sorted)
    }

    suspend fun ensureScripMasterLoaded(forceRefresh: Boolean = false): Result<Int> {
        val store = scripMasterStore
            ?: return Result.failure(IllegalStateException("Scrip master unavailable"))
        return store.ensureLoaded(forceRefresh)
    }

    suspend fun getOptionChainExpiries(underlying: String): Result<List<String>> = withContext(Dispatchers.IO) {
        val store = scripMasterStore
            ?: return@withContext Result.failure(IllegalStateException("Scrip master unavailable"))
        val loaded = store.ensureLoaded()
        if (loaded.isFailure && !store.isLoaded()) {
            return@withContext Result.failure(
                loaded.exceptionOrNull() ?: IllegalStateException("Could not load Angel One Scrip Master")
            )
        }
        val expiries = store.getAvailableExpiries(underlying)
        if (expiries.isEmpty()) {
            Result.failure(IllegalStateException("No active option expiries found for ${underlying.uppercase()}"))
        } else {
            Result.success(expiries)
        }
    }

    /**
     * Fetches a live Option Chain snapshot with real LTP, Net Change, Open Interest (OI),
     * Volume, PCR, Max Pain, and Option Greeks (Angel One optionGreek API with automatic
     * Black-Scholes-Merton IV/Greeks computation for after-hours, BSE, and MCX contracts).
     */
    suspend fun fetchLiveOptionChainSnapshot(
        underlying: String,
        requestedExpiry: String? = null,
        strikeWindow: Int = 12,
        previousOiMap: Map<String, Long> = emptyMap()
    ): Result<OptionChainSnapshot> = withContext(Dispatchers.IO) {
        val store = scripMasterStore
            ?: return@withContext Result.failure(IllegalStateException("Scrip master unavailable"))
        val creds = credentialsStore.getCurrent()
        if (!creds.hasAngelOneCredentials()) {
            return@withContext Result.failure(
                IllegalStateException("Enter Angel One SmartAPI credentials in Feed Settings to load live Option Chain")
            )
        }

        val loaded = store.ensureLoaded()
        if (loaded.isFailure && !store.isLoaded()) {
            return@withContext Result.failure(
                loaded.exceptionOrNull() ?: IllegalStateException("Failed to load Angel One Scrip Master")
            )
        }

        val canonical = AngelScripMasterStore.canonicalUnderlying(underlying)
        val expiries = store.getAvailableExpiries(canonical)
        if (expiries.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("No active option contracts found for $canonical")
            )
        }
        val expiry = requestedExpiry?.takeIf { e -> expiries.any { it.equals(e, true) } } ?: expiries.first()
        val allContracts = store.getOptionChainContracts(canonical, expiry)
        if (allContracts.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("No option strikes found for $canonical ($expiry)")
            )
        }

        val session = try {
            obtainOrRefreshSession(creds)
        } catch (t: Throwable) {
            return@withContext Result.failure(t)
        }

        // 1. Fetch live Spot Price for the underlying (Index Spot / Stock EQ / Near-month MCX Future)
        val spotInfo = store.getSpotLookup(canonical)
        val spotQuote = spotInfo?.let { info ->
            fetchBatchQuotes(creds, session, mapOf(info.exchange to listOf(info.token)))["${info.exchange}:${info.token}"]
        }

        val distinctStrikes = allContracts.mapNotNull { it.strikePrice }.distinct().sorted()
        val spotPrice = spotQuote?.ltp?.takeIf { it > BigDecimal.ZERO }
            ?: distinctStrikes[distinctStrikes.size / 2]
        val spotClose = spotQuote?.close?.takeIf { it > BigDecimal.ZERO } ?: spotPrice
        val spotChange = spotQuote?.netChange ?: spotPrice.subtract(spotClose)
        val spotChangePct = spotQuote?.percentChange ?: if (spotClose > BigDecimal.ZERO) {
            spotChange.multiply(BigDecimal("100")).divide(spotClose, 2, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }

        // 2. Select ±strikeWindow strikes centered around live ATM strike
        val atmStrike = distinctStrikes.minByOrNull { it.subtract(spotPrice).abs() } ?: distinctStrikes.first()
        val atmIdx = distinctStrikes.indexOf(atmStrike).coerceAtLeast(0)
        val startIdx = (atmIdx - strikeWindow).coerceAtLeast(0)
        val endIdx = (atmIdx + strikeWindow).coerceAtMost(distinctStrikes.lastIndex)
        val visibleStrikes = distinctStrikes.subList(startIdx, endIdx + 1)
        val visibleStrikeSet = visibleStrikes.toHashSet()
        val visibleContracts = allContracts.filter { it.strikePrice in visibleStrikeSet }

        // 3. Fetch FULL quotes (LTP + OI + Volume + Change) & Broker Option Greeks in parallel
        val (quotesMap, brokerGreeksMap) = coroutineScope {
            val quotesDeferred = async {
                val exchangeGroups = visibleContracts.groupBy { it.exchange }
                    .mapValues { (_, list) -> list.map { it.symbolToken }.distinct() }
                fetchBatchQuotesChunked(creds, session, exchangeGroups)
            }
            val greeksDeferred = async {
                val primaryExch = visibleContracts.firstOrNull()?.exchange ?: "NFO"
                if (primaryExch == "NFO") {
                    fetchOptionGreeks(creds, session, canonical, expiry)
                } else {
                    emptyMap()
                }
            }
            quotesDeferred.await() to greeksDeferred.await()
        }

        // Subscribe visible option strikes + spot on live SmartStream V2 WebSocket (Snap Quote mode)
        val streamMappings = buildList {
            spotInfo?.let {
                add(SmartApiTokenMapping(symbol = "SPOT:${it.underlying}", exchangeType = it.exchangeTypeCode, token = it.token))
            }
            visibleContracts.forEach { c ->
                add(SmartApiTokenMapping(symbol = c.symbol, exchangeType = c.exchangeTypeCode, token = c.symbolToken))
            }
        }
        subscribeTemporaryTokens(streamMappings, mode = 3)

        val nowMillis = System.currentTimeMillis()
        val timeToExpiryYears = OptionGreeksCalculator.parseExpiryToYears(expiry, nowMillis)
        val spotDouble = spotPrice.toDouble()
        var brokerGreeksHits = 0

        val contractsByStrikeAndType = visibleContracts.associateBy {
            "${it.strikePrice?.setScale(2, RoundingMode.HALF_UP)}:${it.optionType?.name}"
        }

        var totalCallOi = 0L
        var totalPutOi = 0L

        val rows = visibleStrikes.map { strike ->
            val strikeKey = strike.setScale(2, RoundingMode.HALF_UP)
            val ceContract = contractsByStrikeAndType["$strikeKey:CE"]
            val peContract = contractsByStrikeAndType["$strikeKey:PE"]

            fun buildLeg(contract: AngelScripSearchResult?, isCall: Boolean): OptionLegQuote? {
                if (contract == null) return null
                val q = quotesMap["${contract.exchange}:${contract.symbolToken}"]
                val ltp = q?.ltp ?: BigDecimal.ZERO
                val prevClose = q?.close?.takeIf { it > BigDecimal.ZERO } ?: ltp
                val netChg = q?.netChange ?: if (ltp > BigDecimal.ZERO) ltp.subtract(prevClose) else BigDecimal.ZERO
                val pctChg = q?.percentChange ?: if (prevClose > BigDecimal.ZERO && ltp > BigDecimal.ZERO) {
                    netChg.multiply(BigDecimal("100")).divide(prevClose, 2, RoundingMode.HALF_UP)
                } else {
                    BigDecimal.ZERO
                }
                val oi = q?.openInterest ?: 0L
                val tokenKey = "${contract.exchangeTypeCode}:${contract.symbolToken}"
                val prevOi = previousOiMap[tokenKey]
                val oiDelta = if (prevOi != null && oi > 0L) oi - prevOi else 0L
                val vol = q?.tradeVolume ?: 0L

                val brokerGreek = brokerGreeksMap["$strikeKey:${if (isCall) "CE" else "PE"}"]
                val resolvedGreeks = if (brokerGreek != null) {
                    brokerGreeksHits++
                    brokerGreek
                } else {
                    OptionGreeksCalculator.computeGreeks(
                        spot = spotDouble,
                        strike = strike.toDouble(),
                        timeToExpiryYears = timeToExpiryYears,
                        optionPrice = ltp.toDouble(),
                        isCall = isCall
                    )
                }

                return OptionLegQuote(
                    symbol = contract.symbol,
                    tradingSymbol = contract.tradingSymbol,
                    exchange = contract.exchange,
                    symbolToken = contract.symbolToken,
                    exchangeTypeCode = contract.exchangeTypeCode,
                    segment = contract.segment,
                    lotSize = contract.lotSize,
                    tickSize = contract.tickSize,
                    strikePrice = strike,
                    optionType = if (isCall) OptionType.CE else OptionType.PE,
                    expiryLabel = expiry,
                    ltp = ltp,
                    netChange = netChg,
                    changePercent = pctChg,
                    openInterest = oi,
                    oiChange = oiDelta,
                    volume = vol,
                    greeks = resolvedGreeks
                )
            }

            val callLeg = buildLeg(ceContract, isCall = true)
            val putLeg = buildLeg(peContract, isCall = false)
            totalCallOi += callLeg?.openInterest ?: 0L
            totalPutOi += putLeg?.openInterest ?: 0L

            OptionChainRow(
                strikePrice = strike,
                isAtm = strike.compareTo(atmStrike) == 0,
                call = callLeg,
                put = putLeg
            )
        }

        val pcr = if (totalCallOi > 0L) totalPutOi.toDouble() / totalCallOi.toDouble() else 0.0
        val maxPain = OptionGreeksCalculator.computeMaxPain(rows)
        val atmRow = rows.firstOrNull { it.isAtm }
        val atmIv = listOfNotNull(atmRow?.call?.greeks?.ivPercent, atmRow?.put?.greeks?.ivPercent)
            .filter { it > 0.0 }
            .takeIf { it.isNotEmpty() }
            ?.average()

        val greeksLabel = when {
            brokerGreeksHits >= rows.size -> "Angel One Greeks"
            brokerGreeksHits > 0 -> "Angel One + BSM Greeks"
            else -> "Live BSM Greeks"
        }

        Result.success(
            OptionChainSnapshot(
                underlying = canonical,
                exchange = visibleContracts.firstOrNull()?.exchange ?: "NFO",
                spotPrice = spotPrice,
                spotChange = spotChange,
                spotChangePercent = spotChangePct,
                expiry = expiry,
                availableExpiries = expiries,
                rows = rows,
                atmStrike = atmStrike,
                totalCallOi = totalCallOi,
                totalPutOi = totalPutOi,
                pcr = pcr,
                maxPainStrike = maxPain,
                atmIvPercent = atmIv,
                greeksSourceLabel = greeksLabel,
                updatedAtMillis = nowMillis
            )
        )
    }

    /**
     * Fetches the live FULL / OHLC / LTP quote for a single Angel One scrip so newly added instruments
     * immediately display real market price even before the next WebSocket tick or during off-hours.
     */
    suspend fun fetchQuoteForToken(
        exchange: String,
        symbolToken: String
    ): AngelQuoteSnapshot? = withContext(Dispatchers.IO) {
        val creds = credentialsStore.getCurrent()
        if (!creds.hasAngelOneCredentials()) return@withContext null
        val session = runCatching { obtainOrRefreshSession(creds) }.getOrNull() ?: return@withContext null
        fetchBatchQuotes(creds, session, mapOf(exchange to listOf(symbolToken)))["$exchange:$symbolToken"]
    }

    private suspend fun refreshRegisteredQuotesSnapshot(includeClosedExchanges: Boolean = false) {
        val creds = credentialsStore.getCurrent()
        if (!creds.hasAngelOneCredentials()) return
        val now = System.currentTimeMillis()
        val eligibleMappings = registeredTokensBySymbol.values.filter { mapping ->
            val exchName = exchangeCodeToName(mapping.exchangeType)
            exchName.isNotBlank() && (includeClosedExchanges || MarketClock.isAngelExchangeOpen(exchName, now))
        }
        if (eligibleMappings.isEmpty()) return

        val session = runCatching { obtainOrRefreshSession(creds) }.getOrNull() ?: return

        // Prioritize exchanges with open positions (and place open-position tokens first) so
        // live MCX/F&O positions never stall behind non-position watchlist chunks.
        val prioritySnapshot = prioritySymbols.toSet()
        val grouped = LinkedHashMap<String, List<String>>()
        eligibleMappings
            .groupBy { exchangeCodeToName(it.exchangeType) }
            .entries
            .sortedByDescending { (_, list) -> list.any { it.symbol in prioritySnapshot } }
            .forEach { (exch, list) ->
                val orderedTokens = list
                    .sortedByDescending { it.symbol in prioritySnapshot }
                    .map { it.token }
                    .distinct()
                if (orderedTokens.isNotEmpty()) {
                    grouped[exch] = orderedTokens
                }
            }
        if (grouped.isEmpty()) return

        val quotes = fetchBatchQuotesChunked(creds, session, grouped)
        val tickNow = System.currentTimeMillis()
        eligibleMappings.forEach { mapping ->
            val exchName = exchangeCodeToName(mapping.exchangeType)
            val snap = quotes["$exchName:${mapping.token}"] ?: return@forEach
            val inst = universe[mapping.symbol] ?: return@forEach
            if (snap.ltp > BigDecimal.ZERO) {
                val roundedLtp = RiskMath.roundToTick(snap.ltp, inst.tickSize)
                val priceChanged = roundedLtp.compareTo(inst.ltp) != 0
                val exchangeOpen = MarketClock.isAngelExchangeOpen(exchName, tickNow)
                universe[mapping.symbol] = inst.copy(
                    ltp = roundedLtp,
                    previousClose = snap.close?.takeIf { it > BigDecimal.ZERO } ?: inst.previousClose,
                    dayHigh = snap.high?.takeIf { it > BigDecimal.ZERO } ?: inst.dayHigh,
                    dayLow = snap.low?.takeIf { it > BigDecimal.ZERO } ?: inst.dayLow,
                    volume = snap.tradeVolume?.takeIf { it > 0L } ?: inst.volume
                )
                _tokenTicks.tryEmit(
                    TokenLiveTick(
                        exchangeType = mapping.exchangeType,
                        token = mapping.token,
                        ltp = roundedLtp,
                        openInterest = snap.openInterest,
                        volume = snap.tradeVolume,
                        timestampMillis = tickNow
                    )
                )
                // Always emit live ticks while the exchange is open; on closed exchanges only emit
                // when the closing snapshot differs from the stored LTP so closed markets never
                // spam repeated flat ticks after market close.
                if (exchangeOpen || priceChanged) {
                    _ticks.emit(
                        PriceTick(
                            symbol = inst.symbol,
                            ltp = roundedLtp,
                            timestampMillis = tickNow,
                            previousClose = snap.close?.takeIf { it > BigDecimal.ZERO },
                            dayHigh = snap.high?.takeIf { it > BigDecimal.ZERO },
                            dayLow = snap.low?.takeIf { it > BigDecimal.ZERO },
                            volume = snap.tradeVolume?.takeIf { it > 0L },
                            exchange = exchName,
                            token = mapping.token,
                            receiveTimeMillis = tickNow
                        )
                    )
                }
            }
        }
    }

    private fun executeSearchScrip(
        creds: BrokerFeedSettings,
        session: AngelSessionTokens,
        exchange: String,
        searchText: String
    ): Result<List<AngelScripSearchResult>> {
        val payload = JSONObject().apply {
            put("exchange", exchange)
            put("searchscrip", searchText)
        }
        val req = buildAuthenticatedRestRequest(
            url = "https://apiconnect.angelone.in/rest/secure/angelbroking/order/v1/searchScrip",
            payload = payload,
            creds = creds,
            session = session
        )
        return runCatching {
            restClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Search failed (HTTP ${resp.code})")
                }
                val json = JSONObject(body)
                if (!json.optBoolean("status", false)) {
                    val msg = json.optString("message").ifBlank { "Search failed" }
                    val code = json.optString("errorcode")
                    if (code.equals("AG8001", ignoreCase = true) || code.equals("AG8002", ignoreCase = true)) {
                        cachedSession = null
                    }
                    throw IllegalStateException(if (code.isNotBlank()) "$msg ($code)" else msg)
                }
                val dataArr = json.optJSONArray("data") ?: JSONArray()
                val out = mutableListOf<AngelScripSearchResult>()
                for (i in 0 until dataArr.length()) {
                    val obj = dataArr.optJSONObject(i) ?: continue
                    parseAngelScripResult(obj, fallbackExchange = exchange)?.let { out.add(it) }
                }
                out
            }
        }
    }

    private suspend fun fetchBatchQuotesChunked(
        creds: BrokerFeedSettings,
        session: AngelSessionTokens,
        exchangeTokens: Map<String, List<String>>
    ): Map<String, AngelQuoteSnapshot> {
        val merged = mutableMapOf<String, AngelQuoteSnapshot>()
        var activeSession = session
        // Query per exchange in batches of 50 (Angel One official max), paced by quoteGate
        // (1 req/s) so Watchlist poller, Option Chain, and Data Dash never collide on 403s.
        exchangeTokens.forEach { (exch, tokens) ->
            tokens.distinct().chunked(50).forEach { chunk ->
                val batch = fetchBatchQuotes(creds, activeSession, mapOf(exch to chunk))
                if (batch.isEmpty() && cachedSession == null) {
                    val refreshed = runCatching { obtainOrRefreshSession(creds) }.getOrNull()
                    if (refreshed != null) {
                        activeSession = refreshed
                        merged.putAll(fetchBatchQuotes(creds, activeSession, mapOf(exch to chunk)))
                    }
                } else {
                    merged.putAll(batch)
                }
            }
        }
        return merged
    }

    private suspend fun fetchBatchQuotes(
        creds: BrokerFeedSettings,
        session: AngelSessionTokens,
        exchangeTokens: Map<String, List<String>>
    ): Map<String, AngelQuoteSnapshot> {
        val exchObj = JSONObject()
        exchangeTokens.forEach { (exch, tokens) ->
            if (tokens.isNotEmpty()) {
                exchObj.put(exch, JSONArray(tokens))
            }
        }
        if (exchObj.length() == 0) return emptyMap()

        for (mode in listOf("FULL", "OHLC", "LTP")) {
            val payload = JSONObject().apply {
                put("mode", mode)
                put("exchangeTokens", exchObj)
            }
            val req = buildAuthenticatedRestRequest(
                url = "https://apiconnect.angelone.in/rest/secure/angelbroking/market/v1/quote/",
                payload = payload,
                creds = creds,
                session = session
            )
            quoteGate.acquire()
            var abortFallback = false
            val parsed = runCatching {
                restClient.newCall(req).execute().use { resp ->
                    if (resp.code == 401) {
                        cachedSession = null
                        abortFallback = true
                        return@use null
                    }
                    if (resp.code == 403 || resp.code == 429) {
                        Log.w(TAG, "SmartAPI quote rate-limited/blocked (HTTP ${resp.code}, mode=$mode, exchanges=${exchangeTokens.keys})")
                        // Rate-limited or WAF-blocked: do not hammer OHLC/LTP immediately
                        abortFallback = true
                        return@use null
                    }
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    val json = JSONObject(body)
                    if (!json.optBoolean("status", false)) {
                        val code = json.optString("errorcode")
                        if (code.equals("AG8001", ignoreCase = true) || code.equals("AG8002", ignoreCase = true)) {
                            cachedSession = null
                            abortFallback = true
                        }
                        return@use null
                    }
                    val fetched = json.optJSONObject("data")?.optJSONArray("fetched") ?: return@use null
                    val result = mutableMapOf<String, AngelQuoteSnapshot>()
                    for (i in 0 until fetched.length()) {
                        val row = fetched.optJSONObject(i) ?: continue
                        val exch = row.optString("exchange").uppercase()
                        val tok = row.optString("symbolToken").ifBlank { row.optString("symboltoken") }
                        val ltpDouble = row.optDouble("ltp", Double.NaN)
                        if (exch.isBlank() || tok.isBlank() || ltpDouble.isNaN() || ltpDouble <= 0.0) continue
                        val open = row.optDouble("open", Double.NaN).takeIf { !it.isNaN() && it > 0.0 }
                            ?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
                        val high = row.optDouble("high", Double.NaN).takeIf { !it.isNaN() && it > 0.0 }
                            ?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
                        val low = row.optDouble("low", Double.NaN).takeIf { !it.isNaN() && it > 0.0 }
                            ?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
                        val close = row.optDouble("close", Double.NaN).takeIf { !it.isNaN() && it > 0.0 }
                            ?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
                        val netChg = row.optDouble("netChange", Double.NaN).takeIf { !it.isNaN() }
                            ?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
                        val pctChg = row.optDouble("percentChange", Double.NaN).takeIf { !it.isNaN() }
                            ?.let { BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP) }
                        val tradeVol = row.optLong("tradeVolume", -1L).takeIf { it >= 0L }
                        val oi = row.optLong("opnInterest", -1L).takeIf { it >= 0L }
                            ?: row.optLong("openInterest", -1L).takeIf { it >= 0L }
                        result["$exch:$tok"] = AngelQuoteSnapshot(
                            ltp = BigDecimal.valueOf(ltpDouble).setScale(2, RoundingMode.HALF_UP),
                            open = open,
                            high = high,
                            low = low,
                            close = close,
                            netChange = netChg,
                            percentChange = pctChg,
                            tradeVolume = tradeVol,
                            openInterest = oi
                        )
                    }
                    result
                }
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
            if (abortFallback) break
        }
        return emptyMap()
    }

    private suspend fun fetchOptionGreeks(
        creds: BrokerFeedSettings,
        session: AngelSessionTokens,
        underlying: String,
        expiry: String
    ): Map<String, OptionGreeks> {
        val payload = JSONObject().apply {
            put("name", underlying.uppercase())
            put("expirydate", expiry.uppercase())
        }
        for ((idx, url) in OPTION_GREEK_ENDPOINTS.withIndex()) {
            val req = buildAuthenticatedRestRequest(
                url = url,
                payload = payload,
                creds = creds,
                session = session
            )
            greekGate.acquire()
            var allowHostFallback = false
            val parsed = runCatching {
                restClient.newCall(req).execute().use { resp ->
                    if (resp.code == 401) {
                        cachedSession = null
                        return@use null
                    }
                    if (resp.code >= 500 || resp.code == 403) {
                        allowHostFallback = true
                        return@use null
                    }
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    parseOptionGreekResponse(body)
                }
            }.onFailure {
                allowHostFallback = true
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
            if (idx == 0 && !allowHostFallback) break
        }
        return emptyMap()
    }

    private fun buildAuthenticatedRestRequest(
        url: String,
        payload: JSONObject,
        creds: BrokerFeedSettings,
        session: AngelSessionTokens
    ): Request {
        val cleanJwt = normalizeJwtToken(session.jwtToken)
        return Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addHeader("Authorization", "Bearer $cleanJwt")
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .addHeader("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36")
            .addHeader("X-UserType", "USER")
            .addHeader("X-SourceID", "WEB")
            .addHeader("X-ClientLocalIP", "127.0.0.1")
            .addHeader("X-ClientPublicIP", "127.0.0.1")
            .addHeader("X-MACAddress", "02:00:00:00:00:00")
            .addHeader("X-PrivateKey", creds.angelOneApiKey.trim())
            .build()
    }

    data class DiagnosticResult(
        val connected: Boolean,
        val summary: String
    )

    /**
     * Runs an explicit 2-step live connection diagnostic (REST loginByPassword -> SmartStream WS
     * handshake) so the user can immediately see the exact HTTP code, Angel One errorcode, or
     * WebSocket x-error-message without guessing.
     */
    suspend fun diagnoseConnection(creds: BrokerFeedSettings): DiagnosticResult = withContext(Dispatchers.IO) {
        if (!creds.hasAngelOneCredentials()) {
            return@withContext DiagnosticResult(
                connected = false,
                summary = "Missing API Key, Client Code, MPIN, or TOTP Secret."
            )
        }
        val session = try {
            obtainOrRefreshSession(creds, bypassFailureCooldown = true)
        } catch (t: Throwable) {
            return@withContext DiagnosticResult(
                connected = false,
                summary = "Step 1 (REST Login) FAILED: ${t.message ?: t.javaClass.simpleName}"
            )
        }

        // Step 2: Probe SmartStream V2 handshake across official variants
        var lastWsError = "Unknown handshake error"
        for (variant in 0..2) {
            val req = buildSmartStreamRequest(creds, session, attemptIndex = variant)
            val result = probeWebSocketHandshake(req)
            if (result.first) {
                delay(200L) // Allow Angel One to register clean close of diagnostic socket
                return@withContext DiagnosticResult(
                    connected = true,
                    summary = "Step 1 (REST Login): OK (JWT & FeedToken issued)\n" +
                        "Step 2 (SmartStream WS): CONNECTED (variant ${variant + 1}, HTTP 101)"
                )
            }
            lastWsError = result.second
        }
        return@withContext DiagnosticResult(
            connected = false,
            summary = "Step 1 (REST Login): OK (JWT & FeedToken issued)\n" +
                "Step 2 (SmartStream WS) FAILED: $lastWsError"
        )
    }

    private suspend fun probeWebSocketHandshake(request: Request): Pair<Boolean, String> {
        val deferred = CompletableDeferred<Pair<Boolean, String>>()
        var ws: WebSocket? = null
        ws = smartStreamWsClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    deferred.complete(true to "HTTP ${response.code}")
                    webSocket.close(1000, "Diagnostic complete")
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val headerErr = response?.header("x-error-message")
                        ?.takeIf { it.isNotBlank() }
                        ?: response?.header("X-Error-Message")?.takeIf { it.isNotBlank() }
                        ?: runCatching { response?.body?.string()?.trim()?.take(140)?.takeIf { it.isNotBlank() } }.getOrNull()
                    val codePart = response?.code?.let { "HTTP $it" } ?: ""
                    val msg = listOfNotNull(
                        codePart.takeIf { it.isNotBlank() },
                        headerErr ?: t.message
                    ).joinToString(" — ").ifBlank { t.javaClass.simpleName }
                    deferred.complete(false to msg)
                }
            }
        )
        val outcome = withTimeoutOrNull(10_000L) { deferred.await() }
        if (outcome == null) {
            ws.cancel()
            return false to "Timed out after 10s waiting for WebSocket handshake"
        }
        return outcome
    }

    private suspend fun obtainOrRefreshSession(
        creds: BrokerFeedSettings,
        bypassFailureCooldown: Boolean = false
    ): AngelSessionTokens {
        return sessionMutex.withLock {
            val fingerprint = buildSessionFingerprint(creds)
            val existing = cachedSession
            val now = System.currentTimeMillis()
            if (existing != null &&
                existing.fingerprint == fingerprint &&
                (now - existing.createdAtMillis) < SESSION_CACHE_TTL_MS
            ) {
                return@withLock existing.tokens
            }
            val recentFailure = lastLoginFailure
            if (!bypassFailureCooldown &&
                recentFailure != null &&
                recentFailure.fingerprint == fingerprint &&
                (now - recentFailure.failedAtMillis) < LOGIN_FAILURE_COOLDOWN_MS
            ) {
                throw IllegalStateException(recentFailure.message)
            }

            val tokens = try {
                withContext(Dispatchers.IO) {
                    loginSmartApiSessionWithClockSync(creds)
                }
            } catch (t: Throwable) {
                val msg = t.message?.takeIf { it.isNotBlank() } ?: "SmartAPI login failed"
                lastLoginFailure = LoginFailureState(fingerprint, System.currentTimeMillis(), msg)
                throw t
            }
            lastLoginFailure = null
            cachedSession = CachedSession(fingerprint, tokens, System.currentTimeMillis())
            tokens
        }
    }

    private suspend fun loginSmartApiSessionWithClockSync(creds: BrokerFeedSettings): AngelSessionTokens {
        val firstAttempt = executeLoginAcrossHosts(creds, timeMillis = System.currentTimeMillis() + serverClockOffsetMs)
        if (firstAttempt.tokens != null) {
            return firstAttempt.tokens
        }

        // If login failed with a TOTP error, determine authoritative UTC time from Angel One's
        // HTTP Date header (or Binance UTC time endpoint fallback), sync offset, and retry once.
        val isTotpError = firstAttempt.errorMessage.contains("totp", ignoreCase = true) ||
            firstAttempt.errorCode.equals("AB1050", ignoreCase = true)

        if (isTotpError) {
            val serverTime = firstAttempt.serverDateMillis ?: fetchUtcTimeFallbackMillis()
            if (serverTime != null) {
                val newOffset = serverTime - System.currentTimeMillis()
                val prevOffset = serverClockOffsetMs
                serverClockOffsetMs = newOffset
                Log.w(TAG, "Syncing Angel One TOTP clock offset: ${newOffset}ms (prev ${prevOffset}ms)")
                delay(1_150L) // Respect Angel One 1 req/s login rate limit
                val retryTime = if (kotlin.math.abs(newOffset - prevOffset) >= 1_000L) {
                    System.currentTimeMillis() + serverClockOffsetMs
                } else {
                    // Already synced; nudge across potential 30s TOTP boundary
                    System.currentTimeMillis() + serverClockOffsetMs + 15_000L
                }
                val retryAttempt = executeLoginAcrossHosts(creds, timeMillis = retryTime)
                if (retryAttempt.tokens != null) {
                    return retryAttempt.tokens
                }
                throw IllegalStateException(retryAttempt.formattedError())
            }
        }

        throw IllegalStateException(firstAttempt.formattedError())
    }

    private fun executeLoginAcrossHosts(creds: BrokerFeedSettings, timeMillis: Long): LoginAttemptResult {
        var lastResult: LoginAttemptResult? = null
        for ((idx, url) in LOGIN_ENDPOINTS.withIndex()) {
            val attempt = try {
                executeLoginRequest(url, creds, timeMillis)
            } catch (t: Throwable) {
                LoginAttemptResult(errorMessage = "${t.javaClass.simpleName}: ${t.message ?: "Network error"}")
            }
            if (attempt.tokens != null) {
                return attempt
            }
            lastResult = attempt
            // Only try the legacy fallback host on network/WAF/5xx failures — never retry broker credential rejections
            val shouldFallbackHost = idx == 0 && (
                attempt.httpCode == null ||
                    attempt.httpCode == 403 ||
                    attempt.httpCode >= 500 ||
                    attempt.errorCode.isBlank()
                )
            if (!shouldFallbackHost) {
                return attempt
            }
        }
        return lastResult ?: LoginAttemptResult(errorMessage = "SmartAPI login failed")
    }

    private fun fetchUtcTimeFallbackMillis(): Long? {
        return runCatching {
            val req = Request.Builder()
                .url("https://data-api.binance.vision/api/v3/time")
                .get()
                .build()
            restClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use resp.headers.getDate("Date")?.time
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)
                json.optLong("serverTime", 0L).takeIf { it > 0L }
                    ?: resp.headers.getDate("Date")?.time
            }
        }.getOrNull()
    }

    private data class LoginAttemptResult(
        val tokens: AngelSessionTokens? = null,
        val httpCode: Int? = null,
        val errorCode: String = "",
        val errorMessage: String = "",
        val serverDateMillis: Long? = null
    ) {
        fun formattedError(): String {
            return if (errorCode.isNotBlank()) "$errorMessage ($errorCode)" else errorMessage
        }
    }

    private fun executeLoginRequest(
        loginUrl: String,
        creds: BrokerFeedSettings,
        timeMillis: Long
    ): LoginAttemptResult {
        val apiKey = creds.angelOneApiKey.trim()
        val clientCode = creds.angelOneClientCode.trim().uppercase()
        val pin = creds.angelOnePin.trim()
        val totp = generateTotp(creds.angelOneTotpSecret, timeMillis)

        val payload = JSONObject().apply {
            put("clientcode", clientCode)
            put("password", pin)
            put("totp", totp)
            put("state", "live")
        }
        val request = Request.Builder()
            .url(loginUrl)
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .addHeader("Content-Type", "application/json")
            .addHeader("Accept", "application/json")
            .addHeader("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36")
            .addHeader("X-UserType", "USER")
            .addHeader("X-SourceID", "WEB")
            .addHeader("X-ClientLocalIP", "127.0.0.1")
            .addHeader("X-ClientPublicIP", "127.0.0.1")
            .addHeader("X-MACAddress", "02:00:00:00:00:00")
            .addHeader("X-PrivateKey", apiKey)
            .build()

        restClient.newCall(request).execute().use { response ->
            val serverDateMillis = response.headers.getDate("Date")?.time
            val bodyStr = response.body?.string().orEmpty()
            val parsedJson = runCatching { JSONObject(bodyStr) }.getOrNull()

            if (!response.isSuccessful) {
                val jsonMsg = parsedJson?.optString("message")?.takeIf { it.isNotBlank() }
                val code = parsedJson?.optString("errorcode").orEmpty()
                val isWafOrGeoBlock = response.code == 403 && (
                    parsedJson == null ||
                        bodyStr.contains("cloudflare", ignoreCase = true) ||
                        bodyStr.contains("access denied", ignoreCase = true) ||
                        bodyStr.contains("<html", ignoreCase = true)
                    )
                val msg = when {
                    jsonMsg != null -> "$jsonMsg (HTTP ${response.code})"
                    isWafOrGeoBlock -> "HTTP 403 blocked by Angel One WAF/region firewall (cloud/non-India IP may be restricted)"
                    else -> {
                        val snippet = bodyStr.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(90)
                        if (snippet.isNotBlank()) "SmartAPI HTTP ${response.code}: $snippet"
                        else "SmartAPI login failed (HTTP ${response.code})"
                    }
                }
                Log.w(TAG, "SmartAPI login HTTP ${response.code}: $msg [$code]")
                return LoginAttemptResult(
                    httpCode = response.code,
                    errorCode = code,
                    errorMessage = msg,
                    serverDateMillis = serverDateMillis
                )
            }

            if (parsedJson == null) {
                return LoginAttemptResult(
                    httpCode = response.code,
                    errorMessage = "Invalid non-JSON SmartAPI login response (HTTP ${response.code})",
                    serverDateMillis = serverDateMillis
                )
            }

            if (!parsedJson.optBoolean("status", false)) {
                val msg = parsedJson.optString("message").ifBlank { "SmartAPI auth rejected" }
                val code = parsedJson.optString("errorcode").orEmpty()
                Log.w(TAG, "SmartAPI login rejected: $msg [$code]")
                return LoginAttemptResult(
                    httpCode = response.code,
                    errorCode = code,
                    errorMessage = msg,
                    serverDateMillis = serverDateMillis
                )
            }

            val data = parsedJson.optJSONObject("data")
                ?: return LoginAttemptResult(
                    httpCode = response.code,
                    errorMessage = "SmartAPI login returned empty session data",
                    serverDateMillis = serverDateMillis
                )
            val jwt = normalizeJwtToken(data.optString("jwtToken"))
            val feed = data.optString("feedToken").trim()
            if (jwt.isBlank() || feed.isBlank()) {
                return LoginAttemptResult(
                    httpCode = response.code,
                    errorMessage = "SmartAPI login missing jwtToken or feedToken",
                    serverDateMillis = serverDateMillis
                )
            }

            if (serverDateMillis != null) {
                serverClockOffsetMs = serverDateMillis - System.currentTimeMillis()
            }
            Log.d(TAG, "SmartAPI login succeeded for $clientCode")
            return LoginAttemptResult(
                tokens = AngelSessionTokens(jwtToken = jwt, feedToken = feed),
                httpCode = response.code,
                serverDateMillis = serverDateMillis
            )
        }
    }

    /**
     * Fetches historical OHLCV candles from SmartAPI getCandleData for a registered symbol.
     * [interval] is one of ONE_MINUTE, THREE_MINUTE, FIVE_MINUTE, TEN_MINUTE, FIFTEEN_MINUTE,
     * THIRTY_MINUTE, ONE_HOUR, ONE_DAY. Times are exchange (IST) times.
     */
    suspend fun fetchHistoricalCandles(
        symbol: String,
        interval: String,
        fromMillis: Long,
        toMillis: Long,
        background: Boolean = false
    ): Result<List<com.example.domain.signal.Candle>> = withContext(Dispatchers.IO) {
        val creds = credentialsStore.getCurrent()
        if (!creds.hasAngelOneCredentials()) {
            return@withContext Result.failure(IllegalStateException("Angel One credentials not configured"))
        }
        val mapping = resolveTokenOnDemand(symbol)
            ?: return@withContext Result.failure(IllegalStateException("No Angel One token mapped for $symbol"))
        val exchange = exchangeCodeToName(mapping.exchangeType)
        if (exchange.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Unknown exchange for $symbol"))
        }
        fetchCandlesForToken(exchange, mapping.token, interval, fromMillis, toMillis, background)
    }

    /**
     * Daily candles for an NSE cash-market stock that the app does not stream, such as a Nifty
     * 100 name in the zone scan. The token comes from the Scrip Master; nothing is subscribed.
     */
    suspend fun fetchNseEquityCandles(
        symbol: String,
        interval: String,
        fromMillis: Long,
        toMillis: Long,
        background: Boolean = true
    ): Result<List<com.example.domain.signal.Candle>> = withContext(Dispatchers.IO) {
        val creds = credentialsStore.getCurrent()
        if (!creds.hasAngelOneCredentials()) {
            return@withContext Result.failure(IllegalStateException("Angel One credentials not configured"))
        }
        val store = scripMasterStore
            ?: return@withContext Result.failure(IllegalStateException("Angel One Scrip Master unavailable"))
        store.ensureLoaded().onFailure { return@withContext Result.failure(it) }
        val wanted = "${symbol.uppercase()}-EQ"
        val hit = store.search(symbol, MarketSegment.NSE, InstrumentType.STOCK, limit = 30)
            .firstOrNull { it.exchange == "NSE" && it.tradingSymbol.equals(wanted, ignoreCase = true) }
            ?: return@withContext Result.failure(IllegalStateException("$wanted not found in the Scrip Master"))
        fetchCandlesForToken("NSE", hit.symbolToken, interval, fromMillis, toMillis, background)
    }

    private suspend fun fetchCandlesForToken(
        exchange: String,
        token: String,
        interval: String,
        fromMillis: Long,
        toMillis: Long,
        background: Boolean,
        retriedAuth: Boolean = false
    ): Result<List<com.example.domain.signal.Candle>> = withContext(Dispatchers.IO) {
        val creds = credentialsStore.getCurrent()
        val session = runCatching { obtainOrRefreshSession(creds) }.getOrElse {
            return@withContext Result.failure(it)
        }
        val (fromStr, toStr) = formatCandleRangeBounds(fromMillis, toMillis)
        val payload = JSONObject().apply {
            put("exchange", exchange)
            put("symboltoken", token)
            put("interval", interval)
            put("fromdate", fromStr)
            put("todate", toStr)
        }
        val request = buildAuthenticatedRestRequest(
            url = "https://apiconnect.angelone.in/rest/secure/angelbroking/historical/v1/getCandleData",
            payload = payload,
            creds = creds,
            session = session
        )
        candleGate.acquire(reserve = if (background) BACKGROUND_CANDLE_RESERVE else 0)
        var shouldRetryAuth = false
        val result = runCatching {
            restClient.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 401 && !retriedAuth) {
                    cachedSession = null
                    shouldRetryAuth = true
                    error("getCandleData HTTP 401 — retrying with refreshed session")
                }
                if (resp.code == 403 || resp.code == 429) {
                    Log.w(TAG, "getCandleData rate-limited/blocked (HTTP ${resp.code}, $exchange:$token $interval)")
                }
                if (!resp.isSuccessful) error("getCandleData HTTP ${resp.code}")
                val json = JSONObject(body)
                if (!json.optBoolean("status", false)) {
                    val code = json.optString("errorcode")
                    if (code.equals("AG8001", ignoreCase = true) || code.equals("AG8002", ignoreCase = true)) {
                        cachedSession = null
                        if (!retriedAuth) {
                            shouldRetryAuth = true
                        }
                    }
                    error("getCandleData failed: ${json.optString("message")} $code")
                }
                parseAngelCandleDataResponse(body)
            }
        }
        if (shouldRetryAuth && !retriedAuth) {
            return@withContext fetchCandlesForToken(
                exchange = exchange,
                token = token,
                interval = interval,
                fromMillis = fromMillis,
                toMillis = toMillis,
                background = background,
                retriedAuth = true
            )
        }
        result
    }

    companion object {
        private const val TAG = "AngelOnePriceFeed"
        private val IST_CANDLE_FMT: java.time.format.DateTimeFormatter =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                .withZone(java.time.ZoneId.of("Asia/Kolkata"))

        /** Formats IST bounds for SmartAPI `getCandleData`, ensuring `todate` is always >= 1m after `fromdate`. */
        internal fun formatCandleRangeBounds(fromMillis: Long, toMillis: Long): Pair<String, String> {
            val safeFrom = fromMillis.coerceAtLeast(0L)
            val safeTo = maxOf(toMillis, safeFrom + 60_000L)
            return IST_CANDLE_FMT.format(java.time.Instant.ofEpochMilli(safeFrom)) to
                IST_CANDLE_FMT.format(java.time.Instant.ofEpochMilli(safeTo))
        }

        /**
         * Parses and strictly validates SmartAPI `getCandleData` JSON rows into ascending,
         * timestamp-deduplicated candles. Rejects NaN/Inf, non-positive OHLC, `high < low`,
         * negative/NaN volume, and unparseable timestamps via [CandleValidation.normalizeCandle].
         */
        internal fun parseAngelCandleDataResponse(body: String): List<com.example.domain.signal.Candle> {
            val json = JSONObject(body)
            val rows = json.optJSONArray("data") ?: return emptyList()
            val byTs = LinkedHashMap<Long, com.example.domain.signal.Candle>(rows.length())
            for (i in 0 until rows.length()) {
                val row = rows.optJSONArray(i) ?: continue
                if (row.length() < 6) continue
                val ts = runCatching {
                    java.time.OffsetDateTime.parse(row.getString(0)).toInstant()
                }.getOrNull() ?: continue
                val o = row.optDouble(1, Double.NaN)
                val h = row.optDouble(2, Double.NaN)
                val l = row.optDouble(3, Double.NaN)
                val c = row.optDouble(4, Double.NaN)
                val v = row.optDouble(5, 0.0)
                val raw = com.example.domain.signal.Candle(
                    timestamp = ts,
                    open = o,
                    high = h,
                    low = l,
                    close = c,
                    volume = if (v.isNaN() || v.isInfinite()) 0.0 else v
                )
                val normalized = com.example.domain.signal.CandleValidation.normalizeCandle(raw) ?: continue
                byTs[normalized.timestamp.toEpochMilli()] = normalized
            }
            return byTs.entries.sortedBy { it.key }.map { it.value }
        }

        // Angel One throttles per client code, so these are shared by every feed instance.
        // https://smartapi.angelbroking.com/docs/RateLimit
        /** getCandleData: 2 a second, 40 a minute. */
        internal val candleGate = SmartApiRateGate(perSecond = 2, perMinute = 40)
        /** searchScrip: 1 a second. */
        internal val searchGate = SmartApiRateGate(perSecond = 1)
        /** market/v1/quote: 1 request a second to avoid 403/429 bursts across pollers and Option Chain. */
        internal val quoteGate = SmartApiRateGate(perSecond = 1)
        /** marketData/v1/optionGreek: 1 request a second. */
        internal val greekGate = SmartApiRateGate(perSecond = 1)
        /** Per-minute candle slots the startup backfill leaves free for charts the user opens. */
        internal const val BACKGROUND_CANDLE_RESERVE = 10
        private const val SESSION_CACHE_TTL_MS = 4 * 60 * 60 * 1000L // 4 hours
        private const val LOGIN_FAILURE_COOLDOWN_MS = 15_000L // Avoid 15x sequential login retries in a scan cycle
        internal const val MAX_WS_SUBSCRIPTIONS = 1_000
        internal const val WS_SILENT_FALLBACK_MS = 5_000L
        internal const val FALLBACK_POLL_INTERVAL_MS = 5_000L
        internal const val CORRELATION_ID = "ppulse0001" // Strictly 10-char alphanumeric per SmartStream V2 spec

        internal val LOGIN_ENDPOINTS = listOf(
            "https://apiconnect.angelone.in/rest/auth/angelbroking/user/v1/loginByPassword",
            "https://apiconnect.angelbroking.com/rest/auth/angelbroking/user/v1/loginByPassword"
        )

        internal val OPTION_GREEK_ENDPOINTS = listOf(
            "https://apiconnect.angelone.in/rest/secure/angelbroking/marketData/v1/optionGreek",
            "https://apiconnect.angelbroking.com/rest/secure/angelbroking/marketData/v1/optionGreek"
        )

        /**
         * Hashes the credential set so any edit to API key, client code, MPIN, or TOTP secret
         * invalidates the cached session without storing raw secrets in memory keys.
         */
        internal fun buildSessionFingerprint(creds: BrokerFeedSettings): String {
            val material = listOf(
                creds.angelOneApiKey.trim(),
                creds.angelOneClientCode.trim().uppercase(Locale.US),
                creds.angelOnePin.trim(),
                creds.angelOneTotpSecret.trim().uppercase(Locale.US)
            ).joinToString("|")
            val digest = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(Locale.US, it) }
        }

        // Verified static Angel One tokens for seeded NSE/BSE spot indices and cash equities.
        // Active current-month NFO/BFO/MCX futures & options tokens are resolved dynamically via AngelScripMasterStore.
        val TOKEN_MAP = listOf(
            SmartApiTokenMapping("NIFTY", 1, "99926000"),
            SmartApiTokenMapping("BANKNIFTY", 1, "99926009"),
            SmartApiTokenMapping("FINNIFTY", 1, "99926037"),
            SmartApiTokenMapping("MIDCPNIFTY", 1, "99926074"),
            SmartApiTokenMapping("NIFTYNXT50", 1, "99926013"),
            SmartApiTokenMapping("SENSEX", 3, "99919000"),
            SmartApiTokenMapping("BANKEX", 3, "99919012"),
            SmartApiTokenMapping("RELIANCE", 1, "2885"),
            SmartApiTokenMapping("TCS", 1, "11536"),
            SmartApiTokenMapping("HDFCBANK", 1, "1333"),
            SmartApiTokenMapping("TATAMOTORS", 1, "3456"),
            SmartApiTokenMapping("BSE:SBIN", 3, "500112"),
            SmartApiTokenMapping("BSE:BHARTIARTL", 3, "532454")
        )

        private val TOKEN_TO_SYMBOL = TOKEN_MAP.associateBy { it.token }

        internal fun parseOptionGreekResponse(body: String): Map<String, OptionGreeks> {
            val json = runCatching { JSONObject(body) }.getOrNull() ?: return emptyMap()
            if (!json.optBoolean("status", false)) return emptyMap()
            val arr = json.optJSONArray("data") ?: return emptyMap()
            val out = mutableMapOf<String, OptionGreeks>()
            for (i in 0 until arr.length()) {
                val row = arr.optJSONObject(i) ?: continue
                val strike = row.optString("strikePrice").toBigDecimalOrNull()
                    ?.setScale(2, RoundingMode.HALF_UP) ?: continue
                val optType = row.optString("optionType").trim().uppercase()
                if (optType != "CE" && optType != "PE") continue
                val iv = row.optString("impliedVolatility").toDoubleOrNull() ?: 0.0
                val delta = row.optString("delta").toDoubleOrNull() ?: 0.0
                val gamma = row.optString("gamma").toDoubleOrNull() ?: 0.0
                val theta = row.optString("theta").toDoubleOrNull() ?: 0.0
                val vega = row.optString("vega").toDoubleOrNull() ?: 0.0
                out["$strike:$optType"] = OptionGreeks(
                    ivPercent = iv,
                    delta = delta,
                    gamma = gamma,
                    thetaPerDay = theta,
                    vega = vega,
                    isBrokerSupplied = true
                )
            }
            return out
        }

        internal fun exchangeNameToCode(exchange: String): Int = when (exchange.uppercase()) {
            "NSE" -> 1
            "NFO" -> 2
            "BSE" -> 3
            "BFO" -> 4
            "MCX" -> 5
            else -> 1
        }

        internal fun exchangeCodeToName(code: Int): String = when (code) {
            1 -> "NSE"
            2 -> "NFO"
            3 -> "BSE"
            4 -> "BFO"
            5 -> "MCX"
            else -> ""
        }

        internal fun normalizeSearchQuery(raw: String): String {
            // Angel One searchScrip works best with compact uppercase symbols without spaces
            return raw.trim().uppercase().replace(Regex("\\s+"), "")
        }

        internal fun chooseSearchExchanges(
            rawQuery: String,
            segmentFilter: MarketSegment?,
            typeFilter: InstrumentType?
        ): List<String> {
            val upper = rawQuery.trim().uppercase()
            val looksIndexOrOption = upper.contains("NIFTY") ||
                upper.contains("FINNIFTY") ||
                upper.contains("MIDCP") ||
                upper.endsWith("CE") ||
                upper.endsWith("PE") ||
                upper.endsWith("FUT")
            val looksSensex = upper.contains("SENSEX") || upper.contains("BANKEX")
            val looksMcx = upper.contains("GOLD") || upper.contains("SILVER") ||
                upper.contains("CRUDE") || upper.contains("NATURALGAS") ||
                upper.contains("NATGAS") || upper.contains("COPPER") ||
                upper.contains("ZINC") || upper.contains("ALUMINI") ||
                upper.contains("LEAD") || upper.contains("NICKEL") ||
                upper.contains("MENTHA") || upper.contains("BULLDEX")

            return when (segmentFilter) {
                MarketSegment.CRYPTO, MarketSegment.US_STOCK, MarketSegment.FOREX -> emptyList()
                MarketSegment.MCX -> listOf("MCX")
                MarketSegment.BSE -> when (typeFilter) {
                    InstrumentType.OPTIONS, InstrumentType.FUTURES -> listOf("BFO")
                    InstrumentType.STOCK -> listOf("BSE")
                    null -> if (looksSensex || looksIndexOrOption) listOf("BFO", "BSE") else listOf("BSE", "BFO")
                }
                MarketSegment.NSE -> when (typeFilter) {
                    InstrumentType.OPTIONS, InstrumentType.FUTURES -> listOf("NFO")
                    InstrumentType.STOCK -> listOf("NSE")
                    null -> if (looksIndexOrOption) listOf("NFO", "NSE") else listOf("NSE", "NFO")
                }
                null -> when {
                    looksMcx -> listOf("MCX")
                    looksSensex -> listOf("BFO", "BSE")
                    typeFilter == InstrumentType.OPTIONS || typeFilter == InstrumentType.FUTURES -> listOf("NFO", "BFO", "MCX")
                    typeFilter == InstrumentType.STOCK -> listOf("NSE", "BSE")
                    looksIndexOrOption -> listOf("NFO", "BFO", "NSE")
                    else -> listOf("NSE", "NFO", "BSE", "MCX")
                }
            }
        }

        internal fun parseAngelScripResult(
            obj: JSONObject,
            fallbackExchange: String
        ): AngelScripSearchResult? {
            val exchange = obj.optString("exchange").ifBlank { fallbackExchange }.uppercase()
            val tradingSymbol = obj.optString("tradingsymbol").trim().uppercase()
            val token = obj.optString("symboltoken").trim()
            if (tradingSymbol.isBlank() || token.isBlank()) return null

            val rawInstType = obj.optString("instrumenttype").trim().uppercase()
            val optType = when {
                tradingSymbol.endsWith("CE") -> OptionType.CE
                tradingSymbol.endsWith("PE") -> OptionType.PE
                else -> null
            }
            val instType = when {
                rawInstType.contains("OPT") || optType != null -> InstrumentType.OPTIONS
                rawInstType.contains("FUT") || tradingSymbol.endsWith("FUT") -> InstrumentType.FUTURES
                else -> InstrumentType.STOCK
            }
            val segment = when (exchange) {
                "BSE", "BFO" -> MarketSegment.BSE
                "MCX" -> MarketSegment.MCX
                else -> MarketSegment.NSE
            }

            // Build clean unique symbol for Room & Watchlist
            val cleanSymbol = when {
                exchange == "NSE" && tradingSymbol.endsWith("-EQ") -> tradingSymbol.removeSuffix("-EQ")
                exchange == "BSE" -> "BSE:${tradingSymbol.removeSuffix("-EQ")}"
                else -> tradingSymbol
            }

            val rawName = obj.optString("name").trim()
            val displayName = when {
                instType == InstrumentType.OPTIONS -> "$exchange Option • $tradingSymbol"
                instType == InstrumentType.FUTURES -> "$exchange Futures • $tradingSymbol"
                rawName.isNotBlank() && !rawName.equals(cleanSymbol, ignoreCase = true) -> "$rawName ($exchange)"
                else -> "$tradingSymbol ($exchange)"
            }

            val parsedLot = obj.optString("lotsize").toIntOrNull()?.takeIf { it > 0 }
                ?: inferDefaultLotSize(tradingSymbol, instType)

            val rawTick = obj.optString("tick_size").toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
            val tickSize = when {
                rawTick == null -> BigDecimal("0.05")
                rawTick >= BigDecimal("1.0") && instType != InstrumentType.FUTURES ->
                    rawTick.divide(BigDecimal("100"), 2, RoundingMode.HALF_UP).max(BigDecimal("0.05"))
                else -> rawTick.setScale(2, RoundingMode.HALF_UP)
            }

            val rawStrike = obj.optString("strike").toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO }
            val strikePrice = when {
                optType == null -> null
                rawStrike != null && rawStrike > BigDecimal("200000") ->
                    rawStrike.divide(BigDecimal("100"), 2, RoundingMode.HALF_UP)
                rawStrike != null -> rawStrike.setScale(2, RoundingMode.HALF_UP)
                else -> (
                    Regex("\\d{2}[A-Z]{3}\\d{2}(\\d+)(CE|PE)$").find(tradingSymbol)?.groupValues?.getOrNull(1)
                        ?: Regex("(\\d{3,5})(CE|PE)$").find(tradingSymbol)?.groupValues?.getOrNull(1)
                    )?.toBigDecimalOrNull()?.setScale(2, RoundingMode.HALF_UP)
            }

            val expiry = obj.optString("expiry").trim().takeIf { it.isNotBlank() }

            return AngelScripSearchResult(
                exchange = exchange,
                tradingSymbol = tradingSymbol,
                symbol = cleanSymbol,
                symbolToken = token,
                displayName = displayName,
                segment = segment,
                instrumentType = instType,
                lotSize = parsedLot,
                tickSize = tickSize,
                expiryLabel = expiry,
                strikePrice = strikePrice,
                optionType = optType,
                exchangeTypeCode = exchangeNameToCode(exchange)
            )
        }

        /**
         * The lot size to use when a scrip master row carries no usable `lotsize` field.
         *
         * The table itself lives in [IndexLotSize], which is also what the option chain and the
         * ratio lab fall back to. It used to be inline here, which is how it came to disagree with
         * both of them: this copy still said NIFTY 75 and FINNIFTY 65 after the January 2026
         * re-cut, while the seeded demo instruments were two re-cuts behind at 25.
         */
        internal fun inferDefaultLotSize(tradingSymbol: String, type: InstrumentType): Int {
            if (type == InstrumentType.STOCK) return 1
            return IndexLotSize.forSymbolOrDefault(tradingSymbol, default = 1)
        }

        internal fun normalizeJwtToken(rawToken: String): String {
            return rawToken.trim()
                .removePrefix("Bearer ")
                .removePrefix("bearer ")
                .trim()
        }

        /**
         * Builds a SmartStream V2 handshake request cycling across Angel One's 3 documented auth modes:
         * - Attempt % 3 == 0: Raw JWT in Authorization header (matches official smartapi-python SmartWebSocketV2)
         * - Attempt % 3 == 1: Bearer-prefixed JWT in Authorization header
         * - Attempt % 3 == 2: Query parameters (?clientCode=...&feedToken=...&apiKey=...) + raw JWT header
         */
        internal fun buildSmartStreamRequest(
            creds: BrokerFeedSettings,
            session: AngelSessionTokens,
            attemptIndex: Int = 0
        ): Request {
            val apiKey = creds.angelOneApiKey.trim()
            val clientCode = creds.angelOneClientCode.trim().uppercase()
            val cleanJwt = normalizeJwtToken(session.jwtToken)
            val mode = Math.floorMod(attemptIndex, 3)

            val url = if (mode == 2) {
                "https://smartapisocket.angelone.in/smart-stream".toHttpUrl().newBuilder()
                    .addQueryParameter("clientCode", clientCode)
                    .addQueryParameter("feedToken", session.feedToken)
                    .addQueryParameter("apiKey", apiKey)
                    .build()
                    .toString()
                    .replaceFirst("https://", "wss://")
            } else {
                "wss://smartapisocket.angelone.in/smart-stream"
            }

            val authHeaderValue = if (mode == 1) "Bearer $cleanJwt" else cleanJwt

            return Request.Builder()
                .url(url)
                .addHeader("Authorization", authHeaderValue)
                .addHeader("x-api-key", apiKey)
                .addHeader("x-client-code", clientCode)
                .addHeader("x-feed-token", session.feedToken)
                .build()
        }

        internal fun buildSubscriptionPayload(
            mappings: List<SmartApiTokenMapping> = TOKEN_MAP,
            mode: Int = 1
        ): String {
            val grouped = mappings.groupBy { it.exchangeType }
            val tokenList = JSONArray()
            grouped.forEach { (exchangeType, items) ->
                tokenList.put(
                    JSONObject().apply {
                        put("exchangeType", exchangeType)
                        put("tokens", JSONArray(items.map { it.token }.distinct()))
                    }
                )
            }
            return JSONObject().apply {
                put("correlationID", CORRELATION_ID)
                put("action", 1) // Subscribe
                put("params", JSONObject().apply {
                    put("mode", mode) // 1 = LTP, 2 = Quote, 3 = Snap Quote (LTP + OI + Volume)
                    put("tokenList", tokenList)
                })
            }.toString()
        }

        internal fun buildUnsubscriptionPayload(
            mappings: List<SmartApiTokenMapping>,
            mode: Int = 1
        ): String {
            val grouped = mappings.groupBy { it.exchangeType }
            val tokenList = JSONArray()
            grouped.forEach { (exchangeType, items) ->
                tokenList.put(
                    JSONObject().apply {
                        put("exchangeType", exchangeType)
                        put("tokens", JSONArray(items.map { it.token }.distinct()))
                    }
                )
            }
            return JSONObject().apply {
                put("correlationID", CORRELATION_ID)
                put("action", 0) // Unsubscribe
                put("params", JSONObject().apply {
                    put("mode", mode)
                    put("tokenList", tokenList)
                })
            }.toString()
        }

        /**
         * Decodes SmartStream V2 Binary Packet (LTP 51B / Quote 123B / Snap Quote 379B, little-endian):
         * [0] subscriptionMode (1 byte)
         * [1] exchangeType (1 byte)
         * [2..26] token (25 bytes C-string null-terminated ASCII)
         * [27..34] sequenceNumber (int64)
         * [35..42] exchangeTimestamp (int64)
         * [43..50] lastTradedPrice (int64 in paise -> / 100)
         * [67..74] volumeTradeForTheDay (int64, Mode 2 & 3)
         * [131..138] openInterest (int64, Mode 3 Snap Quote)
         */
        fun parseSmartApiBinaryPacket(bytes: ByteArray): TokenLiveTick? {
            if (bytes.size < 51) return null
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val mode = buffer.get().toInt() and 0xFF
            val exchangeType = buffer.get().toInt() and 0xFF
            if (exchangeType !in 1..5) {
                Log.w(TAG, "Rejected SmartStream packet with invalid exchangeType=$exchangeType")
                return null
            }
            val tokenBytes = ByteArray(25)
            buffer.get(tokenBytes)
            // CRITICAL: Slice at the FIRST null byte (C-string) so trailing buffer garbage never breaks token lookup
            val nullIdx = tokenBytes.indexOf(0.toByte())
            val cleanTokenBytes = if (nullIdx >= 0) tokenBytes.copyOf(nullIdx) else tokenBytes
            val token = String(cleanTokenBytes, Charsets.US_ASCII).trim()
            if (token.isBlank()) return null

            buffer.long // sequenceNumber
            val exchangeTs = buffer.long
            if (exchangeTs <= 0L) {
                Log.w(TAG, "Rejected SmartStream packet with missing/invalid exchangeTs=$exchangeTs for $exchangeType:$token")
                return null
            }
            val ltpPaise = buffer.long
            if (ltpPaise <= 0L) return null
            val ltp = BigDecimal(ltpPaise).divide(BigDecimal(100), 2, RoundingMode.HALF_UP)

            val volume = if (mode >= 2 && bytes.size >= 75) {
                buffer.getLong(67).takeIf { it >= 0L }
            } else {
                null
            }
            val openInterest = if (mode >= 3 && bytes.size >= 139) {
                buffer.getLong(131).takeIf { it >= 0L }
            } else {
                null
            }

            return TokenLiveTick(
                exchangeType = exchangeType,
                token = token,
                ltp = ltp,
                openInterest = openInterest,
                volume = volume,
                timestampMillis = exchangeTs
            )
        }

        fun parseSmartApiLtpPacket(
            bytes: ByteArray,
            universe: Map<String, Instrument>,
            tokenLookup: (exchangeType: Int, token: String) -> SmartApiTokenMapping? = { _, tok -> TOKEN_TO_SYMBOL[tok] }
        ): PriceTick? {
            val raw = parseSmartApiBinaryPacket(bytes) ?: return null
            val mapping = tokenLookup(raw.exchangeType, raw.token) ?: return null
            val inst = universe[mapping.symbol] ?: return null
            val ltp = RiskMath.roundToTick(raw.ltp, inst.tickSize)
            return PriceTick(
                symbol = inst.symbol,
                ltp = ltp,
                timestampMillis = raw.timestampMillis,
                volume = raw.volume
            )
        }

        /**
         * RFC 6238 TOTP generator from Base32 secret (for Angel One SmartAPI login).
         */
        fun generateTotp(base32Secret: String, timeMillis: Long = System.currentTimeMillis()): String {
            val cleaned = base32Secret.uppercase().filter { it in "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567" }
            if (cleaned.isEmpty()) return "000000"
            val key = decodeBase32(cleaned)
            if (key.isEmpty()) return "000000"
            val counter = timeMillis / 1000L / 30L
            val data = ByteBuffer.allocate(8).putLong(counter).array()
            val mac = Mac.getInstance("HmacSHA1").apply {
                init(SecretKeySpec(key, "HmacSHA1"))
            }
            val hash = mac.doFinal(data)
            val offset = hash.last().toInt() and 0x0F
            val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
                ((hash[offset + 1].toInt() and 0xFF) shl 16) or
                ((hash[offset + 2].toInt() and 0xFF) shl 8) or
                (hash[offset + 3].toInt() and 0xFF)
            val otp = binary % 1_000_000
            return otp.toString().padStart(6, '0')
        }

        private fun decodeBase32(input: String): ByteArray {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
            var buffer = 0
            var bitsLeft = 0
            val out = mutableListOf<Byte>()
            for (ch in input) {
                val valIdx = alphabet.indexOf(ch)
                if (valIdx < 0) continue
                buffer = (buffer shl 5) or valIdx
                bitsLeft += 5
                if (bitsLeft >= 8) {
                    out.add(((buffer shr (bitsLeft - 8)) and 0xFF).toByte())
                    bitsLeft -= 8
                }
            }
            return out.toByteArray()
        }
    }
}
