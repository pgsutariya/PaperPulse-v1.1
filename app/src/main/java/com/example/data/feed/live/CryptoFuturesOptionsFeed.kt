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
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

data class CryptoDerivativesSnapshot(
    val symbol: String,
    val exchange: String,
    val markPrice: Double? = null,
    val indexPrice: Double? = null,
    val fundingRatePct: Double? = null,
    val openInterest: Double? = null,
    val impliedVolPct: Double? = null,
    val lastPrice: Double? = null,
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    val basisBps: Double?
        get() {
            val mark = markPrice ?: return null
            val idx = indexPrice ?: return null
            if (idx <= 0.0) return null
            return ((mark - idx) / idx) * 10_000.0
        }
}

/**
 * Unified Multi-Exchange Crypto F&O WebSocket connector (zero API keys required):
 * 1. Binance Spot WS (data-stream.binance.vision / stream.binance.com) for BTC/ETH/SOL spot
 * 2. Binance USD-M Futures WS (fstream.binance.com) @aggTrade + @markPrice@1s for Perps + Funding
 * 3. Bybit V5 Linear Public WS (stream.bybit.com/v5/public/linear) for cross-venue Perp failover & OI
 * 4. Deribit Public WS API v2 (deribit.com/ws/api/v2) for Perpetuals + Options IV / mark price
 */
@Singleton
class CryptoFuturesOptionsFeed @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val appScope: CoroutineScope
) : PriceFeed {

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 256)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.SIMULATED, "Crypto F&O feed idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Disconnected")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val _derivatives = MutableStateFlow<Map<String, CryptoDerivativesSnapshot>>(emptyMap())
    val derivatives: StateFlow<Map<String, CryptoDerivativesSnapshot>> = _derivatives.asStateFlow()

    override val depthCapability: DepthCapability = DepthCapability.L2

    private val universe = ConcurrentHashMap<String, Instrument>()
    private val derivativesMap = ConcurrentHashMap<String, CryptoDerivativesSnapshot>()
    private val lastExchangeTickMs = ConcurrentHashMap<String, Long>()
    private val spotCursor = AtomicInteger(0)
    private val futuresCursor = AtomicInteger(0)
    private val venueStatuses = ConcurrentHashMap<String, LiveConnectionStatus>()

    private var spotJob: Job? = null
    private var binanceFuturesJob: Job? = null
    private var bybitJob: Job? = null
    private var deribitJob: Job? = null

    override fun setUniverse(instruments: List<Instrument>) {
        instruments.forEach { universe[it.symbol] = it }
    }

    override fun start() {
        if (spotJob?.isActive == true || binanceFuturesJob?.isActive == true) return
        spotCursor.set(0)
        futuresCursor.set(0)
        venueStatuses.clear()

        spotJob = launchBinanceSpotStream()
        binanceFuturesJob = launchBinanceFuturesStream()
        bybitJob = launchBybitLinearStream()
        deribitJob = launchDeribitOptionsStream()
    }

    override fun stop() {
        spotJob?.cancel()
        spotJob = null
        binanceFuturesJob?.cancel()
        binanceFuturesJob = null
        bybitJob?.cancel()
        bybitJob = null
        deribitJob?.cancel()
        deribitJob = null
        venueStatuses.clear()
        _liveStatus.value = LiveConnectionStatus.DISCONNECTED
        _statusDetail.value = "Crypto F&O feed stopped"
        _connectionState.value = FeedConnectionState.Disconnected(
            FeedSourceType.SIMULATED,
            "Crypto F&O feed stopped"
        )
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val inst = universe[symbol] ?: return
        val factor = BigDecimal.ONE.add(percentDelta.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        val nudged = RiskMath.roundToTick(inst.ltp.multiply(factor).max(inst.tickSize), inst.tickSize)
        universe[symbol] = inst.copy(ltp = nudged)
        _ticks.emit(PriceTick(symbol, nudged, System.currentTimeMillis()))
    }

    private fun updateVenueStatus(venue: String, status: LiveConnectionStatus) {
        venueStatuses[venue] = status
        val connected = venueStatuses.entries.filter { it.value == LiveConnectionStatus.CONNECTED }.map { it.key }.sorted()
        val anyConnecting = venueStatuses.values.any {
            it == LiveConnectionStatus.CONNECTING || it == LiveConnectionStatus.RECONNECTING
        }
        val overall = when {
            connected.isNotEmpty() -> LiveConnectionStatus.CONNECTED
            anyConnecting -> LiveConnectionStatus.CONNECTING
            else -> LiveConnectionStatus.ERROR
        }
        val detail = if (connected.isNotEmpty()) {
            "Multi-Venue Live: ${connected.joinToString(" + ")}"
        } else if (anyConnecting) {
            "Connecting Binance F&O / Bybit / Deribit..."
        } else {
            "Crypto F&O WebSockets reconnecting"
        }
        _liveStatus.value = overall
        _statusDetail.value = detail
        _connectionState.value = when (overall) {
            LiveConnectionStatus.CONNECTED -> FeedConnectionState.Connected(FeedSourceType.SIMULATED, detail)
            LiveConnectionStatus.CONNECTING, LiveConnectionStatus.RECONNECTING ->
                FeedConnectionState.Connecting(FeedSourceType.SIMULATED)
            LiveConnectionStatus.DISCONNECTED, LiveConnectionStatus.ERROR ->
                FeedConnectionState.Disconnected(FeedSourceType.SIMULATED, detail)
        }
    }

    private fun launchBinanceSpotStream(): Job = appScope.launch(Dispatchers.Default) {
        reconnectingWebSocketFlow(
            client = okHttpClient,
            backoff = BackoffStrategy(initialDelayMs = 1_000L, maxDelayMs = 30_000L),
            requestProvider = {
                val streams = BinancePriceFeed.buildStreamPath(universe.keys)
                val base = BinancePriceFeed.STREAM_ENDPOINTS[spotCursor.getAndIncrement() % BinancePriceFeed.STREAM_ENDPOINTS.size]
                Request.Builder().url("$base/stream?streams=$streams").build()
            },
            onStatusChange = { st, _ -> updateVenueStatus("Binance Spot", st) }
        )
            .mapNotNull { ev ->
                if (ev is WebSocketEvent.TextMessage) BinancePriceFeed.parseBinanceTradeJson(ev.text, universe)
                else null
            }
            .conflate()
            .throttlePerInstrument(400L)
            .flowOn(Dispatchers.Default)
            .collect { tick -> emitTick(tick, sourceKey = "SPOT:${tick.symbol}") }
    }

    private fun launchBinanceFuturesStream(): Job = appScope.launch(Dispatchers.Default) {
        reconnectingWebSocketFlow(
            client = okHttpClient,
            backoff = BackoffStrategy(initialDelayMs = 1_500L, maxDelayMs = 30_000L),
            requestProvider = {
                val base = BinancePriceFeed.FUTURES_STREAM_ENDPOINTS[
                    futuresCursor.getAndIncrement() % BinancePriceFeed.FUTURES_STREAM_ENDPOINTS.size
                ]
                val streams = buildBinanceFuturesStreams()
                Request.Builder().url("$base/stream?streams=$streams").build()
            },
            onStatusChange = { st, _ -> updateVenueStatus("Binance USD-M", st) }
        )
            .mapNotNull { ev ->
                if (ev is WebSocketEvent.TextMessage) {
                    parseBinanceFuturesMarkPrice(ev.text)?.let { snap -> mergeDerivative(snap) }
                    BinancePriceFeed.parseBinanceFuturesAggTradeJson(ev.text, universe)
                } else {
                    null
                }
            }
            .conflate()
            .throttlePerInstrument(350L)
            .flowOn(Dispatchers.Default)
            .collect { tick -> emitTick(tick, sourceKey = "BINANCE_PERP:${tick.symbol}") }
    }

    private fun launchBybitLinearStream(): Job = appScope.launch(Dispatchers.Default) {
        reconnectingWebSocketFlow(
            client = okHttpClient,
            backoff = BackoffStrategy(initialDelayMs = 2_000L, maxDelayMs = 40_000L),
            appPingIntervalMs = 20_000L,
            appPingPayload = """{"op":"ping"}""",
            requestProvider = {
                Request.Builder().url(BYBIT_LINEAR_WS_URL).build()
            },
            onStatusChange = { st, _ -> updateVenueStatus("Bybit V5", st) }
        )
            .collect { ev ->
                when (ev) {
                    is WebSocketEvent.Open -> ev.webSocket.send(buildBybitSubscribePayload())
                    is WebSocketEvent.TextMessage -> {
                        val parsed = parseBybitTickerJson(ev.text) ?: return@collect
                        mergeDerivative(parsed.snapshot)
                        // Emit Bybit price tick when Binance USD-M hasn't updated this perp in 4s (failover)
                        val binanceFresh = (System.currentTimeMillis() - (lastExchangeTickMs["BINANCE_PERP:${parsed.symbol}"] ?: 0L)) < 4_000L
                        if (!binanceFresh) {
                            val inst = universe[parsed.symbol] ?: return@collect
                            val px = parsed.lastPrice ?: return@collect
                            val rounded = RiskMath.roundToTick(BigDecimal.valueOf(px), inst.tickSize)
                            emitTick(
                                PriceTick(inst.symbol, rounded, System.currentTimeMillis()),
                                sourceKey = "BYBIT_PERP:${inst.symbol}"
                            )
                        }
                    }
                    else -> Unit
                }
            }
    }

    private fun launchDeribitOptionsStream(): Job = appScope.launch(Dispatchers.Default) {
        reconnectingWebSocketFlow(
            client = okHttpClient,
            backoff = BackoffStrategy(initialDelayMs = 2_500L, maxDelayMs = 45_000L),
            appPingIntervalMs = 25_000L,
            appPingPayload = """{"jsonrpc":"2.0","id":99,"method":"public/test","params":{}}""",
            requestProvider = {
                Request.Builder().url(DERIBIT_WS_URL).build()
            },
            onStatusChange = { st, _ -> updateVenueStatus("Deribit Opts", st) }
        )
            .collect { ev ->
                when (ev) {
                    is WebSocketEvent.Open -> ev.webSocket.send(buildDeribitSubscribePayload(universe.keys))
                    is WebSocketEvent.TextMessage -> {
                        val parsed = parseDeribitTickerJson(ev.text, universe) ?: return@collect
                        mergeDerivative(parsed.snapshot)
                        val inst = universe[parsed.symbol] ?: return@collect
                        val px = parsed.tickPrice ?: return@collect
                        val isOption = parsed.symbol.contains("-95000") || inst.optionType != null
                        val binanceFresh = (System.currentTimeMillis() - (lastExchangeTickMs["BINANCE_PERP:${parsed.symbol}"] ?: 0L)) < 4_000L
                        if (isOption || !binanceFresh) {
                            val rounded = RiskMath.roundToTick(BigDecimal.valueOf(px).max(inst.tickSize), inst.tickSize)
                            emitTick(
                                PriceTick(inst.symbol, rounded, System.currentTimeMillis()),
                                sourceKey = "DERIBIT:${inst.symbol}"
                            )
                        }
                    }
                    else -> Unit
                }
            }
    }

    private suspend fun emitTick(tick: PriceTick, sourceKey: String) {
        lastExchangeTickMs[sourceKey] = System.currentTimeMillis()
        universe[tick.symbol]?.let { inst ->
            universe[tick.symbol] = inst.copy(ltp = tick.ltp)
        }
        _ticks.emit(tick)
    }

    private fun mergeDerivative(incoming: CryptoDerivativesSnapshot) {
        val prev = derivativesMap[incoming.symbol]
        val merged = if (prev == null) incoming else prev.copy(
            exchange = incoming.exchange,
            markPrice = incoming.markPrice ?: prev.markPrice,
            indexPrice = incoming.indexPrice ?: prev.indexPrice,
            fundingRatePct = incoming.fundingRatePct ?: prev.fundingRatePct,
            openInterest = incoming.openInterest ?: prev.openInterest,
            impliedVolPct = incoming.impliedVolPct ?: prev.impliedVolPct,
            lastPrice = incoming.lastPrice ?: prev.lastPrice,
            updatedAtMillis = incoming.updatedAtMillis
        )
        derivativesMap[incoming.symbol] = merged
        _derivatives.value = derivativesMap.toMap()
    }

    data class ParsedVenueTicker(
        val symbol: String,
        val lastPrice: Double?,
        val tickPrice: Double?,
        val snapshot: CryptoDerivativesSnapshot
    )

    companion object {
        internal const val BYBIT_LINEAR_WS_URL = "wss://stream.bybit.com/v5/public/linear"
        internal const val DERIBIT_WS_URL = "wss://www.deribit.com/ws/api/v2"
        private val BINANCE_PERP_SYMBOLS = listOf("btcusdt", "ethusdt", "solusdt")

        internal fun buildBinanceFuturesStreams(): String {
            return BINANCE_PERP_SYMBOLS.flatMap { sym ->
                listOf("$sym@aggTrade", "$sym@markPrice@1s")
            }.joinToString("/")
        }

        internal fun buildBybitSubscribePayload(): String {
            return buildJsonObject {
                put("op", "subscribe")
                put("args", buildJsonArray {
                    add(JsonPrimitive("tickers.BTCUSDT"))
                    add(JsonPrimitive("tickers.ETHUSDT"))
                    add(JsonPrimitive("tickers.SOLUSDT"))
                })
            }.toString()
        }

        internal fun buildDeribitSubscribePayload(universeSymbols: Collection<String>): String {
            val channels = mutableListOf("ticker.BTC-PERPETUAL.100ms", "ticker.ETH-PERPETUAL.100ms")
            universeSymbols
                .filter { it.startsWith("BTC-") && (it.endsWith("C") || it.endsWith("P")) }
                .take(4)
                .forEach { appSym ->
                    // Convert BTC-26NOV-95000C -> BTC-26NOV26-95000-C style when applicable
                    val parts = appSym.split("-")
                    if (parts.size == 3 && parts[2].length > 1) {
                        val strike = parts[2].dropLast(1)
                        val side = parts[2].last()
                        channels.add("ticker.BTC-${parts[1]}26-$strike-$side.100ms")
                    }
                }
            return buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", 42)
                put("method", "public/subscribe")
                put("params", buildJsonObject {
                    put("channels", buildJsonArray {
                        channels.distinct().forEach { add(JsonPrimitive(it)) }
                    })
                })
            }.toString()
        }

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull

        private fun JsonObject.dbl(key: String): Double? =
            (this[key] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

        private fun JsonObject.lng(key: String): Long? =
            (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }

        /**
         * Parses Binance USD-M `@markPrice@1s` payload:
         * {"stream":"btcusdt@markPrice@1s","data":{"e":"markPriceUpdate","s":"BTCUSDT","p":"91500.1","i":"91460.0","r":"0.00010"}}
         */
        fun parseBinanceFuturesMarkPrice(raw: String): CryptoDerivativesSnapshot? {
            return runCatching {
                val root = Json.parseToJsonElement(raw).jsonObject
                val data = (root["data"] as? JsonObject) ?: root
                if (data.str("e") != "markPriceUpdate") return null
                val base = data.str("s")?.uppercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
                val mark = data.dbl("p")?.takeIf { it > 0.0 }
                val idx = data.dbl("i")?.takeIf { it > 0.0 }
                val funding = data.dbl("r")?.times(100.0)
                val ts = data.lng("E")?.takeIf { it > 0L } ?: System.currentTimeMillis()
                CryptoDerivativesSnapshot(
                    symbol = "$base-PERP",
                    exchange = "Binance USD-M",
                    markPrice = mark,
                    indexPrice = idx,
                    fundingRatePct = funding,
                    updatedAtMillis = ts
                )
            }.getOrNull()
        }

        /**
         * Parses Bybit V5 Linear `tickers.<SYMBOL>` payload.
         */
        fun parseBybitTickerJson(raw: String): ParsedVenueTicker? {
            return runCatching {
                val root = Json.parseToJsonElement(raw).jsonObject
                val topic = root.str("topic").orEmpty()
                if (!topic.startsWith("tickers.")) return null
                val data = root["data"] as? JsonObject ?: return null
                val rawSym = data.str("symbol")?.uppercase(Locale.US)?.takeIf { it.isNotBlank() }
                    ?: topic.removePrefix("tickers.").uppercase(Locale.US)
                val appSym = "$rawSym-PERP"
                val lastPx = data.dbl("lastPrice")?.takeIf { it > 0.0 }
                val markPx = data.dbl("markPrice")?.takeIf { it > 0.0 }
                val idxPx = data.dbl("indexPrice")?.takeIf { it > 0.0 }
                val funding = data.dbl("fundingRate")?.times(100.0)
                val oi = data.dbl("openInterest")?.takeIf { it >= 0.0 }
                val ts = root.lng("ts")?.takeIf { it > 0L } ?: System.currentTimeMillis()
                ParsedVenueTicker(
                    symbol = appSym,
                    lastPrice = lastPx,
                    tickPrice = lastPx ?: markPx,
                    snapshot = CryptoDerivativesSnapshot(
                        symbol = appSym,
                        exchange = "Bybit V5",
                        markPrice = markPx,
                        indexPrice = idxPx,
                        fundingRatePct = funding,
                        openInterest = oi,
                        lastPrice = lastPx,
                        updatedAtMillis = ts
                    )
                )
            }.getOrNull()
        }

        /**
         * Parses Deribit JSON-RPC v2 `subscription` ticker notification for perpetuals and options.
         */
        fun parseDeribitTickerJson(
            raw: String,
            universe: Map<String, Instrument>
        ): ParsedVenueTicker? {
            return runCatching {
                val root = Json.parseToJsonElement(raw).jsonObject
                if (root.str("method") != "subscription") return null
                val params = root["params"] as? JsonObject ?: return null
                val data = params["data"] as? JsonObject ?: return null
                val instName = data.str("instrument_name")?.uppercase(Locale.US)?.takeIf { it.isNotBlank() }
                    ?: return null
                val mappedSym = when {
                    instName == "BTC-PERPETUAL" -> "BTCUSDT-PERP"
                    instName == "ETH-PERPETUAL" -> "ETHUSDT-PERP"
                    universe.containsKey(instName) -> instName
                    else -> {
                        // Match BTC-26NOV26-95000-C -> BTC-26NOV-95000C
                        val parts = instName.split("-")
                        if (parts.size == 4) {
                            val compactExpiry = parts[1].replace(Regex("\\d{2}$"), "")
                            "${parts[0]}-$compactExpiry-${parts[2]}${parts[3]}"
                        } else instName
                    }
                }
                val indexPx = data.dbl("index_price")?.takeIf { it > 0.0 }
                val markPxRaw = data.dbl("mark_price")?.takeIf { it > 0.0 }
                val lastPxRaw = data.dbl("last_price")?.takeIf { it > 0.0 }
                val isOption = instName.count { it == '-' } >= 3
                // Deribit option mark/last prices are quoted in BTC/ETH; convert to USD via index_price
                val markUsd = if (isOption && markPxRaw != null && indexPx != null && markPxRaw < 5.0) {
                    markPxRaw * indexPx
                } else markPxRaw
                val lastUsd = if (isOption && lastPxRaw != null && indexPx != null && lastPxRaw < 5.0) {
                    lastPxRaw * indexPx
                } else lastPxRaw
                val iv = data.dbl("mark_iv")?.takeIf { it > 0.0 }
                val funding = data.dbl("current_funding")?.times(100.0)
                val oi = data.dbl("open_interest")?.takeIf { it >= 0.0 }
                val ts = data.lng("timestamp")?.takeIf { it > 0L } ?: System.currentTimeMillis()
                ParsedVenueTicker(
                    symbol = mappedSym,
                    lastPrice = lastUsd,
                    tickPrice = lastUsd ?: markUsd,
                    snapshot = CryptoDerivativesSnapshot(
                        symbol = mappedSym,
                        exchange = "Deribit",
                        markPrice = markUsd,
                        indexPrice = indexPx,
                        fundingRatePct = funding,
                        openInterest = oi,
                        impliedVolPct = iv,
                        lastPrice = lastUsd,
                        updatedAtMillis = ts
                    )
                )
            }.getOrNull()
        }
    }
}
