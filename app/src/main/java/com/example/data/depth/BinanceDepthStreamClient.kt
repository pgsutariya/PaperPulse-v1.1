package com.example.data.depth

import com.example.data.feed.live.BackoffStrategy
import com.example.data.feed.live.LiveConnectionStatus
import com.example.data.feed.live.WebSocketEvent
import com.example.data.feed.live.reconnectingWebSocketFlow
import com.example.domain.depth.DepthCapability
import com.example.domain.depth.DepthLevel
import com.example.domain.depth.DepthSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigDecimal
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Independent concurrent Binance Level 2 market-depth WebSocket client.
 *
 * Subscribes to `wss://stream.binance.com:9443/stream?streams=<symbol>@depth20@100ms/...`
 * (rotating with `data-stream.binance.vision` to handle regional HTTP 451 blocks) without
 * modifying or sharing socket state with `BinancePriceFeed`'s `@trade` stream.
 */
@Singleton
class BinanceDepthStreamClient @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val appScope: CoroutineScope
) {
    private val _snapshots = MutableSharedFlow<DepthSnapshot>(extraBufferCapacity = 128)

    /** Live Level 2 [DepthSnapshot] stream emitted from Binance `@depth20@100ms`. */
    val snapshots: Flow<DepthSnapshot> = _snapshots.asSharedFlow()

    private val _connectionStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)

    /** Current WebSocket connection status for the concurrent depth subscription. */
    val connectionStatus: StateFlow<LiveConnectionStatus> = _connectionStatus.asStateFlow()

    private val subscribedSymbols = CopyOnWriteArraySet<String>()
    private val endpointCursor = AtomicInteger(0)
    private var streamJob: Job? = null

    /**
     * Starts or updates the Binance `@depth20@100ms` WebSocket subscription for [symbols].
     */
    fun start(symbols: Collection<String>) {
        val normalized = normalizeSupportedSpotSymbols(symbols)
        val changed = subscribedSymbols.toSet() != normalized.toSet()
        subscribedSymbols.clear()
        subscribedSymbols.addAll(normalized)

        if (streamJob?.isActive == true && !changed) return
        streamJob?.cancel()
        endpointCursor.set(0)

        streamJob = appScope.launch(Dispatchers.Default) {
            reconnectingWebSocketFlow(
                client = okHttpClient,
                backoff = BackoffStrategy(initialDelayMs = 1_000L, maxDelayMs = 30_000L),
                requestProvider = {
                    val path = buildDepthStreamPath(subscribedSymbols)
                    val idx = endpointCursor.getAndIncrement()
                    val base = DEPTH_ENDPOINTS[idx % DEPTH_ENDPOINTS.size]
                    Request.Builder().url("$base/stream?streams=$path").build()
                },
                onStatusChange = { status, _ ->
                    _connectionStatus.value = status
                }
            )
                .mapNotNull { event ->
                    if (event is WebSocketEvent.TextMessage) {
                        parseDepth20Json(event.text, System.currentTimeMillis())
                    } else {
                        null
                    }
                }
                .flowOn(Dispatchers.Default)
                .collect { snapshot ->
                    _snapshots.emit(snapshot)
                }
        }
    }

    /**
     * Stops the Binance L2 depth WebSocket cleanly.
     */
    fun stop() {
        streamJob?.cancel()
        streamJob = null
        _connectionStatus.value = LiveConnectionStatus.DISCONNECTED
    }

    companion object {
        private val jsonParser = Json { ignoreUnknownKeys = true }
        private val DEFAULT_SPOT_SYMBOLS = listOf("btcusdt", "ethusdt", "solusdt")

        internal val DEPTH_ENDPOINTS = listOf(
            "wss://stream.binance.com:9443",
            "wss://data-stream.binance.vision:9443",
            "wss://stream.binance.com:443",
            "wss://data-stream.binance.vision:443"
        )

        /**
         * Normalizes Crypto instrument symbols (e.g. `BTCUSDT`, `BTCUSDT-PERP`) into Binance spot streams.
         */
        fun normalizeSupportedSpotSymbols(symbols: Collection<String>): List<String> {
            val cleaned = symbols
                .map { it.trim().lowercase(Locale.US).removeSuffix("-perp") }
                .filter { it.endsWith("usdt") && it.all { ch -> ch.isLetterOrDigit() } }
                .distinct()
            return cleaned.ifEmpty { DEFAULT_SPOT_SYMBOLS }
        }

        /**
         * Builds the Binance combined partial-book depth path:
         * e.g. `btcusdt@depth20@100ms/ethusdt@depth20@100ms`.
         */
        fun buildDepthStreamPath(symbols: Collection<String>): String {
            val active = normalizeSupportedSpotSymbols(symbols)
            return active.joinToString("/") { "$it@depth20@100ms" }
        }

        /**
         * Parses a Binance combined-stream `@depth20@100ms` payload:
         * `{"stream":"btcusdt@depth20@100ms","data":{"lastUpdateId":123,"bids":[["91000.50","1.2"]],"asks":[["91001.00","0.8"]]}}`
         * into a [DepthSnapshot] with bids sorted descending and asks sorted ascending.
         */
        fun parseDepth20Json(
            rawJson: String,
            timestampMillis: Long = System.currentTimeMillis()
        ): DepthSnapshot? {
            return runCatching {
                val root = jsonParser.parseToJsonElement(rawJson).jsonObject
                val streamName = root["stream"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val data = (root["data"] as? JsonObject) ?: root
                val symbol = extractSymbolFromStream(streamName)
                    ?: data["s"]?.jsonPrimitive?.contentOrNull?.uppercase(Locale.US)?.takeIf { it.isNotBlank() }
                    ?: return null

                val bids = parseLevels(data["bids"] as? JsonArray)
                    .sortedByDescending { it.price }
                val asks = parseLevels(data["asks"] as? JsonArray)
                    .sortedBy { it.price }

                if (bids.isEmpty() && asks.isEmpty()) return null

                val lastUpdateId = data["lastUpdateId"]?.jsonPrimitive?.longOrNull ?: 0L
                DepthSnapshot(
                    instrumentId = symbol,
                    bids = bids,
                    asks = asks,
                    lastUpdateId = lastUpdateId,
                    timestampMillis = timestampMillis,
                    capability = DepthCapability.L2
                )
            }.getOrNull()
        }

        private fun extractSymbolFromStream(streamName: String): String? {
            if (streamName.isBlank()) return null
            val prefix = streamName.substringBefore("@").trim()
            return prefix.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
        }

        private fun parseLevels(array: JsonArray?): List<DepthLevel> {
            if (array == null) return emptyList()
            val out = ArrayList<DepthLevel>(array.size)
            for (elem in array) {
                val pair = elem as? JsonArray ?: continue
                if (pair.size < 2) continue
                val priceStr = pair[0].jsonPrimitive.contentOrNull ?: continue
                val qtyStr = pair[1].jsonPrimitive.contentOrNull ?: continue
                val price = runCatching { BigDecimal(priceStr) }.getOrNull() ?: continue
                val qty = runCatching { BigDecimal(qtyStr) }.getOrNull() ?: continue
                if (price > BigDecimal.ZERO && qty > BigDecimal.ZERO) {
                    out += DepthLevel(price = price, quantity = qty)
                }
            }
            return out
        }
    }
}
