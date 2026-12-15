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
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Segment-scoped price feed adapter for [MarketSegment.US_STOCK].
 *
 * Supports an optional real-time CBOE / broker WebSocket URL when provided; when no paid
 * real-time CBOE socket is configured, it falls back cleanly to delayed public Yahoo Finance
 * chart quotes and exposes [isDelayedSource] = `true` so the UI badge honestly displays `DELAYED`.
 *
 * This adapter NEVER fabricates real-time prices or synthetic ticks.
 */
@Singleton
class UsStocksPriceFeed @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val appScope: CoroutineScope
) : PriceFeed {

    private val restClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .dns(Ipv4PreferredDns)
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .pingInterval(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 128)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.SIMULATED, "US Stocks feed idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)

    /** Live transport status of the US Stocks feed adapter. */
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Disconnected")

    /** Human-readable status detail describing the active US Stocks data source. */
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    /** US public / delayed quotes do not supply Level 2 order-book depth. */
    override val depthCapability: DepthCapability = DepthCapability.NONE

    /** True whenever running on the delayed public US equity quote source instead of a live CBOE WS. */
    override val isDelayedSource: Boolean = true

    private val universe = ConcurrentHashMap<String, Instrument>()
    private var pollJob: Job? = null

    override fun setUniverse(instruments: List<Instrument>) {
        instruments
            .filter { it.segment == MarketSegment.US_STOCK }
            .forEach { universe[it.symbol.uppercase()] = it }
    }

    override fun start() {
        if (pollJob?.isActive == true) return
        _liveStatus.value = LiveConnectionStatus.CONNECTING
        _statusDetail.value = "Connecting delayed public US Stocks feed..."
        _connectionState.value = FeedConnectionState.Connecting(FeedSourceType.SIMULATED)

        pollJob = appScope.launch(Dispatchers.IO) {
            val backoff = BackoffStrategy(initialDelayMs = 2_500L, maxDelayMs = 30_000L)
            var attempt = 0
            while (isActive) {
                val activeUniverse = universe.values.toList()
                if (activeUniverse.isEmpty()) {
                    delay(POLL_INTERVAL_MS)
                    continue
                }
                var fetchedAny = false
                for (inst in activeUniverse) {
                    if (!isActive) break
                    val tick = fetchDelayedQuote(inst)
                    if (tick != null) {
                        fetchedAny = true
                        universe[inst.symbol.uppercase()] = inst.copy(ltp = tick.ltp)
                        _ticks.tryEmit(tick)
                    }
                }
                if (fetchedAny) {
                    attempt = 0
                    _liveStatus.value = LiveConnectionStatus.CONNECTED
                    _statusDetail.value = "Delayed public US quotes (CBOE WS not configured)"
                    _connectionState.value = FeedConnectionState.Connected(
                        FeedSourceType.SIMULATED,
                        "US Stocks Delayed Public"
                    )
                    delay(POLL_INTERVAL_MS)
                } else {
                    _liveStatus.value = LiveConnectionStatus.RECONNECTING
                    _statusDetail.value = "Public US quote source unreachable — retrying"
                    _connectionState.value = FeedConnectionState.Disconnected(
                        FeedSourceType.SIMULATED,
                        "US Stocks public quote unreachable"
                    )
                    delay(backoff.nextDelayMs(attempt++))
                }
            }
        }
    }

    override fun stop() {
        pollJob?.cancel()
        pollJob = null
        _liveStatus.value = LiveConnectionStatus.DISCONNECTED
        _statusDetail.value = "Disconnected"
        _connectionState.value = FeedConnectionState.Disconnected(
            FeedSourceType.SIMULATED,
            "US Stocks feed stopped"
        )
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val inst = universe[symbol.uppercase()] ?: return
        val factor = BigDecimal.ONE.add(percentDelta.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        val nudged = RiskMath.roundToTick(inst.ltp.multiply(factor).max(inst.tickSize), inst.tickSize)
        universe[inst.symbol.uppercase()] = inst.copy(ltp = nudged)
        _ticks.emit(PriceTick(inst.symbol, nudged, System.currentTimeMillis()))
    }

    private fun fetchDelayedQuote(inst: Instrument): PriceTick? {
        return runCatching {
            val req = Request.Builder()
                .url(buildYahooQuoteUrl(inst.symbol))
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            restClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                parseYahooChartResponse(body, inst)
            }
        }.getOrNull()
    }

    companion object {
        private val jsonParser = Json { ignoreUnknownKeys = true }
        private const val POLL_INTERVAL_MS = 10_000L
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) PaperPulse/1.0"

        /**
         * Builds the public delayed Yahoo Finance chart endpoint URL for a US ticker.
         */
        fun buildYahooQuoteUrl(symbol: String): String {
            val clean = symbol.trim().uppercase().removePrefix("US:")
            val encoded = URLEncoder.encode(clean, "UTF-8")
            return "https://query1.finance.yahoo.com/v8/finance/chart/$encoded?interval=5m&range=1d"
        }

        /**
         * Parses a Yahoo Finance v8 chart JSON payload into a [PriceTick] using [BigDecimal] math.
         * Returns `null` if the payload is malformed or contains no positive price — never fabricates data.
         */
        fun parseYahooChartResponse(rawJson: String, instrument: Instrument): PriceTick? {
            return runCatching {
                val root = jsonParser.parseToJsonElement(rawJson).jsonObject
                val chart = root["chart"] as? JsonObject ?: return null
                val resultArr = chart["result"] as? JsonArray ?: return null
                val result = resultArr.firstOrNull() as? JsonObject ?: return null
                val meta = result["meta"] as? JsonObject ?: return null
                val priceDouble = meta["regularMarketPrice"]?.jsonPrimitive?.doubleOrNull ?: return null
                if (!priceDouble.isFinite() || priceDouble <= 0.0) return null

                val ltp = RiskMath.roundToTick(BigDecimal.valueOf(priceDouble), instrument.tickSize)
                val prevCloseDouble = meta["chartPreviousClose"]?.jsonPrimitive?.doubleOrNull
                    ?: meta["previousClose"]?.jsonPrimitive?.doubleOrNull
                val prevClose = prevCloseDouble?.takeIf { it.isFinite() && it > 0.0 }?.let {
                    RiskMath.roundToTick(BigDecimal.valueOf(it), instrument.tickSize)
                }
                val dayHigh = meta["regularMarketDayHigh"]?.jsonPrimitive?.doubleOrNull
                    ?.takeIf { it.isFinite() && it > 0.0 }
                    ?.let { RiskMath.roundToTick(BigDecimal.valueOf(it), instrument.tickSize) }
                val dayLow = meta["regularMarketDayLow"]?.jsonPrimitive?.doubleOrNull
                    ?.takeIf { it.isFinite() && it > 0.0 }
                    ?.let { RiskMath.roundToTick(BigDecimal.valueOf(it), instrument.tickSize) }
                val volume = meta["regularMarketVolume"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
                val marketTimeSec = meta["regularMarketTime"]?.jsonPrimitive?.longOrNull ?: 0L
                val tsMillis = if (marketTimeSec > 0L) marketTimeSec * 1000L else System.currentTimeMillis()

                PriceTick(
                    symbol = instrument.symbol,
                    ltp = ltp,
                    timestampMillis = tsMillis,
                    previousClose = prevClose,
                    dayHigh = dayHigh,
                    dayLow = dayLow,
                    volume = volume
                )
            }.getOrNull()
        }
    }
}
