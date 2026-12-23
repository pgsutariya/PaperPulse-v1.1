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
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Shoonya (Finvasia) NorenWSTP WebSocket adapter (NSE, BSE, MCX).
 * Connects to `wss://api.shoonya.com/NorenWSTP/`, performs the JSON `c` session handshake,
 * subscribes to touchline streams (`t: "t"`), and parses `tk` / `tf` ticks.
 * Read-only market data — never places real broker orders.
 */
@Singleton
class ShoonyaPriceFeed @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val credentialsStore: SecureBrokerCredentialsStore,
    private val appScope: CoroutineScope
) : PriceFeed {

    override val depthCapability: DepthCapability = DepthCapability.L1_ONLY

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 128)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.BROKER_SHOONYA, "Shoonya idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Enter Shoonya User ID & Session Token")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val universe = ConcurrentHashMap<String, Instrument>()
    private val tokenToSymbol = ConcurrentHashMap<String, String>()
    private var streamJob: Job? = null

    override fun setUniverse(instruments: List<Instrument>) {
        universe.clear()
        tokenToSymbol.clear()
        instruments.forEach { inst ->
            universe[inst.symbol] = inst
            val norm = normalizeSymbol(inst.symbol)
            SYMBOL_TO_SHOONYA_KEY[norm]?.let { key ->
                val tok = key.substringAfter("|")
                tokenToSymbol[tok] = inst.symbol
            }
        }
    }

    override fun start() {
        if (streamJob?.isActive == true) return
        val creds = credentialsStore.getCurrent()
        if (!creds.hasShoonyaCredentials()) {
            _liveStatus.value = LiveConnectionStatus.ERROR
            _statusDetail.value = "Missing Shoonya User ID or Session Token"
            _connectionState.value = FeedConnectionState.Disconnected(
                FeedSourceType.BROKER_SHOONYA,
                _statusDetail.value
            )
            return
        }

        streamJob = appScope.launch(Dispatchers.Default) {
            var activeWs: okhttp3.WebSocket? = null
            reconnectingWebSocketFlow(
                client = okHttpClient,
                appPingIntervalMs = 25_000L,
                appPingPayload = """{"t":"h"}""",
                requestProvider = { Request.Builder().url(SHOONYA_WS_URL).build() },
                onStatusChange = { status, detail ->
                    _liveStatus.value = status
                    _statusDetail.value = detail
                    _connectionState.value = when (status) {
                        LiveConnectionStatus.CONNECTED -> FeedConnectionState.Connected(
                            FeedSourceType.BROKER_SHOONYA,
                            "Shoonya NorenWSTP Live"
                        )
                        LiveConnectionStatus.CONNECTING, LiveConnectionStatus.RECONNECTING ->
                            FeedConnectionState.Connecting(FeedSourceType.BROKER_SHOONYA)
                        LiveConnectionStatus.DISCONNECTED, LiveConnectionStatus.ERROR ->
                            FeedConnectionState.Disconnected(FeedSourceType.BROKER_SHOONYA, detail)
                    }
                }
            )
                .transform { event ->
                    when (event) {
                        is WebSocketEvent.Open -> {
                            activeWs = event.webSocket
                            val connect = JSONObject().apply {
                                put("t", "c")
                                put("uid", creds.shoonyaUserId.trim())
                                put("actid", creds.shoonyaUserId.trim())
                                put("susertoken", creds.shoonyaSessionToken.trim())
                                put("source", "API")
                            }
                            event.webSocket.send(connect.toString())
                        }
                        is WebSocketEvent.TextMessage -> {
                            val json = runCatching { JSONObject(event.text) }.getOrNull() ?: return@transform
                            when (json.optString("t")) {
                                "ck" -> {
                                    if (json.optString("s") == "OK") {
                                        val keys = activeSubscriptionKeys()
                                        val sub = JSONObject().apply {
                                            put("t", "t")
                                            put("k", keys.joinToString("#"))
                                        }
                                        activeWs?.send(sub.toString())
                                    } else {
                                        _statusDetail.value = "Shoonya auth rejected"
                                    }
                                }
                                "tk", "tf" -> {
                                    val tk = json.optString("tk")
                                    val lp = json.optString("lp").toDoubleOrNull() ?: return@transform
                                    if (!lp.isFinite() || lp <= 0.0) return@transform
                                    val sym = tokenToSymbol[tk] ?: DEFAULT_TOKEN_TO_SYMBOL[tk] ?: return@transform
                                    val inst = universe[sym] ?: return@transform
                                    val ltp = RiskMath.roundToTick(
                                        BigDecimal.valueOf(lp).max(inst.tickSize),
                                        inst.tickSize
                                    )
                                    universe[sym] = inst.copy(ltp = ltp)
                                    emit(PriceTick(sym, ltp, System.currentTimeMillis()))
                                }
                            }
                        }
                        is WebSocketEvent.Closed, is WebSocketEvent.Failure -> {
                            activeWs = null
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
            FeedSourceType.BROKER_SHOONYA,
            "Shoonya stopped"
        )
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val inst = universe[symbol] ?: return
        val factor = BigDecimal.ONE.add(percentDelta.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        val nudged = RiskMath.roundToTick(inst.ltp.multiply(factor).max(inst.tickSize), inst.tickSize)
        universe[symbol] = inst.copy(ltp = nudged)
        _ticks.emit(PriceTick(symbol, nudged, System.currentTimeMillis()))
    }

    private fun activeSubscriptionKeys(): List<String> {
        val mapped = universe.keys.mapNotNull { SYMBOL_TO_SHOONYA_KEY[normalizeSymbol(it)] }.distinct()
        return mapped.ifEmpty { SYMBOL_TO_SHOONYA_KEY.values.distinct() }
    }

    companion object {
        private const val SHOONYA_WS_URL = "wss://api.shoonya.com/NorenWSTP/"

        private fun normalizeSymbol(raw: String): String =
            raw.trim().uppercase(Locale.US)
                .removePrefix("NSE:")
                .removePrefix("BSE:")
                .removePrefix("MCX:")
                .replace(" ", "")

        private val SYMBOL_TO_SHOONYA_KEY: Map<String, String> = mapOf(
            "NIFTY" to "NSE|26000",
            "NIFTY50" to "NSE|26000",
            "BANKNIFTY" to "NSE|26009",
            "FINNIFTY" to "NSE|26037",
            "MIDCPNIFTY" to "NSE|26074",
            "INDIAVIX" to "NSE|26017",
            "SENSEX" to "BSE|1",
            "RELIANCE" to "NSE|2885",
            "TCS" to "NSE|11536",
            "HDFCBANK" to "NSE|1333",
            "ICICIBANK" to "NSE|4963",
            "INFY" to "NSE|1594",
            "SBIN" to "NSE|3045"
        )

        private val DEFAULT_TOKEN_TO_SYMBOL: Map<String, String> = mapOf(
            "26000" to "NIFTY",
            "26009" to "BANKNIFTY",
            "26037" to "FINNIFTY",
            "26074" to "MIDCPNIFTY",
            "26017" to "INDIAVIX",
            "1" to "SENSEX",
            "2885" to "RELIANCE",
            "11536" to "TCS",
            "1333" to "HDFCBANK",
            "4963" to "ICICIBANK",
            "1594" to "INFY",
            "3045" to "SBIN"
        )
    }
}
