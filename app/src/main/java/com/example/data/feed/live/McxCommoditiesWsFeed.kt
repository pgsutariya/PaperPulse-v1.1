package com.example.data.feed.live

import com.example.data.feed.PriceFeed
import com.example.domain.depth.DepthCapability
import com.example.domain.engine.RiskMath
import com.example.domain.model.FeedConnectionState
import com.example.domain.model.FeedSourceType
import com.example.domain.model.Instrument
import com.example.domain.model.MarketSegment
import com.example.domain.model.PriceTick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

data class McxStreamTelemetry(
    val activeSource: String = "Idle",
    val angelMcxLive: Boolean = false,
    val paxgBridgeConnected: Boolean = false,
    val goldParityInr10g: Double? = null,
    val lastUsdInr: Double = 84.50,
    val tickCount: Long = 0L,
    val lastUpdatedMillis: Long = 0L
)

/**
 * Multi-source WebSocket connector for [MarketSegment.MCX] commodities:
 * 1. Primary (True INR Live): Reuses the authenticated [AngelOnePriceFeed] singleton SmartStream V2
 *    binary feed (`exchangeType == 5` / MCX_FO) without creating a duplicate login session.
 * 2. Secondary (Zero-key 24/7 Global Gold WS + Parity Bridge): Connects to Binance PAXG (`paxgusdt@trade`)
 *    WebSocket plus public COMEX/NYMEX + USD/INR (`GC=F`, `SI=F`, `CL=F`, `NG=F`, `HG=F`, `INR=X`) conversion
 *    whenever Angel One MCX ticks are unavailable or outside Indian hours.
 *
 * Truthfully reports [isDelayedSource] = `false` only while live Angel One MCX ticks are flowing,
 * and `true` when operating on the global commodity parity bridge.
 */
@Singleton
class McxCommoditiesWsFeed @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val angelOnePriceFeed: AngelOnePriceFeed,
    private val appScope: CoroutineScope
) : PriceFeed {

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 192)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.SIMULATED, "MCX Multi-WS idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Disconnected")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val _telemetry = MutableStateFlow(McxStreamTelemetry())
    val telemetry: StateFlow<McxStreamTelemetry> = _telemetry.asStateFlow()

    override val depthCapability: DepthCapability = DepthCapability.L1_ONLY

    @Volatile
    private var delayedBridgeActive: Boolean = true
    override val isDelayedSource: Boolean
        get() = delayedBridgeActive

    private val universe = ConcurrentHashMap<String, Instrument>()
    private val tickCounter = AtomicLong(0L)
    private val paxgCursor = AtomicInteger(0)

    @Volatile
    private var lastAngelMcxTickMs: Long = 0L

    @Volatile
    private var usdInrRate: Double = 84.50

    @Volatile
    private var dutyFactor: Double = 1.06

    private var angelRelayJob: Job? = null
    private var paxgWsJob: Job? = null
    private var parityPollJob: Job? = null
    private var startedByUs: Boolean = false

    fun updateDutyFactor(factor: Double) {
        dutyFactor = factor.coerceIn(1.00, 1.20)
    }

    override fun setUniverse(instruments: List<Instrument>) {
        val mcxOnly = instruments.filter { it.segment == MarketSegment.MCX }
        mcxOnly.forEach { universe[it.symbol.uppercase(Locale.US)] = it }
        angelOnePriceFeed.setUniverse(mcxOnly)
    }

    override fun start() {
        if (angelRelayJob?.isActive == true || paxgWsJob?.isActive == true) return
        startedByUs = true

        // 1. Relay Angel One SmartStream V2 MCX ticks (exchangeType = 5) without opening a second login
        angelRelayJob = appScope.launch(Dispatchers.Default) {
            angelOnePriceFeed.tokenTicks.collect { raw ->
                if (raw.exchangeType != 5) return@collect
                val mapped = angelOnePriceFeed.mappedSymbolsForKey(raw.key)
                if (mapped.isEmpty()) return@collect
                var emitted = false
                for (sym in mapped) {
                    val inst = universe[sym.uppercase(Locale.US)] ?: continue
                    val rounded = RiskMath.roundToTick(raw.ltp, inst.tickSize)
                    lastAngelMcxTickMs = System.currentTimeMillis()
                    delayedBridgeActive = false
                    emitted = true
                    universe[inst.symbol] = inst.copy(ltp = rounded)
                    _ticks.emit(PriceTick(inst.symbol, rounded, raw.timestampMillis, volume = raw.volume))
                }
                if (emitted) {
                    val count = tickCounter.incrementAndGet()
                    publishStatus(
                        status = LiveConnectionStatus.CONNECTED,
                        detail = "Angel One MCX SmartStream WS Live",
                        angelLive = true,
                        paxgConnected = _telemetry.value.paxgBridgeConnected,
                        parityInr = _telemetry.value.goldParityInr10g,
                        count = count
                    )
                }
            }
        }

        // 2. Public 24/7 PAXG Gold WS bridge (serves live global gold anchor when Angel One MCX is idle)
        paxgWsJob = appScope.launch(Dispatchers.Default) {
            reconnectingWebSocketFlow(
                client = okHttpClient,
                backoff = BackoffStrategy(initialDelayMs = 2_000L, maxDelayMs = 35_000L),
                requestProvider = {
                    val base = BinancePriceFeed.STREAM_ENDPOINTS[
                        paxgCursor.getAndIncrement() % BinancePriceFeed.STREAM_ENDPOINTS.size
                    ]
                    Request.Builder().url("$base/stream?streams=paxgusdt@trade").build()
                },
                onStatusChange = { st, _ ->
                    val connected = st == LiveConnectionStatus.CONNECTED
                    val angelFresh = isAngelMcxFresh()
                    delayedBridgeActive = !angelFresh
                    publishStatus(
                        status = if (angelFresh || connected) LiveConnectionStatus.CONNECTED else st,
                        detail = when {
                            angelFresh -> "Angel One MCX SmartStream WS Live"
                            connected -> "PAXG/COMEX Parity Bridge (Delayed INR)"
                            else -> "Connecting MCX Multi-WS Bridge..."
                        },
                        angelLive = angelFresh,
                        paxgConnected = connected,
                        parityInr = _telemetry.value.goldParityInr10g,
                        count = tickCounter.get()
                    )
                }
            )
                .collect { ev ->
                    if (ev !is WebSocketEvent.TextMessage) return@collect
                    val paxgUsd = parsePaxgTradePrice(ev.text) ?: return@collect
                    val fairInr10g = computeGoldImportParityInr10g(paxgUsd, usdInrRate, dutyFactor)
                    if (!isAngelMcxFresh()) {
                        delayedBridgeActive = true
                        universe["GOLD26DECFUT"]?.let { inst ->
                            val rounded = RiskMath.roundToTick(BigDecimal.valueOf(fairInr10g), inst.tickSize)
                            universe[inst.symbol] = inst.copy(ltp = rounded)
                            _ticks.emit(PriceTick(inst.symbol, rounded, System.currentTimeMillis()))
                            val count = tickCounter.incrementAndGet()
                            publishStatus(
                                status = LiveConnectionStatus.CONNECTED,
                                detail = "PAXG/COMEX Parity Bridge (Delayed INR)",
                                angelLive = false,
                                paxgConnected = true,
                                parityInr = fairInr10g,
                                count = count
                            )
                        }
                    } else {
                        _telemetry.value = _telemetry.value.copy(
                            goldParityInr10g = fairInr10g,
                            lastUpdatedMillis = System.currentTimeMillis()
                        )
                    }
                }
        }

        // 3. Periodic COMEX / NYMEX + USDINR parity poller (Silver, Crude, NatGas, Copper)
        parityPollJob = appScope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching { refreshGlobalCommodityParity() }
                delay(PARITY_POLL_INTERVAL_MS)
            }
        }
    }

    override fun stop() {
        startedByUs = false
        angelRelayJob?.cancel()
        angelRelayJob = null
        paxgWsJob?.cancel()
        paxgWsJob = null
        parityPollJob?.cancel()
        parityPollJob = null
        delayedBridgeActive = true
        _liveStatus.value = LiveConnectionStatus.DISCONNECTED
        _statusDetail.value = "MCX Multi-WS stopped"
        _connectionState.value = FeedConnectionState.Disconnected(
            FeedSourceType.SIMULATED,
            "MCX Multi-WS stopped"
        )
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val key = symbol.uppercase(Locale.US)
        val inst = universe[key] ?: return
        val factor = BigDecimal.ONE.add(percentDelta.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        val nudged = RiskMath.roundToTick(inst.ltp.multiply(factor).max(inst.tickSize), inst.tickSize)
        universe[key] = inst.copy(ltp = nudged)
        _ticks.emit(PriceTick(inst.symbol, nudged, System.currentTimeMillis()))
    }

    private fun isAngelMcxFresh(): Boolean =
        lastAngelMcxTickMs > 0L && (System.currentTimeMillis() - lastAngelMcxTickMs) < 15_000L

    @Volatile
    private var lastTelemetryPublishMs: Long = 0L

    private fun publishStatus(
        status: LiveConnectionStatus,
        detail: String,
        angelLive: Boolean,
        paxgConnected: Boolean,
        parityInr: Double?,
        count: Long
    ) {
        val statusChanged = _liveStatus.value != status || _statusDetail.value != detail
        val now = System.currentTimeMillis()
        if (!statusChanged && now - lastTelemetryPublishMs < 2_500L) {
            return
        }
        lastTelemetryPublishMs = now
        if (_liveStatus.value != status) _liveStatus.value = status
        if (_statusDetail.value != detail) _statusDetail.value = detail
        _telemetry.value = McxStreamTelemetry(
            activeSource = detail,
            angelMcxLive = angelLive,
            paxgBridgeConnected = paxgConnected,
            goldParityInr10g = parityInr,
            lastUsdInr = usdInrRate,
            tickCount = count,
            lastUpdatedMillis = now
        )
        if (statusChanged) {
            _connectionState.value = when (status) {
                LiveConnectionStatus.CONNECTED -> FeedConnectionState.Connected(
                    if (angelLive) FeedSourceType.BROKER_ANGEL_ONE else FeedSourceType.SIMULATED,
                    detail
                )
                LiveConnectionStatus.CONNECTING, LiveConnectionStatus.RECONNECTING ->
                    FeedConnectionState.Connecting(FeedSourceType.SIMULATED)
                LiveConnectionStatus.DISCONNECTED, LiveConnectionStatus.ERROR ->
                    FeedConnectionState.Disconnected(FeedSourceType.SIMULATED, detail)
            }
        }
    }

    private suspend fun refreshGlobalCommodityParity() {
        fetchYahooPrice("INR=X")?.takeIf { it in 60.0..120.0 }?.let { usdInrRate = it }
        if (isAngelMcxFresh()) return

        for ((appSym, spec) in COMMODITY_PARITY_SPECS) {
            val inst = universe[appSym] ?: continue
            val globalPx = fetchYahooPrice(spec.yahooSymbol) ?: continue
            val converted = convertGlobalCommodityToMcxInr(spec.yahooSymbol, globalPx, usdInrRate, dutyFactor)
            if (converted <= 0.0) continue
            val rounded = RiskMath.roundToTick(BigDecimal.valueOf(converted), inst.tickSize)
            universe[appSym] = inst.copy(ltp = rounded)
            _ticks.emit(PriceTick(inst.symbol, rounded, System.currentTimeMillis()))
            tickCounter.incrementAndGet()
        }
    }

    private fun fetchYahooPrice(ticker: String): Double? {
        return runCatching {
            val enc = URLEncoder.encode(ticker, "UTF-8")
            val req = Request.Builder()
                .url("https://query1.finance.yahoo.com/v8/finance/chart/$enc?interval=1m&range=1d")
                .header("User-Agent", "PaperPulse/1.0")
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                val root = Json.parseToJsonElement(raw).jsonObject
                val result = (root["chart"] as? JsonObject)
                    ?.get("result") as? JsonArray
                    ?: return@use null
                val meta = (result.firstOrNull() as? JsonObject)
                    ?.get("meta") as? JsonObject
                    ?: return@use null
                (meta["regularMarketPrice"] as? JsonPrimitive)
                    ?.doubleOrNull
                    ?.takeIf { it > 0.0 }
            }
        }.getOrNull()
    }

    data class CommodityParitySpec(val yahooSymbol: String)

    companion object {
        private const val TROY_OZ_TO_GRAMS = 31.1035
        private const val PARITY_POLL_INTERVAL_MS = 20_000L

        internal val COMMODITY_PARITY_SPECS: Map<String, CommodityParitySpec> = mapOf(
            "GOLD26DECFUT" to CommodityParitySpec("GC=F"),
            "SILVERM26DECFUT" to CommodityParitySpec("SI=F"),
            "CRUDEOIL26NOVFUT" to CommodityParitySpec("CL=F"),
            "NATURALGAS26NOVFUT" to CommodityParitySpec("NG=F"),
            "COPPER26NOVFUT" to CommodityParitySpec("HG=F")
        )

        fun computeGoldImportParityInr10g(
            xauUsdPerOz: Double,
            usdInr: Double,
            dutyFactor: Double = 1.06
        ): Double = (xauUsdPerOz * usdInr / TROY_OZ_TO_GRAMS) * 10.0 * dutyFactor.coerceIn(1.0, 1.25)

        fun convertGlobalCommodityToMcxInr(
            yahooSymbol: String,
            globalUsdPrice: Double,
            usdInr: Double,
            dutyFactor: Double = 1.06
        ): Double {
            return when (yahooSymbol) {
                "GC=F" -> computeGoldImportParityInr10g(globalUsdPrice, usdInr, dutyFactor)
                "SI=F" -> (globalUsdPrice * usdInr / TROY_OZ_TO_GRAMS) * 1000.0 * dutyFactor.coerceIn(1.0, 1.25)
                "CL=F" -> globalUsdPrice * usdInr
                "NG=F" -> globalUsdPrice * usdInr
                "HG=F" -> globalUsdPrice * usdInr * 2.20462
                else -> 0.0
            }
        }

        fun parsePaxgTradePrice(raw: String): Double? {
            return runCatching {
                val root = Json.parseToJsonElement(raw).jsonObject
                val data = (root["data"] as? JsonObject) ?: root
                val sym = (data["s"] as? JsonPrimitive)?.contentOrNull?.uppercase(Locale.US).orEmpty()
                if (sym.isNotBlank() && sym != "PAXGUSDT") return null
                (data["p"] as? JsonPrimitive)
                    ?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }
                    ?.takeIf { it > 100.0 }
            }.getOrNull()
        }
    }
}
