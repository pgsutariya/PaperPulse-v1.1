package com.example.data.zones

import android.content.Context
import com.example.data.feed.live.LiveFeedFactory
import com.example.domain.signal.Candle
import com.example.domain.zones.ScanStock
import com.example.domain.zones.ZoneScanDocument
import com.example.domain.zones.ZoneScanner
import dagger.hilt.android.qualifiers.ApplicationContext
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class ZoneScanState(
    val document: ZoneScanDocument? = null,
    /** "device" for a scan run in this app, "published" for the one the web deploy publishes. */
    val origin: String? = null,
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val error: String? = null
)

/**
 * Runs the Nifty 100 zone scan on this device with the Angel One connection the app already
 * uses, and keeps the last result on disk. If the device cannot scan (no Angel One login), it
 * can load the scan the web deploy publishes instead.
 *
 * Angel One allows 40 candle requests a minute, so a full scan takes about three minutes; the
 * shared rate gate keeps it from starving charts the user opens meanwhile.
 */
@Singleton
class ZoneScanRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val feedFactory: LiveFeedFactory,
    okHttpClient: OkHttpClient
) {
    private val http = okHttpClient.newBuilder().readTimeout(20, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e("ZoneScanRepository", "Unhandled zone scan error", throwable)
        _state.update { it.copy(running = false, error = throwable.message ?: "Zone scan failed") }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val file: File get() = File(context.filesDir, "zone-scan-latest.json")
    private val _state = MutableStateFlow(ZoneScanState())
    val state: StateFlow<ZoneScanState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        scope.launch {
            runCatching { json.decodeFromString(ZoneScanDocument.serializer(), file.readText()) }
                .onSuccess { doc -> _state.update { if (it.document == null) it.copy(document = doc, origin = "device") else it } }
        }
    }

    private fun universe(): List<ScanStock> =
        context.assets.open("data/nifty100.csv").bufferedReader().use { ZoneScanner.parseConstituents(it.readText()) }

    fun runScan() {
        if (job?.isActive == true) return
        job = scope.launch {
            val feed = feedFactory.getAngelOneFeed()
            if (feed == null) {
                _state.update { it.copy(error = "Angel One feed unavailable.") }
                return@launch
            }
            val stocks = runCatching { universe() }.getOrElse {
                _state.update { s -> s.copy(error = "Could not read the Nifty 100 list: ${it.message}") }
                return@launch
            }
            _state.update { it.copy(running = true, done = 0, total = stocks.size, error = null) }
            val now = System.currentTimeMillis()
            val from = now - TimeUnit.DAYS.toMillis(1990)
            val daily = LinkedHashMap<ScanStock, List<Candle>>()
            val failures = ArrayList<String>()
            for ((i, stock) in stocks.withIndex()) {
                val res = runCatching { feed.fetchNseEquityCandles(stock.symbol, "ONE_DAY", from, now) }
                    .getOrElse { Result.failure(it) }
                res
                    .onSuccess { daily[stock] = it }
                    .onFailure { failures += "${stock.symbol}: ${it.message ?: it.javaClass.simpleName}" }
                _state.update { it.copy(done = i + 1) }
                // Credentials missing or rejected: every later request would fail the same way.
                if (i == 2 && daily.isEmpty()) {
                    _state.update { it.copy(running = false, error = "Angel One history failed: ${failures.firstOrNull() ?: "unknown error"}. Check Feed Settings.") }
                    return@launch
                }
            }
            if (daily.size < stocks.size * 0.8) {
                _state.update {
                    it.copy(running = false, error = "Only ${daily.size} of ${stocks.size} stocks loaded, too few to trust. ${failures.firstOrNull().orEmpty()}")
                }
                return@launch
            }
            val doc = ZoneScanner.build(daily, stocks.size, "Angel One daily candles on this device", failures)
            runCatching { file.writeText(json.encodeToString(ZoneScanDocument.serializer(), doc)) }
            _state.update { ZoneScanState(document = doc, origin = "device") }
        }
    }

    fun cancel() {
        job?.cancel()
        _state.update { it.copy(running = false) }
    }

    /** The scan the web deploy publishes, when the scheduled job has produced one. */
    fun loadPublished() {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder().url(PUBLISHED_URL).get().build()
                    http.newCall(req).execute().use { resp ->
                        if (resp.code == 404) error("No scan has been published yet.")
                        if (!resp.isSuccessful) error("HTTP ${resp.code}")
                        json.decodeFromString(ZoneScanDocument.serializer(), resp.body?.string().orEmpty())
                    }
                }
            }
            result.onSuccess { doc -> _state.update { it.copy(document = doc, origin = "published", error = null) } }
                .onFailure { e -> _state.update { it.copy(error = "Published scan: ${e.message}") } }
        }
    }

    companion object {
        const val PUBLISHED_URL = "https://pgsutariya.github.io/PaperPulse-v1.1/scans/zones-latest.json"
    }
}
