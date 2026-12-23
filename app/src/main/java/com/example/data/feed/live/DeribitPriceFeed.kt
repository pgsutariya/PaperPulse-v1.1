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
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Standalone Deribit JSON-RPC 2.0 WebSocket adapter for Crypto Perpetuals & Options (Mark IV, OI, Greeks).
 * Works with zero API key for public channels (`ticker.{instrument}.100ms`).
 * Read-only market data — never places real orders.
 */
@Singleton
class DeribitPriceFeed @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val appScope: CoroutineScope
) : PriceFeed {

    override val depthCapability: DepthCapability = DepthCapability.L2

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 128)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.BROKER_DERIBIT, "Deribit WS idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Public Deribit Options & Perps WS (no key needed)")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val _derivatives = MutableStateFlow<Map<String, CryptoDerivativesSnapshot>>(emptyMap())
    val derivatives: StateFlow<Map<String, CryptoDerivativesSnapshot>> = _derivatives.asStateFlow()

    private val universe = ConcurrentHashMap<String, Instrument>()
    private val derivativesMap = ConcurrentHashMap<String, CryptoDerivativesSnapshot>()
    private var streamJob: Job? = null

    override fun setUniverse(instruments: List<Instrument>) {
        instruments.forEach { universe[it.symbol] = it }
    }

    override fun start() {
        if (streamJob?.isActive == true) return
        streamJob = appScope.launch(Dispatchers.Default) {
            reconnectingWebSocketFlow(
                client = okHttpClient,
                backoff = BackoffStrategy(initialDelayMs = 1_500L, maxDelayMs = 35_000L),
                appPingIntervalMs = 25_000L,
                appPingPayload = """{"jsonrpc":"2.0","id":99,"method":"public/test","params":{}}""",
                requestProvider = { Request.Builder().url(CryptoFuturesOptionsFeed.DERIBIT_WS_URL).build() },
                onStatusChange = { status, detail ->
                    _liveStatus.value = status
                    _statusDetail.value = detail
                    _connectionState.value = when (status) {
                        LiveConnectionStatus.CONNECTED -> FeedConnectionState.Connected(
                            FeedSourceType.BROKER_DERIBIT,
                            "Deribit JSON-RPC v2 Live"
                        )
                        LiveConnectionStatus.CONNECTING, LiveConnectionStatus.RECONNECTING ->
                            FeedConnectionState.Connecting(FeedSourceType.BROKER_DERIBIT)
                        LiveConnectionStatus.DISCONNECTED, LiveConnectionStatus.ERROR ->
                            FeedConnectionState.Disconnected(FeedSourceType.BROKER_DERIBIT, detail)
                    }
                }
            )
                .transform { event ->
                    when (event) {
                        is WebSocketEvent.Open -> {
                            event.webSocket.send(CryptoFuturesOptionsFeed.buildDeribitSubscribePayload(universe.keys))
                        }
                        is WebSocketEvent.TextMessage -> {
                            val parsed = CryptoFuturesOptionsFeed.parseDeribitTickerJson(event.text, universe)
                                ?: return@transform
                            derivativesMap[parsed.symbol] = parsed.snapshot
                            _derivatives.value = derivativesMap.toMap()
                            val px = parsed.tickPrice ?: return@transform
                            val inst = universe[parsed.symbol]
                                ?: universe[parsed.symbol.removeSuffix("-PERP")]
                                ?: return@transform
                            val ltp = RiskMath.roundToTick(
                                BigDecimal.valueOf(px).max(inst.tickSize),
                                inst.tickSize
                            )
                            universe[inst.symbol] = inst.copy(ltp = ltp)
                            emit(PriceTick(inst.symbol, ltp, System.currentTimeMillis()))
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
            FeedSourceType.BROKER_DERIBIT,
            "Deribit stopped"
        )
    }

    override suspend fun nudgePrice(symbol: String, percentDelta: BigDecimal) {
        val inst = universe[symbol] ?: return
        val factor = BigDecimal.ONE.add(percentDelta.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        val nudged = RiskMath.roundToTick(inst.ltp.multiply(factor).max(inst.tickSize), inst.tickSize)
        universe[symbol] = inst.copy(ltp = nudged)
        _ticks.emit(PriceTick(symbol, nudged, System.currentTimeMillis()))
    }
}
