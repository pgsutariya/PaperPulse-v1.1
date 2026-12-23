package com.example.data.feed.live

import com.example.data.feed.PriceFeed
import com.example.domain.depth.DepthCapability
import com.example.domain.engine.RiskMath
import com.example.domain.model.FeedConnectionState
import com.example.domain.model.FeedSourceType
import com.example.domain.model.Instrument
import com.example.domain.model.PriceTick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Delta Exchange (India & Global) Crypto Options & Perpetuals WebSocket adapter.
 * Connects to `wss://socket.india.delta.exchange` (or `wss://socket.delta.exchange` when global mode is set),
 * subscribes to public `v2/ticker` streams, and emits normalized live ticks.
 * Read-only market data — never places real orders.
 */
@Singleton
class DeltaExchangePriceFeed @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val credentialsStore: SecureBrokerCredentialsStore,
    private val appScope: CoroutineScope
) : PriceFeed {

    override val depthCapability: DepthCapability = DepthCapability.L1_ONLY

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 128)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.BROKER_DELTA_EXCHANGE, "Delta Exchange idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Public Delta Exchange v2/ticker WS")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val universe = ConcurrentHashMap<String, Instrument>()
    private var streamJob: Job? = null

    override fun setUniverse(instruments: List<Instrument>) {
        instruments.forEach { universe[it.symbol] = it }
    }

    override fun start() {
        if (streamJob?.isActive == true) return
        val creds = credentialsStore.getCurrent()
        val wsUrl = if (creds.deltaUseGlobal) DELTA_GLOBAL_WS_URL else DELTA_INDIA_WS_URL

        streamJob = appScope.launch(Dispatchers.Default) {
            reconnectingWebSocketFlow(
                client = okHttpClient,
                backoff = BackoffStrategy(initialDelayMs = 1_500L, maxDelayMs = 35_000L),
                appPingIntervalMs = 25_000L,
                appPingPayload = """{"type":"ping"}""",
                requestProvider = {
                    val req = Request.Builder().url(wsUrl)
                    if (creds.deltaApiKey.isNotBlank()) {
                        req.addHeader("api-key", creds.deltaApiKey.trim())
                    }
                    req.build()
                },
                onStatusChange = { status, detail ->
                    _liveStatus.value = status
                    _statusDetail.value = detail
                    _connectionState.value = when (status) {
                        LiveConnectionStatus.CONNECTED -> FeedConnectionState.Connected(
                            FeedSourceType.BROKER_DELTA_EXCHANGE,
                            if (creds.deltaUseGlobal) "Delta Global v2/ticker Live" else "Delta India v2/ticker Live"
                        )
                        LiveConnectionStatus.CONNECTING, LiveConnectionStatus.RECONNECTING ->
                            FeedConnectionState.Connecting(FeedSourceType.BROKER_DELTA_EXCHANGE)
                        LiveConnectionStatus.DISCONNECTED, LiveConnectionStatus.ERROR ->
                            FeedConnectionState.Disconnected(FeedSourceType.BROKER_DELTA_EXCHANGE, detail)
                    }
                }
            )
                .transform { event ->
                    when (event) {
                        is WebSocketEvent.Open -> {
                            event.webSocket.send(buildSubscribePayload(universe.keys))
                        }
                        is WebSocketEvent.TextMessage -> {
                            val parsed = parseDeltaTickerJson(event.text) ?: return@transform
                            val appSym = mapDeltaSymbolToApp(parsed.first, universe.keys) ?: return@transform
                            val inst = universe[appSym] ?: return@transform
                            val ltp = RiskMath.roundToTick(
                                BigDecimal.valueOf(parsed.second).max(inst.tickSize),
                                inst.tickSize
                            )
                            universe[appSym] = inst.copy(ltp = ltp)
                            emit(PriceTick(appSym, ltp, System.currentTimeMillis()))
                        }
                        else -> Unit
                    }
                }
                .conflate()
                .throttlePerInstrument(350L)
                .flowOn(Dispatchers.Default)
                .collect { _ticks.emit(it) }
        }
    }

    override fun stop() {
        streamJob?.cancel()
        streamJob = null
        _liveStatus.value = LiveConnectionStatus.DISCONNECTED
        _statusDetail.value = "Disconnected"
        _connectionState.value = FeedConnectionState.Disconnected(
            FeedSourceType.BROKER_DELTA_EXCHANGE,
            "Delta Exchange stopped"
        )
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val inst = universe[symbol] ?: return
        val factor = BigDecimal.ONE.add(percentDelta.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        val nudged = RiskMath.roundToTick(inst.ltp.multiply(factor).max(inst.tickSize), inst.tickSize)
        universe[symbol] = inst.copy(ltp = nudged)
        _ticks.emit(PriceTick(symbol, nudged, System.currentTimeMillis()))
    }

    companion object {
        internal const val DELTA_INDIA_WS_URL = "wss://socket.india.delta.exchange"
        internal const val DELTA_GLOBAL_WS_URL = "wss://socket.delta.exchange"
        private val DEFAULT_SYMBOLS = listOf("BTCUSD", "ETHUSD", "SOLUSD", "XRPUSD", "DOGEUSD", "BNBUSD", "ADAUSD", "AVAXUSD")

        internal fun buildSubscribePayload(universeKeys: Collection<String>): String {
            val mapped = universeKeys.mapNotNull { sym ->
                val u = sym.uppercase(Locale.US)
                when {
                    u.startsWith("BTC") -> "BTCUSD"
                    u.startsWith("ETH") -> "ETHUSD"
                    u.startsWith("SOL") -> "SOLUSD"
                    u.startsWith("XRP") -> "XRPUSD"
                    u.startsWith("DOGE") -> "DOGEUSD"
                    u.startsWith("BNB") -> "BNBUSD"
                    u.startsWith("ADA") -> "ADAUSD"
                    u.startsWith("AVAX") -> "AVAXUSD"
                    else -> null
                }
            }.distinct()
            val symbols = mapped.ifEmpty { DEFAULT_SYMBOLS }
            return JSONObject().apply {
                put("type", "subscribe")
                put("payload", JSONObject().apply {
                    put("channels", JSONArray().apply {
                        put(JSONObject().apply {
                            put("name", "v2/ticker")
                            put("symbols", JSONArray(symbols))
                        })
                    })
                })
            }.toString()
        }

        internal fun parseDeltaTickerJson(raw: String): Pair<String, Double>? {
            return runCatching {
                val json = Json.parseToJsonElement(raw).jsonObject
                if (json["type"]?.jsonPrimitive?.content != "v2/ticker") return null
                val sym = json["symbol"]?.jsonPrimitive?.content
                    ?.uppercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
                val mark = json["mark_price"]?.jsonPrimitive?.content?.toDoubleOrNull()
                    ?: json["close"]?.jsonPrimitive?.doubleOrNull
                    ?: return null
                if (!mark.isFinite() || mark <= 0.0) return null
                sym to mark
            }.getOrNull()
        }

        private fun mapDeltaSymbolToApp(deltaSym: String, universeKeys: Set<String>): String? {
            if (deltaSym in universeKeys) return deltaSym
            val usdtCandidate = if (deltaSym.endsWith("USD")) "${deltaSym}T" else deltaSym
            if (usdtCandidate in universeKeys) return usdtCandidate
            val base = deltaSym.removeSuffix("USD").removeSuffix("USDT")
            return universeKeys.firstOrNull { it.uppercase(Locale.US).startsWith(base) }
        }
    }
}
