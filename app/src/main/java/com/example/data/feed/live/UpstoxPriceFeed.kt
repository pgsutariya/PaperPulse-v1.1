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
 * Upstox Market Data Feed V3 adapter for NSE / BSE / MCX.
 * Authorizes via REST, connects over WebSocket, and decodes V3 binary Protobuf FeedResponse frames
 * directly in Kotlin (zero external protoc runtime dependency). Prices only — never places orders.
 */
@Singleton
class UpstoxPriceFeed @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val credentialsStore: SecureBrokerCredentialsStore,
    private val appScope: CoroutineScope
) : PriceFeed {

    override val depthCapability: DepthCapability = DepthCapability.L1_ONLY

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 128)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.BROKER_UPSTOX, "Upstox V3 idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Enter Upstox API Key & Access Token")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val universe = ConcurrentHashMap<String, Instrument>()
    private val keyToSymbol = ConcurrentHashMap<String, String>()
    private var streamJob: Job? = null

    override fun setUniverse(instruments: List<Instrument>) {
        universe.clear()
        keyToSymbol.clear()
        instruments.forEach { inst ->
            universe[inst.symbol] = inst
            val norm = normalizeSymbol(inst.symbol)
            SYMBOL_TO_UPSTOX_KEY[norm]?.let { key ->
                keyToSymbol[key] = inst.symbol
            }
        }
    }

    override fun start() {
        if (streamJob?.isActive == true) return
        val creds = credentialsStore.getCurrent()
        if (creds.upstoxAccessToken.isBlank()) {
            _liveStatus.value = LiveConnectionStatus.ERROR
            _statusDetail.value = "Missing Upstox Access Token"
            _connectionState.value = FeedConnectionState.Disconnected(
                FeedSourceType.BROKER_UPSTOX,
                _statusDetail.value
            )
            return
        }

        streamJob = appScope.launch(Dispatchers.Default) {
            reconnectingWebSocketFlow(
                client = okHttpClient,
                requestProvider = {
                    val authorizedWsUri = authorizeUpstoxV3Feed(creds.upstoxAccessToken)
                    Request.Builder().url(authorizedWsUri).build()
                },
                onStatusChange = { status, detail ->
                    _liveStatus.value = status
                    _statusDetail.value = detail
                    _connectionState.value = when (status) {
                        LiveConnectionStatus.CONNECTED -> FeedConnectionState.Connected(
                            FeedSourceType.BROKER_UPSTOX,
                            "Upstox V3 Live Protobuf WS"
                        )
                        LiveConnectionStatus.CONNECTING, LiveConnectionStatus.RECONNECTING ->
                            FeedConnectionState.Connecting(FeedSourceType.BROKER_UPSTOX)
                        LiveConnectionStatus.DISCONNECTED, LiveConnectionStatus.ERROR ->
                            FeedConnectionState.Disconnected(FeedSourceType.BROKER_UPSTOX, detail)
                    }
                }
            )
                .transform { event ->
                    when (event) {
                        is WebSocketEvent.Open -> {
                            event.webSocket.send(buildSubscribePayload())
                        }
                        is WebSocketEvent.BinaryMessage -> {
                            val decoded = decodeUpstoxFeedResponse(
                                bytes = event.bytes.toByteArray(),
                                lookup = activeKeyLookup()
                            )
                            for ((symbol, ltpDouble, ts) in decoded) {
                                val inst = universe[symbol] ?: continue
                                val ltp = RiskMath.roundToTick(
                                    BigDecimal.valueOf(ltpDouble).max(inst.tickSize),
                                    inst.tickSize
                                )
                                universe[symbol] = inst.copy(ltp = ltp)
                                emit(PriceTick(symbol, ltp, ts))
                            }
                        }
                        is WebSocketEvent.TextMessage -> {
                            parseJsonStatusTick(event.text)?.let { emit(it) }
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
            FeedSourceType.BROKER_UPSTOX,
            "Upstox feed stopped"
        )
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val inst = universe[symbol] ?: return
        val factor = BigDecimal.ONE.add(percentDelta.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        val nudged = RiskMath.roundToTick(inst.ltp.multiply(factor).max(inst.tickSize), inst.tickSize)
        universe[symbol] = inst.copy(ltp = nudged)
        _ticks.emit(PriceTick(symbol, nudged, System.currentTimeMillis()))
    }

    private fun authorizeUpstoxV3Feed(accessToken: String): String {
        val req = Request.Builder()
            .url("https://api.upstox.com/v3/feed/market-data-feed/authorize")
            .addHeader("Accept", "application/json")
            .addHeader("Authorization", "Bearer $accessToken")
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Upstox V3 authorize failed (HTTP ${resp.code})")
            }
            val json = JSONObject(resp.body?.string().orEmpty())
            return json.getJSONObject("data").getString("authorized_redirect_uri")
        }
    }

    private fun buildSubscribePayload(): String {
        val keys = if (keyToSymbol.isNotEmpty()) {
            keyToSymbol.keys.toList()
        } else {
            DEFAULT_KEY_TO_SYMBOL.keys.toList()
        }
        return JSONObject().apply {
            put("guid", "ruvaira_upstox_v3")
            put("method", "sub")
            put("data", JSONObject().apply {
                put("mode", "ltpc")
                put("instrumentKeys", JSONArray(keys))
            })
        }.toString()
    }

    private fun activeKeyLookup(): Map<String, String> =
        if (keyToSymbol.isNotEmpty()) keyToSymbol else DEFAULT_KEY_TO_SYMBOL

    private fun parseJsonStatusTick(raw: String): PriceTick? = runCatching {
        val json = JSONObject(raw)
        val feeds = json.optJSONObject("feeds") ?: return null
        val iter = feeds.keys()
        while (iter.hasNext()) {
            val k = iter.next()
            val sym = activeKeyLookup()[k] ?: continue
            val inst = universe[sym] ?: continue
            val ltpc = feeds.optJSONObject(k)?.optJSONObject("ltpc") ?: continue
            val ltpVal = ltpc.optDouble("ltp", Double.NaN)
            if (!ltpVal.isNaN() && ltpVal > 0.0) {
                val ts = ltpc.optLong("ltt", System.currentTimeMillis())
                val ltp = RiskMath.roundToTick(BigDecimal.valueOf(ltpVal).max(inst.tickSize), inst.tickSize)
                universe[sym] = inst.copy(ltp = ltp)
                return PriceTick(sym, ltp, if (ts > 0L) ts else System.currentTimeMillis())
            }
        }
        null
    }.getOrNull()

    companion object {
        internal data class DecodedTick(val symbol: String, val ltp: Double, val timestampMs: Long)

        /**
         * Minimal, zero-dependency Protobuf wire-format decoder for Upstox `MarketDataFeedV3.proto`:
         *   FeedResponse { map<string, Feed> feeds = 2; }
         *   Feed { oneof FeedUnion { LTPC ltpc = 1; FullFeed fullFeed = 2; } }
         *   FullFeed { oneof FullFeedUnion { MarketFullFeed marketFF = 1; IndexFullFeed indexFF = 2; } }
         *   MarketFullFeed / IndexFullFeed { LTPC ltpc = 1; ... }
         *   LTPC { double ltp = 1; int64 ltt = 2; ... }
         */
        internal fun decodeUpstoxFeedResponse(
            bytes: ByteArray,
            lookup: Map<String, String>
        ): List<DecodedTick> {
            if (bytes.isEmpty()) return emptyList()
            val result = mutableListOf<DecodedTick>()
            val reader = ProtoReader(bytes, 0, bytes.size)
            while (reader.hasRemaining()) {
                val tag = reader.readVarint() ?: break
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x07).toInt()
                if (fieldNum == 2 && wireType == 2) {
                    val entry = reader.readLengthDelimited() ?: break
                    parseFeedMapEntry(entry, lookup)?.let { result += it }
                } else {
                    if (!reader.skipField(wireType)) break
                }
            }
            return result
        }

        private fun parseFeedMapEntry(entry: ProtoReader, lookup: Map<String, String>): DecodedTick? {
            var instrumentKey: String? = null
            var ltpResult: Pair<Double, Long>? = null
            while (entry.hasRemaining()) {
                val tag = entry.readVarint() ?: break
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x07).toInt()
                when {
                    fieldNum == 1 && wireType == 2 -> instrumentKey = entry.readString()
                    fieldNum == 2 && wireType == 2 -> {
                        val feedReader = entry.readLengthDelimited() ?: break
                        ltpResult = parseFeedMessage(feedReader)
                    }
                    else -> if (!entry.skipField(wireType)) break
                }
            }
            val key = instrumentKey ?: return null
            val symbol = lookup[key] ?: return null
            val (ltp, ltt) = ltpResult ?: return null
            if (ltp <= 0.0 || ltp.isNaN()) return null
            return DecodedTick(symbol, ltp, if (ltt > 0L) ltt else System.currentTimeMillis())
        }

        private fun parseFeedMessage(feed: ProtoReader): Pair<Double, Long>? {
            while (feed.hasRemaining()) {
                val tag = feed.readVarint() ?: break
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x07).toInt()
                when {
                    fieldNum == 1 && wireType == 2 -> {
                        val ltpc = feed.readLengthDelimited() ?: return null
                        return parseLtpcMessage(ltpc)
                    }
                    fieldNum == 2 && wireType == 2 -> {
                        val fullFeed = feed.readLengthDelimited() ?: return null
                        return parseFullFeedMessage(fullFeed)
                    }
                    else -> if (!feed.skipField(wireType)) break
                }
            }
            return null
        }

        private fun parseFullFeedMessage(fullFeed: ProtoReader): Pair<Double, Long>? {
            while (fullFeed.hasRemaining()) {
                val tag = fullFeed.readVarint() ?: break
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x07).toInt()
                if ((fieldNum == 1 || fieldNum == 2) && wireType == 2) {
                    val inner = fullFeed.readLengthDelimited() ?: return null
                    while (inner.hasRemaining()) {
                        val innerTag = inner.readVarint() ?: break
                        val innerField = (innerTag ushr 3).toInt()
                        val innerWire = (innerTag and 0x07).toInt()
                        if (innerField == 1 && innerWire == 2) {
                            val ltpc = inner.readLengthDelimited() ?: return null
                            return parseLtpcMessage(ltpc)
                        } else {
                            if (!inner.skipField(innerWire)) break
                        }
                    }
                } else {
                    if (!fullFeed.skipField(wireType)) break
                }
            }
            return null
        }

        private fun parseLtpcMessage(ltpc: ProtoReader): Pair<Double, Long>? {
            var ltp = Double.NaN
            var ltt = 0L
            while (ltpc.hasRemaining()) {
                val tag = ltpc.readVarint() ?: break
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x07).toInt()
                when {
                    fieldNum == 1 && wireType == 1 -> ltp = ltpc.readFixed64Double() ?: Double.NaN
                    fieldNum == 2 && wireType == 0 -> ltt = ltpc.readVarint() ?: 0L
                    else -> if (!ltpc.skipField(wireType)) break
                }
            }
            return if (!ltp.isNaN() && ltp > 0.0) ltp to ltt else null
        }

        private class ProtoReader(
            private val data: ByteArray,
            private var pos: Int,
            private val end: Int
        ) {
            fun hasRemaining(): Boolean = pos < end

            fun readVarint(): Long? {
                var shift = 0
                var result = 0L
                while (pos < end && shift < 64) {
                    val b = data[pos++].toInt() and 0xFF
                    result = result or ((b and 0x7F).toLong() shl shift)
                    if ((b and 0x80) == 0) return result
                    shift += 7
                }
                return null
            }

            fun readFixed64Double(): Double? {
                if (pos + 8 > end) return null
                val d = ByteBuffer.wrap(data, pos, 8).order(ByteOrder.LITTLE_ENDIAN).double
                pos += 8
                return d
            }

            fun readLengthDelimited(): ProtoReader? {
                val len = readVarint()?.toInt() ?: return null
                if (len < 0 || pos + len > end) return null
                val slice = ProtoReader(data, pos, pos + len)
                pos += len
                return slice
            }

            fun readString(): String? {
                val len = readVarint()?.toInt() ?: return null
                if (len < 0 || pos + len > end) return null
                val s = String(data, pos, len, Charsets.UTF_8)
                pos += len
                return s
            }

            fun skipField(wireType: Int): Boolean = when (wireType) {
                0 -> readVarint() != null
                1 -> {
                    if (pos + 8 > end) false else {
                        pos += 8; true
                    }
                }
                2 -> {
                    val len = readVarint()?.toInt() ?: return false
                    if (len < 0 || pos + len > end) false else {
                        pos += len; true
                    }
                }
                5 -> {
                    if (pos + 4 > end) false else {
                        pos += 4; true
                    }
                }
                else -> false
            }
        }

        private fun normalizeSymbol(raw: String): String =
            raw.trim().uppercase(Locale.US)
                .removePrefix("NSE:")
                .removePrefix("BSE:")
                .replace(" ", "")

        private val DEFAULT_KEY_TO_SYMBOL: Map<String, String> = mapOf(
            "NSE_INDEX|Nifty 50" to "NIFTY",
            "NSE_INDEX|Nifty Bank" to "BANKNIFTY",
            "NSE_INDEX|Nifty Fin Service" to "FINNIFTY",
            "BSE_INDEX|SENSEX" to "SENSEX",
            "NSE_INDEX|India VIX" to "INDIAVIX",
            "NSE_EQ|INE002A01018" to "RELIANCE",
            "NSE_EQ|INE467B01029" to "TCS",
            "NSE_EQ|INE040A01034" to "HDFCBANK",
            "NSE_EQ|INE090A01021" to "ICICIBANK",
            "NSE_EQ|INE009A01021" to "INFY",
            "NSE_EQ|INE062A01020" to "SBIN",
            "NSE_EQ|INE154A01025" to "ITC",
            "NSE_EQ|INE237A01028" to "KOTAKBANK",
            "NSE_EQ|INE018A01030" to "LT",
            "NSE_EQ|INE238A01034" to "AXISBANK",
            "NSE_EQ|INE397D01024" to "BHARTIARTL",
            "NSE_EQ|INE075A01022" to "WIPRO",
            "NSE_EQ|INE585B01010" to "MARUTI",
            "NSE_EQ|INE044A01036" to "SUNPHARMA"
        )

        private val SYMBOL_TO_UPSTOX_KEY: Map<String, String> = buildMap {
            DEFAULT_KEY_TO_SYMBOL.forEach { (key, sym) -> put(sym, key) }
            put("NIFTY50", "NSE_INDEX|Nifty 50")
            put("NIFTYBANK", "NSE_INDEX|Nifty Bank")
        }
    }
}
