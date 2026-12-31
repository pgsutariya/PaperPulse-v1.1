package com.example.data.signal

import android.util.Log
import com.example.data.local.CandleDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.domain.analysis.SessionCalendar
import com.example.domain.model.Instrument
import com.example.domain.model.InstrumentType
import com.example.domain.model.MarketSegment
import com.example.domain.model.PriceTick
import com.example.domain.signal.Candle
import com.example.domain.signal.CandleValidation
import com.example.domain.signal.MissingCandleRange
import com.example.domain.signal.TickRejectionReason
import com.example.domain.signal.TickValidationResult
import com.example.domain.signal.Timeframe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class CompletedCandleEvent(
    val symbol: String,
    val timeframe: Timeframe,
    val candle: Candle
)

@Singleton
class CandleAggregator @Inject constructor(
    private val candleDao: CandleDao?,
    private val appScope: CoroutineScope?
) {
    private data class MutableCandle(
        val bucketStartMillis: Long,
        val open: Double,
        var high: Double,
        var low: Double,
        var close: Double,
        var volume: Double,
        var delta: Double?
    ) {
        fun toImmutable(): Candle = Candle(
            timestamp = Instant.ofEpochMilli(bucketStartMillis),
            open = open,
            high = high,
            low = low,
            close = close,
            volume = volume,
            delta = delta
        )
    }

    private val closedHistory = ConcurrentHashMap<String, MutableMap<Timeframe, ArrayDeque<Candle>>>()
    private val currentBars = ConcurrentHashMap<String, MutableMap<Timeframe, MutableCandle>>()
    private val lastCumVolume = ConcurrentHashMap<String, Long>()
    private val symbolLocks = ConcurrentHashMap<String, Any>()
    private val symbolSegments = ConcurrentHashMap<String, MarketSegment>()
    private val symbolInstrumentTypes = ConcurrentHashMap<String, InstrumentType>()
    private val symbolExchangeTokens = ConcurrentHashMap<String, String>()
    private val rejectionCounter = AtomicLong(0L)
    private val recentRejections = ConcurrentLinkedQueue<String>()

    private val _completedCandles = MutableSharedFlow<CompletedCandleEvent>(extraBufferCapacity = 256)
    val completedCandles: SharedFlow<CompletedCandleEvent> = _completedCandles.asSharedFlow()

    val rejectedTickCount: Long get() = rejectionCounter.get()
    fun recentRejectionLogs(): List<String> = recentRejections.toList()

    private data class PersistItem(
        val symbol: String,
        val timeframe: Timeframe,
        val candle: Candle
    )

    private val pendingPersistQueue = ConcurrentLinkedQueue<PersistItem>()
    private val lastPruneByKey = ConcurrentHashMap<String, Long>()
    private val flushLoopStarted = AtomicBoolean(false)

    constructor() : this(candleDao = null, appScope = null)

    /** Registers the exchange segment so bars align to the exchange session (09:15 IST for NSE/BSE, etc.). */
    fun registerSegment(symbol: String, segment: MarketSegment) {
        symbolSegments[symbol] = segment
    }

    /** Registers the instrument type so F&O/cash session cutoffs (e.g. closing auction 15:30-15:40) apply accurately. */
    fun registerInstrumentType(symbol: String, type: InstrumentType) {
        symbolInstrumentTypes[symbol] = type
    }

    /** Binds a symbol to a single canonical `(exchange, token)` source to prevent cross-token merges. */
    fun registerExchangeToken(symbol: String, exchange: String, token: String) {
        if (exchange.isNotBlank() && token.isNotBlank()) {
            symbolExchangeTokens[symbol] = "${exchange.trim().uppercase(Locale.US)}:${token.trim()}"
        }
    }

    fun segmentOf(symbol: String): MarketSegment? = symbolSegments[symbol]

    private fun recordRejection(reason: TickRejectionReason, detail: String) {
        rejectionCounter.incrementAndGet()
        val entry = "[$reason] $detail"
        recentRejections.offer(entry)
        while (recentRejections.size > MAX_REJECTION_LOGS) {
            recentRejections.poll()
        }
        runCatching { Log.w(TAG, "Rejected tick $entry") }
    }

    fun onTick(tick: PriceTick): List<CompletedCandleEvent> {
        val price = tick.ltp.toDouble()
        val ts = tick.timestampMillis
        val actualExchTok = if (!tick.exchange.isNullOrBlank() && !tick.token.isNullOrBlank()) {
            "${tick.exchange.trim().uppercase(Locale.US)}:${tick.token.trim()}"
        } else {
            null
        }
        val nowMillis = if (tick.receiveTimeMillis > 0L) tick.receiveTimeMillis else 0L
        val qty = tick.tradeQuantity
        val volumeKey = actualExchTok ?: tick.symbol
        val volume = if (qty != null && qty >= 0.0) qty else computeVolumeDelta(volumeKey, tick.volume)
        val side = tick.buyerInitiated
        val signed = if (qty != null && side != null) (if (side) qty else -qty) else null
        return onTick(
            symbol = tick.symbol,
            price = price,
            volume = volume,
            timestampMillis = ts,
            signedVolume = signed,
            actualExchangeToken = actualExchTok,
            nowMillis = nowMillis
        )
    }

    fun onTick(
        symbol: String,
        price: Double,
        volume: Double,
        timestampMillis: Long,
        signedVolume: Double? = null,
        actualExchangeToken: String? = null,
        nowMillis: Long = 0L
    ): List<CompletedCandleEvent> {
        val segment = symbolSegments[symbol]
        val instType = symbolInstrumentTypes[symbol] ?: InstrumentType.STOCK
        val expectedExchTok = symbolExchangeTokens[symbol]
        when (
            val check = CandleValidation.validateTick(
                symbol = symbol,
                price = price,
                exchangeTimestampMillis = timestampMillis,
                segment = segment,
                instrumentType = instType,
                nowMillis = nowMillis,
                expectedExchangeToken = expectedExchTok,
                actualExchangeToken = actualExchangeToken
            )
        ) {
            is TickValidationResult.Rejected -> {
                recordRejection(check.reason, check.detail)
                return emptyList()
            }
            TickValidationResult.Valid -> Unit
        }
        val lock = symbolLocks.computeIfAbsent(symbol) { Any() }
        val completedEvents = mutableListOf<CompletedCandleEvent>()
        val vol = if (volume.isFinite()) volume.coerceAtLeast(0.0) else 0.0

        synchronized(lock) {
            val tfHistory = closedHistory.getOrPut(symbol) { mutableMapOf() }
            val tfActive = currentBars.getOrPut(symbol) { mutableMapOf() }

            Timeframe.entries.forEach { tf ->
                if (tf.isSubMinute && !tf.isSupportedFor(segment)) return@forEach
                // If this timeframe still only holds synthetic bootstrap/cached candles whose price level
                // diverges sharply (>12%) from the incoming live exchange price (e.g. BTC seed $61k vs live $84k),
                // proportionally rescale the synthetic history so ATR, swing levels, and signals stay in live price scale.
                if (!hasRealHistory(symbol, tf)) {
                    val queue = tfHistory[tf]
                    val lastSyntheticClose = queue?.lastOrNull()?.close
                    if (lastSyntheticClose != null && lastSyntheticClose > 0.0) {
                        val relDiff = abs(price - lastSyntheticClose) / lastSyntheticClose
                        if (relDiff > 0.12) {
                            val ratio = price / lastSyntheticClose
                            val rescaled = ArrayDeque<Candle>(queue.size)
                            queue.forEach { c ->
                                rescaled.addLast(
                                    c.copy(
                                        open = c.open * ratio,
                                        high = c.high * ratio,
                                        low = c.low * ratio,
                                        close = c.close * ratio
                                    )
                                )
                            }
                            tfHistory[tf] = rescaled
                            tfActive.remove(tf)
                        }
                    }
                }

                val bucketStart = SessionCalendar.bucketStart(tf, timestampMillis, segment)
                val existing = tfActive[tf]
                when {
                    existing == null -> {
                        tfActive[tf] = MutableCandle(bucketStart, price, price, price, price, vol, signedVolume)
                    }
                    bucketStart > existing.bucketStartMillis -> {
                        val finalized = existing.toImmutable()
                        val queue = tfHistory.getOrPut(tf) { ArrayDeque() }
                        appendClosedLocked(queue, finalized)
                        completedEvents.add(CompletedCandleEvent(symbol, tf, finalized))
                        if (!tf.isSubMinute) {
                            persistCandleAsync(symbol, tf, finalized)
                        }
                        tfActive[tf] = MutableCandle(bucketStart, price, price, price, price, vol, signedVolume)
                    }
                    bucketStart == existing.bucketStartMillis -> {
                        existing.high = max(existing.high, price)
                        existing.low = min(existing.low, price)
                        existing.close = price
                        existing.volume += vol
                        val runningDelta = existing.delta
                        existing.delta = when {
                            signedVolume == null -> runningDelta
                            runningDelta == null -> signedVolume
                            else -> runningDelta + signedVolume
                        }
                    }
                    else -> {
                        // Out-of-order stale tick; ignore and log safely
                        recordRejection(
                            TickRejectionReason.OUT_OF_ORDER_TICK,
                            "symbol=$symbol tf=$tf incomingBucket=$bucketStart < activeBucket=${existing.bucketStartMillis}"
                        )
                    }
                }
            }
        }

        completedEvents.forEach { _completedCandles.tryEmit(it) }
        return completedEvents
    }

    /**
     * Closes any in-progress bar for [symbol] whose bucket has elapsed by [nowMillis], without
     * opening a new one, and returns what was closed.
     *
     * [onTick] only finalizes a bar when a later tick arrives, so the bar a session ends on is
     * closed by the first tick after the close. Callers that stop feeding ticks out of hours need
     * this instead: without it the 15:15-15:30 bar is never appended to history, never persisted,
     * and never emitted, and it surfaces a day late when the next session's first tick finally
     * rolls the bucket. Aggregating those post-close ticks normally is not the answer, because
     * `bucketStart` is a plain modulo grid with no notion of a session, so each one would open a
     * phantom bar at 15:45, 16:00, and on through the evening.
     */
    fun sealElapsedBars(symbol: String, nowMillis: Long): List<CompletedCandleEvent> {
        val lock = symbolLocks.computeIfAbsent(symbol) { Any() }
        val segment = symbolSegments[symbol]
        val completedEvents = mutableListOf<CompletedCandleEvent>()

        synchronized(lock) {
            val tfActive = currentBars[symbol] ?: return emptyList()
            val tfHistory = closedHistory.getOrPut(symbol) { mutableMapOf() }

            for (tf in Timeframe.entries) {
                val existing = tfActive[tf] ?: continue
                if (SessionCalendar.bucketStart(tf, nowMillis, segment) <= existing.bucketStartMillis) continue
                val finalized = existing.toImmutable()
                appendClosedLocked(tfHistory.getOrPut(tf) { ArrayDeque() }, finalized)
                completedEvents.add(CompletedCandleEvent(symbol, tf, finalized))
                if (!tf.isSubMinute) {
                    persistCandleAsync(symbol, tf, finalized)
                }
                tfActive.remove(tf)
            }
        }

        completedEvents.forEach { _completedCandles.tryEmit(it) }
        return completedEvents
    }

    fun getCandles(symbol: String, includeInProgress: Boolean = false): Map<Timeframe, List<Candle>> {
        val lock = symbolLocks.computeIfAbsent(symbol) { Any() }
        synchronized(lock) {
            val tfHistory = closedHistory[symbol].orEmpty()
            val tfActive = currentBars[symbol].orEmpty()
            return Timeframe.entries.associateWith { tf ->
                val closed = tfHistory[tf]?.toList().orEmpty()
                val active = if (includeInProgress) tfActive[tf]?.toImmutable() else null
                if (active != null) closed + active else closed
            }
        }
    }

    /**
     * Merges real exchange candles (Binance klines / Angel One getCandleData) into the closed
     * history without deleting previously stored valid candles. Deduplicates by aligned bucket
     * timestamp, sorts ascending, and upserts only.
     */
    fun seedHistory(symbol: String, tf: Timeframe, candles: List<Candle>, nowMillis: Long = System.currentTimeMillis()) {
        if (candles.isEmpty()) return
        val lock = symbolLocks.computeIfAbsent(symbol) { Any() }
        val segment = symbolSegments[symbol]
        val currentBucket = SessionCalendar.bucketStart(tf, nowMillis, segment)
        val valid = candles.mapNotNull { CandleValidation.normalizeCandle(it) }
        val incomingClosed = valid.filter { SessionCalendar.bucketStart(tf, it.timestamp.toEpochMilli(), segment) < currentBucket }
        val forming = valid
            .filter { SessionCalendar.bucketStart(tf, it.timestamp.toEpochMilli(), segment) >= currentBucket }
            .maxByOrNull { it.timestamp.toEpochMilli() }

        val mergedClosed: List<Candle>
        synchronized(lock) {
            val tfHistory = closedHistory.getOrPut(symbol) { mutableMapOf() }
            val existingClosed = tfHistory[tf]?.toList().orEmpty()
            mergedClosed = CandleValidation.mergeCandlesPreservingValid(
                existing = existingClosed,
                incoming = incomingClosed,
                tf = tf,
                segment = segment,
                maxBars = MAX_BARS_PER_TF,
                preferIncoming = true
            )
            val queue = ArrayDeque<Candle>(mergedClosed.size)
            mergedClosed.forEach { queue.addLast(it) }
            tfHistory[tf] = queue
            if (forming != null) {
                val formingBucket = SessionCalendar.bucketStart(tf, forming.timestamp.toEpochMilli(), segment)
                val tfActive = currentBars.getOrPut(symbol) { mutableMapOf() }
                val active = tfActive[tf]
                if (active == null || active.bucketStartMillis < formingBucket) {
                    tfActive[tf] = MutableCandle(
                        bucketStartMillis = formingBucket,
                        open = forming.open,
                        high = forming.high,
                        low = forming.low,
                        close = forming.close,
                        volume = forming.volume,
                        delta = forming.delta
                    )
                } else if (active.bucketStartMillis == formingBucket) {
                    active.high = max(forming.high, active.high)
                    active.low = min(forming.low, active.low)
                    active.volume = max(forming.volume, active.volume)
                }
            }
        }
        val dao = candleDao ?: return
        val scope = appScope ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                dao.upsertAll(mergedClosed.map { it.toEntity(symbol, tf) })
            }
        }
    }

    /** Merges backfilled historical candles into an existing series without deleting valid bars. */
    fun mergeBackfilledCandles(
        symbol: String,
        tf: Timeframe,
        candles: List<Candle>,
        nowMillis: Long = System.currentTimeMillis()
    ) = seedHistory(symbol, tf, candles, nowMillis)

    /** Detects contiguous missing session-open buckets inside `[fromMillis, toMillis]`. */
    fun detectMissingRanges(
        symbol: String,
        tf: Timeframe,
        fromMillis: Long,
        toMillis: Long
    ): List<MissingCandleRange> {
        val segment = symbolSegments[symbol]
        val instType = symbolInstrumentTypes[symbol] ?: InstrumentType.STOCK
        val existing = getCandles(symbol, includeInProgress = true)[tf].orEmpty()
        return CandleValidation.detectMissingRanges(
            existing = existing,
            tf = tf,
            segment = segment,
            fromMillis = fromMillis,
            toMillis = toMillis,
            instrumentType = instType
        )
    }

    fun hasRealHistory(symbol: String, tf: Timeframe): Boolean = realHistoryKeys.contains("$symbol|${tf.name}")

    fun markRealHistory(symbol: String, tf: Timeframe) {
        realHistoryKeys.add("$symbol|${tf.name}")
    }

    private val realHistoryKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()

    suspend fun warmUpFromDatabaseOrSeed(
        instruments: List<Instrument>,
        nowMillis: Long = System.currentTimeMillis(),
        allowSyntheticForLiveSegments: Boolean = false
    ) {
        instruments.forEach { inst ->
            registerSegment(inst.symbol, inst.segment)
            registerInstrumentType(inst.symbol, inst.type)
            val lock = symbolLocks.computeIfAbsent(inst.symbol) { Any() }
            val toPersist = mutableListOf<com.example.data.local.CandleEntity>()
            val dbLoaded = mutableMapOf<Timeframe, List<Candle>>()

            if (candleDao != null) {
                val dao = candleDao
                Timeframe.entries.forEach { tf ->
                    val rows = runCatching { dao.getRecent(inst.symbol, tf, MAX_BARS_PER_TF) }.getOrDefault(emptyList())
                    if (rows.isNotEmpty()) {
                        dbLoaded[tf] = rows
                            .map { it.toDomain() }
                            .mapNotNull { CandleValidation.normalizeCandle(it) }
                            .sortedBy { it.timestamp.toEpochMilli() }
                            .distinctBy { it.timestamp.toEpochMilli() }
                    }
                }
            }

            val isLiveIndian = inst.segment == MarketSegment.NSE ||
                inst.segment == MarketSegment.BSE ||
                inst.segment == MarketSegment.MCX
            val mayBootstrapSynthetic = allowSyntheticForLiveSegments || !isLiveIndian

            synchronized(lock) {
                val tfHistory = closedHistory.getOrPut(inst.symbol) { mutableMapOf() }
                Timeframe.entries.forEach { tf ->
                    val existingQueue = tfHistory.getOrPut(tf) { ArrayDeque() }
                    val fromDb = dbLoaded[tf].orEmpty()
                    if (existingQueue.isEmpty() && fromDb.isNotEmpty()) {
                        fromDb.takeLast(MAX_BARS_PER_TF).forEach { existingQueue.addLast(it) }
                    }
                    // Never invent fake candles where no trade happened for live Indian segments.
                    if (mayBootstrapSynthetic && existingQueue.size < WARMUP_MIN_BARS) {
                        val bootstrap = generateBootstrapCandles(inst, tf, nowMillis)
                        existingQueue.clear()
                        bootstrap.forEach { candle ->
                            existingQueue.addLast(candle)
                            toPersist.add(candle.toEntity(inst.symbol, tf))
                        }
                    }
                }
            }

            val dao = candleDao
            if (dao != null && toPersist.isNotEmpty()) {
                runCatching { dao.upsertAll(toPersist) }
            }
        }
    }

    private fun bucketBack(tf: Timeframe, latestBucket: Long, stepsBack: Int, segment: MarketSegment?): Long {
        return if (tf == Timeframe.MN1 || tf == Timeframe.Q1) {
            val zone = SessionCalendar.zoneFor(segment)
            val months = if (tf == Timeframe.Q1) 3L * stepsBack else stepsBack.toLong()
            Instant.ofEpochMilli(latestBucket).atZone(zone).minusMonths(months).toInstant().toEpochMilli()
        } else {
            latestBucket - stepsBack.toLong() * tf.durationMillis
        }
    }

    /**
     * Synthetic warm-up history used only until real exchange history is fetched (or when offline).
     * Long enough for EMA 200 so the 50/200 models work on the simulator too.
     */
    private fun generateBootstrapCandles(
        instrument: Instrument,
        tf: Timeframe,
        nowMillis: Long
    ): List<Candle> {
        val barCount = BOOTSTRAP_BARS
        val latestBucket = SessionCalendar.bucketStart(tf, nowMillis, instrument.segment)
        val baseLtp = instrument.ltp.toDouble().coerceAtLeast(1.0)
        val prevClose = instrument.previousClose.toDouble().coerceAtLeast(1.0)
        val spark = instrument.sparkline.map { it.toDouble() }.ifEmpty { listOf(prevClose, baseLtp) }
        val delta = baseLtp - prevClose
        val stepBias = delta / barCount.toDouble()
        val amplitude = max(abs(delta) * 0.18, baseLtp * 0.0025)
        val baseVol = max(1200.0, (instrument.volume.toDouble() / 64.0))

        val list = ArrayList<Candle>(barCount)
        var runningOpen = prevClose
        for (i in 0 until barCount) {
            val bucketMillis = bucketBack(tf, latestBucket, barCount - i, instrument.segment)
            val sparkSample = spark[(i * spark.size) / barCount]
            val wave = kotlin.math.sin(i * 0.55) * amplitude * 0.35 + kotlin.math.sin(i * 0.07) * amplitude * 1.6
            val targetClose = if (i == barCount - 1) {
                baseLtp
            } else {
                ((prevClose + stepBias * (i + 1)) * 0.7 + sparkSample * 0.3 + wave).coerceAtLeast(0.05)
            }
            val bodyHigh = max(runningOpen, targetClose)
            val bodyLow = min(runningOpen, targetClose)
            val wick = amplitude * (0.25 + ((i % 3) * 0.12))
            val high = bodyHigh + wick
            val low = max(0.01, bodyLow - wick * 0.8)
            val vol = baseVol * (0.75 + ((i % 5) * 0.18))
            list.add(
                Candle(
                    timestamp = Instant.ofEpochMilli(bucketMillis),
                    open = runningOpen,
                    high = high,
                    low = low,
                    close = targetClose,
                    volume = vol
                )
            )
            runningOpen = targetClose
        }
        return list
    }

    /**
     * Converts the feed's cumulative day volume into per-tick volume. Unknown volume counts as 0
     * (tick-volume proxies are added by the simulator itself); a lower cumulative value means the
     * exchange day rolled over, so the new cumulative value is the increment.
     */
    private fun computeVolumeDelta(symbol: String, reportedVol: Long?): Double {
        if (reportedVol == null || reportedVol <= 0L) return 0.0
        val prev = lastCumVolume.put(symbol, reportedVol)
        return when {
            prev == null -> 0.0
            reportedVol > prev -> (reportedVol - prev).toDouble()
            reportedVol < prev -> reportedVol.toDouble()
            else -> 0.0
        }
    }

    private fun appendClosedLocked(queue: ArrayDeque<Candle>, candle: Candle) {
        if (queue.isNotEmpty() && queue.last().timestamp == candle.timestamp) {
            queue.removeLast()
        }
        queue.addLast(candle)
        while (queue.size > MAX_BARS_PER_TF) {
            queue.removeFirst()
        }
    }

    private fun persistCandleAsync(symbol: String, tf: Timeframe, candle: Candle) {
        if (candleDao == null || appScope == null) return
        if (pendingPersistQueue.size > MAX_PERSIST_QUEUE_SIZE) {
            pendingPersistQueue.poll()
        }
        pendingPersistQueue.offer(PersistItem(symbol, tf, candle))
        ensureFlushLoopStarted()
    }

    private fun ensureFlushLoopStarted() {
        val dao = candleDao ?: return
        val scope = appScope ?: return
        if (!flushLoopStarted.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(PERSIST_FLUSH_INTERVAL_MS)
                val drained = ArrayList<PersistItem>(128)
                while (drained.size < 256) {
                    val item = pendingPersistQueue.poll() ?: break
                    drained.add(item)
                }
                if (drained.isEmpty()) continue
                runCatching {
                    val deduped = LinkedHashMap<String, PersistItem>(drained.size)
                    drained.forEach { item ->
                        deduped["${item.symbol}|${item.timeframe.name}|${item.candle.timestamp.toEpochMilli()}"] = item
                    }
                    dao.upsertAll(deduped.values.map { it.candle.toEntity(it.symbol, it.timeframe) })

                    val now = System.currentTimeMillis()
                    val latestPerKey = HashMap<String, PersistItem>()
                    deduped.values.forEach { item ->
                        val k = "${item.symbol}|${item.timeframe.name}"
                        val prev = latestPerKey[k]
                        if (prev == null || item.candle.timestamp > prev.candle.timestamp) {
                            latestPerKey[k] = item
                        }
                    }
                    latestPerKey.forEach { (k, latest) ->
                        val lastPrune = lastPruneByKey[k] ?: 0L
                        if (now - lastPrune >= PRUNE_MIN_INTERVAL_MS) {
                            lastPruneByKey[k] = now
                            val cutoff = latest.candle.timestamp.toEpochMilli() -
                                (MAX_BARS_PER_TF.toLong() * latest.timeframe.durationMillis)
                            dao.pruneOlderThan(latest.symbol, latest.timeframe, cutoff)
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "CandleAggregator"
        private const val MAX_REJECTION_LOGS = 64
        const val MAX_BARS_PER_TF = 500
        const val WARMUP_MIN_BARS = 60
        const val BOOTSTRAP_BARS = 260
        private const val MAX_PERSIST_QUEUE_SIZE = 1024
        private const val PERSIST_FLUSH_INTERVAL_MS = 2_000L
        private const val PRUNE_MIN_INTERVAL_MS = 60_000L
    }
}
