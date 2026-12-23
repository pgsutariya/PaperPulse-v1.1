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
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * DhanHQ Market Feed v2 binary WebSocket adapter (NSE, BSE, MCX).
 * Connects to `wss://api-feed.dhan.co?version=2&token=...&clientId=...&authType=2`,
 * subscribes using RequestCode 15 (Ticker), and parses little-endian binary frames
 * (ResponseCode 2 = Ticker, 4 = Quote, 8 = Full). Read-only market data — never places orders.
 */
@Singleton
class DhanPriceFeed @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val credentialsStore: SecureBrokerCredentialsStore,
    private val appScope: CoroutineScope
) : PriceFeed {

    override val depthCapability: DepthCapability = DepthCapability.L1_ONLY

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 128)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.BROKER_DHAN, "DhanHQ v2 idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Enter Dhan Client ID & Access Token")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val universe = ConcurrentHashMap<String, Instrument>()
    private val securityIdToSymbol = ConcurrentHashMap<String, String>()
    private var streamJob: Job? = null

    override fun setUniverse(instruments: List<Instrument>) {
        universe.clear()
        securityIdToSymbol.clear()
        instruments.forEach { inst ->
            universe[inst.symbol] = inst
            val norm = normalizeSymbol(inst.symbol)
            SYMBOL_TO_DHAN_SEC_ID[norm]?.let { (_, secId) ->
                securityIdToSymbol[secId] = inst.symbol
            }
        }
    }

    override fun start() {
        if (streamJob?.isActive == true) return
        val creds = credentialsStore.getCurrent()
        if (!creds.hasDhanCredentials()) {
            _liveStatus.value = LiveConnectionStatus.ERROR
            _statusDetail.value = "Missing Dhan Client ID or Access Token"
            _connectionState.value = FeedConnectionState.Disconnected(
                FeedSourceType.BROKER_DHAN,
                _statusDetail.value
            )
            return
        }

        val encToken = URLEncoder.encode(creds.dhanAccessToken.trim(), "UTF-8")
        val encClient = URLEncoder.encode(creds.dhanClientId.trim(), "UTF-8")
        val url = "wss://api-feed.dhan.co?version=2&token=$encToken&clientId=$encClient&authType=2"

        streamJob = appScope.launch(Dispatchers.Default) {
            reconnectingWebSocketFlow(
                client = okHttpClient,
                requestProvider = { Request.Builder().url(url).build() },
                onStatusChange = { status, detail ->
                    _liveStatus.value = status
                    _statusDetail.value = detail
                    _connectionState.value = when (status) {
                        LiveConnectionStatus.CONNECTED -> FeedConnectionState.Connected(
                            FeedSourceType.BROKER_DHAN,
                            "DhanHQ v2 Binary WS Live"
                        )
                        LiveConnectionStatus.CONNECTING, LiveConnectionStatus.RECONNECTING ->
                            FeedConnectionState.Connecting(FeedSourceType.BROKER_DHAN)
                        LiveConnectionStatus.DISCONNECTED, LiveConnectionStatus.ERROR ->
                            FeedConnectionState.Disconnected(FeedSourceType.BROKER_DHAN, detail)
                    }
                }
            )
                .transform { event ->
                    when (event) {
                        is WebSocketEvent.Open -> {
                            event.webSocket.send(buildSubscribePayload(universe.keys))
                        }
                        is WebSocketEvent.BinaryMessage -> {
                            val parsed = parseDhanBinaryPacket(
                                bytes = event.bytes.toByteArray(),
                                secIdToSymbol = activeSecIdLookup()
                            ) ?: return@transform
                            val inst = universe[parsed.first] ?: return@transform
                            val ltp = RiskMath.roundToTick(
                                BigDecimal.valueOf(parsed.second).max(inst.tickSize),
                                inst.tickSize
                            )
                            universe[parsed.first] = inst.copy(ltp = ltp)
                            emit(PriceTick(parsed.first, ltp, System.currentTimeMillis()))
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
            FeedSourceType.BROKER_DHAN,
            "DhanHQ stopped"
        )
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val inst = universe[symbol] ?: return
        val factor = BigDecimal.ONE.add(percentDelta.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        val nudged = RiskMath.roundToTick(inst.ltp.multiply(factor).max(inst.tickSize), inst.tickSize)
        universe[symbol] = inst.copy(ltp = nudged)
        _ticks.emit(PriceTick(symbol, nudged, System.currentTimeMillis()))
    }

    private fun activeSecIdLookup(): Map<String, String> =
        if (securityIdToSymbol.isNotEmpty()) securityIdToSymbol else DEFAULT_DHAN_SEC_ID_TO_SYMBOL

    companion object {
        internal fun buildSubscribePayload(symbols: Collection<String>): String {
            val list = JSONArray()
            val selected = symbols
                .mapNotNull { sym -> SYMBOL_TO_DHAN_SEC_ID[normalizeSymbol(sym)] }
                .distinctBy { it.second }
                .ifEmpty { SYMBOL_TO_DHAN_SEC_ID.values.distinctBy { it.second } }
                .take(100)
            selected.forEach { (exchSeg, secId) ->
                list.put(JSONObject().apply {
                    put("ExchangeSegment", exchSeg)
                    put("SecurityId", secId)
                })
            }
            return JSONObject().apply {
                put("RequestCode", 15)
                put("InstrumentCount", list.length())
                put("InstrumentList", list)
            }.toString()
        }

        /**
         * Decodes DhanHQ v2 little-endian market feed response packet:
         * - byte[0]: responseCode (2 = Ticker, 4 = Quote, 8 = Full)
         * - bytes[1..2]: message length (uint16 LE)
         * - byte[3]: exchange segment
         * - bytes[4..7]: securityId (int32 LE)
         * - bytes[8..11]: LTP (float32 LE)
         */
        internal fun parseDhanBinaryPacket(
            bytes: ByteArray,
            secIdToSymbol: Map<String, String>
        ): Pair<String, Double>? {
            if (bytes.size < 12) return null
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val responseCode = buf.get().toInt() and 0xFF
            if (responseCode != 2 && responseCode != 4 && responseCode != 8) return null
            buf.short // message length
            buf.get() // exchange segment
            val secId = buf.int.toString()
            val ltp = buf.float.toDouble()
            if (!ltp.isFinite() || ltp <= 0.0) return null
            val symbol = secIdToSymbol[secId] ?: return null
            return symbol to ltp
        }

        private fun normalizeSymbol(raw: String): String =
            raw.trim().uppercase(Locale.US)
                .removePrefix("NSE:")
                .removePrefix("BSE:")
                .removePrefix("MCX:")
                .replace(" ", "")

        private val SYMBOL_TO_DHAN_SEC_ID: Map<String, Pair<String, String>> = mapOf(
            "NIFTY" to ("IDX_I" to "13"),
            "NIFTY50" to ("IDX_I" to "13"),
            "BANKNIFTY" to ("IDX_I" to "25"),
            "FINNIFTY" to ("IDX_I" to "27"),
            "MIDCPNIFTY" to ("IDX_I" to "442"),
            "SENSEX" to ("IDX_I" to "51"),
            "BANKEX" to ("IDX_I" to "69"),
            "INDIAVIX" to ("IDX_I" to "21"),
            "RELIANCE" to ("NSE_EQ" to "2885"),
            "TCS" to ("NSE_EQ" to "11536"),
            "HDFCBANK" to ("NSE_EQ" to "1333"),
            "ICICIBANK" to ("NSE_EQ" to "4963"),
            "INFY" to ("NSE_EQ" to "1594"),
            "SBIN" to ("NSE_EQ" to "3045")
        )

        private val DEFAULT_DHAN_SEC_ID_TO_SYMBOL: Map<String, String> = mapOf(
            "13" to "NIFTY",
            "25" to "BANKNIFTY",
            "27" to "FINNIFTY",
            "442" to "MIDCPNIFTY",
            "51" to "SENSEX",
            "69" to "BANKEX",
            "21" to "INDIAVIX",
            "2885" to "RELIANCE",
            "11536" to "TCS",
            "1333" to "HDFCBANK",
            "4963" to "ICICIBANK",
            "1594" to "INFY",
            "3045" to "SBIN"
        )
    }
}
