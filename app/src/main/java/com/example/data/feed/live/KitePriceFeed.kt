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
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Zerodha Kite Connect (KiteTicker) Binary WebSocket adapter.
 * Implements official KiteTicker binary packet framing (LTP / Quote / Full / Index packets).
 * Prices only — never places real broker orders.
 */
@Singleton
class KitePriceFeed @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val credentialsStore: SecureBrokerCredentialsStore,
    private val appScope: CoroutineScope
) : PriceFeed {

    override val depthCapability: DepthCapability = DepthCapability.L1_ONLY

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 128)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.BROKER_KITE, "KiteTicker idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Enter Kite API Key & Access Token")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val universe = ConcurrentHashMap<String, Instrument>()
    private val tokenToSymbol = ConcurrentHashMap<Int, String>()
    private var streamJob: Job? = null

    override fun setUniverse(instruments: List<Instrument>) {
        universe.clear()
        tokenToSymbol.clear()
        instruments.forEach { inst ->
            universe[inst.symbol] = inst
            val key = normalizeSymbol(inst.symbol)
            SYMBOL_TO_KITE_TOKEN[key]?.let { token ->
                tokenToSymbol[token] = inst.symbol
            }
        }
    }

    override fun start() {
        if (streamJob?.isActive == true) return
        val creds = credentialsStore.getCurrent()
        if (creds.kiteApiKey.isBlank() || creds.kiteAccessToken.isBlank()) {
            _liveStatus.value = LiveConnectionStatus.ERROR
            _statusDetail.value = "Missing Kite API Key or Access Token"
            _connectionState.value = FeedConnectionState.Disconnected(
                FeedSourceType.BROKER_KITE,
                _statusDetail.value
            )
            return
        }

        val url = "wss://ws.kite.trade?api_key=${creds.kiteApiKey}&access_token=${creds.kiteAccessToken}"
        streamJob = appScope.launch(Dispatchers.Default) {
            reconnectingWebSocketFlow(
                client = okHttpClient,
                requestProvider = { Request.Builder().url(url).build() },
                onStatusChange = { status, detail ->
                    _liveStatus.value = status
                    _statusDetail.value = detail
                    _connectionState.value = when (status) {
                        LiveConnectionStatus.CONNECTED -> FeedConnectionState.Connected(
                            FeedSourceType.BROKER_KITE,
                            "KiteTicker Live Binary WS"
                        )
                        LiveConnectionStatus.CONNECTING, LiveConnectionStatus.RECONNECTING ->
                            FeedConnectionState.Connecting(FeedSourceType.BROKER_KITE)
                        LiveConnectionStatus.DISCONNECTED, LiveConnectionStatus.ERROR ->
                            FeedConnectionState.Disconnected(FeedSourceType.BROKER_KITE, detail)
                    }
                }
            )
                .transform { event ->
                    when (event) {
                        is WebSocketEvent.Open -> {
                            val tokens = activeSubscriptionTokens()
                            val sub = JSONObject().apply {
                                put("a", "subscribe")
                                put("v", JSONArray(tokens))
                            }
                            event.webSocket.send(sub.toString())
                            val mode = JSONObject().apply {
                                put("a", "mode")
                                put("v", JSONArray().apply {
                                    put("ltp")
                                    put(JSONArray(tokens))
                                })
                            }
                            event.webSocket.send(mode.toString())
                        }
                        is WebSocketEvent.BinaryMessage -> {
                            val parsed = parseKiteBinaryPackets(
                                bytes = event.bytes.toByteArray(),
                                tokenMap = activeTokenLookup()
                            )
                            val now = System.currentTimeMillis()
                            for ((symbol, rawPrice) in parsed) {
                                val inst = universe[symbol] ?: continue
                                val ltp = RiskMath.roundToTick(
                                    BigDecimal.valueOf(rawPrice).max(inst.tickSize),
                                    inst.tickSize
                                )
                                universe[symbol] = inst.copy(ltp = ltp)
                                emit(PriceTick(symbol, ltp, now))
                            }
                        }
                        is WebSocketEvent.TextMessage -> {
                            runCatching {
                                val json = JSONObject(event.text)
                                if (json.optString("type") == "error") {
                                    val msg = json.optString("data", "KiteTicker error")
                                    _statusDetail.value = msg
                                }
                            }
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
            FeedSourceType.BROKER_KITE,
            "KiteTicker stopped"
        )
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val inst = universe[symbol] ?: return
        val factor = BigDecimal.ONE.add(percentDelta.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        val nudged = RiskMath.roundToTick(inst.ltp.multiply(factor).max(inst.tickSize), inst.tickSize)
        universe[symbol] = inst.copy(ltp = nudged)
        _ticks.emit(PriceTick(symbol, nudged, System.currentTimeMillis()))
    }

    private fun activeSubscriptionTokens(): List<Int> {
        val mapped = tokenToSymbol.keys.toList()
        return if (mapped.isNotEmpty()) mapped else DEFAULT_KITE_TOKEN_TO_SYMBOL.keys.toList()
    }

    private fun activeTokenLookup(): Map<Int, String> {
        return if (tokenToSymbol.isNotEmpty()) tokenToSymbol else DEFAULT_KITE_TOKEN_TO_SYMBOL
    }

    companion object {
        /**
         * Official KiteTicker binary framing decoder:
         *  - Bytes [0..1]: uint16 packet count (big-endian)
         *  - Repeated `count` times:
         *      - uint16 packet length `len` (big-endian)
         *      - `len` payload bytes where bytes [0..3] = int32 instrumentToken,
         *        bytes [4..7] = int32 lastTradedPrice scaled by divisor (100 for NSE/BSE/NFO/MCX, 1e7 for CDS).
         * Supports LTP (8B), Index Quote (28B), Index Full (32B), Quote (44B), and Full (184B).
         */
        internal fun parseKiteBinaryPackets(
            bytes: ByteArray,
            tokenMap: Map<Int, String>
        ): List<Pair<String, Double>> {
            if (bytes.size < 4) return emptyList()
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            val count = buf.short.toInt() and 0xFFFF
            if (count <= 0) return emptyList()

            val out = ArrayList<Pair<String, Double>>(count)
            for (i in 0 until count) {
                if (buf.remaining() < 2) break
                val packetLen = buf.short.toInt() and 0xFFFF
                if (packetLen <= 0 || buf.remaining() < packetLen) break
                val startPos = buf.position()
                if (packetLen >= 8) {
                    val token = buf.int
                    val rawLtp = buf.int
                    val symbol = tokenMap[token]
                    if (symbol != null && rawLtp > 0) {
                        val segmentCode = token and 0xFF
                        val divisor = if (segmentCode == 3 || segmentCode == 6) 10_000_000.0 else 100.0
                        out += symbol to (rawLtp.toDouble() / divisor)
                    }
                }
                buf.position(startPos + packetLen)
            }
            return out
        }

        private fun normalizeSymbol(raw: String): String =
            raw.trim().uppercase(Locale.US)
                .removePrefix("NSE:")
                .removePrefix("BSE:")
                .replace(" ", "")

        private val DEFAULT_KITE_TOKEN_TO_SYMBOL: Map<Int, String> = mapOf(
            256265 to "NIFTY",
            260105 to "BANKNIFTY",
            257801 to "FINNIFTY",
            265 to "SENSEX",
            264969 to "INDIAVIX",
            738561 to "RELIANCE",
            2953217 to "TCS",
            341249 to "HDFCBANK",
            1270529 to "ICICIBANK",
            408065 to "INFY",
            779521 to "SBIN",
            424961 to "ITC",
            492033 to "KOTAKBANK",
            2939649 to "LT",
            1510401 to "AXISBANK",
            2714625 to "BHARTIARTL",
            884737 to "TATAMOTORS",
            969473 to "WIPRO",
            2815745 to "MARUTI",
            857857 to "SUNPHARMA"
        )

        private val SYMBOL_TO_KITE_TOKEN: Map<String, Int> = buildMap {
            DEFAULT_KITE_TOKEN_TO_SYMBOL.forEach { (tok, sym) -> put(sym, tok) }
            put("NIFTY50", 256265)
            put("NIFTYBANK", 260105)
            put("INDIAVIX", 264969)
        }
    }
}
