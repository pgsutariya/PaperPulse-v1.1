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
 * ICICI Direct Breeze LiveStream WebSocket adapter (NSE, BSE).
 * Connects with the user's encrypted API key & session token and parses live JSON tick payloads.
 * Read-only market data — never places real broker orders.
 */
@Singleton
class BreezePriceFeed @Inject constructor(
    @Named("liveWs") private val okHttpClient: OkHttpClient,
    private val credentialsStore: SecureBrokerCredentialsStore,
    private val appScope: CoroutineScope
) : PriceFeed {

    override val depthCapability: DepthCapability = DepthCapability.L1_ONLY

    private val _ticks = MutableSharedFlow<PriceTick>(extraBufferCapacity = 128)
    override val ticks: Flow<PriceTick> = _ticks.asSharedFlow()

    private val _connectionState = MutableStateFlow<FeedConnectionState>(
        FeedConnectionState.Disconnected(FeedSourceType.BROKER_BREEZE, "ICICI Breeze idle")
    )
    override val connectionState: StateFlow<FeedConnectionState> = _connectionState.asStateFlow()

    private val _liveStatus = MutableStateFlow(LiveConnectionStatus.DISCONNECTED)
    val liveStatus: StateFlow<LiveConnectionStatus> = _liveStatus.asStateFlow()

    private val _statusDetail = MutableStateFlow("Enter Breeze API Key & Session Token")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val universe = ConcurrentHashMap<String, Instrument>()
    private var streamJob: Job? = null

    override fun setUniverse(instruments: List<Instrument>) {
        instruments.forEach { universe[it.symbol] = it }
    }

    override fun start() {
        if (streamJob?.isActive == true) return
        val creds = credentialsStore.getCurrent()
        if (!creds.hasBreezeCredentials()) {
            _liveStatus.value = LiveConnectionStatus.ERROR
            _statusDetail.value = "Missing ICICI Breeze API Key or Session Token"
            _connectionState.value = FeedConnectionState.Disconnected(
                FeedSourceType.BROKER_BREEZE,
                _statusDetail.value
            )
            return
        }

        streamJob = appScope.launch(Dispatchers.Default) {
            reconnectingWebSocketFlow(
                client = okHttpClient,
                requestProvider = {
                    Request.Builder()
                        .url(BREEZE_WS_URL)
                        .addHeader("X-SessionToken", creds.breezeSessionToken.trim())
                        .addHeader("X-AppKey", creds.breezeApiKey.trim())
                        .build()
                },
                onStatusChange = { status, detail ->
                    _liveStatus.value = status
                    _statusDetail.value = detail
                    _connectionState.value = when (status) {
                        LiveConnectionStatus.CONNECTED -> FeedConnectionState.Connected(
                            FeedSourceType.BROKER_BREEZE,
                            "ICICI Breeze LiveStream Connected"
                        )
                        LiveConnectionStatus.CONNECTING, LiveConnectionStatus.RECONNECTING ->
                            FeedConnectionState.Connecting(FeedSourceType.BROKER_BREEZE)
                        LiveConnectionStatus.DISCONNECTED, LiveConnectionStatus.ERROR ->
                            FeedConnectionState.Disconnected(FeedSourceType.BROKER_BREEZE, detail)
                    }
                }
            )
                .transform { event ->
                    when (event) {
                        is WebSocketEvent.Open -> {
                            val sub = JSONObject().apply {
                                put("action", "subscribe")
                                put("symbols", universe.keys.take(50).joinToString(","))
                            }
                            event.webSocket.send(sub.toString())
                        }
                        is WebSocketEvent.TextMessage -> {
                            val json = runCatching { JSONObject(event.text) }.getOrNull() ?: return@transform
                            val rawSym = json.optString("symbol")
                                .ifBlank { json.optString("stock_code") }
                                .uppercase(Locale.US)
                                .takeIf { it.isNotBlank() } ?: return@transform
                            val lastPx = json.optString("last")
                                .ifBlank { json.optString("ltp") }
                                .toDoubleOrNull() ?: return@transform
                            if (!lastPx.isFinite() || lastPx <= 0.0) return@transform
                            val inst = universe[rawSym] ?: return@transform
                            val ltp = RiskMath.roundToTick(
                                BigDecimal.valueOf(lastPx).max(inst.tickSize),
                                inst.tickSize
                            )
                            universe[rawSym] = inst.copy(ltp = ltp)
                            emit(PriceTick(rawSym, ltp, System.currentTimeMillis()))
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
            FeedSourceType.BROKER_BREEZE,
            "ICICI Breeze stopped"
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
        private const val BREEZE_WS_URL = "wss://livestream.icicidirect.com"
    }
}
